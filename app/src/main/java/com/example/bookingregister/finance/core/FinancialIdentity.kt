package com.example.bookingregister.finance.core

import java.time.LocalDate

/** Equality of scope is not authorization. Only a verified repository may supply real scopes. */
internal data class FinancialScope(val organizationId: String, val propertyId: String) {
    init {
        requireId(organizationId)
        requireId(propertyId)
    }
}

internal enum class FinancialSource {
    DIRECT_EXPENSE, PURCHASE_INVOICE, RECURRING_BILL, PAYROLL,
    PAYMENT, ADVANCE, STOCK, CORRECTION
}

/** Source identity is structured, never inferred from labels, vendor names or notes. */
internal data class FinancialEventId(
    val scope: FinancialScope,
    val source: FinancialSource,
    val sourceId: String,
    val eventId: String
) {
    init {
        requireId(sourceId)
        requireId(eventId)
    }
}

internal fun requireId(value: String) {
    require(value.isNotBlank() && value == value.trim() && value.length <= 200) {
        "Invalid financial identity"
    }
}

/** Input evidence, not a server authorization token. */
internal enum class FinancialEvidence { CONFIRMED, PENDING, MISSING, INCONSISTENT }

internal data class AmountEvidence(val amount: InrMoney?, val status: FinancialEvidence) {
    init {
        require(status != FinancialEvidence.CONFIRMED || amount != null)
    }
}

internal object FinancialReconciliation {
    /**
     * Zero is valid only when the caller has independently established complete coverage.
     * Pending/missing/inconsistent facts cannot be included in a confirmed total.
     */
    fun confirmedTotal(
        coverageComplete: Boolean,
        facts: List<AmountEvidence>
    ): InrMoney? {
        if (!coverageComplete || facts.any { it.status != FinancialEvidence.CONFIRMED }) return null
        return InrMoney.sum(facts.map { requireNotNull(it.amount) })
    }
}

/** Dates are explicit; no system-clock inference or implicit fiscal-period rule. */
internal data class FinancialDates(
    val eventDate: LocalDate,
    val postingDate: LocalDate,
    val recognitionDate: LocalDate
)
