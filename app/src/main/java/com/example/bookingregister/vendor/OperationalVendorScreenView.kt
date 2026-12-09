package com.example.bookingregister.vendor

import android.content.DialogInterface
import android.text.InputFilter
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.example.bookingregister.catalogue.CatalogueSeed
import com.example.bookingregister.masters.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctionsException
import kotlinx.coroutines.*
import java.util.UUID

/** Operational master only. Every page and mutation is server-confirmed; no synthetic fallback. */
internal class OperationalVendorScreenView(
    private val host:AppCompatActivity,
    private val binding:MasterScopeBinding,
    private val propertyName:(String)->String,
    private val transport:MasterCallableTransport=FirebaseMasterTransport(host.packageName),
    private val loadSeed:suspend ()->CatalogueSeed={withContext(Dispatchers.IO){CatalogueSeed.load(host.applicationContext)}}
):LinearLayout(host) {
    private val repo=OperationalVendorRepository(MasterGateway(binding,transport))
    private val header=LinearLayout(host).apply{orientation=VERTICAL}
    private val body=LinearLayout(host).apply{orientation=VERTICAL}
    private val scroll=ScrollView(host).apply{addView(body)}
    private val message=TextView(host).apply{accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
    private var lease:MasterSelection?=null
    private var seed:CatalogueSeed?=null
    private var page:OperationalVendorPage?=null
    private var detail:OperationalVendorRow?=null
    private var editor:VendorEditor?=null
    private var history:OperationalVendorHistoryPage?=null
    private var openingEditor:OpeningEditor?=null
    private var openingLoaded=false
    private var opening:VendorOpeningPreview?=null
    private data class PendingOpening(val key:VendorKey,val operation:String,val draft:VendorOpeningPreview)
    private var pendingOpening:PendingOpening?=null
    private var submittedQuery=""
    private var query=""
    private var archived:Boolean?=false
    private var cursor:OperationalVendorCursor?=null
    private val prior=mutableListOf<OperationalVendorCursor?>()
    private var job:Job?=null
    private var generation=0L
    private var busy=false
    private var dialog:androidx.appcompat.app.AlertDialog?=null
    private var active=false
    private var auth:FirebaseAuth?=null
    private val authListener=FirebaseAuth.AuthStateListener{if(active&&!sessionValid())scopeChanged()}
    private data class Pending(val key:VendorKey,val revision:Long,val operation:String,
        val profile:VendorProfile?,val reason:String,val review:VendorDuplicateReview?,val archive:Boolean?)
    private var pending:Pending?=null
    private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
    init {
        orientation=VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8))
        addView(TextView(host).apply{text="Vendors";textSize=22f})
        addView(header);addView(message);addView(scroll,LayoutParams(-1,0,1f))
    }
    private fun sessionValid()=lease?.let{binding.selection.value===it&&transport.matchesSession(it.uid)}==true
    fun open(){
        if(active)return
        active=true
        if(transport is FirebaseMasterTransport) {
            auth=runCatching{FirebaseAuth.getInstance()}.getOrNull()
            auth?.addAuthStateListener(authListener)
        }
        scopeChanged()
    }
    fun scopeChanged(){
        if(!active)return
        val next=binding.selection.value
        if(lease===next&&sessionValid())return
        clear()
        lease=next?.takeIf{transport.matchesSession(it.uid)}
        render()
        if(lease!=null)load()
    }
    private fun clear(){
        generation++;job?.cancel();job=null;busy=false
        dialog?.dismiss();dialog=null
        page=null;detail=null;editor=null;pending=null;query="";submittedQuery="";archived=false;cursor=null;prior.clear()
        clearDetailExtras();pendingOpening=null
        message.text=""
    }
    private fun clearDetailExtras(){history=null;openingEditor=null;opening=null;openingLoaded=false}
    fun hide(){
        active=false;auth?.removeAuthStateListener(authListener);auth=null
        clear();lease=null;header.removeAllViews();body.removeAllViews();visibility=GONE
    }
    override fun onDetachedFromWindow(){hide();super.onDetachedFromWindow()}
    fun backWithin():Boolean{
        if(busy)return true
        if(pending!=null||pendingOpening!=null){message.text="Save result unconfirmed. Retry the same operation or refresh before continuing.";return true}
        if(openingEditor!=null){openingEditor=null;render();return true}
        if(editor==null&&detail==null)return false
        if(editor!=null){editor=null;render()}else{detail=null;load()}
        return true
    }
    private fun line(parent:LinearLayout,textValue:String){
        parent.addView(TextView(host).apply{text=textValue;setPadding(0,dp(4),0,dp(4))})
    }
    private fun button(parent:LinearLayout,label:String,enabled:Boolean=true,action:()->Unit){
        parent.addView(Button(host).apply{text=label;minimumHeight=dp(48);isEnabled=enabled&&!busy
            setOnClickListener{if(isEnabled&&isShown){if(sessionValid())action() else scopeChanged()}}})
    }
    private fun field(parent:LinearLayout,label:String,value:String,max:Int,change:(String)->Unit):EditText{
        return EditText(host).apply{hint=label;contentDescription=label;isSingleLine=true
            minimumHeight=dp(48);filters=arrayOf(InputFilter.LengthFilter(max));setText(value)
            isEnabled=!busy;doAfterTextChanged{change(it?.toString().orEmpty())}
            parent.addView(this)}
    }
    private fun launchWork(task:suspend (MasterSelection)->Unit){
        val l=lease?:return
        if(busy||!sessionValid())return
        val token=++generation;busy=true;message.text="Working…";render()
        job=host.lifecycleScope.launch{
            try {
                task(l)
                if(token==generation&&sessionValid())message.text=""
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if(token==generation&&sessionValid()){
                    message.text=if(pending!=null||pendingOpening!=null)"Save not confirmed. Retry the same operation or refresh and check the vendor."
                        else if(e is FirebaseFunctionsException&&e.code==FirebaseFunctionsException.Code.PERMISSION_DENIED)
                            "You do not have access to this property or action."
                        else if(e is FirebaseFunctionsException&&e.code==FirebaseFunctionsException.Code.FAILED_PRECONDITION)
                            "Service or record requires review. No local save was made."
                        else "Unable to complete request. Check your connection or entered values and retry."
                }
            }finally{
                if(token==generation){busy=false
                    if(active&&sessionValid())render()else if(active)scopeChanged()
                }
            }
        }
    }
    private fun load(){
        page=null;detail=null;clearDetailExtras()
        launchWork{l->
            val loaded=seed?:loadSeed()
            val result=repo.search(l,submittedQuery,archived,cursor)
            binding.requireCurrent(l);seed=loaded;page=result
        }
    }
    private fun resetList(){submittedQuery=query.trim();cursor=null;prior.clear();load()}
    private fun render(){
        header.removeAllViews();body.removeAllViews()
        val l=lease
        if(l==null||!sessionValid()){line(body,"Select an available property and sign in to view vendors.");return}
        line(header,l.selectedPropertyId?.let(propertyName)?:"All Properties — read only")
        if(pending!=null){
            line(body,"A save is awaiting confirmation.")
            button(body,"Retry same save"){submit(requireNotNull(pending))}
            button(body,"Refresh and check vendor"){
                dialog=MaterialAlertDialogBuilder(host).setTitle("Check saved record")
                    .setMessage("The previous request may have succeeded. Refresh the list and check the vendor before creating another.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Refresh"){_,_->pending=null;editor=null;resetList()}.show()
            }
            return
        }
        if(pendingOpening!=null){
            line(body,"Opening preparation save awaiting confirmation.")
            button(body,"Retry same save"){submitOpening(requireNotNull(pendingOpening))}
            button(body,"Refresh opening preparation"){
                dialog=MaterialAlertDialogBuilder(host).setTitle("Check saved preparation")
                    .setMessage("The previous request may have succeeded. Check the current preparation before changing it.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Refresh"){_,_->
                        val key=requireNotNull(pendingOpening).key
                        pendingOpening=null;openingEditor=null;openingLoaded=false;opening=null
                        launchWork{l->opening=repo.opening(l,key);openingLoaded=true}
                    }.show()
            }
            return
        }
        if(openingEditor!=null){showOpening(requireNotNull(openingEditor));return}
        if(editor!=null){showEditor(requireNotNull(editor));return}
        if(detail!=null){showDetail(requireNotNull(detail));return}
        field(header,"Search vendor name",query,100){query=it}
        button(header,"Search / Refresh"){query=query.trim();resetList()}
        button(header,when(archived){false->"Active vendors";true->"Archived vendors";null->"All vendors"}){
            dialog=MaterialAlertDialogBuilder(host).setTitle("Vendor status")
                .setItems(arrayOf("Active","Archived","All")){_,i->archived=listOf(false,true,null)[i];resetList()}.show()
        }
        if(l.selectedPropertyId==null)line(body,"Choose one property to add or change a vendor.")
        button(body,"Recurring Contracts",false){}
        line(body,"Recurring Contracts connection is not enabled yet.")
        button(body,"Add vendor",l.selectedPropertyId!=null&&page!=null&&seed!=null){
            editor=VendorEditor(VendorKey(l.writeScope(),"vendor_"+UUID.randomUUID()),0,VendorProfile(""));render()
        }
        val data=page
        if(data==null){line(body,if(busy)"Loading vendors…" else "Vendor records unavailable.");return}
        if(data.rows.isEmpty())line(body,if(data.next==null&&cursor==null)"No matching vendors" else "No matching vendors on this page")
        data.rows.forEach{row->
            val label=row.name+(if(l.selectedPropertyId==null)" — "+propertyName(row.key.scope.propertyId) else "")+
                if(row.archived)" — Archived" else ""
            button(body,label){launchWork{current->detail=repo.read(current,row.key)?:error("Vendor unavailable")}}
        }
        button(body,"Previous page",prior.isNotEmpty()){cursor=prior.removeAt(prior.lastIndex);load()}
        button(body,"Next page",data.next!=null){prior.add(cursor);cursor=data.next;load()}
    }
    private fun showDetail(r:OperationalVendorRow){
        button(body,"Back to vendors"){detail=null;load()}
        line(body,r.name);line(body,if(r.archived)"Archived" else "Active")
        line(body,"Mobile: "+r.mobile.ifBlank{"Not provided"})
        line(body,"GST: "+when(r.gstStatus){VendorGstStatus.REGISTERED->"Registered";VendorGstStatus.UNREGISTERED->"Non-GST";else->"Not confirmed"})
        line(body,"Expense types: "+r.typeCodes.sorted().joinToString{seed?.typesByCode?.get(it)?.second?.name?:it})
        r.fullProfile?.let{p->
            listOf("GSTIN" to p.gstin,"Contact" to p.contactPerson,"Alternate mobile" to p.alternateMobile,
                "Email" to p.email,"Address" to p.address,"State" to p.state,"PAN" to p.pan,
                "Credit days" to p.creditDays?.toString().orEmpty(),"Notes" to p.notes)
                .filter{it.second.isNotBlank()}.forEach{line(body,it.first+": "+it.second)}
        }?:line(body,"Restricted tax details")
        val write=lease?.selectedPropertyId==r.key.scope.propertyId
        button(body,"Edit vendor",write&&!r.archived&&r.fullProfile!=null){
            editor=VendorEditor(r.key,r.revision,requireNotNull(r.fullProfile));render()
        }
        button(body,if(r.archived)"Restore vendor" else "Archive vendor",write){
            askReason(if(r.archived)"Restore vendor" else "Archive vendor","Existing history is retained."){reason->
                submit(Pending(r.key,r.revision,"vendor-"+UUID.randomUUID(),null,reason,null,!r.archived))
            }
        }
        button(body,"Revision history"){
            launchWork{l->history=repo.history(l,r.key)}
        }
        history?.let{h->
            if(h.rows.isEmpty())line(body,"No history available")
            h.rows.forEach{row->
                line(body,"Revision "+row.record.revision+" — "+row.record.name+" — "+
                    (if(row.record.archived)"Archived" else "Active")+(row.reason?.let{" — "+it}.orEmpty()))
            }
            if(h.next!=null)button(body,"Older revisions"){launchWork{l->history=repo.history(l,r.key,h.next)}}
        }
        button(body,"Opening balance preparation"){
            launchWork{l->opening=repo.opening(l,r.key);openingLoaded=true}
        }
        if(openingLoaded){
            line(body,"Preparation only — not a posted balance")
            val old=opening
            line(body,if(old==null)"No preparation recorded" else
                "Payable: "+VendorOpeningPreviewPolicy.format(old.payablePaise).ifBlank{"Unknown"}+
                " | Advance: "+VendorOpeningPreviewPolicy.format(old.advancePaise).ifBlank{"Unknown"}+
                " | As of: "+old.effectiveDate)
            button(body,"Prepare opening balance",write&&!r.archived){
                openingEditor=OpeningEditor(r.key,r.revision,old);render()
            }
        }
    }
    private fun showEditor(e:VendorEditor){
        val catalog=seed?:return
        button(body,"Cancel"){editor=null;render()}
        line(body,if(e.revision==0L)"Add vendor" else "Edit vendor")
        fun input(label:String,max:Int)=field(body,label,e.fields.getValue(label),max){e.fields[label]=it}
        input("Name",100)
        input("Mobile",32).inputType=android.text.InputType.TYPE_CLASS_PHONE
        line(body,"GST registration")
        val group=RadioGroup(host).apply{orientation=RadioGroup.VERTICAL}
        val non=RadioButton(host).apply{id=View.generateViewId();text="Non-GST";isEnabled=!busy;isChecked=e.gstStatus==VendorGstStatus.UNREGISTERED}
        val gst=RadioButton(host).apply{id=View.generateViewId();text="GST registered";isEnabled=!busy;isChecked=e.gstStatus==VendorGstStatus.REGISTERED}
        group.addView(non);group.addView(gst);body.addView(group)
        val gstin=input("GSTIN",15)
        gstin.visibility=if(e.gstStatus==VendorGstStatus.REGISTERED)VISIBLE else GONE
        group.setOnCheckedChangeListener{_,id->
            e.gstStatus=if(id==gst.id)VendorGstStatus.REGISTERED else VendorGstStatus.UNREGISTERED
            gstin.visibility=if(id==gst.id)VISIBLE else GONE
            if(id!=gst.id){e.fields["GSTIN"]="";gstin.setText("")}
        }
        line(body,"CA Categories and Expense Types")
        line(body,"Select the services supplied. Availability is checked when saving.")
        catalog.expense.categories.filter{it.code!="HC01"}.forEach{category->
            val children=LinearLayout(host).apply{orientation=VERTICAL;setPadding(dp(16),0,0,0)}
            val expanded=category.code in e.expandedCategories||category.types.any{it.code in e.types}
            children.visibility=if(expanded)VISIBLE else GONE
            button(body,category.name+"  ›"){
                val open=children.visibility!=VISIBLE
                children.visibility=if(open)VISIBLE else GONE
                if(open)e.expandedCategories.add(category.code)else e.expandedCategories.remove(category.code)
            }
            category.types.forEach{type->
                children.addView(CheckBox(host).apply{text=type.name;minimumHeight=dp(48);isEnabled=!busy
                    isChecked=type.code in e.types
                    setOnCheckedChangeListener{_,checked->e.types=if(checked)e.types+type.code else e.types-type.code}})
            }
            body.addView(children)
        }
        if(e.revision!=0L)field(body,"Reason for change",e.reason,300){e.reason=it.trim()}
        val extras=LinearLayout(host).apply{orientation=VERTICAL;visibility=GONE}
        button(body,"Additional details (optional)"){extras.visibility=if(extras.visibility==VISIBLE)GONE else VISIBLE}
        e.fields.filterKeys{it !in setOf("Name","Mobile","GSTIN")}.forEach{(label,value)->
            field(extras,label,value,when(label){"Contact person","State"->100;"Alternate mobile"->32;"Email"->254;"PAN"->10;"Credit days"->4;else->500}){e.fields[label]=it}
        }
        body.addView(extras)
        button(body,"Save Vendor"){
            val profile=try{e.profile().also{
                require(it.gstStatus!=VendorGstStatus.UNKNOWN){"Select GST or Non-GST"}
                require(it.typeCodes.isNotEmpty()){"Select at least one expense type"}
                VendorPolicy.metadata(it);VendorPolicy.auditReason(e.reason,e.revision==0L)
            }}catch(ex:Exception){message.text=ex.message?:"Check vendor details";return@button}
            launchWork{l->
                val candidates=repo.checkDuplicates(l,e.key,e.revision,profile)
                val command=Pending(e.key,e.revision,e.operationId,profile,e.reason,null,null)
                if(candidates.isEmpty()){
                    pending=command;saveNow(l,command)
                }else{
                    val names=mutableListOf<String>()
                    // Resolve only actual candidates; bounded groups to avoid unbounded parallel requests.
                    for(chunk in candidates.toList().chunked(8)){
                        names+=coroutineScope{chunk.map{d->async{
                            val row=repo.read(l,d.key)?:error("Duplicate candidate changed")
                            require(row.revision==d.revision&&row.archived==d.archived)
                            row.name+if(row.archived)" (archived)" else ""
                        }}.awaitAll()}
                    }
                    binding.requireCurrent(l)
                    askReason("Possible duplicate vendors",names.joinToString("\n")+"\nCreate a separate vendor only if necessary."){reason->
                        submit(command.copy(review=VendorDuplicateReview(candidates,reason)))
                    }
                }
            }
        }
    }
    private fun showOpening(e:OpeningEditor){
        button(body,"Cancel"){openingEditor=null;render()}
        line(body,"Opening balance preparation — no financial posting. Blank means unknown; 0 means confirmed zero.")
        field(body,"Opening payable (₹)",e.payable,24){e.payable=it}.inputType=
            android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        field(body,"Opening advance (₹)",e.advance,24){e.advance=it}.inputType=
            android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        field(body,"Effective date (YYYY-MM-DD)",e.date,10){e.date=it}
        field(body,"Evidence reference",e.reference,200){e.reference=it}
        field(body,"Reason",e.reason,300){e.reason=it}
        button(body,"Save preparation only"){
            val draft=try{VendorOpeningPreview(e.revision+1,e.vendorRevision,
                VendorOpeningPreviewPolicy.amount(e.payable),VendorOpeningPreviewPolicy.amount(e.advance),
                e.date.trim(),e.reference.trim(),e.reason.trim()).also(VendorOpeningPreviewPolicy::validate)}
            catch(ex:Exception){message.text=ex.message?:"Check opening details";return@button}
            submitOpening(PendingOpening(e.key,"vendor-"+UUID.randomUUID(),draft))
        }
    }
    private fun submitOpening(command:PendingOpening){
        if(busy||!sessionValid())return
        pendingOpening=command
        launchWork{l->
            val result=repo.saveOpening(l,command.key,command.operation,command.draft)
            binding.requireCurrent(l);opening=result;openingLoaded=true;openingEditor=null;pendingOpening=null
        }
    }
    private fun askReason(title:String,description:String,confirm:(String)->Unit){
        val panel=LinearLayout(host).apply{orientation=VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(8))}
        line(panel,description)
        val reason=EditText(host).apply{hint="Reason";filters=arrayOf(InputFilter.LengthFilter(300))}
        panel.addView(reason)
        val d=MaterialAlertDialogBuilder(host).setTitle(title).setView(panel)
            .setNegativeButton("Cancel",null).setPositiveButton("Confirm",null).create()
        dialog=d;d.show()
        d.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener{
            if(!sessionValid()){d.dismiss();scopeChanged();return@setOnClickListener}
            try{VendorPolicy.auditReason(reason.text.toString().trim(),false)}catch(e:Exception){reason.error="Enter at least 5 characters";return@setOnClickListener}
            d.dismiss();confirm(reason.text.toString().trim())
        }
    }
    private fun submit(command:Pending){
        if(busy||!sessionValid())return
        pending=command;launchWork{saveNow(it,command)}
    }
    private suspend fun saveNow(l:MasterSelection,c:Pending){
        val row=if(c.profile!=null)repo.save(l,c.key,c.revision,c.operation,c.profile,c.reason,c.review)
            else repo.lifecycle(l,c.key,c.revision,c.operation,requireNotNull(c.archive),c.reason)
        binding.requireCurrent(l);pending=null;editor=null;clearDetailExtras();detail=row
    }
}
