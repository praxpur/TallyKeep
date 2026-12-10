package cn.localledger.app;

import static org.junit.Assert.*;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class Phase2CoreDataTest {
  private static final String LEGACY_DB = "l.db";
  private static final String READONLY_DB = "r.db";
  private static final String CURRENCY_DB = "c.db";
  private static final String BOOK_DB = "b.db";
  private static final String SPLIT_DB = "s.db";
  private static final String IMPORT_DB = "i.db";
  private Context context;

  @Before
  public void setUp() {
    context = RuntimeEnvironment.getApplication();
    cleanupAllDbs();
    CurrencyStore.setBaseCurrency(context, CurrencyStore.DEFAULT_BASE_CURRENCY);
    BookStore.setActiveBookId(context, BookStore.DEFAULT_BOOK_ID);
    context.getSharedPreferences(BillImportMapper.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit();
  }

  @After
  public void tearDown() {
    cleanupAllDbs();
    CurrencyStore.setBaseCurrency(context, CurrencyStore.DEFAULT_BASE_CURRENCY);
    BookStore.setActiveBookId(context, BookStore.DEFAULT_BOOK_ID);
  }

  private void cleanupAllDbs() {
    for (String name : new String[] {
        LEGACY_DB, READONLY_DB, CURRENCY_DB, BOOK_DB, SPLIT_DB, IMPORT_DB, "ledger.db"}) {
      deleteDbFiles(name);
    }
  }

  private void deleteDbFiles(String name) {
    File f = context.getDatabasePath(name);
    context.deleteDatabase(name);
    if (f != null) {
      new File(f.getPath() + "-wal").delete();
      new File(f.getPath() + "-shm").delete();
      new File(f.getPath() + "-journal").delete();
    }
  }

  private static boolean tableExists(SQLiteDatabase db, String table) {
    try (Cursor c = db.rawQuery(
        "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", new String[] {table})) {
      return c.moveToFirst();
    }
  }

  private static boolean indexExists(SQLiteDatabase db, String indexName) {
    try (Cursor c = db.rawQuery(
        "SELECT 1 FROM sqlite_master WHERE type='index' AND name=?", new String[] {indexName})) {
      return c.moveToFirst();
    }
  }

  private JSONObject makeBill(String id, String type, String amount, long time) throws Exception {
    return new JSONObject()
        .put("billId", id)
        .put("transactionType", type)
        .put("amount", amount)
        .put("transactionTime", time)
        .put("category", "meals")
        .put("currency", "CNY")
        .put("isDuplicate", false);
  }

  @Test
  public void moneyValuesRejectsSciAndNegativeZero() {
    for (String bad : new String[] {"1e5", "1E-2", "0e0", "-0", "-0.00"}) {
      try {
        MoneyValues.parse(bad, false);
        fail("Should reject " + bad + " when allowNegative=false");
      } catch (IllegalArgumentException expected) {
      }
    }

    for (String badSci : new String[] {"1e5", "-1E2"}) {
      try {
        MoneyValues.parse(badSci, true);
        fail("Should reject scientific notation " + badSci);
      } catch (IllegalArgumentException expected) {
      }
    }

    BigDecimal normZero = MoneyValues.parse("-0.00", true);
    assertEquals(0, normZero.signum());
    assertEquals("0.00", normZero.toPlainString());
    assertEquals("0", MoneyValues.parse("-0", true).toPlainString());
    assertEquals("-12.34", MoneyValues.parse("-12.34", true).toPlainString());
  }

  @Test
  public void ledgerUpgradeAndOpenEnsureAllTables() {
    File dbPath = context.getDatabasePath(LEGACY_DB);
    dbPath.getParentFile().mkdirs();
    try (SQLiteDatabase legacy = SQLiteDatabase.openOrCreateDatabase(dbPath, null)) {
      legacy.execSQL("CREATE TABLE bills(id TEXT PRIMARY KEY, transaction_time INTEGER NOT NULL, raw TEXT NOT NULL)");
      legacy.execSQL("CREATE TABLE categories(id TEXT PRIMARY KEY, kind TEXT NOT NULL, raw TEXT NOT NULL)");
      legacy.execSQL("CREATE TABLE candidates(id TEXT PRIMARY KEY, time INTEGER NOT NULL, amount TEXT NOT NULL, direction TEXT NOT NULL, status TEXT NOT NULL, source TEXT NOT NULL)");
      legacy.execSQL("CREATE TABLE books(id TEXT PRIMARY KEY, name TEXT NOT NULL)");
      legacy.setVersion(1);
    }

    try (Ledger ledger = new Ledger(context, LEGACY_DB)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      assertTrue(tableExists(db, "currencies"));
      assertTrue(tableExists(db, "bill_tags"));
      assertTrue(tableExists(db, "bill_members"));
      assertTrue(tableExists(db, "category_hierarchy"));
      assertTrue(tableExists(db, "expected_income"));
      assertTrue(tableExists(db, "recycled_bills"));
      assertTrue(tableExists(db, "recycled_accounts"));
      assertTrue(tableExists(db, "auto_drafts"));
      assertTrue(tableExists(db, "recurring_trash"));
      assertTrue(indexExists(db, "bills_transaction_time"));
      assertTrue(indexExists(db, "candidates_source_order"));
      assertTrue(indexExists(db, "candidates_dir_time"));
    }
  }

  @Test
  public void readOnlyDbStoreEnsureAndQueriesSafe() {
    File dbPath = context.getDatabasePath(READONLY_DB);
    dbPath.getParentFile().mkdirs();
    try (SQLiteDatabase empty = SQLiteDatabase.openOrCreateDatabase(dbPath, null)) {
      empty.execSQL("CREATE TABLE dummy(id TEXT PRIMARY KEY)");
    }

    try (SQLiteDatabase ro = SQLiteDatabase.openDatabase(
        dbPath.getPath(), null, SQLiteDatabase.OPEN_READONLY)) {
      assertTrue(ro.isReadOnly());
      BookStore.ensure(ro);
      assertNull(BookStore.getById(ro, BookStore.DEFAULT_BOOK_ID));
      assertTrue(BookStore.list(ro, true).isEmpty());
      assertNotNull(BookStore.getActiveBook(context, ro));

      TagStore.ensure(ro);
      assertTrue(TagStore.list(ro).isEmpty());
      assertEquals(1, TagStore.listGroups(ro).size());
      assertNull(TagStore.findById(ro, "t1"));

      MemberStore.ensure(ro);
      assertTrue(MemberStore.list(ro).isEmpty());
      assertNull(MemberStore.findById(ro, "m1"));

      BillRecycleBin.ensure(ro);
      assertTrue(BillRecycleBin.loadTrashed(ro, null, null).isEmpty());

      CurrencyStore.ensure(ro);
      assertTrue(CurrencyStore.list(ro, false).isEmpty());
      assertNull(CurrencyStore.find(ro, "USD"));
    }
  }

  @Test
  public void currencyStoreRatesLegacyCnyAndRollback()
      throws Exception {
    try (Ledger ledger = new Ledger(context, CURRENCY_DB)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      CurrencyStore.ensure(db);

      try {
        CurrencyStore.saveCurrency(db, "TINY", "微小币", "T", new BigDecimal("0.0000001"), true);
        fail("Tiny positive rate rounding to 0.000000 must be rejected");
      } catch (IllegalArgumentException expected) {
      }

      // Switch base to USD (7.15 CNY); unset currency ("") and null must convert from legacy CNY.
      CurrencyStore.saveCurrency(db, "USD", "美元", "$", new BigDecimal("7.1500"), true);
      CurrencyStore.switchBaseCurrency(context, db, "USD");
      assertEquals("USD", CurrencyStore.getBaseCurrency(context));

      BigDecimal emptyConverted = CurrencyStore.convertToBase(db, new BigDecimal("71.50"), "");
      BigDecimal nullConverted = CurrencyStore.convertToBase(db, new BigDecimal("71.50"), null);
      BigDecimal cnyConverted = CurrencyStore.convertToBase(db, new BigDecimal("71.50"), "CNY");
      assertEquals(cnyConverted, emptyConverted);
      assertEquals(cnyConverted, nullConverted);
      assertEquals("10.00", emptyConverted.toPlainString());

      // CurrencyStore.importJson must validate all entries before mutating SharedPreferences.
      JSONObject badCurrencyBackup = new JSONObject()
          .put("baseCurrency", "EUR")
          .put("currencies", new JSONArray()
              .put(new JSONObject().put("code", "EUR").put("name", "欧元").put("rate_to_base", "1.00"))
              .put(new JSONObject().put("code", "TINY").put("name", "微小").put("rate_to_base", "0.0000001")));
      try {
        CurrencyStore.importJson(context, db, badCurrencyBackup);
        fail("importJson must reject rate rounding to 0.000000");
      } catch (JSONException expected) {
      }
      assertEquals("USD", CurrencyStore.getBaseCurrency(context));

      // Ledger.importData rollback after currency_settings must restore SharedPreferences.
      JSONObject validCurrencySection = new JSONObject()
          .put("baseCurrency", "JPY")
          .put("currencies", new JSONArray()
              .put(new JSONObject().put("code", "JPY").put("name", "日元").put("rate_to_base", "1.00")));
      JSONObject failingFullBackup = new JSONObject()
          .put("bills", new JSONArray())
          .put("currency_settings", validCurrencySection)
          .put("tags", new JSONArray().put("not-an-object"));
      try {
        ledger.importData(failingFullBackup);
        fail("Malformed tags array must abort importData");
      } catch (JSONException expected) {
      }
      assertEquals("USD", CurrencyStore.getBaseCurrency(context));
    }
  }

  @Test
  public void bookStoreDeleteReassignsAndImportFlag()
      throws Exception {
    try (Ledger ledger = new Ledger(context, BOOK_DB)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      BookStore.Book trip = BookStore.create(
          db, "旅途账本", BookStore.TEMPLATE_TRAVEL, 0xFF1E88E5, "CNY", "");

      JSONObject liveBill = makeBill("book-live-1", "expenses", "50.00", 1700000000000L)
          .put("bookId", trip.id);
      ledger.insertManualBill(liveBill);

      JSONObject trashedBill = makeBill("book-trash-1", "expenses", "20.00", 1700000001000L)
          .put("bookId", trip.id);
      ContentValues tv = new ContentValues();
      tv.put("id", "book-trash-1");
      tv.put("transaction_time", 1700000001000L);
      tv.put("raw", trashedBill.toString());
      tv.put("deleted_at", 1700000002000L);
      db.insertOrThrow("recycled_bills", null, tv);

      PreStore.ensure(db);
      ContentValues pv = new ContentValues();
      pv.put("id", "pre-book-1");
      pv.put("kind", PreStore.KIND_INCOME);
      pv.put("amount", "100.00");
      pv.put("expected_at", 1700000000000L);
      pv.put("account_id", "");
      pv.put("book_id", trip.id);
      pv.put("status", PreStore.STATUS_PENDING);
      pv.put("raw", new JSONObject().put("billId", "pre-book-1").put("bookId", trip.id).toString());
      pv.put("created_at", 1700000000000L);
      db.insertOrThrow("pre_bills", null, pv);

      assertTrue(BookStore.deletePermanently(db, trip.id));
      assertNull(BookStore.getById(db, trip.id));

      try (Cursor c = db.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {"book-live-1"})) {
        assertTrue(c.moveToFirst());
        assertEquals(BookStore.DEFAULT_BOOK_ID, new JSONObject(c.getString(0)).getString("bookId"));
      }
      try (Cursor c = db.rawQuery("SELECT raw FROM recycled_bills WHERE id=?", new String[] {"book-trash-1"})) {
        assertTrue(c.moveToFirst());
        assertEquals(BookStore.DEFAULT_BOOK_ID, new JSONObject(c.getString(0)).getString("bookId"));
      }
      try (Cursor c = db.rawQuery("SELECT book_id, raw FROM pre_bills WHERE id=?", new String[] {"pre-book-1"})) {
        assertTrue(c.moveToFirst());
        assertEquals(BookStore.DEFAULT_BOOK_ID, c.getString(0));
        assertEquals(BookStore.DEFAULT_BOOK_ID, new JSONObject(c.getString(1)).getString("bookId"));
      }

      // Importing a non-default book with is_default=true must not lock it from deletion.
      JSONArray importedBooks = new JSONArray().put(new JSONObject()
          .put("id", "book_spoof_default")
          .put("name", "伪默认账本")
          .put("is_default", true)
          .put("is_deleted", false));
      assertEquals(1, BookStore.importJson(db, importedBooks));
      BookStore.Book spoof = BookStore.getById(db, "book_spoof_default");
      assertNotNull(spoof);
      assertFalse(spoof.isDefault);
      assertTrue(BookStore.moveToTrash(db, "book_spoof_default"));
      assertTrue(BookStore.deletePermanently(db, "book_spoof_default"));
    }
  }

  @Test
  public void ledgerCandidateConfirmAndRefundGuards() throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      BookStore.Book sideBook = BookStore.create(
          db, "副账本", BookStore.TEMPLATE_CUSTOM, 0xFF2E7D32, "CNY", "");
      BookStore.setActiveBookId(context, sideBook.id);

      // Candidate normalizes "10" to "10.00" and deduplicates "10.00" in nested transaction.
      db.beginTransaction();
      String cid1;
      try {
        cid1 = ledger.candidate("10", "expenses", "支付成功", "微信", "星巴克",
            new AutoCategory.Suggestion("meals", "rule"));
        assertNotNull(cid1);
        assertNull(ledger.candidate("10.00", "expenses", "支付成功", "微信", "星巴克",
            new AutoCategory.Suggestion("meals", "rule")));
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }

      // Confirm with null category + remember=true must not crash and must populate active bookId.
      ledger.confirm(cid1, null, true);
      try (Cursor c = db.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {cid1})) {
        assertTrue(c.moveToFirst());
        JSONObject confirmed = new JSONObject(c.getString(0));
        assertEquals("other", confirmed.getString("category"));
        assertEquals(sideBook.id, confirmed.getString("bookId"));
        assertEquals("10.00", confirmed.getString("amount"));
      }
      try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM category_rules", null)) {
        assertTrue(c.moveToFirst());
        assertEquals(0, c.getInt(0));
      }

      // Archived refund blocks lowering original amount, moveToTrash, deleteBill, and splitBill.
      JSONObject parent = makeBill("p-arch", "expenses", "100.00", 1700000000000L);
      JSONObject refund = makeBill("r-arch", "income", "40.00", 1700000010000L)
          .put("refundOf", "p-arch");
      ledger.insertManualBill(parent);
      ledger.insertManualBill(refund);
      assertTrue(BillRecycleBin.moveToTrash(context, "r-arch"));

      assertFalse(BillRecycleBin.moveToTrash(context, "p-arch"));
      assertFalse(ledger.deleteBill("p-arch"));
      try {
        ledger.updateBill(new JSONObject(parent.toString()).put("amount", "39.99"));
        fail("Lowering original amount below archived refund must fail");
      } catch (JSONException expected) {
      }
      try {
        BillRelations.splitBill(db, "p-arch", new BigDecimal("50.00"));
        fail("Splitting bill with archived refund must fail");
      } catch (IllegalArgumentException expected) {
      }

      // Ordinary installment bills cannot be moved to trash directly.
      JSONObject installment = makeBill("inst-1", "expenses", "50.00", 1700000020000L)
          .put("installmentPlanId", "plan-1")
          .put("installmentPeriod", 1);
      ledger.insertManualBill(installment);
      assertFalse(BillRecycleBin.moveToTrash(context, "inst-1"));

      // Archived bill with linkedBills blocks deleteBill on its peer.
      JSONObject peerA = makeBill("peer-a", "expenses", "20.00", 1700000030000L);
      ledger.insertManualBill(peerA);
      JSONObject archivedPeerB = makeBill("peer-b", "expenses", "30.00", 1700000040000L)
          .put("linkedBills", new JSONArray().put("peer-a"));
      ContentValues rb = new ContentValues();
      rb.put("id", "peer-b");
      rb.put("transaction_time", 1700000040000L);
      rb.put("raw", archivedPeerB.toString());
      rb.put("deleted_at", 1700000045000L);
      db.insertOrThrow("recycled_bills", null, rb);
      assertFalse(ledger.deleteBill("peer-a"));
    }
  }

  @Test
  public void billRelationsSplitClearsExtrasAmounts() throws Exception {
    try (Ledger ledger = new Ledger(context, SPLIT_DB)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      JSONObject bill = makeBill("split-orig", "expenses", "100.00", 1700000000000L);
      BillExtras.setPreferentialAmount(bill, "10.00");
      BillExtras.setHandlingFee(bill, "2.50");
      BillExtras.setInterest(bill, "1.20");
      BillExtras.setLocation(bill, "咖啡店");
      ledger.insertManualBill(bill);

      String secondId = BillRelations.splitBill(db, "split-orig", new BigDecimal("40.00"));
      assertNotNull(secondId);

      try (Cursor c = db.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {"split-orig"})) {
        assertTrue(c.moveToFirst());
        JSONObject first = new JSONObject(c.getString(0));
        assertEquals("40.00", first.getString("amount"));
        assertEquals("10.00", BillExtras.getPreferentialAmount(first));
        assertEquals("2.50", BillExtras.getHandlingFee(first));
        assertEquals("1.20", BillExtras.getInterest(first));
      }
      try (Cursor c = db.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {secondId})) {
        assertTrue(c.moveToFirst());
        JSONObject second = new JSONObject(c.getString(0));
        assertEquals("60.00", second.getString("amount"));
        assertEquals("", BillExtras.getPreferentialAmount(second));
        assertEquals("", BillExtras.getHandlingFee(second));
        assertEquals("", BillExtras.getInterest(second));
        assertEquals("咖啡店", BillExtras.getLocation(second));
      }
    }
  }

  @Test
  public void billImportMapperDedupBookIdAndSavepoint() throws Exception {
    // 1. importJson preserves mappings even when source JSON keys have whitespace.
    JSONObject mappingBackup = new JSONObject()
        .put("accountMappings", new JSONObject().put(" 零钱 ", "acc_cash"))
        .put("categoryMappings", new JSONObject().put(" 咖啡饮品 ", "meals"));
    assertEquals(2, BillImportMapper.importJson(context, mappingBackup));
    assertEquals("acc_cash", BillImportMapper.resolveAccountId(context, "零钱"));

    try (Ledger ledger = new Ledger(context, IMPORT_DB)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      BookStore.Book workBook = BookStore.create(
          db, "工作账本", BookStore.TEMPLATE_BUSINESS, 0xFF3949AB, "CNY", "");
      BookStore.setActiveBookId(context, workBook.id);

      // Account with invalid 3-decimal balance triggers AccountPosting failure during importParsed,
      // testing per-row SAVEPOINT rollback (bill must NOT be committed when posting fails).
      ContentValues badAcc = new ContentValues();
      badAcc.put("id", "acc_cash");
      badAcc.put("name", "微信零钱");
      badAcc.put("account_group", "钱包");
      badAcc.put("bank", "");
      badAcc.put("icon", "");
      badAcc.put("balance", "100.123");
      badAcc.put("sort_order", 0);
      db.insertOrThrow("asset_accounts", null, badAcc);

      ContentValues goodAcc = new ContentValues();
      goodAcc.put("id", "acc_good");
      goodAcc.put("name", "招行");
      goodAcc.put("account_group", "储蓄卡");
      goodAcc.put("bank", "招商银行");
      goodAcc.put("icon", "");
      goodAcc.put("balance", "500.00");
      goodAcc.put("sort_order", 1);
      db.insertOrThrow("asset_accounts", null, goodAcc);
      BillImportMapper.setAccountMapping(context, "招行储蓄", "acc_good");

      // Insert a recycled bill matching orderNo "ORD_TRASH" to verify recycled_bills dedup.
      JSONObject trashed = makeBill("csv-trash-1", "expenses", "15.00", 1700000000000L)
          .put("orderNumber", "ORD_TRASH");
      ContentValues tr = new ContentValues();
      tr.put("id", "csv-trash-1");
      tr.put("transaction_time", 1700000000000L);
      tr.put("raw", trashed.toString());
      tr.put("deleted_at", 1700000001000L);
      db.insertOrThrow("recycled_bills", null, tr);

      String csv = "微信支付账单明细\n"
          + "交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注\n"
          + "2026-03-01 10:00:00,商户消费,地铁A,车票,支出,¥2.00,招行储蓄,支付成功,ORD_1,M1,\n"
          + "2026-03-01 10:00:00,商户消费,地铁B,车票,支出,¥2.00,招行储蓄,支付成功,ORD_2,M2,\n"
          + "2026-03-01 10:05:00,商户消费,坏账户测试,商品,支出,¥8.00,零钱,支付成功,ORD_BAD,M3,\n"
          + "2026-03-01 10:10:00,商户消费,已删记录,商品,支出,¥15.00,招行储蓄,支付成功,ORD_TRASH,M4,\n";

      BillImportMapper.ParseResult parsed = BillImportMapper.parseCsv(
          context, ledger, new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
      // ORD_1 and ORD_2 share timestamp+amount+direction but have different orderNumbers -> both kept!
      // ORD_TRASH is skipped via recycled_bills.
      assertEquals(3, parsed.newRows.size());
      assertEquals(1, parsed.duplicateRows.size());

      BillImportMapper.ImportResult result = BillImportMapper.importParsed(context, ledger, parsed);
      assertEquals(2, result.imported);
      assertEquals(1, result.failed);

      // Verify ORD_BAD did NOT leave an unposted bill in bills, and ORD_1/ORD_2 have workBook.id.
      try (Cursor c = db.rawQuery("SELECT raw FROM bills", null)) {
        int count = 0;
        while (c.moveToNext()) {
          JSONObject b = new JSONObject(c.getString(0));
          assertNotEquals("ORD_BAD", b.optString("orderNumber"));
          assertEquals(workBook.id, b.getString("bookId"));
          count++;
        }
        assertEquals(2, count);
      }
      try (Cursor c = db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", new String[] {"acc_good"})) {
        assertTrue(c.moveToFirst());
        assertEquals("496.00", c.getString(0));
      }
    }
  }
}
