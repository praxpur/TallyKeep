package cn.localledger.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import java.math.BigDecimal

/** Account-local statement calculation; it never claims to read a bank's current bill. */
class CreditStatementsActivity : Activity() {
    private lateinit var ui: SettingsUi
    private var account: String? = null
    private var body: LinearLayout? = null
    private var ink = 0
    private var muted = 0
    private var surface = 0
    private var primaryContainer = 0
    private var onPrimaryContainer = 0
    private var amountGreen = 0
    private var amountRed = 0

    private fun dp(n: Int): Int = Math.round(n * resources.displayMetrics.density)

    private fun col(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun money(n: BigDecimal): String = n.setScale(2).toPlainString()

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    public override fun onCreate(state: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(state)
        account = intent.getStringExtra("account_id")
        show()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (body != null) show()
    }

    private fun segmentedCard(title: String, note: String?, mode: Int, gapDp: Int, action: (() -> Unit)?) {
        val box = col()
        box.setPadding(dp(16), dp(14), dp(16), dp(14))
        box.background = ui.segmentedShape(surface, mode)
        val row = ui.row()
        val textCol = col()
        textCol.addView(ui.label(title, 15, ink, true))
        if (!note.isNullOrEmpty()) {
            val description = ui.label(note, 12, muted, false)
            description.setPadding(0, dp(4), 0, 0)
            textCol.addView(description)
        }
        row.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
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

    private fun show() {
        ui = SettingsUi.create(this)
        ink = ui.text
        muted = ui.muted
        surface = ui.surface
        primaryContainer = Color.parseColor(if (ui.dark) "#184974" else "#D1E4FF")
        onPrimaryContainer = Color.parseColor(if (ui.dark) "#D1E4FF" else "#184974")
        amountGreen = Color.parseColor(if (ui.dark) "#5DD4B1" else "#0D7A5F")
        amountRed = Color.parseColor(if (ui.dark) "#FFB4AB" else "#BA1A1A")

        val root = ui.applyWindow()
        setContentView(root)
        root.addView(ui.toolbar("信用账期") { finish() })

        val stage = FrameLayout(this)
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))

        val scroll = ScrollView(this).apply { clipToPadding = false }
        val bodyCol = col()
        bodyCol.setPadding(dp(12), dp(8), dp(12), dp(88))
        body = bodyCol
        scroll.addView(bodyCol)
        stage.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        var canRepay = false
        val currentAccount = account ?: ""
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            val state = CreditLedgerView.load(db, currentAccount)

            val hero = col()
            ui.pad(hero, 16, 16, 16, 16)
            hero.background = ui.segmentedShape(primaryContainer, 3)
            hero.addView(ui.label("账户当前账内余额", 12, onPrimaryContainer, false))
            val actualBal = state.actualBalance ?: BigDecimal.ZERO
            val balTv = ui.label("¥${money(actualBal)}", 24, onPrimaryContainer, true)
            balTv.setPadding(0, dp(4), 0, dp(4))
            hero.addView(balTv)
            hero.addView(ui.label("负数表示欠款；不是银行实时数据。", 11, onPrimaryContainer, false))

            val creditInfo = AccountCreditSettings.read(db, currentAccount)
            val configuredLimit = creditInfo.optString("credit_limit", "")
            if (configuredLimit.isNotEmpty() && state.pending.isEmpty()) {
                val limit = MoneyValues.parse(configuredLimit, false)
                val reserved = CreditInstallmentStore.pendingReserved(db, currentAccount)
                val availTv = ui.label(
                    "账内可用额度估算 ¥${money(limit.add(state.actualBalance).subtract(reserved))}（设置额度 ¥${money(limit)}，未入账分期占额 ¥${money(reserved)}）",
                    11,
                    onPrimaryContainer,
                    false
                )
                availTv.setPadding(0, dp(6), 0, 0)
                hero.addView(availTv)
            }
            val heroLp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
            bodyCol.addView(hero, heroLp)

            bodyCol.addView(ui.sectionTitle("账期设置与工具"))
            segmentedCard("信用期初", "查看或确认开账时的欠款与溢缴构成。", 0, 2) {
                CreditOpening.configure(this, currentAccount) { show() }
            }
            segmentedCard("账期规则", "确认账单日、当天归属、时区与入款分配顺序。", 1, 2) {
                CreditPolicy.configure(this, currentAccount) { show() }
            }
            segmentedCard(
                "更新账期规则版本",
                "仅对生效日期起的新账期生效，不回溯修改已出账快照。",
                1,
                2
            ) {
                try {
                    CreditGapHelper.showEditPolicyVersionDialog(this, currentAccount) { show() }
                } catch (error: Exception) {
                    Toast.makeText(
                        this,
                        error.message ?: "请先确认信用期初与初始账期规则",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            segmentedCard("还款提醒", "选择提前提醒与到期当天提醒；仅使用可核对的账内应还。", 1, 2) {
                CreditDueReminders.show(this, currentAccount) { show() }
            }
            segmentedCard(
                "年费管理",
                "设置门槛并选择符合银行条件的交易，核对账内达标进度。",
                1,
                2
            ) {
                startActivity(Intent(this, AnnualFeeActivity::class.java).putExtra("account_id", currentAccount))
            }
            segmentedCard(
                "信用分期",
                "消费分期、账单分期和未入账占额预览。",
                2,
                10
            ) {
                startActivity(Intent(this, CreditInstallmentsActivity::class.java).putExtra("account_id", currentAccount))
            }

            if (state.pending.isNotEmpty()) {
                bodyCol.addView(ui.sectionTitle("待核对事项"))
                val pCount = state.pending.size
                segmentedCard("账期尚待核对", "记录不足或发生历史变更，暂不显示可直接用于还款的金额。", 0, 2, null)
                for (i in 0 until pCount) {
                    val mode = if (state.closingChanges.isNotEmpty() || i + 1 < pCount) 1 else 2
                    segmentedCard("待核对", state.pending[i], mode, if (mode == 2) 10 else 2, null)
                }
                if (state.closingChanges.isNotEmpty()) {
                    segmentedCard(
                        "复核历史更正",
                        "保留原出账快照，追加更正版本；不修改账户余额。",
                        2,
                        10
                    ) { reviewClosings(state.closingChanges) }
                }
            } else {
                canRepay = true
                val result = state.result!!
                var billed = BigDecimal.ZERO
                var unbilled = BigDecimal.ZERO
                for (bucket in result.buckets) {
                    if (bucket.closed) billed = billed.add(bucket.remaining)
                    else unbilled = unbilled.add(bucket.remaining)
                }

                bodyCol.addView(ui.sectionTitle("账期应还明细"))
                val billedCard = ui.row()
                ui.pad(billedCard, 16, 14, 16, 14)
                billedCard.background = ui.segmentedShape(surface, if (result.buckets.isEmpty()) 3 else 0)
                val bLeft = col()
                bLeft.addView(ui.label("账内已出账未还", 14, ink, true))
                val bSub = ui.label(
                    "待出账欠款 ¥${money(unbilled)} · 溢缴款 ¥${money(result.overpayment)}",
                    12,
                    muted,
                    false
                )
                bSub.setPadding(0, dp(4), 0, 0)
                bLeft.addView(bSub)
                billedCard.addView(bLeft, LinearLayout.LayoutParams(0, -2, 1f))
                billedCard.addView(
                    ui.label("¥${money(billed)}", 16, if (billed.signum() > 0) amountRed else amountGreen, true)
                )
                val bLp = LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(if (result.buckets.isEmpty()) 10 else 2)
                }
                bodyCol.addView(billedCard, bLp)

                if (result.buckets.isEmpty()) {
                    val empty = col().apply { gravity = Gravity.CENTER_HORIZONTAL }
                    ui.pad(empty, 24, 24, 24, 24)
                    val lottie = LottieAnimationView(this).apply {
                        setAnimation("reference_puzzle.json")
                        repeatCount = LottieDrawable.INFINITE
                        playAnimation()
                    }
                    empty.addView(lottie, LinearLayout.LayoutParams(dp(150), dp(150)))
                    ui.gap(empty, 8)
                    val emptyTv = ui.label("暂无账期欠款明细", 13, muted, false).apply { gravity = Gravity.CENTER }
                    empty.addView(emptyTv)
                    bodyCol.addView(empty)
                } else {
                    val bCount = result.buckets.size
                    for (i in 0 until bCount) {
                        val bucket = result.buckets[i]
                        val mode = if (i == bCount - 1) 2 else 1
                        val title = if (bucket.statementDate == null) "开账前已出账合计" else "${bucket.statementDate} 出账"
                        val issued = if (bucket.grossKnown && bucket.issued != null) {
                            (if (bucket.closed) "已出账金额 ¥" else "本期待出账净额 ¥") + money(bucket.issued)
                        } else {
                            "原始出账额未确认，仅保留期初净欠款"
                        }
                        val note = issued +
                            (if (bucket.repaymentDate == null) "\n开账前欠款的原银行还款日未确认" else "\n还款日 ${bucket.repaymentDate}") +
                            (if (bucket.closed) " · 已到出账日" else " · 尚未出账")

                        val bucketCard = ui.row()
                        ui.pad(bucketCard, 16, 12, 16, 12)
                        bucketCard.background = ui.segmentedShape(surface, mode)
                        val bl = col()
                        bl.addView(ui.label(title, 15, ink, true))
                        val bn = ui.label(note, 12, muted, false)
                        bn.setPadding(0, dp(4), 0, 0)
                        bl.addView(bn)
                        bucketCard.addView(bl, LinearLayout.LayoutParams(0, -2, 1f))
                        bucketCard.addView(
                            ui.label(
                                "¥${money(bucket.remaining)}",
                                15,
                                if (bucket.remaining.signum() > 0) amountRed else amountGreen,
                                true
                            )
                        )
                        val lp = LinearLayout.LayoutParams(-1, -2).apply {
                            bottomMargin = dp(if (i + 1 < bCount) 2 else 10)
                        }
                        bodyCol.addView(bucketCard, lp)
                    }
                }

                bodyCol.addView(ui.sectionTitle("记录与说明"))
                val history = StringBuilder()
                for (row in CreditClosings.history(db, currentAccount)) {
                    if (history.isNotEmpty()) history.append("\n")
                    history.append(row)
                }
                segmentedCard(
                    "账内出账与更正记录",
                    if (history.isEmpty()) "尚无已确认的完整账期快照" else history.toString(),
                    0,
                    2,
                    null
                )
                segmentedCard(
                    "统计口径",
                    "已到出账日的完整账期保留账内快照，历史消费变更需复核更正。本页不连接银行，不代替银行账单。",
                    2,
                    0,
                    null
                )
            }
        } catch (error: Exception) {
            segmentedCard(
                "尚不能计算账期",
                error.message ?: "请先核对期初和账期规则。",
                3,
                0,
                null
            )
        } finally {
            ledger.close()
        }

        if (canRepay) {
            val fab = ExtendedFloatingActionButton(this).apply {
                text = "信用还款"
                setIconResource(R.drawable.reference_ic_action_add)
                iconTint = ColorStateList.valueOf(onPrimaryContainer)
                setTextColor(onPrimaryContainer)
                backgroundTintList = ColorStateList.valueOf(primaryContainer)
                rippleColor = ColorStateList.valueOf(withAlpha(ui.accent, 30))
                setOnClickListener { CreditRepayments.create(this@CreditStatementsActivity, currentAccount) { show() } }
            }
            val fabLp = FrameLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(dp(16), dp(16), dp(16), dp(16))
            }
            stage.addView(fab, fabLp)
        }
    }

