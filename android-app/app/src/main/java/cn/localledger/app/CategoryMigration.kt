package cn.localledger.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Inspects and atomically migrates category references across bills, recycled bills, candidates,
 * auto-capture drafts, rules, recurring tasks, budgets, quick entries, templates, and settings.
 */
object CategoryMigration {

    class Impact {
        @JvmField var bills: Int = 0
        @JvmField var expenseBills: Int = 0
        @JvmField var incomeBills: Int = 0
        @JvmField var recycledBills: Int = 0
        @JvmField var candidates: Int = 0
        @JvmField var autoDrafts: Int = 0
        @JvmField var categoryRules: Int = 0
        @JvmField var recurringTasks: Int = 0
        @JvmField var recurringBills: Int = 0
        @JvmField var budgets: Int = 0
        @JvmField var quickEntries: Int = 0
        @JvmField var manualTemplates: Int = 0
        @JvmField var autoDefaults: Int = 0
        @JvmField var importMappings: Int = 0
        @JvmField var reimburseCategories: Int = 0
        @JvmField var installmentPlans: Int = 0
        @JvmField var preBills: Int = 0

        fun totalCount(): Int =
            bills +
                recycledBills +
                candidates +
                autoDrafts +
                categoryRules +
                recurringTasks +
                recurringBills +
                budgets +
                quickEntries +
                manualTemplates +
                autoDefaults +
                importMappings +
                reimburseCategories +
                installmentPlans +
                preBills

        fun countForDirection(direction: String?): Int {
            if (direction == "expenses") {
                return expenseBills +
                    candidates +
                    autoDrafts +
                    categoryRules +
                    recurringTasks +
                    recurringBills +
                    budgets +
                    quickEntries +
                    manualTemplates +
                    autoDefaults +
                    reimburseCategories +
                    installmentPlans +
                    preBills
            }
            if (direction == "income") {
                return incomeBills +
                    candidates +
                    autoDrafts +
                    categoryRules +
                    recurringTasks +
                    recurringBills +
                    budgets +
                    quickEntries +
                    manualTemplates +
                    autoDefaults +
                    preBills
            }
            return totalCount()
        }

        fun describe(): String {
            val parts = ArrayList<String>()
            if (bills > 0) parts.add("$bills 笔账单")
            if (recycledBills > 0) parts.add("$recycledBills 笔回收站账单")
            if (budgets > 0) parts.add("$budgets 项预算")
            if (recurringTasks + recurringBills > 0) {
                parts.add("${recurringTasks + recurringBills} 项周期任务")
            }
            if (installmentPlans > 0) parts.add("$installmentPlans 项信用分期计划")
            if (preBills > 0) parts.add("$preBills 项应收应付")
            if (categoryRules > 0) parts.add("$categoryRules 条商户规则")
            if (candidates + autoDrafts > 0) parts.add("${candidates + autoDrafts} 条待确认记录")
            val prefsCount =
                quickEntries + manualTemplates + autoDefaults + importMappings + reimburseCategories
            if (prefsCount > 0) parts.add("$prefsCount 项快捷/默认配置")
            return if (parts.isEmpty()) "暂无关联账单或配置" else parts.joinToString("、")
        }
    }

    class Result internal constructor(
        @JvmField val bills: Int,
        @JvmField val recycledBills: Int,
        @JvmField val rulesAndPending: Int,
        @JvmField val budgetsAndRecurring: Int,
        @JvmField val preferences: Int,
        @JvmField val installmentPlans: Int,
        @JvmField val preBills: Int
    ) {
        fun total(): Int =
            bills +
                recycledBills +
                rulesAndPending +
                budgetsAndRecurring +
                preferences +
                installmentPlans +
                preBills
    }

