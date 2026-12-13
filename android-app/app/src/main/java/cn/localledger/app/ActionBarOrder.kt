package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.view.Gravity
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONException
import org.json.JSONObject
import java.util.Collections

/** Manages order and visibility of manual entry action chips in SharedPreferences. */
object ActionBarOrder {
    const val PREFS_NAME = "manual_action_order"

    const val ACTION_DATE = "date"
    const val ACTION_TIME = "time"
    const val ACTION_COMMON_REMARK = "common_remark"
    const val ACTION_MERCHANT = "merchant"
    const val ACTION_TAG = "tag"
    const val ACTION_MEMBER = "member"
    const val ACTION_LOCATION = "location"
    const val ACTION_FEE = "fee"
    const val ACTION_PREFERENTIAL = "preferential"

    private val DEFAULT_ACTIONS = listOf(
        ACTION_DATE,
        ACTION_TIME,
        ACTION_COMMON_REMARK,
        ACTION_MERCHANT,
        ACTION_TAG,
        ACTION_MEMBER,
        ACTION_LOCATION,
        ACTION_FEE,
        ACTION_PREFERENTIAL
    )

    private const val KEY_ORDER = "actionOrder"
    private const val KEY_ENABLED_PREFIX = "enabled_"

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @JvmStatic
    fun getOrderedActions(context: Context): List<String> {
        return parseOrder(prefs(context).getString(KEY_ORDER, ""))
    }

    @JvmStatic
    fun getEnabledActions(context: Context): List<String> {
        val ordered = getOrderedActions(context)
        val enabled = ArrayList<String>()
        for (key in ordered) {
            if (isEnabled(context, key)) {
                enabled.add(key)
            }
        }
        return enabled
    }

    @JvmStatic
    fun setOrderedActions(context: Context, order: List<String>?) {
        prefs(context).edit().putString(KEY_ORDER, joinOrder(normalizeOrder(order))).apply()
    }

    @JvmStatic
    fun isEnabled(context: Context, key: String?): Boolean {
        if (!DEFAULT_ACTIONS.contains(key)) return false
        return prefs(context).getBoolean(KEY_ENABLED_PREFIX + key, true)
    }

    @JvmStatic
    fun setEnabled(context: Context, key: String?, enabled: Boolean) {
        if (!DEFAULT_ACTIONS.contains(key)) return
        prefs(context).edit().putBoolean(KEY_ENABLED_PREFIX + key, enabled).apply()
    }

    @JvmStatic
    fun getActionLabel(key: String?): String {
        return when (key) {
            ACTION_DATE -> "日期"
            ACTION_TIME -> "时间"
            ACTION_COMMON_REMARK -> "常用备注"
            ACTION_MERCHANT -> "商户"
            ACTION_TAG -> "标签"
            ACTION_MEMBER -> "成员"
            ACTION_LOCATION -> "位置"
            ACTION_FEE -> "手续费"
            ACTION_PREFERENTIAL -> "优惠"
            else -> key ?: ""
        }
    }

