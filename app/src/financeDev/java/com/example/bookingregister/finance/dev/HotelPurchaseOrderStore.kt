package com.example.bookingregister.finance.dev

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class HotelPurchaseOrderStore(context: Context) {

    private val prefs = FinanceStorage.prefs(context, 
        "finance_dev_purchase_orders_v1",
        Context.MODE_PRIVATE
    )

    fun all(): List<HotelPurchaseOrder> {
        val array = JSONArray(prefs.getString("orders", "[]") ?: "[]")

        return (0 until array.length()).map { index ->
            val obj = array.getJSONObject(index)
            val linesArray = obj.getJSONArray("lines")

            HotelPurchaseOrder(
                id = obj.getString("id"),
                vendorId = obj.getString("vendorId"),
                vendorName = obj.getString("vendorName"),
                createdAtMillis = obj.getLong("createdAtMillis"),
                status = obj.optString("status", "DRAFT"),
                propertyId = obj.optString("propertyId").takeIf { it.isNotBlank() && it != "null" },
                lines = (0 until linesArray.length()).map { i ->
                    val line = linesArray.getJSONObject(i)
                    HotelPurchaseOrderLine(
                        itemId = line.getString("itemId"),
                        itemName = line.getString("itemName"),
                        quantity = line.getDouble("quantity"),
                        unit = line.getString("unit")
                    )
                }
            )
        }.sortedByDescending { it.createdAtMillis }
    }

    // A separate preference stores numbers, leaving the order JSON and database schema intact.
    private fun readNumbers(): Map<String, Long> {
        val json = JSONObject(prefs.getString("display_order_numbers_v1", "{}") ?: "{}")
        return json.keys().asSequence().associateWith { json.getLong(it) }
    }
    private fun numberJson(numbers: Map<String, Long>): String = JSONObject().apply {
        numbers.forEach { (id, number) -> put(id, number) }
    }.toString()

    fun displayNumbers(): Map<String, Long> = synchronized(numberLock) {
        val existing = readNumbers()
        val numbers = HotelPurchaseOrderNumberPolicy.allocate(existing, all())
        if (existing != numbers) {
            check(prefs.edit().putString("display_order_numbers_v1", numberJson(numbers)).commit()) {
                "Unable to save purchase order numbers"
            }
        }
        numbers
    }

    fun displayNumber(id: String): String = runCatching {
        synchronized(numberLock) { readNumbers()[id] ?: displayNumbers()[id] }
    }.getOrNull()?.let(HotelPurchaseOrderNumberPolicy::format) ?: "Order · ${id.take(8)}"

    fun save(order: HotelPurchaseOrder) = synchronized(numberLock) {
        val previousOrders = all()
        HotelPurchaseOrderPolicy.validateUpdate(previousOrders.firstOrNull { it.id == order.id }, order)

        val orders = previousOrders.filterNot { it.id == order.id } + order
        val array = JSONArray()

        orders.forEach { entry ->
            val lines = JSONArray()
            entry.lines.forEach { line ->
                lines.put(JSONObject().apply {
                    put("itemId", line.itemId)
                    put("itemName", line.itemName)
                    put("quantity", line.quantity)
                    put("unit", line.unit)
                })
            }

            array.put(JSONObject().apply {
                put("id", entry.id)
                put("vendorId", entry.vendorId)
                put("vendorName", entry.vendorName)
                put("createdAtMillis", entry.createdAtMillis)
                put("status", entry.status)
                entry.propertyId?.let { put("propertyId", it) }
                put("lines", lines)
            })
        }

        check(
            prefs.edit().putString("orders", array.toString())
                .putString("display_order_numbers_v1", numberJson(HotelPurchaseOrderNumberPolicy.allocate(readNumbers(), previousOrders + order)))
                .commit()
        ) {
            "Unable to save purchase order"
        }
    }

    private companion object { val numberLock = Any() }
}
