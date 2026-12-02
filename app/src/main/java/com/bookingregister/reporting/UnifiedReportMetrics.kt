package com.bookingregister.reporting

import java.time.LocalDate
import java.time.YearMonth
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters
import java.time.Instant
import java.time.ZoneId
import com.example.bookingregister.revenue.domain.RevenuePeriod

/** A single read-only projection. Missing operational inputs are never equivalent to zero. */
internal data class DashboardTotals(
    val revenue: Long? = null, val expenses: Long? = null, val roomNights: Long? = null,
    val availableNights: Long? = null, val foodSales: Long? = null, val kitchenCosts: Long? = null,
    val revenueSplit: Map<String, Long> = emptyMap(), val expenseSplit: Map<String, Long> = emptyMap(),
    val kitchenSplit: Map<String, Long> = emptyMap(),
    val recordedBasis: Boolean = false, val incompletePropertyCosts: Boolean = false,
    val settlement: Map<String, Long> = emptyMap()
) {
    // A payable register cannot establish incurred expenses or consumption profit.
    val billBalance get() = if(incompletePropertyCosts)null else subtract(revenue, expenses)
    val kitchenBillBalance get() = if(incompletePropertyCosts)null else subtract(foodSales, kitchenCosts)
    val profit get() = if(recordedBasis) null else billBalance
    val contribution get() = if(recordedBasis) null else kitchenBillBalance
    val margin get() = ratio(profit, revenue, 100.0)
    val kitchenMargin get() = ratio(contribution, foodSales, 100.0)
    val occupancy get() = ratio(roomNights, availableNights, 100.0)
    // The four management indicators, expressed in rupees (not paise).
    val businessPer100 get() = if(incompletePropertyCosts)null else ratio(expenses, revenue, 100.0)
    val businessPerNight get() = if(incompletePropertyCosts)null else ratio(expenses, roomNights, 0.01)
    val kitchenPer100 get() = if(incompletePropertyCosts)null else ratio(kitchenCosts, foodSales, 100.0)
    val foodPerNight get() = ratio(foodSales, roomNights, 0.01)
    private fun subtract(a:Long?,b:Long?) = if(a!=null && b!=null) Math.subtractExact(a,b) else null
    private fun ratio(a:Long?,b:Long?,scale:Double) =
        if(a!=null && b!=null && b>0) a.toDouble()/b*scale else null
}

internal data class DashboardRange(val start:LocalDate,val end:LocalDate) {
    init { require(!end.isBefore(start)) }
    fun through(asOf:LocalDate):DashboardRange? =
        if(start>asOf)null else DashboardRange(start,minOf(end,asOf))
    fun previousOrNext(grain:Grain, offset:Long) = when(grain) {
        Grain.YEAR -> start.plusYears(offset)
        Grain.MONTH -> start.plusMonths(offset)
        Grain.WEEK -> start.plusWeeks(offset)
        Grain.LIFETIME -> start
    }
}
internal fun dashboardRange(anchor:LocalDate,grain:Grain,asOf:LocalDate):DashboardRange {
    val day=minOf(anchor,asOf)
    val start=when(grain) {
        Grain.YEAR -> LocalDate.of(if(day.monthValue>=4)day.year else day.year-1,4,1)
        Grain.MONTH -> day.withDayOfMonth(1)
        Grain.WEEK -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        Grain.LIFETIME -> day
    }
    val end=when(grain){
        Grain.YEAR -> start.plusYears(1).minusDays(1)
        Grain.MONTH -> YearMonth.from(day).atEndOfMonth()
        Grain.WEEK -> start.plusDays(6)
        Grain.LIFETIME -> day
    }
    return DashboardRange(start,minOf(end,asOf))
}

/** The main PMS selects complete calendar periods, including already-entered future bookings.
 * Use its existing range functions rather than introducing a second accounting calendar.
 */
