package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.math.BigDecimal
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import org.json.JSONObject

object EditBillDialog {

    @JvmStatic
    fun display(code: String?): String = CategoryNames.display(code)

    @JvmStatic
    fun field(
        c: Context,
        form: LinearLayout,
        title: String,
        value: String?,
        input: Int
    ): EditText {
        val t = TextView(c).apply {
            text = title
            textSize = 12f
        }
        form.addView(t)
        val e = EditText(c).apply {
            setSingleLine(true)
            inputType = input
            setText(value)
        }
        form.addView(e)
        return e
    }

    private fun hairlineDivider(ui: SettingsUi): View {
        val v = View(ui.activity)
        v.setBackgroundColor(BudgetUiKit.surfaceHighestColor(ui))
        val lp = LinearLayout.LayoutParams(-1, max(1, ui.dp(0.5f))).apply {
            leftMargin = ui.dp(16f)
            rightMargin = ui.dp(16f)
        }
        v.layoutParams = lp
        return v
    }

    private fun detailRow(
        ui: SettingsUi,
        parent: LinearLayout,
        label: String,
        value: String?,
        hint: String,
        inputType: Int,
        enabled: Boolean
    ): EditText {
        val row = ui.row()
        row.minimumHeight = ui.dp(52f)
        ui.pad(row, 16, 6, 16, 6)

        val title = ui.label(label, 13, ui.muted, false)
        row.addView(title, LinearLayout.LayoutParams(ui.dp(56f), -2))

        val input = EditText(ui.activity).apply {
            setSingleLine(true)
            background = null
            textSize = 14f
            setTextColor(if (enabled) ui.text else ui.muted)
            setHintTextColor(ui.muted)
            this.hint = hint
            this.inputType = inputType
            setText(value)
            isEnabled = enabled
            setPadding(0, ui.dp(6f), 0, ui.dp(6f))
        }
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        parent.addView(row)
        return input
    }

    @Suppress("DEPRECATION")
    private fun actionPillChip(ui: SettingsUi): Chip {
        val chip = Chip(ui.activity)
        chip.textSize = 13f
        chip.chipMinHeight = ui.dp(32f).toFloat()
        chip.setEnsureMinTouchTargetSize(false)
        chip.chipCornerRadius = ui.dp(16f).toFloat()
        chip.chipStrokeWidth = 0f
        chip.chipStartPadding = ui.dp(8f).toFloat()
        chip.chipEndPadding = ui.dp(8f).toFloat()
        chip.minHeight = ui.dp(32f)
        return chip
    }

    private fun stylePillChip(chip: Chip, ui: SettingsUi, active: Boolean) {
        val bg = if (active) {
            if (ui.dark) 0xFF184974.toInt() else 0xFFD1E4FF.toInt()
        } else {
            BudgetUiKit.surfaceHighColor(ui)
        }
        val fg = if (active) {
            if (ui.dark) 0xFFD1E4FF.toInt() else 0xFF184974.toInt()
        } else {
            ui.muted
        }
        chip.chipBackgroundColor = ColorStateList.valueOf(bg)
        chip.setTextColor(fg)
    }

    private fun tintDialogButtons(dialog: AlertDialog, ui: SettingsUi) {
        dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(ui.accent)
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(ui.muted)
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setTextColor(ui.accent)
    }

