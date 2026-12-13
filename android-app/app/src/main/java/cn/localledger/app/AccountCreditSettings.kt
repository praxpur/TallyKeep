package cn.localledger.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONException
import org.json.JSONObject
import java.time.YearMonth

/** Optional credit-account configuration; does not infer statement balances. */
internal object AccountCreditSettings {
    @JvmStatic
    @Synchronized
    fun ensure(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS account_credit_settings(account_id TEXT PRIMARY KEY,credit_limit TEXT NOT NULL DEFAULT '',billing_day INTEGER NOT NULL DEFAULT 0,repay_mode TEXT NOT NULL DEFAULT 'fixed',repay_value INTEGER NOT NULL DEFAULT 0,expiry_month TEXT NOT NULL DEFAULT '',same_day_next INTEGER NOT NULL DEFAULT 1,credit_ranking INTEGER NOT NULL DEFAULT 1)"
        )
        var hasSameDay = false
        var hasRanking = false
        db.rawQuery("PRAGMA table_info(account_credit_settings)", null).use { c ->
            while (c.moveToNext()) {
                when (c.getString(1)) {
                    "same_day_next" -> hasSameDay = true
                    "credit_ranking" -> hasRanking = true
                }
            }
        }
        if (!hasSameDay) db.execSQL("ALTER TABLE account_credit_settings ADD COLUMN same_day_next INTEGER NOT NULL DEFAULT 1")
        if (!hasRanking) db.execSQL("ALTER TABLE account_credit_settings ADD COLUMN credit_ranking INTEGER NOT NULL DEFAULT 1")
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun read(db: SQLiteDatabase, id: String?): JSONObject {
        ensure(db)
        val out = JSONObject()
        if (id == null) return out
        db.rawQuery(
            "SELECT credit_limit,billing_day,repay_mode,repay_value,expiry_month,same_day_next,credit_ranking FROM account_credit_settings WHERE account_id=?",
            arrayOf(id)
        ).use { c ->
            if (c.moveToFirst()) {
                out.put("credit_limit", c.getString(0))
                out.put("billing_day", c.getInt(1))
                out.put("repay_mode", c.getString(2))
                out.put("repay_value", c.getInt(3))
                out.put("expiry_month", c.getString(4))
                out.put("same_day_next", c.getInt(5) != 0)
                out.put("credit_ranking", c.getInt(6) != 0)
            }
        }
        return out
    }

    @JvmStatic
    fun values(
        id: String?,
        limit: String?,
        billing: Int,
        mode: String?,
        repay: Int,
        expiry: String?
    ): ContentValues = values(id, limit, billing, mode, repay, expiry, true, true)

    @JvmStatic
    fun values(
        id: String?,
        limit: String?,
        billing: Int,
        mode: String?,
        repay: Int,
        expiry: String?,
        sameDayNext: Boolean,
        creditRanking: Boolean
    ): ContentValues {
        require(!id.isNullOrBlank()) { "账户标识无效" }
        var amount = limit?.trim() ?: ""
        if (amount.isNotEmpty()) {
            val value = try {
                MoneyValues.parse(amount, false)
            } catch (_: IllegalArgumentException) {
                throw IllegalArgumentException("信用额度无效")
            }
            require(value.signum() >= 0 && value.scale() <= 2) { "信用额度须为非负数，最多两位小数" }
            amount = value.toPlainString()
        }
        require(billing in 0..31) { "账单日须为 1–31" }
        require(mode == "fixed" || mode == "offset") { "还款日类型无效" }
        require(repay in 0..(if (mode == "fixed") 31 else 60)) {
            if (mode == "fixed") "还款日须为 1–31" else "还款间隔须为 1–60 天"
        }
        val month = expiry?.trim() ?: ""
        if (month.isNotEmpty()) {
            try {
                YearMonth.parse(month)
            } catch (_: Exception) {
                throw IllegalArgumentException("到期月份格式应为 yyyy-MM")
            }
        }
        return ContentValues().apply {
            put("account_id", id)
            put("credit_limit", amount)
            put("billing_day", billing)
            put("repay_mode", mode)
            put("repay_value", repay)
            put("expiry_month", month)
            put("same_day_next", if (sameDayNext) 1 else 0)
            put("credit_ranking", if (creditRanking) 1 else 0)
        }
    }

    @JvmStatic
    fun save(db: SQLiteDatabase, values: ContentValues) {
        if (!db.inTransaction()) throw IllegalStateException("账户资料必须在事务中保存")
        CreditPolicy.ensure(db)
        val account = values.getAsString("account_id")
        val hasPolicy = db.rawQuery("SELECT 1 FROM credit_cycle_policies WHERE account_id=?", arrayOf(account)).use {
            it.moveToFirst()
        }
        if (hasPolicy) {
            db.rawQuery("SELECT billing_day,repay_mode,repay_value FROM account_credit_settings WHERE account_id=?", arrayOf(account)).use { current ->
                if (current.moveToFirst()) {
                    for (field in arrayOf("billing_day", "repay_mode", "repay_value")) {
                        if (current.getString(current.getColumnIndexOrThrow(field)) != values.getAsString(field)) {
                            throw IllegalStateException("已有账期规则，不能通过账户资料修改历史规则")
                        }
                    }
                }
            }
        }
        if (db.insertWithOnConflict("account_credit_settings", null, values, SQLiteDatabase.CONFLICT_REPLACE) == -1L) {
            throw IllegalStateException("信用账户资料保存失败")
        }
    }
}
