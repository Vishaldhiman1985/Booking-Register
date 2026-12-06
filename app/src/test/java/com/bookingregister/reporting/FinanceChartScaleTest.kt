package com.bookingregister.reporting

import org.junit.Assert.*
import org.junit.Test

class FinanceChartScaleTest {
    @Test fun signedFinancialAxisUsesRoundTicksAndCoversEveryValue() {
        val scale=FinanceAxisScale.forValues(listOf(105000.0,-84800.0,65000.0,0.0))
        assertEquals(listOf(-100000.0,-50000.0,0.0,50000.0,100000.0,150000.0),scale.ticks)
        assertEquals("−₹1L",FinanceReportFormat.compact(scale.low))
        assertEquals("₹1.5L",FinanceReportFormat.compact(scale.high))
    }

    @Test fun positiveOnlyAndNegativeOnlyPlotsIncludeZero() {
        val positive=FinanceAxisScale.forValues(listOf(14500.0,5200.0))
        assertEquals(0.0,positive.low,0.0)
        assertEquals(15000.0,positive.high,0.0)
        val negative=FinanceAxisScale.forValues(listOf(-14500.0,-5200.0))
        assertEquals(-15000.0,negative.low,0.0)
        assertEquals(0.0,negative.high,0.0)
    }

    @Test fun zeroAndUnavailableDataHaveAUsableScale() {
        for(values in listOf(emptyList(),listOf(0.0,0.0),listOf(Double.NaN))) {
            val scale=FinanceAxisScale.forValues(values)
            assertEquals(0.0,scale.low,0.0)
            assertTrue(scale.high>scale.low)
            assertEquals(scale.ticks.size,scale.ticks.map(FinanceReportFormat::compact).distinct().size)
        }
    }

    @Test fun axisLabelsRemainAccurateForFractionalAndLakhAmounts() {
        assertEquals("₹0.25",FinanceReportFormat.compact(.25))
        assertEquals("₹1.25L",FinanceReportFormat.compact(125000.0))
        val scale=FinanceAxisScale.forValues(listOf(.034,.031))
        assertTrue(scale.high>=.034)
        assertEquals(scale.ticks.size,scale.ticks.map(FinanceReportFormat::compact).distinct().size)
    }

    @Test fun monthlyLabelsUseFiveDayIntervalsAndKeepBothEnds() {
        assertEquals(listOf(0,5,10,15,20,25,30),financeXAxisIndices(31,300f,20f))
        assertEquals(listOf(0,5,10,15,20,27),financeXAxisIndices(28,270f,30f))
        assertEquals((0..6).toList(),financeXAxisIndices(7,240f,25f))
        assertEquals((0..11).toList(),financeXAxisIndices(12,275f,25f))
        val narrow=financeXAxisIndices(12,180f,25f)
        assertEquals(0,narrow.first())
        assertEquals(11,narrow.last())
        assertTrue(narrow.zipWithNext().all { (a,b)->(b-a)*180f/11>=25f })
    }
}
