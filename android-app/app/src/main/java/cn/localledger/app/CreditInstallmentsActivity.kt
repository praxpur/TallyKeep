@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Objects

/** Explicit credit installment preview; creating a plan does not initiate a bank payment. */
class CreditInstallmentsActivity : Activity() {
    companion object {
        private val DATE_TIME: DateTimeFormatter =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT)
        private const val TAB_ALL = 0
        private const val TAB_ACTIVE = 1
        private const val TAB_ENDED = 2
        private val MAIN = Handler(Looper.getMainLooper())

        private fun conversionName(bill: JSONObject): String {
            var name = bill.optString("merchant_name", "").trim()
            if (name.isEmpty()) name = bill.optString("product_name", "").trim()
            return if (name.isEmpty()) "消费分期" else name
        }

        @JvmStatic
        fun startConversion(activity: Activity, bill: JSONObject) {
            val account = bill.optString("accountId", "").trim()
            val id = bill.optString("billId", "").trim()
            if (account.isEmpty() || id.isEmpty()) {
                Toast.makeText(activity, "请先明确原消费的信用账户并核对期初，不能猜测未关联账单的账户影响", Toast.LENGTH_LONG).show()
                return
            }
            val ledger = Ledger(activity)
            try {
                CreditInstallmentStore.conversionSource(ledger.writableDatabase, account, id)
            } catch (error: Exception) {
                Toast.makeText(activity, error.message ?: "原消费暂不能转换，请先核对", Toast.LENGTH_LONG).show()
                return
            } finally {
                ledger.close()
            }
            activity.startActivity(
                Intent(activity, CreditInstallmentsActivity::class.java)
                    .putExtra("account_id", account)
                    .putExtra("source_bill_id", id)
            )
        }

