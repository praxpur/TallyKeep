package cn.localledger.app

import android.app.Activity
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.LinkedHashMap
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Budget detail screen aligned with 小星记账's budget_detail_header.xml:
 * centered summary card, 3 action buttons (编辑/转移/报表), 2 metric cards,
 * transfer records, and clickable matching bills.
 */
object BudgetDetailScreen {
    interface Listener {
        fun onEdit(budget: BudgetStore.Budget)
        fun onTransfer(budget: BudgetStore.Budget)
        fun onRefreshRequested()
        fun onBack()
    }

    @JvmStatic
    fun build(activity: Activity, ui: SettingsUi, budgetId: String, listener: Listener): View {
        val root = ui.col()
        root.setBackgroundColor(ui.background)

        val b: BudgetStore.Budget
        val bills: List<JSONObject>
        val transfers: List<BudgetStore.TransferRecord>
        val accountNames: Map<String, String>
        val ledger = Ledger(activity)
        try {
            val db = ledger.writableDatabase
            b = BudgetStore.read(db, budgetId)
            bills = BudgetStore.listMatchingBills(db, b)
            transfers = BudgetStore.listTransfers(db, budgetId)
            accountNames = BudgetStore.accountNames(db)
        } catch (e: Exception) {
            root.addView(ui.toolbar("预算详情") { listener.onBack() })
            ui.pad(root, 20, 20, 20, 20)
            root.addView(ui.label("读取预算详情失败：" + e.message, 14, BudgetUiKit.errorColor(ui), false))
            return root
        } finally {
            ledger.close()
        }

        val detailTitle = if (BudgetStore.KIND_EXPENSES == b.kind) "预算详情" else "目标详情"
        val bar = buildDetailToolbar(activity, ui, detailTitle, b, listener)
        root.addView(bar)

        val scroll = ScrollView(activity)
        scroll.isFillViewport = true
        val body = ui.col()
        ui.pad(body, 12, 8, 12, 28)
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        body.addView(buildSummaryCard(activity, ui, b, bills, accountNames, listener))
        ui.gap(body, 10)
        body.addView(buildMetricCardsRow(ui, b))

        if (transfers.isNotEmpty()) {
            ui.gap(body, 10)
            body.addView(ui.sectionTitle("额度转移记录"))
            body.addView(buildTransferRecordsCard(ui, b, transfers))
        }

        ui.gap(body, 10)
        body.addView(ui.sectionTitle("本期相关明细（${bills.size} 笔）"))
        body.addView(buildBillsSection(activity, ui, bills, accountNames, listener))

        return root
    }

    private fun buildDetailToolbar(
        activity: Activity,
        ui: SettingsUi,
        title: String,
        b: BudgetStore.Budget,
        listener: Listener
    ): LinearLayout {
        val bar = ui.row()
        bar.minimumHeight = ui.dp(56f)
        bar.gravity = Gravity.CENTER_VERTICAL
        ui.pad(bar, 4, 4, 8, 4)

        val back = ImageView(activity)
        back.setImageResource(R.drawable.setting_ref_ic_action_back)
        back.imageTintList = ColorStateList.valueOf(ui.text)
        back.contentDescription = "返回"
        val bp = ui.dp(12f)
        back.setPadding(bp, bp, bp, bp)
        back.setOnClickListener { listener.onBack() }
        bar.addView(back, LinearLayout.LayoutParams(ui.dp(48f), ui.dp(48f)))

        val tvTitle = ui.label(title, 18, ui.text, false)
        val tlp = LinearLayout.LayoutParams(0, -2, 1f)
        tlp.leftMargin = ui.dp(8f)
        bar.addView(tvTitle, tlp)

        val editBtn = ImageView(activity)
        editBtn.setImageResource(R.drawable.setting_ref_ic_pencil_outline)
        editBtn.imageTintList = ColorStateList.valueOf(ui.text)
        editBtn.contentDescription = "编辑"
        editBtn.setPadding(bp, bp, bp, bp)
        editBtn.setOnClickListener { listener.onEdit(b) }
        bar.addView(editBtn, LinearLayout.LayoutParams(ui.dp(44f), ui.dp(48f)))

        val moreBtn = ImageView(activity)
        moreBtn.setImageResource(R.drawable.account_ref_more)
        moreBtn.imageTintList = ColorStateList.valueOf(ui.text)
        moreBtn.contentDescription = "更多"
        moreBtn.setPadding(bp, bp, bp, bp)
        moreBtn.setOnClickListener { v ->
            val menu = PopupMenu(activity, v)
            menu.menu.add(0, 1, 0, "复制到下个周期" + if (b.carryOver) "（自动结转）" else "")
            menu.menu.add(0, 2, 1, if (b.showHome) "取消首页显示" else "在应用首页显示")
            menu.menu.add(0, 3, 2, if (b.hidden) "取消隐藏" else "隐藏")
            menu.menu.add(0, 4, 3, "删除")
            menu.setOnMenuItemClickListener { item ->
                handleMoreAction(activity, b, item.itemId, listener)
                true
            }
            menu.show()
        }
        bar.addView(moreBtn, LinearLayout.LayoutParams(ui.dp(44f), ui.dp(48f)))
        return bar
    }

