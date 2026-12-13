package cn.localledger.app

import java.time.LocalDate

internal object CreditReminderDates {
    @JvmStatic
    fun stage(due: LocalDate?, today: LocalDate?, lead: Int): String? {
        require(lead == 0 || lead == 3 || lead == 7) { "提前天数无效" }
        if (due == null || today == null) return null
        if (today == due) return "due"
        return if (lead > 0 && today == due.minusDays(lead.toLong())) "before:$lead" else null
    }
}
