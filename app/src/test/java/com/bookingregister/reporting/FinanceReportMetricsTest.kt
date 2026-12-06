package com.bookingregister.reporting

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class FinanceReportMetricsTest {
    private val asOf=LocalDate.of(2025,6,3)
    private val first=LocalDate.of(2025,4,1)
    private val names=mapOf("A" to "Hotel A","B" to "Hotel B")
    private fun bill(id:String,date:LocalDate,department:String,amount:Long,type:String?=null,property:String="A") =
        RecordedBill(id,date,YearMonth.from(date),amount,"MANUAL",department,type,propertyId=property)
    private fun model(rows:List<RecordedBill>,source:PmsReportSource=object:PmsReportSource {
        override val propertyNames=names
        override val firstDate=first
        override fun period(start:LocalDate,endInclusive:LocalDate,propertyId:String?):PmsPeriodFacts {
            if(endInclusive<first)return PmsPeriodFacts()
            val days=java.time.temporal.ChronoUnit.DAYS.between(maxOf(start,first),endInclusive)+1
            val multiplier=if(propertyId==null)2 else 1
            return PmsPeriodFacts(10000L*days*multiplier,5000L*days*multiplier,1000L*days*multiplier)
        }
    })=FinanceReportMetrics(ReportingScreen.Snapshot(emptyList(),emptyList(),names,recorded=RecordedLedger(rows,asOf,names),pms=source))

    @Test fun departmentCostsAreDisjointLeaseAndSharedOnlyOverall() {
        val d=asOf
        val metrics=model(listOf(bill("room",d,"Housekeeping",5600),bill("food",d,"Kitchen",3000),
            bill("beverage",d,"F&B",1000),bill("bar",d,"Bar",500),
            bill("service",d,"Services",400),bill("lease",d,"Rooms",2000,"HE0501"),
            bill("common",d,"Shared Operations",1300),bill("other-property",d,"Kitchen",8000,property="B")))
        val a=metrics.totals(DashboardRange(d,d),"A")
        assertEquals(16000L,a.overall.revenue)
        assertEquals(13800L,a.overall.expense)
        assertEquals(2200L,a.overall.difference)
        assertEquals(4500L,a.kitchen.expense)
        assertEquals(500L,a.kitchen.difference)
        assertEquals(400L,a.services.expense)
        assertEquals(600L,a.services.difference)
        assertEquals(5600L,a.roomOperations.expense)
        assertEquals(56.0,a.roomOperations.per100!!,0.001)
        assertEquals(90.0,a.kitchen.per100!!,0.001)
        assertEquals(3300L,a.commonCosts)
        assertEquals(21800L,metrics.totals(DashboardRange(d,d),null).overall.expense)
    }

    @Test fun annualMonthlyWeeklyUseElapsedPostingDatesAndTotalsReconcile() {
        val rows=listOf(bill("apr",first,"Rooms",10000),bill("may",LocalDate.of(2025,5,9),"Kitchen",25000),
            bill("jun1",asOf.minusDays(2),"Kitchen",30000),bill("jun3",asOf,"Services",10000),
            bill("future",asOf.plusDays(1),"Rooms",99999))
        val metrics=model(rows)
        val annual=metrics.period(asOf,Grain.YEAR,"A")
        assertEquals(listOf(4,5,6),annual.points.map{it.date.monthValue})
        assertEquals(75000L,annual.totals.overall.expense)
        assertEquals(annual.totals.overall.expense,annual.points.mapNotNull{it.totals.overall.expense}.sum())
        val month=metrics.period(asOf,Grain.MONTH,"A")
        assertEquals(listOf(1,2,3),month.points.map{it.date.dayOfMonth})
        assertEquals(listOf(30000L,0L,10000L),month.points.map{it.totals.overall.expense})
        assertEquals(40000L,month.totals.overall.expense)
        assertEquals(-14000L,month.points.first().totals.overall.difference)
        val week=metrics.period(asOf,Grain.WEEK,"A")
        assertEquals(asOf,week.range.end)
        assertEquals(listOf(2,3),week.points.map{it.date.dayOfMonth})
        assertEquals(10000L,week.totals.overall.expense)
    }

    @Test fun noLedgerCoverageNoRevenueOrZeroDenominatorNeverInvented() {
        val empty=model(emptyList()).totals(DashboardRange(asOf,asOf),"A")
        assertNull(empty.overall.expense)
        assertNull(empty.overall.difference)
        val metrics=model(listOf(bill("a",asOf,"Rooms",100)))
        assertNull(metrics.totals(DashboardRange(asOf.minusDays(1),asOf.minusDays(1)),"A").overall.expense)
        assertNull(metrics.totals(DashboardRange(asOf,asOf),"B").overall.expense)
        assertNull(FinanceHealth(null,100).difference)
        assertNull(FinanceHealth(0,100).per100)
        assertEquals(-100L,FinanceHealth(0,100).difference)
        assertNull(FinanceHealth(100,null).per100)
        assertEquals("₹12,34,567.89",FinanceReportFormat.money(123456789))
        assertEquals("−₹1.2L",FinanceReportFormat.compact(-120000.0))
    }
}
