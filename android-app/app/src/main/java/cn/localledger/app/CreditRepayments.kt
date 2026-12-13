package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/** Explicit same-currency repayment records, distinct from ordinary account transfers. */
internal object CreditRepayments {
    private class Account(val id: String, val name: String, val balance: String)

    private class Preview(val from: Account, val to: Account, val fingerprint: String, val anchor: Long)

    private fun money(value: BigDecimal): String = value.setScale(2).toPlainString()

    private fun notice(activity: Activity, message: String?) {
        Toast.makeText(activity, message ?: "操作未完成，请重试", Toast.LENGTH_LONG).show()
    }

    private fun account(db: SQLiteDatabase, id: String, expectedType: String): Account {
        AccountProfiles.ensure(db)
        db.rawQuery(
            "SELECT a.name,a.balance,p.account_type,p.currency FROM asset_accounts a JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",
            arrayOf(id)
        ).use { c ->
            if (!c.moveToFirst() || c.getString(2) != expectedType || c.getString(3) != "CNY") {
                throw IllegalArgumentException("账户不存在，或账户类型／币种已变化")
            }
            val balance = BigDecimal(c.getString(1))
            if (balance.scale() > 2) throw IllegalArgumentException("账户余额精度无效")
            return Account(id, c.getString(0), c.getString(1))
        }
    }

    @Throws(Exception::class)
    private fun credit(db: SQLiteDatabase, id: String): CreditLedgerView.State {
        if (CreditPolicy.read(db, id) == null) throw IllegalStateException("请先确认信用账户的期初和账期规则")
        val state = CreditLedgerView.load(db, id)
        if (state.result == null || state.pending.isNotEmpty()) {
            throw IllegalStateException("信用账期仍有待核对记录，请先在信用账期页面处理")
        }
        return state
    }

    private fun hashPart(digest: MessageDigest, value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        digest.update("${bytes.size}:".toByteArray(StandardCharsets.UTF_8))
        digest.update(bytes)
    }

    /** Full stored versions protect the confirmed allocation from concurrent edits even at net-zero balance. */
    @Throws(Exception::class)
    private fun fingerprint(db: SQLiteDatabase, id: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        hashPart(digest, CreditPolicy.read(db, id).toString())
        db.rawQuery(
            "SELECT anchor_at,billed_unpaid,unbilled,overpayment,balance_snapshot,bills_snapshot FROM credit_opening_anchors WHERE account_id=?",
            arrayOf(id)
        ).use { c ->
            if (!c.moveToFirst()) throw IllegalStateException("信用期初记录缺失")
            for (i in 0 until c.columnCount) hashPart(digest, c.getString(i))
        }
        db.rawQuery("SELECT id,raw FROM bills ORDER BY id", null).use { c ->
            while (c.moveToNext()) {
                val bill = JSONObject(c.getString(1))
                if (id == bill.optString("accountId") ||
                    id == bill.optString("fromAccountId") ||
                    id == bill.optString("toAccountId")
                ) {
                    hashPart(digest, c.getString(0))
                    hashPart(digest, c.getString(1))
                }
            }
        }
        val hex = StringBuilder()
        for (value in digest.digest()) hex.append(String.format(Locale.ROOT, "%02x", value.toInt() and 255))
        return hex.toString()
    }