    @JvmStatic
    fun show(a: Activity, original: JSONObject, refreshed: Runnable?) {
        if (original.optString("transactionType") == "transfer") {
            Toast.makeText(a, "请从转账详情编辑该记录", Toast.LENGTH_SHORT).show()
            return
        }
        if (BillAccounting.refund(original)) {
            Refunds.edit(a, original, refreshed)
            return
        }
        val ui = SettingsUi.create(a)
        val managed = original.optString("creditInstallmentId", "").isNotEmpty()
        val directionLocked = original.optString("refundOf", "").isNotEmpty() || managed

        val form = ui.col()
        ui.pad(form, 16, 8, 16, 8)
        val scroll = ScrollView(a).apply {
            isVerticalScrollBarEnabled = false
            addView(form)
        }

        val directionPos = intArrayOf(
            if (original.optString("transactionType") == "income") 1 else 0
        )

        val dirGroup = MaterialButtonToggleGroup(a).apply {
            isSingleSelection = true
            isSelectionRequired = true
        }
        val expBtnId = View.generateViewId()
        val incBtnId = View.generateViewId()
        val expBtn = MaterialButton(
            a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            id = expBtnId
            text = "支出"
            textSize = 13f
            insetTop = 0
            insetBottom = 0
            minimumHeight = ui.dp(38f)
        }
        BudgetUiKit.styleToggleButton(expBtn, ui)
        expBtn.isEnabled = !directionLocked

        val incBtn = MaterialButton(
            a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            id = incBtnId
            text = "收入"
            textSize = 13f
            insetTop = 0
            insetBottom = 0
            minimumHeight = ui.dp(38f)
        }
        BudgetUiKit.styleToggleButton(incBtn, ui)
        incBtn.isEnabled = !directionLocked

        dirGroup.addView(expBtn, LinearLayout.LayoutParams(0, ui.dp(38f), 1f))
        dirGroup.addView(incBtn, LinearLayout.LayoutParams(0, ui.dp(38f), 1f))
        dirGroup.check(if (directionPos[0] == 1) incBtnId else expBtnId)
        dirGroup.isEnabled = !directionLocked
        form.addView(dirGroup, LinearLayout.LayoutParams(-1, -2))
        ui.gap(form, 10)

        // Top summary card: category icon + name on left, colored amount on right (matching detail_create_fragment.xml)
        val summaryCard = ui.col()
        summaryCard.background = ui.segmentedShape(ui.surface, 3)
        ui.pad(summaryCard, 16, 12, 16, 12)

        val topRow = ui.row()
        topRow.minimumHeight = ui.dp(48f)
        val categoryIcon = ImageView(a)
        val iconPad = ui.dp(6f)
        categoryIcon.setPadding(iconPad, iconPad, iconPad, iconPad)
        val cilp = LinearLayout.LayoutParams(ui.dp(32f), ui.dp(32f)).apply {
            rightMargin = ui.dp(10f)
        }
        topRow.addView(categoryIcon, cilp)

        val categoryLabel = ui.label("", 16, ui.text, true).apply {
            setSingleLine(true)
        }
        topRow.addView(categoryLabel, LinearLayout.LayoutParams(-2, -2))

        val yuanSign = ui.label("¥", 16, ui.muted, true)
        val ylp = LinearLayout.LayoutParams(-2, -2).apply {
            leftMargin = ui.dp(12f)
        }
        topRow.addView(yuanSign, ylp)

        val amount = EditText(a).apply {
            setSingleLine(true)
            background = null
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(original.optString("amount"))
            textSize = 24f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            isEnabled = !managed
            setPadding(ui.dp(4f), 0, 0, 0)
        }
        topRow.addView(amount, LinearLayout.LayoutParams(0, -2, 1f))
        summaryCard.addView(topRow)

        if (managed) {
            ui.gap(summaryCard, 6)
            val managedHint = ui.label(
                "分期金额和时间由计划维护；可修改下方描述，账户余额保持不变。",
                12,
                ui.muted,
                false
            )
            summaryCard.addView(managedHint)
        }
        form.addView(summaryCard)
        ui.gap(form, 10)

        // Category picker card
        val categoryCard = ui.col()
        categoryCard.background = ui.segmentedShape(ui.surface, 3)
        ui.pad(categoryCard, 12, 10, 12, 8)
        val catHint = ui.label("收支分类", 12, ui.accent, true)
        ui.pad(catHint, 4, 0, 4, 6)
        categoryCard.addView(catHint)
        val categoryHost = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
        }
        categoryCard.addView(categoryHost)
        form.addView(categoryCard)
        ui.gap(form, 10)

