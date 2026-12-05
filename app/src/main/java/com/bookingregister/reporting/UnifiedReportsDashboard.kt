package com.bookingregister.reporting

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private object DashboardPalette {
    val teal=Color.parseColor("#278C83")
    val deep=Color.parseColor("#16847A")
    val amber=Color.parseColor("#DFAD60")
    val darkAmber=Color.parseColor("#C58443")
    val blue=Color.parseColor("#7795C4")
    val blue2=Color.parseColor("#628FC7")
    val excess=Color.parseColor("#D36459")
    val loss=Color.parseColor("#D35454")
    val purple=Color.parseColor("#A48CBD")
    val neutral=Color.parseColor("#B1BBC5")
    val benchmark=Color.parseColor("#8796A5")
    val contribution=Color.parseColor("#80B89C")
    val ink=Color.parseColor("#202B39")
    val muted=Color.parseColor("#596574")
    val edge=Color.parseColor("#E2E8EB")
    val background=Color.parseColor("#F5F7F8")
    val pale=Color.parseColor("#E8F4F0")
    val colors=listOf(teal,amber,blue,purple,contribution,neutral,blue2)
}

/** Finance-only, scrollable dashboard; no writes, no new transaction model. */
internal class UnifiedReportsDashboard(
    private val activity:Activity,private val snapshot:ReportingScreen.Snapshot,
    private val investigate:(String?,YearMonth,Grain,Boolean)->Unit
) {
    private val p=DashboardPalette
    private val model=UnifiedReportMetrics(snapshot)
    private val verified=snapshot.sample||snapshot.sourceVerified
    private val connected=snapshot.pms!=null
    private var grain=Grain.YEAR
    private var anchor=model.asOf
    private var property:String?=snapshot.initialProperty
    private var scrollY=0
    private var currentScroll:ScrollView?=null
    private var expandedBusiness=false
    private fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
    private fun money(n:Long?)=n?.let{"₹"+NumberFormat.getNumberInstance(Locale("en","IN")).apply{maximumFractionDigits=2}.format(java.math.BigDecimal.valueOf(it,2))}?:"—"
    private fun rupees(n:Double?)=n?.let{"₹"+NumberFormat.getNumberInstance(Locale("en","IN")).apply{maximumFractionDigits=2;minimumFractionDigits=0}.format(it)}?:"—"
    private fun count(n:Long?)=n?.let{NumberFormat.getIntegerInstance(Locale("en","IN")).format(it)}?:"—"
    private fun pct(n:Double?)=n?.let{String.format(Locale.ENGLISH,"%.1f%%",it)}?:"—"
    private fun shape(fill:Int=Color.WHITE,stroke:Int=p.edge,radius:Int=16)=GradientDrawable().apply{
        setColor(fill);cornerRadius=dp(radius).toFloat();setStroke(dp(1),stroke)
    }
    private fun col()=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun text(s:String,size:Float=14f,bold:Boolean=false,color:Int=p.ink)=TextView(activity).apply{
        this.text=s;textSize=size;setTextColor(color);if(bold)setTypeface(null,Typeface.BOLD)
        setPadding(0,dp(2),0,dp(2))
    }
    private fun add(parent:LinearLayout,view:View,margin:Int=10){
        parent.addView(view,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(margin)})
    }
    private fun card(fill:Int=Color.WHITE)=col().apply{
        background=shape(fill,if(fill==Color.WHITE)p.edge else fill)
        setPadding(dp(13),dp(12),dp(13),dp(12))
    }
    private fun button(s:String,active:Boolean=false,action:()->Unit)=text(s,13f,true,if(active)Color.WHITE else p.deep).apply{
        gravity=Gravity.CENTER;minHeight=dp(48);background=shape(if(active)p.teal else Color.WHITE,if(active)p.teal else p.edge,12)
        setPadding(dp(9),dp(6),dp(9),dp(6));isFocusable=true;setOnClickListener{action()}
    }
    private fun weighted(parent:LinearLayout,child:View,index:Int){
        parent.addView(child,LinearLayout.LayoutParams(0,-2,1f).apply{if(index>0)leftMargin=dp(6)})
    }
    private fun heading(s:String)=text(s,21f,true)
    private fun hero(title:String,value:String,detail:String,negative:Boolean=false)=card(p.pale).apply{
        addView(text(title,14f,true));addView(text(value,31f,true,if(negative)p.loss else p.deep));addView(text(detail,13f,false,p.muted))
    }
    private fun tiles(parent:LinearLayout,values:List<Triple<String,String,Int>>){
        values.chunked(2).forEach{pair->add(parent,row().apply{
            gravity=Gravity.TOP
            pair.forEachIndexed{i,(label,value,color)->weighted(this,card().apply{
                addView(text(label,12f,false,p.muted));addView(text(value,19f,true,color))
            },i)}
        })}
    }
    private fun legend(parent:LinearLayout,values:List<Pair<String,Int>>){
        // Short, readable legend; one item per row if narrow.
        values.chunked(3).forEach{chunk->
            parent.addView(row().apply{
                chunk.forEachIndexed{i,(name,color)->
                    weighted(this,row().apply{
                        addView(View(activity).apply{background=shape(color,color,3)},LinearLayout.LayoutParams(dp(10),dp(10)).apply{rightMargin=dp(4)})
                        addView(text(name,10f,false,p.muted),LinearLayout.LayoutParams(0,-2,1f))
                    },i)
                }
            })
        }
    }
    private fun rangeLabel(range:DashboardRange)=when(grain){
        Grain.YEAR->"FY "+range.start.year+"–"+(range.start.year+1).toString().takeLast(2)
        Grain.MONTH->range.start.format(DateTimeFormatter.ofPattern("MMMM yyyy",Locale.ENGLISH))
        Grain.WEEK->range.start.format(DateTimeFormatter.ofPattern("d MMM",Locale.ENGLISH))+" – "+range.end.format(DateTimeFormatter.ofPattern("d MMM yyyy",Locale.ENGLISH))
        Grain.LIFETIME->"All time"
    }
    private fun trendLabel(d:LocalDate)=d.format(DateTimeFormatter.ofPattern(if(grain==Grain.YEAR||connected&&grain==Grain.MONTH)"MMM" else "d MMM",Locale.ENGLISH))
    fun renderInto(root:LinearLayout,restore:Boolean=false){
        root.removeAllViews();root.orientation=LinearLayout.VERTICAL;root.setBackgroundColor(p.background)
        val base=col().apply{setPadding(dp(10),dp(8),dp(10),dp(16))}
        val scroll=ScrollView(activity).apply{isFillViewport=true;clipToPadding=false;addView(base)}
        currentScroll=scroll
        root.addView(scroll,LinearLayout.LayoutParams(-1,-2))
        fun refresh(keepScroll:Boolean=false){
            scrollY=if(keepScroll)scroll.scrollY else 0
            renderInto(root,keepScroll)
        }
        val range=model.selectedRange(anchor,grain)
        val overview=model.overview(range,property,grain==Grain.WEEK)
        val total=overview.elapsed
        val elapsedEnd=minOf(range.end,model.asOf)
        val openBookingPeriod=connected&&range.end>model.asOf
        val monthly=model.monthly(elapsedEnd,property)
        val trend=model.trend(range,grain,property)
        val labels=trend.map{trendLabel(it.first)}
        val months=monthly.map{it.first.format(DateTimeFormatter.ofPattern("MMM",Locale.ENGLISH))}
        val options=if(model.properties.size==1)model.properties.toList() else listOf(null to "All Properties")+model.properties.toList()
        val spinner=Spinner(activity).apply{
            adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,options.map{it.second})
            val selected=options.indexOfFirst{it.first==property}.coerceAtLeast(0)
            setSelection(selected,false);minimumHeight=dp(48)
            onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
                override fun onNothingSelected(parent:AdapterView<*>?){}
                override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){
                    val chosen=options[position].first
                    if(chosen!=property&&isAttachedToWindow){property=chosen;refresh()}
                }
            }
        }
        if(!snapshot.fixedPropertyScope)add(base,spinner,4)
        add(base,row().apply{
            addView(View(activity),LinearLayout.LayoutParams(0,1,0.15f))
            listOf(Grain.YEAR to "Annual",Grain.MONTH to "Monthly",Grain.WEEK to "Weekly").forEachIndexed{i,(g,label)->
                weighted(this,button(label,grain==g){if(grain!=g){grain=g;refresh()}},i)
            }
        },6)
        add(base,row().apply{
            val prev=range.previousOrNext(grain,-1)
            val next=range.previousOrNext(grain,1)
            addView(button("‹"){anchor=minOf(model.asOf,if(grain==Grain.YEAR)prev.plusYears(1).minusDays(1) else if(grain==Grain.MONTH)YearMonth.from(prev).atEndOfMonth() else prev.plusDays(6));refresh()}.apply{
                contentDescription="Previous period";isEnabled=range.start>model.first;alpha=if(isEnabled)1f else .35f
            },LinearLayout.LayoutParams(dp(48),-2))
            addView(text(rangeLabel(range),15f,true).apply{gravity=Gravity.CENTER},LinearLayout.LayoutParams(0,-2,1f))
            addView(button("›"){anchor=minOf(model.asOf,if(grain==Grain.YEAR)next.plusYears(1).minusDays(1) else if(grain==Grain.MONTH)YearMonth.from(next).atEndOfMonth() else next.plusDays(6));refresh()}.apply{
                contentDescription="Next period";isEnabled=next<=model.asOf;alpha=if(isEnabled)1f else .35f
            },LinearLayout.LayoutParams(dp(48),-2))
        },8)
        val fullEnd=when(grain){Grain.YEAR->range.start.plusYears(1).minusDays(1);Grain.MONTH->YearMonth.from(range.start).atEndOfMonth();Grain.WEEK->range.start.plusDays(6);Grain.LIFETIME->range.end}
        if(range.end<fullEnd)add(base,text("Through "+range.end.format(DateTimeFormatter.ofPattern("d MMM yyyy",Locale.ENGLISH)),11f,false,p.muted),4)
        if(snapshot.sample)add(base,text("SAMPLE DATA · Not hotel records",11f,true,p.deep))
        else if(connected){
            add(base,text("Booking Register · Recorded bills, not verified consumption",11f,true,p.darkAmber),4)
            if(total.incompletePropertyCosts)add(base,text("Unassigned bills included only in All Properties",11f,true,p.darkAmber),4)
            if(openBookingPeriod)add(base,text("Bookings: full period · Costs through "+elapsedEnd.format(DateTimeFormatter.ofPattern("d MMM yyyy",Locale.ENGLISH)),11f,true,p.muted),4)
            if(overview.revenue==null)add(base,text("Complete revenue data unavailable",11f,true,p.darkAmber),4)
        }else if(!verified)add(base,text(if(snapshot.recorded==null)"Reporting data unavailable" else "Recorded bills · Sales & room nights not connected",11f,true,p.darkAmber))
        if(verified && total.revenue==null)add(base,text("Complete reporting data unavailable for this period",11f,true,p.darkAmber))
        add(base,heading("Overall Business Health"),6)
        val balance=if(connected&&!verified)total.billBalance else total.profit
        add(base,hero(if(connected&&!verified)"Revenue less recorded bills" else "Profit / Loss",money(balance),
            if(openBookingPeriod)"Through "+elapsedEnd.format(DateTimeFormatter.ofPattern("d MMM",Locale.ENGLISH))+" · Not final profit" else if(connected&&!verified)"Issued sales · Not final profit" else "Profit margin  "+pct(total.margin),balance?.let{it<0}==true))
        tiles(base,listOf(Triple("Total revenue",money(overview.revenue),p.deep),Triple(if(verified)"Total expenses" else "Recorded bills",money(total.expenses),p.darkAmber),
            Triple("Room nights sold",count(overview.roomNights),p.blue2),Triple("Occupancy",if(connected)overview.occupancy?.let{"%.0f%%".format(Locale.ENGLISH,it)}?:"—" else pct(overview.occupancy),p.blue2)))
        // When non-room revenue is present, expose the exact PMS room-revenue subtotal.
        val bookedRoom=overview.booked?.roomSales
        if(connected&&bookedRoom!=null&&bookedRoom!=overview.revenue)
            add(base,text("Room revenue · "+money(bookedRoom),12f,true,p.deep),4)
        fun series(fn:(DashboardTotals)->Long?)=trend.map{fn(it.second.elapsed)?.div(100.0)}
        fun cumulative(values:List<Double?>,strict:Boolean=verified):List<Double?>{
            var sum=0.0;var known=true;var started=false
            return values.map{v->if(v==null){if(strict&&started)known=false;null}else if(!known)null else {started=true;sum+=v;sum}}
        }
        // Do not graph the future-booked revenue against actual bills as a profit series.
        // The booked curve has its own clearly named series; the balance uses elapsed inputs only.
        val businessSeries=buildList {
            if(openBookingPeriod)add(DashboardSeries("Full-period revenue",p.blue2,
                cumulative(trend.map{it.second.revenue?.div(100.0)},strict=true)))
            add(DashboardSeries(if(openBookingPeriod)"Revenue to date" else "Revenue",p.teal,cumulative(series{it.revenue},strict=verified||connected)))
            add(DashboardSeries(if(openBookingPeriod)"Bills to date" else if(verified)"Expenses" else "Bills",p.amber,cumulative(series{it.expenses})))
            add(DashboardSeries(if(openBookingPeriod)"Balance to date" else if(connected&&!verified)"Revenue less bills" else "Profit / loss",p.contribution,
                cumulative(series{if(connected&&!verified)it.billBalance else it.profit},strict=verified||connected),negativeColor=p.loss))
        }
        chart(base,if(verified||connected)"Overall business performance" else "Recorded bill trend",labels,businessSeries,bars=false)
        distributions(base,"Revenue distribution",overview.revenue,overview.revenueSplit,
            "Expense distribution",total.expenses,total.expenseSplit)
        efficiency(base,if(connected&&!verified)"Bills per ₹100 revenue" else "Expenses per ₹100 revenue",months,monthly.map{it.second.businessPer100},false)
        efficiency(base,if(connected&&!verified)"Bills per room night sold" else "Expenses per room night sold",months,monthly.map{it.second.businessPerNight},false)
        add(base,button(if(expandedBusiness)"Hide detailed business analysis" else "Detailed business analysis  ›"){
            expandedBusiness=!expandedBusiness;refresh(true)
        })
        if(expandedBusiness){
            add(base,card().apply{
                addView(text("Revenue breakdown",15f,true));breakdown(this,overview.revenueSplit,overview.revenue)
                addView(text("Expense breakdown",15f,true));breakdown(this,total.expenseSplit,total.expenses)
                if(connected&&overview.settlement.isNotEmpty()){
                    addView(text("Booking Register · OTA & tax facts",15f,true))
                    breakdown(this,overview.settlement,null)
                    addView(text("Separate from Finance bills",11f,false,p.muted))
                }
                addView(button("Cost efficiency  ›"){scrollY=scroll.scrollY;investigate(property,YearMonth.from(elapsedEnd),grain,false)})
            })
        }
        add(base,heading("Overall Kitchen Health"),6)
        val kitchenBalance=if(connected&&!verified)total.kitchenBillBalance else total.contribution
        add(base,hero(if(connected&&!verified)"Food sales less kitchen bills" else "Kitchen operating contribution",money(kitchenBalance),
            if(openBookingPeriod)"Through "+elapsedEnd.format(DateTimeFormatter.ofPattern("d MMM",Locale.ENGLISH))+" · Not verified profit" else if(connected&&!verified)"Issued food bills · Not verified profit" else "Contribution margin  "+pct(total.kitchenMargin),kitchenBalance?.let{it<0}==true))
        tiles(base,listOf(Triple("Food sales",money(total.foodSales),p.deep),Triple(if(verified)"Kitchen expenses" else "Identified kitchen bills",money(total.kitchenCosts),p.darkAmber),
            Triple("Food sales / room night",rupees(total.foodPerNight),p.blue2),Triple("Cost / ₹100 food sales",rupees(total.kitchenPer100),p.darkAmber)))
        chart(base,if(connected&&!verified)"Food sales vs kitchen bills" else "Food sales vs kitchen expenses",labels,listOf(DashboardSeries("Food sales",p.teal,series{it.foodSales}),DashboardSeries("Expenses",p.amber,series{it.kitchenCosts})),bars=true)
        chart(base,if(connected&&!verified)"Food sales less kitchen bills" else "Kitchen operating contribution",labels,listOf(
            DashboardSeries(if(connected&&!verified)"Sales less bills" else "Contribution",p.contribution,
                series{if(connected&&!verified)it.kitchenBillBalance else it.contribution},negativeColor=p.loss)),bars=true)
        chart(base,"Cumulative kitchen performance",labels,listOf(
            DashboardSeries("Food sales",p.teal,cumulative(series{it.foodSales},strict=verified||connected)),
            DashboardSeries("Expenses",p.amber,cumulative(series{it.kitchenCosts})),
            DashboardSeries(if(connected&&!verified)"Sales less bills" else "Contribution",p.contribution,
                cumulative(series{if(connected&&!verified)it.kitchenBillBalance else it.contribution},strict=verified||connected),negativeColor=p.loss)
        ),bars=false)
        distributions(base,"Food sales",total.foodSales,total.foodSales?.let{mapOf("Food sales" to it)}?:emptyMap(),"Kitchen expenses",total.kitchenCosts,total.kitchenSplit)
        add(base,card().apply{
            addView(text("Where every ₹100 of food sales goes",15f,true))
            if(total.foodSales!=null&&total.foodSales>0&&total.kitchenCosts!=null&&kitchenBalance!=null){
                val ordered=segments(total.kitchenSplit)
                val c=kitchenBalance
                val parts=ordered+if(c>0)listOf(DashboardSegment(if(connected&&!verified)"Sales less bills" else "Contribution",c,p.contribution))else emptyList()
                if(c>=0)addView(DashboardDistribution(activity,parts,true),LinearLayout.LayoutParams(-1,dp(30)))
                else addView(text("Costs exceed ₹100 of food sales",12f,true,p.loss))
                parts.forEach{seg->addView(text(seg.label+"  "+rupees(seg.amount.toDouble()/total.foodSales*100),12f,false,seg.color))}
                if(c<0)addView(text((if(connected&&!verified)"Bills above sales  " else "Operating loss  ")+rupees(abs(c.toDouble())/total.foodSales*100)+" per ₹100",13f,true,p.loss))
            }else addView(text("—",22f,true,p.muted))
        })
        efficiency(base,if(connected&&!verified)"Kitchen bills per ₹100 food sales" else "Kitchen expenses per ₹100 food sales",months,monthly.map{it.second.kitchenPer100},false)
        efficiency(base,"Food sales per room night sold",months,monthly.map{it.second.foodPerNight},true)
        add(base,button("Investigate kitchen expenses  ›"){
            scrollY=scroll.scrollY;investigate(property,YearMonth.from(elapsedEnd),grain,true)
        },0)
        if(!verified&&total.expenseSplit.keys.any{it=="Purchase invoices · allocation pending"||it=="Classification pending"})
            add(base,text("Some recorded bills still need their original invoice classification.",11f,false,p.muted),0)
        if(restore)scroll.post{scroll.scrollTo(0,scrollY)}
    }
    private fun breakdown(parent:LinearLayout,values:Map<String,Long>,total:Long?){
        if(values.isEmpty()){parent.addView(text("—",14f,false,p.muted));return}
        values.toList().sortedByDescending{it.second}.forEach{(name,value)->
            parent.addView(row().apply{
                addView(text(name,13f),LinearLayout.LayoutParams(0,-2,1f));addView(text(money(value),13f,true))
            })
            if(total!=null&&total>0)parent.addView(text(pct(value.toDouble()/total*100),11f,false,p.muted))
        }
    }
    private fun chart(parent:LinearLayout,title:String,labels:List<String>,series:List<DashboardSeries>,bars:Boolean,showValues:Boolean=false){
        add(parent,card().apply{
            addView(text(title,15f,true))
            addView(DashboardPlot(activity,labels,series,bars,showValues),LinearLayout.LayoutParams(-1,dp(170)))
            if(series.size>1)legend(this,series.map{it.label to it.color})
        })
    }
    private fun efficiency(parent:LinearLayout,title:String,labels:List<String>,values:List<Double?>,higherBetter:Boolean){
        add(parent,card().apply{
            addView(text(title,15f,true))
            val colors=values.mapIndexed{i,v->
                val prior=values.getOrNull(i-1)
                if(v==null||prior==null)p.blue else if(if(higherBetter)v>=prior else v<=prior)p.teal else p.excess
            }
            val index=values.indexOfLast{it!=null}
            val last=values.getOrNull(index)
            addView(text(if(index>=0)rupees(last)+"  · "+labels[index] else "—",23f,true,colors.getOrNull(index)?:p.muted))
            addView(DashboardPlot(activity,labels,listOf(DashboardSeries(title,p.teal,values,pointColors=colors)),true,true),LinearLayout.LayoutParams(-1,dp(152)))
            legend(this,if(connected&&!verified&&!higherBetter)listOf("Lower / stable" to p.teal,"Higher" to p.excess,"No comparison" to p.blue) else listOf("Improved / stable" to p.teal,"Worse" to p.excess,"No comparison" to p.blue))
        })
    }
    private fun segments(values:Map<String,Long>):List<DashboardSegment>{
        val sorted=values.filterValues{it>0}.toList().sortedByDescending{it.second}
        val compact=if(sorted.size<=6)sorted else sorted.take(5)+("Other" to sorted.drop(5).map{it.second}.checkedSum())
        return compact.mapIndexed{i,(label,value)->DashboardSegment(label,value,p.colors[i%p.colors.size])}
    }
    private fun distributions(parent:LinearLayout,t1:String,v1:Long?,s1:Map<String,Long>,t2:String,v2:Long?,s2:Map<String,Long>){
        // Stacked at narrow widths / large fonts to keep labels readable.
        val metrics=activity.resources.displayMetrics
        val wide=metrics.widthPixels/metrics.density>=360 && activity.resources.configuration.fontScale<=1.15f
        fun panel(title:String,total:Long?,values:Map<String,Long>)=card().apply{
            val parts=segments(values)
            addView(text(title,14f,true))
            addView(DashboardDistribution(activity,parts,false,money(total)),LinearLayout.LayoutParams(-1,dp(138)))
            parts.forEach{seg->addView(row().apply{
                gravity=Gravity.TOP
                addView(View(activity).apply{background=shape(seg.color,seg.color,3)},LinearLayout.LayoutParams(dp(8),dp(8)).apply{topMargin=dp(5);rightMargin=dp(4)})
                addView(text(seg.label+"\n"+money(seg.amount),11f,false,p.muted),LinearLayout.LayoutParams(0,-2,1f))
            })}
        }
        if(wide)add(parent,row().apply{gravity=Gravity.TOP;weighted(this,panel(t1,v1,s1),0);weighted(this,panel(t2,v2,s2),1)})
        else {add(parent,panel(t1,v1,s1));add(parent,panel(t2,v2,s2))}
    }
}

