package com.example.bookingregister.catalogue

import com.example.bookingregister.finance.core.FinanceWireContract

/** Reference-data commands. No monetary fields or operational posting methods. */
internal data class CustomCatalogueGroup(val id: String, val name: String, val active: Boolean = true)
internal data class CustomCatalogueItem(
    val item: HotelPurchaseItem, val purchaseUnit: String
)
internal sealed interface CatalogueChange {
    val id: String
    data class Category(override val id: String, val activation: Activation) : CatalogueChange
    data class Type(override val id: String, val preference: TypePreferences) : CatalogueChange
    data class Group(override val id: String, val activation: Activation) : CatalogueChange
    data class Item(override val id: String, val preference: ItemPreferences) : CatalogueChange
    data class CustomGroup(val value: CustomCatalogueGroup) : CatalogueChange { override val id get() = value.id }
    data class CustomItem(val value: CustomCatalogueItem) : CatalogueChange { override val id get() = value.item.id }
}
internal data class CatalogueRevision(
    val organizationId: String, val propertyId: String?, val operationId: String,
    val revision: Long, val reason: String, val change: CatalogueChange
)
internal object CatalogueChangeRules {
    fun text(value: String, max: Int): String {
        require(value.isNotBlank() && value == value.trim() && value.length <= max &&
            value.none { Character.isISOControl(it) }) { "Invalid text" }
        return value
    }
    fun customId(id: String): String {
        FinanceWireContract.id(id)
        require(Regex("custom_[a-z0-9][a-z0-9_-]{0,79}").matches(id)) { "Invalid custom ID" }
        return id
    }
    fun normalizedName(name: String): String =
        FinanceExpenseSmartSearch.normalize(text(name, 100)).also { require(it.isNotBlank()) }
    fun group(seed: CatalogueSeed, proposed: CustomCatalogueGroup, old: CustomCatalogueGroup?,
              others: Collection<CustomCatalogueGroup>) {
        customId(proposed.id)
        val n = normalizedName(proposed.name)
        require(proposed.id !in seed.groupsById && proposed.id !in seed.itemsById && proposed.id !in seed.historicalById)
        require(old == null || (old.id == proposed.id && old.name == proposed.name)) {
            "Group identity cannot change; archive instead"
        }
        require(seed.groups.none { normalizedName(it.name) == n } &&
            others.none { it.id != proposed.id && normalizedName(it.name) == n }) { "Duplicate group name" }
        require(old != null || proposed.active) { "New group must be active" }
    }
    fun item(seed: CatalogueSeed, proposed: CustomCatalogueItem, old: CustomCatalogueItem?,
             groups: Collection<CustomCatalogueGroup>, others: Collection<CustomCatalogueItem>) {
        val i = proposed.item
        customId(i.id)
        require(i.id !in seed.itemsById && i.id !in seed.historicalById && i.id !in seed.groupsById &&
            groups.none { it.id == i.id })
        val n = normalizedName(i.name)
        require(i.categoryId in seed.groupsById || groups.any { it.id == i.categoryId && (it.active || !i.active) })
        require(i.unit in FinancePurchaseUnitPolicy.units &&
            proposed.purchaseUnit in FinancePurchaseUnitPolicy.options(i.unit, i.unit))
        require(i.synonyms.size <= 20 && i.synonyms.all { text(it, 100).isNotBlank() })
        require(i.synonyms.map { FinanceExpenseSmartSearch.normalize(it) }.let { a ->
            a.all { it.isNotBlank() } && a.distinct().size == a.size })
        require(old == null || (old.item.id == i.id && old.item.name == i.name &&
            old.item.categoryId == i.categoryId && old.item.unit == i.unit)) {
            "Item identity and stock unit cannot change; archive instead"
        }
        require(seed.items.none { it.categoryId == i.categoryId && normalizedName(it.name) == n } &&
            seed.historicalItems.none { it.categoryId == i.categoryId && normalizedName(it.name) == n } &&
            others.none { it.item.id != i.id && it.item.categoryId == i.categoryId &&
                normalizedName(it.item.name) == n }) { "Duplicate item name" }
        require(old != null || i.active) { "New item must be active" }
    }
}

