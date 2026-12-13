package cn.localledger.app

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONObject

/** Half-screen bottom sheet presenting bill details and quick actions from the home list. */
internal object BillDetailSheet {

    private class DetailEntry(val title: String, val value: String)

    @JvmStatic
    fun show(
        activity: Activity?,
        bill: JSONObject?,
        onDelete: Runnable?,
        onChanged: Runnable?
    ): BottomSheetDialog? {
        if (activity == null || bill == null || activity.isFinishing || activity.isDestroyed) {
            return null
        }
        if (bill.optString("creditInstallmentId", "").isNotEmpty()) {
            return showInstallment(activity, bill.optString("billId"), onChanged)
        }
        if (bill.optString("transactionType") == "transfer") {
            if (bill.optString("transferKind") == "credit_repayment") {
                return showCreditRepayment(activity, bill, onDelete)
            }
            return showTransfer(activity, bill, onDelete, onChanged)
        }
        return showStandardBill(activity, bill, onDelete, onChanged)
    }

    private fun showStandardBill(
        activity: Activity,
        bill: JSONObject,
        onDelete: Runnable?,
        onChanged: Runnable?
    ): BottomSheetDialog {
        val ui = SettingsUi.create(activity)
        val incoming = bill.optString("transactionType") == "income"
        val isRefund = BillAccounting.refund(bill)

        val code = bill.optString("category")
        val categoryName: String
        val iconKey: String
        var accountName = ""
        val extrasSummary: String
        val ledger = Ledger(activity)
        try {
            val catMap = CategoryStore.byId(ledger.readableDatabase)
            val catObj = catMap[code]
            categoryName = CategoryStore.displayName(catMap, code)
            iconKey = catObj?.iconKey ?: code
            val accountId = bill.optString("accountId", "")
            if (accountId.isNotEmpty()) {
                ledger.readableDatabase.rawQuery(
                    "SELECT name FROM asset_accounts WHERE id=?",
                    arrayOf(accountId)
                ).use { c ->
                    if (c.moveToFirst()) accountName = c.getString(0)
                }
            }
            extrasSummary = BillExtras.formatSummary(ledger.readableDatabase, bill)
        } finally {
            ledger.close()
        }

        var title = bill.optString("merchant_name")
        if (title.isEmpty()) title = bill.optString("product_name")
        if (title.isEmpty()) title = categoryName
        if (isRefund) title = "退款 · $title"

        val timeText = formatDate(bill.optLong("transactionTime"))
        val amountText = (if (incoming) "+" else "−") + "¥" + bill.optString("amount")
        val amountColor = if (incoming) BudgetUiKit.okColor(ui) else BudgetUiKit.errorColor(ui)
        val iconRes = ReferenceCategoryIcon.resource(iconKey, categoryName, incoming)
        val iconBg = if (incoming) {
            if (ui.dark) 0xff005049.toInt() else 0xffd6eeeb.toInt()
        } else {
            if (ui.dark) 0xff8c1d18.toInt() else 0xfff9dedc.toInt()
        }
        val iconTint = if (incoming) {
            if (ui.dark) 0xff4ddac8.toInt() else 0xff006a60.toInt()
        } else {
            if (ui.dark) 0xfff2b8b5.toInt() else 0xffb3261e.toInt()
        }

        val reimburseStatus = bill.optString("reimburseStatus", ReimbursementStore.STATUS_NONE)
        val reimburseText = when (reimburseStatus) {
            ReimbursementStore.STATUS_PENDING -> "待报销"
            ReimbursementStore.STATUS_DONE -> "已报销"
            else -> ""
        }

        val entries = ArrayList<DetailEntry>()
        addEntry(
            entries,
            "收支类型",
            if (isRefund) {
                if (incoming) "支出退款" else "收入退款"
            } else {
                if (incoming) "收入" else "支出"
            }
        )
        addEntry(entries, "分类", categoryName)
        addEntry(entries, "交易时间", timeText)
        addEntry(entries, "账户", accountName)
        addEntry(entries, "商户", bill.optString("merchant_name"))
        addEntry(entries, "商品", bill.optString("product_name"))
        addEntry(entries, "支付来源", bill.optString("paymentSource"))
        addEntry(entries, "支付方式", bill.optString("paymentMethod"))
        addEntry(entries, "交易状态", bill.optString("transactionStatus"))
        addEntry(entries, "订单号", bill.optString("orderNumber"))
        addEntry(entries, "备注", bill.optString("remarks"))
        addEntry(entries, "扩展信息", extrasSummary)
        addEntry(entries, "报销状态", reimburseText)
        if (bill.optBoolean("isDuplicate")) {
            addEntry(entries, "记录提示", "疑似重复，请核对")
        }

        val dialog = BottomSheetDialog(activity)
        val chips = ArrayList<Chip>()
        if (ReimbursementStore.STATUS_DONE != reimburseStatus) {
            val pending = ReimbursementStore.STATUS_PENDING == reimburseStatus
            chips.add(
                actionChip(
                    ui,
                    if (pending) "取消待报销" else "标记待报销",
                    pending
                ) {
                    val db = Ledger(activity)
                    try {
                        ReimbursementStore.markPending(
                            db.writableDatabase, bill.optString("billId"), !pending
                        )
                        dialog.dismiss()
                        onChanged?.run()
                        Toast.makeText(
                            activity,
                            if (pending) "已取消待报销" else "已标记为待报销",
                            Toast.LENGTH_SHORT
                        ).show()
                    } catch (e: Exception) {
                        MaterialAlertDialogBuilder(activity)
                            .setMessage(e.message ?: "操作失败，请重试。")
                            .setPositiveButton("知道了", null)
                            .show()
                    } finally {
                        db.close()
                    }
                }
            )
        }
        if (!incoming && !isRefund) {
            chips.add(
                actionChip(ui, "转为信用消费分期", false) {
                    dialog.dismiss()
                    CreditInstallmentsActivity.startConversion(activity, bill)
                }
            )
        }
        chips.add(
            actionChip(ui, "拆分账单", false) {
                dialog.dismiss()
                BillRelations.split(activity, bill, Runnable { onChanged?.run() })
            }
        )
        chips.add(
            actionChip(ui, "关联账单", false) {
                dialog.dismiss()
                BillRelations.links(activity, bill, Runnable { onChanged?.run() })
            }
        )
        if (!isRefund) {
            chips.add(
                actionChip(ui, if (incoming) "退回收入" else "创建退款", false) {
                    dialog.dismiss()
                    Refunds.create(activity, bill, Runnable { onChanged?.run() })
                }
            )
            chips.add(
                actionChip(ui, "退款记录", false) {
                    dialog.dismiss()
                    Refunds.list(activity, bill, Runnable { onChanged?.run() })
                }
            )
        }

        val deleteBtn = outlinedActionButton(
            ui,
            "删除",
            BudgetUiKit.errorColor(ui),
            BudgetUiKit.outlineVariantColor(ui)
        ) {
            dialog.dismiss()
            onDelete?.run()
        }
        val editBtn = primaryActionButton(ui, "编辑") {
            dialog.dismiss()
            EditBillDialog.show(activity, bill, onChanged)
        }

        return presentSheet(
            activity,
            dialog,
            ui,
            iconRes,
            iconBg,
            iconTint,
            title,
            "$categoryName · $timeText",
            amountText,
            amountColor,
            entries,
            null,
            chips,
            deleteBtn,
            editBtn
        )
    }

