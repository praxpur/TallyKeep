package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal

/** Recycle deleted bills in a transaction; restores never overwrite an existing ID. */
object BillRecycleBin {
    /** Snapshot of a trashed bill shown in the full-screen recycle bin. */
    class TrashedBill(
        @JvmField val id: String,
        @JvmField val transactionType: String,
        @JvmField val transactionTime: Long,
        @JvmField val deletedAt: Long,
        @JvmField val amount: String,
        @JvmField val numericAmount: BigDecimal,
        @JvmField val categoryId: String,
        @JvmField val categoryName: String,
        @JvmField val merchant: String,
        @JvmField val product: String,
        @JvmField val remarks: String,
        @JvmField val accountLabel: String?,
        @JvmField val refund: Boolean
    ) {
        fun isIncome(): Boolean = "income" == transactionType

        fun isTransfer(): Boolean = "transfer" == transactionType

        fun displayTitle(): String {
            val title = when {
                merchant.isNotEmpty() -> merchant
                product.isNotEmpty() -> product
                else -> categoryName
            }
            return if (refund) "退款 · $title" else title
        }
    }

    @JvmStatic
    fun ensure(db: SQLiteDatabase?) {
        if (db == null || db.isReadOnly) return
        db.execSQL("CREATE TABLE IF NOT EXISTS recycled_bills(id TEXT PRIMARY KEY, transaction_time INTEGER NOT NULL, raw TEXT NOT NULL, deleted_at INTEGER NOT NULL)")
    }

