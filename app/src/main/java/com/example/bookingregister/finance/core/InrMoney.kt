package com.example.bookingregister.finance.core

import java.math.BigDecimal

/**
 * Exact INR minor units. Bounded to the cross-platform safe integer range;
 * this is an engineering bound, not a business transaction limit.
 * No floating-point input or implicit rounding.
 */
internal data class InrMoney(val paise: Long) : Comparable<InrMoney> {
    init {
        require(paise in -MAX_SAFE_PAISE..MAX_SAFE_PAISE) { "Money outside safe integer range" }
    }

    operator fun plus(other: InrMoney) = InrMoney(Math.addExact(paise, other.paise))
    operator fun minus(other: InrMoney) = InrMoney(Math.subtractExact(paise, other.paise))
    operator fun unaryMinus() = InrMoney(Math.negateExact(paise))
    override fun compareTo(other: InrMoney): Int = paise.compareTo(other.paise)
    fun decimalText(): String = BigDecimal.valueOf(paise, 2).toPlainString()

    companion object {
        const val MAX_SAFE_PAISE = 9_007_199_254_740_991L
        val ZERO = InrMoney(0)
        private val decimal = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]{1,2})?")

        fun parse(text: String): InrMoney {
            val clean = text.trim()
            require(clean.length <= 20 && decimal.matches(clean)) {
                "Use plain decimal INR with at most two fractional digits"
            }
            return InrMoney(BigDecimal(clean).movePointRight(2).longValueExact())
        }

        fun sum(values: Iterable<InrMoney>): InrMoney =
            values.fold(ZERO) { total, value -> total + value }
    }
}
