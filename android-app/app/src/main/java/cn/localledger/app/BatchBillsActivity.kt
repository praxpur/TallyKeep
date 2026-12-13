@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * Full-screen batch bill editor with explicit selection indicators on every bill and category row.
 */
class BatchBillsActivity : Activity() {
    companion object {
        private const val STEP_SELECT_BILLS = 0
        private const val STEP_PICK_CATEGORY = 1

        private const val DIR_ALL = "all"
        private const val DIR_EXPENSES = "expenses"
        private const val DIR_INCOME = "income"

        @JvmStatic
        fun start(context: Context) {
            val intent = Intent(context, BatchBillsActivity::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        private fun formatMoney(value: BigDecimal?): String =
            if (value == null) "0.00" else value.setScale(2, RoundingMode.HALF_UP).toPlainString()
    }

    private lateinit var ui: SettingsUi
    private lateinit var root: LinearLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var clearSelectionBtn: TextView

    // Step 0: Bill selection views
    private lateinit var billsStepView: LinearLayout
    private lateinit var billSearchInput: EditText
    private lateinit var billClearSearchBtn: TextView
    private lateinit var chipDirAll: TextView
    private lateinit var chipDirExpenses: TextView
    private lateinit var chipDirIncome: TextView
    private lateinit var chipThisMonth: TextView
    private lateinit var chipOtherCat: TextView
    private lateinit var chipCurrentBook: TextView
    private lateinit var summaryCountLabel: TextView
    private lateinit var summarySelectedLabel: TextView
    private lateinit var billRecycler: RecyclerView
    private lateinit var billEmptyView: LinearLayout
    private lateinit var billEmptyTitle: TextView
    private lateinit var billEmptySub: TextView
    private lateinit var billAdapter: BillAdapter
    private lateinit var billBottomBar: LinearLayout
    private lateinit var selectAllCheck: MaterialCheckBox
    private lateinit var bottomSelectedCount: TextView
    private lateinit var bottomSelectedTotal: TextView
    private lateinit var deleteSelectedBtn: MaterialButton
    private lateinit var nextStepBtn: MaterialButton

    // Step 1: Category picker views
    private lateinit var categoryStepView: LinearLayout
    private lateinit var categoryStepSummaryTitle: TextView
    private lateinit var categoryStepSummarySub: TextView
    private lateinit var categoryDirTabRow: LinearLayout
    private lateinit var catTabExpenses: TextView
    private lateinit var catTabIncome: TextView
    private lateinit var catTabAll: TextView
    private lateinit var categorySearchInput: EditText
    private lateinit var categoryClearSearchBtn: TextView
    private lateinit var categoryListContainer: LinearLayout
    private lateinit var prevStepBtn: MaterialButton
    private lateinit var applyCategoryBtn: MaterialButton

    // State
    private var currentStep = STEP_SELECT_BILLS
    private var directionFilter = DIR_ALL
    private var monthOnly = false
    private var otherCategoryOnly = false
    private var currentBookOnly = false
    private var billQuery = ""
    private var categoryDirectionFilter = DIR_ALL
    private var categoryQuery = ""
    private var chosenCategoryId: String? = null
    private var updatingSelectAll = false
    private var suppressSearchWatchers = false
    private var hasMultipleBooks = false
    private var activeBookId = BookStore.DEFAULT_BOOK_ID
    private var pausedSinceCreate = false

    private val selectedIds = LinkedHashSet<String>()
    private val allBills = ArrayList<BatchBills.EditableBill>()
    private val filteredBills = ArrayList<BatchBills.EditableBill>()
    private val accountNames = LinkedHashMap<String, String>()
    private var categoryLookup: Map<String, CategoryStore.Category> = LinkedHashMap()
    private var allCategories: List<CategoryStore.Category> = ArrayList()
    private val categoryParents = LinkedHashMap<String, String>()

    private var backCallback: OnBackInvokedCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)

        if (savedInstanceState != null) {
            currentStep = savedInstanceState.getInt("currentStep", STEP_SELECT_BILLS)
            directionFilter = savedInstanceState.getString("directionFilter", DIR_ALL) ?: DIR_ALL
            monthOnly = savedInstanceState.getBoolean("monthOnly", false)
            otherCategoryOnly = savedInstanceState.getBoolean("otherCategoryOnly", false)
            currentBookOnly = savedInstanceState.getBoolean("currentBookOnly", false)
            billQuery = savedInstanceState.getString("billQuery", "") ?: ""
            categoryDirectionFilter = savedInstanceState.getString("categoryDirectionFilter", DIR_ALL) ?: DIR_ALL
            categoryQuery = savedInstanceState.getString("categoryQuery", "") ?: ""
            chosenCategoryId = savedInstanceState.getString("chosenCategoryId")
            savedInstanceState.getStringArrayList("selectedIds")?.let { selectedIds.addAll(it) }
        }

        ui = SettingsUi.create(this)
        root = ui.applyWindow()
        setContentView(root)

        buildShell()
        loadData()
        syncInputsFromState()
        applyBillFilters()
        renderStepVisibility()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("currentStep", currentStep)
        outState.putString("directionFilter", directionFilter)
        outState.putBoolean("monthOnly", monthOnly)
        outState.putBoolean("otherCategoryOnly", otherCategoryOnly)
        outState.putBoolean("currentBookOnly", currentBookOnly)
        outState.putString("billQuery", billQuery)
        outState.putString("categoryDirectionFilter", categoryDirectionFilter)
        outState.putString("categoryQuery", categoryQuery)
        outState.putString("chosenCategoryId", chosenCategoryId)
        outState.putStringArrayList("selectedIds", ArrayList(selectedIds))
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (pausedSinceCreate && ::ui.isInitialized) {
            pausedSinceCreate = false
            loadData()
            applyBillFilters()
            if (currentStep == STEP_PICK_CATEGORY) {
                if (selectedIds.isEmpty()) {
                    currentStep = STEP_SELECT_BILLS
                    renderStepVisibility()
                } else {
                    renderCategoryStep()
                }
            }
        }
    }

