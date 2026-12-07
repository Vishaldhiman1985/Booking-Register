package com.example.bookingregister.ui.shell

import android.os.SystemClock
import android.util.Log

/** Local staging diagnostics only. Fixed screen/phase labels; no business data or identifiers. */
internal class PmsPerformanceMarker(
    packageName: String,
    private val screen: String,
    private val startedAtMillis: Long = SystemClock.elapsedRealtime()
) {
    private val enabled = packageName == "com.bookingregister.app.staging"

    fun mark(phase: String) {
        if (enabled) {
            Log.i("PmsV2Perf", "screen=$screen phase=$phase start_ms=$startedAtMillis elapsed_ms=${SystemClock.elapsedRealtime() - startedAtMillis}")
        }
    }
}
