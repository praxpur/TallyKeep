package cn.localledger.app

import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

object AnnualFeeMath {
    class Period(
        @JvmField val start: LocalDate,
        @JvmField val end: LocalDate,
        @JvmField val started: Boolean
    )

    @JvmStatic
    fun period(anchor: LocalDate, today: LocalDate): Period {
        if (today.isBefore(anchor)) return Period(anchor, anchor.plusYears(1), false)
        var years = today.year - anchor.year
        var start = anchor.plusYears(years.toLong())
        if (start.isAfter(today)) {
            years--
            start = anchor.plusYears(years.toLong())
        }
        return Period(start, anchor.plusYears((years + 1).toLong()), true)
    }

    class Entry(@JvmField val date: LocalDate, amount: BigDecimal, refunded: BigDecimal) {
        @JvmField val amount: BigDecimal
        @JvmField val refunded: BigDecimal

        init {
            require(!(amount.signum() < 0 || refunded.signum() < 0 || amount.scale() > 2 || refunded.scale() > 2)) { "交易金额或退款无效" }
            this.amount = amount
            this.refunded = refunded
        }
    }

    class Totals(
        @JvmField val amount: BigDecimal,
        @JvmField val count: Int,
        @JvmField val months: Int
    )

    @JvmStatic
    fun totals(entries: List<Entry>, period: Period, net: Boolean): Totals {
        var amount = BigDecimal.ZERO
        var count = 0
        val months = mutableSetOf<YearMonth>()
        if (period.started) {
            for (entry in entries) {
                if (entry.date.isBefore(period.start) || !entry.date.isBefore(period.end)) continue
                val value = if (net) entry.amount.subtract(entry.refunded).max(BigDecimal.ZERO) else entry.amount
                if (value.signum() == 0) continue
                amount = amount.add(value)
                count++
                months.add(YearMonth.from(entry.date))
            }
        }
        return Totals(amount, count, months.size)
    }

    @JvmStatic
    fun target(metric: String, text: String): String {
        require(listOf("amount", "count", "months").contains(metric)) { "年费门槛类型无效" }
        val value = MoneyValues.parse(text, false)
        require(value.signum() > 0) { "目标必须大于零" }
        require(
            metric == "amount" || !(value.stripTrailingZeros().scale() > 0 || value > BigDecimal(
                if (metric == "months") 12 else 1000000
            ))
        ) { "次数须为整数，月数须为1–12" }
        return value.toPlainString()
    }
}
