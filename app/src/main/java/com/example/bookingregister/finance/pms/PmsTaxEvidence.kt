package com.example.bookingregister.finance.pms

import com.example.bookingregister.finance.domain.FinanceV21TaxEvidencePolicy as Policy
import java.time.LocalDate

internal data class PmsTaxDocument(val id:String,val kind:Policy.Kind,val property:String,val date:LocalDate,
    val documentRef:String,val party:String,val amount:Long,val paid:Long,val gstin:String,val section:String,val note:String,val cancelled:Boolean){
    val open get()=Policy.remaining(kind,amount,paid)
    companion object {
        fun decode(raw:Any?)=PmsPurchaseDecode.list(PmsPurchaseDecode.map(raw),"entries").map{r->
            val d=PmsPurchaseDecode
            PmsTaxDocument(d.str(r,"id"),Policy.Kind.valueOf(d.str(r,"kind")),d.str(r,"propertyLabel"),LocalDate.parse(d.str(r,"date")),
                d.str(r,"documentRef"),d.str(r,"party"),d.long(r,"amountPaise"),d.long(r,"settledPaise"),d.str(r,"gstin"),d.str(r,"section"),d.str(r,"note"),d.flag(r,"cancelled"))
        }
    }
}
internal data class PmsTaxSettlement(val id:String,val date:String,val amount:Long,val method:String,val reference:String,val voided:Boolean)
internal data class PmsTaxHistory(val settlements:List<PmsTaxSettlement>,val audit:List<String>){
    companion object {
        fun decode(raw:Any?):PmsTaxHistory{
            val d=PmsPurchaseDecode;val m=d.map(raw)
            return PmsTaxHistory(d.list(m,"settlements").map{PmsTaxSettlement(d.str(it,"id"),d.str(it,"date"),d.long(it,"amountPaise"),d.str(it,"method"),d.str(it,"reference"),d.flag(it,"voided"))},
                d.list(m,"history").map{d.str(it,"action")+" · "+d.str(it,"detail")})
        }
    }
}
