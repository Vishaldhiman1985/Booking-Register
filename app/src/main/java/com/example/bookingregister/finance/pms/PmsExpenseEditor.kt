package com.example.bookingregister.finance.pms

import android.app.DatePickerDialog
import android.graphics.Color
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import androidx.appcompat.app.AppCompatActivity
import com.example.bookingregister.finance.dev.FinanceGlobalCatalogDefaults
import com.example.bookingregister.finance.dev.FinanceUi
import com.example.bookingregister.finance.dev.SmartExpenseCategory
import com.example.bookingregister.finance.dev.SmartExpenseType
import java.math.BigDecimal
import java.time.LocalDate

/** Native V19 expense form, with its original field order and property-aware catalog options. */
internal class PmsExpenseEditor(
    private val activity: AppCompatActivity,
    private val catalog: PmsFinanceCatalog,
    ledger: PmsLedgerSnapshot,
    private val existing: PmsBill?,
    onPropertyCategories: () -> Unit,
    onVendorCategories: (PmsVendor) -> Unit
) {
    val form = column().apply { setPadding(dp(16), dp(9), dp(16), dp(20)) }
    private val priorVendor = existing?.takeIf { it.vendorId != RANDOM_PURCHASE }?.let { bill ->
        ledger.vendors.firstOrNull { it.id == bill.vendorId }
            ?: PmsVendor(bill.vendorId, bill.vendorName, archived = true)
    }
    private fun supplierOptions(ledger: PmsLedgerSnapshot) =
        (ledger.vendors.filter { !it.archived && it.typeCodes.isNotEmpty() } +
            listOfNotNull(ledger.vendors.firstOrNull { it.id == priorVendor?.id } ?: priorVendor)).distinctBy { it.id }

    private var vendors = supplierOptions(ledger)
    private fun supplierLabels() = listOf("Select supplier", "Random Purchase") + vendors.map { it.name }
    private val vendor = spinner(supplierLabels()).apply {
        val selected = vendors.indexOfFirst { it.id == existing?.vendorId }
        setSelection(when {
            existing?.vendorId == RANDOM_PURCHASE -> 1
            selected >= 0 -> selected + 2
            else -> 0
        })
    }

    fun refreshSuppliers(ledger: PmsLedgerSnapshot) {
        val replacement = supplierOptions(ledger)
        if (vendors == replacement) return
        val selected = selectedVendor()?.id
        val random = vendor.selectedItemPosition == 1
        vendors = replacement
        vendor.adapter = adapter(supplierLabels())
        val index = vendors.indexOfFirst { it.id == selected }
        vendor.setSelection(when { random -> 1; index >= 0 -> index + 2; else -> 0 })
        refreshCategories()
    }
    private val category = spinner(listOf("Select expense category"))
    private val type = spinner(listOf("Select expense type"))
    private val department = spinner(FinanceGlobalCatalogDefaults.departments)
    private val amount = input("0.00", existing?.amount?.let(::amountText).orEmpty(), numeric = true, limit = 18)
    private val paid = input("Amount already paid", existing?.openingPaid?.let(::amountText).orEmpty(), numeric = true, limit = 18)
    private val payment = spinner(PmsFinanceLedger.Status.entries.map { it.label }).apply {
        setSelection(when {
            existing?.openingPaid == null || existing.openingPaid == 0L -> 0
            existing.openingPaid == existing.amount -> 2
            else -> 1
        })
    }
    private val gst = spinner(listOf("Choose invoice type", "Yes — GST bill received", "No — Non-GST bill"))
        .apply { setSelection(existing?.let { if (it.gstBill) 1 else 2 } ?: 0) }
    private val date = input("YYYY-MM-DD", existing?.date?.toString() ?: LocalDate.now().toString(), limit = 10).apply {
        isFocusable = false
        setOnClickListener {
            val day = LocalDate.parse(text.toString())
            DatePickerDialog(activity, { _, y, m, d -> setText(LocalDate.of(y, m + 1, d).toString()) },
                day.year, day.monthValue - 1, day.dayOfMonth).apply {
                datePicker.maxDate = System.currentTimeMillis()
                show()
            }
        }
    }
    private val notes = input("Invoice number / optional remarks", existing?.notes.orEmpty(), multiline = true, limit = 500)
    private val reason = input("Why are you changing this expense?", "", multiline = true, limit = 240)
    private val paidContainer = column()
    private val randomInfo = notice("Random Purchase must be fully paid now. No vendor payable is created.")
    private val selectionHelp = notice("")
    private val stock = notice("")
    private var categories: List<SmartExpenseCategory> = emptyList()
    private var types: List<Pair<SmartExpenseCategory, SmartExpenseType>> = emptyList()
    private var suggestedFor: String? = null
    private var wasRandom = false

    init {
        field(form, "1 · SUPPLIER / PURCHASE *", vendor)
        field(form, "2 · EXPENSE CATEGORY *", category)
        field(form, "3 · EXPENSE TYPE *", type)
        field(form, "4 · TOTAL BILL AMOUNT (₹) *", amount)
        field(form, "5 · PAYMENT STATUS *", payment)
        field(paidContainer, "AMOUNT PAID (₹) *", paid)
        form.addView(paidContainer)
        form.addView(randomInfo)
        field(form, "6 · GST BILL RECEIVED? *", gst)
        form.addView(selectionHelp)
        form.addView(stock)
        form.addView(gap(7))
        val advanced = column().apply { visibility = if (existing?.notes?.isNotBlank() == true) View.VISIBLE else View.GONE }
        field(advanced, "DEPARTMENT (AUTO-SELECTED)", department)
        field(advanced, "INVOICE DATE", date)
        field(advanced, "NOTES", notes)
        advanced.addView(link("Manage property expense categories  ›", onPropertyCategories))
        val vendorCategories = link("Manage vendor categories / types  ›") {
            selectedVendor()?.let(onVendorCategories)
        }
        advanced.addView(vendorCategories)
        form.addView(link("More details and category settings  ▾") {
            advanced.visibility = if (advanced.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        })
        form.addView(advanced)
        if (existing != null) field(form, "EDIT REASON *", reason)
        fun updateVendor() {
            vendorCategories.visibility = if (selectedVendor() == null) View.GONE else View.VISIBLE
            refreshCategories()
            updatePaid()
        }
        updateVendor()
        vendor.onItemSelectedListener = listener(::updateVendor)
        category.onItemSelectedListener = listener { refreshTypes(selectedType()?.second?.code ?: existing?.typeCode) }
        type.onItemSelectedListener = listener(::updateTypeHint)
        payment.onItemSelectedListener = listener(::updatePaid)
    }

    fun bill(id: String): Pair<PmsBill, String> {
        val (category, type) = selectedType() ?: error("Choose an expense type")
        val random = vendor.selectedItemPosition == 1
        val registered = selectedVendor()
        require(random || registered != null) { "Choose Random Purchase or a listed vendor" }
        require(gst.selectedItemPosition > 0) { "Choose GST bill received or Non-GST bill" }
        val total = PmsFinanceLedger.parseMoney(amount.text.toString())
        val status = PmsFinanceLedger.Status.entries[payment.selectedItemPosition]
        val opened = PmsFinanceLedger.initialPaid(total, status,
            if (!random && status == PmsFinanceLedger.Status.PARTIAL) PmsFinanceLedger.parseMoney(paid.text.toString()) else 0L,
            random)
        val invoice = LocalDate.parse(date.text.toString())
        require(invoice.year >= 2020 && invoice <= LocalDate.now()) { "Invalid invoice date" }
        val why = reason.text.toString().trim()
        if (existing != null) require(why.length >= 3) { "Enter a reason for editing" }
        return PmsBill(id, registered?.id ?: RANDOM_PURCHASE, registered?.name ?: "Random Purchase",
            category.code, type.code, FinanceGlobalCatalogDefaults.departments[department.selectedItemPosition],
            total, opened, invoice, gst.selectedItemPosition == 1, notes.text.toString().trim(),
            catalog.config(type.code).stockable, openingPaid = opened) to why
    }

    private fun selectedVendor() = vendors.getOrNull(vendor.selectedItemPosition - 2)
    private fun selectedType() = types.getOrNull(type.selectedItemPosition - 1)

    private fun allowed(): List<Pair<SmartExpenseCategory, SmartExpenseType>> {
        if (vendor.selectedItemPosition == 0) return emptyList()
        val selected = selectedVendor()
        val options = catalog.expenseAllowed(selected)
        val prior = catalog.types.firstOrNull { it.second.code == existing?.typeCode }
            ?.takeIf { existing?.vendorId == (selected?.id ?: RANDOM_PURCHASE) }
        return (options + listOfNotNull(prior)).distinctBy { it.second.code }
    }

    fun refreshCategories() {
        val old = categories.getOrNull(category.selectedItemPosition - 1)?.code ?: existing?.categoryCode
        val preferred = selectedType()?.second?.code ?: existing?.typeCode
        categories = allowed().map { it.first }.distinctBy { it.code }
        category.adapter = adapter(listOf("Select expense category") + categories.map { it.name })
        category.setSelection(categories.indexOfFirst { it.code == old } + 1)
        category.isEnabled = categories.isNotEmpty()
        refreshTypes(preferred)
    }

    private fun refreshTypes(preferred: String?) {
        val group = categories.getOrNull(category.selectedItemPosition - 1)
        types = allowed().filter { it.first.code == group?.code }
        type.adapter = adapter(listOf("Select expense type") + types.map { it.second.name })
        type.setSelection(types.indexOfFirst { it.second.code == preferred } + 1)
        type.isEnabled = types.isNotEmpty()
        selectionHelp.text = when {
            vendor.selectedItemPosition == 0 -> "Select Random Purchase or a listed vendor."
            group == null -> "Choose an expense category."
            types.isEmpty() -> "No active expense types for this vendor and category."
            else -> ""
        }
        selectionHelp.visibility = if (selectionHelp.text.isEmpty()) View.GONE else View.VISIBLE
        updateTypeHint()
    }

    private fun updatePaid() {
        val isRandom = vendor.selectedItemPosition == 1
        if (isRandom) payment.setSelection(2)
        else if (wasRandom) payment.setSelection(0)
        wasRandom = isRandom
        payment.isEnabled = !isRandom
        paidContainer.visibility = if (!isRandom && payment.selectedItemPosition == 1) View.VISIBLE else View.GONE
        randomInfo.visibility = if (isRandom) View.VISIBLE else View.GONE
    }

    private fun updateTypeHint() {
        val selected = selectedType()?.second
        if (selected == null) {
            stock.visibility = View.GONE
            return
        }
        val config = catalog.config(selected.code)
        if (suggestedFor != selected.code) {
            suggestedFor = selected.code
            val choice = existing?.takeIf { it.typeCode == selected.code }?.department ?: config.department
            department.setSelection(FinanceGlobalCatalogDefaults.departments.indexOf(choice).coerceAtLeast(0))
        }
        stock.text = buildList {
            if (config.stockable) add("Stock items: enter now, complete later, or link a received PO after saving.")
            if (selected.requiresAccountantReview) add("Accountant review required for this expense type.")
        }.joinToString(" ")
        stock.visibility = if (stock.text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density + .5f).toInt()
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun gap(size: Int) = View(activity).apply { layoutParams = LinearLayout.LayoutParams(1, dp(size)) }
    private fun spinner(values: List<String>) = Spinner(activity).apply {
        adapter = this@PmsExpenseEditor.adapter(values)
        minimumHeight = dp(48)
    }
    private fun adapter(values: List<String>) = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, values)
    private fun field(parent: LinearLayout, title: String, view: View) {
        parent.addView(FinanceUi.label(activity, title, 12f, true))
        parent.addView(gap(4))
        parent.addView(view, LinearLayout.LayoutParams(-1, -2))
        parent.addView(gap(12))
    }
    private fun input(hint: String, value: String, multiline: Boolean = false, numeric: Boolean = false, limit: Int) =
        EditText(activity).apply {
            this.hint = hint
            textSize = 15f
            filters = arrayOf(InputFilter.LengthFilter(limit))
            setText(value)
            background = FinanceUi.shape(activity, stroke = FinanceUi.referenceEdge, radius = 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            if (multiline) {
                minLines = 2
                maxLines = 5
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            } else {
                setSingleLine()
                if (numeric) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            }
        }
    private fun notice(value: String) = FinanceUi.label(activity, value, 12f, color = FinanceUi.muted).apply {
        setPadding(dp(12), dp(9), dp(12), dp(9))
        val fill = Color.rgb(243, 247, 247)
        background = FinanceUi.shape(activity, fill, fill, 10)
    }
    private fun link(value: String, action: () -> Unit) = FinanceUi.label(activity, value, 13f, true, FinanceUi.green).apply {
        setPadding(0, dp(10), 0, dp(10))
        isFocusable = true
        setOnClickListener { action() }
    }
    private fun amountText(paise: Long) = BigDecimal.valueOf(paise, 2).toPlainString()
    private fun listener(action: () -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) = action()
    }
}
