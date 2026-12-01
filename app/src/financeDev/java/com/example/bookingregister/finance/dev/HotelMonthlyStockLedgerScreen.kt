package com.example.bookingregister.finance.dev

import android.app.Activity
import android.app.DatePickerDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.PopupMenu
import android.widget.Toast
import android.os.Build
import android.content.pm.PackageManager
import android.Manifest
import androidx.appcompat.app.AlertDialog
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Department ledger with editable, unapproved closing counts. */
class HotelMonthlyStockLedgerScreen(private val activity: Activity) {
    private val stock = HotelMonthlyStockStore(activity)
    private val owners = HotelStockDepartmentSettings(activity)
    private val ink = FinanceUi.ink
    private val muted = FinanceUi.muted
    private val green = FinanceUi.green
    private val line = FinanceUi.edge
    private val surface = FinanceUi.surface
    private val format = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
    private fun dp(n: Int) = (n * activity.resources.displayMetrics.density + 0.5f).toInt()
    private fun col() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun text(value: String, size: Float = 13f, bold: Boolean = false, color: Int = ink) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun number(n: Double) = if (n == n.toLong().toDouble()) n.toLong().toString()
        else String.format(Locale.US, "%.3f", n).trimEnd('0').trimEnd('.')
    private fun rounded(fill: Int): GradientDrawable = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(10).toFloat(); setStroke(dp(1), line)
    }
    private fun toast(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    private fun separator(parent: LinearLayout) {
        parent.addView(View(activity).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, dp(1)))
    }

    fun show(requestedMonth: String? = null) {
        val initial = requestedMonth?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        // FINANCE_STOCK_LEDGER_DIRECT_V18: always open the actual current month.
        var period = initial ?: YearMonth.now()
        runCatching { FinanceStockMonthEndReminderWorker.schedule(FinanceStorage.context(activity)) }
        val dialog = android.app.Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar)
        val saveHandler = android.os.Handler(android.os.Looper.getMainLooper())
        var flushEdits: () -> Boolean = { true }
        val saveTask = Runnable { flushEdits() }
        fun saveBeforeLeaving(): Boolean {
            saveHandler.removeCallbacks(saveTask)
            return flushEdits()
        }
        fun closeDialog() {
            if (saveBeforeLeaving()) dialog.dismiss()
        }
        val root = col().apply {
            isFocusableInTouchMode = true
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(Color.WHITE)
        }
        val header = row()
        header.addView(text("‹", 30f, true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Back to inventory"
            setOnClickListener { closeDialog() }
        }, LinearLayout.LayoutParams(dp(43), dp(53)))
        val titles = col().apply {
            addView(text("Monthly Stock", 22f, true))
            addView(text("Count stock by department", 12f, color = muted))
        }
        header.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        val more = text("⋮", 25f, true, ink).apply {
            gravity = Gravity.CENTER
            contentDescription = "Stock Ledger actions"
            setPadding(dp(8), 0, dp(8), 0)
        }
        header.addView(more, LinearLayout.LayoutParams(dp(43), dp(53)))
        root.addView(header)
        val monthRow = row().apply { setPadding(0, dp(12), 0, dp(9)) }
        val previous = text("‹", 24f, true, green).apply { gravity = Gravity.CENTER }
        val monthText = text("", 16f, true).apply { gravity = Gravity.CENTER }
        val next = text("›", 24f, true, green).apply { gravity = Gravity.CENTER }
        monthRow.addView(previous, LinearLayout.LayoutParams(dp(45), dp(46)))
        monthRow.addView(monthText, LinearLayout.LayoutParams(0, dp(46), 1f))
        monthRow.addView(next, LinearLayout.LayoutParams(dp(45), dp(46)))
        root.addView(monthRow)
        val status = text("", 12f, true, muted).apply { setPadding(dp(6), dp(5), dp(6), dp(10)) }
        root.addView(status)
        val firstMonthArea = col()
        root.addView(firstMonthArea)
        val departmentPicker = android.widget.Spinner(activity).apply {
            contentDescription = "Choose department"
            adapter = android.widget.ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item,
                listOf(HotelStockDepartmentPolicy.ALL) + HotelStockDepartmentPolicy.order)
        }
        root.addView(departmentPicker, LinearLayout.LayoutParams(-1, dp(48)))
        val search = EditText(activity).apply {
            hint = "Search stock item"
            setSingleLine(true)
            textSize = 14f
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = rounded(surface)
        }
        root.addView(search, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(11) })
        val tableHead = row().apply { setPadding(dp(7), dp(10), dp(7), dp(10)); setBackgroundColor(surface) }
        fun headerCell(value: String, weight: Float, align: Int) {
            tableHead.addView(text(value, 10f, true, muted).apply { gravity = align },
                LinearLayout.LayoutParams(0, -2, weight))
        }
        headerCell("Item", 2.3f, Gravity.START)
        headerCell("Open", 1f, Gravity.CENTER)
        headerCell("Received", 1f, Gravity.CENTER)
        headerCell("Close", 1.15f, Gravity.CENTER)
        headerCell("Used", 1f, Gravity.CENTER)
        root.addView(tableHead)
        val scroll = ScrollView(activity).apply { isFillViewport = true }
        val content = col()
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val note = text("Type in Close. Blank = not counted; 0 = none left. Drafts auto-save. Tap item name to change department.",
            11f, color = muted).apply { setPadding(dp(5), dp(12), dp(5), dp(4)) }
        root.addView(note)
        fun information(value: String) {
            content.addView(text(value, 13f, color = muted).apply { setPadding(dp(8), dp(13), dp(8), dp(13)) })
        }
        val countFields = mutableListOf<EditText>()
        fun tableRow(name: String, unit: String, opening: Double?, received: Double?, closing: Double?,
                     onOwner: (() -> Unit)? = null, onCountChanged: ((String) -> Unit)? = null, draft: Boolean = false) {
            val result = if (!draft && opening != null && received != null && closing != null) opening + received - closing else null
            val r = row().apply { setPadding(dp(7), dp(11), dp(7), dp(11)) }
            val names = col().apply {
                addView(text(name, 12f, true))
                addView(text(unit, 10f, color = muted))
                if (onOwner != null) {
                    contentDescription = "Change department for $name"
                    setOnClickListener { onOwner() }
                }
            }
            r.addView(names, LinearLayout.LayoutParams(0, -2, 2.3f))
            fun figure(value: String, weight: Float, emphasized: Boolean = false) {
                r.addView(text(value, 12f, emphasized, if (emphasized) green else ink).apply {
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(0, -2, weight))
            }
            figure(opening?.let(::number) ?: "—", 1f)
            figure(received?.let(::number) ?: "—", 1f)
            if (onCountChanged != null) {
                val field = EditText(activity).apply {
                    id = View.generateViewId()
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                    setSingleLine(true)
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(green)
                    setHintTextColor(muted)
                    setPadding(dp(3), 0, dp(3), 0)
                    minWidth = 0
                    minimumWidth = 0
                    background = FinanceUi.shape(activity, FinanceUi.mint, FinanceUi.edge, 6)
                    hint = "—"
                    contentDescription = "Closing stock for $name in $unit"
                    closing?.let { setText(java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString()) }
                    setSelectAllOnFocus(true)
                    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                        override fun afterTextChanged(s: Editable?) {
                            val raw = s?.toString()?.trim().orEmpty()
                            val value = raw.toDoubleOrNull()
                            error = if (raw.isNotBlank() && (value == null || !value.isFinite() || value < 0))
                                "Enter a valid quantity" else null
                            onCountChanged(raw)
                        }
                    })
                    setOnFocusChangeListener { _, focused ->
                        if (!focused) saveBeforeLeaving()
                    }
                }
                countFields.lastOrNull()?.let {
                    it.nextFocusForwardId = field.id
                    it.nextFocusDownId = field.id
                }
                countFields.add(field)
                r.addView(field, LinearLayout.LayoutParams(0, dp(48), 1.15f))
            } else figure(closing?.let(::number) ?: "—", 1.15f)
            figure(result?.let(::number) ?: "—", 1f, result != null && result >= 0)
            content.addView(r)
            separator(content)
            if (result != null && result < -0.000001) information("Review $name: closing exceeds recorded available stock")
        }
        fun refresh() {
            if (!saveBeforeLeaving()) return
            val key = period.toString()
            countFields.clear()
            flushEdits = { true }
            monthText.text = period.format(format) + "  ▾"
            content.removeAllViews()
            val closed = stock.all().firstOrNull { it.month == key }
            val savedOpening = closed?.opening ?: stock.opening(key)
            val opening = savedOpening.orEmpty()
            val purchased = closed?.purchased ?: stock.purchased(key).first
            val closing = closed?.closing.orEmpty()
            val due = period < YearMonth.now() ||
                (period == YearMonth.now() && LocalDate.now().dayOfMonth == period.lengthOfMonth())
            val canCount = closed == null && savedOpening != null && due
            val draftCounts = if (canCount) stock.closingDraft(key, opening, purchased) else emptyList()
            status.text = if (closed != null) "APPROVED · ${closed.approvedBy}"
                else if (draftCounts.isNotEmpty()) "${draftCounts.size} draft counts saved · Month open"
                else if (savedOpening != null) "Opening stock ready · Month open"
                else "Opening stock not available"
            status.setTextColor(if (closed != null) green else muted)
            // FINANCE_STOCK_LEDGER_DIRECT_V18: setup once, otherwise chronological carry-forward.
            firstMonthArea.removeAllViews()
            val initialMonths = stock.savedInitialMonths()
            if (initialMonths.isEmpty() && stock.all().isEmpty()) {
                val firstReceipt = stock.firstReceiptMonth()
                if (firstReceipt != null && firstReceipt < period) {
                    firstMonthArea.addView(FinanceUi.action(activity, "Start with ${firstReceipt.format(format)} ›") {
                        period = firstReceipt; refresh()
                    })
                }
                firstMonthArea.addView(text("First month? Enter actual stock on the first day of ${period.format(format)}.", 12f, color = muted))
                firstMonthArea.addView(FinanceUi.action(activity, "Set opening stock", true) {
                    dialog.dismiss(); HotelMonthlyStockScreen(activity).editOpening(key)
                })
            } else if (closed == null && savedOpening == null) {
                val required = stock.all().lastOrNull()?.let { YearMonth.parse(it.month).plusMonths(1) }
                    ?: initialMonths.firstOrNull()?.let(YearMonth::parse)
                if (required != null && required < period) {
                    firstMonthArea.addView(FinanceUi.action(activity, "Close ${required.format(format)} first ›") {
                        period = required; refresh()
                    })
                } else {
                    firstMonthArea.addView(text("Set opening stock for the first stock month.", 12f, true, FinanceUi.amber))
                }
            } else if (closed == null && savedOpening != null) {
                if (due) {
                    val pending = stock.pendingCount(key)
                    if (pending > 0) firstMonthArea.addView(text("$pending expenses need stock quantities. Count now; complete Stock Pending in Expenses before final approval.", 12f, true, FinanceUi.amber))
                    firstMonthArea.addView(FinanceUi.action(activity, "Review & close · ${period.format(format)}", true) {
                        if (saveBeforeLeaving()) {
                            dialog.dismiss(); HotelMonthlyStockScreen(activity).editClosing(key)
                        }
                    })
                } else firstMonthArea.addView(text("Closing opens on ${period.atEndOfMonth().format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))}.", 12f, color = muted))
            } else if (closed != null) {
                firstMonthArea.addView(FinanceUi.action(activity, "View approved count ›") {
                    dialog.dismiss(); HotelMonthlyStockScreen(activity).editClosing(key)
                })
            }
            val changes = stock.corrections(key)
            if (changes.isNotEmpty()) information("CORRECTION HISTORY · ${changes.size} change(s)\n" + changes.joinToString("\n"))
            if (closed != null && stock.receiptsChangedAfterClose(key))
                information("Warning: receipts changed after approval. Reconcile the period before relying on consumption.")
            val policy = HotelMonthlyStockPolicy
            val begins = policy.merge(opening).associateBy(policy::key)
            val receipts = policy.merge(purchased).associateBy(policy::key)
            val ends = policy.merge(closing).associateBy(policy::key)
            val drafts = policy.merge(draftCounts).associateBy(policy::key).toMutableMap()
            val required = policy.requiredCounts(opening, purchased).associateBy(policy::key)
            var dirty = false
            if (canCount) {
                flushEdits = {
                    if (!dirty) true
                    else try {
                        stock.saveClosingDraft(key, opening, purchased, drafts.values.toList())
                        dirty = false
                        status.text = "${drafts.size} draft counts saved · Month open"
                        status.setTextColor(muted)
                        true
                    } catch (error: Exception) {
                        status.text = "Draft not saved · retry before leaving"
                        status.setTextColor(FinanceUi.red)
                        toast(error.message ?: "Stock count could not be saved")
                        false
                    }
                }
            }
            val ids = (begins.keys + receipts.keys + ends.keys).distinct()
            val catalog = HotelPurchaseCustomItemStore(activity).catalogItems(includeArchived = true).associateBy { it.id }
            val query = search.text.toString().trim()
            val selectedDepartment = departmentPicker.selectedItem?.toString() ?: HotelStockDepartmentPolicy.ALL
            val groups = ids.map { id ->
                val snap = begins[id] ?: receipts[id] ?: ends.getValue(id)
                val category = owners.owner(snap.itemId, catalog[snap.itemId]?.categoryId)
                Triple(id, category, snap)
            }.filter {
                (selectedDepartment == HotelStockDepartmentPolicy.ALL || it.second == selectedDepartment) &&
                    (query.isBlank() || it.third.name.contains(query, true) ||
                        catalog[it.third.itemId]?.synonyms?.any { alias -> alias.contains(query, true) } == true)
            }.groupBy { it.second }
            if (groups.isEmpty()) {
                information(if (ids.isEmpty()) "No saved opening or received stock for this month."
                    else "No matching items.")
            }
            HotelStockDepartmentPolicy.sorted(groups.keys).forEach { category ->
                val entries = groups.getValue(category)
                content.addView(text("$category · ${entries.size} stock lines", 14f, true, green).apply {
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    background = FinanceUi.shape(activity, FinanceUi.mint, FinanceUi.mint)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                entries.sortedBy { it.third.name.lowercase(Locale.ROOT) }.forEach { (id, _, item) ->
                    val ownerAction: (() -> Unit)? = if (closed == null) ({
                        val options = HotelStockDepartmentPolicy.owners.toTypedArray()
                        val current = owners.owner(item.itemId, catalog[item.itemId]?.categoryId)
                        var selected = options.indexOf(current)
                        AlertDialog.Builder(activity)
                            .setTitle("Department for ${item.name}")
                            .setSingleChoiceItems(options, selected) { _, choice -> selected = choice }
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Save") { _, _ ->
                                try {
                                    require(selected in options.indices) { "Choose a department" }
                                    owners.setOwner(item.itemId, options[selected])
                                    departmentPicker.setSelection(0)
                                    refresh()
                                } catch (error: Exception) { toast(error.message ?: "Department not saved") }
                            }.show()
                    }) else null
                    val countAction: ((String) -> Unit)? = if (canCount && id in required) ({ raw ->
                        val value = raw.toDoubleOrNull()
                        // Blank and incomplete/invalid numeric input never represent zero.
                        // Replace only this stock line; keep counts from every department/filter.
                        if (value != null && value.isFinite() && value >= 0) {
                            drafts[id] = item.copy(quantity = value)
                        } else {
                            drafts.remove(id)
                        }
                        dirty = true
                        status.text = "Saving draft counts…"
                        status.setTextColor(muted)
                        saveHandler.removeCallbacks(saveTask)
                        saveHandler.postDelayed(saveTask, 300)
                    }) else null
                    tableRow(item.name, item.unit, if (savedOpening == null) null else begins[id]?.let { policy.quantityIn(it, item.unit) } ?: 0.0,
                        receipts[id]?.let { policy.quantityIn(it, item.unit) } ?: 0.0,
                        (ends[id] ?: drafts[id])?.let { policy.quantityIn(it, item.unit) }, ownerAction, countAction,
                        draft = closed == null)
                }
            }
            countFields.lastOrNull()?.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            if (closed != null) information("Approved closing automatically carries forward to ${period.plusMonths(1).format(format)}.")
        }
        // Restrict date navigation to the declared initial month through today.
        fun changePeriod(target: YearMonth) {
            val first = stock.savedInitialMonths().firstOrNull()?.let(YearMonth::parse)
            if (!saveBeforeLeaving()) return
            when {
                target > YearMonth.now() -> toast("Cannot view a future stock month")
                first != null && target < first -> toast("Stock started in ${first.format(format)}")
                else -> { period = target; refresh() }
            }
        }
        previous.setOnClickListener { changePeriod(period.minusMonths(1)) }
        next.setOnClickListener { changePeriod(period.plusMonths(1)) }
        monthText.setOnClickListener {
            DatePickerDialog(activity, { _, y, m, _ -> changePeriod(YearMonth.of(y, m + 1)) },
                period.year, period.monthValue - 1, 1).show()
        }
        more.setOnClickListener {
            val month = period.toString()
            val isApproved = stock.all().any { it.month == month }
            val available = stock.opening(month) != null
            val readyToClose = (period < YearMonth.now() ||
                (period == YearMonth.now() && LocalDate.now().dayOfMonth == period.lengthOfMonth()))
            PopupMenu(activity, more).apply {
                menu.add("Opening stock").isEnabled = stock.initialOpening(month) != null
                menu.add("Closing stock").isEnabled = isApproved || (readyToClose && available)
                menu.add("Enable closing notifications")
                setOnMenuItemClickListener { item ->
                    when (item.title.toString()) {
                        "Opening stock" -> {
                            if (saveBeforeLeaving()) { dialog.dismiss(); HotelMonthlyStockScreen(activity).editOpening(month) }
                        }
                        "Closing stock" -> {
                            if (saveBeforeLeaving()) { dialog.dismiss(); HotelMonthlyStockScreen(activity).editClosing(month) }
                        }
                        else -> {
                            FinanceStockMonthEndReminderWorker.schedule(FinanceStorage.context(activity))
                            if (Build.VERSION.SDK_INT >= 33 &&
                                activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                AlertDialog.Builder(activity)
                                    .setTitle("Monthly stock reminders")
                                    .setMessage("Allow Finance DEV notifications to receive a month-end stock closing reminder. The ledger will still display due and overdue warnings without permission.")
                                    .setPositiveButton("Continue") { _, _ ->
                                        activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1911)
                                    }.setNegativeButton("Not now", null).show()
                            } else toast("Month-end closing reminders enabled")
                        }
                    }
                    true
                }
                show()
            }
        }
        departmentPicker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                refresh(); scroll.scrollTo(0, 0)
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        val refreshTask = Runnable { refresh(); scroll.scrollTo(0, 0) }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                search.removeCallbacks(refreshTask)
                search.postDelayed(refreshTask, 180)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        dialog.setOnKeyListener { _, keyCode, event ->
            keyCode == android.view.KeyEvent.KEYCODE_BACK &&
                event.action == android.view.KeyEvent.ACTION_UP && !saveBeforeLeaving()
        }
        dialog.setOnDismissListener {
            search.removeCallbacks(refreshTask)
            saveBeforeLeaving()
        }
        root.requestFocus()
        refresh()
        HotelStockWindow.show(dialog, root)
        root.requestFocus()
    }
}
