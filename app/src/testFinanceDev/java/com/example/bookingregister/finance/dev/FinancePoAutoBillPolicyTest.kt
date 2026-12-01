package com.example.bookingregister.finance.dev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FinancePoAutoBillPolicyTest {
    @Test fun invoiceAndGoodsBothRequired() {
        val p = FinancePoAutoBillPolicy
        assertFalse(p.shouldImport("one", "PLACED", false, 2500.0, emptySet(), emptySet()))
        assertFalse(p.shouldImport("one", "PLACED", true, null, emptySet(), emptySet()))
        assertTrue(p.shouldImport("one", "PLACED", true, 2500.0, emptySet(), emptySet()))
    }

    @Test fun legacyAndManualLinksCannotDuplicate() {
        val p = FinancePoAutoBillPolicy
        assertFalse(p.shouldImport("one", "PLACED", true, 2500.0, setOf("one"), emptySet()))
        assertFalse(p.shouldImport("one", "PLACED", true, 2500.0, emptySet(), setOf("one")))
    }

    @Test fun billIdentityAndPaiseAreStable() {
        val p = FinancePoAutoBillPolicy
        assertEquals("po:one", p.billId("one"))
        assertEquals(240000L, p.amountInPaise(2400.0))
        assertEquals(250L, p.amountInPaise(2.50))
    }

    @Test fun lateInvoiceDoesNotMovePhysicalClosureDate() {
        assertEquals(2000L, FinancePoAutoBillPolicy.ledgerDateMillis(1000L, 2000L))
        assertEquals(1000L, FinancePoAutoBillPolicy.ledgerDateMillis(1000L, null))
    }
}