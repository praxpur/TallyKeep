package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.content.DialogInterface
import android.database.sqlite.SQLiteDatabase
import android.text.TextUtils
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Shared helpers for saving, resetting, deleting, and migrating category references across the
 * database and preferences. The full-screen editor lives in [SettingsDetailActivity].
 */
object CategoryEditorUi {

    /**
     * Saves a new or updated category, prompting the user to migrate incompatible records if an
     * existing category's direction is narrowed or switched.
     */
    @JvmStatic
    fun saveCategoryWithDirectionCheck(
        activity: Activity,
        ui: SettingsUi,
        existing: CategoryStore.Category?,
        name: String?,
        chosenDir: String,
        iconKey: String,
        parentIdOrNull: String?,
        onSaved: Runnable?
    ) {
        val trimmed = name?.trim() ?: ""
        if (trimmed.isEmpty()) {
            showError(activity, ui, "分类名称不能为空")
            return
        }

        if (existing != null) {
            val droppedDir = droppedDirection(existing.direction, chosenDir)
            if (droppedDir.isNotEmpty()) {
                val impact: CategoryMigration.Impact
                val ledger = Ledger(activity)
                try {
                    impact = CategoryMigration.inspect(
                        activity, ledger.readableDatabase, existing.id, droppedDir
                    )
                } finally {
                    ledger.close()
                }
                if (impact.countForDirection(droppedDir) > 0) {
                    showDirectionMigrationDialog(
                        activity,
                        ui,
                        existing,
                        trimmed,
                        chosenDir,
                        iconKey,
                        parentIdOrNull,
                        droppedDir,
                        impact,
                        onSaved
                    )
                    return
                }
            }
        }

        val ledger = Ledger(activity)
        try {
            val targetId: String
            if (existing == null) {
                targetId = CategoryStore.addCustomCategory(ledger, trimmed, chosenDir, iconKey)
            } else {
                targetId = existing.id
                CategoryStore.updateCategory(ledger, existing.id, trimmed, chosenDir, iconKey)
            }
            if (parentIdOrNull != null) {
                updateParentId(ledger.writableDatabase, targetId, parentIdOrNull)
            }
            Toast.makeText(
                activity,
                if (existing == null) "分类已保存" else "分类已更新",
                Toast.LENGTH_SHORT
            ).show()
            onSaved?.run()
        } catch (e: Exception) {
            showError(activity, ui, "保存失败：${e.message}")
        } finally {
            ledger.close()
        }
    }

    /** Opens a dialog allowing the user to migrate all references of [source] to another category. */
    @JvmStatic
    fun showMigrateDialog(
        activity: Activity,
        ui: SettingsUi,
        source: CategoryStore.Category?,
        onDone: Runnable?
    ) {
        if (source == null) return
        val impact: CategoryMigration.Impact
        val targets: List<CategoryStore.Category>
        val ledger = Ledger(activity)
        try {
            val db = ledger.readableDatabase
            impact = CategoryMigration.inspect(activity, db, source.id)
            targets = loadMigrationTargets(db, source.id, source.direction)
        } finally {
            ledger.close()
        }
        if (targets.isEmpty()) {
            showError(activity, ui, "没有可用的目标分类")
            return
        }

        val form = ui.col()
        ui.pad(form, 20, 8, 20, 4)
        form.addView(
            ui.label(
                "将「${source.name}」关联的账单、预算、规则与快捷配置统一迁移至目标分类。\n当前关联：${impact.describe()}",
                13,
                ui.muted,
                false
            )
        )

        ui.gap(form, 12)
        form.addView(ui.label("目标分类", 13, ui.muted, true))
        ui.gap(form, 4)
        val spinner = createTargetSpinner(activity, targets, "other")
        form.addView(spinner, LinearLayout.LayoutParams(-1, -2))

        var afterCheck: CheckBox? = null
        if (source.custom || source.id != "other") {
            ui.gap(form, 8)
            afterCheck = CheckBox(activity).apply {
                text = if (source.custom) "迁移后同时删除原分类" else "迁移后同时隐藏原分类"
                setTextColor(ui.text)
                textSize = 13f
            }
            form.addView(afterCheck)
        }
        val finalAfterCheck = afterCheck

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("迁移分类数据")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("开始迁移") { _, _ ->
                val target = targets[spinner.selectedItemPosition]
                val removeAfter = finalAfterCheck != null && finalAfterCheck.isChecked
                val writeLedger = Ledger(activity)
                try {
                    val res = CategoryStore.migrateCategory(activity, writeLedger, source.id, target.id)
                    if (removeAfter) {
                        if (source.custom) {
                            CategoryStore.deleteCustomCategory(
                                activity, writeLedger, source.id, target.id
                            )
                        } else {
                            setCategoryHidden(writeLedger.writableDatabase, source.id, true)
                        }
                    }
                    Toast.makeText(
                        activity,
                        "已迁移 ${res.total()} 项至「${target.name}」",
                        Toast.LENGTH_SHORT
                    ).show()
                    onDone?.run()
                } catch (e: Exception) {
                    showError(activity, ui, "迁移失败：${e.message}")
                } finally {
                    writeLedger.close()
                }
            }
            .create()
        dialog.setOnShowListener { styleDialogButtons(dialog, ui, false) }
        dialog.show()
    }