    override fun onPause() {
        pausedSinceCreate = true
        super.onPause()
    }

    override fun onDestroy() {
        unregisterBackCallback()
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (handleStepBack()) return
        super.onBackPressed()
    }

    private fun handleStepBack(): Boolean {
        if (currentStep == STEP_PICK_CATEGORY) {
            currentStep = STEP_SELECT_BILLS
            renderStepVisibility()
            return true
        }
        return false
    }

    private fun syncBackCallback() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (currentStep == STEP_PICK_CATEGORY) {
                if (backCallback == null) {
                    val cb = OnBackInvokedCallback { handleStepBack() }
                    backCallback = cb
                    onBackInvokedDispatcher.registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                        cb
                    )
                }
            } else {
                unregisterBackCallback()
            }
        }
    }

    private fun unregisterBackCallback() {
        val cb = backCallback
        if (Build.VERSION.SDK_INT >= 33 && cb != null) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb)
            backCallback = null
        }
    }

    private fun buildShell() {
        toolbar = ui.toolbar("批量编辑") {
            if (!handleStepBack()) finish()
        }
        clearSelectionBtn = ui.label("清空选择", 13, BudgetUiKit.fabContentColor(ui), true)
        clearSelectionBtn.background = ui.shape(BudgetUiKit.fabContainerColor(ui), 16f)
        ui.pad(clearSelectionBtn, 12, 6, 12, 6)
        clearSelectionBtn.visibility = View.GONE
        clearSelectionBtn.setOnClickListener {
            selectedIds.clear()
            billAdapter.notifyDataSetChanged()
            updateBillSelectionSummary()
        }
        val clearLp = LinearLayout.LayoutParams(-2, -2)
        clearLp.rightMargin = ui.dp(12f)
        toolbar.addView(clearSelectionBtn, clearLp)
        root.addView(toolbar, LinearLayout.LayoutParams(-1, -2))

        val stepHost = FrameLayout(this)
        root.addView(stepHost, LinearLayout.LayoutParams(-1, 0, 1f))

        billsStepView = buildBillsStepView()
        categoryStepView = buildCategoryStepView()
        stepHost.addView(billsStepView, FrameLayout.LayoutParams(-1, -1))
        stepHost.addView(categoryStepView, FrameLayout.LayoutParams(-1, -1))
    }

    private fun buildBillsStepView(): LinearLayout {
        val container = ui.col()

        val searchWrap = ui.col()
        ui.pad(searchWrap, 12, 4, 12, 6)
        val searchBox = ui.row()
        searchBox.background = ui.shape(BudgetUiKit.surfaceHighColor(ui), 22f)
        ui.pad(searchBox, 12, 2, 10, 2)

        val searchIcon = ImageView(this)
        searchIcon.setImageResource(R.drawable.reference_ic_action_search)
        searchIcon.imageTintList = ColorStateList.valueOf(ui.muted)
        val iconLp = LinearLayout.LayoutParams(ui.dp(18f), ui.dp(18f))
        iconLp.rightMargin = ui.dp(8f)
        searchBox.addView(searchIcon, iconLp)

        billSearchInput = EditText(this)
        billSearchInput.background = null
        billSearchInput.hint = "搜索商户、备注、分类、金额..."
        billSearchInput.setHintTextColor(ui.muted)
        billSearchInput.setTextColor(ui.text)
        billSearchInput.textSize = 14f
        billSearchInput.setSingleLine(true)
        billSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                if (suppressSearchWatchers) return
                billQuery = s.toString().trim()
                billClearSearchBtn.visibility = if (billQuery.isEmpty()) View.GONE else View.VISIBLE
                applyBillFilters()
            }
        })
        searchBox.addView(billSearchInput, LinearLayout.LayoutParams(0, ui.dp(40f), 1f))

        billClearSearchBtn = ui.label("✕", 14, ui.muted, true)
        billClearSearchBtn.gravity = Gravity.CENTER
        billClearSearchBtn.contentDescription = "清空搜索"
        billClearSearchBtn.visibility = View.GONE
        ui.pad(billClearSearchBtn, 8, 6, 6, 6)
        billClearSearchBtn.setOnClickListener {
            suppressSearchWatchers = true
            billSearchInput.setText("")
            suppressSearchWatchers = false
            billQuery = ""
            billClearSearchBtn.visibility = View.GONE
            applyBillFilters()
        }
        searchBox.addView(billClearSearchBtn)
        searchWrap.addView(searchBox, LinearLayout.LayoutParams(-1, -2))

        val chipScroll = HorizontalScrollView(this)
        chipScroll.isHorizontalScrollBarEnabled = false
        val chipRow = ui.row()
        ui.pad(chipRow, 0, 8, 0, 2)

        chipDirAll = makeChip("全部") {
            directionFilter = DIR_ALL
            applyBillFilters()
        }
        chipDirExpenses = makeChip("支出") {
            directionFilter = if (directionFilter == DIR_EXPENSES) DIR_ALL else DIR_EXPENSES
            applyBillFilters()
        }
        chipDirIncome = makeChip("收入") {
            directionFilter = if (directionFilter == DIR_INCOME) DIR_ALL else DIR_INCOME
            applyBillFilters()
        }
        chipThisMonth = makeChip("本月") {
            monthOnly = !monthOnly
            applyBillFilters()
        }
        chipOtherCat = makeChip("其他分类") {
            otherCategoryOnly = !otherCategoryOnly
            applyBillFilters()
        }
        chipCurrentBook = makeChip("当前账本") {
            currentBookOnly = !currentBookOnly
            applyBillFilters()
        }

        chipRow.addView(chipDirAll)
        chipRow.addView(chipDirExpenses)
        chipRow.addView(chipDirIncome)
        chipRow.addView(chipThisMonth)
        chipRow.addView(chipOtherCat)
        chipRow.addView(chipCurrentBook)
        chipScroll.addView(chipRow)
        searchWrap.addView(chipScroll, LinearLayout.LayoutParams(-1, -2))

        val summaryRow = ui.row()
        ui.pad(summaryRow, 4, 8, 4, 2)
        summaryCountLabel = ui.label("共 0 笔账单", 12, ui.muted, false)
        summaryRow.addView(summaryCountLabel, LinearLayout.LayoutParams(0, -2, 1f))
        summarySelectedLabel = ui.label("已选 0 笔", 12, ui.muted, false)
        summarySelectedLabel.gravity = Gravity.END
        summaryRow.addView(summarySelectedLabel)
        searchWrap.addView(summaryRow, LinearLayout.LayoutParams(-1, -2))

        container.addView(searchWrap, LinearLayout.LayoutParams(-1, -2))

        val listHost = FrameLayout(this)
        billRecycler = RecyclerView(this)
        billRecycler.layoutManager = LinearLayoutManager(this)
        billRecycler.clipToPadding = false
        billRecycler.setPadding(ui.dp(12f), ui.dp(4f), ui.dp(12f), ui.dp(12f))
        billAdapter = BillAdapter()
        billRecycler.adapter = billAdapter
        listHost.addView(billRecycler, FrameLayout.LayoutParams(-1, -1))

        billEmptyView = buildEmptyState()
        billEmptyView.visibility = View.GONE
        listHost.addView(billEmptyView, FrameLayout.LayoutParams(-1, -1))

        container.addView(listHost, LinearLayout.LayoutParams(-1, 0, 1f))

        billBottomBar = buildBillsBottomBar()
        container.addView(billBottomBar, LinearLayout.LayoutParams(-1, -2))
        return container
    }

    private fun buildEmptyState(): LinearLayout {
        val box = ui.col()
        box.gravity = Gravity.CENTER
        ui.pad(box, 24, 32, 24, 32)
        val lottie = LottieAnimationView(this)
        lottie.setAnimation("reference_puzzle.json")
        lottie.repeatCount = LottieDrawable.INFINITE
        lottie.playAnimation()
        box.addView(lottie, LinearLayout.LayoutParams(ui.dp(160f), ui.dp(160f)))
        ui.gap(box, 12)
        billEmptyTitle = ui.label("没有可批量编辑的账单", 15, ui.text, true)
        billEmptyTitle.gravity = Gravity.CENTER
        box.addView(billEmptyTitle)
        ui.gap(box, 4)
        billEmptySub = ui.label("仅支出与收入账单支持批量修改分类", 13, ui.muted, false)
        billEmptySub.gravity = Gravity.CENTER
        box.addView(billEmptySub)
        return box
    }

    private fun buildBillsBottomBar(): LinearLayout {
        val wrapper = ui.col()
        val divider = View(this)
        divider.setBackgroundColor(Color.parseColor(if (ui.dark) "#272A2F" else "#E1E2E8"))
        wrapper.addView(divider, LinearLayout.LayoutParams(-1, ui.dp(1f)))

        val bar = ui.row()
        bar.setBackgroundColor(Color.parseColor(if (ui.dark) "#1D2024" else "#ECEEF4"))
        ui.pad(bar, 12, 8, 16, 8)

        selectAllCheck = MaterialCheckBox(this)
        selectAllCheck.text = "全选"
        selectAllCheck.textSize = 14f
        selectAllCheck.setTextColor(ui.text)
        selectAllCheck.buttonTintList = BudgetUiKit.checkTintList(ui)
        selectAllCheck.setOnCheckedChangeListener { _, isChecked ->
            if (updatingSelectAll) return@setOnCheckedChangeListener
            if (isChecked) {
                for (bill in filteredBills) {
                    selectedIds.add(bill.id)
                }
            } else {
                for (bill in filteredBills) {
                    selectedIds.remove(bill.id)
                }
            }
            billAdapter.notifyDataSetChanged()
            updateBillSelectionSummary()
        }
        bar.addView(selectAllCheck, LinearLayout.LayoutParams(-2, -2))

        val summaryCol = ui.col()
        summaryCol.gravity = Gravity.END
        bottomSelectedCount = ui.label("已选 0 笔", 14, ui.text, true)
        bottomSelectedCount.gravity = Gravity.END
        summaryCol.addView(bottomSelectedCount)

        bottomSelectedTotal = ui.label("请选择账单", 12, ui.muted, false)
        bottomSelectedTotal.gravity = Gravity.END
        summaryCol.addView(bottomSelectedTotal)
        val sumLp = LinearLayout.LayoutParams(0, -2, 1f)
        sumLp.leftMargin = ui.dp(8f)
        bar.addView(summaryCol, sumLp)

        deleteSelectedBtn = ui.outlinedButton("删除") { confirmBatchDelete() }
        deleteSelectedBtn.textSize = 14f
        deleteSelectedBtn.cornerRadius = ui.dp(20f)
        val deleteLp = LinearLayout.LayoutParams(-2, -2)
        deleteLp.leftMargin = ui.dp(10f)
        bar.addView(deleteSelectedBtn, deleteLp)

        nextStepBtn = MaterialButton(this)
        nextStepBtn.text = "选择分类"
        nextStepBtn.textSize = 14f
        nextStepBtn.isAllCaps = false
        nextStepBtn.cornerRadius = ui.dp(20f)
        nextStepBtn.rippleColor = ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark))
        nextStepBtn.setOnClickListener { openCategoryStep() }
        val btnLp = LinearLayout.LayoutParams(-2, -2)
        btnLp.leftMargin = ui.dp(14f)
        bar.addView(nextStepBtn, btnLp)

        wrapper.addView(bar, LinearLayout.LayoutParams(-1, -2))
        return wrapper
    }

    private fun buildCategoryStepView(): LinearLayout {
        val container = ui.col()

        val headerArea = ui.col()
        ui.pad(headerArea, 12, 4, 12, 6)

        val summaryCard = ui.col()
        summaryCard.background = ui.segmentedShape(ui.surface, 3)
        ui.pad(summaryCard, 16, 12, 16, 12)
        categoryStepSummaryTitle = ui.label("", 15, ui.text, true)
        summaryCard.addView(categoryStepSummaryTitle)
        ui.gap(summaryCard, 3)
        categoryStepSummarySub = ui.label("", 12, ui.muted, false)
        summaryCard.addView(categoryStepSummarySub)
        headerArea.addView(summaryCard, LinearLayout.LayoutParams(-1, -2))
        ui.gap(headerArea, 10)

        val catSearchBox = ui.row()
        catSearchBox.background = ui.shape(BudgetUiKit.surfaceHighColor(ui), 22f)
        ui.pad(catSearchBox, 12, 2, 10, 2)

        val searchIcon = ImageView(this)
        searchIcon.setImageResource(R.drawable.reference_ic_action_search)
        searchIcon.imageTintList = ColorStateList.valueOf(ui.muted)
        val iconLp = LinearLayout.LayoutParams(ui.dp(18f), ui.dp(18f))
        iconLp.rightMargin = ui.dp(8f)
        catSearchBox.addView(searchIcon, iconLp)

        categorySearchInput = EditText(this)
        categorySearchInput.background = null
        categorySearchInput.hint = "搜索分类名称..."
        categorySearchInput.setHintTextColor(ui.muted)
        categorySearchInput.setTextColor(ui.text)
        categorySearchInput.textSize = 14f
        categorySearchInput.setSingleLine(true)
        categorySearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                if (suppressSearchWatchers) return
                categoryQuery = s.toString().trim()
                categoryClearSearchBtn.visibility = if (categoryQuery.isEmpty()) View.GONE else View.VISIBLE
                renderCategoryList()
            }
        })
        catSearchBox.addView(categorySearchInput, LinearLayout.LayoutParams(0, ui.dp(40f), 1f))

        categoryClearSearchBtn = ui.label("✕", 14, ui.muted, true)
        categoryClearSearchBtn.gravity = Gravity.CENTER
        categoryClearSearchBtn.visibility = View.GONE
        ui.pad(categoryClearSearchBtn, 8, 6, 6, 6)
        categoryClearSearchBtn.setOnClickListener {
            suppressSearchWatchers = true
            categorySearchInput.setText("")
            suppressSearchWatchers = false
            categoryQuery = ""
            categoryClearSearchBtn.visibility = View.GONE
            renderCategoryList()
        }
        catSearchBox.addView(categoryClearSearchBtn)
        headerArea.addView(catSearchBox, LinearLayout.LayoutParams(-1, -2))

        categoryDirTabRow = ui.row()
        ui.pad(categoryDirTabRow, 0, 8, 0, 0)
        catTabAll = makeChip("全部") {
            categoryDirectionFilter = DIR_ALL
            renderCategoryStep()
        }
        catTabExpenses = makeChip("支出分类") {
            categoryDirectionFilter = DIR_EXPENSES
            renderCategoryStep()
        }
        catTabIncome = makeChip("收入分类") {
            categoryDirectionFilter = DIR_INCOME
            renderCategoryStep()
        }
        categoryDirTabRow.addView(catTabAll)
        categoryDirTabRow.addView(catTabExpenses)
        categoryDirTabRow.addView(catTabIncome)
        headerArea.addView(categoryDirTabRow, LinearLayout.LayoutParams(-1, -2))

        container.addView(headerArea, LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        categoryListContainer = ui.col()
        ui.pad(categoryListContainer, 12, 4, 12, 16)
        scroll.addView(categoryListContainer)
        container.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottomWrapper = ui.col()
        val divider = View(this)
        divider.setBackgroundColor(Color.parseColor(if (ui.dark) "#272A2F" else "#E1E2E8"))
        bottomWrapper.addView(divider, LinearLayout.LayoutParams(-1, ui.dp(1f)))

        val bar = ui.row()
        bar.setBackgroundColor(Color.parseColor(if (ui.dark) "#1D2024" else "#ECEEF4"))
        ui.pad(bar, 14, 10, 14, 10)

        prevStepBtn = ui.outlinedButton("上一步") { handleStepBack() }
        val prevLp = LinearLayout.LayoutParams(0, -2, 1f)
        prevLp.rightMargin = ui.dp(10f)
        bar.addView(prevStepBtn, prevLp)

        applyCategoryBtn = ui.primaryButton("确认修改") { confirmBatchUpdate() }
        bar.addView(applyCategoryBtn, LinearLayout.LayoutParams(0, -2, 1.6f))

        bottomWrapper.addView(bar, LinearLayout.LayoutParams(-1, -2))
        container.addView(bottomWrapper, LinearLayout.LayoutParams(-1, -2))
        return container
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
        val bg = ui.shape(if (selected) ui.accentSoft else ui.surface, 10f)
        if (!selected) {
            bg.setStroke(ui.dp(1f), BudgetUiKit.outlineVariantColor(ui))
        }
        chip.background = bg
        chip.setTextColor(if (selected) ui.accent else ui.text)
        chip.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun loadData() {
        accountNames.clear()
        allBills.clear()
        categoryParents.clear()

        val ledger = Ledger(this)
        try {
            val db = ledger.readableDatabase
            activeBookId = BookStore.getActiveBookId(this)
            hasMultipleBooks = BookStore.list(db, false).size > 1
            categoryLookup = CategoryStore.byId(db)
            allCategories = CategoryStore.list(db, DIR_ALL)
            for (cat in allCategories) {
                val parent = CategoryStore.parentName(db, cat.id)
                if (parent.isNotEmpty()) categoryParents[cat.id] = parent
            }

            try {
                db.rawQuery("SELECT id, name FROM asset_accounts ORDER BY sort_order, rowid", null).use { c ->
                    while (c.moveToNext()) {
                        accountNames[c.getString(0)] = c.getString(1)
                    }
                }
            } catch (_: Exception) {
            }
            try {
                db.rawQuery("SELECT id, raw FROM recycled_accounts", null).use { c ->
                    while (c.moveToNext()) {
                        try {
                            val acc = JSONObject(c.getString(1))
                            val name = acc.optString("name", "")
                            if (name.isNotEmpty()) accountNames.putIfAbsent(c.getString(0), name)
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (_: Exception) {
            }

            allBills.addAll(BatchBills.loadEditableBills(db, categoryLookup, accountNames))
        } catch (e: Exception) {
            Toast.makeText(this, "读取账单失败：${e.message}", Toast.LENGTH_LONG).show()
        } finally {
            ledger.close()
        }

        val validIds = LinkedHashSet<String>()
        for (bill in allBills) {
            validIds.add(bill.id)
        }
        selectedIds.retainAll(validIds)
    }

    private fun syncInputsFromState() {
        suppressSearchWatchers = true
        billSearchInput.setText(billQuery)
        billClearSearchBtn.visibility = if (billQuery.isEmpty()) View.GONE else View.VISIBLE
        categorySearchInput.setText(categoryQuery)
        categoryClearSearchBtn.visibility = if (categoryQuery.isEmpty()) View.GONE else View.VISIBLE
        suppressSearchWatchers = false
    }

    private fun applyBillFilters() {
        filteredBills.clear()

        var monthStart = 0L
        var monthEnd = 0L
        if (monthOnly) {
            val cal = Calendar.getInstance()
            cal.set(Calendar.DAY_OF_MONTH, 1)
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            monthStart = cal.timeInMillis
            cal.add(Calendar.MONTH, 1)
            monthEnd = cal.timeInMillis
        }

        val needle = billQuery.lowercase(Locale.ROOT)
        for (bill in allBills) {
            if (DIR_ALL != directionFilter && directionFilter != bill.transactionType) {
                continue
            }
            if (monthOnly && (bill.transactionTime < monthStart || bill.transactionTime >= monthEnd)) {
                continue
            }
            if (otherCategoryOnly && bill.categoryId.isNotEmpty() && "other" != bill.categoryId) {
                continue
            }
            if (currentBookOnly) {
                val billBook = if (bill.bookId.isEmpty()) BookStore.DEFAULT_BOOK_ID else bill.bookId
                if (activeBookId != billBook) continue
            }
            if (!bill.matchesQuery(needle)) {
                continue
            }
            filteredBills.add(bill)
        }

        renderFilterChips()
        billAdapter.notifyDataSetChanged()
        updateBillEmptyState()
        updateBillSelectionSummary()
    }

    private fun renderFilterChips() {
        styleChip(chipDirAll, DIR_ALL == directionFilter)
        styleChip(chipDirExpenses, DIR_EXPENSES == directionFilter)
        styleChip(chipDirIncome, DIR_INCOME == directionFilter)
        styleChip(chipThisMonth, monthOnly)
        styleChip(chipOtherCat, otherCategoryOnly)
        chipCurrentBook.visibility = if (hasMultipleBooks) View.VISIBLE else View.GONE
        if (hasMultipleBooks) {
            styleChip(chipCurrentBook, currentBookOnly)
        }
    }

    private fun updateBillEmptyState() {
        val empty = filteredBills.isEmpty()
        billRecycler.visibility = if (empty) View.GONE else View.VISIBLE
        billEmptyView.visibility = if (empty) View.VISIBLE else View.GONE
        if (empty) {
            if (allBills.isEmpty()) {
                billEmptyTitle.text = "没有可批量编辑的账单"
                billEmptySub.text = "仅支出与收入账单支持批量修改分类"
            } else {
                billEmptyTitle.text = "没有符合筛选条件的账单"
                billEmptySub.text = "试试调整关键词或取消部分筛选条件"
            }
        }
    }

    private fun updateBillSelectionSummary() {
        val totalFiltered = filteredBills.size
        val hasFilter = DIR_ALL != directionFilter ||
            monthOnly ||
            otherCategoryOnly ||
            currentBookOnly ||
            billQuery.isNotEmpty()
        summaryCountLabel.text = if (hasFilter) "筛选出 $totalFiltered 笔账单" else "共 $totalFiltered 笔可编辑账单"

        val selectedTotalCount = selectedIds.size
        var selectedInFilterCount = 0
        var selectedExpenseSum = BigDecimal.ZERO
        var selectedIncomeSum = BigDecimal.ZERO
        for (bill in allBills) {
            if (selectedIds.contains(bill.id)) {
                if (bill.isIncome()) selectedIncomeSum = selectedIncomeSum.add(bill.numericAmount)
                else selectedExpenseSum = selectedExpenseSum.add(bill.numericAmount)
            }
        }
        for (bill in filteredBills) {
            if (selectedIds.contains(bill.id)) selectedInFilterCount++
        }

        summarySelectedLabel.text = "已选 $selectedTotalCount 笔"
        summarySelectedLabel.setTextColor(if (selectedTotalCount > 0) ui.accent else ui.muted)
        summarySelectedLabel.setTypeface(null, if (selectedTotalCount > 0) Typeface.BOLD else Typeface.NORMAL)

        clearSelectionBtn.visibility =
            if (currentStep == STEP_SELECT_BILLS && selectedTotalCount > 0) View.VISIBLE else View.GONE

        updatingSelectAll = true
        selectAllCheck.isEnabled = filteredBills.isNotEmpty()
        selectAllCheck.isChecked = filteredBills.isNotEmpty() && selectedInFilterCount == filteredBills.size
        updatingSelectAll = false

        bottomSelectedCount.text = "已选 $selectedTotalCount 笔"
        bottomSelectedTotal.text = when {
            selectedTotalCount == 0 -> "点击账单行勾选"
            selectedExpenseSum.signum() > 0 && selectedIncomeSum.signum() > 0 ->
                "支 ¥${formatMoney(selectedExpenseSum)} · 收 ¥${formatMoney(selectedIncomeSum)}"
            selectedIncomeSum.signum() > 0 -> "收入 ¥${formatMoney(selectedIncomeSum)}"
            else -> "支出 ¥${formatMoney(selectedExpenseSum)}"
        }

        val canProceed = selectedTotalCount > 0
        nextStepBtn.isEnabled = canProceed
        val bg = if (canProceed) ui.accent else BudgetUiKit.surfaceHighColor(ui)
        val fg = if (canProceed) BudgetUiKit.onPrimaryColor(ui) else ui.muted
        nextStepBtn.backgroundTintList = ColorStateList.valueOf(bg)
        nextStepBtn.setTextColor(fg)

        deleteSelectedBtn.isEnabled = canProceed
        deleteSelectedBtn.setTextColor(if (canProceed) BudgetUiKit.errorColor(ui) else ui.muted)
        deleteSelectedBtn.strokeColor = ColorStateList.valueOf(
            if (canProceed) BudgetUiKit.errorColor(ui) else BudgetUiKit.outlineVariantColor(ui)
        )
        deleteSelectedBtn.rippleColor = ColorStateList.valueOf(
            BudgetUiKit.softTint(if (canProceed) BudgetUiKit.errorColor(ui) else ui.muted, ui.dark)
        )
    }

    private fun openCategoryStep() {
        if (selectedIds.isEmpty()) {
            Toast.makeText(this, "请先选择账单", Toast.LENGTH_SHORT).show()
            return
        }

        var expenseCount = 0
        var incomeCount = 0
        for (bill in allBills) {
            if (!selectedIds.contains(bill.id)) continue
            if (bill.isIncome()) incomeCount++ else expenseCount++
        }
        categoryDirectionFilter = when {
            expenseCount > 0 && incomeCount == 0 -> DIR_EXPENSES
            incomeCount > 0 && expenseCount == 0 -> DIR_INCOME
            else -> DIR_ALL
        }

        currentStep = STEP_PICK_CATEGORY
        renderStepVisibility()
    }

    private fun renderStepVisibility() {
        val isBills = currentStep == STEP_SELECT_BILLS
        billsStepView.visibility = if (isBills) View.VISIBLE else View.GONE
        categoryStepView.visibility = if (isBills) View.GONE else View.VISIBLE
        ui.setToolbarTitle(toolbar, if (isBills) "批量编辑" else "选择目标分类")
        clearSelectionBtn.visibility =
            if (isBills && selectedIds.isNotEmpty()) View.VISIBLE else View.GONE
        syncBackCallback()
        if (!isBills) {
            renderCategoryStep()
        }
    }

    private fun renderCategoryStep() {
        var expenseCount = 0
        var incomeCount = 0
        for (bill in allBills) {
            if (!selectedIds.contains(bill.id)) continue
            if (bill.isIncome()) incomeCount++ else expenseCount++
        }
        val total = expenseCount + incomeCount
        val mixed = expenseCount > 0 && incomeCount > 0

        categoryStepSummaryTitle.text = "为已选 $total 笔账单设置新分类"
        val chosenName = chosenCategoryId?.let { CategoryStore.displayName(categoryLookup, it) } ?: ""
        val targetSuffix = if (chosenName.isEmpty()) "" else " · 目标：$chosenName"
        categoryStepSummarySub.text = when {
            mixed -> "包含 $expenseCount 笔支出、$incomeCount 笔收入$targetSuffix"
            expenseCount > 0 -> "共 $expenseCount 笔支出账单$targetSuffix"
            else -> "共 $incomeCount 笔收入账单$targetSuffix"
        }

        categoryDirTabRow.visibility = if (mixed) View.VISIBLE else View.GONE
        if (mixed) {
            styleChip(catTabAll, DIR_ALL == categoryDirectionFilter)
            styleChip(catTabExpenses, DIR_EXPENSES == categoryDirectionFilter)
            styleChip(catTabIncome, DIR_INCOME == categoryDirectionFilter)
        }

        renderCategoryList()
        updateApplyCategoryButton()
    }

    private fun renderCategoryList() {
        categoryListContainer.removeAllViews()

        val needle = categoryQuery.lowercase(Locale.ROOT)
        val visibleCategories = ArrayList<CategoryStore.Category>()
        for (cat in allCategories) {
            if ("transfer" == cat.id) continue
            if (!cat.matchesDirection(categoryDirectionFilter)) continue
            if (needle.isNotEmpty() &&
                !cat.name.lowercase(Locale.ROOT).contains(needle) &&
                !cat.id.lowercase(Locale.ROOT).contains(needle)
            ) {
                continue
            }
            visibleCategories.add(cat)
        }

        if (visibleCategories.isEmpty()) {
            val empty = ui.label("没有匹配的分类", 14, ui.muted, false)
            empty.gravity = Gravity.CENTER
            ui.pad(empty, 16, 40, 16, 40)
            categoryListContainer.addView(empty, LinearLayout.LayoutParams(-1, -2))
            return
        }

        val radioTint = BudgetUiKit.checkTintList(ui)
        for (cat in visibleCategories) {
            val selected = cat.id == chosenCategoryId

            val row = ui.row()
            row.minimumHeight = ui.dp(56f)
            ui.pad(row, 10, 10, 14, 10)
            row.background = rowBackground(selected)

            val rb = MaterialRadioButton(this)
            rb.buttonTintList = radioTint
            rb.isChecked = selected
            rb.isClickable = false
            rb.isFocusable = false
            row.addView(rb, LinearLayout.LayoutParams(-2, -2))

            val incomeIcon = DIR_INCOME == cat.direction ||
                (DIR_EXPENSES != cat.direction && DIR_INCOME == categoryDirectionFilter)
            val iconRes = ReferenceCategoryIcon.resource(cat.iconKey, cat.name, incomeIcon)
            val iconColor = when {
                selected -> ui.accent
                DIR_INCOME == cat.direction -> BudgetUiKit.okColor(ui)
                DIR_EXPENSES == cat.direction -> BudgetUiKit.errorColor(ui)
                else -> ui.accent
            }
            val iconCircle = BudgetUiKit.makeCircleIcon(this, ui, iconRes, iconColor, 32, 6)
            val iconLp = LinearLayout.LayoutParams(ui.dp(32f), ui.dp(32f))
            iconLp.leftMargin = ui.dp(4f)
            iconLp.rightMargin = ui.dp(12f)
            row.addView(iconCircle, iconLp)

            val info = ui.col()
            val nameTv = ui.label(cat.name, 15, if (selected) ui.accent else ui.text, selected)
            nameTv.isSingleLine = true
            nameTv.ellipsize = TextUtils.TruncateAt.END
            info.addView(nameTv)

            val parent = categoryParents[cat.id]
            val dirBadge = when (cat.direction) {
                DIR_EXPENSES -> "支出"
                DIR_INCOME -> "收入"
                else -> "通用"
            }
            val sub = if (parent.isNullOrEmpty()) dirBadge else "$parent · $dirBadge"
            val subTv = ui.label(sub, 12, ui.muted, false)
            info.addView(subTv)

            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

            if (selected) {
                val selectedTag = ui.label("已选", 11, ui.accent, true)
                selectedTag.background = ui.shape(ui.surface, 8f)
                ui.pad(selectedTag, 8, 3, 8, 3)
                row.addView(selectedTag)
            }

            row.contentDescription = cat.name + if (selected) " 已选中" else ""
            row.setOnClickListener {
                chosenCategoryId = cat.id
                renderCategoryStep()
            }

            val rowLp = LinearLayout.LayoutParams(-1, -2)
            rowLp.bottomMargin = ui.dp(6f)
            categoryListContainer.addView(row, rowLp)
        }
    }

    private fun updateApplyCategoryButton() {
        val catId = chosenCategoryId
        val enabled = !catId.isNullOrEmpty() && selectedIds.isNotEmpty()
        applyCategoryBtn.isEnabled = enabled
        val bg = if (enabled) ui.accent else BudgetUiKit.surfaceHighColor(ui)
        val fg = if (enabled) BudgetUiKit.onPrimaryColor(ui) else ui.muted
        applyCategoryBtn.backgroundTintList = ColorStateList.valueOf(bg)
        applyCategoryBtn.setTextColor(fg)
        if (enabled) {
            val name = CategoryStore.displayName(categoryLookup, catId)
            applyCategoryBtn.text = "确认改为「$name」"
        } else {
            applyCategoryBtn.text = "请选择目标分类"
        }
    }

    private fun confirmBatchUpdate() {
        if (selectedIds.isEmpty()) {
            Toast.makeText(this, "请先选择账单", Toast.LENGTH_SHORT).show()
            return
        }
        val catId = chosenCategoryId
        if (catId.isNullOrEmpty()) {
            Toast.makeText(this, "请先选择目标分类", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val updated = BatchBills.applyCategoryUpdate(this, selectedIds, catId)
            Toast.makeText(this, "已更新 $updated 笔账单", Toast.LENGTH_SHORT).show()
            selectedIds.clear()
            chosenCategoryId = null
            currentStep = STEP_SELECT_BILLS
            loadData()
            applyBillFilters()
            renderStepVisibility()
        } catch (e: Exception) {
            Toast.makeText(this, "批量编辑失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmBatchDelete() {
        if (selectedIds.isEmpty()) {
            Toast.makeText(this, "请先选择账单", Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("删除已选 ${selectedIds.size} 笔账单？")
            .setMessage("删除后可在设置中的账单回收站恢复。有关联退款、关联账单或分期的账单会被跳过。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ -> applyBatchDelete() }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(BudgetUiKit.errorColor(ui))
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(ui.muted)
        }
        dialog.show()
    }

    private fun applyBatchDelete() {
        var deleted = 0
        var skipped = 0
        for (id in ArrayList(selectedIds)) {
            if (BillRecycleBin.moveToTrash(this, id)) deleted++ else skipped++
        }
        selectedIds.clear()
        loadData()
        applyBillFilters()
        renderStepVisibility()
        val message = if (skipped == 0) {
            "已删除 $deleted 笔账单，可在账单回收站恢复"
        } else {
            "已删除 $deleted 笔；$skipped 笔因关联退款、关联账单或分期被跳过"
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun rowBackground(selected: Boolean): RippleDrawable {
        val base = if (selected) {
            BudgetUiKit.outlinedBg(ui.accentSoft, ui.accent, ui.dp(1.5f), ui.dp(14f))
        } else {
            ui.shape(ui.surface, 14f)
        }
        val mask = ui.shape(Color.WHITE, 14f)
        return RippleDrawable(
            ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)),
            base,
            mask
        )
    }

    private class BillHolder(
        val row: LinearLayout,
        val checkBox: MaterialCheckBox,
        val iconCircle: ImageView,
        val titleView: TextView,
        val subtitleView: TextView,
        val amountView: TextView,
        val categoryBadge: TextView,
        val rightCol: LinearLayout
    ) : RecyclerView.ViewHolder(row)

    private inner class BillAdapter : RecyclerView.Adapter<BillHolder>() {
        private val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BillHolder {
            val row = ui.row()
            row.minimumHeight = ui.dp(66f)
            ui.pad(row, 8, 10, 14, 10)
            val rowLp = RecyclerView.LayoutParams(-1, -2)
            rowLp.bottomMargin = ui.dp(6f)
            row.layoutParams = rowLp

            val cb = MaterialCheckBox(this@BatchBillsActivity)
            cb.buttonTintList = BudgetUiKit.checkTintList(ui)
            cb.isClickable = false
            cb.isFocusable = false
            row.addView(cb, LinearLayout.LayoutParams(-2, -2))

            val iconCircle = ImageView(this@BatchBillsActivity)
            val p = ui.dp(6f)
            iconCircle.setPadding(p, p, p, p)
            val iconLp = LinearLayout.LayoutParams(ui.dp(32f), ui.dp(32f))
            iconLp.leftMargin = ui.dp(2f)
            iconLp.rightMargin = ui.dp(10f)
            row.addView(iconCircle, iconLp)

            val info = ui.col()
            val titleTv = ui.label("", 15, ui.text, true)
            titleTv.isSingleLine = true
            titleTv.ellipsize = TextUtils.TruncateAt.END
            info.addView(titleTv)

            val subTv = ui.label("", 12, ui.muted, false)
            subTv.maxLines = 2
            subTv.ellipsize = TextUtils.TruncateAt.END
            ui.pad(subTv, 0, 3, 0, 0)
            info.addView(subTv)
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

            val rightCol = ui.col()
            rightCol.gravity = Gravity.END
            val amtTv = ui.label("", 15, ui.text, true)
            amtTv.gravity = Gravity.END
            amtTv.isSingleLine = true
            rightCol.addView(amtTv)

            val catBadge = ui.label("", 11, ui.muted, false)
            catBadge.gravity = Gravity.CENTER
            ui.pad(catBadge, 7, 2, 7, 2)
            val badgeLp = LinearLayout.LayoutParams(-2, -2)
            badgeLp.topMargin = ui.dp(4f)
            rightCol.addView(catBadge, badgeLp)

            val rightLp = LinearLayout.LayoutParams(-2, -2)
            rightLp.leftMargin = ui.dp(8f)
            row.addView(rightCol, rightLp)

            return BillHolder(row, cb, iconCircle, titleTv, subTv, amtTv, catBadge, rightCol)
        }

        override fun onBindViewHolder(holder: BillHolder, position: Int) {
            val bill = filteredBills[position]
            val selected = selectedIds.contains(bill.id)

            holder.row.background = rowBackground(selected)
            holder.row.isSelected = selected
            holder.checkBox.isChecked = selected

            val income = bill.isIncome()
            val iconRes = CategoryStore.iconResource(categoryLookup, bill.categoryId, income)
            val iconSeed = abs((bill.categoryName + bill.transactionType).hashCode())
            val iconTint = if (selected) ui.accent else BudgetUiKit.resolveIconColor(iconSeed)
            holder.iconCircle.setImageResource(iconRes)
            holder.iconCircle.imageTintList = ColorStateList.valueOf(iconTint)
            holder.iconCircle.background = BudgetUiKit.pillBg(
                if (selected) ui.surface else BudgetUiKit.softTint(iconTint, ui.dark),
                ui.dp(32f)
            )

            holder.titleView.text = bill.displayTitle()
            holder.titleView.setTextColor(if (selected) ui.accent else ui.text)

            val sub = StringBuilder(timeFmt.format(Date(bill.transactionTime)))
            if (!bill.accountLabel.isNullOrEmpty()) sub.append(" · ").append(bill.accountLabel)
            if (bill.duplicate) sub.append(" · 疑似重复")
            if (!bill.remarks.isNullOrEmpty()) sub.append("\n").append(bill.remarks)
            holder.subtitleView.text = sub.toString()

            val prefix = if (income) "+" else "−"
            val amtColor = if (income) BudgetUiKit.okColor(ui) else BudgetUiKit.errorColor(ui)
            val amountText = "${prefix}¥${bill.amount}"
            holder.amountView.text = amountText
            holder.amountView.setTextColor(amtColor)

            holder.categoryBadge.text = bill.categoryName
            holder.categoryBadge.setTextColor(if (selected) ui.accent else ui.muted)
            holder.categoryBadge.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            holder.categoryBadge.background = ui.shape(
                if (selected) ui.surface else BudgetUiKit.surfaceHighColor(ui),
                8f
            )

            val amountWidth = ceil(holder.amountView.paint.measureText(amountText)).toInt()
            val badgeWidth = ceil(holder.categoryBadge.paint.measureText(bill.categoryName)).toInt() +
                holder.categoryBadge.paddingLeft +
                holder.categoryBadge.paddingRight
            holder.rightCol.layoutParams.width = max(amountWidth, badgeWidth)

            holder.row.contentDescription =
                "${bill.displayTitle()} ${prefix}¥${bill.amount}${if (selected) " 已选中" else " 未选中"}"
            holder.row.setOnClickListener {
                val adapterPos = holder.adapterPosition
                if (adapterPos == RecyclerView.NO_POSITION) return@setOnClickListener
                val current = filteredBills[adapterPos]
                if (selectedIds.contains(current.id)) {
                    selectedIds.remove(current.id)
                } else {
                    selectedIds.add(current.id)
                }
                notifyItemChanged(adapterPos)
                updateBillSelectionSummary()
            }
        }

        override fun getItemCount(): Int = filteredBills.size
    }
}
