package com.example.bookingregister.finance.pms

import java.time.LocalDate
import java.time.YearMonth

internal data class PmsPersonTerm(val effective:YearMonth,val monthly:Long,val rest:Int,val payDay:Int)
internal data class PmsExitReview(val companyDays:Int,val companyAmount:Long,val unresolved:Int,val noticeCompleted:Boolean,val reason:String)
internal data class PmsPerson(val id:String,val name:String,val role:String,val department:String,val joined:LocalDate,val exit:LocalDate?,val revision:Long,val terms:List<PmsPersonTerm>,val exitReview:PmsExitReview?=null) {
    fun term(period:YearMonth)=terms.lastOrNull { it.effective<=period }
}
internal data class PmsContractTerm(val effective:YearMonth,val amount:Long,val mode:String,val rate:Int,val day:Int,val propertyGst:String,val landlordStatus:String)
internal data class PmsContract(val id:String,val name:String,val department:String,val typeCode:String,val revision:Long,val terms:List<PmsContractTerm>,val lastMonth:YearMonth?, val vendorId: String? = null) {
    fun term(period:YearMonth)=if(lastMonth!=null&&period>lastMonth)null else terms.lastOrNull { it.effective<=period }
}
internal data class PmsSalaryAllocation(val id:String,val amount:Long,val allocatedOn:LocalDate?)
internal data class PmsCharge(val id:String,val kind:String,val sourceId:String,val name:String,val department:String,val typeCode:String,val period:YearMonth,
    val date:LocalDate,val amount:Long,val paid:Long,val government:Long,val governmentPaid:Long,val allocated:Long,val unusedCredits:Int=0,val unresolvedDays:Int=0,val taxMode:String="NONE",val taxSeparate:Boolean=false,val base:Long?=null,val dueDate:LocalDate=date,val salaryAllocations:List<PmsSalaryAllocation> = emptyList(),val salaryBase:Long?=null,val salaryAdjustment:Long?=null) {
    val isTax get()=kind=="LEASE_TAX"
    val legacyBundledTax get()=kind=="FIXED"&&!taxSeparate&&taxMode=="LANDLORD_GST"
    val expenseAmount get()=if(isTax)0L else if(legacyBundledTax)base?:amount else amount
    val gross get()=Math.addExact(amount,government)
    val due get()=amount-paid
    val governmentDue get()=government-governmentPaid
}
internal data class PmsAdvance(val id:String,val sourceId:String,val name:String,val date:LocalDate,val amount:Long,val available:Long,val method:String,val reversedOn:LocalDate?=null,val reversalReason:String="")
internal data class PmsPeoplePayment(val id:String,val chargeId:String,val sourceId:String,val name:String,val party:String,val date:LocalDate,val amount:Long,val method:String,val groupId:String?=null,val groupAmount:Long?=null,val reversedOn:LocalDate?=null,val reversalReason:String="",
    val vendorBatchId: String? = null, val vendorBatchAmount: Long? = null, val reference: String = "", val vendorAdvanceId: String? = null)
