package com.example.bookingregister.recurring

import com.example.bookingregister.catalogue.*
import com.example.bookingregister.finance.core.FinanceWireContract
import com.example.bookingregister.vendor.*
import java.time.LocalDate
import java.util.Collections

internal enum class AgreementStatus { DRAFT, ACTIVE, CLOSED, CANCELLED }
internal data class AgreementProfile(
    val name: String,val vendorId: String,val typeCode: String,val department: String,
    val schedule: RecurringSchedule,val initial: RecurringTerms,val variableReason: String="",val notes: String=""
) { override fun toString() = "AgreementProfile(redacted)" }
internal data class AgreementRecord(
    val key: RecurringKey,val revision: Long,val profile: AgreementProfile,val status: AgreementStatus,
    val terms: List<RecurringTerms>,val stopFrom: LocalDate?=null,
    val predecessor: RecurringKey?=null,val successor: RecurringKey?=null
)
internal data class AgreementCandidate(val key: RecurringKey,val revision: Long)
internal data class AgreementReview(val candidates: Set<AgreementCandidate>,val reason: String)
internal sealed interface AgreementChange {
    data class SaveDraft(val profile: AgreementProfile,val review: AgreementReview?=null): AgreementChange
    data class Activate(val review: AgreementReview?=null): AgreementChange
    data class Revise(val terms: RecurringTerms): AgreementChange
    object CancelRevision: AgreementChange
    data class ScheduleStop(val cutoff: LocalDate): AgreementChange
    object FinalizeClose: AgreementChange
    object Cancel: AgreementChange
    data class LinkSuccessor(val key: RecurringKey,val profile: AgreementProfile,val cutoff: LocalDate?,val review: AgreementReview?=null): AgreementChange
}
internal data class AgreementRevision(
    val record: AgreementRecord,val operationId: String,val actor: String,val changedOn: LocalDate,val reason: String,
    val change: AgreementChange
) { override fun toString() = "AgreementRevision(redacted)" }
internal data class AgreementPage(val rows: List<AgreementRecord>,val nextAfterId: String?)
internal data class AgreementHistoryPage(val rows: List<AgreementRevision>,val nextAfterRevision: Long?)
internal data class AgreementForecastRow(val occurrence: RecurringOccurrence,val amountBasis: RecurringAmountBasis)
internal data class AgreementForecastPage(val status: AgreementStatus,val rows: List<AgreementForecastRow>,val nextAfterSlot: Long?)

/** A single synthetic workspace; vendor and agreement writes share the vendor repository monitor.
 * No independent vendor copies, network, persistence or financial posting.
 */
internal class RecurringPreviewWorkspace(
    seed: CatalogueSeed,scopes: Set<CatalogueScope>,settings: (CatalogueScope)->ScopedCatalogueSettings
) {
    val vendors: VendorPreviewRepository
    val agreements: RecurringPreviewRepository
    init {
        lateinit var linked: RecurringPreviewRepository
        vendors=VendorPreviewRepository(seed,scopes,settings,
            archiveDependency={key-> if(linked.openTypes(key).isEmpty()) VendorArchiveDependency.CLEAR else VendorArchiveDependency.ACTIVE_AGREEMENT },
            classificationRemoval={key,removed->linked.openTypes(key).intersect(removed).isEmpty()})
        linked=RecurringPreviewRepository(seed,scopes,settings,vendors)
        agreements=linked
    }
}

