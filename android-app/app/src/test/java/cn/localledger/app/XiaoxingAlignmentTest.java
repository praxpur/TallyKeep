package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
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
import org.robolectric.annotation.Config;

/** End-to-end Robolectric test suite covering multi-book, loans, reimbursement, currency, tags/members/extras, reports, and activity smoke checks. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class XiaoxingAlignmentTest {

  private static final String PRIMARY_DB = "ledger.db";
  private static final String RESTORE_DB = "xiaoxing-restore-test.db";

  private Context context;
  private Ledger ledger;

  @Before
  public void setUp() {
    context = RuntimeEnvironment.getApplication();
    resetState();
    ledger = new Ledger(context, PRIMARY_DB);
  }

  @After
  public void tearDown() {
    if (ledger != null) {
      ledger.close();
      ledger = null;
    }
    resetState();
  }

  private void resetState() {
    context.deleteDatabase(PRIMARY_DB);
    context.deleteDatabase(RESTORE_DB);
    context.getSharedPreferences("book_prefs", Context.MODE_PRIVATE).edit().clear().commit();
    context.getSharedPreferences("currency_settings", Context.MODE_PRIVATE).edit().clear().commit();
    CurrencyStore.setBaseCurrency(context, CurrencyStore.DEFAULT_BASE_CURRENCY);
  }

  private void insertAccount(SQLiteDatabase db, String id, String name, String balance) {
    AccountProfiles.ensure(db);
    db.beginTransaction();
    try {
      ContentValues v = new ContentValues();
      v.put("id", id);
      v.put("name", name);
      v.put("account_group", "储蓄卡");
      v.put("bank", "");
      v.put("icon", "");
      v.put("balance", balance);
      v.put("sort_order", 0);
      db.insertOrThrow("asset_accounts", null, v);
      AccountProfiles.save(db, AccountProfiles.values(id, "normal", "", "CNY"));
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  private String readAccountBalance(SQLiteDatabase db, String accountId) {
    try (Cursor c = db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", new String[] {accountId})) {
      assertTrue("Missing account: " + accountId, c.moveToFirst());
      return new BigDecimal(c.getString(0)).setScale(2).toPlainString();
    }
  }

  private JSONObject makeBill(
      String id, String type, String amount, long txTime, String category, String accountId)
      throws JSONException {
    JSONObject bill = new JSONObject();
    bill.put("billId", id);
    bill.put("transactionType", type);
    bill.put("amount", amount);
    bill.put("transactionTime", txTime);
    bill.put("category", category);
    bill.put("isDuplicate", false);
    if (accountId != null && !accountId.isEmpty()) {
      bill.put("accountId", accountId);
      bill.put("accountPostingVersion", 1);
      bill.put("currency", "CNY");
    }
    return bill;
  }

  // 1. BookStore tests
  @Test
  public void bookStoreLifecycleTrashRestoreAndBackup() throws Exception {
    SQLiteDatabase db = ledger.getWritableDatabase();
    BookStore.ensure(db);

    assertEquals(BookStore.DEFAULT_BOOK_ID, BookStore.getActiveBookId(context));
    BookStore.Book defaultBook = BookStore.getActiveBook(context, db);
    assertEquals(BookStore.DEFAULT_BOOK_ID, defaultBook.id);
    assertTrue(defaultBook.isDefault);

    BookStore.Book travel =
        BookStore.create(db, "日本自由行", BookStore.TEMPLATE_TRAVEL, 0xFF00897B, "JPY", "2026年出行");
    assertNotNull(travel);
    assertEquals("日本自由行", travel.name);
    assertEquals(BookStore.TEMPLATE_TRAVEL, travel.templateType);
    assertEquals("JPY", travel.currencyCode);
    assertFalse(travel.isDefault);
    assertFalse(travel.isDeleted);

    BookStore.setActiveBookId(context, travel.id);
    assertEquals(travel.id, BookStore.getActiveBookId(context));
    assertEquals(travel.id, BookStore.getActiveBook(context, db).id);

    JSONObject legacyBill = makeBill("legacy-1", "expenses", "35.00", 1700000000000L, "meals", "");
    JSONObject travelBill =
        makeBill("travel-1", "expenses", "120.00", 1700000010000L, "travel", "")
            .put("bookId", travel.id);
    assertTrue(BookStore.billMatchesBook(legacyBill, BookStore.DEFAULT_BOOK_ID));
    assertFalse(BookStore.billMatchesBook(legacyBill, travel.id));
    assertTrue(BookStore.billMatchesBook(travelBill, travel.id));
    assertFalse(BookStore.billMatchesBook(travelBill, BookStore.DEFAULT_BOOK_ID));

    ledger.insertManualBill(legacyBill);
    ledger.insertManualBill(travelBill);
    Map<String, Integer> counts = BookStore.countBillsByBook(db);
    assertEquals(Integer.valueOf(1), counts.get(BookStore.DEFAULT_BOOK_ID));
    assertEquals(Integer.valueOf(1), counts.get(travel.id));

    assertFalse(BookStore.moveToTrash(db, BookStore.DEFAULT_BOOK_ID));
    assertTrue(BookStore.moveToTrash(db, travel.id));
    assertEquals(1, BookStore.list(db, false).size());
    assertEquals(2, BookStore.list(db, true).size());
    assertTrue(BookStore.getById(db, travel.id).isDeleted);

    // Trashing active book falls back to default book.
    BookStore.Book fallback = BookStore.getActiveBook(context, db);
    assertEquals(BookStore.DEFAULT_BOOK_ID, fallback.id);

    assertTrue(BookStore.restore(db, travel.id));
    assertEquals(2, BookStore.list(db, false).size());
    assertFalse(BookStore.getById(db, travel.id).isDeleted);

    assertTrue(BookStore.update(db, travel.id, "关西旅行", 0xFFE65100, "CNY", "更新备注"));
    assertEquals("关西旅行", BookStore.getById(db, travel.id).name);

    JSONArray exported = BookStore.exportJson(db);
    try (Ledger restoredLedger = new Ledger(context, RESTORE_DB)) {
      SQLiteDatabase rdb = restoredLedger.getWritableDatabase();
      int imported = BookStore.importJson(rdb, exported);
      assertEquals(1, imported); // default_book already seeded, travel book imported
      BookStore.Book importedTravel = BookStore.getById(rdb, travel.id);
      assertNotNull(importedTravel);
      assertEquals("关西旅行", importedTravel.name);
      assertEquals("更新备注", importedTravel.note);
    }

    assertTrue(BookStore.deletePermanently(db, travel.id));
    assertNull(BookStore.getById(db, travel.id));
  }

  // 2. LoanStore tests
  @Test
  public void loanStoreLendBorrowRepaymentSummaryAndBackup() throws Exception {
    SQLiteDatabase db = ledger.getWritableDatabase();
    insertAccount(db, "acc_main", "主卡", "1000.00");

    LoanStore.LoanRecord lendOut =
        LoanStore.createLoan(
            db,
            LoanStore.TYPE_LEND_OUT,
            "张三",
            new BigDecimal("300.00"),
            new BigDecimal("10.00"),
            "acc_main",
            1700000000000L,
            1702592000000L,
            "朋友周转",
            true);
    assertEquals("700.00", readAccountBalance(db, "acc_main"));
    assertEquals(LoanStore.STATUS_OPEN, lendOut.status);

    LoanStore.LoanRecord borrowIn =
        LoanStore.createLoan(
            db,
            LoanStore.TYPE_BORROW_IN,
            "李四",
            new BigDecimal("200.00"),
            BigDecimal.ZERO,
            "acc_main",
            1700000100000L,
            0L,
            "临时借款",
            true);
    assertEquals("900.00", readAccountBalance(db, "acc_main"));

    LoanStore.LoanSummary midSummary = LoanStore.summary(db);
    assertEquals(0, new BigDecimal("300.00").compareTo(midSummary.receivable));
    assertEquals(0, new BigDecimal("200.00").compareTo(midSummary.payable));
    assertEquals(0, new BigDecimal("100.00").compareTo(midSummary.netBalance));
    assertEquals(2, midSummary.openCount);
    assertEquals(0, midSummary.settledCount);

    // Partial repayment on lendOut (100 principal + 5 interest -> +105 to acc_main)
    LoanStore.recordRepayment(
        db,
        lendOut.id,
        new BigDecimal("100.00"),
        new BigDecimal("5.00"),
        "acc_main",
        1700000200000L,
        "先还部分",
        true);
    assertEquals("1005.00", readAccountBalance(db, "acc_main"));
    LoanStore.LoanRecord afterPartial = LoanStore.getLoan(db, lendOut.id);
    assertEquals(LoanStore.STATUS_OPEN, afterPartial.status);
    assertEquals(0, new BigDecimal("200.00").compareTo(afterPartial.remainingAmount));

    // Final repayment settles lendOut (+200 to acc_main)
    LoanStore.recordRepayment(
        db,
        lendOut.id,
        new BigDecimal("200.00"),
        BigDecimal.ZERO,
        "acc_main",
        1700000300000L,
        "结清尾款",
        true);
    assertEquals("1205.00", readAccountBalance(db, "acc_main"));
    LoanStore.LoanRecord afterSettle = LoanStore.getLoan(db, lendOut.id);
    assertTrue(afterSettle.isSettled());
    assertEquals(0, BigDecimal.ZERO.compareTo(afterSettle.remainingAmount));
    assertEquals(2, LoanStore.listRepayments(db, lendOut.id).size());

    LoanStore.LoanSummary finalSummary = LoanStore.summary(db);
    assertEquals(0, BigDecimal.ZERO.compareTo(finalSummary.receivable));
    assertEquals(0, new BigDecimal("200.00").compareTo(finalSummary.payable));
    assertEquals(0, new BigDecimal("-200.00").compareTo(finalSummary.netBalance));
    assertEquals(1, finalSummary.openCount);
    assertEquals(1, finalSummary.settledCount);

    JSONObject exported = LoanStore.exportJson(db);
    try (Ledger restoredLedger = new Ledger(context, RESTORE_DB)) {
      SQLiteDatabase rdb = restoredLedger.getWritableDatabase();
      int[] counts = LoanStore.importJson(rdb, exported);
      assertEquals(2, counts[0]);
      assertEquals(2, counts[1]);
      assertEquals(2, LoanStore.listLoans(rdb, "all", "all").size());
      assertEquals(2, LoanStore.listRepayments(rdb, lendOut.id).size());
    }
  }

  // 3. ReimbursementStore tests
  @Test
  public void reimbursementStorePendingConfirmBatchAndBackup() throws Exception {
    SQLiteDatabase db = ledger.getWritableDatabase();
    insertAccount(db, "acc_bank", "工资卡", "500.00");

    JSONObject bill1 =
        makeBill("rb-1", "expenses", "88.50", 1700000000000L, "transportation", "acc_bank")
            .put("merchant_name", "滴滴出行");
    JSONObject bill2 =
        makeBill("rb-2", "expenses", "111.50", 1700000050000L, "meals", "acc_bank")
            .put("merchant_name", "客户晚餐");
    ledger.insertManualBill(bill1);
    ledger.insertManualBill(bill2);
    // acc_bank balance after 2 expenses: 500 - 88.50 - 111.50 = 300.00
    assertEquals("300.00", readAccountBalance(db, "acc_bank"));

    ReimbursementStore.markPending(db, "rb-1", true);
    ReimbursementStore.markPending(db, "rb-2", true);

    List<ReimbursementStore.ReimburseBill> pending = ReimbursementStore.listBills(db, true);
    assertEquals(2, pending.size());
    assertTrue(ReimbursementStore.listBills(db, false).isEmpty());

    ReimbursementStore.Summary preSummary = ReimbursementStore.summary(db);
    assertEquals(2, preSummary.pendingCount);
    assertEquals(0, new BigDecimal("200.00").compareTo(preSummary.pendingTotal));
    assertEquals(0, preSummary.doneCount);

    String batchId =
        ReimbursementStore.confirmReimburse(
            context,
            db,
            Arrays.asList("rb-1", "rb-2"),
            new BigDecimal("200.00"),
            "acc_bank",
            1700100000000L,
            "11月差旅报销");
    assertNotNull(batchId);
    assertFalse(batchId.isEmpty());
    assertEquals("500.00", readAccountBalance(db, "acc_bank"));

    assertTrue(ReimbursementStore.listBills(db, true).isEmpty());
    List<ReimbursementStore.ReimburseBill> done = ReimbursementStore.listBills(db, false);
    assertEquals(2, done.size());
    for (ReimbursementStore.ReimburseBill rb : done) {
      assertEquals(ReimbursementStore.STATUS_DONE, rb.reimburseStatus);
      assertEquals(batchId, rb.reimburseRecordId);
      assertEquals("acc_bank", rb.reimburseAccountId);
      assertEquals("11月差旅报销", rb.reimburseNote);
    }

    ReimbursementStore.Summary postSummary = ReimbursementStore.summary(db);
    assertEquals(0, postSummary.pendingCount);
    assertEquals(1, postSummary.doneCount);
    assertEquals(0, new BigDecimal("200.00").compareTo(postSummary.doneTotal));

    JSONArray exported = ReimbursementStore.exportJson(db);
    assertEquals(1, exported.length());
    try (Ledger restoredLedger = new Ledger(context, RESTORE_DB)) {
      SQLiteDatabase rdb = restoredLedger.getWritableDatabase();
      assertEquals(1, ReimbursementStore.importJson(rdb, exported));
      assertEquals(1, ReimbursementStore.summary(rdb).doneCount);
      assertEquals(0, new BigDecimal("200.00").compareTo(ReimbursementStore.summary(rdb).doneTotal));
    }
  }

  // 4. CurrencyStore tests
  @Test
  public void currencyStoreSeedingMathSwitchBaseAndBackup() throws Exception {
    SQLiteDatabase db = ledger.getWritableDatabase();
    CurrencyStore.ensure(db);

    List<CurrencyStore.Currency> seeded = CurrencyStore.list(db, false);
    assertTrue("Expected default currencies seeded", seeded.size() >= 10);
    assertNotNull(CurrencyStore.find(db, "CNY"));
    assertNotNull(CurrencyStore.find(db, "USD"));

    CurrencyStore.saveCurrency(db, "USD", "美元", "$", new BigDecimal("7.2000"), true);
    CurrencyStore.saveCurrency(db, "THB", "泰铢", "฿", new BigDecimal("0.2000"), true);

    BigDecimal usdToCny = CurrencyStore.convertToBase(context, db, new BigDecimal("10.00"), "USD");
    assertEquals("72.00", usdToCny.toPlainString());
    BigDecimal cnyToCny = CurrencyStore.convertToBase(context, db, new BigDecimal("55.50"), "CNY");
    assertEquals("55.50", cnyToCny.toPlainString());
    BigDecimal emptyToBase = CurrencyStore.convertToBase(context, db, new BigDecimal("12.34"), "");
    assertEquals("12.34", emptyToBase.toPlainString());

    CurrencyStore.switchBaseCurrency(context, db, "USD");
    assertEquals("USD", CurrencyStore.getBaseCurrency(context));
    assertEquals(0, BigDecimal.ONE.compareTo(CurrencyStore.find(db, "USD").rateToBase));
    // CNY rate becomes 1.0 / 7.2 = 0.138889
    assertEquals("0.138889", CurrencyStore.find(db, "CNY").rateToBase.toPlainString());
    BigDecimal cnyToUsd = CurrencyStore.convertToBase(context, db, new BigDecimal("72.00"), "CNY");
    assertEquals("10.00", cnyToUsd.toPlainString());

    assertTrue(CurrencyStore.deleteCurrency(context, db, "THB"));
    assertNull(CurrencyStore.find(db, "THB"));

    JSONObject exported = CurrencyStore.exportJson(context, db);
    try (Ledger restoredLedger = new Ledger(context, RESTORE_DB)) {
      SQLiteDatabase rdb = restoredLedger.getWritableDatabase();
      // Reset base first to confirm importJson restores it from JSON.
      CurrencyStore.setBaseCurrency(context, "CNY");
      int count = CurrencyStore.importJson(context, rdb, exported);
      assertTrue(count >= 9);
      assertEquals("USD", CurrencyStore.getBaseCurrency(context));
      assertEquals("0.138889", CurrencyStore.find(rdb, "CNY").rateToBase.toPlainString());
    }
  }

  // 5. TagStore, MemberStore, BillExtras tests
  @Test
  public void tagStoreMemberStoreAndBillExtrasCrudAndValidation() throws Exception {
    SQLiteDatabase db = ledger.getWritableDatabase();

    // TagStore CRUD
    String t1 = TagStore.save(db, null, "报销", "差旅", "#2E7D32");
    String t2 = TagStore.save(db, null, "报销", "加班餐", "#EF6C00");
    assertEquals(2, TagStore.list(db).size());
    assertTrue(TagStore.listGroups(db).contains("报销"));

    TagStore.save(db, t2, "报销", "加班晚餐", "#C62828");
    assertEquals("加班晚餐", TagStore.findById(db, t2).name);
    TagStore.reorder(db, Arrays.asList(t2, t1));
    assertEquals(t2, TagStore.list(db).get(0).id);
    TagStore.renameGroup(db, "报销", "公司报销");
    assertEquals("公司报销", TagStore.findById(db, t1).groupName);

    JSONArray exportedTags = TagStore.exportJson(db);
    assertEquals(2, exportedTags.length());

    // MemberStore CRUD
    String m1 = MemberStore.save(db, null, "小明", "本人");
    String m2 = MemberStore.save(db, null, "小红", "配偶");
    assertEquals(2, MemberStore.list(db).size());
    assertEquals("小明（本人）", MemberStore.findById(db, m1).displayLabel());
    MemberStore.reorder(db, Arrays.asList(m2, m1));
    assertEquals(m2, MemberStore.list(db).get(0).id);

    JSONArray exportedMembers = MemberStore.exportJson(db);
    assertEquals(2, exportedMembers.length());

    // BillExtras getters/setters/summary/validation
    JSONObject bill = makeBill("extras-1", "expenses", "150.00", 1700000000000L, "meals", "");
    BillExtras.setTagIds(bill, Arrays.asList(t1, t2));
    BillExtras.setMemberId(bill, m1);
    BillExtras.setLocation(bill, "陆家嘴");
    BillExtras.setPreferentialAmount(bill, "15.00");
    BillExtras.setHandlingFee(bill, "1.50");
    BillExtras.setInterest(bill, "0.00"); // zero normalizes to removed
    BillExtras.setImageAttachments(bill, Arrays.asList("/tmp/a.jpg", "/tmp/b.jpg"));

    assertEquals(Arrays.asList(t1, t2), BillExtras.getTagIds(bill));
    assertEquals(m1, BillExtras.getMemberId(bill));
    assertEquals("陆家嘴", BillExtras.getLocation(bill));
    assertEquals("15.00", BillExtras.getPreferentialAmount(bill));
    assertEquals("1.50", BillExtras.getHandlingFee(bill));
    assertEquals("", BillExtras.getInterest(bill));
    assertEquals(2, BillExtras.getImageAttachments(bill).size());

    BillExtras.validate(bill);
    String summary = BillExtras.formatSummary(db, bill);
    assertTrue(summary.contains("差旅"));
    assertTrue(summary.contains("小明"));
    assertTrue(summary.contains("陆家嘴"));
    assertTrue(summary.contains("15.00"));
    assertTrue(summary.contains("1.50"));
    assertTrue(summary.contains("2张"));

    // Invalid BillExtras JSON triggers JSONException
    JSONObject invalidAmountBill = new JSONObject(bill.toString()).put(BillExtras.KEY_HANDLING_FEE, "-5.00");
    try {
      BillExtras.validate(invalidAmountBill);
      fail("Negative handling fee must fail validation");
    } catch (JSONException expected) {
    }

    JSONObject invalidTagsBill = new JSONObject(bill.toString()).put(BillExtras.KEY_TAGS, "not-an-array");
    try {
      BillExtras.validate(invalidTagsBill);
      fail("Non-array tags must fail validation");
    } catch (JSONException expected) {
    }

    assertTrue(TagStore.delete(db, t2));
    assertTrue(MemberStore.delete(db, m2));
    try (Ledger restoredLedger = new Ledger(context, RESTORE_DB)) {
      SQLiteDatabase rdb = restoredLedger.getWritableDatabase();
      assertEquals(2, TagStore.importJson(rdb, exportedTags));
      assertEquals(2, MemberStore.importJson(rdb, exportedMembers));
    }
  }

  // 6. ReportEngine tests across all 6 dimensions and week/month/year periods
  @Test
  public void reportEngineAllSixDimensionsAndPeriods() throws Exception {
    SQLiteDatabase db = ledger.getWritableDatabase();
    insertAccount(db, "acc_card", "招商银行", "5000.00");
    insertAccount(db, "acc_wallet", "零钱包", "500.00");

    Calendar cal = Calendar.getInstance();
    cal.set(2025, Calendar.JUNE, 18, 12, 0, 0);
    cal.set(Calendar.MILLISECOND, 0);
    long anchor = cal.getTimeInMillis();

    JSONObject b1 =
        makeBill("rep-1", "expenses", "60.00", anchor, "meals", "acc_card")
            .put("tags", new JSONArray(Arrays.asList("工作餐", "报销")))
            .put("member", "本人")
            .put("merchant", "星巴克");
    JSONObject b2 =
        makeBill("rep-2", "expenses", "140.00", anchor + 3600_000L, "shopping", "acc_wallet")
            .put("tags", new JSONArray(Collections.singletonList("日用")))
            .put("member", "配偶")
            .put("merchant", "盒马鲜生");
    JSONObject b3 =
        makeBill("rep-3", "income", "500.00", anchor + 7200_000L, "salary", "acc_card")
            .put("member", "本人")
            .put("merchant", "公司发薪");

    ledger.insertManualBill(b1);
    ledger.insertManualBill(b2);
    ledger.insertManualBill(b3);

    long[] weekRange = ReportEngine.periodRange(ReportEngine.PERIOD_WEEK, anchor);
    long[] monthRange = ReportEngine.periodRange(ReportEngine.PERIOD_MONTH, anchor);
    long[] yearRange = ReportEngine.periodRange(ReportEngine.PERIOD_YEAR, anchor);
    assertTrue(weekRange[1] > weekRange[0]);
    assertTrue(monthRange[1] - monthRange[0] >= 28L * 86400_000L);
    assertTrue(yearRange[1] - yearRange[0] >= 365L * 86400_000L);
    assertTrue(ReportEngine.shiftAnchor(ReportEngine.PERIOD_MONTH, anchor, 1) > anchor);

    // Check week, month, year periods return our bills.
    for (String period :
        new String[] {
          ReportEngine.PERIOD_WEEK, ReportEngine.PERIOD_MONTH, ReportEngine.PERIOD_YEAR
        }) {
      long[] range = ReportEngine.periodRange(period, anchor);
      ReportEngine.ReportResult res =
          ReportEngine.generateFromDb(
              db,
              ReportEngine.DIM_CATEGORY,
              period,
              ReportEngine.MODE_EXPENSE,
              range[0],
              range[1],
              true,
              true);
      assertEquals(0, new BigDecimal("200.00").compareTo(res.totalExpense));
      assertEquals(0, new BigDecimal("500.00").compareTo(res.totalIncome));
      assertEquals(0, new BigDecimal("300.00").compareTo(res.totalNet));
      assertEquals(3, res.totalCount);
    }

    // Check all 6 dimensions on monthRange
    String[] dimensions = {
      ReportEngine.DIM_CATEGORY,
      ReportEngine.DIM_PARENT_CATEGORY,
      ReportEngine.DIM_TAG,
      ReportEngine.DIM_MEMBER,
      ReportEngine.DIM_MERCHANT,
      ReportEngine.DIM_ACCOUNT
    };
    for (String dim : dimensions) {
      ReportEngine.ReportResult res =
          ReportEngine.generate(
              context, dim, ReportEngine.PERIOD_MONTH, ReportEngine.MODE_EXPENSE, monthRange[0], monthRange[1]);
      assertFalse("Dimension produced empty entries: " + dim, res.entries.isEmpty());
      assertEquals(0, new BigDecimal("200.00").compareTo(res.totalExpense));
      Map<String, BigDecimal> byKey = new LinkedHashMap<>();
      for (ReportEngine.BreakdownEntry entry : res.entries) {
        byKey.put(entry.key, entry.amount);
      }
      if (ReportEngine.DIM_CATEGORY.equals(dim)) {
        assertEquals(0, new BigDecimal("140.00").compareTo(byKey.get("shopping")));
        assertEquals(0, new BigDecimal("60.00").compareTo(byKey.get("meals")));
      } else if (ReportEngine.DIM_PARENT_CATEGORY.equals(dim)) {
        assertEquals(0, new BigDecimal("140.00").compareTo(byKey.get("购物消费")));
        assertEquals(0, new BigDecimal("60.00").compareTo(byKey.get("饮食饮品")));
      } else if (ReportEngine.DIM_TAG.equals(dim)) {
        assertEquals(0, new BigDecimal("60.00").compareTo(byKey.get("工作餐")));
        assertEquals(0, new BigDecimal("60.00").compareTo(byKey.get("报销")));
        assertEquals(0, new BigDecimal("140.00").compareTo(byKey.get("日用")));
      } else if (ReportEngine.DIM_MEMBER.equals(dim)) {
        assertEquals(0, new BigDecimal("60.00").compareTo(byKey.get("本人")));
        assertEquals(0, new BigDecimal("140.00").compareTo(byKey.get("配偶")));
      } else if (ReportEngine.DIM_MERCHANT.equals(dim)) {
        assertEquals(0, new BigDecimal("60.00").compareTo(byKey.get("星巴克")));
        assertEquals(0, new BigDecimal("140.00").compareTo(byKey.get("盒马鲜生")));
      } else if (ReportEngine.DIM_ACCOUNT.equals(dim)) {
        assertEquals(0, new BigDecimal("60.00").compareTo(byKey.get("acc_card")));
        assertEquals(0, new BigDecimal("140.00").compareTo(byKey.get("acc_wallet")));
      }
      assertEquals(0, new BigDecimal("200.00").compareTo(res.toStatistics().total));
    }

    // Balance & income modes
    ReportEngine.ReportResult balanceRes =
        ReportEngine.generateFromDb(
            db,
            ReportEngine.DIM_ACCOUNT,
            ReportEngine.PERIOD_MONTH,
            ReportEngine.MODE_BALANCE,
            monthRange[0],
            monthRange[1],
            true,
            true);
    assertEquals(0, new BigDecimal("300.00").compareTo(balanceRes.totalNet));
  }

  // 7. Activity smoke tests for all 14 activities
  @Test
  public void allFourteenActivitiesLaunchWithoutCrashing() {
    List<Class<? extends Activity>> activities =
        Arrays.asList(
            SearchActivity.class,
            ReportListActivity.class,
            LoansActivity.class,
            ReimbursementActivity.class,
            BooksActivity.class,
            CurrenciesActivity.class,
            TagsActivity.class,
            MembersActivity.class,
            AccountChartActivity.class,
            AccountSortActivity.class,
            CategoryManageActivity.class,
            AutoCaptureAdvanced.class,
            ImportManageActivity.class,
            QuickEntryActivity.class);

    for (Class<? extends Activity> clazz : activities) {
      Activity activity = Robolectric.buildActivity(clazz).setup().get();
      try {
        assertNotNull("Content view missing for " + clazz.getSimpleName(),
            activity.findViewById(android.R.id.content));
      } finally {
        activity.finish();
      }
    }
  }
}
