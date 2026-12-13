@file:Suppress("DEPRECATION")

package cn.localledger.app

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowInsetsControllerCompat
import com.airbnb.lottie.LottieAnimationView
import com.airbnb.lottie.LottieDrawable
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class CalendarActivity : Activity() {
    companion object {
        private fun hasTable(db: SQLiteDatabase, table: String): Boolean {
            return try {
                db.rawQuery(
                    "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
                    arrayOf(table)
                ).use { c -> c.moveToFirst() }
            } catch (_: Exception) {
                false
            }
        }

        private fun loadAccountNames(db: SQLiteDatabase): Map<String, String> {
            val names = HashMap<String, String>()
            if (!hasTable(db, "asset_accounts")) return names
            try {
                db.rawQuery("SELECT id, name FROM asset_accounts", null).use { c ->
                    while (c.moveToNext()) {
                        names[c.getString(0)] = c.getString(1)
                    }
                }
            } catch (_: Exception) {
            }
            return names
        }
    }

    private var monthShift = 0
    private var drillYear = 0
    private var drillMonth = 0
    private var drillDay = 0
    private var selectedYear = 0
    private var selectedMonth = -1
    private var selectedDay = 0
    private var drillMode = false
    private var duplicateOnly = false
    private var billSearch = ""
    private var billDirection = "全部"
    private val heatMode = intArrayOf(0)
    private var dark = false
    private var background = 0
    private var surface = 0
    private var surfaceContainer = 0
    private var surfaceHigh = 0
    private var text = 0
    private var muted = 0
    private var accent = 0
    private var primaryContainer = 0
    private var onPrimaryContainer = 0
    private var amountGreen = 0
    private var amountRed = 0
    private var body: LinearLayout? = null
    private var mainScroll: ScrollView? = null

    private fun dp(n: Float): Int = (n * resources.displayMetrics.density).roundToInt()

    private fun palette() {
        dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        background = Color.parseColor(if (dark) "#101418" else "#F8F9FF")
        surface = Color.parseColor(if (dark) "#191C20" else "#F2F3F9")
        surfaceContainer = Color.parseColor(if (dark) "#1D2024" else "#ECEEF4")
        surfaceHigh = Color.parseColor(if (dark) "#272A2F" else "#E6E8EE")
        text = Color.parseColor(if (dark) "#E1E2E8" else "#191C20")
        muted = Color.parseColor(if (dark) "#C3C7CF" else "#42474E")
        accent = Color.parseColor(if (dark) "#A0CAFD" else "#35618E")
        primaryContainer = Color.parseColor(if (dark) "#184974" else "#D1E4FF")
        onPrimaryContainer = Color.parseColor(if (dark) "#D1E4FF" else "#184974")
        amountGreen = Color.parseColor(if (dark) "#5DD4B1" else "#0D7A5F")
        amountRed = Color.parseColor(if (dark) "#FFB4AB" else "#BA1A1A")
    }

    private fun shape(color: Int, radiusDp: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    /** mode: 0 = top (16/4), 1 = center (4/4), 2 = bottom (4/16), 3 = single (16/16). */
    private fun segmentedShape(color: Int, mode: Int): GradientDrawable {
        val big = dp(16f).toFloat()
        val small = dp(4f).toFloat()
        val topR = if (mode == 0 || mode == 3) big else small
        val botR = if (mode == 2 || mode == 3) big else small
        return GradientDrawable().apply {
            setColor(color)
            cornerRadii = floatArrayOf(topR, topR, topR, topR, botR, botR, botR, botR)
        }
    }

    private fun label(s: String, size: Int, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            text = s
            textSize = size.toFloat()
            setTextColor(color)
            if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            includeFontPadding = true
        }

    private fun col(): LinearLayout =
        LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun row(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

    private fun pad(v: View, l: Int, t: Int, r: Int, b: Int) {
        v.setPadding(dp(l.toFloat()), dp(t.toFloat()), dp(r.toFloat()), dp(b.toFloat()))
    }

    private fun gap(l: LinearLayout, height: Int) {
        l.addView(View(this), LinearLayout.LayoutParams(1, dp(height.toFloat())))
    }

    private fun toolbar(title: String, trailingAction: View?): LinearLayout {
        val bar = row()
        val back = ImageButton(this)
        back.setImageResource(R.drawable.setting_ref_ic_action_back)
        back.imageTintList = ColorStateList.valueOf(text)
        back.setBackgroundColor(Color.TRANSPARENT)
        back.contentDescription = "返回"
        back.setOnClickListener { finish() }
        bar.addView(back, LinearLayout.LayoutParams(dp(56f), dp(56f)))
        val heading = label(title, 18, text, false)
        heading.gravity = Gravity.CENTER_VERTICAL
        heading.isSingleLine = true
        heading.ellipsize = TextUtils.TruncateAt.END
        bar.addView(heading, LinearLayout.LayoutParams(0, dp(56f), 1f))
        if (trailingAction != null) {
            bar.addView(trailingAction)
        }
        return bar
    }

    private fun notice(s: String) {
        MaterialAlertDialogBuilder(this).setMessage(s).setPositiveButton("知道了", null).show()
    }

    private fun date(t: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(t))

    private fun timeOnly(t: Long): String =
        SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(t))

    private fun money(n: BigDecimal): String =
        n.setScale(2, RoundingMode.HALF_UP).toPlainString()

    private fun billMatches(b: JSONObject, accountNames: Map<String, String>?): Boolean {
        val dir = BillAccounting.direction(b)
        if (billDirection == "支出" && dir != "expenses") return false
        if (billDirection == "收入" && dir != "income") return false
        if (billDirection == "转账" && dir != "transfer") return false
        if (duplicateOnly && !b.optBoolean("isDuplicate")) return false
        if (billSearch.isEmpty()) return true
        val needle = billSearch.lowercase(Locale.ROOT)
        if (b.toString().lowercase(Locale.ROOT).contains(needle)) return true
        if ("transfer" == b.optString("transactionType") && accountNames != null) {
            val fromName = accountNames[b.optString("fromAccountId")]
            val toName = accountNames[b.optString("toAccountId")]
            return (fromName != null && fromName.lowercase(Locale.ROOT).contains(needle)) ||
                (toName != null && toName.lowercase(Locale.ROOT).contains(needle))
        }
        return false
    }

    private fun syncResult() {
        if (!drillMode) {
            setResult(RESULT_OK, Intent().putExtra("monthShift", monthShift))
        }
    }

    private fun ensureSelectedDate(displayedMonth: Calendar) {
        val today = Calendar.getInstance()
        val y = displayedMonth.get(Calendar.YEAR)
        val m = displayedMonth.get(Calendar.MONTH)
        if (selectedYear != y || selectedMonth != m || selectedDay < 1) {
            selectedYear = y
            selectedMonth = m
            selectedDay = if (today.get(Calendar.YEAR) == y && today.get(Calendar.MONTH) == m) {
                today.get(Calendar.DAY_OF_MONTH)
            } else {
                1
            }
        }
        val maxDay = displayedMonth.getActualMaximum(Calendar.DAY_OF_MONTH)
        if (selectedDay > maxDay) selectedDay = maxDay
    }

    override fun onCreate(b: Bundle?) {
        AppearanceSettings.apply(this)
        super.onCreate(b)
        val intent = intent
        if (intent != null) {
            monthShift = intent.getIntExtra("monthShift", 0)
            intent.getStringExtra("billSearch")?.let { billSearch = it }
            intent.getStringExtra("billDirection")?.let { billDirection = it }
            duplicateOnly = intent.getBooleanExtra("duplicateOnly", false)
            drillMode = intent.getBooleanExtra("drillMode", false)
            drillYear = intent.getIntExtra("drillYear", 0)
            drillMonth = intent.getIntExtra("drillMonth", 0)
            drillDay = intent.getIntExtra("drillDay", 0)
        }
        if (b != null) {
            monthShift = b.getInt("monthShift", monthShift)
            selectedYear = b.getInt("selectedYear", selectedYear)
            selectedMonth = b.getInt("selectedMonth", selectedMonth)
            selectedDay = b.getInt("selectedDay", selectedDay)
            billSearch = b.getString("billSearch", billSearch) ?: billSearch
            billDirection = b.getString("billDirection", billDirection) ?: billDirection
            duplicateOnly = b.getBoolean("duplicateOnly", duplicateOnly)
            drillMode = b.getBoolean("drillMode", drillMode)
            drillYear = b.getInt("drillYear", drillYear)
            drillMonth = b.getInt("drillMonth", drillMonth)
            drillDay = b.getInt("drillDay", drillDay)
            heatMode[0] = b.getInt("heatMode", 0)
        }
        syncResult()
        show()
    }

    override fun onSaveInstanceState(b: Bundle) {
        b.putInt("monthShift", monthShift)
        b.putInt("selectedYear", selectedYear)
        b.putInt("selectedMonth", selectedMonth)
        b.putInt("selectedDay", selectedDay)
        b.putString("billSearch", billSearch)
        b.putString("billDirection", billDirection)
        b.putBoolean("duplicateOnly", duplicateOnly)
        b.putBoolean("drillMode", drillMode)
        b.putInt("drillYear", drillYear)
        b.putInt("drillMonth", drillMonth)
        b.putInt("drillDay", drillDay)
        b.putInt("heatMode", heatMode[0])
        super.onSaveInstanceState(b)
    }

    override fun onResume() {
        super.onResume()
        if (AppearanceSettings.refreshIfChanged(this)) return
        if (body != null) show()
    }

    override fun finish() {
        syncResult()
        super.finish()
    }

    private fun show() {
        palette()
        window.statusBarColor = background
        window.navigationBarColor = background
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        val root = col()
        root.setBackgroundColor(background)
        SystemBars.apply(root)
        setContentView(root)

        if (drillMode) {
            val start = Calendar.getInstance()
            start.clear()
            start.set(drillYear, drillMonth, if (drillDay > 0) drillDay else 1, 0, 0, 0)
            val period = SimpleDateFormat("yyyy年 M月 d日", Locale.CHINA).format(start.time)
            root.addView(toolbar("$period 账单", null))
        } else {
            val today = Calendar.getInstance()
            val displayed = Calendar.getInstance()
            displayed.set(Calendar.DAY_OF_MONTH, 1)
            displayed.add(Calendar.MONTH, monthShift)
            ensureSelectedDate(displayed)
            val isTodaySelected = monthShift == 0 &&
                selectedYear == today.get(Calendar.YEAR) &&
                selectedMonth == today.get(Calendar.MONTH) &&
                selectedDay == today.get(Calendar.DAY_OF_MONTH)
            var todayBtn: View? = null
            if (!isTodaySelected) {
                val btn = label("今", 13, onPrimaryContainer, true)
                btn.gravity = Gravity.CENTER
                btn.background = shape(primaryContainer, 16f)
                btn.contentDescription = "回到今天"
                val lp = LinearLayout.LayoutParams(dp(32f), dp(32f))
                lp.rightMargin = dp(12f)
                btn.layoutParams = lp
                btn.setOnClickListener {
                    val now = Calendar.getInstance()
                    monthShift = 0
                    selectedYear = now.get(Calendar.YEAR)
                    selectedMonth = now.get(Calendar.MONTH)
                    selectedDay = now.get(Calendar.DAY_OF_MONTH)
                    syncResult()
                    show()
                }
                todayBtn = btn
            }
            root.addView(toolbar("收支日历", todayBtn))
        }

        val scroll = ScrollView(this)
        mainScroll = scroll
        scroll.isFillViewport = false
        scroll.clipToPadding = false
        val bodyCol = col()
        body = bodyCol
        pad(bodyCol, 12, 4, 12, 24)
        scroll.addView(bodyCol)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        if (drillMode) {
            showDayBills()
        } else {
            showCalendarPage()
        }
    }

    private fun showCalendarPage() {
        val start = Calendar.getInstance()
        start.set(Calendar.DAY_OF_MONTH, 1)
        start.set(Calendar.HOUR_OF_DAY, 0)
        start.set(Calendar.MINUTE, 0)
        start.set(Calendar.SECOND, 0)
        start.set(Calendar.MILLISECOND, 0)
        start.add(Calendar.MONTH, monthShift)
        ensureSelectedDate(start)

        val end = start.clone() as Calendar
        end.add(Calendar.MONTH, 1)
        val dayCount = start.getActualMaximum(Calendar.DAY_OF_MONTH)
        val dayIncome = Array(dayCount) { BigDecimal.ZERO }
        val dayExpense = Array(dayCount) { BigDecimal.ZERO }
        var monthIncome = BigDecimal.ZERO
        var monthExpense = BigDecimal.ZERO

        var categories: Map<String, CategoryStore.Category>
        val selectedDayBills = ArrayList<JSONObject>()
        var selectedIncome = BigDecimal.ZERO
        var selectedExpense = BigDecimal.ZERO

        CurrencyStore.getBaseCurrency(this)
        val activeBookId = BookStore.getActiveBookId(this)
        val db = Ledger(this)
        try {
            val readDb = db.readableDatabase
            categories = CategoryStore.byId(readDb)
            val accountNames = if (billSearch.isEmpty()) null else loadAccountNames(readDb)
            val hasCurrencies = hasTable(readDb, "currencies")
            readDb.rawQuery(
                "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time DESC,id",
                arrayOf(start.timeInMillis.toString(), end.timeInMillis.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    try {
                        val item = JSONObject(c.getString(0))
                        if (!BookStore.billMatchesBook(item, activeBookId)) continue
                        if (!billMatches(item, accountNames)) continue
                        val cal = Calendar.getInstance()
                        cal.timeInMillis = item.getLong("transactionTime")
                        val dayOfMonth = cal.get(Calendar.DAY_OF_MONTH)
                        val idx = dayOfMonth - 1
                        if (idx < 0 || idx >= dayCount) continue
                        var inc = BillAccounting.income(item)
                        var exp = BillAccounting.expense(item)
                        val billCurrency = item.optString("currency", "").trim()
                        if (hasCurrencies) {
                            if (inc.signum() != 0) inc = CurrencyStore.convertToBase(readDb, inc, billCurrency) ?: inc
                            if (exp.signum() != 0) exp = CurrencyStore.convertToBase(readDb, exp, billCurrency) ?: exp
                        }
                        dayIncome[idx] = dayIncome[idx].add(inc)
                        dayExpense[idx] = dayExpense[idx].add(exp)
                        monthIncome = monthIncome.add(inc)
                        monthExpense = monthExpense.add(exp)
                        if (dayOfMonth == selectedDay) {
                            selectedDayBills.add(item)
                            selectedIncome = selectedIncome.add(inc)
                            selectedExpense = selectedExpense.add(exp)
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        } finally {
            db.close()
        }

        val bodyCol = body ?: return
        val calendarCard = col()
        calendarCard.background = segmentedShape(surface, 3)
        pad(calendarCard, 12, 10, 12, 12)

        val switcher = row()
        val prev = ImageButton(this)
        prev.setImageResource(R.drawable.reference_ic_arrow_left)
        prev.imageTintList = ColorStateList.valueOf(accent)
        prev.setBackgroundColor(Color.TRANSPARENT)
        prev.contentDescription = "上个月"
        prev.setOnClickListener {
            monthShift--
            selectedDay = 0
            syncResult()
            show()
        }
        switcher.addView(prev, LinearLayout.LayoutParams(dp(40f), dp(40f)))

        val monthTitle = label(SimpleDateFormat("yyyy年 M月", Locale.CHINA).format(start.time), 16, text, true)
        monthTitle.gravity = Gravity.CENTER
        switcher.addView(monthTitle, LinearLayout.LayoutParams(0, dp(40f), 1f))

        val next = ImageButton(this)
        next.setImageResource(R.drawable.reference_ic_arrow_right)
        next.imageTintList = ColorStateList.valueOf(accent)
        next.setBackgroundColor(Color.TRANSPARENT)
        next.contentDescription = "下个月"
        next.setOnClickListener {
            monthShift++
            selectedDay = 0
            syncResult()
            show()
        }
        switcher.addView(next, LinearLayout.LayoutParams(dp(40f), dp(40f)))
        calendarCard.addView(switcher)

        val monthInfo = label(
            "月收入 ¥${money(monthIncome)}  ·  月支出 ¥${money(monthExpense)}  ·  结余 ¥${money(monthIncome.subtract(monthExpense))}",
            12, muted, false
        )
        monthInfo.gravity = Gravity.CENTER
        monthInfo.isSingleLine = true
        monthInfo.ellipsize = TextUtils.TruncateAt.END
        pad(monthInfo, 4, 2, 4, 8)
        calendarCard.addView(monthInfo)

        val chipRow = row()
        chipRow.gravity = Gravity.CENTER
        val modeNames = arrayOf("普通", "支出", "收入", "结余")
        for (m in modeNames.indices) {
            val active = heatMode[0] == m
            val chip = label(modeNames[m], 13, if (active) onPrimaryContainer else muted, active)
            chip.gravity = Gravity.CENTER
            chip.background = shape(if (active) primaryContainer else surfaceContainer, 16f)
            chip.contentDescription = "${modeNames[m]}热力显示"
            pad(chip, 12, 0, 12, 0)
            chip.setOnClickListener {
                heatMode[0] = m
                show()
            }
            val cp = LinearLayout.LayoutParams(0, dp(32f), 1f)
            if (m + 1 < modeNames.size) cp.rightMargin = dp(6f)
            chipRow.addView(chip, cp)
        }
        calendarCard.addView(chipRow)
        gap(calendarCard, 8)

        var peak = BigDecimal.ZERO
        for (i in 0 until dayCount) {
            val v = when (heatMode[0]) {
                1 -> dayExpense[i]
                2 -> dayIncome[i]
                else -> dayIncome[i].subtract(dayExpense[i]).abs()
            }
            if (v.abs() > peak) peak = v.abs()
        }
        val maxHeat = peak

        val table = TableLayout(this)
        table.isStretchAllColumns = true
        val weekdays = arrayOf("一", "二", "三", "四", "五", "六", "日")
        val weekHeader = TableRow(this)
        for (weekday in weekdays) {
            val wd = label(weekday, 12, muted, false)
            wd.gravity = Gravity.CENTER
            weekHeader.addView(wd, TableRow.LayoutParams(0, dp(28f), 1f))
        }
        table.addView(weekHeader)

        val today = Calendar.getInstance()
        val prefix = (start.get(Calendar.DAY_OF_WEEK) + 5) % 7
        val totalCells = prefix + dayCount
        for (r in 0 until (totalCells + 6) / 7) {
            val weekRow = TableRow(this)
            for (c in 0 until 7) {
                val dayNum = r * 7 + c - prefix + 1
                val cell = col()
                cell.gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
                if (dayNum in 1..dayCount) {
                    val isSelected = dayNum == selectedDay
                    val isToday = today.get(Calendar.YEAR) == start.get(Calendar.YEAR) &&
                        today.get(Calendar.MONTH) == start.get(Calendar.MONTH) &&
                        today.get(Calendar.DAY_OF_MONTH) == dayNum

                    var tileBg = if (isSelected) surfaceHigh else surfaceContainer
                    if (!isSelected && heatMode[0] != 0 && maxHeat.signum() > 0) {
                        val v = when (heatMode[0]) {
                            1 -> dayExpense[dayNum - 1]
                            2 -> dayIncome[dayNum - 1]
                            else -> dayIncome[dayNum - 1].subtract(dayExpense[dayNum - 1])
                        }
                        if (v.signum() != 0) {
                            val tint = if (heatMode[0] == 1 || (heatMode[0] == 3 && v.signum() < 0)) {
                                amountRed
                            } else {
                                amountGreen
                            }
                            val intensity = v.abs().divide(maxHeat, 4, RoundingMode.HALF_UP).toFloat()
                            tileBg = ColorUtils.blendARGB(surfaceContainer, tint, 0.12f + 0.28f * intensity)
                        }
                    }
                    val tile = shape(tileBg, 10f)
                    if (isSelected) {
                        tile.setStroke(dp(1f), accent)
                    }
                    cell.background = tile
                    pad(cell, 2, 4, 2, 3)

                    val num = label(
                        dayNum.toString(),
                        12,
                        if (isSelected) (if (dark) accent else Color.WHITE) else (if (isToday) accent else text),
                        isSelected || isToday
                    )
                    num.gravity = Gravity.CENTER
                    if (isSelected) {
                        num.background = shape(if (dark) primaryContainer else accent, 10f)
                    }
                    val numLp = LinearLayout.LayoutParams(dp(26f), dp(20f))
                    numLp.bottomMargin = dp(2f)
                    cell.addView(num, numLp)

                    addCellAmount(cell, dayIncome[dayNum - 1], amountGreen, "+")
                    addCellAmount(cell, dayExpense[dayNum - 1], amountRed, "−")

                    cell.contentDescription =
                        "${dayNum}日，收入${money(dayIncome[dayNum - 1])}元，支出${money(dayExpense[dayNum - 1])}元，点击查看当日账单"
                    cell.setOnClickListener {
                        selectedYear = start.get(Calendar.YEAR)
                        selectedMonth = start.get(Calendar.MONTH)
                        selectedDay = dayNum
                        show()
                    }
                }
                val cellLp = TableRow.LayoutParams(0, dp(56f), 1f)
                cellLp.setMargins(dp(2f), dp(2f), dp(2f), dp(2f))
                weekRow.addView(cell, cellLp)
            }
            table.addView(weekRow)
        }
        calendarCard.addView(table)
        bodyCol.addView(calendarCard)
        gap(bodyCol, 10)

        val selectedCal = start.clone() as Calendar
        selectedCal.set(Calendar.DAY_OF_MONTH, selectedDay)
        val dayHeading = SimpleDateFormat("M月d日 E", Locale.CHINA).format(selectedCal.time) +
            " · 共 ${selectedDayBills.size} 笔"
        renderSegmentedDayBills(dayHeading, selectedIncome, selectedExpense, selectedDayBills, categories)
    }

    private fun addCellAmount(cell: LinearLayout, amount: BigDecimal, color: Int, sign: String) {
        if (amount.signum() == 0) return
        val value = TextView(this)
        val prefix = if (amount.signum() < 0) (if ("−" == sign) "+" else "−") else sign
        value.text = prefix + money(amount.abs())
        value.setTextColor(color)
        value.textSize = 10f
        value.isSingleLine = true
        value.gravity = Gravity.CENTER
        value.setAutoSizeTextTypeUniformWithConfiguration(7, 10, 1, TypedValue.COMPLEX_UNIT_SP)
        cell.addView(value, LinearLayout.LayoutParams(-1, dp(14f)))
    }

    private fun renderSegmentedDayBills(
        dayHeading: String,
        income: BigDecimal,
        expense: BigDecimal,
        entries: ArrayList<JSONObject>,
        categories: Map<String, CategoryStore.Category>
    ) {
        val bodyCol = body ?: return
        val summaryCard = row()
        summaryCard.minimumHeight = dp(56f)
        pad(summaryCard, 16, 10, 16, 10)
        summaryCard.background = segmentedShape(surface, if (entries.isEmpty()) 3 else 0)

        val todayIcon = ImageView(this)
        todayIcon.setImageResource(
            if (entries.isEmpty()) R.drawable.reference_ic_today_empty else R.drawable.reference_ic_today
        )
        todayIcon.imageTintList = ColorStateList.valueOf(muted)
        todayIcon.background = shape(surfaceHigh, 14f)
        pad(todayIcon, 5, 5, 5, 5)
        summaryCard.addView(todayIcon, LinearLayout.LayoutParams(dp(28f), dp(28f)))

        val titleView = label(dayHeading, 13, muted, false)
        titleView.isSingleLine = true
        titleView.ellipsize = TextUtils.TruncateAt.END
        pad(titleView, 10, 0, 6, 0)
        summaryCard.addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))

        if (income.signum() != 0) {
            summaryCard.addView(label("收 ", 11, muted, false))
            val incTv = label(money(income), 13, amountGreen, true)
            pad(incTv, 0, 0, 8, 0)
            summaryCard.addView(incTv)
        }
        summaryCard.addView(label("支 ", 11, muted, false))
        summaryCard.addView(label(money(expense), 13, amountRed, true))
        bodyCol.addView(summaryCard)

        if (entries.isEmpty()) {
            gap(bodyCol, 12)
            val empty = col()
            empty.gravity = Gravity.CENTER_HORIZONTAL
            pad(empty, 24, 24, 24, 24)
            val lottie = LottieAnimationView(this)
            lottie.setAnimation("reference_puzzle.json")
            lottie.repeatCount = LottieDrawable.INFINITE
            lottie.playAnimation()
            empty.addView(lottie, LinearLayout.LayoutParams(dp(140f), dp(140f)))
            gap(empty, 8)
            val emptyMsg = label("当日暂无符合条件的账单", 13, muted, false)
            emptyMsg.gravity = Gravity.CENTER
            empty.addView(emptyMsg)
            bodyCol.addView(empty)
            return
        }

        for (i in entries.indices) {
            gap(bodyCol, 2)
            val mode = if (i == entries.size - 1) 2 else 1
            val item = entries[i]
            bodyCol.addView(
                SwipeDeleteRow(
                    this,
                    buildBillRow(item, categories, mode)
                ) { confirmBillDeletion(item) }
            )
        }
    }

    private fun buildBillRow(
        item: JSONObject,
        categories: Map<String, CategoryStore.Category>,
        segMode: Int
    ): View {
        val time = item.optLong("transactionTime")
        val code = item.optString("category")
        val name = CategoryStore.displayName(categories, code)
        var who = item.optString("merchant_name")
        if (who.isEmpty()) who = item.optString("product_name")
        if (who.isEmpty()) who = name
        if (BillAccounting.refund(item)) who = "退款 · $who"
        val source = item.optString("paymentSource")
        val txType = item.optString("transactionType")
        val incoming = "income" == txType
        val transfer = "transfer" == txType
        val amountText = (if (transfer) "↔" else if (incoming) "+" else "−") + "¥" + item.optString("amount")
        val amountColor = if (transfer) text else if (incoming) amountGreen else amountRed

        val card = row()
        card.minimumHeight = dp(60f)
        pad(card, 16, 10, 16, 10)
        card.background = segmentedShape(surface, segMode)
        card.isClickable = true
        card.isFocusable = true
        card.setOnClickListener { billDetail(item) }

        val icon = ImageView(this)
        icon.setImageResource(CategoryStore.iconResource(categories, code, incoming))
        val iconTint = if (transfer) {
            muted
        } else if (incoming) {
            Color.parseColor(if (dark) "#4DDAC8" else "#006A60")
        } else {
            Color.parseColor(if (dark) "#F2B8B5" else "#B3261E")
        }
        val iconBg = if (transfer) {
            surfaceHigh
        } else if (incoming) {
            Color.parseColor(if (dark) "#005049" else "#D6EEEB")
        } else {
            Color.parseColor(if (dark) "#8C1D18" else "#F9DEDC")
        }
        icon.imageTintList = ColorStateList.valueOf(iconTint)
        icon.background = shape(iconBg, 14f)
        pad(icon, 5, 5, 5, 5)
        val iconLp = LinearLayout.LayoutParams(dp(28f), dp(28f))
        iconLp.rightMargin = dp(12f)
        card.addView(icon, iconLp)

        val info = col()
        val firstLine = row()
        val titleView = label(who, 14, text, false)
        titleView.isSingleLine = true
        titleView.ellipsize = TextUtils.TruncateAt.END
        firstLine.addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))

        val amtView = label(amountText, 14, amountColor, true)
        amtView.isSingleLine = true
        val amtLp = LinearLayout.LayoutParams(-2, -2)
        amtLp.leftMargin = dp(8f)
        firstLine.addView(amtView, amtLp)
        info.addView(firstLine)

        val subText = timeOnly(time) + " · " + name +
            if (item.optBoolean("isDuplicate")) " · 疑似重复" else ""
        val secondLine = row()
        val secondLp = LinearLayout.LayoutParams(-1, -2)
        secondLp.topMargin = dp(3f)
        val subView = label(subText, 12, muted, false)
        subView.isSingleLine = true
        subView.ellipsize = TextUtils.TruncateAt.END
        secondLine.addView(subView, LinearLayout.LayoutParams(0, -2, 1f))
        if (source.isNotEmpty()) {
            val srcView = label(source, 10, muted, false)
            srcView.isSingleLine = true
            srcView.ellipsize = TextUtils.TruncateAt.END
            srcView.maxWidth = dp(110f)
            val srcLp = LinearLayout.LayoutParams(-2, -2)
            srcLp.leftMargin = dp(8f)
            secondLine.addView(srcView, srcLp)
        }
        info.addView(secondLine, secondLp)

        card.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        card.contentDescription = "$who，$subText，$amountText"
        return card
    }

    private fun showDayBills() {
        val start = Calendar.getInstance()
        start.clear()
        start.set(drillYear, drillMonth, if (drillDay > 0) drillDay else 1, 0, 0, 0)
        val end = start.clone() as Calendar
        end.add(Calendar.DAY_OF_MONTH, 1)
        val period = SimpleDateFormat("yyyy年 M月 d日", Locale.CHINA).format(start.time)
        val entries = ArrayList<JSONObject>()
        var categories: Map<String, CategoryStore.Category>
        var drillIncome = BigDecimal.ZERO
        var drillExpense = BigDecimal.ZERO
        CurrencyStore.getBaseCurrency(this)
        val activeBookId = BookStore.getActiveBookId(this)
        val db = Ledger(this)
        try {
            val readDb = db.readableDatabase
            categories = CategoryStore.byId(readDb)
            val accountNames = if (billSearch.isEmpty()) null else loadAccountNames(readDb)
            val hasCurrencies = hasTable(readDb, "currencies")
            readDb.rawQuery(
                "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time DESC,id",
                arrayOf(start.timeInMillis.toString(), end.timeInMillis.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    try {
                        val item = JSONObject(c.getString(0))
                        if (!BookStore.billMatchesBook(item, activeBookId)) continue
                        if (!billMatches(item, accountNames)) continue
                        entries.add(item)
                        var inc = BillAccounting.income(item)
                        var exp = BillAccounting.expense(item)
                        val billCurrency = item.optString("currency", "").trim()
                        if (hasCurrencies) {
                            if (inc.signum() != 0) inc = CurrencyStore.convertToBase(readDb, inc, billCurrency) ?: inc
                            if (exp.signum() != 0) exp = CurrencyStore.convertToBase(readDb, exp, billCurrency) ?: exp
                        }
                        drillIncome = drillIncome.add(inc)
                        drillExpense = drillExpense.add(exp)
                    } catch (_: Exception) {
                    }
                }
            }
        } finally {
            db.close()
        }
        renderSegmentedDayBills(
            "$period · 共 ${entries.size} 笔",
            drillIncome,
            drillExpense,
            entries,
            categories
        )
    }

    private fun billDetail(bill: JSONObject) {
        BillDetailSheet.show(this, bill, { confirmBillDeletion(bill) }, { show() })
    }

    private fun confirmBillDeletion(bill: JSONObject) {
        val id = bill.optString("billId")
        MaterialAlertDialogBuilder(this)
            .setTitle("删除这笔账单？")
            .setMessage(
                "${date(bill.optLong("transactionTime"))} · ¥${bill.optString("amount")}\n" +
                    "删除后可在设置中的账单回收站恢复。${AccountPosting.removalMessage(bill)}"
            )
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                try {
                    val previousScrollY = mainScroll?.scrollY ?: 0
                    val deleted = BillRecycleBin.moveToTrash(this, id, bill)
                    show()
                    val refreshedScroll = mainScroll
                    if (refreshedScroll != null) {
                        refreshedScroll.viewTreeObserver.addOnGlobalLayoutListener(
                            object : ViewTreeObserver.OnGlobalLayoutListener {
                                override fun onGlobalLayout() {
                                    refreshedScroll.viewTreeObserver.removeOnGlobalLayoutListener(this)
                                    if (mainScroll == refreshedScroll) {
                                        refreshedScroll.scrollTo(0, previousScrollY)
                                    }
                                }
                            }
                        )
                    }
                    if (deleted) {
                        LedgerWidgets.refreshAll(this)
                        Toast.makeText(this, "账单已删除", Toast.LENGTH_SHORT).show()
                    } else {
                        notice("账单不存在，或有关联退款及账单；请先处理退款或解除关联。")
                    }
                } catch (_: SQLException) {
                    notice("删除失败，请重试。")
                }
            }
            .show()
    }
}
