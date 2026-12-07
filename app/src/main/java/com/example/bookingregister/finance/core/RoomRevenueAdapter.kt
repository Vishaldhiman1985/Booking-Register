package com.example.bookingregister.finance.core

import com.example.bookingregister.booking.domain.BookingPricingStatus
import com.example.bookingregister.booking.domain.BookingStatus
import com.example.bookingregister.data.SyncState
import com.example.bookingregister.data.entities.BookingEntity
import com.example.bookingregister.data.entities.BookingFinancialLineEntity
import com.example.bookingregister.data.entities.BookingFinancialLineSource
import com.example.bookingregister.reporting.property.PropertyReportRawData
import java.math.BigDecimal

/** Caller-provided read scope, not proof of authorization. No unrestricted 'all' scope. */
internal data class RoomRevenueReadScope(
    val hotelId: String,
    val authorizedProperties: Set<String>,
    val requestedProperties: Set<String>,
    val startMillis: Long,
    val endMillis: Long
) {
    init {
        validate()
    }

    fun validate() {
        requireId(hotelId)
        require(authorizedProperties.isNotEmpty() && requestedProperties.isNotEmpty())
        authorizedProperties.forEach(::requireId)
        requestedProperties.forEach(::requireId)
        require(authorizedProperties.containsAll(requestedProperties))
        require(endMillis > startMillis)
    }
}

/** Both assertions must come from independent evidence, not from local SYNCED flags. */
internal data class RoomRevenueCoverage(
    val complete: Boolean,
    val freshServerEvidence: Boolean
)

internal enum class RoomRevenueIssue {
    FOREIGN_ORGANIZATION, DUPLICATE_IDENTITY, UNKNOWN_PROPERTY, CONFLICTING_PROPERTY,
    MISSING_PARENT, PENDING_PRICING, UNKNOWN_BOOKING_STATUS, UNSUPPORTED_ROOM_NIGHTS,
    MISSING_OR_UNEXPECTED_ROOM_NIGHTS, INVALID_AMOUNT, INVALID_GROSS_RELATION,
    UNKNOWN_SOURCE, UNCONFIRMED_RECORD, COVERAGE_UNVERIFIED, FRESHNESS_UNVERIFIED,
    TOTAL_OUT_OF_RANGE, INVALID_IDENTITY
}

internal data class RoomNightIdentity(
    val bookingId: String,
    val roomId: String,
    val businessDateMillis: Long
)

/** All amounts are stored observations, not cash or newly posted revenue. */
internal data class StoredRoomAmounts(
    val taxable: InrMoney,
    val tax: InrMoney,
    val gross: InrMoney,
    val cgst: InrMoney,
    val sgst: InrMoney,
    val cess: InrMoney
) {
    operator fun plus(other: StoredRoomAmounts) = StoredRoomAmounts(
        taxable + other.taxable, tax + other.tax, gross + other.gross,
        cgst + other.cgst, sgst + other.sgst, cess + other.cess
    )

    companion object {
        val ZERO = InrMoney.ZERO.let { StoredRoomAmounts(it, it, it, it, it, it) }
    }
}

internal data class RoomRevenueObservation(
    val scope: FinancialScope,
    val sourceRemoteId: String,
    val night: RoomNightIdentity,
    val revision: Long,
    val source: String,
    val amounts: StoredRoomAmounts,
    val evidence: FinancialEvidence
) {
    /** Gross is not necessarily guest billing on imported OTA records. */
    val grossMayRepresentPayout: Boolean get() = source == BookingFinancialLineSource.OTA_IMPORT
}

internal data class RoomRevenueProjection(
    val observations: List<RoomRevenueObservation>,
    val observedAmounts: StoredRoomAmounts?,
    val confirmedAmounts: StoredRoomAmounts?,
    val issues: Map<RoomRevenueIssue, Int>
)

/**
 * Pure, conservative bridge over existing booking financial lines.
 * No persistence, permissions lookup, synchronization, or original-report changes.
 * The input is a full hotel snapshot, including full room-night histories.
 */
