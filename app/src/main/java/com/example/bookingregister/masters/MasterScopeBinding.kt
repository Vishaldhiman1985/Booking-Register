package com.example.bookingregister.masters

import com.example.bookingregister.catalogue.CatalogueScope
import com.example.bookingregister.finance.core.FinanceWireContract
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Selection is not authorization. Only the server may grant access. A lease is invalidated
 * even on A -> B -> A, so an old response cannot be applied to a new selection. */
internal class MasterSelection internal constructor(
    val hotelId:String,val uid:String,val propertyIds:List<String>,val selectedPropertyId:String?
) {
    val readPropertyIds:List<String> get() {
        val ids=selectedPropertyId?.let(::listOf)?:propertyIds
        require(ids.size in 1..10) { "Select a property to view records" }
        return ids
    }
    fun writeScope():CatalogueScope=CatalogueScope(hotelId,
        requireNotNull(selectedPropertyId){"Select one property before saving"})
    override fun toString()="MasterSelection(redacted)"
}
internal class MasterScopeBinding {
    private val mutable=MutableStateFlow<MasterSelection?>(null)
    val selection=mutable.asStateFlow()
    fun update(hotel:String,uid:String?,properties:Collection<String>,selected:String?,loaded:Boolean) {
        val candidate=if(!loaded||uid==null)null else runCatching {
            FinanceWireContract.id(hotel);FinanceWireContract.id(uid)
            val ids=properties.distinct().sorted().map(FinanceWireContract::id)
            require(selected==null||selected in ids)
            MasterSelection(hotel,uid,ids,selected)
        }.getOrNull()
        val old=mutable.value
        if(old!=null&&candidate!=null&&old.hotelId==candidate.hotelId&&old.uid==candidate.uid&&
            old.propertyIds==candidate.propertyIds&&old.selectedPropertyId==candidate.selectedPropertyId)return
        mutable.value=candidate
    }
    fun requireCurrent(lease:MasterSelection) {
        check(mutable.value===lease){"Property or session changed. Open the record again."}
    }
}
