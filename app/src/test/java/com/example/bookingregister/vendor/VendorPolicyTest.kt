package com.example.bookingregister.vendor

import com.example.bookingregister.catalogue.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class VendorPolicyTest {
    private fun asset(name: String): String =
        listOf(File("src/main/assets/catalogue/$name"),File("app/src/main/assets/catalogue/$name"))
            .first { it.isFile }.readText(Charsets.UTF_8)
    private val seed by lazy { CatalogueSeed.parse(asset("expense-master.json"),asset("purchase-master.json"),
        asset("purchase-unit-defaults.json")) }
    private val scope = CatalogueScope("demo-org","demo-a")
    private val settings = ScopedCatalogueSettings(scope)
    private val key = VendorKey(scope,"vendor_fixture")
    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { action() } }

    @Test fun minimalRegistrationAndConcreteIdentity() {
        VendorPolicy.metadata(VendorProfile("Demo vendor"))
        invalid { VendorKey(scope,"employee:abc") }
        invalid { VendorKey(scope,"no_payee") }
        invalid { CatalogueScope("demo-org","ALL") }
        invalid { VendorPolicy.metadata(VendorProfile(" ")) }
        invalid { VendorPolicy.metadata(VendorProfile("Vendor\nName")) }
    }

    @Test fun registrationMetadataChecksShapeNotStatutoryStatus() {
        val valid = VendorProfile("Demo",gstStatus=VendorGstStatus.REGISTERED,
            gstin="02ABCDE1234F1Z5",pan="ABCDE1234F")
        VendorPolicy.metadata(valid)
        invalid { VendorPolicy.metadata(valid.copy(gstin="")) }
        invalid { VendorPolicy.metadata(valid.copy(pan="AAAAA0000A")) }
        invalid { VendorPolicy.metadata(valid.copy(gstStatus=VendorGstStatus.UNKNOWN)) }
        assertFalse(valid.toString().contains(valid.gstin))
        invalid { VendorPolicy.metadata(VendorProfile("Demo",creditDays=-1)) }
        invalid { VendorPolicy.metadata(VendorProfile("Demo",mobile="123")) }
    }

    @Test fun duplicateCandidatesNormalizeNameAndBothPhoneFields() {
        val a=VendorProfile("Ｄｅｍｏ Supplier",mobile="+91 98765 43210")
        val b=VendorProfile("demo   supplier")
        assertTrue(VendorPolicy.duplicate(a,b))
        assertTrue(VendorPolicy.duplicate(a,VendorProfile("Other",alternateMobile="919876543210")))
        assertFalse(VendorPolicy.duplicate(a,VendorProfile("Other")))
    }

    @Test fun assignmentRespectsParentAndExplicitOffAndExcludesManpower() {
        assertTrue(VendorPolicy.assignable(seed,scope,settings,"HE0201"))
        assertFalse(VendorPolicy.assignable(seed,scope,settings,"HE0101"))
        assertFalse(VendorPolicy.assignable(seed,scope,settings,"unknown"))
        val off=settings.copy(categories=mapOf("HC02" to Activation.OFF))
        assertFalse(VendorPolicy.assignable(seed,scope,off,"HE0201"))
        val typeOff=settings.copy(types=mapOf("HE0201" to CataloguePolicy.defaults("HE0201").copy(activation=Activation.OFF)))
        invalid { VendorPolicy.validateAssignments(seed,key,typeOff,setOf("HE0201")) }
        VendorPolicy.validateAssignments(seed,key,typeOff,setOf("HE0201"),setOf("HE0201"))
        invalid { VendorPolicy.validateAssignments(seed,key,settings.copy(scope=CatalogueScope("demo-org","demo-b")),emptySet()) }
    }

    @Test fun defaultHiddenAssignmentDoesNotSilentlyEnableTransactions() {
        val hidden=seed.expense.allTypes.first { (c,t) -> c.code!="HC01" && c.visibleByDefault && !t.enabledByDefault }.second.code
        assertTrue(VendorPolicy.assignable(seed,scope,settings,hidden))
        assertFalse(VendorPolicy.selectable(seed,key,settings,VendorProfile("Demo",typeCodes=setOf(hidden)),false,hidden))
        val p=VendorProfile("Demo",typeCodes=setOf("HE0201"))
        assertTrue(VendorPolicy.selectable(seed,key,settings,p,false,"HE0201"))
        assertFalse(VendorPolicy.selectable(seed,key,settings,p,true,"HE0201"))
        assertFalse(VendorPolicy.selectable(seed,key,settings,VendorProfile("Demo"),false,"HE0201"))
    }

    @Test fun editRequiresAuditReason() {
        VendorPolicy.auditReason("",true)
        invalid { VendorPolicy.auditReason("no",false) }
        assertEquals("Correct name",VendorPolicy.auditReason("Correct name",false))
    }
}
