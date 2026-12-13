package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import kotlin.math.min
import kotlin.math.roundToInt

/** Refund form dimensions follow detail_refund_activity.xml and widget_keyboard.xml. */
internal class RefundEditor private constructor(
    private val activity: Activity,
    private var quote: RefundStore.Quote,
    private val expectedRefund: JSONObject?,
    private val changed: Runnable
) {
    private val input = AmountInput()
    private val received = Calendar.getInstance()
    private val dark: Boolean
    private val ink: Int
    private val muted: Int
    private val background: Int
    private val low: Int
    private val surface: Int
    private var requestId = UUID.randomUUID().toString()
    private var account: String
    private var remarks = ""
    private var dialog: Dialog? = null
    private lateinit var amount: TextView
    private lateinit var remaining: TextView
    private lateinit var accountValue: TextView
    private lateinit var dateValue: TextView
    private lateinit var timeValue: TextView
    private lateinit var remarkValue: TextView
    private lateinit var saveKey: TextView
    private lateinit var lock: CheckBox
    private var installmentAcknowledged: CheckBox? = null
    private lateinit var operators: LinearLayout
    private var saving = false

    constructor(activity: Activity, quote: RefundStore.Quote, changed: Runnable) :
        this(activity, quote, null, changed)

    constructor(activity: Activity, editing: RefundStore.Editing, changed: Runnable) :
        this(activity, editing.quote, editing.refund, changed)

    init {
        dark =
            (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        ink = if (dark) 0xffe1e2e8.toInt() else 0xff191c20.toInt()
        muted = if (dark) 0xffc3c7cf.toInt() else 0xff42474e.toInt()
        background = if (dark) 0xff101418.toInt() else 0xfff8f9ff.toInt()
        low = if (dark) 0xff191c20.toInt() else 0xfff2f3f9.toInt()
        surface = if (dark) 0xff1d2024.toInt() else 0xffeceef4.toInt()
        account = RefundPreferences.account(activity, direction(), quote.original.optString("accountId", "")) ?: ""
        if (expectedRefund != null) {
            requestId = expectedRefund.optString("billId")
            account = expectedRefund.optString("accountId", "")
            remarks = expectedRefund.optString("remarks")
            received.timeInMillis = expectedRefund.optLong("transactionTime")
            input.set(BigDecimal(expectedRefund.optString("amount")))
        }
    }

    private fun direction(): String = quote.original.optString("transactionType")

    private fun returnedIncome(): Boolean = direction() == "income"

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).roundToInt()

    private fun column(): LinearLayout {
        val view = LinearLayout(activity)
        view.orientation = LinearLayout.VERTICAL
        return view
    }

    private fun text(value: String, size: Int, color: Int): TextView {
        val view = IconTextView(activity)
        view.text = value
        view.textSize = size.toFloat()
        view.setTextColor(color)
        return view
    }

    private fun shape(color: Int, radius: Int): GradientDrawable {
        val result = GradientDrawable()
        result.setColor(color)
        result.cornerRadius = dp(radius).toFloat()
        return result
    }

    private fun refresh() {
        amount.text = input.display()
        remaining.text =
            "原单 ¥" + money(quote.original.optString("amount")) +
                (if (expectedRefund == null) " · 已退 ¥" else " · 其他已退 ¥") +
                money(quote.refunded.toPlainString()) +
                (if (expectedRefund == null) " · 剩余 ¥" else " · 本笔最多 ¥") +
                money(quote.remaining.toPlainString())
        accountValue.text = accountName()
        dateValue.text = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(received.time)
        timeValue.text = SimpleDateFormat("HH:mm", Locale.CHINA).format(received.time)
        remarkValue.text = if (remarks.isEmpty()) "添加备注" else remarks
    }

    private fun money(value: String): String = BigDecimal(value).setScale(2).toPlainString()

    fun show() {
        val root = column()
        root.setBackgroundColor(background)
        SystemBars.apply(root)
        val toolbar = LinearLayout(activity)
        toolbar.gravity = Gravity.CENTER_VERTICAL
        val back = text("", 22, ink)
        icon(back, R.drawable.manual_entry_back, ink)
        back.gravity = Gravity.CENTER
        back.contentDescription = "返回"
        back.setOnClickListener { dialog?.dismiss() }
        toolbar.addView(back, LinearLayout.LayoutParams(dp(56), dp(56)))
        val titleText =
            if (expectedRefund != null) "编辑退款" else if (returnedIncome()) "退回收入" else "退款"
        val title = text(titleText, 20, ink)
        toolbar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(toolbar)

        val scroll = ScrollView(activity)
        scroll.isFillViewport = true
        scroll.isVerticalScrollBarEnabled = false
        val scrollBackground = shape(low, 0)
        val radius = dp(24).toFloat()
        scrollBackground.cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, radius, radius, radius, radius)
        scroll.background = scrollBackground
        val content = column()
        content.setPadding(0, dp(16), 0, dp(16))
        scroll.addView(content)

        val amountTitle = text("退款金额", 16, ink)
        amountTitle.gravity = Gravity.CENTER
        content.addView(amountTitle)

        amount = text("0.00", 32, ink)
        amount.gravity = Gravity.CENTER
        amount.isSingleLine = true
        amount.typeface = ResourcesCompat.getFont(activity, R.font.manual_entry_number)
        amount.contentDescription = "退款金额，由下方键盘输入"
        val amountParams = LinearLayout.LayoutParams(-1, -2)
        amountParams.topMargin = dp(4)
        amountParams.bottomMargin = dp(24)
        content.addView(amount, amountParams)

        remaining = text("", 11, muted)
        remaining.gravity = Gravity.CENTER
        remaining.setPadding(dp(16), 0, dp(16), dp(12))
        content.addView(remaining)

        val accounts = card(content, 0)
        accountValue = option(accounts, if (returnedIncome()) "转出账户" else "转入账户") { chooseAccount() }
        val details = card(content, 12)
        dateValue = option(details, "退款日期") { chooseDate() }
        timeValue = option(details, "退款时间") { chooseTime() }
        remarkValue = option(details, "备注") { editRemark() }

        val ui = SettingsUi.create(activity)
        lock = CheckBox(activity)
        lock.text = if (returnedIncome()) "锁定退款转出账户" else "锁定退款转入账户"
        lock.setTextColor(ink)
        lock.buttonTintList = BudgetUiKit.checkTintList(ui)
        lock.isChecked = RefundPreferences.locked(activity, direction())

        val lockRow = LinearLayout(activity)
        lockRow.gravity = Gravity.CENTER_VERTICAL
        lockRow.setPadding(dp(16), dp(4), dp(8), 0)
        lockRow.addView(lock, LinearLayout.LayoutParams(0, -2, 1f))
        val help = text("ⓘ", 20, muted)
        help.gravity = Gravity.CENTER
        help.contentDescription = "锁定退款账户说明"
        help.setOnClickListener {
            MaterialAlertDialogBuilder(activity)
                .setTitle("锁定退款账户")
                .setMessage(
                    if (returnedIncome()) {
                        "勾选后，后续收入退款固定使用此次选择的账户转出；不勾选则默认使用原账户。"
                    } else {
                        "勾选后，后续支出退款固定转入此次选择的账户；不勾选则默认退回原账户。"
                    }
                )
                .setPositiveButton("知道了", null)
                .show()
        }
        lockRow.addView(help, LinearLayout.LayoutParams(dp(48), dp(48)))
        content.addView(lockRow)

        if (!quote.original.optString("creditInstallmentId").isEmpty()) {
            val ack = CheckBox(activity)
            ack.text = InstallmentRefundPolicy.NOTE + "\n我已核对本次仅退回已入账金额"
            ack.setTextColor(ink)
            ack.buttonTintList = BudgetUiKit.checkTintList(ui)
            ack.setPadding(dp(16), dp(8), dp(16), 0)
            content.addView(ack)
            installmentAcknowledged = ack
        }

        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(keyboard(), LinearLayout.LayoutParams(-1, dp(240)))

        val dlg = Dialog(activity, R.style.AppTheme)
        dialog = dlg
        dlg.setContentView(root)
        dlg.setOnShowListener {
            val window = dlg.window
            if (window != null) {
                window.setBackgroundDrawableResource(android.R.color.transparent)
                window.setLayout(-1, -1)
                @Suppress("DEPRECATION")
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                @Suppress("DEPRECATION")
                window.statusBarColor = background
                @Suppress("DEPRECATION")
                window.navigationBarColor = background
                val controller = WindowInsetsControllerCompat(window, window.decorView)
                controller.isAppearanceLightStatusBars = !dark
                controller.isAppearanceLightNavigationBars = !dark
            }
        }
        refresh()
        dlg.show()
    }

    private fun card(parent: LinearLayout, margin: Int): LinearLayout {
        val box = column()
        box.background = shape(surface, 16)
        val params = LinearLayout.LayoutParams(-1, -2)
        params.setMargins(dp(8), dp(margin), dp(8), 0)
        parent.addView(box, params)
        return box
    }

    private fun option(card: LinearLayout, title: String, action: Runnable): TextView {
        val row = LinearLayout(activity)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(16), dp(16), dp(12), dp(16))
        row.minimumHeight = dp(52)
        val label = text(title, 15, ink)
        label.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        row.addView(label)
        val value = text("", 14, muted)
        value.gravity = Gravity.END
        value.maxLines = 1
        value.ellipsize = TextUtils.TruncateAt.END
        value.setPadding(dp(16), 0, dp(2), 0)
        row.addView(value, LinearLayout.LayoutParams(0, -2, 1f))
        val arrow = text("", 20, muted)
        icon(arrow, R.drawable.refund_ic_arrow_right_small, muted)
        row.addView(arrow, LinearLayout.LayoutParams(dp(12), dp(12)))
        row.isClickable = true
        row.isFocusable = true
        row.setOnClickListener { action.run() }
        card.addView(row)
        return value
    }

    private fun chooseDate() {
        DatePickerDialog(
            activity,
            { _, y, m, d ->
                received.set(Calendar.DAY_OF_MONTH, 1)
                received.set(Calendar.YEAR, y)
                received.set(Calendar.MONTH, m)
                received.set(Calendar.DAY_OF_MONTH, d)
                refresh()
            },
            received.get(Calendar.YEAR),
            received.get(Calendar.MONTH),
            received.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    private fun chooseTime() {
        TimePickerDialog(
            activity,
            { _, h, m ->
                received.set(Calendar.HOUR_OF_DAY, h)
                received.set(Calendar.MINUTE, m)
                received.set(Calendar.SECOND, 0)
                received.set(Calendar.MILLISECOND, 0)
                refresh()
            },
            received.get(Calendar.HOUR_OF_DAY),
            received.get(Calendar.MINUTE),
            true
        ).show()
    }

    private fun accountName(): String {
        if (account.isEmpty()) return "不关联账户"
        val ledger = Ledger(activity)
        try {
            ledger.readableDatabase.rawQuery(
                "SELECT name FROM asset_accounts WHERE id=?",
                arrayOf(account)
            ).use { cursor ->
                if (cursor.moveToFirst()) return cursor.getString(0)
            }
        } finally {
            ledger.close()
        }
        return "账户已移除，请重新选择"
    }

    private fun chooseAccount() {
        val ids = ArrayList<String>()
        val names = ArrayList<String>()
        ids.add("")
        names.add("不关联账户")
        val ledger = Ledger(activity)
        try {
            AccountProfiles.ensure(ledger.writableDatabase)
            ledger.readableDatabase.rawQuery(
                "SELECT a.id,a.name FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE p.currency IS NULL OR p.currency='' OR p.currency='CNY' ORDER BY a.sort_order,a.rowid",
                null
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    ids.add(cursor.getString(0))
                    names.add(cursor.getString(1))
                }
            }
        } catch (e: Exception) {
            error(e)
            return
        } finally {
            ledger.close()
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(if (returnedIncome()) "退款转出账户" else "退款转入账户")
            .setSingleChoiceItems(names.toTypedArray(), ids.indexOf(account)) { d, index ->
                account = ids[index]
                refresh()
                d.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun editRemark() {
        val ui = SettingsUi.create(activity)
        val form = column()
        form.setPadding(dp(20), dp(8), dp(20), 0)
        val field = EditText(activity)
        field.hint = "退款备注"
        field.setText(remarks)
        field.minLines = 2
        BudgetUiKit.styleEditText(field, ui)
        form.addView(field)
        val common = MaterialButton(activity)
        common.text = "常用备注"
        BudgetUiKit.styleOutlinedButton(common, ui, ui.accent, BudgetUiKit.outlineVariantColor(ui))
        common.cornerRadius = dp(20)
        common.setOnClickListener { CommonRemarks.choose(activity, field) }
        val cp = LinearLayout.LayoutParams(-1, -2)
        cp.topMargin = dp(10)
        form.addView(common, cp)
        MaterialAlertDialogBuilder(activity)
            .setTitle("备注")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                remarks = field.text.toString().trim()
                refresh()
            }
            .show()
    }

    private fun keyboard(): LinearLayout {
        val keys = LinearLayout(activity)
        keys.setPadding(0, dp(8), 0, dp(8))
        keys.isBaselineAligned = false
        val digits = column()
        digits.setPadding(dp(8), 0, dp(8), 0)
        val rows = arrayOf(
            arrayOf("1", "2", "3"),
            arrayOf("4", "5", "6"),
            arrayOf("7", "8", "9"),
            arrayOf("计算", "0", ".")
        )
        for (labels in rows) {
            val row = LinearLayout(activity)
            for (i in labels.indices) {
                val key = labels[i]
                val button = key(key, low, ink, 30)
                val params = LinearLayout.LayoutParams(0, -1, 1f)
                if (i == 1) params.setMargins(dp(8), 0, dp(8), 0)
                row.addView(button, params)
                if (key == "计算") {
                    button.text = ""
                    icon(button, R.drawable.manual_entry_calculate, ink)
                    button.contentDescription = "计算器"
                    button.setOnClickListener { toggleCalculator() }
                } else {
                    button.setOnClickListener {
                        try {
                            input.digit(key)
                            refresh()
                        } catch (e: Exception) {
                            error(e)
                        }
                    }
                }
            }
            digits.addView(row, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        keys.addView(digits, LinearLayout.LayoutParams(0, -1, 1f))

        operators = column()
        operators.visibility = View.GONE
        for (operator in arrayOf("+", "−", "×", "÷")) {
            val button = key(operator, low, ink, 30)
            button.setOnClickListener {
                try {
                    input.operation(operator)
                    refresh()
                } catch (e: Exception) {
                    error(e)
                }
            }
            operators.addView(button, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val operatorParams = LinearLayout.LayoutParams(dp(48), -1)
        operatorParams.rightMargin = dp(8)
        keys.addView(operators, operatorParams)

        val tertiaryContainer = if (dark) 0xff52405f.toInt() else 0xfff2daff.toInt()
        val onTertiaryContainer = if (dark) 0xfff2daff.toInt() else 0xff251432.toInt()
        val primaryContainer = if (dark) 0xff184974.toInt() else 0xffd1e4ff.toInt()
        val onPrimaryContainer = if (dark) 0xffd1e4ff.toInt() else 0xff184974.toInt()

        val actions = column()
        val delete = key("", tertiaryContainer, onTertiaryContainer, 30)
        icon(delete, R.drawable.manual_entry_backspace, onTertiaryContainer)
        delete.contentDescription = "删除一位，长按清空"
        delete.setOnClickListener {
            input.backspace()
            refresh()
        }
        delete.setOnLongClickListener {
            input.clear()
            refresh()
            true
        }
        actions.addView(delete, LinearLayout.LayoutParams(-1, 0, 1f))

        val again = key("再记", primaryContainer, onPrimaryContainer, 30)
        again.textSize = 14f
        again.setOnClickListener { save(true) }
        actions.addView(again, LinearLayout.LayoutParams(-1, 0, 1f))

        saveKey = key("保存", primaryContainer, onPrimaryContainer, 16)
        saveKey.textSize = 14f
        saveKey.setOnClickListener {
            if (operators.visibility == View.VISIBLE) {
                try {
                    input.finish()
                    refresh()
                    toggleCalculator()
                } catch (e: Exception) {
                    error(e)
                }
            } else {
                save(false)
            }
        }
        actions.addView(saveKey, LinearLayout.LayoutParams(-1, 0, 2f))
        val actionParams = LinearLayout.LayoutParams(dp(68), -1)
        actionParams.rightMargin = dp(8)
        keys.addView(actions, actionParams)
        return keys
    }

    private fun key(value: String, color: Int, textColor: Int, radius: Int): TextView {
        val button = text(value, 20, textColor)
        button.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
        button.gravity = Gravity.CENTER
        val rounded = shape(color, radius)
        val inset = InsetDrawable(rounded, 0, dp(4), 0, dp(4))
        button.background = inset
        button.isClickable = true
        button.isFocusable = true
        if (value.matches(Regex("[0-9.]"))) {
            button.typeface = ResourcesCompat.getFont(activity, R.font.manual_entry_number)
        }
        return button
    }

    private fun icon(view: TextView, resource: Int, color: Int) {
        var iconDrawable = ContextCompat.getDrawable(activity, resource)
        if (iconDrawable != null) {
            iconDrawable = iconDrawable.mutate()
            iconDrawable.setTint(color)
            (view as IconTextView).icon = iconDrawable
            view.invalidate()
        }
    }

    private inner class IconTextView(context: Context) : AppCompatTextView(context) {
        var icon: Drawable? = null

        override fun onDraw(canvas: Canvas) {
            val d = icon
            if (d == null) {
                super.onDraw(canvas)
                return
            }
            val w = min(if (d.intrinsicWidth > 0) d.intrinsicWidth else dp(24), width)
            val h = min(if (d.intrinsicHeight > 0) d.intrinsicHeight else dp(24), height)
            val left = (width - w) / 2
            val top = (height - h) / 2
            d.setBounds(left, top, left + w, top + h)
            d.draw(canvas)
        }
    }

    private fun toggleCalculator() {
        val show = operators.visibility != View.VISIBLE
        operators.visibility = if (show) View.VISIBLE else View.GONE
        saveKey.text = if (show) "＝" else "保存"
    }

    private fun save(againInput: Boolean) {
        if (saving) return
        val again = if (expectedRefund != null) false else againInput
        try {
            val value = input.finish()
            refresh()
            if (lock.isChecked && account.isEmpty()) {
                throw IllegalArgumentException("请先选择要锁定的退款账户")
            }
            saving = true
            RefundStore.save(
                activity,
                quote,
                requestId,
                value,
                received.timeInMillis,
                account,
                remarks,
                installmentAcknowledged == null || installmentAcknowledged?.isChecked == true,
                expectedRefund
            )
        } catch (e: Exception) {
            saving = false
            error(e)
            return
        }
        try {
            RefundPreferences.save(activity, direction(), lock.isChecked, account)
        } catch (_: RuntimeException) {
            Toast.makeText(activity, "退款已保存，账户偏好未保存", Toast.LENGTH_LONG).show()
        }
        Toast.makeText(activity, "退款单已保存", Toast.LENGTH_SHORT).show()
        if (again) {
            try {
                quote = RefundStore.quote(activity, quote.original.getString("billId"))
                requestId = UUID.randomUUID().toString()
                input.clear()
                received.timeInMillis = System.currentTimeMillis()
                remarks = ""
                installmentAcknowledged?.isChecked = false
                refresh()
                if (quote.remaining.signum() == 0) dialog?.dismiss()
            } catch (_: Exception) {
                dialog?.dismiss()
                Toast.makeText(activity, "退款已保存，请重新打开核对剩余金额", Toast.LENGTH_LONG).show()
            }
        } else {
            dialog?.dismiss()
        }
        saving = false
        try {
            changed.run()
        } catch (_: Exception) {
            Toast.makeText(activity, "退款已保存，页面刷新失败", Toast.LENGTH_LONG).show()
        }
    }

    private fun error(error: Exception) {
        Toast.makeText(activity, error.message, Toast.LENGTH_LONG).show()
    }
}