    private fun handleMoreAction(
        activity: Activity,
        b: BudgetStore.Budget,
        actionId: Int,
        listener: Listener
    ) {
        try {
            when (actionId) {
                1 -> {
                    BudgetStore.copyToNextPeriod(activity, b)
                    Toast.makeText(activity, "已复制到下个周期", Toast.LENGTH_SHORT).show()
                    listener.onRefreshRequested()
                }
                2, 3 -> {
                    val spec = b.toSpec()
                    if (actionId == 2) spec.showHome = !b.showHome
                    if (actionId == 3) spec.hidden = !b.hidden
                    BudgetStore.edit(activity, b, spec)
                    Toast.makeText(activity, "已更新设置", Toast.LENGTH_SHORT).show()
                    listener.onRefreshRequested()
                }
                4 -> {
                    MaterialAlertDialogBuilder(activity)
                        .setTitle("确认删除？")
                        .setMessage("确定删除「${b.name}」？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除") { _, _ ->
                            try {
                                BudgetStore.delete(activity, b)
                                Toast.makeText(activity, "已删除", Toast.LENGTH_SHORT).show()
                                listener.onBack()
                            } catch (e: Exception) {
                                Toast.makeText(activity, "删除失败：" + e.message, Toast.LENGTH_LONG).show()
                            }
                        }
                        .show()
                }
            }
        } catch (e: Exception) {
            Toast.makeText(activity, e.message, Toast.LENGTH_LONG).show()
        }
    }

