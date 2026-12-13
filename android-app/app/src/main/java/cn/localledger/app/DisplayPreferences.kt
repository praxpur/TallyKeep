package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.widget.LinearLayout
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** SharedPreferences-backed bottom navigation order/visibility, detail list style, and font scale. */
object DisplayPreferences {
    const val PREFS_NAME = "display_preferences"

    const val BAR_HOME_ACCOUNT_REPORT = "home_account_report"
    const val BAR_HOME_REPORT_ACCOUNT = "home_report_account"
    const val BAR_ACCOUNT_HOME_REPORT = "account_home_report"

    const val STYLE_STANDARD = "standard"
    const val STYLE_COMPACT = "compact"
    const val STYLE_CARD = "card"

    private const val KEY_BOTTOM_BAR_ORDER = "bottomBarOrder"
    private const val KEY_SHOW_BOTTOM_BAR = "showBottomBar"
    private const val KEY_DETAIL_STYLE = "detailStyle"
    private const val KEY_SHOW_ACCOUNT_IN_LIST = "showAccountInList"
    private const val KEY_SHOW_TIME_IN_LIST = "showTimeInList"
    private const val KEY_FONT_SCALE = "fontScale"

    private val BAR_ORDER_VALUES = arrayOf(BAR_HOME_ACCOUNT_REPORT, BAR_HOME_REPORT_ACCOUNT, BAR_ACCOUNT_HOME_REPORT)
    private val BAR_ORDER_LABELS = arrayOf("首页 · 账户 · 报表", "首页 · 报表 · 账户", "账户 · 首页 · 报表")

    private val DETAIL_STYLE_VALUES = arrayOf(STYLE_STANDARD, STYLE_COMPACT, STYLE_CARD)
    private val DETAIL_STYLE_LABELS = arrayOf("标准", "紧凑", "卡片")

    private val FONT_SCALE_VALUES = floatArrayOf(0.85f, 1.0f, 1.15f, 1.3f)
    private val FONT_SCALE_LABELS = arrayOf("较小 85%", "标准 100%", "较大 115%", "特大 130%")

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @JvmStatic
    fun getBottomBarOrder(context: Context): String {
        return normalizeBarOrder(prefs(context).getString(KEY_BOTTOM_BAR_ORDER, BAR_HOME_ACCOUNT_REPORT))
    }

    @JvmStatic
    fun setBottomBarOrder(context: Context, order: String?) {
        prefs(context).edit().putString(KEY_BOTTOM_BAR_ORDER, normalizeBarOrder(order)).apply()
    }

