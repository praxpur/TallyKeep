package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * 收款 / 付款确认页（对齐小星记账 detail.PreIncomeConfirmActivity）。
 *
 * 金额居中大字可改（多笔时不可改）、收款账户、收款日期与时间；多笔时可勾选合并为一笔明细。
 */
class PreSettleActivity : Activity() {
    companion object {
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_IDS = "ids"
        private const val EXTRA_AMOUNT = "amount"

        @JvmStatic
        fun start(activity: Activity, kind: String, ids: List<String>, amount: BigDecimal?) {
            val intent = Intent(activity, PreSettleActivity::class.java).apply {
                putExtra(EXTRA_KIND, kind)
                putStringArrayListExtra(EXTRA_IDS, ArrayList(ids))
                if (amount != null) putExtra(EXTRA_AMOUNT, amount.toPlainString())
            }
            activity.startActivity(intent)
        }
    }

    private lateinit var ui: SettingsUi
    private var kind: String = PreStore.KIND_INCOME
    private var ids = ArrayList<String>()
    private var presetAmount: BigDecimal? = null
    private val occurred: Calendar = Calendar.getInstance()
    private var accountId = ""
    private lateinit var amountInput: EditText
    private var accountValue: TextView? = null
    private var dateValue: TextView? = null
    private var timeValue: TextView? = null

    private fun receivable(): Boolean = PreStore.KIND_INCOME == kind

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        kind = intent.getStringExtra(EXTRA_KIND) ?: PreStore.KIND_INCOME
        if (PreStore.KIND_EXPENSE != kind) kind = PreStore.KIND_INCOME
        val incoming = intent.getStringArrayListExtra(EXTRA_IDS)
        if (incoming != null) {
            val unique = LinkedHashSet<String>()
            for (id in incoming) {
                if (id != null && id.trim().isNotEmpty()) unique.add(id.trim())
            }
            ids = ArrayList(unique)
        }
        val preset = intent.getStringExtra(EXTRA_AMOUNT)
        if (!preset.isNullOrEmpty()) {
            presetAmount = try {
                MoneyValues.parse(preset, false)
            } catch (_: RuntimeException) {
                null
            }
        }

        ui = SettingsUi.create(this)
        val root = ui.applyWindow()
        setContentView(root)

