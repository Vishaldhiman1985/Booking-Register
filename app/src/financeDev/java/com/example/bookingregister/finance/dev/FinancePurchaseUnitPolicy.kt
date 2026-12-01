package com.example.bookingregister.finance.dev

import java.math.BigDecimal
import java.util.Locale

/** Purchase lines retain the selected unit. Stock combines only known equivalent metric units. */
internal object FinancePurchaseUnitPolicy {
    val units = listOf("kg", "gram", "litre", "ml", "piece", "packet", "box", "bottle",
        "dozen", "bag", "roll", "set", "pair", "carton", "ream", "service")

    fun options(stock: String, preferred: String): List<String> =
        if (stock == "service") listOf(stock)
        else (listOf(preferred, stock) + units).filter { it != "service" }.distinct()

    private fun normalized(unit: String): String = when (val label = unit.trim().lowercase(Locale.ROOT)) {
        "g", "grams" -> "gram"
        "kilogram", "kilograms", "kgs" -> "kg"
        "l", "liter", "liters", "litres" -> "litre"
        "millilitre", "millilitres", "milliliter", "milliliters" -> "ml"
        else -> label
    }

    fun stockFamily(unit: String): String = when (val label = normalized(unit)) {
        "kg", "gram" -> "kg"
        "litre", "ml" -> "litre"
        else -> label
    }

    fun exactFactor(from: String, to: String): BigDecimal? {
        val a = normalized(from)
        val b = normalized(to)
        if (a == b) return BigDecimal.ONE
        return when (a to b) {
            "gram" to "kg", "ml" to "litre" -> BigDecimal("0.001")
            "kg" to "gram", "litre" to "ml" -> BigDecimal("1000")
            else -> null
        }
    }

    fun convertStock(quantity: Double, from: String, to: String): Double {
        require(quantity.isFinite() && quantity >= 0.0) { "Invalid stock quantity" }
        val factor = exactFactor(from, to) ?: throw IllegalArgumentException("Different stock units: $from and $to")
        val result = BigDecimal.valueOf(quantity).multiply(factor).toDouble()
        require(result.isFinite() && (quantity == 0.0 || result > 0.0)) { "Invalid converted stock quantity" }
        return result
    }
}
