package com.example.bookingregister.finance.pms

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.bookingregister.finance.dev.FinanceUi
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/** The Finance V25 Payments & Dues presentation. The host owns the posted records and writes. */
internal class PmsPayeeDuesScreen(private val activity: AppCompatActivity) {
    data class Bill(
        val id: String, val title: String, val period: YearMonth, val date: LocalDate,
        val dueDate: LocalDate, val due: Long
    )

    data class Payee(
        val name: String, val staff: Boolean, val bills: List<Bill>,
        val pay: (() -> Unit)? = null
    ) {
        val due get() = bills.fold(0L) { sum, bill -> Math.addExact(sum, bill.due) }
    }

    private val red = Color.rgb(186, 40, 54)
    private val muted = FinanceUi.muted
    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density + .5f).toInt()
    private fun col() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun gap(value: Int) = View(activity).apply { layoutParams = LinearLayout.LayoutParams(1, dp(value)) }
    private fun shape(fill: Int, border: Int = fill) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(14).toFloat()
        setStroke(dp(1), border)
    }
    private fun label(value: String, size: Float = 13f, bold: Boolean = false, color: Int = FinanceUi.ink) =
        TextView(activity).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }
    private fun card() = col().apply {
        setPadding(dp(13), dp(13), dp(13), dp(13))
        background = shape(Color.WHITE, FinanceUi.referenceEdge)
    }
    private fun action(title: String, click: () -> Unit) = label(title, 13f, true, Color.WHITE).apply {
        gravity = Gravity.CENTER
        minHeight = dp(43)
        setPadding(dp(13), dp(11), dp(13), dp(11))
        background = shape(FinanceUi.green)
        isClickable = true
        isFocusable = true
        setOnClickListener { click() }
    }
    private fun money(value: Long) = PmsFinanceLedger.money(value)

    fun render(
        parent: LinearLayout, groups: List<Payee>, unassignedDue: Long,
        taxCount: Int, taxDue: Long, onTax: () -> Unit
    ) {
        val payeeDue = groups.fold(0L) { sum, payee -> Math.addExact(sum, payee.due) }
        val total = Math.addExact(Math.addExact(payeeDue, taxDue), unassignedDue)
        parent.addView(label("Lifetime unpaid balances · As of today", 12f, false, muted))
        parent.addView(gap(12))
        parent.addView(card().apply {
            addView(label("TOTAL OUTSTANDING", 11f, true, muted))
            addView(gap(5))
            addView(label(money(total), 27f, true, red))
            addView(label("Vendors & staff ${money(payeeDue)}  ·  GST/RCM ${money(taxDue)}", 11f, false, muted))
            if (unassignedDue > 0L) addView(label("Unassigned payee review ${money(unassignedDue)}", 11f, true, red))
        })
        parent.addView(gap(15))
        parent.addView(label("VENDORS & MANPOWER", 12f, true, muted))
        parent.addView(gap(8))
        if (groups.isEmpty()) parent.addView(label("No open vendor or salary bills.", 13f, false, muted))
        groups.sortedBy { it.name.lowercase(Locale.ROOT) }.forEach { group ->
            parent.addView(card().apply {
                addView(row().apply {
                    addView(col().apply {
                        addView(label(group.name, 15f, true))
                        addView(label("${if (group.staff) "Manpower" else "Vendor"} · ${group.bills.size} open bill(s)", 11f, false, muted))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(label(money(group.due), 17f, true, red))
                })
                addView(gap(8))
                group.bills.sortedWith(compareBy<Bill> { it.date }.thenBy { it.dueDate }.thenBy { it.id }).forEach { bill ->
                    addView(row().apply {
                        addView(label("${bill.title} · ${bill.period}", 11f, false, muted),
                            LinearLayout.LayoutParams(0, -2, 1f))
                        addView(label(money(bill.due), 11f, true))
                    })
                    addView(gap(4))
                }
                group.pay?.let { pay ->
                    addView(gap(6))
                    addView(action("Pay ${group.name}  ›", pay))
                }
            })
            parent.addView(gap(9))
        }
        if (unassignedDue > 0L) {
            parent.addView(card().apply {
                addView(label("Unassigned payee · ${money(unassignedDue)}", 14f, true, red))
                addView(label("Assign a valid payee in the original bill before recording payment.", 12f, false, muted))
            })
            parent.addView(gap(9))
        }
        if (taxDue > 0L) parent.addView(card().apply {
            addView(label("Rent GST / RCM", 15f, true))
            addView(label("$taxCount outstanding tax obligation(s) · ${money(taxDue)}", 12f, false, muted))
            addView(gap(8))
            addView(action("Open tax payment details  ›", onTax))
        })
        parent.addView(gap(15))
        parent.addView(label("This records a payment in Finance. The payment itself is made outside the app.", 11f, false, muted))
        parent.addView(gap(90))
    }
}
