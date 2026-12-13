@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/**
 * Aligned budget & goal management screen mirroring 小星记账's BudgetActivity
 * (3 direction tabs, period filter chips, pace-marked budget cards, detail,
 * full settings/edit form, and same-period quota transfer).
 */
class BudgetsActivity : Activity() {
    private enum class Screen {
        LIST,
        DETAIL,
        CREATE,
        EDIT,
        TRANSFER
    }

    private lateinit var container: FrameLayout
    private var ui: SettingsUi? = null

    private var selectedMonth = YearMonth.now().toString()
    private var selectedKind = BudgetStore.KIND_EXPENSES
    private var selectedPeriod = "all"
    private var showHidden = false

    private var currentScreen = Screen.LIST
    private var activeBudgetId: String? = null
    private var editingBudget: BudgetStore.Budget? = null
    private var transferFromBudget: BudgetStore.Budget? = null
    private var pausedSinceCreate = false

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)

        val extraMonth = intent.getStringExtra("month")
        if (!extraMonth.isNullOrBlank()) {
            try {
                selectedMonth = BudgetStore.month(extraMonth.trim())
            } catch (_: Exception) {
            }
        }
        val extraTab = intent.getStringExtra("tab")
        if (BudgetStore.KIND_EXPENSES == extraTab ||
            BudgetStore.KIND_INCOME == extraTab ||
            BudgetStore.KIND_BALANCE == extraTab
        ) {
            selectedKind = extraTab
        }
        val extraId = intent.getStringExtra("budget_id")
        if (!extraId.isNullOrBlank()) {
            activeBudgetId = extraId.trim()
            currentScreen = Screen.DETAIL
        } else if (intent.getBooleanExtra("create", false)) {
            currentScreen = Screen.CREATE
        }

        val sUi = SettingsUi.create(this)
        ui = sUi
        val root = sUi.applyWindow()
        setContentView(root)
        container = FrameLayout(this)
        root.addView(container, LinearLayout.LayoutParams(-1, 0, 1f))
        renderCurrentScreen()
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
            if (ui != null && (currentScreen == Screen.LIST || currentScreen == Screen.DETAIL)) {
                renderCurrentScreen()
            }
        }
    }

    override fun onBackPressed() {
        if (currentScreen == Screen.TRANSFER || currentScreen == Screen.EDIT) {
            if (activeBudgetId != null) {
                currentScreen = Screen.DETAIL
                renderCurrentScreen()
                return
            }
        }
        if (currentScreen != Screen.LIST) {
            currentScreen = Screen.LIST
            activeBudgetId = null
            editingBudget = null
            transferFromBudget = null
            renderCurrentScreen()
            return
        }
        super.onBackPressed()
    }

    private fun refresh() {
        renderCurrentScreen()
    }

    private fun renderCurrentScreen() {
        val sUi = ui ?: return
        container.removeAllViews()
        val editTarget = editingBudget
        val transferTarget = transferFromBudget
        val detailId = activeBudgetId

        val next: View = when {
            currentScreen == Screen.CREATE -> {
                BudgetEditScreen.build(
                    this,
                    sUi,
                    selectedMonth,
                    selectedKind,
                    null,
                    object : BudgetEditScreen.Listener {
                        override fun onSaved(budgetId: String) {
                            activeBudgetId = budgetId
                            val ledger = Ledger(this@BudgetsActivity)
                            try {
                                val created = BudgetStore.read(ledger.readableDatabase, budgetId)
                                selectedKind = created.kind
                                selectedMonth = created.month
                            } catch (_: Exception) {
                            } finally {
                                ledger.close()
                            }
                            currentScreen = Screen.DETAIL
                            LedgerWidgets.refreshAllAsync(this@BudgetsActivity)
                            renderCurrentScreen()
                        }

                        override fun onDeleted() {
                            currentScreen = Screen.LIST
                            LedgerWidgets.refreshAllAsync(this@BudgetsActivity)
                            renderCurrentScreen()
                        }

                        override fun onBack() {
                            currentScreen = Screen.LIST
                            renderCurrentScreen()
                        }
                    }
                )
            }
            currentScreen == Screen.EDIT && editTarget != null -> {
                BudgetEditScreen.build(
                    this,
                    sUi,
                    editTarget.month,
                    editTarget.kind,
                    editTarget,
                    object : BudgetEditScreen.Listener {
                        override fun onSaved(budgetId: String) {
                            activeBudgetId = budgetId
                            currentScreen = Screen.DETAIL
                            LedgerWidgets.refreshAllAsync(this@BudgetsActivity)
                            renderCurrentScreen()
                        }

                        override fun onDeleted() {
                            activeBudgetId = null
                            editingBudget = null
                            currentScreen = Screen.LIST
                            LedgerWidgets.refreshAllAsync(this@BudgetsActivity)
                            renderCurrentScreen()
                        }

                        override fun onBack() {
                            currentScreen = if (activeBudgetId != null) Screen.DETAIL else Screen.LIST
                            renderCurrentScreen()
                        }
                    }
                )
            }
            currentScreen == Screen.TRANSFER && transferTarget != null -> {
                BudgetTransferScreen.build(
                    this,
                    sUi,
                    transferTarget,
                    object : BudgetTransferScreen.Listener {
                        override fun onTransferred() {
                            currentScreen = if (activeBudgetId != null) Screen.DETAIL else Screen.LIST
                            LedgerWidgets.refreshAllAsync(this@BudgetsActivity)
                            renderCurrentScreen()
                        }

                        override fun onBack() {
                            currentScreen = if (activeBudgetId != null) Screen.DETAIL else Screen.LIST
                            renderCurrentScreen()
                        }
                    }
                )
            }
            currentScreen == Screen.DETAIL && detailId != null -> {
                BudgetDetailScreen.build(
                    this,
                    sUi,
                    detailId,
                    object : BudgetDetailScreen.Listener {
                        override fun onEdit(budget: BudgetStore.Budget) {
                            editingBudget = budget
                            currentScreen = Screen.EDIT
                            renderCurrentScreen()
                        }

                        override fun onTransfer(budget: BudgetStore.Budget) {
                            transferFromBudget = budget
                            currentScreen = Screen.TRANSFER
                            renderCurrentScreen()
                        }

                        override fun onRefreshRequested() {
                            renderCurrentScreen()
                        }

                        override fun onBack() {
                            activeBudgetId = null
                            currentScreen = Screen.LIST
                            renderCurrentScreen()
                        }
                    }
                )
            }
            else -> {
                currentScreen = Screen.LIST
                buildListScreen()
            }
        }
        container.addView(next, FrameLayout.LayoutParams(-1, -1))
    }

    private fun buildListScreen(): View {
        val sUi = ui!!
        val frame = FrameLayout(this)
        frame.setBackgroundColor(sUi.background)

        val root = sUi.col()
        frame.addView(root, FrameLayout.LayoutParams(-1, -1))

        // 1. Toolbar with Help + Hidden toggle
        root.addView(buildListToolbar())

        // 2. 3 Direction Tabs (支出预算 | 收入目标 | 结余目标)
        root.addView(buildDirectionTabs())

        // 3. Scrollable period filter chips + month stepper + cards
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        val body = sUi.col()
        sUi.pad(body, 10, 8, 10, 88)
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        body.addView(buildPeriodFilterRow())
        sUi.gap(body, 8)
        body.addView(buildMonthStepper())

        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            if (YearMonth.now().toString() == selectedMonth) {
                try {
                    BudgetRollover.applyIfNeeded(this, db, selectedMonth)
                } catch (_: Exception) {
                }
            }
            val legacyAmount = BudgetStore.legacyMonthlyBudget(db, selectedMonth)
            if (legacyAmount != null) {
                sUi.gap(body, 8)
                body.addView(buildLegacyBanner(legacyAmount))
            }

            val items = BudgetStore.listFiltered(db, selectedMonth, selectedKind, selectedPeriod, showHidden)
            val accountNames = BudgetStore.accountNames(db)

            if (items.isEmpty()) {
                sUi.gap(body, 120)
                body.addView(buildEmptyState())
            } else {
                sUi.gap(body, 8)
                body.addView(buildOverviewStrip(items))
                sUi.gap(body, 8)
                for (i in items.indices) {
                    val b = items[i]
                    val segMode = if (items.size == 1) 3 else if (i == 0) 0 else if (i == items.size - 1) 2 else 1
                    body.addView(buildBudgetCard(b, accountNames, segMode))
                    if (i < items.size - 1) sUi.gap(body, 2)
                }
            }
        } catch (e: Exception) {
            sUi.gap(body, 16)
            body.addView(sUi.label("读取预算失败：${e.message}", 14, BudgetUiKit.errorColor(sUi), false))
        } finally {
            ledger.close()
        }

        // 4. ExtendedFloatingActionButton ("创建预算目标")
        val fab = ExtendedFloatingActionButton(this)
        fab.text = "创建预算目标"
        fab.setIconResource(R.drawable.reference_ic_action_add)
        val fabContainer = BudgetUiKit.fabContainerColor(sUi)
        val fabContent = BudgetUiKit.fabContentColor(sUi)
        fab.backgroundTintList = ColorStateList.valueOf(fabContainer)
        fab.iconTint = ColorStateList.valueOf(fabContent)
        fab.setTextColor(fabContent)
        fab.rippleColor = ColorStateList.valueOf(BudgetUiKit.softTint(sUi.accent, sUi.dark))
        fab.setOnClickListener {
            currentScreen = Screen.CREATE
            renderCurrentScreen()
        }
        val flp = FrameLayout.LayoutParams(-2, -2)
        flp.gravity = Gravity.BOTTOM or Gravity.END
        flp.rightMargin = sUi.dp(16f)
        flp.bottomMargin = sUi.dp(16f)
        frame.addView(fab, flp)

        return frame
    }

    private fun buildListToolbar(): LinearLayout {
        val sUi = ui!!
        val bar = sUi.row()
        bar.minimumHeight = sUi.dp(56f)
        bar.gravity = Gravity.CENTER_VERTICAL
        sUi.pad(bar, 4, 4, 8, 4)

        val back = ImageView(this)
        back.setImageResource(R.drawable.setting_ref_ic_action_back)
        back.imageTintList = ColorStateList.valueOf(sUi.text)
        back.contentDescription = "返回"
        val bp = sUi.dp(12f)
        back.setPadding(bp, bp, bp, bp)
        back.setOnClickListener { finish() }
        bar.addView(back, LinearLayout.LayoutParams(sUi.dp(48f), sUi.dp(48f)))

        val title = sUi.label(if (showHidden) "预算与目标（含隐藏）" else "预算与目标", 18, sUi.text, false)
        val tlp = LinearLayout.LayoutParams(0, -2, 1f)
        tlp.leftMargin = sUi.dp(8f)
        bar.addView(title, tlp)

        val rolloverBtn = ImageView(this)
        rolloverBtn.setImageResource(R.drawable.reference_ic_menu_cycle)
        rolloverBtn.imageTintList = ColorStateList.valueOf(
            if (BudgetRollover.isAutoRolloverEnabled(this)) sUi.accent else sUi.text
        )
        rolloverBtn.contentDescription = "自动结转设置"
        rolloverBtn.setPadding(bp, bp, bp, bp)
        rolloverBtn.setOnClickListener { BudgetRollover.showSettings(this) { refresh() } }
        bar.addView(rolloverBtn, LinearLayout.LayoutParams(sUi.dp(44f), sUi.dp(48f)))

        val infoBtn = ImageView(this)
        infoBtn.setImageResource(R.drawable.budget_ic_info)
        infoBtn.imageTintList = ColorStateList.valueOf(sUi.text)
        infoBtn.contentDescription = "预算说明"
        infoBtn.setPadding(bp, bp, bp, bp)
        infoBtn.setOnClickListener { BudgetUiKit.showHelpDialog(this) }
        bar.addView(infoBtn, LinearLayout.LayoutParams(sUi.dp(44f), sUi.dp(48f)))

        val hideToggleBtn = ImageView(this)
        hideToggleBtn.setImageResource(if (showHidden) R.drawable.budget_ic_eye_on else R.drawable.budget_ic_eye_off)
        hideToggleBtn.imageTintList = ColorStateList.valueOf(if (showHidden) sUi.accent else sUi.text)
        hideToggleBtn.contentDescription = "隐藏项"
        hideToggleBtn.setPadding(bp, bp, bp, bp)
        hideToggleBtn.setOnClickListener {
            showHidden = !showHidden
            Toast.makeText(
                this, if (showHidden) "已显示隐藏项" else "已隐藏「隐藏」状态的预算", Toast.LENGTH_SHORT
            ).show()
            renderCurrentScreen()
        }
        bar.addView(hideToggleBtn, LinearLayout.LayoutParams(sUi.dp(44f), sUi.dp(48f)))
        return bar
    }

    private fun buildDirectionTabs(): View {
        val sUi = ui!!
        val wrapper = sUi.col()
        val strip = sUi.row()
        strip.gravity = Gravity.CENTER_VERTICAL

        val kinds = arrayOf(BudgetStore.KIND_EXPENSES, BudgetStore.KIND_INCOME, BudgetStore.KIND_BALANCE)
        for (k in kinds) {
            val active = k == selectedKind
            val tab = sUi.col()
            tab.gravity = Gravity.CENTER_HORIZONTAL
            tab.minimumHeight = sUi.dp(44f)

            val tv = sUi.label(BudgetStore.kindName(k), 14, if (active) sUi.accent else sUi.muted, active)
            tv.gravity = Gravity.CENTER
            val tvLp = LinearLayout.LayoutParams(-2, 0, 1f)
            tab.addView(tv, tvLp)

            val indicator = View(this)
            indicator.background = BudgetUiKit.pillBg(if (active) sUi.accent else 0x00000000, sUi.dp(2f))
            val indLp = LinearLayout.LayoutParams(sUi.dp(28f), sUi.dp(3f))
            tab.addView(indicator, indLp)

            tab.setOnClickListener {
                if (selectedKind != k) {
                    selectedKind = k
                    renderCurrentScreen()
                }
            }
            strip.addView(tab, LinearLayout.LayoutParams(0, sUi.dp(44f), 1f))
        }
        wrapper.addView(strip)

        val divider = View(this)
        divider.setBackgroundColor(BudgetUiKit.outlineVariantColor(sUi))
        wrapper.addView(divider, LinearLayout.LayoutParams(-1, sUi.dp(0.5f).coerceAtLeast(1)))
        return wrapper
    }

    private fun buildPeriodFilterRow(): View {
        val sUi = ui!!
        val hsv = HorizontalScrollView(this)
        hsv.isHorizontalScrollBarEnabled = false
        val row = sUi.row()
        sUi.pad(row, 2, 2, 2, 2)
        hsv.addView(row)

        val codes = arrayOf(
            "all",
            BudgetStore.PERIOD_MONTH,
            BudgetStore.PERIOD_YEAR,
            BudgetStore.PERIOD_WEEK,
            BudgetStore.PERIOD_CUSTOM
        )
        val labels = arrayOf(
            "全部",
            BudgetStore.periodLabel(BudgetStore.PERIOD_MONTH, selectedKind),
            BudgetStore.periodLabel(BudgetStore.PERIOD_YEAR, selectedKind),
            BudgetStore.periodLabel(BudgetStore.PERIOD_WEEK, selectedKind),
            "自定义"
        )

        for (i in codes.indices) {
            val code = codes[i]
            val checked = code == selectedPeriod
            val chip = MaterialButton(
                this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
            )
            chip.text = labels[i]
            chip.textSize = 13f
            chip.cornerRadius = sUi.dp(8f)
            chip.insetTop = 0
            chip.insetBottom = 0
            chip.minimumHeight = sUi.dp(32f)
            chip.minHeight = sUi.dp(32f)
            chip.minWidth = 0
            chip.setPadding(sUi.dp(12f), 0, sUi.dp(12f), 0)
            chip.backgroundTintList = ColorStateList.valueOf(if (checked) sUi.accentSoft else BudgetUiKit.cardSurface(sUi))
            chip.strokeColor = ColorStateList.valueOf(if (checked) sUi.accent else BudgetUiKit.outlineVariantColor(sUi))
            chip.strokeWidth = sUi.dp(1f)
            chip.rippleColor = ColorStateList.valueOf(BudgetUiKit.softTint(sUi.accent, sUi.dark))
            chip.setTextColor(if (checked) sUi.accent else sUi.text)
            chip.setOnClickListener {
                selectedPeriod = code
                renderCurrentScreen()
            }
            val lp = LinearLayout.LayoutParams(-2, sUi.dp(32f))
            if (i < codes.size - 1) lp.rightMargin = sUi.dp(8f)
            row.addView(chip, lp)
        }
        return hsv
    }

    private fun buildMonthStepper(): View {
        val sUi = ui!!
        val bar = sUi.row()
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.minimumHeight = sUi.dp(46f)
        bar.background = sUi.segmentedShape(BudgetUiKit.cardSurface(sUi), 3)
        sUi.pad(bar, 10, 4, 10, 4)

        val prev = ImageView(this)
        prev.setImageResource(R.drawable.reference_ic_arrow_left)
        prev.imageTintList = ColorStateList.valueOf(sUi.text)
        prev.contentDescription = "上个月"
        val p = sUi.dp(8f)
        prev.setPadding(p, p, p, p)
        prev.setOnClickListener {
            selectedMonth = YearMonth.parse(selectedMonth).minusMonths(1).toString()
            renderCurrentScreen()
        }
        bar.addView(prev, LinearLayout.LayoutParams(sUi.dp(38f), sUi.dp(38f)))

        val ym = YearMonth.parse(selectedMonth)
        val label = String.format(Locale.CHINA, "%d年%d月", ym.year, ym.monthValue)
        val center = sUi.label(label, 15, sUi.text, true)
        center.gravity = Gravity.CENTER
        center.setOnClickListener { pickMonthDialog() }
        bar.addView(center, LinearLayout.LayoutParams(0, -2, 1f))

        val next = ImageView(this)
        next.setImageResource(R.drawable.reference_ic_arrow_right)
        next.imageTintList = ColorStateList.valueOf(sUi.text)
        next.contentDescription = "下个月"
        next.setPadding(p, p, p, p)
        next.setOnClickListener {
            selectedMonth = YearMonth.parse(selectedMonth).plusMonths(1).toString()
            renderCurrentScreen()
        }
        bar.addView(next, LinearLayout.LayoutParams(sUi.dp(38f), sUi.dp(38f)))
        return bar
    }

    private fun buildLegacyBanner(legacyAmount: BigDecimal): View {
        val sUi = ui!!
        val card = sUi.row()
        card.gravity = Gravity.CENTER_VERTICAL
        card.background = sUi.segmentedShape(sUi.accentSoft, 3)
        sUi.pad(card, 14, 10, 12, 10)

        val info = sUi.col()
        info.addView(sUi.label("发现旧版月度总预算 ${BudgetUiKit.signedYuan(legacyAmount)}", 13, sUi.text, true))
        info.addView(sUi.label("可迁移为新版支出预算，保留统计并支持首页与明细", 11, sUi.muted, false))
        card.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

        val migrateBtn = MaterialButton(this)
        migrateBtn.text = "迁移"
        migrateBtn.textSize = 12f
        migrateBtn.cornerRadius = sUi.dp(16f)
        migrateBtn.insetTop = 0
        migrateBtn.insetBottom = 0
        migrateBtn.minimumHeight = sUi.dp(32f)
        migrateBtn.minHeight = sUi.dp(32f)
        migrateBtn.backgroundTintList = ColorStateList.valueOf(sUi.accent)
        migrateBtn.setTextColor(BudgetUiKit.onPrimaryColor(sUi))
        migrateBtn.rippleColor = ColorStateList.valueOf(BudgetUiKit.softTint(sUi.accent, sUi.dark))
        migrateBtn.setOnClickListener {
            try {
                val newId = BudgetStore.migrateLegacyMonthlyBudget(this, selectedMonth)
                Toast.makeText(this, "已迁移为新版支出预算", Toast.LENGTH_SHORT).show()
                selectedKind = BudgetStore.KIND_EXPENSES
                activeBudgetId = newId
                currentScreen = Screen.DETAIL
                LedgerWidgets.refreshAllAsync(this)
                renderCurrentScreen()
            } catch (e: Exception) {
                Toast.makeText(this, "迁移失败：${e.message}", Toast.LENGTH_LONG).show()
            }
        }
        card.addView(migrateBtn)
        return card
    }

    private fun buildOverviewStrip(items: List<BudgetStore.Budget>): View {
        val sUi = ui!!
        var sumGoal = BigDecimal.ZERO
        var sumActual = BigDecimal.ZERO
        for (b in items) {
            sumGoal = sumGoal.add(b.goal())
            sumActual = sumActual.add(b.actual())
        }
        val sumRem = sumGoal.subtract(sumActual)

        val strip = sUi.row()
        strip.background = sUi.segmentedShape(BudgetUiKit.surfaceVariant(sUi), 3)
        sUi.pad(strip, 14, 10, 14, 10)
        val kindShort = when (selectedKind) {
            BudgetStore.KIND_EXPENSES -> "预算"
            BudgetStore.KIND_INCOME -> "目标"
            else -> "结余目标"
        }
        val text = "${items.size} 项$kindShort · 总额 ${BudgetUiKit.signedYuan(sumGoal)} · " +
            "${if (BudgetStore.KIND_EXPENSES == selectedKind) "剩余 " else "差额 "}${BudgetUiKit.signedYuan(sumRem)}"
        strip.addView(sUi.label(text, 12, sUi.muted, false))
        return strip
    }

    private fun buildBudgetCard(
        b: BudgetStore.Budget,
        accountNames: Map<String, String>,
        segMode: Int = 3
    ): View {
        val sUi = ui!!
        val card = sUi.col()
        card.background = sUi.segmentedShape(BudgetUiKit.cardSurface(sUi), segMode)
        sUi.pad(card, 16, 14, 16, 14)

        val top = sUi.row()
        top.gravity = Gravity.CENTER_VERTICAL

        val categoryMap = BudgetUiKit.loadCategoryMap(this)
        val iconColor = BudgetUiKit.resolveIconColor(b, sUi)
        val iv = BudgetUiKit.makeCircleIcon(
            this, sUi, BudgetUiKit.resolveIconRes(categoryMap, b), iconColor, 28, 5
        )
        top.addView(iv, LinearLayout.LayoutParams(sUi.dp(28f), sUi.dp(28f)))

        val mid = sUi.col()
        val mlp = LinearLayout.LayoutParams(0, -2, 1f)
        mlp.leftMargin = sUi.dp(12f)
        mlp.rightMargin = sUi.dp(8f)

        val nameRow = sUi.row()
        nameRow.gravity = Gravity.CENTER_VERTICAL
        val nameText = b.name + if (b.hidden) " [已隐藏]" else ""
        nameRow.addView(sUi.label(nameText, 15, sUi.text, true))
        if (b.showHome) {
            val homeIcon = ImageView(this)
            homeIcon.setImageResource(R.drawable.reference_ic_home)
            homeIcon.imageTintList = ColorStateList.valueOf(sUi.accent)
            val hlp = LinearLayout.LayoutParams(sUi.dp(13f), sUi.dp(13f))
            hlp.leftMargin = sUi.dp(5f)
            nameRow.addView(homeIcon, hlp)
        }
        mid.addView(nameRow)

        val range = b.periodRange()
        val meta = "${BudgetStore.periodLabel(b.periodType, b.kind)} · ${range.formatRange(false)} · ${b.scopeWithLookups(categoryMap, accountNames)}"
        mid.addView(sUi.label(meta, 11, sUi.muted, false))
        top.addView(mid, mlp)

        val rightCol = sUi.col()
        rightCol.gravity = Gravity.END
        val statusCaption: String
        var displayAmt = b.remaining().abs()
        val amtColor: Int
        if (BudgetStore.KIND_EXPENSES == b.kind) {
            val over = b.overspent()
            statusCaption = if (over) "超支" else "剩余"
            amtColor = if (over) BudgetUiKit.errorColor(sUi) else sUi.text
        } else {
            val reached = b.reached()
            statusCaption = if (reached) "已达成" else "距离目标"
            amtColor = if (reached) BudgetUiKit.okColor(sUi) else sUi.text
            if (reached) displayAmt = b.actual().subtract(b.goal())
        }
        val tvStatus = sUi.label(statusCaption, 11, sUi.muted, false)
        tvStatus.gravity = Gravity.END
        rightCol.addView(tvStatus)
        val tvAmt = sUi.label(BudgetUiKit.signedYuan(displayAmt), 16, amtColor, true)
        tvAmt.gravity = Gravity.END
        rightCol.addView(tvAmt)
        top.addView(rightCol)
        card.addView(top)

        sUi.gap(card, 10)

        val fillColor = when {
            b.overspent() -> BudgetUiKit.errorColor(sUi)
            b.reached() -> BudgetUiKit.okColor(sUi)
            else -> iconColor
        }
        val bar = BudgetProgressView(this, BudgetUiKit.trackColor(sUi), fillColor, sUi.text)
        bar.setValues(b.progressPermille(), range.paceFraction(LocalDate.now()))
        card.addView(bar, LinearLayout.LayoutParams(-1, sUi.dp(12f)))

        sUi.gap(card, 8)

        val bottom = sUi.row()
        bottom.gravity = Gravity.CENTER_VERTICAL
        val actualLabel = when (b.kind) {
            BudgetStore.KIND_EXPENSES -> "已用 "
            BudgetStore.KIND_INCOME -> "已收 "
            else -> "结余 "
        }
        bottom.addView(
            sUi.label(
                actualLabel + BudgetUiKit.signedYuan(b.actual()) + " / " + BudgetUiKit.signedYuan(b.goal()),
                12,
                sUi.muted,
                false
            ),
            LinearLayout.LayoutParams(0, -2, 1f)
        )

        val remDays = range.remainingDaysFrom(LocalDate.now())
        val dailyText = if (remDays <= 0) {
            "周期已结束"
        } else {
            "剩余日均 ${BudgetUiKit.signedYuan(b.remainingDailyAvg(LocalDate.now()).max(BigDecimal.ZERO))}"
        }
        bottom.addView(sUi.label(dailyText, 12, sUi.muted, false))
        card.addView(bottom)

        card.setOnClickListener {
            activeBudgetId = b.id
            currentScreen = Screen.DETAIL
            renderCurrentScreen()
        }
        return card
    }

    private fun buildEmptyState(): View {
        val sUi = ui!!
        val box = sUi.col()
        box.gravity = Gravity.CENTER_HORIZONTAL
        sUi.pad(box, 20, 12, 20, 12)

        val lottie = LottieAnimationView(this)
        lottie.setAnimation("reference_puzzle.json")
        lottie.repeatCount = LottieDrawable.INFINITE
        lottie.playAnimation()
        box.addView(lottie, LinearLayout.LayoutParams(sUi.dp(140f), sUi.dp(140f)))

        sUi.gap(box, 8)
        val title = sUi.label("暂无${BudgetStore.kindName(selectedKind)}", 16, sUi.text, true)
        title.gravity = Gravity.CENTER
        box.addView(title)

        sUi.gap(box, 4)
        val sub = sUi.label("点击右下角「创建预算目标」开始管理收支进度", 13, sUi.muted, false)
        sub.gravity = Gravity.CENTER
        box.addView(sub)
        return box
    }

    private fun pickMonthDialog() {
        val current = YearMonth.parse(selectedMonth)
        val now = YearMonth.now()
        val choices = Array(7) { "" }
        val months = Array(7) { "" }
        for (i in -3..3) {
            val ym = current.plusMonths(i.toLong())
            months[i + 3] = ym.toString()
            choices[i + 3] = String.format(Locale.CHINA, "%d年%d月 (%s)", ym.year, ym.monthValue, ym.toString()) +
                if (ym == now) " · 本月" else ""
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("切换查看月份")
            .setItems(choices) { _, which ->
                selectedMonth = months[which]
                renderCurrentScreen()
            }
            .setNeutralButton("回到本月") { _, _ ->
                selectedMonth = now.toString()
                renderCurrentScreen()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
