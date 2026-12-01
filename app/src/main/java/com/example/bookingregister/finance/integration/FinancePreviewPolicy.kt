package com.example.bookingregister.finance.integration

/** Phase 1 is a staging-only, single-account topology preview, not a production Finance rollout. */
internal object FinancePreviewPolicy {
    const val PACKAGE = "com.bookingregister.app.staging"
    const val PROJECT = "booking-register-staging"
    const val FIREBASE_APP = "1:1054392382300:android:f5966eb0778c8448680799"

    data class Scope(val hotelId: String, val uid: String) {
        init {
            require(hotelId.isNotBlank() && uid.isNotBlank())
        }
    }

    // Visibility is a staging UX decision, never an authorization decision.
    fun shouldShowEntry(packageName: String): Boolean = packageName == PACKAGE

    fun isStaging(packageName: String, projectId: String?, appId: String?): Boolean =
        packageName == PACKAGE && projectId == PROJECT && appId == FIREBASE_APP

    fun isOwner(allowed: Boolean, requestedHotel: String, verifiedHotel: String?, role: String?): Boolean =
        allowed && requestedHotel.isNotBlank() && verifiedHotel == requestedHotel && role == "OWNER"

    // The existing Finance stores are local and are not yet scoped by hotel.
    // Never expose the same local records to another account in this preview.
    fun canBind(requested: Scope, storedHotel: String?, storedUid: String?): Boolean =
        (storedHotel == null && storedUid == null) ||
            (storedHotel == requested.hotelId && storedUid == requested.uid)
}
