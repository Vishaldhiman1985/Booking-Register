package com.example.bookingregister.finance.pms

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import com.example.bookingregister.finance.dev.FinancePurchaseUnitPolicy

/** Exact millionths for stock quantities; paise for monetary values. */
internal object PmsQuantity {
    fun parse(text: String, allowZero: Boolean = false, decimals: Int = 3): Long {
        val value = text.trim()
        require(Regex("[0-9]+(\\.[0-9]{1,$decimals})?").matches(value)) { "Enter a quantity (up to $decimals decimals)" }
        val result = BigDecimal(value).movePointRight(6).setScale(0,RoundingMode.UNNECESSARY).longValueExact()
        require(result in (if(allowZero)0L else 1L)..(if(allowZero&&decimals==6)9_007_199_254_740_991L else 1_000_000_000_000L)) { "Invalid quantity" }
        return result
    }
    fun format(value: Long): String = BigDecimal.valueOf(value,6).stripTrailingZeros().toPlainString()
    fun family(unit:String)=FinancePurchaseUnitPolicy.stockFamily(unit)
}

internal val stockOwners = listOf("Kitchen","Housekeeping","Maintenance","Bar","Administration","Services")

/** Frozen physical stock ownership policy, with per-receipt explicit correction. */
internal object PmsStockDepartment {
    fun owner(group:String,id:String):String? = when(id) {
        "master_0545","master_0546","master_0547","master_0548","master_0549","master_0550","master_0576","master_0577","fuel_lpg_refill","fuel_coal" -> "Kitchen"
        "master_0290","master_0291","master_0292","master_0293","master_0317" -> "Housekeeping"
        "master_0572","master_0573","master_0574","master_0575","pool_chlorine","fuel_diesel" -> "Maintenance"
        "master_1126","master_1127" -> "Services"
        else -> when(group) {
            "grocery","vegetables","dairy","meat","bakery","spices","frozen","kitchen","beverages","disposables" -> "Kitchen"
            "housekeeping","guest","linen","laundry","cleaning","furniture","decor" -> "Housekeeping"
            "electrical","plumbing","hardware","pool","garden" -> "Maintenance"
            "alcoholic" -> "Bar"
            "office","it","uniforms" -> "Administration"
            "services" -> "Services"
            else -> null
        }
    }
}
internal data class PmsPurchaseLine(val itemId:String,val name:String,val unit:String,val department:String,
    val quantity:Long,val received:Long=0,val unavailable:Long=0) {
    val outstanding get()=quantity-received-unavailable
    fun input()=mapOf("itemId" to itemId,"unit" to unit,"department" to department,"quantity" to quantity)
}
internal data class PmsPurchaseOrder(val id:String,val serial:Long,val vendorId:String,val vendorName:String,
    val typeCode:String,val department:String,val date:LocalDate,val status:String,val revision:Long,
    val invoiceAmount:Long?,val lines:List<PmsPurchaseLine>, val linkedManualBillId: String? = null) {
    val number get()="PO-"+serial.toString().padStart(4,'0')
}
internal data class PmsStockRow(val key:String,val itemId:String,val name:String,val unit:String,val department:String,
    val opening:Long,val received:Long,val closing:Long?) {
    val used get()=closing?.let { opening+received-it }
}
internal data class PmsStockPreview(val month:YearMonth,val rows:List<PmsStockRow>,val closed:Boolean,
    val openingReady:Boolean,val expected:String,val revision:Long,val canCount:Boolean,val pending:Int,
    val firstMonth:String,val initialSet:Boolean,val draftRevision:Long,val canAmendOpening:Boolean=false,val canAmendClosing:Boolean=false,
    val ownerOverrides: Map<String, String> = emptyMap(), val approvedByName: String = "")
internal object PmsPurchaseDecode {
    fun map(raw:Any?)=raw as? Map<*,*> ?: error("Invalid Finance data")
    fun str(raw:Map<*,*>,key:String)=raw[key] as? String ?: error("Invalid $key")
    fun long(raw:Map<*,*>,key:String)=(raw[key] as? Number)?.toLong() ?: error("Invalid $key")
    fun flag(raw:Map<*,*>,key:String)=raw[key] as? Boolean ?: error("Invalid $key")
    fun list(raw:Map<*,*>,key:String)=(raw[key] as? List<*>)?.map(::map) ?: error("Invalid $key")
    fun order(id:String,raw:Map<*,*>)=PmsPurchaseOrder(id,long(raw,"serial"),str(raw,"vendorId"),str(raw,"vendorName"),
        str(raw,"typeCode"),str(raw,"department"),LocalDate.parse(str(raw,"date")),str(raw,"status"),long(raw,"revision"),
        (raw["invoiceAmount"] as? Number)?.toLong(),list(raw,"lines").map {
            PmsPurchaseLine(str(it,"itemId"),str(it,"name"),str(it,"unit"),str(it,"department"),long(it,"quantity"),
                long(it,"received"),long(it,"unavailable"))
        }, raw["linkedManualBillId"] as? String)
    fun preview(raw:Any?):PmsStockPreview {
        val m=map(raw)
        return PmsStockPreview(YearMonth.parse(str(m,"month")),list(m,"rows").map {
            PmsStockRow(str(it,"key"),str(it,"itemId"),str(it,"name"),str(it,"unit"),str(it,"department"),
                long(it,"opening"),long(it,"received"),(it["closing"] as? Number)?.toLong())
        },flag(m,"closed"),flag(m,"openingReady"),str(m,"expected"),long(m,"revision"),flag(m,"canCount"),
            long(m,"pending").toInt(),str(m,"firstMonth"),m["initialSet"] as? Boolean ?: true,long(m,"draftRevision"),m["canAmendOpening"]==true,m["canAmendClosing"]==true,
            (m["ownerOverrides"] as? Map<*, *>).orEmpty().entries.associate { (id, owner) -> (id as String) to (owner as String) },
            (m["approvedByName"] as? String).orEmpty())
    }
}
