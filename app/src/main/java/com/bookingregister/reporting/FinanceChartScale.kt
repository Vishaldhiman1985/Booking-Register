package com.bookingregister.reporting

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** A shared, zero-inclusive monetary axis. Round steps keep comparisons intuitive;
 * negative profit/loss uses the same scale as revenue and expense. */
internal data class FinanceAxisScale(val low: Double, val high: Double, val ticks: List<Double>) {
    companion object {
        fun forValues(values: List<Double>): FinanceAxisScale {
            val finite=values.filter { it.isFinite() }
            val min=minOf(0.0,finite.minOrNull() ?: 0.0)
            val max=maxOf(0.0,finite.maxOrNull() ?: 0.0)
            if(min==0.0 && max==0.0) return FinanceAxisScale(0.0,1.0,listOf(0.0,.25,.5,.75,1.0))
            val desired=((max-min)/4.0).coerceAtLeast(.01)
            val magnitude=10.0.pow(floor(log10(desired)))
            val step=listOf(1.0,2.0,2.5,5.0,10.0).first { it*magnitude>=desired }*magnitude
            val first=floor(min/step).toInt()
            val last=ceil(max/step).toInt()
            val ticks=(first..last).map { it*step }
            return FinanceAxisScale(ticks.first(),ticks.last(),ticks)
        }
    }
}

/** Show as many dates as fit, retaining the first and last and the regular
 * five-day rhythm of the Booking Register monthly revenue chart. */
internal fun financeXAxisIndices(count: Int, width: Float, minimumSpacing: Float): List<Int> {
    if(count<=0) return emptyList()
    if(count==1) return listOf(0)
    val spacing=width/(count-1)
    val step=maxOf(if(count>12)5 else 1,ceil(minimumSpacing/spacing.coerceAtLeast(.01f)).toInt())
    val indices=(0 until count step step).toMutableList()
    if(indices.last()!=count-1) {
        if(indices.size>1 && (count-1-indices.last())*spacing<minimumSpacing) indices.removeAt(indices.lastIndex)
        indices.add(count-1)
    }
    return indices
}
