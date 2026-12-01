package com.bookingregister.reporting

import java.time.LocalDate
import java.time.YearMonth
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters

/** A single read-only projection. Missing operational inputs are never equivalent to zero. */
internal data class DashboardTotals(
    val revenue: Long? = null, val expenses: Long? = null, val roomNights: Long? = null,
    val availableNights: Long? = null, val foodSales: Long? = null, val kitchenCosts: Long? = null,
    val revenueSplit: Map<String, Long> = emptyMap(), val expenseSplit: Map<String, Long> = emptyMap(),
    val kitchenSplit: Map<String, Long> = emptyMap()
) {
    val profit get() = subtract(revenue, expenses)
    val contribution get() = subtract(foodSales, kitchenCosts)
    val margin get() = ratio(profit, revenue, 100.0)
    val kitchenMargin get() = ratio(contribution, foodSales, 100.0)
    val occupancy get() = ratio(roomNights, availableNights, 100.0)
    // The four management indicators, expressed in rupees (not paise).
    val businessPer100 get() = ratio(expenses, revenue, 100.0)
    val businessPerNight get() = ratio(expenses, roomNights, 0.01)
    val kitchenPer100 get() = ratio(kitchenCosts, foodSales, 100.0)
    val foodPerNight get() = ratio(foodSales, roomNights, 0.01)
    private fun subtract(a:Long?,b:Long?) = if(a!=null && b!=null) Math.subtractExact(a,b) else null
    private fun ratio(a:Long?,b:Long?,scale:Double) =
        if(a!=null && b!=null && b>0) a.toDouble()/b*scale else null
}

internal data class DashboardRange(val start:LocalDate,val end:LocalDate) {
    init { require(!end.isBefore(start)) }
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

internal class UnifiedReportMetrics(private val snapshot:ReportingScreen.Snapshot) {
    private val verified=snapshot.sourceVerified || snapshot.sample
    private val engine=ReportEngine(snapshot.days,snapshot.expenses)
    val asOf:LocalDate = if(verified) snapshot.days.maxOfOrNull{it.date}?.let{minOf(it,LocalDate.now())}?:LocalDate.now()
        else snapshot.recorded?.asOf?:LocalDate.now()
    val first:LocalDate = if(verified) snapshot.days.minOfOrNull{it.date}?:asOf
        else snapshot.recorded?.firstMonth?.atDay(1)?:asOf
    val properties:Map<String,String> = if(verified) snapshot.propertyNames else snapshot.recorded?.propertyNames.orEmpty()

    fun totals(range:DashboardRange,property:String?,byBillDate:Boolean=false):DashboardTotals {
        if(!verified) {
            // The payable projection intentionally cannot supply profit or efficiency.
            if(property!=null && property !in properties)return DashboardTotals()
            val ledger=snapshot.recorded?:return DashboardTotals()
            val rows=ledger.dashboardRows(range.start,range.end,byBillDate,property)
            val kitchen=rows.filter(ledger::dashboardKitchen)
            return DashboardTotals(expenses=rows.takeIf{it.isNotEmpty()}?.map{it.paise}?.checkedSum(),
                kitchenCosts=kitchen.takeIf{it.isNotEmpty()}?.map{it.paise}?.checkedSum(),
                expenseSplit=rows.groupBy{it.category ?: ledger.type(it)?.category ?: "Unclassified / other bills"}.mapValues{it.value.map{b->b.paise}.checkedSum()},
                kitchenSplit=kitchen.groupBy{it.typeLabel ?: ledger.type(it)?.label ?: "Other kitchen bills"}.mapValues{it.value.map{b->b.paise}.checkedSum()})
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
    fun trend(range:DashboardRange,grain:Grain,property:String?):List<Pair<LocalDate,DashboardTotals>> {
        if(!verified && grain==Grain.MONTH)return listOf(range.start to totals(range,property))
        val boundaries=generateSequence(range.start){d->
            val next=when(grain){Grain.YEAR,Grain.LIFETIME->YearMonth.from(d).plusMonths(1).atDay(1)
                Grain.MONTH->d.plusDays(7);Grain.WEEK->d.plusDays(1)}
            next.takeIf{it<=range.end}
        }.toList()
        return boundaries.mapIndexed{i,d->
            val end=boundaries.getOrNull(i+1)?.minusDays(1)?:range.end
            d to totals(DashboardRange(d,end),property,grain==Grain.WEEK||grain==Grain.MONTH)
        }
    }
}
