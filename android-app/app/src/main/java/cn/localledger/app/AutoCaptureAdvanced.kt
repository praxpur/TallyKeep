package cn.localledger.app

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.res.ColorStateList
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.LinkedHashMap
import java.util.LinkedHashSet
import java.util.Locale
import java.util.UUID

/**
 * Phase 5D-1: Auto Capture Advanced settings screen.
 * Provides three tabs:
 * 1. 监听应用 (Custom monitored package rules in SharedPreferences "auto_custom_pkgs")
 * 2. 默认分类 (Source -> default expense/income category in SharedPreferences "auto_default_types")
 * 3. 识别草稿箱 (Unconfirmed/raw recognition drafts in SQLite table "auto_drafts")
 */
class AutoCaptureAdvanced : Activity() {

    class PackageRule(
        @JvmField val packageName: String,
        @JvmField val label: String,
        @JvmField val enabled: Boolean,
        @JvmField val builtin: Boolean
    )

    class Draft(
        @JvmField val id: String,
        @JvmField val rawText: String,
        @JvmField val packageName: String,
        @JvmField val amount: String,
        @JvmField val direction: String,
        @JvmField val merchant: String,
        @JvmField val suggestedCategory: String,
        @JvmField val createdAt: Long
    )

    private lateinit var ui: SettingsUi
    private lateinit var tabBar: LinearLayout
    private lateinit var pageBody: LinearLayout
    private var activeTab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        ui = SettingsUi.create(this)

        val root = ui.applyWindow()
        root.addView(ui.toolbar("自动记账高级设置") { finish() })

        tabBar = ui.row()
        val tabHolderBg = GradientDrawable()
        tabHolderBg.setColor(ui.surface)
        tabHolderBg.cornerRadius = ui.dp(24f).toFloat()
        tabBar.background = tabHolderBg
        ui.pad(tabBar, 4, 4, 4, 4)
        val tbp = LinearLayout.LayoutParams(-1, -2)
        tbp.setMargins(ui.dp(16f), ui.dp(4f), ui.dp(16f), ui.dp(8f))
        root.addView(tabBar, tbp)

