package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.res.ColorStateList
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Full-screen window host for all secondary Settings screens and editors. */
class SettingsDetailActivity : Activity() {
    private var ui: SettingsUi? = null
    private lateinit var toolbarBar: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private var screen = SCREEN_ABOUT
    private var categoryId = ""
    private var initialDirection = "expenses"
    private var parentPicker = false
    private var presetParentId = ""
    private var pausedSinceCreate = false

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        resolveIntent(intent)

        val sUi = SettingsUi.create(this)
        ui = sUi
        val root = sUi.applyWindow()
        toolbarBar = sUi.toolbar("") { finish() }
        root.addView(toolbarBar)

        scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.isFillViewport = false
        scroll.clipToPadding = false
        body = sUi.col()
        sUi.pad(body, 16, 8, 16, 28)
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        render()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        resolveIntent(intent)
        render()
    }

    override fun onPause() {
        pausedSinceCreate = true
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (pausedSinceCreate) {
            pausedSinceCreate = false
            if (SCREEN_ENTRY_OPTIONS == screen ||
                SCREEN_APP_LOCK == screen ||
                SCREEN_CATEGORY_RULES == screen ||
                SCREEN_APPEARANCE == screen
            ) {
                render()
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == BackupReminders.REQUEST) {
            BackupReminders.onPermissionResult(this, requestCode, grantResults)
            if (!isFinishing) finish()
            return
        }
        if (requestCode == SmsCapture.REQUEST_SMS) {
            SmsCapture.onPermissionResult(this, requestCode, grantResults)
            if (!isFinishing) render()
        }
    }

    private fun resolveIntent(intent: Intent?) {
        if (intent == null) return
        val nextScreen = intent.getStringExtra(EXTRA_SCREEN)
        if (!nextScreen.isNullOrEmpty()) {
            screen = nextScreen
        }
        categoryId = intent.getStringExtra(EXTRA_CATEGORY_ID) ?: ""
        val nextDir = intent.getStringExtra(EXTRA_DIRECTION)
        initialDirection = if (nextDir.isNullOrEmpty()) "expenses" else nextDir
        parentPicker = intent.getBooleanExtra(EXTRA_PARENT_PICKER, false)
        presetParentId = intent.getStringExtra(EXTRA_PRESET_PARENT) ?: ""
    }

    fun refresh() {
        render()
    }

    private fun setTitleText(title: String) {
        ui?.setToolbarTitle(toolbarBar, title)
    }

    private fun render() {
        val sUi = ui ?: return
        body.removeAllViews()
        scroll.scrollTo(0, 0)

        when (screen) {
            SCREEN_APPEARANCE -> {
                setTitleText("主题与显示")
                AppearanceSettings.renderPage(this, sUi, body)
            }
            SCREEN_HOME_CUSTOMIZATION -> {
                setTitleText("首页定制")
                HomeCustomization.renderPage(this, sUi, body)
            }
            SCREEN_DISPLAY_PREFERENCES -> {
                setTitleText("底栏与明细样式")
                DisplayPreferences.renderPage(this, sUi, body)
            }
            SCREEN_ENTRY_OPTIONS -> {
                setTitleText("记账选项")
                renderEntryOptions()
            }
            SCREEN_MANUAL_ENTRY -> {
                setTitleText("再记重置项")
                ManualEntrySettings.renderPage(this, sUi, body)
            }
            SCREEN_REMARK_HISTORY -> {
                setTitleText("历史备注联想")
                RemarkHistoryHelper.renderPage(this, sUi, body)
            }
            SCREEN_ACTION_BAR_ORDER -> {
                setTitleText("操作栏排序")
                ActionBarOrder.renderPage(this, sUi, body)
            }
            SCREEN_REPORT_SETTINGS -> {
                setTitleText("报表设置")
                ReportSettings.renderPage(this, sUi, body)
            }
            SCREEN_BACKUP_REMINDERS -> {
                setTitleText("备份提醒")
                BackupReminders.renderPage(this, sUi, body)
            }
            SCREEN_AUTO_SETTINGS -> {
                setTitleText("自动记账设置")
                AutoSettings.renderPage(this, sUi, body)
            }
            SCREEN_SMS_CAPTURE -> {
                setTitleText("短信自动记账")
                SmsCapture.renderPage(this, sUi, body)
            }
            SCREEN_APP_LOCK -> {
                setTitleText("应用锁")
                AppLock.renderPage(this, sUi, body) { render() }
            }
            SCREEN_WIDGET_DATA -> {
                setTitleText("桌面小组件数据配置")
                WidgetDataConfig.renderPage(this, sUi, body)
            }
            SCREEN_CUSTOM_CATEGORY -> renderCustomCategory()
            SCREEN_CATEGORY_RULES -> {
                setTitleText("商户分类规则")
                renderCategoryRules()
            }
            SCREEN_REIMBURSEMENT -> {
                setTitleText("报销设置")
                ReimbursementSettings.renderPage(this, sUi, body)
            }
            else -> {
                setTitleText("关于拾账")
                renderAbout()
            }
        }
    }

    private fun renderEntryOptions() {
        val sUi = ui!!
        body.addView(sUi.sectionTitle("手动记账偏好"))
        body.addView(
            sUi.segmentedAction(
                R.drawable.setting_ref_ic_pencil_outline,
                "再记重置项",
                "设置点击「再记」后需要清空或保留的数据字段",
                0
            ) { ManualEntrySettings.show(this) }
        )
        sUi.gap(body, 2)
        body.addView(
            sUi.segmentedAction(
                R.drawable.setting_ref_ic_information_outline,
                "历史备注联想",
                "配置输入备注时的历史匹配与常用备注预设",
                1
            ) { RemarkHistoryHelper.showSettings(this, null) }
        )
        sUi.gap(body, 2)
        body.addView(
            sUi.segmentedAction(
                R.drawable.setting_ref_ic_widgets_outline,
                "操作栏排序",
                "自定义手动记账底部操作按钮的顺序与显示状态",
                1
            ) { ActionBarOrder.showSettings(this, null) }
        )
        sUi.gap(body, 2)
        body.addView(
            sUi.segmentedAction(
                R.drawable.reference_ic_action_add,
                "快捷记账配置",
                "配置首页快捷记账入口的默认收支类型、分类与金额",
                2
            ) { QuickEntryActivity.start(this) }
        )
    }

    private fun renderAbout() {
        val sUi = ui!!
        body.addView(
            sUi.infoCard(
                R.drawable.setting_ref_ic_information_outline,
                getString(R.string.brand_about_title),
                "版本 0.1.0 · 本地离线记账。账单、账户、分类规则和附件保存在本机。"
            )
        )
        sUi.gap(body, 10)
        body.addView(
            sUi.infoCard(
                R.drawable.setting_ref_ic_shield_lock_outline,
                "隐私与本地存储",
                "所有记账记录、预算目标、分期账单与自定义分类均存储于本地 SQLite 与应用私有目录，支持随时导出本地 JSON 备份。"
            )
        )
    }

    private fun populateParentChoices(
        rdb: SQLiteDatabase,
        dirFilter: String,
        excludeId: String?,
        preferredParentId: String,
        parentIds: MutableList<String>,
        parentNames: MutableList<String>,
        selectedParentIdx: IntArray
    ) {
        parentIds.clear()
        parentNames.clear()
        selectedParentIdx[0] = 0
        parentIds.add("")
        parentNames.add("作为大类（顶级分类）")
        CategoryManageActivity.ensure(rdb)
        val normalizedDir = when (dirFilter) {
            "income" -> "income"
            "all" -> "all"
            else -> "expenses"
        }
        for (cat in CategoryStore.list(rdb, normalizedDir)) {
            if (excludeId != null && excludeId == cat.id) continue
            if (CategoryEditorUi.queryParentId(rdb, cat.id).isEmpty()) {
                parentIds.add(cat.id)
                parentNames.add(cat.name)
                if (cat.id == preferredParentId) selectedParentIdx[0] = parentIds.size - 1
            }
        }
    }

    private fun renderCustomCategory() {
        val sUi = ui!!
        var found: CategoryStore.Category? = null
        val parentIds = ArrayList<String>()
        val parentNames = ArrayList<String>()
        val selectedParentIdx = intArrayOf(0)
        var systemCustomized = false
        val db = Ledger(this)
        try {
            val rdb = db.writableDatabase
            if (categoryId.isNotEmpty()) {
                for (c in CategoryStore.all(rdb)) {
                    if (categoryId == c.id) {
                        found = c
                        break
                    }
                }
            }
            if (found != null) {
                systemCustomized = CategoryStore.isSystemCustomized(rdb, found.id)
            }
            if (parentPicker) {
                var currentParent = presetParentId
                if (found != null && presetParentId.isEmpty()) {
                    currentParent = CategoryEditorUi.queryParentId(rdb, found.id)
                }
                populateParentChoices(
                    rdb,
                    found?.direction ?: initialDirection,
                    found?.id,
                    currentParent,
                    parentIds,
                    parentNames,
                    selectedParentIdx
                )
            }
        } finally {
            db.close()
        }
        val existing = found
        val canResetSystem = systemCustomized
        val dirLocked = existing != null && ("other" == existing.id || "transfer" == existing.id)
        setTitleText(
            if (existing == null) {
                if (presetParentId.isEmpty()) "新建账单分类" else "添加小类"
            } else {
                if (existing.custom) "编辑自定义分类" else "编辑系统分类"
            }
        )

        val surfaceHigh = BudgetUiKit.surfaceHighColor(sUi)
        val onPrimary = BudgetUiKit.onPrimaryColor(sUi)

        if (existing != null && !existing.custom) {
            body.addView(
                sUi.infoCard(
                    R.drawable.setting_ref_ic_information_outline,
                    "系统内置分类",
                    "可修改名称、图标与收支方向，修改后所有使用原分类的账单与统计将同步更新；系统分类不可删除，如需停用可在列表菜单中隐藏。"
                )
            )
            sUi.gap(body, 4)
        }

        body.addView(sUi.sectionTitle("分类名称"))
        val nameBox = sUi.col()
        nameBox.minimumHeight = sUi.dp(52f)
        nameBox.gravity = Gravity.CENTER_VERTICAL
        nameBox.background = sUi.shape(surfaceHigh, 14f)
        sUi.pad(nameBox, 16, 8, 16, 8)
        val name = EditText(this)
        name.isSingleLine = true
        name.background = null
        name.textSize = 15f
        name.hint = "分类名称（如：奶茶、猫粮、兼职稿费）"
        name.setTextColor(sUi.text)
        name.setHintTextColor(sUi.muted)
        if (existing != null) {
            name.setText(existing.name)
            name.setSelection(name.text.length)
        }
        nameBox.addView(name)
        body.addView(nameBox)

        body.addView(sUi.sectionTitle("适用收支类型"))
        val dirLabels = arrayOf("支出", "收入", "通用")
        val dirValues = arrayOf("expenses", "income", "all")
        val initDir = existing?.direction ?: initialDirection
        val initDirIdx = if ("income" == initDir) 1 else if ("all" == initDir) 2 else 0
        val selectedDirIdx = intArrayOf(initDirIdx)
        val dirGroup: MaterialButtonToggleGroup?
        val parentSpinner: Spinner?
        val parentAdapter: ArrayAdapter<String>?
        if (dirLocked) {
            dirGroup = null
            body.addView(
                sUi.infoCard(
                    R.drawable.setting_ref_ic_shield_lock_outline,
                    "通用分类",
                    "「其他」与「转账」为系统保留分类，收支类型固定为通用。"
                )
            )
        } else {
            dirGroup = sUi.toggleGroup(dirLabels, initDirIdx, selectedDirIdx)
            body.addView(dirGroup, LinearLayout.LayoutParams(-1, -2))
        }

        if (parentPicker) {
            body.addView(sUi.sectionTitle("所属大类"))
            val parentBox = sUi.col()
            parentBox.background = sUi.shape(surfaceHigh, 14f)
            sUi.pad(parentBox, 16, 8, 16, 8)
            parentSpinner = Spinner(this)
            parentAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, parentNames)
            parentSpinner.adapter = parentAdapter
            parentSpinner.setSelection(selectedParentIdx[0])
            parentBox.addView(parentSpinner, LinearLayout.LayoutParams(-1, -2))
            body.addView(parentBox)
            val parentHint = sUi.label("选择「作为大类」则独立展示；归入其他大类后成为其二级小类。", 12, sUi.muted, false)
            sUi.pad(parentHint, 4, 6, 4, 0)
            body.addView(parentHint)
        } else {
            parentSpinner = null
            parentAdapter = null
        }

        body.addView(sUi.sectionTitle("分类图标"))
        val iconCard = sUi.col()
        iconCard.background = sUi.segmentedShape(sUi.surface, 3)
        sUi.pad(iconCard, 12, 14, 12, 10)

        val previewRow = sUi.row()
        val previewIcon = ImageView(this)
        val badgePx = sUi.dp(40f)
        val padPx = sUi.dp(9f)
        previewIcon.setPadding(padPx, padPx, padPx, padPx)
        previewRow.addView(previewIcon, LinearLayout.LayoutParams(badgePx, badgePx))
        val previewInfo = sUi.col()
        sUi.pad(previewInfo, 12, 0, 0, 0)
        previewInfo.addView(sUi.label("选择分类图标", 15, sUi.text, true))
        previewInfo.addView(sUi.label("左右滑动翻页挑选专属图标", 12, sUi.muted, false))
        previewRow.addView(previewInfo, LinearLayout.LayoutParams(0, -2, 1f))
        iconCard.addView(previewRow)

        val initialIcon = if (existing != null && existing.iconKey.isNotEmpty()) existing.iconKey else "custom_1"
        var selectedIconKey = initialIcon
        val refreshPreview = Runnable {
            val incomingNow = "income" == dirValues[selectedDirIdx[0]]
            previewIcon.setImageResource(
                ReferenceCategoryIcon.resource(selectedIconKey, selectedIconKey, incomingNow)
            )
            val badgeBg = if (incomingNow) (if (sUi.dark) 0xFF5DD4B1.toInt() else 0xFF0D7A5F.toInt()) else sUi.accent
            val badgeFg = if (incomingNow) (if (sUi.dark) 0xFF003258.toInt() else 0xFFFFFFFF.toInt()) else onPrimary
            previewIcon.imageTintList = ColorStateList.valueOf(badgeFg)
            previewIcon.background = sUi.shape(badgeBg, 20f)
        }
        refreshPreview.run()

        sUi.gap(iconCard, 10)
        var iconPagerHolder: View? = CategoryPicker.createIconPager(
            this,
            initialIcon,
            "income" == dirValues[selectedDirIdx[0]],
            5,
            3
        ) { choice ->
            selectedIconKey = choice.key
            refreshPreview.run()
        }
        iconCard.addView(iconPagerHolder)
        body.addView(iconCard)

        dirGroup?.addOnButtonCheckedListener { _, _, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val nextDir = dirValues[selectedDirIdx[0]]
            if (parentSpinner != null && parentAdapter != null) {
                val pos = parentSpinner.selectedItemPosition
                val currentSelected = if (pos in parentIds.indices) parentIds[pos] else ""
                val ledger = Ledger(this)
                try {
                    populateParentChoices(
                        ledger.writableDatabase,
                        nextDir,
                        existing?.id,
                        currentSelected,
                        parentIds,
                        parentNames,
                        selectedParentIdx
                    )
                } finally {
                    ledger.close()
                }
                parentAdapter.notifyDataSetChanged()
                parentSpinner.setSelection(selectedParentIdx[0])
            }
            refreshPreview.run()
            iconPagerHolder?.let { currentHolder ->
                val pagerIdx = iconCard.indexOfChild(currentHolder)
                if (pagerIdx >= 0) {
                    val nextPager = CategoryPicker.createIconPager(
                        this,
                        selectedIconKey,
                        "income" == nextDir,
                        5,
                        3
                    ) { choice ->
                        selectedIconKey = choice.key
                        refreshPreview.run()
                    }
                    iconCard.removeViewAt(pagerIdx)
                    iconCard.addView(nextPager, pagerIdx)
                    iconPagerHolder = nextPager
                }
            }
        }

        sUi.gap(body, 20)
        val saveBtn = sUi.primaryButton("保存") {
            val chosenDir = if (dirLocked) "all" else dirValues[selectedDirIdx[0]]
            val parentPos = parentSpinner?.selectedItemPosition ?: -1
            val chosenParent = if (parentSpinner != null && parentPos in parentIds.indices) {
                parentIds[parentPos]
            } else {
                null
            }
            CategoryEditorUi.saveCategoryWithDirectionCheck(
                this,
                sUi,
                existing,
                name.text.toString(),
                chosenDir,
                selectedIconKey,
                chosenParent
            ) { finish() }
        }
        body.addView(saveBtn, LinearLayout.LayoutParams(-1, -2))

        if (existing != null && existing.custom) {
            sUi.gap(body, 10)
            val deleteBtn = MaterialButton(
                this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
            )
            deleteBtn.text = "删除该分类"
            deleteBtn.textSize = 14f
            deleteBtn.isAllCaps = false
            deleteBtn.cornerRadius = sUi.dp(24f)
            deleteBtn.minimumHeight = sUi.dp(46f)
            val err = BudgetUiKit.errorColor(sUi)
            BudgetUiKit.styleOutlinedButton(deleteBtn, sUi, err, err)
            deleteBtn.setOnClickListener {
                CategoryEditorUi.confirmDeleteOrTrash(this, sUi, existing, false) { finish() }
            }
            body.addView(deleteBtn, LinearLayout.LayoutParams(-1, -2))
        } else if (canResetSystem) {
            sUi.gap(body, 10)
            val resetBtn = sUi.outlinedButton("恢复系统默认") {
                CategoryEditorUi.confirmResetSystemCategory(this, sUi, existing) { finish() }
            }
            body.addView(resetBtn, LinearLayout.LayoutParams(-1, -2))
        }
    }

    private fun renderCategoryRules() {
        val sUi = ui!!
        val sources = ArrayList<String>()
        val merchants = ArrayList<String>()
        val directions = ArrayList<String>()
        val titles = ArrayList<String>()
        val details = ArrayList<String>()
        val db = Ledger(this)
        try {
            db.readableDatabase.rawQuery(
                "SELECT source,merchant,direction,category FROM category_rules ORDER BY source,merchant",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val source = c.getString(0)
                    val merchant = c.getString(1)
                    val direction = c.getString(2)
                    val catName = categoryDisplay(db, c.getString(3))
                    sources.add(source)
                    merchants.add(merchant)
                    directions.add(direction)
                    titles.add(if (merchant.isEmpty()) source else merchant)
                    details.add("$source · ${if ("income" == direction) "收入" else "支出"} → $catName")
                }
            }
        } finally {
            db.close()
        }

        if (titles.isEmpty()) {
            body.addView(
                sUi.infoCard(
                    R.drawable.setting_ref_ic_bookmark_multiple_outline,
                    "暂无商户分类规则",
                    "在确认自动识别账单时，勾选「记住此商户的分类」即可生成对应规则，后续同商户交易将自动套用。"
                )
            )
            return
        }

        body.addView(sUi.sectionTitle("已保存规则（点击可删除）"))
        val count = titles.size
        for (i in 0 until count) {
            val idx = i
            val mode = if (count == 1) 3 else if (i == 0) 0 else if (i == count - 1) 2 else 1
            body.addView(
                sUi.segmentedAction(
                    titles[i],
                    details[i],
                    mode
                ) {
                    showStyledDialog(
                        MaterialAlertDialogBuilder(this)
                            .setTitle("删除此规则？")
                            .setMessage("${titles[idx]}\n${details[idx]}\n\n删除后不再自动套用此规则，已有账单不会改变。")
                            .setPositiveButton("删除") { _, _ ->
                                val ledger = Ledger(this)
                                try {
                                    ledger.writableDatabase.delete(
                                        "category_rules",
                                        "source=? AND merchant=? AND direction=?",
                                        arrayOf(sources[idx], merchants[idx], directions[idx])
                                    )
                                } finally {
                                    ledger.close()
                                }
                                Toast.makeText(this, "规则已删除", Toast.LENGTH_SHORT).show()
                                render()
                            }
                            .setNegativeButton("取消", null),
                        true
                    )
                }
            )
            if (i < count - 1) sUi.gap(body, 2)
        }
    }

    private fun categoryDisplay(db: Ledger, code: String): String {
        return CategoryStore.displayName(CategoryStore.byId(db.readableDatabase), code)
    }

    private fun showStyledDialog(
        builder: MaterialAlertDialogBuilder,
        positiveDestructive: Boolean
    ) {
        val sUi = ui ?: return
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(
                if (positiveDestructive) BudgetUiKit.errorColor(sUi) else sUi.accent
            )
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(sUi.muted)
        }
        dialog.show()
    }

    companion object {
        const val EXTRA_SCREEN = "screen"
        const val EXTRA_CATEGORY_ID = "category_id"
        const val EXTRA_DIRECTION = "direction"
        const val EXTRA_PARENT_PICKER = "parent_picker"
        const val EXTRA_PRESET_PARENT = "preset_parent"

        const val SCREEN_APPEARANCE = "appearance"
        const val SCREEN_HOME_CUSTOMIZATION = "home_customization"
        const val SCREEN_DISPLAY_PREFERENCES = "display_preferences"
        const val SCREEN_ENTRY_OPTIONS = "entry_options"
        const val SCREEN_MANUAL_ENTRY = "manual_entry"
        const val SCREEN_REMARK_HISTORY = "remark_history"
        const val SCREEN_ACTION_BAR_ORDER = "action_bar_order"
        const val SCREEN_REPORT_SETTINGS = "report_settings"
        const val SCREEN_BACKUP_REMINDERS = "backup_reminders"
        const val SCREEN_AUTO_SETTINGS = "auto_settings"
        const val SCREEN_SMS_CAPTURE = "sms_capture"
        const val SCREEN_APP_LOCK = "app_lock"
        const val SCREEN_WIDGET_DATA = "widget_data"
        const val SCREEN_ABOUT = "about"
        const val SCREEN_CUSTOM_CATEGORY = "custom_category"
        const val SCREEN_CATEGORY_RULES = "category_rules"
        const val SCREEN_REIMBURSEMENT = "reimbursement"

        @JvmStatic
        fun start(context: Context?, screen: String?) {
            if (context == null || screen == null) return
            val intent = Intent(context, SettingsDetailActivity::class.java).putExtra(EXTRA_SCREEN, screen)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        @JvmStatic
        fun startCustomCategory(
            context: Context?,
            categoryId: String?,
            initialDirection: String?
        ) {
            startCategoryEditor(context, categoryId, initialDirection, false, "")
        }

        /** Opens the full-screen category editor, optionally with a top-level parent picker. */
        @JvmStatic
        fun startCategoryEditor(
            context: Context?,
            categoryId: String?,
            initialDirection: String?,
            parentPicker: Boolean,
            presetParentId: String?
        ) {
            if (context == null) return
            val intent = Intent(context, SettingsDetailActivity::class.java)
                .putExtra(EXTRA_SCREEN, SCREEN_CUSTOM_CATEGORY)
                .putExtra(EXTRA_CATEGORY_ID, categoryId ?: "")
                .putExtra(
                    EXTRA_DIRECTION,
                    if (initialDirection.isNullOrEmpty()) "expenses" else initialDirection
                )
                .putExtra(EXTRA_PARENT_PICKER, parentPicker)
                .putExtra(EXTRA_PRESET_PARENT, presetParentId ?: "")
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
