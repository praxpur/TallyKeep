package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.database.sqlite.SQLiteDatabase;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import java.io.File;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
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

/** Phase 3 tests for asset trend reconstruction, group order, policy flags, and loan guards. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class Phase3AccountsTrendTest {
  private Context context;

  @Before
  public void setUp() {
    context = RuntimeEnvironment.getApplication();
    ShadowDialog.reset();
    context.getSharedPreferences("account_group_order", Context.MODE_PRIVATE).edit().clear().commit();
    context.getSharedPreferences("currency_settings", Context.MODE_PRIVATE).edit().clear().commit();
    deleteDb("ledger.db");
    deleteDb("p3.db");
  }

  @After
  public void tearDown() {
    ShadowDialog.reset();
    deleteDb("ledger.db");
    deleteDb("p3.db");
  }

  private void deleteDb(String name) {
    File f = context.getDatabasePath(name);
    context.deleteDatabase(name);
    if (f != null) {
      new File(f.getPath() + "-wal").delete();
      new File(f.getPath() + "-shm").delete();
      new File(f.getPath() + "-journal").delete();
    }
  }

  private void insertAccount(
      SQLiteDatabase db,
      String id,
      String name,
      String group,
      String type,
      String balance,
      int sortOrder) {
    AccountOverviewController.initTables(db);
    AccountProfiles.ensure(db);
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      ContentValues v = new ContentValues();
      v.put("id", id);
      v.put("name", name);
      v.put("account_group", group);
      v.put("bank", "");
      v.put("icon", "");
      v.put("balance", balance);
      v.put("sort_order", sortOrder);
      db.insertOrThrow("asset_accounts", null, v);
      AccountProfiles.save(db, AccountProfiles.values(id, type, "", "CNY"));
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  private static <T extends View> List<T> findAll(View root, Class<T> type) {
    List<T> out = new ArrayList<>();
    if (root == null) return out;
    if (type.isInstance(root)) out.add(type.cast(root));
    if (root instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) root;
      for (int i = 0; i < g.getChildCount(); i++) {
        out.addAll(findAll(g.getChildAt(i), type));
      }
    }
    return out;
  }

  private static TextView findText(View root, String text) {
    for (TextView tv : findAll(root, TextView.class)) {
      if (text.equals(tv.getText().toString())) return tv;
    }
    return null;
  }

  @Test
  public void chartTrendExcludesFutureReserveAndWalksAll() throws Exception {
    Calendar startOfMonth = Calendar.getInstance();
    startOfMonth.set(Calendar.DAY_OF_MONTH, 1);
    startOfMonth.set(Calendar.HOUR_OF_DAY, 0);
    startOfMonth.set(Calendar.MINUTE, 0);
    startOfMonth.set(Calendar.SECOND, 0);
    startOfMonth.set(Calendar.MILLISECOND, 0);
    long now = System.currentTimeMillis();
    long curTime = Math.max(startOfMonth.getTimeInMillis() + 10L, now - 60_000L);
    long prevMonthTime = startOfMonth.getTimeInMillis() - 3_600_000L;

    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      insertAccount(db, "acc_bank", "主储蓄卡", "储蓄卡", "normal", "1000.00", 0);
      insertAccount(db, "acc_card", "信用卡", "信用账户", "credit", "-100.00", 1);

      // Installment plan on acc_card: period 1 posted in prior month or curTime? Post in curTime (-100),
      // and leave period 2 pending (200.00 principal, includePrincipal=true => reserved=200.00).
      CreditInstallmentStore.ensure(db);
      long due1 = curTime;
      long due2 = now + 30L * 86_400_000L;
      JSONObject def = new JSONObject()
          .put("name", "测试分期")
          .put("kind", "consume")
          .put("total", "300.00")
          .put("fee", "0.00")
          .put("count", 2)
          .put("already", 0)
          .put("firstTime", due1)
          .put("zone", ZoneId.systemDefault().getId())
          .put("feeMode", "monthly")
          .put("remainder", "first")
          .put("includePrincipal", true)
          .put("includeFee", false)
          .put("category", "other")
          .put("feeCategory", "other")
          .put("remarks", "")
          .put("sourceBucket", "")
          .put("sourceBillId", "");
      ContentValues planCv = new ContentValues();
      planCv.put("id", "plan_1");
      planCv.put("account_id", "acc_card");
      planCv.put("definition", def.toString());
      planCv.put("paused", 0);
      planCv.put("automatic", 0);
      planCv.put("ended", 0);
      planCv.put("revision", 1);
      planCv.put("created_at", curTime);
      planCv.put("last_error", "");
      db.insertOrThrow("credit_installment_plans", null, planCv);

      ContentValues p1 = new ContentValues();
      p1.put("plan_id", "plan_1");
      p1.put("period_index", 1);
      p1.put("due_at", due1);
      p1.put("principal", "100.00");
      p1.put("fee", "0.00");
      p1.put("status", "posted");
      p1.put("principal_bill_id", "b-inst-1");
      p1.put("fee_bill_id", "");
      p1.put("posted_at", curTime);
      db.insertOrThrow("credit_installment_periods", null, p1);

      ContentValues p2 = new ContentValues();
      p2.put("plan_id", "plan_1");
      p2.put("period_index", 2);
      p2.put("due_at", due2);
      p2.put("principal", "200.00");
      p2.put("fee", "0.00");
      p2.put("status", "pending");
      p2.put("principal_bill_id", "");
      p2.put("fee_bill_id", "");
      p2.put("posted_at", 0L);
      db.insertOrThrow("credit_installment_periods", null, p2);

      // Bill corresponding to Period 1 (-100.00 on acc_card inside current month)
      JSONObject instBill = new JSONObject()
          .put("billId", "b-inst-1")
          .put("transactionType", "expenses")
          .put("amount", "100.00")
          .put("transactionTime", curTime)
          .put("category", "other")
          .put("accountId", "acc_card")
          .put("accountPostingVersion", 1)
          .put("currency", "CNY")
          .put("isDuplicate", false);
      ContentValues billRow = new ContentValues();
      billRow.put("id", "b-inst-1");
      billRow.put("transaction_time", curTime);
      billRow.put("raw", instBill.toString());
      db.insertOrThrow("bills", null, billRow);

      // Current-month reconciliation on acc_bank: +150.00
      AccountReconciliations.ensure(db);
      ContentValues recon = new ContentValues();
      recon.put("id", "rec-1");
      recon.put("account_id", "acc_bank");
      recon.put("created_at", curTime);
      recon.put("before_balance", "850.00");
      recon.put("after_balance", "1000.00");
      recon.put("difference", "150.00");
      db.insertOrThrow("account_reconciliations", null, recon);

      // Current-month reimbursement batch into acc_bank: +80.00
      ReimbursementStore.ensure(db);
      ContentValues batch = new ContentValues();
      batch.put("id", "reimb-1");
      batch.put("bill_ids_json", "[]");
      batch.put("total_amount", "80.00");
      batch.put("reimbursed_amount", "80.00");
      batch.put("account_id", "acc_bank");
      batch.put("occurred_at", curTime);
      batch.put("note", "");
      batch.put("created_at", curTime);
      db.insertOrThrow("reimbursement_batches", null, batch);

      // Current-month lend out (-300.00) and repayment (+110.00 = 100 principal + 10 interest) on acc_bank
      LoanStore.ensure(db);
      ContentValues loan = new ContentValues();
      loan.put("id", "loan-1");
      loan.put("loan_type", LoanStore.TYPE_LEND_OUT);
      loan.put("counterparty", "张三");
      loan.put("principal_amount", "300.00");
      loan.put("remaining_amount", "200.00");
      loan.put("interest_amount", "0.00");
      loan.put("account_id", "acc_bank");
      loan.put("occurred_at", curTime);
      loan.put("due_at", 0L);
      loan.put("status", LoanStore.STATUS_OPEN);
      loan.put("note", "");
      loan.put("bill_id", "");
      loan.put("created_at", curTime);
      db.insertOrThrow("loan_records", null, loan);

      ContentValues repay = new ContentValues();
      repay.put("id", "rep-1");
      repay.put("loan_id", "loan-1");
      repay.put("amount", "100.00");
      repay.put("interest_amount", "10.00");
      repay.put("account_id", "acc_bank");
      repay.put("occurred_at", curTime + 1L);
      repay.put("note", "");
      repay.put("bill_id", "");
      repay.put("created_at", curTime + 1L);
      db.insertOrThrow("loan_repayments", null, repay);

      // Older reconciliation before current month boundary must NOT be reversed for last month
      ContentValues oldRecon = new ContentValues();
      oldRecon.put("id", "rec-old");
      oldRecon.put("account_id", "acc_bank");
      oldRecon.put("created_at", prevMonthTime);
      oldRecon.put("before_balance", "900.00");
      oldRecon.put("after_balance", "960.00");
      oldRecon.put("difference", "60.00");
      db.insertOrThrow("account_reconciliations", null, oldRecon);
    }

    AccountChartActivity chart = Robolectric.buildActivity(AccountChartActivity.class).setup().get();
    try {
      Field aField = AccountChartActivity.class.getDeclaredField("assetSeries");
      Field lField = AccountChartActivity.class.getDeclaredField("liabilitySeries");
      Field nField = AccountChartActivity.class.getDeclaredField("netSeries");
      aField.setAccessible(true);
      lField.setAccessible(true);
      nField.setAccessible(true);
      BigDecimal[] assets = (BigDecimal[]) aField.get(chart);
      BigDecimal[] liabilities = (BigDecimal[]) lField.get(chart);
      BigDecimal[] nets = (BigDecimal[]) nField.get(chart);

      int cur = assets.length - 1;
      int prev = assets.length - 2;
      // Current month includes reserved (200) + current card (-100) = 300 liability, 1000 asset, 700 net
      assertEquals(0, new BigDecimal("1000.00").compareTo(assets[cur]));
      assertEquals(0, new BigDecimal("300.00").compareTo(liabilities[cur]));
      assertEquals(0, new BigDecimal("700.00").compareTo(nets[cur]));

      // Prior month walks back from raw balances: bank = 1000 - 150 - 80 + 300 - 110 = 960.00, card = -100 - (-100) = 0.00
      assertEquals(0, new BigDecimal("960.00").compareTo(assets[prev]));
      assertEquals(0, BigDecimal.ZERO.compareTo(liabilities[prev]));
      assertEquals(0, new BigDecimal("960.00").compareTo(nets[prev]));
    } finally {
      chart.finish();
    }
  }

  @Test
  public void overviewRespectsGroupOrderAndParseCatch() {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      insertAccount(db, "acc_1", "招商银行", "储蓄卡", "normal", "1200.00", 0);
      insertAccount(db, "acc_2", "支付宝", "网络账户", "normal", "350.00", 1);
      // Malformed balance triggers IllegalArgumentException in MoneyValues.parse; must not crash controller
      insertAccount(db, "acc_bad", "异常账户", "坏账分组", "normal", "1e5", 2);
    }

    // Reorder groups in AccountSortActivity: put "网络账户" before "储蓄卡"
    AccountSortActivity sort = Robolectric.buildActivity(AccountSortActivity.class).setup().get();
    try {
      View root = sort.findViewById(android.R.id.content);
      TextView grpTab = findText(root, "分组排序");
      assertNotNull(grpTab);
      grpTab.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      List<TextView> tops = new ArrayList<>();
      for (TextView tv : findAll(root, TextView.class)) {
        if ("置顶".equals(tv.getText().toString()) && tv.isClickable()) {
          tops.add(tv);
        }
      }
      assertFalse(tops.isEmpty());
      // Click "置顶" on the second group ("网络账户")
      tops.get(0).performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      TextView saveBtn = findText(root, "保存排序");
      assertNotNull(saveBtn);
      saveBtn.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
    } finally {
      if (!sort.isFinishing()) sort.finish();
    }

    AccountOverviewController.Host host = new AccountOverviewController.Host() {
      @Override public void onOpenDrawer() {}
      @Override public void onOpenAccountDetail(String accountId) {}
      @Override public void onOpenAccountManage() {}
      @Override public void onOpenAccountChart() {}
      @Override public void onOpenBudgetManagement() {}
      @Override public void onAccountsMutated() {}
    };
    Activity hostActivity = Robolectric.buildActivity(Activity.class).create().get();
    try {
      hostActivity.setTheme(R.style.AppTheme);
      AppearanceSettings.apply(hostActivity);
      AccountOverviewController controller = new AccountOverviewController(hostActivity, host);
      View view = controller.view();
      controller.refresh();

      List<String> renderedGroups = new ArrayList<>();
      for (TextView tv : findAll(view, TextView.class)) {
        String txt = tv.getText().toString();
        if ("网络账户".equals(txt) || "储蓄卡".equals(txt)) {
          renderedGroups.add(txt);
        }
      }
      assertEquals(2, renderedGroups.size());
      assertEquals("网络账户", renderedGroups.get(0));
      assertEquals("储蓄卡", renderedGroups.get(1));
    } finally {
      hostActivity.finish();
    }
  }

  @Test
  public void creditPolicyPreservesSettingsFlags() throws Exception {
    long anchorAt = System.currentTimeMillis() - 3_600_000L;
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      insertAccount(db, "cred_p", "信用卡", "信用账户", "credit", "0.00", 0);
      AccountCreditSettings.ensure(db);
      CreditOpening.ensure(db);
      db.beginTransaction();
      try {
        AccountCreditSettings.save(
            db, AccountCreditSettings.values("cred_p", "20000", 5, "fixed", 20, "", false, false));
        ContentValues opening = new ContentValues();
        opening.put("account_id", "cred_p");
        opening.put("anchor_at", anchorAt);
        opening.put("billed_unpaid", "0.00");
        opening.put("unbilled", "0.00");
        opening.put("overpayment", "0.00");
        opening.put("balance_snapshot", "0.00");
        opening.put("bills_snapshot", "[]");
        db.insertOrThrow("credit_opening_anchors", null, opening);
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
    }

    Activity host = Robolectric.buildActivity(SettingsActivity.class).setup().get();
    try {
      AtomicInteger refreshed = new AtomicInteger();
      CreditPolicy.configure(host, "cred_p", refreshed::incrementAndGet);
      Shadows.shadowOf(host.getMainLooper()).idle();

      Dialog formDialog = ShadowDialog.getLatestDialog();
      assertTrue(formDialog instanceof AlertDialog);
      AlertDialog alert1 = (AlertDialog) formDialog;
      View v1 = alert1.getWindow().getDecorView();
      CheckBox sameCb = null;
      CheckBox consentCb = null;
      for (CheckBox cb : findAll(v1, CheckBox.class)) {
        String txt = cb.getText().toString();
        if (txt.contains("当天消费计入本期")) sameCb = cb;
        else if (txt.contains("确认入款")) consentCb = cb;
      }
      assertNotNull(sameCb);
      assertNotNull(consentCb);
      assertTrue("same checkbox initialized from !same_day_next", sameCb.isChecked());
      consentCb.setChecked(true);

      alert1.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      Shadows.shadowOf(host.getMainLooper()).idle();

      Dialog confirmDialog = ShadowDialog.getLatestDialog();
      assertTrue(confirmDialog instanceof AlertDialog);
      ((AlertDialog) confirmDialog).getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      Shadows.shadowOf(host.getMainLooper()).idle();
      assertEquals(1, refreshed.get());
    } finally {
      host.finish();
    }

    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      JSONObject saved = AccountCreditSettings.read(db, "cred_p");
      assertFalse("same_day_next=false must be preserved", saved.getBoolean("same_day_next"));
      assertFalse("credit_ranking=false must be preserved", saved.getBoolean("credit_ranking"));
    }
  }

  @Test
  public void loansActivityErrorCatchAndAlert() throws Exception {
    // 1. Delete normal loan via UI triggers balance alert (Activity Context passed to LoanStore)
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      insertAccount(db, "acc_ok", "普通卡", "储蓄卡", "normal", "500.00", 0);
      AccountBalanceAlert.ensure(db);
      db.insertWithOnConflict(
          "account_balance_alerts",
          null,
          AccountBalanceAlert.values("acc_ok", true, "above", "450.00"),
          SQLiteDatabase.CONFLICT_REPLACE);
      LoanStore.createLoan(
          null,
          db,
          LoanStore.TYPE_LEND_OUT,
          "可删除对象",
          new BigDecimal("100.00"),
          BigDecimal.ZERO,
          "acc_ok",
          System.currentTimeMillis() - 10_000L,
          0L,
          "",
          true);
    }

    LoansActivity okAct = Robolectric.buildActivity(LoansActivity.class).setup().get();
    try {
      TextView cardLabel = findText(okAct.findViewById(android.R.id.content), "可删除对象");
      assertNotNull(cardLabel);
      View clickable = cardLabel;
      while (clickable != null && !clickable.isClickable()) {
        clickable = clickable.getParent() instanceof View ? (View) clickable.getParent() : null;
      }
      assertNotNull(clickable);
      clickable.performClick();
      Shadows.shadowOf(okAct.getMainLooper()).idle();

      AlertDialog detail = (AlertDialog) ShadowDialog.getLatestDialog();
      assertNotNull(detail);
      detail.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
      Shadows.shadowOf(okAct.getMainLooper()).idle();

      AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
      assertNotNull(confirm);
      confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      Shadows.shadowOf(okAct.getMainLooper()).idle();

      NotificationManager nm =
          (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
      assertFalse(
          "Deleting via LoansActivity must fire balance alert",
          Shadows.shadowOf(nm).getAllNotifications().isEmpty());
    } finally {
      okAct.finish();
    }

    // 2. Error in deleteLoan(reverse=true) is caught cleanly with Toast, leaving Activity alive
    ShadowDialog.reset();
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      insertAccount(db, "acc_del", "银行卡", "储蓄卡", "normal", "500.00", 1);
      LoanStore.createLoan(
          context,
          db,
          LoanStore.TYPE_LEND_OUT,
          "测试对象",
          new BigDecimal("100.00"),
          BigDecimal.ZERO,
          "acc_del",
          System.currentTimeMillis() - 10_000L,
          0L,
          "",
          true);
      db.beginTransaction();
      try {
        ContentValues flip = AccountProfiles.values("acc_del", "credit", "", "CNY");
        db.insertWithOnConflict("account_profiles", null, flip, SQLiteDatabase.CONFLICT_REPLACE);
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
    }

    LoansActivity act = Robolectric.buildActivity(LoansActivity.class).setup().get();
    try {
      TextView cardLabel = findText(act.findViewById(android.R.id.content), "测试对象");
      assertNotNull(cardLabel);
      View clickable = cardLabel;
      while (clickable != null && !clickable.isClickable()) {
        clickable = clickable.getParent() instanceof View ? (View) clickable.getParent() : null;
      }
      assertNotNull(clickable);
      clickable.performClick();
      Shadows.shadowOf(act.getMainLooper()).idle();

      AlertDialog detail = (AlertDialog) ShadowDialog.getLatestDialog();
      assertNotNull(detail);
      detail.getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
      Shadows.shadowOf(act.getMainLooper()).idle();

      AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
      assertNotNull(confirm);
      confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      Shadows.shadowOf(act.getMainLooper()).idle();

      assertFalse(act.isFinishing());
      try (Ledger ledger = new Ledger(context)) {
        assertEquals(1, LoanStore.listLoans(ledger.getReadableDatabase(), "all", "all").size());
      }
    } finally {
      act.finish();
    }

    // 3. Corrupt row in loan_records must not crash LoansActivity.onCreate refresh()
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ContentValues bad = new ContentValues();
      bad.put("remaining_amount", "not_a_number");
      db.update("loan_records", bad, null, null);
    }
    LoansActivity actBad = Robolectric.buildActivity(LoansActivity.class).setup().get();
    try {
      assertFalse(actBad.isFinishing());
    } finally {
      actBad.finish();
    }
  }

  @Test
  public void loanStoreImportJsonValidatesFields() throws Exception {
    try (Ledger ledger = new Ledger(context, "p3.db")) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      LoanStore.ensure(db);

      // Invalid: remaining > principal
      try {
        LoanStore.importJson(
            db,
            new JSONObject()
                .put(
                    "loan_records",
                    new JSONArray()
                        .put(
                            new JSONObject()
                                .put("id", "l1")
                                .put("loan_type", LoanStore.TYPE_LEND_OUT)
                                .put("counterparty", "A")
                                .put("principal_amount", "100.00")
                                .put("remaining_amount", "150.00")
                                .put("occurred_at", 1700000000000L)
                                .put("status", LoanStore.STATUS_OPEN))));
        fail("Expected remaining > principal to fail");
      } catch (JSONException expected) {
        // Expected
      }

      // Invalid: status settled with non-zero remaining
      try {
        LoanStore.importJson(
            db,
            new JSONObject()
                .put(
                    "loan_records",
                    new JSONArray()
                        .put(
                            new JSONObject()
                                .put("id", "l2")
                                .put("loan_type", LoanStore.TYPE_BORROW_IN)
                                .put("counterparty", "B")
                                .put("principal_amount", "100.00")
                                .put("remaining_amount", "10.00")
                                .put("occurred_at", 1700000000000L)
                                .put("status", LoanStore.STATUS_SETTLED))));
        fail("Expected settled status with non-zero remaining to fail");
      } catch (JSONException expected) {
        // Expected
      }

      // Invalid: status open with zero remaining
      try {
        LoanStore.importJson(
            db,
            new JSONObject()
                .put(
                    "loan_records",
                    new JSONArray()
                        .put(
                            new JSONObject()
                                .put("id", "l3")
                                .put("loan_type", LoanStore.TYPE_LEND_OUT)
                                .put("counterparty", "C")
                                .put("principal_amount", "100.00")
                                .put("remaining_amount", "0.00")
                                .put("occurred_at", 1700000000000L)
                                .put("status", LoanStore.STATUS_OPEN))));
        fail("Expected open status with zero remaining to fail");
      } catch (JSONException expected) {
        // Expected
      }

      // Invalid: negative timestamp
      try {
        LoanStore.importJson(
            db,
            new JSONObject()
                .put(
                    "loan_records",
                    new JSONArray()
                        .put(
                            new JSONObject()
                                .put("id", "l4")
                                .put("loan_type", LoanStore.TYPE_LEND_OUT)
                                .put("counterparty", "D")
                                .put("principal_amount", "100.00")
                                .put("remaining_amount", "100.00")
                                .put("occurred_at", -5L)
                                .put("status", LoanStore.STATUS_OPEN))));
        fail("Expected negative occurred_at to fail");
      } catch (JSONException expected) {
        // Expected
      }

      // Valid import succeeds
      int[] counts = LoanStore.importJson(
          db,
          new JSONObject()
              .put(
                  "loan_records",
                  new JSONArray()
                      .put(
                          new JSONObject()
                              .put("id", "l-ok")
                              .put("loan_type", LoanStore.TYPE_LEND_OUT)
                              .put("counterparty", "E")
                              .put("principal_amount", "100.00")
                              .put("remaining_amount", "40.00")
                              .put("occurred_at", 1700000000000L)
                              .put("due_at", 0L)
                              .put("status", LoanStore.STATUS_OPEN))
                      .put(
                          new JSONObject()
                              .put("id", "l-done")
                              .put("loan_type", LoanStore.TYPE_BORROW_IN)
                              .put("counterparty", "F")
                              .put("principal_amount", "50.00")
                              .put("remaining_amount", "0.00")
                              .put("occurred_at", 1700000000000L)
                              .put("status", LoanStore.STATUS_SETTLED)))
              .put(
                  "loan_repayments",
                  new JSONArray()
                      .put(
                          new JSONObject()
                              .put("id", "r-ok")
                              .put("loan_id", "l-ok")
                              .put("amount", "60.00")
                              .put("interest_amount", "0.00")
                              .put("occurred_at", 1700001000000L))));
      assertEquals(2, counts[0]);
      assertEquals(1, counts[1]);
    }
  }
}
