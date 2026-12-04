package com.example.bookingregister.finance.pms

import com.bookingregister.finance.domain.CurrencyCode
import com.bookingregister.finance.domain.Money
import com.example.bookingregister.finance.dev.FinanceActivityPolicy
import com.example.bookingregister.finance.dev.FinancePayeeAllocationPolicy
import java.time.LocalDate

internal const val RANDOM_PURCHASE = "no_payee"
internal const val MAX_BILL_PAISE = 100_000_000_000L
internal data class PmsVendor(
    val id: String, val name: String, val phone: String = "", val typeCodes: Set<String> = emptySet(),
    val archived: Boolean = false, val revision: Long = 1
)
internal data class PmsBill(
    val id: String, val vendorId: String, val vendorName: String,
    val categoryCode: String, val typeCode: String, val department: String,
    val amount: Long, val paid: Long, val date: LocalDate, val gstBill: Boolean,
    val notes: String, val stockPending: Boolean,val revision:Long=1,
    val stockTracked:Boolean=typeCode in com.example.bookingregister.finance.dev.FinanceGlobalCatalogDefaults.initiallyStockable,
    val stockGroups:Set<String>?=null, val openingPaid: Long = 0L
) {
    val due: Long get() = FinanceActivityPolicy.due(amount, paid, 0L)
}
internal data class PmsPayment(
    val id: String, val billId: String, val vendorId: String, val amount: Long,
    val date: LocalDate, val method: String, val reference: String,
    val groupId: String? = null, val groupAmount: Long? = null, val advanceId: String? = null, val reversedOn:LocalDate?=null,val reversalReason:String="",
    val vendorBatchId: String? = null, val vendorBatchAmount: Long? = null
)
internal data class PmsRecurringAdvanceAllocation(val id: String, val chargeId: String, val amount: Long, val date: LocalDate)
internal data class PmsVendorAdvance(val id:String,val vendorId:String,val amount:Long,val allocated:Long,val date:LocalDate,val method:String,val reference:String,val reversedOn:LocalDate?=null,val reversalReason:String="",
    val recurringAllocations: List<PmsRecurringAdvanceAllocation> = emptyList()) {
    val available get()=if(reversedOn!=null)0L else FinanceActivityPolicy.remainingAdvance(amount,allocated)
}
internal data class PmsLedgerSnapshot(
    val vendors: List<PmsVendor>, val bills: List<PmsBill>, val payments: List<PmsPayment>,
    val advances: List<PmsVendorAdvance> = emptyList()
) {
    /** Never show a partially received atomic transaction as a settled balance. */
    fun reconciles(): Boolean {
        val byBill = bills.associateBy { it.id }
        if (payments.any {
                val bill = byBill[it.billId]
                bill == null || it.amount <= 0L || (it.reversedOn == null && (bill.vendorId != it.vendorId || it.date < bill.date))
            }) return false
        if (payments.any { (it.groupId == null) != (it.groupAmount == null) }) return false
        if (payments.filter { it.groupId != null }.groupBy { it.groupId }.values.any { group ->
                val first = group.first()
                group.any { it.vendorId != first.vendorId || it.date != first.date ||
                    it.method != first.method || it.reference != first.reference || it.groupAmount != first.groupAmount || it.reversedOn!=first.reversedOn } ||
                    group.map { it.billId }.distinct().size != group.size ||
                    group.fold(0L) { total, p -> Math.addExact(total,p.amount) } != first.groupAmount
            }) return false
        val advancesById=advances.associateBy{it.id}
        if(advancesById.size!=advances.size || advances.any{it.amount<=0L||it.allocated !in 0L..it.amount})return false
        val allocations=payments.filter{it.advanceId!=null}
        if(allocations.any{p-> val a=advancesById[p.advanceId];a==null||p.groupId!=null||a.vendorId!=p.vendorId||p.date<a.date})return false
        if (advances.any { advance ->
                val fixed = advance.recurringAllocations
                fixed.distinctBy { it.id }.size != fixed.size || fixed.any { it.amount <= 0L || it.date < advance.date } ||
                    Math.addExact(fixed.sumOf { it.amount }, allocations.filter { it.advanceId == advance.id }
                        .sumOf { it.amount }) != advance.allocated
            }) return false
        val totals = payments.filter{it.reversedOn==null}.groupBy { it.billId }.mapValues { (_, p) -> p.fold(0L) { total, payment -> Math.addExact(total, payment.amount) } }
        return bills.all {
            it.amount in 1..MAX_BILL_PAISE && it.paid in 0..it.amount &&
                it.openingPaid in 0L..it.paid &&
                Math.addExact(totals[it.id] ?: 0L, it.openingPaid) == it.paid &&
                (it.vendorId != RANDOM_PURCHASE || it.paid == it.amount)
        }
    }
}

