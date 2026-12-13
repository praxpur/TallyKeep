package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.widget.LinearLayout
import com.google.android.material.materialswitch.MaterialSwitch
import org.json.JSONException
import org.json.JSONObject

/** Explicit reset preferences for the manual editor's save-and-continue action. */
internal object ManualEntrySettings {
    private const val PREFS = "manual_entry_settings"
    private val KEYS = arrayOf("amount", "remarks", "merchant", "category", "accounts", "datetime")
    private val LABELS = arrayOf("金额", "备注", "商户", "分类", "付款／收款及转账账户", "日期和时间")

    @JvmStatic
    fun reset(context: Context, key: String): Boolean {
        val initial = key == "amount" || key == "remarks" || key == "merchant"
        return context.getSharedPreferences(PREFS, 0).getBoolean(key, initial)
    }

    @JvmStatic
    fun show(activity: Activity) {
        SettingsDetailActivity.start(activity, SettingsDetailActivity.SCREEN_MANUAL_ENTRY)
    }

    @JvmStatic
    fun renderPage(activity: Activity, ui: SettingsUi, body: LinearLayout) {
        body.addView(
            ui.infoCard(
                R.drawable.setting_ref_ic_pencil_outline,
                "再记重置项",
                "选择使用“再记”后需要清空或恢复默认值的数据；未勾选的内容保留到下一笔。"
            )
        )
        body.addView(ui.sectionTitle("重置字段"))
        val switches = arrayOfNulls<MaterialSwitch>(KEYS.size)
        val group = ui.col()
        for (i in KEYS.indices) {
            val mode = if (KEYS.size == 1) 3 else if (i == 0) 0 else if (i == KEYS.size - 1) 2 else 1
            switches[i] = ui.switchRow(group, LABELS[i], null, reset(activity, KEYS[i]), mode)
            if (i < KEYS.size - 1) ui.gap(group, 2)
        }
        body.addView(group)

        body.addView(ui.sectionTitle("常用备注"))
        body.addView(
            ui.segmentedAction(
                R.drawable.setting_ref_ic_information_outline,
                "管理常用备注",
                "新增、编辑或调整手动记账常用备注顺序",
                3
            ) { CommonRemarks.manage(activity) }
        )

        ui.gap(body, 20)
        body.addView(
            ui.primaryButton("保存") {
                val editor = activity.getSharedPreferences(PREFS, 0).edit()
                for (i in KEYS.indices) {
                    editor.putBoolean(KEYS[i], switches[i]!!.isChecked)
                }
                editor.apply()
                activity.finish()
            },
            LinearLayout.LayoutParams(-1, -2)
        )
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(context: Context, root: JSONObject) {
        val values = JSONObject()
        for (key in KEYS) values.put(key, reset(context, key))
        root.put(PREFS, values)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun validateBackup(root: JSONObject) {
        if (!root.has(PREFS)) return
        val values = root.optJSONObject(PREFS) ?: throw JSONException("记账选项备份须为对象")
        for (key in KEYS) {
            if (values.has(key) && values.opt(key) !is Boolean) {
                throw JSONException("记账选项须为布尔值：$key")
            }
        }
    }

    @JvmStatic
    fun readBackup(context: Context, root: JSONObject) {
        val values = root.optJSONObject(PREFS) ?: return
        val prefs = context.getSharedPreferences(PREFS, 0)
        val editor = prefs.edit()
        for (key in KEYS) {
            if (values.has(key) && !prefs.contains(key)) {
                editor.putBoolean(key, values.optBoolean(key))
            }
        }
        editor.apply()
    }
}
