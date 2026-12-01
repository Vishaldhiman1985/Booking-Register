package com.example.bookingregister.finance.dev

/** Counting responsibility, not a transaction's accounting department. A shared item is counted once. */
internal object HotelStockDepartmentPolicy {
    const val ALL = "All departments"
    const val SHARED = "Shared stock"
    const val REVIEW = "Unassigned / review"
    val order = listOf("Kitchen", "Housekeeping", "Maintenance", "Bar", "Administration", SHARED, REVIEW)
    fun department(groupId: String?): String = when (groupId) {
        "grocery", "vegetables", "dairy", "meat", "bakery", "spices", "frozen", "kitchen" -> "Kitchen"
        "housekeeping", "guest", "linen", "laundry" -> "Housekeeping"
        "electrical", "plumbing", "hardware", "pool", "garden" -> "Maintenance"
        "alcoholic" -> "Bar"
        "office", "it" -> "Administration"
        "beverages", "disposables", "cleaning", "uniforms", "furniture", "decor", "fuel", "services" -> SHARED
        else -> REVIEW
    }
    fun sorted(departments: Collection<String>): List<String> = order.filter { it in departments }
}
