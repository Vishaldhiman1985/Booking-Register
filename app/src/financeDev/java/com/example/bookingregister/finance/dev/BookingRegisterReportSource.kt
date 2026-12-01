package com.example.bookingregister.finance.dev

import android.content.Context
import androidx.room.withTransaction
import com.bookingregister.reporting.PmsPeriodFacts
import com.bookingregister.reporting.PmsReportSource
import com.bookingregister.reporting.checkedSum
import com.example.bookingregister.booking.domain.BookingPropertyPolicy
import com.example.bookingregister.booking.domain.BookingStatus
import com.example.bookingregister.common.domain.BusinessDates
import com.example.bookingregister.common.domain.DateRange
import com.example.bookingregister.data.AppDatabase
import com.example.bookingregister.data.entities.FoodBillEntity
import com.example.bookingregister.data.entities.FoodBillItemEntity
import com.example.bookingregister.data.entities.FoodBillStatus
import com.example.bookingregister.finance.integration.FinancePreviewAccess
import com.example.bookingregister.reporting.property.PropertyOccupancyReportBuilder
import com.example.bookingregister.reporting.property.PropertyReportBuilder
import com.example.bookingregister.reporting.property.PropertyReportRawData
import com.example.bookingregister.reporting.property.PropertyReportScope
import com.example.bookingregister.reporting.property.PropertyReportingDataSource
import com.example.bookingregister.reporting.property.PropertyRevenueReportEngine
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Uses the PMS's existing stored accounting facts; does not post, sync, or mutate anything. */
internal object BookingRegisterReportSource {
    suspend fun load(context: Context, hotel: String): PmsReportSource {
        check(FinancePreviewAccess.verifiedHotelId(context) == hotel)
        val db = AppDatabase.getInstance(context.applicationContext)
        val source = db.withTransaction {
            val raw = PropertyReportingDataSource(context, hotel).loadRawData()
            val bills = db.foodBillDao().getBills(hotel).filter {
                !it.isDeleted && it.status == FoodBillStatus.ISSUED
            }
            val items = bills.associate { it.remoteId to db.foodBillItemDao().getItemsForBill(hotel, it.remoteId) }
            PmsSnapshot(hotel, raw, bills, items)
        }
        check(FinancePreviewAccess.verifiedHotelId(context) == hotel)
        return source
    }
}

/** Conversion at the boundary only. All Finance sums remain integer paise. */
internal fun reportPaise(value: Double): Long {
    require(value.isFinite())
    return BigDecimal.valueOf(value).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
}

internal data class IssuedSales(val food: Long, val other: Long, val gst: Long)

/** A final bill may contain room nights already counted by the PMS room revenue engine. */
internal fun issuedSales(bill: FoodBillEntity, items: List<FoodBillItemEntity>, bookingIds: Set<String>): IssuedSales? {
    if (bill.isDeleted || bill.status != FoodBillStatus.ISSUED) return null
    val active = items.filter { !it.isDeleted }
    if (active.isEmpty() || active.distinctBy { it.remoteId }.size != active.size ||
        active.any { it.billRemoteId != bill.remoteId || it.hotelRemoteId != bill.hotelRemoteId }) return null
    // A partial archived/downloaded bill must not silently become a zero or partial sale.
    if (reportPaise(active.sumOf { it.taxableAmount }) != reportPaise(bill.taxableAmount)) return null
    val prefix = bill.remoteId
    val food = mutableListOf<Long>()
    val other = mutableListOf<Long>()
    val gst = mutableListOf<Long>()
    for (item in active) {
        // Explicit generated line identity, not a display name or a guessed menu category.
        val stay = item.orderRemoteId in bookingIds || item.remoteId.startsWith("${prefix}_stay_")
        if (stay) continue
        val amount = reportPaise(item.taxableAmount)
        when {
            item.remoteId.startsWith("${prefix}_service_") && item.orderNumber == "SERVICE" -> other.add(amount)
            item.remoteId.startsWith("${prefix}_damage_") && item.orderNumber == "DAMAGE" -> other.add(amount)
            item.remoteId.startsWith("${prefix}_food_") || item.remoteId.startsWith("${prefix}_item_") -> food.add(amount)
            else -> return null
        }
        gst.add(reportPaise(item.gstAmount))
    }
    return IssuedSales(food.checkedSum(), other.checkedSum(), gst.checkedSum())
}

