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
import com.google.android.material.button.MaterialButton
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

    private class TestPage(activity: AppCompatActivity, initialSection: String, val key: String?,
                           private val onSection: (String) -> Unit) : LinearLayout(activity), PmsHostedPage {
        var section = initialSection
        var blocked = false
        val financeActions = mutableListOf<PmsFinanceMenuAction>()
        private var deferred: (() -> Unit)? = null
        override fun openSection(section: String) {
            beforeLeave {
                this.section = section
                onSection(section)
            }
        }
        override fun openFinanceAction(action: PmsFinanceMenuAction) {
            financeActions.add(action)
        }
        override fun beforeLeave(action: () -> Unit) {
            if (blocked) deferred = action else action()
        }
        fun completeSave() {
            blocked = false
            val next = deferred
            deferred = null
            next?.invoke()
        }
    }

    private fun descendants(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { descendants(v.getChildAt(it)) } else emptyList()

    @Test fun enabledOnlyForIsolatedStagingPackage() {
        assertTrue(PmsFooterNavigation.isEnabled("com.bookingregister.app.staging"))
        assertFalse(PmsFooterNavigation.isEnabled("com.bookingregister.app"))
        assertFalse(PmsFooterNavigation.isEnabled("com.bookingregister.app.finance.dev"))
        assertFalse(PmsFooterNavigation.isEnabled("com.bookingregister.app.staging.other"))
    }

    @Test fun sharesHeaderAndFooterReusesFinanceWorkspaceAndKeepsBookingChartMounted() {
        Robolectric.buildActivity(NavigationTestActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val ribbon = LinearLayout(activity)
            val menu = MaterialButton(activity).apply { text = "Menu" }
            ribbon.addView(TextView(activity).apply { text = "Testing Synced" })
            ribbon.addView(menu)
            root.addView(ribbon)
            val frame = FrameLayout(activity)
            val chart = BookingChartView(activity)
            frame.addView(chart, FrameLayout.LayoutParams(-1,-1))
            root.addView(frame, LinearLayout.LayoutParams(-1,0,1f))
            activity.setContentView(root)
            var revenue = 0
            var occupancy = 0
            var balance = 0
            var menuClicks = 0
            menu.setOnClickListener { menuClicks++ }
            val propertyChanges = mutableListOf<String?>()
            val pages = mutableListOf<TestPage>()
            val host = PmsFooterNavigation(activity, root, frame, ribbon, menu,
                { revenue++ }, { occupancy++ }, { balance++ }, { propertyChanges.add(it) },
                { section, key, onSection -> TestPage(activity, section, key, onSection).also { pages.add(it) } })
            host.install()
            host.updateProperties(listOf(PmsPropertyChoice("a", "Kukoo's Nest"), PmsPropertyChoice("b", "Majestic Pines")))
            assertEquals(listOf("Booking", "Expense", "Purchase", "Manpower", "Reports"),
                (0 until host.footer.menu.size()).map { host.footer.menu.getItem(it).title.toString() })
            assertEquals(R.id.pms_nav_bookings, host.footer.selectedItemId)
            assertNull(host.selectedPropertyKey)
            assertTrue(host.propertySelector.text.toString().contains("All Properties"))
            assertSame(menu, ribbon.getChildAt(0))
            assertSame(host.propertySelector, ribbon.getChildAt(ribbon.childCount - 1))

            // With multiple properties, opening an operational page does not silently pick one.
            host.footer.selectedItemId = R.id.pms_nav_expenses
            assertNull(pages.single().key)
            assertEquals(R.id.pms_nav_expenses, host.footer.selectedItemId)
            host.selectProperty("a")
            val finance = pages.last()
            assertEquals("a", finance.key)
            assertEquals(listOf("a"), propertyChanges)
            assertTrue(host.propertySelector.text.toString().contains("Kukoo's Nest"))
            assertSame(frame, chart.parent)
            assertSame(chart, frame.getChildAt(0))
            assertEquals(View.VISIBLE, ribbon.visibility)
            assertEquals(View.VISIBLE, host.footer.visibility)

            host.footer.selectedItemId = R.id.pms_nav_purchase
            assertEquals("Purchase", finance.section)
            assertEquals(2, pages.size)
            finance.blocked = true
            host.footer.selectedItemId = R.id.pms_nav_manpower
            assertEquals(R.id.pms_nav_purchase, host.footer.selectedItemId)
            finance.completeSave()
            assertEquals(R.id.pms_nav_manpower, host.footer.selectedItemId)
            assertEquals("Manpower", finance.section)
            assertEquals(2, pages.size)

            // The global Menu opens the same Vendor workspace with Expense selected.
            host.openVendors()
            assertEquals(R.id.pms_nav_expenses, host.footer.selectedItemId)
            assertEquals("Vendors", finance.section)
            assertEquals(2, pages.size)

            // Changing scope must not detach a page while a stock draft is saving.
            finance.blocked = true
            host.selectProperty("b")
            assertEquals("a", host.selectedPropertyKey)
            finance.completeSave()
            assertEquals("b", host.selectedPropertyKey)
            assertEquals("b", pages.last().key)
            assertEquals("Vendors", pages.last().section)
            assertEquals(listOf("a", "b"), propertyChanges)

            // Reports now opens Finance directly in the existing workspace.
            host.footer.selectedItemId = R.id.pms_nav_reports
            assertEquals("Business health", pages.last().section)
            assertEquals("b", pages.last().key)
            assertEquals(R.id.pms_nav_reports, host.footer.selectedItemId)
            assertFalse(descendants(frame).filterIsInstance<TextView>().any { it.text.toString() == "Reports" })
            // Original Booking Register report callbacks remain available from the universal Menu.
            for (index in 0..2) {
                host.openBookingReports()
                val picker = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog
                val list = picker.listView!!
                val item = list.adapter.getView(index, null, list)
                assertEquals(listOf("Revenue", "Occupancy", "Balance")[index], (item as TextView).text.toString())
                list.performItemClick(item, index, list.adapter.getItemId(index))
                picker.dismiss()
            }
            assertEquals(1, revenue)
            assertEquals(1, occupancy)
            assertEquals(1, balance)
            menu.performClick()
            assertEquals(1, menuClicks)
            activity.onBackPressedDispatcher.onBackPressed()
            assertEquals(R.id.pms_nav_bookings, host.footer.selectedItemId)
            assertSame(chart, frame.getChildAt(0))
            assertSame(root, frame.parent)
            assertEquals("b", host.selectedPropertyKey)
            assertEquals(View.VISIBLE, host.footer.visibility)

            // The global finance menu is accessible from Booking and reuses the selected workspace.
            host.openFinanceAction(PmsFinanceMenuAction.ACCOUNTING_RULES)
            val globalPage = pages.last()
            assertEquals("b", globalPage.key)
            assertEquals(listOf(PmsFinanceMenuAction.ACCOUNTING_RULES), globalPage.financeActions)
            val pageCount = pages.size
            PmsFinanceMenuAction.entries.drop(1).forEach(host::openFinanceAction)
            assertEquals(PmsFinanceMenuAction.entries.toList(), globalPage.financeActions)
            assertEquals(pageCount, pages.size)
            globalPage.blocked = true
            host.openFinanceAction(PmsFinanceMenuAction.REFRESH_ACCOUNTS)
            assertEquals(PmsFinanceMenuAction.entries.size, globalPage.financeActions.size)
            globalPage.completeSave()
            assertEquals(PmsFinanceMenuAction.REFRESH_ACCOUNTS, globalPage.financeActions.last())
            assertEquals(PmsFinanceMenuAction.entries.size + 1, globalPage.financeActions.size)
            host.footer.selectedItemId = R.id.pms_nav_bookings

            // Multi-property finance actions require an explicit property selection.
            host.selectProperty(null)
            val beforePrompt = pages.size
            host.openFinanceAction(PmsFinanceMenuAction.TAX_EVIDENCE)
            assertNull(host.selectedPropertyKey)
            assertEquals(beforePrompt, pages.size)
            val picker = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            assertTrue(picker.isShowing)
            picker.dismiss()
            assertEquals(R.id.pms_nav_bookings, host.footer.selectedItemId)

            // For a single-property organization, entering a financial tab visibly selects it.
            host.selectProperty(null)
            host.updateProperties(listOf(PmsPropertyChoice("a", "Kukoo's Nest")))
            host.openFinanceAction(PmsFinanceMenuAction.FIXED_COSTS)
            assertEquals(listOf(PmsFinanceMenuAction.FIXED_COSTS), pages.last().financeActions)
            assertEquals("a", host.selectedPropertyKey)
            assertEquals("a", pages.last().key)
            assertTrue(host.propertySelector.text.toString().contains("Kukoo's Nest"))
        }
    }
}
