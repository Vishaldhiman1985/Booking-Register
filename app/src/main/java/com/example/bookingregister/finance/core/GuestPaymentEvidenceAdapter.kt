package com.example.bookingregister.finance.core

import com.example.bookingregister.data.SyncState
import com.example.bookingregister.data.entities.BookingEntity
import com.example.bookingregister.data.entities.BookingPaymentEntity
import com.example.bookingregister.data.entities.BookingPaymentType
import com.example.bookingregister.data.entities.ManagedPropertyEntity

internal data class StoredPaymentAllocation(
    val stay: InrMoney, val food: InrMoney, val service: InrMoney,
    val damage: InrMoney, val unapplied: InrMoney
) {
    fun total() = InrMoney.sum(listOf(stay, food, service, damage, unapplied))
}
/** Mirrors persisted server header/allocation fields; never reconstructed from a note or ID prefix. */
internal data class OtaHeaderEvidence(
    val hotelId: String, val propertyId: String, val id: String, val sourceId: String,
    val totalAmount: Double, val bookingCount: Int, val settlementMillis: Long, val status: String
)
internal data class OtaAllocationEvidence(
    val hotelId: String, val propertyId: String, val id: String, val settlementId: String,
    val sourceId: String, val bookingId: String, val paymentId: String, val amount: Double
)
internal data class PaymentEvidenceSnapshot(
    val properties: List<ManagedPropertyEntity>, val bookings: List<BookingEntity>,
    val payments: List<BookingPaymentEntity>, val settlements: List<OtaHeaderEvidence> = emptyList(),
    val settlementAllocations: List<OtaAllocationEvidence> = emptyList()
)

