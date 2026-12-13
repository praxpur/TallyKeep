package cn.localledger.app

import android.app.Activity
import android.graphics.Typeface
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/** Shared dialog for confirming or discarding auto-captured bill candidates with category, account, and remark. */
object CandidateConfirmDialog {
    @JvmStatic
    fun show(
        activity: Activity,
        id: String,
        amount: String,
        direction: String,
        status: String,
        source: String,
        merchant: String,
        suggested: String?,
        reason: String,
        method: String,
        duplicate: String,
        timeSource: String,
        time: Long,
        onChanged: Runnable?
    ) {
        val ui = SettingsUi.create(activity)
        val textColor = ui.text
        val mutedColor = ui.muted
        val incoming = "income" == direction
        val amountColor = if (incoming) BudgetUiKit.okColor(ui) else BudgetUiKit.errorColor(ui)

        val box = LinearLayout(activity)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(ui.dp(20f), ui.dp(8f), ui.dp(20f), ui.dp(8f))

        val summaryCard = ui.col()
        summaryCard.background = ui.segmentedShape(ui.surface, 3)
        ui.pad(summaryCard, 14, 12, 14, 12)

        val prefix = "$source  ${if (incoming) "收入" else "支出"}  "
        val moneyText = "¥$amount"
        val headlineSpan = SpannableStringBuilder(prefix + moneyText)
        headlineSpan.setSpan(
            ForegroundColorSpan(amountColor),
            prefix.length,
            headlineSpan.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        val headline = TextView(activity)
        headline.text = headlineSpan
        headline.textSize = 16f
        headline.setTextColor(textColor)
        headline.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        summaryCard.addView(headline)

        val dateText = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(time))
        val meta = TextView(activity)
        meta.text =
            "$dateText · $status" +
                (if (merchant.isEmpty()) "" else "\n商户：$merchant") +
                (if (method.isEmpty()) "" else "\n付款方式：$method") +
                "\n" + (if (reason.isEmpty()) "待确认记录，请选择分类" else reason) +
                (if (duplicate.isEmpty()) "" else "\n⚠ $duplicate") +
                "\n" + (if ("transaction" == timeSource) "时间来自账单页面，请核对。" else "时间为识别时间，请核对。")
        meta.textSize = 13f
        meta.setTextColor(mutedColor)
        val mp = LinearLayout.LayoutParams(-1, -2)
        mp.topMargin = ui.dp(6f)
        summaryCard.addView(meta, mp)
        box.addView(summaryCard)

        val categories: List<CategoryStore.Category>
        val categoryLookup: Map<String, CategoryStore.Category>
        val accounts: List<AccountMatcher.AccountOption>
        val matchedAccountId: String
        val db = Ledger(activity)
        try {
            val rdb = db.readableDatabase
            categories = CategoryStore.list(rdb, if (incoming) "income" else "expenses")
            categoryLookup = CategoryStore.byId(rdb)
            accounts = AccountMatcher.loadCnyAccounts(rdb)
            matchedAccountId = AccountMatcher.resolveAccountId(activity, rdb, method, source)
        } finally {
            db.close()
        }

        val initialId = if (suggested.isNullOrEmpty()) "other" else suggested
        var initialName = CategoryStore.displayName(categoryLookup, initialId)
        for (c in categories) {
            if (c.id == initialId) {
                initialName = c.name
                break
            }
        }
        val selectedCategory = arrayOf(initialId)
        val selectedAccountId = arrayOf(matchedAccountId)

        val catHeader = TextView(activity)
        catHeader.text = "分类（可修改）：$initialName"
        catHeader.textSize = 13f
        catHeader.setTextColor(ui.accent)
        catHeader.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        val chp = LinearLayout.LayoutParams(-1, -2)
        chp.topMargin = ui.dp(14f)
        chp.bottomMargin = ui.dp(6f)
        box.addView(catHeader, chp)

        box.addView(
            CategoryPicker.createCategoryGrid(
                activity,
                categories,
                initialId,
                incoming,
                4
            ) { cat ->
                selectedCategory[0] = cat.id
                catHeader.text = "分类（可修改）：${cat.name}"
            }
        )

        // Account selector row
        val accRow = ui.row()
        accRow.minimumHeight = ui.dp(48f)
        accRow.gravity = Gravity.CENTER_VERTICAL
        accRow.background = ui.segmentedShape(ui.surface, 3)
        ui.pad(accRow, 14, 8, 14, 8)
        accRow.addView(
            ui.label(if (incoming) "收款账户" else "付款账户", 13, mutedColor, false),
            LinearLayout.LayoutParams(-2, -2)
        )
        val accValue = TextView(activity)
        accValue.textSize = 14f
        accValue.setTextColor(textColor)
        accValue.gravity = Gravity.END
        accValue.isSingleLine = true
        accValue.ellipsize = TextUtils.TruncateAt.END
        accRow.addView(accValue, LinearLayout.LayoutParams(0, -2, 1f))

        val rememberAccount = CheckBox(activity)
        rememberAccount.text = "记住此支付方式的关联账户"
        rememberAccount.setTextColor(textColor)
        rememberAccount.buttonTintList = BudgetUiKit.checkTintList(ui)

        val refreshAccount = Runnable {
            val opt = AccountMatcher.findById(accounts, selectedAccountId[0])
            accValue.text = if (opt != null) "${opt.displayLabel()}  ›" else "不关联账户  ›"
            rememberAccount.isEnabled = method.isNotEmpty() && opt != null
            if (opt == null) rememberAccount.isChecked = false
        }
        refreshAccount.run()

        accRow.setOnClickListener {
            val accIds = ArrayList<String>()
            val accLabels = ArrayList<String>()
            accIds.add("")
            accLabels.add("不关联账户")
            for (opt in accounts) {
                accIds.add(opt.id)
                accLabels.add(opt.displayLabel())
            }
            MaterialAlertDialogBuilder(activity)
                .setTitle(if (incoming) "选择收款账户" else "选择付款账户")
                .setSingleChoiceItems(
                    accLabels.toTypedArray(),
                    max(0, accIds.indexOf(selectedAccountId[0]))
                ) { dlg, which ->
                    selectedAccountId[0] = accIds[which]
                    refreshAccount.run()
                    dlg.dismiss()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        val arp = LinearLayout.LayoutParams(-1, -2)
        arp.topMargin = ui.dp(10f)
        box.addView(accRow, arp)

        // Remark input
        val remarkBox = ui.col()
        remarkBox.background = ui.segmentedShape(ui.surface, 3)
        ui.pad(remarkBox, 14, 6, 14, 6)
        val remarkInput = EditText(activity)
        remarkInput.background = null
        remarkInput.hint = "添加账单备注（选填）..."
        remarkInput.setHintTextColor(mutedColor)
        remarkInput.setTextColor(textColor)
        remarkInput.textSize = 14f
        remarkInput.inputType = InputType.TYPE_CLASS_TEXT
        remarkInput.isSingleLine = true
        remarkBox.addView(remarkInput)
        val rmp = LinearLayout.LayoutParams(-1, -2)
        rmp.topMargin = ui.dp(8f)
        box.addView(remarkBox, rmp)

        val remember = CheckBox(activity)
        remember.text = "记住此商户的分类"
        remember.setTextColor(textColor)
        remember.buttonTintList = BudgetUiKit.checkTintList(ui)
        remember.isEnabled = merchant.isNotEmpty() && !status.contains("退款")
        val rp = LinearLayout.LayoutParams(-1, -2)
        rp.topMargin = ui.dp(6f)
        box.addView(remember, rp)

        if (method.isNotEmpty()) {
            val rap = LinearLayout.LayoutParams(-1, -2)
            rap.topMargin = ui.dp(2f)
            box.addView(rememberAccount, rap)
        }

        val scroll = ScrollView(activity)
        scroll.addView(box)

        MaterialAlertDialogBuilder(activity)
            .setTitle("确认识别结果")
            .setView(scroll)
            .setPositiveButton("确认入账") { _, _ ->
                val l = Ledger(activity)
                try {
                    l.confirm(
                        id,
                        selectedCategory[0],
                        remember.isChecked,
                        selectedAccountId[0],
                        remarkInput.text.toString(),
                        rememberAccount.isChecked
                    )
                    LedgerWidgets.refreshAllAsync(activity)
                    onChanged?.run()
                } catch (e: Exception) {
                    Toast.makeText(activity, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    l.close()
                }
            }
            .setNegativeButton("删除候选") { _, _ ->
                val l = Ledger(activity)
                try {
                    l.writableDatabase.delete("candidates", "id=?", arrayOf(id))
                    onChanged?.run()
                } finally {
                    l.close()
                }
            }
            .setNeutralButton("取消", null)
            .show()
    }
}
