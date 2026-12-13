@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.content.ContentValues
import android.content.res.ColorStateList
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import org.json.JSONObject
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Installments require explicit confirmation; the unique entry key prevents duplicate posting. */
class InstallmentsActivity : Activity() {
    companion object {
        private const val TAB_ALL = 0
        private const val TAB_ACTIVE = 1
        private const val TAB_SETTLED = 2

        @JvmStatic
        fun createTables(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS installment_plans(id TEXT PRIMARY KEY,name TEXT NOT NULL,total_cents TEXT NOT NULL,period_count INTEGER NOT NULL,first_time INTEGER NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS installment_entries(plan_id TEXT NOT NULL,period INTEGER NOT NULL,bill_id TEXT NOT NULL UNIQUE,PRIMARY KEY(plan_id,period))"
            )
        }
    }

    private class PlanRow(
        val id: String,
        val name: String,
        val total: BigInteger,
        val count: Int,
        val posted: Int,
        val first: Long
    )

    private lateinit var ui: SettingsUi
    private var body: LinearLayout? = null
    private var bg = 0
    private var ink = 0
    private var muted = 0
    private var surface = 0
    private var surfaceContainer = 0
    private var accent = 0
    private var primaryContainer = 0
    private var onPrimaryContainer = 0
    private var amountGreen = 0
    private var amountRed = 0
    private var selectedTab = TAB_ALL
    private var currentPlanId: String? = null

    private fun dp(n: Int): Int = Math.round(n * resources.displayMetrics.density)

    private fun col(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    override fun onCreate(b: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(b)
        if (b != null) {
            selectedTab = b.getInt("selectedTab", TAB_ALL)
            currentPlanId = b.getString("currentPlanId")
        }
        val planId = currentPlanId
        if (planId != null) showPeriods(planId) else showPlans()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (body != null) {
            val planId = currentPlanId
            if (planId != null) showPeriods(planId) else showPlans()
        }
    }

    override fun onSaveInstanceState(b: Bundle) {
        b.putInt("selectedTab", selectedTab)
        b.putString("currentPlanId", currentPlanId)
        super.onSaveInstanceState(b)
    }

    override fun onBackPressed() {
        if (currentPlanId != null) {
            currentPlanId = null
            showPlans()
        } else {
            super.onBackPressed()
        }
    }

    private fun screen(title: String, showFab: Boolean) {
        ui = SettingsUi.create(this)
        bg = ui.background
        surface = ui.surface
        surfaceContainer = Color.parseColor(if (ui.dark) "#1D2024" else "#ECEEF4")
        ink = ui.text
        muted = ui.muted
        accent = ui.accent
        primaryContainer = Color.parseColor(if (ui.dark) "#184974" else "#D1E4FF")
        onPrimaryContainer = Color.parseColor(if (ui.dark) "#D1E4FF" else "#184974")
        amountGreen = Color.parseColor(if (ui.dark) "#5DD4B1" else "#0D7A5F")
        amountRed = Color.parseColor(if (ui.dark) "#FFB4AB" else "#BA1A1A")

        val root = ui.applyWindow()
        setContentView(root)
        root.addView(ui.toolbar(title) { onBackPressed() })

        val stage = FrameLayout(this)
        root.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))

