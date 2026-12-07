package com.example.bookingregister.finance.core

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class FinancialCoreTest {
    private val scope = FinancialScope("org-1", "property-1")
    private val other = FinancialScope("org-1", "property-2")
    private val date = LocalDate.of(2026, 12, 7)
    private fun money(paise: Long) = InrMoney(paise)
    private fun bill(id: String, days: Long, paise: Long, s: FinancialScope = scope,
                     payee: String = "vendor-1") =
        OpenLiability(s, payee, id, date.plusDays(days), date.plusDays(days + 7), money(paise))

    private fun posting(event: String = "event-1", operation: String = "operation-1",
                        s: FinancialScope = scope) =
        FinancialPosting(FinancialEventId(s, FinancialSource.DIRECT_EXPENSE, "bill-1", event),
            operation, FinancialDates(date, date, date), "synthetic-v1", "test-actor",
            listOf(PostingLine("expense", PostingSide.DEBIT, money(1_000_000)),
                PostingLine("payable", PostingSide.CREDIT, money(1_000_000))),
            FinancialEvidence.CONFIRMED)

    private fun reversal(original: FinancialPosting, operation: String = "reverse-1") =
        FinancialPosting(FinancialEventId(original.id.scope, FinancialSource.CORRECTION, "bill-1", operation),
            operation, FinancialDates(date.plusDays(1), date.plusDays(1), date.plusDays(1)),
            "synthetic-v1", "test-actor", original.lines.map { it.opposite() },
            FinancialEvidence.CONFIRMED, original.id, "Correct original record")

    @Test fun exactDecimalArithmetic() {
        assertEquals(money(30), InrMoney.parse("0.10") + InrMoney.parse("0.20"))
        assertEquals("-12.05", InrMoney.parse("-12.05").decimalText())
        assertEquals(money(100), InrMoney.parse("1"))
        assertEquals(money(0), -InrMoney.ZERO)
        assertEquals(money(9_007_199_254_740_991L), InrMoney.parse("90071992547409.91"))
    }

    @Test fun rejectsAmbiguousOrFractionalPaiseInput() {
        listOf("1.001", "1e3", "NaN", "1,000", "01", "", "Infinity").forEach {
            assertThrows(IllegalArgumentException::class.java) { InrMoney.parse(it) }
        }
    }

    @Test fun rejectsUnsafeRangeAndSum() {
        assertThrows(IllegalArgumentException::class.java) { InrMoney.parse("90071992547409.92") }
        assertThrows(IllegalArgumentException::class.java) { money(InrMoney.MAX_SAFE_PAISE) + money(1) }
        assertThrows(IllegalArgumentException::class.java) { money(-InrMoney.MAX_SAFE_PAISE) - money(1) }
    }

    @Test fun invalidIdentityRejected() {
        assertThrows(IllegalArgumentException::class.java) { FinancialScope("org", "") }
        assertThrows(IllegalArgumentException::class.java) { FinancialScope(" org", "property") }
    }

    @Test fun missingOrPendingIsNotZero() {
        assertNull(FinancialReconciliation.confirmedTotal(false, emptyList()))
        assertEquals(InrMoney.ZERO, FinancialReconciliation.confirmedTotal(true, emptyList()))
        assertNull(FinancialReconciliation.confirmedTotal(true,
            listOf(AmountEvidence(money(100), FinancialEvidence.PENDING))))
        assertNull(FinancialReconciliation.confirmedTotal(true,
            listOf(AmountEvidence(null, FinancialEvidence.MISSING))))
        assertNull(FinancialReconciliation.confirmedTotal(true,
            listOf(AmountEvidence(money(100), FinancialEvidence.INCONSISTENT))))
        assertEquals(money(300), FinancialReconciliation.confirmedTotal(true,
            listOf(AmountEvidence(money(100), FinancialEvidence.CONFIRMED),
                AmountEvidence(money(200), FinancialEvidence.CONFIRMED))))
        assertThrows(IllegalArgumentException::class.java) { AmountEvidence(null, FinancialEvidence.CONFIRMED) }
    }

    @Test fun partialBillPaymentConservesMoney() {
        val plan = PaymentAllocationPolicy.preview(scope, "vendor-1", date, money(400_000),
            listOf(bill("bill-1", -1, 1_000_000)))
        assertEquals(listOf(PaymentAllocation("bill-1", money(400_000))), plan.allocations)
        assertEquals(money(600_000), money(1_000_000) - plan.allocations.single().amount)
        assertEquals(InrMoney.ZERO, plan.unallocated)
    }

    @Test fun deterministicMultipleBillAllocationAndUnallocatedRemainder() {
        val bills = listOf(bill("b", -2, 300), bill("a", -2, 500), bill("future", 1, 800))
        val plan = PaymentAllocationPolicy.preview(scope, "vendor-1", date, money(900), bills)
        assertEquals(listOf(PaymentAllocation("a", money(500)), PaymentAllocation("b", money(300))), plan.allocations)
        assertEquals(money(100), plan.unallocated)
        assertEquals(plan, PaymentAllocationPolicy.preview(scope, "vendor-1", date, money(900), bills.reversed()))
    }

    @Test fun rejectsDuplicateAndForeignLiability() {
        val b = bill("b", 0, 100)
        for (bills in listOf(listOf(b, b), listOf(bill("b", 0, 100, other)),
            listOf(bill("b", 0, 100, payee = "vendor-2")),
            listOf(bill("b", 0, 100, FinancialScope("org-2", "property-1"))))) {
            assertThrows(IllegalArgumentException::class.java) {
                PaymentAllocationPolicy.preview(scope, "vendor-1", date, money(50), bills)
            }
        }
        assertThrows(IllegalArgumentException::class.java) { bill("negative", 0, -1) }
        assertThrows(IllegalArgumentException::class.java) {
            PaymentAllocationPolicy.preview(scope, "vendor-1", date, InrMoney.ZERO, listOf(b))
        }
    }

    @Test fun balancedPostingAndReplayAreStable() {
        val p = posting()
        val history = PostingInvariants.append(emptyList(), p)
        assertEquals(1, history.size)
        assertEquals(history, PostingInvariants.append(history, p.copy(lines = p.lines.reversed())))
        assertThrows(IllegalArgumentException::class.java) {
            PostingInvariants.append(history, p.copy(actorId = "different-actor"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PostingInvariants.append(history, p.copy(operationId = "another-operation"))
        }
    }

    @Test fun operationCannotBeReusedAcrossPropertiesOfSameOrganization() {
        val history = PostingInvariants.append(emptyList(), posting())
        assertThrows(IllegalArgumentException::class.java) {
            PostingInvariants.append(history, posting(s = other))
        }
    }

    @Test fun rejectsUnbalancedAndPendingPosting() {
        val p = posting()
        assertThrows(IllegalArgumentException::class.java) {
            PostingInvariants.append(emptyList(), p.copy(lines = p.lines.take(1)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PostingInvariants.append(emptyList(), p.copy(evidence = FinancialEvidence.PENDING))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PostingInvariants.append(emptyList(), p.copy(lines = emptyList()))
        }
    }

    @Test fun reversalRetainsOriginalAndCannotBeDuplicated() {
        val p = posting()
        val history = PostingInvariants.append(emptyList(), p)
        val r = reversal(p)
        val reversed = PostingInvariants.append(history, r)
        assertEquals(history.single(), reversed.first())
        assertEquals(p.id, reversed.last().reverses)
        assertEquals(reversed, PostingInvariants.append(reversed, r))
        assertThrows(IllegalArgumentException::class.java) {
            PostingInvariants.append(reversed, reversal(p, "reverse-2"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PostingInvariants.append(reversed, reversal(r, "reverse-reversal"))
        }
    }

    @Test fun rejectsWrongReversalAndCrossScope() {
        val p = posting()
        val history = PostingInvariants.append(emptyList(), p)
        val r = reversal(p)
        assertThrows(IllegalArgumentException::class.java) {
            PostingInvariants.append(history, r.copy(lines = p.lines))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PostingInvariants.append(history, r.copy(id = r.id.copy(scope = other)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PostingInvariants.append(history, r.copy(reason = " "))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PostingInvariants.append(emptyList(), r)
        }
    }

    @Test fun syntheticExpenseAndPaymentDoNotDuplicateCost() {
        val expense = posting()
        val settlement = expense.copy(
            id = FinancialEventId(scope, FinancialSource.PAYMENT, "receipt-1", "paid"),
            operationId = "operation-2",
            lines = listOf(PostingLine("payable", PostingSide.DEBIT, money(400_000)),
                PostingLine("cash", PostingSide.CREDIT, money(400_000))))
        val history = PostingInvariants.append(PostingInvariants.append(emptyList(), expense), settlement)
        fun netDebit(account: String): InrMoney = InrMoney.sum(history.flatMap { it.lines }
            .filter { it.accountId == account }
            .map { if (it.side == PostingSide.DEBIT) it.amount else -it.amount })
        assertEquals(money(1_000_000), netDebit("expense"))
        assertEquals(money(-600_000), netDebit("payable"))
        assertEquals(money(-400_000), netDebit("cash"))
    }
}
