package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 应收应付（对齐小星记账 detail.PreActivity）。
 *
 * 顶部两个页签「应收款 / 应付款」，列表按预计收付月份分组，可折叠、可整组勾选，底部「全选 / 合计 / 收款（付款）」批量结算。
 */
class PreActivity : Activity() {
    companion object {
        private const val TAB_RECEIVABLE = 0
        private const val TAB_PAYABLE = 1
        private const val FILTER_PENDING = 0
        private const val FILTER_DONE = 1
        private const val FILTER_ALL = 2

        @JvmStatic
        fun start(context: Context) {
            val intent = Intent(context, PreActivity::class.java)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }

        private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

        @JvmStatic
        fun formatMoney(value: BigDecimal?): String {
            if (value == null) return "0.00"
            return value.setScale(2, RoundingMode.HALF_UP).toPlainString()
        }

        private fun monthKey(time: Long): String {
            val c = Calendar.getInstance()
            c.timeInMillis = time
            return String.format(Locale.CHINA, "%04d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1)
        }

        @JvmStatic
        fun relativeTime(time: Long): String {
            val now = Calendar.getInstance()
            val then = Calendar.getInstance()
            then.timeInMillis = time
            val sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
            val sameDay = sameYear && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
            if (sameDay) {
                return "今天 ${SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(time))}"
            }
            if (sameYear) {
                return SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(time))
            }
            return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(time))
        }
    }

    private var ui: SettingsUi? = null
    private lateinit var root: LinearLayout
    private lateinit var contentArea: LinearLayout
    private lateinit var actionBar: LinearLayout
    private lateinit var selectAllCheck: MaterialCheckBox
    private lateinit var actionAmount: TextView
    private lateinit var actionSummary: TextView
    private lateinit var confirmButton: MaterialButton
    private var updatingSelectAll = false

    private var activeTab = TAB_RECEIVABLE
    private var statusFilter = FILTER_PENDING
    private val selectedIds = LinkedHashSet<String>()
    private val collapsedMonths = LinkedHashSet<String>()
    private var currentSelectable: MutableList<PreStore.Item> = ArrayList()

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        val settingsUi = SettingsUi.create(this)
        ui = settingsUi
        root = settingsUi.applyWindow()
        setContentView(root)

        val bar = settingsUi.toolbar("应收应付") { finish() }
        val addBtn = iconButton(R.drawable.reference_ic_action_add, "新增应收应付").apply {
            setOnClickListener { openEditor() }
        }
        bar.addView(addBtn, LinearLayout.LayoutParams(settingsUi.dp(48f), settingsUi.dp(56f)))
        val filterBtn = iconButton(R.drawable.reference_ic_action_filter, "筛选收付状态").apply {
            imageTintList = ColorStateList.valueOf(if (statusFilter == FILTER_ALL) settingsUi.accent else settingsUi.text)
            setOnClickListener { showStatusFilter(this) }
        }
        bar.addView(filterBtn, LinearLayout.LayoutParams(settingsUi.dp(48f), settingsUi.dp(56f)))
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))

        contentArea = settingsUi.col()
        root.addView(contentArea, LinearLayout.LayoutParams(-1, 0, 1f))

        actionBar = buildActionBar()
        root.addView(actionBar, LinearLayout.LayoutParams(-1, -2))

        render()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (ui != null) render()
    }

    private fun iconButton(res: Int, description: String): ImageButton {
        val settingsUi = ui!!
        return ImageButton(this).apply {
            setImageResource(res)
            imageTintList = ColorStateList.valueOf(settingsUi.text)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = description
        }
    }

    private fun buildActionBar(): LinearLayout {
        val settingsUi = ui!!
        val wrapper = settingsUi.col()
        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor(if (settingsUi.dark) "#272A2F" else "#E1E2E8"))
        }
        wrapper.addView(divider, LinearLayout.LayoutParams(-1, settingsUi.dp(1f)))

        val bar = settingsUi.row().apply {
            setBackgroundColor(Color.parseColor(if (settingsUi.dark) "#1D2024" else "#ECEEF4"))
        }
        settingsUi.pad(bar, 16, 4, 16, 4)

        selectAllCheck = MaterialCheckBox(this).apply {
            text = "全选"
            textSize = 14f
            setTextColor(settingsUi.text)
            buttonTintList = checkboxTint()
            setOnCheckedChangeListener { _, isChecked ->
                if (updatingSelectAll) return@setOnCheckedChangeListener
                selectedIds.clear()
                if (isChecked) {
                    for (item in currentSelectable) selectedIds.add(item.id)
                }
                render()
            }
        }
        bar.addView(selectAllCheck, LinearLayout.LayoutParams(0, -2, 1f))

        val amountCol = settingsUi.col().apply { gravity = Gravity.END }
        actionAmount = settingsUi.label("0.00", 17, settingsUi.text, true).apply { gravity = Gravity.END }
        amountCol.addView(actionAmount)
        actionSummary = settingsUi.label("已选 0 笔", 11, settingsUi.muted, false).apply {
            gravity = Gravity.END
            visibility = View.GONE
        }
        settingsUi.pad(actionSummary, 0, 1, 0, 0)
        amountCol.addView(actionSummary)
        bar.addView(amountCol, LinearLayout.LayoutParams(-2, -2))

        confirmButton = MaterialButton(this).apply {
            text = "收款"
            textSize = 14f
            isAllCaps = false
            cornerRadius = settingsUi.dp(20f)
            rippleColor = ColorStateList.valueOf(withAlpha(settingsUi.accent, 30))
            setOnClickListener { openSettle() }
        }
        val btnLp = LinearLayout.LayoutParams(-2, -2).apply {
            leftMargin = settingsUi.dp(16f)
            topMargin = settingsUi.dp(8f)
            bottomMargin = settingsUi.dp(8f)
        }
        bar.addView(confirmButton, btnLp)

        wrapper.addView(bar, LinearLayout.LayoutParams(-1, -2))
        return wrapper
    }

    private fun receivable(): Boolean = activeTab == TAB_RECEIVABLE

    private fun kind(): String = if (receivable()) PreStore.KIND_INCOME else PreStore.KIND_EXPENSE

    private fun render() {
        val settingsUi = ui ?: return
        contentArea.removeAllViews()
        val bookId = BookStore.getActiveBookId(this)
        val pending: List<PreStore.Item>
        val all: List<PreStore.Item>
        val accountNames = LinkedHashMap<String, String>()
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            PreStore.ensure(db)
            pending = PreStore.list(db, kind(), bookId, true)
            all = if (statusFilter == FILTER_PENDING) pending else PreStore.list(db, kind(), bookId, false)
            db.rawQuery("SELECT id, name FROM asset_accounts", null).use { c ->
                while (c.moveToNext()) accountNames[c.getString(0)] = c.getString(1)
            }
        } finally {
            ledger.close()
        }

        currentSelectable = ArrayList(pending)
        val valid = LinkedHashSet<String>()
        for (item in pending) valid.add(item.id)
        selectedIds.retainAll(valid)

        val shown = ArrayList<PreStore.Item>()
        for (item in all) {
            if (statusFilter == FILTER_PENDING && !item.pending()) continue
            if (statusFilter == FILTER_DONE && item.pending()) continue
            shown.add(item)
        }

        contentArea.addView(buildTabs(), LinearLayout.LayoutParams(-1, -2))
        val tabDivider = View(this).apply {
            setBackgroundColor(Color.parseColor(if (settingsUi.dark) "#272A2F" else "#E1E2E8"))
        }
        contentArea.addView(tabDivider, LinearLayout.LayoutParams(-1, settingsUi.dp(1f)))

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val listCol = settingsUi.col()
        settingsUi.pad(listCol, 12, 10, 12, 16)
        scroll.addView(listCol)
        contentArea.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        if (shown.isEmpty()) {
            listCol.addView(
                emptyView(
                    if (receivable()) "适用于记录未来应得的收入" else "适用于记录未来应付的支出",
                    "点右上角 + 记账时可以勾选「${if (receivable()) "应收款" else "应付款"}」"
                )
            )
        } else {
            renderGroups(listCol, shown, accountNames)
        }

        val showBar = statusFilter != FILTER_DONE && pending.isNotEmpty()
        actionBar.visibility = if (showBar) View.VISIBLE else View.GONE
        confirmButton.text = if (receivable()) "收款" else "付款"
        if (showBar) updateActionBar()
    }

    private fun buildTabs(): LinearLayout {
        val settingsUi = ui!!
        val tabs = settingsUi.row()
        val titles = arrayOf("应收款", "应付款")
        for (index in titles.indices) {
            val column = settingsUi.col().apply { gravity = Gravity.CENTER_HORIZONTAL }
            val label = settingsUi.label(
                titles[index],
                14,
                if (activeTab == index) settingsUi.accent else settingsUi.muted,
                activeTab == index
            ).apply { gravity = Gravity.CENTER }
            column.addView(label, LinearLayout.LayoutParams(-1, settingsUi.dp(44f)))
            val indicator = View(this).apply {
                background = settingsUi.shape(settingsUi.accent, 2f)
                visibility = if (activeTab == index) View.VISIBLE else View.INVISIBLE
            }
            column.addView(indicator, LinearLayout.LayoutParams(settingsUi.dp(32f), settingsUi.dp(3f)))
            column.setOnClickListener {
                if (activeTab != index) {
                    activeTab = index
                    selectedIds.clear()
                    render()
                }
            }
            tabs.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        }
        return tabs
    }

    private fun renderGroups(
        listCol: LinearLayout,
        items: List<PreStore.Item>,
        accountNames: Map<String, String>
    ) {
        val settingsUi = ui!!
        val groups = LinkedHashMap<String, MutableList<PreStore.Item>>()
        for (item in items) {
            val key = monthKey(item.expectedAt)
            groups.getOrPut(key) { ArrayList() }.add(item)
        }

        for ((month, bucket) in groups) {
            val collapseDefault = statusFilter == FILTER_PENDING
            val expanded = if (collapseDefault) !collapsedMonths.contains(month) else true

            var groupTotal = BigDecimal.ZERO
            for (item in bucket) groupTotal = groupTotal.add(item.amount)

            val header = settingsUi.row().apply {
                background = settingsUi.shape(settingsUi.surface, 16f)
            }
            settingsUi.pad(header, 8, 10, 14, 10)

            var selectedInGroup = 0
            var selectableInGroup = 0
            for (item in bucket) {
                if (!item.pending()) continue
                selectableInGroup++
                if (selectedIds.contains(item.id)) selectedInGroup++
            }
            val groupCheck = MaterialCheckBox(this).apply {
                buttonTintList = checkboxTint()
                isChecked = selectableInGroup > 0 && selectedInGroup == selectableInGroup
                isEnabled = selectableInGroup > 0
                setOnCheckedChangeListener { _, isChecked ->
                    for (item in bucket) {
                        if (!item.pending()) continue
                        if (isChecked) selectedIds.add(item.id) else selectedIds.remove(item.id)
                    }
                    render()
                }
            }
            header.addView(groupCheck)

            val monthLabel = settingsUi.label(month, 14, settingsUi.text, true)
            val mlp = LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = settingsUi.dp(4f) }
            header.addView(monthLabel, mlp)

            val total = settingsUi.label(
                formatMoney(groupTotal),
                14,
                if (receivable()) amountGreen() else amountRed(),
                true
            )
            header.addView(total)

            val chevron = ImageView(this).apply {
                setImageResource(R.drawable.reference_ic_menu_down)
                imageTintList = ColorStateList.valueOf(settingsUi.muted)
                rotation = if (expanded) 180f else 0f
            }
            val clp = LinearLayout.LayoutParams(settingsUi.dp(20f), settingsUi.dp(20f)).apply {
                leftMargin = settingsUi.dp(6f)
            }
            header.addView(chevron, clp)

            header.setOnClickListener {
                if (expanded) collapsedMonths.add(month) else collapsedMonths.remove(month)
                render()
            }

            val headerLp = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = settingsUi.dp(if (listCol.childCount == 0) 0f else 10f)
            }
            listCol.addView(header, headerLp)

            if (!expanded) continue

            for (item in bucket) {
                val row = settingsUi.row().apply {
                    background = settingsUi.shape(rowSurface(), 12f)
                }
                settingsUi.pad(row, 8, 10, 16, 10)

                if (item.pending()) {
                    val cb = MaterialCheckBox(this).apply {
                        isChecked = selectedIds.contains(item.id)
                        buttonTintList = checkboxTint()
                        setOnCheckedChangeListener { _, isChecked ->
                            if (isChecked) selectedIds.add(item.id) else selectedIds.remove(item.id)
                            updateActionBar()
                        }
                    }
                    row.addView(cb)
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(settingsUi.dp(24f), settingsUi.dp(24f)))
                }

                val info = settingsUi.col()
                val titleRow = settingsUi.row()
                val title = settingsUi.label(item.title(), 15, settingsUi.text, true).apply {
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                }
                titleRow.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
                if (!item.pending()) {
                    val green = amountGreen()
                    val badge = settingsUi.label(if (receivable()) "已收款" else "已付款", 11, green, true).apply {
                        background = settingsUi.shape(withAlpha(green, 28), 8f)
                    }
                    settingsUi.pad(badge, 6, 2, 6, 2)
                    titleRow.addView(badge)
                }
                info.addView(titleRow)

                val sub = settingsUi.label(relativeTime(item.expectedAt), 12, settingsUi.muted, false).apply {
                    isSingleLine = true
                }
                settingsUi.pad(sub, 0, 3, 0, 0)
                info.addView(sub)

                val infoLp = LinearLayout.LayoutParams(0, -2, 1f).apply {
                    leftMargin = settingsUi.dp(4f)
                    rightMargin = settingsUi.dp(8f)
                }
                row.addView(info, infoLp)

                val right = settingsUi.col().apply { gravity = Gravity.END }
                val amount = settingsUi.label(
                    formatMoney(item.amount),
                    15,
                    if (receivable()) amountGreen() else amountRed(),
                    true
                ).apply { gravity = Gravity.END }
                right.addView(amount)
                val accountName = if (item.accountId.isEmpty()) "" else (accountNames[item.accountId] ?: "")
                val acc = settingsUi.label(
                    if (accountName.isEmpty()) item.categoryName else accountName,
                    11,
                    settingsUi.muted,
                    false
                ).apply { gravity = Gravity.END }
                settingsUi.pad(acc, 0, 3, 0, 0)
                right.addView(acc)
                row.addView(right)

                if (item.pending()) {
                    row.setOnClickListener {
                        if (selectedIds.contains(item.id)) selectedIds.remove(item.id) else selectedIds.add(item.id)
                        render()
                    }
                    row.setOnLongClickListener {
                        showItemMenu(item)
                        true
                    }
                }

                val rowLp = LinearLayout.LayoutParams(-1, -2).apply { topMargin = settingsUi.dp(2f) }
                listCol.addView(row, rowLp)
            }
        }
    }

    private fun showItemMenu(item: PreStore.Item) {
        MaterialAlertDialogBuilder(this)
            .setTitle("${item.title()}  ${formatMoney(item.amount)}")
            .setItems(arrayOf("删除", "取消")) { _, which ->
                if (which != 0) return@setItems
                MaterialAlertDialogBuilder(this)
                    .setMessage("删除这笔${if (receivable()) "应收款" else "应付款"}？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("删除") { _, _ ->
                        val ledger = Ledger(this)
                        try {
                            PreStore.delete(ledger.writableDatabase, item.id)
                            selectedIds.remove(item.id)
                        } finally {
                            ledger.close()
                        }
                        Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show()
                        render()
                    }
                    .show()
            }
            .show()
    }

    private fun openEditor() {
        ManualEntry.showPre(this, { render() }, !receivable())
    }

    private fun showStatusFilter(filterBtn: ImageButton) {
        val settingsUi = ui ?: return
        val labels = arrayOf("待收付", "已收付", "全部")
        MaterialAlertDialogBuilder(this)
            .setTitle("收付状态")
            .setSingleChoiceItems(labels, statusFilter) { d, which ->
                statusFilter = which
                d.dismiss()
                filterBtn.imageTintList = ColorStateList.valueOf(
                    if (statusFilter == FILTER_ALL) settingsUi.accent else settingsUi.text
                )
                render()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun updateActionBar() {
        val settingsUi = ui ?: return
        var total = BigDecimal.ZERO
        var count = 0
        for (item in currentSelectable) {
            if (selectedIds.contains(item.id)) {
                total = total.add(item.amount)
                count++
            }
        }
        updatingSelectAll = true
        selectAllCheck.isChecked = currentSelectable.isNotEmpty() && count == currentSelectable.size
        updatingSelectAll = false

        actionAmount.text = formatMoney(total)
        if (count > 0) {
            actionSummary.text = "已选 $count 笔"
            actionSummary.visibility = View.VISIBLE
        } else {
            actionSummary.visibility = View.GONE
        }

        val enabled = count > 0
        confirmButton.isEnabled = enabled
        val bg = if (enabled) settingsUi.accent else Color.parseColor(if (settingsUi.dark) "#272A2F" else "#E6E8EE")
        val fg = if (enabled) (if (settingsUi.dark) Color.parseColor("#003258") else Color.WHITE) else settingsUi.muted
        confirmButton.backgroundTintList = ColorStateList.valueOf(bg)
        confirmButton.setTextColor(fg)
    }

    private fun openSettle() {
        val ids = ArrayList<String>()
        var total = BigDecimal.ZERO
        for (item in currentSelectable) {
            if (selectedIds.contains(item.id)) {
                ids.add(item.id)
                total = total.add(item.amount)
            }
        }
        if (ids.isEmpty()) {
            Toast.makeText(this, "请先勾选要收付款的记录", Toast.LENGTH_SHORT).show()
            return
        }
        PreSettleActivity.start(this, kind(), ids, if (ids.size == 1) total else null)
    }

    private fun emptyView(message: String, hint: String): View {
        val settingsUi = ui!!
        val box = settingsUi.col().apply { gravity = Gravity.CENTER_HORIZONTAL }
        settingsUi.pad(box, 24, 32, 24, 32)
        val lottie = LottieAnimationView(this).apply {
            setAnimation("reference_puzzle.json")
            repeatCount = LottieDrawable.INFINITE
            playAnimation()
        }
        box.addView(lottie, LinearLayout.LayoutParams(settingsUi.dp(160f), settingsUi.dp(160f)))
        settingsUi.gap(box, 8)
        val tv = settingsUi.label(message, 14, settingsUi.muted, false).apply { gravity = Gravity.CENTER }
        box.addView(tv)
        settingsUi.gap(box, 4)
        val tip = settingsUi.label(hint, 12, settingsUi.muted, false).apply { gravity = Gravity.CENTER }
        box.addView(tip)
        return box
    }

    private fun checkboxTint(): ColorStateList {
        val settingsUi = ui!!
        return ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(settingsUi.accent, settingsUi.muted)
        )
    }

    private fun amountGreen(): Int = Color.parseColor(if (ui?.dark == true) "#5DD4B1" else "#0D7A5F")

    private fun rowSurface(): Int = Color.parseColor(if (ui?.dark == true) "#1D2024" else "#FFFFFF")

    private fun amountRed(): Int = Color.parseColor(if (ui?.dark == true) "#FFB4AB" else "#BA1A1A")
}
