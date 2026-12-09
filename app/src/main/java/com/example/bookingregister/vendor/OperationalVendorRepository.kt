package com.example.bookingregister.vendor

import com.example.bookingregister.catalogue.CatalogueScope
import com.example.bookingregister.finance.core.FinanceWireContract
import com.example.bookingregister.masters.MasterGateway
import com.example.bookingregister.masters.MasterSelection
import java.math.BigDecimal

/** Redacted server records cannot be converted into editable full profiles. */
internal data class OperationalVendorRow(val key:VendorKey,val revision:Long,val archived:Boolean,
    val name:String,val mobile:String,val gstStatus:VendorGstStatus,val typeCodes:Set<String>,
    val fullProfile:VendorProfile?) {
    override fun toString()="OperationalVendorRow(redacted)"
}
internal data class OperationalVendorCursor(val propertyId:String,val after:String?)
internal data class OperationalVendorPage(val rows:List<OperationalVendorRow>,val next:OperationalVendorCursor?)
internal data class OperationalVendorHistoryRow(val record:OperationalVendorRow,val changedAtMillis:Long,val reason:String?)
internal data class OperationalVendorHistoryPage(val rows:List<OperationalVendorHistoryRow>,val next:Long?)
internal class OperationalVendorRepository(private val gateway:MasterGateway) {
    private fun scopeMap(scope:CatalogueScope)=mapOf("hotelId" to scope.organizationId,"propertyId" to scope.propertyId)
    private fun target(key:VendorKey)=scopeMap(key.scope)+("vendorId" to key.id)
    private fun requireReadable(lease:MasterSelection,key:VendorKey) {
        require(key.scope.organizationId==lease.hotelId&&key.scope.propertyId in lease.readPropertyIds)
    }
    private fun requireWritable(lease:MasterSelection,key:VendorKey) {
        require(key.scope==lease.writeScope())
    }
    private fun profileMap(p:VendorProfile):Map<String,Any?> = mapOf(
        "name" to p.name,"contactPerson" to p.contactPerson,"mobile" to p.mobile,"alternateMobile" to p.alternateMobile,
        "email" to p.email,"address" to p.address,"state" to p.state,"gstStatus" to p.gstStatus.name,
        "gstin" to p.gstin,"pan" to p.pan,"creditDays" to p.creditDays,"notes" to p.notes,"typeCodes" to p.typeCodes.sorted())
    private fun validate(p:VendorProfile,revision:Long) {
        require(revision in 0 until 9_007_199_254_740_991L)
        VendorPolicy.metadata(p)
        require(p.gstStatus!=VendorGstStatus.UNKNOWN&&p.typeCodes.isNotEmpty())
    }
    suspend fun search(lease:MasterSelection,query:String="",archived:Boolean?=false,
                       cursor:OperationalVendorCursor?=null):OperationalVendorPage {
        val ids=lease.readPropertyIds
        require(query==query.trim()&&query.length<=100&&query.none{Character.isISOControl(it)})
        cursor?.let {
            require(it.propertyId in ids)
            it.after?.let{v->VendorKey(CatalogueScope(lease.hotelId,it.propertyId),v)}
        }
        val response=gateway.call(lease,"stagingVendorSearch",mapOf(
            "hotelId" to lease.hotelId,"propertyIds" to ids,"limit" to 20,
            "cursor" to cursor?.let{mapOf("propertyId" to it.propertyId,"after" to it.after)},
            "mode" to if(query.isEmpty())"NONE" else "NAME","query" to query,"archived" to archived,"typeCode" to null))
        val records=requireNotNull(response["records"] as? List<*>)
        require(records.size<=20)
        val rows=records.map{decode(it,lease.hotelId,ids)}
        require(rows.map{it.key}.distinct().size==rows.size)
        require(response.containsKey("next"))
        val next=response["next"]?.let {
            val m=map(it);val property=string(m,"propertyId");require(property in ids)
            require(m.containsKey("after"))
            val after=m["after"]?.let{v->requireNotNull(v as? String).also{VendorKey(CatalogueScope(lease.hotelId,property),it)}}
            OperationalVendorCursor(property,after)
        }
        return OperationalVendorPage(rows,next)
    }
    suspend fun read(lease:MasterSelection,key:VendorKey):OperationalVendorRow? {
        requireReadable(lease,key)
        val r=gateway.call(lease,"stagingVendorRead",target(key))
        require(r.containsKey("record"))
        return r["record"]?.let{decode(it,lease.hotelId,listOf(key.scope.propertyId)).also{row->require(row.key==key)}}
    }
    suspend fun checkDuplicates(lease:MasterSelection,key:VendorKey,revision:Long,p:VendorProfile):Set<VendorDuplicate> {
        requireWritable(lease,key);validate(p,revision)
        val r=gateway.call(lease,"stagingVendorSave",target(key)+mapOf(
            "action" to "CHECK","expectedRevision" to revision,"profile" to profileMap(p)))
        val raw=requireNotNull(r["candidates"] as? List<*>);require(raw.size<=100)
        val rows=raw.map{
            val m=map(it);val candidate=VendorKey(key.scope,string(m,"vendorId"));require(candidate!=key)
            VendorDuplicate(candidate,integer(m["revision"],1),bool(m,"archived"))
        }
        require(rows.map{it.key}.distinct().size==rows.size)
        return rows.toSet()
    }
    suspend fun save(lease:MasterSelection,key:VendorKey,revision:Long,operationId:String,p:VendorProfile,
                     reason:String,review:VendorDuplicateReview?):OperationalVendorRow {
        requireWritable(lease,key);validate(p,revision);FinanceWireContract.id(operationId)
        VendorPolicy.auditReason(reason,revision==0L)
        val reviewMap=review?.let{
            require(it.candidates.isNotEmpty()&&it.candidates.size<=100&&
                it.candidates.all{d->d.key.scope==key.scope&&d.key!=key&&d.revision>0}&&
                it.candidates.map{d->d.key}.distinct().size==it.candidates.size)
            VendorPolicy.auditReason(it.reason,false)
            mapOf("reason" to it.reason,"candidates" to it.candidates.sortedBy{d->d.key.id}.map{d->
                mapOf("vendorId" to d.key.id,"revision" to d.revision,"archived" to d.archived)})
        }
        val response=gateway.call(lease,"stagingVendorSave",target(key)+mapOf(
            "action" to "SAVE","expectedRevision" to revision,"operationId" to operationId,
            "profile" to profileMap(p),"reason" to reason,"review" to reviewMap))
        return decode(response["record"],lease.hotelId,listOf(key.scope.propertyId)).also{
            require(it.key==key&&it.revision==revision+1&&!it.archived&&it.fullProfile==p)
        }
    }
    suspend fun lifecycle(lease:MasterSelection,key:VendorKey,revision:Long,operationId:String,
                          archived:Boolean,reason:String):OperationalVendorRow {
        requireWritable(lease,key);require(revision in 1 until 9_007_199_254_740_991L)
        FinanceWireContract.id(operationId);VendorPolicy.auditReason(reason,false)
        val r=gateway.call(lease,"stagingVendorLifecycle",target(key)+mapOf(
            "action" to if(archived)"ARCHIVE" else "RESTORE","expectedRevision" to revision,
            "operationId" to operationId,"reason" to reason))
        return decode(r["record"],lease.hotelId,listOf(key.scope.propertyId)).also{
            require(it.key==key&&it.revision==revision+1&&it.archived==archived)
        }
    }
    suspend fun history(lease:MasterSelection,key:VendorKey,before:Long?=null):OperationalVendorHistoryPage {
        requireReadable(lease,key)
        require(before==null||before>0)
        val response=gateway.call(lease,"stagingVendorPage",target(key)+mapOf(
            "action" to "HISTORY","limit" to 20,"before" to before))
        val raw=requireNotNull(response["records"] as? List<*>);require(raw.size<=20)
        val rows=raw.map{
            val m=map(it)
            val record=decode(m["record"],lease.hotelId,listOf(key.scope.propertyId))
            require(record.key==key&&(before==null||record.revision<before))
            FinanceWireContract.id(string(m,"actorId"))
            val reason=if(record.fullProfile==null){require(!m.containsKey("reason"));null}
                else string(m,"reason").also{v->VendorPolicy.auditReason(v,record.revision==1L)}
            OperationalVendorHistoryRow(record,integer(m["changedAtMillis"],0),reason)
        }
        require(rows.zipWithNext().all{(a,b)->a.record.revision==b.record.revision+1})
        require(response.containsKey("next"))
        val next=response["next"]?.let{integer(it,1)}
        require(next==null||rows.lastOrNull()?.record?.revision==next)
        return OperationalVendorHistoryPage(rows,next)
    }
    suspend fun opening(lease:MasterSelection,key:VendorKey):VendorOpeningPreview? {
        requireReadable(lease,key)
        val r=gateway.call(lease,"stagingVendorOpening",target(key)+mapOf("action" to "READ","revision" to null))
        require(r["state"]=="PREPARATION_ONLY"&&r.containsKey("record"))
        return r["record"]?.let{decodeOpening(it,key)}
    }
    suspend fun saveOpening(lease:MasterSelection,key:VendorKey,operationId:String,draft:VendorOpeningPreview):VendorOpeningPreview {
        requireWritable(lease,key);FinanceWireContract.id(operationId)
        require(draft.revision in 1 until 9_007_199_254_740_991L&&draft.vendorRevision in 1 until 9_007_199_254_740_991L)
        VendorOpeningPreviewPolicy.validate(draft)
        val r=gateway.call(lease,"stagingVendorOpening",target(key)+mapOf(
            "action" to "SAVE","expectedRevision" to draft.revision-1,"expectedVendorRevision" to draft.vendorRevision,
            "operationId" to operationId,"draft" to mapOf("payablePaise" to draft.payablePaise,"advancePaise" to draft.advancePaise,
                "effectiveDate" to draft.effectiveDate,"reference" to draft.reference,"reason" to draft.reason)))
        require(r["state"]=="PREPARATION_ONLY")
        val record=map(r["record"]);require(record["operationId"]==operationId)
        return decodeOpening(record,key).also{require(it==draft)}
    }
    companion object {
        private fun decodeOpening(raw:Any?,key:VendorKey):VendorOpeningPreview {
            val m=map(raw);require(m["state"]=="PREPARATION_ONLY"&&m["hotelId"]==key.scope.organizationId&&
                m["propertyId"]==key.scope.propertyId&&m["vendorId"]==key.id)
            val d=map(m["draft"])
            fun amount(k:String):Long?{require(d.containsKey(k));return d[k]?.let{integer(it,0)}}
            return VendorOpeningPreview(integer(m["revision"],1),integer(m["vendorRevision"],1),
                amount("payablePaise"),amount("advancePaise"),string(d,"effectiveDate"),string(d,"reference"),string(d,"reason"))
                .also(VendorOpeningPreviewPolicy::validate)
        }
        private fun map(raw:Any?)=requireNotNull(raw as? Map<*,*>)
        private fun string(m:Map<*,*>,k:String)=requireNotNull(m[k] as? String)
        private fun bool(m:Map<*,*>,k:String)=requireNotNull(m[k] as? Boolean)
        private fun integer(raw:Any?,min:Long):Long {
            require(raw is Number)
            return BigDecimal(raw.toString()).longValueExact().also{require(it in min..9_007_199_254_740_991L)}
        }
        internal fun decode(raw:Any?,hotel:String,properties:List<String>):OperationalVendorRow {
            val m=map(raw);val property=string(m,"propertyId")
            require(string(m,"hotelId")==hotel&&property in properties)
            val key=VendorKey(CatalogueScope(hotel,property),string(m,"vendorId"))
            val p=map(m["profile"]);val restricted=bool(m,"taxRestricted")
            val name=string(p,"name");require(VendorPolicy.normalizedName(name).isNotBlank()&&name.length<=100)
            val mobile=string(p,"mobile");VendorPolicy.phoneKey(mobile)
            val gst=VendorGstStatus.valueOf(string(p,"gstStatus"))
            val list=requireNotNull(p["typeCodes"] as? List<*>).map{requireNotNull(it as? String)}
            require(list.size<=175&&list.distinct().size==list.size&&list.all{Regex("HE[0-9]{4}").matches(it)})
            val types=list.toSet()
            val full=if(restricted) {
                require(listOf("gstin","pan","notes").none{p.containsKey(it)})
                null
            } else VendorProfile(name,string(p,"contactPerson"),mobile,string(p,"alternateMobile"),
                string(p,"email"),string(p,"address"),string(p,"state"),gst,string(p,"gstin"),string(p,"pan"),
                p["creditDays"]?.let{integer(it,0).also{n->require(n<=3650)}.toInt()},string(p,"notes"),types)
                .also{require(p.containsKey("creditDays"));VendorPolicy.metadata(it)}
            return OperationalVendorRow(key,integer(m["revision"],1),bool(m,"archived"),name,mobile,gst,types,full)
        }
    }
}
