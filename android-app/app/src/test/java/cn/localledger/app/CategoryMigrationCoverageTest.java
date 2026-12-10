package cn.localledger.app;

import static org.junit.Assert.*;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Verifies that changing or deleting a category carries every existing reference along, including
 * credit installment plans and quick-entry shortcuts, and that re-parenting a category lands it at
 * the end of its new sibling group instead of inheriting an old sort slot.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class CategoryMigrationCoverageTest {

  private Context appContext;

  @Before
  public void setUp() {
    appContext = RuntimeEnvironment.getApplication();
    deleteLedgerFiles();
    try (Ledger init = new Ledger(appContext)) {
      init.getWritableDatabase();
    }
  }

  @After
  public void tearDown() {
    deleteLedgerFiles();
  }

  private void deleteLedgerFiles() {
    appContext.deleteDatabase("ledger.db");
    File dbFile = appContext.getDatabasePath("ledger.db");
    if (dbFile != null) {
      new File(dbFile.getPath() + "-wal").delete();
      new File(dbFile.getPath() + "-shm").delete();
      new File(dbFile.getPath() + "-journal").delete();
    }
  }

  private static long now() {
    Calendar cal = Calendar.getInstance();
    cal.set(Calendar.HOUR_OF_DAY, 12);
    cal.set(Calendar.MINUTE, 0);
    cal.set(Calendar.SECOND, 0);
    cal.set(Calendar.MILLISECOND, 0);
    return cal.getTimeInMillis();
  }

  @Test
  public void deletingCategoryMigratesBillsRulesCandidatesInstallmentsAndQuickEntries()
      throws Exception {
    String catId;
    JSONObject seedQuickEntry = new JSONObject();
    try (Ledger db = new Ledger(appContext)) {
      catId = CategoryStore.addCustomCategory(db, "待删测试分类", "expenses", "custom_1");
      SQLiteDatabase w = db.getWritableDatabase();

      db.insertManualBill(
          new JSONObject()
              .put("billId", "mig-coverage-bill")
              .put("transactionType", "expenses")
              .put("amount", "12.00")
              .put("transactionTime", now())
              .put("category", catId)
              .put("bookId", BookStore.DEFAULT_BOOK_ID));

      w.execSQL(
          "INSERT OR REPLACE INTO category_rules(source,merchant,direction,category) "
              + "VALUES('支付宝','迁移覆盖商户','expenses',?)",
          new Object[] {catId});

      w.execSQL(
          "INSERT INTO candidates(id,time,amount,direction,status,source,merchant,category,observed_at) "
              + "VALUES('mig-candidate',1,'9.90','expenses','pending','支付宝','某商户',?,1)",
          new Object[] {catId});

      CreditInstallmentStore.ensure(w);
      JSONObject definition =
          new JSONObject()
              .put("name", "迁移覆盖分期")
              .put("kind", "consume")
              .put("total", "1200.00")
              .put("fee", "0.00")
              .put("count", 12)
              .put("already", 0)
              .put("firstTime", now())
              .put("zone", "Asia/Shanghai")
              .put("feeMode", "monthly")
              .put("remainder", "last")
              .put("includePrincipal", true)
              .put("includeFee", true)
              .put("category", catId)
              .put("feeCategory", catId)
              .put("remarks", "")
              .put("sourceBucket", "");
      w.execSQL(
          "INSERT OR REPLACE INTO credit_installment_plans(id,account_id,definition,created_at) "
              + "VALUES('mig-plan','mig-account',?,1)",
          new Object[] {definition.toString()});

      seedQuickEntry.put("direction", "expenses").put("categoryId", catId).put("amount", "5");
      JSONArray items = new JSONArray();
      items.put(seedQuickEntry);
      appContext
          .getSharedPreferences(QuickEntryActivity.PREFS_NAME, Context.MODE_PRIVATE)
          .edit()
          .putString("items", items.toString())
          .commit();

      CategoryMigration.Impact impact =
          CategoryMigration.inspect(appContext, db.getReadableDatabase(), catId);
      assertEquals("Bill reference must be counted", 1, impact.bills);
      assertEquals("Installment plan reference must be counted", 1, impact.installmentPlans);
      assertTrue(
          "Impact summary must mention installment plans",
          impact.describe().contains("信用分期计划"));

      CategoryStore.deleteCustomCategory(appContext, db, catId, "other");
    }

    try (Ledger db = new Ledger(appContext)) {
      SQLiteDatabase r = db.getReadableDatabase();
      try (Cursor c = r.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {"mig-coverage-bill"})) {
        assertTrue(c.moveToFirst());
        assertEquals("other", new JSONObject(c.getString(0)).getString("category"));
      }
      try (Cursor c =
          r.rawQuery("SELECT category FROM category_rules WHERE merchant=?", new String[] {"迁移覆盖商户"})) {
        assertTrue(c.moveToFirst());
        assertEquals("other", c.getString(0));
      }
      try (Cursor c = r.rawQuery("SELECT category FROM candidates WHERE id=?", new String[] {"mig-candidate"})) {
        assertTrue(c.moveToFirst());
        assertEquals("other", c.getString(0));
      }
      try (Cursor c =
          r.rawQuery(
              "SELECT definition FROM credit_installment_plans WHERE id=?", new String[] {"mig-plan"})) {
        assertTrue(c.moveToFirst());
        JSONObject definition = new JSONObject(c.getString(0));
        assertEquals("other", definition.getString("category"));
        assertEquals("other", definition.getString("feeCategory"));
      }
    }

    JSONArray migratedItems =
        new JSONArray(
            appContext
                .getSharedPreferences(QuickEntryActivity.PREFS_NAME, Context.MODE_PRIVATE)
                .getString("items", "[]"));
    assertEquals("other", migratedItems.getJSONObject(0).getString("categoryId"));
  }

  @Test
  public void reParentedCategoryIsAppendedToTheEndOfItsNewGroup() throws Exception {
    String parentA;
    String parentB;
    String firstChild;
    String movedChild;
    try (Ledger db = new Ledger(appContext)) {
      parentA = CategoryStore.addCustomCategory(db, "父类甲", "expenses", "custom_1");
      parentB = CategoryStore.addCustomCategory(db, "父类乙", "expenses", "custom_1");
      firstChild = CategoryStore.addCustomCategory(db, "子类一", "expenses", "custom_1");
      movedChild = CategoryStore.addCustomCategory(db, "子类二", "expenses", "custom_1");

      SQLiteDatabase w = db.getWritableDatabase();
      CategoryManageActivity.ensure(w);
      // 子类一 already sits under 父类甲.
      w.execSQL(
          "UPDATE category_hierarchy SET parent_id=? WHERE category_id=?", new Object[] {parentA, firstChild});
      CategoryStore.placeAtEndOfGroup(w, firstChild, parentA);

      // 子类二 is dragged out of 父类乙 with an old, very small sort slot.
      w.execSQL(
          "UPDATE category_hierarchy SET parent_id=?, sort_order=1 WHERE category_id=?",
          new Object[] {parentB, movedChild});

      // Re-parent it to 父类甲 the same way the editor and the manage screen do.
      w.execSQL(
          "UPDATE category_hierarchy SET parent_id=? WHERE category_id=?", new Object[] {parentA, movedChild});
      CategoryStore.placeAtEndOfGroup(w, movedChild, parentA);
    }

    try (Ledger db = new Ledger(appContext)) {
      SQLiteDatabase r = db.getReadableDatabase();
      int orderFirst = sortOrder(r, firstChild);
      int orderMoved = sortOrder(r, movedChild);
      assertTrue(
          "Moved category must be ordered after its new sibling, was " + orderMoved + " vs " + orderFirst,
          orderMoved > orderFirst);

      int indexFirst = indexInHierarchy(db, firstChild);
      int indexMoved = indexInHierarchy(db, movedChild);
      assertTrue(
          "Moved category must render after the existing sibling in its new group",
          indexMoved > indexFirst);
    }
  }

  @Test
  public void systemCategoryCustomizationUpdatesDisplayAndResetRestoresDefault() throws Exception {
    try (Ledger db = new Ledger(appContext)) {
      SQLiteDatabase r = db.getReadableDatabase();
      assertFalse(CategoryStore.isSystemCustomized(r, "meals"));

      CategoryStore.updateCategory(db, "meals", "外食聚餐", "income", "custom_2");

      assertTrue(CategoryStore.isSystemCustomized(db.getReadableDatabase(), "meals"));
      Map<String, CategoryStore.Category> lookup = CategoryStore.byId(db.getReadableDatabase());
      assertEquals("外食聚餐", CategoryStore.displayName(lookup, "meals"));
      assertEquals(
          ReferenceCategoryIcon.resource("custom_2", "外食聚餐", true),
          CategoryStore.iconResource(lookup, "meals", true));

      assertTrue(containsCategory(CategoryStore.list(db.getReadableDatabase(), "income"), "meals"));
      assertFalse(containsCategory(CategoryStore.list(db.getReadableDatabase(), "expenses"), "meals"));

      CategoryStore.resetSystemCategory(db, "meals");
      assertFalse(CategoryStore.isSystemCustomized(db.getReadableDatabase(), "meals"));
      lookup = CategoryStore.byId(db.getReadableDatabase());
      assertEquals("餐饮", CategoryStore.displayName(lookup, "meals"));
      assertTrue(containsCategory(CategoryStore.list(db.getReadableDatabase(), "expenses"), "meals"));
      assertFalse(containsCategory(CategoryStore.list(db.getReadableDatabase(), "income"), "meals"));
    }
  }

  @Test
  public void reorderingHiddenAndTrashedCategoriesPropagateToPickersAndBudgets() throws Exception {
    try (Ledger db = new Ledger(appContext)) {
      String customA = CategoryStore.addCustomCategory(db, "自定义排序甲", "expenses", "custom_1");
      String customB = CategoryStore.addCustomCategory(db, "自定义排序乙", "expenses", "custom_2");
      SQLiteDatabase w = db.getWritableDatabase();
      CategoryManageActivity.ensure(w);
      CategoryStore.reorderSiblings(w, Arrays.asList(customB, customA));

      List<CategoryStore.Category> pickerList = CategoryStore.list(w, "expenses");
      int idxA = indexInList(pickerList, customA);
      int idxB = indexInList(pickerList, customB);
      assertTrue(idxB >= 0 && idxA > idxB);

      Map<String, String> budgetCategories = BudgetUiKit.loadCategories(appContext);
      List<String> budgetIds = new ArrayList<>(budgetCategories.keySet());
      assertTrue(budgetIds.indexOf(customB) >= 0 && budgetIds.indexOf(customB) < budgetIds.indexOf(customA));

      w.execSQL("UPDATE category_hierarchy SET is_hidden=1 WHERE category_id=?", new Object[] {customA});
      w.execSQL("UPDATE category_hierarchy SET is_deleted=1 WHERE category_id=?", new Object[] {customB});

      List<CategoryStore.Category> filtered = CategoryStore.list(w, "expenses");
      assertFalse(containsCategory(filtered, customA));
      assertFalse(containsCategory(filtered, customB));
      assertTrue(containsCategory(CategoryStore.all(w), customA));
      assertTrue(containsCategory(CategoryStore.all(w), customB));
    }
  }

  @Test
  public void directionFilteredMigrationAndPreBillsMigrationPreserveOtherDirections() throws Exception {
    String customId;
    long now = System.currentTimeMillis();
    String expPreId;
    String incPreId;
    try (Ledger db = new Ledger(appContext)) {
      customId = CategoryStore.addCustomCategory(db, "双向混合分类", "all", "custom_1");
      CategoryStore.updateCategory(db, "meals", "日常伙食", "expenses", "meals");

      db.insertManualBill(
          new JSONObject()
              .put("billId", "mig-exp-bill")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "15.00")
              .put("transactionTime", now)
              .put("category", customId)
              .put("isDuplicate", false));
      db.insertManualBill(
          new JSONObject()
              .put("billId", "mig-inc-bill")
              .put("type", "manual_bill")
              .put("transactionType", "income")
              .put("amount", "25.00")
              .put("transactionTime", now)
              .put("category", customId)
              .put("isDuplicate", false));

      SQLiteDatabase w = db.getWritableDatabase();
      expPreId =
          PreStore.insert(
              w,
              new JSONObject()
                  .put("billId", "pre-exp-1")
                  .put("transactionType", "expenses")
                  .put("amount", "40.00")
                  .put("transactionTime", now)
                  .put("category", customId));
      incPreId =
          PreStore.insert(
              w,
              new JSONObject()
                  .put("billId", "pre-inc-1")
                  .put("transactionType", "income")
                  .put("amount", "60.00")
                  .put("transactionTime", now)
                  .put("category", customId));

      CategoryMigration.Impact allImpact = CategoryMigration.inspect(appContext, w, customId);
      assertEquals(1, allImpact.expenseBills);
      assertEquals(1, allImpact.incomeBills);
      assertEquals(2, allImpact.preBills);

      CategoryMigration.Impact impact =
          CategoryMigration.inspect(appContext, w, customId, "expenses");
      assertEquals(1, impact.expenseBills);
      assertEquals(0, impact.incomeBills);
      assertEquals(1, impact.preBills);
      assertEquals(2, impact.countForDirection("expenses"));

      CategoryMigration.Result result =
          CategoryMigration.migrate(appContext, w, customId, "meals", "expenses");
      assertEquals(1, result.bills);
      assertEquals(1, result.preBills);

      PreStore.Item migratedPre = PreStore.find(w, expPreId);
      PreStore.Item untouchedPre = PreStore.find(w, incPreId);
      assertNotNull(migratedPre);
      assertNotNull(untouchedPre);
      assertEquals("meals", migratedPre.category);
      assertEquals("日常伙食", migratedPre.categoryName);
      assertEquals(customId, untouchedPre.category);

      try (Cursor c =
          w.rawQuery(
              "SELECT raw FROM bills WHERE id=?", new String[] {"mig-inc-bill"})) {
        assertTrue(c.moveToFirst());
        assertEquals(customId, new JSONObject(c.getString(0)).getString("category"));
      }
    }
  }

  @Test
  public void parentCategoryReportUsesCustomHierarchyOverBuiltinGroups() throws Exception {
    long now = System.currentTimeMillis();
    try (Ledger db = new Ledger(appContext)) {
      String customParent = CategoryStore.addCustomCategory(db, "宠物养育", "expenses", "pet");
      SQLiteDatabase w = db.getWritableDatabase();
      CategoryManageActivity.ensure(w);
      w.execSQL(
          "UPDATE category_hierarchy SET parent_id=? WHERE category_id=?",
          new Object[] {customParent, "meals"});

      db.insertManualBill(
          new JSONObject()
              .put("billId", "rep-parent-bill")
              .put("type", "manual_bill")
              .put("transactionType", "expenses")
              .put("amount", "88.00")
              .put("transactionTime", now)
              .put("category", "meals")
              .put("isDuplicate", false));
    }

    long[] range = ReportEngine.periodRange(ReportEngine.PERIOD_MONTH, now);
    ReportEngine.ReportResult result =
        ReportEngine.generate(
            appContext,
            ReportEngine.DIM_PARENT_CATEGORY,
            ReportEngine.PERIOD_MONTH,
            ReportEngine.MODE_EXPENSE,
            range[0],
            range[1]);
    assertEquals(1, result.entries.size());
    assertEquals("宠物养育", result.entries.get(0).label);
  }

  private static boolean containsCategory(List<CategoryStore.Category> list, String id) {
    return indexInList(list, id) >= 0;
  }

  private static int indexInList(List<CategoryStore.Category> list, String id) {
    for (int i = 0; i < list.size(); i++) {
      if (id.equals(list.get(i).id)) return i;
    }
    return -1;
  }

  private static int sortOrder(SQLiteDatabase db, String categoryId) {
    try (Cursor c =
        db.rawQuery(
            "SELECT sort_order FROM category_hierarchy WHERE category_id=?", new String[] {categoryId})) {
      assertTrue(c.moveToFirst());
      return c.getInt(0);
    }
  }

  private static int indexInHierarchy(Ledger ledger, String categoryId) {
    java.util.List<CategoryStore.Category> all =
        CategoryStore.all(ledger.getReadableDatabase());
    for (int i = 0; i < all.size(); i++) {
      if (categoryId.equals(all.get(i).id)) return i;
    }
    return -1;
  }
}
