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

/** SQLite store and single-select picker for bill members and roles. */
object MemberStore {
    const val TABLE = "bill_members"

    class Member(
        @JvmField val id: String,
        @JvmField val name: String,
        @JvmField val roleNote: String,
        @JvmField val sortOrder: Int,
        @JvmField val createdAt: Long
    ) {
        fun displayLabel(): String = if (roleNote.isEmpty()) name else "$name（$roleNote）"
    }

    @JvmStatic
    fun ensure(db: SQLiteDatabase?) {
        if (db == null || db.isReadOnly) return
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS $TABLE(" +
                "id TEXT PRIMARY KEY, " +
                "name TEXT NOT NULL, " +
                "role_note TEXT NOT NULL, " +
                "sort_order INTEGER NOT NULL DEFAULT 0, " +
                "created_at INTEGER NOT NULL)"
        )
    }

    private fun hasTable(db: SQLiteDatabase?): Boolean {
        if (db == null) return false
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(TABLE)).use { c ->
            return c.moveToFirst()
        }
    }

    @JvmStatic
    fun list(db: SQLiteDatabase?): List<Member> {
        ensure(db)
        val out = ArrayList<Member>()
        if (db == null || !hasTable(db)) return out
        db.rawQuery(
            "SELECT id, name, role_note, sort_order, created_at FROM $TABLE ORDER BY sort_order ASC, created_at ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(Member(c.getString(0), c.getString(1), c.getString(2), c.getInt(3), c.getLong(4)))
            }
        }
        return out
    }

    @JvmStatic
    fun findById(db: SQLiteDatabase?, id: String?): Member? {
        if (id.isNullOrBlank()) return null
        ensure(db)
        if (db == null || !hasTable(db)) return null
        db.rawQuery(
            "SELECT id, name, role_note, sort_order, created_at FROM $TABLE WHERE id=?",
            arrayOf(id.trim())
        ).use { c ->
            if (c.moveToFirst()) {
                return Member(c.getString(0), c.getString(1), c.getString(2), c.getInt(3), c.getLong(4))
            }
        }
        return null
    }

    @JvmStatic
    fun save(db: SQLiteDatabase, id: String?, name: String?, roleNote: String?): String {
        ensure(db)
        val existing = if (id.isNullOrBlank()) null else findById(db, id)
        val sortOrder = existing?.sortOrder ?: nextSortOrder(db)
        return save(db, id, name, roleNote, sortOrder)
    }

    @JvmStatic
    fun save(db: SQLiteDatabase, id: String?, name: String?, roleNote: String?, sortOrder: Int): String {
        ensure(db)
        val cleanName = name?.trim() ?: ""
        require(cleanName.isNotEmpty()) { "成员名称不能为空" }
        val cleanRole = roleNote?.trim() ?: ""
        val targetId = if (id.isNullOrBlank()) UUID.randomUUID().toString() else id.trim()
        val existing = findById(db, targetId)
        val createdAt = existing?.createdAt ?: System.currentTimeMillis()
        val v = ContentValues().apply {
            put("id", targetId)
            put("name", cleanName)
            put("role_note", cleanRole)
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
        if (id.isNullOrBlank()) return false
        ensure(db)
        return db.delete(TABLE, "id=?", arrayOf(id.trim())) > 0
    }

    @JvmStatic
    fun reorder(db: SQLiteDatabase, orderedIds: List<String?>?) {
        if (orderedIds.isNullOrEmpty()) return
        ensure(db)
        db.beginTransaction()
        try {
            for (i in orderedIds.indices) {
                val id = orderedIds[i]
                if (id.isNullOrBlank()) continue
                val v = ContentValues().apply { put("sort_order", i) }
                db.update(TABLE, v, "id=?", arrayOf(id.trim()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun exportJson(db: SQLiteDatabase): JSONArray {
        ensure(db)
        val array = JSONArray()
        for (member in list(db)) {
            array.put(
                JSONObject()
                    .put("id", member.id)
                    .put("name", member.name)
                    .put("roleNote", member.roleNote)
                    .put("sortOrder", member.sortOrder)
                    .put("createdAt", member.createdAt)
            )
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
                val v = ContentValues().apply {
                    put("id", id)
                    put("name", name)
                    put("role_note", o.optString("roleNote", "").trim())
                    put("sort_order", o.optInt("sortOrder", i))
                    put("created_at", o.optLong("createdAt", System.currentTimeMillis()))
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
    fun choose(activity: Activity, selectedId: String?, onConfirm: Consumer<String>?) {
        val members: List<Member>
        val ledger = Ledger(activity)
        try {
            members = list(ledger.readableDatabase)
        } finally {
            ledger.close()
        }
        val labels = Array(members.size + 1) { i ->
            if (i == 0) "不指定成员" else members[i - 1].displayLabel()
        }
        var checkedIndex = 0
        val normalizedSelected = selectedId?.trim() ?: ""
        for (i in members.indices) {
            if (members[i].id == normalizedSelected) {
                checkedIndex = i + 1
            }
        }
        var selection = checkedIndex
        MaterialAlertDialogBuilder(activity)
            .setTitle("选择成员")
            .setSingleChoiceItems(labels, checkedIndex) { _, which -> selection = which }
            .setNeutralButton("管理成员") { _, _ -> openManageActivity(activity) }
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                val chosenId = if (selection <= 0) "" else members[selection - 1].id
                onConfirm?.accept(chosenId)
            }
            .show()
    }

    private fun openManageActivity(activity: Activity) {
        try {
            activity.startActivity(Intent(activity, MembersActivity::class.java))
        } catch (_: Exception) {
            Toast.makeText(activity, "成员管理页面尚未注册", Toast.LENGTH_SHORT).show()
        }
    }

    private fun nextSortOrder(db: SQLiteDatabase): Int {
        db.rawQuery("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM $TABLE", null).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return 0
    }
}