/** Full-history synthetic snapshot; cancelled booking does not erase recorded payment history. */
internal object GuestPaymentEvidenceAdapter {
    private val measures = setOf(EvidenceMeasure.RECORDED_RECEIPT, EvidenceMeasure.RECORDED_REFUND,
        EvidenceMeasure.CORRECTION, EvidenceMeasure.INITIAL_PAID_SEED, EvidenceMeasure.UNRESOLVED_PAYMENT,
        EvidenceMeasure.EXPECTED_OTA_PAYOUT, EvidenceMeasure.OTA_SETTLEMENT_RECEIPT)
    fun project(raw: PaymentEvidenceSnapshot, scope: RoomRevenueReadScope,
                coverage: RoomRevenueCoverage): SourceProjection {
        scope.validate()
        val issues = mutableSetOf<SourceIssue>()
        val output = mutableListOf<SourceObservation>()
        fun reject(issue: SourceIssue) = SourceProjection(emptyList(), setOf(issue), measures)
        if (raw.properties.any { it.hotelRemoteId != scope.hotelId } ||
            raw.bookings.any { it.hotelRemoteId != scope.hotelId } ||
            raw.payments.any { it.hotelRemoteId != scope.hotelId } ||
            raw.settlements.any { it.hotelId != scope.hotelId } ||
            raw.settlementAllocations.any { it.hotelId != scope.hotelId }) return reject(SourceIssue.FOREIGN_SCOPE)
        if (!unique(raw.properties.map { it.remoteId }) || !unique(raw.bookings.map { it.remoteId }) ||
            !unique(raw.payments.map { it.remoteId }) || !unique(raw.settlements.map { it.id }) ||
            !unique(raw.settlementAllocations.map { it.id }) ||
            !unique(raw.settlementAllocations.map { it.paymentId })) return reject(SourceIssue.DUPLICATE_ID)
        if (!coverage.complete || !coverage.freshServerEvidence) issues += SourceIssue.INCOMPLETE_EVIDENCE
        val properties = raw.properties.filterNot { it.isDeleted }.associateBy { it.remoteId }
        val bookings = raw.bookings.associateBy { it.remoteId }
        val payments = raw.payments.associateBy { it.remoteId }
        val byOriginal = raw.payments.filterNot { it.isDeleted }.groupBy { it.originalPaymentRemoteId }
        val groupedAlloc = raw.settlementAllocations.groupBy { it.settlementId }
        val claimedPayments = raw.settlementAllocations.map { it.paymentId }.toSet()
        val consumed = mutableSetOf<String>()
        fun inPeriod(date: Long) = date >= scope.startMillis && date < scope.endMillis
        fun scopeFor(booking: BookingEntity?): FinancialScope? {
            if (booking == null) { issues += SourceIssue.MISSING_LINK; return null }
            val property = booking.propertyRemoteId
            if (property == null || property !in properties) { issues += SourceIssue.SCOPE_CONFLICT; return null }
            if (property !in scope.requestedProperties) return null
            return FinancialScope(scope.hotelId, property)
        }
        scope.requestedProperties.forEach {
            if (it !in properties) issues += SourceIssue.SCOPE_CONFLICT
            else if (properties.getValue(it).syncState != SyncState.SYNCED) issues += SourceIssue.UNCONFIRMED_SOURCE
        }
        for (header in raw.settlements.filter { inPeriod(it.settlementMillis) }) {
            if (header.propertyId !in scope.requestedProperties) {
                if (header.propertyId !in properties) issues += SourceIssue.SCOPE_CONFLICT
                continue
            }
            val links = groupedAlloc[header.id].orEmpty()
            val total = exactLegacyAmount(header.totalAmount)
            if (!validSourceId(header.id) || !validSourceId(header.sourceId) || header.status != "CONFIRMED" ||
                header.propertyId !in properties || total == null || total == InrMoney.ZERO ||
                links.isEmpty() || links.size != header.bookingCount ||
                !unique(links.map { it.bookingId })) {
                issues += SourceIssue.UNSUPPORTED_PROVENANCE; continue
            }
            val matched = mutableListOf<BookingPaymentEntity>()
            var valid = true
            for (link in links) {
                val payment = payments[link.paymentId]
                val booking = bookings[link.bookingId]
                val amount = exactLegacyAmount(link.amount)
                if (link.propertyId != header.propertyId || link.sourceId != header.sourceId ||
                    booking == null || booking.propertyRemoteId != header.propertyId || booking.sourceRemoteId != header.sourceId ||
                    payment == null || payment.isDeleted || payment.bookingRemoteId != link.bookingId ||
                    payment.paymentType != BookingPaymentType.PAYMENT || payment.method != "OTA_SETTLEMENT" ||
                    payment.paymentMillis != header.settlementMillis || payment.originalPaymentRemoteId != null ||
                    !validSourceId(link.id) || !validSourceId(payment.remoteId, payment.revision) ||
                    amount == null || amount == InrMoney.ZERO || amount != exactLegacyAmount(payment.amount) ||
                    allocation(payment)?.let { it.stay == amount && safeTotal(it) == amount } != true) {
                    valid = false
                } else matched += payment
            }
            val sum = try { InrMoney.sum(matched.map { requireNotNull(exactLegacyAmount(it.amount)) }) }
                catch (_: IllegalArgumentException) { null } catch (_: ArithmeticException) { null }
            if (!valid || sum != total || matched.any { it.remoteId in consumed }) {
                issues += SourceIssue.INVALID_ALLOCATION; continue
            }
            consumed.addAll(matched.map { it.remoteId })
            val states = matched.flatMap { listOf(it.syncState, bookings.getValue(it.bookingRemoteId).syncState) } +
                properties.getValue(header.propertyId).syncState
            val evidence = sourceEvidence(coverage, *states.toTypedArray())
            if (evidence != FinancialEvidence.CONFIRMED) issues += SourceIssue.UNCONFIRMED_SOURCE
            output += SourceObservation(FinancialScope(scope.hotelId, header.propertyId),
                SourceRef("otaSettlement", header.id, 0), EvidenceMeasure.OTA_SETTLEMENT_RECEIPT,
                header.settlementMillis, SourceAmounts(total), evidence,
                matched.map { SourceRef("bookingPayment", it.remoteId, it.revision) })
        }

        for (payment in raw.payments.filter { inPeriod(it.paymentMillis) }) {
            val booking = bookings[payment.bookingRemoteId]
            val s = scopeFor(booking) ?: continue
            if (payment.isDeleted) {
                if (payment.syncState != SyncState.SYNCED) issues += SourceIssue.UNCONFIRMED_SOURCE
                continue
            }
            if (!validSourceId(payment.remoteId, payment.revision)) { issues += SourceIssue.UNSUPPORTED_PROVENANCE; continue }
            if (payment.remoteId in consumed) continue
            val amount = exactLegacyAmount(payment.amount)
            val allocations = allocation(payment)
            if (amount == null || amount == InrMoney.ZERO || allocations == null) {
                issues += SourceIssue.INVALID_AMOUNT; continue
            }
            val allocated = try { allocations.total() } catch (_: IllegalArgumentException) { null }
                catch (_: ArithmeticException) { null }
            if (allocated != amount) {
                // No legacy allocation fallback in this evidence bridge; keep receipt unresolved.
                issues += SourceIssue.INVALID_ALLOCATION
            }
            val original = payment.originalPaymentRemoteId?.let { payments[it] }
            val reversal = payment.paymentType in setOf(BookingPaymentType.REFUND, BookingPaymentType.ADJUSTMENT)
            val originalKind = original?.paymentType in setOf(BookingPaymentType.PAYMENT, BookingPaymentType.ADVANCE)
            val reversalValid = if (reversal) {
                val reversed = try {
                    InrMoney.sum(byOriginal[payment.originalPaymentRemoteId].orEmpty()
                        .filter { it.paymentType in setOf(BookingPaymentType.REFUND, BookingPaymentType.ADJUSTMENT) }
                        .map { requireNotNull(exactLegacyAmount(it.amount)) })
                } catch (_: IllegalArgumentException) { null } catch (_: ArithmeticException) { null }
                original != null && !original.isDeleted && originalKind &&
                    original.bookingRemoteId == payment.bookingRemoteId && original.paymentMillis <= payment.paymentMillis &&
                    validSourceId(original.remoteId, original.revision) &&
                    reversed != null && exactLegacyAmount(original.amount)?.let { reversed <= it } == true
            } else payment.originalPaymentRemoteId == null
            if (!reversalValid) issues += SourceIssue.INVALID_REVERSAL
            val seed = payment.remoteId == "${payment.bookingRemoteId}_payment_initial_paid"
            val measure = when {
                payment.remoteId in claimedPayments || payment.method == "OTA_SETTLEMENT" -> {
                    issues += SourceIssue.MISSING_LINK; EvidenceMeasure.UNRESOLVED_PAYMENT
                }
                seed -> EvidenceMeasure.INITIAL_PAID_SEED
                payment.paymentType == BookingPaymentType.REFUND -> EvidenceMeasure.RECORDED_REFUND
                payment.paymentType == BookingPaymentType.ADJUSTMENT -> EvidenceMeasure.CORRECTION
                payment.paymentType in setOf(BookingPaymentType.PAYMENT, BookingPaymentType.ADVANCE) -> EvidenceMeasure.RECORDED_RECEIPT
                else -> { issues += SourceIssue.INVALID_LIFECYCLE; EvidenceMeasure.UNRESOLVED_PAYMENT }
            }
            val evidence = if (!reversalValid || allocated != amount || measure == EvidenceMeasure.UNRESOLVED_PAYMENT)
                FinancialEvidence.INCONSISTENT
            else sourceEvidence(coverage, payment.syncState, requireNotNull(booking).syncState,
                properties.getValue(s.propertyId).syncState, original?.syncState ?: SyncState.SYNCED)
            if (evidence != FinancialEvidence.CONFIRMED) issues += SourceIssue.UNCONFIRMED_SOURCE
            output += SourceObservation(s, SourceRef("bookingPayment", payment.remoteId, payment.revision),
                measure, payment.paymentMillis, SourceAmounts(amount), evidence,
                if (original != null && reversalValid) listOf(SourceRef("bookingPayment", original.remoteId, original.revision))
                else emptyList(), allocations)
        }
        val paymentBookingIds = raw.payments.filterNot { it.isDeleted }.map { it.bookingRemoteId }.toSet()
        if (raw.bookings.any { !it.isDeleted && it.propertyRemoteId in scope.requestedProperties &&
                it.checkInMillis < scope.endMillis && it.checkOutMillis > scope.startMillis &&
                it.paid > 0.0 && it.remoteId !in paymentBookingIds }) issues += SourceIssue.INCOMPLETE_EVIDENCE
        // Expected payout is a booking snapshot, not a period cash event. Do not use paid cache.
        // It is emitted only for bookings whose check-in is in the requested interval; this is
        // a source-date observation, NOT an approved revenue recognition basis.
        for (booking in raw.bookings.filter { inPeriod(it.checkInMillis) && it.sourceType == "OTA" && !it.isDeleted }) {
            val s = scopeFor(booking) ?: continue
            val amount = exactLegacyAmount(booking.expectedPayout)
            if (amount == null || !validSourceId(booking.remoteId, booking.revision)) {
                issues += SourceIssue.INVALID_AMOUNT; continue
            }
            val evidence = sourceEvidence(coverage, booking.syncState, properties.getValue(s.propertyId).syncState)
            if (evidence != FinancialEvidence.CONFIRMED) issues += SourceIssue.UNCONFIRMED_SOURCE
            output += SourceObservation(s, SourceRef("bookingExpectedPayout", booking.remoteId, booking.revision),
                EvidenceMeasure.EXPECTED_OTA_PAYOUT, booking.checkInMillis, SourceAmounts(amount), evidence)
        }
        return SourceProjection(output.toList(), issues.toSet(), measures)
    }

    private fun safeTotal(allocation: StoredPaymentAllocation): InrMoney? = try { allocation.total() }
        catch (_: IllegalArgumentException) { null } catch (_: ArithmeticException) { null }

    private fun allocation(p: BookingPaymentEntity): StoredPaymentAllocation? {
        val parts = listOf(p.allocatedStayAmount, p.allocatedFoodAmount, p.allocatedServiceAmount,
            p.allocatedDamageAmount, p.unappliedAmount).map { exactLegacyAmount(it) ?: return null }
        return StoredPaymentAllocation(parts[0], parts[1], parts[2], parts[3], parts[4])
    }
}