internal object RoomRevenueAdapter {
    private const val DAY_MILLIS = 86_400_000L
    private val acceptedSources = setOf(
        BookingFinancialLineSource.SIMPLE_AUTO, BookingFinancialLineSource.MANUAL,
        BookingFinancialLineSource.OTA_IMPORT, BookingFinancialLineSource.LEGACY_MIGRATION
    )
    private val acceptedStatuses = setOf(
        BookingStatus.RESERVED, BookingStatus.CHECKED_IN, BookingStatus.CHECKED_OUT,
        BookingStatus.CANCELLED
    )

    fun project(
        raw: PropertyReportRawData,
        scope: RoomRevenueReadScope,
        coverage: RoomRevenueCoverage
    ): RoomRevenueProjection {
        scope.validate()
        val issues = mutableMapOf<RoomRevenueIssue, Int>()
        fun issue(kind: RoomRevenueIssue) { issues[kind] = (issues[kind] ?: 0) + 1 }
        fun rejected(kind: RoomRevenueIssue): RoomRevenueProjection {
            issue(kind)
            return RoomRevenueProjection(emptyList(), null, null, issues.toMap())
        }
        if (!coverage.complete) issue(RoomRevenueIssue.COVERAGE_UNVERIFIED)
        if (!coverage.freshServerEvidence) issue(RoomRevenueIssue.FRESHNESS_UNVERIFIED)
        if (raw.properties.any { it.hotelRemoteId != scope.hotelId } ||
            raw.rooms.any { it.hotelRemoteId != scope.hotelId } ||
            raw.bookings.any { it.hotelRemoteId != scope.hotelId } ||
            raw.financialLines.any { it.hotelRemoteId != scope.hotelId } ||
            raw.payments.any { it.hotelRemoteId != scope.hotelId }) {
            return rejected(RoomRevenueIssue.FOREIGN_ORGANIZATION)
        }
        // Fail closed on ambiguous keys before creating maps. No foreign IDs in issues.
        if (duplicates(raw.properties.map { it.remoteId }) ||
            duplicates(raw.rooms.map { it.remoteId }) ||
            duplicates(raw.bookings.map { it.remoteId }) ||
            duplicates(raw.financialLines.map { it.remoteId }) ||
            duplicates(raw.financialLines.filterNot { it.isDeleted }.map {
                RoomNightIdentity(it.bookingRemoteId, it.roomRemoteId, it.businessDateMillis)
            })) return rejected(RoomRevenueIssue.DUPLICATE_IDENTITY)

        val properties = raw.properties.filterNot { it.isDeleted }.associateBy { it.remoteId }
        val rooms = raw.rooms.associateBy { it.remoteId }
        val bookings = raw.bookings.associateBy { it.remoteId }
        val linesByBooking = raw.financialLines.groupBy { it.bookingRemoteId }
        val requested = scope.requestedProperties
        val observations = mutableListOf<RoomRevenueObservation>()
        fun inPeriod(line: BookingFinancialLineEntity) =
            line.businessDateMillis >= scope.startMillis && line.businessDateMillis < scope.endMillis
        fun mightBelong(property: String?) = property in requested || property !in properties
        fun checkSync(state: String): Boolean {
            if (state == SyncState.SYNCED) return true
            issue(RoomRevenueIssue.UNCONFIRMED_RECORD)
            return false
        }
        requested.forEach { id ->
            val property = properties[id]
            if (property == null) issue(RoomRevenueIssue.UNKNOWN_PROPERTY)
            else checkSync(property.syncState)
        }

        // Orphan lines in the interval may affect requested coverage. Do not guess their scope.
        raw.financialLines.filter { !it.isDeleted && inPeriod(it) }.forEach { line ->
            if (line.bookingRemoteId !in bookings && mightBelong(line.propertyRemoteId)) {
                issue(RoomRevenueIssue.MISSING_PARENT)
            }
        }

        for (booking in raw.bookings) {
            val allLines = linesByBooking[booking.remoteId].orEmpty()
            val periodLines = allLines.filter(::inPeriod)
            val overlaps = booking.checkInMillis < scope.endMillis && booking.checkOutMillis > scope.startMillis
            val potentiallyRequested = (overlaps && mightBelong(booking.propertyRemoteId)) ||
                periodLines.any { mightBelong(it.propertyRemoteId) || mightBelong(booking.propertyRemoteId) }
            if (!potentiallyRequested) continue

            // Pending deletion/cancellation also affects completeness; never count as active.
            val bookingSynced = checkSync(booking.syncState)
            periodLines.filter { it.isDeleted }.forEach { checkSync(it.syncState) }
            if (booking.isDeleted || booking.bookingStatus == BookingStatus.CANCELLED) continue
            if (booking.bookingStatus !in acceptedStatuses) {
                issue(RoomRevenueIssue.UNKNOWN_BOOKING_STATUS)
                continue
            }
            val propertyId = booking.propertyRemoteId
            if (propertyId == null || propertyId !in properties) {
                issue(RoomRevenueIssue.UNKNOWN_PROPERTY)
                continue
            }
            if (propertyId !in requested) {
                // A line from a nonrequested booking must never be emitted under a requested property.
                if (periodLines.any { !it.isDeleted && mightBelong(it.propertyRemoteId) }) {
                    issue(RoomRevenueIssue.CONFLICTING_PROPERTY)
                }
                continue
            }
            if (booking.pricingStatus == BookingPricingStatus.PENDING) {
                issue(RoomRevenueIssue.PENDING_PRICING)
                continue
            }
            if (booking.pricingStatus !in setOf(BookingPricingStatus.CONFIRMED, BookingPricingStatus.COMPLIMENTARY)) {
                issue(RoomRevenueIssue.PENDING_PRICING)
                continue
            }
            val activeLines = allLines.filterNot { it.isDeleted }
            // Check the simple, fixed-room model without generating unbounded date lists.
            // Missing or unsupported history prevents confirmation, even for a partial period.
            val roomIds = booking.roomRemoteIds.toSet()
            val stayLength = try {
                Math.subtractExact(booking.checkOutMillis, booking.checkInMillis)
            } catch (_: ArithmeticException) { -1L }
            val supported = stayLength > 0 && stayLength % DAY_MILLIS == 0L &&
                roomIds.isNotEmpty() && roomIds.size == booking.roomRemoteIds.size
            if (!supported) issue(RoomRevenueIssue.UNSUPPORTED_ROOM_NIGHTS)
            else if (!completeSimpleStay(booking, activeLines, roomIds, stayLength)) {
                issue(RoomRevenueIssue.MISSING_OR_UNEXPECTED_ROOM_NIGHTS)
            }

            for (line in activeLines.filter(::inPeriod)) {
                if (line.propertyRemoteId != propertyId) {
                    issue(if (line.propertyRemoteId == null || line.propertyRemoteId !in properties)
                        RoomRevenueIssue.UNKNOWN_PROPERTY else RoomRevenueIssue.CONFLICTING_PROPERTY)
                    continue
                }
                val room = rooms[line.roomRemoteId]
                if (room == null) {
                    issue(RoomRevenueIssue.MISSING_PARENT)
                    continue
                }
                // A changed current room property is a conflict, never a historical reassignment.
                if (room.propertyRemoteId != propertyId) {
                    issue(RoomRevenueIssue.CONFLICTING_PROPERTY)
                    continue
                }
                if (!supported || !validNight(booking, line, roomIds)) {
                    issue(RoomRevenueIssue.UNSUPPORTED_ROOM_NIGHTS)
                    continue
                }
                if (line.source !in acceptedSources) {
                    issue(RoomRevenueIssue.UNKNOWN_SOURCE)
                    continue
                }
                val lineSynced = checkSync(line.syncState)
                val roomSynced = checkSync(room.syncState)
                val propertySynced = properties.getValue(propertyId).syncState == SyncState.SYNCED
                val amounts = exactAmounts(line)
                if (amounts == null) {
                    issue(RoomRevenueIssue.INVALID_AMOUNT)
                    continue
                }
                // Exact check only, with the documented OTA import exception; no rounding.
                if (line.source != BookingFinancialLineSource.OTA_IMPORT &&
                    !grossMatches(amounts)) {
                    issue(RoomRevenueIssue.INVALID_GROSS_RELATION)
                    continue
                }
                val identity = try {
                    requireId(line.remoteId)
                    requireId(line.bookingRemoteId)
                    requireId(line.roomRemoteId)
                    require(line.revision >= 0)
                    FinancialScope(scope.hotelId, propertyId)
                } catch (_: IllegalArgumentException) {
                    issue(RoomRevenueIssue.INVALID_IDENTITY)
                    continue
                }
                val evidence = when {
                    !bookingSynced || !lineSynced || !roomSynced || !propertySynced -> FinancialEvidence.PENDING
                    !coverage.complete || !coverage.freshServerEvidence -> FinancialEvidence.MISSING
                    else -> FinancialEvidence.CONFIRMED
                }
                observations.add(RoomRevenueObservation(identity, line.remoteId,
                    RoomNightIdentity(line.bookingRemoteId, line.roomRemoteId, line.businessDateMillis),
                    line.revision, line.source, amounts, evidence))
            }
        }

        val sorted = observations.sortedWith(compareBy<RoomRevenueObservation> { it.scope.propertyId }
            .thenBy { it.night.businessDateMillis }.thenBy { it.sourceRemoteId })
        val observed = try {
            if (sorted.isEmpty() && issues.isNotEmpty()) null
            else sorted.fold(StoredRoomAmounts.ZERO) { sum, fact -> sum + fact.amounts }
        } catch (_: IllegalArgumentException) {
            issue(RoomRevenueIssue.TOTAL_OUT_OF_RANGE)
            null
        } catch (_: ArithmeticException) {
            issue(RoomRevenueIssue.TOTAL_OUT_OF_RANGE)
            null
        }
        val confirmed = if (issues.isEmpty() && observed != null) {
            // The shared reconciliation policy is used only after validating scope and uniqueness.
            val taxable = FinancialReconciliation.confirmedTotal(coverage.complete && coverage.freshServerEvidence,
                sorted.map { AmountEvidence(it.amounts.taxable, it.evidence) })
            observed.takeIf { taxable == it.taxable }
        } else null
        return RoomRevenueProjection(sorted, observed, confirmed, issues.toMap())
    }