internal object PmsFinanceLedger {
    enum class Status(val label: String) { NOT_PAID("Not paid"), PARTIAL("Partially paid"), PAID("Paid") }
    val methods = listOf("Cash", "UPI", "Bank transfer", "Card", "Other")
    fun parseMoney(text: String): Long = Money.parseMajorUnits(CurrencyCode.INR, text).minorUnits
        .also { require(it in 1..MAX_BILL_PAISE) { "Enter a valid positive amount" } }
    fun initialPaid(total: Long, status: Status, partial: Long, random: Boolean): Long {
        require(total in 1..MAX_BILL_PAISE)
        if (random) return total
        return when (status) {
            Status.NOT_PAID -> 0L
            Status.PAID -> total
            Status.PARTIAL -> partial.also { require(it in 1 until total) { "Partial payment must be less than bill amount" } }
        }
    }
    fun money(paise: Long): String {
        val text = Money(CurrencyCode.INR, paise).toMajorUnitsText()
        val digits = text.removePrefix("-").substringBefore('.')
        val prefix = digits.dropLast(3)
        val indian = if (prefix.isEmpty()) digits else prefix.reversed().chunked(2)
            .map { it.reversed() }.asReversed().joinToString(",") + "," + digits.takeLast(3)
        return (if (paise < 0) "−" else "") + "₹" + indian +
            if (paise % 100 != 0L) "." + text.substringAfter('.') else ""
    }
    /** Historical accounts retain their immutable vendor ID; names are never used to merge accounts. */
    data class VendorAccount(val vendor:PmsVendor,val registered:Boolean,val due:Long)
    fun vendorAccounts(snapshot:PmsLedgerSnapshot,asOf:LocalDate):List<VendorAccount>{
        val masters=snapshot.vendors.filter{it.id!=RANDOM_PURCHASE}.associateBy{it.id}
        val bills=snapshot.bills.filter{it.vendorId!=RANDOM_PURCHASE&&it.vendorId.isNotBlank()&&it.date<=asOf}
        val historical=bills.groupBy{it.vendorId}.filterKeys{it !in masters}.map{(id,rows)->
            val name=rows.maxWithOrNull(compareBy<PmsBill>{it.date}.thenBy{it.id})!!.vendorName
            PmsVendor(id,name.ifBlank{"Historical payee"})
        }
        return (masters.values+historical).map{v->
            VendorAccount(v,v.id in masters,bills.filter{it.vendorId==v.id}.sumOf{it.due})
        }.sortedWith(compareBy<VendorAccount>{it.vendor.name.lowercase(java.util.Locale.ROOT)}.thenBy{it.vendor.id})
    }
    fun vendorPlan(snapshot: PmsLedgerSnapshot, vendorId: String, date: LocalDate, amount: Long) =
        FinancePayeeAllocationPolicy.plan(snapshot.bills.filter { it.vendorId == vendorId && !it.date.isAfter(date) }
            .map { FinancePayeeAllocationPolicy.OpenBill(it.id,it.date.toString(),it.date.toString(),it.due) },amount)

    fun availableVendorAdvances(snapshot:PmsLedgerSnapshot,asOf:LocalDate):List<PmsVendorAdvance> =
        snapshot.advances.filter{!it.date.isAfter(asOf)&&(it.reversedOn==null||it.reversedOn>asOf)}.map{a->
            val direct = snapshot.payments.filter { it.advanceId == a.id && it.date <= asOf }.sumOf { it.amount }
            val recurring = a.recurringAllocations.filter { it.date <= asOf }.sumOf { it.amount }
            a.copy(reversedOn = null, allocated = Math.addExact(direct, recurring))
        }.filter{it.available>0L}

    data class Entry(val id: String, val date: LocalDate, val title: String, val amount: Long, val balance: Long, val order:Int=if(amount<0)2 else 0)
    fun statement(snapshot: PmsLedgerSnapshot, vendorId: String): List<Entry> {
        require(vendorId != RANDOM_PURCHASE)
        val movements = snapshot.bills.filter { it.vendorId == vendorId }.map {
            Entry(it.id, it.date, "Bill · ${it.typeCode}", it.amount, 0L)
        } + snapshot.payments.filter { it.vendorId == vendorId && it.advanceId==null }
            .groupBy { if (it.groupId == null) "single:${it.id}" else "group:${it.groupId}" }.values.map { group ->
                val first = group.first()
                Entry(first.groupId ?: first.id,first.date,"Payment · ${first.method}",
                    -group.fold(0L) { sum,p -> Math.addExact(sum,p.amount) },0L)
            }+snapshot.advances.filter{it.vendorId==vendorId}.map{
                Entry("advance:${it.id}",it.date,"Advance paid · ${it.method}",-it.amount,0L,1)
            }+snapshot.payments.filter{it.vendorId==vendorId&&it.advanceId!=null}.map{
                Entry("allocation:${it.id}",it.date,"Advance applied · ${money(it.amount)} (no new payment)",0L,0L,3)
            }
        val corrections=snapshot.payments.filter{it.vendorId==vendorId&&it.reversedOn!=null&&it.advanceId==null}
            .groupBy{it.groupId?:it.id}.values.map{group->
                val p=group.first()
                Entry("reversal:"+(p.groupId?:p.id),p.reversedOn!!,"Payment reversal · ${p.reversalReason}",group.sumOf{it.amount},0L,4)
            }+snapshot.advances.filter{it.vendorId==vendorId&&it.reversedOn!=null}.map{
                Entry("reversal:advance:"+it.id,it.reversedOn!!,"Advance reversal · ${it.reversalReason}",it.amount,0L,4)
            }
        val allMovements=movements+corrections
        var balance = 0L
        // Use the original Finance chronology policy and one event per actual payment.
        val order = FinanceActivityPolicy.chronological(allMovements.map {
            FinanceActivityPolicy.Event(it.id, it.date.toString(), it.order)
        })
        // Do not assume bill IDs and payment IDs share a namespace.
        val byIdentity = allMovements.associateBy { Triple(it.id, it.date.toString(), it.order) }
        return order.map { event ->
            val entry = checkNotNull(byIdentity[Triple(event.id, event.date, event.sortOrder)])
            balance = Math.addExact(balance, entry.amount)
            entry.copy(balance = balance)
        }
    }
}
