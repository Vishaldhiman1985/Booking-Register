package com.example.bookingregister.catalogue

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CatalogueCrossRuntimeParityTest {
    private fun file(vararg paths: String) = paths.map { File(it) }.first { it.isFile }
    private val seed by lazy {
        fun asset(name: String) = file("src/main/assets/catalogue/$name", "app/src/main/assets/catalogue/$name").readText()
        CatalogueSeed.parse(asset("expense-master.json"), asset("purchase-master.json"), asset("purchase-unit-defaults.json"))
    }
    private val fixture by lazy {
        file("src/test/resources/catalogue-policy-v1.tsv", "app/src/test/resources/catalogue-policy-v1.tsv")
            .readLines().filter { it.isNotBlank() }.map { it.split('\t') }
    }
    private val settings = ScopedCatalogueSettings(CatalogueScope("demo-org", "demo-a"))
    private val fuel = listOf("HE0604", "HE0605", "HE0606", "HE0610")

    @Test fun allTypeDefaultsAndPhysicalCoverage() {
        val rows = fixture.filter { it[0] == "TYPE" }
        assertEquals(175, rows.size)
        assertEquals(seed.typesByCode.keys, rows.map { it[1] }.toSet())
        rows.forEach { r ->
            val code = r[1]
            val p = CataloguePolicy.defaults(code)
            val (category, type) = seed.typesByCode.getValue(code)
            assertEquals(code, r, listOf("TYPE", code, p.department, p.stockable.toString(),
                p.groupIds.sorted().joinToString(",").ifEmpty { "-" }, p.costClass.name,
                (category.visibleByDefault && type.enabledByDefault).toString(),
                CataloguePolicy.selectable(seed, code, settings).toString(),
                CataloguePolicy.physicalItems(seed, code, settings).size.toString()))
        }
    }

    @Test fun allItemDefaultsAndFuelRules() {
        val rows = fixture.filter { it[0] == "ITEM" }
        assertEquals(1318, rows.size)
        assertEquals(seed.itemsById.keys, rows.map { it[1] }.toSet())
        rows.forEach { r ->
            val i = seed.itemsById.getValue(r[1])
            val p = CataloguePolicy.defaultItem(seed, i)
            val review = i.id in seed.unitReviewIds
            assertEquals(i.id, r, listOf("ITEM", i.id, i.unit, p.purchaseUnit, p.stockOwner, review.toString(),
                (i.active && i.unit != "service" && !review).toString()) +
                fuel.map { FinanceFuelStockPolicy.allows(it, i).toString() })
        }
    }

    @Test fun representativeUnicodeNormalization() {
        listOf("Demo--special GROUP" to "demo special group", "  आलू / ALOO " to "आलू aloo",
            "Café  १२" to "café १२", "---" to "").forEach { (input, expected) ->
            assertEquals(expected, FinanceExpenseSmartSearch.normalize(input))
        }
    }

    @Test fun groupLinkLimitMatchesServerContract() {
        val repository = CataloguePreviewRepository(seed)
        (1..65).forEach { i ->
            repository.save(null, "create$i", 0, "Demo", CatalogueChange.CustomGroup(CustomCatalogueGroup("custom_$i", "Demo group $i")))
        }
        val p = CataloguePolicy.defaults("HE0201").copy(stockable = false, groupIds = (1..65).map { "custom_$it" }.toSet())
        assertThrows(IllegalArgumentException::class.java) {
            repository.save("demo-a", "too-many", 0, "Demo", CatalogueChange.Type("HE0201", p))
        }
    }
}
