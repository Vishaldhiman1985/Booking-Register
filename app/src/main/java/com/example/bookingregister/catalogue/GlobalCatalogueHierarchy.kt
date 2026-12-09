package com.example.bookingregister.catalogue

/** Global reference browsing only. Property preferences and authorization belong to separate use cases. */
internal enum class GlobalCatalogueLevel { CATEGORIES, TYPES, GROUPS, ITEMS }
internal data class GlobalCataloguePath(val category: String? = null, val type: String? = null,
    val group: String? = null, val allGroups: Boolean = false) {
    val level get() = when {
        group != null -> GlobalCatalogueLevel.ITEMS
        allGroups || type != null -> GlobalCatalogueLevel.GROUPS
        category != null -> GlobalCatalogueLevel.TYPES
        else -> GlobalCatalogueLevel.CATEGORIES
    }
    fun parent(): GlobalCataloguePath? = when (level) {
        GlobalCatalogueLevel.ITEMS -> copy(group = null)
        GlobalCatalogueLevel.GROUPS -> if (allGroups) GlobalCataloguePath() else copy(type = null)
        GlobalCatalogueLevel.TYPES -> GlobalCataloguePath()
        GlobalCatalogueLevel.CATEGORIES -> null
    }
}
internal data class GlobalCatalogueRow(val id: String, val name: String, val subtitle: String,
    val next: GlobalCataloguePath? = null, val detail: String? = null)

internal class GlobalCatalogueHierarchy(private val seed: CatalogueSeed) {
    private val itemsByGroup = seed.items.groupBy { it.categoryId }
    fun title(path: GlobalCataloguePath): String = when (path.level) {
        GlobalCatalogueLevel.CATEGORIES -> "CA Categories"
        GlobalCatalogueLevel.TYPES -> seed.categoriesByCode.getValue(requireNotNull(path.category)).name
        GlobalCatalogueLevel.GROUPS -> path.type?.let { seed.typesByCode.getValue(it).second.name } ?: "Item Groups"
        GlobalCatalogueLevel.ITEMS -> seed.groupsById.getValue(requireNotNull(path.group)).name
    }
    fun subtitle(path: GlobalCataloguePath): String = when (path.level) {
        GlobalCatalogueLevel.CATEGORIES -> "${seed.expense.categories.size} categories · ${seed.typesByCode.size} expense types"
        GlobalCatalogueLevel.TYPES -> "Expense Types"
        GlobalCatalogueLevel.GROUPS -> path.type?.let {
            val p = CataloguePolicy.defaults(it)
            "Default department: ${p.department} · " + if (p.stockable) "Stock enabled" else "Stock off"
        } ?: "Shared item groups"
        GlobalCatalogueLevel.ITEMS -> "Items · purchase and stock units"
    }
    private fun groupItems(path: GlobalCataloguePath, id: String) =
        itemsByGroup[id].orEmpty().filter { it.active && FinanceFuelStockPolicy.allows(path.type,it) }

    fun rows(path: GlobalCataloguePath, query: String): List<GlobalCatalogueRow> {
        val words = FinanceExpenseSmartSearch.normalize(query.trim()).split(" ").filter { it.isNotEmpty() }
        fun matches(vararg values: String): Boolean {
            val text = FinanceExpenseSmartSearch.normalize(values.joinToString(" "))
            return words.all { it in text }
        }
        return when (path.level) {
            GlobalCatalogueLevel.CATEGORIES -> seed.expense.categories.filter { matches(it.name,it.code) }
                .map { GlobalCatalogueRow(it.code,it.name,"${it.types.size} expense types",path.copy(category=it.code)) }
            GlobalCatalogueLevel.TYPES -> seed.categoriesByCode.getValue(requireNotNull(path.category)).types
                .filter { matches(it.name,it.code,*it.aliases.toTypedArray()) }.map {
                    val p = CataloguePolicy.defaults(it.code)
                    GlobalCatalogueRow(it.code,it.name,"${p.department} · ${p.groupIds.size} item groups",path.copy(type=it.code))
                }
            GlobalCatalogueLevel.GROUPS -> {
                val links = path.type?.let { CataloguePolicy.defaults(it).groupIds } ?: seed.groupsById.keys
                seed.groups.filter { it.id in links && matches(it.name,it.id) }.map {
                    GlobalCatalogueRow(it.id,it.name,"${groupItems(path,it.id).size} items",path.copy(group=it.id))
                }
            }
            GlobalCatalogueLevel.ITEMS -> groupItems(path,requireNotNull(path.group))
                .filter { matches(it.name,it.id,*it.synonyms.toTypedArray()) }
                .sortedBy { it.name.lowercase(java.util.Locale.ROOT) }.map {
                    val unit = seed.units.getValue(it.id)
                    val review = it.id in seed.unitReviewIds
                    val caption = "Buy: ${unit.purchase} · Stock: ${unit.stock}" + if (review) " · Unit review required" else ""
                    GlobalCatalogueRow(it.id,it.name,caption,detail=caption)
                }
        }
    }
}
