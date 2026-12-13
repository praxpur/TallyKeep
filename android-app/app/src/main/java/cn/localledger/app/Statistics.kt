package cn.localledger.app

import java.math.BigDecimal
import java.math.RoundingMode

/** Exact signed aggregates. count includes each accepted entry, including refund offsets. */
class Statistics(days: Int) {
    @JvmField val daily: Array<BigDecimal>
    @JvmField val categories: MutableMap<String, BigDecimal> = LinkedHashMap()
    @JvmField var total: BigDecimal = BigDecimal.ZERO
    @JvmField var count: Int = 0
    @JvmField var negativeCount: Int = 0

    init {
        require(days >= 0) { "days must not be negative" }
        daily = Array(days) { BigDecimal.ZERO }
    }

    fun add(day: Int, category: String?, amount: BigDecimal?) {
        if (day < 1 || day > daily.size || amount == null) return
        daily[day - 1] = daily[day - 1].add(amount)
        val key = if (category.isNullOrEmpty()) "其他" else category
        categories[key] = (categories[key] ?: BigDecimal.ZERO).add(amount)
        total = total.add(amount)
        count++
        if (amount.signum() < 0) negativeCount++
    }

    fun sorted(): List<MutableMap.MutableEntry<String, BigDecimal>> {
        val list = ArrayList(categories.entries)
        list.sortWith { a, b -> b.value.compareTo(a.value) }
        return list
    }

    /** Pie slices describe only positive category net amounts, never the signed net total. */
    fun positiveCategoryTotal(): BigDecimal {
        var sum = BigDecimal.ZERO
        for (value in categories.values) {
            if (value.signum() > 0) sum = sum.add(value)
        }
        return sum
    }

    fun hasNegativeCategories(): Boolean = categories.values.any { it.signum() < 0 }

    fun hasDailyValues(): Boolean = daily.any { it.signum() != 0 }

    /** Includes zero so the baseline remains visible for positive, negative and mixed series. */
    internal class SignedRange(values: Array<BigDecimal?>) {
        @JvmField val min: BigDecimal
        @JvmField val max: BigDecimal
        @JvmField val span: BigDecimal

        init {
            var low = BigDecimal.ZERO
            var high = BigDecimal.ZERO
            for (value in values) {
                if (value != null) {
                    if (value < low) low = value
                    if (value > high) high = value
                }
            }
            min = low
            max = high
            span = high.subtract(low)
        }

        fun fractionFromTop(value: BigDecimal?): Float {
            if (span.signum() == 0) return 1f
            return max.subtract(value ?: BigDecimal.ZERO)
                .divide(span, 12, RoundingMode.HALF_UP)
                .toFloat()
        }
    }
}
