package com.example.bookingregister.finance.dev

import java.util.Locale

/** Presentation-only names; never rewrite catalog IDs, historical item names or units. */
internal object FinanceOrderItemSearch {
    private val everyday = mapOf(
        "Wheat Flour" to listOf("Aata", "Atta"), "Atta" to listOf("Aata"), "Rice" to listOf("Chawal"),
        "Basmati Rice" to listOf("Basmati Chawal"), "Regular Rice" to listOf("Chawal"),
        "Garlic" to listOf("Lehsun", "Lahsun", "Lasun"), "Ginger" to listOf("Adrak"),
        "Turmeric Powder" to listOf("Haldi"), "Red Chilli Powder" to listOf("Lal Mirch"),
        "Potato" to listOf("Aloo"), "Onion" to listOf("Pyaz", "Pyaaz"),
        "Tomato" to listOf("Tamatar"), "Fresh Coriander" to listOf("Dhaniya"),
        "Spinach" to listOf("Palak"), "Milk" to listOf("Doodh"),
        "Milk Full Cream" to listOf("Full Cream Doodh", "Doodh Full Cream"),
        "Milk Toned" to listOf("Toned Doodh", "Doodh Toned"),
        "Milk Skimmed" to listOf("Skimmed Doodh", "Doodh Skimmed"), "Curd" to listOf("Dahi"),
        "Sugar" to listOf("Chinni", "Cheeni", "Chini"), "Salt" to listOf("Namak"),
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

    private val aliasesByName = everyday.mapKeys { it.key.lowercase(Locale.ROOT) }

    private fun aliases(item: HotelPurchaseItem) = aliasesByName[item.name.lowercase(Locale.ROOT)].orEmpty()

    fun displayName(item: HotelPurchaseItem): String {
        val alias = aliases(item).firstOrNull() ?: return item.name
        return "$alias / ${item.name}"
    }

    /**
     * Preserve the original group browsing when there is no query.
     * Search across the selected supplier's existing items, never the global catalog.
     */
    fun displayedItems(
        items: List<HotelPurchaseItem>,
        groupId: String?,
        search: String,
        frequency: Map<String, Int> = emptyMap(),
        selected: Map<String, Double> = emptyMap()
    ): List<HotelPurchaseItem> {
        val term = search.trim().lowercase(Locale.ROOT)
        if (term.isBlank()) return items.filter { it.active && it.categoryId == groupId }
        fun score(item: HotelPurchaseItem): Int =
            (listOf(item.name, displayName(item)) + aliases(item) + item.synonyms).maxOf { name ->
                val value = name.lowercase(Locale.ROOT)
                when {
                    value == term -> 3
                    value.startsWith(term) -> 2
                    value.contains(term) -> 1
                    else -> 0
                }
            }

        // Score once per item. The original objects, IDs, units, and aliases remain unchanged.
        return items.asSequence().filter { it.active }
            .map { it to score(it) }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<HotelPurchaseItem, Int>> { it.second }
                .thenByDescending { (selected[it.first.id] ?: 0.0) > 0.0 }
                .thenByDescending { frequency[it.first.id] ?: 0 }
                .thenBy { common.indexOf(it.first.id).let { rank -> if (rank < 0) Int.MAX_VALUE else rank } }
                .thenBy { displayName(it.first).lowercase(Locale.ROOT) })
            .map { it.first }.toList()
    }
}
