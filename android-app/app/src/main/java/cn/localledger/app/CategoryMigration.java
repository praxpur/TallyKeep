package cn.localledger.app;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Inspects and atomically migrates category references across bills, recycled bills, candidates,
 * auto-capture drafts, rules, recurring tasks, budgets, quick entries, templates, and settings.
 */
public final class CategoryMigration {
  public static final class Impact {
    public int bills;
    public int expenseBills;
    public int incomeBills;
    public int recycledBills;
    public int candidates;
    public int autoDrafts;
    public int categoryRules;
    public int recurringTasks;
    public int recurringBills;
    public int budgets;
    public int quickEntries;
    public int manualTemplates;
    public int autoDefaults;
    public int importMappings;
    public int reimburseCategories;
    public int installmentPlans;
    public int preBills;

    public int totalCount() {
      return bills
          + recycledBills
          + candidates
          + autoDrafts
          + categoryRules
          + recurringTasks
          + recurringBills
          + budgets
          + quickEntries
          + manualTemplates
          + autoDefaults
          + importMappings
          + reimburseCategories
          + installmentPlans
          + preBills;
    }

    public int countForDirection(String direction) {
      if ("expenses".equals(direction)) {
        return expenseBills
            + candidates
            + autoDrafts
            + categoryRules
            + recurringTasks
            + recurringBills
            + budgets
            + quickEntries
            + manualTemplates
            + autoDefaults
            + reimburseCategories
            + installmentPlans
            + preBills;
      }
      if ("income".equals(direction)) {
        return incomeBills
            + candidates
            + autoDrafts
            + categoryRules
            + recurringTasks
            + recurringBills
            + budgets
            + quickEntries
            + manualTemplates
            + autoDefaults
            + preBills;
      }
      return totalCount();
    }

    public String describe() {
      List<String> parts = new ArrayList<>();
      if (bills > 0) parts.add(bills + " 笔账单");
      if (recycledBills > 0) parts.add(recycledBills + " 笔回收站账单");
      if (budgets > 0) parts.add(budgets + " 项预算");
      if (recurringTasks + recurringBills > 0) {
        parts.add((recurringTasks + recurringBills) + " 项周期任务");
      }
      if (installmentPlans > 0) parts.add(installmentPlans + " 项信用分期计划");
      if (preBills > 0) parts.add(preBills + " 项应收应付");
      if (categoryRules > 0) parts.add(categoryRules + " 条商户规则");
      if (candidates + autoDrafts > 0) parts.add((candidates + autoDrafts) + " 条待确认记录");
      int prefsCount =
          quickEntries + manualTemplates + autoDefaults + importMappings + reimburseCategories;
      if (prefsCount > 0) parts.add(prefsCount + " 项快捷/默认配置");
      return parts.isEmpty() ? "暂无关联账单或配置" : String.join("、", parts);
    }
  }

  public static final class Result {
    public final int bills;
    public final int recycledBills;
    public final int rulesAndPending;
    public final int budgetsAndRecurring;
    public final int preferences;
    public final int installmentPlans;
    public final int preBills;

    Result(
        int bills,
        int recycledBills,
        int rulesAndPending,
        int budgetsAndRecurring,
        int preferences,
        int installmentPlans,
        int preBills) {
      this.bills = bills;
      this.recycledBills = recycledBills;
      this.rulesAndPending = rulesAndPending;
      this.budgetsAndRecurring = budgetsAndRecurring;
      this.preferences = preferences;
      this.installmentPlans = installmentPlans;
      this.preBills = preBills;
    }

    public int total() {
      return bills
          + recycledBills
          + rulesAndPending
          + budgetsAndRecurring
          + preferences
          + installmentPlans
          + preBills;
    }
  }

  private CategoryMigration() {}

  public static Impact inspect(Context context, SQLiteDatabase db, String categoryId) {
    return inspect(context, db, categoryId, "");
  }

