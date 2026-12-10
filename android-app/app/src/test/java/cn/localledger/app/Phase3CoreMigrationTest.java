package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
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
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

/** Verifies Phase 3 security, transaction, hierarchy, book-isolation, and lifecycle fixes. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class Phase3CoreMigrationTest {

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

  private void resetState() {
    BookStore.setActiveBookId(appContext, BookStore.DEFAULT_BOOK_ID);
    appContext.getSharedPreferences("auto_default_types", Context.MODE_PRIVATE).edit().clear().commit();
    appContext
        .getSharedPreferences(RemarkHistoryHelper.PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .clear()
        .commit();
    File dbFile = appContext.getDatabasePath("ledger.db");
    appContext.deleteDatabase("ledger.db");
    if (dbFile != null) {
      new File(dbFile.getPath() + "-wal").delete();
      new File(dbFile.getPath() + "-shm").delete();
      new File(dbFile.getPath() + "-journal").delete();
    }
    File filesDir = appContext.getFilesDir();
    if (filesDir != null && filesDir.exists()) {
      File[] files = filesDir.listFiles();
      if (files != null) {
        for (File f : files) {
          if (f.getName().startsWith("memory-attachments")) {
            f.delete();
          }
        }
      }
    }
  }

  private static byte[] buildSampleZip() throws IOException {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    try (ZipOutputStream zos = new ZipOutputStream(baos)) {
      zos.putNextEntry(new ZipEntry("DataCenter/sample.txt"));
      zos.write("hello".getBytes(StandardCharsets.UTF_8));
      zos.closeEntry();
    }
    return baos.toByteArray();
  }

  private static TextView findTextView(View root, String exactText) {
    if (root instanceof TextView && exactText.equals(((TextView) root).getText().toString())) {
      return (TextView) root;
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        TextView found = findTextView(group.getChildAt(i), exactText);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static boolean containsCategory(List<CategoryStore.Category> list, String id) {
    for (CategoryStore.Category c : list) {
      if (id.equals(c.id)) return true;
    }
    return false;
  }

  @Test
  public void memZipPathBlocksTraversal() {
    assertNull(MemoryAttachments.zipPath("DataCenter/../secret.txt"));
    assertNull(MemoryAttachments.zipPath("Attachment/sub/.."));
    assertNull(MemoryAttachments.zipPath("MemoryCache/%2e%2e/secret"));
    assertNull(MemoryAttachments.zipPath("/storage/foo/../DataCenter/a.jpg"));
    assertEquals("DataCenter/2026/a.jpg", MemoryAttachments.zipPath("DataCenter/2026/a.jpg"));
    assertEquals(
        "Attachment/img.png",
        MemoryAttachments.zipPath("/storage/emulated/0/Attachment\\img.png"));
  }

  @Test
  public void memImportZipDeadActSafe() throws Exception {
    byte[] zipBytes = buildSampleZip();
    Uri liveUri = Uri.parse("content://cn.localledger.test/mem_live.zip");
    Shadows.shadowOf(appContext.getContentResolver())
        .registerInputStream(liveUri, new ByteArrayInputStream(zipBytes));

    ActivityController<Activity> liveCtrl = Robolectric.buildActivity(Activity.class).setup();
    Activity liveActivity = liveCtrl.get();
    CountDownLatch doneLatch = new CountDownLatch(1);
    MemoryAttachments.importZip(liveActivity, liveUri, doneLatch::countDown);

    long deadline = System.currentTimeMillis() + 5000L;
    while (doneLatch.getCount() > 0 && System.currentTimeMillis() < deadline) {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      Thread.sleep(15);
    }
    assertEquals(0L, doneLatch.getCount());
    File targetZip = new File(liveActivity.getFilesDir(), "memory-attachments.zip");
    assertTrue(targetZip.exists());
    // Duplicate import fails and cleans up its unique temp file.
    Uri dupUri = Uri.parse("content://cn.localledger.test/mem_dup.zip");
    CountDownLatch dupClosed = new CountDownLatch(1);
    Shadows.shadowOf(appContext.getContentResolver())
        .registerInputStream(
            dupUri,
            new FilterInputStream(new ByteArrayInputStream(zipBytes)) {
              @Override
              public void close() throws IOException {
                try {
                  super.close();
                } finally {
                  dupClosed.countDown();
                }
              }
            });
    MemoryAttachments.importZip(liveActivity, dupUri, () -> fail("Duplicate import must not succeed"));
    assertTrue(dupClosed.await(5, TimeUnit.SECONDS));
    Thread.sleep(50);
    Shadows.shadowOf(Looper.getMainLooper()).idle();
    File[] leftovers =
        liveActivity
            .getFilesDir()
            .listFiles((dir, name) -> name.startsWith("memory-attachments-") && name.endsWith(".new"));
    assertTrue(leftovers == null || leftovers.length == 0);
    liveCtrl.pause().stop().destroy();

    // Destroyed mid-flight must not invoke UI callbacks or crash.
    assertTrue(targetZip.delete());
    ActivityController<Activity> dyingCtrl = Robolectric.buildActivity(Activity.class).setup();
    Activity dyingActivity = dyingCtrl.get();
    Uri blockedUri = Uri.parse("content://cn.localledger.test/mem_dying.zip");
    CountDownLatch readStarted = new CountDownLatch(1);
    CountDownLatch allowFinish = new CountDownLatch(1);
    CountDownLatch streamClosed = new CountDownLatch(1);
    InputStream gatedStream =
        new InputStream() {
          private final ByteArrayInputStream inner = new ByteArrayInputStream(zipBytes);

          @Override
          public int read() throws IOException {
            readStarted.countDown();
            try {
              allowFinish.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
            return inner.read();
          }

          @Override
          public int read(byte[] b, int off, int len) throws IOException {
            readStarted.countDown();
            try {
              allowFinish.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
            return inner.read(b, off, len);
          }

          @Override
          public void close() throws IOException {
            try {
              super.close();
            } finally {
              streamClosed.countDown();
            }
          }
        };
    Shadows.shadowOf(appContext.getContentResolver()).registerInputStream(blockedUri, gatedStream);
    int[] deadDoneCount = new int[1];
    MemoryAttachments.importZip(dyingActivity, blockedUri, () -> deadDoneCount[0]++);
    assertTrue(readStarted.await(5, TimeUnit.SECONDS));
    dyingCtrl.pause().stop().destroy();
    allowFinish.countDown();
    assertTrue(streamClosed.await(5, TimeUnit.SECONDS));
    long deadDeadline = System.currentTimeMillis() + 5000L;
    while (!targetZip.exists() && System.currentTimeMillis() < deadDeadline) {
      Thread.sleep(15);
    }
    assertTrue(targetZip.exists());
    Thread.sleep(50);
    Shadows.shadowOf(Looper.getMainLooper()).idle();
    assertEquals(0, deadDoneCount[0]);
  }

  @Test
  public void catMigRefreshesCacheBudgets() throws Exception {
    try (Ledger ledger = new Ledger(appContext)) {
      String oldP = CategoryStore.addCustomCategory(ledger, "旧大类", "expenses", "custom_1");
      String newP = CategoryStore.addCustomCategory(ledger, "新大类", "expenses", "custom_2");
      String oldC = CategoryStore.addCustomCategory(ledger, "旧子类", "expenses", "custom_3", oldP);
      String newC = CategoryStore.addCustomCategory(ledger, "新子类", "expenses", "custom_4", newP);

      SQLiteDatabase db = ledger.getWritableDatabase();
      BudgetStore.ensure(db);
      BillRecycleBin.ensure(db);

      JSONObject bill =
          new JSONObject()
              .put("billId", "cm-b1")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "20.00")
              .put("transactionTime", 1700000000000L)
              .put("category", oldC)
              .put("categoryName", "旧子类")
              .put("parentCategory", oldP)
              .put("parentCategoryName", "旧大类");
      ledger.insertManualBill(bill);

      JSONObject recycled =
          new JSONObject()
              .put("billId", "cm-rb1")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "30.00")
              .put("transactionTime", 1700000001000L)
              .put("category", oldC)
              .put("categoryName", "旧子类")
              .put("parentCategory", oldP)
              .put("parentCategoryName", "旧大类");
      ContentValues rv = new ContentValues();
      rv.put("id", "cm-rb1");
      rv.put("transaction_time", 1700000001000L);
      rv.put("deleted_at", 1700000002000L);
      rv.put("raw", recycled.toString());
      db.insertOrThrow("recycled_bills", null, rv);

      JSONObject parentOnlyBill =
          new JSONObject()
              .put("billId", "cm-b2")
              .put("type", "manual_bill")
              .put("transactionType", "income")
              .put("amount", "50.00")
              .put("transactionTime", 1700000003000L)
              .put("category", "salary")
              .put("categoryName", "工资")
              .put("parentCategory", oldP)
              .put("parentCategoryName", "旧大类");
      ledger.insertManualBill(parentOnlyBill);

      ContentValues bv = new ContentValues();
      bv.put("id", "b-dedup");
      bv.put("month", "2026-03");
      bv.put("name", "餐饮预算");
      bv.put("kind", "expenses");
      bv.put("category_id", oldC + "," + newC);
      bv.put("base_amount", "1000.00");
      db.insertOrThrow("budget_definitions", null, bv);

      appContext
          .getSharedPreferences("auto_default_types", Context.MODE_PRIVATE)
          .edit()
          .putString("com.tencent.mm:expenses", oldC)
          .putString("com.tencent.mm:income", oldC)
          .putString("legacy_expenses", oldC)
          .commit();

      CategoryMigration.Impact impact =
          CategoryMigration.inspect(appContext, db, oldC, "expenses");
      assertEquals(2, impact.autoDefaults);
      assertEquals(1, impact.budgets);

      CategoryMigration.migrate(appContext, db, oldC, newC, "expenses");

      for (String sql :
          new String[] {
            "SELECT raw FROM bills WHERE id='cm-b1'",
            "SELECT raw FROM recycled_bills WHERE id='cm-rb1'"
          }) {
        try (Cursor c = db.rawQuery(sql, null)) {
          assertTrue(c.moveToFirst());
          JSONObject updated = new JSONObject(c.getString(0));
          assertEquals(newC, updated.getString("category"));
          assertEquals("新子类", updated.getString("categoryName"));
          assertEquals(newP, updated.getString("parentCategory"));
          assertEquals("新大类", updated.getString("parentCategoryName"));
        }
      }

      try (Cursor c =
          db.rawQuery("SELECT category_id FROM budget_definitions WHERE id='b-dedup'", null)) {
        assertTrue(c.moveToFirst());
        assertEquals(newC, c.getString(0));
      }

      Map<String, ?> prefs =
          appContext.getSharedPreferences("auto_default_types", Context.MODE_PRIVATE).getAll();
      assertEquals(newC, prefs.get("com.tencent.mm:expenses"));
      assertEquals(newC, prefs.get("legacy_expenses"));
      assertEquals(oldC, prefs.get("com.tencent.mm:income"));

      // Migrating parentCategory refreshes parentCategoryName.
      CategoryMigration.migrate(appContext, db, oldP, newP, "");
      try (Cursor c = db.rawQuery("SELECT raw FROM bills WHERE id='cm-b2'", null)) {
        assertTrue(c.moveToFirst());
        JSONObject updated = new JSONObject(c.getString(0));
        assertEquals(newP, updated.getString("parentCategory"));
        assertEquals("新大类", updated.getString("parentCategoryName"));
      }

      // Migrating to an unknown category clears stale cached name & parent fields.
      CategoryMigration.migrate(appContext, db, newC, "ghost_cat", "expenses");
      try (Cursor c = db.rawQuery("SELECT raw FROM bills WHERE id='cm-b1'", null)) {
        assertTrue(c.moveToFirst());
        JSONObject updated = new JSONObject(c.getString(0));
        assertEquals("ghost_cat", updated.getString("category"));
        assertFalse(updated.has("categoryName"));
        assertFalse(updated.has("parentCategory"));
        assertFalse(updated.has("parentCategoryName"));
      }
    }
  }

  @Test
  public void catStoreBlocksCyclesChains() throws Exception {
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      String p = CategoryStore.addCustomCategory(ledger, "父分类", "expenses", "custom_1");
      String child = CategoryStore.addCustomCategory(ledger, "子分类", "expenses", "custom_2", p);
      String other = CategoryStore.addCustomCategory(ledger, "独立分类", "expenses", "custom_3");

      // Multi-level creation under an existing child must fail cleanly.
      int beforeCount = CategoryStore.all(db).size();
      try {
        CategoryStore.addCustomCategory(ledger, "孙分类", "expenses", "custom_4", child);
        fail("Multi-level category creation must be blocked");
      } catch (JSONException expected) {
        List<CategoryStore.Category> afterFail = CategoryStore.all(db);
        assertEquals(beforeCount, afterFail.size());
        for (CategoryStore.Category cat : afterFail) {
          assertNotEquals("孙分类", cat.name);
        }
      }

      // Self-parent and parent->child cycle must fail via setParentCategory.
      try {
        CategoryStore.setParentCategory(db, child, child);
        fail("Self-parent must be rejected");
      } catch (JSONException expected) {
      }
      try {
        CategoryStore.setParentCategory(db, other, child);
        fail("Attaching under a child must be rejected");
      } catch (JSONException expected) {
      }
      try {
        CategoryStore.setParentCategory(db, p, child);
        fail("Turning a parent into a child cycle must be rejected");
      } catch (JSONException expected) {
      }

      // Corrupted cycle / depth > 1 imported directly into category_hierarchy must not hide items.
      db.execSQL("UPDATE category_hierarchy SET parent_id=? WHERE category_id=?", new Object[] {child, p});
      db.execSQL("UPDATE category_hierarchy SET parent_id=? WHERE category_id=?", new Object[] {child, other});
      List<CategoryStore.Category> resolved = CategoryStore.all(db);
      assertTrue(containsCategory(resolved, p));
      assertTrue(containsCategory(resolved, child));
      assertTrue(containsCategory(resolved, other));
      assertEquals("", CategoryStore.parentName(db, p));
      assertEquals("", CategoryStore.parentName(db, child));
      assertEquals("", CategoryStore.parentName(db, other));

      // normalizeHierarchyOrder sanitizes corrupted links in SQLite.
      CategoryStore.normalizeHierarchyOrder(db);
      try (Cursor cur =
          db.rawQuery(
              "SELECT parent_id FROM category_hierarchy WHERE category_id IN (?,?,?)",
              new String[] {p, child, other})) {
        while (cur.moveToNext()) {
          assertEquals("", cur.getString(0));
        }
      }

      // Valid depth-1 assignment works, then placeAtEndOfGroup rejects a depth-2 rewrite.
      CategoryStore.setParentCategory(db, child, p);
      assertEquals("父分类", CategoryStore.parentName(db, child));
      db.execSQL("UPDATE category_hierarchy SET parent_id=? WHERE category_id=?", new Object[] {child, other});
      CategoryStore.placeAtEndOfGroup(db, other, child);
      assertEquals("", CategoryStore.parentName(db, other));
    }
  }

  @Test
  public void batchBillsUpdatesClearsCache() throws Exception {
    String parentId;
    String childId;
    try (Ledger ledger = new Ledger(appContext)) {
      parentId = CategoryStore.addCustomCategory(ledger, "餐饮大类", "expenses", "custom_1");
      childId = CategoryStore.addCustomCategory(ledger, "精品咖啡", "expenses", "custom_2", parentId);

      JSONObject b1 =
          new JSONObject()
              .put("billId", "bb-1")
              .put("transactionType", "expenses")
              .put("amount", "28.00")
              .put("transactionTime", 1700000000000L)
              .put("category", "other")
              .put("categoryName", "其他")
              .put("parentCategory", "stale_parent")
              .put("parentCategoryName", "旧大类");
      JSONObject b2 =
          new JSONObject()
              .put("billId", "bb-2")
              .put("transactionType", "expenses")
              .put("amount", "16.00")
              .put("transactionTime", 1700000001000L)
              .put("category", childId)
              .put("categoryName", "精品咖啡")
              .put("parentCategory", parentId)
              .put("parentCategoryName", "餐饮大类");
      ledger.insertManualBill(b1);
      ledger.insertManualBill(b2);
    }

    assertEquals(1, BatchBills.applyCategoryUpdate(appContext, Arrays.asList("bb-1"), childId));
    assertEquals(1, BatchBills.applyCategoryUpdate(appContext, Collections.singletonList("bb-2"), "meals"));

    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase rdb = ledger.getReadableDatabase();
      try (Cursor c = rdb.rawQuery("SELECT raw FROM bills WHERE id='bb-1'", null)) {
        assertTrue(c.moveToFirst());
        JSONObject j1 = new JSONObject(c.getString(0));
        assertEquals(childId, j1.getString("category"));
        assertEquals("精品咖啡", j1.getString("categoryName"));
        assertEquals(parentId, j1.getString("parentCategory"));
        assertEquals("餐饮大类", j1.getString("parentCategoryName"));
      }
      try (Cursor c = rdb.rawQuery("SELECT raw FROM bills WHERE id='bb-2'", null)) {
        assertTrue(c.moveToFirst());
        JSONObject j2 = new JSONObject(c.getString(0));
        assertEquals("meals", j2.getString("category"));
        assertEquals("餐饮", j2.getString("categoryName"));
        assertFalse(j2.has("parentCategory"));
        assertFalse(j2.has("parentCategoryName"));
      }
    }
  }

  @Test
  public void remarkHistIsolatesActiveBook() throws Exception {
    String sideBookId;
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      BookStore.Book side =
          BookStore.create(db, "差旅账本", BookStore.TEMPLATE_CUSTOM, 0xFF1565C0, "CNY", "");
      sideBookId = side.id;

      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "rh-d1")
              .put("transactionType", "expenses")
              .put("amount", "12.00")
              .put("transactionTime", 1700000001000L)
              .put("category", "meals")
              .put("remarks", "默认早餐"));
      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "rh-d2")
              .put("transactionType", "expenses")
              .put("amount", "18.00")
              .put("transactionTime", 1700000002000L)
              .put("category", "meals")
              .put("bookId", BookStore.DEFAULT_BOOK_ID)
              .put("remarks", "默认咖啡"));
      ledger.insertManualBill(
          new JSONObject()
              .put("billId", "rh-s1")
              .put("transactionType", "expenses")
              .put("amount", "45.00")
              .put("transactionTime", 1700000003000L)
              .put("category", "transportation")
              .put("bookId", sideBookId)
              .put("remarks", "差旅打车"));
    }

    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase rdb = ledger.getReadableDatabase();
      BookStore.setActiveBookId(appContext, sideBookId);
      assertEquals(
          Collections.singletonList("差旅打车"),
          RemarkHistoryHelper.querySuggestions(appContext, rdb, "", 10));
      assertTrue(RemarkHistoryHelper.isHistorySuggestEnabled(appContext));
      assertEquals(
          Collections.singletonList("差旅打车"),
          RemarkHistoryHelper.querySuggestions(rdb, "差旅", 10));
      assertTrue(RemarkHistoryHelper.querySuggestions(rdb, "默认", 10).isEmpty());

      BookStore.setActiveBookId(appContext, BookStore.DEFAULT_BOOK_ID);
      List<String> defList = RemarkHistoryHelper.querySuggestions(appContext, rdb, "", 10);
      assertEquals(Arrays.asList("默认咖啡", "默认早餐"), defList);
    }
  }

  @Test
  public void importActWorkerSurvivesDestroy() throws Exception {
    String csv =
        "微信支付账单明细\n"
            + "交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注\n"
            + "2026-03-01 12:00:00,商户消费,早餐铺,豆浆,支出,¥5.00,零钱,支付成功,IMP_ORD_1,M1,早餐\n";
    byte[] csvBytes = csv.getBytes(StandardCharsets.UTF_8);

    AtomicReference<Throwable> workerError = new AtomicReference<>();
    Thread.UncaughtExceptionHandler prevHandler = Thread.getDefaultUncaughtExceptionHandler();
    Thread.setDefaultUncaughtExceptionHandler(
        (t, e) -> {
          workerError.compareAndSet(null, e);
          if (prevHandler != null) prevHandler.uncaughtException(t, e);
        });
    try {
      // 1) Destroy during parseCsvUri must not touch closed activity.ledger or crash on UI callback.
      Uri blockedCsvUri = Uri.parse("content://cn.localledger.test/import_blocked.csv");
      CountDownLatch readStarted = new CountDownLatch(1);
      CountDownLatch allowFinish = new CountDownLatch(1);
      CountDownLatch streamClosed = new CountDownLatch(1);
      Shadows.shadowOf(appContext.getContentResolver())
          .registerInputStream(
              blockedCsvUri,
              new InputStream() {
                private final ByteArrayInputStream inner = new ByteArrayInputStream(csvBytes);

                @Override
                public int read() throws IOException {
                  readStarted.countDown();
                  try {
                    allowFinish.await(5, TimeUnit.SECONDS);
                  } catch (InterruptedException ignored) {
                  }
                  return inner.read();
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                  readStarted.countDown();
                  try {
                    allowFinish.await(5, TimeUnit.SECONDS);
                  } catch (InterruptedException ignored) {
                  }
                  return inner.read(b, off, len);
                }

                @Override
                public void close() throws IOException {
                  try {
                    super.close();
                  } finally {
                    streamClosed.countDown();
                  }
                }
              });

      ActivityController<ImportManageActivity> ctrl1 =
          Robolectric.buildActivity(ImportManageActivity.class).setup();
      ctrl1.get().onActivityResult(201, Activity.RESULT_OK, new Intent().setData(blockedCsvUri));
      assertTrue(readStarted.await(5, TimeUnit.SECONDS));
      ctrl1.pause().stop().destroy();
      allowFinish.countDown();
      assertTrue(streamClosed.await(5, TimeUnit.SECONDS));
      Thread.sleep(100);
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertNull("Parse worker must survive Activity destroy", workerError.get());

      // 2) Live parse followed by click-import + immediate destroy persists bill via workerLedger.
      Uri liveCsvUri = Uri.parse("content://cn.localledger.test/import_live.csv");
      Shadows.shadowOf(appContext.getContentResolver())
          .registerInputStream(liveCsvUri, new ByteArrayInputStream(csvBytes));
      ActivityController<ImportManageActivity> ctrl2 =
          Robolectric.buildActivity(ImportManageActivity.class).setup();
      ImportManageActivity act2 = ctrl2.get();
      act2.onActivityResult(201, Activity.RESULT_OK, new Intent().setData(liveCsvUri));

      TextView importBtn = null;
      long deadline = System.currentTimeMillis() + 5000L;
      while (System.currentTimeMillis() < deadline) {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        importBtn = findTextView(act2.findViewById(android.R.id.content), "一键导入 1 笔新账单");
        if (importBtn != null) break;
        Thread.sleep(15);
      }
      assertNotNull("Import preview button must appear", importBtn);
      importBtn.performClick();
      ctrl2.pause().stop().destroy();

      long importDeadline = System.currentTimeMillis() + 5000L;
      int billCount = 0;
      while (System.currentTimeMillis() < importDeadline) {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        try (Ledger check = new Ledger(appContext);
            Cursor c = check.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM bills", null)) {
          if (c.moveToFirst()) billCount = c.getInt(0);
        }
        if (billCount >= 1) break;
        Thread.sleep(60);
      }
      assertEquals(1, billCount);
      assertNull("Import worker must survive Activity destroy", workerError.get());
    } finally {
      Thread.setDefaultUncaughtExceptionHandler(prevHandler);
    }
  }
}
