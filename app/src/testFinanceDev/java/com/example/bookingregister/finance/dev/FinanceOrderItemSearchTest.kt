package com.example.bookingregister.finance.dev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FinanceOrderItemSearchTest {
    private val ginger = HotelPurchaseItems.items.single { it.id == "ginger" }
    private val sugar = HotelPurchaseItems.items.single { it.id == "sugar" }
    private val milk = HotelPurchaseItems.items.single { it.id == "milk" }
    private val broom = HotelPurchaseMasterCatalog.items.single { it.id == "master_0578" }
    private val flour = HotelPurchaseItems.items.single { it.id == "atta" }
    private val garlic = HotelPurchaseItems.items.single { it.id == "garlic" }
    private val items = listOf(ginger, sugar, milk, broom, flour, garlic)

    @Test fun dailyNamesFindExistingItemsAcrossGroups() {
        mapOf("adrak" to ginger, " ADRak " to ginger, "chinni" to sugar, "chini" to sugar,
            "cheeni" to sugar, "doodh" to milk, "aata" to flour, "atta" to flour,
            "lehsun" to garlic, "jhaadu" to broom, "ginger" to ginger, "sugar" to sugar,
            "milk" to milk).forEach { (query, expected) ->
            assertEquals(query, expected,
                FinanceOrderItemSearch.displayedItems(items, "linen", query).single())
        }
        assertEquals("Adrak / Ginger", FinanceOrderItemSearch.displayName(ginger))
        assertEquals("Chinni / Sugar", FinanceOrderItemSearch.displayName(sugar))
        assertEquals("Doodh / Milk", FinanceOrderItemSearch.displayName(milk))
    }

    @Test fun blankSearchPreservesOriginalOrderAndGroup() {
        listOf("", " ", "  ").forEach { query ->
            assertEquals(FinanceSharedItemSelectionPolicy.displayedItems(items, "grocery", query),
                FinanceOrderItemSearch.displayedItems(items, "grocery", query, mapOf("atta" to 100)))
        }
    }

    @Test fun selectedSupplierAndActiveStatusStillRestrictSearch() {
        val vendor = HotelPurchaseVendor("v", "Shop", "", setOf("grocery"))
        val supplied = HotelPurchasePolicy.itemsForVendor(vendor, items)
        assertEquals(listOf(sugar), FinanceOrderItemSearch.displayedItems(supplied, "grocery", "chinni"))
        assertTrue(FinanceOrderItemSearch.displayedItems(supplied, "grocery", "doodh").isEmpty())
        assertTrue(FinanceOrderItemSearch.displayedItems(listOf(ginger.copy(active = false)), "vegetables", "adrak").isEmpty())
    }

    @Test fun exactMatchRanksBeforePartialMatchEvenWhenPartialIsFrequent() {
        val brown = HotelPurchaseItem("brown", "grocery", "Brown Sugar", "kg", synonyms = listOf("Brown Chinni"))
        val sachet = HotelPurchaseItem("sachet", "grocery", "Sugar Sachet", "piece", synonyms = listOf("Chinni Sachet"))
        assertEquals(listOf(sugar, sachet, brown),
            FinanceOrderItemSearch.displayedItems(listOf(brown, sachet, sugar), "grocery", "chinni",
                mapOf("brown" to 100, "sachet" to 10), mapOf("brown" to 2.0)))
    }

    @Test fun customAliasesAndPartialQueriesFindExistingObjects() {
        val custom = ginger.copy(id = "custom", name = "Local Ginger", synonyms = listOf("Pahadi Adrak"))
        assertEquals(listOf(custom), FinanceOrderItemSearch.displayedItems(listOf(custom), null, "pahadi"))
        assertEquals(ginger, FinanceOrderItemSearch.displayedItems(items, null, "adr").single())
    }

    @Test fun aliasSearchDoesNotChangeSelectedQuantityUnitOrStoredName() {
        val quantities = linkedMapOf(ginger.id to 250.0)
        val units = mapOf(ginger.id to "gram")
        FinanceOrderItemSearch.displayedItems(items, "grocery", "chinni", selected = quantities)
        val selected = FinanceSharedItemSelectionPolicy.selectedLines(items, quantities, units).single()
        assertEquals("ginger", selected.first.id)
        assertEquals("Ginger", selected.first.name)
        assertEquals("gram", selected.first.unit)
        assertEquals(250.0, selected.second, 0.0)
        assertEquals("kg", ginger.unit)
    }
}
