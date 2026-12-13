package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.max

/** Preferences and full-screen settings page for the reimbursement workflow. */
object ReimbursementSettings {
    const val PREFS = "reimbursement_settings"
    const val KEY_DEFAULT_ACCOUNT_ID = "defaultAccountId"
    const val KEY_COUNT_IN_STATS_MODE = "countInStatsMode"
    const val KEY_AUTO_MARK_CATEGORY_IDS = "autoMarkCategoryIds"

    const val MODE_KEEP_EXPENSE = "keep_expense"
    const val MODE_OFFSET_EXPENSE = "offset_expense"

    @JvmStatic
    fun getDefaultAccountId(context: Context): String {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_DEFAULT_ACCOUNT_ID, "") ?: ""
    }

    @JvmStatic
    fun getCountInStatsMode(context: Context): String {
        val mode = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_COUNT_IN_STATS_MODE, MODE_KEEP_EXPENSE)
        return if (MODE_OFFSET_EXPENSE == mode) MODE_OFFSET_EXPENSE else MODE_KEEP_EXPENSE
    }

    @JvmStatic
    fun getAutoMarkCategoryIds(context: Context): Set<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_AUTO_MARK_CATEGORY_IDS, "[]") ?: "[]"
        val ids = LinkedHashSet<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val id = arr.optString(i, "").trim()
                if (id.isNotEmpty()) ids.add(id)
            }
        } catch (_: JSONException) {
            // Return empty set if malformed.
        }
        return ids
    }

    @JvmStatic
    fun isAutoMarkCategory(context: Context, categoryId: String?): Boolean {
        if (categoryId == null || categoryId.trim().isEmpty()) return false
        return getAutoMarkCategoryIds(context).contains(categoryId.trim())
    }

    @JvmStatic
    fun show(a: Activity) {
        SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_REIMBURSEMENT)
    }

    /** Full-screen settings page; every change is persisted immediately. */
    @JvmStatic
    fun renderPage(a: Activity, ui: SettingsUi, body: LinearLayout) {
        val selectedAccountId = arrayOf(getDefaultAccountId(a))
        val selectedMode = arrayOf(getCountInStatsMode(a))
        val selectedCategoryIds = LinkedHashSet(getAutoMarkCategoryIds(a))

        val accountIds = ArrayList<String>()
        val accountLabels = ArrayList<String>()
        accountIds.add("")
        accountLabels.add("不指定默认账户")

        val expenseCategories = ArrayList<CategoryStore.Category>()
        val ledger = Ledger(a)
        try {
            val db = ledger.readableDatabase
            db.rawQuery("SELECT id, name, account_group FROM asset_accounts ORDER BY sort_order, rowid", null).use { c ->
                while (c.moveToNext()) {
                    accountIds.add(c.getString(0))
                    accountLabels.add("${c.getString(1)} · ${c.getString(2)}")
                }
            }
            expenseCategories.addAll(CategoryStore.list(db, "expenses"))
        } finally {
            ledger.close()
        }

        body.addView(
            ui.infoCard(
                R.drawable.setting_ref_ic_information_outline,
                "报销设置",
                "默认收款账户、统计口径与自动标记分类，修改后立即生效，返回报销管理即可看到新口径。"
            )
        )

        // 1. Default receiving account
        body.addView(ui.sectionTitle("默认收款账户"))
        val accountRow = ui.col()
        accountRow.background = ui.segmentedShape(ui.surface, 3)
        ui.pad(accountRow, 16, 12, 16, 12)
        accountRow.addView(ui.label("报销到账默认账户", 15, ui.text, true))
        val accountValueView = ui.label("", 13, ui.muted, false)
        ui.pad(accountValueView, 0, 4, 0, 0)
        accountRow.addView(accountValueView)

        val refreshAccountLabel = Runnable {
            val idx = accountIds.indexOf(selectedAccountId[0])
            accountValueView.text = if (idx >= 0) "${accountLabels[idx]}  ›" else "不指定默认账户  ›"
        }
        refreshAccountLabel.run()

        accountRow.setOnClickListener {
            val checked = max(0, accountIds.indexOf(selectedAccountId[0]))
            MaterialAlertDialogBuilder(a)
                .setTitle("选择默认收款账户")
                .setSingleChoiceItems(accountLabels.toTypedArray(), checked) { d, which ->
                    selectedAccountId[0] = accountIds[which]
                    persist(a, selectedAccountId[0], selectedMode[0], selectedCategoryIds)
                    refreshAccountLabel.run()
                    d.dismiss()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        body.addView(accountRow)

        // 2. Statistics mode
        body.addView(ui.sectionTitle("报销统计口径"))
        val modeCard = ui.col()
        modeCard.background = ui.segmentedShape(ui.surface, 3)
        ui.pad(modeCard, 12, 8, 12, 8)

        val modeGroup = RadioGroup(a)
        val keepBtn = RadioButton(a)
        keepBtn.id = View.generateViewId()
        keepBtn.text = "保留原支出（报销单独记录）"
        keepBtn.setTextColor(ui.text)
        keepBtn.textSize = 14f
        keepBtn.buttonTintList = BudgetUiKit.checkTintList(ui)
        ui.pad(keepBtn, 4, 6, 4, 6)

        val offsetBtn = RadioButton(a)
        offsetBtn.id = View.generateViewId()
        offsetBtn.text = "冲抵原支出（报销后净支出减少）"
        offsetBtn.setTextColor(ui.text)
        offsetBtn.textSize = 14f
        offsetBtn.buttonTintList = BudgetUiKit.checkTintList(ui)
        ui.pad(offsetBtn, 4, 6, 4, 6)

        modeGroup.addView(keepBtn)
        modeGroup.addView(offsetBtn)
        if (MODE_OFFSET_EXPENSE == selectedMode[0]) {
            offsetBtn.isChecked = true
        } else {
            keepBtn.isChecked = true
        }
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            selectedMode[0] = if (checkedId == offsetBtn.id) MODE_OFFSET_EXPENSE else MODE_KEEP_EXPENSE
            persist(a, selectedAccountId[0], selectedMode[0], selectedCategoryIds)
        }
        modeCard.addView(modeGroup)
        body.addView(modeCard)

        // 3. Auto-mark categories
        body.addView(ui.sectionTitle("自动标记待报销分类"))
        val catCard = ui.col()
        catCard.background = ui.segmentedShape(ui.surface, 3)
        ui.pad(catCard, 16, 12, 16, 12)
        catCard.addView(ui.label("记账时自动标记为待报销的分类", 15, ui.text, true))
        val catValueView = ui.label("", 13, ui.muted, false)
        ui.pad(catValueView, 0, 4, 0, 0)
        catCard.addView(catValueView)

        val refreshCategoryLabel = Runnable {
            if (selectedCategoryIds.isEmpty()) {
                catValueView.text = "未选择（手动标记）  ›"
            } else {
                val names = ArrayList<String>()
                for (c in expenseCategories) {
                    if (selectedCategoryIds.contains(c.id)) names.add(c.name)
                }
                val suffix = if (names.isEmpty()) "" else "：${names.joinToString("、")}"
                catValueView.text = "已选 ${selectedCategoryIds.size} 个$suffix  ›"
            }
        }
        refreshCategoryLabel.run()

        catCard.setOnClickListener {
            if (expenseCategories.isEmpty()) {
                ui.notice("暂无可用的支出分类")
                return@setOnClickListener
            }
            val labels = Array(expenseCategories.size) { expenseCategories[it].name }
            val checked = BooleanArray(expenseCategories.size) { selectedCategoryIds.contains(expenseCategories[it].id) }
            MaterialAlertDialogBuilder(a)
                .setTitle("选择自动待报销分类")
                .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                    val id = expenseCategories[which].id
                    if (isChecked) selectedCategoryIds.add(id) else selectedCategoryIds.remove(id)
                }
                .setNegativeButton("取消", null)
                .setPositiveButton("确定") { _, _ ->
                    persist(a, selectedAccountId[0], selectedMode[0], selectedCategoryIds)
                    refreshCategoryLabel.run()
                }
                .show()
        }
        body.addView(catCard)
    }

    private fun persist(context: Context, accountId: String, mode: String, categoryIds: Set<String>) {
        val arr = JSONArray()
        for (id in categoryIds) arr.put(id)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DEFAULT_ACCOUNT_ID, accountId)
            .putString(KEY_COUNT_IN_STATS_MODE, mode)
            .putString(KEY_AUTO_MARK_CATEGORY_IDS, arr.toString())
            .apply()
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun exportJson(context: Context): JSONObject {
        val out = JSONObject()
        out.put(KEY_DEFAULT_ACCOUNT_ID, getDefaultAccountId(context))
        out.put(KEY_COUNT_IN_STATS_MODE, getCountInStatsMode(context))
        val arr = JSONArray()
        for (id in getAutoMarkCategoryIds(context)) {
            arr.put(id)
        }
        out.put(KEY_AUTO_MARK_CATEGORY_IDS, arr)
        return out
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun importJson(context: Context?, root: JSONObject?) {
        if (context == null || root == null) return
        val data = if (root.has(PREFS)) root.optJSONObject(PREFS) else root
        if (data == null) return

        val defaultAccount = data.optString(KEY_DEFAULT_ACCOUNT_ID, "")
        var mode = data.optString(KEY_COUNT_IN_STATS_MODE, MODE_KEEP_EXPENSE)
        if (MODE_KEEP_EXPENSE != mode && MODE_OFFSET_EXPENSE != mode) {
            mode = MODE_KEEP_EXPENSE
        }

        val arr = data.optJSONArray(KEY_AUTO_MARK_CATEGORY_IDS)
        val cleanArr = JSONArray()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val id = arr.optString(i, "").trim()
                if (id.isNotEmpty()) cleanArr.put(id)
            }
        }

        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DEFAULT_ACCOUNT_ID, defaultAccount)
            .putString(KEY_COUNT_IN_STATS_MODE, mode)
            .putString(KEY_AUTO_MARK_CATEGORY_IDS, cleanArr.toString())
            .apply()
    }
}
