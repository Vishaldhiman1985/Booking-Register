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

    @Test fun successorIsAtomicAndBothVendorDependenciesArePreserved() {
        val w=workspace(); val old=profile()
        save(w,0,AgreementChange.SaveDraft(old));save(w,1,AgreementChange.Activate())
        val nextVendor=VendorKey(a,"vendor_next")
        w.vendors.save(nextVendor,"create-next",0,"",VendorMutation.Save(VendorProfile("Demo replacement",typeCodes=setOf(code))))
        val nextKey=RecurringKey(a,"recurring_next")
        val cutoff=d("2027-03-31")
        val p=old.copy(name="Replacement contract",vendorId=nextVendor.id,
            schedule=old.schedule.copy(startDate=cutoff,firstDueDate=cutoff),
            initial=old.initial.copy(effectiveDate=cutoff,amountPaise=200))
        val change=AgreementChange.LinkSuccessor(nextKey,p,cutoff)
        invalid{save(w,2,change.copy(profile=p.copy(schedule=p.schedule.copy(startDate=cutoff.minusDays(1)))))}
        assertNull(w.agreements.get(nextKey));assertNull(w.agreements.get(key)?.stopFrom)
        val linked=save(w,2,change)
        assertEquals(linked,save(w,2,change))
        assertEquals(key,w.agreements.get(nextKey)?.predecessor)
        assertEquals(nextKey,linked.record.successor)
        assertEquals(1,w.agreements.history(nextKey).rows.size)
        invalid{w.vendors.save(vendor,"archive-old",1,"Archive vendor",VendorMutation.Archive(true))}
        invalid{w.vendors.save(nextVendor,"archive-next",1,"Archive vendor",VendorMutation.Archive(true))}
        assertEquals(listOf(d("2027-01-31"),d("2027-02-28")),
            w.agreements.forecast(key,today,d("2027-04-30")).rows.map{it.occurrence.dueDate})
        assertEquals(listOf(200L,200L),w.agreements.forecast(nextKey,today,d("2027-04-30")).rows.map{it.occurrence.amountPaise})
        save(w,3,AgreementChange.FinalizeClose,day=cutoff)
        w.vendors.save(vendor,"archive-old",1,"Archive vendor",VendorMutation.Archive(true))
        assertEquals(2,w.agreements.forecast(key,today,d("2027-04-30")).rows.size)
        invalid{save(w,4,change.copy(key=RecurringKey(b,"recurring_foreign")))}
    }
    @Test fun renewalDoesNotReopenClosedAgreementAndCancelledForecastIsEmpty() {
        val w=workspace();val p=profile()
        save(w,0,AgreementChange.SaveDraft(p));save(w,1,AgreementChange.Activate())
        val cutoff=d("2027-02-28")
        save(w,2,AgreementChange.ScheduleStop(cutoff))
        save(w,3,AgreementChange.FinalizeClose,day=cutoff)
        val nextKey=RecurringKey(a,"recurring_renew")
        val next=p.copy(schedule=p.schedule.copy(startDate=cutoff,firstDueDate=cutoff),initial=p.initial.copy(effectiveDate=cutoff))
        save(w,4,AgreementChange.LinkSuccessor(nextKey,next,null),day=cutoff)
        assertEquals(AgreementStatus.CLOSED,w.agreements.get(key)?.status)
        assertEquals(AgreementStatus.ACTIVE,w.agreements.get(nextKey)?.status)
        invalid{save(w,5,AgreementChange.Activate(),day=cutoff)}
        val draftKey=RecurringKey(a,"recurring_cancel")
        val draft=next.copy(name="Separate future draft",schedule=next.schedule.copy(startDate=d("2027-04-30"),firstDueDate=d("2027-04-30")),
            initial=next.initial.copy(effectiveDate=d("2027-04-30")))
        val review=AgreementReview(w.agreements.candidates(draftKey,draft),"Separate agreement")
        w.agreements.save(draftKey,"draft",0,"demo-actor",cutoff,"Draft agreement",AgreementChange.SaveDraft(draft,review))
        w.agreements.save(draftKey,"cancel",1,"demo-actor",cutoff,"Cancel draft",AgreementChange.Cancel)
        assertTrue(w.agreements.forecast(draftKey,cutoff,d("2027-04-30")).rows.isEmpty())
        assertEquals(2,w.agreements.history(draftKey).rows.size)
    }
    @Test fun forecastUsesEffectiveAmountBasisWithoutChangingOccurrenceIdentity() {
        val w=workspace();save(w,0,AgreementChange.SaveDraft(profile()));save(w,1,AgreementChange.Activate())
        val through=d("2027-04-30")
        val before=w.agreements.forecast(key,today,through)
        val revised=RecurringTerms(d("2027-03-31"),200,RecurringTaxDeclaration(RecurringTaxTreatment.FORWARD_CHARGE,RecurringAmountBasis.EXCLUSIVE,1800),"New terms")
        save(w,2,AgreementChange.Revise(revised))
        val after=w.agreements.forecast(key,today,through)
        assertEquals(before.rows.map{it.occurrence.key},after.rows.map{it.occurrence.key})
        assertEquals(listOf(100L,100L,200L,200L),after.rows.map{it.occurrence.amountPaise})
        assertEquals(listOf(RecurringAmountBasis.UNKNOWN,RecurringAmountBasis.UNKNOWN,RecurringAmountBasis.EXCLUSIVE,RecurringAmountBasis.EXCLUSIVE),after.rows.map{it.amountBasis})
        val first=w.agreements.forecast(key,today,through,1)
        assertEquals(0L,first.nextAfterSlot)
        assertEquals(after.rows.drop(1),w.agreements.forecast(key,today,through,100,first.nextAfterSlot).rows)
        save(w,3,AgreementChange.CancelRevision)
        assertEquals(before,w.agreements.forecast(key,today,through))
        assertEquals(4,w.agreements.history(key).rows.size)
    }
}
