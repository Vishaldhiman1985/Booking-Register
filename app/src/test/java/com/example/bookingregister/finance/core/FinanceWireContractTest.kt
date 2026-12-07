package com.example.bookingregister.finance.core

import org.junit.Assert.*
import org.junit.Test

class FinanceWireContractTest {
    @Test fun sharedContractFixtures() {
        val input = requireNotNull(javaClass.classLoader?.getResourceAsStream("finance-step2e.tsv"))
        input.bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith("#") }.forEach { row ->
                val (kind, value, expected) = row.split('\t')
                when (kind) {
                    "paise", "id", "date" -> {
                        val result = runCatching {
                            when (kind) {
                                "paise" -> FinanceWireContract.paise(value)
                                "id" -> FinanceWireContract.id(value)
                                else -> FinanceManagementCalendar.parse(value)
                            }
                        }
                        assertEquals(row, expected == "OK", result.isSuccess)
                    }
                    "period" -> {
                        val p = FinanceManagementCalendar.periods(FinanceManagementCalendar.parse(value))
                        assertEquals(row, expected, listOf(p.weekStart, p.weekEndExclusive, p.monthStart,
                            p.monthEndExclusive, p.financialYearStart, p.financialYearEndExclusive).joinToString("|"))
                    }
                    "instant" -> assertEquals(row, expected, FinanceManagementCalendar.businessDate(value.toLong()).toString())
                    else -> fail("Unknown fixture kind")
                }
            }
        }
    }
    @Test fun pageDoesNotInventHistoricalCompleteness() {
        val start = FinanceManagementCalendar.parse("2030-04-01")
        val page = FinanceWirePage(FinancialScope("org", "p"), start, start.plusDays(1),
            100, null, true, false, FinanceReadFreshness.SERVER_PAGE)
        assertThrows(IllegalArgumentException::class.java) { page.copy(historicalCoverage = true) }
        assertThrows(IllegalArgumentException::class.java) { page.copy(nextCursor = "next") }
        assertThrows(IllegalArgumentException::class.java) { page.copy(freshness = FinanceReadFreshness.CACHED) }
        assertThrows(IllegalArgumentException::class.java) { page.copy(limit = 101) }
        assertThrows(IllegalArgumentException::class.java) { page.copy(scope = FinancialScope("org", "ALL")) }
    }
}
