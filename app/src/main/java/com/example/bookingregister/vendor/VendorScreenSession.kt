package com.example.bookingregister.vendor

import com.example.bookingregister.catalogue.*
import com.example.bookingregister.recurring.RecurringPreviewWorkspace
import com.example.bookingregister.finance.core.FinanceManagementCalendar
import java.math.BigDecimal
import java.util.UUID

internal data class VendorOpeningPreview(
    val revision: Long, val vendorRevision: Long, val payablePaise: Long?, val advancePaise: Long?,
    val effectiveDate: String, val reference: String, val reason: String
)
internal object VendorOpeningPreviewPolicy {
    fun amount(text: String): Long? {
        if (text.isBlank()) return null
        require(text.length <= 24 && Regex("[0-9]+(\\.[0-9]{1,2})?").matches(text)) { "Enter a non-negative amount with up to two decimal places" }
        val n = BigDecimal(text).movePointRight(2)
        require(n <= BigDecimal("9007199254740991")) { "Amount too large" }
        return n.longValueExact()
    }
    fun format(value: Long?): String = value?.let { BigDecimal.valueOf(it,2).toPlainString() }.orEmpty()
    fun validate(draft: VendorOpeningPreview) {
        require(listOf(draft.payablePaise,draft.advancePaise).all { it == null || it in 0..9_007_199_254_740_991L })
        FinanceManagementCalendar.parse(draft.effectiveDate)
        require(draft.reference.isNotBlank() && draft.reference.length <= 200 &&
            draft.reference.none { Character.isISOControl(it) })
        VendorPolicy.auditReason(draft.reason,false)
    }
}