        // Details card with 0.5dp hairline dividers
        val originalTimeText = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
            .format(Date(original.optLong("transactionTime")))
        val detailsCard = ui.col()
        detailsCard.background = ui.segmentedShape(ui.surface, 3)
        val whenInput = detailRow(
            ui, detailsCard, "时间", originalTimeText, "yyyy-MM-dd HH:mm",
            InputType.TYPE_CLASS_TEXT, !managed
        )
        detailsCard.addView(hairlineDivider(ui))
        val merchant = detailRow(
            ui, detailsCard, "商户", original.optString("merchant_name"),
            "填写商户名称", InputType.TYPE_CLASS_TEXT, true
        )
        detailsCard.addView(hairlineDivider(ui))
        val remark = detailRow(
            ui, detailsCard, "备注", original.optString("remarks"),
            "添加备注...", InputType.TYPE_CLASS_TEXT, true
        )
        detailsCard.addView(hairlineDivider(ui))
        val locationInput = detailRow(
            ui, detailsCard, "地点", BillExtras.getLocation(original),
            "添加地点", InputType.TYPE_CLASS_TEXT, true
        )
        form.addView(detailsCard)
        ui.gap(form, 10)

        val allAccounts: List<AccountMatcher.AccountOption>
        val accDb = Ledger(a)
        try {
            allAccounts = AccountMatcher.loadAllAccounts(accDb.readableDatabase)
        } finally {
            accDb.close()
        }
        val selectedAccountId = arrayOf(original.optString("accountId", "").trim())
        val accountRow = ui.row()
        accountRow.minimumHeight = ui.dp(52f)
        accountRow.background = ui.segmentedShape(ui.surface, 3)
        ui.pad(accountRow, 16, 6, 16, 6)
        accountRow.addView(
            ui.label("账户", 13, ui.muted, false),
            LinearLayout.LayoutParams(ui.dp(56f), -2)
        )
        val accountValue = ui.label("", 14, if (managed) ui.muted else ui.text, false).apply {
            setSingleLine(true)
            ellipsize = TextUtils.TruncateAt.END
        }
        accountRow.addView(accountValue, LinearLayout.LayoutParams(0, -2, 1f))
        val refreshAccountLabel = Runnable {
            val found = AccountMatcher.findById(allAccounts, selectedAccountId[0])
            if (found != null) {
                accountValue.text = found.displayLabel()
            } else if (selectedAccountId[0].isNotEmpty()) {
                accountValue.text = "已删除账户"
            } else {
                accountValue.text = "不关联账户"
            }
        }
        refreshAccountLabel.run()
        if (!managed) {
            accountRow.setOnClickListener {
                val ids = ArrayList<String>()
                val labels = ArrayList<String>()
                ids.add("")
                labels.add("不关联账户")
                for (opt in allAccounts) {
                    ids.add(opt.id)
                    labels.add(opt.displayLabel())
                }
                MaterialAlertDialogBuilder(a)
                    .setTitle("选择关联账户")
                    .setSingleChoiceItems(
                        labels.toTypedArray(),
                        max(0, ids.indexOf(selectedAccountId[0]))
                    ) { dlg, which ->
                        selectedAccountId[0] = ids[which]
                        refreshAccountLabel.run()
                        dlg.dismiss()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        }
        form.addView(accountRow)
        ui.gap(form, 10)

        // Chip pills row (32dp height, 13sp, #E6E8EE / #272A2F)
        val selectedTags = ArrayList(BillExtras.getTagIds(original))
        val selectedMemberId = arrayOf(BillExtras.getMemberId(original))

        val chipScroll = HorizontalScrollView(a).apply {
            isHorizontalScrollBarEnabled = false
        }
        val chipRow = ui.row()
        val tagsField = actionPillChip(ui)
        val memberField = actionPillChip(ui)
        val mlp = LinearLayout.LayoutParams(-2, -2).apply {
            leftMargin = ui.dp(8f)
        }
        chipRow.addView(tagsField)
        chipRow.addView(memberField, mlp)
        chipScroll.addView(chipRow)
        form.addView(chipScroll)
        ui.gap(form, 10)

        val refreshExtrasLabels = Runnable {
            if (selectedTags.isEmpty()) {
                tagsField.text = "无标签"
                stylePillChip(tagsField, ui, false)
            } else {
                val tagNames = LinkedHashMap<String, String>()
                val db = Ledger(a)
                try {
                    for (t in TagStore.list(db.readableDatabase)) {
                        tagNames[t.id] = t.name
                    }
                } finally {
                    db.close()
                }
                val names = ArrayList<String>()
                for (id in selectedTags) {
                    val n = tagNames[id]
                    names.add(n ?: id)
                }
                tagsField.text = "标签：" + names.joinToString("、")
                stylePillChip(tagsField, ui, true)
            }
            if (selectedMemberId[0].isEmpty()) {
                memberField.text = "不指定成员"
                stylePillChip(memberField, ui, false)
            } else {
                val m: MemberStore.Member?
                val db = Ledger(a)
                try {
                    m = MemberStore.findById(db.readableDatabase, selectedMemberId[0])
                } finally {
                    db.close()
                }
                memberField.text = "成员：" + (m?.displayLabel() ?: selectedMemberId[0])
                stylePillChip(memberField, ui, true)
            }
        }
        refreshExtrasLabels.run()
        tagsField.setOnClickListener {
            TagStore.choose(a, selectedTags) { ids ->
                selectedTags.clear()
                selectedTags.addAll(ids)
                refreshExtrasLabels.run()
            }
        }
        memberField.setOnClickListener {
            MemberStore.choose(a, selectedMemberId[0]) { id ->
                selectedMemberId[0] = id
                refreshExtrasLabels.run()
            }
        }

        val allCategories: List<CategoryStore.Category>
        val categoryLookup: Map<String, CategoryStore.Category>
        val catDb = Ledger(a)
        try {
            val rdb = catDb.readableDatabase
            allCategories = CategoryStore.list(rdb, "all")
            categoryLookup = CategoryStore.byId(rdb)
        } finally {
            catDb.close()
        }
        val current = original.optString("category", "other")
        val selectedCategory = arrayOf(current.ifEmpty { "other" })

        val updateTopAmountAndIcon = Runnable {
            val incoming = directionPos[0] == 1
            val amtColor = if (incoming) BudgetUiKit.okColor(ui) else BudgetUiKit.errorColor(ui)
            amount.setTextColor(amtColor)
            yuanSign.setTextColor(amtColor)

            val found = categoryLookup[selectedCategory[0]]
            val iconKey = found?.iconKey ?: selectedCategory[0]
            val catName = found?.name ?: CategoryStore.displayName(categoryLookup, selectedCategory[0])
            categoryLabel.text = catName
            categoryIcon.setImageResource(ReferenceCategoryIcon.resource(iconKey, catName, incoming))
            val fgTint = if (incoming) {
                if (ui.dark) 0xFF4DDAC8.toInt() else 0xFF006A60.toInt()
            } else {
                if (ui.dark) 0xFFF2B8B5.toInt() else 0xFFB3261E.toInt()
            }
            val bgTint = if (incoming) {
                if (ui.dark) 0xFF005049.toInt() else 0xFFD6EEEB.toInt()
            } else {
                if (ui.dark) 0xFF8C1D18.toInt() else 0xFFF9DEDC.toInt()
            }
            categoryIcon.imageTintList = ColorStateList.valueOf(fgTint)
            categoryIcon.background = ui.shape(bgTint, 16f)
        }

        val renderCategoryPicker = Runnable {
            val incoming = directionPos[0] == 1
            val dirFilter = if (incoming) "income" else "expenses"
            val filtered = ArrayList<CategoryStore.Category>()
            var hasSelected = false
            for (c in allCategories) {
                if (c.matchesDirection(dirFilter)) {
                    filtered.add(c)
                    if (c.id == selectedCategory[0]) hasSelected = true
                }
            }
            if (!hasSelected && filtered.isNotEmpty()) {
                val existingCat = categoryLookup[selectedCategory[0]]
                if (existingCat != null) {
                    filtered.add(0, existingCat)
                } else {
                    filtered.add(
                        0,
                        CategoryStore.Category(
                            selectedCategory[0],
                            CategoryStore.displayName(categoryLookup, selectedCategory[0]),
                            dirFilter,
                            selectedCategory[0],
                            false,
                            0
                        )
                    )
                }
            }
            updateTopAmountAndIcon.run()
            categoryHost.removeAllViews()
            categoryHost.addView(
                CategoryPicker.createCategoryPager(
                    a, filtered, selectedCategory[0], incoming, 4, 2
                ) { cat ->
                    selectedCategory[0] = cat.id
                    updateTopAmountAndIcon.run()
                }
            )
        }

        val originalReimburseStatus = original.optString("reimburseStatus", "")
        val reimburseDone = ReimbursementStore.STATUS_DONE == originalReimburseStatus

        val reimburseRow = ui.row()
        reimburseRow.minimumHeight = ui.dp(52f)
        ui.pad(reimburseRow, 12, 4, 16, 4)
        val reimburseBox = MaterialCheckBox(a).apply {
            buttonTintList = BudgetUiKit.checkTintList(ui)
            setTextColor(ui.text)
            textSize = 14f
            if (reimburseDone) {
                text = "已报销（已在报销批次中结算）"
                isChecked = true
                isEnabled = false
            } else {
                text = "待报销"
                isChecked = ReimbursementStore.STATUS_PENDING == originalReimburseStatus
            }
        }
        reimburseRow.addView(reimburseBox, LinearLayout.LayoutParams(-1, -2))
        reimburseRow.setOnClickListener {
            if (reimburseBox.isEnabled) reimburseBox.toggle()
        }
        form.addView(reimburseRow)

        val optionsGap = View(a)
        form.addView(optionsGap, LinearLayout.LayoutParams(1, ui.dp(2f)))

        val duplicateRow = ui.row()
        duplicateRow.minimumHeight = ui.dp(52f)
        ui.pad(duplicateRow, 12, 4, 16, 4)
        val duplicate = MaterialCheckBox(a).apply {
            buttonTintList = BudgetUiKit.checkTintList(ui)
            text = "标记为疑似重复"
            setTextColor(ui.text)
            textSize = 14f
            isChecked = original.optBoolean("isDuplicate")
        }
        duplicateRow.addView(duplicate, LinearLayout.LayoutParams(-1, -2))
        duplicateRow.setOnClickListener { duplicate.toggle() }
        form.addView(duplicateRow)

        val syncOptionsCorners = Runnable {
            val showReimburse = reimburseDone || directionPos[0] == 0
            reimburseRow.visibility = if (showReimburse) View.VISIBLE else View.GONE
            optionsGap.visibility = if (showReimburse) View.VISIBLE else View.GONE
            reimburseRow.background = ui.segmentedShape(ui.surface, 0)
            duplicateRow.background = ui.segmentedShape(ui.surface, if (showReimburse) 2 else 3)
        }
        syncOptionsCorners.run()

        renderCategoryPicker.run()
        dirGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            directionPos[0] = if (checkedId == incBtnId) 1 else 0
            renderCategoryPicker.run()
            if (!reimburseDone) {
                syncOptionsCorners.run()
            }
        }

        val d = MaterialAlertDialogBuilder(a)
            .setTitle(if (managed) "编辑分期描述" else "编辑账单")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        d.setOnShowListener {
            tintDialogButtons(d, ui)
            d.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                try {
                    val b = JSONObject(original.toString())
                    val n = BigDecimal(amount.text.toString().trim())
                    if (n.signum() < 0 || n.scale() > 2 ||
                        (original.optString("refundOf", "").isNotEmpty() && n.signum() == 0)
                    ) {
                        throw IllegalArgumentException("金额须为非负数且最多两位小数；退款金额须大于零")
                    }
                    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).apply {
                        isLenient = false
                    }
                    val time = whenInput.text.toString().trim()
                    val pos = ParsePosition(0)
                    val parsed = fmt.parse(time, pos)
                    if (parsed == null || pos.index != time.length) {
                        throw IllegalArgumentException("时间格式不正确")
                    }
                    if (!managed) {
                        b.put("amount", n)
                        b.put(
                            "transactionTime",
                            if (time == originalTimeText) original.getLong("transactionTime") else parsed.time
                        )
                        b.put("transactionType", if (directionPos[0] == 1) "income" else "expenses")
                        if (selectedAccountId[0].isEmpty()) {
                            b.remove("accountId")
                            b.remove("accountPostingVersion")
                        } else {
                            b.put("accountId", selectedAccountId[0])
                            b.put("accountPostingVersion", 1)
                        }
                    }
                    b.put("merchant_name", merchant.text.toString().trim())
                    b.put("remarks", remark.text.toString().trim())
                    b.put("category", selectedCategory[0])
                    b.put("isDuplicate", duplicate.isChecked)
                    BillExtras.setTagIds(b, selectedTags)
                    BillExtras.setMemberId(b, selectedMemberId[0])
                    BillExtras.setLocation(b, locationInput.text.toString().trim())
                    if (!reimburseDone) {
                        if (directionPos[0] == 0 && reimburseBox.isChecked) {
                            b.put("reimburseStatus", ReimbursementStore.STATUS_PENDING)
                        } else {
                            b.remove("reimburseStatus")
                        }
                    }
                    val prevAcc = original.optString("accountId", "").trim()
                    val nextAcc = b.optString("accountId", "").trim()
                    val accountChanged = prevAcc != nextAcc
                    if (AccountPosting.linked(original) && !accountChanged) {
                        val change = AccountPosting.delta(b).subtract(AccountPosting.delta(original))
                        if (change.signum() != 0) {
                            val description = if (change.signum() > 0) "增加" else "减少"
                            val confirmDialog = MaterialAlertDialogBuilder(a)
                                .setTitle("确认修改账户余额？")
                                .setMessage("保存后关联账户余额将${description} ¥${change.abs().toPlainString()}。请核对后继续。")
                                .setNegativeButton("取消", null)
                                .setPositiveButton("确认保存") { _, _ -> persist(a, b, original, d, refreshed) }
                                .create()
                            confirmDialog.setOnShowListener { tintDialogButtons(confirmDialog, ui) }
                            confirmDialog.show()
                            return@setOnClickListener
                        }
                    } else if (accountChanged && (AccountPosting.linked(original) || AccountPosting.linked(b))) {
                        val confirmDialog = MaterialAlertDialogBuilder(a)
                            .setTitle("确认更新关联账户？")
                            .setMessage("保存后将同步更新关联账户余额。请核对后继续。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("确认保存") { _, _ -> persist(a, b, original, d, refreshed) }
                            .create()
                        confirmDialog.setOnShowListener { tintDialogButtons(confirmDialog, ui) }
                        confirmDialog.show()
                        return@setOnClickListener
                    }
                    persist(a, b, original, d, refreshed)
                } catch (e: Exception) {
                    Toast.makeText(a, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        d.show()
    }

    private fun persist(
        a: Activity,
        bill: JSONObject,
        expected: JSONObject,
        dialog: AlertDialog,
        refreshed: Runnable?
    ) {
        val db = Ledger(a)
        try {
            db.updateBill(bill, expected)
        } catch (e: Exception) {
            Toast.makeText(a, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
            return
        } finally {
            db.close()
        }
        dialog.dismiss()
        try {
            refreshed?.run()
        } catch (e: Exception) {
            Toast.makeText(a, "账单已保存，页面刷新失败", Toast.LENGTH_LONG).show()
        }
    }
}
