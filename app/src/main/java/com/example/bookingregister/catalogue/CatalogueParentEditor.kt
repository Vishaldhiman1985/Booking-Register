package com.example.bookingregister.catalogue

internal data class CatalogueParentOption(val id: String, val name: String, val archived: Boolean = false)
internal data class CatalogueParentDetail(
    val scope: DemoCatalogueScope, val tab: CatalogueTab, val option: CatalogueParentOption,
    val activation: Activation, val revision: Long
)

/** Parent preferences are property overrides, never changes to the shared reference seed. */
internal class CatalogueParentEditor(private val seed: CatalogueSeed, private val repo: CataloguePreviewRepository) {
    fun options(tab: CatalogueTab): List<CatalogueParentOption> = when (tab) {
        CatalogueTab.EXPENSE_TYPES -> seed.expense.categories.map { CatalogueParentOption(it.code,it.name) }
        CatalogueTab.ITEMS -> seed.groups.map { CatalogueParentOption(it.id,it.name) } +
            repo.groups().map { CatalogueParentOption(it.id,it.name,!it.active) }
    }

    fun detail(scope: DemoCatalogueScope, tab: CatalogueTab, id: String): CatalogueParentDetail {
        val property = requireNotNull(scope.propertyId) { "All demo properties is read only." }
        val option = requireNotNull(options(tab).singleOrNull { it.id == id })
        val settings = repo.settings(property)
        val activation = when (tab) {
            CatalogueTab.EXPENSE_TYPES -> settings.categories[id]
            CatalogueTab.ITEMS -> settings.groups[id]
        } ?: Activation.DEFAULT
        val change = change(tab,id,activation)
        return CatalogueParentDetail(scope,tab,option,activation,repo.history(property,change).lastOrNull()?.revision ?: 0L)
    }

    fun save(scope: DemoCatalogueScope, tab: CatalogueTab, detail: CatalogueParentDetail,
             activation: Activation, operationId: String, reason: String): CatalogueRevision {
        val property = requireNotNull(scope.propertyId) { "All demo properties is read only." }
        require(scope == detail.scope && tab == detail.tab) { "Scope changed; reopen editor." }
        require(options(tab).any { it.id == detail.option.id })
        return repo.save(property,operationId,detail.revision,reason,change(tab,detail.option.id,activation))
    }

    private fun change(tab: CatalogueTab,id: String,activation: Activation): CatalogueChange = when (tab) {
        CatalogueTab.EXPENSE_TYPES -> CatalogueChange.Category(id,activation)
        CatalogueTab.ITEMS -> CatalogueChange.Group(id,activation)
    }
}
