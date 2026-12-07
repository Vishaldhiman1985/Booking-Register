package com.example.bookingregister.catalogue

import com.example.bookingregister.finance.core.FinanceWireContract
import com.example.bookingregister.finance.core.FinancialScope
import java.math.BigDecimal

internal enum class Activation { DEFAULT, ON, OFF }
internal enum class CostClass { FIXED, VARIABLE, REVIEW_REQUIRED }
internal data class TypePreferences(
    val activation: Activation = Activation.DEFAULT,
    val costClass: CostClass = CostClass.REVIEW_REQUIRED,
    val department: String,
    val stockable: Boolean,
    val groupIds: Set<String>
)
internal data class ItemPreferences(
    val activation: Activation = Activation.DEFAULT,
    val purchaseUnit: String,
    val stockOwner: String
)
internal data class CatalogueScope(val organizationId: String, val propertyId: String) {
    init { FinanceWireContract.id(organizationId); FinanceWireContract.id(propertyId) }
    fun financialScope() = FinancialScope(organizationId, propertyId)
}
internal data class ScopedCatalogueSettings(
    val scope: CatalogueScope,
    val categories: Map<String, Activation> = emptyMap(),
    val types: Map<String, TypePreferences> = emptyMap(),
    val groups: Map<String, Activation> = emptyMap(),
    val items: Map<String, ItemPreferences> = emptyMap()
)
internal object CataloguePolicy {
    fun active(setting: Activation, default: Boolean) = when (setting) {
        Activation.DEFAULT -> default
        Activation.ON -> true
        Activation.OFF -> false
    }
    fun defaults(code: String): TypePreferences {
        val p = FinanceGlobalCatalogDefaults.forType(code)
        return TypePreferences(department = p.department, stockable = p.stockable, groupIds = p.groupIds.toSet())
    }
    fun effectiveType(seed: CatalogueSeed, code: String, settings: ScopedCatalogueSettings): TypePreferences {
        require(code in seed.typesByCode)
        return settings.types[code] ?: defaults(code)
    }
    fun selectable(seed: CatalogueSeed, code: String, settings: ScopedCatalogueSettings): Boolean {
        val (category, type) = requireNotNull(seed.typesByCode[code])
        return category.code != "HC01" &&
            active(settings.categories[category.code] ?: Activation.DEFAULT, category.visibleByDefault) &&
            active(effectiveType(seed, code, settings).activation, type.enabledByDefault)
    }
    fun itemSelectable(item: HotelPurchaseItem, settings: ScopedCatalogueSettings): Boolean =
        item.active && active(settings.groups[item.categoryId] ?: Activation.DEFAULT, true) &&
            active(settings.items[item.id]?.activation ?: Activation.DEFAULT, true)
    fun physicalItems(seed: CatalogueSeed, code: String, settings: ScopedCatalogueSettings): List<HotelPurchaseItem> {
        val p = effectiveType(seed, code, settings)
        if (!p.stockable) return emptyList()
        return seed.items.filter { itemSelectable(it, settings) && it.unit != "service" &&
            it.id !in seed.unitReviewIds &&
            it.categoryId in p.groupIds && FinanceFuelStockPolicy.allows(code, it) }
    }
    fun validateType(seed: CatalogueSeed, code: String, p: TypePreferences, settings: ScopedCatalogueSettings) {
        require(code in seed.typesByCode)
        require(p.department in FinanceGlobalCatalogDefaults.departments)
        require(p.groupIds.all { it in seed.groupsById })
        if (p.stockable) {
            require(p.groupIds.isNotEmpty())
            // Existing bar default intentionally has no seed items. It is a review state, not an enabled
            // physical stock selection. Saving stock-on configuration needs at least one valid physical item.
            require(physicalItems(seed, code, settings.copy(types = settings.types + (code to p))).isNotEmpty()) {
                "Link an active physical item group before enabling stock tracking"
            }
        }
    }
    fun defaultItem(seed: CatalogueSeed, item: HotelPurchaseItem) = ItemPreferences(
        purchaseUnit = seed.units.getValue(item.id).purchase,
        stockOwner = HotelStockDepartmentPolicy.department(item.categoryId, item.id)
    )
    fun validateItem(item: HotelPurchaseItem, preference: ItemPreferences) {
        require(preference.purchaseUnit in FinancePurchaseUnitPolicy.options(item.unit, item.unit))
        require(preference.stockOwner in HotelStockDepartmentPolicy.order)
    }
    fun exactMetric(quantity: BigDecimal, from: String, to: String): BigDecimal {
        require(quantity.signum() >= 0)
        require(from in FinancePurchaseUnitPolicy.units && to in FinancePurchaseUnitPolicy.units)
        require(from != "service" && to != "service")
        return quantity.multiply(requireNotNull(FinancePurchaseUnitPolicy.exactFactor(from, to)))
    }
    fun quality(seed: CatalogueSeed, settings: ScopedCatalogueSettings): List<FinanceQualityIssue> =
        FinanceCatalogQualityRules.inspect(
            seed.groups.filter { active(settings.groups[it.id] ?: Activation.DEFAULT, true) }
                .map { FinanceQualityGroup(it.id, it.name) },
            seed.items.map { FinanceQualityItem(it.id, it.categoryId, it.name, it.unit,
                itemSelectable(it, settings) && it.id !in seed.unitReviewIds) },
            seed.expense.allTypes.map { (_, t) ->
                val p = effectiveType(seed, t.code, settings)
                FinanceQualityType(t.code, t.name, p.stockable, p.groupIds)
            }
        ) + seed.unitReviewIds.sorted().map { id ->
            val item = seed.itemsById.getValue(id)
            FinanceQualityIssue("Unit review", "Legacy unit conflict: ${item.name}",
                "Original stock unit piece and purchase unit service retained. Physical stock selection blocked pending reviewed classification.",
                0, itemId = id, groupId = item.categoryId)
        }
}
/** A future bill retains the exact master revision and display facts chosen at entry. */
internal data class CatalogueItemSnapshot(
    val organizationId: String, val itemId: String, val revision: Long, val name: String,
    val groupId: String, val stockUnit: String, val purchaseUnit: String
) { init { require(revision >= 0) } }