        val scroll = ScrollView(this).apply { clipToPadding = false }
        val bodyCol = col()
        bodyCol.setPadding(dp(12), dp(8), dp(12), dp(if (showFab) 88 else 24))
        body = bodyCol
        scroll.addView(bodyCol)
        stage.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        if (showFab) {
            val fab = ExtendedFloatingActionButton(this).apply {
                text = "新增分期"
                setIconResource(R.drawable.reference_ic_action_add)
                iconTint = ColorStateList.valueOf(onPrimaryContainer)
                setTextColor(onPrimaryContainer)
                backgroundTintList = ColorStateList.valueOf(primaryContainer)
                rippleColor = ColorStateList.valueOf(withAlpha(accent, 30))
                setOnClickListener { newPlan() }
            }
            val fabLp = FrameLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(dp(16), dp(16), dp(16), dp(16))
            }
            stage.addView(fab, fabLp)
        }
    }

    private fun date(time: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(time))

    private fun money(cents: BigInteger): String =
        BigDecimal(cents, 2).setScale(2, RoundingMode.UNNECESSARY).toPlainString()

    private fun periodCents(total: BigInteger, count: Int, period: Int): BigInteger {
        val qr = total.divideAndRemainder(BigInteger.valueOf(count.toLong()))
        return qr[0].add(if (period <= qr[1].toInt()) BigInteger.ONE else BigInteger.ZERO)
    }

    private fun periodDate(first: Long, period: Int): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = first
        c.add(Calendar.MONTH, period - 1)
        return c.timeInMillis
    }

    private fun showPlans() {
        currentPlanId = null
        screen("分期管理", true)
        val bodyCol = body ?: return

        val chips = ui.row()
        val labels = arrayOf("全部", "进行中", "已结清")
        for (i in labels.indices) {
            val active = selectedTab == i
            val chip = ui.label(labels[i], 13, if (active) onPrimaryContainer else muted, active).apply {
                gravity = Gravity.CENTER
                background = ui.shape(if (active) primaryContainer else surfaceContainer, 16f)
                setOnClickListener {
                    if (selectedTab != i) {
                        selectedTab = i
                        showPlans()
                    }
                }
            }
            ui.pad(chip, 16, 0, 16, 0)
            val lp = LinearLayout.LayoutParams(0, dp(32), 1f)
            if (i + 1 < labels.size) lp.rightMargin = dp(8)
            chips.addView(chip, lp)
        }
        val chipsLp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        bodyCol.addView(chips, chipsLp)

        val plans = ArrayList<PlanRow>()
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            createTables(db)
            db.rawQuery(
                "SELECT p.id,p.name,p.total_cents,p.period_count,p.first_time,(SELECT COUNT(*) FROM installment_entries e WHERE e.plan_id=p.id) FROM installment_plans p ORDER BY p.rowid DESC",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val count = c.getInt(3)
                    val posted = c.getInt(5)
                    val settled = posted >= count
                    if (selectedTab == TAB_ACTIVE && settled) continue
                    if (selectedTab == TAB_SETTLED && !settled) continue
                    plans.add(PlanRow(c.getString(0), c.getString(1), BigInteger(c.getString(2)), count, posted, c.getLong(4)))
                }
            }
        } finally {
            ledger.close()
        }

        if (plans.isEmpty()) {
            val empty = col().apply { gravity = Gravity.CENTER_HORIZONTAL }
            ui.pad(empty, 24, 36, 24, 36)
            val lottie = LottieAnimationView(this).apply {
                setAnimation("reference_puzzle.json")
                repeatCount = LottieDrawable.INFINITE
                playAnimation()
            }
            empty.addView(lottie, LinearLayout.LayoutParams(dp(180), dp(180)))
            ui.gap(empty, 12)
            val emptyTitle = ui.label("暂无分期计划", 14, muted, false).apply { gravity = Gravity.CENTER }
            empty.addView(emptyTitle)
            ui.gap(empty, 4)
            val emptySub = ui.label("按总金额和期数拆分，点击右下角「新增分期」创建", 12, muted, false).apply {
                gravity = Gravity.CENTER
            }
            empty.addView(emptySub)
            bodyCol.addView(empty)
            return
        }

        val total = plans.size
        for (i in 0 until total) {
            val plan = plans[i]
            val mode = if (total == 1) 3 else if (i == 0) 0 else if (i == total - 1) 2 else 1
            val settled = plan.posted >= plan.count

            val card = ui.row().apply {
                background = ui.segmentedShape(surface, mode)
                isClickable = true
                isFocusable = true
                setOnClickListener { showPeriods(plan.id) }
            }
            ui.pad(card, 16, 14, 16, 14)

            val left = col()
            val titleLine = ui.row()
            val nameTv = ui.label(plan.name, 15, ink, true).apply {
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }
            titleLine.addView(nameTv, LinearLayout.LayoutParams(-2, -2))

            val badge = ui.label(
                if (settled) "已结清" else "进行中",
                10,
                if (settled) amountGreen else onPrimaryContainer,
                true
            ).apply {
                background = ui.shape(if (settled) withAlpha(amountGreen, 28) else primaryContainer, 8f)
            }
            ui.pad(badge, 6, 2, 6, 2)
            val bLp = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) }
            titleLine.addView(badge, bLp)
            left.addView(titleLine)

            val sub = ui.label("已入账 ${plan.posted} / ${plan.count} 期 · 首期 ${date(plan.first)}", 12, muted, false)
            sub.setPadding(0, dp(4), 0, 0)
            left.addView(sub)
            card.addView(left, LinearLayout.LayoutParams(0, -2, 1f))

            val amt = ui.label("¥${money(plan.total)}", 15, if (settled) amountGreen else ink, true).apply {
                isSingleLine = true
            }
            val aLp = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) }
            card.addView(amt, aLp)

            val lp = LinearLayout.LayoutParams(-1, -2)
            if (i + 1 < total) lp.bottomMargin = dp(2)
            bodyCol.addView(card, lp)
        }
    }

    private fun field(form: LinearLayout, hint: String, value: String, number: Boolean): EditText =
        EditText(this).apply {
            isSingleLine = true
            this.hint = hint
            setText(value)
            if (number) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            form.addView(this)
        }

    private fun newPlan() {
        val form = col().apply { setPadding(dp(22), 0, dp(22), 0) }
        val name = field(form, "名称", "", false)
        val amount = field(form, "总金额", "", true)
        val count = field(form, "期数", "", true)
        val first = Calendar.getInstance()
        val dateBtn = Button(this).apply {
            text = date(first.timeInMillis)
            setOnClickListener {
                DatePickerDialog(
                    this@InstallmentsActivity,
                    { _, y, m, d ->
                        first.set(y, m, d)
                        this.text = date(first.timeInMillis)
                    },
                    first.get(Calendar.YEAR),
                    first.get(Calendar.MONTH),
                    first.get(Calendar.DAY_OF_MONTH)
                ).show()
            }
        }
        form.addView(dateBtn)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("新增分期")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                try {
                    val n = name.text.toString().trim()
                    val total = MoneyValues.parse(amount.text.toString().trim(), false)
                    val periods = count.text.toString().trim().toIntOrNull()
                        ?: throw IllegalArgumentException("请输入有效的正整数期数")
                    if (n.isEmpty() || total.signum() <= 0 || periods < 1 || periods > 120) {
                        throw IllegalArgumentException("请填写名称、有效金额和 1–120 期")
                    }
                    val cents = total.movePointRight(2).toBigIntegerExact()
                    if (cents < BigInteger.valueOf(periods.toLong())) {
                        throw IllegalArgumentException("总金额不足以为每期分配一分钱")
                    }
                    val row = ContentValues().apply {
                        put("id", UUID.randomUUID().toString())
                        put("name", n)
                        put("total_cents", cents.toString())
                        put("period_count", periods)
                        put("first_time", first.timeInMillis)
                    }
                    val ledger = Ledger(this)
                    try {
                        val db = ledger.writableDatabase
                        createTables(db)
                        db.insertOrThrow("installment_plans", null, row)
                    } finally {
                        ledger.close()
                    }
                    dialog.dismiss()
                    showPlans()
                } catch (ex: Exception) {
                    Toast.makeText(this, "保存失败：${ex.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }

    private fun showPeriods(id: String) {
        currentPlanId = id
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            createTables(db)
            db.rawQuery("SELECT name,total_cents,period_count,first_time FROM installment_plans WHERE id=?", arrayOf(id)).use { plan ->
                if (!plan.moveToFirst()) {
                    showPlans()
                    return
                }
                val name = plan.getString(0)
                val total = BigInteger(plan.getString(1))
                val count = plan.getInt(2)
                val first = plan.getLong(3)
                screen(name, false)
                val bodyCol = body ?: return

                val posted = HashSet<Int>()
                db.rawQuery("SELECT period FROM installment_entries WHERE plan_id=?", arrayOf(id)).use { c ->
                    while (c.moveToNext()) posted.add(c.getInt(0))
                }

                val headerCard = col()
                ui.pad(headerCard, 16, 14, 16, 14)
                headerCard.background = ui.segmentedShape(primaryContainer, 3)
                headerCard.addView(ui.label("总金额 ¥${money(total)}", 18, onPrimaryContainer, true))
                val hSub = ui.label(
                    "已入账 ${posted.size} / $count 期 · 首期 ${date(first)}\n每期确认一次，入账后可在账单中查看",
                    12,
                    onPrimaryContainer,
                    false
                )
                hSub.setPadding(0, dp(4), 0, 0)
                headerCard.addView(hSub)
                bodyCol.addView(headerCard)

                bodyCol.addView(ui.sectionTitle("分期明细"))

                for (i in 1..count) {
                    val cents = periodCents(total, count, i)
                    val due = periodDate(first, i)
                    val done = posted.contains(i)
                    val mode = if (count == 1) 3 else if (i == 1) 0 else if (i == count) 2 else 1

                    val row = ui.row()
                    ui.pad(row, 16, 12, 16, 12)
                    row.background = ui.segmentedShape(surface, mode)
                    if (!done) {
                        row.isClickable = true
                        row.isFocusable = true
                        row.setOnClickListener { confirm(id, i) }
                    }

                    val left = col()
                    left.addView(ui.label("第 $i / $count 期", 15, ink, false))
                    val dateTv = ui.label(date(due), 12, muted, false)
                    dateTv.setPadding(0, dp(4), 0, 0)
                    left.addView(dateTv)
                    row.addView(left, LinearLayout.LayoutParams(0, -2, 1f))

                    val right = col().apply { gravity = Gravity.END }
                    val amtTv = ui.label("¥${money(cents)}", 15, if (done) amountGreen else ink, true).apply {
                        gravity = Gravity.END
                    }
                    right.addView(amtTv)
                    val statusTv = ui.label(
                        if (done) "已入账" else "点击入账",
                        11,
                        if (done) amountGreen else onPrimaryContainer,
                        true
                    ).apply {
                        background = ui.shape(if (done) withAlpha(amountGreen, 28) else primaryContainer, 8f)
                    }
                    ui.pad(statusTv, 6, 2, 6, 2)
                    val sLp = LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) }
                    right.addView(statusTv, sLp)
                    row.addView(right)

                    val lp = LinearLayout.LayoutParams(-1, -2)
                    if (i < count) lp.bottomMargin = dp(2)
                    bodyCol.addView(row, lp)
                }
            }
        } finally {
            ledger.close()
        }
    }

    private fun confirm(id: String, period: Int) {
        MaterialAlertDialogBuilder(this)
            .setTitle("确认入账？")
            .setMessage("确认后会生成一笔支出账单。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认") { _, _ ->
                val ledger = Ledger(this)
                try {
                    val db = ledger.writableDatabase
                    createTables(db)
                    db.beginTransaction()
                    try {
                        db.rawQuery(
                            "SELECT name,total_cents,period_count,first_time FROM installment_plans WHERE id=?",
                            arrayOf(id)
                        ).use { plan ->
                            if (!plan.moveToFirst()) throw IllegalStateException("分期计划不存在")
                            val count = plan.getInt(2)
                            if (period < 1 || period > count) throw IllegalArgumentException("期数无效")
                            val billId = UUID.randomUUID().toString()
                            val entry = ContentValues().apply {
                                put("plan_id", id)
                                put("period", period)
                                put("bill_id", billId)
                            }
                            db.insertOrThrow("installment_entries", null, entry)
                            val time = periodDate(plan.getLong(3), period)
                            val bill = JSONObject().apply {
                                put("billId", billId)
                                put("transactionTime", time)
                                put("amount", BigDecimal(periodCents(BigInteger(plan.getString(1)), count, period), 2))
                                put("transactionType", "expenses")
                                put("category", "other")
                                put("merchant_name", plan.getString(0))
                                put("type", "installment_bill")
                                put("installmentPlanId", id)
                                put("installmentPeriod", period)
                                put("isDuplicate", false)
                            }
                            val row = ContentValues().apply {
                                put("id", billId)
                                put("transaction_time", time)
                                put("raw", bill.toString())
                            }
                            db.insertOrThrow("bills", null, row)
                            db.setTransactionSuccessful()
                        }
                    } finally {
                        db.endTransaction()
                    }
                    Toast.makeText(this, "已入账", Toast.LENGTH_SHORT).show()
                    showPeriods(id)
                } catch (ex: Exception) {
                    Toast.makeText(this, "入账失败：${ex.message}", Toast.LENGTH_LONG).show()
                } finally {
                    ledger.close()
                }
            }
            .show()
    }
}
