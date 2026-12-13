package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Full-screen loan management (借贷管理) supporting lend_out / borrow_in tracking,
 * account balance synchronization, and partial/full repayments.
 */
class LoansActivity : Activity() {
    companion object {
        private const val TAB_ALL = 0
        private const val TAB_LEND = 1
        private const val TAB_BORROW = 2
        private const val TAB_SETTLED = 3

        @JvmStatic
        fun start(context: Context) {
            context.startActivity(Intent(context, LoansActivity::class.java))
        }

        private fun withAlpha(color: Int, alpha: Int): Int =
            (color and 0x00FFFFFF) or (alpha shl 24)
    }

    private class AccountOption(
        val id: String,
        val name: String,
        val balance: String
    ) {
        override fun toString(): String =
            if (id.isEmpty()) name else "$name (¥$balance)"
    }

    private lateinit var ui: SettingsUi
    private lateinit var content: LinearLayout
    private var selectedTab = TAB_ALL

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)

        ui = SettingsUi.create(this)
        val root = ui.applyWindow()
        setContentView(root)

        val bar = ui.toolbar("借贷管理") { finish() }
        root.addView(bar)

        val stage = FrameLayout(this)
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))

        val scroll = ScrollView(this)
        content = ui.col()
        ui.pad(content, 12, 8, 12, 88)
        scroll.addView(content)
        stage.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        val primaryContainer = Color.parseColor(if (ui.dark) "#184974" else "#D1E4FF")
        val onPrimaryContainer = Color.parseColor(if (ui.dark) "#D1E4FF" else "#184974")
        val fab = ExtendedFloatingActionButton(this)
        fab.text = "新增借贷"
        fab.setIconResource(R.drawable.reference_ic_action_add)
        fab.iconTint = ColorStateList.valueOf(onPrimaryContainer)
        fab.setTextColor(onPrimaryContainer)
        fab.backgroundTintList = ColorStateList.valueOf(primaryContainer)
        fab.rippleColor = ColorStateList.valueOf(withAlpha(ui.accent, 30))
        fab.setOnClickListener { showCreateDialog() }
        val fabLp = FrameLayout.LayoutParams(-2, -2)
        fabLp.gravity = Gravity.BOTTOM or Gravity.END
        fabLp.setMargins(ui.dp(16f), ui.dp(16f), ui.dp(16f), ui.dp(16f))
        stage.addView(fab, fabLp)

        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (::ui.isInitialized) refresh()
    }

    private fun refresh() {
        content.removeAllViews()
        var summary: LoanStore.LoanSummary
        var loans: List<LoanStore.LoanRecord>
        var accountNames: Map<String, String>
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            LoanStore.ensure(db)
            summary = LoanStore.summary(db)
            loans = queryByTab(db, selectedTab)
            accountNames = loadAccountNames(db)
        } catch (ex: Exception) {
            Toast.makeText(
                this,
                "读取借贷记录失败：${ex.message ?: "未知错误"}",
                Toast.LENGTH_LONG
            ).show()
            summary = LoanStore.LoanSummary(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0)
            loans = emptyList()
            accountNames = emptyMap()
        } finally {
            ledger.close()
        }

        content.addView(buildSummaryCard(summary))
        ui.gap(content, 12)
        content.addView(buildTabs())
        ui.gap(content, 12)

        if (loans.isEmpty()) {
            val empty = ui.col()
            ui.pad(empty, 24, 36, 24, 36)
            empty.gravity = Gravity.CENTER_HORIZONTAL
            val lottie = LottieAnimationView(this)
            lottie.setAnimation("reference_puzzle.json")
            lottie.repeatCount = LottieDrawable.INFINITE
            lottie.playAnimation()
            empty.addView(lottie, LinearLayout.LayoutParams(ui.dp(180f), ui.dp(180f)))
            ui.gap(empty, 12)
            val emptyTitle = ui.label("暂无借贷记录", 14, ui.muted, false)
            emptyTitle.gravity = Gravity.CENTER
            empty.addView(emptyTitle)
            ui.gap(empty, 4)
            val emptySub = ui.label("点击右下角「新增借贷」开始记录", 12, ui.muted, false)
            emptySub.gravity = Gravity.CENTER
            empty.addView(emptySub)
            content.addView(empty)
            return
        }

        val count = loans.size
        for (i in 0 until count) {
            val loan = loans[i]
            val mode = if (count == 1) 3 else if (i == 0) 0 else if (i == count - 1) 2 else 1
            content.addView(buildLoanCard(loan, accountNames, mode))
            if (i + 1 < count) ui.gap(content, 2)
        }
    }

    private fun queryByTab(db: SQLiteDatabase, tab: Int): List<LoanStore.LoanRecord> = when (tab) {
        TAB_LEND -> LoanStore.listLoans(db, LoanStore.TYPE_LEND_OUT, LoanStore.STATUS_OPEN)
        TAB_BORROW -> LoanStore.listLoans(db, LoanStore.TYPE_BORROW_IN, LoanStore.STATUS_OPEN)
        TAB_SETTLED -> LoanStore.listLoans(db, "all", LoanStore.STATUS_SETTLED)
        else -> LoanStore.listLoans(db, "all", "all")
    }

    private fun buildSummaryCard(s: LoanStore.LoanSummary): View {
        val card = ui.col()
        card.background = ui.segmentedShape(ui.surface, 3)
        ui.pad(card, 16, 16, 16, 16)

        card.addView(ui.label("净借贷（应收 - 应付）", 12, ui.muted, false))
        ui.gap(card, 4)

        val netColor = when {
            s.netBalance.signum() > 0 -> positiveColor()
            s.netBalance.signum() < 0 -> negativeColor()
            else -> ui.text
        }
        val netPrefix = if (s.netBalance.signum() > 0) "+" else ""
        card.addView(ui.label("${netPrefix}¥${s.netBalance.toPlainString()}", 24, netColor, true))

        ui.gap(card, 14)
        val cols = ui.row()

        val left = ui.col()
        left.addView(ui.label("借出待收 (应收)", 12, ui.muted, false))
        ui.gap(left, 2)
        left.addView(ui.label("¥${s.receivable.toPlainString()}", 16, positiveColor(), true))
        cols.addView(left, LinearLayout.LayoutParams(0, -2, 1f))

        val right = ui.col()
        right.addView(ui.label("借入待还 (应付)", 12, ui.muted, false))
        ui.gap(right, 2)
        right.addView(ui.label("¥${s.payable.toPlainString()}", 16, negativeColor(), true))
        cols.addView(right, LinearLayout.LayoutParams(0, -2, 1f))

        card.addView(cols)
        return card
    }

    private fun buildTabs(): View {
        val row = ui.row()
        val primaryContainer = Color.parseColor(if (ui.dark) "#184974" else "#D1E4FF")
        val onPrimaryContainer = Color.parseColor(if (ui.dark) "#D1E4FF" else "#184974")
        val labels = arrayOf("全部", "借出", "借入", "已结清")
        for (i in labels.indices) {
            val active = selectedTab == i
            val chip = ui.label(labels[i], 13, if (active) onPrimaryContainer else ui.muted, active)
            chip.gravity = Gravity.CENTER
            chip.background = ui.shape(if (active) primaryContainer else ui.surface, 18f)
            ui.pad(chip, 10, 8, 10, 8)
            chip.setOnClickListener {
                if (selectedTab != i) {
                    selectedTab = i
                    refresh()
                }
            }
            val lp = LinearLayout.LayoutParams(0, -2, 1f)
            if (i + 1 < labels.size) lp.rightMargin = ui.dp(8f)
            row.addView(chip, lp)
        }
        return row
    }

    private fun buildLoanCard(
        loan: LoanStore.LoanRecord,
        accountNames: Map<String, String>,
        mode: Int
    ): View {
        val card = ui.col()
        card.background = ui.segmentedShape(ui.surface, mode)
        ui.pad(card, 16, 14, 16, 14)
        card.setOnClickListener { showDetailDialog(loan.id) }

        val top = ui.row()
        val lend = loan.isLendOut()
        val badgeColor = if (lend) positiveColor() else negativeColor()
        val typeBadge = ui.label(if (lend) "借出" else "借入", 11, badgeColor, true)
        typeBadge.background = ui.shape(withAlpha(badgeColor, 34), 8f)
        ui.pad(typeBadge, 8, 3, 8, 3)
        val badgeLp = LinearLayout.LayoutParams(-2, -2)
        badgeLp.rightMargin = ui.dp(8f)
        top.addView(typeBadge, badgeLp)

        val party = ui.label(loan.counterparty, 16, ui.text, true)
        top.addView(party, LinearLayout.LayoutParams(0, -2, 1f))

        val statusText = if (loan.isSettled()) "已结清" else if (lend) "待收" else "待还"
        val statusColor = if (loan.isSettled()) ui.muted else badgeColor
        val amountView = ui.label(
            if (loan.isSettled()) "已结清" else "$statusText ¥${loan.remainingAmount.toPlainString()}",
            15,
            statusColor,
            true
        )
        top.addView(amountView)
        card.addView(top)

        ui.gap(card, 8)
        val sub = StringBuilder()
        sub.append("本金 ¥").append(loan.principalAmount.toPlainString())
        if (loan.interestAmount.signum() > 0) {
            sub.append(" · 约定利息 ¥").append(loan.interestAmount.toPlainString())
        }
        sub.append(" · ").append(formatDate(loan.occurredAt))
        if (loan.dueAt > 0) {
            sub.append(" · 到期 ").append(formatDate(loan.dueAt))
        }
        card.addView(ui.label(sub.toString(), 12, ui.muted, false))

        val accName = if (loan.accountId.isEmpty()) "" else accountNames[loan.accountId]
        if (!accName.isNullOrEmpty() || loan.note.isNotEmpty()) {
            ui.gap(card, 4)
            val extra = StringBuilder()
            if (!accName.isNullOrEmpty()) {
                extra.append("账户: ").append(accName)
            }
            if (loan.note.isNotEmpty()) {
                if (extra.isNotEmpty()) extra.append(" · ")
                extra.append(loan.note)
            }
            card.addView(ui.label(extra.toString(), 12, ui.muted, false))
        }
        return card
    }

    private fun showCreateDialog() {
        val scroll = ScrollView(this)
        val form = ui.col()
        ui.pad(form, 20, 8, 20, 8)
        scroll.addView(form)

        val selectedType = arrayOf(LoanStore.TYPE_LEND_OUT)
        val typeRow = ui.row()
        val lendBtn = ui.label("借出 (别人欠我)", 13, ui.accent, true)
        val borrowBtn = ui.label("借入 (我欠别人)", 13, ui.muted, false)
        lendBtn.gravity = Gravity.CENTER
        borrowBtn.gravity = Gravity.CENTER
        val syncTypeUi = {
            val lend = LoanStore.TYPE_LEND_OUT == selectedType[0]
            lendBtn.setTextColor(if (lend) ui.accent else ui.muted)
            lendBtn.setTypeface(Typeface.DEFAULT, if (lend) Typeface.BOLD else Typeface.NORMAL)
            lendBtn.background = ui.shape(if (lend) ui.accentSoft else ui.surface, 12f)
            borrowBtn.setTextColor(if (!lend) ui.accent else ui.muted)
            borrowBtn.setTypeface(Typeface.DEFAULT, if (!lend) Typeface.BOLD else Typeface.NORMAL)
            borrowBtn.background = ui.shape(if (!lend) ui.accentSoft else ui.surface, 12f)
        }
        ui.pad(lendBtn, 10, 10, 10, 10)
        ui.pad(borrowBtn, 10, 10, 10, 10)
        lendBtn.setOnClickListener {
            selectedType[0] = LoanStore.TYPE_LEND_OUT
            syncTypeUi()
        }
        borrowBtn.setOnClickListener {
            selectedType[0] = LoanStore.TYPE_BORROW_IN
            syncTypeUi()
        }
        val lpLeft = LinearLayout.LayoutParams(0, -2, 1f)
        lpLeft.rightMargin = ui.dp(8f)
        typeRow.addView(lendBtn, lpLeft)
        typeRow.addView(borrowBtn, LinearLayout.LayoutParams(0, -2, 1f))
        syncTypeUi()
        form.addView(typeRow)

        ui.gap(form, 10)
        val partyInput = inputField(form, "往来对象（如：张三）", "", false)
        val principalInput = inputField(form, "本金金额", "", true)
        val interestInput = inputField(form, "约定利息（可选，默认 0）", "", true)

        val accounts = loadAccountOptions()
        form.addView(ui.label("关联账户（可选，同步调整余额）", 12, ui.muted, false))
        val accountSpinner = Spinner(this)
        accountSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, accounts)
        form.addView(accountSpinner)

        val occurredCal = Calendar.getInstance()
        val dueAt = longArrayOf(0L)
        ui.gap(form, 8)
        val occurredBtn = dateButton(form, "发生日期: ${formatDate(occurredCal.timeInMillis)}")
        occurredBtn.setOnClickListener {
            pickDate(
                occurredCal,
                { picked ->
                    occurredCal.timeInMillis = picked
                    occurredBtn.text = "发生日期: ${formatDate(picked)}"
                },
                null
            )
        }

        ui.gap(form, 6)
        val dueCal = Calendar.getInstance()
        val dueBtn = dateButton(form, "到期日期: 未设置（点击选择）")
        dueBtn.setOnClickListener {
            pickDate(
                dueCal,
                { picked ->
                    dueAt[0] = picked
                    dueCal.timeInMillis = picked
                    dueBtn.text = "到期日期: ${formatDate(picked)}（长按清除）"
                },
                {
                    dueAt[0] = 0L
                    dueBtn.text = "到期日期: 未设置（点击选择）"
                }
            )
        }
        dueBtn.setOnLongClickListener {
            dueAt[0] = 0L
            dueBtn.text = "到期日期: 未设置（点击选择）"
            true
        }

        ui.gap(form, 8)
        val noteInput = inputField(form, "备注（可选）", "", false)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("新增借贷")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    val party = partyInput.text.toString().trim()
                    val principal = MoneyValues.parse(principalInput.text.toString().trim(), false)
                    val interestRaw = interestInput.text.toString().trim()
                    val interest = if (interestRaw.isEmpty()) BigDecimal.ZERO else MoneyValues.parse(interestRaw, false)
                    val acc = accountSpinner.selectedItem as? AccountOption
                    val accountId = acc?.id ?: ""
                    val note = noteInput.text.toString().trim()

                    val ledger = Ledger(this)
                    try {
                        val db = ledger.writableDatabase
                        LoanStore.createLoan(
                            this,
                            db,
                            selectedType[0],
                            party,
                            principal,
                            interest,
                            accountId,
                            occurredCal.timeInMillis,
                            dueAt[0],
                            note,
                            accountId.isNotEmpty()
                        )
                    } finally {
                        ledger.close()
                    }
                    dialog.dismiss()
                    LedgerWidgets.refreshAllAsync(this)
                    refresh()
                    Toast.makeText(this, "已保存借贷记录", Toast.LENGTH_SHORT).show()
                } catch (ex: Exception) {
                    Toast.makeText(this, "保存失败：${ex.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }

    private fun showDetailDialog(loanId: String) {
        var loan: LoanStore.LoanRecord?
        var repayments: List<LoanStore.LoanRepayment>
        var accountNames: Map<String, String>
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            LoanStore.ensure(db)
            loan = LoanStore.getLoan(db, loanId)
            if (loan == null) {
                refresh()
                return
            }
            repayments = LoanStore.listRepayments(db, loanId)
            accountNames = loadAccountNames(db)
        } finally {
            ledger.close()
        }

        val currentLoan = loan!!
        val scroll = ScrollView(this)
        val body = ui.col()
        ui.pad(body, 20, 8, 20, 8)
        scroll.addView(body)

        val typeLabel = if (currentLoan.isLendOut()) "借出 (应收)" else "借入 (应付)"
        val statusLabel = if (currentLoan.isSettled()) "已结清" else "进行中"
        addDetailLine(body, "类型 / 状态", "$typeLabel · $statusLabel")
        addDetailLine(body, "往来对象", currentLoan.counterparty)
        addDetailLine(body, "本金", "¥${currentLoan.principalAmount.toPlainString()}")
        addDetailLine(
            body,
            if (currentLoan.isLendOut()) "待收余额" else "待还余额",
            "¥${currentLoan.remainingAmount.toPlainString()}"
        )
        if (currentLoan.interestAmount.signum() > 0) {
            addDetailLine(body, "约定利息", "¥${currentLoan.interestAmount.toPlainString()}")
        }
        addDetailLine(body, "发生日期", formatDate(currentLoan.occurredAt))
        if (currentLoan.dueAt > 0) {
            addDetailLine(body, "到期日期", formatDate(currentLoan.dueAt))
        }
        if (currentLoan.accountId.isNotEmpty()) {
            val name = accountNames[currentLoan.accountId]
            addDetailLine(body, "关联账户", name ?: currentLoan.accountId)
        }
        if (currentLoan.note.isNotEmpty()) {
            addDetailLine(body, "备注", currentLoan.note)
        }

        ui.gap(body, 10)
        body.addView(
            ui.label(
                "${if (currentLoan.isLendOut()) "收款记录" else "还款记录"} (${repayments.size})",
                13,
                ui.accent,
                true
            )
        )
        ui.gap(body, 6)

        if (repayments.isEmpty()) {
            body.addView(ui.label("暂无记录", 12, ui.muted, false))
        } else {
            for (r in repayments) {
                val item = ui.col()
                item.background = ui.shape(ui.surface, 10f)
                ui.pad(item, 12, 8, 12, 8)
                val title = formatDate(r.occurredAt) +
                    " · 本金 ¥" + r.amount.toPlainString() +
                    if (r.interestAmount.signum() > 0) " · 利息 ¥${r.interestAmount.toPlainString()}" else ""
                item.addView(ui.label(title, 13, ui.text, true))
                val acc = if (r.accountId.isEmpty()) "" else accountNames[r.accountId]
                if (!acc.isNullOrEmpty() || r.note.isNotEmpty()) {
                    val sub = StringBuilder()
                    if (!acc.isNullOrEmpty()) sub.append("账户: ").append(acc)
                    if (r.note.isNotEmpty()) {
                        if (sub.isNotEmpty()) sub.append(" · ")
                        sub.append(r.note)
                    }
                    item.addView(ui.label(sub.toString(), 11, ui.muted, false))
                }
                val lp = LinearLayout.LayoutParams(-1, -2)
                lp.bottomMargin = ui.dp(6f)
                body.addView(item, lp)
            }
        }

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(currentLoan.counterparty)
            .setView(scroll)
            .setNeutralButton("删除") { _, _ -> confirmDelete(currentLoan, repayments) }
            .setNegativeButton("关闭", null)

        if (!currentLoan.isSettled()) {
            val actionTitle = if (currentLoan.isLendOut()) "记一笔收款" else "记一笔还款"
            builder.setPositiveButton(actionTitle) { _, _ -> showRepaymentDialog(currentLoan) }
        }
        builder.show()
    }

    private fun showRepaymentDialog(loan: LoanStore.LoanRecord) {
        val scroll = ScrollView(this)
        val form = ui.col()
        ui.pad(form, 20, 8, 20, 8)
        scroll.addView(form)

        val actionLabel = if (loan.isLendOut()) "收款" else "还款"
        form.addView(
            ui.label(
                "当前${if (loan.isLendOut()) "待收" else "待还"}本金: ¥${loan.remainingAmount.toPlainString()}",
                13,
                ui.muted,
                false
            )
        )
        ui.gap(form, 8)

        val amountInput = inputField(form, "${actionLabel}本金", loan.remainingAmount.toPlainString(), true)
        val interestInput = inputField(form, "利息（可选，默认 0）", "", true)

        val accounts = loadAccountOptions()
        form.addView(ui.label("关联账户（可选，同步调整余额）", 12, ui.muted, false))
        val accountSpinner = Spinner(this)
        accountSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, accounts)
        if (loan.accountId.isNotEmpty()) {
            for (i in accounts.indices) {
                if (loan.accountId == accounts[i].id) {
                    accountSpinner.setSelection(i)
                    break
                }
            }
        }
        form.addView(accountSpinner)

        ui.gap(form, 8)
        val cal = Calendar.getInstance()
        val dateBtn = dateButton(form, "${actionLabel}日期: ${formatDate(cal.timeInMillis)}")
        dateBtn.setOnClickListener {
            pickDate(
                cal,
                { picked ->
                    cal.timeInMillis = picked
                    dateBtn.text = "${actionLabel}日期: ${formatDate(picked)}"
                },
                null
            )
        }

        ui.gap(form, 8)
        val noteInput = inputField(form, "备注（可选）", "", false)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("记一笔$actionLabel")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("确认", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    val amtRaw = amountInput.text.toString().trim()
                    val amount = if (amtRaw.isEmpty()) BigDecimal.ZERO else MoneyValues.parse(amtRaw, false)
                    val intRaw = interestInput.text.toString().trim()
                    val interest = if (intRaw.isEmpty()) BigDecimal.ZERO else MoneyValues.parse(intRaw, false)
                    val acc = accountSpinner.selectedItem as? AccountOption
                    val accountId = acc?.id ?: ""
                    val note = noteInput.text.toString().trim()

                    val ledger = Ledger(this)
                    try {
                        val db = ledger.writableDatabase
                        LoanStore.recordRepayment(
                            this,
                            db,
                            loan.id,
                            amount,
                            interest,
                            accountId,
                            cal.timeInMillis,
                            note,
                            accountId.isNotEmpty()
                        )
                    } finally {
                        ledger.close()
                    }
                    dialog.dismiss()
                    LedgerWidgets.refreshAllAsync(this)
                    refresh()
                    Toast.makeText(this, "已记录$actionLabel", Toast.LENGTH_SHORT).show()
                } catch (ex: Exception) {
                    Toast.makeText(this, "记录失败：${ex.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }

    private fun confirmDelete(loan: LoanStore.LoanRecord, repayments: List<LoanStore.LoanRepayment>) {
        var hasLinkedAccount = loan.accountId.isNotEmpty()
        if (!hasLinkedAccount) {
            for (r in repayments) {
                if (r.accountId.isNotEmpty()) {
                    hasLinkedAccount = true
                    break
                }
            }
        }

        val box = ui.col()
        ui.pad(box, 20, 8, 20, 4)
        box.addView(
            ui.label("确定删除「${loan.counterparty}」的借贷记录及其所有收还款记录吗？", 14, ui.text, false)
        )

        var reverseCheck: CheckBox? = null
        if (hasLinkedAccount) {
            ui.gap(box, 8)
            val cb = CheckBox(this)
            cb.text = "同时撤回关联账户余额变动"
            cb.isChecked = true
            cb.setTextColor(ui.text)
            cb.buttonTintList = ColorStateList.valueOf(ui.accent)
            box.addView(cb)
            reverseCheck = cb
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("删除借贷")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                val reverse = reverseCheck?.isChecked == true
                try {
                    val deleted: Boolean
                    val ledger = Ledger(this)
                    try {
                        deleted = LoanStore.deleteLoan(this, ledger.writableDatabase, loan.id, reverse)
                    } finally {
                        ledger.close()
                    }
                    refresh()
                    LedgerWidgets.refreshAllAsync(this)
                    Toast.makeText(
                        this,
                        if (deleted) "已删除" else "借贷记录已不存在",
                        Toast.LENGTH_SHORT
                    ).show()
                } catch (ex: Exception) {
                    Toast.makeText(
                        this,
                        "删除失败：${ex.message ?: "未知错误"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            .show()
    }

    private fun addDetailLine(parent: LinearLayout, label: String, value: String) {
        val row = ui.row()
        ui.pad(row, 0, 4, 0, 4)
        val left = ui.label(label, 13, ui.muted, false)
        row.addView(left, LinearLayout.LayoutParams(ui.dp(92f), -2))
        val right = ui.label(value, 14, ui.text, false)
        row.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        parent.addView(row)
    }

    private fun inputField(parent: LinearLayout, hint: String, value: String, decimal: Boolean): EditText {
        val e = EditText(this)
        e.setSingleLine(true)
        e.hint = hint
        e.setText(value)
        e.setTextColor(ui.text)
        e.setHintTextColor(ui.muted)
        if (decimal) {
            e.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = ui.dp(8f)
        parent.addView(e, lp)
        return e
    }

    private fun dateButton(parent: LinearLayout, text: String): TextView {
        val btn = ui.label(text, 13, ui.accent, true)
        btn.background = ui.shape(ui.surface, 10f)
        ui.pad(btn, 12, 10, 12, 10)
        parent.addView(btn, LinearLayout.LayoutParams(-1, -2))
        return btn
    }

    private fun pickDate(current: Calendar, onPicked: (Long) -> Unit, onClear: (() -> Unit)?) {
        val picker = DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                val next = Calendar.getInstance()
                next.set(year, month, dayOfMonth, 12, 0, 0)
                next.set(Calendar.MILLISECOND, 0)
                onPicked(next.timeInMillis)
            },
            current.get(Calendar.YEAR),
            current.get(Calendar.MONTH),
            current.get(Calendar.DAY_OF_MONTH)
        )
        if (onClear != null) {
            picker.setButton(DatePickerDialog.BUTTON_NEUTRAL, "清除") { _, _ -> onClear() }
        }
        picker.show()
    }

    private fun loadAccountOptions(): List<AccountOption> {
        val options = ArrayList<AccountOption>()
        options.add(AccountOption("", "不关联账户", "0.00"))
        val ledger = Ledger(this)
        try {
            val db = ledger.readableDatabase
            db.rawQuery("SELECT id,name,balance FROM asset_accounts ORDER BY sort_order ASC, rowid ASC", null).use { c ->
                while (c.moveToNext()) {
                    options.add(AccountOption(c.getString(0), c.getString(1), c.getString(2)))
                }
            }
        } catch (_: Exception) {
        } finally {
            ledger.close()
        }
        return options
    }

    private fun loadAccountNames(db: SQLiteDatabase): Map<String, String> {
        val names = HashMap<String, String>()
        try {
            db.rawQuery("SELECT id,name FROM asset_accounts", null).use { c ->
                while (c.moveToNext()) {
                    names[c.getString(0)] = c.getString(1)
                }
            }
        } catch (_: Exception) {
        }
        return names
    }

    private fun formatDate(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(millis))

    private fun positiveColor(): Int = Color.parseColor(if (ui.dark) "#5DD4B1" else "#0D7A5F")

    private fun negativeColor(): Int = Color.parseColor(if (ui.dark) "#FFB4AB" else "#BA1A1A")
}
