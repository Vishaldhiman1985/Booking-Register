package com.example.bookingregister.ui.shell

import android.app.Application
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.bookingregister.R
import com.example.bookingregister.catalogue.CatalogueScreenView
import com.example.bookingregister.catalogue.CatalogueScreenViewModel
import com.example.bookingregister.catalogue.CatalogueScreenState
import com.example.bookingregister.data.entities.ManagedPropertyEntity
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
import android.os.Looper

/** Inflate the actual Booking shell layout, without starting Booking Activity or its repositories. */
class CatalogueShellHarnessActivity : AppCompatActivity() {
    internal lateinit var model: CatalogueScreenViewModel
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_BookingRegister)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_booking_chart)
        model = ViewModelProvider(this,object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                CatalogueScreenViewModel(Dispatchers.Main.immediate) as T
        })[CatalogueScreenViewModel::class.java]
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class CatalogueShellInteractionTest {
    private val properties = listOf(
        ManagedPropertyEntity(remoteId="fixture-a",hotelRemoteId="fixture-hotel",propertyName="Fixture property A"),
        ManagedPropertyEntity(remoteId="fixture-b",hotelRemoteId="fixture-other",propertyName="Foreign fixture")
    )
    private fun saved(user: String = "fixture-user", open: Boolean = false) = Bundle().apply {
        putString("pms.hotel","fixture-hotel")
        putString("pms.user",user)
        putString("pms.property","fixture-a")
        putString("pms.destination","BOOKING")
        putBoolean("pms.catalogue",open)
    }
    private fun layout(a: CatalogueShellHarnessActivity) {
        val view = a.window.decorView
        view.measure(View.MeasureSpec.makeMeasureSpec(1080,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1920,View.MeasureSpec.EXACTLY))
        view.layout(0,0,1080,1920)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun catalogueIsLazyAndBackAndFooterKeepBookingViewAndProperty() {
        val controller = Robolectric.buildActivity(CatalogueShellHarnessActivity::class.java).setup()
        try {
            val a = controller.get()
            var propertyChanges = 0
            val shell = PmsShellController(a,"fixture-hotel","fixture-user",saved()) { propertyChanges++ }
            shell.updateProperties(properties)
            layout(a)
            assertTrue("Must run against staging package",shell.catalogueAvailable)
            val booking = a.findViewById<View>(R.id.pmsBookingDestination)
            val empty = a.findViewById<FrameLayout>(R.id.pmsEmptyDestination)
            val selector = a.findViewById<MaterialButton>(R.id.pmsPropertySelector)
            val footer = a.findViewById<BottomNavigationView>(R.id.pmsFooter)
            assertEquals(View.VISIBLE,booking.visibility)
            assertEquals(0,empty.childCount)
            assertEquals(CatalogueScreenState.Idle,a.model.state.value)
            assertEquals("fixture-a",shell.selectedPropertyId)
            assertTrue(selector.isEnabled)
            assertEquals(5,footer.menu.size())

            shell.openCatalogue()
            layout(a)
            assertEquals(View.INVISIBLE,booking.visibility)
            assertEquals(View.VISIBLE,empty.visibility)
            assertFalse(selector.isEnabled)
            assertEquals(1,empty.childCount)
            assertTrue(empty.getChildAt(0) is CatalogueScreenView)
            assertTrue(a.model.state.value is CatalogueScreenState.Ready)
            assertEquals("fixture-a",shell.selectedPropertyId)
            val catalogue = empty.getChildAt(0)
            assertTrue(shell.returnToBooking())
            assertEquals(View.VISIBLE,booking.visibility)
            assertEquals(View.GONE,empty.visibility)
            assertTrue(selector.isEnabled)
            assertSame(booking,a.findViewById<View>(R.id.pmsBookingDestination))

            shell.openCatalogue()
            assertSame(catalogue,empty.getChildAt(0))
            footer.selectedItemId = R.id.pmsNavPurchase
            assertEquals(View.GONE,catalogue.visibility)
            assertEquals(View.INVISIBLE,booking.visibility)
            assertTrue(selector.isEnabled)
            footer.selectedItemId = R.id.pmsNavBooking
            assertEquals(View.VISIBLE,booking.visibility)
            assertEquals("fixture-a",shell.selectedPropertyId)
            assertEquals(0,propertyChanges)
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun sameOwnerRestoresCatalogueButForeignOwnerDoesNot() {
        for (sameOwner in listOf(true,false)) {
            val controller = Robolectric.buildActivity(CatalogueShellHarnessActivity::class.java).setup()
            try {
                val a = controller.get()
                val shell = PmsShellController(a,"fixture-hotel","fixture-user",
                    saved(user=if (sameOwner) "fixture-user" else "other-fixture-user",open=true)) {}
                shell.updateProperties(properties)
                layout(a)
                val empty = a.findViewById<FrameLayout>(R.id.pmsEmptyDestination)
                assertEquals(if (sameOwner) View.VISIBLE else View.GONE,empty.visibility)
                assertEquals(if (sameOwner) "fixture-a" else null,shell.selectedPropertyId)
                val out = Bundle()
                shell.save(out)
                assertEquals(sameOwner,out.getBoolean("pms.catalogue"))
                assertEquals(if (sameOwner) 1 else 0,empty.childCount)
            } finally { controller.pause().stop().destroy() }
        }
    }
}
