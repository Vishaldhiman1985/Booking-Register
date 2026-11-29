package com.bookingregister.reporting

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Test
import org.junit.Assert.*

class ReportEngineTest {
    private fun days(month: YearMonth, occupied: Int, revenue: Long) =
        (1..month.lengthOfMonth()).map { Day("P", month.atDay(it), 10, occupied, revenue, revenue / 3, true) }
    private val jan = YearMonth.of(2026, 1)
    private val feb = YearMonth.of(2026, 2)
    private val scope = Scope(setOf("P"), jan.atDay(1), feb.atEndOfMonth())
    @Test fun monthlyNormalizationAndFiltering() {
        val e = ReportEngine(days(jan, 2, 200000) + days(feb, 4, 400000), listOf(
            Expense("1","P",jan.atDay(1),620000,"HK","Laundry",CostKind.VARIABLE),
            Expense("2","P",feb.atDay(1),1120000,"HK","Laundry",CostKind.VARIABLE),
            Expense("3","P",feb.atDay(1),100000,"Kitchen","Food",CostKind.VARIABLE,true)))
        val rows = e.monthly(scope, Filter(type="Laundry"))
        assertEquals(10000.0, rows[0].current.metrics.perOccupiedPaise!!, 0.01)
        assertEquals(10000.0, rows[1].current.metrics.perOccupiedPaise!!, 0.01)
        assertEquals(Health.STABLE, rows[1].state)
        assertEquals(0L, rows[1].potentialExcessPaise)
        assertEquals(100000L, e.metrics(scope).kitchenExpense)
    }
    @Test fun missingAndZeroOccupancyAreNotHealthy() {
        val e = ReportEngine(days(jan, 0, 0) + days(feb, 4, 400000).drop(1), emptyList())
        val rows = e.monthly(scope)
        assertNull(rows[0].current.metrics.perOccupiedPaise)
        assertFalse(rows[1].current.metrics.complete)
        assertEquals(Health.INSUFFICIENT, rows[1].state)
    }
    @Test(expected=IllegalArgumentException::class) fun duplicateExpenseRejected() {
        val x = Expense("1","P",jan.atDay(1),100,"HK","Laundry",CostKind.VARIABLE)
        ReportEngine(emptyList(), listOf(x,x))
    }
    @Test fun annualWeightedRatio() {
        val e = ReportEngine(days(jan, 2, 200000) + days(feb, 4, 400000), listOf(
            Expense("1","P",jan.atDay(1),620000,"HK","Laundry",CostKind.VARIABLE),
            Expense("2","P",feb.atDay(1),2240000,"HK","Laundry",CostKind.VARIABLE)))
        assertEquals(2860000.0 / 174, e.metrics(scope).perOccupiedPaise!!, 0.01)
        assertEquals(Health.WORSENING, e.monthly(scope).last().state)
    }
}
