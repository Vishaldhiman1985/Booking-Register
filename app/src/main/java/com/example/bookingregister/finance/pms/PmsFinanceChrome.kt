package com.example.bookingregister.finance.pms

/** Root footer tabs already announce their section; only non-root destinations need a title. */
internal fun pmsFinanceDetailTitle(
    section: String,
    duesOnly: Boolean = false,
    manpowerDetailTitle: String? = null
): String? = when {
    duesOnly -> "Payments & Dues"
    section == "Vendors" -> "Vendors"
    section == "Manpower" -> manpowerDetailTitle
    section == "Catalog" -> "Global Catalog"
    else -> null
}
