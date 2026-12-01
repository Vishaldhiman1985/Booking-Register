package com.example.bookingregister.finance.dev

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Quantities only. This store never writes accounting, payment, inventory values or Purchase data. */
data class HotelStockQuantity(val itemId: String, val name: String, val unit: String, val quantity: Double)

/** Unapproved physical count, tied to the stock available when it was entered. */
internal data class HotelStockDraftLine(val count: HotelStockQuantity, val opening: Double, val received: Double)

data class HotelStockMonth(
    val month: String,
    val opening: List<HotelStockQuantity>,
    val purchased: List<HotelStockQuantity>,
    val closing: List<HotelStockQuantity>,
    val approvedAtMillis: Long,
    val approvedBy: String,
    val purchaseReceiptIds: List<String>
)

object HotelMonthlyStockPolicy {
    private const val EPS = 0.000001
    fun validMonth(month: String): YearMonth = YearMonth.parse(month)

    /**
     * Receipts keep the unit staff actually selected. Only known metric equivalents
     * share a stock balance; a packet/piece/kg are separate balances without a pack size.
     */
    fun key(item: HotelStockQuantity): Pair<String, String> =
        item.itemId to FinancePurchaseUnitPolicy.stockFamily(item.unit)

    fun quantityIn(item: HotelStockQuantity, targetUnit: String): Double =
        FinancePurchaseUnitPolicy.convertStock(item.quantity, item.unit, targetUnit)

    fun merge(items: List<HotelStockQuantity>): List<HotelStockQuantity> {
        val result = linkedMapOf<Pair<String, String>, HotelStockQuantity>()
        val names = mutableMapOf<String, String>()
        for (item in items) {
            require(item.itemId.isNotBlank() && item.name.isNotBlank() && item.unit.isNotBlank())
            require(item.quantity.isFinite() && item.quantity >= 0) { "Negative or invalid stock is not permitted" }
            require(names.putIfAbsent(item.itemId, item.name)?.let { it == item.name } != false) {
                "Item name changed: ${item.name}"
            }
            val id = key(item)
            val previous = result[id]
            val sum = if (previous == null) item.quantity else previous.quantity + quantityIn(item, previous.unit)
            require(sum.isFinite()) { "Invalid total stock for ${item.name}" }
            result[id] = (previous ?: item).copy(quantity = sum)
        }
        return result.values.toList()
    }

    fun balance(opening: List<HotelStockQuantity>, purchases: List<HotelStockQuantity>, closing: List<HotelStockQuantity>): List<HotelStockQuantity> {
        val starts = merge(opening).associateBy(::key)
        val bought = merge(purchases).associateBy(::key)
        val ends = merge(closing).associateBy(::key)
        val ids = (starts.keys + bought.keys + ends.keys).distinct()
        return ids.map { id ->
            val example = starts[id] ?: bought[id] ?: ends.getValue(id)
            for (item in listOfNotNull(starts[id], bought[id], ends[id])) {
                require(item.name == example.name) { "Item name changed: ${example.name}" }
            }
            val available = (starts[id]?.let { quantityIn(it, example.unit) } ?: 0.0) +
                (bought[id]?.let { quantityIn(it, example.unit) } ?: 0.0)
            val counted = ends[id]?.let { quantityIn(it, example.unit) }
                ?: throw IllegalArgumentException("Count remaining stock for ${example.name} (${example.unit}), including 0")
            require(available.isFinite() && counted <= available + EPS) {
                "${example.name} (${example.unit}): closing stock exceeds opening + receipts; check missing purchases or stock transfers"
            }
            example.copy(quantity = (available - counted).coerceAtLeast(0.0))
        }
    }
    /** Only stock actually available this month needs a physical count. */
    fun requiredCounts(opening: List<HotelStockQuantity>, received: List<HotelStockQuantity>): List<HotelStockQuantity> =
        merge(opening + received).filter { it.quantity > 0.0 }

