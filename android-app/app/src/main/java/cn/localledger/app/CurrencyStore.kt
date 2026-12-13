package cn.localledger.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Collections
import java.util.Locale

/**
 * Multi-currency registry and exchange-rate store backed by SQLite table `currencies`
 * and SharedPreferences for the active base currency.
 */
object CurrencyStore {
    private const val PREFS_NAME = "currency_settings"
    private const val KEY_BASE_CURRENCY = "base_currency"
    const val DEFAULT_BASE_CURRENCY = "CNY"

    @Volatile
    private var cachedBaseCurrency = DEFAULT_BASE_CURRENCY
    private val SYMBOL_CACHE: MutableMap<String, String> = Collections.synchronizedMap(HashMap())

    init {
        SYMBOL_CACHE["CNY"] = "¥"
        SYMBOL_CACHE["USD"] = "$"
        SYMBOL_CACHE["HKD"] = "HK$"
        SYMBOL_CACHE["JPY"] = "¥"
        SYMBOL_CACHE["EUR"] = "€"
        SYMBOL_CACHE["GBP"] = "£"
        SYMBOL_CACHE["TWD"] = "NT$"
        SYMBOL_CACHE["SGD"] = "S$"
        SYMBOL_CACHE["KRW"] = "₩"
        SYMBOL_CACHE["AUD"] = "A$"
        SYMBOL_CACHE["CAD"] = "C$"
        SYMBOL_CACHE["CHF"] = "CHF"
        SYMBOL_CACHE["THB"] = "฿"
        SYMBOL_CACHE["MOP"] = "MOP$"
        SYMBOL_CACHE["MYR"] = "RM"
        SYMBOL_CACHE["RUB"] = "₽"
    }

    private data class DefaultCurrency(
        val code: String,
        val name: String,
        val symbol: String,
        val rate: String,
        val sortOrder: Int
    )

    private val DEFAULT_CURRENCIES = arrayOf(
        DefaultCurrency("CNY", "人民币", "¥", "1.0000", 0),
        DefaultCurrency("USD", "美元", "$", "7.1500", 1),
        DefaultCurrency("HKD", "港元", "HK$", "0.9200", 2),
        DefaultCurrency("JPY", "日元", "¥", "0.0470", 3),
        DefaultCurrency("EUR", "欧元", "€", "7.7500", 4),
        DefaultCurrency("GBP", "英镑", "£", "9.1000", 5),
        DefaultCurrency("TWD", "新台币", "NT$", "0.2200", 6),
        DefaultCurrency("SGD", "新加坡元", "S$", "5.3500", 7),
        DefaultCurrency("KRW", "韩元", "₩", "0.0052", 8),
        DefaultCurrency("AUD", "澳元", "A$", "4.6500", 9)
    )

    /** Immutable currency entry from the `currencies` table. */
    class Currency(
        @JvmField val code: String,
        @JvmField val name: String,
        @JvmField val symbol: String,
        @JvmField val rateToBase: BigDecimal,
        @JvmField val enabled: Boolean,
        @JvmField val sortOrder: Int,
        @JvmField val updatedAt: Long
    )

    /** Ensures the `currencies` table exists and pre-populates common currencies if empty. */
    @JvmStatic
    fun ensure(db: SQLiteDatabase?) {
        if (db == null || db.isReadOnly) return
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS currencies(" +
                "code TEXT PRIMARY KEY," +
                "name TEXT NOT NULL," +
                "symbol TEXT NOT NULL," +
                "rate_to_base TEXT NOT NULL," +
                "is_enabled INTEGER NOT NULL DEFAULT 1," +
                "sort_order INTEGER NOT NULL DEFAULT 0," +
                "updated_at INTEGER NOT NULL DEFAULT 0)"
        )

        var empty = true
        db.rawQuery("SELECT COUNT(*) FROM currencies", null).use { c ->
            if (c.moveToFirst() && c.getInt(0) > 0) {
                empty = false
            }
        }
        if (!empty) return

        val now = System.currentTimeMillis()
        for (row in DEFAULT_CURRENCIES) {
            val cv = ContentValues().apply {
                put("code", row.code)
                put("name", row.name)
                put("symbol", row.symbol)
                put("rate_to_base", row.rate)
                put("is_enabled", 1)
                put("sort_order", row.sortOrder)
                put("updated_at", now)
            }
            db.insertWithOnConflict("currencies", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            SYMBOL_CACHE[row.code] = row.symbol
        }
    }

    /** Returns the configured base currency code (defaults to `"CNY"`). */
    @JvmStatic
    fun getBaseCurrency(context: Context?): String {
        if (context == null) return cachedBaseCurrency
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var code = normalizeCode(prefs.getString(KEY_BASE_CURRENCY, DEFAULT_BASE_CURRENCY))
        if (code.isEmpty()) code = DEFAULT_BASE_CURRENCY
        cachedBaseCurrency = code
        return code
    }

    /** Persists the active base currency code. */
    @JvmStatic
    fun setBaseCurrency(context: Context?, code: String?) {
        val normalized = normalizeCode(code)
        if (normalized.isEmpty()) {
            throw IllegalArgumentException("本位币代码不能为空")
        }
        cachedBaseCurrency = normalized
        if (context != null) {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_BASE_CURRENCY, normalized)
                .apply()
        }
    }

