package cn.localledger.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import java.util.UUID

/**
 * Local storage and transactional accounting for personal loans (borrow_in / lend_out)
 * and their repayments.
 */
object LoanStore {
    const val TYPE_LEND_OUT = "lend_out"
    const val TYPE_BORROW_IN = "borrow_in"
    const val STATUS_OPEN = "open"
    const val STATUS_SETTLED = "settled"

    class LoanRecord(
        @JvmField val id: String,
        @JvmField val loanType: String,
        @JvmField val counterparty: String,
        @JvmField val principalAmount: BigDecimal,
        @JvmField val remainingAmount: BigDecimal,
        @JvmField val interestAmount: BigDecimal,
        @JvmField val accountId: String,
        @JvmField val occurredAt: Long,
        @JvmField val dueAt: Long,
        @JvmField val status: String,
        @JvmField val note: String,
        @JvmField val billId: String,
        @JvmField val createdAt: Long
    ) {
        fun isLendOut(): Boolean = TYPE_LEND_OUT == loanType
        fun isSettled(): Boolean = STATUS_SETTLED == status
    }

    class LoanRepayment(
        @JvmField val id: String,
        @JvmField val loanId: String,
        @JvmField val amount: BigDecimal,
        @JvmField val interestAmount: BigDecimal,
        @JvmField val accountId: String,
        @JvmField val occurredAt: Long,
        @JvmField val note: String,
        @JvmField val billId: String,
        @JvmField val createdAt: Long
    )

    class LoanSummary(
        @JvmField val receivable: BigDecimal,
        @JvmField val payable: BigDecimal,
        @JvmField val netBalance: BigDecimal,
        @JvmField val openCount: Int,
        @JvmField val settledCount: Int
    )

    @JvmStatic
    fun ensure(db: SQLiteDatabase?) {
        if (db == null || db.isReadOnly) return
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS loan_records(" +
                "id TEXT PRIMARY KEY," +
                "loan_type TEXT NOT NULL," +
                "counterparty TEXT NOT NULL," +
                "principal_amount TEXT NOT NULL," +
                "remaining_amount TEXT NOT NULL," +
                "interest_amount TEXT NOT NULL DEFAULT '0.00'," +
                "account_id TEXT NOT NULL DEFAULT ''," +
                "occurred_at INTEGER NOT NULL," +
                "due_at INTEGER NOT NULL DEFAULT 0," +
                "status TEXT NOT NULL," +
                "note TEXT NOT NULL DEFAULT ''," +
                "bill_id TEXT NOT NULL DEFAULT ''," +
                "created_at INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS loan_repayments(" +
                "id TEXT PRIMARY KEY," +
                "loan_id TEXT NOT NULL," +
                "amount TEXT NOT NULL," +
                "interest_amount TEXT NOT NULL DEFAULT '0.00'," +
                "account_id TEXT NOT NULL DEFAULT ''," +
                "occurred_at INTEGER NOT NULL," +
                "note TEXT NOT NULL DEFAULT ''," +
                "bill_id TEXT NOT NULL DEFAULT ''," +
                "created_at INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_loan_repayments_loan_id ON loan_repayments(loan_id)")
    }

    @JvmStatic
    fun createLoan(
        db: SQLiteDatabase,
        loanType: String?,
        counterparty: String?,
        principalAmount: BigDecimal?,
        interestAmount: BigDecimal?,
        accountId: String?,
        occurredAt: Long,
        dueAt: Long,
        note: String?,
        adjustAccount: Boolean
    ): LoanRecord {
        return createLoan(
            null,
            db,
            loanType,
            counterparty,
            principalAmount,
            interestAmount,
            accountId,
            occurredAt,
            dueAt,
            note,
            adjustAccount
        )
    }

