package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/** Whole-plan archive/restore. It reverses book entries, never cancels a bank contract. */
internal object CreditInstallmentGroups {
    private val WORK = Executors.newSingleThreadExecutor()

    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS credit_installment_archives(plan_id TEXT PRIMARY KEY,archived_at INTEGER NOT NULL,restored_at INTEGER NOT NULL DEFAULT 0,reason TEXT NOT NULL,source_fingerprint TEXT NOT NULL,snapshot TEXT NOT NULL,original_restored INTEGER NOT NULL,revision INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS credit_installment_group_events(id TEXT PRIMARY KEY,plan_id TEXT NOT NULL,event_at INTEGER NOT NULL,operation TEXT NOT NULL,reason TEXT NOT NULL,snapshot TEXT NOT NULL,before_balance TEXT NOT NULL,after_balance TEXT NOT NULL,reserved_before TEXT NOT NULL,reserved_after TEXT NOT NULL,group_revision INTEGER NOT NULL,UNIQUE(plan_id,group_revision))"
        )
    }

    class Preview(
        @JvmField val financial: CreditInstallmentStore.FinancialPreview,
        @JvmField val reservedBefore: BigDecimal,
        @JvmField val billCount: Int,
        @JvmField val originalRestored: Boolean,
        warnings: List<String>
    ) {
        @JvmField val warnings: List<String> = Collections.unmodifiableList(warnings)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun archive(db: SQLiteDatabase, id: String): JSONObject? {
        ensure(db)
        db.rawQuery("SELECT * FROM credit_installment_archives WHERE plan_id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) return null
            val out = JSONObject()
            for (i in 0 until c.columnCount) {
                if (c.getType(i) == android.database.Cursor.FIELD_TYPE_INTEGER) {
                    out.put(c.getColumnName(i), c.getLong(i))
                } else {
                    out.put(c.getColumnName(i), c.getString(i))
                }
            }
            return out
        }
    }

    private fun raw(db: SQLiteDatabase, table: String, id: String): String {
        db.rawQuery("SELECT raw FROM $table WHERE id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) throw IllegalStateException("账单已不存在或状态已变化：$id")
            return c.getString(0)
        }
    }

    private fun balance(db: SQLiteDatabase, account: String): BigDecimal {
        db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", arrayOf(account)).use { c ->
            if (!c.moveToFirst()) throw IllegalStateException("请先恢复信用账户再处理分期组")
            return MoneyValues.parse(c.getString(0), true)
        }
    }

    private fun planReserved(db: SQLiteDatabase, plan: CreditInstallmentStore.Plan): BigDecimal {
        var result = BigDecimal.ZERO
        for (item in CreditInstallmentStore.periods(db, plan.id)) {
            if (item.status == "pending") {
                if (plan.includePrincipal) result = result.add(item.principal)
                if (plan.includeFee) result = result.add(item.fee)
            }
        }
        return result.setScale(2)
    }

    @Throws(Exception::class)
    private fun originalFinance(a: JSONObject, b: JSONObject): Boolean {
        for (key in arrayOf("billId", "accountId", "transactionType", "transactionTime", "accountPostingVersion")) {
            if (a.optString(key) != b.optString(key)) return false
        }
        return BudgetStore.isCny(a) && BudgetStore.isCny(b) &&
            BigDecimal(a.getString("amount")).compareTo(BigDecimal(b.getString("amount"))) == 0
    }

    @Throws(Exception::class)
    private fun snapshot(db: SQLiteDatabase, plan: CreditInstallmentStore.Plan): JSONObject {
        val bills = JSONArray()
        db.rawQuery("SELECT id,transaction_time,raw FROM bills ORDER BY id", null).use { c ->
            while (c.moveToNext()) {
                val bill = JSONObject(c.getString(2))
                if (plan.id != bill.optString("creditInstallmentId")) continue
                CreditInstallmentStore.validateManagedBill(db, bill)
                bills.put(
                    JSONObject()
                        .put("id", c.getString(0))
                        .put("time", c.getLong(1))
                        .put("raw", c.getString(2))
                )
            }
        }
        val original = CreditInstallmentStore.conversion(db, plan.id)
        return JSONObject()
            .put("plan_id", plan.id)
            .put("source_fingerprint", plan.reviewedFingerprint)
            .put("bills", bills)
            .put("original", original ?: JSONObject.NULL)
            .put("reserved", planReserved(db, plan).toPlainString())
    }

    @Throws(Exception::class)
    private fun externalReferences(db: SQLiteDatabase, ids: Set<String>) {
        for (table in arrayOf("bills", "recycled_bills")) {
            db.rawQuery("SELECT id,raw FROM $table", null).use { c ->
                while (c.moveToNext()) {
                    if (ids.contains(c.getString(0))) continue
                    val other = JSONObject(c.getString(1))
                    if (ids.contains(other.optString("refundOf", ""))) {
                        throw IllegalStateException("分期组仍被外部退款引用，请先核对")
                    }
                    val links = other.optJSONArray("linkedBills")
                    if (links != null) {
                        for (i in 0 until links.length()) {
                            if (ids.contains(links.optString(i))) {
                                throw IllegalStateException("分期组仍有关联账单，请先解除关联")
                            }
                        }
                    }
                }
            }
        }
    }

    @Throws(Exception::class)
    private fun move(db: SQLiteDatabase, id: String, expected: String, toTrash: Boolean, at: Long) {
        val from = if (toTrash) "bills" else "recycled_bills"
        val to = if (toTrash) "recycled_bills" else "bills"
        val current = raw(db, from, id)
        if (!CreditInstallmentStore.jsonEqual(JSONObject(current), JSONObject(expected))) {
            throw IllegalStateException("分期明细已变化，请重新核对")
        }
        val bill = JSONObject(current)
        Ledger.validateBill(bill)
        val row = ContentValues().apply {
            put("id", id)
            put("transaction_time", bill.getLong("transactionTime"))
            put("raw", current)
            if (toTrash) put("deleted_at", at)
        }
        db.insertOrThrow(to, null, row)
        if (db.delete(from, "id=? AND raw=?", arrayOf(id, current)) != 1) {
            throw IllegalStateException("账单状态已变化")
        }
        AccountPosting.applyChange(db, if (toTrash) bill else null, if (toTrash) null else bill)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun preview(context: Context, expected: CreditInstallmentStore.Plan, restore: Boolean): Preview =
        operate(context, expected, restore, "", "", true, true)

    @JvmStatic
    @Throws(Exception::class)
    fun apply(
        context: Context,
        expected: CreditInstallmentStore.Plan,
        restore: Boolean,
        reason: String?,
        token: String,
        acknowledgePending: Boolean
    ) {
        operate(context, expected, restore, reason, token, false, acknowledgePending)
    }

    @Throws(Exception::class)
    private fun operate(
        context: Context,
        expected: CreditInstallmentStore.Plan,
        restore: Boolean,
        reason: String?,
        reviewedToken: String,
        preview: Boolean,
        acknowledgePending: Boolean
    ): Preview {
        if (!preview && (reason == null || reason.trim().isEmpty() || reason.trim().length > 300)) {
            throw IllegalArgumentException("请填写1–300字的操作原因")
        }
        val result: Preview
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            CreditInstallmentStore.ensure(db)
            BillRecycleBin.ensure(db)
            db.beginTransaction()
            try {
                val plan = CreditInstallmentStore.read(db, expected.id)
                if (plan.archived != restore || plan.revision != expected.revision ||
                    plan.reviewedFingerprint != expected.reviewedFingerprint
                ) {
                    throw IllegalStateException("分期组或账户已变化，请重新预览")
                }
                CreditInstallmentStore.validateLinks(db)
                val previous = archive(db, plan.id)
                val snap = if (restore) {
                    JSONObject(previous!!.getString("snapshot"))
                } else {
                    snapshot(db, plan)
                }
                val bills = snap.getJSONArray("bills")
                val ids = HashSet<String>()
                for (i in 0 until bills.length()) {
                    ids.add(bills.getJSONObject(i).getString("id"))
                }
                externalReferences(db, ids)
                val before = balance(db, plan.account)
                val reserveBefore = CreditInstallmentStore.pendingReserved(db, plan.account)
                var delta = BigDecimal.ZERO
                val now = System.currentTimeMillis()
                val original = snap.optJSONObject("original")
                if (restore && original != null) {
                    val id = original.getString("original_bill_id")
                    val current = CreditInstallmentStore.conversionForRestore(db, plan.account, id, plan.id)
                    val old = JSONObject(original.getString("original_raw"))
                    if (!originalFinance(current, old)) {
                        throw IllegalStateException("原消费金额、日期或账户已变化，不能恢复旧转换")
                    }
                    val currentRaw = raw(db, "bills", id)
                    val update = ContentValues().apply { put("original_raw", currentRaw) }
                    db.update("credit_installment_sources", update, "plan_id=?", arrayOf(plan.id))
                    move(db, id, currentRaw, true, now)
                    delta = delta.subtract(AccountPosting.delta(current))
                }
                for (i in 0 until bills.length()) {
                    val item = bills.getJSONObject(i)
                    val bill = JSONObject(item.getString("raw"))
                    move(db, item.getString("id"), item.getString("raw"), !restore, now)
                    delta = delta.add(if (restore) AccountPosting.delta(bill) else AccountPosting.delta(bill).negate())
                }
                if (!restore && original != null) {
                    val id = original.getString("original_bill_id")
                    val archived = raw(db, "recycled_bills", id)
                    if (!CreditInstallmentStore.jsonEqual(JSONObject(archived), JSONObject(original.getString("original_raw")))) {
                        throw IllegalStateException("原消费归档已变化")
                    }
                    move(db, id, archived, false, now)
                    delta = delta.add(AccountPosting.delta(JSONObject(archived)))
                }
                val groupRevision = if (previous == null) 1L else previous.getLong("revision") + 1
                val state = ContentValues().apply {
                    put("plan_id", plan.id)
                    put("archived_at", if (restore) previous!!.getLong("archived_at") else now)
                    put("restored_at", if (restore) now else 0L)
                    put(
                        "reason",
                        when {
                            restore -> previous!!.getString("reason")
                            preview -> "归档影响试算"
                            else -> reason!!.trim()
                        }
                    )
                    put("source_fingerprint", if (restore) previous!!.getString("source_fingerprint") else plan.reviewedFingerprint)
                    put("snapshot", snap.toString())
                    put("original_restored", if (original == null) 0 else 1)
                    put("revision", groupRevision)
                }
                db.insertWithOnConflict("credit_installment_archives", null, state, SQLiteDatabase.CONFLICT_REPLACE)

                val flags = ContentValues().apply {
                    put("paused", 1)
                    put("automatic", 0)
                    put("revision", plan.revision + 1)
                    put("last_error", "")
                }
                if (db.update("credit_installment_plans", flags, "id=? AND revision=?", arrayOf(plan.id, plan.revision.toString())) != 1) {
                    throw IllegalStateException("分期组状态已变化")
                }

                val after = balance(db, plan.account)
                val reserved = CreditInstallmentStore.pendingReserved(db, plan.account)
                var postedSum = BigDecimal.ZERO
                for (i in 0 until bills.length()) {
                    postedSum = postedSum.add(AccountPosting.delta(JSONObject(bills.getJSONObject(i).getString("raw"))))
                }
                val originalExpense = if (original == null) {
                    BigDecimal.ZERO
                } else {
                    MoneyValues.parse(JSONObject(original.getString("original_raw")).getString("amount"), false)
                }
                val expectedChange = InstallmentGroupMath.calculate(
                    before,
                    reserveBefore,
                    postedSum,
                    originalExpense,
                    aggregate(snap.getString("reserved")),
                    restore
                )
                if (before.add(delta).compareTo(after) != 0 ||
                    expectedChange.balance.compareTo(after) != 0 ||
                    expectedChange.reserved.compareTo(reserved) != 0
                ) {
                    throw IllegalStateException("分期组账户余额或占额守恒校验失败")
                }

                val corrections = ArrayList<String>()
                val warnings = ArrayList<String>()
                val credit = CreditLedgerView.load(db, plan.account)
                if (credit.result != null && credit.pending.size == credit.closingChanges.size) {
                    for (change in credit.closingChanges) {
                        corrections.add("${change.statementDate}：¥${change.oldIssued} → ¥${change.newIssued}")
                    }
                    if (!preview && credit.closingChanges.isNotEmpty()) {
                        CreditClosings.accept(db, plan.account, credit.closingChanges, reason!!.trim())
                    }
                } else {
                    warnings.addAll(credit.pending)
                }
                if (!preview && warnings.isNotEmpty() && !acknowledgePending) {
                    throw IllegalArgumentException("请先阅读并确认账期仍待核对的提示")
                }
                val facts = JSONObject()
                    .put("operation", if (restore) "restore_group" else "archive_group")
                    .put("plan", plan.id)
                    .put("revision", plan.revision)
                    .put("snapshot", snap.toString())
                    .put("warnings", JSONArray(warnings).toString())
                val schedule = ArrayList<CreditInstallmentMath.Period>()
                for (item in CreditInstallmentStore.periods(db, plan.id)) {
                    schedule.add(CreditInstallmentMath.Period(item.index, item.dueAt, item.principal, item.fee, item.status == "skipped"))
                }
                val policy = CreditPolicy.read(db, plan.account)!!
                val token = CreditInstallmentStore.reviewToken(
                    plan.reviewedFingerprint,
                    facts,
                    false,
                    schedule,
                    now,
                    policy.getString("zone"),
                    before,
                    after,
                    reserved,
                    corrections
                )
                result = Preview(
                    CreditInstallmentStore.FinancialPreview(before, after, reserved, corrections, token, 0),
                    reserveBefore,
                    bills.length(),
                    original != null,
                    warnings
                )
                if (!preview) {
                    if (token != reviewedToken) throw IllegalStateException("分期组预览已变化，请重新核对")
                    val event = ContentValues().apply {
                        put("id", UUID.randomUUID().toString())
                        put("plan_id", plan.id)
                        put("event_at", now)
                        put("operation", if (restore) "restore" else "archive")
                        put("reason", reason!!.trim())
                        put("snapshot", snap.toString())
                        put("before_balance", before.setScale(2).toPlainString())
                        put("after_balance", after.setScale(2).toPlainString())
                        put("reserved_before", reserveBefore.setScale(2).toPlainString())
                        put("reserved_after", reserved.setScale(2).toPlainString())
                        put("group_revision", groupRevision)
                    }
                    db.insertOrThrow("credit_installment_group_events", null, event)
                    CreditInstallmentStore.validateLinks(db)
                    db.setTransactionSuccessful()
                }
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        if (!preview) CreditInstallmentStore.afterCommit(context)
        return result
    }

    private fun aggregate(text: String?): BigDecimal {
        if (text == null || text.length > 80) throw IllegalArgumentException("占额格式无效")
        val amount = BigDecimal(text)
        if (amount.signum() < 0 || amount.scale() > 2 || amount > BigDecimal("1e28")) {
            throw IllegalArgumentException("占额格式或范围无效")
        }
        return amount.setScale(2)
    }

    @Throws(Exception::class)
    private fun snapshotDelta(
        db: SQLiteDatabase,
        plan: CreditInstallmentStore.Plan,
        snap: JSONObject,
        restore: Boolean
    ): BigDecimal {
        if (plan.id != snap.getString("plan_id") || !snap.getString("source_fingerprint").matches(Regex("[0-9a-f]{64}"))) {
            throw IllegalArgumentException("分期组快照标识无效")
        }
        val rows = snap.getJSONArray("bills")
        if (rows.length() > plan.count * 2 + 3) throw IllegalArgumentException("分期组快照明细过多")
        val ids = HashSet<String>()
        var delta = BigDecimal.ZERO
        for (i in 0 until rows.length()) {
            val item = rows.getJSONObject(i)
            val bill = JSONObject(item.getString("raw"))
            val id = item.getString("id")
            if (!ids.add(id) ||
                id != bill.getString("billId") ||
                item.getLong("time") != bill.getLong("transactionTime") ||
                plan.id != bill.optString("creditInstallmentId") ||
                plan.account != bill.optString("accountId")
            ) {
                throw IllegalArgumentException("分期组快照账单无效")
            }
            Ledger.validateBill(bill)
            CreditInstallmentStore.validateManagedBill(db, bill)
            delta = delta.add(if (restore) AccountPosting.delta(bill) else AccountPosting.delta(bill).negate())
        }
        val original = snap.optJSONObject("original")
        val source = CreditInstallmentStore.conversion(db, plan.id)
        if ((original == null) != (source == null)) throw IllegalArgumentException("分期组转换来源缺失")
        if (original != null && source != null) {
            val a = JSONObject(original.getString("original_raw"))
            val b = JSONObject(source.getString("original_raw"))
            Ledger.validateBill(a)
            if (original.getString("original_bill_id") != a.getString("billId") ||
                original.getString("original_bill_id") != source.getString("original_bill_id") ||
                original.getLong("converted_at") != source.getLong("converted_at") ||
                !originalFinance(a, b) ||
                plan.account != a.optString("accountId") ||
                a.optInt("accountPostingVersion", -1) != 1 ||
                a.optString("transactionType") != "expenses" ||
                BigDecimal(a.getString("amount")).compareTo(BigDecimal(plan.total)) != 0
            ) {
                throw IllegalArgumentException("分期组原消费快照无效")
            }
            delta = delta.add(if (restore) AccountPosting.delta(a).negate() else AccountPosting.delta(a))
        }
        aggregate(snap.getString("reserved"))
        return delta
    }

    @JvmStatic
    @Throws(Exception::class)
    fun validate(db: SQLiteDatabase, plan: CreditInstallmentStore.Plan) {
        ensure(db)
        val current = archive(db, plan.id)
        val events = ArrayList<JSONObject>()
        db.rawQuery("SELECT * FROM credit_installment_group_events WHERE plan_id=? ORDER BY group_revision", arrayOf(plan.id)).use { c ->
            while (c.moveToNext()) {
                val event = JSONObject()
                for (i in 0 until c.columnCount) {
                    event.put(c.getColumnName(i), c.getString(i))
                }
                events.add(event)
            }
        }
        if (current == null) {
            if (plan.archived || events.isNotEmpty()) throw IllegalArgumentException("分期组归档或审计缺失")
            return
        }
        if (events.isEmpty()) throw IllegalArgumentException("分期组审计缺失")

        var previousTime = plan.createdAt
        var lastArchive = 0L
        var lastRestore = 0L
        var lastArchiveReason = ""
        var activeSnap: JSONObject? = null
        var revision = 0
        var expected = "archive"
        for (event in events) {
            val at = event.getLong("event_at")
            val number = event.getLong("group_revision")
            val operation = event.getString("operation")
            val reason = event.getString("reason")
            if (number != (++revision).toLong() ||
                expected != operation ||
                at < previousTime ||
                at > System.currentTimeMillis() + 60_000L ||
                reason.trim().isEmpty() ||
                reason.length > 300 ||
                event.getString("id").trim().isEmpty()
            ) {
                throw IllegalArgumentException("分期组审计版本或时间无效")
            }
            val snap = JSONObject(event.getString("snapshot"))
            val delta = snapshotDelta(db, plan, snap, operation == "restore")
            val before = MoneyValues.parse(event.getString("before_balance"), true)
            val after = MoneyValues.parse(event.getString("after_balance"), true)
            val reserveBefore = aggregate(event.getString("reserved_before"))
            val reserveAfter = aggregate(event.getString("reserved_after"))
            val own = aggregate(snap.getString("reserved"))
            if (before.add(delta).compareTo(after) != 0 ||
                reserveBefore.add(if (operation == "restore") own else own.negate()).compareTo(reserveAfter) != 0
            ) {
                throw IllegalArgumentException("分期组审计余额或占额不守恒")
            }
            if (operation == "archive") {
                lastArchive = at
                lastRestore = 0
                lastArchiveReason = reason
                activeSnap = snap
                expected = "restore"
            } else {
                if (activeSnap == null || !CreditInstallmentStore.jsonEqual(snap, activeSnap)) {
                    throw IllegalArgumentException("分期组恢复快照与归档不一致")
                }
                lastRestore = at
                expected = "archive"
            }
            previousTime = at
        }
        if (activeSnap == null ||
            current.getString("reason") != lastArchiveReason ||
            current.getLong("revision") != revision.toLong() ||
            current.getLong("archived_at") != lastArchive ||
            current.getLong("restored_at") != lastRestore ||
            plan.archived != (lastRestore == 0L) ||
            !CreditInstallmentStore.jsonEqual(JSONObject(current.getString("snapshot")), activeSnap) ||
            current.getString("source_fingerprint") != activeSnap.getString("source_fingerprint") ||
            current.getInt("original_restored") != (if (activeSnap.optJSONObject("original") == null) 0 else 1) ||
            current.getString("reason").trim().isEmpty() ||
            current.getString("reason").length > 300
        ) {
            throw IllegalArgumentException("分期组当前归档与审计不一致")
        }
        if (aggregate(activeSnap.getString("reserved")).compareTo(planReserved(db, plan)) != 0 && plan.archived) {
            throw IllegalArgumentException("归档分期的待入账占额被修改")
        }
        if (plan.archived) {
            val rows = activeSnap.getJSONArray("bills")
            val expectedIds = HashSet<String>()
            for (i in 0 until rows.length()) {
                val item = rows.getJSONObject(i)
                val id = item.getString("id")
                expectedIds.add(id)
                if (!CreditInstallmentStore.jsonEqual(JSONObject(item.getString("raw")), JSONObject(raw(db, "recycled_bills", id)))) {
                    throw IllegalArgumentException("整组回收站明细已变化")
                }
            }
            val actual = HashSet<String>()
            db.rawQuery("SELECT id,raw FROM recycled_bills", null).use { c ->
                while (c.moveToNext()) {
                    if (plan.id == JSONObject(c.getString(1)).optString("creditInstallmentId")) {
                        actual.add(c.getString(0))
                    }
                }
            }
            if (actual != expectedIds) throw IllegalArgumentException("整组归档明细不完整")
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(db: SQLiteDatabase, root: JSONObject) {
        ensure(db)
        for (table in arrayOf("credit_installment_archives", "credit_installment_group_events")) {
            val rows = JSONArray()
            val order = if (table.endsWith("events")) ",group_revision" else ""
            db.rawQuery("SELECT * FROM $table ORDER BY plan_id$order", null).use { c ->
                while (c.moveToNext()) {
                    val row = JSONObject()
                    for (i in 0 until c.columnCount) {
                        if (c.getType(i) == android.database.Cursor.FIELD_TYPE_INTEGER) {
                            row.put(c.getColumnName(i), c.getLong(i))
                        } else {
                            row.put(c.getColumnName(i), c.getString(i))
                        }
                    }
                    rows.put(row)
                }
            }
            root.put(table, rows)
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun readBackup(db: SQLiteDatabase, root: JSONObject, freshPlans: Set<String>) {
        if (!db.inTransaction()) throw IllegalStateException("分期组导入须在事务中")
        try {
            for (table in arrayOf("credit_installment_archives", "credit_installment_group_events")) {
                if (!root.has(table)) continue
                if (root.opt(table) !is JSONArray) throw IllegalArgumentException("分期组备份格式无效")
                val seen = HashSet<String>()
                val rows = root.getJSONArray(table)
                val events = table.endsWith("events")
                val fields = if (events) {
                    arrayOf(
                        "id", "plan_id", "event_at", "operation", "reason", "snapshot",
                        "before_balance", "after_balance", "reserved_before", "reserved_after", "group_revision"
                    )
                } else {
                    arrayOf(
                        "plan_id", "archived_at", "restored_at", "reason",
                        "source_fingerprint", "snapshot", "original_restored", "revision"
                    )
                }
                val integers = setOf("event_at", "group_revision", "archived_at", "restored_at", "original_restored", "revision")
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONObject(i)
                    val plan = row.getString("plan_id")
                    val identity = if (events) row.getString("id") else plan
                    if (identity.trim().isEmpty() || !seen.add(identity)) {
                        throw IllegalArgumentException("分期组备份标识无效或重复")
                    }
                    val values = ContentValues()
                    for (key in fields) {
                        if (integers.contains(key)) {
                            val value = row.getString(key)
                            if (!value.matches(Regex("[0-9]{1,18}"))) {
                                throw IllegalArgumentException("分期组整数格式无效")
                            }
                            values.put(key, value.toLong())
                        } else {
                            values.put(key, row.getString(key))
                        }
                    }
                    val where = if (events) "id=?" else "plan_id=?"
                    val matched = db.rawQuery("SELECT * FROM $table WHERE $where", arrayOf(identity)).use { c ->
                        if (c.moveToFirst()) {
                            for (key in values.keySet()) {
                                if (c.getString(c.getColumnIndexOrThrow(key)) != values.getAsString(key)) {
                                    throw IllegalArgumentException("已有不同分期组审计，不能覆盖")
                                }
                            }
                            true
                        } else {
                            false
                        }
                    }
                    if (matched) continue
                    if (!freshPlans.contains(plan)) throw IllegalArgumentException("不能向已有分期合并外部归档审计")
                    db.insertOrThrow(table, null, values)
                }
            }
        } catch (e: JSONException) {
            throw e
        } catch (e: Exception) {
            throw JSONException("分期组导入失败：${e.message}")
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun permanentDelete(context: Context, expected: CreditInstallmentStore.Plan) {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            CreditInstallmentStore.ensure(db)
            db.beginTransaction()
            try {
                val plan = CreditInstallmentStore.read(db, expected.id)
                if (!plan.archived || plan.revision != expected.revision ||
                    plan.reviewedFingerprint != expected.reviewedFingerprint
                ) {
                    throw IllegalStateException("分期组状态已变化")
                }
                CreditInstallmentStore.validateLinks(db)
                val record = archive(db, plan.id)!!
                val bills = JSONObject(record.getString("snapshot")).getJSONArray("bills")
                val ids = HashSet<String>()
                for (i in 0 until bills.length()) {
                    ids.add(bills.getJSONObject(i).getString("id"))
                }
                externalReferences(db, ids)
                for (id in ids) {
                    if (db.delete("recycled_bills", "id=?", arrayOf(id)) != 1) {
                        throw IllegalStateException("分期组明细缺失")
                    }
                }
                for (table in arrayOf(
                    "credit_installment_group_events",
                    "credit_installment_archives",
                    "credit_installment_sources",
                    "credit_installment_settlements",
                    "credit_installment_periods"
                )) {
                    db.delete(table, "plan_id=?", arrayOf(plan.id))
                }
                if (db.delete("credit_installment_plans", "id=?", arrayOf(plan.id)) != 1) {
                    throw IllegalStateException("分期任务缺失")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        CreditInstallmentStore.afterCommit(context)
    }

    @JvmStatic
    fun showArchive(activity: Activity, plan: CreditInstallmentStore.Plan, changed: Runnable?) {
        review(activity, plan, false, changed)
    }

    private fun alive(activity: Activity?): Boolean =
        activity != null && !activity.isFinishing && !activity.isDestroyed

    private fun money(value: BigDecimal): String = value.setScale(2).toPlainString()

    private fun error(activity: Activity?, error: Exception) {
        if (alive(activity)) {
            Toast.makeText(activity, error.message ?: "操作未完成，请重试", Toast.LENGTH_LONG).show()
        }
    }

    private fun review(
        activity: Activity,
        plan: CreditInstallmentStore.Plan,
        restore: Boolean,
        changed: Runnable?
    ) {
        val app = activity.applicationContext
        val owner = WeakReference(activity)
        val wait = MaterialAlertDialogBuilder(activity)
            .setTitle("核对整组影响")
            .setMessage("正在试算账内余额、占额和历史账期。本步骤不会保存账单。可取消后返回。")
            .setNegativeButton("取消", null)
            .create()
        val cancelled = AtomicBoolean()
        wait.setOnCancelListener { cancelled.set(true) }
        wait.setOnDismissListener { cancelled.set(true) }
        wait.show()
        val waiting = WeakReference(wait)
        WORK.execute {
            try {
                val result = preview(app, plan, restore)
                val current = owner.get()
                if (!alive(current) || cancelled.get()) return@execute
                current!!.runOnUiThread {
                    val target = owner.get()
                    if (!alive(target) || cancelled.get()) return@runOnUiThread
                    val dialog = waiting.get()
                    if (dialog != null) {
                        dialog.setOnDismissListener(null)
                        dialog.dismiss()
                    }
                    confirm(target!!, plan, restore, result, changed)
                }
            } catch (failure: Exception) {
                val current = owner.get()
                if (alive(current)) {
                    current!!.runOnUiThread {
                        waiting.get()?.dismiss()
                        error(current, failure)
                    }
                }
            }
        }
    }

    private fun safeRefresh(activity: Activity, changed: Runnable?) {
        if (changed == null) return
        try {
            changed.run()
        } catch (_: Exception) {
            if (alive(activity)) {
                Toast.makeText(activity, "记录已保存，页面刷新未完成，请重新打开查看", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirm(
        activity: Activity,
        plan: CreditInstallmentStore.Plan,
        restore: Boolean,
        preview: Preview,
        changed: Runnable?
    ) {
        val pad = (20 * activity.resources.displayMetrics.density).roundToInt()
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, 0)
        }
        val text = StringBuilder(
            if (restore) "恢复整组账内记录，自动执行保持关闭。" else "仅归档账内分期记录，不会取消银行分期或发起还款。"
        )
        text.append("\n分期生成明细 ").append(preview.billCount).append(" 笔")
            .append("\n已入账余额 ¥").append(money(preview.financial.beforeBalance))
            .append(" → ¥").append(money(preview.financial.afterBalance))
            .append("\n未入账占额 ¥").append(money(preview.reservedBefore))
            .append(" → ¥").append(money(preview.financial.reserved))
            .append("\n含占额的账内净值 ¥").append(money(preview.financial.beforeBalance.subtract(preview.reservedBefore)))
            .append(" → ¥").append(money(preview.financial.afterBalance.subtract(preview.financial.reserved)))
        if (preview.originalRestored) {
            text.append(
                if (restore) "\n原全额消费会再次归档，避免与分期重复记账。"
                else "\n转换前的原全额消费会恢复，分期记录整组归档。"
            )
        }
        if (preview.financial.corrections.isNotEmpty()) {
            text.append("\n需保留旧快照并追加这些账内更正：")
            for (correction in preview.financial.corrections) {
                text.append('\n').append(correction)
            }
        }
        if (preview.warnings.isNotEmpty()) {
            text.append("\n以下账期仍待核对，不能据此向银行还款：")
            for (warning in preview.warnings) {
                text.append('\n').append(warning)
            }
        }
        form.addView(TextView(activity).apply { this.text = text.toString() })
        val reason = EditText(activity).apply {
            hint = "操作原因（必填，最多300字）"
            setText(if (restore) "恢复分期组" else "整组归档分期记录")
        }
        form.addView(reason)
        val acknowledge = CheckBox(activity).apply {
            this.text = "已阅读账期待核对提示，确认只修改上述账内记录"
        }
        if (preview.warnings.isNotEmpty()) form.addView(acknowledge)
        val scroll = ScrollView(activity).apply { addView(form) }

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(if (restore) "确认整组恢复？" else "确认整组归档？")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("确认保存", null)
            .create()
        val busy = AtomicBoolean()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                val note = reason.text.toString().trim()
                if (note.isEmpty() || note.length > 300) {
                    reason.error = "请填写1–300字原因"
                    return@setOnClickListener
                }
                if (preview.warnings.isNotEmpty() && !acknowledge.isChecked) {
                    acknowledge.error = "请先确认待核对提示"
                    return@setOnClickListener
                }
                if (!busy.compareAndSet(false, true)) return@setOnClickListener
                dialog.getButton(-1).isEnabled = false
                dialog.getButton(-2).isEnabled = false
                dialog.setCancelable(false)
                val acceptedPending = acknowledge.isChecked
                val app = activity.applicationContext
                val owner = WeakReference(activity)
                WORK.execute {
                    try {
                        apply(app, plan, restore, note, preview.financial.reviewToken, acceptedPending)
                        val current = owner.get()
                        if (alive(current)) {
                            current!!.runOnUiThread {
                                if (!alive(current)) return@runOnUiThread
                                dialog.dismiss()
                                Toast.makeText(
                                    current,
                                    if (restore) "分期组已恢复，后续默认手动执行" else "分期组已归档",
                                    Toast.LENGTH_LONG
                                ).show()
                                safeRefresh(current, changed)
                            }
                        }
                    } catch (failure: Exception) {
                        val current = owner.get()
                        if (alive(current)) {
                            current!!.runOnUiThread {
                                if (!alive(current)) return@runOnUiThread
                                busy.set(false)
                                dialog.setCancelable(true)
                                dialog.getButton(-1).isEnabled = true
                                dialog.getButton(-2).isEnabled = true
                                error(current, failure)
                            }
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun accountName(db: SQLiteDatabase, id: String): String {
        db.rawQuery("SELECT name FROM asset_accounts WHERE id=?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        try {
            db.rawQuery("SELECT raw FROM recycled_accounts WHERE id=?", arrayOf(id)).use { c ->
                if (c.moveToFirst()) return JSONObject(c.getString(0)).optString("name", "原账户")
            }
        } catch (_: Exception) {
        }
        return "原账户"
    }

    @JvmStatic
    fun showTrash(activity: Activity, account: String?, changed: Runnable?) {
        val plans = ArrayList<CreditInstallmentStore.Plan>()
        val labels = ArrayList<String>()
        try {
            val ledger = Ledger(activity)
            try {
                val db = ledger.writableDatabase
                CreditInstallmentStore.ensure(db)
                val ids = ArrayList<String>()
                val sql = "SELECT p.id FROM credit_installment_plans p JOIN credit_installment_archives a ON a.plan_id=p.id WHERE a.restored_at=0" +
                    (if (account == null) "" else " AND p.account_id=?") + " ORDER BY a.archived_at DESC"
                db.rawQuery(sql, if (account == null) null else arrayOf(account)).use { c ->
                    while (c.moveToNext()) ids.add(c.getString(0))
                }
                for (id in ids) {
                    val plan = CreditInstallmentStore.read(db, id)
                    plans.add(plan)
                    labels.add("${plan.name} · ${accountName(db, plan.account)} · 本金 ¥${plan.total}")
                }
            } finally {
                ledger.close()
            }
        } catch (failure: Exception) {
            error(activity, failure)
            return
        }
        if (plans.isEmpty()) {
            MaterialAlertDialogBuilder(activity)
                .setTitle("分期组回收站")
                .setMessage("暂无归档分期组。")
                .setPositiveButton("关闭", null)
                .show()
            return
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("分期组回收站")
            .setItems(labels.toTypedArray()) { _, i ->
                val plan = plans[i]
                MaterialAlertDialogBuilder(activity)
                    .setTitle(plan.name)
                    .setMessage("分期生成记录只能整组恢复或永久删除。转换前的原全额消费会保留，不会随永久删除分期组再次删除。")
                    .setNegativeButton("关闭", null)
                    .setPositiveButton("恢复并核对") { _, _ ->
                        review(activity, plan, true, Runnable {
                            changed?.run()
                            showTrash(activity, account, changed)
                        })
                    }
                    .setNeutralButton("永久删除整组") { _, _ ->
                        MaterialAlertDialogBuilder(activity)
                            .setTitle("永久删除这个分期组？")
                            .setMessage("删除归档的分期明细、计划及组审计，无法再恢复。本次不再调整余额，不删除已经恢复的原全额消费。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("永久删除") { _, _ ->
                                val app = activity.applicationContext
                                val owner = WeakReference(activity)
                                WORK.execute {
                                    try {
                                        permanentDelete(app, plan)
                                        val current = owner.get()
                                        if (alive(current)) {
                                            current!!.runOnUiThread {
                                                if (!alive(current)) return@runOnUiThread
                                                Toast.makeText(current, "分期组已永久删除", Toast.LENGTH_LONG).show()
                                                safeRefresh(current, changed)
                                                showTrash(current, account, changed)
                                            }
                                        }
                                    } catch (failure: Exception) {
                                        val current = owner.get()
                                        if (alive(current)) {
                                            current!!.runOnUiThread { error(current, failure) }
                                        }
                                    }
                                }
                            }
                            .show()
                    }
                    .show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    @JvmStatic
    fun history(db: SQLiteDatabase, plan: String): List<String> {
        ensure(db)
        val out = ArrayList<String>()
        db.rawQuery(
            "SELECT event_at,operation,reason,before_balance,after_balance FROM credit_installment_group_events WHERE plan_id=? ORDER BY group_revision DESC LIMIT 100",
            arrayOf(plan)
        ).use { c ->
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
            while (c.moveToNext()) {
                val op = if (c.getString(1) == "archive") "整组归档" else "整组恢复"
                out.add("${fmt.format(Date(c.getLong(0)))} · $op\n余额 ¥${c.getString(3)} → ¥${c.getString(4)} · ${c.getString(2)}")
            }
        }
        return out
    }
}
