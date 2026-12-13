package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.widget.LinearLayout
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Preferences, SQLite suggestion queries, and settings UI for remark history auto-complete. */
object RemarkHistoryHelper {
    const val PREFS_NAME = "remark_history_prefs"

    private const val KEY_ENABLE_SUGGEST = "enableHistorySuggest"
    private const val KEY_AUTO_SHOW_ON_FOCUS = "autoShowOnFocus"
    private const val KEY_MAX_SUGGESTIONS = "maxSuggestions"

    private const val DEFAULT_ENABLE_SUGGEST = true
    private const val DEFAULT_AUTO_SHOW_ON_FOCUS = false
    private const val DEFAULT_MAX_SUGGESTIONS = 10

    private val LIMIT_VALUES = intArrayOf(5, 10, 15, 20)
    private val LIMIT_LABELS = arrayOf("5 条", "10 条", "15 条", "20 条")

    @Volatile
    private var appContext: Context? = null

    private fun prefs(context: Context): SharedPreferences {
        val app = context.applicationContext
        appContext = app
        return app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @JvmStatic
    fun isHistorySuggestEnabled(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_ENABLE_SUGGEST, DEFAULT_ENABLE_SUGGEST)
    }

    @JvmStatic
    fun setHistorySuggestEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLE_SUGGEST, enabled).apply()
    }

    @JvmStatic
    fun isAutoShowOnFocus(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_AUTO_SHOW_ON_FOCUS, DEFAULT_AUTO_SHOW_ON_FOCUS)
    }

    @JvmStatic
    fun setAutoShowOnFocus(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_SHOW_ON_FOCUS, enabled).apply()
    }

    @JvmStatic
    fun getMaxSuggestions(context: Context): Int {
        return normalizeLimit(prefs(context).getInt(KEY_MAX_SUGGESTIONS, DEFAULT_MAX_SUGGESTIONS))
    }

    @JvmStatic
    fun setMaxSuggestions(context: Context, max: Int) {
        prefs(context).edit().putInt(KEY_MAX_SUGGESTIONS, normalizeLimit(max)).apply()
    }

    /** Queries distinct recent non-empty remarks from bills scoped to the active book. */
    @JvmStatic
    fun querySuggestions(db: SQLiteDatabase?, prefix: String?, limit: Int): List<String> {
        return querySuggestions(null, db, prefix, limit)
    }

    /**
     * Queries distinct recent non-empty remarks from bills matching {@code prefix} inside the active
     * book selected for {@code context}.
     */
    @JvmStatic
    fun querySuggestions(
        context: Context?,
        db: SQLiteDatabase?,
        prefix: String?,
        limit: Int
    ): List<String> {
        if (db == null || limit <= 0) {
            return emptyList()
        }
        val effectiveContext = if (context != null) context.applicationContext else appContext
        if (context != null) {
            appContext = effectiveContext
        }
        val activeBookId =
            if (effectiveContext != null) {
                BookStore.getActiveBookId(effectiveContext)
            } else {
                BookStore.DEFAULT_BOOK_ID
            }
        val normalizedPrefix = prefix?.trim()?.lowercase(Locale.ROOT) ?: ""
        val results = LinkedHashSet<String>()
        db.rawQuery("SELECT raw FROM bills ORDER BY transaction_time DESC", null).use { c ->
            while (c.moveToNext() && results.size < limit) {
                val raw = c.getString(0)
                if (raw.isNullOrEmpty()) continue
                try {
                    val obj = JSONObject(raw)
                    if (!BookStore.billMatchesBook(obj, activeBookId)) continue
                    val remark = obj.optString("remarks", "").trim()
                    if (remark.isEmpty()) continue
                    if (normalizedPrefix.isEmpty() ||
                        remark.lowercase(Locale.ROOT).startsWith(normalizedPrefix)
                    ) {
                        results.add(remark)
                    }
                } catch (_: JSONException) {
                }
            }
        }
        return ArrayList(results)
    }

    @JvmStatic
    fun showSettings(a: Activity, @Suppress("UNUSED_PARAMETER") onChanged: Runnable?) {
        SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_REMARK_HISTORY)
    }

    @JvmStatic
    fun renderPage(a: Activity, ui: SettingsUi, body: LinearLayout) {
        body.addView(ui.sectionTitle("历史备注联想"))

        val switchGroup = ui.col()
        val enableBox = ui.switchRow(
            switchGroup,
            "开启历史备注联想",
            "输入备注时自动匹配并提示历史记录",
            isHistorySuggestEnabled(a),
            0
        )
        ui.gap(switchGroup, 2)
        val autoFocusBox = ui.switchRow(
            switchGroup,
            "聚焦时自动显示历史备注",
            "未输入文字时也展示最近使用过的备注",
            isAutoShowOnFocus(a),
            2
        )
        body.addView(switchGroup)

        body.addView(ui.sectionTitle("最大联想条数"))
        val initialLimitIdx = indexOfLimit(getMaxSuggestions(a))
        val selectedLimitIdx = intArrayOf(initialLimitIdx)
        body.addView(ui.radioGroup(LIMIT_LABELS, null, initialLimitIdx, selectedLimitIdx))

        body.addView(ui.sectionTitle("常用备注"))
        body.addView(
            ui.segmentedAction(
                R.drawable.setting_ref_ic_information_outline,
                "管理常用备注",
                "新增、编辑或调整手动记账常用备注预设",
                3
            ) { CommonRemarks.manage(a) }
        )

        ui.gap(body, 20)
        body.addView(
            ui.primaryButton("保存") {
                val idx = max(0, min(LIMIT_VALUES.size - 1, selectedLimitIdx[0]))
                prefs(a)
                    .edit()
                    .putBoolean(KEY_ENABLE_SUGGEST, enableBox.isChecked)
                    .putBoolean(KEY_AUTO_SHOW_ON_FOCUS, autoFocusBox.isChecked)
                    .putInt(KEY_MAX_SUGGESTIONS, LIMIT_VALUES[idx])
                    .apply()
                a.finish()
            },
            LinearLayout.LayoutParams(-1, -2)
        )
    }

    @JvmStatic
    fun exportJson(context: Context): JSONObject {
        val out = JSONObject()
        try {
            out.put(KEY_ENABLE_SUGGEST, isHistorySuggestEnabled(context))
            out.put(KEY_AUTO_SHOW_ON_FOCUS, isAutoShowOnFocus(context))
            out.put(KEY_MAX_SUGGESTIONS, getMaxSuggestions(context))
        } catch (_: JSONException) {
        }
        return out
    }

    @JvmStatic
    fun importJson(context: Context?, json: JSONObject?) {
        if (context == null || json == null) return
        val editor = prefs(context).edit()
        if (json.has(KEY_ENABLE_SUGGEST)) {
            editor.putBoolean(
                KEY_ENABLE_SUGGEST,
                json.optBoolean(KEY_ENABLE_SUGGEST, DEFAULT_ENABLE_SUGGEST)
            )
        }
        if (json.has(KEY_AUTO_SHOW_ON_FOCUS)) {
            editor.putBoolean(
                KEY_AUTO_SHOW_ON_FOCUS,
                json.optBoolean(KEY_AUTO_SHOW_ON_FOCUS, DEFAULT_AUTO_SHOW_ON_FOCUS)
            )
        }
        if (json.has(KEY_MAX_SUGGESTIONS)) {
            editor.putInt(
                KEY_MAX_SUGGESTIONS,
                normalizeLimit(json.optInt(KEY_MAX_SUGGESTIONS, DEFAULT_MAX_SUGGESTIONS))
            )
        }
        editor.apply()
    }

    private fun normalizeLimit(limit: Int): Int {
        for (value in LIMIT_VALUES) {
            if (value == limit) return value
        }
        if (limit < LIMIT_VALUES[0]) return LIMIT_VALUES[0]
        if (limit > LIMIT_VALUES[LIMIT_VALUES.size - 1]) return LIMIT_VALUES[LIMIT_VALUES.size - 1]
        return DEFAULT_MAX_SUGGESTIONS
    }

    private fun indexOfLimit(limit: Int): Int {
        for (i in LIMIT_VALUES.indices) {
            if (LIMIT_VALUES[i] == limit) return i
        }
        return 1
    }
}
