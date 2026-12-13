package cn.localledger.app

import java.util.regex.Pattern

/** Conservative Alipay notification parser based on the observed payment notification format. */
object AlipayNotificationParser {
    private const val AMOUNT = "(\\d+(?:\\.\\d{1,2})?)"
    private val EXPENSE = Pattern.compile("你有一笔${AMOUNT}元的支出")
    private val REFUND = Pattern.compile("你收到一笔${AMOUNT}元退款")
    private val INCOME = Pattern.compile("你已成功收款${AMOUNT}元")

    class Result internal constructor(
        @JvmField val amount: String,
        @JvmField val direction: String,
        @JvmField val status: String
    )

    @JvmStatic
    fun parse(title: String?, body: String?): Result? {
        val safeTitle = title ?: ""
        val safeBody = body ?: ""
        if (safeTitle == "交易提醒") {
            val m = EXPENSE.matcher(safeBody)
            if (m.find()) return Result(m.group(1)!!, "expenses", "支付")
        }
        if (safeTitle == "退款提醒") {
            val m = REFUND.matcher(safeBody)
            if (m.find()) return Result(m.group(1)!!, "income", "退款")
        }
        val m = INCOME.matcher(safeTitle)
        if (m.find()) return Result(m.group(1)!!, "income", "收款")
        return null
    }
}
