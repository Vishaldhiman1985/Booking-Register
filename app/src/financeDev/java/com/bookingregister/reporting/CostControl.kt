package com.bookingregister.reporting

import java.time.LocalDate
import java.time.YearMonth

enum class ControlGroup(val title:String,val basis:String) {
    KITCHEN("Kitchen","Expenses for every ₹100 of food sales"),
    HOUSEKEEPING("Housekeeping","Expenses per occupied room per night"),
    UTILITIES("Utilities","Expenses per occupied room per night"),
    STAFF_WELFARE("Staff & Manpower Efficiency","Expenses for every ₹100 of hotel sales"),
    MAINTENANCE("Maintenance","Expenses for every ₹100 of hotel sales")
}
enum class ComparisonBasis(val unit:String,val percent:Boolean){
    FOOD("for every ₹100 of food sales",true), OCCUPIED("per occupied room per night",false),
    REVENUE("for every ₹100 of hotel sales",true), STAFF("per staff day",false),
    ROOM_SALES("for every ₹100 of room sales",true), BUDGET("for every ₹100 of approved maintenance payroll budget",true);
    fun denominator(m:ControlMonth):Long?=when(this){
        FOOD->m.foodRevenue; OCCUPIED->m.occupied; REVENUE->m.revenue; STAFF->m.staffDays;
        ROOM_SALES->m.roomRevenue; BUDGET->m.payrollBudget
    }
    companion object { fun forGroup(g:ControlGroup)=when(g){
        ControlGroup.KITCHEN->FOOD; ControlGroup.HOUSEKEEPING,ControlGroup.UTILITIES->OCCUPIED; else->REVENUE
    } }
}
data class ControlMonth(val month:YearMonth,val expense:Long,val occupied:Long,val revenue:Long,
    val foodRevenue:Long,val available:Long,val staffDays:Long?,val complete:Boolean,val roomRevenue:Long?=null,val payrollBudget:Long?=null) {
    val perRoom:Double? get()=divide(expense,occupied)
    val revenueShare:Double? get()=divide(expense,revenue)?.times(100)
    val foodShare:Double? get()=divide(expense,foodRevenue)?.times(100)
    val perStaff:Double? get()=staffDays?.let{divide(expense,it)}
    fun metric(group:ControlGroup):Double?=metric(ComparisonBasis.forGroup(group))
    fun metric(basis:ComparisonBasis):Double?=basis.denominator(this)?.let{divide(expense,it)}?.times(if(basis.percent)100 else 1)
    private fun divide(n:Long,d:Long)=if(d>0)n.toDouble()/d else null
}
data class ControlResult(val group:ControlGroup,val rows:List<ControlMonth>,val monthlyChange:Double?,
    val baselineChange:Double?,val revenueChange:Double?,val state:Health,val reviewVariance:Long?,val critical:Boolean,val baselineMonth:YearMonth?=null,val comparison:ComparisonBasis=ComparisonBasis.forGroup(group),val yearOverYearChange:Double?=null)
