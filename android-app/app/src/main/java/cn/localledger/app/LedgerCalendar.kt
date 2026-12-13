package cn.localledger.app

import android.app.Activity
import android.database.sqlite.SQLiteDatabase
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/** Local monthly calendar. Raw transaction amounts are shown with no implicit refund adjustments. */
object LedgerCalendar {
    fun interface BillFilter {
        fun matches(bill: JSONObject): Boolean
    }

    fun interface DaySelected {
        fun onDaySelected(day: Calendar)
    }

    fun interface MonthChanged {
        fun onMonthChanged(month: Calendar)
    }

    private fun dp(activity: Activity, n: Int): Int =
        (n * activity.resources.displayMetrics.density).roundToInt()

    /** Color the daily summary amounts without changing its caller-supplied totals. */
    @JvmStatic
    fun colorDailyAmounts(view: View?, dark: Boolean) {
        if (view is TextView) {
            val value = view.text.toString()
            val income = value.indexOf("收 ")
            val expense = value.indexOf("支 ")
            if (income >= 0 && expense > income) {
                val colored = SpannableString(value)
                val green = if (dark) 0xff5dd4b1.toInt() else 0xff0d7a5f.toInt()
                val red = if (dark) 0xffffb4ab.toInt() else 0xffba1a1a.toInt()
                colored.setSpan(
                    ForegroundColorSpan(green),
                    income,
                    expense,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                colored.setSpan(
                    ForegroundColorSpan(red),
                    expense,
                    value.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                view.text = colored
            }
        } else if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                colorDailyAmounts(view.getChildAt(i), dark)
            }
        }
    }

    @JvmStatic
    fun create(
        activity: Activity,
        initialMonth: Calendar,
        filter: BillFilter?,
        onDaySelected: DaySelected,
        monthChanged: MonthChanged,
        textColor: Int,
        mutedColor: Int,
        accentColor: Int,
        surfaceColor: Int,
        dark: Boolean
    ): View {
        return create(
            activity,
            initialMonth,
            filter,
            onDaySelected,
            monthChanged,
            textColor,
            mutedColor,
            accentColor,
            surfaceColor,
            dark,
            intArrayOf(0)
        )
    }

