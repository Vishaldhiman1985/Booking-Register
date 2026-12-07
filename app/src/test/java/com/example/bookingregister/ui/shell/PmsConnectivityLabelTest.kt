package com.example.bookingregister.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class PmsConnectivityLabelTest {
    @Test fun offlineNeverClaimsSynced() {
        assertEquals("Offline", PmsConnectivityLabel.label(false, false, false, false))
        assertEquals("Offline", PmsConnectivityLabel.label(false, false, false, true))
    }

    @Test fun unknownNetworkIsNotSynced() {
        assertEquals("Network unknown", PmsConnectivityLabel.label(null, false, false, false))
    }

    @Test fun offlineAndUnknownSkipOnlineWork() {
        assertEquals("Offline", PmsConnectivityLabel.label(false) { error("Unexpected online scan") })
        assertEquals("Network unknown", PmsConnectivityLabel.label(null) { error("Unexpected online scan") })
    }

    @Test fun validatedNetworkEvaluatesOnlineWork() {
        var calls = 0
        assertEquals("Sync pending", PmsConnectivityLabel.label(true) {
            calls++
            "Sync pending"
        })
        assertEquals(1, calls)
    }

    @Test fun onlineErrorAndPendingRemainDistinct() {
        assertEquals("Connection issue", PmsConnectivityLabel.label(true, true, false, true))
        assertEquals("Sync issue", PmsConnectivityLabel.label(true, false, true, true))
        assertEquals("Sync pending", PmsConnectivityLabel.label(true, false, false, true))
        assertEquals("No pending sync", PmsConnectivityLabel.label(true, false, false, false))
    }
}