    private fun <T> duplicates(keys: List<T>): Boolean = keys.toSet().size != keys.size

    private fun validNight(booking: BookingEntity, line: BookingFinancialLineEntity, rooms: Set<String>): Boolean =
        line.roomRemoteId in rooms &&
            line.businessDateMillis >= booking.checkInMillis &&
            line.businessDateMillis < booking.checkOutMillis &&
            (line.businessDateMillis - booking.checkInMillis) % DAY_MILLIS == 0L

    private fun completeSimpleStay(
        booking: BookingEntity, lines: List<BookingFinancialLineEntity>, rooms: Set<String>, stayLength: Long
    ): Boolean {
        val expectedCount = try {
            Math.multiplyExact(stayLength / DAY_MILLIS, rooms.size.toLong())
        } catch (_: ArithmeticException) { return false }
        // Global duplicate validation plus cardinality and membership proves coverage of this grid.
        return expectedCount == lines.size.toLong() && lines.all { validNight(booking, it, rooms) }
    }

    private fun exact(value: Double): InrMoney {
        require(value.isFinite() && value >= 0.0)
        return InrMoney(BigDecimal.valueOf(value).movePointRight(2).longValueExact())
    }

    private fun exactAmounts(line: BookingFinancialLineEntity): StoredRoomAmounts? = try {
        StoredRoomAmounts(exact(line.taxableAmount), exact(line.gstAmount), exact(line.grossAmount),
            exact(line.cgstAmount), exact(line.sgstAmount), exact(line.cessAmount))
    } catch (_: ArithmeticException) { null }
      catch (_: IllegalArgumentException) { null }

    private fun grossMatches(amounts: StoredRoomAmounts): Boolean = try {
        amounts.taxable + amounts.tax == amounts.gross
    } catch (_: IllegalArgumentException) { false }
      catch (_: ArithmeticException) { false }
}
