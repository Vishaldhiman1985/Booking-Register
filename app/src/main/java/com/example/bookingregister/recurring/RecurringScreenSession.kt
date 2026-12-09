package com.example.bookingregister.recurring

import com.example.bookingregister.catalogue.*
import com.example.bookingregister.vendor.*
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Presentation state, independent from Android Views. Shared synthetic workspace only. */
internal class RecurringScreenSession(
    val seed:CatalogueSeed,val scopes:List<CatalogueScope>,val workspace:RecurringPreviewWorkspace,
    private val settings:(CatalogueScope)->ScopedCatalogueSettings,
    private val clock:()->LocalDate={LocalDate.now(ZoneId.of("Asia/Kolkata"))}
){
    private val repo=workspace.agreements
    var scopeIndex=0; private set
    var query=""; private set
    var status:AgreementStatus?=null; private set
    var typeCode:String?=null; private set
    var selected:RecurringKey?=null; private set
    var editor:RecurringDraftEditor?=null; private set
    var actionEditor:RecurringActionEditor?=null; private set
    private var successorOf:AgreementRecord?=null
    var forecastFrom=""; private set
    var forecastThrough=""; private set
    var forecastFromInput=""
    var forecastThroughInput=""
    private var forecastAfter:Long?=null
    private val forecastPrior=mutableListOf<Long?>()
    var scroll=0
    private var listScroll=0
    private var detailScroll=0
    private var propertyIndex=0
    private var after:String?=null
    private val prior=mutableListOf<Pair<Int,String?>>()
    var historyAfter=0L; private set
    val editable get()=scopeIndex<scopes.size
    fun today()=clock()
    fun filters(scope:Int=scopeIndex,text:String=query,statusFilter:AgreementStatus?=status,type:String?=typeCode){
        require(scope in 0..scopes.size&&text.length<=100)
        if(scope==scopeIndex&&text==query&&statusFilter==status&&type==typeCode)return
        scopeIndex=scope;query=text;status=statusFilter;typeCode=type
        propertyIndex=if(editable)scopeIndex else 0;after=null;prior.clear();selected=null;editor=null;actionEditor=null;successorOf=null
        historyAfter=0;scroll=0;listScroll=0;detailScroll=0
    }
    fun page()=repo.page(scopes[propertyIndex],query.trim(),status,typeCode,after,20)
    fun hasNext()=page().nextAfterId!=null||!editable&&propertyIndex<scopes.lastIndex
    fun hasPrevious()=prior.isNotEmpty()
    fun next(){
        if(!hasNext())return
        prior.add(propertyIndex to after);val n=page().nextAfterId
        if(n==null){propertyIndex++;after=null}else after=n
        scroll=0;listScroll=0;selected=null
    }
    fun previous(){
        if(prior.isEmpty())return
        val (p,a)=prior.removeAt(prior.lastIndex);propertyIndex=p;after=a;scroll=0;listScroll=0;selected=null
    }
    fun select(key:RecurringKey){
        require(page().rows.any{it.key==key})
        selected=key;editor=null;actionEditor=null;successorOf=null;historyAfter=0;listScroll=scroll;detailScroll=0;scroll=0
        resetForecast(requireNotNull(detail()))
    }
    fun detail()=selected?.let(repo::get)
    fun vendorName(r:AgreementRecord)=workspace.vendors.get(VendorKey(r.key.scope,r.profile.vendorId))?.profile?.name?:r.profile.vendorId
    fun reviewRequired(r:AgreementRecord)=r.status in setOf(AgreementStatus.DRAFT,AgreementStatus.ACTIVE)&&repo.reviewRequired(r.key)
    fun nextPlanned(r:AgreementRecord):AgreementForecastRow?{
        if(r.status==AgreementStatus.CLOSED||r.status==AgreementStatus.CANCELLED)return null
        val day=today();return repo.forecast(r.key,day,minOf(day.plusDays(365),LocalDate.of(9998,12,31)),1).rows.firstOrNull()
    }
    fun history()=selected?.let{repo.history(it,historyAfter,20)}
    fun moreHistory(){history()?.nextAfterRevision?.let{historyAfter=it}}
    private fun resetForecast(r:AgreementRecord){
        val from=r.profile.schedule.firstDueDate
        forecastFrom=from.toString();forecastThrough=minOf(from.plusDays(365),LocalDate.of(9998,12,31)).toString()
        forecastFromInput=forecastFrom;forecastThroughInput=forecastThrough;forecastAfter=null;forecastPrior.clear()
    }
    fun applyForecast(){
        val from=LocalDate.parse(forecastFromInput.trim());val through=LocalDate.parse(forecastThroughInput.trim())
        RecurringForecast.validDate(from);RecurringForecast.validDate(through)
        require(!through.isBefore(from)&&java.time.temporal.ChronoUnit.DAYS.between(from,through)<=365){"Choose a window of up to 366 days"}
        forecastFrom=from.toString();forecastThrough=through.toString();forecastAfter=null;forecastPrior.clear()
    }
    fun forecast(r:AgreementRecord)=repo.forecast(r.key,LocalDate.parse(forecastFrom),LocalDate.parse(forecastThrough),20,forecastAfter)
    fun nextForecast(){forecast(requireNotNull(detail())).nextAfterSlot?.let{forecastPrior.add(forecastAfter);forecastAfter=it}}
    fun previousForecast(){if(forecastPrior.isNotEmpty())forecastAfter=forecastPrior.removeAt(forecastPrior.lastIndex)}
    fun hasPreviousForecast()=forecastPrior.isNotEmpty()
    private fun canEdit(key:RecurringKey)=editable&&key.scope==scopes[scopeIndex]
    fun back(){
        if(editor!=null||actionEditor!=null){editor=null;actionEditor=null;successorOf=null;scroll=if(selected==null)listScroll else detailScroll}
        else {selected=null;scroll=listScroll}
    }
    fun startEdit(record:AgreementRecord?=null){
        require(editable&&(record==null||canEdit(record.key)&&record.status==AgreementStatus.DRAFT))
        if(record==null)listScroll=scroll else detailScroll=scroll
        val key=record?.key?:RecurringKey(scopes[scopeIndex],"recurring_"+UUID.randomUUID())
        successorOf=null;actionEditor=null
        editor=RecurringDraftEditor(key,record?.revision?:0,record?.profile,today());scroll=0
    }
    fun vendors(e:RecurringDraftEditor)=workspace.vendors.page(e.key.scope,visibility=VendorVisibility.ACTIVE,limit=100).rows
        .filter{types(e,it).isNotEmpty()}
    fun types(e:RecurringDraftEditor,v:VendorRecord?=e.vendorId.takeIf{it.isNotEmpty()}?.let{workspace.vendors.get(VendorKey(e.key.scope,it))}):List<String>{
        if(v==null)return emptyList()
        val prefs=settings(e.key.scope)
        return v.profile.typeCodes.filter{code->VendorPolicy.selectable(seed,v.key,prefs,v.profile,v.archived,code)&&
            !CataloguePolicy.effectiveType(seed,code,prefs).stockable}.sorted()
    }
    fun department(e:RecurringDraftEditor)=CataloguePolicy.effectiveType(seed,e.typeCode,settings(e.key.scope)).department
    fun profile(e:RecurringDraftEditor):AgreementProfile{
        require(canEdit(e.key))
        require(e.typeCode in types(e)){"Choose an eligible vendor and expense type"}
        val p=CataloguePolicy.effectiveType(seed,e.typeCode,settings(e.key.scope))
        return e.profile(p.department)
    }
    fun draftForecast():List<RecurringOccurrence>{
        val e=requireNotNull(editor);val p=profile(e)
        return RecurringForecast.page(e.key,p.schedule,listOf(p.initial.amountTerm()),p.schedule.firstDueDate,
            minOf(p.schedule.firstDueDate.plusDays(365),LocalDate.of(9998,12,31)),12).rows
    }
    fun candidates():Set<AgreementCandidate>{
        val e=requireNotNull(editor);return repo.candidates(e.key,profile(e))
    }
    fun candidateLabels(c:Set<AgreementCandidate>)=c.map{(repo.get(it.key)?.profile?.name?:it.key.id)+" (revision "+it.revision+")"}.sorted()
    fun isSuccessorEditor()=successorOf!=null
    fun successorNeedsCutoff()=successorOf?.status==AgreementStatus.ACTIVE
    fun startSuccessor(){
        val old=requireNotNull(detail());require(canEdit(old.key)&&old.successor==null)
        require(old.status in setOf(AgreementStatus.ACTIVE,AgreementStatus.CLOSED,AgreementStatus.CANCELLED))
        require(old.status!=AgreementStatus.ACTIVE||old.stopFrom==null){"Agreement already has a scheduled stop"}
        detailScroll=scroll;successorOf=old;actionEditor=null
        val e=RecurringDraftEditor(RecurringKey(old.key.scope,"recurring_"+UUID.randomUUID()),0,
            old.profile.copy(initial=old.terms.last()),today())
        e.fields["Start date (YYYY-MM-DD)"]="";e.fields["First due date (YYYY-MM-DD)"]="";e.fields["End date (optional)"]=""
        editor=e;scroll=0
    }
    fun save(){
        val e=requireNotNull(editor);val p=profile(e);val matches=repo.candidates(e.key,p)
        val review=if(matches.isEmpty())null else AgreementReview(e.reviewed,e.reviewReason.trim())
        val old=successorOf
        if(old==null)repo.save(e.key,e.operationId,e.revision,"demo-actor",today(),e.reason.trim(),AgreementChange.SaveDraft(p,review))
        else{
            require(canEdit(old.key))
            val cutoff=if(old.status==AgreementStatus.ACTIVE)LocalDate.parse(e.cutoff.trim()) else null
            repo.save(old.key,e.operationId,old.revision,"demo-actor",today(),e.reason.trim(),AgreementChange.LinkSuccessor(e.key,p,cutoff,review))
        }
        selected=e.key;editor=null;successorOf=null;historyAfter=0;scroll=0;detailScroll=0;resetForecast(requireNotNull(detail()))
    }
    fun actions(r:AgreementRecord):List<RecurringUiAction>{
        if(!canEdit(r.key))return emptyList()
        val day=today()
        return when(r.status){
            AgreementStatus.DRAFT->listOf(RecurringUiAction.ACTIVATE,RecurringUiAction.CANCEL)
            AgreementStatus.ACTIVE->buildList{
                val pending=r.terms.size>1&&r.terms.last().effectiveDate>day
                if(pending)add(RecurringUiAction.CANCEL_REVISION) else add(RecurringUiAction.REVISE)
                if(r.stopFrom==null)add(RecurringUiAction.STOP)
                if(r.stopFrom?.let{day>=it}==true||r.profile.schedule.endDate?.let{day>it}==true)add(RecurringUiAction.CLOSE)
                if(day<r.profile.schedule.firstDueDate&&r.successor==null)add(RecurringUiAction.CANCEL)
            }
            else->emptyList()
        }
    }
    fun canLink(r:AgreementRecord)=canEdit(r.key)&&r.successor==null&&
        (r.status==AgreementStatus.CLOSED||r.status==AgreementStatus.CANCELLED||r.status==AgreementStatus.ACTIVE&&r.stopFrom==null)
    fun startAction(action:RecurringUiAction){
        val r=requireNotNull(detail());require(action in actions(r))
        detailScroll=scroll;editor=null;successorOf=null;actionEditor=RecurringActionEditor(r,action,today());scroll=0
    }
    fun actionCandidates():Set<AgreementCandidate>{
        val e=requireNotNull(actionEditor);require(e.action==RecurringUiAction.ACTIVATE&&canEdit(e.record.key))
        return repo.candidates(e.record.key,e.record.profile)
    }
    fun saveAction(){
        val e=requireNotNull(actionEditor);require(canEdit(e.record.key))
        val change=when(e.action){
            RecurringUiAction.ACTIVATE->{
                val matches=actionCandidates()
                AgreementChange.Activate(if(matches.isEmpty())null else AgreementReview(e.reviewed,e.reviewReason.trim()))
            }
            RecurringUiAction.CANCEL->AgreementChange.Cancel
            RecurringUiAction.CLOSE->AgreementChange.FinalizeClose
            RecurringUiAction.STOP->AgreementChange.ScheduleStop(LocalDate.parse(e.date.trim()))
            RecurringUiAction.REVISE->AgreementChange.Revise(e.terms.terms(LocalDate.parse(e.date.trim())))
            RecurringUiAction.CANCEL_REVISION->AgreementChange.CancelRevision
        }
        repo.save(e.record.key,e.operationId,e.record.revision,"demo-actor",today(),e.reason.trim(),change)
        actionEditor=null;historyAfter=0;scroll=0;detailScroll=0;resetForecast(requireNotNull(detail()))
    }
    fun followLink(key:RecurringKey){
        require(key.scope==requireNotNull(selected).scope&&repo.get(key)!=null)
        selected=key;historyAfter=0;scroll=0;resetForecast(requireNotNull(detail()))
    }
}
internal class RecurringDraftEditor(val key:RecurringKey,val revision:Long,p:AgreementProfile?,today:LocalDate){
    val operationId="recurring-"+UUID.randomUUID()
    var vendorId=p?.vendorId.orEmpty()
    var typeCode=p?.typeCode.orEmpty()
    var categoryCode=""
    var showAdvanced=false
    var frequency=p?.schedule?.frequency?:RecurringFrequency.MONTHLY
    var endOfMonth=p?.schedule?.endOfMonth?:false
    var treatment=p?.initial?.tax?.treatment?:RecurringTaxTreatment.UNKNOWN
    var basis=p?.initial?.tax?.amountBasis?:RecurringAmountBasis.UNKNOWN
    val fields=linkedMapOf("Agreement name" to p?.name.orEmpty(),"Amount (₹)" to (p?.initial?.amountPaise?.let{BigDecimal.valueOf(it,2).toPlainString()}?:""),
        "Start date (YYYY-MM-DD)" to (p?.schedule?.startDate?:today).toString(),
        "First due date (YYYY-MM-DD)" to (p?.schedule?.firstDueDate?:today).toString(),
        "End date (optional)" to (p?.schedule?.endDate?.toString()?:""),"Due day (1–31)" to (p?.schedule?.anchorDay?.toString()?:today.dayOfMonth.toString()),
        "Declared rate (%)" to (p?.initial?.tax?.declaredRateBps?.let{BigDecimal.valueOf(it.toLong(),2).toPlainString()}?:""),
        "SAC/HSN" to p?.initial?.tax?.sacHsn.orEmpty(),"Tax review note" to p?.initial?.tax?.reviewNote.orEmpty(),
        "Reference" to p?.initial?.reference.orEmpty(),"Fixed contract reason if required" to p?.variableReason.orEmpty(),"Notes" to p?.notes.orEmpty())
    var cutoff=""
    var reason=""
    var reviewed=emptySet<AgreementCandidate>()
    var reviewReason=""
    fun profile(department:String):AgreementProfile{
        fun value(k:String)=fields.getValue(k).trim()
        val first=LocalDate.parse(value("First due date (YYYY-MM-DD)"))
        val weekly=frequency==RecurringFrequency.WEEKLY
        val schedule=RecurringSchedule(LocalDate.parse(value("Start date (YYYY-MM-DD)")),first,
            value("End date (optional)").takeIf{it.isNotEmpty()}?.let(LocalDate::parse),frequency,
            if(weekly)null else if(endOfMonth)31 else value("Due day (1–31)").toInt(),!weekly&&endOfMonth)
        return AgreementProfile(value("Agreement name"),vendorId,typeCode,department,schedule,
            terms(first),value("Fixed contract reason if required"),value("Notes"))
    }
    fun terms(date:LocalDate):RecurringTerms{
        fun value(k:String)=fields.getValue(k).trim()
        val amount=exactHundredths(value("Amount (₹)"))
        val rate=value("Declared rate (%)").takeIf{it.isNotEmpty()}?.let{exactHundredths(it).also{n->require(n<=10000)}.toInt()}
        val tax=RecurringTaxDeclaration(treatment,basis,rate,value("SAC/HSN"),value("Tax review note"))
        return RecurringTerms(date,amount,tax,value("Reference"))
    }
    companion object{
        fun exactHundredths(text:String):Long{
            require(text.length<=24&&Regex("[0-9]+(\\.[0-9]{1,2})?").matches(text)){"Enter a number with up to two decimal places"}
            val n=BigDecimal(text).movePointRight(2)
            require(n<=BigDecimal("9007199254740991")){"Amount too large"}
            return n.longValueExact()
        }
    }
}

internal enum class RecurringUiAction(val label:String){
    ACTIVATE("Activate agreement"),REVISE("Revise future terms"),CANCEL_REVISION("Cancel pending revision"),
    STOP("Schedule termination"),CLOSE("Finalize closure"),CANCEL("Cancel agreement")
}
internal class RecurringActionEditor(val record:AgreementRecord,val action:RecurringUiAction,today:LocalDate){
    val operationId="recurring-"+UUID.randomUUID()
    val terms=RecurringDraftEditor(record.key,record.revision,record.profile.copy(initial=record.terms.last()),today)
    var date=""
    var reason=""
    var reviewed=emptySet<AgreementCandidate>()
    var reviewReason=""
}