/** An explicitly synthetic, process-local reference-data projection. Never call Firebase from here. */
internal class CataloguePreviewRepository(private val seed: CatalogueSeed) {
    companion object {
        const val ORGANIZATION = "catalogue-demo"
        val PROPERTIES = setOf("demo-a", "demo-b")
    }
    private data class Key(val property: String?, val kind: String, val id: String)
    private data class Applied(val key: Key, val expected: Long, val record: CatalogueRevision)
    private val histories = mutableMapOf<Key, List<CatalogueRevision>>()
    private val operations = mutableMapOf<String, Applied>()
    private fun scope(property: String): CatalogueScope {
        require(property in PROPERTIES) { "Only synthetic demo properties allowed" }
        return CatalogueScope(ORGANIZATION, property)
    }
    private fun key(property: String?, change: CatalogueChange): Key = when (change) {
        is CatalogueChange.CustomGroup -> { require(property == null); Key(null, "CUSTOM_GROUP", change.id) }
        is CatalogueChange.CustomItem -> { require(property == null); Key(null, "CUSTOM_ITEM", change.id) }
        else -> {
            requireNotNull(property); scope(property)
            val kind = when (change) {
                is CatalogueChange.Category -> "CATEGORY"
                is CatalogueChange.Type -> "TYPE"
                is CatalogueChange.Group -> "GROUP"
                is CatalogueChange.Item -> "ITEM"
                else -> error("Unsupported property change")
            }
            Key(property, kind, change.id)
        }
    }
    private fun copyChange(c: CatalogueChange): CatalogueChange = when (c) {
        is CatalogueChange.Type -> c.copy(preference = c.preference.copy(groupIds = c.preference.groupIds.toSet()))
        is CatalogueChange.CustomItem -> c.copy(value = c.value.copy(item = c.value.item.copy(synonyms = c.value.item.synonyms.toList())))
        else -> c
    }
    private fun copyRecord(r: CatalogueRevision) = r.copy(change = copyChange(r.change))
    private fun latest() = histories.values.mapNotNull { it.lastOrNull() }
    @Synchronized fun groups(): List<CustomCatalogueGroup> = latest().mapNotNull {
        (it.change as? CatalogueChange.CustomGroup)?.value
    }.sortedBy { it.id }
    @Synchronized fun items(): List<CustomCatalogueItem> = latest().mapNotNull {
        (it.change as? CatalogueChange.CustomItem)?.value?.let { v ->
            v.copy(item = v.item.copy(synonyms = v.item.synonyms.toList()))
        }
    }.sortedBy { it.item.id }
    @Synchronized fun settings(property: String): ScopedCatalogueSettings {
        val s = scope(property)
        val rows = latest().filter { it.propertyId == property }.map { copyChange(it.change) }
        return ScopedCatalogueSettings(s,
            rows.filterIsInstance<CatalogueChange.Category>().associate { it.id to it.activation },
            rows.filterIsInstance<CatalogueChange.Type>().associate { it.id to it.preference },
            rows.filterIsInstance<CatalogueChange.Group>().associate { it.id to it.activation },
            rows.filterIsInstance<CatalogueChange.Item>().associate { it.id to it.preference })
    }
    private fun groupExists(id: String) = id in seed.groupsById || groups().any { it.id == id }
    private fun groupActive(id: String, settings: ScopedCatalogueSettings): Boolean =
        (id in seed.groupsById || groups().any { it.id == id && it.active }) &&
            CataloguePolicy.active(settings.groups[id] ?: Activation.DEFAULT, true)
    private fun allItems() = seed.items + items().map { it.item }
    private fun itemById(id: String) = allItems().singleOrNull { it.id == id }
    @Synchronized fun physicalItems(property: String, typeCode: String): List<HotelPurchaseItem> {
        val s = settings(property)
        return physical(s, typeCode, CataloguePolicy.effectiveType(seed, typeCode, s))
    }
    private fun physical(s: ScopedCatalogueSettings, typeCode: String, p: TypePreferences): List<HotelPurchaseItem> {
        if (!p.stockable) return emptyList()
        return allItems().filter { it.categoryId in p.groupIds && groupActive(it.categoryId, s) &&
            CataloguePolicy.itemSelectable(it, s) && it.unit != "service" && it.id !in seed.unitReviewIds &&
            FinanceFuelStockPolicy.allows(typeCode, it) }
    }
    @Synchronized fun searchItems(property: String, query: String, groupId: String? = null,
                                  includeInactive: Boolean = true, offset: Int = 0, limit: Int = 50): List<HotelPurchaseItem> {
        require(query.length <= 100 && offset >= 0 && limit in 1..100)
        require(groupId == null || groupExists(groupId))
        val s = settings(property)
        val words = FinanceExpenseSmartSearch.normalize(query).split(" ").filter { it.isNotEmpty() }
        return allItems().asSequence().filter { i ->
            (groupId == null || groupId == i.categoryId) &&
                (includeInactive || (groupActive(i.categoryId, s) && CataloguePolicy.itemSelectable(i, s) &&
                    i.id !in seed.unitReviewIds)) &&
                words.all { it in FinanceExpenseSmartSearch.normalize((listOf(i.id,i.name) + i.synonyms).joinToString(" ")) }
        }.drop(offset).take(limit).toList()
    }
    private fun resolveItemPreference(settings: ScopedCatalogueSettings, item: HotelPurchaseItem,
                                      custom: CustomCatalogueItem?): ItemPreferences =
        settings.items[item.id] ?: if (item.id in seed.itemsById) CataloguePolicy.defaultItem(seed,item)
        else ItemPreferences(purchaseUnit = requireNotNull(custom).purchaseUnit,
            stockOwner = HotelStockDepartmentPolicy.department(item.categoryId,item.id))

