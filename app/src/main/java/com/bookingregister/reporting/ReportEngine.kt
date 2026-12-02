package com.bookingregister.reporting

import java.time.LocalDate
import java.time.YearMonth
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters

enum class CostKind { FIXED, VARIABLE, MIXED, UNKNOWN }
enum class Grain { WEEK, MONTH, YEAR, LIFETIME }
enum class Health { IMPROVING, STABLE, WORSENING, MIXED, INSUFFICIENT }
data class Expense(val id: String, val property: String, val date: LocalDate, val paise: Long,
    val category: String, val type: String, val kind: CostKind, val kitchen: Boolean = false,
    val controlGroup: ControlGroup? = null, val typeId: String = type, val staffBasis: ComparisonBasis? = null)
internal fun Expense.controllable() = kind==CostKind.VARIABLE || kind==CostKind.MIXED || (kind==CostKind.FIXED && controlGroup==ControlGroup.STAFF_WELFARE && staffBasis!=null)
data class Day(val property: String, val date: LocalDate, val available: Int, val occupied: Int,
    val revenuePaise: Long, val foodRevenuePaise: Long, val complete: Boolean, val staffDays: Long? = null, val roomRevenuePaise: Long? = null, val maintenancePayrollBudgetPaise: Long? = null)
data class Scope(val properties: Set<String>, val start: LocalDate, val end: LocalDate)
data class Filter(val category: String? = null, val type: String? = null, val kind: CostKind? = null, val typeId:String?=null, val controllableOnly:Boolean=false)
data class Rule(val warningPercent: Double = 10.0, val criticalPercent: Double = 20.0) {
    init { require(warningPercent >= 0 && criticalPercent >= warningPercent && criticalPercent.isFinite()) }
}
data class Metrics(val expense: Long, val revenue: Long, val occupied: Long, val available: Long,
    val complete: Boolean, val foodRevenue: Long, val kitchenExpense: Long,
    val fixed: Long, val variable: Long) {
    val profit: Long get() = Math.subtractExact(revenue,expense)
    val kitchenContribution: Long get() = Math.subtractExact(foodRevenue,kitchenExpense)
    val occupancy: Double? get() = ratio(occupied, available, 100.0)
    val perOccupiedPaise: Double? get() = ratio(expense, occupied)
    val revenuePercent: Double? get() = ratio(expense, revenue, 100.0)
    val margin: Double? get() = ratio(profit, revenue, 100.0)
    val kitchenMargin: Double? get() = ratio(kitchenContribution, foodRevenue, 100.0)
}
internal fun Iterable<Long>.checkedSum():Long = fold(0L){a,b->Math.addExact(a,b)}
private fun ratio(n: Long, d: Long, scale: Double = 1.0): Double? =
    if (d > 0) n.toDouble() / d * scale else null
data class Period(val start: LocalDate, val end: LocalDate, val metrics: Metrics)
data class Comparison(val current: Period, val previous: Period?, val unitChange: Double?,
    val revenueRatioChange: Double?, val state: Health, val observation: String,
    val potentialExcessPaise: Long?, val yearOverYearUnitChange: Double? = null,
    val yearOverYearRevenueRatioChange: Double? = null)
