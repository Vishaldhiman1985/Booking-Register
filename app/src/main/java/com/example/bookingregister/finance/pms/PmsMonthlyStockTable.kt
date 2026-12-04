package com.example.bookingregister.finance.pms

import android.graphics.Color
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.bookingregister.finance.dev.FinanceUi
import com.example.bookingregister.finance.dev.HotelStockDepartmentPolicy

internal class PmsMonthlyStockTable(
    private val host: AppCompatActivity,
    private val preview: PmsStockPreview,
    private val editable: Boolean,
    private val drafts: Map<String, String>,
    private val owner: (PmsStockRow) -> String,
    private val matchesName: (PmsStockRow, String) -> Boolean,
    private val onOwnerChanged: ((PmsStockRow) -> Unit)?,
    private val onCountChanged: (String, String) -> Unit
) {
    private val edge = FinanceUi.referenceEdge
    private val muted = FinanceUi.muted
    private val surface = FinanceUi.surface

    fun header(): LinearLayout = row().apply {
        setPadding(dp(7), dp(10), dp(7), dp(10))
        setBackgroundColor(surface)
        val labels = listOf("Item" to 2.3f, "Open" to 1f, "Received" to 1f, "Close" to 1.15f, "Used" to 1f)
        labels.forEachIndexed { index, (value, weight) ->
            addView(text(value, 10f, bold = true, color = muted).apply {
                gravity = if (index == 0) Gravity.START else Gravity.CENTER
            }, width(weight))
        }
    }

    fun render(output: LinearLayout, department: String, query: String) {
        output.removeAllViews()
        val selection = preview.rows.filter {
            (department == HotelStockDepartmentPolicy.ALL || owner(it) == department) && matchesName(it, query.trim())
        }.groupBy(owner)
        if (selection.isEmpty()) {
            val message = if (preview.rows.isEmpty()) "No saved opening or received stock for this month." else "No matching items."
            output.addView(text(message, 13f, color = muted).apply {
                setPadding(dp(8), dp(13), dp(8), dp(13))
            })
        }
        HotelStockDepartmentPolicy.sorted(selection.keys).forEach { departmentName ->
            val lines = selection.getValue(departmentName)
            output.addView(text("$departmentName · ${lines.size} stock lines", 14f, true, FinanceUi.green).apply {
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = FinanceUi.shape(host, FinanceUi.mint, FinanceUi.mint)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            lines.sortedBy { it.name.lowercase(java.util.Locale.ROOT) }.forEach { line ->
                output.addView(stockLine(line))
                output.addView(View(host).apply { setBackgroundColor(edge) }, LinearLayout.LayoutParams(-1, dp(1)))
            }
        }
    }

    private fun stockLine(line: PmsStockRow): LinearLayout = row().apply {
        setPadding(dp(7), dp(11), dp(7), dp(11))
        addView(column().apply {
            addView(text(line.name, 12f, true))
            addView(text(line.unit, 10f, color = muted))
            onOwnerChanged?.let { change ->
                contentDescription = "Change department for ${line.name}"
                setOnClickListener { change(line) }
            }
        }, width(2.3f))
        val opening = if (preview.openingReady) format(line.opening) else "—"
        addView(number(opening), width(1f))
        addView(number(format(line.received)), width(1f))
        if (editable) {
            addView(EditText(host).apply {
                setSingleLine()
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                filters = arrayOf(InputFilter.LengthFilter(22))
                gravity = Gravity.CENTER
                textSize = 12f
                setPadding(dp(2), dp(8), dp(2), dp(8))
                background = FinanceUi.shape(host, Color.WHITE, edge, 8)
                hint = "—"
                setText(drafts[line.key].orEmpty())
                contentDescription = "Closing quantity for ${line.name}"
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) =
                        onCountChanged(line.key, s.toString())
                    override fun afterTextChanged(s: Editable?) = Unit
                })
            }, width(1.15f))
        } else addView(number(line.closing?.let(::format) ?: "—"), width(1.15f))
        val used = if (preview.closed) line.used?.let(::format) else null
        addView(number(used ?: "—", used != null), width(1f))
    }

    private fun format(value: Long) = PmsQuantity.format(value)
    private fun dp(value: Int) = (value * host.resources.displayMetrics.density + .5f).toInt()
    private fun row() = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun column() = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private fun width(weight: Float) = LinearLayout.LayoutParams(0, -2, weight)
    private fun text(value: String, size: Float, bold: Boolean = false, color: Int = FinanceUi.ink): TextView =
        FinanceUi.label(host, value, size, bold, color)
    private fun number(value: String, bold: Boolean = false) = text(value, 11f, bold).apply { gravity = Gravity.CENTER }
}