    @JvmStatic
    fun createLoan(
        context: Context?,
        db: SQLiteDatabase,
        loanType: String?,
        counterparty: String?,
        principalAmount: BigDecimal?,
        interestAmount: BigDecimal?,
        accountId: String?,
        occurredAt: Long,
        dueAt: Long,
        note: String?,
        adjustAccount: Boolean
    ): LoanRecord {
        if (TYPE_LEND_OUT != loanType && TYPE_BORROW_IN != loanType) {
            throw IllegalArgumentException("借贷类型无效")
        }
        val cleanParty = counterparty?.trim() ?: ""
        if (cleanParty.isEmpty()) {
            throw IllegalArgumentException("请填写往来对象")
        }
        val principal = normalizePositive(principalAmount, "本金必须大于 0")
        val interest = normalizeNonNegative(interestAmount, "利息不能为负数")
        val cleanAccount = accountId?.trim() ?: ""
        val cleanNote = note?.trim() ?: ""
        val now = System.currentTimeMillis()
        val safeOccurred = if (occurredAt > 0) occurredAt else now
        val safeDue = maxOf(0L, dueAt)
        val id = UUID.randomUUID().toString()

        val changes = LinkedHashMap<String, BigDecimal>()
        val result: LoanRecord
        val manageTx = !db.inTransaction()
        var committed = false
        if (manageTx) db.beginTransaction()
        try {
            ensure(db)
            if (adjustAccount && cleanAccount.isNotEmpty()) {
                val delta = if (TYPE_LEND_OUT == loanType) principal.negate() else principal
                adjustAccountBalance(db, cleanAccount, delta)
                mergeChange(changes, cleanAccount, delta)
            }

            val values = ContentValues().apply {
                put("id", id)
                put("loan_type", loanType)
                put("counterparty", cleanParty)
                put("principal_amount", format(principal))
                put("remaining_amount", format(principal))
                put("interest_amount", format(interest))
                put("account_id", cleanAccount)
                put("occurred_at", safeOccurred)
                put("due_at", safeDue)
                put("status", STATUS_OPEN)
                put("note", cleanNote)
                put("bill_id", "")
                put("created_at", now)
            }
            db.insertOrThrow("loan_records", null, values)

            result = LoanRecord(
                id,
                loanType,
                cleanParty,
                principal,
                principal,
                interest,
                cleanAccount,
                safeOccurred,
                safeDue,
                STATUS_OPEN,
                cleanNote,
                "",
                now
            )
            if (manageTx) {
                db.setTransactionSuccessful()
                committed = true
            }
        } finally {
            if (manageTx) db.endTransaction()
        }
        notifyBalanceAlerts(context, db, manageTx, committed, changes)
        return result
    }

    @JvmStatic
    fun recordRepayment(
        db: SQLiteDatabase,
        loanId: String?,
        amount: BigDecimal?,
        interestAmount: BigDecimal?,
        accountId: String?,
        occurredAt: Long,
        note: String?,
        adjustAccount: Boolean
    ): LoanRepayment {
        return recordRepayment(
            null,
            db,
            loanId,
            amount,
            interestAmount,
            accountId,
            occurredAt,
            note,
            adjustAccount
        )
    }

    @JvmStatic
    fun recordRepayment(
        context: Context?,
        db: SQLiteDatabase,
        loanId: String?,
        amount: BigDecimal?,
        interestAmount: BigDecimal?,
        accountId: String?,
        occurredAt: Long,
        note: String?,
        adjustAccount: Boolean
    ): LoanRepayment {
        if (loanId == null || loanId.trim().isEmpty()) {
            throw IllegalArgumentException("借贷记录标识无效")
        }
        val principal = normalizeNonNegative(amount, "还款本金不能为负数")
        val interest = normalizeNonNegative(interestAmount, "利息不能为负数")
        if (principal.signum() <= 0 && interest.signum() <= 0) {
            throw IllegalArgumentException("本金或利息至少填写一项大于 0 的金额")
        }
        val cleanAccount = accountId?.trim() ?: ""
        val cleanNote = note?.trim() ?: ""
        val now = System.currentTimeMillis()
        val safeOccurred = if (occurredAt > 0) occurredAt else now
        val repaymentId = UUID.randomUUID().toString()

        val changes = LinkedHashMap<String, BigDecimal>()
        val result: LoanRepayment
        val manageTx = !db.inTransaction()
        var committed = false
        if (manageTx) db.beginTransaction()
        try {
            ensure(db)
            val loan = getLoan(db, loanId) ?: throw IllegalArgumentException("借贷记录不存在")
            if (loan.isSettled() && principal.signum() > 0) {
                throw IllegalArgumentException("该借贷已结清")
            }
            if (principal > loan.remainingAmount) {
                throw IllegalArgumentException("本金不能超过待还/待收余额")
            }

            val nextRemaining = loan.remainingAmount.subtract(principal)
            val nextStatus = if (nextRemaining.signum() == 0) STATUS_SETTLED else STATUS_OPEN

            if (adjustAccount && cleanAccount.isNotEmpty()) {
                val cashFlow = principal.add(interest)
                val delta = if (loan.isLendOut()) cashFlow else cashFlow.negate()
                adjustAccountBalance(db, cleanAccount, delta)
                mergeChange(changes, cleanAccount, delta)
            }

            val repValues = ContentValues().apply {
                put("id", repaymentId)
                put("loan_id", loanId)
                put("amount", format(principal))
                put("interest_amount", format(interest))
                put("account_id", cleanAccount)
                put("occurred_at", safeOccurred)
                put("note", cleanNote)
                put("bill_id", "")
                put("created_at", now)
            }
            db.insertOrThrow("loan_repayments", null, repValues)

            val loanUpdate = ContentValues().apply {
                put("remaining_amount", format(nextRemaining))
                put("status", nextStatus)
            }
            db.update("loan_records", loanUpdate, "id=?", arrayOf(loanId))

            result = LoanRepayment(
                repaymentId,
                loanId,
                principal,
                interest,
                cleanAccount,
                safeOccurred,
                cleanNote,
                "",
                now
            )
            if (manageTx) {
                db.setTransactionSuccessful()
                committed = true
            }
        } finally {
            if (manageTx) db.endTransaction()
        }
        notifyBalanceAlerts(context, db, manageTx, committed, changes)
        return result
    }