/** Synthetic presentation session. No cloud, ledger or disk. */
internal class VendorScreenSession(
    val seed: CatalogueSeed,
    private val settings: (CatalogueScope) -> ScopedCatalogueSettings
) {
    val scopes = listOf("demo-a","demo-b").map { CatalogueScope("demo-vendor",it) }
    val workspace = RecurringPreviewWorkspace(seed,scopes.toSet(),settings)
    private val repo = workspace.vendors
    private val opening = mutableMapOf<VendorKey,MutableList<VendorOpeningPreview>>()
    var scopeIndex = 0
        private set
    var query = ""
        private set
    var visibility = VendorVisibility.ACTIVE
        private set
    var typeCode: String? = null
        private set
    private var propertyIndex = 0
    private var after: String? = null
    private val prior = mutableListOf<Pair<Int,String?>>()
    var scroll = 0
    private var listScroll = 0
    private var detailScroll = 0
    var selected: VendorKey? = null
        private set
    var editor: VendorEditor? = null
        private set
    var openingEditor: OpeningEditor? = null
        private set
    var historyAfter = 0L
        private set

    init {
        for (s in scopes) {
            val code = "HE0201".takeIf { VendorPolicy.assignable(seed,s,settings(s),it) }
            repo.save(VendorKey(s,"vendor_sample"),"seed-"+s.propertyId,0,"",
                VendorMutation.Save(VendorProfile("Demo grocery supplier",mobile="0000000001",
                    typeCodes=listOfNotNull(code).toSet())))
            repo.save(VendorKey(s,"vendor_service"),"service-"+s.propertyId,0,"",
                VendorMutation.Save(VendorProfile("Demo maintenance supplier")))
        }
    }
    val editable get() = scopeIndex < scopes.size
    private fun reset() {
        propertyIndex = if (editable) scopeIndex else 0
        after = null; prior.clear(); scroll = 0; listScroll=0; detailScroll=0; selected = null; editor = null; openingEditor = null; historyAfter = 0
    }
    fun filters(scope: Int = scopeIndex, text: String = query, visible: VendorVisibility = visibility, type: String? = typeCode) {
        require(scope in 0..scopes.size && text.length <= 100)
        require(type == null || seed.typesByCode[type]?.first?.code?.let { it != "HC01" } == true)
        if (scope == scopeIndex && text == query && visible == visibility && type == typeCode) return
        scopeIndex=scope; query=text; visibility=visible; typeCode=type; reset()
    }
    fun page() = repo.page(scopes[propertyIndex],query,visibility,typeCode,after,20)
    fun hasNext() = page().nextAfterId != null || (!editable && propertyIndex < scopes.lastIndex)
    fun hasPrevious() = prior.isNotEmpty()
    fun next() {
        val next = page().nextAfterId
        if (next == null && (editable || propertyIndex == scopes.lastIndex)) return
        prior.add(propertyIndex to after)
        if (next != null) after=next else { propertyIndex++; after=null }
        scroll=0; listScroll=0; detailScroll=0; selected=null
    }
    fun previous() {
        if (prior.isEmpty()) return
        val (p,a)=prior.removeAt(prior.lastIndex); propertyIndex=p; after=a; scroll=0; listScroll=0; detailScroll=0; selected=null
    }
    fun select(key: VendorKey) {
        require(page().rows.any { it.key == key })
        listScroll=scroll; detailScroll=0
        selected=key; editor=null; openingEditor=null; historyAfter=0; scroll=0
    }
    fun detail() = selected?.let(repo::get)
    fun history() = selected?.let { repo.history(it,historyAfter,20) }
    fun moreHistory() { history()?.nextAfterRevision?.let { historyAfter=it } }
    fun back() {
        if (editor != null || openingEditor != null) {
            editor=null; openingEditor=null
            scroll=if(selected==null) listScroll else detailScroll
        } else {
            selected=null
            scroll=listScroll
        }
    }
    private fun canEdit(key: VendorKey) = editable && key.scope == scopes[scopeIndex]
    fun startEdit(record: VendorRecord? = detail()) {
        require(editable && (record == null || canEdit(record.key) && !record.archived))
        if (record == null) require(repo.page(scopes[scopeIndex],visibility=VendorVisibility.ALL,limit=100).rows.size < 100) { "Demo limit reached" }
        val key=record?.key ?: VendorKey(scopes[scopeIndex],"vendor_"+UUID.randomUUID())
        if(record==null)listScroll=scroll else detailScroll=scroll
        editor=VendorEditor(key,record?.revision?:0,record?.profile?:VendorProfile(""))
        openingEditor=null; scroll=0
    }
    fun typeOptions(e: VendorEditor): List<Pair<String,String>> {
        val previous=repo.get(e.key)?.profile?.typeCodes.orEmpty()
        val currentSettings=settings(e.key.scope)
        return seed.typesByCode.entries.filter { (code,_) ->
            code in previous || VendorPolicy.assignable(seed,e.key.scope,currentSettings,code)
        }.map { (code,pair) -> code to (pair.second.name+" ("+code+")") }.sortedBy { it.second }
    }
    fun candidates(): Set<VendorDuplicate> {
        val e=requireNotNull(editor); require(canEdit(e.key))
        return repo.duplicates(e.key,e.profile())
    }
    fun candidateLabels(candidates: Set<VendorDuplicate>) = candidates.map {
        (repo.get(it.key)?.profile?.name ?: it.key.id) + if (it.archived) " (archived)" else ""
    }.sorted()
    fun validateEditor() {
        val e=requireNotNull(editor); require(canEdit(e.key))
        require(e.gstStatus!=VendorGstStatus.UNKNOWN) { "Select GST or Non-GST" }
        require(e.types.isNotEmpty()) { "Select at least one expense type" }
        VendorPolicy.metadata(e.profile())
        VendorPolicy.auditReason(e.reason,e.revision==0L)
    }
    fun saveEdit() {
        validateEditor()
        val e=requireNotNull(editor); require(canEdit(e.key))
        val profile=e.profile()
        val matches=repo.duplicates(e.key,profile)
        val review=if (matches.isEmpty()) null else VendorDuplicateReview(e.reviewed,e.reviewReason)
        repo.save(e.key,e.operationId,e.revision,e.reason,VendorMutation.Save(profile,review))
        reset(); selected=e.key
    }
    fun lifecycle(reason: String) {
        val r=requireNotNull(detail()); require(canEdit(r.key))
        repo.save(r.key,"vendor-"+UUID.randomUUID(),r.revision,reason,VendorMutation.Archive(!r.archived))
        reset(); selected=r.key
    }
    fun opening() = selected?.let { opening[it]?.lastOrNull() }
    fun startOpening() {
        val r=requireNotNull(detail()); require(canEdit(r.key) && !r.archived)
        detailScroll=scroll
        openingEditor=OpeningEditor(r.key,r.revision,opening())
        editor=null; scroll=0
    }
    fun saveOpening() {
        val e=requireNotNull(openingEditor); require(canEdit(e.key))
        val master=requireNotNull(repo.get(e.key))
        require(!master.archived && master.revision==e.vendorRevision) { "Vendor changed" }
        val list=opening.getOrPut(e.key){ mutableListOf() }
        require((list.lastOrNull()?.revision?:0L)==e.revision) { "Opening draft changed" }
        val d=VendorOpeningPreview(e.revision+1,e.vendorRevision,VendorOpeningPreviewPolicy.amount(e.payable),
            VendorOpeningPreviewPolicy.amount(e.advance),e.date,e.reference,e.reason)
        VendorOpeningPreviewPolicy.validate(d)
        list.add(d); openingEditor=null; scroll=detailScroll
    }
}
internal class VendorEditor(val key: VendorKey,val revision: Long,p: VendorProfile) {
    val operationId = "vendor-"+UUID.randomUUID()
    val fields=linkedMapOf("Name" to p.name,"Contact person" to p.contactPerson,"Mobile" to p.mobile,
        "Alternate mobile" to p.alternateMobile,"Email" to p.email,"Address" to p.address,"State" to p.state,
        "GSTIN" to p.gstin,"PAN" to p.pan,"Credit days" to (p.creditDays?.toString()?:""),"Notes" to p.notes)
    var gstStatus=p.gstStatus
    var types=p.typeCodes.toSet()
    val expandedCategories=mutableSetOf<String>()
    var reason=""
    var reviewed=emptySet<VendorDuplicate>()
    var reviewReason=""
    fun profile() = VendorProfile(fields.getValue("Name").trim(),fields.getValue("Contact person").trim(),
        fields.getValue("Mobile").trim(),fields.getValue("Alternate mobile").trim(),fields.getValue("Email").trim(),
        fields.getValue("Address").trim(),fields.getValue("State").trim(),gstStatus,
        fields.getValue("GSTIN").trim().uppercase(java.util.Locale.ROOT),fields.getValue("PAN").trim().uppercase(java.util.Locale.ROOT),
        fields.getValue("Credit days").trim().let { if(it.isEmpty()) null else it.toInt() },fields.getValue("Notes").trim(),types)
}
internal class OpeningEditor(val key: VendorKey,val vendorRevision: Long,old: VendorOpeningPreview?) {
    val revision=old?.revision?:0L
    var payable=VendorOpeningPreviewPolicy.format(old?.payablePaise)
    var advance=VendorOpeningPreviewPolicy.format(old?.advancePaise)
    var date=old?.effectiveDate?:""
    var reference=old?.reference?:""
    var reason=""
}
