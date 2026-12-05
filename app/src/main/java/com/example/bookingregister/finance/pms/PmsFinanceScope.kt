package com.example.bookingregister.finance.pms

import com.example.bookingregister.account.domain.AccountPermission
import com.example.bookingregister.account.domain.BackendAccess
import com.example.bookingregister.account.domain.MemberRole
import com.example.bookingregister.booking.domain.BookingPropertyPolicy
import com.example.bookingregister.common.domain.DateRange
import com.example.bookingregister.data.entities.ManagedPropertyEntity
import com.example.bookingregister.reporting.property.PropertyReportRawData
import com.example.bookingregister.reporting.property.PropertyReportScope

/** Finance uses the same organization and property identity as Booking Register.
 * Never use a property name, device ID or email as a storage key. */
internal data class PmsFinanceProperty(val key: String, val label: String, val remoteId: String?) {
    fun reportScope(hotelId: String, range: DateRange) =
        PropertyReportScope(hotelId, remoteId, false, range.startMillis, range.endMillis)
}

internal object PmsFinanceScope {
    val legacyKey = BookingPropertyPolicy.propertyKey(null)

    fun canAccess(access: BackendAccess, hotelId: String, now: Long = System.currentTimeMillis()) =
        hotelId.isNotBlank() && access.allowed && access.hotelId == hotelId &&
            access.accessUntilMillis > now &&
            access.role in setOf(MemberRole.OWNER, MemberRole.MANAGER) &&
            AccountPermission.VIEW_REPORTS in access.permissions

    fun properties(hotelId: String, hotelName: String, raw: PropertyReportRawData): List<PmsFinanceProperty> {
        val hasLegacy = raw.rooms.any { !it.isDeleted && it.propertyRemoteId.isNullOrBlank() } ||
            raw.bookings.any { !it.isDeleted && it.propertyRemoteId.isNullOrBlank() } ||
            raw.financialLines.any { !it.isDeleted && it.propertyRemoteId.isNullOrBlank() }
        return properties(hotelId, hotelName, raw.properties, hasLegacy)
    }

    fun properties(hotelId: String, hotelName: String, managedProperties: List<ManagedPropertyEntity>,
                   hasLegacy: Boolean): List<PmsFinanceProperty> {
        val active = managedProperties.filter {
            it.hotelRemoteId == hotelId && !it.isDeleted &&
                it.remoteId.isNotBlank() && it.remoteId != legacyKey && '/' !in it.remoteId
        }.sortedWith(compareBy({ it.sortOrder }, { it.propertyName.lowercase() }))
            .map { PmsFinanceProperty(it.remoteId, it.propertyName, it.remoteId) }
        // With named properties, unassigned booking records must not be silently
        // treated as belonging to one of them. When there are no named properties,
        // the original Booking Register hotel is the single property.
        return if (active.isEmpty()) {
            // Do not fall back to main if a property list was present but invalid.
            if (managedProperties.isNotEmpty()) emptyList()
            else listOf(PmsFinanceProperty(legacyKey, hotelName.ifBlank { "Main property" }, null))
        } else if (hasLegacy) {
            active + PmsFinanceProperty(legacyKey, "Legacy / Unassigned", null)
        } else active
    }
}
