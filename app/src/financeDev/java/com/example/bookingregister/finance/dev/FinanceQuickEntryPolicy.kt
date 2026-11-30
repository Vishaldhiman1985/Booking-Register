package com.example.bookingregister.finance.dev

import android.content.Context
import java.util.Locale

/** Presentation-only names; never rewrite catalog IDs, historical item names or units. */
internal object FinanceQuickEntryPolicy {
    private val everyday = mapOf(
        "Wheat Flour" to listOf("Aata", "Atta"), "Rice" to listOf("Chawal"),
        "Basmati Rice" to listOf("Basmati Chawal"), "Regular Rice" to listOf("Chawal"),
        "Garlic" to listOf("Lehsun", "Lahsun", "Lasun"), "Ginger" to listOf("Adrak"),
        "Turmeric Powder" to listOf("Haldi"), "Red Chilli Powder" to listOf("Lal Mirch"),
        "Potato" to listOf("Aloo"), "Onion" to listOf("Pyaz", "Pyaaz"),
        "Tomato" to listOf("Tamatar"), "Fresh Coriander" to listOf("Dhaniya"),
        "Spinach" to listOf("Palak"), "Milk" to listOf("Doodh"), "Curd" to listOf("Dahi"),
        "Sugar" to listOf("Cheeni", "Chini"), "Salt" to listOf("Namak"),
        "Cooking Oil" to listOf("Tel"), "Tea Leaves" to listOf("Chai Patti"),
        "Broom" to listOf("Jhaadu", "Jhadu", "Jharu"), "Mop Cotton" to listOf("Pocha", "Cotton Mop"),
        "Mop Microfiber" to listOf("Pocha", "Microfiber Mop"), "Mop Refill" to listOf("Pocha Refill"),
        "Floor Cleaner" to listOf("Phenyl"), "Guest Soap" to listOf("Sabun"),
        "Bedsheet" to listOf("Chadar"), "Guest Shampoo" to listOf("Shampoo"),
        "Cumin Seeds" to listOf("Jeera"), "Coriander Powder" to listOf("Dhaniya Powder"),
        "Black Pepper" to listOf("Kali Mirch"), "Cardamom" to listOf("Elaichi"),
        "Mustard Seeds" to listOf("Rai"), "Asafoetida" to listOf("Hing"),
        "Chickpeas" to listOf("Chana"), "Cauliflower" to listOf("Gobhi"),
        "Peas" to listOf("Matar"), "Green Chilli" to listOf("Hari Mirch"),
        "Lemon" to listOf("Nimbu"), "Bottle Gourd" to listOf("Lauki"),
        "Cucumber" to listOf("Kheera"), "Butter" to listOf("Makkhan"),
        "Eggs" to listOf("Ande"), "Mustard Oil" to listOf("Sarson Tel"),
        "Dishwashing Liquid" to listOf("Bartan Washing Liquid"),
        "Dustpan" to listOf("Kachra Pan"), "Bucket" to listOf("Balti")
    )
    private val common = listOf("atta", "rice", "maida", "garlic", "ginger", "paneer", "turmeric",
        "potato", "onion", "tomato", "milk", "curd", "cooking_oil", "salt", "sugar",
        "master_0578", "master_0579", "master_0580", "toilet_cleaner", "floor_cleaner",
        "bedsheet", "soap", "shampoo", "bath_towel", "toothbrush")

    fun displayName(item: HotelPurchaseItem): String {
        val alias = everyday[item.name]?.firstOrNull() ?: return item.name
        return "$alias / ${item.name}"
    }
    fun orderedItems(items: List<HotelPurchaseItem>, search: String, frequency: Map<String, Int>,
                     selected: Map<String, Double>): List<HotelPurchaseItem> {
        val term = search.trim().lowercase(Locale.ROOT)
        fun names(item: HotelPurchaseItem) = listOf(item.name, displayName(item)) +
            everyday[item.name].orEmpty() + item.synonyms
        fun score(item: HotelPurchaseItem): Int = names(item).maxOf { n ->
            val value = n.lowercase(Locale.ROOT)
            when { value == term -> 3; value.startsWith(term) -> 2; value.contains(term) -> 1; else -> 0 }
        }
        return items.filter { it.active && (term.isBlank() || score(it) > 0) }
            .sortedWith(compareByDescending<HotelPurchaseItem> { if (term.isBlank()) 0 else score(it) }
                .thenByDescending { (selected[it.id] ?: 0.0) > 0.0 }
                .thenByDescending { frequency[it.id] ?: 0 }
                .thenBy { common.indexOf(it.id).let { rank -> if (rank < 0) Int.MAX_VALUE else rank } }
                .thenBy { displayName(it).lowercase(Locale.ROOT) })
    }

