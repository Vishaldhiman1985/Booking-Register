package com.example.bookingregister.finance.dev

import android.content.Context
import java.util.Locale

/** Display-only serials. UUIDs continue to identify orders, deliveries, invoices and bills. */
internal object HotelPurchaseOrderNumberPolicy {
    fun allocate(existing: Map<String, Long>, orders: List<HotelPurchaseOrder>): Map<String, Long> {
        val result = existing.toMutableMap()
        var last = result.values.maxOrNull() ?: 0L
        orders.sortedWith(compareBy<HotelPurchaseOrder> { it.createdAtMillis }.thenBy { it.id }).forEach {
            if (it.id !in result) {
                last = Math.addExact(last, 1L)
                result[it.id] = last
            }
        }
        return result
    }

    fun format(number: Long): String = String.format(Locale.ROOT, "PO-%04d", number)

    fun title(raw: String, billId: String?, numbers: Map<String, Long>): String {
        if (!raw.contains("Purchase Order · ") || (billId != null && !billId.startsWith("po:"))) return raw
        val id = billId?.takeIf { it.startsWith("po:") }?.removePrefix("po:")?.takeIf { numbers.containsKey(it) }
            ?: numbers.keys.singleOrNull { raw.endsWith("Purchase Order · " + it.take(8)) }
            ?: return raw
        val number = numbers[id] ?: return raw
        return raw.replace("Purchase Order · " + id.take(8), "Purchase Order · " + HotelPurchaseOrderNumberPolicy.format(number))
    }
}

/** Only replaces display labels whose underlying order was resolved; never edits stored titles. */
internal class HotelPurchaseOrderLabels(context: Context) {
    private val numbers by lazy { runCatching { HotelPurchaseOrderStore(context).displayNumbers() }.getOrDefault(emptyMap()) }
    fun title(raw: String, billId: String? = null): String =
        if (!raw.contains("Purchase Order · ")) raw
        else HotelPurchaseOrderNumberPolicy.title(raw, billId, numbers)
}
