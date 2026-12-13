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
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Definitions and immutable occurrences; account posting is atomic with each occurrence. */
internal object RecurringStore {
    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS recurring_tasks(id TEXT PRIMARY KEY,name TEXT NOT NULL,amount TEXT NOT NULL,direction TEXT NOT NULL,category TEXT NOT NULL,account_id TEXT NOT NULL,remarks TEXT NOT NULL,unit TEXT NOT NULL,interval_value INTEGER NOT NULL,anchor INTEGER NOT NULL,zone TEXT NOT NULL,max_count INTEGER NOT NULL,end_at INTEGER NOT NULL,next_index INTEGER NOT NULL DEFAULT 0,paused INTEGER NOT NULL DEFAULT 0,automatic INTEGER NOT NULL DEFAULT 0,ended INTEGER NOT NULL DEFAULT 0,revision INTEGER NOT NULL DEFAULT 0,last_error TEXT NOT NULL DEFAULT '',book_id TEXT NOT NULL DEFAULT '')"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS recurring_occurrences(task_id TEXT NOT NULL,period_index INTEGER NOT NULL,bill_id TEXT NOT NULL UNIQUE,due_at INTEGER NOT NULL,executed_at INTEGER NOT NULL,PRIMARY KEY(task_id,period_index))"
        )
        var hasBookId = false
        db.rawQuery("PRAGMA table_info(recurring_tasks)", null).use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == "book_id") {
                    hasBookId = true
                    break
                }
            }
        }
        if (!hasBookId && !db.isReadOnly) {
            db.execSQL("ALTER TABLE recurring_tasks ADD COLUMN book_id TEXT NOT NULL DEFAULT ''")
        }
    }

    class Task(c: Cursor) {
        @JvmField val id: String = c.getString(c.getColumnIndexOrThrow("id"))
        @JvmField val name: String = c.getString(c.getColumnIndexOrThrow("name"))
        @JvmField val amount: String = c.getString(c.getColumnIndexOrThrow("amount"))
        @JvmField val direction: String = c.getString(c.getColumnIndexOrThrow("direction"))
        @JvmField val category: String = c.getString(c.getColumnIndexOrThrow("category"))
        @JvmField val account: String = c.getString(c.getColumnIndexOrThrow("account_id"))
        @JvmField val remarks: String = c.getString(c.getColumnIndexOrThrow("remarks"))
        @JvmField val unit: String = c.getString(c.getColumnIndexOrThrow("unit"))
        @JvmField val zone: String = c.getString(c.getColumnIndexOrThrow("zone"))
        @JvmField val interval: Int = c.getInt(c.getColumnIndexOrThrow("interval_value"))
        @JvmField val maxCount: Int = c.getInt(c.getColumnIndexOrThrow("max_count"))
        @JvmField val anchor: Long = c.getLong(c.getColumnIndexOrThrow("anchor"))
        @JvmField val endAt: Long = c.getLong(c.getColumnIndexOrThrow("end_at"))
        @JvmField val nextIndex: Long = c.getLong(c.getColumnIndexOrThrow("next_index"))
        @JvmField val revision: Long = c.getLong(c.getColumnIndexOrThrow("revision"))
        @JvmField val paused: Boolean = c.getInt(c.getColumnIndexOrThrow("paused")) != 0
        @JvmField val automatic: Boolean = c.getInt(c.getColumnIndexOrThrow("automatic")) != 0
        @JvmField val ended: Boolean = c.getInt(c.getColumnIndexOrThrow("ended")) != 0
        @JvmField val lastError: String = c.getString(c.getColumnIndexOrThrow("last_error"))
        @JvmField val bookId: String

        init {
            val bookCol = c.getColumnIndex("book_id")
            val rawBook = if (bookCol >= 0) c.getString(bookCol) else null
            bookId = rawBook ?: ""
        }
    }

    @JvmStatic
    fun read(db: SQLiteDatabase, id: String): Task {
        ensure(db)
        db.rawQuery("SELECT * FROM recurring_tasks WHERE id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) throw IllegalStateException("周期任务不存在")
            return Task(c)
        }
    }

    @JvmStatic
    fun list(db: SQLiteDatabase): List<Task> {
        ensure(db)
        val tasks = ArrayList<Task>()
        db.rawQuery("SELECT * FROM recurring_tasks ORDER BY ended,anchor,rowid", null).use { c ->
            while (c.moveToNext()) tasks.add(Task(c))
        }
        return tasks
    }

    @JvmStatic
    fun due(task: Task): Long = RecurringDates.due(task.anchor, task.zone, task.unit, task.interval, task.nextIndex)

    @JvmStatic
    fun frequency(task: Task): String {
        val unitLabel = when (task.unit) {
            "day" -> "天"
            "week" -> "周"
            "month" -> "个月"
            "quarter" -> "个季度"
            else -> "年"
        }
        return "每 ${task.interval} $unitLabel"
    }

    private fun validateAccount(db: SQLiteDatabase, account: String) {
        if (account.isEmpty()) return
        db.rawQuery(
            "SELECT p.account_type,p.currency FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",
            arrayOf(account)
        ).use { c ->
            if (!c.moveToFirst() || c.getString(0) != "normal" || c.getString(1) != "CNY") {
                throw IllegalArgumentException("周期任务须选择明确为人民币的普通账户")
            }
        }
    }

    @JvmStatic
    fun create(
        context: Context,
        name: String,
        amount: String,
        direction: String,
        category: String,
        account: String,
        remarks: String,
        unit: String,
        interval: Int,
        anchor: Long,
        zone: String,
        maxCount: Int,
        endAt: Long
    ): String {
        val trimmedName = name.trim()
        require(trimmedName.isNotEmpty() && trimmedName.length <= 120 && remarks.length <= 500) { "名称或备注长度无效" }
        val money = BudgetStore.money(amount)
        require(
            money.signum() > 0 &&
                (direction == "income" || direction == "expenses") &&
                maxCount in 0..1_000_000 &&
                endAt >= 0 &&
                (endAt == 0L || endAt >= anchor)
        ) { "任务金额、方向或结束条件无效" }
        RecurringDates.due(anchor, zone, unit, interval, 0)
        val id = UUID.randomUUID().toString()
        val bookId = BookStore.getActiveBookId(context)
        val v = ContentValues().apply {
            put("id", id)
            put("name", trimmedName)
            put("amount", money.toPlainString())
            put("direction", direction)
            put("category", if (category.isEmpty()) "other" else category)
            put("account_id", account)
            put("remarks", remarks)
            put("unit", unit)
            put("interval_value", interval)
            put("anchor", anchor)
            put("zone", ZoneId.of(zone).id)
            put("max_count", maxCount)
            put("end_at", endAt)
            put("book_id", bookId)
        }
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            AccountProfiles.ensure(db)
            db.beginTransaction()
            try {
                validateAccount(db, account)
                db.insertOrThrow("recurring_tasks", null, v)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        RecurringRunner.schedule(context)
        return id
    }

    private fun checkRevision(actual: Task, expected: Task) {
        if (actual.revision != expected.revision) throw IllegalStateException("任务已更新，请重新打开")
    }

    @JvmStatic
    fun setFlags(context: Context, expected: Task, paused: Boolean, automatic: Boolean, ended: Boolean) {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                val current = read(db, expected.id)
                checkRevision(current, expected)
                if (current.ended && !ended) throw IllegalStateException("已终止任务不能重新启用，请新建任务")
                if (!ended) validateAccount(db, current.account)
                val v = ContentValues().apply {
                    put("paused", if (paused) 1 else 0)
                    put("automatic", if (automatic && !ended) 1 else 0)
                    put("ended", if (ended) 1 else 0)
                    put("revision", current.revision + 1)
                    put("last_error", "")
                }
                if (db.update("recurring_tasks", v, "id=? AND revision=?", arrayOf(current.id, current.revision.toString())) != 1) {
                    throw IllegalStateException("任务已变化")
                }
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
    fun edit(context: Context, expected: Task, name: String, amount: String, remarks: String) {
        val trimmedName = name.trim()
        require(trimmedName.isNotEmpty() && trimmedName.length <= 120 && remarks.length <= 500) { "名称或备注长度无效" }
        val value = BudgetStore.money(amount)
        require(value.signum() > 0) { "金额须大于零" }
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            try {
                val current = read(db, expected.id)
                checkRevision(current, expected)
                if (current.ended) throw IllegalStateException("任务已结束")
                val update = ContentValues().apply {
                    put("name", trimmedName)
                    put("amount", value.toPlainString())
                    put("remarks", remarks)
                    put("revision", current.revision + 1)
                    put("last_error", "")
                }
                if (db.update("recurring_tasks", update, "id=? AND revision=?", arrayOf(current.id, current.revision.toString())) != 1) {
                    throw IllegalStateException("任务已变化")
                }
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
    fun execute(context: Context, expected: Task, allowEarly: Boolean): String =
        executeInternal(context, expected, allowEarly, true)

    @Throws(Exception::class)
    private fun executeInternal(context: Context, expected: Task, allowEarly: Boolean, reschedule: Boolean): String {
        val changes: Map<String, BigDecimal>
        val billId: String
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            AccountProfiles.ensure(db)
            db.beginTransaction()
            try {
                val task = read(db, expected.id)
                checkRevision(task, expected)
                if (task.ended || task.paused) throw IllegalStateException("任务已暂停或结束")
                val scheduled = due(task)
                val now = System.currentTimeMillis()
                if ((task.maxCount > 0 && task.nextIndex >= task.maxCount) || (task.endAt > 0 && scheduled > task.endAt)) {
                    throw IllegalStateException("任务已达到结束条件")
                }
                if (!allowEarly && scheduled > now) throw IllegalStateException("任务尚未到期")
                validateAccount(db, task.account)
                billId = UUID.nameUUIDFromBytes("recurring:${task.id}:${task.nextIndex}".toByteArray(StandardCharsets.UTF_8)).toString()
                db.rawQuery(
                    "SELECT bill_id FROM recurring_occurrences WHERE task_id=? AND period_index=?",
                    arrayOf(task.id, task.nextIndex.toString())
                ).use { existing ->
                    if (existing.moveToFirst()) throw IllegalStateException("该期已执行，请核对任务记录")
                }
                val transactionTime = if (scheduled > now) now else scheduled
                val bill = JSONObject()
                    .put("billId", billId)
                    .put("transactionTime", transactionTime)
                    .put("transactionType", task.direction)
                    .put("amount", task.amount)
                    .put("category", task.category)
                    .put("merchant_name", task.name)
                    .put("remarks", task.remarks)
                    .put("type", "recurring_bill")
                    .put("recurringTaskId", task.id)
                    .put("recurringPeriod", task.nextIndex)
                    .put("currency", "CNY")
                    .put("isDuplicate", false)
                var billBookId = if (task.bookId.trim().isEmpty()) BookStore.getActiveBookId(context) else task.bookId.trim()
                if (BookStore.DEFAULT_BOOK_ID != billBookId && tableExists(db, "books")) {
                    db.rawQuery("SELECT 1 FROM books WHERE id=? AND is_deleted=0", arrayOf(billBookId)).use { bc ->
                        if (!bc.moveToFirst()) billBookId = BookStore.DEFAULT_BOOK_ID
                    }
                }
                if (billBookId.isNotEmpty()) bill.put("bookId", billBookId)
                if (task.account.isNotEmpty()) {
                    bill.put("accountId", task.account)
                    bill.put("accountPostingVersion", 1)
                }
                Ledger.validateBill(bill)
                val row = ContentValues().apply {
                    put("id", billId)
                    put("transaction_time", transactionTime)
                    put("raw", bill.toString())
                }
                db.insertOrThrow("bills", null, row)
                changes = AccountPosting.applyChange(db, null, bill)
                val occurrence = ContentValues().apply {
                    put("task_id", task.id)
                    put("period_index", task.nextIndex)
                    put("bill_id", billId)
                    put("due_at", scheduled)
                    put("executed_at", now)
                }
                db.insertOrThrow("recurring_occurrences", null, occurrence)
                val next = task.nextIndex + 1
                var ended = task.maxCount > 0 && next >= task.maxCount
                try {
                    val nextDue = RecurringDates.due(task.anchor, task.zone, task.unit, task.interval, next)
                    ended = ended || (task.endAt > 0 && nextDue > task.endAt)
                } catch (_: IllegalArgumentException) {
                    ended = true
                }
                val update = ContentValues().apply {
                    put("next_index", next)
                    put("revision", task.revision + 1)
                    put("ended", if (ended) 1 else 0)
                    put("last_error", "")
                }
                if (db.update("recurring_tasks", update, "id=? AND revision=?", arrayOf(task.id, task.revision.toString())) != 1) {
                    throw IllegalStateException("任务已变化")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            AccountBalanceAlert.changedAfterCommit(context, db, changes)
        } finally {
            ledger.close()
        }
        if (reschedule) {
            RecurringRunner.schedule(context)
            CreditDueReminders.requestCheck(context)
        }
        return billId
    }

    @JvmStatic
    fun processDue(context: Context): Int {
        val started = SystemClock.elapsedRealtime()
        var generated = 0
        val tasks: List<Task>
        val readLedger = Ledger(context)
        try {
            tasks = list(readLedger.writableDatabase)
        } finally {
            readLedger.close()
        }
        for (first in tasks) {
            var task = first
            while (task.automatic && !task.paused && !task.ended && generated < 100 &&
                SystemClock.elapsedRealtime() - started < 5000
            ) {
                try {
                    if (due(task) > System.currentTimeMillis()) break
                    executeInternal(context, task, false, false)
                    generated++
                    val refreshLedger = Ledger(context)
                    try {
                        task = read(refreshLedger.writableDatabase, task.id)
                    } finally {
                        refreshLedger.close()
                    }
                } catch (error: Exception) {
                    try {
                        val errLedger = Ledger(context)
                        try {
                            val v = ContentValues().apply {
                                put("last_error", error.message ?: "执行失败，请核对")
                            }
                            errLedger.writableDatabase.update(
                                "recurring_tasks",
                                v,
                                "id=? AND revision=?",
                                arrayOf(task.id, task.revision.toString())
                            )
                        } finally {
                            errLedger.close()
                        }
                    } catch (_: Exception) {
                    }
                    break
                }
            }
        }
        return generated
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(db: SQLiteDatabase, root: JSONObject) {
        ensure(db)
        RecurringEnhancements.ensure(db)
        for (table in arrayOf("recurring_tasks", "recurring_occurrences", "recurring_trash")) {
            val rows = JSONArray()
            db.rawQuery("SELECT * FROM $table", null).use { c ->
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
    fun readBackup(db: SQLiteDatabase, root: JSONObject) {
        if (!db.inTransaction()) throw IllegalStateException("周期任务导入必须在事务中执行")
        ensure(db)
        RecurringEnhancements.ensure(db)
        try {
            val fresh = HashSet<String>()
            val seen = HashSet<String>()
            val tasks = root.optJSONArray("recurring_tasks")
            if (tasks != null) {
                for (i in 0 until tasks.length()) {
                    val item = tasks.getJSONObject(i)
                    val id = item.getString("id")
                    if (id.trim().isEmpty() || !seen.add(id)) {
                        throw IllegalArgumentException("周期任务标识无效或重复")
                    }
                    val values = ContentValues()
                    for (key in arrayOf("id", "name", "direction", "category", "account_id", "remarks", "unit", "zone")) {
                        values.put(key, item.getString(key))
                    }
                    val amount = BudgetStore.money(item.getString("amount"))
                    if (amount.signum() <= 0) throw IllegalArgumentException("周期金额必须大于零")
                    values.put("amount", amount.toPlainString())
                    val anchor = item.getLong("anchor")
                    val index = item.getLong("next_index")
                    val end = item.getLong("end_at")
                    val revision = item.getLong("revision")
                    val interval = item.getInt("interval_value")
                    val count = item.getInt("max_count")
                    if (index < 0 || index > 1_000_000 || count < 0 || count > 1_000_000 ||
                        revision < 0 || end < 0 || (end > 0 && end < anchor) ||
                        (item.getString("direction") != "expenses" && item.getString("direction") != "income") ||
                        item.getString("name").trim().isEmpty()
                    ) {
                        throw IllegalArgumentException("周期任务参数无效")
                    }
                    RecurringDates.due(anchor, item.getString("zone"), item.getString("unit"), interval, 0)
                    if (count > 0 && index > count) throw IllegalArgumentException("已执行期数超过总期数")
                    values.put("anchor", anchor)
                    values.put("interval_value", interval)
                    values.put("max_count", count)
                    values.put("end_at", end)
                    values.put("next_index", index)
                    values.put("revision", revision)
                    val ended = item.getInt("ended")
                    if (ended != 0 && ended != 1) throw IllegalArgumentException("周期结束状态无效")
                    if (ended == 0) {
                        RecurringDates.due(anchor, item.getString("zone"), item.getString("unit"), interval, index)
                        if (count > 0 && index >= count) throw IllegalArgumentException("周期结束状态与期数不一致")
                    }
                    values.put("ended", ended)
                    values.put("paused", 1)
                    values.put("automatic", 0)
                    values.put("last_error", "备份恢复后已暂停，请核对后启用")
                    values.put("book_id", item.optString("book_id", "").trim())
                    val matched = db.rawQuery("SELECT * FROM recurring_tasks WHERE id=?", arrayOf(id)).use { c ->
                        if (c.moveToFirst()) {
                            for (key in arrayOf(
                                "name", "amount", "direction", "category", "account_id", "remarks",
                                "unit", "zone", "anchor", "interval_value", "max_count", "end_at", "next_index"
                            )) {
                                if (c.getString(c.getColumnIndexOrThrow(key)) != values.getAsString(key)) {
                                    throw IllegalArgumentException("同标识周期任务内容冲突")
                                }
                            }
                            val bookCol = c.getColumnIndex("book_id")
                            if (item.has("book_id") && bookCol >= 0 &&
                                c.getString(bookCol) != values.getAsString("book_id")
                            ) {
                                throw IllegalArgumentException("同标识周期任务内容冲突")
                            }
                            true
                        } else {
                            false
                        }
                    }
                    if (matched) continue
                    val account = item.getString("account_id")
                    if (account.isNotEmpty()) {
                        var exists = db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", arrayOf(account)).use {
                            it.moveToFirst()
                        }
                        if (!exists) {
                            exists = db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?", arrayOf(account)).use {
                                it.moveToFirst()
                            }
                        }
                        if (!exists) throw IllegalArgumentException("周期任务引用账户缺失")
                    }
                    db.insertOrThrow("recurring_tasks", null, values)
                    fresh.add(id)
                }
            }
            val occurrenceKeys = HashSet<String>()
            val occurrences = root.optJSONArray("recurring_occurrences")
            if (occurrences != null) {
                for (i in 0 until occurrences.length()) {
                    val row = occurrences.getJSONObject(i)
                    val taskId = row.getString("task_id")
                    val billId = row.getString("bill_id")
                    val index = row.getLong("period_index")
                    val due = row.getLong("due_at")
                    val executed = row.getLong("executed_at")
                    if (!occurrenceKeys.add("$taskId:$index")) throw IllegalArgumentException("周期期次重复")
                    val task = read(db, taskId)
                    val expected = UUID.nameUUIDFromBytes("recurring:$taskId:$index".toByteArray(StandardCharsets.UTF_8)).toString()
                    if (index < 0 || index >= task.nextIndex || expected != billId || executed <= 0 ||
                        due != RecurringDates.due(task.anchor, task.zone, task.unit, task.interval, index)
                    ) {
                        throw IllegalArgumentException("周期执行记录无效")
                    }
                    val matched = db.rawQuery(
                        "SELECT bill_id,due_at,executed_at FROM recurring_occurrences WHERE task_id=? AND period_index=?",
                        arrayOf(taskId, index.toString())
                    ).use { c ->
                        if (c.moveToFirst()) {
                            if (billId != c.getString(0) || due != c.getLong(1) || executed != c.getLong(2)) {
                                throw IllegalArgumentException("周期执行记录冲突")
                            }
                            true
                        } else {
                            false
                        }
                    }
                    if (matched) continue
                    if (!fresh.contains(taskId)) throw IllegalArgumentException("新增期次涉及已有任务，不能自动合并")
                    for (table in arrayOf("bills", "recycled_bills")) {
                        if (tableExists(db, table)) {
                            db.rawQuery("SELECT raw FROM $table WHERE id=?", arrayOf(billId)).use { c ->
                                if (c.moveToFirst()) {
                                    val bill = JSONObject(c.getString(0))
                                    if (taskId != bill.optString("recurringTaskId") || index != bill.optLong("recurringPeriod", -1)) {
                                        throw IllegalArgumentException("周期明细与执行记录不一致")
                                    }
                                }
                            }
                        }
                    }
                    val value = ContentValues().apply {
                        put("task_id", taskId)
                        put("period_index", index)
                        put("bill_id", billId)
                        put("due_at", due)
                        put("executed_at", executed)
                    }
                    db.insertOrThrow("recurring_occurrences", null, value)
                }
            }
            for (id in fresh) {
                val task = read(db, id)
                db.rawQuery("SELECT COUNT(*) FROM recurring_occurrences WHERE task_id=?", arrayOf(id)).use { c ->
                    c.moveToFirst()
                    if (c.getLong(0) != task.nextIndex) throw IllegalArgumentException("周期执行历史不完整")
                }
            }
            val trash = root.optJSONArray("recurring_trash")
            if (trash != null) {
                val trashSeen = HashSet<String>()
                for (i in 0 until trash.length()) {
                    val row = trash.getJSONObject(i)
                    val id = row.getString("id")
                    if (id.trim().isEmpty() || !trashSeen.add(id)) {
                        throw IllegalArgumentException("回收站周期任务标识无效或重复")
                    }
                    if (seen.contains(id)) throw IllegalArgumentException("回收站周期任务与有效任务冲突")
                    val rawJson = row.getString("raw_json")
                    val payload = JSONObject(rawJson)
                    val taskObj = payload.getJSONObject("task")
                    if (id != taskObj.getString("id")) throw IllegalArgumentException("回收站周期任务标识不一致")
                    val nextIndex = taskObj.optLong("next_index", 0)
                    if (nextIndex < 0 || nextIndex > 1_000_000) throw IllegalArgumentException("回收站周期期次无效")
                    val trashOccs = payload.optJSONArray("occurrences")
                    if (trashOccs != null) {
                        for (j in 0 until trashOccs.length()) {
                            val occ = trashOccs.getJSONObject(j)
                            val pIdx = occ.getLong("period_index")
                            val billId = occ.getString("bill_id")
                            val expected = UUID.nameUUIDFromBytes("recurring:$id:$pIdx".toByteArray(StandardCharsets.UTF_8)).toString()
                            if (id != occ.getString("task_id") || pIdx < 0 || pIdx >= nextIndex || expected != billId) {
                                throw IllegalArgumentException("回收站周期执行记录无效")
                            }
                        }
                    }
                    val activeExists = db.rawQuery("SELECT 1 FROM recurring_tasks WHERE id=?", arrayOf(id)).use {
                        it.moveToFirst()
                    }
                    if (activeExists) continue
                    val tv = ContentValues().apply {
                        put("id", id)
                        put("name", row.getString("name"))
                        put("raw_json", rawJson)
                        put("deleted_at", maxOf(0L, row.optLong("deleted_at", 0L)))
                    }
                    db.insertWithOnConflict("recurring_trash", null, tv, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
        } catch (e: JSONException) {
            throw e
        } catch (e: Exception) {
            throw JSONException("周期任务导入失败：${e.message}")
        }
    }

    private fun tableExists(db: SQLiteDatabase, table: String): Boolean {
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table)).use { c ->
            return c.moveToFirst()
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun validateBillLinks(db: SQLiteDatabase) {
        RecurringEnhancements.ensure(db)
        val trashCache = HashMap<String, JSONObject>()
        db.rawQuery("SELECT id,raw_json FROM recurring_trash", null).use { tc ->
            while (tc.moveToNext()) {
                try {
                    trashCache[tc.getString(0)] = JSONObject(tc.getString(1))
                } catch (_: JSONException) {
                }
            }
        }
        for (table in arrayOf("bills", "recycled_bills")) {
            if (!tableExists(db, table)) continue
            db.rawQuery("SELECT id,raw FROM $table WHERE raw LIKE ?", arrayOf("%recurringTaskId%")).use { c ->
                while (c.moveToNext()) {
                    val billId = c.getString(0)
                    val bill = JSONObject(c.getString(1))
                    val taskId = bill.optString("recurringTaskId", "")
                    if (taskId.isEmpty()) continue
                    val index = bill.optLong("recurringPeriod", -1)
                    val expected = UUID.nameUUIDFromBytes("recurring:$taskId:$index".toByteArray(StandardCharsets.UTF_8)).toString()
                    if (index < 0 || expected != billId) throw JSONException("周期账单标识与期次不一致")
                    val inTasks = db.rawQuery("SELECT next_index FROM recurring_tasks WHERE id=?", arrayOf(taskId)).use { task ->
                        val found = task.moveToFirst()
                        if (found && index >= task.getLong(0)) {
                            throw JSONException("周期账单的任务或执行期次缺失")
                        }
                        found
                    }
                    if (inTasks) {
                        db.rawQuery(
                            "SELECT bill_id FROM recurring_occurrences WHERE task_id=? AND period_index=?",
                            arrayOf(taskId, index.toString())
                        ).use { entry ->
                            if (!entry.moveToFirst() || billId != entry.getString(0)) {
                                throw JSONException("周期账单缺少对应执行记录")
                            }
                        }
                        continue
                    }
                    val trashed = trashCache[taskId]
                    if (trashed != null) {
                        val trashedTask = trashed.optJSONObject("task")
                        val nextIndex = trashedTask?.optLong("next_index", -1) ?: -1L
                        if (index >= nextIndex) throw JSONException("回收站周期账单的任务或执行期次缺失")
                        var matchedOcc = false
                        val occs = trashed.optJSONArray("occurrences")
                        if (occs != null) {
                            for (i in 0 until occs.length()) {
                                val occ = occs.optJSONObject(i)
                                if (occ != null && occ.optLong("period_index", -1) == index &&
                                    billId == occ.optString("bill_id", "")
                                ) {
                                    matchedOcc = true
                                    break
                                }
                            }
                        }
                        if (!matchedOcc) throw JSONException("回收站周期账单缺少对应执行记录")
                        continue
                    }
                    bill.remove("recurringTaskId")
                    bill.remove("recurringPeriod")
                    val cv = ContentValues().apply { put("raw", bill.toString()) }
                    db.update(table, cv, "id=?", arrayOf(billId))
                }
            }
        }
    }

    @JvmStatic
    fun history(db: SQLiteDatabase, id: String): List<String> {
        ensure(db)
        val rows = ArrayList<String>()
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        db.rawQuery(
            "SELECT period_index,due_at,executed_at,bill_id FROM recurring_occurrences WHERE task_id=? ORDER BY period_index DESC LIMIT 100",
            arrayOf(id)
        ).use { c ->
            while (c.moveToNext()) {
                rows.add(
                    "第 ${c.getLong(0) + 1} 期 · 计划 ${format.format(Date(c.getLong(1)))}\n" +
                        "执行 ${format.format(Date(c.getLong(2)))} · ${c.getString(3)}"
                )
            }
        }
        return rows
    }
}
