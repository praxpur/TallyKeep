package cn.localledger.app

import android.app.Activity
import android.content.res.ColorStateList
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.math.BigDecimal

/**
 * Same-period budget quota transfer screen aligned with 小星记账's
 * budget_transfer_activity.xml (从 / 转移到 / 转移额度 / 最多可转).
 */
class BudgetTransferScreen private constructor(
    private val activity: Activity,
    private val ui: SettingsUi,
    initialFrom: BudgetStore.Budget,
    private val listener: Listener
) {
    interface Listener {
        fun onTransferred()
        fun onBack()
    }

    private val accountNames: Map<String, String>
    private val categoryMap: Map<String, CategoryStore.Category>
    private val allPeriodBudgets: List<BudgetStore.Budget>

    private var fromBudget: BudgetStore.Budget
    private var toBudget: BudgetStore.Budget?

    private lateinit var fromSubView: TextView
    private lateinit var toSubView: TextView
    private lateinit var maxTransferView: TextView
    private lateinit var amountEdit: TextInputEditText

    init {
        val ledger = Ledger(activity)
        try {
            val db = ledger.readableDatabase
            accountNames = BudgetStore.accountNames(db)
            categoryMap = CategoryStore.byId(db)
            allPeriodBudgets = BudgetStore.list(db, initialFrom.month)
            fromBudget = BudgetStore.read(db, initialFrom.id)
        } finally {
            ledger.close()
        }
        val targets = compatibleTargetsFor(fromBudget)
        toBudget = if (targets.isEmpty()) null else targets[0]
    }

    private fun compatibleTargetsFor(source: BudgetStore.Budget): List<BudgetStore.Budget> {
        val list = ArrayList<BudgetStore.Budget>()
        for (b in allPeriodBudgets) {
            if (BudgetStore.compatible(source, b)) list.add(b)
        }
        return list
    }

    private fun render(): View {
        val root = ui.col()
        root.setBackgroundColor(ui.background)
        val title = if (BudgetStore.KIND_EXPENSES == fromBudget.kind) "预算转移" else "目标转移"
        root.addView(ui.toolbar(title) { listener.onBack() })

        val scroll = ScrollView(activity)
        scroll.isFillViewport = true
        val body = ui.col()
        ui.pad(body, 12, 12, 12, 28)
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val cardBg = BudgetUiKit.cardSurface(ui)

        val fromRow = makePickRow("从") { pickFromBudget() }
        fromSubView = fromRow.tag as TextView
        fromRow.background = ui.segmentedShape(cardBg, 0)
        body.addView(fromRow)

        ui.gap(body, 2)

        val toRow = makePickRow("转移到") { pickToBudget() }
        toSubView = toRow.tag as TextView
        toRow.background = ui.segmentedShape(cardBg, 2)
        body.addView(toRow)

        ui.gap(body, 10)
        body.addView(
            ui.label(
                if (BudgetStore.KIND_EXPENSES == fromBudget.kind) {
                    "预算转移只在当前周期内生效，不会影响下个周期的默认设置。"
                } else {
                    "目标额度转移只在当前周期内生效，不会影响下个周期的默认设置。"
                },
                12,
                ui.muted,
                false
            )
        )

        ui.gap(body, 16)

        val amountCard = ui.col()
        amountCard.background = ui.segmentedShape(cardBg, 3)
        ui.pad(amountCard, 16, 16, 16, 14)
        val til = TextInputLayout(
            activity, null, com.google.android.material.R.attr.textInputOutlinedStyle
        )
        til.boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        til.hint = "转移额度"
        til.prefixText = "¥ "
        BudgetUiKit.styleTextInput(til, ui)
        amountEdit = TextInputEditText(til.context)
        amountEdit.setSingleLine(true)
        amountEdit.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        amountEdit.setTextColor(ui.text)
        til.addView(amountEdit)
        amountCard.addView(til)

        val maxRow = ui.row()
        maxRow.gravity = Gravity.CENTER_VERTICAL
        val mlp = LinearLayout.LayoutParams(-1, -2)
        mlp.topMargin = ui.dp(8f)
        maxTransferView = ui.label("", 12, ui.muted, false)
        maxRow.addView(maxTransferView, LinearLayout.LayoutParams(0, -2, 1f))
        val fillAll = ui.label("全部转出", 12, ui.accent, true)
        fillAll.setOnClickListener { amountEdit.setText(fromBudget.transferable().toPlainString()) }
        maxRow.addView(fillAll)
        amountCard.addView(maxRow, mlp)
        body.addView(amountCard)

        ui.gap(body, 20)
        val confirmBtn = MaterialButton(activity)
        confirmBtn.text = "确定转移"
        confirmBtn.cornerRadius = ui.dp(24f)
        confirmBtn.minimumHeight = ui.dp(50f)
        confirmBtn.backgroundTintList = ColorStateList.valueOf(ui.accent)
        confirmBtn.setTextColor(BudgetUiKit.onPrimaryColor(ui))
        confirmBtn.rippleColor = ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark))
        confirmBtn.setOnClickListener { submit() }
        body.addView(confirmBtn, LinearLayout.LayoutParams(-1, -2))

        refreshView()
        return root
    }

    private fun makePickRow(role: String, onClick: () -> Unit): LinearLayout {
        val row = ui.row()
        row.minimumHeight = ui.dp(66f)
        row.gravity = Gravity.CENTER_VERTICAL
        ui.pad(row, 16, 12, 14, 12)

        val tag = ui.label(role, 13, ui.muted, true)
        val tlp = LinearLayout.LayoutParams(ui.dp(54f), -2)
        row.addView(tag, tlp)

        val info = ui.col()
        val sub = ui.label("", 15, ui.text, true)
        info.addView(sub)
        row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        row.tag = sub

        val arrow = ImageView(activity)
        arrow.setImageResource(R.drawable.refund_ic_arrow_right_small)
        arrow.imageTintList = ColorStateList.valueOf(ui.muted)
        row.addView(arrow, LinearLayout.LayoutParams(ui.dp(16f), ui.dp(16f)))
        row.setOnClickListener { onClick() }
        return row
    }

    private fun refreshView() {
        fromSubView.text = fromBudget.name +
            "\n" +
            fromBudget.scopeWithLookups(categoryMap, accountNames) +
            " · 可转 " +
            BudgetUiKit.signedYuan(fromBudget.transferable())
        val target = toBudget
        if (target == null) {
            toSubView.text = "暂无可接收转移的兼容预算\n请先同周期同方向创建不重叠分类或账户的预算"
        } else {
            toSubView.text = target.name +
                "\n" +
                target.scopeWithLookups(categoryMap, accountNames) +
                " · 当前总额 " +
                BudgetUiKit.signedYuan(target.goal())
        }
        maxTransferView.text = "最多可转 " + BudgetUiKit.signedYuan(fromBudget.transferable())
    }

    private fun pickFromBudget() {
        val candidates = ArrayList<BudgetStore.Budget>()
        for (b in allPeriodBudgets) {
            if (compatibleTargetsFor(b).isNotEmpty()) candidates.add(b)
        }
        if (candidates.isEmpty()) {
            Toast.makeText(activity, "当前无可转移的源预算", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = Array(candidates.size) { i ->
            val b = candidates[i]
            "${b.name}（可转 ${BudgetUiKit.signedYuan(b.transferable())}）"
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("选择转出预算")
            .setItems(labels) { _, which ->
                fromBudget = candidates[which]
                val targets = compatibleTargetsFor(fromBudget)
                val curTo = toBudget
                if (curTo == null || !BudgetStore.compatible(fromBudget, curTo)) {
                    toBudget = if (targets.isEmpty()) null else targets[0]
                }
                refreshView()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pickToBudget() {
        val targets = compatibleTargetsFor(fromBudget)
        if (targets.isEmpty()) {
            Toast.makeText(activity, "暂无同周期同方向且范围不重叠的目标预算", Toast.LENGTH_LONG).show()
            return
        }
        val labels = Array(targets.size) { i ->
            val b = targets[i]
            "${b.name}（${b.scopeWithLookups(categoryMap, accountNames)} · 当前 ${BudgetUiKit.signedYuan(b.goal())}）"
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("选择转入预算")
            .setItems(labels) { _, which ->
                toBudget = targets[which]
                refreshView()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun submit() {
        val target = toBudget
        if (target == null) {
            Toast.makeText(activity, "请先创建兼容的目标预算后再转移", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val raw = amountEdit.text?.toString()?.trim() ?: ""
            val amount = BudgetStore.money(raw)
            if (amount.signum() <= 0) throw IllegalArgumentException("转移额度须大于零")
            if (amount > fromBudget.transferable()) {
                throw IllegalArgumentException(
                    "可转移额度不足，当前最多可转 " + BudgetUiKit.signedYuan(fromBudget.transferable())
                )
            }
            MaterialAlertDialogBuilder(activity)
                .setTitle("确认转移额度？")
                .setMessage(
                    "将「${fromBudget.name}」的 ${BudgetUiKit.signedYuan(amount)} 额度转移至「${target.name}」？转移仅对当前周期有效。"
                )
                .setNegativeButton("取消", null)
                .setPositiveButton("确定") { _, _ ->
                    try {
                        BudgetStore.transfer(activity, fromBudget, target, amount.toPlainString())
                        Toast.makeText(activity, "转移成功", Toast.LENGTH_SHORT).show()
                        listener.onTransferred()
                    } catch (e: Exception) {
                        Toast.makeText(activity, "转移失败：" + e.message, Toast.LENGTH_LONG).show()
                    }
                }
                .show()
        } catch (e: Exception) {
            Toast.makeText(activity, e.message, Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        @JvmStatic
        fun build(
            activity: Activity,
            ui: SettingsUi,
            initialFrom: BudgetStore.Budget,
            listener: Listener
        ): View {
            return try {
                BudgetTransferScreen(activity, ui, initialFrom, listener).render()
            } catch (e: Exception) {
                val fallback = ui.col()
                fallback.addView(ui.toolbar("额度转移") { listener.onBack() })
                ui.pad(fallback, 20, 20, 20, 20)
                fallback.addView(ui.label("读取可转移预算失败：" + e.message, 14, BudgetUiKit.errorColor(ui), false))
                fallback
            }
        }
    }
}
