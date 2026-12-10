package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Dialog;
import android.appwidget.AppWidgetManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.io.File;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAppWidgetManager;
import org.robolectric.shadows.ShadowDialog;

/**
 * Phase 3 regression tests for ReportEngine currency/reimbursement/book filters,
 * ReportListActivity state restoration, CalendarActivity/LedgerCalendar book+currency
 * filtering and delete-cancel behavior, and LedgerWidgets/WidgetDataConfig fixes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class Phase3ReportsCalendarWidgetsTest {

  private Context appContext;

  @Before
  public void setUp() {
    appContext = RuntimeEnvironment.getApplication();
    resetState();
  }

  @After
  public void tearDown() {
    resetState();
  }

  private void deleteDb(String name) {
    appContext.deleteDatabase(name);
    File f = appContext.getDatabasePath(name);
    if (f != null) {
      for (String ext : new String[] {"", "-wal", "-shm", "-journal"}) {
        File sidecar = new File(f.getPath() + ext);
        if (sidecar.exists()) {
          sidecar.delete();
        }
      }
    }
  }

  private void resetState() {
    deleteDb("ledger.db");
    for (String pref :
        new String[] {
          "appearance",
          "book_prefs",
          "budget_rollover_prefs",
          "currency_settings",
          "report_settings",
          "reimbursement_settings",
          "widget_data_config",
          "widget_settings"
        }) {
      appContext.getSharedPreferences(pref, Context.MODE_PRIVATE).edit().clear().commit();
    }
  }

  private static void collectTexts(View v, List<String> out) {
    if (v == null) return;
    if (v instanceof TextView) {
      CharSequence t = ((TextView) v).getText();
      if (t != null && t.length() > 0) out.add(t.toString());
    }
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        collectTexts(g.getChildAt(i), out);
      }
    }
  }

  private static TextView findTextView(View v, String exact) {
    if (v instanceof TextView && exact.equals(((TextView) v).getText().toString())) {
      return (TextView) v;
    }
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        TextView found = findTextView(g.getChildAt(i), exact);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static boolean containsDescPrefix(View v, String prefix) {
    if (v == null) return false;
    CharSequence desc = v.getContentDescription();
    if (desc != null && desc.toString().contains(prefix)) return true;
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        if (containsDescPrefix(g.getChildAt(i), prefix)) return true;
      }
    }
    return false;
  }

  private static void clickTextOrParent(View root, String text) {
    TextView tv = findTextView(root, text);
    assertNotNull("Expected view with text: " + text, tv);
    View target = tv;
    while (target != null && !target.hasOnClickListeners() && target.getParent() instanceof View) {
      target = (View) target.getParent();
    }
    assertNotNull(target);
    assertTrue("Not clickable: " + text, target.performClick());
  }

  private static long todayNoonMillis() {
    Calendar c = Calendar.getInstance();
    c.set(Calendar.HOUR_OF_DAY, 12);
    c.set(Calendar.MINUTE, 0);
    c.set(Calendar.SECOND, 0);
    c.set(Calendar.MILLISECOND, 0);
    return c.getTimeInMillis();
  }

  @Test
  public void reportCurrencyReimbOffsetAndBook() throws Exception {
    long now = todayNoonMillis();
    long[] monthRange = ReportEngine.periodRange(ReportEngine.PERIOD_MONTH, now);

    String travelBookId;
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      // 1 USD = 5.00 CNY => switching base to USD gives CNY rate 0.200000
      CurrencyStore.saveCurrency(db, "USD", "美元", "$", new BigDecimal("5.0000"), true);
      CurrencyStore.switchBaseCurrency(appContext, db, "USD");

      BookStore.Book travel =
          BookStore.create(db, "旅行账本", BookStore.TEMPLATE_TRAVEL, 0, "CNY", "");
      travelBookId = travel.id;

      // Legacy empty-currency CNY bill (100.00 CNY => 20.00 USD)
      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "p3-legacy-cny")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "100.00")
              .put("category", "meals")
              .put("merchant_name", "老面馆")
              .put("transactionTime", now)
              .put("isDuplicate", false));

      // USD reimbursed expense (100.00 USD, reimbursed 60.00 USD => 40.00 USD when offset)
      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "p3-reimb-usd")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "100.00")
              .put("currency", "USD")
              .put("category", "shopping")
              .put("merchant_name", "机场免税")
              .put("reimburseStatus", "done")
              .put("reimburseAmount", "60.00")
              .put("transactionTime", now + 1000L)
              .put("isDuplicate", false));

      // Over-reimbursed expense clamps at 0.00 under MODE_OFFSET_EXPENSE
      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "p3-over-reimb")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "20.00")
              .put("currency", "USD")
              .put("category", "transportation")
              .put("merchant_name", "打车")
              .put("reimburseStatus", "done")
              .put("reimburseAmount", "25.00")
              .put("transactionTime", now + 2000L)
              .put("isDuplicate", false));

      // Bill in travelBookId must be isolated from default_book reports
      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "p3-travel-only")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "77.00")
              .put("currency", "USD")
              .put("bookId", travelBookId)
              .put("category", "travel")
              .put("merchant_name", "旅店")
              .put("transactionTime", now + 3000L)
              .put("isDuplicate", false));
    }

    // Default mode keeps original expense (20 + 100 + 20 = 140.00 USD in default_book)
    ReportEngine.ReportResult keepRes =
        ReportEngine.generate(
            appContext,
            ReportEngine.DIM_CATEGORY,
            ReportEngine.PERIOD_MONTH,
            ReportEngine.MODE_EXPENSE,
            monthRange[0],
            monthRange[1]);
    assertEquals(0, new BigDecimal("140.00").compareTo(keepRes.totalExpense));
    assertEquals(3, keepRes.totalCount);

    // Offset mode subtracts reimburseAmount (20 + 40 + 0 = 60.00 USD in default_book)
    appContext
        .getSharedPreferences(ReimbursementSettings.PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString(ReimbursementSettings.KEY_COUNT_IN_STATS_MODE, ReimbursementSettings.MODE_OFFSET_EXPENSE)
        .commit();

    ReportEngine.ReportResult offsetRes =
        ReportEngine.generate(
            appContext,
            ReportEngine.DIM_CATEGORY,
            ReportEngine.PERIOD_MONTH,
            ReportEngine.MODE_EXPENSE,
            monthRange[0],
            monthRange[1]);
    assertEquals(0, new BigDecimal("60.00").compareTo(offsetRes.totalExpense));
    assertEquals(3, offsetRes.totalCount);

    // Explicit bookId overload returns only travelBookId's 77.00
    ReportEngine.ReportResult travelRes =
        ReportEngine.generate(
            appContext,
            ReportEngine.DIM_CATEGORY,
            ReportEngine.PERIOD_MONTH,
            ReportEngine.MODE_EXPENSE,
            monthRange[0],
            monthRange[1],
            travelBookId);
    assertEquals(0, new BigDecimal("77.00").compareTo(travelRes.totalExpense));
    assertEquals(1, travelRes.totalCount);
  }

  @Test
  public void reportListSavesAndRestoresState() {
    ActivityController<ReportListActivity> first =
        Robolectric.buildActivity(ReportListActivity.class).setup();
    ReportListActivity activity = first.get();
    Bundle savedState = new Bundle();
    SettingsUi ui;
    try {
      ui = SettingsUi.create(activity);
      View root = activity.findViewById(android.R.id.content);
      clickTextOrParent(root, "收入");
      clickTextOrParent(root, "年");
      clickTextOrParent(root, "商家");
      clickTextOrParent(root, "日收支差");
      assertNotNull(findTextView(root, "当前周期暂无每日收支记录"));
      first.saveInstanceState(savedState);
    } finally {
      activity.finish();
    }

    ActivityController<ReportListActivity> recreated =
        Robolectric.buildActivity(ReportListActivity.class).create(savedState).start().resume();
    ReportListActivity restoredActivity = recreated.get();
    try {
      View restoredRoot = restoredActivity.findViewById(android.R.id.content);
      assertNotNull(
          "Daily balance empty state proves activeTab=TAB_DAILY_BALANCE restored",
          findTextView(restoredRoot, "当前周期暂无每日收支记录"));
      assertEquals(ui.accent, findTextView(restoredRoot, "收入").getCurrentTextColor());
      assertEquals(ui.accent, findTextView(restoredRoot, "年").getCurrentTextColor());
      assertEquals(ui.accent, findTextView(restoredRoot, "商家").getCurrentTextColor());
      assertEquals(ui.accent, findTextView(restoredRoot, "日收支差").getCurrentTextColor());
    } finally {
      restoredActivity.finish();
    }
  }

  @Test
  public void calendarBookCurrencyAndSwipeCancel() throws Exception {
    long now = todayNoonMillis();
    Calendar today = Calendar.getInstance();
    int dayOfMonth = today.get(Calendar.DAY_OF_MONTH);

    AppWidgetManager awm = AppWidgetManager.getInstance(appContext);
    ShadowAppWidgetManager shadowAwm = Shadows.shadowOf(awm);
    int recentWidgetId = shadowAwm.createWidget(LedgerWidgets.Recent.class, R.layout.ledger_widget);

    String travelBookId;
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      CurrencyStore.saveCurrency(db, "USD", "美元", "$", new BigDecimal("5.0000"), true);
      CurrencyStore.switchBaseCurrency(appContext, db, "USD");

      BookStore.Book travel =
          BookStore.create(db, "旅行账本", BookStore.TEMPLATE_TRAVEL, 0, "CNY", "");
      travelBookId = travel.id;

      // Setup accounts for transfer bill search check
      ContentValues acc1 = new ContentValues();
      acc1.put("id", "p3-acc-1");
      acc1.put("name", "日常现金");
      acc1.put("account_group", "现金");
      acc1.put("bank", "");
      acc1.put("icon", "");
      acc1.put("balance", "200.00");
      acc1.put("sort_order", 1);
      db.insertOrThrow("asset_accounts", null, acc1);
      ContentValues acc2 = new ContentValues();
      acc2.put("id", "p3-acc-2");
      acc2.put("name", "招商储蓄");
      acc2.put("account_group", "储蓄卡");
      acc2.put("bank", "");
      acc2.put("icon", "");
      acc2.put("balance", "0.00");
      acc2.put("sort_order", 2);
      db.insertOrThrow("asset_accounts", null, acc2);
      AccountProfiles.ensure(db);
      db.insertOrThrow("account_profiles", null, AccountProfiles.values("p3-acc-1", "normal", "", "CNY"));
      db.insertOrThrow("account_profiles", null, AccountProfiles.values("p3-acc-2", "normal", "", "CNY"));

      // Empty-currency CNY expense 100.00 => 20.00 USD
      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "p3-cal-cny")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "100.00")
              .put("category", "meals")
              .put("merchant_name", "午饭")
              .put("transactionTime", now)
              .put("isDuplicate", false));

      // USD expense 30.00 => 30.00 USD
      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "p3-cal-usd")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "30.00")
              .put("currency", "USD")
              .put("category", "shopping")
              .put("merchant_name", "书店")
              .put("transactionTime", now + 1000L)
              .put("isDuplicate", false));

      // Travel book bill must be ignored while active book is default_book
      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "p3-cal-other-book")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "999.00")
              .put("currency", "USD")
              .put("bookId", travelBookId)
              .put("category", "travel")
              .put("merchant_name", "机票")
              .put("transactionTime", now + 2000L)
              .put("isDuplicate", false));

      // Transfer bill in default_book for preloaded account-name search check
      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "p3-cal-transfer")
              .put("type", "manual_bill")
              .put("transactionType", "transfer")
              .put("transferKind", "account_transfer")
              .put("accountPostingVersion", 2)
              .put("fromAccountId", "p3-acc-1")
              .put("toAccountId", "p3-acc-2")
              .put("amount", "10.00")
              .put("currency", "CNY")
              .put("category", "transfer")
              .put("transactionTime", now + 3000L)
              .put("isDuplicate", false));
    }

    // 1. LedgerCalendar filters active book and converts legacy CNY to USD (20 + 30 = 50.00)
    Activity host = Robolectric.buildActivity(Activity.class).setup().get();
    try {
      Calendar monthStart = Calendar.getInstance();
      monthStart.set(Calendar.DAY_OF_MONTH, 1);
      View calView =
          LedgerCalendar.create(
              host,
              monthStart,
              null,
              day -> {},
              m -> {},
              0xFF191C20,
              0xFF42474E,
              0xFF35618E,
              0xFFF2F3F9,
              false);
      assertTrue(
          containsDescPrefix(calView, dayOfMonth + "日，收入0.00元，支出50.00元"));
    } finally {
      host.finish();
    }

    // 2. CalendarActivity summarizes 50.00, cancel delete does not reopen detail, confirm refreshes widgets
    LedgerWidgets.refreshAll(appContext);
    CalendarActivity calAct = Robolectric.buildActivity(CalendarActivity.class).setup().get();
    try {
      View root = calAct.findViewById(android.R.id.content);
      assertNotNull(findTextView(root, "月收入 ¥0.00  ·  月支出 ¥50.00  ·  结余 ¥-50.00"));

      // Open detail sheet -> Delete -> Cancel: must close without re-opening BottomSheetDialog
      clickTextOrParent(root, "午饭");
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      Dialog detailDlg = ShadowDialog.getLatestDialog();
      assertTrue(detailDlg instanceof BottomSheetDialog);
      clickTextOrParent(detailDlg.findViewById(android.R.id.content), "删除");
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      Dialog confirmDlg = ShadowDialog.getLatestDialog();
      assertTrue(confirmDlg instanceof AlertDialog);
      ((AlertDialog) confirmDlg).getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      Dialog afterCancel = ShadowDialog.getLatestDialog();
      assertTrue(
          "Canceling delete confirmation must not reopen detail sheet",
          afterCancel == null || !afterCancel.isShowing());

      // Re-open -> Delete -> Confirm: updates calendar totals and refreshes widgets
      clickTextOrParent(root, "午饭");
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      Dialog detailDlg2 = ShadowDialog.getLatestDialog();
      assertTrue(detailDlg2 instanceof BottomSheetDialog);
      clickTextOrParent(detailDlg2.findViewById(android.R.id.content), "删除");
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      AlertDialog confirmDlg2 = (AlertDialog) ShadowDialog.getLatestDialog();
      confirmDlg2.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      assertNotNull(findTextView(root, "月收入 ¥0.00  ·  月支出 ¥30.00  ·  结余 ¥-30.00"));
      List<String> recentTexts = new ArrayList<>();
      collectTexts(shadowAwm.getViewFor(recentWidgetId), recentTexts);
      for (String line : recentTexts) {
        assertFalse("Deleted bill should be removed from refreshed widget", line.contains("午饭"));
      }
    } finally {
      calAct.finish();
    }

    // 3. CalendarActivity billSearch matches preloaded transfer account names without per-row Ledger open
    CalendarActivity searchAct =
        Robolectric.buildActivity(
                CalendarActivity.class,
                new Intent(appContext, CalendarActivity.class).putExtra("billSearch", "招商储蓄"))
            .setup()
            .get();
    try {
      View sRoot = searchAct.findViewById(android.R.id.content);
      assertNotNull(findTextView(sRoot, "↔¥10.00"));
    } finally {
      searchAct.finish();
    }
  }

  @Test
  public void widgetsRolloverHiddenFilterAndBadJson() throws Exception {
    YearMonth nowYm = YearMonth.now();
    long now = todayNoonMillis();

    BudgetRollover.setAutoRolloverEnabled(appContext, true);

    // Visible budget in previous month should roll over to current month when Month widget updates
    BudgetStore.Spec prevSpec = new BudgetStore.Spec();
    prevSpec.month = nowYm.minusMonths(1).toString();
    prevSpec.name = "餐饮月预算";
    prevSpec.kind = BudgetStore.KIND_EXPENSES;
    prevSpec.periodType = BudgetStore.PERIOD_MONTH;
    prevSpec.category = "meals";
    prevSpec.amount = "800.00";
    prevSpec.showHome = false;
    prevSpec.hidden = false;
    BudgetStore.create(appContext, prevSpec);

    // Hidden budget in current month (distinct category/key) must NEVER leak into Month widget
    BudgetStore.Spec hiddenSpec = new BudgetStore.Spec();
    hiddenSpec.month = nowYm.toString();
    hiddenSpec.name = "隐藏秘密预算";
    hiddenSpec.kind = BudgetStore.KIND_EXPENSES;
    hiddenSpec.periodType = BudgetStore.PERIOD_MONTH;
    hiddenSpec.category = "shopping";
    hiddenSpec.amount = "500.00";
    hiddenSpec.showHome = false;
    hiddenSpec.hidden = true;
    BudgetStore.create(appContext, hiddenSpec);

    try (Ledger ledger = new Ledger(appContext)) {
      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "p3-wid-valid")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "25.00")
              .put("category", "meals")
              .put("merchant_name", "有效咖啡")
              .put("transactionTime", now)
              .put("isDuplicate", false));
    }

    AppWidgetManager awm = AppWidgetManager.getInstance(appContext);
    ShadowAppWidgetManager shadowAwm = Shadows.shadowOf(awm);
    int monthId = shadowAwm.createWidget(LedgerWidgets.Month.class, R.layout.ledger_widget);
    int recentId = shadowAwm.createWidget(LedgerWidgets.Recent.class, R.layout.ledger_widget);

    LedgerWidgets.refreshAll(appContext);

    TextView monthFooter = shadowAwm.getViewFor(monthId).findViewById(R.id.widget_footer);
    assertEquals(View.VISIBLE, monthFooter.getVisibility());
    String footerText = monthFooter.getText().toString();
    assertTrue("Expected rolled-over visible budget in widget footer: " + footerText, footerText.contains("餐饮月预算"));
    assertFalse("Hidden budget must not appear in widget footer: " + footerText, footerText.contains("隐藏秘密预算"));

    // Malformed JSON row at newest timestamp must not break Recent widget
    try (Ledger ledger = new Ledger(appContext)) {
      ContentValues bad = new ContentValues();
      bad.put("id", "p3-wid-bad");
      bad.put("transaction_time", now + 5000L);
      bad.put("raw", "{broken_json");
      ledger.getWritableDatabase().insertOrThrow("bills", null, bad);
    }

    LedgerWidgets.refreshAll(appContext);

    TextView recentBody = shadowAwm.getViewFor(recentId).findViewById(R.id.widget_body);
    String recentText = recentBody.getText().toString();
    assertTrue("Valid bill must render despite newer malformed row: " + recentText, recentText.contains("有效咖啡"));
    assertFalse(recentText.contains("暂时无法读取账单"));
  }

  @Test
  public void widgetConfigImportSyncsLegacyHidePref() throws Exception {
    appContext
        .getSharedPreferences("widget_settings", Context.MODE_PRIVATE)
        .edit()
        .putBoolean("hide_amounts", true)
        .commit();

    WidgetDataConfig.importJson(appContext, new JSONObject().put("hideAmounts", false));
    assertFalse(WidgetDataConfig.isHideAmounts(appContext));
    assertFalse(
        appContext
            .getSharedPreferences("widget_settings", Context.MODE_PRIVATE)
            .getBoolean("hide_amounts", true));

    WidgetDataConfig.importJson(appContext, new JSONObject().put("hideAmounts", true));
    assertTrue(WidgetDataConfig.isHideAmounts(appContext));
    assertTrue(
        appContext
            .getSharedPreferences("widget_settings", Context.MODE_PRIVATE)
            .getBoolean("hide_amounts", false));
  }
}
