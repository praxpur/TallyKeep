package cn.localledger.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.util.Collections
import java.util.Locale
import java.util.TreeSet
import java.util.UUID

/** Credit installment obligations, immutable schedule and individually posted principal/fee records. */
object CreditInstallmentStore {
    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS credit_installment_plans(id TEXT PRIMARY KEY,account_id TEXT NOT NULL,definition TEXT NOT NULL,paused INTEGER NOT NULL DEFAULT 0,automatic INTEGER NOT NULL DEFAULT 0,ended INTEGER NOT NULL DEFAULT 0,revision INTEGER NOT NULL DEFAULT 0,created_at INTEGER NOT NULL,last_error TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE IF NOT EXISTS credit_installment_periods(plan_id TEXT NOT NULL,period_index INTEGER NOT NULL,due_at INTEGER NOT NULL,principal TEXT NOT NULL,fee TEXT NOT NULL,status TEXT NOT NULL,principal_bill_id TEXT NOT NULL DEFAULT '',fee_bill_id TEXT NOT NULL DEFAULT '',posted_at INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(plan_id,period_index))")
        db.execSQL("CREATE TABLE IF NOT EXISTS credit_installment_sources(plan_id TEXT PRIMARY KEY,original_bill_id TEXT NOT NULL UNIQUE,original_raw TEXT NOT NULL,converted_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS credit_installment_settlements(plan_id TEXT PRIMARY KEY,settled_at INTEGER NOT NULL,principal TEXT NOT NULL,contract_fee TEXT NOT NULL,charged_fee TEXT NOT NULL,waived_fee TEXT NOT NULL,extra_fee TEXT NOT NULL,principal_bill_id TEXT NOT NULL,fee_bill_id TEXT NOT NULL,reason TEXT NOT NULL,source_fingerprint TEXT NOT NULL)")
        CreditInstallmentGroups.ensure(db)
    }

    class Plan @Throws(Exception::class) constructor(c: Cursor, hash: String, balance: String) {
        @JvmField val id: String
        @JvmField val account: String
        @JvmField val name: String
        @JvmField val kind: String
        @JvmField val total: String
        @JvmField val fee: String
        @JvmField val zone: String
        @JvmField val feeMode: String
        @JvmField val remainder: String
        @JvmField val category: String
        @JvmField val feeCategory: String
        @JvmField val remarks: String
        @JvmField val sourceBucket: String
        @JvmField val lastError: String
        @JvmField val reviewedFingerprint: String
        @JvmField val balance: String
        @JvmField val count: Int
        @JvmField val already: Int
        @JvmField val firstTime: Long
        @JvmField val createdAt: Long
        @JvmField val revision: Long
        @JvmField val includePrincipal: Boolean
        @JvmField val includeFee: Boolean
        @JvmField val paused: Boolean
        @JvmField val automatic: Boolean
        @JvmField val ended: Boolean
        @JvmField val archived: Boolean

        init {
            val d = JSONObject(c.getString(c.getColumnIndexOrThrow("definition")))
            id = c.getString(c.getColumnIndexOrThrow("id"))
            account = c.getString(c.getColumnIndexOrThrow("account_id"))
            name = d.getString("name")
            kind = d.getString("kind")
            total = d.getString("total")
            fee = d.getString("fee")
            zone = d.getString("zone")
            feeMode = d.getString("feeMode")
            remainder = d.getString("remainder")
            category = d.getString("category")
            feeCategory = d.getString("feeCategory")
            remarks = d.getString("remarks")
            sourceBucket = d.optString("sourceBucket", "")
            count = d.getInt("count")
            already = d.getInt("already")
            firstTime = d.getLong("firstTime")
            includePrincipal = d.getBoolean("includePrincipal")
            includeFee = d.getBoolean("includeFee")
            archived = c.getColumnIndex("archived") >= 0 && c.getInt(c.getColumnIndexOrThrow("archived")) == 1
            paused = c.getInt(c.getColumnIndexOrThrow("paused")) == 1
            automatic = c.getInt(c.getColumnIndexOrThrow("automatic")) == 1
            ended = c.getInt(c.getColumnIndexOrThrow("ended")) == 1
            revision = c.getLong(c.getColumnIndexOrThrow("revision"))
            createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"))
            lastError = c.getString(c.getColumnIndexOrThrow("last_error"))
            reviewedFingerprint = hash
            this.balance = balance
        }
    }

    class Item(c: Cursor) {
        @JvmField val index: Int = c.getInt(c.getColumnIndexOrThrow("period_index"))
        @JvmField val dueAt: Long = c.getLong(c.getColumnIndexOrThrow("due_at"))
        @JvmField val postedAt: Long = c.getLong(c.getColumnIndexOrThrow("posted_at"))
        @JvmField val principal: BigDecimal = BigDecimal(c.getString(c.getColumnIndexOrThrow("principal")))
        @JvmField val fee: BigDecimal = BigDecimal(c.getString(c.getColumnIndexOrThrow("fee")))
        @JvmField val status: String = c.getString(c.getColumnIndexOrThrow("status"))
        @JvmField val principalBillId: String = c.getString(c.getColumnIndexOrThrow("principal_bill_id"))
        @JvmField val feeBillId: String = c.getString(c.getColumnIndexOrThrow("fee_bill_id"))
    }

    class FinancialPreview(
        before: BigDecimal,
        after: BigDecimal,
        reserved: BigDecimal,
        corrections: List<String>,
        token: String,
        generated: Int
    ) {
        @JvmField val beforeBalance: BigDecimal = before
        @JvmField val afterBalance: BigDecimal = after
        @JvmField val reserved: BigDecimal = reserved
        @JvmField val corrections: List<String> = Collections.unmodifiableList(corrections)
        @JvmField val reviewToken: String = token
        @JvmField val generatedPeriods: Int = generated
    }

