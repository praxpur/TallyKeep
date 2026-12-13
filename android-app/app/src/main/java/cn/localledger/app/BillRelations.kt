package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Splits one bill into two and manages explicit links between existing bills. */
object BillRelations {
    @Throws(Exception::class)
    private fun load(db: SQLiteDatabase, id: String): JSONObject {
        db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) throw IllegalStateException("账单不存在")
            return JSONObject(c.getString(0))
        }
    }

    @Throws(Exception::class)
    private fun write(db: SQLiteDatabase, bill: JSONObject) {
        val v = ContentValues().apply { put("raw", bill.toString()) }
        if (db.update("bills", v, "id=?", arrayOf(bill.getString("billId"))) != 1) {
            throw IllegalStateException("账单不存在")
        }
    }

    private fun has(a: JSONArray?, id: String): Boolean {
        if (a != null) {
            for (i in 0 until a.length()) {
                if (id == a.optString(i)) return true
            }
        }
        return false
    }

    private fun hasTable(db: SQLiteDatabase, name: String): Boolean {
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name)).use { c ->
            return c.moveToFirst()
        }
    }

    @Throws(Exception::class)
    private fun ensureNoReferences(db: SQLiteDatabase, id: String, bill: JSONObject) {
        if (bill.optString("creditInstallmentId", "").isNotEmpty()) {
            throw IllegalArgumentException("信用分期明细不能单独拆分")
        }
        if (bill.has("refundOf") ||
            bill.optString("transactionType") == "transfer" ||
            bill.optString("type") == "transfer"
        ) {
            throw IllegalArgumentException("退款单和转账单不能拆分")
        }
        val links = bill.optJSONArray("linkedBills")
        if (links != null && links.length() > 0) {
            throw IllegalArgumentException("请先解除关联后再拆分")
        }
        BillRecycleBin.ensure(db)
        for (table in arrayOf("bills", "recycled_bills")) {
            if (table == "recycled_bills" && !hasTable(db, table)) continue
            db.rawQuery("SELECT raw FROM $table WHERE id<>?", arrayOf(id)).use { c ->
                while (c.moveToNext()) {
                    val other = JSONObject(c.getString(0))
                    if (id == other.optString("refundOf")) {
                        throw IllegalArgumentException("已有退款的账单不能拆分")
                    }
                    if (has(other.optJSONArray("linkedBills"), id)) {
                        throw IllegalArgumentException("请先解除关联后再拆分")
                    }
                }
            }
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun splitBill(db: SQLiteDatabase, billId: String, part: BigDecimal?): String {
        if (part == null || part.signum() <= 0 || part.scale() > 2) {
            throw IllegalArgumentException("请输入大于零且最多两位小数的金额")
        }
        MoneyValues.parse(part.toPlainString(), false)
        val current = load(db, billId)
        ensureNoReferences(db, current.getString("billId"), current)
        val total = MoneyValues.parse(current.getString("amount"), false)
        val rest = total.subtract(part)
        if (rest.signum() <= 0) throw IllegalArgumentException("第一笔金额须小于原金额")

        val second = JSONObject(current.toString())
        val id = UUID.randomUUID().toString()
        second.put("billId", id)
        second.put("amount", rest.toPlainString())
        second.remove("recurringTaskId")
        second.remove("recurringPeriod")
        second.remove("installmentPlanId")
        second.remove("installmentPeriod")
        second.remove(BillExtras.KEY_PREFERENTIAL_AMOUNT)
        second.remove(BillExtras.KEY_HANDLING_FEE)
        second.remove(BillExtras.KEY_INTEREST)
        second.put("splitFromBillId", current.getString("billId"))
        second.put("type", "split_bill")
        current.put("amount", part.toPlainString())
        write(db, current)

        val row = ContentValues().apply {
            put("id", id)
            put("transaction_time", second.getLong("transactionTime"))
            put("raw", second.toString())
        }
        db.insertOrThrow("bills", null, row)
        return id
    }

    @JvmStatic
    fun split(a: Activity, bill: JSONObject, changed: Runnable) {
        val first = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            hint = "第一笔金额（原金额 ¥${bill.optString("amount")}）"
        }
        val d = MaterialAlertDialogBuilder(a)
            .setTitle("拆分为两笔")
            .setMessage("第二笔金额由原金额减去第一笔；两笔沿用原账单分类、时间和备注。已有退款或关联的账单须先解除关联。 ")
            .setView(first)
            .setNegativeButton("取消", null)
            .setPositiveButton("拆分", null)
            .create()
        d.setOnShowListener {
            d.getButton(-1).setOnClickListener {
                try {
                    val part = MoneyValues.parse(first.text.toString().trim(), false)
                    if (part.signum() <= 0) throw IllegalArgumentException("请输入大于零且最多两位小数的金额")
                    val ledger = Ledger(a)
                    try {
                        val db = ledger.writableDatabase
                        db.beginTransaction()
                        try {
                            splitBill(db, bill.getString("billId"), part)
                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                    } finally {
                        ledger.close()
                    }
                    d.dismiss()
                    changed.run()
                    Toast.makeText(a, "拆分成功", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(a, "拆分失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        d.show()
    }

    @JvmStatic
    fun links(a: Activity, bill: JSONObject, changed: Runnable) {
        val id = bill.optString("billId")
        val ids = ArrayList<String>()
        val names = ArrayList<String>()
        val selectedList = ArrayList<Boolean>()
        try {
            val ledger = Ledger(a)
            try {
                val db = ledger.readableDatabase
                val current = load(db, id)
                val currentBookId = current.optString("bookId", "").trim()
                val currentLinks = current.optJSONArray("linkedBills")
                val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
                db.rawQuery(
                    "SELECT id,raw FROM bills WHERE id<>? ORDER BY transaction_time DESC LIMIT 500",
                    arrayOf(id)
                ).use { c ->
                    while (c.moveToNext()) {
                        val b = JSONObject(c.getString(1))
                        if (!BookStore.billMatchesBook(b, currentBookId)) continue
                        val rowId = c.getString(0)
                        val linked = has(currentLinks, rowId)
                        ids.add(rowId)
                        selectedList.add(linked)
                        val dir = if (b.optString("transactionType") == "income") "收入 " else "支出 "
                        names.add(
                            "${if (linked) "✓ " else ""}${fmt.format(Date(b.optLong("transactionTime")))}  ${dir}¥${b.optString("amount")}  ${b.optString("merchant_name")}"
                        )
                    }
                }
            } finally {
                ledger.close()
            }
        } catch (e: Exception) {
            Toast.makeText(a, "读取失败：${e.message}", Toast.LENGTH_LONG).show()
            return
        }
        if (ids.isEmpty()) {
            Toast.makeText(a, "没有其他账单可关联", Toast.LENGTH_SHORT).show()
            return
        }
        val selected = BooleanArray(ids.size) { selectedList[it] }
        MaterialAlertDialogBuilder(a)
            .setTitle("关联账单（最近 500 条）")
            .setMultiChoiceItems(names.toTypedArray(), selected) { _, i, checked -> selected[i] = checked }
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                try {
                    val ledger = Ledger(a)
                    try {
                        val db = ledger.writableDatabase
                        db.beginTransaction()
                        try {
                            val current = load(db, id)
                            val existing = current.optJSONArray("linkedBills")
                            val updated = JSONArray()
                            if (existing != null) {
                                for (k in 0 until existing.length()) {
                                    if (!ids.contains(existing.optString(k))) {
                                        updated.put(existing.getString(k))
                                    }
                                }
                            }
                            for (i in ids.indices) {
                                val otherId = ids[i]
                                val other = load(db, otherId)
                                val old = other.optJSONArray("linkedBills")
                                val next = JSONArray()
                                if (old != null) {
                                    for (k in 0 until old.length()) {
                                        if (id != old.optString(k)) next.put(old.getString(k))
                                    }
                                }
                                if (selected[i]) {
                                    updated.put(otherId)
                                    next.put(id)
                                }
                                other.put("linkedBills", next)
                                write(db, other)
                            }
                            current.put("linkedBills", updated)
                            write(db, current)
                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                    } finally {
                        ledger.close()
                    }
                    changed.run()
                    Toast.makeText(a, "关联已保存", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(a, "关联失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }
}
