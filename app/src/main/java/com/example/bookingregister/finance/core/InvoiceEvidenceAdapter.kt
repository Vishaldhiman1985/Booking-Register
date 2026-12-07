package com.example.bookingregister.finance.core

import com.example.bookingregister.data.SyncState
import com.example.bookingregister.data.entities.*

internal data class InvoiceEvidenceSnapshot(
    val properties: List<ManagedPropertyEntity>, val bookings: List<BookingEntity>,
    val orders: List<FoodOrderEntity>, val bills: List<FoodBillEntity>,
    val items: List<FoodBillItemEntity>, val charges: List<BookingAccountingChargeEntity>
)

/** Issued item amounts only; never add an invoice header, order total and the same item together. */
internal object InvoiceEvidenceAdapter {
    private val measures = setOf(EvidenceMeasure.ISSUED_FOOD_COMPONENT, EvidenceMeasure.ISSUED_SERVICE_COMPONENT,
        EvidenceMeasure.ISSUED_DAMAGE_COMPONENT, EvidenceMeasure.ROOM_INVOICE_REPRESENTATION,
        EvidenceMeasure.STORED_SERVICE_CHARGE, EvidenceMeasure.STORED_DAMAGE_CHARGE, EvidenceMeasure.STORED_DISCOUNT)
    fun project(raw: InvoiceEvidenceSnapshot, scope: RoomRevenueReadScope,
                coverage: RoomRevenueCoverage): SourceProjection {
        scope.validate()
        val issues = mutableSetOf<SourceIssue>()
        val result = mutableListOf<SourceObservation>()
        fun reject(issue: SourceIssue) = SourceProjection(emptyList(), setOf(issue), measures)
        if (raw.properties.any { it.hotelRemoteId != scope.hotelId } ||
            raw.bookings.any { it.hotelRemoteId != scope.hotelId } ||
            raw.orders.any { it.hotelRemoteId != scope.hotelId } ||
            raw.bills.any { it.hotelRemoteId != scope.hotelId } ||
            raw.items.any { it.hotelRemoteId != scope.hotelId } ||
            raw.charges.any { it.hotelRemoteId != scope.hotelId }) return reject(SourceIssue.FOREIGN_SCOPE)
        if (listOf(raw.properties.map { it.remoteId }, raw.bookings.map { it.remoteId },
                raw.orders.map { it.remoteId }, raw.bills.map { it.remoteId },
                raw.items.map { it.remoteId }, raw.charges.map { it.remoteId }).any { !unique(it) })
            return reject(SourceIssue.DUPLICATE_ID)
        if (!coverage.complete || !coverage.freshServerEvidence) issues += SourceIssue.INCOMPLETE_EVIDENCE
        val properties = raw.properties.filterNot { it.isDeleted }.associateBy { it.remoteId }
        val bookings = raw.bookings.associateBy { it.remoteId }
        val orders = raw.orders.associateBy { it.remoteId }
        val charges = raw.charges.associateBy { it.remoteId }
        val bills = raw.bills.associateBy { it.remoteId }
        val itemsByBill = raw.items.groupBy { it.billRemoteId }
        fun inPeriod(date: Long) = date >= scope.startMillis && date < scope.endMillis
        scope.requestedProperties.forEach {
            if (it !in properties) issues += SourceIssue.SCOPE_CONFLICT
            else if (properties.getValue(it).syncState != SyncState.SYNCED) issues += SourceIssue.UNCONFIRMED_SOURCE
        }
        // Check global cross-references before emitting any amount. No reliance on free-text notes.
        if (raw.items.any { !it.isDeleted && it.billRemoteId !in bills }) issues += SourceIssue.MISSING_LINK
        val activeIssuedBills = raw.bills.filter { !it.isDeleted && it.status == FoodBillStatus.ISSUED }
        val claimedOrderIds = activeIssuedBills.flatMap { bill -> orderIds(bill) }
        if (!unique(claimedOrderIds)) return reject(SourceIssue.DUPLICATE_ID)
        // Current final bill writer creates exactly one item per service/damage charge.
        // Distinct invoice-item IDs must not turn the same charge into two facts.
        val issuedBillIds = activeIssuedBills.map { it.remoteId }.toSet()
        val claimedChargeIds = raw.items.filter { !it.isDeleted && it.billRemoteId in issuedBillIds &&
            it.orderRemoteId in charges }.map { it.orderRemoteId }
        if (!unique(claimedChargeIds)) return reject(SourceIssue.DUPLICATE_ID)

        for (bill in raw.bills.filter { inPeriod(it.billMillis) }) {
            val property = bill.propertyRemoteId
            if (property == null || property !in properties) { issues += SourceIssue.SCOPE_CONFLICT; continue }
            if (property !in scope.requestedProperties) continue
            if (bill.syncState != SyncState.SYNCED) issues += SourceIssue.UNCONFIRMED_SOURCE
            if (bill.isDeleted || bill.status == FoodBillStatus.CANCELLED) continue
            if (bill.status != FoodBillStatus.ISSUED || !validSourceId(bill.remoteId, bill.revision)) {
                issues += SourceIssue.INVALID_LIFECYCLE; continue
            }
            val parent = raw.bookings.filter { bill.remoteId.startsWith("${it.remoteId}_final_bill_") }.singleOrNull()
            val folio = parent != null
            if (parent != null && (parent.propertyRemoteId != property || parent.isDeleted)) {
                issues += SourceIssue.SCOPE_CONFLICT; continue
            }
            val ids = orderIds(bill)
            val items = itemsByBill[bill.remoteId].orEmpty().filterNot { it.isDeleted }
            val headerGross = exactLegacyAmount(bill.grandTotal)
            val headerTaxable = exactLegacyAmount(bill.taxableAmount)
            val headerTax = exactLegacyAmount(bill.gstAmount)
            if (items.isEmpty() || headerGross == null || headerTaxable == null || headerTax == null) {
                issues += SourceIssue.INCOMPLETE_EVIDENCE; continue
            }
            if (ids.any { id ->
                val order = orders[id]
                order == null || order.isDeleted || order.propertyRemoteId != property ||
                    order.billRemoteId != bill.remoteId ||
                    (if (folio) order.status != FoodOrderStatus.BILLED_IN_FOLIO ||
                        order.linkedFinalBillId != bill.remoteId || order.bookingRemoteId != parent?.remoteId
                    else order.status != FoodOrderStatus.BILLED || order.linkedFinalBillId != null ||
                        order.foodBillingScope != FoodBillingScope.WALK_IN || order.bookingRemoteId != null)
            } || ids.any { id -> items.none { it.orderRemoteId == id } }) {
                issues += SourceIssue.MISSING_LINK; continue
            }
            val observations = mutableListOf<SourceObservation>()
            for (item in items) {
                if (!validSourceId(item.remoteId, item.revision)) { issues += SourceIssue.UNSUPPORTED_PROVENANCE; continue }
                val order = orders[item.orderRemoteId]
                val charge = charges[item.orderRemoteId]
                val isRoom = folio && item.orderRemoteId == parent?.remoteId &&
                    item.remoteId.startsWith("${bill.remoteId}_stay_")
                val kind = when {
                    order != null && charge != null -> null
                    order != null && order.remoteId in ids -> EvidenceMeasure.ISSUED_FOOD_COMPONENT
                    charge != null && folio && !charge.isDeleted && charge.bookingRemoteId == parent?.remoteId &&
                        charge.linkedFinalBillId == bill.remoteId &&
                        charge.chargeType == BookingAccountingChargeType.SERVICE_CHARGE -> EvidenceMeasure.ISSUED_SERVICE_COMPONENT
                    charge != null && folio && !charge.isDeleted && charge.bookingRemoteId == parent?.remoteId &&
                        charge.linkedFinalBillId == bill.remoteId &&
                        charge.chargeType == BookingAccountingChargeType.DAMAGE_CHARGE -> EvidenceMeasure.ISSUED_DAMAGE_COMPONENT
                    isRoom && order == null && charge == null -> EvidenceMeasure.ROOM_INVOICE_REPRESENTATION
                    else -> null
                }
                if (kind == null) { issues += SourceIssue.UNSUPPORTED_PROVENANCE; continue }
                val gross = exactLegacyAmount(item.lineTotal)
                val taxable = exactLegacyAmount(item.taxableAmount)
                val tax = exactLegacyAmount(item.gstAmount)
                val valid = try { gross != null && taxable != null && tax != null && taxable + tax == gross }
                    catch (_: IllegalArgumentException) { false } catch (_: ArithmeticException) { false }
                if (!valid) { issues += SourceIssue.INVALID_AMOUNT; continue }
                val linked = mutableListOf(SourceRef("foodBill", bill.remoteId, bill.revision))
                if (order != null) {
                    if (!validSourceId(order.remoteId, order.revision)) { issues += SourceIssue.UNSUPPORTED_PROVENANCE; continue }
                    linked += SourceRef("foodOrder", order.remoteId, order.revision)
                }
                if (charge != null) {
                    if (!validSourceId(charge.remoteId, charge.revision)) { issues += SourceIssue.UNSUPPORTED_PROVENANCE; continue }
                    linked += SourceRef("accountingCharge", charge.remoteId, charge.revision)
                }
                val evidence = sourceEvidence(coverage, bill.syncState, item.syncState,
                    order?.syncState ?: SyncState.SYNCED, charge?.syncState ?: SyncState.SYNCED,
                    parent?.syncState ?: SyncState.SYNCED, properties.getValue(property).syncState)
                if (evidence != FinancialEvidence.CONFIRMED) issues += SourceIssue.UNCONFIRMED_SOURCE
                observations += SourceObservation(FinancialScope(scope.hotelId, property),
                    SourceRef("foodBillItem", item.remoteId, item.revision), kind, bill.billMillis,
                    SourceAmounts(requireNotNull(gross), taxable, tax), evidence, linked)
            }
            // Compare all stored item components to header; room representation remains non-additive.
            val reconciles = try {
                observations.size == items.size &&
                    InrMoney.sum(observations.map { it.amounts.gross }) == headerGross &&
                    InrMoney.sum(observations.map { requireNotNull(it.amounts.taxable) }) == headerTaxable &&
                    InrMoney.sum(observations.map { requireNotNull(it.amounts.tax) }) == headerTax
            } catch (_: IllegalArgumentException) { false } catch (_: ArithmeticException) { false }
            if (!reconciles) issues += SourceIssue.INVALID_AMOUNT
            else result += observations
        }
        // Linked charges are represented by invoice items; unbilled charges stay separate evidence,
        // not recognized operating revenue. Discounts never inferred from header notes.
        for (charge in raw.charges.filter { !it.isDeleted && inPeriod(it.chargeMillis) }) {
            val booking = bookings[charge.bookingRemoteId]
            val property = booking?.propertyRemoteId
            if (property == null || property !in properties) { issues += SourceIssue.SCOPE_CONFLICT; continue }
            if (property !in scope.requestedProperties) continue
            if (!charge.linkedFinalBillId.isNullOrBlank()) {
                val bill = bills[charge.linkedFinalBillId]
                if (bill == null || bill.isDeleted || bill.status != FoodBillStatus.ISSUED ||
                    bill.propertyRemoteId != property ||
                    itemsByBill[bill.remoteId].orEmpty().none { !it.isDeleted && it.orderRemoteId == charge.remoteId })
                    issues += SourceIssue.MISSING_LINK
                continue
            }
            val measure = when (charge.chargeType) {
                BookingAccountingChargeType.SERVICE_CHARGE -> EvidenceMeasure.STORED_SERVICE_CHARGE
                BookingAccountingChargeType.DAMAGE_CHARGE -> EvidenceMeasure.STORED_DAMAGE_CHARGE
                BookingAccountingChargeType.DISCOUNT -> EvidenceMeasure.STORED_DISCOUNT
                else -> null
            }
            val amount = exactLegacyAmount(charge.amount)
            val taxable = charge.taxableAmount?.let(::exactLegacyAmount)
            if (measure == null || amount == null || !validSourceId(charge.remoteId, charge.revision) ||
                (charge.taxableAmount != null && taxable == null)) { issues += SourceIssue.INVALID_AMOUNT; continue }
            val evidence = sourceEvidence(coverage, charge.syncState, requireNotNull(booking).syncState,
                properties.getValue(property).syncState)
            if (evidence != FinancialEvidence.CONFIRMED) issues += SourceIssue.UNCONFIRMED_SOURCE
            result += SourceObservation(FinancialScope(scope.hotelId, property),
                SourceRef("accountingCharge", charge.remoteId, charge.revision), measure, charge.chargeMillis,
                SourceAmounts(amount, taxable), evidence)
        }
        // A billed order with no matching issued bill is incomplete. Open/finalized orders are
        // operational facts, not issued revenue; no implicit recognition.
        raw.orders.filter { !it.isDeleted && inPeriod(it.orderMillis) &&
            it.propertyRemoteId in scope.requestedProperties &&
            it.status in setOf(FoodOrderStatus.BILLED, FoodOrderStatus.BILLED_IN_FOLIO) }.forEach { order ->
            val bill = bills[order.billRemoteId]
            if (bill == null || bill.isDeleted || bill.status != FoodBillStatus.ISSUED ||
                bill.propertyRemoteId != order.propertyRemoteId || order.remoteId !in orderIds(bill))
                issues += SourceIssue.MISSING_LINK
        }
        return SourceProjection(result.toList(), issues.toSet(), measures)
    }

    private fun orderIds(bill: FoodBillEntity) =
        bill.orderRemoteIds.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}