internal class PmsSnapshot(
    private val hotel: String,
    private val raw: PropertyReportRawData,
    bills: List<FoodBillEntity>,
    items: Map<String, List<FoodBillItemEntity>>,
    private val zone: ZoneId = ZoneId.systemDefault()
) : PmsReportSource {
    private data class BillFact(val property: String?, val date: LocalDate, val sales: IssuedSales?)
    private val bookingIds = raw.bookings.map { it.remoteId }.toSet()
    private val billFacts = bills.filter { it.hotelRemoteId == hotel && !it.isDeleted && it.status == FoodBillStatus.ISSUED }
        .map { BillFact(it.propertyRemoteId, date(it.billMillis), runCatching { issuedSales(it, items[it.remoteId].orEmpty(), bookingIds) }.getOrNull()) }
    private val activeBookings = raw.bookings.filter { !it.isDeleted && it.bookingStatus != BookingStatus.CANCELLED }
    private val activeIds = activeBookings.map { it.remoteId }.toSet()
    private val lines = raw.financialLines.filter { !it.isDeleted && it.bookingRemoteId in activeIds }
    private val mainKey = BookingPropertyPolicy.propertyKey(null)
    override val propertyNames = buildMap {
        raw.properties.filter { !it.isDeleted }.sortedBy { it.propertyName }.forEach { put(it.remoteId, it.propertyName) }
        val historical = raw.rooms.map { it.propertyRemoteId } + raw.bookings.map { it.propertyRemoteId } + billFacts.map { it.property }
        if (historical.any { BookingPropertyPolicy.propertyKey(it) == mainKey }) put(mainKey, "Main property")
        // Preserve historical explicit IDs without guessing from their names.
        raw.properties.filter { it.isDeleted && it.remoteId in historical }.forEach { put(it.remoteId, it.propertyName + " (archived)") }
    }
    private val dates = activeBookings.map { it.propertyRemoteId to date(it.checkInMillis) } +
        lines.map { it.propertyRemoteId to date(it.businessDateMillis) } +
        billFacts.map { it.property to it.date }
    override val firstDate = dates.minOfOrNull { it.second }
    private data class Key(val start: LocalDate, val end: LocalDate, val property: String?)
    private val cache = mutableMapOf<Key, PmsPeriodFacts>()
    private fun date(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    private fun millis(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun matches(property: String?, candidate: String?) =
        property == null || property == BookingPropertyPolicy.propertyKey(candidate)

    override fun period(start: LocalDate, endInclusive: LocalDate, propertyId: String?): PmsPeriodFacts {
        if (endInclusive < start || (propertyId != null && propertyId !in propertyNames)) return PmsPeriodFacts()
        return cache.getOrPut(Key(start, endInclusive, propertyId)) {
            runCatching { calculate(start, endInclusive, propertyId) }.getOrElse { PmsPeriodFacts() }
        }
    }

    private fun calculate(start: LocalDate, end: LocalDate, property: String?): PmsPeriodFacts {
        val earliest = dates.filter { matches(property, it.first) }.minOfOrNull { it.second }
        if (earliest == null || end < earliest) return PmsPeriodFacts()
        val scope = PropertyReportScope(hotel, property?.takeUnless { it == mainKey }, property == null,
            millis(start), millis(end.plusDays(1)))
        val revenue = PropertyRevenueReportEngine().build(raw, scope)
        val dataset = PropertyReportBuilder().scope(raw, scope)
        val occupancy = PropertyOccupancyReportBuilder().build(dataset)
        val range = DateRange(scope.startMillis, scope.endMillis)
        // Legacy/partially downloaded bookings without any stored daily accounting facts
        // are not confirmed zero room revenue. Keep the operational input independent.
        val roomLines = dataset.financialLines.filter { it.businessDateMillis in scope.startMillis until scope.endMillis }
            .groupBy { it.bookingRemoteId }
        val roomComplete = dataset.bookings.filter { it.bookingStatus != BookingStatus.CANCELLED }
            .all { booking ->
                val nights = BusinessDates.overlapNights(booking.checkInMillis, booking.checkOutMillis, range)
                nights == 0 || roomLines[booking.remoteId].orEmpty().size >= nights * booking.roomRemoteIds.size
            }
        val selected = billFacts.filter { matches(property, it.property) && it.date in start..end }
        val complete = selected.all { it.sales != null }
        val food = if (complete) selected.map { it.sales!!.food }.checkedSum() else null
        val other = if (complete) selected.map { it.sales!!.other }.checkedSum() else null
        val settlement = buildMap {
            if (complete) put("Food / service GST", selected.map { it.sales!!.gst }.checkedSum())
            if (roomComplete) {
                put("Room GST", reportPaise(revenue.gstCollected))
                put("OTA commission", reportPaise(revenue.commissionAttributed))
                put("Commission GST", reportPaise(revenue.commissionGstAttributed))
                put("Source fees", reportPaise(revenue.sourceFeesAttributed))
                put("TDS", reportPaise(revenue.tdsAttributed))
                put("TCS", reportPaise(revenue.tcsAttributed))
            }
        }
        val available = occupancy.availableRoomNights.toLong().takeIf { it > 0 }
        val occupied = occupancy.occupiedRoomNights.toLong().takeIf { available != null && it in 0L..available }
        return PmsPeriodFacts(if (roomComplete) reportPaise(revenue.roomRevenueExGst) else null, food, other, occupied, available, settlement)
    }
}
