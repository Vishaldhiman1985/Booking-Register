package com.example.bookingregister.catalogue

/** A captured property-scoped revision for a local DEMO editor. */
internal data class CatalogueDetail(
    val scope: DemoCatalogueScope,
    val name: String,
    val parent: String,
    val change: CatalogueChange,
    val revision: Long,
    val aliases: List<String>,
    val stockUnit: String?,
    val groups: List<Pair<String,String>>,
    val review: Boolean
)

internal class CatalogueDetailEditor(private val seed: CatalogueSeed, private val repo: CataloguePreviewRepository) {
    fun detail(scope: DemoCatalogueScope, tab: CatalogueTab, id: String): CatalogueDetail {
        val property = requireNotNull(scope.propertyId) { "Choose one demo property to configure preferences." }
        val settings = repo.settings(property)
        val groups = seed.groups.map { it.id to it.name } + repo.groups().map { it.id to it.name }
        return when (tab) {
            CatalogueTab.EXPENSE_TYPES -> {
                val (c,t) = requireNotNull(seed.typesByCode[id])
                val preference = CataloguePolicy.effectiveType(seed,id,settings)
                val change = CatalogueChange.Type(id,preference)
                CatalogueDetail(scope,t.name,c.name,change,repo.history(property,change).lastOrNull()?.revision ?: 0,
                    t.aliases.toList(),null,groups,t.requiresAccountantReview ||
                        preference.costClass == CostClass.REVIEW_REQUIRED)
            }
            CatalogueTab.ITEMS -> {
                val item = seed.itemsById[id] ?: requireNotNull(repo.items().singleOrNull { it.item.id == id }).item
                val change = CatalogueChange.Item(id,repo.itemPreferences(property,id))
                CatalogueDetail(scope,item.name,groups.firstOrNull { it.first == item.categoryId }?.second ?: item.categoryId,
                    change,repo.history(property,change).lastOrNull()?.revision ?: 0,
                    item.synonyms.toList(),item.unit,emptyList(),id in seed.unitReviewIds)
            }
        }
    }

    fun save(currentScope: DemoCatalogueScope, detail: CatalogueDetail, change: CatalogueChange,
             operationId: String, reason: String): CatalogueRevision {
        val property = requireNotNull(currentScope.propertyId) { "All demo properties is read only." }
        require(currentScope == detail.scope) { "Demo property changed; reopen the detail." }
        require(change.id == detail.change.id &&
            ((change is CatalogueChange.Type && detail.change is CatalogueChange.Type) ||
             (change is CatalogueChange.Item && detail.change is CatalogueChange.Item))) { "Detail target changed." }
        return repo.save(property,operationId,detail.revision,reason,change)
    }
}
