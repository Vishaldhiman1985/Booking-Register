package com.example.bookingregister.finance.pms

import com.example.bookingregister.common.domain.DateRange
import com.example.bookingregister.reporting.property.PropertyReportRawData
import com.example.bookingregister.reporting.property.PropertyReportBuilder
import com.example.bookingregister.reporting.property.PropertyRevenueReportEngine
import com.example.bookingregister.reporting.property.PropertyOccupancyReportBuilder

/** Do not calculate booking revenue, stay nights, GST or OTA deductions twice.
 * The Finance report input uses the exact same full-period scope as Revenue. */
internal object PmsFinanceBookingFacts {
    data class Snapshot(
        val roomRevenue: Double,
        val roomNights: Int,
        val availableNights: Int,
        val occupancyPercent: Int?,
        val gst: Double,
        val commission: Double,
        val commissionGst: Double,
        val sourceFees: Double,
        val tcs: Double,
        val tds: Double
    )

    fun read(raw: PropertyReportRawData, hotelId: String, property: PmsFinanceProperty, period: DateRange): Snapshot {
        val scope = property.reportScope(hotelId, period)
        val revenue = PropertyRevenueReportEngine().build(raw, scope)
        val occupancy = PropertyOccupancyReportBuilder().build(PropertyReportBuilder().scope(raw, scope), period)
        return Snapshot(
            revenue.roomRevenueExGst, occupancy.occupiedRoomNights, occupancy.availableRoomNights,
            occupancy.occupancyPercent.takeIf { occupancy.availableRoomNights > 0 },
            revenue.gstCollected, revenue.commissionAttributed, revenue.commissionGstAttributed,
            revenue.sourceFeesAttributed, revenue.tcsAttributed, revenue.tdsAttributed
        )
    }
}
