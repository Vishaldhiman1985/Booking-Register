package com.example.bookingregister.finance.dev

import com.bookingregister.reporting.RecordedBill
import com.bookingregister.reporting.RecordedLedger
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class FinanceEntryPropertyTest {
    private val pushpa = FinanceEntryProperty("owner-hotel", "pushpa-id", "Hotel Pushpa")
    private val dimpy = FinanceEntryProperty("owner-hotel", "dimpy-id", "Hotel Dimpy")
    private val day = LocalDate.of(2026,12,1)
    private fun input(amount: Long) = FinanceDemoDraftPolicy.DraftInput(
        "demo-laundry", "Laundry", day.toString(), amount,
        FinanceDemoDraftPolicy.PaymentStatus.NOT_PAID, 0L
    )
    private fun expense(id: String, amount: Long, property: FinanceEntryProperty? = null) =
        FinanceDemoDraftPolicy.create(input(amount), id, 1000L, property)

    private fun order(id: String, property: String?) = HotelPurchaseOrder(
        id, "demo-laundry", "Laundry", 1000L,
        listOf(HotelPurchaseOrderLine("item","Item",1.0,"piece")),
        propertyId = property
    )

    @Test fun existingSourceScopesAndCorrectionsRemainValid() {
        val legacy = expense("old",10000)
        val a = expense("a",20000,pushpa)
        val b = expense("b",30000,dimpy)
        assertNull(FinanceExpensePropertyIndex.draftProperty(legacy))
        assertEquals(pushpa.id, FinanceExpensePropertyIndex.draftProperty(a))
        assertEquals(dimpy.id, FinanceExpensePropertyIndex.draftProperty(b))
        assertEquals(pushpa.hotelId, a.hotelId)
        assertEquals(FinanceDemoDraftPolicy.EMBEDDED_ENVIRONMENT, a.environment)
        val edited = FinanceDemoDraftPolicy.edit(a,input(25000),"Correct amount",2000L)
        assertEquals(a.propertyId,edited.propertyId)
        assertEquals(a.hotelId,edited.hotelId)
        val discarded = FinanceDemoDraftPolicy.discard(b,"Duplicate bill",2000L)
        assertEquals(b.propertyId,discarded.propertyId)
        assertThrows(IllegalArgumentException::class.java) {
            FinanceDemoDraftPolicy.validate(legacy.copy(propertyId=pushpa.id))
        }
    }

    @Test fun attributionUsesStableOriginalSourceAndNeverGuessesFromVendor() {
        val legacy = expense("legacy",10000)
        val a = expense("a",25000,pushpa)
        val b = expense("b",11000,dimpy)
        val po = order("p",pushpa.id)
        val other = order("other",dimpy.id)
        val properties = FinanceExpensePropertyIndex.build(listOf(legacy,a,b),listOf(po,other,order("old-po",null)))
        assertEquals(mapOf("manual:a" to pushpa.id, "manual:b" to dimpy.id,
            "po:p" to pushpa.id, "po:other" to dimpy.id),properties)
        // Authoritative existing newer workflow metadata must remain untouched.
        assertEquals(dimpy.id,FinanceExpensePropertyIndex.build(listOf(a),emptyList(),
            mapOf("manual:a" to dimpy.id))["manual:a"])
        assertEquals("Unassigned",FinanceExpensePropertyIndex.label(null,emptyMap()))
        assertEquals("Property unavailable",FinanceExpensePropertyIndex.label("archived",emptyMap()))
        assertEquals("Renamed hotel",FinanceExpensePropertyIndex.label(pushpa.id,mapOf(pushpa.id to "Renamed hotel")))
    }

    @Test fun reportsReconcileAcrossTwoPropertiesAndUnassignedHistory() {
        val a = expense("a",25000,pushpa)
        val b = expense("b",11000,dimpy)
        val legacy = expense("legacy",10000)
        val props = FinanceExpensePropertyIndex.build(listOf(a,b,legacy),listOf(order("p",pushpa.id)))
        val month = YearMonth.from(day)
        fun bill(id:String,amount:Long) = RecordedBill(id,day,month,amount,
            "MANUAL","Kitchen",propertyId=props[id])
        val ledger = RecordedLedger(listOf(bill("manual:a",25000),bill("manual:b",11000),
            bill("manual:legacy",10000),bill("po:p",9000)),day)
        fun total(property:String?) = ledger.dashboardRows(day,month.atEndOfMonth(),false,property).sumOf { it.paise }
        assertEquals(34000L,total(pushpa.id))
        assertEquals(11000L,total(dimpy.id))
        assertEquals(55000L,total(null))
        assertEquals(10000L,total(null)-total(pushpa.id)-total(dimpy.id))
    }

    @Test fun orderAssignmentIsNotOverwrittenWhenSelectedPropertyChanges() {
        val order = order("p",pushpa.id)
        HotelPurchaseOrderPolicy.validateUpdate(order,order.copy(status="PLACED"))
        assertThrows(IllegalArgumentException::class.java) {
            HotelPurchaseOrderPolicy.validateUpdate(order,order.copy(propertyId=dimpy.id))
        }
        assertThrows(IllegalArgumentException::class.java) {
            HotelPurchaseOrderPolicy.validateUpdate(order,order.copy(propertyId=null))
        }
        // An unplaced historical draft may be explicitly attributed once.
        HotelPurchaseOrderPolicy.validateUpdate(order.copy(propertyId=null),order)
        assertTrue(FinanceExpensePropertyIndex.canLink(expense("a",25000,pushpa),order))
        assertFalse(FinanceExpensePropertyIndex.canLink(expense("b",25000,dimpy),order))
        assertFalse(FinanceExpensePropertyIndex.canLink(expense("legacy",25000),order))
        assertTrue(FinanceExpensePropertyIndex.canLink(expense("a2",25000,pushpa),order.copy(propertyId=null)))
    }
}
