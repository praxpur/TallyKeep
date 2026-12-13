package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Full-screen multi-dimension report breakdown and daily balance screen. */
class ReportListActivity : Activity() {

    private class ReportResultHolder(val result: ReportEngine.ReportResult)

    private var ui: SettingsUi? = null
    private var body: LinearLayout? = null
    private var dimension = ReportEngine.DIM_CATEGORY
    private var periodType = ReportEngine.PERIOD_MONTH
    private var mode = ReportEngine.MODE_EXPENSE
    private var activeTab = TAB_RANKING
    private var anchorMillis = 0L
    private var customStartMillis = 0L
    private var customEndMillis = 0L
    private var categoryLookup: Map<String, CategoryStore.Category> = emptyMap()

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        val sUi = SettingsUi.create(this)
        ui = sUi

        anchorMillis = System.currentTimeMillis()
        val inStart = intent.getLongExtra(EXTRA_START_MILLIS, 0L)
        val inEnd = intent.getLongExtra(EXTRA_END_MILLIS, 0L)
        val inMode = intent.getStringExtra(EXTRA_MODE)
        val inDim = intent.getStringExtra(EXTRA_DIMENSION)

        mode = if (ReportEngine.MODE_INCOME == inMode || ReportEngine.MODE_BALANCE == inMode) {
            inMode
        } else {
            ReportEngine.MODE_EXPENSE
        }
        if (!inDim.isNullOrEmpty()) {
            dimension = inDim
        }

        if (inStart > 0 && inEnd > inStart) {
            periodType = ReportEngine.PERIOD_CUSTOM
            customStartMillis = inStart
            customEndMillis = inEnd
        } else {
            periodType = ReportSettings.getDefaultPeriod(this)
            val range = ReportEngine.periodRange(periodType, anchorMillis)
            customStartMillis = range[0]
            customEndMillis = range[1]
        }

        if (savedInstanceState != null) {
            val savedDim = savedInstanceState.getString("dimension")
            if (!savedDim.isNullOrEmpty()) dimension = savedDim
            val savedPeriod = savedInstanceState.getString("periodType")
            if (!savedPeriod.isNullOrEmpty()) periodType = savedPeriod
            val savedMode = savedInstanceState.getString("mode")
            if (ReportEngine.MODE_EXPENSE == savedMode ||
                ReportEngine.MODE_INCOME == savedMode ||
                ReportEngine.MODE_BALANCE == savedMode
            ) {
                mode = savedMode
            }
            val savedTab = savedInstanceState.getInt("activeTab", activeTab)
            if (savedTab == TAB_RANKING || savedTab == TAB_DAILY_BALANCE) {
                activeTab = savedTab
            }
            val savedAnchor = savedInstanceState.getLong("anchorMillis", 0L)
            if (savedAnchor > 0L) anchorMillis = savedAnchor
            val savedStart = savedInstanceState.getLong("customStartMillis", 0L)
            val savedEnd = savedInstanceState.getLong("customEndMillis", 0L)
            if (savedStart > 0L && savedEnd > savedStart) {
                customStartMillis = savedStart
                customEndMillis = savedEnd
            }
        }

        val root = sUi.applyWindow()
        val toolbar = sUi.toolbar("多维收支报表") { finish() }
        val settingsBtn = ImageButton(this)
        settingsBtn.setImageResource(R.drawable.reference_ic_menu_setting)
        settingsBtn.imageTintList = ColorStateList.valueOf(sUi.text)
        settingsBtn.setBackgroundColor(Color.TRANSPARENT)
        settingsBtn.scaleType = ImageView.ScaleType.CENTER
        settingsBtn.contentDescription = "设置"
        settingsBtn.setOnClickListener { ReportSettings.show(this) { reload() } }
        toolbar.addView(settingsBtn, LinearLayout.LayoutParams(sUi.dp(48f), sUi.dp(56f)))
        root.addView(toolbar)