    private fun buildSummaryCard(
        activity: Activity,
        ui: SettingsUi,
        b: BudgetStore.Budget,
        bills: List<JSONObject>,
        accountNames: Map<String, String>,
        listener: Listener
    ): View {
        val card = ui.col()
        card.background = ui.segmentedShape(BudgetUiKit.cardSurface(ui), 3)
        ui.pad(card, 16, 16, 16, 16)

        val top = ui.row()
        top.gravity = Gravity.CENTER_VERTICAL
        val categoryMap = BudgetUiKit.loadCategoryMap(activity)
        val iconColor = BudgetUiKit.resolveIconColor(b, ui)
        val icon = BudgetUiKit.makeCircleIcon(
            activity, ui, BudgetUiKit.resolveIconRes(categoryMap, b), iconColor, 36, 7
        )
        top.addView(icon, LinearLayout.LayoutParams(ui.dp(36f), ui.dp(36f)))

        val titleCol = ui.col()
        val tlp = LinearLayout.LayoutParams(0, -2, 1f)
        tlp.leftMargin = ui.dp(12f)
        val titleLine = ui.row()
        titleLine.gravity = Gravity.CENTER_VERTICAL
        titleLine.addView(ui.label(b.name, 16, ui.text, true))
        if (b.showHome) {
            val homeBadge = ImageView(activity)
            homeBadge.setImageResource(R.drawable.reference_ic_home)
            homeBadge.imageTintList = ColorStateList.valueOf(ui.accent)
            val hlp = LinearLayout.LayoutParams(ui.dp(14f), ui.dp(14f))
            hlp.leftMargin = ui.dp(6f)
            titleLine.addView(homeBadge, hlp)
        }
        titleCol.addView(titleLine)

        val range = b.periodRange()
        val sub = BudgetStore.periodLabel(b.periodType, b.kind) +
            " · " +
            range.formatRange(true) +
            "\n" +
            b.scopeWithLookups(categoryMap, accountNames)
        titleCol.addView(ui.label(sub, 12, ui.muted, false))
        top.addView(titleCol, tlp)
        card.addView(top)

        ui.gap(card, 16)

        val remaining = b.remaining()
        val statusTitle: String
        val amountColor: Int
        var displayAmount = remaining.abs()
        if (BudgetStore.KIND_EXPENSES == b.kind) {
            val over = b.overspent()
            statusTitle = if (over) "已超支" else "剩余预算"
            amountColor = if (over) BudgetUiKit.errorColor(ui) else ui.text
        } else {
            val done = b.reached()
            statusTitle = if (done) "已超额达成" else "距离目标还差"
            amountColor = if (done) BudgetUiKit.okColor(ui) else ui.text
            if (done) displayAmount = b.actual().subtract(b.goal())
        }

        val tvStatus = ui.label(statusTitle, 13, ui.muted, false)
        tvStatus.gravity = Gravity.CENTER
        card.addView(tvStatus, LinearLayout.LayoutParams(-1, -2))

        val tvBig = ui.label(BudgetUiKit.signedYuan(displayAmount), 32, amountColor, true)
        tvBig.gravity = Gravity.CENTER
        val blp = LinearLayout.LayoutParams(-1, -2)
        blp.topMargin = ui.dp(4f)
        card.addView(tvBig, blp)

        if (b.carried.signum() != 0 || b.adjustment.signum() != 0) {
            val tvNote = ui.label(
                "基础 " +
                    BudgetUiKit.signedYuan(b.base) +
                    " · 结转 " +
                    BudgetUiKit.signedDeltaYuan(b.carried) +
                    " · 转移 " +
                    BudgetUiKit.signedDeltaYuan(b.adjustment),
                11,
                ui.muted,
                false
            )
            tvNote.gravity = Gravity.CENTER
            val nlp = LinearLayout.LayoutParams(-1, -2)
            nlp.topMargin = ui.dp(4f)
            card.addView(tvNote, nlp)
        }

        ui.gap(card, 12)

        val pctRow = ui.row()
        pctRow.gravity = Gravity.CENTER_VERTICAL
        pctRow.addView(
            ui.label(
                "时间进度 " + (range.paceFraction(LocalDate.now()) * 100f).roundToInt() + "%",
                11,
                ui.muted,
                false
            ),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        pctRow.addView(
            ui.label(
                (if (BudgetStore.KIND_EXPENSES == b.kind) "已用 " else "已达成 ") +
                    b.percent().toPlainString() +
                    "%",
                12,
                amountColor,
                true
            )
        )
        card.addView(pctRow)

        ui.gap(card, 4)
        val fillColor = when {
            b.overspent() -> BudgetUiKit.errorColor(ui)
            b.reached() -> BudgetUiKit.okColor(ui)
            else -> ui.accent
        }
        val progress = BudgetProgressView(activity, BudgetUiKit.trackColor(ui), fillColor, ui.text)
        progress.setValues(b.progressPermille(), range.paceFraction(LocalDate.now()))
        card.addView(progress, LinearLayout.LayoutParams(-1, ui.dp(14f)))

        ui.gap(card, 16)

        val btnRow = ui.row()
        btnRow.addView(
            outlinedActionBtn(
                activity, ui, "编辑", R.drawable.setting_ref_ic_pencil_outline
            ) { listener.onEdit(b) },
            weightedMargin(ui, true)
        )
        btnRow.addView(
            outlinedActionBtn(
                activity, ui, "转移", R.drawable.budget_ic_swap_arrow
            ) { listener.onTransfer(b) },
            weightedMargin(ui, true)
        )
        btnRow.addView(
            outlinedActionBtn(
                activity, ui, "报表", R.drawable.setting_ref_ic_chart_outline
            ) { showBreakdownDialog(activity, ui, b, bills) },
            weightedMargin(ui, false)
        )
        card.addView(btnRow)

        return card
    }

    private fun weightedMargin(ui: SettingsUi, rightGap: Boolean): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(0, -2, 1f)
        if (rightGap) lp.rightMargin = ui.dp(12f)
        return lp
    }

