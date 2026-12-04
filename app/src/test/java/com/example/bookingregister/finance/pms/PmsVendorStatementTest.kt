package com.example.bookingregister.finance.pms

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PmsVendorStatementTest {
    private val today = LocalDate.of(2026, 12, 3)
    private val yesterday = today.minusDays(1)

    @Test fun groupedCashAndAdvanceAllocationAreDifferentEvents() {
        val supplier = PmsVendor("vendor", "Example Supplier")
        val bills = listOf(bill("a", 900L, 500L), bill("b", 800L, 350L))
        val payments = listOf(
            PmsPayment("paid-a", "a", "vendor", 500L, yesterday, "UPI", "ref", "actual", 750L),
            PmsPayment("paid-b", "b", "vendor", 250L, yesterday, "UPI", "ref", "actual", 750L),
            PmsPayment("applied", "b", "vendor", 100L, today, "Cash", "", advanceId = "advance")
        )
        val snapshot = PmsLedgerSnapshot(listOf(supplier), bills, payments,
            listOf(PmsVendorAdvance("advance", "vendor", 400L, 100L, yesterday, "Cash", "")))
        val account = PmsVendorStatement.accounts(snapshot, today) { it.typeCode }.single()

        assertEquals(850L, account.due)
        assertEquals(300L, account.advances)
        assertEquals(1_700L, account.billed)
        val cash = account.events.single { it.type == "PAYMENT" }
        assertEquals("payment:actual", cash.id)
        assertEquals(750L, cash.amount)
        assertEquals("UPI · ref", cash.detail)
        assertEquals(100L, account.events.single { it.type == "ADJUSTMENT" }.amount)
        val (name, csv) = PmsVendorStatement.csv(account)
        assertEquals("Example_Supplier-ledger.csv", name)
        assertTrue(csv.contains("\"PAYMENT\",\"Payment Made\",\"UPI · ref\",\"0\",\"'-750\",\"0\""))
        assertTrue(csv.contains("\"ADJUSTMENT\",\"Advance adjusted\",\"Example Supplier · Cash\",\"0\",\"0\",\"100\""))
    }

    @Test fun historicalStatementExcludesFutureActivityAndEmployeeAccounts() {
        val historical = bill("archived-master", 900L, 0L)
        val future = bill("future", 700L, 0L).copy(date = today.plusDays(1))
        val employee = bill("salary", 800L, 0L).copy(vendorId = "employee:1")
        val payment = PmsPayment("cash", historical.id, "vendor", 250L, yesterday, "Cash", "",
            reversedOn = today, reversalReason = "Recorded in error")
        val ledger = PmsLedgerSnapshot(emptyList(), listOf(historical, future, employee), listOf(payment))
        val account = PmsVendorStatement.accounts(ledger, today) { "=FORMULA" }.single()

        assertEquals("Example Supplier", account.name)
        assertFalse(account.registered)
        assertEquals(listOf("REVERSAL", "PAYMENT", "BILL"), account.events.map { it.type })
        assertEquals(900L, account.billed)
        assertTrue(PmsVendorStatement.csv(account).second.contains("\"'=FORMULA\""))
    }

    @Test fun recurringAllocationReducesAdvanceAndBillWithoutCashPayment() {
        val vendor = PmsVendor("vendor", "Example Supplier")
        val period = java.time.YearMonth.from(yesterday)
        val contract = PmsContract("contract", vendor.name, "Administration", "HE0501", 1,
            emptyList(), null, vendor.id)
        val charge = PmsCharge("rent", "FIXED", contract.id, vendor.name, contract.department, contract.typeCode,
            period, yesterday, 700L, 250L, 0L, 0L, 0L)
        val advance = PmsVendorAdvance("advance", vendor.id, 400L, 250L, yesterday, "Cash", "", recurringAllocations =
            listOf(PmsRecurringAdvanceAllocation("applied", charge.id, 250L, today)))
        val payment = PmsPeoplePayment("applied", charge.id, contract.id, vendor.name, "PAYEE", today, 250L, "Cash",
            vendorAdvanceId = advance.id)
        val ledger = PmsLedgerSnapshot(listOf(vendor), emptyList(), emptyList(), listOf(advance))
        val people = PmsPeopleSnapshot(emptyList(), listOf(contract), listOf(charge), emptyList(), listOf(payment), emptyMap())
        assertTrue(ledger.reconciles())
        assertTrue(people.reconciles())
        assertEquals(400L, PmsFinanceLedger.availableVendorAdvances(ledger, yesterday).single().available)
        val account = PmsVendorStatement.accounts(ledger, today, people) { it.typeCode }.single()
        assertEquals(450L, account.due)
        assertEquals(150L, account.advances)
        assertEquals(listOf("ADJUSTMENT", "ADVANCE", "BILL"), account.events.map { it.type })
        assertTrue(PmsFinanceActivity.entries(ledger, people, yesterday, today, today).none { it.kind == "PAYMENT" })
        assertTrue(runCatching { PmsVendorAccountProjection.cash(ledger, people.copy(payments = emptyList())) }.isFailure)
    }

    private fun bill(id: String, amount: Long, paid: Long) = PmsBill(
        id, "vendor", "Example Supplier", "HC02", "HE0201", "Kitchen",
        amount, paid, yesterday, false, "", false
    )
}
