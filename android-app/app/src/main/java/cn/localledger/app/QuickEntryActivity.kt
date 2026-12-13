@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.math.BigDecimal
import java.util.Collections
import java.util.UUID

/** Full-screen Activity for configuring quick-entry shortcuts stored in SharedPreferences. */
class QuickEntryActivity : Activity() {

    /** Immutable model describing a single quick-entry shortcut. */
    class QuickEntry(
        id: String?,
        label: String?,
        direction: String?,
        categoryId: String?,
        accountId: String?,
        defaultAmount: String?,
        @JvmField val enabled: Boolean
    ) {
        @JvmField
        val id: String = if (id.isNullOrBlank()) UUID.randomUUID().toString() else id.trim()
        @JvmField
        val label: String = label?.trim() ?: ""
        @JvmField
        val direction: String = normalizeDirection(direction)
        @JvmField
        val categoryId: String = if (this.direction == "transfer") {
            "transfer"
        } else if (categoryId.isNullOrBlank()) {
            "other"
        } else {
            categoryId.trim()
        }
        @JvmField
        val accountId: String = accountId?.trim() ?: ""
        @JvmField
        val defaultAmount: String = defaultAmount?.trim() ?: ""

        @Throws(JSONException::class)
        fun toJson(): JSONObject {
            val obj = JSONObject()
            obj.put("id", id)
            obj.put("label", label)
            obj.put("direction", direction)
            obj.put("categoryId", categoryId)
            obj.put("accountId", accountId)
            obj.put("defaultAmount", defaultAmount)
            obj.put("enabled", enabled)
            return obj
        }

        companion object {
            @JvmStatic
            fun fromJson(obj: JSONObject?): QuickEntry? {
                if (obj == null) return null
                val label = obj.optString("label", "").trim()
                if (label.isEmpty()) return null
                return QuickEntry(
                    obj.optString("id", ""),
                    label,
                    obj.optString("direction", "expenses"),
                    obj.optString("categoryId", "other"),
                    obj.optString("accountId", ""),
                    obj.optString("defaultAmount", ""),
                    obj.optBoolean("enabled", true)
                )
            }
        }
    }

    private class AccountOption(val id: String, val label: String)