internal fun bookingRegisterRange(anchor:LocalDate,grain:Grain,asOf:LocalDate):DashboardRange {
    val day=minOf(anchor,asOf)
    val zone=ZoneId.systemDefault()
    val millis=day.atStartOfDay(zone).toInstant().toEpochMilli()
    val range=when(grain){
        Grain.YEAR->RevenuePeriod.financialYearFor(millis)
        Grain.MONTH->RevenuePeriod.month(day.year,day.monthValue-1)
        Grain.WEEK->RevenuePeriod.weekContaining(millis)
        Grain.LIFETIME->return dashboardRange(anchor,grain,asOf)
    }
    fun date(value:Long)=Instant.ofEpochMilli(value).atZone(zone).toLocalDate()
    return DashboardRange(date(range.startMillis),date(range.endMillis).minusDays(1))
}

/** Booking facts and elapsed financial results have intentionally separate date bases.
 * Never use full-period booked room revenue or nights to calculate cost ratios.
 */
internal data class DashboardOverview(val booked:PmsPeriodFacts?,val elapsed:DashboardTotals){
    val revenue get()=if(booked==null)elapsed.revenue else booked.totalRevenue
    val revenueSplit get()=booked?.revenueSplit ?: elapsed.revenueSplit
    val roomNights get()=if(booked==null)elapsed.roomNights else booked.occupied
    val occupancy get()=if(booked==null)elapsed.occupancy else
        booked.available?.takeIf{it>0}?.let{available->booked.occupied?.let{it.toDouble()/available*100.0}}
    val settlement get()=booked?.settlement ?: elapsed.settlement
}

internal class UnifiedReportMetrics(private val snapshot:ReportingScreen.Snapshot) {
    private val verified=snapshot.sourceVerified || snapshot.sample
    private val engine=ReportEngine(snapshot.days,snapshot.expenses)
    val asOf:LocalDate = if(verified) snapshot.days.maxOfOrNull{it.date}?.let{minOf(it,LocalDate.now())}?:LocalDate.now()
        else snapshot.recorded?.asOf?:LocalDate.now()
    val first:LocalDate = if(verified) snapshot.days.minOfOrNull{it.date}?:asOf
        else listOfNotNull(snapshot.pms?.firstDate,snapshot.recorded?.firstMonth?.atDay(1)).minOrNull()?:asOf
    val properties:Map<String,String> = if(verified) snapshot.propertyNames else snapshot.recorded?.propertyNames.orEmpty()+snapshot.pms?.propertyNames.orEmpty()

    private val connected=snapshot.pms!=null && !verified
    fun selectedRange(anchor:LocalDate,grain:Grain)=
        if(connected)bookingRegisterRange(anchor,grain,asOf) else dashboardRange(anchor,grain,asOf)

    fun overview(range:DashboardRange,property:String?,byBillDate:Boolean=false):DashboardOverview {
        val elapsedRange=range.through(asOf)
        val elapsed=elapsedRange?.let{totals(it,property,byBillDate)}?:DashboardTotals()
        if(!connected)return DashboardOverview(null,elapsed)
        val full=snapshot.pms!!.period(range.start,range.end,property)
        // Only room bookings/occupancy include future dates. Food and service sales
        // are issued invoices, and their reporting period ends at the elapsed date.
        val settlement=full.settlement.filterKeys{it!="Food / service GST"}+
            elapsed.settlement.filterKeys{it=="Food / service GST"}
        val booked=full.copy(foodSales=if(elapsedRange==null)0L else elapsed.foodSales,
            otherSales=if(elapsedRange==null)0L else elapsed.revenueSplit["Other services"],
            settlement=settlement)
        return DashboardOverview(booked,elapsed)
    }

