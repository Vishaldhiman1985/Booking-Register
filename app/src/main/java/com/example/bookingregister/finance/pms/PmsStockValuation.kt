package com.example.bookingregister.finance.pms

import com.example.bookingregister.finance.domain.FinanceV22StockCostPolicy as Policy

internal data class PmsStockCostLine(val quantity:Policy.Quantity,val evidence:Policy.Evidence?,val fingerprint:String?) {
    fun value(current:String)=evidence?.takeIf{fingerprint==current}?.let{runCatching{Policy.value(quantity,it)}.getOrNull()}
}
internal data class PmsStockValuation(val month:String,val fingerprint:String,val blocked:Boolean,val locked:Boolean,val lines:List<PmsStockCostLine>) {
    fun totals():Policy.Totals? {
        if(blocked)return null
        val values=lines.map{it.value(fingerprint)?:return null}
        return runCatching{Policy.totals(values)}.getOrNull()
    }
    companion object {
        fun decode(raw:Any?):PmsStockValuation {
            val m=PmsPurchaseDecode.map(raw)
            val p=PmsPurchaseDecode
            return PmsStockValuation(p.str(m,"month"),p.str(m,"fingerprint"),p.flag(m,"blocked"),p.flag(m,"locked"),p.list(m,"items").map { r->
                val q=Policy.Quantity(p.str(r,"itemId"),p.str(r,"name"),p.str(r,"unit"),p.long(r,"opening")/1_000_000.0,p.long(r,"received")/1_000_000.0,p.long(r,"closing")/1_000_000.0)
                val e=r["evidence"] as? Map<*,*>
                PmsStockCostLine(q,e?.let{Policy.Evidence((it["openingUnitPaise"] as? Number)?.toLong(),(it["receivedUnitPaise"] as? Number)?.toLong(),p.str(it,"openingReference"),p.str(it,"receivedReference"))},e?.get("fingerprint") as? String)
            })
        }
    }
}