    @JvmStatic
    @JvmOverloads
    fun inspect(
        context: Context?,
        db: SQLiteDatabase?,
        categoryId: String?,
        onlyDirection: String? = ""
    ): Impact {
        val impact = Impact()
        if (db == null || categoryId == null || categoryId.trim().isEmpty()) return impact
        val id = categoryId.trim()
        val dirFilter = normalizeDirFilter(onlyDirection)

        if (tableExists(db, "bills")) {
            db.rawQuery("SELECT raw FROM bills", null).use { c ->
                while (c.moveToNext()) {
                    try {
                        val bill = JSONObject(c.getString(0))
                        if (id == bill.optString("category")) {
                            val txType = bill.optString("transactionType")
                            if (dirFilter.isNotEmpty() && dirFilter != txType) continue
                            impact.bills++
                            if (txType == "income") impact.incomeBills++
                            else if (txType == "expenses") impact.expenseBills++
                        }
                    } catch (_: JSONException) {
                    }
                }
            }
        }

        if (tableExists(db, "recycled_bills")) {
            db.rawQuery("SELECT raw FROM recycled_bills", null).use { c ->
                while (c.moveToNext()) {
                    try {
                        val bill = JSONObject(c.getString(0))
                        if (id == bill.optString("category")) {
                            val txType = bill.optString("transactionType")
                            if (dirFilter.isNotEmpty() && dirFilter != txType) continue
                            impact.recycledBills++
                        }
                    } catch (_: JSONException) {
                    }
                }
            }
        }

        impact.candidates = countByCategoryColumn(db, "candidates", "category", id, "direction", dirFilter)
        impact.autoDrafts = countByCategoryColumn(
            db, "auto_drafts", "suggested_category", id, "direction", dirFilter
        )
        impact.categoryRules = countByCategoryColumn(
            db, "category_rules", "category", id, "direction", dirFilter
        )
        impact.recurringTasks = countByCategoryColumn(
            db, "recurring_tasks", "category", id, "direction", dirFilter
        )
        impact.recurringBills = countByCategoryColumn(
            db, "recurring_bills", "category", id, "direction", dirFilter
        )

        if (tableExists(db, "budget_definitions")) {
            db.rawQuery("SELECT kind, category_id FROM budget_definitions", null).use { c ->
                while (c.moveToNext()) {
                    val kind = c.getString(0)
                    if (dirFilter.isNotEmpty() && dirFilter != kind) continue
                    if (BudgetStore.splitTokens(c.getString(1)).contains(id)) {
                        impact.budgets++
                    }
                }
            }
        }

        impact.installmentPlans = countInstallmentPlans(db, id, dirFilter)
        impact.preBills = countPreBills(db, id, dirFilter)

        if (context != null) {
            inspectPreferences(context, id, dirFilter, impact)
        }
        return impact
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun migrate(
        context: Context?,
        db: SQLiteDatabase?,
        fromId: String?,
        toId: String?,
        onlyDirection: String?
    ): Result {
        if (db == null) throw JSONException("数据库不可用")
        val src = fromId?.trim() ?: ""
        val dst = toId?.trim() ?: ""
        if (src.isEmpty() || dst.isEmpty()) throw JSONException("原分类与目标分类不能为空")
        if (src == dst) throw JSONException("目标分类不能与原分类相同")
        val dirFilter = normalizeDirFilter(onlyDirection)

        val migratedBills: Int
        var migratedRecycled = 0
        var migratedRulesPending = 0
        var migratedBudgetsRecurring = 0
        val migratedInstallments: Int
        val migratedPreBills: Int

        val dstSnapshot = CategoryStore.resolveCategorySnapshot(db, dst)

        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            migratedBills = migrateBillTable(db, "bills", src, dst, dirFilter, dstSnapshot)
            if (tableExists(db, "recycled_bills")) {
                migratedRecycled = migrateBillTable(
                    db, "recycled_bills", src, dst, dirFilter, dstSnapshot
                )
            }

            migratedRulesPending += updateCategoryColumn(
                db, "candidates", "category", src, dst, "direction", dirFilter
            )
            migratedRulesPending += updateCategoryColumn(
                db, "auto_drafts", "suggested_category", src, dst, "direction", dirFilter
            )
            migratedRulesPending += updateCategoryColumn(
                db, "category_rules", "category", src, dst, "direction", dirFilter
            )

            migratedBudgetsRecurring += updateCategoryColumn(
                db, "recurring_tasks", "category", src, dst, "direction", dirFilter
            )
            migratedBudgetsRecurring += updateCategoryColumn(
                db, "recurring_bills", "category", src, dst, "direction", dirFilter
            )

            if (tableExists(db, "budget_definitions")) {
                val budgetIds = ArrayList<String>()
                val nextCats = ArrayList<String>()
                db.rawQuery("SELECT id, kind, category_id FROM budget_definitions", null).use { c ->
                    while (c.moveToNext()) {
                        val kind = c.getString(1)
                        if (dirFilter.isNotEmpty() && dirFilter != kind) continue
                        val tokens = BudgetStore.splitTokens(c.getString(2))
                        if (tokens.contains(src)) {
                            val replaced = LinkedHashSet<String>(tokens.size)
                            for (token in tokens) {
                                replaced.add(if (src == token) dst else token)
                            }
                            budgetIds.add(c.getString(0))
                            nextCats.add(BudgetStore.joinTokens(ArrayList(replaced)))
                        }
                    }
                }
                for (i in budgetIds.indices) {
                    val bv = ContentValues()
                    bv.put("category_id", nextCats[i])
                    migratedBudgetsRecurring += db.update(
                        "budget_definitions", bv, "id=?", arrayOf(budgetIds[i])
                    )
                }
            }

            migratedInstallments = migrateInstallmentPlans(db, src, dst, dirFilter)
            migratedPreBills = migratePreBills(db, src, dst, dirFilter)

            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }

        val migratedPrefs = if (context != null) migratePreferences(context, src, dst, dirFilter) else 0
        return Result(
            migratedBills,
            migratedRecycled,
            migratedRulesPending,
            migratedBudgetsRecurring,
            migratedPrefs,
            migratedInstallments,
            migratedPreBills
        )
    }