    @JvmStatic
    fun deleteLoan(db: SQLiteDatabase, loanId: String?): Boolean {
        return deleteLoan(null, db, loanId, false)
    }

    @JvmStatic
    fun deleteLoan(db: SQLiteDatabase, loanId: String?, reverseAccountBalances: Boolean): Boolean {
        return deleteLoan(null, db, loanId, reverseAccountBalances)
    }

    @JvmStatic
    fun deleteLoan(
        context: Context?,
        db: SQLiteDatabase,
        loanId: String?,
        reverseAccountBalances: Boolean
    ): Boolean {
        if (loanId == null || loanId.trim().isEmpty()) return false
        val changes = LinkedHashMap<String, BigDecimal>()
        val rows: Int
        val manageTx = !db.inTransaction()
        var committed = false
        if (manageTx) db.beginTransaction()
        try {
            ensure(db)
            val loan = getLoan(db, loanId) ?: return false

            if (reverseAccountBalances) {
                val repayments = listRepayments(db, loanId)
                for (r in repayments) {
                    if (r.accountId.isNotEmpty() && accountExists(db, r.accountId)) {
                        val cashFlow = r.amount.add(r.interestAmount)
                        val reversal = if (loan.isLendOut()) cashFlow.negate() else cashFlow
                        adjustAccountBalance(db, r.accountId, reversal)
                        mergeChange(changes, r.accountId, reversal)
                    }
                }
                if (loan.accountId.isNotEmpty() && accountExists(db, loan.accountId)) {
                    val reversal = if (loan.isLendOut()) loan.principalAmount else loan.principalAmount.negate()
                    adjustAccountBalance(db, loan.accountId, reversal)
                    mergeChange(changes, loan.accountId, reversal)
                }
            }

            db.delete("loan_repayments", "loan_id=?", arrayOf(loanId))
            rows = db.delete("loan_records", "id=?", arrayOf(loanId))
            if (manageTx && rows > 0) {
                db.setTransactionSuccessful()
                committed = true
            }
        } finally {
            if (manageTx) db.endTransaction()
        }
        if (rows > 0) {
            notifyBalanceAlerts(context, db, manageTx, committed, changes)
        }
        return rows > 0
    }

    @JvmStatic
    fun getLoan(db: SQLiteDatabase, loanId: String?): LoanRecord? {
        if (loanId == null || loanId.trim().isEmpty()) return null
        ensure(db)
        db.rawQuery(
            "SELECT id,loan_type,counterparty,principal_amount,remaining_amount,interest_amount," +
                "account_id,occurred_at,due_at,status,note,bill_id,created_at " +
                "FROM loan_records WHERE id=?",
            arrayOf(loanId)
        ).use { c ->
            if (!c.moveToFirst()) return null
            return readLoan(c)
        }
    }

