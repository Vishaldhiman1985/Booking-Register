package com.example.bookingregister.catalogue

/** Synthetic screen model only; no live hotel session or Firebase access. */
internal enum class CatalogueTab { EXPENSE_TYPES, ITEMS }
internal enum class DemoCatalogueScope(val propertyId: String?) { A("demo-a"), B("demo-b"), ALL(null) }
internal enum class CatalogueVisibility { ANY, VISIBLE, HIDDEN, ARCHIVED }
internal data class CatalogueFilters(
    val scope: DemoCatalogueScope = DemoCatalogueScope.A,
    val tab: CatalogueTab = CatalogueTab.EXPENSE_TYPES,
    val query: String = "",
    val parentId: String? = null,
    val visibility: CatalogueVisibility = CatalogueVisibility.ANY,
    val costClass: CostClass? = null,
    val stockableOnly: Boolean = false,
    val reviewOnly: Boolean = false,
    val offset: Int = 0
) {
    init { require(query.length <= 100 && offset >= 0) }
    fun switchTab(next: CatalogueTab) = CatalogueFilters(scope = scope, tab = next)
    fun switchScope(next: DemoCatalogueScope) = copy(scope = next, offset = 0)
}
internal data class CatalogueScreenRow(
    val id: String, val name: String, val parent: String, val status: String,
    val visible: Boolean, val archived: Boolean, val stockable: Boolean,
    val review: Boolean, val costClass: CostClass?
)
internal data class CatalogueScreenPage(
    val filters: CatalogueFilters, val rows: List<CatalogueScreenRow>, val nextOffset: Int?,
    val totalMatches: Int, val ambiguous: Boolean, val editingAllowed: Boolean
)
internal class CatalogueScreenProjection(private val seed: CatalogueSeed, private val repo: CataloguePreviewRepository) {
    fun vendorSettings(property: String) = repo.settings(property)
    private val editor = CatalogueDetailEditor(seed,repo)
    private val parents = CatalogueParentEditor(seed,repo)
    fun parentOptions(tab: CatalogueTab) = parents.options(tab)
    fun parentDetail(scope: DemoCatalogueScope,tab: CatalogueTab,id: String) = parents.detail(scope,tab,id)
    fun saveParent(scope: DemoCatalogueScope,tab: CatalogueTab,detail: CatalogueParentDetail,activation: Activation,operationId: String,reason: String) =
        parents.save(scope,tab,detail,activation,operationId,reason)
    private val custom = CatalogueCustomEditor(seed,repo)
    fun customOverview(scope: DemoCatalogueScope) = custom.overview(scope)
    fun saveCustom(current: DemoCatalogueScope, captured: DemoCatalogueScope, revision: Long, change: CatalogueChange, operationId: String, reason: String) =
        custom.save(current,captured,revision,change,operationId,reason)
    fun detail(scope: DemoCatalogueScope, tab: CatalogueTab, id: String) = editor.detail(scope,tab,id)
    fun save(scope: DemoCatalogueScope, detail: CatalogueDetail, change: CatalogueChange, operationId: String, reason: String) =
        editor.save(scope,detail,change,operationId,reason)

    fun page(f: CatalogueFilters): CatalogueScreenPage {
        val properties = f.scope.propertyId?.let { listOf(it) } ?: CataloguePreviewRepository.PROPERTIES.sorted()
        val settings = properties.map(repo::settings)
        val groups = repo.groups().associateBy { it.id }
        val itemPreferences = if (f.tab == CatalogueTab.ITEMS) properties.map(repo::itemPreferencesSnapshot) else emptyList()
        val query = f.query.trim()
        val words = FinanceExpenseSmartSearch.normalize(query).split(" ").filter { it.isNotEmpty() }
        fun matches(id: String, name: String, aliases: List<String>): Boolean {
            if (query.isBlank()) return true
            if (words.isEmpty()) return false
            val text = FinanceExpenseSmartSearch.normalize((listOf(id, name) + aliases).joinToString(" "))
            return words.all { it in text }
        }
        fun status(visible: List<Boolean>, archived: Boolean) = when {
            archived -> "Archived"
            visible.all { it } -> "Visible"
            visible.none { it } -> "Hidden"
            else -> "Mixed by property"
        }
        val search = if (f.tab == CatalogueTab.EXPENSE_TYPES && query.isNotBlank()) seed.expenseSearch(query, 100) else null
        val codes = search?.suggestions?.map { it.type.code }?.toSet().orEmpty()
        val candidates = when (f.tab) {
            CatalogueTab.EXPENSE_TYPES -> seed.expense.allTypes.asSequence()
                .filter { (c,t) -> (f.parentId == null || c.code == f.parentId) &&
                    (matches(t.code,t.name,t.aliases) || t.code in codes) }
                .map { (c,t) ->
                    val prefs = settings.map { CataloguePolicy.effectiveType(seed,t.code,it) }
                    val visible = settings.zip(prefs).map { (s,p) ->
                        CataloguePolicy.active(s.categories[c.code] ?: Activation.DEFAULT,c.visibleByDefault) &&
                            CataloguePolicy.active(p.activation,t.enabledByDefault)
                    }
                    val review = t.requiresAccountantReview || prefs.any { it.costClass == CostClass.REVIEW_REQUIRED } ||
                        properties.zip(prefs).any { (property,p) -> p.stockable && repo.physicalItems(property,t.code).isEmpty() }
                    CatalogueScreenRow(t.code,t.name,c.name,status(visible,false),visible.any { it },false,
                        prefs.any { it.stockable },review,prefs.map { it.costClass }.distinct().singleOrNull())
                }
            CatalogueTab.ITEMS -> (seed.items + repo.items().map { it.item }).asSequence()
                .filter { i -> (f.parentId == null || i.categoryId == f.parentId) && matches(i.id,i.name,i.synonyms) }
                .map { i ->
                    val archived = !i.active || groups[i.categoryId]?.active == false
                    val quarantine = i.id in seed.unitReviewIds
                    val visible = settings.map { !archived && !quarantine && CataloguePolicy.itemSelectable(i,it) }
                    val review = quarantine || itemPreferences.any { it.getValue(i.id).stockOwner == HotelStockDepartmentPolicy.REVIEW }
                    CatalogueScreenRow(i.id,i.name,seed.groupsById[i.categoryId]?.name ?: groups[i.categoryId]?.name ?: "Unknown group",
                        status(visible,archived),visible.any { it },archived,i.unit != "service" && !quarantine,review,null)
                }
        }
        val filtered = candidates.filter { r ->
            when(f.visibility) {
                CatalogueVisibility.ANY -> true
                CatalogueVisibility.VISIBLE -> r.visible
                CatalogueVisibility.HIDDEN -> !r.visible && !r.archived
                CatalogueVisibility.ARCHIVED -> r.archived
            } && (!f.stockableOnly || r.stockable) && (!f.reviewOnly || r.review) &&
                (f.tab != CatalogueTab.EXPENSE_TYPES || f.costClass == null || r.costClass == f.costClass)
        }.toList()
        val rows = filtered.drop(f.offset).take(50)
        return CatalogueScreenPage(f,rows,(f.offset + rows.size).takeIf { rows.isNotEmpty() && it < filtered.size },
            filtered.size,search?.ambiguous == true,f.scope.propertyId != null)
    }
}
