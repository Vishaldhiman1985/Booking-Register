package com.example.bookingregister.finance.pms

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PmsFinanceLedgerTest {
    private val date=LocalDate.of(2026,11,28)
    private fun bill(id:String,paid:Long,vendor:String="v")=PmsBill(id,vendor,"Vendor","HC02","HE0201",
        "Kitchen",100000,paid,date,true,"",true)
    private fun pay(id:String,bill:String,amount:Long,vendor:String="v")=PmsPayment(id,bill,vendor,amount,date,
        "UPI","")
    @Test fun vendorDirectoryKeepsHistoricalIdsAndExcludesRandomPurchases(){
        val data=PmsLedgerSnapshot(listOf(PmsVendor("live","Same name")),
            listOf(bill("a",0,"live"),bill("b",0,"old").copy(vendorName="Same name"),
                bill("future",0,"future").copy(date=date.plusDays(1)),bill("r",100000,RANDOM_PURCHASE)),emptyList())
        val accounts=PmsFinanceLedger.vendorAccounts(data,date)
        assertEquals(listOf("live","old"),accounts.map{it.vendor.id})
        assertEquals(listOf(true,false),accounts.map{it.registered})
        assertEquals(listOf(100000L,100000L),accounts.map{it.due})
    }
    @Test fun moneyAndOldPaymentRulesAreExact() {
        assertEquals(245_67L,PmsFinanceLedger.parseMoney("245.67"))
        assertEquals("₹1,23,456.78",PmsFinanceLedger.money(12345678))
        assertEquals(10000L,PmsFinanceLedger.initialPaid(10000,PmsFinanceLedger.Status.NOT_PAID,0,true))
        assertEquals(4500L,PmsFinanceLedger.initialPaid(10000,PmsFinanceLedger.Status.PARTIAL,4500,false))
        assertThrows(IllegalArgumentException::class.java) {
            PmsFinanceLedger.initialPaid(10000,PmsFinanceLedger.Status.PARTIAL,10000,false)
        }
        assertThrows(IllegalArgumentException::class.java) { PmsFinanceLedger.parseMoney("12.001") }
    }
    @Test fun bankStyleStatementCountsEachBillAndPaymentOnlyOnce() {
        val snapshot=PmsLedgerSnapshot(emptyList(),listOf(bill("a",40000),bill("b",0),bill("r",100000,RANDOM_PURCHASE)),
            listOf(pay("p","a",40000),pay("r","r",100000,RANDOM_PURCHASE)))
        assertTrue(snapshot.reconciles())
        val statement=PmsFinanceLedger.statement(snapshot,"v")
        assertEquals(listOf(100000L,100000L,-40000L),statement.map { it.amount })
        assertEquals(160000L,statement.last().balance)
        assertFalse(snapshot.copy(payments=snapshot.payments.drop(1)).reconciles())
        assertFalse(snapshot.copy(payments=snapshot.payments+pay("extra","a",1000)).reconciles())
        assertFalse(snapshot.copy(payments=snapshot.payments+pay("orphan","missing",1000)).reconciles())
    }
    @Test fun oldestFirstPaymentIsOneCashMovementAcrossBills() {
        val before=PmsLedgerSnapshot(emptyList(),listOf(bill("b",0),bill("a",0)),emptyList())
        assertEquals(listOf("a" to 100000L,"b" to 50000L),
            PmsFinanceLedger.vendorPlan(before,"v",date,150000).map{it.billId to it.amountPaise})
        val paid=before.copy(bills=listOf(bill("a",100000),bill("b",50000)),payments=listOf(
            pay("p1","a",100000).copy(groupId="one",groupAmount=150000),
            pay("p2","b",50000).copy(groupId="one",groupAmount=150000)))
        assertTrue(paid.reconciles())
        assertEquals(listOf(100000L,100000L,-150000L),PmsFinanceLedger.statement(paid,"v").map{it.amount})
        assertEquals(50000L,PmsFinanceLedger.statement(paid,"v").last().balance)
        assertFalse(paid.copy(payments=paid.payments.map{it.copy(groupAmount=160000)}).reconciles())
        assertFalse(paid.copy(payments=paid.payments.dropLast(1)).reconciles())
    }

    @Test fun advanceIsOneCashEventAndHistoricalAvailabilityUsesAllocationDate() {
        val a=PmsVendorAdvance("advance","v",50000,30000,date.minusDays(1),"Cash","")
        val p=pay("allocation","bill",30000).copy(advanceId=a.id)
        val data=PmsLedgerSnapshot(emptyList(),listOf(bill("bill",30000)),listOf(p),listOf(a))
        assertTrue(data.reconciles())
        assertEquals(50000L,PmsFinanceLedger.availableVendorAdvances(data,date.minusDays(1)).single().available)
        assertEquals(20000L,PmsFinanceLedger.availableVendorAdvances(data,date).single().available)
        val events=PmsFinanceLedger.statement(data,"v")
        assertEquals(listOf(-50000L,100000L,0L),events.map{it.amount})
        assertEquals(50000L,events.last().balance)
        assertEquals(70000L,data.bills.single().due)
        assertFalse(data.copy(advances=listOf(a.copy(allocated=0))).reconciles())
    }

    @Test fun reversalKeepsCashHistoryAndRestoresDues(){
        val reversed=pay("p","a",40000).copy(reversedOn=date.plusDays(1),reversalReason="Duplicate payment")
        val a=PmsVendorAdvance("a1","v",10000,0,date,"Cash","",date.plusDays(1),"Duplicate advance")
        val data=PmsLedgerSnapshot(emptyList(),listOf(bill("a",0)),listOf(reversed),listOf(a))
        assertTrue(data.reconciles())
        assertEquals(10000L,PmsFinanceLedger.availableVendorAdvances(data,date).single().available)
        assertTrue(PmsFinanceLedger.availableVendorAdvances(data,date.plusDays(1)).isEmpty())
        assertEquals(100000L,PmsFinanceLedger.statement(data,"v").last().balance)
        assertEquals(2,PmsFinanceLedger.statement(data,"v").count{it.title.contains("reversal")})
    }

}
