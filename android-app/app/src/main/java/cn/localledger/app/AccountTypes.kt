package cn.localledger.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Collections
import java.util.UUID

/** Built-in and user-defined account types aligned with the account-creation flow. */
object AccountTypes {

    class Spec(
        @JvmField val id: String,
        @JvmField val name: String,
        @JvmField val subtitle: String,
        @JvmField val iconKey: String,
        @JvmField val credit: Boolean,
        @JvmField val cardAccount: Boolean,
        @JvmField val borrowAccount: Boolean,
        @JvmField val builtIn: Boolean
    )

    @JvmField
    val BUILT_IN: List<Spec> = Collections.unmodifiableList(
        listOf(
            Spec("builtin:cash", "现金", "", "@account:cash", false, false, false, true),
            Spec("builtin:debit", "储蓄卡", "银行储蓄卡、借记卡", "@account:card", false, true, false, true),
            Spec("builtin:credit", "信用账户", "银行信用卡、花呗、美团月付等", "@account:credit", true, true, false, true),
            Spec("builtin:online", "网络账户", "支付宝、微信钱包、QQ钱包等", "@account:online", false, false, false, true),
            Spec("builtin:invest", "投资账户", "理财、基金、股票等", "@account:card4", false, false, false, true),
            Spec("builtin:prepaid", "储值卡", "购物卡、餐卡、加油卡等", "@account:card3", false, true, false, true),
            Spec("builtin:virtual", "虚拟账户", "积分、游戏币等虚拟资产", "@account:cloud", false, false, false, true),
            Spec("builtin:borrow", "借贷", "借款还款、债务债权、押金等", "@account:borrow", false, false, true, true)
        )
    )

    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS custom_account_types(" +
                "id TEXT PRIMARY KEY," +
                "name TEXT NOT NULL UNIQUE," +
                "remark TEXT NOT NULL DEFAULT ''," +
                "sort_order INTEGER NOT NULL DEFAULT 0)"
        )
    }

    @JvmStatic
    fun isBuiltInName(name: String?): Boolean {
        if (name == null) return false
        val trimmed = name.trim()
        for (spec in BUILT_IN) {
            if (spec.name == trimmed) return true
        }
        return false
    }

    @JvmStatic
    fun listAll(db: SQLiteDatabase): List<Spec> {
        ensure(db)
        val out = ArrayList(BUILT_IN)
        db.rawQuery("SELECT id,name,remark FROM custom_account_types ORDER BY sort_order,rowid", null).use { c ->
            while (c.moveToNext()) {
                out.add(Spec(c.getString(0), c.getString(1), c.getString(2), "@account:custom", false, false, false, false))
            }
        }
        return out
    }

    @JvmStatic
    fun resolveByName(db: SQLiteDatabase?, name: String?): Spec {
        val target = name?.trim() ?: ""
        for (spec in BUILT_IN) {
            if (spec.name == target) return spec
        }
        if (db != null && target.isNotEmpty()) {
            ensure(db)
            db.rawQuery("SELECT id,name,remark FROM custom_account_types WHERE name=?", arrayOf(target)).use { c ->
                if (c.moveToFirst()) {
                    return Spec(c.getString(0), c.getString(1), c.getString(2), "@account:custom", false, false, false, false)
                }
            }
        }
        val legacyCredit = "信用卡" == target || "信用账户" == target
        return Spec(
            "legacy:$target",
            if (target.isEmpty()) "现金" else target,
            "",
            if (legacyCredit) "@account:credit" else "@account:cash",
            legacyCredit,
            legacyCredit,
            false,
            false
        )
    }

    @JvmStatic
    fun findCustomById(db: SQLiteDatabase, id: String?): Spec? {
        if (id == null || id.trim().isEmpty()) return null
        ensure(db)
        db.rawQuery("SELECT id,name,remark FROM custom_account_types WHERE id=?", arrayOf(id)).use { c ->
            if (c.moveToFirst()) {
                return Spec(c.getString(0), c.getString(1), c.getString(2), "@account:custom", false, false, false, false)
            }
        }
        return null
    }

    @JvmStatic
    fun saveCustom(db: SQLiteDatabase, existingId: String?, rawName: String?, rawRemark: String?): String {
        ensure(db)
        AccountOverviewController.initTables(db)
        AccountRecycleBin.ensure(db)
        val name = rawName?.trim() ?: ""
        val remark = rawRemark?.trim() ?: ""
        if (name.isEmpty()) throw IllegalArgumentException("请输入账户类型名称")
        if (name.length > 30) throw IllegalArgumentException("类型名称不能超过 30 字")
        if (remark.length > 100) throw IllegalArgumentException("类型说明不能超过 100 字")
        if (isBuiltInName(name)) throw IllegalArgumentException("已存在同名的类型，请修改后再试")

        db.rawQuery("SELECT id FROM custom_account_types WHERE name=?", arrayOf(name)).use { dup ->
            if (dup.moveToFirst() && dup.getString(0) != existingId) {
                throw IllegalArgumentException("已存在同名的类型，请修改后再试")
            }
        }

        val id = if (existingId == null || existingId.trim().isEmpty()) {
            UUID.randomUUID().toString()
        } else {
            existingId.trim()
        }

        db.beginTransaction()
        try {
            if (existingId != null && existingId.trim().isNotEmpty()) {
                val previousName: String?
                db.rawQuery("SELECT name FROM custom_account_types WHERE id=?", arrayOf(id)).use { cur ->
                    if (!cur.moveToFirst()) throw IllegalStateException("账户类型不存在")
                    previousName = cur.getString(0)
                }
                val update = ContentValues()
                update.put("name", name)
                update.put("remark", remark)
                if (db.update("custom_account_types", update, "id=?", arrayOf(id)) != 1) {
                    throw IllegalStateException("账户类型不存在")
                }
                if (previousName != null && previousName != name) {
                    val groupUpdate = ContentValues()
                    groupUpdate.put("account_group", name)
                    db.update("asset_accounts", groupUpdate, "account_group=?", arrayOf(previousName))
                    renameRecycledGroup(db, previousName, name)
                }
            } else {
                var nextOrder = 0
                db.rawQuery("SELECT COALESCE(MAX(sort_order),-1)+1 FROM custom_account_types", null).use { order ->
                    if (order.moveToFirst()) nextOrder = order.getInt(0)
                }
                val insert = ContentValues()
                insert.put("id", id)
                insert.put("name", name)
                insert.put("remark", remark)
                insert.put("sort_order", nextOrder)
                db.insertOrThrow("custom_account_types", null, insert)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return id
    }

    private fun renameRecycledGroup(db: SQLiteDatabase, fromName: String, toName: String) {
        db.rawQuery("SELECT id,raw FROM recycled_accounts", null).use { c ->
            while (c.moveToNext()) {
                try {
                    val account = JSONObject(c.getString(1))
                    if (fromName == account.optString("account_group")) {
                        account.put("account_group", toName)
                        val cv = ContentValues()
                        cv.put("raw", account.toString())
                        db.update("recycled_accounts", cv, "id=?", arrayOf(c.getString(0)))
                    }
                } catch (_: JSONException) {
                }
            }
        }
    }

    @JvmStatic
    fun deleteCustom(db: SQLiteDatabase, id: String) {
        ensure(db)
        AccountOverviewController.initTables(db)
        AccountRecycleBin.ensure(db)
        val existing = findCustomById(db, id) ?: throw IllegalStateException("账户类型不存在")

        val usedNames = ArrayList<String>()
        db.rawQuery(
            "SELECT name FROM asset_accounts WHERE account_group=? ORDER BY sort_order,rowid",
            arrayOf(existing.name)
        ).use { c ->
            while (c.moveToNext()) usedNames.add(c.getString(0))
        }
        db.rawQuery("SELECT raw FROM recycled_accounts", null).use { c ->
            while (c.moveToNext()) {
                try {
                    val obj = JSONObject(c.getString(0))
                    if (existing.name == obj.optString("account_group")) {
                        usedNames.add(obj.optString("name", "已删除账户") + "（回收站）")
                    }
                } catch (_: JSONException) {
                }
            }
        }
        if (usedNames.isNotEmpty()) {
            throw IllegalStateException("该类型下已存在账户：${usedNames.joinToString("、")}。请先将上述账户修改为其他类型或彻底删除。")
        }
        if (db.delete("custom_account_types", "id=?", arrayOf(id)) != 1) {
            throw IllegalStateException("账户类型不存在")
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(db: SQLiteDatabase, root: JSONObject) {
        ensure(db)
        val rows = JSONArray()
        db.rawQuery("SELECT id,name,remark,sort_order FROM custom_account_types ORDER BY sort_order,rowid", null).use { c ->
            while (c.moveToNext()) {
                val item = JSONObject()
                item.put("id", c.getString(0))
                item.put("name", c.getString(1))
                item.put("remark", c.getString(2))
                item.put("sort_order", c.getInt(3))
                rows.put(item)
            }
        }
        root.put("custom_account_types", rows)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun readBackup(db: SQLiteDatabase, root: JSONObject) {
        ensure(db)
        if (!root.has("custom_account_types")) return
        if (root.opt("custom_account_types") !is JSONArray) {
            throw JSONException("自定义账户类型备份格式无效")
        }
        val rows = root.getJSONArray("custom_account_types")
        val seenIds = HashSet<String>()
        val seenNames = HashSet<String>()
        for (i in 0 until rows.length()) {
            val item = rows.getJSONObject(i)
            val id = item.getString("id").trim()
            val name = item.getString("name").trim()
            val remark = item.optString("remark", "").trim()
            val sortOrder = item.optInt("sort_order", i)
            if (id.isEmpty() || name.isEmpty() || name.length > 30 || remark.length > 100 ||
                isBuiltInName(name) || !seenIds.add(id) || !seenNames.add(name)
            ) {
                throw JSONException("自定义账户类型备份无效")
            }
            var exists = false
            db.rawQuery("SELECT name FROM custom_account_types WHERE id=?", arrayOf(id)).use { byId ->
                if (byId.moveToFirst()) exists = true
            }
            if (exists) continue
            db.rawQuery("SELECT id FROM custom_account_types WHERE name=?", arrayOf(name)).use { byName ->
                if (byName.moveToFirst()) exists = true
            }
            if (exists) continue
            val cv = ContentValues()
            cv.put("id", id)
            cv.put("name", name)
            cv.put("remark", remark)
            cv.put("sort_order", sortOrder)
            db.insertWithOnConflict("custom_account_types", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }
}
