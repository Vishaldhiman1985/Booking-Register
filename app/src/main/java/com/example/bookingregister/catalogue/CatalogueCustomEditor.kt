package com.example.bookingregister.catalogue

internal data class DemoCustomRecord(val change: CatalogueChange, val revision: Long)
internal data class DemoCustomOverview(
    val scope: DemoCatalogueScope,
    val activeGroups: List<Pair<String,String>>,
    val records: List<DemoCustomRecord>
)

/** Organization-wide synthetic records. Concrete demo scope required to open or save. */
internal class CatalogueCustomEditor(private val seed: CatalogueSeed, private val repo: CataloguePreviewRepository) {
    fun overview(scope: DemoCatalogueScope): DemoCustomOverview {
        requireNotNull(scope.propertyId)
        val groups = repo.groups()
        val changes = groups.map { CatalogueChange.CustomGroup(it) } + repo.items().map { CatalogueChange.CustomItem(it) }
        return DemoCustomOverview(scope,seed.groups.map { it.id to it.name } + groups.filter { it.active }.map { it.id to it.name },
            changes.map { DemoCustomRecord(it,repo.history(null,it).last().revision) })
    }
    fun save(current: DemoCatalogueScope, captured: DemoCatalogueScope, revision: Long,
             change: CatalogueChange, operationId: String, reason: String): CatalogueRevision {
        requireNotNull(current.propertyId) { "All demo properties is read only." }
        require(current == captured) { "Demo scope changed; reopen editor." }
        require(change is CatalogueChange.CustomGroup || change is CatalogueChange.CustomItem)
        return repo.save(null,operationId,revision,reason,change)
    }
}
