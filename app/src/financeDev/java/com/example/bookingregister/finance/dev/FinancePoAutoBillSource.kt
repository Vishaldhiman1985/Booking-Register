package com.example.bookingregister.finance.dev

import android.content.Context
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** One-time upgrade guard. Earlier completed POs are NOT back-posted into new vendor liabilities. */
internal class FinancePoAutoBillActivationStore(private val context: Context) {
    private val preferences = context.getSharedPreferences(
        "finance_dev_po_auto_bill_activation_v1", Context.MODE_PRIVATE)

    fun activate() {
        if (isActivated()) return
        val closures = HotelPurchaseSimpleClosureStore(context)
        val oldCompletedIds = HotelPurchaseOrderStore(context).all().filter { order ->
            val record = closures.get(order.id)
            record.closed && record.finalAmount != null
        }.map { it.id }.toSet()
        check(preferences.edit()
            .putStringSet("legacyCompletedIds", oldCompletedIds)
            .putBoolean("activated", true)
            .commit()) { "Unable to secure old Purchase Order billing baseline" }
    }

    fun isActivated(): Boolean = preferences.getBoolean("activated", false)

    fun legacyIds(): Set<String> =
        preferences.getStringSet("legacyCompletedIds", emptySet())?.toSet().orEmpty()
}

/** An unambiguous link between one verified PO and one existing FinanceActivityStore bill. */
internal data class FinancePoAutoBillCandidate(
    val billId: String,
    val title: String,
    val vendorId: String,
    val vendor: String,
    val invoiceRecordedDate: String,
    val period: String,
    val amountPaise: Long,
    val department: String = "Unassigned"
)

internal class FinancePoAutoBillSource(private val context: Context) {
    fun eligibleBills(): List<FinancePoAutoBillCandidate> {
        val activation = FinancePoAutoBillActivationStore(context)
        // Never import old orders before the first-run exclusion snapshot is secured.
        if (!activation.isActivated()) return emptyList()
        val legacy = activation.legacyIds()
        val existingManualLinks = FinanceExpenseStockLinkStore(context).all()
            .filter { it.state == FinanceExpenseStockPolicy.LINKED_PO }
            .mapNotNull { it.poOrderId }.toSet()
        val closures = HotelPurchaseSimpleClosureStore(context)
        return HotelPurchaseOrderStore(context).all().mapNotNull { order ->
            val closure = closures.get(order.id)
            val amount = closure.finalAmount
            if (!FinancePoAutoBillPolicy.shouldImport(order.id, order.status, closure.closed,
                    amount, legacy, existingManualLinks)) return@mapNotNull null
            val actual = requireNotNull(amount)
            val lateInvoiceMillis = closure.updates.lastOrNull {
                it.note == "FINAL_INVOICE_RECEIVED"
            }?.atMillis
            val date = Instant.ofEpochMilli(FinancePoAutoBillPolicy.ledgerDateMillis(
                closure.closedAtMillis, lateInvoiceMillis
            )).atZone(ZoneId.systemDefault()).toLocalDate()
            FinancePoAutoBillCandidate(
                billId = FinancePoAutoBillPolicy.billId(order.id),
                title = "Purchase Order · ${order.id.take(8)}",
                vendorId = order.vendorId,
                vendor = order.vendorName,
                invoiceRecordedDate = date.toString(),
                period = YearMonth.from(date).toString(),
                amountPaise = FinancePoAutoBillPolicy.amountInPaise(actual),
                department = order.department
            )
        }
    }
}