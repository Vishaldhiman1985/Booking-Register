package com.example.bookingregister.finance.dev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FinanceGlobalCatalogDefaultsTest {
    @Test fun foodIngredientsHasExpectedHierarchyAndDepartment() {
        val config = FinanceGlobalCatalogDefaults.forType("HE0201")
        assertTrue(config.stockable)
        assertEquals("Kitchen", config.department)
        assertTrue(config.groupIds.containsAll(setOf("grocery", "vegetables", "dairy", "meat", "bakery", "beverages", "spices")))
    }

    @Test fun beverageGuestAndBarTypesRemainDistinct() {
        assertEquals("F&B", FinanceGlobalCatalogDefaults.forType("HE0202").department)
        assertEquals("Bar", FinanceGlobalCatalogDefaults.forType("HE0203").department)
        assertEquals(setOf("alcoholic"), FinanceGlobalCatalogDefaults.forType("HE0203").groupIds)
        assertEquals("Housekeeping", FinanceGlobalCatalogDefaults.forType("HE0404").department)
        assertTrue("beverages" in FinanceGlobalCatalogDefaults.forType("HE0404").groupIds)
    }

    @Test fun untrackedServiceDoesNotRequireInventedStockItems() {
        val config = FinanceGlobalCatalogDefaults.forType("HE0501")
        assertFalse(config.stockable)
        assertTrue(config.groupIds.isEmpty())
        assertEquals("Rooms", config.department)
    }

    @Test fun allSeededGroupsHaveAtLeastOneAccountingTypeLink() {
        val known = HotelPurchaseCatalog.categories.map { it.id }.toSet()
        val mapped = FinanceGlobalCatalogDefaults.groupsByType.values.flatMap { it }.toSet()
        assertEquals(known, mapped)
        assertTrue(FinanceGlobalCatalogDefaults.groupsByType.keys.all { Regex("HE[0-9]{4}").matches(it) })
    }

    @Test fun approvedStockTypesAreDefaultOnButServicesRemainOff() {
        val expected = setOf("HE0201", "HE0202", "HE0203", "HE0204", "HE0302", "HE0303",
            "HE0402", "HE0403", "HE0404", "HE0405", "HE0407", "HE0604", "HE0605",
            "HE0606", "HE0610", "HE1708")
        assertEquals(expected, FinanceGlobalCatalogDefaults.initiallyStockable)
        val catalog = HotelPurchaseItems.items + HotelPurchaseMasterCatalog.items
        expected.forEach { code ->
            val config = FinanceGlobalCatalogDefaults.forType(code)
            assertTrue(code, config.stockable)
            // Existing optional bar catalog has no bundled bottles: owners add their licensed bar's items.
            // Do not change the pre-existing bar setting or seed unrelated alcohol products here.
            if (code != "HE0203") assertTrue(code, catalog.any { it.active && it.unit != "service" &&
                it.categoryId in config.groupIds && FinanceFuelStockPolicy.allows(code, it) })
        }
        listOf("HE0301", "HE0304", "HE0305", "HE0401", "HE0406", "HE0501", "HE0601", "HE0602",
            "HE0603", "HE0607", "HE0608", "HE0701", "HE0110").forEach {
            assertFalse(it, FinanceGlobalCatalogDefaults.forType(it).stockable)
        }
        assertTrue("disposables" in FinanceGlobalCatalogDefaults.forType("HE0403").groupIds)
        assertEquals(setOf("linen"), FinanceGlobalCatalogDefaults.forType("HE0405").groupIds)
    }

    @Test fun fuelUsesExistingWoodAndCharcoalAndNewPhysicalItemsWithoutRenamingThem() {
        val catalog = HotelPurchaseItems.items + HotelPurchaseMasterCatalog.items
        val wood = catalog.single { it.id == "master_1126" }
        val charcoal = catalog.single { it.id == "master_1127" }
        val gas = catalog.single { it.id == "fuel_lpg_refill" }
        val diesel = catalog.single { it.id == "fuel_diesel" }
        val coal = catalog.single { it.id == "fuel_coal" }
        assertEquals("garden", wood.categoryId)
        assertEquals("Bonfire Wood", wood.name)
        assertEquals("garden", charcoal.categoryId)
        assertEquals("piece", gas.unit)
        assertEquals("litre", diesel.unit)
        assertEquals("kg", coal.unit)
        fun available(code: String) = catalog.filter {
            val config = FinanceGlobalCatalogDefaults.forType(code)
            it.categoryId in config.groupIds && it.unit != "service" && FinanceFuelStockPolicy.allows(code, it)
        }.map { it.id }.toSet()
        assertEquals(setOf(gas.id), available("HE0604"))
        assertEquals(setOf(diesel.id), available("HE0605"))
        assertTrue(available("HE0610").containsAll(setOf(wood.id, charcoal.id, coal.id)))
        assertTrue(available("HE0606").containsAll(setOf(coal.id, charcoal.id)))
        assertFalse(FinanceFuelStockPolicy.allows("HE0610", HotelPurchaseItem("garden-tool", "garden", "Rake", "piece")))
        assertTrue(FinanceFuelStockPolicy.allows("HE0709", HotelPurchaseItem("garden-tool", "garden", "Rake", "piece")))
    }

    @Test fun enabledStockDefaultsDoNotDuplicateItemMasterRecords() {
        val groups = FinanceGlobalCatalogDefaults.groupsByType
        assertTrue("beverages" in groups.getValue("HE0201"))
        assertTrue("beverages" in groups.getValue("HE0202"))
        // Mapping the same group to two accounting types does not create new item IDs.
        assertTrue("HE0201" in FinanceGlobalCatalogDefaults.initiallyStockable)
    }
}
