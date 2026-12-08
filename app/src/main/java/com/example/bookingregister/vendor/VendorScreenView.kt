package com.example.bookingregister.vendor

import android.content.Context
import android.view.View
import android.widget.*
import android.text.InputFilter
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.*
import com.example.bookingregister.catalogue.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.*

internal class VendorScreenViewModel(private val worker: CoroutineDispatcher=Dispatchers.Default): ViewModel() {
    val session=MutableLiveData<VendorScreenSession?>(null)
    val error=MutableLiveData(false)
    private var job: Job?=null
    fun open(context: Context,settings:(CatalogueScope)->ScopedCatalogueSettings) {
        if(session.value!=null || job?.isActive==true)return
        error.value=false
        val app=context.applicationContext
        job=viewModelScope.launch {
            try {
                val seed=withContext(worker) { CatalogueSeed.load(app) }
                session.value=VendorScreenSession(seed,settings)
            } catch(e: CancellationException) { throw e }
            catch(_: Exception) { error.value=true }
        }
    }
}

/** Native child of existing PMS shell, synthetic process-local values only. */
internal class VendorScreenView(private val host: AppCompatActivity,
    private val vm: VendorScreenViewModel=ViewModelProvider(host)[VendorScreenViewModel::class.java]
): LinearLayout(host) {
    private val catalogue=ViewModelProvider(host)[CatalogueScreenViewModel::class.java]
    private val body=LinearLayout(host).apply { orientation=VERTICAL }
    private val scroll=ScrollView(host).apply { isFillViewport=true; addView(body) }
    private val message=TextView(host).apply { accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private val header=LinearLayout(host).apply { orientation=VERTICAL }
    private var binding=false
    private var rendering=false
    private var activeDialog: androidx.appcompat.app.AlertDialog?=null
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    init {
        orientation=VERTICAL; setPadding(dp(12),dp(8),dp(12),dp(8))
        addView(TextView(host).apply { text="Vendor Master"; textSize=20f })
        addView(TextView(host).apply { text="DEMO — synthetic data only; no hotel records or financial postings. Resets when the app process ends." })
        addView(header); addView(message); addView(scroll,LayoutParams(-1,0,1f))
        scroll.setOnScrollChangeListener { _,_,y,_,_ -> if(!rendering) vm.session.value?.scroll=y }
        vm.session.observe(host) { render() }
        vm.error.observe(host) { if(it==true)render() }
    }
    fun open() { vm.open(host,catalogue::vendorSettings); render() }
    fun hide() { activeDialog?.dismiss(); activeDialog=null; visibility=GONE }
    fun backWithin(): Boolean {
        val s=vm.session.value ?: return false
        if(s.editor==null && s.openingEditor==null && s.detail()==null)return false
        activeDialog?.dismiss(); activeDialog=null
        perform { s.back() }; return true
    }
    private fun line(parent:LinearLayout,value:String) = TextView(host).apply { text=value; setPadding(0,dp(4),0,dp(4)); parent.addView(this) }
    private fun button(parent:LinearLayout,label:String,enabled:Boolean=true,action:()->Unit) {
        parent.addView(Button(host).apply { text=label; minimumHeight=dp(48); isEnabled=enabled; setOnClickListener { if(isEnabled && isShown)action() } })
    }
    private fun input(parent:LinearLayout,label:String,value:String,max:Int,change:(String)->Unit):EditText {
        val field=EditText(host).apply { hint=label; contentDescription=label; isSingleLine=true
            minimumHeight=dp(48); filters=arrayOf(InputFilter.LengthFilter(max)); setText(value)
            doAfterTextChanged { if(!binding)change(it?.toString().orEmpty()) } }
        parent.addView(field); return field
    }
    private fun choices(parent:LinearLayout,label:String,labels:List<String>,index:Int,change:(Int)->Unit) {
        parent.addView(Spinner(host).apply {
            contentDescription=label; minimumHeight=dp(48)
            adapter=ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,labels)
            setSelection(index.coerceAtLeast(0),false)
            onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(p:AdapterView<*>?)=Unit
                override fun onItemSelected(p:AdapterView<*>?,v:View?,pos:Int,id:Long) {
                    if(!binding && pos==selectedItemPosition && isAttachedToWindow)change(pos)
                }
            }
        })
    }
    private fun perform(action:()->Unit) {
        try { action(); message.text=""; render() }
        catch(e:Exception) { message.text= if(e is IllegalArgumentException || e is ArithmeticException || e is java.time.DateTimeException)
            e.message ?: "Check the entered values" else "Unable to complete demo action" }
    }
    private fun render() {
        val s=vm.session.value
        rendering=true; binding=true
        header.removeAllViews(); body.removeAllViews()
        if(s==null) {
            line(body,if(vm.error.value==true)"Vendor data unavailable" else "Loading demo vendors…")
            if(vm.error.value==true)button(body,"Retry"){open()}
        } else if(s.editor!=null) showEditor(s,requireNotNull(s.editor))
        else if(s.openingEditor!=null) showOpening(s,requireNotNull(s.openingEditor))
        else if(s.detail()!=null)showDetail(s,requireNotNull(s.detail()))
        else showList(s)
        val y=s?.scroll?:0
        binding=false
        scroll.post { scroll.scrollTo(0,y); rendering=false }
    }
    private fun showList(s:VendorScreenSession) {
        choices(header,"Demo property scope",listOf("Demo property A","Demo property B","All demo properties"),s.scopeIndex) {
            if(it!=s.scopeIndex)perform { s.filters(scope=it) }
        }
        choices(header,"Vendor status",listOf("Active","Archived","All statuses"),s.visibility.ordinal) {
            if(it!=s.visibility.ordinal)perform { s.filters(visible=VendorVisibility.values()[it]) }
        }
        val types=s.seed.typesByCode.entries.filter{it.value.first.code!="HC01"}.sortedBy{it.value.second.name}
        button(header,s.typeCode?.let{"Classification: "+(s.seed.typesByCode[it]?.second?.name?:it)}?:"All classifications") {
            showDialog(MaterialAlertDialogBuilder(host).setTitle("Classification")
                .setItems((listOf("All classifications")+types.map{it.value.second.name+" ("+it.key+")"}).toTypedArray()){_,i->
                    perform { s.filters(type=if(i==0)null else types[i-1].key) }
                }.setNegativeButton("Cancel",null))
        }
        input(header,"Search name, mobile or demo GSTIN",s.query,100) {
            if(it!=s.query){s.filters(text=it); renderRows(s); scroll.scrollTo(0,0)}
        }
        renderRows(s)
    }
    private fun renderRows(s:VendorScreenSession) {
        body.removeAllViews()
        if(!s.editable)line(body,"All demo properties — read only")
        button(body,"Add vendor",s.editable){perform { s.startEdit(null) }}
        val page=s.page()
        if(page.rows.isEmpty())line(body,"No matching vendors on this page")
        page.rows.forEach { r ->
            button(body,r.profile.name+" — "+r.key.scope.propertyId+" — "+if(r.archived)"Archived" else "Active") {
                perform { s.select(r.key) }
            }
        }
        val pager=LinearLayout(host).apply { orientation=VERTICAL }
        button(pager,"Previous",s.hasPrevious()){perform{s.previous()}}
        button(pager,"Next page",s.hasNext()){perform{s.next()}}
        body.addView(pager)
    }
    private fun showDetail(s:VendorScreenSession,r:VendorRecord) {
        button(body,"Back to vendors"){perform{s.back()}}
        line(body,r.profile.name+" — "+r.key.scope.propertyId+" — "+if(r.archived)"Archived" else "Active")
        val p=r.profile
        listOf("Contact" to p.contactPerson,"Mobile" to p.mobile,"Alternate mobile" to p.alternateMobile,
            "Email" to p.email,"Address" to p.address,"State" to p.state,"GST status" to p.gstStatus.name,
            "GSTIN" to p.gstin,"PAN" to p.pan,"Credit days" to (p.creditDays?.toString()?:""),
            "Notes" to p.notes,"Classifications" to p.typeCodes.sorted().joinToString{ s.seed.typesByCode[it]?.second?.name?:it })
            .forEach{(k,v)->line(body,"$k: "+v.ifBlank{"Not provided"})}
        button(body,"Edit vendor",s.editable&&!r.archived){perform{s.startEdit(r)}}
        button(body,if(r.archived)"Reactivate vendor" else "Archive vendor",s.editable) {
            val reason=EditText(host).apply{hint="Reason (at least 5 characters)";filters=arrayOf(InputFilter.LengthFilter(300))}
            val dialog=MaterialAlertDialogBuilder(host).setTitle(if(r.archived)"Reactivate vendor" else "Archive vendor")
                .setView(reason).setNegativeButton("Cancel",null).setPositiveButton("Confirm",null).create()
            activeDialog=dialog; dialog.show()
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                try{s.lifecycle(reason.text.toString().trim());dialog.dismiss();message.text="";render()}
                catch(e:Exception){reason.error=e.message?:"Invalid reason"}
            }
        }
        val opening=s.opening()
        line(body,"Opening preparation only — not a posted balance")
        line(body,if(opening==null)"No draft" else "Payable: "+(VendorOpeningPreviewPolicy.format(opening.payablePaise).ifBlank{"Unknown"})+
            " | Advance: "+(VendorOpeningPreviewPolicy.format(opening.advancePaise).ifBlank{"Unknown"})+" | As of: "+opening.effectiveDate)
        button(body,"Prepare opening balance",s.editable&&!r.archived){perform{s.startOpening()}}
        line(body,"Vendor revision history")
        val history=s.history()
        history?.rows?.forEach{line(body,"Revision "+it.record.revision+" — "+it.record.profile.name+" — "+
            (if(it.record.archived)"Archived" else "Active")+" — "+it.reason)}
        if(history?.nextAfterRevision!=null)button(body,"More history"){perform{s.moreHistory()}}
    }
    private fun showEditor(s:VendorScreenSession,e:VendorEditor) {
        button(body,"Cancel"){perform{s.back()}}
        line(body,if(e.revision==0L)"Add demo vendor" else "Edit demo vendor")
        e.fields.forEach{(label,value)->input(body,label,value,when(label){"Name","Contact person","State"->100;"Mobile","Alternate mobile"->32;"Email"->254;"GSTIN"->15;"PAN"->10;"Credit days"->4;else->500}) {
            e.fields[label]=it; e.reviewed=emptySet()
        }}
        choices(body,"GST status",VendorGstStatus.values().map{it.name},e.gstStatus.ordinal){
            if(e.gstStatus.ordinal!=it){e.gstStatus=VendorGstStatus.values()[it];e.reviewed=emptySet()}
        }
        button(body,"Expense classifications ("+e.types.size+")"){
            val options=s.typeOptions(e);val chosen=e.types.toMutableSet()
            showDialog(MaterialAlertDialogBuilder(host).setTitle("Expense classifications")
                .setMultiChoiceItems(options.map{it.second}.toTypedArray(),options.map{it.first in chosen}.toBooleanArray()){_,i,on->
                    if(on)chosen.add(options[i].first) else chosen.remove(options[i].first)
                }.setPositiveButton("Apply"){_,_->e.types=chosen.toSet();e.reviewed=emptySet();render()}
                .setNegativeButton("Cancel",null))
        }
        input(body,"Audit reason",e.reason,300){e.reason=it.trim()}
        button(body,"Review duplicates"){
            try {
                val candidates=s.candidates()
                if(candidates.isEmpty()){e.reviewed=emptySet();message.text="No duplicate candidates"}
                else showDialog(MaterialAlertDialogBuilder(host).setTitle("Possible duplicate suppliers")
                    .setMessage(s.candidateLabels(candidates).joinToString("\n")+"\nReview archived vendors before creating a new supplier.")
                    .setPositiveButton("Acknowledge"){_,_->e.reviewed=candidates;message.text="Reviewed "+candidates.size+" candidates"}
                    .setNegativeButton("Cancel",null))
            } catch(ex:Exception){message.text=ex.message?:"Check vendor details"}
        }
        input(body,"Duplicate review reason (if applicable)",e.reviewReason,300){e.reviewReason=it.trim()}
        button(body,"Save demo vendor"){perform{s.saveEdit()}}
    }
    private fun showOpening(s:VendorScreenSession,e:OpeningEditor) {
        button(body,"Cancel"){perform{s.back()}}
        line(body,"Opening preparation — no ledger posting. Blank amount means unknown; 0 means confirmed zero.")
        input(body,"Opening payable (₹)",e.payable,24){e.payable=it}.inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        input(body,"Opening advance (₹)",e.advance,24){e.advance=it}.inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        input(body,"Effective date (YYYY-MM-DD)",e.date,10){e.date=it}
        input(body,"Evidence reference",e.reference,200){e.reference=it}
        input(body,"Audit reason",e.reason,300){e.reason=it.trim()}
        button(body,"Save preparation only"){perform{s.saveOpening()}}
    }
    private fun showDialog(builder:MaterialAlertDialogBuilder) {
        activeDialog?.dismiss(); activeDialog=builder.show()
    }
    override fun onDetachedFromWindow() { activeDialog?.dismiss(); activeDialog=null; super.onDetachedFromWindow() }
}
