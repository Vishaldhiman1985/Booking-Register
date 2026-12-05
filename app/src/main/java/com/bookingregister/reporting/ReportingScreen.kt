package com.bookingregister.reporting

import android.app.Activity
import android.app.Dialog
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.example.bookingregister.finance.dev.FinanceUi
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.text.NumberFormat
import java.util.Locale

/** Approved reporting design. Immutable inputs only; never calls a finance write or sync. */
class ReportingScreen(private val activity:Activity,private val snapshot:Snapshot){
    data class Snapshot(val days:List<Day>,val expenses:List<Expense>,val propertyNames:Map<String,String>,val sample:Boolean=false, val sourceVerified:Boolean=false, val unavailableReason:String="Reporting data is not verified yet. No financial figures are available.",val recorded:RecordedLedger?=null,val pms:PmsReportSource?=null,val initialProperty:String?=null,val fixedPropertyScope:Boolean=false)
    private val engine=ReportEngine(snapshot.days.toList(),snapshot.expenses.toList())
    private val control=CostControl(snapshot.days.toList(),snapshot.expenses.toList())
    private val forest=FinanceUi.green;private val green=FinanceUi.green;private val red=FinanceUi.red
    private val ink=FinanceUi.ink;private val muted=FinanceUi.muted;private val border=FinanceUi.edge
    private val pale=FinanceUi.mint;private val white=Color.WHITE
    private var page=0;private var group:ControlGroup?=null;private var typeId:String?=null
    private var property:String?=snapshot.initialProperty;private var selectedMonth:YearMonth?=null;private var grain=Grain.MONTH
    private var rule=Rule()
    private var recordedCategory:String?=null;private var recordedAll=false
    private var repaint:(()->Unit)?=null
    private var dashboard:UnifiedReportsDashboard?=null
    private var dashboardHost:LinearLayout?=null
    private var investigating=false
    fun navigateBack():Boolean {
        if(investigating){
            investigating=false
            page=0;group=null;typeId=null;recordedCategory=null;recordedAll=false;repaint=null
            dashboardHost?.let{dashboard?.renderInto(it,true)}
            return true
        }
        if(page!=2 || (group==null && !recordedAll)) return false
        group=null;typeId=null;recordedCategory=null;recordedAll=false
        repaint?.invoke()
        return true
    }
    private fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
    private fun fmt(n:Double?)=n?.let{"₹"+NumberFormat.getNumberInstance(Locale("en","IN")).apply{maximumFractionDigits=0}.format(it/100)}?:"—"
    private fun money(n:Long?)=fmt(n?.toDouble())
    private fun pct(n:Double?)=n?.let{String.format(Locale.ENGLISH,"%.1f%%",it)}?:"—"
    private fun signed(n:Double?)=n?.let{(if(it>0)"+" else "")+pct(it)}?:"—"
    private fun shape(fill:Int=white,stroke:Int=border,r:Int=15)=GradientDrawable().apply{setColor(fill);cornerRadius=dp(r).toFloat();setStroke(dp(1),stroke)}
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
    private fun chart(p:LinearLayout,title:String,labels:List<String>,a:List<Double?>,b:List<Double?>?=null,unit:String="money",bars:Boolean=false,alert:Boolean=false,baseline:Double?=null,pointLabels:Boolean=false){
        add(p,card().apply{addView(label(title,15f,true));addView(Plot(labels,a,b,unit,bars,alert,baseline,pointLabels).apply{contentDescription=title+": "+labels.zip(a).joinToString("; "){(period,value)->period+" "+(if(unit=="pct")pct(value)else fmt(value))}},LinearLayout.LayoutParams(-1,dp(168)));if(b!=null)addView(label("Dark: revenue   •   Light: expenses",11f,false,muted));if(baseline!=null)addView(label("Dashed line: starting point",11f,false,muted))})
    }
    private inner class Plot(val captions:List<String>,val a:List<Double?>,val b:List<Double?>?,val unit:String,val bars:Boolean,val alert:Boolean,val baseline:Double?=null,val pointLabels:Boolean=false):View(activity){
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c:Canvas){
            super.onDraw(c);val all=(a+b.orEmpty()).filterNotNull();if(all.isEmpty()){paint.color=muted;paint.textSize=dp(14).toFloat();c.drawText("Insufficient data",dp(12).toFloat(),height/2f,paint);return}
            val scale=all+listOfNotNull(baseline);val min=minOf(0.0,scale.minOrNull()?:0.0);val max=maxOf(1.0,(scale.maxOrNull()?:1.0)*1.08)
            // Overview cards are sparklines, not miniature full charts.
            val compact=captions.all{it.isBlank()}
            val left=dp(if(compact)8 else 42).toFloat()
            val right=width-dp(8).toFloat()
            val top=dp(if(compact)8 else if(pointLabels)24 else 13).toFloat()
            val bottom=height-dp(if(compact)8 else 28).toFloat()
            if(right<=left||bottom<=top)return
            fun y(v:Double)=bottom-((v-min)/(max-min)*(bottom-top)).toFloat()
            fun x(i:Int)=left+(right-left)*(i+.5f)/a.size.coerceAtLeast(1)
            paint.strokeWidth=dp(1).toFloat();paint.textSize=dp(10).toFloat()
            if(!compact)for(i in 0..3){val v=min+(max-min)*i/3;paint.color=border;c.drawLine(left,y(v),right,y(v),paint);paint.color=muted;val t=if(unit=="pct")String.format(Locale.ENGLISH,"%.1f%%",v) else if(kotlin.math.abs(v)>=100000)String.format(Locale.ENGLISH,"%.0fk",v/100000) else String.format(Locale.ENGLISH,"%.0f",v/100);c.drawText(t,0f,y(v)-2,paint)}
            baseline?.let{paint.color=green;paint.strokeWidth=dp(1).toFloat();paint.pathEffect=DashPathEffect(floatArrayOf(dp(6).toFloat(),dp(4).toFloat()),0f);c.drawLine(left,y(it),right,y(it),paint);paint.pathEffect=null}
            fun series(values:List<Double?>,color:Int,shift:Float){
                val barWidth=(right-left)/a.size.coerceAtLeast(1)*.27f
                values.forEachIndexed{i,v->if(v!=null){
                    paint.color=if(alert&&i==values.lastIndex&&color==green)red else color;paint.strokeWidth=dp(2).toFloat()
                    if(bars)c.drawRect(x(i)+shift*barWidth-barWidth/2,minOf(y(0.0),y(v)),x(i)+shift*barWidth+barWidth/2,maxOf(y(0.0),y(v)),paint)
                    else{if(i>0)values[i-1]?.let{c.drawLine(x(i-1),y(it),x(i),y(v),paint)};c.drawCircle(x(i),y(v),dp(3).toFloat(),paint)
                        if(pointLabels&&(i==0||i==values.lastIndex||values.size<=6||i%3==0)){
                            paint.textSize=dp(10).toFloat();val t=if(unit=="pct")pct(v) else if(kotlin.math.abs(v)>=1000000) "₹"+String.format(Locale.ENGLISH,"%.0fk",v/100000) else fmt(v)
                            val tx=(x(i)-paint.measureText(t)/2).coerceIn(0f,maxOf(0f,width-paint.measureText(t)));c.drawText(t,tx,y(v)-dp(7),paint)
                        }
                    }
                }}
            }
            series(a,if(snapshot.sourceVerified||snapshot.sample)green else FinanceUi.blue,if(b!=null)-.55f else 0f);b?.let{series(it,0xFF91CF72.toInt(),.55f)}
            paint.color=muted;paint.textSize=dp(10).toFloat();if(!compact)captions.forEachIndexed{i,s->if(i==0||i==captions.lastIndex||captions.size<=6||i%((captions.size+4)/5)==0){val tx=(x(i)-paint.measureText(s)/2).coerceIn(0f,maxOf(0f,width-paint.measureText(s)));c.drawText(s,tx,bottom+dp(16),paint)}}
        }
    }
    @Suppress("DEPRECATION")
    fun show(): Dialog {
        val dialog=Dialog(activity,android.R.style.Theme_Material_Light_NoActionBar)
        val root=col().apply{setBackgroundColor(white)}
        val header=row().apply{
            setBackgroundColor(white)
            setPadding(dp(8),dp(4),dp(12),dp(4))
            addView(label("‹",25f,true,forest).apply{
                gravity=Gravity.CENTER
                minHeight=dp(48)
                isFocusable=true
                contentDescription="Back"
                setOnClickListener{if(!navigateBack())dialog.dismiss()}
            },LinearLayout.LayoutParams(dp(48),-2))
            addView(label(if(snapshot.sample)"Sample reports" else "Reports",21f,true,ink).apply{
                maxLines=2
                ellipsize=android.text.TextUtils.TruncateAt.END
            },LinearLayout.LayoutParams(0,-2,1f))
        }
        root.addView(header,LinearLayout.LayoutParams(-1,-2))
        val content=col()
        root.addView(content,LinearLayout.LayoutParams(-1,0,1f))
        ViewCompat.setOnApplyWindowInsetsListener(root){view,insets->
            val safe=insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left,safe.top,safe.right,safe.bottom)
            WindowInsetsCompat.CONSUMED
        }
        renderInto(content)
        // Explicit edge-to-edge handling also makes the dialog consistent on older Android.
        dialog.window?.let{window->
            WindowCompat.setDecorFitsSystemWindows(window,false)
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
            window.statusBarColor=Color.TRANSPARENT
            window.navigationBarColor=Color.TRANSPARENT
        }
        dialog.setOnKeyListener { _, key, event ->
            key==android.view.KeyEvent.KEYCODE_BACK && event.action==android.view.KeyEvent.ACTION_UP && navigateBack()
        }
        dialog.setContentView(root)
        dialog.show()
        dialog.window?.let{window->
            window.setLayout(-1,-1)
            WindowCompat.getInsetsController(window,window.decorView).apply{
                isAppearanceLightStatusBars=true
                isAppearanceLightNavigationBars=true
            }
        }
        ViewCompat.requestApplyInsets(root)
        return dialog
    }
    /** Embedded reports use the Finance host's safe system insets and global bottom navigation. */
    fun renderInto(root:LinearLayout){
        dashboardHost=root
        investigating=false
        dashboard=UnifiedReportsDashboard(activity,snapshot){id,month,period,kitchen->
            property=id;selectedMonth=month;grain=period;page=2
            group=if(kitchen)ControlGroup.KITCHEN else null
            typeId=null;recordedCategory=null;recordedAll=false
            investigating=true
            renderLegacyInto(root)
        }.also{it.renderInto(root)}
    }
    /** Retain existing expense investigation; the new dashboard is the primary Reports screen. */
    private fun renderLegacyInto(root:LinearLayout){
        root.removeAllViews()
        root.orientation=LinearLayout.VERTICAL
        root.setBackgroundColor(white)
        val nav=row().apply{setPadding(0,dp(2),0,dp(6))}
        root.addView(nav,LinearLayout.LayoutParams(-1,-2))
        val body=col().apply{setPadding(0,dp(6),0,dp(12))}
        val scroll=ScrollView(activity).apply{isFillViewport=true;clipToPadding=false;addView(body)}
        root.addView(scroll,LinearLayout.LayoutParams(-1,-2))
        fun render(){
            body.removeAllViews();nav.removeAllViews()
            nav.addView(textButton("‹ Reports dashboard"){navigateBack()},LinearLayout.LayoutParams(-1,-2))
            val title=if(page==0)"Business Health" else if(page==1)"Kitchen Health" else group?.let{it.title+" Costs"}?:"Cost Efficiency"
            add(body,label(title,21f,true))
            if(!snapshot.sample&&!snapshot.sourceVerified){
                renderRecorded(body){render();scroll.post{scroll.scrollTo(0,0)}};return
            }
            if(snapshot.sample)add(body,card(pale).apply{addView(label("SAMPLE DATA — NOT YOUR HOTEL RECORDS",12f,true,forest));addView(label("Try all reports with fictional figures. Nothing is saved.",12f,false,muted))})
            if(!snapshot.fixedPropertyScope)select(body,"Property",(if(snapshot.propertyNames.size==1)snapshot.propertyNames.toList() else listOf(null to "All properties")+snapshot.propertyNames.toList()),property){property=it;selectedMonth=null;typeId=null;recordedCategory=null;render()}
            val ids=property?.let{setOf(it)}?:snapshot.propertyNames.keys
            val days=snapshot.days.filter{it.property in ids && !it.date.isAfter(LocalDate.now())}
            if(days.isEmpty()){add(body,label("No verified reporting data."));return}
            val first=days.minOf{it.date};val dataLast=days.maxOf{it.date}
            val latest=YearMonth.from(dataLast);val earliest=YearMonth.from(first)
            val months=generateSequence(latest){it.minusMonths(1).takeIf{m->m>=earliest}}.take(120).toList()
            val end=selectedMonth?.takeIf{it in months}?:latest
            val last=minOf(dataLast,end.atEndOfMonth())
            select(body,"Reporting month",months.map{it.toString() to monthLabel(it)},end.toString()){selectedMonth=YearMonth.parse(it!!);render()}
            if(page==2){
                val g=group
                if(g==null&&recordedAll){renderDynamic(body,ids,first,last,end,::render);return}
                if(g==null){
                    val results=ControlGroup.values().map{control.report(ids,end,it,rule=rule)}
                    val count=results.count{it.state==Health.WORSENING||it.state==Health.MIXED}
                    hero(body,"Cost control", "${count} areas need attention",if(results.any{it.state==Health.INSUFFICIENT})"Some comparisons lack complete data" else "Monthly comparison")
                    add(body,textButton("Analyse by expense type or category"){recordedAll=true;typeId=null;recordedCategory=null;render()})
                    results.forEach{r->add(body,card().apply{
                        addView(row().apply{addView(col().apply{addView(label(r.group.title,16f,true));addView(label(r.group.basis,12f,false,muted))},LinearLayout.LayoutParams(0,-2,1f));addView(label(when(r.state){Health.WORSENING,Health.MIXED->"Check";Health.IMPROVING->"Better";Health.STABLE->"OK";else->"No data"},14f,true,if(r.state==Health.WORSENING)red else if(r.state==Health.IMPROVING)green else muted));addView(label(" ›",22f,true,forest))})
                        addView(Plot(r.rows.map{""},r.rows.map{if(it.complete)it.metric(r.comparison)else null},null,if(r.comparison.percent)"pct" else "money",false,r.state==Health.WORSENING),LinearLayout.LayoutParams(-1,dp(64)))
                        setOnClickListener{group=r.group;typeId=null;recordedCategory=null;render()}
                    })}
                }else{
                    add(body,textButton("‹ All controllable expenses"){group=null;typeId=null;recordedCategory=null;render()})
                    val cats=control.categories(ids,g)
                    if(recordedCategory!=null&&cats.none{it==recordedCategory})recordedCategory=null
                    if(cats.size>1)select(body,"Expense category",listOf(null to "All categories")+cats.map{it to it},recordedCategory){recordedCategory=it;typeId=null;render()}
                    val types=control.types(ids,g,recordedCategory);if(typeId!=null&&types.none{it.first==typeId})typeId=null
                    select(body,"Expense type",listOf(null to "All controllable "+g.title.lowercase())+types,typeId){typeId=it;render()}
                    val r=control.report(ids,end,g,typeId,rule,category=recordedCategory);val current=r.rows.last()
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
                    val baseLabel=r.baselineMonth?.let{monthLabel(it)}?:"Base month"
                    fun chartValue(m:ControlMonth?)=m?.takeIf{it.complete}?.metric(r.comparison)?.let{if(percent)it*100 else it}
                    chart(body,"Efficiency trend — Expenses "+unit,r.rows.map{monthLabel(it.month,true)},r.rows.map{chartValue(it)},alert=(r.monthlyChange?:0.0)>0,baseline=chartValue(base),pointLabels=true)
                    add(body,card().apply{
                        addView(label("How are we doing?",16f,true))
                        addView(label("This month: "+unitMoney(current.takeIf{it.complete}?.metric(r.comparison)),20f,true,forest))
                        addView(label("Last month: "+unitMoney(previous?.takeIf{it.complete}?.metric(r.comparison))))
                        addView(label("$baseLabel (starting point): "+unitMoney(base?.takeIf{it.complete}?.metric(r.comparison))))
                        addView(label("Change from last month: "+signed(r.monthlyChange)))
                        addView(label("Change from starting point: "+signed(r.baselineChange)))
                        addView(label("Change from same month last year: "+signed(r.yearOverYearChange)))
                        addView(label(unit+" · Base resets every April, or begins at first use.",12f,false,muted))
                    })
                    add(body,card().apply{
                        addView(label("Are we spending wisely?",16f,true))
                        addView(label(if(r.critical)"Urgent review" else status,16f,true,if(r.state==Health.WORSENING)red else if(r.state==Health.MIXED)0xFF9A5500.toInt() else forest))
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
                    ruleSelector(body,::render)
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
                    val monthly=engine.periods(Scope(ids,first,last),Grain.MONTH).takeLast(12)
                    val captions=monthly.map{monthLabel(YearMonth.from(it.start),true)}
                    chart(body,"Monthly expenses per occupied room per night",captions,monthly.map{it.metrics.takeIf{m->m.complete}?.perOccupiedPaise},pointLabels=true)
                    chart(body,"Monthly expenses for every ₹100 of hotel sales",captions,monthly.map{it.metrics.takeIf{m->m.complete}?.revenuePercent?.times(100)},pointLabels=true)
                    chart(body,"Monthly room occupancy",captions,monthly.map{it.metrics.takeIf{m->m.complete}?.occupancy},unit="pct")
                }else{hero(body,"Kitchen Profit / Loss",money(m.kitchenContribution),"Food sales minus recorded kitchen expenses",m.kitchenContribution<0);tiles(body,"Food sales" to money(m.foodRevenue),"Kitchen expenses" to money(m.kitchenExpense))
                    val currentPeriod=periods.last()
                    val breakdown=snapshot.expenses.filter{it.property in ids&&it.kitchen&&it.date in currentPeriod.start..currentPeriod.end}.groupBy{it.type}.mapValues{it.value.sumOf{e->e.paise}}.toList().sortedByDescending{it.second}
                    add(body,card().apply{addView(label("Kitchen cost breakdown",16f,true));breakdown.take(8).forEach{(name,amount)->addView(row().apply{addView(label(name),LinearLayout.LayoutParams(0,-2,1f));addView(label(money(amount),14f,true))});addView(ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal).apply{max=100;progress=if(m.kitchenExpense>0)(amount.toDouble()/m.kitchenExpense*100).toInt().coerceIn(0,100)else 0;progressTintList=android.content.res.ColorStateList.valueOf(green)})}})
                    chart(body,"Food sales vs Kitchen expenses",recent.map{periodLabel(it.start)},recent.map{if(it.metrics.complete)it.metrics.foodRevenue.toDouble()else null},recent.map{if(it.metrics.complete)it.metrics.kitchenExpense.toDouble()else null})
                    val monthly=engine.periods(Scope(ids,first,last),Grain.MONTH).takeLast(12)
                    chart(body,"Month-wise kitchen profit / loss",monthly.map{monthLabel(YearMonth.from(it.start),true)},monthly.map{if(it.metrics.complete)it.metrics.kitchenContribution.toDouble()else null},pointLabels=true)
                    chart(body,"Month-wise food sales",monthly.map{monthLabel(YearMonth.from(it.start),true)},monthly.map{if(it.metrics.complete)it.metrics.foodRevenue.toDouble()else null})
                    chart(body,"Expenses for every ₹100 of food sales",monthly.map{monthLabel(YearMonth.from(it.start),true)},monthly.map{p->p.metrics.takeIf{it.complete&&it.foodRevenue>0}?.let{it.kitchenExpense.toDouble()/it.foodRevenue*10000}},pointLabels=true)
                    val sales=monthly.map{p->p.metrics.takeIf{it.complete&&it.occupied>0}?.let{it.foodRevenue.toDouble()/it.occupied}}
                    chart(body,"Food Sales Efficiency — Food sales per occupied room per night",monthly.map{monthLabel(YearMonth.from(it.start),true)},sales,pointLabels=true)
                    chart(body,"Room occupancy (monthly)",monthly.map{monthLabel(YearMonth.from(it.start),true)},monthly.map{it.metrics.takeIf{m->m.complete}?.occupancy},unit="pct",pointLabels=true)
                    add(body,card().apply{addView(label("Food sales per occupied room: "+fmt(sales.lastOrNull()),18f,true));addView(label("Occupancy: "+pct(monthly.last().metrics.occupancy)));addView(label("Measures sales, not expenses. Guest mix and prices can affect it.",12f,false,muted))})}

            }
        }
        repaint= { render();scroll.post{scroll.scrollTo(0,0)} }
        render()
    }
    private fun ruleSelector(body:LinearLayout,refresh:()->Unit){
        // Session-only controls. Never persist a sample rule or write to Finance.
        val thresholds=listOf(0,5,10,15,20,25,30)
        add(body,card().apply{
            addView(label("When should we check expenses?",15f,true))
            select(this,"Review when the spending rate rises by more than",thresholds.map{it.toString() to "$it%"},rule.warningPercent.toInt().toString()){
                val warning=it!!.toDouble();rule=Rule(warning,maxOf(warning,rule.criticalPercent));refresh()
            }
            select(this,"Urgent review when the increase is more than",
                (thresholds+listOf(40,50)).filter{it>=rule.warningPercent}.map{it.toString() to "$it%"},rule.criticalPercent.toInt().toString()){
                rule=Rule(rule.warningPercent,it!!.toDouble());refresh()
            }
            addView(label("Rules apply to the rate, not the total bill. Changes are for this reporting session only.",12f,false,muted))
        })
    }

    private fun renderDynamic(body:LinearLayout,ids:Set<String>,first:LocalDate,last:LocalDate,month:YearMonth,refresh:()->Unit){
        add(body,textButton("‹ All controllable expenses"){recordedAll=false;typeId=null;recordedCategory=null;refresh()})
        val eligible=snapshot.expenses.filter{it.property in ids&&it.date<=last&&it.controllable()}
        val cats=eligible.map{it.category}.distinct().sorted()
        if(recordedCategory!=null&&cats.none{it==recordedCategory})recordedCategory=null
        select(body,"Expense category",listOf(null to "All controllable categories")+cats.map{it to it},recordedCategory){recordedCategory=it;typeId=null;refresh()}
        val types=eligible.filter{recordedCategory==null||it.category==recordedCategory}.distinctBy{it.typeId}.sortedBy{it.type}
        if(typeId!=null&&types.none{it.typeId==typeId})typeId=null
        select(body,"Expense type",listOf(null to "All types")+types.map{it.typeId to it.type},typeId){typeId=it;refresh()}
        if(types.isEmpty()){add(body,label("No mapped expenses for the selection.",14f,true,muted));return}
        val filter=Filter(category=recordedCategory,typeId=typeId,controllableOnly=true)
        val scope=Scope(ids,first,last)
        add(body,row().apply{Grain.values().forEach{q->addView(textButton(when(q){Grain.WEEK->"Week";Grain.MONTH->"Month";Grain.YEAR->"FY";Grain.LIFETIME->"Lifetime"},grain==q){grain=q;refresh()},LinearLayout.LayoutParams(0,-2,1f))}})
        val periods=engine.periods(scope,grain,filter)
        val selected=periods.last()
        val recent=periods.takeLast(if(grain==Grain.WEEK)8 else 12)
        hero(body,"Selected expenses",money(selected.metrics.expense),selected.start.format(DateTimeFormatter.ofPattern("d MMM"))+" – "+selected.end.format(DateTimeFormatter.ofPattern("d MMM yyyy"))+(if(!selected.metrics.complete)" · incomplete" else ""))
        chart(body,"Total expense by period",recent.map{periodLabel(it.start)},recent.map{it.metrics.takeIf{m->m.complete}?.expense?.toDouble()},pointLabels=true)
        val months=engine.monthly(scope,filter,rule)
        val c=months.last()
        val april=YearMonth.of(if(month.monthValue>=4)month.year else month.year-1,4)
        val baseline=maxOf(april,YearMonth.from(first))
        val base=months.firstOrNull{YearMonth.from(it.current.start)==baseline}?.current
        fun usable(p:Period?)=p?.takeIf{it.metrics.complete&&it.start.dayOfMonth==1&&it.end==YearMonth.from(it.start).atEndOfMonth()&&it.end.isBefore(LocalDate.now())}?.metrics
        val cur=usable(c.current);val prev=usable(c.previous);val b=usable(base)
        val historical=months.takeLast(maxOf(6,java.time.temporal.ChronoUnit.MONTHS.between(baseline,month).toInt()+1))
        fun room(m:Metrics?)=m?.perOccupiedPaise
        fun revenue(m:Metrics?)=m?.revenuePercent?.times(100)
        fun change(x:Double?,y:Double?)=if(x!=null&&y!=null&&y>0)(x/y-1)*100 else null
        val labels=historical.map{monthLabel(YearMonth.from(it.current.start),true)}
        chart(body,"Efficiency trend — Expenses per occupied room per night",labels,historical.map{room(usable(it.current))},alert=(c.unitChange?:0.0)>0,baseline=room(b),pointLabels=true)
        chart(body,"Efficiency trend — Expenses for every ₹100 of hotel sales",labels,historical.map{revenue(usable(it.current))},alert=(c.revenueRatioChange?:0.0)>0,baseline=revenue(b),pointLabels=true)
        add(body,card().apply{
            addView(label("How are we doing?",16f,true))
            fun comparison(title:String,metric:(Metrics?)->Double?,monthChange:Double?,yearChange:Double?){
                addView(label(title,14f,true))
                addView(label("This month: "+fmt(metric(cur))+"   ·   Last month: "+fmt(metric(prev))))
                addView(label(monthLabel(baseline)+" (starting point): "+fmt(metric(b))))
                addView(label("Last month: "+signed(monthChange)+"  ·  Starting point: "+signed(change(metric(cur),metric(b)))))
                addView(label("Same month last year: "+signed(yearChange),13f,false,muted))
            }
            comparison("Expenses per occupied room per night",::room,c.unitChange,c.yearOverYearUnitChange)
            addView(gap(8))
            comparison("Expenses for every ₹100 of hotel sales",::revenue,c.revenueRatioChange,c.yearOverYearRevenueRatioChange)
            addView(label("Starting point resets every April, or begins at first use.",12f,false,muted))
        })
        add(body,card().apply{
            addView(label("Are we spending wisely?",16f,true))
            val urgent=listOfNotNull(c.unitChange,c.revenueRatioChange).any{it>rule.criticalPercent}
            addView(label(when(c.state){Health.WORSENING->if(urgent)"Urgent review" else "Needs attention";Health.IMPROVING->"Getting better";Health.STABLE->"Within set limit";Health.MIXED->"Check both costs and sales";Health.INSUFFICIENT->"Not enough data"},16f,true,if(c.state==Health.WORSENING)red else forest))
            if(c.state==Health.INSUFFICIENT)addView(label("Complete months, occupied room nights and hotel sales are needed for a fair comparison."))
            else{
                addView(label("For each occupied room per night we spent "+fmt(room(cur))+", compared with "+fmt(room(prev))+" last month. For every ₹100 of hotel sales we spent "+fmt(revenue(cur))+", compared with "+fmt(revenue(prev))+"."))
                if(c.state==Health.WORSENING||c.state==Health.MIXED)addView(label("Review the selected bills and the change in business volume before deciding on corrective action."))
                c.potentialExcessPaise?.takeIf{it>0}?.let{addView(label("Spent more than last month’s rate, adjusted for occupied rooms: "+money(it),14f,true,0xFF9A5500.toInt()))}
                addView(label("A higher spending rate is a reason to investigate, not proof of waste.",12f,false,muted))
            }
        })
        ruleSelector(body,refresh)
    }
    /** Safe offline projection, not profit, spending, consumption or an efficiency calculation. */
    private fun renderRecorded(body:LinearLayout, refresh:()->Unit){
        add(body,card().apply{
            addView(label("Recorded bills only",13f,true,forest))
            addView(label(snapshot.unavailableReason,12f,false,muted))
        })
        val ledger=snapshot.recorded
        if(ledger==null||!ledger.hasRows){add(body,label("No recorded bills available.",15f,true,muted));return}
        val propertyOptions=ledger.propertyNames + snapshot.pms?.propertyNames.orEmpty()
        if(!snapshot.fixedPropertyScope&&propertyOptions.isNotEmpty())select(body,"Property",listOf(null to "All properties")+propertyOptions.toList(),property){
            property=it;typeId=null;recordedCategory=null;refresh()
        }
        val current=YearMonth.from(ledger.asOf)
        val first=ledger.firstMonth?:current
        val months=generateSequence(current){it.minusMonths(1).takeIf{m->m>=first}}.take(120).toList()
        val month=selectedMonth?.takeIf{it in months}?:current
        select(body,"Month",months.map{it.toString() to it.format(DateTimeFormatter.ofPattern("MMM yyyy",Locale.ENGLISH))},month.toString()){
            selectedMonth=YearMonth.parse(it!!);refresh()
        }
        fun totalTrend(g:ControlGroup?, filter:String?, category:String?, q:Grain=Grain.MONTH):List<RecordedPeriod> =
            ledger.periods(q,month,g,filter,category,propertyId=property,dashboardScope=true)
        fun showTrend(rows:List<RecordedPeriod>,title:String,q:Grain){
            val last=rows.last()
            hero(body,title,money(last.amount),"${last.count} recorded bills · ${last.start.format(DateTimeFormatter.ofPattern("d MMM"))} – ${last.end.format(DateTimeFormatter.ofPattern("d MMM yyyy"))}")
            chart(body,"Bill amount by period",rows.map{r->when(q){
                Grain.WEEK->r.start.format(DateTimeFormatter.ofPattern("dd/MM"))
                Grain.MONTH->r.start.format(DateTimeFormatter.ofPattern("MMM yy"))
                Grain.YEAR->"FY "+r.start.year.toString().takeLast(2)+"–"+(r.start.year+1).toString().takeLast(2)
                Grain.LIFETIME->"Covered history"
            }},rows.map{it.amount?.toDouble()})
            add(body,label(if(q==Grain.WEEK)"By bill date, not payment date." else "By accounting period, not payment date. Gaps mean no records.",12f,false,muted))
        }
        if(page==0||page==1){
            add(body,row().apply{Grain.values().forEach{q->addView(textButton(when(q){Grain.WEEK->"Week";Grain.MONTH->"Month";Grain.YEAR->"FY";Grain.LIFETIME->"Lifetime"},grain==q){grain=q;refresh()},LinearLayout.LayoutParams(0,-2,1f))}})
            val g=if(page==1)ControlGroup.KITCHEN else null
            showTrend(totalTrend(g,null,null,grain),if(page==1)"Identified kitchen bills" else "Total bills recorded",grain)
            if(page==1 && ledger.unclassified>0) add(body,label("Some bills are not classified by department yet.",12f,false,muted))
            add(body,card().apply{
                addView(label(if(page==1)"Kitchen Profit / Loss" else "Business Profit / Loss",16f,true))
                addView(label("Not available yet. Sales and actual costs must be connected first.",14f,false,muted))
                if(page==1)addView(label("Food sales per occupied room: sales and room occupancy are needed.",12f,false,muted))
            })
            return
        }
        val g=group
        if(g==null&&!recordedAll){
            if(ledger.outsideControlGroups>0)add(body,label("${ledger.outsideControlGroups} bills are outside these cost groups.",12f,false,muted))
            ControlGroup.values().forEach{item->
                val rows=totalTrend(item,null,null)
                add(body,card().apply{
                    addView(row().apply{addView(label(item.title,16f,true),LinearLayout.LayoutParams(0,-2,1f));addView(label(money(rows.last().amount),14f,true,forest));addView(label(" ›",20f,true,forest))})
                    addView(label("Identified bills · efficiency not available yet",12f,false,muted))
                    addView(Plot(rows.map{""},rows.map{it.amount?.toDouble()},null,"money",false,false),LinearLayout.LayoutParams(-1,dp(64)))
                    setOnClickListener{group=item;typeId=null;recordedCategory=null;refresh()}
                })
            }
            add(body,textButton("Analyse by expense type or category"){recordedAll=true;typeId=null;recordedCategory=null;refresh()})
            return
        }
        add(body,textButton("‹ All expense groups"){group=null;recordedAll=false;typeId=null;recordedCategory=null;refresh()})
        val cats=ledger.categories(g,property,true)
        if(cats.isNotEmpty())select(body,"Expense category",listOf(null to "All categories")+cats.map{it to it},recordedCategory){recordedCategory=it;typeId=null;refresh()}
        val types=ledger.types(g,property,true).filter{recordedCategory==null||it.category==recordedCategory}
        if(types.isNotEmpty())select(body,"Expense type",listOf(null to "All types")+types.map{it.id to it.label},typeId){typeId=it;refresh()}
        add(body,row().apply{Grain.values().forEach{q->addView(textButton(when(q){Grain.WEEK->"Week";Grain.MONTH->"Month";Grain.YEAR->"FY";Grain.LIFETIME->"Lifetime"},grain==q){grain=q;refresh()},LinearLayout.LayoutParams(0,-2,1f))}})
        showTrend(totalTrend(g,typeId,recordedCategory,grain),"Recorded bills",grain)
        add(body,card().apply{
            addView(label("Are we spending wisely?",16f,true))
            addView(label("Not enough verified data",16f,true,muted))
            addView(label("Recorded bills alone cannot establish cost efficiency or waste. No alert or saving estimate is calculated.",13f,false,muted))
        })
    }
    private fun periodLabel(d:LocalDate)=when(grain){Grain.YEAR->"FY "+(if(d.monthValue>=4)d.year else d.year-1).toString().takeLast(2)+"–"+(if(d.monthValue>=4)d.year+1 else d.year).toString().takeLast(2);Grain.WEEK->d.format(DateTimeFormatter.ofPattern("dd/MM"));Grain.LIFETIME->"All time";else->monthLabel(YearMonth.from(d),true)}
    private fun monthLabel(m:YearMonth,short:Boolean=false)=m.format(DateTimeFormatter.ofPattern(if(short)"MMM yy" else "MMM yyyy",Locale.ENGLISH))
}

