package com.example.bookingregister.ui.shell

import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.content.res.ColorStateList
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import com.example.bookingregister.R
import com.example.bookingregister.data.entities.ManagedPropertyEntity
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton

/** Native shell controller. No data repositories, writes or network requests of its own. */
internal class PmsShellController(
    private val activity: AppCompatActivity,
    private val hotelId: String,
    private val userId: String?,
    saved: Bundle?,
    private val onPropertyChanged: () -> Unit
) {
    private val state = PmsShellState.restore(
        matchesOwner(saved, hotelId, userId),
        saved?.getString("pms.destination"),
        saved?.getString("pms.property")
    )
    private val booking: View = activity.findViewById(R.id.pmsBookingDestination)
    private val empty: View = activity.findViewById(R.id.pmsEmptyDestination)
    private val summaryScope: TextView = activity.findViewById(R.id.pmsSummaryScope)
    private val propertyButton: MaterialButton = activity.findViewById(R.id.pmsPropertySelector)
    private val footer: BottomNavigationView = activity.findViewById(R.id.pmsFooter)
    private val ids = listOf(R.id.pmsNavBooking, R.id.pmsNavExpense, R.id.pmsNavPurchase,
        R.id.pmsNavManpower, R.id.pmsNavReports)
    private var properties = emptyList<ManagedPropertyEntity>()
    private var loaded = false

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
                true
            }
        }
        footer.selectedItemId = ids[state.destination.ordinal]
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
        renderProperty()
        if (changed) onPropertyChanged()
    }

    private fun renderDestination() {
        val showBooking = state.destination == PmsDestination.BOOKING
        booking.visibility = if (showBooking) View.VISIBLE else View.INVISIBLE
        empty.visibility = if (showBooking) View.GONE else View.VISIBLE
        ViewCompat.setAccessibilityPaneTitle(empty, footer.menu.findItem(ids[state.destination.ordinal])?.title)
    }

    private fun renderProperty() {
        propertyButton.text = if (!loaded) activity.getString(R.string.pms_loading)
            else properties.firstOrNull { it.remoteId == state.propertyId }?.propertyName
                ?: activity.getString(R.string.pms_all_properties)
        propertyButton.isEnabled = loaded
        summaryScope.visibility = if (state.propertyId == null) View.GONE else View.VISIBLE
    }

    private fun chooseProperty() {
        if (!loaded) return
        val snapshot = properties.toList()
        val propertyIds = listOf<String?>(null) + snapshot.map { it.remoteId }
        val labels = listOf(activity.getString(R.string.pms_all_properties)) + snapshot.map { it.propertyName }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.pms_select_property)
            .setSingleChoiceItems(labels.toTypedArray(), propertyIds.indexOf(state.propertyId).coerceAtLeast(0)) { dialog, index ->
                if (state.selectProperty(propertyIds[index])) {
                    renderProperty()
                    onPropertyChanged()
                }
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    fun returnToBooking(): Boolean {
        if (state.destination == PmsDestination.BOOKING) return false
        footer.selectedItemId = R.id.pmsNavBooking
        return true
    }

    fun save(out: Bundle) {
        out.putString("pms.hotel", hotelId)
        out.putString("pms.user", userId)
        out.putString("pms.destination", state.destination.name)
        out.putString("pms.property", state.propertyId)
    }

    companion object {
        fun matchesOwner(saved: Bundle?, hotel: String, user: String?): Boolean =
            user != null && saved?.getString("pms.user") == user && saved?.getString("pms.hotel") == hotel
    }
}
