package com.example.bookingregister.finance.dev

import java.math.BigDecimal
import java.math.RoundingMode

/** Finance DEV only. Stable PO bill identity and eligibility rules (no payments or stock writes). */
internal object FinancePoAutoBillPolicy {
    fun billId(orderId: String): String {
        require(orderId.isNotBlank()) { "Purchase Order ID required" }
        return "po:$orderId"
    }

    fun shouldImport(orderId: String, orderStatus: String, physicallyClosed: Boolean,
                     finalInvoiceAmount: Double?, legacyIds: Set<String>,
                     manuallyLinkedIds: Set<String>): Boolean =
        orderId.isNotBlank() && orderStatus == "PLACED" && physicallyClosed &&
            finalInvoiceAmount != null && finalInvoiceAmount.isFinite() &&
            finalInvoiceAmount > 0.0 && orderId !in legacyIds && orderId !in manuallyLinkedIds

    fun amountInPaise(amount: Double): Long {
        require(amount.isFinite() && amount > 0.0) { "Verified invoice amount must be positive" }
        return BigDecimal.valueOf(amount).movePointRight(2)
            .setScale(0, RoundingMode.HALF_UP).longValueExact()
    }

    fun ledgerDateMillis(physicalClosureMillis: Long, laterInvoiceMillis: Long?): Long {
        val millis = laterInvoiceMillis ?: physicalClosureMillis
        require(millis > 0L) { "Verified invoice date missing" }
        return millis
    }
}