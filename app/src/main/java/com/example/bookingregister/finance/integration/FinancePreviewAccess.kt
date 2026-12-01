package com.example.bookingregister.finance.integration

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.bookingregister.R
import com.example.bookingregister.account.domain.BackendAccessManager
import com.google.android.material.button.MaterialButton
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The production/release UI remains unchanged. The staging-only preview retains the PMS
 * login and permits the existing, unscoped local Finance stores to one verified owner.
 * This is deliberately not the phase 2 property integration or a Finance cloud provider.
 */
object FinancePreviewAccess {
    private const val ENTRY = "com.example.bookingregister.finance.dev.FinanceDevSafetyActivity"
    private const val PREFS = "finance_integration_preview_owner_v1"
    private const val HOTEL = "hotel"
    private const val UID = "uid"

    @Volatile
    private var session: FinancePreviewPolicy.Scope? = null

    private fun isStaging(context: Context): Boolean {
        if (context.packageName != FinancePreviewPolicy.PACKAGE) return false
        val options = runCatching { FirebaseApp.getInstance().options }.getOrNull() ?: return false
        return FinancePreviewPolicy.isStaging(context.packageName, options.projectId, options.applicationId)
    }

    private fun entryIntent(context: Context) = Intent().setComponent(ComponentName(context.packageName, ENTRY))

    @Suppress("DEPRECATION")
    private fun hasInternalEntry(context: Context): Boolean = runCatching {
        val info = context.packageManager.getActivityInfo(ComponentName(context.packageName, ENTRY), 0)
        info.enabled && !info.exported
    }.getOrDefault(false)

    private fun showStagingButton(activity: AppCompatActivity) {
        val button = activity.findViewById<MaterialButton>(R.id.btnFinance)
        // Four tiles on narrow screens: retain the existing tile colours and height.
        val inset = (2 * activity.resources.displayMetrics.density + .5f).toInt()
        listOf(R.id.btnRevenueSummary, R.id.btnFinance, R.id.btnOccupancySummary, R.id.btnBalanceSummary)
            .forEach { id ->
                activity.findViewById<MaterialButton>(id).apply {
                    minWidth = 0
                    minimumWidth = 0
                    setPaddingRelative(inset, paddingTop, inset, paddingBottom)
                }
            }
        button.visibility = View.VISIBLE
    }

    fun bindButton(activity: AppCompatActivity, hotelId: String) {
        // Do not silently hide the preview when the backend access refresh fails.
        // Showing a staging-only button grants no access to Finance data.
        if (!FinancePreviewPolicy.shouldShowEntry(activity.packageName)) return
        showStagingButton(activity)
        val button = activity.findViewById<MaterialButton>(R.id.btnFinance)
        button.setOnClickListener {
            if (!isStaging(activity)) {
                Toast.makeText(activity, "Finance requires the staging Firebase configuration.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (!hasInternalEntry(activity)) {
                Toast.makeText(activity, "Finance module is missing from this staging build.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val uid = FirebaseAuth.getInstance().currentUser?.uid
            if (uid.isNullOrBlank()) {
                Toast.makeText(activity, "Sign in to open Finance.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            button.isEnabled = false
            activity.lifecycleScope.launch {
                try {
                    val access = BackendAccessManager().getMyAccess(forceRefreshToken = true)
                    if (activity.isFinishing || activity.isDestroyed) return@launch
                    if (FirebaseAuth.getInstance().currentUser?.uid != uid) {
                        Toast.makeText(activity, "Your login changed. Open Finance again.", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    if (!FinancePreviewPolicy.isOwner(access.allowed, hotelId, access.hotelId, access.role)) {
                        val message = if (!access.allowed || access.hotelId != hotelId) {
                            "This hotel account could not be verified for Finance."
                        } else {
                            "Finance preview is available to the hotel owner only."
                        }
                        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    val scope = FinancePreviewPolicy.Scope(hotelId, uid)
                    if (!bindScope(activity, scope)) {
                        Toast.makeText(activity, "This Finance preview belongs to another test account.", Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    activity.startActivity(entryIntent(activity))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    Toast.makeText(activity, "Could not verify Finance access. Try again online.", Toast.LENGTH_SHORT).show()
                } finally {
                    button.isEnabled = true
                }
            }
        }
    }

    @Synchronized
    private fun bindScope(context: Context, scope: FinancePreviewPolicy.Scope): Boolean {
        if (!isStaging(context) || FirebaseAuth.getInstance().currentUser?.uid != scope.uid) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!FinancePreviewPolicy.canBind(scope, prefs.getString(HOTEL, null), prefs.getString(UID, null))) return false
        if (!prefs.edit().putString(HOTEL, scope.hotelId).putString(UID, scope.uid).commit()) return false
        session = scope
        return true
    }

    /** Read-only PMS reporting uses the same owner scope as the preview entry. */
    fun verifiedHotelId(context: Context): String? {
        val scope = session ?: return null
        return scope.hotelId.takeIf { canUse(context) && session == scope }
    }

    /** Reopening from a killed process or a different account requires a verified dashboard entry. */
    fun canUse(context: Context): Boolean {
        if (!isStaging(context)) return false
        val scope = session ?: return false
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return uid == scope.uid && prefs.getString(HOTEL, null) == scope.hotelId &&
            prefs.getString(UID, null) == scope.uid
    }
}
