package com.example.bookingregister.finance.pms

import java.time.LocalDate

/** One activity for each actual cash movement; allocations are non-cash events. */
internal object PmsFinanceActivity {
    data class Event(val id:String,val date:LocalDate,val kind:String,val title:String,val detail:String,val amount:Long,val billId:String?=null,val chargeId:String?=null)
    fun entries(ledger:PmsLedgerSnapshot,people:PmsPeopleSnapshot?,from:LocalDate,to:LocalDate,today:LocalDate):List<Event>{
        val result=mutableListOf<Event>()
        val vendors=ledger.vendors.associateBy{it.id}
        val bills=ledger.bills.associateBy{it.id}
        ledger.bills.forEach{b->result+=Event("bill:"+b.id,b.date,"BILL",if(b.notes.startsWith("Purchase Order · "))"Purchase Order" else "Direct expense",b.vendorName,b.amount,b.id)}
        ledger.payments.filter{it.advanceId==null && it.vendorBatchId == null}.groupBy{it.groupId?:it.id}.values.forEach{g->
            val p=g.first();val name=vendors[p.vendorId]?.name?:bills[p.billId]?.vendorName?:"Supplier"
            result+=Event("payment:"+(p.groupId?:p.id),p.date,"PAYMENT","Payment",name+" · "+p.method,g.sumOf{it.amount},p.billId.takeIf{g.size==1})
            p.reversedOn?.let{result+=Event("reverse:"+(p.groupId?:p.id),it,"REVERSAL","Payment reversal",name+" · "+p.reversalReason,g.sumOf{a->a.amount})}
        }
        ledger.advances.forEach{a->
            val name=vendors[a.vendorId]?.name?:"Supplier"
            result+=Event("advance:"+a.id,a.date,"ADVANCE","Vendor advance",name+" · "+a.method,a.amount)
            a.reversedOn?.let{result+=Event("reverse-advance:"+a.id,it,"REVERSAL","Advance reversal",name+" · "+a.reversalReason,a.amount)}
        }
        ledger.payments.filter{it.advanceId!=null}.forEach{p->result+=Event("allocation:"+p.id,p.date,"ADJUSTMENT","Advance applied",vendors[p.vendorId]?.name?:"Supplier",p.amount,p.billId)}
        PmsVendorAccountProjection.cash(ledger, people).filter { it.vendorBatch }.forEach { payment ->
            val name = vendors[payment.vendorId]?.name ?: "Supplier"
            result += Event("vendor-batch:" + payment.id, payment.date, "PAYMENT", "Payment · $name",
                "$name · ${payment.method}", payment.amount)
            payment.reversedOn?.let {
                result += Event("vendor-batch-reversal:" + payment.id, it, "REVERSAL", "Payment reversal",
                    "$name · ${payment.reversalReason}", payment.amount)
            }
        }
        people?.let{p->
            p.charges.filterNot{it.isTax}.forEach{c->result+=Event("charge:"+c.id,c.date,"BILL",if(c.kind=="FIXED")"Recurring bill" else "Payroll",c.name,c.amount,chargeId=c.id)}
            p.payments.filter { it.vendorAdvanceId != null }.forEach { payment ->
                result += Event("allocation:${payment.id}", payment.date, "ADJUSTMENT", "Advance applied",
                    payment.name, payment.amount, chargeId = payment.chargeId)
            }
            p.payments.filter { it.vendorBatchId == null && it.vendorAdvanceId == null }.groupBy{it.groupId?:it.id}.values.forEach{g->
                val first=g.first();result+=Event("people-payment:"+(first.groupId?:first.id),first.date,"PAYMENT","Payment",first.name+" · "+first.method,g.sumOf{it.amount},chargeId=first.chargeId.takeIf{g.size==1})
                first.reversedOn?.let{result+=Event("people-reversal:"+(first.groupId?:first.id),it,"REVERSAL","Payment reversal",first.name+" · "+first.reversalReason,g.sumOf{a->a.amount})}
            }
            p.advances.forEach{a->result+=Event("employee-advance:"+a.id,a.date,"ADVANCE","Salary advance",a.name,a.amount)
                a.reversedOn?.let{result+=Event("employee-advance-reversal:"+a.id,it,"REVERSAL","Salary advance reversal",a.name+" · "+a.reversalReason,a.amount)}}
            p.charges.forEach{c->c.salaryAllocations.forEachIndexed{i,a->a.allocatedOn?.let{d->result+=Event("employee-allocation:"+c.id+":"+i,d,"ADJUSTMENT","Salary advance applied",c.name,a.amount,chargeId=c.id)}}}
        }
        val order=listOf("PAYMENT","REVERSAL","ADVANCE","ADJUSTMENT","BILL")
        return result.filter{it.date in from..to&&it.date<=today}.sortedWith(compareByDescending<Event>{it.date}.thenBy{order.indexOf(it.kind)}.thenByDescending{it.id})
    }
}
