package com.example.bookingregister.catalogue

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** Capture only value drafts; never retain windows or Activities in the ViewModel. */
internal fun retainCatalogueDialog(
    host: AppCompatActivity,
    dialog: AlertDialog,
    capture: () -> Unit,
    clear: () -> Unit
) {
    val observer = object : DefaultLifecycleObserver {
        override fun onPause(owner: LifecycleOwner) {
            if (dialog.isShowing) capture()
        }
        override fun onDestroy(owner: LifecycleOwner) {
            owner.lifecycle.removeObserver(this)
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
    }
    dialog.setOnDismissListener {
        host.lifecycle.removeObserver(observer)
        if (!host.isChangingConfigurations) clear()
    }
    host.lifecycle.addObserver(observer)
}
