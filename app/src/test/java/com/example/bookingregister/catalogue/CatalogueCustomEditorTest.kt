package com.example.bookingregister.catalogue

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class CatalogueCustomEditorTest {
    private val seed by lazy {
        fun asset(name:String) = listOf(File("src/main/assets/catalogue/$name"),File("app/src/main/assets/catalogue/$name"))
            .first { it.isFile }.readText()
        CatalogueSeed.parse(asset("expense-master.json"),asset("purchase-master.json"),asset("purchase-unit-defaults.json"))
    }
    private val repo by lazy { CataloguePreviewRepository(seed) }
    private val editor by lazy { CatalogueCustomEditor(seed,repo) }
    private val a = DemoCatalogueScope.A
    private fun save(change: CatalogueChange, revision: Long = 0, op: String = "op-" + change.id) =
        editor.save(a,a,revision,change,op,"Demo audit")
    @Test fun customGroupAndItemSharedWithBothProperties() {
        val g = CatalogueChange.CustomGroup(CustomCatalogueGroup("custom_group","Demo novel group"))
        val i = CatalogueChange.CustomItem(CustomCatalogueItem(HotelPurchaseItem("custom_item",g.id,"Demo novel item","kg"),"gram"))
        save(g);save(i)
        assertEquals(2,editor.overview(DemoCatalogueScope.B).records.size)
        assertEquals("gram",repo.itemPreferences("demo-b",i.id).purchaseUnit)
        assertNull(repo.history(null,i).single().propertyId)
    }
    @Test fun archiveMasksChildrenAndReactivationPreservesHistory() {
        val g = CatalogueChange.CustomGroup(CustomCatalogueGroup("custom_group","Demo novel group"))
        val i = CatalogueChange.CustomItem(CustomCatalogueItem(HotelPurchaseItem("custom_item",g.id,"Demo novel item","piece"),"piece"))
        save(g);save(i)
        save(g.copy(value=g.value.copy(active=false)),1,"archive")
        val p = CatalogueScreenProjection(seed,repo)
        val f = CatalogueFilters(tab=CatalogueTab.ITEMS,query=i.id)
        assertTrue(p.page(f).rows.single().archived)
        assertThrows(IllegalArgumentException::class.java) {
            save(g,1,"stale")
        }
        save(g,2,"restore")
        assertFalse(p.page(f).rows.single().archived)
        assertEquals(3,repo.history(null,g).size)
    }
    @Test fun allScopeAndScopeSwitchDeniedAndStockUnitImmutable() {
        val g = CatalogueChange.CustomGroup(CustomCatalogueGroup("custom_group","Demo novel group"))
        assertThrows(IllegalArgumentException::class.java) { editor.overview(DemoCatalogueScope.ALL) }
        assertThrows(IllegalArgumentException::class.java) { editor.save(DemoCatalogueScope.ALL,a,0,g,"all","Demo") }
        assertThrows(IllegalArgumentException::class.java) { editor.save(DemoCatalogueScope.B,a,0,g,"foreign","Demo") }
        save(g)
        val i = CatalogueChange.CustomItem(CustomCatalogueItem(HotelPurchaseItem("custom_item",g.id,"Demo novel item","kg"),"kg"))
        save(i)
        assertThrows(IllegalArgumentException::class.java) { save(i.copy(value=i.value.copy(item=i.value.item.copy(unit="piece"))),1,"change-unit") }
    }
}
