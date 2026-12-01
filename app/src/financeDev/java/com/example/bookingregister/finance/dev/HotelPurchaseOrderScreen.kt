package com.example.bookingregister.finance.dev

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.widget.*
import androidx.appcompat.app.AlertDialog
import java.util.UUID

/** Finance DEV purchasing: home -> compact item picker -> review. */
class HotelPurchaseOrderScreen(private val activity: Activity) {
    private val vendors = HotelPurchaseVendorStore(activity)
    private val orders = HotelPurchaseOrderStore(activity)
    private val receipts = HotelPurchaseGoodsReceiptStore(activity)
    private val workflows = HotelPurchaseReceivingWorkflowStore(activity)
    private val closures = HotelPurchaseSimpleClosureStore(activity)
    private val customItems = HotelPurchaseCustomItemStore(activity)
    private val categories = HotelPurchaseCategoryStore(activity)
    private var host: LinearLayout? = null
    private var mainToolbar: View? = null
    fun bindToolbar(toolbar: View) { mainToolbar = toolbar }
    private var page = "HOME"
    private var selectedVendorId: String? = null
    private val selectedQuantities = mutableMapOf<String, Double>()
    private val selectedUnits = mutableMapOf<String, String>()
    private val purchaseUnits by lazy { FinancePurchaseUnitPreferences(activity) }
    private val pendingFields = mutableMapOf<String, EditText>()
    private var selectedCategoryId: String? = null
    private var query = ""
    private var editingOrder: HotelPurchaseOrder? = null
    private var entryPropertyId: String? = null
    private val financeActivity get() = activity as? FinanceDevSafetyActivity
    private val embedded get() = financeActivity?.embeddedFinance == true
    private fun propertyName(id: String?) = FinanceExpensePropertyIndex.label(id, financeActivity?.financePropertyNames().orEmpty())
    private fun visibleOrders(): List<HotelPurchaseOrder> {
        val property = financeActivity?.financePropertyFilter
        return orders.all().filter { property == null || it.propertyId == property }
    }
    private fun chooseProperty(onChosen: (String?) -> Unit) {
        val finance = financeActivity
        if (finance == null || !embedded) onChosen(null)
        else finance.chooseFinanceEntryProperty { property -> onChosen(property?.id) }
    }


    private fun dp(n: Int) = (activity.resources.displayMetrics.density * n + 0.5f).toInt()
    private val green = FinanceUi.green
    private val dark = FinanceUi.ink
    private val pale = FinanceUi.mint
    private val light = FinanceUi.surface
    private val pageBackground = Color.WHITE
    private val neutralCard = Color.rgb(251, 251, 253)
    private val neutralStroke = Color.rgb(224, 226, 232)
    private val blue = FinanceUi.blue
    private val blueCard = Color.rgb(245, 249, 255)
    private val blueStroke = Color.rgb(201, 221, 255)
    private val orange = FinanceUi.amber
    private val orangeCard = Color.rgb(255, 249, 244)
    private val orangeStroke = Color.rgb(255, 224, 196)
    private val red = FinanceUi.red
    private val redBadge = Color.rgb(255, 230, 226)
    private val greenCard = Color.rgb(244, 252, 246)
    private val greenStroke = Color.rgb(205, 236, 213)

    private fun text(label: String, size: Float = 15f, bold: Boolean = false): TextView = TextView(activity).apply {
        text = label
        textSize = size
        setTextColor(dark)
        if (bold) setTypeface(null, Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun button(label: String, onClick: () -> Unit): Button = Button(activity).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        minHeight = dp(48)
        setTextColor(dark)
        background = FinanceUi.shape(activity,pale,pale,12)
        stateListAnimator = null
        setOnClickListener { onClick() }
    }
    private fun space(px: Int) = Space(activity).apply { minimumHeight = dp(px) }
    private fun line(parent: LinearLayout) {
        parent.addView(View(activity).apply { setBackgroundColor(Color.rgb(230, 233, 237)) }, LinearLayout.LayoutParams(-1, dp(1)))
    }
    private fun rounded(fill: Int, stroke: Int? = null, radiusDp: Int = 24): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            if (stroke != null) setStroke(dp(1), stroke)
        }

