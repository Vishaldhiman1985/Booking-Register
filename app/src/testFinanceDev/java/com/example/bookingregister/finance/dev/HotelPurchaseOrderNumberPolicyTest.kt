package com.example.bookingregister.finance.dev

import org.junit.Assert.*
import org.junit.Test

class HotelPurchaseOrderNumberPolicyTest {
    private fun order(id:String, time:Long, status:String="DRAFT") =
        HotelPurchaseOrder(id,"vendor","Supplier",time,listOf(HotelPurchaseOrderLine("item","Item",1.0,"kg")),status)

    @Test fun historicalOrdersNumberedChronologicallyWithStableTies() {
        val old=order("old",10)
        val a=order("a",20)
        val b=order("b",20)
        val numbers=HotelPurchaseOrderNumberPolicy.allocate(emptyMap(),listOf(b,a,old))
        assertEquals(mapOf("old" to 1L,"a" to 2L,"b" to 3L),numbers)
        assertEquals("PO-0001",HotelPurchaseOrderNumberPolicy.format(numbers.getValue("old")))
        assertEquals("PO-10000",HotelPurchaseOrderNumberPolicy.format(10000))
    }

    @Test fun newOrderWithEarlierClockAndDraftToPlacedCannotRenumberExistingOrders() {
        val first=order("first",100)
        val initial=HotelPurchaseOrderNumberPolicy.allocate(emptyMap(),listOf(first))
        val next=HotelPurchaseOrderNumberPolicy.allocate(initial,listOf(order("new",5),first.copy(status="PLACED")))
        assertEquals(1L,next.getValue("first"))
        assertEquals(2L,next.getValue("new"))
        assertEquals(next,HotelPurchaseOrderNumberPolicy.allocate(next,listOf(first.copy(status="PLACED"))))
        HotelPurchaseOrderPolicy.validateUpdate(first,first.copy(status="PLACED"))
    }

    @Test fun historicalLedgerLabelsResolveByUuidWithoutChangingRawReference() {
        val id="12345678-aaaa"
        val numbers=mapOf(id to 11L,"12345678-bbbb" to 12L)
        val raw="Purchase Order · 12345678"
        assertEquals("Purchase Order · PO-0011",HotelPurchaseOrderNumberPolicy.title(raw,"po:$id",numbers))
        assertEquals("Payment · Purchase Order · PO-0012",HotelPurchaseOrderNumberPolicy.title("Payment · $raw","po:12345678-bbbb",numbers))
        assertEquals(raw,HotelPurchaseOrderNumberPolicy.title(raw,null,numbers))
        assertEquals(raw,HotelPurchaseOrderNumberPolicy.title(raw,"manual:12345678-bbbb",numbers))
        assertEquals("Laundry Washing",HotelPurchaseOrderNumberPolicy.title("Laundry Washing",null,numbers))
        assertEquals(raw,HotelPurchaseOrderNumberPolicy.title(raw,"po:unknown",emptyMap()))
    }
}
