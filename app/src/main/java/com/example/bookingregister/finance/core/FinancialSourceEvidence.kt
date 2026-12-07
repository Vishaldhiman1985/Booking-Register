package com.example.bookingregister.finance.core

import com.example.bookingregister.data.SyncState
import java.math.BigDecimal
import java.time.LocalDate

/** Distinct measures must never be added across kinds to construct a P&L or cash total. */
internal enum class EvidenceMeasure {
    RECORDED_RECEIPT, RECORDED_REFUND, CORRECTION, INITIAL_PAID_SEED,
    UNRESOLVED_PAYMENT, EXPECTED_OTA_PAYOUT, OTA_SETTLEMENT_RECEIPT,
    ISSUED_FOOD_COMPONENT, ISSUED_SERVICE_COMPONENT, ISSUED_DAMAGE_COMPONENT,
    ROOM_INVOICE_REPRESENTATION, STORED_SERVICE_CHARGE, STORED_DAMAGE_CHARGE, STORED_DISCOUNT
}
internal enum class SourceIssue {
    FOREIGN_SCOPE, DUPLICATE_ID, MISSING_LINK, SCOPE_CONFLICT, INVALID_AMOUNT,
    INVALID_LIFECYCLE, INVALID_ALLOCATION, INVALID_REVERSAL, INCOMPLETE_EVIDENCE,
    UNCONFIRMED_SOURCE, UNSUPPORTED_PROVENANCE, OUT_OF_RANGE
}
internal data class SourceRef(val kind: String, val id: String, val revision: Long) {
    init { requireId(kind); requireId(id); require(revision >= 0) }
}
internal data class SourceAmounts(val gross: InrMoney, val taxable: InrMoney? = null,
                                  val tax: InrMoney? = null)
internal data class SourceObservation(
    val scope: FinancialScope, val source: SourceRef, val measure: EvidenceMeasure,
    val sourceMillis: Long, val amounts: SourceAmounts,
    val evidence: FinancialEvidence, val linkedSources: List<SourceRef> = emptyList(),
    val allocation: StoredPaymentAllocation? = null
)
internal data class SourceProjection(val observations: List<SourceObservation>, val issues: Set<SourceIssue>,
                                     val supportedMeasures: Set<EvidenceMeasure>) {
    /** Only homogeneous measures, with explicit coverage, can produce a confirmed total. */
    fun total(measure: EvidenceMeasure, coverage: RoomRevenueCoverage): InrMoney? {
        if (issues.isNotEmpty() || measure !in supportedMeasures || measure in setOf(EvidenceMeasure.UNRESOLVED_PAYMENT,
                EvidenceMeasure.ROOM_INVOICE_REPRESENTATION)) return null
        // Revision describes a version of the same record, not another financial fact.
        if (!unique(observations.map { Triple(it.scope.organizationId, it.source.kind, it.source.id) })) return null
        val selected = observations.filter { it.measure == measure }
        return try {
            FinancialReconciliation.confirmedTotal(coverage.complete && coverage.freshServerEvidence,
                selected.map { AmountEvidence(it.amounts.gross, it.evidence) })
        } catch (_: IllegalArgumentException) { null } catch (_: ArithmeticException) { null }
    }
}
internal fun exactLegacyAmount(value: Double): InrMoney? = try {
    require(value.isFinite() && value >= 0)
    InrMoney(BigDecimal.valueOf(value).movePointRight(2).longValueExact())
} catch (_: ArithmeticException) { null } catch (_: IllegalArgumentException) { null }

internal fun sourceEvidence(coverage: RoomRevenueCoverage, vararg states: String): FinancialEvidence =
    when {
        states.any { it == SyncState.PENDING } -> FinancialEvidence.PENDING
        states.any { it != SyncState.SYNCED } -> FinancialEvidence.INCONSISTENT
        !coverage.complete || !coverage.freshServerEvidence -> FinancialEvidence.MISSING
        else -> FinancialEvidence.CONFIRMED
    }
internal fun validSourceId(id: String, revision: Long = 0): Boolean = try {
    requireId(id); revision >= 0
} catch (_: IllegalArgumentException) { false }
internal fun <T> unique(keys: List<T>) = keys.size == keys.toSet().size

/** Future repository boundary. No implementation, authorization claim or IO in Step 2D. */
internal data class FinancialReadRequest(
    val scope: RoomRevenueReadScope,
    val maxRecords: Int,
    val asOfMillis: Long
) {
    init {
        scope.validate()
        require(maxRecords in 1..10_000) // bounded page, not a limit on report history
        require(asOfMillis >= scope.endMillis)
    }
}
internal data class SourceDateFacts(
    val serviceDate: LocalDate? = null,
    val billDate: LocalDate? = null,
    val collectionDate: LocalDate? = null,
    val postingDate: LocalDate? = null,
    val recognitionDate: LocalDate? = null
)
internal data class FinancialEvidencePage(
    val request: FinancialReadRequest,
    val observations: List<SourceObservation>,
    val snapshotToken: String,
    val nextPageToken: String?,
    val coverage: RoomRevenueCoverage,
    val issues: Set<SourceIssue>
) {
    init {
        requireId(snapshotToken)
        require(observations.size <= request.maxRecords)
        require(observations.all { it.scope.organizationId == request.scope.hotelId &&
            it.scope.propertyId in request.scope.requestedProperties &&
            it.sourceMillis >= request.scope.startMillis && it.sourceMillis < request.scope.endMillis })
        require(unique(observations.map { Triple(it.scope.organizationId, it.source.kind, it.source.id) }))
        require(nextPageToken == null || !coverage.complete)
    }
}
internal interface FinancialEvidenceRepository {
    /** Must verify session, property grants, snapshot identity and coverage on real implementation. */
    suspend fun read(request: FinancialReadRequest, pageToken: String?): FinancialEvidencePage
}
