package com.example.bookingregister.finance.pms

import org.junit.Assert.*
import org.junit.Test

class PmsFinanceChromeTest {
    @Test fun footerDestinationsDoNotRepeatTheirTitles() {
        listOf("Expenses", "Purchase", "Manpower", "Business health").forEach {
            assertNull(pmsFinanceDetailTitle(it))
        }
    }

    @Test fun detailAndNonFooterDestinationsKeepTheirOwnTitles() {
        assertEquals("Payments & Dues", pmsFinanceDetailTitle("Expenses", duesOnly = true))
        assertEquals("Salary payments", pmsFinanceDetailTitle("Manpower", manpowerDetailTitle = "Salary payments"))
        assertEquals("Staff advances", pmsFinanceDetailTitle("Manpower", manpowerDetailTitle = "Staff advances"))
        assertEquals("Vendors", pmsFinanceDetailTitle("Vendors"))
        assertEquals("Global Catalog", pmsFinanceDetailTitle("Catalog"))
    }
}
