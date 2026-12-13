package cn.localledger.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.BigInteger
import java.util.UUID

/**
 * 应收应付：等待收款 / 付款的记账草稿，独立于 bills 保存。
 *
 * 对齐小星记账：应收款与应付款在「收款 / 付款」之前都不计入收支统计、不影响账户余额，也不出现在首页明细里；
 * 确认收付款的那一步才生成正式账单并按所选账户记账。借贷往来（借入借出）属于 LoansActivity，不在这里。
 */
object PreStore {
    const val KIND_INCOME = "income"
    const val KIND_EXPENSE = "expenses"
    const val STATUS_PENDING = "pending"
    const val STATUS_DONE = "done"

    private const val TABLE = "pre_bills"
    private const val LEGACY_TABLE = "expected_income"

    /** 一条应收款（kind=income）或应付款（kind=expenses）。 */
    class Item(
        @JvmField val id: String,
        @JvmField val kind: String,
        @JvmField val amount: BigDecimal,
        @JvmField val expectedAt: Long,
        @JvmField val category: String,
        @JvmField val categoryName: String,
        @JvmField val merchant: String,
        @JvmField val remarks: String,
        @JvmField val accountId: String,
        @JvmField val bookId: String,
        @JvmField val status: String,
        @JvmField val createdAt: Long,
        @JvmField val settleAt: Long,
        @JvmField val settleAmount: BigDecimal,
        @JvmField val settleBillId: String
    ) {
        fun pending(): Boolean = STATUS_PENDING == status

        /** 列表标题：有商户显示商户，否则显示分类。 */
        fun title(): String = if (merchant.isEmpty()) categoryName else merchant
    }

    class Summary(
        @JvmField val pendingTotal: BigDecimal,
        @JvmField val pendingCount: Int,
        @JvmField val doneTotal: BigDecimal,
        @JvmField val doneCount: Int
    )

