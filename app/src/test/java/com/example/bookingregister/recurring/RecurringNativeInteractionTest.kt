package com.example.bookingregister.recurring

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.ViewModelProvider
import com.example.bookingregister.R
import com.example.bookingregister.catalogue.*
import com.example.bookingregister.vendor.*
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowDialog

/** Real shell and Views, deterministic synthetic data; no real booking or cloud repository. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class RecurringNativeInteractionTest {
    private var today=LocalDate.parse("2027-01-01")
    private fun View.descendants():Sequence<View> = sequence {
        val root=this@descendants
        yield(root)
        if(root is ViewGroup)for(i in 0 until root.childCount)yieldAll(root.getChildAt(i).descendants())
    }
    private fun layout(a:VendorShellHarnessActivity){
        shadowOf(Looper.getMainLooper()).idle()
        val v=a.window.decorView
        v.measure(View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1200,View.MeasureSpec.EXACTLY))
        v.layout(0,0,1080,1200)
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun VendorShellHarnessActivity.screen()=findViewById<FrameLayout>(R.id.pmsEmptyDestination)
        .descendants().filterIsInstance<RecurringScreenView>().single()
    private fun VendorShellHarnessActivity.button(label:String)=screen().descendants().filterIsInstance<Button>().single{it.text.toString()==label}
    private fun VendorShellHarnessActivity.field(label:String)=screen().descendants().filterIsInstance<EditText>().single{it.contentDescription==label}
    private fun VendorShellHarnessActivity.session()=requireNotNull(ViewModelProvider(this)[RecurringScreenViewModel::class.java].session)
    private fun VendorShellHarnessActivity.scroll()=screen().descendants().filterIsInstance<ScrollView>().single()
    private fun VendorShellHarnessActivity.click(label:String){assertTrue(button(label).performClick());layout(this)}
    private fun VendorShellHarnessActivity.enter(label:String,value:String){field(label).setText(value)}
    private fun VendorShellHarnessActivity.choose(buttonLabel:String,option:String){
        click(buttonLabel)
        val dialog=ShadowDialog.getLatestDialog() as AlertDialog
        val list=requireNotNull(dialog.listView)
        val position=(0 until list.adapter.count).single{list.adapter.getItem(it).toString()==option}
        list.performItemClick(list.adapter.getView(position,null,list),position,list.adapter.getItemId(position))
        layout(this)
    }
    private fun VendorShellHarnessActivity.openFixture():Pair<VendorKey,String>{
        shell.openVendors();layout(this)
        val v=requireNotNull(model.session.value)
        val catalogue=ViewModelProvider(this)[CatalogueScreenViewModel::class.java]
        val scope=v.scopes.first();val settings=catalogue.vendorSettings(scope)
        val code=v.seed.typesByCode.keys.first{VendorPolicy.assignable(v.seed,scope,settings,it)&&
            CataloguePolicy.selectable(v.seed,it,settings)&&!CataloguePolicy.effectiveType(v.seed,it,settings).stockable}
        val key=VendorKey(scope,"vendor_recurring_ui")
        v.workspace.vendors.save(key,"seed-recurring-ui",0,"",VendorMutation.Save(VendorProfile("Demo lease supplier",typeCodes=setOf(code))))
        ViewModelProvider(this)[RecurringScreenViewModel::class.java].attach(
            RecurringScreenSession(v.seed,v.scopes,v.workspace,catalogue::vendorSettings){today})
        findViewById<FrameLayout>(R.id.pmsEmptyDestination).descendants().filterIsInstance<VendorScreenView>().single()
            .descendants().filterIsInstance<Button>().single{it.text.toString()=="Recurring Contracts"}.performClick()
        layout(this)
        assertSame(v.workspace,session().workspace)
        return key to code
    }
    @Test fun actualDraftActionAndScrollSurviveRecreationAndGuardVendor(){
        val controller=Robolectric.buildActivity(VendorShellHarnessActivity::class.java).setup()
        try{
            var a=controller.get();val (vendor,code)=a.openFixture()
            a.click("Add agreement")
            a.choose("Vendor: Choose vendor","Demo lease supplier")
            a.choose("Expense type: Choose type",a.session().seed.typesByCode.getValue(code).second.name)
            a.enter("Agreement name","Rotation lease");a.enter("Amount (₹)","100.01")
            a.enter("First due date (YYYY-MM-DD)","2027-01-31");a.enter("Due day (1–31)","31")
            a.click("More contract details")
            a.enter("Fixed contract reason if required","Fixed demo contract")
            a.enter("Audit reason","Prepare rotation lease")
            a.scroll().scrollTo(0,240);val y=a.scroll().scrollY;assertTrue(y>0)
            controller.recreate();a=controller.get();layout(a)
            assertEquals("Rotation lease",a.field("Agreement name").text.toString())
            assertEquals("100.01",a.field("Amount (₹)").text.toString())
            assertEquals(y,a.scroll().scrollY)
            a.click("Save demo draft")
            assertEquals(AgreementStatus.DRAFT,a.session().detail()?.status)
            a.click("Activate agreement");a.enter("Audit reason","Activate rotation lease")
            controller.recreate();a=controller.get();layout(a)
            assertEquals("Activate rotation lease",a.field("Audit reason").text.toString())
            a.click("Confirm activate agreement")
            assertEquals(AgreementStatus.ACTIVE,a.session().detail()?.status)
            a.click("Revise future terms");a.enter("Effective date (YYYY-MM-DD)","2027-03-31")
            a.enter("Amount (₹)","200.02");a.enter("Audit reason","Amend demo lease")
            controller.recreate();a=controller.get();layout(a)
            assertEquals("200.02",a.field("Amount (₹)").text.toString())
            a.click("Confirm revise future terms")
            assertEquals(20002L,a.session().detail()!!.terms.last().amountPaise)
            assertThrows(IllegalArgumentException::class.java){a.session().workspace.vendors.save(vendor,
                "archive-linked",1,"Archive vendor",VendorMutation.Archive(true))}
            a.click("Cancel pending revision");a.enter("Audit reason","Cancel demo amendment");a.click("Confirm cancel pending revision")
            a.click("Schedule termination");a.enter("First excluded due (YYYY-MM-DD)","2027-03-31")
            a.enter("Audit reason","Schedule demo stop");a.click("Confirm schedule termination")
            today=LocalDate.parse("2027-03-31");a.shell.openRecurring();layout(a)
            a.click("Finalize closure");a.enter("Audit reason","Finalize demo stop");a.click("Confirm finalize closure")
            assertEquals(AgreementStatus.CLOSED,a.session().detail()?.status)
            a.click("Renew agreement");a.enter("Start date (YYYY-MM-DD)","2027-03-31");a.enter("First due date (YYYY-MM-DD)","2027-03-31")
            a.enter("Audit reason","Renew demo lease");a.click("Save linked successor")
            assertEquals(AgreementStatus.ACTIVE,a.session().detail()?.status)
            assertNotNull(a.session().detail()?.predecessor)
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun actualAggregateFilterAndFooterNavigationSurviveRecreation(){
        val controller=Robolectric.buildActivity(VendorShellHarnessActivity::class.java).setup()
        try{
            var a=controller.get();layout(a)
            val empty=a.findViewById<FrameLayout>(R.id.pmsEmptyDestination)
            assertEquals(0,empty.childCount)
            a.openFixture()
            a.enter("Search agreements","lease");layout(a)
            a.choose("Demo property A","All demo properties")
            assertFalse(a.button("Add agreement").isEnabled)
            controller.recreate();a=controller.get();layout(a)
            assertEquals("lease",a.field("Search agreements").text.toString())
            assertFalse(a.button("Add agreement").isEnabled)
            assertEquals(2,a.session().scopeIndex)
            val screen=a.screen();val footer=a.findViewById<BottomNavigationView>(R.id.pmsFooter)
            assertFalse(a.findViewById<MaterialButton>(R.id.pmsPropertySelector).isEnabled)
            footer.selectedItemId=R.id.pmsNavPurchase;layout(a)
            assertEquals(View.GONE,screen.visibility)
            footer.selectedItemId=R.id.pmsNavBooking;layout(a)
            assertEquals(View.VISIBLE,a.findViewById<View>(R.id.pmsBookingDestination).visibility)
            assertEquals("fixture-property",a.shell.selectedPropertyId)
            assertEquals(5,footer.menu.size())
            a.shell.openRecurring();layout(a);assertSame(screen,a.screen())
            assertTrue(a.shell.returnToBooking());layout(a)
            // Activity recreation replaces the view hierarchy. Assert on the current host, not the old FrameLayout.
            val currentContainer=a.findViewById<FrameLayout>(R.id.pmsEmptyDestination)
            val currentVendor=currentContainer.descendants().filterIsInstance<VendorScreenView>().single()
            assertEquals(View.VISIBLE,currentContainer.visibility)
            assertEquals(View.VISIBLE,currentVendor.visibility)
            assertEquals(View.GONE,screen.visibility)
            assertEquals(View.INVISIBLE,a.findViewById<View>(R.id.pmsBookingDestination).visibility)
            assertEquals("fixture-property",a.shell.selectedPropertyId)
            assertTrue(a.shell.returnToBooking());layout(a)
            assertEquals(View.GONE,currentVendor.visibility)
            assertEquals(View.VISIBLE,a.findViewById<View>(R.id.pmsBookingDestination).visibility)
            assertEquals("fixture-property",a.shell.selectedPropertyId)
        }finally{controller.pause().stop().destroy()}
    }
}
