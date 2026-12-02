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
    private val seedItems by lazy {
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
    private var visibility:Map<String,Map<*,*>> = emptyMap()
    fun loadVisibility(raw:Any?){
        visibility=PmsPurchaseDecode.list(PmsPurchaseDecode.map(raw),"entries").associateBy{PmsPurchaseDecode.str(it,"category")}
    }
    fun visibilityRevision(code:String)=(visibility[code]?.get("revision") as? Number)?.toLong()?:0L
    fun categoryVisible(category:SmartExpenseCategory)=(visibility[category.code]?.get("visible") as? Boolean)?:category.visibleByDefault
    fun typeSetting(category:SmartExpenseCategory,type:SmartExpenseType)=((visibility[category.code]?.get("types") as? Map<*,*>)?.get(type.code) as? Boolean)
    fun typeVisible(category:SmartExpenseCategory,type:SmartExpenseType)=categoryVisible(category)&&(typeSetting(category,type)?:type.enabledByDefault)
    fun vendorSelectable(category:SmartExpenseCategory,type:SmartExpenseType)=categoryVisible(category)&&(typeSetting(category,type)?:true)
    fun expenseAllowed(vendor:PmsVendor?)=allowed(vendor).filter{typeVisible(it.first,it.second)}
    private fun row(kind:String,key:String)=preferences[kind+"_"+key]
    private fun value(kind:String,key:String)=row(kind,key)?.get("value") as? Map<*,*>
    val allGroups:List<Pair<HotelPurchaseCategory,Boolean>> get(){
        val base=HotelPurchaseCatalog.categories.associateBy{it.id}.toMutableMap()
        preferences.values.filter{it["kind"]=="GROUP"}.forEach{r->
            val v=r["value"] as Map<*,*>;val key=r["key"] as String
            base[key]=HotelPurchaseCategory(key,v["name"] as String)
        }
        return base.values.map{it to (value("GROUP",it.id)?.get("active")!=false)}
    }
    val groups get()=allGroups.filter{it.second}.map{it.first}
    val items:List<HotelPurchaseItem> get(){
        val base=seedItems.associateBy{it.id}.toMutableMap()
        preferences.values.filter{it["kind"]=="ITEM"}.forEach{r->
            val v=r["value"] as Map<*,*>;val key=r["key"] as String
            base[key]=HotelPurchaseItem(key,v["group"] as String,v["name"] as String,v["stockUnit"] as String,v["active"] as Boolean,(v["aliases"] as List<*>).map{it as String})
        }
        return base.values.toList()
    }
    fun itemLocked(item:HotelPurchaseItem)=seedItems.any{it.id==item.id}||row("ITEM",item.id)?.get("used")==true
    fun itemSearch(query: String, group: String?) = FinanceOrderItemSearch.displayedItems(items.filter{it.categoryId in groups.map{g->g.id}}, group, query)
    fun unit(item: HotelPurchaseItem): String = (value("ITEM",item.id)?.get("stockUnit") as? String) ?: unitDefaults.optJSONObject(item.id)?.optString("stock", item.unit) ?: item.unit
    private var preferences:Map<String,Map<*,*>> = emptyMap()
    fun loadDefaults(raw:Any?){
        preferences=PmsPurchaseDecode.list(PmsPurchaseDecode.map(raw),"entries").associateBy{PmsPurchaseDecode.str(it,"id")}
    }
    fun preferenceRevision(kind:String,key:String):Long=(preferences[kind+"_"+key]?.get("revision") as? Number)?.toLong()?:0L
    private fun preference(kind:String,key:String)=preferences[kind+"_"+key]?.get("value") as? String
    fun purchaseUnit(item:HotelPurchaseItem):String=preference("PURCHASE_UNIT",item.id) ?: unitDefaults.optJSONObject(item.id)?.optString("purchase",item.unit) ?: item.unit
    fun physicalItems(type:String?,snapshotGroups:Set<String>?=null):List<HotelPurchaseItem> = items.filter { (snapshotGroups!=null||it.active&&it.categoryId in groups.map{g->g.id}) && it.unit != "service" &&
        (type==null || (it.categoryId in (snapshotGroups?:config(type).groupIds) && FinanceFuelStockPolicy.allows(type,it))) }
    fun config(code: String):FinanceCatalogTypeConfig{
        val base=FinanceGlobalCatalogDefaults.forType(code)
        val v=value("TYPE",code)
        return base.copy(department=preference("DEPARTMENT",code)?:base.department,stockable=v?.get("stockable") as? Boolean ?: base.stockable,groupIds=(v?.get("groups") as? List<*>)?.map{it as String}?.toSet() ?: base.groupIds)
    }
}
