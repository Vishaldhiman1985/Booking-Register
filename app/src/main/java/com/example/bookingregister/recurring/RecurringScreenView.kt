package com.example.bookingregister.recurring

import android.view.View
import android.widget.*
import android.text.InputFilter
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.*
import com.example.bookingregister.catalogue.CatalogueScreenViewModel
import com.example.bookingregister.vendor.VendorScreenViewModel
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.math.BigDecimal

internal class RecurringScreenViewModel:ViewModel(){
    var session:RecurringScreenSession?=null
        private set
    fun attach(value:RecurringScreenSession){if(session==null)session=value}
}
/** Lazy native staging child. Shared repository provider, no Vendor View coupling. */
internal class RecurringScreenView(private val host:AppCompatActivity):LinearLayout(host){
    private val vm=ViewModelProvider(host)[RecurringScreenViewModel::class.java]
    private val shared=ViewModelProvider(host)[VendorScreenViewModel::class.java]
    private val catalogue=ViewModelProvider(host)[CatalogueScreenViewModel::class.java]
    private val header=LinearLayout(host).apply{orientation=VERTICAL}
    private val body=LinearLayout(host).apply{orientation=VERTICAL}
    private val scroll=ScrollView(host).apply{isFillViewport=true;addView(body)}
    private val message=TextView(host).apply{accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
    private var rendering=false
    private var pendingScroll:Int?=null
    private var dialog:androidx.appcompat.app.AlertDialog?=null
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    init{
        orientation=VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8))
        line(this,"Recurring Contracts").textSize=20f
        line(this,"DEMO — synthetic contractual forecasts only. Not posted expenses or balances. Resets when process ends.")
        addView(header);addView(message);addView(scroll,LayoutParams(-1,0,1f))
        scroll.setOnScrollChangeListener{_,_,y,_,_->if(!rendering)vm.session?.scroll=y}
        shared.session.observe(host){v->
            if(v!=null&&vm.session==null)vm.attach(RecurringScreenSession(v.seed,v.scopes,v.workspace,catalogue::vendorSettings))
            render()
        }
        shared.error.observe(host){if(it==true)render()}
    }
    fun open(){shared.open(host,catalogue::vendorSettings);render()}
    fun hide(){dialog?.dismiss();dialog=null;visibility=GONE}
    fun backWithin():Boolean{
        val s=vm.session?:return false
        if(s.editor==null&&s.actionEditor==null&&s.detail()==null)return false
        dialog?.dismiss();dialog=null;perform{s.back()};return true
    }
    private fun line(p:LinearLayout,t:String)=TextView(host).apply{text=t;setPadding(0,dp(4),0,dp(4));p.addView(this)}
    private fun button(p:LinearLayout,t:String,enabled:Boolean=true,action:()->Unit){
        p.addView(Button(host).apply{text=t;minimumHeight=dp(48);isEnabled=enabled;setOnClickListener{if(isEnabled&&isShown)action()}})
    }
    private fun field(p:LinearLayout,label:String,value:String,max:Int=500,change:(String)->Unit){
        line(p,label)
        p.addView(EditText(host).apply{hint=label;contentDescription=label;isSingleLine=true;minimumHeight=dp(48)
            filters=arrayOf(InputFilter.LengthFilter(max));setText(value);doAfterTextChanged{change(it?.toString().orEmpty())}})
    }
    private fun choose(title:String,labels:List<String>,selected:(Int)->Unit){
        dialog?.dismiss()
        dialog=MaterialAlertDialogBuilder(host).setTitle(title).setItems(labels.toTypedArray()){_,n->perform{selected(n)}}
            .setNegativeButton("Cancel",null).create().also{it.show()}
    }
    private fun perform(action:()->Unit){
        try{action();message.text="";render()}catch(e:Exception){message.text=if(e is IllegalArgumentException||e is java.time.DateTimeException||e is ArithmeticException)e.message?:"Check entered values" else "Unable to complete demo action"}
    }
    private fun money(p:Long)="₹"+BigDecimal.valueOf(p,2).toPlainString()
    private fun render(){
        val s=vm.session
        val restore=s?.scroll?:0
        rendering=true;header.removeAllViews();body.removeAllViews()
        if(s==null){
            line(body,if(shared.error.value==true)"Demo data unavailable" else "Loading demo agreements…")
            if(shared.error.value==true)button(body,"Retry"){open()}
        }else if(s.editor!=null)editor(s,requireNotNull(s.editor))
        else if(s.actionEditor!=null)actionEditor(s,requireNotNull(s.actionEditor))
        else if(s.detail()!=null)detail(s,requireNotNull(s.detail()))
        else list(s)
        pendingScroll=restore
        requestLayout()
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int){
        super.onLayout(changed,l,t,r,b)
        pendingScroll?.let{y->
            scroll.scrollTo(0,y)
            pendingScroll=null
            vm.session?.scroll=scroll.scrollY
        }
        rendering=false
    }
    private fun list(s:RecurringScreenSession){
        val labels=listOf("Demo property A","Demo property B","All demo properties")
        button(header,labels[s.scopeIndex]){choose("Demo property scope",labels){s.filters(scope=it)}}
        val statuses=listOf<AgreementStatus?>(null)+AgreementStatus.values()
        button(header,"Status: "+(s.status?.name?:"All")){choose("Agreement status",statuses.map{it?.name?:"All"}){s.filters(statusFilter=statuses[it])}}
        val codes=s.seed.typesByCode.filterValues{it.first.code!="HC01"}.keys.sorted()
        button(header,"Classification: "+(s.typeCode?.let{s.seed.typesByCode[it]?.second?.name}?:"All")){
            choose("Expense classification",listOf("All")+codes.map{s.seed.typesByCode[it]!!.second.name}){s.filters(type=if(it==0)null else codes[it-1])}
        }
        field(header,"Search agreements",s.query,100){if(it!=s.query)try{s.filters(text=it);rows(s);scroll.scrollTo(0,0)}catch(_:Exception){message.text="Invalid search"}}
        rows(s)
    }
    private fun rows(s:RecurringScreenSession){
        body.removeAllViews()
        if(!s.editable)line(body,"All demo properties — read only")
        button(body,"Add agreement",s.editable){perform{s.startEdit()}}
        val p=s.page()
        if(p.rows.isEmpty())line(body,"No matching agreements on this page")
        for(r in p.rows){
            val next=s.nextPlanned(r)
            button(body,r.profile.name+" — "+r.key.scope.propertyId+" — "+r.status.name){perform{s.select(r.key)}}
            line(body,s.vendorName(r)+" | "+money(next?.occurrence?.amountPaise?:r.terms.last().amountPaise)+" | "+r.profile.schedule.frequency.name)
            line(body,"Next planned due: "+(next?.occurrence?.dueDate?.toString()?:"None in forecast window")+
                if(s.reviewRequired(r))" — Classification review required" else "")
        }
        button(body,"Previous",s.hasPrevious()){perform{s.previous()}}
        button(body,"Next page",s.hasNext()){perform{s.next()}}
    }
    private fun detail(s:RecurringScreenSession,r:AgreementRecord){
        button(body,"Back to agreements"){perform{s.back()}}
        line(body,r.profile.name+" — "+r.status.name+" — "+r.key.scope.propertyId)
        line(body,"Vendor: "+s.vendorName(r))
        line(body,"Classification: "+(s.seed.typesByCode[r.profile.typeCode]?.second?.name?:r.profile.typeCode)+" / "+r.profile.department)
        if(s.reviewRequired(r))line(body,"Classification review required")
        line(body,"Frequency: "+r.profile.schedule.frequency.name+" | First due: "+r.profile.schedule.firstDueDate)
        line(body,"Start: "+r.profile.schedule.startDate+" | End: "+(r.profile.schedule.endDate?:"Not set"))
        r.stopFrom?.let{line(body,"First excluded due: "+it)}
        val latest=r.terms.last()
        line(body,"Latest configured terms from "+latest.effectiveDate+" — "+money(latest.amountPaise))
        line(body,"Tax declaration: "+latest.tax.treatment.name+" / "+latest.tax.amountBasis.name)
        line(body,"Declared rate: "+(latest.tax.declaredRateBps?.let{BigDecimal.valueOf(it.toLong(),2).toPlainString()+"%"}?:"Not declared"))
        if(latest.tax.sacHsn.isNotEmpty())line(body,"SAC/HSN: "+latest.tax.sacHsn)
        if(latest.tax.reviewNote.isNotEmpty())line(body,"Tax review note: "+latest.tax.reviewNote)
        line(body,"Reference: "+r.terms.last().reference)
        line(body,"Notes: "+r.profile.notes)
        button(body,"Edit draft",s.editable&&r.status==AgreementStatus.DRAFT){perform{s.startEdit(r)}}
        s.actions(r).forEach{action->button(body,action.label){perform{s.startAction(action)}}}
        if(s.canLink(r))button(body,if(r.status==AgreementStatus.ACTIVE)"Replace with successor" else "Renew agreement"){perform{s.startSuccessor()}}
        r.predecessor?.let{key->button(body,"View predecessor"){perform{s.followLink(key)}}}
        r.successor?.let{key->button(body,"View successor"){perform{s.followLink(key)}}}
        line(body,"Contractual forecast — not posted or outstanding")
        field(body,"Forecast from (YYYY-MM-DD)",s.forecastFromInput,10){s.forecastFromInput=it}
        field(body,"Forecast through (YYYY-MM-DD)",s.forecastThroughInput,10){s.forecastThroughInput=it}
        button(body,"Apply forecast window"){perform{s.applyForecast()}}
        val forecast=s.forecast(r)
        if(forecast.rows.isEmpty())line(body,"No contractual occurrences in this window")
        forecast.rows.forEach{line(body,it.occurrence.dueDate.toString()+" | "+money(it.occurrence.amountPaise)+" | "+it.amountBasis.name)}
        button(body,"Previous forecast page",s.hasPreviousForecast()){perform{s.previousForecast()}}
        button(body,"Next forecast page",forecast.nextAfterSlot!=null){perform{s.nextForecast()}}
        line(body,"Revision history")
        val history=s.history()
        history?.rows?.forEach{line(body,"Revision "+it.record.revision+" | "+it.changedOn+" | "+it.record.status+" | "+it.reason)}
        button(body,"More history",history?.nextAfterRevision!=null){perform{s.moreHistory()}}
    }
    private fun editor(s:RecurringScreenSession,e:RecurringDraftEditor){
        button(body,"Cancel draft editor"){perform{s.back()}}
        line(body,if(s.isSuccessorEditor())"Linked successor — configuration only" else "Agreement draft — preparation only")
        if(s.successorNeedsCutoff())field(body,"Predecessor first excluded due (YYYY-MM-DD)",e.cutoff,10){e.cutoff=it}
        val vendors=s.vendors(e)
        button(body,"Vendor: "+(vendors.firstOrNull{it.key.id==e.vendorId}?.profile?.name?:"Choose vendor"),vendors.isNotEmpty()){
            choose("Eligible demo vendors",vendors.map{it.profile.name}){e.vendorId=vendors[it].key.id;e.typeCode="";e.categoryCode="";e.reviewed=emptySet()}
        }
        if(vendors.isEmpty())line(body,"Assign an eligible non-stockable expense type to an active demo vendor in Vendor Master first.")
        val eligible=s.types(e)
        val categories=s.seed.expense.categories.filter{c->c.types.any{it.code in eligible}}
        val category=e.categoryCode.ifBlank{s.seed.typesByCode[e.typeCode]?.first?.code.orEmpty()}.ifBlank{categories.singleOrNull()?.code.orEmpty()}
        button(body,"CA Category: "+(categories.firstOrNull{it.code==category}?.name?:"Choose category"),categories.isNotEmpty()){
            choose("CA Categories",categories.map{it.name}){e.categoryCode=categories[it].code;e.typeCode="";e.reviewed=emptySet()}
        }
        val types=eligible.filter{s.seed.typesByCode[it]?.first?.code==category}
        button(body,"Expense type: "+(s.seed.typesByCode[e.typeCode]?.second?.name?:"Choose type"),types.isNotEmpty()){
            choose("Eligible classifications",types.map{s.seed.typesByCode[it]!!.second.name}){e.typeCode=types[it];e.categoryCode=category;e.reviewed=emptySet()}
        }
        if(e.typeCode in types)line(body,"Department: "+s.department(e))
        val frequencies=RecurringFrequency.values()
        button(body,"Frequency: "+e.frequency.name){choose("Frequency",frequencies.map{it.name}){e.frequency=frequencies[it];e.reviewed=emptySet()}}
        button(body,"End of month: "+if(e.endOfMonth)"Yes" else "No",e.frequency!=RecurringFrequency.WEEKLY){perform{e.endOfMonth=!e.endOfMonth;e.reviewed=emptySet()}}
        taxControls(e)
        listOf("Agreement name","Amount (₹)").forEach{k->field(body,k,e.fields.getValue(k)){e.fields[k]=it;e.reviewed=emptySet()}}
        listOf("Start date (YYYY-MM-DD)","First due date (YYYY-MM-DD)","End date (optional)").forEach{k->
            field(body,k,e.fields.getValue(k),10){e.fields[k]=it;e.reviewed=emptySet()}
            button(body,"Choose "+when(k){"Start date (YYYY-MM-DD)"->"starting date";"First due date (YYYY-MM-DD)"->"first due date";else->"end date"}){
                val date=runCatching{java.time.LocalDate.parse(e.fields.getValue(k))}.getOrDefault(s.today())
                android.app.DatePickerDialog(host,{_,year,month,day->perform{
                    val selected=java.time.LocalDate.of(year,month+1,day)
                    e.fields[k]=selected.toString();e.reviewed=emptySet()
                    if(k=="First due date (YYYY-MM-DD)"&&!e.endOfMonth)e.fields["Due day (1–31)"]=selected.dayOfMonth.toString()
                }},date.year,date.monthValue-1,date.dayOfMonth).show()
            }
        }
        val optional=LinearLayout(host).apply{orientation=VERTICAL;visibility=if(e.showAdvanced)VISIBLE else GONE}
        button(body,"More contract details"){e.showAdvanced=!e.showAdvanced;optional.visibility=if(e.showAdvanced)VISIBLE else GONE}
        e.fields.filterKeys{it !in setOf("Agreement name","Amount (₹)","Start date (YYYY-MM-DD)","First due date (YYYY-MM-DD)","End date (optional)")}.forEach{(k,v)->
            field(optional,k,v){e.fields[k]=it;e.reviewed=emptySet()}
        }
        body.addView(optional)
        field(body,"Audit reason",e.reason,300){e.reason=it}
        field(body,"Duplicate review reason",e.reviewReason,300){e.reviewReason=it}
        button(body,"Preview schedule"){try{
            val rows=s.draftForecast()
            dialog=MaterialAlertDialogBuilder(host).setTitle("Contractual forecast only")
                .setMessage(rows.joinToString("\n"){it.dueDate.toString()+" | "+money(it.amountPaise)})
                .setPositiveButton("Close",null).create().also{it.show()}
        }catch(ex:Exception){message.text=ex.message?:"Check draft values"}}
        button(body,"Review duplicate agreements"){try{
            val matches=s.candidates()
            dialog=MaterialAlertDialogBuilder(host).setTitle("Duplicate review")
                .setMessage(if(matches.isEmpty())"No current duplicate candidates" else s.candidateLabels(matches).joinToString("\n"))
                .setNegativeButton("Cancel",null).setPositiveButton("Acknowledge"){_,_->e.reviewed=matches;message.text="Review recorded; enter reason if candidates exist"}
                .create().also{it.show()}
        }catch(ex:Exception){message.text=ex.message?:"Check draft values"}}
        button(body,if(s.isSuccessorEditor())"Save linked successor" else "Save demo draft"){perform{s.save()}}
    }
    private fun taxControls(e:RecurringDraftEditor){
        val treatments=RecurringTaxTreatment.values()
        button(body,"Tax declaration: "+e.treatment.name){choose("Tax declaration (metadata only)",treatments.map{it.name}){
            e.treatment=treatments[it];e.basis=when(e.treatment){RecurringTaxTreatment.NON_GST->RecurringAmountBasis.NOT_APPLICABLE;else->RecurringAmountBasis.UNKNOWN}
            if(e.treatment in setOf(RecurringTaxTreatment.UNKNOWN,RecurringTaxTreatment.REVIEW_REQUIRED,RecurringTaxTreatment.NON_GST))e.fields["Declared rate (%)"]=""
        }}
        val bases=RecurringAmountBasis.values()
        button(body,"Amount basis: "+e.basis.name){choose("Declared amount basis",bases.map{it.name}){e.basis=bases[it]}}
    }
    private fun actionEditor(s:RecurringScreenSession,e:RecurringActionEditor){
        button(body,"Back without saving"){perform{s.back()}}
        line(body,e.action.label+" — "+e.record.profile.name)
        line(body,"DEMO configuration only — no bill or payment will be created.")
        when(e.action){
            RecurringUiAction.ACTIVATE->{
                line(body,"Activation reserves vendor eligibility but does not post an expense.")
                field(body,"Duplicate review reason",e.reviewReason,300){e.reviewReason=it}
                button(body,"Review duplicate agreements"){try{
                    val matches=s.actionCandidates()
                    dialog=MaterialAlertDialogBuilder(host).setTitle("Duplicate review")
                        .setMessage(if(matches.isEmpty())"No current duplicate candidates" else s.candidateLabels(matches).joinToString("\n"))
                        .setNegativeButton("Cancel",null).setPositiveButton("Acknowledge"){_,_->e.reviewed=matches;message.text="Review recorded"}
                        .create().also{it.show()}
                }catch(ex:Exception){message.text=ex.message?:"Unable to review"}}
            }
            RecurringUiAction.STOP->{
                line(body,"First excluded due must be a future schedule boundary. Vendor stays protected until closure.")
                field(body,"First excluded due (YYYY-MM-DD)",e.date,10){e.date=it}
            }
            RecurringUiAction.REVISE->{
                line(body,"Future scheduled date only. Prior terms remain in history.")
                field(body,"Effective date (YYYY-MM-DD)",e.date,10){e.date=it}
                taxControls(e.terms)
                listOf("Amount (₹)","Declared rate (%)","SAC/HSN","Tax review note","Reference").forEach{k->
                    field(body,k,e.terms.fields.getValue(k)){e.terms.fields[k]=it}
                }
            }
            RecurringUiAction.CLOSE->line(body,"Final closure releases the vendor dependency, not historical records.")
            RecurringUiAction.CANCEL->line(body,"Only eligible draft or future agreements can be cancelled. History remains.")
            RecurringUiAction.CANCEL_REVISION->line(body,"Remove the pending terms from the forecast, retaining revision history.")
        }
        field(body,"Audit reason",e.reason,300){e.reason=it}
        button(body,"Confirm "+e.action.label.lowercase(java.util.Locale.ROOT)){perform{s.saveAction()}}
    }
}
