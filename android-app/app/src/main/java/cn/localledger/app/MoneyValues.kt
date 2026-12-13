package cn.localledger.app

import java.math.BigDecimal

/** Bounded cent-precision values; no floating point or unbounded exponent expansion. */
internal object MoneyValues {
    private val MAX = BigDecimal("9999999999999999.99")

    @JvmStatic
    fun parse(text: String?, allowNegative: Boolean): BigDecimal {
        requireNotNull(text) { "金额格式无效" }
        val trimmed = text.trim()
        require(trimmed.isNotEmpty() && trimmed.length <= 80 && !trimmed.contains('e', ignoreCase = true)) {
            "金额格式无效"
        }
        return try {
            val value = BigDecimal(trimmed)
            if (value.scale() > 2 || value.abs() > MAX || (!allowNegative && (value.signum() < 0 || trimmed.startsWith("-")))) {
                throw NumberFormatException()
            }
            if (value.signum() == 0 && trimmed.startsWith("-")) value.abs() else value
        } catch (_: NumberFormatException) {
            throw IllegalArgumentException("金额须在支持范围内，最多两位小数")
        }
    }
}
