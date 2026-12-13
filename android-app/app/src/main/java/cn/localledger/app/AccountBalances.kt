package cn.localledger.app

import android.database.sqlite.SQLiteDatabase
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal

/** Asset presentation includes only explicitly requested future installment reservations. */
internal object AccountBalances {
    @JvmStatic
    fun prepare(db: SQLiteDatabase) {
        AccountProfiles.ensure(db)
        CreditInstallmentStore.ensure(db)
    }

    @JvmStatic
    fun reserved(db: SQLiteDatabase, id: String): BigDecimal {
        prepare(db)
        db.rawQuery("SELECT account_type,currency FROM account_profiles WHERE account_id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst() || c.getString(0) != "credit" || c.getString(1) != "CNY") {
                return BigDecimal.ZERO
            }
        }
        return CreditInstallmentStore.pendingReserved(db, id)
    }

    @JvmStatic
    fun effective(db: SQLiteDatabase, id: String, raw: String): BigDecimal =
        MoneyValues.parse(raw, true).subtract(reserved(db, id))

    /** Batch-computes pending installment reservations for all CNY credit accounts in two reads. */
    @JvmStatic
    fun reservedByAccount(db: SQLiteDatabase): Map<String, BigDecimal> {
        prepare(db)
        val cnyCredits = HashSet<String>()
        db.rawQuery("SELECT account_id FROM account_profiles WHERE account_type='credit' AND currency='CNY'", null).use { c ->
            while (c.moveToNext()) cnyCredits.add(c.getString(0))
        }
        if (cnyCredits.isEmpty()) return emptyMap()
        val out = HashMap<String, BigDecimal>()
        db.rawQuery(
            "SELECT p.account_id,p.definition,x.principal,x.fee FROM credit_installment_plans p JOIN credit_installment_periods x ON p.id=x.plan_id WHERE x.status='pending' AND NOT EXISTS(SELECT 1 FROM credit_installment_archives a WHERE a.plan_id=p.id AND a.restored_at=0)",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val accountId = c.getString(0)
                if (!cnyCredits.contains(accountId)) continue
                try {
                    val def = JSONObject(c.getString(1))
                    var add = BigDecimal.ZERO
                    if (def.getBoolean("includePrincipal")) add = add.add(MoneyValues.parse(c.getString(2), false))
                    if (def.getBoolean("includeFee")) add = add.add(MoneyValues.parse(c.getString(3), false))
                    if (add.signum() != 0) {
                        val prev = out[accountId]
                        out[accountId] = if (prev == null) add else prev.add(add)
                    }
                } catch (e: JSONException) {
                    throw IllegalStateException("分期占额数据无效", e)
                }
            }
        }
        return out
    }
}
