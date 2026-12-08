package com.example.bookingregister.recurring

import com.example.bookingregister.catalogue.*
import com.example.bookingregister.vendor.*
import java.io.File
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class RecurringPreviewRepositoryTest {
    private fun asset(n:String)=listOf(File("src/main/assets/catalogue/$n"),File("app/src/main/assets/catalogue/$n")).first{it.isFile}.readText()
    private val seed by lazy { CatalogueSeed.parse(asset("expense-master.json"),asset("purchase-master.json"),asset("purchase-unit-defaults.json")) }
    private val a=CatalogueScope("demo-org","demo-a")
    private val b=CatalogueScope("demo-org","demo-b")
    private val code by lazy { seed.typesByCode.keys.first { CataloguePolicy.selectable(seed,it,ScopedCatalogueSettings(a))&&!CataloguePolicy.defaults(it).stockable } }
    private val vendor=VendorKey(a,"vendor_one")
    private val key=RecurringKey(a,"recurring_one")
    private fun d(s:String)=LocalDate.parse(s)
    private val today=d("2027-01-01")
    private var off=false
    private fun workspace():RecurringPreviewWorkspace {
        val w=RecurringPreviewWorkspace(seed,setOf(a,b)){s->
            val p=CataloguePolicy.defaults(code).copy(costClass=CostClass.FIXED,activation=if(off)Activation.OFF else Activation.DEFAULT)
            ScopedCatalogueSettings(s,types=mapOf(code to p))
        }
        w.vendors.save(vendor,"vendor-create",0,"",VendorMutation.Save(VendorProfile("Demo landlord",typeCodes=setOf(code))))
        return w
    }
    private fun profile():AgreementProfile {
        val first=d("2027-01-31")
        val schedule=RecurringSchedule(today,first,null,RecurringFrequency.MONTHLY,31,false)
        return AgreementProfile("Demo rent",vendor.id,code,CataloguePolicy.defaults(code).department,schedule,
            RecurringTerms(first,100,RecurringTaxDeclaration(RecurringTaxTreatment.UNKNOWN,RecurringAmountBasis.UNKNOWN,null),"Demo lease"))
    }
    private fun save(w:RecurringPreviewWorkspace,rev:Long,change:AgreementChange,op:String="op-"+rev,day:LocalDate=today)=
        w.agreements.save(key,op,rev,"demo-actor",day,"Demo agreement change",change)
    private fun invalid(f:()->Unit){assertThrows(IllegalArgumentException::class.java){f()}}
    @Test fun lifecycleProtectsVendorUntilExplicitClosure() {
        val w=workspace()
        save(w,0,AgreementChange.SaveDraft(profile()))
        save(w,1,AgreementChange.Activate())
        invalid{w.vendors.save(vendor,"archive",1,"Archive vendor",VendorMutation.Archive(true))}
        invalid{w.vendors.save(vendor,"remove",1,"Remove classification",VendorMutation.Save(VendorProfile("Demo landlord")))}
        save(w,2,AgreementChange.ScheduleStop(d("2027-03-31")))
        invalid{save(w,3,AgreementChange.FinalizeClose)}
        invalid{w.vendors.save(vendor,"archive",1,"Archive vendor",VendorMutation.Archive(true))}
        save(w,3,AgreementChange.FinalizeClose,day=d("2027-03-31"))
        w.vendors.save(vendor,"archive",1,"Archive vendor",VendorMutation.Archive(true))
        assertTrue(w.vendors.get(vendor)!!.archived)
        assertEquals(AgreementStatus.CLOSED,w.agreements.get(key)?.status)
        assertEquals(4,w.agreements.history(key).rows.size)
        assertEquals(AgreementStatus.DRAFT,w.agreements.history(key).rows.first().record.status)
        invalid{save(w,4,AgreementChange.Activate())}
    }
    @Test fun replayDuplicateAndStaleCatalogueFailClosed() {
        val w=workspace();val p=profile()
        val first=save(w,0,AgreementChange.SaveDraft(p))
        assertEquals(first,save(w,0,AgreementChange.SaveDraft(p)))
        invalid{save(w,0,AgreementChange.SaveDraft(p.copy(name="Changed")))}
        val second=RecurringKey(a,"recurring_two")
        val seen=w.agreements.candidates(second,p)
        assertEquals(setOf(AgreementCandidate(key,1)),seen)
        save(w,1,AgreementChange.Activate())
        invalid{w.agreements.save(second,"second",0,"demo-actor",today,"Create second",AgreementChange.SaveDraft(p,AgreementReview(seen,"Separate contract")))}
        val updated=w.agreements.candidates(second,p)
        w.agreements.save(second,"second",0,"demo-actor",today,"Create second",AgreementChange.SaveDraft(p,AgreementReview(updated,"Separate contract")))
        off=true
        assertTrue(w.agreements.reviewRequired(key))
        invalid{w.agreements.save(second,"activate-second",1,"demo-actor",today,"Activate second",AgreementChange.Activate(AgreementReview(updated,"Separate contract")))}
        assertEquals(AgreementStatus.DRAFT,w.agreements.get(second)?.status)
        assertTrue(w.agreements.page(b).rows.isEmpty())
        invalid{w.agreements.page(CatalogueScope("demo-other","demo-a"))}
    }
    @Test fun archiveAndActivationSerializeWithoutDanglingActiveLink() {
        val w=workspace();save(w,0,AgreementChange.SaveDraft(profile()))
        val pool=Executors.newFixedThreadPool(2);val latch=CountDownLatch(1)
        try {
            val activation=pool.submit<Boolean>{latch.await();runCatching{save(w,1,AgreementChange.Activate())}.isSuccess}
            val archive=pool.submit<Boolean>{latch.await();runCatching{w.vendors.save(vendor,"archive",1,"Archive vendor",VendorMutation.Archive(true))}.isSuccess}
            latch.countDown()
            assertTrue(activation.get(5,TimeUnit.SECONDS) xor archive.get(5,TimeUnit.SECONDS))
            assertFalse(w.agreements.get(key)?.status==AgreementStatus.ACTIVE&&w.vendors.get(vendor)!!.archived)
        } finally {pool.shutdownNow()}
    }
}
