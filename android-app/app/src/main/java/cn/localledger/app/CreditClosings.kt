package cn.localledger.app

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.ArrayList
import java.util.Comparator
import java.util.Date
import java.util.Locale
import java.util.Objects
import java.util.TreeMap
import kotlin.math.max

/** Immutable account-local closing versions. No method posts money or changes balances. */
object CreditClosings {
    private const val TABLE = "credit_statement_versions"
    private val MAX = BigDecimal("9999999999999.99")

    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS credit_statement_versions(account_id TEXT NOT NULL,bucket_id TEXT NOT NULL,version INTEGER NOT NULL,policy_created_at INTEGER NOT NULL,statement_date TEXT NOT NULL,issued TEXT NOT NULL,financial_hash TEXT NOT NULL,records_snapshot TEXT NOT NULL,confirmed_at INTEGER NOT NULL,reason TEXT NOT NULL,PRIMARY KEY(account_id,bucket_id,version))")
    }

    class Change(
        @JvmField val bucketId: String,
        @JvmField val oldVersion: Long,
        @JvmField val oldIssued: String,
        val oldHash: String,
        @JvmField val newIssued: String,
        @JvmField val newHash: String,
        @JvmField val records: String,
        @JvmField val policyCreatedAt: Long,
        @JvmField val statementDate: String
    )

    private class Stored(c: Cursor) {
        val account: String = c.getString(c.getColumnIndexOrThrow("account_id"))
        val bucket: String = c.getString(c.getColumnIndexOrThrow("bucket_id"))
        val date: String = c.getString(c.getColumnIndexOrThrow("statement_date"))
        val issued: String = c.getString(c.getColumnIndexOrThrow("issued"))
        val hash: String = c.getString(c.getColumnIndexOrThrow("financial_hash"))
        val records: String = c.getString(c.getColumnIndexOrThrow("records_snapshot"))
        val reason: String = c.getString(c.getColumnIndexOrThrow("reason"))
        val version: Long = c.getLong(c.getColumnIndexOrThrow("version"))
        val policy: Long = c.getLong(c.getColumnIndexOrThrow("policy_created_at"))
        val confirmed: Long = c.getLong(c.getColumnIndexOrThrow("confirmed_at"))
    }

    private fun money(text: String?, positive: Boolean): BigDecimal {
        if (text == null || text.length > 40) throw IllegalArgumentException("出账金额格式无效")
        val amount = BigDecimal(text)
        if (amount.signum() < 0 || (positive && amount.signum() == 0) || amount.scale() > 2 || amount > MAX) {
            throw IllegalArgumentException("出账金额须在支持范围内，最多两位小数")
        }
        return amount.setScale(2)
    }

    @Throws(JSONException::class)
    private fun integer(row: JSONObject, key: String): Long {
        val value = row.get(key).toString()
        if (!value.matches(Regex("[0-9]{1,18}"))) throw IllegalArgumentException("整数格式无效：$key")
        return value.toLong()
    }

    @Throws(JSONException::class)
    private fun rules(policy: JSONObject): CreditStatementEngine.Policy {
        return CreditStatementEngine.Policy(
            policy.getInt("billing_day"),
            policy.getInt("same_day") == 1,
            policy.getString("repay_mode"),
            policy.getInt("repay_value"),
            ZoneId.of(policy.getString("zone"))
        )
    }

    @Throws(Exception::class)
    private fun cycle(policy: JSONObject, date: String): CreditCycleDates.Cycle {
        val statement = LocalDate.parse(date)
        if (statement.year < 1900 || statement.year > 2100 || statement.toString() != date) {
            throw IllegalArgumentException("出账日期无效")
        }
        val same = policy.getInt("same_day") == 1
        val cycle = CreditCycleDates.forDate(
            if (same) statement else statement.minusDays(1),
            policy.getInt("billing_day"),
            same,
            policy.getString("repay_mode"),
            policy.getInt("repay_value"),
            ZoneId.of(policy.getString("zone"))
        )
        if (cycle.statementDate != statement) throw IllegalArgumentException("出账日期与账单日规则不一致")
        return cycle
    }

    @Throws(Exception::class)
    private fun canonical(input: JSONArray, anchor: Long, cutoff: Long): JSONArray {
        if (input.length() > 100000) throw IllegalArgumentException("出账快照记录过多")
        val rows = TreeMap<String, JSONObject>()
        val allIds = HashSet<String>()
        for (i in 0 until input.length()) {
            val row = input.getJSONObject(i)
            val id = row.getString("id")
            val kind = row.getString("kind")
            val reference = row.optString("reference", "")
            val at = integer(row, "at")
            if (id.trim().isEmpty() || id.length > 200 || id.startsWith("opening:") ||
                !allIds.add(id) || at <= anchor || reference.length > 200 || id == reference
            ) {
                throw IllegalArgumentException("出账快照事件标识或时间无效")
            }
            val parsed = CreditStatementEngine.Kind.valueOf(kind)
            if (parsed != CreditStatementEngine.Kind.CHARGE && parsed != CreditStatementEngine.Kind.EXPENSE_REFUND) {
                throw IllegalArgumentException("出账快照只保存消费与支出退款")
            }
            val refund = parsed == CreditStatementEngine.Kind.EXPENSE_REFUND || parsed == CreditStatementEngine.Kind.INCOME_REFUND
            if (refund == reference.isEmpty()) throw IllegalArgumentException("出账事件关联格式无效")
            val amount = money(row.getString("amount"), true).toPlainString()
            if (at >= cutoff) continue
            rows[id] = JSONObject().put("id", id).put("at", at).put("kind", kind).put("amount", amount).put("reference", reference)
        }
        val out = JSONArray()
        for (row in rows.values) out.put(row)
        return out
    }

    private fun quote(value: String): String {
        val out = StringBuilder("\"")
        for (i in value.indices) {
            val c = value[i]
            if (c == '"' || c == '\\') {
                out.append('\\').append(c)
            } else if (c.code < 32 || c.code > 126) {
                out.append(String.format(Locale.ROOT, "\\u%04x", c.code))
            } else {
                out.append(c)
            }
        }
        return out.append('"').toString()
    }

    /** Do not hash JSONObject.toString(): member iteration differs between JSON implementations. */
    @Throws(Exception::class)
    private fun canonicalString(rows: JSONArray): String {
        val out = StringBuilder("[")
        for (i in 0 until rows.length()) {
            if (i > 0) out.append(',')
            val row = rows.getJSONObject(i)
            out.append("{\"id\":").append(quote(row.getString("id")))
                .append(",\"at\":").append(row.getLong("at"))
                .append(",\"kind\":").append(quote(row.getString("kind")))
                .append(",\"amount\":").append(quote(row.getString("amount")))
                .append(",\"reference\":").append(quote(row.getString("reference")))
                .append('}')
        }
        return out.append(']').toString()
    }

    @Throws(Exception::class)
    private fun hash(canonical: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(StandardCharsets.UTF_8))
        val result = StringBuilder()
        for (value in digest) {
            result.append(String.format(Locale.ROOT, "%02x", value.toInt() and 255))
        }
        return result.toString()
    }

    private fun latest(db: SQLiteDatabase, account: String, bucket: String): Stored? {
        db.rawQuery(
            "SELECT * FROM $TABLE WHERE account_id=? AND bucket_id=? ORDER BY version DESC LIMIT 1",
            arrayOf(account, bucket)
        ).use { c ->
            return if (c.moveToFirst()) Stored(c) else null
        }
    }

    private fun record(
        account: String, bucket: String, version: Long, policy: Long,
        date: String, issued: String, hash: String, records: String, at: Long, reason: String
    ): ContentValues {
        val row = ContentValues()
        row.put("account_id", account)
        row.put("bucket_id", bucket)
        row.put("version", version)
        row.put("policy_created_at", policy)
        row.put("statement_date", date)
        row.put("issued", issued)
        row.put("financial_hash", hash)
        row.put("records_snapshot", records)
        row.put("confirmed_at", at)
        row.put("reason", reason)
        return row
    }

    /** Call only after the caller verified the full ledger and account-balance reconciliation. */
    @JvmStatic
    @Throws(Exception::class)
    fun inspect(
        db: SQLiteDatabase, account: String, policy: JSONObject,
        result: CreditStatementEngine.Result, eventRecords: JSONArray
    ): List<Change> {
        if (!db.inTransaction()) throw IllegalStateException("出账快照核对必须在事务中执行")
        ensure(db)
        if (account != policy.getString("account_id")) throw IllegalArgumentException("账期策略账户不一致")
        val anchor = policy.getLong("anchor_at")
        val created = policy.getLong("created_at")
        val issuedByBucket = TreeMap<String, String>()
        val dates = TreeMap<String, String>()
        for (bucket in result.buckets) {
            if (bucket.closed && bucket.grossKnown && bucket.issued != null) {
                if (bucket.statementDate == null || bucket.id != "statement:${bucket.statementDate}") {
                    throw IllegalArgumentException("账期标识无效")
                }
                issuedByBucket[bucket.id] = money(bucket.issued.toPlainString(), false).toPlainString()
                dates[bucket.id] = bucket.statementDate.toString()
            }
        }
        // A removed last charge must still be compared with the old closing, now at zero.
        db.rawQuery("SELECT DISTINCT bucket_id,statement_date,policy_created_at FROM $TABLE WHERE account_id=?", arrayOf(account)).use { c ->
            while (c.moveToNext()) {
                if (c.getLong(2) != created) throw IllegalStateException("已有出账快照引用不同账期策略")
                val bucket = c.getString(0)
                val date = c.getString(1)
                if (bucket != "statement:$date") throw IllegalStateException("已有出账快照标识异常")
                if (!issuedByBucket.containsKey(bucket)) {
                    issuedByBucket[bucket] = "0.00"
                    dates[bucket] = date
                }
            }
        }
        val changes = ArrayList<Change>()
        val missing = ArrayList<ContentValues>()
        val now = System.currentTimeMillis()
        for (bucket in issuedByBucket.keys) {
            val date = dates[bucket]!!
            val cycle = cycle(policy, date)
            if (cycle.endMillis() > now) throw IllegalStateException("未来账期不能保存为已出账")
            val rows = canonical(eventRecords, anchor, cycle.endMillis())
            val raw = canonicalString(rows)
            val digest = hash(raw)
            val issued = issuedByBucket[bucket]!!
            val old = latest(db, account, bucket)
            if (old == null) {
                missing.add(record(account, bucket, 1, created, date, issued, digest, raw, now, "首次账内出账快照"))
            } else if (old.policy != created || old.date != date) {
                throw IllegalStateException("出账快照引用不一致")
            } else if (old.hash != digest || money(old.issued, false).compareTo(BigDecimal(issued)) != 0) {
                changes.add(Change(bucket, old.version, old.issued, old.hash, issued, digest, raw, created, date))
            }
        }
        if (changes.isEmpty()) {
            for (row in missing) db.insertOrThrow(TABLE, null, row)
        }
        return changes
    }

    /** Append explicitly reviewed corrections; existing versions are never updated or deleted. */
    @JvmStatic
    @Throws(Exception::class)
    fun accept(db: SQLiteDatabase, account: String, current: List<Change>?, reason: String?) {
        if (!db.inTransaction()) throw IllegalStateException("出账更正必须在事务中执行")
        ensure(db)
        val note = reason?.trim() ?: ""
        if (note.isEmpty() || note.length > 300) throw IllegalArgumentException("请填写 1–300 字更正原因")
        if (current == null || current.isEmpty()) throw IllegalArgumentException("没有需要确认的更正")
        val seen = HashSet<String>()
        val policy = CreditPolicy.read(db, account) ?: throw IllegalStateException("账期规则缺失")
        for (change in current) {
            if (!seen.add(change.bucketId)) throw IllegalArgumentException("重复更正账期")
            val old = latest(db, account, change.bucketId)
            if (old == null || old.version != change.oldVersion || old.hash != change.oldHash ||
                old.issued != change.oldIssued || old.policy != change.policyCreatedAt ||
                policy.getLong("created_at") != change.policyCreatedAt
            ) {
                throw IllegalStateException("出账快照已变化，请重新核对")
            }
            if (old.version >= Long.MAX_VALUE - 1) throw IllegalStateException("快照版本超出范围")
            val cycle = cycle(policy, change.statementDate)
            val raw = canonicalString(canonical(JSONArray(change.records), policy.getLong("anchor_at"), cycle.endMillis()))
            if (hash(raw) != change.newHash) throw IllegalArgumentException("更正快照校验失败")
            val issued = money(change.newIssued, false).toPlainString()
            if (change.bucketId != "statement:${change.statementDate}" ||
                cycle.endMillis() > System.currentTimeMillis() ||
                issued != replayIssued(opening(db, account), policy, change.bucketId, change.statementDate, JSONArray(raw))
            ) {
                throw IllegalArgumentException("更正金额与消费快照不一致")
            }
            db.insertOrThrow(
                TABLE,
                null,
                record(account, change.bucketId, old.version + 1, change.policyCreatedAt, change.statementDate, issued, change.newHash, raw, max(System.currentTimeMillis(), old.confirmed), note)
            )
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(db: SQLiteDatabase, root: JSONObject) {
        ensure(db)
        val rows = JSONArray()
        db.rawQuery("SELECT * FROM $TABLE ORDER BY account_id,bucket_id,version", null).use { c ->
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
        root.put(TABLE, rows)
    }

    @Throws(Exception::class)
    private fun opening(db: SQLiteDatabase, account: String): CreditStatementEngine.Opening {
        db.rawQuery("SELECT anchor_at,billed_unpaid,unbilled,overpayment FROM credit_opening_anchors WHERE account_id=?", arrayOf(account)).use { c ->
            if (!c.moveToFirst()) throw IllegalArgumentException("出账快照的信用期初不存在")
            return CreditStatementEngine.Opening(
                Instant.ofEpochMilli(c.getLong(0)),
                money(c.getString(1), false),
                money(c.getString(2), false),
                money(c.getString(3), false)
            )
        }
    }

    @Throws(Exception::class)
    private fun replayIssued(
        opening: CreditStatementEngine.Opening, policy: JSONObject,
        bucket: String, date: String, rows: JSONArray
    ): String {
        val events = ArrayList<CreditStatementEngine.Event>()
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            events.add(
                CreditStatementEngine.Event(
                    row.getString("id"),
                    Instant.ofEpochMilli(row.getLong("at")),
                    CreditStatementEngine.Kind.valueOf(row.getString("kind")),
                    money(row.getString("amount"), true),
                    row.getString("reference")
                )
            )
        }
        val result = CreditStatementEngine.evaluate(opening, rules(policy), events, Instant.ofEpochMilli(cycle(policy, date).endMillis()))
        for (found in result.buckets) {
            if (found.id == bucket) {
                if (!found.closed || !found.grossKnown || found.issued == null) {
                    throw IllegalArgumentException("该账期原始出账额尚未确认，不能导入已确认快照")
                }
                return money(found.issued.toPlainString(), false).toPlainString()
            }
        }
        return "0.00"
    }

    private fun equal(cursor: Cursor, row: ContentValues): Boolean {
        for (key in row.keySet()) {
            if (cursor.getString(cursor.getColumnIndexOrThrow(key)) != row.getAsString(key)) return false
        }
        return true
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun readBackup(db: SQLiteDatabase, root: JSONObject, newAccounts: Set<String>?) {
        if (!db.inTransaction()) throw IllegalStateException("出账快照导入必须在事务中执行")
        if (!root.has(TABLE)) return
        if (root.opt(TABLE) !is JSONArray) throw JSONException("出账快照备份格式无效")
        try {
            val input = root.getJSONArray(TABLE)
            val sorted = ArrayList<JSONObject>()
            val seen = HashSet<String>()
            for (i in 0 until input.length()) sorted.add(input.getJSONObject(i))
            sorted.sortWith(
                Comparator.comparing<JSONObject, String> { it.optString("account_id") }
                    .thenComparing<String> { it.optString("bucket_id") }
                    .thenComparingLong { it.optLong("version", -1) }
            )
            for (item in sorted) {
                val account = item.getString("account_id")
                val bucket = item.getString("bucket_id")
                val date = item.getString("statement_date")
                val reason = item.getString("reason").trim()
                val version = integer(item, "version")
                val created = integer(item, "policy_created_at")
                val confirmed = integer(item, "confirmed_at")
                if (account.trim().isEmpty() || bucket != "statement:$date" || version < 1 ||
                    version >= Long.MAX_VALUE - 1 || confirmed <= 0 || confirmed > System.currentTimeMillis() + 60000 ||
                    reason.isEmpty() || reason.length > 300 || !seen.add("$account\u0000$bucket\u0000$version")
                ) {
                    throw IllegalArgumentException("出账快照标识、版本、时间或原因无效")
                }
                val policy = CreditPolicy.read(db, account)
                if (policy == null || created != policy.getLong("created_at") || confirmed < created) {
                    throw IllegalArgumentException("出账快照引用的规则无效")
                }
                val opening = opening(db, account)
                if (opening.anchor.toEpochMilli() != policy.getLong("anchor_at")) {
                    throw IllegalArgumentException("出账快照的期初与策略不一致")
                }
                val period = cycle(policy, date)
                if (period.endMillis() > confirmed || !period.statementDate.isAfter(rules(policy).cycle(opening.anchor).statementDate)) {
                    throw IllegalArgumentException("出账快照不能属于未来或期初未确认账期")
                }
                val events = JSONArray(item.getString("records_snapshot"))
                val raw = canonicalString(canonical(events, policy.getLong("anchor_at"), period.endMillis()))
                if (JSONArray(raw).length() != events.length()) {
                    throw IllegalArgumentException("快照包含账期截止后的事件")
                }
                val digest = hash(raw)
                val issued = money(item.getString("issued"), false).toPlainString()
                if (digest != item.getString("financial_hash") ||
                    issued != replayIssued(opening, policy, bucket, date, JSONArray(raw))
                ) {
                    throw IllegalArgumentException("出账快照金额或哈希校验失败")
                }
                val row = record(account, bucket, version, created, date, issued, digest, raw, confirmed, reason)
                var alreadyExists = false
                db.rawQuery(
                    "SELECT * FROM $TABLE WHERE account_id=? AND bucket_id=? AND version=?",
                    arrayOf(account, bucket, version.toString())
                ).use { existing ->
                    if (existing.moveToFirst()) {
                        if (!equal(existing, row)) throw IllegalArgumentException("已有不同的同版本出账快照，不能覆盖")
                        alreadyExists = true
                    }
                }
                if (alreadyExists) continue
                if (newAccounts == null || !newAccounts.contains(account)) {
                    throw IllegalArgumentException("新增出账快照不能自动合并到已有账户")
                }
                val prior = latest(db, account, bucket)
                if ((prior == null && version != 1L) ||
                    (prior != null && (version != prior.version + 1 || confirmed < prior.confirmed || created != prior.policy))
                ) {
                    throw IllegalArgumentException("出账快照版本链缺失或顺序无效")
                }
                db.insertOrThrow(TABLE, null, row)
            }
        } catch (e: JSONException) {
            throw e
        } catch (e: Exception) {
            throw JSONException("出账快照导入失败：${e.message}")
        }
    }

    @JvmStatic
    fun history(db: SQLiteDatabase, account: String): List<String> {
        ensure(db)
        val rows = ArrayList<String>()
        db.rawQuery(
            "SELECT statement_date,version,issued,confirmed_at,reason FROM $TABLE WHERE account_id=? ORDER BY statement_date DESC,version DESC LIMIT 100",
            arrayOf(account)
        ).use { c ->
            while (c.moveToNext()) {
                rows.add(
                    "${c.getString(0)} · 版本 ${c.getLong(1)} · 出账 ¥${c.getString(2)}\n" +
                        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(c.getLong(3))) +
                        " · ${c.getString(4)}"
                )
            }
        }
        return rows
    }
}
