package com.example.bookingregister.finance.pms

import android.app.DatePickerDialog
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.example.bookingregister.finance.dev.FinanceUi
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Original V25 month, financial year and custom-date controls. */
internal class PmsExpensePeriodPicker(
    private val host: AppCompatActivity,
    private val track: (AlertDialog) -> Unit
) {
    data class Selection(
        val mode: String, val month: YearMonth, val financialStart: Int,
        val from: LocalDate, val to: LocalDate
    ) {
        val label: String get() = when (mode) {
            "FY" -> "FY $financialStart-${(financialStart + 1).toString().takeLast(2)}"
            "Custom" -> from.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)) +
                " – " + to.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH))
            else -> month.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH))
        }
    }

    private val green = FinanceUi.green
    private val mint = FinanceUi.mint
    private val muted = FinanceUi.muted
    private val edge = FinanceUi.referenceEdge
    private val smallDate = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private fun dp(value: Int) = (host.resources.displayMetrics.density * value + .5f).toInt()
    private fun col() = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun gap(size: Int) = View(host).apply { layoutParams = LinearLayout.LayoutParams(1, dp(size)) }
    private fun fy() = LocalDate.now().let { if (it.monthValue >= 4) it.year else it.year - 1 }
    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        FinanceUi.label(host, value, size, bold, color)
    private fun button(value: String, selected: Boolean = false, click: () -> Unit): TextView =
        text(value, 12f, if (selected) Color.WHITE else green, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(40)
            setPadding(dp(8), dp(10), dp(8), dp(10))
            val fill = if (selected) green else mint
            background = FinanceUi.shape(host, fill, fill, 18)
            isFocusable = true
            setOnClickListener { click() }
        }

    fun render(parent: LinearLayout, p: Selection, change: (Selection) -> Unit) {
        val card = col().apply {
            background = FinanceUi.shape(host, mint, mint, 17)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val first = row()
        first.addView(text("▦", 22f, green, true), LinearLayout.LayoutParams(dp(29), -2))
        val toggle = row().apply {
            background = FinanceUi.shape(host, Color.WHITE, edge, 18)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        listOf("M" to "Month", "Y" to "FY").forEach { (symbol, mode) ->
            toggle.addView(button(symbol, p.mode == mode) {
                change(p.copy(mode = mode, financialStart = if (mode == "FY") fy() else p.financialStart))
            }, LinearLayout.LayoutParams(dp(42), dp(37)))
        }
        first.addView(toggle)
        first.addView(gap(8))
        val nav = row().apply { background = FinanceUi.shape(host, Color.WHITE, edge, 19) }
        nav.addView(button("‹") {
            when (p.mode) {
                "Month" -> change(p.copy(month = p.month.minusMonths(1)))
                "FY" -> change(p.copy(financialStart = (p.financialStart - 1).coerceAtLeast(2000)))
            }
        }, LinearLayout.LayoutParams(dp(34), dp(40)))
        nav.addView(text(p.label, if (p.mode == "Custom") 12f else 14f, green, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
        }, LinearLayout.LayoutParams(0, dp(40), 1f))
        val nextAllowed = when (p.mode) {
            "Month" -> p.month < YearMonth.now()
            "FY" -> p.financialStart < fy()
            else -> false
        }
        nav.addView(button("›") {
            if (nextAllowed) change(if (p.mode == "Month") p.copy(month = p.month.plusMonths(1))
                else p.copy(financialStart = p.financialStart + 1))
        }.apply {
            isEnabled = nextAllowed
            alpha = if (nextAllowed) 1f else .35f
        }, LinearLayout.LayoutParams(dp(34), dp(40)))
        first.addView(nav, LinearLayout.LayoutParams(0, -2, 1f))
        val wide = host.resources.configuration.screenWidthDp >= 380
        val custom = button(if (wide) "▦ Custom" else "▦  Custom dates", p.mode == "Custom") {
            customRange(p, change)
        }.apply { contentDescription = "Select custom dates" }
        if (wide) {
            first.addView(gap(6))
            first.addView(custom, LinearLayout.LayoutParams(dp(87), dp(40)))
        }
        card.addView(first)
        if (!wide) {
            card.addView(gap(6))
            card.addView(custom)
        }
        if (p.mode == "Custom") {
            card.addView(gap(5))
            card.addView(text("Custom range: ${p.label}", 10f, muted))
        }
        parent.addView(card)
        parent.addView(gap(12))
    }

    private fun customRange(p: Selection, change: (Selection) -> Unit) {
        val today = LocalDate.now()
        var from = if (p.mode == "Custom") p.from else today.withDayOfMonth(1)
        var to = if (p.mode == "Custom") p.to else today
        val form = col().apply { setPadding(dp(16), dp(8), dp(16), dp(7)) }
        form.addView(text("Search bills and activity between two dates.", 12f, muted))
        form.addView(gap(12))
        fun pick(date: LocalDate, done: (LocalDate) -> Unit) {
            DatePickerDialog(host, { _, year, month, day -> done(LocalDate.of(year, month + 1, day)) },
                date.year, date.monthValue - 1, date.dayOfMonth).apply {
                datePicker.maxDate = System.currentTimeMillis()
                show()
            }
        }
        val start = button("From: ${from.format(smallDate)}") {}
        start.setOnClickListener {
            pick(from) { from = it; start.text = "From: ${it.format(smallDate)}" }
        }
        val end = button("To: ${to.format(smallDate)}") {}
        end.setOnClickListener {
            pick(to) { to = it; end.text = "To: ${it.format(smallDate)}" }
        }
        form.addView(text("START DATE", 11f, muted, true))
        form.addView(start)
        form.addView(gap(13))
        form.addView(text("END DATE", 11f, muted, true))
        form.addView(end)
        form.addView(gap(8))
        val dialog = AlertDialog.Builder(host).setTitle("Custom dates").setView(form)
            .setNegativeButton("Cancel", null).setNeutralButton("Current month", null)
            .setPositiveButton("Apply", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (to < from || to > LocalDate.now()) {
                    Toast.makeText(host, "Choose a valid date range up to today", Toast.LENGTH_LONG).show()
                } else {
                    dialog.dismiss()
                    change(p.copy(mode = "Custom", from = from, to = to))
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                dialog.dismiss()
                change(p.copy(mode = "Month", month = YearMonth.now(), financialStart = fy()))
            }
        }
        track(dialog)
        dialog.show()
    }
}