    /**
     * Switches the active base currency and recalculates existing `rate_to_base` values
     * so relative exchange rates remain consistent.
     */
    @JvmStatic
    fun switchBaseCurrency(context: Context?, db: SQLiteDatabase?, newBaseCode: String?) {
        val target = normalizeCode(newBaseCode)
        if (target.isEmpty()) {
            throw IllegalArgumentException("本位币代码不能为空")
        }
        if (db == null || db.isReadOnly) {
            throw IllegalArgumentException("数据库不可用")
        }
        ensure(db)
        val currentBase = getBaseCurrency(context)
        if (target == currentBase) {
            return
        }

        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            val targetCurrency = find(db, target)
            if (targetCurrency == null || targetCurrency.rateToBase.signum() <= 0) {
                throw IllegalArgumentException("找不到目标本位币或汇率无效")
            }

            val pivot = targetCurrency.rateToBase
            val now = System.currentTimeMillis()
            val all = list(db, false)
            val codes = ArrayList<String>(all.size)
            val nextRates = ArrayList<BigDecimal>(all.size)
            for (c in all) {
                val nextRate = if (target == c.code) {
                    BigDecimal.ONE
                } else {
                    c.rateToBase.divide(pivot, 6, RoundingMode.HALF_UP)
                }
                if (nextRate.setScale(6, RoundingMode.HALF_UP).signum() <= 0) {
                    throw IllegalArgumentException("目标本位币与其他币种汇率比值超出精度范围")
                }
                codes.add(c.code)
                nextRates.add(nextRate)
            }
            for (i in codes.indices) {
                val code = codes[i]
                val cv = ContentValues().apply {
                    put("rate_to_base", formatRate(nextRates[i]))
                    if (target == code) {
                        put("is_enabled", 1)
                    }
                    put("updated_at", now)
                }
                db.update("currencies", cv, "code=?", arrayOf(code))
            }
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
        setBaseCurrency(context, target)
    }

