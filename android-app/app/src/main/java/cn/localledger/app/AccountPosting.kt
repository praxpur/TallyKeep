package cn.localledger.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.util.Locale

/** Applies explicit versioned account postings in the caller's database transaction. */
internal object AccountPosting {
    @JvmStatic
    fun linked(bill: JSONObject?): Boolean = bill != null && bill.has("accountPostingVersion")

    @JvmStatic
    @Throws(JSONException::class)
    fun accountIds(bill: JSONObject?): List<String> {
        val ids = ArrayList<String>()
        if (bill == null || !linked(bill)) return ids
        val version = bill.optInt("accountPostingVersion", -1)
        when (version) {
            1 -> {
                val id = bill.optString("accountId", "").trim()
                if (id.isEmpty()) throw JSONException("账户记账缺少账户标识")
                ids.add(id)
            }
            2, 3 -> {
                val from = bill.optString("fromAccountId", "").trim()
                val to = bill.optString("toAccountId", "").trim()
                if (from.isEmpty() || to.isEmpty() || from == to) {
                    throw JSONException("账户互转需要两个不同账户")
                }
                ids.add(from)
                ids.add(to)
            }
            else -> throw JSONException("不支持的账户记账版本")
        }
        return ids
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun accountId(bill: JSONObject?): String {
        val ids = accountIds(bill)
        if (ids.size != 1) throw JSONException("记录不是单账户账单")
        return ids[0]
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun delta(bill: JSONObject?): BigDecimal {
        if (bill == null || !linked(bill)) return BigDecimal.ZERO
        if (bill.optInt("accountPostingVersion", -1) != 1) {
            throw JSONException("账户互转包含两个账户变动")
        }
        val direction = bill.optString("transactionType")
        if (direction != "income" && direction != "expenses") {
            throw JSONException("账户记账方向无效")
        }
        return try {
            val amount = MoneyValues.parse(bill.getString("amount"), false)
            if (direction == "expenses") amount.negate() else amount
        } catch (_: IllegalArgumentException) {
            throw JSONException("账户记账金额无效")
        }
    }

    @Throws(JSONException::class)
    private fun effects(bill: JSONObject?): Map<String, BigDecimal> {
        val result = LinkedHashMap<String, BigDecimal>()
        if (bill == null || !linked(bill)) return result
        val ids = accountIds(bill)
        if (bill.optInt("accountPostingVersion", -1) == 1) {
            result[ids[0]] = delta(bill)
            return result
        }
        val repayment = bill.optInt("accountPostingVersion", -1) == 3
        if (bill.optString("transactionType") != "transfer" ||
            bill.optString("transferKind") != (if (repayment) "credit_repayment" else "account_transfer") ||
            bill.optString("currency") != "CNY" ||
            bill.has("transferFee") || bill.has("transferSubsidy") ||
            bill.has("amountReceived") || bill.has("fee") ||
            bill.has("subsidy") || bill.has("exchangeRate") || bill.has("destinationAmount")
        ) {
            throw JSONException("仅支持人民币同额无手续费账户互转")
        }
        try {
            val amount = MoneyValues.parse(bill.getString("amount"), false)
            if (amount.signum() <= 0) throw NumberFormatException()
            result[ids[0]] = amount.negate()
            result[ids[1]] = amount
            return result
        } catch (_: IllegalArgumentException) {
            throw JSONException("账户互转金额无效")
        }
    }

    private fun normalizeCurrency(raw: String?): String {
        val clean = raw?.trim()?.uppercase(Locale.US) ?: ""
        return if (clean.isEmpty()) "CNY" else clean
    }

    private fun tableExists(db: SQLiteDatabase, name: String): Boolean {
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name)).use { c ->
            return c.moveToFirst()
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun validate(bill: JSONObject?) {
        effects(bill)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun validateTransferAccounts(db: SQLiteDatabase, bill: JSONObject?) {
        if (bill == null || !linked(bill)) return
        val version = bill.optInt("accountPostingVersion", -1)
        if (version == 1) {
            effects(bill)
            val id = accountIds(bill)[0]
            val billRaw = if (bill.isNull("currency")) "" else bill.optString("currency", "")
            val billCurrency = normalizeCurrency(billRaw)
            if (!db.isReadOnly) AccountProfiles.ensure(db)
            val hasProfiles = tableExists(db, "account_profiles")
            val sql = if (hasProfiles) {
                "SELECT a.id,p.currency FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?"
            } else {
                "SELECT id,'' FROM asset_accounts WHERE id=?"
            }
            db.rawQuery(sql, arrayOf(id)).use { c ->
                if (!c.moveToFirst()) throw JSONException("关联账户不存在")
                val accountCurrency = normalizeCurrency(if (c.isNull(1)) "" else c.getString(1))
                if (billCurrency != accountCurrency) {
                    throw JSONException("账单币种（$billCurrency）与账户币种（$accountCurrency）不一致，不能直接按 1:1 记入账户")
                }
            }
            return
        }
        effects(bill)
        var side = 0
        for (id in accountIds(bill)) {
            db.rawQuery(
                "SELECT a.id,p.currency,p.account_type FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",
                arrayOf(id)
            ).use { c ->
                if (!c.moveToFirst()) throw JSONException("转账账户不存在")
                val expected = if (version == 3 && side == 1) "credit" else "normal"
                if (c.getString(1) != "CNY" || c.getString(2) != expected) {
                    throw JSONException(
                        if (version == 3) "信用还款需要人民币普通付款账户和信用收款账户"
                        else "仅支持已明确设置为人民币的普通账户互转"
                    )
                }
            }
            side++
        }
    }

    @JvmStatic
    fun removalMessage(bill: JSONObject?): String {
        if (bill == null || !linked(bill)) return ""
        return try {
            val version = bill.optInt("accountPostingVersion", -1)
            if (version == 2 || version == 3) {
                effects(bill)
                return "\n转出账户余额将增加，转入账户余额将减少相同金额。"
            }
            val reversal = delta(bill).negate()
            if (reversal.signum() == 0) return ""
            "\n关联账户余额将${if (reversal.signum() > 0) "增加" else "减少"} ¥${reversal.abs().toPlainString()}。"
        } catch (_: JSONException) {
            "\n账户关联数据异常，删除可能无法完成。"
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun applyChange(db: SQLiteDatabase, before: JSONObject?, after: JSONObject?): Map<String, BigDecimal> {
        if (!db.inTransaction()) throw IllegalStateException("账户变动必须在数据库事务中执行")
        val changes = LinkedHashMap<String, BigDecimal>()
        validateTransferAccounts(db, before)
        validateTransferAccounts(db, after)
        for ((k, v) in effects(before)) changes[k] = v.negate()
        for ((k, v) in effects(after)) {
            val prior = changes[k]
            changes[k] = (prior ?: BigDecimal.ZERO).add(v)
        }
        for ((accountId, change) in changes) {
            if (change.signum() == 0) continue
            val old = db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", arrayOf(accountId)).use { c ->
                if (!c.moveToFirst()) throw JSONException("关联账户不存在")
                c.getString(0)
            }
            val next = try {
                val previous = BigDecimal(old)
                if (previous.scale() > 2) throw NumberFormatException()
                previous.add(change)
            } catch (_: NumberFormatException) {
                throw JSONException("账户余额无效")
            }
            val values = ContentValues().apply { put("balance", next.toPlainString()) }
            if (db.update("asset_accounts", values, "id=? AND balance=?", arrayOf(accountId, old)) != 1) {
                throw JSONException("账户余额已变化，请重试")
            }
        }
        return changes
    }
}