    @JvmStatic
    fun isShowBottomBar(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHOW_BOTTOM_BAR, true)
    }

    @JvmStatic
    fun setShowBottomBar(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_BOTTOM_BAR, value).apply()
    }

    @JvmStatic
    fun getDetailStyle(context: Context): String {
        return normalizeDetailStyle(prefs(context).getString(KEY_DETAIL_STYLE, STYLE_STANDARD))
    }

    @JvmStatic
    fun setDetailStyle(context: Context, style: String?) {
        prefs(context).edit().putString(KEY_DETAIL_STYLE, normalizeDetailStyle(style)).apply()
    }

    @JvmStatic
    fun isShowAccountInList(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHOW_ACCOUNT_IN_LIST, true)
    }

    @JvmStatic
    fun setShowAccountInList(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_ACCOUNT_IN_LIST, value).apply()
    }

    @JvmStatic
    fun isShowTimeInList(context: Context): Boolean {
        return prefs(context).getBoolean(KEY_SHOW_TIME_IN_LIST, true)
    }

    @JvmStatic
    fun setShowTimeInList(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_TIME_IN_LIST, value).apply()
    }

    @JvmStatic
    fun getFontScale(context: Context): Float {
        return normalizeFontScale(prefs(context).getFloat(KEY_FONT_SCALE, 1.0f))
    }

    @JvmStatic
    fun setFontScale(context: Context, scale: Float) {
        prefs(context).edit().putFloat(KEY_FONT_SCALE, normalizeFontScale(scale)).apply()
    }

    @JvmStatic
    fun exportJson(context: Context): JSONObject {
        val out = JSONObject()
        try {
            out.put(KEY_BOTTOM_BAR_ORDER, getBottomBarOrder(context))
            out.put(KEY_SHOW_BOTTOM_BAR, isShowBottomBar(context))
            out.put(KEY_DETAIL_STYLE, getDetailStyle(context))
            out.put(KEY_SHOW_ACCOUNT_IN_LIST, isShowAccountInList(context))
            out.put(KEY_SHOW_TIME_IN_LIST, isShowTimeInList(context))
            out.put(KEY_FONT_SCALE, getFontScale(context).toDouble())
        } catch (_: JSONException) {
        }
        return out
    }

    @JvmStatic
    fun importJson(context: Context?, json: JSONObject?) {
        if (context == null || json == null) return
        val editor = prefs(context).edit()
        if (json.has(KEY_BOTTOM_BAR_ORDER)) {
            editor.putString(KEY_BOTTOM_BAR_ORDER, normalizeBarOrder(json.optString(KEY_BOTTOM_BAR_ORDER, BAR_HOME_ACCOUNT_REPORT)))
        }
        if (json.has(KEY_SHOW_BOTTOM_BAR)) {
            editor.putBoolean(KEY_SHOW_BOTTOM_BAR, json.optBoolean(KEY_SHOW_BOTTOM_BAR, true))
        }
        if (json.has(KEY_DETAIL_STYLE)) {
            editor.putString(KEY_DETAIL_STYLE, normalizeDetailStyle(json.optString(KEY_DETAIL_STYLE, STYLE_STANDARD)))
        }
        if (json.has(KEY_SHOW_ACCOUNT_IN_LIST)) {
            editor.putBoolean(KEY_SHOW_ACCOUNT_IN_LIST, json.optBoolean(KEY_SHOW_ACCOUNT_IN_LIST, true))
        }
        if (json.has(KEY_SHOW_TIME_IN_LIST)) {
            editor.putBoolean(KEY_SHOW_TIME_IN_LIST, json.optBoolean(KEY_SHOW_TIME_IN_LIST, true))
        }
        if (json.has(KEY_FONT_SCALE)) {
            editor.putFloat(KEY_FONT_SCALE, normalizeFontScale(json.optDouble(KEY_FONT_SCALE, 1.0).toFloat()))
        }
        editor.apply()
    }

    @JvmStatic
    fun show(a: Activity, @Suppress("UNUSED_PARAMETER") onChanged: Runnable?) {
        SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_DISPLAY_PREFERENCES)
    }

    @JvmStatic
    fun renderPage(a: Activity, ui: SettingsUi, body: LinearLayout) {
        body.addView(ui.sectionTitle("底部导航栏"))
        val barOrderLabel = ui.label("导航栏顺序", 12, ui.muted, false)
        ui.pad(barOrderLabel, 8, 0, 8, 6)
        body.addView(barOrderLabel)

        val prevBarOrder = getBottomBarOrder(a)
        val initialBarIdx = indexOfBarOrder(prevBarOrder)
        val selectedBarIdx = intArrayOf(initialBarIdx)
        body.addView(ui.radioGroup(BAR_ORDER_LABELS, null, initialBarIdx, selectedBarIdx))

        ui.gap(body, 10)
        val prevShowBottomBar = isShowBottomBar(a)
        val showBottomBar = ui.switchRow(body, "显示底部导航栏", "关闭后可通过侧滑菜单切换页面", prevShowBottomBar, 3)

        body.addView(ui.sectionTitle("明细展示"))
        val styleLabel = ui.label("明细列表样式", 12, ui.muted, false)
        ui.pad(styleLabel, 8, 0, 8, 6)
        body.addView(styleLabel)

        val initialStyleIdx = indexOfDetailStyle(getDetailStyle(a))
        val selectedStyleIdx = intArrayOf(initialStyleIdx)
        body.addView(
            ui.toggleGroup(DETAIL_STYLE_LABELS, initialStyleIdx, selectedStyleIdx),
            LinearLayout.LayoutParams(-1, -2)
        )

        ui.gap(body, 10)
        val detailSwitchGroup = ui.col()
        val showAccount = ui.switchRow(detailSwitchGroup, "明细列表显示账户", "在账单副标题中展示支付账户", isShowAccountInList(a), 0)
        ui.gap(detailSwitchGroup, 2)
        val showTime = ui.switchRow(detailSwitchGroup, "明细列表显示时间", "在账单条目中展示记账时分", isShowTimeInList(a), 2)
        body.addView(detailSwitchGroup)

        body.addView(ui.sectionTitle("字体缩放"))
        val prevScale = getFontScale(a)
        val initialFontIdx = indexOfFontScale(prevScale)
        val selectedFontIdx = intArrayOf(initialFontIdx)
        body.addView(
            ui.radioGroup(
                FONT_SCALE_LABELS,
                arrayOf("紧凑排版，显示更多内容", "默认 100% 比例", "清晰易读", "适合大字偏好"),
                initialFontIdx,
                selectedFontIdx
            )
        )

        ui.gap(body, 20)
        body.addView(
            ui.primaryButton("保存") {
                val barIdx = max(0, min(BAR_ORDER_VALUES.size - 1, selectedBarIdx[0]))
                val styleIdx = max(0, min(DETAIL_STYLE_VALUES.size - 1, selectedStyleIdx[0]))
                val fontIdx = max(0, min(FONT_SCALE_VALUES.size - 1, selectedFontIdx[0]))
                val nextBarOrder = BAR_ORDER_VALUES[barIdx]
                val nextShowBottomBar = showBottomBar.isChecked
                val nextScale = FONT_SCALE_VALUES[fontIdx]
                prefs(a).edit()
                    .putString(KEY_BOTTOM_BAR_ORDER, nextBarOrder)
                    .putBoolean(KEY_SHOW_BOTTOM_BAR, nextShowBottomBar)
                    .putString(KEY_DETAIL_STYLE, DETAIL_STYLE_VALUES[styleIdx])
                    .putBoolean(KEY_SHOW_ACCOUNT_IN_LIST, showAccount.isChecked)
                    .putBoolean(KEY_SHOW_TIME_IN_LIST, showTime.isChecked)
                    .putFloat(KEY_FONT_SCALE, nextScale)
                    .apply()
                if (abs(prevScale - nextScale) > 0.001f) {
                    AppearanceSettings.syncFontScaleFromDisplay(a, nextScale)
                } else if (prevBarOrder != nextBarOrder || prevShowBottomBar != nextShowBottomBar) {
                    AppearanceSettings.bumpRevision(a)
                }
                a.finish()
            },
            LinearLayout.LayoutParams(-1, -2)
        )
    }

    private fun normalizeBarOrder(raw: String?): String {
        for (value in BAR_ORDER_VALUES) {
            if (value == raw) return value
        }
        return BAR_HOME_ACCOUNT_REPORT
    }

    private fun indexOfBarOrder(order: String): Int {
        for (i in BAR_ORDER_VALUES.indices) {
            if (BAR_ORDER_VALUES[i] == order) return i
        }
        return 0
    }

    private fun normalizeDetailStyle(raw: String?): String {
        for (value in DETAIL_STYLE_VALUES) {
            if (value == raw) return value
        }
        return STYLE_STANDARD
    }

    private fun indexOfDetailStyle(style: String): Int {
        for (i in DETAIL_STYLE_VALUES.indices) {
            if (DETAIL_STYLE_VALUES[i] == style) return i
        }
        return 0
    }

    private fun normalizeFontScale(scale: Float): Float {
        if (scale.isNaN() || scale.isInfinite()) return 1.0f
        var best = FONT_SCALE_VALUES[1]
        var bestDiff = abs(scale - best)
        for (candidate in FONT_SCALE_VALUES) {
            val diff = abs(scale - candidate)
            if (diff < bestDiff) {
                bestDiff = diff
                best = candidate
            }
        }
        return best
    }

    private fun indexOfFontScale(scale: Float): Int {
        val normalized = normalizeFontScale(scale)
        for (i in FONT_SCALE_VALUES.indices) {
            if (abs(FONT_SCALE_VALUES[i] - normalized) < 0.001f) return i
        }
        return 1
    }
}
