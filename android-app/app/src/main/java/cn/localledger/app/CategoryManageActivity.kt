package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.ImageViewCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Two-level category hierarchy management (大类 -> 小类) and custom category recycle bin. */
class CategoryManageActivity : Activity() {

    private class HierarchyNode(
        val category: CategoryStore.Category,
        parentId: String?,
        val sortOrder: Int,
        val hidden: Boolean,
        val deleted: Boolean,
        val deletedAt: Long
    ) {
        val parentId: String = parentId ?: ""
    }

    private var ui: SettingsUi? = null
    private var ledger: Ledger? = null
    private var currentTab = TAB_EXPENSES
    private lateinit var tabBar: LinearLayout
    private lateinit var listContainer: LinearLayout
    private lateinit var addButton: ImageButton

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            val restored = savedInstanceState.getInt(STATE_TAB, TAB_EXPENSES)
            if (restored in TAB_EXPENSES..TAB_TRASH) {
                currentTab = restored
            }
        }
        ledger = Ledger(this)
        val sUi = SettingsUi.create(this)
        ui = sUi

        val root = sUi.applyWindow()

        val bar = sUi.toolbar("分类管理") { finish() }
        addButton = ImageButton(this)
        addButton.setImageResource(R.drawable.reference_ic_action_add)
        addButton.imageTintList = ColorStateList.valueOf(sUi.text)
        addButton.setBackgroundColor(Color.TRANSPARENT)
        addButton.scaleType = ImageView.ScaleType.CENTER
        addButton.contentDescription = "添加分类"
        addButton.setOnClickListener { openAddCategoryScreen("") }
        bar.addView(addButton, LinearLayout.LayoutParams(sUi.dp(48f), sUi.dp(56f)))
        root.addView(bar)

        tabBar = sUi.row()
        sUi.pad(tabBar, 12, 6, 12, 8)
        root.addView(tabBar, LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(this)
        listContainer = sUi.col()
        sUi.pad(listContainer, 12, 4, 12, 24)
        scroll.addView(listContainer, LinearLayout.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        renderTabs()
        reload()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        reload()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_TAB, currentTab)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        ledger?.close()
        super.onDestroy()
    }

    private fun renderTabs() {
        val sUi = ui!!
        tabBar.removeAllViews()
        val titles = arrayOf("支出分类", "收入分类", "分类回收站")
        for (i in titles.indices) {
            val tabIndex = i
            val active = currentTab == tabIndex
            val tab = sUi.label(titles[i], 13, if (active) sUi.accent else sUi.text, active)
            tab.gravity = Gravity.CENTER
            sUi.pad(tab, 8, 0, 8, 0)
            val bg = sUi.shape(if (active) sUi.accentSoft else sUi.surface, 8f)
            if (!active) {
                bg.setStroke(sUi.dp(1f), BudgetUiKit.outlineVariantColor(sUi))
            }
            tab.background = bg
            tab.setOnClickListener {
                if (currentTab != tabIndex) {
                    currentTab = tabIndex
                    renderTabs()
                    reload()
                }
            }
            val lp = LinearLayout.LayoutParams(0, sUi.dp(32f), 1f)
            if (i > 0) lp.leftMargin = sUi.dp(8f)
            tabBar.addView(tab, lp)
        }
        addButton.visibility = if (currentTab == TAB_TRASH) View.GONE else View.VISIBLE
    }

    private fun reload() {
        listContainer.removeAllViews()
        val db = ledger!!.writableDatabase
        ensure(db)

        val nodes = loadNodes(db)
        if (currentTab == TAB_TRASH) {
            renderTrash(db, nodes)
        } else {
            val dir = if (currentTab == TAB_INCOME) "income" else "expenses"
            renderHierarchy(db, nodes, dir)
        }
    }

    private fun loadNodes(db: SQLiteDatabase): List<HierarchyNode> {
        val byId = CategoryStore.byId(db)
        val list = ArrayList<HierarchyNode>()
        db.rawQuery(
            "SELECT category_id, parent_id, sort_order, is_hidden, is_deleted, deleted_at " +
                "FROM category_hierarchy ORDER BY sort_order ASC, category_id ASC",
            null
        ).use { cur ->
            while (cur.moveToNext()) {
                val id = cur.getString(0)
                val cat = byId[id] ?: continue
                list.add(
                    HierarchyNode(
                        cat,
                        cur.getString(1),
                        cur.getInt(2),
                        cur.getInt(3) != 0,
                        cur.getInt(4) != 0,
                        cur.getLong(5)
                    )
                )
            }
        }
        return list
    }

    private fun renderHierarchy(db: SQLiteDatabase, allNodes: List<HierarchyNode>, dir: String) {
        val sUi = ui!!
        val active = ArrayList<HierarchyNode>()
        val activeById = LinkedHashMap<String, HierarchyNode>()
        for (n in allNodes) {
            if (!n.deleted && n.category.matchesDirection(dir)) {
                active.add(n)
                activeById[n.category.id] = n
            }
        }

        val parents = ArrayList<HierarchyNode>()
        val childrenMap = LinkedHashMap<String, MutableList<HierarchyNode>>()
        for (n in active) {
            if (n.parentId.isEmpty() || !activeById.containsKey(n.parentId)) {
                parents.add(n)
            } else {
                childrenMap.getOrPut(n.parentId) { ArrayList() }.add(n)
            }
        }

        if (parents.isEmpty()) {
            val empty = sUi.label("暂无分类，点击右上角 + 添加。", 14, sUi.muted, false)
            empty.gravity = Gravity.CENTER
            sUi.pad(empty, 16, 32, 16, 32)
            listContainer.addView(empty)
            return
        }

        val tip = sUi.label("点击分类可编辑、改所属大类、隐藏或移入回收站；点击 ↑ ↓ 调整同级顺序", 12, sUi.muted, false)
        sUi.pad(tip, 4, 4, 4, 10)
        listContainer.addView(tip)

        val isIncome = "income" == dir
        for (pIdx in parents.indices) {
            val parent = parents[pIdx]
            val children = childrenMap[parent.category.id] ?: emptyList()

            val parentMode = if (children.isEmpty()) 3 else 0
            listContainer.addView(
                buildCategoryRow(db, parent, false, pIdx, parents, children.size, isIncome, parentMode)
            )

            for (cIdx in children.indices) {
                val child = children[cIdx]
                val childMode = if (cIdx == children.size - 1) 2 else 1
                sUi.gap(listContainer, 2)
                listContainer.addView(
                    buildCategoryRow(db, child, true, cIdx, children, 0, isIncome, childMode)
                )
            }
            sUi.gap(listContainer, 10)
        }
    }

    private fun buildCategoryRow(
        db: SQLiteDatabase,
        node: HierarchyNode,
        isChild: Boolean,
        index: Int,
        siblings: List<HierarchyNode>,
        childCount: Int,
        isIncome: Boolean,
        mode: Int
    ): View {
        val sUi = ui!!
        val row = sUi.row()
        sUi.pad(row, if (isChild) 28 else 14, 12, 10, 12)
        row.background = sUi.segmentedShape(sUi.surface, mode)

        if (isChild) {
            val treeMark = sUi.label("└", 14, sUi.muted, false)
            val tp = LinearLayout.LayoutParams(-2, -2)
            tp.rightMargin = sUi.dp(8f)
            row.addView(treeMark, tp)
        }

        val iconRes = ReferenceCategoryIcon.resource(node.category.iconKey, node.category.name, isIncome)
        val iconBgColor = BudgetUiKit.resolveIconColor(abs(node.category.name.hashCode()))
        val iconCircle = BudgetUiKit.makeCircleIcon(this, iconRes, iconBgColor, sUi)
        if (node.hidden) iconCircle.alpha = 0.45f
        val ip = LinearLayout.LayoutParams(sUi.dp(28f), sUi.dp(28f))
        ip.rightMargin = sUi.dp(12f)
        row.addView(iconCircle, ip)

        val info = sUi.col()
        val titleLine = sUi.row()
        val name = sUi.label(node.category.name, if (isChild) 15 else 16, if (node.hidden) sUi.muted else sUi.text, !isChild)
        name.isSingleLine = true
        name.ellipsize = TextUtils.TruncateAt.END
        titleLine.addView(name)

        if (node.hidden) {
            titleLine.addView(badgeView("已隐藏", sUi.muted))
        } else if (node.category.custom) {
            titleLine.addView(badgeView("自定义", sUi.accent))
        }
        info.addView(titleLine)

        if (!isChild && childCount > 0) {
            val sub = sUi.label("$childCount 个小类", 11, sUi.muted, false)
            sUi.pad(sub, 0, 2, 0, 0)
            info.addView(sub)
        }
        row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

        row.addView(moveButton("↑", index > 0) { swapOrder(db, siblings, index, index - 1) })
        row.addView(moveButton("↓", index < siblings.size - 1) { swapOrder(db, siblings, index, index + 1) })

        row.setOnClickListener { showNodeActionsDialog(db, node, isChild, siblings, index) }
        return row
    }

    private fun badgeView(text: String, color: Int): TextView {
        val sUi = ui!!
        val badge = sUi.label(text, 10, color, true)
        sUi.pad(badge, 6, 2, 6, 2)
        badge.background = sUi.shape(if (sUi.dark) 0x33FFFFFF else 0x18000000, 6f)
        val lp = LinearLayout.LayoutParams(-2, -2)
        lp.leftMargin = sUi.dp(8f)
        badge.layoutParams = lp
        return badge
    }

    private fun moveButton(label: String, enabled: Boolean, onClick: Runnable): TextView {
        val sUi = ui!!
        val btn = sUi.label(label, 15, if (enabled) sUi.accent else sUi.muted, true)
        btn.gravity = Gravity.CENTER
        btn.alpha = if (enabled) 1f else 0.3f
        sUi.pad(btn, 8, 6, 8, 6)
        if (enabled) btn.setOnClickListener { onClick.run() }
        return btn
    }

    private fun renderTrash(db: SQLiteDatabase, allNodes: List<HierarchyNode>) {
        val sUi = ui!!
        val deleted = allNodes.filter { it.deleted }.sortedByDescending { it.deletedAt }

        if (deleted.isEmpty()) {
            val empty = sUi.label("分类回收站为空。", 14, sUi.muted, false)
            empty.gravity = Gravity.CENTER
            sUi.pad(empty, 16, 40, 16, 40)
            listContainer.addView(empty)
            return
        }

        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        for (i in deleted.indices) {
            val node = deleted[i]
            val mode = if (deleted.size == 1) 3 else if (i == 0) 0 else if (i == deleted.size - 1) 2 else 1
            val row = sUi.row()
            sUi.pad(row, 16, 14, 16, 14)
            row.background = sUi.segmentedShape(sUi.surface, mode)

            val isIncome = "income" == node.category.direction
            val icon = ImageView(this)
            icon.setImageResource(ReferenceCategoryIcon.resource(node.category.iconKey, node.category.name, isIncome))
            ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(sUi.text))
            val ip = LinearLayout.LayoutParams(sUi.dp(24f), sUi.dp(24f))
            ip.rightMargin = sUi.dp(12f)
            row.addView(icon, ip)

            val info = sUi.col()
            info.addView(sUi.label(node.category.name, 16, sUi.text, true))
            val dirLabel = when (node.category.direction) {
                "income" -> "收入"
                "expenses" -> "支出"
                else -> "通用"
            }
            val timeLabel = if (node.deletedAt > 0) fmt.format(Date(node.deletedAt)) else "未知时间"
            val sub = sUi.label("$dirLabel · 删除于 $timeLabel", 12, sUi.muted, false)
            sUi.pad(sub, 0, 3, 0, 0)
            info.addView(sub)

            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(sUi.label("›", 22, sUi.muted, false))
            row.setOnClickListener { showTrashItemDialog(db, node) }

            listContainer.addView(row)
            if (i < deleted.size - 1) sUi.gap(listContainer, 2)
        }
    }

    private fun showNodeActionsDialog(
        db: SQLiteDatabase,
        node: HierarchyNode,
        isChild: Boolean,
        siblings: List<HierarchyNode>,
        index: Int
    ) {
        val sUi = ui!!
        val labels = ArrayList<String>()
        val actions = ArrayList<Runnable>()

        if (!isChild) {
            labels.add("添加小类")
            actions.add(Runnable { openAddCategoryScreen(node.category.id) })
        }
        labels.add("编辑名称、方向与图标")
        actions.add(Runnable { openEditCategoryScreen(node.category) })
        if (CategoryStore.isSystemCustomized(db, node.category.id)) {
            labels.add("恢复系统默认")
            actions.add(Runnable {
                CategoryEditorUi.confirmResetSystemCategory(this, sUi, node.category) { reload() }
            })
        }
        labels.add("更改所属大类")
        actions.add(Runnable { showMoveParentDialog(db, node) })

        if (index > 0) {
            labels.add("置顶")
            actions.add(Runnable { moveToTop(db, siblings, index) })
            labels.add("上移")
            actions.add(Runnable { swapOrder(db, siblings, index, index - 1) })
        }
        if (index < siblings.size - 1) {
            labels.add("下移")
            actions.add(Runnable { swapOrder(db, siblings, index, index + 1) })
        }

        labels.add("迁移原分类数据到其他分类...")
        actions.add(Runnable { CategoryEditorUi.showMigrateDialog(this, sUi, node.category) { reload() } })

        if ("other" != node.category.id) {
            labels.add(if (node.hidden) "取消隐藏" else "隐藏分类")
            actions.add(Runnable { setHidden(db, node.category.id, !node.hidden) })
        }

        if (node.category.custom) {
            labels.add("移入回收站")
            actions.add(Runnable {
                CategoryEditorUi.confirmDeleteOrTrash(this, sUi, node.category, true) { reload() }
            })
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(node.category.name)
            .setItems(labels.toTypedArray()) { _, which -> actions[which].run() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openAddCategoryScreen(presetParentId: String) {
        val dir = if (currentTab == TAB_INCOME) "income" else "expenses"
        SettingsDetailActivity.startCategoryEditor(this, null, dir, true, presetParentId)
    }

    private fun openEditCategoryScreen(cat: CategoryStore.Category) {
        val dir = if (currentTab == TAB_INCOME) "income" else "expenses"
        SettingsDetailActivity.startCategoryEditor(this, cat.id, dir, true, null)
    }

    private fun showMoveParentDialog(db: SQLiteDatabase, node: HierarchyNode) {
        val dir = if (currentTab == TAB_INCOME) "income" else "expenses"
        val parents = loadTopLevelParents(db, dir)
        val targetIds = ArrayList<String>()
        val targetNames = ArrayList<String>()
        targetIds.add("")
        targetNames.add("设为大类（顶级分类）")

        for (p in parents) {
            if (p.category.id == node.category.id) continue
            targetIds.add(p.category.id)
            targetNames.add("归入「${p.category.name}」下")
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("更改所属大类")
            .setItems(targetNames.toTypedArray()) { _, which ->
                val newParentId = targetIds[which]
                db.beginTransaction()
                try {
                    val v = ContentValues()
                    v.put("parent_id", newParentId)
                    db.update("category_hierarchy", v, "category_id=?", arrayOf(node.category.id))
                    // Keep hierarchy strictly two-level: promote any children of node to top-level.
                    if (newParentId.isNotEmpty()) {
                        val promote = ContentValues()
                        promote.put("parent_id", "")
                        db.update("category_hierarchy", promote, "parent_id=?", arrayOf(node.category.id))
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                CategoryStore.placeAtEndOfGroup(db, node.category.id, newParentId)
                reload()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun swapOrder(
        db: SQLiteDatabase,
        siblings: List<HierarchyNode>,
        indexA: Int,
        indexB: Int
    ) {
        if (indexA < 0 || indexB < 0 || indexA >= siblings.size || indexB >= siblings.size) return
        val orderedIds = ArrayList<String>(siblings.size)
        for (node in siblings) {
            orderedIds.add(node.category.id)
        }
        val moved = orderedIds[indexA]
        orderedIds[indexA] = orderedIds[indexB]
        orderedIds[indexB] = moved
        CategoryStore.reorderSiblings(db, orderedIds)
        reload()
    }

    private fun moveToTop(db: SQLiteDatabase, siblings: List<HierarchyNode>, index: Int) {
        if (index <= 0 || index >= siblings.size) return
        val orderedIds = ArrayList<String>(siblings.size)
        for (node in siblings) {
            orderedIds.add(node.category.id)
        }
        val moved = orderedIds.removeAt(index)
        orderedIds.add(0, moved)
        CategoryStore.reorderSiblings(db, orderedIds)
        reload()
    }

    private fun setHidden(db: SQLiteDatabase, categoryId: String, hidden: Boolean) {
        CategoryEditorUi.setCategoryHidden(db, categoryId, hidden)
        reload()
    }

    private fun showTrashItemDialog(db: SQLiteDatabase, node: HierarchyNode) {
        val sUi = ui!!
        MaterialAlertDialogBuilder(this)
            .setTitle(node.category.name)
            .setMessage("可选择恢复该分类，或将其永久删除并自选迁移目标分类。")
            .setPositiveButton("恢复") { _, _ -> restoreFromTrash(db, node) }
            .setNeutralButton("永久删除") { _, _ ->
                CategoryEditorUi.confirmDeleteOrTrash(this, sUi, node.category, false) { reload() }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun restoreFromTrash(db: SQLiteDatabase, node: HierarchyNode) {
        var parentId = node.parentId
        if (parentId.isNotEmpty()) {
            db.rawQuery(
                "SELECT is_deleted FROM category_hierarchy WHERE category_id=?",
                arrayOf(parentId)
            ).use { c ->
                if (!c.moveToFirst() || c.getInt(0) != 0) {
                    parentId = ""
                }
            }
        }
        val v = ContentValues()
        v.put("is_deleted", 0)
        v.put("deleted_at", 0)
        v.put("parent_id", parentId)
        db.update("category_hierarchy", v, "category_id=?", arrayOf(node.category.id))
        Toast.makeText(this, "分类已恢复", Toast.LENGTH_SHORT).show()
        reload()
    }

    private fun loadTopLevelParents(db: SQLiteDatabase, dir: String): List<HierarchyNode> {
        val result = ArrayList<HierarchyNode>()
        for (n in loadNodes(db)) {
            if (!n.deleted && n.parentId.isEmpty() && n.category.matchesDirection(dir)) {
                result.add(n)
            }
        }
        return result
    }

    companion object {
        private const val TAB_EXPENSES = 0
        private const val TAB_INCOME = 1
        private const val TAB_TRASH = 2
        private const val STATE_TAB = "currentTab"

        @JvmStatic
        fun start(context: Context) {
            val intent = Intent(context, CategoryManageActivity::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        /** Ensures the category_hierarchy table exists and is seeded from CategoryStore.all(db). */
        @JvmStatic
        fun ensure(db: SQLiteDatabase?) {
            if (db == null || db.isReadOnly) return
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS category_hierarchy(" +
                    "category_id TEXT PRIMARY KEY," +
                    "parent_id TEXT NOT NULL DEFAULT ''," +
                    "sort_order INTEGER NOT NULL DEFAULT 0," +
                    "is_hidden INTEGER NOT NULL DEFAULT 0," +
                    "is_deleted INTEGER NOT NULL DEFAULT 0," +
                    "deleted_at INTEGER NOT NULL DEFAULT 0)"
            )

            val all = CategoryStore.all(db)
            db.beginTransaction()
            try {
                for (i in all.indices) {
                    val c = all[i]
                    val v = ContentValues()
                    v.put("category_id", c.id)
                    v.put("parent_id", "")
                    v.put("sort_order", if (c.sortOrder != 0) c.sortOrder else (i + 1))
                    v.put("is_hidden", 0)
                    v.put("is_deleted", 0)
                    v.put("deleted_at", 0)
                    db.insertWithOnConflict("category_hierarchy", null, v, SQLiteDatabase.CONFLICT_IGNORE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

        /** Returns the display name of the parent category, or empty string if top-level/not found. */
        @JvmStatic
        fun parentNameOf(db: SQLiteDatabase?, categoryId: String?): String {
            if (db == null || categoryId.isNullOrEmpty()) return ""
            if (!hasHierarchyTable(db)) return ""
            var parentId: String? = ""
            db.rawQuery(
                "SELECT parent_id FROM category_hierarchy WHERE category_id=? AND is_deleted=0",
                arrayOf(categoryId)
            ).use { cur ->
                if (cur.moveToFirst()) {
                    parentId = cur.getString(0)
                }
            }
            if (parentId.isNullOrEmpty()) return ""
            val lookup = CategoryStore.byId(db)
            return CategoryStore.displayName(lookup, parentId)
        }

        /** Returns true if the category is hidden or moved to trash in category_hierarchy. */
        @JvmStatic
        fun isHidden(db: SQLiteDatabase?, categoryId: String?): Boolean {
            if (db == null || categoryId.isNullOrEmpty()) return false
            if (!hasHierarchyTable(db)) return false
            db.rawQuery(
                "SELECT is_hidden, is_deleted FROM category_hierarchy WHERE category_id=?",
                arrayOf(categoryId)
            ).use { cur ->
                if (cur.moveToFirst()) {
                    return cur.getInt(0) != 0 || cur.getInt(1) != 0
                }
            }
            return false
        }

        /** Exports all category_hierarchy rows as a JSONArray for backup. */
        @JvmStatic
        fun exportJson(db: SQLiteDatabase?): JSONArray {
            val arr = JSONArray()
            if (db == null) return arr
            if (!db.isReadOnly) ensure(db)
            else if (!hasHierarchyTable(db)) return arr

            try {
                db.rawQuery(
                    "SELECT category_id, parent_id, sort_order, is_hidden, is_deleted, deleted_at " +
                        "FROM category_hierarchy ORDER BY sort_order ASC, category_id ASC",
                    null
                ).use { cur ->
                    while (cur.moveToNext()) {
                        val o = JSONObject()
                        o.put("categoryId", cur.getString(0))
                        o.put("parentId", cur.getString(1))
                        o.put("sortOrder", cur.getInt(2))
                        o.put("isHidden", cur.getInt(3) != 0)
                        o.put("isDeleted", cur.getInt(4) != 0)
                        o.put("deletedAt", cur.getLong(5))
                        arr.put(o)
                    }
                }
            } catch (_: JSONException) {
            }
            return arr
        }

        /** Imports category_hierarchy rows from a JSONArray backup. */
        @JvmStatic
        fun importJson(db: SQLiteDatabase?, arr: JSONArray?) {
            if (db == null || arr == null || db.isReadOnly) return
            ensure(db)
            db.beginTransaction()
            try {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val categoryId = o.optString("categoryId", "").trim()
                    if (categoryId.isEmpty()) continue
                    var parentId = o.optString("parentId", "").trim()
                    if (categoryId == parentId) parentId = ""
                    val sortOrder = o.optInt("sortOrder", i + 1)
                    val hidden = o.optBoolean("isHidden", o.optInt("isHidden", 0) != 0)
                    val deleted = o.optBoolean("isDeleted", o.optInt("isDeleted", 0) != 0)
                    val deletedAt = o.optLong("deletedAt", 0)

                    val v = ContentValues()
                    v.put("category_id", categoryId)
                    v.put("parent_id", parentId)
                    v.put("sort_order", sortOrder)
                    v.put("is_hidden", if (hidden) 1 else 0)
                    v.put("is_deleted", if (deleted) 1 else 0)
                    v.put("deleted_at", if (deleted) deletedAt else 0)
                    db.insertWithOnConflict("category_hierarchy", null, v, SQLiteDatabase.CONFLICT_REPLACE)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

        private fun hasHierarchyTable(db: SQLiteDatabase): Boolean {
            db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='category_hierarchy'",
                null
            ).use { c ->
                return c.moveToFirst()
            }
        }
    }
}