internal data class PmsBonus(val id:String,val sourceId:String,val period:YearMonth,val date:LocalDate,val title:String,val amount:Long,val active:Boolean,val reason:String,val voidReason:String)
internal data class PmsManualLeave(val revision:Long,val nonWorking:Int,val approvedExtra:Int,val reason:String)
internal data class PmsAttendance(val sourceId:String,val period:YearMonth,val days:Map<LocalDate,String>,val approvedExtraPaid:Int=0,val approvalReason:String="",val manualLeave:PmsManualLeave?=null)
internal data class PmsSalaryDraft(val sourceId:String,val period:YearMonth,val revision:Long,val absence:Int,val extra:Int,val adjustment:Long,val gross:Long,val reason:String)
internal data class PmsPeopleSnapshot(val employees:List<PmsPerson>,val contracts:List<PmsContract>,val charges:List<PmsCharge>,val advances:List<PmsAdvance>,val payments:List<PmsPeoplePayment>,val food:Map<LocalDate,Long>,val attendance:List<PmsAttendance> = emptyList(),val bonuses:List<PmsBonus> = emptyList(),val salaryDrafts:List<PmsSalaryDraft> = emptyList()) {
    fun leaveMonths(e:PmsPerson,today:LocalDate=LocalDate.now())=attendance.filter { it.sourceId==e.id }.mapNotNull { record ->
        val first=maxOf(e.joined,record.period.atDay(1))
        val last=minOf(e.exit?:record.period.atEndOfMonth(),record.period.atEndOfMonth())
        val term=e.term(record.period)
        if(first>last||last>today||term==null)return@mapNotNull null
        val covered=(first.toEpochDay()..last.toEpochDay()).map(LocalDate::ofEpochDay)
        if(!covered.all{record.days[it] in listOf("P","A")})return@mapNotNull null
        val absent=covered.count{record.days[it]=="A"}
        val base=FinanceLeaveBankPolicy.month(record.period,e.joined,e.exit,term.rest,absent,0)
        FinanceLeaveBankPolicy.month(record.period,e.joined,e.exit,term.rest,absent,minOf(record.approvedExtraPaid,base.unresolvedExtra))
    }
    /** Old staging records did not contain allocation dates: do not guess a historical balance. */
    fun employeeAdvancesAsOf(asOf:LocalDate):List<PmsAdvance>?{
        val allocations=charges.flatMap{it.salaryAllocations}
        val relevant=advances.filter{it.date<=asOf&&(it.reversedOn==null||it.reversedOn>asOf)}
        if(relevant.any{a->allocations.filter{it.id==a.id}.sumOf{it.amount}!=a.amount-a.available||allocations.any{it.id==a.id&&it.allocatedOn==null}})return null
        return relevant.map{a->a.copy(available=a.amount-allocations.filter{it.id==a.id&&it.allocatedOn!!<=asOf}.sumOf{it.amount})}.filter{it.available>0}
    }
    fun payeePlan(sourceId:String,d:LocalDate,amount:Long)=com.example.bookingregister.finance.dev.FinancePayeeAllocationPolicy.plan(
        charges.filter{it.sourceId==sourceId&&!it.isTax&&it.date<=d}.map{com.example.bookingregister.finance.dev.FinancePayeeAllocationPolicy.OpenBill(it.id,it.date.toString(),it.dueDate.toString(),it.due)},amount)
    fun reconciles():Boolean {
        if(payments.any{(it.groupId==null)!=(it.groupAmount==null)})return false
        if(payments.filter{it.groupId!=null}.groupBy{it.groupId}.values.any{g->g.sumOf{it.amount}!=g.first().groupAmount||g.any{it.sourceId!=g.first().sourceId||it.party!="PAYEE"||it.date!=g.first().date||it.groupAmount!=g.first().groupAmount||it.reversedOn!=g.first().reversedOn}})return false
        val byCharge=charges.associateBy { it.id }
        if(payments.any { p->p.amount<=0||byCharge[p.chargeId]?.sourceId!=p.sourceId||p.party !in listOf("PAYEE","GOVERNMENT") })return false
        if (payments.any { p -> p.vendorAdvanceId != null && (p.party != "PAYEE" || p.groupId != null ||
                p.vendorBatchId != null || p.reversedOn != null || byCharge[p.chargeId]?.kind != "FIXED") }) return false
        return charges.all { c->
            val pay=payments.filter { it.chargeId==c.id&&it.reversedOn==null }
            c.amount>=0&&c.government>=0&&c.paid in 0..c.amount&&c.governmentPaid in 0..c.government&&c.allocated in 0..c.paid&&
                pay.filter { it.party=="PAYEE" }.sumOf { it.amount }+c.allocated==c.paid&&
                pay.filter { it.party=="GOVERNMENT" }.sumOf { it.amount }==c.governmentPaid
        }&&advances.all { it.available in 0..it.amount }&&
            advances.groupBy { it.sourceId }.all { (id,a)->a.sumOf { it.amount-it.available }==charges.filter { it.sourceId==id }.sumOf { it.allocated } }&&
            charges.filter { it.allocated>0 }.all { c->advances.any { it.sourceId==c.sourceId } }
    }
    companion object {
        private fun Map<*,*>.s(k:String)=PmsPurchaseDecode.str(this,k)
        private fun Map<*,*>.n(k:String)=PmsPurchaseDecode.long(this,k)
        private fun Map<*,*>.rows(k:String)=PmsPurchaseDecode.list(this,k)
        fun decode(raw:Any?):PmsPeopleSnapshot {
            val r=PmsPurchaseDecode.map(raw)
            return PmsPeopleSnapshot(
                r.rows("employees").map { e->PmsPerson(e.s("id"),e.s("name"),e.s("role"),e.s("department"),LocalDate.parse(e.s("joined")),e.s("exit").takeIf { it.isNotBlank() }?.let { LocalDate.parse(it) },e.n("revision"),
                    e.rows("terms").map { t->PmsPersonTerm(YearMonth.parse(t.s("effective")),t.n("monthly"),t.n("rest").toInt(),t.n("payDay").toInt()) },
                    (e["exitReview"] as? Map<*,*>)?.let{r->PmsExitReview(r.n("companyDays").toInt(),r.n("companyAmount"),r.n("unresolved").toInt(),r["noticeCompleted"]==true,r.s("reason"))}) },
                r.rows("contracts").map { e->PmsContract(e.s("id"),e.s("name"),e.s("department"),e.s("typeCode"),e.n("revision"),
                    e.rows("terms").map { t->PmsContractTerm(YearMonth.parse(t.s("effective")),t.n("amount"),t.s("mode"),t.n("rate").toInt(),t.n("day").toInt(),t.s("propertyGst"),t.s("landlordStatus")) },(e["lastMonth"] as? String)?.takeIf{it.isNotBlank()}?.let{YearMonth.parse(it)}, (e["vendorId"] as? String)?.takeIf { it.isNotBlank() }) },
                r.rows("charges").map { c->PmsCharge(c.s("id"),c.s("kind"),c.s("sourceId"),c.s("name"),c.s("department"),c.s("typeCode"),YearMonth.parse(c.s("period")),LocalDate.parse(c.s("date")),c.n("amount"),c.n("paid"),c.n("government"),c.n("governmentPaid"),(c["allocated"] as? Number)?.toLong()?:0L,((c["calculation"] as? Map<*,*>)?.get("unused") as? Number)?.toInt()?:0,((c["calculation"] as? Map<*,*>)?.get("unresolved") as? Number)?.toInt()?:0,(c["taxMode"] as? String)?:"NONE",c["taxSeparate"]==true,(c["base"] as? Number)?.toLong(),(c["dueDate"] as? String)?.let(LocalDate::parse)?:LocalDate.parse(c.s("date")),
                    (if(c["allocations"]==null)emptyList() else c.rows("allocations")).map{a->PmsSalaryAllocation(a.s("id"),a.n("amount"),(a["allocatedOn"] as? String)?.let(LocalDate::parse))},((c["calculation"] as? Map<*,*>)?.get("base") as? Number)?.toLong(),((c["calculation"] as? Map<*,*>)?.get("adjustment") as? Number)?.toLong()) },
                r.rows("advances").map { a->PmsAdvance(a.s("id"),a.s("sourceId"),a.s("name"),LocalDate.parse(a.s("date")),a.n("amount"),a.n("available"),a.s("method"),(a["reversedOn"] as? String)?.let(LocalDate::parse),(a["reversalReason"] as? String).orEmpty()) },
                r.rows("payments").map { p->PmsPeoplePayment(p.s("id"),p.s("chargeId"),p.s("sourceId"),p.s("name"),p.s("party"),LocalDate.parse(p.s("date")),p.n("amount"),p.s("method"),p["groupId"] as? String,(p["groupAmount"] as? Number)?.toLong(),(p["reversedOn"] as? String)?.let(LocalDate::parse),(p["reversalReason"] as? String).orEmpty(),
                    p["vendorBatchId"] as? String, (p["vendorBatchAmount"] as? Number)?.toLong(), (p["reference"] as? String).orEmpty(), p["vendorAdvanceId"] as? String) },
                PmsPurchaseDecode.map(r["foodByDate"]).entries.associate { (k,v)->LocalDate.parse(k as String) to (v as Number).toLong() },
                (if(r["attendance"]==null) emptyList() else r.rows("attendance")).map { a->
                    PmsAttendance(a.s("sourceId"),YearMonth.parse(a.s("period")),PmsPurchaseDecode.map(a["days"]).entries.associate { (k,v)->LocalDate.parse(k as String) to (v as String) },(a["approvedExtraPaid"] as? Number)?.toInt()?:0,(a["approvalReason"] as? String).orEmpty(),(a["manualLeave"] as? Map<*,*>)?.let{m->PmsManualLeave(m.n("revision"),m.n("nonWorking").toInt(),m.n("approvedExtra").toInt(),m.s("reason"))})
                },
                (if(r["bonuses"]==null) emptyList() else r.rows("bonuses")).map { b->
                    PmsBonus(b.s("id"),b.s("sourceId"),YearMonth.parse(b.s("period")),LocalDate.parse(b.s("date")),b.s("title"),b.n("amount"),b["active"]==true,b.s("reason"),b.s("voidReason"))
                },
                (if(r["salaryDrafts"]==null) emptyList() else r.rows("salaryDrafts")).map { d->
                    val c=PmsPurchaseDecode.map(d["calculation"])
                    PmsSalaryDraft(d.s("sourceId"),YearMonth.parse(d.s("period")),d.n("revision"),c.n("absence").toInt(),c.n("extra").toInt(),c.n("adjustment"),c.n("gross"),d.s("reason"))
                }
            ).also { check(it.reconciles()) { "Finance balances are not reconciled" } }
        }
    }
}