    private fun outlinedActionBtn(
        activity: Activity,
        ui: SettingsUi,
        text: String,
        iconRes: Int,
        onClick: () -> Unit
    ): MaterialButton {
        val btn = MaterialButton(
            activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
        )
        btn.text = text
        btn.textSize = 13f
        btn.setIconResource(iconRes)
        btn.iconSize = ui.dp(18f)
        btn.iconPadding = ui.dp(6f)
        btn.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        BudgetUiKit.styleOutlinedButton(btn, ui, ui.text, BudgetUiKit.outlineVariantColor(ui))
        btn.cornerRadius = ui.dp(20f)
        btn.insetTop = 0
        btn.insetBottom = 0
        btn.minimumHeight = ui.dp(40f)
        btn.setOnClickListener { onClick() }
        return btn
    }

    private fun buildMetricCardsRow(ui: SettingsUi, b: BudgetStore.Budget): View {
        val row = ui.row()
        val cardBg = BudgetUiKit.cardSurface(ui)

        val left = ui.col()
        left.minimumHeight = ui.dp(96f)
        left.gravity = Gravity.CENTER
        left.background = ui.segmentedShape(cardBg, 3)
        ui.pad(left, 12, 10, 12, 10)
        val leftTitle = ui.label(
            if (BudgetStore.KIND_EXPENSES == b.kind) "总预算" else "目标金额",
            13, ui.muted, false
        )
        leftTitle.gravity = Gravity.CENTER
        left.addView(leftTitle)
        val tvGoal = ui.label(BudgetUiKit.signedYuan(b.goal()), 16, ui.text, true)
        tvGoal.gravity = Gravity.CENTER
        val glp = LinearLayout.LayoutParams(-2, -2)
        glp.topMargin = ui.dp(4f)
        left.addView(tvGoal, glp)
        val leftSub = ui.label("日均 " + BudgetUiKit.signedYuan(b.dailyBudget()), 11, ui.muted, false)
        leftSub.gravity = Gravity.CENTER
        left.addView(leftSub)

        val right = ui.col()
        right.minimumHeight = ui.dp(96f)
        right.gravity = Gravity.CENTER
        right.background = ui.segmentedShape(cardBg, 3)
        ui.pad(right, 12, 10, 12, 10)
        val actualTitle = when (b.kind) {
            BudgetStore.KIND_EXPENSES -> "已支出"
            BudgetStore.KIND_INCOME -> "已收入"
            else -> "当前结余"
        }
        val rightTitle = ui.label(actualTitle, 13, ui.muted, false)
        rightTitle.gravity = Gravity.CENTER
        right.addView(rightTitle)
        val tvActual = ui.label(BudgetUiKit.signedYuan(b.actual()), 16, ui.text, true)
        tvActual.gravity = Gravity.CENTER
        right.addView(tvActual, glp)
        val remDaily = b.remainingDailyAvg(LocalDate.now())
        val subRight = if (BudgetStore.KIND_EXPENSES == b.kind) {
            "剩余日均 " + BudgetUiKit.signedYuan(remDaily.max(BigDecimal.ZERO))
        } else {
            "日均待完成 " + BudgetUiKit.signedYuan(remDaily.max(BigDecimal.ZERO))
        }
        val rightSub = ui.label(subRight, 11, ui.muted, false)
        rightSub.gravity = Gravity.CENTER
        right.addView(rightSub)

        val llp = LinearLayout.LayoutParams(0, -2, 1f)
        llp.rightMargin = ui.dp(8f)
        row.addView(left, llp)
        row.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        return row
    }