    internal fun draftLines(opening: List<HotelStockQuantity>, received: List<HotelStockQuantity>,
                            entered: List<HotelStockQuantity>): List<HotelStockDraftLine> {
        val required = requiredCounts(opening, received).associateBy(::key)
        val starts = merge(opening).associateBy(::key)
        val purchases = merge(received).associateBy(::key)
        return merge(entered).map { count ->
            val id = key(count)
            val available = requireNotNull(required[id]) { "Stock line is no longer available: ${count.name}" }
            require(available.name == count.name) { "Stock item changed: ${count.name}" }
            HotelStockDraftLine(count,
                starts[id]?.let { quantityIn(it, count.unit) } ?: 0.0,
                purchases[id]?.let { quantityIn(it, count.unit) } ?: 0.0)
        }
    }

    /** Any changed opening or received quantity requires a fresh count for that item. */
    internal fun validDraftCounts(opening: List<HotelStockQuantity>, received: List<HotelStockQuantity>,
                                  draft: List<HotelStockDraftLine>): List<HotelStockQuantity> {
        val required = requiredCounts(opening, received).associateBy(::key)
        val starts = merge(opening).associateBy(::key)
        val purchases = merge(received).associateBy(::key)
        return draft.mapNotNull { entry ->
            val count = entry.count
            val id = key(count)
            val available = required[id] ?: return@mapNotNull null
            val start = starts[id]?.let { quantityIn(it, count.unit) } ?: 0.0
            val incoming = purchases[id]?.let { quantityIn(it, count.unit) } ?: 0.0
            if (available.name == count.name && kotlin.math.abs(start - entry.opening) <= EPS &&
                kotlin.math.abs(incoming - entry.received) <= EPS) count else null
        }
    }

    /** A missing positive-stock count is an error, never an implicit physical zero. */
    fun completeClosing(opening: List<HotelStockQuantity>, received: List<HotelStockQuantity>,
                        entered: List<HotelStockQuantity>): List<HotelStockQuantity> {
        val enteredById = merge(entered).associateBy(::key)
        val baseline = merge(opening + received).associateBy(::key)
        val result = baseline.map { (id, item) ->
            val chosen = enteredById[id]
            require(chosen != null || item.quantity == 0.0) {
                "Count remaining stock for ${item.name} (${item.unit}), including 0"
            }
            if (chosen != null) require(chosen.name == item.name) { "The name changed for ${item.name}; reconcile the catalog first" }
            item.copy(quantity = chosen?.let { quantityIn(it, item.unit) } ?: 0.0)
        } + enteredById.filterKeys { it !in baseline }.values
        balance(opening, received, result)
        return result
    }

}

/** Uses a new, Finance DEV-only preferences file. Existing PO and receipt stores are untouched. */
class HotelMonthlyStockStore(private val context: Context) {
    private val prefs = FinanceStorage.prefs(context, "finance_dev_monthly_stock_v1", Context.MODE_PRIVATE)
    private val receipts = HotelPurchaseGoodsReceiptStore(context)
    private val directReceipts = FinanceExpenseStockLinkStore(context)

