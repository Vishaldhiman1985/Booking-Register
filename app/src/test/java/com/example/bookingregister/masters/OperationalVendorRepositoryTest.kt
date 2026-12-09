package com.example.bookingregister.masters

import com.example.bookingregister.catalogue.CatalogueScope
import com.example.bookingregister.vendor.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OperationalVendorRepositoryTest {
    private val binding=MasterScopeBinding()
    private fun select(id:String?="p") {
        binding.update("hotel","user",listOf("q","p"),id,true)
    }
    private fun lease()=requireNotNull(binding.selection.value)
    private class Fake:MasterCallableTransport {
        var actor="user"
        var calls=0
        var request:Map<String,Any?>?=null
        var endpoint=""
        var result:Any?=null
        var during:()->Unit={}
        override fun matchesSession(uid:String)=uid==actor
        override suspend fun call(name:String,payload:Map<String,Any?>):Any?{
            calls++;endpoint=name;request=payload;during();return result
        }
    }
    private val profile=VendorProfile("Supplier",gstStatus=VendorGstStatus.UNREGISTERED,typeCodes=setOf("HE0201"))
    private val key=VendorKey(CatalogueScope("hotel","p"),"vendor_one")
    private fun wire(property:String="p",restricted:Boolean=false,rev:Any=1):Map<String,Any?> {
        val p=mutableMapOf<String,Any?>("name" to "Supplier","contactPerson" to "","mobile" to "",
            "alternateMobile" to "","email" to "","address" to "","state" to "","gstStatus" to "UNREGISTERED",
            "creditDays" to null,"typeCodes" to listOf("HE0201"))
        if(!restricted)p.putAll(mapOf("gstin" to "","pan" to "","notes" to ""))
        return mapOf("hotelId" to "hotel","propertyId" to property,"vendorId" to "vendor_one","revision" to rev,
            "archived" to false,"profile" to p,"taxRestricted" to restricted)
    }
    @Test fun realSelectionIsNotGrantAndAggregateCannotWrite(){
        select(null);val all=lease()
        assertEquals(listOf("p","q"),all.readPropertyIds)
        val f=Fake();val repo=OperationalVendorRepository(MasterGateway(binding,f))
        assertThrows(IllegalArgumentException::class.java){
            runBlocking{repo.save(all,key,0,"op",profile,"",null)}
        }
        assertEquals(0,f.calls)
        select("p");val first=lease()
        select("q");select("p")
        assertNotSame(first,lease())
        assertThrows(IllegalStateException::class.java){binding.requireCurrent(first)}
        binding.update("hotel","user",listOf("q"),"p",true)
        assertNull(binding.selection.value)
    }
    @Test fun searchAndSaveUseActualPropertyAndNeverSendActor(){
        select();val l=lease();val f=Fake();val repo=OperationalVendorRepository(MasterGateway(binding,f))
        f.result=mapOf("records" to listOf(wire()),"next" to null)
        val page=runBlocking{repo.search(l)}
        assertEquals(key,page.rows.single().key);assertEquals(listOf("p"),f.request?.get("propertyIds"))
        f.result=mapOf("record" to wire(),"replay" to false)
        assertEquals(profile,runBlocking{repo.save(l,key,0,"op",profile,"",null)}.fullProfile)
        assertEquals("stagingVendorSave",f.endpoint);assertEquals("p",f.request?.get("propertyId"))
        assertFalse(f.request!!.containsKey("uid"));assertFalse(f.request!!.containsKey("actorId"))
    }
    @Test fun staleResponseAndChangedUserAreRejected(){
        select();val f=Fake();val repo=OperationalVendorRepository(MasterGateway(binding,f))
        f.result=mapOf("record" to wire());f.during={select("q");select("p")}
        assertThrows(IllegalStateException::class.java){runBlocking{repo.read(lease(),key)}}
        f.during={f.actor="other"}
        assertThrows(IllegalStateException::class.java){runBlocking{repo.read(lease(),key)}}
    }
    @Test fun crossPropertyCorruptionAndTaxRedactionFailClosed(){
        select();val f=Fake();val repo=OperationalVendorRepository(MasterGateway(binding,f))
        f.result=mapOf("record" to wire("q"))
        assertThrows(IllegalArgumentException::class.java){runBlocking{repo.read(lease(),key)}}
        f.result=mapOf("record" to wire(restricted=true))
        assertNull(runBlocking{repo.read(lease(),key)}!!.fullProfile)
        f.result=mapOf("record" to wire(rev=1.25))
        assertThrows(ArithmeticException::class.java){runBlocking{repo.read(lease(),key)}}
    }
}
