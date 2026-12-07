package com.example.bookingregister.catalogue

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonParser
import java.util.Locale

internal data class HotelPurchaseCategory(val id: String, val name: String)
internal data class HotelPurchaseItem(
    val id: String, val categoryId: String, val name: String, val unit: String,
    val active: Boolean = true, val synonyms: List<String> = emptyList()
)
internal data class HistoricalItem(
    val id: String, val categoryId: String, val name: String, val unit: String,
    val synonyms: List<String>, val selectionId: String
)
internal data class PurchaseUnitDefault(val stock: String, val purchase: String)
private data class PurchaseSeed(
    val version: String, val groups: List<HotelPurchaseCategory>, val items: List<HotelPurchaseItem>,
    val historicalItems: List<HistoricalItem>
)

/** Immutable seed only. No IO at app startup and no mutable preferences. */
internal class CatalogueSeed private constructor(
    val version: String,
    val expense: SmartExpenseCatalog,
    val groups: List<HotelPurchaseCategory>,
    val items: List<HotelPurchaseItem>,
    val historicalItems: List<HistoricalItem>,
    val units: Map<String, PurchaseUnitDefault>
) {
    val categoriesByCode = expense.categories.associateBy { it.code }
    val typesByCode = expense.allTypes.associateBy { it.second.code }
    val groupsById = groups.associateBy { it.id }
    val itemsById = items.associateBy { it.id }
    val historicalById = historicalItems.associateBy { it.id }
    // Preserve these seven exact legacy inconsistencies without treating services as stock.
    // New or unexpected inconsistent seed data must still fail validation.
    val unitReviewIds = setOf("master_0942", "master_1233", "master_1234", "master_1235",
        "master_1236", "master_1237", "master_1238")
    private val searchEngine = FinanceExpenseSmartSearch(expense)
    private val itemIndex = items.associate { item ->
        item.id to FinanceExpenseSmartSearch.normalize((listOf(item.id, item.name) + item.synonyms).joinToString(" "))
    }
    init {
        expense.validate()
        require(version == "finance-reference-v1")
        require(groups.size == 28 && groupsById.size == groups.size)
        require(items.size == 1318 && itemsById.size == items.size)
        require(historicalItems.size == 19 && historicalById.size == historicalItems.size)
        require(historicalById.keys.intersect(itemsById.keys).isEmpty())
        require(units.keys == itemsById.keys)
        require(items.all { it.id.isNotBlank() && it.name.isNotBlank() && it.categoryId in groupsById &&
            it.unit in FinancePurchaseUnitPolicy.units && units.getValue(it.id).stock == it.unit &&
            units.getValue(it.id).purchase in FinancePurchaseUnitPolicy.units })
        require(items.filter { units.getValue(it.id).purchase !in
            FinancePurchaseUnitPolicy.options(it.unit, it.unit) }.map { it.id }.toSet() == unitReviewIds) {
            "Unexpected legacy purchase/stock unit conflict"
        }
        require(unitReviewIds.all { itemsById.getValue(it).unit == "piece" &&
            units.getValue(it).purchase == "service" })
        require(historicalItems.all { h ->
            val selected = itemsById[h.selectionId]
            selected != null && selected.categoryId == h.categoryId && selected.name.equals(h.name, true)
        })
        require(FinanceGlobalCatalogDefaults.groupsByType.keys.all { it in typesByCode })
        require(FinanceGlobalCatalogDefaults.groupsByType.values.flatten().toSet() == groupsById.keys)
        require(FinanceGlobalCatalogDefaults.initiallyStockable.all { it in typesByCode })
    }
    fun expenseSearch(query: String, limit: Int = 50): SmartExpenseSearchResult {
        val exact = typesByCode[query.trim().uppercase(Locale.ROOT)]
        return if (exact != null) SmartExpenseSearchResult(listOf(SmartExpenseSuggestion(exact.first, exact.second,
            SmartMatchKind.EXACT, 100, false)), false, false)
        else searchEngine.search(query, limit)
    }
    fun itemSearch(query: String, groupId: String?, offset: Int = 0, limit: Int = 50): List<HotelPurchaseItem> {
        require(query.length <= 100 && offset >= 0 && limit in 1..100)
        require(groupId == null || groupId in groupsById)
        val words = FinanceExpenseSmartSearch.normalize(query).split(" ").filter { it.isNotEmpty() }
        return items.asSequence().filter { item -> (groupId == null || item.categoryId == groupId) &&
            words.all { word -> itemIndex.getValue(item.id).contains(word) } }
            .drop(offset).take(limit).toList()
    }
    /** Historical lookup never rewrites the original ID or stock unit. */
    fun historicalItem(id: String): HotelPurchaseItem? = itemsById[id] ?: historicalById[id]?.let {
        HotelPurchaseItem(it.id, it.categoryId, it.name, it.unit, false, it.synonyms)
    }
    companion object {
        fun load(context: Context): CatalogueSeed = parse(
            context.assets.open("catalogue/expense-master.json").bufferedReader().use { it.readText() },
            context.assets.open("catalogue/purchase-master.json").bufferedReader().use { it.readText() },
            context.assets.open("catalogue/purchase-unit-defaults.json").bufferedReader().use { it.readText() }
        )
        fun parse(expenseJson: String, purchaseJson: String, unitJson: String): CatalogueSeed {
            val obj = JsonParser.parseString(expenseJson).asJsonObject
            fun strings(a: com.google.gson.JsonArray) = a.map { it.asString }
            val categories = obj.getAsJsonArray("categories").map { el ->
                val c = el.asJsonObject
                SmartExpenseCategory(c["code"].asString, c["name"].asString,
                    c["visible_in_small_hotel_preset"].asBoolean, c.getAsJsonArray("types").map { raw ->
                        val t = raw.asJsonObject
                        SmartExpenseType(t["code"].asString, t["name"].asString, strings(t.getAsJsonArray("aliases")),
                            t["enabled_by_default"].asBoolean, t["requires_accountant_review"].asBoolean,
                            t["statutory_mapping_hint"].asString)
                    })
            }
            val clarifications = obj.getAsJsonArray("search_disambiguation").map { raw ->
                val c = raw.asJsonObject
                SmartExpenseClarification(c["query"].asString, c.getAsJsonArray("choices").map { entry ->
                    val v = entry.asJsonObject
                    SmartExpenseChoice(v["label"].asString, v["type_code"].asString)
                })
            }
            val seed = Gson().fromJson(purchaseJson, PurchaseSeed::class.java)
            val units = JsonParser.parseString(unitJson).asJsonObject.entrySet().associate { (id, raw) ->
                val v = raw.asJsonObject
                id to PurchaseUnitDefault(v["stock"].asString, v["purchase"].asString)
            }
            return CatalogueSeed(seed.version, SmartExpenseCatalog(categories, clarifications),
                seed.groups.toList(), seed.items.toList(), seed.historicalItems.toList(), units)
        }
    }
}
