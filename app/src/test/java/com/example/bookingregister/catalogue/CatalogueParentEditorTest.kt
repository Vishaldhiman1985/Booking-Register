package com.example.bookingregister.catalogue

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class CatalogueParentEditorTest {
    private val seed by lazy {
        fun asset(name:String) = listOf(File("src/main/assets/catalogue/$name"),File("app/src/main/assets/catalogue/$name"))
            .first { it.isFile }.readText()
        CatalogueSeed.parse(asset("expense-master.json"),asset("purchase-master.json"),asset("purchase-unit-defaults.json"))
    }
    private val repo by lazy { CataloguePreviewRepository(seed) }
    private val editor by lazy { CatalogueParentEditor(seed,repo) }
    private val a = DemoCatalogueScope.A

    @Test fun categoryOffMasksChildrenOnlyInSelectedProperty() {
        val d = editor.detail(a,CatalogueTab.EXPENSE_TYPES,"HC02")
        assertEquals(0L,d.revision)
        editor.save(a,d.tab,d,Activation.OFF,"off","Demo audit")
        val p = CatalogueScreenProjection(seed,repo)
        val f = CatalogueFilters(parentId="HC02",visibility=CatalogueVisibility.VISIBLE)
        assertTrue(p.page(f).rows.isEmpty())
        assertTrue(p.page(f.copy(scope=DemoCatalogueScope.B)).rows.isNotEmpty())
        val restored = editor.detail(a,d.tab,d.option.id)
        editor.save(a,d.tab,restored,Activation.DEFAULT,"restore","Demo audit")
        assertTrue(p.page(f).rows.isNotEmpty())
    }

    @Test fun groupMaskOverridesItemOnAndDoesNotChangeOtherProperty() {
        val rice = seed.itemsById.getValue("rice")
        val d = editor.detail(a,CatalogueTab.ITEMS,rice.categoryId)
        repo.save("demo-a","item-on",0,"Demo audit",CatalogueChange.Item(rice.id,
            CataloguePolicy.defaultItem(seed,rice).copy(activation=Activation.ON)))
        editor.save(a,d.tab,d,Activation.OFF,"group-off","Demo audit")
        val p = CatalogueScreenProjection(seed,repo)
        val f = CatalogueFilters(tab=CatalogueTab.ITEMS,query=rice.id)
        assertEquals("Hidden",p.page(f).rows.single { it.id==rice.id }.status)
        assertEquals("Visible",p.page(f.copy(scope=DemoCatalogueScope.B)).rows.single { it.id==rice.id }.status)
    }

    @Test fun aggregateAndChangedScopeTabAndStaleRevisionCannotWrite() {
        val d = editor.detail(a,CatalogueTab.EXPENSE_TYPES,"HC02")
        assertThrows(IllegalArgumentException::class.java) { editor.detail(DemoCatalogueScope.ALL,d.tab,d.option.id) }
        for (scope in listOf(DemoCatalogueScope.ALL,DemoCatalogueScope.B)) {
            assertThrows(IllegalArgumentException::class.java) { editor.save(scope,d.tab,d,Activation.OFF,"denied","Demo") }
        }
        assertThrows(IllegalArgumentException::class.java) { editor.save(a,CatalogueTab.ITEMS,d,Activation.OFF,"tab","Demo") }
        editor.save(a,d.tab,d,Activation.OFF,"off","Demo")
        assertThrows(IllegalArgumentException::class.java) { editor.save(a,d.tab,d,Activation.ON,"stale","Demo") }
    }

    @Test fun allScopeCanReadFilterOptionsAndArchivedGroupsStayListed() {
        assertEquals(18,editor.options(CatalogueTab.EXPENSE_TYPES).size)
        assertEquals(28,editor.options(CatalogueTab.ITEMS).size)
        val group = CatalogueChange.CustomGroup(CustomCatalogueGroup("custom_demo","Unique demo group"))
        repo.save(null,"create",0,"Demo",group)
        repo.save(null,"archive",1,"Demo",group.copy(value=group.value.copy(active=false)))
        assertTrue(editor.options(CatalogueTab.ITEMS).single { it.id==group.id }.archived)
        val p = CatalogueScreenProjection(seed,repo)
        assertFalse(p.page(CatalogueFilters(scope=DemoCatalogueScope.ALL,parentId="HC02",costClass=CostClass.REVIEW_REQUIRED)).editingAllowed)
    }
}