    /**
     * Rewrites the principal/fee category stored in credit installment plan definitions, so plans
     * created before a category was renamed, deleted, or merged keep posting to a valid category.
     */
    private fun migrateInstallmentPlans(
        db: SQLiteDatabase,
        src: String,
        dst: String,
        dirFilter: String
    ): Int {
        if (!tableExists(db, "credit_installment_plans")) return 0
        // Installment principal and fees are expense records; income-only migrations leave them alone.
        if (dirFilter == "income") return 0

        val ids = ArrayList<String>()
        val nextDefinitions = ArrayList<String>()
        db.rawQuery("SELECT id, definition FROM credit_installment_plans", null).use { c ->
            while (c.moveToNext()) {
                try {
                    val def = JSONObject(c.getString(1))
                    var changed = false
                    if (src == def.optString("category")) {
                        def.put("category", dst)
                        changed = true
                    }
                    if (src == def.optString("feeCategory")) {
                        def.put("feeCategory", dst)
                        changed = true
                    }
                    if (changed) {
                        ids.add(c.getString(0))
                        nextDefinitions.add(def.toString())
                    }
                } catch (_: JSONException) {
                }
            }
        }
        var count = 0
        for (i in ids.indices) {
            val v = ContentValues()
            v.put("definition", nextDefinitions[i])
            count += db.update("credit_installment_plans", v, "id=?", arrayOf(ids[i]))
        }
        return count
    }

    private fun countInstallmentPlans(db: SQLiteDatabase, id: String, dirFilter: String): Int {
        if (!tableExists(db, "credit_installment_plans")) return 0
        if (dirFilter == "income") return 0
        var count = 0
        db.rawQuery("SELECT definition FROM credit_installment_plans", null).use { c ->
            while (c.moveToNext()) {
                try {
                    val def = JSONObject(c.getString(0))
                    if (id == def.optString("category") || id == def.optString("feeCategory")) {
                        count++
                    }
                } catch (_: JSONException) {
                }
            }
        }
        return count
    }

    private fun migratePreBills(
        db: SQLiteDatabase,
        src: String,
        dst: String,
        dirFilter: String
    ): Int {
        if (!tableExists(db, "pre_bills")) return 0
        val ids = ArrayList<String>()
        val nextRaw = ArrayList<String>()
        db.rawQuery("SELECT id, kind, raw FROM pre_bills", null).use { c ->
            while (c.moveToNext()) {
                val kind = c.getString(1)
                if (dirFilter.isNotEmpty() && dirFilter != kind) continue
                try {
                    val raw = JSONObject(c.getString(2))
                    if (src == raw.optString("category")) {
                        raw.put("category", dst)
                        ids.add(c.getString(0))
                        nextRaw.add(raw.toString())
                    }
                } catch (_: JSONException) {
                }
            }
        }
        var count = 0
        for (i in ids.indices) {
            val v = ContentValues()
            v.put("raw", nextRaw[i])
            count += db.update("pre_bills", v, "id=?", arrayOf(ids[i]))
        }
        return count
    }

    private fun countPreBills(db: SQLiteDatabase, id: String, dirFilter: String): Int {
        if (!tableExists(db, "pre_bills")) return 0
        var count = 0
        db.rawQuery("SELECT kind, raw FROM pre_bills", null).use { c ->
            while (c.moveToNext()) {
                val kind = c.getString(0)
                if (dirFilter.isNotEmpty() && dirFilter != kind) continue
                try {
                    val raw = JSONObject(c.getString(1))
                    if (id == raw.optString("category")) count++
                } catch (_: JSONException) {
                }
            }
        }
        return count
    }

