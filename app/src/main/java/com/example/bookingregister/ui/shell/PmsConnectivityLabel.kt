package com.example.bookingregister.ui.shell

/** Device connectivity and last known local synchronization are different facts. */
internal object PmsConnectivityLabel {
    fun label(
        internetValidated: Boolean?,
        onlineLabel: () -> String
    ): String = when (internetValidated) {
        false -> "Offline"
        null -> "Network unknown"
        true -> onlineLabel()
    }

    fun label(
        internetValidated: Boolean?,
        networkSyncError: Boolean,
        syncFailure: Boolean,
        pending: Boolean
    ): String = when {
        internetValidated == false -> "Offline"
        internetValidated == null -> "Network unknown"
        networkSyncError -> "Connection issue"
        syncFailure -> "Sync issue"
        pending -> "Sync pending"
        else -> "No pending sync"
    }
}
