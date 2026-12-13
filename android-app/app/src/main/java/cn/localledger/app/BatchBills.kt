package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.math.BigDecimal
import java.util.Locale

/** Bulk category editing coordinator and atomic database operations. */
object BatchBills {
    /** Snapshot of an editable (non-transfer) bill shown in batch selection. */
    class EditableBill internal constructor(
        @JvmField val id: String,
        @JvmField val transactionType: String,
        @JvmField val transactionTime: Long,
        @JvmField val amount: String,
        @JvmField val numericAmount: BigDecimal,
        @JvmField val categoryId: String,
        @JvmField val categoryName: String,
        @JvmField val merchant: String,
        @JvmField val product: String,
        @JvmField val remarks: String,
        @JvmField val accountId: String,
        @JvmField val accountLabel: String?,
        @JvmField val bookId: String,
        @JvmField val refund: Boolean,
        @JvmField val duplicate: Boolean
    ) {
        fun isIncome(): Boolean = "income" == transactionType

        fun displayTitle(): String {
            val title = when {
                merchant.isNotEmpty() -> merchant
                product.isNotEmpty() -> product
                else -> categoryName
            }
            return if (refund) "退款 · $title" else title
        }

        fun matchesQuery(needle: String?): Boolean {
            if (needle.isNullOrEmpty()) return true
            return containsIgnoreCase(merchant, needle) ||
                containsIgnoreCase(product, needle) ||
                containsIgnoreCase(remarks, needle) ||
                containsIgnoreCase(amount, needle) ||
                containsIgnoreCase(categoryName, needle) ||
                containsIgnoreCase(categoryId, needle) ||
                containsIgnoreCase(accountLabel, needle)
        }

        companion object {
            private fun containsIgnoreCase(value: String?, needle: String): Boolean {
                return !value.isNullOrEmpty() && value.lowercase(Locale.ROOT).contains(needle)
            }
        }
    }

    /** Launches the full-screen batch bill editor. */
    @JvmStatic
    fun show(activity: Activity?, @Suppress("UNUSED_PARAMETER") ignoredChanged: Runnable?) {
        if (activity == null) return
        BatchBillsActivity.start(activity)
    }

    /** Loads all non-transfer bills ordered newest first for batch editing. */
    @JvmStatic
    fun loadEditableBills(
        db: SQLiteDatabase?,
        categoryLookup: Map<String, CategoryStore.Category>?,
        accountNames: Map<String, String>?
    ): List<EditableBill> {
        val result = ArrayList<EditableBill>()
        if (db == null) return result
        db.rawQuery(
            "SELECT id, raw FROM bills ORDER BY transaction_time DESC, id",
            null
        ).use { c ->
            while (c.moveToNext()) {
                try {
                    val id = c.getString(0)
                    val b = JSONObject(c.getString(1))
                    val txType = b.optString("transactionType", "")
                    if ("expenses" != txType && "income" != txType) continue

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
                        EditableBill(
                            id,
                            txType,
                            b.optLong("transactionTime", 0L),
                            amountStr,
                            numAmt,
                            catCode,
                            catName,
                            merchant,
                            product,
                            remarks,
                            accId,
                            accLabel,
                            b.optString("bookId", "").trim(),
                            BillAccounting.refund(b),
                            b.optBoolean("isDuplicate", false)
                        )
                    )
                } catch (_: Exception) {
                }
            }
        }
        return result
    }

    /** Atomically updates the category of all chosen non-transfer bills. */
    @JvmStatic
    fun applyCategoryUpdate(
        context: Context?,
        chosenIds: Collection<String>?,
        categoryId: String?
    ): Int {
        if (context == null) throw IllegalArgumentException("无效上下文")
        if (chosenIds.isNullOrEmpty()) {
            throw IllegalStateException("请先选择账单")
        }
        val cleanCategory = categoryId?.trim() ?: ""
        if (cleanCategory.isEmpty()) {
            throw IllegalStateException("请选择目标分类")
        }

        var updated = 0
        val ledger = Ledger(context)
        try {
            val db = ledger.writableDatabase
            db.beginTransaction()
            try {
                val categorySnapshot = CategoryStore.resolveCategorySnapshot(db, cleanCategory)
                for (id in chosenIds) {
                    val b: JSONObject
                    db.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(id)).use { c ->
                        if (!c.moveToFirst()) {
                            throw IllegalStateException("账单已不存在，请重新选择")
                        }
                        b = JSONObject(c.getString(0))
                    }
                    if ("transfer" == b.optString("transactionType")) {
                        throw IllegalStateException("转账不能批量修改收支分类")
                    }
                    CategoryStore.applyBillCategorySnapshot(b, cleanCategory, categorySnapshot)
                    val v = ContentValues()
                    v.put("raw", b.toString())
                    if (db.update("bills", v, "id=?", arrayOf(id)) != 1) {
                        throw IllegalStateException("更新失败")
                    }
                    updated++
                }
                db.setTransactionSuccessful()
            } catch (e: IllegalStateException) {
                throw e
            } catch (e: Exception) {
                throw IllegalStateException(e.message ?: "更新失败", e)
            } finally {
                db.endTransaction()
            }
        } finally {
            ledger.close()
        }
        LedgerWidgets.refreshAllAsync(context)
        return updated
    }
}
