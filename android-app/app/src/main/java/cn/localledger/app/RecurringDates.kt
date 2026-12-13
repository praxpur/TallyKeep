package cn.localledger.app

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

internal object RecurringDates {
    @JvmStatic
    fun due(anchor: Long, zone: String, unit: String, interval: Int, index: Long): Long {
        require(anchor > 0 && interval in 1..120 && index in 0..1_000_000) { "周期参数无效" }
        val first = Instant.ofEpochMilli(anchor).atZone(ZoneId.of(zone))
        val step = Math.multiplyExact(interval.toLong(), index)
        val date: ZonedDateTime = when (unit) {
            "day" -> first.plusDays(step)
            "week" -> first.plusWeeks(step)
            "month" -> first.plusMonths(step)
            "quarter" -> first.plusMonths(Math.multiplyExact(step, 3))
            "year" -> first.plusYears(step)
            else -> throw IllegalArgumentException("周期类型无效")
        }
        val result = date.toInstant().toEpochMilli()
        require(result > 0 && date.year <= 2100) { "周期日期超过支持范围" }
        return result
    }
}