    @Throws(Exception::class)
    private fun accountBalance(db: SQLiteDatabase, account: String): String {
        val profile = AccountProfiles.read(db, account)
        if ("credit" != profile.optString("account_type") || "CNY" != profile.optString("currency")) {
            throw IllegalArgumentException("分期需选择明确为人民币的信用账户")
        }
        db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", arrayOf(account)).use { c ->
            if (c.moveToFirst()) return MoneyValues.parse(c.getString(0), true).toPlainString()
        }
        db.rawQuery("SELECT raw FROM recycled_accounts WHERE id=?", arrayOf(account)).use { c ->
            if (c.moveToFirst()) return MoneyValues.parse(JSONObject(c.getString(0)).getString("balance"), true).toPlainString()
        }
        throw IllegalStateException("信用账户不存在")
    }

    @JvmStatic
    @Throws(Exception::class)
    fun fingerprint(db: SQLiteDatabase, account: String): String {
        ensure(db)
        CreditOpening.ensure(db)
        CreditPolicy.ensure(db)
        BillRecycleBin.ensure(db)
        AccountRecycleBin.ensure(db)
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(value: String) {
            val bytes = value.toByteArray(StandardCharsets.UTF_8)
            digest.update("${bytes.size}:".toByteArray(StandardCharsets.UTF_8))
            digest.update(bytes)
        }
        add(accountBalance(db, account))
        val policy = CreditPolicy.read(db, account)
        add(policy?.toString() ?: "")
        db.rawQuery("SELECT * FROM credit_opening_anchors WHERE account_id=?", arrayOf(account)).use { c ->
            while (c.moveToNext()) for (i in 0 until c.columnCount) add(c.getString(i))
        }
        for (table in arrayOf("bills", "recycled_bills")) {
            db.rawQuery("SELECT id,raw FROM $table ORDER BY id", null).use { c ->
                while (c.moveToNext()) {
                    val bill = JSONObject(c.getString(1))
                    if (account == bill.optString("accountId") || account == bill.optString("fromAccountId") || account == bill.optString("toAccountId")) {
                        add(table)
                        add(c.getString(0))
                        add(c.getString(1))
                    }
                }
            }
        }
        db.rawQuery("SELECT * FROM credit_installment_plans WHERE account_id=? ORDER BY id", arrayOf(account)).use { c ->
            while (c.moveToNext()) for (i in 0 until c.columnCount) add(c.getString(i))
        }
        db.rawQuery("SELECT x.* FROM credit_installment_periods x JOIN credit_installment_plans p ON p.id=x.plan_id WHERE p.account_id=? ORDER BY x.plan_id,x.period_index", arrayOf(account)).use { c ->
            while (c.moveToNext()) for (i in 0 until c.columnCount) add(c.getString(i))
        }
        db.rawQuery("SELECT s.* FROM credit_installment_sources s JOIN credit_installment_plans p ON p.id=s.plan_id WHERE p.account_id=? ORDER BY s.plan_id", arrayOf(account)).use { c ->
            while (c.moveToNext()) for (i in 0 until c.columnCount) add(c.getString(i))
        }
        db.rawQuery("SELECT s.* FROM credit_installment_settlements s JOIN credit_installment_plans p ON p.id=s.plan_id WHERE p.account_id=? ORDER BY s.plan_id", arrayOf(account)).use { c ->
            while (c.moveToNext()) for (i in 0 until c.columnCount) add(c.getString(i))
        }
        for (table in arrayOf("credit_installment_archives", "credit_installment_group_events")) {
            val extraOrder = if (table == "credit_installment_group_events") ",a.group_revision" else ""
            db.rawQuery("SELECT a.* FROM $table a JOIN credit_installment_plans p ON p.id=a.plan_id WHERE p.account_id=? ORDER BY a.plan_id$extraOrder", arrayOf(account)).use { c ->
                while (c.moveToNext()) for (i in 0 until c.columnCount) add(c.getString(i))
            }
        }
        val hash = StringBuilder()
        for (value in digest.digest()) hash.append(String.format(Locale.ROOT, "%02x", value.toInt() and 255))
        return hash.toString()
    }

    @JvmStatic
    @Throws(Exception::class)
    fun read(db: SQLiteDatabase, id: String): Plan {
        ensure(db)
        val account: String
        db.rawQuery("SELECT account_id FROM credit_installment_plans WHERE id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) throw IllegalStateException("分期任务不存在")
            account = c.getString(0)
        }
        val balance = accountBalance(db, account)
        val hash = fingerprint(db, account)
        db.rawQuery("SELECT p.*,CASE WHEN a.plan_id IS NOT NULL AND a.restored_at=0 THEN 1 ELSE 0 END AS archived FROM credit_installment_plans p LEFT JOIN credit_installment_archives a ON a.plan_id=p.id WHERE p.id=?", arrayOf(id)).use { c ->
            c.moveToFirst()
            return Plan(c, hash, balance)
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun list(db: SQLiteDatabase, account: String): List<Plan> {
        ensure(db)
        val ids = ArrayList<String>()
        db.rawQuery("SELECT p.id FROM credit_installment_plans p WHERE account_id=? AND NOT EXISTS(SELECT 1 FROM credit_installment_archives a WHERE a.plan_id=p.id AND a.restored_at=0) ORDER BY ended,created_at DESC", arrayOf(account)).use { c ->
            while (c.moveToNext()) ids.add(c.getString(0))
        }
        val plans = ArrayList<Plan>()
        for (id in ids) plans.add(read(db, id))
        return plans
    }

    @JvmStatic
    fun periods(db: SQLiteDatabase, id: String): List<Item> {
        ensure(db)
        val items = ArrayList<Item>()
        db.rawQuery("SELECT * FROM credit_installment_periods WHERE plan_id=? ORDER BY period_index", arrayOf(id)).use { c ->
            while (c.moveToNext()) items.add(Item(c))
        }
        return items
    }

    @JvmStatic
    fun pendingReserved(db: SQLiteDatabase, account: String): BigDecimal {
        ensure(db)
        var result = BigDecimal.ZERO
        db.rawQuery("SELECT p.definition,x.principal,x.fee FROM credit_installment_plans p JOIN credit_installment_periods x ON p.id=x.plan_id WHERE p.account_id=? AND x.status='pending' AND NOT EXISTS(SELECT 1 FROM credit_installment_archives a WHERE a.plan_id=p.id AND a.restored_at=0)", arrayOf(account)).use { c ->
            while (c.moveToNext()) {
                try {
                    val definition = JSONObject(c.getString(0))
                    if (definition.getBoolean("includePrincipal")) result = result.add(MoneyValues.parse(c.getString(1), false))
                    if (definition.getBoolean("includeFee")) result = result.add(MoneyValues.parse(c.getString(2), false))
                } catch (e: JSONException) {
                    throw IllegalStateException("分期占额数据无效", e)
                }
            }
        }
        return result
    }

    @Throws(Exception::class)
    private fun ready(db: SQLiteDatabase, account: String): CreditLedgerView.State {
        val state = CreditLedgerView.load(db, account)
        if (state.result == null || state.pending.isNotEmpty()) {
            throw IllegalStateException("信用账期尚待核对，请先处理后创建或执行分期")
        }
        return state
    }

    @JvmStatic
    fun afterCommit(context: Context) {
        try { RecurringRunner.schedule(context) } catch (_: RuntimeException) {}
        try { CreditDueReminders.requestCheck(context) } catch (_: RuntimeException) {}
        try { LedgerWidgets.refreshAll(context) } catch (_: RuntimeException) {}
    }

    @JvmStatic
    fun billId(plan: String, period: Int, role: String): String {
        return UUID.nameUUIDFromBytes("credit-installment:$plan:$period:$role".toByteArray(StandardCharsets.UTF_8)).toString()
    }

    @Throws(Exception::class)
    private fun insert(db: SQLiteDatabase, plan: Plan, period: Int, role: String, amount: BigDecimal, at: Long): Map<String, BigDecimal> {
        if (amount.signum() == 0) return emptyMap()
        val bill = JSONObject()
        val id = billId(plan.id, period, role)
        bill.put("billId", id)
        bill.put("transactionTime", at)
        bill.put("transactionType", if (role == "adjustment") "income" else "expenses")
        bill.put("amount", amount.toPlainString())
        bill.put("category", if (role == "fee" || role == "settlement_fee") plan.feeCategory else plan.category)
        val suffix = when {
            role == "adjustment" -> " · 账单分期抵扣"
            role == "fee" || role == "settlement_fee" -> " · 分期手续费/结清费用"
            else -> " · 分期本金"
        }
        bill.put("merchant_name", plan.name + suffix)
        bill.put("remarks", plan.remarks)
        bill.put("accountId", plan.account)
        bill.put("accountPostingVersion", 1)
        bill.put("currency", "CNY")
        bill.put("type", "credit_installment")
        bill.put("creditInstallmentId", plan.id)
        bill.put("creditInstallmentPeriod", period)
        bill.put("creditInstallmentRole", role)
        bill.put("creditInstallmentKind", plan.kind)
        if (role == "adjustment") bill.put("creditTargetBucket", plan.sourceBucket)
        Ledger.validateBill(bill)
        val row = ContentValues().apply {
            put("id", id)
            put("transaction_time", at)
            put("raw", bill.toString())
        }
        db.insertOrThrow("bills", null, row)
        return AccountPosting.applyChange(db, null, bill)
    }

    @Throws(Exception::class)
    private fun post(db: SQLiteDatabase, plan: Plan, item: Item, at: Long) {
        if (item.status != "pending") throw IllegalStateException("该期已执行或已跳过")
        insert(db, plan, item.index, "principal", item.principal, at)
        insert(db, plan, item.index, "fee", item.fee, at)
        val update = ContentValues().apply {
            put("status", "posted")
            put("principal_bill_id", if (item.principal.signum() > 0) billId(plan.id, item.index, "principal") else "")
            put("fee_bill_id", if (item.fee.signum() > 0) billId(plan.id, item.index, "fee") else "")
            put("posted_at", System.currentTimeMillis())
        }
        if (db.update("credit_installment_periods", update, "plan_id=? AND period_index=? AND status='pending'", arrayOf(plan.id, item.index.toString())) != 1) {
            throw IllegalStateException("分期期次已变化")
        }
    }

    private fun finish(db: SQLiteDatabase, plan: Plan) {
        val ended: Boolean
        db.rawQuery("SELECT 1 FROM credit_installment_periods WHERE plan_id=? AND status='pending' LIMIT 1", arrayOf(plan.id)).use { c ->
            ended = !c.moveToFirst()
        }
        val update = ContentValues().apply {
            put("revision", plan.revision + 1)
            put("ended", if (ended) 1 else 0)
            put("last_error", "")
        }
        if (db.update("credit_installment_plans", update, "id=? AND revision=?", arrayOf(plan.id, plan.revision.toString())) != 1) {
            throw IllegalStateException("分期任务已变化")
        }
    }

    @Throws(Exception::class)
    private fun checkAfter(db: SQLiteDatabase, account: String, reason: String?, preview: Boolean): List<String> {
        val state = CreditLedgerView.load(db, account)
        val corrections = ArrayList<String>()
        if (state.result == null || state.pending.size != state.closingChanges.size) {
            throw IllegalStateException("分期后信用余额或历史记录无法核对：" + state.pending.joinToString("；"))
        }
        for (change in state.closingChanges) corrections.add("${change.statementDate}：¥${change.oldIssued} → ¥${change.newIssued}")
        if (corrections.isNotEmpty() && !preview) {
            if (reason == null || reason.trim().isEmpty()) throw IllegalArgumentException("涉及已出账周期，请先预览并填写历史更正原因")
            CreditClosings.accept(db, account, state.closingChanges, reason.trim())
        }
        return corrections
    }

    @JvmStatic
    @Throws(Exception::class)
    fun create(
        context: Context, account: String, name: String, kind: String, total: BigDecimal, fee: BigDecimal,
        count: Int, already: Int, firstTime: Long, zone: String, feeMode: String, remainder: String,
        includePrincipal: Boolean, includeFee: Boolean, category: String, feeCategory: String,
        remarks: String, sourceBucket: String, automatic: Boolean, overrides: Map<Int, CreditInstallmentMath.Amounts>?,
        correctionReason: String?, reviewToken: String?
    ): String {
        return createInternal(
            context, account, name, kind, total, fee, count, already, firstTime, zone, feeMode, remainder,
            includePrincipal, includeFee, category, feeCategory, remarks, sourceBucket, automatic, overrides,
            correctionReason, sourceFingerprint(reviewToken), reviewToken, false, ""
        ).id!!
    }

    @JvmStatic
    @Throws(Exception::class)
    fun previewFinancial(
        context: Context, account: String, name: String, kind: String, total: BigDecimal, fee: BigDecimal,
        count: Int, already: Int, firstTime: Long, zone: String, feeMode: String, remainder: String,
        includePrincipal: Boolean, includeFee: Boolean, category: String, feeCategory: String,
        remarks: String, sourceBucket: String, automatic: Boolean, overrides: Map<Int, CreditInstallmentMath.Amounts>?,
        expectedFingerprint: String?
    ): FinancialPreview {
        return createInternal(
            context, account, name, kind, total, fee, count, already, firstTime, zone, feeMode, remainder,
            includePrincipal, includeFee, category, feeCategory, remarks, sourceBucket, automatic, overrides,
            "", expectedFingerprint, "", true, ""
        ).preview!!
    }

    @JvmStatic
    @Throws(Exception::class)
    fun createFromBill(
        context: Context, account: String, name: String, kind: String, total: BigDecimal, fee: BigDecimal,
        count: Int, already: Int, firstTime: Long, zone: String, feeMode: String, remainder: String,
        includePrincipal: Boolean, includeFee: Boolean, category: String, feeCategory: String,
        remarks: String, sourceBucket: String, automatic: Boolean, overrides: Map<Int, CreditInstallmentMath.Amounts>?,
        correctionReason: String?, reviewToken: String?, sourceBillId: String?
    ): String {
        if (sourceBillId == null || sourceBillId.trim().isEmpty()) throw IllegalArgumentException("转换必须指定原消费记录")
        return createInternal(
            context, account, name, kind, total, fee, count, already, firstTime, zone, feeMode, remainder,
            includePrincipal, includeFee, category, feeCategory, remarks, sourceBucket, automatic, overrides,
            correctionReason, sourceFingerprint(reviewToken), reviewToken, false, sourceBillId
        ).id!!
    }

    @JvmStatic
    @Throws(Exception::class)
    fun previewConversion(
        context: Context, account: String, name: String, kind: String, total: BigDecimal, fee: BigDecimal,
        count: Int, already: Int, firstTime: Long, zone: String, feeMode: String, remainder: String,
        includePrincipal: Boolean, includeFee: Boolean, category: String, feeCategory: String,
        remarks: String, sourceBucket: String, automatic: Boolean, overrides: Map<Int, CreditInstallmentMath.Amounts>?,
        expectedFingerprint: String?, sourceBillId: String?
    ): FinancialPreview {
        if (sourceBillId == null || sourceBillId.trim().isEmpty()) throw IllegalArgumentException("转换必须指定原消费记录")
        return createInternal(
            context, account, name, kind, total, fee, count, already, firstTime, zone, feeMode, remainder,
            includePrincipal, includeFee, category, feeCategory, remarks, sourceBucket, automatic, overrides,
            "", expectedFingerprint, "", true, sourceBillId
        ).preview!!
    }

    private fun sourceFingerprint(token: String?): String {
        if (token == null || !token.matches(Regex("[0-9a-f]{64}:[0-9a-f]{64}"))) {
            throw IllegalArgumentException("请先重新预览分期影响")
        }
        return token.substring(0, 64)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun reviewToken(
        source: String, definition: JSONObject, automatic: Boolean,
        periods: List<CreditInstallmentMath.Period>, now: Long, policyZone: String,
        before: BigDecimal, after: BigDecimal, reserved: BigDecimal, corrections: List<String>
    ): String {
        val hash = MessageDigest.getInstance("SHA-256")
        fun add(value: String) {
            val data = value.toByteArray(StandardCharsets.UTF_8)
            hash.update("${data.size}:".toByteArray(StandardCharsets.UTF_8))
            hash.update(data)
        }
        add(source)
        val keys = TreeSet<String>()
        val iterator = definition.keys()
        while (iterator.hasNext()) keys.add(iterator.next())
        for (key in keys) {
            add(key)
            add(definition.get(key).toString())
        }
        add(automatic.toString())
        for (period in periods) {
            add("${period.index}:${period.dueAt}:${period.principal.toPlainString()}:${period.fee.toPlainString()}:${period.skipped}:${!period.skipped && period.dueAt <= now}")
        }
        add(Instant.ofEpochMilli(now).atZone(ZoneId.of(policyZone)).toLocalDate().toString())
        add(before.setScale(2).toPlainString())
        add(after.setScale(2).toPlainString())
        add(reserved.setScale(2).toPlainString())
        for (correction in corrections) add(correction)
        val digest = StringBuilder()
        for (value in hash.digest()) digest.append(String.format(Locale.ROOT, "%02x", value.toInt() and 255))
        return "$source:$digest"
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun conversion(db: SQLiteDatabase, plan: String): JSONObject? {
        ensure(db)
        db.rawQuery("SELECT original_bill_id,original_raw,converted_at FROM credit_installment_sources WHERE plan_id=?", arrayOf(plan)).use { c ->
            if (!c.moveToFirst()) return null
            return JSONObject().put("original_bill_id", c.getString(0)).put("original_raw", c.getString(1)).put("converted_at", c.getLong(2))
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun protectConvertedOriginal(db: SQLiteDatabase, bill: String) {
        ensure(db)
        db.rawQuery("SELECT 1 FROM credit_installment_sources s LEFT JOIN credit_installment_archives a ON a.plan_id=s.plan_id WHERE s.original_bill_id=? AND (a.plan_id IS NULL OR a.restored_at>0)", arrayOf(bill)).use { c ->
            if (c.moveToFirst()) throw IllegalStateException("原全额消费已转换为分期，目前不能单独恢复或删除，以免重复记账")
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun conversionSource(db: SQLiteDatabase, account: String, id: String?): JSONObject {
        return conversionForRestore(db, account, id, "")
    }

    @JvmStatic
    @Throws(Exception::class)
    fun conversionForRestore(db: SQLiteDatabase, account: String, id: String?, ownerPlan: String): JSONObject {
        ensure(db)
        CreditOpening.ensure(db)
        BillRecycleBin.ensure(db)
        accountBalance(db, account)
        if (id == null || id.trim().isEmpty()) throw IllegalArgumentException("原消费标识无效")
        val bill: JSONObject
        db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) throw IllegalStateException("原消费已不存在或已转换")
            bill = JSONObject(c.getString(0))
        }
        Ledger.validateBill(bill)
        if (id != bill.getString("billId") || account != bill.optString("accountId") ||
            bill.optInt("accountPostingVersion", -1) != 1 || "expenses" != bill.optString("transactionType") ||
            !BudgetStore.isCny(bill) || BillAccounting.refund(bill) || MoneyValues.parse(bill.getString("amount"), false).signum() <= 0
        ) {
            throw IllegalArgumentException("仅能转换明确关联本人民币信用账户的原始正金额支出")
        }
        for (key in arrayOf("creditInstallmentId", "installmentPlanId", "recurringTaskId", "recurringId")) {
            if (bill.optString(key, "").isNotEmpty()) throw IllegalArgumentException("周期或分期生成明细不能再次转换")
        }
        db.rawQuery("SELECT anchor_at,bills_snapshot FROM credit_opening_anchors WHERE account_id=?", arrayOf(account)).use { c ->
            if (!c.moveToFirst()) throw IllegalStateException("请先确认信用期初")
            if (bill.getLong("transactionTime") <= c.getLong(0) || bill.getLong("transactionTime") > System.currentTimeMillis()) {
                throw IllegalArgumentException("期初以前或未来的消费目前不能直接转换；本次未更改记录")
            }
            val snapshot = JSONArray(c.getString(1))
            for (i in 0 until snapshot.length()) {
                if (id == snapshot.getJSONObject(i).getString("bill_id")) {
                    throw IllegalArgumentException("原消费已计入信用期初，目前不能直接转换；本次未更改记录")
                }
            }
        }
        val links = bill.optJSONArray("linkedBills")
        if (links != null && links.length() > 0) throw IllegalArgumentException("请先解除原消费关联")
        for (table in arrayOf("bills", "recycled_bills")) {
            db.rawQuery("SELECT raw FROM $table", null).use { c ->
                while (c.moveToNext()) {
                    val other = JSONObject(c.getString(0))
                    if (id == other.optString("refundOf")) throw IllegalArgumentException("原消费存在退款记录（含回收站），不能重复转换")
                    val peers = other.optJSONArray("linkedBills")
                    if (peers != null) {
                        for (i in 0 until peers.length()) {
                            if (id == peers.optString(i)) throw IllegalArgumentException("请先解除原消费关联")
                        }
                    }
                }
            }
        }
        protectConvertedOriginal(db, id)
        db.rawQuery("SELECT plan_id FROM credit_installment_sources WHERE original_bill_id=?", arrayOf(id)).use { owner ->
            if (owner.moveToFirst() && owner.getString(0) != ownerPlan) {
                throw IllegalStateException("原消费仍有历史转换组，请先在分期组回收站处理旧组后再转换")
            }
        }
        return bill
    }

    @JvmStatic
    @Throws(Exception::class)
    fun jsonEqual(a: Any?, b: Any?): Boolean {
        if (a == null || a === JSONObject.NULL) return b == null || b === JSONObject.NULL
        if (b == null || b === JSONObject.NULL) return false
        if (a is JSONObject && b is JSONObject) {
            if (a.length() != b.length()) return false
            val keys = a.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                if (!b.has(key) || !jsonEqual(a.get(key), b.get(key))) return false
            }
            return true
        }
        if (a is JSONArray && b is JSONArray) {
            if (a.length() != b.length()) return false
            for (i in 0 until a.length()) if (!jsonEqual(a.get(i), b.get(i))) return false
            return true
        }
        if (a is Number && b is Number) return BigDecimal(a.toString()).compareTo(BigDecimal(b.toString())) == 0
        return a == b
    }

    @Throws(Exception::class)
    private fun archiveConversionSource(db: SQLiteDatabase, plan: String, original: JSONObject, at: Long) {
        val id = original.getString("billId")
        val raw: String
        db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) throw IllegalStateException("原消费已不存在")
            raw = c.getString(0)
        }
        if (!jsonEqual(JSONObject(raw), original)) throw IllegalStateException("原消费已变化，请重新核对")
        val relation = ContentValues().apply {
            put("plan_id", plan)
            put("original_bill_id", id)
            put("original_raw", raw)
            put("converted_at", at)
        }
        db.insertOrThrow("credit_installment_sources", null, relation)
        val trash = ContentValues().apply {
            put("id", id)
            put("transaction_time", original.getLong("transactionTime"))
            put("raw", raw)
            put("deleted_at", at)
        }
        db.insertOrThrow("recycled_bills", null, trash)
        if (db.delete("bills", "id=? AND raw=?", arrayOf(id, raw)) != 1) throw IllegalStateException("原消费已变化，请重新核对")
        AccountPosting.applyChange(db, original, null)
    }

    private class Created {
        var id: String? = null
        var preview: FinancialPreview? = null
    }

    @Throws(Exception::class)
    private fun createInternal(
        context: Context, account: String, name: String?, kind: String, total: BigDecimal, fee: BigDecimal,
        count: Int, already: Int, firstTime: Long, zone: String, feeMode: String, remainder: String,
        includePrincipal: Boolean, includeFee: Boolean, category: String, feeCategory: String,
        remarks: String, sourceBucket: String, automatic: Boolean, overrides: Map<Int, CreditInstallmentMath.Amounts>?,
        reason: String?, expectedFingerprint: String?, reviewedToken: String?, preview: Boolean, sourceBillId: String?
    ): Created {
        if (name == null || name.trim().isEmpty() || name.length > 120 || remarks.length > 500 ||
            !listOf("consume", "statement").contains(kind) || (kind == "statement" && already != 0)
        ) {
            throw IllegalArgumentException("分期名称、类型或已执行期数无效")
        }
        val schedule = CreditInstallmentMath.override(
            CreditInstallmentMath.preview(total, fee, count, already, firstTime, zone, feeMode, remainder),
            overrides ?: emptyMap(), total, fee
        )
        val created = Created()
        val planId = UUID.randomUUID().toString()
        created.id = planId
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            BillRecycleBin.ensure(db)
            db.beginTransaction()
            try {
                if (expectedFingerprint == null || expectedFingerprint != fingerprint(db, account)) {
                    throw IllegalStateException("账户或分期记录已变化，请重新预览")
                }
                val before = ready(db, account)
                var original: JSONObject? = null
                if (!sourceBillId.isNullOrEmpty()) {
                    if (kind != "consume" || already != 0) {
                        throw IllegalArgumentException("转换全额消费时必须完整分摊，不能跳过已执行期")
                    }
                    original = conversionSource(db, account, sourceBillId)
                    if (BigDecimal(original.getString("amount")).compareTo(total) != 0) {
                        throw IllegalArgumentException("转换本金必须等于原全额消费")
                    }
                }
                val anchor = before.policy!!.getLong("anchor_at")
                val now = System.currentTimeMillis()
                for (period in schedule) {
                    if (!period.skipped && period.dueAt <= anchor) {
                        throw IllegalArgumentException("未跳过的分期日期必须晚于信用期初，已记历史请填写已执行期数")
                    }
                }
                if (kind == "statement") {
                    var found = false
                    for (bucket in before.result!!.buckets) {
                        if (bucket.id == sourceBucket && bucket.closed && bucket.remaining >= total) found = true
                    }
                    if (!found) throw IllegalArgumentException("所选已出账欠款不足或账期已变化")
                }
                val definition = JSONObject()
                    .put("name", name.trim())
                    .put("kind", kind)
                    .put("total", MoneyValues.parse(total.toPlainString(), false).setScale(2).toPlainString())
                    .put("fee", MoneyValues.parse(fee.toPlainString(), false).setScale(2).toPlainString())
                    .put("count", count)
                    .put("already", already)
                    .put("firstTime", firstTime)
                    .put("zone", zone)
                    .put("feeMode", feeMode)
                    .put("remainder", remainder)
                    .put("includePrincipal", includePrincipal)
                    .put("includeFee", includeFee)
                    .put("category", category.ifEmpty { "other" })
                    .put("feeCategory", feeCategory.ifEmpty { "other" })
                    .put("remarks", remarks)
                    .put("sourceBucket", if (kind == "statement") sourceBucket else "")
                    .put("sourceBillId", sourceBillId ?: "")
                val planRow = ContentValues().apply {
                    put("id", planId)
                    put("account_id", account)
                    put("definition", definition.toString())
                    put("automatic", if (automatic) 1 else 0)
                    put("created_at", now)
                }
                db.insertOrThrow("credit_installment_plans", null, planRow)
                if (original != null) archiveConversionSource(db, planId, original, now)
                for (period in schedule) {
                    val row = ContentValues().apply {
                        put("plan_id", planId)
                        put("period_index", period.index)
                        put("due_at", period.dueAt)
                        put("principal", period.principal.toPlainString())
                        put("fee", period.fee.toPlainString())
                        put("status", if (period.skipped) "skipped" else "pending")
                    }
                    db.insertOrThrow("credit_installment_periods", null, row)
                }
                val plan = read(db, planId)
                if (kind == "statement") insert(db, plan, 0, "adjustment", total, now)
                for (item in periods(db, planId)) {
                    if (item.status == "pending" && item.dueAt <= now) post(db, plan, item, item.dueAt)
                }
                finish(db, plan)
                val corrections = checkAfter(db, account, reason, preview)
                val after = BigDecimal(accountBalance(db, account))
                val reserved = pendingReserved(db, account)
                val token = reviewToken(
                    expectedFingerprint, definition, automatic, schedule, now,
                    before.policy!!.getString("zone"), before.actualBalance!!, after, reserved, corrections
                )
                var generated = 0
                for (period in schedule) if (!period.skipped && period.dueAt <= now) generated++
                created.preview = FinancialPreview(before.actualBalance!!, after, reserved, corrections, token, generated)
                if (!preview) {
                    if (token != reviewedToken) throw IllegalStateException("账户、到期期次或预览影响已变化，请重新预览")
                    db.setTransactionSuccessful()
                }
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        if (!preview) afterCommit(context)
        return created
    }

    class SettlementPreview(view: FinancialPreview, quote: InstallmentSettlementMath.Quote) {
        @JvmField val financial: FinancialPreview = view
        @JvmField val principal: BigDecimal = quote.principal
        @JvmField val contractFee: BigDecimal = quote.contractFee
        @JvmField val chargedFee: BigDecimal = quote.chargedFee
        @JvmField val waivedFee: BigDecimal = quote.waivedFee
        @JvmField val extraFee: BigDecimal = quote.extraFee
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun settlement(db: SQLiteDatabase, id: String): JSONObject? {
        ensure(db)
        db.rawQuery("SELECT * FROM credit_installment_settlements WHERE plan_id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) return null
            val out = JSONObject()
            for (i in 0 until c.columnCount) {
                if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) out.put(c.getColumnName(i), c.getLong(i))
                else out.put(c.getColumnName(i), c.getString(i))
            }
            return out
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun previewSettlement(context: Context, expected: Plan, chargedRemainingFee: BigDecimal, extraFee: BigDecimal): SettlementPreview {
        return settleInternal(context, expected, chargedRemainingFee, extraFee, "", "", true)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun settle(context: Context, expected: Plan, chargedRemainingFee: BigDecimal, extraFee: BigDecimal, reason: String?, reviewToken: String?) {
        settleInternal(context, expected, chargedRemainingFee, extraFee, reason, reviewToken, false)
    }

    @Throws(Exception::class)
    private fun settleInternal(
        context: Context, expected: Plan, chargedRemainingFee: BigDecimal, extraFee: BigDecimal,
        reason: String?, reviewedToken: String?, preview: Boolean
    ): SettlementPreview {
        val outcome: SettlementPreview
        if (!preview && (reason == null || reason.trim().isEmpty() || reason.trim().length > 300)) {
            throw IllegalArgumentException("请填写1–300字的结清原因")
        }
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                val current = read(db, expected.id)
                if (current.revision != expected.revision || current.reviewedFingerprint != expected.reviewedFingerprint ||
                    current.ended || current.archived || settlement(db, current.id) != null
                ) {
                    throw IllegalStateException("分期或账户状态已变化，请重新预览")
                }
                val before = ready(db, current.account)
                val items = periods(db, current.id)
                val schedule = ArrayList<CreditInstallmentMath.Period>()
                val executed = HashSet<Int>()
                for (item in items) {
                    schedule.add(CreditInstallmentMath.Period(item.index, item.dueAt, item.principal, item.fee, item.status == "skipped"))
                    if (item.status == "posted" || item.status == "settled") executed.add(item.index)
                }
                val quote = InstallmentSettlementMath.quote(schedule, executed, chargedRemainingFee, extraFee)
                val now = System.currentTimeMillis()
                val audit = ContentValues().apply {
                    put("plan_id", current.id)
                    put("settled_at", now)
                    put("principal", quote.principal.toPlainString())
                    put("contract_fee", quote.contractFee.toPlainString())
                    put("charged_fee", quote.chargedFee.toPlainString())
                    put("waived_fee", quote.waivedFee.toPlainString())
                    put("extra_fee", quote.extraFee.toPlainString())
                    put("principal_bill_id", if (quote.principal.signum() > 0) billId(current.id, 0, "settlement_principal") else "")
                    put("fee_bill_id", if (quote.chargedFee.add(quote.extraFee).signum() > 0) billId(current.id, 0, "settlement_fee") else "")
                    put("reason", if (preview) "结清影响试算" else reason!!.trim())
                    put("source_fingerprint", current.reviewedFingerprint)
                }
                db.insertOrThrow("credit_installment_settlements", null, audit)
                insert(db, current, 0, "settlement_principal", quote.principal, now)
                insert(db, current, 0, "settlement_fee", quote.chargedFee.add(quote.extraFee), now)
                for (item in items) {
                    if (item.status == "pending") {
                        val row = ContentValues().apply {
                            put("status", "settled")
                            put("posted_at", now)
                        }
                        if (db.update("credit_installment_periods", row, "plan_id=? AND period_index=? AND status='pending'", arrayOf(current.id, item.index.toString())) != 1) {
                            throw IllegalStateException("分期期次已变化")
                        }
                    }
                }
                finish(db, current)
                val flags = ContentValues().apply {
                    put("automatic", 0)
                    put("paused", 0)
                }
                db.update("credit_installment_plans", flags, "id=? AND revision=?", arrayOf(current.id, (current.revision + 1).toString()))
                validateSettlement(db, read(db, current.id), periods(db, current.id))
                val corrections = checkAfter(db, current.account, reason, preview)
                val after = BigDecimal(accountBalance(db, current.account))
                val reserved = pendingReserved(db, current.account)
                val facts = JSONObject()
                    .put("operation", "settlement")
                    .put("plan", current.id)
                    .put("revision", current.revision)
                    .put("charged_fee", quote.chargedFee.toPlainString())
                    .put("extra_fee", quote.extraFee.toPlainString())
                    .put("principal", quote.principal.toPlainString())
                    .put("waived_fee", quote.waivedFee.toPlainString())
                val token = reviewToken(
                    current.reviewedFingerprint, facts, false, schedule, now,
                    before.policy!!.getString("zone"), before.actualBalance!!, after, reserved, corrections
                )
                outcome = SettlementPreview(FinancialPreview(before.actualBalance!!, after, reserved, corrections, token, 1), quote)
                if (!preview) {
                    if (token != reviewedToken) throw IllegalStateException("结清预览已变化，请重新核对")
                    db.setTransactionSuccessful()
                }
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        if (!preview) afterCommit(context)
        return outcome
    }

    @JvmStatic
    @Throws(Exception::class)
    fun setFlags(context: Context, expected: Plan, paused: Boolean, automatic: Boolean) {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                val current = read(db, expected.id)
                if (current.revision != expected.revision || current.ended || current.archived) {
                    throw IllegalStateException("分期任务已变化或结束")
                }
                if (!paused) ready(db, current.account)
                val update = ContentValues().apply {
                    put("paused", if (paused) 1 else 0)
                    put("automatic", if (automatic) 1 else 0)
                    put("revision", current.revision + 1)
                    put("last_error", "")
                }
                db.update("credit_installment_plans", update, "id=? AND revision=?", arrayOf(current.id, current.revision.toString()))
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        RecurringRunner.schedule(context)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun execute(context: Context, expected: Plan, index: Int, early: Boolean, correctionReason: String?) {
        executeInternal(context, expected, index, early, correctionReason, true)
    }

    @Throws(Exception::class)
    private fun executeInternal(context: Context, expected: Plan, index: Int, early: Boolean, reason: String?, reschedule: Boolean) {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                val current = read(db, expected.id)
                if (current.revision != expected.revision || current.reviewedFingerprint != expected.reviewedFingerprint ||
                    current.paused || current.ended || current.archived
                ) {
                    throw IllegalStateException("分期状态或账户已变化，请重新打开")
                }
                ready(db, current.account)
                var selected: Item? = null
                for (item in periods(db, current.id)) {
                    if (item.status == "pending") {
                        selected = item
                        break
                    }
                }
                if (selected == null || selected.index != index) throw IllegalArgumentException("只能执行最早未入账期")
                val now = System.currentTimeMillis()
                if (!early && selected.dueAt > now) throw IllegalArgumentException("尚未到入账日期")
                post(db, current, selected, if (selected.dueAt > now) now else selected.dueAt)
                finish(db, current)
                checkAfter(db, current.account, reason, false)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        if (reschedule) afterCommit(context)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun nextDue(db: SQLiteDatabase): Long {
        ensure(db)
        var next = Long.MAX_VALUE
        db.rawQuery("SELECT p.last_error,x.due_at FROM credit_installment_plans p JOIN credit_installment_periods x ON x.plan_id=p.id WHERE p.automatic=1 AND p.paused=0 AND p.ended=0 AND x.status='pending' AND NOT EXISTS(SELECT 1 FROM credit_installment_archives a WHERE a.plan_id=p.id AND a.restored_at=0)", null).use { c ->
            while (c.moveToNext()) {
                var due = c.getLong(1)
                if (c.getString(0).isNotEmpty() && due < System.currentTimeMillis()) due = System.currentTimeMillis() + 6 * 60 * 60 * 1000L
                next = minOf(next, due)
            }
        }
        return next
    }

    @JvmStatic
    fun processDue(context: Context): Int {
        var posted = 0
        val began = SystemClock.elapsedRealtime()
        val ids = ArrayList<String>()
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.rawQuery("SELECT p.id FROM credit_installment_plans p WHERE automatic=1 AND paused=0 AND ended=0 AND NOT EXISTS(SELECT 1 FROM credit_installment_archives a WHERE a.plan_id=p.id AND a.restored_at=0)", null).use { c ->
                while (c.moveToNext()) ids.add(c.getString(0))
            }
        } finally {
            ledger.close()
        }
        for (id in ids) {
            while (posted < 100 && SystemClock.elapsedRealtime() - began < 5000) {
                var plan: Plan? = null
                try {
                    val readLedger = Ledger(context)
                    try {
                        plan = read(readLedger.writableDatabase, id)
                        if (!plan.automatic || plan.paused || plan.ended || plan.archived) break
                        var item: Item? = null
                        for (candidate in periods(readLedger.writableDatabase, id)) {
                            if (candidate.status == "pending") {
                                item = candidate
                                break
                            }
                        }
                        if (item == null || item.dueAt > System.currentTimeMillis()) break
                        executeInternal(context, plan, item.index, false, "自动补记已确认分期计划 ${plan.id} 第${item.index}期（后台执行延迟）", false)
                        posted++
                    } finally {
                        readLedger.close()
                    }
                } catch (error: Exception) {
                    if (plan != null) {
                        val errLedger = Ledger(context)
                        try {
                            val v = ContentValues().apply {
                                put("last_error", error.message ?: "执行未完成，请核对")
                            }
                            errLedger.writableDatabase.update("credit_installment_plans", v, "id=? AND revision=?", arrayOf(id, plan.revision.toString()))
                        } catch (_: Exception) {
                        } finally {
                            errLedger.close()
                        }
                    }
                    break
                }
            }
        }
        return posted
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun validateManagedBill(db: SQLiteDatabase, bill: JSONObject) {
        val id = bill.optString("creditInstallmentId", "")
        if (id.isEmpty()) return
        try {
            ensure(db)
            val account: String
            val definition: JSONObject
            val created: Long
            db.rawQuery("SELECT account_id,definition,created_at FROM credit_installment_plans WHERE id=?", arrayOf(id)).use { c ->
                if (!c.moveToFirst()) throw IllegalArgumentException("分期任务缺失")
                account = c.getString(0)
                definition = JSONObject(c.getString(1))
                created = c.getLong(2)
            }
            val kind = definition.getString("kind")
            val role = bill.getString("creditInstallmentRole")
            val index = bill.getInt("creditInstallmentPeriod")
            if (billId(id, index, role) != bill.getString("billId") || account != bill.optString("accountId") ||
                bill.optInt("accountPostingVersion", -1) != 1 || "CNY" != bill.optString("currency") ||
                kind != bill.optString("creditInstallmentKind") || BillAccounting.refund(bill)
            ) {
                throw IllegalArgumentException("分期明细标识、账户或类型无效")
            }
            val policy = CreditPolicy.read(db, account)
            if (policy == null || bill.getLong("transactionTime") <= policy.getLong("anchor_at")) {
                throw IllegalArgumentException("分期明细必须晚于信用期初")
            }
            val amount = MoneyValues.parse(bill.getString("amount"), false)
            if (amount.signum() <= 0) throw IllegalArgumentException("分期明细金额须大于零")
            if (role == "adjustment") {
                if (kind != "statement" || index != 0 || "income" != bill.getString("transactionType") ||
                    amount.compareTo(BigDecimal(definition.getString("total"))) != 0 ||
                    definition.getString("sourceBucket") != bill.optString("creditTargetBucket") ||
                    bill.getLong("transactionTime") != created
                ) {
                    throw IllegalArgumentException("账单分期抵扣不匹配")
                }
            } else if (role == "settlement_principal" || role == "settlement_fee") {
                val audit = settlement(db, id)
                if (audit == null || index != 0 || "expenses" != bill.getString("transactionType") ||
                    bill.getLong("transactionTime") != audit.getLong("settled_at")
                ) {
                    throw IllegalArgumentException("提前结清审计记录不匹配")
                }
                val expected = if (role == "settlement_principal") audit.getString("principal_bill_id") else audit.getString("fee_bill_id")
                val expectedAmount = if (role == "settlement_principal") {
                    BigDecimal(audit.getString("principal"))
                } else {
                    BigDecimal(audit.getString("charged_fee")).add(BigDecimal(audit.getString("extra_fee")))
                }
                if (bill.getString("billId") != expected || amount.compareTo(expectedAmount) != 0) {
                    throw IllegalArgumentException("提前结清明细金额不匹配")
                }
            } else {
                if (!listOf("principal", "fee").contains(role) || "expenses" != bill.getString("transactionType")) {
                    throw IllegalArgumentException("分期本金或手续费类型无效")
                }
                db.rawQuery("SELECT * FROM credit_installment_periods WHERE plan_id=? AND period_index=?", arrayOf(id, index.toString())).use { c ->
                    if (!c.moveToFirst()) throw IllegalArgumentException("分期期次缺失")
                    val item = Item(c)
                    val expected = if (role == "principal") item.principalBillId else item.feeBillId
                    val expectedAmount = if (role == "principal") item.principal else item.fee
                    val posted = c.getLong(c.getColumnIndexOrThrow("posted_at"))
                    val at = bill.getLong("transactionTime")
                    if (item.status != "posted" || bill.getString("billId") != expected || amount.compareTo(expectedAmount) != 0 ||
                        at <= 0 || at > posted || (item.dueAt <= posted && at != item.dueAt)
                    ) {
                        throw IllegalArgumentException("分期执行记录与账单不一致")
                    }
                }
            }
        } catch (e: JSONException) {
            throw e
        } catch (e: Exception) {
            throw JSONException("分期明细校验失败：${e.message}")
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun validateLinks(db: SQLiteDatabase) {
        try {
            ensure(db)
            val ids = ArrayList<String>()
            db.rawQuery("SELECT id FROM credit_installment_plans", null).use { c ->
                while (c.moveToNext()) ids.add(c.getString(0))
            }
            for (id in ids) {
                val plan = read(db, id)
                val policy = CreditPolicy.read(db, plan.account) ?: throw IllegalArgumentException("分期账户缺少账期规则")
                val anchor = policy.getLong("anchor_at")
                if (plan.createdAt < anchor) throw IllegalArgumentException("分期创建时间不能早于信用期初")
                val base = CreditInstallmentMath.preview(
                    BigDecimal(plan.total), BigDecimal(plan.fee), plan.count, plan.already,
                    plan.firstTime, plan.zone, plan.feeMode, plan.remainder
                )
                val items = periods(db, id)
                if (items.size != plan.count) throw IllegalArgumentException("分期预览期数不完整")
                val overrides = HashMap<Int, CreditInstallmentMath.Amounts>()
                var hasPending = false
                for (i in items.indices) {
                    val item = items[i]
                    if (item.status != "skipped" && item.dueAt <= anchor) throw IllegalArgumentException("未跳过分期的日期不能早于信用期初")
                    if (item.index != i + 1 || item.dueAt != base[i].dueAt ||
                        !listOf("pending", "posted", "skipped", "settled").contains(item.status) ||
                        (item.index <= plan.already) != (item.status == "skipped")
                    ) {
                        throw IllegalArgumentException("分期期号、日期或状态不一致")
                    }
                    overrides[item.index] = CreditInstallmentMath.Amounts(item.principal, item.fee)
                    if (item.status == "pending") {
                        hasPending = true
                    } else if (item.status == "posted" && hasPending) {
                        throw IllegalArgumentException("分期执行顺序不一致")
                    }
                    if (item.status == "posted") {
                        for (role in arrayOf("principal", "fee")) {
                            val amount = if (role == "principal") item.principal else item.fee
                            val actual = if (role == "principal") item.principalBillId else item.feeBillId
                            if (amount.signum() == 0) {
                                if (actual.isNotEmpty()) throw IllegalArgumentException("零金额分期不应生成明细")
                                continue
                            }
                            if (actual != billId(id, item.index, role)) throw IllegalArgumentException("分期账单标识不一致")
                            val tbl = if (plan.archived) "recycled_bills" else "bills"
                            db.rawQuery("SELECT raw FROM $tbl WHERE id=?", arrayOf(actual)).use { c ->
                                if (!c.moveToFirst()) throw IllegalArgumentException("分期执行对应明细缺失")
                                validateManagedBill(db, JSONObject(c.getString(0)))
                            }
                        }
                    } else {
                        if (item.principalBillId.isNotEmpty() || item.feeBillId.isNotEmpty()) {
                            throw IllegalArgumentException("未执行或跳过的分期含账单标识")
                        }
                        db.rawQuery("SELECT posted_at FROM credit_installment_periods WHERE plan_id=? AND period_index=?", arrayOf(id, item.index.toString())).use { stored ->
                            stored.moveToFirst()
                            if (item.status == "settled") {
                                if (stored.getLong(0) <= 0) throw IllegalArgumentException("并入结清的分期缺少结清时刻")
                            } else if (stored.getLong(0) != 0L) {
                                throw IllegalArgumentException("未执行或跳过的分期不应有执行时刻")
                            }
                        }
                    }
                }
                validateSettlement(db, plan, items)
                validateConversion(db, plan)
                CreditInstallmentGroups.validate(db, plan)
                CreditInstallmentMath.override(base, overrides, BigDecimal(plan.total), BigDecimal(plan.fee))
                if (plan.ended == hasPending) throw IllegalArgumentException("分期结束状态不一致")
                if (plan.kind == "statement") {
                    val tbl = if (plan.archived) "recycled_bills" else "bills"
                    db.rawQuery("SELECT raw FROM $tbl WHERE id=?", arrayOf(billId(id, 0, "adjustment"))).use { c ->
                        if (!c.moveToFirst()) throw IllegalArgumentException("账单分期抵扣明细缺失")
                        validateManagedBill(db, JSONObject(c.getString(0)))
                    }
                }
            }
            for (table in arrayOf("bills", "recycled_bills")) {
                db.rawQuery("SELECT raw FROM $table WHERE raw LIKE ?", arrayOf("%creditInstallmentId%")).use { c ->
                    while (c.moveToNext()) {
                        val bill = JSONObject(c.getString(0))
                        if (bill.optString("creditInstallmentId", "").isEmpty()) continue
                        val owner = read(db, bill.optString("creditInstallmentId"))
                        if ((table == "recycled_bills") != owner.archived) throw IllegalArgumentException("分期明细归档状态与整组不一致")
                        validateManagedBill(db, bill)
                    }
                }
            }
        } catch (e: JSONException) {
            throw e
        } catch (e: Exception) {
            throw JSONException("分期关系不完整：${e.message}")
        }
    }

    @Throws(Exception::class)
    private fun validateConversion(db: SQLiteDatabase, plan: Plan) {
        val source = conversion(db, plan.id)
        val definition: JSONObject
        db.rawQuery("SELECT definition FROM credit_installment_plans WHERE id=?", arrayOf(plan.id)).use { c ->
            c.moveToFirst()
            definition = JSONObject(c.getString(0))
        }
        val declared = definition.optString("sourceBillId", "")
        if (source == null) {
            if (declared.isNotEmpty()) throw IllegalArgumentException("分期转换来源缺失")
            return
        }
        val original = JSONObject(source.getString("original_raw"))
        val id = source.getString("original_bill_id")
        val policy = CreditPolicy.read(db, plan.account)
        Ledger.validateBill(original)
        if (plan.kind != "consume" || plan.already != 0 || id != declared || id != original.optString("billId") ||
            plan.account != original.optString("accountId") || original.optInt("accountPostingVersion", -1) != 1 ||
            "expenses" != original.optString("transactionType") || BillAccounting.refund(original) ||
            !BudgetStore.isCny(original) || BigDecimal(original.getString("amount")).compareTo(BigDecimal(plan.total)) != 0 ||
            source.getLong("converted_at") != plan.createdAt || policy == null ||
            original.getLong("transactionTime") <= policy.getLong("anchor_at") || original.getLong("transactionTime") > plan.createdAt
        ) {
            throw IllegalArgumentException("消费转换来源或金额不一致")
        }
        for (key in arrayOf("creditInstallmentId", "installmentPlanId", "recurringTaskId", "recurringId")) {
            if (original.optString(key, "").isNotEmpty()) throw IllegalArgumentException("周期或分期明细不能作为转换来源")
        }
        if (plan.archived) return
        db.rawQuery("SELECT 1 FROM bills WHERE id=?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) throw IllegalArgumentException("原全额消费与分期不能同时生效")
        }
        db.rawQuery("SELECT raw FROM recycled_bills WHERE id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst() || !jsonEqual(JSONObject(c.getString(0)), original)) {
                throw IllegalArgumentException("原消费归档与转换快照不一致")
            }
        }
        val links = original.optJSONArray("linkedBills")
        if (links != null && links.length() > 0) throw IllegalArgumentException("转换原消费不应带未解除关联")
        for (table in arrayOf("bills", "recycled_bills")) {
            db.rawQuery("SELECT raw FROM $table", null).use { c ->
                while (c.moveToNext()) {
                    val other = JSONObject(c.getString(0))
                    if (id == other.optString("refundOf")) throw IllegalArgumentException("转换原消费不应存在退款引用")
                    val peers = other.optJSONArray("linkedBills")
                    if (peers != null) {
                        for (i in 0 until peers.length()) {
                            if (id == peers.optString(i)) throw IllegalArgumentException("转换原消费不应带账单反向关联")
                        }
                    }
                }
            }
        }
    }

    @Throws(Exception::class)
    private fun validateSettlement(db: SQLiteDatabase, plan: Plan, items: List<Item>) {
        val audit = settlement(db, plan.id)
        var sawSettled = false
        var sawPending = false
        var principal = BigDecimal.ZERO
        var fee = BigDecimal.ZERO
        for (item in items) {
            if (item.status == "settled") {
                if (sawPending) throw IllegalArgumentException("结清期次与待执行期次混杂")
                sawSettled = true
                principal = principal.add(item.principal)
                fee = fee.add(item.fee)
                if (audit == null || item.postedAt != audit.getLong("settled_at")) {
                    throw IllegalArgumentException("结清期次与审计日期不一致")
                }
            } else if (sawSettled) {
                throw IllegalArgumentException("结清后不应存在独立执行或待执行期次")
            }
            if (item.status == "pending") sawPending = true
        }
        if (audit == null) {
            if (sawSettled) throw IllegalArgumentException("缺少提前结清审计")
            return
        }
        if (!sawSettled || !plan.ended || sawPending) throw IllegalArgumentException("提前结清与任务状态不一致")
        val recordedPrincipal = MoneyValues.parse(audit.getString("principal"), false)
        val contract = MoneyValues.parse(audit.getString("contract_fee"), false)
        val charged = MoneyValues.parse(audit.getString("charged_fee"), false)
        val waived = MoneyValues.parse(audit.getString("waived_fee"), false)
        val extra = MoneyValues.parse(audit.getString("extra_fee"), false)
        val at = audit.getLong("settled_at")
        if (principal.compareTo(recordedPrincipal) != 0 || fee.compareTo(contract) != 0 ||
            charged.add(waived).compareTo(contract) != 0 || charged > contract ||
            at < plan.createdAt || at > System.currentTimeMillis() + 60000 ||
            !audit.getString("source_fingerprint").matches(Regex("[0-9a-f]{64}")) ||
            audit.getString("reason").trim().isEmpty() || audit.getString("reason").length > 300 ||
            recordedPrincipal.add(charged).add(extra) > BigDecimal("9999999999999.99")
        ) {
            throw IllegalArgumentException("提前结清金额或审计资料不一致")
        }
        for (role in arrayOf("settlement_principal", "settlement_fee")) {
            val amount = if (role == "settlement_principal") recordedPrincipal else charged.add(extra)
            val id = if (role == "settlement_principal") audit.getString("principal_bill_id") else audit.getString("fee_bill_id")
            if (amount.signum() == 0) {
                if (id.isNotEmpty()) throw IllegalArgumentException("零结清金额不应生成明细")
                continue
            }
            if (id != billId(plan.id, 0, role)) throw IllegalArgumentException("结清账单标识无效")
            val tbl = if (plan.archived) "recycled_bills" else "bills"
            db.rawQuery("SELECT raw FROM $tbl WHERE id=?", arrayOf(id)).use { c ->
                if (!c.moveToFirst()) throw IllegalArgumentException("提前结清对应明细缺失")
                validateManagedBill(db, JSONObject(c.getString(0)))
            }
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(db: SQLiteDatabase, root: JSONObject) {
        ensure(db)
        for (table in arrayOf("credit_installment_plans", "credit_installment_periods", "credit_installment_settlements", "credit_installment_sources")) {
            val rows = JSONArray()
            db.rawQuery("SELECT * FROM $table", null).use { c ->
                while (c.moveToNext()) {
                    val row = JSONObject()
                    for (i in 0 until c.columnCount) {
                        if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) row.put(c.getColumnName(i), c.getLong(i))
                        else row.put(c.getColumnName(i), c.getString(i))
                    }
                    rows.put(row)
                }
            }
            root.put(table, rows)
        }
        CreditInstallmentGroups.writeBackup(db, root)
    }

    private fun same(c: Cursor, values: ContentValues, ignored: Set<String>): Boolean {
        for (key in values.keySet()) {
            if (!ignored.contains(key) && c.getString(c.getColumnIndexOrThrow(key)) != values.getAsString(key)) {
                return false
            }
        }
        return true
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun readBackup(db: SQLiteDatabase, root: JSONObject, newAccounts: Set<String>) {
        if (!db.inTransaction()) throw IllegalStateException("分期导入须在事务中")
        try {
            val fresh = HashSet<String>()
            val seen = HashSet<String>()
            for (key in arrayOf("credit_installment_plans", "credit_installment_periods", "credit_installment_settlements", "credit_installment_sources")) {
                if (root.has(key) && root.opt(key) !is JSONArray) throw IllegalArgumentException("分期备份数组格式无效")
            }
            val plans = root.optJSONArray("credit_installment_plans")
            if (plans != null) {
                for (i in 0 until plans.length()) {
                    val row = plans.getJSONObject(i)
                    val id = row.getString("id")
                    val account = row.getString("account_id")
                    if (id.trim().isEmpty() || !seen.add(id)) throw IllegalArgumentException("分期任务标识无效或重复")
                    accountBalance(db, account)
                    val definition = JSONObject(row.getString("definition"))
                    if (!listOf("consume", "statement").contains(definition.getString("kind")) ||
                        definition.getString("name").trim().isEmpty() || definition.getString("name").length > 120 ||
                        definition.getString("remarks").length > 500 ||
                        (definition.getString("kind") == "statement" && (definition.getInt("already") != 0 || definition.optString("sourceBucket", "").isEmpty()))
                    ) {
                        throw IllegalArgumentException("分期定义无效")
                    }
                    CreditInstallmentMath.preview(
                        BigDecimal(definition.getString("total")), BigDecimal(definition.getString("fee")),
                        definition.getInt("count"), definition.getInt("already"), definition.getLong("firstTime"),
                        definition.getString("zone"), definition.getString("feeMode"), definition.getString("remainder")
                    )
                    val revision = row.getLong("revision")
                    val created = row.getLong("created_at")
                    if (revision < 0 || revision >= Long.MAX_VALUE - 1 || created <= 0 || created > System.currentTimeMillis() + 60000) {
                        throw IllegalArgumentException("分期版本或创建时间无效")
                    }
                    for (flag in arrayOf("paused", "automatic", "ended")) {
                        if (row.getInt(flag) != 0 && row.getInt(flag) != 1) throw IllegalArgumentException("分期状态格式无效")
                    }
                    val value = ContentValues().apply {
                        put("id", id)
                        put("account_id", account)
                        put("definition", row.getString("definition"))
                        put("revision", revision)
                        put("created_at", created)
                        put("ended", row.getInt("ended"))
                        put("paused", 1)
                        put("automatic", 0)
                        put("last_error", "恢复后已暂停，请核对后启用")
                    }
                    var existsSame = false
                    db.rawQuery("SELECT * FROM credit_installment_plans WHERE id=?", arrayOf(id)).use { c ->
                        if (c.moveToFirst()) {
                            if (!same(c, value, setOf("paused", "automatic", "last_error"))) {
                                throw IllegalArgumentException("已有不同分期任务，不能覆盖")
                            }
                            existsSame = true
                        }
                    }
                    if (existsSame) continue
                    if (!newAccounts.contains(account)) throw IllegalArgumentException("新增分期不能自动合并到已有账户")
                    db.insertOrThrow("credit_installment_plans", null, value)
                    fresh.add(id)
                }
            }
            val periods = root.optJSONArray("credit_installment_periods")
            seen.clear()
            if (periods != null) {
                for (i in 0 until periods.length()) {
                    val row = periods.getJSONObject(i)
                    val id = row.getString("plan_id")
                    val index = row.getInt("period_index")
                    if (index < 1 || index > 120 || !seen.add("$id:$index")) throw IllegalArgumentException("分期期次无效或重复")
                    val value = ContentValues().apply {
                        put("plan_id", id)
                        put("period_index", index)
                        put("due_at", row.getLong("due_at"))
                        put("principal", MoneyValues.parse(row.getString("principal"), false).setScale(2).toPlainString())
                        put("fee", MoneyValues.parse(row.getString("fee"), false).setScale(2).toPlainString())
                        put("status", row.getString("status"))
                        put("principal_bill_id", row.getString("principal_bill_id"))
                        put("fee_bill_id", row.getString("fee_bill_id"))
                        put("posted_at", row.getLong("posted_at"))
                    }
                    var existsSame = false
                    db.rawQuery("SELECT * FROM credit_installment_periods WHERE plan_id=? AND period_index=?", arrayOf(id, index.toString())).use { c ->
                        if (c.moveToFirst()) {
                            if (!same(c, value, emptySet())) throw IllegalArgumentException("已有不同的分期执行记录")
                            existsSame = true
                        }
                    }
                    if (existsSame) continue
                    if (!fresh.contains(id)) throw IllegalArgumentException("不能向已有分期追加外部期次")
                    db.insertOrThrow("credit_installment_periods", null, value)
                }
            }
            val settlements = root.optJSONArray("credit_installment_settlements")
            seen.clear()
            if (settlements != null) {
                for (i in 0 until settlements.length()) {
                    val row = settlements.getJSONObject(i)
                    val id = row.getString("plan_id")
                    if (!seen.add(id)) throw IllegalArgumentException("提前结清审计重复")
                    val value = ContentValues().apply {
                        put("plan_id", id)
                        put("settled_at", row.getLong("settled_at"))
                        for (key in arrayOf("principal", "contract_fee", "charged_fee", "waived_fee", "extra_fee")) {
                            put(key, MoneyValues.parse(row.getString(key), false).setScale(2).toPlainString())
                        }
                        for (key in arrayOf("principal_bill_id", "fee_bill_id", "reason", "source_fingerprint")) {
                            put(key, row.getString(key))
                        }
                    }
                    var existsSame = false
                    db.rawQuery("SELECT * FROM credit_installment_settlements WHERE plan_id=?", arrayOf(id)).use { c ->
                        if (c.moveToFirst()) {
                            if (!same(c, value, emptySet())) throw IllegalArgumentException("已有不同提前结清审计")
                            existsSame = true
                        }
                    }
                    if (existsSame) continue
                    if (!fresh.contains(id)) throw IllegalArgumentException("不能向已有分期追加外部结清记录")
                    db.insertOrThrow("credit_installment_settlements", null, value)
                }
            }
            val sources = root.optJSONArray("credit_installment_sources")
            seen.clear()
            if (sources != null) {
                for (i in 0 until sources.length()) {
                    val row = sources.getJSONObject(i)
                    val id = row.getString("plan_id")
                    val original = row.getString("original_bill_id")
                    val raw = row.getString("original_raw")
                    val at = row.getLong("converted_at")
                    if (id.trim().isEmpty() || original.trim().isEmpty() || !seen.add(id) || at <= 0) {
                        throw IllegalArgumentException("消费转换来源标识无效或重复")
                    }
                    val bill = JSONObject(raw)
                    if (original != bill.optString("billId")) throw IllegalArgumentException("转换来源账单标识无效")
                    val value = ContentValues().apply {
                        put("plan_id", id)
                        put("original_bill_id", original)
                        put("original_raw", raw)
                        put("converted_at", at)
                    }
                    var existsSame = false
                    db.rawQuery("SELECT original_bill_id,original_raw,converted_at FROM credit_installment_sources WHERE plan_id=?", arrayOf(id)).use { c ->
                        if (c.moveToFirst()) {
                            if (original != c.getString(0) || at != c.getLong(2) || !jsonEqual(bill, JSONObject(c.getString(1)))) {
                                throw IllegalArgumentException("已有不同消费转换来源")
                            }
                            existsSame = true
                        }
                    }
                    if (existsSame) continue
                    if (!fresh.contains(id)) throw IllegalArgumentException("不能向已有分期追加外部转换来源")
                    db.insertOrThrow("credit_installment_sources", null, value)
                }
            }
            CreditInstallmentGroups.readBackup(db, root, fresh)
            validateLinks(db)
        } catch (e: JSONException) {
            throw e
        } catch (e: Exception) {
            throw JSONException("分期备份导入失败：${e.message}")
        }
    }

    @JvmStatic
    fun assertEditable(@Suppress("UNUSED_PARAMETER") db: SQLiteDatabase, bill: JSONObject) {
        if (bill.optString("creditInstallmentId", "").isNotEmpty()) {
            throw IllegalStateException("分期生成明细请通过分期管理调整，不可单独编辑或回收")
        }
    }
}
