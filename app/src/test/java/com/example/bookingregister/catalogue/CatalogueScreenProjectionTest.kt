package com.example.bookingregister.catalogue

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CatalogueScreenProjectionTest {
    private val seed by lazy {
        fun asset(name: String) = listOf(File("src/main/assets/catalogue/$name"),
            File("app/src/main/assets/catalogue/$name")).first { it.isFile }.readText()
        CatalogueSeed.parse(asset("expense-master.json"),asset("purchase-master.json"),asset("purchase-unit-defaults.json"))
    }
    private val repo by lazy { CataloguePreviewRepository(seed) }
    private val projection by lazy { CatalogueScreenProjection(seed,repo) }

    @Test fun boundedPages() {
        val f = CatalogueFilters(tab = CatalogueTab.ITEMS)
        val a = projection.page(f)
        val b = projection.page(f.copy(offset = requireNotNull(a.nextOffset)))
        assertEquals(1318,a.totalMatches)
        assertEquals(50,a.rows.size)
        assertEquals(50,b.rows.size)
        assertTrue(a.rows.map { it.id }.intersect(b.rows.map { it.id }.toSet()).isEmpty())
    }
    @Test fun scopedVisibilityAndAllReadOnly() {
        repo.save("demo-a","hide-rice",0,"Demo",CatalogueChange.Item("rice",
            CataloguePolicy.defaultItem(seed,seed.itemsById.getValue("rice")).copy(activation = Activation.OFF)))
        val f = CatalogueFilters(tab = CatalogueTab.ITEMS,query = "rice")
        fun rice(scope: DemoCatalogueScope) = projection.page(f.copy(scope = scope)).rows.single { it.id == "rice" }
        assertEquals("Hidden",rice(DemoCatalogueScope.A).status)
        assertEquals("Visible",rice(DemoCatalogueScope.B).status)
        assertEquals("Mixed by property",rice(DemoCatalogueScope.ALL).status)
        assertFalse(projection.page(f.copy(scope = DemoCatalogueScope.ALL)).editingAllowed)
    }
    @Test fun ambiguityIsExplicit() {
        val p = projection.page(CatalogueFilters(query = "gas"))
        assertTrue(p.ambiguous)
        assertTrue(p.rows.size > 1)
    }
    @Test fun reviewQuarantineExcludesStock() {
        val f = CatalogueFilters(tab = CatalogueTab.ITEMS,query = "master_0942",reviewOnly = true)
        assertEquals("master_0942",projection.page(f).rows.single().id)
        assertTrue(projection.page(f.copy(stockableOnly = true)).rows.isEmpty())
    }
    @Test fun classificationAndTabReset() {
        val f = CatalogueFilters(parentId = "HC02",costClass = CostClass.REVIEW_REQUIRED,stockableOnly = true)
        assertTrue(projection.page(f).rows.isNotEmpty())
        assertTrue(projection.page(f).rows.all { it.id.startsWith("HE02") && it.stockable })
        assertNull(f.switchTab(CatalogueTab.ITEMS).parentId)
        assertFalse(f.switchTab(CatalogueTab.ITEMS).stockableOnly)
    }
}