    /** Lists currencies ordered by `sort_order ASC, code ASC`. */
    @JvmStatic
    fun list(db: SQLiteDatabase?, enabledOnly: Boolean): List<Currency> {
        if (db == null) return emptyList()
        if (!db.isReadOnly) ensure(db)
        else if (!hasTable(db)) return emptyList()
        val result = ArrayList<Currency>()
        val sql = if (enabledOnly) {
            "SELECT code,name,symbol,rate_to_base,is_enabled,sort_order,updated_at FROM currencies WHERE is_enabled=1 ORDER BY sort_order ASC, code ASC"
        } else {
            "SELECT code,name,symbol,rate_to_base,is_enabled,sort_order,updated_at FROM currencies ORDER BY sort_order ASC, code ASC"
        }
        db.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                val item = readRow(c)
                result.add(item)
                SYMBOL_CACHE[item.code] = item.symbol
            }
        }
        return result
    }

    /** Finds a single currency by code, or returns `null` if not present. */
    @JvmStatic
    fun find(db: SQLiteDatabase?, code: String?): Currency? {
        val normalized = normalizeCode(code)
        if (db == null || normalized.isEmpty()) return null
        if (!db.isReadOnly) ensure(db)
        else if (!hasTable(db)) return null
        db.rawQuery(
            "SELECT code,name,symbol,rate_to_base,is_enabled,sort_order,updated_at FROM currencies WHERE code=?",
            arrayOf(normalized)
        ).use { c ->
            if (c.moveToFirst()) {
                val item = readRow(c)
                SYMBOL_CACHE[item.code] = item.symbol
                return item
            }
        }
        return null
    }

    /** Inserts or updates a currency record. */
    @JvmStatic
    fun saveCurrency(
        db: SQLiteDatabase?,
        code: String?,
        name: String?,
        symbol: String?,
        rateToBase: BigDecimal?,
        enabled: Boolean
    ) {
        if (db == null) throw IllegalArgumentException("数据库不可用")
        ensure(db)
        val normalizedCode = normalizeCode(code)
        if (normalizedCode.isEmpty() || normalizedCode.length > 10) {
            throw IllegalArgumentException("币种代码格式无效")
        }
        val cleanName = name?.trim() ?: ""
        if (cleanName.isEmpty()) {
            throw IllegalArgumentException("币种名称不能为空")
        }
        var cleanSymbol = symbol?.trim() ?: ""
        if (cleanSymbol.isEmpty()) {
            cleanSymbol = normalizedCode
        }
        if (rateToBase == null ||
            rateToBase.signum() <= 0 ||
            rateToBase.setScale(6, RoundingMode.HALF_UP).signum() <= 0
        ) {
            throw IllegalArgumentException("汇率必须大于 0（保留 6 位小数后不能为 0）")
        }

        val sortOrder = nextSortOrder(db, normalizedCode)
        val cv = ContentValues().apply {
            put("code", normalizedCode)
            put("name", cleanName)
            put("symbol", cleanSymbol)
            put("rate_to_base", formatRate(rateToBase))
            put("is_enabled", if (enabled) 1 else 0)
            put("sort_order", sortOrder)
            put("updated_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("currencies", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        SYMBOL_CACHE[normalizedCode] = cleanSymbol
    }

    /** Deletes a non-base currency by code. Returns true if a row was deleted. */
    @JvmStatic
    fun deleteCurrency(context: Context?, db: SQLiteDatabase?, code: String?): Boolean {
        val normalized = normalizeCode(code)
        if (db == null || normalized.isEmpty()) return false
        if (normalized == getBaseCurrency(context)) {
            throw IllegalArgumentException("不能删除当前本位币")
        }
        ensure(db)
        return db.delete("currencies", "code=?", arrayOf(normalized)) > 0
    }

    /**
     * Converts `amount` from `fromCurrencyCode` into the base currency using
     * [RoundingMode.HALF_UP] with 2 decimal places. An empty or `null`
     * `fromCurrencyCode` is treated as legacy `"CNY"`.
     */
    @JvmStatic
    fun convertToBase(
        db: SQLiteDatabase?,
        amount: BigDecimal?,
        fromCurrencyCode: String?
    ): BigDecimal? {
        return convertToBaseInternal(cachedBaseCurrency, db, amount, fromCurrencyCode)
    }

    /** Context-aware overload of [convertToBase]. */
    @JvmStatic
    fun convertToBase(
        context: Context?,
        db: SQLiteDatabase?,
        amount: BigDecimal?,
        fromCurrencyCode: String?
    ): BigDecimal? {
        val base = getBaseCurrency(context)
        return convertToBaseInternal(base, db, amount, fromCurrencyCode)
    }

    private fun convertToBaseInternal(
        baseCode: String,
        db: SQLiteDatabase?,
        amount: BigDecimal?,
        fromCurrencyCode: String?
    ): BigDecimal? {
        if (amount == null) return null
        var code = normalizeCode(fromCurrencyCode)
        if (code.isEmpty()) {
            code = DEFAULT_BASE_CURRENCY
        }
        if (code == baseCode) {
            return amount
        }
        if (db == null) return amount
        val currency = find(db, code)
        if (currency == null || currency.rateToBase.signum() <= 0) {
            return amount
        }
        return amount.multiply(currency.rateToBase).setScale(2, RoundingMode.HALF_UP)
    }

    /** Returns the display symbol for the given currency code (e.g. `¥`, `$`, `€`). */
    @JvmStatic
    fun symbol(code: String?): String {
        val normalized = normalizeCode(code)
        if (normalized.isEmpty()) return "¥"
        val cached = SYMBOL_CACHE[normalized]
        return if (!cached.isNullOrEmpty()) cached else normalized
    }

    /** Exports base currency and all currency definitions as JSON for backup. */
    @JvmStatic
    @Throws(JSONException::class)
    fun exportJson(context: Context?, db: SQLiteDatabase?): JSONObject {
        val root = JSONObject()
        root.put("baseCurrency", getBaseCurrency(context))
        val arr = JSONArray()
        for (c in list(db, false)) {
            val item = JSONObject().apply {
                put("code", c.code)
                put("name", c.name)
                put("symbol", c.symbol)
                put("rate_to_base", c.rateToBase.toPlainString())
                put("is_enabled", if (c.enabled) 1 else 0)
                put("sort_order", c.sortOrder)
                put("updated_at", c.updatedAt)
            }
            arr.put(item)
        }
        root.put("currencies", arr)
        return root
    }

    /** Imports base currency and currency definitions from a backup JSON object. */
    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(context: Context?, db: SQLiteDatabase?, data: JSONObject?): Int {
        if (data == null || db == null || db.isReadOnly) return 0
        val base = normalizeCode(data.optString("baseCurrency", ""))
        if (data.has("currencies") && data.opt("currencies") !is JSONArray) {
            throw JSONException("币种列表格式无效")
        }
        val arr = data.optJSONArray("currencies")
        if (arr == null) {
            if (base.isNotEmpty()) {
                setBaseCurrency(context, base)
            }
            return 0
        }

        // Validate all rows before touching SQLite or SharedPreferences.
        val validatedRows = ArrayList<ContentValues>(arr.length())
        val importedSymbols = HashMap<String, String>()
        val importedRates = HashMap<String, BigDecimal>()
        for (i in 0 until arr.length()) {
            val item = arr.getJSONObject(i)
            val code = normalizeCode(item.optString("code", ""))
            val name = item.optString("name", "").trim()
            var symbol = item.optString("symbol", "").trim()
            val rateRaw = item.optString("rate_to_base", "").trim()
            if (code.isEmpty() || code.length > 10 || name.isEmpty() || rateRaw.isEmpty()) {
                throw JSONException("币种备份记录缺少必要字段")
            }
            val rate = try {
                BigDecimal(rateRaw)
            } catch (_: NumberFormatException) {
                throw JSONException("币种汇率格式无效：$rateRaw")
            }
            if (rate.signum() <= 0 || rate.setScale(6, RoundingMode.HALF_UP).signum() <= 0) {
                throw JSONException("币种汇率必须大于 0（保留 6 位小数后不能为 0）")
            }
            if (symbol.isEmpty()) symbol = code
            val enabled = item.optInt("is_enabled", 1) != 0
            val sortOrder = item.optInt("sort_order", i)
            val updatedAt = item.optLong("updated_at", System.currentTimeMillis())

            val cv = ContentValues().apply {
                put("code", code)
                put("name", name)
                put("symbol", symbol)
                put("rate_to_base", formatRate(rate))
                put("is_enabled", if (enabled) 1 else 0)
                put("sort_order", sortOrder)
                put("updated_at", updatedAt)
            }
            validatedRows.add(cv)
            importedSymbols[code] = symbol
            importedRates[code] = rate
        }

        ensure(db)
        val currentBase = if (context != null) getBaseCurrency(context) else cachedBaseCurrency
        var count = 0
        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            if (base.isNotEmpty() && base != currentBase) {
                var oldBaseInNewBase = importedRates[currentBase]
                if (oldBaseInNewBase == null) {
                    val existingNewBase = find(db, base)
                    if (existingNewBase != null && existingNewBase.rateToBase.signum() > 0) {
                        oldBaseInNewBase = BigDecimal.ONE.divide(existingNewBase.rateToBase, 6, RoundingMode.HALF_UP)
                    }
                }
                if (oldBaseInNewBase != null && oldBaseInNewBase.signum() > 0) {
                    val now = System.currentTimeMillis()
                    for (existing in list(db, false)) {
                        if (importedRates.containsKey(existing.code) || existing.rateToBase.signum() <= 0) {
                            continue
                        }
                        val converted = existing.rateToBase.multiply(oldBaseInNewBase).setScale(6, RoundingMode.HALF_UP)
                        if (converted.signum() > 0) {
                            val rescaled = ContentValues().apply {
                                put("rate_to_base", formatRate(converted))
                                put("updated_at", now)
                            }
                            db.update("currencies", rescaled, "code=?", arrayOf(existing.code))
                        }
                    }
                }
            }
            for (cv in validatedRows) {
                db.insertWithOnConflict("currencies", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
                count++
            }
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }

        SYMBOL_CACHE.putAll(importedSymbols)
        if (base.isNotEmpty()) {
            setBaseCurrency(context, base)
        }
        return count
    }

    private fun hasTable(db: SQLiteDatabase): Boolean {
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='currencies'",
            null
        ).use { c ->
            return c.moveToFirst()
        }
    }

    private fun readRow(c: Cursor): Currency {
        val code = c.getString(0)
        val name = c.getString(1)
        val symbol = c.getString(2)
        val rate = try {
            BigDecimal(c.getString(3))
        } catch (_: Exception) {
            BigDecimal.ONE
        }
        val enabled = c.getInt(4) != 0
        val sortOrder = c.getInt(5)
        val updatedAt = c.getLong(6)
        return Currency(code, name, symbol, rate, enabled, sortOrder, updatedAt)
    }

    private fun nextSortOrder(db: SQLiteDatabase, code: String): Int {
        db.rawQuery("SELECT sort_order FROM currencies WHERE code=?", arrayOf(code)).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        db.rawQuery("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM currencies", null).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }

    private fun formatRate(rate: BigDecimal): String {
        var scaled = rate.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros()
        if (scaled.scale() < 2) {
            scaled = scaled.setScale(2, RoundingMode.HALF_UP)
        }
        return scaled.toPlainString()
    }

    @JvmStatic
    fun normalizeCode(code: String?): String {
        return code?.trim()?.uppercase(Locale.US) ?: ""
    }
}
