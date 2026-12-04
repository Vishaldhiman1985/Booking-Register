package com.example.bookingregister.finance.pms

import com.example.bookingregister.finance.dev.FinanceActivityPolicy
import com.example.bookingregister.finance.domain.FinanceV25VendorSelectionPolicy
import java.time.LocalDate

/** Adapts the property-scoped ledger to the original Finance V25 vendor screen. */
internal object PmsVendorStatement {
    data class Bill(val id: String, val source: String, val amount: Long, val due: Long) {
        val status: String get() = FinanceActivityPolicy.status(amount, due)
    }

    data class Event(
        val id: String,
        val date: LocalDate,
        val type: String,
        val title: String,
        val detail: String,
        val amount: Long,
        val billId: String? = null
    )

    data class Account(
        val vendor: PmsVendor,
        val registered: Boolean,
        val bills: List<Bill>,
        val openAdvances: List<PmsVendorAdvance>,
        val events: List<Event>
    ) {
        val id get() = vendor.id
        val name get() = vendor.name
        val archived get() = vendor.archived
        val due get() = bills.fold(0L) { total, bill -> Math.addExact(total, bill.due) }
        val advances get() = openAdvances.fold(0L) { total, advance -> Math.addExact(total, advance.available) }
        val billed get() = bills.fold(0L) { total, bill -> Math.addExact(total, bill.amount) }
    }

    fun accounts(
        ledger: PmsLedgerSnapshot,
        today: LocalDate,
        people: PmsPeopleSnapshot? = null,
        recurringTitle: (PmsCharge) -> String = { it.typeCode },
        title: (PmsBill) -> String
    ): List<Account> {
        val selectVendor = FinanceV25VendorSelectionPolicy::canSelectVendor
        val visible = ledger.copy(
            vendors = ledger.vendors.filter { selectVendor(it.id) },
            bills = ledger.bills.filter { selectVendor(it.vendorId) && it.date <= today },
            payments = ledger.payments.filter { selectVendor(it.vendorId) && it.date <= today },
            advances = ledger.advances.filter { selectVendor(it.vendorId) && it.date <= today }
        )
        val openAdvances = PmsFinanceLedger.availableVendorAdvances(visible, today).groupBy { it.vendorId }
        val bills = visible.bills.groupBy { it.vendorId }
        val allocations = visible.payments.filter { it.advanceId != null }.groupBy { it.vendorId }
        val settled = PmsVendorAccountProjection.cash(visible, people).filter { it.date <= today }.groupBy { it.vendorId }
        val recurring = PmsVendorAccountProjection.recurringBills(people)
        val advances = visible.advances.groupBy { it.vendorId }
        return PmsFinanceLedger.vendorAccounts(visible, today).map { account ->
            val id = account.vendor.id
            val vendorBills = bills[id].orEmpty()
            val recurringBills = recurring[id].orEmpty().filter { it.date <= today }
            val events = buildList {
                vendorBills.forEach { bill ->
                    add(Event(
                        "bill:${bill.id}", bill.date, "BILL", title(bill),
                        "${bill.vendorName} · ${bill.department} · ${java.time.YearMonth.from(bill.date)}",
                        bill.amount, bill.id
                    ))
                }
                recurringBills.forEach { bill ->
                    val key = PmsVendorAccountProjection.recurringBillId(bill.id)
                    add(Event("bill:$key", bill.date, "BILL", recurringTitle(bill),
                        "${bill.name} · ${bill.department} · ${bill.period}", bill.amount, key))
                }
                settled[id].orEmpty().forEach { payment ->
                    add(Event("payment:${payment.id}", payment.date, "PAYMENT", "Payment Made",
                        paymentDetail(payment.method, payment.reference), payment.amount))
                    payment.reversedOn?.takeIf { it <= today }?.let { reversed ->
                        add(Event("reversal:${payment.id}", reversed, "REVERSAL", "Reversed payment · ${account.vendor.name}",
                            "Original ${payment.date} · PAYMENT · ${payment.reversalReason}", payment.amount))
                    }
                }
                allocations[id].orEmpty().forEach { payment ->
                    add(Event("allocation:${payment.id}", payment.date, "ADJUSTMENT", "Advance adjusted",
                        account.vendor.name + " · " + paymentDetail(payment.method, payment.reference),
                        payment.amount, payment.billId))
                }
                advances[id].orEmpty().forEach { advance ->
                    advance.recurringAllocations.filter { it.date <= today }.forEach { allocation ->
                        add(Event("allocation:${allocation.id}", allocation.date, "ADJUSTMENT", "Advance adjusted",
                            account.vendor.name + " · " + advance.method, allocation.amount,
                            PmsVendorAccountProjection.recurringBillId(allocation.chargeId)))
                    }
                    add(Event("advance:${advance.id}", advance.date, "ADVANCE", "Vendor advance · ${account.vendor.name}",
                        paymentDetail(advance.method, advance.reference), advance.amount))
                    advance.reversedOn?.takeIf { it <= today }?.let { reversed ->
                        add(Event("reversal:${advance.id}", reversed, "REVERSAL", "Reversed advance · ${account.vendor.name}",
                            "Original ${advance.date} · ADVANCE · ${advance.reversalReason}", advance.amount))
                    }
                }
            }.sortedWith(compareByDescending<Event> { it.date }
                .thenBy { eventOrder.indexOf(it.type) }
                .thenByDescending { it.id })
            Account(
                account.vendor, account.registered,
                vendorBills.map { Bill(it.id, if (it.notes.startsWith("Purchase Order · ")) "PO" else "MANUAL", it.amount, it.due) } +
                    recurringBills.map { Bill(PmsVendorAccountProjection.recurringBillId(it.id), "FIXED", it.amount, it.due) },
                openAdvances[id].orEmpty(), events
            )
        }
    }

