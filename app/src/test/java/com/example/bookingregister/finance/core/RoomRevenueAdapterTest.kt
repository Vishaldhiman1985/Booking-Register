package com.example.bookingregister.finance.core

import com.example.bookingregister.booking.domain.BookingPricingStatus
import com.example.bookingregister.booking.domain.BookingStatus
import com.example.bookingregister.data.SyncState
import com.example.bookingregister.data.entities.BookingEntity
import com.example.bookingregister.data.entities.BookingFinancialLineEntity
import com.example.bookingregister.data.entities.BookingFinancialLineSource
import com.example.bookingregister.data.entities.ManagedPropertyEntity
import com.example.bookingregister.data.entities.RoomEntity
import com.example.bookingregister.reporting.property.PropertyReportBuilder
import com.example.bookingregister.reporting.property.PropertyReportRawData
import com.example.bookingregister.reporting.property.PropertyReportScope
import org.junit.Assert.*
import org.junit.Test

class RoomRevenueAdapterTest {
    private val day = 86_400_000L
    private val hotel = "synthetic-org"
    private val start = 1_800_000_000_000L
    private val full = RoomRevenueCoverage(true, true)
    private val a = booking("a")
    private val b = booking("b")
    private val scope = RoomRevenueReadScope(hotel, setOf("a", "b"), setOf("a"), start, start + day)

    private fun booking(p: String) = BookingEntity(
        remoteId = "booking-$p", bookingUuid = "uuid-$p", hotelRemoteId = hotel,
        propertyRemoteId = p, guestName = "Synthetic", checkInMillis = start,
        checkOutMillis = start + day, roomRemoteIds = listOf("room-$p"),
        roomRevenue = 999_999.0, paid = 999_999.0
    )
    private fun line(p: String, date: Long = start) = BookingFinancialLineEntity(
        remoteId = "line-$p-$date", hotelRemoteId = hotel, bookingRemoteId = "booking-$p",
        roomRemoteId = "room-$p", propertyRemoteId = p, businessDateMillis = date,
        grossAmount = 112.0, taxableAmount = 100.0, gstAmount = 12.0,
        cgstAmount = 6.0, sgstAmount = 6.0, revision = 3
    )
    private fun raw() = PropertyReportRawData(
        properties = listOf("a", "b").map { ManagedPropertyEntity(remoteId = it, hotelRemoteId = hotel, propertyName = it) },
        rooms = listOf("a", "b").map { RoomEntity(remoteId = "room-$it", hotelRemoteId = hotel, roomName = it, propertyRemoteId = it) },
        bookings = listOf(a, b), financialLines = listOf(line("a"), line("b")), payments = emptyList()
    )
    private fun project(data: PropertyReportRawData = raw(), s: RoomRevenueReadScope = scope,
                        evidence: RoomRevenueCoverage = full) = RoomRevenueAdapter.project(data, s, evidence)
    private fun assertIssue(result: RoomRevenueProjection, issue: RoomRevenueIssue) {
        assertNull(result.confirmedAmounts)
        assertTrue(result.issues.containsKey(issue))
    }

    @Test fun exactPropertyProjectionAndLegacyParity() {
        val data = raw()
        val result = project(data)
        val total = requireNotNull(result.confirmedAmounts)
        val old = PropertyReportBuilder().let { builder ->
            builder.revenueFacts(builder.scope(data, PropertyReportScope(hotel, "a", false, start, start + day)))
        }
        assertEquals(InrMoney(10_000), total.taxable)
        assertEquals(InrMoney.parse(old.roomRevenue.toString()), total.taxable)
        assertEquals(InrMoney.parse(old.grossRoomBilling.toString()), total.gross)
        assertEquals(InrMoney.parse(old.gstCollected.toString()), total.tax)
        assertEquals(InrMoney.parse(old.cgstCollected.toString()), total.cgst)
        assertEquals(InrMoney.parse(old.sgstCollected.toString()), total.sgst)
        assertEquals(InrMoney.parse(old.cessCollected.toString()), total.cess)
        assertEquals(3L, result.observations.single().revision)
        assertEquals(line("a").remoteId, result.observations.single().sourceRemoteId)
        assertTrue(result.issues.isEmpty())
    }

    @Test fun consolidatedScopeOnlyIncludesExplicitAuthorizedProperties() {
        assertEquals(InrMoney(20_000), project(s = scope.copy(requestedProperties = setOf("a", "b"))).confirmedAmounts?.taxable)
        assertEquals(setOf("a"), project(s = scope.copy(authorizedProperties = setOf("a"))).observations.map { it.scope.propertyId }.toSet())
        assertThrows(IllegalArgumentException::class.java) { scope.copy(authorizedProperties = setOf("b")) }
        assertThrows(IllegalArgumentException::class.java) { scope.copy(requestedProperties = emptySet()) }
    }