    private var ui: SettingsUi? = null
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)

        val sUi = SettingsUi.create(this)
        ui = sUi
        val root = sUi.applyWindow()
        setContentView(root)

        val bar = sUi.toolbar("快捷记账配置") { finish() }
        val addBtn = sUi.label("+ 新增", 15, sUi.accent, true)
        addBtn.gravity = Gravity.CENTER
        sUi.pad(addBtn, 12, 0, 16, 0)
        addBtn.setOnClickListener { showEditDialog(-1) }
        bar.addView(addBtn, LinearLayout.LayoutParams(-2, sUi.dp(56f)))
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        listContainer = sUi.col()
        sUi.pad(listContainer, 12, 8, 12, 24)
        scroll.addView(listContainer)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        render()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (ui != null) render()
    }

    private fun render() {
        val sUi = ui ?: return
        listContainer.removeAllViews()

        val entries = listEntries(this).toMutableList()
        val categoryMap = loadCategoryMap()
        val categoryNames = LinkedHashMap<String, String>()
        for (c in categoryMap.values) {
            categoryNames[c.id] = c.name
        }
        val accountNames = loadAccountNameMap()

        val desc = sUi.label("配置常用快捷记账入口，可在首页快捷入口中一键预填收支方向、分类、账户和金额。", 12, sUi.muted, false)
        sUi.pad(desc, 4, 4, 4, 12)
        listContainer.addView(desc)

        if (entries.isEmpty()) {
            val emptyCard = sUi.col()
            emptyCard.background = sUi.segmentedShape(sUi.surface, 3)
            sUi.pad(emptyCard, 20, 28, 20, 28)
            emptyCard.gravity = Gravity.CENTER_HORIZONTAL

            val emptyTitle = sUi.label("暂无快捷记账入口", 16, sUi.text, true)
            emptyTitle.gravity = Gravity.CENTER
            emptyCard.addView(emptyTitle)

            val emptySub = sUi.label("点击右上角“+ 新增”创建常用快捷记账", 13, sUi.muted, false)
            emptySub.gravity = Gravity.CENTER
            sUi.pad(emptySub, 0, 6, 0, 16)
            emptyCard.addView(emptySub)

            val createBtn = MaterialButton(this)
            createBtn.text = "新增快捷入口"
            createBtn.textSize = 14f
            createBtn.isAllCaps = false
            createBtn.setTextColor(BudgetUiKit.onPrimaryColor(sUi))
            createBtn.backgroundTintList = ColorStateList.valueOf(sUi.accent)
            createBtn.rippleColor = ColorStateList.valueOf(sUi.accentSoft)
            createBtn.cornerRadius = sUi.dp(20f)
            createBtn.elevation = 0f
            createBtn.setOnClickListener { showEditDialog(-1) }
            emptyCard.addView(createBtn, LinearLayout.LayoutParams(-2, sUi.dp(42f)))

            listContainer.addView(emptyCard, LinearLayout.LayoutParams(-1, -2))
            return
        }

        val count = entries.size
        for (i in 0 until count) {
            val index = i
            val entry = entries[i]
            val mode = if (count == 1) 3 else if (i == 0) 0 else if (i == count - 1) 2 else 1

            val row = sUi.row()
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = sUi.segmentedShape(sUi.surface, mode)
            sUi.pad(row, 14, 12, 8, 12)

            val iconRes = if ("transfer" == entry.direction) {
                R.drawable.category_ref_ic_type_transfer
            } else {
                CategoryStore.iconResource(categoryMap, entry.categoryId, "income" == entry.direction)
            }
            val iconCircle = BudgetUiKit.makeCircleIcon(
                this, iconRes, BudgetUiKit.resolveIconColor(i), sUi
            )
            if (!entry.enabled) iconCircle.alpha = 0.45f
            val iconLp = LinearLayout.LayoutParams(sUi.dp(28f), sUi.dp(28f))
            iconLp.rightMargin = sUi.dp(12f)
            row.addView(iconCircle, iconLp)

            val info = sUi.col()
            val titleText = if (entry.enabled) entry.label else "${entry.label}（已停用）"
            val title = sUi.label(titleText, 15, if (entry.enabled) sUi.text else sUi.muted, true)
            info.addView(title)

            val subText = buildSubtitle(entry, categoryNames, accountNames)
            val sub = sUi.label(subText, 12, sUi.muted, false)
            sUi.pad(sub, 0, 3, 0, 0)
            info.addView(sub)

            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

            val up = sUi.label("↑", 16, if (i > 0) sUi.accent else sUi.muted, true)
            up.gravity = Gravity.CENTER
            up.isEnabled = i > 0
            up.setOnClickListener {
                Collections.swap(entries, index, index - 1)
                saveEntries(this, entries)
                render()
            }
            row.addView(up, LinearLayout.LayoutParams(sUi.dp(36f), sUi.dp(36f)))

            val down = sUi.label("↓", 16, if (i < count - 1) sUi.accent else sUi.muted, true)
            down.gravity = Gravity.CENTER
            down.isEnabled = i < count - 1
            down.setOnClickListener {
                Collections.swap(entries, index, index + 1)
                saveEntries(this, entries)
                render()
            }
            row.addView(down, LinearLayout.LayoutParams(sUi.dp(36f), sUi.dp(36f)))

            row.setOnClickListener { showEditDialog(index) }
            listContainer.addView(row, LinearLayout.LayoutParams(-1, -2))
            if (i < count - 1) {
                sUi.gap(listContainer, 2)
            }
        }
    }

    private fun showEditDialog(editIndex: Int) {
        val sUi = ui ?: return
        val entries = listEntries(this).toMutableList()
        val existing = if (editIndex in entries.indices) entries[editIndex] else null

        val allCategories = loadAllCategories()
        val accounts = loadAccountOptions()

        val form = sUi.col()
        sUi.pad(form, 20, 8, 20, 8)

        val nameLabel = sUi.label("入口名称", 13, sUi.muted, true)
        form.addView(nameLabel)
        val labelInput = EditText(this)
        labelInput.isSingleLine = true
        labelInput.hint = "例如：早餐、打车、咖啡"
        BudgetUiKit.styleEditText(labelInput, sUi)
        if (existing != null) labelInput.setText(existing.label)
        form.addView(labelInput)

        sUi.gap(form, 10)
        val dirLabel = sUi.label("收支类型", 13, sUi.muted, true)
        form.addView(dirLabel)
        val dirSpinner = Spinner(this)
        dirSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, DIRECTION_LABELS)
        dirSpinner.setSelection(if (existing != null) indexOfDirection(existing.direction) else 0)
        form.addView(dirSpinner)

        sUi.gap(form, 10)
        val catLabel = sUi.label("默认分类", 13, sUi.muted, true)
        form.addView(catLabel)
        val catSpinner = Spinner(this)
        form.addView(catSpinner)

        val visibleCats = ArrayList<CategoryStore.Category>()
        var selectedCategoryId = existing?.categoryId ?: "other"
        val refreshCategories = Runnable {
            visibleCats.clear()
            val dir = DIRECTIONS[dirSpinner.selectedItemPosition.coerceIn(0, 2)]
            if ("transfer" == dir) {
                visibleCats.add(CategoryStore.Category("transfer", "账户互转", "all", "transfer", false, 900))
                catSpinner.isEnabled = false
            } else {
                catSpinner.isEnabled = true
                for (c in allCategories) {
                    if (c.matchesDirection(dir)) {
                        visibleCats.add(c)
                    }
                }
            }
            val catNames = ArrayList<String>()
            var sel = 0
            for (i in visibleCats.indices) {
                val c = visibleCats[i]
                catNames.add(c.name)
                if (c.id == selectedCategoryId) {
                    sel = i
                }
            }
            catSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, catNames)
            catSpinner.setSelection(sel)
        }
        refreshCategories.run()

        dirSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (visibleCats.isNotEmpty() && catSpinner.selectedItemPosition >= 0) {
                    val idx = catSpinner.selectedItemPosition.coerceAtMost(visibleCats.size - 1)
                    selectedCategoryId = visibleCats[idx].id
                }
                refreshCategories.run()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        sUi.gap(form, 10)
        val accLabel = sUi.label("默认账户", 13, sUi.muted, true)
        form.addView(accLabel)
        val accSpinner = Spinner(this)
        val accLabels = ArrayList<String>()
        var selectedAccIdx = 0
        for (i in accounts.indices) {
            accLabels.add(accounts[i].label)
            if (existing != null && accounts[i].id == existing.accountId) {
                selectedAccIdx = i
            }
        }
        accSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, accLabels)
        accSpinner.setSelection(selectedAccIdx)
        form.addView(accSpinner)

        sUi.gap(form, 10)
        val amtLabel = sUi.label("默认金额（选填）", 13, sUi.muted, true)
        form.addView(amtLabel)
        val amountInput = EditText(this)
        amountInput.isSingleLine = true
        amountInput.hint = "留空则每次手动输入"
        amountInput.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        BudgetUiKit.styleEditText(amountInput, sUi)
        if (existing != null) amountInput.setText(existing.defaultAmount)
        form.addView(amountInput)

        sUi.gap(form, 10)
        val enabledBox = CheckBox(this)
        enabledBox.text = "启用此快捷入口"
        enabledBox.setTextColor(sUi.text)
        enabledBox.buttonTintList = BudgetUiKit.checkTintList(sUi)
        enabledBox.isChecked = existing == null || existing.enabled
        form.addView(enabledBox)

        val scroll = ScrollView(this)
        scroll.addView(form)

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "新增快捷入口" else "编辑快捷入口")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
        if (existing != null) {
            builder.setNeutralButton("删除", null)
        }

        val dialog = builder.create()
        dialog.setOnShowListener {
            if (existing != null) {
                dialog.getButton(-3)?.setOnClickListener {
                    MaterialAlertDialogBuilder(this)
                        .setMessage("删除快捷入口“${existing.label}”？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除") { _, _ ->
                            entries.removeAt(editIndex)
                            saveEntries(this, entries)
                            dialog.dismiss()
                            render()
                        }
                        .show()
                }
            }
            dialog.getButton(-1)?.setOnClickListener {
                val label = labelInput.text.toString().trim()
                if (label.isEmpty() || label.length > 40) {
                    labelInput.error = "请输入 1–40 字的名称"
                    return@setOnClickListener
                }
                val amtText = amountInput.text.toString().trim()
                var normalizedAmt = ""
                if (amtText.isNotEmpty()) {
                    try {
                        val parsed = MoneyValues.parse(amtText, false)
                        if (parsed.signum() <= 0) {
                            amountInput.error = "默认金额须大于 0"
                            return@setOnClickListener
                        }
                        normalizedAmt = parsed.stripTrailingZeros().toPlainString()
                    } catch (e: IllegalArgumentException) {
                        amountInput.error = e.message
                        return@setOnClickListener
                    }
                }

                val dir = DIRECTIONS[dirSpinner.selectedItemPosition.coerceIn(0, 2)]
                var catId = "other"
                if (visibleCats.isNotEmpty() && catSpinner.selectedItemPosition >= 0) {
                    val cIdx = catSpinner.selectedItemPosition.coerceAtMost(visibleCats.size - 1)
                    catId = visibleCats[cIdx].id
                }
                var accId = ""
                if (accounts.isNotEmpty() && accSpinner.selectedItemPosition >= 0) {
                    val aIdx = accSpinner.selectedItemPosition.coerceAtMost(accounts.size - 1)
                    accId = accounts[aIdx].id
                }

                val updated = QuickEntry(
                    existing?.id ?: UUID.randomUUID().toString(),
                    label,
                    dir,
                    catId,
                    accId,
                    normalizedAmt,
                    enabledBox.isChecked
                )
                if (existing == null) {
                    entries.add(updated)
                } else {
                    entries[editIndex] = updated
                }
                saveEntries(this, entries)
                dialog.dismiss()
                render()
                Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
            }
        }
        dialog.show()
    }

    private fun loadAllCategories(): List<CategoryStore.Category> {
        val ledger = Ledger(this)
        return try {
            CategoryStore.list(ledger.readableDatabase, "all")
        } finally {
            ledger.close()
        }
    }

    private fun loadCategoryMap(): Map<String, CategoryStore.Category> {
        val ledger = Ledger(this)
        return try {
            CategoryStore.byId(ledger.readableDatabase)
        } finally {
            ledger.close()
        }
    }

    private fun loadAccountOptions(): List<AccountOption> {
        val list = ArrayList<AccountOption>()
        list.add(AccountOption("", "不关联账户"))
        val ledger = Ledger(this)
        try {
            val db = ledger.readableDatabase
            db.rawQuery(
                "SELECT id, name, account_group FROM asset_accounts ORDER BY sort_order, rowid",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1)
                    val group = c.getString(2)
                    val label = if (group.isNullOrEmpty()) name else "$name · $group"
                    list.add(AccountOption(id, label))
                }
            }
        } catch (_: Exception) {
        } finally {
            ledger.close()
        }
        return list
    }

    private fun loadAccountNameMap(): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (opt in loadAccountOptions()) {
            if (opt.id.isNotEmpty()) {
                map[opt.id] = opt.label
            }
        }
        return map
    }

    companion object {
        const val PREFS_NAME = "quick_entries"
        private const val KEY_ITEMS = "items"
        private val DIRECTIONS = arrayOf("expenses", "income", "transfer")
        private val DIRECTION_LABELS = arrayOf("支出", "收入", "转账")

        @JvmStatic
        fun start(context: Context?) {
            if (context == null) return
            val intent = Intent(context, QuickEntryActivity::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        private fun prefs(context: Context): SharedPreferences {
            return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }

        @JvmStatic
        fun listEntries(context: Context?): List<QuickEntry> {
            val out = ArrayList<QuickEntry>()
            if (context == null) return out
            val raw = prefs(context).getString(KEY_ITEMS, "[]") ?: "[]"
            try {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val entry = QuickEntry.fromJson(arr.optJSONObject(i))
                    if (entry != null) out.add(entry)
                }
            } catch (_: JSONException) {
            }
            return out
        }

        private fun saveEntries(context: Context, entries: List<QuickEntry>) {
            val arr = JSONArray()
            for (entry in entries) {
                try {
                    arr.put(entry.toJson())
                } catch (_: JSONException) {
                }
            }
            prefs(context).edit().putString(KEY_ITEMS, arr.toString()).apply()
        }

        @JvmStatic
        fun exportJson(context: Context): JSONObject {
            val out = JSONObject()
            try {
                val arr = JSONArray()
                for (entry in listEntries(context)) {
                    arr.put(entry.toJson())
                }
                out.put(KEY_ITEMS, arr)
            } catch (_: JSONException) {
            }
            return out
        }

        @JvmStatic
        fun importJson(context: Context?, json: JSONObject?) {
            if (context == null || json == null) return
            val arr = json.optJSONArray(KEY_ITEMS) ?: return
            val imported = ArrayList<QuickEntry>()
            for (i in 0 until arr.length()) {
                val entry = QuickEntry.fromJson(arr.optJSONObject(i))
                if (entry != null) imported.add(entry)
            }
            saveEntries(context, imported)
        }

        private fun buildSubtitle(
            entry: QuickEntry,
            categoryNames: Map<String, String>,
            accountNames: Map<String, String>
        ): String {
            val sb = StringBuilder()
            sb.append(DIRECTION_LABELS[indexOfDirection(entry.direction)])
            if ("transfer" != entry.direction) {
                val catName = categoryNames[entry.categoryId]
                sb.append(" · ").append(catName ?: entry.categoryId)
            }
            if (entry.accountId.isNotEmpty()) {
                val accName = accountNames[entry.accountId]
                sb.append(" · ").append(accName ?: "账户不存在")
            }
            if (entry.defaultAmount.isNotEmpty()) {
                sb.append(" · ¥").append(entry.defaultAmount)
            }
            return sb.toString()
        }

        private fun normalizeDirection(dir: String?): String {
            if ("income" == dir) return "income"
            if ("transfer" == dir) return "transfer"
            return "expenses"
        }

        private fun indexOfDirection(dir: String?): Int {
            if ("income" == dir) return 1
            if ("transfer" == dir) return 2
            return 0
        }
    }
}
