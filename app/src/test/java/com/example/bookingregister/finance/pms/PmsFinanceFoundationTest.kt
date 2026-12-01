package com.example.bookingregister.finance.pms

import com.example.bookingregister.account.domain.AccountPermission
import com.example.bookingregister.account.domain.BackendAccess
import com.example.bookingregister.account.domain.MemberRole
import com.example.bookingregister.booking.domain.BookingStatus
import com.example.bookingregister.common.domain.DateRange
import com.example.bookingregister.data.entities.BookingEntity
import com.example.bookingregister.data.entities.BookingFinancialLineEntity
import com.example.bookingregister.data.entities.ManagedPropertyEntity
import com.example.bookingregister.data.entities.RoomEntity
import com.example.bookingregister.reporting.property.PropertyReportRawData
import com.example.bookingregister.reporting.property.PropertyReportBuilder
import com.example.bookingregister.reporting.property.PropertyRevenueReportEngine
import com.example.bookingregister.reporting.property.PropertyOccupancyReportBuilder
import org.junit.Assert.*
import org.junit.Test

class PmsFinanceFoundationTest {
    private val hotel = "hotel"
    private val day = 86_400_000L
    private fun property(id: String, name: String = id, deleted: Boolean = false, owner: String = hotel) =
        ManagedPropertyEntity(remoteId = id, hotelRemoteId = owner, propertyName = name, isDeleted = deleted)
    private fun room(id: String, propertyId: String?) = RoomEntity(
        remoteId = id, hotelRemoteId = hotel, propertyRemoteId = propertyId, roomName = id
    )
    private fun raw(properties: List<ManagedPropertyEntity> = emptyList(), rooms: List<RoomEntity> = emptyList()) =
        PropertyReportRawData(properties, rooms, emptyList(), emptyList(), emptyList())
    private fun access(role: String, account: String = hotel, allowed: Boolean = true, expires: Long = 1000L) =
        BackendAccess(allowed, account, role, setOf(AccountPermission.VIEW_REPORTS), "ACTIVE", null, expires)

    @Test fun requiresVerifiedAccountRolePermissionAndUnexpiredAccess() {
        assertTrue(PmsFinanceScope.canAccess(access(MemberRole.OWNER), hotel, 100))
        assertTrue(PmsFinanceScope.canAccess(access(MemberRole.MANAGER), hotel, 100))
        assertFalse(PmsFinanceScope.canAccess(access(MemberRole.STAFF), hotel, 100))
        assertFalse(PmsFinanceScope.canAccess(access(MemberRole.OWNER, "other"), hotel, 100))
        assertFalse(PmsFinanceScope.canAccess(access(MemberRole.OWNER, allowed = false), hotel, 100))
        assertFalse(PmsFinanceScope.canAccess(access(MemberRole.OWNER, expires = 100), hotel, 100))
        assertFalse(PmsFinanceScope.canAccess(access(MemberRole.MANAGER).copy(permissions = emptySet()), hotel, 100))
    }

    @Test fun usesStablePropertyIdsAndNeverAssignsLegacyToNamedProperty() {
        val properties = listOf(property("a", "A"), property("b", "B"), property("deleted", deleted = true),
            property("foreign", owner = "other"))
        val first = PmsFinanceScope.properties(hotel, "Hotel", raw(properties, listOf(room("legacy", null))))
        assertEquals(listOf("a", "b", PmsFinanceScope.legacyKey), first.map { it.key })
        assertEquals("Legacy / Unassigned", first.last().label)
        assertNull(first.last().remoteId)
        val renamed = PmsFinanceScope.properties(hotel, "Hotel", raw(listOf(property("a", "Renamed"))))
        assertEquals("a", renamed.single().key)
        assertEquals("Renamed", renamed.single().label)
        assertEquals(PmsFinanceScope.legacyKey, PmsFinanceScope.properties(hotel, "Hotel", raw()).single().key)
        assertTrue(PmsFinanceScope.properties(hotel, "Hotel", raw(listOf(property("foreign", owner = "other")))).isEmpty())
    }

    @Test fun alignsRevenueAndOccupancyWithExistingReportsForExactSamePeriod() {
        val a = PmsFinanceProperty("a", "Hotel A", "a")
        val b = PmsFinanceProperty("b", "Hotel B", "b")
        val range = DateRange(0L, 5 * day)
        fun booking(id: String, p: String) = BookingEntity(
            remoteId = id, bookingUuid = id, hotelRemoteId = hotel, propertyRemoteId = p,
            guestName = "Guest", checkInMillis = day, checkOutMillis = 3 * day,
            roomRemoteIds = listOf("room-" + p), bookingStatus = BookingStatus.RESERVED
        )
        fun line(id: String, p: String, amount: Double) = BookingFinancialLineEntity(
            remoteId = "line-" + id, hotelRemoteId = hotel, bookingRemoteId = id,
            roomRemoteId = "room-" + p, propertyRemoteId = p, businessDateMillis = day,
            grossAmount = amount + 100, taxableAmount = amount, gstAmount = 100.0, cgstAmount = 50.0, sgstAmount = 50.0
        )
        val data = raw(listOf(property("a"), property("b")), listOf(room("room-a","a"),room("room-b","b")))
            .copy(bookings = listOf(booking("ba","a"),booking("bb","b")),
                financialLines = listOf(line("ba","a",1000.0),line("bb","b",5000.0)))
        val first = PmsFinanceBookingFacts.read(data, hotel, a, range)
        val second = PmsFinanceBookingFacts.read(data, hotel, b, range)
        val refScope = a.reportScope(hotel, range)
        val reference = PropertyRevenueReportEngine().build(data, refScope)
        val occupancy = PropertyOccupancyReportBuilder().build(PropertyReportBuilder().scope(data,refScope),range)
        assertEquals(1000.0, first.roomRevenue, 0.001)
        assertEquals(5000.0, second.roomRevenue, 0.001)
        assertEquals(reference.roomRevenueExGst, first.roomRevenue, 0.001)
        assertEquals(reference.gstCollected, first.gst, 0.001)
        assertEquals(occupancy.occupiedRoomNights, first.roomNights)
        assertEquals(occupancy.availableRoomNights, first.availableNights)
        assertNull(PmsFinanceBookingFacts.read(raw(),hotel,a,range).occupancyPercent)
    }
}
