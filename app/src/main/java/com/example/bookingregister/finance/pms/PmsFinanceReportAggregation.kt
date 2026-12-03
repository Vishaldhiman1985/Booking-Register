package com.example.bookingregister.finance.pms

import com.bookingregister.reporting.PmsPeriodFacts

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
