package com.example.bookingregister.finance.dev

import android.content.Context
import com.example.bookingregister.data.AppDatabase
import com.example.bookingregister.finance.integration.FinancePreviewAccess

/** Existing PMS property identity. The local Finance ledger stays the owner of its bills. */
internal data class FinanceEntryProperty(val hotelId: String, val id: String, val name: String) {
    init {
        require(hotelId.isNotBlank() && id.isNotBlank() && name.isNotBlank())
        require(hotelId != FinanceDemoDraftPolicy.HOTEL && id != FinanceDemoDraftPolicy.PROPERTY)
    }
}

internal object FinanceEntryPropertyDirectory {
    suspend fun load(context: Context, hotelId: String): List<FinanceEntryProperty> {
        check(FinancePreviewAccess.verifiedHotelId(context) == hotelId) { "Finance access changed" }
        val properties = AppDatabase.getInstance(context.applicationContext).managedPropertyDao()
            .getProperties(hotelId).filter { !it.isDeleted && it.hotelRemoteId == hotelId }
            .map { FinanceEntryProperty(hotelId, it.remoteId, it.propertyName) }
        check(FinancePreviewAccess.verifiedHotelId(context) == hotelId) { "Finance access changed" }
        return properties.distinctBy { it.id }
    }
}

/**
 * Property attribution rides on existing expense and PO source records, not on a parallel ledger.
 * V3's property-linked payable rows are protected by a different invoice workflow; we do not
 * rewrite those or weaken their payment/correction guards. Read their explicit assignment first.
 */
internal object FinanceExpensePropertyIndex {
    fun draftProperty(draft: FinanceDemoDraftBill): String? =
        draft.propertyId.takeIf { draft.environment == FinanceDemoDraftPolicy.EMBEDDED_ENVIRONMENT }

    fun build(drafts: List<FinanceDemoDraftBill>, orders: List<HotelPurchaseOrder>,
              explicit: Map<String, String> = emptyMap()): Map<String, String> = buildMap {
        drafts.forEach { row -> draftProperty(row)?.let { put("manual:${row.draftId}", it) } }
        orders.forEach { order -> order.propertyId?.let { put(FinancePoAutoBillPolicy.billId(order.id), it) } }
        putAll(explicit)
    }

    // An unassigned historical PO can be matched to an explicitly attributed manual bill.
    // A new PO assigned to another property must never be linked to that bill.
    fun canLink(draft: FinanceDemoDraftBill, order: HotelPurchaseOrder): Boolean =
        order.propertyId == null || order.propertyId == draftProperty(draft)

    fun label(id: String?, names: Map<String, String>): String =
        if (id == null) "Unassigned" else names[id] ?: "Property unavailable"
}
