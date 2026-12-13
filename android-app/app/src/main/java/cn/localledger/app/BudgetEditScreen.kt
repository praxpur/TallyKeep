package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.content.res.ColorStateList
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.math.BigDecimal
import java.time.LocalDate
import java.util.Locale

/**
 * Full-screen Material 3 Budget Settings / Create / Edit view aligned with 小星记账's
 * budget_create_activity.xml (direction, 基本信息, 关联范围, 其他).
 */
class BudgetEditScreen private constructor(
    private val activity: Activity,
    private val ui: SettingsUi,
    month: String,
    initialKind: String?,
    private val editing: BudgetStore.Budget?,
    private val listener: Listener
) {
    interface Listener {
        fun onSaved(budgetId: String)
        fun onDeleted()
        fun onBack()
    }

    private val draft: BudgetStore.Spec
    private val allCategories: Map<String, String> = BudgetUiKit.loadCategories(activity)
    private val categoryLookup: Map<String, CategoryStore.Category> = BudgetUiKit.loadCategoryMap(activity)
    private val allAccounts: Map<String, String> = BudgetUiKit.loadAccounts(activity)

    private var autoName = false
    private var toolbarTitle: TextView? = null
    private lateinit var nameLayout: TextInputLayout
    private lateinit var nameEdit: TextInputEditText
    private lateinit var iconPreview: ImageView
    private lateinit var periodValueView: TextView
    private lateinit var startRow: LinearLayout
    private lateinit var startValueView: TextView
    private lateinit var endRow: LinearLayout
    private lateinit var endValueView: TextView
    private lateinit var amountLayout: TextInputLayout
    private lateinit var amountEdit: TextInputEditText
    private lateinit var lastMonthHintView: TextView
    private lateinit var carrySwitch: MaterialSwitch
    private lateinit var carriedRow: LinearLayout
    private lateinit var carriedValueView: TextView
    private lateinit var formulaInfoView: TextView
    private lateinit var categoryValueView: TextView
    private lateinit var accountValueView: TextView

    init {
        if (editing != null) {
            draft = editing.toSpec()
        } else {
            draft = BudgetStore.Spec()
            draft.month = month
            draft.kind = initialKind ?: BudgetStore.KIND_EXPENSES
            draft.periodType = BudgetStore.PERIOD_MONTH
            draft.amount = ""
            draft.showHome = true
            draft.hidden = false
            val weekDefault = BudgetStore.resolvePeriod(month, BudgetStore.PERIOD_WEEK, "", "")
            draft.startDate = weekDefault.start.toString()
            draft.endDate = weekDefault.end.toString()
            autoName = true
        }
    }

    private fun render(): View {
        val root = ui.col()
        root.setBackgroundColor(ui.background)
        val bar = ui.toolbar(titleText()) { listener.onBack() }
        toolbarTitle = findFirstTextView(bar)
        root.addView(bar)

        val scroll = ScrollView(activity)
        scroll.isFillViewport = true
        val body = ui.col()
        ui.pad(body, 12, 8, 12, 28)
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        if (editing == null) {
            body.addView(buildDirectionSelector())
            ui.gap(body, 8)
        }

        body.addView(ui.sectionTitle("基本信息"))
        body.addView(buildBasicInfoCard())

        ui.gap(body, 8)
        body.addView(ui.sectionTitle("关联范围"))
        body.addView(buildScopeCard())

        ui.gap(body, 8)
        body.addView(ui.sectionTitle("其他"))
        body.addView(buildOtherCard())

        ui.gap(body, 20)
        val saveBtn = MaterialButton(activity)
        saveBtn.text = "保存"
        saveBtn.cornerRadius = ui.dp(24f)
        saveBtn.minimumHeight = ui.dp(50f)
        saveBtn.backgroundTintList = ColorStateList.valueOf(ui.accent)
        saveBtn.setTextColor(BudgetUiKit.onPrimaryColor(ui))
        saveBtn.rippleColor = ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark))
        saveBtn.setOnClickListener { save() }
        body.addView(saveBtn, LinearLayout.LayoutParams(-1, -2))

        if (editing != null) {
            ui.gap(body, 10)
            val delBtn = MaterialButton(
                activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
            )
            delBtn.text = if (BudgetStore.KIND_EXPENSES == draft.kind) "删除预算" else "删除目标"
            delBtn.cornerRadius = ui.dp(24f)
            delBtn.minimumHeight = ui.dp(48f)
            val err = BudgetUiKit.errorColor(ui)
            BudgetUiKit.styleOutlinedButton(delBtn, ui, err, err)
            delBtn.rippleColor = ColorStateList.valueOf(BudgetUiKit.softTint(err, ui.dark))
            delBtn.setOnClickListener { confirmDelete() }
            body.addView(delBtn, LinearLayout.LayoutParams(-1, -2))
        }

        refreshDynamicState()
        return root
    }

    private fun buildDirectionSelector(): View {
        val group = MaterialButtonToggleGroup(activity)
        group.isSingleSelection = true
        group.isSelectionRequired = true

        val kinds = arrayOf(
            BudgetStore.KIND_EXPENSES,
            BudgetStore.KIND_INCOME,
            BudgetStore.KIND_BALANCE
        )
        val ids = intArrayOf(View.generateViewId(), View.generateViewId(), View.generateViewId())
        for (i in kinds.indices) {
            val k = kinds[i]
            val btn = MaterialButton(
                activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
            )
            btn.id = ids[i]
            btn.text = BudgetStore.kindName(k)
            btn.textSize = 13f
            btn.isCheckable = true
            BudgetUiKit.styleToggleButton(btn, ui)
            btn.setOnClickListener {
                draft.kind = k
                refreshDynamicState()
            }
            group.addView(btn, LinearLayout.LayoutParams(0, -2, 1f))
            if (k == draft.kind) group.check(ids[i])
        }
        return group
    }

    private fun buildBasicInfoCard(): View {
        val stack = ui.col()
        val cardBg = BudgetUiKit.cardSurface(ui)

        val nameBox = ui.col()
        nameBox.background = ui.segmentedShape(cardBg, 0)
        ui.pad(nameBox, 16, 14, 16, 10)
        nameLayout = TextInputLayout(
            activity, null, com.google.android.material.R.attr.textInputOutlinedStyle
        )
        nameLayout.boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        nameLayout.hint = "名称"
        BudgetUiKit.styleTextInput(nameLayout, ui)
        nameEdit = TextInputEditText(nameLayout.context)
        nameEdit.setSingleLine(true)
        nameEdit.setTextColor(ui.text)
        nameEdit.setText(draft.name ?: "")
        nameEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                if (nameEdit.hasFocus()) autoName = false
                draft.name = s.toString()
            }
        })
        nameLayout.addView(nameEdit)
        nameBox.addView(nameLayout)
        stack.addView(nameBox)

        ui.gap(stack, 2)

        val iconRow = ui.row()
        iconRow.minimumHeight = ui.dp(56f)
        iconRow.gravity = Gravity.CENTER_VERTICAL
        iconRow.background = ui.segmentedShape(cardBg, 1)
        ui.pad(iconRow, 16, 10, 14, 10)
        iconRow.addView(ui.label("图标", 15, ui.text, false), LinearLayout.LayoutParams(0, -2, 1f))
        iconPreview = ImageView(activity)
        iconRow.addView(iconPreview, LinearLayout.LayoutParams(ui.dp(32f), ui.dp(32f)))
        val iconArrow = ImageView(activity)
        iconArrow.setImageResource(R.drawable.refund_ic_arrow_right_small)
        iconArrow.imageTintList = ColorStateList.valueOf(ui.muted)
        val al = LinearLayout.LayoutParams(ui.dp(16f), ui.dp(16f))
        al.leftMargin = ui.dp(8f)
        iconRow.addView(iconArrow, al)
        iconRow.setOnClickListener { showIconPicker() }
        stack.addView(iconRow)

        ui.gap(stack, 2)

        val periodRow = ui.row()
        periodRow.minimumHeight = ui.dp(56f)
        periodRow.gravity = Gravity.CENTER_VERTICAL
        periodRow.background = ui.segmentedShape(cardBg, 1)
        ui.pad(periodRow, 16, 10, 14, 10)
        periodRow.addView(ui.label("周期", 15, ui.text, false), LinearLayout.LayoutParams(0, -2, 1f))
        periodValueView = ui.label("", 13, ui.muted, false)
        periodRow.addView(periodValueView)
        val pArrow = ImageView(activity)
        pArrow.setImageResource(R.drawable.refund_ic_arrow_right_small)
        pArrow.imageTintList = ColorStateList.valueOf(ui.muted)
        val pl = LinearLayout.LayoutParams(ui.dp(16f), ui.dp(16f))
        pl.leftMargin = ui.dp(6f)
        periodRow.addView(pArrow, pl)
        periodRow.setOnClickListener { showPeriodPicker() }
        stack.addView(periodRow)

        val dateGapLp = LinearLayout.LayoutParams(-1, -2)
        dateGapLp.topMargin = ui.dp(2f)

        startRow = makeDateRow("开始日期", cardBg) { pickDate(true) }
        startValueView = startRow.getChildAt(1) as TextView
        stack.addView(startRow, dateGapLp)

        endRow = makeDateRow("结束日期", cardBg) { pickDate(false) }
        endValueView = endRow.getChildAt(1) as TextView
        val endGapLp = LinearLayout.LayoutParams(-1, -2)
        endGapLp.topMargin = ui.dp(2f)
        stack.addView(endRow, endGapLp)

        ui.gap(stack, 2)

        val amountBox = ui.col()
        amountBox.background = ui.segmentedShape(cardBg, 1)
        ui.pad(amountBox, 16, 14, 16, 12)
        amountLayout = TextInputLayout(
            activity, null, com.google.android.material.R.attr.textInputOutlinedStyle
        )
        amountLayout.boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        amountLayout.prefixText = "¥ "
        BudgetUiKit.styleTextInput(amountLayout, ui)
        amountEdit = TextInputEditText(amountLayout.context)
        amountEdit.setSingleLine(true)
        amountEdit.setTextColor(ui.text)
        amountEdit.setText(draft.amount ?: "")
        amountEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                draft.amount = s.toString()
                updateFormulaInfo()
            }
        })
        amountLayout.addView(amountEdit)
        amountBox.addView(amountLayout)

        lastMonthHintView = ui.label("", 12, ui.muted, false)
        val hlp = LinearLayout.LayoutParams(-1, -2)
        hlp.topMargin = ui.dp(6f)
        amountBox.addView(lastMonthHintView, hlp)
        stack.addView(amountBox)

        ui.gap(stack, 2)

        val carryRow = ui.row()
        carryRow.minimumHeight = ui.dp(60f)
        carryRow.gravity = Gravity.CENTER_VERTICAL
        carryRow.background = ui.segmentedShape(cardBg, 1)
        ui.pad(carryRow, 16, 10, 14, 10)
        val carryTextCol = ui.col()
        carryTextCol.addView(ui.label("自动结转", 15, ui.text, false))
        carryTextCol.addView(ui.label("复制到下个周期时自动带入本期结余或超支", 12, ui.muted, false))
        carryRow.addView(carryTextCol, LinearLayout.LayoutParams(0, -2, 1f))
        carrySwitch = MaterialSwitch(activity)
        BudgetUiKit.styleSwitch(carrySwitch, ui)
        carrySwitch.isChecked = draft.carryOver
        carrySwitch.setOnCheckedChangeListener { _, isChecked ->
            draft.carryOver = isChecked
            refreshCarryVisibility()
        }
        carryRow.addView(carrySwitch)
        carryRow.setOnClickListener { carrySwitch.toggle() }
        stack.addView(carryRow)

        carriedRow = ui.row()
        carriedRow.minimumHeight = ui.dp(52f)
        carriedRow.gravity = Gravity.CENTER_VERTICAL
        carriedRow.background = ui.segmentedShape(cardBg, 1)
        ui.pad(carriedRow, 16, 10, 14, 10)
        carriedRow.addView(ui.label("已结转额度", 15, ui.text, false), LinearLayout.LayoutParams(0, -2, 1f))
        carriedValueView = ui.label("", 14, ui.accent, true)
        carriedRow.addView(carriedValueView)
        val cArrow = ImageView(activity)
        cArrow.setImageResource(R.drawable.refund_ic_arrow_right_small)
        cArrow.imageTintList = ColorStateList.valueOf(ui.muted)
        val cl = LinearLayout.LayoutParams(ui.dp(16f), ui.dp(16f))
        cl.leftMargin = ui.dp(6f)
        carriedRow.addView(cArrow, cl)
        carriedRow.setOnClickListener { editCarriedAmount() }
        val carriedLp = LinearLayout.LayoutParams(-1, -2)
        carriedLp.topMargin = ui.dp(2f)
        stack.addView(carriedRow, carriedLp)

        ui.gap(stack, 2)

        val formulaBox = ui.col()
        formulaBox.background = ui.segmentedShape(BudgetUiKit.surfaceVariant(ui), 2)
        ui.pad(formulaBox, 16, 10, 16, 10)
        formulaInfoView = ui.label("", 12, ui.muted, false)
        formulaBox.addView(formulaInfoView)
        stack.addView(formulaBox)

        return stack
    }

    private fun makeDateRow(label: String, cardBg: Int, onClick: () -> Unit): LinearLayout {
        val row = ui.row()
        row.minimumHeight = ui.dp(50f)
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = ui.segmentedShape(cardBg, 1)
        ui.pad(row, 16, 8, 14, 8)
        row.addView(ui.label(label, 14, ui.text, false), LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(ui.label("", 13, ui.accent, false))
        val arrow = ImageView(activity)
        arrow.setImageResource(R.drawable.refund_ic_arrow_right_small)
        arrow.imageTintList = ColorStateList.valueOf(ui.muted)
        val al = LinearLayout.LayoutParams(ui.dp(16f), ui.dp(16f))
        al.leftMargin = ui.dp(6f)
        row.addView(arrow, al)
        row.setOnClickListener { onClick() }
        return row
    }

    private fun buildScopeCard(): View {
        val stack = ui.col()

        val catRow = BudgetUiKit.infoRow(
            activity, ui, R.drawable.budget_ic_class, "类别", "", 0
        ) { showCategoryPicker() }
        categoryValueView = catRow.getChildAt(2) as TextView
        stack.addView(catRow)

        ui.gap(stack, 2)

        val accRow = BudgetUiKit.infoRow(
            activity, ui, R.drawable.reference_ic_account_outline, "账户", "", 2
        ) { showAccountPicker() }
        accountValueView = accRow.getChildAt(2) as TextView
        stack.addView(accRow)

        return stack
    }

    private fun buildOtherCard(): View {
        val stack = ui.col()
        val cardBg = BudgetUiKit.cardSurface(ui)

        val homeRow = ui.row()
        homeRow.minimumHeight = ui.dp(56f)
        homeRow.gravity = Gravity.CENTER_VERTICAL
        homeRow.background = ui.segmentedShape(cardBg, 0)
        ui.pad(homeRow, 16, 10, 14, 10)
        homeRow.addView(
            ui.label("在应用首页显示", 15, ui.text, false), LinearLayout.LayoutParams(0, -2, 1f)
        )
        val homeSwitch = MaterialSwitch(activity)
        BudgetUiKit.styleSwitch(homeSwitch, ui)
        homeSwitch.isChecked = draft.showHome
        homeSwitch.setOnCheckedChangeListener { _, c -> draft.showHome = c }
        homeRow.addView(homeSwitch)
        homeRow.setOnClickListener { homeSwitch.toggle() }
        stack.addView(homeRow)

        ui.gap(stack, 2)

        val hideRow = ui.row()
        hideRow.minimumHeight = ui.dp(60f)
        hideRow.gravity = Gravity.CENTER_VERTICAL
        hideRow.background = ui.segmentedShape(cardBg, 2)
        ui.pad(hideRow, 16, 10, 14, 10)
        val hideText = ui.col()
        hideText.addView(ui.label("隐藏", 15, ui.text, false))
        hideText.addView(ui.label("隐藏后可在列表右上角「隐藏项」中查看", 12, ui.muted, false))
        hideRow.addView(hideText, LinearLayout.LayoutParams(0, -2, 1f))
        val hideSwitch = MaterialSwitch(activity)
        BudgetUiKit.styleSwitch(hideSwitch, ui)
        hideSwitch.isChecked = draft.hidden
        hideSwitch.setOnCheckedChangeListener { _, c -> draft.hidden = c }
        hideRow.addView(hideSwitch)
        hideRow.setOnClickListener { hideSwitch.toggle() }
        stack.addView(hideRow)

        return stack
    }

    private fun refreshDynamicState() {
        toolbarTitle?.text = titleText()

        val isExpense = BudgetStore.KIND_EXPENSES == draft.kind
        val isBalance = BudgetStore.KIND_BALANCE == draft.kind

        nameLayout.hint = if (isExpense) "预算名称" else "目标名称"
        amountLayout.hint = if (isExpense) "预算额度" else "目标金额"
        amountLayout.helperText = if (isBalance) "结余 = 收入 - 支出，目标金额可设置为负数" else null
        amountEdit.inputType = InputType.TYPE_CLASS_NUMBER or
            InputType.TYPE_NUMBER_FLAG_DECIMAL or
            if (isBalance) InputType.TYPE_NUMBER_FLAG_SIGNED else 0

        if (autoName && editing == null) {
            val suggested = suggestName()
            nameEdit.setText(suggested)
            draft.name = suggested
        }

        val color = BudgetUiKit.resolveIconColor(draft.iconColor, draft.kind, ui)
        val res = BudgetUiKit.resolveIconRes(categoryLookup, draft.iconKey, draft.category, draft.kind)
        iconPreview.setImageResource(res)
        iconPreview.imageTintList = ColorStateList.valueOf(color)
        iconPreview.background = BudgetUiKit.pillBg(BudgetUiKit.softTint(color, ui.dark), ui.dp(32f))
        val p = ui.dp(6f)
        iconPreview.setPadding(p, p, p, p)

        val pr = BudgetStore.resolvePeriod(draft.month, draft.periodType, draft.startDate, draft.endDate)
        periodValueView.text = BudgetStore.periodFrequencyLabel(draft.periodType) + " · " + pr.formatRange(false)

        val showDates = BudgetStore.PERIOD_CUSTOM == draft.periodType ||
            BudgetStore.PERIOD_WEEK == draft.periodType
        startRow.visibility = if (showDates) View.VISIBLE else View.GONE
        endRow.visibility = if (BudgetStore.PERIOD_CUSTOM == draft.periodType) View.VISIBLE else View.GONE
        startValueView.text = pr.start.toString()
        endValueView.text = pr.end.toString()

        refreshCarryVisibility()
        updateScopeLabels()
        updateLastMonthHint()
        updateFormulaInfo()
    }

    private fun refreshCarryVisibility() {
        val show = draft.carryOver ||
            BigDecimal(draft.carriedAmount).signum() != 0 ||
            editing != null
        carriedRow.visibility = if (show) View.VISIBLE else View.GONE
        var carried = BigDecimal.ZERO
        try {
            carried = BudgetStore.signedMoney(draft.carriedAmount)
        } catch (_: Exception) {
        }
        carriedValueView.text = BudgetUiKit.signedDeltaYuan(carried)
        updateFormulaInfo()
    }

    private fun updateScopeLabels() {
        if (draft.category.isNullOrEmpty()) {
            categoryValueView.text = "全部分类"
        } else {
            val names = ArrayList<String>()
            for (id in BudgetStore.splitTokens(draft.category)) {
                names.add(allCategories[id] ?: CategoryStore.displayName(categoryLookup, id))
            }
            categoryValueView.text = names.joinToString("、")
        }

        if (draft.account.isNullOrEmpty()) {
            accountValueView.text = "全部账户"
        } else {
            val names = ArrayList<String>()
            for (id in BudgetStore.splitTokens(draft.account)) {
                names.add(allAccounts[id] ?: "指定账户")
            }
            accountValueView.text = names.joinToString("、")
        }
    }

    private fun updateLastMonthHint() {
        val ledger = Ledger(activity)
        try {
            val db = ledger.readableDatabase
            val prev = BudgetStore.previousMonthActual(db, draft.month, draft.kind, draft.category, draft.account)
            val verb = when (draft.kind) {
                BudgetStore.KIND_EXPENSES -> "支出"
                BudgetStore.KIND_INCOME -> "收入"
                else -> "结余"
            }
            lastMonthHintView.text = "参考：上月同范围$verb ${BudgetUiKit.signedYuan(prev)}"
        } catch (_: Exception) {
            lastMonthHintView.text = ""
        } finally {
            ledger.close()
        }
    }

    private fun updateFormulaInfo() {
        var base = BigDecimal.ZERO
        try {
            base = BudgetStore.targetMoney(draft.kind, draft.amount)
        } catch (_: Exception) {
        }
        var carried = BigDecimal.ZERO
        try {
            carried = BudgetStore.signedMoney(draft.carriedAmount)
        } catch (_: Exception) {
        }
        val transferAdj = editing?.adjustment ?: BigDecimal.ZERO
        val total = base.add(carried).add(transferAdj)
        val title = if (BudgetStore.KIND_EXPENSES == draft.kind) "总预算额度 " else "总目标金额 "
        formulaInfoView.text = title +
            BudgetUiKit.signedYuan(total) +
            "（基础 " +
            BudgetUiKit.signedYuan(base) +
            " · 结转 " +
            BudgetUiKit.signedDeltaYuan(carried) +
            (if (transferAdj.signum() != 0) " · 转移调整 " + BudgetUiKit.signedDeltaYuan(transferAdj) else "") +
            "）"
    }

    private fun suggestName(): String {
        if (!draft.category.isNullOrEmpty()) {
            val cats = BudgetStore.splitTokens(draft.category)
            if (cats.size == 1) {
                val cat = CategoryStore.displayName(categoryLookup, cats[0])
                return cat + if (BudgetStore.KIND_EXPENSES == draft.kind) "预算" else "目标"
            }
        }
        return BudgetStore.periodLabel(draft.periodType, draft.kind)
    }

    private fun titleText(): String {
        return if (editing != null) {
            if (BudgetStore.KIND_EXPENSES == draft.kind) "编辑预算" else "编辑目标"
        } else {
            "创建" + BudgetStore.kindName(draft.kind)
        }
    }

    private fun showPeriodPicker() {
        val codes = arrayOf(
            BudgetStore.PERIOD_MONTH,
            BudgetStore.PERIOD_YEAR,
            BudgetStore.PERIOD_WEEK,
            BudgetStore.PERIOD_CUSTOM
        )
        val labels = arrayOf("每月", "每年", "每周（7天）", "自定义起止日期")
        var checked = 0
        for (i in codes.indices) if (codes[i] == draft.periodType) checked = i

        MaterialAlertDialogBuilder(activity)
            .setTitle("选择预算周期")
            .setSingleChoiceItems(labels, checked) { d, which ->
                draft.periodType = codes[which]
                if (BudgetStore.PERIOD_WEEK == draft.periodType ||
                    BudgetStore.PERIOD_CUSTOM == draft.periodType
                ) {
                    if (draft.startDate.isNullOrEmpty()) {
                        val anchor = LocalDate.now()
                        draft.startDate = anchor.toString()
                        draft.endDate = if (BudgetStore.PERIOD_WEEK == draft.periodType) {
                            anchor.plusDays(6).toString()
                        } else {
                            anchor.plusDays(29).toString()
                        }
                    } else if (BudgetStore.PERIOD_WEEK == draft.periodType) {
                        val s = BudgetStore.parseIsoDate(draft.startDate)
                        draft.endDate = s.plusDays(6).toString()
                    }
                }
                d.dismiss()
                refreshDynamicState()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pickDate(isStart: Boolean) {
        var current: LocalDate = try {
            val text = if (isStart) draft.startDate else draft.endDate
            if (text.isNullOrEmpty()) LocalDate.now() else BudgetStore.parseIsoDate(text)
        } catch (_: Exception) {
            LocalDate.now()
        }
        val dlg = DatePickerDialog(
            activity,
            { _, year, month, dayOfMonth ->
                val picked = LocalDate.of(year, month + 1, dayOfMonth)
                if (isStart) {
                    draft.startDate = picked.toString()
                    if (BudgetStore.PERIOD_WEEK == draft.periodType) {
                        draft.endDate = picked.plusDays(6).toString()
                    } else {
                        try {
                            if (draft.endDate.isNullOrEmpty() ||
                                BudgetStore.parseIsoDate(draft.endDate).isBefore(picked)
                            ) {
                                draft.endDate = picked.toString()
                            }
                        } catch (_: Exception) {
                            draft.endDate = picked.toString()
                        }
                    }
                } else {
                    draft.endDate = picked.toString()
                    try {
                        if (draft.startDate.isNullOrEmpty() ||
                            BudgetStore.parseIsoDate(draft.startDate).isAfter(picked)
                        ) {
                            draft.startDate = picked.toString()
                        }
                    } catch (_: Exception) {
                        draft.startDate = picked.toString()
                    }
                }
                refreshDynamicState()
            },
            current.year,
            current.monthValue - 1,
            current.dayOfMonth
        )
        dlg.show()
    }

    private fun showIconPicker() {
        val panel = ui.col()
        ui.pad(panel, 20, 12, 20, 4)

        panel.addView(ui.label("选择颜色", 13, ui.muted, true))
        ui.gap(panel, 8)
        val colorRow = ui.row()
        val selectedColor = intArrayOf(
            if (draft.iconColor != 0) draft.iconColor else BudgetUiKit.resolveIconColor(0, draft.kind, ui)
        )
        val selectedKey = arrayOf(draft.iconKey)

        val colorDots = ArrayList<View>()
        for (color in BudgetUiKit.COLOR_OPTIONS) {
            val dot = View(activity)
            val lp = LinearLayout.LayoutParams(ui.dp(28f), ui.dp(28f))
            lp.rightMargin = ui.dp(8f)
            dot.background = if (color == selectedColor[0]) {
                BudgetUiKit.outlinedBg(color, ui.text, ui.dp(2f), ui.dp(28f))
            } else {
                BudgetUiKit.pillBg(color, ui.dp(28f))
            }
            dot.setOnClickListener {
                selectedColor[0] = color
                for (j in colorDots.indices) {
                    val c = BudgetUiKit.COLOR_OPTIONS[j]
                    colorDots[j].background = if (c == color) {
                        BudgetUiKit.outlinedBg(c, ui.text, ui.dp(2f), ui.dp(28f))
                    } else {
                        BudgetUiKit.pillBg(c, ui.dp(28f))
                    }
                }
            }
            colorDots.add(dot)
            colorRow.addView(dot, lp)
        }
        panel.addView(colorRow)

        ui.gap(panel, 16)
        panel.addView(ui.label("选择图标", 13, ui.muted, true))
        ui.gap(panel, 8)

        val iconViews = ArrayList<ImageView>()
        for (rowIdx in 0 until 2) {
            val row = ui.row()
            for (colIdx in 0 until 5) {
                val idx = rowIdx * 5 + colIdx
                if (idx >= BudgetUiKit.ICON_OPTIONS.size) break
                val opt = BudgetUiKit.ICON_OPTIONS[idx]
                val cell = ui.col()
                cell.gravity = Gravity.CENTER_HORIZONTAL
                ui.pad(cell, 4, 6, 4, 6)
                val iv = BudgetUiKit.makeCircleIcon(activity, ui, opt.resId, selectedColor[0], 38, 8)
                if (opt.key == selectedKey[0]) {
                    iv.background = BudgetUiKit.outlinedBg(
                        BudgetUiKit.softTint(selectedColor[0], ui.dark),
                        selectedColor[0],
                        ui.dp(2f),
                        ui.dp(38f)
                    )
                }
                iconViews.add(iv)
                cell.addView(iv, LinearLayout.LayoutParams(ui.dp(38f), ui.dp(38f)))
                val lbl = ui.label(opt.label, 11, ui.muted, false)
                lbl.gravity = Gravity.CENTER
                cell.addView(lbl)
                cell.setOnClickListener {
                    selectedKey[0] = opt.key
                    for (k in iconViews.indices) {
                        val active = BudgetUiKit.ICON_OPTIONS[k].key == opt.key
                        iconViews[k].background = if (active) {
                            BudgetUiKit.outlinedBg(
                                BudgetUiKit.softTint(selectedColor[0], ui.dark),
                                selectedColor[0],
                                ui.dp(2f),
                                ui.dp(38f)
                            )
                        } else {
                            BudgetUiKit.pillBg(
                                BudgetUiKit.softTint(selectedColor[0], ui.dark),
                                ui.dp(38f)
                            )
                        }
                    }
                }
                row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
            }
            panel.addView(row)
        }

        MaterialAlertDialogBuilder(activity)
            .setTitle("自定义图标与配色")
            .setView(panel)
            .setNeutralButton("恢复默认") { _, _ ->
                draft.iconKey = ""
                draft.iconColor = 0
                refreshDynamicState()
            }
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                draft.iconKey = selectedKey[0]
                draft.iconColor = selectedColor[0]
                refreshDynamicState()
            }
            .show()
    }

    private fun editCarriedAmount() {
        val box = ui.col()
        ui.pad(box, 20, 8, 20, 0)
        val til = TextInputLayout(
            activity, null, com.google.android.material.R.attr.textInputOutlinedStyle
        )
        til.boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        til.hint = "已结转额度（正数增加可用，负数抵扣超支）"
        BudgetUiKit.styleTextInput(til, ui)
        val et = TextInputEditText(til.context)
        et.setTextColor(ui.text)
        et.setSingleLine(true)
        et.inputType = InputType.TYPE_CLASS_NUMBER or
            InputType.TYPE_NUMBER_FLAG_DECIMAL or
            InputType.TYPE_NUMBER_FLAG_SIGNED
        et.setText(draft.carriedAmount)
        til.addView(et)
        box.addView(til)

        MaterialAlertDialogBuilder(activity)
            .setTitle("调整已结转额度")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                try {
                    val value = BudgetStore.signedMoney(et.text?.toString() ?: "")
                    draft.carriedAmount = value.toPlainString()
                    refreshCarryVisibility()
                } catch (e: Exception) {
                    Toast.makeText(activity, e.message, Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun showCategoryPicker() {
        val keys = ArrayList(allCategories.keys)
        val labels = Array(keys.size) { i -> allCategories[keys[i]] ?: "" }
        val current = BudgetStore.splitTokens(draft.category)
        val checked = BooleanArray(keys.size) { i -> current.contains(keys[i]) }

        MaterialAlertDialogBuilder(activity)
            .setTitle("关联分类（不选即为全部分类）")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setNeutralButton("全部分类") { _, _ ->
                draft.category = ""
                refreshDynamicState()
            }
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                val picked = ArrayList<String>()
                for (i in keys.indices) if (checked[i]) picked.add(keys[i])
                draft.category = BudgetStore.joinTokens(picked)
                refreshDynamicState()
            }
            .show()
    }

    private fun showAccountPicker() {
        val keys = ArrayList(allAccounts.keys)
        if (keys.isEmpty()) {
            Toast.makeText(activity, "当前没有可选账户，将使用全部账户", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = Array(keys.size) { i -> allAccounts[keys[i]] ?: "" }
        val current = BudgetStore.splitTokens(draft.account)
        val checked = BooleanArray(keys.size) { i -> current.contains(keys[i]) }

        MaterialAlertDialogBuilder(activity)
            .setTitle("关联账户（不选即为全部账户）")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setNeutralButton("全部账户") { _, _ ->
                draft.account = ""
                refreshDynamicState()
            }
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                val picked = ArrayList<String>()
                for (i in keys.indices) if (checked[i]) picked.add(keys[i])
                draft.account = BudgetStore.joinTokens(picked)
                refreshDynamicState()
            }
            .show()
    }

    private fun save() {
        try {
            draft.name = nameEdit.text?.toString()?.trim() ?: ""
            val amountText = amountEdit.text?.toString()?.trim() ?: ""
            draft.amount = amountText
            if (amountText.isEmpty()) {
                throw IllegalArgumentException(
                    if (BudgetStore.KIND_EXPENSES == draft.kind) "请输入预算额度" else "请输入目标金额"
                )
            }
            if (editing == null) {
                val id = BudgetStore.create(activity, draft)
                Toast.makeText(activity, "已创建", Toast.LENGTH_SHORT).show()
                listener.onSaved(id)
            } else {
                BudgetStore.edit(activity, editing, draft)
                Toast.makeText(activity, "已保存", Toast.LENGTH_SHORT).show()
                listener.onSaved(editing.id)
            }
        } catch (e: Exception) {
            Toast.makeText(activity, String.format(Locale.CHINA, "保存失败：%s", e.message), Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmDelete() {
        val target = editing ?: return
        MaterialAlertDialogBuilder(activity)
            .setTitle("确认删除？")
            .setMessage("确定删除「${target.name}」？账单本身不会被删除。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                try {
                    BudgetStore.delete(activity, target)
                    Toast.makeText(activity, "已删除", Toast.LENGTH_SHORT).show()
                    listener.onDeleted()
                } catch (e: Exception) {
                    Toast.makeText(activity, "删除失败：" + e.message, Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    companion object {
        @JvmStatic
        fun build(
            activity: Activity,
            ui: SettingsUi,
            month: String,
            initialKind: String?,
            editing: BudgetStore.Budget?,
            listener: Listener
        ): View {
            return BudgetEditScreen(activity, ui, month, initialKind, editing, listener).render()
        }

        private fun findFirstTextView(v: View): TextView? {
            if (v is TextView) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val found = findFirstTextView(v.getChildAt(i))
                    if (found != null) return found
                }
            }
            return null
        }
    }
}
