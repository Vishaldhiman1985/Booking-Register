package com.example.bookingregister.finance.dev

import android.content.Context

/** Default physical stock owner. A group is not itself a department; stable item IDs
 * resolve known exceptions. A manager may override the owner without changing bills or quantities. */
internal object HotelStockDepartmentPolicy {
    const val ALL = "All departments"
    const val REVIEW = "Department not set"
    val owners = listOf("Kitchen", "Housekeeping", "Maintenance", "Bar", "Administration", "Services")
    val order = owners + REVIEW
    fun department(groupId: String?, itemId: String? = null): String {
        val itemOwner = when (itemId) {
            "master_0545", "master_0546", "master_0547", "master_0548", "master_0549",
            "master_0550", "master_0576", "master_0577", "fuel_lpg_refill", "fuel_coal" -> "Kitchen"
            "master_0290", "master_0291", "master_0292", "master_0293", "master_0317" -> "Housekeeping"
            "master_0572", "master_0573", "master_0574", "master_0575", "pool_chlorine", "fuel_diesel" -> "Maintenance"
            "master_1126", "master_1127" -> "Services"
            else -> null
        }
        if (itemOwner != null) return itemOwner
        return when (groupId) {
            "grocery", "vegetables", "dairy", "meat", "bakery", "spices", "frozen", "kitchen",
            "beverages", "disposables" -> "Kitchen"
            "housekeeping", "guest", "linen", "laundry", "cleaning", "furniture", "decor" -> "Housekeeping"
            "electrical", "plumbing", "hardware", "pool", "garden" -> "Maintenance"
            "alcoholic" -> "Bar"
            "office", "it", "uniforms" -> "Administration"
            "services" -> "Services"
            // Generic fuel/custom groups have no trustworthy automatic owner.
            else -> REVIEW
        }
    }
    fun sorted(departments: Collection<String>): List<String> = order.filter { it in departments }
}

/** Stock-only owner overlay; does not modify a purchase, expense or approved quantity. */
internal class HotelStockDepartmentSettings(context: Context) {
    private val prefs = FinanceStorage.prefs(context, "finance_dev_stock_department_owners_v1", Context.MODE_PRIVATE)
    fun owner(itemId: String, groupId: String?): String =
        prefs.getString(itemId, null)?.takeIf { it in HotelStockDepartmentPolicy.owners }
            ?: HotelStockDepartmentPolicy.department(groupId, itemId)
    fun setOwner(itemId: String, owner: String) {
        require(itemId.isNotBlank() && owner in HotelStockDepartmentPolicy.owners) { "Choose a department" }
        check(prefs.edit().putString(itemId, owner).commit()) { "Department was not saved" }
    }
}
