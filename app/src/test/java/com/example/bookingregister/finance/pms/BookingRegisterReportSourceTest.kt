package com.example.bookingregister.finance.dev

import com.example.bookingregister.data.entities.BookingEntity
import com.example.bookingregister.data.entities.BookingFinancialLineEntity
import com.example.bookingregister.data.entities.FoodBillEntity
import com.example.bookingregister.data.entities.FoodBillItemEntity
import com.example.bookingregister.data.entities.FoodBillStatus
import com.example.bookingregister.data.entities.ManagedPropertyEntity
import com.example.bookingregister.data.entities.RoomEntity
import com.example.bookingregister.reporting.property.PropertyReportRawData
import com.example.bookingregister.reporting.property.PropertyRevenueReportEngine
import com.example.bookingregister.reporting.property.PropertyReportScope
import com.bookingregister.reporting.Grain
import com.bookingregister.reporting.RecordedBill
import com.bookingregister.reporting.RecordedLedger
import com.bookingregister.reporting.ReportingScreen
import com.bookingregister.reporting.UnifiedReportMetrics
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class BookingRegisterReportSourceTest {
    private val day = LocalDate.of(2025, 5, 10)
    private fun millis(d: LocalDate) = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun bill(id:String, property:String, taxable:Double) = FoodBillEntity(
        remoteId=id, hotelRemoteId="H", propertyRemoteId=property, billNumber=id,
        billMillis=millis(day), roomsIncluded="", orderRemoteIds="", taxableAmount=taxable)
    private fun item(bill:FoodBillEntity, kind:String, order:String, amount:Double, number:String?=null) =
        FoodBillItemEntity(remoteId="${bill.remoteId}_${kind}_${order}",hotelRemoteId="H",billRemoteId=bill.remoteId,
            orderRemoteId=order,orderNumber=number,itemName=kind,taxableAmount=amount,gstAmount=amount*.05)

    @Test fun finalInvoiceNeverCountsRoomRevenueAgain() {
        val b = bill("final","P",1500.0)
        val items=listOf(item(b,"stay","booking",1000.0),item(b,"food","order",400.0),item(b,"service","charge",100.0,"SERVICE"))
        val result=issuedSales(b,items,setOf("booking"))!!
        assertEquals(40000L,result.food)
        assertEquals(10000L,result.other)
        assertEquals(2500L,result.gst)
        assertNull(issuedSales(b,items.dropLast(1),setOf("booking")))
        assertNull(issuedSales(b.copy(status=FoodBillStatus.CANCELLED),items,setOf("booking")))
        assertNull(issuedSales(b,items+items.first(),setOf("booking")))
    }
    @Test fun fullDecemberBookingsReconcileWithPmsWhileCostsStopToday() {
        val today=LocalDate.of(2026,12,1)
        val month=YearMonth.from(today)
        val rooms=(1..4).map{RoomEntity(remoteId="room-"+it,hotelRemoteId="H",propertyRemoteId="P",roomName=it.toString())}
        val bookings=listOf(0 to 4,1 to 4,2 to 1).map{(offset,count)->
            BookingEntity(remoteId="booking-"+offset,bookingUuid="booking-"+offset,hotelRemoteId="H",propertyRemoteId="P",
                guestName="Guest",checkInMillis=millis(today.plusDays(offset.toLong())),
                checkOutMillis=millis(today.plusDays(offset.toLong()+1)),roomRemoteIds=rooms.take(count).map{it.remoteId})
        }
        val amounts=listOf(listOf(5000.0,5000.0,5000.0,5202.43),
            listOf(5000.0,5000.0,5000.0,5000.0),listOf(6726.57))
        val lines=bookings.flatMapIndexed{offset,b->b.roomRemoteIds.mapIndexed{index,room->
            val value=amounts[offset][index]
            BookingFinancialLineEntity(remoteId="line-"+offset+"-"+index,hotelRemoteId="H",
                bookingRemoteId=b.remoteId,roomRemoteId=room,propertyRemoteId="P",
                businessDateMillis=b.checkInMillis,taxableAmount=value,grossAmount=value)
        }}
        val raw=PropertyReportRawData(listOf(ManagedPropertyEntity(remoteId="P",hotelRemoteId="H",propertyName="Pushpa")),
            rooms,bookings,lines,emptyList())
        val source=PmsSnapshot("H",raw,emptyList(),emptyMap())
        val ledger=RecordedLedger(listOf(RecordedBill("expense",today,month,100000,"PO","Kitchen",propertyId="P")),today)
        val model=UnifiedReportMetrics(ReportingScreen.Snapshot(emptyList(),emptyList(),emptyMap(),recorded=ledger,pms=source))
        val period=model.selectedRange(today,Grain.MONTH)
        val pmsScope=PropertyReportScope("H","P",false,millis(today),millis(month.plusMonths(1).atDay(1)))
        val pms=PropertyRevenueReportEngine().build(raw,pmsScope)
        val report=model.overview(period,"P")
        assertEquals(reportPaise(pms.roomRevenueExGst),report.revenue!!)
        assertEquals(4692900L,report.revenue!!)
        assertEquals(9L,report.roomNights!!)
        assertEquals(124L,report.booked!!.available!!)
        assertEquals(2020243L,report.elapsed.revenue!!)
        assertEquals(4L,report.elapsed.roomNights!!)
        assertEquals(1920243L,report.elapsed.billBalance!!)
        assertNull(report.elapsed.profit)
    }
    @Test fun propertyScopeAndConsolidatedTotalsUseExistingLedger() {
        fun booking(id:String,p:String)=BookingEntity(remoteId=id,bookingUuid=id,hotelRemoteId="H",propertyRemoteId=p,
            guestName="Guest",checkInMillis=millis(day),checkOutMillis=millis(day.plusDays(1)),
            roomRemoteIds=listOf("room-"+p),commissionAmount=100.0,tdsAmount=10.0)
        fun line(id:String,p:String)=BookingFinancialLineEntity(remoteId="line-"+id,hotelRemoteId="H",
            bookingRemoteId=id,roomRemoteId="room-"+p,propertyRemoteId=p,businessDateMillis=millis(day),
            taxableAmount=1000.0,grossAmount=1050.0,gstAmount=50.0)
        val raw=PropertyReportRawData(listOf(
            ManagedPropertyEntity(remoteId="P",hotelRemoteId="H",propertyName="One"),
            ManagedPropertyEntity(remoteId="Q",hotelRemoteId="H",propertyName="Two")),
            listOf(RoomEntity(remoteId="room-P",hotelRemoteId="H",propertyRemoteId="P",roomName="1"),
                RoomEntity(remoteId="room-Q",hotelRemoteId="H",propertyRemoteId="Q",roomName="2")),
            listOf(booking("A","P"),booking("B","Q")),
            listOf(line("A","P"),line("B","Q")),emptyList())
        val b=bill("food","P",200.0)
        val source=PmsSnapshot("H",raw,listOf(b),mapOf(b.remoteId to listOf(item(b,"item","order",200.0))))
        val one=source.period(day,day,"P")
        val two=source.period(day,day,"Q")
        val all=source.period(day,day,null)
        assertEquals(120000L,one.totalRevenue!!)
        assertEquals(100000L,two.totalRevenue!!)
        assertEquals(220000L,all.totalRevenue!!)
        assertEquals(20000L,all.foodSales!!)
        assertEquals(2L,all.occupied!!)
        assertEquals(2L,all.available!!)
        assertEquals(20000L,all.settlement.getValue("OTA commission"))
        assertEquals(2000L,all.settlement.getValue("TDS"))
        assertNull(source.period(day,day,"Wrong").totalRevenue)
        val incomplete=PmsSnapshot("H",raw.copy(financialLines=emptyList()),listOf(b),emptyMap()).period(day,day,null)
        assertNull(incomplete.totalRevenue)
        assertNull(incomplete.foodSales)
        assertEquals(2L,incomplete.occupied!!)
    }
}