    private fun reviewClosings(expected: List<CreditClosings.Change>) {
        val form = col()
        form.setPadding(dp(20), 0, dp(20), 0)
        val explanation = StringBuilder("以下为账内历史记录更正，银行原账单不会被修改。原快照将保留，不影响账户余额。\n")
        for (change in expected) {
            explanation.append(change.statementDate).append("：¥").append(change.oldIssued).append(" → ¥").append(change.newIssued).append("\n")
        }
        val summary = TextView(this).apply { text = explanation.toString() }
        form.addView(summary)
        val reason = EditText(this).apply { hint = "更正原因（必填，最多300字）" }
        form.addView(reason)
        val scroll = ScrollView(this).apply { addView(form) }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("复核账内出账更正")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("确认追加更正", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                val note = reason.text.toString().trim()
                if (note.isEmpty() || note.length > 300) {
                    reason.error = "请填写1–300字原因"
                    return@setOnClickListener
                }
                val ledger = Ledger(this)
                try {
                    val db = ledger.writableDatabase
                    db.beginTransaction()
                    try {
                        val currentAccount = account ?: ""
                        val current = CreditLedgerView.load(db, currentAccount)
                        if (current.closingChanges.size != expected.size || current.pending.size != current.closingChanges.size) {
                            throw IllegalStateException("账期状态已变化，请重新查看")
                        }
                        for (change in expected) {
                            var match = false
                            for (actual in current.closingChanges) {
                                if (actual.bucketId == change.bucketId &&
                                    actual.oldVersion == change.oldVersion &&
                                    actual.newHash == change.newHash &&
                                    actual.newIssued == change.newIssued
                                ) {
                                    match = true
                                }
                            }
                            if (!match) throw IllegalStateException("出账记录已变化，请重新复核")
                        }
                        CreditClosings.accept(db, currentAccount, current.closingChanges, note)
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                } catch (error: Exception) {
                    Toast.makeText(this, "更正未保存：${error.message}", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                } finally {
                    ledger.close()
                }
                dialog.dismiss()
                CreditDueReminders.requestCheck(this)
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
