package com.example.bookingregister.finance.pms

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.EditText
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.example.bookingregister.account.domain.BackendAccessManager
import com.example.bookingregister.reporting.property.PropertyReportRawData
import com.example.bookingregister.reporting.property.PropertyReportingDataSource
import com.example.bookingregister.revenue.domain.RevenuePeriod
import com.google.android.material.button.MaterialButton
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID

/** Native page mounted inside the existing Booking Register footer host.
 * Nothing is loaded until the user opens Finance, and closing the tab removes its listeners. */
internal class PmsFinancePage(
    private val host: AppCompatActivity,
    private val hotelId: String,
    private val hotelName: () -> String,
    private val selectedKey: () -> String?,
    private val rememberKey: (String) -> Unit
) : ScrollView(host) {
    private val teal = Color.parseColor("#278C83")
    private val ink = Color.parseColor("#202B39")
    private val muted = Color.parseColor("#596574")
    private val auth = FirebaseAuth.getInstance()
    private val firestore = FirebaseFirestore.getInstance()
    private val uid = auth.currentUser?.uid
    private val body = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(20))
    }
    private var loadJob: Job? = null
    private var writeJob: Job? = null
    private var vendorListener: ListenerRegistration? = null
    private var vendorDialog: AlertDialog? = null
    private var vendorStore: PmsFinanceVendorStore? = null
    private var activeProperty: PmsFinanceProperty? = null
    private var choices: List<PmsFinanceProperty> = emptyList()
    private var raw: PropertyReportRawData? = null
    private var generation = 0
    private var accessUntil = 0L
    private var confirmed = false
    private val authListener = FirebaseAuth.AuthStateListener {
        if (it.currentUser?.uid != uid) {
            stopContent()
            showStatus("Please sign in again.", false)
        }
    }

    init {
        isFillViewport = true
        setBackgroundColor(Color.parseColor("#F5F7F8"))
        addView(body, FrameLayout.LayoutParams(-1, -2))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        auth.addAuthStateListener(authListener)
        load()
    }

    override fun onDetachedFromWindow() {
        stopContent()
        auth.removeAuthStateListener(authListener)
        super.onDetachedFromWindow()
    }

    private fun stopContent() {
        generation++
        vendorListener?.remove()
        vendorListener = null
        vendorDialog?.dismiss()
        vendorDialog = null
        loadJob?.cancel()
        writeJob?.cancel()
        vendorStore = null
        raw = null
        activeProperty = null
        confirmed = false
        accessUntil = 0L
    }

    private fun sessionValid() = uid != null && auth.currentUser?.uid == uid &&
        accessUntil > System.currentTimeMillis()

    private fun showStatus(message: String, retry: Boolean) {
        body.removeAllViews()
        body.addView(label("Finance", 25f, ink, true))
        body.addView(label(message, 15f, muted))
        if (retry) body.addView(button("Retry").apply { setOnClickListener { load() } })
    }

    private suspend fun serverPropertyKeys(): Set<String> =
        firestore.collection("hotels").document(hotelId).collection("managedProperties")
            .get(Source.SERVER).await().documents.filter { it.getBoolean("isDeleted") != true }
            .map { it.id }.toSet()

    private fun load() {
        stopContent()
        val version = generation
        showStatus("Loading Finance…", false)
        if (host.packageName != "com.bookingregister.app.staging" ||
            firestore.app.options.projectId != "booking-register-staging") {
            showStatus("Finance development is staging only.", false)
            return
        }
        if (uid == null || uid != auth.currentUser?.uid) {
            showStatus("Please sign in again.", false)
            return
        }
        loadJob = host.lifecycleScope.launch {
            try {
                val access = BackendAccessManager().getMyAccess()
                if (!PmsFinanceScope.canAccess(access, hotelId)) {
                    showStatus("Finance is available to owners and managers.", false)
                    return@launch
                }
                accessUntil = access.accessUntilMillis
                val serverKeys = serverPropertyKeys()
                val snapshot = PropertyReportingDataSource(host.applicationContext, hotelId).loadRawData()
                if (generation != version || !sessionValid()) return@launch
                val properties = PmsFinanceScope.properties(hotelId, hotelName(), snapshot)
                if (serverKeys != properties.mapNotNull { it.remoteId }.toSet() || properties.isEmpty()) {
                    showStatus("Properties are syncing. Try again shortly.", true)
                    return@launch
                }
                raw = snapshot
                choices = properties
                vendorStore = PmsFinanceVendorStore(hotelId, uid)
                render()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (generation == version) showStatus("Finance could not connect. Try again.", true)
            }
        }
    }

    private fun render() {
        body.removeAllViews()
        val heading = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(label("Finance", 25f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(button("Refresh").apply { setOnClickListener { load() } })
        }
        body.addView(heading)
        val propertyCard = card()
        propertyCard.addView(label("Property", 13f, muted))
        val selection = Spinner(host).apply {
            adapter = ArrayAdapter(host, android.R.layout.simple_spinner_dropdown_item, choices.map { it.label })
            setSelection(choices.indexOfFirst { it.key == selectedKey() }.takeIf { it >= 0 } ?: 0)
            minimumHeight = dp(48)
        }
        propertyCard.addView(selection)
        body.addView(propertyCard)
        val detail = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        body.addView(detail)
        selection.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val property = choices.getOrNull(position) ?: return
                if (activeProperty == property) return
                if (!sessionValid()) { load(); return }
                rememberKey(property.key)
                showProperty(detail, property)
            }
        }
        val initial = choices[selection.selectedItemPosition.coerceIn(0, choices.lastIndex)]
        if (activeProperty != initial) {
            rememberKey(initial.key)
            showProperty(detail, initial)
        }
    }

    private fun showProperty(detail: LinearLayout, property: PmsFinanceProperty) {
        vendorListener?.remove()
        vendorDialog?.dismiss()
        activeProperty = property
        confirmed = false
        detail.removeAllViews()
        val snapshot = raw ?: return
        val now = Calendar.getInstance()
        val period = RevenuePeriod.month(now.get(Calendar.YEAR), now.get(Calendar.MONTH))
        val facts = PmsFinanceBookingFacts.read(snapshot, hotelId, property, period)
        val financialCard = card()
        financialCard.addView(label(SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(now.time), 13f, muted, true))
        val currency = NumberFormat.getCurrencyInstance(Locale("en", "IN")).apply { maximumFractionDigits = 2 }
        financialCard.addView(label("Room revenue", 14f, muted))
        financialCard.addView(label(currency.format(facts.roomRevenue), 26f, teal, true))
        financialCard.addView(label("Room nights  ${facts.roomNights} / ${facts.availableNights}    ·    Occupancy  ${facts.occupancyPercent?.let { "$it%" } ?: "—"}", 14f, ink))
        financialCard.addView(label("Booking Register · Full month", 12f, muted))
        detail.addView(financialCard)

        val vendorCard = card()
        vendorCard.addView(label("Vendors", 20f, ink, true))
        val syncStatus = label("Connecting…", 13f, muted)
        vendorCard.addView(syncStatus)
        val writable = property.remoteId != null || choices.none { it.remoteId != null }
        val add = button("+ Add vendor").apply {
            isEnabled = false
            visibility = if (writable) View.VISIBLE else View.GONE
        }
        vendorCard.addView(add)
        val list = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        vendorCard.addView(list)
        detail.addView(vendorCard)
        val store = vendorStore ?: return
        add.setOnClickListener {
            if (confirmed && sessionValid() && activeProperty == property) addVendor(property, store)
        }
        val token = generation
        vendorListener = store.observe(property.key) { state ->
            if (generation != token || activeProperty != property || !isAttachedToWindow) return@observe
            if (!sessionValid()) {
                stopContent()
                showStatus("Finance access expired. Reconnect.", true)
                return@observe
            }
            confirmed = state.confirmed
            add.isEnabled = state.confirmed && writable
            syncStatus.text = when {
                state.error -> "Sync unavailable · Retry"
                !state.confirmed -> "Waiting for server…"
                else -> "Synced · ${state.vendors.size} vendors"
            }
            list.removeAllViews()
            if (state.confirmed && state.vendors.isEmpty()) list.addView(label("No vendors yet", 14f, muted))
            state.vendors.forEach { vendor ->
                list.addView(label(vendor.name, 16f, ink).apply {
                    setPadding(0, dp(8), 0, dp(8))
                })
            }
            if (state.error) {
                // A permission failure may reflect account revocation. Remove local
                // financial facts too, and require a fresh access check on retry.
                add.isEnabled = false
                vendorDialog?.dismiss()
                host.lifecycleScope.launch {
                    val access = runCatching { BackendAccessManager().getMyAccess() }.getOrNull()
                    if (generation == token && (!sessionValid() || access == null ||
                            !PmsFinanceScope.canAccess(access, hotelId))) {
                        stopContent()
                        showStatus("Finance access unavailable. Reconnect to continue.", true)
                    }
                }
            }
        }
    }

    private fun addVendor(property: PmsFinanceProperty, store: PmsFinanceVendorStore) {
        val input = EditText(host).apply {
            hint = "Vendor name"
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(120))
        }
        val id = UUID.randomUUID().toString()
        val dialog = AlertDialog.Builder(host).setTitle("Add vendor · ${property.label}")
            .setView(input).setNegativeButton("Cancel", null).setPositiveButton("Save", null).create()
        vendorDialog = dialog
        dialog.setOnShowListener {
            val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isEmpty()) { input.error = "Enter vendor name"; return@setOnClickListener }
                if (!sessionValid() || !confirmed || activeProperty != property) {
                    input.error = "Reconnect to Finance"
                    return@setOnClickListener
                }
                save.isEnabled = false
                input.isEnabled = false
                dialog.setCancelable(false)
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false
                writeJob = host.lifecycleScope.launch {
                    try {
                        // Do not interpret a not-yet-synced property list as a single hotel.
                        check(serverPropertyKeys() == choices.mapNotNull { it.remoteId }.toSet())
                        check(sessionValid() && confirmed && activeProperty == property)
                        store.create(property.key, id, name)
                        dialog.dismiss()
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        if (dialog.isShowing) {
                            input.error = "Not confirmed. Retry the same save."
                            save.isEnabled = true
                            // Keep the same name and ID if the first result was interrupted.
                            dialog.setCancelable(true)
                            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = true
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun card() = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.parseColor("#E3E6EA"))
        }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
    }
    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(host).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(4))
    }
    private fun button(value: String) = MaterialButton(host).apply {
        text = value
        isAllCaps = false
        cornerRadius = dp(10)
        backgroundTintList = ColorStateList.valueOf(teal)
        setTextColor(Color.WHITE)
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}
