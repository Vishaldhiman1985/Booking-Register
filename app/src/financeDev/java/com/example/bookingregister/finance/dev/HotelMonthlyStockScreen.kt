package com.example.bookingregister.finance.dev

import android.app.Activity
import android.app.DatePickerDialog
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.text.TextWatcher
import android.text.Editable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/** Finance DEV: catalog-based physical monthly count. Existing stock store is unchanged. */
class HotelMonthlyStockScreen(private val activity: Activity) {
    private val store = HotelMonthlyStockStore(activity)
    private val owners = HotelStockDepartmentSettings(activity)
    private val dark = FinanceUi.ink
    private val muted = FinanceUi.muted
    private val border = FinanceUi.edge
    private val emerald = FinanceUi.green
    private fun dp(v: Int) = (activity.resources.displayMetrics.density * v + 0.5f).toInt()
    private fun linear(vertical: Boolean = true) = LinearLayout(activity).apply {
        orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
    }
    private fun label(s: String, size: Float = 14f, bold: Boolean = false, color: Int = dark) = TextView(activity).apply {
        text = s; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun padding(v: View, x: Int = 12, y: Int = 9) { v.setPadding(dp(x), dp(y), dp(x), dp(y)) }
    private fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    private fun qty(value: Double): String = if (value == value.toLong().toDouble()) value.toLong().toString() else
        String.format(Locale.US, "%.3f", value).trimEnd('0').trimEnd('.')
    private fun stepFor(unit: String): Double = when (unit.lowercase(Locale.ROOT)) {
        "kg", "kilogram", "litre", "liter", "l" -> 0.1
        "g", "gram", "ml", "millilitre" -> 50.0
        else -> 1.0
    }

    /** Full-screen inventory workspace; never embed the dashboard in a small alert. */
    fun show() {
        var selected = YearMonth.now().minusMonths(1)
        val surface = FinanceUi.surface
        val root = linear().apply {
            setBackgroundColor(surface)
            setPadding(dp(16), dp(12), dp(16), dp(18))
        }
        val dialog = android.app.Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar)
        val heading = linear(false).apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(label("‹", 30f, true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Back to Purchase"
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(dp(42), dp(52)))
        val title = linear().apply {
            addView(label("Monthly Stock", 23f, true))
            addView(label("Monthly stock management", 12f, false, muted))
        }
        heading.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(heading)

        val monthButton = Button(activity).apply {
            isAllCaps = false
            textSize = 16f
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        }
        root.addView(monthButton, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(14) })

        val scroll = ScrollView(activity).apply { isFillViewport = true }
        val body = linear().apply { setPadding(dp(2), dp(14), dp(2), dp(22)) }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun tile(title: String, value: String, detail: String): View = linear().apply {
            setPadding(dp(15), dp(14), dp(12), dp(14))
            background = FinanceUi.shape(activity)
            addView(label(title, 12f, false, muted))
            addView(label(value, 20f, true).apply { setPadding(0, dp(2), 0, dp(2)) })
            addView(label(detail, 11f, false, muted))
        }
        fun action(title: String, subtitle: String, primary: Boolean = false, onClick: () -> Unit): View =
            linear(false).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(12), dp(14), dp(12))
                background = FinanceUi.shape(activity,if (primary) emerald else Color.WHITE,if (primary) emerald else FinanceUi.edge)
                val descriptions = linear().apply {
                    addView(label(title, 16f, true, if (primary) Color.WHITE else dark))
                    addView(label(subtitle, 12f, false, if (primary) Color.WHITE else muted))
                }
                addView(descriptions, LinearLayout.LayoutParams(0, -2, 1f))
                addView(label("›", 27f, true, if (primary) Color.WHITE else emerald))
                minimumHeight = dp(68)
                setOnClickListener { onClick() }
            }
        fun section(value: String) {
            body.addView(label(value, 13f, true, muted), LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(20); bottomMargin = dp(9)
            })
        }
        fun render() {
            body.removeAllViews()
            val month = selected.toString()
            monthButton.text = selected.month.name.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() } +
                " ${selected.year}  ▾"
            val closed = store.all().firstOrNull { it.month == month }
            val opening = closed?.opening ?: store.opening(month)
            val receipts = closed?.purchased ?: store.purchased(month).first
            val corrections = store.corrections(month)
            body.addView(label(if (closed != null) "MONTH APPROVED" else if (opening != null) "MONTH IN PROGRESS" else "NOT STARTED",
                12f, true, if (closed != null) emerald else muted))
            val overview = linear(false)
            overview.addView(tile("Opening", "${opening?.size ?: 0} items", "Saved opening balance"),
                LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(7) })
            overview.addView(tile("Received", "${receipts.size} items", "Purchase deliveries"),
                LinearLayout.LayoutParams(0, -2, 1f))
            body.addView(overview, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            body.addView(tile("Month-end", if (closed == null) "Pending" else "Approved",
                if (closed == null) "Closing stock not yet recorded" else "${closed.closing.size} closing items · ${closed.approvedBy}"),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            section("STOCK MOVEMENT")
            body.addView(action("View stock ledger", "Opening · received · closing · consumed", true) {
                HotelMonthlyStockLedgerScreen(activity).show(month)
            })
            section("STOCK COUNT & CORRECTIONS")
            body.addView(action("Opening stock", if (store.initialOpening(month) != null)
                "View or correct saved opening · reason required" else if (opening != null)
                "Inherited from previous month's closing" else "Enter first opening quantities") {
                dialog.dismiss()
                start(month, true)
            })
            body.addView(action("Month-end count", if (closed == null)
                "Record remaining quantities · enter 0 when none remain" else "View approved closing or correct with reason") {
                dialog.dismiss()
                start(month, false)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            section("ACTIVITY")
            body.addView(label(if (corrections.isEmpty()) "No stock corrections recorded for this month"
                else "${corrections.size} correction(s) recorded · view reasons in Stock Ledger", 13f, false, muted))
            body.addView(label("Catalog items and categories are managed in Purchase, not duplicated here.",
                12f, false, muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        }
        monthButton.setOnClickListener {
            DatePickerDialog(activity, { _, year, month, _ ->
                selected = YearMonth.of(year, month + 1)
                render()
            }, selected.year, selected.monthValue - 1, 1).show()
        }
        render()
        HotelStockWindow.show(dialog, root)
    }

    // FINANCE_STOCK_LEDGER_DIRECT_V18: entry points for the Stock Ledger menu.
    fun editOpening(month: String) { start(month, true) }
    fun editClosing(month: String) { start(month, false) }

    private fun start(month: String, initial: Boolean) {
        try {
            val period = HotelMonthlyStockPolicy.validMonth(month)
            if (initial) {
                if (store.initialOpening(month) != null) {
                    showOpeningSummary(month)
                    return
                }
                require(store.opening(month) == null) { "Opening is inherited from the preceding month. Edit that month's closing to correct it." }
            } else {
                require(period < YearMonth.now() || (period == YearMonth.now() && LocalDate.now().dayOfMonth == period.lengthOfMonth())) { "Close stock on the final calendar day, or afterward if overdue." }
                if (store.all().any { it.month == month }) { showSummary(month); return }
                require(store.opening(month) != null) { "First set opening stock or close the previous month." }
            }
            showEditor(month, initial)
        } catch (e: Exception) { toast(e.message ?: "Unable to open stock") }
    }

    private fun showSummary(month: String) {
        val record = store.all().firstOrNull { it.month == month } ?: return
        showSavedCount(month, "Approved Closing Stock", record.closing, "Approved by ${record.approvedBy}",
            canEdit = store.all().none { it.month > month } && !store.receiptsChangedAfterClose(month),
            opening = false)
    }

    private fun showOpeningSummary(month: String) {
        val lines = store.initialOpening(month).orEmpty()
        showSavedCount(month, "Saved Opening Stock", lines, "${lines.size} recorded items",
            canEdit = store.all().none { it.month >= month }, opening = true)
    }

    /** Show every saved quantity, not a truncated message or a preview of eight items. */
    private fun showSavedCount(
        month: String, title: String, lines: List<HotelStockQuantity>, subheading: String,
        canEdit: Boolean, opening: Boolean
    ) {
        val dialog = android.app.Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar)
        val root = linear().apply { setPadding(dp(16), dp(12), dp(16), dp(24)); setBackgroundColor(Color.WHITE) }
        val top = linear(false).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(label("‹", 30f, true).apply {
            gravity = Gravity.CENTER; setOnClickListener { dialog.dismiss(); HotelMonthlyStockLedgerScreen(activity).show(month) }
        }, LinearLayout.LayoutParams(dp(40), dp(48)))
        val titles = linear().apply {
            addView(label(title, 21f, true))
            addView(label("$month · $subheading", 12f, false, muted))
        }
        top.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(top)
        val scroll = ScrollView(activity)
        val content = linear()
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val catalog = HotelPurchaseCustomItemStore(activity).catalogItems(true).associateBy { it.id }
        val groups = lines.groupBy { item ->
            owners.owner(item.itemId, catalog[item.itemId]?.categoryId)
        }
        if (lines.isEmpty()) content.addView(label("No saved quantities", 14f, false, muted))
        HotelStockDepartmentPolicy.sorted(groups.keys).forEach { category ->
            val items = groups.getValue(category)
            content.addView(label("$category · ${items.size}", 14f, true).apply {
                setPadding(dp(5), dp(20), dp(5), dp(10))
            })
            items.sortedBy { it.name }.forEach { item ->
                val row = linear(false).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(11), dp(8), dp(11))
                    setBackgroundColor(FinanceUi.surface)
                }
                row.addView(label(item.name, 14f, true), LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(label("${qty(item.quantity)} ${item.unit}", 14f, true, emerald))
                content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(3) })
            }
        }
        val foot = linear(false).apply {
            setPadding(0, dp(14), 0, dp(12)); gravity = Gravity.CENTER_VERTICAL
        }
        val ledger = Button(activity).apply {
            text = "View Ledger"; isAllCaps = false
            setOnClickListener { dialog.dismiss(); HotelMonthlyStockLedgerScreen(activity).show(month) }
        }
        foot.addView(ledger, LinearLayout.LayoutParams(0, dp(52), 1f))
        val edit = Button(activity).apply {
            text = if (canEdit) "Edit · reason required" else "Locked"
            isAllCaps = false
            isEnabled = canEdit
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(emerald)
            setOnClickListener {
                dialog.dismiss()
                showEditor(month, initial = opening, correction = true)
            }
        }
        foot.addView(edit, LinearLayout.LayoutParams(0, dp(52), 1.3f).apply { leftMargin = dp(8) })
        root.addView(foot)
        HotelStockWindow.show(dialog, root)
    }

    private fun showEditor(month: String, initial: Boolean, correction: Boolean = false) {
        val approved = if (correction && !initial) store.all().firstOrNull { it.month == month } else null
        val opening = if (initial) emptyList() else approved?.opening ?: store.opening(month).orEmpty()
        val receiptSnapshot = if (initial) emptyList<HotelStockQuantity>() to emptyList<String>() else store.purchased(month)
        val purchased = approved?.purchased ?: receiptSnapshot.first
        val policy = HotelMonthlyStockPolicy
        val required = policy.requiredCounts(opening, purchased).associateBy(policy::key)
        val starts = policy.merge(opening).associateBy(policy::key)
        val receipts = policy.merge(purchased).associateBy(policy::key)
        val counts = mutableMapOf<Pair<String, String>, String>()
        val draftMode = !initial && !correction
        val saved = if (draftMode) store.closingDraft(month, opening, purchased)
            else if (!correction) emptyList() else if (initial) store.initialOpening(month).orEmpty()
            else approved?.closing.orEmpty()
        val catalogStore = HotelPurchaseCustomItemStore(activity)
        val catalog = catalogStore.catalogItems(true).associateBy { it.id }
        val allStock = linkedMapOf<Pair<String, String>, HotelStockQuantity>()
        required.forEach { (id, item) -> allStock[id] = item }
        policy.merge(saved).forEach { item ->
            val id = policy.key(item)
            // Historical positive stock and saved opening items remain visible even if archived.
            if (initial || id in required || item.quantity > 0.0) {
                val row = allStock.getOrPut(id) { item }
                counts[id] = java.math.BigDecimal.valueOf(policy.quantityIn(item, row.unit)).stripTrailingZeros().toPlainString()
            }
        }
        if (initial) catalogStore.catalogItems().forEach { item ->
            val line = HotelStockQuantity(item.id, item.name, item.unit, 0.0)
            allStock.putIfAbsent(policy.key(line), line)
        }

        fun department(item: HotelStockQuantity) = owners.owner(item.itemId, catalog[item.itemId]?.categoryId)
        val departments = listOf(HotelStockDepartmentPolicy.ALL) +
            HotelStockDepartmentPolicy.sorted(allStock.values.map(::department).toSet())
        val dialog = android.app.Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar)
        val root = linear().apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(Color.WHITE)
            isFocusableInTouchMode = true
        }
        val header = linear(false).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(label("‹", 30f, true).apply {
            gravity = Gravity.CENTER; contentDescription = "Back to stock ledger"
            setOnClickListener { dialog.onBackPressed() }
        }, LinearLayout.LayoutParams(dp(44), dp(50)))
        val heading = linear().apply {
            addView(label(if (correction) "Correct Stock" else if (initial) "Opening Stock" else "Close Monthly Stock", 19f, true))
            addView(label(YearMonth.parse(month).format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)), 13f, false, muted))
        }
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header)
        root.addView(label(if (initial) "Enter the physical stock at the start of this month. Enter only what you have."
            else "Count what remains at month end. Only stock carried forward or received this month is listed. Tap 0 if nothing remains.",
            13f, false, muted).apply { padding(this, 4, 8) })
        val pending = if (draftMode) store.pendingCount(month) else 0
        if (pending > 0) root.addView(label("$pending expenses still need quantities. You can save counts now; approval waits until all receipts are recorded.",
            12f, true, FinanceUi.amber).apply { padding(this, 4, 6) })
        val departmentPicker = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, departments)
            contentDescription = "Choose department"
        }
        root.addView(departmentPicker, LinearLayout.LayoutParams(-1, dp(48)))
        val search = EditText(activity).apply {
            hint = "Search items"; textSize = 14f; setSingleLine(true)
            setPadding(dp(12), 0, dp(12), 0)
            background = FinanceUi.shape(activity, FinanceUi.surface)
        }
        root.addView(search, LinearLayout.LayoutParams(-1, dp(48)))
        val scroll = ScrollView(activity).apply { isFillViewport = true }
        val rows = linear()
        scroll.addView(rows)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val more = Button(activity).apply { text = "Show more items"; isAllCaps = false }
        root.addView(more, LinearLayout.LayoutParams(-1, dp(48)))
        val progress = label("", 13f, true, emerald).apply { padding(this, 4, 6) }
        root.addView(progress)
        val saveDraftButton = if (draftMode) Button(activity).apply {
            text = "Save count & return"; isAllCaps = false
            setTextColor(emerald)
            backgroundTintList = android.content.res.ColorStateList.valueOf(FinanceUi.mint)
        } else null
        if (saveDraftButton != null) root.addView(saveDraftButton, LinearLayout.LayoutParams(-1, dp(46)))
        val review = Button(activity).apply {
            text = if (correction) "Review Correction" else if (initial) "Save Opening Stock" else "Review & Close Month"
            isAllCaps = false
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(emerald)
        }
        root.addView(review, LinearLayout.LayoutParams(-1, dp(52)))
        var pageSize = 30
        var changed = false
        fun valid(raw: String?): Boolean = raw?.toDoubleOrNull()?.let { it.isFinite() && it >= 0 } == true
        fun enteredCounts(): List<HotelStockQuantity> = counts.filterValues { it.isNotBlank() }.map { (id, raw) ->
            require(valid(raw)) { "Invalid quantity: ${allStock[id]?.name}" }
            allStock.getValue(id).copy(quantity = raw.toDouble())
        }
        fun saveDraft() {
            store.saveClosingDraft(month, opening, purchased, enteredCounts())
            changed = false
        }
        fun returnToLedger() {
            dialog.dismiss()
            HotelMonthlyStockLedgerScreen(activity).show(month)
        }
        fun leaveEditor() {
            if (draftMode) {
                try {
                    if (changed) { saveDraft(); toast("Count saved as draft") }
                    returnToLedger()
                } catch (error: Exception) { toast(error.message ?: "Unable to save draft") }
            } else if (changed) {
                AlertDialog.Builder(activity).setTitle("Leave stock count?")
                    .setMessage("Unsaved counts will be lost.").setNegativeButton("Keep counting", null)
                    .setPositiveButton("Leave") { _, _ -> returnToLedger() }.show()
            } else returnToLedger()
        }
        saveDraftButton?.setOnClickListener {
            try { saveDraft(); toast("Count saved as draft"); returnToLedger() }
            catch (error: Exception) { toast(error.message ?: "Unable to save draft") }
        }
        fun updateProgress() {
            val done = required.keys.count { id ->
                valid(counts[id]) && counts[id]!!.toDouble() <= required.getValue(id).quantity + 0.000001
            }
            progress.text = if (initial) "${counts.values.count { valid(it) }} quantities entered"
                else "$done of ${required.size} stock lines counted · ${required.size - done} remaining"
        }
        fun rebuild() {
            rows.removeAllViews()
            val query = search.text.toString().trim()
            val selected = departmentPicker.selectedItem?.toString() ?: HotelStockDepartmentPolicy.ALL
            val items = allStock.values.filter { item ->
                (selected == HotelStockDepartmentPolicy.ALL || department(item) == selected) &&
                    (query.isEmpty() || item.name.contains(query, true) ||
                        catalog[item.itemId]?.synonyms?.any { it.contains(query, true) } == true)
            }.sortedWith(compareBy<HotelStockQuantity> { HotelStockDepartmentPolicy.order.indexOf(department(it)) }
                .thenBy { it.name.lowercase(Locale.ROOT) }.thenBy { it.unit })
            more.visibility = if (items.size > pageSize) View.VISIBLE else View.GONE
            if (items.isEmpty()) rows.addView(label(if (allStock.isEmpty()) "No stock to count for this month." else "No matching items.", 14f, false, muted))
            var lastDepartment = ""
            items.take(pageSize).forEach { item ->
                val id = policy.key(item)
                val dept = department(item)
                if (lastDepartment != dept) {
                    lastDepartment = dept
                    rows.addView(label(dept, 14f, true, emerald).apply {
                        padding(this, 10, 10)
                        background = FinanceUi.shape(activity, FinanceUi.mint, FinanceUi.mint)
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                }
                val card = FinanceUi.card(activity)
                card.addView(label(item.name + " · " + item.unit, 15f, true))
                if (!initial) {
                    val start = starts[id]?.let { policy.quantityIn(it, item.unit) } ?: 0.0
                    val received = receipts[id]?.let { policy.quantityIn(it, item.unit) } ?: 0.0
                    card.addView(label("Opening ${qty(start)}  +  Received ${qty(received)}  =  ${qty(start + received)} available", 12f, false, muted))
                }
                val controls = linear(false).apply { gravity = Gravity.CENTER_VERTICAL }
                controls.addView(label(if (initial) "On hand" else "Remaining", 13f), LinearLayout.LayoutParams(0, -2, 1f))
                val field = EditText(activity).apply {
                    inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                    setSingleLine(true); textSize = 17f; gravity = Gravity.CENTER
                    hint = "Count"; setSelectAllOnFocus(true)
                    contentDescription = "Count ${item.name} in ${item.unit}"
                    setText(counts[id].orEmpty())
                }
                controls.addView(field, LinearLayout.LayoutParams(0, dp(48), 1f))
                controls.addView(FinanceUi.action(activity, "0") { field.setText("0") },
                    LinearLayout.LayoutParams(dp(52), dp(48)).apply { leftMargin = dp(8) })
                card.addView(controls)
                rows.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                field.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        counts[id] = s?.toString().orEmpty()
                        changed = true
                        field.error = if (!initial && valid(counts[id]) && id in required &&
                            counts[id]!!.toDouble() > required.getValue(id).quantity + 0.000001) "More than available" else null
                        updateProgress()
                    }
                    override fun afterTextChanged(s: Editable?) {}
                })
            }
            updateProgress()
        }
        more.setOnClickListener { pageSize += 30; rebuild() }
        departmentPicker.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                pageSize = 30; rebuild(); scroll.scrollTo(0, 0)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { pageSize = 30; rebuild(); scroll.scrollTo(0, 0) }
            override fun afterTextChanged(s: Editable?) {}
        })
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_UP) {
                leaveEditor(); true
            } else false
        }
        header.getChildAt(0).setOnClickListener { leaveEditor() }
        review.setOnClickListener {
            try {
                if (draftMode && store.pendingCount(month) > 0) {
                    saveDraft()
                    toast("Count saved. Complete Stock Pending in Expenses before approving.")
                    returnToLedger()
                    return@setOnClickListener
                }
                if (draftMode) saveDraft()
                val missing = required.values.filter { !valid(counts[policy.key(it)]) }
                if (!initial && missing.isNotEmpty()) {
                    val first = missing.first()
                    search.setText("")
                    departmentPicker.setSelection(departments.indexOf(department(first)).coerceAtLeast(0))
                    throw IllegalArgumentException("Count ${first.name} (${first.unit})${if (missing.size > 1) " and ${missing.size - 1} more" else ""}. Enter 0 if empty.")
                }
                val entered = enteredCounts()
                val result = if (initial) entered else policy.completeClosing(opening, purchased, entered)
                val details = linear().apply { padding(this, 16, 8) }
                details.addView(label(if (initial) "${result.count { it.quantity > 0 }} items with opening stock."
                    else "${required.size} stock lines counted · ${result.count { it.quantity == 0.0 }} empty.", 14f, true))
                if (!initial) details.addView(label("Confirm all deliveries through the last day of the month have been recorded. Remaining stock carries into next month.", 13f, false, muted))
                if (initial && result.none { it.quantity > 0 }) details.addView(label("You are confirming that opening stock was zero.", 13f, true, FinanceUi.amber))
                val manager = EditText(activity).apply { hint = "Manager name"; setSingleLine(true) }
                if (!initial) details.addView(manager)
                val reason = EditText(activity).apply { hint = "Correction reason"; minLines = 2 }
                if (correction) details.addView(reason)
                AlertDialog.Builder(activity)
                    .setTitle(if (correction) "Confirm stock correction" else if (initial) "Confirm opening stock" else "Approve month-end count")
                    .setView(details).setNegativeButton("Back", null)
                    .setPositiveButton(if (initial || correction) "Save" else "Approve & Close", null)
                    .create().apply {
                        setOnShowListener {
                            getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                                try {
                                    when {
                                        correction && initial -> store.amendOpening(month, result, reason.text.toString())
                                        correction -> store.amendClosing(month, result, reason.text.toString(), manager.text.toString())
                                        initial -> store.setInitialOpening(month, result)
                                        else -> store.approve(month, result, manager.text.toString(), receiptSnapshot.second)
                                    }
                                    dismiss(); dialog.dismiss()
                                    toast(if (initial) "Opening stock saved" else if (correction) "Correction saved" else "Month closed successfully")
                                    HotelMonthlyStockLedgerScreen(activity).show(month)
                                } catch (error: Exception) { toast(error.message ?: "Unable to save stock") }
                            }
                        }
                        show()
                    }
            } catch (error: Exception) { toast(error.message ?: "Check quantities") }
        }
        HotelStockWindow.show(dialog, root)
        root.requestFocus()
        rebuild()
    }
}
