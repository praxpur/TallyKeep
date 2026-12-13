package cn.localledger.app

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import java.util.Locale
import java.util.UUID

/**
 * Third-party bill CSV parser (WeChat Pay / Alipay), user-defined account & category
 * mapping store, deduplication engine, and transactional importer.
 */
object BillImportMapper {
    const val PREFS_NAME = "bill_import_mappings"
    private const val KEY_ACCOUNTS = "account_mappings"
    private const val KEY_CATEGORIES = "category_mappings"
    private const val MAX_CSV_BYTES = 20 * 1024 * 1024

    private val DEFAULT_CATEGORY_HINTS: Map<String, String> = Collections.unmodifiableMap(
        LinkedHashMap<String, String>().apply {
            put("餐饮美食", "meals")
            put("餐饮", "meals")
            put("美食", "meals")
            put("交通出行", "transportation")
            put("交通", "transportation")
            put("服饰装扮", "clothing")
            put("服饰美容", "clothing")
            put("日用百货", "dailyNecessities")
            put("生活日用", "dailyNecessities")
            put("充值缴费", "billsPayment")
            put("生活服务", "service")
            put("文化休闲", "entertainment")
            put("休闲娱乐", "entertainment")
            put("运动户外", "sports")
            put("医疗健康", "medical")
            put("教育培训", "education")
            put("数码电器", "digital")
            put("家居家装", "homeFurnishing")
            put("住房物业", "housing")
            put("爱车养车", "transportation")
            put("酒店旅游", "travel")
            put("母婴亲子", "childrearing")
            put("宠物", "pet")
            put("美容美发", "beauty")
            put("美妆护肤", "makeup")
            put("保险", "insurance")
            put("投资理财", "financialManagement")
            put("金融保险", "insurance")
            put("转账红包", "transfer")
            put("微信红包", "socialRelations")
            put("亲友代付", "socialRelations")
            put("扫二维码付款", "shopping")
            put("商户消费", "shopping")
            put("网购", "shopping")
            put("工资", "salary")
            put("奖金", "bonus")
            put("兼职", "part-timeIncome")
            put("退款", "other")
            put("公益", "charity")
        }
    )

    class ParsedRow internal constructor(
        @JvmField val source: String,
        @JvmField val transactionTime: Long,
        @JvmField val direction: String,
        @JvmField val amount: String,
        @JvmField val rawCategory: String,
        @JvmField val counterparty: String,
        @JvmField val commodity: String,
        @JvmField val paymentMethod: String,
        @JvmField val status: String,
        @JvmField val orderNumber: String,
        @JvmField val remark: String,
        @JvmField val ignored: Boolean,
        @JvmField val ignoreReason: String
    )

    class ParseResult internal constructor(
        @JvmField val source: String,
        allRows: List<ParsedRow>,
        newRows: List<ParsedRow>,
        duplicateRows: List<ParsedRow>,
        ignoredRows: List<ParsedRow>,
        @JvmField val errorCount: Int,
        discoveredPaymentMethods: Set<String>,
        discoveredCategories: Set<String>
    ) {
        @JvmField
        val allRows: List<ParsedRow> = Collections.unmodifiableList(allRows)

        @JvmField
        val newRows: List<ParsedRow> = Collections.unmodifiableList(newRows)

        @JvmField
        val duplicateRows: List<ParsedRow> = Collections.unmodifiableList(duplicateRows)

        @JvmField
        val ignoredRows: List<ParsedRow> = Collections.unmodifiableList(ignoredRows)

        @JvmField
        val discoveredPaymentMethods: Set<String> = Collections.unmodifiableSet(discoveredPaymentMethods)

        @JvmField
        val discoveredCategories: Set<String> = Collections.unmodifiableSet(discoveredCategories)

        fun sourceLabel(): String {
            if ("wechat" == source) return "微信支付账单"
            if ("alipay" == source) return "支付宝账单"
            return "第三方账单"
        }
    }

    class ImportResult internal constructor(
        @JvmField val imported: Int,
        @JvmField val skippedDuplicates: Int,
        @JvmField val skippedIgnored: Int,
        @JvmField val failed: Int
    )

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @JvmStatic
    fun getAccountMappings(context: Context): MutableMap<String, String> {
        return readMap(prefs(context), KEY_ACCOUNTS)
    }

    @JvmStatic
    fun getCategoryMappings(context: Context): MutableMap<String, String> {
        return readMap(prefs(context), KEY_CATEGORIES)
    }

