package com.example.bookingregister.finance.pms

import android.content.Context
import android.graphics.Color
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import androidx.core.widget.doAfterTextChanged
import com.example.bookingregister.finance.dev.FinanceUi

/** Original receiving controls over the outstanding quantities of a property order. */
internal class PmsPurchaseReceivingForm(
    private val context: Context,
    private val order: PmsPurchaseOrder,
    private val onSummary: (Boolean) -> Unit
) {
    private enum class Delivery { FULL, MISSING, PARTIAL, UNAVAILABLE }
    private val first = order.status == "PENDING_DELIVERY"
    private val summary = column().apply {
        background = FinanceUi.shape(context, surface, surface, 16)
        setPadding(dp(12), dp(12), dp(12), dp(12))
    }
    val view = column()
    private val entries = order.lines.filter { it.outstanding > 0 }.associateWith {
        Entry(it, if (first) Delivery.FULL else Delivery.MISSING)
    }

    init {
        view.addView(FinanceUi.label(context, if (first) "Ordered items" else "Ordered items · remaining quantities", 16f, true))
        gap(view, 8)
        entries.forEach { (line, entry) ->
            view.addView(row().apply {
                setPadding(0, dp(9), 0, dp(9))
                addView(column().apply {
                    addView(FinanceUi.label(context, line.name, 15f, true))
                    addView(FinanceUi.label(context, "${PmsQuantity.format(line.quantity)} ${line.unit}", 12f, color = FinanceUi.muted))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (first) {
                    val toggle = pill("✓", "Received ${line.name}")
                    val short = pill("Short", "Short quantity for ${line.name}")
                    fun refresh(next: Delivery) {
                        entry.update(next)
                        toggle.text = if (next == Delivery.MISSING) "✕" else "✓"
                        toggle.contentDescription = "${if (next == Delivery.MISSING) "Missing" else "Received"} ${line.name}"
                        toggle.setTextColor(if (next == Delivery.MISSING) FinanceUi.red else FinanceUi.green)
                        val fill = if (next == Delivery.MISSING) 0xFFFFF0EE.toInt() else FinanceUi.mint
                        toggle.background = FinanceUi.shape(context, fill, fill, 16)
                    }
                    toggle.setOnClickListener { refresh(if (entry.selection == Delivery.FULL) Delivery.MISSING else Delivery.FULL) }
                    short.setOnClickListener { refresh(if (entry.selection == Delivery.PARTIAL) Delivery.FULL else Delivery.PARTIAL) }
                    addView(toggle, LinearLayout.LayoutParams(dp(46), -2))
                    addView(short, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
                }
            })
            if (first) view.addView(entry.quantity, LinearLayout.LayoutParams(dp(130), -2).apply { gravity = Gravity.END })
            view.addView(View(context).apply { setBackgroundColor(FinanceUi.edge) }, LinearLayout.LayoutParams(-1, dp(1)))
        }
        if (!first) addOutstanding()
        gap(view, 14)
        view.addView(summary)
        refreshSummary()
    }

    fun values(): List<Map<String, Any>> = entries.map { (line, entry) ->
        val actual = entry.received()
        require(actual <= line.outstanding) { "${line.name}: exceeds outstanding" }
        mapOf("itemId" to line.itemId, "received" to actual, "unavailable" to (entry.selection == Delivery.UNAVAILABLE))
    }

    fun complete(): Boolean = entries.values.all { entry ->
        entry.selection == Delivery.UNAVAILABLE || runCatching { entry.received() == entry.line.outstanding }.getOrDefault(false)
    }

    private fun addOutstanding() {
        gap(view, 14)
        view.addView(FinanceUi.label(context, "Review outstanding items", 17f, true))
        gap(view, 5)
        view.addView(FinanceUi.label(context, "Select an action for each issue, then confirm your update.", 12f, color = FinanceUi.muted))
        val labels = listOf("Pending — send later", "Received remaining", "Partially received", "Not Available")
        val modes = listOf(Delivery.MISSING, Delivery.FULL, Delivery.PARTIAL, Delivery.UNAVAILABLE)
        entries.forEach { (line, entry) ->
            gap(view, 8)
            view.addView(FinanceUi.card(context).apply {
                background = FinanceUi.shape(context, surface)
                addView(FinanceUi.label(context, line.name, 15f, true))
                addView(FinanceUi.label(context, "Remaining ${PmsQuantity.format(line.outstanding)} ${line.unit}", 12f, color = FinanceUi.muted))
                addView(Spinner(context).apply {
                    contentDescription = "Delivery action for ${line.name}"
                    adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, labels)
                    onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
                        override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                            entry.update(modes[position])
                        }
                    }
                }, LinearLayout.LayoutParams(-1, dp(48)))
                addView(entry.quantity)
            })
        }
    }

    private fun refreshSummary() {
        val remaining = entries.values.mapNotNull { entry ->
            val line = entry.line
            val left = runCatching { line.outstanding - entry.received() }.getOrNull()
            when {
                left == null || left < 0 -> "${line.name} · enter received quantity"
                left == 0L -> null
                entry.selection == Delivery.UNAVAILABLE -> "${line.name} · ${PmsQuantity.format(left)} ${line.unit} not available"
                else -> "${line.name} · ${PmsQuantity.format(left)} ${line.unit} pending"
            }
        }
        summary.removeAllViews()
        summary.addView(FinanceUi.label(context, if (remaining.isEmpty()) "All items accounted for" else "Delivery issues", 15f, true))
        remaining.forEach { summary.addView(FinanceUi.label(context, it, 13f)) }
        onSummary(complete())
    }

    private inner class Entry(val line: PmsPurchaseLine, var selection: Delivery) {
        val quantity = EditText(context).apply {
            hint = "Received now (${line.unit})"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            filters = arrayOf(InputFilter.LengthFilter(18))
            setSingleLine(true)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = FinanceUi.shape(context, radius = 10)
            visibility = View.GONE
            doAfterTextChanged { refreshSummary() }
        }

        fun update(selection: Delivery) {
            this.selection = selection
            quantity.visibility = if (selection == Delivery.PARTIAL) View.VISIBLE else View.GONE
            refreshSummary()
        }

        fun received() = when (selection) {
            Delivery.FULL -> line.outstanding
            Delivery.MISSING, Delivery.UNAVAILABLE -> 0L
            Delivery.PARTIAL -> PmsQuantity.parse(quantity.text.toString(), allowZero = true)
        }
    }

    private fun pill(value: String, description: String) = FinanceUi.label(context, value, 13f, true, FinanceUi.green).apply {
        gravity = Gravity.CENTER
        contentDescription = description
        minimumHeight = dp(42)
        setPadding(dp(9), 0, dp(9), 0)
        background = FinanceUi.shape(context, FinanceUi.mint, FinanceUi.mint, 16)
    }
    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun gap(box: LinearLayout, size: Int) = box.addView(View(context), LinearLayout.LayoutParams(1, dp(size)))
    private fun dp(size: Int) = (context.resources.displayMetrics.density * size + .5f).toInt()

    private companion object {
        val surface = Color.rgb(248, 250, 250)
    }
}