private data class DashboardSeries(val label:String,val color:Int,val values:List<Double?>,
    val negativeColor:Int?=null,val pointColors:List<Int>?=null)
private data class DashboardSegment(val label:String,val amount:Long,val color:Int)

private class DashboardDistribution(activity:Activity,private val parts:List<DashboardSegment>,
    private val horizontal:Boolean,private val center:String=""):View(activity){
    private val p=DashboardPalette
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val density=resources.displayMetrics.density
    init{contentDescription=if(parts.isEmpty())"$center, data unavailable" else center+" "+parts.joinToString{it.label+" "+it.amount/100.0+" rupees"}}
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val total=parts.map{it.amount}.checkedSum()
        if(horizontal){
            val bounds=RectF(0f,4*density,width.toFloat(),height-4*density)
            val path=Path().apply{addRoundRect(bounds,8*density,8*density,Path.Direction.CW)}
            canvas.save();canvas.clipPath(path);paint.color=p.edge;canvas.drawRect(bounds,paint)
            var x=0f
            if(total>0)parts.forEach{seg->val end=x+(seg.amount.toDouble()/total*width).toFloat();paint.color=seg.color;canvas.drawRect(x,bounds.top,end,bounds.bottom,paint);x=end}
            canvas.restore();return
        }
        val radius=(min(width,height)/2f-14*density).coerceAtLeast(8*density)
        val cx=width/2f;val cy=height/2f
        val oval=RectF(cx-radius,cy-radius,cx+radius,cy+radius)
        paint.style=Paint.Style.STROKE;paint.strokeWidth=16*density;paint.strokeCap=Paint.Cap.BUTT
        paint.color=p.edge;canvas.drawOval(oval,paint)
        var angle=-90f
        if(total>0)parts.forEach{seg->val sweep=(seg.amount.toDouble()/total*360).toFloat();paint.color=seg.color;canvas.drawArc(oval,angle,sweep,false,paint);angle+=sweep}
        paint.style=Paint.Style.FILL;paint.textAlign=Paint.Align.CENTER;paint.color=p.ink;paint.typeface=Typeface.DEFAULT_BOLD
        paint.textSize=14*resources.displayMetrics.scaledDensity
        val maxWidth=(radius*2-20*density).coerceAtLeast(1f)
        if(paint.measureText(center)>maxWidth)paint.textSize*=maxWidth/paint.measureText(center)
        canvas.drawText(center,cx,cy-(paint.ascent()+paint.descent())/2,paint)
    }
}

