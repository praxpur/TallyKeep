package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.widget.LinearLayout
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/** SharedPreferences-backed configuration for home screen app widget data and quick entry behavior. */
object WidgetDataConfig {
    const val PREFS_NAME = "widget_data_config"

    const val ACTION_MANUAL = "manual"
    const val ACTION_VOICE = "voice"
    const val ACTION_AUTO = "auto"

    private const val KEY_HIDE_AMOUNTS = "hideAmounts"
    private const val KEY_INCLUDE_TRANSFERS = "includeTransfers"
    private const val KEY_SHOW_BUDGET_PROGRESS = "showBudgetProgress"
    private const val KEY_QUICK_ENTRY_ACTION = "quickEntryAction"
    private const val KEY_SELECTED_BOOK_ID = "selectedBookId"

    private val ACTION_VALUES = arrayOf(ACTION_MANUAL, ACTION_VOICE, ACTION_AUTO)
    private val ACTION_LABELS = arrayOf("手动记账", "语音记账", "自动记账")

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @JvmStatic
    fun isHideAmounts(context: Context?): Boolean {
        return context != null && prefs(context).getBoolean(KEY_HIDE_AMOUNTS, false)
    }

    @JvmStatic
    fun setHideAmounts(context: Context?, value: Boolean) {
        if (context == null) return
        prefs(context).edit().putBoolean(KEY_HIDE_AMOUNTS, value).apply()
    }

    @JvmStatic
    fun isIncludeTransfers(context: Context?): Boolean {
        return context != null && prefs(context).getBoolean(KEY_INCLUDE_TRANSFERS, false)
    }

    @JvmStatic
    fun setIncludeTransfers(context: Context?, value: Boolean) {
        if (context == null) return
        prefs(context).edit().putBoolean(KEY_INCLUDE_TRANSFERS, value).apply()
    }

    @JvmStatic
    fun isShowBudgetProgress(context: Context?): Boolean {
        return context == null || prefs(context).getBoolean(KEY_SHOW_BUDGET_PROGRESS, true)
    }

    @JvmStatic
    fun setShowBudgetProgress(context: Context?, value: Boolean) {
        if (context == null) return
        prefs(context).edit().putBoolean(KEY_SHOW_BUDGET_PROGRESS, value).apply()
    }

    @JvmStatic
    fun getQuickEntryAction(context: Context?): String {
        if (context == null) return ACTION_MANUAL
        return normalizeAction(prefs(context).getString(KEY_QUICK_ENTRY_ACTION, ACTION_MANUAL))
    }

    @JvmStatic
    fun setQuickEntryAction(context: Context?, action: String?) {
        if (context == null) return
        prefs(context).edit().putString(KEY_QUICK_ENTRY_ACTION, normalizeAction(action)).apply()
    }

    @JvmStatic
    fun getSelectedBookId(context: Context?): String {
        if (context == null) return ""
        val id = prefs(context).getString(KEY_SELECTED_BOOK_ID, "")
        return id?.trim() ?: ""
    }

    @JvmStatic
    fun setSelectedBookId(context: Context?, bookId: String?) {
        if (context == null) return
        prefs(context).edit().putString(KEY_SELECTED_BOOK_ID, bookId?.trim() ?: "").apply()
    }

    @JvmStatic
    fun exportJson(context: Context?): JSONObject {
        val out = JSONObject()
        if (context == null) return out
        try {
            out.put(KEY_HIDE_AMOUNTS, isHideAmounts(context))
            out.put(KEY_INCLUDE_TRANSFERS, isIncludeTransfers(context))
            out.put(KEY_SHOW_BUDGET_PROGRESS, isShowBudgetProgress(context))
            out.put(KEY_QUICK_ENTRY_ACTION, getQuickEntryAction(context))
            out.put(KEY_SELECTED_BOOK_ID, getSelectedBookId(context))
        } catch (_: JSONException) {
        }
        return out
    }

