package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.DialogInterface
import android.content.SharedPreferences
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Recurring task enhancements: legacy task migration with summary, soft-delete trash bin
 * (move/restore/purge), and custom task sort ordering.
 */
internal object RecurringEnhancements {
    const val SORT_PREFS_NAME = "recurring_sort_prefs"
    private const val KEY_TASK_ORDER = "task_order"

    internal class TrashItem(
        @JvmField val id: String,
        @JvmField val name: String,
        @JvmField val rawJson: String,
        @JvmField val deletedAt: Long
    ) {
        fun summaryLine(): String {
            try {
                val root = JSONObject(rawJson)
                val task = root.optJSONObject("task")
                if (task != null) {
                    val amount = task.optString("amount", "")
                    val dir = if (task.optString("direction") == "income") "收入" else "支出"
                    val unit = task.optString("unit", "month")
                    val interval = task.optInt("interval_value", 1)
                    val unitLabel = when (unit) {
                        "day" -> "天"
                        "week" -> "周"
                        "month" -> "个月"
                        "quarter" -> "个季度"
                        else -> "年"
                    }
                    return "$dir ¥$amount · 每 $interval $unitLabel"
                }
            } catch (_: Exception) {
            }
            return "已删除的周期任务"
        }
    }

    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        RecurringStore.ensure(db)
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS recurring_trash(" +
                "id TEXT PRIMARY KEY," +
                "name TEXT NOT NULL," +
                "raw_json TEXT NOT NULL," +
                "deleted_at INTEGER NOT NULL)"
        )
    }

    private fun sortPrefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(SORT_PREFS_NAME, Context.MODE_PRIVATE)

    @JvmStatic
    fun getSortOrder(context: Context?): List<String> {
        val order = ArrayList<String>()
        if (context == null) return order
        val raw = sortPrefs(context).getString(KEY_TASK_ORDER, "[]")
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val id = arr.optString(i, "").trim()
                if (id.isNotEmpty() && !order.contains(id)) order.add(id)
            }
        } catch (_: JSONException) {
        }
        return order
    }

    @JvmStatic
    fun saveSortOrder(context: Context?, orderedIds: List<String>?) {
        if (context == null) return
        val arr = JSONArray()
        if (orderedIds != null) {
            for (id in orderedIds) {
                if (id.trim().isNotEmpty()) arr.put(id.trim())
            }
        }
        sortPrefs(context).edit().putString(KEY_TASK_ORDER, arr.toString()).apply()
    }

    @JvmStatic
    fun sortTasks(
        context: Context?,
        tasks: List<RecurringStore.Task>?
    ): List<RecurringStore.Task> {
        if (tasks.isNullOrEmpty()) return ArrayList()
        val customOrder = getSortOrder(context)
        if (customOrder.isEmpty()) return ArrayList(tasks)

        val rank = HashMap<String, Int>()
        for (i in customOrder.indices) {
            rank[customOrder[i]] = i
        }

        val sorted = ArrayList(tasks)
        sorted.sortWith { a, b ->
            if (a.ended != b.ended) return@sortWith if (a.ended) 1 else -1
            val ra = rank[a.id]
            val rb = rank[b.id]
            if (ra != null && rb != null) return@sortWith ra.compareTo(rb)
            if (ra != null) return@sortWith -1
            if (rb != null) return@sortWith 1
            a.anchor.compareTo(b.anchor)
        }
        return sorted
    }

    @JvmStatic
    fun moveTaskOrder(
        context: Context?,
        currentList: List<RecurringStore.Task>?,
        taskId: String?,
        delta: Int
    ): Boolean {
        if (context == null || currentList.isNullOrEmpty() || taskId == null) {
            return false
        }
        val ids = ArrayList<String>()
        for (t in currentList) ids.add(t.id)
        val idx = ids.indexOf(taskId)
        val target = idx + delta
        if (idx < 0 || target < 0 || target >= ids.size) return false
        Collections.swap(ids, idx, target)
        saveSortOrder(context, ids)
        return true
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun moveToTrash(context: Context, taskId: String) {
        val ledger = Ledger(context)
        try {
            moveToTrash(ledger.writableDatabase, taskId)
        } finally {
            ledger.close()
        }
        RecurringRunner.schedule(context)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun moveToTrash(db: SQLiteDatabase, taskId: String) {
        ensure(db)
        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            val taskJson: JSONObject
            val name: String
            db.rawQuery("SELECT * FROM recurring_tasks WHERE id=?", arrayOf(taskId)).use { c ->
                if (!c.moveToFirst()) throw IllegalStateException("周期任务不存在")
                taskJson = cursorRowToJson(c)
                name = c.getString(c.getColumnIndexOrThrow("name"))
            }

            val occurrences = JSONArray()
            db.rawQuery(
                "SELECT * FROM recurring_occurrences WHERE task_id=? ORDER BY period_index",
                arrayOf(taskId)
            ).use { c ->
                while (c.moveToNext()) occurrences.put(cursorRowToJson(c))
            }

            val payload = JSONObject().apply {
                put("task", taskJson)
                put("occurrences", occurrences)
            }

            val trash = ContentValues().apply {
                put("id", taskId)
                put("name", name)
                put("raw_json", payload.toString())
                put("deleted_at", System.currentTimeMillis())
            }
            db.insertWithOnConflict("recurring_trash", null, trash, SQLiteDatabase.CONFLICT_REPLACE)

            db.delete("recurring_occurrences", "task_id=?", arrayOf(taskId))
            db.delete("recurring_tasks", "id=?", arrayOf(taskId))

            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun restoreFromTrash(context: Context, taskId: String) {
        val ledger = Ledger(context)
        try {
            restoreFromTrash(ledger.writableDatabase, taskId)
        } finally {
            ledger.close()
        }
        RecurringRunner.schedule(context)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun restoreFromTrash(db: SQLiteDatabase, taskId: String) {
        ensure(db)
        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            val rawJson: String
            db.rawQuery("SELECT raw_json FROM recurring_trash WHERE id=?", arrayOf(taskId)).use { c ->
                if (!c.moveToFirst()) throw IllegalStateException("回收站中不存在该任务")
                rawJson = c.getString(0)
            }

            if (existsById(db, "recurring_tasks", taskId)) {
                throw IllegalStateException("周期任务已存在，无法恢复")
            }

            val payload = JSONObject(rawJson)
            val task = payload.getJSONObject("task")
            val tv = ContentValues().apply {
                put("id", task.getString("id"))
                put("name", task.getString("name"))
                put("amount", task.getString("amount"))
                put("direction", task.getString("direction"))
                put("category", task.getString("category"))
                put("account_id", task.optString("account_id", ""))
                put("remarks", task.optString("remarks", ""))
                put("unit", task.getString("unit"))
                put("interval_value", task.getInt("interval_value"))
                put("anchor", task.getLong("anchor"))
                put("zone", task.getString("zone"))
                put("max_count", task.optInt("max_count", 0))
                put("end_at", task.optLong("end_at", 0L))
                put("next_index", task.optLong("next_index", 0L))
                put("paused", task.optInt("paused", 0))
                put("automatic", task.optInt("automatic", 0))
                put("ended", task.optInt("ended", 0))
                put("revision", task.optLong("revision", 0L))
                put("last_error", task.optString("last_error", ""))
                put("book_id", task.optString("book_id", ""))
            }
            db.insertOrThrow("recurring_tasks", null, tv)

            val occurrences = payload.optJSONArray("occurrences")
            if (occurrences != null) {
                for (i in 0 until occurrences.length()) {
                    val occ = occurrences.getJSONObject(i)
                    val ov = ContentValues().apply {
                        put("task_id", occ.getString("task_id"))
                        put("period_index", occ.getLong("period_index"))
                        put("bill_id", occ.getString("bill_id"))
                        put("due_at", occ.getLong("due_at"))
                        put("executed_at", occ.getLong("executed_at"))
                    }
                    db.insertWithOnConflict(
                        "recurring_occurrences", null, ov, SQLiteDatabase.CONFLICT_IGNORE
                    )
                }
            }

            db.delete("recurring_trash", "id=?", arrayOf(taskId))
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    @JvmStatic
    fun deletePermanently(context: Context, taskId: String) {
        val ledger = Ledger(context)
        try {
            deletePermanently(ledger.writableDatabase, taskId)
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    fun deletePermanently(db: SQLiteDatabase, taskId: String) {
        ensure(db)
        val ownTx = !db.inTransaction()
        if (ownTx) db.beginTransaction()
        try {
            db.delete("recurring_trash", "id=?", arrayOf(taskId))
            unlinkBillsForTask(db, taskId)
            if (ownTx) db.setTransactionSuccessful()
        } finally {
            if (ownTx) db.endTransaction()
        }
    }

    private fun unlinkBillsForTask(db: SQLiteDatabase, taskId: String?) {
        if (taskId.isNullOrEmpty()) return
        for (table in arrayOf("bills", "recycled_bills")) {
            if (!tableExists(db, table)) continue
            db.rawQuery(
                "SELECT id, raw FROM $table WHERE raw LIKE ?",
                arrayOf("%recurringTaskId%")
            ).use { c ->
                while (c.moveToNext()) {
                    val billId = c.getString(0)
                    try {
                        val bill = JSONObject(c.getString(1))
                        if (taskId == bill.optString("recurringTaskId", "")) {
                            bill.remove("recurringTaskId")
                            bill.remove("recurringPeriod")
                            val cv = ContentValues()
                            cv.put("raw", bill.toString())
                            db.update(table, cv, "id=?", arrayOf(billId))
                        }
                    } catch (_: JSONException) {
                    }
                }
            }
        }
    }

    @JvmStatic
    fun listTrash(db: SQLiteDatabase): List<TrashItem> {
        ensure(db)
        val items = ArrayList<TrashItem>()
        db.rawQuery(
            "SELECT id,name,raw_json,deleted_at FROM recurring_trash ORDER BY deleted_at DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                items.add(TrashItem(c.getString(0), c.getString(1), c.getString(2), c.getLong(3)))
            }
        }
        return items
    }

    @JvmStatic
    fun showTrashDialog(a: Activity?, onChanged: Runnable?) {
        if (a == null || a.isFinishing) return
        val items: List<TrashItem>
        val ledger = Ledger(a)
        try {
            items = listTrash(ledger.writableDatabase)
        } finally {
            ledger.close()
        }

        val ui = SettingsUi.create(a)
        if (items.isEmpty()) {
            showTintedDialog(
                MaterialAlertDialogBuilder(a)
                    .setTitle("周期任务回收站")
                    .setMessage("回收站为空。")
                    .setPositiveButton("关闭", null),
                ui,
                false
            )
            return
        }

        val listCol = ui.col()
        ui.pad(listCol, 18, 8, 18, 8)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

        val holder = arrayOfNulls<AlertDialog>(1)
        for (i in items.indices) {
            val item = items[i]
            val card = ui.col()
            ui.pad(card, 14, 12, 14, 12)
            card.background = ui.shape(ui.surface, 14f)

            card.addView(ui.label(item.name, 15, ui.text, true))
            val detail = ui.label(
                "${item.summaryLine()}\n删除于 ${fmt.format(Date(item.deletedAt))}",
                12,
                ui.muted,
                false
            )
            ui.pad(detail, 0, 4, 0, 8)
            card.addView(detail)

            val actions = ui.row()
            val restoreBtn = ui.label("恢复", 13, ui.accent, true)
            ui.pad(restoreBtn, 4, 6, 16, 6)
            restoreBtn.setOnClickListener {
                try {
                    restoreFromTrash(a, item.id)
                    Toast.makeText(a, "已恢复：${item.name}", Toast.LENGTH_SHORT).show()
                    holder[0]?.dismiss()
                    onChanged?.run()
                    showTrashDialog(a, onChanged)
                } catch (ex: Exception) {
                    Toast.makeText(a, "恢复失败：${ex.message}", Toast.LENGTH_LONG).show()
                }
            }

            val purgeBtn = ui.label("彻底删除", 13, BudgetUiKit.errorColor(ui), true)
            ui.pad(purgeBtn, 8, 6, 8, 6)
            purgeBtn.setOnClickListener {
                showTintedDialog(
                    MaterialAlertDialogBuilder(a)
                        .setTitle("彻底删除？")
                        .setMessage("确定彻底删除「${item.name}」吗？此操作不可撤销。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除") { _, _ ->
                            deletePermanently(a, item.id)
                            Toast.makeText(a, "已彻底删除", Toast.LENGTH_SHORT).show()
                            holder[0]?.dismiss()
                            onChanged?.run()
                            showTrashDialog(a, onChanged)
                        },
                    ui,
                    true
                )
            }

            actions.addView(restoreBtn)
            actions.addView(purgeBtn)
            card.addView(actions)

            listCol.addView(card)
            if (i < items.size - 1) ui.gap(listCol, 10)
        }

        val scroll = ScrollView(a)
        scroll.addView(listCol)

        holder[0] = showTintedDialog(
            MaterialAlertDialogBuilder(a)
                .setTitle("周期任务回收站（${items.size}）")
                .setView(scroll)
                .setPositiveButton("关闭", null),
            ui,
            false
        )
    }

    private fun showTintedDialog(
        builder: MaterialAlertDialogBuilder,
        ui: SettingsUi,
        positiveDestructive: Boolean
    ): AlertDialog {
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(
                if (positiveDestructive) BudgetUiKit.errorColor(ui) else ui.accent
            )
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(ui.muted)
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setTextColor(ui.accent)
        }
        dialog.show()
        return dialog
    }

    private fun tableExists(db: SQLiteDatabase, table: String): Boolean {
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(table)
        ).use { c ->
            return c.moveToFirst()
        }
    }

    private fun existsById(db: SQLiteDatabase, table: String, id: String): Boolean {
        if (!tableExists(db, table)) return false
        db.rawQuery("SELECT 1 FROM $table WHERE id=?", arrayOf(id)).use { c ->
            return c.moveToFirst()
        }
    }

    @Throws(JSONException::class)
    private fun cursorRowToJson(c: Cursor): JSONObject {
        val row = JSONObject()
        for (i in 0 until c.columnCount) {
            val col = c.getColumnName(i)
            if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) {
                row.put(col, c.getLong(i))
            } else {
                row.put(col, c.getString(i))
            }
        }
        return row
    }
}