class ReportEngine(private val days: List<Day>, private val expenses: List<Expense>, private val today: LocalDate = LocalDate.now()) {
    init {
        require(days.distinctBy { it.property to it.date }.size == days.size) { "Duplicate property-day" }
        require(expenses.distinctBy { it.id }.size == expenses.size) { "Duplicate expense ID" }
        require(days.all { it.available >= 0 && it.occupied in 0..it.available && it.revenuePaise>=0 && it.foodRevenuePaise in 0..it.revenuePaise }) { "Invalid occupancy" }
        require(expenses.all { it.paise >= 0 }) { "Normalize credits before reporting" }
    }
    fun metrics(scope: Scope, filter: Filter = Filter()): Metrics {
        require(scope.properties.isNotEmpty() && !scope.end.isBefore(scope.start))
        val ds = days.filter { it.property in scope.properties && it.date in scope.start..scope.end }
        val es = expenses.filter { it.property in scope.properties && it.date in scope.start..scope.end }
        val selected = es.filter {
            (filter.category == null || it.category == filter.category) &&
            (filter.type == null || it.type == filter.type) &&
            (filter.kind == null || it.kind == filter.kind) && (filter.typeId==null || it.typeId==filter.typeId) && (!filter.controllableOnly || it.controllable())
        }
        val expected = (java.time.temporal.ChronoUnit.DAYS.between(scope.start, scope.end) + 1) * scope.properties.size
        return Metrics(selected.map { it.paise }.checkedSum(), ds.map { it.revenuePaise }.checkedSum(),
            ds.map { it.occupied.toLong() }.checkedSum(), ds.map { it.available.toLong() }.checkedSum(),
            ds.size.toLong() == expected && ds.all { it.complete },
            ds.map { it.foodRevenuePaise }.checkedSum(), es.filter { it.kitchen }.map { it.paise }.checkedSum(),
            es.filter { it.kind == CostKind.FIXED }.map { it.paise }.checkedSum(),
            es.filter { it.kind == CostKind.VARIABLE }.map { it.paise }.checkedSum())
    }
    fun periods(scope: Scope, grain: Grain, filter: Filter = Filter()): List<Period> {
        require(!scope.end.isBefore(scope.start))
        val out = mutableListOf<Period>()
        var start = scope.start
        while (!start.isAfter(scope.end)) {
            val boundary = when (grain) {
                Grain.WEEK -> start.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
                Grain.MONTH -> YearMonth.from(start).atEndOfMonth()
                Grain.YEAR -> LocalDate.of(if (start.monthValue >= 4) start.year + 1 else start.year, 3, 31)
                Grain.LIFETIME -> scope.end
            }
            val end = minOf(boundary, scope.end)
            out += Period(start, end, metrics(scope.copy(start = start, end = end), filter))
            start = end.plusDays(1)
        }
        return out
    }
    private fun change(a: Double?, b: Double?): Double? =
        if (a == null || b == null || b <= 0) null else (a / b - 1) * 100
    fun monthly(scope: Scope, filter: Filter = Filter(), rule: Rule = Rule()): List<Comparison> {
        val periods = periods(scope, Grain.MONTH, filter)
        return periods.mapIndexed { i, current ->
            val previous = periods.getOrNull(i - 1)
            val m = current.metrics
            val p = previous?.metrics
            val full = { x: Period -> x.start.dayOfMonth == 1 && x.end == YearMonth.from(x.end).atEndOfMonth() && x.end.isBefore(today) }
            val comparable = previous != null && p != null && m.complete && p.complete && full(current) && full(previous)
            val u = if (comparable) change(m.perOccupiedPaise, p?.perOccupiedPaise) else null
            val r = if (comparable) change(m.revenuePercent, p?.revenuePercent) else null
            val state = when {
                u == null || r == null -> Health.INSUFFICIENT
                (u > rule.warningPercent && r < -rule.warningPercent) ||
                    (r > rule.warningPercent && u < -rule.warningPercent) -> Health.MIXED
                u > rule.warningPercent || r > rule.warningPercent -> Health.WORSENING
                u < -rule.warningPercent || r < -rule.warningPercent -> Health.IMPROVING
                else -> Health.STABLE
            }
            val critical = listOfNotNull(u, r).any { it > rule.criticalPercent }
            val observation = when (state) {
                Health.INSUFFICIENT -> "Insufficient comparable completed-month data or zero denominator."
                Health.MIXED -> "Unit cost and revenue ratio move in opposite directions; investigate both."
                Health.WORSENING -> if (critical) "Critical deviation: review expense drivers." else "Cost efficiency deteriorated; review expense drivers."
                Health.IMPROVING -> "Cost efficiency improved relative to the preceding month."
                Health.STABLE -> "Both metrics remain within configured tolerance."
            }
            val expected = if (comparable && p?.perOccupiedPaise != null && m.occupied > 0 && u != null)
                p.perOccupiedPaise!! * m.occupied else null
            val excess = expected?.let { maxOf(0L, kotlin.math.round(m.expense - it).toLong()) }
            val priorYear = periods.firstOrNull { YearMonth.from(it.start) == YearMonth.from(current.start).minusYears(1) }
            val yoy = priorYear?.takeIf { full(it) && full(current) && it.metrics.complete && m.complete }
            Comparison(current, previous, u, r, state, observation, excess,
                if (yoy != null) change(m.perOccupiedPaise, yoy.metrics.perOccupiedPaise) else null,
                if (yoy != null) change(m.revenuePercent, yoy.metrics.revenuePercent) else null)
        }
    }
}