    @JvmStatic
    fun importJson(context: Context?, json: JSONObject?) {
        if (context == null || json == null) return
        val editor = prefs(context).edit()
        if (json.has(KEY_HIDE_AMOUNTS)) {
            val hide = json.optBoolean(KEY_HIDE_AMOUNTS, false)
            editor.putBoolean(KEY_HIDE_AMOUNTS, hide)
            context.applicationContext
                .getSharedPreferences("widget_settings", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("hide_amounts", hide)
                .apply()
        }
        if (json.has(KEY_INCLUDE_TRANSFERS)) {
            editor.putBoolean(KEY_INCLUDE_TRANSFERS, json.optBoolean(KEY_INCLUDE_TRANSFERS, false))
        }
        if (json.has(KEY_SHOW_BUDGET_PROGRESS)) {
            editor.putBoolean(KEY_SHOW_BUDGET_PROGRESS, json.optBoolean(KEY_SHOW_BUDGET_PROGRESS, true))
        }
        if (json.has(KEY_QUICK_ENTRY_ACTION)) {
            editor.putString(KEY_QUICK_ENTRY_ACTION, normalizeAction(json.optString(KEY_QUICK_ENTRY_ACTION, ACTION_MANUAL)))
        }
        if (json.has(KEY_SELECTED_BOOK_ID)) {
            val bookId = json.optString(KEY_SELECTED_BOOK_ID, "")
            editor.putString(KEY_SELECTED_BOOK_ID, bookId.trim())
        }
        editor.apply()
        LedgerWidgets.refreshAllAsync(context)
    }

    @JvmStatic
    fun show(a: Activity?, @Suppress("UNUSED_PARAMETER") onChanged: Runnable?) {
        if (a == null || a.isFinishing) return
        SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_WIDGET_DATA)
    }

    @JvmStatic
    fun renderPage(a: Activity, ui: SettingsUi, body: LinearLayout) {
        body.addView(ui.sectionTitle("数据与隐私"))

        val switchGroup = ui.col()
        val hideAmountsBox = ui.switchRow(switchGroup, "隐藏小组件金额", "金额数值以脱敏符号展示", isHideAmounts(a), 0)
        ui.gap(switchGroup, 2)
        val includeTransfersBox = ui.switchRow(switchGroup, "收支统计包含转账", "小组件收支汇总计入账户互转", isIncludeTransfers(a), 1)
        ui.gap(switchGroup, 2)
        val showBudgetBox = ui.switchRow(switchGroup, "显示本月预算进度", "在桌面小组件展示当月预算完成度", isShowBudgetProgress(a), 2)
        body.addView(switchGroup)

        body.addView(ui.sectionTitle("关联账本"))
        val bookIds = ArrayList<String>()
        val bookLabels = ArrayList<String>()
        bookIds.add("")
        bookLabels.add("跟随当前账本")
        val ledger = Ledger(a)
        try {
            val books = BookStore.list(ledger.readableDatabase, false)
            for (book in books) {
                bookIds.add(book.id)
                bookLabels.add(book.name)
            }
        } catch (_: Exception) {
        } finally {
            ledger.close()
        }

        val savedBookId = getSelectedBookId(a)
        val bookSelection = max(0, bookIds.indexOf(savedBookId))
        val selectedBookIdx = intArrayOf(bookSelection)
        body.addView(ui.radioGroup(bookLabels.toTypedArray(), null, bookSelection, selectedBookIdx))

        body.addView(ui.sectionTitle("快速记账动作"))
        val initialActionIdx = indexOfAction(getQuickEntryAction(a))
        val selectedActionIdx = intArrayOf(initialActionIdx)
        body.addView(
            ui.toggleGroup(ACTION_LABELS, initialActionIdx, selectedActionIdx),
            LinearLayout.LayoutParams(-1, -2)
        )

        ui.gap(body, 20)
        body.addView(
            ui.primaryButton("保存") {
                val bookIdx = max(0, min(bookIds.size - 1, selectedBookIdx[0]))
                val actionIdx = max(0, min(ACTION_VALUES.size - 1, selectedActionIdx[0]))
                val hide = hideAmountsBox.isChecked
                prefs(a).edit()
                    .putBoolean(KEY_HIDE_AMOUNTS, hide)
                    .putBoolean(KEY_INCLUDE_TRANSFERS, includeTransfersBox.isChecked)
                    .putBoolean(KEY_SHOW_BUDGET_PROGRESS, showBudgetBox.isChecked)
                    .putString(KEY_SELECTED_BOOK_ID, bookIds[bookIdx])
                    .putString(KEY_QUICK_ENTRY_ACTION, ACTION_VALUES[actionIdx])
                    .apply()
                a.getSharedPreferences("widget_settings", Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean("hide_amounts", hide)
                    .apply()
                LedgerWidgets.refreshAllAsync(a)
                a.finish()
            },
            LinearLayout.LayoutParams(-1, -2)
        )
    }

    private fun normalizeAction(raw: String?): String {
        for (value in ACTION_VALUES) {
            if (value == raw) return value
        }
        return ACTION_MANUAL
    }

    private fun indexOfAction(action: String): Int {
        for (i in ACTION_VALUES.indices) {
            if (ACTION_VALUES[i] == action) return i
        }
        return 0
    }
}
