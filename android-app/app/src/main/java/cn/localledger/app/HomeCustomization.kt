package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/** SharedPreferences-backed home page module ordering, visibility, and recent-item limit. */
object HomeCustomization {
    const val PREFS_NAME = "home_customization"

    const val MODULE_SUMMARY = "summary"
    const val MODULE_CALENDAR = "calendar"
    const val MODULE_RECENT = "recent"
    const val MODULE_BUDGET = "budget"
    const val DEFAULT_MODULE_ORDER = "summary,calendar,recent,budget"
    const val DEFAULT_RECENT_LIMIT = 4

    private const val KEY_MODULE_ORDER = "moduleOrder"
    private const val KEY_SHOW_CALENDAR_CARD = "showCalendarCard"
    private const val KEY_SHOW_BUDGET_CARD = "showBudgetCard"
    private const val KEY_HIDE_BUDGET_MORE = "hideBudgetMore"
    private const val KEY_SHOW_QUICK_ENTRY = "showQuickEntry"
    private const val KEY_RECENT_LIMIT = "recentLimit"

    private val ALL_MODULES = listOf(MODULE_SUMMARY, MODULE_CALENDAR, MODULE_RECENT, MODULE_BUDGET)
    private val RECENT_LIMIT_VALUES = intArrayOf(4, 6, 10, 20)
    private val RECENT_LIMIT_LABELS = arrayOf("4 条", "6 条", "10 条", "20 条")

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @JvmStatic
    fun getModuleOrder(context: Context): String {
        return normalizeOrder(prefs(context).getString(KEY_MODULE_ORDER, DEFAULT_MODULE_ORDER))
    }

    @JvmStatic
    fun getModuleOrderList(context: Context): List<String> {
        return parseOrderList(getModuleOrder(context))
    }

    @JvmStatic
    fun setModuleOrder(context: Context, order: String?) {
        prefs(context).edit().putString(KEY_MODULE_ORDER, normalizeOrder(order)).apply()
    }

    @JvmStatic
    fun setModuleOrderList(context: Context, modules: List<String>?) {
        if (modules == null || modules.isEmpty()) {
            setModuleOrder(context, DEFAULT_MODULE_ORDER)
            return
        }
        setModuleOrder(context, joinOrder(modules))
    }

