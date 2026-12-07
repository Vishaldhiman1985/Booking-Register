package com.example.bookingregister.finance.core

import java.time.LocalDate

internal data class OpenLiability(
    val scope: FinancialScope,
    val payeeId: String,
    val billId: String,
    val billDate: LocalDate,
    val dueDate: LocalDate,
    val outstanding: InrMoney
) {
    init {
        requireId(payeeId)
        requireId(billId)
        require(outstanding >= InrMoney.ZERO)
    }
}

internal data class PaymentAllocation(val billId: String, val amount: InrMoney)
internal data class AllocationPlan(
    val allocations: List<PaymentAllocation>,
    val unallocated: InrMoney
)

/**
 * Pure preview, adapted from the prior Finance oldest-first policy.
 * No cash movement, automatic advance, or change to a stored balance.
 */
internal object PaymentAllocationPolicy {
    fun preview(
        scope: FinancialScope,
        payeeId: String,
        paymentDate: LocalDate,
        payment: InrMoney,
        liabilities: List<OpenLiability>
    ): AllocationPlan {
        requireId(payeeId)
        require(payment > InrMoney.ZERO)
        require(liabilities.all { it.scope == scope && it.payeeId == payeeId }) {
            "Payment liabilities must belong to the same scope and payee"
        }
        require(liabilities.map { it.billId }.toSet().size == liabilities.size) {
            "Duplicate liability identity"
        }
        val eligible = liabilities.filter {
            it.billDate <= paymentDate && it.outstanding > InrMoney.ZERO
        }.sortedWith(compareBy<OpenLiability> { it.billDate }.thenBy { it.dueDate }.thenBy { it.billId })
        var remaining = payment
        val result = mutableListOf<PaymentAllocation>()
        for (bill in eligible) {
            if (remaining == InrMoney.ZERO) break
            val applied = minOf(remaining, bill.outstanding)
            result.add(PaymentAllocation(bill.billId, applied))
            remaining -= applied
        }
        check(InrMoney.sum(result.map { it.amount }) + remaining == payment)
        return AllocationPlan(result.toList(), remaining)
    }
}
