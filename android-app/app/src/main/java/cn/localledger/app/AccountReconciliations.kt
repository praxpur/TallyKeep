package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Explicit balance reconciliation, stored separately from ordinary income and expenses. */
internal object AccountReconciliations {
    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS account_reconciliations(id TEXT PRIMARY KEY,account_id TEXT NOT NULL,created_at INTEGER NOT NULL,before_balance TEXT NOT NULL,after_balance TEXT NOT NULL,difference TEXT NOT NULL)"
        )
    }

    @JvmStatic
    @Throws(Exception::class)
    fun reconcile(context: Context, id: String, expected: String, after: BigDecimal?): BigDecimal {
        if (after == null || after.scale() > 2) throw IllegalArgumentException("余额最多两位小数")
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            val difference: BigDecimal
            db.beginTransaction()
            try {
                val current = db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", arrayOf(id)).use { c ->
                    if (!c.moveToFirst()) throw IllegalStateException("账户不存在")
                    c.getString(0)
                }
                if (current != expected) throw IllegalStateException("账户余额已变化，请重新核对")
                val before = BigDecimal(current)
                if (before.scale() > 2) throw IllegalStateException("原余额精度无效")
                difference = after.subtract(before)

                val values = ContentValues().apply {
                    put("id", UUID.randomUUID().toString())
                    put("account_id", id)
                    put("created_at", System.currentTimeMillis())
                    put("before_balance", before.toPlainString())
                    put("after_balance", after.toPlainString())
                    put("difference", difference.toPlainString())
                }
                db.insertOrThrow("account_reconciliations", null, values)

                val balance = ContentValues().apply {
                    put("balance", after.toPlainString())
                }
                if (db.update("asset_accounts", balance, "id=? AND balance=?", arrayOf(id, current)) != 1) {
                    throw IllegalStateException("账户余额已变化，请重新核对")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            if (difference.signum() != 0) {
                AccountBalanceAlert.changedAfterCommit(context, db, mapOf(id to difference))
            }
            CreditDueReminders.requestCheck(context)
            return difference
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    fun show(activity: Activity, id: String) {
        val entries = ArrayList<String>()
        try {
            val ledger = Ledger(activity)
            try {
                val db = ledger.writableDatabase
                ensure(db)
                db.rawQuery(
                    "SELECT created_at,before_balance,after_balance,difference FROM account_reconciliations WHERE account_id=? ORDER BY created_at DESC,id",
                    arrayOf(id)
                ).use { c ->
                    while (c.moveToNext()) {
                        val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(c.getLong(0)))
                        entries.add("$date  ${c.getString(1)} → ${c.getString(2)}  差额 ${c.getString(3)}")
                    }
                }
            } finally {
                ledger.close()
            }
        } catch (e: Exception) {
            MaterialAlertDialogBuilder(activity)
                .setMessage("读取核对记录失败：${e.message}")
                .setPositiveButton("确定", null)
                .show()
            return
        }
        if (entries.isEmpty()) {
            MaterialAlertDialogBuilder(activity)
                .setMessage("暂无核对记录。")
                .setPositiveButton("确定", null)
                .show()
            return
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("核对记录")
            .setItems(entries.toTypedArray()) { _, _ -> }
            .setPositiveButton("关闭", null)
            .show()
    }
}