        @JvmStatic
        fun openChooser(activity: Activity) {
            val ids = ArrayList<String>()
            val names = ArrayList<String>()
            val ledger = Ledger(activity)
            try {
                val db = ledger.writableDatabase
                AccountProfiles.ensure(db)
                db.rawQuery(
                    "SELECT a.id,a.name FROM asset_accounts a JOIN account_profiles p ON a.id=p.account_id WHERE p.account_type='credit' AND p.currency='CNY' ORDER BY a.sort_order,a.rowid",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        ids.add(c.getString(0))
                        names.add(c.getString(1))
                    }
                }
            } catch (_: Exception) {
                Toast.makeText(activity, "无法读取信用账户", Toast.LENGTH_LONG).show()
                return
            } finally {
                ledger.close()
            }
            if (ids.isEmpty()) {
                Toast.makeText(activity, "请先添加人民币信用账户并确认期初和账期", Toast.LENGTH_LONG).show()
                return
            }
            MaterialAlertDialogBuilder(activity)
                .setTitle("选择信用账户")
                .setItems(names.toTypedArray()) { _, i ->
                    activity.startActivity(Intent(activity, CreditInstallmentsActivity::class.java).putExtra("account_id", ids[i]))
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private class Review(
        val draft: Draft,
        val changes: Map<Int, CreditInstallmentMath.Amounts>,
        val financial: CreditInstallmentStore.FinancialPreview
    )

    private class SettlementDraft(
        val plan: CreditInstallmentStore.Plan,
        val chargedFee: BigDecimal,
        val extraFee: BigDecimal,
        var reason: String
    )

    private class SettlementReview(
        val draft: SettlementDraft,
        val result: CreditInstallmentStore.SettlementPreview
    )

    /** Retains an in-flight review/save across rotation without reopening or repeating a write. */
    private class Retained {
        var preview: Draft? = null
        var detail: String? = null
        var sourceBillId = ""
        var conversionFormOpened = false
        @Volatile var creating = false
        @Volatile var reviewing = false
        @Volatile var review: Review? = null
        @Volatile var settlementReview: SettlementReview? = null
        @Volatile var createdId: String? = null
        @Volatile var successMessage: String? = null
        @Volatile var failure: Exception? = null
        var owner: WeakReference<CreditInstallmentsActivity?> = WeakReference(null)

        fun dispatch() {
            MAIN.post { owner.get()?.deliverResult() }
        }
    }

    private class Draft {
        var name = ""
        var kind = ""
        var zone = ""
        var feeMode = ""
        var remainder = ""
        var category = ""
        var feeCategory = ""
        var remarks = ""
        var bucket = ""
        var reason = ""
        var sourceBillId = ""
        var total: BigDecimal = BigDecimal.ZERO
        var fee: BigDecimal = BigDecimal.ZERO
        var count = 0
        var already = 0
        var firstTime = 0L
        var includePrincipal = false
        var includeFee = false
        var automatic = false
        val changes = HashMap<Int, CreditInstallmentMath.Amounts>()
    }

    private lateinit var ui: SettingsUi
    private lateinit var account: String
    private var detailId: String? = null
    private var sourceBillId = ""
    private var preview: Draft? = null
    private var body: LinearLayout? = null
    private var ink = 0
    private var muted = 0
    private var surface = 0
    private var surfaceContainer = 0
    private var accent = 0
    private var background = 0
    private var primaryContainer = 0
    private var onPrimaryContainer = 0
    private var amountGreen = 0
    private var amountRed = 0
    private var selectedTab = TAB_ALL
    private var creating = false
    private var reviewing = false
    private var resumed = false
    private var work: Retained? = null

    private fun dp(value: Int): Int = Math.round(value * resources.displayMetrics.density)

    private fun col(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun money(value: BigDecimal): String = value.setScale(2).toPlainString()

    private fun date(millis: Long, zone: String): String =
        DATE_TIME.format(Instant.ofEpochMilli(millis).atZone(ZoneId.of(zone)))

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    override fun onCreate(saved: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(saved)
        val incomingAccount = intent.getStringExtra("account_id")
        if (incomingAccount == null || incomingAccount.trim().isEmpty()) {
            Toast.makeText(this, "缺少信用账户", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        account = incomingAccount
        val retained = lastNonConfigurationInstance
        val currentWork = if (retained is Retained) retained else Retained()
        work = currentWork
        currentWork.owner = WeakReference(this)
        if (retained is Retained) {
            preview = currentWork.preview
            detailId = currentWork.detail
        } else if (saved != null) {
            detailId = saved.getString("detail")
        } else {
            detailId = intent.getStringExtra("plan_id")
        }
        sourceBillId = when {
            retained is Retained -> currentWork.sourceBillId
            saved != null -> saved.getString("sourceBillId", "") ?: ""
            else -> intent.getStringExtra("source_bill_id") ?: ""
        }
        currentWork.sourceBillId = sourceBillId
        if (saved != null) {
            selectedTab = saved.getInt("selectedTab", TAB_ALL)
            if (retained !is Retained) {
                currentWork.conversionFormOpened = saved.getBoolean("conversionFormOpened", false)
            }
        }
        creating = currentWork.creating
        reviewing = currentWork.reviewing
        render()
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        resumed = true
        val currentWork = work ?: return
        creating = currentWork.creating
        reviewing = currentWork.reviewing
        if (body != null) render()
        deliverResult()
        if (sourceBillId.isNotEmpty() &&
            !currentWork.conversionFormOpened &&
            preview == null &&
            detailId == null &&
            !creating &&
            !reviewing
        ) {
            currentWork.conversionFormOpened = true
            createForm(null)
        }
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    override fun onRetainNonConfigurationInstance(): Any? {
        work?.let {
            it.preview = preview
            it.detail = detailId
            it.sourceBillId = sourceBillId
        }
        return work
    }

    override fun onDestroy() {
        val currentWork = work
        if (currentWork != null && currentWork.owner.get() === this) {
            currentWork.owner.clear()
        }
        super.onDestroy()
    }

    override fun onSaveInstanceState(saved: Bundle) {
        saved.putInt("selectedTab", selectedTab)
        saved.putString("detail", detailId)
        saved.putString("sourceBillId", sourceBillId)
        saved.putBoolean("conversionFormOpened", work != null && work!!.conversionFormOpened)
        super.onSaveInstanceState(saved)
    }

    override fun onBackPressed() {
        if (creating || reviewing) {
            Toast.makeText(this, if (creating) "正在保存，请稍候" else "正在核对，请稍候", Toast.LENGTH_SHORT).show()
            return
        }
        val dId = detailId
        if (preview != null) {
            preview = null
            showList()
        } else if (dId != null) {
            detailId = null
            showList()
        } else {
            super.onBackPressed()
        }
    }

    private fun render() {
        val currentPreview = preview
        val currentDetail = detailId
        if (currentPreview != null) showPreview(currentPreview)
        else if (currentDetail != null) showDetail(currentDetail)
        else showList()
    }

    private fun screen(title: String, showFab: Boolean = false) {
        ui = SettingsUi.create(this)
        background = ui.background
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
                text = if (sourceBillId.isEmpty()) "新建分期" else "转换分期"
                setIconResource(R.drawable.reference_ic_action_add)
                iconTint = ColorStateList.valueOf(onPrimaryContainer)
                setTextColor(onPrimaryContainer)
                backgroundTintList = ColorStateList.valueOf(primaryContainer)
                rippleColor = ColorStateList.valueOf(withAlpha(accent, 30))
                setOnClickListener { createForm(null) }
            }
            val fabLp = FrameLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(dp(16), dp(16), dp(16), dp(16))
            }
            stage.addView(fab, fabLp)
        }
    }

    private fun periodCard(
        plan: CreditInstallmentStore.Plan,
        item: CreditInstallmentStore.Item,
        status: String,
        execute: (() -> Unit)?,
        mode: Int,
        gapDp: Int
    ) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = ui.segmentedShape(surface, mode)
        }
        val posted = "posted" == item.status || "settled" == item.status
        val left = col()
        val right = col().apply { gravity = Gravity.END }
        val count = ui.label("第 ${item.index} 期 · $status", 14, ink, true)
        left.addView(count)
        val whenView = ui.label(date(item.dueAt, plan.zone), 11, muted, false)
        whenView.setPadding(0, dp(4), 0, 0)
        left.addView(whenView)
        val amount = ui.label("¥${money(item.principal.add(item.fee))}", 14, if (posted) amountGreen else ink, true).apply {
            gravity = Gravity.END
        }
        right.addView(amount)
        val breakdown = ui.label("本金 ${money(item.principal)} · 手续费 ${money(item.fee)}", 11, muted, false).apply {
            gravity = Gravity.END
        }
        breakdown.setPadding(0, dp(4), 0, 0)
        right.addView(breakdown)
        box.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(right, LinearLayout.LayoutParams(0, -2, 1f))

        val action: (() -> Unit)? = execute ?: if ("posted" == item.status) {
            { InstallmentBillDetails.list(this, plan.id, item.index) { showDetail(plan.id) } }
        } else {
            null
        }
        if (action != null) {
            box.isClickable = true
            box.isFocusable = true
            box.setOnClickListener { action() }
            box.contentDescription = "第${item.index}期，$status，本金${money(item.principal)}元，手续费${money(item.fee)}元，" +
                if (execute != null) "执行入账" else "查看明细"
            val ripple = TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            if (ripple.resourceId != 0) box.foreground = getDrawable(ripple.resourceId)
        }
        val lp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(gapDp) }
        body?.addView(box, lp)
    }

    private fun text(value: String, size: Int, color: Int): TextView = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
    }

    private fun card(title: String, description: String?, action: (() -> Unit)?) {
        segmentedCard(title, description, 3, 10, action)
    }

    private fun segmentedCard(title: String, description: String?, mode: Int, gapDp: Int, action: (() -> Unit)?) {
        val box = col()
        box.setPadding(dp(16), dp(14), dp(16), dp(14))
        box.background = ui.segmentedShape(surface, mode)
        val row = ui.row()
        val content = col()
        content.addView(ui.label(title, 15, ink, true))
        if (!description.isNullOrEmpty()) {
            val sub = ui.label(description, 12, muted, false)
            sub.setPadding(0, dp(4), 0, 0)
            content.addView(sub)
        }
        row.addView(content, LinearLayout.LayoutParams(0, -2, 1f))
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

    private fun showList() {
        detailId = null
        preview = null
        screen("信用分期", true)
        val bodyCol = body ?: return
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            val reserved = CreditInstallmentStore.pendingReserved(db, account)
            val hero = col()
            ui.pad(hero, 16, 14, 16, 14)
            hero.background = ui.segmentedShape(primaryContainer, 3)
            hero.addView(ui.label("未入账占额", 12, onPrimaryContainer, false))
            val amt = ui.label("¥${money(reserved)}", 22, onPrimaryContainer, true)
            amt.setPadding(0, dp(2), 0, dp(4))
            hero.addView(amt)
            hero.addView(ui.label("只按你勾选的本金／手续费占额计算，不代替银行实时可用额度。", 11, onPrimaryContainer, false))
            val hLp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
            bodyCol.addView(hero, hLp)

            if (sourceBillId.isNotEmpty()) {
                val convCard = col()
                ui.pad(convCard, 16, 14, 16, 14)
                convCard.background = ui.segmentedShape(surface, 3)
                convCard.addView(ui.label("转换本笔全额消费", 15, accent, true))
                val cs = ui.label("先核对原记录，再预览分期；不会重复保留全额支出。点击右下角「转换分期」开始。", 12, muted, false)
                cs.setPadding(0, dp(4), 0, 0)
                convCard.addView(cs)
                convCard.setOnClickListener { createForm(null) }
                val cLp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                bodyCol.addView(convCard, cLp)
            }

            segmentedCard("信用期初与账期", "新建前请先确认信用账户期初及账期规则。", 0, 2) {
                startActivity(Intent(this, CreditStatementsActivity::class.java).putExtra("account_id", account))
            }
            segmentedCard("分期组回收站", "整组恢复或永久删除归档分期；不会单独重放一笔本金。", 2, 12) {
                CreditInstallmentGroups.showTrash(this, account) { showList() }
            }

            val chips = ui.row()
            val tabNames = arrayOf("全部", "进行中", "已完成")
            for (i in tabNames.indices) {
                val active = selectedTab == i
                val chip = ui.label(tabNames[i], 13, if (active) onPrimaryContainer else muted, active).apply {
                    gravity = Gravity.CENTER
                    background = ui.shape(if (active) primaryContainer else surfaceContainer, 16f)
                    setOnClickListener {
                        if (selectedTab != i) {
                            selectedTab = i
                            showList()
                        }
                    }
                }
                ui.pad(chip, 16, 0, 16, 0)
                val cp = LinearLayout.LayoutParams(0, dp(32), 1f)
                if (i + 1 < tabNames.size) cp.rightMargin = dp(8)
                chips.addView(chip, cp)
            }
            val chipsLp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
            bodyCol.addView(chips, chipsLp)

            val allPlans = CreditInstallmentStore.list(db, account)
            val plans = ArrayList<CreditInstallmentStore.Plan>()
            for (p in allPlans) {
                val isDone = p.ended || p.archived
                if (selectedTab == TAB_ACTIVE && isDone) continue
                if (selectedTab == TAB_ENDED && !isDone) continue
                plans.add(p)
            }
            if (plans.isEmpty()) {
                val empty = col().apply { gravity = Gravity.CENTER_HORIZONTAL }
                ui.pad(empty, 24, 28, 24, 28)
                val lottie = LottieAnimationView(this).apply {
                    setAnimation("reference_puzzle.json")
                    repeatCount = LottieDrawable.INFINITE
                    playAnimation()
                }
                empty.addView(lottie, LinearLayout.LayoutParams(dp(160), dp(160)))
                ui.gap(empty, 10)
                val emptyTitle = ui.label("暂无信用分期", 14, muted, false).apply { gravity = Gravity.CENTER }
                empty.addView(emptyTitle)
                ui.gap(empty, 4)
                val emptySub = ui.label("既有普通分期计划保留在原分期管理中", 12, muted, false).apply { gravity = Gravity.CENTER }
                empty.addView(emptySub)
                bodyCol.addView(empty)
            } else {
                val count = plans.size
                for (i in 0 until count) {
                    val plan = plans[i]
                    val mode = if (count == 1) 3 else if (i == 0) 0 else if (i == count - 1) 2 else 1
                    val rowCard = ui.row()
                    ui.pad(rowCard, 16, 14, 16, 14)
                    rowCard.background = ui.segmentedShape(surface, mode)
                    rowCard.isClickable = true
                    rowCard.isFocusable = true
                    rowCard.setOnClickListener { showDetail(plan.id) }
                    val left = col()
                    val titleLine = ui.row()
                    val pName = ui.label(plan.name, 15, ink, true).apply {
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    titleLine.addView(pName, LinearLayout.LayoutParams(-2, -2))
                    val st = state(plan)
                    val badgeColor = if (plan.ended) amountGreen else if (plan.paused || plan.archived) muted else onPrimaryContainer
                    val badgeBg = if (plan.ended) withAlpha(amountGreen, 28) else if (plan.paused || plan.archived) surfaceContainer else primaryContainer
                    val badge = ui.label(st, 10, badgeColor, true).apply {
                        background = ui.shape(badgeBg, 8f)
                    }
                    ui.pad(badge, 6, 2, 6, 2)
                    val bLp = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6) }
                    titleLine.addView(badge, bLp)
                    left.addView(titleLine)
                    val subText = (if ("statement" == plan.kind) "账单分期" else "消费分期") + " · ${plan.count} 期" +
                        if (plan.lastError.isEmpty()) "" else "\n上次未完成：${plan.lastError}"
                    val sub = ui.label(subText, 12, muted, false)
                    sub.setPadding(0, dp(4), 0, 0)
                    left.addView(sub)
                    rowCard.addView(left, LinearLayout.LayoutParams(0, -2, 1f))
                    val planAmt = ui.label("¥${plan.total}", 15, if (plan.ended) amountGreen else ink, true).apply {
                        isSingleLine = true
                    }
                    val aLp = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) }
                    rowCard.addView(planAmt, aLp)
                    val rLp = LinearLayout.LayoutParams(-1, -2)
                    if (i + 1 < count) rLp.bottomMargin = dp(2)
                    bodyCol.addView(rowCard, rLp)
                }
            }
        } catch (e: Exception) {
            error(e)
            card("读取分期未完成", "请先核对信用账户资料。", null)
        } finally {
            ledger.close()
        }
    }

    private fun originalCategoryLabel(value: String): String {
        val ledger = Ledger(this)
        try {
            return CategoryStore.displayName(CategoryStore.byId(ledger.readableDatabase), value)
        } catch (_: Exception) {
        } finally {
            ledger.close()
        }
        return CategoryNames.display(value)
    }

    private fun showConversionSource(converted: JSONObject, zone: String) {
        try {
            val original = JSONObject(converted.getString("original_raw"))
            val form = form()
            val description = StringBuilder("原全额记录已归档，此处只读查看，不会恢复或新增账单。\n")
                .append("金额 ¥").append(original.optString("amount"))
                .append("\n时间 ").append(date(original.optLong("transactionTime"), zone))
            val fields = arrayOf(
                arrayOf("商户", "merchant_name"),
                arrayOf("商品", "product_name"),
                arrayOf("分类", "category"),
                arrayOf("支付来源", "paymentSource"),
                arrayOf("支付方式", "paymentMethod"),
                arrayOf("交易状态", "transactionStatus"),
                arrayOf("订单号", "orderNumber"),
                arrayOf("备注", "remarks"),
                arrayOf("位置", "location")
            )
            for (field in fields) {
                val value = original.optString(field[1], "")
                if (value.isNotEmpty()) {
                    description.append("\n").append(field[0]).append("：")
                        .append(if ("category" == field[1]) originalCategoryLabel(value) else value)
                }
            }
            form.addView(text(description.toString(), 14, ink))
            val images = original.optJSONArray("imageAttachments")
            if (images != null) {
                for (i in 0 until images.length()) {
                    val uri = images.optString(i, "")
                    if (uri.isEmpty()) continue
                    val image = text("查看原图片 ${i + 1}  ›", 14, accent).apply {
                        setPadding(0, dp(12), 0, dp(12))
                        setOnClickListener {
                            try {
                                val target = Uri.parse(uri)
                                if ("content" != target.scheme && "file" != target.scheme) {
                                    throw IllegalArgumentException("原附件地址需要重新核对")
                                }
                                startActivity(
                                    Intent(Intent.ACTION_VIEW)
                                        .setDataAndType(target, "image/*")
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                )
                            } catch (_: Exception) {
                                Toast.makeText(this@CreditInstallmentsActivity, "无法打开原图，文件可能已移动或授权失效，请保留原始附件。", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    form.addView(image)
                }
            }
            MaterialAlertDialogBuilder(this)
                .setTitle("原全额消费（只读）")
                .setView(scroll(form))
                .setPositiveButton("关闭", null)
                .show()
        } catch (e: Exception) {
            error(e)
        }
    }

    private fun state(plan: CreditInstallmentStore.Plan): String = when {
        plan.archived -> "已归档"
        plan.ended -> "已完成"
        plan.paused -> "已暂停"
        plan.automatic -> "自动执行"
        else -> "手动执行"
    }

    private fun showDetail(id: String) {
        detailId = id
        preview = null
        screen("信用分期详情", false)
        val bodyCol = body ?: return
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            val plan = CreditInstallmentStore.read(db, id)
            if (account != plan.account) throw IllegalArgumentException("分期不属于当前信用账户")
            val hero = col()
            ui.pad(hero, 16, 14, 16, 14)
            hero.background = ui.segmentedShape(primaryContainer, 3)
            hero.addView(ui.label("${plan.name}  ¥${plan.total}", 18, onPrimaryContainer, true))
            val hSub = ui.label(
                (if ("statement" == plan.kind) "账单分期本金不重复计普通收支" else "消费分期本金按期计支出") +
                    "\n总手续费 ¥${plan.fee} · ${state(plan)}\n首期 ${date(plan.firstTime, plan.zone)} · ${plan.zone}",
                12,
                onPrimaryContainer,
                false
            )
            hSub.setPadding(0, dp(4), 0, 0)
            hero.addView(hSub)
            val hLp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
            bodyCol.addView(hero, hLp)

            val converted = CreditInstallmentStore.conversion(db, id)
            if (converted != null) {
                val original = JSONObject(converted.getString("original_raw"))
                segmentedCard(
                    "由全额消费转换",
                    "${date(converted.getLong("converted_at"), plan.zone)}\n原消费 ¥${original.optString("amount")}\n原消费转换时的版本。点击只读查看原备注、位置和附件；当前是否恢复原单请以整组操作状态为准。",
                    3,
                    10
                ) { showConversionSource(converted, plan.zone) }
            }
            if (plan.archived) {
                segmentedCard(
                    "分期组已归档",
                    "当前不参与余额及占额，不代表银行已取消分期。",
                    3,
                    10
                ) { CreditInstallmentGroups.showTrash(this, account) { showList() } }
                return
            }

            bodyCol.addView(ui.sectionTitle("计划管理"))
            segmentedCard("生成明细与描述", "查看每期本金、费用和抵扣，编辑备注、分类、图片和位置。", 0, 2) {
                InstallmentBillDetails.list(this, plan.id) { showDetail(plan.id) }
            }
            segmentedCard("调整分期计划", "修改名称、备注、自动执行状态及未入账期次手续费。", 1, 2) {
                if (!creating && !reviewing) {
                    CreditGapHelper.showEditInstallmentPlanDialog(this, plan.id) { showDetail(plan.id) }
                }
            }
            segmentedCard(
                "整组归档／撤销转换",
                "先预览余额与占额；原全额消费转换来的分期会恢复原单。",
                if (plan.ended) 2 else 1,
                if (plan.ended) 10 else 2
            ) { CreditInstallmentGroups.showArchive(this, plan) { showList() } }
            if (!plan.ended) {
                segmentedCard(
                    if (plan.paused) "恢复分期" else "暂停分期",
                    if (plan.paused) "恢复原计划；已到期部分可按规则补记。" else "仅暂停后续生成，不表示银行取消分期，也不释放未入账占额。",
                    1,
                    2
                ) { flags(plan, !plan.paused, plan.automatic) }
                segmentedCard(
                    if (plan.automatic) "关闭自动执行" else "开启自动执行",
                    if (plan.automatic) "保留计划，后续由你手动执行。" else "允许按计划补记到期本金、手续费并更新信用账户余额。",
                    1,
                    2
                ) { flags(plan, plan.paused, !plan.automatic) }
                segmentedCard(
                    "提前结清入账",
                    "把剩余本金和确认收取的费用合并入当前账期；这不是向银行申请结清或执行还款。",
                    2,
                    10
                ) { settlementForm(plan) }
            }

            val groupHistory = StringBuilder()
            for (entry in CreditInstallmentGroups.history(db, id)) {
                if (groupHistory.isNotEmpty()) groupHistory.append("\n")
                groupHistory.append(entry)
            }
            if (groupHistory.isNotEmpty()) segmentedCard("整组操作记录", groupHistory.toString(), 3, 10, null)
            if (plan.lastError.isNotEmpty()) segmentedCard("上次执行未完成", plan.lastError, 3, 10, null)

            val items = CreditInstallmentStore.periods(db, id)
            if (items.isNotEmpty()) {
                bodyCol.addView(ui.sectionTitle("分期明细"))
                var next = -1
                for (item in items) {
                    if ("pending" == item.status) {
                        next = item.index
                        break
                    }
                }
                val pCount = items.size
                for (i in 0 until pCount) {
                    val item = items[i]
                    val mode = if (pCount == 1) 3 else if (i == 0) 0 else if (i == pCount - 1) 2 else 1
                    val gapDp = if (i + 1 < pCount) 2 else 10
                    val status = when (item.status) {
                        "skipped" -> "已执行期：不再生成"
                        "posted" -> "已入账"
                        "settled" -> "已并入提前结清"
                        "pending" -> "待入账"
                        else -> "状态待核对"
                    }
                    val action: (() -> Unit)? = if (!plan.ended && !plan.paused && "pending" == item.status && item.index == next) {
                        { execute(plan, item) }
                    } else {
                        null
                    }
                    periodCard(plan, item, status, action, mode, gapDp)
                }
            }
            val settlement = CreditInstallmentStore.settlement(db, id)
            if (settlement != null) {
                segmentedCard(
                    "提前结清记录",
                    "${date(settlement.getLong("settled_at"), plan.zone)}\n合并本金 ¥${settlement.optString("principal")}\n" +
                        "剩余合同费用 ¥${settlement.optString("contract_fee")} · 实收 ¥${settlement.optString("charged_fee")} · 减免 ¥${settlement.optString("waived_fee")}\n" +
                        "额外费用 ¥${settlement.optString("extra_fee")}\n原因：${settlement.optString("reason")}",
                    3,
                    10,
                    null
                )
            }
            segmentedCard("管理说明", "暂停不取消银行分期。提前结清会把剩余义务合并入账，保留原计划和明细；实际还款仍需另记信用还款。", 3, 0, null)
        } catch (e: Exception) {
            error(e)
            card("分期资料读取未完成", "请返回列表后重试。", null)
        } finally {
            ledger.close()
        }
    }

    private fun flags(plan: CreditInstallmentStore.Plan, paused: Boolean, automatic: Boolean) {
        if (creating || reviewing) return
        MaterialAlertDialogBuilder(this)
            .setTitle(
                if (paused != plan.paused) (if (paused) "暂停分期？" else "恢复分期？")
                else if (automatic) "开启自动执行？" else "关闭自动执行？"
            )
            .setMessage(
                if (automatic && !paused) "确认后允许按原计划补记已到期本金和手续费，可能生成多笔历史明细并更新信用账户余额。"
                else "只改变后续执行状态，不修改已生成账单或释放占额。"
            )
            .setNegativeButton("取消", null)
            .setPositiveButton("确认") { _, _ ->
                try {
                    CreditInstallmentStore.setFlags(this, plan, paused, automatic)
                } catch (e: Exception) {
                    error(e)
                    return@setPositiveButton
                }
                showDetail(plan.id)
            }
            .show()
    }

    private fun execute(plan: CreditInstallmentStore.Plan, item: CreditInstallmentStore.Item) {
        if (creating || reviewing) return
        val early = item.dueAt > System.currentTimeMillis()
        val form = form()
        val note = text(
            "第 ${item.index} 期：本金 ¥${money(item.principal)}，手续费 ¥${money(item.fee)}\n计划 ${date(item.dueAt, plan.zone)}\n" +
                (if (early) "提前执行按当前时间入账。" else "按计划日期入账。") +
                "信用账户余额会相应变化；这不是向银行发起扣款。",
            14,
            ink
        )
        form.addView(note)
        val reason = field(form, "历史更正原因（补录已出账周期时必填）", "", false)
        MaterialAlertDialogBuilder(this)
            .setTitle(if (early) "提前执行下一期？" else "执行下一期？")
            .setView(scroll(form))
            .setNegativeButton("取消", null)
            .setPositiveButton("确认执行") { _, _ ->
                try {
                    CreditInstallmentStore.execute(this, plan, item.index, early, reason.text.toString().trim())
                } catch (e: Exception) {
                    error(e)
                    return@setPositiveButton
                }
                showDetail(plan.id)
            }
            .show()
    }

    private fun form(): LinearLayout = col().apply { setPadding(dp(20), 0, dp(20), 0) }

    private fun field(form: LinearLayout, title: String, value: String, number: Boolean): EditText {
        val label = text(title, 13, muted)
        label.setPadding(0, dp(8), 0, 0)
        form.addView(label)
        val input = EditText(this).apply {
            isSingleLine = true
            setText(value)
            if (number) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        form.addView(input)
        return input
    }

    private fun spinner(form: LinearLayout, title: String, labels: List<String>): Spinner {
        form.addView(text(title, 13, muted))
        val view = Spinner(this).apply {
            adapter = ArrayAdapter(this@CreditInstallmentsActivity, android.R.layout.simple_spinner_dropdown_item, labels)
        }
        form.addView(view)
        return view
    }

    private fun scroll(content: LinearLayout): ScrollView = ScrollView(this).apply { addView(content) }

    private fun check(form: LinearLayout, title: String, selected: Boolean): CheckBox = CheckBox(this).apply {
        text = title
        isChecked = selected
        form.addView(this)
    }

    private fun createForm(previous: Draft?) {
        if (creating || reviewing) return
        val state: CreditLedgerView.State
        val original: JSONObject?
        val buckets = ArrayList<CreditStatementEngine.Bucket>()
        val bucketLabels = ArrayList<String>()
        val categoryIds = ArrayList<String>()
        val categoryLabels = ArrayList<String>()
        val categoryLookup: Map<String, CategoryStore.Category>
        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            original = if (sourceBillId.isEmpty()) null else CreditInstallmentStore.conversionSource(db, account, sourceBillId)
            state = CreditLedgerView.load(db, account)
            val stateResult = state.result
            if (stateResult == null || state.pending.isNotEmpty()) {
                throw IllegalStateException("请先在信用账期中完成期初、规则及待核对记录")
            }
            for (bucket in stateResult.buckets) {
                if (bucket.closed && bucket.remaining.signum() > 0) {
                    buckets.add(bucket)
                    bucketLabels.add(
                        (if (bucket.statementDate == null) "开账前已出账合计" else "${bucket.statementDate} 出账") +
                            " · 剩余 ¥${money(bucket.remaining)}"
                    )
                }
            }
            categoryLookup = CategoryStore.byId(db)
            categoryIds.add("other")
            categoryLabels.add("其他")
            for (cat in CategoryStore.list(db, "expenses")) {
                if (!categoryIds.contains(cat.id)) {
                    categoryIds.add(cat.id)
                    categoryLabels.add(cat.name)
                }
            }
        } catch (e: Exception) {
            error(e)
            return
        } finally {
            ledger.close()
        }

        if (original != null) {
            var originalCategory = original.optString("category", "other")
            if (originalCategory.trim().isEmpty()) originalCategory = "other"
            if (!categoryIds.contains(originalCategory)) {
                categoryIds.add(originalCategory)
                categoryLabels.add("原分类 · ${CategoryStore.displayName(categoryLookup, originalCategory)}")
            }
        }

        val form = form()
        if (original != null) {
            form.addView(
                text(
                    "转换原全额消费 ¥${original.optString("amount")}：原单归档并撤销其余额影响后，按预览重记分期。已有单期明细时请先核对，勿重复转换。",
                    14,
                    ink
                )
            )
        }
        val kind = spinner(form, "分期类型", listOf("消费分期（尚未记录全额消费）", "账单分期（抵减已出账应还）"))
        kind.setSelection(if (original != null) 0 else if (previous != null && "statement" == previous.kind) 1 else 0)
        kind.isEnabled = original == null

        val name = field(form, "名称", previous?.name ?: (original?.let { conversionName(it) } ?: ""), false)
        val total = field(
            form,
            "本金总额（人民币）",
            original?.optString("amount") ?: (previous?.let { money(it.total) } ?: ""),
            true
        )
        val fee = field(form, "手续费总额", previous?.let { money(it.fee) } ?: "0.00", true)
        val count = field(form, "分期数 1–120", previous?.count?.toString() ?: "12", true).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        val already = field(form, "已执行期数（跳过，不再次入账）", previous?.already?.toString() ?: "0", true).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        if (original != null) {
            total.isEnabled = false
            already.setText("0")
            already.isEnabled = false
        }

        val initialZone = previous?.zone ?: state.policy?.optString("zone", ZoneId.systemDefault().id) ?: ZoneId.systemDefault().id
        val originalTime = previous?.firstTime ?: (original?.optLong("transactionTime") ?: System.currentTimeMillis())
        val initialTime = date(originalTime, initialZone)
        val first = field(form, "首期时间 yyyy-MM-dd HH:mm", initialTime, false)
        val zone = field(form, "分期时区", initialZone, false)
        val pick = text("选择首期日期和时间  ›", 14, accent).apply {
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener {
                try {
                    ZoneId.of(zone.text.toString().trim())
                    val current = LocalDateTime.parse(first.text.toString().trim(), DATE_TIME)
                    DatePickerDialog(
                        this@CreditInstallmentsActivity,
                        { _, y, m, d ->
                            TimePickerDialog(
                                this@CreditInstallmentsActivity,
                                { _, h, minute -> first.setText(DATE_TIME.format(LocalDateTime.of(y, m + 1, d, h, minute))) },
                                current.hour,
                                current.minute,
                                true
                            ).show()
                        },
                        current.year,
                        current.monthValue - 1,
                        current.dayOfMonth
                    ).show()
                } catch (e: Exception) {
                    error(e)
                }
            }
        }
        form.addView(pick)

        val feeMode = spinner(form, "手续费收取方式", listOf("按月均摊", "首期全额收取"))
        val remainder = spinner(form, "余数计入", listOf("首期", "末期", "首期（月均金额四舍五入）", "末期（月均金额四舍五入）"))
        feeMode.setSelection(if (previous != null && "first" == previous.feeMode) 1 else 0)
        val remainderValues = arrayOf("first", "last", "first_round", "last_round")
        if (previous != null) remainder.setSelection(Math.max(0, remainderValues.indexOf(previous.remainder)))

        val category = spinner(form, "本金分类", categoryLabels)
        val feeCategory = spinner(form, "手续费分类", categoryLabels)
        if (previous == null && original != null) {
            val position = categoryIds.indexOf(original.optString("category", "other"))
            if (position >= 0) category.setSelection(position)
        }
        if (previous != null) {
            category.setSelection(Math.max(0, categoryIds.indexOf(previous.category)))
            feeCategory.setSelection(Math.max(0, categoryIds.indexOf(previous.feeCategory)))
        }

        val defaultIncludePrincipal = previous?.includePrincipal ?: (original != null || kind.selectedItemPosition == 1)
        val includePrincipal = check(form, "未入账本金计入总欠款／占额", defaultIncludePrincipal)
        val includeFee = check(form, "未入账手续费计入总欠款／占额", previous != null && previous.includeFee)
        val automatic = check(form, "自动执行后续到期分期", previous != null && previous.automatic)

        val source = spinner(
            form,
            "账单分期抵扣的已出账账期",
            if (bucketLabels.isEmpty()) listOf("暂无可分期的已出账欠款") else bucketLabels
        )
        if (previous != null) {
            for (i in buckets.indices) {
                if (buckets[i].id == previous.bucket) source.setSelection(i)
            }
        }
        val lastKind = intArrayOf(kind.selectedItemPosition)
        val sync = Runnable {
            val selectedKind = kind.selectedItemPosition
            val statement = selectedKind == 1
            source.isEnabled = statement && buckets.isNotEmpty()
            already.isEnabled = !statement && original == null
            if (statement || original != null) already.setText("0")
            if (selectedKind != lastKind[0]) {
                lastKind[0] = selectedKind
                if (original == null) includePrincipal.isChecked = statement
            }
        }
        kind.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                sync.run()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        sync.run()

        val remarks = field(form, "备注", previous?.remarks ?: (original?.optString("remarks", "") ?: ""), false)
        val reason = field(form, "历史更正原因（补录已出账周期时填写）", previous?.reason ?: "", false)
        val warning = text(
            if (original != null) {
                "转换不跳过期次，会按预览补记已经到期的分期；原记录仅归档，不能单独恢复。不向银行申请真实分期。"
            } else {
                "创建时会生成已到期且未跳过的期次，即使未开启后续自动执行。已有全额记录请从原账单详情选择转换，避免重复。账单分期本金是债务重排，不重复计普通收支；手续费单独计支出。"
            },
            12,
            muted
        )
        form.addView(warning)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("新建信用分期")
            .setView(scroll(form))
            .setNegativeButton("取消", null)
            .setPositiveButton("预览分期账单", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                try {
                    val next = Draft()
                    next.sourceBillId = sourceBillId
                    next.name = name.text.toString().trim()
                    next.kind = if (original != null) "consume" else if (kind.selectedItemPosition == 1) "statement" else "consume"
                    next.total = MoneyValues.parse(total.text.toString(), false)
                    next.fee = MoneyValues.parse(fee.text.toString(), false)
                    next.count = count.text.toString().trim().toInt()
                    next.already = if (original != null) 0 else already.text.toString().trim().toInt()
                    next.zone = ZoneId.of(zone.text.toString().trim()).id
                    val inputTime = first.text.toString().trim()
                    if (inputTime == initialTime && next.zone == initialZone) {
                        next.firstTime = originalTime
                    } else {
                        val chosen = LocalDateTime.parse(inputTime, DATE_TIME)
                        val offsets = ZoneId.of(next.zone).rules.getValidOffsets(chosen)
                        if (offsets.size != 1) {
                            throw IllegalArgumentException("首期时间处于夏令时跳过或重复时段，请选择明确时间")
                        }
                        next.firstTime = chosen.toInstant(offsets[0]).toEpochMilli()
                    }
                    next.feeMode = if (feeMode.selectedItemPosition == 1) "first" else "monthly"
                    next.remainder = remainderValues[remainder.selectedItemPosition]
                    next.includePrincipal = includePrincipal.isChecked
                    next.includeFee = includeFee.isChecked
                    next.automatic = automatic.isChecked
                    next.category = categoryIds[category.selectedItemPosition]
                    next.feeCategory = categoryIds[feeCategory.selectedItemPosition]
                    next.remarks = remarks.text.toString().trim()
                    next.reason = reason.text.toString().trim()
                    next.bucket = if ("statement" == next.kind && buckets.isNotEmpty()) buckets[source.selectedItemPosition].id else ""
                    if (next.name.isEmpty() || next.name.length > 120) throw IllegalArgumentException("名称须为1–120字")
                    if ("statement" == next.kind && next.bucket.isEmpty()) throw IllegalArgumentException("当前没有可分期的已出账欠款")
                    CreditInstallmentMath.preview(
                        next.total,
                        next.fee,
                        next.count,
                        next.already,
                        next.firstTime,
                        next.zone,
                        next.feeMode,
                        next.remainder
                    )
                    dialog.dismiss()
                    preview = next
                    detailId = null
                    showPreview(next)
                } catch (e: Exception) {
                    error(e)
                }
            }
        }
        dialog.show()
    }

    private fun base(draft: Draft): List<CreditInstallmentMath.Period> =
        CreditInstallmentMath.preview(
            draft.total,
            draft.fee,
            draft.count,
            draft.already,
            draft.firstTime,
            draft.zone,
            draft.feeMode,
            draft.remainder
        )

    private fun showPreview(draft: Draft) {
        screen("预览信用分期", false)
        val bodyCol = body ?: return
        var principal = BigDecimal.ZERO
        var fees = BigDecimal.ZERO
        val periods = try {
            base(draft)
        } catch (e: Exception) {
            error(e)
            return
        }
        val hero = col()
        ui.pad(hero, 16, 14, 16, 14)
        hero.background = ui.segmentedShape(primaryContainer, 3)
        hero.addView(ui.label(draft.name, 17, onPrimaryContainer, true))
        val hs = ui.label(
            (if ("statement" == draft.kind) "账单分期" else "消费分期") +
                " · 本金 ¥${money(draft.total)} · 手续费 ¥${money(draft.fee)}\n" +
                (if (draft.automatic) "后续自动执行" else "后续手动执行") + " · ${draft.zone}",
            12,
            onPrimaryContainer,
            false
        )
        hs.setPadding(0, dp(4), 0, 0)
        hero.addView(hs)
        val hLp = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        bodyCol.addView(hero, hLp)

        bodyCol.addView(ui.sectionTitle("预览每期明细"))
        val pCount = periods.size
        for (i in 0 until pCount) {
            val period = periods[i]
            val changed = draft.changes[period.index]
            val p = changed?.principal ?: period.principal
            val f = changed?.fee ?: period.fee
            principal = principal.add(p)
            fees = fees.add(f)
            val mode = if (pCount == 1) 3 else if (i == 0) 0 else if (i == pCount - 1) 2 else 1
            val gapDp = if (i + 1 < pCount) 2 else 10
            segmentedCard(
                "第 ${period.index} 期 · 本金 ¥${money(p)} · 费 ¥${money(f)}",
                date(period.dueAt, draft.zone) + if (period.skipped) " · 已执行，不再生成" else " · 点击编辑金额",
                mode,
                gapDp
            ) { editPeriod(draft, period, p, f) }
        }
        segmentedCard(
            "预览合计",
            "本金 ¥${money(principal)} / ¥${money(draft.total)}\n手续费 ¥${money(fees)} / ¥${money(draft.fee)}" +
                if (principal.compareTo(draft.total) == 0 && fees.compareTo(draft.fee) == 0) "\n合计一致" else "\n合计尚不一致，请继续调整后再创建",
            3,
            10,
            null
        )
        segmentedCard("修改参数", "返回修改本金、期数、日期或规则；逐期自定义金额会重置。", 0, 2) { createForm(draft) }
        segmentedCard(
            if (creating) "正在创建，请稍候" else if (reviewing) "正在核对，请稍候" else "确认创建分期",
            "下一步核对当前账户余额、立即入账期次和占额。",
            2,
            0,
            if (creating || reviewing) null else { -> confirmCreate(draft) }
        )
    }

    private fun editPeriod(draft: Draft, period: CreditInstallmentMath.Period, principal: BigDecimal, fee: BigDecimal) {
        if (creating || reviewing) return
        val form = form()
        val p = field(form, "本期本金", money(principal), true)
        val f = field(form, "本期手续费", money(fee), true)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("编辑第 ${period.index} 期")
            .setView(scroll(form))
            .setNegativeButton("取消", null)
            .setPositiveButton("保存预览", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                try {
                    draft.changes[period.index] = CreditInstallmentMath.Amounts(
                        MoneyValues.parse(p.text.toString(), false),
                        MoneyValues.parse(f.text.toString(), false)
                    )
                } catch (e: Exception) {
                    error(e)
                    return@setOnClickListener
                }
                dialog.dismiss()
                showPreview(draft)
            }
        }
        dialog.show()
    }

    private fun confirmCreate(draft: Draft) {
        if (creating || reviewing) return
        try {
            CreditInstallmentMath.override(base(draft), draft.changes, draft.total, draft.fee)
        } catch (e: Exception) {
            error(e)
            return
        }
        val task = work ?: return
        reviewing = true
        task.reviewing = true
        task.preview = draft
        task.detail = detailId
        showPreview(draft)
        val changes = HashMap(draft.changes)
        val context = applicationContext
        val selectedAccount = account
        Thread({
            try {
                var fingerprint: String
                val ledger = Ledger(context)
                try {
                    val db = ledger.writableDatabase
                    db.beginTransaction()
                    try {
                        val state = CreditLedgerView.load(db, selectedAccount)
                        val stateResult = state.result
                        if (stateResult == null || state.pending.isNotEmpty()) {
                            throw IllegalStateException("信用账期已变化，请先核对")
                        }
                        if ("statement" == draft.kind) {
                            var found = false
                            for (bucket in stateResult.buckets) {
                                if (bucket.id == draft.bucket && bucket.closed && draft.total <= bucket.remaining) {
                                    found = true
                                }
                            }
                            if (!found) throw IllegalArgumentException("分期本金超过当前源账期剩余欠款")
                        }
                        fingerprint = CreditInstallmentStore.fingerprint(db, selectedAccount)
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                } finally {
                    ledger.close()
                }
                val financial = if (draft.sourceBillId.isEmpty()) {
                    CreditInstallmentStore.previewFinancial(
                        context, selectedAccount, draft.name, draft.kind, draft.total, draft.fee,
                        draft.count, draft.already, draft.firstTime, draft.zone, draft.feeMode,
                        draft.remainder, draft.includePrincipal, draft.includeFee, draft.category,
                        draft.feeCategory, draft.remarks, draft.bucket, draft.automatic, changes, fingerprint
                    )
                } else {
                    CreditInstallmentStore.previewConversion(
                        context, selectedAccount, draft.name, draft.kind, draft.total, draft.fee,
                        draft.count, draft.already, draft.firstTime, draft.zone, draft.feeMode,
                        draft.remainder, draft.includePrincipal, draft.includeFee, draft.category,
                        draft.feeCategory, draft.remarks, draft.bucket, draft.automatic, changes,
                        fingerprint, draft.sourceBillId
                    )
                }
                if (financial.reviewToken.isNullOrEmpty() ||
                    financial.generatedPeriods < 0 || financial.generatedPeriods > draft.count - draft.already
                ) {
                    throw IllegalStateException("财务预览未完整生成，请重新核对")
                }
                task.review = Review(draft, changes, financial)
            } catch (failure: Exception) {
                task.failure = failure
            } finally {
                task.reviewing = false
                task.dispatch()
            }
        }, "review-credit-installment").start()
    }

    /** Results are consumed only by the currently resumed instance, never a destroyed window. */
    private fun deliverResult() {
        val currentWork = work
        if (!resumed || isFinishing || isDestroyed || currentWork == null) return
        creating = currentWork.creating
        reviewing = currentWork.reviewing
        if (creating || reviewing) return
        val createdId = currentWork.createdId
        if (createdId != null) {
            val message = currentWork.successMessage ?: "分期已创建"
            currentWork.createdId = null
            currentWork.successMessage = null
            currentWork.failure = null
            currentWork.review = null
            currentWork.settlementReview = null
            preview = null
            currentWork.preview = null
            sourceBillId = ""
            currentWork.sourceBillId = ""
            intent.removeExtra("source_bill_id")
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            showDetail(createdId)
            return
        }
        val failure = currentWork.failure
        if (failure != null) {
            currentWork.failure = null
            error(failure)
            render()
            return
        }
        val sReview = currentWork.settlementReview
        if (sReview != null) {
            currentWork.settlementReview = null
            if (!Objects.equals(detailId, sReview.draft.plan.id)) {
                render()
                return
            }
            showDetail(sReview.draft.plan.id)
            showSettlementConfirmation(sReview)
            return
        }
        val r = currentWork.review
        if (r != null) {
            currentWork.review = null
            if (preview !== r.draft) {
                render()
                return
            }
            showPreview(r.draft)
            showConfirmation(r)
        }
    }

    private fun showConfirmation(reviewed: Review) {
        val draft = reviewed.draft
        val financial = reviewed.financial
        val form = form()
        val message = StringBuilder("信用账户账内余额 ¥")
            .append(money(financial.beforeBalance)).append(" → ¥").append(money(financial.afterBalance))
            .append("\n本账户剩余未入账占额 ¥").append(money(financial.reserved))
            .append("\n本次立即入账 ").append(financial.generatedPeriods).append(" 期；后续")
            .append(if (draft.automatic) "自动执行。" else "手动执行。 ")
            .append("\n此操作只记账，不向银行申请分期或发起还款。预览过期或账目变化后需要重新核对。")
        if (draft.sourceBillId.isNotEmpty()) {
            message.append("\n原全额消费 ").append(draft.sourceBillId).append(" 将归档并撤销原余额影响；不保留双份支出。原单不能单独恢复，后续按分期管理处理。")
        }
        if ("statement" == draft.kind) {
            message.append("\n本次另将抵减所选已出账欠款 ¥").append(money(draft.total)).append("，后续本金按期重新进入账期，不重复计普通收支。")
        }
        if (financial.corrections.isNotEmpty()) {
            message.append("\n需要追加以下账内历史更正，原快照会保留：")
            for (correction in financial.corrections) message.append('\n').append(correction)
        }
        form.addView(text(message.toString(), 14, ink))
        val reason = field(
            form,
            if (financial.corrections.isEmpty()) "更正原因（如无更正可留空）" else "历史更正原因（必填）",
            draft.reason,
            false
        )
        val confirm = MaterialAlertDialogBuilder(this)
            .setTitle("创建已核对的分期？")
            .setView(scroll(form))
            .setNegativeButton("返回预览", null)
            .setPositiveButton("确认创建", null)
            .create()
        confirm.setOnShowListener {
            confirm.getButton(-1).setOnClickListener {
                if (creating || reviewing || preview !== draft) return@setOnClickListener
                val note = reason.text.toString().trim()
                if (note.length > 300 || (financial.corrections.isNotEmpty() && note.isEmpty())) {
                    reason.error = "存在历史更正时请填写1–300字原因"
                    return@setOnClickListener
                }
                draft.reason = note
                confirm.dismiss()
                performCreate(draft, reviewed.changes, financial.reviewToken)
            }
        }
        confirm.show()
    }

    private fun performCreate(draft: Draft, changes: Map<Int, CreditInstallmentMath.Amounts>, reviewToken: String) {
        if (creating || reviewing || preview !== draft) return
        val task = work ?: return
        creating = true
        task.creating = true
        task.preview = draft
        task.detail = detailId
        showPreview(draft)
        task.successMessage = "分期已创建"
        val context = applicationContext
        val selectedAccount = account
        Thread({
            try {
                task.createdId = if (draft.sourceBillId.isEmpty()) {
                    CreditInstallmentStore.create(
                        context, selectedAccount, draft.name, draft.kind, draft.total, draft.fee,
                        draft.count, draft.already, draft.firstTime, draft.zone, draft.feeMode,
                        draft.remainder, draft.includePrincipal, draft.includeFee, draft.category,
                        draft.feeCategory, draft.remarks, draft.bucket, draft.automatic, changes,
                        draft.reason, reviewToken
                    )
                } else {
                    CreditInstallmentStore.createFromBill(
                        context, selectedAccount, draft.name, draft.kind, draft.total, draft.fee,
                        draft.count, draft.already, draft.firstTime, draft.zone, draft.feeMode,
                        draft.remainder, draft.includePrincipal, draft.includeFee, draft.category,
                        draft.feeCategory, draft.remarks, draft.bucket, draft.automatic, changes,
                        draft.reason, reviewToken, draft.sourceBillId
                    )
                }
            } catch (failure: Exception) {
                task.failure = failure
            } finally {
                task.creating = false
                task.dispatch()
            }
        }, "create-credit-installment").start()
    }

    private fun settlementForm(expected: CreditInstallmentStore.Plan) {
        if (creating || reviewing) return
        val principal: BigDecimal
        val contractFee: BigDecimal
        val ledger = Ledger(this)
        try {
            var p = BigDecimal.ZERO
            var f = BigDecimal.ZERO
            var pending = false
            for (item in CreditInstallmentStore.periods(ledger.writableDatabase, expected.id)) {
                if ("pending" == item.status) {
                    p = p.add(item.principal)
                    f = f.add(item.fee)
                    pending = true
                }
            }
            if (!pending) throw IllegalStateException("没有可提前结清的剩余期次，请刷新查看")
            principal = p
            contractFee = f
        } catch (e: Exception) {
            error(e)
            showDetail(expected.id)
            return
        } finally {
            ledger.close()
        }

        val form = form()
        form.addView(
            text(
                "剩余未入账本金 ¥${money(principal)}，合同手续费 ¥${money(contractFee)}。请按银行实际确认的提前结清条件填写，减免部分只释放未入账费用，不记作收入。额外违约费用另计支出。此操作仅记账，不向银行发起申请或还款。",
                14,
                ink
            )
        )
        val charged = field(form, "本次实际收取的剩余合同手续费（0–¥${money(contractFee)}）", money(contractFee), true)
        val extra = field(form, "额外违约费等费用", "0.00", true)
        val reason = field(form, "提前结清原因（必填，最多300字）", "提前结清分期", false)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("核对提前结清条件")
            .setView(scroll(form))
            .setNegativeButton("取消", null)
            .setPositiveButton("预览入账影响", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                try {
                    val fee = MoneyValues.parse(charged.text.toString(), false)
                    val penalty = MoneyValues.parse(extra.text.toString(), false)
                    val note = reason.text.toString().trim()
                    if (fee > contractFee) {
                        throw IllegalArgumentException("实收合同手续费不能超过剩余合同费用，超出部分请填额外费用")
                    }
                    if (note.isEmpty() || note.length > 300) {
                        reason.error = "请填写1–300字原因"
                        return@setOnClickListener
                    }
                    dialog.dismiss()
                    prepareSettlement(SettlementDraft(expected, fee, penalty, note))
                } catch (e: Exception) {
                    error(e)
                }
            }
        }
        dialog.show()
    }

    private fun prepareSettlement(draft: SettlementDraft) {
        if (creating || reviewing) return
        val task = work ?: return
        reviewing = true
        task.reviewing = true
        preview = null
        detailId = draft.plan.id
        task.preview = null
        task.detail = detailId
        showDetail(draft.plan.id)
        val context = applicationContext
        Thread({
            try {
                val result = CreditInstallmentStore.previewSettlement(context, draft.plan, draft.chargedFee, draft.extraFee)
                if (result.financial.reviewToken.isNullOrEmpty()) {
                    throw IllegalStateException("提前结清预览未完整生成，请重新核对")
                }
                task.settlementReview = SettlementReview(draft, result)
            } catch (failure: Exception) {
                task.failure = failure
            } finally {
                task.reviewing = false
                task.dispatch()
            }
        }, "review-installment-settlement").start()
    }

    private fun showSettlementConfirmation(review: SettlementReview) {
        val draft = review.draft
        val result = review.result
        val financial = result.financial
        val form = form()
        val note = StringBuilder("本次合并入账本金 ¥").append(money(result.principal))
            .append("\n剩余合同手续费 ¥").append(money(result.contractFee))
            .append("：实收 ¥").append(money(result.chargedFee))
            .append("，减免 ¥").append(money(result.waivedFee))
            .append("\n额外费用 ¥").append(money(result.extraFee))
            .append("\n已入账余额 ¥").append(money(financial.beforeBalance)).append(" → ¥").append(money(financial.afterBalance))
            .append("\n本账户结清后未入账占额 ¥").append(money(financial.reserved))
            .append("\n原计划与已入账明细保留，剩余期次标记为合并结清，不会再次按期生成。实际向银行还款后，仍需另记信用还款。")
        if (financial.corrections.isNotEmpty()) {
            note.append("\n将保留旧版本并追加以下账内历史更正：")
            for (correction in financial.corrections) note.append('\n').append(correction)
        }
        form.addView(text(note.toString(), 14, ink))
        val reason = field(form, "结清及历史更正原因（必填）", draft.reason, false)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("确认提前结清入账？")
            .setView(scroll(form))
            .setNegativeButton("返回核对") { _, _ -> settlementForm(draft.plan) }
            .setPositiveButton("确认合并入账", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                if (creating || reviewing) return@setOnClickListener
                val value = reason.text.toString().trim()
                if (value.isEmpty() || value.length > 300) {
                    reason.error = "请填写1–300字原因"
                    return@setOnClickListener
                }
                draft.reason = value
                dialog.dismiss()
                performSettlement(draft, financial.reviewToken)
            }
        }
        dialog.show()
    }

    private fun performSettlement(draft: SettlementDraft, token: String) {
        if (creating || reviewing) return
        val task = work ?: return
        creating = true
        task.creating = true
        preview = null
        detailId = draft.plan.id
        task.preview = null
        task.detail = detailId
        task.successMessage = "提前结清已入账，实际还款请另记信用还款"
        showDetail(draft.plan.id)
        val context = applicationContext
        Thread({
            try {
                CreditInstallmentStore.settle(context, draft.plan, draft.chargedFee, draft.extraFee, draft.reason, token)
                task.createdId = draft.plan.id
            } catch (failure: Exception) {
                task.failure = failure
            } finally {
                task.creating = false
                task.dispatch()
            }
        }, "save-installment-settlement").start()
    }
}
