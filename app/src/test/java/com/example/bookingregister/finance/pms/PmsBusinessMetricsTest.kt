package com.example.bookingregister.finance.pms

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class PmsBusinessMetricsTest {
    @Test fun expensesCountBillAndSalaryOnceNotCashSettlement() {
        val d=LocalDate.of(2026,1,1)
        val bill=PmsBill("b","v","Supplier","HC02","HE0201","Kitchen",20000,20000,d,false,"",false)
        val p=PmsPeopleSnapshot(emptyList(),emptyList(),listOf(
            PmsCharge("salary","SALARY","e","Chef","Kitchen","HE0101",YearMonth.from(d),d,30000,10000,0,0,10000)
        ),listOf(PmsAdvance("a","e","Chef",d,10000,0,"Cash")),emptyList(),mapOf(d to 100000L))
        assertTrue(p.reconciles())
        val m=PmsBusinessMetrics.month(YearMonth.from(d),PmsFinanceBookingFacts.Snapshot(1000.0,10,20,50,0.0,0.0,0.0,0.0,0.0,0.0),
            PmsLedgerSnapshot(emptyList(),listOf(bill),emptyList()),p)
        assertEquals(50000L,m.cost)
        assertEquals(150000L,m.surplus)
        assertEquals(5000L,m.kitchenPerHundred)
        assertEquals(3000L,m.salaryPerNight)
        assertFalse(p.copy(advances=emptyList()).reconciles())
    }
    @Test fun noOccupiedRoomsOrFoodRevenueReturnsUnavailableNotZero() {
        val d=YearMonth.of(2026,1)
        val m=PmsBusinessMetrics.month(d,PmsFinanceBookingFacts.Snapshot(0.0,0,0,null,0.0,0.0,0.0,0.0,0.0,0.0),
            PmsLedgerSnapshot(emptyList(),emptyList(),emptyList()),PmsPeopleSnapshot(emptyList(),emptyList(),emptyList(),emptyList(),emptyList(),emptyMap()))
        assertNull(m.kitchenPerHundred)
        assertNull(m.housekeepingPerNight)
    }
}