    @JvmStatic
    fun showSettings(a: Activity, @Suppress("UNUSED_PARAMETER") onChanged: Runnable?) {
        SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_ACTION_BAR_ORDER)
    }

    @JvmStatic
    fun renderPage(a: Activity, ui: SettingsUi, body: LinearLayout) {
        body.addView(
            ui.infoCard(
                R.drawable.setting_ref_ic_widgets_outline,
                "记账操作栏按钮",
                "勾选是否显示对应操作按钮，使用右侧 ↑ ↓ 调整显示顺序。"
            )
        )

        body.addView(ui.sectionTitle("操作按钮顺序与显隐"))

        val workingOrder = ArrayList(getOrderedActions(a))
        val workingEnabled = BooleanArray(workingOrder.size) { isEnabled(a, workingOrder[it]) }

        val container = ui.col()
        body.addView(container)
        renderRows(a, ui, container, workingOrder, workingEnabled)

        ui.gap(body, 20)
        body.addView(
            ui.primaryButton("保存") {
                val editor = prefs(a).edit()
                editor.putString(KEY_ORDER, joinOrder(workingOrder))
                for (i in workingOrder.indices) {
                    editor.putBoolean(KEY_ENABLED_PREFIX + workingOrder[i], workingEnabled[i])
                }
                editor.apply()
                a.finish()
            },
            LinearLayout.LayoutParams(-1, -2)
        )

        ui.gap(body, 10)
        body.addView(
            ui.outlinedButton("恢复默认顺序与显示") {
                workingOrder.clear()
                workingOrder.addAll(DEFAULT_ACTIONS)
                for (i in workingEnabled.indices) {
                    workingEnabled[i] = true
                }
                renderRows(a, ui, container, workingOrder, workingEnabled)
                Toast.makeText(a, "已重置为默认顺序，点击保存生效", Toast.LENGTH_SHORT).show()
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

    private fun renderRows(
        a: Activity,
        ui: SettingsUi,
        container: LinearLayout,
        order: MutableList<String>,
        enabled: BooleanArray
    ) {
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
            ui.pad(row, 10, 8, 12, 8)
            row.background = ui.segmentedShape(ui.surface, mode)

            val check = CheckBox(a)
            check.text = "${i + 1}. ${getActionLabel(order[i])}"
            check.setTextColor(ui.text)
            check.textSize = 15f
            check.buttonTintList = BudgetUiKit.checkTintList(ui)
            check.isChecked = enabled[i]
            check.setOnCheckedChangeListener { _, isChecked -> enabled[i] = isChecked }
            row.addView(check, LinearLayout.LayoutParams(0, -2, 1f))

            val up = ui.label("↑", 13, ui.accent, true)
            styleMoveChip(up, ui, i > 0)
            up.setOnClickListener {
                swapItems(order, enabled, i, i - 1)
                renderRows(a, ui, container, order, enabled)
            }
            row.addView(up, LinearLayout.LayoutParams(ui.dp(34f), ui.dp(32f)))

            val down = ui.label("↓", 13, ui.accent, true)
            styleMoveChip(down, ui, i < count - 1)
            val dlp = LinearLayout.LayoutParams(ui.dp(34f), ui.dp(32f))
            dlp.leftMargin = ui.dp(6f)
            down.setOnClickListener {
                swapItems(order, enabled, i, i + 1)
                renderRows(a, ui, container, order, enabled)
            }
            row.addView(down, dlp)

            container.addView(row)
            if (i < count - 1) {
                ui.gap(container, 2)
            }
        }
    }

    private fun swapItems(order: MutableList<String>, enabled: BooleanArray, i: Int, j: Int) {
        Collections.swap(order, i, j)
        val tmp = enabled[i]
        enabled[i] = enabled[j]
        enabled[j] = tmp
    }

    @JvmStatic
    fun exportJson(context: Context): JSONObject {
        val out = JSONObject()
        try {
            out.put(KEY_ORDER, joinOrder(getOrderedActions(context)))
            val visibility = JSONObject()
            for (key in DEFAULT_ACTIONS) {
                visibility.put(key, isEnabled(context, key))
            }
            out.put("enabled", visibility)
        } catch (_: JSONException) {
        }
        return out
    }

    @JvmStatic
    fun importJson(context: Context?, json: JSONObject?) {
        if (context == null || json == null) return
        val editor = prefs(context).edit()
        if (json.has(KEY_ORDER)) {
            editor.putString(KEY_ORDER, joinOrder(parseOrder(json.optString(KEY_ORDER, ""))))
        }
        val visibility = json.optJSONObject("enabled")
        if (visibility != null) {
            for (key in DEFAULT_ACTIONS) {
                if (visibility.has(key)) {
                    editor.putBoolean(KEY_ENABLED_PREFIX + key, visibility.optBoolean(key, true))
                }
            }
        }
        editor.apply()
    }

    private fun parseOrder(raw: String?): List<String> {
        val seen = LinkedHashSet<String>()
        if (raw != null && raw.trim().isNotEmpty()) {
            for (part in raw.split(",")) {
                val key = part.trim()
                if (DEFAULT_ACTIONS.contains(key)) {
                    seen.add(key)
                }
            }
        }
        seen.addAll(DEFAULT_ACTIONS)
        return ArrayList(seen)
    }

    private fun normalizeOrder(input: List<String>?): List<String> {
        val seen = LinkedHashSet<String>()
        if (input != null) {
            for (key in input) {
                val trimmed = key.trim()
                if (DEFAULT_ACTIONS.contains(trimmed)) {
                    seen.add(trimmed)
                }
            }
        }
        seen.addAll(DEFAULT_ACTIONS)
        return ArrayList(seen)
    }

    private fun joinOrder(keys: List<String>): String {
        return keys.joinToString(",")
    }
}