    private fun showTransfer(
        activity: Activity,
        bill: JSONObject,
        onDelete: Runnable?,
        onChanged: Runnable?
    ): BottomSheetDialog {
        val ui = SettingsUi.create(activity)
        val from = TransferDetails.account(activity, bill.optString("fromAccountId"))
        val to = TransferDetails.account(activity, bill.optString("toAccountId"))
        val timeText = formatDate(bill.optLong("transactionTime"))

        val entries = ArrayList<DetailEntry>()
        addEntry(entries, "收支类型", "账户互转")
        addEntry(entries, "转出账户", from)
        addEntry(entries, "转入账户", to)
        addEntry(entries, "交易时间", timeText)
        addEntry(entries, "备注", bill.optString("remarks"))

        val dialog = BottomSheetDialog(activity)
        val deleteBtn = outlinedActionButton(
            ui,
            "删除",
            BudgetUiKit.errorColor(ui),
            BudgetUiKit.outlineVariantColor(ui)
        ) {
            dialog.dismiss()
            onDelete?.run()
        }
        val editBtn = primaryActionButton(ui, "编辑") {
            dialog.dismiss()
            TransferDetails.edit(activity, bill, Runnable { onChanged?.run() })
        }

        return presentSheet(
            activity,
            dialog,
            ui,
            ReferenceCategoryIcon.resource("transfer", "账户互转", false),
            if (ui.dark) 0xff42474e.toInt() else 0xffdfe2eb.toInt(),
            if (ui.dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt(),
            "账户互转",
            timeText,
            "↔¥" + bill.optString("amount"),
            ui.text,
            entries,
            "仅支持人民币同额互转，不计手续费。",
            null,
            deleteBtn,
            editBtn
        )
    }

    private fun showCreditRepayment(
        activity: Activity,
        bill: JSONObject,
        onDelete: Runnable?
    ): BottomSheetDialog {
        val ui = SettingsUi.create(activity)
        val from = CreditRepayments.accountName(activity, bill.optString("fromAccountId"))
        val to = CreditRepayments.accountName(activity, bill.optString("toAccountId"))
        val timeText = formatDate(bill.optLong("transactionTime"))

        val entries = ArrayList<DetailEntry>()
        addEntry(entries, "收支类型", "信用还款")
        addEntry(entries, "付款账户", from)
        addEntry(entries, "信用账户", to)
        addEntry(entries, "交易时间", timeText)
        addEntry(entries, "备注", bill.optString("remarks"))

        val dialog = BottomSheetDialog(activity)
        val trashBtn = outlinedActionButton(
            ui,
            "移入回收站",
            BudgetUiKit.errorColor(ui),
            BudgetUiKit.outlineVariantColor(ui)
        ) {
            dialog.dismiss()
            onDelete?.run()
        }
        val closeBtn = primaryActionButton(ui, "关闭") { dialog.dismiss() }

        return presentSheet(
            activity,
            dialog,
            ui,
            ReferenceCategoryIcon.resource("transfer", "信用还款", false),
            if (ui.dark) 0xff42474e.toInt() else 0xffdfe2eb.toInt(),
            if (ui.dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt(),
            "信用还款",
            timeText,
            "↔¥" + bill.optString("amount"),
            ui.text,
            entries,
            "这是已完成还款的账内记录，不是向银行发起扣款。本金不计收支。\n如需更正，请先移入回收站，再重新记录；回收会撤销两边余额变化。",
            null,
            trashBtn,
            closeBtn
        )
    }

    private fun showInstallment(
        activity: Activity,
        id: String,
        onChanged: Runnable?
    ): BottomSheetDialog? {
        val bill = try {
            InstallmentBillDetails.read(activity, id)
        } catch (e: Exception) {
            Toast.makeText(activity, e.message, Toast.LENGTH_LONG).show()
            return null
        }
        val ui = SettingsUi.create(activity)
        val incoming = bill.optString("transactionType") == "income"
        val periodLabel = InstallmentBillDetails.label(bill)
        val rawCat = bill.optString("category")
        var categoryName = CategoryNames.display(rawCat)
        var iconRes = ReferenceCategoryIcon.resource(rawCat, categoryName, incoming)
        val db = Ledger(activity)
        try {
            val catMap = CategoryStore.byId(db.readableDatabase)
            categoryName = CategoryStore.displayName(catMap, rawCat)
            iconRes = CategoryStore.iconResource(catMap, rawCat, incoming)
        } catch (_: Exception) {
        } finally {
            db.close()
        }
        val timeText = formatDate(bill.optLong("transactionTime"))

        val entries = ArrayList<DetailEntry>()
        addEntry(entries, "分期期次", periodLabel)
        addEntry(entries, "分类", categoryName)
        addEntry(entries, "交易时间", timeText)
        addEntry(entries, "商户", bill.optString("merchant_name"))
        addEntry(entries, "备注", bill.optString("remarks"))

        val dialog = BottomSheetDialog(activity)
        val chips = ArrayList<Chip>()
        if (InstallmentRefundPolicy.eligible(bill)) {
            chips.add(
                actionChip(ui, "退回本笔已入账金额", false) {
                    dialog.dismiss()
                    Refunds.create(activity, bill, Runnable { onChanged?.run() })
                }
            )
            chips.add(
                actionChip(ui, "本笔退款记录", false) {
                    dialog.dismiss()
                    Refunds.list(activity, bill, Runnable { onChanged?.run() })
                }
            )
        }

        val manageBtn = outlinedActionButton(
            ui,
            "分期管理",
            ui.accent,
            BudgetUiKit.outlineVariantColor(ui)
        ) {
            dialog.dismiss()
            activity.startActivity(
                Intent(activity, CreditInstallmentsActivity::class.java)
                    .putExtra("account_id", bill.optString("accountId"))
                    .putExtra("plan_id", bill.optString("creditInstallmentId"))
            )
        }
        val editBtn = primaryActionButton(ui, "编辑描述") {
            dialog.dismiss()
            EditBillDialog.show(activity, bill, onChanged)
        }

        return presentSheet(
            activity,
            dialog,
            ui,
            iconRes,
            if (incoming) {
                if (ui.dark) 0xff005049.toInt() else 0xffd6eeeb.toInt()
            } else {
                if (ui.dark) 0xff8c1d18.toInt() else 0xfff9dedc.toInt()
            },
            if (incoming) {
                if (ui.dark) 0xff4ddac8.toInt() else 0xff006a60.toInt()
            } else {
                if (ui.dark) 0xfff2b8b5.toInt() else 0xffb3261e.toInt()
            },
            periodLabel,
            "$categoryName · $timeText",
            (if (incoming) "+" else "−") + "¥" + bill.optString("amount"),
            if (incoming) BudgetUiKit.okColor(ui) else BudgetUiKit.errorColor(ui),
            entries,
            "金额、日期、账户及期次由分期管理维护。归档、恢复和删除需整组操作。",
            chips,
            manageBtn,
            editBtn
        )
    }

    @Suppress("DEPRECATION")
    private fun presentSheet(
        activity: Activity,
        dialog: BottomSheetDialog,
        ui: SettingsUi,
        iconRes: Int,
        iconBgColor: Int,
        iconTintColor: Int,
        title: String,
        subtitle: String?,
        amountText: String,
        amountColor: Int,
        entries: List<DetailEntry>,
        noteText: String?,
        actionChips: List<Chip>?,
        leftBtn: MaterialButton,
        rightBtn: MaterialButton
    ): BottomSheetDialog {
        val screenHeight = activity.resources.displayMetrics.heightPixels
        val baseSheetHeight = min(
            screenHeight - ui.dp(48f),
            max((screenHeight * 0.55f).roundToInt(), ui.dp(260f))
        )

        val root = ui.col()
        val sheetBg = GradientDrawable()
        sheetBg.setColor(ui.background)
        val topRadius = ui.dp(28f).toFloat()
        sheetBg.cornerRadii = floatArrayOf(topRadius, topRadius, topRadius, topRadius, 0f, 0f, 0f, 0f)
        root.background = sheetBg

        // Top drag handle
        val handle = View(activity)
        handle.background = ui.shape(BudgetUiKit.outlineVariantColor(ui), 2f)
        val handleLp = LinearLayout.LayoutParams(ui.dp(32f), ui.dp(4f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = ui.dp(10f)
            bottomMargin = ui.dp(6f)
        }
        root.addView(handle, handleLp)

        // Fixed header: category icon + title/subtitle + signed amount
        val header = ui.row()
        ui.pad(header, 20, 6, 20, 14)
        val icon = ImageView(activity).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(iconTintColor)
            background = ui.shape(iconBgColor, 18f)
        }
        ui.pad(icon, 8, 8, 8, 8)
        header.addView(icon, LinearLayout.LayoutParams(ui.dp(38f), ui.dp(38f)))

        val titleCol = ui.col()
        val titleView = ui.label(title, 17, ui.text, true).apply {
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(titleView)

        if (!subtitle.isNullOrEmpty()) {
            val subView = ui.label(subtitle, 12, ui.muted, false).apply {
                setSingleLine(true)
                ellipsize = TextUtils.TruncateAt.END
            }
            val subLp = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = ui.dp(2f)
            }
            titleCol.addView(subView, subLp)
        }
        val titleColLp = LinearLayout.LayoutParams(0, -2, 1f).apply {
            leftMargin = ui.dp(12f)
            rightMargin = ui.dp(12f)
        }
        header.addView(titleCol, titleColLp)

        val amountView = ui.label(amountText, 22, amountColor, true).apply {
            setSingleLine(true)
        }
        header.addView(amountView)
        root.addView(header)
        root.addView(fullDivider(ui))

        // Scrollable detail fields + optional note + quick action chips
        val scroll = NestedScrollView(activity).apply {
            isFillViewport = false
            clipToPadding = false
        }
        val body = ui.col()
        ui.pad(body, 16, 12, 16, 16)

        if (entries.isNotEmpty()) {
            val card = ui.col()
            card.background = ui.segmentedShape(ui.surface, 3)
            for (i in entries.indices) {
                if (i > 0) card.addView(insetDivider(ui))
                val entry = entries[i]
                card.addView(detailRow(ui, entry.title, entry.value))
            }
            body.addView(card)
        }

        if (!noteText.isNullOrEmpty()) {
            val noteView = ui.label(noteText, 12, ui.muted, false)
            ui.pad(noteView, 4, 10, 4, 0)
            body.addView(noteView)
        }

        if (!actionChips.isNullOrEmpty()) {
            val chipGroup = ChipGroup(activity).apply {
                chipSpacingHorizontal = ui.dp(8f)
                chipSpacingVertical = ui.dp(6f)
            }
            for (chip in actionChips) {
                chipGroup.addView(chip)
            }
            val cgLp = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = ui.dp(12f)
            }
            body.addView(chipGroup, cgLp)
        }

        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Fixed bottom action bar
        root.addView(fullDivider(ui))
        val footer = ui.row()
        ui.pad(footer, 16, 10, 16, 14)
        val leftLp = LinearLayout.LayoutParams(0, -2, 1f)
        footer.addView(leftBtn, leftLp)
        val rightLp = LinearLayout.LayoutParams(0, -2, 1f).apply {
            leftMargin = ui.dp(10f)
        }
        footer.addView(rightBtn, rightLp)
        root.addView(footer)

        dialog.dismissWithAnimation = true
        dialog.setContentView(root, ViewGroup.LayoutParams(-1, baseSheetHeight))

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            footer.setPadding(ui.dp(16f), ui.dp(10f), ui.dp(16f), ui.dp(14f) + bars.bottom)
            val adjustedHeight = min(screenHeight - ui.dp(32f), baseSheetHeight + bars.bottom)
            val lp = root.layoutParams
            if (lp != null && lp.height != adjustedHeight) {
                lp.height = adjustedHeight
                root.layoutParams = lp
            }
            val sheet = dialog.findViewById<FrameLayout>(
                com.google.android.material.R.id.design_bottom_sheet
            )
            if (sheet != null) {
                BottomSheetBehavior.from(sheet).peekHeight = adjustedHeight
            }
            insets
        }

        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<FrameLayout>(
                com.google.android.material.R.id.design_bottom_sheet
            )
            if (bottomSheet != null) {
                bottomSheet.setBackgroundColor(Color.TRANSPARENT)
                val behavior = BottomSheetBehavior.from(bottomSheet)
                val targetHeight = if (root.layoutParams != null && root.layoutParams.height > 0) {
                    root.layoutParams.height
                } else {
                    baseSheetHeight
                }
                behavior.peekHeight = targetHeight
                behavior.skipCollapsed = true
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
                behavior.isDraggable = true
            }
            val window = dialog.window
            if (window != null) {
                window.navigationBarColor = ui.background
                val controller = WindowInsetsControllerCompat(window, window.decorView)
                controller.isAppearanceLightNavigationBars = !ui.dark
            }
            ViewCompat.requestApplyInsets(root)
        }

