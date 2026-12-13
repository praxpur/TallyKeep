package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.database.SQLException
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Global multi-condition search and filter screen for bills.
 */
class SearchActivity : Activity() {
    companion object {
        private const val PAGE_SIZE = 30
        private const val MAX_HISTORY = 10
        private const val PREF_HISTORY = "search_history"
        private const val KEY_HISTORY = "keywords"

        @JvmStatic
        fun start(context: Context) {
            val intent = Intent(context, SearchActivity::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        private fun containsIgnoreCase(value: String?, needle: String): Boolean =
            !value.isNullOrEmpty() && value.lowercase(Locale.ROOT).contains(needle)

        private fun parseAmountOrNull(text: String?): BigDecimal? {
            if (text == null) return null
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            return try {
                MoneyValues.parse(trimmed, false)
            } catch (_: Exception) {
                null
            }
        }

        private fun formatMoney(value: BigDecimal): String =
            String.format(Locale.CHINA, "%,.2f", value)
    }

    private enum class DatePreset(val label: String) {
        ALL("全部"),
        THIS_MONTH("本月"),
        LAST_MONTH("上月"),
        LAST_3_MONTHS("近3个月"),
        THIS_YEAR("今年"),
        CUSTOM("自定义")
    }

    private enum class DirectionFilter(val label: String, val code: String) {
        ALL("全部", "all"),
        EXPENSES("支出", "expenses"),
        INCOME("收入", "income"),
        TRANSFER("转账", "transfer")
    }

    private class AccountOption(
        val id: String,
        val name: String,
        val group: String?
    ) {
        fun display(): String = if (group.isNullOrEmpty()) name else "$name · $group"
    }

    private lateinit var ui: SettingsUi
    private val mainHandler = Handler(Looper.getMainLooper())
    private val searchDebounce = Runnable { applySearchAndResetPage() }

    private lateinit var searchInput: EditText
    private lateinit var clearKeywordButton: TextView
    private lateinit var filterToggleButton: TextView
    private lateinit var filterPanel: LinearLayout
    private lateinit var historySection: LinearLayout
    private lateinit var historyContainer: LinearLayout
    private lateinit var summaryCard: LinearLayout
    private lateinit var resultsContainer: LinearLayout
    private lateinit var resultsScroll: ScrollView

    private lateinit var customDateRow: TextView
    private lateinit var customStartChip: TextView
    private lateinit var customEndChip: TextView
    private lateinit var minAmountInput: EditText
    private lateinit var maxAmountInput: EditText
    private lateinit var accountSelectValue: TextView
    private lateinit var categorySelectValue: TextView
    private lateinit var duplicateFlagChip: TextView
    private lateinit var refundFlagChip: TextView
    private var quickAllChip: TextView? = null
    private lateinit var quickExpenseChip: TextView
    private lateinit var quickIncomeChip: TextView
    private lateinit var quickTransferChip: TextView
    private lateinit var quickMonthChip: TextView
    private lateinit var quickRefundChip: TextView
    private lateinit var quickDupChip: TextView
    private val datePresetViews = ArrayList<TextView>()
    private val directionViews = ArrayList<TextView>()

    // Filter state
    private var keyword = ""
    private var datePreset = DatePreset.ALL
    private var customStartMillis = 0L
    private var customEndMillis = 0L
    private var directionFilter = DirectionFilter.ALL
    private var minAmount: BigDecimal? = null
    private var maxAmount: BigDecimal? = null
    private val selectedAccountIds = LinkedHashSet<String>()
    private val selectedCategoryIds = LinkedHashSet<String>()
    private var duplicateOnly = false
    private var refundOnly = false
    private var filterExpanded = false

    // Cached lookup & results
    private val accountNames = LinkedHashMap<String, String>()
    private val allAccounts = ArrayList<AccountOption>()
    private var categoryLookup: Map<String, CategoryStore.Category> = LinkedHashMap()
    private var allCategories: List<CategoryStore.Category> = ArrayList()
    private val matchedBills = ArrayList<JSONObject>()
    private var totalIncome = BigDecimal.ZERO
    private var totalExpense = BigDecimal.ZERO
    private var currentOffset = 0
    private var suppressTextWatcher = false

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        ui = SettingsUi.create(this)
        val root = ui.applyWindow()
        setContentView(root)

        initCustomDateDefaults()
        buildUi(root)
        loadMetadata()
        renderFilterState()
        renderHistory()
        refreshResults()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (::ui.isInitialized) {
            loadMetadata()
            renderFilterState()
            refreshResults()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(searchDebounce)
        super.onDestroy()
    }

    private fun initCustomDateDefaults() {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 23)
        cal.set(Calendar.MINUTE, 59)
        cal.set(Calendar.SECOND, 59)
        cal.set(Calendar.MILLISECOND, 999)
        customEndMillis = cal.timeInMillis

        cal.set(Calendar.DAY_OF_MONTH, 1)
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        customStartMillis = cal.timeInMillis
    }

    private fun buildUi(root: LinearLayout) {
        val topBar = ui.row()
        topBar.minimumHeight = ui.dp(56f)
        topBar.gravity = Gravity.CENTER_VERTICAL
        ui.pad(topBar, 4, 6, 12, 6)

        val back = ImageButton(this)
        back.setImageResource(R.drawable.setting_ref_ic_action_back)
        back.imageTintList = ColorStateList.valueOf(ui.text)
        back.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        back.scaleType = ImageView.ScaleType.CENTER
        back.contentDescription = "返回"
        back.setOnClickListener { finish() }
        topBar.addView(back, LinearLayout.LayoutParams(ui.dp(48f), ui.dp(48f)))

        val searchBox = ui.row()
        searchBox.gravity = Gravity.CENTER_VERTICAL
        searchBox.background = ui.shape(BudgetUiKit.surfaceHighColor(ui), 24f)
        ui.pad(searchBox, 12, 2, 10, 2)

        val searchIcon = ImageView(this)
        searchIcon.setImageResource(R.drawable.reference_ic_action_search)
        searchIcon.imageTintList = ColorStateList.valueOf(ui.muted)
        val iconLp = LinearLayout.LayoutParams(ui.dp(18f), ui.dp(18f))
        iconLp.rightMargin = ui.dp(8f)
        searchBox.addView(searchIcon, iconLp)

        searchInput = EditText(this)
        searchInput.background = null
        searchInput.hint = "搜索商户、商品、备注、金额、分类、账户..."
        searchInput.setHintTextColor(ui.muted)
        searchInput.setTextColor(ui.text)
        searchInput.textSize = 14f
        searchInput.setSingleLine(true)
        searchInput.imeOptions = EditorInfo.IME_ACTION_SEARCH
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                mainHandler.removeCallbacks(searchDebounce)
                keyword = searchInput.text.toString().trim()
                saveSearchHistory(keyword)
                hideKeyboard()
                applySearchAndResetPage()
                true
            } else {
                false
            }
        }
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                if (suppressTextWatcher) return
                keyword = s.toString().trim()
                clearKeywordButton.visibility = if (keyword.isEmpty()) View.GONE else View.VISIBLE
                mainHandler.removeCallbacks(searchDebounce)
                mainHandler.postDelayed(searchDebounce, 180)
            }
        })
        searchBox.addView(searchInput, LinearLayout.LayoutParams(0, ui.dp(40f), 1f))

        clearKeywordButton = ui.label("✕", 15, ui.muted, true)
        clearKeywordButton.gravity = Gravity.CENTER
        clearKeywordButton.visibility = View.GONE
        ui.pad(clearKeywordButton, 8, 6, 6, 6)
        clearKeywordButton.setOnClickListener {
            suppressTextWatcher = true
            searchInput.setText("")
            suppressTextWatcher = false
            keyword = ""
            clearKeywordButton.visibility = View.GONE
            applySearchAndResetPage()
        }
        searchBox.addView(clearKeywordButton)

        val boxLp = LinearLayout.LayoutParams(0, -2, 1f)
        boxLp.rightMargin = ui.dp(8f)
        topBar.addView(searchBox, boxLp)

        filterToggleButton = ui.label("筛选", 13, ui.text, true)
        filterToggleButton.gravity = Gravity.CENTER
        ui.pad(filterToggleButton, 12, 0, 12, 0)
        filterToggleButton.background = ui.shape(BudgetUiKit.surfaceHighColor(ui), 16f)
        filterToggleButton.setOnClickListener {
            filterExpanded = !filterExpanded
            filterPanel.visibility = if (filterExpanded) View.VISIBLE else View.GONE
            updateFilterToggleText()
        }
        topBar.addView(filterToggleButton, LinearLayout.LayoutParams(-2, ui.dp(32f)))

        root.addView(topBar)
        root.addView(buildQuickFilterBar())

        resultsScroll = ScrollView(this)
        val scrollContent = ui.col()
        ui.pad(scrollContent, 12, 4, 12, 24)
        resultsScroll.addView(scrollContent)
        root.addView(resultsScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        filterPanel = buildFilterPanel()
        filterPanel.visibility = View.GONE
        scrollContent.addView(filterPanel)

        historySection = ui.col()
        val historyHeader = ui.row()
        ui.pad(historyHeader, 4, 6, 4, 4)
        historyHeader.addView(ui.label("最近搜索", 12, ui.muted, true), LinearLayout.LayoutParams(0, -2, 1f))
        val clearHistory = ui.label("清空", 12, ui.accent, false)
        ui.pad(clearHistory, 8, 4, 4, 4)
        clearHistory.setOnClickListener {
            getSharedPreferences(PREF_HISTORY, MODE_PRIVATE).edit().remove(KEY_HISTORY).apply()
            renderHistory()
        }
        historyHeader.addView(clearHistory)
        historySection.addView(historyHeader)

        val historyScroll = HorizontalScrollView(this)
        historyScroll.isHorizontalScrollBarEnabled = false
        historyContainer = ui.row()
        historyScroll.addView(historyContainer)
        historySection.addView(historyScroll)
        ui.gap(historySection, 8)
        scrollContent.addView(historySection)

        summaryCard = ui.col()
        summaryCard.background = ui.shape(ui.surface, 16f)
        ui.pad(summaryCard, 16, 12, 16, 12)
        scrollContent.addView(summaryCard)
        ui.gap(scrollContent, 10)

        resultsContainer = ui.col()
        scrollContent.addView(resultsContainer)
    }

    private fun buildFilterPanel(): LinearLayout {
        val panel = ui.col()
        panel.background = ui.shape(ui.surface, 16f)
        ui.pad(panel, 14, 12, 14, 14)
        val panelLp = LinearLayout.LayoutParams(-1, -2)
        panelLp.bottomMargin = ui.dp(10f)
        panel.layoutParams = panelLp

        panel.addView(ui.label("日期范围", 12, ui.muted, true))
        ui.gap(panel, 6)
        val dateScroll = HorizontalScrollView(this)
        dateScroll.isHorizontalScrollBarEnabled = false
        val dateRow = ui.row()
        datePresetViews.clear()
        for (preset in DatePreset.values()) {
            val chip = makeChip(preset.label) {
                datePreset = preset
                renderFilterState()
                applySearchAndResetPage()
            }
            datePresetViews.add(chip)
            dateRow.addView(chip)
        }
        dateScroll.addView(dateRow)
        panel.addView(dateScroll)

        customDateRow = ui.label("", 12, ui.muted, false)
        val customRowLayout = ui.row()
        ui.pad(customRowLayout, 0, 8, 0, 0)
        customStartChip = makeChip("开始日期") { pickDate(true) }
        val dash = ui.label("至", 12, ui.muted, false)
        ui.pad(dash, 4, 0, 8, 0)
        customEndChip = makeChip("结束日期") { pickDate(false) }
        customRowLayout.addView(customStartChip)
        customRowLayout.addView(dash)
        customRowLayout.addView(customEndChip)
        customRowLayout.visibility = View.GONE
        customDateRow.tag = customRowLayout
        panel.addView(customRowLayout)

        ui.gap(panel, 12)

        panel.addView(ui.label("收支方向", 12, ui.muted, true))
        ui.gap(panel, 6)
        val dirRow = ui.row()
        directionViews.clear()
        for (dir in DirectionFilter.values()) {
            val chip = makeChip(dir.label) {
                directionFilter = dir
                renderFilterState()
                applySearchAndResetPage()
            }
            directionViews.add(chip)
            dirRow.addView(chip)
        }
        panel.addView(dirRow)

        ui.gap(panel, 12)

        panel.addView(ui.label("金额范围（元）", 12, ui.muted, true))
        ui.gap(panel, 6)
        val amountRow = ui.row()
        minAmountInput = makeAmountField("最低金额")
        val amountDash = ui.label("—", 13, ui.muted, false)
        ui.pad(amountDash, 8, 0, 8, 0)
        maxAmountInput = makeAmountField("最高金额")
        amountRow.addView(minAmountInput, LinearLayout.LayoutParams(0, ui.dp(38f), 1f))
        amountRow.addView(amountDash)
        amountRow.addView(maxAmountInput, LinearLayout.LayoutParams(0, ui.dp(38f), 1f))
        panel.addView(amountRow)

        val amountWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                if (suppressTextWatcher) return
                minAmount = parseAmountOrNull(minAmountInput.text.toString())
                maxAmount = parseAmountOrNull(maxAmountInput.text.toString())
                updateFilterToggleText()
                mainHandler.removeCallbacks(searchDebounce)
                mainHandler.postDelayed(searchDebounce, 220)
            }
        }
        minAmountInput.addTextChangedListener(amountWatcher)
        maxAmountInput.addTextChangedListener(amountWatcher)

        ui.gap(panel, 12)

        val accountRow = ui.row()
        ui.pad(accountRow, 0, 6, 0, 6)
        accountRow.addView(ui.label("账户筛选", 13, ui.text, false), LinearLayout.LayoutParams(0, -2, 1f))
        accountSelectValue = ui.label("全部 ›", 13, ui.accent, true)
        accountRow.addView(accountSelectValue)
        accountRow.setOnClickListener { showAccountPicker() }
        panel.addView(accountRow)

        val categoryRow = ui.row()
        ui.pad(categoryRow, 0, 6, 0, 6)
        categoryRow.addView(ui.label("分类筛选", 13, ui.text, false), LinearLayout.LayoutParams(0, -2, 1f))
        categorySelectValue = ui.label("全部 ›", 13, ui.accent, true)
        categoryRow.addView(categorySelectValue)
        categoryRow.setOnClickListener { showCategoryPicker() }
        panel.addView(categoryRow)

        ui.gap(panel, 8)

        panel.addView(ui.label("特殊标记", 12, ui.muted, true))
        ui.gap(panel, 6)
        val flagsRow = ui.row()
        duplicateFlagChip = makeChip("仅疑似重复") {
            duplicateOnly = !duplicateOnly
            renderFilterState()
            applySearchAndResetPage()
        }
        refundFlagChip = makeChip("仅退款记录") {
            refundOnly = !refundOnly
            renderFilterState()
            applySearchAndResetPage()
        }
        flagsRow.addView(duplicateFlagChip)
        flagsRow.addView(refundFlagChip)
        panel.addView(flagsRow)

        ui.gap(panel, 12)

        val actionRow = ui.row()
        actionRow.gravity = Gravity.END
        val resetBtn = ui.label("重置筛选", 13, ui.muted, true)
        ui.pad(resetBtn, 12, 8, 12, 8)
        resetBtn.setOnClickListener { resetFilters() }
        val collapseBtn = ui.label("收起", 13, ui.accent, true)
        ui.pad(collapseBtn, 14, 8, 6, 8)
        collapseBtn.setOnClickListener {
            filterExpanded = false
            filterPanel.visibility = View.GONE
            updateFilterToggleText()
        }
        actionRow.addView(resetBtn)
        actionRow.addView(collapseBtn)
        panel.addView(actionRow)

        return panel
    }

    private fun buildQuickFilterBar(): View {
        val scroll = HorizontalScrollView(this)
        scroll.isHorizontalScrollBarEnabled = false
        val row = ui.row()
        ui.pad(row, 12, 2, 12, 8)

        val allChip = makeChip("全部") {
            directionFilter = DirectionFilter.ALL
            datePreset = DatePreset.ALL
            refundOnly = false
            duplicateOnly = false
            renderFilterState()
            applySearchAndResetPage()
        }
        quickAllChip = allChip
        quickExpenseChip = makeChip("支出") {
            directionFilter = if (directionFilter == DirectionFilter.EXPENSES) DirectionFilter.ALL else DirectionFilter.EXPENSES
            renderFilterState()
            applySearchAndResetPage()
        }
        quickIncomeChip = makeChip("收入") {
            directionFilter = if (directionFilter == DirectionFilter.INCOME) DirectionFilter.ALL else DirectionFilter.INCOME
            renderFilterState()
            applySearchAndResetPage()
        }
        quickTransferChip = makeChip("转账") {
            directionFilter = if (directionFilter == DirectionFilter.TRANSFER) DirectionFilter.ALL else DirectionFilter.TRANSFER
            renderFilterState()
            applySearchAndResetPage()
        }
        quickMonthChip = makeChip("本月") {
            datePreset = if (datePreset == DatePreset.THIS_MONTH) DatePreset.ALL else DatePreset.THIS_MONTH
            renderFilterState()
            applySearchAndResetPage()
        }
        quickRefundChip = makeChip("仅退款") {
            refundOnly = !refundOnly
            renderFilterState()
            applySearchAndResetPage()
        }
        quickDupChip = makeChip("仅重复") {
            duplicateOnly = !duplicateOnly
            renderFilterState()
            applySearchAndResetPage()
        }

        row.addView(allChip)
        row.addView(quickExpenseChip)
        row.addView(quickIncomeChip)
        row.addView(quickTransferChip)
        row.addView(quickMonthChip)
        row.addView(quickRefundChip)
        row.addView(quickDupChip)
        scroll.addView(row)
        return scroll
    }

    private fun makeAmountField(hint: String): EditText {
        val edt = EditText(this)
        edt.hint = hint
        BudgetUiKit.styleEditText(edt, ui)
        edt.textSize = 13f
        edt.setSingleLine(true)
        edt.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        edt.background = ui.shape(BudgetUiKit.surfaceHighColor(ui), 10f)
        ui.pad(edt, 10, 6, 10, 6)
        return edt
    }

    private fun makeChip(text: String, listener: View.OnClickListener): TextView {
        val chip = ui.label(text, 13, ui.text, false)
        chip.gravity = Gravity.CENTER
        ui.pad(chip, 14, 0, 14, 0)
        val lp = LinearLayout.LayoutParams(-2, ui.dp(32f))
        lp.rightMargin = ui.dp(8f)
        chip.layoutParams = lp
        chip.setOnClickListener(listener)
        return chip
    }

    private fun styleChip(chip: TextView, selected: Boolean) {
        val bg = ui.shape(if (selected) ui.accentSoft else ui.surface, 8f)
        if (!selected) {
            bg.setStroke(ui.dp(1f), BudgetUiKit.outlineVariantColor(ui))
        }
        chip.background = bg
        chip.setTextColor(if (selected) ui.accent else ui.text)
        chip.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun loadMetadata() {
        accountNames.clear()
        allAccounts.clear()
        val ledger = Ledger(this)
        try {
            val db = ledger.readableDatabase
            categoryLookup = CategoryStore.byId(db)
            allCategories = CategoryStore.list(db, "all")
            db.rawQuery("SELECT id, name, account_group FROM asset_accounts ORDER BY sort_order, rowid", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1)
                    val group = c.getString(2)
                    accountNames[id] = name
                    allAccounts.add(AccountOption(id, name, group))
                }
            }
        } catch (_: Exception) {
        } finally {
            ledger.close()
        }
    }

    private fun renderFilterState() {
        val presets = DatePreset.values()
        for (i in datePresetViews.indices) {
            styleChip(datePresetViews[i], presets[i] == datePreset)
        }
        val customRowLayout = customDateRow.tag as? View
        customRowLayout?.visibility = if (datePreset == DatePreset.CUSTOM) View.VISIBLE else View.GONE
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
        customStartChip.text = dayFmt.format(Date(customStartMillis))
        customEndChip.text = dayFmt.format(Date(customEndMillis))
        styleChip(customStartChip, true)
        styleChip(customEndChip, true)

        val dirs = DirectionFilter.values()
        for (i in directionViews.indices) {
            styleChip(directionViews[i], dirs[i] == directionFilter)
        }

        accountSelectValue.text = when {
            selectedAccountIds.isEmpty() -> "全部 ›"
            selectedAccountIds.size == 1 -> {
                val id = selectedAccountIds.iterator().next()
                val name = accountNames[id]
                "${name ?: "1 个账户"} ›"
            }
            else -> "已选 ${selectedAccountIds.size} 个 ›"
        }

        categorySelectValue.text = when {
            selectedCategoryIds.isEmpty() -> "全部 ›"
            selectedCategoryIds.size == 1 -> {
                val id = selectedCategoryIds.iterator().next()
                "${CategoryStore.displayName(categoryLookup, id)} ›"
            }
            else -> "已选 ${selectedCategoryIds.size} 个 ›"
        }

        styleChip(duplicateFlagChip, duplicateOnly)
        styleChip(refundFlagChip, refundOnly)
        quickAllChip?.let { allChip ->
            val allDefault = directionFilter == DirectionFilter.ALL &&
                datePreset == DatePreset.ALL &&
                !refundOnly &&
                !duplicateOnly
            styleChip(allChip, allDefault)
            styleChip(quickExpenseChip, directionFilter == DirectionFilter.EXPENSES)
            styleChip(quickIncomeChip, directionFilter == DirectionFilter.INCOME)
            styleChip(quickTransferChip, directionFilter == DirectionFilter.TRANSFER)
            styleChip(quickMonthChip, datePreset == DatePreset.THIS_MONTH)
            styleChip(quickRefundChip, refundOnly)
            styleChip(quickDupChip, duplicateOnly)
        }
        updateFilterToggleText()
    }

    private fun activeFilterCount(): Int {
        var count = 0
        if (datePreset != DatePreset.ALL) count++
        if (directionFilter != DirectionFilter.ALL) count++
        if (minAmount != null || maxAmount != null) count++
        if (selectedAccountIds.isNotEmpty()) count++
        if (selectedCategoryIds.isNotEmpty()) count++
        if (duplicateOnly) count++
        if (refundOnly) count++
        return count
    }

    private fun updateFilterToggleText() {
        val count = activeFilterCount()
        filterToggleButton.text = if (count > 0) "筛选($count)" else "筛选"
        val active = filterExpanded || count > 0
        filterToggleButton.background = ui.shape(
            if (active) ui.accentSoft else BudgetUiKit.surfaceHighColor(ui),
            16f
        )
        filterToggleButton.setTextColor(if (active) ui.accent else ui.text)
    }

    private fun pickDate(isStart: Boolean) {
        val cal = Calendar.getInstance()
        cal.timeInMillis = if (isStart) customStartMillis else customEndMillis
        DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                val chosen = Calendar.getInstance()
                chosen.set(
                    year, month, dayOfMonth,
                    if (isStart) 0 else 23,
                    if (isStart) 0 else 59,
                    if (isStart) 0 else 59
                )
                chosen.set(Calendar.MILLISECOND, if (isStart) 0 else 999)
                if (isStart) {
                    customStartMillis = chosen.timeInMillis
                    if (customStartMillis > customEndMillis) {
                        val end = chosen.clone() as Calendar
                        end.set(Calendar.HOUR_OF_DAY, 23)
                        end.set(Calendar.MINUTE, 59)
                        end.set(Calendar.SECOND, 59)
                        end.set(Calendar.MILLISECOND, 999)
                        customEndMillis = end.timeInMillis
                    }
                } else {
                    customEndMillis = chosen.timeInMillis
                    if (customEndMillis < customStartMillis) {
                        val start = chosen.clone() as Calendar
                        start.set(Calendar.HOUR_OF_DAY, 0)
                        start.set(Calendar.MINUTE, 0)
                        start.set(Calendar.SECOND, 0)
                        start.set(Calendar.MILLISECOND, 0)
                        customStartMillis = start.timeInMillis
                    }
                }
                renderFilterState()
                applySearchAndResetPage()
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun showAccountPicker() {
        if (allAccounts.isEmpty()) {
            ui.notice("暂无可选账户，请先在资产页面添加账户。")
            return
        }
        val labels = Array(allAccounts.size) { i -> allAccounts[i].display() }
        val checked = BooleanArray(allAccounts.size) { i -> selectedAccountIds.contains(allAccounts[i].id) }
        MaterialAlertDialogBuilder(this)
            .setTitle("选择账户（可多选）")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setNeutralButton("清空") { _, _ ->
                selectedAccountIds.clear()
                renderFilterState()
                applySearchAndResetPage()
            }
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                selectedAccountIds.clear()
                for (i in allAccounts.indices) {
                    if (checked[i]) selectedAccountIds.add(allAccounts[i].id)
                }
                renderFilterState()
                applySearchAndResetPage()
            }
            .show()
    }

    private fun showCategoryPicker() {
        val options = ArrayList<CategoryStore.Category>()
        for (c in allCategories) {
            if (directionFilter == DirectionFilter.ALL ||
                directionFilter == DirectionFilter.TRANSFER ||
                c.matchesDirection(directionFilter.code)
            ) {
                options.add(c)
            }
        }
        if (options.isEmpty()) {
            options.addAll(allCategories)
        }
        val labels = Array(options.size) { i -> options[i].name }
        val checked = BooleanArray(options.size) { i -> selectedCategoryIds.contains(options[i].id) }
        MaterialAlertDialogBuilder(this)
            .setTitle("选择分类（可多选）")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setNeutralButton("清空") { _, _ ->
                selectedCategoryIds.clear()
                renderFilterState()
                applySearchAndResetPage()
            }
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                selectedCategoryIds.clear()
                for (i in options.indices) {
                    if (checked[i]) selectedCategoryIds.add(options[i].id)
                }
                renderFilterState()
                applySearchAndResetPage()
            }
            .show()
    }

    private fun resetFilters() {
        datePreset = DatePreset.ALL
        directionFilter = DirectionFilter.ALL
        minAmount = null
        maxAmount = null
        suppressTextWatcher = true
        minAmountInput.setText("")
        maxAmountInput.setText("")
        suppressTextWatcher = false
        selectedAccountIds.clear()
        selectedCategoryIds.clear()
        duplicateOnly = false
        refundOnly = false
        renderFilterState()
        applySearchAndResetPage()
    }

    private fun applySearchAndResetPage() {
        currentOffset = 0
        refreshResults()
    }

    private fun resolveDateBounds(): LongArray? {
        if (datePreset == DatePreset.ALL) return null
        if (datePreset == DatePreset.CUSTOM) {
            return longArrayOf(customStartMillis, customEndMillis + 1L)
        }
        val start = Calendar.getInstance()
        start.set(Calendar.HOUR_OF_DAY, 0)
        start.set(Calendar.MINUTE, 0)
        start.set(Calendar.SECOND, 0)
        start.set(Calendar.MILLISECOND, 0)
        val end = start.clone() as Calendar

        when (datePreset) {
            DatePreset.THIS_MONTH -> {
                start.set(Calendar.DAY_OF_MONTH, 1)
                end.set(Calendar.DAY_OF_MONTH, 1)
                end.add(Calendar.MONTH, 1)
            }
            DatePreset.LAST_MONTH -> {
                start.set(Calendar.DAY_OF_MONTH, 1)
                start.add(Calendar.MONTH, -1)
                end.set(Calendar.DAY_OF_MONTH, 1)
            }
            DatePreset.LAST_3_MONTHS -> {
                start.set(Calendar.DAY_OF_MONTH, 1)
                start.add(Calendar.MONTH, -2)
                end.set(Calendar.DAY_OF_MONTH, 1)
                end.add(Calendar.MONTH, 1)
            }
            DatePreset.THIS_YEAR -> {
                start.set(Calendar.MONTH, Calendar.JANUARY)
                start.set(Calendar.DAY_OF_MONTH, 1)
                end.set(Calendar.MONTH, Calendar.JANUARY)
                end.set(Calendar.DAY_OF_MONTH, 1)
                end.add(Calendar.YEAR, 1)
            }
            else -> return null
        }
        return longArrayOf(start.timeInMillis, end.timeInMillis)
    }

    private fun refreshResults() {
        matchedBills.clear()
        totalIncome = BigDecimal.ZERO
        totalExpense = BigDecimal.ZERO

        val bounds = resolveDateBounds()
        val needle = keyword.lowercase(Locale.ROOT)

        val ledger = Ledger(this)
        try {
            val db = ledger.readableDatabase
            val sql = if (bounds == null) {
                "SELECT raw FROM bills ORDER BY transaction_time DESC, id"
            } else {
                "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time DESC, id"
            }
            val args = if (bounds == null) null else arrayOf(bounds[0].toString(), bounds[1].toString())

            db.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    try {
                        val bill = JSONObject(c.getString(0))
                        if (!matchesFilters(bill, needle)) continue
                        matchedBills.add(bill)
                        val billCurrency = bill.optString("currency", "").trim()
                        val rawInc = BillAccounting.income(bill)
                        val rawExp = BillAccounting.expense(bill)
                        totalIncome = totalIncome.add(
                            if (rawInc.signum() != 0) (CurrencyStore.convertToBase(this, db, rawInc, billCurrency) ?: rawInc) else rawInc
                        )
                        totalExpense = totalExpense.add(
                            if (rawExp.signum() != 0) (CurrencyStore.convertToBase(this, db, rawExp, billCurrency) ?: rawExp) else rawExp
                        )
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            ledger.close()
        }

        if (currentOffset >= matchedBills.size && currentOffset > 0) {
            currentOffset = max(0, ((matchedBills.size - 1) / PAGE_SIZE) * PAGE_SIZE)
        }

        renderSummary()
        renderResultsList()
    }

    private fun matchesFilters(bill: JSONObject, needle: String): Boolean {
        if (directionFilter != DirectionFilter.ALL) {
            val dir = try {
                BillAccounting.direction(bill)
            } catch (_: Exception) {
                bill.optString("transactionType")
            }
            if (directionFilter.code != dir) return false
        }

        if (duplicateOnly && !bill.optBoolean("isDuplicate")) return false
        if (refundOnly && !BillAccounting.refund(bill)) return false

        val minAmt = minAmount
        val maxAmt = maxAmount
        if (minAmt != null || maxAmt != null) {
            val rawAmt = parseAmountOrNull(bill.optString("amount")) ?: return false
            if (minAmt != null && rawAmt < minAmt) return false
            if (maxAmt != null && rawAmt > maxAmt) return false
        }

        if (selectedAccountIds.isNotEmpty()) {
            val accId = bill.optString("accountId", "").trim()
            val fromId = bill.optString("fromAccountId", "").trim()
            val toId = bill.optString("toAccountId", "").trim()
            if (!selectedAccountIds.contains(accId) &&
                !selectedAccountIds.contains(fromId) &&
                !selectedAccountIds.contains(toId)
            ) {
                return false
            }
        }

        if (selectedCategoryIds.isNotEmpty()) {
            val catCode = bill.optString("category", "").trim()
            if (!selectedCategoryIds.contains(catCode)) {
                val catName = CategoryStore.displayName(categoryLookup, catCode)
                var matchedByName = false
                for (selectedId in selectedCategoryIds) {
                    if (catName == CategoryStore.displayName(categoryLookup, selectedId)) {
                        matchedByName = true
                        break
                    }
                }
                if (!matchedByName) return false
            }
        }

        if (needle.isNotEmpty()) {
            if (containsIgnoreCase(bill.optString("merchant_name"), needle)) return true
            if (containsIgnoreCase(bill.optString("product_name"), needle)) return true
            if (containsIgnoreCase(bill.optString("remarks"), needle)) return true
            if (containsIgnoreCase(bill.optString("location"), needle)) return true
            if (containsIgnoreCase(bill.optString("orderNumber"), needle)) return true
            if (containsIgnoreCase(bill.optString("order_number"), needle)) return true
            if (containsIgnoreCase(bill.optString("amount"), needle)) return true
            if (containsIgnoreCase(bill.optString("paymentSource"), needle)) return true
            if (containsIgnoreCase(bill.optString("paymentMethod"), needle)) return true

            val catCode = bill.optString("category", "")
            if (containsIgnoreCase(catCode, needle)) return true
            if (containsIgnoreCase(CategoryStore.displayName(categoryLookup, catCode), needle)) return true

            val accId = bill.optString("accountId", "")
            if (accId.isNotEmpty() && containsIgnoreCase(accountNames[accId], needle)) return true
            val fromId = bill.optString("fromAccountId", "")
            if (fromId.isNotEmpty() && containsIgnoreCase(accountNames[fromId], needle)) return true
            val toId = bill.optString("toAccountId", "")
            if (toId.isNotEmpty() && containsIgnoreCase(accountNames[toId], needle)) return true

            return false
        }

        return true
    }

    private fun renderSummary() {
        summaryCard.removeAllViews()

        val incColor = BudgetUiKit.okColor(ui)
        val expColor = BudgetUiKit.errorColor(ui)

        val top = ui.row()
        top.addView(
            ui.label("共匹配 ${matchedBills.size} 笔账单", 14, ui.text, true),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        val net = totalIncome.subtract(totalExpense)
        val netSign = when {
            net.signum() > 0 -> "+"
            net.signum() < 0 -> "−"
            else -> ""
        }
        val netColor = when {
            net.signum() > 0 -> incColor
            net.signum() < 0 -> expColor
            else -> ui.accent
        }
        val baseSym = CurrencyStore.symbol(CurrencyStore.getBaseCurrency(this))
        top.addView(ui.label("净收支 ${netSign}${baseSym}${formatMoney(net.abs())}", 13, netColor, true))
        summaryCard.addView(top)

        ui.gap(summaryCard, 8)

        val totals = ui.row()
        totals.addView(
            ui.label("收入 +${baseSym}${formatMoney(totalIncome)}", 13, incColor, false),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        totals.addView(ui.label("支出 −${baseSym}${formatMoney(totalExpense)}", 13, expColor, false))
        summaryCard.addView(totals)
    }

    private fun renderResultsList() {
        resultsContainer.removeAllViews()

        if (matchedBills.isEmpty()) {
            val emptyBox = ui.col()
            emptyBox.gravity = Gravity.CENTER_HORIZONTAL
            ui.pad(emptyBox, 16, 48, 16, 36)
            val lottie = LottieAnimationView(this)
            lottie.setAnimation("reference_puzzle.json")
            lottie.repeatCount = LottieDrawable.INFINITE
            lottie.playAnimation()
            emptyBox.addView(lottie, LinearLayout.LayoutParams(ui.dp(140f), ui.dp(140f)))
            ui.gap(emptyBox, 12)
            emptyBox.addView(ui.label("没有找到符合条件的账单", 15, ui.text, true))
            ui.gap(emptyBox, 6)
            emptyBox.addView(ui.label("试试调整关键词或放宽筛选条件", 13, BudgetUiKit.outlineColor(ui), false))
            resultsContainer.addView(emptyBox)
            return
        }

        val total = matchedBills.size
        val endIndex = min(total, currentOffset + PAGE_SIZE)
        val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

        for (i in currentOffset until endIndex) {
            val bill = matchedBills[i]
            val mode = when {
                endIndex - currentOffset == 1 -> 3
                i == currentOffset -> 0
                i == endIndex - 1 -> 2
                else -> 1
            }

            resultsContainer.addView(buildBillRow(bill, timeFmt, mode))
            if (i < endIndex - 1) {
                ui.gap(resultsContainer, 2)
            }
        }

        if (total > PAGE_SIZE) {
            ui.gap(resultsContainer, 12)
            val totalPages = (total + PAGE_SIZE - 1) / PAGE_SIZE
            val currentPage = (currentOffset / PAGE_SIZE) + 1

            val paging = ui.row()
            paging.gravity = Gravity.CENTER

            val prev = makeChip("上一页") {
                currentOffset = max(0, currentOffset - PAGE_SIZE)
                renderResultsList()
                resultsScroll.scrollTo(0, 0)
            }
            prev.isEnabled = currentOffset > 0
            prev.alpha = if (currentOffset > 0) 1f else 0.4f
            styleChip(prev, currentOffset > 0)

            val pageInfo = ui.label("第 $currentPage / $totalPages 页", 12, ui.muted, false)
            ui.pad(pageInfo, 8, 0, 14, 0)

            val next = makeChip("下一页") {
                currentOffset += PAGE_SIZE
                renderResultsList()
                resultsScroll.scrollTo(0, 0)
            }
            val hasNext = endIndex < total
            next.isEnabled = hasNext
            next.alpha = if (hasNext) 1f else 0.4f
            styleChip(next, hasNext)

            paging.addView(prev)
            paging.addView(pageInfo)
            paging.addView(next)
            resultsContainer.addView(paging)
        }
    }

    private fun buildBillRow(bill: JSONObject, timeFmt: SimpleDateFormat, mode: Int): View {
        val row = ui.row()
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = ui.segmentedShape(ui.surface, mode)
        ui.pad(row, 14, 12, 14, 12)

        val txType = bill.optString("transactionType")
        val catCode = bill.optString("category")
        val catName = CategoryStore.displayName(categoryLookup, catCode)
        var title = bill.optString("merchant_name").trim()
        if (title.isEmpty()) title = bill.optString("product_name").trim()
        if (title.isEmpty()) title = catName
        if (BillAccounting.refund(bill)) title = "退款 · $title"

        val iconRes = if ("transfer" == txType) {
            R.drawable.category_ref_ic_type_transfer
        } else {
            CategoryStore.iconResource(categoryLookup, catCode, "income" == txType)
        }
        val iconSeed = abs((catName + txType).hashCode())
        val iconCircle = BudgetUiKit.makeCircleIcon(this, iconRes, BudgetUiKit.resolveIconColor(iconSeed), ui)
        val iconLp = LinearLayout.LayoutParams(ui.dp(30f), ui.dp(30f))
        iconLp.rightMargin = ui.dp(12f)
        row.addView(iconCircle, iconLp)

        val timeStr = timeFmt.format(Date(bill.optLong("transactionTime")))
        val accountLabel = resolveAccountLabel(bill)
        val sub = StringBuilder(timeStr).append(" · ").append(catName)
        if (accountLabel.isNotEmpty()) sub.append(" · ").append(accountLabel)
        if (bill.optBoolean("isDuplicate")) sub.append(" · 疑似重复")

        val remarks = bill.optString("remarks").trim()
        if (remarks.isNotEmpty()) sub.append("\n").append(remarks)

        val left = ui.col()
        val titleTv = ui.label(title, 15, ui.text, true)
        titleTv.isSingleLine = true
        titleTv.ellipsize = TextUtils.TruncateAt.END
        left.addView(titleTv)
        val subView = ui.label(sub.toString(), 12, ui.muted, false)
        ui.pad(subView, 0, 3, 0, 0)
        left.addView(subView)
        row.addView(left, LinearLayout.LayoutParams(0, -2, 1f))

        val prefix = if ("transfer" == txType) "↔" else if ("income" == txType) "+" else "−"
        val amtColor = when (txType) {
            "income" -> BudgetUiKit.okColor(ui)
            "transfer" -> ui.muted
            else -> BudgetUiKit.errorColor(ui)
        }
        val amtView = ui.label("${prefix}¥${bill.optString("amount")}", 15, amtColor, true)
        ui.pad(amtView, 10, 0, 0, 0)
        row.addView(amtView)

        row.setOnClickListener { onBillClicked(bill) }
        return row
    }

    private fun resolveAccountLabel(bill: JSONObject): String {
        val txType = bill.optString("transactionType")
        if ("transfer" == txType) {
            val from = accountNames[bill.optString("fromAccountId")]
            val to = accountNames[bill.optString("toAccountId")]
            if (from != null && to != null) return "$from → $to"
        } else {
            val acc = accountNames[bill.optString("accountId")]
            if (!acc.isNullOrEmpty()) return acc
        }
        return bill.optString("paymentSource", "").trim()
    }

    private fun onBillClicked(bill: JSONObject) {
        BillDetailSheet.show(this, bill, { confirmBillDeletion(bill) }, { refreshResults() })
    }

    private fun confirmBillDeletion(bill: JSONObject) {
        val id = bill.optString("billId")
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
            .format(Date(bill.optLong("transactionTime")))
        MaterialAlertDialogBuilder(this)
            .setTitle("删除这笔账单？")
            .setMessage(
                "$dateStr · ¥${bill.optString("amount")}\n" +
                    "删除后可在设置中的账单回收站恢复。${AccountPosting.removalMessage(bill)}"
            )
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                try {
                    val deleted = BillRecycleBin.moveToTrash(this, id, bill)
                    refreshResults()
                    if (deleted) {
                        Toast.makeText(this, "账单已删除", Toast.LENGTH_SHORT).show()
                    } else {
                        ui.notice("账单不存在，或有关联退款及账单；请先处理退款或解除关联。")
                    }
                } catch (_: SQLException) {
                    ui.notice("删除失败，请重试。")
                }
            }
            .show()
    }

    private fun saveSearchHistory(query: String?) {
        if (query.isNullOrEmpty()) return
        val prefs = getSharedPreferences(PREF_HISTORY, MODE_PRIVATE)
        val list = loadHistoryList(prefs)
        list.remove(query)
        list.add(0, query)
        while (list.size > MAX_HISTORY) {
            list.removeAt(list.size - 1)
        }
        val arr = JSONArray()
        for (s in list) arr.put(s)
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
        renderHistory()
    }

    private fun loadHistoryList(prefs: SharedPreferences): ArrayList<String> {
        val list = ArrayList<String>()
        val raw = prefs.getString(KEY_HISTORY, "")
        if (raw.isNullOrEmpty()) return list
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "").trim()
                if (item.isNotEmpty()) list.add(item)
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun renderHistory() {
        val list = loadHistoryList(getSharedPreferences(PREF_HISTORY, MODE_PRIVATE))
        historyContainer.removeAllViews()
        if (list.isEmpty()) {
            historySection.visibility = View.GONE
            return
        }
        historySection.visibility = View.VISIBLE
        for (item in list) {
            val chip = makeChip(item) {
                suppressTextWatcher = true
                searchInput.setText(item)
                searchInput.setSelection(item.length)
                suppressTextWatcher = false
                keyword = item
                clearKeywordButton.visibility = View.VISIBLE
                applySearchAndResetPage()
            }
            styleChip(chip, false)
            historyContainer.addView(chip)
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        if (imm != null && ::searchInput.isInitialized) {
            imm.hideSoftInputFromWindow(searchInput.windowToken, 0)
        }
    }
}
