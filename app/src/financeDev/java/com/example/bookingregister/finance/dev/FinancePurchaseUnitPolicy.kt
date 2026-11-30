package com.example.bookingregister.finance.dev

import java.math.BigDecimal

/** Purchase units are display/input preferences, never a migration of stock units. */
internal object FinancePurchaseUnitPolicy {
    val units = listOf("kg", "gram", "litre", "ml", "piece", "packet", "box", "bottle",
        "dozen", "bag", "roll", "set", "pair", "carton", "ream", "service")

    fun exactFactor(purchase: String, stock: String): BigDecimal? {
        if (purchase == stock) return BigDecimal.ONE
        return when (purchase to stock) {
            "gram" to "kg", "ml" to "litre" -> BigDecimal("0.001")
            "kg" to "gram", "litre" to "ml" -> BigDecimal("1000")
            "dozen" to "piece" -> BigDecimal("12")
            "pair" to "piece" -> BigDecimal("2")
            else -> null
        }
    }

    fun options(stock: String, preferred: String): List<String> =
        if (stock == "service") listOf(stock)
        else (listOf(preferred, stock) + units).filter { it != "service" }.distinct()

    fun stockQuantity(input: String, purchase: String, stock: String, confirmedFactor: String = ""): Double {
        require((purchase == "service") == (stock == "service")) { "Services cannot be converted into physical stock" }
        val amount = input.trim().toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Enter a valid quantity")
        require(amount.signum() >= 0) { "Quantity cannot be negative" }
        if (amount.signum() == 0) return 0.0
        val factor = exactFactor(purchase, stock) ?: (confirmedFactor.trim().toBigDecimalOrNull()
            ?: throw IllegalArgumentException("Enter the actual stock quantity in one purchase unit"))
        require(factor.signum() > 0) { "Enter a positive conversion quantity" }
        val result = amount.multiply(factor).toDouble()
        require(result.isFinite() && result > 0.0) { "Quantity is outside the supported range" }
        return result
    }

    fun format(quantity: Double): String = BigDecimal.valueOf(quantity).stripTrailingZeros().toPlainString()

    fun displayedQuantity(stockQuantity: Double, stock: String, preferred: String): Double? =
        exactFactor(preferred, stock)?.let { factor ->
            runCatching { BigDecimal.valueOf(stockQuantity).divide(factor).toDouble() }.getOrNull()
        }

    fun label(stockQuantity: Double, stock: String, preferred: String): String {
        val display = displayedQuantity(stockQuantity, stock, preferred)
        return if (display != null && display.isFinite()) "${format(display)} $preferred"
        else "${format(stockQuantity)} $stock"
    }
}
