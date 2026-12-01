package com.bookingregister.reporting

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class RecordedLedgerTest {
    private val today=LocalDate.of(2026,5,20)
    private fun bill(id:String,date:String,month:String,amount:Long,source:String="MANUAL",type:String?="HE0401",dept:String="Housekeeping")=
        RecordedBill(id,LocalDate.parse(date),YearMonth.parse(month),amount,source,dept,type,type,type?.let{"Category"})
    @Test fun monthlyUsesAccountingPeriodAndWeeklyUsesBillDate(){
        val b=bill("1","2026-04-02","2026-03",20000)
        val e=RecordedLedger(listOf(b),today)
        assertEquals(20000L,e.periods(Grain.MONTH,YearMonth.of(2026,3)).last().amount)
        assertNull(e.periods(Grain.MONTH,YearMonth.of(2026,4)).last().amount)
        assertEquals(20000L,e.periods(Grain.WEEK,YearMonth.of(2026,4)).mapNotNull{it.amount}.sum())
    }
    @Test fun scopeAndTypeFiltersNeverDuplicateBills(){
        val rows=listOf(bill("1","2026-05-01","2026-05",10000),bill("2","2026-05-02","2026-05",20000,type="HE0601"),bill("3","2026-05-03","2026-05",30000,source="PAYROLL",type=null),bill("4","2026-05-04","2026-05",40000,source="PO",type=null))
        val e=RecordedLedger(rows,today)
        assertEquals(100000L,e.periods(Grain.LIFETIME).last().amount)
        assertEquals(10000L,e.periods(Grain.MONTH,group=ControlGroup.HOUSEKEEPING,typeId="HE0401").last().amount)
        assertEquals(30000L,e.periods(Grain.MONTH,group=ControlGroup.STAFF_WELFARE,typeId="payroll:Housekeeping").last().amount)
        assertEquals(1,e.unclassified)
    }
    @Test fun missingDataIsNotZeroAndFutureExcluded(){
        val e=RecordedLedger(listOf(bill("1","2026-05-21","2026-05",10000)),today)
        assertFalse(e.hasRows)
        assertNull(e.periods(Grain.MONTH).last().amount)
    }
    @Test fun ambiguousFuelNotKitchenAndAprilFinancialYear(){
        val e=RecordedLedger(listOf(bill("1","2026-03-31","2026-03",10000),bill("2","2026-04-01","2026-04",20000,type="HE0604",dept="Unassigned"),bill("3","2026-04-02","2026-04",30000,type="HE0604",dept="Kitchen")),today)
        assertEquals(50000L,e.periods(Grain.YEAR).last().amount)
        assertEquals(30000L,e.periods(Grain.YEAR,group=ControlGroup.KITCHEN).last().amount)
    }
    @Test(expected=IllegalArgumentException::class) fun duplicateBillRejected(){
        val b=bill("1","2026-05-01","2026-05",10000)
        RecordedLedger(listOf(b,b),today)
    }
}

