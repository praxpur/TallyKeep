package cn.localledger.app

import org.json.JSONObject
import java.math.BigDecimal

/** Net income/expense on the record date. Cash posting direction remains unchanged. */
internal object BillAccounting {
    const val POLICY_NOTE = "关联退款按退款发生日期抵扣对应收支"

    @JvmStatic
    fun refund(bill: JSONObject): Boolean = bill.optString("refundOf", "").trim().isNotEmpty()

    @JvmStatic
    fun direction(bill: JSONObject): String {
        val cash = bill.optString("transactionType")
        val role = bill.optString("creditInstallmentRole")
        if (bill.optString("creditInstallmentId", "").trim().isNotEmpty() &&
            bill.optString("creditInstallmentKind") == "statement" &&
            (role == "principal" || role == "settlement_principal" || role == "adjustment")
        ) {
            return "transfer"
        }
        if (!refund(bill)) return cash
        return when (cash) {
            "income" -> "expenses"
            "expenses" -> "income"
            else -> throw IllegalArgumentException("退款的收支方向无效")
        }
    }

    @JvmStatic
    fun amount(bill: JSONObject): BigDecimal {
        val amount = BigDecimal(bill.optString("amount"))
        require(amount.signum() >= 0) { "原始金额不能为负数" }
        return if (refund(bill)) amount.negate() else amount
    }

    @JvmStatic
    fun income(bill: JSONObject): BigDecimal =
        if (direction(bill) == "income") amount(bill) else BigDecimal.ZERO

    @JvmStatic
    fun expense(bill: JSONObject): BigDecimal =
        if (direction(bill) == "expenses") amount(bill) else BigDecimal.ZERO
}