    @JvmStatic
    fun setAccountMapping(context: Context, rawPaymentMethod: String?, accountId: String?) {
        val key = normalizeKey(rawPaymentMethod)
        if (key.isEmpty()) return
        val map = getAccountMappings(context)
        val value = accountId?.trim() ?: ""
        if (value.isEmpty()) map.remove(key) else map[key] = value
        writeMap(prefs(context), KEY_ACCOUNTS, map)
    }

    @JvmStatic
    fun removeAccountMapping(context: Context, rawPaymentMethod: String?) {
        setAccountMapping(context, rawPaymentMethod, null)
    }

    @JvmStatic
    fun setCategoryMapping(context: Context, rawCategory: String?, categoryId: String?) {
        val key = normalizeKey(rawCategory)
        if (key.isEmpty()) return
        val map = getCategoryMappings(context)
        val value = categoryId?.trim() ?: ""
        if (value.isEmpty()) map.remove(key) else map[key] = value
        writeMap(prefs(context), KEY_CATEGORIES, map)
    }

    @JvmStatic
    fun removeCategoryMapping(context: Context, rawCategory: String?) {
        setCategoryMapping(context, rawCategory, null)
    }

    @JvmStatic
    fun resolveAccountId(context: Context, rawPaymentMethod: String?): String? {
        val key = normalizeKey(rawPaymentMethod)
        if (key.isEmpty()) return null
        val map = getAccountMappings(context)
        val exact = map[key]
        if (!exact.isNullOrEmpty()) return exact
        for ((k, v) in map) {
            if (key.equals(k, ignoreCase = true) && v.isNotEmpty()) {
                return v
            }
        }
        return null
    }

    @JvmStatic
    fun resolveCategoryId(
        context: Context,
        db: SQLiteDatabase,
        rawCategory: String?,
        direction: String?
    ): String {
        val key = normalizeKey(rawCategory)
        val valid = CategoryStore.byId(db)
        if (key.isNotEmpty()) {
            val map = getCategoryMappings(context)
            val mapped = map[key]
            if (mapped != null && valid.containsKey(mapped)) return mapped
            for ((k, v) in map) {
                if (key.equals(k, ignoreCase = true) && valid.containsKey(v)) {
                    return v
                }
            }
            val hint = DEFAULT_CATEGORY_HINTS[key]
            if (hint != null && valid.containsKey(hint)) {
                val cat = valid[hint]
                if (cat != null && cat.matchesDirection(direction)) return hint
            }
            for (c in valid.values) {
                if (c.matchesDirection(direction) && (c.name == key || key.contains(c.name))) {
                    return c.id
                }
            }
        }
        return "other"
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun exportJson(context: Context): JSONObject {
        val root = JSONObject()
        root.put("version", 1)
        root.put("accountMappings", JSONObject(getAccountMappings(context) as Map<*, *>))
        root.put("categoryMappings", JSONObject(getCategoryMappings(context) as Map<*, *>))
        return root
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(context: Context, root: JSONObject?): Int {
        if (root == null) throw JSONException("映射配置为空")
        var count = 0
        val accounts = getAccountMappings(context)
        val accObj = root.optJSONObject("accountMappings")
        if (accObj != null) {
            val keys = accObj.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val k = normalizeKey(rawKey)
                val v = accObj.optString(rawKey, "").trim()
                if (k.isNotEmpty() && v.isNotEmpty()) {
                    accounts[k] = v
                    count++
                }
            }
        }
        val categories = getCategoryMappings(context)
        val catObj = root.optJSONObject("categoryMappings")
        if (catObj != null) {
            val keys = catObj.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val k = normalizeKey(rawKey)
                val v = catObj.optString(rawKey, "").trim()
                if (k.isNotEmpty() && v.isNotEmpty()) {
                    categories[k] = v
                    count++
                }
            }
        }
        val sp = prefs(context)
        writeMap(sp, KEY_ACCOUNTS, accounts)
        writeMap(sp, KEY_CATEGORIES, categories)
        return count
    }

    @JvmStatic
    @Throws(IOException::class)
    fun parseCsv(context: Context, ledger: Ledger, inStream: InputStream): ParseResult {
        val text = decodeBytes(readAllBytes(inStream))
        return parseCsvText(context, ledger, text)
    }

