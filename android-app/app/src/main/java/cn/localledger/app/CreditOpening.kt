package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Collections
import java.util.Date
import kotlin.math.roundToInt

/** An explicitly reviewed opening snapshot. It never changes an account balance or calculates bank dues. */
object CreditOpening {
    private val MAX = BigDecimal("9999999999999.99")

    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS credit_opening_anchors(account_id TEXT PRIMARY KEY,anchor_at INTEGER NOT NULL,billed_unpaid TEXT NOT NULL,unbilled TEXT NOT NULL,overpayment TEXT NOT NULL,balance_snapshot TEXT NOT NULL,bills_snapshot TEXT NOT NULL)")
    }

    private fun money(text: String?, signed: Boolean): BigDecimal {
        if (text == null || text.trim().isEmpty() || text.length > 40) {
            throw IllegalArgumentException("请填写金额")
        }
        try {
            val value = BigDecimal(text.trim())
            if (value.scale() > 2 || value.abs() > MAX || (!signed && value.signum() < 0)) {
                throw NumberFormatException()
            }
            return value.setScale(2)
        } catch (_: NumberFormatException) {
            throw IllegalArgumentException(if (signed) "余额须为有效金额，最多两位小数" else "分桶金额须为非负数，最多两位小数")
        }
    }

    private fun linked(bill: JSONObject, id: String): Boolean {
        return id == bill.optString("accountId", "") ||
            id == bill.optString("fromAccountId", "") ||
            id == bill.optString("toAccountId", "")
    }

    @Throws(Exception::class)
    private fun requireAccount(db: SQLiteDatabase, id: String?, archived: Boolean): String {
        if (id == null || id.trim().isEmpty()) throw IllegalArgumentException("账户标识无效")
        AccountProfiles.ensure(db)
        var balance: String? = null
        db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) balance = c.getString(0)
        }
        if (balance == null && archived) {
            db.rawQuery("SELECT raw FROM recycled_accounts WHERE id=?", arrayOf(id)).use { c ->
                if (c.moveToFirst()) {
                    val account = JSONObject(c.getString(0))
                    if (id != account.optString("id")) throw IllegalArgumentException("回收站账户标识无效")
                    balance = account.getString("balance")
                }
            }
        }
        if (balance == null) throw IllegalStateException("账户不存在")
        val profile = AccountProfiles.read(db, id)
        if ("credit" != profile.optString("account_type") || "CNY" != profile.optString("currency")) {
            throw IllegalArgumentException("仅支持已明确设置为人民币的信用账户")
        }
        money(balance, true)
        return balance!!
    }

    /** A complete history snapshot, not a claim that any individual bill belongs to a bank statement. */
    @Throws(Exception::class)
    private fun capture(db: SQLiteDatabase, id: String): JSONArray {
        val records = JSONArray()
        val ids = HashSet<String>()
        for (table in arrayOf("bills", "recycled_bills")) {
            val exists: Boolean
            db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)).use { c ->
                exists = c.moveToFirst()
            }
            if (!exists) continue
            db.rawQuery("SELECT id,raw FROM $table ORDER BY id", null).use { c ->
                while (c.moveToNext()) {
                    val bill = JSONObject(c.getString(1))
                    if (!linked(bill, id)) continue
                    val billId = c.getString(0)
                    if (billId != bill.optString("billId") || !ids.add(billId)) {
                        throw IllegalStateException("账单标识冲突，无法保存期初快照")
                    }
                    records.put(
                        JSONObject()
                            .put("bill_id", billId)
                            .put("state", if (table == "bills") "live" else "recycled")
                            .put("raw", c.getString(1))
                    )
                }
            }
        }
        return records
    }

    @Throws(Exception::class)
    private fun values(
        id: String?, at: Long, billed: String?, unbilled: String?,
        overpayment: String?, balance: String?, raw: String
    ): ContentValues {
        if (id == null || id.trim().isEmpty() || id.length > 200) {
            throw IllegalArgumentException("账户标识无效")
        }
        if (at <= 0 || at > System.currentTimeMillis() + 60000) {
            throw IllegalArgumentException("期初锚点时间无效")
        }
        val b = money(billed, false)
        val u = money(unbilled, false)
        val o = money(overpayment, false)
        val total = money(balance, true)
        if (o.subtract(b).subtract(u).compareTo(total) != 0) {
            throw IllegalArgumentException("分桶合计与账户余额不一致；须满足余额＝溢缴款－已出账未还－本期未出账")
        }
        val records = JSONArray(raw)
        val seen = HashSet<String>()
        for (i in 0 until records.length()) {
            val item = records.getJSONObject(i)
            val billId = item.getString("bill_id")
            val state = item.getString("state")
            val bill = JSONObject(item.getString("raw"))
            if (billId.isEmpty() || !seen.add(billId) || billId != bill.optString("billId") ||
                (state != "live" && state != "recycled") || !linked(bill, id)
            ) {
                throw IllegalArgumentException("期初账单快照的标识、状态或账户关联无效")
            }
        }
        val out = ContentValues()
        out.put("account_id", id)
        out.put("anchor_at", at)
        out.put("billed_unpaid", b.toPlainString())
        out.put("unbilled", u.toPlainString())
        out.put("overpayment", o.toPlainString())
        out.put("balance_snapshot", total.toPlainString())
        out.put("bills_snapshot", records.toString())
        return out
    }

    @Throws(JSONException::class)
    private fun read(db: SQLiteDatabase, id: String): JSONObject? {
        ensure(db)
        db.rawQuery(
            "SELECT account_id,anchor_at,billed_unpaid,unbilled,overpayment,balance_snapshot,bills_snapshot FROM credit_opening_anchors WHERE account_id=?",
            arrayOf(id)
        ).use { c ->
            if (!c.moveToFirst()) return null
            val out = JSONObject()
            for (i in 0 until c.columnCount) {
                if (c.getColumnName(i) == "anchor_at") {
                    out.put(c.getColumnName(i), c.getLong(i))
                } else {
                    out.put(c.getColumnName(i), c.getString(i))
                }
            }
            return out
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun summary(db: SQLiteDatabase, id: String): String {
        val anchor = read(db, id) ?: return "尚未确认信用账户期初构成"
        return "期初确认于 " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(anchor.getLong("anchor_at"))) +
            "\n已出账未还 ¥" + anchor.getString("billed_unpaid") + " · 本期未出账 ¥" + anchor.getString("unbilled") + " · 溢缴款 ¥" + anchor.getString("overpayment") +
            "\n这是确认时的期初记录，不是当前银行应还金额。"
    }

    private fun label(activity: Activity, value: String): TextView {
        val text = TextView(activity)
        text.text = value
        text.textSize = 14f
        text.setPadding(0, 8, 0, 8)
        return text
    }

    private fun field(activity: Activity, form: LinearLayout, title: String): EditText {
        form.addView(label(activity, title))
        val value = EditText(activity)
        value.isSingleLine = true
        value.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        value.setText("0.00")
        form.addView(value)
        return value
    }

    @JvmStatic
    fun configure(activity: Activity, id: String, changed: Runnable) {
        val expectedBalance: String
        val ledger = Ledger(activity)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            val existing = read(db, id)
            if (existing != null) {
                showExisting(activity, existing)
                return
            }
            expectedBalance = requireAccount(db, id, false)
        } catch (e: Exception) {
            Toast.makeText(activity, "读取信用期初失败：${e.message}", Toast.LENGTH_LONG).show()
            return
        } finally {
            ledger.close()
        }

        val form = LinearLayout(activity)
        form.orientation = LinearLayout.VERTICAL
        val pad = (20 * activity.resources.displayMetrics.density).roundToInt()
        form.setPadding(pad, 0, pad, 0)
        form.addView(label(activity, "当前账户余额 ¥${moneyDisplay(expectedBalance)}。负数表示欠款。请按银行账单填写以下期初构成；此操作不修改账户余额。"))
        val billed = field(activity, form, "已出账未还（元）")
        val unbilled = field(activity, form, "本期未出账（元）")
        val overpayment = field(activity, form, "溢缴款（元）")
        form.addView(label(activity, "分桶合计须与当前余额相等。只保存一次期初记录及已有明确关联账单的版本快照；没有账户归属的旧账单不会被自动分配。快照本身不证明某笔账单属于银行哪一期。"))
        val scroll = ScrollView(activity)
        scroll.addView(form)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("确认信用账户期初")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("核对", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                val b: String
                val u: String
                val o: String
                val snapshot: String
                val at = System.currentTimeMillis()
                try {
                    b = money(billed.text.toString(), false).toPlainString()
                    u = money(unbilled.text.toString(), false).toPlainString()
                    o = money(overpayment.text.toString(), false).toPlainString()
                    val checkLedger = Ledger(activity)
                    try {
                        val db = checkLedger.writableDatabase
                        ensure(db)
                        db.beginTransaction()
                        try {
                            if (read(db, id) != null) throw IllegalStateException("账户已有期初记录，请重新打开")
                            val balance = requireAccount(db, id, false)
                            if (balance != expectedBalance) throw IllegalStateException("账户余额已变化，请重新打开核对")
                            snapshot = capture(db, id).toString()
                            values(id, at, b, u, o, balance, snapshot)
                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                    } finally {
                        checkLedger.close()
                    }
                } catch (e: Exception) {
                    Toast.makeText(activity, "核对未通过：${e.message}", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                try {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("保存这份期初记录？")
                        .setMessage(
                            "记录时刻：" + DateFormat.getDateTimeInstance().format(Date(at)) +
                                "\n账户余额 ¥" + moneyDisplay(expectedBalance) +
                                "\n已出账未还 ¥" + b + "\n本期未出账 ¥" + u + "\n溢缴款 ¥" + o +
                                "\n已有明确关联账单快照 " + JSONArray(snapshot).length() + " 条\n保存后不可直接覆盖；它不是当前银行应还金额，也不会修改账户余额。"
                        )
                        .setNegativeButton("返回核对", null)
                        .setPositiveButton("确认保存") { _, _ ->
                            val saveLedger = Ledger(activity)
                            try {
                                val db = saveLedger.writableDatabase
                                ensure(db)
                                db.beginTransaction()
                                try {
                                    if (read(db, id) != null) throw IllegalStateException("已有期初记录，不能覆盖")
                                    val current = requireAccount(db, id, false)
                                    if (current != expectedBalance || capture(db, id).toString() != snapshot) {
                                        throw IllegalStateException("账户余额或关联账单已变化，请重新核对")
                                    }
                                    db.insertOrThrow("credit_opening_anchors", null, values(id, at, b, u, o, current, snapshot))
                                    db.setTransactionSuccessful()
                                } finally {
                                    db.endTransaction()
                                }
                            } catch (e: Exception) {
                                Toast.makeText(activity, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
                                return@setPositiveButton
                            } finally {
                                saveLedger.close()
                            }
                            dialog.dismiss()
                            try {
                                changed.run()
                            } catch (_: Exception) {
                                Toast.makeText(activity, "已保存，页面刷新失败", Toast.LENGTH_LONG).show()
                            }
                        }
                        .show()
                } catch (e: Exception) {
                    Toast.makeText(activity, "无法显示核对结果：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }

    private fun moneyDisplay(value: String): String {
        return try {
            money(value, true).toPlainString()
        } catch (_: Exception) {
            value
        }
    }

    @Throws(Exception::class)
    private fun showExisting(activity: Activity, anchor: JSONObject) {
        val id = anchor.getString("account_id")
        val description: String
        val ledger = Ledger(activity)
        try {
            description = summary(ledger.writableDatabase, id)
        } finally {
            ledger.close()
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("信用账户期初记录")
            .setMessage(
                description + "\n当时账户余额 ¥" + anchor.getString("balance_snapshot") +
                    "\n账单版本快照 " + JSONArray(anchor.getString("bills_snapshot")).length() +
                    " 条\n期初记录保留，后续账单变化不自动重写它。"
            )
            .setPositiveButton("关闭", null)
            .show()
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(db: SQLiteDatabase, root: JSONObject) {
        ensure(db)
        val anchors = JSONArray()
        db.rawQuery("SELECT account_id FROM credit_opening_anchors ORDER BY account_id", null).use { c ->
            while (c.moveToNext()) {
                anchors.put(read(db, c.getString(0)))
            }
        }
        root.put("credit_opening_anchors", anchors)
    }

    /** Caller must ensure before beginning its import transaction. Historical raw snapshots need not equal current bills. */
    @JvmStatic
    @Throws(JSONException::class)
    fun readBackup(db: SQLiteDatabase, root: JSONObject) {
        readBackup(db, root, Collections.emptySet())
    }

    /** Only a newly imported account may receive a previously absent anchor during a merge restore. */
    @JvmStatic
    @Throws(JSONException::class)
    fun readBackup(db: SQLiteDatabase, root: JSONObject, newAccounts: Set<String>?) {
        if (!db.inTransaction()) throw IllegalStateException("信用期初导入必须在事务中执行")
        if (!root.has("credit_opening_anchors")) return
        if (root.opt("credit_opening_anchors") !is JSONArray) throw JSONException("信用期初备份格式无效")
        val anchors = root.getJSONArray("credit_opening_anchors")
        val seen = HashSet<String>()
        try {
            for (i in 0 until anchors.length()) {
                val item = anchors.getJSONObject(i)
                val id = item.getString("account_id")
                if (!seen.add(id)) throw IllegalArgumentException("信用期初账户重复")
                requireAccount(db, id, true)
                val incoming = values(
                    id,
                    item.getLong("anchor_at"),
                    item.getString("billed_unpaid"),
                    item.getString("unbilled"),
                    item.getString("overpayment"),
                    item.getString("balance_snapshot"),
                    item.getString("bills_snapshot")
                )
                val existing = read(db, id)
                if (existing != null) {
                    for (key in incoming.keySet()) {
                        if (incoming.getAsString(key) != existing.optString(key)) {
                            throw IllegalArgumentException("账户已有不同的信用期初记录，不能覆盖")
                        }
                    }
                    continue
                }
                if (newAccounts == null || !newAccounts.contains(id)) {
                    throw IllegalArgumentException("新增信用期初涉及已有账户，不能自动合并历史锚点")
                }
                db.insertOrThrow("credit_opening_anchors", null, incoming)
            }
        } catch (e: JSONException) {
            throw e
        } catch (e: Exception) {
            throw JSONException("信用期初导入失败：${e.message}")
        }
    }
}
