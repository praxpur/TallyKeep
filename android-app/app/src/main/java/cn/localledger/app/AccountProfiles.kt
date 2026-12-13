package cn.localledger.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale

/** Account type is independent of its user-defined display group. */
internal object AccountProfiles {
    @JvmStatic
    @Synchronized
    fun ensure(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS account_profiles(account_id TEXT PRIMARY KEY,account_type TEXT NOT NULL,remark TEXT NOT NULL DEFAULT '',currency TEXT NOT NULL DEFAULT '',include_in_net INTEGER NOT NULL DEFAULT 1,hidden INTEGER NOT NULL DEFAULT 0,auto_hide_zero INTEGER NOT NULL DEFAULT 0,card_number TEXT NOT NULL DEFAULT '')"
        )
        var hasCurrency = false
        var hasInclude = false
        var hasHidden = false
        var hasAutoHide = false
        var hasCard = false
        db.rawQuery("PRAGMA table_info(account_profiles)", null).use { c ->
            while (c.moveToNext()) {
                when (c.getString(1)) {
                    "currency" -> hasCurrency = true
                    "include_in_net" -> hasInclude = true
                    "hidden" -> hasHidden = true
                    "auto_hide_zero" -> hasAutoHide = true
                    "card_number" -> hasCard = true
                }
            }
        }
        if (!hasCurrency) db.execSQL("ALTER TABLE account_profiles ADD COLUMN currency TEXT NOT NULL DEFAULT ''")
        if (!hasInclude) db.execSQL("ALTER TABLE account_profiles ADD COLUMN include_in_net INTEGER NOT NULL DEFAULT 1")
        if (!hasHidden) db.execSQL("ALTER TABLE account_profiles ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0")
        if (!hasAutoHide) db.execSQL("ALTER TABLE account_profiles ADD COLUMN auto_hide_zero INTEGER NOT NULL DEFAULT 0")
        if (!hasCard) db.execSQL("ALTER TABLE account_profiles ADD COLUMN card_number TEXT NOT NULL DEFAULT ''")
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun read(db: SQLiteDatabase, id: String?): JSONObject {
        ensure(db)
        val data = JSONObject()
        if (id == null) return data
        db.rawQuery(
            "SELECT account_type,remark,currency,include_in_net,hidden,auto_hide_zero,card_number FROM account_profiles WHERE account_id=?",
            arrayOf(id)
        ).use { c ->
            if (c.moveToFirst()) {
                data.put("account_type", c.getString(0))
                data.put("remark", c.getString(1))
                data.put("currency", c.getString(2))
                data.put("include_in_net", c.getInt(3) != 0)
                data.put("hidden", c.getInt(4) != 0)
                data.put("auto_hide_zero", c.getInt(5) != 0)
                data.put("card_number", c.getString(6))
            }
        }
        return data
    }

    @JvmStatic
    fun values(id: String?, type: String?, remark: String?, currency: String?): ContentValues =
        values(id, type, remark, currency, true, false, false, "")

    @JvmStatic
    fun values(
        id: String?,
        type: String?,
        remark: String?,
        currency: String?,
        includeInNet: Boolean,
        hidden: Boolean,
        autoHideZero: Boolean,
        cardNumber: String?
    ): ContentValues {
        require(!id.isNullOrBlank()) { "账户标识无效" }
        require(type == "normal" || type == "credit") { "账户类型无效" }
        val note = remark?.trim() ?: ""
        require(note.length <= 300) { "账户备注不能超过 300 字" }
        val unit = currency?.trim() ?: ""
        require(unit.isEmpty() || unit == "CNY") { "当前仅支持人民币账户" }
        val card = cardNumber?.trim() ?: ""
        require(card.length <= 30) { "卡号不能超过 30 字" }
        return ContentValues().apply {
            put("account_id", id)
            put("account_type", type)
            put("remark", note)
            put("currency", unit)
            put("include_in_net", if (includeInNet) 1 else 0)
            put("hidden", if (hidden) 1 else 0)
            put("auto_hide_zero", if (autoHideZero) 1 else 0)
            put("card_number", card)
        }
    }

