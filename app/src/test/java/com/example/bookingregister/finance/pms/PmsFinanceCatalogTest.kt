package com.example.bookingregister.finance.pms

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class PmsFinanceCatalogTest {
    @Test fun exactPreviousMastersAndAliasesRemainAvailable() {
        val catalog=PmsFinanceCatalog(ApplicationProvider.getApplicationContext<Context>())
        assertEquals(18,catalog.expense.categories.size)
        assertEquals(175,catalog.expense.allTypes.size)
        assertEquals(162,catalog.types.size)
        assertTrue(catalog.types.none { it.first.code=="HC01" })
        assertTrue(catalog.config("HE0201").stockable)
        assertEquals("Kitchen",catalog.config("HE0201").department)
        assertEquals(listOf("HE0201"),catalog.allowed(PmsVendor("v","Vendor",typeCodes=setOf("HE0201")))
            .map { it.second.code })
        assertTrue(catalog.allowed(PmsVendor("v","Vendor")).isEmpty())
        assertTrue(catalog.allowed(PmsVendor("v","Vendor",typeCodes=setOf("HE0201"),archived=true)).isEmpty())
        assertTrue(catalog.itemSearch("adrak",null).any { it.id=="ginger" })
        assertTrue(catalog.itemSearch("chinni",null).any { it.id=="sugar" })
        assertTrue(catalog.itemSearch("doodh",null).any { it.id=="milk" })
        assertTrue(catalog.itemSearch("jhaadu",null).any { it.name.contains("broom",true) })
        assertEquals(catalog.items.size,catalog.items.map { it.id }.toSet().size)
        assertTrue(catalog.items.size>=1300)
    }
}
