package com.example.bookingregister.finance.dev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FinancePurchaseUnitPolicyTest {
    private val policy = FinancePurchaseUnitPolicy

    @Test fun exactConversionsAndRoundTrips() {
        assertEquals(0.075, policy.stockQuantity("75", "gram", "kg"), 0.0)
        assertEquals(75.0, policy.displayedQuantity(0.075, "kg", "gram")!!, 0.0)
        assertEquals(0.25, policy.stockQuantity("250", "ml", "litre"), 0.0)
        assertEquals(250.0, policy.displayedQuantity(0.25, "litre", "ml")!!, 0.0)
        assertEquals(2500.0, policy.stockQuantity("2.5", "kg", "gram"), 0.0)
        assertEquals(24.0, policy.stockQuantity("2", "dozen", "piece"), 0.0)
        assertEquals(4.0, policy.stockQuantity("2", "pair", "piece"), 0.0)
        assertEquals("1 piece", policy.label(1.0, "piece", "dozen"))
        assertEquals("75 gram", policy.label(0.075, "kg", "gram"))
    }

    @Test fun packagingRequiresActualContents() {
        assertNull(policy.exactFactor("packet", "kg"))
        assertNull(policy.exactFactor("litre", "piece"))
        rejects { policy.stockQuantity("2", "packet", "kg") }
        rejects { policy.stockQuantity("2", "bottle", "litre", "0") }
        assertEquals(0.2, policy.stockQuantity("2", "packet", "kg", "0.1"), 0.0)
        assertEquals(1.5, policy.stockQuantity("3", "bottle", "litre", "0.5"), 0.0)
        assertEquals(4.0, policy.stockQuantity("2", "litre", "piece", "2"), 0.0)
        assertEquals("0.2 kg", policy.label(0.2, "kg", "packet"))
    }

    @Test fun rejectsInvalidQuantitiesAndServiceConversions() {
        rejects { policy.stockQuantity("-1", "kg", "kg") }
        rejects { policy.stockQuantity("NaN", "kg", "kg") }
        rejects { policy.stockQuantity("Infinity", "kg", "kg") }
        rejects { policy.stockQuantity("1", "packet", "kg", "-1") }
        rejects { policy.stockQuantity("1", "service", "piece", "1") }
        rejects { policy.stockQuantity("1", "piece", "service", "1") }
        assertEquals(0.0, policy.stockQuantity("0", "packet", "kg"), 0.0)
        assertEquals(listOf("service"), policy.options("service", "piece"))
        assertTrue("service" !in policy.options("kg", "service"))
        assertTrue("ream" in policy.options("piece", "ream"))
    }

    private fun rejects(operation: () -> Unit) {
        var rejected = false
        try { operation() } catch (_: IllegalArgumentException) { rejected = true }
        assertTrue("Expected invalid conversion to be rejected", rejected)
    }
}
