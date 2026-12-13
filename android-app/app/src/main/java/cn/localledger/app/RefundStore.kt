package cn.localledger.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal

/** Refund validation and balance posting share a single transaction. */
internal object RefundStore {
    class Quote(
        @JvmField val original: JSONObject,
        @JvmField val refunded: BigDecimal,
        @JvmField val remaining: BigDecimal
    )

    class Editing(
        @JvmField val quote: Quote,
        @JvmField val refund: JSONObject
    )

    @JvmStatic
    @Throws(Exception::class)
    fun forEdit(context: Context, id: String): Editing {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            db.beginTransaction()
            try {
                val refund = read(db, id)
                if (!BillAccounting.refund(refund)) throw IllegalArgumentException("这不是关联退款记录")
                if (!BudgetStore.isCny(refund)) throw IllegalArgumentException("外币退款折算编辑尚未接入")
                ledger.validateRefund(db, refund)
                val original = read(db, refund.getString("refundOf"))
                requireOriginal(original)
                val amount = MoneyValues.parse(original.getString("amount"), false)
                val other = ledger.refundTotal(db, original.getString("billId"), id)
                if (other > amount) throw IllegalStateException("已有退款超出原单金额，请先核对")
                return Editing(Quote(original, other, amount.subtract(other)), refund)
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun quote(context: Context, id: String): Quote {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            db.beginTransaction()
            try {
                val original = read(db, id)
                requireOriginal(original)
                val amount = MoneyValues.parse(original.getString("amount"), false)
                val refunded = ledger.refundTotal(db, id, "")
                if (refunded > amount) throw IllegalStateException("已有退款超出原单金额，请先核对")
                return Quote(original, refunded, amount.subtract(refunded))
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
    }

    @Throws(Exception::class)
    private fun read(db: SQLiteDatabase, id: String): JSONObject {
        db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(id)).use { cursor ->
            if (!cursor.moveToFirst()) throw IllegalStateException("原账单已回收或不存在")
            return JSONObject(cursor.getString(0))
        }
    }

    @Throws(JSONException::class)
    private fun requireOriginal(original: JSONObject) {
        Ledger.validateBill(original)
        val direction = original.optString("transactionType")
        if (BillAccounting.refund(original) || (direction != "expenses" && direction != "income")) {
            throw JSONException("只能为原始收入或支出创建退款")
        }
        val reimburseStatus = original.optString("reimburseStatus", "")
        if (ReimbursementStore.STATUS_PENDING == reimburseStatus || ReimbursementStore.STATUS_DONE == reimburseStatus) {
            throw JSONException("已纳入报销流程的账单不能退款，请先取消报销状态")
        }
        if (!BudgetStore.isCny(original)) throw JSONException("当前退款仅支持人民币原单；外币折算尚未接入")
        if (MoneyValues.parse(original.getString("amount"), false).signum() <= 0) {
            throw JSONException("原账单金额须大于零")
        }
        if (original.optString("creditInstallmentId").isNotEmpty() && !InstallmentRefundPolicy.eligible(original)) {
            throw JSONException("账单分期本金属于债务重排，不能按普通支出退款")
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun save(
        context: Context,
        expected: Quote,
        requestId: String,
        amount: BigDecimal,
        time: Long,
        account: String,
        remarks: String,
        installmentAcknowledged: Boolean
    ) {
        save(context, expected, requestId, amount, time, account, remarks, installmentAcknowledged, null)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun save(
        context: Context,
        expected: Quote,
        requestId: String,
        amount: BigDecimal,
        time: Long,
        account: String,
        remarks: String,
        installmentAcknowledged: Boolean,
        expectedRefund: JSONObject?
    ) {
        val validAmount = MoneyValues.parse(amount.toPlainString(), false)
        if (validAmount.signum() <= 0) throw IllegalArgumentException("退款金额须大于零")
        if (time <= 0 || time > System.currentTimeMillis()) throw IllegalArgumentException("退款时间须为有效的过去或当前时间")
        val changes: Map<String, BigDecimal>
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            AccountProfiles.ensure(db)
            db.beginTransaction()
            try {
                val original = read(db, expected.original.getString("billId"))
                requireOriginal(original)
                if (!CreditInstallmentStore.jsonEqual(original, expected.original)) {
                    throw IllegalStateException("原账单已变化，请重新打开退款页")
                }
                if (time < original.optLong("transactionTime", 0L)) {
                    throw IllegalArgumentException("退款时间不能早于原账单交易时间")
                }
                var previous: JSONObject? = null
                if (expectedRefund != null) {
                    previous = read(db, requestId)
                    if (requestId != expectedRefund.getString("billId") ||
                        original.getString("billId") != previous.optString("refundOf") ||
                        !CreditInstallmentStore.jsonEqual(previous, expectedRefund)
                    ) {
                        throw IllegalStateException("退款记录已变化，请重新打开")
                    }
                }
                if (original.optString("creditInstallmentId").isNotEmpty() && !installmentAcknowledged) {
                    throw IllegalArgumentException("请先确认退款不会取消后续分期的说明")
                }
                if (account.isNotEmpty()) {
                    db.rawQuery(
                        "SELECT a.id,p.currency FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",
                        arrayOf(account)
                    ).use { cursor ->
                        if (!cursor.moveToFirst()) throw IllegalStateException("退款账户已移除，请重新选择")
                        val currency = cursor.getString(1)
                        if (!currency.isNullOrEmpty() && currency != "CNY") {
                            throw IllegalArgumentException("退款账户须为人民币账户")
                        }
                    }
                }
                val remaining = MoneyValues.parse(original.getString("amount"), false)
                    .subtract(ledger.refundTotal(db, original.getString("billId"), if (previous == null) "" else requestId))
                if (validAmount > remaining) {
                    throw IllegalArgumentException("退款合计不能超过原单，当前剩余可退 ¥${remaining.toPlainString()}")
                }
                val bill = (if (previous == null) JSONObject() else JSONObject(previous.toString()))
                    .put("billId", requestId)
                    .put("transactionTime", time)
                    .put("transactionType", Ledger.refundDirection(original.getString("transactionType")))
                    .put("transactionStatus", "退款")
                    .put("amount", validAmount)
                    .put("currency", "CNY")
                    .put("category", (previous ?: original).optString("category", "other"))
                    .put("merchant_name", (previous ?: original).optString("merchant_name"))
                    .put("remarks", remarks)
                    .put("type", "refund")
                    .put("refundOf", original.getString("billId"))
                if (previous == null) bill.put("isDuplicate", false)
                bill.remove("accountId")
                bill.remove("accountPostingVersion")
                if (account.isNotEmpty()) bill.put("accountId", account).put("accountPostingVersion", 1)
                ledger.validateRefund(db, bill)
                val row = ContentValues().apply {
                    put("id", requestId)
                    put("transaction_time", time)
                    put("raw", bill.toString())
                }
                if (previous == null) {
                    db.insertOrThrow("bills", null, row)
                } else if (db.update("bills", row, "id=?", arrayOf(requestId)) != 1) {
                    throw IllegalStateException("退款记录不存在")
                }
                changes = AccountPosting.applyChange(db, previous, bill)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            AccountBalanceAlert.changedAfterCommit(context, db, changes)
        } finally {
            ledger.close()
        }
        try {
            CreditDueReminders.requestCheck(context)
        } catch (_: RuntimeException) {
        }
        try {
            LedgerWidgets.refreshAll(context)
        } catch (_: RuntimeException) {
        }
    }
}