    fun all(): List<HotelStockMonth> {
        val a = JSONArray(prefs.getString("months", "[]") ?: "[]")
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            HotelStockMonth(
                month = o.getString("month"),
                opening = readLines(o.getJSONArray("opening")),
                purchased = readLines(o.getJSONArray("purchased")),
                closing = readLines(o.getJSONArray("closing")),
                approvedAtMillis = o.getLong("approvedAtMillis"),
                approvedBy = o.optString("approvedBy", ""),
                purchaseReceiptIds = (o.optJSONArray("purchaseReceiptIds") ?: JSONArray()).let { ids ->
                    (0 until ids.length()).map { ids.getString(it) }
                }
            )
        }.sortedBy { it.month }
    }

    private fun readLines(a: JSONArray) = (0 until a.length()).map { i ->
        a.getJSONObject(i).let { o -> HotelStockQuantity(o.getString("itemId"), o.getString("name"), o.getString("unit"), o.getDouble("quantity")) }
    }

    private fun encodeLines(lines: List<HotelStockQuantity>) = JSONArray().apply {
        lines.forEach { q -> put(JSONObject().apply {
            put("itemId", q.itemId); put("name", q.name); put("unit", q.unit); put("quantity", q.quantity)
        }) }
    }

    private fun encode(m: HotelStockMonth) = JSONObject().apply {
        put("month", m.month); put("opening", encodeLines(m.opening))
        put("purchased", encodeLines(m.purchased)); put("closing", encodeLines(m.closing))
        put("approvedAtMillis", m.approvedAtMillis); put("approvedBy", m.approvedBy)
        put("purchaseReceiptIds", JSONArray(m.purchaseReceiptIds))
    }

    fun purchased(month: String): Pair<List<HotelStockQuantity>, List<String>> {
        val period = HotelMonthlyStockPolicy.validMonth(month)
        val matching = receipts.all().filter {
            val date = Instant.ofEpochMilli(it.receivedAtMillis).atZone(ZoneId.systemDefault()).toLocalDate()
            YearMonth.from(date) == period
        }
        val poQuantities = matching.flatMap { receipt -> receipt.lines.filter { it.receivedQuantity > 0 }.map {
            HotelStockQuantity(it.itemId, it.itemName, it.unit, it.receivedQuantity)
        } }
        val direct = directReceipts.directReceiptsForMonth(month)
        val directQuantities = direct.flatMap { receipt -> receipt.lines.map {
            HotelStockQuantity(it.itemId, it.itemName, it.unit, it.quantity)
        } }
        val ids = (matching.map { it.id } + direct.map { it.receiptId }).distinct().sorted()
        // LINKED_PO has no new quantities: PO receipts were already included above.
        return HotelMonthlyStockPolicy.merge(poQuantities + directQuantities) to ids
    }
    fun pendingCount(month: String): Int = directReceipts.pendingThroughMonth(month).size

    /** Drafts are stored separately from approved months and never carry forward. */
    fun closingDraft(month: String, opening: List<HotelStockQuantity>, received: List<HotelStockQuantity>): List<HotelStockQuantity> {
        HotelMonthlyStockPolicy.validMonth(month)
        if (all().any { it.month == month }) return emptyList()
        val data = JSONArray(prefs.getString("closingDraft:$month", "[]") ?: "[]")
        val draft = (0 until data.length()).map { index ->
            val row = data.getJSONObject(index)
            HotelStockDraftLine(readLines(row.getJSONArray("count")).single(), row.getDouble("opening"), row.getDouble("received"))
        }
        return HotelMonthlyStockPolicy.validDraftCounts(opening, received, draft)
    }

    fun saveClosingDraft(month: String, opening: List<HotelStockQuantity>, received: List<HotelStockQuantity>, counts: List<HotelStockQuantity>) {
        val period = HotelMonthlyStockPolicy.validMonth(month)
        require(period < YearMonth.now() || (period == YearMonth.now() && LocalDate.now().dayOfMonth == period.lengthOfMonth())) { "Count on the final calendar day or later" }
        require(all().none { it.month >= month } && this.opening(month) != null) { "This month is not open for counting" }
        val entries = HotelMonthlyStockPolicy.draftLines(opening, received, counts)
        val data = JSONArray().apply { entries.forEach { entry ->
            put(JSONObject().apply {
                put("count", encodeLines(listOf(entry.count)))
                put("opening", entry.opening)
                put("received", entry.received)
            })
        } }
        check(prefs.edit().putString("closingDraft:$month", data.toString()).commit()) { "Draft count was not saved" }
    }

    /** Earliest physical receipt, not order or invoice date. */
    fun firstReceiptMonth(): YearMonth? {
        val po = receipts.all().map { YearMonth.from(Instant.ofEpochMilli(it.receivedAtMillis).atZone(ZoneId.systemDefault())) }
        val direct = directReceipts.all().filter { it.state == FinanceExpenseStockPolicy.RECEIVED_DIRECT && it.receivedOn != null && it.lines.isNotEmpty() }
            .mapNotNull { it.receivedOn?.let { date -> YearMonth.from(LocalDate.parse(date)) } }
        return (po + direct).minOrNull()
    }

    /** Initial stock is entered once before the first monthly close; later months inherit the preceding approved close. */
    fun opening(month: String): List<HotelStockQuantity>? {
        val previous = HotelMonthlyStockPolicy.validMonth(month).minusMonths(1).toString()
        return all().find { it.month == previous }?.closing?.filter { it.quantity > 0.0 }
            ?: initialOpening(month)
    }

    fun savedInitialMonths(): List<String> {
        val root = JSONObject(prefs.getString("initialOpenings", "{}") ?: "{}")
        return root.keys().asSequence().toList().sorted()
    }

    fun initialOpening(month: String): List<HotelStockQuantity>? {
        val root = JSONObject(prefs.getString("initialOpenings", "{}") ?: "{}")
        return root.optJSONArray(month)?.let(::readLines)
    }

    fun setInitialOpening(month: String, quantities: List<HotelStockQuantity>) {
        HotelMonthlyStockPolicy.validMonth(month)
        require(all().none { it.month == month }) { "Month is already closed" }
        require(all().none { it.month < month }) { "Cannot introduce a new initial stock after stock closing has begun" }
        val merged = HotelMonthlyStockPolicy.merge(quantities)
        val root = JSONObject(prefs.getString("initialOpenings", "{}") ?: "{}")
                require(!root.has(month)) { "Initial opening stock is already saved; use Edit Opening with a reason" }
        // FINANCE_STOCK_LEDGER_DIRECT_V18: only one initial month per inventory timeline.
        require(savedInitialMonths().isEmpty()) { "Initial stock month was already declared. Correct that original month instead." }
        root.put(month, encodeLines(merged))
        check(prefs.edit().putString("initialOpenings", root.toString()).commit()) { "Opening stock was not saved" }
    }

    fun approve(month: String, counts: List<HotelStockQuantity>, managerName: String, expectedReceiptIds: List<String>? = null): HotelStockMonth {
        val period = HotelMonthlyStockPolicy.validMonth(month)
        require(period < YearMonth.now() || (period == YearMonth.now() && LocalDate.now().dayOfMonth == period.lengthOfMonth())) { "Closing is allowed on the last calendar day, or afterward when overdue" }
        require(managerName.isNotBlank()) { "Manager name is required" }
        val overdueStock = directReceipts.pendingThroughMonth(month)
        require(overdueStock.isEmpty()) {
            "${overdueStock.size} stockable expense(s) are still pending. Complete Stock Pending before closing $month."
        }
        val history = all()
        require(history.none { it.month == month }) { "This month is already closed" }
        require(history.none { it.month > month }) { "Close stock months in chronological order" }
        val beginning = opening(month) ?: throw IllegalStateException("Set initial opening stock or close the previous month first")
        val previous = history.lastOrNull()
        if (previous != null) require(YearMonth.parse(previous.month).plusMonths(1) == period) {
            "Close the intervening month before proceeding"
        }
        val (received, ids) = purchased(month)
        require(expectedReceiptIds == null || expectedReceiptIds == ids) { "Deliveries changed while counting. Reopen this count and review the latest items." }
        val catalog = HotelPurchaseCustomItemStore(context).catalogItems(true).associateBy { it.id }
        val ownerSettings = HotelStockDepartmentSettings(context)
        val unassigned = HotelMonthlyStockPolicy.requiredCounts(beginning, received).firstOrNull {
            ownerSettings.owner(it.itemId, catalog[it.itemId]?.categoryId) == HotelStockDepartmentPolicy.REVIEW
        }
        require(unassigned == null) { "Assign a department to ${unassigned?.name} in Monthly Stock before closing" }
        val mergedCounts = HotelMonthlyStockPolicy.completeClosing(beginning, received, counts)
        HotelMonthlyStockPolicy.balance(beginning, received, mergedCounts)
        val result = HotelStockMonth(month, HotelMonthlyStockPolicy.merge(beginning), received, mergedCounts,
            System.currentTimeMillis(), managerName.trim(), ids)
        val next = JSONArray().apply { (history + result).forEach { put(encode(it)) } }
        check(prefs.edit().putString("months", next.toString()).remove("closingDraft:$month").commit()) { "Stock closing was not saved" }
        return result
    }

    /** Supervised amendments retain an append-only audit of before/after quantities. */
    private fun updatedAmendAudit(month: String, kind: String, reason: String, before: List<HotelStockQuantity>, after: List<HotelStockQuantity>): String {
        val history = JSONArray(prefs.getString("stockAmendments", "[]") ?: "[]")
        history.put(JSONObject().apply {
            put("month", month); put("kind", kind); put("reason", reason.trim())
            put("timestampMillis", System.currentTimeMillis())
            put("before", encodeLines(before)); put("after", encodeLines(after))
        })
        return history.toString()
    }

    fun corrections(month: String): List<String> {
        val history = JSONArray(prefs.getString("stockAmendments", "[]") ?: "[]")
        return (0 until history.length()).mapNotNull { idx ->
            val entry = history.getJSONObject(idx)
            if (entry.optString("month") != month) null
            else "${entry.optString("kind")} · ${entry.optString("reason")}"
        }
    }

    fun amendOpening(month: String, entered: List<HotelStockQuantity>, reason: String) {
        require(reason.trim().length >= 5) { "Enter a meaningful correction reason (at least 5 characters)" }
        val before = initialOpening(month) ?: throw IllegalStateException("There is no saved initial opening for this month")
        require(all().none { it.month >= month }) { "Opening cannot be changed after this or a later month was approved" }
        val after = HotelMonthlyStockPolicy.merge(entered)
        val root = JSONObject(prefs.getString("initialOpenings", "{}") ?: "{}")
        val audit = updatedAmendAudit(month, "OPENING", reason, before, after)
        root.put(month, encodeLines(after))
        check(prefs.edit().putString("initialOpenings", root.toString())
            .putString("stockAmendments", audit).commit()) { "Opening correction was not saved" }
    }

    fun amendClosing(month: String, entered: List<HotelStockQuantity>, reason: String, managerName: String) {
        require(reason.trim().length >= 5) { "Enter a meaningful correction reason (at least 5 characters)" }
        require(managerName.isNotBlank()) { "Approving manager is required" }
        val history = all()
        val current = history.find { it.month == month } ?: throw IllegalStateException("Month has not been approved")
        require(history.none { it.month > month }) { "Later months are approved. Reconcile later months before changing this closing" }
        require(!receiptsChangedAfterClose(month)) { "Receipts changed after approval; reconcile purchases before correcting stock" }
        val after = HotelMonthlyStockPolicy.completeClosing(current.opening, current.purchased, entered)
        HotelMonthlyStockPolicy.balance(current.opening, current.purchased, after)
        val audit = updatedAmendAudit(month, "CLOSING by ${managerName.trim()}", reason, current.closing, after)
        val updated = current.copy(closing = after, approvedAtMillis = System.currentTimeMillis(), approvedBy = managerName.trim())
        val next = JSONArray().apply { history.map { if (it.month == month) updated else it }.forEach { put(encode(it)) } }
        check(prefs.edit().putString("months", next.toString())
            .putString("stockAmendments", audit).commit()) { "Closing correction was not saved" }
    }

    /** A later backdated receipt must be investigated; approved stock is never silently recomputed. */
    fun receiptsChangedAfterClose(month: String): Boolean {
        val closed = all().find { it.month == month } ?: return false
        return purchased(month).second != closed.purchaseReceiptIds
    }
}