    private fun queueTile(title: String, count: Int, subtitle: String, tint: Int, accent: Int, target: String): View =
        FinanceUi.card(activity, tint).apply {
            minimumHeight = dp(116)
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(text(count.toString(), 28f, true).apply { setTextColor(accent) }, LinearLayout.LayoutParams(0,-2,1f))
                addView(text("›", 24f, true).apply { setTextColor(accent) })
            })
            addView(text(title, 15f, true))
            addView(text(subtitle, 12f).apply { setTextColor(FinanceUi.muted) })
            isFocusable = true
            setOnClickListener { page = target; renderPage() }
        }

    private fun orderCard(order: HotelPurchaseOrder, status: String, accent: Int, tint: Int, open: () -> Unit): View =
        FinanceUi.card(activity).apply {
            val day = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.ENGLISH).format(java.util.Date(order.createdAtMillis))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(text(orders.displayNumber(order.id), 16f, true), LinearLayout.LayoutParams(0,-2,1f))
                addView(text("›", 24f, true).apply { setTextColor(green) })
            })
            addView(text(order.vendorName, 15f, true))
            addView(text("$day · ${order.lines.size} items", 12f).apply { setTextColor(FinanceUi.muted) })
            if (embedded) addView(text(propertyName(order.propertyId), 12f, true).apply { setTextColor(green) })
            addView(space(8))
            addView(text(status, 12f, true).apply {
                setTextColor(accent)
                background = rounded(tint, tint, 8)
                setPadding(dp(8),dp(5),dp(8),dp(5))
            }, LinearLayout.LayoutParams(-2,-2))
            isFocusable = true
            setOnClickListener { open() }
        }

    private fun emptyQueue(root: LinearLayout, message: String) {
        root.addView(FinanceUi.card(activity).apply {
            addView(text(message,14f).apply { setTextColor(FinanceUi.muted) })
        })
    }

    private data class HomeBuckets(
        val drafts: List<HotelPurchaseOrder>,
        val awaitingDelivery: List<HotelPurchaseOrder>,
        val shortages: List<HotelPurchaseOrder>,
        val pendingInvoice: List<HotelPurchaseOrder>,
        val delivered: List<HotelPurchaseOrder>
    )

    private fun isPendingInvoice(order: HotelPurchaseOrder): Boolean =
        closures.get(order.id).invoicePending

    private fun isDelivered(order: HotelPurchaseOrder): Boolean {
        if (isPendingInvoice(order)) return false
        if (closures.get(order.id).closed || workflows.get(order.id).archived || order.status == "ARCHIVED") return true
        val history = receipts.forOrder(order.id)
        if (history.isEmpty()) return false
        return HotelPurchaseGoodsReceiptPolicy.remaining(order, history).values.all { it <= 0.000001 } ||
            workflows.get(order.id).resolution == "CANCELLED_BALANCE"
    }

    private fun homeBuckets(): HomeBuckets {
        val drafts = visibleOrders().filter(::isDraft)
        val placed = visibleOrders().filter { it.status == "PLACED" && !isDelivered(it) && !isPendingInvoice(it) }
        val shortages = placed.filter { order ->
            val history = receipts.forOrder(order.id)
            history.isNotEmpty() || closures.get(order.id).updates.isNotEmpty()
        }
        val awaitingDelivery = placed.filter { it !in shortages }
        val pendingInvoice = visibleOrders().filter(::isPendingInvoice)
        val delivered = visibleOrders().filter(::isDelivered)
        return HomeBuckets(drafts, awaitingDelivery, shortages, pendingInvoice, delivered)
    }

    private fun sectionScreenHeader(root: LinearLayout, title: String, subtitle: String) {
        root.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(text("‹", 28f, true).apply {
                gravity = Gravity.CENTER
                contentDescription = "Back"
                isFocusable = true
                setOnClickListener { navigateBack() }
            }, LinearLayout.LayoutParams(dp(48),dp(48)))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(text(title,21f,true))
                addView(text(subtitle,12f).apply { setTextColor(FinanceUi.muted) })
            }, LinearLayout.LayoutParams(0,-2,1f))
        })
        root.addView(space(8))
    }
    private fun masterItems(): List<HotelPurchaseItem> = customItems.catalogItems()
    private fun chosenVendor(): HotelPurchaseVendor? = vendors.all().firstOrNull { it.id == selectedVendorId }
    private fun availableItems(): List<HotelPurchaseItem> = chosenVendor()?.let {
        HotelPurchasePolicy.itemsForVendor(it, masterItems())
    } ?: emptyList()
    private fun allSelectedLines(): List<HotelPurchaseOrderLine> {
        saveVisibleInputs()
        val byId = masterItems().associateBy { it.id }
        return selectedQuantities.filterValues { it.isFinite() && it > 0 }.mapNotNull { (id, qty) ->
            byId[id]?.let { HotelPurchaseOrderLine(it.id, it.name, qty, selectedUnits[id] ?: purchaseUnits.preferred(it)) }
                ?: editingOrder?.lines?.firstOrNull { it.itemId == id }?.let { it.copy(quantity = qty, unit = selectedUnits[id] ?: it.unit) }
        }
    }
    private fun saveVisibleInputs() {
        pendingFields.forEach { (id, field) ->
            val value = field.text.toString().trim().toDoubleOrNull()
            if (value != null && value.isFinite() && value >= 0) {
                if (value == 0.0) selectedQuantities.remove(id) else selectedQuantities[id] = value
            } else if (field.text.isBlank()) {
                selectedQuantities.remove(id)
            }
        }
        pendingFields.clear()
    }
    fun render(container: LinearLayout) {
        host = container
        renderPage()
    }
    private fun renderPage() {
        val root = host ?: return
        root.removeAllViews()
        root.orientation = LinearLayout.VERTICAL
        mainToolbar?.visibility = if (page == "HOME") View.VISIBLE else View.GONE
        if (page == "CREATE") {
            // Keep the two independently scrolling catalog rails and a fixed review footer.
            drawCreate(root)
            return
        }
        when (page) {
            "REVIEW" -> sectionScreenHeader(root, "Review Order", "Check items and quantities")
            "DRAFTS" -> sectionScreenHeader(root, "Draft Orders", "Continue a saved order")
            "PENDING_DELIVERY" -> sectionScreenHeader(root, "Pending Delivery", "Orders awaiting delivery")
            "SHORT_DELIVERY" -> sectionScreenHeader(root, "Short Delivery", "Orders with missing items")
            "PENDING_INVOICE" -> sectionScreenHeader(root, "Pending Invoice", "Goods received · Awaiting bill")
            "DELIVERED" -> sectionScreenHeader(root, "Delivered", "Completed orders and bills")
            "ARCHIVE" -> sectionScreenHeader(root, "Archived Orders", "Order history")
        }
        // Every non-catalog purchase page scrolls vertically. Previously these pages
        // were rendered in a fixed, non-scrollable FrameLayout on the Finance tab.
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(3), dp(5), dp(3), dp(24))
        }
        val scroller = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            addView(content)
        }
        root.addView(scroller, LinearLayout.LayoutParams(-1, 0, 1f))
        when (page) {
            "REVIEW" -> drawReview(content)
            "ARCHIVE" -> drawArchive(content)
            "DRAFTS" -> drawDrafts(content)
            "PENDING_DELIVERY" -> drawPendingDelivery(content)
            "SHORT_DELIVERY" -> drawShortDelivery(content)
            "PENDING_INVOICE" -> drawPendingInvoice(content)
            "DELIVERED" -> drawDelivered(content)
            else -> drawHome(content)
        }
    }

    private fun isArchived(order: HotelPurchaseOrder): Boolean = isDelivered(order) || isPendingInvoice(order)

    private fun isPlaced(order: HotelPurchaseOrder): Boolean =
        order.status == "PLACED" && !isArchived(order)

    private fun isDraft(order: HotelPurchaseOrder): Boolean =
        !isArchived(order) && !isPlaced(order)

    private fun openPlacedOrder(order: HotelPurchaseOrder) {
        HotelPurchaseSimpleDeliveryScreen(activity).open(order) { renderPage() }
    }

    private fun sectionHeader(label: String, count: Int): TextView = text("$label  ($count)", 17f, true).apply {
        setPadding(dp(8), dp(12), dp(8), dp(10))
        setTextColor(dark)
    }

    private fun drawHome(root: LinearLayout) {
        root.setBackgroundColor(pageBackground)
        val buckets = homeBuckets()
        root.addView(FinanceUi.action(activity, "+  Create New Order", true) {
            val available = vendors.all().filter { it.suppliedCategoryIds.isNotEmpty() }
            if (available.isEmpty()) {
                Toast.makeText(activity, "Select a vendor configured in Finance Settings > Masters > Vendor Master", Toast.LENGTH_LONG).show()
            } else {
                chooseProperty { property ->
                    entryPropertyId = property
                    selectedQuantities.clear()
                    selectedUnits.clear()
                    selectedVendorId = available.first().id
                    selectedCategoryId = null
                    editingOrder = null
                    query = ""
                    page = "CREATE"
                    renderPage()
                }
            }
        })
        root.addView(space(8))
        root.addView(FinanceUi.action(activity, if (embedded && financeActivity?.financePropertyFilter != null) "▦  Monthly Stock · All Properties" else "▦  Monthly Stock") {
            HotelMonthlyStockLedgerScreen(activity).show()
        })
        root.addView(space(20))
        root.addView(text("Orders to complete", 17f, true))
        root.addView(space(4))
        root.addView(text("${buckets.awaitingDelivery.size + buckets.shortages.size + buckets.pendingInvoice.size} orders need attention", 13f).apply {
            setTextColor(FinanceUi.muted)
        })
        root.addView(space(10))
        fun pair(first: View, second: View) {
            root.addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(first, LinearLayout.LayoutParams(0,-1,1f).apply { marginEnd = dp(5) })
                addView(second, LinearLayout.LayoutParams(0,-1,1f).apply { marginStart = dp(5) })
            }, LinearLayout.LayoutParams(-1,-2))
            root.addView(space(10))
        }
        pair(
            queueTile("Pending Delivery", buckets.awaitingDelivery.size, "Awaiting goods", FinanceUi.blueTint, blue, "PENDING_DELIVERY"),
            queueTile("Pending Invoice", buckets.pendingInvoice.size, "Awaiting bill", FinanceUi.amberTint, orange, "PENDING_INVOICE")
        )
        pair(
            queueTile("Short Delivery", buckets.shortages.size, "Missing items", FinanceUi.redTint, red, "SHORT_DELIVERY"),
            queueTile("Drafts", buckets.drafts.size, "Not yet placed", FinanceUi.surface, FinanceUi.muted, "DRAFTS")
        )
        root.addView(space(8))
        root.addView(text("Order history",17f,true))
        root.addView(space(8))
        root.addView(queueTile("Delivered", buckets.delivered.size, "Completed orders & bill references", FinanceUi.mint, green, "DELIVERED"))
    }

    private fun drawPendingDelivery(root: LinearLayout) {
        val queue = homeBuckets().awaitingDelivery
        if (queue.isEmpty()) emptyQueue(root, "No orders are awaiting delivery.")
        queue.forEach { order ->
            root.addView(orderCard(order,"Receive delivery",blue,FinanceUi.blueTint) { openPlacedOrder(order) })
            root.addView(space(8))
        }
    }

    private fun drawShortDelivery(root: LinearLayout) {
        val queue = homeBuckets().shortages
        if (queue.isEmpty()) emptyQueue(root, "No orders currently have missing items.")
        queue.forEach { order ->
            val balances = HotelPurchaseGoodsReceiptPolicy.remaining(order, receipts.forOrder(order.id))
            val shortLines = order.lines.count { (balances[it.itemId] ?: 0.0) > 0.000001 }
            root.addView(orderCard(order,"$shortLines missing items",red,FinanceUi.redTint) { openPlacedOrder(order) })
            root.addView(space(8))
        }
    }

    private fun drawPendingInvoice(root: LinearLayout) {
        val queue = homeBuckets().pendingInvoice
        if (queue.isEmpty()) emptyQueue(root, "No orders are waiting for invoices.")
        queue.forEach { order ->
            val closed = closures.get(order.id)
            val day = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.ENGLISH)
                .format(java.util.Date(closed.closedAtMillis))
            root.addView(orderCard(order,"Goods received $day · Record invoice",orange,FinanceUi.amberTint) {
                HotelPurchaseSimpleDeliveryScreen(activity).showPendingInvoice(order) { renderPage() }
            })
            root.addView(space(8))
        }
    }

    private fun drawDelivered(root: LinearLayout) {
        val queue = homeBuckets().delivered
        if (queue.isEmpty()) emptyQueue(root, "No delivered orders yet.")
        queue.forEach { order ->
            val recorded = receipts.forOrder(order.id)
            val unavailable = closures.get(order.id).unavailable.count { it.value > 0.000001 }
            root.addView(orderCard(order,"${recorded.size} deliveries · $unavailable unavailable",green,pale) {
                HotelPurchaseSimpleDeliveryScreen(activity).showHistory(order)
            })
            root.addView(space(8))
        }
    }

    private fun drawDrafts(root: LinearLayout) {
        val drafts = visibleOrders().filter(::isDraft)
        if (drafts.isEmpty()) emptyQueue(root, "No saved drafts.")
        drafts.forEach { order ->
            root.addView(orderCard(order,"Continue draft",FinanceUi.muted,FinanceUi.surface) {
                fun openDraft(property: String?) {
                    entryPropertyId = property
                    editingOrder = order
                    selectedVendorId = order.vendorId
                    selectedQuantities.clear()
                    selectedUnits.clear()
                    order.lines.forEach { selectedQuantities[it.itemId] = it.quantity; selectedUnits[it.itemId] = it.unit }
                    page = "REVIEW"
                    renderPage()
                }
                if (embedded && order.propertyId == null) chooseProperty(::openDraft)
                else openDraft(order.propertyId)
            })
            root.addView(space(8))
        }
    }

    private fun drawCreate(root: LinearLayout) {
        val availableVendors = vendors.all().filter { it.suppliedCategoryIds.isNotEmpty() }
        if (availableVendors.isEmpty()) { page = "HOME"; renderPage(); return }
        if (selectedVendorId !in availableVendors.map { it.id }) selectedVendorId = availableVendors.first().id
        // Compact navigation: back, vendor dropdown and menu on one row.
        val selectorRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(activity).apply {
            text = "‹"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(dark)
            contentDescription = "Back to pending orders"
            setOnClickListener { saveVisibleInputs(); page = "HOME"; renderPage() }
        }
        selectorRow.addView(back, LinearLayout.LayoutParams(dp(38), dp(45)))
        val spinner = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, availableVendors.map { it.name })
            setSelection(availableVendors.indexOfFirst { it.id == selectedVendorId }.coerceAtLeast(0))
        }
        selectorRow.addView(spinner, LinearLayout.LayoutParams(0, dp(45), 1f))

        root.addView(selectorRow)
        if (embedded) root.addView(text(propertyName(entryPropertyId), 13f, true).apply {
            setTextColor(green); setPadding(dp(12), dp(2), dp(12), dp(5))
        })
        // Unified item picker: exactly the same category rail, item search, +/- quantities,
        // and fixed review footer as direct received-stock entry.
        pendingFields.clear()
        FinanceSharedItemPicker(activity).render(
            root = root,
            groups = categories.all(),
            items = availableItems(),
            quantities = selectedQuantities,
            selectedUnits = selectedUnits,
            initialGroupId = selectedCategoryId,
            initialQuery = query,
            reviewLabel = "Review Order  →",
            orderSearchFrequency = orders.all().filter { it.vendorId == selectedVendorId && it.status == "PLACED" }
                .flatMap { order -> order.lines.map { it.itemId } }.groupingBy { it }.eachCount(),
            onStateChanged = { groupId, textValue ->
                selectedCategoryId = groupId
                query = textValue
            },
            onReview = {
                if (allSelectedLines().isEmpty()) {
                    Toast.makeText(activity, "Add at least one item", Toast.LENGTH_SHORT).show()
                } else {
                    page = "REVIEW"
                    renderPage()
                }
            }
        )
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val newId = availableVendors[position].id
                if (selectedVendorId != newId) {
                    selectedVendorId = newId
                    selectedQuantities.clear()
                    selectedUnits.clear()
                    selectedCategoryId = null
                    query = ""
                    pendingFields.clear()
                    renderPage()
                }
            }
        }
    }

    private fun formatQty(n: Double): String = if (n % 1.0 == 0.0) n.toLong().toString() else n.toString()
    private fun drawReview(root: LinearLayout) {
        root.addView(FinanceUi.card(activity).apply {
            if (embedded) addView(text("Property · " + propertyName(entryPropertyId), 13f, true).apply { setTextColor(green) })
            addView(text("Supplier",12f).apply { setTextColor(FinanceUi.muted) })
            addView(text(chosenVendor()?.name ?: editingOrder?.vendorName.orEmpty(), 17f, true))
            editingOrder?.let { addView(text(orders.displayNumber(it.id),13f,true).apply { setTextColor(green) }) }
        })
        root.addView(space(9))
        val lines = allSelectedLines()
        if (lines.isEmpty()) root.addView(text("No items selected"))
        lines.forEach { orderLine ->
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val label = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            label.addView(text(orderLine.itemName, 14f, true))
            val unitView = text("", 12f, true)
            FinancePurchaseUnitSelector.bind(unitView, orderLine.unit, orderLine.unit) { selectedUnits[orderLine.itemId] = it }
            label.addView(unitView, LinearLayout.LayoutParams(-1, -2))
            row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(button("−") {
                selectedQuantities[orderLine.itemId] = ((selectedQuantities[orderLine.itemId] ?: orderLine.quantity) - 1).coerceAtLeast(0.0)
                renderPage()
            }, LinearLayout.LayoutParams(dp(40), dp(45)))
            val quantity = EditText(activity).apply {
                gravity = Gravity.CENTER
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setSingleLine(true)
                textSize = 15f
                setText(formatQty(selectedQuantities[orderLine.itemId] ?: orderLine.quantity))
                setSelectAllOnFocus(true)
                setOnClickListener { selectAll() }
            }
            row.addView(quantity, LinearLayout.LayoutParams(dp(57), dp(45)))
            quantity.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    val q = s.toString().toDoubleOrNull()
                    if (q != null && q.isFinite() && q > 0) selectedQuantities[orderLine.itemId] = q
                    else selectedQuantities.remove(orderLine.itemId)
                }
                override fun afterTextChanged(s: Editable?) {}
            })
            row.addView(button("+") {
                selectedQuantities[orderLine.itemId] = (quantity.text.toString().toDoubleOrNull() ?: 0.0) + 1
                renderPage()
            }, LinearLayout.LayoutParams(dp(40), dp(45)))
            row.addView(button("×") { selectedQuantities.remove(orderLine.itemId); renderPage() }, LinearLayout.LayoutParams(dp(42), dp(45)))
            root.addView(row)
            line(root)
        }
        root.addView(space(12))
        root.addView(text("Total Items: ${lines.size}", 16f, true))
        root.addView(space(12))
        root.addView(FinanceUi.action(activity,"Place Order & Share",true) { persist("PLACED", share = true) })
        root.addView(space(8))
        root.addView(FinanceUi.action(activity,"Save Draft") { persist("DRAFT", share = false) })
        root.addView(space(8))
        root.addView(FinanceUi.action(activity,"+ Add More Items") { page = "CREATE"; renderPage() })

    }
    private fun persist(status: String, share: Boolean) {
        val vendor = chosenVendor()
        if (vendor == null) { Toast.makeText(activity, "Choose a vendor", Toast.LENGTH_SHORT).show(); return }
        val lines = allSelectedLines()
        if (lines.isEmpty()) { Toast.makeText(activity, "Add at least one item", Toast.LENGTH_SHORT).show(); return }
        try {
            val existing = editingOrder
            if (existing != null && !isDraft(existing)) {
                Toast.makeText(activity, "Placed orders cannot be edited. Use receiving to record deliveries.", Toast.LENGTH_LONG).show()
                return
            }
            if (embedded) financeActivity!!.requireCurrentPropertyId(requireNotNull(entryPropertyId) { "Select the order property" })
            val order = HotelPurchaseOrder(
                id = existing?.id ?: UUID.randomUUID().toString(), vendorId = vendor.id,
                vendorName = vendor.name, createdAtMillis = existing?.createdAtMillis ?: System.currentTimeMillis(),
                lines = lines, status = status, propertyId = entryPropertyId
            )
            orders.save(order)
            editingOrder = null
            page = "HOME"
            renderPage()
            if (share) share(order)
            else Toast.makeText(activity, "Draft saved", Toast.LENGTH_SHORT).show()
        } catch (error: Exception) { Toast.makeText(activity, error.message ?: "Unable to save order", Toast.LENGTH_LONG).show() }
    }
    private fun share(order: HotelPurchaseOrder) {
        val message = buildString {
            appendLine("PURCHASE ORDER")
            appendLine("Vendor: ${order.vendorName}")
            if (order.propertyId != null) appendLine("Property: ${propertyName(order.propertyId)}")
            appendLine("Order No: ${orders.displayNumber(order.id)}")
            appendLine()
            order.lines.forEachIndexed { index, line -> appendLine("${index + 1}. ${line.itemName} - ${formatQty(line.quantity)} ${line.unit}") }
            appendLine()
            appendLine("Please confirm availability and delivery.")
        }
        val intent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, message) }
        activity.startActivity(Intent.createChooser(intent, "Share purchase order"))
    }
    private fun drawArchive(root: LinearLayout) {
        val archived = visibleOrders().filter(::isArchived)
        if (archived.isEmpty()) root.addView(text("No completed orders yet"))
        val invoiceStore = HotelPurchaseInvoiceStore(activity)
        archived.groupBy { it.vendorId }.forEach { (_, vendorOrders) ->
            val name = vendors.all().firstOrNull { it.id == vendorOrders.first().vendorId }?.name
                ?: vendorOrders.first().vendorName
            root.addView(space(10))
            root.addView(text("$name  â€¢  ${vendorOrders.size} archived orders", 17f, true))
            vendorOrders.forEach { order ->
                val verified = workflows.get(order.id).archived
                val tag = if (verified) "Completed & approved" else "Previously archived (unverified)"
                root.addView(button("${orders.displayNumber(order.id)}  â€¢  ${order.lines.size} items  â€¢  $tag") {
                    val orderReceipts = receipts.forOrder(order.id)
                    val remaining = HotelPurchaseGoodsReceiptPolicy.remaining(order, orderReceipts)
                    val invoiceDocs = invoiceStore.forOrder(order.id)
                    val audit = workflows.get(order.id)
                    val message = buildString {
                        appendLine("Vendor: $name")
                        appendLine("PO: ${orders.displayNumber(order.id)}")
                        appendLine("Status: $tag")
                        appendLine("Deliveries: ${orderReceipts.size}")
                        appendLine()
                        appendLine("ORDER AND RECEIPT")
                        order.lines.forEach { item ->
                            appendLine("${item.itemName}: ${formatQty(item.quantity)} ${item.unit} ordered, " +
                                "${formatQty(item.quantity - (remaining[item.itemId] ?: 0.0))} received")
                        }
                        appendLine()
                        appendLine("SUPPLIER DOCUMENTS (${invoiceDocs.size})")
                        invoiceDocs.forEach { doc ->
                            appendLine("${doc.kind}: ${doc.invoiceNumber}, ${doc.invoiceDate}, Rs ${doc.amount}")
                        }
                        appendLine("Net documented: Rs ${invoiceStore.netAmount(order.id)}")
                        appendLine("Invoice verified: ${if (invoiceStore.isVerified(order.id)) "Yes" else "No / historical"}")
                        appendLine()
                        appendLine("DELIVERY / APPROVAL HISTORY")
                        audit.events.forEach { event -> appendLine("${event.action}: ${event.note}") }
                    }
                    AlertDialog.Builder(activity).setTitle("$name â€¢ Archived Purchase Order")
                        .setMessage(message)
                        .setNegativeButton("Close", null)
                        .setPositiveButton("Share PO") { _, _ -> share(order) }.show()
                })
            }
        }
    }
    fun showMenu(anchor: View, onChanged: () -> Unit = {}) {
        PopupMenu(activity, anchor).apply {
            menu.add("Monthly Stock")


            menu.add("Draft Orders")
            menu.add("Delivered Orders")
            setOnMenuItemClickListener { item ->
                when (item.title.toString()) {
                    "Monthly Stock" -> HotelMonthlyStockLedgerScreen(activity).show()


                    "Draft Orders" -> { saveVisibleInputs(); page = "DRAFTS"; renderPage() }
                    "Delivered Orders" -> { saveVisibleInputs(); page = "DELIVERED"; renderPage() }
                }
                true
            }
            show()
        }
    }
    fun navigateBack(): Boolean {
        if (page == "HOME") return false
        if (page == "REVIEW") { page = "CREATE"; renderPage(); return true }
        if (page == "CREATE") saveVisibleInputs()
        page = "HOME"
        renderPage()
        return true
    }
}
