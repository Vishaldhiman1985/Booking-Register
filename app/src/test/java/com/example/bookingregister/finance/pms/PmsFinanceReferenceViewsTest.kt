package com.example.bookingregister.finance.pms

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.bookingregister.R
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PmsFinanceReferenceViewsTest {
    class TestActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.Theme_BookingRegister)
            super.onCreate(savedInstanceState)
        }
    }

    @Test fun expenseSummaryConnectsTheOriginalTilesToSeparateActions() {
        Robolectric.buildActivity(TestActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val opened = mutableListOf<String>()
            val summary = PmsExpenseSummary(activity).render(
                "Dec 2026", PmsExpenseSummary.Amounts(1_500L, 300L, 900L, 300L, 200L),
                PmsExpenseSummary.Advances(LocalDate.of(2026, 12, 3), 500L, 300L),
                pending = 2, onDues = { opened += "dues" }, onPending = { opened += "pending" },
                onAdvances = { opened += "advances" }
            )
            assertEquals("₹14", summary.label("Dues  ›").parent.let { it as View }
                .texts().last().text.toString())
            listOf("Dues  ›", "Pending Quantities", "Advance paid").forEach { title ->
                val label = summary.label(title)
                val target = generateSequence(label as View?) { it.parent as? View }.first { it.isClickable }
                assertTrue(target.performClick())
            }
            assertEquals(listOf("dues", "pending", "advances"), opened)
        }
    }

    @Test fun monthAndFinancialYearControlsDispatchTheReferencePeriod() {
        Robolectric.buildActivity(TestActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val container = LinearLayout(activity)
            val start = LocalDate.of(2026, 12, 1)
            val selection = PmsExpensePeriodPicker.Selection("Month", YearMonth.from(start), 2026, start, start.plusDays(2))
            val updates = mutableListOf<PmsExpensePeriodPicker.Selection>()
            PmsExpensePeriodPicker(activity) {}.render(container, selection) { updates += it }
            assertEquals("Dec 2026", container.label("Dec 2026").text.toString())
            container.label("‹").performClick()
            container.label("Y").performClick()
            assertEquals(YearMonth.of(2026, 11), updates.first().month)
            assertEquals("FY", updates.last().mode)
        }
    }

    private fun View.label(text: String) = texts().single { it.text.toString() == text }

    private fun View.texts(): List<TextView> = when (this) {
        is TextView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).texts() }
        else -> emptyList()
    }
}