    private val eventOrder = listOf("PAYMENT", "REVERSAL", "ADVANCE", "ADJUSTMENT", "BILL")

    private fun paymentDetail(method: String, reference: String) =
        if (reference.isBlank()) method else "$method · $reference"

    fun csv(account: Account): Pair<String, String> {
        val title = account.name.replace(Regex("[^A-Za-z0-9_-]+"), "_").take(48).ifBlank { "vendor" }
        val rows = mutableListOf(listOf("Booking Register Finance · Vendor Statement · Not audited"),
            listOf("Vendor", account.name), listOf("Outstanding paise", account.due.toString()),
            listOf("Unallocated advance paise", account.advances.toString()),
            listOf("Note", "Earlier manual settled amounts may not have actual payment dates"),
            listOf("Date", "Event ID", "Event Type", "Title", "Details", "Bill (+) paise", "Payment (-) paise", "Other event paise"))
        account.events.forEach { e ->
            val bill = if (e.type == "BILL") e.amount else 0L
            val paid = if (e.type == "PAYMENT" || e.type == "ADVANCE") -e.amount else 0L
            val other = if (e.type != "BILL" && e.type != "PAYMENT" && e.type != "ADVANCE") e.amount else 0L
            rows.add(listOf(e.date.toString(), e.id, e.type, e.title, e.detail,
                bill.toString(), paid.toString(), other.toString()))
        }
        return "$title-ledger.csv" to rows.joinToString("\r\n") { row -> row.joinToString(",", transform = ::csvCell) }
    }

    private fun csvCell(value: String): String {
        val first = value.trimStart().firstOrNull()
        val safe = if (value.startsWith('\t') || first in listOf('=', '+', '-', '@')) "'$value" else value
        return "\"" + safe.replace("\"", "\"\"").replace("\r", " ").replace("\n", " ") + "\""
    }

    fun shareText(account: Account, money: (Long) -> String): String = buildString {
        appendLine("Booking Register Finance | ${account.name}")
        appendLine("Recorded bills: ${money(account.billed)}")
        appendLine("Outstanding: ${money(account.due)}")
        appendLine("Unallocated advances: ${money(account.advances)}")
        appendLine("Latest transactions:")
        account.events.take(25).forEach { appendLine("${it.date} | ${it.title} | ${money(it.amount)}") }
        if (account.events.size > 25) appendLine("More transactions exist; download the full CSV.")
        appendLine("Confirm against source documents.")
    }
}