    @Throws(Exception::class)
    private fun preview(activity: Activity, fromId: String, creditId: String): Preview {
        val ledger = Ledger(activity)
        try {
            val db = ledger.writableDatabase
            db.beginTransaction()
            try {
                val from = account(db, fromId, "normal")
                val to = account(db, creditId, "credit")
                val state = credit(db, creditId)
                val result = Preview(from, to, fingerprint(db, creditId), state.policy!!.getLong("anchor_at"))
                db.setTransactionSuccessful()
                return result
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
    }

    private fun field(activity: Activity, form: LinearLayout, title: String, value: String, inputType: Int): EditText {
        form.addView(TextView(activity).apply { text = title })
        return EditText(activity).apply {
            setSingleLine(true)
            this.inputType = inputType
            setText(value)
        }.also { form.addView(it) }
    }

    @JvmStatic
    fun create(activity: Activity, creditId: String, changed: Runnable) {
        val ids = ArrayList<String>()
        val names = ArrayList<String>()
        try {
            val ledger = Ledger(activity)
            try {
                val db = ledger.writableDatabase
                account(db, creditId, "credit")
                credit(db, creditId)
                db.rawQuery(
                    "SELECT a.id,a.name FROM asset_accounts a JOIN account_profiles p ON p.account_id=a.id WHERE p.account_type='normal' AND p.currency='CNY' ORDER BY a.sort_order,a.rowid",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        if (creditId != c.getString(0)) {
                            ids.add(c.getString(0))
                            names.add(c.getString(1))
                        }
                    }
                }
            } finally {
                ledger.close()
            }
        } catch (error: Exception) {
            notice(activity, error.message)
            return
        }
        if (ids.isEmpty()) {
            MaterialAlertDialogBuilder(activity)
                .setTitle("记录信用还款")
                .setMessage("请先新增或明确设置一个人民币普通付款账户。")
                .setPositiveButton("关闭", null)
                .show()
            return
        }
        val pad = (20 * activity.resources.displayMetrics.density).roundToInt()
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, 0)
        }
        form.addView(TextView(activity).apply { text = "付款账户" })
        val from = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, names)
        }
        form.addView(from)
        val amount = field(activity, form, "还款金额（元）", "", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val defaultTime = System.currentTimeMillis()
        val originalTime = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(defaultTime))
        val whenInput = field(activity, form, "还款记录时间（本机时区，yyyy-MM-dd HH:mm）", originalTime, InputType.TYPE_CLASS_TEXT)
        val remark = field(activity, form, "备注（可选）", "", InputType.TYPE_CLASS_TEXT)
        form.addView(TextView(activity).apply {
            text = "仅记录你已经完成的同额人民币还款，不向银行发起扣款。还款本金不计收入或支出；信用入款按已确认规则优先抵最早已出账欠款，再抵本期待出账，剩余计溢缴款。"
        })
        val scroll = ScrollView(activity).apply { addView(form) }

        val editor = MaterialAlertDialogBuilder(activity)
            .setTitle("记录信用还款")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("核对", null)
            .create()

        editor.setOnShowListener {
            editor.getButton(-1).setOnClickListener {
                try {
                    val selected = from.selectedItemPosition
                    if (selected < 0 || selected >= ids.size) throw IllegalArgumentException("请选择付款账户")
                    val value = BudgetStore.money(amount.text.toString())
                    if (value.signum() <= 0 || value > BigDecimal("9999999999999.99")) {
                        throw IllegalArgumentException("请输入有效的正金额，最多两位小数")
                    }
                    val inputTime = whenInput.text.toString().trim()
                    val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).apply { isLenient = false }
                    val position = ParsePosition(0)
                    val parsed = format.parse(inputTime, position)
                    if (parsed == null || position.index != inputTime.length) {
                        throw IllegalArgumentException("时间格式无效")
                    }
                    val at = if (inputTime == originalTime) defaultTime else parsed.time
                    if (at <= 0 || at > System.currentTimeMillis()) throw IllegalArgumentException("还款时间须为已发生的有效时间")
                    val note = remark.text.toString().trim()
                    if (note.length > 500) throw IllegalArgumentException("备注最多 500 字")
                    val reviewed = preview(activity, ids[selected], creditId)
                    if (at <= reviewed.anchor) {
                        throw IllegalArgumentException("还款时间须晚于已确认的期初记录，历史还款请先核对期初")
                    }
                    val fromBefore = BigDecimal(reviewed.from.balance)
                    val toBefore = BigDecimal(reviewed.to.balance)
                    val fromAfter = fromBefore.subtract(value)
                    val toAfter = toBefore.add(value)
                    val warning = if (fromAfter.signum() < 0) "\n付款账户记录后为负余额，请确认这符合你的实际账目。" else ""
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("确认记录这笔还款？")
                        .setMessage(
                            "${reviewed.from.name}：¥${money(fromBefore)} → ¥${money(fromAfter)}\n" +
                                "${reviewed.to.name}：¥${money(toBefore)} → ¥${money(toAfter)}\n" +
                                "信用账户负数表示欠款、正数表示溢缴。$warning\n" +
                                "本金不计收支；将按已确认的最早欠款、本期、溢缴顺序分配。"
                        )
                        .setNegativeButton("返回核对", null)
                        .setPositiveButton("确认保存") { _, _ -> save(activity, editor, reviewed, value, at, note, changed) }
                        .show()
                } catch (error: Exception) {
                    notice(activity, error.message)
                }
            }
        }
        editor.show()
    }

    private fun save(
        activity: Activity,
        editor: AlertDialog,
        reviewed: Preview,
        value: BigDecimal,
        at: Long,
        note: String,
        changed: Runnable
    ) {
        try {
            val ledger = Ledger(activity)
            try {
                val db = ledger.writableDatabase
                val changes: Map<String, BigDecimal>
                db.beginTransaction()
                try {
                    val currentFrom = account(db, reviewed.from.id, "normal")
                    val currentTo = account(db, reviewed.to.id, "credit")
                    credit(db, currentTo.id)
                    if (currentFrom.balance != reviewed.from.balance ||
                        currentTo.balance != reviewed.to.balance ||
                        fingerprint(db, currentTo.id) != reviewed.fingerprint
                    ) {
                        throw IllegalStateException("账户余额或信用账期已变化，请重新核对")
                    }
                    if (at <= reviewed.anchor || at > System.currentTimeMillis()) {
                        throw IllegalArgumentException("还款时间须晚于期初且不晚于当前时间")
                    }
                    val id = UUID.randomUUID().toString()
                    val bill = JSONObject()
                        .put("billId", id)
                        .put("transactionTime", at)
                        .put("transactionType", "transfer")
                        .put("transferKind", "credit_repayment")
                        .put("accountPostingVersion", 3)
                        .put("currency", "CNY")
                        .put("fromAccountId", currentFrom.id)
                        .put("toAccountId", currentTo.id)
                        .put("amount", value.toPlainString())
                        .put("category", "transfer")
                        .put("type", "credit_repayment")
                        .put("merchant_name", "${currentTo.name}信用还款")
                        .put("remarks", note)
                        .put("isDuplicate", false)
                    Ledger.validateBill(bill)
                    val row = ContentValues().apply {
                        put("id", id)
                        put("transaction_time", at)
                        put("raw", bill.toString())
                    }
                    db.insertOrThrow("bills", null, row)
                    changes = AccountPosting.applyChange(db, null, bill)
                    val after = credit(db, currentTo.id)
                    if (after.actualBalance!!.compareTo(BigDecimal(currentTo.balance).add(value)) != 0) {
                        throw IllegalStateException("还款后的信用余额校验未通过")
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                AccountBalanceAlert.changedAfterCommit(activity, db, changes)
                CreditDueReminders.requestCheck(activity)
            } finally {
                ledger.close()
            }
        } catch (error: Exception) {
            notice(activity, "保存失败：${error.message}")
            return
        }
        editor.dismiss()
        try {
            changed.run()
        } catch (_: Exception) {
            notice(activity, "还款记录已保存，页面刷新失败")
        }
    }

    @JvmStatic
    fun accountName(activity: Activity, id: String): String {
        return try {
            val ledger = Ledger(activity)
            try {
                ledger.readableDatabase.rawQuery("SELECT name FROM asset_accounts WHERE id=?", arrayOf(id)).use { c ->
                    if (c.moveToFirst()) c.getString(0) else "原账户不存在或已回收"
                }
            } finally {
                ledger.close()
            }
        } catch (_: Exception) {
            "账户资料暂不可读取"
        }
    }
}
