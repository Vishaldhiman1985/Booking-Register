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

    @Test fun onlineErrorAndPendingRemainDistinct() {
        assertEquals("Connection issue", PmsConnectivityLabel.label(true, true, false, true))
        assertEquals("Sync issue", PmsConnectivityLabel.label(true, false, true, true))
        assertEquals("Sync pending", PmsConnectivityLabel.label(true, false, false, true))
        assertEquals("No pending sync", PmsConnectivityLabel.label(true, false, false, false))
    }
}