        val bar = ui.toolbar(if (receivable()) "收款" else "付款") { finish() }
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))

        val body = ui.col().apply { gravity = Gravity.CENTER_HORIZONTAL }
        ui.pad(body, 16, 8, 16, 16)

        val title = ui.label(if (receivable()) "收款金额" else "付款金额", 13, ui.muted, false).apply {
            gravity = Gravity.CENTER
        }
        body.addView(title)

        amountInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 34f
            setTextColor(ui.text)
            gravity = Gravity.CENTER
            background = null
            isSingleLine = true
        }
        val amountLp = LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = ui.dp(4f)
            bottomMargin = ui.dp(20f)
        }
        body.addView(amountInput, amountLp)

        val accountIds = ArrayList<String>()
        val accountLabels = ArrayList<String>()
        accountIds.add("")
        accountLabels.add("不关联账户")
        var defaultAccount = ""
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            PreStore.ensure(db)
            db.rawQuery(
                "SELECT id, name, account_group FROM asset_accounts ORDER BY sort_order, rowid",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    accountIds.add(c.getString(0))
                    accountLabels.add("${c.getString(1)} · ${c.getString(2)}")
                }
            }
            var selectedTotal = BigDecimal.ZERO
            var pendingMatched = 0
            for (id in ids) {
                val item = PreStore.find(db, id) ?: continue
                if (defaultAccount.isEmpty() && item.accountId.isNotEmpty()) {
                    defaultAccount = item.accountId
                }
                if (item.pending()) {
                    selectedTotal = selectedTotal.add(item.amount)
                    pendingMatched++
                }
            }
            if (presetAmount == null && pendingMatched > 0) {
                presetAmount = selectedTotal
            }
        } finally {
            ledger.close()
        }
        amountInput.setText(presetAmount?.let { PreActivity.formatMoney(it) } ?: "0.00")
        amountInput.setSelection(amountInput.text.length)
        accountId = if (accountIds.contains(defaultAccount)) defaultAccount else ""

        body.addView(buildCard(accountLabels, accountIds), LinearLayout.LayoutParams(-1, -2))

        ui.gap(body, 10)
        body.addView(buildDateTimeCard(), LinearLayout.LayoutParams(-1, -2))

        val mergeCheck = MaterialCheckBox(this).apply {
            text = if (receivable()) "合并为一笔收入明细" else "合并为一笔支出明细"
            textSize = 14f
            setTextColor(ui.text)
            buttonTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(ui.accent, ui.muted)
            )
            isChecked = ids.size > 1
        }
        if (ids.size > 1) {
            val mlp = LinearLayout.LayoutParams(-2, -2).apply {
                topMargin = ui.dp(12f)
                leftMargin = ui.dp(4f)
            }
            body.addView(mergeCheck, mlp)
            amountInput.isEnabled = false
            amountInput.setTextColor(ui.muted)
        }

        val save = ui.primaryButton(if (receivable()) "确认收款" else "确认付款", null).apply {
            setOnClickListener { settle(ids.size > 1 && mergeCheck.isChecked) }
        }
        val saveLp = LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(24f) }
        body.addView(save, saveLp)

        if (ids.size > 1) {
            val hint = ui.label("多笔收付款不支持修改金额", 12, ui.muted, false).apply {
                gravity = Gravity.CENTER
            }
            ui.pad(hint, 0, 10, 0, 0)
            body.addView(hint)
        }

        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun buildCard(labels: List<String>, values: List<String>): LinearLayout {
        val card = ui.col().apply { background = ui.shape(ui.surface, 16f) }

        val row = ui.row()
        ui.pad(row, 16, 14, 16, 14)
        val label = ui.label(if (receivable()) "收款账户" else "付款账户", 15, ui.text, false)
        row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        val accVal = ui.label("", 15, ui.muted, false).apply { gravity = Gravity.END }
        accountValue = accVal
        row.addView(accVal)
        row.setOnClickListener {
            val checked = Math.max(0, values.indexOf(accountId))
            MaterialAlertDialogBuilder(this)
                .setTitle(if (receivable()) "选择收款账户" else "选择付款账户")
                .setSingleChoiceItems(labels.toTypedArray(), checked) { d, which ->
                    accountId = values[which]
                    refreshAccountText()
                    d.dismiss()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        card.addView(row)
        refreshAccountText()
        return card
    }

    private fun buildDateTimeCard(): LinearLayout {
        val card = ui.col().apply { background = ui.shape(ui.surface, 16f) }

        val dateRow = ui.row()
        ui.pad(dateRow, 16, 14, 16, 14)
        dateRow.addView(
            ui.label(if (receivable()) "收款日期" else "付款日期", 15, ui.text, false),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        val dVal = ui.label("", 15, ui.muted, false)
        dateValue = dVal
        dateRow.addView(dVal)
        dateRow.setOnClickListener {
            DatePickerDialog(
                this,
                { _, y, m, d ->
                    occurred.set(Calendar.YEAR, y)
                    occurred.set(Calendar.MONTH, m)
                    occurred.set(Calendar.DAY_OF_MONTH, d)
                    refreshDateTimeText()
                },
                occurred.get(Calendar.YEAR),
                occurred.get(Calendar.MONTH),
                occurred.get(Calendar.DAY_OF_MONTH)
            ).show()
        }
        card.addView(dateRow)

        val timeRow = ui.row()
        ui.pad(timeRow, 16, 14, 16, 14)
        timeRow.addView(
            ui.label(if (receivable()) "收款时间" else "付款时间", 15, ui.text, false),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        val tVal = ui.label("", 15, ui.muted, false)
        timeValue = tVal
        timeRow.addView(tVal)
        timeRow.setOnClickListener {
            TimePickerDialog(
                this,
                { _, h, m ->
                    occurred.set(Calendar.HOUR_OF_DAY, h)
                    occurred.set(Calendar.MINUTE, m)
                    occurred.set(Calendar.SECOND, 0)
                    occurred.set(Calendar.MILLISECOND, 0)
                    refreshDateTimeText()
                },
                occurred.get(Calendar.HOUR_OF_DAY),
                occurred.get(Calendar.MINUTE),
                true
            ).show()
        }
        card.addView(timeRow)
        refreshDateTimeText()
        return card
    }

    private fun refreshAccountText() {
        val tv = accountValue ?: return
        var name = "不关联账户"
        if (accountId.isNotEmpty()) {
            val ledger = Ledger(this)
            try {
                ledger.readableDatabase.rawQuery("SELECT name FROM asset_accounts WHERE id=?", arrayOf(accountId)).use { c ->
                    if (c.moveToFirst()) name = c.getString(0)
                }
            } finally {
                ledger.close()
            }
        }
        tv.text = "$name  ›"
    }

    private fun refreshDateTimeText() {
        dateValue?.text = "${SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(occurred.time)}  ›"
        timeValue?.text = "${SimpleDateFormat("HH:mm", Locale.CHINA).format(occurred.time)}  ›"
    }

    private fun settle(merge: Boolean) {
        var amount: BigDecimal? = null
        if (ids.size == 1) {
            try {
                val parsed = MoneyValues.parse(amountInput.text.toString().trim(), false)
                if (parsed.signum() <= 0) throw IllegalArgumentException("金额须大于零")
                amount = parsed
            } catch (_: RuntimeException) {
                Toast.makeText(this, "请输入正确的金额", Toast.LENGTH_SHORT).show()
                return
            }
        }
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            PreStore.settle(this, db, ids, amount, accountId, occurred.timeInMillis, merge)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                (if (receivable()) "收款失败：" else "付款失败：") + (e.message ?: "未知错误"),
                Toast.LENGTH_LONG
            ).show()
            return
        } finally {
            ledger.close()
        }
        try {
            LedgerWidgets.refreshAll(this)
        } catch (_: RuntimeException) {
            // 桌面组件刷新失败不影响入账结果。
        }
        Toast.makeText(this, if (receivable()) "收款成功" else "付款成功", Toast.LENGTH_SHORT).show()
        setResult(RESULT_OK)
        finish()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
    }
}
