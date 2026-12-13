package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.SharedPreferences
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Collections

/** User-maintained remark presets, independent of historical financial records. */
internal object CommonRemarks {
    private const val KEY = "common_remarks"

    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(KEY, 0)

    @Throws(JSONException::class)
    private fun values(array: JSONArray): ArrayList<String> {
        if (array.length() > 100) throw JSONException("常用备注最多100条")
        val items = ArrayList<String>()
        val seen = HashSet<String>()
        for (i in 0 until array.length()) {
            if (array.opt(i) !is String) throw JSONException("常用备注须为文字")
            val item = array.getString(i)
            if (item.trim().isEmpty() || item.length > 300 || !seen.add(item)) {
                throw JSONException("常用备注为空、重复或超过300字")
            }
            items.add(item)
        }
        return items
    }

    @Throws(Exception::class)
    private fun save(activity: Activity, expected: String, items: ArrayList<String>) {
        values(JSONArray(items))
        val pref = prefs(activity)
        if (expected != pref.getString("items", "[]")) throw IllegalStateException("常用备注已变化，请重新打开")
        if (!pref.edit().putString("items", JSONArray(items).toString()).commit()) {
            throw IllegalStateException("备注保存失败")
        }
    }

    @JvmStatic
    fun choose(activity: Activity, target: EditText) {
        try {
            val items = values(JSONArray(prefs(activity).getString("items", "[]")))
            if (items.isEmpty()) {
                showDialog(
                    activity,
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("常用备注")
                        .setMessage("暂未设置常用备注")
                        .setPositiveButton("新增") { _, _ -> manage(activity) }
                        .setNegativeButton("关闭", null),
                    false
                )
                return
            }
            showDialog(
                activity,
                MaterialAlertDialogBuilder(activity)
                    .setTitle("选择常用备注")
                    .setItems(items.toTypedArray()) { _, i ->
                        val selected = items[i]
                        if (target.text.toString().trim().isEmpty()) {
                            target.setText(selected)
                            target.setSelection(target.length())
                        } else {
                            showDialog(
                                activity,
                                MaterialAlertDialogBuilder(activity)
                                    .setTitle("填入常用备注")
                                    .setMessage(selected)
                                    .setPositiveButton("追加") { _, _ ->
                                        target.append(" $selected")
                                        target.setSelection(target.length())
                                    }
                                    .setNeutralButton("替换") { _, _ ->
                                        target.setText(selected)
                                        target.setSelection(target.length())
                                    }
                                    .setNegativeButton("取消", null),
                                false
                            )
                        }
                    }
                    .setNeutralButton("管理") { _, _ -> manage(activity) }
                    .setNegativeButton("取消", null),
                false
            )
        } catch (e: Exception) {
            error(activity, e)
        }
    }

    @JvmStatic
    fun manage(activity: Activity) {
        try {
            val raw = prefs(activity).getString("items", "[]")!!
            val items = values(JSONArray(raw))
            val dialog = MaterialAlertDialogBuilder(activity)
                .setTitle("常用备注")
                .setPositiveButton("新增") { _, _ -> edit(activity, raw, items, -1) }
                .setNegativeButton("关闭", null)
            if (items.isEmpty()) {
                dialog.setMessage("暂未设置常用备注")
            } else {
                dialog.setItems(items.toTypedArray()) { _, index ->
                    showDialog(
                        activity,
                        MaterialAlertDialogBuilder(activity)
                            .setTitle(items[index])
                            .setItems(arrayOf("编辑", "上移", "下移", "删除")) actionItems@{ _, which ->
                                if (which == 0) {
                                    edit(activity, raw, items, index)
                                    return@actionItems
                                }
                                if (which == 3) {
                                    showDialog(
                                        activity,
                                        MaterialAlertDialogBuilder(activity)
                                            .setMessage("删除这条常用备注？已有账单备注不会改变。")
                                            .setNegativeButton("取消", null)
                                            .setPositiveButton("删除") { _, _ ->
                                                try {
                                                    items.removeAt(index)
                                                    save(activity, raw, items)
                                                    manage(activity)
                                                } catch (e: Exception) {
                                                    error(activity, e)
                                                }
                                            },
                                        true
                                    )
                                    return@actionItems
                                }
                                val next = if (which == 1) index - 1 else index + 1
                                if (next < 0 || next >= items.size) {
                                    manage(activity)
                                    return@actionItems
                                }
                                try {
                                    Collections.swap(items, index, next)
                                    save(activity, raw, items)
                                    manage(activity)
                                } catch (e: Exception) {
                                    error(activity, e)
                                }
                            }
                            .setNegativeButton("取消", null),
                        false
                    )
                }
            }
            showDialog(activity, dialog, false)
        } catch (e: Exception) {
            error(activity, e)
        }
    }

    private fun edit(activity: Activity, raw: String, items: ArrayList<String>, index: Int) {
        val ui = SettingsUi.create(activity)
        val form = ui.col()
        ui.pad(form, 20, 8, 20, 4)
        val input = EditText(activity).apply {
            hint = "输入常用备注，最多300字"
            if (index >= 0) setText(items[index])
            textSize = 15f
        }
        BudgetUiKit.styleEditText(input, ui)
        form.addView(input, LinearLayout.LayoutParams(-1, -2))
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(if (index < 0) "新增常用备注" else "编辑常用备注")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            tintButtons(dialog, ui, false)
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setOnClickListener {
                try {
                    val value = input.text.toString().trim()
                    val updated = ArrayList(items)
                    if (index < 0) updated.add(value) else updated[index] = value
                    save(activity, raw, updated)
                    dialog.dismiss()
                    manage(activity)
                } catch (e: Exception) {
                    input.error = e.message
                }
            }
        }
        dialog.show()
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun validateBackup(root: JSONObject) {
        if (!root.has(KEY)) return
        val items = root.optJSONArray(KEY) ?: throw JSONException("常用备注备份须为列表")
        values(items)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(context: Context, root: JSONObject) {
        val items = JSONArray(prefs(context).getString("items", "[]"))
        values(items)
        root.put(KEY, items)
    }

    @JvmStatic
    fun readBackup(context: Context, root: JSONObject) {
        val items = root.optJSONArray(KEY) ?: return
        val pref = prefs(context)
        if (!pref.contains("items")) {
            pref.edit().putString("items", items.toString()).apply()
        }
    }

    private fun error(activity: Activity, error: Exception) {
        Toast.makeText(activity, error.message, Toast.LENGTH_LONG).show()
    }

    private fun showDialog(activity: Activity, builder: MaterialAlertDialogBuilder, positiveDestructive: Boolean) {
        val ui = SettingsUi.create(activity)
        val dialog = builder.create()
        dialog.setOnShowListener { tintButtons(dialog, ui, positiveDestructive) }
        dialog.show()
    }

    private fun tintButtons(dialog: AlertDialog, ui: SettingsUi, positiveDestructive: Boolean) {
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(
            if (positiveDestructive) BudgetUiKit.errorColor(ui) else ui.accent
        )
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(ui.muted)
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setTextColor(ui.accent)
    }
}
