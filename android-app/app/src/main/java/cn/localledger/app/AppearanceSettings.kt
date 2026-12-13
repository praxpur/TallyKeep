package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.widget.LinearLayout
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Activity configuration for theme and a user-selected multiplier of system font size. */
object AppearanceSettings {
    private const val PREFS = "appearance"
    private val applied = WeakHashMap<Activity, Int>()
    private val SCALES = floatArrayOf(0.85f, 1f, 1.15f, 1.3f)

    @JvmStatic
    @Suppress("DEPRECATION")
    fun apply(activity: Activity) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val theme = prefs.getInt("theme", 0)
        val config = Configuration(activity.resources.configuration)
        config.fontScale = Resources.getSystem().configuration.fontScale * resolveFontScale(activity)
        when (theme) {
            1 -> config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
            2 -> config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
            else -> {
                val systemNight = Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    if (systemNight == Configuration.UI_MODE_NIGHT_UNDEFINED) Configuration.UI_MODE_NIGHT_NO else systemNight
            }
        }
        activity.resources.updateConfiguration(config, activity.resources.displayMetrics)
        applied[activity] = prefs.getInt("revision", 0)
    }

    @JvmStatic
    fun resolveFontScale(context: Context): Float {
        val displayPrefs = context.applicationContext.getSharedPreferences(DisplayPreferences.PREFS_NAME, Context.MODE_PRIVATE)
        if (displayPrefs.contains("fontScale")) {
            return DisplayPreferences.getFontScale(context)
        }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val size = max(0, min(SCALES.size - 1, prefs.getInt("font", 1)))
        return SCALES[size]
    }

    private fun indexOfScale(scale: Float): Int {
        var best = 1
        var bestDiff = abs(scale - SCALES[best])
        for (i in SCALES.indices) {
            val diff = abs(scale - SCALES[i])
            if (diff < bestDiff) {
                bestDiff = diff
                best = i
            }
        }
        return best
    }

    /** Bumps the appearance revision so resumed activities recreate after display preference changes. */
    @JvmStatic
    fun bumpRevision(context: Context?) {
        if (context == null) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putInt("revision", prefs.getInt("revision", 0) + 1).apply()
    }

    /** Keeps AppearanceSettings font index & revision in sync when DisplayPreferences changes fontScale. */
    @JvmStatic
    fun syncFontScaleFromDisplay(context: Context?, fontScale: Float) {
        if (context == null) return
        val syncedFont = indexOfScale(fontScale)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putInt("font", syncedFont).putInt("revision", prefs.getInt("revision", 0) + 1).apply()
    }

    /** Call on resume to refresh an activity that remained beneath the settings screen. */
    @JvmStatic
    fun refreshIfChanged(activity: Activity): Boolean {
        val old = applied[activity]
        val current = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("revision", 0)
        if (old != null && old != current) {
            activity.recreate()
            return true
        }
        return false
    }

    @JvmStatic
    fun show(activity: Activity) {
        SettingsDetailActivity.start(activity, SettingsDetailActivity.SCREEN_APPEARANCE)
    }

    @JvmStatic
    fun renderPage(activity: Activity, ui: SettingsUi, body: LinearLayout) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val initialTheme = max(0, min(2, prefs.getInt("theme", 0)))
        val currentFontIndex = indexOfScale(resolveFontScale(activity))
        val selectedTheme = intArrayOf(initialTheme)
        val selectedFont = intArrayOf(currentFontIndex)

        body.addView(ui.sectionTitle("主题模式"))
        body.addView(
            ui.radioGroup(
                arrayOf("跟随系统", "浅色模式", "深色模式"),
                arrayOf("随系统深浅色自动切换", "始终使用明亮浅色界面", "始终使用护眼深色界面"),
                initialTheme,
                selectedTheme
            )
        )

        body.addView(ui.sectionTitle("字体大小（相对于系统设置）"))
        body.addView(
            ui.radioGroup(
                arrayOf("较小 85%", "跟随系统", "较大 115%", "特大 130%"),
                arrayOf("紧凑排版，显示更多内容", "默认 100% 比例", "清晰易读", "适合大字偏好"),
                currentFontIndex,
                selectedFont
            )
        )

        body.addView(ui.sectionTitle("更多显示选项"))
        body.addView(
            ui.segmentedAction(
                R.drawable.setting_ref_ic_palette_outline,
                "底栏与明细样式",
                "底部导航栏顺序、明细列表样式与显示字段",
                3
            ) { DisplayPreferences.show(activity, null) }
        )

        ui.gap(body, 20)
        body.addView(
            ui.primaryButton("保存") {
                val nextTheme = selectedTheme[0]
                val nextFont = selectedFont[0]
                val nextScale = SCALES[max(0, min(SCALES.size - 1, nextFont))]
                if (nextTheme != prefs.getInt("theme", 0) ||
                    nextFont != currentFontIndex ||
                    abs(DisplayPreferences.getFontScale(activity) - nextScale) > 0.001f
                ) {
                    DisplayPreferences.setFontScale(activity, nextScale)
                    prefs.edit()
                        .putInt("theme", nextTheme)
                        .putInt("font", nextFont)
                        .putInt("revision", prefs.getInt("revision", 0) + 1)
                        .apply()
                }
                activity.finish()
            },
            LinearLayout.LayoutParams(-1, -2)
        )
    }
}
