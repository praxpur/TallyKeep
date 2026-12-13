package cn.localledger.app

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

/** Multi-book (多账本) persistence, active book selection, trash bin, and backup helpers. */
object BookStore {
    const val DEFAULT_BOOK_ID = "default_book"
    const val DEFAULT_BOOK_NAME = "日常账本"

    const val TEMPLATE_DAILY = "daily"
    const val TEMPLATE_TRAVEL = "travel"
    const val TEMPLATE_RENOVATION = "renovation"
    const val TEMPLATE_BUSINESS = "business"
    const val TEMPLATE_BABY = "baby"
    const val TEMPLATE_CUSTOM = "custom"

    const val DEFAULT_COVER_COLOR: Int = 0xFF35618E.toInt()

    private const val PREFS_NAME = "book_prefs"
    private const val KEY_ACTIVE_BOOK_ID = "active_book_id"

    class Book(
        @JvmField val id: String,
        @JvmField val name: String,
        @JvmField val templateType: String,
        @JvmField val coverColor: Int,
        @JvmField val currencyCode: String,
        @JvmField val note: String,
        @JvmField val isDefault: Boolean,
        @JvmField val isDeleted: Boolean,
        @JvmField val deletedAt: Long,
        @JvmField val sortOrder: Int,
        @JvmField val createdAt: Long
    ) {
        @Throws(JSONException::class)
        fun toJson(): JSONObject {
            return JSONObject().apply {
                put("id", id)
                put("name", name)
                put("template_type", templateType)
                put("cover_color", coverColor)
                put("currency_code", currencyCode)
                put("note", note)
                put("is_default", isDefault)
                put("is_deleted", isDeleted)
                put("deleted_at", deletedAt)
                put("sort_order", sortOrder)
                put("created_at", createdAt)
            }
        }
    }

    @JvmStatic
    fun templateLabel(templateType: String?): String {
        return when (templateType) {
            TEMPLATE_DAILY -> "日常账本"
            TEMPLATE_TRAVEL -> "旅行账本"
            TEMPLATE_RENOVATION -> "装修账本"
            TEMPLATE_BUSINESS -> "生意账本"
            TEMPLATE_BABY -> "宝宝账本"
            else -> "自定义"
        }
    }

