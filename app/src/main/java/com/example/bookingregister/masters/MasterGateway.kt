package com.example.bookingregister.masters

import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.tasks.await

internal interface MasterCallableTransport {
    fun matchesSession(uid:String):Boolean
    suspend fun call(name:String,payload:Map<String,Any?>):Any?
}
/** No credentials/actor ID in payload, no fallback to another app/project or local fixture. */
internal class FirebaseMasterTransport(private val packageName:String):MasterCallableTransport {
    override fun matchesSession(uid:String):Boolean = runCatching {
        packageName=="com.bookingregister.app.staging" &&
            FirebaseApp.getInstance().options.projectId=="booking-register-staging" &&
            FirebaseAuth.getInstance().currentUser?.uid==uid
    }.getOrDefault(false)
    override suspend fun call(name:String,payload:Map<String,Any?>):Any? {
        check(packageName=="com.bookingregister.app.staging"&&
            FirebaseApp.getInstance().options.projectId=="booking-register-staging")
        return FirebaseFunctions.getInstance("asia-south1").getHttpsCallable(name).call(payload).await().data
    }
}
internal class MasterGateway(private val binding:MasterScopeBinding,private val transport:MasterCallableTransport) {
    suspend fun call(lease:MasterSelection,name:String,payload:Map<String,Any?>):Map<*,*> {
        binding.requireCurrent(lease)
        check(transport.matchesSession(lease.uid)){"Sign in again"}
        require(name in setOf("stagingVendorRead","stagingVendorSearch","stagingVendorSave","stagingVendorLifecycle","stagingVendorPage","stagingVendorOpening"))
        require(payload["hotelId"]==lease.hotelId&&!payload.containsKey("uid")&&!payload.containsKey("actorId"))
        val answer=transport.call(name,payload)
        // A write may already have committed at the server. Discard stale UI results; do not retry
        // under another property or claim that cancellation rolled back the write.
        binding.requireCurrent(lease)
        check(transport.matchesSession(lease.uid)){"Sign in again"}
        return requireNotNull(answer as? Map<*,*>){"Invalid server response"}
    }
}
