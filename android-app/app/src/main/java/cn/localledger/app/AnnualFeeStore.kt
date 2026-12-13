package cn.localledger.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** User-selected qualifying transactions. This module never charges or waives a bank fee. */
internal object AnnualFeeStore {
    private val CHECKS = Executors.newSingleThreadExecutor()
    private val CHECKING = AtomicBoolean()
    private val DIRTY = AtomicBoolean()

    private fun requestCheck(context: Context) {
        val app = context.applicationContext
        DIRTY.set(true)
        if (!CHECKING.compareAndSet(false, true)) return
        CHECKS.execute {
            try {
                while (DIRTY.getAndSet(false)) checkReminders(app)
            } finally {
                CHECKING.set(false)
                if (DIRTY.get()) requestCheck(app)
            }
        }
    }

    private fun cancelNotification(context: Context, id: String) {
        try {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            manager?.cancel("annual-fee:$id", 0)
        } catch (_: RuntimeException) {
        }
    }

    private fun tableExists(db: SQLiteDatabase, name: String): Boolean =
        try {
            db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name)).use { c ->
                c.moveToFirst()
            }
        } catch (_: RuntimeException) {
            false
        }

    @JvmStatic
    @Synchronized
    fun ensure(db: SQLiteDatabase?) {
        if (db == null || db.isReadOnly) return
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS annual_fee_rules(account_id TEXT PRIMARY KEY,start_date TEXT NOT NULL,zone TEXT NOT NULL,metric TEXT NOT NULL,target TEXT NOT NULL,net_refunds INTEGER NOT NULL,reminder INTEGER NOT NULL DEFAULT 0,revision INTEGER NOT NULL DEFAULT 0,last_notified_cycle TEXT NOT NULL DEFAULT '')"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS annual_fee_selections(account_id TEXT NOT NULL,bill_id TEXT NOT NULL,transaction_time INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(account_id,bill_id))"
        )
        var time = false
        db.rawQuery("PRAGMA table_info(annual_fee_selections)", null).use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == "transaction_time") time = true
            }
        }
        if (!time) {
            db.execSQL("ALTER TABLE annual_fee_selections ADD COLUMN transaction_time INTEGER NOT NULL DEFAULT 0")
        }
    }

    class Rule(c: Cursor) {
        @JvmField val account: String = c.getString(c.getColumnIndexOrThrow("account_id"))
        @JvmField val startDate: String = c.getString(c.getColumnIndexOrThrow("start_date"))
        @JvmField val zone: String = c.getString(c.getColumnIndexOrThrow("zone"))
        @JvmField val metric: String = c.getString(c.getColumnIndexOrThrow("metric"))
        @JvmField val target: String = c.getString(c.getColumnIndexOrThrow("target"))
        @JvmField val netRefunds: Boolean = c.getInt(c.getColumnIndexOrThrow("net_refunds")) == 1
        @JvmField val reminder: Boolean = c.getInt(c.getColumnIndexOrThrow("reminder")) == 1
        @JvmField val revision: Long = c.getLong(c.getColumnIndexOrThrow("revision"))
    }

    class Progress(
        period: AnnualFeeMath.Period,
        @JvmField val amount: BigDecimal,
        @JvmField val count: Int,
        @JvmField val months: Int,
        @JvmField val missingCount: Int,
        rule: Rule
    ) {
        @JvmField val start: LocalDate = period.start
        @JvmField val end: LocalDate = period.end
        @JvmField val started: Boolean = period.started
        @JvmField val met: Boolean

        init {
            val value = if (rule.metric == "amount") {
                amount
            } else {
                BigDecimal(if (rule.metric == "count") count else months)
            }
            met = started && missingCount == 0 && value >= BigDecimal(rule.target)
        }
    }

    class Choice(
        @JvmField val id: String,
        @JvmField val label: String,
        @JvmField val selected: Boolean
    )

    @JvmStatic
    fun read(db: SQLiteDatabase?, account: String): Rule? {
        ensure(db)
        if (db == null || !tableExists(db, "annual_fee_rules")) return null
        db.rawQuery("SELECT * FROM annual_fee_rules WHERE account_id=?", arrayOf(account)).use { c ->
            return if (c.moveToFirst()) Rule(c) else null
        }
    }

    @Throws(Exception::class)
    private fun requireAccount(db: SQLiteDatabase, id: String, allowRecycled: Boolean = false) {
        val profile = AccountProfiles.read(db, id)
        if (profile.optString("account_type") != "credit" || profile.optString("currency") != "CNY") {
            throw IllegalArgumentException("年费管理仅支持明确为人民币的信用账户")
        }
        var exists = db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", arrayOf(id)).use { it.moveToFirst() }
        if (!exists && tableExists(db, "recycled_accounts")) {
            db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?", arrayOf(id)).use { c ->
                if (c.moveToFirst()) {
                    if (!allowRecycled) throw IllegalArgumentException("账户已移入回收站，暂不可使用年费管理")
                    exists = true
                }
            }
        }
        if (!exists) throw IllegalArgumentException("年费管理账户不存在")
    }

    private fun values(
        id: String,
        start: String,
        zone: String,
        metric: String,
        target: String,
        net: Boolean,
        reminder: Boolean,
        revision: Long
    ): ContentValues {
        val date = LocalDate.parse(start)
        require(date.year in 1900..2100 && date.toString() == start && revision in 0 until Long.MAX_VALUE - 1 && id.trim().isNotEmpty()) {
            "起始日期或账户无效"
        }
        val normalizedZone = ZoneId.of(zone).id
        val normalizedTarget = AnnualFeeMath.target(metric, target)
        return ContentValues().apply {
            put("account_id", id)
            put("start_date", start)
            put("zone", normalizedZone)
            put("metric", metric)
            put("target", normalizedTarget)
            put("net_refunds", if (net) 1 else 0)
            put("reminder", if (reminder) 1 else 0)
            put("revision", revision)
        }
    }

    @JvmStatic
    @Synchronized
    @Throws(Exception::class)
    fun save(
        context: Context,
        id: String,
        startDate: String,
        zone: String,
        metric: String,
        target: String,
        netRefunds: Boolean,
        reminder: Boolean,
        expectedRevision: Long
    ) {
        val v = values(id, startDate, zone, metric, target, netRefunds, reminder, expectedRevision + 1)
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                requireAccount(db, id)
                val current = read(db, id)
                if ((current == null && expectedRevision != -1L) ||
                    (current != null && current.revision != expectedRevision)
                ) {
                    throw IllegalStateException("年费设置已变化，请重新打开")
                }
                val criteriaChanged = current == null ||
                    current.startDate != startDate ||
                    current.zone != v.getAsString("zone") ||
                    current.metric != metric ||
                    BigDecimal(current.target).compareTo(BigDecimal(v.getAsString("target"))) != 0 ||
                    current.netRefunds != netRefunds
                if (criteriaChanged) v.put("last_notified_cycle", "")
                if (current == null) {
                    db.insertOrThrow("annual_fee_rules", null, v)
                } else if (db.update("annual_fee_rules", v, "account_id=? AND revision=?", arrayOf(id, expectedRevision.toString())) != 1) {
                    throw IllegalStateException("年费设置已变化")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        cancelNotification(context, id)
        CreditDueReminders.schedule(context)
        requestCheck(context)
    }

    @Throws(Exception::class)
    private fun bills(db: SQLiteDatabase): Map<String, JSONObject> {
        val result = LinkedHashMap<String, JSONObject>()
        db.rawQuery("SELECT id,raw FROM bills ORDER BY transaction_time,id", null).use { c ->
            while (c.moveToNext()) result[c.getString(0)] = JSONObject(c.getString(1))
        }
        CreditInstallmentStore.ensure(db)
        db.rawQuery(
            "SELECT s.original_bill_id,s.original_raw,s.plan_id FROM credit_installment_sources s LEFT JOIN credit_installment_archives a ON a.plan_id=s.plan_id WHERE a.plan_id IS NULL OR a.restored_at>0",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val original = JSONObject(c.getString(1)).put("feeConversionSource", c.getString(2))
                val key = c.getString(0)
                if (!result.containsKey(key)) result[key] = original
            }
        }
        return result
    }

    private fun selected(db: SQLiteDatabase, account: String): Set<String> {
        val result = HashSet<String>()
        db.rawQuery("SELECT bill_id FROM annual_fee_selections WHERE account_id=?", arrayOf(account)).use { c ->
            while (c.moveToNext()) result.add(c.getString(0))
        }
        return result
    }

    private fun selectionTimes(db: SQLiteDatabase, account: String): Map<String, Long> {
        val out = HashMap<String, Long>()
        db.rawQuery("SELECT bill_id,transaction_time FROM annual_fee_selections WHERE account_id=?", arrayOf(account)).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getLong(1)
        }
        return out
    }

    private fun eligible(bill: JSONObject, account: String): Boolean =
        account == bill.optString("accountId") &&
            bill.optInt("accountPostingVersion", -1) == 1 &&
            BillAccounting.direction(bill) == "expenses" &&
            !BillAccounting.refund(bill) &&
            BudgetStore.isCny(bill)

    private fun period(rule: Rule): AnnualFeeMath.Period =
        AnnualFeeMath.period(LocalDate.parse(rule.startDate), LocalDate.now(ZoneId.of(rule.zone)))

    @JvmStatic
    @Throws(Exception::class)
    fun progress(db: SQLiteDatabase, rule: Rule): Progress {
        val own = !db.inTransaction()
        if (own) db.beginTransaction()
        try {
            ensure(db)
            val latest = read(db, rule.account)
            if (latest == null || latest.revision != rule.revision) {
                throw IllegalStateException("年费规则已变化，请刷新后重试")
            }
            requireAccount(db, rule.account)
            val period = period(rule)
            val zone = ZoneId.of(rule.zone)
            val records = bills(db)
            val chosen = selected(db, rule.account)
            val selectionTimes = selectionTimes(db, rule.account)
            val entries = ArrayList<AnnualFeeMath.Entry>()
            var missing = 0
            val now = System.currentTimeMillis()
            val refunds = HashMap<String, BigDecimal>()
            val uncertainRefunds = HashSet<String>()
            if (rule.netRefunds) {
                for (bill in records.values) {
                    val parent = bill.optString("refundOf", "")
                    if (chosen.contains(parent) && bill.optLong("transactionTime") <= now && bill.optString("transactionType") == "income") {
                        if (!BudgetStore.isCny(bill)) {
                            uncertainRefunds.add(parent)
                            continue
                        }
                        refunds[parent] = (refunds[parent] ?: BigDecimal.ZERO)
                            .add(MoneyValues.parse(bill.optString("amount"), false))
                    }
                }
            }
            for (id in chosen) {
                val bill = records[id]
                if (bill == null || !eligible(bill, rule.account)) {
                    val original = selectionTimes[id] ?: 0L
                    if (original == 0L) {
                        missing++
                    } else {
                        val previous = Instant.ofEpochMilli(original).atZone(zone).toLocalDate()
                        if (!previous.isBefore(period.start) && previous.isBefore(period.end)) missing++
                    }
                    continue
                }
                val at = bill.getLong("transactionTime")
                val date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
                if (!period.started || date.isBefore(period.start) || !date.isBefore(period.end) || at > now) continue
                if (uncertainRefunds.contains(id)) {
                    missing++
                    continue
                }
                val amount = MoneyValues.parse(bill.getString("amount"), false)
                entries.add(AnnualFeeMath.Entry(date, amount, refunds[id] ?: BigDecimal.ZERO))
            }
            val totals = AnnualFeeMath.totals(entries, period, rule.netRefunds)
            val answer = Progress(period, totals.amount, totals.count, totals.months, missing, rule)
            if (own) db.setTransactionSuccessful()
            return answer
        } finally {
            if (own) db.endTransaction()
        }
    }

    @JvmStatic
    @Throws(Exception::class)
    fun choices(db: SQLiteDatabase, rule: Rule): List<Choice> {
        val own = !db.inTransaction()
        if (own) db.beginTransaction()
        try {
            ensure(db)
            val latest = read(db, rule.account)
            if (latest == null || latest.revision != rule.revision) {
                throw IllegalStateException("年费规则已变化，请刷新后重试")
            }
            requireAccount(db, rule.account)
            val period = period(rule)
            val chosen = selected(db, rule.account)
            val out = ArrayList<Choice>()
            val zone = ZoneId.of(rule.zone)
            val now = System.currentTimeMillis()
            for ((key, bill) in bills(db)) {
                if (!eligible(bill, rule.account)) continue
                val at = bill.getLong("transactionTime")
                val date = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
                if (!period.started || date.isBefore(period.start) || !date.isBefore(period.end) || at > now) continue
                val suffix = if (bill.has("feeConversionSource")) " · 原消费（已转换分期）" else ""
                val label = "$date  ¥${MoneyValues.parse(bill.getString("amount"), false).toPlainString()}  ${bill.optString("merchant_name")}$suffix"
                out.add(Choice(key, label, chosen.contains(key)))
            }
            if (own) db.setTransactionSuccessful()
            return out
        } finally {
            if (own) db.endTransaction()
        }
    }

    @JvmStatic
    @Synchronized
    @Throws(Exception::class)
    fun select(context: Context, expected: Rule, selected: Set<String>) {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                val actual = read(db, expected.account)
                if (actual == null || actual.revision != expected.revision) {
                    throw IllegalStateException("年费规则已变化，请重新打开")
                }
                val live = bills(db)
                val allowed = HashSet<String>()
                for (choice in choices(db, actual)) allowed.add(choice.id)
                if (!allowed.containsAll(selected)) {
                    throw IllegalArgumentException("所选交易不在当前周期或资料已变化")
                }
                for (id in allowed) {
                    db.delete("annual_fee_selections", "account_id=? AND bill_id=?", arrayOf(actual.account, id))
                    if (selected.contains(id)) {
                        val v = ContentValues().apply {
                            put("account_id", actual.account)
                            put("bill_id", id)
                            put("transaction_time", live[id]!!.getLong("transactionTime"))
                        }
                        db.insertOrThrow("annual_fee_selections", null, v)
                    }
                }
                val update = ContentValues().apply { put("revision", actual.revision + 1) }
                if (db.update("annual_fee_rules", update, "account_id=? AND revision=?", arrayOf(actual.account, actual.revision.toString())) != 1) {
                    throw IllegalStateException("年费规则已变化")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        cancelNotification(context, expected.account)
        requestCheck(context)
    }

    @JvmStatic
    @Synchronized
    @Throws(Exception::class)
    fun removeMissing(context: Context, expected: Rule) {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                val current = read(db, expected.account)
                if (current == null || current.revision != expected.revision) {
                    throw IllegalStateException("年费规则已变化")
                }
                val live = bills(db)
                for (id in selected(db, current.account)) {
                    val bill = live[id]
                    if (bill == null || !eligible(bill, current.account)) {
                        db.delete("annual_fee_selections", "account_id=? AND bill_id=?", arrayOf(current.account, id))
                    }
                }
                val value = ContentValues().apply { put("revision", current.revision + 1) }
                db.update("annual_fee_rules", value, "account_id=? AND revision=?", arrayOf(current.account, current.revision.toString()))
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        cancelNotification(context, expected.account)
        requestCheck(context)
    }

    @JvmStatic
    fun remindersEnabled(db: SQLiteDatabase?): Boolean {
        ensure(db)
        if (db == null || !tableExists(db, "annual_fee_rules")) return false
        db.rawQuery("SELECT 1 FROM annual_fee_rules WHERE reminder=1 LIMIT 1", null).use { c ->
            return c.moveToFirst()
        }
    }

    @JvmStatic
    @Synchronized
    fun checkReminders(context: Context) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        try {
            val ledger = Ledger(context)
            try {
                val db = ledger.writableDatabase
                ensure(db)
                val ids = ArrayList<String>()
                db.rawQuery("SELECT account_id FROM annual_fee_rules WHERE reminder=1", null).use { c ->
                    while (c.moveToNext()) ids.add(c.getString(0))
                }
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                manager.createNotificationChannel(
                    NotificationChannel("annual_fee", "年费达标提醒", NotificationManager.IMPORTANCE_DEFAULT)
                )
                if (manager.getNotificationChannel("annual_fee").importance == NotificationManager.IMPORTANCE_NONE) return
                for (id in ids) {
                    try {
                        db.beginTransaction()
                        try {
                            val rule = read(db, id)
                            if (rule == null || !rule.reminder) continue
                            val progress = progress(db, rule)
                            if (!progress.met) {
                                cancelNotification(context, id)
                                continue
                            }
                            val cycle = progress.start.toString()
                            val alreadyNotified = db.rawQuery(
                                "SELECT last_notified_cycle FROM annual_fee_rules WHERE account_id=?",
                                arrayOf(id)
                            ).use { c ->
                                !c.moveToFirst() || cycle == c.getString(0)
                            }
                            if (alreadyNotified) continue
                            val open = Intent(context, AnnualFeeActivity::class.java)
                                .putExtra("account_id", id)
                                .setData(Uri.parse("ledger://annual-fee/${Uri.encode(id)}"))
                            val tap = PendingIntent.getActivity(
                                context,
                                4562,
                                open,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )
                            manager.notify(
                                "annual-fee:$id",
                                0,
                                NotificationCompat.Builder(context, "annual_fee")
                                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                                    .setContentTitle("账内年费门槛已达标")
                                    .setContentText("选定交易已达到所设门槛，请核实银行的免年费条件。")
                                    .setContentIntent(tap)
                                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                                    .setAutoCancel(true)
                                    .build()
                            )
                            val notified = ContentValues().apply { put("last_notified_cycle", cycle) }
                            if (db.update("annual_fee_rules", notified, "account_id=? AND revision=?", arrayOf(id, rule.revision.toString())) != 1) {
                                throw IllegalStateException("年费规则已变化")
                            }
                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                    } catch (_: Exception) {
                    }
                }
            } finally {
                ledger.close()
            }
        } catch (_: Exception) {
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(db: SQLiteDatabase, root: JSONObject) {
        ensure(db)
        for (table in arrayOf("annual_fee_rules", "annual_fee_selections")) {
            val rows = JSONArray()
            db.rawQuery("SELECT * FROM $table ORDER BY account_id", null).use { c ->
                while (c.moveToNext()) {
                    val row = JSONObject()
                    for (i in 0 until c.columnCount) {
                        if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) {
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
    fun readBackup(db: SQLiteDatabase, root: JSONObject, freshAccounts: Set<String>) {
        if (!db.inTransaction()) throw IllegalStateException("年费规则导入必须在事务中执行")
        for (key in arrayOf("annual_fee_rules", "annual_fee_selections")) {
            if (root.has(key) && root.opt(key) !is JSONArray) {
                throw JSONException("年费备份数组格式无效")
            }
        }
        try {
            val seen = HashSet<String>()
            val fresh = HashSet<String>()
            val rules = root.optJSONArray("annual_fee_rules")
            if (rules != null) {
                for (i in 0 until rules.length()) {
                    val item = rules.getJSONObject(i)
                    val id = item.getString("account_id")
                    if ((item.getInt("net_refunds") != 0 && item.getInt("net_refunds") != 1) ||
                        (item.optInt("reminder", 0) != 0 && item.optInt("reminder", 0) != 1)
                    ) {
                        throw IllegalArgumentException("年费开关状态无效")
                    }
                    if (!seen.add(id)) throw IllegalArgumentException("年费账户重复")
                    val v = values(
                        id,
                        item.getString("start_date"),
                        item.getString("zone"),
                        item.getString("metric"),
                        item.getString("target"),
                        item.getInt("net_refunds") == 1,
                        false,
                        item.getLong("revision")
                    )
                    requireAccount(db, id, true)
                    val existing = read(db, id)
                    if (existing != null) {
                        for (key in arrayOf("start_date", "zone", "metric", "target", "net_refunds", "revision")) {
                            val value = when (key) {
                                "net_refunds" -> if (existing.netRefunds) "1" else "0"
                                "revision" -> existing.revision.toString()
                                "start_date" -> existing.startDate
                                "zone" -> existing.zone
                                "metric" -> existing.metric
                                else -> existing.target
                            }
                            if (value != v.getAsString(key)) {
                                throw IllegalArgumentException("已有不同年费规则")
                            }
                        }
                        continue
                    }
                    if (!freshAccounts.contains(id)) throw IllegalArgumentException("新增年费规则涉及已有账户，不能自动合并")
                    db.insertOrThrow("annual_fee_rules", null, v)
                    fresh.add(id)
                }
            }
            val selections = root.optJSONArray("annual_fee_selections")
            val keys = HashSet<String>()
            if (selections != null) {
                for (i in 0 until selections.length()) {
                    val row = selections.getJSONObject(i)
                    val id = row.getString("account_id")
                    val bill = row.getString("bill_id")
                    if (bill.isEmpty() || !keys.add("$id:$bill") || read(db, id) == null) {
                        throw IllegalArgumentException("年费交易选择无效或重复")
                    }
                    val exists = db.rawQuery(
                        "SELECT transaction_time FROM annual_fee_selections WHERE account_id=? AND bill_id=?",
                        arrayOf(id, bill)
                    ).use { c ->
                        val found = c.moveToFirst()
                        if (found && row.has("transaction_time") && c.getLong(0) != row.getLong("transaction_time")) {
                            throw IllegalArgumentException("已有年费交易选择时间冲突")
                        }
                        found
                    }
                    if (exists) continue
                    if (!fresh.contains(id)) throw IllegalArgumentException("不能向已有年费规则追加外部交易选择")
                    val at = row.optLong("transaction_time", 0)
                    if (at < 0) throw IllegalArgumentException("年费交易选择时间无效")
                    val v = ContentValues().apply {
                        put("account_id", id)
                        put("bill_id", bill)
                        put("transaction_time", at)
                    }
                    db.insertOrThrow("annual_fee_selections", null, v)
                }
            }
        } catch (e: JSONException) {
            throw e
        } catch (e: Exception) {
            throw JSONException("年费规则导入失败：${e.message}")
        }
    }
}
