package com.bookingregister.reporting

import com.example.bookingregister.finance.domain.FinanceV23ProfitBridgePolicy
import com.example.bookingregister.finance.domain.FinanceV23ProfitBridgePolicy.Center
import java.time.LocalDate
import java.time.YearMonth

/** These are recorded management figures, not a final accrual/stock-consumption P&L.
 * All incoming financial values stay in integer paise. No account is written or allocated here. */
internal data class FinanceHealth(val revenue: Long?, val expense: Long?) {
    val difference: Long? get() = if (revenue == null || expense == null) null
        else Math.subtractExact(revenue, expense)
    val per100: Double? get() = if (revenue == null || revenue <= 0L || expense == null) null
        else expense.toDouble() / revenue.toDouble() * 100.0
}

internal data class FinanceReportTotals(
    val overall: FinanceHealth = FinanceHealth(null, null),
    val kitchen: FinanceHealth = FinanceHealth(null, null),
    val services: FinanceHealth = FinanceHealth(null, null),
    val roomOperations: FinanceHealth = FinanceHealth(null, null),
    val commonCosts: Long? = null
)

internal data class FinanceReportPoint(val date: LocalDate, val totals: FinanceReportTotals)
internal data class FinanceReportPeriod(val range: DashboardRange, val totals: FinanceReportTotals,
                                       val points: List<FinanceReportPoint>)

/** Single period basis for both cards and individual points. Daily plots use posting dates,
 * rather than fabricating a per-day distribution of monthly salaries, rent or purchases. */
internal class FinanceReportMetrics(private val snapshot: ReportingScreen.Snapshot) {
    private val verified = snapshot.sample || snapshot.sourceVerified
    private val ledger = snapshot.recorded
    val asOf = if (verified) minOf(snapshot.days.maxOfOrNull { it.date } ?: LocalDate.now(), LocalDate.now())
        else ledger?.asOf ?: LocalDate.now()
    val first = if (verified) snapshot.days.minOfOrNull { it.date } ?: asOf
        else listOfNotNull(snapshot.pms?.firstDate, ledger?.firstMonth?.atDay(1)).minOrNull()?.coerceAtMost(asOf) ?: asOf
    val propertyNames = if (verified) snapshot.propertyNames
        else snapshot.pms?.propertyNames ?: ledger?.propertyNames.orEmpty()
    val recordedBasis = !verified

    private fun center(bill: RecordedBill): Center? =
        FinanceV23ProfitBridgePolicy.center(bill.department)
            ?: if (bill.department.equals("Bar", true) || (bill.department.isBlank() && ledger?.dashboardKitchen(bill) == true))
                Center.KITCHEN else null

    private fun isLease(bill: RecordedBill) = bill.typeId in setOf("HE0501", "HE0502", "HE0503")
    private fun sampleCenter(expense: Expense): Center? = when {
        expense.kitchen -> Center.KITCHEN
        snapshot.sample && expense.typeId == "bonfire" -> Center.SERVICES
        expense.controlGroup == ControlGroup.HOUSEKEEPING ||
            (snapshot.sample && expense.typeId in setOf("housekeeping_salary", "reception_salary", "laundry", "chemicals", "amenities")) -> Center.ROOMS
        else -> null
    }

    fun period(anchor: LocalDate, grain: Grain, property: String?): FinanceReportPeriod {
        require(grain in listOf(Grain.YEAR, Grain.MONTH, Grain.WEEK))
        val range = dashboardRange(anchor, grain, asOf)
        val points = mutableListOf<FinanceReportPoint>()
        var day = range.start
        while (day <= range.end) {
            val end = if (grain == Grain.YEAR) minOf(YearMonth.from(day).atEndOfMonth(), range.end) else day
            points.add(FinanceReportPoint(day, totals(DashboardRange(day, end), property)))
            day = end.plusDays(1)
        }
        return FinanceReportPeriod(range, totals(range, property), points)
    }

    fun totals(range: DashboardRange, property: String?): FinanceReportTotals {
        val elapsed = range.through(asOf) ?: return FinanceReportTotals()
        if (elapsed.end < first || (property != null && property !in propertyNames)) return FinanceReportTotals()
        if (verified) {
            val ids = property?.let(::setOf) ?: propertyNames.keys
            if (ids.isEmpty()) return FinanceReportTotals()
            val days = snapshot.days.filter { it.property in ids && it.date in elapsed.start..elapsed.end }
            val expected = (java.time.temporal.ChronoUnit.DAYS.between(elapsed.start, elapsed.end) + 1) * ids.size
            if (days.size.toLong() != expected || days.any { !it.complete }) return FinanceReportTotals()
            val expenses = snapshot.expenses.filter { it.property in ids && it.date in elapsed.start..elapsed.end }
            val food = days.map { it.foodRevenuePaise }.checkedSum()
            val revenue = days.map { it.revenuePaise }.checkedSum()
            val room = days.takeIf { it.all { d -> d.roomRevenuePaise != null } }?.map { it.roomRevenuePaise!! }?.checkedSum()
            val other = room?.let { Math.subtractExact(Math.subtractExact(revenue, food), it) }
            fun cost(center: Center) = expenses.filter { sampleCenter(it) == center && it.typeId != "lease" }.map { it.paise }.checkedSum()
            return FinanceReportTotals(FinanceHealth(revenue, expenses.map { it.paise }.checkedSum()),
                FinanceHealth(food, cost(Center.KITCHEN)), FinanceHealth(other, cost(Center.SERVICES)),
                FinanceHealth(room, cost(Center.ROOMS)), expenses.filter { sampleCenter(it) == null || it.typeId == "lease" }.map { it.paise }.checkedSum())
        }

        val facts = snapshot.pms?.period(elapsed.start, elapsed.end, property)
        // The connected store only supplies a reconciled payable snapshot. A zero
        // here means no posted bills, NOT verified zero incurred expenses.
        val history = ledger?.projectionRows()?.filter { property == null || it.propertyId == property }.orEmpty()
        val covered = ledger != null && history.any { it.billDate <= elapsed.end } &&
            history.none { it.propertyId == null || it.propertyId !in propertyNames }
        val rows = if (covered) ledger!!.dashboardRows(elapsed.start, elapsed.end, byBillDate = true, propertyId = property) else emptyList()
        fun amount(selected: List<RecordedBill>): Long? = if (covered) selected.map { it.paise }.checkedSum() else null
        fun costs(department: Center) = amount(rows.filter { center(it) == department && !isLease(it) })
        // Explicit lease types are included once overall; shared/unclassified costs stay overall.
        return FinanceReportTotals(
            FinanceHealth(facts?.totalRevenue, amount(rows)),
            FinanceHealth(facts?.foodSales, costs(Center.KITCHEN)),
            FinanceHealth(facts?.otherSales, costs(Center.SERVICES)),
            FinanceHealth(facts?.roomSales, costs(Center.ROOMS)),
            amount(rows.filter { center(it) == null || isLease(it) })
        )
    }
}
