package cn.localledger.app

import java.util.Calendar

/** Six whole local calendar months ending with the selected month. */
internal class ReportPeriod(selected: Calendar) {
    private val first: Calendar = (selected.clone() as Calendar).apply {
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        add(Calendar.MONTH, -5)
    }
    private val afterLast: Calendar = (first.clone() as Calendar).apply {
        add(Calendar.MONTH, 6)
    }

    fun startMillis(): Long = first.timeInMillis

    fun endMillis(): Long = afterLast.timeInMillis

    fun index(time: Long): Int {
        if (time < startMillis() || time >= endMillis()) return -1
        val day = (first.clone() as Calendar).apply { timeInMillis = time }
        val index = (day.get(Calendar.YEAR) - first.get(Calendar.YEAR)) * 12 +
            day.get(Calendar.MONTH) - first.get(Calendar.MONTH)
        return if (index in 0..5) index else -1
    }

    fun monthLabels(): Array<String> = Array(6) { i ->
        val month = (first.clone() as Calendar).apply { add(Calendar.MONTH, i) }
        "${month.get(Calendar.MONTH) + 1}月"
    }
}
