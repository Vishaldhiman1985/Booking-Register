package com.example.bookingregister.ui.shell

import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.FrameLayout
import com.example.bookingregister.catalogue.GlobalCatalogueScreenView
import com.example.bookingregister.vendor.VendorScreenView
import com.example.bookingregister.vendor.OperationalVendorScreenView
import com.example.bookingregister.recurring.RecurringScreenView
import android.content.res.ColorStateList
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import com.example.bookingregister.R
import com.example.bookingregister.masters.MasterScopeBinding
import com.example.bookingregister.data.entities.ManagedPropertyEntity
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton

/** Native shell controller. No data repositories, writes or network requests of its own. */
internal class PmsShellController(
    private val activity: AppCompatActivity,
    private val hotelId: String,
    private val userId: String?,
    saved: Bundle?,
    private val previewMasters: Boolean = false,
    private val onPropertyChanged: () -> Unit
) {
    private val state = PmsShellState.restore(
        matchesOwner(saved, hotelId, userId),
        saved?.getString("pms.destination"),
        saved?.getString("pms.property")
    )
    private val booking: View = activity.findViewById(R.id.pmsBookingDestination)
    private val empty: FrameLayout = activity.findViewById(R.id.pmsEmptyDestination)
    private var catalogue: GlobalCatalogueScreenView? = null
    private var vendors: VendorScreenView? = null
    private var operationalVendors: OperationalVendorScreenView? = null
    private var recurring: RecurringScreenView? = null
    val catalogueAvailable: Boolean get() = activity.packageName == "com.bookingregister.app.staging"
    private val summaryScope: TextView = activity.findViewById(R.id.pmsSummaryScope)
    private val propertyButton: MaterialButton = activity.findViewById(R.id.pmsPropertySelector)
    private val footer: BottomNavigationView = activity.findViewById(R.id.pmsFooter)
    private val ids = listOf(R.id.pmsNavBooking, R.id.pmsNavExpense, R.id.pmsNavPurchase,
        R.id.pmsNavManpower, R.id.pmsNavReports)
    private var properties = emptyList<ManagedPropertyEntity>()
    private var loaded = false
    val masterScope = MasterScopeBinding()

    private fun publishMasterScope() {
        masterScope.update(hotelId,userId,properties.map { it.remoteId },state.propertyId,loaded)
        operationalVendors?.scopeChanged()
    }

    val selectedPropertyId: String? get() = state.propertyId

    init {
        // Prevent unscoped automatic restoration of the widget's selected item.
        footer.isSaveEnabled = false
        footer.itemActiveIndicatorColor = ColorStateList.valueOf(
            ContextCompat.getColor(activity, R.color.pms_nav_indicator)
        )
        footer.setOnItemSelectedListener { item ->
            val index = ids.indexOf(item.itemId)
            if (index < 0) false else {
                state.navigate(PmsDestination.values()[index])
                renderDestination()
                renderProperty()
                true
            }
        }
        footer.selectedItemId = ids[state.destination.ordinal]
        footer.setOnItemReselectedListener {
            if (state.closeDemo()) { renderDestination(); renderProperty() }
        }
        if (matchesOwner(saved, hotelId, userId) && saved?.getBoolean("pms.catalogue") == true) {
            state.openCatalogue(catalogueAvailable)
        }
        if (matchesOwner(saved, hotelId, userId) && saved?.getBoolean("pms.vendors") == true) {
            state.openVendors(catalogueAvailable)
        }
        if (matchesOwner(saved, hotelId, userId) && saved?.getBoolean("pms.recurring") == true) {
            if (previewMasters) state.openRecurring(catalogueAvailable) else state.openVendors(catalogueAvailable)
        }
        propertyButton.setOnClickListener { chooseProperty() }
        renderDestination()
        renderProperty()
    }

    fun updateProperties(items: List<ManagedPropertyEntity>) {
        properties = items.filter { !it.isDeleted && it.hotelRemoteId == hotelId }
            .distinctBy { it.remoteId }
            .sortedWith(compareBy<ManagedPropertyEntity> { it.sortOrder }.thenBy { it.propertyName })
        loaded = true
        val changed = state.updateProperties(properties.map { it.remoteId }.toSet())
        publishMasterScope()
        renderProperty()
        if (changed) onPropertyChanged()
    }

    private fun renderDestination() {
        val showBooking = !state.demoOpen && state.destination == PmsDestination.BOOKING
        booking.visibility = if (showBooking) View.VISIBLE else View.INVISIBLE
        empty.visibility = if (showBooking) View.GONE else View.VISIBLE
        if (state.catalogueOpen) {
            val screen = catalogue ?: GlobalCatalogueScreenView(activity).also {
                empty.addView(it, FrameLayout.LayoutParams(-1, -1))
                catalogue = it
            }
            screen.visibility = View.VISIBLE
            screen.open()
        } else catalogue?.visibility = View.GONE
        if (state.vendorsOpen && previewMasters) {
            val screen = vendors ?: VendorScreenView(activity,openContracts=::openRecurring).also {
                empty.addView(it, FrameLayout.LayoutParams(-1, -1))
                vendors = it
            }
            screen.visibility = View.VISIBLE
            screen.open()
        } else vendors?.hide()
        if (state.vendorsOpen && !previewMasters) {
            val screen = operationalVendors ?: OperationalVendorScreenView(activity,masterScope,{id->
                properties.firstOrNull{it.remoteId==id}?.propertyName ?: "Selected property"
            }).also {
                empty.addView(it,FrameLayout.LayoutParams(-1,-1))
                operationalVendors=it
            }
            screen.visibility=View.VISIBLE
            screen.open()
        } else operationalVendors?.hide()
        if (state.recurringOpen) {
            val screen = recurring ?: RecurringScreenView(activity).also {
                empty.addView(it, FrameLayout.LayoutParams(-1,-1))
                recurring = it
            }
            screen.visibility = View.VISIBLE
            screen.open()
        } else recurring?.hide()
        ViewCompat.setAccessibilityPaneTitle(empty, if (state.recurringOpen) "Recurring Expense Master — DEMO"
            else if (state.vendorsOpen) if(previewMasters) "Vendor Master — DEMO" else "Vendors"
            else if (state.catalogueOpen) "Global Catalog"
            else footer.menu.findItem(ids[state.destination.ordinal])?.title)
    }

    fun openCatalogue() {
        if (state.openCatalogue(catalogueAvailable)) {
            renderDestination()
            renderProperty()
        }
    }

    fun openVendors() {
        if (state.openVendors(catalogueAvailable)) {
            renderDestination()
            renderProperty()
        }
    }

    fun openRecurring() {
        if (previewMasters && state.openRecurring(catalogueAvailable)) {
            renderDestination()
            renderProperty()
        }
    }

    private fun renderProperty() {
        propertyButton.text = if (previewMasters && (state.vendorsOpen || state.recurringOpen)) "DEMO scope below" else if (!loaded) activity.getString(R.string.pms_loading)
            else properties.firstOrNull { it.remoteId == state.propertyId }?.propertyName
                ?: activity.getString(R.string.pms_all_properties)
        propertyButton.isEnabled = loaded && !(previewMasters && (state.vendorsOpen || state.recurringOpen))
        summaryScope.visibility = if (state.propertyId == null) View.GONE else View.VISIBLE
    }

    private fun chooseProperty() {
        if (!loaded || previewMasters && (state.vendorsOpen || state.recurringOpen)) return
        val snapshot = properties.toList()
        val propertyIds = listOf<String?>(null) + snapshot.map { it.remoteId }
        val labels = listOf(activity.getString(R.string.pms_all_properties)) + snapshot.map { it.propertyName }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.pms_select_property)
            .setSingleChoiceItems(labels.toTypedArray(), propertyIds.indexOf(state.propertyId).coerceAtLeast(0)) { dialog, index ->
                if (state.selectProperty(propertyIds[index])) {
                    publishMasterScope()
                    renderProperty()
                    onPropertyChanged()
                }
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun returnToBooking(): Boolean {
        if (state.catalogueOpen && catalogue?.backWithin() == true) return true
        if (state.recurringOpen && recurring?.backWithin() == true) return true
        if (state.recurringOpen) { openVendors(); return true }
        if (state.vendorsOpen && (vendors?.backWithin() == true || operationalVendors?.backWithin() == true)) return true
        if (state.closeDemo()) { renderDestination(); renderProperty(); return true }
        if (state.destination == PmsDestination.BOOKING) return false
        footer.selectedItemId = R.id.pmsNavBooking
        return true
    }

    fun save(out: Bundle) {
        out.putString("pms.hotel", hotelId)
        out.putString("pms.user", userId)
        out.putString("pms.destination", state.destination.name)
        out.putBoolean("pms.catalogue", state.catalogueOpen)
        out.putBoolean("pms.vendors", state.vendorsOpen)
        out.putBoolean("pms.recurring", state.recurringOpen)
        out.putString("pms.property", state.propertyId)
    }

    companion object {
        fun matchesOwner(saved: Bundle?, hotel: String, user: String?): Boolean =
            user != null && saved?.getString("pms.user") == user && saved?.getString("pms.hotel") == hotel
    }
}
