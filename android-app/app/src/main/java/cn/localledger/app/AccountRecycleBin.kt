package cn.localledger.app

import android.app.Activity
import android.app.NotificationManager
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode

/** Soft deletion of unlinked accounts; existing account balances remain unchanged. */
object AccountRecycleBin {
    /** One trashed account plus the deletion timestamp, for the full-screen recycle bin. */
    class TrashedAccount(
        @JvmField val id: String,
        @JvmField val name: String,
        @JvmField val group: String,
        @JvmField val bank: String,
        @JvmField val balance: String,
        @JvmField val deletedAt: Long
    )

    private fun tableExists(db: SQLiteDatabase, name: String): Boolean {
        return try {
            db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                arrayOf(name)
            ).use { c -> c.moveToFirst() }
        } catch (_: RuntimeException) {
            false
        }
    }

    @JvmStatic
    fun ensure(db: SQLiteDatabase?) {
        if (db == null || db.isReadOnly) return
        db.execSQL("CREATE TABLE IF NOT EXISTS recycled_accounts(id TEXT PRIMARY KEY,raw TEXT NOT NULL,deleted_at INTEGER NOT NULL)")
    }

    @JvmStatic
    @Throws(Exception::class)
    fun accountValues(a: JSONObject): ContentValues {
        val id = a.getString("id").trim()
        val name = a.getString("name").trim()
        val group = a.getString("account_group").trim()
        if (id.isEmpty() || name.isEmpty() || group.isEmpty()) {
            throw IllegalArgumentException("账户资料不完整")
        }
        val balance = BigDecimal(a.getString("balance"))
        if (balance.scale() > 2) throw IllegalArgumentException("账户余额精度无效")
        val values = ContentValues()
        values.put("id", id)
        values.put("name", name)
        values.put("account_group", group)
        values.put("bank", a.optString("bank", ""))
        values.put("icon", a.optString("icon", ""))
        values.put("balance", balance.toPlainString())
        values.put("sort_order", a.optInt("sort_order", 0))
        return values
    }

    private fun requireNoBudget(db: SQLiteDatabase, id: String) {
        if (!tableExists(db, "budget_definitions")) return
        db.rawQuery("SELECT account_id FROM budget_definitions WHERE account_id!=''", null)
            .use { c ->
                while (c.moveToNext()) {
                    val csv = c.getString(0) ?: continue
                    for (part in csv.split(",")) {
                        if (id == part.trim()) {
                            throw IllegalStateException("账户仍被预算使用，请先处理对应预算")
                        }
                    }
                }
            }
    }

    private fun references(bill: JSONObject, id: String): Boolean {
        for (key in arrayOf("accountId", "fromAccountId", "toAccountId", "reimburseAccountId")) {
            if (id == bill.optString(key, "")) return true
        }
        return false
    }

    private fun cancelAccountNotifications(context: Context?, id: String?) {
        if (context == null || id.isNullOrEmpty()) return
        try {
            val manager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    ?: return
            manager.cancel("annual-fee:$id", 0)
            val prefix = "credit-due:$id:"
            val active = manager.activeNotifications
            if (active != null) {
                for (sbn in active) {
                    val tag = sbn.tag
                    if (tag != null && tag.startsWith(prefix)) {
                        manager.cancel(tag, sbn.id)
                    }
                }
            }
        } catch (_: RuntimeException) {
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun moveToTrash(context: Context, id: String) {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            BillRecycleBin.ensure(db)
            RecurringStore.ensure(db)
            CreditInstallmentStore.ensure(db)
            BudgetStore.ensure(db)
            LoanStore.ensure(db)
            PreStore.ensure(db)
            ReimbursementStore.ensure(db)
            db.beginTransaction()
            try {
                db.rawQuery(
                    "SELECT 1 FROM credit_installment_plans p WHERE account_id=? AND ended=0 AND NOT EXISTS(SELECT 1 FROM credit_installment_archives a WHERE a.plan_id=p.id AND a.restored_at=0) LIMIT 1",
                    arrayOf(id)
                ).use { plans ->
                    if (plans.moveToFirst()) {
                        throw IllegalStateException("账户仍有未完成的分期义务，请先核对处理分期")
                    }
                }
                db.rawQuery(
                    "SELECT 1 FROM recurring_tasks WHERE account_id=? AND ended=0 LIMIT 1",
                    arrayOf(id)
                ).use { tasks ->
                    if (tasks.moveToFirst()) {
                        throw IllegalStateException("该账户仍有周期任务，请先终止任务")
                    }
                }
                requireNoBudget(db, id)
                db.rawQuery("SELECT 1 FROM loan_records WHERE account_id=? LIMIT 1", arrayOf(id))
                    .use { loans ->
                        if (loans.moveToFirst()) {
                            throw IllegalStateException("该账户仍有关联借贷记录，请先处理借贷")
                        }
                    }
                db.rawQuery(
                    "SELECT 1 FROM loan_repayments WHERE account_id=? LIMIT 1",
                    arrayOf(id)
                ).use { repays ->
                    if (repays.moveToFirst()) {
                        throw IllegalStateException("该账户仍有关联借贷收还记录，请先处理借贷")
                    }
                }
                db.rawQuery(
                    "SELECT 1 FROM pre_bills WHERE status=? AND (account_id=? OR settle_account_id=?) LIMIT 1",
                    arrayOf(PreStore.STATUS_PENDING, id, id)
                ).use { pre ->
                    if (pre.moveToFirst()) {
                        throw IllegalStateException("该账户仍有未收付的应收应付记录，请先处理")
                    }
                }
                db.rawQuery(
                    "SELECT 1 FROM reimbursement_batches WHERE account_id=? LIMIT 1",
                    arrayOf(id)
                ).use { reimb ->
                    if (reimb.moveToFirst()) {
                        throw IllegalStateException("该账户仍有报销入账记录，请先核对")
                    }
                }
                for (table in arrayOf("bills", "recycled_bills")) {
                    db.rawQuery("SELECT raw FROM $table", null).use { c ->
                        while (c.moveToNext()) {
                            if (references(JSONObject(c.getString(0)), id)) {
                                throw IllegalStateException("该账户仍有关联账单，请先处理关联账单")
                            }
                        }
                    }
                }
                val account = JSONObject()
                db.rawQuery(
                    "SELECT id,name,account_group,bank,icon,balance,sort_order FROM asset_accounts WHERE id=?",
                    arrayOf(id)
                ).use { c ->
                    if (!c.moveToFirst()) throw IllegalStateException("账户不存在")
                    for (i in 0 until c.columnCount) {
                        if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) {
                            account.put(c.getColumnName(i), c.getLong(i))
                        } else {
                            account.put(c.getColumnName(i), c.getString(i))
                        }
                    }
                }
                accountValues(account) // Refuse deletion if this account could not be restored losslessly.
                val trash = ContentValues()
                trash.put("id", id)
                trash.put("raw", account.toString())
                trash.put("deleted_at", System.currentTimeMillis())
                db.insertOrThrow("recycled_accounts", null, trash)
                if (db.delete("asset_accounts", "id=?", arrayOf(id)) != 1) {
                    throw IllegalStateException("账户不存在")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        cancelAccountNotifications(context, id)
        CreditDueReminders.requestCheck(context)
    }

    /** Launches the full-screen recycle bin on the accounts tab. */
    @JvmStatic
    fun show(activity: Activity?) {
        if (activity == null) return
        AccountRecycleBinActivity.start(activity)
    }

    /** Loads trashed accounts newest-deleted first for the full-screen recycle bin. */
    @JvmStatic
    fun loadTrashed(db: SQLiteDatabase?): List<TrashedAccount> {
        val result = ArrayList<TrashedAccount>()
        if (db == null) return result
        ensure(db)
        if (!tableExists(db, "recycled_accounts")) return result
        db.rawQuery(
            "SELECT id, raw, deleted_at FROM recycled_accounts ORDER BY deleted_at DESC, id",
            null
        ).use { c ->
            while (c.moveToNext()) {
                try {
                    val a = JSONObject(c.getString(1))
                    val id = c.getString(0)
                    var name = a.optString("name", "").trim()
                    if (name.isEmpty()) name = id
                    var balance = a.optString("balance", "0.00")
                    try {
                        balance = BigDecimal(balance).setScale(2, RoundingMode.HALF_UP).toPlainString()
                    } catch (_: Exception) {
                    }
                    result.add(
                        TrashedAccount(
                            id,
                            name,
                            a.optString("account_group", ""),
                            a.optString("bank", ""),
                            balance,
                            c.getLong(2)
                        )
                    )
                } catch (_: Exception) {
                }
            }
        }
        return result
    }

    /** Restores one account; throws when a same-id account already exists. */
    @JvmStatic
    @Throws(Exception::class)
    fun restore(context: Context, id: String) {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                val account: JSONObject
                db.rawQuery("SELECT raw FROM recycled_accounts WHERE id=?", arrayOf(id)).use { c ->
                    if (!c.moveToFirst()) throw IllegalStateException("账户不存在")
                    account = JSONObject(c.getString(0))
                }
                if (id != account.getString("id")) throw IllegalStateException("账户标识不一致")
                if (db.insertWithOnConflict(
                        "asset_accounts",
                        null,
                        accountValues(account),
                        SQLiteDatabase.CONFLICT_IGNORE
                    ) == -1L
                ) {
                    throw IllegalStateException("已有相同标识账户，请先核对")
                }
                if (db.delete("recycled_accounts", "id=?", arrayOf(id)) != 1) {
                    throw IllegalStateException("回收站账户不存在")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            CreditDueReminders.requestCheck(context)
        } finally {
            ledger.close()
        }
    }

    /** Permanently deletes one account together with its dependent account-level records. */
    @JvmStatic
    @Throws(Exception::class)
    fun permanentDelete(context: Context, id: String) {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            AccountReconciliations.ensure(db)
            AccountCreditSettings.ensure(db)
            AccountProfiles.ensure(db)
            AccountExpiry.ensure(db)
            AccountBalanceAlert.ensure(db)
            BudgetStore.ensure(db)
            CreditOpening.ensure(db)
            CreditPolicy.ensure(db)
            CreditClosings.ensure(db)
            AnnualFeeStore.ensure(db)
            CreditDueReminders.ensure(db)
            CreditInstallmentStore.ensure(db)
            RecurringStore.ensure(db)
            db.beginTransaction()
            try {
                requireNoBudget(db, id)
                db.rawQuery(
                    "SELECT 1 FROM credit_installment_plans WHERE account_id=? LIMIT 1",
                    arrayOf(id)
                ).use { plans ->
                    if (plans.moveToFirst()) {
                        throw IllegalStateException("账户仍有分期记录，请先核对，不可单独永久删除")
                    }
                }
                db.rawQuery(
                    "SELECT 1 FROM recurring_tasks WHERE account_id=? AND ended=0 LIMIT 1",
                    arrayOf(id)
                ).use { activeTasks ->
                    if (activeTasks.moveToFirst()) {
                        throw IllegalStateException("该账户仍有周期任务，请先终止任务")
                    }
                }
                db.delete(
                    "recurring_occurrences",
                    "task_id IN (SELECT id FROM recurring_tasks WHERE account_id=? AND ended=1)",
                    arrayOf(id)
                )
                db.delete("recurring_tasks", "account_id=? AND ended=1", arrayOf(id))
                if (tableExists(db, "credit_cycle_policy_versions")) {
                    db.delete("credit_cycle_policy_versions", "account_id=?", arrayOf(id))
                }
                db.delete("annual_fee_selections", "account_id=?", arrayOf(id))
                db.delete("annual_fee_rules", "account_id=?", arrayOf(id))
                CreditDueReminders.deleteForAccount(db, id)
                db.delete("credit_statement_versions", "account_id=?", arrayOf(id))
                db.delete("credit_cycle_policies", "account_id=?", arrayOf(id))
                db.delete("credit_opening_anchors", "account_id=?", arrayOf(id))
                db.delete("account_balance_alerts", "account_id=?", arrayOf(id))
                db.delete("account_expiry", "account_id=?", arrayOf(id))
                db.delete("account_profiles", "account_id=?", arrayOf(id))
                db.delete("account_credit_settings", "account_id=?", arrayOf(id))
                db.delete("account_reconciliations", "account_id=?", arrayOf(id))
                if (db.delete("recycled_accounts", "id=?", arrayOf(id)) != 1) {
                    throw IllegalStateException("账户不存在")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            cancelAccountNotifications(context, id)
            CreditDueReminders.requestCheck(context)
        } finally {
            ledger.close()
        }
    }
}
