package com.example.bookingregister.finance.pms

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PmsFinanceActivityTest {
    @Test fun groupsCashAndKeepsNonCashAdjustmentSeparate(){
        val d=LocalDate.of(2026,11,1)
        val b1=PmsBill("a","v","Supplier","HC02","HE0205","Kitchen",100,100,d,false,"",false)
        val b2=b1.copy(id="b",amount=200,paid=100)
        val p=PmsPayment("p1","a","v",100,d.plusDays(1),"Cash","",groupId="payment",groupAmount=150)
        val p2=p.copy(id="p2",billId="b",amount=50)
        val adv=PmsVendorAdvance("adv","v",50,50,d,"Cash","")
        val allocation=p.copy(id="ap",billId="b",amount=50,groupId=null,groupAmount=null,advanceId=adv.id)
        val ledger=PmsLedgerSnapshot(emptyList(),listOf(b1,b2),listOf(p,p2,allocation),listOf(adv))
        assertTrue(ledger.reconciles())
        val events=PmsFinanceActivity.entries(ledger,null,d,d.plusDays(2),d.plusDays(2))
        assertEquals(1,events.count{it.kind=="PAYMENT"})
        assertEquals(150L,events.first{it.kind=="PAYMENT"}.amount)
        assertEquals(1,events.count{it.kind=="ADJUSTMENT"})
        assertEquals(2,events.count{it.kind=="BILL"})
    }
}
