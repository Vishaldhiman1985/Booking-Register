package com.example.bookingregister.finance.pms

import java.time.LocalDate

internal object PmsPeopleStatement {
    data class Entry(val id:String,val date:LocalDate,val description:String,val amount:Long,val balance:Long,val paymentId:String?=null,val advanceId:String?=null)
    fun entries(p:PmsPeopleSnapshot,sourceId:String):List<Entry>{
        val rows=mutableListOf<Entry>()
        p.charges.filter{it.sourceId==sourceId}.forEach{rows+=Entry("charge:"+it.id,it.date,"Issued "+it.kind,it.gross,0)}
        p.advances.filter{it.sourceId==sourceId}.forEach{a->
            rows+=Entry("advance:"+a.id,a.date,"Advance paid · "+a.method,-a.amount,0,advanceId=a.id.takeIf{a.reversedOn==null&&a.available==a.amount})
            a.reversedOn?.let{rows+=Entry("reverse-advance:"+a.id,it,"Advance reversal · "+a.reversalReason,a.amount,0)}
        }
        p.payments.filter{it.sourceId==sourceId}.groupBy{it.groupId?:it.id}.forEach{(id,g)->
            val first=g.first();val amount=g.sumOf{it.amount}
            val allocation = first.vendorAdvanceId != null
            val headline = if (allocation) "Vendor advance applied" else "Payment · ${first.party} · ${first.method}"
            val reversible = !allocation && first.vendorBatchId == null && first.reversedOn == null
            rows += Entry("payment:$id", first.date, headline, -amount, 0, paymentId = id.takeIf { reversible })
            first.reversedOn?.let{rows+=Entry("reverse-payment:"+id,it,"Payment reversal · "+first.reversalReason,amount,0)}
        }
        var balance=0L
        return rows.sortedWith(compareBy<Entry>{it.date}.thenBy{when{it.id.startsWith("charge:")->0;it.id.startsWith("reverse-")->2;else->1}}.thenBy{it.id}).map{
            balance=Math.addExact(balance,it.amount);it.copy(balance=balance)
        }
    }
}
