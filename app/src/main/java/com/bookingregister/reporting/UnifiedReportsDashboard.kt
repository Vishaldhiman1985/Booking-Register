package com.bookingregister.reporting

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.TextViewCompat
import com.example.bookingregister.finance.dev.FinanceUi
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

internal class FinanceReportSelection(var grain: Grain = Grain.MONTH, var anchor: LocalDate? = null,
                                      var property: String? = null, var scrollY: Int = 0)

internal object FinanceReportFormat {
    private fun indian(value: BigDecimal): String {
        val plain = value.abs().stripTrailingZeros().toPlainString()
        val pieces = plain.split('.')
        val integer = pieces[0]
        val grouped = if (integer.length <= 3) integer else
            integer.dropLast(3).reversed().chunked(2).joinToString(",").reversed() + "," + integer.takeLast(3)
        return (if (value.signum() < 0) "−" else "") + "₹" + grouped +
            (if (pieces.size == 2) "." + pieces[1] else "")
    }
    fun money(paise: Long?): String = paise?.let { indian(BigDecimal.valueOf(it, 2)) } ?: "—"
    fun rupees(value: Double?): String = value?.takeIf { it.isFinite() }?.let {
        indian(BigDecimal.valueOf(it).setScale(2, RoundingMode.HALF_UP))
    } ?: "—"
    fun compact(value: Double): String {
        val n = abs(value)
        val (factor, suffix) = when {
            n >= 10000000 -> 10000000.0 to "Cr"
            n >= 100000 -> 100000.0 to "L"
            n >= 1000 -> 1000.0 to "K"
            else -> 1.0 to ""
        }
        val rounded = BigDecimal.valueOf(n / factor).setScale(if (suffix.isEmpty()) 2 else 1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        return (if (value < 0) "−" else "") + "₹" + rounded + suffix
    }
}

private val revenueColor = Color.rgb(16, 137, 77)
private val expenseColor = Color.rgb(210, 61, 70)
private val differenceColor = Color.rgb(46, 108, 204)
private val ink = Color.rgb(25, 39, 51)
private val muted = Color.rgb(94, 109, 120)
private val edge = Color.rgb(226, 231, 235)
private val gridColor = Color.rgb(235, 239, 241)

internal data class FinancePlotValue(val rupees: Double, val exact: String)
internal data class FinancePlotSeries(val label: String, val color: Int, val values: List<FinancePlotValue?>)

/** Read-only finance landing page. All six cards follow the same selected period. */
internal class UnifiedReportsDashboard(
    private val activity: Activity,
    private val snapshot: ReportingScreen.Snapshot,
    private val selection: FinanceReportSelection
) {
    private val model = FinanceReportMetrics(snapshot)
    private val verified = !model.recordedBasis
    private val profitLabel = if (verified) "Profit/Loss" else "Profit/Loss*"
    private var root: LinearLayout? = null
    private fun dp(n: Int) = (n * activity.resources.displayMetrics.density + .5f).toInt()
    private fun col() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun text(value: String, size: Float=14f, bold: Boolean=false, color: Int=ink) = TextView(activity).apply {
        this.text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(2), 0, dp(2))
    }
    private fun shape(fill: Int, stroke: Int=fill, radius: Int=14) = GradientDrawable().apply {
        setColor(fill); setStroke(dp(1),stroke); cornerRadius=dp(radius).toFloat()
    }
    private fun card() = col().apply {
        background=shape(Color.WHITE,edge); setPadding(dp(12),dp(12),dp(12),dp(10))
    }
    private fun add(parent: LinearLayout, view: View, margin: Int=10) {
        parent.addView(view,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(margin) })
    }
    private fun button(value: String, selected: Boolean=false, enabled: Boolean=true, action: () -> Unit) =
        text(value,14f,true,if(selected)Color.WHITE else if(enabled)FinanceUi.green else muted).apply {
            gravity=Gravity.CENTER; minHeight=dp(44)
            background=shape(if(selected)FinanceUi.green else FinanceUi.mint, radius=9)
            isEnabled=enabled; isFocusable=enabled; alpha=if(enabled)1f else .45f
            setOnClickListener { action() }
        }
    private fun moneyValue(value: Long?) = value?.let { FinancePlotValue(it/100.0,FinanceReportFormat.money(it)) }
    private fun ratioValue(value: Double?) = value?.takeIf { it.isFinite() }?.let { FinancePlotValue(it,FinanceReportFormat.rupees(it)) }
    private fun dateLabel(date: LocalDate, grain: Grain) =
        date.format(DateTimeFormatter.ofPattern(if(grain==Grain.YEAR)"MMM" else "d MMM", Locale.ENGLISH))
    private fun rangeLabel(range: DashboardRange, grain: Grain) = when(grain) {
        Grain.YEAR -> "FY ${range.start.year}–${(range.start.year+1).toString().takeLast(2)}"
        Grain.MONTH -> range.start.format(DateTimeFormatter.ofPattern("MMMM yyyy",Locale.ENGLISH))
        else -> "${dateLabel(range.start,grain)} – ${dateLabel(range.start.plusDays(6),grain)} ${range.start.plusDays(6).year}"
    }
    private fun change(grain: Grain, anchor: LocalDate) {
        selection.grain = grain
        selection.anchor = anchor.coerceAtMost(model.asOf)
        selection.scrollY=0
        root?.let(::renderInto)
    }

    fun renderInto(container: LinearLayout) {
        root=container
        val anchor=(selection.anchor ?: model.asOf).coerceAtMost(model.asOf)
        val grain=selection.grain
        val property=if(snapshot.fixedPropertyScope)snapshot.initialProperty else selection.property
        val result=model.period(anchor,grain,property)
        val range=result.range
        container.removeAllViews()
        container.orientation=LinearLayout.VERTICAL
        container.setBackgroundColor(Color.WHITE)
        val top=col()
        top.addView(row().apply {
            listOf(Grain.YEAR to "Annual",Grain.MONTH to "Monthly",Grain.WEEK to "Weekly").forEachIndexed { i,(g,label) ->
                addView(button(label,g==grain){change(g,anchor)},LinearLayout.LayoutParams(0,-2,1f).apply { if(i>0)marginStart=dp(6) })
            }
        })
        top.addView(row().apply {
            val previous=range.previousOrNext(grain,-1)
            val next=range.previousOrNext(grain,1)
            val canPrevious=range.start>dashboardRange(model.first,grain,model.asOf).start
            addView(button("‹",enabled=canPrevious){change(grain,previous)},LinearLayout.LayoutParams(dp(44),-2))
            addView(text(rangeLabel(range,grain),17f,true).apply { gravity=Gravity.CENTER },
                LinearLayout.LayoutParams(0,-2,1f))
            addView(button("›",enabled=next<=model.asOf){change(grain,next)},LinearLayout.LayoutParams(dp(44),-2))
        },LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(7); bottomMargin=dp(6) })
        if(!snapshot.fixedPropertyScope && model.propertyNames.size>1) {
            val names=listOf(null to "All sample properties")+model.propertyNames.map { it.key to it.value }
            val chosen=names.indexOfFirst { it.first==selection.property }.coerceAtLeast(0)
            top.addView(Spinner(activity).apply {
                adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,names.map {it.second})
                setSelection(chosen)
                onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                    override fun onNothingSelected(parent:AdapterView<*>?) = Unit
                    override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) {
                        if(position!=chosen && isAttachedToWindow) { selection.property=names[position].first;selection.scrollY=0;renderInto(container) }
                    }
                }
            })
        }
        if(snapshot.sample) top.addView(text("SAMPLE DATA · Not your hotel records",12f,true,FinanceUi.green))
        if(model.recordedBasis) top.addView(text("*Recorded estimate: revenue less recorded bills (not final profit). Shared costs and lease are included overall; departmental costs are directly assigned. — means unavailable.",11f,false,muted))
        if(range.end==model.asOf)top.addView(text("Through ${model.asOf.format(DateTimeFormatter.ofPattern("d MMM yyyy",Locale.ENGLISH))}",11f,false,muted))
        container.addView(top,LinearLayout.LayoutParams(-1,-2))

        val body=col().apply { setPadding(0,dp(4),0,dp(12)) }
        val scroll=ScrollView(activity).apply { isFillViewport=true; addView(body); clipToPadding=false }
        container.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val labels=result.points.map { dateLabel(it.date,grain) }
        val total=result.totals
        fun health(title:String,summary:FinanceHealth,select:(FinanceReportTotals)->FinanceHealth) {
            val values=result.points.map { select(it.totals) }
            add(body,card().apply {
                addView(text(title,17f,true))
                addView(row().apply {
                    val tiles=listOf(Triple(profitLabel,summary.difference,if((summary.difference?:0)<0)expenseColor else revenueColor),
                        Triple("Revenue",summary.revenue,revenueColor), Triple("Expenses",summary.expense,expenseColor))
                    tiles.forEach { (label,amount,color) ->
                        addView(col().apply {
                            addView(text(label,11f,true,muted).apply { gravity=Gravity.CENTER })
                            addView(text(FinanceReportFormat.money(amount),17f,true,color).apply {
                                gravity=Gravity.CENTER; maxLines=1
                                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this,10,17,1,android.util.TypedValue.COMPLEX_UNIT_SP)
                            },LinearLayout.LayoutParams(-1,dp(34)))
                        },LinearLayout.LayoutParams(0,-2,1f))
                    }
                })
                plot(this,labels,listOf(FinancePlotSeries("Revenue",revenueColor,values.map { moneyValue(it.revenue) }),
                    FinancePlotSeries("Expenses",expenseColor,values.map { moneyValue(it.expense) }),
                    FinancePlotSeries(profitLabel,differenceColor,values.map { moneyValue(it.difference) })))
            })
        }
        health("Overall Business Health",total.overall){it.overall}
        health("Kitchen Business Health",total.kitchen){it.kitchen}
        health("Other Services",total.services){it.services}
        add(body,text("Operational Expenses",19f,true),5)
        add(body,card().apply {
            addView(text("Expenses made to earn ₹100 in room revenue",16f,true))
            addView(text(FinanceReportFormat.rupees(total.roomOperations.per100),25f,true,expenseColor))
            plot(this,labels,listOf(FinancePlotSeries("Room expense per ₹100",expenseColor,result.points.map { ratioValue(it.totals.roomOperations.per100) })))
            addView(text("Direct room operations only · Excludes kitchen, services, lease and shared costs.",11f,false,muted))
        })
        add(body,text("Kitchen Expenses",19f,true),5)
        add(body,card().apply {
            addView(text("Overall Kitchen Expenses",16f,true))
            addView(text(FinanceReportFormat.money(total.kitchen.expense),25f,true,expenseColor))
            plot(this,labels,listOf(FinancePlotSeries("Kitchen expenses",expenseColor,result.points.map { moneyValue(it.totals.kitchen.expense) })))
        })
        add(body,card().apply {
            addView(text("Expenses made to earn ₹100 in the Kitchen",16f,true))
            addView(text(FinanceReportFormat.rupees(total.kitchen.per100),25f,true,expenseColor))
            plot(this,labels,listOf(FinancePlotSeries("Kitchen expense per ₹100",expenseColor,result.points.map { ratioValue(it.totals.kitchen.per100) })))
        },0)
        if(model.recordedBasis) add(body,text("Posted bill dates · Zero means no recorded bills during a covered period. Not a statement of stock consumption or accrued costs.",11f,false,muted),0)
        val restore=selection.scrollY
        scroll.post { scroll.scrollTo(0,restore) }
        scroll.setOnScrollChangeListener { _,_,y,_,_ -> selection.scrollY=y }
    }

    private fun plot(parent: LinearLayout, labels: List<String>, series: List<FinancePlotSeries>) {
        val chart=FinanceLabelledPlot(activity,labels,series)
        val holder=HorizontalScrollView(activity).apply {
            isFillViewport=true; isHorizontalScrollBarEnabled=true
            addView(chart,android.widget.FrameLayout.LayoutParams(dp(max(290,70*labels.size+60)),dp(206)))
        }
        parent.addView(holder,LinearLayout.LayoutParams(-1,dp(218)))
        if(series.size>1)parent.addView(row().apply {
            series.forEach { s ->
                addView(text("● ${s.label}",11f,true,s.color).apply { gravity=Gravity.CENTER },
                    LinearLayout.LayoutParams(0,-2,1f))
            }
        })
    }
}