    fun totals(range:DashboardRange,property:String?,byBillDate:Boolean=false):DashboardTotals {
        // Protect analytical callers even if passed a full PMS period.
        if(connected && range.end>asOf){
            val elapsed=range.through(asOf)?:return DashboardTotals()
            return totals(elapsed,property,byBillDate)
        }
        if(!verified) {
            if(property!=null && property !in properties)return DashboardTotals()
            val pms=snapshot.pms?.period(range.start,range.end,property)
            val ledger=snapshot.recorded
            val allRows=ledger?.dashboardRows(range.start,range.end,byBillDate).orEmpty()
            val rows=if(property==null)allRows else allRows.filter{it.propertyId==property}
            // No name-based matching or implicit allocation of legacy Finance bills.
            val unassigned= snapshot.pms!=null && property!=null && allRows.any{it.propertyId==null || !properties.containsKey(it.propertyId)}
            val kitchen=if(ledger==null)emptyList() else rows.filter(ledger::dashboardKitchen)
            return DashboardTotals(revenue=pms?.totalRevenue,roomNights=pms?.occupied,
                availableNights=pms?.available,foodSales=pms?.foodSales,
                expenses=rows.takeIf{it.isNotEmpty()}?.map{it.paise}?.checkedSum(),
                kitchenCosts=kitchen.takeIf{it.isNotEmpty()}?.map{it.paise}?.checkedSum(),
                revenueSplit=pms?.revenueSplit.orEmpty(),
                expenseSplit=if(ledger==null)emptyMap() else rows.groupBy(ledger::expenseCategory).mapValues{it.value.map{b->b.paise}.checkedSum()},
                kitchenSplit=if(ledger==null)emptyMap() else kitchen.groupBy{it.typeLabel ?: ledger.type(it)?.label ?: "Other kitchen bills"}.mapValues{it.value.map{b->b.paise}.checkedSum()},
                recordedBasis=true,incompletePropertyCosts=unassigned,settlement=pms?.settlement.orEmpty())
        }
        val ids=property?.let{setOf(it)}?:properties.keys
        if(ids.isEmpty() || !properties.keys.containsAll(ids))return DashboardTotals()
        val m=engine.metrics(Scope(ids,range.start,range.end))
        if(!m.complete)return DashboardTotals()
        val days=snapshot.days.filter{it.property in ids && it.date in range.start..range.end}
        val expenses=snapshot.expenses.filter{it.property in ids && it.date in range.start..range.end}
        val roomSales=days.takeIf{ds->ds.all{d->d.roomRevenuePaise!=null && d.roomRevenuePaise>=0 && d.roomRevenuePaise<=d.revenuePaise-d.foodRevenuePaise}}?.map{it.roomRevenuePaise!!}?.checkedSum()
        val sales=if(roomSales==null)mapOf("Food sales" to m.foodRevenue,"Other / unallocated" to m.revenue-m.foodRevenue)
            else linkedMapOf("Room sales" to roomSales,"Food sales" to m.foodRevenue,"Other services" to m.revenue-roomSales-m.foodRevenue)
        val byCategory=expenses.groupBy{if(it.kitchen)"Kitchen" else it.category}.mapValues{it.value.map{e->e.paise}.checkedSum()}
        return DashboardTotals(m.revenue,m.expense,m.occupied,m.available,m.foodRevenue,m.kitchenExpense,
            sales,byCategory,expenses.filter{it.kitchen}.groupBy{it.type}.mapValues{it.value.map{e->e.paise}.checkedSum()})
    }
    /** Month comparisons use complete months only; current incomplete month is not ranked. */
    fun monthly(anchor:LocalDate,property:String?):List<Pair<YearMonth,DashboardTotals>> {
        val last=YearMonth.from(minOf(anchor,asOf))
        val fy=YearMonth.of(if(last.monthValue>=4)last.year else last.year-1,4)
        return generateSequence(fy){it.plusMonths(1).takeIf{m->m<=last}}.map{m->
            m to if(m.atEndOfMonth()<=asOf)totals(DashboardRange(m.atDay(1),m.atEndOfMonth()),property) else DashboardTotals()
        }.toList()
    }
    fun trend(range:DashboardRange,grain:Grain,property:String?):List<Pair<LocalDate,DashboardOverview>> {
        if(!verified && grain==Grain.MONTH)return listOf(range.start to overview(range,property))
        val boundaries=generateSequence(range.start){d->
            val next=when(grain){Grain.YEAR,Grain.LIFETIME->YearMonth.from(d).plusMonths(1).atDay(1)
                Grain.MONTH->d.plusDays(7);Grain.WEEK->d.plusDays(1)}
            next.takeIf{it<=range.end}
        }.toList()
        return boundaries.mapIndexed{i,d->
            val end=boundaries.getOrNull(i+1)?.minusDays(1)?:range.end
            d to overview(DashboardRange(d,end),property,grain==Grain.WEEK||grain==Grain.MONTH)
        }
    }
}