        val scroll = ScrollView(this)
        val b = sUi.col()
        body = b
        sUi.pad(b, 10, 6, 10, 24)
        scroll.addView(b)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        reload()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("dimension", dimension)
        outState.putString("periodType", periodType)
        outState.putString("mode", mode)
        outState.putInt("activeTab", activeTab)
        outState.putLong("anchorMillis", anchorMillis)
        outState.putLong("customStartMillis", customStartMillis)
        outState.putLong("customEndMillis", customEndMillis)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (!AppearanceSettings.refreshIfChanged(this) && body != null) {
            reload()
        }
    }

    private fun reload() {
        val sUi = ui ?: return
        val b = body ?: return
        b.removeAllViews()

        val startMillis: Long
        val endMillis: Long
        if (ReportEngine.PERIOD_CUSTOM == periodType) {
            startMillis = customStartMillis
            endMillis = customEndMillis
        } else {
            val range = ReportEngine.periodRange(periodType, anchorMillis)
            startMillis = range[0]
            endMillis = range[1]
        }

        val holder = ReportResultHolder(
            ReportEngine.generate(this, dimension, periodType, mode, startMillis, endMillis)
        )
        val ledger = Ledger(this)
        categoryLookup = try {
            CategoryStore.byId(ledger.readableDatabase)
        } catch (_: Exception) {
            emptyMap()
        } finally {
            ledger.close()
        }

        buildModeSelector()
        sUi.gap(b, 10)
        buildPeriodSelector(startMillis, endMillis)
        sUi.gap(b, 10)
        buildDimensionSelector()
        sUi.gap(b, 12)
        buildSummaryCard(holder.result)
        sUi.gap(b, 12)
        buildTabSwitcher()
        sUi.gap(b, 10)

        if (activeTab == TAB_DAILY_BALANCE) {
            buildDailyBalanceList(holder.result)
        } else {
            buildRankedList(holder.result)
        }
    }

    private fun buildModeSelector() {
        val sUi = ui!!
        val b = body!!
        val row = sUi.row()
        row.background = sUi.shape(sUi.surface, 14f)
        sUi.pad(row, 8, 2, 8, 2)
        for (i in MODE_KEYS.indices) {
            val key = MODE_KEYS[i]
            val selected = key == mode
            val tabCol = sUi.col()
            tabCol.gravity = Gravity.CENTER_HORIZONTAL
            val tab = sUi.label(MODE_LABELS[i], 14, if (selected) sUi.accent else sUi.muted, selected)
            tab.gravity = Gravity.CENTER
            tabCol.addView(tab, LinearLayout.LayoutParams(-1, sUi.dp(38f)))
            val indicator = View(this)
            if (selected) {
                indicator.background = sUi.shape(sUi.accent, 2f)
            }
            tabCol.addView(indicator, LinearLayout.LayoutParams(sUi.dp(24f), sUi.dp(3f)))
            tabCol.setOnClickListener {
                if (key != mode) {
                    mode = key
                    reload()
                }
            }
            row.addView(tabCol, LinearLayout.LayoutParams(0, -2, 1f))
        }
        b.addView(row)
    }

    private fun buildPeriodSelector(startMillis: Long, endMillis: Long) {
        val sUi = ui!!
        val b = body!!
        val card = sUi.col()
        card.background = sUi.shape(sUi.surface, 16f)
        sUi.pad(card, 12, 10, 12, 10)

        val chips = sUi.row()
        for (i in PERIOD_KEYS.indices) {
            val key = PERIOD_KEYS[i]
            val selected = key == periodType
            val chip = sUi.label(PERIOD_LABELS[i], 13, if (selected) sUi.accent else sUi.muted, selected)
            chip.gravity = Gravity.CENTER
            sUi.pad(chip, 6, 0, 6, 0)
            chip.background = sUi.shape(if (selected) sUi.accentSoft else Color.TRANSPARENT, 8f)
            chip.setOnClickListener {
                if (ReportEngine.PERIOD_CUSTOM == key) {
                    pickCustomRange()
                } else {
                    periodType = key
                    reload()
                }
            }
            chips.addView(chip, LinearLayout.LayoutParams(0, sUi.dp(32f), 1f))
        }
        card.addView(chips)
        sUi.gap(card, 8)

        val nav = sUi.row()
        nav.gravity = Gravity.CENTER_VERTICAL
        val isCustom = ReportEngine.PERIOD_CUSTOM == periodType
        if (!isCustom) {
            val prev = ImageButton(this)
            prev.setImageResource(R.drawable.reference_ic_arrow_left)
            prev.imageTintList = ColorStateList.valueOf(sUi.text)
            prev.setBackgroundColor(Color.TRANSPARENT)
            prev.scaleType = ImageView.ScaleType.CENTER
            prev.contentDescription = "上一周期"
            prev.setOnClickListener {
                anchorMillis = ReportEngine.shiftAnchor(periodType, anchorMillis, -1)
                reload()
            }
            nav.addView(prev, LinearLayout.LayoutParams(sUi.dp(40f), sUi.dp(36f)))
        }

        val rangeText = sUi.label(formatRange(startMillis, endMillis), 13, sUi.text, true)
        rangeText.gravity = Gravity.CENTER
        sUi.pad(rangeText, 12, 0, 12, 0)
        rangeText.background = sUi.shape(BudgetUiKit.surfaceHighestColor(sUi), 18f)
        if (isCustom) {
            rangeText.setOnClickListener { pickCustomRange() }
        }
        val rangeLp = LinearLayout.LayoutParams(0, sUi.dp(34f), 1f)
        rangeLp.leftMargin = sUi.dp(6f)
        rangeLp.rightMargin = sUi.dp(6f)
        nav.addView(rangeText, rangeLp)

        if (!isCustom) {
            val next = ImageButton(this)
            next.setImageResource(R.drawable.reference_ic_arrow_right)
            next.imageTintList = ColorStateList.valueOf(sUi.text)
            next.setBackgroundColor(Color.TRANSPARENT)
            next.scaleType = ImageView.ScaleType.CENTER
            next.contentDescription = "下一周期"
            next.setOnClickListener {
                anchorMillis = ReportEngine.shiftAnchor(periodType, anchorMillis, 1)
                reload()
            }
            nav.addView(next, LinearLayout.LayoutParams(sUi.dp(40f), sUi.dp(36f)))
        }

        card.addView(nav)
        b.addView(card)
    }

    private fun buildDimensionSelector() {
        val sUi = ui!!
        val b = body!!
        val scroll = HorizontalScrollView(this)
        scroll.isHorizontalScrollBarEnabled = false
        val row = sUi.row()
        for (i in DIM_KEYS.indices) {
            val key = DIM_KEYS[i]
            val selected = key == dimension
            val chip = sUi.label(DIM_LABELS[i], 13, if (selected) sUi.accent else sUi.text, selected)
            chip.gravity = Gravity.CENTER
            sUi.pad(chip, 14, 0, 14, 0)
            val bg = sUi.shape(if (selected) sUi.accentSoft else sUi.surface, 8f)
            if (!selected) {
                bg.setStroke(sUi.dp(1f), BudgetUiKit.outlineVariantColor(sUi))
            }
            chip.background = bg
            val lp = LinearLayout.LayoutParams(-2, sUi.dp(32f))
            if (i > 0) lp.leftMargin = sUi.dp(8f)
            chip.setOnClickListener {
                if (key != dimension) {
                    dimension = key
                    reload()
                }
            }
            row.addView(chip, lp)
        }
        scroll.addView(row)
        b.addView(scroll)
    }

    private fun buildSummaryCard(result: ReportEngine.ReportResult) {
        val sUi = ui!!
        val b = body!!
        val card = sUi.col()
        card.background = sUi.shape(sUi.surface, 16f)
        sUi.pad(card, 16, 14, 16, 14)

        val expColor = BudgetUiKit.errorColor(sUi)
        val incColor = BudgetUiKit.okColor(sUi)

        val cols = sUi.row()
        cols.addView(
            metricColumn("总支出", "¥${money(result.totalExpense)}", expColor),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        cols.addView(
            metricColumn("总收入", "¥${money(result.totalIncome)}", incColor),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        val netPrefix = if (result.totalNet.signum() > 0) "+" else if (result.totalNet.signum() < 0) "-" else ""
        val netColor = if (result.totalNet.signum() >= 0) incColor else expColor
        cols.addView(
            metricColumn("净结余", "${netPrefix}¥${money(result.totalNet.abs())}", netColor),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        card.addView(cols)

        sUi.gap(card, 8)
        val countView = sUi.label("共 ${result.totalCount} 笔交易  ·  ${BillAccounting.POLICY_NOTE}", 11, sUi.muted, false)
        card.addView(countView)
        b.addView(card)
    }

    private fun metricColumn(title: String, value: String, valueColor: Int): LinearLayout {
        val sUi = ui!!
        val col = sUi.col()
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.addView(sUi.label(title, 12, sUi.muted, false))
        sUi.gap(col, 4)
        val valTv = sUi.label(value, 15, valueColor, true)
        valTv.isSingleLine = true
        valTv.ellipsize = TextUtils.TruncateAt.END
        col.addView(valTv)
        return col
    }

    private fun buildTabSwitcher() {
        val sUi = ui!!
        val b = body!!
        val row = sUi.row()
        row.background = sUi.shape(sUi.surface, 12f)
        sUi.pad(row, 8, 2, 8, 2)

        val labels = arrayOf("分类排行", "日收支差")
        for (i in labels.indices) {
            val tabIndex = i
            val selected = activeTab == tabIndex
            val tabCol = sUi.col()
            tabCol.gravity = Gravity.CENTER_HORIZONTAL
            val tab = sUi.label(labels[i], 13, if (selected) sUi.accent else sUi.muted, selected)
            tab.gravity = Gravity.CENTER
            tabCol.addView(tab, LinearLayout.LayoutParams(-1, sUi.dp(36f)))
            val indicator = View(this)
            if (selected) {
                indicator.background = sUi.shape(sUi.accent, 2f)
            }
            tabCol.addView(indicator, LinearLayout.LayoutParams(sUi.dp(24f), sUi.dp(3f)))
            tabCol.setOnClickListener {
                if (activeTab != tabIndex) {
                    activeTab = tabIndex
                    reload()
                }
            }
            row.addView(tabCol, LinearLayout.LayoutParams(0, -2, 1f))
        }
        b.addView(row)
    }

    private fun addLottieEmptyState(tipText: String) {
        val sUi = ui!!
        val b = body!!
        val empty = sUi.col()
        empty.gravity = Gravity.CENTER
        sUi.pad(empty, 16, 40, 16, 28)
        val lottie = LottieAnimationView(this)
        lottie.setAnimation("reference_dragon.json")
        lottie.repeatCount = LottieDrawable.INFINITE
        lottie.playAnimation()
        empty.addView(lottie, LinearLayout.LayoutParams(sUi.dp(150f), sUi.dp(150f)))
        sUi.gap(empty, 12)
        val tip = sUi.label(tipText, 13, BudgetUiKit.outlineColor(sUi), false)
        tip.gravity = Gravity.CENTER
        empty.addView(tip)
        b.addView(empty, LinearLayout.LayoutParams(-1, -2))
    }

    private fun resolveDimensionIcon(entry: ReportEngine.BreakdownEntry): Int {
        val income = ReportEngine.MODE_INCOME == mode
        if (ReportEngine.DIM_CATEGORY == dimension) {
            return CategoryStore.iconResource(categoryLookup, entry.key, income)
        }
        if (ReportEngine.DIM_PARENT_CATEGORY == dimension) {
            for (c in categoryLookup.values) {
                if (c.name == entry.label || c.id == entry.key) {
                    return CategoryStore.iconResource(categoryLookup, c.id, income)
                }
            }
            return ReferenceCategoryIcon.resource(entry.key, entry.label, income)
        }
        if (ReportEngine.DIM_ACCOUNT == dimension) {
            return R.drawable.reference_ic_account_outline
        }
        return R.drawable.reference_ic_chart_outline
    }

    private fun buildRankedList(result: ReportEngine.ReportResult) {
        val sUi = ui!!
        val b = body!!
        val limit = ReportSettings.getRankingLimit(this)
        val entries = result.topEntries(limit)
        if (entries.isEmpty()) {
            addLottieEmptyState("当前条件下暂无收支数据")
            return
        }

        val incColor = BudgetUiKit.okColor(sUi)
        val expColor = BudgetUiKit.errorColor(sUi)

        if (ReportEngine.MODE_BALANCE != mode) {
            val chartCard = sUi.col()
            chartCard.background = sUi.shape(sUi.surface, 16f)
            chartCard.gravity = Gravity.CENTER
            sUi.pad(chartCard, 12, 12, 12, 12)
            val chartColor = if (ReportEngine.MODE_INCOME == mode) incColor else expColor
            val centerLabel = if (ReportEngine.MODE_INCOME == mode) "总收入" else "总支出"
            val ring = ReportChart(this, result.toStatistics(), chartColor, sUi.text, centerLabel)
            chartCard.addView(ring, LinearLayout.LayoutParams(sUi.dp(150f), sUi.dp(150f)))
            b.addView(chartCard)
            sUi.gap(b, 10)
        }

        val barColor = sUi.accent
        val trackColor = BudgetUiKit.trackColor(sUi)

        for (i in entries.indices) {
            val entry = entries[i]
            val segMode = if (entries.size == 1) 3 else if (i == 0) 0 else if (i == entries.size - 1) 2 else 1

            val item = sUi.col()
            item.background = sUi.segmentedShape(sUi.surface, segMode)
            sUi.pad(item, 12, 12, 12, 8)

            val mainRow = sUi.row()
            mainRow.gravity = Gravity.CENTER_VERTICAL
            val iconCircle = BudgetUiKit.makeCircleIcon(
                this, resolveDimensionIcon(entry), BudgetUiKit.resolveIconColor(i), sUi
            )
            val ilp = LinearLayout.LayoutParams(sUi.dp(28f), sUi.dp(28f))
            ilp.rightMargin = sUi.dp(12f)
            mainRow.addView(iconCircle, ilp)

            val contentCol = sUi.col()
            val topRow = sUi.row()
            topRow.gravity = Gravity.CENTER_VERTICAL

            val title = sUi.label(entry.label, 14, sUi.text, true)
            title.isSingleLine = true
            title.ellipsize = TextUtils.TruncateAt.END
            topRow.addView(title)

            val countTv = sUi.label("${entry.count} 笔", 11, sUi.muted, false)
            sUi.pad(countTv, 8, 0, 8, 0)
            topRow.addView(countTv, LinearLayout.LayoutParams(0, -2, 1f))

            val amtText = (if (entry.amount.signum() < 0) "-¥" else "¥") + money(entry.amount.abs())
            val amtColor = when {
                ReportEngine.MODE_BALANCE == mode -> if (entry.amount.signum() >= 0) incColor else expColor
                ReportEngine.MODE_INCOME == mode -> incColor
                else -> sUi.text
            }
            topRow.addView(sUi.label(amtText, 14, amtColor, true))
            contentCol.addView(topRow)

            sUi.gap(contentCol, 6)
            val progressRow = sUi.row()
            progressRow.gravity = Gravity.CENTER_VERTICAL
            val track = sUi.row()
            track.background = sUi.shape(trackColor, 3f)
            val ratio = (entry.percentage / 100f).coerceIn(0f, 1f)
            val fill = View(this)
            fill.background = sUi.shape(barColor, 3f)
            track.addView(fill, LinearLayout.LayoutParams(0, sUi.dp(4f), ratio.coerceAtLeast(0.01f)))
            if (ratio < 1f) {
                track.addView(View(this), LinearLayout.LayoutParams(0, sUi.dp(4f), (1f - ratio).coerceAtLeast(0f)))
            }
            progressRow.addView(track, LinearLayout.LayoutParams(0, sUi.dp(4f), 1f))

            val pctTv = sUi.label(String.format(Locale.CHINA, "%.1f%%", entry.percentage), 12, sUi.muted, false)
            pctTv.gravity = Gravity.END
            pctTv.minWidth = sUi.dp(52f)
            progressRow.addView(pctTv)

            contentCol.addView(progressRow)
            mainRow.addView(contentCol, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(mainRow)

            b.addView(item)
            if (i < entries.size - 1) sUi.gap(b, 2)
        }
    }

    private fun buildDailyBalanceList(result: ReportEngine.ReportResult) {
        val sUi = ui!!
        val b = body!!
        val showZero = ReportSettings.isShowZeroBalanceDays(this)
        val visible = ArrayList<ReportEngine.DailyBalance>()
        for (d in result.dailyBalances) {
            if (showZero || d.count > 0 || d.income.signum() != 0 || d.expense.signum() != 0) {
                visible.add(d)
            }
        }

        if (visible.isEmpty()) {
            addLottieEmptyState("当前周期暂无每日收支记录")
            return
        }

        val incColor = BudgetUiKit.okColor(sUi)
        val expColor = BudgetUiKit.errorColor(sUi)

        for (i in visible.size - 1 downTo 0) {
            val day = visible[i]
            val pos = visible.size - 1 - i
            val segMode = if (visible.size == 1) 3 else if (pos == 0) 0 else if (pos == visible.size - 1) 2 else 1

            val item = sUi.col()
            item.background = sUi.segmentedShape(sUi.surface, segMode)
            sUi.pad(item, 14, 12, 14, 12)

            val topRow = sUi.row()
            topRow.addView(sUi.label(day.dateLabel, 14, sUi.text, true), LinearLayout.LayoutParams(0, -2, 1f))
            val netPrefix = if (day.net.signum() > 0) "+" else if (day.net.signum() < 0) "-" else ""
            val netColor = if (day.net.signum() > 0) incColor else if (day.net.signum() < 0) expColor else sUi.muted
            topRow.addView(sUi.label("差 ${netPrefix}¥${money(day.net.abs())}", 14, netColor, true))
            item.addView(topRow)

            sUi.gap(item, 4)
            val subRow = sUi.row()
            subRow.addView(sUi.label("${day.count} 笔", 12, sUi.muted, false), LinearLayout.LayoutParams(0, -2, 1f))
            val inc = sUi.label("收 ¥${money(day.income)}", 12, incColor, false)
            sUi.pad(inc, 0, 0, 12, 0)
            subRow.addView(inc)
            subRow.addView(sUi.label("支 ¥${money(day.expense)}", 12, expColor, false))
            item.addView(subRow)

            b.addView(item)
            if (i > 0) sUi.gap(b, 2)
        }
    }

    private fun pickCustomRange() {
        val startCal = Calendar.getInstance()
        startCal.timeInMillis = if (customStartMillis > 0) customStartMillis else System.currentTimeMillis()
        val startPicker = DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                val chosenStart = Calendar.getInstance()
                chosenStart.set(year, month, dayOfMonth, 0, 0, 0)
                chosenStart.set(Calendar.MILLISECOND, 0)

                val endCal = Calendar.getInstance()
                endCal.timeInMillis = maxOf(chosenStart.timeInMillis, customEndMillis - 1L)
                val endPicker = DatePickerDialog(
                    this,
                    { _, ey, em, ed ->
                        var chosenEnd = Calendar.getInstance()
                        chosenEnd.set(ey, em, ed, 0, 0, 0)
                        chosenEnd.set(Calendar.MILLISECOND, 0)
                        chosenEnd.add(Calendar.DAY_OF_MONTH, 1)
                        if (chosenEnd.timeInMillis <= chosenStart.timeInMillis) {
                            chosenEnd = chosenStart.clone() as Calendar
                            chosenEnd.add(Calendar.DAY_OF_MONTH, 1)
                        }
                        customStartMillis = chosenStart.timeInMillis
                        customEndMillis = chosenEnd.timeInMillis
                        periodType = ReportEngine.PERIOD_CUSTOM
                        reload()
                    },
                    endCal.get(Calendar.YEAR),
                    endCal.get(Calendar.MONTH),
                    endCal.get(Calendar.DAY_OF_MONTH)
                )
                endPicker.setTitle("选择结束日期")
                endPicker.show()
            },
            startCal.get(Calendar.YEAR),
            startCal.get(Calendar.MONTH),
            startCal.get(Calendar.DAY_OF_MONTH)
        )
        startPicker.setTitle("选择开始日期")
        startPicker.show()
    }

    companion object {
        const val EXTRA_START_MILLIS = "start_millis"
        const val EXTRA_END_MILLIS = "end_millis"
        const val EXTRA_MODE = "mode"
        const val EXTRA_DIMENSION = "dimension"

        private const val TAB_RANKING = 0
        private const val TAB_DAILY_BALANCE = 1

        private val DIM_KEYS = arrayOf(
            ReportEngine.DIM_CATEGORY,
            ReportEngine.DIM_PARENT_CATEGORY,
            ReportEngine.DIM_TAG,
            ReportEngine.DIM_MEMBER,
            ReportEngine.DIM_MERCHANT,
            ReportEngine.DIM_ACCOUNT
        )
        private val DIM_LABELS = arrayOf("小类", "大类", "标签", "角色", "商家", "账户")

        private val PERIOD_KEYS = arrayOf(
            ReportEngine.PERIOD_WEEK,
            ReportEngine.PERIOD_MONTH,
            ReportEngine.PERIOD_YEAR,
            ReportEngine.PERIOD_CUSTOM
        )
        private val PERIOD_LABELS = arrayOf("周", "月", "年", "自定义")

        private val MODE_KEYS = arrayOf(
            ReportEngine.MODE_EXPENSE,
            ReportEngine.MODE_INCOME,
            ReportEngine.MODE_BALANCE
        )
        private val MODE_LABELS = arrayOf("支出", "收入", "结余")

        @JvmStatic
        fun start(context: Context, startMillis: Long, endMillis: Long, mode: String?) {
            val intent = Intent(context, ReportListActivity::class.java)
            intent.putExtra(EXTRA_START_MILLIS, startMillis)
            intent.putExtra(EXTRA_END_MILLIS, endMillis)
            if (!mode.isNullOrEmpty()) {
                intent.putExtra(EXTRA_MODE, mode)
            }
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        private fun formatRange(startMillis: Long, endMillis: Long): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
            val inclusiveEnd = maxOf(startMillis, endMillis - 1L)
            return "${fmt.format(Date(startMillis))} ~ ${fmt.format(Date(inclusiveEnd))}"
        }

        private fun money(n: BigDecimal): String {
            return n.setScale(2, RoundingMode.HALF_UP).toPlainString()
        }
    }
}
