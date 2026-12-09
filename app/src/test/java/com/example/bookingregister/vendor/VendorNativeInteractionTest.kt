package com.example.bookingregister.vendor

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.bookingregister.R
import com.example.bookingregister.catalogue.GlobalCatalogueScreenView
import com.example.bookingregister.catalogue.GlobalCatalogueViewModel
import com.example.bookingregister.catalogue.CatalogueScreenViewModel
import com.example.bookingregister.data.entities.ManagedPropertyEntity
import com.example.bookingregister.ui.shell.PmsShellController
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

/** Real shell layout and native child Views; no booking Activity or live repositories. */
class VendorShellHarnessActivity : AppCompatActivity() {
    internal lateinit var model: VendorScreenViewModel
    internal lateinit var shell: PmsShellController
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_BookingRegister)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_booking_chart)
        model=ViewModelProvider(this,object:ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T:ViewModel> create(modelClass:Class<T>):T =
                VendorScreenViewModel(Dispatchers.Main.immediate) as T
        })[VendorScreenViewModel::class.java]
        ViewModelProvider(this,object:ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T:ViewModel> create(modelClass:Class<T>):T =
                CatalogueScreenViewModel(Dispatchers.Main.immediate) as T
        })[CatalogueScreenViewModel::class.java]
        ViewModelProvider(this,object:ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T:ViewModel> create(modelClass:Class<T>):T =
                GlobalCatalogueViewModel(Dispatchers.Main.immediate) as T
        })[GlobalCatalogueViewModel::class.java]
        val saved=savedInstanceState ?: Bundle().apply {
            putString("pms.hotel","fixture-hotel")
            putString("pms.user","fixture-user")
            putString("pms.destination","BOOKING")
            putString("pms.property","fixture-property")
        }
        shell=PmsShellController(this,"fixture-hotel","fixture-user",saved,previewMasters=true){}
        shell.updateProperties(listOf(ManagedPropertyEntity(remoteId="fixture-property",
            hotelRemoteId="fixture-hotel",propertyName="Fixture property")))
    }
    override fun onSaveInstanceState(outState:Bundle) {
        shell.save(outState)
        super.onSaveInstanceState(outState)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class VendorNativeInteractionTest {
    private fun View.descendants():Sequence<View> = sequence {
        val root=this@descendants
        yield(root)
        if(root is ViewGroup)for(i in 0 until root.childCount)yieldAll(root.getChildAt(i).descendants())
    }
    private fun layout(a:VendorShellHarnessActivity) {
        shadowOf(Looper.getMainLooper()).idle()
        val v=a.window.decorView
        v.measure(View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY))
        v.layout(0,0,1080,1920)
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun VendorShellHarnessActivity.screen()=
        findViewById<FrameLayout>(R.id.pmsEmptyDestination).descendants().filterIsInstance<VendorScreenView>().single()
    private fun VendorShellHarnessActivity.button(label:String)=
        screen().descendants().filterIsInstance<Button>().single{it.text.toString()==label}
    private fun VendorShellHarnessActivity.field(label:String)=
        screen().descendants().filterIsInstance<EditText>().single{it.contentDescription==label}
    private fun VendorShellHarnessActivity.session()=requireNotNull(model.session.value)
    private fun VendorShellHarnessActivity.click(label:String){assertTrue(button(label).performClick());layout(this)}
    private fun VendorShellHarnessActivity.open(){shell.openVendors();layout(this);assertNotNull(model.session.value)}

    @Test fun lazyMenuChildBackAndFooterPreserveBookingAndRealProperty() {
        val controller=Robolectric.buildActivity(VendorShellHarnessActivity::class.java).setup()
        try {
            val a=controller.get()
            layout(a)
            val empty=a.findViewById<FrameLayout>(R.id.pmsEmptyDestination)
            val booking=a.findViewById<View>(R.id.pmsBookingDestination)
            val property=a.findViewById<MaterialButton>(R.id.pmsPropertySelector)
            val footer=a.findViewById<BottomNavigationView>(R.id.pmsFooter)
            assertEquals(0,empty.childCount);assertNull(a.model.session.value)
            assertEquals(5,footer.menu.size());assertTrue(property.isEnabled)
            a.open()
            val screen=a.screen()
            assertFalse(property.isEnabled);assertEquals(View.INVISIBLE,booking.visibility)
            a.shell.openCatalogue();layout(a)
            assertEquals(View.GONE,screen.visibility)
            assertEquals(View.VISIBLE,empty.descendants().filterIsInstance<GlobalCatalogueScreenView>().single().visibility)
            assertTrue(property.isEnabled)
            assertEquals("fixture-property",a.shell.selectedPropertyId)
            val catalogue=ViewModelProvider(a)[GlobalCatalogueViewModel::class.java]
            assertEquals("CA Categories",catalogue.page.value?.title)
            assertEquals(18,catalogue.page.value?.rows?.size)
            a.open();assertSame(screen,a.screen())
            footer.selectedItemId=R.id.pmsNavPurchase
            assertEquals(View.GONE,screen.visibility);assertTrue(property.isEnabled)
            footer.selectedItemId=R.id.pmsNavBooking
            assertEquals(View.VISIBLE,booking.visibility)
            assertEquals("fixture-property",a.shell.selectedPropertyId)
            assertSame(booking,a.findViewById<View>(R.id.pmsBookingDestination))
            assertEquals(5,footer.menu.size())
        }finally{controller.pause().stop().destroy()}
    }

    @Test fun searchAggregateAndDraftSurviveRecreationAndBack() {
        val controller=Robolectric.buildActivity(VendorShellHarnessActivity::class.java).setup()
        try {
            var a=controller.get();a.open()
            a.field("Search name, mobile or demo GSTIN").setText("grocery");layout(a)
            assertEquals("grocery",a.session().query)
            val scope=a.screen().descendants().filterIsInstance<Spinner>().single{it.contentDescription=="Demo property scope"}
            scope.setSelection(2);layout(a)
            assertEquals(2,a.session().scopeIndex)
            assertFalse(a.button("Add vendor").isEnabled)
            controller.recreate();a=controller.get();layout(a)
            assertEquals("grocery",a.field("Search name, mobile or demo GSTIN").text.toString())
            assertFalse(a.button("Add vendor").isEnabled)
            a.screen().descendants().filterIsInstance<Spinner>().single{it.contentDescription=="Demo property scope"}.setSelection(0)
            layout(a)
            a.click("Add vendor");a.field("Name").setText("Synthetic rotation supplier")
            a.screen().descendants().filterIsInstance<Spinner>().single{it.contentDescription=="GST status"}.setSelection(1)
            layout(a)
            val category=a.session().seed.typesByCode.getValue("HE0201").first
            a.click(category.name+"  ›")
            val type=a.session().seed.typesByCode.getValue("HE0201").second
            a.screen().descendants().filterIsInstance<android.widget.CheckBox>().single{it.text.toString()==type.name}.performClick()
            layout(a)
            controller.recreate();a=controller.get();layout(a)
            assertEquals("Synthetic rotation supplier",a.field("Name").text.toString())
            assertEquals(VendorGstStatus.UNREGISTERED,a.session().editor?.gstStatus)
            assertEquals(setOf("HE0201"),a.session().editor?.types)
            a.click("Save demo vendor")
            assertEquals("Synthetic rotation supplier",a.session().detail()?.profile?.name)
            assertTrue(a.shell.returnToBooking());layout(a)
            assertNull(a.session().detail())
            assertTrue(a.shell.returnToBooking());layout(a)
            assertEquals(View.VISIBLE,a.findViewById<View>(R.id.pmsBookingDestination).visibility)
        }finally{controller.pause().stop().destroy()}
    }

    @Test fun openingDraftRetainsUnknownAndExplicitZeroWithoutMasterRevisionChange() {
        val controller=Robolectric.buildActivity(VendorShellHarnessActivity::class.java).setup()
        try {
            var a=controller.get();a.open()
            a.click("Demo grocery supplier — demo-a — Active")
            a.click("Prepare opening balance")
            a.field("Opening advance (₹)").setText("0")
            a.field("Effective date (YYYY-MM-DD)").setText("2026-12-01")
            a.field("Evidence reference").setText("Demo evidence")
            a.field("Audit reason").setText("Prepare opening evidence")
            controller.recreate();a=controller.get();layout(a)
            assertEquals("",a.field("Opening payable (₹)").text.toString())
            assertEquals("0",a.field("Opening advance (₹)").text.toString())
            a.click("Save preparation only")
            assertNull(a.session().opening()?.payablePaise)
            assertEquals(0L,a.session().opening()?.advancePaise)
            assertEquals(1L,a.session().detail()?.revision)
            assertTrue(a.screen().descendants().filterIsInstance<TextView>().any{
                it.text.toString().contains("Payable: Unknown")})
        }finally{controller.pause().stop().destroy()}
    }
}