    private fun buildTransferRecordsCard(
        ui: SettingsUi,
        b: BudgetStore.Budget,
        transfers: List<BudgetStore.TransferRecord>
    ): View {
        val stack = ui.col()
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
        val cardBg = BudgetUiKit.cardSurface(ui)

        for (i in transfers.indices) {
            val r = transfers[i]
            val incoming = b.id == r.toId
            val mode = if (transfers.size == 1) 3 else if (i == 0) 0 else if (i == transfers.size - 1) 2 else 1

            val row = ui.row()
            row.minimumHeight = ui.dp(54f)
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = ui.segmentedShape(cardBg, mode)
            ui.pad(row, 16, 10, 16, 10)

            val info = ui.col()
            val title = if (incoming) "从「${r.fromName}」转入" else "转出至「${r.toName}」"
            info.addView(ui.label(title, 14, ui.text, false))
            info.addView(ui.label(fmt.format(Date(r.createdAt)), 12, ui.muted, false))
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

            val amtText = (if (incoming) "+" else "-") + BudgetUiKit.signedYuan(r.amount)
            val amtColor = if (incoming) BudgetUiKit.okColor(ui) else BudgetUiKit.errorColor(ui)
            row.addView(ui.label(amtText, 14, amtColor, true))

            stack.addView(row)
            if (i < transfers.size - 1) ui.gap(stack, 2)
        }
        return stack
    }

    private fun buildBillsSection(
        activity: Activity,
        ui: SettingsUi,
        bills: List<JSONObject>,
        accountNames: Map<String, String>,
        listener: Listener
    ): View {
        if (bills.isEmpty()) {
            val empty = ui.col()
            empty.background = ui.segmentedShape(BudgetUiKit.cardSurface(ui), 3)
            ui.pad(empty, 16, 20, 16, 20)
            val tv = ui.label("本周期暂无关联人民币账单", 13, ui.muted, false)
            tv.gravity = Gravity.CENTER
            empty.addView(tv, LinearLayout.LayoutParams(-1, -2))
            return empty
        }

        val stack = ui.col()
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
        val cardBg = BudgetUiKit.cardSurface(ui)
        val categoryMap = BudgetUiKit.loadCategoryMap(activity)

        for (i in bills.indices) {
            val bill = bills[i]
            val mode = if (bills.size == 1) 3 else if (i == 0) 0 else if (i == bills.size - 1) 2 else 1

            val row = ui.row()
            row.minimumHeight = ui.dp(58f)
            row.gravity = Gravity.CENTER_VERTICAL
            row.background = ui.segmentedShape(cardBg, mode)
            ui.pad(row, 14, 10, 14, 10)

            val isIncome = "income" == bill.optString("transactionType")
            val isRefund = BillAccounting.refund(bill)
            val cat = bill.optString("category", "other")
            val catDisplay = CategoryStore.displayName(categoryMap, cat)
            val iconTint = if (isIncome) BudgetUiKit.okColor(ui) else ui.accent
            val iv = BudgetUiKit.makeCircleIcon(
                activity,
                ui,
                CategoryStore.iconResource(categoryMap, cat, isIncome),
                iconTint,
                32,
                6
            )
            row.addView(iv, LinearLayout.LayoutParams(ui.dp(32f), ui.dp(32f)))

            val info = ui.col()
            val ilp = LinearLayout.LayoutParams(0, -2, 1f)
            ilp.leftMargin = ui.dp(10f)
            val merchant = bill.optString("merchant_name", "").trim()
            val remark = bill.optString("remarks", "").trim()
            val title = (if (isRefund) "[退款] " else "") +
                merchant.ifEmpty { remark.ifEmpty { catDisplay } }
            info.addView(ui.label(title, 14, ui.text, false))

            val accName = accountNames[bill.optString("accountId", "")] ?: ""
            val timeStr = fmt.format(Date(bill.optLong("transactionTime", 0L)))
            val sub = catDisplay + (if (accName.isEmpty()) "" else " · $accName") + " · " + timeStr
            info.addView(ui.label(sub, 11, ui.muted, false))
            row.addView(info, ilp)

            val signed = if (isIncome) BillAccounting.income(bill) else BillAccounting.expense(bill).negate()
            val amtColor = if (isIncome) BudgetUiKit.okColor(ui) else ui.text
            row.addView(ui.label(BudgetUiKit.signedDeltaYuan(signed), 14, amtColor, true))

            row.setOnClickListener {
                BillDetailSheet.show(
                    activity,
                    bill,
                    { confirmBillDeletion(activity, bill) { listener.onRefreshRequested() } },
                    { listener.onRefreshRequested() }
                )
            }

            stack.addView(row)
            if (i < bills.size - 1) ui.gap(stack, 2)
        }
        return stack
    }

