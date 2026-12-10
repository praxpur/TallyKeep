package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Spinner;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import java.io.File;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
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
import org.robolectric.shadows.ShadowNotificationManager;

/** Phase 2 regression tests covering accounts, credit cards, installments, refunds, reimbursements, pre-bills, loans, and annual fees. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class Phase2AccountsCreditTest {
  private Context context;

  @Before
  public void setUp() {
    context = RuntimeEnvironment.getApplication();
    ShadowDialog.reset();
    deleteDb("ledger.db");
    deleteDb("phase2-copy.db");
    context.getSharedPreferences("currency_settings", Context.MODE_PRIVATE).edit().clear().commit();
  }

  @After
  public void tearDown() {
    ShadowDialog.reset();
    deleteDb("ledger.db");
    deleteDb("phase2-copy.db");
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
      SQLiteDatabase db, String id, String name, String type, String currency, String balance) {
    AccountProfiles.ensure(db);
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      ContentValues v = new ContentValues();
      v.put("id", id);
      v.put("name", name);
      v.put("account_group", "credit".equals(type) ? "信用账户" : "储蓄卡");
      v.put("bank", "");
      v.put("icon", "");
      v.put("balance", balance);
      v.put("sort_order", 0);
      db.insertOrThrow("asset_accounts", null, v);

      ContentValues profile = AccountProfiles.values(id, type, "", "CNY".equals(currency) ? "CNY" : "");
      if (currency != null && !currency.isEmpty() && !"CNY".equals(currency)) {
        profile.put("currency", currency);
      }
      db.insertWithOnConflict("account_profiles", null, profile, SQLiteDatabase.CONFLICT_REPLACE);
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  private String balance(SQLiteDatabase db, String id) {
    try (Cursor c = db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", new String[] {id})) {
      assertTrue(c.moveToFirst());
      return new BigDecimal(c.getString(0)).setScale(2).toPlainString();
    }
  }

  private JSONObject makeV1Bill(
      String id, String type, String amount, long txTime, String accountId, String currency)
      throws Exception {
    JSONObject b = new JSONObject();
    b.put("billId", id);
    b.put("transactionType", type);
    b.put("amount", amount);
    b.put("transactionTime", txTime);
    b.put("category", "meals");
    b.put("isDuplicate", false);
    if (accountId != null && !accountId.isEmpty()) {
      b.put("accountId", accountId);
      b.put("accountPostingVersion", 1);
    }
    if (currency != null) {
      b.put("currency", currency);
    }
    return b;
  }

  private void seedReadyCreditAccount(
      SQLiteDatabase db, String accountId, long anchorAt, String balance, String billedUnpaid) {
    insertAccount(db, accountId, "信用卡", "credit", "CNY", balance);
    AccountCreditSettings.ensure(db);
    CreditOpening.ensure(db);
    CreditPolicy.ensure(db);

    int safeBillingDay = LocalDate.now().plusDays(5).getDayOfMonth();
    ContentValues cs =
        AccountCreditSettings.values(
            accountId, "50000", safeBillingDay, "offset", 20, "", true, true);
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      AccountCreditSettings.save(db, cs);

      ContentValues opening = new ContentValues();
      opening.put("account_id", accountId);
      opening.put("anchor_at", anchorAt);
      opening.put("billed_unpaid", billedUnpaid);
      opening.put("unbilled", "0.00");
      opening.put("overpayment", "0.00");
      opening.put("balance_snapshot", balance);
      opening.put("bills_snapshot", "[]");
      db.insertOrThrow("credit_opening_anchors", null, opening);

      ContentValues policy = new ContentValues();
      policy.put("account_id", accountId);
      policy.put("created_at", anchorAt);
      policy.put("anchor_at", anchorAt);
      policy.put("billing_day", safeBillingDay);
      policy.put("same_day", 1);
      policy.put("repay_mode", "offset");
      policy.put("repay_value", 20);
      policy.put("zone", ZoneId.systemDefault().getId());
      policy.put("allocation", "oldest_billed_then_unbilled");
      policy.put("policy_version", 1);
      db.insertOrThrow("credit_cycle_policies", null, policy);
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

  // 1. AccountPosting v1 currency validation
  @Test
  public void accountPostingV1RejectsCrossCurrencyAndAllowsEmptyOrMatchingCurrency() throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      insertAccount(db, "acc_cny", "人民币卡", "normal", "CNY", "1000.00");
      insertAccount(db, "acc_unset", "旧账户", "normal", "", "500.00");
      insertAccount(db, "acc_usd", "美元卡", "normal", "USD", "200.00");

      long now = System.currentTimeMillis() - 10_000L;
      // USD bill against CNY account -> rejected
      try {
        ledger.insertManualBill(makeV1Bill("b-usd-on-cny", "expenses", "50.00", now, "acc_cny", "USD"));
        fail("Expected cross-currency v1 posting to throw JSONException");
      } catch (org.json.JSONException expected) {
        assertEquals("1000.00", balance(db, "acc_cny"));
      }

      // CNY bill against USD account -> rejected
      try {
        ledger.insertManualBill(makeV1Bill("b-cny-on-usd", "expenses", "50.00", now, "acc_usd", "CNY"));
        fail("Expected CNY bill on USD account to throw JSONException");
      } catch (org.json.JSONException expected) {
        assertEquals("200.00", balance(db, "acc_usd"));
      }

      // Omitted / empty currency bill against unset/CNY account -> treated as CNY -> allowed
      ledger.insertManualBill(makeV1Bill("b-empty-on-unset", "expenses", "100.00", now, "acc_unset", null));
      assertEquals("400.00", balance(db, "acc_unset"));

      // Matching USD bill on USD account -> allowed
      ledger.insertManualBill(makeV1Bill("b-usd-on-usd", "expenses", "25.00", now, "acc_usd", "USD"));
      assertEquals("175.00", balance(db, "acc_usd"));

      // Backup import rejects mismatched-currency v1 bill
      JSONObject badBackup = ledger.exportData();
      badBackup.getJSONArray("bills").put(makeV1Bill("b-bad-imp", "expenses", "10.00", now, "acc_cny", "EUR"));
      try (Ledger copy = new Ledger(context, "phase2-copy.db")) {
        copy.importData(badBackup);
        fail("Expected importData to reject mismatched currency v1 bill");
      } catch (org.json.JSONException expected) {
        // Expected
      }
    }
  }

  // 2. AccountProfiles prevents normal <-> credit flip when v1 bills exist
  @Test
  public void accountProfilesPreventsFlippingTypeWhenV1BillsExist() throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      long now = System.currentTimeMillis() - 10_000L;
      insertAccount(db, "acc_norm", "储蓄卡", "normal", "CNY", "500.00");
      ledger.insertManualBill(makeV1Bill("v1-live", "expenses", "20.00", now, "acc_norm", "CNY"));

      db.beginTransaction();
      try {
        AccountProfiles.save(db, AccountProfiles.values("acc_norm", "credit", "", "CNY"));
        fail("Expected normal -> credit flip to fail when v1 bill exists");
      } catch (IllegalStateException expected) {
        // Expected
      } finally {
        db.endTransaction();
      }

      // Same-type edit succeeds
      db.beginTransaction();
      try {
        AccountProfiles.save(db, AccountProfiles.values("acc_norm", "normal", "更新备注", "CNY"));
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
      assertEquals("更新备注", AccountProfiles.read(db, "acc_norm").getString("remark"));

      // Recycled v1 bill also blocks credit -> normal flip
      insertAccount(db, "acc_cred", "信用卡", "credit", "CNY", "-100.00");
      ledger.insertManualBill(makeV1Bill("v1-trash", "expenses", "30.00", now, "acc_cred", "CNY"));
      assertTrue(BillRecycleBin.moveToTrash(context, "v1-trash", makeV1Bill("v1-trash", "expenses", "30.00", now, "acc_cred", "CNY")));

      db.beginTransaction();
      try {
        AccountProfiles.save(db, AccountProfiles.values("acc_cred", "normal", "", "CNY"));
        fail("Expected credit -> normal flip to fail when recycled v1 bill exists");
      } catch (IllegalStateException expected) {
        // Expected
      } finally {
        db.endTransaction();
      }
    }
  }

  // 3. AccountRecycleBin read-only ensure, moveToTrash CSV budget / loan / pre / reimbursement guards, permanentDelete cleanup
  @Test
  public void accountRecycleBinGuardsAndCleanupWorkCleanly() throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      insertAccount(db, "acc_guard", "待删卡", "normal", "CNY", "100.00");
      insertAccount(db, "acc_other", "另一张卡", "normal", "CNY", "100.00");
      insertAccount(db, "acc_guard_2", "后缀卡", "normal", "CNY", "100.00");
      AccountRecycleBin.ensure(db);
      db.close();
    }

    // Read-only DB ensure/loadTrashed do not throw
    File dbPath = context.getDatabasePath("ledger.db");
    try (SQLiteDatabase ro = SQLiteDatabase.openDatabase(dbPath.getPath(), null, SQLiteDatabase.OPEN_READONLY)) {
      AccountRecycleBin.ensure(ro);
      assertTrue(AccountRecycleBin.loadTrashed(ro).isEmpty());
    }

    // Budget CSV guard
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      BudgetStore.ensure(db);
      ContentValues bv = new ContentValues();
      bv.put("id", "b-csv");
      bv.put("month", "2026-11");
      bv.put("name", "多账户预算");
      bv.put("kind", "expenses");
      bv.put("category_id", "");
      bv.put("account_id", "acc_other, acc_guard ,acc_guard_2");
      bv.put("base_amount", "500.00");
      bv.put("revision", 1);
      bv.put("period_type", "month");
      bv.put("start_date", "");
      bv.put("end_date", "");
      bv.put("icon_key", "");
      bv.put("icon_color", 0);
      bv.put("carry_over", 0);
      bv.put("carried_amount", "0.00");
      bv.put("show_home", 1);
      bv.put("hidden", 0);
      bv.put("sort_order", 0);
      db.insertOrThrow("budget_definitions", null, bv);
    }
    try {
      AccountRecycleBin.moveToTrash(context, "acc_guard");
      fail("Expected moveToTrash to block account present in budget CSV tokens");
    } catch (IllegalStateException expected) {
      // Clear budget row and re-test
    }
    try (Ledger ledger = new Ledger(context)) {
      ledger.getWritableDatabase().delete("budget_definitions", "id=?", new String[] {"b-csv"});
    }

    // Loan guard
    String loanId;
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      loanId = LoanStore.createLoan(
          context, db, LoanStore.TYPE_LEND_OUT, "朋友", new BigDecimal("50.00"), BigDecimal.ZERO, "acc_guard", System.currentTimeMillis() - 5000, 0L, "", true).id;
    }
    try {
      AccountRecycleBin.moveToTrash(context, "acc_guard");
      fail("Expected moveToTrash to block account referenced by loan_records");
    } catch (IllegalStateException expected) {
      // Expected
    }
    try (Ledger ledger = new Ledger(context)) {
      assertTrue(LoanStore.deleteLoan(context, ledger.getWritableDatabase(), loanId, true));
    }

    // Pre-bill pending guard
    String preId;
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      JSONObject draft = new JSONObject()
          .put("billId", "pre-guard")
          .put("transactionType", "income")
          .put("amount", "40.00")
          .put("transactionTime", System.currentTimeMillis() - 5000)
          .put("accountId", "acc_guard")
          .put("currency", "CNY")
          .put("type", "pre_bill");
      preId = PreStore.insert(db, draft);
    }
    try {
      AccountRecycleBin.moveToTrash(context, "acc_guard");
      fail("Expected moveToTrash to block pending pre_bills account");
    } catch (IllegalStateException expected) {
      // Expected
    }
    try (Ledger ledger = new Ledger(context)) {
      PreStore.delete(ledger.getWritableDatabase(), preId);
    }

    // Reimbursement batch guard
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ReimbursementStore.ensure(db);
      ContentValues rb = new ContentValues();
      rb.put("id", "batch-guard");
      rb.put("bill_ids_json", "[]");
      rb.put("total_amount", "20.00");
      rb.put("reimbursed_amount", "20.00");
      rb.put("account_id", "acc_guard");
      rb.put("occurred_at", System.currentTimeMillis() - 1000);
      rb.put("note", "");
      rb.put("created_at", System.currentTimeMillis() - 1000);
      db.insertOrThrow("reimbursement_batches", null, rb);
    }
    try {
      AccountRecycleBin.moveToTrash(context, "acc_guard");
      fail("Expected moveToTrash to block account referenced by reimbursement_batches");
    } catch (IllegalStateException expected) {
      // Expected
    }
    try (Ledger ledger = new Ledger(context)) {
      ledger.getWritableDatabase().delete("reimbursement_batches", "id=?", new String[] {"batch-guard"});
    }

    // Add ended recurring task and policy version record, then moveToTrash -> permanentDelete -> export/import round-trip
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      RecurringStore.ensure(db);
      ContentValues rt = new ContentValues();
      rt.put("id", "task-ended");
      rt.put("name", "已结束任务");
      rt.put("amount", "10.00");
      rt.put("direction", "expenses");
      rt.put("category", "other");
      rt.put("account_id", "acc_guard");
      rt.put("remarks", "");
      rt.put("unit", "month");
      rt.put("interval_value", 1);
      rt.put("anchor", 1700000000000L);
      rt.put("zone", "Asia/Shanghai");
      rt.put("max_count", 1);
      rt.put("end_at", 0L);
      rt.put("next_index", 0L);
      rt.put("paused", 1);
      rt.put("automatic", 0);
      rt.put("ended", 1);
      rt.put("revision", 1L);
      rt.put("last_error", "");
      db.insertOrThrow("recurring_tasks", null, rt);

      db.execSQL(
          "CREATE TABLE IF NOT EXISTS credit_cycle_policy_versions("
              + "account_id TEXT NOT NULL, policy_version INTEGER NOT NULL, effective_at INTEGER NOT NULL, "
              + "created_at INTEGER NOT NULL, anchor_at INTEGER NOT NULL, billing_day INTEGER NOT NULL, "
              + "same_day INTEGER NOT NULL, repay_mode TEXT NOT NULL, repay_value INTEGER NOT NULL, "
              + "zone TEXT NOT NULL, allocation TEXT NOT NULL, reason TEXT NOT NULL DEFAULT '', "
              + "PRIMARY KEY(account_id, policy_version))");
      ContentValues pv = new ContentValues();
      pv.put("account_id", "acc_guard");
      pv.put("policy_version", 1);
      pv.put("effective_at", 1700000000000L);
      pv.put("created_at", 1700000000000L);
      pv.put("anchor_at", 1700000000000L);
      pv.put("billing_day", 10);
      pv.put("same_day", 1);
      pv.put("repay_mode", "fixed");
      pv.put("repay_value", 25);
      pv.put("zone", "Asia/Shanghai");
      pv.put("allocation", "oldest_billed_then_unbilled");
      pv.put("reason", "test");
      db.insertOrThrow("credit_cycle_policy_versions", null, pv);
    }

    AccountRecycleBin.moveToTrash(context, "acc_guard");
    AccountRecycleBin.permanentDelete(context, "acc_guard");

    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      try (Cursor c = db.rawQuery("SELECT 1 FROM recurring_tasks WHERE account_id=?", new String[] {"acc_guard"})) {
        assertFalse(c.moveToFirst());
      }
      try (Cursor c = db.rawQuery("SELECT 1 FROM credit_cycle_policy_versions WHERE account_id=?", new String[] {"acc_guard"})) {
        assertFalse(c.moveToFirst());
      }
      JSONObject backup = ledger.exportData();
      try (Ledger restored = new Ledger(context, "phase2-copy.db")) {
        restored.importData(backup);
      }
    }
  }

  // 4. CreditGapHelper edits plan name + fee while keeping validateLinks and group archive valid
  @Test
  public void creditGapHelperEditPlanKeepsValidateLinksAndGroupArchiveValid() throws Exception {
    long now = System.currentTimeMillis();
    long anchorAt = now - 3_600_000L;
    long firstTime = now - 600_000L; // Period 1 due -> auto-posted on create; Period 2 & 3 pending
    String zone = ZoneId.systemDefault().getId();

    String planId;
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      seedReadyCreditAccount(db, "cred_gap", anchorAt, "0.00", "0.00");
      String fp = CreditInstallmentStore.fingerprint(db, "cred_gap");
      CreditInstallmentStore.FinancialPreview preview =
          CreditInstallmentStore.previewFinancial(
              context,
              "cred_gap",
              "手机分期",
              "consume",
              new BigDecimal("300.00"),
              new BigDecimal("30.00"),
              3,
              0,
              firstTime,
              zone,
              "monthly",
              "first",
              false,
              false,
              "other",
              "other",
              "初始备注",
              "",
              false,
              Collections.emptyMap(),
              fp);
      planId =
          CreditInstallmentStore.create(
              context,
              "cred_gap",
              "手机分期",
              "consume",
              new BigDecimal("300.00"),
              new BigDecimal("30.00"),
              3,
              0,
              firstTime,
              zone,
              "monthly",
              "first",
              false,
              false,
              "other",
              "other",
              "初始备注",
              "",
              false,
              Collections.emptyMap(),
              "补录测试分期",
              preview.reviewToken);
    }

    CreditInstallmentsActivity host =
        Robolectric.buildActivity(
                CreditInstallmentsActivity.class,
                new Intent(context, CreditInstallmentsActivity.class).putExtra("account_id", "cred_gap"))
            .setup()
            .get();
    try {
      AtomicInteger callbackCount = new AtomicInteger();
      CreditGapHelper.showEditInstallmentPlanDialog(host, planId, callbackCount::incrementAndGet);
      Shadows.shadowOf(host.getMainLooper()).idle();
      Dialog dialog = ShadowDialog.getLatestDialog();
      assertTrue(dialog instanceof AlertDialog);
      AlertDialog alert = (AlertDialog) dialog;
      List<EditText> edits = findAll(alert.findViewById(android.R.id.custom), EditText.class);
      if (edits.isEmpty()) {
        edits = findAll(alert.getWindow().getDecorView(), EditText.class);
      }
      assertTrue("Expected name, note, and fee inputs", edits.size() >= 3);
      edits.get(0).setText("新计划名称");
      edits.get(1).setText("新备注");
      edits.get(2).setText("14.00"); // 2 pending periods -> 7.00 each + 10.00 posted = 24.00 total
      alert.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      Shadows.shadowOf(host.getMainLooper()).idle();
      assertEquals(1, callbackCount.get());
    } finally {
      host.finish();
    }

    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      CreditInstallmentStore.validateLinks(db);
      CreditInstallmentStore.Plan updated = CreditInstallmentStore.read(db, planId);
      assertEquals("新计划名称", updated.name);
      assertEquals("24.00", new BigDecimal(updated.fee).setScale(2).toPlainString());
      CreditInstallmentGroups.Preview archivePreview =
          CreditInstallmentGroups.preview(context, updated, false);
      assertNotNull(archivePreview);
    }
  }

  // 5. CreditInstallmentsActivity defaults includePrincipal=true for statement and conversion plans
  @Test
  public void creditInstallmentsActivityDefaultsIncludePrincipalForStatementAndConversion() throws Exception {
    long now = System.currentTimeMillis();
    long anchorAt = now - 3_600_000L;
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      seedReadyCreditAccount(db, "cred_ui", anchorAt, "-600.00", "600.00");
      ledger.insertManualBill(
          makeV1Bill("orig-conv", "expenses", "240.00", anchorAt + 600_000L, "cred_ui", "CNY"));
    }

    // Fresh form: consume starts false, switching to statement sets includePrincipal=true
    CreditInstallmentsActivity act =
        Robolectric.buildActivity(
                CreditInstallmentsActivity.class,
                new Intent(context, CreditInstallmentsActivity.class).putExtra("account_id", "cred_ui"))
            .setup()
            .get();
    try {
      List<ExtendedFloatingActionButton> fabs =
          findAll(act.findViewById(android.R.id.content), ExtendedFloatingActionButton.class);
      assertFalse(fabs.isEmpty());
      fabs.get(0).performClick();

      Dialog d = ShadowDialog.getLatestDialog();
      assertTrue(d instanceof AlertDialog);
      AlertDialog alert = (AlertDialog) d;
      View root = alert.getWindow().getDecorView();
      Spinner kindSpinner = findAll(root, Spinner.class).get(0);
      CheckBox includePrincipal = null;
      for (CheckBox cb : findAll(root, CheckBox.class)) {
        if ("未入账本金计入总欠款／占额".contentEquals(cb.getText())) {
          includePrincipal = cb;
          break;
        }
      }
      assertNotNull(includePrincipal);
      assertFalse("Consume plan defaults unchecked", includePrincipal.isChecked());

      kindSpinner.setSelection(1);
      Shadows.shadowOf(act.getMainLooper()).idle();
      assertTrue("Statement plan defaults includePrincipal=true", includePrincipal.isChecked());
      alert.dismiss();
    } finally {
      act.finish();
    }

    // Conversion form: source_bill_id opens form with includePrincipal=true
    ShadowDialog.reset();
    CreditInstallmentsActivity convAct =
        Robolectric.buildActivity(
                CreditInstallmentsActivity.class,
                new Intent(context, CreditInstallmentsActivity.class)
                    .putExtra("account_id", "cred_ui")
                    .putExtra("source_bill_id", "orig-conv"))
            .setup()
            .get();
    try {
      Shadows.shadowOf(convAct.getMainLooper()).idle();
      Dialog d = ShadowDialog.getLatestDialog();
      assertTrue(d instanceof AlertDialog);
      View root = ((AlertDialog) d).getWindow().getDecorView();
      CheckBox includePrincipal = null;
      for (CheckBox cb : findAll(root, CheckBox.class)) {
        if ("未入账本金计入总欠款／占额".contentEquals(cb.getText())) {
          includePrincipal = cb;
          break;
        }
      }
      assertNotNull(includePrincipal);
      assertTrue("Converted bill defaults includePrincipal=true", includePrincipal.isChecked());
      d.dismiss();
    } finally {
      convAct.finish();
    }
  }

  // 6. Refund & Reimbursement mutual exclusion, time order, credit/currency checks, and batch distribution
  @Test
  public void refundAndReimbursementGuardsAndBatchDistribution() throws Exception {
    long t0 = System.currentTimeMillis() - 60_000L;
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      insertAccount(db, "acc_norm", "工资卡", "normal", "CNY", "1000.00");
      insertAccount(db, "acc_cred", "信用卡", "credit", "CNY", "-100.00");
      insertAccount(db, "acc_usd", "美元户", "normal", "USD", "500.00");

      ledger.insertManualBill(makeV1Bill("exp-1", "expenses", "100.00", t0, "acc_norm", "CNY"));
      ledger.insertManualBill(makeV1Bill("exp-2", "expenses", "100.00", t0, "acc_norm", "CNY"));
      ledger.insertManualBill(makeV1Bill("exp-3", "expenses", "100.00", t0, "acc_norm", "CNY"));
      ledger.insertManualBill(makeV1Bill("inc-1", "income", "50.00", t0, "acc_norm", "CNY"));

      // Refund before original.transactionTime rejected
      RefundStore.Quote q1 = RefundStore.quote(context, "exp-1");
      try {
        RefundStore.save(context, q1, "ref-early", new BigDecimal("20.00"), t0 - 1L, "acc_norm", "", true);
        fail("Expected refundTime < original.transactionTime to be rejected");
      } catch (IllegalArgumentException expected) {
        // Expected
      }

      // Refund at or after original.transactionTime accepted
      RefundStore.save(context, q1, "ref-ok", new BigDecimal("20.00"), t0, "acc_norm", "", true);

      // ReimbursementStore.markPending rejects income, refundOf bill, and already-refunded bill
      try {
        ReimbursementStore.markPending(db, "inc-1", true);
        fail("Expected income bill to be rejected for reimbursement");
      } catch (IllegalArgumentException expected) {
        // Expected
      }
      try {
        ReimbursementStore.markPending(db, "ref-ok", true);
        fail("Expected refund bill to be rejected for reimbursement");
      } catch (IllegalArgumentException expected) {
        // Expected
      }
      try {
        ReimbursementStore.markPending(db, "exp-1", true);
        fail("Expected already-refunded bill to be rejected for reimbursement");
      } catch (IllegalArgumentException expected) {
        // Expected
      }

      // Fresh expenses for reimbursement batch test
      ledger.insertManualBill(makeV1Bill("rb-a", "expenses", "100.00", t0, "acc_norm", "CNY"));
      ledger.insertManualBill(makeV1Bill("rb-b", "expenses", "100.00", t0, "acc_norm", "CNY"));
      ledger.insertManualBill(makeV1Bill("rb-c", "expenses", "100.00", t0, "acc_norm", "CNY"));
      ReimbursementStore.markPending(db, "rb-a", true);
      ReimbursementStore.markPending(db, "rb-b", true);
      ReimbursementStore.markPending(db, "rb-c", true);

      // RefundStore.quote/save rejects reimbursable bills
      try {
        RefundStore.quote(context, "rb-a");
        fail("Expected reimbursable bill to be rejected by RefundStore");
      } catch (org.json.JSONException expected) {
        // Expected
      }

      // Confirm rejects future timestamp
      try {
        ReimbursementStore.confirmReimburse(
            context, db, Arrays.asList("rb-a", "rb-b", "rb-c"), new BigDecimal("100.00"), "acc_norm", System.currentTimeMillis() + 600_000L, "");
        fail("Expected future occurredAt to fail");
      } catch (IllegalArgumentException expected) {
        // Expected
      }

      // Confirm rejects credit-card account
      try {
        ReimbursementStore.confirmReimburse(
            context, db, Arrays.asList("rb-a", "rb-b", "rb-c"), new BigDecimal("100.00"), "acc_cred", t0 + 1000L, "");
        fail("Expected credit account to fail reimbursement");
      } catch (IllegalArgumentException expected) {
        // Expected
      }

      // Confirm rejects non-matching currency account
      try {
        ReimbursementStore.confirmReimburse(
            context, db, Arrays.asList("rb-a", "rb-b", "rb-c"), new BigDecimal("100.00"), "acc_usd", t0 + 1000L, "");
        fail("Expected mismatched currency account to fail reimbursement");
      } catch (IllegalArgumentException expected) {
        // Expected
      }

      // Partial batch distribution across 3 equal 100.00 bills for received=100.00 -> sums exactly to 100.00 (33.34 + 33.33 + 33.33)
      ReimbursementStore.confirmReimburse(
          context, db, Arrays.asList("rb-a", "rb-b", "rb-c"), new BigDecimal("100.00"), "acc_norm", t0 + 1000L, "部分报销");
      List<ReimbursementStore.ReimburseBill> done = ReimbursementStore.listBills(db, false);
      assertEquals(3, done.size());
      BigDecimal sumPerBill = BigDecimal.ZERO;
      for (ReimbursementStore.ReimburseBill item : done) {
        assertNotNull(item.reimburseAmount);
        assertTrue(item.reimburseAmount.compareTo(item.amount) <= 0);
        assertTrue(item.reimburseAmount.compareTo(new BigDecimal("100.00")) < 0);
        sumPerBill = sumPerBill.add(item.reimburseAmount);
      }
      assertEquals("100.00", sumPerBill.setScale(2).toPlainString());

      // Over-reimbursement caps per-bill reimburseAmount at bill.amount
      ledger.insertManualBill(makeV1Bill("rb-cap1", "expenses", "40.00", t0, "acc_norm", "CNY"));
      ledger.insertManualBill(makeV1Bill("rb-cap2", "expenses", "40.00", t0, "acc_norm", "CNY"));
      ReimbursementStore.markPending(db, "rb-cap1", true);
      ReimbursementStore.markPending(db, "rb-cap2", true);
      String capBatch =
          ReimbursementStore.confirmReimburse(
              context, db, Arrays.asList("rb-cap1", "rb-cap2"), new BigDecimal("120.00"), "acc_norm", t0 + 2000L, "补贴");
      for (ReimbursementStore.ReimburseBill item : ReimbursementStore.listBills(db, false)) {
        if (capBatch.equals(item.reimburseRecordId)) {
          assertEquals("40.00", item.reimburseAmount.setScale(2).toPlainString());
        }
      }
    }
  }

  // 7. PreStore dedup, merged summary, PK collision avoidance, partial settle, and PreSettleActivity total display
  @Test
  public void preStoreMergedSummaryDedupCollisionPartialAndUiTotal() throws Exception {
    long now = System.currentTimeMillis() - 10_000L;
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      insertAccount(db, "acc_pre", "钱包", "normal", "CNY", "100.00");

      PreStore.insert(
          db,
          new JSONObject()
              .put("billId", "pre-a")
              .put("transactionType", "expenses")
              .put("amount", "30.00")
              .put("transactionTime", now)
              .put("category", "meals")
              .put("currency", "CNY")
              .put("type", "pre_bill"));
      PreStore.insert(
          db,
          new JSONObject()
              .put("billId", "pre-b")
              .put("transactionType", "expenses")
              .put("amount", "20.00")
              .put("transactionTime", now)
              .put("category", "meals")
              .put("currency", "CNY")
              .put("type", "pre_bill"));

      // PreSettleActivity displays "50.00" (not "0.00") for multi-item batch when presetAmount == null
      PreSettleActivity ui =
          Robolectric.buildActivity(
                  PreSettleActivity.class,
                  new Intent(context, PreSettleActivity.class)
                      .putExtra("kind", PreStore.KIND_EXPENSE)
                      .putStringArrayListExtra("ids", new ArrayList<>(Arrays.asList("pre-a", "pre-b"))))
              .setup()
              .get();
      try {
        EditText amtEdit = findAll(ui.findViewById(android.R.id.content), EditText.class).get(0);
        assertEquals("50.00", amtEdit.getText().toString());
        assertFalse(amtEdit.isEnabled());
      } finally {
        ui.finish();
      }

      // Duplicate ids passed to PreStore.settle are deduplicated; merge distributes proportionally (30.00 + 20.00 = 50.00)
      PreStore.settle(context, db, Arrays.asList("pre-a", "pre-b", "pre-a"), null, "acc_pre", now + 1000L, true);
      assertEquals("50.00", balance(db, "acc_pre"));
      PreStore.Summary sum = PreStore.summary(db, PreStore.KIND_EXPENSE, "");
      assertEquals("50.00", sum.doneTotal.setScale(2).toPlainString());
      assertEquals("30.00", PreStore.find(db, "pre-a").settleAmount.setScale(2).toPlainString());
      assertEquals("20.00", PreStore.find(db, "pre-b").settleAmount.setScale(2).toPlainString());

      // PK collision avoidance when item.id already exists in recycled_bills
      BillRecycleBin.ensure(db);
      ledger.insertManualBill(makeV1Bill("pre-col", "income", "10.00", now, "acc_pre", "CNY"));
      assertTrue(BillRecycleBin.moveToTrash(context, "pre-col", makeV1Bill("pre-col", "income", "10.00", now, "acc_pre", "CNY")));
      PreStore.insert(
          db,
          new JSONObject()
              .put("billId", "pre-col")
              .put("transactionType", "income")
              .put("amount", "45.00")
              .put("transactionTime", now)
              .put("category", "bonus")
              .put("currency", "CNY")
              .put("type", "pre_bill"));
      PreStore.settle(context, db, Collections.singletonList("pre-col"), null, "acc_pre", now + 2000L, false);
      PreStore.Item colItem = PreStore.find(db, "pre-col");
      assertEquals(PreStore.STATUS_DONE, colItem.status);
      assertNotEquals("pre-col", colItem.settleBillId);
      assertEquals("95.00", balance(db, "acc_pre"));

      // settlePartial preserves remaining pending amount cleanly and records full cumulative settled on completion
      PreStore.insert(
          db,
          new JSONObject()
              .put("billId", "pre-part")
              .put("transactionType", "income")
              .put("amount", "100.00")
              .put("transactionTime", now)
              .put("category", "bonus")
              .put("currency", "CNY")
              .put("type", "pre_bill"));
      PreStore.settlePartial(context, db, "pre-part", new BigDecimal("40.00"), "acc_pre", now + 3000L);
      PreStore.Item mid = PreStore.find(db, "pre-part");
      assertTrue(mid.pending());
      assertEquals("60.00", mid.amount.setScale(2).toPlainString());
      assertEquals("135.00", balance(db, "acc_pre"));
      PreStore.settle(context, db, Collections.singletonList("pre-part"), null, "acc_pre", now + 4000L, false);
      PreStore.Item donePart = PreStore.find(db, "pre-part");
      assertFalse(donePart.pending());
      assertEquals("100.00", donePart.settleAmount.setScale(2).toPlainString());
      assertEquals("195.00", balance(db, "acc_pre"));
    }
  }

  // 8. LoanStore rejects credit & foreign-currency accounts and triggers AccountBalanceAlert after commit
  @Test
  public void loanStoreRejectsCreditAndUsdAndNotifiesBalanceAlert() throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      insertAccount(db, "acc_cny", "储蓄卡", "normal", "CNY", "500.00");
      insertAccount(db, "acc_cred", "信用卡", "credit", "CNY", "-100.00");
      insertAccount(db, "acc_usd", "美元卡", "normal", "USD", "300.00");

      AccountBalanceAlert.ensure(db);
      db.insertWithOnConflict(
          "account_balance_alerts",
          null,
          AccountBalanceAlert.values("acc_cny", true, "below", "300.00"),
          SQLiteDatabase.CONFLICT_REPLACE);

      try {
        LoanStore.createLoan(
            context, db, LoanStore.TYPE_LEND_OUT, "A", new BigDecimal("50.00"), BigDecimal.ZERO, "acc_cred", System.currentTimeMillis() - 1000, 0L, "", true);
        fail("Expected credit account loan adjustment to throw");
      } catch (IllegalArgumentException expected) {
        assertEquals("-100.00", balance(db, "acc_cred"));
      }

      try {
        LoanStore.createLoan(
            context, db, LoanStore.TYPE_LEND_OUT, "B", new BigDecimal("50.00"), BigDecimal.ZERO, "acc_usd", System.currentTimeMillis() - 1000, 0L, "", true);
        fail("Expected USD account loan adjustment to throw");
      } catch (IllegalArgumentException expected) {
        assertEquals("300.00", balance(db, "acc_usd"));
      }

      NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
      ShadowNotificationManager shadowNm = Shadows.shadowOf(nm);
      assertEquals(0, shadowNm.getAllNotifications().size());

      // Lend out 250 -> balance becomes 250.00 < 300.00 threshold -> fires balance alert after commit
      LoanStore.createLoan(
          context, db, LoanStore.TYPE_LEND_OUT, "C", new BigDecimal("250.00"), BigDecimal.ZERO, "acc_cny", System.currentTimeMillis() - 1000, 0L, "", true);
      assertEquals("250.00", balance(db, "acc_cny"));
      assertFalse("Expected balance alert notification after loan commit", shadowNm.getAllNotifications().isEmpty());
    }
  }

  // 9. AnnualFeeStore rejects recycled_accounts and synchronizes ensure()
  @Test
  public void annualFeeStoreRejectsRecycledAccountAndSynchronizesEnsure() throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      insertAccount(db, "cred_trash", "停用卡", "credit", "CNY", "0.00");
      AnnualFeeStore.ensure(db);
      AnnualFeeStore.save(
          context, "cred_trash", "2026-01-01", "Asia/Shanghai", "count", "6", true, false, -1L);
    }

    AccountRecycleBin.moveToTrash(context, "cred_trash");

    // Save fails for recycled credit account
    try {
      AnnualFeeStore.save(
          context, "cred_trash", "2026-01-01", "Asia/Shanghai", "count", "8", true, false, 0L);
      fail("Expected save on recycled account to throw");
    } catch (IllegalArgumentException expected) {
      // Expected
    }

    // Progress fails for recycled credit account
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AnnualFeeStore.Rule rule = AnnualFeeStore.read(db, "cred_trash");
      assertNotNull(rule);
      try {
        AnnualFeeStore.progress(db, rule);
        fail("Expected progress on recycled account to throw");
      } catch (IllegalArgumentException expected) {
        // Expected
      }
    }

    // Read-only DB ensure is safe
    File dbPath = context.getDatabasePath("ledger.db");
    try (SQLiteDatabase ro = SQLiteDatabase.openDatabase(dbPath.getPath(), null, SQLiteDatabase.OPEN_READONLY)) {
      AnnualFeeStore.ensure(ro);
    }

    // Concurrent ensure calls succeed cleanly
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      int threads = 4;
      CountDownLatch start = new CountDownLatch(1);
      CountDownLatch done = new CountDownLatch(threads);
      AtomicReference<Throwable> err = new AtomicReference<>();
      for (int i = 0; i < threads; i++) {
        new Thread(() -> {
          try {
            start.await();
            for (int k = 0; k < 20; k++) {
              AnnualFeeStore.ensure(db);
            }
          } catch (Throwable t) {
            err.compareAndSet(null, t);
          } finally {
            done.countDown();
          }
        }).start();
      }
      start.countDown();
      assertTrue(done.await(10, TimeUnit.SECONDS));
      assertNull(err.get());
    }
  }
}
