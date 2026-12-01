package com.bookingregister.reporting

import java.time.LocalDate
import java.time.YearMonth
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters

/** A payable-register projection, never an incurred-expense, consumption or P&L input. */
data class RecordedBill(
    val id:String, val billDate:LocalDate, val accountingMonth:YearMonth, val paise:Long,
    val source:String, val department:String, val typeId:String?=null,
    val typeLabel:String?=null, val category:String?=null, val propertyId:String?=null
)
data class RecordedPeriod(val start:LocalDate,val end:LocalDate,val amount:Long?,val count:Int)
data class RecordedType(val id:String,val label:String,val category:String)
class RecordedLedger(bills:List<RecordedBill>, val asOf:LocalDate, val propertyNames:Map<String,String> = emptyMap()) {
    private val rows=bills.toList()
    internal fun projectionRows()=rows.toList()
    init {
        require(rows.distinctBy{it.id}.size==rows.size) {"Duplicate payable ID"}
        require(rows.all{it.id.isNotBlank()&&it.paise>0})
    }
    private val lookup=buildMap<String,ControlGroup> {
        listOf("HE0201","HE0202","HE0203","HE0204","HE0205","HE0301","HE0302","HE0303","HE0304","HE0305","HE0306","HE0307","HE0309","HE0310","HE0604").forEach{put(it,ControlGroup.KITCHEN)}
        (1..11).forEach{put("HE04"+it.toString().padStart(2,'0'),ControlGroup.HOUSEKEEPING)}
        listOf("HE0601","HE0602","HE0603","HE0605","HE0607","HE0608","HE0609").forEach{put(it,ControlGroup.UTILITIES)}
        (1..13).forEach{put("HE01"+it.toString().padStart(2,'0'),ControlGroup.STAFF_WELFARE)}
        put("HE1402",ControlGroup.STAFF_WELFARE)
        (1..16).filter{it!=11}.forEach{put("HE07"+it.toString().padStart(2,'0'),ControlGroup.MAINTENANCE)}
    }
    // Control groups are a subset of the expense master, not the definition of a
    // classified expense. Lease and other fixed costs may have no control group.
    // No classification is inferred from a vendor, purchase title or current item group.
    fun group(b:RecordedBill):ControlGroup?=when {
        b.source=="PAYROLL"->ControlGroup.STAFF_WELFARE
        b.typeId=="HE0604" && b.department!="Kitchen"->null
        else->b.typeId?.let{lookup[it]}
    }
    fun type(b:RecordedBill):RecordedType?=when {
        b.typeId!=null && b.typeLabel!=null && b.category!=null->RecordedType(b.typeId,b.typeLabel,b.category)
        b.source=="PAYROLL"->RecordedType("payroll:"+b.department, "Payroll · "+b.department.ifBlank{"Unassigned"}, "Staff Expenses")
        else->null
    }
    private val valid=rows.filter{!it.billDate.isAfter(asOf)&&it.accountingMonth<=YearMonth.from(asOf)}
    /** Read-only bill projection for dashboard totals; accounting periods are not cash dates. */
    internal fun dashboardRows(start:LocalDate,end:LocalDate,byBillDate:Boolean,propertyId:String?=null):List<RecordedBill> =
        valid.filter { b -> (propertyId==null || b.propertyId==propertyId) &&
            (if(byBillDate) b.billDate in start..end
            else b.accountingMonth in YearMonth.from(start)..YearMonth.from(end)) }
    val firstMonth:YearMonth? get()=valid.minOfOrNull{it.accountingMonth}
    fun hasCategory(b:RecordedBill):Boolean = !b.category.isNullOrBlank() || type(b)!=null
    fun expenseCategory(b:RecordedBill):String = b.category?.takeIf{it.isNotBlank()} ?: type(b)?.category ?:
        if(b.source=="PO") "Purchase invoices · allocation pending" else "Classification pending"
    val unclassified:Int get()=valid.count{!hasCategory(it)}
    val outsideControlGroups:Int get()=valid.count{group(it)==null}
    val hasRows:Boolean get()=valid.isNotEmpty()
    internal fun dashboardKitchen(b:RecordedBill):Boolean =
        b.department.equals("Kitchen",true) || (b.department.isBlank() && group(b)==ControlGroup.KITCHEN)
    private fun matchesGroup(b:RecordedBill,g:ControlGroup?,dashboardScope:Boolean) =
        g==null || (if(dashboardScope&&g==ControlGroup.KITCHEN)dashboardKitchen(b) else group(b)==g)
    fun types(g:ControlGroup?=null,propertyId:String?=null,dashboardScope:Boolean=false):List<RecordedType> =
        valid.filter{(propertyId==null||it.propertyId==propertyId)&&matchesGroup(it,g,dashboardScope)}.mapNotNull(::type).distinctBy{it.id}.sortedBy{it.label}
    fun categories(g:ControlGroup?=null,propertyId:String?=null,dashboardScope:Boolean=false):List<String> =
        valid.filter{(propertyId==null||it.propertyId==propertyId)&&matchesGroup(it,g,dashboardScope)&&hasCategory(it)}
            .map(::expenseCategory).distinct().sorted()
    fun periods(grain:Grain, month:YearMonth=YearMonth.from(asOf), group:ControlGroup?=null,
                typeId:String?=null, category:String?=null, count:Int=6, propertyId:String?=null, dashboardScope:Boolean=false):List<RecordedPeriod> {
        require(count in 1..120 && month<=YearMonth.from(asOf))
        val anchor=minOf(month.atEndOfMonth(),asOf)
        val endStart=when(grain){
            Grain.WEEK->anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            Grain.MONTH->month.atDay(1)
            Grain.YEAR->LocalDate.of(if(month.monthValue>=4)month.year else month.year-1,4,1)
            Grain.LIFETIME->firstMonth?.atDay(1)?:anchor
        }
        val filtered=valid.filter{(propertyId==null||it.propertyId==propertyId)&&matchesGroup(it,group,dashboardScope)&&(typeId==null||type(it)?.id==typeId)&&(category==null||expenseCategory(it)==category)}
        return (if(grain==Grain.LIFETIME)listOf(0)else(count-1 downTo 0).toList()).map{offset->
            val start=when(grain){Grain.WEEK->endStart.minusWeeks(offset.toLong());Grain.MONTH->endStart.minusMonths(offset.toLong());Grain.YEAR->endStart.minusYears(offset.toLong());Grain.LIFETIME->endStart}
            val end=minOf(anchor,when(grain){Grain.WEEK->start.plusDays(6);Grain.MONTH->start.plusMonths(1).minusDays(1);Grain.YEAR->start.plusYears(1).minusDays(1);Grain.LIFETIME->anchor})
            val selected=filtered.filter{b->if(grain==Grain.WEEK)b.billDate in start..end else b.accountingMonth in YearMonth.from(start)..YearMonth.from(end)}
            RecordedPeriod(start,end,selected.takeIf{it.isNotEmpty()}?.map{it.paise}?.checkedSum(),selected.size)
        }
    }
}

