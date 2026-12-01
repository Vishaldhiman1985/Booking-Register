package com.example.bookingregister.ui.navigation

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.bookingregister.R
import com.example.bookingregister.ui.views.BookingChartView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PmsFooterNavigationTest {
    class NavigationTestActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_BookingRegister)
            super.onCreate(savedInstanceState)
        }
    }

    @Test fun enabledOnlyForIsolatedStagingPackage() {
        assertTrue(PmsFooterNavigation.isEnabled("com.bookingregister.app.staging"))
        assertFalse(PmsFooterNavigation.isEnabled("com.bookingregister.app"))
        assertFalse(PmsFooterNavigation.isEnabled("com.bookingregister.app.finance.dev"))
        assertFalse(PmsFooterNavigation.isEnabled("com.bookingregister.app.staging.other"))
    }

    @Test fun navigationKeepsTheChartMountedAndReusesExistingActions() {
        Robolectric.buildActivity(NavigationTestActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val frame = FrameLayout(activity)
            val chart = BookingChartView(activity)
            frame.addView(chart, FrameLayout.LayoutParams(-1,-1))
            root.addView(frame, LinearLayout.LayoutParams(-1,0,1f))
            activity.setContentView(root)

            var revenue = 0
            var occupancy = 0
            var balance = 0
            var more = 0
            val host = PmsFooterNavigation(activity, root, frame,
                { revenue++ }, { occupancy++ }, { balance++ }, { more++ }, { TextView(activity).apply { text = "Native Finance" } }, { TextView(activity).apply { text = "Native Business health" } })
            host.install()
            assertEquals(listOf("Bookings","Finance","Reports","More"),
                (0 until host.footer.menu.size()).map { host.footer.menu.getItem(it).title.toString() })
            assertEquals(R.id.pms_nav_bookings, host.footer.selectedItemId)

            host.footer.selectedItemId = R.id.pms_nav_finance
            assertSame(frame, chart.parent)
            assertSame(chart, frame.getChildAt(0))
            assertEquals(R.id.pms_nav_finance, host.footer.selectedItemId)
            assertEquals("Native Finance", (frame.getChildAt(1) as FrameLayout).getChildAt(0).let { (it as TextView).text.toString() })

            host.footer.selectedItemId = R.id.pms_nav_reports
            fun descendants(v: View): List<View> =
                listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { descendants(v.getChildAt(it)) } else emptyList()
            for (label in listOf("Revenue","Occupancy","Balance")) {
                descendants(frame).filterIsInstance<TextView>().first { it.text.toString()==label }.performClick()
            }
            assertEquals(1, revenue)
            assertEquals(1, occupancy)
            assertEquals(1, balance)
            descendants(frame).filterIsInstance<TextView>().first { it.text.toString()=="Business health" }.performClick()
            assertEquals("Native Business health", (frame.getChildAt(1) as FrameLayout).getChildAt(0).let { (it as TextView).text.toString() })
            host.footer.selectedItemId = R.id.pms_nav_more
            assertEquals(1, more)
            assertEquals(R.id.pms_nav_reports, host.footer.selectedItemId)
            activity.onBackPressedDispatcher.onBackPressed()
            assertEquals(R.id.pms_nav_bookings, host.footer.selectedItemId)
            assertSame(chart, frame.getChildAt(0))
            assertSame(root, frame.parent)
        }
    }
}
