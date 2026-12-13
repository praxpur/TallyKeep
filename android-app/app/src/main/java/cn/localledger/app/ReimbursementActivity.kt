package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Full-screen reimbursement manager supporting batch settlement and settings. */
class ReimbursementActivity : Activity() {
    private var ui: SettingsUi? = null
    private lateinit var root: LinearLayout
    private lateinit var contentArea: LinearLayout
    private lateinit var actionBar: LinearLayout
    private lateinit var selectAllCheck: MaterialCheckBox
    private lateinit var actionAmount: TextView
    private lateinit var actionSummary: TextView
    private lateinit var confirmButton: MaterialButton
    private var updatingSelectAll = false

    private var activeTab = 0 // 0 = 待报销, 1 = 已报销
    private val selectedIds = LinkedHashSet<String>()
    private var currentPending: List<ReimbursementStore.ReimburseBill> = ArrayList()

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)

        val sUi = SettingsUi.create(this)
        ui = sUi
        root = sUi.applyWindow()
        setContentView(root)

        val bar = sUi.toolbar("报销管理") { finish() }
        val markBtn = sUi.label("+ 标记", 13, onPrimaryContainer(), true)
        markBtn.background = sUi.shape(primaryContainer(), 18f)
        sUi.pad(markBtn, 12, 6, 12, 6)
        markBtn.setOnClickListener { showPickExpenseDialog() }
        val markLp = LinearLayout.LayoutParams(-2, -2)
        markLp.rightMargin = sUi.dp(4f)
        bar.addView(markBtn, markLp)

        val settingsBtn = ImageButton(this)
        settingsBtn.setImageResource(R.drawable.reference_ic_menu_setting)
        settingsBtn.imageTintList = ColorStateList.valueOf(sUi.text)
        settingsBtn.setBackgroundColor(Color.TRANSPARENT)
        settingsBtn.contentDescription = "报销设置"
        settingsBtn.setOnClickListener { ReimbursementSettings.show(this) }
        bar.addView(settingsBtn, LinearLayout.LayoutParams(sUi.dp(48f), sUi.dp(56f)))
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))

        contentArea = sUi.col()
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

    private fun buildActionBar(): LinearLayout {
        val sUi = ui!!
        val wrapper = sUi.col()
        val divider = View(this)
        divider.setBackgroundColor(Color.parseColor(if (sUi.dark) "#272A2F" else "#E1E2E8"))
        wrapper.addView(divider, LinearLayout.LayoutParams(-1, sUi.dp(1f)))

        val bar = sUi.row()
        bar.setBackgroundColor(Color.parseColor(if (sUi.dark) "#1D2024" else "#ECEEF4"))
        sUi.pad(bar, 16, 4, 16, 4)

        selectAllCheck = MaterialCheckBox(this)
        selectAllCheck.text = "全选"
        selectAllCheck.textSize = 14f
        selectAllCheck.setTextColor(sUi.text)
        selectAllCheck.buttonTintList = checkboxTint()
        selectAllCheck.setOnCheckedChangeListener { _, isChecked ->
            if (updatingSelectAll) return@setOnCheckedChangeListener
            selectedIds.clear()
            if (isChecked) {
                for (b in currentPending) {
                    selectedIds.add(b.billId)
                }
            }
            render()
        }
        bar.addView(selectAllCheck, LinearLayout.LayoutParams(0, -2, 1f))

        val amountCol = sUi.col()
        amountCol.gravity = Gravity.END
        actionAmount = sUi.label("¥0.00", 17, sUi.text, true)
        actionAmount.gravity = Gravity.END
        amountCol.addView(actionAmount)

        actionSummary = sUi.label("已选 0 笔", 11, sUi.muted, false)
        actionSummary.gravity = Gravity.END
        actionSummary.visibility = View.GONE
        sUi.pad(actionSummary, 0, 1, 0, 0)
        amountCol.addView(actionSummary)
        bar.addView(amountCol, LinearLayout.LayoutParams(-2, -2))

        confirmButton = MaterialButton(this)
        confirmButton.text = "报销"
        confirmButton.textSize = 14f
        confirmButton.cornerRadius = sUi.dp(20f)
        confirmButton.rippleColor = ColorStateList.valueOf(withAlpha(sUi.accent, 30))
        confirmButton.setOnClickListener { openConfirmDialog() }
        val btnLp = LinearLayout.LayoutParams(-2, -2)
        btnLp.leftMargin = sUi.dp(16f)
        btnLp.topMargin = sUi.dp(8f)
        btnLp.bottomMargin = sUi.dp(8f)
        bar.addView(confirmButton, btnLp)

        wrapper.addView(bar, LinearLayout.LayoutParams(-1, -2))
        return wrapper
    }

    private fun render() {
        val sUi = ui ?: return
        contentArea.removeAllViews()

        val summary: ReimbursementStore.Summary
        val pendingList: List<ReimbursementStore.ReimburseBill>
        val doneList: List<ReimbursementStore.ReimburseBill>
        val accountNames = LinkedHashMap<String, String>()
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            ReimbursementStore.ensure(db)
            summary = ReimbursementStore.summary(db)
            pendingList = ReimbursementStore.listBills(db, true)
            doneList = ReimbursementStore.listBills(db, false)
            db.rawQuery("SELECT id, name FROM asset_accounts", null).use { c ->
                while (c.moveToNext()) {
                    accountNames[c.getString(0)] = c.getString(1)
                }
            }
        } finally {
            ledger.close()
        }

        currentPending = pendingList
        val validPendingIds = LinkedHashSet<String>()
        for (b in pendingList) validPendingIds.add(b.billId)
        selectedIds.retainAll(validPendingIds)

        // Tabs directly under toolbar (matching bx_activity.xml)
        val tabs = sUi.row()
        val tabTitles = arrayOf("待报销 (${pendingList.size})", "已报销 (${doneList.size})")
        for (i in tabTitles.indices) {
            val tabIndex = i
            val tabCol = sUi.col()
            tabCol.gravity = Gravity.CENTER_HORIZONTAL
            val tabLabel = sUi.label(
                tabTitles[i],
                14,
                if (activeTab == tabIndex) sUi.accent else sUi.muted,
                activeTab == tabIndex
            )
            tabLabel.gravity = Gravity.CENTER
            tabCol.addView(tabLabel, LinearLayout.LayoutParams(-1, sUi.dp(44f)))
            val indicator = View(this)
            indicator.background = sUi.shape(sUi.accent, 2f)
            indicator.visibility = if (activeTab == tabIndex) View.VISIBLE else View.INVISIBLE
            tabCol.addView(indicator, LinearLayout.LayoutParams(sUi.dp(32f), sUi.dp(3f)))
            tabCol.setOnClickListener {
                if (activeTab != tabIndex) {
                    activeTab = tabIndex
                    render()
                }
            }
            tabs.addView(tabCol, LinearLayout.LayoutParams(0, -2, 1f))
        }
        contentArea.addView(tabs, LinearLayout.LayoutParams(-1, -2))

        val tabDivider = View(this)
        tabDivider.setBackgroundColor(Color.parseColor(if (sUi.dark) "#272A2F" else "#E1E2E8"))
        contentArea.addView(tabDivider, LinearLayout.LayoutParams(-1, sUi.dp(1f)))

        // List area
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        val listCol = sUi.col()
        sUi.pad(listCol, 12, 10, 12, 16)
        scroll.addView(listCol)
        contentArea.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Summary card inside scrollable content
        val summaryCard = sUi.row()
        summaryCard.background = sUi.segmentedShape(sUi.surface, 3)
        sUi.pad(summaryCard, 16, 14, 16, 14)
        val summaryLp = LinearLayout.LayoutParams(-1, -2)
        summaryLp.bottomMargin = sUi.dp(10f)

        val leftCol = sUi.col()
        leftCol.addView(sUi.label("待报销总额（${summary.pendingCount} 笔）", 12, sUi.muted, false))
        val pendingAmt = sUi.label("¥${formatMoney(summary.pendingTotal)}", 20, waitAmountColor(), true)
        sUi.pad(pendingAmt, 0, 4, 0, 0)
        leftCol.addView(pendingAmt)
        summaryCard.addView(leftCol, LinearLayout.LayoutParams(0, -2, 1f))

        val rightCol = sUi.col()
        rightCol.gravity = Gravity.END
        val doneLabel = sUi.label("已报销总额", 12, sUi.muted, false)
        doneLabel.gravity = Gravity.END
        rightCol.addView(doneLabel)
        val doneAmt = sUi.label("¥${formatMoney(summary.doneTotal)}", 20, amountGreen(), true)
        doneAmt.gravity = Gravity.END
        sUi.pad(doneAmt, 0, 4, 0, 0)
        rightCol.addView(doneAmt)
        summaryCard.addView(rightCol, LinearLayout.LayoutParams(0, -2, 1f))
        listCol.addView(summaryCard, summaryLp)

        if (activeTab == 0) {
            renderPendingList(listCol, pendingList)
            actionBar.visibility = if (pendingList.isEmpty()) View.GONE else View.VISIBLE
            updateActionBar()
        } else {
            renderDoneList(listCol, doneList, accountNames)
            actionBar.visibility = View.GONE
        }
    }

    private fun renderPendingList(
        listCol: LinearLayout,
        items: List<ReimbursementStore.ReimburseBill>
    ) {
        val sUi = ui!!
        if (items.isEmpty()) {
            listCol.addView(emptyView("当前账本没有待报销的数据\n点击右上角「+ 标记」将支出账单加入待报销"))
            return
        }

        val df = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
        for (i in items.indices) {
            val bill = items[i]
            val mode = if (items.size == 1) 3 else if (i == 0) 0 else if (i == items.size - 1) 2 else 1

            val row = sUi.row()
            row.background = sUi.segmentedShape(sUi.surface, mode)
            sUi.pad(row, 8, 12, 16, 12)

            val cb = MaterialCheckBox(this)
            cb.isChecked = selectedIds.contains(bill.billId)
            cb.buttonTintList = checkboxTint()
            cb.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) selectedIds.add(bill.billId)
                else selectedIds.remove(bill.billId)
                updateActionBar()
            }
            row.addView(cb)

            val info = sUi.col()
            val title = if (bill.merchant.isNotEmpty()) bill.merchant else bill.categoryName
            val titleView = sUi.label(title, 15, sUi.text, true)
            titleView.isSingleLine = true
            titleView.ellipsize = TextUtils.TruncateAt.END
            info.addView(titleView)

            val subText = "${bill.categoryName} · ${df.format(Date(bill.transactionTime))}" +
                if (bill.remarks.isEmpty()) "" else " · ${bill.remarks}"
            val subView = sUi.label(subText, 12, sUi.muted, false)
            subView.isSingleLine = true
            subView.ellipsize = TextUtils.TruncateAt.END
            sUi.pad(subView, 0, 3, 0, 0)
            info.addView(subView)

            val infoLp = LinearLayout.LayoutParams(0, -2, 1f)
            infoLp.leftMargin = sUi.dp(4f)
            infoLp.rightMargin = sUi.dp(8f)
            row.addView(info, infoLp)

            val amtView = sUi.label("¥${formatMoney(bill.amount)}", 15, amountRed(), true)
            row.addView(amtView)

            row.setOnClickListener { cb.isChecked = !cb.isChecked }
            row.setOnLongClickListener {
                confirmUnmarkPending(bill)
                true
            }

            val rowLp = LinearLayout.LayoutParams(-1, -2)
            rowLp.bottomMargin = sUi.dp(2f)
            listCol.addView(row, rowLp)
        }
    }

    private fun renderDoneList(
        listCol: LinearLayout,
        items: List<ReimbursementStore.ReimburseBill>,
        accountNames: Map<String, String>
    ) {
        val sUi = ui!!
        if (items.isEmpty()) {
            listCol.addView(emptyView("当前账本没有已报销的数据"))
            return
        }

        val df = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
        for (i in items.indices) {
            val bill = items[i]
            val mode = if (items.size == 1) 3 else if (i == 0) 0 else if (i == items.size - 1) 2 else 1

            val row = sUi.row()
            row.background = sUi.segmentedShape(sUi.surface, mode)
            sUi.pad(row, 16, 12, 16, 12)

            val info = sUi.col()
            val title = if (bill.merchant.isNotEmpty()) bill.merchant else bill.categoryName
            val titleView = sUi.label(title, 15, sUi.text, true)
            titleView.isSingleLine = true
            titleView.ellipsize = TextUtils.TruncateAt.END
            info.addView(titleView)

            val accName = if (bill.reimburseAccountId.isEmpty()) "" else (accountNames[bill.reimburseAccountId] ?: "")
            val reimbursedDate = if (bill.reimbursedAt > 0) df.format(Date(bill.reimbursedAt)) else ""
            val subText = "${bill.categoryName} · 消费 ${df.format(Date(bill.transactionTime))}" +
                (if (reimbursedDate.isEmpty()) "" else " · 到账 $reimbursedDate") +
                (if (accName.isEmpty()) "" else " · $accName") +
                if (bill.reimburseNote.isEmpty()) "" else " · ${bill.reimburseNote}"
            val subView = sUi.label(subText, 12, sUi.muted, false)
            sUi.pad(subView, 0, 3, 0, 0)
            info.addView(subView)

            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

            val green = amountGreen()
            val right = sUi.col()
            right.gravity = Gravity.END
            val amtView = sUi.label("¥${formatMoney(bill.amount)}", 15, green, true)
            amtView.gravity = Gravity.END
            right.addView(amtView)

            val badge = sUi.label("已报销", 11, green, true)
            badge.background = sUi.shape(withAlpha(green, 28), 8f)
            sUi.pad(badge, 6, 2, 6, 2)
            val bLp = LinearLayout.LayoutParams(-2, -2)
            bLp.topMargin = sUi.dp(4f)
            right.addView(badge, bLp)

            val rightLp = LinearLayout.LayoutParams(-2, -2)
            rightLp.leftMargin = sUi.dp(8f)
            row.addView(right, rightLp)

            val rowLp = LinearLayout.LayoutParams(-1, -2)
            rowLp.bottomMargin = sUi.dp(2f)
            listCol.addView(row, rowLp)
        }
    }

    private fun emptyView(message: String): View {
        val sUi = ui!!
        val box = sUi.col()
        box.gravity = Gravity.CENTER_HORIZONTAL
        sUi.pad(box, 24, 48, 24, 48)
        val lottie = LottieAnimationView(this)
        lottie.setAnimation("reference_puzzle.json")
        lottie.repeatCount = LottieDrawable.INFINITE
        lottie.playAnimation()
        box.addView(lottie, LinearLayout.LayoutParams(sUi.dp(180f), sUi.dp(180f)))
        sUi.gap(box, 12)
        val tv = sUi.label(message, 13, sUi.muted, false)
        tv.gravity = Gravity.CENTER
        box.addView(tv)
        return box
    }

    private fun updateActionBar() {
        val sUi = ui!!
        var selectedTotal = BigDecimal.ZERO
        var count = 0
        for (b in currentPending) {
            if (selectedIds.contains(b.billId)) {
                selectedTotal = selectedTotal.add(b.amount)
                count++
            }
        }
        updatingSelectAll = true
        selectAllCheck.isChecked = currentPending.isNotEmpty() && count == currentPending.size
        updatingSelectAll = false

        actionAmount.text = "¥${formatMoney(selectedTotal)}"
        if (count > 0) {
            actionSummary.text = "已选 $count 笔"
            actionSummary.visibility = View.VISIBLE
        } else {
            actionSummary.visibility = View.GONE
        }

        val enabled = count > 0
        confirmButton.isEnabled = enabled
        val bg = if (enabled) sUi.accent else Color.parseColor(if (sUi.dark) "#272A2F" else "#E6E8EE")
        val fg = if (enabled) (if (sUi.dark) Color.parseColor("#003258") else Color.WHITE) else sUi.muted
        confirmButton.backgroundTintList = ColorStateList.valueOf(bg)
        confirmButton.setTextColor(fg)
    }

    private fun primaryContainer(): Int = Color.parseColor(if (ui!!.dark) "#184974" else "#D1E4FF")
    private fun onPrimaryContainer(): Int = Color.parseColor(if (ui!!.dark) "#D1E4FF" else "#184974")
    private fun amountGreen(): Int = Color.parseColor(if (ui!!.dark) "#5DD4B1" else "#0D7A5F")
    private fun amountRed(): Int = Color.parseColor(if (ui!!.dark) "#FFB4AB" else "#BA1A1A")
    private fun waitAmountColor(): Int = Color.parseColor(if (ui!!.dark) "#FFB74D" else "#A45C00")

    private fun checkboxTint(): ColorStateList {
        val sUi = ui!!
        return ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(sUi.accent, sUi.muted)
        )
    }

    private fun openConfirmDialog() {
        val sUi = ui!!
        if (selectedIds.isEmpty()) {
            Toast.makeText(this, "请先勾选待报销账单", Toast.LENGTH_SHORT).show()
            return
        }

        var selectedTotal = BigDecimal.ZERO
        val targetIds = ArrayList<String>()
        for (b in currentPending) {
            if (selectedIds.contains(b.billId)) {
                selectedTotal = selectedTotal.add(b.amount)
                targetIds.add(b.billId)
            }
        }

        val accountIds = ArrayList<String>()
        val accountLabels = ArrayList<String>()
        accountIds.add("")
        accountLabels.add("不关联账户")
        val ledger = Ledger(this)
        try {
            ledger.readableDatabase.rawQuery(
                "SELECT id, name, account_group FROM asset_accounts ORDER BY sort_order, rowid",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    accountIds.add(c.getString(0))
                    accountLabels.add("${c.getString(1)} · ${c.getString(2)}")
                }
            }
        } finally {
            ledger.close()
        }

        val defaultAcc = ReimbursementSettings.getDefaultAccountId(this)
        var chosenAccountId = if (accountIds.contains(defaultAcc)) defaultAcc else ""
        val occurredCal = Calendar.getInstance()
        val df = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)

        val form = sUi.col()
        sUi.pad(form, 20, 8, 20, 4)

        form.addView(sUi.label("已选 ${targetIds.size} 笔，原消费合计 ¥${formatMoney(selectedTotal)}", 13, sUi.muted, false))
        sUi.gap(form, 10)

        form.addView(sUi.label("实收报销金额", 13, sUi.accent, true))
        val amountInput = EditText(this)
        amountInput.isSingleLine = true
        amountInput.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        amountInput.setText(selectedTotal.stripTrailingZeros().toPlainString())
        amountInput.setSelection(amountInput.text.length)
        form.addView(amountInput)
        sUi.gap(form, 10)

        form.addView(sUi.label("收款账户", 13, sUi.accent, true))
        val accountPicker = sUi.label("", 15, sUi.text, false)
        accountPicker.background = sUi.shape(sUi.surface, 12f)
        sUi.pad(accountPicker, 14, 12, 14, 12)
        val refreshAccText = Runnable {
            val idx = accountIds.indexOf(chosenAccountId)
            accountPicker.text = if (idx >= 0) "${accountLabels[idx]}  ›" else "不关联账户  ›"
        }
        refreshAccText.run()
        accountPicker.setOnClickListener {
            val checked = accountIds.indexOf(chosenAccountId).coerceAtLeast(0)
            MaterialAlertDialogBuilder(this)
                .setTitle("选择收款账户")
                .setSingleChoiceItems(accountLabels.toTypedArray(), checked) { d, which ->
                    chosenAccountId = accountIds[which]
                    refreshAccText.run()
                    d.dismiss()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        form.addView(accountPicker, LinearLayout.LayoutParams(-1, -2))
        sUi.gap(form, 10)

        form.addView(sUi.label("到账日期", 13, sUi.accent, true))
        val datePicker = sUi.label("${df.format(occurredCal.time)}  ›", 15, sUi.text, false)
        datePicker.background = sUi.shape(sUi.surface, 12f)
        sUi.pad(datePicker, 14, 12, 14, 12)
        datePicker.setOnClickListener {
            DatePickerDialog(
                this,
                { _, y, m, d ->
                    occurredCal.set(Calendar.YEAR, y)
                    occurredCal.set(Calendar.MONTH, m)
                    occurredCal.set(Calendar.DAY_OF_MONTH, d)
                    datePicker.text = "${df.format(occurredCal.time)}  ›"
                },
                occurredCal.get(Calendar.YEAR),
                occurredCal.get(Calendar.MONTH),
                occurredCal.get(Calendar.DAY_OF_MONTH)
            ).show()
        }
        form.addView(datePicker, LinearLayout.LayoutParams(-1, -2))
        sUi.gap(form, 10)

        form.addView(sUi.label("备注", 13, sUi.accent, true))
        val noteInput = EditText(this)
        noteInput.isSingleLine = true
        noteInput.hint = "选填，如 11月差旅报销"
        form.addView(noteInput)

        val scroll = ScrollView(this)
        scroll.addView(form)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("确认报销入账")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("确认报销", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1)?.setOnClickListener {
                try {
                    val received = MoneyValues.parse(amountInput.text.toString(), false)
                    if (received.signum() <= 0) {
                        throw IllegalArgumentException("实收报销金额必须大于零")
                    }
                    val writeLedger = Ledger(this)
                    try {
                        ReimbursementStore.confirmReimburse(
                            this,
                            writeLedger.writableDatabase,
                            targetIds,
                            received,
                            chosenAccountId,
                            occurredCal.timeInMillis,
                            noteInput.text.toString().trim()
                        )
                    } finally {
                        writeLedger.close()
                    }
                    selectedIds.clear()
                    LedgerWidgets.refreshAllAsync(this)
                    dialog.dismiss()
                    Toast.makeText(this, "报销入账成功", Toast.LENGTH_SHORT).show()
                    render()
                } catch (e: Exception) {
                    Toast.makeText(
                        this,
                        "报销失败：${e.message ?: "未知错误"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        dialog.show()
    }

    private fun confirmUnmarkPending(bill: ReimbursementStore.ReimburseBill) {
        MaterialAlertDialogBuilder(this)
            .setTitle("取消待报销")
            .setMessage("确定将这笔 ¥${formatMoney(bill.amount)} 的账单移出待报销吗？")
            .setNegativeButton("保留", null)
            .setPositiveButton("移出") { _, _ ->
                val ledger = Ledger(this)
                try {
                    ReimbursementStore.markPending(ledger.writableDatabase, bill.billId, false)
                    selectedIds.remove(bill.billId)
                    LedgerWidgets.refreshAllAsync(this)
                    render()
                } catch (e: Exception) {
                    Toast.makeText(this, "操作失败：${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    ledger.close()
                }
            }
            .show()
    }

    private fun showPickExpenseDialog() {
        val sUi = ui!!
        val candidateIds = ArrayList<String>()
        val candidateLabels = ArrayList<String>()
        val df = SimpleDateFormat("MM-dd", Locale.CHINA)

        val ledger = Ledger(this)
        try {
            val rdb = ledger.readableDatabase
            val categoryMap = CategoryStore.byId(rdb)
            rdb.rawQuery(
                "SELECT id, transaction_time, raw FROM bills ORDER BY transaction_time DESC LIMIT 80",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val time = c.getLong(1)
                    try {
                        val raw = JSONObject(c.getString(2))
                        if ("expenses" != raw.optString("transactionType")) continue
                        val status = raw.optString("reimburseStatus", "")
                        if (ReimbursementStore.STATUS_PENDING == status ||
                            ReimbursementStore.STATUS_DONE == status
                        ) {
                            continue
                        }
                        val merchant = raw.optString("merchant_name", raw.optString("merchantName", ""))
                        val catName = CategoryStore.displayName(categoryMap, raw.optString("category", "other"))
                        val title = if (merchant.isEmpty()) catName else merchant
                        val amt = raw.optString("amount", "0")
                        candidateIds.add(id)
                        candidateLabels.add("${df.format(Date(time))} · $title · ¥$amt")
                    } catch (_: Exception) {
                        // Skip malformed row.
                    }
                }
            }
        } finally {
            ledger.close()
        }

        if (candidateIds.isEmpty()) {
            sUi.notice("暂无可标记的近期支出账单")
            return
        }

        val checked = BooleanArray(candidateIds.size)
        MaterialAlertDialogBuilder(this)
            .setTitle("选择支出账单标记为待报销")
            .setMultiChoiceItems(candidateLabels.toTypedArray(), checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setNegativeButton("取消", null)
            .setPositiveButton("标记待报销") { _, _ ->
                var count = 0
                val writeLedger = Ledger(this)
                try {
                    val db = writeLedger.writableDatabase
                    db.beginTransaction()
                    try {
                        for (i in checked.indices) {
                            if (checked[i]) {
                                ReimbursementStore.markPending(db, candidateIds[i], true)
                                count++
                            }
                        }
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                } catch (e: Exception) {
                    Toast.makeText(this, "标记失败：${e.message}", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                } finally {
                    writeLedger.close()
                }
                if (count > 0) {
                    LedgerWidgets.refreshAllAsync(this)
                    Toast.makeText(this, "已标记 $count 笔为待报销", Toast.LENGTH_SHORT).show()
                    activeTab = 0
                    render()
                }
            }
            .show()
    }

    companion object {
        @JvmStatic
        fun start(context: Context) {
            val intent = Intent(context, ReimbursementActivity::class.java)
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

        private fun formatMoney(value: BigDecimal?): String {
            if (value == null) return "0.00"
            return value.setScale(2, RoundingMode.HALF_UP).toPlainString()
        }
    }
}
