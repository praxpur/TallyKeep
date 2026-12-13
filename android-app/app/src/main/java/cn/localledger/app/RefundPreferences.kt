package cn.localledger.app

import android.content.Context
import org.json.JSONException
import org.json.JSONObject

/** Separate remembered accounts for expense refunds and returned income. */
internal object RefundPreferences {
    private const val KEY = "refund_preferences"
    private val DIRECTIONS = arrayOf("expenses", "income")

    @JvmStatic
    fun locked(context: Context, direction: String): Boolean =
        context.getSharedPreferences(KEY, 0).getBoolean("${direction}_locked", false)

    @JvmStatic
    fun account(context: Context, direction: String, original: String?): String? =
        if (locked(context, direction)) {
            context.getSharedPreferences(KEY, 0).getString("${direction}_account", "")
        } else {
            original
        }

    @JvmStatic
    fun save(context: Context, direction: String, locked: Boolean, account: String?) {
        context.getSharedPreferences(KEY, 0).edit()
            .putBoolean("${direction}_locked", locked)
            .putString("${direction}_account", if (locked) account else "")
            .apply()
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun validateBackup(root: JSONObject) {
        if (!root.has(KEY)) return
        val data = root.optJSONObject(KEY) ?: throw JSONException("退款账户偏好须为对象")
        for (direction in DIRECTIONS) {
            val lock = "${direction}_locked"
            val account = "${direction}_account"
            if (data.has(lock) && data.opt(lock) !is Boolean) {
                throw JSONException("退款账户锁定须为布尔值")
            }
            if (data.has(account) && data.opt(account) !is String) {
                throw JSONException("退款偏好账户标识无效")
            }
            if (data.optBoolean(lock) && data.optString(account).trim().isEmpty()) {
                throw JSONException("锁定退款账户缺少账户标识")
            }
        }
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(context: Context, root: JSONObject) {
        val data = JSONObject()
        val prefs = context.getSharedPreferences(KEY, 0)
        for (direction in DIRECTIONS) {
            data.put("${direction}_locked", locked(context, direction))
            data.put("${direction}_account", prefs.getString("${direction}_account", ""))
        }
        root.put(KEY, data)
    }

    @JvmStatic
    fun readBackup(context: Context, root: JSONObject) {
        val data = root.optJSONObject(KEY) ?: return
        val prefs = context.getSharedPreferences(KEY, 0)
        val edit = prefs.edit()
        for (direction in DIRECTIONS) {
            if (!prefs.contains("${direction}_locked")) {
                edit.putBoolean("${direction}_locked", data.optBoolean("${direction}_locked"))
                edit.putString("${direction}_account", data.optString("${direction}_account", ""))
            }
        }
        edit.apply()
    }
}
