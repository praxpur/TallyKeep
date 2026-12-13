package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** Reviewed immutable policy snapshot. It never changes an account balance. */
object CreditPolicy {

    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS credit_cycle_policies(account_id TEXT PRIMARY KEY,created_at INTEGER NOT NULL,anchor_at INTEGER NOT NULL,billing_day INTEGER NOT NULL,same_day INTEGER NOT NULL,repay_mode TEXT NOT NULL,repay_value INTEGER NOT NULL,zone TEXT NOT NULL,allocation TEXT NOT NULL,policy_version INTEGER NOT NULL)")
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun read(db: SQLiteDatabase, id: String): JSONObject? {
        ensure(db)
        db.rawQuery("SELECT * FROM credit_cycle_policies WHERE account_id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) return null
            val out = JSONObject()
            for (i in 0 until c.columnCount) {
                if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) {
                    out.put(c.getColumnName(i), c.getLong(i))
                } else {
                    out.put(c.getColumnName(i), c.getString(i))
                }
            }
            return out
        }
    }

    @Throws(Exception::class)
    private fun requireAnchor(db: SQLiteDatabase, id: String): Long {
        CreditOpening.ensure(db)
        val profile = AccountProfiles.read(db, id)
        if ("credit" != profile.optString("account_type") || "CNY" != profile.optString("currency")) {
            throw IllegalArgumentException("仅支持明确为人民币的信用账户")
        }
        db.rawQuery("SELECT anchor_at FROM credit_opening_anchors WHERE account_id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) throw IllegalStateException("请先确认信用期初构成")
            return c.getLong(0)
        }
    }

    @Throws(Exception::class)
    private fun values(input: JSONObject): ContentValues {
        val id = input.getString("account_id")
        val zone = ZoneId.of(input.getString("zone")).id
        val mode = input.getString("repay_mode")
        val allocation = input.getString("allocation")
        val at = input.getLong("created_at")
        val anchor = input.getLong("anchor_at")
        val day = input.getInt("billing_day")
        val same = input.getInt("same_day")
        val repay = input.getInt("repay_value")
        val version = input.getInt("policy_version")
        if (id.trim().isEmpty() || at <= 0 || anchor <= 0 || at < anchor ||
            at > System.currentTimeMillis() + 60000 || (same != 0 && same != 1) ||
            version != 1 || allocation != "oldest_billed_then_unbilled"
        ) {
            throw IllegalArgumentException("账期策略格式无效")
        }
        CreditCycleDates.forDate(Instant.ofEpochMilli(anchor), day, same == 1, mode, repay, ZoneId.of(zone))
        val out = ContentValues()
        out.put("account_id", id)
        out.put("created_at", at)
        out.put("anchor_at", anchor)
        out.put("billing_day", day)
        out.put("same_day", same)
        out.put("repay_mode", mode)
        out.put("repay_value", repay)
        out.put("zone", zone)
        out.put("allocation", allocation)
        out.put("policy_version", version)
        return out
    }

    @JvmStatic
    @Throws(Exception::class)
    fun summary(db: SQLiteDatabase, id: String): String {
        val policy = read(db, id) ?: return "尚未确认账期规则"
        val sameText = if (policy.getInt("same_day") == 1) "本期" else "下期"
        val repayText = if (policy.getString("repay_mode") == "fixed") {
            "还款日 ${policy.getInt("repay_value")} 日"
        } else {
            "出账后 ${policy.getInt("repay_value")} 天还款"
        }
        return "账单日 ${policy.getInt("billing_day")} 日 · 当天消费计入$sameText\n$repayText · ${policy.getString("zone")}\n按最早已出账欠款、本期待出账、溢缴款的顺序分配入款。"
    }

    private fun field(a: Activity, form: LinearLayout, title: String, value: String, number: Boolean): EditText {
        val label = TextView(a)
        label.text = title
        form.addView(label)
        val input = EditText(a)
        input.isSingleLine = true
        input.setText(value)
        input.inputType = if (number) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
        form.addView(input)
        return input
    }

    @JvmStatic
    fun configure(a: Activity, id: String, changed: Runnable) {
        val anchor: Long
        val config: JSONObject
        val ledger = Ledger(a)
        try {
            val db = ledger.writableDatabase
            anchor = requireAnchor(db, id)
            val existing = read(db, id)
            if (existing != null) {
                MaterialAlertDialogBuilder(a)
                    .setTitle("已确认账期规则")
                    .setMessage(summary(db, id) + "\n" + CreditCycleDates.EQUIVALENCE_NOTE + "\n此记录保留已确认规则，不能通过账户资料编辑重新排列历史账期。")
                    .setPositiveButton("关闭", null)
                    .show()
                return
            }
            config = AccountCreditSettings.read(db, id)
        } catch (e: Exception) {
            Toast.makeText(a, e.message, Toast.LENGTH_LONG).show()
            return
        } finally {
            ledger.close()
        }

        val form = LinearLayout(a)
        form.orientation = LinearLayout.VERTICAL
        val pad = (20 * a.resources.displayMetrics.density).roundToInt()
        form.setPadding(pad, 0, pad, 0)
        val billingDayOpt = config.optInt("billing_day", 0)
        val billing = field(a, form, "账单日 1–31", if (billingDayOpt == 0) "" else billingDayOpt.toString(), true)
        val same = CheckBox(a)
        same.text = "账单日当天消费计入本期"
        same.isChecked = !config.optBoolean("same_day_next", true)
        form.addView(same)
        val mode = Spinner(a)
        mode.adapter = ArrayAdapter(a, android.R.layout.simple_spinner_dropdown_item, arrayOf("固定还款日", "账单日后若干天"))
        mode.setSelection(if (config.optString("repay_mode") == "offset") 1 else 0)
        form.addView(mode)
        val repayOpt = config.optInt("repay_value", 0)
        val repay = field(a, form, "还款日 1–31／间隔 1–60 天", if (repayOpt == 0) "" else repayOpt.toString(), true)
        val zone = field(a, form, "账期时区", ZoneId.systemDefault().id, false)
        val note = TextView(a)
        note.text = CreditCycleDates.EQUIVALENCE_NOTE + "\n期初已出账欠款仅作为开账前合计，不会自动还原银行历史各期。此规则用于账内计算，不连接银行。"
        form.addView(note)
        val consent = CheckBox(a)
        consent.text = "确认入款按最早已出账欠款、本期待出账、溢缴款的顺序分配"
        form.addView(consent)
        val scroll = ScrollView(a)
        scroll.addView(form)

        val dialog = MaterialAlertDialogBuilder(a)
            .setTitle("确认信用账期规则")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("核对", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                try {
                    if (!consent.isChecked) throw IllegalArgumentException("请确认还款与收入的分配规则")
                    val input = JSONObject()
                    input.put("account_id", id)
                    input.put("created_at", System.currentTimeMillis())
                    input.put("anchor_at", anchor)
                    input.put("billing_day", billing.text.toString().trim().toInt())
                    input.put("same_day", if (same.isChecked) 1 else 0)
                    input.put("repay_mode", if (mode.selectedItemPosition == 1) "offset" else "fixed")
                    input.put("repay_value", repay.text.toString().trim().toInt())
                    input.put("zone", zone.text.toString().trim())
                    input.put("allocation", "oldest_billed_then_unbilled")
                    input.put("policy_version", 1)
                    val data = values(input)
                    MaterialAlertDialogBuilder(a)
                        .setTitle("保存已核对的规则？")
                        .setMessage("账单日 ${data.getAsInteger("billing_day")}，当天计入${if (same.isChecked) "本期" else "下期"}。\n保存后保留此版本规则，不修改账户余额或已存在账单。")
                        .setNegativeButton("返回核对", null)
                        .setPositiveButton("确认保存") { _, _ ->
                            val saveLedger = Ledger(a)
                            try {
                                val db = saveLedger.writableDatabase
                                ensure(db)
                                db.beginTransaction()
                                try {
                                    if (requireAnchor(db, id) != anchor || read(db, id) != null) {
                                        throw IllegalStateException("期初或规则已变化，请重新打开")
                                    }
                                    val latest = AccountCreditSettings.read(db, id)
                                    AccountCreditSettings.save(
                                        db,
                                        AccountCreditSettings.values(
                                            id,
                                            latest.optString("credit_limit", ""),
                                            data.getAsInteger("billing_day"),
                                            data.getAsString("repay_mode"),
                                            data.getAsInteger("repay_value"),
                                            latest.optString("expiry_month", ""),
                                            latest.optBoolean("same_day_next", true),
                                            latest.optBoolean("credit_ranking", true)
                                        )
                                    )
                                    db.insertOrThrow("credit_cycle_policies", null, data)
                                    db.setTransactionSuccessful()
                                } finally {
                                    db.endTransaction()
                                }
                            } catch (e: Exception) {
                                Toast.makeText(a, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
                                return@setPositiveButton
                            } finally {
                                saveLedger.close()
                            }
                            dialog.dismiss()
                            try {
                                changed.run()
                            } catch (_: Exception) {
                                Toast.makeText(a, "已保存，页面刷新失败", Toast.LENGTH_LONG).show()
                            }
                        }
                        .show()
                } catch (e: Exception) {
                    Toast.makeText(a, e.message ?: "规则格式无效", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(db: SQLiteDatabase, root: JSONObject) {
        ensure(db)
        val rows = JSONArray()
        db.rawQuery("SELECT account_id FROM credit_cycle_policies ORDER BY account_id", null).use { c ->
            while (c.moveToNext()) {
                rows.put(read(db, c.getString(0)))
            }
        }
        root.put("credit_cycle_policies", rows)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun readBackup(db: SQLiteDatabase, root: JSONObject, newAccounts: Set<String>) {
        if (!db.inTransaction()) throw IllegalStateException("账期策略导入必须在事务中执行")
        if (!root.has("credit_cycle_policies")) return
        if (root.opt("credit_cycle_policies") !is JSONArray) throw JSONException("账期策略备份格式无效")
        val seen = HashSet<String>()
        try {
            val rows = root.getJSONArray("credit_cycle_policies")
            for (i in 0 until rows.length()) {
                val incoming = values(rows.getJSONObject(i))
                val id = incoming.getAsString("account_id")
                if (!seen.add(id)) throw IllegalArgumentException("账期策略账户重复")
                if (requireAnchor(db, id) != incoming.getAsLong("anchor_at")) {
                    throw IllegalArgumentException("账期策略与期初不一致")
                }
                val existing = read(db, id)
                if (existing != null) {
                    for (key in incoming.keySet()) {
                        if (incoming.getAsString(key) != existing.optString(key)) {
                            throw IllegalArgumentException("账户已有不同账期策略")
                        }
                    }
                    continue
                }
                if (!newAccounts.contains(id)) throw IllegalArgumentException("新增账期策略不能自动套用已有账户")
                db.insertOrThrow("credit_cycle_policies", null, incoming)
            }
        } catch (e: JSONException) {
            throw e
        } catch (e: Exception) {
            throw JSONException("账期策略导入失败：${e.message}")
        }
    }
}