/** Process-local fixture policy, serialized with vendor writes; not real authorization. */
internal class RecurringPreviewRepository(
    private val seed: CatalogueSeed,fixtureScopes: Set<CatalogueScope>,
    private val settings: (CatalogueScope)->ScopedCatalogueSettings,private val vendors: VendorPreviewRepository
) {
    private val scopes=fixtureScopes.toSet()
    private val current=mutableMapOf<RecurringKey,AgreementRecord>()
    private val revisions=mutableMapOf<RecurringKey,MutableList<AgreementRevision>>()
    private data class Operation(val key:RecurringKey,val expected:Long,val actor:String,val reason:String,
        val change:AgreementChange,val result:AgreementRevision)
    private val operations=mutableMapOf<Pair<String,String>,Operation>()
    init { require(scopes.isNotEmpty()&&scopes.all { it.organizationId.startsWith("demo-")&&it.propertyId.startsWith("demo-") }) }
    private fun scope(s:CatalogueScope){require(s in scopes){"Unknown preview scope"}}
    private fun <T> freeze(list:List<T>):List<T> = Collections.unmodifiableList(ArrayList(list))
    private fun freezeReview(review:AgreementReview?)=review?.copy(candidates=Collections.unmodifiableSet(LinkedHashSet(review.candidates)))
    private fun freezeChange(change:AgreementChange):AgreementChange=when(change){
        is AgreementChange.SaveDraft->change.copy(review=freezeReview(change.review))
        is AgreementChange.Activate->change.copy(review=freezeReview(change.review))
        is AgreementChange.LinkSuccessor->change.copy(review=freezeReview(change.review))
        else->change
    }
    private fun metadata(key:RecurringKey,p:AgreementProfile){
        RecurringTermsPolicy.text(p.name,100,1)
        require(VendorPolicy.normalizedName(p.name).isNotBlank())
        VendorKey(key.scope,p.vendorId)
        require(seed.typesByCode[p.typeCode]?.first?.code?.let{it!="HC01"}==true)
        RecurringTermsPolicy.text(p.department,100,1)
        RecurringTermsPolicy.text(p.notes,500)
        RecurringTermsPolicy.text(p.variableReason,300)
        RecurringTermsPolicy.validate(p.schedule,listOf(p.initial))
    }
    private fun eligible(key:RecurringKey,p:AgreementProfile):Boolean{
        val v=vendors.get(VendorKey(key.scope,p.vendorId))?:return false
        val prefs=settings(key.scope)
        require(prefs.scope==key.scope)
        if(!VendorPolicy.selectable(seed,v.key,prefs,v.profile,v.archived,p.typeCode))return false
        val type=CataloguePolicy.effectiveType(seed,p.typeCode,prefs)
        return !type.stockable&&type.department==p.department&&(type.costClass==CostClass.FIXED||p.variableReason.length>=5)
    }
    private fun requireEligible(key:RecurringKey,p:AgreementProfile){
        metadata(key,p);require(eligible(key,p)){"Select an active same-property vendor and eligible non-stockable classification"}
    }
    fun reviewRequired(key:RecurringKey):Boolean=synchronized(vendors){
        scope(key.scope);val r=requireNotNull(current[key])
        !eligible(key,r.profile)
    }
    fun openTypes(key:VendorKey):Set<String> = synchronized(vendors){
        scope(key.scope)
        current.values.asSequence().filter{it.key.scope==key.scope&&it.profile.vendorId==key.id&&it.status==AgreementStatus.ACTIVE}
            .map{it.profile.typeCode}.toSet()
    }
    private fun overlaps(a:RecurringSchedule,b:RecurringSchedule,stop:LocalDate?):Boolean{
        val aEnd=a.endDate?:LocalDate.of(9998,12,31)
        val bEnd=minOf(b.endDate?:LocalDate.of(9998,12,31),stop?.minusDays(1)?:LocalDate.of(9998,12,31))
        return a.firstDueDate<=bEnd&&b.firstDueDate<=aEnd
    }
    fun candidates(key:RecurringKey,p:AgreementProfile):Set<AgreementCandidate> = synchronized(vendors){
        scope(key.scope);metadata(key,p)
        val found=current.values.filter{r->
            r.key.scope==key.scope&&r.key!=key&&r.status in setOf(AgreementStatus.DRAFT,AgreementStatus.ACTIVE)&&
                overlaps(p.schedule,r.profile.schedule,r.stopFrom)&&
                (r.profile.vendorId==p.vendorId&&r.profile.typeCode==p.typeCode||
                    VendorPolicy.normalizedName(r.profile.name)==VendorPolicy.normalizedName(p.name)||
                    p.initial.reference.isNotEmpty()&&r.profile.vendorId==p.vendorId&&
                    VendorPolicy.normalizedName(r.profile.initial.reference)==VendorPolicy.normalizedName(p.initial.reference))
        }.map{AgreementCandidate(it.key,it.revision)}.toSet()
        require(found.size<=100){"Duplicate review exceeds preview limit"}
        found
    }
    private fun checkReview(key:RecurringKey,p:AgreementProfile,review:AgreementReview?){
        val found=candidates(key,p)
        require(if(found.isEmpty())review==null else review!=null&&review.candidates==found){"Review current duplicate candidates"}
        review?.let{RecurringTermsPolicy.text(it.reason,300,5)}
    }
    fun get(key:RecurringKey):AgreementRecord?=synchronized(vendors){scope(key.scope);current[key]}
    fun save(key:RecurringKey,operationId:String,expected:Long,actor:String,today:LocalDate,reason:String,
             mutation:AgreementChange):AgreementRevision=synchronized(vendors){
        scope(key.scope);FinanceWireContract.id(operationId);FinanceWireContract.id(actor)
        RecurringForecast.validDate(today);RecurringTermsPolicy.text(reason,300,5)
        require(expected in 0 until 9_007_199_254_740_990L)
        val change=freezeChange(mutation)
        val opKey=key.scope.organizationId to operationId
        operations[opKey]?.let{
            require(it.key==key&&it.expected==expected&&it.actor==actor&&it.reason==reason&&it.change==change){"Operation conflict"}
            return@synchronized it.result
        }
        val old=current[key]
        require((old?.revision?:0L)==expected){"Agreement revision changed"}
        var linked: AgreementRecord?=null
        val next=when(change){
            is AgreementChange.SaveDraft->{
                require(old==null||old.status==AgreementStatus.DRAFT)
                requireEligible(key,change.profile);checkReview(key,change.profile,change.review)
                if(old==null)require(current.keys.count{it.scope==key.scope}<100){"Demo agreement limit"}
                AgreementRecord(key,expected+1,change.profile,AgreementStatus.DRAFT,freeze(listOf(change.profile.initial)),
                    predecessor=old?.predecessor)
            }
            is AgreementChange.Activate->{
                val r=requireNotNull(old);require(r.status==AgreementStatus.DRAFT)
                requireEligible(key,r.profile);checkReview(key,r.profile,change.review)
                require(r.profile.schedule.endDate?.let{it>=today}!=false){"Agreement has ended"}
                r.copy(revision=expected+1,status=AgreementStatus.ACTIVE)
            }
            is AgreementChange.Revise->{
                val r=requireNotNull(old);require(r.status==AgreementStatus.ACTIVE)
                requireEligible(key,r.profile)
                r.copy(revision=expected+1,terms=freeze(RecurringTermsPolicy.revise(r.profile.schedule,r.terms,change.terms,today,reason,r.stopFrom)))
            }
            AgreementChange.CancelRevision->{
                val r=requireNotNull(old);require(r.status==AgreementStatus.ACTIVE)
                r.copy(revision=expected+1,terms=freeze(RecurringTermsPolicy.cancelPending(r.profile.schedule,r.terms,today,reason)))
            }
            is AgreementChange.ScheduleStop->{
                val r=requireNotNull(old);require(r.status==AgreementStatus.ACTIVE&&r.stopFrom==null)
                require(change.cutoff>today&&r.profile.schedule.isBoundary(change.cutoff))
                require(r.terms.size==1||r.terms.last().effectiveDate<change.cutoff){"Cancel conflicting revision first"}
                r.copy(revision=expected+1,stopFrom=change.cutoff)
            }
            AgreementChange.FinalizeClose->{
                val r=requireNotNull(old);require(r.status==AgreementStatus.ACTIVE)
                require(r.stopFrom?.let{today>=it}==true||r.profile.schedule.endDate?.let{today>it}==true){"Agreement is still open"}
                r.copy(revision=expected+1,status=AgreementStatus.CLOSED)
            }
            is AgreementChange.LinkSuccessor->{
                val r=requireNotNull(old)
                require(r.successor==null&&change.key.scope==key.scope&&change.key!=key&&current[change.key]==null)
                require(current.keys.count{it.scope==key.scope}<100){"Demo agreement limit"}
                requireEligible(change.key,change.profile)
                val newSchedule=change.profile.schedule
                require(newSchedule.startDate>=today){"Successor must start on or after today"}
                val stop=if(r.status==AgreementStatus.ACTIVE){
                    val cutoff=requireNotNull(change.cutoff)
                    require(r.stopFrom==null&&cutoff>today&&r.profile.schedule.isBoundary(cutoff))
                    require(newSchedule.startDate>=cutoff){"Successor cannot overlap predecessor"}
                    require(r.terms.size==1||r.terms.last().effectiveDate<cutoff){"Cancel conflicting revision first"}
                    cutoff
                }else{
                    require(r.status==AgreementStatus.CLOSED||r.status==AgreementStatus.CANCELLED)
                    require(change.cutoff==null)
                    if(r.status==AgreementStatus.CLOSED){
                        if(r.stopFrom!=null)require(newSchedule.startDate>=r.stopFrom)
                        else require(newSchedule.startDate>requireNotNull(r.profile.schedule.endDate))
                    }
                    r.stopFrom
                }
                // Conservative duplicate review includes the predecessor when the original interval overlaps.
                checkReview(change.key,change.profile,change.review)
                linked=AgreementRecord(change.key,1,change.profile,AgreementStatus.ACTIVE,
                    freeze(listOf(change.profile.initial)),predecessor=key)
                r.copy(revision=expected+1,stopFrom=stop,successor=change.key)
            }
            AgreementChange.Cancel->{
                val r=requireNotNull(old);require(r.status==AgreementStatus.DRAFT||
                    r.status==AgreementStatus.ACTIVE&&today<r.profile.schedule.firstDueDate&&r.successor==null)
                r.copy(revision=expected+1,status=AgreementStatus.CANCELLED)
            }
        }
        val event=AgreementRevision(next,operationId,actor,today,reason,change)
        current[key]=next;revisions.getOrPut(key){mutableListOf()}.add(event)
        linked?.let { successor ->
            current[successor.key]=successor
            revisions[successor.key]=mutableListOf(AgreementRevision(successor,operationId,actor,today,reason,change))
        }
        operations[opKey]=Operation(key,expected,actor,reason,change,event)
        event
    }
    /** Historical/contract forecast only. Never a payable or posting. Cancelled contracts have no occurrences. */
    fun forecast(key:RecurringKey,from:LocalDate,through:LocalDate,limit:Int=100,afterSlot:Long?=null):AgreementForecastPage=synchronized(vendors){
        scope(key.scope)
        val r=requireNotNull(current[key])
        val page=RecurringForecast.page(key,r.profile.schedule,r.terms.map{it.amountTerm()},from,through,limit,afterSlot,r.stopFrom)
        if(r.status==AgreementStatus.CANCELLED) AgreementForecastPage(r.status,emptyList(),null)
        else AgreementForecastPage(r.status,page.rows.map{row->
            AgreementForecastRow(row,r.terms.last{it.effectiveDate<=row.dueDate}.tax.amountBasis)
        },page.nextAfterSlot)
    }
    fun page(s:CatalogueScope,query:String="",status:AgreementStatus?=null,type:String?=null,after:String?=null,limit:Int=20):AgreementPage=synchronized(vendors){
        scope(s);RecurringTermsPolicy.text(query,100);require(limit in 1..100);after?.let{RecurringKey(s,it)}
        require(type==null||seed.typesByCode[type]?.first?.code?.let{it!="HC01"}==true)
        val q=VendorPolicy.normalizedName(query)
        val rows=current.values.asSequence().filter{it.key.scope==s&&(status==null||it.status==status)&&(type==null||it.profile.typeCode==type)&&(after==null||it.key.id>after)}
            .filter{r->q.isEmpty()||listOf(r.profile.name,r.terms.last().reference,vendors.get(VendorKey(s,r.profile.vendorId))?.profile?.name.orEmpty()).any{VendorPolicy.normalizedName(it).contains(q)}}
            .sortedBy{it.key.id}.take(limit+1).toList()
        AgreementPage(rows.take(limit),if(rows.size>limit)rows[limit-1].key.id else null)
    }
    fun history(key:RecurringKey,after:Long=0,limit:Int=20):AgreementHistoryPage=synchronized(vendors){
        scope(key.scope);require(after>=0&&limit in 1..100)
        val rows=revisions[key].orEmpty().asSequence().filter{it.record.revision>after}.take(limit+1).toList()
        AgreementHistoryPage(rows.take(limit),if(rows.size>limit)rows[limit-1].record.revision else null)
    }
}
