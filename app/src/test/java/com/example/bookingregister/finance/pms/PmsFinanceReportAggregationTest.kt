package com.example.bookingregister.finance.pms

import com.bookingregister.reporting.PmsPeriodFacts
import org.junit.Assert.*
import org.junit.Test

class PmsFinanceReportAggregationTest {
    @Test fun sumsSeparatePropertiesWithoutAveragingOccupancy() {
        val a=PmsPeriodFacts(100L,20L,0L,2L,10L,mapOf("GST" to 5L))
        val b=PmsPeriodFacts(200L,10L,5L,8L,20L,mapOf("GST" to 10L))
        val combined=combinePropertyFacts(listOf(a,b))
        assertEquals(335L,combined.totalRevenue)
        assertEquals(10L,combined.occupied)
        assertEquals(30L,combined.available)
        assertEquals(mapOf("GST" to 15L),combined.settlement)
    }
    @Test fun unknownInputsDoNotBecomeZero() {
        val result=combinePropertyFacts(listOf(PmsPeriodFacts(100L,0L,0L,1L,2L,mapOf("GST" to 5L)),PmsPeriodFacts()))
        assertNull(result.roomSales)
        assertNull(result.totalRevenue)
        assertNull(result.available)
        assertTrue(result.settlement.isEmpty())
        assertEquals(PmsPeriodFacts(),combinePropertyFacts(emptyList()))
    }
}
