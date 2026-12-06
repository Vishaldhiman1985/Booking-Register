package com.example.bookingregister.finance.pms

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.bookingregister.R
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PmsManpowerAccountsTest {
    class TestActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_BookingRegister)
            super.onCreate(savedInstanceState)
        }
    }

    private val month = YearMonth.of(2026, 11)
    private val date = month.atEndOfMonth()
    private val employee = PmsPerson("e", "Abhishek", "Manager", "Shared Operations",
        date.minusMonths(3), null, 1L, emptyList())
    private val salary = PmsCharge("salary", "SALARY", "e", employee.name, employee.department,
        "SALARY", month, date, 3_000_000, 1_000_000, 0, 0, 500_000)
    private val fixed = salary.copy(id = "fixed", kind = "FIXED")
    private val old = salary.copy(id = "old", period = month.minusMonths(1))
    private val exitBenefit = salary.copy(id = "exit", kind = "EXIT_BENEFIT", amount = 100_000, paid = 0, allocated = 0)
    private val advance = PmsAdvance("a", "e", employee.name, date.plusDays(2), 500_000, 300_000, "Cash")
    private val settled = advance.copy(id = "b", date = date.minusMonths(1), available = 0)
    private val reversed = advance.copy(id = "c", available = 500_000, reversedOn = date.plusDays(3))
    private val snapshot = PmsPeopleSnapshot(listOf(employee), emptyList(), listOf(salary, old, fixed, exitBenefit),
        listOf(advance, settled, reversed), emptyList(), emptyMap())

    @Test fun summariesUseIssuedSalaryForTheSelectedMonthAndLiveUnreversedAdvances() {
        assertEquals(PmsManpowerAccountSummary.Salaries(3_100_000, 1_000_000, 2_100_000),
            PmsManpowerAccountSummary.salaries(snapshot, month))
        assertEquals(PmsManpowerAccountSummary.Advances(1_000_000, 700_000, 300_000),
            PmsManpowerAccountSummary.advances(snapshot))
        assertEquals("Partly adjusted", PmsManpowerAccountSummary.advanceStatus(advance))
        assertEquals("Fully adjusted", PmsManpowerAccountSummary.advanceStatus(settled))
        assertEquals("Reversed", PmsManpowerAccountSummary.advanceStatus(reversed))
        assertEquals("Not yet adjusted", PmsManpowerAccountSummary.advanceStatus(advance.copy(available = advance.amount)))
    }

    @Test fun staffRowOpensStaffRatherThanEditAndAddStillWorks() {
        Robolectric.buildActivity(TestActivity::class.java).setup().use { controller ->
            val root = LinearLayout(controller.get())
            val events = mutableListOf<String>()
            PmsManpowerDirectory(controller.get(), snapshot.employees, true,
                onAdd = { events += "add" }, onOpen = { events += it.id }).render(root)
            assertFalse(root.texts().any { it.text.toString() == "Edit" })
            root.click("Abhishek")
            root.click("+ Staff")
            assertEquals(listOf("e", "add"), events)
            PmsManpowerDirectory(controller.get(), snapshot.employees, false,
                onAdd = { error("Read only") }, onOpen = { events += it.id }).render(root)
            assertFalse(root.texts().any { it.text.toString() == "+ Staff" })
            root.click("Abhishek")
            assertEquals(listOf("e", "add", "e"), events)
        }
    }

    @Test fun summaryTilesOpenTheTwoRegistersAndEmptySalaryDoesNotImplyIssuedBills() {
        Robolectric.buildActivity(TestActivity::class.java).setup().use { controller ->
            val events = mutableListOf<String>()
            val accounts = PmsManpowerAccounts(controller.get())
            val root = accounts.overview(snapshot, month, { events += "salary" }, { events += "advances" })
            assertTrue(root.texts().any { it.text.toString() == "Due on issued bills · Nov 2026" })
            assertTrue(root.texts().any { it.text.toString() == "Not yet adjusted · All dates" })
            root.click("Salary payments")
            root.click("Staff advances")
            assertEquals(listOf("salary", "advances"), events)
            val empty = accounts.overview(snapshot.copy(charges = emptyList()), month, {}, {})
            assertTrue(empty.texts().any { it.text.toString() == "No bills issued · Nov 2026" })
        }
    }

    @Test fun overviewCardsHaveVisibleMeasuredBoundsInsideTheManpowerScrollView() {
        Robolectric.buildActivity(TestActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            fun dp(n: Int) = (n * activity.resources.displayMetrics.density + .5f).toInt()
            val scroll = ScrollView(activity).apply { isFillViewport = true }
            val page = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(4), dp(14), dp(12))
            }
            val accounts = PmsManpowerAccounts(activity)
            val overview = accounts.overview(snapshot, month, {}, {})
            page.addView(overview)
            PmsManpowerDirectory(activity, snapshot.employees, true, {}, {}).render(
                LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }.also { page.addView(it) })
            scroll.addView(page)
            activity.setContentView(scroll)
            val width = dp(360)
            val height = dp(640)
            scroll.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            scroll.layout(0, 0, width, height)

            val titleViews = listOf("Salary payments", "Staff advances").map { title ->
                overview.texts().single { it.text.toString() == title }
            }
            titleViews.forEach { title ->
                assertTrue("Title must occupy visible space: ${title.text}", title.isShown && title.height > 0 && title.width > 0)
                val tile = generateSequence(title as View?) { it.parent as? View }.first { it.isClickable }
                assertTrue("Card must not collapse: ${title.text}", tile.height >= dp(112) && tile.width > 0)
            }
            assertTrue("Summary must have a nonzero height", overview.height >= dp(128))
            val salaryBounds = IntArray(2)
            val staffBounds = IntArray(2)
            titleViews[0].getLocationOnScreen(salaryBounds)
            page.texts().single { it.text.toString() == "Staff directory" }.getLocationOnScreen(staffBounds)
            assertTrue("Account cards must be above directory", salaryBounds[1] < staffBounds[1])
        }
    }

    @Test fun salaryPaymentsRetainBothPaymentAndStaffDrillDownAndRespectReadOnly() {
        Robolectric.buildActivity(TestActivity::class.java).setup().use { controller ->
            val parent = LinearLayout(controller.get())
            val accounts = PmsManpowerAccounts(controller.get())
            val events = mutableListOf<String>()
            val one = snapshot.copy(charges = listOf(salary, fixed, old))
            accounts.salaryPayments(parent, one, month, true,
                { events += it.toString() }, { charge, government -> events += "${charge.id}:$government" },
                { events += it.id })
            parent.click("Record payment")
            parent.click("Abhishek")
            parent.click("‹")
            assertEquals(listOf("salary:false", "salary", "2026-10"), events)
            parent.removeAllViews()
            accounts.salaryPayments(parent, one, month, false, {},
                { _, _ -> error("Read only") }, {})
            assertFalse(parent.texts().any { it.text.toString() == "Record payment" })
        }
    }

    @Test fun advanceHistoryShowsAllDatesAndReversalStatusWithoutMonthControls() {
        Robolectric.buildActivity(TestActivity::class.java).setup().use { controller ->
            val parent = LinearLayout(controller.get())
            val events = mutableListOf<String>()
            PmsManpowerAccounts(controller.get()).advances(parent, snapshot) { events += it.id }
            val texts = parent.texts().map { it.text.toString() }
            assertTrue("All dates · Current recorded balance" in texts)
            assertTrue("Reversed" in texts)
            assertTrue("Fully adjusted" in texts)
            assertTrue(texts.any { it.startsWith("Partly adjusted ·") })
            assertTrue(texts.any { it.startsWith("2 Dec 2026") })
            assertFalse("‹" in texts)
            val adjustment = parent.texts().first { it.text.toString().startsWith("Partly adjusted ·") }
            adjustment.clickAncestor()
            assertEquals(listOf("a"), events)
        }
    }

    private fun View.click(label: String) = texts().first { it.text.toString() == label }.clickAncestor()
    private fun View.clickAncestor() {
        val clickable = generateSequence(this as View?) { it.parent as? View }.first { it.isClickable }
        assertTrue(clickable.performClick())
    }

    private fun View.texts(): List<TextView> = when (this) {
        is TextView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).texts() }
        else -> emptyList()
    }
}
