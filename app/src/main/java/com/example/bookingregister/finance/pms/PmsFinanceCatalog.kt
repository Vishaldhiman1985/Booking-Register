package com.example.bookingregister.finance.pms

import android.content.Context
import com.example.bookingregister.finance.dev.*
import com.example.bookingregister.finance.domain.FinanceV25VendorSelectionPolicy
import org.json.JSONObject

/** Same immutable, global master for every property. No per-property catalog copy. */
internal class PmsFinanceCatalog(context: Context) {
    val expense = FinanceExpenseCatalogLoader.load(context)
    val types = expense.allTypes.filter { it.first.code != FinanceV25VendorSelectionPolicy.STAFF_CATEGORY }
    val search = FinanceExpenseSmartSearch(expense)
    val items by lazy {
        // Original IDs win over matching expanded catalog rows, as in frozen Finance.
        val masters = HotelPurchaseMasterCatalog.items
        val original = HotelPurchaseItems.items.map { item ->
            val matching = masters.firstOrNull { it.categoryId == item.categoryId && it.name.equals(item.name, true) }
            item.copy(synonyms = (item.synonyms + matching?.synonyms.orEmpty()).distinct())
        }
        (original + masters.filter { master -> original.none {
            it.categoryId == master.categoryId && it.name.equals(master.name, true)
        } }).distinctBy { it.id }
    }
    private val unitDefaults by lazy {
        JSONObject(context.assets.open("finance_purchase_unit_defaults_v1.json").bufferedReader().use { it.readText() })
    }
    fun allowed(vendor: PmsVendor?): List<Pair<SmartExpenseCategory, SmartExpenseType>> =
        if (vendor == null) types else if (vendor.archived) emptyList() else types.filter {
            FinanceV25VendorSelectionPolicy.permitted(it.first.code, it.second.code, vendor.typeCodes, null)
        }
    fun itemSearch(query: String, group: String?) = FinanceOrderItemSearch.displayedItems(items, group, query)
    fun unit(item: HotelPurchaseItem): String = unitDefaults.optJSONObject(item.id)?.optString("stock", item.unit) ?: item.unit
    fun purchaseUnit(item:HotelPurchaseItem):String=unitDefaults.optJSONObject(item.id)?.optString("purchase",item.unit) ?: item.unit
    fun physicalItems(type:String?):List<HotelPurchaseItem> = items.filter { it.active && it.unit != "service" &&
        (type==null || (it.categoryId in config(type).groupIds && FinanceFuelStockPolicy.allows(type,it))) }
    fun config(code: String) = FinanceGlobalCatalogDefaults.forType(code)
}