    @Throws(JSONException::class)
    private fun migrateBillTable(
        db: SQLiteDatabase,
        table: String,
        src: String,
        dst: String,
        dirFilter: String,
        dstSnapshot: CategoryStore.CategorySnapshot?
    ): Int {
        val ids = ArrayList<String>()
        val updatedRaw = ArrayList<String>()
        db.rawQuery("SELECT id, raw FROM $table", null).use { c ->
            while (c.moveToNext()) {
                val bill = JSONObject(c.getString(1))
                val txType = bill.optString("transactionType")
                if (dirFilter.isNotEmpty() && dirFilter != txType) continue
                var changed = false
                if (src == bill.optString("category")) {
                    CategoryStore.applyBillCategorySnapshot(bill, dst, dstSnapshot)
                    changed = true
                } else if (dirFilter.isEmpty() && src == bill.optString("parentCategory")) {
                    bill.put("parentCategory", dst)
                    if (bill.has("parentCategoryName")) {
                        if (dstSnapshot != null && dstSnapshot.categoryName.isNotEmpty()) {
                            bill.put("parentCategoryName", dstSnapshot.categoryName)
                        } else {
                            bill.remove("parentCategoryName")
                        }
                    }
                    changed = true
                }
                if (changed) {
                    ids.add(c.getString(0))
                    updatedRaw.add(bill.toString())
                }
            }
        }
        var count = 0
        for (i in ids.indices) {
            val v = ContentValues()
            v.put("raw", updatedRaw[i])
            count += db.update(table, v, "id=?", arrayOf(ids[i]))
        }
        return count
    }

    private fun countByCategoryColumn(
        db: SQLiteDatabase,
        table: String,
        col: String,
        id: String,
        dirCol: String,
        dirFilter: String
    ): Int {
        if (!tableExists(db, table)) return 0
        val sql = if (dirFilter.isEmpty()) {
            "SELECT COUNT(*) FROM $table WHERE $col=?"
        } else {
            "SELECT COUNT(*) FROM $table WHERE $col=? AND $dirCol=?"
        }
        val args = if (dirFilter.isEmpty()) arrayOf(id) else arrayOf(id, dirFilter)
        db.rawQuery(sql, args).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    private fun updateCategoryColumn(
        db: SQLiteDatabase,
        table: String,
        col: String,
        src: String,
        dst: String,
        dirCol: String,
        dirFilter: String
    ): Int {
        if (!tableExists(db, table)) return 0
        val v = ContentValues()
        v.put(col, dst)
        return if (dirFilter.isEmpty()) {
            db.update(table, v, "$col=?", arrayOf(src))
        } else {
            db.update(table, v, "$col=? AND $dirCol=?", arrayOf(src, dirFilter))
        }
    }

    private fun inspectPreferences(
        context: Context,
        id: String,
        dirFilter: String,
        impact: Impact
    ) {
        val app = context.applicationContext

        val quick = app.getSharedPreferences(QuickEntryActivity.PREFS_NAME, Context.MODE_PRIVATE)
        try {
            val arr = JSONArray(quick.getString("items", "[]"))
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (dirFilter.isNotEmpty() && dirFilter != item.optString("direction")) continue
                if (id == item.optString("categoryId")) impact.quickEntries++
            }
        } catch (_: JSONException) {
        }

        val templates = app.getSharedPreferences("manual_templates", Context.MODE_PRIVATE)
        for (entry in templates.all.entries) {
            val value = entry.value as? String ?: continue
            try {
                val t = JSONObject(value)
                val dir = t.optInt("direction", -1)
                if (!matchesTemplateDirection(dir, dirFilter)) continue
                if (id == t.optString("category")) impact.manualTemplates++
            } catch (_: JSONException) {
            }
        }

        val autoDefaults = app.getSharedPreferences("auto_default_types", Context.MODE_PRIVATE)
        for (entry in autoDefaults.all.entries) {
            val value = entry.value as? String ?: continue
            if (!matchesAutoDefaultDirection(entry.key, dirFilter)) continue
            if (id == value.trim()) impact.autoDefaults++
        }

        if (dirFilter.isEmpty()) {
            val imports = app.getSharedPreferences(BillImportMapper.PREFS_NAME, Context.MODE_PRIVATE)
            try {
                val map = JSONObject(imports.getString("category_mappings", "{}") ?: "{}")
                val keys = map.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (id == map.optString(k)) impact.importMappings++
                }
            } catch (_: JSONException) {
            }
        }

