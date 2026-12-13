package cn.localledger.app

import org.json.JSONException
import org.json.JSONObject

/** A posted expense refund does not imply cancellation of future bank installments. */
internal object InstallmentRefundPolicy {
    const val NOTE =
        "仅退回这笔已入账金额；不会取消未来分期、减少后续本金或释放待入账占额。银行已取消后续扣款时，仍需另外核对分期计划。"

    @JvmStatic
    fun eligible(parent: JSONObject): Boolean {
        if (parent.optString("creditInstallmentId", "").isEmpty() ||
            BillAccounting.refund(parent) ||
            parent.optString("transactionType") != "expenses"
        ) {
            return false
        }
        val role = parent.optString("creditInstallmentRole")
        val kind = parent.optString("creditInstallmentKind")
        return (kind == "consume" && (role == "principal" || role == "settlement_principal")) ||
            ((kind == "consume" || kind == "statement") && (role == "fee" || role == "settlement_fee"))
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun validate(parent: JSONObject, refund: JSONObject) {
        if (!eligible(parent)) {
            throw JSONException("该分期明细不能作为普通收支退款；账单分期本金重排需要单独核对")
        }
        if (parent.optString("billId") != refund.optString("refundOf") ||
            refund.optString("transactionType") != "income" ||
            refund.getLong("transactionTime") < parent.getLong("transactionTime")
        ) {
            throw JSONException("分期退款必须关联原明细，且不能早于原明细入账时间")
        }
    }
}
