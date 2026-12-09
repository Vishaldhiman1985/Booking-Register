package com.example.bookingregister.vendor
import com.example.bookingregister.catalogue.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class VendorScreenSessionTest {
    private fun asset(n:String)=listOf(File("src/main/assets/catalogue/$n"),File("app/src/main/assets/catalogue/$n")).first{it.isFile}.readText()
    private val seed by lazy { CatalogueSeed.parse(asset("expense-master.json"),asset("purchase-master.json"),asset("purchase-unit-defaults.json")) }
    private fun session()=VendorScreenSession(seed){ScopedCatalogueSettings(it)}
    @Test fun aggregateIsReadOnlyAndPropertyChangesClearEditors() {
        val s=session()
        s.startEdit(null); assertNotNull(s.editor)
        s.filters(scope=2); assertNull(s.editor); assertFalse(s.editable)
        s.select(s.page().rows.first().key)
        assertThrows(IllegalArgumentException::class.java){s.startEdit()}
        s.back(); s.next()
        assertEquals("demo-b",s.page().rows.first().key.scope.propertyId)
        s.previous(); assertEquals("demo-a",s.page().rows.first().key.scope.propertyId)
    }
    @Test fun duplicateLifecycleAndOpeningPreparationRemainSeparate() {
        val s=session()
        s.startEdit(null); val e=requireNotNull(s.editor)
        e.fields["Name"]="Demo grocery supplier"
        assertThrows(IllegalArgumentException::class.java){s.saveEdit()}
        e.gstStatus=VendorGstStatus.UNREGISTERED
        assertThrows(IllegalArgumentException::class.java){s.saveEdit()}
        e.types=setOf("HE0201")
        assertThrows(IllegalArgumentException::class.java){s.saveEdit()}
        e.reviewed=s.candidates();e.reviewReason="Different synthetic supplier"
        s.saveEdit(); assertEquals(1L,s.detail()?.revision)
        s.startOpening();val o=requireNotNull(s.openingEditor)
        o.payable="";o.advance="0";o.date="2026-12-01";o.reference="Demo evidence";o.reason="Opening preparation"
        s.saveOpening(); assertNull(s.opening()?.payablePaise);assertEquals(0L,s.opening()?.advancePaise)
        assertEquals(1L,s.detail()?.revision)
        s.lifecycle("Archive vendor");assertTrue(s.detail()!!.archived)
        assertThrows(IllegalArgumentException::class.java){s.startOpening()}
        s.lifecycle("Reactivate vendor");assertFalse(s.detail()!!.archived)
        assertEquals(3,s.history()?.rows?.size)
    }
    @Test fun exactMoney() {
        assertNull(VendorOpeningPreviewPolicy.amount(""))
        assertEquals(0L,VendorOpeningPreviewPolicy.amount("0"))
        assertEquals(12345L,VendorOpeningPreviewPolicy.amount("123.45"))
        for(v in listOf("-1","1.001","1e2","90071992547410")) assertThrows(IllegalArgumentException::class.java){VendorOpeningPreviewPolicy.amount(v)}
    }
}
