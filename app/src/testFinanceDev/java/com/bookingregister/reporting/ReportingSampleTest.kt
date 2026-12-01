package com.bookingregister.reporting

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class ReportingSampleTest {
    private val end=YearMonth.of(2026,10)
    private val sample=ReportingSample.make(end)
    private val today=end.plusMonths(1).atDay(1)
    private val engine=ReportEngine(sample.days,sample.expenses,today)
    private val control=CostControl(sample.days,sample.expenses,today)
    private val ids=sample.properties.keys
    private val scope=Scope(ids,sample.days.minOf{it.date},end.atEndOfMonth())

    @Test fun sampleIsFictionalAndComplete(){
        assertEquals(setOf("SIM-A","SIM-B"),ids)
        assertEquals(18,engine.periods(scope,Grain.MONTH).size)
        assertTrue(engine.metrics(scope).complete)
        assertTrue(sample.days.all{it.occupied in 0..it.available})
        assertTrue(sample.expenses.none{it.typeId=="bonfire"&&it.kitchen})
        val all=engine.metrics(scope)
        assertEquals(all.revenue-all.expense,all.profit)
        assertEquals(sample.expenses.filter{it.kitchen}.sumOf{it.paise},all.kitchenExpense)
    }

    @Test fun selectableGroupsAndTypesHaveTheirOwnBasis(){
        for(g in ControlGroup.values()){
            val r=control.report(ids,end,g)
            assertEquals(YearMonth.of(2026,4),r.baselineMonth)
            assertNotNull(r.monthlyChange)
            assertNotNull(r.baselineChange)
            assertNotNull(r.yearOverYearChange)
            assertTrue(control.types(ids,g).isNotEmpty())
        }
        assertEquals(ComparisonBasis.OCCUPIED,control.report(ids,end,ControlGroup.UTILITIES,"electricity").comparison)
        assertEquals(ComparisonBasis.FOOD,control.report(ids,end,ControlGroup.KITCHEN,"gas").comparison)
        assertEquals(ComparisonBasis.STAFF,control.report(ids,end,ControlGroup.STAFF_WELFARE,"staff_food").comparison)
        assertEquals(ComparisonBasis.ROOM_SALES,control.report(ids,end,ControlGroup.STAFF_WELFARE,"reception_salary").comparison)
        assertEquals(ComparisonBasis.BUDGET,control.report(ids,end,ControlGroup.STAFF_WELFARE,"maintenance_salary").comparison)
        assertFalse(control.types(ids,ControlGroup.KITCHEN).any{it.first=="bonfire"})
        assertFalse(control.types(ids,ControlGroup.KITCHEN,"Cooking fuel").any{it.first=="ingredients"})
    }

    @Test fun selectedExpenseNeverDoubleCountsAndUsesWeightedOccupancy(){
        val current=Scope(ids,end.atDay(1),end.atEndOfMonth())
        val all=engine.metrics(current,Filter(controllableOnly=true))
        assertEquals(sample.expenses.filter{it.date in current.start..current.end&&it.controllable()}.sumOf{it.paise},all.expense)
        val laundry=engine.metrics(current,Filter(category="Housekeeping",typeId="laundry",controllableOnly=true))
        val hk=engine.metrics(current,Filter(category="Housekeeping",controllableOnly=true))
        assertTrue(laundry.expense in 1L until hk.expense)
        assertEquals(all.occupied,laundry.occupied)
        assertEquals(laundry.expense.toDouble()/laundry.occupied,laundry.perOccupiedPaise!!,0.0001)
        val salaries=control.report(ids,end,ControlGroup.STAFF_WELFARE,"__all_salaries__").rows.last()
        assertEquals(sample.expenses.filter{it.date in current.start..current.end&&it.kind==CostKind.FIXED&&it.controlGroup==ControlGroup.STAFF_WELFARE}.sumOf{it.paise},salaries.expense)
        val kitchen=control.report(ids,end,ControlGroup.KITCHEN).rows.last()
        assertEquals(sample.expenses.filter{it.date in current.start..current.end&&it.controlGroup==ControlGroup.KITCHEN}.sumOf{it.paise},kitchen.expense)
    }

    @Test fun monthlyRulesAndFinancialYearWork(){
        val f=Filter(typeId="laundry",controllableOnly=true)
        val r=engine.monthly(scope,f,Rule(5.0,10.0)).last()
        assertEquals(Health.WORSENING,r.state)
        assertNotNull(r.yearOverYearUnitChange)
        assertNotNull(r.yearOverYearRevenueRatioChange)
        assertTrue(r.potentialExcessPaise!!>0)
        assertEquals(Health.STABLE,engine.monthly(scope,f,Rule(100.0,200.0)).last().state)
        assertTrue(engine.periods(scope,Grain.YEAR).any{it.start==LocalDate.of(2026,4,1)})
        assertEquals(engine.metrics(scope).expense,engine.periods(scope,Grain.LIFETIME).single().metrics.expense)
        val early=YearMonth.from(scope.start)
        assertEquals(early,control.report(ids,early,ControlGroup.KITCHEN).baselineMonth)
    }

    @Test fun incompleteMonthSuppressesDecision(){
        val partial=scope.copy(end=end.atDay(15))
        val r=engine.monthly(partial,Filter(typeId="laundry")).last()
        assertEquals(Health.INSUFFICIENT,r.state)
        assertNull(r.potentialExcessPaise)
        val c=CostControl(sample.days,sample.expenses,end.atDay(15))
        assertEquals(Health.INSUFFICIENT,c.report(ids,end,ControlGroup.HOUSEKEEPING,"laundry").state)
    }
}
