package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-screen asset trend & group breakdown chart reconstructed from current account balances
 * and linked bill history.
 */
class AccountChartActivity : Activity() {
    companion object {
        private const val COLOR_ASSETS_LIGHT = 0xFF0D7A5F.toInt()
        private const val COLOR_ASSETS_DARK = 0xFF5DD4B1.toInt()
        private const val COLOR_LIABILITIES_LIGHT = 0xFFBA1A1A.toInt()
        private const val COLOR_LIABILITIES_DARK = 0xFFFFB4AB.toInt()

        @JvmStatic
        fun start(context: Context) {
            context.startActivity(Intent(context, AccountChartActivity::class.java))
        }

        private fun tableExists(db: SQLiteDatabase, name: String): Boolean {
            return try {
                db.rawQuery(
                    "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                    arrayOf(name)
                ).use { c -> c.moveToFirst() }
            } catch (_: RuntimeException) {
                false
            }
        }

        private fun formatMoney(value: BigDecimal?): String {
            if (value == null) return "0.00"
            val df = DecimalFormat("#,##0.00")
            return df.format(value.setScale(2, RoundingMode.HALF_UP))
        }
    }

    private class GroupSummary(
        val name: String,
        val count: Int,
        val net: BigDecimal,
        val assets: BigDecimal,
        val liabilities: BigDecimal
    )

    private class BillDelta(
        val time: Long,
        val accountId: String,
        val delta: BigDecimal
    )

    private lateinit var ui: SettingsUi
    private lateinit var body: LinearLayout
    private var rangeMonths = 6
    private var selectedMonthIndex = -1

    private var netWorth: BigDecimal = BigDecimal.ZERO
    private var totalAssets: BigDecimal = BigDecimal.ZERO
    private var totalLiabilities: BigDecimal = BigDecimal.ZERO
    private var baseSymbol = "¥"
    private var monthLabels = emptyArray<String>()
    private var netSeries = emptyArray<BigDecimal>()
    private var assetSeries = emptyArray<BigDecimal>()
    private var liabilitySeries = emptyArray<BigDecimal>()
    private val groupSummaries = ArrayList<GroupSummary>()

    override fun onCreate(savedInstanceState: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            rangeMonths = savedInstanceState.getInt("rangeMonths", 6)
            selectedMonthIndex = savedInstanceState.getInt("selectedMonthIndex", -1)
        }

        ui = SettingsUi.create(this)
        val root = ui.applyWindow()
        root.addView(ui.toolbar("资产趋势与构成") { finish() }, LinearLayout.LayoutParams(-1, ui.dp(56f)))

        val scroll = ScrollView(this)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        body = ui.col()
        ui.pad(body, 8, 8, 8, 24)
        scroll.addView(body)

