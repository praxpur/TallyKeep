package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;
import java.io.File;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

/**
 * Phase 2 regression tests covering ReportEngine dimension/Statistics fixes,
 * Recurring trash backup round-trip, recurring bookId & BootReceiver deadline,
 * BudgetEditScreen date clamping, BudgetRollover skipped-month/scope guards,
 * and BudgetStore orphan refund resilience.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class Phase2BudgetsReportsTest {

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

  private static final String RESTORED_DB = "p2_br_restored.db";
  private static final String LEGACY_RESTORE_DB = "p2_br_legacy.db";
  private static final String TAMPERED_RESTORE_DB = "p2_br_tampered.db";

  private void deleteDbWithSidecars(String dbName) {
    appContext.deleteDatabase(dbName);
    File dbFile = appContext.getDatabasePath(dbName);
    for (String suffix : new String[] {"", "-wal", "-shm", "-journal"}) {
      File f = new File(dbFile.getPath() + suffix);
      if (f.exists()) {
        f.delete();
      }
    }
  }

  private void resetState() {
    deleteDbWithSidecars("ledger.db");
    deleteDbWithSidecars(RESTORED_DB);
    deleteDbWithSidecars(LEGACY_RESTORE_DB);
    deleteDbWithSidecars(TAMPERED_RESTORE_DB);
    appContext.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("book_prefs", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("budget_rollover_prefs", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("currency_settings", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("report_settings", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("recurring_sort_prefs", Context.MODE_PRIVATE).edit().clear().commit();
    JobScheduler jobs = (JobScheduler) appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE);
    if (jobs != null) {
      jobs.cancelAll();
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

  private static boolean containsText(View v, String exact) {
    return findTextView(v, exact) != null;
  }

  private static void clickTextOrRow(View root, String text) {
    TextView tv = findTextView(root, text);
    assertNotNull("Expected view with text: " + text, tv);
    View target = tv;
    while (target != null && !target.hasOnClickListeners() && target.getParent() instanceof View) {
      target = (View) target.getParent();
    }
    assertNotNull(target);
    assertTrue("Target view not clickable for text: " + text, target.performClick());
  }

  @Test
  public void reportEngineResolvesMerchantNameMemberIdTagIdsParentHierarchyAndStatistics()
      throws Exception {
    long now = System.currentTimeMillis();
    long[] monthRange = ReportEngine.periodRange(ReportEngine.PERIOD_MONTH, now);

    String tagId;
    String memberId;
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      tagId = TagStore.save(db, null, TagStore.DEFAULT_GROUP, "差旅", TagStore.DEFAULT_COLOR);
      memberId = MemberStore.save(db, null, "配偶", "");

      String customParentId = CategoryStore.addCustomCategory(ledger, "出行美食", "expenses", "meals");
      CategoryManageActivity.ensure(db);
      db.execSQL(
          "UPDATE category_hierarchy SET parent_id=? WHERE category_id=?",
          new Object[] {customParentId, "meals"});

      JSONObject exp1 =
          new JSONObject()
              .put("billId", "p2-rep-exp1")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "45.00")
              .put("category", "meals")
              .put("merchant_name", "喜茶")
              .put("transactionTime", now)
              .put("isDuplicate", false);
      BillExtras.setTagIds(exp1, Arrays.asList(tagId));
      BillExtras.setMemberId(exp1, memberId);
      ledger.insertManualBill(exp1);

      JSONObject exp2 =
          new JSONObject()
              .put("billId", "p2-rep-exp2")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "55.00")
              .put("category", "snacks")
              .put("merchant_name", "瑞幸咖啡")
              .put("tags", new JSONArray().put("差旅"))
              .put("member", "配偶")
              .put("transactionTime", now + 1000L)
              .put("isDuplicate", false);
      ledger.insertManualBill(exp2);

      JSONObject inc1 =
          new JSONObject()
              .put("billId", "p2-rep-inc1")
              .put("type", "manual_bill")
              .put("transactionType", "income")
              .put("amount", "500.00")
              .put("category", "salary")
              .put("merchant_name", "科技公司")
              .put("transactionTime", now + 2000L)
              .put("isDuplicate", false);
      ledger.insertManualBill(inc1);
    }

    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase roDb = ledger.getReadableDatabase();

      // 1. DIM_MERCHANT reads merchant_name
      ReportEngine.ReportResult merchantRes =
          ReportEngine.generateFromDb(
              roDb,
              ReportEngine.DIM_MERCHANT,
              ReportEngine.PERIOD_MONTH,
              ReportEngine.MODE_EXPENSE,
              monthRange[0],
              monthRange[1],
              true,
              true);
      Map<String, BigDecimal> byMerchant = new LinkedHashMap<>();
      for (ReportEngine.BreakdownEntry e : merchantRes.entries) {
        byMerchant.put(e.label, e.amount);
      }
      assertEquals(0, new BigDecimal("45.00").compareTo(byMerchant.get("喜茶")));
      assertEquals(0, new BigDecimal("55.00").compareTo(byMerchant.get("瑞幸咖啡")));
      assertFalse(byMerchant.containsKey("未填写商家"));
      assertEquals(3, merchantRes.totalCount);
      assertEquals(2, merchantRes.toStatistics().count);

      // 2. DIM_MEMBER resolves BillExtras.KEY_MEMBER_ID and merges duplicate labels in toStatistics()
      ReportEngine.ReportResult memberRes =
          ReportEngine.generateFromDb(
              roDb,
              ReportEngine.DIM_MEMBER,
              ReportEngine.PERIOD_MONTH,
              ReportEngine.MODE_EXPENSE,
              monthRange[0],
              monthRange[1],
              true,
              true);
      assertEquals(2, memberRes.entries.size());
      Statistics memberStats = memberRes.toStatistics();
      assertEquals(0, new BigDecimal("100.00").compareTo(memberStats.categories.get("配偶")));
      assertEquals(2, memberStats.count);

      // 3. DIM_TAG resolves TagStore UUIDs and merges duplicate tag labels in toStatistics()
      ReportEngine.ReportResult tagRes =
          ReportEngine.generateFromDb(
              roDb,
              ReportEngine.DIM_TAG,
              ReportEngine.PERIOD_MONTH,
              ReportEngine.MODE_EXPENSE,
              monthRange[0],
              monthRange[1],
              true,
              true);
      assertEquals(2, tagRes.entries.size());
      Statistics tagStats = tagRes.toStatistics();
      assertEquals(0, new BigDecimal("100.00").compareTo(tagStats.categories.get("差旅")));
      assertEquals(2, tagStats.count);

      // 4. DIM_PARENT_CATEGORY preloads hierarchy on read-only DB + falls back to builtin groups
      ReportEngine.ReportResult parentRes =
          ReportEngine.generateFromDb(
              roDb,
              ReportEngine.DIM_PARENT_CATEGORY,
              ReportEngine.PERIOD_MONTH,
              ReportEngine.MODE_EXPENSE,
              monthRange[0],
              monthRange[1],
              true,
              true);
      Map<String, BigDecimal> byParent = new LinkedHashMap<>();
      for (ReportEngine.BreakdownEntry e : parentRes.entries) {
        byParent.put(e.label, e.amount);
      }
      assertEquals(0, new BigDecimal("45.00").compareTo(byParent.get("出行美食")));
      assertEquals(0, new BigDecimal("55.00").compareTo(byParent.get("饮食饮品")));

      // 5. MODE_INCOME & MODE_BALANCE active direction counts
      ReportEngine.ReportResult incRes =
          ReportEngine.generateFromDb(
              roDb,
              ReportEngine.DIM_CATEGORY,
              ReportEngine.PERIOD_MONTH,
              ReportEngine.MODE_INCOME,
              monthRange[0],
              monthRange[1],
              true,
              true);
      assertEquals(1, incRes.toStatistics().count);

      ReportEngine.ReportResult balRes =
          ReportEngine.generateFromDb(
              roDb,
              ReportEngine.DIM_CATEGORY,
              ReportEngine.PERIOD_MONTH,
              ReportEngine.MODE_BALANCE,
              monthRange[0],
              monthRange[1],
              true,
              true);
      assertEquals(3, balRes.toStatistics().count);
    }
  }

  @Test
  public void recurringTrashAndPermanentDeleteSurviveBackupExportImportRoundTrip()
      throws Exception {
    long anchor = LocalDate.of(2026, 11, 1).atTime(9, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli();
    String taskTrash =
        RecurringStore.create(
            appContext,
            "宽带费",
            "99.00",
            "expenses",
            "billsPayment",
            "",
            "trashed task",
            "month",
            1,
            anchor,
            "Asia/Shanghai",
            0,
            0L);
    String taskPurge =
        RecurringStore.create(
            appContext,
            "旧会员",
            "15.00",
            "expenses",
            "entertainment",
            "",
            "purged task",
            "month",
            1,
            anchor,
            "Asia/Shanghai",
            0,
            0L);

    String trashBillId;
    String purgeBillId;
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      trashBillId = RecurringStore.execute(appContext, RecurringStore.read(db, taskTrash), true);
      purgeBillId = RecurringStore.execute(appContext, RecurringStore.read(db, taskPurge), true);
    }

    RecurringEnhancements.moveToTrash(appContext, taskTrash);
    RecurringEnhancements.moveToTrash(appContext, taskPurge);
    RecurringEnhancements.deletePermanently(appContext, taskPurge);

    JSONObject exported;
    try (Ledger ledger = new Ledger(appContext)) {
      exported = ledger.exportData();
    }
    assertTrue(exported.has("recurring_trash"));
    assertEquals(1, exported.getJSONArray("recurring_trash").length());

    // Round-trip into a brand-new database with trashed task preserved
    deleteDbWithSidecars(RESTORED_DB);
    try (Ledger restored = new Ledger(appContext, RESTORED_DB)) {
      int[] counts = restored.importData(exported);
      assertEquals(2, counts[0]);
      SQLiteDatabase db = restored.getWritableDatabase();
      List<RecurringEnhancements.TrashItem> trash = RecurringEnhancements.listTrash(db);
      assertEquals(1, trash.size());
      assertEquals(taskTrash, trash.get(0).id);

      RecurringEnhancements.restoreFromTrash(db, taskTrash);
      assertEquals(0, RecurringEnhancements.listTrash(db).size());
      assertEquals("宽带费", RecurringStore.read(db, taskTrash).name);

      // Historical bill from purged task remains intact without recurringTaskId
      try (android.database.Cursor c =
          db.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {purgeBillId})) {
        assertTrue(c.moveToFirst());
        JSONObject bill = new JSONObject(c.getString(0));
        assertFalse(bill.has("recurringTaskId"));
        assertFalse(bill.has("recurringPeriod"));
      }
      try (android.database.Cursor c =
          db.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {trashBillId})) {
        assertTrue(c.moveToFirst());
        JSONObject bill = new JSONObject(c.getString(0));
        assertEquals(taskTrash, bill.getString("recurringTaskId"));
      }
    }

    // Backward-compatible import of a backup omitting recurring_trash still succeeds via UUID proof
    JSONObject legacyExport = new JSONObject(exported.toString());
    legacyExport.remove("recurring_trash");
    deleteDbWithSidecars(LEGACY_RESTORE_DB);
    try (Ledger legacyRestore = new Ledger(appContext, LEGACY_RESTORE_DB)) {
      int[] counts = legacyRestore.importData(legacyExport);
      assertEquals(2, counts[0]);
    }

    // Tampered bill with mismatched deterministic UUID must still be rejected
    JSONObject tampered = new JSONObject(legacyExport.toString());
    JSONArray billsArr = tampered.getJSONArray("bills");
    for (int i = 0; i < billsArr.length(); i++) {
      JSONObject b = billsArr.getJSONObject(i);
      if (trashBillId.equals(b.getString("billId"))) {
        b.put("recurringPeriod", 99);
      }
    }
    deleteDbWithSidecars(TAMPERED_RESTORE_DB);
    try (Ledger badRestore = new Ledger(appContext, TAMPERED_RESTORE_DB)) {
      badRestore.importData(tampered);
      fail("Tampered recurringPeriod should fail validateBillLinks");
    } catch (JSONException expected) {
      assertTrue(expected.getMessage().contains("期次"));
    }
  }

  @Test
  public void recurringWritesBookIdToBillsAndBootReceiverSetsOverrideDeadline() throws Exception {
    String customBookId;
    try (Ledger ledger = new Ledger(appContext)) {
      BookStore.Book custom =
          BookStore.create(ledger.getWritableDatabase(), "旅行账本", BookStore.TEMPLATE_TRAVEL, 0, "CNY", "");
      customBookId = custom.id;
    }
    BookStore.setActiveBookId(appContext, customBookId);

    long anchor = LocalDate.of(2026, 11, 1).atTime(8, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli();
    String taskId =
        RecurringStore.create(
            appContext,
            "酒店订阅",
            "320.00",
            "expenses",
            "travel",
            "",
            "",
            "month",
            1,
            anchor,
            "Asia/Shanghai",
            0,
            0L);

    String firstBillId;
    String secondBillId;
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      RecurringStore.Task task = RecurringStore.read(db, taskId);
      assertEquals(customBookId, task.bookId);
      firstBillId = RecurringStore.execute(appContext, task, true);

      // Switching active book later keeps the task pinned to the book where it was created
      BookStore.setActiveBookId(appContext, BookStore.DEFAULT_BOOK_ID);
      secondBillId = RecurringStore.execute(appContext, RecurringStore.read(db, taskId), true);

      for (String bid : new String[] {firstBillId, secondBillId}) {
        try (android.database.Cursor c =
            db.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {bid})) {
          assertTrue(c.moveToFirst());
          JSONObject bill = new JSONObject(c.getString(0));
          assertEquals(customBookId, bill.optString("bookId"));
        }
      }
    }

    // BootReceiver schedules JobInfo with bounded overrideDeadline
    new RecurringRunner().onReceive(appContext, new Intent(Intent.ACTION_BOOT_COMPLETED));
    JobScheduler jobs = (JobScheduler) appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE);
    assertNotNull(jobs);
    List<JobInfo> pending = jobs.getAllPendingJobs();
    JobInfo found = null;
    for (JobInfo ji : pending) {
      if (ji.getId() == 4551) {
        found = ji;
        break;
      }
    }
    assertNotNull("Expected job 4551 to be scheduled after BOOT_COMPLETED", found);
    assertTrue("Expected non-zero overrideDeadline", found.getMaxExecutionDelayMillis() > 0L);
  }

  @Test
  public void budgetEditScreenClampsWhenEndDatePickedBeforeStartDate() throws Exception {
    String month = YearMonth.now().toString();
    BudgetStore.Spec spec = new BudgetStore.Spec();
    spec.month = month;
    spec.name = "自定义出差预算";
    spec.kind = BudgetStore.KIND_EXPENSES;
    spec.periodType = BudgetStore.PERIOD_CUSTOM;
    spec.startDate = "2026-11-10";
    spec.endDate = "2026-11-20";
    spec.amount = "1500.00";
    String budgetId = BudgetStore.create(appContext, spec);

    BudgetsActivity activity =
        Robolectric.buildActivity(
                BudgetsActivity.class,
                new Intent(appContext, BudgetsActivity.class).putExtra("budget_id", budgetId))
            .setup()
            .get();
    try {
      View root = activity.findViewById(android.R.id.content);
      clickTextOrRow(root, "编辑");
      assertTrue(containsText(root, "结束日期"));

      clickTextOrRow(root, "结束日期");
      Dialog latest = ShadowDialog.getLatestDialog();
      assertTrue(latest instanceof DatePickerDialog);
      DatePickerDialog picker = (DatePickerDialog) latest;
      // Pick Nov 5, 2026 — before current startDate 2026-11-10
      picker.updateDate(2026, 10, 5);
      Button pos = picker.getButton(DialogInterface.BUTTON_POSITIVE);
      if (pos != null) {
        pos.performClick();
      } else {
        picker.onClick(picker, DialogInterface.BUTTON_POSITIVE);
      }
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      // UI refreshes safely without crashing and adjusts range to valid 2026-11-05 .. 2026-11-05
      assertTrue(containsText(root, "2026-11-05"));
      clickTextOrRow(root, "保存");

      try (Ledger ledger = new Ledger(appContext)) {
        BudgetStore.Budget updated = BudgetStore.read(ledger.getWritableDatabase(), budgetId);
        assertEquals("2026-11-05", updated.startDate);
        assertEquals("2026-11-05", updated.endDate);
      }
    } finally {
      activity.finish();
    }
  }

  @Test
  public void budgetRolloverIgnoresPastFutureMonthsAndRecoversSkippedMonths() throws Exception {
    YearMonth nowYm = YearMonth.now();
    YearMonth twoMonthsAgo = nowYm.minusMonths(2);
    YearMonth pastMonth = nowYm.minusMonths(1);
    YearMonth futureMonth = nowYm.plusMonths(1);

    BudgetRollover.setAutoRolloverEnabled(appContext, true);
    BudgetRollover.setCarryUnusedBalance(appContext, true);

    BudgetStore.Spec spec = new BudgetStore.Spec();
    spec.month = twoMonthsAgo.toString();
    spec.name = "餐饮月度预算";
    spec.kind = BudgetStore.KIND_EXPENSES;
    spec.periodType = BudgetStore.PERIOD_MONTH;
    spec.category = "meals";
    spec.amount = "1000.00";
    BudgetStore.create(appContext, spec);

    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();

      // Past and future months must not trigger rollover
      assertEquals(0, BudgetRollover.applyIfNeeded(appContext, db, pastMonth.toString()));
      assertEquals(0, BudgetRollover.applyIfNeeded(appContext, db, futureMonth.toString()));
      assertEquals("", BudgetRollover.getLastRolledMonth(appContext));
      assertTrue(BudgetStore.list(db, pastMonth.toString()).isEmpty());
      assertTrue(BudgetStore.list(db, futureMonth.toString()).isEmpty());

      // Opening BudgetsActivity on futureMonth must also leave futureMonth untouched
      BudgetsActivity futureActivity =
          Robolectric.buildActivity(
                  BudgetsActivity.class,
                  new Intent(appContext, BudgetsActivity.class).putExtra("month", futureMonth.toString()))
              .setup()
              .get();
      futureActivity.finish();
      assertTrue(BudgetStore.list(db, futureMonth.toString()).isEmpty());

      // Current month skips pastMonth (empty) and rolls over from twoMonthsAgo
      int created = BudgetRollover.applyIfNeeded(appContext, db, nowYm.toString());
      assertEquals(1, created);
      assertEquals(nowYm.toString(), BudgetRollover.getLastRolledMonth(appContext));

      List<BudgetStore.Budget> currentBudgets = BudgetStore.list(db, nowYm.toString());
      assertEquals(1, currentBudgets.size());
      assertEquals("餐饮月度预算", currentBudgets.get(0).name);
      assertEquals(0, new BigDecimal("1000.00").compareTo(currentBudgets.get(0).carried));

      // Second invocation for current month is idempotent
      assertEquals(0, BudgetRollover.applyIfNeeded(appContext, db, nowYm.toString()));
    }
  }

  @Test
  public void budgetStoreReadSkipsOrphanRefundInsteadOfThrowing() throws Exception {
    String month = YearMonth.now().toString();
    long now = System.currentTimeMillis();

    BudgetStore.Spec spec = new BudgetStore.Spec();
    spec.month = month;
    spec.name = "餐饮预算";
    spec.kind = BudgetStore.KIND_EXPENSES;
    spec.category = "meals";
    spec.amount = "500.00";
    String budgetId = BudgetStore.create(appContext, spec);

    try (Ledger ledger = new Ledger(appContext)) {
      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "p2-valid-meal")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "120.00")
              .put("category", "meals")
              .put("transactionTime", now)
              .put("isDuplicate", false));

      // Insert an orphaned refund directly into bills (missing parent bill)
      JSONObject orphanRefund =
          new JSONObject()
              .put("billId", "p2-orphan-refund")
              .put("type", "manual_bill")
              .put("transactionType", "income")
              .put("refundOf", "missing-parent-id")
              .put("amount", "30.00")
              .put("category", "meals")
              .put("transactionTime", now + 1000L)
              .put("isDuplicate", false);
      ContentValues cv = new ContentValues();
      cv.put("id", "p2-orphan-refund");
      cv.put("transaction_time", now + 1000L);
      cv.put("raw", orphanRefund.toString());
      ledger.getWritableDatabase().insertOrThrow("bills", null, cv);

      SQLiteDatabase db = ledger.getWritableDatabase();
      BudgetStore.Budget read = BudgetStore.read(db, budgetId);
      assertEquals(0, new BigDecimal("120.00").compareTo(read.actual()));
      assertEquals(1, BudgetStore.listMatchingBills(db, read).size());
    }
  }
}