    @JvmStatic
    fun listLoans(db: SQLiteDatabase, typeFilter: String?, statusFilter: String?): List<LoanRecord> {
        ensure(db)
        val where = StringBuilder()
        val args = ArrayList<String>()
        if (typeFilter != null && typeFilter.trim().isNotEmpty() && "all" != typeFilter) {
            where.append("loan_type=?")
            args.add(typeFilter.trim())
        }
        if (statusFilter != null && statusFilter.trim().isNotEmpty() && "all" != statusFilter) {
            if (where.isNotEmpty()) where.append(" AND ")
            where.append("status=?")
            args.add(statusFilter.trim())
        }
        val sql = "SELECT id,loan_type,counterparty,principal_amount,remaining_amount,interest_amount," +
            "account_id,occurred_at,due_at,status,note,bill_id,created_at FROM loan_records" +
            (if (where.isNotEmpty()) " WHERE $where" else "") +
            " ORDER BY CASE WHEN status='open' THEN 0 ELSE 1 END, occurred_at DESC, created_at DESC"
        val out = ArrayList<LoanRecord>()
        db.rawQuery(sql, args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                out.add(readLoan(c))
            }
        }
        return out
    }

    @JvmStatic
    fun listRepayments(db: SQLiteDatabase, loanId: String?): List<LoanRepayment> {
        ensure(db)
        val out = ArrayList<LoanRepayment>()
        if (loanId == null || loanId.trim().isEmpty()) return out
        db.rawQuery(
            "SELECT id,loan_id,amount,interest_amount,account_id,occurred_at,note,bill_id,created_at " +
                "FROM loan_repayments WHERE loan_id=? ORDER BY occurred_at DESC, created_at DESC",
            arrayOf(loanId)
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    LoanRepayment(
                        c.getString(0),
                        c.getString(1),
                        MoneyValues.parse(c.getString(2), false),
                        MoneyValues.parse(c.getString(3), false),
                        c.getString(4),
                        c.getLong(5),
                        c.getString(6),
                        c.getString(7),
                        c.getLong(8)
                    )
                )
            }
        }
        return out
    }

    @JvmStatic
    fun summary(db: SQLiteDatabase): LoanSummary {
        ensure(db)
        var receivable = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY)
        var payable = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY)
        var openCount = 0
        var settledCount = 0
        db.rawQuery("SELECT loan_type,remaining_amount,status FROM loan_records", null).use { c ->
            while (c.moveToNext()) {
                val type = c.getString(0)
                val rem = MoneyValues.parse(c.getString(1), false)
                val status = c.getString(2)
                if (STATUS_OPEN == status) {
                    openCount++
                    if (TYPE_LEND_OUT == type) receivable = receivable.add(rem)
                    else if (TYPE_BORROW_IN == type) payable = payable.add(rem)
                } else {
                    settledCount++
                }
            }
        }
        return LoanSummary(receivable, payable, receivable.subtract(payable), openCount, settledCount)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun exportJson(db: SQLiteDatabase): JSONObject {
        ensure(db)
        val records = JSONArray()
        db.rawQuery(
            "SELECT id,loan_type,counterparty,principal_amount,remaining_amount,interest_amount," +
                "account_id,occurred_at,due_at,status,note,bill_id,created_at " +
                "FROM loan_records ORDER BY created_at ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val item = JSONObject().apply {
                    put("id", c.getString(0))
                    put("loan_type", c.getString(1))
                    put("counterparty", c.getString(2))
                    put("principal_amount", c.getString(3))
                    put("remaining_amount", c.getString(4))
                    put("interest_amount", c.getString(5))
                    put("account_id", c.getString(6))
                    put("occurred_at", c.getLong(7))
                    put("due_at", c.getLong(8))
                    put("status", c.getString(9))
                    put("note", c.getString(10))
                    put("bill_id", c.getString(11))
                    put("created_at", c.getLong(12))
                }
                records.put(item)
            }
        }
        val repayments = JSONArray()
        db.rawQuery(
            "SELECT id,loan_id,amount,interest_amount,account_id,occurred_at,note,bill_id,created_at " +
                "FROM loan_repayments ORDER BY created_at ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val item = JSONObject().apply {
                    put("id", c.getString(0))
                    put("loan_id", c.getString(1))
                    put("amount", c.getString(2))
                    put("interest_amount", c.getString(3))
                    put("account_id", c.getString(4))
                    put("occurred_at", c.getLong(5))
                    put("note", c.getString(6))
                    put("bill_id", c.getString(7))
                    put("created_at", c.getLong(8))
                }
                repayments.put(item)
            }
        }
        return JSONObject().apply {
            put("loan_records", records)
            put("loan_repayments", repayments)
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(db: SQLiteDatabase, data: JSONObject?): IntArray {
        if (data == null) return intArrayOf(0, 0)
        val records = data.optJSONArray("loan_records")
        val repayments = data.optJSONArray("loan_repayments")
        var insertedRecords = 0
        var insertedRepayments = 0

        val manageTx = !db.inTransaction()
        if (manageTx) db.beginTransaction()
        try {
            ensure(db)
            if (records != null) {
                for (i in 0 until records.length()) {
                    val item = records.getJSONObject(i)
                    val id = required(item, "id")
                    val loanType = required(item, "loan_type")
                    if (TYPE_LEND_OUT != loanType && TYPE_BORROW_IN != loanType) {
                        throw JSONException("借贷类型无效: $loanType")
                    }
                    val status = required(item, "status")
                    if (STATUS_OPEN != status && STATUS_SETTLED != status) {
                        throw JSONException("借贷状态无效: $status")
                    }
                    val principal = parseMoney(required(item, "principal_amount"), false)
                    if (principal.signum() <= 0) {
                        throw JSONException("借贷本金必须大于 0")
                    }
                    val remaining = parseMoney(required(item, "remaining_amount"), false)
                    if (remaining.signum() < 0 || remaining > principal) {
                        throw JSONException("待还/待收余额不能大于本金或为负数")
                    }
                    if (STATUS_OPEN == status && remaining.signum() <= 0) {
                        throw JSONException("未结清借贷的待还/待收余额必须大于 0")
                    }
                    if (STATUS_SETTLED == status && remaining.signum() != 0) {
                        throw JSONException("已结清借贷的待还/待收余额必须为 0")
                    }
                    val interest = parseMoney(item.optString("interest_amount", "0.00"), false)
                    val occurredAt = item.getLong("occurred_at")
                    val dueAt = item.optLong("due_at", 0L)
                    val createdAt = item.optLong("created_at", System.currentTimeMillis())
                    if (occurredAt < 0 || dueAt < 0 || createdAt < 0) {
                        throw JSONException("借贷时间不能为负数")
                    }

                    val v = ContentValues().apply {
                        put("id", id)
                        put("loan_type", loanType)
                        put("counterparty", required(item, "counterparty"))
                        put("principal_amount", format(principal))
                        put("remaining_amount", format(remaining))
                        put("interest_amount", format(interest))
                        put("account_id", item.optString("account_id", ""))
                        put("occurred_at", occurredAt)
                        put("due_at", dueAt)
                        put("status", status)
                        put("note", item.optString("note", ""))
                        put("bill_id", item.optString("bill_id", ""))
                        put("created_at", createdAt)
                    }
                    if (db.insertWithOnConflict("loan_records", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                        insertedRecords++
                    }
                }
            }
            if (repayments != null) {
                for (i in 0 until repayments.length()) {
                    val item = repayments.getJSONObject(i)
                    val amount = parseMoney(required(item, "amount"), false)
                    val interest = parseMoney(item.optString("interest_amount", "0.00"), false)
                    if (amount.signum() <= 0 && interest.signum() <= 0) {
                        throw JSONException("收还款本金和利息不能同时为 0")
                    }
                    val occurredAt = item.getLong("occurred_at")
                    val createdAt = item.optLong("created_at", System.currentTimeMillis())
                    if (occurredAt < 0 || createdAt < 0) {
                        throw JSONException("收还款时间不能为负数")
                    }

                    val v = ContentValues().apply {
                        put("id", required(item, "id"))
                        put("loan_id", required(item, "loan_id"))
                        put("amount", format(amount))
                        put("interest_amount", format(interest))
                        put("account_id", item.optString("account_id", ""))
                        put("occurred_at", occurredAt)
                        put("note", item.optString("note", ""))
                        put("bill_id", item.optString("bill_id", ""))
                        put("created_at", createdAt)
                    }
                    if (db.insertWithOnConflict("loan_repayments", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                        insertedRepayments++
                    }
                }
            }
            if (manageTx) db.setTransactionSuccessful()
            return intArrayOf(insertedRecords, insertedRepayments)
        } finally {
            if (manageTx) db.endTransaction()
        }
    }

    private fun readLoan(c: Cursor): LoanRecord {
        return LoanRecord(
            c.getString(0),
            c.getString(1),
            c.getString(2),
            MoneyValues.parse(c.getString(3), false),
            MoneyValues.parse(c.getString(4), false),
            MoneyValues.parse(c.getString(5), false),
            c.getString(6),
            c.getLong(7),
            c.getLong(8),
            c.getString(9),
            c.getString(10),
            c.getString(11),
            c.getLong(12)
        )
    }

    private fun accountExists(db: SQLiteDatabase, accountId: String): Boolean {
        db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", arrayOf(accountId)).use { c ->
            return c.moveToFirst()
        }
    }

    private fun adjustAccountBalance(db: SQLiteDatabase, accountId: String, delta: BigDecimal) {
        AccountBalances.prepare(db)
        val oldBalance: String
        val accountType: String
        val currencyRaw: String
        db.rawQuery(
            "SELECT a.balance, p.account_type, p.currency FROM asset_accounts a " +
                "LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",
            arrayOf(accountId)
        ).use { c ->
            if (!c.moveToFirst()) {
                throw IllegalArgumentException("关联账户不存在")
            }
            oldBalance = c.getString(0)
            accountType = if (c.isNull(1)) "" else c.getString(1).trim()
            currencyRaw = if (c.isNull(2)) "" else c.getString(2).trim()
        }
        if ("credit" == accountType) {
            throw IllegalArgumentException("借贷关联账户不支持信用账户")
        }
        val accountCurrency = if (currencyRaw.isEmpty()) "CNY" else currencyRaw.uppercase(Locale.US)
        if ("CNY" != accountCurrency) {
            throw IllegalArgumentException("借贷关联账户目前仅支持人民币账户")
        }
        if (delta.signum() == 0) return
        val previous = MoneyValues.parse(oldBalance, true)
        val next = previous.add(delta).setScale(2, RoundingMode.UNNECESSARY)
        val values = ContentValues().apply {
            put("balance", next.toPlainString())
        }
        if (db.update("asset_accounts", values, "id=? AND balance=?", arrayOf(accountId, oldBalance)) != 1) {
            throw IllegalStateException("账户余额已变化，请重试")
        }
    }

    private fun mergeChange(changes: MutableMap<String, BigDecimal>, accountId: String?, delta: BigDecimal?) {
        if (delta == null || delta.signum() == 0 || accountId.isNullOrEmpty()) return
        val prior = changes[accountId]
        changes[accountId] = if (prior == null) delta else prior.add(delta)
    }

    private fun notifyBalanceAlerts(
        context: Context?,
        db: SQLiteDatabase,
        managedTx: Boolean,
        committed: Boolean,
        changes: Map<String, BigDecimal>?
    ) {
        if (!managedTx || !committed || context == null || changes == null || changes.isEmpty()) {
            return
        }
        AccountBalanceAlert.changedAfterCommit(context, db, changes)
    }

    private fun normalizePositive(value: BigDecimal?, message: String): BigDecimal {
        if (value == null || value.signum() <= 0) {
            throw IllegalArgumentException(message)
        }
        return MoneyValues.parse(value.toPlainString(), false).setScale(2, RoundingMode.UNNECESSARY)
    }

    private fun normalizeNonNegative(value: BigDecimal?, message: String): BigDecimal {
        if (value == null) return BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY)
        if (value.signum() < 0) {
            throw IllegalArgumentException(message)
        }
        return MoneyValues.parse(value.toPlainString(), false).setScale(2, RoundingMode.UNNECESSARY)
    }

    @Throws(JSONException::class)
    private fun parseMoney(raw: String, allowNegative: Boolean): BigDecimal {
        return try {
            MoneyValues.parse(raw, allowNegative).setScale(2, RoundingMode.UNNECESSARY)
        } catch (e: IllegalArgumentException) {
            throw JSONException(e.message)
        }
    }

    private fun format(value: BigDecimal): String = value.setScale(2, RoundingMode.UNNECESSARY).toPlainString()

    @Throws(JSONException::class)
    private fun required(obj: JSONObject, key: String): String {
        val s = obj.optString(key, "").trim()
        if (s.isEmpty()) throw JSONException("缺少字段: $key")
        return s
    }
}