class CostControl(private val days:List<Day>,private val expenses:List<Expense>,private val today:LocalDate=LocalDate.now()){
    init{
        require(days.distinctBy{it.property to it.date}.size==days.size)
        require(expenses.distinctBy{it.id}.size==expenses.size)
        require(days.all{it.available>=0 && it.occupied in 0..it.available && (it.staffDays==null||it.staffDays>=0)})
        require(expenses.all{it.paise>=0})
        require(expenses.none{it.typeId=="__all_salaries__"}) { "Reserved reporting type ID" }
        require(days.all{(it.roomRevenuePaise==null||it.roomRevenuePaise>=0) && (it.maintenancePayrollBudgetPaise==null||it.maintenancePayrollBudgetPaise>=0)})
        // A type cannot silently switch comparison basis between periods or properties.
        require(expenses.filter{it.controlGroup==ControlGroup.STAFF_WELFARE}
            .groupBy{it.typeId}.values.all{rows->rows.map{it.staffBasis?:ComparisonBasis.STAFF}.distinct().size<=1}) { "Conflicting staff comparison mapping" }
    }
    // Explicit source mapping only. An expense may belong to one control group, never two.
    private fun eligible(e:Expense,g:ControlGroup)=e.controlGroup==g && e.kind!=CostKind.UNKNOWN && (e.kind!=CostKind.FIXED || (g==ControlGroup.STAFF_WELFARE && e.staffBasis!=null))
    fun types(properties:Set<String>,group:ControlGroup,category:String?=null):List<Pair<String,String>> =
        (if(group==ControlGroup.STAFF_WELFARE && expenses.any{it.property in properties && eligible(it,group) && (category==null||it.category==category) && it.kind==CostKind.FIXED})listOf("__all_salaries__" to "All permanent salaries")else emptyList()) +
        expenses.filter{it.property in properties && eligible(it,group) && (category==null||it.category==category)}.distinctBy{it.typeId}.map{it.typeId to it.type}.sortedBy{it.second}
    fun categories(properties:Set<String>,group:ControlGroup)=expenses.filter{it.property in properties&&eligible(it,group)}.map{it.category}.distinct().sorted()
    fun report(properties:Set<String>,end:YearMonth,group:ControlGroup,typeId:String?=null,
               rule:Rule=Rule(),months:Int=6,category:String?=null):ControlResult{
        require(properties.isNotEmpty()&&months in 2..120)
        val selected=expenses.filter{it.property in properties && YearMonth.from(it.date)<=end && !it.date.isAfter(today) && eligible(it,group) && (category==null||it.category==category) && (typeId==null||it.typeId==typeId||(typeId=="__all_salaries__"&&it.kind==CostKind.FIXED))}
        val basis=if(group==ControlGroup.STAFF_WELFARE && typeId!=null && typeId!="__all_salaries__") selected.map{it.staffBasis?:ComparisonBasis.STAFF}.distinct().singleOrNull()?:ComparisonBasis.REVENUE else ComparisonBasis.forGroup(group)
        val financialApril=YearMonth.of(if(end.monthValue>=4)end.year else end.year-1,4)
        val firstUse=days.filter{it.property in properties && YearMonth.from(it.date)<=end}.minOfOrNull{YearMonth.from(it.date)}
        val baseline=firstUse?.let{maxOf(it,financialApril)}
        val historyMonths=maxOf(months,baseline?.let{java.time.temporal.ChronoUnit.MONTHS.between(it,end).toInt()+1}?:months)
        fun monthRow(ym:YearMonth):ControlMonth{
            val d=days.filter{it.property in properties && YearMonth.from(it.date)==ym && !it.date.isAfter(today)}
            val e=expenses.filter{it.property in properties && YearMonth.from(it.date)==ym && !it.date.isAfter(today) && eligible(it,group) && (category==null||it.category==category) && (typeId==null||it.typeId==typeId||(typeId=="__all_salaries__"&&it.kind==CostKind.FIXED))}
            return ControlMonth(ym,e.map{it.paise}.checkedSum(),d.map{it.occupied.toLong()}.checkedSum(),d.map{it.revenuePaise}.checkedSum(),d.map{it.foodRevenuePaise}.checkedSum(),d.map{it.available.toLong()}.checkedSum(),
                if(d.isNotEmpty()&&d.all{it.staffDays!=null})d.map{it.staffDays!!}.checkedSum()else null,
                ym.atEndOfMonth().isBefore(today)&&d.size==ym.lengthOfMonth()*properties.size&&d.all{it.complete},
                if(d.isNotEmpty()&&d.all{it.roomRevenuePaise!=null})d.map{it.roomRevenuePaise!!}.checkedSum()else null,
                if(d.isNotEmpty()&&d.all{it.maintenancePayrollBudgetPaise!=null})d.map{it.maintenancePayrollBudgetPaise!!}.checkedSum()else null)
        }
        val rows=(historyMonths-1 downTo 0).map{monthRow(end.minusMonths(it.toLong()))}
        val cur=rows.last();val prev=rows[rows.lastIndex-1]
        fun change(a:ControlMonth,b:ControlMonth):Double? {
            val x=a.metric(basis);val y=b.metric(basis)
            return if(a.complete&&b.complete&&x!=null&&y!=null&&y>0)(x-y)/y*100 else null
        }
        val delta=if(typeId!=null && selected.isEmpty())null else change(cur,prev)
        val first=rows.firstOrNull{it.month==baseline}
        val trend=first?.takeIf{it.month!=cur.month}?.let{change(cur,it)}
        val revenueDelta=if(cur.complete&&prev.complete&&cur.revenueShare!=null&&prev.revenueShare?.let{it>0}==true)
            (cur.revenueShare!!-prev.revenueShare!!)/prev.revenueShare!!*100 else null
        val state=when{
            delta==null->Health.INSUFFICIENT
            delta>rule.warningPercent->Health.WORSENING
            delta< -rule.warningPercent->Health.IMPROVING
            else->Health.STABLE
        }
        val expected=basis.denominator(cur)?.let{d->prev.metric(basis)?.times(d)?.div(if(basis.percent)100 else 1)}
        return ControlResult(group,rows,delta,trend,revenueDelta,state,
            if(delta!=null&&expected!=null)maxOf(0L,kotlin.math.round(cur.expense-expected).toLong())else null,
            delta!=null&&delta>rule.criticalPercent,baseline,basis,change(cur,monthRow(end.minusYears(1))))
    }
}
