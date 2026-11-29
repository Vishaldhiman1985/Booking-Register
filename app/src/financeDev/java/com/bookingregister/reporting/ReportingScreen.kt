package com.bookingregister.reporting

import android.app.Activity
import android.app.Dialog
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.text.NumberFormat
import java.util.Locale

/** Approved reporting design. Immutable inputs only; never calls a finance write or sync. */
class ReportingScreen(private val activity:Activity,private val snapshot:Snapshot){
    data class Snapshot(val days:List<Day>,val expenses:List<Expense>,val propertyNames:Map<String,String>,val sample:Boolean=false, val sourceVerified:Boolean=false, val unavailableReason:String="Reporting data is not verified yet. No financial figures are available.",val recorded:RecordedLedger?=null)
    private val engine=ReportEngine(snapshot.days.toList(),snapshot.expenses.toList())
    private val control=CostControl(snapshot.days.toList(),snapshot.expenses.toList())
    private val forest=0xFF064C3A.toInt();private val green=0xFF087B32.toInt();private val red=0xFFD92727.toInt()
    private val ink=0xFF101624.toInt();private val muted=0xFF66716C.toInt();private val border=0xFFE1E6E3.toInt()
    private val pale=0xFFEAF7E6.toInt();private val white=Color.WHITE
    private var page=0;private var group:ControlGroup?=null;private var typeId:String?=null
    private var property:String?=null;private var selectedMonth:YearMonth?=null;private var grain=Grain.MONTH
    private var primary=true;private var rule=Rule()
    private var recordedCategory:String?=null;private var recordedAll=false
    private fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
    private fun fmt(n:Double?)=n?.let{"₹"+NumberFormat.getNumberInstance(Locale("en","IN")).apply{maximumFractionDigits=0}.format(it/100)}?:"—"
    private fun money(n:Long?)=fmt(n?.toDouble())
    private fun pct(n:Double?)=n?.let{String.format(Locale.ENGLISH,"%.1f%%",it)}?:"—"
    private fun signed(n:Double?)=n?.let{(if(it>0)"+" else "")+pct(it)}?:"—"
    private fun shape(fill:Int=white,stroke:Int=border,r:Int=12)=GradientDrawable().apply{setColor(fill);cornerRadius=dp(r).toFloat();setStroke(dp(1),stroke)}
    private fun col()=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
    private fun row()=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun gap(h:Int)=View(activity).apply{layoutParams=LinearLayout.LayoutParams(1,dp(h))}
    private fun label(s:String,size:Float=14f,bold:Boolean=false,color:Int=ink)=TextView(activity).apply{text=s;textSize=size;setTextColor(color);if(bold)setTypeface(null,Typeface.BOLD);setPadding(dp(2),dp(3),dp(2),dp(3))}
    private fun card(fill:Int=white)=col().apply{background=shape(fill,if(fill==white)border else fill);setPadding(dp(12),dp(10),dp(12),dp(10))}
    private fun add(p:LinearLayout,v:View){p.addView(v);p.addView(gap(8))}
    private fun textButton(s:String,active:Boolean=false,action:()->Unit)=label(s,13f,true,if(active)white else forest).apply{gravity=Gravity.CENTER;background=shape(if(active)green else white);setPadding(dp(6),dp(10),dp(6),dp(10));minHeight=dp(48);isFocusable=true;setOnClickListener{action()}}
    private fun select(p:LinearLayout,title:String,options:List<Pair<String?,String>>,value:String?,onSelect:(String?)->Unit){
        val current=options.indexOfFirst{it.first==value}.coerceAtLeast(0)
        val spinner=Spinner(activity).apply{adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,options.map{it.second});setSelection(current)}
        p.addView(label(title,12f,false,muted));add(p,spinner)
        spinner.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:AdapterView<*>?){}
            override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){if(position!=current&&spinner.isAttachedToWindow)onSelect(options[position].first)}
        }
    }
    private fun tiles(p:LinearLayout,vararg values:Pair<String,String>){
        add(p,row().apply{values.forEach{(title,value)->addView(card().apply{addView(label(title,12f,false,muted));addView(label(value,16f,true))},LinearLayout.LayoutParams(0,-2,1f).apply{setMargins(dp(2),0,dp(2),0)})}})
    }
    private fun hero(p:LinearLayout,title:String,value:String,detail:String,negative:Boolean=false){add(p,card(pale).apply{addView(label(title,15f,true));addView(label(value,32f,true,if(negative)red else green));addView(label(detail,13f,false,muted))})}
    private fun chart(p:LinearLayout,title:String,labels:List<String>,a:List<Double?>,b:List<Double?>?=null,unit:String="money",bars:Boolean=false,alert:Boolean=false){
        add(p,card().apply{addView(label(title,15f,true));addView(Plot(labels,a,b,unit,bars,alert).apply{contentDescription=title+": "+labels.zip(a).joinToString("; "){(period,value)->period+" "+(if(unit=="pct")pct(value)else fmt(value))}},LinearLayout.LayoutParams(-1,dp(168)));if(b!=null)addView(label("Dark: revenue   •   Light: expenses",11f,false,muted))})
    }
    private inner class Plot(val captions:List<String>,val a:List<Double?>,val b:List<Double?>?,val unit:String,val bars:Boolean,val alert:Boolean):View(activity){
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c:Canvas){
            super.onDraw(c);val all=(a+b.orEmpty()).filterNotNull();if(all.isEmpty()){paint.color=muted;paint.textSize=dp(14).toFloat();c.drawText("Insufficient data",dp(12).toFloat(),height/2f,paint);return}
            val min=minOf(0.0,all.minOrNull()?:0.0);val max=maxOf(1.0,all.maxOrNull()?:1.0)
            val left=dp(38).toFloat();val right=width-dp(8).toFloat();val top=dp(13).toFloat();val bottom=height-dp(28).toFloat()
            fun y(v:Double)=bottom-((v-min)/(max-min)*(bottom-top)).toFloat()
            fun x(i:Int)=left+(right-left)*(i+.5f)/a.size.coerceAtLeast(1)
            paint.strokeWidth=dp(1).toFloat();paint.textSize=dp(10).toFloat()
            for(i in 0..3){val v=min+(max-min)*i/3;paint.color=border;c.drawLine(left,y(v),right,y(v),paint);paint.color=muted;val t=if(unit=="pct")String.format(Locale.ENGLISH,"%.1f%%",v) else if(kotlin.math.abs(v)>=100000)String.format(Locale.ENGLISH,"%.0fk",v/100000) else String.format(Locale.ENGLISH,"%.0f",v/100);c.drawText(t,0f,y(v)-2,paint)}
            fun series(values:List<Double?>,color:Int,shift:Float){
                val barWidth=(right-left)/a.size.coerceAtLeast(1)*.27f
                values.forEachIndexed{i,v->if(v!=null){
                    paint.color=if(alert&&i==values.lastIndex&&color==green)red else color;paint.strokeWidth=dp(2).toFloat()
                    if(bars)c.drawRect(x(i)+shift*barWidth-barWidth/2,minOf(y(0.0),y(v)),x(i)+shift*barWidth+barWidth/2,maxOf(y(0.0),y(v)),paint)
                    else{if(i>0)values[i-1]?.let{c.drawLine(x(i-1),y(it),x(i),y(v),paint)};c.drawCircle(x(i),y(v),dp(3).toFloat(),paint)}
                }}
            }
            series(a,green,if(b!=null)-.55f else 0f);b?.let{series(it,0xFF91CF72.toInt(),.55f)}
            paint.color=muted;paint.textSize=dp(10).toFloat();captions.forEachIndexed{i,s->c.drawText(s,x(i)-paint.measureText(s)/2,bottom+dp(16),paint)}
        }
    }
    fun show(){
        val dialog=Dialog(activity,android.R.style.Theme_Material_Light_NoActionBar)
        val root=col().apply{setBackgroundColor(white)}
        val header=row().apply{setBackgroundColor(forest);setPadding(dp(12),dp(10),dp(12),dp(10));addView(label("‹",25f,true,white).apply{setOnClickListener{dialog.dismiss()}});addView(label("Booking Register",19f,true,white))}
        root.addView(header)
        val body=col().apply{setPadding(dp(10),dp(8),dp(10),dp(12))}
        val scroll=ScrollView(activity).apply{addView(body)}
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));val nav=row();root.addView(nav)
        fun render(){
            body.removeAllViews();nav.removeAllViews()
            val names=listOf("Business","Kitchen","Costs")
            names.forEachIndexed{i,s->nav.addView(textButton(s,page==i){page=i;group=null;typeId=null;recordedCategory=null;recordedAll=false;render()},LinearLayout.LayoutParams(0,-2,1f))}
            val title=if(page==0)"Business Health" else if(page==1)"Kitchen Health" else group?.let{it.title+" Costs"}?:"Cost Efficiency"
            add(body,label(title,24f,true))
            if(!snapshot.sample&&!snapshot.sourceVerified){renderRecorded(body,::render);return}
            select(body,"Property",listOf(null to "All properties")+snapshot.propertyNames.toList(),property){property=it;selectedMonth=null;typeId=null;render()}
            val ids=property?.let{setOf(it)}?:snapshot.propertyNames.keys
            val days=snapshot.days.filter{it.property in ids && !it.date.isAfter(LocalDate.now())}
            if(days.isEmpty()){add(body,label("No verified reporting data."));return}
            val first=days.minOf{it.date};val last=days.maxOf{it.date}
            if(snapshot.sample)add(body,label("Sample data",11f,false,muted))
            if(page==2){
                val latest=YearMonth.from(last);val earliest=YearMonth.from(first)
                val months=generateSequence(latest){it.minusMonths(1).takeIf{m->m>=earliest}}.take(120).toList()
                val end=selectedMonth?:latest
                select(body,"Month",months.map{it.toString() to it.format(DateTimeFormatter.ofPattern("MMM yyyy",Locale.ENGLISH))},end.toString()){selectedMonth=YearMonth.parse(it!!);render()}
                val g=group
                if(g==null){
                    val results=ControlGroup.values().map{control.report(ids,end,it,rule=rule)}
                    val count=results.count{it.state==Health.WORSENING||it.state==Health.MIXED}
                    hero(body,"Cost control", "${count} areas need attention",if(results.any{it.state==Health.INSUFFICIENT})"Some comparisons lack verified data" else "Monthly comparison")
                    results.forEach{r->add(body,card().apply{
                        addView(row().apply{addView(col().apply{addView(label(r.group.title,16f,true));addView(label(r.group.basis,12f,false,muted))},LinearLayout.LayoutParams(0,-2,1f));addView(label(when(r.state){Health.WORSENING,Health.MIXED->"Check";Health.IMPROVING->"Better";Health.STABLE->"OK";else->"No data"},14f,true,if(r.state==Health.WORSENING)red else if(r.state==Health.IMPROVING)green else muted));addView(label(" ›",22f,true,forest))})
                        addView(Plot(r.rows.map{""},r.rows.map{if(it.complete)it.metric(r.comparison)else null},null,if(r.comparison.percent)"pct" else "money",false,r.state==Health.WORSENING),LinearLayout.LayoutParams(-1,dp(55)))
                        setOnClickListener{group=r.group;typeId=null;primary=true;render()}
                    })}
                }else{
                    add(body,textButton("‹ All controllable expenses"){group=null;typeId=null;render()})
                    val types=control.types(ids,g);if(typeId!=null&&types.none{it.first==typeId})typeId=null
                    select(body,"Expense type",listOf(null to "All controllable "+g.title.lowercase())+types,typeId){typeId=it;render()}
                    val r=control.report(ids,end,g,typeId,rule);val current=r.rows.last()
                    if(!current.complete)add(body,label("Unverified or incomplete month — figures are provisional; no spending decision.",13f,true,muted))
                    val previous=r.rows.getOrNull(r.rows.lastIndex-1)
                    val percent=r.comparison.percent
                    fun unitMoney(v:Double?)=fmt(v?.let{if(percent)it*100 else it})
                    val unit=r.comparison.unit
                    val status=when(r.state){Health.WORSENING->"Needs attention";Health.IMPROVING->"Getting better";Health.STABLE->"Within set limit";Health.MIXED->"Check both costs and sales";else->"Not enough data"}
                    val reason=when{r.monthlyChange==null->"";r.monthlyChange>0->"The spending rate is higher than last month.";r.monthlyChange<0->"The spending rate is lower than last month.";else->"Our spending rate is unchanged."}
                    hero(body,"Spent in "+current.month.month.name.lowercase().replaceFirstChar{it.uppercase()},money(current.expense),"Last month: "+money(previous?.takeIf{it.complete}?.expense),false)
                    
                    val expected=if(r.monthlyChange!=null&&previous!=null)r.comparison.denominator(current)?.let{d->previous.metric(r.comparison)?.times(d)?.div(if(percent)100 else 1)}else null
                    val base=r.rows.firstOrNull{it.month==r.baselineMonth}
                    val baseLabel=r.baselineMonth?.format(DateTimeFormatter.ofPattern("MMM yyyy",Locale.ENGLISH))?:"Base month"
                    chart(body,"Efficiency trend — Expenses "+unit,r.rows.map{it.month.month.name.take(3)},r.rows.map{m->if(m.complete)m.metric(r.comparison)?.let{if(percent)it*100 else it}else null},alert=r.state==Health.WORSENING)
                    add(body,card().apply{
                        addView(label("How are we doing?",16f,true))
                        addView(label("This month: "+unitMoney(current.takeIf{it.complete}?.metric(r.comparison)),20f,true,forest))
                        addView(label("Last month: "+unitMoney(previous?.takeIf{it.complete}?.metric(r.comparison))))
                        addView(label("$baseLabel (starting point): "+unitMoney(base?.takeIf{it.complete}?.metric(r.comparison))))
                        addView(label(unit+" · Base resets every April, or begins at first use.",12f,false,muted))
                    })
                    add(body,card().apply{
                        addView(label("Are we spending wisely?",16f,true))
                        addView(label(status,16f,true,if(r.state==Health.WORSENING)red else if(r.state==Health.MIXED)0xFF9A5500.toInt() else forest))
                        if(r.monthlyChange==null)addView(label("Not enough complete information to compare fairly."))
                        else{
                            addView(label("We spent "+unitMoney(current.takeIf{it.complete}?.metric(r.comparison))+" "+unit+", compared with "+unitMoney(previous?.metric(r.comparison))+" last month."))
                            r.baselineChange?.let{v->addView(label(when{v<0->"Spending efficiency improved since $baseLabel.";v>0->"Spending efficiency fell since $baseLabel.";else->"Spending efficiency is unchanged since $baseLabel."}))}
                            if(reason.isNotEmpty())addView(label(reason))
                        }
                        if(expected!=null){
                            val diff=current.expense-expected
                            addView(label("Expected at last month’s rate: "+fmt(expected)))
                            addView(label((if(diff>0)"Spent more than expected: " else if(diff<0)"Spent less than expected: " else "As expected: ")+fmt(kotlin.math.abs(diff)),16f,true,if(diff>0)0xFF9A5500.toInt() else green))
                            addView(label("Adjusted for business activity. Not proof of waste.",12f,false,muted))
                        }
                    })

                }
            }else{
                add(body,row().apply{Grain.values().forEach{q->addView(textButton(when(q){Grain.WEEK->"Week";Grain.MONTH->"Month";Grain.YEAR->"FY";else->"Lifetime"},grain==q){grain=q;render()},LinearLayout.LayoutParams(0,-2,1f))}})
                val periods=engine.periods(Scope(ids,first,last),grain);val m=periods.last().metrics;val recent=periods.takeLast(6)
                if(!m.complete){add(body,label("Not enough verified records for this reporting period. Profit and efficiency are unavailable.",14f,true,muted));return}
                val selected=periods.last()
                val partial = selected.end==LocalDate.now() || when(grain){
                    Grain.WEEK->selected.start.dayOfWeek!=java.time.DayOfWeek.MONDAY||selected.end.dayOfWeek!=java.time.DayOfWeek.SUNDAY
                    Grain.MONTH->selected.start.dayOfMonth!=1||selected.end!=YearMonth.from(selected.end).atEndOfMonth()
                    Grain.YEAR->selected.start.monthValue!=4||selected.start.dayOfMonth!=1||selected.end.monthValue!=3||selected.end.dayOfMonth!=31
                    Grain.LIFETIME->false
                }
                if(partial)add(body,label("Partial period · figures to the latest verified date",13f,true,muted))
                if(page==0){hero(body,"Operating profit",money(m.profit),pct(m.margin)+" margin",m.profit<0);tiles(body,"Revenue" to money(m.revenue),"Expenses" to money(m.expense),"Occupancy" to pct(m.occupancy))
                    chart(body,"Revenue vs Expenses",recent.map{periodLabel(it.start)},recent.map{if(it.metrics.complete)it.metrics.revenue.toDouble()else null},recent.map{if(it.metrics.complete)it.metrics.expense.toDouble()else null},bars=true)
                    chart(body,"Business Profit / Loss by Period",recent.map{periodLabel(it.start)},recent.map{if(it.metrics.complete)it.metrics.profit.toDouble()else null})
                    tiles(body,"Fixed costs" to money(m.fixed),"Variable costs" to money(m.variable),"Other" to money(m.expense-m.fixed-m.variable))
                }else{hero(body,"Kitchen Profit / Loss",money(m.kitchenContribution),"Food sales minus recorded kitchen expenses",m.kitchenContribution<0);tiles(body,"Food sales" to money(m.foodRevenue),"Kitchen expenses" to money(m.kitchenExpense))
                    val currentPeriod=periods.last()
                    val breakdown=snapshot.expenses.filter{it.property in ids&&it.kitchen&&it.date in currentPeriod.start..currentPeriod.end}.groupBy{it.type}.mapValues{it.value.sumOf{e->e.paise}}.toList().sortedByDescending{it.second}
                    add(body,card().apply{addView(label("Kitchen cost breakdown",16f,true));breakdown.take(8).forEach{(name,amount)->addView(row().apply{addView(label(name),LinearLayout.LayoutParams(0,-2,1f));addView(label(money(amount),14f,true))});addView(ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal).apply{max=100;progress=if(m.kitchenExpense>0)(amount.toDouble()/m.kitchenExpense*100).toInt().coerceIn(0,100)else 0;progressTintList=android.content.res.ColorStateList.valueOf(green)})}})
                    chart(body,"Food sales vs Kitchen expenses",recent.map{periodLabel(it.start)},recent.map{if(it.metrics.complete)it.metrics.foodRevenue.toDouble()else null},recent.map{if(it.metrics.complete)it.metrics.kitchenExpense.toDouble()else null})
                    val monthly=engine.periods(Scope(ids,first,last),Grain.MONTH).takeLast(12)
                    chart(body,"Month Wise Kitchen Profit / Loss",monthly.map{it.start.month.name.take(3)},monthly.map{if(it.metrics.complete)it.metrics.kitchenContribution.toDouble()else null})
                    val sales=monthly.map{p->p.metrics.takeIf{it.complete&&it.occupied>0}?.let{it.foodRevenue.toDouble()/it.occupied}}
                    chart(body,"Food Sales Efficiency — Food sales per occupied room per night",monthly.map{it.start.month.name.take(3)},sales)
                    add(body,card().apply{addView(label("Food sales per occupied room: "+fmt(sales.lastOrNull()),18f,true));addView(label("Occupancy: "+pct(monthly.last().metrics.occupancy)));addView(label("Measures sales, not expenses. Guest mix and prices can affect it.",12f,false,muted))})}

            }
        }
        dialog.setContentView(root);dialog.show();dialog.window?.setLayout(-1,-1);render()
    }
    /** Safe offline projection, not profit, spending, consumption or an efficiency calculation. */
    private fun renderRecorded(body:LinearLayout, refresh:()->Unit){
        add(body,label(snapshot.unavailableReason,12f,false,muted))
        val ledger=snapshot.recorded
        if(ledger==null||!ledger.hasRows){add(body,label("No recorded bills available.",15f,true,muted));return}
        val current=YearMonth.from(ledger.asOf)
        val first=ledger.firstMonth?:current
        val months=generateSequence(current){it.minusMonths(1).takeIf{m->m>=first}}.take(120).toList()
        val month=selectedMonth?.takeIf{it in months}?:current
        select(body,"Month",months.map{it.toString() to it.format(DateTimeFormatter.ofPattern("MMM yyyy",Locale.ENGLISH))},month.toString()){
            selectedMonth=YearMonth.parse(it!!);refresh()
        }
        fun totalTrend(g:ControlGroup?, filter:String?, category:String?, q:Grain=Grain.MONTH):List<RecordedPeriod> =
            ledger.periods(q,month,g,filter,category)
        fun showTrend(rows:List<RecordedPeriod>,title:String,q:Grain){
            val last=rows.last()
            hero(body,title,money(last.amount),"${last.count} recorded bills · ${last.start.format(DateTimeFormatter.ofPattern("d MMM"))} – ${last.end.format(DateTimeFormatter.ofPattern("d MMM yyyy"))}")
            chart(body,"Recorded bill trend",rows.map{r->when(q){
                Grain.WEEK->r.start.format(DateTimeFormatter.ofPattern("dd/MM"))
                Grain.MONTH->r.start.format(DateTimeFormatter.ofPattern("MMM yy"))
                Grain.YEAR->"FY "+r.start.year.toString().takeLast(2)+"–"+(r.start.year+1).toString().takeLast(2)
                Grain.LIFETIME->"Covered history"
            }},rows.map{it.amount?.toDouble()})
            add(body,label(if(q==Grain.WEEK)"Bill dates · not cash paid or service-period costs." else "Accounting months · not cash paid or approved consumption. A gap means no records, not verified zero cost.",12f,false,muted))
        }
        if(page==0||page==1){
            add(body,row().apply{Grain.values().forEach{q->addView(textButton(when(q){Grain.WEEK->"Week";Grain.MONTH->"Month";Grain.YEAR->"FY";Grain.LIFETIME->"Lifetime"},grain==q){grain=q;refresh()},LinearLayout.LayoutParams(0,-2,1f))}})
            val g=if(page==1)ControlGroup.KITCHEN else null
            showTrend(totalTrend(g,null,null,grain),if(page==1)"Mapped kitchen bills" else "Recorded payable bills",grain)
            add(body,card().apply{
                addView(label(if(page==1)"Kitchen Profit / Loss" else "Business Profit / Loss",16f,true))
                addView(label("Not available — verified revenue and incurred expenses are required.",14f,false,muted))
                if(page==1)addView(label("Food Sales Efficiency — occupied room nights and food sales required.",12f,false,muted))
            })
            if(page==0&&ledger.unclassified>0)add(body,label("${ledger.unclassified} bills across the recorded history are outside the five mapped control groups or need classification.",12f,false,muted))
            return
        }
        val g=group
        if(g==null&&!recordedAll){
            ControlGroup.values().forEach{item->
                val rows=totalTrend(item,null,null)
                add(body,card().apply{
                    addView(row().apply{addView(label(item.title,16f,true),LinearLayout.LayoutParams(0,-2,1f));addView(label(money(rows.last().amount),14f,true,forest));addView(label(" ›",20f,true,forest))})
                    addView(label("Recorded bills · efficiency pending",12f,false,muted))
                    addView(Plot(rows.map{""},rows.map{it.amount?.toDouble()},null,"money",false,false),LinearLayout.LayoutParams(-1,dp(55)))
                    setOnClickListener{group=item;typeId=null;recordedCategory=null;refresh()}
                })
            }
            add(body,textButton("Analyse by expense type or category"){recordedAll=true;typeId=null;recordedCategory=null;refresh()})
            return
        }
        add(body,textButton("‹ All expense groups"){group=null;recordedAll=false;typeId=null;recordedCategory=null;refresh()})
        val cats=ledger.categories(g)
        if(cats.isNotEmpty())select(body,"Expense category",listOf(null to "All categories")+cats.map{it to it},recordedCategory){recordedCategory=it;typeId=null;refresh()}
        val types=ledger.types(g).filter{recordedCategory==null||it.category==recordedCategory}
        if(types.isNotEmpty())select(body,"Expense type",listOf(null to "All types")+types.map{it.id to it.label},typeId){typeId=it;refresh()}
        showTrend(totalTrend(g,typeId,recordedCategory),"Recorded bills",Grain.MONTH)
        add(body,card().apply{
            addView(label("Are we spending wisely?",16f,true))
            addView(label("Not enough verified data",16f,true,muted))
            addView(label("Recorded bills alone cannot establish cost efficiency or waste. No alert or saving estimate is calculated.",13f,false,muted))
        })
    }
    private fun periodLabel(d:LocalDate)=when(grain){Grain.YEAR->"FY "+(if(d.monthValue>=4)d.year else d.year-1).toString().takeLast(2)+"–"+(if(d.monthValue>=4)d.year+1 else d.year).toString().takeLast(2);Grain.WEEK->d.format(DateTimeFormatter.ofPattern("dd/MM"));else->d.month.name.take(3)}
}