    @JvmStatic
    fun parseCsvText(@Suppress("UNUSED_PARAMETER") context: Context, ledger: Ledger, csvText: String?): ParseResult {
        val rows = parseCsvRows(csvText ?: "")
        var detectedSource = detectSourceFromMetadata(rows)

        var headerIndex = -1
        var cols: Map<String, Int>? = null
        for (i in rows.indices) {
            val r = rows[i]
            if (r.size < 5) continue
            val candidate = indexHeader(r)
            if (candidate.containsKey("time") && candidate.containsKey("amount") && candidate.containsKey("direction")) {
                headerIndex = i
                cols = candidate
                break
            }
        }
        if (headerIndex < 0 || cols == null) {
            throw IllegalArgumentException("未识别到微信或支付宝账单表头，请确认选择了正确的 CSV 账单文件")
        }

        if ("unknown" == detectedSource) {
            if (cols.containsKey("rawCategory") && cols.containsKey("orderNumber") && hasHeader(rows[headerIndex], "交易订单号")) {
                detectedSource = "alipay"
            } else if (hasHeader(rows[headerIndex], "交易单号") || hasHeader(rows[headerIndex], "当前状态")) {
                detectedSource = "wechat"
            } else if (hasHeader(rows[headerIndex], "交易号") || hasHeader(rows[headerIndex], "商品名称")) {
                detectedSource = "alipay"
            }
        }

        val existing = loadExistingIndex(ledger.readableDatabase)
        val seenInFileOrders = HashSet<String>()
        val seenInFileKeys = HashSet<String>()

        val all = ArrayList<ParsedRow>()
        val fresh = ArrayList<ParsedRow>()
        val dupes = ArrayList<ParsedRow>()
        val ignored = ArrayList<ParsedRow>()
        val methods = LinkedHashSet<String>()
        val rawCats = LinkedHashSet<String>()
        var errorCount = 0

        for (i in headerIndex + 1 until rows.size) {
            val r = rows[i]
            if (isBlankRow(r)) continue

            val timeStr = cleanCell(cell(r, cols["time"]))
            val dirRaw = cleanCell(cell(r, cols["direction"]))
            val amtRaw = cleanCell(cell(r, cols["amount"]))
            val counterparty = cleanCell(cell(r, cols["counterparty"]))
            val commodity = cleanCell(cell(r, cols["commodity"]))
            val payMethod = cleanCell(cell(r, cols["paymentMethod"]))
            val status = cleanCell(cell(r, cols["status"]))
            val rawCat = cleanCell(cell(r, cols["rawCategory"]))
            val orderNo = cleanCell(cell(r, cols["orderNumber"]))
            val remark = cleanCell(cell(r, cols["remark"]))

            if (payMethod.isNotEmpty() && "/" != payMethod) methods.add(payMethod)
            if (rawCat.isNotEmpty() && "/" != rawCat) rawCats.add(rawCat)

            val ts = parseTimestamp(timeStr)
            val direction = parseDirection(dirRaw)
            val normalizedAmt = normalizeAmount(amtRaw)

            if (ts <= 0 || normalizedAmt == null) {
                errorCount++
                continue
            }

            var rowIgnored = false
            var ignoreReason = ""
            if ("neutral" == direction) {
                rowIgnored = true
                ignoreReason = dirRaw.ifEmpty { "不计收支" }
            } else if (isClosedOrFailedStatus(status)) {
                rowIgnored = true
                ignoreReason = status
            }

            val parsed = ParsedRow(
                detectedSource, ts, direction, normalizedAmt,
                if ("/" == rawCat) "" else rawCat,
                if ("/" == counterparty) "" else counterparty,
                if ("/" == commodity) "" else commodity,
                if ("/" == payMethod) "" else payMethod,
                status,
                if ("/" == orderNo) "" else orderNo,
                if ("/" == remark) "" else remark,
                rowIgnored, ignoreReason
            )
            all.add(parsed)

            if (rowIgnored) {
                ignored.add(parsed)
                continue
            }

            val compositeKey = "$ts|$normalizedAmt|$direction"
            val isDup = if (parsed.orderNumber.isNotEmpty()) {
                existing.orderNumbers.contains(parsed.orderNumber) || !seenInFileOrders.add(parsed.orderNumber)
            } else {
                existing.compositeKeys.contains(compositeKey) || !seenInFileKeys.add(compositeKey)
            }

            if (isDup) {
                dupes.add(parsed)
            } else {
                fresh.add(parsed)
            }
        }

        return ParseResult(detectedSource, all, fresh, dupes, ignored, errorCount, methods, rawCats)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun importParsed(context: Context, ledger: Ledger, parsed: ParseResult?): ImportResult {
        if (parsed == null) return ImportResult(0, 0, 0, 0)
        val db = ledger.writableDatabase
        val validAccounts = loadValidAccountIds(db)
        val existing = loadExistingIndex(db)
        val activeBook = BookStore.getActiveBook(context, db)
        val targetBookId = if (activeBook.id.isNotEmpty()) {
            activeBook.id
        } else {
            BookStore.DEFAULT_BOOK_ID
        }
        val accountChanges = LinkedHashMap<String, BigDecimal>()
        var imported = 0
        var skippedDuplicates = parsed.duplicateRows.size
        val skippedIgnored = parsed.ignoredRows.size
        var failed = 0

        db.beginTransaction()
        try {
            for (row in parsed.newRows) {
                val compositeKey = "${row.transactionTime}|${row.amount}|${row.direction}"
                val isDup = if (row.orderNumber.isNotEmpty()) {
                    existing.orderNumbers.contains(row.orderNumber)
                } else {
                    existing.compositeKeys.contains(compositeKey)
                }
                if (isDup) {
                    skippedDuplicates++
                    continue
                }
                db.execSQL("SAVEPOINT bill_import_row")
                var released = false
                try {
                    val bill = buildBillJson(context, db, row, validAccounts, targetBookId)
                    Ledger.validateBill(bill)
                    val v = ContentValues()
                    v.put("id", bill.getString("billId"))
                    v.put("transaction_time", bill.getLong("transactionTime"))
                    v.put("raw", bill.toString())
                    db.insertOrThrow("bills", null, v)

                    if (AccountPosting.linked(bill)) {
                        val delta = AccountPosting.applyChange(db, null, bill)
                        for ((k, value) in delta) {
                            val prev = accountChanges[k]
                            accountChanges[k] = (prev ?: BigDecimal.ZERO).add(value)
                        }
                    }
                    db.execSQL("RELEASE SAVEPOINT bill_import_row")
                    released = true
                    if (row.orderNumber.isNotEmpty()) existing.orderNumbers.add(row.orderNumber)
                    existing.compositeKeys.add(compositeKey)
                    imported++
                } catch (_: JSONException) {
                    if (!released) {
                        db.execSQL("ROLLBACK TO SAVEPOINT bill_import_row")
                        db.execSQL("RELEASE SAVEPOINT bill_import_row")
                    }
                    failed++
                } catch (_: IllegalArgumentException) {
                    if (!released) {
                        db.execSQL("ROLLBACK TO SAVEPOINT bill_import_row")
                        db.execSQL("RELEASE SAVEPOINT bill_import_row")
                    }
                    failed++
                } catch (_: IllegalStateException) {
                    if (!released) {
                        db.execSQL("ROLLBACK TO SAVEPOINT bill_import_row")
                        db.execSQL("RELEASE SAVEPOINT bill_import_row")
                    }
                    failed++
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        if (accountChanges.isNotEmpty()) {
            AccountBalanceAlert.changedAfterCommit(context.applicationContext, db, accountChanges)
            CreditDueReminders.requestCheck(context.applicationContext)
        }
        return ImportResult(imported, skippedDuplicates, skippedIgnored, failed)
    }

    @Throws(JSONException::class)
    private fun buildBillJson(
        context: Context,
        db: SQLiteDatabase,
        row: ParsedRow,
        validAccounts: Set<String>,
        bookId: String?
    ): JSONObject {
        val bill = JSONObject()
        bill.put("billId", UUID.randomUUID().toString())
        bill.put("transactionType", row.direction)
        bill.put("transactionTime", row.transactionTime)
        bill.put("amount", row.amount)
        bill.put("category", resolveCategoryId(context, db, row.rawCategory, row.direction))
        bill.put("currency", "CNY")
        bill.put("bookId", if (bookId.isNullOrBlank()) BookStore.DEFAULT_BOOK_ID else bookId.trim())
        bill.put("isDuplicate", false)
        bill.put("source", if ("alipay" == row.source) "alipay_csv" else "wechat_csv")

        if (row.counterparty.isNotEmpty()) {
            bill.put("merchant_name", row.counterparty)
        }
        val combinedRemark = combineRemarks(row.commodity, row.remark)
        if (combinedRemark.isNotEmpty()) {
            bill.put("remarks", combinedRemark)
        }
        if (row.orderNumber.isNotEmpty()) {
            bill.put("orderNumber", row.orderNumber)
        }
        if (row.paymentMethod.isNotEmpty()) {
            bill.put("paymentMethod", row.paymentMethod)
        }

        var mappedAccountId = resolveAccountId(context, row.paymentMethod)
        if (mappedAccountId == null || !validAccounts.contains(mappedAccountId)) {
            val matched = AccountMatcher.resolveAccountId(
                context, db, row.paymentMethod, if ("alipay" == row.source) "支付宝" else "微信"
            )
            if (matched.isNotEmpty()) mappedAccountId = matched
        }
        if (mappedAccountId != null && validAccounts.contains(mappedAccountId)) {
            bill.put("accountId", mappedAccountId)
            bill.put("accountPostingVersion", 1)
        }
        return bill
    }

    private fun combineRemarks(commodity: String, remark: String): String {
        if (commodity.isEmpty()) return remark
        if (remark.isEmpty() || commodity == remark) return commodity
        return "$commodity · $remark"
    }

    private class ExistingBillIndex {
        val orderNumbers = HashSet<String>()
        val compositeKeys = HashSet<String>()
    }

    private fun loadExistingIndex(db: SQLiteDatabase): ExistingBillIndex {
        val idx = ExistingBillIndex()
        collectIndexFromTable(db, "bills", idx)
        if (tableExists(db, "recycled_bills")) {
            collectIndexFromTable(db, "recycled_bills", idx)
        }
        return idx
    }

    private fun collectIndexFromTable(
        db: SQLiteDatabase,
        table: String,
        idx: ExistingBillIndex
    ) {
        db.rawQuery("SELECT transaction_time, raw FROM $table", null).use { c ->
            while (c.moveToNext()) {
                val time = c.getLong(0)
                try {
                    val raw = JSONObject(c.getString(1))
                    val order = raw.optString("orderNumber", "").trim()
                    if (order.isNotEmpty()) idx.orderNumbers.add(order)
                    val dir = raw.optString("transactionType", "")
                    val amtStr = raw.optString("amount", "")
                    if (dir.isNotEmpty() && amtStr.isNotEmpty()) {
                        try {
                            val normAmt = BigDecimal(amtStr).stripTrailingZeros().toPlainString()
                            idx.compositeKeys.add("$time|$normAmt|$dir")
                        } catch (_: NumberFormatException) {
                        }
                    }
                } catch (_: JSONException) {
                }
            }
        }
    }

    private fun tableExists(db: SQLiteDatabase, name: String): Boolean {
        return db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name))
            .use { c -> c.moveToFirst() }
    }

    private fun loadValidAccountIds(db: SQLiteDatabase): Set<String> {
        val ids = HashSet<String>()
        db.rawQuery("SELECT id FROM asset_accounts", null).use { c ->
            while (c.moveToNext()) ids.add(c.getString(0))
        }
        return ids
    }

    private fun detectSourceFromMetadata(rows: List<List<String>>): String {
        val limit = minOf(rows.size, 25)
        for (i in 0 until limit) {
            for (cell in rows[i]) {
                if (cell.contains("微信支付")) return "wechat"
                if (cell.contains("支付宝")) return "alipay"
            }
        }
        return "unknown"
    }

    private fun hasHeader(row: List<String>, target: String): Boolean {
        for (c in row) {
            if (target == cleanCell(c)) return true
        }
        return false
    }

    private fun indexHeader(row: List<String>): Map<String, Int> {
        val map = HashMap<String, Int>()
        for (i in row.indices) {
            val h = cleanCell(row[i])
            if ("交易时间" == h || ("付款时间" == h && !map.containsKey("time")) || ("交易创建时间" == h && !map.containsKey("time"))) {
                if ("交易时间" == h || !map.containsKey("time")) map["time"] = i
            } else if ("收/支" == h) {
                map["direction"] = i
            } else if ("金额" == h || "金额(元)" == h || "金额（元）" == h) {
                map["amount"] = i
            } else if ("交易对方" == h) {
                map["counterparty"] = i
            } else if ("商品" == h || "商品说明" == h || "商品名称" == h) {
                map["commodity"] = i
            } else if ("支付方式" == h || "收/付款方式" == h) {
                map["paymentMethod"] = i
            } else if ("当前状态" == h || "交易状态" == h) {
                map["status"] = i
            } else if ("交易分类" == h || ("交易类型" == h && !map.containsKey("rawCategory"))) {
                if ("交易分类" == h || !map.containsKey("rawCategory")) map["rawCategory"] = i
            } else if ("交易单号" == h || "交易订单号" == h || "交易号" == h) {
                map["orderNumber"] = i
            } else if ("备注" == h) {
                map["remark"] = i
            }
        }
        return map
    }

    private fun cell(row: List<String>, idx: Int?): String {
        return if (idx == null || idx < 0 || idx >= row.size) "" else row[idx]
    }

    private fun cleanCell(s: String?): String {
        return s?.replace("\t", "")?.replace("\uFEFF", "")?.trim() ?: ""
    }

    private fun isBlankRow(r: List<String>): Boolean {
        for (s in r) {
            if (cleanCell(s).isNotEmpty()) return false
        }
        return true
    }

    private fun parseDirection(raw: String): String {
        if ("支出" == raw) return "expenses"
        if ("收入" == raw) return "income"
        return "neutral"
    }

    private fun isClosedOrFailedStatus(status: String?): Boolean {
        if (status.isNullOrEmpty()) return false
        return status.contains("关闭") || status.contains("失败") || status.contains("撤销") || status.contains("已全额退款")
    }

    private fun normalizeAmount(raw: String?): String? {
        if (raw.isNullOrEmpty()) return null
        val cleaned = raw.replace("¥", "").replace("￥", "").replace(",", "").replace(" ", "").trim()
        if (cleaned.isEmpty()) return null
        return try {
            val bd = MoneyValues.parse(cleaned, false)
            if (bd.signum() <= 0) null else bd.stripTrailingZeros().toPlainString()
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun parseTimestamp(raw: String?): Long {
        if (raw.isNullOrEmpty()) return -1
        val patterns = arrayOf("yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm")
        for (p in patterns) {
            val sdf = SimpleDateFormat(p, Locale.US)
            sdf.isLenient = false
            val pos = ParsePosition(0)
            val d = sdf.parse(raw, pos)
            if (d != null && pos.index == raw.length) {
                return d.time
            }
        }
        return -1
    }

    @Throws(IOException::class)
    private fun readAllBytes(inStream: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        var read: Int
        while (inStream.read(buf).also { read = it } != -1) {
            total += read
            if (total > MAX_CSV_BYTES) throw IOException("CSV 文件过大（超过 20MB）")
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun decodeBytes(bytes: ByteArray): String {
        if (bytes.size >= 3 && (bytes[0].toInt() and 0xFF) == 0xEF && (bytes[1].toInt() and 0xFF) == 0xBB && (bytes[2].toInt() and 0xFF) == 0xBF) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        return try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charset.forName("GBK"))
        }
    }

    private fun parseCsvRows(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var currentRow = ArrayList<String>()
        val cell = StringBuilder()
        var inQuotes = false
        val len = text.length
        var i = 0
        while (i < len) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < len && text[i + 1] == '"') {
                        cell.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    cell.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        currentRow.add(cell.toString())
                        cell.setLength(0)
                    }
                    '\r', '\n' -> {
                        if (ch == '\r' && i + 1 < len && text[i + 1] == '\n') i++
                        currentRow.add(cell.toString())
                        cell.setLength(0)
                        rows.add(currentRow)
                        currentRow = ArrayList()
                    }
                    else -> cell.append(ch)
                }
            }
            i++
        }
        if (cell.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(cell.toString())
            rows.add(currentRow)
        }
        return rows
    }

    private fun normalizeKey(key: String?): String {
        return key?.trim() ?: ""
    }

    private fun readMap(sp: SharedPreferences, key: String): MutableMap<String, String> {
        val map = LinkedHashMap<String, String>()
        val raw = sp.getString(key, "") ?: ""
        if (raw.isEmpty()) return map
        try {
            val obj = JSONObject(raw)
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = obj.optString(k, "").trim()
                if (k.trim().isNotEmpty() && v.isNotEmpty()) {
                    map[k.trim()] = v
                }
            }
        } catch (_: JSONException) {
        }
        return map
    }

    private fun writeMap(sp: SharedPreferences, key: String, map: Map<String, String>) {
        val obj = JSONObject()
        try {
            for ((k, v) in map) {
                if (k.isNotEmpty() && v.isNotEmpty()) {
                    obj.put(k, v)
                }
            }
        } catch (_: JSONException) {
        }
        sp.edit().putString(key, obj.toString()).apply()
    }
}
