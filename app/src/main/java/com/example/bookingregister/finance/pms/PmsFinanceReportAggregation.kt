package com.example.bookingregister.finance.pms

import com.bookingregister.reporting.PmsPeriodFacts
import com.bookingregister.reporting.RecordedBill
import java.time.LocalDate
import java.time.YearMonth

/** Never substitute unknown operational inputs with zero or include a partial aggregate. */
internal fun combinePropertyFacts(facts:List<PmsPeriodFacts>):PmsPeriodFacts {
    if(facts.isEmpty())return PmsPeriodFacts()
    fun sum(get:(PmsPeriodFacts)->Long?):Long? {
        val values=facts.map(get)
        return if(values.any{it==null})null else values.filterNotNull().fold(0L){a,b->Math.addExact(a,b)}
    }
    val settlement=facts.map{it.settlement.keys}.reduce{a,b->a intersect b}
        .associateWith{k->facts.fold(0L){a,f->Math.addExact(a,f.settlement.getValue(k))}}
    return PmsPeriodFacts(sum{it.roomSales},sum{it.foodSales},sum{it.otherSales},sum{it.occupied},sum{it.available},settlement)
}

internal fun recordedFinanceReportRows(catalog: PmsFinanceCatalog, property:String,data:PmsLedgerSnapshot,p:PmsPeopleSnapshot,today:LocalDate):List<RecordedBill>{
    fun row(id:String,date:LocalDate,period:YearMonth,amount:Long,source:String,department:String,type:String):RecordedBill {
        val classification=catalog.expense.findType(type)
        return RecordedBill("$property:$id",date,period,amount,source,department,type,classification?.second?.name,classification?.first?.name,property)
    }
    return data.bills.filter{!it.date.isAfter(today)}.map{
        row("bill:${it.id}",it.date,YearMonth.from(it.date),it.amount,
            if(it.notes.startsWith("Purchase Order · "))"PO" else "MANUAL",it.department,it.typeCode)
    }+p.charges.filter{it.expenseAmount>0L&&!it.date.isAfter(today)}.map{
        row("charge:${it.id}",it.date,it.period,it.expenseAmount,if(it.kind in listOf("SALARY","EXIT_BENEFIT"))"PAYROLL" else "FIXED",it.department,it.typeCode)
    }
}
