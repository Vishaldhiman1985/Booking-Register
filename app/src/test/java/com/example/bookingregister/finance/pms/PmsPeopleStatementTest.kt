package com.example.bookingregister.finance.pms

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class PmsPeopleStatementTest {
    @Test fun groupedReversalRetainsOriginalAndRestoresBalance(){
        val d=LocalDate.of(2026,10,1)
        val c=PmsCharge("b","SALARY","e","Employee","Kitchen","HE0101",YearMonth.from(d),d,10000,0,0,0,0)
        val p=PmsPeoplePayment("p","b","e","Employee","PAYEE",d.plusDays(1),4000,"Cash",reversedOn=d.plusDays(3),reversalReason="Duplicate")
        val a=PmsAdvance("a","e","Employee",d.plusDays(1),1000,1000,"Cash",d.plusDays(2),"Incorrect")
        val s=PmsPeopleSnapshot(emptyList(),emptyList(),listOf(c),listOf(a),listOf(p),emptyMap())
        assertTrue(s.reconciles())
        val entries=PmsPeopleStatement.entries(s,"e")
        assertEquals(5,entries.size)
        assertEquals(10000L,entries.last().balance)
        assertTrue(s.employeeAdvancesAsOf(d.plusDays(1))!!.isNotEmpty())
        assertTrue(s.employeeAdvancesAsOf(d.plusDays(2))!!.isEmpty())
    }
}
