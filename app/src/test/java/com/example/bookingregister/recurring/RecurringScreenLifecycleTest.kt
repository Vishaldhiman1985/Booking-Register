package com.example.bookingregister.recurring

import com.example.bookingregister.catalogue.*
import com.example.bookingregister.vendor.*
import java.io.File
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class RecurringScreenLifecycleTest {
    private fun asset(n:String)=listOf(File("src/main/assets/catalogue/$n"),File("app/src/main/assets/catalogue/$n")).first{it.isFile}.readText()
    private val seed by lazy{CatalogueSeed.parse(asset("expense-master.json"),asset("purchase-master.json"),asset("purchase-unit-defaults.json"))}
    private val a=CatalogueScope("demo-org","demo-a")
    private val b=CatalogueScope("demo-org","demo-b")
    private val code by lazy{seed.typesByCode.keys.first{CataloguePolicy.selectable(seed,it,ScopedCatalogueSettings(a))&&!CataloguePolicy.defaults(it).stockable}}
    private val vendor=VendorKey(a,"vendor_one")
    private fun date(s:String)=LocalDate.parse(s)
    private var day=date("2027-01-01")
    private fun setup():RecurringScreenSession{
        val prefs:(CatalogueScope)->ScopedCatalogueSettings={s->ScopedCatalogueSettings(s,types=mapOf(code to CataloguePolicy.defaults(code).copy(costClass=CostClass.FIXED)))}
        val w=RecurringPreviewWorkspace(seed,setOf(a,b),prefs)
        w.vendors.save(vendor,"seed-vendor",0,"",VendorMutation.Save(VendorProfile("Demo landlord",typeCodes=setOf(code))))
        val s=RecurringScreenSession(seed,listOf(a,b),w,prefs){day}
        s.startEdit()
        val e=s.editor!!
        e.vendorId=vendor.id;e.typeCode=code;e.fields["Agreement name"]="Demo lease";e.fields["Amount (₹)"]="100.01"
        e.fields["First due date (YYYY-MM-DD)"]="2027-01-31";e.fields["Due day (1–31)"]="31";e.reason="Prepare lease"
        s.save()
        return s
    }
    private fun action(s:RecurringScreenSession,a:RecurringUiAction,configure:(RecurringActionEditor)->Unit={}){
        s.startAction(a);val e=s.actionEditor!!;e.reason="Demo action reason";configure(e);s.saveAction()
    }
    @Test fun lifecycleEditorsRetainHistoryAndProtectSharedVendor(){
        val s=setup();val key=s.detail()!!.key
        action(s,RecurringUiAction.ACTIVATE)
        assertEquals(AgreementStatus.ACTIVE,s.detail()!!.status)
        assertThrows(IllegalArgumentException::class.java){s.workspace.vendors.save(vendor,"archive",1,"Archive vendor",VendorMutation.Archive(true))}
        action(s,RecurringUiAction.REVISE){e->e.date="2027-03-31";e.terms.fields["Amount (₹)"]="200.02"}
        assertEquals(20002L,s.detail()!!.terms.last().amountPaise)
        action(s,RecurringUiAction.CANCEL_REVISION)
        assertEquals(1,s.detail()!!.terms.size)
        action(s,RecurringUiAction.STOP){it.date="2027-03-31"}
        assertFalse(RecurringUiAction.CLOSE in s.actions(s.detail()!!))
        day=date("2027-03-31")
        action(s,RecurringUiAction.CLOSE)
        assertEquals(AgreementStatus.CLOSED,s.detail()!!.status)
        assertEquals(6,s.workspace.agreements.history(key).rows.size)
        s.startSuccessor()
        val e=s.editor!!;e.fields["Start date (YYYY-MM-DD)"]="2027-03-31";e.fields["First due date (YYYY-MM-DD)"]="2027-03-31";e.reason="Renew lease"
        s.save()
        assertEquals(key,s.detail()!!.predecessor)
        assertEquals(AgreementStatus.ACTIVE,s.detail()!!.status)
        assertThrows(IllegalArgumentException::class.java){s.workspace.vendors.save(vendor,"archive",1,"Archive vendor",VendorMutation.Archive(true))}
        s.followLink(key);assertEquals(AgreementStatus.CLOSED,s.detail()!!.status)
    }
    @Test fun aggregateReadOnlyAndForecastPagingRetainScope(){
        val s=setup();val key=s.detail()!!.key
        s.startEdit(s.detail());val e=s.editor!!
        e.frequency=RecurringFrequency.WEEKLY;e.reason="Set weekly schedule";s.save()
        val first=s.forecast(s.detail()!!)
        assertEquals(20,first.rows.size);assertNotNull(first.nextAfterSlot)
        s.nextForecast();val next=s.forecast(s.detail()!!)
        assertTrue(next.rows.first().occurrence.slot>first.rows.last().occurrence.slot)
        s.previousForecast();assertEquals(first,s.forecast(s.detail()!!))
        s.forecastFromInput="2027-02-01";s.forecastThroughInput="2027-02-28";s.applyForecast()
        assertEquals(4,s.forecast(s.detail()!!).rows.size)
        s.filters(scope=2,text=" lease ");s.select(key)
        assertFalse(s.editable);assertTrue(s.actions(s.detail()!!).isEmpty())
        assertFalse(s.canLink(s.detail()!!))
        assertThrows(IllegalArgumentException::class.java){s.startEdit(s.detail())}
    }

    @Test fun boundedPreviewWorkloadRecordsHostTimingWithoutDeviceClaim(){
        val s=setup();val sample=s.detail()!!
        for(n in 1..99){
            val key=RecurringKey(a,"recurring_load_"+n.toString().padStart(3,'0'))
            val p=sample.profile.copy(name="Demo lease "+n)
            val candidates=s.workspace.agreements.candidates(key,p)
            s.workspace.agreements.save(key,"load-"+n,0,"demo-actor",day,"Synthetic load fixture",
                AgreementChange.SaveDraft(p,AgreementReview(candidates,"Separate demo contract")))
        }
        s.back()
        fun workload(){
            val page=s.page()
            assertEquals(20,page.rows.size);assertNotNull(page.nextAfterId)
            page.rows.forEach{assertNotNull(s.nextPlanned(it));assertFalse(s.reviewRequired(it))}
        }
        repeat(5){workload()}
        val ns=List(30){val start=System.nanoTime();workload();System.nanoTime()-start}.sorted()
        println("RECURRING_HOST_TIMING rows=100 page=20 samples=30 p50_ns="+ns[14]+" p95_ns="+ns[28]+" max_ns="+ns.last())
        var total=0
        while(true){total+=s.page().rows.size;if(!s.hasNext())break;s.next()}
        assertEquals(100,total)
    }
}
