package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID
import java.util.function.Consumer

/** SQLite store and multi-select picker for user-defined bill tags and tag groups. */
object TagStore {
    const val TABLE = "bill_tags"
    const val DEFAULT_GROUP = "默认分组"
    const val DEFAULT_COLOR = "#35618E"

    class Tag(
        @JvmField val id: String,
        @JvmField val groupName: String,
        @JvmField val name: String,
        @JvmField val color: String,
        @JvmField val sortOrder: Int,
        @JvmField val createdAt: Long
    )

    @JvmStatic
    fun ensure(db: SQLiteDatabase?) {
        if (db == null || db.isReadOnly) return
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS $TABLE(" +
                "id TEXT PRIMARY KEY, " +
                "group_name TEXT NOT NULL, " +
                "name TEXT NOT NULL, " +
                "color TEXT NOT NULL, " +
                "sort_order INTEGER NOT NULL DEFAULT 0, " +
                "created_at INTEGER NOT NULL)"
        )
    }

    private fun hasTable(db: SQLiteDatabase?): Boolean {
        if (db == null) return false
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(TABLE)
        ).use { c ->
            return c.moveToFirst()
        }
    }

    @JvmStatic
    fun list(db: SQLiteDatabase): List<Tag> {
        ensure(db)
        val out = ArrayList<Tag>()
        if (!hasTable(db)) return out
        db.rawQuery(
            "SELECT id, group_name, name, color, sort_order, created_at FROM $TABLE ORDER BY group_name ASC, sort_order ASC, created_at ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Tag(
                        c.getString(0),
                        c.getString(1),
                        c.getString(2),
                        c.getString(3),
                        c.getInt(4),
                        c.getLong(5)
                    )
                )
            }
        }
        return out
    }

    @JvmStatic
    fun listGroups(db: SQLiteDatabase): List<String> {
        ensure(db)
        val groups = LinkedHashSet<String>()
        if (hasTable(db)) {
            db.rawQuery(
                "SELECT DISTINCT group_name FROM $TABLE ORDER BY group_name ASC",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val g = c.getString(0)
                    if (g != null && g.trim().isNotEmpty()) {
                        groups.add(g.trim())
                    }
                }
            }
        }
        if (groups.isEmpty()) {
            groups.add(DEFAULT_GROUP)
        }
        return ArrayList(groups)
    }

    @JvmStatic
    fun findById(db: SQLiteDatabase, id: String?): Tag? {
        if (id == null || id.trim().isEmpty()) return null
        ensure(db)
        if (!hasTable(db)) return null
        db.rawQuery(
            "SELECT id, group_name, name, color, sort_order, created_at FROM $TABLE WHERE id=?",
            arrayOf(id.trim())
        ).use { c ->
            if (c.moveToFirst()) {
                return Tag(
                    c.getString(0),
                    c.getString(1),
                    c.getString(2),
                    c.getString(3),
                    c.getInt(4),
                    c.getLong(5)
                )
            }
        }
        return null
    }

    @JvmStatic
    fun save(db: SQLiteDatabase, id: String?, groupName: String?, name: String?, color: String?): String {
        ensure(db)
        val existing = if (id == null || id.trim().isEmpty()) null else findById(db, id)
        val sortOrder = existing?.sortOrder ?: nextSortOrder(db, normalizeGroup(groupName))
        return save(db, id, groupName, name, color, sortOrder)
    }

    @JvmStatic
    fun save(
        db: SQLiteDatabase,
        id: String?,
        groupName: String?,
        name: String?,
        color: String?,
        sortOrder: Int
    ): String {
        ensure(db)
        val cleanName = name?.trim() ?: ""
        if (cleanName.isEmpty()) {
            throw IllegalArgumentException("标签名称不能为空")
        }
        val cleanGroup = normalizeGroup(groupName)
        val cleanColor = normalizeColor(color)
        val targetId = if (id == null || id.trim().isEmpty()) UUID.randomUUID().toString() else id.trim()
        val existing = findById(db, targetId)
        val createdAt = existing?.createdAt ?: System.currentTimeMillis()

        val v = ContentValues().apply {
            put("id", targetId)
            put("group_name", cleanGroup)
            put("name", cleanName)
            put("color", cleanColor)
            put("sort_order", sortOrder)
            put("created_at", createdAt)
        }

        db.beginTransaction()
        try {
            if (existing != null) {
                db.update(TABLE, v, "id=?", arrayOf(targetId))
            } else {
                db.insertOrThrow(TABLE, null, v)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return targetId
    }

    @JvmStatic
    fun delete(db: SQLiteDatabase, id: String?): Boolean {
        if (id == null || id.trim().isEmpty()) return false
        ensure(db)
        return db.delete(TABLE, "id=?", arrayOf(id.trim())) > 0
    }

    @JvmStatic
    fun reorder(db: SQLiteDatabase, orderedIds: List<String>?) {
        if (orderedIds == null || orderedIds.isEmpty()) return
        ensure(db)
        db.beginTransaction()
        try {
            for (i in orderedIds.indices) {
                val id = orderedIds[i]
                if (id.trim().isEmpty()) continue
                val v = ContentValues().apply {
                    put("sort_order", i)
                }
                db.update(TABLE, v, "id=?", arrayOf(id.trim()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @JvmStatic
    fun renameGroup(db: SQLiteDatabase, oldGroup: String?, newGroup: String?) {
        val from = normalizeGroup(oldGroup)
        val to = normalizeGroup(newGroup)
        if (from == to) return
        ensure(db)
        val v = ContentValues().apply {
            put("group_name", to)
        }
        db.update(TABLE, v, "group_name=?", arrayOf(from))
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun exportJson(db: SQLiteDatabase): JSONArray {
        ensure(db)
        val array = JSONArray()
        for (tag in list(db)) {
            val o = JSONObject().apply {
                put("id", tag.id)
                put("groupName", tag.groupName)
                put("name", tag.name)
                put("color", tag.color)
                put("sortOrder", tag.sortOrder)
                put("createdAt", tag.createdAt)
            }
            array.put(o)
        }
        return array
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(db: SQLiteDatabase, array: JSONArray?): Int {
        if (array == null) return 0
        ensure(db)
        var imported = 0
        db.beginTransaction()
        try {
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                val id = o.optString("id", "").trim()
                val name = o.optString("name", "").trim()
                if (id.isEmpty() || name.isEmpty()) continue
                val groupName = normalizeGroup(o.optString("groupName", DEFAULT_GROUP))
                val color = normalizeColor(o.optString("color", DEFAULT_COLOR))
                val sortOrder = o.optInt("sortOrder", i)
                val createdAt = o.optLong("createdAt", System.currentTimeMillis())

                val v = ContentValues().apply {
                    put("id", id)
                    put("group_name", groupName)
                    put("name", name)
                    put("color", color)
                    put("sort_order", sortOrder)
                    put("created_at", createdAt)
                }
                if (db.insertWithOnConflict(TABLE, null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                    imported++
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return imported
    }

    @JvmStatic
    fun choose(activity: Activity, selectedIds: List<String>?, onConfirm: Consumer<List<String>>?) {
        val tags: List<Tag>
        val ledger = Ledger(activity)
        try {
            tags = list(ledger.readableDatabase)
        } finally {
            ledger.close()
        }
        if (tags.isEmpty()) {
            MaterialAlertDialogBuilder(activity)
                .setTitle("选择标签")
                .setMessage("暂未创建标签，请先前往标签管理添加。")
                .setPositiveButton("去管理") { _, _ -> openManageActivity(activity) }
                .setNegativeButton("取消", null)
                .show()
            return
        }

        val selectedSet = LinkedHashSet(selectedIds ?: emptyList())
        val labels = Array(tags.size) { i ->
            val tag = tags[i]
            if (DEFAULT_GROUP == tag.groupName) tag.name else "[${tag.groupName}] ${tag.name}"
        }
        val checked = BooleanArray(tags.size) { i ->
            selectedSet.contains(tags[i].id)
        }

        MaterialAlertDialogBuilder(activity)
            .setTitle("选择标签")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setNeutralButton("管理标签") { _, _ -> openManageActivity(activity) }
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                val result = ArrayList<String>()
                for (i in tags.indices) {
                    if (checked[i]) {
                        result.add(tags[i].id)
                    }
                }
                onConfirm?.accept(result)
            }
            .show()
    }

    private fun openManageActivity(activity: Activity) {
        try {
            activity.startActivity(Intent(activity, TagsActivity::class.java))
        } catch (_: Exception) {
            Toast.makeText(activity, "标签管理页面尚未注册", Toast.LENGTH_SHORT).show()
        }
    }

    private fun nextSortOrder(db: SQLiteDatabase, groupName: String): Int {
        db.rawQuery(
            "SELECT COALESCE(MAX(sort_order), -1) + 1 FROM $TABLE WHERE group_name=?",
            arrayOf(groupName)
        ).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }

    @JvmStatic
    fun normalizeGroup(groupName: String?): String {
        val g = groupName?.trim() ?: ""
        return if (g.isEmpty()) DEFAULT_GROUP else g
    }

    @JvmStatic
    fun normalizeColor(color: String?): String {
        val c = color?.trim() ?: ""
        return if (c.matches(Regex("^#[0-9a-fA-F]{6}$")) || c.matches(Regex("^#[0-9a-fA-F]{8}$"))) {
            c
        } else {
            DEFAULT_COLOR
        }
    }
}
