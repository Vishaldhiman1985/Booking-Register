package com.example.bookingregister.finance.pms

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth
import java.time.LocalDate

/** Management view: accrual of recorded bills and issued recurring/payroll charges.
 * Does not count payments or advances as new expenses. No stock valuation is inferred. */
internal object PmsBusinessMetrics {
    data class Month(val roomRevenue:Long,val foodRevenue:Long,val nights:Int,val available:Int,val cost:Long,
        val department:Map<String,Long>,val category:Map<String,Long>,val type:Map<String,Long>,
        val kitchenPerHundred:Long?,val housekeepingPerNight:Long?,val utilitiesPerNight:Long?,val salaryPerNight:Long?) {
        val surplus get()=Math.subtractExact(Math.addExact(roomRevenue,foodRevenue),cost)
    }
    private data class Cost(val dept:String,val category:String,val type:String,val amount:Long)
    private fun ratio(cost:Long,n:Long,multiplier:Long=1):Long?=if(n<=0)null else BigDecimal.valueOf(cost).multiply(BigDecimal.valueOf(multiplier)).divide(BigDecimal.valueOf(n),0,RoundingMode.HALF_UP).longValueExact()
    fun month(period:YearMonth,facts:PmsFinanceBookingFacts.Snapshot,data:PmsLedgerSnapshot,p:PmsPeopleSnapshot):Month {
        return range(period.atDay(1),period.atEndOfMonth(),facts,data,p)
    }
    fun range(from:LocalDate,to:LocalDate,facts:PmsFinanceBookingFacts.Snapshot,data:PmsLedgerSnapshot,p:PmsPeopleSnapshot):Month {
        require(to>=from)
        val rows=data.bills.filter{it.date in from..to}.map{Cost(it.department,it.categoryCode,it.typeCode,it.amount)}+
            p.charges.filter{it.date in from..to}.map{Cost(it.department,"HC"+it.typeCode.substring(2,4),it.typeCode,it.gross)}
        fun group(key:(Cost)->String)=rows.groupBy(key).mapValues{(_,r)->r.sumOf{it.amount}}
        val room=BigDecimal.valueOf(facts.roomRevenue).movePointRight(2).setScale(0,RoundingMode.HALF_UP).longValueExact()
        val food=p.food.filterKeys{it in from..to}.values.sum()
        val costs=rows.sumOf{it.amount}
        val occ=facts.roomNights.toLong()
        return Month(room,food,facts.roomNights,facts.availableNights,costs,group{it.dept},group{it.category},group{it.type},
            ratio(rows.filter{it.dept=="Kitchen"}.sumOf{it.amount},food,10000L),
            ratio(rows.filter{it.dept=="Housekeeping"}.sumOf{it.amount},occ),
            ratio(rows.filter{it.type in setOf("HE0601","HE0602","HE0603")}.sumOf{it.amount},occ),
            ratio(rows.filter{it.type=="HE0101"}.sumOf{it.amount},occ))
    }
}