    @JvmStatic
    fun create(
        activity: Activity,
        initialMonth: Calendar,
        filter: BillFilter?,
        onDaySelected: DaySelected,
        monthChanged: MonthChanged,
        textColor: Int,
        mutedColor: Int,
        accentColor: Int,
        surfaceColor: Int,
        dark: Boolean,
        heatState: IntArray?
    ): View {
        val month = initialMonth.clone() as Calendar
        month.set(Calendar.DAY_OF_MONTH, 1)
        val container = LinearLayout(activity)
        container.orientation = LinearLayout.VERTICAL
        val horizontal = dp(activity, 12)
        container.setPadding(horizontal, 0, horizontal, dp(activity, 8))
        val heatMode = if (heatState != null && heatState.isNotEmpty()) heatState else intArrayOf(0)

        val render = object : Runnable {
            override fun run() {
                container.removeAllViews()
                val start = month.clone() as Calendar
                start.set(Calendar.DAY_OF_MONTH, 1)
                start.set(Calendar.HOUR_OF_DAY, 0)
                start.set(Calendar.MINUTE, 0)
                start.set(Calendar.SECOND, 0)
                start.set(Calendar.MILLISECOND, 0)
                val end = start.clone() as Calendar
                end.add(Calendar.MONTH, 1)
                val count = start.getActualMaximum(Calendar.DAY_OF_MONTH)
                val income = Array(count) { BigDecimal.ZERO }
                val expense = Array(count) { BigDecimal.ZERO }
                CurrencyStore.getBaseCurrency(activity)
                val activeBookId = BookStore.getActiveBookId(activity)

                val ledger = Ledger(activity)
                try {
                    val db = ledger.readableDatabase
                    val hasCurrencies = hasTable(db, "currencies")
                    db.rawQuery(
                        "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<?",
                        arrayOf(start.timeInMillis.toString(), end.timeInMillis.toString())
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            try {
                                val bill = JSONObject(cursor.getString(0))
                                if (!BookStore.billMatchesBook(bill, activeBookId)) continue
                                if (filter != null && !filter.matches(bill)) continue
                                val day = Calendar.getInstance()
                                day.timeInMillis = bill.getLong("transactionTime")
                                val index = day.get(Calendar.DAY_OF_MONTH) - 1
                                if (index < 0 || index >= count) continue
                                var inc = BillAccounting.income(bill)
                                var exp = BillAccounting.expense(bill)
                                val billCurrency = bill.optString("currency", "").trim()
                                if (hasCurrencies) {
                                    if (inc.signum() != 0) inc = CurrencyStore.convertToBase(db, inc, billCurrency) ?: inc
                                    if (exp.signum() != 0) exp = CurrencyStore.convertToBase(db, exp, billCurrency) ?: exp
                                }
                                income[index] = income[index].add(inc)
                                expense[index] = expense[index].add(exp)
                            } catch (_: Exception) {
                                // Malformed records are not added to a total.
                            }
                        }
                    }
                } finally {
                    ledger.close()
                }

                val nav = LinearLayout(activity)
                nav.gravity = Gravity.CENTER_VERTICAL
                val previous = navButton(activity, "‹", accentColor)
                previous.contentDescription = "上个月"
                previous.setOnClickListener {
                    month.add(Calendar.MONTH, -1)
                    monthChanged.onMonthChanged(month.clone() as Calendar)
                    run()
                }
                nav.addView(previous, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))

                val heading = TextView(activity)
                heading.text = SimpleDateFormat("yyyy年 M月", Locale.CHINA).format(start.time)
                heading.setTextColor(textColor)
                heading.textSize = 17f
                heading.gravity = Gravity.CENTER
                nav.addView(heading, LinearLayout.LayoutParams(0, dp(activity, 48), 1f))

                val next = navButton(activity, "›", accentColor)
                next.contentDescription = "下个月"
                next.setOnClickListener {
                    month.add(Calendar.MONTH, 1)
                    monthChanged.onMonthChanged(month.clone() as Calendar)
                    run()
                }
                nav.addView(next, LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)))
                container.addView(nav)

                val note = TextView(activity)
                note.text = "按当前筛选统计；" + BillAccounting.POLICY_NOTE
                note.textSize = 11f
                note.setTextColor(mutedColor)
                note.gravity = Gravity.CENTER
                note.setPadding(0, dp(activity, 3), 0, dp(activity, 8))
                container.addView(note)

                val modes = LinearLayout(activity)
                modes.gravity = Gravity.CENTER
                val modeNames = arrayOf("普通", "支出", "收入", "结余")
                for (mode in modeNames.indices) {
                    val option = TextView(activity)
                    option.text = modeNames[mode]
                    option.textSize = 12f
                    option.setTextColor(if (mode == heatMode[0]) accentColor else mutedColor)
                    option.gravity = Gravity.CENTER
                    option.contentDescription = modeNames[mode] + "热力显示"
                    option.setOnClickListener {
                        heatMode[0] = mode
                        run()
                    }
                    modes.addView(option, LinearLayout.LayoutParams(0, dp(activity, 38), 1f))
                }
                container.addView(modes)

                var peak = BigDecimal.ZERO
                for (i in 0 until count) {
                    val value = when (heatMode[0]) {
                        1 -> expense[i]
                        2 -> income[i]
                        else -> income[i].subtract(expense[i]).abs()
                    }
                    if (value.abs() > peak) peak = value.abs()
                }
                val maxHeat = peak

                val table = TableLayout(activity)
                table.isStretchAllColumns = true
                val weekdays = arrayOf("一", "二", "三", "四", "五", "六", "日")
                val header = TableRow(activity)
                for (weekday in weekdays) {
                    val label = TextView(activity)
                    label.text = weekday
                    label.setTextColor(mutedColor)
                    label.textSize = 12f
                    label.gravity = Gravity.CENTER
                    header.addView(label, TableRow.LayoutParams(0, dp(activity, 32), 1f))
                }
                table.addView(header)

                val prefix = (start.get(Calendar.DAY_OF_WEEK) + 5) % 7
                val cells = prefix + count
                val green = if (dark) 0xff5dd4b1.toInt() else 0xff0d7a5f.toInt()
                val red = if (dark) 0xffffb4ab.toInt() else 0xffba1a1a.toInt()
                for (rowIndex in 0 until (cells + 6) / 7) {
                    val row = TableRow(activity)
                    for (column in 0 until 7) {
                        val dayNumber = rowIndex * 7 + column - prefix + 1
                        val cell = LinearLayout(activity)
                        cell.gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
                        cell.orientation = LinearLayout.VERTICAL
                        if (dayNumber in 1..count) {
                            val tile = GradientDrawable()
                            tile.setColor(surfaceColor)
                            tile.cornerRadius = dp(activity, 12).toFloat()
                            cell.background = tile
                            cell.setPadding(dp(activity, 1), dp(activity, 2), dp(activity, 1), dp(activity, 2))
                            if (heatMode[0] != 0 && maxHeat.signum() > 0) {
                                val value = when (heatMode[0]) {
                                    1 -> expense[dayNumber - 1]
                                    2 -> income[dayNumber - 1]
                                    else -> income[dayNumber - 1].subtract(expense[dayNumber - 1])
                                }
                                if (value.signum() != 0) {
                                    val tint = if (heatMode[0] == 1 || (heatMode[0] == 3 && value.signum() < 0)) red else green
                                    val intensity = value.abs().divide(maxHeat, 4, RoundingMode.HALF_UP).toFloat()
                                    val heat = GradientDrawable()
                                    heat.setColor(ColorUtils.blendARGB(surfaceColor, tint, 0.10f + 0.30f * intensity))
                                    heat.cornerRadius = dp(activity, 10).toFloat()
                                    cell.background = heat
                                }
                            }
                            val number = TextView(activity)
                            number.text = dayNumber.toString()
                            number.setTextColor(textColor)
                            number.textSize = 14f
                            number.gravity = Gravity.CENTER
                            cell.addView(number, LinearLayout.LayoutParams(-1, dp(activity, 18)))
                            addAmount(activity, cell, income[dayNumber - 1], green, "+")
                            addAmount(activity, cell, expense[dayNumber - 1], red, "−")
                            cell.contentDescription =
                                "${dayNumber}日，收入${format(income[dayNumber - 1])}元，支出${format(expense[dayNumber - 1])}元，点击查看账单"
                            cell.setOnClickListener {
                                val selected = start.clone() as Calendar
                                selected.set(Calendar.DAY_OF_MONTH, dayNumber)
                                onDaySelected.onDaySelected(selected)
                            }
                        }
                        val cellParams = TableRow.LayoutParams(0, dp(activity, 56), 1f)
                        cellParams.setMargins(dp(activity, 1), dp(activity, 1), dp(activity, 1), dp(activity, 1))
                        row.addView(cell, cellParams)
                    }
                    table.addView(row)
                }
                container.addView(table)
            }
        }
        render.run()
        return container
    }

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

    private fun navButton(activity: Activity, label: String, color: Int): TextView {
        val button = TextView(activity)
        button.text = label
        button.textSize = 30f
        button.setTextColor(color)
        button.gravity = Gravity.CENTER
        return button
    }

    private fun format(amount: BigDecimal): String =
        amount.setScale(2, RoundingMode.HALF_UP).toPlainString()

    private fun addAmount(
        activity: Activity,
        cell: LinearLayout,
        amount: BigDecimal,
        color: Int,
        sign: String
    ) {
        if (amount.signum() == 0) return
        val value = TextView(activity)
        val prefix = if (amount.signum() < 0) {
            if (sign == "−") "+" else "−"
        } else {
            sign
        }
        value.text = prefix + format(amount.abs())
        value.setTextColor(color)
        value.textSize = 9f
        value.setAutoSizeTextTypeUniformWithConfiguration(6, 9, 1, TypedValue.COMPLEX_UNIT_SP)
        value.isSingleLine = true
        value.gravity = Gravity.CENTER
        cell.addView(value, LinearLayout.LayoutParams(-1, dp(activity, 15)))
    }
}
