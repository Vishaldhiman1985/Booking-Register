package com.example.bookingregister.finance.pms

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.bookingregister.finance.dev.FinancePayeeAllocationPolicy
import com.example.bookingregister.finance.dev.FinanceUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** The original review-then-confirm dialog, with a frozen reviewed command for retries. */
internal class PmsPayeePaymentDialog(
    private val activity: AppCompatActivity,
    private val valid: () -> Boolean,
    private val verifyWrite: suspend () -> Unit
) {
    data class Payment(
        val amount: Long, val date: LocalDate, val method: String, val reference: String,
        val allocations: List<FinancePayeeAllocationPolicy.Allocation>
    )

    private var editor: AlertDialog? = null
    private var confirmation: AlertDialog? = null
    private var submission: Job? = null

    fun dismiss() {
        submission?.cancel()
        confirmation?.dismiss()
        editor?.dismiss()
        confirmation = null
        editor = null
    }

    fun show(
        name: String,
        openBills: () -> List<PmsPayeeDuesScreen.Bill>,
        onRecord: suspend (String, Payment) -> Unit
    ) {
        if (!valid() || submission?.isActive == true || confirmation?.isShowing == true) return
        val initial = openBills()
        if (initial.isEmpty()) {
            alert("No outstanding bills for this payee")
            return
        }
        val total = total(initial)
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(10))
        }
        val amount = field("Amount", BigDecimal.valueOf(total, 2).stripTrailingZeros().toPlainString(), numeric = true)
        val date = field("YYYY-MM-DD", LocalDate.now().toString())
        val methods = listOf("Bank", "UPI", "Cash", "Other")
        val method = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, methods)
        }
        val reference = field("Bank reference or remark", "")
        form.addView(label("$name · Available to settle ${money(total)}", 13f, true))
        form.addView(gap(12))
        form.addView(label("Payment amount (₹)", 12f, true))
        form.addView(amount)
        form.addView(gap(10))
        form.addView(label("Actual payment date", 12f, true))
        form.addView(date)
        form.addView(gap(10))
        form.addView(label("Method", 12f, true))
        form.addView(method)
        form.addView(gap(10))
        form.addView(label("Reference / remarks", 12f, true))
        form.addView(reference)
        form.addView(gap(9))
        form.addView(label("The amount will settle the oldest open bills first, keeping each original bill month unchanged.",
            11f, color = FinanceUi.muted))
        val editDialog = AlertDialog.Builder(activity).setTitle("Record payment")
            .setView(ScrollView(activity).apply { addView(form) })
            .setNegativeButton("Cancel", null).setPositiveButton("Review payment", null).create()
        editor = editDialog
        editDialog.setOnShowListener {
            editDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!valid() || submission?.isActive == true) return@setOnClickListener
                try {
                    val paise = PmsFinanceLedger.parseMoney(
                        amount.text.toString().trim().replace(",", "").removePrefix("₹")
                    )
                    val paymentDate = LocalDate.parse(date.text.toString().trim())
                    require(paymentDate <= LocalDate.now()) { "Future payments cannot be recorded" }
                    val latest = openBills()
                    val eligible = latest.filter { it.date <= paymentDate }
                    val allocations = FinancePayeeAllocationPolicy.plan(eligible.map {
                        FinancePayeeAllocationPolicy.OpenBill(it.id, it.date.toString(), it.dueDate.toString(), it.due)
                    }, paise)
                    val byId = eligible.associateBy { it.id }
                    val lines = allocations.map { allocation ->
                        val bill = byId.getValue(allocation.billId)
                        "${bill.period} · ${bill.title}: ${money(allocation.amountPaise)}"
                    }
                    val payment = Payment(paise, paymentDate,
                        if (method.selectedItem == "Bank") "Bank transfer" else method.selectedItem.toString(),
                        reference.text.toString().trim(), allocations)
                    val summary = "Pay ${money(paise)} to $name?\n\n" + lines.joinToString("\n") +
                        "\n\nRemaining due after payment: ${money(total(latest) - paise)}"
                    confirm(summary, payment, editDialog, onRecord)
                } catch (error: Exception) {
                    alert(error.message ?: "Review payment amount or date")
                }
            }
        }
        editDialog.show()
    }

    private fun confirm(
        summary: String, payment: Payment, editDialog: AlertDialog,
        onRecord: suspend (String, Payment) -> Unit
    ) {
        val requestId = UUID.randomUUID().toString()
        val dialog = AlertDialog.Builder(activity).setTitle("Confirm actual payment").setMessage(summary)
            .setNegativeButton("Back", null).setPositiveButton("Record Payment", null).create()
        confirmation = dialog
        dialog.setOnShowListener {
            val done = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            val back = dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            done.setOnClickListener {
                if (!valid() || submission?.isActive == true) return@setOnClickListener
                done.isEnabled = false
                back.isEnabled = false
                dialog.setCancelable(false)
                submission = activity.lifecycleScope.launch {
                    try {
                        verifyWrite()
                        onRecord(requestId, payment)
                        if (valid() && dialog.isShowing) {
                            dialog.dismiss()
                            editDialog.dismiss()
                            alert("Payment recorded · ${money(payment.amount)}")
                        }
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        if (valid() && dialog.isShowing) {
                            alert(error.message ?: "Payment not confirmed. Retry this recording or refresh the ledger.")
                            done.isEnabled = true
                            back.isEnabled = true
                            dialog.setCancelable(true)
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun total(bills: List<PmsPayeeDuesScreen.Bill>) =
        bills.fold(0L) { sum, bill -> Math.addExact(sum, bill.due) }

    private fun label(value: String, size: Float, bold: Boolean = false, color: Int = FinanceUi.ink) =
        TextView(activity).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(null, Typeface.BOLD)
        }

    private fun field(hint: String, value: String, numeric: Boolean = false) = EditText(activity).apply {
        setText(value)
        this.hint = hint
        textSize = 15f
        setSingleLine(true)
        if (numeric) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        background = GradientDrawable().apply {
            setColor(Color.rgb(248, 250, 249))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), FinanceUi.referenceEdge)
        }
        setPadding(dp(12), dp(12), dp(12), dp(12))
    }

    private fun gap(value: Int) = View(activity).apply { layoutParams = LinearLayout.LayoutParams(1, dp(value)) }
    private fun dp(value: Int) = (activity.resources.displayMetrics.density * value + .5f).toInt()
    private fun money(value: Long) = PmsFinanceLedger.money(value)
    private fun alert(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
}
