package com.example.bookingregister.finance.pms

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.bookingregister.finance.dev.FinanceUi
import com.example.bookingregister.finance.pms.PmsVendorStatement.Account

/** Original Finance V25 vendor UI backed by a verified, property-scoped snapshot. */
internal class PmsVendorDirectory(
    private val activity: AppCompatActivity,
    private val accounts: List<Account>,
    private val activeContracts: Int?,
    private val writable: Boolean,
    private val selectedVendor: String?,
    private val onOpen: (String?) -> Unit,
    private val onAdd: () -> Unit,
    private val onEdit: (String) -> Unit,
    private val onArchive: (String) -> Unit,
    private val onRecurringContracts: () -> Unit,
    private val onPay: (String) -> Unit,
    private val onRecordAdvance: (String) -> Unit,
    private val onAllocateAdvance: (PmsVendorAdvance) -> Unit,
    private val onShare: (String) -> Unit,
    private val onDownload: (String, String) -> Unit
) {
    private val forest = FinanceUi.green
    private val ink = FinanceUi.ink
    private val muted = FinanceUi.muted
    private val danger = Color.rgb(181, 47, 55)
    private val pale = Color.rgb(243, 247, 245)
    private fun dp(n: Int) = (activity.resources.displayMetrics.density * n + .5f).toInt()
    private fun col() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun space(n: Int) = View(activity).apply { layoutParams = LinearLayout.LayoutParams(1, dp(n)) }
    private fun label(value: String, size: Float = 13f, bold: Boolean = false, color: Int = ink) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
    }
    private fun card() = col().apply {
        background = GradientDrawable().apply {
            setColor(Color.WHITE); cornerRadius = dp(14).toFloat()
            setStroke(dp(1), FinanceUi.referenceEdge)
        }
        setPadding(dp(12), dp(12), dp(12), dp(12))
    }
    private fun button(value: String, action: () -> Unit) = label(value, 13f, true, forest).apply {
        background = GradientDrawable().apply { setColor(pale); cornerRadius = dp(10).toFloat() }
        setPadding(dp(13), dp(13), dp(13), dp(13))
        gravity = Gravity.CENTER
        isClickable = true; isFocusable = true; setOnClickListener { action() }
    }
    private fun money(paise: Long): String {
        val raw = java.math.BigDecimal.valueOf(paise, 2).toPlainString()
        val digits = raw.removePrefix("-").substringBefore(".")
        val head = digits.dropLast(3)
        val grouped = if (head.isEmpty()) digits else
            head.reversed().chunked(2).map { it.reversed() }.asReversed().joinToString(",") +
                "," + digits.takeLast(3)
        val cents = if (paise % 100L == 0L) "" else "." + raw.substringAfter(".")
        return (if (paise < 0L) "-₹" else "₹") + grouped + cents
    }
    fun render(parent: LinearLayout) {
        parent.removeAllViews()
        try {
            val all = accounts
            val selected = all.firstOrNull { it.id == selectedVendor }
            if (selectedVendor != null && selected != null) vendor(parent, selected)
            else directory(parent, all)
        } catch (error: Exception) {
            parent.addView(label("Vendor records could not be loaded: ${error.message ?: "Review the ledger"}", 14f, true, danger))
        }
    }

    private fun directory(parent: LinearLayout, all: List<Account>) {
        parent.addView(row().apply {
            addView(col().apply {
                addView(label("Suppliers and landlords", 12f, false, muted))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (writable) addView(button("+ Add vendor", onAdd))
        })
        parent.addView(space(13))
        val search = EditText(activity).apply {
            hint = "Search vendors"; setSingleLine(true); textSize = 15f
        }
        parent.addView(search)
        parent.addView(space(9))
        val list = col()
        parent.addView(list)
        fun display(query: String) {
            list.removeAllViews()
            val matching = all.filter { it.name.contains(query.trim(), true) }
            list.addView(label("${matching.size} vendors", 12f, true, muted))
            list.addView(space(8))
            if (matching.isEmpty()) list.addView(label("No matching vendors. Use Add vendor above.", 13f, false, muted))
            matching.forEach { account ->
                list.addView(card().apply {
                    addView(row().apply {
                        addView(col().apply {
                            addView(label(account.name, 15f, true))
                            addView(label(if (account.archived) "Archived" else if (account.registered) "Registered vendor" else "Historical payee",
                                11f, false, muted))
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(col().apply {
                            gravity = Gravity.END
                            addView(label(if (account.due > 0L) "Due ${money(account.due)}" else "No dues", 13f, true,
                                if (account.due > 0L) danger else forest).apply { gravity = Gravity.END })
                            if (account.advances > 0) addView(label("Advance ${money(account.advances)}", 11f, false, forest))
                        })
                    })
                    contentDescription = "Open ${account.name} vendor ledger"
                    isClickable = true; isFocusable = true
                    setOnClickListener { onOpen(account.id) }
                })
                list.addView(space(8))
            }
        }
        display("")
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { display(s?.toString().orEmpty()) }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        parent.addView(space(13))
        parent.addView(card().apply {
            addView(row().apply {
                addView(col().apply {
                    addView(label("Recurring Contracts", 16f, true))
                    addView(label("Rent and other regular vendor agreements", 11f, false, muted))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(label(if (activeContracts == null) "Open  ›"
                    else "$activeContracts Contracts  ›", 12f, true, forest))
            })
            isClickable = true; isFocusable = true
            contentDescription = "Open recurring contracts"
            setOnClickListener { onRecurringContracts() }
        })
        parent.addView(space(16))
    }

    private fun vendor(parent: LinearLayout, account: Account) {
        parent.addView(button("‹ All vendors") { onOpen(null) })
        parent.addView(space(12))
        parent.addView(label(account.name, 21f, true))
        parent.addView(label(if (account.registered) "Registered supplier" else "Historical payee · Master missing", 12f, false, muted))
        parent.addView(space(12))
        parent.addView(card().apply {
            addView(label("Vendor balance", 12f, false, muted))
            addView(label("Outstanding ${money(account.due)}", 20f, true, if (account.due > 0) danger else forest))
            addView(label("Advance available ${money(account.advances)}", 13f, true, forest))
            addView(label("Total recorded bills ${money(account.billed)}", 12f, false, muted))
        })
        parent.addView(space(10))
        parent.addView(row().apply {
            addView(button("Pay vendor") { onPay(account.id) }.apply { isEnabled = writable && account.registered }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(space(7))
            addView(button("Edit categories") { onEdit(account.id) }.apply { isEnabled = writable && account.registered }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        parent.addView(space(8))
        if (writable && account.registered && !account.archived) {
            parent.addView(button("+ Record vendor advance") { onRecordAdvance(account.id) })
            parent.addView(space(8))
        }
        if (writable && account.registered) {
            parent.addView(button(if (account.archived) "Restore vendor" else "Archive vendor") { onArchive(account.id) })
            parent.addView(space(8))
        }
        parent.addView(row().apply {
            addView(button("Share ledger") { onShare(PmsVendorStatement.shareText(account, ::money)) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(space(7))
            addView(button("Download CSV") { val (name, content) = PmsVendorStatement.csv(account); onDownload(name, content) }, LinearLayout.LayoutParams(0, -2, 1f))
        })
        val openAdvances = account.openAdvances
        if (openAdvances.isNotEmpty()) {
            parent.addView(space(14))
            parent.addView(label("Available vendor advances", 16f, true))
            parent.addView(label("Allocate an existing advance to a bill without recording another payment.", 11f, false, muted))
            parent.addView(space(8))
            openAdvances.forEach { advance ->
                parent.addView(card().apply {
                    addView(row().apply {
                        addView(col().apply {
                            addView(label("Advance - ${advance.date}", 13f, true))
                            addView(label("${advance.method}  ${advance.reference}", 11f, false, muted))
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(label(money(advance.available), 14f, true, forest))
                    })
                    addView(space(9))
                    if (writable && account.registered) addView(button("Allocate to bill") { onAllocateAdvance(advance) })
                })
                parent.addView(space(8))
            }
        }
        parent.addView(space(14))
        parent.addView(label("Vendor Statement", 16f, true))
        parent.addView(label("Newest first · One row for each actual payment · Bills increase dues, payments reduce dues", 11f, false, muted))
        parent.addView(space(8))
        if (account.events.isEmpty()) parent.addView(label("No recorded entries yet.", 13f, false, muted))
        account.events.take(80).forEach { entry ->
            val isPayment = entry.type == "PAYMENT"
            val isAdvance = entry.type == "ADVANCE"
            val isBill = entry.type == "BILL"
            val bill = if (isBill) account.bills.firstOrNull { it.id == entry.billId } else null
            val color = when {
                isPayment -> forest
                isAdvance -> Color.rgb(154, 90, 9)
                isBill && bill?.source == "PO" -> Color.rgb(37, 99, 164)
                isBill && bill?.source == "MANUAL" -> Color.rgb(154, 90, 9)
                isBill && bill?.source == "FIXED" -> Color.rgb(111, 75, 150)
                entry.type == "REVERSAL" -> danger
                else -> ink
            }
            val symbol = when (entry.type) {
                "PAYMENT" -> "💸"
                "BILL" -> when (bill?.source) {
                    "PO" -> "📋"
                    "MANUAL" -> "🛍"
                    "FIXED" -> "📅"
                    "PAYROLL" -> "👤"
                    else -> "🧾"
                }
                "ADVANCE" -> "💰"
                "REVERSAL" -> "↶"
                "ADJUSTMENT" -> "↔"
                else -> "•"
            }
            val title = when (entry.type) {
                "PAYMENT" -> "Payment Made"
                "ADVANCE" -> "Advance Paid"
                else -> entry.title
            }
            val detail = "${entry.date} · " + when (entry.type) {
                "BILL" -> when (bill?.source) {
                    "PO" -> "Purchase Order Bill"
                    "MANUAL" -> "Direct / Manual Expense"
                    "FIXED" -> "Recurring Bill"
                    "PAYROLL" -> "Payroll"
                    else -> "Bill received"
                } + (bill?.status?.let { " · $it" } ?: "")
                "PAYMENT" -> "Money paid"
                "ADVANCE" -> "Vendor advance"
                "ADJUSTMENT" -> "Advance applied (no new payment)"
                else -> entry.type.lowercase().replaceFirstChar { it.uppercase() }
            }
            val signedAmount = when (entry.type) {
                "BILL" -> "+${money(entry.amount)}"
                "PAYMENT", "ADVANCE" -> "−${money(entry.amount)}"
                else -> money(entry.amount)
            }
            parent.addView(card().apply {
                addView(row().apply {
                    addView(label(symbol, 21f, true, color), LinearLayout.LayoutParams(dp(31), -2))
                    addView(col().apply {
                        addView(label(title, 13f, true, color))
                        addView(label(detail, 11f, false, muted))
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(label(signedAmount, 13f, true, color))
                })
            })
            parent.addView(space(6))
        }
        if (account.events.size > 80) parent.addView(label("Showing latest 80 items; export includes the complete register.", 11f, false, muted))
        parent.addView(space(24))
    }
}
