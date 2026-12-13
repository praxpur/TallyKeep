package cn.localledger.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

class Ledger @JvmOverloads constructor(
    c: Context,
    name: String = "ledger.db"
) : SQLiteOpenHelper(c, name, null, 7) {
    private val context: Context = c.applicationContext

    fun appContext(): Context = context

    private fun notifyAccountChange(db: SQLiteDatabase, changes: Map<String, BigDecimal>) {
        if ("ledger.db" != databaseName) return
        AccountBalanceAlert.changedAfterCommit(context, db, changes)
        CreditDueReminders.requestCheck(context)
    }

    private fun createExpectedIncomeTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS expected_income(id TEXT PRIMARY KEY, amount TEXT NOT NULL, merchant TEXT NOT NULL, remarks TEXT NOT NULL, created_at INTEGER NOT NULL)")
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (db.isReadOnly || schemaUpToDate(db)) return
        createExpectedIncomeTable(db)
        BillRecycleBin.ensure(db)
        AccountRecycleBin.ensure(db)
        ensureAllTables(db)
        createIndexes(db)
    }

    override fun onCreate(db: SQLiteDatabase) {
        InstallmentsActivity.createTables(db)
        createAssetsTables(db)
        createMemoryTables(db)
        createCategoryRules(db)
        db.execSQL("CREATE TABLE bills(id TEXT PRIMARY KEY, transaction_time INTEGER NOT NULL, raw TEXT NOT NULL)")
        db.execSQL("CREATE TABLE categories(id TEXT PRIMARY KEY, kind TEXT NOT NULL, raw TEXT NOT NULL)")
        db.execSQL("CREATE TABLE candidates(id TEXT PRIMARY KEY, time INTEGER NOT NULL, amount TEXT NOT NULL, direction TEXT NOT NULL, status TEXT NOT NULL, source TEXT NOT NULL, merchant TEXT NOT NULL DEFAULT '', category TEXT NOT NULL DEFAULT 'other', category_reason TEXT NOT NULL DEFAULT '', observed_at INTEGER NOT NULL DEFAULT 0, order_number TEXT NOT NULL DEFAULT '', payment_method TEXT NOT NULL DEFAULT '', possible_duplicate TEXT NOT NULL DEFAULT '', time_source TEXT NOT NULL DEFAULT 'recognized')")
        createExpectedIncomeTable(db)
        BillRecycleBin.ensure(db)
        AccountRecycleBin.ensure(db)
        ensureAllTables(db)
        createIndexes(db)
    }

    private fun createIndexes(db: SQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS bills_transaction_time ON bills(transaction_time)")
        db.execSQL("CREATE INDEX IF NOT EXISTS candidates_source_order ON candidates(source, order_number)")
        db.execSQL("CREATE INDEX IF NOT EXISTS candidates_dir_time ON candidates(direction, time)")
    }

    private fun createAssetsTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS asset_accounts(id TEXT PRIMARY KEY,name TEXT NOT NULL,account_group TEXT NOT NULL,bank TEXT NOT NULL,icon TEXT NOT NULL,balance TEXT NOT NULL,sort_order INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE IF NOT EXISTS monthly_budgets(month TEXT PRIMARY KEY, amount TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS recurring_bills(id TEXT PRIMARY KEY, name TEXT NOT NULL, amount TEXT NOT NULL, direction TEXT NOT NULL, category TEXT NOT NULL, next_time INTEGER NOT NULL, interval_months INTEGER NOT NULL)")
    }

    private fun createMemoryTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS memories(id TEXT PRIMARY KEY, created_time INTEGER NOT NULL, raw TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS memory_collections(id TEXT PRIMARY KEY, raw TEXT NOT NULL)")
        db.execSQL("CREATE INDEX IF NOT EXISTS memories_created ON memories(created_time)")
    }

    private fun createCategoryRules(d: SQLiteDatabase) {
        d.execSQL("CREATE TABLE IF NOT EXISTS category_rules(source TEXT NOT NULL, merchant TEXT NOT NULL, direction TEXT NOT NULL, category TEXT NOT NULL, PRIMARY KEY(source,merchant,direction))")
    }

    override fun onUpgrade(d: SQLiteDatabase, a: Int, b: Int) {
        if (a < 7) InstallmentsActivity.createTables(d)
        if (a < 6) createAssetsTables(d)
        if (a < 2) createMemoryTables(d)
        if (a < 3) {
            d.execSQL("ALTER TABLE candidates ADD COLUMN merchant TEXT NOT NULL DEFAULT ''")
            d.execSQL("ALTER TABLE candidates ADD COLUMN category TEXT NOT NULL DEFAULT 'other'")
            d.execSQL("ALTER TABLE candidates ADD COLUMN category_reason TEXT NOT NULL DEFAULT ''")
        }
        if (a < 4) createCategoryRules(d)
        if (a < 5) {
            d.execSQL("ALTER TABLE candidates ADD COLUMN observed_at INTEGER NOT NULL DEFAULT 0")
            d.execSQL("ALTER TABLE candidates ADD COLUMN order_number TEXT NOT NULL DEFAULT ''")
            d.execSQL("ALTER TABLE candidates ADD COLUMN payment_method TEXT NOT NULL DEFAULT ''")
            d.execSQL("ALTER TABLE candidates ADD COLUMN possible_duplicate TEXT NOT NULL DEFAULT ''")
            d.execSQL("ALTER TABLE candidates ADD COLUMN time_source TEXT NOT NULL DEFAULT 'recognized'")
            d.execSQL("UPDATE candidates SET observed_at=time WHERE observed_at=0")
        }
        createExpectedIncomeTable(d)
        BillRecycleBin.ensure(d)
        AccountRecycleBin.ensure(d)
        ensureAllTables(d)
        createIndexes(d)
    }

    @Throws(JSONException::class)
    fun importMemories(root: JSONObject): IntArray {
        val records = root.optJSONArray("memories") ?: throw JSONException("找不到记忆数组 memories")
        val db = writableDatabase
        var inserted = 0
        var skipped = 0
        db.beginTransaction()
        try {
            for (i in 0 until records.length()) {
                val m = records.getJSONObject(i)
                val id = required(m, "memoryId")
                val v = ContentValues().apply {
                    put("id", id)
                    put("created_time", m.optLong("createdTime", 0))
                    put("raw", m.toString())
                }
                if (db.insertWithOnConflict("memories", null, v, SQLiteDatabase.CONFLICT_IGNORE) == -1L) skipped++ else inserted++
            }
            val cs = root.optJSONArray("collections")
            if (cs != null) {
                for (i in 0 until cs.length()) {
                    val c = cs.getJSONObject(i)
                    val v = ContentValues().apply {
                        put("id", required(c, "collectionId"))
                        put("raw", c.toString())
                    }
                    db.insertWithOnConflict("memory_collections", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            db.setTransactionSuccessful()
            return intArrayOf(inserted, skipped)
        } finally {
            db.endTransaction()
        }
    }

    @Throws(JSONException::class)
    fun refundTotal(db: SQLiteDatabase, originalId: String, exceptId: String): BigDecimal {
        var total = BigDecimal.ZERO
        db.rawQuery("SELECT id,raw FROM bills WHERE raw LIKE ?", arrayOf("%refundOf%")).use { c ->
            while (c.moveToNext()) {
                val r = JSONObject(c.getString(1))
                if (originalId == r.optString("refundOf") && c.getString(0) != exceptId) {
                    validateBill(r)
                    total = total.add(BigDecimal(r.getString("amount")))
                }
            }
        }
        return total
    }

    @Throws(JSONException::class)
    fun hasRefund(db: SQLiteDatabase, originalId: String): Boolean {
        db.rawQuery("SELECT raw FROM bills WHERE raw LIKE ?", arrayOf("%refundOf%")).use { c ->
            while (c.moveToNext()) {
                if (originalId == JSONObject(c.getString(0)).optString("refundOf", "")) return true
            }
        }
        return false
    }

    @Throws(JSONException::class)
    fun hasArchivedRefund(db: SQLiteDatabase, originalId: String): Boolean {
        BillRecycleBin.ensure(db)
        if (!tableExists(db, "recycled_bills")) return false
        db.rawQuery("SELECT raw FROM recycled_bills WHERE raw LIKE ?", arrayOf("%refundOf%")).use { c ->
            while (c.moveToNext()) {
                if (originalId == JSONObject(c.getString(0)).optString("refundOf", "")) return true
            }
        }
        return false
    }

    @Throws(JSONException::class)
    fun archivedRefundTotal(db: SQLiteDatabase, originalId: String): BigDecimal {
        BillRecycleBin.ensure(db)
        if (!tableExists(db, "recycled_bills")) return BigDecimal.ZERO
        var total = BigDecimal.ZERO
        db.rawQuery("SELECT raw FROM recycled_bills WHERE raw LIKE ?", arrayOf("%refundOf%")).use { c ->
            while (c.moveToNext()) {
                val r = JSONObject(c.getString(0))
                if (originalId == r.optString("refundOf")) {
                    validateBill(r)
                    total = total.add(BigDecimal(r.getString("amount")))
                }
            }
        }
        return total
    }

    @Throws(JSONException::class)
    fun validateRefund(db: SQLiteDatabase, refund: JSONObject) {
        val parentId = refund.optString("refundOf", "")
        if (parentId.isEmpty()) return
        validateBill(refund)
        db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(parentId)).use { c ->
            if (!c.moveToFirst()) throw JSONException("退款原账单不存在")
            val parent = JSONObject(c.getString(0))
            if (parent.optString("refundOf", "").isNotEmpty()) throw JSONException("退款单不能再次退款")
            if (parent.optString("creditInstallmentId", "").isNotEmpty()) {
                CreditInstallmentStore.validateManagedBill(db, parent)
                InstallmentRefundPolicy.validate(parent, refund)
            }
            if (refundDirection(parent.optString("transactionType")) != refund.optString("transactionType")) {
                throw JSONException("退款方向必须与原账单相反")
            }
            val total = refundTotal(db, parentId, refund.getString("billId")).add(BigDecimal(refund.getString("amount")))
            if (total > BigDecimal(parent.getString("amount"))) throw JSONException("退款合计不能超过原账单金额")
        }
    }

    @JvmOverloads
    @Throws(JSONException::class)
    fun updateBill(b: JSONObject, expected: JSONObject? = null) {
        validateBill(b)
        val db = writableDatabase
        val accountChanges: Map<String, BigDecimal>
        db.beginTransaction()
        try {
            val id = b.getString("billId")
            val previous: JSONObject
            db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(id)).use { c ->
                if (!c.moveToFirst()) throw JSONException("账单不存在")
                previous = JSONObject(c.getString(0))
            }
            if (previous.optString("creditInstallmentId", "").isNotEmpty()) {
                InstallmentMetadata.validate(previous, b)
                CreditInstallmentStore.validateManagedBill(db, b)
            } else if (b.optString("creditInstallmentId", "").isNotEmpty()) {
                throw JSONException("不能将普通账单直接改为分期生成明细")
            }
            if (expected != null && previous.toString() != expected.toString()) throw JSONException("账单已被修改，请重新打开后再试")
            if (previous.optString("refundOf", "") != b.optString("refundOf", "")) throw JSONException("编辑不能改变退款关联原单")
            if ((hasRefund(db, id) || hasArchivedRefund(db, id)) && previous.optString("transactionType") != b.optString("transactionType")) {
                throw JSONException("原单有退款记录（含回收站），不能改变收支方向")
            }
            if (hasRefund(db, id) || hasArchivedRefund(db, id)) {
                val totalRefunds = refundTotal(db, id, "").add(archivedRefundTotal(db, id))
                if (BigDecimal(b.getString("amount")) < totalRefunds) {
                    throw JSONException("原单金额不能小于有效退款合计（含回收站）")
                }
            }
            if (b.optString("refundOf", "").isNotEmpty() && b.getLong("transactionTime") != previous.getLong("transactionTime") &&
                b.getLong("transactionTime") > System.currentTimeMillis()
            ) {
                throw JSONException("退款时间不能晚于当前时间")
            }
            validateRefund(db, b)
            accountChanges = AccountPosting.applyChange(db, previous, b)
            val v = ContentValues().apply {
                put("raw", b.toString())
                put("transaction_time", b.getLong("transactionTime"))
            }
            if (db.update("bills", v, "id=?", arrayOf(id)) != 1) throw JSONException("账单不存在")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyAccountChange(db, accountChanges)
    }

    fun deleteBill(billId: String?): Boolean {
        if (billId == null || billId.trim().isEmpty()) return false
        val db = writableDatabase
        val accountChanges: Map<String, BigDecimal>
        db.beginTransaction()
        try {
            if (hasRefund(db, billId) || hasArchivedRefund(db, billId)) return false
            BillRecycleBin.ensure(db)
            for (table in arrayOf("bills", "recycled_bills")) {
                if ("recycled_bills" == table && !tableExists(db, "recycled_bills")) continue
                db.rawQuery("SELECT id,raw FROM $table", null).use { c ->
                    while (c.moveToNext()) {
                        val b = JSONObject(c.getString(1))
                        val links = b.optJSONArray("linkedBills")
                        if (links != null) {
                            if (billId == c.getString(0) && links.length() > 0) return false
                            for (i in 0 until links.length()) if (billId == links.optString(i)) return false
                        }
                    }
                }
            }
            val previous: JSONObject
            db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(billId)).use { c ->
                if (!c.moveToFirst()) return false
                previous = JSONObject(c.getString(0))
            }
            if (previous.optString("creditInstallmentId", "").isNotEmpty()) return false
            accountChanges = AccountPosting.applyChange(db, previous, null)
            val deleted = db.delete("bills", "id=?", arrayOf(billId)) == 1
            if (!deleted) throw JSONException("账单不存在")
            db.setTransactionSuccessful()
        } catch (_: JSONException) {
            return false
        } finally {
            db.endTransaction()
        }
        notifyAccountChange(db, accountChanges)
        return true
    }

    @Throws(JSONException::class)
    fun insertManualBill(b: JSONObject) {
        validateBill(b)
        val db = writableDatabase
        val accountChanges: Map<String, BigDecimal>
        db.beginTransaction()
        try {
            validateRefund(db, b)
            if (b.optString("creditInstallmentId", "").isNotEmpty()) CreditInstallmentStore.validateManagedBill(db, b)
            val values = ContentValues().apply {
                put("id", b.getString("billId"))
                put("transaction_time", b.getLong("transactionTime"))
                put("raw", b.toString())
            }
            db.insertOrThrow("bills", null, values)
            accountChanges = AccountPosting.applyChange(db, null, b)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        notifyAccountChange(db, accountChanges)
    }

    @Throws(JSONException::class)
    fun addCategory(name: String) {
        CategoryStore.addCustomCategory(this, name, "all", "custom_1")
    }

    @Throws(JSONException::class)
    fun importData(root: JSONObject): IntArray {
        val bills = root.optJSONArray("bills") ?: throw JSONException("找不到账单数组 bills")
        ManualEntrySettings.validateBackup(root)
        CommonRemarks.validateBackup(root)
        RefundPreferences.validateBackup(root)
        var inserted = 0
        var skipped = 0
        val db = writableDatabase
        BillRecycleBin.ensure(db)
        AccountRecycleBin.ensure(db)
        AccountReconciliations.ensure(db)
        AccountCreditSettings.ensure(db)
        AccountProfiles.ensure(db)
        AccountTypes.ensure(db)
        AccountExpiry.ensure(db)
        AccountBalanceAlert.ensure(db)
        BudgetStore.ensure(db)
        CreditOpening.ensure(db)
        CreditPolicy.ensure(db)
        CreditClosings.ensure(db)
        RecurringStore.ensure(db)
        CreditInstallmentStore.ensure(db)
        AnnualFeeStore.ensure(db)
        CreditDueReminders.ensure(db)
        ensureAllTables(db)
        val previousBaseCurrency = CurrencyStore.getBaseCurrency(context)
        var committed = false
        db.beginTransaction()
        try {
            AccountTypes.readBackup(db, root)
            val newAccounts = HashSet<String>()
            val seenAccounts = HashSet<String>()
            val importedBillIds = HashSet<String>()
            val incomingAccounts = root.optJSONArray("asset_accounts")
            if (incomingAccounts != null) {
                for (i in 0 until incomingAccounts.length()) {
                    val account = incomingAccounts.getJSONObject(i)
                    val id = required(account, "id")
                    if (!seenAccounts.add(id)) throw JSONException("备份含重复账户标识")
                    var present: Boolean
                    db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", arrayOf(id)).use { live -> present = live.moveToFirst() }
                    if (!present) db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?", arrayOf(id)).use { trash -> present = trash.moveToFirst() }
                    if (!present) newAccounts.add(id)
                }
            }
            val newArchivedAccounts = HashSet<String>()
            val seenArchivedAccounts = HashSet<String>()
            val incomingArchived = root.optJSONArray("recycled_accounts")
            if (incomingArchived != null) {
                for (i in 0 until incomingArchived.length()) {
                    val entry = incomingArchived.getJSONObject(i)
                    val account = entry.getJSONObject("account")
                    val id = required(account, "id")
                    if (seenAccounts.contains(id) || !seenArchivedAccounts.add(id)) throw JSONException("备份含冲突的账户标识")
                    var present: Boolean
                    db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", arrayOf(id)).use { live -> present = live.moveToFirst() }
                    if (!present) db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?", arrayOf(id)).use { trash -> present = trash.moveToFirst() }
                    if (!present) newArchivedAccounts.add(id)
                }
            }
            for (i in 0 until bills.length()) {
                val b = bills.getJSONObject(i)
                validateBill(b)
                if (AccountPosting.linked(b)) {
                    val linkedAccounts = AccountPosting.accountIds(b)
                    var fresh = 0
                    for (accountId in linkedAccounts) if (newAccounts.contains(accountId)) fresh++
                    if (fresh == 0) {
                        skipped++
                        continue
                    }
                    if (fresh != linkedAccounts.size) throw JSONException("互转涉及已有账户和新账户，无法安全合并账户快照")
                }
                val installmentPlan = b.optString("installmentPlanId", "")
                val installmentPeriod = b.optInt("installmentPeriod", 0)
                var skipPeriodConflict = false
                if (installmentPlan.isNotEmpty() && installmentPeriod > 0) {
                    db.rawQuery("SELECT bill_id FROM installment_entries WHERE plan_id=? AND period=?", arrayOf(installmentPlan, installmentPeriod.toString())).use { prior ->
                        if (prior.moveToFirst() && b.getString("billId") != prior.getString(0)) {
                            if (AccountPosting.linked(b)) throw JSONException("关联账户账单的分期期数冲突")
                            skipPeriodConflict = true
                        }
                    }
                }
                if (skipPeriodConflict) {
                    skipped++
                    continue
                }
                var inTrash = false
                db.rawQuery("SELECT 1 FROM recycled_bills WHERE id=?", arrayOf(b.getString("billId"))).use { trash ->
                    if (trash.moveToFirst()) {
                        if (AccountPosting.linked(b)) throw JSONException("关联账户账单已在回收站，无法合并账户快照")
                        inTrash = true
                    }
                }
                if (inTrash) {
                    skipped++
                    continue
                }
                val v = ContentValues().apply {
                    put("id", b.getString("billId"))
                    put("transaction_time", b.getLong("transactionTime"))
                    put("raw", b.toString())
                }
                if (db.insertWithOnConflict("bills", null, v, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
                    if (AccountPosting.linked(b)) throw JSONException("关联账户账单标识冲突，无法合并账户快照")
                    skipped++
                } else {
                    inserted++
                    importedBillIds.add(b.getString("billId"))
                }
            }

            for (kind in arrayOf("bills_category", "bills_system_category")) {
                val a = root.optJSONArray(kind) ?: continue
                for (i in 0 until a.length()) {
                    val c = a.getJSONObject(i)
                    val v = ContentValues().apply {
                        put("id", required(c, "categoryId"))
                        put("kind", kind)
                        put("raw", c.toString())
                    }
                    db.insertWithOnConflict("categories", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            val recycled = root.optJSONArray("recycled_bills")
            if (recycled != null) {
                for (i in 0 until recycled.length()) {
                    val item = recycled.getJSONObject(i)
                    val b = item.getJSONObject("bill")
                    validateBill(b)
                    val id = b.getString("billId")
                    var liveExists: Boolean
                    db.rawQuery("SELECT 1 FROM bills WHERE id=?", arrayOf(id)).use { live -> liveExists = live.moveToFirst() }
                    if (liveExists) continue
                    val v = ContentValues().apply {
                        put("id", id)
                        put("transaction_time", b.getLong("transactionTime"))
                        put("raw", b.toString())
                        put("deleted_at", item.getLong("deleted_at"))
                    }
                    db.insertWithOnConflict("recycled_bills", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            val pending = root.optJSONArray("pending_candidates")
            if (pending != null) {
                for (i in 0 until pending.length()) {
                    val p = pending.getJSONObject(i)
                    val v = ContentValues().apply {
                        put("id", required(p, "id"))
                        put("time", p.getLong("time"))
                        put("amount", required(p, "amount"))
                        put("direction", required(p, "direction"))
                        put("status", required(p, "status"))
                        put("source", required(p, "source"))
                        put("merchant", p.optString("merchant", ""))
                        put("category", p.optString("category", "other"))
                        put("category_reason", p.optString("category_reason", ""))
                        put("observed_at", p.optLong("observed_at", p.getLong("time")))
                        put("order_number", p.optString("order_number", ""))
                        put("payment_method", p.optString("payment_method", ""))
                        put("possible_duplicate", p.optString("possible_duplicate", ""))
                        put("time_source", p.optString("time_source", "recognized"))
                    }
                    db.insertWithOnConflict("candidates", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            val rules = root.optJSONArray("category_rules")
            if (rules != null) {
                for (i in 0 until rules.length()) {
                    val r = rules.getJSONObject(i)
                    val v = ContentValues().apply {
                        put("source", required(r, "source"))
                        put("merchant", required(r, "merchant"))
                        put("direction", required(r, "direction"))
                        put("category", required(r, "category"))
                    }
                    db.insertWithOnConflict("category_rules", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            val memories = root.optJSONArray("memories")
            if (memories != null) {
                for (i in 0 until memories.length()) {
                    val m = memories.getJSONObject(i)
                    val v = ContentValues().apply {
                        put("id", required(m, "memoryId"))
                        put("created_time", m.optLong("createdTime", 0))
                        put("raw", m.toString())
                    }
                    db.insertWithOnConflict("memories", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            val collections = root.optJSONArray("collections")
            if (collections != null) {
                for (i in 0 until collections.length()) {
                    val c = collections.getJSONObject(i)
                    val v = ContentValues().apply {
                        put("id", required(c, "collectionId"))
                        put("raw", c.toString())
                    }
                    db.insertWithOnConflict("memory_collections", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            val accounts = root.optJSONArray("asset_accounts")
            if (accounts != null) {
                for (i in 0 until accounts.length()) {
                    val a = accounts.getJSONObject(i)
                    val accountId = required(a, "id")
                    var inTrash: Boolean
                    db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?", arrayOf(accountId)).use { trash -> inTrash = trash.moveToFirst() }
                    if (inTrash) continue
                    val balance = try {
                        MoneyValues.parse(required(a, "balance"), true).toPlainString()
                    } catch (e: IllegalArgumentException) {
                        throw JSONException("账户余额无效：${e.message}")
                    }
                    val v = ContentValues().apply {
                        put("id", accountId)
                        put("name", required(a, "name"))
                        put("account_group", required(a, "account_group"))
                        put("bank", a.optString("bank", ""))
                        put("icon", a.optString("icon", ""))
                        put("balance", balance)
                        put("sort_order", a.optInt("sort_order", 0))
                    }
                    db.insertWithOnConflict("asset_accounts", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            val recycledAccounts = root.optJSONArray("recycled_accounts")
            if (recycledAccounts != null) {
                for (i in 0 until recycledAccounts.length()) {
                    val entry = recycledAccounts.getJSONObject(i)
                    val account = entry.getJSONObject("account")
                    val id = required(account, "id")
                    var liveExists: Boolean
                    db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", arrayOf(id)).use { live -> liveExists = live.moveToFirst() }
                    if (liveExists) continue
                    try {
                        AccountRecycleBin.accountValues(account)
                    } catch (_: Exception) {
                        throw JSONException("账户回收站资料无效")
                    }
                    val values = ContentValues().apply {
                        put("id", id)
                        put("raw", account.toString())
                        put("deleted_at", entry.getLong("deleted_at"))
                    }
                    db.insertWithOnConflict("recycled_accounts", null, values, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            fun accountExistsAnywhere(account: String): Boolean {
                db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", arrayOf(account)).use { live -> if (live.moveToFirst()) return true }
                db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?", arrayOf(account)).use { trash -> if (trash.moveToFirst()) return true }
                return false
            }
            val profiles = root.optJSONArray("account_profiles")
            if (profiles != null) {
                for (i in 0 until profiles.length()) {
                    val item = profiles.getJSONObject(i)
                    val account = required(item, "account_id")
                    if (!newAccounts.contains(account) && !newArchivedAccounts.contains(account)) continue
                    if (!accountExistsAnywhere(account)) throw JSONException("账户资料的账户不存在")
                    val profile = try {
                        AccountProfiles.values(
                            account, required(item, "account_type"), item.optString("remark", ""),
                            item.optString("currency", ""), item.optBoolean("include_in_net", true),
                            item.optBoolean("hidden", false), item.optBoolean("auto_hide_zero", false),
                            item.optString("card_number", "")
                        )
                    } catch (e: IllegalArgumentException) {
                        throw JSONException("账户资料无效：${e.message}")
                    }
                    if (db.insertWithOnConflict("account_profiles", null, profile, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
                        throw JSONException("账户资料标识冲突")
                    }
                }
            }
            for (importedId in importedBillIds) {
                db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(importedId)).use { c ->
                    if (c.moveToFirst()) AccountPosting.validateTransferAccounts(db, JSONObject(c.getString(0)))
                }
            }
            val creditSettings = root.optJSONArray("account_credit_settings")
            if (creditSettings != null) {
                for (i in 0 until creditSettings.length()) {
                    val item = creditSettings.getJSONObject(i)
                    val account = required(item, "account_id")
                    if (!newAccounts.contains(account) && !newArchivedAccounts.contains(account)) continue
                    if (!accountExistsAnywhere(account)) throw JSONException("信用资料的账户不存在")
                    val credit = try {
                        AccountCreditSettings.values(
                            account, item.optString("credit_limit", ""),
                            if (item.has("billing_day")) item.getInt("billing_day") else 0,
                            item.optString("repay_mode", "fixed"),
                            if (item.has("repay_value")) item.getInt("repay_value") else 0,
                            item.optString("expiry_month", ""), item.optBoolean("same_day_next", true),
                            item.optBoolean("credit_ranking", true)
                        )
                    } catch (e: IllegalArgumentException) {
                        throw JSONException("信用账户资料无效：${e.message}")
                    }
                    if (db.insertWithOnConflict("account_credit_settings", null, credit, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
                        throw JSONException("信用账户资料标识冲突")
                    }
                }
            }
            val balanceAlerts = root.optJSONArray("account_balance_alerts")
            if (balanceAlerts != null) {
                for (i in 0 until balanceAlerts.length()) {
                    val item = balanceAlerts.getJSONObject(i)
                    val account = required(item, "account_id")
                    if (!newAccounts.contains(account) && !newArchivedAccounts.contains(account)) continue
                    if (!accountExistsAnywhere(account)) throw JSONException("余额提醒的账户不存在")
                    val enabled = item.getInt("enabled")
                    if (enabled != 0 && enabled != 1) throw JSONException("余额提醒状态无效")
                    val alert = try {
                        AccountBalanceAlert.values(account, enabled == 1, required(item, "direction"), required(item, "threshold"))
                    } catch (e: IllegalArgumentException) {
                        throw JSONException("余额提醒无效：${e.message}")
                    }
                    if (db.insertWithOnConflict("account_balance_alerts", null, alert, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
                        throw JSONException("余额提醒标识冲突")
                    }
                }
            }
            val expiries = root.optJSONArray("account_expiry")
            if (expiries != null) {
                for (i in 0 until expiries.length()) {
                    val item = expiries.getJSONObject(i)
                    val account = required(item, "account_id")
                    if (!newAccounts.contains(account) && !newArchivedAccounts.contains(account)) continue
                    if (!accountExistsAnywhere(account)) throw JSONException("到期提醒的账户不存在")
                    val enabled = item.getInt("enabled")
                    if (enabled != 0 && enabled != 1) throw JSONException("到期提醒状态无效")
                    val expiry = try {
                        AccountExpiry.values(account, enabled == 1, item.optString("due_date", ""))
                    } catch (e: IllegalArgumentException) {
                        throw JSONException("到期提醒无效：${e.message}")
                    }
                    if (db.insertWithOnConflict("account_expiry", null, expiry, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
                        throw JSONException("到期提醒标识冲突")
                    }
                }
            }
            val reconciliations = root.optJSONArray("account_reconciliations")
            if (reconciliations != null) {
                for (i in 0 until reconciliations.length()) {
                    val item = reconciliations.getJSONObject(i)
                    val account = required(item, "account_id")
                    if (!newAccounts.contains(account) && !newArchivedAccounts.contains(account)) continue
                    if (!accountExistsAnywhere(account)) throw JSONException("核对记录的账户不存在")
                    val before: BigDecimal
                    val after: BigDecimal
                    val difference: BigDecimal
                    try {
                        before = BigDecimal(required(item, "before_balance"))
                        after = BigDecimal(required(item, "after_balance"))
                        difference = BigDecimal(required(item, "difference"))
                        if (before.scale() > 2 || after.scale() > 2 || difference.scale() > 2 || after.subtract(before).compareTo(difference) != 0) {
                            throw NumberFormatException()
                        }
                    } catch (_: NumberFormatException) {
                        throw JSONException("账户核对记录金额无效")
                    }
                    val time = item.getLong("created_at")
                    if (time <= 0) throw JSONException("账户核对记录时间无效")
                    val value = ContentValues().apply {
                        put("id", required(item, "id"))
                        put("account_id", account)
                        put("created_at", time)
                        put("before_balance", before.toPlainString())
                        put("after_balance", after.toPlainString())
                        put("difference", difference.toPlainString())
                    }
                    if (db.insertWithOnConflict("account_reconciliations", null, value, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
                        throw JSONException("账户核对记录标识冲突")
                    }
                }
            }
            val budgets = root.optJSONArray("monthly_budgets")
            if (budgets != null) {
                for (i in 0 until budgets.length()) {
                    val a = budgets.getJSONObject(i)
                    val v = ContentValues().apply {
                        put("month", required(a, "month"))
                        put("amount", BigDecimal(required(a, "amount")).toPlainString())
                    }
                    db.insertWithOnConflict("monthly_budgets", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            val recurring = root.optJSONArray("recurring_bills")
            if (recurring != null) {
                for (i in 0 until recurring.length()) {
                    val a = recurring.getJSONObject(i)
                    val v = ContentValues().apply {
                        put("id", required(a, "id"))
                        put("name", required(a, "name"))
                        put("amount", BigDecimal(required(a, "amount")).toPlainString())
                        put("direction", required(a, "direction"))
                        put("category", required(a, "category"))
                        put("next_time", a.getLong("next_time"))
                        put("interval_months", a.getInt("interval_months"))
                    }
                    db.insertWithOnConflict("recurring_bills", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            val compatiblePlans = HashSet<String>()
            val plans = root.optJSONArray("installment_plans")
            if (plans != null) {
                for (i in 0 until plans.length()) {
                    val p = plans.getJSONObject(i)
                    val id = required(p, "id")
                    val name = required(p, "name")
                    val cents = required(p, "total_cents")
                    val count = p.getInt("period_count")
                    val first = p.getLong("first_time")
                    val amount = java.math.BigInteger(cents)
                    if (count < 1 || count > 120 || first <= 0 || amount < java.math.BigInteger.valueOf(count.toLong())) {
                        throw JSONException("分期计划无效")
                    }
                    val v = ContentValues().apply {
                        put("id", id)
                        put("name", name)
                        put("total_cents", cents)
                        put("period_count", count)
                        put("first_time", first)
                    }
                    db.insertWithOnConflict("installment_plans", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                    db.rawQuery("SELECT name,total_cents,period_count,first_time FROM installment_plans WHERE id=?", arrayOf(id)).use { existing ->
                        if (existing.moveToFirst() && name == existing.getString(0) && cents == existing.getString(1) &&
                            count == existing.getInt(2) && first == existing.getLong(3)
                        ) {
                            compatiblePlans.add(id)
                        }
                    }
                }
            }
            val installments = root.optJSONArray("installment_entries")
            if (installments != null) {
                for (i in 0 until installments.length()) {
                    val e = installments.getJSONObject(i)
                    val planId = required(e, "plan_id")
                    val billId = required(e, "bill_id")
                    val period = e.getInt("period")
                    if (!compatiblePlans.contains(planId)) continue
                    db.rawQuery("SELECT period_count FROM installment_plans WHERE id=?", arrayOf(planId)).use { plan ->
                        if (!plan.moveToFirst() || period < 1 || period > plan.getInt(0)) throw JSONException("分期期数无效")
                    }
                    val v = ContentValues().apply {
                        put("plan_id", planId)
                        put("period", period)
                        put("bill_id", billId)
                    }
                    db.insertWithOnConflict("installment_entries", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            val expected = root.optJSONArray("expected_income")
            if (expected != null) {
                for (i in 0 until expected.length()) {
                    val row = expected.getJSONObject(i)
                    val id = required(row, "id")
                    val amount = BigDecimal(required(row, "amount"))
                    if (amount.signum() <= 0 || amount.scale() > 2) throw JSONException("预收入金额无效")
                    val v = ContentValues().apply {
                        put("id", id)
                        put("amount", amount.toPlainString())
                        put("merchant", row.optString("merchant", ""))
                        put("remarks", row.optString("remarks", ""))
                        put("created_at", row.getLong("created_at"))
                    }
                    db.rawQuery("SELECT 1 FROM bills WHERE id=?", arrayOf(id)).use { c ->
                        if (!c.moveToFirst()) db.insertWithOnConflict("expected_income", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                    }
                }
            }
            PreStore.ensure(db)
            val newCreditAccounts = HashSet<String>(newAccounts)
            newCreditAccounts.addAll(newArchivedAccounts)
            CreditOpening.readBackup(db, root, newCreditAccounts)
            CreditPolicy.readBackup(db, root, newCreditAccounts)
            CreditClosings.readBackup(db, root, newCreditAccounts)
            AnnualFeeStore.readBackup(db, root, newCreditAccounts)
            CreditDueReminders.readBackup(db, root, newCreditAccounts)
            RecurringStore.readBackup(db, root)
            RecurringStore.validateBillLinks(db)
            CreditInstallmentStore.readBackup(db, root, newCreditAccounts)
            for (importedId in importedBillIds) {
                db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(importedId)).use { c ->
                    if (!c.moveToFirst()) throw JSONException("导入账单不存在")
                    validateRefund(db, JSONObject(c.getString(0)))
                }
            }
            BudgetStore.readBackup(db, root)
            root.optJSONArray("tags")?.let { TagStore.importJson(db, it) }
            root.optJSONArray("members")?.let { MemberStore.importJson(db, it) }
            root.optJSONObject("loans")?.let { LoanStore.importJson(db, it) }
            root.optJSONArray("reimbursement_batches")?.let { ReimbursementStore.importJson(db, it) }
            root.optJSONArray("pre_bills")?.let { PreStore.importJson(db, it) }
            root.optJSONArray("books")?.let { BookStore.importJson(db, it) }
            root.optJSONArray("category_hierarchy")?.let { CategoryManageActivity.importJson(db, it) }
            root.optJSONObject("auto_capture_advanced")?.let { AutoCaptureAdvanced.importJson(context, db, it) }
            root.optJSONObject("currency_settings")?.let { CurrencyStore.importJson(context, db, it) }
            db.setTransactionSuccessful()
            committed = true
        } finally {
            db.endTransaction()
            if (!committed) CurrencyStore.setBaseCurrency(context, previousBaseCurrency)
        }
        ManualEntrySettings.readBackup(context, root)
        CommonRemarks.readBackup(context, root)
        RefundPreferences.readBackup(context, root)
        root.optJSONObject("report_settings")?.let { ReportSettings.importJson(context, it) }
        root.optJSONObject("reimbursement_settings")?.let { ReimbursementSettings.importJson(context, it) }
        root.optJSONObject("home_customization")?.let { HomeCustomization.importJson(context, it) }
        root.optJSONObject("display_preferences")?.let { DisplayPreferences.importJson(context, it) }
        root.optJSONObject("budget_rollover")?.let { BudgetRollover.importJson(context, it) }
        root.optJSONObject("widget_data_config")?.let { WidgetDataConfig.importJson(context, it) }
        val templates = root.optJSONObject("manual_templates")
        if (templates != null) {
            val prefs = context.getSharedPreferences("manual_templates", 0)
            val editor = prefs.edit()
            val keys = templates.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (!prefs.contains(key)) {
                    val t = templates.optJSONObject(key)
                    if (t != null) editor.putString(key, t.toString())
                }
            }
            editor.apply()
        }
        if ("ledger.db" == databaseName) CreditDueReminders.requestCheck(context)
        return intArrayOf(inserted, skipped)
    }

    @Throws(JSONException::class)
    fun exportData(): JSONObject {
        BillRecycleBin.ensure(writableDatabase)
        AccountRecycleBin.ensure(writableDatabase)
        AccountReconciliations.ensure(writableDatabase)
        AccountCreditSettings.ensure(writableDatabase)
        AccountProfiles.ensure(writableDatabase)
        AccountTypes.ensure(writableDatabase)
        AccountExpiry.ensure(writableDatabase)
        AccountBalanceAlert.ensure(writableDatabase)
        val snapshot = writableDatabase
        BudgetStore.ensure(snapshot)
        CreditOpening.ensure(snapshot)
        CreditPolicy.ensure(snapshot)
        CreditClosings.ensure(snapshot)
        RecurringStore.ensure(snapshot)
        CreditInstallmentStore.ensure(snapshot)
        AnnualFeeStore.ensure(snapshot)
        CreditDueReminders.ensure(snapshot)
        ensureAllTables(snapshot)
        snapshot.beginTransaction()
        try {
            val o = JSONObject()
            o.put("format", "local-ledger-v1")
            o.put("bills", JSONArray())
            o.put("bills_category", JSONArray())
            o.put("bills_system_category", JSONArray())
            o.put("pending_candidates", JSONArray())
            o.put("memories", JSONArray())
            o.put("collections", JSONArray())
            o.put("category_rules", JSONArray())
            AccountTypes.writeBackup(snapshot, o)
            BudgetStore.writeBackup(writableDatabase, o)
            CreditOpening.writeBackup(snapshot, o)
            CreditPolicy.writeBackup(snapshot, o)
            CreditClosings.writeBackup(snapshot, o)
            AnnualFeeStore.writeBackup(snapshot, o)
            CreditDueReminders.writeBackup(snapshot, o)
            RecurringStore.writeBackup(snapshot, o)
            CreditInstallmentStore.writeBackup(snapshot, o)

            o.put("account_profiles", JSONArray())
            readableDatabase.rawQuery("SELECT account_id,account_type,remark,currency,include_in_net,hidden,auto_hide_zero,card_number FROM account_profiles ORDER BY account_id", null).use { c ->
                while (c.moveToNext()) {
                    val record = JSONObject()
                    record.put("account_id", c.getString(0))
                    record.put("account_type", c.getString(1))
                    record.put("remark", c.getString(2))
                    record.put("currency", c.getString(3))
                    record.put("include_in_net", c.getInt(4) != 0)
                    record.put("hidden", c.getInt(5) != 0)
                    record.put("auto_hide_zero", c.getInt(6) != 0)
                    record.put("card_number", c.getString(7))
                    o.getJSONArray("account_profiles").put(record)
                }
            }
            o.put("account_credit_settings", JSONArray())
            readableDatabase.rawQuery("SELECT account_id,credit_limit,billing_day,repay_mode,repay_value,expiry_month,same_day_next,credit_ranking FROM account_credit_settings ORDER BY account_id", null).use { c ->
                while (c.moveToNext()) {
                    val record = JSONObject()
                    record.put("account_id", c.getString(0))
                    record.put("credit_limit", c.getString(1))
                    record.put("billing_day", c.getInt(2))
                    record.put("repay_mode", c.getString(3))
                    record.put("repay_value", c.getInt(4))
                    record.put("expiry_month", c.getString(5))
                    record.put("same_day_next", c.getInt(6) != 0)
                    record.put("credit_ranking", c.getInt(7) != 0)
                    o.getJSONArray("account_credit_settings").put(record)
                }
            }
            o.put("account_balance_alerts", JSONArray())
            readableDatabase.rawQuery("SELECT account_id,enabled,direction,threshold FROM account_balance_alerts ORDER BY account_id", null).use { c ->
                while (c.moveToNext()) {
                    val record = JSONObject()
                    record.put("account_id", c.getString(0))
                    record.put("enabled", c.getInt(1))
                    record.put("direction", c.getString(2))
                    record.put("threshold", c.getString(3))
                    o.getJSONArray("account_balance_alerts").put(record)
                }
            }
            o.put("account_expiry", JSONArray())
            readableDatabase.rawQuery("SELECT account_id,enabled,due_date FROM account_expiry ORDER BY account_id", null).use { c ->
                while (c.moveToNext()) {
                    val record = JSONObject()
                    record.put("account_id", c.getString(0))
                    record.put("enabled", c.getInt(1))
                    record.put("due_date", c.getString(2))
                    o.getJSONArray("account_expiry").put(record)
                }
            }
            o.put("account_reconciliations", JSONArray())
            readableDatabase.rawQuery("SELECT id,account_id,created_at,before_balance,after_balance,difference FROM account_reconciliations ORDER BY created_at,id", null).use { c ->
                while (c.moveToNext()) {
                    val record = JSONObject()
                    record.put("id", c.getString(0))
                    record.put("account_id", c.getString(1))
                    record.put("created_at", c.getLong(2))
                    record.put("before_balance", c.getString(3))
                    record.put("after_balance", c.getString(4))
                    record.put("difference", c.getString(5))
                    o.getJSONArray("account_reconciliations").put(record)
                }
            }
            o.put("recycled_accounts", JSONArray())
            readableDatabase.rawQuery("SELECT raw,deleted_at FROM recycled_accounts ORDER BY deleted_at DESC", null).use { c ->
                while (c.moveToNext()) {
                    val entry = JSONObject()
                    entry.put("account", JSONObject(c.getString(0)))
                    entry.put("deleted_at", c.getLong(1))
                    o.getJSONArray("recycled_accounts").put(entry)
                }
            }
            o.put("recycled_bills", JSONArray())
            readableDatabase.rawQuery("SELECT raw,deleted_at FROM recycled_bills ORDER BY deleted_at DESC", null).use { c ->
                while (c.moveToNext()) {
                    val item = JSONObject()
                    item.put("bill", JSONObject(c.getString(0)))
                    item.put("deleted_at", c.getLong(1))
                    o.getJSONArray("recycled_bills").put(item)
                }
            }
            readableDatabase.rawQuery("SELECT raw FROM bills ORDER BY transaction_time DESC", null).use { c ->
                while (c.moveToNext()) o.getJSONArray("bills").put(JSONObject(c.getString(0)))
            }
            readableDatabase.rawQuery("SELECT kind,raw FROM categories", null).use { c ->
                while (c.moveToNext()) o.getJSONArray(c.getString(0)).put(JSONObject(c.getString(1)))
            }
            readableDatabase.rawQuery("SELECT id,time,amount,direction,status,source,merchant,category,category_reason,observed_at,order_number,payment_method,possible_duplicate,time_source FROM candidates", null).use { c ->
                while (c.moveToNext()) {
                    val p = JSONObject()
                    p.put("id", c.getString(0))
                    p.put("time", c.getLong(1))
                    p.put("amount", c.getString(2))
                    p.put("direction", c.getString(3))
                    p.put("status", c.getString(4))
                    p.put("source", c.getString(5))
                    p.put("merchant", c.getString(6))
                    p.put("category", c.getString(7))
                    p.put("category_reason", c.getString(8))
                    p.put("observed_at", c.getLong(9))
                    p.put("order_number", c.getString(10))
                    p.put("payment_method", c.getString(11))
                    p.put("possible_duplicate", c.getString(12))
                    p.put("time_source", c.getString(13))
                    o.getJSONArray("pending_candidates").put(p)
                }
            }
            readableDatabase.rawQuery("SELECT raw FROM memories ORDER BY created_time DESC", null).use { c ->
                while (c.moveToNext()) o.getJSONArray("memories").put(JSONObject(c.getString(0)))
            }
            readableDatabase.rawQuery("SELECT raw FROM memory_collections", null).use { c ->
                while (c.moveToNext()) o.getJSONArray("collections").put(JSONObject(c.getString(0)))
            }
            readableDatabase.rawQuery("SELECT source,merchant,direction,category FROM category_rules", null).use { c ->
                while (c.moveToNext()) {
                    val r = JSONObject()
                    r.put("source", c.getString(0))
                    r.put("merchant", c.getString(1))
                    r.put("direction", c.getString(2))
                    r.put("category", c.getString(3))
                    o.getJSONArray("category_rules").put(r)
                }
            }
            o.put("asset_accounts", JSONArray())
            o.put("monthly_budgets", JSONArray())
            o.put("recurring_bills", JSONArray())
            o.put("installment_plans", JSONArray())
            o.put("installment_entries", JSONArray())
            for (table in arrayOf("asset_accounts", "monthly_budgets", "recurring_bills", "installment_plans", "installment_entries")) {
                readableDatabase.rawQuery("SELECT * FROM $table", null).use { c ->
                    while (c.moveToNext()) {
                        val row = JSONObject()
                        for (i in 0 until c.columnCount) {
                            if (c.getType(i) == android.database.Cursor.FIELD_TYPE_INTEGER) row.put(c.getColumnName(i), c.getLong(i))
                            else row.put(c.getColumnName(i), c.getString(i))
                        }
                        o.getJSONArray(table).put(row)
                    }
                }
            }
            val expected = JSONArray()
            readableDatabase.rawQuery("SELECT id,amount,merchant,remarks,created_at FROM expected_income", null).use { c ->
                while (c.moveToNext()) {
                    val row = JSONObject()
                    row.put("id", c.getString(0))
                    row.put("amount", c.getString(1))
                    row.put("merchant", c.getString(2))
                    row.put("remarks", c.getString(3))
                    row.put("created_at", c.getLong(4))
                    expected.put(row)
                }
            }
            o.put("expected_income", expected)
            ManualEntrySettings.writeBackup(context, o)
            CommonRemarks.writeBackup(context, o)
            RefundPreferences.writeBackup(context, o)
            o.put("tags", TagStore.exportJson(snapshot))
            o.put("members", MemberStore.exportJson(snapshot))
            o.put("loans", LoanStore.exportJson(snapshot))
            o.put("reimbursement_batches", ReimbursementStore.exportJson(snapshot))
            o.put("pre_bills", PreStore.exportJson(snapshot))
            o.put("books", BookStore.exportJson(snapshot))
            o.put("currency_settings", CurrencyStore.exportJson(context, snapshot))
            o.put("category_hierarchy", CategoryManageActivity.exportJson(snapshot))
            o.put("auto_capture_advanced", AutoCaptureAdvanced.exportJson(context, snapshot))
            o.put("report_settings", ReportSettings.exportJson(context))
            o.put("reimbursement_settings", ReimbursementSettings.exportJson(context))
            o.put("home_customization", HomeCustomization.exportJson(context))
            o.put("display_preferences", DisplayPreferences.exportJson(context))
            o.put("budget_rollover", BudgetRollover.exportJson(context))
            o.put("widget_data_config", WidgetDataConfig.exportJson(context))
            val templates = JSONObject()
            for ((key, value) in context.getSharedPreferences("manual_templates", 0).all) {
                if (value is String) {
                    try {
                        templates.put(key, JSONObject(value))
                    } catch (_: JSONException) {
                    }
                }
            }
            o.put("manual_templates", templates)
            snapshot.setTransactionSuccessful()
            return o
        } finally {
            snapshot.endTransaction()
        }
    }

    fun candidate(amount: String, direction: String, status: String, source: String, merchant: String?, suggestion: AutoCategory.Suggestion?): String? {
        return candidateInternal(amount, direction, status, source, merchant, suggestion, System.currentTimeMillis(), "", "", false, false)
    }

    fun pageCandidate(r: AlipayPageParser.Result, suggestion: AutoCategory.Suggestion?): String? {
        return candidateInternal(r.amount, r.direction, r.status, "支付宝", r.merchant, suggestion, r.transactionTime, r.orderNumber, r.paymentMethod, true, true)
    }

    fun wechatCandidate(r: WechatPaymentParser.Result, suggestion: AutoCategory.Suggestion?): String? {
        return candidateInternal(
            r.amount, r.direction, r.status, "微信", r.merchant, suggestion,
            if (r.transactionTime > 0) r.transactionTime else System.currentTimeMillis(),
            r.orderNumber, r.paymentMethod, r.explicitTime || r.orderNumber.isNotEmpty(), r.explicitTime
        )
    }

    fun shoppingCandidate(r: ShoppingPaymentParser.Result, suggestion: AutoCategory.Suggestion?): String? {
        return candidateInternal(r.amount, "expenses", "支付成功", r.source, r.merchant, suggestion, r.time, r.order, r.paymentMethod, true, r.explicitTime)
    }

    private fun candidateInternal(
        amount: String, direction: String, status: String?, source: String, merchantArg: String?,
        suggestion: AutoCategory.Suggestion?, transactionTime: Long, orderArg: String?,
        paymentMethodArg: String?, page: Boolean, explicitTime: Boolean
    ): String? {
        val parsedAmount = MoneyValues.parse(amount, false)
        val normalizedAmount = parsedAmount.setScale(2, RoundingMode.UNNECESSARY).toPlainString()
        val now = System.currentTimeMillis()
        val db = writableDatabase
        val merchant = merchantArg ?: ""
        val order = orderArg ?: ""
        val paymentMethod = paymentMethodArg ?: ""
        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            if (order.isNotEmpty()) {
                db.rawQuery("SELECT 1 FROM candidates WHERE source=? AND order_number=? LIMIT 1", arrayOf(source, order)).use { c ->
                    if (c.moveToFirst()) return null
                }
                db.rawQuery("SELECT raw FROM bills WHERE raw LIKE ?", arrayOf("%$order%")).use { c ->
                    while (c.moveToNext()) {
                        try {
                            val b = JSONObject(c.getString(0))
                            if (source == b.optString("paymentSource") && (order == b.optString("orderNumber") || order == b.optString("order_number") || order == b.optString("transactionId"))) {
                                return null
                            }
                        } catch (_: JSONException) {
                        }
                    }
                }
            }
            if (!page) {
                db.rawQuery("SELECT 1 FROM candidates WHERE amount=? AND direction=? AND status=? AND source=? AND observed_at>? LIMIT 1", arrayOf(normalizedAmount, direction, status, source, (now - 5000).toString())).use { c ->
                    if (c.moveToFirst()) return null
                }
            } else if (order.isEmpty()) {
                db.rawQuery("SELECT 1 FROM candidates WHERE amount=? AND direction=? AND source=? AND time=? AND merchant=? AND order_number='' AND observed_at>? LIMIT 1", arrayOf(normalizedAmount, direction, source, transactionTime.toString(), merchant, (now - 5000).toString())).use { c ->
                    if (c.moveToFirst()) return null
                }
            }
            var duplicate = ""
            db.rawQuery("SELECT raw FROM bills WHERE transaction_time BETWEEN ? AND ?", arrayOf((transactionTime - 120000).toString(), (transactionTime + 120000).toString())).use { c ->
                while (c.moveToNext()) {
                    try {
                        val b = JSONObject(c.getString(0))
                        if (direction == b.optString("transactionType") && parsedAmount.compareTo(BigDecimal(b.optString("amount"))) == 0) {
                            duplicate = "已有同金额、方向和接近时间的账单，请核对"
                            break
                        }
                    } catch (_: Exception) {
                    }
                }
            }
            if (duplicate.isEmpty()) {
                db.rawQuery("SELECT amount FROM candidates WHERE direction=? AND time BETWEEN ? AND ?", arrayOf(direction, (transactionTime - 120000).toString(), (transactionTime + 120000).toString())).use { c ->
                    while (c.moveToNext()) {
                        try {
                            if (parsedAmount.compareTo(BigDecimal(c.getString(0))) == 0) {
                                duplicate = "待确认列表中有相似记录，请核对"
                                break
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            var classified = suggestion?.category ?: "other"
            var why = suggestion?.reason ?: ""
            if (merchant.isNotEmpty() && (status == null || !status.contains("退款"))) {
                var ruleMatched = false
                db.rawQuery("SELECT category FROM category_rules WHERE source=? AND merchant=? AND direction=?", arrayOf(source, merchant, direction)).use { rule ->
                    if (rule.moveToFirst()) {
                        classified = rule.getString(0)
                        why = "根据你保存的商户分类规则"
                        ruleMatched = true
                    }
                }
                if (!ruleMatched) {
                    db.rawQuery("SELECT category FROM category_rules WHERE merchant=? AND direction=? LIMIT 1", arrayOf(merchant, direction)).use { rule ->
                        if (rule.moveToFirst()) {
                            classified = rule.getString(0)
                            why = "根据你保存的商户分类规则"
                            ruleMatched = true
                        }
                    }
                }
                if (!ruleMatched && ("other" == classified || classified.isEmpty())) {
                    val learned = learnCategoryFromHistory(db, merchant, direction)
                    if (learned.isNotEmpty()) {
                        classified = learned
                        why = "根据历史同商户账单习惯推荐"
                    }
                }
            }
            if ("other" == classified || classified.isEmpty()) {
                val defCat = AutoCaptureAdvanced.getDefaultCategory(context, source, direction)
                if (!defCat.isNullOrEmpty()) {
                    classified = defCat
                    why = if (why.isNotEmpty()) "$why（已应用默认分类）" else "已应用来源默认分类"
                }
            }
            val candidateId = UUID.randomUUID().toString()
            val v = ContentValues().apply {
                put("id", candidateId)
                put("time", transactionTime)
                put("observed_at", now)
                put("amount", normalizedAmount)
                put("direction", direction)
                put("status", status)
                put("source", source)
                put("merchant", merchant)
                put("category", classified)
                put("category_reason", why)
                put("order_number", order)
                put("payment_method", paymentMethod)
                put("possible_duplicate", duplicate)
                put("time_source", if (explicitTime) "transaction" else "recognized")
            }
            db.insertOrThrow("candidates", null, v)
            if (ownTx) db.setTransactionSuccessful()
            return candidateId
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    @JvmOverloads
    @Throws(JSONException::class)
    fun confirm(
        id: String?,
        selectedCategory: String?,
        remember: Boolean,
        accountId: String? = "",
        remarks: String? = "",
        rememberAccount: Boolean = false
    ) {
        if (id == null || id.trim().isEmpty()) return
        val trimmedCategory = selectedCategory?.trim() ?: ""
        val resolvedCategory = trimmedCategory.ifEmpty { "other" }
        val cleanAccountId = accountId?.trim() ?: ""
        val cleanRemarks = remarks?.trim() ?: ""
        val db = writableDatabase
        val ownTx = !db.inTransaction()
        var accountChanges: Map<String, BigDecimal> = emptyMap()
        var paymentMethod = ""
        if (ownTx) db.beginTransaction()
        try {
            db.rawQuery("SELECT time,amount,direction,status,source,merchant,order_number,payment_method FROM candidates WHERE id=?", arrayOf(id)).use { c ->
                if (!c.moveToFirst()) return
                val activeBook = BookStore.getActiveBook(context, db)
                val resolvedBookId = if (activeBook.id.isNotEmpty()) activeBook.id else BookStore.DEFAULT_BOOK_ID
                val amountText = try {
                    MoneyValues.parse(c.getString(1), false).setScale(2, RoundingMode.UNNECESSARY).toPlainString()
                } catch (e: IllegalArgumentException) {
                    throw JSONException("无效金额：${e.message}")
                }
                paymentMethod = c.getString(7) ?: ""
                val b = JSONObject()
                b.put("billId", id)
                b.put("transactionTime", c.getLong(0))
                b.put("amount", amountText)
                b.put("transactionType", c.getString(2))
                b.put("transactionStatus", c.getString(3))
                b.put("paymentSource", c.getString(4))
                b.put("category", resolvedCategory)
                b.put("merchant_name", c.getString(5))
                b.put("orderNumber", c.getString(6))
                b.put("paymentMethod", paymentMethod)
                b.put("bookId", resolvedBookId)
                b.put("currency", "CNY")
                b.put("type", "auto_bill")
                b.put("isDuplicate", false)
                if (cleanRemarks.isNotEmpty()) b.put("remarks", cleanRemarks)
                if (cleanAccountId.isNotEmpty()) {
                    b.put("accountId", cleanAccountId)
                    b.put("accountPostingVersion", 1)
                }
                val v = ContentValues().apply {
                    put("id", id)
                    put("transaction_time", c.getLong(0))
                    put("raw", b.toString())
                }
                db.insertOrThrow("bills", null, v)
                if (AccountPosting.linked(b)) accountChanges = AccountPosting.applyChange(db, null, b)
                if (remember && c.getString(5).isNotEmpty() && trimmedCategory.isNotEmpty()) {
                    val rule = ContentValues().apply {
                        put("source", c.getString(4))
                        put("merchant", c.getString(5))
                        put("direction", c.getString(2))
                        put("category", trimmedCategory)
                    }
                    db.insertWithOnConflict("category_rules", null, rule, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.delete("candidates", "id=?", arrayOf(id))
                if (ownTx) db.setTransactionSuccessful()
            }
        } finally {
            if (ownTx) db.endTransaction()
        }
        if (rememberAccount && paymentMethod.isNotEmpty() && cleanAccountId.isNotEmpty()) {
            BillImportMapper.setAccountMapping(context, paymentMethod, cleanAccountId)
        }
        if (accountChanges.isNotEmpty()) notifyAccountChange(db, accountChanges)
    }

    companion object {
        private val REQUIRED_SCHEMA_OBJECTS = arrayOf(
            "expected_income",
            "recycled_bills",
            "recycled_accounts",
            "bill_tags",
            "bill_members",
            "loan_records",
            "loan_repayments",
            "reimbursement_batches",
            "pre_bills",
            "books",
            "currencies",
            "category_hierarchy",
            "auto_drafts",
            "recurring_tasks",
            "recurring_occurrences",
            "recurring_trash",
            "bills_transaction_time",
            "candidates_source_order",
            "candidates_dir_time"
        )

        private fun ensureAllTables(db: SQLiteDatabase) {
            TagStore.ensure(db)
            MemberStore.ensure(db)
            LoanStore.ensure(db)
            ReimbursementStore.ensure(db)
            PreStore.ensure(db)
            BookStore.ensure(db)
            CurrencyStore.ensure(db)
            CategoryManageActivity.ensure(db)
            AutoCaptureAdvanced.ensure(db)
            RecurringEnhancements.ensure(db)
        }

        private fun schemaUpToDate(db: SQLiteDatabase): Boolean {
            val present = HashSet<String>()
            try {
                db.rawQuery("SELECT name FROM sqlite_master WHERE type IN ('table','index')", null).use { c ->
                    while (c.moveToNext()) present.add(c.getString(0))
                }
            } catch (_: Exception) {
                return false
            }
            for (name in REQUIRED_SCHEMA_OBJECTS) if (!present.contains(name)) return false
            return true
        }

        private fun tableExists(db: SQLiteDatabase, name: String): Boolean {
            return try {
                db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name)).use { c ->
                    c.moveToFirst()
                }
            } catch (_: Exception) {
                false
            }
        }

        @JvmStatic
        @Throws(JSONException::class)
        fun refundDirection(direction: String?): String {
            if ("expenses" == direction) return "income"
            if ("income" == direction) return "expenses"
            throw JSONException("只有收入或支出账单可以退款")
        }

        @Throws(JSONException::class)
        private fun required(o: JSONObject, key: String): String {
            val s = o.optString(key, "").trim()
            if (s.isEmpty()) throw JSONException("缺少 $key")
            return s
        }

        @JvmStatic
        @Throws(JSONException::class)
        fun validateBill(b: JSONObject) {
            required(b, "billId")
            val t = required(b, "transactionType")
            if (t != "income" && t != "expenses" && t != "transfer") throw JSONException("未知收支类型")
            if (t == "transfer" && b.optInt("accountPostingVersion", -1) != 2 && b.optInt("accountPostingVersion", -1) != 3) {
                throw JSONException("账户互转缺少双账户记录")
            }
            if (!b.has("transactionTime") || b.optLong("transactionTime", 0) <= 0) throw JSONException("无交易时间")
            try {
                MoneyValues.parse(required(b, "amount"), false)
            } catch (e: IllegalArgumentException) {
                throw JSONException("无效金额：${e.message}")
            }
            if (b.has("refundOf")) {
                val parent = required(b, "refundOf")
                if (parent != b.getString("refundOf")) throw JSONException("退款原单标识不能包含首尾空格")
                if (parent == b.getString("billId")) throw JSONException("退款不能关联自身")
                if (t == "transfer") throw JSONException("转账不能作为退款单")
                val amount = BigDecimal(b.getString("amount"))
                if (amount.signum() <= 0 || amount.scale() > 2) throw JSONException("退款金额须大于零且最多两位小数")
            }
            var managed = false
            for (key in arrayOf("creditInstallmentId", "creditInstallmentPeriod", "creditInstallmentRole", "creditInstallmentKind", "creditTargetBucket")) {
                if (b.has(key)) managed = true
            }
            if (managed) {
                val plan = required(b, "creditInstallmentId")
                val role = required(b, "creditInstallmentRole")
                val kind = required(b, "creditInstallmentKind")
                val period = required(b, "creditInstallmentPeriod")
                if (plan.length > 200 || !period.matches(Regex("[0-9]{1,3}")) ||
                    !listOf("consume", "statement").contains(kind) ||
                    !listOf("principal", "fee", "adjustment", "settlement_principal", "settlement_fee").contains(role) ||
                    b.optInt("accountPostingVersion", -1) != 1 || b.optString("accountId").trim().isEmpty() ||
                    "CNY" != b.optString("currency") || "credit_installment" != b.optString("type") ||
                    b.optString("refundOf", "").isNotEmpty()
                ) {
                    throw JSONException("分期标识必须完整且一致")
                }
                val index = period.toInt()
                if (role == "adjustment") {
                    if (kind != "statement" || index != 0 || t != "income" || b.optString("creditTargetBucket").isEmpty()) {
                        throw JSONException("账单分期抵扣格式无效")
                    }
                } else if (role == "settlement_principal" || role == "settlement_fee") {
                    if (index != 0 || t != "expenses") throw JSONException("结清明细的期号或方向无效")
                } else if (index < 1 || index > 120 || t != "expenses") {
                    throw JSONException("分期期号或收支方向无效")
                }
            }
            if (AccountPosting.linked(b)) {
                if (t != "transfer" && b.optInt("accountPostingVersion", -1) != 1) throw JSONException("账单与账户关联类型不一致")
                AccountPosting.validate(b)
            }
        }

        private fun learnCategoryFromHistory(db: SQLiteDatabase?, merchant: String?, direction: String): String {
            if (db == null || merchant.isNullOrEmpty()) return ""
            val validCats = CategoryStore.byId(db)
            val counts = HashMap<String, Int>()
            try {
                db.rawQuery("SELECT raw FROM bills WHERE raw LIKE ? ORDER BY transaction_time DESC LIMIT 200", arrayOf("%$merchant%")).use { c ->
                    while (c.moveToNext()) {
                        try {
                            val b = JSONObject(c.getString(0))
                            if (direction != b.optString("transactionType")) continue
                            if (merchant != b.optString("merchant_name", "").trim()) continue
                            val cat = b.optString("category", "").trim()
                            if (cat.isEmpty() || "other" == cat) continue
                            val obj = validCats[cat]
                            if (obj != null && obj.matchesDirection(direction)) {
                                counts[cat] = (counts[cat] ?: 0) + 1
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (_: Exception) {
            }
            var best = ""
            var bestCount = 0
            for ((cat, count) in counts) {
                if (count > bestCount) {
                    bestCount = count
                    best = cat
                }
            }
            return best
        }
    }
}
