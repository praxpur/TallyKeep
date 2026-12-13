package cn.localledger.app

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/** Four home screen views. The launcher chooses a distinct provider for each variant. */
open class LedgerWidgets : AppWidgetProvider() {
    class Month : LedgerWidgets()
    class Today : LedgerWidgets()
    class Recent : LedgerWidgets()
    class Quick : LedgerWidgets()

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        var type = 0
        for (i in TYPES.indices) {
            if (javaClass == TYPES[i]) {
                type = i
                break
            }
        }
        for (id in ids) update(context, manager, id, type)
    }

    companion object {
        private val TYPES = arrayOf<Class<*>>(
            Month::class.java,
            Today::class.java,
            Recent::class.java,
            Quick::class.java
        )
        private val TITLES = arrayOf("本月收支", "今日收支", "最近账单", "快速记账")
        private val REFRESH_EXECUTOR = Executors.newSingleThreadExecutor()

        @JvmStatic
        fun refreshAllAsync(context: Context) {
            val app = context.applicationContext
            REFRESH_EXECUTOR.execute {
                try {
                    refreshAll(app)
                } catch (_: RuntimeException) {
                }
            }
        }

        @JvmStatic
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            for (type in TYPES.indices) {
                val ids = manager.getAppWidgetIds(ComponentName(context, TYPES[type]))
                for (id in ids) update(context, manager, id, type)
            }
        }

        private fun money(value: BigDecimal): String =
            value.setScale(2, RoundingMode.HALF_UP).toPlainString()

        private fun update(context: Context, manager: AppWidgetManager, id: Int, type: Int) {
            val hide = AppLock.isEnabled(context) ||
                WidgetDataConfig.isHideAmounts(context) ||
                context.getSharedPreferences("widget_settings", Context.MODE_PRIVATE)
                    .getBoolean("hide_amounts", false)
            val includeTransfers = WidgetDataConfig.isIncludeTransfers(context)
            val showBudgetProgress = WidgetDataConfig.isShowBudgetProgress(context)
            val selectedBookId = WidgetDataConfig.getSelectedBookId(context)
            val targetBookId = selectedBookId.ifEmpty { BookStore.getActiveBookId(context) }
            val quickEntryAction = WidgetDataConfig.getQuickEntryAction(context)
            val views = RemoteViews(context.packageName, R.layout.ledger_widget)
            views.setTextViewText(R.id.widget_title, TITLES[type])
            views.setViewVisibility(R.id.widget_badge, View.GONE)
            views.setViewVisibility(R.id.widget_metrics, View.GONE)
            views.setViewVisibility(R.id.widget_third_col, View.GONE)
            views.setViewVisibility(R.id.widget_quick_pill, View.GONE)
            views.setViewVisibility(R.id.widget_footer, View.GONE)
            views.setViewVisibility(R.id.widget_body, View.VISIBLE)

            val greenColor = ContextCompat.getColor(context, R.color.amount_green)
            val redColor = ContextCompat.getColor(context, R.color.amount_red)
            val onSurfaceColor = ContextCompat.getColor(context, R.color.md_theme_onSurface)
            val mutedColor = ContextCompat.getColor(context, R.color.md_theme_onSurfaceVariant)

            var body: CharSequence
            if (type == 3) {
                val quickLabel = when (quickEntryAction) {
                    WidgetDataConfig.ACTION_VOICE -> "🎙  点击语音记账"
                    WidgetDataConfig.ACTION_AUTO -> "⚡  点击自动记账"
                    else -> "＋  点击记一笔"
                }
                body = quickLabel
                views.setTextViewText(R.id.widget_quick_text, quickLabel)
                views.setViewVisibility(R.id.widget_quick_pill, View.VISIBLE)
                views.setViewVisibility(R.id.widget_body, View.GONE)
            } else if (hide) {
                body = "金额已隐藏，点击打开账单"
                views.setTextViewText(R.id.widget_badge, "隐私")
                views.setViewVisibility(R.id.widget_badge, View.VISIBLE)
            } else {
                val ledger = Ledger(context)
                try {
                    if (type == 2) {
                        val result = SpannableStringBuilder()
                        var count = 0
                        val categoryMap = CategoryStore.byId(ledger.readableDatabase)
                        ledger.readableDatabase.rawQuery(
                            "SELECT raw FROM bills ORDER BY transaction_time DESC",
                            null
                        ).use { c ->
                            while (c.moveToNext()) {
                                try {
                                    val bill = JSONObject(c.getString(0))
                                    if (!BookStore.billMatchesBook(bill, targetBookId)) continue
                                    if (result.isNotEmpty()) result.append('\n')
                                    var name = bill.optString("merchant_name", "")
                                    if (name.isEmpty()) {
                                        name = CategoryStore.displayName(
                                            categoryMap,
                                            bill.optString("category", "other")
                                        )
                                    }
                                    if (name.length > 8) name = name.substring(0, 8) + "…"
                                    val titleStart = result.length
                                    result.append(name)
                                    result.setSpan(
                                        ForegroundColorSpan(onSurfaceColor),
                                        titleStart,
                                        result.length,
                                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                                    )
                                    result.append(
                                        if (bill.optString("refundOf", "").isEmpty()) "  " else " · 退款  "
                                    )
                                    val dir = bill.optString("transactionType")
                                    val sign = when (dir) {
                                        "transfer" -> "↔"
                                        "income" -> "+"
                                        else -> "−"
                                    }
                                    val amtColor = when (dir) {
                                        "transfer" -> onSurfaceColor
                                        "income" -> greenColor
                                        else -> redColor
                                    }
                                    val amtStart = result.length
                                    result.append(sign).append("¥").append(bill.optString("amount", "0"))
                                    result.setSpan(
                                        ForegroundColorSpan(amtColor),
                                        amtStart,
                                        result.length,
                                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                                    )
                                    result.setSpan(
                                        StyleSpan(Typeface.BOLD),
                                        amtStart,
                                        result.length,
                                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                                    )
                                    if (++count >= 3) break
                                } catch (_: Exception) {
                                }
                            }
                        }
                        if (count > 0) {
                            views.setTextViewText(R.id.widget_badge, "$count 笔")
                            views.setViewVisibility(R.id.widget_badge, View.VISIBLE)
                        }
                        body = if (result.isEmpty()) "暂无账单" else result
                    } else {
                        val start = Calendar.getInstance()
                        start.set(Calendar.HOUR_OF_DAY, 0)
                        start.set(Calendar.MINUTE, 0)
                        start.set(Calendar.SECOND, 0)
                        start.set(Calendar.MILLISECOND, 0)
                        if (type == 0) start.set(Calendar.DAY_OF_MONTH, 1)
                        val end = start.clone() as Calendar
                        end.add(if (type == 0) Calendar.MONTH else Calendar.DAY_OF_MONTH, 1)
                        var income = BigDecimal.ZERO
                        var expense = BigDecimal.ZERO
                        var transfer = BigDecimal.ZERO
                        val rdb = ledger.readableDatabase
                        val baseSym = CurrencyStore.symbol(CurrencyStore.getBaseCurrency(context))
                        rdb.rawQuery(
                            "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<?",
                            arrayOf(start.timeInMillis.toString(), end.timeInMillis.toString())
                        ).use { c ->
                            while (c.moveToNext()) {
                                try {
                                    val bill = JSONObject(c.getString(0))
                                    if (!BookStore.billMatchesBook(bill, targetBookId)) continue
                                    val billCurrency = bill.optString("currency", "").trim()
                                    if (includeTransfers && "transfer" == BillAccounting.direction(bill)) {
                                        val rawTr = BillAccounting.amount(bill)
                                        val convTr = if (rawTr.signum() != 0) (CurrencyStore.convertToBase(context, rdb, rawTr, billCurrency) ?: rawTr) else rawTr
                                        transfer = transfer.add(convTr)
                                    }
                                    val rawInc = BillAccounting.income(bill)
                                    val rawExp = BillAccounting.expense(bill)
                                    income = income.add(if (rawInc.signum() != 0) (CurrencyStore.convertToBase(context, rdb, rawInc, billCurrency) ?: rawInc) else rawInc)
                                    expense = expense.add(if (rawExp.signum() != 0) (CurrencyStore.convertToBase(context, rdb, rawExp, billCurrency) ?: rawExp) else rawExp)
                                } catch (_: Exception) {
                                }
                            }
                        }
                        views.setViewVisibility(R.id.widget_metrics, View.VISIBLE)
                        views.setViewVisibility(R.id.widget_body, View.GONE)
                        views.setTextViewText(R.id.widget_income_value, baseSym + money(income))
                        views.setTextViewText(R.id.widget_expense_value, baseSym + money(expense))
                        if (includeTransfers) {
                            views.setViewVisibility(R.id.widget_third_col, View.VISIBLE)
                            views.setTextViewText(R.id.widget_third_value, baseSym + money(transfer))
                        }
                        val sb = StringBuilder()
                        sb.append("收入  ").append(baseSym).append(money(income)).append("\n支出  ").append(baseSym).append(money(expense))
                        if (includeTransfers) {
                            sb.append("\n转账  ").append(baseSym).append(money(transfer))
                        }
                        if (type == 0 && showBudgetProgress) {
                            val monthKey = String.format(
                                Locale.US,
                                "%04d-%02d",
                                start.get(Calendar.YEAR),
                                start.get(Calendar.MONTH) + 1
                            )
                            try {
                                val db = ledger.writableDatabase
                                try {
                                    BudgetRollover.applyIfNeeded(context, db, monthKey)
                                } catch (_: Exception) {
                                }
                                var budgets = BudgetStore.listHomeBudgets(db, monthKey)
                                if (budgets.isEmpty()) {
                                    val visible = ArrayList<BudgetStore.Budget>()
                                    for (item in BudgetStore.list(db, monthKey)) {
                                        if (!item.hidden) visible.add(item)
                                    }
                                    budgets = visible
                                }
                                if (budgets.isNotEmpty()) {
                                    val b = budgets[0]
                                    val pct = max(0, min(100, b.progressPermille() / 10))
                                    val budgetLine = "预算 " + b.name + " " + pct + "% · " +
                                        (if (b.overspent()) "超支 ¥" else "剩余 ¥") + money(b.remaining().abs())
                                    sb.append('\n').append(budgetLine)
                                    views.setTextViewText(R.id.widget_footer, budgetLine)
                                    views.setTextColor(
                                        R.id.widget_footer,
                                        if (b.overspent()) redColor else mutedColor
                                    )
                                    views.setViewVisibility(R.id.widget_footer, View.VISIBLE)
                                }
                            } catch (_: Exception) {
                            }
                        }
                        body = sb.toString()
                    }
                } catch (_: Exception) {
                    body = "暂时无法读取账单"
                } finally {
                    ledger.close()
                }
            }
            views.setTextViewText(R.id.widget_body, body)
            val open = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            open.action = "cn.localledger.app.WIDGET_$type"
            if (selectedBookId.isNotEmpty()) open.putExtra("widget_book_id", targetBookId)
            if (type == 3) {
                open.putExtra("widget_quick_entry", true)
                open.putExtra("widget_quick_entry_action", quickEntryAction)
            }
            val action = PendingIntent.getActivity(
                context,
                type,
                open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(android.R.id.background, action)
            views.setOnClickPendingIntent(R.id.widget_title, action)
            views.setOnClickPendingIntent(R.id.widget_metrics, action)
            views.setOnClickPendingIntent(R.id.widget_quick_pill, action)
            views.setOnClickPendingIntent(R.id.widget_body, action)
            views.setOnClickPendingIntent(R.id.widget_footer, action)
            manager.updateAppWidget(id, views)
        }

        @JvmStatic
        fun showSettings(activity: Activity?) {
            if (activity == null || activity.isFinishing) return
            if (!WidgetDataConfig.isHideAmounts(activity) &&
                activity.getSharedPreferences("widget_settings", Context.MODE_PRIVATE)
                    .getBoolean("hide_amounts", false)
            ) {
                WidgetDataConfig.setHideAmounts(activity, true)
            }
            WidgetDataConfig.show(activity) {
                activity.getSharedPreferences("widget_settings", Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean("hide_amounts", WidgetDataConfig.isHideAmounts(activity))
                    .apply()
                refreshAllAsync(activity)
            }
        }
    }
}
