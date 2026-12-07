package com.example.bookingregister.finance.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Pure management calendar, independent of the legacy Booking Register report calendar. */
internal object FinanceManagementCalendar {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val shape = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
    fun parse(text: String): LocalDate {
        require(shape.matches(text))
        val d = LocalDate.parse(text)
        require(d.year in 1900..9998)
        return d
    }
    fun businessDate(epochMillis: Long): LocalDate =
        parse(Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate().toString())
    fun periods(date: LocalDate): ManagementPeriods {
        parse(date.toString())
        val monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val month = date.withDayOfMonth(1)
        val fy = LocalDate.of(if (date.monthValue >= 4) date.year else date.year - 1, 4, 1)
        return ManagementPeriods(monday, monday.plusDays(7), month, month.plusMonths(1), fy, fy.plusYears(1))
    }
}
internal data class ManagementPeriods(
    val weekStart: LocalDate, val weekEndExclusive: LocalDate,
    val monthStart: LocalDate, val monthEndExclusive: LocalDate,
    val financialYearStart: LocalDate, val financialYearEndExclusive: LocalDate
)
internal object FinanceWireContract {
    private val shape = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,127}")
    fun id(value: String): String {
        require(shape.matches(value) && value.uppercase(java.util.Locale.ROOT).replace('-', '_')
            !in setOf("ALL", "ALL_PROPERTIES", "MAIN_PROPERTY"))
        return value
    }
    /** JSON integer decoding must use exact text, never a Double. */
    fun paise(text: String): InrMoney {
        require(Regex("0|-?[1-9][0-9]*").matches(text))
        return InrMoney(text.toLong())
    }
}
internal enum class FinanceDraftState { DRAFT, PENDING, REJECTED, SERVER_CONFIRMED }
internal enum class FinanceReadFreshness { SERVER_PAGE, CACHED, STALE, UNAVAILABLE }
internal data class FinanceWirePage(
    val scope: FinancialScope,
    val start: LocalDate,
    val endExclusive: LocalDate,
    val limit: Int,
    val nextCursor: String?,
    val completeLedgerWindow: Boolean,
    val historicalCoverage: Boolean,
    val freshness: FinanceReadFreshness
) {
    init {
        FinanceWireContract.id(scope.organizationId)
        FinanceWireContract.id(scope.propertyId)
        FinanceManagementCalendar.parse(start.toString())
        FinanceManagementCalendar.parse(endExclusive.toString())
        require(start < endExclusive && limit in 1..100)
        require(!completeLedgerWindow || (nextCursor == null && freshness == FinanceReadFreshness.SERVER_PAGE))
        // Step 2E never establishes legacy historical completeness.
        require(!historicalCoverage)
    }
}