    @JvmStatic
    fun ensure(db: SQLiteDatabase?) {
        if (db == null || db.isReadOnly) return
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS $TABLE" +
                "(id TEXT PRIMARY KEY, kind TEXT NOT NULL, amount TEXT NOT NULL, " +
                "expected_at INTEGER NOT NULL, account_id TEXT NOT NULL DEFAULT '', " +
                "book_id TEXT NOT NULL DEFAULT '', status TEXT NOT NULL, raw TEXT NOT NULL DEFAULT '{}', " +
                "created_at INTEGER NOT NULL, settle_at INTEGER NOT NULL DEFAULT 0, " +
                "settle_amount TEXT NOT NULL DEFAULT '', settle_account_id TEXT NOT NULL DEFAULT '', " +
                "settle_bill_id TEXT NOT NULL DEFAULT '')"
        )
        migrateLegacy(db)
    }

    /** 旧的「预收入」只有收入一项且存在独立表里，升级时并入应收款，保留原金额与时间。 */
    private fun migrateLegacy(db: SQLiteDatabase) {
        if (!tableExists(db, LEGACY_TABLE)) return
        val rows = ArrayList<ContentValues>()
        try {
            db.rawQuery(
                "SELECT id,amount,merchant,remarks,created_at FROM $LEGACY_TABLE",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val amount = c.getString(1)
                    val merchant = c.getString(2)
                    val remarks = c.getString(3)
                    val createdAt = c.getLong(4)
                    if (id == null || id.trim().isEmpty()) continue
                    try {
                        val parsed = MoneyValues.parse(amount, false)
                        if (parsed.signum() <= 0) continue
                    } catch (_: RuntimeException) {
                        continue
                    }
                    val draft = JSONObject()
                    try {
                        draft.put("billId", id)
                        draft.put("transactionType", KIND_INCOME)
                        draft.put("amount", amount)
                        draft.put("category", "other")
                        draft.put("merchant_name", merchant ?: "")
                        draft.put("remarks", remarks ?: "")
                        draft.put("currency", "CNY")
                        draft.put("type", "pre_bill")
                        draft.put("transactionTime", if (createdAt > 0) createdAt else System.currentTimeMillis())
                    } catch (_: JSONException) {
                        continue
                    }
                    val v = ContentValues().apply {
                        put("id", id)
                        put("kind", KIND_INCOME)
                        put("amount", amount)
                        put("expected_at", if (createdAt > 0) createdAt else System.currentTimeMillis())
                        put("account_id", "")
                        put("book_id", "")
                        put("status", STATUS_PENDING)
                        put("raw", draft.toString())
                        put("created_at", createdAt)
                    }
                    rows.add(v)
                }
            }
        } catch (_: RuntimeException) {
            return
        }
        for (v in rows) {
            db.insertWithOnConflict(TABLE, null, v, SQLiteDatabase.CONFLICT_IGNORE)
        }
        db.execSQL("DELETE FROM $LEGACY_TABLE")
    }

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

    /**
     * 记账页勾选「应付款 / 应收款」后保存到这里。draft 为完整的账单草稿 JSON，收付款时再补齐账户与时间。
     */
    @JvmStatic
    @Throws(JSONException::class)
    fun insert(db: SQLiteDatabase, draft: JSONObject): String {
        ensure(db)
        var id = draft.optString("billId", "").trim()
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString()
            draft.put("billId", id)
        }
        val kind = if (KIND_EXPENSE == draft.optString("transactionType")) KIND_EXPENSE else KIND_INCOME
        val amount = MoneyValues.parse(draft.getString("amount"), false)
        if (amount.signum() <= 0) throw JSONException("金额须大于零")
        val expectedAt = draft.optLong("transactionTime", 0L)
        if (expectedAt <= 0) throw JSONException("缺少预计收付时间")
        var accountId = draft.optString("accountId", "")
        if (accountId.isNotEmpty() && !accountExists(db, accountId)) accountId = ""
        val bookId = draft.optString("bookId", "")
        val v = ContentValues().apply {
            put("id", id)
            put("kind", kind)
            put("amount", amount.toPlainString())
            put("expected_at", expectedAt)
            put("account_id", accountId)
            put("book_id", bookId)
            put("status", STATUS_PENDING)
            put("raw", draft.toString())
            put("created_at", System.currentTimeMillis())
            put("settle_at", 0L)
            put("settle_amount", "")
            put("settle_account_id", "")
            put("settle_bill_id", "")
        }
        db.insertOrThrow(TABLE, null, v)
        return id
    }

    @JvmStatic
    fun delete(db: SQLiteDatabase, id: String?) {
        ensure(db)
        if (id == null) return
        db.delete(TABLE, "id=? AND status=?", arrayOf(id, STATUS_PENDING))
    }

    private fun accountExists(db: SQLiteDatabase, accountId: String): Boolean {
        db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", arrayOf(accountId)).use { c ->
            return c.moveToFirst()
        }
    }

    @JvmStatic
    fun list(db: SQLiteDatabase, kind: String?, bookId: String?, pendingOnly: Boolean): List<Item> {
        ensure(db)
        if (!tableExists(db, TABLE)) return ArrayList()
        val categoryMap = CategoryStore.byId(db)
        val out = ArrayList<Item>()
        val sql = StringBuilder("SELECT * FROM $TABLE WHERE kind=?")
        val args = ArrayList<String>()
        args.add(kind ?: "")
        if (pendingOnly) {
            sql.append(" AND status=?")
            args.add(STATUS_PENDING)
        }
        if (!bookId.isNullOrEmpty()) {
            if (BookStore.DEFAULT_BOOK_ID == bookId) {
                sql.append(" AND (book_id=? OR book_id='')")
            } else {
                sql.append(" AND book_id=?")
            }
            args.add(bookId)
        }
        sql.append(" ORDER BY expected_at DESC, created_at DESC")
        db.rawQuery(sql.toString(), args.toTypedArray()).use { c ->
            while (c.moveToNext()) out.add(readRow(c, categoryMap))
        }
        return out
    }

    @JvmStatic
    fun find(db: SQLiteDatabase, id: String?): Item? {
        ensure(db)
        if (!tableExists(db, TABLE) || id == null) return null
        val categoryMap = CategoryStore.byId(db)
        db.rawQuery("SELECT * FROM $TABLE WHERE id=?", arrayOf(id)).use { c ->
            return if (c.moveToNext()) readRow(c, categoryMap) else null
        }
    }

    private fun readRow(c: Cursor, categoryMap: Map<String, CategoryStore.Category>): Item {
        val rawText = c.getString(c.getColumnIndexOrThrow("raw"))
        var category = "other"
        var merchant = ""
        var remarks = ""
        try {
            val raw = JSONObject(rawText ?: "{}")
            category = raw.optString("category", "other")
            merchant = raw.optString("merchant_name", raw.optString("merchantName", ""))
            remarks = raw.optString("remarks", "")
        } catch (_: JSONException) {
            // 保留默认值，列表不因单行异常崩溃。
        }
        var settle = BigDecimal.ZERO
        val settleText = c.getString(c.getColumnIndexOrThrow("settle_amount"))
        if (!settleText.isNullOrEmpty()) {
            try {
                settle = MoneyValues.parse(settleText, false)
            } catch (_: RuntimeException) {
                settle = BigDecimal.ZERO
            }
        }
        return Item(
            c.getString(c.getColumnIndexOrThrow("id")),
            c.getString(c.getColumnIndexOrThrow("kind")),
            parseMoneyOrZero(c.getString(c.getColumnIndexOrThrow("amount"))),
            c.getLong(c.getColumnIndexOrThrow("expected_at")),
            category,
            CategoryStore.displayName(categoryMap, category),
            merchant,
            remarks,
            c.getString(c.getColumnIndexOrThrow("account_id")),
            c.getString(c.getColumnIndexOrThrow("book_id")),
            c.getString(c.getColumnIndexOrThrow("status")),
            c.getLong(c.getColumnIndexOrThrow("created_at")),
            c.getLong(c.getColumnIndexOrThrow("settle_at")),
            settle,
            c.getString(c.getColumnIndexOrThrow("settle_bill_id"))
        )
    }

    @JvmStatic
    fun summary(db: SQLiteDatabase, kind: String?, bookId: String?): Summary {
        var pendingTotal = BigDecimal.ZERO
        var pendingCount = 0
        for (item in list(db, kind, bookId, true)) {
            pendingTotal = pendingTotal.add(item.amount)
            pendingCount++
        }
        var doneTotal = BigDecimal.ZERO
        var doneCount = 0
        for (item in list(db, kind, bookId, false)) {
            if (item.pending()) continue
            doneTotal = doneTotal.add(if (item.settleAmount.signum() > 0) item.settleAmount else item.amount)
            doneCount++
        }
        return Summary(pendingTotal, pendingCount, doneTotal, doneCount)
    }

    /** 首页入口用的应收 / 应付待处理笔数。 */
    @JvmStatic
    fun pendingCount(context: Context, kind: String?): Int {
        val ledger = Ledger(context)
        return try {
            list(ledger.writableDatabase, kind, BookStore.getActiveBookId(context), true).size
        } catch (_: RuntimeException) {
            0
        } finally {
            ledger.close()
        }
    }

    private fun billIdExists(db: SQLiteDatabase, billId: String): Boolean {
        db.rawQuery("SELECT 1 FROM bills WHERE id=? LIMIT 1", arrayOf(billId)).use { c ->
            if (c.moveToFirst()) return true
        }
        if (tableExists(db, "recycled_bills")) {
            db.rawQuery("SELECT 1 FROM recycled_bills WHERE id=? LIMIT 1", arrayOf(billId)).use { c ->
                if (c.moveToFirst()) return true
            }
        }
        return false
    }

    private fun nextUniqueBillId(db: SQLiteDatabase, preferred: String?): String {
        var candidate = preferred?.trim() ?: ""
        if (candidate.isEmpty() || billIdExists(db, candidate)) {
            do {
                candidate = UUID.randomUUID().toString()
            } while (billIdExists(db, candidate))
        }
        return candidate
    }

    private fun distributeAmount(
        targetTotal: BigDecimal,
        weights: List<BigDecimal>
    ): List<BigDecimal> {
        val count = weights.size
        val shares = ArrayList<BigDecimal>(List(count) { BigDecimal.ZERO.setScale(2) })
        if (count == 0 || targetTotal.signum() <= 0) return shares

        val targetCents = targetTotal.movePointRight(2).toBigIntegerExact()
        var sumWeightCents = BigInteger.ZERO
        val weightCents = Array(count) { i ->
            val w = weights[i].movePointRight(2).toBigIntegerExact()
            sumWeightCents = sumWeightCents.add(w)
            w
        }
        if (sumWeightCents.signum() <= 0) {
            val qr = targetCents.divideAndRemainder(BigInteger.valueOf(count.toLong()))
            val rem = qr[1].toInt()
            for (i in 0 until count) {
                shares[i] = BigDecimal(qr[0].add(if (i < rem) BigInteger.ONE else BigInteger.ZERO), 2)
            }
            return shares
        }

        val floors = arrayOfNulls<BigInteger>(count)
        val remainders = arrayOfNulls<BigInteger>(count)
        var allocated = BigInteger.ZERO
        for (i in 0 until count) {
            val prod = targetCents.multiply(weightCents[i])
            val f = prod.divide(sumWeightCents)
            floors[i] = f
            remainders[i] = prod.remainder(sumWeightCents)
            allocated = allocated.add(f)
        }
        val diff = targetCents.subtract(allocated)
        if (diff.signum() < 0 || diff.compareTo(BigInteger.valueOf(Int.MAX_VALUE.toLong())) > 0) {
            throw ArithmeticException("Cent allocation overflow")
        }
        val missingCents = diff.toInt()
        if (missingCents > 0) {
            val order = ArrayList<Int>(count)
            for (i in 0 until count) {
                if (remainders[i]!!.signum() > 0) order.add(i)
            }
            order.sortWith { a, b ->
                var cmp = remainders[b]!!.compareTo(remainders[a]!!)
                if (cmp != 0) return@sortWith cmp
                cmp = weightCents[b].compareTo(weightCents[a])
                if (cmp != 0) return@sortWith cmp
                a.compareTo(b)
            }
            for (i in 0 until minOf(missingCents, order.size)) {
                val idx = order[i]
                floors[idx] = floors[idx]!!.add(BigInteger.ONE)
            }
        }
        for (i in 0 until count) {
            shares[i] = BigDecimal(floors[i]!!, 2)
        }
        return shares
    }

    /**
     * 确认收款 / 付款：在同一个事务里生成正式账单、按所选账户记账，并把应收应付标记为已收付。
     *
     * @param amount 单笔时可修改实际收付金额；多笔时为 null（批量不支持改金额，与小星一致）
     * @param merge 多笔时是否合并为一笔明细
     * @return 受影响的账户余额变动，供余额提醒使用
     */
    @JvmStatic
    @Throws(JSONException::class)
    fun settle(
        context: Context?,
        db: SQLiteDatabase,
        ids: List<String>?,
        amount: BigDecimal?,
        accountId: String?,
        occurredAt: Long,
        merge: Boolean
    ): Map<String, BigDecimal> {
        ensure(db)
        if (ids == null || ids.isEmpty()) throw JSONException("请先勾选要收付款的记录")
        val uniqueIds = LinkedHashSet<String>()
        for (id in ids) {
            val clean = id.trim()
            if (clean.isNotEmpty()) uniqueIds.add(clean)
        }
        if (uniqueIds.isEmpty()) throw JSONException("请先勾选要收付款的记录")

        val cleanAccount = accountId?.trim() ?: ""
        val now = System.currentTimeMillis()
        val at = if (occurredAt > 0) occurredAt else now
        if (at > now) throw JSONException("收付款时间不能晚于当前时间")
        if (amount != null && (amount.signum() <= 0 || amount.scale() > 2)) {
            throw JSONException("实际金额须大于零且最多两位小数")
        }

        val changes = LinkedHashMap<String, BigDecimal>()
        val ownTx = !db.inTransaction()
        var committed = false
        if (ownTx) db.beginTransaction()
        try {
            BillRecycleBin.ensure(db)
            AccountProfiles.ensure(db)
            val items = ArrayList<Item>()
            val drafts = ArrayList<JSONObject>()
            val itemAmounts = ArrayList<BigDecimal>()
            for (id in uniqueIds) {
                val item = find(db, id) ?: throw JSONException("应收应付记录不存在")
                if (!item.pending()) throw JSONException("所选记录已收付，请刷新后重试")
                items.add(item)
                itemAmounts.add(item.amount)
                db.rawQuery("SELECT raw FROM $TABLE WHERE id=?", arrayOf(id)).use { c ->
                    val draft = if (c.moveToFirst()) JSONObject(c.getString(0)) else JSONObject()
                    drafts.add(draft)
                }
            }
            if (items.size > 1 && amount != null) throw JSONException("多笔收付款不支持修改金额")
            if (cleanAccount.isNotEmpty() && !accountExists(db, cleanAccount)) {
                throw JSONException("收款账户不存在或已被删除")
            }
            val kind = items[0].kind
            var total = BigDecimal.ZERO
            for (item in items) {
                if (kind != item.kind) throw JSONException("应收款与应付款不能一起收付")
                total = total.add(item.amount)
            }

            val merged = merge && items.size > 1
            if (merged) {
                val mergedAmount = total
                val mergedBillId = nextUniqueBillId(db, UUID.randomUUID().toString())
                val bill = buildBill(drafts[0], kind, mergedAmount, at, cleanAccount)
                bill.put("billId", mergedBillId)
                bill.put("remarks", joinRemarks(items, if (KIND_INCOME == kind) "应收款" else "应付款"))
                Ledger.validateBill(bill)
                insertBill(db, bill)
                mergeChanges(changes, AccountPosting.applyChange(db, null, bill))
                val perItemSettled = distributeAmount(mergedAmount, itemAmounts)
                for (i in items.indices) {
                    val item = items[i]
                    markDone(
                        db,
                        item.id,
                        item.settleAmount.add(perItemSettled[i]),
                        cleanAccount,
                        at,
                        mergedBillId
                    )
                }
            } else {
                for (i in items.indices) {
                    val item = items[i]
                    val settled = amount ?: item.amount
                    val targetBillId = nextUniqueBillId(db, item.id)
                    val bill = buildBill(drafts[i], kind, settled, at, cleanAccount)
                    bill.put("billId", targetBillId)
                    Ledger.validateBill(bill)
                    insertBill(db, bill)
                    mergeChanges(changes, AccountPosting.applyChange(db, null, bill))
                    markDone(db, item.id, item.settleAmount.add(settled), cleanAccount, at, targetBillId)
                }
            }
            if (ownTx) {
                db.setTransactionSuccessful()
                committed = true
            }
        } finally {
            if (ownTx) db.endTransaction()
        }
        if (ownTx && committed && context != null && changes.isNotEmpty()) {
            AccountBalanceAlert.changedAfterCommit(context, db, changes)
        }
        return changes
    }

    /**
     * 部分收款 / 付款：实收金额小于待收付金额时保留剩余待收付余额，不丢失未收部分。
     */
    @JvmStatic
    @Throws(JSONException::class)
    fun settlePartial(
        context: Context?,
        db: SQLiteDatabase,
        id: String?,
        partialAmount: BigDecimal?,
        accountId: String?,
        occurredAt: Long
    ): Map<String, BigDecimal> {
        if (id == null || id.trim().isEmpty()) throw JSONException("应收应付记录不存在")
        if (partialAmount == null || partialAmount.signum() <= 0 || partialAmount.scale() > 2) {
            throw JSONException("部分收付金额须大于零且最多两位小数")
        }
        ensure(db)
        val cleanId = id.trim()
        val cleanAccount = accountId?.trim() ?: ""
        val now = System.currentTimeMillis()
        val at = if (occurredAt > 0) occurredAt else now
        if (at > now) throw JSONException("收付款时间不能晚于当前时间")

        var changes: Map<String, BigDecimal> = LinkedHashMap()
        val ownTx = !db.inTransaction()
        var committed = false
        if (ownTx) db.beginTransaction()
        try {
            BillRecycleBin.ensure(db)
            AccountProfiles.ensure(db)
            val item = find(db, cleanId) ?: throw JSONException("应收应付记录不存在")
            if (!item.pending()) throw JSONException("所选记录已收付，请刷新后重试")
            if (partialAmount >= item.amount) {
                changes = settle(
                    context,
                    db,
                    listOf(cleanId),
                    partialAmount,
                    cleanAccount,
                    at,
                    false
                )
            } else {
                if (cleanAccount.isNotEmpty() && !accountExists(db, cleanAccount)) {
                    throw JSONException("收款账户不存在或已被删除")
                }
                val draft: JSONObject
                db.rawQuery("SELECT raw FROM $TABLE WHERE id=?", arrayOf(cleanId)).use { c ->
                    draft = if (c.moveToFirst()) JSONObject(c.getString(0)) else JSONObject()
                }
                val billId = nextUniqueBillId(db, UUID.randomUUID().toString())
                val bill = buildBill(draft, item.kind, partialAmount, at, cleanAccount)
                bill.put("billId", billId)
                Ledger.validateBill(bill)
                insertBill(db, bill)
                mergeChanges(changes as MutableMap<String, BigDecimal>, AccountPosting.applyChange(db, null, bill))

                val remaining = item.amount.subtract(partialAmount)
                draft.put("amount", remaining.toPlainString())
                val cumSettled = item.settleAmount.add(partialAmount)
                val v = ContentValues().apply {
                    put("amount", remaining.toPlainString())
                    put("raw", draft.toString())
                    put("settle_at", at)
                    put("settle_amount", cumSettled.toPlainString())
                    put("settle_account_id", cleanAccount)
                    put("settle_bill_id", billId)
                }
                if (db.update(TABLE, v, "id=? AND status=?", arrayOf(cleanId, STATUS_PENDING)) != 1) {
                    throw IllegalStateException("应收应付状态已变化，请重试")
                }
            }
            if (ownTx) {
                db.setTransactionSuccessful()
                committed = true
            }
        } finally {
            if (ownTx) db.endTransaction()
        }
        if (ownTx && committed && context != null && changes.isNotEmpty()) {
            AccountBalanceAlert.changedAfterCommit(context, db, changes)
        }
        return changes
    }

    private fun joinRemarks(items: List<Item>, label: String): String {
        val sb = StringBuilder("合并 ").append(items.size).append(" 笔").append(label)
        for (item in items) {
            if (item.remarks.isNotEmpty()) {
                sb.append(" · ").append(item.remarks)
                break
            }
        }
        return sb.toString()
    }

    @Throws(JSONException::class)
    private fun buildBill(
        draft: JSONObject,
        kind: String,
        amount: BigDecimal,
        at: Long,
        accountId: String?
    ): JSONObject {
        val bill = JSONObject(draft.toString())
        bill.put("transactionType", kind)
        bill.put("amount", amount.toPlainString())
        bill.put("transactionTime", at)
        bill.put("type", "pre_settled")
        bill.put("isDuplicate", false)
        bill.put("preKind", kind)
        if (accountId.isNullOrEmpty()) {
            bill.remove("accountId")
            bill.remove("accountPostingVersion")
        } else {
            bill.put("accountId", accountId)
            bill.put("accountPostingVersion", 1)
        }
        return bill
    }

    @Throws(JSONException::class)
    private fun insertBill(db: SQLiteDatabase, bill: JSONObject) {
        val values = ContentValues().apply {
            put("id", bill.getString("billId"))
            put("transaction_time", bill.getLong("transactionTime"))
            put("raw", bill.toString())
        }
        db.insertOrThrow("bills", null, values)
    }

    private fun markDone(
        db: SQLiteDatabase,
        id: String,
        amount: BigDecimal,
        accountId: String?,
        at: Long,
        billId: String?
    ) {
        val v = ContentValues().apply {
            put("status", STATUS_DONE)
            put("settle_at", at)
            put("settle_amount", amount.toPlainString())
            put("settle_account_id", accountId ?: "")
            put("settle_bill_id", billId ?: "")
        }
        if (db.update(TABLE, v, "id=? AND status=?", arrayOf(id, STATUS_PENDING)) != 1) {
            throw IllegalStateException("应收应付状态已变化，请重试")
        }
    }

    private fun mergeChanges(target: MutableMap<String, BigDecimal>, add: Map<String, BigDecimal>) {
        for ((key, value) in add) {
            val prior = target[key]
            target[key] = if (prior == null) value else prior.add(value)
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun exportJson(db: SQLiteDatabase): JSONArray {
        ensure(db)
        val arr = JSONArray()
        db.rawQuery("SELECT * FROM $TABLE ORDER BY created_at ASC", null).use { c ->
            while (c.moveToNext()) {
                val o = JSONObject().apply {
                    put("id", c.getString(c.getColumnIndexOrThrow("id")))
                    put("kind", c.getString(c.getColumnIndexOrThrow("kind")))
                    put("amount", c.getString(c.getColumnIndexOrThrow("amount")))
                    put("expected_at", c.getLong(c.getColumnIndexOrThrow("expected_at")))
                    put("account_id", c.getString(c.getColumnIndexOrThrow("account_id")))
                    put("book_id", c.getString(c.getColumnIndexOrThrow("book_id")))
                    put("status", c.getString(c.getColumnIndexOrThrow("status")))
                    put("raw", c.getString(c.getColumnIndexOrThrow("raw")))
                    put("created_at", c.getLong(c.getColumnIndexOrThrow("created_at")))
                    put("settle_at", c.getLong(c.getColumnIndexOrThrow("settle_at")))
                    put("settle_amount", c.getString(c.getColumnIndexOrThrow("settle_amount")))
                    put("settle_account_id", c.getString(c.getColumnIndexOrThrow("settle_account_id")))
                    put("settle_bill_id", c.getString(c.getColumnIndexOrThrow("settle_bill_id")))
                }
                arr.put(o)
            }
        }
        return arr
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(db: SQLiteDatabase, rows: JSONArray?): Int {
        ensure(db)
        if (rows == null) return 0
        var inserted = 0
        for (i in 0 until rows.length()) {
            val o = rows.getJSONObject(i)
            val id = o.optString("id", "").trim()
            if (id.isEmpty()) throw JSONException("应收应付记录缺少 id")
            val kind = if (KIND_EXPENSE == o.optString("kind")) KIND_EXPENSE else KIND_INCOME
            val status = if (STATUS_DONE == o.optString("status")) STATUS_DONE else STATUS_PENDING
            val amount = try {
                MoneyValues.parse(o.optString("amount", "0"), false)
            } catch (_: IllegalArgumentException) {
                throw JSONException("应收应付金额无效")
            }
            if (amount.signum() <= 0) throw JSONException("应收应付金额无效")
            val expectedAt = o.optLong("expected_at", 0L)
            if (expectedAt <= 0) throw JSONException("应收应付缺少预计时间")
            val v = ContentValues().apply {
                put("id", id)
                put("kind", kind)
                put("amount", amount.toPlainString())
                put("expected_at", expectedAt)
                put("account_id", o.optString("account_id", ""))
                put("book_id", o.optString("book_id", ""))
                put("status", status)
                put("raw", o.optString("raw", "{}"))
                put("created_at", o.optLong("created_at", 0L))
                put("settle_at", o.optLong("settle_at", 0L))
                put("settle_amount", o.optString("settle_amount", ""))
                put("settle_account_id", o.optString("settle_account_id", ""))
                put("settle_bill_id", o.optString("settle_bill_id", ""))
            }
            if (db.insertWithOnConflict(TABLE, null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                inserted++
            }
        }
        return inserted
    }

    private fun parseMoneyOrZero(text: String): BigDecimal {
        return try {
            MoneyValues.parse(text, false)
        } catch (_: RuntimeException) {
            BigDecimal.ZERO
        }
    }
}
