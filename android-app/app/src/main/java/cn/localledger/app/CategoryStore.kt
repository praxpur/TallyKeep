package cn.localledger.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONException
import org.json.JSONObject
import java.util.Collections
import java.util.UUID

/** Unified registry, custom-category persistence, sorting, and migration for bill categories. */
object CategoryStore {
    class Category(
        @JvmField val id: String,
        @JvmField val name: String,
        @JvmField val direction: String,
        @JvmField val iconKey: String,
        @JvmField val custom: Boolean,
        @JvmField val sortOrder: Int
    ) {
        fun matchesDirection(filter: String?): Boolean {
            if (filter.isNullOrEmpty() || "all" == filter) return true
            return "all" == direction || direction.isEmpty() || filter == direction
        }
    }

    private fun sys(code: String, direction: String, sortOrder: Int): Category {
        return Category(code, CategoryNames.display(code), direction, code, false, sortOrder)
    }

    private val BUILTIN = arrayOf(
        sys("meals", "expenses", 1),
        sys("snacks", "expenses", 2),
        sys("shopping", "expenses", 3),
        sys("transportation", "expenses", 4),
        sys("dailyNecessities", "expenses", 5),
        sys("entertainment", "expenses", 6),
        sys("clothing", "expenses", 7),
        sys("billsPayment", "expenses", 8),
        sys("telecommunication", "expenses", 9),
        sys("digital", "expenses", 10),
        sys("housing", "expenses", 11),
        sys("homeFurnishing", "expenses", 12),
        sys("medical", "expenses", 13),
        sys("education", "expenses", 14),
        sys("sports", "expenses", 15),
        sys("beauty", "expenses", 16),
        sys("makeup", "expenses", 17),
        sys("socialRelations", "expenses", 18),
        sys("tobacco&alcohol", "expenses", 19),
        sys("travel", "expenses", 20),
        sys("pet", "expenses", 21),
        sys("childrearing", "expenses", 22),
        sys("insurance", "expenses", 23),
        sys("investment", "expenses", 24),
        sys("service", "expenses", 25),
        sys("charity", "expenses", 26),
        sys("salary", "income", 101),
        sys("bonus", "income", 102),
        sys("part-timeIncome", "income", 103),
        sys("business", "income", 104),
        sys("financialManagement", "income", 105),
        sys("livingExpenses", "income", 106),
        sys("secondHandTrading", "income", 107),
        sys("transfer", "all", 900),
        sys("other", "all", 9999)
    )

    @JvmStatic
    fun isBuiltin(id: String?): Boolean {
        if (id.isNullOrEmpty()) return false
        for (c in BUILTIN) {
            if (c.id == id) return true
        }
        return false
    }

    @JvmStatic
    fun isSystemCustomized(db: SQLiteDatabase?, id: String?): Boolean {
        if (db == null || !isBuiltin(id)) return false
        db.rawQuery("SELECT id, raw FROM categories WHERE kind='bills_system_category'", null).use { cur ->
            while (cur.moveToNext()) {
                try {
                    val raw = JSONObject(cur.getString(1))
                    if (!raw.optBoolean("userCustomized", false)) continue
                    if (id == resolveSystemKey(cur.getString(0), raw)) return true
                } catch (_: JSONException) {
                }
            }
        }
        return false
    }

    private fun resolveSystemKey(rowId: String, raw: JSONObject): String {
        val explicit = raw.optString("systemCode", "").trim()
        if (explicit.isNotEmpty() && isBuiltin(explicit)) return explicit
        if (isBuiltin(rowId)) return rowId
        val content = raw.optString("content", "").trim()
        if (isBuiltin(content)) return content
        return content.ifEmpty { rowId }
    }