/** Same line/point presentation as Booking Register, with positive/negative scale, all
 * point labels and scrollable dates. Labels are shifted vertically to avoid collisions. */
internal class FinanceLabelledPlot(private val activity:Activity, private val labels:List<String>,
                                   private val series:List<FinancePlotSeries>):View(activity) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private fun dp(n:Int)=(n*resources.displayMetrics.density+.5f).toInt()
    private fun sp(n:Float)=n*resources.displayMetrics.scaledDensity
    private var picked=0
    init {
        isClickable=true; isFocusable=true
        contentDescription=labels.indices.joinToString("; "){i ->
            labels[i]+": "+series.joinToString(", "){s -> s.label+" "+(s.values[i]?.exact ?: "unavailable")}
        }
    }
    private fun x(i:Int)=if(labels.size<=1)width/2f else dp(47)+(width-dp(94))*(i.toFloat()/(labels.size-1))
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        if(labels.isEmpty())return
        val values=series.flatMap { it.values }.filterNotNull().map{it.rupees}
        val left=dp(16).toFloat(); val right=width-dp(16).toFloat()
        val top=dp(25).toFloat(); val bottom=height-dp(38).toFloat()
        if(bottom<=top||right<=left)return
        val min= minOf(0.0,values.minOrNull() ?: 0.0)
        val max= maxOf(1.0,values.maxOrNull() ?: 1.0)
        val padding=(max-min)*0.10
        val low=if(min<0)min-padding else 0.0
        val high=max+padding
        fun y(v:Double)=bottom-((v-low)/(high-low)*(bottom-top)).toFloat()
        paint.style=Paint.Style.FILL; paint.strokeWidth=dp(1).toFloat(); paint.color=gridColor
        for (i in 0..3) {
            val line=top+(bottom-top)*i/3
            canvas.drawLine(left,line,right,line,paint)
        }
        paint.color=muted;paint.pathEffect=DashPathEffect(floatArrayOf(dp(4).toFloat(),dp(3).toFloat()),0f)
        canvas.drawLine(left,y(0.0),right,y(0.0),paint);paint.pathEffect=null
        paint.textSize=sp(10f);paint.textAlign=Paint.Align.LEFT
        canvas.drawText("0",left,y(0.0)-dp(3),paint)
        series.forEach { s ->
            paint.color=s.color;paint.strokeWidth=dp(2).toFloat();paint.strokeJoin=Paint.Join.ROUND;paint.strokeCap=Paint.Cap.ROUND
            val path=Path();var connected=false
            s.values.forEachIndexed { i,v ->
                if(v==null)connected=false else {
                    if(connected)path.lineTo(x(i),y(v.rupees))else path.moveTo(x(i),y(v.rupees))
                    connected=true
                }
            }
            paint.style=Paint.Style.STROKE;canvas.drawPath(path,paint);paint.style=Paint.Style.FILL
            s.values.forEachIndexed { i,v -> if(v!=null)canvas.drawCircle(x(i),y(v.rupees),dp(3).toFloat(),paint) }
        }
        // At each date, preserve all numerical labels even if the lines coincide.
        paint.textSize=sp(11f);paint.textAlign=Paint.Align.CENTER;paint.typeface=Typeface.DEFAULT_BOLD
        val lineHeight=sp(13f).coerceAtLeast(dp(14).toFloat())
        labels.indices.forEach { i ->
            val ordered=series.mapNotNull { s -> s.values[i]?.let{Triple(s.color,it,y(it.rupees))} }.sortedBy { it.third }
            var baselines=mutableListOf<Float>()
            ordered.forEach { (_,_,pointY) -> baselines.add(maxOf(pointY-dp(7), (baselines.lastOrNull()?.plus(lineHeight) ?: dp(13).toFloat()))) }
            val endLimit=bottom+dp(12)
            if(baselines.isNotEmpty() && baselines.last()>endLimit) {
                val delta=baselines.last()-endLimit
                baselines=baselines.map{it-delta}.toMutableList()
            }
            ordered.forEachIndexed { index,(color,v,pointY) ->
                val label=FinanceReportFormat.compact(v.rupees)
                val baseline=baselines[index]
                val tx=x(i).coerceIn(paint.measureText(label)/2+dp(2),width-paint.measureText(label)/2-dp(2))
                if(abs(baseline-(pointY-dp(7)))>dp(5)) {
                    paint.color=color;paint.alpha=100;paint.strokeWidth=dp(1).toFloat()
                    canvas.drawLine(x(i),pointY,tx,baseline-dp(3),paint);paint.alpha=255
                }
                paint.color=Color.WHITE;paint.style=Paint.Style.STROKE;paint.strokeWidth=dp(3).toFloat()
                canvas.drawText(label,tx,baseline,paint)
                paint.style=Paint.Style.FILL;paint.color=color;canvas.drawText(label,tx,baseline,paint)
            }
            if(ordered.isEmpty()){
                paint.color=muted;canvas.drawText("—",x(i),(top+bottom)/2,paint)
            }
            paint.color=muted;paint.typeface=Typeface.DEFAULT;paint.textSize=sp(10f)
            canvas.drawText(labels[i],x(i),height-dp(8).toFloat(),paint)
            paint.typeface=Typeface.DEFAULT_BOLD;paint.textSize=sp(11f)
        }
        paint.typeface=Typeface.DEFAULT
    }

    override fun onTouchEvent(event:MotionEvent):Boolean {
        if(event.action==MotionEvent.ACTION_UP&&labels.isNotEmpty()) {
            picked=labels.indices.minByOrNull { abs(x(it)-event.x) } ?: 0
            performClick()
        }
        return true
    }
    override fun performClick():Boolean {
        super.performClick()
        if(labels.isEmpty())return false
        AlertDialog.Builder(activity).setTitle(labels[picked]).setMessage(series.joinToString("\n"){s ->
            "${s.label}: ${s.values[picked]?.exact ?: "Unavailable"}"
        }).setPositiveButton("Close",null).show()
        return true
    }
}