    @JvmStatic
    fun ensure(db: SQLiteDatabase?) {
        if (db == null || db.isReadOnly) return
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS books(" +
                "id TEXT PRIMARY KEY," +
                "name TEXT NOT NULL," +
                "template_type TEXT NOT NULL DEFAULT 'daily'," +
                "cover_color INTEGER NOT NULL DEFAULT -13278834," +
                "currency_code TEXT NOT NULL DEFAULT 'CNY'," +
                "note TEXT NOT NULL DEFAULT ''," +
                "is_default INTEGER NOT NULL DEFAULT 0," +
                "is_deleted INTEGER NOT NULL DEFAULT 0," +
                "deleted_at INTEGER NOT NULL DEFAULT 0," +
                "sort_order INTEGER NOT NULL DEFAULT 0," +
                "created_at INTEGER NOT NULL DEFAULT 0)"
        )

        val cols = HashSet<String>()
        db.rawQuery("PRAGMA table_info(books)", null).use { c ->
            while (c.moveToNext()) cols.add(c.getString(1))
        }
        addColumnIfMissing(db, cols, "template_type", "TEXT NOT NULL DEFAULT 'daily'")
        addColumnIfMissing(db, cols, "cover_color", "INTEGER NOT NULL DEFAULT -13278834")
        addColumnIfMissing(db, cols, "currency_code", "TEXT NOT NULL DEFAULT 'CNY'")
        addColumnIfMissing(db, cols, "note", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, cols, "is_default", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, cols, "is_deleted", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, cols, "deleted_at", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, cols, "sort_order", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, cols, "created_at", "INTEGER NOT NULL DEFAULT 0")

        db.rawQuery("SELECT 1 FROM books WHERE id=?", arrayOf(DEFAULT_BOOK_ID)).use { c ->
            if (c.moveToFirst()) return
        }
        val v = ContentValues().apply {
            put("id", DEFAULT_BOOK_ID)
            put("name", DEFAULT_BOOK_NAME)
            put("template_type", TEMPLATE_DAILY)
            put("cover_color", DEFAULT_COVER_COLOR)
            put("currency_code", "CNY")
            put("note", "")
            put("is_default", 1)
            put("is_deleted", 0)
            put("deleted_at", 0L)
            put("sort_order", 0)
            put("created_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict("books", null, v, SQLiteDatabase.CONFLICT_IGNORE)
    }

    @JvmStatic
    fun getActiveBookId(context: Context?): String {
        if (context == null) return DEFAULT_BOOK_ID
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val id = prefs.getString(KEY_ACTIVE_BOOK_ID, DEFAULT_BOOK_ID)
        return if (id == null || id.trim().isEmpty()) DEFAULT_BOOK_ID else id.trim()
    }

    @JvmStatic
    fun setActiveBookId(context: Context?, bookId: String?) {
        if (context == null) return
        val normalized = if (bookId == null || bookId.trim().isEmpty()) DEFAULT_BOOK_ID else bookId.trim()
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_BOOK_ID, normalized)
            .apply()
    }

    @JvmStatic
    fun getActiveBook(context: Context?, db: SQLiteDatabase?): Book {
        ensure(db)
        val activeId = getActiveBookId(context)
        val active = getById(db, activeId)
        if (active != null && !active.isDeleted) {
            return active
        }
        if (DEFAULT_BOOK_ID != activeId) {
            setActiveBookId(context, DEFAULT_BOOK_ID)
        }
        val fallback = getById(db, DEFAULT_BOOK_ID)
        if (fallback != null) {
            return fallback
        }
        val all = list(db, false)
        if (all.isNotEmpty()) {
            return all[0]
        }
        return Book(
            DEFAULT_BOOK_ID,
            DEFAULT_BOOK_NAME,
            TEMPLATE_DAILY,
            DEFAULT_COVER_COLOR,
            "CNY",
            "",
            true,
            false,
            0L,
            0,
            System.currentTimeMillis()
        )
    }

    @JvmStatic
    fun getById(db: SQLiteDatabase?, id: String?): Book? {
        if (db == null || id == null || id.trim().isEmpty()) return null
        ensure(db)
        if (!tableExists(db, "books")) return null
        db.rawQuery(
            "SELECT id,name,template_type,cover_color,currency_code,note,is_default,is_deleted,deleted_at,sort_order,created_at FROM books WHERE id=?",
            arrayOf(id.trim())
        ).use { c ->
            if (!c.moveToFirst()) return null
            return fromCursor(c)
        }
    }

    @JvmStatic
    fun list(db: SQLiteDatabase?, includeDeleted: Boolean): List<Book> {
        val out = ArrayList<Book>()
        if (db == null) return out
        ensure(db)
        if (!tableExists(db, "books")) return out
        val sql = if (includeDeleted) {
            "SELECT id,name,template_type,cover_color,currency_code,note,is_default,is_deleted,deleted_at,sort_order,created_at FROM books ORDER BY is_deleted ASC, is_default DESC, sort_order ASC, created_at ASC"
        } else {
            "SELECT id,name,template_type,cover_color,currency_code,note,is_default,is_deleted,deleted_at,sort_order,created_at FROM books WHERE is_deleted=0 ORDER BY is_default DESC, sort_order ASC, created_at ASC"
        }
        db.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                out.add(fromCursor(c))
            }
        }
        return out
    }

    @JvmStatic
    fun create(
        db: SQLiteDatabase?,
        name: String?,
        templateType: String?,
        coverColor: Int,
        currencyCode: String?,
        note: String?
    ): Book {
        ensure(db)
        val cleanName = name?.trim() ?: ""
        if (cleanName.isEmpty()) {
            throw IllegalArgumentException("账本名称不能为空")
        }
        val cleanTemplate = if (templateType == null || templateType.trim().isEmpty()) TEMPLATE_CUSTOM else templateType.trim()
        val cleanColor = if (coverColor == 0) DEFAULT_COVER_COLOR else coverColor
        val cleanCurrency = if (currencyCode == null || currencyCode.trim().isEmpty()) "CNY" else currencyCode.trim().uppercase(Locale.ROOT)
        val cleanNote = note?.trim() ?: ""

        var nextOrder = 1
        db!!.rawQuery("SELECT COALESCE(MAX(sort_order), 0) + 1 FROM books", null).use { c ->
            if (c.moveToFirst()) nextOrder = c.getInt(0)
        }

        val id = "book_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12)
        val now = System.currentTimeMillis()

        val v = ContentValues().apply {
            put("id", id)
            put("name", cleanName)
            put("template_type", cleanTemplate)
            put("cover_color", cleanColor)
            put("currency_code", cleanCurrency)
            put("note", cleanNote)
            put("is_default", 0)
            put("is_deleted", 0)
            put("deleted_at", 0L)
            put("sort_order", nextOrder)
            put("created_at", now)
        }
        db.insertOrThrow("books", null, v)

        return Book(
            id,
            cleanName,
            cleanTemplate,
            cleanColor,
            cleanCurrency,
            cleanNote,
            false,
            false,
            0L,
            nextOrder,
            now
        )
    }

    @JvmStatic
    fun update(
        db: SQLiteDatabase?,
        id: String?,
        name: String?,
        coverColor: Int,
        currencyCode: String?,
        note: String?
    ): Boolean {
        ensure(db)
        if (id == null || id.trim().isEmpty()) return false
        val cleanName = name?.trim() ?: ""
        if (cleanName.isEmpty()) {
            throw IllegalArgumentException("账本名称不能为空")
        }
        val cleanColor = if (coverColor == 0) DEFAULT_COVER_COLOR else coverColor
        val cleanCurrency = if (currencyCode == null || currencyCode.trim().isEmpty()) "CNY" else currencyCode.trim().uppercase(Locale.ROOT)
        val cleanNote = note?.trim() ?: ""

        val v = ContentValues().apply {
            put("name", cleanName)
            put("cover_color", cleanColor)
            put("currency_code", cleanCurrency)
            put("note", cleanNote)
        }
        return db!!.update("books", v, "id=?", arrayOf(id.trim())) == 1
    }

    @JvmStatic
    fun moveToTrash(db: SQLiteDatabase?, id: String?): Boolean {
        ensure(db)
        if (id == null || id.trim().isEmpty()) return false
        val targetId = id.trim()
        if (DEFAULT_BOOK_ID == targetId) return false

        val target = getById(db, targetId)
        if (target == null || target.isDefault || target.isDeleted) return false
        if (countActive(db!!) <= 1) return false

        val v = ContentValues().apply {
            put("is_deleted", 1)
            put("deleted_at", System.currentTimeMillis())
        }
        return db.update("books", v, "id=? AND is_default=0 AND is_deleted=0", arrayOf(targetId)) == 1
    }

    @JvmStatic
    fun restore(db: SQLiteDatabase?, id: String?): Boolean {
        ensure(db)
        if (id == null || id.trim().isEmpty()) return false
        val v = ContentValues().apply {
            put("is_deleted", 0)
            put("deleted_at", 0L)
        }
        return db!!.update("books", v, "id=? AND is_deleted=1", arrayOf(id.trim())) == 1
    }

    @JvmStatic
    fun deletePermanently(db: SQLiteDatabase?, id: String?): Boolean {
        if (db == null || db.isReadOnly) return false
        ensure(db)
        if (id == null || id.trim().isEmpty()) return false
        val targetId = id.trim()
        if (DEFAULT_BOOK_ID == targetId) return false

        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            val target = getById(db, targetId)
            if (target == null || target.isDefault) return false
            if (!target.isDeleted && countActive(db) <= 1) return false

            if (db.delete("books", "id=? AND is_default=0", arrayOf(targetId)) != 1) {
                return false
            }

            // Reassign records belonging to the deleted book to DEFAULT_BOOK_ID so no bills or
            // receivables become invisible orphans while keeping account balances and installments intact.
            reassignBookInBillTable(db, "bills", targetId, DEFAULT_BOOK_ID)
            reassignBookInBillTable(db, "recycled_bills", targetId, DEFAULT_BOOK_ID)
            reassignBookInPreBills(db, targetId, DEFAULT_BOOK_ID)
            reassignBookInBudgetsIfSupported(db, targetId, DEFAULT_BOOK_ID)

            if (ownTx) db.setTransactionSuccessful()
            return true
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    private fun reassignBookInBillTable(
        db: SQLiteDatabase,
        table: String,
        fromBookId: String,
        toBookId: String
    ) {
        if (!tableExists(db, table)) return
        val ids = ArrayList<String>()
        val nextRaw = ArrayList<String>()
        db.rawQuery("SELECT id, raw FROM $table", null).use { c ->
            while (c.moveToNext()) {
                val raw = c.getString(1)
                if (raw == null || !raw.contains(fromBookId)) continue
                try {
                    val obj = JSONObject(raw)
                    if (fromBookId == obj.optString("bookId", "").trim()) {
                        obj.put("bookId", toBookId)
                        ids.add(c.getString(0))
                        nextRaw.add(obj.toString())
                    }
                } catch (_: JSONException) {
                }
            }
        }
        for (i in ids.indices) {
            val v = ContentValues().apply {
                put("raw", nextRaw[i])
            }
            db.update(table, v, "id=?", arrayOf(ids[i]))
        }
    }

    private fun reassignBookInPreBills(
        db: SQLiteDatabase,
        fromBookId: String,
        toBookId: String
    ) {
        if (!tableExists(db, "pre_bills")) return
        val colUpdate = ContentValues().apply {
            put("book_id", toBookId)
        }
        db.update("pre_bills", colUpdate, "book_id=?", arrayOf(fromBookId))

        val ids = ArrayList<String>()
        val nextRaw = ArrayList<String>()
        db.rawQuery("SELECT id, raw FROM pre_bills", null).use { c ->
            while (c.moveToNext()) {
                val raw = c.getString(1)
                if (raw == null || !raw.contains(fromBookId)) continue
                try {
                    val obj = JSONObject(raw)
                    if (fromBookId == obj.optString("bookId", "").trim()) {
                        obj.put("bookId", toBookId)
                        ids.add(c.getString(0))
                        nextRaw.add(obj.toString())
                    }
                } catch (_: JSONException) {
                }
            }
        }
        for (i in ids.indices) {
            val v = ContentValues().apply {
                put("raw", nextRaw[i])
            }
            db.update("pre_bills", v, "id=?", arrayOf(ids[i]))
        }
    }

    private fun reassignBookInBudgetsIfSupported(
        db: SQLiteDatabase,
        fromBookId: String,
        toBookId: String
    ) {
        if (!tableExists(db, "budget_definitions")) return
        var hasBookIdCol = false
        db.rawQuery("PRAGMA table_info(budget_definitions)", null).use { c ->
            while (c.moveToNext()) {
                if ("book_id" == c.getString(1)) {
                    hasBookIdCol = true
                    break
                }
            }
        }
        if (hasBookIdCol) {
            val v = ContentValues().apply {
                put("book_id", toBookId)
            }
            db.update("budget_definitions", v, "book_id=?", arrayOf(fromBookId))
        }
    }

    private fun addColumnIfMissing(
        db: SQLiteDatabase,
        cols: Set<String>,
        name: String,
        def: String
    ) {
        if (!cols.contains(name)) {
            db.execSQL("ALTER TABLE books ADD COLUMN $name $def")
        }
    }

    private fun tableExists(db: SQLiteDatabase, name: String): Boolean {
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(name)
        ).use { c ->
            return c.moveToFirst()
        }
    }

    @JvmStatic
    fun billMatchesBook(bill: JSONObject?, activeBookId: String?): Boolean {
        val target = if (activeBookId == null || activeBookId.trim().isEmpty()) DEFAULT_BOOK_ID else activeBookId.trim()
        if (bill == null) return DEFAULT_BOOK_ID == target
        val billBookId = bill.optString("bookId", "").trim()
        if (billBookId.isEmpty()) {
            return DEFAULT_BOOK_ID == target
        }
        return billBookId == target
    }

    @JvmStatic
    fun countBillsByBook(db: SQLiteDatabase): Map<String, Int> {
        val counts = LinkedHashMap<String, Int>()
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='bills'",
            null
        ).use { tableCheck ->
            if (!tableCheck.moveToFirst()) return counts
        }
        db.rawQuery("SELECT raw FROM bills", null).use { c ->
            while (c.moveToNext()) {
                val raw = c.getString(0)
                var bookId = DEFAULT_BOOK_ID
                if (raw != null && raw.contains("bookId")) {
                    try {
                        val obj = JSONObject(raw)
                        val parsed = obj.optString("bookId", "").trim()
                        if (parsed.isNotEmpty()) bookId = parsed
                    } catch (_: JSONException) {
                    }
                }
                counts[bookId] = (counts[bookId] ?: 0) + 1
            }
        }
        return counts
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun exportJson(db: SQLiteDatabase?): JSONArray {
        ensure(db)
        val array = JSONArray()
        for (b in list(db, true)) {
            array.put(b.toJson())
        }
        return array
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(db: SQLiteDatabase?, books: JSONArray?): Int {
        ensure(db)
        if (books == null) return 0
        var inserted = 0
        val ownTx = !db!!.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            for (i in 0 until books.length()) {
                val item = books.getJSONObject(i)
                val id = item.optString("id", "").trim()
                val name = item.optString("name", "").trim()
                if (id.isEmpty() || name.isEmpty()) {
                    throw JSONException("账本备份缺少 id 或 name")
                }
                val v = ContentValues().apply {
                    put("id", id)
                    put("name", name)
                    put("template_type", item.optString("template_type", TEMPLATE_CUSTOM))
                    put("cover_color", item.optInt("cover_color", DEFAULT_COVER_COLOR))
                    put("currency_code", item.optString("currency_code", "CNY"))
                    put("note", item.optString("note", ""))
                    put("is_default", if (DEFAULT_BOOK_ID == id) 1 else 0)
                    put("is_deleted", if (DEFAULT_BOOK_ID == id) 0 else if (item.optBoolean("is_deleted", false)) 1 else 0)
                    put("deleted_at", item.optLong("deleted_at", 0L))
                    put("sort_order", item.optInt("sort_order", i))
                    put("created_at", item.optLong("created_at", System.currentTimeMillis()))
                }
                if (db.insertWithOnConflict("books", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                    inserted++
                }
            }
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
        return inserted
    }

    private fun countActive(db: SQLiteDatabase): Int {
        db.rawQuery("SELECT COUNT(*) FROM books WHERE is_deleted=0", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    private fun fromCursor(c: Cursor): Book {
        return Book(
            c.getString(0),
            c.getString(1),
            c.getString(2),
            c.getInt(3),
            c.getString(4),
            c.getString(5),
            c.getInt(6) == 1,
            c.getInt(7) == 1,
            c.getLong(8),
            c.getInt(9),
            c.getLong(10)
        )
    }
}