    private fun hasTable(db: SQLiteDatabase?): Boolean {
        if (db == null) return false
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='recycled_bills'",
            null
        ).use { c -> return c.moveToFirst() }
    }

    @JvmStatic
    fun moveToTrash(context: Context?, id: String?): Boolean = moveToTrash(context, id, null)

    @JvmStatic
    fun moveToTrash(context: Context?, id: String?, expected: JSONObject?): Boolean {
        if (context == null || id == null || id.trim().isEmpty()) return false
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            val accountChanges: Map<String, BigDecimal>
            db.beginTransaction()
            try {
                if (ledger.hasRefund(db, id) || ledger.hasArchivedRefund(db, id)) return false
                // Keep both sides live until the user removes their association.
                for (table in arrayOf("bills", "recycled_bills")) {
                    if ("recycled_bills" == table && !hasTable(db)) continue
                    db.rawQuery("SELECT id,raw FROM $table", null).use { linked ->
                        while (linked.moveToNext()) {
                            val other = JSONObject(linked.getString(1))
                            val links = other.optJSONArray("linkedBills") ?: continue
                            if (linked.getString(0) == id && links.length() > 0) return false
                            for (i in 0 until links.length()) {
                                if (id == links.optString(i)) return false
                            }
                        }
                    }
                }
                db.rawQuery(
                    "SELECT transaction_time,raw FROM bills WHERE id=?",
                    arrayOf(id)
                ).use { c ->
                    if (!c.moveToFirst()) return false
                    val bill = JSONObject(c.getString(1))
                    if (!bill.optString("creditInstallmentId", "").isEmpty() ||
                        !bill.optString("installmentPlanId", "").isEmpty()
                    ) {
                        return false
                    }
                    if (expected != null && bill.toString() != expected.toString()) return false
                    accountChanges = AccountPosting.applyChange(db, bill, null)
                    val values = ContentValues()
                    values.put("id", id)
                    values.put("transaction_time", c.getLong(0))
                    values.put("raw", bill.toString())
                    values.put("deleted_at", System.currentTimeMillis())
                    db.insertOrThrow("recycled_bills", null, values)
                }
                if (db.delete("bills", "id=?", arrayOf(id)) != 1) return false
                db.setTransactionSuccessful()
            } catch (_: JSONException) {
                return false
            } finally {
                db.endTransaction()
            }
            AccountBalanceAlert.changedAfterCommit(context, db, accountChanges)
            CreditDueReminders.requestCheck(context)
            LedgerWidgets.refreshAllAsync(context)
            return true
        } finally {
            ledger.close()
        }
    }

    /** Launches the full-screen recycle bin. */
    @JvmStatic
    fun show(activity: Activity?) {
        if (activity == null) return
        BillRecycleBinActivity.start(activity)
    }

    /** Loads trashed bills newest-deleted first for the full-screen recycle bin. */
    @JvmStatic
    fun loadTrashed(
        db: SQLiteDatabase?,
        categoryLookup: Map<String, CategoryStore.Category>?,
        accountNames: Map<String, String>?
    ): List<TrashedBill> {
        val result = ArrayList<TrashedBill>()
        if (db == null) return result
        ensure(db)
        if (!hasTable(db)) return result
        db.rawQuery(
            "SELECT id, raw, deleted_at FROM recycled_bills ORDER BY deleted_at DESC, id",
            null
        ).use { c ->
            while (c.moveToNext()) {
                try {
                    val id = c.getString(0)
                    val b = JSONObject(c.getString(1))
                    val deletedAt = c.getLong(2)
                    val catCode = b.optString("category", "").trim()
                    val catName = CategoryStore.displayName(categoryLookup, catCode)
                    var merchant = b.optString("merchant_name", "").trim()
                    if (merchant.isEmpty()) merchant = b.optString("merchantName", "").trim()
                    val product = b.optString("product_name", "").trim()
                    val remarks = b.optString("remarks", "").trim()
                    val accId = b.optString("accountId", "").trim()
                    var accLabel =
                        if (!accId.isEmpty() && accountNames != null) accountNames[accId] else null
                    if (accLabel == null) {
                        accLabel = b.optString("paymentMethod", "").trim()
                        if (accLabel.isEmpty()) accLabel = b.optString("paymentSource", "").trim()
                    }
                    val amountStr = b.optString("amount", "0").trim()
                    var numAmt = BigDecimal.ZERO
                    try {
                        numAmt = MoneyValues.parse(amountStr, false)
                    } catch (_: Exception) {
                    }
                    result.add(
                        TrashedBill(
                            id,
                            b.optString("transactionType", ""),
                            b.optLong("transactionTime", 0L),
                            deletedAt,
                            amountStr,
                            numAmt,
                            catCode,
                            catName,
                            merchant,
                            product,
                            remarks,
                            accLabel,
                            BillAccounting.refund(b)
                        )
                    )
                } catch (_: Exception) {
                }
            }
        }
        return result
    }

    @JvmStatic
    @Throws(Exception::class)
    fun permanentDelete(context: Context, id: String) {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            CreditInstallmentStore.ensure(db)
            db.beginTransaction()
            try {
                CreditInstallmentStore.protectConvertedOriginal(db, id)
                db.rawQuery("SELECT raw FROM recycled_bills WHERE id=?", arrayOf(id)).use { item ->
                    if (item.moveToFirst() &&
                        !JSONObject(item.getString(0)).optString("creditInstallmentId", "").isEmpty()
                    ) {
                        throw IllegalStateException("分期明细只能在分期组回收站整组处理")
                    }
                }
                for (table in arrayOf("bills", "recycled_bills")) {
                    db.rawQuery("SELECT id,raw FROM $table WHERE id<>?", arrayOf(id)).use { c ->
                        while (c.moveToNext()) {
                            val bill = JSONObject(c.getString(1))
                            if (id == bill.optString("refundOf", "")) {
                                throw IllegalStateException("该账单仍有退款记录，请先处理退款单")
                            }
                            val links = bill.optJSONArray("linkedBills")
                            if (links != null) {
                                for (i in 0 until links.length()) {
                                    if (id == links.optString(i)) {
                                        throw IllegalStateException("该账单仍有关联记录，请先解除关联")
                                    }
                                }
                            }
                        }
                    }
                }
                if (db.delete("recycled_bills", "id=?", arrayOf(id)) != 1) {
                    throw IllegalStateException("回收站账单不存在")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
    }

    /** Restores one trashed bill plus its refund/linked closure; returns restored count. */
    @JvmStatic
    @Throws(Exception::class)
    fun restore(context: Context, id: String): Int {
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.beginTransaction()
            val restored: Int
            val accountChanges = LinkedHashMap<String, BigDecimal>()
            try {
                val pending = LinkedHashMap<String, JSONObject>()
                val queue = ArrayDeque<String>()
                queue.add(id)
                while (queue.isNotEmpty()) {
                    val next = queue.removeFirst()
                    if (pending.containsKey(next)) continue
                    var alreadyLive = false
                    db.rawQuery("SELECT 1 FROM bills WHERE id=?", arrayOf(next)).use { live ->
                        if (live.moveToFirst()) {
                            if (next == id) throw IllegalStateException("已有相同 ID 的账单，请先核对")
                            alreadyLive = true
                        }
                    }
                    if (alreadyLive) continue

                    val bill: JSONObject
                    db.rawQuery("SELECT raw FROM recycled_bills WHERE id=?", arrayOf(next))
                        .use { trash ->
                            if (!trash.moveToFirst()) {
                                throw IllegalStateException("关联账单或退款原单不存在：$next")
                            }
                            bill = JSONObject(trash.getString(0))
                            Ledger.validateBill(bill)
                        }
                    if (next != bill.getString("billId")) {
                        throw IllegalStateException("回收站账单 ID 不一致")
                    }
                    CreditInstallmentStore.protectConvertedOriginal(db, next)
                    pending[next] = bill
                    val parent = bill.optString("refundOf", "")
                    if (parent.isNotEmpty()) queue.add(parent)
                    if (bill.has("linkedBills") && bill.opt("linkedBills") !is JSONArray) {
                        throw IllegalStateException("关联信息格式无效")
                    }
                    val links = bill.optJSONArray("linkedBills")
                    val seen = HashSet<String>()
                    if (links != null) {
                        for (i in 0 until links.length()) {
                            val target = links.getString(i)
                            if (target.isEmpty() || target == next || !seen.add(target)) {
                                throw IllegalStateException("关联信息无效，请核对备份")
                            }
                            queue.add(target)
                        }
                    }
                }
                // Restore the complete closure before checking refund totals or repairing backlinks.
                for ((key, bill) in pending) {
                    if (!bill.optString("creditInstallmentId", "").isEmpty()) {
                        throw IllegalStateException("分期生成明细不能单独恢复，请在分期管理中核对")
                    }
                    val values = ContentValues()
                    values.put("id", key)
                    values.put("transaction_time", bill.getLong("transactionTime"))
                    values.put("raw", bill.toString())
                    if (db.insertWithOnConflict("bills", null, values, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
                        throw IllegalStateException("已有相同 ID 的账单，请先核对")
                    }
                }
                for ((currentId, bill) in pending) {
                    val original = bill.optString("refundOf", "")
                    if (original.isNotEmpty()) ledger.validateRefund(db, bill)
                    val links = bill.optJSONArray("linkedBills")
                    if (links != null) {
                        for (i in 0 until links.length()) {
                            val target = links.getString(i)
                            val peer: JSONObject
                            db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(target))
                                .use { c ->
                                    if (!c.moveToFirst()) throw IllegalStateException("关联账单不存在")
                                    peer = JSONObject(c.getString(0))
                                }
                            if (peer.has("linkedBills") && peer.opt("linkedBills") !is JSONArray) {
                                throw IllegalStateException("关联账单信息格式无效")
                            }
                            var back = peer.optJSONArray("linkedBills")
                            if (back == null) back = JSONArray()
                            var found = false
                            for (j in 0 until back.length()) {
                                if (currentId == back.optString(j)) found = true
                            }
                            if (!found) {
                                back.put(currentId)
                                peer.put("linkedBills", back)
                                val update = ContentValues()
                                update.put("raw", peer.toString())
                                if (db.update("bills", update, "id=?", arrayOf(target)) != 1) {
                                    throw IllegalStateException("关联账单不存在")
                                }
                            }
                        }
                    }
                }
                for (bill in pending.values) {
                    for ((k, v) in AccountPosting.applyChange(db, null, bill)) {
                        val prior = accountChanges[k]
                        accountChanges[k] = if (prior == null) v else prior.add(v)
                    }
                }
                for (restoredId in pending.keys) {
                    if (db.delete("recycled_bills", "id=?", arrayOf(restoredId)) != 1) {
                        throw IllegalStateException("回收站记录不存在")
                    }
                }
                restored = pending.size
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            AccountBalanceAlert.changedAfterCommit(context, db, accountChanges)
            CreditDueReminders.requestCheck(context)
            if (restored > 0) LedgerWidgets.refreshAllAsync(context)
            return restored
        } finally {
            ledger.close()
        }
    }
}
