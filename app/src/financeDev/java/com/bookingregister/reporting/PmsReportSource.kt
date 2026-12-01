package com.bookingregister.reporting

import java.time.LocalDate

/** Read-only operational inputs: PMS remains the sole owner of its financial records. */
interface PmsReportSource {
    val propertyNames: Map<String, String>
    val firstDate: LocalDate?
    fun period(start: LocalDate, endInclusive: LocalDate, propertyId: String?): PmsPeriodFacts
}

data class PmsPeriodFacts(
    val roomSales: Long? = null,
    val foodSales: Long? = null,
    val otherSales: Long? = null,
    val occupied: Long? = null,
    val available: Long? = null,
    val settlement: Map<String, Long> = emptyMap()
) {
    val totalRevenue: Long?
        get() = if (roomSales != null && foodSales != null && otherSales != null)
            listOf(roomSales, foodSales, otherSales).checkedSum() else null
    val revenueSplit: Map<String, Long>
        get() = buildMap {
            roomSales?.let { put("Room sales", it) }
            foodSales?.let { put("Food sales", it) }
            otherSales?.let { put("Other services", it) }
        }
}