    @Test fun foreignOrganizationFailsClosed() {
        val data = raw()
        val foreign = line("b").copy(hotelRemoteId = "foreign")
        val result = project(data.copy(financialLines = listOf(line("a"), foreign)))
        assertIssue(result, RoomRevenueIssue.FOREIGN_ORGANIZATION)
        assertTrue(result.observations.isEmpty())
        assertNull(result.observedAmounts)
    }

    @Test fun duplicateRemoteIdentityAndSemanticIdentityFailClosed() {
        val data = raw()
        val first = line("a")
        for (second in listOf(first, first.copy(remoteId = "different-id"))) {
            val result = project(data.copy(financialLines = listOf(first, second, line("b"))))
            assertIssue(result, RoomRevenueIssue.DUPLICATE_IDENTITY)
            assertTrue(result.observations.isEmpty())
        }
    }

    @Test fun periodStartInclusiveEndExclusive() {
        val data = raw().copy(bookings = listOf(a.copy(checkOutMillis = start + 2 * day), b),
            financialLines = listOf(line("a"), line("a", start + day), line("b")))
        assertEquals(InrMoney(10_000), project(data).confirmedAmounts?.taxable)
        assertEquals(start, project(data).observations.single().night.businessDateMillis)
        assertEquals(start + day, project(data, scope.copy(startMillis = start + day,
            endMillis = start + 2 * day)).observations.single().night.businessDateMillis)
    }

    @Test fun deletedAndCancelledBookingsExcludedWithoutReusingCaches() {
        val data = raw()
        for (booking in listOf(a.copy(isDeleted = true), a.copy(bookingStatus = BookingStatus.CANCELLED))) {
            val result = project(data.copy(bookings = listOf(booking, b)))
            assertEquals(StoredRoomAmounts.ZERO, result.confirmedAmounts)
            assertTrue(result.observations.isEmpty())
        }
    }

    @Test fun pendingPricingNeverBecomesZeroRevenue() {
        val data = raw().copy(bookings = listOf(a.copy(pricingStatus = BookingPricingStatus.PENDING), b),
            financialLines = listOf(line("b")))
        assertIssue(project(data), RoomRevenueIssue.PENDING_PRICING)
        assertNull(project(data).observedAmounts)
    }

    @Test fun missingOrDeletedLineCannotConfirmZero() {
        val data = raw()
        for (lines in listOf(listOf(line("b")), listOf(line("a").copy(isDeleted = true), line("b")))) {
            val result = project(data.copy(financialLines = lines))
            assertIssue(result, RoomRevenueIssue.MISSING_OR_UNEXPECTED_ROOM_NIGHTS)
            assertNull(result.observedAmounts)
        }
    }

    @Test fun partialHistoryExposesOnlyObservedAmount() {
        val data = raw().copy(bookings = listOf(a.copy(checkOutMillis = start + 2 * day), b))
        val result = project(data)
        assertIssue(result, RoomRevenueIssue.MISSING_OR_UNEXPECTED_ROOM_NIGHTS)
        assertEquals(InrMoney(10_000), result.observedAmounts?.taxable)
    }

    @Test fun orphanAndConflictingPropertyAreNotEmitted() {
        val data = raw()
        assertIssue(project(data.copy(bookings = listOf(b))), RoomRevenueIssue.MISSING_PARENT)
        val conflict = project(data.copy(financialLines = listOf(line("a").copy(propertyRemoteId = "b"), line("b"))))
        assertIssue(conflict, RoomRevenueIssue.CONFLICTING_PROPERTY)
        assertTrue(conflict.observations.isEmpty())
        val otherBooking = project(data.copy(financialLines = listOf(line("a"), line("b").copy(propertyRemoteId = "a"))))
        assertIssue(otherBooking, RoomRevenueIssue.CONFLICTING_PROPERTY)
        assertEquals(setOf("a"), otherBooking.observations.map { it.scope.propertyId }.toSet())
    }

    @Test fun noImplicitLegacyMainPropertyMapping() {
        val data = raw()
        assertIssue(project(data.copy(bookings = listOf(a.copy(propertyRemoteId = null), b))), RoomRevenueIssue.UNKNOWN_PROPERTY)
        assertIssue(project(data.copy(financialLines = listOf(line("a").copy(propertyRemoteId = null), line("b")))),
            RoomRevenueIssue.UNKNOWN_PROPERTY)
        assertIssue(project(data.copy(properties = data.properties.filter { it.remoteId == "b" })),
            RoomRevenueIssue.UNKNOWN_PROPERTY)
    }

