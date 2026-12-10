package cn.localledger.app;

import android.app.Activity;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.View;
import android.widget.RemoteViews;
import androidx.core.content.ContextCompat;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** Four home screen views. The launcher chooses a distinct provider for each variant. */
public class LedgerWidgets extends AppWidgetProvider {
  public static final class Month extends LedgerWidgets {}
  public static final class Today extends LedgerWidgets {}
  public static final class Recent extends LedgerWidgets {}
  public static final class Quick extends LedgerWidgets {}
  private static final Class<?>[] TYPES = {Month.class, Today.class, Recent.class, Quick.class};
  private static final String[] TITLES = {"本月收支", "今日收支", "最近账单", "快速记账"};
  private static final java.util.concurrent.ExecutorService REFRESH_EXECUTOR =
      java.util.concurrent.Executors.newSingleThreadExecutor();
  public static void refreshAllAsync(Context context) {
    Context app = context.getApplicationContext();
    REFRESH_EXECUTOR.execute(() -> {
      try { refreshAll(app); } catch (RuntimeException ignored) {}
    });
  }
  public static void refreshAll(Context context) {
    AppWidgetManager manager = AppWidgetManager.getInstance(context);
    for (int type = 0; type < TYPES.length; type++) {
      int[] ids = manager.getAppWidgetIds(new ComponentName(context, TYPES[type]));
      for (int id : ids) update(context, manager, id, type);
    }
  }
  @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
    int type = 0;
    for (int i = 0; i < TYPES.length; i++) if (getClass() == TYPES[i]) { type = i; break; }
    for (int id : ids) update(context, manager, id, type);
  }
  private static String money(BigDecimal value) { return value.setScale(2, RoundingMode.HALF_UP).toPlainString(); }
  private static void update(Context context, AppWidgetManager manager, int id, int type) {
    boolean hide = AppLock.isEnabled(context)
        || WidgetDataConfig.isHideAmounts(context)
        || context.getSharedPreferences("widget_settings", Context.MODE_PRIVATE).getBoolean("hide_amounts", false);
    boolean includeTransfers = WidgetDataConfig.isIncludeTransfers(context);
    boolean showBudgetProgress = WidgetDataConfig.isShowBudgetProgress(context);
    String selectedBookId = WidgetDataConfig.getSelectedBookId(context);
    String targetBookId = selectedBookId.isEmpty() ? BookStore.getActiveBookId(context) : selectedBookId;
    String quickEntryAction = WidgetDataConfig.getQuickEntryAction(context);
    RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.ledger_widget);
    views.setTextViewText(R.id.widget_title, TITLES[type]);
    views.setViewVisibility(R.id.widget_badge, View.GONE);
    views.setViewVisibility(R.id.widget_metrics, View.GONE);
    views.setViewVisibility(R.id.widget_third_col, View.GONE);
    views.setViewVisibility(R.id.widget_quick_pill, View.GONE);
    views.setViewVisibility(R.id.widget_footer, View.GONE);
    views.setViewVisibility(R.id.widget_body, View.VISIBLE);

    int greenColor = ContextCompat.getColor(context, R.color.amount_green);
    int redColor = ContextCompat.getColor(context, R.color.amount_red);
    int onSurfaceColor = ContextCompat.getColor(context, R.color.md_theme_onSurface);
    int mutedColor = ContextCompat.getColor(context, R.color.md_theme_onSurfaceVariant);

    CharSequence body;
    if (type == 3) {
      String quickLabel;
      if (WidgetDataConfig.ACTION_VOICE.equals(quickEntryAction)) quickLabel = "🎙  点击语音记账";
      else if (WidgetDataConfig.ACTION_AUTO.equals(quickEntryAction)) quickLabel = "⚡  点击自动记账";
      else quickLabel = "＋  点击记一笔";
      body = quickLabel;
      views.setTextViewText(R.id.widget_quick_text, quickLabel);
      views.setViewVisibility(R.id.widget_quick_pill, View.VISIBLE);
      views.setViewVisibility(R.id.widget_body, View.GONE);
    } else if (hide) {
      body = "金额已隐藏，点击打开账单";
      views.setTextViewText(R.id.widget_badge, "隐私");
      views.setViewVisibility(R.id.widget_badge, View.VISIBLE);
    } else {
      try (Ledger ledger = new Ledger(context)) {
        if (type == 2) {
          SpannableStringBuilder result = new SpannableStringBuilder();
          int count = 0;
          java.util.Map<String, CategoryStore.Category> categoryMap =
              CategoryStore.byId(ledger.getReadableDatabase());
          try (Cursor c = ledger.getReadableDatabase().rawQuery("SELECT raw FROM bills ORDER BY transaction_time DESC", null)) {
            while (c.moveToNext()) {
              try {
                JSONObject bill = new JSONObject(c.getString(0));
                if (!BookStore.billMatchesBook(bill, targetBookId)) continue;
                if (result.length() > 0) result.append('\n');
                String name = bill.optString("merchant_name", "");
                if (name.isEmpty()) name = CategoryStore.displayName(categoryMap, bill.optString("category", "other"));
                if (name.length() > 8) name = name.substring(0, 8) + "…";
                int titleStart = result.length();
                result.append(name);
                result.setSpan(new ForegroundColorSpan(onSurfaceColor), titleStart, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                result.append(bill.optString("refundOf", "").isEmpty() ? "  " : " · 退款  ");
                String dir = bill.optString("transactionType");
                String sign = "transfer".equals(dir) ? "↔" : "income".equals(dir) ? "+" : "−";
                int amtColor = "transfer".equals(dir) ? onSurfaceColor : ("income".equals(dir) ? greenColor : redColor);
                int amtStart = result.length();
                result.append(sign).append("¥").append(bill.optString("amount", "0"));
                result.setSpan(new ForegroundColorSpan(amtColor), amtStart, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                result.setSpan(new StyleSpan(Typeface.BOLD), amtStart, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (++count >= 3) break;
              } catch (Exception ignored) {}
            }
          }
          if (count > 0) {
            views.setTextViewText(R.id.widget_badge, count + " 笔");
            views.setViewVisibility(R.id.widget_badge, View.VISIBLE);
          }
          body = result.length() == 0 ? "暂无账单" : result;
        } else {
          Calendar start = Calendar.getInstance();
          start.set(Calendar.HOUR_OF_DAY, 0); start.set(Calendar.MINUTE, 0); start.set(Calendar.SECOND, 0); start.set(Calendar.MILLISECOND, 0);
          if (type == 0) start.set(Calendar.DAY_OF_MONTH, 1);
          Calendar end = (Calendar) start.clone(); end.add(type == 0 ? Calendar.MONTH : Calendar.DAY_OF_MONTH, 1);
          BigDecimal income = BigDecimal.ZERO, expense = BigDecimal.ZERO, transfer = BigDecimal.ZERO;
          try (Cursor c = ledger.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<?", new String[]{String.valueOf(start.getTimeInMillis()), String.valueOf(end.getTimeInMillis())})) {
            while (c.moveToNext()) try {
              JSONObject bill = new JSONObject(c.getString(0));
              if (!BookStore.billMatchesBook(bill, targetBookId)) continue;
              if (includeTransfers && "transfer".equals(BillAccounting.direction(bill))) {
                transfer = transfer.add(BillAccounting.amount(bill));
              }
              income = income.add(BillAccounting.income(bill));
              expense = expense.add(BillAccounting.expense(bill));
            } catch (Exception ignored) {}
          }
          views.setViewVisibility(R.id.widget_metrics, View.VISIBLE);
          views.setViewVisibility(R.id.widget_body, View.GONE);
          views.setTextViewText(R.id.widget_income_value, "¥" + money(income));
          views.setTextViewText(R.id.widget_expense_value, "¥" + money(expense));
          if (includeTransfers) {
            views.setViewVisibility(R.id.widget_third_col, View.VISIBLE);
            views.setTextViewText(R.id.widget_third_value, "¥" + money(transfer));
          }
          StringBuilder sb = new StringBuilder();
          sb.append("收入  ¥").append(money(income)).append("\n支出  ¥").append(money(expense));
          if (includeTransfers) {
            sb.append("\n转账  ¥").append(money(transfer));
          }
          if (type == 0 && showBudgetProgress) {
            String monthKey = String.format(Locale.US, "%04d-%02d", start.get(Calendar.YEAR), start.get(Calendar.MONTH) + 1);
            try {
              SQLiteDatabase db = ledger.getWritableDatabase();
              try {
                BudgetRollover.applyIfNeeded(context, db, monthKey);
              } catch (Exception ignored) {}
              List<BudgetStore.Budget> budgets = BudgetStore.listHomeBudgets(db, monthKey);
              if (budgets.isEmpty()) {
                budgets = new java.util.ArrayList<>();
                for (BudgetStore.Budget item : BudgetStore.list(db, monthKey)) {
                  if (!item.hidden) budgets.add(item);
                }
              }
              if (!budgets.isEmpty()) {
                BudgetStore.Budget b = budgets.get(0);
                int pct = Math.max(0, Math.min(100, b.progressPermille() / 10));
                String budgetLine = "预算 " + b.name + " " + pct + "% · "
                    + (b.overspent() ? "超支 ¥" : "剩余 ¥") + money(b.remaining().abs());
                sb.append('\n').append(budgetLine);
                views.setTextViewText(R.id.widget_footer, budgetLine);
                views.setTextColor(R.id.widget_footer, b.overspent() ? redColor : mutedColor);
                views.setViewVisibility(R.id.widget_footer, View.VISIBLE);
              }
            } catch (Exception ignored) {}
          }
          body = sb.toString();
        }
      } catch (Exception e) { body = "暂时无法读取账单"; }
    }
    views.setTextViewText(R.id.widget_body, body);
    Intent open = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    open.setAction("cn.localledger.app.WIDGET_" + type);
    if (!selectedBookId.isEmpty()) open.putExtra("widget_book_id", targetBookId);
    if (type == 3) {
      open.putExtra("widget_quick_entry", true);
      open.putExtra("widget_quick_entry_action", quickEntryAction);
    }
    PendingIntent action = PendingIntent.getActivity(context, type, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    views.setOnClickPendingIntent(android.R.id.background, action);
    views.setOnClickPendingIntent(R.id.widget_title, action);
    views.setOnClickPendingIntent(R.id.widget_metrics, action);
    views.setOnClickPendingIntent(R.id.widget_quick_pill, action);
    views.setOnClickPendingIntent(R.id.widget_body, action);
    views.setOnClickPendingIntent(R.id.widget_footer, action);
    manager.updateAppWidget(id, views);
  }
  static void showSettings(Activity activity) {
    if (activity == null || activity.isFinishing()) return;
    if (!WidgetDataConfig.isHideAmounts(activity)
        && activity.getSharedPreferences("widget_settings", Context.MODE_PRIVATE).getBoolean("hide_amounts", false)) {
      WidgetDataConfig.setHideAmounts(activity, true);
    }
    WidgetDataConfig.show(activity, () -> {
      activity.getSharedPreferences("widget_settings", Context.MODE_PRIVATE)
          .edit()
          .putBoolean("hide_amounts", WidgetDataConfig.isHideAmounts(activity))
          .apply();
      refreshAllAsync(activity);
    });
  }
}