        val scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        pageBody = ui.col()
        ui.pad(pageBody, 16, 4, 16, 24)
        scroll.addView(pageBody)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        renderTabs()
        renderPage()
    }

    override fun onResume() {
        super.onResume()
        if (!AppearanceSettings.refreshIfChanged(this)) {
            renderPage()
        }
    }

    private fun primaryContainer(): Int = if (ui.dark) 0xFF184974.toInt() else 0xFFD1E4FF.toInt()

    private fun onPrimaryContainer(): Int = if (ui.dark) 0xFFD1E4FF.toInt() else 0xFF184974.toInt()

    private fun surfaceHigh(): Int = if (ui.dark) 0xFF272A2F.toInt() else 0xFFE6E8EE.toInt()

    private fun errorContainer(): Int = if (ui.dark) 0xFF93000A.toInt() else 0xFFFFDAD6.toInt()

    private fun segmentedRipple(fillColor: Int, mode: Int): Drawable {
        val content = ui.segmentedShape(fillColor, mode)
        val mask = ui.segmentedShape(Color.WHITE, mode)
        return RippleDrawable(
            ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)), content, mask
        )
    }

    private fun settingRow(title: String, detail: String?, mode: Int, click: Runnable?): View {
        val r = ui.row()
        r.minimumHeight = ui.dp(56f)
        ui.pad(r, 16, 10, 14, 10)
        r.background = segmentedRipple(ui.surface, mode)
        val c = ui.col()
        c.addView(ui.label(title, 15, ui.text, false))
        if (!detail.isNullOrEmpty()) {
            val sub = ui.label(detail, 12, ui.muted, false)
            ui.pad(sub, 0, 2, 0, 0)
            c.addView(sub)
        }
        r.addView(c, LinearLayout.LayoutParams(0, -2, 1f))
        val chevron = ImageView(this)
        chevron.setImageResource(R.drawable.refund_ic_arrow_right_small)
        chevron.imageTintList = ColorStateList.valueOf(ui.muted)
        val clp = LinearLayout.LayoutParams(ui.dp(18f), ui.dp(18f))
        clp.leftMargin = ui.dp(8f)
        r.addView(chevron, clp)
        if (click != null) r.setOnClickListener { click.run() }
        return r
    }

    private fun addDialogInput(form: LinearLayout, hint: String, inputType: Int, multiLine: Boolean): EditText {
        val box = ui.col()
        box.minimumHeight = ui.dp(48f)
        box.gravity = Gravity.CENTER_VERTICAL
        box.background = ui.shape(surfaceHigh(), 12f)
        ui.pad(box, 14, 6, 14, 6)
        val input = EditText(this)
        input.background = null
        input.hint = hint
        input.textSize = 15f
        input.setTextColor(ui.text)
        input.setHintTextColor(ui.muted)
        input.inputType = inputType
        if (multiLine) {
            input.minLines = 2
        } else {
            input.setSingleLine(true)
        }
        box.addView(input)
        form.addView(box)
        return input
    }

    private fun showDialog(
        builder: MaterialAlertDialogBuilder,
        positiveDestructive: Boolean,
        neutralDestructive: Boolean
    ) {
        val dialog = builder.create()
        dialog.setOnShowListener {
            val pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
            if (pos != null) {
                pos.setTextColor(if (positiveDestructive) BudgetUiKit.errorColor(ui) else ui.accent)
            }
            val neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE)
            neg?.setTextColor(ui.muted)
            val neu = dialog.getButton(DialogInterface.BUTTON_NEUTRAL)
            if (neu != null) {
                neu.setTextColor(if (neutralDestructive) BudgetUiKit.errorColor(ui) else ui.accent)
            }
        }
        dialog.show()
    }

    private fun renderTabs() {
        tabBar.removeAllViews()
        val titles = arrayOf("监听应用", "默认分类", "识别草稿箱")
        for (i in titles.indices) {
            val selected = i == activeTab
            val tab = ui.label(titles[i], 14, if (selected) onPrimaryContainer() else ui.muted, selected)
            tab.gravity = Gravity.CENTER
            ui.pad(tab, 8, 10, 8, 10)
            tab.background = if (selected) ui.shape(primaryContainer(), 20f) else null
            tab.setOnClickListener {
                if (activeTab != i) {
                    activeTab = i
                    renderTabs()
                    renderPage()
                }
            }
            tabBar.addView(tab, LinearLayout.LayoutParams(0, -2, 1f))
        }
    }

    private fun renderPage() {
        pageBody.removeAllViews()
        when (activeTab) {
            0 -> renderCustomPackagesTab()
            1 -> renderDefaultCategoriesTab()
            else -> renderDraftsTab()
        }
    }

    private fun renderCustomPackagesTab() {
        val tip = ui.col()
        ui.pad(tip, 16, 12, 16, 12)
        tip.background = ui.shape(primaryContainer(), 16f)
        tip.addView(ui.label("自定义监听应用包名", 14, onPrimaryContainer(), true))
        val sub = ui.label("开启后将允许自动识别对应应用的支付与订单页面；可添加额外应用包名。", 12, onPrimaryContainer(), false)
        ui.pad(sub, 0, 4, 0, 0)
        tip.addView(sub)
        pageBody.addView(tip)
        ui.gap(pageBody, 12)

        val addBtn = MaterialButton(this)
        addBtn.text = "添加自定义包名"
        addBtn.textSize = 14f
        addBtn.setTextColor(BudgetUiKit.onPrimaryColor(ui))
        addBtn.backgroundTintList = ColorStateList.valueOf(ui.accent)
        addBtn.cornerRadius = ui.dp(24f)
        addBtn.minimumHeight = ui.dp(48f)
        addBtn.insetTop = 0
        addBtn.insetBottom = 0
        addBtn.setIconResource(R.drawable.reference_ic_action_add)
        addBtn.iconTint = ColorStateList.valueOf(BudgetUiKit.onPrimaryColor(ui))
        addBtn.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        addBtn.rippleColor = ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark))
        addBtn.setOnClickListener { showAddPackageDialog() }
        pageBody.addView(addBtn, LinearLayout.LayoutParams(-1, -2))

        pageBody.addView(ui.sectionTitle("已配置应用"))
        val rules = getCustomPackages(this)
        for (i in rules.indices) {
            val rule = rules[i]
            val mode = segmentedMode(i, rules.size)
            val row = ui.row()
            row.minimumHeight = ui.dp(56f)
            ui.pad(row, 16, 10, 14, 10)
            row.background = segmentedRipple(ui.surface, mode)

            val info = ui.col()
            info.addView(ui.label(rule.label + if (rule.builtin) "" else "（自定义）", 15, ui.text, false))
            val pkgView = ui.label(rule.packageName, 12, ui.muted, false)
            ui.pad(pkgView, 0, 2, 0, 0)
            info.addView(pkgView)
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

            val sw = MaterialSwitch(this)
            BudgetUiKit.styleSwitch(sw, ui)
            sw.isChecked = rule.enabled
            sw.setOnCheckedChangeListener { _, isChecked ->
                val updated = ArrayList<PackageRule>()
                for (r in getCustomPackages(this)) {
                    if (r.packageName == rule.packageName) {
                        updated.add(PackageRule(r.packageName, r.label, isChecked, r.builtin))
                    } else {
                        updated.add(r)
                    }
                }
                saveCustomPackages(this, updated)
            }
            row.addView(sw)

            if (!rule.builtin) {
                row.setOnClickListener { showCustomPackageOptions(rule) }
            } else {
                row.setOnClickListener { sw.toggle() }
            }
            pageBody.addView(row)
            if (i < rules.size - 1) ui.gap(pageBody, 2)
        }
    }

    private fun showAddPackageDialog() {
        val form = ui.col()
        ui.pad(form, 20, 10, 20, 8)

        val pkgInput = addDialogInput(form, "应用包名（如 com.example.pay）", InputType.TYPE_CLASS_TEXT, false)
        ui.gap(form, 10)
        val labelInput = addDialogInput(form, "显示名称（可选，如 某某支付）", InputType.TYPE_CLASS_TEXT, false)

        showDialog(
            MaterialAlertDialogBuilder(this)
                .setTitle("添加监听包名")
                .setView(form)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存") { _, _ ->
                    val pkg = pkgInput.text.toString().trim()
                    val label = labelInput.text.toString().trim()
                    if (pkg.isEmpty() || pkg.contains(" ") || !pkg.contains(".")) {
                        Toast.makeText(this, "请输入有效的 Android 应用包名", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    val current = getCustomPackages(this).toMutableList()
                    for (r in current) {
                        if (r.packageName == pkg) {
                            Toast.makeText(this, "该包名已存在", Toast.LENGTH_SHORT).show()
                            return@setPositiveButton
                        }
                    }
                    current.add(PackageRule(pkg, label.ifEmpty { pkg }, true, false))
                    saveCustomPackages(this, current)
                    renderPage()
                },
            positiveDestructive = false,
            neutralDestructive = false
        )
    }

    private fun showCustomPackageOptions(rule: PackageRule) {
        showDialog(
            MaterialAlertDialogBuilder(this)
                .setTitle(rule.label)
                .setMessage("包名：" + rule.packageName)
                .setNegativeButton("关闭", null)
                .setNeutralButton("移除") { _, _ ->
                    val next = ArrayList<PackageRule>()
                    for (r in getCustomPackages(this)) {
                        if (r.packageName != rule.packageName) next.add(r)
                    }
                    saveCustomPackages(this, next)
                    renderPage()
                },
            positiveDestructive = false,
            neutralDestructive = true
        )
    }

    private fun renderDefaultCategoriesTab() {
        val tip = ui.col()
        ui.pad(tip, 16, 12, 16, 12)
        tip.background = ui.shape(primaryContainer(), 16f)
        tip.addView(ui.label("来源默认分类映射", 14, onPrimaryContainer(), true))
        val sub = ui.label("当自动识别未匹配到具体商户规则时，将按应用/来源自动套用此处设置的默认支出或收入分类。", 12, onPrimaryContainer(), false)
        ui.pad(sub, 0, 4, 0, 0)
        tip.addView(sub)
        pageBody.addView(tip)

        val categoryMap: Map<String, CategoryStore.Category>
        val ledger = Ledger(this)
        try {
            categoryMap = CategoryStore.byId(ledger.readableDatabase)
        } finally {
            ledger.close()
        }

        val sources = ArrayList<String>()
        for (r in getCustomPackages(this)) {
            if (!sources.contains(r.label)) sources.add(r.label)
        }

        pageBody.addView(ui.sectionTitle("按应用来源设置"))
        for (i in sources.indices) {
            val source = sources[i]
            val expId = getDefaultCategory(this, source, "expenses")
            val incId = getDefaultCategory(this, source, "income")
            val expName = if (expId.isEmpty()) "未设置" else CategoryStore.displayName(categoryMap, expId)
            val incName = if (incId.isEmpty()) "未设置" else CategoryStore.displayName(categoryMap, incId)

            val detail = "支出默认：$expName   ·   收入默认：$incName"
            val item = settingRow(source, detail, segmentedMode(i, sources.size)) {
                showSourceDirectionDialog(source)
            }
            pageBody.addView(item)
            if (i < sources.size - 1) ui.gap(pageBody, 2)
        }
    }

    private fun showSourceDirectionDialog(source: String) {
        val actions = arrayOf("设置支出默认分类", "设置收入默认分类", "清除该来源全部默认分类")
        showDialog(
            MaterialAlertDialogBuilder(this)
                .setTitle(source)
                .setItems(actions) { _, which ->
                    when (which) {
                        0 -> showPickCategoryDialog(source, "expenses")
                        1 -> showPickCategoryDialog(source, "income")
                        else -> {
                            setDefaultCategory(this, source, "expenses", "")
                            setDefaultCategory(this, source, "income", "")
                            renderPage()
                        }
                    }
                }
                .setNegativeButton("取消", null),
            positiveDestructive = false,
            neutralDestructive = false
        )
    }

    private fun showPickCategoryDialog(source: String, direction: String) {
        val categories: List<CategoryStore.Category>
        val ledger = Ledger(this)
        try {
            categories = CategoryStore.list(ledger.readableDatabase, direction)
        } finally {
            ledger.close()
        }
        val names = Array(categories.size) { i -> categories[i].name }
        val dirLabel = if ("income" == direction) "收入" else "支出"
        showDialog(
            MaterialAlertDialogBuilder(this)
                .setTitle("$source · ${dirLabel}默认分类")
                .setItems(names) { _, which ->
                    setDefaultCategory(this, source, direction, categories[which].id)
                    renderPage()
                }
                .setNeutralButton("恢复未设置") { _, _ ->
                    setDefaultCategory(this, source, direction, "")
                    renderPage()
                }
                .setNegativeButton("取消", null),
            positiveDestructive = false,
            neutralDestructive = false
        )
    }

    private fun renderDraftsTab() {
        val drafts = loadDrafts()
        val categoryMap: Map<String, CategoryStore.Category>
        val ledger = Ledger(this)
        try {
            categoryMap = CategoryStore.byId(ledger.readableDatabase)
        } finally {
            ledger.close()
        }

        val headerRow = ui.row()
        headerRow.minimumHeight = ui.dp(56f)
        ui.pad(headerRow, 16, 10, 12, 10)
        headerRow.background = ui.shape(ui.surface, 16f)
        val countLabel = ui.label("待处理草稿：${drafts.size} 条", 14, ui.text, true)
        headerRow.addView(countLabel, LinearLayout.LayoutParams(0, -2, 1f))

        val addDraftBtn = ui.label("+ 新建草稿", 13, onPrimaryContainer(), true)
        addDraftBtn.gravity = Gravity.CENTER
        addDraftBtn.minimumHeight = ui.dp(32f)
        addDraftBtn.background = ui.shape(primaryContainer(), 16f)
        ui.pad(addDraftBtn, 12, 6, 12, 6)
        addDraftBtn.setOnClickListener { showCreateDraftDialog() }
        headerRow.addView(addDraftBtn)

        if (drafts.isNotEmpty()) {
            val clearBtn = ui.label("清空", 13, BudgetUiKit.errorColor(ui), true)
            clearBtn.gravity = Gravity.CENTER
            clearBtn.minimumHeight = ui.dp(32f)
            clearBtn.background = ui.shape(errorContainer(), 16f)
            ui.pad(clearBtn, 12, 6, 12, 6)
            val cbp = LinearLayout.LayoutParams(-2, -2)
            cbp.leftMargin = ui.dp(8f)
            clearBtn.setOnClickListener { confirmClearDrafts() }
            headerRow.addView(clearBtn, cbp)
        }
        pageBody.addView(headerRow)
        ui.gap(pageBody, 12)

        if (drafts.isEmpty()) {
            val empty = ui.col()
            empty.gravity = Gravity.CENTER
            ui.pad(empty, 16, 36, 16, 36)
            empty.background = ui.shape(ui.surface, 16f)
            val t1 = ui.label("暂无识别草稿", 16, ui.text, true)
            t1.gravity = Gravity.CENTER
            empty.addView(t1)
            val t2 = ui.label("自动识别未能直接入账的原始文本会暂存在这里，方便核对或转为账单。", 12, ui.muted, false)
            t2.gravity = Gravity.CENTER
            ui.pad(t2, 8, 6, 8, 0)
            empty.addView(t2)
            pageBody.addView(empty)
            return
        }

        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        for (i in drafts.indices) {
            val d = drafts[i]
            val income = "income" == d.direction
            val title = (if (income) "收入" else "支出") + " ¥" + d.amount +
                if (d.merchant.isEmpty()) "" else " · " + d.merchant
            val catName = CategoryStore.displayName(categoryMap, d.suggestedCategory)
            val pkgLabel = resolvePackageLabel(d.packageName)
            var preview = d.rawText.replace('\n', ' ').trim()
            if (preview.length > 42) preview = preview.substring(0, 42) + "…"
            val detail = fmt.format(Date(d.createdAt)) +
                (if (pkgLabel.isEmpty()) "" else " · $pkgLabel") +
                " · 建议分类：" + catName +
                if (preview.isEmpty()) "" else "\n$preview"

            val item = settingRow(title, detail, segmentedMode(i, drafts.size)) {
                showDraftDetailDialog(d, catName, pkgLabel)
            }
            pageBody.addView(item)
            if (i < drafts.size - 1) ui.gap(pageBody, 2)
        }
    }

    private fun loadDrafts(): List<Draft> {
        val list = ArrayList<Draft>()
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.rawQuery(
                "SELECT id,raw_text,package_name,amount,direction,merchant,suggested_category,created_at FROM " +
                    TABLE_DRAFTS + " ORDER BY created_at DESC", null
            ).use { c ->
                while (c.moveToNext()) {
                    list.add(
                        Draft(
                            c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                            c.getString(4), c.getString(5), c.getString(6), c.getLong(7)
                        )
                    )
                }
            }
        } finally {
            ledger.close()
        }
        return list
    }

    private fun resolvePackageLabel(packageName: String?): String {
        if (packageName.isNullOrBlank()) return ""
        for (r in getCustomPackages(this)) {
            if (r.packageName == packageName) return r.label
        }
        return packageName
    }

    private fun showDraftDetailDialog(draft: Draft, catName: String, pkgLabel: String) {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
        val msg = StringBuilder()
        msg.append("金额：¥").append(draft.amount).append("（")
            .append(if ("income" == draft.direction) "收入" else "支出").append("）\n")
        if (draft.merchant.isNotEmpty()) msg.append("商户：").append(draft.merchant).append("\n")
        if (pkgLabel.isNotEmpty()) msg.append("来源：").append(pkgLabel).append("\n")
        msg.append("建议分类：").append(catName).append("\n")
        msg.append("时间：").append(fmt.format(Date(draft.createdAt))).append("\n")
        if (draft.rawText.isNotEmpty()) msg.append("\n原始文本：\n").append(draft.rawText)

        showDialog(
            MaterialAlertDialogBuilder(this)
                .setTitle("识别草稿详情")
                .setMessage(msg.toString())
                .setPositiveButton("直接入账") { _, _ -> convertDraftToBill(draft) }
                .setNeutralButton("转为待确认") { _, _ -> convertDraftToCandidate(draft) }
                .setNegativeButton("删除草稿") { _, _ ->
                    deleteDraft(draft.id)
                    renderPage()
                },
            positiveDestructive = false,
            neutralDestructive = false
        )
    }

    private fun convertDraftToBill(draft: Draft) {
        val ledger = Ledger(this)
        try {
            val amt = MoneyValues.parse(draft.amount, false)
            if (amt.signum() <= 0) {
                Toast.makeText(this, "草稿金额须大于 0 才能入账", Toast.LENGTH_SHORT).show()
                return
            }
            var source = resolvePackageLabel(draft.packageName)
            if (source.isEmpty()) source = "自动草稿"
            var category = draft.suggestedCategory.ifEmpty { "other" }
            if ("other" == category) {
                val defCat = getDefaultCategory(this, source, draft.direction)
                if (defCat.isNotEmpty()) category = defCat
            }

            val bill = JSONObject()
            bill.put("billId", UUID.randomUUID().toString())
            bill.put("transactionTime", if (draft.createdAt > 0) draft.createdAt else System.currentTimeMillis())
            bill.put("amount", amt.toPlainString())
            bill.put("transactionType", draft.direction)
            bill.put("category", category)
            bill.put("merchant_name", draft.merchant)
            bill.put("paymentSource", source)
            bill.put("remarks", draft.rawText)
            bill.put("type", "auto_bill")
            bill.put("isDuplicate", false)

            ledger.insertManualBill(bill)
            deleteDraft(draft.id)
            Toast.makeText(this, "已转为正式账单", Toast.LENGTH_SHORT).show()
            renderPage()
        } catch (e: Exception) {
            Toast.makeText(this, "入账失败：" + e.message, Toast.LENGTH_LONG).show()
        } finally {
            ledger.close()
        }
    }

    private fun convertDraftToCandidate(draft: Draft) {
        val ledger = Ledger(this)
        try {
            var source = resolvePackageLabel(draft.packageName)
            if (source.isEmpty()) source = "自动草稿"
            var category = draft.suggestedCategory.ifEmpty { "other" }
            if ("other" == category) {
                val defCat = getDefaultCategory(this, source, draft.direction)
                if (defCat.isNotEmpty()) category = defCat
            }
            val suggestion = AutoCategory.Suggestion(category, "来自识别草稿箱")
            ledger.candidate(
                sanitizeAmount(draft.amount),
                draft.direction,
                "草稿转换",
                source,
                draft.merchant,
                suggestion
            )
            deleteDraft(draft.id)
            Toast.makeText(this, "已移入待确认账单", Toast.LENGTH_SHORT).show()
            renderPage()
        } catch (e: Exception) {
            Toast.makeText(this, "转换失败：" + e.message, Toast.LENGTH_LONG).show()
        } finally {
            ledger.close()
        }
    }

    private fun deleteDraft(id: String) {
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            ensure(db)
            db.delete(TABLE_DRAFTS, "id=?", arrayOf(id))
        } finally {
            ledger.close()
        }
    }

    private fun confirmClearDrafts() {
        showDialog(
            MaterialAlertDialogBuilder(this)
                .setTitle("清空识别草稿箱")
                .setMessage("确定删除全部暂存草稿？此操作不可恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空") { _, _ ->
                    val ledger = Ledger(this)
                    try {
                        val db = ledger.writableDatabase
                        ensure(db)
                        db.delete(TABLE_DRAFTS, null, null)
                    } finally {
                        ledger.close()
                    }
                    renderPage()
                },
            positiveDestructive = true,
            neutralDestructive = false
        )
    }

    private fun showCreateDraftDialog() {
        val form = ui.col()
        ui.pad(form, 20, 10, 20, 8)

        val amountInput = addDialogInput(
            form, "金额（如 28.50）",
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL, false
        )
        ui.gap(form, 10)
        val merchantInput = addDialogInput(form, "商户名称（可选）", InputType.TYPE_CLASS_TEXT, false)
        ui.gap(form, 10)
        val rawInput = addDialogInput(form, "原始识别文本", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, true)

        showDialog(
            MaterialAlertDialogBuilder(this)
                .setTitle("新建识别草稿")
                .setView(form)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存") { _, _ ->
                    var amtText = amountInput.text.toString().trim()
                    if (TextUtils.isEmpty(amtText)) amtText = "0"
                    try {
                        MoneyValues.parse(amtText, false)
                    } catch (e: IllegalArgumentException) {
                        Toast.makeText(this, e.message, Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    val merchant = merchantInput.text.toString().trim()
                    val raw = rawInput.text.toString().trim()
                    val s = AutoCategory.suggest("expenses", "支付成功", merchant)
                    val ledger = Ledger(this)
                    try {
                        saveDraft(ledger.writableDatabase, raw, "com.tencent.mm", amtText, "expenses", merchant, s.category)
                    } finally {
                        ledger.close()
                    }
                    renderPage()
                },
            positiveDestructive = false,
            neutralDestructive = false
        )
    }

    companion object {
        private const val PREF_CUSTOM_PKGS = "auto_custom_pkgs"
        private const val KEY_PKG_RULES = "rules_json"
        private const val PREF_DEFAULT_TYPES = "auto_default_types"
        private const val TABLE_DRAFTS = "auto_drafts"

        private val BUILTIN_PACKAGES = arrayOf(
            PackageRule("com.tencent.mm", "微信", true, true),
            PackageRule("com.eg.android.AlipayGphone", "支付宝", true, true),
            PackageRule("com.unionpay", "云闪付", false, true),
            PackageRule("com.sankuai.meituan", "美团", true, true),
            PackageRule("com.sankuai.meituan.takeoutnew", "美团外卖", true, true),
            PackageRule("com.jingdong.app.mall", "京东", true, true),
            PackageRule("com.xunmeng.pinduoduo", "拼多多", true, true),
            PackageRule("com.taobao.taobao", "淘宝", true, true),
            PackageRule("cn.qimate.bike", "7MA出行", true, true)
        )

        @JvmStatic
        fun start(context: Context) {
            val intent = Intent(context, AutoCaptureAdvanced::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        @JvmStatic
        fun ensure(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS " + TABLE_DRAFTS + "(" +
                    "id TEXT PRIMARY KEY," +
                    "raw_text TEXT NOT NULL DEFAULT ''," +
                    "package_name TEXT NOT NULL DEFAULT ''," +
                    "amount TEXT NOT NULL DEFAULT '0'," +
                    "direction TEXT NOT NULL DEFAULT 'expenses'," +
                    "merchant TEXT NOT NULL DEFAULT ''," +
                    "suggested_category TEXT NOT NULL DEFAULT 'other'," +
                    "created_at INTEGER NOT NULL DEFAULT 0" +
                    ")"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS auto_drafts_created_idx ON $TABLE_DRAFTS(created_at DESC)")
        }

        @JvmStatic
        fun getCustomPackages(context: Context): List<PackageRule> {
            val prefs = context.getSharedPreferences(PREF_CUSTOM_PKGS, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_PKG_RULES, "") ?: ""
            val list = ArrayList<PackageRule>()
            val seen = LinkedHashSet<String>()
            if (raw.isNotEmpty()) {
                try {
                    val arr = JSONArray(raw)
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val pkg = o.optString("packageName", "").trim()
                        if (pkg.isEmpty() || !seen.add(pkg)) continue
                        val label = o.optString("label", pkg).trim()
                        val enabled = o.optBoolean("enabled", true)
                        val builtin = o.optBoolean("builtin", false)
                        list.add(PackageRule(pkg, label.ifEmpty { pkg }, enabled, builtin))
                    }
                } catch (_: JSONException) {
                }
            }
            for (def in BUILTIN_PACKAGES) {
                if (seen.add(def.packageName)) {
                    list.add(def)
                }
            }
            return list
        }

        private fun saveCustomPackages(context: Context, rules: List<PackageRule>) {
            val arr = JSONArray()
            for (r in rules) {
                try {
                    val o = JSONObject()
                    o.put("packageName", r.packageName)
                    o.put("label", r.label)
                    o.put("enabled", r.enabled)
                    o.put("builtin", r.builtin)
                    arr.put(o)
                } catch (_: JSONException) {
                }
            }
            context.getSharedPreferences(PREF_CUSTOM_PKGS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PKG_RULES, arr.toString())
                .apply()
        }

        @JvmStatic
        fun getDefaultCategory(context: Context?, source: String?, direction: String?): String {
            if (context == null || source.isNullOrBlank()) return ""
            val normDir = normalizeDirection(direction)
            val prefs = context.getSharedPreferences(PREF_DEFAULT_TYPES, Context.MODE_PRIVATE)
            return prefs.getString(defaultTypeKey(source.trim(), normDir), "") ?: ""
        }

        @JvmStatic
        fun setDefaultCategory(context: Context?, source: String?, direction: String?, categoryId: String?) {
            if (context == null || source.isNullOrBlank()) return
            val key = defaultTypeKey(source.trim(), normalizeDirection(direction))
            val edit = context.getSharedPreferences(PREF_DEFAULT_TYPES, Context.MODE_PRIVATE).edit()
            if (categoryId.isNullOrBlank()) {
                edit.remove(key)
            } else {
                edit.putString(key, categoryId.trim())
            }
            edit.apply()
        }

        @JvmStatic
        fun saveDraft(
            db: SQLiteDatabase,
            rawText: String?,
            packageName: String?,
            amount: String?,
            direction: String?,
            merchant: String?,
            suggestedCategory: String?
        ): String {
            return saveDraft(db, rawText, packageName, amount, direction, merchant, suggestedCategory, System.currentTimeMillis())
        }

        @JvmStatic
        fun saveDraft(
            db: SQLiteDatabase,
            rawText: String?,
            packageName: String?,
            amount: String?,
            direction: String?,
            merchant: String?,
            suggestedCategory: String?,
            createdAt: Long
        ): String {
            ensure(db)
            val id = UUID.randomUUID().toString()
            val v = ContentValues()
            v.put("id", id)
            v.put("raw_text", rawText ?: "")
            v.put("package_name", packageName?.trim() ?: "")
            v.put("amount", sanitizeAmount(amount))
            v.put("direction", normalizeDirection(direction))
            v.put("merchant", merchant?.trim() ?: "")
            v.put("suggested_category", if (suggestedCategory.isNullOrBlank()) "other" else suggestedCategory.trim())
            v.put("created_at", if (createdAt > 0) createdAt else System.currentTimeMillis())
            db.insertOrThrow(TABLE_DRAFTS, null, v)
            return id
        }

        @JvmStatic
        @Throws(JSONException::class)
        fun exportJson(context: Context, db: SQLiteDatabase?): JSONObject {
            val out = JSONObject()

            val pkgArray = JSONArray()
            for (r in getCustomPackages(context)) {
                val o = JSONObject()
                o.put("packageName", r.packageName)
                o.put("label", r.label)
                o.put("enabled", r.enabled)
                o.put("builtin", r.builtin)
                pkgArray.put(o)
            }
            out.put("auto_custom_pkgs", pkgArray)

            val defaultTypes = JSONObject()
            val allDefaults = context.getSharedPreferences(PREF_DEFAULT_TYPES, Context.MODE_PRIVATE).all
            for ((k, v) in allDefaults) {
                if (v is String) {
                    defaultTypes.put(k, v)
                }
            }
            out.put("auto_default_types", defaultTypes)

            val drafts = JSONArray()
            if (db != null) {
                ensure(db)
                db.rawQuery(
                    "SELECT id,raw_text,package_name,amount,direction,merchant,suggested_category,created_at FROM " +
                        TABLE_DRAFTS + " ORDER BY created_at DESC", null
                ).use { c ->
                    while (c.moveToNext()) {
                        val d = JSONObject()
                        d.put("id", c.getString(0))
                        d.put("raw_text", c.getString(1))
                        d.put("package_name", c.getString(2))
                        d.put("amount", c.getString(3))
                        d.put("direction", c.getString(4))
                        d.put("merchant", c.getString(5))
                        d.put("suggested_category", c.getString(6))
                        d.put("created_at", c.getLong(7))
                        drafts.put(d)
                    }
                }
            }
            out.put("auto_drafts", drafts)
            return out
        }

        @JvmStatic
        @Throws(JSONException::class)
        fun importJson(context: Context, db: SQLiteDatabase?, data: JSONObject?): Int {
            if (data == null) return 0
            var count = 0

            val pkgArray = data.optJSONArray("auto_custom_pkgs")
            if (pkgArray != null) {
                val merged = LinkedHashMap<String, PackageRule>()
                for (existing in getCustomPackages(context)) {
                    merged[existing.packageName] = existing
                }
                for (i in 0 until pkgArray.length()) {
                    val o = pkgArray.getJSONObject(i)
                    val pkg = o.optString("packageName", "").trim()
                    if (pkg.isEmpty()) continue
                    val label = o.optString("label", pkg).trim()
                    val enabled = o.optBoolean("enabled", true)
                    val builtin = o.optBoolean("builtin", false)
                    merged[pkg] = PackageRule(pkg, label.ifEmpty { pkg }, enabled, builtin)
                    count++
                }
                saveCustomPackages(context, ArrayList(merged.values))
            }

            val defaultTypes = data.optJSONObject("auto_default_types")
            if (defaultTypes != null) {
                val edit = context.getSharedPreferences(PREF_DEFAULT_TYPES, Context.MODE_PRIVATE).edit()
                val keys = defaultTypes.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = defaultTypes.optString(k, "").trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) {
                        edit.putString(k, v)
                        count++
                    }
                }
                edit.apply()
            }

            val drafts = data.optJSONArray("auto_drafts")
            if (drafts != null && db != null) {
                ensure(db)
                for (i in 0 until drafts.length()) {
                    val d = drafts.getJSONObject(i)
                    var id = d.optString("id", "").trim()
                    if (id.isEmpty()) id = UUID.randomUUID().toString()
                    val v = ContentValues()
                    v.put("id", id)
                    v.put("raw_text", d.optString("raw_text", ""))
                    v.put("package_name", d.optString("package_name", ""))
                    v.put("amount", sanitizeAmount(d.optString("amount", "0")))
                    v.put("direction", normalizeDirection(d.optString("direction", "expenses")))
                    v.put("merchant", d.optString("merchant", ""))
                    v.put("suggested_category", d.optString("suggested_category", "other"))
                    v.put("created_at", d.optLong("created_at", System.currentTimeMillis()))
                    if (db.insertWithOnConflict(TABLE_DRAFTS, null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                        count++
                    }
                }
            }
            return count
        }

        private fun defaultTypeKey(source: String, direction: String): String = "$source:$direction"

        private fun normalizeDirection(direction: String?): String =
            if ("income" == direction) "income" else "expenses"

        private fun sanitizeAmount(amount: String?): String {
            if (amount.isNullOrBlank()) return "0"
            return try {
                MoneyValues.parse(amount.trim(), false).toPlainString()
            } catch (_: IllegalArgumentException) {
                "0"
            }
        }

        private fun segmentedMode(index: Int, total: Int): Int {
            if (total <= 1) return 3
            if (index == 0) return 0
            if (index == total - 1) return 2
            return 1
        }
    }
}