    private fun normalizeCurrency(raw: String?): String {
        val clean = raw?.trim()?.uppercase(Locale.US) ?: ""
        return if (clean.isEmpty()) "CNY" else clean
    }

    @JvmStatic
    fun save(db: SQLiteDatabase, values: ContentValues) {
        if (!db.inTransaction()) throw IllegalStateException("账户资料必须在事务中保存")
        val id = values.getAsString("account_id")
        val next = values.getAsString("currency")
        val nextType = values.getAsString("account_type")
        var previous = ""
        var previousType = ""
        db.rawQuery("SELECT currency,account_type FROM account_profiles WHERE account_id=?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) {
                previous = c.getString(0)
                previousType = c.getString(1)
            }
        }
        CreditInstallmentStore.ensure(db)
        if (previous != next || previousType != nextType) {
            db.rawQuery("SELECT 1 FROM credit_installment_plans WHERE account_id=? LIMIT 1", arrayOf(id)).use { installment ->
                if (installment.moveToFirst()) throw IllegalStateException("已有信用分期记录，不能直接修改账户类型或币种")
            }
        }
        AnnualFeeStore.ensure(db)
        if (previous != next || previousType != nextType) {
            db.rawQuery("SELECT 1 FROM annual_fee_rules WHERE account_id=?", arrayOf(id)).use { fee ->
                if (fee.moveToFirst()) throw IllegalStateException("已有年费规则，不能直接修改账户类型或币种")
            }
        }
        CreditOpening.ensure(db)
        if (previous != next || previousType != nextType) {
            db.rawQuery("SELECT 1 FROM credit_opening_anchors WHERE account_id=?", arrayOf(id)).use { opening ->
                if (opening.moveToFirst()) throw IllegalStateException("已有信用期初记录，不能直接修改账户类型或币种")
            }
        }
        if ((previous != next || (previousType.isNotEmpty() && previousType != nextType)) && hasTransfer(db, id)) {
            throw IllegalStateException("账户已有互转记录，不能直接修改币种或账户类型")
        }
        if (previousType.isNotEmpty() && previousType != nextType && hasAccountBills(db, id)) {
            throw IllegalStateException("账户已有关联账单，不能直接修改账户类型")
        }
        if (previous.isNotEmpty() && next.isNotEmpty() &&
            normalizeCurrency(previous) != normalizeCurrency(next) && hasAccountBills(db, id)
        ) {
            throw IllegalStateException("账户已有关联账单，不能直接修改币种")
        }
        if (db.insertWithOnConflict("account_profiles", null, values, SQLiteDatabase.CONFLICT_REPLACE) == -1L) {
            throw IllegalStateException("账户资料保存失败")
        }
    }

    private fun hasTransfer(db: SQLiteDatabase, id: String): Boolean {
        for (table in arrayOf("bills", "recycled_bills")) {
            val exists = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)).use {
                it.moveToFirst()
            }
            if (!exists) continue
            db.rawQuery("SELECT raw FROM $table WHERE raw LIKE ?", arrayOf("%fromAccountId%")).use { c ->
                while (c.moveToNext()) {
                    try {
                        val bill = JSONObject(c.getString(0))
                        if (bill.optString("transactionType") == "transfer" &&
                            (id == bill.optString("fromAccountId") || id == bill.optString("toAccountId"))
                        ) {
                            return true
                        }
                    } catch (_: JSONException) {
                        throw IllegalStateException("存在无法解析的转账记录，不能修改币种")
                    }
                }
            }
        }
        return false
    }

    private fun hasAccountBills(db: SQLiteDatabase, id: String): Boolean {
        for (table in arrayOf("bills", "recycled_bills")) {
            val exists = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)).use {
                it.moveToFirst()
            }
            if (!exists) continue
            db.rawQuery("SELECT raw FROM $table WHERE raw LIKE ?", arrayOf("%accountId%")).use { c ->
                while (c.moveToNext()) {
                    try {
                        val bill = JSONObject(c.getString(0))
                        if (id == bill.optString("accountId")) return true
                    } catch (_: JSONException) {
                        throw IllegalStateException("存在无法解析的账单记录，不能修改账户类型")
                    }
                }
            }
        }
        return false
    }
}
