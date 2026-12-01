package com.bookingregister.reporting

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class UnifiedReportMetricsTest {
    private val april=YearMonth.of(2025,4)
    private val may=april.plusMonths(1)
    private fun range(month:YearMonth)=DashboardRange(month.atDay(1),month.atEndOfMonth())
    private fun days(m:YearMonth,nights:Int,food:Long,total:Long,property:String="P"):List<Day>{
        fun portion(value:Long,d:Int)=value/m.lengthOfMonth()+if(d<=value%m.lengthOfMonth())1 else 0
        return (1..m.lengthOfMonth()).map{d->
            Day(property,m.atDay(d),20,portion(nights.toLong(),d).toInt(),portion(total,d),portion(food,d),true,
                roomRevenuePaise=portion(total,d)-portion(food,d))
        }
    }
    private fun expense(id:String,m:YearMonth,value:Long,kitchen:Boolean,property:String="P")=
        Expense(id,property,m.atDay(1),value,if(kitchen)"Food" else "Lease",id,CostKind.VARIABLE,kitchen)
    @Test fun fourApprovedRatiosAndOperatingContribution(){
        val ds=days(april,210,8000000,20000000)+days(may,320,12000000,30000000)
        val es=listOf(expense("a",april,6000000,true),expense("b",april,2520000,false),
            expense("c",may,8200000,true),expense("d",may,4032000,false))
        val model=UnifiedReportMetrics(ReportingScreen.Snapshot(ds,es,mapOf("P" to "Hotel"),sourceVerified=true))
        val t=model.totals(range(may),null)
        assertEquals(30000000L,t.revenue!!)
        assertEquals(12232000L,t.expenses!!)
        assertEquals(40.773333333,t.businessPer100!!,0.000001)
        assertEquals(382.25,t.businessPerNight!!,0.000001)
        assertEquals(68.333333333,t.kitchenPer100!!,0.000001)
        assertEquals(375.0,t.foodPerNight!!,0.000001)
        assertEquals(3800000L,t.contribution!!)
        assertEquals(31.666666667,t.kitchenMargin!!,0.000001)
        assertEquals(t.revenue,t.revenueSplit.values.checkedSum())
        assertEquals(t.expenses,t.expenseSplit.values.checkedSum())
        assertEquals(t.kitchenCosts,t.kitchenSplit.values.checkedSum())
        val m=model.monthly(may.atEndOfMonth(),null)
        assertEquals(listOf(april,may),m.map{it.first})
        assertEquals(8000000L,m.first().second.foodSales)
    }
    @Test fun businessEfficiencyReference(){
        val a=DashboardTotals(expenses=2520000,roomNights=210)
        val b=DashboardTotals(expenses=4032000,roomNights=320)
        assertEquals(120.0,a.businessPerNight!!,0.0)
        assertEquals(126.0,b.businessPerNight!!,0.0)
        assertEquals(1920.0,b.expenses!!/100.0-a.businessPerNight!!*b.roomNights!!,0.0)
    }
    @Test fun zeroDenominatorIsNotZeroRatio(){
        val t=DashboardTotals(revenue=0,expenses=10000,roomNights=0,availableNights=20,foodSales=0,kitchenCosts=10000)
        assertNull(t.businessPer100);assertNull(t.businessPerNight);assertNull(t.kitchenPer100);assertNull(t.foodPerNight)
        assertEquals(-10000L,t.profit!!);assertEquals(0.0,t.occupancy!!,0.0)
    }
    @Test fun incompleteOperationalDaysDoNotCreateProfit(){
        val ds=days(may,320,12000000,30000000).dropLast(1)
        val model=UnifiedReportMetrics(ReportingScreen.Snapshot(ds,listOf(expense("a",may,8200000,true)),mapOf("P" to "Hotel"),sourceVerified=true))
        val t=model.totals(range(may),null)
        assertNull(t.profit);assertNull(t.foodPerNight)
        assertNull(model.monthly(may.atEndOfMonth(),null).last().second.kitchenPer100)
    }
    @Test fun unverifiedDaysAreNeverUsedAndRecordedBillsReconcile(){
        val bills=listOf(
            RecordedBill("A",may.atDay(3),may,10000,"PO","Kitchen",propertyId="P"),
            RecordedBill("B",may.atDay(4),may,20000,"MANUAL","Housekeeping","HE0201","Food ingredients","Food",propertyId="Q"),
            RecordedBill("C",may.atDay(4),may,5000,"PAYROLL","Kitchen"),
            RecordedBill("F",may.plusMonths(1).atDay(1),may.plusMonths(1),40000,"PO","Kitchen",propertyId="P")
        )
        val ledger=RecordedLedger(bills,may.atEndOfMonth(),mapOf("P" to "Hotel A","Q" to "Hotel B"))
        val model=UnifiedReportMetrics(ReportingScreen.Snapshot(days(may,320,12000000,30000000),emptyList(),emptyMap(),recorded=ledger))
        val total=model.totals(range(may),null)
        assertEquals(35000L,total.expenses!!);assertEquals(15000L,total.kitchenCosts!!)
        assertEquals(total.expenses,total.expenseSplit.values.checkedSum())
        assertNull(total.revenue);assertNull(total.profit);assertNull(total.kitchenPer100)
        assertEquals(10000L,model.totals(range(may),"P").expenses)
        assertEquals(20000L,model.totals(range(may),"Q").expenses)
        assertEquals(15000L,ledger.periods(Grain.MONTH,may,ControlGroup.KITCHEN,count=1,dashboardScope=true).last().amount)
    }
    @Test fun classificationUsesSavedCategoryNotControlGroup(){
        val bills=listOf(
            RecordedBill("rent",may.atDay(1),may,10500000,"FIXED","Shared Operations",
                "HE0501","Rent","Rent & Lease"),
            RecordedBill("power",may.atDay(4),may,1500000,"FIXED","Shared Operations",
                "HE0601","Electricity","Electricity, Water & Fuel"),
            RecordedBill("salary",may.atDay(5),may,6000000,"PAYROLL","Kitchen",
                "HE0101","Staff Salaries","Staff Expenses"),
            RecordedBill("linked",may.atDay(6),may,2000000,"PO","Kitchen",
                "HE0201","Food Ingredients","Food & Beverage Cost"),
            RecordedBill("old",may.atDay(7),may,3000000,"PO","Unassigned")
        )
        val ledger=RecordedLedger(bills,may.atEndOfMonth())
        val model=UnifiedReportMetrics(ReportingScreen.Snapshot(emptyList(),emptyList(),emptyMap(),recorded=ledger))
        val total=model.totals(range(may),null)
        assertEquals(1,ledger.unclassified)
        assertEquals(10500000L,total.expenseSplit.getValue("Rent & Lease"))
        assertEquals(1500000L,total.expenseSplit.getValue("Electricity, Water & Fuel"))
        assertEquals(6000000L,total.expenseSplit.getValue("Staff Expenses"))
        assertEquals(2000000L,total.expenseSplit.getValue("Food & Beverage Cost"))
        assertEquals(3000000L,total.expenseSplit.getValue("Purchase invoices · allocation pending"))
        assertEquals(total.expenses!!,total.expenseSplit.values.checkedSum())
        assertNull(ledger.group(bills.first())) // No cost-control group is not missing classification.
        assertEquals(ControlGroup.KITCHEN,ledger.group(bills[3]))
        assertEquals(8000000L,total.kitchenCosts!!)
    }
    @Test fun pmsRevenueAndRecordedBillsUseDifferentEvidenceWithoutReposting(){
        val source=object:PmsReportSource {
            override val propertyNames=mapOf("P" to "One","Q" to "Two")
            override val firstDate=may.atDay(1)
            override fun period(start:LocalDate,endInclusive:LocalDate,propertyId:String?) =
                PmsPeriodFacts(8000000,12000000,0,320,400,mapOf("OTA commission" to 30000L))
        }
        val ledger=RecordedLedger(listOf(
            RecordedBill("k",may.atDay(2),may,4500000,"PO","Kitchen",propertyId="P"),
            RecordedBill("unassigned",may.atDay(2),may,500000,"MANUAL","Housekeeping")
        ),may.atEndOfMonth())
        val model=UnifiedReportMetrics(ReportingScreen.Snapshot(emptyList(),emptyList(),emptyMap(),recorded=ledger,pms=source))
        val all=model.totals(range(may),null)
        assertEquals(20000000L,all.revenue!!)
        assertEquals(5000000L,all.expenses!!)
        assertEquals(25.0,all.businessPer100!!,0.000001)
        assertEquals(156.25,all.businessPerNight!!,0.000001)
        assertEquals(37.5,all.kitchenPer100!!,0.000001)
        assertEquals(375.0,all.foodPerNight!!,0.000001)
        assertEquals(15000000L,all.billBalance!!)
        assertNull(all.profit);assertNull(all.contribution)
        assertEquals(30000L,all.settlement.getValue("OTA commission"))
        val one=model.totals(range(may),"P")
        assertEquals(4500000L,one.expenses!!)
        assertTrue(one.incompletePropertyCosts)
        assertNull(one.businessPer100);assertNull(one.billBalance)
        assertEquals(375.0,one.foodPerNight!!,0.000001)
        assertNull(model.totals(range(may),"Q").expenses)
    }
    @Test fun fullPmsPeriodsAndElapsedFinanceAreSeparate(){
        val today=LocalDate.of(2026,12,1)
        val dec=YearMonth.from(today)
        val source=object:PmsReportSource {
            override val propertyNames=mapOf("P" to "Pushpa")
            override val firstDate=LocalDate.of(2026,10,1)
            override fun period(start:LocalDate,endInclusive:LocalDate,propertyId:String?):PmsPeriodFacts {
                val days=java.time.temporal.ChronoUnit.DAYS.between(start,endInclusive)+1
                val amounts=listOf(
                    Triple(LocalDate.of(2026,10,1),21229100L,60L),
                    Triple(today,2020243L,4L),
                    Triple(today.plusDays(1),2672657L,5L)
                ).filter{it.first in start..endInclusive}
                // A future-dated food bill must not enter either to-date result.
                val food=if(today.plusDays(2) in start..endInclusive)900000L else 0L
                return PmsPeriodFacts(amounts.sumOf{it.second},food,0,amounts.sumOf{it.third},days*4)
            }
        }
        val ledger=RecordedLedger(listOf(
            RecordedBill("bill",today,dec,100000,"PO","Kitchen",propertyId="P"),
            RecordedBill("future",today.plusDays(2),dec,200000,"PO","Kitchen",propertyId="P")
        ),today)
        val model=UnifiedReportMetrics(ReportingScreen.Snapshot(emptyList(),emptyList(),emptyMap(),recorded=ledger,pms=source))
        val year=model.selectedRange(today,Grain.YEAR)
        val month=model.selectedRange(today,Grain.MONTH)
        val week=model.selectedRange(today,Grain.WEEK)
        assertEquals(DashboardRange(LocalDate.of(2026,4,1),LocalDate.of(2027,3,31)),year)
        assertEquals(DashboardRange(today,dec.atEndOfMonth()),month)
        assertEquals(DashboardRange(today.minusDays(1),today.plusDays(5)),week)
        val fy=model.overview(year,"P")
        assertEquals(25922000L,fy.revenue!!)
        assertEquals(69L,fy.roomNights!!)
        assertEquals(1460L,fy.booked!!.available!!)
        assertEquals(23249343L,fy.elapsed.revenue!!)
        assertEquals(64L,fy.elapsed.roomNights!!)
        val m=model.overview(month,"P")
        assertEquals(4692900L,m.revenue!!)
        assertEquals(9L,m.roomNights!!)
        assertEquals(124L,m.booked!!.available!!)
        assertEquals(9.0/124*100,m.occupancy!!,1e-8)
        assertEquals(2020243L,m.elapsed.revenue!!)
        assertEquals(4L,m.elapsed.roomNights!!)
        assertEquals(100000L,m.elapsed.expenses!!)
        assertEquals(1920243L,m.elapsed.billBalance!!)
        assertEquals(100000.0/2020243*100,m.elapsed.businessPer100!!,1e-8)
        assertEquals(250.0,m.elapsed.businessPerNight!!,1e-8)
        assertEquals(0L,m.booked!!.foodSales!!)
        assertNull(m.elapsed.profit)
        assertEquals(m.elapsed,model.totals(month,"P"))
        val trend=model.trend(year,Grain.YEAR,"P")
        assertEquals(12,trend.size)
        assertEquals(fy.revenue,trend.mapNotNull{it.second.revenue}.checkedSum())
        assertEquals(fy.elapsed.revenue,trend.mapNotNull{it.second.elapsed.revenue}.checkedSum())
        assertTrue(trend.filter{it.first>today}.all{it.second.elapsed.revenue==null && it.second.elapsed.billBalance==null})
        assertNull(model.monthly(today,"P").last().second.businessPer100)
        val offline=UnifiedReportMetrics(ReportingScreen.Snapshot(emptyList(),emptyList(),emptyMap(),recorded=ledger))
        assertEquals(today,offline.selectedRange(today,Grain.MONTH).end)
    }
    @Test fun fiscalAndWeeklyNavigation(){
        val march=LocalDate.of(2025,3,31)
        val april=LocalDate.of(2025,4,1)
        assertEquals(LocalDate.of(2024,4,1),dashboardRange(march,Grain.YEAR,march).start)
        assertEquals(april,dashboardRange(april,Grain.YEAR,april).start)
        val week=dashboardRange(april,Grain.WEEK,april)
        assertEquals(march,week.start);assertEquals(april,week.end)
    }
}