        dialog.show()
        return dialog
    }

    private fun detailRow(ui: SettingsUi, title: String, value: String): LinearLayout {
        val line = ui.row()
        line.gravity = Gravity.TOP
        ui.pad(line, 16, 11, 16, 11)
        val labelView = ui.label(title, 13, ui.muted, false)
        line.addView(labelView, LinearLayout.LayoutParams(ui.dp(84f), -2))
        val contentView = ui.label(value, 14, ui.text, false).apply {
            setTextIsSelectable(true)
        }
        line.addView(contentView, LinearLayout.LayoutParams(0, -2, 1f))
        return line
    }

    private fun insetDivider(ui: SettingsUi): View {
        val v = View(ui.activity)
        v.setBackgroundColor(BudgetUiKit.surfaceHighestColor(ui))
        val lp = LinearLayout.LayoutParams(-1, max(1, ui.dp(0.5f))).apply {
            leftMargin = ui.dp(16f)
            rightMargin = ui.dp(16f)
        }
        v.layoutParams = lp
        return v
    }

    private fun fullDivider(ui: SettingsUi): View {
        val v = View(ui.activity)
        v.setBackgroundColor(BudgetUiKit.surfaceHighestColor(ui))
        v.layoutParams = LinearLayout.LayoutParams(-1, max(1, ui.dp(0.5f)))
        return v
    }

    @Suppress("DEPRECATION")
    private fun actionChip(
        ui: SettingsUi,
        text: String,
        highlighted: Boolean,
        onClick: Runnable?
    ): Chip {
        val chip = Chip(ui.activity)
        chip.text = text
        chip.textSize = 13f
        chip.chipMinHeight = ui.dp(32f).toFloat()
        chip.minHeight = ui.dp(32f)
        chip.setEnsureMinTouchTargetSize(false)
        chip.chipCornerRadius = ui.dp(16f).toFloat()
        chip.chipStrokeWidth = 0f
        chip.chipStartPadding = ui.dp(10f).toFloat()
        chip.chipEndPadding = ui.dp(10f).toFloat()
        val bg = if (highlighted) ui.accentSoft else BudgetUiKit.surfaceHighColor(ui)
        val fg = if (highlighted) ui.accent else ui.text
        chip.chipBackgroundColor = ColorStateList.valueOf(bg)
        chip.setTextColor(fg)
        chip.setOnClickListener { onClick?.run() }
        return chip
    }

    private fun outlinedActionButton(
        ui: SettingsUi,
        text: String,
        textColor: Int,
        strokeColor: Int,
        onClick: Runnable?
    ): MaterialButton {
        val btn = MaterialButton(
            ui.activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
        )
        btn.text = text
        btn.textSize = 14f
        btn.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        btn.insetTop = 0
        btn.insetBottom = 0
        btn.minimumHeight = ui.dp(44f)
        btn.cornerRadius = ui.dp(22f)
        BudgetUiKit.styleOutlinedButton(btn, ui, textColor, strokeColor)
        btn.setOnClickListener { onClick?.run() }
        return btn
    }

    private fun primaryActionButton(
        ui: SettingsUi,
        text: String,
        onClick: Runnable?
    ): MaterialButton {
        val btn = MaterialButton(ui.activity)
        btn.text = text
        btn.textSize = 14f
        btn.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        btn.insetTop = 0
        btn.insetBottom = 0
        btn.minimumHeight = ui.dp(44f)
        btn.cornerRadius = ui.dp(22f)
        btn.backgroundTintList = ColorStateList.valueOf(ui.accent)
        btn.setTextColor(BudgetUiKit.onPrimaryColor(ui))
        btn.setOnClickListener { onClick?.run() }
        return btn
    }

    private fun addEntry(entries: MutableList<DetailEntry>, title: String, value: String?) {
        if (value == null || value.trim().isEmpty() || value == "null") return
        entries.add(DetailEntry(title, value))
    }

    private fun formatDate(timeMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(timeMs))
}