        if (dirFilter.isEmpty() || dirFilter == "expenses") {
            if (ReimbursementSettings.getAutoMarkCategoryIds(app).contains(id)) {
                impact.reimburseCategories++
            }
        }
    }

    @JvmStatic
    fun migratePreferences(
        context: Context,
        src: String,
        dst: String,
        dirFilter: String
    ): Int {
        val app = context.applicationContext
        var total = 0

        val quick = app.getSharedPreferences(QuickEntryActivity.PREFS_NAME, Context.MODE_PRIVATE)
        try {
            val arr = JSONArray(quick.getString("items", "[]"))
            var changed = false
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (dirFilter.isNotEmpty() && dirFilter != item.optString("direction")) continue
                if (src == item.optString("categoryId")) {
                    item.put("categoryId", dst)
                    changed = true
                    total++
                }
            }
            if (changed) {
                quick.edit().putString("items", arr.toString()).commit()
            }
        } catch (_: JSONException) {
        }

        val templates = app.getSharedPreferences("manual_templates", Context.MODE_PRIVATE)
        val tplEditor = templates.edit()
        var tplChanged = false
        for (entry in templates.all.entries) {
            val value = entry.value as? String ?: continue
            try {
                val t = JSONObject(value)
                val dir = t.optInt("direction", -1)
                if (!matchesTemplateDirection(dir, dirFilter)) continue
                if (src == t.optString("category")) {
                    t.put("category", dst)
                    tplEditor.putString(entry.key, t.toString())
                    tplChanged = true
                    total++
                }
            } catch (_: JSONException) {
            }
        }
        if (tplChanged) tplEditor.commit()

        val autoDefaults = app.getSharedPreferences("auto_default_types", Context.MODE_PRIVATE)
        val autoEditor = autoDefaults.edit()
        var autoChanged = false
        for (entry in autoDefaults.all.entries) {
            val value = entry.value as? String ?: continue
            if (!matchesAutoDefaultDirection(entry.key, dirFilter)) continue
            if (src == value.trim()) {
                autoEditor.putString(entry.key, dst)
                autoChanged = true
                total++
            }
        }
        if (autoChanged) autoEditor.commit()

        if (dirFilter.isEmpty()) {
            val imports = app.getSharedPreferences(BillImportMapper.PREFS_NAME, Context.MODE_PRIVATE)
            try {
                val map = JSONObject(imports.getString("category_mappings", "{}") ?: "{}")
                var mapChanged = false
                val keys = map.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (src == map.optString(k)) {
                        map.put(k, dst)
                        mapChanged = true
                        total++
                    }
                }
                if (mapChanged) {
                    imports.edit().putString("category_mappings", map.toString()).commit()
                }
            } catch (_: JSONException) {
            }
        }

        if (dirFilter.isEmpty() || dirFilter == "expenses") {
            val reimb = app.getSharedPreferences(ReimbursementSettings.PREFS, Context.MODE_PRIVATE)
            val current = ReimbursementSettings.getAutoMarkCategoryIds(app)
            if (current.contains(src)) {
                val next = LinkedHashSet<String>()
                for (item in current) {
                    next.add(if (src == item) dst else item)
                }
                val arr = JSONArray()
                for (item in next) arr.put(item)
                reimb.edit()
                    .putString(ReimbursementSettings.KEY_AUTO_MARK_CATEGORY_IDS, arr.toString())
                    .commit()
                total++
            }
        }

        return total
    }

    private fun matchesAutoDefaultDirection(key: String, dirFilter: String): Boolean {
        if (dirFilter.isEmpty()) return true
        return key.endsWith("_$dirFilter") || key.endsWith(":$dirFilter")
    }

    private fun matchesTemplateDirection(dir: Int, dirFilter: String): Boolean {
        if (dirFilter.isEmpty()) return dir == 0 || dir == 1
        if (dirFilter == "expenses") return dir == 0
        if (dirFilter == "income") return dir == 1
        return false
    }

    private fun normalizeDirFilter(dir: String?): String =
        if (dir == "expenses" || dir == "income") dir else ""

    private fun tableExists(db: SQLiteDatabase, name: String): Boolean {
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(name)
        ).use { c ->
            return c.moveToFirst()
        }
    }
}