        setContentView(root)
        loadAndRender()
    }

    override fun onResume() {
        super.onResume()
        if (!AppearanceSettings.refreshIfChanged(this)) {
            loadAndRender()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("rangeMonths", rangeMonths)
        outState.putInt("selectedMonthIndex", selectedMonthIndex)
    }

    private fun loadAndRender() {
        loadData()
        render()
    }

    private fun loadData() {
        netWorth = BigDecimal.ZERO
        totalAssets = BigDecimal.ZERO
        totalLiabilities = BigDecimal.ZERO
        groupSummaries.clear()

        val baseCurrency = CurrencyStore.getBaseCurrency(this)
        baseSymbol = CurrencyStore.symbol(baseCurrency)

        val nativeBalances = LinkedHashMap<String, BigDecimal>()
        val rawBalances = LinkedHashMap<String, BigDecimal>()
        val convertedBalances = LinkedHashMap<String, BigDecimal>()
        val accountGroups = LinkedHashMap<String, String>()
        val accountCurrencies = HashMap<String, String>()
        val excludedNet = HashSet<String>()

        val ledger = Ledger(this)
        try {
            val db = ledger.writableDatabase
            AccountOverviewController.initTables(db)
            AccountProfiles.ensure(db)
            CurrencyStore.ensure(db)

            db.rawQuery("SELECT account_id, include_in_net, currency FROM account_profiles", null).use { pc ->
                while (pc.moveToNext()) {
                    val accountId = pc.getString(0)
                    if (pc.getInt(1) == 0) {
                        excludedNet.add(accountId)
                    }
                    val currency = CurrencyStore.normalizeCode(pc.getString(2))
                    if (currency.isNotEmpty()) {
                        accountCurrencies[accountId] = currency
                    }
                }
            }

            val reservedMap = AccountBalances.reservedByAccount(db)
            db.rawQuery("SELECT id, account_group, balance FROM asset_accounts ORDER BY sort_order, rowid", null).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    if (excludedNet.contains(id)) continue
                    var group = c.getString(1)
                    if (group == null || group.trim().isEmpty()) group = "默认分组"
                    try {
                        val base = MoneyValues.parse(c.getString(2), true)
                        val reserved = reservedMap[id]
                        val effective = if (reserved == null) base else base.subtract(reserved)
                        val converted = CurrencyStore.convertToBase(db, effective, accountCurrencies[id]) ?: effective
                        rawBalances[id] = base
                        nativeBalances[id] = effective
                        convertedBalances[id] = converted
                        accountGroups[id] = group
                        if (converted.signum() > 0) {
                            totalAssets = totalAssets.add(converted)
                        } else if (converted.signum() < 0) {
                            totalLiabilities = totalLiabilities.add(converted.abs())
                        }
                    } catch (_: IllegalArgumentException) {
                    }
                }
            }
            netWorth = totalAssets.subtract(totalLiabilities)

            computeMonthlyTrend(db, nativeBalances, rawBalances, accountCurrencies)
        } finally {
            ledger.close()
        }

        buildGroupSummaries(convertedBalances, accountGroups)
    }

    private fun computeMonthlyTrend(
        db: SQLiteDatabase,
        effectiveBalances: Map<String, BigDecimal>,
        rawBalances: Map<String, BigDecimal>,
        accountCurrencies: Map<String, String>
    ) {
        val count = rangeMonths
        val labels = Array(count) { "" }
        netSeries = Array(count) { BigDecimal.ZERO }
        assetSeries = Array(count) { BigDecimal.ZERO }
        liabilitySeries = Array(count) { BigDecimal.ZERO }

        val monthEnds = LongArray(count)
        val labelFmt = SimpleDateFormat("M月", Locale.CHINA)
        val cal = Calendar.getInstance()
        cal.set(Calendar.DAY_OF_MONTH, 1)
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        for (i in count - 1 downTo 0) {
            val end = cal.clone() as Calendar
            end.add(Calendar.MONTH, 1)
            end.add(Calendar.MILLISECOND, -1)
            monthEnds[i] = end.timeInMillis
            labels[i] = labelFmt.format(cal.time)
            cal.add(Calendar.MONTH, -1)
        }
        monthLabels = labels

        val earliestCutoff = if (count > 1) monthEnds[0] else Long.MAX_VALUE
        val cutoffArg = arrayOf(earliestCutoff.toString())
        val deltas = ArrayList<BillDelta>()
        if (count > 1) {
            db.rawQuery(
                "SELECT transaction_time, raw FROM bills WHERE transaction_time > ? ORDER BY transaction_time DESC",
                cutoffArg
            ).use { bc ->
                while (bc.moveToNext()) {
                    val time = bc.getLong(0)
                    try {
                        val bill = JSONObject(bc.getString(1))
                        if (!AccountPosting.linked(bill)) continue
                        val version = bill.optInt("accountPostingVersion", -1)
                        if (version == 1) {
                            val accId = bill.optString("accountId", "")
                            if (rawBalances.containsKey(accId)) {
                                deltas.add(BillDelta(time, accId, AccountPosting.delta(bill)))
                            }
                        } else if (version == 2 || version == 3) {
                            val fromId = bill.optString("fromAccountId", "")
                            val toId = bill.optString("toAccountId", "")
                            val amt = MoneyValues.parse(bill.getString("amount"), false)
                            if (rawBalances.containsKey(fromId)) {
                                deltas.add(BillDelta(time, fromId, amt.negate()))
                            }
                            if (rawBalances.containsKey(toId)) {
                                deltas.add(BillDelta(time, toId, amt))
                            }
                        }
                    } catch (_: Exception) {
                    }
                }
            }

            if (tableExists(db, "account_reconciliations")) {
                db.rawQuery(
                    "SELECT created_at, account_id, difference FROM account_reconciliations WHERE created_at > ?",
                    cutoffArg
                ).use { rc ->
                    while (rc.moveToNext()) {
                        val time = rc.getLong(0)
                        val accId = rc.getString(1)
                        if (!rawBalances.containsKey(accId)) continue
                        try {
                            val diff = MoneyValues.parse(rc.getString(2), true)
                            if (diff.signum() != 0) {
                                deltas.add(BillDelta(time, accId, diff))
                            }
                        } catch (_: IllegalArgumentException) {
                        }
                    }
                }
            }

            if (tableExists(db, "reimbursement_batches")) {
                db.rawQuery(
                    "SELECT occurred_at, account_id, reimbursed_amount FROM reimbursement_batches WHERE occurred_at > ? AND account_id != ''",
                    cutoffArg
                ).use { rbc ->
                    while (rbc.moveToNext()) {
                        val time = rbc.getLong(0)
                        val accId = rbc.getString(1)
                        if (!rawBalances.containsKey(accId)) continue
                        try {
                            val amt = MoneyValues.parse(rbc.getString(2), false)
                            if (amt.signum() != 0) {
                                deltas.add(BillDelta(time, accId, amt))
                            }
                        } catch (_: IllegalArgumentException) {
                        }
                    }
                }
            }

            if (tableExists(db, "loan_records")) {
                db.rawQuery(
                    "SELECT occurred_at, loan_type, principal_amount, account_id, bill_id FROM loan_records WHERE occurred_at > ? AND account_id != ''",
                    cutoffArg
                ).use { lc ->
                    while (lc.moveToNext()) {
                        val billId = lc.getString(4)
                        if (billId != null && billId.trim().isNotEmpty()) continue
                        val time = lc.getLong(0)
                        val loanType = lc.getString(1)
                        val accId = lc.getString(3)
                        if (!rawBalances.containsKey(accId)) continue
                        try {
                            val amt = MoneyValues.parse(lc.getString(2), false)
                            if (amt.signum() == 0) continue
                            val delta = when (loanType) {
                                LoanStore.TYPE_LEND_OUT -> amt.negate()
                                LoanStore.TYPE_BORROW_IN -> amt
                                else -> BigDecimal.ZERO
                            }
                            if (delta.signum() != 0) {
                                deltas.add(BillDelta(time, accId, delta))
                            }
                        } catch (_: IllegalArgumentException) {
                        }
                    }
                }
            }

            if (tableExists(db, "loan_repayments") && tableExists(db, "loan_records")) {
                db.rawQuery(
                    "SELECT r.occurred_at, l.loan_type, r.amount, r.interest_amount, r.account_id, r.bill_id " +
                        "FROM loan_repayments r JOIN loan_records l ON l.id = r.loan_id " +
                        "WHERE r.occurred_at > ? AND r.account_id != ''",
                    cutoffArg
                ).use { lrc ->
                    while (lrc.moveToNext()) {
                        val billId = lrc.getString(5)
                        if (billId != null && billId.trim().isNotEmpty()) continue
                        val time = lrc.getLong(0)
                        val loanType = lrc.getString(1)
                        val accId = lrc.getString(4)
                        if (!rawBalances.containsKey(accId)) continue
                        try {
                            val principal = MoneyValues.parse(lrc.getString(2), false)
                            val interest = MoneyValues.parse(lrc.getString(3), false)
                            val cashFlow = principal.add(interest)
                            if (cashFlow.signum() == 0) continue
                            val delta = when (loanType) {
                                LoanStore.TYPE_LEND_OUT -> cashFlow
                                LoanStore.TYPE_BORROW_IN -> cashFlow.negate()
                                else -> BigDecimal.ZERO
                            }
                            if (delta.signum() != 0) {
                                deltas.add(BillDelta(time, accId, delta))
                            }
                        } catch (_: IllegalArgumentException) {
                        }
                    }
                }
            }

            deltas.sortWith { a, b -> b.time.compareTo(a.time) }
        }

        recordMonthPoint(count - 1, db, effectiveBalances, accountCurrencies)

        val running = HashMap(rawBalances)
        var deltaIdx = 0

        for (i in count - 2 downTo 0) {
            val cutoff = monthEnds[i]
            while (deltaIdx < deltas.size && deltas[deltaIdx].time > cutoff) {
                val d = deltas[deltaIdx++]
                val prev = running[d.accountId]
                if (prev != null) {
                    running[d.accountId] = prev.subtract(d.delta)
                }
            }
            recordMonthPoint(i, db, running, accountCurrencies)
        }

        if (selectedMonthIndex < 0 || selectedMonthIndex >= count) {
            selectedMonthIndex = count - 1
        }
    }

    private fun recordMonthPoint(
        index: Int,
        db: SQLiteDatabase,
        balances: Map<String, BigDecimal>,
        accountCurrencies: Map<String, String>
    ) {
        var assets = BigDecimal.ZERO
        var liabilities = BigDecimal.ZERO
        for ((key, value) in balances) {
            val converted = CurrencyStore.convertToBase(db, value, accountCurrencies[key]) ?: value
            if (converted.signum() > 0) assets = assets.add(converted)
            else if (converted.signum() < 0) liabilities = liabilities.add(converted.abs())
        }
        assetSeries[index] = assets
        liabilitySeries[index] = liabilities
        netSeries[index] = assets.subtract(liabilities)
    }

    private fun buildGroupSummaries(
        balances: Map<String, BigDecimal>,
        accountGroups: Map<String, String>
    ) {
        val groupAssets = LinkedHashMap<String, BigDecimal>()
        val groupLiabilities = LinkedHashMap<String, BigDecimal>()
        val groupCounts = LinkedHashMap<String, Int>()

        for ((key, value) in balances) {
            val group = accountGroups[key] ?: "默认分组"
            groupCounts[group] = (groupCounts[group] ?: 0) + 1
            if (value.signum() >= 0) {
                groupAssets[group] = (groupAssets[group] ?: BigDecimal.ZERO).add(value)
                groupLiabilities.putIfAbsent(group, BigDecimal.ZERO)
            } else {
                groupLiabilities[group] = (groupLiabilities[group] ?: BigDecimal.ZERO).add(value.abs())
                groupAssets.putIfAbsent(group, BigDecimal.ZERO)
            }
        }

        for ((group, count) in groupCounts) {
            val a = groupAssets[group] ?: BigDecimal.ZERO
            val l = groupLiabilities[group] ?: BigDecimal.ZERO
            groupSummaries.add(GroupSummary(group, count, a.subtract(l), a, l))
        }
        groupSummaries.sortWith { x, y ->
            y.assets.add(y.liabilities).compareTo(x.assets.add(x.liabilities))
        }
    }

    private fun colorAssets(): Int = if (ui.dark) COLOR_ASSETS_DARK else COLOR_ASSETS_LIGHT

    private fun colorLiabilities(): Int = if (ui.dark) COLOR_LIABILITIES_DARK else COLOR_LIABILITIES_LIGHT

    private fun splitMoney(value: BigDecimal, integerSp: Int, decimalSp: Int): CharSequence {
        val raw = baseSymbol + formatMoney(value)
        val span = SpannableString(raw)
        val dot = raw.lastIndexOf('.')
        if (dot > 0) {
            span.setSpan(AbsoluteSizeSpan(integerSp, true), 0, dot, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            span.setSpan(AbsoluteSizeSpan(decimalSp, true), dot, raw.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return span
    }

    private fun render() {
        body.removeAllViews()
        val cAssets = colorAssets()
        val cLiabilities = colorLiabilities()

        val summaryCard = ui.col()
        summaryCard.background = ui.shape(ui.surface, 16f)
        ui.pad(summaryCard, 16, 16, 16, 16)

        summaryCard.addView(ui.label("净资产", 12, ui.muted, false))
        val netView = ui.label("", 26, ui.text, true)
        netView.text = splitMoney(netWorth, 26, 14)
        ui.pad(netView, 0, 2, 0, 14)
        summaryCard.addView(netView)

        val metricsRow = ui.row()
        val assetCol = ui.col()
        assetCol.addView(ui.label("总资产", 12, ui.muted, false))
        val assetVal = ui.label(baseSymbol + formatMoney(totalAssets), 15, cAssets, true)
        ui.pad(assetVal, 0, 2, 0, 0)
        assetCol.addView(assetVal)
        metricsRow.addView(assetCol, LinearLayout.LayoutParams(0, -2, 1f))

        val liabCol = ui.col()
        liabCol.addView(ui.label("总负债", 12, ui.muted, false))
        val liabVal = ui.label(baseSymbol + formatMoney(totalLiabilities), 15, cLiabilities, true)
        ui.pad(liabVal, 0, 2, 0, 0)
        liabCol.addView(liabVal)
        metricsRow.addView(liabCol, LinearLayout.LayoutParams(0, -2, 1f))

        summaryCard.addView(metricsRow)
        body.addView(summaryCard)
        ui.gap(body, 12)

        val trendCard = ui.col()
        trendCard.background = ui.shape(ui.surface, 16f)
        ui.pad(trendCard, 16, 16, 16, 16)

        val trendHeader = ui.row()
        trendHeader.addView(ui.label("资产趋势", 15, ui.text, true), LinearLayout.LayoutParams(0, -2, 1f))
        trendHeader.addView(rangePill("近6个月", 6))
        trendHeader.addView(View(this), LinearLayout.LayoutParams(ui.dp(8f), 1))
        trendHeader.addView(rangePill("近12个月", 12))
        trendCard.addView(trendHeader)
        ui.gap(trendCard, 10)

        val selectedInfo = ui.label(selectedMonthText(), 12, ui.muted, false)
        trendCard.addView(selectedInfo)
        ui.gap(trendCard, 8)

        val chartView = TrendChartView(
            this,
            monthLabels,
            netSeries,
            assetSeries,
            liabilitySeries,
            selectedMonthIndex,
            ui.accent,
            cAssets,
            cLiabilities,
            ui.muted
        ) { index ->
            selectedMonthIndex = index
            selectedInfo.text = selectedMonthText()
        }
        trendCard.addView(chartView, LinearLayout.LayoutParams(-1, ui.dp(200f)))
        ui.gap(trendCard, 10)

        val legend = ui.row()
        legend.gravity = Gravity.CENTER
        legend.addView(legendItem("净资产", ui.accent))
        legend.addView(legendItem("总资产", cAssets))
        legend.addView(legendItem("总负债", cLiabilities))
        trendCard.addView(legend)

        body.addView(trendCard)

        body.addView(ui.sectionTitle("分组资产分布"))

        if (groupSummaries.isEmpty()) {
            val emptyCard = ui.col()
            emptyCard.background = ui.segmentedShape(ui.surface, 3)
            ui.pad(emptyCard, 16, 16, 16, 16)
            emptyCard.addView(ui.label("暂无计入净资产的账户数据", 13, ui.muted, false))
            body.addView(emptyCard)
        } else {
            var grossTotal = BigDecimal.ZERO
            for (g in groupSummaries) {
                grossTotal = grossTotal.add(g.assets).add(g.liabilities)
            }
            val n = groupSummaries.size
            for (i in 0 until n) {
                val g = groupSummaries[i]
                val mode = if (n == 1) 3 else if (i == 0) 0 else if (i == n - 1) 2 else 1
                val rowCard = ui.col()
                rowCard.background = ui.segmentedShape(ui.surface, mode)
                ui.pad(rowCard, 16, 12, 16, 12)

                val volume = g.assets.add(g.liabilities)
                val ratio = if (grossTotal.signum() > 0) {
                    volume.divide(grossTotal, 4, RoundingMode.HALF_UP).toFloat()
                } else {
                    0f
                }
                val pct = String.format(Locale.CHINA, "%.1f%%", ratio * 100f)

                val rowTop = ui.row()
                rowTop.addView(
                    ui.label("${g.name} (${g.count})", 14, ui.text, true),
                    LinearLayout.LayoutParams(0, -2, 1f)
                )
                val valColor = if (g.net.signum() < 0) cLiabilities else ui.text
                rowTop.addView(ui.label("$baseSymbol${formatMoney(g.net)} · $pct", 13, valColor, false))
                rowCard.addView(rowTop)
                ui.gap(rowCard, 8)

                val barContainer = ui.row()
                barContainer.background = ui.shape(ui.background, 4f)
                val fillWidthPct = max(2, min(100, (ratio * 100f).roundToInt()))
                val fill = View(this)
                fill.background = ui.shape(if (g.net.signum() < 0) cLiabilities else ui.accent, 4f)
                barContainer.addView(fill, LinearLayout.LayoutParams(0, ui.dp(8f), fillWidthPct.toFloat()))
                if (fillWidthPct < 100) {
                    barContainer.addView(View(this), LinearLayout.LayoutParams(0, ui.dp(8f), (100 - fillWidthPct).toFloat()))
                }
                rowCard.addView(barContainer, LinearLayout.LayoutParams(-1, ui.dp(8f)))

                body.addView(rowCard)
                if (i < n - 1) {
                    ui.gap(body, 2)
                }
            }
        }
    }

    private fun rangePill(title: String, months: Int): View {
        val active = rangeMonths == months
        val activeTextColor = if (ui.dark) 0xFF003258.toInt() else Color.WHITE
        val pill = ui.label(title, 12, if (active) activeTextColor else ui.accent, active)
        pill.gravity = Gravity.CENTER
        ui.pad(pill, 12, 6, 12, 6)
        pill.background = ui.shape(if (active) ui.accent else ui.background, 16f)
        pill.setOnClickListener {
            if (rangeMonths != months) {
                rangeMonths = months
                selectedMonthIndex = -1
                loadAndRender()
            }
        }
        return pill
    }

    private fun legendItem(label: String, color: Int): View {
        val item = ui.row()
        ui.pad(item, 10, 0, 10, 0)
        val dot = View(this)
        dot.background = ui.shape(color, 4f)
        val dp = LinearLayout.LayoutParams(ui.dp(10f), ui.dp(10f))
        dp.rightMargin = ui.dp(5f)
        item.addView(dot, dp)
        item.addView(ui.label(label, 12, ui.muted, false))
        return item
    }

    private fun selectedMonthText(): String {
        if (monthLabels.isEmpty() || selectedMonthIndex < 0 || selectedMonthIndex >= monthLabels.size) {
            return ""
        }
        return "${monthLabels[selectedMonthIndex]}  净资产 $baseSymbol${formatMoney(netSeries[selectedMonthIndex])}  资产 $baseSymbol${formatMoney(assetSeries[selectedMonthIndex])}  负债 $baseSymbol${formatMoney(liabilitySeries[selectedMonthIndex])}"
    }

    /** Multi-series line chart for monthly net worth, assets, and liabilities. */
    private class TrendChartView(
        context: Context,
        private val labels: Array<String>,
        private val net: Array<BigDecimal>,
        private val assets: Array<BigDecimal>,
        private val liabilities: Array<BigDecimal>,
        private var selectedIndex: Int,
        private val netColor: Int,
        private val assetColor: Int,
        private val liabColor: Int,
        private val mutedColor: Int,
        private val onSelect: ((Int) -> Unit)?
    ) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            isClickable = true
        }

        private fun dp(n: Float): Float = n * resources.displayMetrics.density

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (net.isEmpty()) return

            val left = dp(10f)
            val right = width - dp(10f)
            val top = dp(14f)
            val bottom = height - dp(28f)
            val width = right - left
            val height = bottom - top
            if (width <= 0 || height <= 0) return

            val combined = arrayOfNulls<BigDecimal>(net.size * 3)
            System.arraycopy(net, 0, combined, 0, net.size)
            System.arraycopy(assets, 0, combined, net.size, assets.size)
            System.arraycopy(liabilities, 0, combined, net.size * 2, liabilities.size)
            val range = Statistics.SignedRange(combined)

            val zeroY = top + height * range.fractionFromTop(BigDecimal.ZERO)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1f)
            paint.color = mutedColor
            paint.alpha = 90
            canvas.drawLine(left, zeroY, right, zeroY, paint)
            paint.alpha = 255

            if (selectedIndex in net.indices) {
                val sx = xFor(selectedIndex, left, width, net.size)
                paint.color = netColor
                paint.alpha = 70
                canvas.drawLine(sx, top, sx, bottom, paint)
                paint.alpha = 255
            }

            drawSeries(canvas, assets, assetColor, range, left, width, top, height, false)
            drawSeries(canvas, liabilities, liabColor, range, left, width, top, height, false)
            drawSeries(canvas, net, netColor, range, left, width, top, height, true)

            paint.style = Paint.Style.FILL
            paint.color = mutedColor
            paint.textSize = dp(10f)
            paint.textAlign = Paint.Align.CENTER
            val step = if (labels.size > 7) 2 else 1
            for (i in labels.indices) {
                if (i % step == 0 || i == labels.size - 1) {
                    val x = xFor(i, left, width, labels.size)
                    canvas.drawText(labels[i], x, getHeight() - dp(6f), paint)
                }
            }
            paint.textAlign = Paint.Align.LEFT
        }

        private fun drawSeries(
            canvas: Canvas,
            series: Array<BigDecimal>,
            color: Int,
            range: Statistics.SignedRange,
            left: Float,
            width: Float,
            top: Float,
            height: Float,
            primary: Boolean
        ) {
            if (series.isEmpty()) return
            val path = Path()
            for (i in series.indices) {
                val x = xFor(i, left, width, series.size)
                val y = top + height * range.fractionFromTop(series[i])
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(if (primary) 2.4f else 1.6f)
            paint.color = color
            canvas.drawPath(path, paint)

            paint.style = Paint.Style.FILL
            for (i in series.indices) {
                val x = xFor(i, left, width, series.size)
                val y = top + height * range.fractionFromTop(series[i])
                val r = dp(if (i == selectedIndex) 4f else if (primary) 2.5f else 2f)
                canvas.drawCircle(x, y, r, paint)
            }
        }

        private fun xFor(index: Int, left: Float, width: Float, count: Int): Float =
            if (count <= 1) left + width / 2f else left + width * index / (count - 1f)

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (net.isEmpty()) return super.onTouchEvent(event)
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
                val left = dp(10f)
                val width = getWidth() - dp(20f)
                var idx = if (width <= 0) 0 else ((event.x - left) * (net.size - 1) / width).roundToInt()
                idx = max(0, min(net.size - 1, idx))
                if (idx != selectedIndex) {
                    selectedIndex = idx
                    invalidate()
                    onSelect?.invoke(idx)
                }
                if (action == MotionEvent.ACTION_UP) performClick()
                return true
            }
            return super.onTouchEvent(event)
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }
}
