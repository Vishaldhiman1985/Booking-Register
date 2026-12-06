package com.example.bookingregister.finance.pms

import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import com.example.bookingregister.finance.dev.FinanceUi
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A read-only presentation of the existing issued salary and advance records. */
internal object PmsManpowerAccountSummary {
    data class Salaries(val issued: Long, val settled: Long, val due: Long)
    data class Advances(val paid: Long, val adjusted: Long, val available: Long)

    fun salaryCharges(snapshot: PmsPeopleSnapshot, month: YearMonth) =
        snapshot.charges.filter { it.kind in listOf("SALARY", "EXIT_BENEFIT") && it.period == month }

    fun salaries(snapshot: PmsPeopleSnapshot, month: YearMonth): Salaries {
        val charges = salaryCharges(snapshot, month)
        return Salaries(charges.sumOf { it.gross }, charges.sumOf { it.paid + it.governmentPaid },
            charges.sumOf { it.due + it.governmentDue })
    }

    fun advances(snapshot: PmsPeopleSnapshot): Advances {
        val recorded = snapshot.advances.filter { it.reversedOn == null }
        return Advances(recorded.sumOf { it.amount }, recorded.sumOf { it.amount - it.available },
            recorded.sumOf { it.available })
    }

    fun advanceStatus(advance: PmsAdvance) = when {
        advance.reversedOn != null -> "Reversed"
        advance.available == 0L -> "Fully adjusted"
        advance.available < advance.amount -> "Partly adjusted"
        else -> "Not yet adjusted"
    }
}

