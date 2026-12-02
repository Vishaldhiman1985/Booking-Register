package com.example.bookingregister.finance.pms

import com.example.bookingregister.finance.dev.FinanceGlobalCatalogDefaults
import com.example.bookingregister.finance.domain.FinanceV23ProfitBridgePolicy as Policy
import com.bookingregister.reporting.PmsPeriodFacts
import java.time.YearMonth
import java.time.LocalDate

internal data class PmsBridgeAssignments(val locked:Boolean,val values:List<Policy.Assignment>){
    companion object {
        fun decode(raw:Any?):PmsBridgeAssignments{
            val d=PmsPurchaseDecode;val m=d.map(raw)
            return PmsBridgeAssignments(d.flag(m,"locked"),d.list(m,"assignments").map{
                Policy.Assignment(d.str(it,"sourceKey"),d.long(it,"amountPaise"),Policy.Split(d.long(it,"roomsBps").toInt(),d.long(it,"kitchenBps").toInt(),d.long(it,"servicesBps").toInt()))
            })
        }
    }
}
internal object PmsProfitBridge{
    data class Source(val key:String,val title:String,val amount:Long,val suggested:Policy.Center?)
    data class Review(val result:Policy.Result,val sources:List<Source>,val stockReview:String,val payrollReview:String)
    fun review(month:YearMonth,ledger:PmsLedgerSnapshot,people:PmsPeopleSnapshot,facts:PmsPeriodFacts,
               orders:List<PmsPurchaseOrder>?,stock:PmsStockValuation?,stockError:String?,assignments:List<Policy.Assignment>,today:LocalDate):Review{
        val period=month.toString();val issues=mutableListOf<String>()
        val vendorBills=ledger.bills.filter{YearMonth.from(it.date)==month&&it.date<=today}
        val expenses=vendorBills.map{b->
            val po=b.notes.startsWith("Purchase Order · ")
            if(b.stockPending)issues+="Pending stock receipt for ${b.vendorName}; inventory classification remains uncertain"
            if(po){
                val order=orders?.firstOrNull{it.id==b.id}
                if(order==null)issues+="PO ${b.id.take(8)}: delivery evidence unavailable"
                else if(order.lines.any{it.unavailable>0})issues+="PO ${order.number} includes unavailable goods; review vendor charges"
            }
            Policy.Expense("vendor:"+b.id,period,b.department,b.amount,po||b.typeCode in FinanceGlobalCatalogDefaults.initiallyStockable&&!b.stockPending)
        }+people.charges.filter{it.period==month&&it.date<=today&&it.expenseAmount>0}.map{
            Policy.Expense("charge:"+it.id,period,it.department,it.expenseAmount)
        }
        val salaries=people.charges.filter{it.period==month&&it.kind=="SALARY"}
        val payrollReview="Issued salary ${PmsFinanceLedger.money(salaries.sumOf{it.amount})} · Outstanding ${PmsFinanceLedger.money(salaries.sumOf{it.due})}"
        if(!people.reconciles())issues+="Payroll payable records do not reconcile"
        val totals=stock?.totals()
        val stockReview=when{
            stock==null->stockError?:"Monthly physical stock has not been approved"
            stock.blocked->"Goods receipts changed after approval"
            totals==null->"Stock cost evidence missing or stale"
            else->"Approved quantities and documented cost: ${PmsFinanceLedger.money(totals.consumedPaise)} consumed (not posted)"
        }
        if(totals==null)issues+=stockReview
        val consumed=if(totals==null)emptyList() else requireNotNull(stock).let { priced ->
            priced.lines.mapNotNull{l->l.value(priced.fingerprint)?.takeIf{it.consumedValuePaise>0}?.let{Policy.StockCost(it.itemId,period,it.consumedValuePaise)}}
        }
        val revenues=listOf("Rooms" to facts.roomSales,"Kitchen" to facts.foodSales,"Services" to facts.otherSales)
        if(revenues.any{it.second==null})issues+="Booking Register revenue coverage incomplete for this property and month"
        val income=revenues.mapNotNull{(name,value)->value?.takeIf{it!=0L}?.let{Policy.Income("pms:"+name,period,name,it)}}
        val sources=expenses.filterNot{it.inventoryPurchase}.map{b->
            val vendor=vendorBills.firstOrNull{"vendor:"+it.id==b.id}
            val charge=people.charges.firstOrNull{"charge:"+it.id==b.id}
            Source("bill:"+b.id,(vendor?.vendorName?:charge?.name?:b.id)+" · "+b.department,b.amountPaise,Policy.center(b.department))
        }+consumed.map{Source("stock:"+it.itemId,"Stock consumption · "+(stock?.lines?.firstOrNull{l->l.quantity.itemId==it.itemId}?.quantity?.name?:it.itemId),it.consumedPaise,null)}
        return Review(Policy.calculate(period,income,expenses,consumed,assignments,issues),sources,stockReview,payrollReview)
    }
}
