package cn.localledger.app

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId

/** User-reviewed fee eligibility; never declares a bank fee actually waived. */
class AnnualFeeActivity : Activity() {
    companion object {
        private const val NOTIFICATIONS = 4573
    }

    private lateinit var ui: SettingsUi
    private lateinit var account: String
    private var body: LinearLayout? = null
    private var background = 0
    private var surface = 0
    private var ink = 0
    private var muted = 0
    private var accent = 0
    private var primaryContainer = 0
    private var onPrimaryContainer = 0
    private var amountGreen = 0
    private var amountRed = 0

    private fun dp(value: Int): Int = Math.round(value * resources.displayMetrics.density)

    private fun column(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun text(value: String, size: Int, color: Int): TextView = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
    }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    private fun money(value: BigDecimal): String = value.setScale(2, RoundingMode.HALF_UP).toPlainString()

    private fun kind(metric: String): String = when (metric) {
        "amount" -> "交易金额"
        "count" -> "交易次数"
        else -> "交易月数"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        val incoming = intent.getStringExtra("account_id")
        if (incoming == null || incoming.trim().isEmpty()) {
            Toast.makeText(this, "缺少信用账户", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        account = incoming
        show()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (body != null && !isFinishing) show()
    }

    private fun screen(showFab: Boolean) {
        ui = SettingsUi.create(this)
        background = ui.background
        surface = ui.surface
        ink = ui.text
        muted = ui.muted
        accent = ui.accent
        primaryContainer = Color.parseColor(if (ui.dark) "#184974" else "#D1E4FF")
        onPrimaryContainer = Color.parseColor(if (ui.dark) "#D1E4FF" else "#184974")
        amountGreen = Color.parseColor(if (ui.dark) "#5DD4B1" else "#0D7A5F")
        amountRed = Color.parseColor(if (ui.dark) "#FFB4AB" else "#BA1A1A")

        val root = ui.applyWindow()
        setContentView(root)
        root.addView(ui.toolbar("年费达标管理") { finish() })

        val stage = FrameLayout(this)
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))

        val scroll = ScrollView(this).apply { clipToPadding = false }
        val bodyCol = column()
        bodyCol.setPadding(dp(12), dp(8), dp(12), dp(if (showFab) 88 else 24))
        body = bodyCol
        scroll.addView(bodyCol)
        stage.addView(scroll, LinearLayout.LayoutParams(-1, -1))

        if (showFab) {
            val fab = ExtendedFloatingActionButton(this).apply {
                text = "设置年费门槛"
                setIconResource(R.drawable.reference_ic_action_add)
                iconTint = ColorStateList.valueOf(onPrimaryContainer)
                setTextColor(onPrimaryContainer)
                backgroundTintList = ColorStateList.valueOf(primaryContainer)
                rippleColor = ColorStateList.valueOf(withAlpha(accent, 30))
                setOnClickListener { configure(null) }
            }
            val fabLp = FrameLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(dp(16), dp(16), dp(16), dp(16))
            }
            stage.addView(fab, fabLp)
        }
    }

    private fun segmentedCard(title: String, detail: String?, mode: Int, gapDp: Int, action: (() -> Unit)?) {
        val box = column()
        box.setPadding(dp(16), dp(14), dp(16), dp(14))
        box.background = ui.segmentedShape(surface, mode)
        val row = ui.row()
        val col = column()
        col.addView(ui.label(title, 15, ink, true))
        if (!detail.isNullOrEmpty()) {
            val note = ui.label(detail, 12, muted, false)
            note.setPadding(0, dp(4), 0, 0)
            col.addView(note)
        }
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        if (action != null) {
            row.addView(ui.label("›", 22, muted, false))
            box.isClickable = true
            box.isFocusable = true
            box.setOnClickListener { action() }
        }
        box.addView(row)
        val lp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(gapDp) }
        body?.addView(box, lp)
    }

    private fun error(error: Exception) {
        Toast.makeText(this, error.message ?: "操作未完成，请重试", Toast.LENGTH_LONG).show()
    }

    private fun scroll(form: LinearLayout): ScrollView = ScrollView(this).apply { addView(form) }

    private fun form(): LinearLayout = column().apply { setPadding(dp(20), 0, dp(20), 0) }

    private fun field(form: LinearLayout, label: String, initial: String, type: Int): EditText {
        val title = text(label, 14, muted)
        title.setPadding(0, dp(10), 0, 0)
        form.addView(title)
        val input = EditText(this).apply {
            isSingleLine = true
            inputType = type
            setText(initial)
        }
        form.addView(input)
        return input
    }

    private fun show() {
        var rule: AnnualFeeStore.Rule? = null
        var loadError: Exception? = null
        val loadLedger = Ledger(this)
        try {
            val db = loadLedger.writableDatabase
            rule = AnnualFeeStore.read(db, account)
        } catch (e: Exception) {
            loadError = e
        } finally {
            loadLedger.close()
        }
        screen(rule == null && loadError == null)
        if (loadError != null) {
            error(loadError)
            segmentedCard("年费资料读取未完成", loadError.message, 3, 0, null)
            return
        }
        val currentBody = body ?: return
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            if (rule == null) {
                val empty = column().apply { gravity = Gravity.CENTER_HORIZONTAL }
                ui.pad(empty, 24, 36, 24, 36)
                val lottie = LottieAnimationView(this).apply {
                    setAnimation("reference_puzzle.json")
                    repeatCount = LottieDrawable.INFINITE
                    playAnimation()
                }
                empty.addView(lottie, LinearLayout.LayoutParams(dp(180), dp(180)))
                ui.gap(empty, 12)
                val emptyTitle = ui.label("尚未设置年费门槛", 14, muted, false).apply { gravity = Gravity.CENTER }
                empty.addView(emptyTitle)
                ui.gap(empty, 4)
                val emptySub = ui.label("按银行条件选择交易金额、次数或月数；交易须由你明确选入，不自动认定符合条件。", 12, muted, false).apply {
                    gravity = Gravity.CENTER
                }
                empty.addView(emptySub)
                currentBody.addView(empty)
            } else {
                val progress = AnnualFeeStore.progress(db, rule)
                val unit = if (rule.metric == "amount") "元" else if (rule.metric == "count") "次" else "个月"
                segmentedCard(
                    "本周期门槛",
                    "${progress.start} 至 ${progress.end}（不含结束日）\n${kind(rule.metric)}满 ${rule.target}$unit\n时区 ${rule.zone}",
                    0,
                    2,
                    null
                )
                val status = when {
                    !progress.started -> "周期尚未开始"
                    progress.missingCount > 0 -> "存在失效交易，需核对"
                    progress.met -> "账内门槛已达标"
                    else -> "账内门槛尚未达标"
                }
                val statusColor = when {
                    !progress.started -> muted
                    progress.missingCount > 0 -> amountRed
                    progress.met -> amountGreen
                    else -> accent
                }
                val actual = if (rule.metric == "amount") progress.amount else BigDecimal(if (rule.metric == "count") progress.count else progress.months)
                val remaining = BigDecimal(rule.target).subtract(actual).max(BigDecimal.ZERO)

                val statusCard = column()
                ui.pad(statusCard, 16, 14, 16, 14)
                statusCard.background = ui.segmentedShape(surface, 2)
                val statusHeader = ui.row()
                statusHeader.addView(ui.label("达标进度", 15, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
                val statusBadge = ui.label(status, 11, statusColor, true).apply {
                    background = ui.shape(withAlpha(statusColor, 28), 8f)
                }
                ui.pad(statusBadge, 8, 3, 8, 3)
                statusHeader.addView(statusBadge)
                statusCard.addView(statusHeader)
                val remStr = if (rule.metric == "amount") money(remaining) else remaining.stripTrailingZeros().toPlainString()
                val statusDetail = ui.label(
                    "已选交易金额 ¥${money(progress.amount)}\n有效交易 ${progress.count} 次 · ${progress.months} 个自然月\n距所设门槛还需 $remStr$unit\n此结果须以银行确认的免年费条件为准。",
                    12,
                    muted,
                    false
                )
                statusDetail.setPadding(0, dp(6), 0, 0)
                statusCard.addView(statusDetail)
                val scLp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                currentBody.addView(statusCard, scLp)

                currentBody.addView(ui.sectionTitle("达标管理"))
                val currentRule = rule
                segmentedCard("选择合格交易", "手动核实银行条件后选入本周期交易；没有自动全选。", 0, 2) { choose(currentRule) }
                segmentedCard(
                    "编辑门槛与提醒",
                    (if (rule.netRefunds) "按关联退款后的净额统计" else "按原交易金额统计，不扣关联退款") +
                        "\n达标通知" + (if (rule.reminder) "已开启" else "已关闭"),
                    if (progress.missingCount > 0) 1 else 2,
                    if (progress.missingCount > 0) 2 else 10
                ) { configure(currentRule) }
                if (progress.missingCount > 0) {
                    segmentedCard(
                        "清理失效交易关联",
                        "${progress.missingCount} 条本周期选择记录已失效，不参与达标判断。只移除选择关系，不删除账单。",
                        2,
                        10
                    ) {
                        MaterialAlertDialogBuilder(this)
                            .setTitle("清理失效关联？")
                            .setMessage("仅移除已删除或不再符合账户与交易类型的选择关系，账单保持不变。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("清理") { _, _ ->
                                try {
                                    AnnualFeeStore.removeMissing(this, currentRule)
                                } catch (e: Exception) {
                                    error(e)
                                    return@setPositiveButton
                                }
                                show()
                            }
                            .show()
                    }
                }
            }
            segmentedCard(
                "统计说明",
                "这只是账内门槛估算，不代表银行已经免除年费。合格交易由你核实并选择。净额规则会扣减截至目前的关联退款，不区分退款到账账户；净额为零的交易不计次数和月份。交易月数按交易日期所在的自然月去重；任意日起算的一年可能跨13个自然月，此规则不自动等同银行计月方式。",
                3,
                0,
                null
            )
        } catch (e: Exception) {
            error(e)
            segmentedCard("年费资料读取未完成", e.message, 3, 0, null)
        } finally {
            ledger.close()
        }
    }

    private fun configure(expected: AnnualFeeStore.Rule?) {
        val form = form()
        val start = field(
            form,
            "首个年费周期起始日（yyyy-MM-dd）",
            expected?.startDate ?: LocalDate.now().toString(),
            InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE
        )
        val date = text("选择起始日期  ›", 14, accent).apply {
            setPadding(0, dp(8), 0, dp(8))
            setOnClickListener {
                val initial = try {
                    LocalDate.parse(start.text.toString().trim())
                } catch (e: Exception) {
                    LocalDate.now()
                }
                DatePickerDialog(
                    this@AnnualFeeActivity,
                    { _, y, m, d -> start.setText(LocalDate.of(y, m + 1, d).toString()) },
                    initial.year,
                    initial.monthValue - 1,
                    initial.dayOfMonth
                ).show()
            }
        }
        form.addView(date)

        val zone = field(
            form,
            "周期时区",
            expected?.zone ?: ZoneId.systemDefault().id,
            InputType.TYPE_CLASS_TEXT
        )
        form.addView(text("免年费门槛类型", 14, muted))
        val metric = Spinner(this).apply {
            adapter = ArrayAdapter(this@AnnualFeeActivity, android.R.layout.simple_spinner_dropdown_item, arrayOf("交易金额", "交易次数", "交易月数"))
            setSelection(if (expected == null || expected.metric == "amount") 0 else if (expected.metric == "count") 1 else 2)
        }
        form.addView(metric)

        val target = field(
            form,
            "门槛：金额／整数次数／1–12个月",
            expected?.target ?: "",
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        )
        val net = CheckBox(this).apply {
            text = "扣减截至当前的关联退款净额（不区分到账账户）"
            isChecked = expected == null || expected.netRefunds
        }
        form.addView(net)
        val reminder = CheckBox(this).apply {
            text = "账内门槛达标后通知提醒"
            isChecked = expected != null && expected.reminder
        }
        form.addView(reminder)

        val note = text(
            "更改门槛或退款规则后会重算进度，已选交易关系仍保留；不会修改交易或向银行提交免年费申请。提醒需要系统通知权限。",
            12,
            muted
        )
        note.setPadding(0, dp(10), 0, 0)
        form.addView(note)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("设置年费门槛")
            .setView(scroll(form))
            .setNegativeButton("取消", null)
            .setPositiveButton("核对", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                try {
                    val dateValue = LocalDate.parse(start.text.toString().trim()).toString()
                    val zoneValue = ZoneId.of(zone.text.toString().trim()).id
                    val metricValue = arrayOf("amount", "count", "months")[metric.selectedItemPosition]
                    val targetValue = target.text.toString().trim()
                    val netValue = net.isChecked
                    val notifyValue = reminder.isChecked
                    val goal = MoneyValues.parse(targetValue, false)
                    if (goal.signum() <= 0) throw IllegalArgumentException("门槛须大于零")
                    if (metricValue != "amount" &&
                        (goal.stripTrailingZeros().scale() > 0 ||
                            goal > BigDecimal(if (metricValue == "months") 12 else 1000000))
                    ) {
                        throw IllegalArgumentException("次数须为整数，月份须为1–12")
                    }
                    MaterialAlertDialogBuilder(this)
                        .setTitle("保存这项门槛？")
                        .setMessage(
                            "周期起点 $dateValue\n${kind(metricValue)}满 ${goal.toPlainString()}\n" +
                                (if (netValue) "按关联退款后净额" else "按原交易金额") +
                                "\n达标提醒" + (if (notifyValue) "开启" else "关闭") + "。合格交易仍须由你选择。"
                        )
                        .setNegativeButton("返回核对", null)
                        .setPositiveButton("确认保存") { _, _ ->
                            try {
                                AnnualFeeStore.save(
                                    this,
                                    account,
                                    dateValue,
                                    zoneValue,
                                    metricValue,
                                    targetValue,
                                    netValue,
                                    notifyValue,
                                    expected?.revision ?: -1
                                )
                            } catch (e: Exception) {
                                error(e)
                                return@setPositiveButton
                            }
                            dialog.dismiss()
                            show()
                            if (notifyValue) notificationPermission()
                        }
                        .show()
                } catch (e: Exception) {
                    error(e)
                }
            }
        }
        dialog.show()
    }

    private fun notificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATIONS)
        } else if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            Toast.makeText(this, "系统通知已关闭，无法收到年费达标提醒", Toast.LENGTH_LONG).show()
        }
    }

    private fun choose(rule: AnnualFeeStore.Rule) {
        val choices: List<AnnualFeeStore.Choice>
        val ledger = Ledger(this)
        try {
            choices = AnnualFeeStore.choices(ledger.writableDatabase, rule)
        } catch (e: Exception) {
            error(e)
            return
        } finally {
            ledger.close()
        }
        if (choices.isEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("本周期没有可选交易")
                .setMessage("只列出该信用账户明确关联的人民币支出；未关联、退款单、转账及已删除记录不列入。起始周期尚未来临时也可能没有交易。")
                .setPositiveButton("关闭", null)
                .show()
            return
        }
        val selected = HashSet<String>()
        val form = form()
        val note = text(
            "仅选你已核实符合银行免年费条件的交易。选入不会修改原账单。原消费转换分期后仍可作为原银行交易核对；请勿重复选择原额与对应分期本金，除非已核实银行按相应交易计算。",
            13,
            muted
        )
        form.addView(note)
        for (choice in choices) {
            val box = CheckBox(this).apply {
                text = choice.label
                isChecked = choice.selected
                if (choice.selected) selected.add(choice.id)
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(choice.id) else selected.remove(choice.id)
                }
            }
            form.addView(box)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("选择本周期合格交易")
            .setView(scroll(form))
            .setNegativeButton("取消", null)
            .setPositiveButton("保存选择", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                try {
                    AnnualFeeStore.select(this, rule, HashSet(selected))
                } catch (e: Exception) {
                    error(e)
                    return@setOnClickListener
                }
                dialog.dismiss()
                show()
            }
        }
        dialog.show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        for (permission in permissions) {
            if (Manifest.permission.POST_NOTIFICATIONS == permission) {
                CreditDueReminders.requestCheck(this)
            }
        }
    }
}