    @Test fun missingRoomAndHistoricalPropertyConflictAreFlagged() {
        val data = raw()
        assertIssue(project(data.copy(rooms = data.rooms.filter { it.remoteId != "room-a" })),
            RoomRevenueIssue.MISSING_PARENT)
        assertIssue(project(data.copy(rooms = data.rooms.map {
            if (it.remoteId == "room-a") it.copy(propertyRemoteId = "b") else it
        })), RoomRevenueIssue.CONFLICTING_PROPERTY)
    }

    @Test fun conservativeConversionRejectsInvalidLegacyValues() {
        val data = raw()
        for (bad in listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY, 0.30000000000000004, 1.001, 1e20)) {
            val result = project(data.copy(financialLines = listOf(line("a").copy(taxableAmount = bad), line("b"))))
            assertIssue(result, RoomRevenueIssue.INVALID_AMOUNT)
            assertTrue(result.observations.isEmpty())
        }
    }

    @Test fun otaStoredGrossIsNotRecalculatedOrCountedAsCash() {
        val data = raw().copy(financialLines = listOf(line("a").copy(
            source = BookingFinancialLineSource.OTA_IMPORT, grossAmount = 90.0), line("b")))
        val result = project(data)
        assertEquals(InrMoney(10_000), result.confirmedAmounts?.taxable)
        assertEquals(InrMoney(9_000), result.confirmedAmounts?.gross)
        assertTrue(result.observations.single().grossMayRepresentPayout)
        assertIssue(project(data.copy(financialLines = listOf(line("a").copy(grossAmount = 90.0), line("b")))),
            RoomRevenueIssue.INVALID_GROSS_RELATION)
    }

    @Test fun pendingFailedAndUnknownSyncPreventConfirmation() {
        val data = raw()
        for (state in listOf(SyncState.PENDING, SyncState.FAILED, "unknown")) {
            val result = project(data.copy(financialLines = listOf(line("a").copy(syncState = state), line("b"))))
            assertIssue(result, RoomRevenueIssue.UNCONFIRMED_RECORD)
            assertEquals(InrMoney(10_000), result.observedAmounts?.taxable)
        }
        assertIssue(project(data.copy(bookings = listOf(a.copy(syncState = SyncState.PENDING,
            bookingStatus = BookingStatus.CANCELLED), b))), RoomRevenueIssue.UNCONFIRMED_RECORD)
    }

    @Test fun syncedLocalRowsAreNotIndependentCoverageEvidence() {
        assertIssue(project(evidence = RoomRevenueCoverage(false, true)), RoomRevenueIssue.COVERAGE_UNVERIFIED)
        val result = project(evidence = RoomRevenueCoverage(true, false))
        assertIssue(result, RoomRevenueIssue.FRESHNESS_UNVERIFIED)
        assertEquals(InrMoney(10_000), result.observedAmounts?.taxable)
        assertEquals(FinancialEvidence.MISSING, result.observations.single().evidence)
    }

    @Test fun emptyVerifiedAndUnverifiedSnapshotsDiffer() {
        val empty = raw().copy(bookings = emptyList(), financialLines = emptyList())
        assertEquals(StoredRoomAmounts.ZERO, project(empty).confirmedAmounts)
        assertNull(project(empty, evidence = RoomRevenueCoverage(false, false)).observedAmounts)
    }

    @Test fun unsupportedRoomNightModelDoesNotInventCoverage() {
        val data = raw().copy(bookings = listOf(a.copy(checkOutMillis = start + day + 1), b))
        assertIssue(project(data), RoomRevenueIssue.UNSUPPORTED_ROOM_NIGHTS)
    }

    @Test fun aggregateSafeIntegerOverflowReturnsUnavailable() {
        val data = raw()
        val large = 50_000_000_000_000.0
        val result = project(data.copy(financialLines = listOf("a", "b").map {
            line(it).copy(taxableAmount = large, grossAmount = large, gstAmount = 0.0, cgstAmount = 0.0, sgstAmount = 0.0)
        }), scope.copy(requestedProperties = setOf("a", "b")))
        assertIssue(result, RoomRevenueIssue.TOTAL_OUT_OF_RANGE)
        assertNull(result.observedAmounts)
    }

    @Test fun unknownSourceIsNotRecognized() {
        val data = raw().copy(financialLines = listOf(line("a").copy(source = "UNKNOWN"), line("b")))
        assertIssue(project(data), RoomRevenueIssue.UNKNOWN_SOURCE)
    }
}