    fun departmentMatches(selected: String, configured: String): Boolean =
        selected == configured || (selected == "Kitchen" && configured == "F&B") ||
            (selected == "Housekeeping" && configured == "Rooms")

    // Clear everyday defaults. Where groups serve several purposes (e.g. cookware and
    // crockery), offer the existing expense type labels on review, never create new codes.
    fun preferredCode(department: String, group: String): String? = when {
        department == "Kitchen" && group in setOf("grocery","vegetables","dairy","meat","bakery","spices","frozen") -> "HE0201"
        department == "Kitchen" && group == "beverages" -> "HE0202"
        department == "Housekeeping" && group == "linen" -> "HE0405"
        department == "Housekeeping" && group == "guest" -> "HE0402"
        department == "Housekeeping" && group in setOf("beverages","dairy") -> "HE0404"
        department == "Housekeeping" && group in setOf("cleaning","housekeeping") -> "HE0403"
        else -> null
    }

    /** Exactly allocated minor units; partial payments are allocated in displayed bill-part order. */
    fun allocatePaid(amounts: List<Long>, paid: Long): List<Long> {
        require(amounts.isNotEmpty() && amounts.all { it > 0 })
        val total = amounts.fold(0L) { sum, value -> Math.addExact(sum, value) }
        require(paid in 0L..total) { "Paid amount cannot exceed the bill" }
        var remaining = paid
        return amounts.map { amount -> minOf(amount, remaining).also { remaining -= it } }
    }
}

internal class FinanceQuickEntryCatalog(private val context: Context) {
    private val catalog = FinanceExpenseCatalogLoader.load(context)
    private val visibility = FinanceExpenseVisibility(context)
    private val settings = FinanceGlobalCatalogSettings(context)
    private val units = FinancePurchaseUnitPreferences(context)
    val items = HotelPurchaseCustomItemStore(context).catalogItems().filter { units.physical(it) }
    val choices = catalog.allTypes.filter { (category, type) ->
        category.code != FinanceExpenseCategoryRules.STAFF_ONLY && visibility.typeVisible(category, type)
    }
    private val configs = choices.associate { (_, type) -> type.code to settings.forType(type.code) }
    fun config(code: String) = configs[code] ?: settings.forType(code)
    fun departmentChoices(department: String) = choices.filter { (category, type) ->
        FinanceQuickEntryPolicy.departmentMatches(department, config(type.code).department)
    }
    fun candidates(department: String, item: HotelPurchaseItem): List<Pair<SmartExpenseCategory, SmartExpenseType>> =
        departmentChoices(department).filter { (_, type) ->
            item.categoryId in config(type.code).groupIds &&
                // Laundry washing and outsourced services are not purchases of linen or equipment.
                type.code !in setOf("HE0305", "HE0401", "HE0310")
        }
    fun itemsFor(department: String): List<HotelPurchaseItem> {
        val groups = departmentChoices(department).filter { (_, type) ->
            type.code !in setOf("HE0305", "HE0401", "HE0310")
        }.flatMap { (_, type) -> config(type.code).groupIds }.toSet()
        return items.filter { it.categoryId in groups }
    }
    fun frequency(department: String): Map<String, Int> {
        val ordered = HotelPurchaseOrderStore(context).all().filter {
            it.status == "PLACED" && (it.department == department || it.department == "Unassigned")
        }.flatMap { it.lines.map { line -> line.itemId } }
        val received = FinanceExpenseStockLinkStore(context).all().filter {
            it.state == FinanceExpenseStockPolicy.RECEIVED_DIRECT
        }.flatMap { it.lines.map { line -> line.itemId } }
        return (ordered + received).groupingBy { it }.eachCount()
    }
}