    @Synchronized fun itemPreferences(property: String, id: String): ItemPreferences {
        val s = settings(property)
        val custom = if (id in seed.itemsById) null else items().singleOrNull { it.item.id == id }
        return resolveItemPreference(s,requireNotNull(seed.itemsById[id] ?: custom?.item),custom)
    }

    /** One in-memory preference projection per demo property instead of repeated full item/history scans. */
    @Synchronized fun itemPreferencesSnapshot(property: String): Map<String,ItemPreferences> {
        val s = settings(property)
        val custom = items().associateBy { it.item.id }
        return (seed.items + custom.values.map { it.item }).associate { item ->
            item.id to resolveItemPreference(s,item,custom[item.id])
        }
    }
    @Synchronized fun history(property: String?, target: CatalogueChange): List<CatalogueRevision> =
        histories[key(property, target)].orEmpty().map(::copyRecord)
    /** Revision 0 means no override/custom record. Same operation may replay, but not change meaning. */
    @Synchronized fun save(property: String?, operationId: String, expectedRevision: Long,
                           reason: String, change: CatalogueChange): CatalogueRevision {
        FinanceWireContract.id(operationId)
        CatalogueChangeRules.text(reason, 300)
        require(expectedRevision in 0..9_007_199_254_740_990L)
        val c = copyChange(change)
        val k = key(property, c)
        operations[operationId]?.let { previous ->
            require(previous.key == k && previous.expected == expectedRevision &&
                previous.record.reason == reason && previous.record.change == c) { "Operation conflict" }
            return copyRecord(previous.record)
        }
        val history = histories[k].orEmpty()
        require((history.lastOrNull()?.revision ?: 0L) == expectedRevision) { "Revision conflict" }
        when (c) {
            is CatalogueChange.CustomGroup -> {
                require(items().none { it.item.id == c.id })
                CatalogueChangeRules.group(seed, c.value, groups().find { it.id == c.id }, groups())
            }
            is CatalogueChange.CustomItem -> CatalogueChangeRules.item(seed, c.value,
                items().find { it.item.id == c.id }, groups(), items())
            is CatalogueChange.Category -> require(c.id in seed.categoriesByCode)
            is CatalogueChange.Group -> require(groupExists(c.id))
            is CatalogueChange.Item -> {
                require(c.id !in seed.unitReviewIds) { "Legacy unit conflict requires review" }
                CataloguePolicy.validateItem(requireNotNull(itemById(c.id)), c.preference)
            }
            is CatalogueChange.Type -> {
                val s = settings(requireNotNull(property))
                val pref = c.preference
                require(c.id in seed.typesByCode && pref.department in FinanceGlobalCatalogDefaults.departments &&
                    pref.groupIds.size <= 64 && pref.groupIds.all { groupExists(it) })
                require(!pref.stockable || physical(s, c.id, pref).isNotEmpty()) {
                    "Link an active physical item group before enabling stock tracking"
                }
            }
        }
        val record = CatalogueRevision(ORGANIZATION, property, operationId, expectedRevision + 1, reason, c)
        histories[k] = history + record
        operations[operationId] = Applied(k, expectedRevision, record)
        return copyRecord(record)
    }
}
