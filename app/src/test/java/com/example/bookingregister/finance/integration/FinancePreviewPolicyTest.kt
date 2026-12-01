package com.example.bookingregister.finance.integration

import org.junit.Assert.*
import org.junit.Test

class FinancePreviewPolicyTest {
    @Test fun stagingIdentityCannotMatchProductionOrStandalone() {
        val p = FinancePreviewPolicy
        assertTrue(p.isStaging(p.PACKAGE, p.PROJECT, p.FIREBASE_APP))
        assertFalse(p.isStaging("com.bookingregister.app", p.PROJECT, p.FIREBASE_APP))
        assertFalse(p.isStaging("com.bookingregister.app.finance.dev", p.PROJECT, p.FIREBASE_APP))
        assertFalse(p.isStaging(p.PACKAGE, "booking-register-aadd3", p.FIREBASE_APP))
        assertFalse(p.isStaging(p.PACKAGE, p.PROJECT, null))
    }

    @Test fun stagingButtonIsDiscoverableButNeverVisibleInProduction() {
        val p = FinancePreviewPolicy
        assertTrue(p.shouldShowEntry(p.PACKAGE))
        assertFalse(p.shouldShowEntry("com.bookingregister.app"))
        assertFalse(p.shouldShowEntry("com.bookingregister.app.finance.dev"))
        // Visible entry does not permit opening Finance without the verified owner.
        assertFalse(p.isOwner(false, "hotel-a", "hotel-a", "OWNER"))
        assertFalse(p.isOwner(true, "hotel-a", "hotel-a", "STAFF"))
    }

    @Test fun onlyVerifiedOwnerOfCurrentHotelMayEnter() {
        val p = FinancePreviewPolicy
        assertTrue(p.isOwner(true, "hotel-a", "hotel-a", "OWNER"))
        assertFalse(p.isOwner(false, "hotel-a", "hotel-a", "OWNER"))
        assertFalse(p.isOwner(true, "hotel-a", "hotel-b", "OWNER"))
        assertFalse(p.isOwner(true, "hotel-a", "hotel-a", "MANAGER"))
        assertFalse(p.isOwner(true, "hotel-a", "hotel-a", "STAFF"))
    }

    @Test fun localFinancePreviewCannotLeakToAnotherHotelOrUser() {
        val p = FinancePreviewPolicy
        val scope = FinancePreviewPolicy.Scope("hotel-a", "owner-a")
        assertTrue(p.canBind(scope, null, null))
        assertTrue(p.canBind(scope, "hotel-a", "owner-a"))
        assertFalse(p.canBind(scope, "hotel-b", "owner-a"))
        assertFalse(p.canBind(scope, "hotel-a", "owner-b"))
        assertFalse(p.canBind(scope, "hotel-a", null))
    }
}
