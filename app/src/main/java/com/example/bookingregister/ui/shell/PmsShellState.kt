package com.example.bookingregister.ui.shell

/** Presentation state only: this never grants access or changes a write target. */
internal enum class PmsDestination { BOOKING, EXPENSE, PURCHASE, MANPOWER, REPORTS }

internal class PmsShellState(
    initialDestination: PmsDestination = PmsDestination.BOOKING,
    initialProperty: String? = null
) {
    var destination = initialDestination
        private set
    var propertyId = initialProperty
        private set
    private var available = emptySet<String>()
    var catalogueOpen = false
        private set

    var vendorsOpen = false
        private set
    var recurringOpen = false
        private set
    val demoOpen: Boolean get() = catalogueOpen || vendorsOpen || recurringOpen
    fun openRecurring(staging: Boolean): Boolean {
        if (!staging) return false
        closeDemo()
        recurringOpen = true
        return true
    }
    fun closeRecurring(): Boolean {
        if (!recurringOpen) return false
        recurringOpen = false
        return true
    }
    fun openVendors(staging: Boolean): Boolean {
        if (!staging) return false
        catalogueOpen = false
        recurringOpen = false
        vendorsOpen = true
        return true
    }
    fun closeVendors(): Boolean {
        if (!vendorsOpen) return false
        vendorsOpen = false
        return true
    }
    fun closeDemo(): Boolean = closeCatalogue() || closeVendors() || closeRecurring()

    fun openCatalogue(staging: Boolean): Boolean {
        if (!staging) return false
        vendorsOpen = false
        recurringOpen = false
        catalogueOpen = true
        return true
    }

    fun closeCatalogue(): Boolean {
        if (!catalogueOpen) return false
        catalogueOpen = false
        return true
    }

    fun navigate(destination: PmsDestination) {
        catalogueOpen = false
        vendorsOpen = false
        recurringOpen = false
        this.destination = destination
    }

    fun updateProperties(ids: Set<String>): Boolean {
        available = ids
        if (propertyId != null && propertyId !in ids) {
            propertyId = null
            return true
        }
        return false
    }

    fun selectProperty(id: String?): Boolean {
        if (id != null && id !in available) return false
        if (id == propertyId) return false
        propertyId = id
        return true
    }

    companion object {
        fun restore(sameOwner: Boolean, destination: String?, property: String?): PmsShellState {
            if (!sameOwner) return PmsShellState()
            return PmsShellState(
                PmsDestination.values().firstOrNull { it.name == destination } ?: PmsDestination.BOOKING,
                property
            )
        }
    }
}