  public static Impact inspect(
      Context context, SQLiteDatabase db, String categoryId, String onlyDirection) {
    Impact impact = new Impact();
    if (db == null || categoryId == null || categoryId.trim().isEmpty()) return impact;
    String id = categoryId.trim();
    String dirFilter = normalizeDirFilter(onlyDirection);

    if (tableExists(db, "bills")) {
      try (Cursor c = db.rawQuery("SELECT raw FROM bills", null)) {
        while (c.moveToNext()) {
          try {
            JSONObject bill = new JSONObject(c.getString(0));
            if (id.equals(bill.optString("category"))) {
              String txType = bill.optString("transactionType");
              if (!dirFilter.isEmpty() && !dirFilter.equals(txType)) continue;
              impact.bills++;
              if ("income".equals(txType)) impact.incomeBills++;
              else if ("expenses".equals(txType)) impact.expenseBills++;
            }
          } catch (JSONException ignored) {
          }
        }
      }
    }

    if (tableExists(db, "recycled_bills")) {
      try (Cursor c = db.rawQuery("SELECT raw FROM recycled_bills", null)) {
        while (c.moveToNext()) {
          try {
            JSONObject bill = new JSONObject(c.getString(0));
            if (id.equals(bill.optString("category"))) {
              String txType = bill.optString("transactionType");
              if (!dirFilter.isEmpty() && !dirFilter.equals(txType)) continue;
              impact.recycledBills++;
            }
          } catch (JSONException ignored) {
          }
        }
      }
    }

    impact.candidates = countByCategoryColumn(db, "candidates", "category", id, "direction", dirFilter);
    impact.autoDrafts =
        countByCategoryColumn(db, "auto_drafts", "suggested_category", id, "direction", dirFilter);
    impact.categoryRules =
        countByCategoryColumn(db, "category_rules", "category", id, "direction", dirFilter);
    impact.recurringTasks =
        countByCategoryColumn(db, "recurring_tasks", "category", id, "direction", dirFilter);
    impact.recurringBills =
        countByCategoryColumn(db, "recurring_bills", "category", id, "direction", dirFilter);

    if (tableExists(db, "budget_definitions")) {
      try (Cursor c = db.rawQuery("SELECT kind, category_id FROM budget_definitions", null)) {
        while (c.moveToNext()) {
          String kind = c.getString(0);
          if (!dirFilter.isEmpty() && !dirFilter.equals(kind)) continue;
          if (BudgetStore.splitTokens(c.getString(1)).contains(id)) {
            impact.budgets++;
          }
        }
      }
    }

    impact.installmentPlans = countInstallmentPlans(db, id, dirFilter);
    impact.preBills = countPreBills(db, id, dirFilter);

    if (context != null) {
      inspectPreferences(context, id, dirFilter, impact);
    }
    return impact;
  }