private class DashboardPlot(activity:Activity,private val labels:List<String>,
    private val series:List<DashboardSeries>,private val bars:Boolean,private val showValues:Boolean):View(activity){
    private val p=DashboardPalette
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val d=resources.displayMetrics.density
    init{contentDescription=series.joinToString(". "){s->s.label+": "+labels.zip(s.values).joinToString{(label,v)->"$label "+(v?.let{NumberFormat.getNumberInstance(Locale("en","IN")).apply{maximumFractionDigits=2}.format(it)}?:"unavailable")}}}
    private fun compact(v:Double):String=when{
        abs(v)>=100000->String.format(Locale.ENGLISH,"%.1fL",v/100000)
        abs(v)>=1000->String.format(Locale.ENGLISH,"%.1fk",v/1000)
        else->NumberFormat.getNumberInstance(Locale("en","IN")).apply{maximumFractionDigits=1}.format(v)
    }
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        paint.style=Paint.Style.FILL;paint.typeface=Typeface.DEFAULT;paint.textSize=10*resources.displayMetrics.scaledDensity
        val values=series.flatMap{it.values}.filterNotNull().filter{it.isFinite()}
        if(values.isEmpty()){
            paint.color=p.muted;paint.textAlign=Paint.Align.CENTER;paint.textSize=12*resources.displayMetrics.scaledDensity
            canvas.drawText("Data not available",width/2f,height/2f,paint);return
        }
        val low=min(0.0,values.minOrNull()?:0.0)
        val high=max(0.0,values.maxOrNull()?:0.0)
        val span=(high-low).takeIf{it>0}?:1.0
        val upper=high+span*.12;val lower=low-(if(low<0)span*.08 else 0.0)
        val left=(maxOf(paint.measureText(compact(upper)),paint.measureText(compact(lower)))+7*d).coerceAtLeast(34*d)
        val right=width-8*d;val top=14*d;val bottom=height-28*d
        if(right<=left||bottom<=top||labels.isEmpty())return
        fun y(v:Double)=bottom-((v-lower)/(upper-lower)*(bottom-top)).toFloat()
        val step=(right-left)/labels.size
        fun x(i:Int)=left+step*(i+.5f)
        paint.strokeWidth=d*.65f
        for(i in 0..3){val value=lower+(upper-lower)*i/3;val py=y(value)
            paint.color=p.edge;canvas.drawLine(left,py,right,py,paint);paint.color=p.muted;paint.textAlign=Paint.Align.RIGHT;canvas.drawText(compact(value),left-4*d,py+3*d,paint)
        }
        paint.color=p.benchmark;canvas.drawLine(left,y(0.0),right,y(0.0),paint)
        val labelStep=kotlin.math.ceil((paint.measureText(labels.maxByOrNull{it.length}?:"")+4*d)/step).toInt().coerceAtLeast(1)
        labels.forEachIndexed{i,label->if(i%labelStep==0){paint.color=p.muted;paint.textAlign=Paint.Align.CENTER;canvas.drawText(label,x(i),height-6*d,paint)}}
        val active=series.filter{it.values.any{v->v!=null}}
        active.forEachIndexed{si,s->
            if(bars){
                val bw=(step*.67f/active.size.coerceAtLeast(1)).coerceAtLeast(1f)
                s.values.forEachIndexed{i,v->if(v!=null&&v.isFinite()){
                    val cx=x(i)+(si-(active.size-1)/2f)*bw
                    paint.color=s.pointColors?.getOrNull(i)?:if(v<0)s.negativeColor?:s.color else s.color
                    val yv=y(v);val zero=y(0.0)
                    canvas.drawRoundRect(RectF(cx-bw*.43f,min(yv,zero),cx+bw*.43f,max(yv,zero).coerceAtLeast(min(yv,zero)+d)),3*d,3*d,paint)
                    if(showValues&&step>paint.measureText(compact(v))+3*d){paint.textAlign=Paint.Align.CENTER;canvas.drawText(compact(v),cx,if(v>=0)yv-4*d else yv+11*d,paint)}
                }}
            }else{
                var prev:Pair<Float,Float>?=null;var prevValue:Double?=null
                s.values.forEachIndexed{i,v->
                    if(v==null||!v.isFinite()){prev=null;prevValue=null}
                    else{
                        val cx=x(i);val cy=y(v);val color=if(v<0)s.negativeColor?:s.color else s.color
                        prev?.let{(px,py)->
                            val path=Path().apply{moveTo(px,py);val mid=(px+cx)/2;cubicTo(mid,py,mid,cy,cx,cy)}
                            paint.color=if(v<0||prevValue?.let{it<0}==true)s.negativeColor?:color else color
                            paint.style=Paint.Style.STROKE;paint.strokeWidth=2.2f*d;paint.strokeCap=Paint.Cap.ROUND;canvas.drawPath(path,paint);paint.style=Paint.Style.FILL
                        }
                        paint.color=color;canvas.drawCircle(cx,cy,2.7f*d,paint);prev=cx to cy;prevValue=v
                    }
                }
            }
        }
    }
}
