package com.example.bookingregister.finance.dev

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * FINANCE DEV REPORTS FOUNDATION: read-only projections of the existing payable ledger.
 * Bills are liabilities, NOT verified P&L costs or cash outflows. Inventory purchases
 * are not assumed to be consumption. No PMS or occupancy import occurs here.
 * This view never synchronizes, posts, updates, or migrates financial records.
 */
internal class FinancePerformanceReportsScreen(private val activity: AppCompatActivity) {
    private enum class Period { WEEKLY, MONTHLY, ANNUAL }
    private data class BillRow(val date: LocalDate, val amount: Long, val settled: Long,
                               val category: String, val department: String, val source: String)
    private val ink = Color.rgb(24, 43, 58)
    private val muted = Color.rgb(101, 112, 123)
    private val green = Color.rgb(7, 111, 75)
    private val blue = Color.rgb(30, 105, 184)
    private val amber = Color.rgb(150, 92, 26)
    private val edge = Color.rgb(224, 232, 233)
    private val colors = intArrayOf(Color.rgb(24, 125, 108), Color.rgb(53, 114, 186),
        Color.rgb(201, 143, 59), Color.rgb(134, 96, 180),
        Color.rgb(226, 104, 92), Color.rgb(88, 146, 160), Color.rgb(130, 139, 148))
    private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    private fun dp(n: Int) = (activity.resources.displayMetrics.density * n + .5f).toInt()
    private fun col() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun gap(n: Int) = View(activity).apply { layoutParams = LinearLayout.LayoutParams(1, dp(n)) }
    private fun txt(value: String, size: Float = 13f, color: Int = ink, bold: Boolean = false): TextView =
        TextView(activity).apply { text = value; textSize = size; setTextColor(color)
            if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
        }
    private fun money(paise: Long): String = "\u20B9" + NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN"))
        .apply { minimumFractionDigits = 0; maximumFractionDigits = 2 }
        .format(BigDecimal.valueOf(paise, 2))
    private fun sum(rows: Iterable<Long>): Long = rows.fold(0L) { acc, n -> Math.addExact(acc, n) }
    private fun panel(): LinearLayout = col().apply {
        background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(14).toFloat();setStroke(dp(1), edge) }
        setPadding(dp(12), dp(13), dp(12), dp(13))
    }
    private fun action(title: String, onClick: () -> Unit): Button = Button(activity).apply {
        text = title; textSize = 12f; isAllCaps = false; minHeight = dp(45); setOnClickListener { onClick() }
    }
    private fun barText(title: String, amount: String, color: Int = ink) = col().apply {
        addView(txt(title, 11f, muted)); addView(txt(amount, 18f, color, true))
    }
    private fun statusLine(title: String, detail: String) = row().apply {
        setPadding(0, dp(5), 0, dp(5))
        addView(txt(title, 12f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        addView(txt(detail, 12f, muted), LinearLayout.LayoutParams(-2, -2))
    }
    private fun start(day: LocalDate, period: Period): LocalDate = when (period) {
        Period.WEEKLY -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        Period.MONTHLY -> day.withDayOfMonth(1)
        Period.ANNUAL -> LocalDate.of(if (day.monthValue >= 4) day.year else day.year - 1, 4, 1)
    }
    private fun next(day: LocalDate, period: Period, steps: Long): LocalDate = when (period) {
        Period.WEEKLY -> day.plusWeeks(steps)
        Period.MONTHLY -> day.plusMonths(steps)
        Period.ANNUAL -> day.plusYears(steps)
    }
    private fun end(start: LocalDate, period: Period): LocalDate = next(start, period, 1).minusDays(1)
    private fun label(start: LocalDate, period: Period): String = when (period) {
        Period.WEEKLY -> "${start.format(dateFormat)} - ${end(start, period).format(dateFormat)}"
        Period.MONTHLY -> YearMonth.from(start).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))
        Period.ANNUAL -> "FY ${start.year}-${(start.year + 1).toString().takeLast(2)} (Apr-Mar)"
    }
    private fun shortLabel(start: LocalDate, period: Period): String = when (period) {
        Period.WEEKLY -> start.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
        Period.MONTHLY -> start.format(DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH))
        Period.ANNUAL -> "FY${(start.year + 1).toString().takeLast(2)}"
    }
    private fun inWindow(b: BillRow, first: LocalDate, last: LocalDate): Boolean =
        !b.date.isBefore(first) && !b.date.isAfter(last) && !b.date.isAfter(LocalDate.now())

    private fun load(drafts: List<FinanceDemoDraftBill>): List<BillRow> {
        val manual = drafts.associateBy { "manual:${it.draftId}" }
        val catalog = FinanceExpenseCatalogLoader.load(activity)
        return FinanceActivityStore(activity).use { ledger ->
            ledger.bills().map { bill ->
                val draft = manual[bill.id]
                val cat = when (bill.source) {
                    "MANUAL" -> draft?.expenseTypeCode?.let { catalog.findType(it)?.first?.name }
                        ?: draft?.category?.takeIf { it.isNotBlank() } ?: "Needs classification"
                    "PO" -> "Purchase orders (inventory, not consumption)"
                    "PAYROLL" -> "Payroll and benefits"
                    "FIXED" -> "Recurring and fixed bills"
                    else -> "Other / needs classification"
                }
                BillRow(LocalDate.parse(bill.date), bill.amount, bill.paid,
                    cat, bill.department, bill.source)
            }
        }
    }

    private inner class LineChart(private val points: List<Long>) : View(activity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (points.isEmpty()) return
            val left = dp(12).toFloat();val right = width - dp(12).toFloat()
            val top = dp(16).toFloat();val bottom = height - dp(16).toFloat()
            paint.style = Paint.Style.STROKE;paint.strokeWidth = dp(1).toFloat();paint.color = edge
            repeat(4) { i ->
                val y = top + (bottom - top) * i / 3f
                canvas.drawLine(left, y, right, y, paint)
            }
            val highest = points.maxOrNull()?.coerceAtLeast(1L) ?: 1L
            val widthStep = if (points.size > 1) (right-left)/(points.size-1) else 0f
            val path = Path()
            points.forEachIndexed { i, value ->
                val x=left+i*widthStep
                val y=bottom-(bottom-top)*value.toFloat()/highest.toFloat()
                if(i==0)path.moveTo(x,y) else path.lineTo(x,y)
            }
            paint.color=blue;paint.strokeWidth=dp(3).toFloat();paint.style=Paint.Style.STROKE
            canvas.drawPath(path,paint)
            paint.style=Paint.Style.FILL
            points.forEachIndexed { i, value ->
                val x=left+i*widthStep;val y=bottom-(bottom-top)*value.toFloat()/highest.toFloat()
                canvas.drawCircle(x,y,dp(4).toFloat(),paint)
            }
        }
    }
    private inner class Donut(private val values: List<Long>) : View(activity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val size = minOf(width,height).toFloat()-dp(32)
            if (size<=0f)return
            val rect = RectF((width-size)/2,(height-size)/2,(width+size)/2,(height+size)/2)
            paint.style=Paint.Style.STROKE; paint.strokeWidth=dp(24).toFloat()
            val total = values.fold(0.0){a,v->a+v.toDouble()}
            paint.color=edge;canvas.drawArc(rect,-90f,360f,false,paint)
            if(total<=0) return
            var angle=-90f
            values.forEachIndexed { i,value ->
                val sweep=(360.0*value.toDouble()/total).toFloat()
                paint.color=colors[i%colors.size]
                canvas.drawArc(rect,angle,sweep,false,paint)
                angle+=sweep
            }
            paint.style=Paint.Style.FILL
        }
    }

    fun show(drafts: List<FinanceDemoDraftBill>) {
        val rows = try { load(drafts) } catch (e: Exception) {
            AlertDialog.Builder(activity).setTitle("Performance reports")
                .setMessage("Unable to read finance ledger: ${e.message ?: "Review the current register"}")
                .setPositiveButton("Close",null).show()
            return
        }
        var period=Period.MONTHLY
        var anchor=LocalDate.now()
        val root=col().apply { setPadding(dp(12),dp(10),dp(12),dp(16)) }
        val scroll=ScrollView(activity).apply { addView(root) }
        fun redraw() {
            root.removeAllViews()
            root.addView(txt("PROPERTY PERFORMANCE",19f,ink,true))
            root.addView(txt("Finance DEV | Read-only reporting foundation",11f,muted))
            root.addView(gap(10))
            val options=row()
            Period.entries.forEach { option ->
                val btn=action(option.name.lowercase().replaceFirstChar { it.uppercase() }) {
                    period=option;anchor=LocalDate.now();redraw()
                }
                btn.isEnabled=option!=period
                options.addView(btn,LinearLayout.LayoutParams(0,dp(46),1f))
            }
            root.addView(options)
            root.addView(gap(8))
            val first=start(anchor,period)
            val last=end(first,period)
            val nav=row()
            nav.addView(action("Prev") {anchor=next(first,period,-1);redraw()},LinearLayout.LayoutParams(dp(86),dp(44)))
            nav.addView(txt(label(first,period),13f,ink,true).apply {gravity=Gravity.CENTER},LinearLayout.LayoutParams(0,-2,1f))
            nav.addView(action("Next") {anchor=next(first,period,1);redraw()}.apply {
                isEnabled=next(first,period,1)<=LocalDate.now()
            },LinearLayout.LayoutParams(dp(86),dp(44)))
            root.addView(nav)
            root.addView(gap(8))
            val selected=rows.filter { inWindow(it,first,last) }
            val total=sum(selected.map{it.amount})
            val paid=sum(selected.map{it.settled})
            val due=total-paid
            root.addView(panel().apply {
                addView(txt("RECORDED PAYABLE BILLS",11f,muted,true))
                addView(txt(money(total),25f,ink,true))
                addView(gap(8))
                val metrics=row()
                metrics.addView(barText("Settled to date",money(paid),green),LinearLayout.LayoutParams(0,-2,1f))
                metrics.addView(barText("Still due",money(due),if(due>0)amber else green),LinearLayout.LayoutParams(0,-2,1f))
                addView(metrics)
                addView(gap(6))
                addView(txt("${selected.size} bills dated within this period. Settlement is current as of today, not cash paid during this period.",11f,muted))
            })
            root.addView(gap(10))
            root.addView(panel().apply {
                addView(txt("COMPARISON CURVE | RECORDED BILLS",15f,ink,true))
                addView(txt("Six comparable calendar periods; current period may be incomplete.",11f,muted))
                addView(gap(8))
                val starts=(5 downTo 0).map { next(first,period,-it.toLong()) }
                val totals=starts.map { s -> sum(rows.filter { inWindow(it,s,end(s,period)) }.map { it.amount }) }
                addView(LineChart(totals),LinearLayout.LayoutParams(-1,dp(170)))
                val labels=row()
                starts.forEachIndexed { i,s ->
                    labels.addView(txt(shortLabel(s,period),9f,muted).apply {gravity=Gravity.CENTER},
                        LinearLayout.LayoutParams(0,-2,1f))
                }
                addView(labels)
                addView(gap(8))
                addView(txt("PERIOD BARS",11f,muted,true))
                val largest=(totals.maxOrNull() ?: 0L).coerceAtLeast(1L)
                starts.forEachIndexed { i, periodStart ->
                    val labelRow=row()
                    labelRow.addView(txt(shortLabel(periodStart,period),11f,muted),LinearLayout.LayoutParams(0,-2,1f))
                    labelRow.addView(txt(money(totals[i]),11f,ink,true))
                    addView(labelRow)
                    val track=row().apply { setBackgroundColor(Color.rgb(243,246,248)) }
                    val fraction=(totals[i].toDouble()/largest.toDouble()).toFloat().coerceIn(0f,1f)
                    track.addView(View(activity).apply { setBackgroundColor(if (i==5) green else blue) },
                        LinearLayout.LayoutParams(0,dp(8),fraction.coerceAtLeast(.001f)))
                    track.addView(View(activity),LinearLayout.LayoutParams(0,dp(8),(1f-fraction).coerceAtLeast(.001f)))
                    addView(track)
                    addView(gap(6))
                }
                addView(txt("Latest period: ${money(totals.last())}",12f,blue,true))
            })
            root.addView(gap(10))
            root.addView(panel().apply {
                addView(txt("BILLS BY CATEGORY",15f,ink,true))
                addView(txt("Invoice value, not cash spent or stock consumed.",11f,muted))
                val groups=selected.groupBy { it.category }.mapValues { (_,items) -> sum(items.map {it.amount}) }
                    .entries.sortedByDescending {it.value}
                if(groups.isEmpty()) {
                    addView(gap(12));addView(txt("No recorded bills in this period.",13f,muted))
                } else {
                    val displayed= if(groups.size<=7) groups.map {it.key to it.value}
                        else groups.take(6).map {it.key to it.value} +
                            listOf("Other categories" to sum(groups.drop(6).map{it.value}))
                    addView(Donut(displayed.map{it.second}),LinearLayout.LayoutParams(-1,dp(190)))
                    displayed.forEachIndexed { i, (name,amount) ->
                        val line=row().apply{setPadding(0,dp(4),0,dp(4))}
                        line.addView(txt("●",16f,colors[i%colors.size]),LinearLayout.LayoutParams(dp(22),-2))
                        line.addView(txt(name,11f,ink),LinearLayout.LayoutParams(0,-2,1f))
                        line.addView(txt(money(amount),11f,ink,true))
                        addView(line)
                    }
                }
            })
            root.addView(gap(10))
            val kitchen=selected.filter {
                val d=it.department.lowercase(Locale.ROOT)
                d.contains("kitchen") || d.contains("food") || d.contains("f&b")
            }
            root.addView(panel().apply {
                addView(txt("KITCHEN | EXPENSE RECORDS",15f,ink,true))
                addView(txt("Kitchen-department bills in period: ${money(sum(kitchen.map{it.amount}))}",14f,blue,true))
                addView(txt("Purchase invoices are not ingredient consumption. Departmental revenue, approved closing stock, transfers and cost allocations are needed for kitchen profit.",11f,muted))
                addView(gap(5))
                addView(statusLine("Kitchen profit / loss", "Not yet verified"))
            })
            root.addView(gap(10))
            root.addView(panel().apply {
                addView(txt("PROPERTY P&L | REPORTING READINESS",15f,ink,true))
                addView(statusLine("Rooms and F&B revenue", "PMS import pending"))
                addView(statusLine("Inventory consumption cost", "Valuation required"))
                addView(statusLine("GOP / lease-adjusted result", "Not yet calculable"))
                addView(statusLine("Electricity vs occupancy", "Occupancy pending"))
                addView(txt("USALI-aligned reporting structure planned. These bill charts are NOT a profit and loss statement or a tax return.",11f,amber))
            })
            root.addView(gap(6))
            root.addView(txt("Source: local Finance DEV payable ledger only. No PMS, cash, invoice, inventory or accounting data is changed by this report.",11f,muted))
        }
        // Local function is recursive via button listeners, so define one stable callback.
        redraw()
        AlertDialog.Builder(activity).setTitle("Performance Dashboard · Preview")
            .setView(scroll).setPositiveButton("Close",null).show()
    }
}
