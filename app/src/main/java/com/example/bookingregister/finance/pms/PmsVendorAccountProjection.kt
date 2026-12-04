package com.example.bookingregister.finance.pms

import java.time.LocalDate

/** One vendor cash movement can settle both direct and recurring bills. */
internal object PmsVendorAccountProjection {
    data class Cash(
        val id: String,
        val vendorId: String,
        val amount: Long,
        val date: LocalDate,
        val method: String,
        val reference: String,
        val reversedOn: LocalDate?,
        val reversalReason: String,
        val vendorBatch: Boolean
    )

    private data class Slice(
        val cash: Cash, val key: String, val batchAmount: Long?
    )

    fun recurringBillId(chargeId: String) = "recurring_$chargeId"

    fun recurringChargeId(billId: String) = billId.takeIf { it.startsWith("recurring_") }?.removePrefix("recurring_")

    fun linkedContracts(people: PmsPeopleSnapshot?) = people?.contracts.orEmpty()
        .mapNotNull { contract -> contract.vendorId?.let { contract.id to it } }.toMap()

    fun recurringBills(people: PmsPeopleSnapshot?): Map<String, List<PmsCharge>> {
        val vendorIds = linkedContracts(people)
        return people?.charges.orEmpty().filter { it.kind == "FIXED" && it.sourceId in vendorIds }
            .groupBy { vendorIds.getValue(it.sourceId) }
    }

    fun cash(ledger: PmsLedgerSnapshot, people: PmsPeopleSnapshot?): List<Cash> {
        val vendorIds = linkedContracts(people)
        val allocations = ledger.advances.flatMap { advance -> advance.recurringAllocations.map { it to advance } }
        val applied = people?.payments.orEmpty().filter { it.vendorAdvanceId != null }.associateBy { it.id }
        check(allocations.size == applied.size && allocations.all { (allocation, advance) ->
            val payment = applied[allocation.id]
            payment != null && payment.vendorAdvanceId == advance.id && payment.chargeId == allocation.chargeId &&
                vendorIds[payment.sourceId] == advance.vendorId && payment.amount == allocation.amount && payment.date == allocation.date
        }) { "One or more advance allocations are still syncing. Refresh Finance." }
        val recurringIds = people?.charges.orEmpty().filter { it.kind == "FIXED" }.map { it.id }.toSet()
        val direct = ledger.payments.filter { it.advanceId == null }.map { payment ->
            val batch = payment.vendorBatchId
            val id = batch ?: payment.groupId ?: payment.id
            Slice(Cash(id, payment.vendorId, payment.amount, payment.date, payment.method, payment.reference,
                payment.reversedOn, payment.reversalReason, batch != null),
                if (batch == null) "direct:$id" else "batch:$batch", payment.vendorBatchAmount)
        }
        val recurring = people?.payments.orEmpty().filter {
            it.party == "PAYEE" && it.vendorAdvanceId == null && it.chargeId in recurringIds && it.sourceId in vendorIds
        }.map { payment ->
            val batch = payment.vendorBatchId
            val id = batch ?: payment.groupId ?: payment.id
            Slice(Cash(id, vendorIds.getValue(payment.sourceId), payment.amount, payment.date, payment.method,
                payment.reference, payment.reversedOn, payment.reversalReason, batch != null),
                if (batch == null) "fixed:$id" else "batch:$batch", payment.vendorBatchAmount)
        }
        return (direct + recurring).groupBy { it.key }.map { (_, rows) ->
            val first = rows.first().cash
            val value = rows.fold(0L) { sum, row -> Math.addExact(sum, row.cash.amount) }
            if (first.vendorBatch) check(rows.all { row ->
                row.batchAmount == value && row.cash.vendorId == first.vendorId && row.cash.date == first.date &&
                    row.cash.method == first.method && row.cash.reference == first.reference &&
                    row.cash.reversedOn == first.reversedOn && row.cash.reversalReason == first.reversalReason
            }) { "One or more vendor payments are still syncing. Refresh Finance." }
            first.copy(amount = value)
        }
    }
}