  public static Result migrate(
      Context context, SQLiteDatabase db, String fromId, String toId, String onlyDirection)
      throws JSONException {
    if (db == null) throw new JSONException("数据库不可用");
    String src = fromId == null ? "" : fromId.trim();
    String dst = toId == null ? "" : toId.trim();
    if (src.isEmpty() || dst.isEmpty()) throw new JSONException("原分类与目标分类不能为空");
    if (src.equals(dst)) throw new JSONException("目标分类不能与原分类相同");
    String dirFilter = normalizeDirFilter(onlyDirection);

    int migratedBills = 0;
    int migratedRecycled = 0;
    int migratedRulesPending = 0;
    int migratedBudgetsRecurring = 0;
    int migratedInstallments = 0;
    int migratedPreBills = 0;

    CategoryStore.CategorySnapshot dstSnapshot = CategoryStore.resolveCategorySnapshot(db, dst);

    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      migratedBills = migrateBillTable(db, "bills", src, dst, dirFilter, dstSnapshot);
      if (tableExists(db, "recycled_bills")) {
        migratedRecycled =
            migrateBillTable(db, "recycled_bills", src, dst, dirFilter, dstSnapshot);
      }

      migratedRulesPending +=
          updateCategoryColumn(db, "candidates", "category", src, dst, "direction", dirFilter);
      migratedRulesPending +=
          updateCategoryColumn(
              db, "auto_drafts", "suggested_category", src, dst, "direction", dirFilter);
      migratedRulesPending +=
          updateCategoryColumn(db, "category_rules", "category", src, dst, "direction", dirFilter);

      migratedBudgetsRecurring +=
          updateCategoryColumn(
              db, "recurring_tasks", "category", src, dst, "direction", dirFilter);
      migratedBudgetsRecurring +=
          updateCategoryColumn(
              db, "recurring_bills", "category", src, dst, "direction", dirFilter);

      if (tableExists(db, "budget_definitions")) {
        ArrayList<String> budgetIds = new ArrayList<>();
        ArrayList<String> nextCats = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT id, kind, category_id FROM budget_definitions", null)) {
          while (c.moveToNext()) {
            String kind = c.getString(1);
            if (!dirFilter.isEmpty() && !dirFilter.equals(kind)) continue;
            List<String> tokens = BudgetStore.splitTokens(c.getString(2));
            if (tokens.contains(src)) {
              LinkedHashSet<String> replaced = new LinkedHashSet<>(tokens.size());
              for (String token : tokens) {
                replaced.add(src.equals(token) ? dst : token);
              }
              budgetIds.add(c.getString(0));
              nextCats.add(BudgetStore.joinTokens(new ArrayList<>(replaced)));
            }
          }
        }
        for (int i = 0; i < budgetIds.size(); i++) {
          ContentValues bv = new ContentValues();
          bv.put("category_id", nextCats.get(i));
          migratedBudgetsRecurring +=
              db.update("budget_definitions", bv, "id=?", new String[] {budgetIds.get(i)});
        }
      }

