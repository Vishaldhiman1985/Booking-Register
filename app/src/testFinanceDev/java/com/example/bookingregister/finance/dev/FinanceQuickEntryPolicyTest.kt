package com.example.bookingregister.finance.dev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FinanceQuickEntryPolicyTest {
    private val rice = HotelPurchaseItem("rice", "grocery", "Rice", "kg")
    private val flour = HotelPurchaseItem("atta", "grocery", "Wheat Flour", "kg")
    private val garlic = HotelPurchaseItem("garlic", "vegetables", "Garlic", "kg")
    private val broom = HotelPurchaseItem("master_0578", "housekeeping", "Broom", "piece")
    private val items = listOf(rice, flour, garlic, broom, rice.copy(id = "archived", active = false))

    @Test fun everydayNamesSearchTheSameItemWithoutRenamingIt() {
        assertEquals("Aata / Wheat Flour", FinanceQuickEntryPolicy.displayName(flour))
        assertEquals("Jhaadu / Broom", FinanceQuickEntryPolicy.displayName(broom))
        listOf("aata", "atta", "wheat flour").forEach {
            assertEquals(listOf("atta"), FinanceQuickEntryPolicy.orderedItems(items, it, emptyMap(), emptyMap()).map { item -> item.id })
        }
        listOf("lehsun", "lahsun", "garlic").forEach {
            assertEquals("garlic", FinanceQuickEntryPolicy.orderedItems(items, it, emptyMap(), emptyMap()).single().id)
        }
        assertEquals("Wheat Flour", flour.name)
        assertEquals("kg", flour.unit)
    }

    @Test fun selectedAndFrequentItemsRankFirstWithoutShowingArchivedItems() {
        val sorted = FinanceQuickEntryPolicy.orderedItems(items, "", mapOf("garlic" to 7, "rice" to 4), mapOf("master_0578" to 2.0))
        assertEquals(listOf("master_0578", "garlic", "rice", "atta"), sorted.map { it.id })
    }

    @Test fun departmentContextKeepsKitchenCleaningSeparateFromRoomCleaningAndLaundryWashingSeparateFromLinen() {
        assertTrue(FinanceQuickEntryPolicy.departmentMatches("Kitchen", "F&B"))
        assertFalse(FinanceQuickEntryPolicy.departmentMatches("Kitchen", "Housekeeping"))
        assertEquals("HE0201", FinanceQuickEntryPolicy.preferredCode("Kitchen", "grocery"))
        assertEquals("HE0403", FinanceQuickEntryPolicy.preferredCode("Housekeeping", "cleaning"))
        assertEquals("HE0405", FinanceQuickEntryPolicy.preferredCode("Housekeeping", "linen"))
        assertEquals(null, FinanceQuickEntryPolicy.preferredCode("Kitchen", "kitchen"))
    }

    @Test fun billPaymentAllocationsNeverExceedTotalOrInventMoney() {
        val amounts = listOf(12345L, 5001L, 1000L)
        assertEquals(listOf(0L, 0L, 0L), FinanceQuickEntryPolicy.allocatePaid(amounts, 0L))
        assertEquals(amounts, FinanceQuickEntryPolicy.allocatePaid(amounts, amounts.sum()))
        assertEquals(listOf(12345L, 1L, 0L), FinanceQuickEntryPolicy.allocatePaid(amounts, 12346L))
    }

    @Test(expected = IllegalArgumentException::class)
    fun overpaymentRejected() {
        FinanceQuickEntryPolicy.allocatePaid(listOf(100L), 101L)
    }

    @Test fun oldOrderConstructorsRemainCompatible() {
        val order = HotelPurchaseOrder("old", "vendor", "Old supplier", 1L,
            listOf(HotelPurchaseOrderLine("rice", "Rice", 1.0, "kg")), "PLACED")
        assertEquals("Unassigned", order.department)
        HotelPurchaseOrderPolicy.validate(order)
    }

    @Test fun supplierFirstSearchAllowsSeveralSuppliersForTheSameItemGroup() {
        val groceryVendor = HotelPurchaseVendor("v1", "Grocery Store", "", setOf("grocery"))
        val supermarket = HotelPurchaseVendor("v2", "Supermarket", "", setOf("grocery", "vegetables", "housekeeping"))
        val groceryItems = HotelPurchasePolicy.itemsForVendor(groceryVendor, items)
        val supermarketItems = HotelPurchasePolicy.itemsForVendor(supermarket, items)

        assertEquals(listOf("rice", "atta"), groceryItems.map { it.id })
        assertEquals("atta", FinanceQuickEntryPolicy.orderedItems(groceryItems, "aata", emptyMap(), emptyMap()).single().id)
        assertTrue(FinanceQuickEntryPolicy.orderedItems(groceryItems, "lehsun", emptyMap(), emptyMap()).isEmpty())
        assertEquals("garlic", FinanceQuickEntryPolicy.orderedItems(supermarketItems, "lehsun", emptyMap(), emptyMap()).single().id)
        assertEquals("master_0578", FinanceQuickEntryPolicy.orderedItems(supermarketItems, "jhaadu", emptyMap(), emptyMap()).single().id)
        HotelPurchasePolicy.validateOrderItems(groceryVendor, listOf("atta", "rice"), items)
        HotelPurchasePolicy.validateOrderItems(supermarket, listOf("atta", "garlic"), items)
    }

    @Test(expected = IllegalArgumentException::class)
    fun orderCannotRetainAnItemFromAnotherSuppliersGroups() {
        val vendor = HotelPurchaseVendor("v1", "Grocery Store", "", setOf("grocery"))
        HotelPurchasePolicy.validateOrderItems(vendor, listOf("atta", "garlic"), items)
    }

    @Test(expected = IllegalArgumentException::class)
    fun orderCannotSilentlyDropArchivedItemsAtSaveTime() {
        val vendor = HotelPurchaseVendor("v1", "Grocery Store", "", setOf("grocery"))
        HotelPurchasePolicy.validateOrderItems(vendor, listOf("atta", "archived"), items)
    }

    @Test(expected = IllegalArgumentException::class)
    fun orderCannotSilentlyDropUnknownItemsAtSaveTime() {
        val vendor = HotelPurchaseVendor("v1", "Grocery Store", "", setOf("grocery"))
        HotelPurchasePolicy.validateOrderItems(vendor, listOf("atta", "missing"), items)
    }

    @Test fun supplierFirstSelectionKeepsEnteredQuantityAndUnit() {
        val vendor = HotelPurchaseVendor("v1", "Grocery Store", "", setOf("grocery"))
        val selected = FinanceSharedItemSelectionPolicy.selectedLines(
            HotelPurchasePolicy.itemsForVendor(vendor, items), mapOf("atta" to 250.0), mapOf("atta" to "gram")
        ).single()
        assertEquals("atta", selected.first.id)
        assertEquals("gram", selected.first.unit)
        assertEquals(250.0, selected.second, 0.0)
        assertEquals("kg", flour.unit)
    }

}
