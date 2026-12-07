package com.example.bookingregister.catalogue

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.math.BigDecimal

class CatalogueSeedPolicyTest {
    private fun asset(name: String): String {
        val candidates = listOf(File("src/main/assets/catalogue/$name"), File("app/src/main/assets/catalogue/$name"))
        return candidates.first { it.isFile }.readText(Charsets.UTF_8)
    }
    private val seed by lazy { CatalogueSeed.parse(asset("expense-master.json"), asset("purchase-master.json"),
        asset("purchase-unit-defaults.json")) }
    private val settings = ScopedCatalogueSettings(CatalogueScope("demo-org", "demo-a"))
    @Test fun completeSeedAndHistoricalAliasesPreserved() {
        assertEquals(18, seed.expense.categories.size)
        assertEquals(175, seed.typesByCode.size)
        assertEquals(1318, seed.itemsById.size)
        assertEquals(28, seed.groups.size)
        assertEquals(19, seed.historicalItems.size)
        assertEquals(seed.itemsById.keys, seed.units.keys)
        assertEquals(21, seed.expense.allTypes.count { it.second.requiresAccountantReview })
        assertEquals(5, seed.expense.clarifications.size)
        assertEquals(10, FinanceGlobalCatalogDefaults.departments.size)
        assertEquals(16, FinanceGlobalCatalogDefaults.initiallyStockable.size)
        seed.historicalItems.forEach { assertEquals(it.id, seed.historicalItem(it.id)?.id)
            assertFalse(seed.historicalItem(it.id)!!.active) }
        assertTrue(seed.itemsById.getValue("potato").synonyms.contains("Aloo"))
    }
    @Test fun presetsAndExplicitOffAreSeparateAndPropertySpecific() {
        assertTrue(CataloguePolicy.selectable(seed, "HE0201", settings))
        val off = settings.copy(categories = mapOf("HC02" to Activation.OFF))
        assertFalse(CataloguePolicy.selectable(seed, "HE0201", off))
        val childOn = off.copy(types = mapOf("HE0201" to CataloguePolicy.defaults("HE0201").copy(activation=Activation.ON)))
        assertFalse(CataloguePolicy.selectable(seed, "HE0201", childOn))
        assertTrue(CataloguePolicy.selectable(seed, "HE0201", ScopedCatalogueSettings(CatalogueScope("demo-org","demo-b"))))
        assertFalse(CataloguePolicy.selectable(seed, "HE0101", settings))
        assertThrows(IllegalArgumentException::class.java) { CatalogueScope("demo-org","ALL") }
    }
    @Test fun classificationDoesNotChangeStockOrPostRecurringBills() {
        val original = CataloguePolicy.defaults("HE0201")
        assertEquals(CostClass.REVIEW_REQUIRED, original.costClass)
        assertTrue(original.stockable)
        val classified = original.copy(costClass = CostClass.VARIABLE)
        assertTrue(classified.stockable)
        assertEquals(CostClass.REVIEW_REQUIRED, CataloguePolicy.defaults("HE0501").costClass)
        assertFalse(CataloguePolicy.defaults("HE0501").stockable)
    }
    @Test fun stockCoverageAndFuelExceptions() {
        assertEquals(setOf("fuel_lpg_refill"), CataloguePolicy.physicalItems(seed, "HE0604",settings).map { it.id }.toSet())
        assertEquals(setOf("fuel_diesel"), CataloguePolicy.physicalItems(seed, "HE0605",settings).map { it.id }.toSet())
        assertTrue(CataloguePolicy.physicalItems(seed, "HE0610",settings).map { it.id }.containsAll(listOf("master_1126","master_1127","fuel_coal")))
        assertTrue(CataloguePolicy.physicalItems(seed,"HE0203",settings).isEmpty())
        assertTrue(CataloguePolicy.quality(seed,settings).any { it.typeCode == "HE0203" && it.kind == "Missing items" })
        assertThrows(IllegalArgumentException::class.java) {
            CataloguePolicy.validateType(seed,"HE0203",CataloguePolicy.defaults("HE0203"),settings)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CataloguePolicy.validateType(seed,"HE0501",CataloguePolicy.defaults("HE0501").copy(stockable=true,groupIds=setOf("services")),settings)
        }
    }
    @Test fun exactUnitsAndDifferentStockOwner() {
        assertEquals(0, BigDecimal("0.075").compareTo(CataloguePolicy.exactMetric(BigDecimal("75"),"gram","kg")))
        assertThrows(IllegalArgumentException::class.java) { CataloguePolicy.exactMetric(BigDecimal.ONE,"packet","kg") }
        assertThrows(IllegalArgumentException::class.java) { CataloguePolicy.exactMetric(BigDecimal.ONE,"service","service") }
        assertEquals("Services",HotelStockDepartmentPolicy.department("garden","master_1126"))
        assertEquals("Department not set",HotelStockDepartmentPolicy.department("unknown"))
        assertEquals("Kitchen",CataloguePolicy.defaultItem(seed,seed.itemsById.getValue("fuel_lpg_refill")).stockOwner)
    }
    @Test fun boundedSearchPreservesAmbiguityAndAliases() {
        listOf("gas","labour","rent","recharge","कोयला").forEach { assertTrue(it,seed.expenseSearch(it).ambiguous) }
        assertEquals("HE0201",seed.expenseSearch("HE0201").suggestions.single().type.code)
        assertTrue(seed.itemSearch("aloo","vegetables").any { it.id=="potato" })
        assertEquals(50,seed.itemSearch("",null).size)
        assertTrue(seed.itemSearch("",null,50).none { it in seed.itemSearch("",null) })
        assertThrows(IllegalArgumentException::class.java) { seed.itemSearch("",null,0,101) }
    }
    @Test fun legacyServicePurchaseDefaultsArePreservedButNotPhysicalStock() {
        assertEquals(7, seed.unitReviewIds.size)
        seed.unitReviewIds.forEach { id ->
            val item = seed.itemsById.getValue(id)
            assertEquals("piece", item.unit)
            assertEquals("service", seed.units.getValue(id).purchase)
            assertTrue(CataloguePolicy.quality(seed, settings).any { it.itemId == id && it.kind == "Unit review" })
        }
        val type = CataloguePolicy.defaults("HE1011").copy(stockable = true, groupIds = setOf("it"))
        val configured = settings.copy(types = mapOf("HE1011" to type))
        assertTrue(CataloguePolicy.physicalItems(seed, "HE1011", configured).none { it.id in seed.unitReviewIds })
        assertThrows(IllegalArgumentException::class.java) {
            CataloguePolicy.validateItem(seed.itemsById.getValue("master_1234"),
                CataloguePolicy.defaultItem(seed, seed.itemsById.getValue("master_1234")))
        }
    }
    @Test fun itemActivationNeverChangesSeedOrHistory() {
        val item=seed.itemsById.getValue("potato")
        val p=CataloguePolicy.defaultItem(seed,item).copy(activation=Activation.OFF)
        val off=settings.copy(items=mapOf(item.id to p))
        assertFalse(CataloguePolicy.itemSelectable(item,off))
        assertTrue(CataloguePolicy.itemSelectable(item,settings))
        assertEquals("kg",seed.historicalItem(item.id)?.unit)
        assertFalse(CataloguePolicy.itemSelectable(item,settings.copy(groups=mapOf("vegetables" to Activation.OFF))))
    }
}
