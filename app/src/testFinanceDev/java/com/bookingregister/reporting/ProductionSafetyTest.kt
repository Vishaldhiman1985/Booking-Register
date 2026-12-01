package com.bookingregister.reporting

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class ProductionSafetyTest {
    private val april = YearMonth.of(2025,4)
    private val may = april.plusMonths(1)
    private val today = LocalDate.of(2025,6,1)
    private fun days(m:YearMonth, food:Long=100000, room:Long?=null) =
        (1..m.lengthOfMonth()).map { Day("P",m.atDay(it),10,5,200000,food,true,10,room) }
    private fun salary(id:String,m:YearMonth,basis:ComparisonBasis,amount:Long=300000) =
        Expense(id,"P",m.atDay(1),amount,"Payroll","Salary",CostKind.FIXED,true,ControlGroup.STAFF_WELFARE,"salary",basis)
    @Test fun salaryIncludedExactlyOnceAndRemainsFixed() {
        val records=listOf(salary("a",april,ComparisonBasis.FOOD),salary("b",may,ComparisonBasis.FOOD))
        val data=days(april)+days(may)
        val r=CostControl(data,records,today).report(setOf("P"),may,ControlGroup.STAFF_WELFARE,"salary")
        assertEquals(ComparisonBasis.FOOD,r.comparison)
        assertEquals(300000L,r.rows.last().expense)
        assertEquals(april,r.baselineMonth)
        val m=ReportEngine(data,records,today).metrics(Scope(setOf("P"),may.atDay(1),may.atEndOfMonth()))
        assertEquals(300000L,m.expense)
        assertEquals(m.expense,m.fixed)
        assertEquals(m.expense,m.kitchenExpense)
    }
    @Test fun missingRoomSalesDoesNotCreatePayrollAlert() {
        val r=CostControl(days(april)+days(may),listOf(salary("a",april,ComparisonBasis.ROOM_SALES),salary("b",may,ComparisonBasis.ROOM_SALES)),today)
            .report(setOf("P"),may,ControlGroup.STAFF_WELFARE,"salary")
        assertEquals(Health.INSUFFICIENT,r.state)
        assertNull(r.reviewVariance)
    }
    @Test(expected=IllegalArgumentException::class) fun conflictingStaffMappingRejected() {
        CostControl(days(april)+days(may),listOf(salary("a",april,ComparisonBasis.FOOD),salary("b",may,ComparisonBasis.ROOM_SALES)),today)
    }
    @Test(expected=ArithmeticException::class) fun monetaryOverflowRejected() {
        val a=salary("a",april,ComparisonBasis.FOOD,Long.MAX_VALUE)
        val b=salary("b",april,ComparisonBasis.FOOD,1)
        ReportEngine(days(april),listOf(a,b),today).metrics(Scope(setOf("P"),april.atDay(1),april.atEndOfMonth()))
    }
    @Test fun missingDayPreventsDecision() {
        val r=CostControl(days(april)+days(may).dropLast(1),listOf(salary("a",april,ComparisonBasis.FOOD),salary("b",may,ComparisonBasis.FOOD)),today)
            .report(setOf("P"),may,ControlGroup.STAFF_WELFARE,"salary")
        assertEquals(Health.INSUFFICIENT,r.state)
        assertNull(r.reviewVariance)
    }
    @Test fun indianFinancialYearBoundaryAndLifetime() {
        val march = YearMonth.of(2025,3)
        val d = days(march) + days(april) + days(may)
        val e = ReportEngine(d,emptyList(),today)
        val scope = Scope(setOf("P"),march.atDay(1),may.atEndOfMonth())
        val fy = e.periods(scope,Grain.YEAR)
        assertEquals(2,fy.size)
        assertEquals(march.atEndOfMonth(),fy.first().end)
        assertEquals(april.atDay(1),fy.last().start)
        assertEquals(may.atEndOfMonth(),fy.last().end)
        assertEquals(1,e.periods(scope,Grain.LIFETIME).size)
        assertEquals(d.size*200000L,fy.sumOf{it.metrics.revenue})
    }
}