    /**
     * Confirms moving a custom category to trash (optional migration) or permanently deleting it
     * (mandatory migration to a selected target category, defaulting to `other`).
     */
    @JvmStatic
    fun confirmDeleteOrTrash(
        activity: Activity,
        ui: SettingsUi,
        cat: CategoryStore.Category?,
        moveToTrashOnly: Boolean,
        onDone: Runnable?
    ) {
        if (cat == null) return
        if (!cat.custom) {
            showError(activity, ui, "系统内置分类不可删除，您可以编辑其名称/图标或将其隐藏")
            return
        }

        val impact: CategoryMigration.Impact
        val targets: List<CategoryStore.Category>
        val ledger = Ledger(activity)
        try {
            val db = ledger.readableDatabase
            impact = CategoryMigration.inspect(activity, db, cat.id)
            targets = loadMigrationTargets(db, cat.id, cat.direction)
        } finally {
            ledger.close()
        }

        val form = ui.col()
        ui.pad(form, 20, 8, 20, 4)
        val summary = if (impact.totalCount() > 0) {
            "当前有 ${impact.describe()} 使用「${cat.name}」。"
        } else {
            "当前暂无账单或配置使用「${cat.name}」。"
        }
        form.addView(ui.label(summary, 13, ui.muted, false))

        val hasImpact = impact.totalCount() > 0 && targets.isNotEmpty()
        val spinner: Spinner?
        if (hasImpact) {
            ui.gap(form, 12)
            if (moveToTrashOnly) {
                form.addView(ui.label("关联数据迁移（可选）", 13, ui.muted, true))
                ui.gap(form, 4)
                val labels = ArrayList<String>()
                labels.add("不迁移，保留原有分类关联")
                for (t in targets) labels.add("迁移至：${t.name}")
                spinner = Spinner(activity)
                spinner.adapter = ArrayAdapter(
                    activity, android.R.layout.simple_spinner_dropdown_item, labels
                )
            } else {
                form.addView(ui.label("将关联账单与配置迁移至", 13, ui.muted, true))
                ui.gap(form, 4)
                spinner = createTargetSpinner(activity, targets, "other")
            }
            form.addView(spinner, LinearLayout.LayoutParams(-1, -2))
        } else {
            spinner = null
        }

        val title = if (moveToTrashOnly) "移入分类回收站？" else "永久删除自定义分类？"
        val posLabel = if (moveToTrashOnly) "移入回收站" else "删除并迁移"
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton(posLabel) { _, _ ->
                val writeLedger = Ledger(activity)
                try {
                    val db = writeLedger.writableDatabase
                    if (moveToTrashOnly) {
                        if (spinner != null && spinner.selectedItemPosition > 0) {
                            val target = targets[spinner.selectedItemPosition - 1]
                            CategoryStore.migrateCategory(activity, writeLedger, cat.id, target.id)
                        }
                        moveCategoryToTrash(db, cat.id)
                        Toast.makeText(
                            activity, "已将「${cat.name}」移入回收站", Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        var targetId = "other"
                        if (spinner != null && targets.isNotEmpty()) {
                            targetId = targets[spinner.selectedItemPosition].id
                        }
                        CategoryStore.deleteCustomCategory(activity, writeLedger, cat.id, targetId)
                        Toast.makeText(activity, "已删除分类：${cat.name}", Toast.LENGTH_SHORT).show()
                    }
                    onDone?.run()
                } catch (e: Exception) {
                    showError(activity, ui, "操作失败：${e.message}")
                } finally {
                    writeLedger.close()
                }
            }
            .create()
        dialog.setOnShowListener { styleDialogButtons(dialog, ui, true) }
        dialog.show()
    }

    /** Prompts confirmation and resets a customized system category back to its built-in defaults. */
    @JvmStatic
    fun confirmResetSystemCategory(
        activity: Activity,
        ui: SettingsUi,
        cat: CategoryStore.Category?,
        onDone: Runnable?
    ) {
        if (cat == null || !CategoryStore.isBuiltin(cat.id)) return
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("恢复系统默认？")
            .setMessage("将「${cat.name}」的名称、图标与收支方向恢复为系统默认设置，已有账单保持不变。")
            .setNegativeButton("取消", null)
            .setPositiveButton("恢复默认") { _, _ ->
                val ledger = Ledger(activity)
                try {
                    CategoryStore.resetSystemCategory(ledger, cat.id)
                    Toast.makeText(activity, "已恢复系统默认分类", Toast.LENGTH_SHORT).show()
                    onDone?.run()
                } catch (e: Exception) {
                    showError(activity, ui, "恢复失败：${e.message}")
                } finally {
                    ledger.close()
                }
            }
            .create()
        dialog.setOnShowListener { styleDialogButtons(dialog, ui, false) }
        dialog.show()
    }

    /** Updates `category_hierarchy.is_hidden` for the given category id. */
    @JvmStatic
    fun setCategoryHidden(db: SQLiteDatabase?, categoryId: String?, hidden: Boolean) {
        if (db == null || TextUtils.isEmpty(categoryId)) return
        CategoryManageActivity.ensure(db)
        val v = ContentValues()
        v.put("is_hidden", if (hidden) 1 else 0)
        db.update("category_hierarchy", v, "category_id=?", arrayOf(categoryId))
    }

    private fun showDirectionMigrationDialog(
        activity: Activity,
        ui: SettingsUi,
        existing: CategoryStore.Category,
        newName: String,
        newDir: String,
        iconKey: String,
        parentIdOrNull: String?,
        droppedDir: String,
        impact: CategoryMigration.Impact,
        onSaved: Runnable?
    ) {
        val targets: List<CategoryStore.Category>
        val ledger = Ledger(activity)
        try {
            targets = loadMigrationTargets(ledger.readableDatabase, existing.id, droppedDir)
        } finally {
            ledger.close()
        }

        val form = ui.col()
        ui.pad(form, 20, 8, 20, 4)
        val droppedLabel = if (droppedDir == "income") "收入" else "支出"
        val newLabel = if (newDir == "income") "收入" else "支出"
        form.addView(
            ui.label(
                "分类「${existing.name}」下仍有 ${impact.countForDirection(droppedDir)} 项" +
                    "${droppedLabel}关联数据（${impact.describe()}）。改为仅适用「${newLabel}」前，" +
                    "建议迁移原${droppedLabel}数据或将分类保持为「通用」。",
                13,
                ui.muted,
                false
            )
        )

        val spinner = if (targets.isEmpty()) null else createTargetSpinner(activity, targets, "other")
        if (spinner != null) {
            ui.gap(form, 12)
            form.addView(ui.label("将原${droppedLabel}数据迁移至", 13, ui.muted, true))
            ui.gap(form, 4)
            form.addView(spinner, LinearLayout.LayoutParams(-1, -2))
        }

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("迁移旧方向关联数据")
            .setView(form)
            .setNegativeButton("取消", null)
            .setNeutralButton("设为通用") { _, _ ->
                val writeLedger = Ledger(activity)
                try {
                    CategoryStore.updateCategory(writeLedger, existing.id, newName, "all", iconKey)
                    if (parentIdOrNull != null) {
                        updateParentId(writeLedger.writableDatabase, existing.id, parentIdOrNull)
                    }
                    Toast.makeText(activity, "已保存为通用分类", Toast.LENGTH_SHORT).show()
                    onSaved?.run()
                } catch (e: Exception) {
                    showError(activity, ui, "保存失败：${e.message}")
                } finally {
                    writeLedger.close()
                }
            }
            .setPositiveButton("迁移并保存") { _, _ ->
                val targetId = if (spinner != null && targets.isNotEmpty()) {
                    targets[spinner.selectedItemPosition].id
                } else {
                    "other"
                }
                val writeLedger = Ledger(activity)
                try {
                    val db = writeLedger.writableDatabase
                    db.beginTransaction()
                    try {
                        CategoryMigration.migrate(null, db, existing.id, targetId, droppedDir)
                        CategoryStore.updateCategory(writeLedger, existing.id, newName, newDir, iconKey)
                        if (parentIdOrNull != null) {
                            updateParentId(db, existing.id, parentIdOrNull)
                        }
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                    CategoryMigration.migratePreferences(activity, existing.id, targetId, droppedDir)
                    Toast.makeText(activity, "已迁移旧数据并保存分类", Toast.LENGTH_SHORT).show()
                    onSaved?.run()
                } catch (e: Exception) {
                    showError(activity, ui, "迁移失败：${e.message}")
                } finally {
                    writeLedger.close()
                }
            }
            .create()
        dialog.setOnShowListener { styleDialogButtons(dialog, ui, false) }
        dialog.show()
    }

    private fun droppedDirection(oldDir: String?, newDir: String?): String {
        if (newDir == "all" || TextUtils.equals(oldDir, newDir)) return ""
        if (oldDir == "all") return if (newDir == "income") "expenses" else "income"
        if (oldDir == "expenses" && newDir == "income") return "expenses"
        if (oldDir == "income" && newDir == "expenses") return "income"
        return ""
    }

    private fun loadMigrationTargets(
        db: SQLiteDatabase,
        excludeId: String,
        preferredDir: String?
    ): List<CategoryStore.Category> {
        val preferred = ArrayList<CategoryStore.Category>()
        val fallback = ArrayList<CategoryStore.Category>()
        for (cat in CategoryStore.list(db, "all")) {
            if (excludeId == cat.id) continue
            if (TextUtils.isEmpty(preferredDir) || preferredDir == "all" || cat.matchesDirection(preferredDir)) {
                preferred.add(cat)
            } else {
                fallback.add(cat)
            }
        }
        preferred.addAll(fallback)
        if (preferred.isEmpty()) {
            for (cat in CategoryStore.all(db)) {
                if (excludeId != cat.id) preferred.add(cat)
            }
        }
        return preferred
    }

    private fun createTargetSpinner(
        activity: Activity,
        targets: List<CategoryStore.Category>,
        defaultTargetId: String
    ): Spinner {
        val names = ArrayList<String>(targets.size)
        var defaultIdx = 0
        for (i in targets.indices) {
            val cat = targets[i]
            val dirTag = when (cat.direction) {
                "all" -> "通用"
                "income" -> "收入"
                else -> "支出"
            }
            names.add("${cat.name}（$dirTag）")
            if (defaultTargetId == cat.id) defaultIdx = i
        }
        val spinner = Spinner(activity)
        spinner.adapter = ArrayAdapter(
            activity, android.R.layout.simple_spinner_dropdown_item, names
        )
        spinner.setSelection(defaultIdx)
        return spinner
    }

    @JvmStatic
    fun queryParentId(db: SQLiteDatabase, categoryId: String): String {
        db.rawQuery(
            "SELECT parent_id FROM category_hierarchy WHERE category_id=?",
            arrayOf(categoryId)
        ).use { c ->
            if (c.moveToFirst() && c.getString(0) != null) return c.getString(0)
        }
        return ""
    }

    private fun updateParentId(db: SQLiteDatabase, categoryId: String, parentId: String?) {
        CategoryManageActivity.ensure(db)
        val current = queryParentId(db, categoryId)
        val target = parentId ?: ""
        val v = ContentValues()
        v.put("parent_id", target)
        db.update("category_hierarchy", v, "category_id=?", arrayOf(categoryId))
        // Keep hierarchy strictly two-level: a category that becomes a child promotes its own children.
        if (target.isNotEmpty()) {
            val promote = ContentValues()
            promote.put("parent_id", "")
            db.update("category_hierarchy", promote, "parent_id=?", arrayOf(categoryId))
        }
        if (target != current) {
            CategoryStore.placeAtEndOfGroup(db, categoryId, target)
        }
    }

    private fun moveCategoryToTrash(db: SQLiteDatabase, categoryId: String) {
        CategoryManageActivity.ensure(db)
        db.beginTransaction()
        try {
            val promote = ContentValues()
            promote.put("parent_id", "")
            db.update("category_hierarchy", promote, "parent_id=?", arrayOf(categoryId))

            val v = ContentValues()
            v.put("is_deleted", 1)
            v.put("deleted_at", System.currentTimeMillis())
            v.put("parent_id", "")
            db.update("category_hierarchy", v, "category_id=?", arrayOf(categoryId))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun styleDialogButtons(
        dialog: AlertDialog,
        ui: SettingsUi,
        positiveDestructive: Boolean
    ) {
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(
            if (positiveDestructive) BudgetUiKit.errorColor(ui) else ui.accent
        )
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(ui.muted)
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setTextColor(ui.accent)
    }

    private fun showError(activity: Activity, ui: SettingsUi, message: String) {
        val dialog = MaterialAlertDialogBuilder(activity)
            .setMessage(message)
            .setPositiveButton("知道了", null)
            .create()
        dialog.setOnShowListener { styleDialogButtons(dialog, ui, false) }
        dialog.show()
    }
}
