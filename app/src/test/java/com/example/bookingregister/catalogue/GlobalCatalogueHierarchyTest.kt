package com.example.bookingregister.catalogue

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class GlobalCatalogueHierarchyTest {
    private fun asset(name:String)=listOf(File("src/main/assets/catalogue/$name"),
        File("app/src/main/assets/catalogue/$name")).first { it.isFile }.readText(Charsets.UTF_8)
    private val seed by lazy { CatalogueSeed.parse(asset("expense-master.json"),asset("purchase-master.json"),asset("purchase-unit-defaults.json")) }
    private val hierarchy by lazy { GlobalCatalogueHierarchy(seed) }

    @Test fun hierarchyPreservesEveryCategoryTypeAndSharedItemIdentity() {
        val root=GlobalCataloguePath()
        val categories=hierarchy.rows(root,"")
        assertEquals(18,categories.size)
        val types=categories.flatMap { hierarchy.rows(requireNotNull(it.next),"") }
        assertEquals(seed.typesByCode.keys,types.map { it.id }.toSet())
        types.forEach { type ->
            val next=requireNotNull(type.next)
            assertEquals(CataloguePolicy.defaults(type.id).groupIds,hierarchy.rows(next,"").map { it.id }.toSet())
        }
        val groups=hierarchy.rows(GlobalCataloguePath(allGroups=true),"")
        assertEquals(28,groups.size)
        val items=groups.flatMap { hierarchy.rows(requireNotNull(it.next),"") }
        assertEquals(seed.items.filter { it.active }.map { it.id }.toSet(),items.map { it.id }.toSet())
        assertEquals(items.size,items.map { it.id }.toSet().size)
        assertEquals(seed.unitReviewIds,items.filter { it.subtitle.contains("Unit review required") }.map { it.id }.toSet())
    }
    @Test fun drillDownBackAndAliasSearchUseOriginalLinks() {
        val root=GlobalCataloguePath()
        val category=requireNotNull(hierarchy.rows(root,"").single { it.id=="HC02" }.next)
        val type=requireNotNull(hierarchy.rows(category,"").single { it.id=="HE0201" }.next)
        val group=requireNotNull(hierarchy.rows(type,"").single { it.id=="vegetables" }.next)
        assertEquals("potato",hierarchy.rows(group,"aloo").single { it.id=="potato" }.id)
        assertEquals(type,group.parent())
        assertEquals(category,type.parent())
        assertEquals(root,category.parent())
        assertNull(root.parent())
    }
    @Test fun fuelGroupUsesOriginalContextFilter() {
        val category=seed.typesByCode.getValue("HE0604").first.code
        val path=GlobalCataloguePath(category=category,type="HE0604")
        hierarchy.rows(path,"").forEach { g ->
            assertTrue(hierarchy.rows(requireNotNull(g.next),"").all { FinanceFuelStockPolicy.allows("HE0604",seed.itemsById.getValue(it.id)) })
        }
    }
}
