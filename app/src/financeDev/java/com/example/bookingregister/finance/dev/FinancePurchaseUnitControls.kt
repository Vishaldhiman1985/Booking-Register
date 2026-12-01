package com.example.bookingregister.finance.dev

import android.content.Context
import android.graphics.Color
import android.widget.PopupMenu
import android.widget.TextView
import org.json.JSONObject

/** Stable per-item defaults; existing item/receipt/order databases and stock units are untouched. */
internal class FinancePurchaseUnitPreferences(context: Context) {
    private val prefs = FinanceStorage.prefs(context, "finance_dev_purchase_unit_preferences_v1", Context.MODE_PRIVATE)
    private val defaults by lazy {
        context.assets.open("finance_purchase_unit_defaults_v1.json").bufferedReader(Charsets.UTF_8).use {
            JSONObject(it.readText())
        }
    }

    fun preferred(item: HotelPurchaseItem): String = preferred(item.id, item.unit)

    fun preferred(itemId: String, stock: String): String {
        val override = prefs.getString(itemId, null)
        if (!override.isNullOrBlank()) return override
        val entry = defaults.optJSONObject(itemId)
        // Respect device-specific stock-unit edits made before this update.
        return if (entry != null && entry.optString("stock") == stock) entry.optString("purchase", stock) else stock
    }

    fun save(itemId: String, unit: String) {
        require(unit.isNotBlank()) { "Select a purchase unit" }
        check(prefs.edit().putString(itemId, unit).commit()) { "Could not save purchase unit" }
    }

    fun physical(item: HotelPurchaseItem): Boolean =
        item.unit != "service" && preferred(item) != "service"
}

/** The only purchase-unit control: an inline label with a short drop-down menu. */
internal object FinancePurchaseUnitSelector {
    fun bind(view: TextView, stockUnit: String, initialUnit: String, onSelected: (String) -> Unit) {
        fun display(unit: String) {
            view.text = "$unit ▾"
            view.contentDescription = "Purchase unit: $unit. Change unit"
        }
        display(initialUnit)
        view.setTextColor(Color.rgb(0, 115, 46))
        view.minHeight = (28 * view.resources.displayMetrics.density).toInt()
        view.isClickable = true
        view.isFocusable = true
        view.setOnClickListener {
            val menu = PopupMenu(view.context, view)
            FinancePurchaseUnitPolicy.options(stockUnit, initialUnit).forEach { unit ->
                menu.menu.add(unit)
            }
            menu.setOnMenuItemClickListener { item ->
                val unit = item.title.toString()
                display(unit)
                onSelected(unit)
                true
            }
            menu.show()
        }
    }
}
