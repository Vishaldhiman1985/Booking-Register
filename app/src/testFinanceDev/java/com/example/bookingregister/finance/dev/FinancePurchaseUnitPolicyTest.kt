package com.example.bookingregister.finance.dev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FinancePurchaseUnitPolicyTest {
    private val policy = FinancePurchaseUnitPolicy

    @Test fun equivalentMetricUnitsConvertAutomatically() {
        assertEquals(0.075, policy.convertStock(75.0, "gram", "kg"), 0.0)
        assertEquals(75.0, policy.convertStock(0.075, "kg", "gram"), 0.0)
        assertEquals(0.25, policy.convertStock(250.0, "ml", "litre"), 0.0)
        assertEquals(250.0, policy.convertStock(0.25, "Litre", "ml"), 0.0)
        assertEquals("kg", policy.stockFamily("grams"))
        assertEquals("litre", policy.stockFamily("ml"))
        assertEquals(0.0, policy.convertStock(0.0, "kg", "gram"), 0.0)
    }

    @Test fun unknownPackSizesAreNotAssumed() {
        assertNull(policy.exactFactor("packet", "kg"))
        assertNull(policy.exactFactor("litre", "piece"))
        assertEquals("packet", policy.stockFamily("packet"))
        assertEquals("piece", policy.stockFamily("piece"))
        rejects { policy.convertStock(2.0, "packet", "kg") }
        rejects { policy.convertStock(1.0, "service", "piece") }
    }

    @Test fun selectorAllowsDifferentPhysicalUnitsAndRejectsInvalidStockQuantities() {
        assertTrue("kg" in policy.options("piece", "piece"))
        assertTrue("gram" in policy.options("kg", "kg"))
        assertTrue("packet" in policy.options("kg", "gram"))
        assertTrue("service" !in policy.options("kg", "service"))
        assertEquals(listOf("service"), policy.options("service", "piece"))
        rejects { policy.convertStock(-1.0, "kg", "kg") }
        rejects { policy.convertStock(Double.NaN, "kg", "kg") }
    }

    private fun rejects(operation: () -> Unit) {
        var rejected = false
        try { operation() } catch (_: IllegalArgumentException) { rejected = true }
        assertTrue("Expected invalid conversion to be rejected", rejected)
    }
}
