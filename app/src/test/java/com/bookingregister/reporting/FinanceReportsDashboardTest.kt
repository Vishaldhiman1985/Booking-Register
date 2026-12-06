package com.bookingregister.reporting

import android.os.Bundle
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.bookingregister.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class FinanceReportsDashboardTest {
    class Host:AppCompatActivity() {
        override fun onCreate(savedInstanceState:Bundle?) {
            setTheme(R.style.Theme_BookingRegister)
            super.onCreate(savedInstanceState)
        }
    }
    private fun all(view:View):List<View> = listOf(view)+if(view is ViewGroup)(0 until view.childCount).flatMap{all(view.getChildAt(it))}else emptyList()

    @Test fun sixCardsAndTwelveCurvesUseOnePeriodWithoutOccupancyReports() {
        Robolectric.buildActivity(Host::class.java).setup().use { c ->
            val host=c.get()
            val root=LinearLayout(host).apply{orientation=LinearLayout.VERTICAL}
            host.setContentView(root)
            val sample=ReportingSample.make(YearMonth.of(2025,5))
            val selection=FinanceReportSelection()
            val screen=ReportingScreen(host,ReportingScreen.Snapshot(sample.days,sample.expenses,sample.properties,sample=true)).useSelection(selection)
            screen.renderInto(root)
            val titles=all(root).filterIsInstance<TextView>().map{it.text.toString()}
            val expected=listOf("Overall Business Health","Kitchen Business Health","Other Services",
                "Expenses made to earn ₹100 in room revenue","Overall Kitchen Expenses","Expenses made to earn ₹100 in the Kitchen")
            assertTrue(titles.containsAll(expected))
            assertFalse(titles.any{it.contains("occupied room",true)||it.contains("room night",true)})
            val firstHeading=titles.indexOf("Overall Business Health")
            assertEquals("Revenue",titles[firstHeading+1])
            assertEquals("Expense",titles[firstHeading+3])
            assertTrue(titles[firstHeading+5].startsWith("Profit/Loss"))
            val charts=all(root).filterIsInstance<FinanceLabelledPlot>()
            assertEquals(6,charts.size)
            for (chart in charts.take(3)) {
                val description=chart.contentDescription.toString()
                assertTrue(description.indexOf("Revenue")<description.indexOf("Expense"))
                assertTrue(description.indexOf("Expense")<description.indexOf("Profit/Loss"))
                assertTrue(chart.contentDescription.contains("Revenue"))
                assertTrue(chart.contentDescription.contains("Expense"))
                assertTrue(chart.contentDescription.contains("Profit/Loss"))
            }
            val annual=all(root).filterIsInstance<TextView>().first{it.text.toString()=="Annual"}
            annual.performClick()
            assertEquals(Grain.YEAR,selection.grain)
            val newCharts=all(root).filterIsInstance<FinanceLabelledPlot>()
            assertEquals(6,newCharts.size)
            assertTrue(newCharts.first().contentDescription.contains("Apr 2025:"))
            assertTrue(newCharts.first().contentDescription.contains("May 2025:"))
            val chart=newCharts.first()
            chart.measure(View.MeasureSpec.makeMeasureSpec(950,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(260,View.MeasureSpec.EXACTLY))
            chart.layout(0,0,950,260)
            val bitmap=Bitmap.createBitmap(950,260,Bitmap.Config.ARGB_8888)
            chart.draw(Canvas(bitmap))
            bitmap.recycle()
            all(root).filterIsInstance<TextView>().first{it.text.toString()=="Weekly"}.performClick()
            assertEquals(Grain.WEEK,selection.grain)
        }
    }
}
