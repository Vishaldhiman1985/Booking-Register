package com.bookingregister.reporting
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Test
import org.junit.Assert.*
class CostControlTest{
    private val a=YearMonth.of(2025,9);private val b=a.plusMonths(1)
    private fun days(m:YearMonth,occupied:Int,food:Long,staff:Long?=null)=(1..m.lengthOfMonth()).map{Day("P",m.atDay(it),10,occupied,100000,food,true,staff)}
    private fun expense(id:String,m:YearMonth,amount:Long,g:ControlGroup,k:CostKind=CostKind.VARIABLE)=Expense(id,"P",m.atDay(1),amount,"c","Laundry",k,false,g,"T")
    @Test fun fixedExcludedAndWeightedRoomRate(){
        val c=CostControl(days(a,2,10000)+days(b,4,20000),listOf(expense("a",a,600000,ControlGroup.HOUSEKEEPING),expense("b",b,1364000,ControlGroup.HOUSEKEEPING),expense("fixed",b,900000,ControlGroup.HOUSEKEEPING,CostKind.FIXED)),LocalDate.of(2025,11,1))
        val r=c.report(setOf("P"),b,ControlGroup.HOUSEKEEPING,months=2)
        assertEquals(11000.0,r.rows.last().perRoom!!,0.01)
        assertEquals(10.0,r.monthlyChange!!,0.01)
        assertEquals(124000L,r.reviewVariance)
    }
    @Test fun noStaffDataNoAlert(){
        val c=CostControl(days(a,2,10000)+days(b,4,20000),emptyList(),LocalDate.of(2025,11,1))
        assertEquals(Health.INSUFFICIENT,c.report(setOf("P"),b,ControlGroup.STAFF_WELFARE,months=2).state)
    }
    @Test fun partialMonthNoAlert(){
        val c=CostControl(days(a,2,10000)+days(b,4,20000),listOf(expense("a",a,600000,ControlGroup.HOUSEKEEPING),expense("b",b,1364000,ControlGroup.HOUSEKEEPING)),b.atDay(20))
        assertEquals(Health.INSUFFICIENT,c.report(setOf("P"),b,ControlGroup.HOUSEKEEPING,months=2).state)
    }
}
