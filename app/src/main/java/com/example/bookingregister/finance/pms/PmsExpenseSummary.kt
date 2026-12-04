package com.example.bookingregister.finance.pms

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.example.bookingregister.finance.dev.FinanceUi
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Original V25 bill summary and tasks, with amounts projected from the selected property. */
internal class PmsExpenseSummary(private val host: AppCompatActivity) {
    data class Amounts(val billed: Long, val settled: Long, val vendorDue: Long, val staffDue: Long, val taxDue: Long)
    data class Advances(val asOf: LocalDate, val vendor: Long, val staff: Long?)

    private val ink = FinanceUi.ink
    private val muted = FinanceUi.muted
    private val green = FinanceUi.green
    private val red = Color.rgb(191, 38, 48)
    private val amber = Color.rgb(164, 104, 0)
    private val blue = Color.rgb(22, 110, 195)
    private val date = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private fun dp(value: Int) = (host.resources.displayMetrics.density * value + .5f).toInt()
    private fun col() = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun gap(size: Int) = View(host).apply { layoutParams = LinearLayout.LayoutParams(1, dp(size)) }
    private fun separator() = View(host).apply {
        setBackgroundColor(Color.rgb(235, 238, 241))
        layoutParams = LinearLayout.LayoutParams(-1, dp(1))
    }
    private fun text(value: String, size: Float, color: Int = ink, bold: Boolean = false) =
        FinanceUi.label(host, value, size, bold, color)
    private fun money(paise: Long) = PmsFinanceLedger.money(paise)

    fun render(
        period: String, amounts: Amounts, advances: Advances, pending: Int,
        onDues: () -> Unit, onPending: () -> Unit, onAdvances: () -> Unit
    ) = col().apply {
        background = FinanceUi.shape(host, Color.WHITE, FinanceUi.referenceEdge, 18)
        setPadding(dp(12), dp(15), dp(12), dp(15))
        elevation = dp(2).toFloat()
        val due = Math.addExact(Math.addExact(amounts.vendorDue, amounts.staffDue), amounts.taxDue)
        addView(row().apply {
            addView(stat("Total Bills", amounts.billed, ink, "▤"), LinearLayout.LayoutParams(0, -2, 1f))
            addView(separator(), LinearLayout.LayoutParams(dp(1), dp(64)))
            addView(stat("Settled", amounts.settled, green, "✓"), LinearLayout.LayoutParams(0, -2, 1f))
            addView(separator(), LinearLayout.LayoutParams(dp(1), dp(64)))
            addView(stat("Dues", due, red, "!", onDues), LinearLayout.LayoutParams(0, -2, 1.1f))
        })
        addView(gap(12))
        addView(text("${money(amounts.vendorDue)} vendor  +  ${money(amounts.staffDue)} salary  +  ${money(amounts.taxDue)} rent GST / RCM",
            11f, muted).apply { gravity = Gravity.CENTER; maxLines = 3 })
        addView(gap(14))
        addView(separator())
        addView(gap(13))
        val available = advances.staff?.let { money(Math.addExact(advances.vendor, it)) + " available" }
            ?: "Vendor ${money(advances.vendor)} · Staff —"
        addView(row().apply {
            addView(attention("Pending Quantities", "$pending pending - All periods", blue,
                Color.rgb(232, 244, 255), "▣", onPending), LinearLayout.LayoutParams(0, -2, 1f))
            addView(View(host), LinearLayout.LayoutParams(dp(8), 1))
            addView(attention("Advance paid", available, amber,
                Color.rgb(255, 247, 230), "◉", onAdvances), LinearLayout.LayoutParams(0, -2, 1f))
        })
        addView(gap(8))
        addView(text("Advances as of ${advances.asOf.format(date)}: Vendors ${money(advances.vendor)}  ·  Staff ${advances.staff?.let(::money) ?: "—"}",
            10f, muted))
        addView(gap(5))
        addView(text("$period · Bill settlements and dues are current as of today; tax is separate from Total Bills.", 10f, muted))
    }

    private fun stat(label: String, amount: Long, tint: Int, icon: String, onClick: (() -> Unit)? = null) = col().apply {
        setPadding(dp(5), dp(11), dp(4), dp(10))
        if (onClick != null) background = FinanceUi.shape(host, Color.rgb(255, 237, 237), Color.rgb(255, 207, 207), 13)
        addView(text(icon, 17f, tint, true).apply { gravity = Gravity.CENTER })
        addView(gap(4))
        addView(text(label + if (onClick == null) "" else "  ›", 11f, if (onClick == null) muted else tint, true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
        })
        addView(text(money(amount), if (host.resources.configuration.screenWidthDp < 380) 13f else 15f, tint, true)
            .apply { gravity = Gravity.CENTER; maxLines = 2 })
        if (onClick != null) {
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun attention(title: String, detail: String, color: Int, fill: Int, icon: String, onClick: () -> Unit) =
        row().apply {
            background = FinanceUi.shape(host, fill, fill, 13)
            setPadding(dp(9), dp(12), dp(8), dp(12))
            addView(text(icon, 22f, color, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(27), -2))
            addView(col().apply {
                addView(text(title, 12f, ink, true).apply { maxLines = 2 })
                addView(gap(3))
                addView(text(detail, 11f, muted).apply { maxLines = 2 })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(text("›", 21f, color), LinearLayout.LayoutParams(dp(13), -2))
            isFocusable = true
            setOnClickListener { onClick() }
        }
}
