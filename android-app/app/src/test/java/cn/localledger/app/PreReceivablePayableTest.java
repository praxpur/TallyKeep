package cn.localledger.app;

import static org.junit.Assert.*;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** 应收应付（PreStore / PreActivity）持久化、批量结算与页面渲染验证。 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class PreReceivablePayableTest {
  private Context context;
  private Ledger ledger;
  private final String database = "pre-test.db";

  @Before
  public void setUp() {
    context = RuntimeEnvironment.getApplication();
    context.deleteDatabase(database);
    ledger = new Ledger(context, database);
    SQLiteDatabase db = ledger.getWritableDatabase();
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS asset_accounts(id TEXT PRIMARY KEY,name TEXT NOT NULL,"
            + "account_group TEXT NOT NULL,bank TEXT NOT NULL,icon TEXT NOT NULL,balance TEXT NOT NULL,"
            + "sort_order INTEGER NOT NULL DEFAULT 0)");
    ContentValues account = new ContentValues();
    account.put("id", "acc");
    account.put("name", "现金");
    account.put("account_group", "资金");
    account.put("bank", "");
    account.put("icon", "");
    account.put("balance", "100.00");
    account.put("sort_order", 0);
    db.insertWithOnConflict("asset_accounts", null, account, SQLiteDatabase.CONFLICT_REPLACE);
  }

  @After
  public void tearDown() {
    if (ledger != null) ledger.close();
    context.deleteDatabase(database);
  }

  private JSONObject draft(String id, String type, String amount, String category) throws Exception {
    return new JSONObject()
        .put("billId", id)
        .put("transactionType", type)
        .put("amount", amount)
        .put("transactionTime", System.currentTimeMillis() - 60000)
        .put("category", category)
        .put("merchant_name", "测试商户")
        .put("remarks", "备注")
        .put("currency", "CNY")
        .put("type", "pre_bill");
  }

  private int billCount(SQLiteDatabase db) {
    try (Cursor c = db.rawQuery("SELECT count(*) FROM bills", null)) {
      c.moveToFirst();
      return c.getInt(0);
    }
  }

  private String balance(SQLiteDatabase db, String id) {
    try (Cursor c = db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", new String[] {id})) {
      assertTrue(c.moveToFirst());
      return c.getString(0);
    }
  }

  @Test
  public void pendingReceivableStaysOutOfBillsAndBalance() throws Exception {
    SQLiteDatabase db = ledger.getWritableDatabase();
    PreStore.insert(db, draft("pre-1", "income", "100.00", "part-timeIncome"));

    List<PreStore.Item> pending = PreStore.list(db, PreStore.KIND_INCOME, "", true);
    assertEquals(1, pending.size());
    assertEquals("100.00", pending.get(0).amount.toPlainString());
    assertEquals("兼职", pending.get(0).categoryName);
    assertEquals(0, billCount(db));
    assertEquals("100.00", balance(db, "acc"));
  }

  @Test
  public void settleSingleWritesBillWithActualAmountAndPostsAccount() throws Exception {
    SQLiteDatabase db = ledger.getWritableDatabase();
    PreStore.insert(db, draft("pre-1", "income", "100.00", "part-timeIncome"));

    PreStore.settle(
        context,
        db,
        Collections.singletonList("pre-1"),
        new BigDecimal("88.00"),
        "acc",
        System.currentTimeMillis() - 1000,
        false);

    assertEquals(1, billCount(db));
    try (Cursor c = db.rawQuery("SELECT id, raw FROM bills", null)) {
      assertTrue(c.moveToFirst());
      JSONObject bill = new JSONObject(c.getString(1));
      assertEquals("income", bill.getString("transactionType"));
      assertEquals("88.00", bill.getString("amount"));
      assertEquals("acc", bill.getString("accountId"));
      assertEquals("pre_settled", bill.getString("type"));
    }
    assertEquals("188.00", balance(db, "acc"));
    assertTrue(PreStore.list(db, PreStore.KIND_INCOME, "", true).isEmpty());
    assertEquals(1, PreStore.list(db, PreStore.KIND_INCOME, "", false).size());
  }

  @Test
  public void settleBatchMergesIntoOneExpenseBill() throws Exception {
    SQLiteDatabase db = ledger.getWritableDatabase();
    PreStore.insert(db, draft("pre-a", "expenses", "30.00", "meals"));
    PreStore.insert(db, draft("pre-b", "expenses", "20.00", "meals"));

    List<String> ids = new ArrayList<>();
    ids.add("pre-a");
    ids.add("pre-b");
    PreStore.settle(context, db, ids, null, "acc", System.currentTimeMillis() - 1000, true);

    assertEquals(1, billCount(db));
    try (Cursor c = db.rawQuery("SELECT raw FROM bills", null)) {
      assertTrue(c.moveToFirst());
      JSONObject bill = new JSONObject(c.getString(0));
      assertEquals("50.00", bill.getString("amount"));
      assertEquals("expenses", bill.getString("transactionType"));
    }
    assertEquals("50.00", balance(db, "acc"));
  }

  @Test
  public void settleBatchWithoutMergeKeepsOneBillPerRecord() throws Exception {
    SQLiteDatabase db = ledger.getWritableDatabase();
    PreStore.insert(db, draft("pre-a", "income", "30.00", "bonus"));
    PreStore.insert(db, draft("pre-b", "income", "20.00", "bonus"));

    List<String> ids = new ArrayList<>();
    ids.add("pre-a");
    ids.add("pre-b");
    PreStore.settle(context, db, ids, null, "", System.currentTimeMillis() - 1000, false);

    assertEquals(2, billCount(db));
    assertEquals("100.00", balance(db, "acc"));
  }

  @Test
  public void batchSettlementRejectsAmountOverrideAndMixedKinds() throws Exception {
    SQLiteDatabase db = ledger.getWritableDatabase();
    PreStore.insert(db, draft("pre-a", "income", "30.00", "bonus"));
    PreStore.insert(db, draft("pre-b", "income", "20.00", "bonus"));
    List<String> ids = new ArrayList<>();
    ids.add("pre-a");
    ids.add("pre-b");
    try {
      PreStore.settle(
          context, db, ids, new BigDecimal("10.00"), "", System.currentTimeMillis() - 1000, false);
      fail("多笔收付款不能改金额");
    } catch (org.json.JSONException expected) {
      assertEquals(0, billCount(db));
    }
  }

  @Test
  public void legacyExpectedIncomeMigratesIntoReceivables() throws Exception {
    context.deleteDatabase(database);
    ledger.close();
    Ledger legacy = new Ledger(context, database);
    SQLiteDatabase db = legacy.getWritableDatabase();
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS expected_income(id TEXT PRIMARY KEY, amount TEXT NOT NULL, "
            + "merchant TEXT NOT NULL, remarks TEXT NOT NULL, created_at INTEGER NOT NULL)");
    ContentValues row = new ContentValues();
    row.put("id", "legacy-1");
    row.put("amount", "2599.00");
    row.put("merchant", "一加13T售出");
    row.put("remarks", "二手交易");
    row.put("created_at", 1700000000000L);
    db.insertOrThrow("expected_income", null, row);

    List<PreStore.Item> pending = PreStore.list(db, PreStore.KIND_INCOME, "", true);
    assertEquals(1, pending.size());
    assertEquals("2599.00", pending.get(0).amount.toPlainString());
    assertEquals("一加13T售出", pending.get(0).merchant);
    try (Cursor c = db.rawQuery("SELECT count(*) FROM expected_income", null)) {
      c.moveToFirst();
      assertEquals(0, c.getInt(0));
    }
    legacy.close();
    ledger = new Ledger(context, database);
  }

  @Test
  public void backupRoundTripKeepsPendingAndSettledRecords() throws Exception {
    SQLiteDatabase db = ledger.getWritableDatabase();
    PreStore.insert(db, draft("pre-1", "income", "100.00", "bonus"));
    PreStore.insert(db, draft("pre-2", "expenses", "55.50", "meals"));
    PreStore.settle(
        context,
        db,
        Collections.singletonList("pre-2"),
        null,
        "acc",
        System.currentTimeMillis() - 1000,
        false);

    org.json.JSONArray exported = PreStore.exportJson(db);
    assertEquals(2, exported.length());
    PreStore.importJson(db, exported);
    assertEquals(2, PreStore.list(db, PreStore.KIND_INCOME, "", false).size()
        + PreStore.list(db, PreStore.KIND_EXPENSE, "", false).size());
  }

  @Test
  public void preActivityShowsBothTabsAndEmptyHints() {
    PreActivity activity = Robolectric.buildActivity(PreActivity.class).setup().get();
    List<String> texts = collectText(activity.findViewById(android.R.id.content));
    assertTrue(texts.contains("应收款"));
    assertTrue(texts.contains("应付款"));
    assertTrue(texts.contains("适用于记录未来应得的收入"));
  }

  private List<String> collectText(View view) {
    List<String> out = new ArrayList<>();
    if (view instanceof TextView) out.add(((TextView) view).getText().toString());
    if (view instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) out.addAll(collectText(group.getChildAt(i)));
    }
    return out;
  }
}
