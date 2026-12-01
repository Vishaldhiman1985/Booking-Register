package com.example.bookingregister.finance.dev

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class HotelMonthlyStockPolicyTest {
    private fun q(id: String, qty: Double, unit: String = "Kg") = HotelStockQuantity(id, id, unit, qty)

    @Test fun carriesClosingAndCalculatesConsumption() {
        val result = HotelMonthlyStockPolicy.balance(listOf(q("rice", 10.0)), listOf(q("rice", 100.0)), listOf(q("rice", 25.6)))
        assertEquals(84.4, result.single().quantity, 0.000001)
    }
    @Test fun zeroClosingAllowed() {
        assertEquals(3.0, HotelMonthlyStockPolicy.balance(emptyList(), listOf(q("dal", 3.0)), listOf(q("dal", 0.0))).single().quantity, 0.000001)
    }
    @Test fun missingCountBlocked() {
        try { HotelMonthlyStockPolicy.balance(listOf(q("rice", 1.0)), emptyList(), emptyList()); fail("expected failure") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun overcountBlocked() {
        try { HotelMonthlyStockPolicy.balance(listOf(q("rice", 2.0)), emptyList(), listOf(q("rice", 3.0))); fail("expected failure") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun missingCountForSeparateUnitsBlocked() {
        try { HotelMonthlyStockPolicy.balance(listOf(q("milk", 2.0, "Packet")), listOf(q("milk", 1.0, "Litre")), listOf(q("milk", 1.0, "Packet"))); fail("expected failure") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun mergesMultipleReceipts() {
        assertEquals(11.5, HotelMonthlyStockPolicy.merge(listOf(q("rice", 10.0), q("rice", 1.5))).single().quantity, 0.000001)
    }

    @Test fun gramsAndKilogramsCombineWithoutChangingReceiptUnits() {
        val opening = listOf(q("masala", 1.0, "kg"))
        val purchases = listOf(q("masala", 250.0, "gram"), q("masala", 0.25, "kg"))
        val closing = listOf(q("masala", 750.0, "gram"))
        val result = HotelMonthlyStockPolicy.balance(opening, purchases, closing).single()
        assertEquals("kg", result.unit)
        assertEquals(0.75, result.quantity, 0.000001)
        assertEquals("gram", purchases.first().unit)
        assertEquals(250.0, purchases.first().quantity, 0.0)
    }

    @Test fun differentUnitsRemainSeparateWithoutCreatingNewItemIds() {
        val opening = listOf(q("detergent", 2.0, "piece"))
        val purchases = listOf(q("detergent", 5.0, "kg"), q("detergent", 1000.0, "gram"))
        val closing = listOf(q("detergent", 1.0, "piece"), q("detergent", 3.0, "kg"))
        val result = HotelMonthlyStockPolicy.balance(opening, purchases, closing)
        assertEquals(2, result.size)
        assertEquals(setOf("detergent"), result.map { it.itemId }.toSet())
        assertEquals(1.0, result.single { it.unit == "piece" }.quantity, 0.000001)
        assertEquals(3.0, result.single { it.unit == "kg" }.quantity, 0.000001)
    }

    @Test fun closeCannotSilentlyZeroMissingStock() {
        try {
            HotelMonthlyStockPolicy.completeClosing(emptyList(), listOf(q("rice", 10.0)), emptyList())
            fail("missing physical count must fail")
        } catch (_: IllegalArgumentException) { }
    }
    @Test fun explicitZeroIsAcceptedAndEmptyCarryForwardNeedsNoCount() {
        val opening = listOf(q("old", 0.0), q("rice", 2.0))
        val received = listOf(q("dal", 1.0))
        assertEquals(setOf("rice", "dal"), HotelMonthlyStockPolicy.requiredCounts(opening, received).map { it.itemId }.toSet())
        val close = HotelMonthlyStockPolicy.completeClosing(opening, received, listOf(q("rice", 0.0), q("dal", 1.0)))
        assertEquals(0.0, close.single { it.itemId == "rice" }.quantity, 0.0)
    }
    @Test fun departmentDefaultsMatchPhysicalCountingOwners() {
        assertEquals("Kitchen", HotelStockDepartmentPolicy.department("grocery"))
        assertEquals("Kitchen", HotelStockDepartmentPolicy.department("beverages", "tea"))
        assertEquals("Kitchen", HotelStockDepartmentPolicy.department("beverages", "coffee"))
        assertEquals("Housekeeping", HotelStockDepartmentPolicy.department("linen"))
        assertEquals("Housekeeping", HotelStockDepartmentPolicy.department("cleaning", "master_0537"))
        assertEquals("Housekeeping", HotelStockDepartmentPolicy.department("cleaning", "master_0562"))
        assertEquals("Housekeeping", HotelStockDepartmentPolicy.department("beverages", "master_0292"))
        assertEquals("Maintenance", HotelStockDepartmentPolicy.department("cleaning", "master_0572"))
        assertEquals("Kitchen", HotelStockDepartmentPolicy.department("cleaning", "master_0547"))
        assertEquals("Kitchen", HotelStockDepartmentPolicy.department("fuel", "fuel_lpg_refill"))
        assertEquals("Maintenance", HotelStockDepartmentPolicy.department("fuel", "fuel_diesel"))
        assertEquals("Services", HotelStockDepartmentPolicy.department("garden", "master_1126"))
        assertEquals(HotelStockDepartmentPolicy.REVIEW, HotelStockDepartmentPolicy.department(null))
        assertEquals(HotelStockDepartmentPolicy.REVIEW, HotelStockDepartmentPolicy.department("fuel", "unknown"))
        assertEquals(false, HotelStockDepartmentPolicy.order.any { it.contains("Shared", ignoreCase = true) })
    }

    @Test fun partialDraftCanBeSavedBeforeAllStockIsCounted() {
        val opening = listOf(q("rice", 2.0))
        val received = listOf(q("dal", 10.0))
        val draft = HotelMonthlyStockPolicy.draftLines(opening, received, listOf(q("rice", 0.0)))
        val restored = HotelMonthlyStockPolicy.validDraftCounts(opening, received, draft)
        assertEquals(listOf(q("rice", 0.0)), restored)
        try {
            HotelMonthlyStockPolicy.completeClosing(opening, received, restored)
            fail("partial draft must not approve the month")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun newReceiptRequiresRecountOnlyForChangedItem() {
        val opening = listOf(q("rice", 2.0))
        val received = listOf(q("dal", 10.0), q("tea", 2.0))
        val draft = HotelMonthlyStockPolicy.draftLines(opening, received, listOf(q("rice", 1.0), q("dal", 3.0), q("tea", 0.0)))
        val updated = HotelMonthlyStockPolicy.validDraftCounts(opening, received + q("dal", 1.0), draft)
        assertEquals(listOf(q("rice", 1.0), q("tea", 0.0)), updated)
    }

    @Test fun draftRetainsCountAcrossExactMetricRepresentation() {
        val original = listOf(q("rice", 1.0, "kg"))
        val draft = HotelMonthlyStockPolicy.draftLines(emptyList(), original, listOf(q("rice", 250.0, "gram")))
        val restored = HotelMonthlyStockPolicy.validDraftCounts(emptyList(), listOf(q("rice", 1000.0, "gram")), draft)
        assertEquals(listOf(q("rice", 250.0, "gram")), restored)
    }
}