    @JvmStatic
    fun all(db: SQLiteDatabase?): List<Category> {
        val systemMap = LinkedHashMap<String, Category>()
        for (c in BUILTIN) systemMap[c.id] = c

        val customMap = LinkedHashMap<String, Category>()
        val customizedSysKeys = HashSet<String>()

        if (db != null) {
            db.rawQuery("SELECT id,kind,raw FROM categories ORDER BY kind,id", null).use { cur ->
                while (cur.moveToNext()) {
                    val rowId = cur.getString(0)
                    val kind = cur.getString(1)
                    try {
                        val raw = JSONObject(cur.getString(2))
                        var content = raw.optString("content", rowId).trim()
                        if (content.isEmpty()) content = rowId
                        val imageId = raw.optString("imageId", "").trim()
                        val txType = raw.optString("transactionType", "").trim()
                        val sortOrder = raw.optInt("sortOrder", 500)
                        if ("bills_system_category" == kind) {
                            val sysKey = resolveSystemKey(rowId, raw)
                            val userCustomized = raw.optBoolean("userCustomized", false)
                            if (!userCustomized && customizedSysKeys.contains(sysKey)) {
                                continue
                            }
                            if (userCustomized) {
                                customizedSysKeys.add(sysKey)
                            }
                            val existing = systemMap[sysKey]
                            val mergedDir = when {
                                userCustomized && txType.isNotEmpty() -> txType
                                existing == null -> txType.ifEmpty { "all" }
                                txType.isEmpty() || existing.direction == txType -> existing.direction
                                else -> "all"
                            }
                            val displayOverride = raw.optString("displayName", "").trim()
                            val mergedName = displayOverride.ifEmpty { CategoryNames.display(content) }
                            val mergedIcon = imageId.ifEmpty { existing?.iconKey ?: sysKey }
                            val mergedOrder = if (existing != null && raw.has("sortOrder")) sortOrder else (existing?.sortOrder ?: sortOrder)
                            systemMap[sysKey] = Category(sysKey, mergedName, mergedDir, mergedIcon, false, mergedOrder)
                        } else {
                            val dir = txType.ifEmpty { "all" }
                            val icon = imageId.ifEmpty { rowId }
                            customMap[rowId] = Category(rowId, CategoryNames.display(content), dir, icon, true, sortOrder)
                        }
                    } catch (_: JSONException) {
                    }
                }
            }
        }

        if (db != null && hasHierarchyTable(db)) {
            val mergedById = LinkedHashMap<String, Category>(systemMap)
            mergedById.putAll(customMap)

            val parentMap = HashMap<String, String>()
            val orderMap = HashMap<String, Int>()
            val deletedIds = HashSet<String>()
            db.rawQuery("SELECT category_id, parent_id, sort_order, is_deleted FROM category_hierarchy", null).use { cur ->
                while (cur.moveToNext()) {
                    val cid = cur.getString(0)
                    parentMap[cid] = cur.getString(1) ?: ""
                    orderMap[cid] = cur.getInt(2)
                    if (cur.getInt(3) != 0) deletedIds.add(cid)
                }
            }

            if (orderMap.isNotEmpty()) {
                val topLevel = ArrayList<Category>()
                val childrenMap = HashMap<String, MutableList<Category>>()
                val validIds = mergedById.keys
                for (c in mergedById.values) {
                    val hOrder = orderMap[c.id]
                    val resolved = if (hOrder != null) {
                        Category(c.id, c.name, c.direction, c.iconKey, c.custom, hOrder)
                    } else {
                        c
                    }
                    val parentId = resolveTopLevelParentId(c.id, parentMap, validIds, deletedIds)
                    if (parentId.isEmpty()) {
                        topLevel.add(resolved)
                    } else {
                        childrenMap.getOrPut(parentId) { ArrayList() }.add(resolved)
                    }
                }

                topLevel.sortWith(Comparator(::compareCategories))
                for (kids in childrenMap.values) {
                    kids.sortWith(Comparator(::compareCategories))
                }

                val result = ArrayList<Category>(mergedById.size)
                for (parent in topLevel) {
                    result.add(parent)
                    childrenMap[parent.id]?.let { result.addAll(it) }
                }
                return result
            }
        }

        val systemWithoutOther = ArrayList<Category>()
        var other: Category? = null
        for (c in systemMap.values) {
            if ("other" == c.id) other = c else systemWithoutOther.add(c)
        }
        val customList = ArrayList(customMap.values)
        systemWithoutOther.sortWith(Comparator(::compareCategories))
        customList.sortWith(Comparator(::compareCategories))

        val result = ArrayList<Category>(systemWithoutOther.size + customList.size + 1)
        result.addAll(systemWithoutOther)
        result.addAll(customList)
        if (other != null) result.add(other)
        return result
    }

    private fun compareCategories(a: Category, b: Category): Int {
        val cmp = a.sortOrder.compareTo(b.sortOrder)
        if (cmp != 0) return cmp
        if (("other" == a.id) != ("other" == b.id)) {
            return if ("other" == a.id) 1 else -1
        }
        return a.name.compareTo(b.name)
    }

