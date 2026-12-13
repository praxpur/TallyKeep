package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.widget.LinearLayout
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/** SharedPreferences-backed report configuration and settings dialog. */
object ReportSettings {
    const val PREFS_NAME = "report_settings"

    private const val KEY_EXCLUDE_DUPLICATES = "excludeDuplicates"
    private const val KEY_INCLUDE_REFUNDS = "includeRefunds"
    private const val KEY_DEFAULT_PERIOD = "defaultPeriod"
    private const val KEY_SHOW_ZERO_BALANCE_DAYS = "showZeroBalanceDays"
    private const val KEY_RANKING_LIMIT = "rankingLimit"

    private val PERIOD_VALUES = arrayOf("week", "month", "year")
    private val PERIOD_LABELS = arrayOf("每周", "每月", "每年")
    private val LIMIT_VALUES = intArrayOf(0, 10, 20, 50)
    private val LIMIT_LABELS = arrayOf("全部", "前 10 项", "前 20 项", "前 50 项")

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @JvmStatic
    fun isExcludeDuplicates(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_EXCLUDE_DUPLICATES, false)
    }

    @JvmStatic
    fun setExcludeDuplicates(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_EXCLUDE_DUPLICATES, value).apply()
    }

    @JvmStatic
    fun isIncludeRefunds(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_INCLUDE_REFUNDS, true)
    }

    @JvmStatic
    fun setIncludeRefunds(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_INCLUDE_REFUNDS, value).apply()
    }

    @JvmStatic
    fun getDefaultPeriod(context: Context): String {
        val raw = prefs(context).getString(KEY_DEFAULT_PERIOD, "month")
        return normalizePeriod(raw)
    }

    @JvmStatic
    fun setDefaultPeriod(context: Context, period: String?) {
        prefs(context).edit().putString(KEY_DEFAULT_PERIOD, normalizePeriod(period)).apply()
    }

    @JvmStatic
    fun isShowZeroBalanceDays(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHOW_ZERO_BALANCE_DAYS, false)
    }

    @JvmStatic
    fun setShowZeroBalanceDays(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_ZERO_BALANCE_DAYS, value).apply()
    }

    @JvmStatic
    fun getRankingLimit(context: Context): Int {
        return max(0, prefs(context).getInt(KEY_RANKING_LIMIT, 0))
    }

    @JvmStatic
    fun setRankingLimit(context: Context, limit: Int) {
        prefs(context).edit().putInt(KEY_RANKING_LIMIT, max(0, limit)).apply()
    }

    @JvmStatic
    fun exportJson(context: Context): JSONObject {
        val out = JSONObject()
        try {
            out.put(KEY_EXCLUDE_DUPLICATES, isExcludeDuplicates(context))
            out.put(KEY_INCLUDE_REFUNDS, isIncludeRefunds(context))
            out.put(KEY_DEFAULT_PERIOD, getDefaultPeriod(context))
            out.put(KEY_SHOW_ZERO_BALANCE_DAYS, isShowZeroBalanceDays(context))
            out.put(KEY_RANKING_LIMIT, getRankingLimit(context))
        } catch (_: JSONException) {
        }
        return out
    }

    @JvmStatic
    fun importJson(context: Context?, json: JSONObject?) {
        if (context == null || json == null) return
        val editor = prefs(context).edit()
        if (json.has(KEY_EXCLUDE_DUPLICATES)) {
            editor.putBoolean(KEY_EXCLUDE_DUPLICATES, json.optBoolean(KEY_EXCLUDE_DUPLICATES, false))
        }
        if (json.has(KEY_INCLUDE_REFUNDS)) {
            editor.putBoolean(KEY_INCLUDE_REFUNDS, json.optBoolean(KEY_INCLUDE_REFUNDS, true))
        }
        if (json.has(KEY_DEFAULT_PERIOD)) {
            editor.putString(KEY_DEFAULT_PERIOD, normalizePeriod(json.optString(KEY_DEFAULT_PERIOD, "month")))
        }
        if (json.has(KEY_SHOW_ZERO_BALANCE_DAYS)) {
            editor.putBoolean(KEY_SHOW_ZERO_BALANCE_DAYS, json.optBoolean(KEY_SHOW_ZERO_BALANCE_DAYS, false))
        }
        if (json.has(KEY_RANKING_LIMIT)) {
            editor.putInt(KEY_RANKING_LIMIT, max(0, json.optInt(KEY_RANKING_LIMIT, 0)))
        }
        editor.apply()
    }

    @JvmStatic
    fun show(a: Activity, @Suppress("UNUSED_PARAMETER") onChanged: Runnable?) {
        SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_REPORT_SETTINGS)
    }

    @JvmStatic
    fun renderPage(a: Activity, ui: SettingsUi, body: LinearLayout) {
        body.addView(ui.sectionTitle("统计选项"))

        val switchGroup = ui.col()
        val excludeDup = ui.switchRow(
            switchGroup,
            "排除重复账单",
            "自动过滤标记为疑似重复的账单记录",
            isExcludeDuplicates(a),
            0
        )
        ui.gap(switchGroup, 2)
        val includeRefunds = ui.switchRow(
            switchGroup,
            "统计包含退款抵扣",
            "按净支出（原支出减去关联退款）汇总分类金额",
            isIncludeRefunds(a),
            1
        )
        ui.gap(switchGroup, 2)
        val showZeroDays = ui.switchRow(
            switchGroup,
            "日收支差显示零收支日期",
            "每日收支明细中保留无收支发生的日期",
            isShowZeroBalanceDays(a),
            2
        )
        body.addView(switchGroup)

        body.addView(ui.sectionTitle("默认统计周期"))
        val initialPeriodIdx = indexOfPeriod(getDefaultPeriod(a))
        val selectedPeriodIdx = intArrayOf(initialPeriodIdx)
        body.addView(
            ui.toggleGroup(PERIOD_LABELS, initialPeriodIdx, selectedPeriodIdx),
            LinearLayout.LayoutParams(-1, -2)
        )

        body.addView(ui.sectionTitle("分类排行显示数量"))
        val initialLimitIdx = indexOfLimit(getRankingLimit(a))
        val selectedLimitIdx = intArrayOf(initialLimitIdx)
        body.addView(ui.radioGroup(LIMIT_LABELS, null, initialLimitIdx, selectedLimitIdx))

        ui.gap(body, 20)
        body.addView(
            ui.primaryButton("保存") {
                val pIdx = max(0, min(PERIOD_VALUES.size - 1, selectedPeriodIdx[0]))
                val lIdx = max(0, min(LIMIT_VALUES.size - 1, selectedLimitIdx[0]))
                prefs(a).edit()
                    .putBoolean(KEY_EXCLUDE_DUPLICATES, excludeDup.isChecked)
                    .putBoolean(KEY_INCLUDE_REFUNDS, includeRefunds.isChecked)
                    .putBoolean(KEY_SHOW_ZERO_BALANCE_DAYS, showZeroDays.isChecked)
                    .putString(KEY_DEFAULT_PERIOD, PERIOD_VALUES[pIdx])
                    .putInt(KEY_RANKING_LIMIT, LIMIT_VALUES[lIdx])
                    .apply()
                a.finish()
            },
            LinearLayout.LayoutParams(-1, -2)
        )
    }

    private fun normalizePeriod(raw: String?): String {
        return if (raw == "week" || raw == "month" || raw == "year") raw else "month"
    }

    private fun indexOfPeriod(period: String): Int {
        for (i in PERIOD_VALUES.indices) {
            if (PERIOD_VALUES[i] == period) return i
        }
        return 1
    }

    private fun indexOfLimit(limit: Int): Int {
        for (i in LIMIT_VALUES.indices) {
            if (LIMIT_VALUES[i] == limit) return i
        }
        return 0
    }
}
