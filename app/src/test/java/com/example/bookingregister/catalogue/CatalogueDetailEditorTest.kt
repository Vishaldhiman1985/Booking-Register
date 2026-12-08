package com.example.bookingregister.catalogue

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class CatalogueDetailEditorTest {
    private val seed by lazy {
        fun asset(name:String) = listOf(File("src/main/assets/catalogue/$name"),File("app/src/main/assets/catalogue/$name"))
            .first { it.isFile }.readText()
        CatalogueSeed.parse(asset("expense-master.json"),asset("purchase-master.json"),asset("purchase-unit-defaults.json"))
    }
    private val repo by lazy { CataloguePreviewRepository(seed) }
    private val editor by lazy { CatalogueDetailEditor(seed,repo) }

    @Test fun typeEditUsesCapturedRevisionAndProperty() {
        val d = editor.detail(DemoCatalogueScope.A,CatalogueTab.EXPENSE_TYPES,"HE0201")
        val original = d.change as CatalogueChange.Type
        val c = original.copy(preference = original.preference.copy(costClass = CostClass.VARIABLE))
        assertEquals(1L,editor.save(DemoCatalogueScope.A,d,c,"classify","Demo review").revision)
        assertEquals(CostClass.VARIABLE,repo.settings("demo-a").types.getValue(c.id).costClass)
        assertTrue(repo.settings("demo-b").types.isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            editor.save(DemoCatalogueScope.A,d,c,"stale","Demo")
        }
    }
    @Test fun allAndChangedScopeRejectWrites() {
        val d = editor.detail(DemoCatalogueScope.A,CatalogueTab.ITEMS,"rice")
        assertThrows(IllegalArgumentException::class.java) { editor.detail(DemoCatalogueScope.ALL,CatalogueTab.ITEMS,"rice") }
        for (scope in listOf(DemoCatalogueScope.B,DemoCatalogueScope.ALL)) {
            assertThrows(IllegalArgumentException::class.java) { editor.save(scope,d,d.change,"bad","Demo") }
        }
    }
    @Test fun targetCannotBeSwappedAndUnitQuarantineStaysBlocked() {
        val d = editor.detail(DemoCatalogueScope.A,CatalogueTab.ITEMS,"rice")
        val c = d.change as CatalogueChange.Item
        assertThrows(IllegalArgumentException::class.java) {
            editor.save(DemoCatalogueScope.A,d,c.copy(id = "potato"),"swap","Demo")
        }
        val legacy = editor.detail(DemoCatalogueScope.A,CatalogueTab.ITEMS,"master_0942")
        assertTrue(legacy.review)
        assertThrows(IllegalArgumentException::class.java) {
            editor.save(DemoCatalogueScope.A,legacy,legacy.change,"quarantine","Demo")
        }
    }
    @Test fun itemPreferenceChangesKeepIdentityAndHistory() {
        val d = editor.detail(DemoCatalogueScope.A,CatalogueTab.ITEMS,"rice")
        val c = d.change as CatalogueChange.Item
        val changed = c.copy(preference = c.preference.copy(activation = Activation.OFF))
        editor.save(DemoCatalogueScope.A,d,changed,"hide","Demo")
        val updated = editor.detail(DemoCatalogueScope.A,CatalogueTab.ITEMS,"rice")
        assertEquals(d.stockUnit,updated.stockUnit)
        assertEquals(d.name,updated.name)
        assertEquals(1L,updated.revision)
        assertEquals(changed,updated.change)
    }
}
