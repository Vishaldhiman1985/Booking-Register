package com.example.bookingregister.recurring

import com.example.bookingregister.catalogue.CatalogueScope
import com.example.bookingregister.finance.core.FinanceManagementCalendar
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

internal enum class RecurringFrequency(val months: Long) {
    WEEKLY(0), MONTHLY(1), QUARTERLY(3), HALF_YEARLY(6), YEARLY(12)
}
internal data class RecurringKey(val scope: CatalogueScope, val id: String) {
    init { require(Regex("recurring_[a-z0-9][a-z0-9_-]{0,79}").matches(id)) }
    fun occurrence(slot: Long): String {
        require(slot >= 0)
        return scope.organizationId + ":" + scope.propertyId + ":" + id + ":" + slot
    }
}
internal data class RecurringSchedule(
    val startDate: LocalDate, val firstDueDate: LocalDate, val endDate: LocalDate?,
    val frequency: RecurringFrequency, val anchorDay: Int?, val endOfMonth: Boolean
) {
    init {
        RecurringForecast.validDate(startDate); RecurringForecast.validDate(firstDueDate)
        endDate?.let(RecurringForecast::validDate)
        require(firstDueDate >= startDate && (endDate == null || endDate >= firstDueDate))
        if (frequency == RecurringFrequency.WEEKLY) require(anchorDay == null && !endOfMonth)
        else {
            require(anchorDay != null && anchorDay in 1..31 && (!endOfMonth || anchorDay == 31))
            require(firstDueDate.dayOfMonth == minOf(anchorDay, firstDueDate.lengthOfMonth()))
        }
    }
    /** Slot is anchored to first due, never to previous clamped day. */
    fun due(slot: Long): LocalDate? {
        require(slot >= 0)
        if (slot > 500_000) return null // beyond supported calendar for every frequency
        val result = if (frequency == RecurringFrequency.WEEKLY) firstDueDate.plusWeeks(slot)
        else YearMonth.from(firstDueDate).plusMonths(slot * frequency.months).let {
            it.atDay(minOf(requireNotNull(anchorDay), it.lengthOfMonth()))
        }
        return result.takeIf { it.year <= 9998 && (endDate == null || it <= endDate) }
    }
    fun seek(from: LocalDate): Long {
        RecurringForecast.validDate(from)
        if (from <= firstDueDate) return 0
        val approx = if (frequency == RecurringFrequency.WEEKLY) ChronoUnit.DAYS.between(firstDueDate, from) / 7
        else ChronoUnit.MONTHS.between(YearMonth.from(firstDueDate),YearMonth.from(from)) / frequency.months
        val candidate = due(approx)
        return if (candidate != null && candidate < from) approx + 1 else approx
    }
    fun isBoundary(day: LocalDate): Boolean = due(seek(day)) == day
}
internal data class RecurringAmountTerm(val effectiveDate: LocalDate, val amountPaise: Long) {
    init { RecurringForecast.validDate(effectiveDate); require(amountPaise in 1..9_007_199_254_740_991L) }
}
internal data class RecurringOccurrence(val key: String,val slot: Long,val dueDate: LocalDate,val amountPaise: Long)
internal data class RecurringPage(val rows: List<RecurringOccurrence>,val nextAfterSlot: Long?)
internal object RecurringForecast {
    fun validDate(value: LocalDate) { FinanceManagementCalendar.parse(value.toString()) }
    /** Configuration forecast only. No financial record, tax calculation or side effect. */
    fun page(key: RecurringKey,schedule: RecurringSchedule,terms: List<RecurringAmountTerm>,
             from: LocalDate,through: LocalDate,limit: Int=100,afterSlot: Long?=null,cutoff: LocalDate?=null): RecurringPage {
        validDate(from); validDate(through)
        require(ChronoUnit.DAYS.between(from,through) in 0..365 && limit in 1..100)
        require(afterSlot == null || afterSlot in 0..500_000)
        require(terms.size in 1..1000 && terms.first().effectiveDate == schedule.firstDueDate)
        require(terms.zipWithNext().all { (a,b) -> a.effectiveDate < b.effectiveDate })
        require(terms.all { schedule.isBoundary(it.effectiveDate) })
        cutoff?.let { validDate(it); require(schedule.isBoundary(it)) }
        var slot=maxOf(schedule.seek(from), (afterSlot ?: -1)+1)
        val rows=mutableListOf<RecurringOccurrence>()
        while (rows.size <= limit) {
            val day=schedule.due(slot) ?: break
            if (day>through || (cutoff!=null && day>=cutoff)) break
            val term=terms.last { it.effectiveDate <= day }
            rows.add(RecurringOccurrence(key.occurrence(slot),slot,day,term.amountPaise)); slot++
        }
        return RecurringPage(rows.take(limit),if(rows.size>limit) rows[limit-1].slot else null)
    }
}