    private fun hasHierarchyTable(db: SQLiteDatabase): Boolean {
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='category_hierarchy'", null).use { c ->
            return c.moveToFirst()
        }
    }

    @JvmStatic
    fun list(db: SQLiteDatabase?, directionFilter: String?): List<Category> {
        val all = all(db)
        val filterDir = !directionFilter.isNullOrEmpty() && "all" != directionFilter
        val filtered = ArrayList<Category>()
        for (c in all) {
            if (db != null && CategoryManageActivity.isHidden(db, c.id)) continue
            if (!filterDir || c.matchesDirection(directionFilter)) {
                filtered.add(c)
            }
        }
        return filtered
    }

    private fun hasValidDirectParent(
        id: String?,
        parentMap: Map<String, String>,
        validIds: Set<String>,
        deletedIds: Set<String>
    ): Boolean {
        if (id.isNullOrEmpty()) return false
        val parentId = (parentMap[id] ?: "").trim()
        return parentId.isNotEmpty() && parentId != id && validIds.contains(parentId) && !deletedIds.contains(parentId)
    }

    private fun resolveTopLevelParentId(
        id: String,
        parentMap: Map<String, String>,
        validIds: Set<String>,
        deletedIds: Set<String>
    ): String {
        if (!hasValidDirectParent(id, parentMap, validIds, deletedIds)) return ""
        val parentId = (parentMap[id] ?: "").trim()
        if (hasValidDirectParent(parentId, parentMap, validIds, deletedIds)) return ""
        return parentId
    }

    private fun loadHierarchyState(
        db: SQLiteDatabase?,
        parentMap: MutableMap<String, String>,
        deletedIds: MutableSet<String>
    ) {
        if (db == null || !hasHierarchyTable(db)) return
        db.rawQuery("SELECT category_id, parent_id, is_deleted FROM category_hierarchy", null).use { cur ->
            while (cur.moveToNext()) {
                val cid = cur.getString(0)
                if (cid.isNullOrEmpty()) continue
                val pid = (cur.getString(1) ?: "").trim()
                parentMap[cid] = pid
                if (cur.getInt(2) != 0) deletedIds.add(cid)
            }
        }
    }

    private fun collectKnownCategoryIds(db: SQLiteDatabase?): Set<String> {
        val ids = HashSet<String>()
        for (c in BUILTIN) {
            ids.add(c.id)
        }
        if (db == null) return ids
        db.rawQuery("SELECT id, kind, raw FROM categories", null).use { cur ->
            while (cur.moveToNext()) {
                val rowId = cur.getString(0)
                val kind = cur.getString(1)
                if ("bills_system_category" == kind) {
                    try {
                        ids.add(resolveSystemKey(rowId, JSONObject(cur.getString(2))))
                    } catch (_: JSONException) {
                        ids.add(rowId)
                    }
                } else if (!rowId.isNullOrEmpty()) {
                    ids.add(rowId)
                }
            }
        }
        return ids
    }

    class CategorySnapshot(
        @JvmField val categoryName: String,
        @JvmField val parentId: String,
        @JvmField val parentName: String
    )

    @JvmStatic
    fun resolveCategorySnapshot(db: SQLiteDatabase?, categoryId: String?): CategorySnapshot? {
        if (db == null || categoryId == null || categoryId.trim().isEmpty()) return null
        val cleanId = categoryId.trim()
        val lookup = byId(db)
        val cat = lookup[cleanId] ?: return null

        var parentId = ""
        var parentDisplay = ""
        if (hasHierarchyTable(db)) {
            val parentMap = HashMap<String, String>()
            val deletedIds = HashSet<String>()
            loadHierarchyState(db, parentMap, deletedIds)
            if (!deletedIds.contains(cleanId)) {
                parentId = resolveTopLevelParentId(cleanId, parentMap, lookup.keys, deletedIds)
                if (parentId.isNotEmpty()) {
                    parentDisplay = displayName(lookup, parentId)
                }
            }
        }
        return CategorySnapshot(cat.name, parentId, parentDisplay)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun applyBillCategorySnapshot(
        bill: JSONObject,
        targetCategoryId: String,
        snapshot: CategorySnapshot?
    ) {
        bill.put("category", targetCategoryId)
        if (snapshot != null && snapshot.categoryName.isNotEmpty()) {
            if (bill.has("categoryName")) {
                bill.put("categoryName", snapshot.categoryName)
            }
        } else {
            bill.remove("categoryName")
        }
        if (snapshot != null && snapshot.parentId.isNotEmpty()) {
            if (bill.has("parentCategory")) {
                bill.put("parentCategory", snapshot.parentId)
            }
            if (bill.has("parentCategoryName")) {
                if (snapshot.parentName.isNotEmpty()) {
                    bill.put("parentCategoryName", snapshot.parentName)
                } else {
                    bill.remove("parentCategoryName")
                }
            }
        } else {
            bill.remove("parentCategory")
            bill.remove("parentCategoryName")
        }
    }

    /** Returns the parent category display name (大类), or empty string if top-level/unset. */
    @JvmStatic
    fun parentName(db: SQLiteDatabase?, categoryId: String?): String {
        if (db == null || categoryId.isNullOrEmpty()) return ""
        return resolveCategorySnapshot(db, categoryId)?.parentName ?: ""
    }

    @JvmStatic
    fun byId(db: SQLiteDatabase?): Map<String, Category> {
        val map = LinkedHashMap<String, Category>()
        for (c in all(db)) {
            map[c.id] = c
        }
        return map
    }

    @JvmStatic
    fun displayName(lookup: Map<String, Category>?, codeOrName: String?): String {
        if (codeOrName.isNullOrEmpty()) return CategoryNames.display("other")
        lookup?.get(codeOrName)?.let { return it.name }
        return CategoryNames.display(codeOrName)
    }

    @JvmStatic
    fun iconResource(lookup: Map<String, Category>?, codeOrName: String?, income: Boolean): Int {
        if (lookup != null && codeOrName != null) {
            lookup[codeOrName]?.let { return ReferenceCategoryIcon.resource(it.iconKey, it.name, income) }
        }
        return ReferenceCategoryIcon.resource(codeOrName, CategoryNames.display(codeOrName), income)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun addCustomCategory(
        ledger: Ledger,
        name: String?,
        direction: String?,
        iconKey: String?
    ): String {
        return addCustomCategory(ledger, name, direction, iconKey, "")
    }

    /**
     * Atomically creates a custom category, optionally attaching it under a valid top-level parent
     * category (blocking self-cycles and multi-level chains with depth > 1).
     */
    @JvmStatic
    @Throws(JSONException::class)
    fun addCustomCategory(
        ledger: Ledger,
        name: String?,
        direction: String?,
        iconKey: String?,
        parentId: String?
    ): String {
        val trimmed = name?.trim() ?: ""
        if (trimmed.isEmpty()) throw JSONException("分类名称不能为空")
        if (trimmed.length > 20) throw JSONException("分类名称最多 20 个字")
        val normDir = normalizeDirection(direction)
        val normIcon = if (iconKey == null || iconKey.trim().isEmpty()) "custom_1" else iconKey.trim()
        val cleanParent = parentId?.trim() ?: ""

        val db = ledger.writableDatabase
        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            ensureUniqueName(db, trimmed, normDir, null)
            if (cleanParent.isNotEmpty()) {
                validateParentCandidate(db, "", cleanParent)
            }

            val sortOrder = allocateSortOrderBeforeOther(db)
            val id = "local:" + UUID.randomUUID()
            val o = JSONObject().apply {
                put("categoryId", id)
                put("content", trimmed)
                put("imageId", normIcon)
                put("transactionType", normDir)
                put("sortOrder", sortOrder)
                put("source", 1)
                put("createTime", System.currentTimeMillis())
            }

            val v = ContentValues().apply {
                put("id", id)
                put("kind", "bills_category")
                put("raw", o.toString())
            }
            db.insertOrThrow("categories", null, v)

            if (cleanParent.isNotEmpty() && !hasHierarchyTable(db)) {
                CategoryManageActivity.ensure(db)
            }
            if (hasHierarchyTable(db)) {
                val hv = ContentValues().apply {
                    put("category_id", id)
                    put("parent_id", cleanParent)
                    put("sort_order", sortOrder)
                    put("is_hidden", 0)
                    put("is_deleted", 0)
                    put("deleted_at", 0)
                }
                db.insertWithOnConflict("category_hierarchy", null, hv, SQLiteDatabase.CONFLICT_REPLACE)
                if (cleanParent.isNotEmpty()) {
                    placeAtEndOfGroup(db, id, cleanParent)
                }
            }
            if (ownTx) db.setTransactionSuccessful()
            return id
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    /**
     * Assigns `parentId` (or empty string for top-level) to `categoryId` in a
     * transaction, rejecting self-references, cycles, and chains deeper than one child level.
     */
    @JvmStatic
    @Throws(JSONException::class)
    fun setParentCategory(db: SQLiteDatabase?, categoryId: String?, parentId: String?) {
        if (db == null || db.isReadOnly) throw JSONException("数据库不可写入")
        val cleanId = categoryId?.trim() ?: ""
        if (cleanId.isEmpty()) throw JSONException("无效分类标识")
        val cleanParent = parentId?.trim() ?: ""

        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            val validIds = collectKnownCategoryIds(db)
            if (!validIds.contains(cleanId)) throw JSONException("分类不存在")
            CategoryManageActivity.ensure(db)

            val parentMap = HashMap<String, String>()
            val deletedIds = HashSet<String>()
            loadHierarchyState(db, parentMap, deletedIds)
            val currentParent = (parentMap[cleanId] ?: "").trim()

            if (cleanParent.isNotEmpty()) {
                validateParentCandidate(cleanId, cleanParent, parentMap, validIds, deletedIds)
                for ((childId, p) in parentMap) {
                    if (cleanId != childId && cleanId == p && validIds.contains(childId) && !deletedIds.contains(childId)) {
                        throw JSONException("该分类已包含子分类，不能再设为其他分类的子分类")
                    }
                }
            }

            val v = ContentValues().apply {
                put("parent_id", cleanParent)
            }
            db.update("category_hierarchy", v, "category_id=?", arrayOf(cleanId))
            if (cleanParent != currentParent) {
                placeAtEndOfGroup(db, cleanId, cleanParent)
            }
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    @Throws(JSONException::class)
    private fun validateParentCandidate(db: SQLiteDatabase, categoryId: String, parentId: String) {
        val validIds = collectKnownCategoryIds(db)
        val parentMap = HashMap<String, String>()
        val deletedIds = HashSet<String>()
        loadHierarchyState(db, parentMap, deletedIds)
        validateParentCandidate(categoryId, parentId, parentMap, validIds, deletedIds)
    }

    @Throws(JSONException::class)
    private fun validateParentCandidate(
        categoryId: String,
        parentId: String,
        parentMap: Map<String, String>,
        validIds: Set<String>,
        deletedIds: Set<String>
    ) {
        if (parentId.isEmpty()) return
        if (parentId == categoryId) {
            throw JSONException("不能将分类设为自己的子分类")
        }
        if (!validIds.contains(parentId) || deletedIds.contains(parentId)) {
            throw JSONException("目标大类不存在或已在回收站中")
        }
        if (hasValidDirectParent(parentId, parentMap, validIds, deletedIds)) {
            throw JSONException("不支持超过两级的分类层级或循环引用")
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun updateCustomCategory(
        ledger: Ledger,
        id: String?,
        name: String?,
        direction: String?,
        iconKey: String?
    ) {
        if (id == null || id.trim().isEmpty()) throw JSONException("无效分类标识")
        val db = ledger.writableDatabase
        db.rawQuery("SELECT kind FROM categories WHERE id=?", arrayOf(id)).use { cur ->
            if (!cur.moveToFirst()) throw JSONException("分类不存在")
            if ("bills_category" != cur.getString(0)) {
                throw JSONException("系统分类不支持修改")
            }
        }
        updateCategory(ledger, id, name, direction, iconKey)
    }

    /** Updates either a custom category or a system category (display name, direction, and icon). */
    @JvmStatic
    @Throws(JSONException::class)
    fun updateCategory(
        ledger: Ledger,
        id: String?,
        name: String?,
        direction: String?,
        iconKey: String?
    ) {
        if (id == null || id.trim().isEmpty()) throw JSONException("无效分类标识")
        val trimmed = name?.trim() ?: ""
        if (trimmed.isEmpty()) throw JSONException("分类名称不能为空")
        if (trimmed.length > 20) throw JSONException("分类名称最多 20 个字")
        val normDir = normalizeDirection(direction)
        if (("other" == id || "transfer" == id) && "all" != normDir) {
            throw JSONException("系统保留分类的收支类型必须保持为「通用」")
        }

        val db = ledger.writableDatabase
        ensureUniqueName(db, trimmed, normDir, id)

        val current = byId(db)[id] ?: throw JSONException("分类不存在")

        val normIcon = if (iconKey == null || iconKey.trim().isEmpty()) {
            current.iconKey.ifEmpty { id }
        } else {
            iconKey.trim()
        }

        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            if (current.custom) {
                val raw: JSONObject
                db.rawQuery("SELECT kind,raw FROM categories WHERE id=?", arrayOf(id)).use { cur ->
                    if (!cur.moveToFirst()) throw JSONException("分类不存在")
                    if ("bills_category" != cur.getString(0)) {
                        throw JSONException("系统分类不支持此操作")
                    }
                    raw = JSONObject(cur.getString(1))
                }
                raw.put("categoryId", id)
                raw.put("content", trimmed)
                raw.put("imageId", normIcon)
                raw.put("transactionType", normDir)

                val v = ContentValues().apply {
                    put("raw", raw.toString())
                }
                if (db.update("categories", v, "id=? AND kind=?", arrayOf(id, "bills_category")) != 1) {
                    throw JSONException("更新分类失败")
                }
            } else {
                if (!isBuiltin(id)) throw JSONException("分类不存在")

                var existingRowId: String? = null
                var raw: JSONObject? = null
                db.rawQuery("SELECT id, raw FROM categories WHERE kind='bills_system_category'", null).use { cur ->
                    while (cur.moveToNext()) {
                        try {
                            val candidate = JSONObject(cur.getString(1))
                            if (id == resolveSystemKey(cur.getString(0), candidate)) {
                                if (existingRowId == null || id == cur.getString(0)) {
                                    existingRowId = cur.getString(0)
                                    raw = candidate
                                }
                            }
                        } catch (_: JSONException) {
                        }
                    }
                }
                val targetRaw = raw ?: JSONObject()
                val targetRowId = existingRowId ?: id
                targetRaw.put("categoryId", targetRowId)
                targetRaw.put("systemCode", id)
                targetRaw.put("content", id)
                targetRaw.put("displayName", trimmed)
                targetRaw.put("imageId", normIcon)
                targetRaw.put("transactionType", normDir)
                targetRaw.put("sortOrder", current.sortOrder)
                targetRaw.put("userCustomized", true)

                val v = ContentValues().apply {
                    put("id", targetRowId)
                    put("kind", "bills_system_category")
                    put("raw", targetRaw.toString())
                }
                db.insertWithOnConflict("categories", null, v, SQLiteDatabase.CONFLICT_REPLACE)
            }

            syncCategoryReferences(db, ledger.appContext(), id, current.name, trimmed, current.iconKey, normIcon)
            sanitizeHierarchyLinks(db)
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    /** Restores a customized system category back to its built-in name, direction, and icon. */
    @JvmStatic
    @Throws(JSONException::class)
    fun resetSystemCategory(ledger: Ledger, id: String) {
        if (!isBuiltin(id)) throw JSONException("仅系统内置分类支持恢复默认")
        val db = ledger.writableDatabase
        val current = byId(db)[id]
        val toDelete = ArrayList<String>()
        val toCleanIds = ArrayList<String>()
        val toCleanRaw = ArrayList<String>()
        db.rawQuery("SELECT id, raw FROM categories WHERE kind='bills_system_category'", null).use { cur ->
            while (cur.moveToNext()) {
                val rowId = cur.getString(0)
                try {
                    val raw = JSONObject(cur.getString(1))
                    if (id != resolveSystemKey(rowId, raw)) continue
                    if (id == rowId) {
                        toDelete.add(rowId)
                    } else {
                        raw.remove("displayName")
                        raw.remove("userCustomized")
                        raw.remove("systemCode")
                        raw.put("imageId", id)
                        for (b in BUILTIN) {
                            if (b.id == id) {
                                raw.put("transactionType", b.direction)
                                break
                            }
                        }
                        toCleanIds.add(rowId)
                        toCleanRaw.add(raw.toString())
                    }
                } catch (_: JSONException) {
                }
            }
        }
        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            for (rowId in toDelete) {
                db.delete("categories", "id=? AND kind=?", arrayOf(rowId, "bills_system_category"))
            }
            for (i in toCleanIds.indices) {
                val v = ContentValues().apply {
                    put("raw", toCleanRaw[i])
                }
                db.update("categories", v, "id=? AND kind=?", arrayOf(toCleanIds[i], "bills_system_category"))
            }
            if (current != null) {
                syncCategoryReferences(
                    db,
                    ledger.appContext(),
                    id,
                    current.name,
                    CategoryNames.display(id),
                    current.iconKey,
                    id
                )
            }
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    /**
     * Synchronizes any bill/rule/budget references that stored a literal old display name or old
     * category icon key so every existing bill and summary reflects the updated category.
     */
    @Throws(JSONException::class)
    private fun syncCategoryReferences(
        db: SQLiteDatabase,
        ctx: Context,
        id: String,
        oldName: String?,
        newName: String?,
        oldIconKey: String?,
        newIconKey: String?
    ) {
        val legacyNames = HashSet<String>()
        if (oldName != null && oldName.trim().isNotEmpty() && oldName.trim() != id) {
            legacyNames.add(oldName.trim())
        }
        if (isBuiltin(id)) {
            val builtinDisplay = CategoryNames.display(id)
            if (builtinDisplay.isNotEmpty() && builtinDisplay != id) {
                legacyNames.add(builtinDisplay)
            }
        }
        val existingIds = byId(db).keys
        for (legacyName in legacyNames) {
            if (!existingIds.contains(legacyName) && !isBuiltin(legacyName)) {
                CategoryMigration.migrate(ctx, db, legacyName, id, "")
            }
        }

        if (oldName != null && newName != null && oldName != newName) {
            syncCachedNamesInBillTable(db, "bills", id, legacyNames, newName)
            if (hasTable(db, "recycled_bills")) {
                syncCachedNamesInBillTable(db, "recycled_bills", id, legacyNames, newName)
            }
        }

        if (oldIconKey != null && newIconKey != null && oldIconKey != newIconKey && hasTable(db, "budget_definitions")) {
            val bv = ContentValues().apply {
                put("icon_key", newIconKey)
            }
            db.update("budget_definitions", bv, "category_id=? AND icon_key=?", arrayOf(id, oldIconKey))
        }
    }

    private fun syncCachedNamesInBillTable(
        db: SQLiteDatabase,
        table: String,
        id: String,
        oldNames: Set<String>,
        newName: String
    ) {
        if (!hasTable(db, table)) return
        val ids = ArrayList<String>()
        val nextRaw = ArrayList<String>()
        db.rawQuery("SELECT id, raw FROM $table", null).use { c ->
            while (c.moveToNext()) {
                try {
                    val bill = JSONObject(c.getString(1))
                    var changed = false
                    val cat = bill.optString("category", "")
                    if (id == cat || oldNames.contains(cat)) {
                        if (id != cat) {
                            bill.put("category", id)
                            changed = true
                        }
                        if (bill.has("categoryName") && newName != bill.optString("categoryName")) {
                            bill.put("categoryName", newName)
                            changed = true
                        }
                    }
                    val parentCat = bill.optString("parentCategory", "")
                    if (oldNames.contains(parentCat)) {
                        bill.put("parentCategory", id)
                        changed = true
                    }
                    if (id == bill.optString("parentCategory") && bill.has("parentCategoryName") && newName != bill.optString("parentCategoryName")) {
                        bill.put("parentCategoryName", newName)
                        changed = true
                    }
                    if (changed) {
                        ids.add(c.getString(0))
                        nextRaw.add(bill.toString())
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

    private fun hasTable(db: SQLiteDatabase, name: String): Boolean {
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name)).use { c ->
            return c.moveToFirst()
        }
    }

    /** Repairs any cyclic, self-referential, dangling, or multi-level (> 1) parent links. */
    @JvmStatic
    fun sanitizeHierarchyLinks(db: SQLiteDatabase?) {
        if (db == null || db.isReadOnly || !hasHierarchyTable(db)) return
        val parentMap = HashMap<String, String>()
        val deletedIds = HashSet<String>()
        loadHierarchyState(db, parentMap, deletedIds)
        if (parentMap.isEmpty()) return
        val validIds = collectKnownCategoryIds(db)

        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            for ((cid, rawParent) in parentMap) {
                val resolved = resolveTopLevelParentId(cid, parentMap, validIds, deletedIds)
                if (resolved != rawParent) {
                    val v = ContentValues().apply {
                        put("parent_id", resolved)
                    }
                    db.update("category_hierarchy", v, "category_id=?", arrayOf(cid))
                }
            }
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    /** Ensures every row in category_hierarchy has a strictly unique sort_order. */
    @JvmStatic
    fun normalizeHierarchyOrder(db: SQLiteDatabase?) {
        if (db == null || db.isReadOnly || !hasHierarchyTable(db)) return
        sanitizeHierarchyLinks(db)
        val ids = ArrayList<String>()
        val orders = ArrayList<Int>()
        db.rawQuery(
            "SELECT category_id, sort_order FROM category_hierarchy ORDER BY sort_order ASC, CASE WHEN category_id='other' THEN 1 ELSE 0 END, category_id ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                ids.add(c.getString(0))
                orders.add(c.getInt(1))
            }
        }
        if (ids.isEmpty()) return

        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            var prev = Int.MIN_VALUE
            for (i in ids.indices) {
                var order = orders[i]
                if (order <= prev) {
                    order = prev + 1
                    val v = ContentValues().apply {
                        put("sort_order", order)
                    }
                    db.update("category_hierarchy", v, "category_id=?", arrayOf(ids[i]))
                }
                prev = order
            }
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    /**
     * Places a category at the end of its sibling group, so moving it to another parent (or adding
     * it as a child) never inherits an old sort slot that would drop it into the middle of the group.
     */
    @JvmStatic
    fun placeAtEndOfGroup(db: SQLiteDatabase?, categoryId: String?, parentId: String?) {
        if (db == null || db.isReadOnly || categoryId.isNullOrEmpty()) return
        CategoryManageActivity.ensure(db)
        var target = parentId?.trim() ?: ""
        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            if (target.isNotEmpty()) {
                val parentMap = HashMap<String, String>()
                val deletedIds = HashSet<String>()
                loadHierarchyState(db, parentMap, deletedIds)
                val validIds = collectKnownCategoryIds(db)
                if (target == categoryId ||
                    !validIds.contains(target) ||
                    deletedIds.contains(target) ||
                    hasValidDirectParent(target, parentMap, validIds, deletedIds)
                ) {
                    val reset = ContentValues().apply {
                        put("parent_id", "")
                    }
                    db.update("category_hierarchy", reset, "category_id=?", arrayOf(categoryId))
                    target = ""
                } else {
                    val promote = ContentValues().apply {
                        put("parent_id", "")
                    }
                    db.update("category_hierarchy", promote, "parent_id=?", arrayOf(categoryId))
                }
            }

            var next = 1
            if (target.isEmpty()) {
                db.rawQuery(
                    "SELECT COALESCE(MAX(sort_order), 0) FROM category_hierarchy WHERE parent_id='' AND category_id NOT IN ('transfer', 'other') AND category_id<>? AND sort_order<899",
                    arrayOf(categoryId)
                ).use { c ->
                    if (c.moveToFirst()) next = c.getInt(0) + 1
                }
            } else {
                db.rawQuery(
                    "SELECT COALESCE(MAX(sort_order), 0) FROM category_hierarchy WHERE parent_id=? AND category_id<>?",
                    arrayOf(target, categoryId)
                ).use { c ->
                    if (c.moveToFirst()) next = c.getInt(0) + 1
                }
            }
            val v = ContentValues().apply {
                put("sort_order", next)
            }
            db.update("category_hierarchy", v, "category_id=?", arrayOf(categoryId))
            syncCategoryJsonSortOrder(db, categoryId, next)
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    /** Reorders a sibling list in category_hierarchy by reassigning their sorted order slots. */
    @JvmStatic
    fun reorderSiblings(db: SQLiteDatabase?, orderedIds: List<String>?) {
        if (db == null || db.isReadOnly || orderedIds == null || orderedIds.size < 2) return
        CategoryManageActivity.ensure(db)
        normalizeHierarchyOrder(db)

        val currentOrders = HashMap<String, Int>()
        db.rawQuery("SELECT category_id, sort_order FROM category_hierarchy", null).use { c ->
            while (c.moveToNext()) {
                currentOrders[c.getString(0)] = c.getInt(1)
            }
        }

        val slots = ArrayList<Int>(orderedIds.size)
        for (i in orderedIds.indices) {
            val existing = currentOrders[orderedIds[i]]
            slots.add(existing ?: (i + 1))
        }
        slots.sort()
        for (i in 1 until slots.size) {
            if (slots[i] <= slots[i - 1]) {
                slots[i] = slots[i - 1] + 1
            }
        }

        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            for (i in orderedIds.indices) {
                val cid = orderedIds[i]
                val newOrder = slots[i]
                val hv = ContentValues().apply {
                    put("sort_order", newOrder)
                }
                db.update("category_hierarchy", hv, "category_id=?", arrayOf(cid))
                syncCategoryJsonSortOrder(db, cid, newOrder)
            }
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    private fun syncCategoryJsonSortOrder(db: SQLiteDatabase, id: String, sortOrder: Int) {
        db.rawQuery("SELECT kind, raw FROM categories WHERE id=?", arrayOf(id)).use { c ->
            if (!c.moveToFirst()) return
            val kind = c.getString(0)
            if ("bills_category" != kind) return
            try {
                val raw = JSONObject(c.getString(1))
                raw.put("sortOrder", sortOrder)
                val cv = ContentValues().apply {
                    put("raw", raw.toString())
                }
                db.update("categories", cv, "id=? AND kind=?", arrayOf(id, kind))
            } catch (_: JSONException) {
            }
        }
    }

    private fun allocateSortOrderBeforeOther(db: SQLiteDatabase): Int {
        var max = 0
        if (hasHierarchyTable(db)) {
            db.rawQuery(
                "SELECT COALESCE(MAX(sort_order), 0) FROM category_hierarchy WHERE category_id NOT IN ('transfer', 'other') AND sort_order < 900",
                null
            ).use { c ->
                if (c.moveToFirst()) max = c.getInt(0)
            }
        }
        for (cat in all(db)) {
            if ("transfer" != cat.id && "other" != cat.id && cat.sortOrder < 900) {
                max = maxOf(max, cat.sortOrder)
            }
        }
        var candidate = max + 1
        if (hasHierarchyTable(db) && candidate >= 900) {
            var maxAll = 0
            db.rawQuery(
                "SELECT COALESCE(MAX(sort_order), 0) FROM category_hierarchy WHERE category_id <> 'other'",
                null
            ).use { c ->
                if (c.moveToFirst()) maxAll = c.getInt(0)
            }
            candidate = maxAll + 1
            db.rawQuery("SELECT sort_order FROM category_hierarchy WHERE category_id='other'", null).use { c ->
                if (c.moveToFirst() && c.getInt(0) <= candidate) {
                    val v = ContentValues().apply {
                        put("sort_order", candidate + 100)
                    }
                    db.update("category_hierarchy", v, "category_id='other'", null)
                }
            }
        }
        return candidate
    }

    @JvmStatic
    fun countBillsUsingCategory(db: SQLiteDatabase, id: String?): Int {
        return CategoryMigration.inspect(null, db, id).bills
    }

    @JvmStatic
    fun inspectReferences(context: Context?, db: SQLiteDatabase, categoryId: String?): CategoryMigration.Impact {
        return CategoryMigration.inspect(context, db, categoryId)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun migrateCategory(
        context: Context?,
        ledger: Ledger,
        fromId: String?,
        toId: String?
    ): CategoryMigration.Result {
        val db = ledger.writableDatabase
        val ctx = context ?: ledger.appContext()
        return CategoryMigration.migrate(ctx, db, fromId, toId, "")
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun deleteCustomCategory(ledger: Ledger, id: String?) {
        deleteCustomCategory(ledger.appContext(), ledger, id, "other")
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun deleteCustomCategory(
        context: Context?,
        ledger: Ledger,
        id: String?,
        targetCategoryId: String?
    ) {
        if (id == null || id.trim().isEmpty()) throw JSONException("无效分类标识")
        val target = if (targetCategoryId == null || targetCategoryId.trim().isEmpty()) "other" else targetCategoryId.trim()
        if (id == target) throw JSONException("迁移目标分类不能与待删除分类相同")

        val db = ledger.writableDatabase
        val ctx = context ?: ledger.appContext()
        db.beginTransaction()
        try {
            val deleted = db.delete("categories", "id=? AND kind=?", arrayOf(id, "bills_category"))
            if (deleted != 1) throw JSONException("只能删除自定义分类")

            CategoryMigration.migrate(null, db, id, target, "")

            if (hasHierarchyTable(db)) {
                val promote = ContentValues().apply {
                    put("parent_id", "")
                }
                db.update("category_hierarchy", promote, "parent_id=?", arrayOf(id))
                db.delete("category_hierarchy", "category_id=?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        CategoryMigration.migratePreferences(ctx, id, target, "")
    }

    @Throws(JSONException::class)
    private fun normalizeDirection(direction: String?): String {
        if ("expenses" == direction || "income" == direction || "all" == direction) {
            return direction
        }
        if (direction == null || direction.trim().isEmpty()) return "expenses"
        throw JSONException("未知收支类型")
    }

    @Throws(JSONException::class)
    private fun ensureUniqueName(
        db: SQLiteDatabase,
        trimmed: String,
        normDir: String,
        excludingId: String?
    ) {
        for (existing in all(db)) {
            if (excludingId != null && excludingId == existing.id) continue
            if (existing.name.equals(trimmed, ignoreCase = true) &&
                ("all" == normDir || existing.matchesDirection(normDir))
            ) {
                throw JSONException("已存在同名分类：$trimmed")
            }
        }
    }
}
