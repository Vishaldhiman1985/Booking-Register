package com.example.bookingregister.finance.dev

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import org.json.JSONObject

/** Stable per-item defaults; existing item/receipt/order databases and stock units are untouched. */
internal class FinancePurchaseUnitPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("finance_dev_purchase_unit_preferences_v1", Context.MODE_PRIVATE)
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

/**
 * Every confirmed value remains in the existing stock unit. Packaging conversions require
 * the actual measured contents; no default bottle/packet weights are assumed.
 */
internal object FinancePurchaseQuantityDialog {
    fun show(
        activity: Activity,
        name: String,
        stock: String,
        preferred: String,
        current: Double,
        onConfirm: (Double) -> Unit
    ) {
        val policy = FinancePurchaseUnitPolicy
        val options = policy.options(stock, preferred)
        // A previously entered canonical quantity must not be silently reinterpreted.
        val initial = if (current > 0 && policy.displayedQuantity(current, stock, preferred) == null) stock
            else preferred.takeIf { it in options } ?: stock
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        fun caption(label: String) = TextView(activity).apply { text = label; textSize = 14f }
        fun number(hintText: String) = EditText(activity).apply {
            hint = hintText
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true)
            setSelectAllOnFocus(true)
        }
        val quantity = number("Quantity")
        val factor = number("Actual amount")
        val factorLabel = caption("")
        val stockNotice = caption("Stock is recorded in $stock. Existing stock and past purchases stay unchanged.")
        val preview = caption("")
        val spinner = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, options)
            setSelection(options.indexOf(initial).coerceAtLeast(0))
        }
        root.addView(caption("Purchase unit"))
        root.addView(spinner)
        root.addView(caption("Quantity purchased"))
        root.addView(quantity)
        root.addView(factorLabel)
        root.addView(factor)
        root.addView(preview)
        root.addView(stockNotice)
        if (preferred == "service" && stock != "service")
            root.addView(caption("For a service charge, record an expense without stock. Only enter a quantity here for physical goods."))
        var chosen = initial
        fun updatePreview() {
            val result = runCatching { policy.stockQuantity(quantity.text.toString(), chosen, stock, factor.text.toString()) }.getOrNull()
            preview.text = result?.let { "Recorded stock quantity: ${policy.format(it)} $stock" } ?: "Enter the quantity and actual contents, if required."
        }
        fun configure(unit: String) {
            chosen = unit
            val exact = policy.exactFactor(unit, stock)
            factorLabel.text = "How many $stock in one $unit? Enter the actual contents."
            factorLabel.visibility = if (exact == null) View.VISIBLE else View.GONE
            factor.visibility = factorLabel.visibility
            factor.setText("")
            quantity.setText(if (current > 0 && exact != null)
                policy.displayedQuantity(current, stock, unit)?.let(policy::format).orEmpty() else "")
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { updatePreview() }
            override fun afterTextChanged(s: Editable?) = Unit
        }
        quantity.addTextChangedListener(watcher)
        factor.addTextChangedListener(watcher)
        configure(initial)
        updatePreview()
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val unit = options[position]
                if (unit != chosen) configure(unit)
            }
        }
        val dialog = AlertDialog.Builder(activity).setTitle(name)
            .setView(ScrollView(activity).apply { addView(root) })
            .setNegativeButton("Cancel", null)
            .setNeutralButton("Remove", null)
            .setPositiveButton("Confirm", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                onConfirm(0.0); dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    val canonical = policy.stockQuantity(quantity.text.toString(), chosen, stock, factor.text.toString())
                    onConfirm(canonical)
                    dialog.dismiss()
                } catch (error: IllegalArgumentException) {
                    quantity.error = error.message ?: "Check the quantity"
                }
            }
        }
        dialog.show()
    }
}