    private fun confirmBillDeletion(activity: Activity, bill: JSONObject, onDeleted: () -> Unit) {
        val id = bill.optString("billId")
        MaterialAlertDialogBuilder(activity)
            .setTitle("删除这笔账单？")
            .setMessage("删除后可在设置中的账单回收站恢复。" + AccountPosting.removalMessage(bill))
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                try {
                    val deleted = BillRecycleBin.moveToTrash(activity, id, bill)
                    if (deleted) {
                        Toast.makeText(activity, "账单已删除", Toast.LENGTH_SHORT).show()
                        onDeleted()
                    } else {
                        Toast.makeText(
                            activity,
                            "账单不存在，或有关联退款及账单；请先处理退款或解除关联。",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                } catch (_: Exception) {
                    Toast.makeText(activity, "删除失败，请重试。", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun showBreakdownDialog(
        activity: Activity,
        ui: SettingsUi,
        b: BudgetStore.Budget,
        bills: List<JSONObject>
    ) {
        val content = ui.col()
        ui.pad(content, 20, 12, 20, 12)

        if (bills.isEmpty()) {
            content.addView(ui.label("本期暂无关联账单，暂无分类分布数据。", 14, ui.muted, false))
        } else {
            val categoryMap = BudgetUiKit.loadCategoryMap(activity)
            val byCategory = LinkedHashMap<String, BigDecimal>()
            var totalAbs = BigDecimal.ZERO
            for (bill in bills) {
                val cat = CategoryStore.displayName(categoryMap, bill.optString("category", "other"))
                val v = when (b.kind) {
                    BudgetStore.KIND_INCOME -> BillAccounting.income(bill)
                    BudgetStore.KIND_EXPENSES -> BillAccounting.expense(bill)
                    else -> BillAccounting.income(bill).subtract(BillAccounting.expense(bill))
                }
                byCategory[cat] = (byCategory[cat] ?: BigDecimal.ZERO).add(v)
                totalAbs = totalAbs.add(v.abs())
            }

            val entries = ArrayList(byCategory.entries)
            entries.sortWith { e1, e2 -> e2.value.abs().compareTo(e1.value.abs()) }

            content.addView(ui.label("按分类统计（共 ${bills.size} 笔）", 13, ui.muted, true))
            ui.gap(content, 10)

            for ((key, value) in entries) {
                val row = ui.col()
                val line = ui.row()
                line.addView(ui.label(key, 14, ui.text, false), LinearLayout.LayoutParams(0, -2, 1f))
                val pct = if (totalAbs.signum() > 0) {
                    value.abs().multiply(BigDecimal("100"))
                        .divide(totalAbs, 1, RoundingMode.HALF_UP)
                        .toPlainString() + "%"
                } else {
                    "0%"
                }
                line.addView(ui.label("${BudgetUiKit.signedYuan(value)} ($pct)", 13, ui.text, true))
                row.addView(line)

                val bar = BudgetProgressView(activity, BudgetUiKit.trackColor(ui), ui.accent, ui.text)
                val permille = if (totalAbs.signum() > 0) {
                    value.abs().multiply(BigDecimal("1000"))
                        .divide(totalAbs, 0, RoundingMode.HALF_UP)
                        .toInt()
                } else {
                    0
                }
                bar.setValues(permille, -1f)
                row.addView(bar, LinearLayout.LayoutParams(-1, ui.dp(10f)))
                ui.gap(row, 8)
                content.addView(row)
            }
        }

        val sv = ScrollView(activity)
        sv.addView(content)
        MaterialAlertDialogBuilder(activity)
            .setTitle("${b.name} · 统计报表")
            .setView(sv)
            .setPositiveButton("关闭", null)
            .show()
    }
}