    @JvmStatic
    fun isShowCalendarCard(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHOW_CALENDAR_CARD, true)
    }

    @JvmStatic
    fun setShowCalendarCard(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_CALENDAR_CARD, value).apply()
    }

    @JvmStatic
    fun isShowBudgetCard(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHOW_BUDGET_CARD, true)
    }

    @JvmStatic
    fun setShowBudgetCard(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_BUDGET_CARD, value).apply()
    }

    @JvmStatic
    fun isHideBudgetMore(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_HIDE_BUDGET_MORE, false)
    }

    @JvmStatic
    fun setHideBudgetMore(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_HIDE_BUDGET_MORE, value).apply()
    }

    @JvmStatic
    fun isShowQuickEntry(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHOW_QUICK_ENTRY, false)
    }

    @JvmStatic
    fun setShowQuickEntry(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_QUICK_ENTRY, value).apply()
    }

    @JvmStatic
    fun getRecentLimit(context: Context): Int {
        return normalizeRecentLimit(prefs(context).getInt(KEY_RECENT_LIMIT, DEFAULT_RECENT_LIMIT))
    }

    @JvmStatic
    fun setRecentLimit(context: Context, limit: Int) {
        prefs(context).edit().putInt(KEY_RECENT_LIMIT, normalizeRecentLimit(limit)).apply()
    }

    @JvmStatic
    fun getModuleLabel(module: String?): String {
        return when (module) {
            MODULE_SUMMARY -> "收支概览"
            MODULE_CALENDAR -> "日历视图"
            MODULE_RECENT -> "最近明细"
            MODULE_BUDGET -> "预算进度"
            else -> module ?: ""
        }
    }

    @JvmStatic
    fun exportJson(context: Context): JSONObject {
        val out = JSONObject()
        try {
            out.put(KEY_MODULE_ORDER, getModuleOrder(context))
            out.put(KEY_SHOW_CALENDAR_CARD, isShowCalendarCard(context))
            out.put(KEY_SHOW_BUDGET_CARD, isShowBudgetCard(context))
            out.put(KEY_HIDE_BUDGET_MORE, isHideBudgetMore(context))
            out.put(KEY_SHOW_QUICK_ENTRY, isShowQuickEntry(context))
            out.put(KEY_RECENT_LIMIT, getRecentLimit(context))
        } catch (_: JSONException) {
        }
        return out
    }

    @JvmStatic
    fun importJson(context: Context?, json: JSONObject?) {
        if (context == null || json == null) return
        val editor = prefs(context).edit()
        if (json.has(KEY_MODULE_ORDER)) {
            editor.putString(KEY_MODULE_ORDER, normalizeOrder(json.optString(KEY_MODULE_ORDER, DEFAULT_MODULE_ORDER)))
        }
        if (json.has(KEY_SHOW_CALENDAR_CARD)) {
            editor.putBoolean(KEY_SHOW_CALENDAR_CARD, json.optBoolean(KEY_SHOW_CALENDAR_CARD, true))
        }
        if (json.has(KEY_SHOW_BUDGET_CARD)) {
            editor.putBoolean(KEY_SHOW_BUDGET_CARD, json.optBoolean(KEY_SHOW_BUDGET_CARD, true))
        }
        if (json.has(KEY_HIDE_BUDGET_MORE)) {
            editor.putBoolean(KEY_HIDE_BUDGET_MORE, json.optBoolean(KEY_HIDE_BUDGET_MORE, false))
        }
        if (json.has(KEY_SHOW_QUICK_ENTRY)) {
            editor.putBoolean(KEY_SHOW_QUICK_ENTRY, json.optBoolean(KEY_SHOW_QUICK_ENTRY, false))
        }
        if (json.has(KEY_RECENT_LIMIT)) {
            editor.putInt(KEY_RECENT_LIMIT, normalizeRecentLimit(json.optInt(KEY_RECENT_LIMIT, DEFAULT_RECENT_LIMIT)))
        }
        editor.apply()
    }

    @JvmStatic
    fun show(a: Activity, @Suppress("UNUSED_PARAMETER") onChanged: Runnable?) {
        SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_HOME_CUSTOMIZATION)
    }

    @JvmStatic
    fun renderPage(a: Activity, ui: SettingsUi, body: LinearLayout) {
        body.addView(ui.sectionTitle("首页模块顺序"))

        val workingOrder = ArrayList(getModuleOrderList(a))
        val orderContainer = ui.col()
        body.addView(orderContainer)
        renderOrderRows(a, ui, orderContainer, workingOrder)

        body.addView(ui.sectionTitle("显示选项"))
        val switchGroup = ui.col()
        val showCalendar = ui.switchRow(switchGroup, "显示日历卡片", "首页展示每日收支日历摘要", isShowCalendarCard(a), 0)
        ui.gap(switchGroup, 2)
        val showBudget = ui.switchRow(switchGroup, "显示预算卡片", "首页展示预算与目标进度", isShowBudgetCard(a), 1)
        ui.gap(switchGroup, 2)
        val hideBudgetMore = ui.switchRow(switchGroup, "隐藏「更多预算」按钮", "隐藏后可通过长按预算进入更多预算界面", isHideBudgetMore(a), 1)
        ui.gap(switchGroup, 2)
        val showQuickEntry = ui.switchRow(switchGroup, "显示快捷记账入口", "首页顶部提供快速记账胶囊按钮", isShowQuickEntry(a), 2)
        body.addView(switchGroup)

        body.addView(ui.sectionTitle("最近明细显示数量"))
        val initialLimitIdx = indexOfRecentLimit(getRecentLimit(a))
        val selectedLimitIdx = intArrayOf(initialLimitIdx)
        body.addView(
            ui.toggleGroup(RECENT_LIMIT_LABELS, initialLimitIdx, selectedLimitIdx),
            LinearLayout.LayoutParams(-1, -2)
        )

        ui.gap(body, 20)
        body.addView(
            ui.primaryButton("保存") {
                val limitIdx = max(0, min(RECENT_LIMIT_VALUES.size - 1, selectedLimitIdx[0]))
                prefs(a).edit()
                    .putString(KEY_MODULE_ORDER, joinOrder(workingOrder))
                    .putBoolean(KEY_SHOW_CALENDAR_CARD, showCalendar.isChecked)
                    .putBoolean(KEY_SHOW_BUDGET_CARD, showBudget.isChecked)
                    .putBoolean(KEY_HIDE_BUDGET_MORE, hideBudgetMore.isChecked)
                    .putBoolean(KEY_SHOW_QUICK_ENTRY, showQuickEntry.isChecked)
                    .putInt(KEY_RECENT_LIMIT, RECENT_LIMIT_VALUES[limitIdx])
                    .apply()
                a.finish()
            },
            LinearLayout.LayoutParams(-1, -2)
        )
    }

    private fun styleMoveChip(chip: TextView, ui: SettingsUi, enabled: Boolean) {
        val bg = if (enabled) (if (ui.dark) 0xFF184974.toInt() else 0xFFD1E4FF.toInt()) else BudgetUiKit.surfaceHighColor(ui)
        val fg = if (enabled) (if (ui.dark) 0xFFD1E4FF.toInt() else 0xFF184974.toInt()) else BudgetUiKit.outlineColor(ui)
        chip.setTextColor(fg)
        chip.background = ui.shape(bg, 16f)
        chip.gravity = Gravity.CENTER
        chip.minimumWidth = ui.dp(34f)
        chip.minimumHeight = ui.dp(32f)
        chip.isEnabled = enabled
    }

    private fun renderOrderRows(a: Activity, ui: SettingsUi, container: LinearLayout, order: MutableList<String>) {
        container.removeAllViews()
        val count = order.size
        for (i in 0 until count) {
            val mode = when {
                count == 1 -> 3
                i == 0 -> 0
                i == count - 1 -> 2
                else -> 1
            }
            val row = ui.row()
            row.minimumHeight = ui.dp(56f)
            ui.pad(row, 16, 10, 12, 10)
            row.background = ui.segmentedShape(ui.surface, mode)

            val name = ui.label("${i + 1}. ${getModuleLabel(order[i])}", 14, ui.text, false)
            row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))

            val up = ui.label("↑", 13, ui.accent, true)
            styleMoveChip(up, ui, i > 0)
            up.setOnClickListener {
                val moved = order.removeAt(i)
                order.add(i - 1, moved)
                renderOrderRows(a, ui, container, order)
            }
            row.addView(up, LinearLayout.LayoutParams(ui.dp(34f), ui.dp(32f)))

            val down = ui.label("↓", 13, ui.accent, true)
            styleMoveChip(down, ui, i < count - 1)
            val dlp = LinearLayout.LayoutParams(ui.dp(34f), ui.dp(32f))
            dlp.leftMargin = ui.dp(6f)
            down.setOnClickListener {
                val moved = order.removeAt(i)
                order.add(i + 1, moved)
                renderOrderRows(a, ui, container, order)
            }
            row.addView(down, dlp)

            container.addView(row)
            if (i < count - 1) {
                ui.gap(container, 2)
            }
        }
    }

    private fun normalizeOrder(raw: String?): String {
        return joinOrder(parseOrderList(raw))
    }

    private fun parseOrderList(raw: String?): List<String> {
        val seen = LinkedHashSet<String>()
        if (raw != null && raw.trim().isNotEmpty()) {
            for (part in raw.split(",")) {
                val key = part.trim()
                if (ALL_MODULES.contains(key)) {
                    seen.add(key)
                }
            }
        }
        for (module in ALL_MODULES) {
            seen.add(module)
        }
        return ArrayList(seen)
    }

    private fun joinOrder(modules: List<String>): String {
        return modules.joinToString(",")
    }

    private fun normalizeRecentLimit(limit: Int): Int {
        for (value in RECENT_LIMIT_VALUES) {
            if (value == limit) return value
        }
        return DEFAULT_RECENT_LIMIT
    }

    private fun indexOfRecentLimit(limit: Int): Int {
        for (i in RECENT_LIMIT_VALUES.indices) {
            if (RECENT_LIMIT_VALUES[i] == limit) return i
        }
        return 0
    }
}
