package cn.localledger.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Locale
import java.util.UUID

/** Persistence and transactional settlement for reimbursable bills and batches. */
object ReimbursementStore {
    const val STATUS_NONE = ""
    const val STATUS_PENDING = "pending"
    const val STATUS_DONE = "done"

    private const val TABLE_BATCHES = "reimbursement_batches"

    class ReimburseBill(
        @JvmField val billId: String,
        @JvmField val amount: BigDecimal,
        @JvmField val merchant: String,
        @JvmField val category: String,
        @JvmField val categoryName: String,
        @JvmField val remarks: String,
        @JvmField val transactionTime: Long,
        @JvmField val transactionType: String,
        @JvmField val accountId: String,
        @JvmField val reimburseStatus: String,
        @JvmField val reimbursedAt: Long,
        @JvmField val reimburseAmount: BigDecimal?,
        @JvmField val reimburseAccountId: String,
        @JvmField val reimburseNote: String,
        @JvmField val reimburseRecordId: String
    )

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
            "CREATE TABLE IF NOT EXISTS $TABLE_BATCHES" +
                "(id TEXT PRIMARY KEY, bill_ids_json TEXT NOT NULL, total_amount TEXT NOT NULL, " +
                "reimbursed_amount TEXT NOT NULL, account_id TEXT NOT NULL, occurred_at INTEGER NOT NULL, " +
                "note TEXT NOT NULL, created_at INTEGER NOT NULL)"
        )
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

    private fun normalizeCurrency(raw: String?): String {
        val clean = raw?.trim()?.uppercase(Locale.US) ?: ""
        return if (clean.isEmpty()) "CNY" else clean
    }

    private fun billCurrency(bill: JSONObject): String {
        val raw = if (bill.isNull("currency")) "" else bill.optString("currency", "")
        return normalizeCurrency(raw)
    }

    @Throws(JSONException::class)
    private fun hasActiveRefund(db: SQLiteDatabase, billId: String): Boolean {
        db.rawQuery(
            "SELECT raw FROM bills WHERE raw LIKE ?",
            arrayOf("%refundOf%")
        ).use { c ->
            while (c.moveToNext()) {
                val other = JSONObject(c.getString(0))
                if (billId == other.optString("refundOf", "")) {
                    return true
                }
            }
        }
        return false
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

    @JvmStatic
    @Throws(JSONException::class)
    fun markPending(db: SQLiteDatabase, billId: String?, pending: Boolean) {
        if (billId == null || billId.trim().isEmpty()) {
            throw IllegalArgumentException("账单标识无效")
        }
        val rawText: String
        db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(billId)).use { c ->
            if (!c.moveToFirst()) {
                throw IllegalArgumentException("账单不存在")
            }
            rawText = c.getString(0)
        }
        val bill = JSONObject(rawText)
        if (pending) {
            val txType = bill.optString("transactionType")
            if ("transfer" == txType) {
                throw IllegalArgumentException("转账记录不支持报销")
            }
            if ("expenses" != txType) {
                throw IllegalArgumentException("仅支出账单支持报销")
            }
            if (BillAccounting.refund(bill)) {
                throw IllegalArgumentException("退款记录不支持报销")
            }
            if (hasActiveRefund(db, billId)) {
                throw IllegalArgumentException("已有退款记录的账单不能标记为待报销")
            }
            bill.put("reimburseStatus", STATUS_PENDING)
            bill.remove("reimbursedAt")
            bill.remove("reimburseAmount")
            bill.remove("reimburseAccountId")
            bill.remove("reimburseNote")
            bill.remove("reimburseRecordId")
        } else {
            bill.put("reimburseStatus", STATUS_NONE)
            bill.remove("reimbursedAt")
            bill.remove("reimburseAmount")
            bill.remove("reimburseAccountId")
            bill.remove("reimburseNote")
            bill.remove("reimburseRecordId")
        }
        val v = ContentValues().apply {
            put("raw", bill.toString())
        }
        if (db.update("bills", v, "id=?", arrayOf(billId)) != 1) {
            throw IllegalStateException("更新账单报销状态失败")
        }
    }

    @JvmStatic
    fun listBills(db: SQLiteDatabase, onlyPending: Boolean): List<ReimburseBill> {
        val out = ArrayList<ReimburseBill>()
        val categoryMap = CategoryStore.byId(db)
        val targetStatus = if (onlyPending) STATUS_PENDING else STATUS_DONE
        db.rawQuery(
            "SELECT id, transaction_time, raw FROM bills WHERE raw LIKE ? ORDER BY transaction_time DESC",
            arrayOf("%reimburseStatus%")
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val txTime = c.getLong(1)
                val rawText = c.getString(2)
                try {
                    val raw = JSONObject(rawText)
                    val status = raw.optString("reimburseStatus", STATUS_NONE)
                    if (targetStatus != status) continue
                    val amount = parseMoneyOrZero(raw.optString("amount", "0"))
                    var merchant = raw.optString("merchant_name", "")
                    if (merchant.isEmpty()) merchant = raw.optString("merchantName", "")
                    if (merchant.isEmpty()) merchant = raw.optString("merchant", "")
                    val category = raw.optString("category", "other")
                    val categoryName = CategoryStore.displayName(categoryMap, category)
                    val remarks = raw.optString("remarks", "")
                    val time = raw.optLong("transactionTime", txTime)
                    val type = raw.optString("transactionType", "expenses")
                    val accountId = raw.optString("accountId", "")
                    val reimbursedAt = raw.optLong("reimbursedAt", 0L)
                    val rAmtText = raw.optString("reimburseAmount", "")
                    val rAmount = if (rAmtText.isEmpty()) null else parseMoneyOrZero(rAmtText)
                    val rAccountId = raw.optString("reimburseAccountId", "")
                    val rNote = raw.optString("reimburseNote", "")
                    val rRecordId = raw.optString("reimburseRecordId", "")
                    out.add(
                        ReimburseBill(
                            id,
                            amount,
                            merchant,
                            category,
                            categoryName,
                            remarks,
                            time,
                            type,
                            accountId,
                            status,
                            reimbursedAt,
                            rAmount,
                            rAccountId,
                            rNote,
                            rRecordId
                        )
                    )
                } catch (_: JSONException) {
                    // Skip malformed bill JSON rows without breaking the list.
                }
            }
        }
        return out
    }

    @JvmStatic
    fun summary(db: SQLiteDatabase): Summary {
        ensure(db)
        var pendingTotal = BigDecimal.ZERO
        var pendingCount = 0
        for (b in listBills(db, true)) {
            pendingTotal = pendingTotal.add(b.amount)
            pendingCount++
        }
        var doneTotal = BigDecimal.ZERO
        var doneCount = 0
        if (tableExists(db, TABLE_BATCHES)) {
            db.rawQuery("SELECT reimbursed_amount FROM $TABLE_BATCHES", null).use { c ->
                while (c.moveToNext()) {
                    doneTotal = doneTotal.add(parseMoneyOrZero(c.getString(0)))
                    doneCount++
                }
            }
        }
        if (doneCount == 0) {
            for (b in listBills(db, false)) {
                val effective = if (b.reimburseAmount != null && b.reimburseAmount.signum() > 0) {
                    b.reimburseAmount
                } else {
                    b.amount
                }
                doneTotal = doneTotal.add(effective)
                doneCount++
            }
        }
        return Summary(pendingTotal, pendingCount, doneTotal, doneCount)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun confirmReimburse(
        context: Context?,
        db: SQLiteDatabase,
        billIds: List<String>?,
        receivedAmount: BigDecimal?,
        accountId: String?,
        occurredAt: Long,
        note: String?
    ): String {
        if (billIds == null || billIds.isEmpty()) {
            throw IllegalArgumentException("请至少选择一笔待报销账单")
        }
        if (receivedAmount == null ||
            receivedAmount.signum() <= 0 ||
            receivedAmount.scale() > 2
        ) {
            throw IllegalArgumentException("实收报销金额须大于零且最多两位小数")
        }
        val now = System.currentTimeMillis()
        if (occurredAt > now) {
            throw IllegalArgumentException("报销时间不能晚于当前时间")
        }
        ensure(db)

        val cleanAccountId = accountId?.trim() ?: ""
        val cleanNote = note?.trim() ?: ""
        val effectiveTime = if (occurredAt > 0) occurredAt else now
        val batchId = UUID.randomUUID().toString()

        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        val accountChanges = LinkedHashMap<String, BigDecimal>()
        try {
            var totalBillAmount = BigDecimal.ZERO
            val loaded = LinkedHashMap<String, JSONObject>()
            val billAmounts = ArrayList<BigDecimal>()
            var batchCurrency: String? = null
            for (rawBillId in billIds) {
                val billId = rawBillId.trim()
                if (billId.isEmpty() || loaded.containsKey(billId)) {
                    continue
                }
                val rawText: String
                db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(billId)).use { c ->
                    if (!c.moveToFirst()) {
                        throw IllegalArgumentException("账单不存在：$billId")
                    }
                    rawText = c.getString(0)
                }
                val bill = JSONObject(rawText)
                if (STATUS_PENDING != bill.optString("reimburseStatus", "")) {
                    throw IllegalStateException("所选账单状态已变更，请刷新后重试")
                }
                if ("expenses" != bill.optString("transactionType") || BillAccounting.refund(bill)) {
                    throw IllegalArgumentException("仅原始支出账单可参与报销")
                }
                if (hasActiveRefund(db, billId)) {
                    throw IllegalStateException("所选账单已有退款记录，不能报销：$billId")
                }
                val curr = billCurrency(bill)
                if (batchCurrency == null) {
                    batchCurrency = curr
                } else if (batchCurrency != curr) {
                    throw IllegalArgumentException("同一批次报销账单币种须一致")
                }
                val billAmt = MoneyValues.parse(bill.getString("amount"), false)
                totalBillAmount = totalBillAmount.add(billAmt)
                loaded[billId] = bill
                billAmounts.add(billAmt)
            }
            if (loaded.isEmpty()) {
                throw IllegalArgumentException("未找到有效的待报销账单")
            }

            if (cleanAccountId.isNotEmpty()) {
                AccountBalances.prepare(db)
                val oldBalance: String
                val accountType: String
                val accountCurrencyRaw: String
                db.rawQuery(
                    "SELECT a.balance, p.account_type, p.currency FROM asset_accounts a " +
                        "LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",
                    arrayOf(cleanAccountId)
                ).use { ac ->
                    if (!ac.moveToFirst()) {
                        throw IllegalArgumentException("收款账户不存在")
                    }
                    oldBalance = ac.getString(0)
                    accountType = if (ac.isNull(1)) "" else ac.getString(1).trim()
                    accountCurrencyRaw = if (ac.isNull(2)) "" else ac.getString(2).trim()
                }
                if ("credit" == accountType) {
                    throw IllegalArgumentException("报销收款账户不能选择信用账户")
                }
                val accountCurrency = normalizeCurrency(accountCurrencyRaw)
                if (batchCurrency != accountCurrency) {
                    throw IllegalArgumentException("报销收款账户币种与账单币种不一致")
                }
                val previous = MoneyValues.parse(oldBalance, true)
                val next = previous.add(receivedAmount)
                val av = ContentValues().apply {
                    put("balance", next.toPlainString())
                }
                if (db.update(
                        "asset_accounts",
                        av,
                        "id=? AND balance=?",
                        arrayOf(cleanAccountId, oldBalance)
                    ) != 1
                ) {
                    throw IllegalStateException("账户余额已变化，请重试")
                }
                accountChanges[cleanAccountId] = receivedAmount
            }

            val distributable = receivedAmount.min(totalBillAmount)
            val perBillReimbursed = distributeAmount(distributable, billAmounts)
            val receivedPlain = receivedAmount.toPlainString()
            val billIdArray = JSONArray()
            var idx = 0
            for ((id, bill) in loaded) {
                val billShare = perBillReimbursed[idx++]
                bill.put("reimburseStatus", STATUS_DONE)
                bill.put("reimbursedAt", effectiveTime)
                bill.put("reimburseAmount", billShare.toPlainString())
                bill.put("reimburseAccountId", cleanAccountId)
                bill.put("reimburseNote", cleanNote)
                bill.put("reimburseRecordId", batchId)

                val bv = ContentValues().apply {
                    put("raw", bill.toString())
                }
                if (db.update("bills", bv, "id=?", arrayOf(id)) != 1) {
                    throw IllegalStateException("更新账单失败：$id")
                }
                billIdArray.put(id)
            }

            val batch = ContentValues().apply {
                put("id", batchId)
                put("bill_ids_json", billIdArray.toString())
                put("total_amount", totalBillAmount.toPlainString())
                put("reimbursed_amount", receivedPlain)
                put("account_id", cleanAccountId)
                put("occurred_at", effectiveTime)
                put("note", cleanNote)
                put("created_at", now)
            }
            db.insertOrThrow(TABLE_BATCHES, null, batch)

            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }

        if (ownTx && context != null && accountChanges.isNotEmpty()) {
            AccountBalanceAlert.changedAfterCommit(context, db, accountChanges)
        }
        return batchId
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun exportJson(db: SQLiteDatabase): JSONArray {
        ensure(db)
        val arr = JSONArray()
        db.rawQuery(
            "SELECT id, bill_ids_json, total_amount, reimbursed_amount, account_id, occurred_at, note, created_at " +
                "FROM $TABLE_BATCHES ORDER BY created_at ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val o = JSONObject().apply {
                    put("id", c.getString(0))
                    put("bill_ids_json", c.getString(1))
                    put("total_amount", c.getString(2))
                    put("reimbursed_amount", c.getString(3))
                    put("account_id", c.getString(4))
                    put("occurred_at", c.getLong(5))
                    put("note", c.getString(6))
                    put("created_at", c.getLong(7))
                }
                arr.put(o)
            }
        }
        return arr
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(db: SQLiteDatabase, batches: JSONArray?): Int {
        ensure(db)
        if (batches == null || batches.length() == 0) return 0
        var inserted = 0
        for (i in 0 until batches.length()) {
            val o = batches.getJSONObject(i)
            val id = o.optString("id", "").trim()
            if (id.isEmpty()) throw JSONException("报销批次缺少 id")
            val v = ContentValues().apply {
                put("id", id)
                put("bill_ids_json", o.optString("bill_ids_json", "[]"))
                put("total_amount", MoneyValues.parse(o.optString("total_amount", "0"), false).toPlainString())
                put("reimbursed_amount", MoneyValues.parse(o.optString("reimbursed_amount", "0"), false).toPlainString())
                put("account_id", o.optString("account_id", ""))
                put("occurred_at", o.optLong("occurred_at", 0L))
                put("note", o.optString("note", ""))
                put("created_at", o.optLong("created_at", 0L))
            }
            if (db.insertWithOnConflict(TABLE_BATCHES, null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                inserted++
            }
        }
        return inserted
    }

    private fun parseMoneyOrZero(text: String): BigDecimal {
        return try {
            MoneyValues.parse(text, false)
        } catch (_: Exception) {
            BigDecimal.ZERO
        }
    }
}