      migratedInstallments = migrateInstallmentPlans(db, src, dst, dirFilter);
      migratedPreBills = migratePreBills(db, src, dst, dirFilter);

      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }

    int migratedPrefs = context != null ? migratePreferences(context, src, dst, dirFilter) : 0;
    return new Result(
        migratedBills,
        migratedRecycled,
        migratedRulesPending,
        migratedBudgetsRecurring,
        migratedPrefs,
        migratedInstallments,
        migratedPreBills);
  }

  /**
   * Rewrites the principal/fee category stored in credit installment plan definitions, so plans
   * created before a category was renamed, deleted, or merged keep posting to a valid category.
   */
  private static int migrateInstallmentPlans(
      SQLiteDatabase db, String src, String dst, String dirFilter) {
    if (!tableExists(db, "credit_installment_plans")) return 0;
    // Installment principal and fees are expense records; income-only migrations leave them alone.
    if ("income".equals(dirFilter)) return 0;

    ArrayList<String> ids = new ArrayList<>();
    ArrayList<String> nextDefinitions = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT id, definition FROM credit_installment_plans", null)) {
      while (c.moveToNext()) {
        try {
          JSONObject def = new JSONObject(c.getString(1));
          boolean changed = false;
          if (src.equals(def.optString("category"))) {
            def.put("category", dst);
            changed = true;
          }
          if (src.equals(def.optString("feeCategory"))) {
            def.put("feeCategory", dst);
            changed = true;
          }
          if (changed) {
            ids.add(c.getString(0));
            nextDefinitions.add(def.toString());
          }
        } catch (JSONException ignored) {
        }
      }
    }
    int count = 0;
    for (int i = 0; i < ids.size(); i++) {
      ContentValues v = new ContentValues();
      v.put("definition", nextDefinitions.get(i));
      count += db.update("credit_installment_plans", v, "id=?", new String[] {ids.get(i)});
    }
    return count;
  }

  private static int countInstallmentPlans(SQLiteDatabase db, String id, String dirFilter) {
    if (!tableExists(db, "credit_installment_plans")) return 0;
    if ("income".equals(dirFilter)) return 0;
    int count = 0;
    try (Cursor c = db.rawQuery("SELECT definition FROM credit_installment_plans", null)) {
      while (c.moveToNext()) {
        try {
          JSONObject def = new JSONObject(c.getString(0));
          if (id.equals(def.optString("category")) || id.equals(def.optString("feeCategory"))) {
            count++;
          }
        } catch (JSONException ignored) {
        }
      }
    }
    return count;
  }

  private static int migratePreBills(
      SQLiteDatabase db, String src, String dst, String dirFilter) {
    if (!tableExists(db, "pre_bills")) return 0;
    ArrayList<String> ids = new ArrayList<>();
    ArrayList<String> nextRaw = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT id, kind, raw FROM pre_bills", null)) {
      while (c.moveToNext()) {
        String kind = c.getString(1);
        if (!dirFilter.isEmpty() && !dirFilter.equals(kind)) continue;
        try {
          JSONObject raw = new JSONObject(c.getString(2));
          if (src.equals(raw.optString("category"))) {
            raw.put("category", dst);
            ids.add(c.getString(0));
            nextRaw.add(raw.toString());
          }
        } catch (JSONException ignored) {
        }
      }
    }
    int count = 0;
    for (int i = 0; i < ids.size(); i++) {
      ContentValues v = new ContentValues();
      v.put("raw", nextRaw.get(i));
      count += db.update("pre_bills", v, "id=?", new String[] {ids.get(i)});
    }
    return count;
  }

  private static int countPreBills(SQLiteDatabase db, String id, String dirFilter) {
    if (!tableExists(db, "pre_bills")) return 0;
    int count = 0;
    try (Cursor c = db.rawQuery("SELECT kind, raw FROM pre_bills", null)) {
      while (c.moveToNext()) {
        String kind = c.getString(0);
        if (!dirFilter.isEmpty() && !dirFilter.equals(kind)) continue;
        try {
          JSONObject raw = new JSONObject(c.getString(1));
          if (id.equals(raw.optString("category"))) count++;
        } catch (JSONException ignored) {
        }
      }
    }
    return count;
  }

  private static int migrateBillTable(
      SQLiteDatabase db,
      String table,
      String src,
      String dst,
      String dirFilter,
      CategoryStore.CategorySnapshot dstSnapshot)
      throws JSONException {
    ArrayList<String> ids = new ArrayList<>();
    ArrayList<String> updatedRaw = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT id, raw FROM " + table, null)) {
      while (c.moveToNext()) {
        JSONObject bill = new JSONObject(c.getString(1));
        String txType = bill.optString("transactionType");
        if (!dirFilter.isEmpty() && !dirFilter.equals(txType)) continue;
        boolean changed = false;
        if (src.equals(bill.optString("category"))) {
          CategoryStore.applyBillCategorySnapshot(bill, dst, dstSnapshot);
          changed = true;
        } else if (dirFilter.isEmpty() && src.equals(bill.optString("parentCategory"))) {
          bill.put("parentCategory", dst);
          if (bill.has("parentCategoryName")) {
            if (dstSnapshot != null && !dstSnapshot.categoryName.isEmpty()) {
              bill.put("parentCategoryName", dstSnapshot.categoryName);
            } else {
              bill.remove("parentCategoryName");
            }
          }
          changed = true;
        }
        if (changed) {
          ids.add(c.getString(0));
          updatedRaw.add(bill.toString());
        }
      }
    }
    int count = 0;
    for (int i = 0; i < ids.size(); i++) {
      ContentValues v = new ContentValues();
      v.put("raw", updatedRaw.get(i));
      count += db.update(table, v, "id=?", new String[] {ids.get(i)});
    }
    return count;
  }

  private static int countByCategoryColumn(
      SQLiteDatabase db,
      String table,
      String col,
      String id,
      String dirCol,
      String dirFilter) {
    if (!tableExists(db, table)) return 0;
    String sql =
        dirFilter.isEmpty()
            ? "SELECT COUNT(*) FROM " + table + " WHERE " + col + "=?"
            : "SELECT COUNT(*) FROM " + table + " WHERE " + col + "=? AND " + dirCol + "=?";
    String[] args = dirFilter.isEmpty() ? new String[] {id} : new String[] {id, dirFilter};
    try (Cursor c = db.rawQuery(sql, args)) {
      return c.moveToFirst() ? c.getInt(0) : 0;
    }
  }

  private static int updateCategoryColumn(
      SQLiteDatabase db,
      String table,
      String col,
      String src,
      String dst,
      String dirCol,
      String dirFilter) {
    if (!tableExists(db, table)) return 0;
    ContentValues v = new ContentValues();
    v.put(col, dst);
    if (dirFilter.isEmpty()) {
      return db.update(table, v, col + "=?", new String[] {src});
    }
    return db.update(table, v, col + "=? AND " + dirCol + "=?", new String[] {src, dirFilter});
  }

  private static void inspectPreferences(
      Context context, String id, String dirFilter, Impact impact) {
    Context app = context.getApplicationContext();

    SharedPreferences quick =
        app.getSharedPreferences(QuickEntryActivity.PREFS_NAME, Context.MODE_PRIVATE);
    try {
      JSONArray arr = new JSONArray(quick.getString("items", "[]"));
      for (int i = 0; i < arr.length(); i++) {
        JSONObject item = arr.optJSONObject(i);
        if (item == null) continue;
        if (!dirFilter.isEmpty() && !dirFilter.equals(item.optString("direction"))) continue;
        if (id.equals(item.optString("categoryId"))) impact.quickEntries++;
      }
    } catch (JSONException ignored) {
    }

    SharedPreferences templates = app.getSharedPreferences("manual_templates", Context.MODE_PRIVATE);
    for (Map.Entry<String, ?> entry : templates.getAll().entrySet()) {
      if (!(entry.getValue() instanceof String)) continue;
      try {
        JSONObject t = new JSONObject((String) entry.getValue());
        int dir = t.optInt("direction", -1);
        if (!matchesTemplateDirection(dir, dirFilter)) continue;
        if (id.equals(t.optString("category"))) impact.manualTemplates++;
      } catch (JSONException ignored) {
      }
    }

    SharedPreferences autoDefaults =
        app.getSharedPreferences("auto_default_types", Context.MODE_PRIVATE);
    for (Map.Entry<String, ?> entry : autoDefaults.getAll().entrySet()) {
      if (!(entry.getValue() instanceof String)) continue;
      if (!matchesAutoDefaultDirection(entry.getKey(), dirFilter)) continue;
      if (id.equals(((String) entry.getValue()).trim())) impact.autoDefaults++;
    }

    if (dirFilter.isEmpty()) {
      SharedPreferences imports =
          app.getSharedPreferences(BillImportMapper.PREFS_NAME, Context.MODE_PRIVATE);
      try {
        JSONObject map = new JSONObject(imports.getString("category_mappings", "{}"));
        Iterator<String> keys = map.keys();
        while (keys.hasNext()) {
          String k = keys.next();
          if (id.equals(map.optString(k))) impact.importMappings++;
        }
      } catch (JSONException ignored) {
      }
    }

    if (dirFilter.isEmpty() || "expenses".equals(dirFilter)) {
      if (ReimbursementSettings.getAutoMarkCategoryIds(app).contains(id)) {
        impact.reimburseCategories++;
      }
    }
  }

  public static int migratePreferences(
      Context context, String src, String dst, String dirFilter) {
    Context app = context.getApplicationContext();
    int total = 0;

    SharedPreferences quick =
        app.getSharedPreferences(QuickEntryActivity.PREFS_NAME, Context.MODE_PRIVATE);
    try {
      JSONArray arr = new JSONArray(quick.getString("items", "[]"));
      boolean changed = false;
      for (int i = 0; i < arr.length(); i++) {
        JSONObject item = arr.optJSONObject(i);
        if (item == null) continue;
        if (!dirFilter.isEmpty() && !dirFilter.equals(item.optString("direction"))) continue;
        if (src.equals(item.optString("categoryId"))) {
          item.put("categoryId", dst);
          changed = true;
          total++;
        }
      }
      if (changed) {
        quick.edit().putString("items", arr.toString()).commit();
      }
    } catch (JSONException ignored) {
    }

    SharedPreferences templates = app.getSharedPreferences("manual_templates", Context.MODE_PRIVATE);
    SharedPreferences.Editor tplEditor = templates.edit();
    boolean tplChanged = false;
    for (Map.Entry<String, ?> entry : templates.getAll().entrySet()) {
      if (!(entry.getValue() instanceof String)) continue;
      try {
        JSONObject t = new JSONObject((String) entry.getValue());
        int dir = t.optInt("direction", -1);
        if (!matchesTemplateDirection(dir, dirFilter)) continue;
        if (src.equals(t.optString("category"))) {
          t.put("category", dst);
          tplEditor.putString(entry.getKey(), t.toString());
          tplChanged = true;
          total++;
        }
      } catch (JSONException ignored) {
      }
    }
    if (tplChanged) tplEditor.commit();

    SharedPreferences autoDefaults =
        app.getSharedPreferences("auto_default_types", Context.MODE_PRIVATE);
    SharedPreferences.Editor autoEditor = autoDefaults.edit();
    boolean autoChanged = false;
    for (Map.Entry<String, ?> entry : autoDefaults.getAll().entrySet()) {
      if (!(entry.getValue() instanceof String)) continue;
      if (!matchesAutoDefaultDirection(entry.getKey(), dirFilter)) continue;
      if (src.equals(((String) entry.getValue()).trim())) {
        autoEditor.putString(entry.getKey(), dst);
        autoChanged = true;
        total++;
      }
    }
    if (autoChanged) autoEditor.commit();

    if (dirFilter.isEmpty()) {
      SharedPreferences imports =
          app.getSharedPreferences(BillImportMapper.PREFS_NAME, Context.MODE_PRIVATE);
      try {
        JSONObject map = new JSONObject(imports.getString("category_mappings", "{}"));
        boolean mapChanged = false;
        Iterator<String> keys = map.keys();
        while (keys.hasNext()) {
          String k = keys.next();
          if (src.equals(map.optString(k))) {
            map.put(k, dst);
            mapChanged = true;
            total++;
          }
        }
        if (mapChanged) {
          imports.edit().putString("category_mappings", map.toString()).commit();
        }
      } catch (JSONException ignored) {
      }
    }

    if (dirFilter.isEmpty() || "expenses".equals(dirFilter)) {
      SharedPreferences reimb =
          app.getSharedPreferences(ReimbursementSettings.PREFS, Context.MODE_PRIVATE);
      Set<String> current = ReimbursementSettings.getAutoMarkCategoryIds(app);
      if (current.contains(src)) {
        Set<String> next = new LinkedHashSet<>();
        for (String item : current) {
          next.add(src.equals(item) ? dst : item);
        }
        JSONArray arr = new JSONArray();
        for (String item : next) arr.put(item);
        reimb
            .edit()
            .putString(ReimbursementSettings.KEY_AUTO_MARK_CATEGORY_IDS, arr.toString())
            .commit();
        total++;
      }
    }

    return total;
  }

  private static boolean matchesAutoDefaultDirection(String key, String dirFilter) {
    if (dirFilter.isEmpty()) return true;
    return key.endsWith("_" + dirFilter) || key.endsWith(":" + dirFilter);
  }

  private static boolean matchesTemplateDirection(int dir, String dirFilter) {
    if (dirFilter.isEmpty()) return dir == 0 || dir == 1;
    if ("expenses".equals(dirFilter)) return dir == 0;
    if ("income".equals(dirFilter)) return dir == 1;
    return false;
  }

  private static String normalizeDirFilter(String dir) {
    if ("expenses".equals(dir) || "income".equals(dir)) return dir;
    return "";
  }

  private static boolean tableExists(SQLiteDatabase db, String name) {
    try (Cursor c =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", new String[] {name})) {
      return c.moveToFirst();
    }
  }
}
