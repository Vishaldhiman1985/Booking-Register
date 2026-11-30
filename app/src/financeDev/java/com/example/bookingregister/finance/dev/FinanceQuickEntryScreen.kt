package com.example.bookingregister.finance.dev

import android.app.Activity
import android.app.Dialog
import android.app.DatePickerDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.bookingregister.finance.domain.FinanceGstBillNote
import com.example.bookingregister.finance.domain.FinanceV25VendorSelectionPolicy
import java.time.LocalDate
import java.util.UUID

internal data class FinanceQuickPurchasePart(
    val input: FinanceDemoDraftPolicy.DraftInput,
    val lines: List<FinanceExpenseStockLine>
)

/** Department-first entry. All writes are delegated to the existing audited draft and stock stores. */
internal class FinanceQuickEntryScreen(private val activity: Activity) {
    private val catalog by lazy { FinanceQuickEntryCatalog(activity) }
    private val green = Color.rgb(0, 115, 46)
    private val pale = Color.rgb(227, 247, 238)
    private val dark = Color.rgb(31, 42, 59)
    private val grey = Color.rgb(93, 108, 102)
    private fun dp(n: Int) = (activity.resources.displayMetrics.density * n + 0.5f).toInt()
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun label(s: String, size: Float = 14f, bold: Boolean = false) = TextView(activity).apply {
        text = s; textSize = size; setTextColor(if (bold) dark else grey)
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(dp(3), dp(5), dp(3), dp(5))
    }
    private fun button(s: String, primary: Boolean = false, action: () -> Unit) = Button(activity).apply {
        text = s; textSize = 14f; isAllCaps = false; minHeight = dp(48)
        setTextColor(if (primary) Color.WHITE else dark)
        backgroundTintList = ColorStateList.valueOf(if (primary) green else pale)
        setOnClickListener { action() }
    }
    private fun picker(options: List<String>) = Spinner(activity).apply {
        adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, options)
        minimumHeight = dp(48)
    }
    private fun edit(hintValue: String, numeric: Boolean = false) = EditText(activity).apply {
        hint = hintValue; setSingleLine(true); textSize = 15f
        inputType = if (numeric) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_TEXT
        minHeight = dp(48)
    }
    private fun field(parent: LinearLayout, title: String, control: View) {
        parent.addView(label(title, 13f, true))
        parent.addView(control, LinearLayout.LayoutParams(-1, -2))
    }
    private fun watcher(action: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = action()
        override fun afterTextChanged(s: Editable?) = Unit
    }
    private fun selected(action: () -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = action()
    }
    private fun warn(s: String) = Toast.makeText(activity, s, Toast.LENGTH_LONG).show()
    private fun format(q: Double) = if (q % 1.0 == 0.0) q.toLong().toString() else q.toString()
    private fun page() = column().apply {
        setBackgroundColor(Color.WHITE)
        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(dp(12) + bars.left, dp(8) + bars.top, dp(12) + bars.right, dp(8) + maxOf(bars.bottom, ime.bottom))
            insets
        }
    }
    private fun showPage(dialog: Dialog, content: LinearLayout) {
        dialog.setContentView(content)
        ViewCompat.requestApplyInsets(content)
    }
    private fun fullDialog() = Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar).apply {
        show()
        window?.let {
            WindowCompat.setDecorFitsSystemWindows(it, false)
            WindowCompat.getInsetsController(it, it.decorView).apply {
                isAppearanceLightStatusBars = true; isAppearanceLightNavigationBars = true
            }
            it.setLayout(-1, -1)
            it.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    fun directPurchase(onSave: (List<FinanceQuickPurchasePart>) -> Unit) {
        val dialog = fullDialog()
        val departments = FinanceGlobalCatalogDefaults.departments
        val quantities = linkedMapOf<String, Double>()
        val units = linkedMapOf<String, String>()
        var department = "Kitchen"
        var query = ""
        var review = false
        lateinit var openItems: () -> Unit
        lateinit var openReview: () -> Unit
        fun exit() {
            if (quantities.isEmpty()) dialog.dismiss()
            else AlertDialog.Builder(activity).setTitle("Discard this unsaved purchase?")
                .setNegativeButton("Keep editing", null)
                .setPositiveButton("Discard") { _, _ -> dialog.dismiss() }.show()
        }
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_UP) {
                if (review) openItems() else exit()
                true
            } else false
        }
        openItems = {
            review = false
            val root = page()
            val header = row().apply {
                addView(button("‹") { exit() }, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(label("Direct Purchase", 21f, true), LinearLayout.LayoutParams(0, -2, 1f))
            }
            root.addView(header)
            root.addView(label("Finance DEV · Local property", 12f))
            val dept = picker(departments).apply {
                setSelection(departments.indexOf(department)); contentDescription = "Department"
            }
            root.addView(dept, LinearLayout.LayoutParams(-1, dp(48)))
            FinanceSharedItemPicker(activity).render(root, HotelPurchaseCategoryStore(activity).all(),
                catalog.itemsFor(department), quantities, units, null, query, "Review Purchase  →",
                onStateChanged = { _, text -> query = text }, onReview = { openReview() },
                flatList = true, frequency = catalog.frequency(department))
            dept.onItemSelectedListener = selected {
                val next = departments[dept.selectedItemPosition]
                if (next != department) {
                    fun change() {
                        department = next; quantities.clear(); units.clear(); query = ""; openItems()
                    }
                    if (quantities.isEmpty()) change()
                    else AlertDialog.Builder(activity).setTitle("Change department?")
                        .setMessage("This clears the unsaved item selection.")
                        .setNegativeButton("Keep items") { _, _ -> dept.setSelection(departments.indexOf(department)) }
                        .setOnCancelListener { dept.setSelection(departments.indexOf(department)) }
                        .setPositiveButton("Change") { _, _ -> change() }.show()
                }
            }
            showPage(dialog, root)
        }

        openReview = {
            review = true
            val selectedLines = FinanceSharedItemSelectionPolicy.selectedLines(catalog.itemsFor(department), quantities, units)
            val root = page()
            root.addView(button("‹  Back to items") { openItems() })
            root.addView(label("Review Purchase", 21f, true))
            root.addView(label("$department · Finance DEV local property"))
            root.addView(label("Already purchased? Do not re-enter a bill for a delivered order.", 12f))
            val form = column()
            root.addView(ScrollView(activity).apply { addView(form) }, LinearLayout.LayoutParams(-1, 0, 1f))
            val chosenTypes = linkedMapOf<String, Pair<SmartExpenseCategory, SmartExpenseType>>()
            val amountFields = linkedMapOf<String, EditText>()
            val allocation = column()
            var rebuildAllocation: () -> Unit = {}
            selectedLines.forEach { (item, quantity) ->
                form.addView(label("${FinanceQuickEntryPolicy.displayName(item)}   ${format(quantity)} ${item.unit}", 15f, true))
                val candidates = catalog.candidates(department, item)
                val preferred = candidates.firstOrNull { it.second.code == FinanceQuickEntryPolicy.preferredCode(department, item.categoryId) }
                val chosen = preferred ?: candidates.singleOrNull()
                if (chosen != null) chosenTypes[item.id] = chosen
                if (candidates.size > 1) {
                    val purpose = picker(listOf("Choose what this was bought for") + candidates.map { it.second.name })
                    purpose.setSelection(candidates.indexOfFirst { it.second.code == chosen?.second?.code } + 1)
                    purpose.contentDescription = "Expense purpose for ${item.name}"
                    form.addView(purpose)
                    purpose.onItemSelectedListener = selected {
                        val match = candidates.getOrNull(purpose.selectedItemPosition - 1)
                        if (match == null) chosenTypes.remove(item.id) else chosenTypes[item.id] = match
                        rebuildAllocation()
                    }
                }
            }
            val vendorStore = HotelPurchaseVendorStore(activity)
            val vendorCategories = FinanceVendorExpenseCategories(activity, FinanceDemoDraftPolicy.PROPERTY)
            val suppliers = vendorStore.all().filter { v -> selectedLines.all { (item, _) -> item.categoryId in v.suppliedCategoryIds } }
            val vendor = picker(listOf("Choose supplier", "Random Purchase / Local Market") + suppliers.map { it.name })
            field(form, "Purchased from", vendor)
            val total = edit("Actual total bill amount", true)
            field(form, "Total bill amount (₹)", total)
            form.addView(allocation)
            rebuildAllocation = {
                val prior = amountFields.mapValues { it.value.text.toString() }
                amountFields.clear(); allocation.removeAllViews()
                val types = selectedLines.mapNotNull { chosenTypes[it.first.id] }.distinctBy { it.second.code }
                if (types.size > 1) {
                    allocation.addView(label("Bill contains different expense types. Enter actual subtotals; they must equal the total.", 13f))
                    types.forEach { (_, type) ->
                        val amountInput = edit("Amount (₹)", true).apply { setText(prior[type.code].orEmpty()) }
                        amountFields[type.code] = amountInput
                        field(allocation, type.name, amountInput)
                    }
                }
            }
            rebuildAllocation()
            val statuses = FinanceDemoDraftPolicy.PaymentStatus.entries
            val payment = picker(statuses.map { it.label })
            field(form, "Payment status", payment)
            val partPaid = edit("Already paid amount", true)
            val paidBox = column()
            field(paidBox, "Amount already paid (₹)", partPaid)
            form.addView(paidBox)
            val methods = listOf("Not recorded", "Cash", "UPI", "Bank transfer", "Card", "Other")
            val method = picker(methods)
            val methodBox = column()
            field(methodBox, "Paid by (optional)", method)
            form.addView(methodBox)
            var wasRandom = false
            fun updatePayment() {
                val random = vendor.selectedItemPosition == 1
                if (random) payment.setSelection(statuses.indexOf(FinanceDemoDraftPolicy.PaymentStatus.PAID))
                else if (wasRandom) payment.setSelection(0)
                wasRandom = random
                payment.isEnabled = !random
                paidBox.visibility = if (!random && statuses[payment.selectedItemPosition] == FinanceDemoDraftPolicy.PaymentStatus.PARTIALLY_PAID) View.VISIBLE else View.GONE
                methodBox.visibility = if (statuses[payment.selectedItemPosition] != FinanceDemoDraftPolicy.PaymentStatus.NOT_PAID) View.VISIBLE else View.GONE
            }
            vendor.onItemSelectedListener = selected { updatePayment() }
            payment.onItemSelectedListener = selected { updatePayment() }
            updatePayment()
            val gst = picker(listOf("Choose invoice type", "Yes — GST bill received", "No — Non-GST bill"))
            field(form, "GST bill received?", gst)
            val dateButton = button(LocalDate.now().toString()) {}
            var date = LocalDate.now()
            dateButton.setOnClickListener {
                DatePickerDialog(activity, { _, y, m, d ->
                    date = LocalDate.of(y, m + 1, d)
                    dateButton.text = date.toString()
                }, date.year, date.monthValue - 1, date.dayOfMonth).show()
            }
            field(form, "Bill / received date", dateButton)
            val reference = edit("Invoice number or remarks (optional)")
            field(form, "Bill reference", reference)
            root.addView(button("Save Purchase", true) {
                try {
                    require(chosenTypes.size == selectedLines.size) { "Select the purpose for each unclear item" }
                    require(vendor.selectedItemPosition > 0) { "Choose supplier or Local Market" }
                    require(gst.selectedItemPosition > 0) { "Select GST or Non-GST bill" }
                    val totalAmount = FinanceDemoDraftPolicy.parseMoney(total.text.toString())
                    require(totalAmount > 0) { "Enter the actual bill amount" }
                    val payee = suppliers.getOrNull(vendor.selectedItemPosition - 2)
                    val grouped = selectedLines.groupBy { chosenTypes.getValue(it.first.id).second.code }
                    val amounts = grouped.keys.map { code ->
                        if (grouped.size == 1) totalAmount
                        else FinanceDemoDraftPolicy.parseMoney(amountFields.getValue(code).text.toString())
                    }
                    require(amounts.all { it > 0 } && amounts.fold(0L) { a, b -> Math.addExact(a, b) } == totalAmount) {
                        "Expense subtotals must equal the total bill"
                    }
                    val paid = when (statuses[payment.selectedItemPosition]) {
                        FinanceDemoDraftPolicy.PaymentStatus.PAID -> totalAmount
                        FinanceDemoDraftPolicy.PaymentStatus.NOT_PAID -> 0L
                        FinanceDemoDraftPolicy.PaymentStatus.PARTIALLY_PAID -> FinanceDemoDraftPolicy.parseMoney(partPaid.text.toString()).also {
                            require(it in 1L until totalAmount) { "Partial payment must be less than total" }
                        }
                    }
                    require(payee != null || paid == totalAmount) { "Random Purchase must be paid in full" }
                    val paidParts = FinanceQuickEntryPolicy.allocatePaid(amounts, paid)
                    val batch = UUID.randomUUID().toString()
                    val gstStatus = if (gst.selectedItemPosition == 1) FinanceGstBillNote.Status.YES else FinanceGstBillNote.Status.NO
                    val parts = grouped.entries.mapIndexed { i, (code, lines) ->
                        val (category, type) = chosenTypes.getValue(lines.first().first.id)
                        if (payee != null) require(FinanceV25VendorSelectionPolicy.permitted(category.code, code,
                            vendorStore.typeCodes(payee.id), vendorCategories.allowed(payee.id))) {
                            "${payee.name} is not assigned to ${type.name}. Update vendor settings or split this purchase."
                        }
                        val amount = amounts[i]
                        val part = paidParts[i]
                        val status = when (part) {
                            0L -> FinanceDemoDraftPolicy.PaymentStatus.NOT_PAID
                            amount -> FinanceDemoDraftPolicy.PaymentStatus.PAID
                            else -> FinanceDemoDraftPolicy.PaymentStatus.PARTIALLY_PAID
                        }
                        val physical = lines.map { (item, q) -> FinanceExpenseStockLine(item.id, item.name, item.unit, q) }
                        val notes = buildString {
                            appendLine("Direct purchase ref: $batch · Bill part ${i+1}/${grouped.size}")
                            if (catalog.config(code).stockable) appendLine("Direct stock task: yes")
                            if (reference.text.isNotBlank()) appendLine(reference.text.toString())
                            if (part > 0 && method.selectedItemPosition > 0) appendLine("Paid by: ${methods[method.selectedItemPosition]}")
                            physical.forEach { appendLine("${it.itemName}: ${format(it.quantity)} ${it.unit}") }
                        }
                        FinanceQuickPurchasePart(
                            FinanceDemoDraftPolicy.DraftInput(payee?.id ?: "no_payee", category.name,
                                date.toString(), amount, status, part, category.code, code, type.name,
                                department, FinanceGstBillNote.write(gstStatus, notes.trim())),
                            physical
                        )
                    }
                    // Validate every part before any local accounting write.
                    require(!date.isAfter(LocalDate.now())) { "Purchase date cannot be in the future" }
                    FinancePeriodEntryLock(activity).requireDateOpen(date.toString())
                    val latest = FinanceQuickEntryCatalog(activity)
                    parts.forEach { part ->
                        require(part.lines.all { line ->
                            latest.items.firstOrNull { it.id == line.itemId }?.let { item ->
                                latest.candidates(department, item).any { it.second.code == part.input.expenseTypeCode }
                            } == true
                        }) { "Catalogue settings changed. Reopen the purchase." }
                        val config = latest.config(requireNotNull(part.input.expenseTypeCode))
                        if (config.stockable) {
                            FinanceExpenseStockPolicy.requireOpenReceiptMonth(date.toString(), HotelMonthlyStockStore(activity).all().map { it.month })
                            FinanceExpenseStockPolicy.validateLines(part.lines, latest.items, config.groupIds)
                        }
                        FinanceDemoDraftPolicy.create(part.input, UUID.randomUUID().toString(), System.currentTimeMillis())
                    }
                    fun submit() {
                        try { onSave(parts); dialog.dismiss() }
                        catch (error: Exception) { warn(error.message ?: "Could not save purchase") }
                    }
                    val possibleOrderBill = payee != null && FinancePoAutoBillSource(activity).eligibleBills().any {
                        it.vendorId == payee.id && it.amountPaise == totalAmount &&
                            kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(it.invoiceRecordedDate), date)) <= 7L
                    }
                    if (possibleOrderBill) AlertDialog.Builder(activity)
                        .setTitle("Possible duplicate bill")
                        .setMessage("A delivered order for this supplier has the same bill amount. If it is the same purchase, use that order instead.")
                        .setNegativeButton("Go back", null)
                        .setPositiveButton("Different purchase") { _, _ -> submit() }.show()
                    else submit()
                } catch (error: Exception) { warn(error.message ?: "Check purchase details") }
            })
            showPage(dialog, root)
        }
        openItems()
    }

    /** Search the canonical daily-use service/expense labels, with no category navigation. */
    fun otherExpense(onChoose: (String, Pair<SmartExpenseCategory, SmartExpenseType>) -> Unit, onLegacy: () -> Unit) {
        val departments = FinanceGlobalCatalogDefaults.departments
        val content = column().apply { setPadding(dp(14), dp(6), dp(14), dp(8)) }
        val department = picker(departments)
        field(content, "Department", department)
        val search = edit("Search laundry, electricity, rent...")
        content.addView(search)
        val matches = column()
        content.addView(ScrollView(activity).apply { addView(matches) }, LinearLayout.LayoutParams(-1, dp(330)))
        lateinit var dialog: AlertDialog
        fun update() {
            val dept = departments[department.selectedItemPosition.coerceAtLeast(0)]
            val term = search.text.toString().trim()
            val choices = catalog.departmentChoices(dept).filter { (_, type) ->
                !catalog.config(type.code).stockable &&
                    (term.isBlank() || type.name.contains(term, true) || type.aliases.any { it.contains(term, true) })
            }
            matches.removeAllViews()
            choices.forEach { choice ->
                matches.addView(button(choice.second.name) { dialog.dismiss(); onChoose(dept, choice) })
            }
            if (choices.isEmpty()) matches.addView(label("No matching expenses. Try another department or search."))
        }
        content.addView(button("All expense types / original form") { dialog.dismiss(); onLegacy() })
        dialog = AlertDialog.Builder(activity).setTitle("Other Expense").setView(content).setNegativeButton("Cancel", null).create()
        department.onItemSelectedListener = selected { update() }
        search.addTextChangedListener(watcher { update() })
        update(); dialog.show()
    }
}
