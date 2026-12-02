package com.example.bookingregister.finance.pms

import com.example.bookingregister.finance.domain.FinanceV24AuditPolicy as Policy
import com.example.bookingregister.finance.dev.FinanceGlobalCatalogDefaults
import com.bookingregister.reporting.PmsReportSource
import java.time.LocalDate
import java.time.YearMonth

internal data class PmsAuditReceipt(val fingerprint:String,val token:String,val reviewer:String,val note:String,val blockers:Int,val reviews:Int,val recordedAt:Long)
internal data class PmsAuditEvidence(val token:String,val locked:Boolean,val receipts:List<PmsAuditReceipt>){
    companion object {
        fun decode(raw:Any?):PmsAuditEvidence{
            val d=PmsPurchaseDecode;val m=d.map(raw)
            return PmsAuditEvidence(d.str(m,"token"),d.flag(m,"locked"),d.list(m,"reviews").map{
                PmsAuditReceipt(d.str(it,"fingerprint"),d.str(it,"token"),d.str(it,"reviewer"),d.str(it,"note"),d.long(it,"blockers").toInt(),d.long(it,"reviews").toInt(),d.long(it,"recordedAt"))
            })
        }
    }
}
internal object PmsAuditReview {
    fun report(month:YearMonth,ledger:PmsLedgerSnapshot,people:PmsPeopleSnapshot,pms:PmsReportSource,property:String,
               orders:List<PmsPurchaseOrder>?,stock:PmsStockValuation?,tax:List<PmsTaxDocument>,assignments:PmsBridgeAssignments,
               evidence:PmsAuditEvidence,today:LocalDate):Policy.Report {
        val period=month.toString()
        val issues=mutableListOf<Policy.Issue>()
        fun review(code:String,detail:String){issues+=Policy.Issue(Policy.Severity.REVIEW,code,detail)}
        fun blocker(code:String,detail:String){issues+=Policy.Issue(Policy.Severity.BLOCKER,code,detail)}
        if(!ledger.reconciles())blocker("CORE_VENDOR","Supplier payable history does not reconcile")
        if(!people.reconciles())blocker("CORE_PAYROLL","Salary and recurring payment history does not reconcile")
        val charges=people.charges.filter{it.period==month&&it.date<=today}
        val bills=ledger.bills.filter{YearMonth.from(it.date)==month&&it.date<=today}.map { b->
            val po=b.notes.startsWith("Purchase Order · ")
            if(b.stockPending)review("CORE_STOCK_PENDING","Pending receipt: ${b.vendorName}")
            if(po){
                val order=orders?.firstOrNull{it.id==b.id}
                if(order==null)review("CORE_PO_UNAVAILABLE","Delivery evidence unavailable: ${b.id}")
                else if(order.lines.any{it.unavailable>0})review("CORE_PO_SHORT","Unavailable goods on ${order.number}")
            }
            Policy.Bill("vendor:"+b.id,period,if(po)"PO" else "MANUAL",b.department,b.amount,b.paid,b.due,po||b.typeCode in FinanceGlobalCatalogDefaults.initiallyStockable&&!b.stockPending)
        }+charges.filterNot{it.isTax}.map{c->
            Policy.Bill("charge:"+c.id,period,if(c.kind=="SALARY")"PAYROLL" else "FIXED",c.department,c.amount,c.paid,c.due,false)
        }
        val salaries=charges.filter{it.kind=="SALARY"}.map{Policy.IssuedSalary("charge:"+it.id,period,it.amount)}
        val rent=charges.flatMap{c->
            if(c.legacyBundledTax)review("CORE_LEGACY_RENT","Earlier bundled landlord tax requires accountant allocation: ${c.name}")
            buildList{
                if(c.isTax)add(Policy.RentTax(c.id,period,"LANDLORD_GST",c.amount,c.paid))
                if(c.government>0)add(Policy.RentTax(c.id,period,"RCM",c.government,c.governmentPaid))
            }
        }
        val revenue=mutableListOf<Policy.Revenue>()
        var coverage=true
        var day=month.atDay(1)
        while(day<=minOf(month.atEndOfMonth(),today)){
            val facts=pms.period(day,day,property)
            listOf("Rooms" to facts.roomSales,"Kitchen" to facts.foodSales,"Services" to facts.otherSales).forEach{(name,amount)->
                if(amount==null)coverage=false else if(amount!=0L)revenue+=Policy.Revenue(day.toString(),name,amount)
            }
            day=day.plusDays(1)
        }
        if(!coverage)review("CORE_REVENUE_COVERAGE","One or more daily PMS revenue sources unavailable")
        val stockStatus=stock?.let{s->Policy.Stock(true,s.blocked,s.lines.size,s.lines.count{it.value(s.fingerprint)!=null},s.totals()?.consumedPaise)}
        val sources=PmsProfitBridge.review(month,ledger,people,pms.period(month.atDay(1),minOf(month.atEndOfMonth(),today),property),orders,stock,null,assignments.values,today).sources
        val allocation=sources.map{s->Policy.Allocation(s.key,s.amount,assignments.values.firstOrNull{it.sourceKey==s.key}?.amountPaise,s.suggested==null)}
        val orphan=assignments.values.map{it.sourceKey}.filter{key->sources.none{it.key==key}}
        val signatures=buildList{
            stock?.let{s->add("physical-stock:"+s.fingerprint);s.lines.forEach{add("cost:"+it.toString())}}
            assignments.values.forEach{add("allocation:"+it.toString())}
            tax.forEach{add("tax:"+it.toString())}
        }
        return Policy.calculate(Policy.Input(period,evidence.token,issues,bills,salaries,tax.map{Policy.TaxEvidence(it.id,period,it.kind.name,it.amount,it.paid,it.cancelled)},
            rent,revenue,stockStatus,allocation,orphan,evidence.locked,signatures))
    }
}