/** Property-wide account links and registers; all payment and staff actions are delegated. */
internal class PmsManpowerAccounts(private val host: AppCompatActivity) {
    private val ink = FinanceUi.ink
    private val muted = FinanceUi.muted
    private val green = FinanceUi.green
    private val red = Color.rgb(172, 41, 54)
    private val amber = Color.rgb(142, 91, 0)
    private val monthFormat = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)
    private val fullMonthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private fun dp(n: Int) = (n * host.resources.displayMetrics.density + .5f).toInt()
    private fun col() = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun text(value: String, size: Float, bold: Boolean = false, color: Int = ink) =
        FinanceUi.label(host, value, size, bold, color)
    private fun money(value: Long) = PmsFinanceLedger.money(value)
    private fun gap(n: Int) = View(host).apply { layoutParams = LinearLayout.LayoutParams(1, dp(n)) }
    private fun card(fill: Int = Color.WHITE, border: Int = FinanceUi.referenceEdge) = col().apply {
        background = FinanceUi.shape(host, fill, border, 14)
        setPadding(dp(13), dp(12), dp(13), dp(12))
    }

    fun overview(snapshot: PmsPeopleSnapshot, month: YearMonth, onSalaries: () -> Unit,
                 onAdvances: () -> Unit): View = col().apply {
        val salary = PmsManpowerAccountSummary.salaries(snapshot, month)
        val advance = PmsManpowerAccountSummary.advances(snapshot)
        val period = month.format(monthFormat)
        val salaryDetail = if (PmsManpowerAccountSummary.salaryCharges(snapshot, month).isEmpty()) "No bills issued · $period"
            else "Due on issued bills · $period"
        addView(row().apply {
            gravity = Gravity.TOP
            // In a wrap-content ScrollView, MATCH_PARENT tile heights can collapse the entire row.
            // Let each card measure its actual content before the vertical parent computes its height.
            addView(tile("Salary payments", money(salary.due), salaryDetail,
                Color.rgb(253, 237, 238), red, onSalaries), LinearLayout.LayoutParams(0, -2, 1f))
            addView(View(host), LinearLayout.LayoutParams(dp(8), 1))
            addView(tile("Staff advances", money(advance.available), "Not yet adjusted · All dates",
                Color.rgb(255, 247, 230), amber, onAdvances), LinearLayout.LayoutParams(0, -2, 1f))
        }, LinearLayout.LayoutParams(-1, -2))
        addView(gap(16))
    }

    private fun tile(title: String, amount: String, detail: String, fill: Int, color: Int, open: () -> Unit) =
        card(fill, fill).apply {
            minimumHeight = dp(112)
            addView(row().apply {
                addView(text(title, 13f, true), LinearLayout.LayoutParams(0, -2, 1f))
                addView(text("›", 20f, true, color))
            })
            addView(gap(5))
            addView(text(amount, 20f, true, color))
            addView(gap(3))
            addView(text(detail, 11f, color = muted))
            isFocusable = true
            contentDescription = "$title, $amount, $detail"
            setOnClickListener { open() }
        }

    private fun line(parent: LinearLayout, title: String, value: String, tint: Int = ink) {
        parent.addView(row().apply {
            setPadding(0, dp(4), 0, dp(4))
            addView(text(title, 13f, color = muted), LinearLayout.LayoutParams(0, -2, 1f))
            addView(text(value, 14f, true, tint))
        })
    }

    fun salaryPayments(parent: LinearLayout, snapshot: PmsPeopleSnapshot, month: YearMonth,
                       writable: Boolean, changeMonth: (YearMonth) -> Unit,
                       pay: (PmsCharge, Boolean) -> Unit, open: (PmsCharge) -> Unit) {
        parent.addView(card(Color.rgb(232, 247, 236), Color.rgb(232, 247, 236)).apply {
            addView(row().apply {
                fun arrow(symbol: String, enabled: Boolean, description: String, action: () -> Unit) =
                    text(symbol, 25f, true, if (enabled) green else muted).apply {
                        gravity = Gravity.CENTER
                        contentDescription = description
                        isEnabled = enabled
                        if (enabled) {
                            isFocusable = true
                            setOnClickListener { action() }
                        }
                    }
                addView(arrow("‹", true, "Previous payroll month") { changeMonth(month.minusMonths(1)) },
                    LinearLayout.LayoutParams(dp(44), dp(44)))
                addView(text(month.format(fullMonthFormat), 17f, true, green).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(0, -2, 1f))
                addView(arrow("›", month < YearMonth.now(), "Next payroll month") {
                    changeMonth(month.plusMonths(1).coerceAtMost(YearMonth.now()))
                }, LinearLayout.LayoutParams(dp(44), dp(44)))
            })
        })
        parent.addView(gap(10))
        val totals = PmsManpowerAccountSummary.salaries(snapshot, month)
        parent.addView(card().apply {
            addView(row().apply {
                listOf(Triple("Issued", totals.issued, ink), Triple("Settled", totals.settled, green),
                    Triple("Due", totals.due, red)).forEach { (title, amount, tint) ->
                    addView(col().apply {
                        addView(text(title, 12f, color = muted).apply { gravity = Gravity.CENTER })
                        addView(text(money(amount), 16f, true, tint).apply { gravity = Gravity.CENTER })
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
            })
            addView(gap(8))
            addView(text("Issued salary bills and final settlements for this month. Settled includes advances already adjusted.", 11f, color = muted))
        })
        parent.addView(gap(14))
        val charges = PmsManpowerAccountSummary.salaryCharges(snapshot, month)
            .sortedWith(compareBy<PmsCharge> { it.due + it.governmentDue <= 0L }.thenBy { it.name.lowercase(Locale.ROOT) })
        parent.addView(text("Salary bills", 16f, true))
        parent.addView(gap(8))
        if (charges.isEmpty()) parent.addView(card().apply {
            addView(text("No salary bills issued for ${month.format(monthFormat)}.", 14f, true))
            addView(gap(4))
            addView(text("Open a staff profile to check attendance or review a salary slip.", 12f, color = muted))
        })
        charges.forEach { charge ->
            parent.addView(card().apply {
                addView(row().apply {
                    addView(col().apply {
                        addView(text(charge.name, 16f, true))
                        addView(text(if (charge.kind == "EXIT_BENEFIT") "Final settlement" else "Salary", 12f, color = muted))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(text("›", 22f, color = muted))
                    isFocusable = true
                    contentDescription = "Open account: ${charge.name}"
                    setOnClickListener { open(charge) }
                })
                addView(gap(5))
                line(this, "Issued", money(charge.gross))
                line(this, "Settled", money(charge.paid + charge.governmentPaid), green)
                if (charge.allocated > 0) line(this, "Advance included in settled", money(charge.allocated))
                line(this, "Amount due", money(charge.due), if (charge.due > 0) red else green)
                if (charge.government > 0) line(this, "RCM due", money(charge.governmentDue), red)
                addView(text("Due date: ${charge.dueDate.format(dateFormat)}", 12f, color = muted))
                if (writable && charge.due > 0) addView(FinanceUi.action(host, "Record payment", true) { pay(charge, false) })
                if (writable && charge.governmentDue > 0) addView(FinanceUi.action(host, "Record RCM payment") { pay(charge, true) })
            })
            parent.addView(gap(8))
        }
    }

    fun advances(parent: LinearLayout, snapshot: PmsPeopleSnapshot, open: (PmsAdvance) -> Unit) {
        val totals = PmsManpowerAccountSummary.advances(snapshot)
        parent.addView(card(Color.rgb(255, 247, 230), Color.rgb(255, 247, 230)).apply {
            addView(text("Not yet adjusted", 13f, true, amber))
            addView(text(money(totals.available), 25f, true, amber))
            addView(text("All dates · Current recorded balance", 12f, color = muted))
            addView(gap(7))
            line(this, "Advances paid", money(totals.paid))
            line(this, "Already adjusted", money(totals.adjusted))
            addView(text("Advances are adjusted against salary when eligible. They are not a second salary payment.", 11f, color = muted))
        })
        parent.addView(gap(14))
        parent.addView(text("Advance history", 16f, true))
        parent.addView(gap(8))
        if (snapshot.advances.isEmpty()) parent.addView(card().apply {
            addView(text("No advances recorded.", 14f, true))
            addView(text("Open a staff profile to record an advance.", 12f, color = muted))
        })
        snapshot.advances.sortedByDescending { it.date }.forEach { advance ->
            parent.addView(card().apply {
                addView(row().apply {
                    addView(text(advance.name, 16f, true), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(text(money(advance.amount), 16f, true))
                    addView(text("  ›", 22f, color = muted))
                })
                addView(gap(3))
                addView(text("${advance.date.format(dateFormat)} · ${advance.method}", 12f, color = muted))
                val status = PmsManpowerAccountSummary.advanceStatus(advance)
                addView(text(if (advance.reversedOn == null && advance.available > 0) "$status · ${money(advance.available)} left" else status,
                    13f, true, if (advance.reversedOn != null) muted else if (advance.available > 0) amber else green))
                isFocusable = true
                contentDescription = "Open advance: ${advance.name}, ${money(advance.amount)}, $status"
                setOnClickListener { open(advance) }
            })
            parent.addView(gap(8))
        }
    }
}
