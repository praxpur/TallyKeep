package cn.localledger.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

/** Unified registry, custom-category persistence, sorting, and migration for bill categories. */
public final class CategoryStore {
  public static final class Category {
    public final String id;
    public final String name;
    public final String direction;
    public final String iconKey;
    public final boolean custom;
    public final int sortOrder;

    public Category(
        String id,
        String name,
        String direction,
        String iconKey,
        boolean custom,
        int sortOrder) {
      this.id = id;
      this.name = name;
      this.direction = direction;
      this.iconKey = iconKey;
      this.custom = custom;
      this.sortOrder = sortOrder;
    }

    public boolean matchesDirection(String filter) {
      if (filter == null || filter.isEmpty() || "all".equals(filter)) return true;
      return "all".equals(direction) || direction.isEmpty() || filter.equals(direction);
    }
  }

  private static final Category[] BUILTIN =
      new Category[] {
        sys("meals", "expenses", 1),
        sys("snacks", "expenses", 2),
        sys("shopping", "expenses", 3),
        sys("transportation", "expenses", 4),
        sys("dailyNecessities", "expenses", 5),
        sys("entertainment", "expenses", 6),
        sys("clothing", "expenses", 7),
        sys("billsPayment", "expenses", 8),
        sys("telecommunication", "expenses", 9),
        sys("digital", "expenses", 10),
        sys("housing", "expenses", 11),
        sys("homeFurnishing", "expenses", 12),
        sys("medical", "expenses", 13),
        sys("education", "expenses", 14),
        sys("sports", "expenses", 15),
        sys("beauty", "expenses", 16),
        sys("makeup", "expenses", 17),
        sys("socialRelations", "expenses", 18),
        sys("tobacco&alcohol", "expenses", 19),
        sys("travel", "expenses", 20),
        sys("pet", "expenses", 21),
        sys("childrearing", "expenses", 22),
        sys("insurance", "expenses", 23),
        sys("investment", "expenses", 24),
        sys("service", "expenses", 25),
        sys("charity", "expenses", 26),
        sys("salary", "income", 101),
        sys("bonus", "income", 102),
        sys("part-timeIncome", "income", 103),
        sys("business", "income", 104),
        sys("financialManagement", "income", 105),
        sys("livingExpenses", "income", 106),
        sys("secondHandTrading", "income", 107),
        sys("transfer", "all", 900),
        sys("other", "all", 9999)
      };

  private static Category sys(String code, String direction, int sortOrder) {
    return new Category(code, CategoryNames.display(code), direction, code, false, sortOrder);
  }

  private CategoryStore() {}

  public static boolean isBuiltin(String id) {
    if (id == null || id.isEmpty()) return false;
    for (Category c : BUILTIN) {
      if (c.id.equals(id)) return true;
    }
    return false;
  }

  public static boolean isSystemCustomized(SQLiteDatabase db, String id) {
    if (db == null || !isBuiltin(id)) return false;
    try (Cursor cur =
        db.rawQuery(
            "SELECT id, raw FROM categories WHERE kind='bills_system_category'", null)) {
      while (cur.moveToNext()) {
        try {
          JSONObject raw = new JSONObject(cur.getString(1));
          if (!raw.optBoolean("userCustomized", false)) continue;
          if (id.equals(resolveSystemKey(cur.getString(0), raw))) return true;
        } catch (JSONException ignored) {
        }
      }
    }
    return false;
  }

  private static String resolveSystemKey(String rowId, JSONObject raw) {
    String explicit = raw.optString("systemCode", "").trim();
    if (!explicit.isEmpty() && isBuiltin(explicit)) return explicit;
    if (isBuiltin(rowId)) return rowId;
    String content = raw.optString("content", "").trim();
    if (isBuiltin(content)) return content;
    return content.isEmpty() ? rowId : content;
  }

  public static List<Category> all(SQLiteDatabase db) {
    LinkedHashMap<String, Category> systemMap = new LinkedHashMap<>();
    for (Category c : BUILTIN) systemMap.put(c.id, c);

    LinkedHashMap<String, Category> customMap = new LinkedHashMap<>();
    Set<String> customizedSysKeys = new HashSet<>();

    if (db != null) {
      try (Cursor cur = db.rawQuery("SELECT id,kind,raw FROM categories ORDER BY kind,id", null)) {
        while (cur.moveToNext()) {
          String rowId = cur.getString(0);
          String kind = cur.getString(1);
          try {
            JSONObject raw = new JSONObject(cur.getString(2));
            String content = raw.optString("content", rowId).trim();
            if (content.isEmpty()) content = rowId;
            String imageId = raw.optString("imageId", "").trim();
            String txType = raw.optString("transactionType", "").trim();
            int sortOrder = raw.optInt("sortOrder", 500);
            if ("bills_system_category".equals(kind)) {
              String sysKey = resolveSystemKey(rowId, raw);
              boolean userCustomized = raw.optBoolean("userCustomized", false);
              if (!userCustomized && customizedSysKeys.contains(sysKey)) {
                continue;
              }
              if (userCustomized) {
                customizedSysKeys.add(sysKey);
              }
              Category existing = systemMap.get(sysKey);
              String mergedDir;
              if (userCustomized && !txType.isEmpty()) {
                mergedDir = txType;
              } else if (existing == null) {
                mergedDir = txType.isEmpty() ? "all" : txType;
              } else {
                mergedDir =
                    (txType.isEmpty() || existing.direction.equals(txType))
                        ? existing.direction
                        : "all";
              }
              String displayOverride = raw.optString("displayName", "").trim();
              String mergedName =
                  !displayOverride.isEmpty() ? displayOverride : CategoryNames.display(content);
              String mergedIcon =
                  !imageId.isEmpty() ? imageId : (existing != null ? existing.iconKey : sysKey);
              int mergedOrder =
                  existing != null && raw.has("sortOrder")
                      ? sortOrder
                      : (existing != null ? existing.sortOrder : sortOrder);
              systemMap.put(
                  sysKey,
                  new Category(sysKey, mergedName, mergedDir, mergedIcon, false, mergedOrder));
            } else {
              String dir = txType.isEmpty() ? "all" : txType;
              String icon = imageId.isEmpty() ? rowId : imageId;
              customMap.put(
                  rowId,
                  new Category(rowId, CategoryNames.display(content), dir, icon, true, sortOrder));
            }
          } catch (JSONException ignored) {
          }
        }
      }
    }

    if (db != null && hasHierarchyTable(db)) {
      LinkedHashMap<String, Category> mergedById = new LinkedHashMap<>(systemMap);
      mergedById.putAll(customMap);

      Map<String, String> parentMap = new HashMap<>();
      Map<String, Integer> orderMap = new HashMap<>();
      Set<String> deletedIds = new HashSet<>();
      try (Cursor cur =
          db.rawQuery(
              "SELECT category_id, parent_id, sort_order, is_deleted FROM category_hierarchy",
              null)) {
        while (cur.moveToNext()) {
          String cid = cur.getString(0);
          parentMap.put(cid, cur.getString(1) == null ? "" : cur.getString(1));
          orderMap.put(cid, cur.getInt(2));
          if (cur.getInt(3) != 0) deletedIds.add(cid);
        }
      }

      if (!orderMap.isEmpty()) {
        ArrayList<Category> topLevel = new ArrayList<>();
        Map<String, List<Category>> childrenMap = new HashMap<>();
        Set<String> validIds = mergedById.keySet();
        for (Category c : mergedById.values()) {
          Integer hOrder = orderMap.get(c.id);
          Category resolved =
              hOrder != null
                  ? new Category(c.id, c.name, c.direction, c.iconKey, c.custom, hOrder)
                  : c;
          String parentId = resolveTopLevelParentId(c.id, parentMap, validIds, deletedIds);
          if (parentId.isEmpty()) {
            topLevel.add(resolved);
          } else {
            childrenMap.computeIfAbsent(parentId, k -> new ArrayList<>()).add(resolved);
          }
        }

        topLevel.sort(CategoryStore::compareCategories);
        for (List<Category> kids : childrenMap.values()) {
          kids.sort(CategoryStore::compareCategories);
        }

        ArrayList<Category> result = new ArrayList<>(mergedById.size());
        for (Category parent : topLevel) {
          result.add(parent);
          List<Category> kids = childrenMap.get(parent.id);
          if (kids != null) result.addAll(kids);
        }
        return result;
      }
    }

    ArrayList<Category> systemWithoutOther = new ArrayList<>();
    Category other = null;
    for (Category c : systemMap.values()) {
      if ("other".equals(c.id)) other = c;
      else systemWithoutOther.add(c);
    }
    ArrayList<Category> customList = new ArrayList<>(customMap.values());
    systemWithoutOther.sort(CategoryStore::compareCategories);
    customList.sort(CategoryStore::compareCategories);

    ArrayList<Category> result =
        new ArrayList<>(systemWithoutOther.size() + customList.size() + 1);
    result.addAll(systemWithoutOther);
    result.addAll(customList);
    if (other != null) result.add(other);
    return result;
  }

  private static int compareCategories(Category a, Category b) {
    int cmp = Integer.compare(a.sortOrder, b.sortOrder);
    if (cmp != 0) return cmp;
    if ("other".equals(a.id) != "other".equals(b.id)) {
      return "other".equals(a.id) ? 1 : -1;
    }
    return a.name.compareTo(b.name);
  }

  private static boolean hasHierarchyTable(SQLiteDatabase db) {
    try (Cursor c =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='category_hierarchy'",
            null)) {
      return c.moveToFirst();
    }
  }

  public static List<Category> list(SQLiteDatabase db, String directionFilter) {
    List<Category> all = all(db);
    boolean filterDir =
        directionFilter != null
            && !directionFilter.isEmpty()
            && !"all".equals(directionFilter);
    ArrayList<Category> filtered = new ArrayList<>();
    for (Category c : all) {
      if (db != null && CategoryManageActivity.isHidden(db, c.id)) continue;
      if (!filterDir || c.matchesDirection(directionFilter)) {
        filtered.add(c);
      }
    }
    return filtered;
  }

  private static boolean hasValidDirectParent(
      String id, Map<String, String> parentMap, Set<String> validIds, Set<String> deletedIds) {
    if (id == null || id.isEmpty()) return false;
    String parentId = parentMap.getOrDefault(id, "").trim();
    return !parentId.isEmpty()
        && !parentId.equals(id)
        && validIds.contains(parentId)
        && !deletedIds.contains(parentId);
  }

  private static String resolveTopLevelParentId(
      String id, Map<String, String> parentMap, Set<String> validIds, Set<String> deletedIds) {
    if (!hasValidDirectParent(id, parentMap, validIds, deletedIds)) return "";
    String parentId = parentMap.getOrDefault(id, "").trim();
    if (hasValidDirectParent(parentId, parentMap, validIds, deletedIds)) {
      return "";
    }
    return parentId;
  }

  private static void loadHierarchyState(
      SQLiteDatabase db, Map<String, String> parentMap, Set<String> deletedIds) {
    if (db == null || !hasHierarchyTable(db)) return;
    try (Cursor cur =
        db.rawQuery("SELECT category_id, parent_id, is_deleted FROM category_hierarchy", null)) {
      while (cur.moveToNext()) {
        String cid = cur.getString(0);
        if (cid == null || cid.isEmpty()) continue;
        String pid = cur.getString(1) == null ? "" : cur.getString(1).trim();
        parentMap.put(cid, pid);
        if (cur.getInt(2) != 0) deletedIds.add(cid);
      }
    }
  }

  private static Set<String> collectKnownCategoryIds(SQLiteDatabase db) {
    Set<String> ids = new HashSet<>();
    for (Category c : BUILTIN) {
      ids.add(c.id);
    }
    if (db == null) return ids;
    try (Cursor cur = db.rawQuery("SELECT id, kind, raw FROM categories", null)) {
      while (cur.moveToNext()) {
        String rowId = cur.getString(0);
        String kind = cur.getString(1);
        if ("bills_system_category".equals(kind)) {
          try {
            ids.add(resolveSystemKey(rowId, new JSONObject(cur.getString(2))));
          } catch (JSONException ignored) {
            ids.add(rowId);
          }
        } else if (rowId != null && !rowId.isEmpty()) {
          ids.add(rowId);
        }
      }
    }
    return ids;
  }

  static final class CategorySnapshot {
    final String categoryName;
    final String parentId;
    final String parentName;

    CategorySnapshot(String categoryName, String parentId, String parentName) {
      this.categoryName = categoryName;
      this.parentId = parentId;
      this.parentName = parentName;
    }
  }

  static CategorySnapshot resolveCategorySnapshot(SQLiteDatabase db, String categoryId) {
    if (db == null || categoryId == null || categoryId.trim().isEmpty()) return null;
    String cleanId = categoryId.trim();
    Map<String, Category> lookup = byId(db);
    Category cat = lookup.get(cleanId);
    if (cat == null) return null;

    String parentId = "";
    String parentDisplay = "";
    if (hasHierarchyTable(db)) {
      Map<String, String> parentMap = new HashMap<>();
      Set<String> deletedIds = new HashSet<>();
      loadHierarchyState(db, parentMap, deletedIds);
      if (!deletedIds.contains(cleanId)) {
        parentId = resolveTopLevelParentId(cleanId, parentMap, lookup.keySet(), deletedIds);
        if (!parentId.isEmpty()) {
          parentDisplay = displayName(lookup, parentId);
        }
      }
    }
    return new CategorySnapshot(cat.name, parentId, parentDisplay);
  }

  static void applyBillCategorySnapshot(
      JSONObject bill, String targetCategoryId, CategorySnapshot snapshot) throws JSONException {
    bill.put("category", targetCategoryId);
    if (snapshot != null && !snapshot.categoryName.isEmpty()) {
      if (bill.has("categoryName")) {
        bill.put("categoryName", snapshot.categoryName);
      }
    } else {
      bill.remove("categoryName");
    }
    if (snapshot != null && !snapshot.parentId.isEmpty()) {
      if (bill.has("parentCategory")) {
        bill.put("parentCategory", snapshot.parentId);
      }
      if (bill.has("parentCategoryName")) {
        if (!snapshot.parentName.isEmpty()) {
          bill.put("parentCategoryName", snapshot.parentName);
        } else {
          bill.remove("parentCategoryName");
        }
      }
    } else {
      bill.remove("parentCategory");
      bill.remove("parentCategoryName");
    }
  }

  /** Returns the parent category display name (大类), or empty string if top-level/unset. */
  public static String parentName(SQLiteDatabase db, String categoryId) {
    if (db == null || categoryId == null || categoryId.isEmpty()) return "";
    CategorySnapshot snap = resolveCategorySnapshot(db, categoryId);
    return snap != null ? snap.parentName : "";
  }

  public static Map<String, Category> byId(SQLiteDatabase db) {
    LinkedHashMap<String, Category> map = new LinkedHashMap<>();
    for (Category c : all(db)) {
      map.put(c.id, c);
    }
    return map;
  }

  public static String displayName(Map<String, Category> lookup, String codeOrName) {
    if (codeOrName == null || codeOrName.isEmpty()) return CategoryNames.display("other");
    if (lookup != null) {
      Category found = lookup.get(codeOrName);
      if (found != null) return found.name;
    }
    return CategoryNames.display(codeOrName);
  }

  public static int iconResource(Map<String, Category> lookup, String codeOrName, boolean income) {
    if (lookup != null && codeOrName != null) {
      Category found = lookup.get(codeOrName);
      if (found != null) {
        return ReferenceCategoryIcon.resource(found.iconKey, found.name, income);
      }
    }
    return ReferenceCategoryIcon.resource(codeOrName, CategoryNames.display(codeOrName), income);
  }

  public static String addCustomCategory(
      Ledger ledger, String name, String direction, String iconKey) throws JSONException {
    return addCustomCategory(ledger, name, direction, iconKey, "");
  }

  /**
   * Atomically creates a custom category, optionally attaching it under a valid top-level parent
   * category (blocking self-cycles and multi-level chains with depth &gt; 1).
   */
  public static String addCustomCategory(
      Ledger ledger, String name, String direction, String iconKey, String parentId)
      throws JSONException {
    String trimmed = name == null ? "" : name.trim();
    if (trimmed.isEmpty()) throw new JSONException("分类名称不能为空");
    if (trimmed.length() > 20) throw new JSONException("分类名称最多 20 个字");
    String normDir = normalizeDirection(direction);
    String normIcon = (iconKey == null || iconKey.trim().isEmpty()) ? "custom_1" : iconKey.trim();
    String cleanParent = parentId == null ? "" : parentId.trim();

    SQLiteDatabase db = ledger.getWritableDatabase();
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      ensureUniqueName(db, trimmed, normDir, null);
      if (!cleanParent.isEmpty()) {
        validateParentCandidate(db, "", cleanParent);
      }

      int sortOrder = allocateSortOrderBeforeOther(db);
      String id = "local:" + UUID.randomUUID();
      JSONObject o = new JSONObject();
      o.put("categoryId", id);
      o.put("content", trimmed);
      o.put("imageId", normIcon);
      o.put("transactionType", normDir);
      o.put("sortOrder", sortOrder);
      o.put("source", 1);
      o.put("createTime", System.currentTimeMillis());

      ContentValues v = new ContentValues();
      v.put("id", id);
      v.put("kind", "bills_category");
      v.put("raw", o.toString());
      db.insertOrThrow("categories", null, v);

      if (!cleanParent.isEmpty() && !hasHierarchyTable(db)) {
        CategoryManageActivity.ensure(db);
      }
      if (hasHierarchyTable(db)) {
        ContentValues hv = new ContentValues();
        hv.put("category_id", id);
        hv.put("parent_id", cleanParent);
        hv.put("sort_order", sortOrder);
        hv.put("is_hidden", 0);
        hv.put("is_deleted", 0);
        hv.put("deleted_at", 0);
        db.insertWithOnConflict("category_hierarchy", null, hv, SQLiteDatabase.CONFLICT_REPLACE);
        if (!cleanParent.isEmpty()) {
          placeAtEndOfGroup(db, id, cleanParent);
        }
      }
      if (ownTx) db.setTransactionSuccessful();
      return id;
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  /**
   * Assigns {@code parentId} (or empty string for top-level) to {@code categoryId} in a
   * transaction, rejecting self-references, cycles, and chains deeper than one child level.
   */
  public static void setParentCategory(SQLiteDatabase db, String categoryId, String parentId)
      throws JSONException {
    if (db == null || db.isReadOnly()) throw new JSONException("数据库不可写入");
    String cleanId = categoryId == null ? "" : categoryId.trim();
    if (cleanId.isEmpty()) throw new JSONException("无效分类标识");
    String cleanParent = parentId == null ? "" : parentId.trim();

    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      Set<String> validIds = collectKnownCategoryIds(db);
      if (!validIds.contains(cleanId)) throw new JSONException("分类不存在");
      CategoryManageActivity.ensure(db);

      Map<String, String> parentMap = new HashMap<>();
      Set<String> deletedIds = new HashSet<>();
      loadHierarchyState(db, parentMap, deletedIds);
      String currentParent = parentMap.getOrDefault(cleanId, "").trim();

      if (!cleanParent.isEmpty()) {
        validateParentCandidate(db, cleanId, cleanParent, parentMap, validIds, deletedIds);
        for (Map.Entry<String, String> entry : parentMap.entrySet()) {
          String childId = entry.getKey();
          if (!cleanId.equals(childId)
              && cleanId.equals(entry.getValue())
              && validIds.contains(childId)
              && !deletedIds.contains(childId)) {
            throw new JSONException("该分类已包含子分类，不能再设为其他分类的子分类");
          }
        }
      }

      ContentValues v = new ContentValues();
      v.put("parent_id", cleanParent);
      db.update("category_hierarchy", v, "category_id=?", new String[] {cleanId});
      if (!cleanParent.equals(currentParent)) {
        placeAtEndOfGroup(db, cleanId, cleanParent);
      }
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  private static void validateParentCandidate(
      SQLiteDatabase db, String categoryId, String parentId) throws JSONException {
    Set<String> validIds = collectKnownCategoryIds(db);
    Map<String, String> parentMap = new HashMap<>();
    Set<String> deletedIds = new HashSet<>();
    loadHierarchyState(db, parentMap, deletedIds);
    validateParentCandidate(db, categoryId, parentId, parentMap, validIds, deletedIds);
  }

  private static void validateParentCandidate(
      SQLiteDatabase db,
      String categoryId,
      String parentId,
      Map<String, String> parentMap,
      Set<String> validIds,
      Set<String> deletedIds)
      throws JSONException {
    if (parentId.isEmpty()) return;
    if (parentId.equals(categoryId)) {
      throw new JSONException("不能将分类设为自己的子分类");
    }
    if (!validIds.contains(parentId) || deletedIds.contains(parentId)) {
      throw new JSONException("目标大类不存在或已在回收站中");
    }
    if (hasValidDirectParent(parentId, parentMap, validIds, deletedIds)) {
      throw new JSONException("不支持超过两级的分类层级或循环引用");
    }
  }

  public static void updateCustomCategory(
      Ledger ledger, String id, String name, String direction, String iconKey)
      throws JSONException {
    if (id == null || id.trim().isEmpty()) throw new JSONException("无效分类标识");
    SQLiteDatabase db = ledger.getWritableDatabase();
    try (Cursor cur = db.rawQuery("SELECT kind FROM categories WHERE id=?", new String[] {id})) {
      if (!cur.moveToFirst()) throw new JSONException("分类不存在");
      if (!"bills_category".equals(cur.getString(0))) {
        throw new JSONException("系统分类不支持修改");
      }
    }
    updateCategory(ledger, id, name, direction, iconKey);
  }

  /** Updates either a custom category or a system category (display name, direction, and icon). */
  public static void updateCategory(
      Ledger ledger, String id, String name, String direction, String iconKey)
      throws JSONException {
    if (id == null || id.trim().isEmpty()) throw new JSONException("无效分类标识");
    String trimmed = name == null ? "" : name.trim();
    if (trimmed.isEmpty()) throw new JSONException("分类名称不能为空");
    if (trimmed.length() > 20) throw new JSONException("分类名称最多 20 个字");
    String normDir = normalizeDirection(direction);
    if (("other".equals(id) || "transfer".equals(id)) && !"all".equals(normDir)) {
      throw new JSONException("系统保留分类的收支类型必须保持为「通用」");
    }

    SQLiteDatabase db = ledger.getWritableDatabase();
    ensureUniqueName(db, trimmed, normDir, id);

    Category current = byId(db).get(id);
    if (current == null) throw new JSONException("分类不存在");

    String normIcon =
        (iconKey == null || iconKey.trim().isEmpty())
            ? (current.iconKey.isEmpty() ? id : current.iconKey)
            : iconKey.trim();

    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      if (current.custom) {
        JSONObject raw;
        try (Cursor cur =
            db.rawQuery("SELECT kind,raw FROM categories WHERE id=?", new String[] {id})) {
          if (!cur.moveToFirst()) throw new JSONException("分类不存在");
          if (!"bills_category".equals(cur.getString(0))) {
            throw new JSONException("系统分类不支持此操作");
          }
          raw = new JSONObject(cur.getString(1));
        }
        raw.put("categoryId", id);
        raw.put("content", trimmed);
        raw.put("imageId", normIcon);
        raw.put("transactionType", normDir);

        ContentValues v = new ContentValues();
        v.put("raw", raw.toString());
        if (db.update("categories", v, "id=? AND kind=?", new String[] {id, "bills_category"})
            != 1) {
          throw new JSONException("更新分类失败");
        }
      } else {
        if (!isBuiltin(id)) throw new JSONException("分类不存在");

        String existingRowId = null;
        JSONObject raw = null;
        try (Cursor cur =
            db.rawQuery(
                "SELECT id, raw FROM categories WHERE kind='bills_system_category'", null)) {
          while (cur.moveToNext()) {
            try {
              JSONObject candidate = new JSONObject(cur.getString(1));
              if (id.equals(resolveSystemKey(cur.getString(0), candidate))) {
                if (existingRowId == null || id.equals(cur.getString(0))) {
                  existingRowId = cur.getString(0);
                  raw = candidate;
                }
              }
            } catch (JSONException ignored) {
            }
          }
        }
        if (raw == null) raw = new JSONObject();
        String targetRowId = existingRowId != null ? existingRowId : id;
        raw.put("categoryId", targetRowId);
        raw.put("systemCode", id);
        raw.put("content", id);
        raw.put("displayName", trimmed);
        raw.put("imageId", normIcon);
        raw.put("transactionType", normDir);
        raw.put("sortOrder", current.sortOrder);
        raw.put("userCustomized", true);

        ContentValues v = new ContentValues();
        v.put("id", targetRowId);
        v.put("kind", "bills_system_category");
        v.put("raw", raw.toString());
        db.insertWithOnConflict("categories", null, v, SQLiteDatabase.CONFLICT_REPLACE);
      }

      syncCategoryReferences(
          db, ledger.appContext(), id, current.name, trimmed, current.iconKey, normIcon);
      sanitizeHierarchyLinks(db);
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  /** Restores a customized system category back to its built-in name, direction, and icon. */
  public static void resetSystemCategory(Ledger ledger, String id) throws JSONException {
    if (!isBuiltin(id)) throw new JSONException("仅系统内置分类支持恢复默认");
    SQLiteDatabase db = ledger.getWritableDatabase();
    Category current = byId(db).get(id);
    ArrayList<String> toDelete = new ArrayList<>();
    ArrayList<String> toCleanIds = new ArrayList<>();
    ArrayList<String> toCleanRaw = new ArrayList<>();
    try (Cursor cur =
        db.rawQuery(
            "SELECT id, raw FROM categories WHERE kind='bills_system_category'", null)) {
      while (cur.moveToNext()) {
        String rowId = cur.getString(0);
        try {
          JSONObject raw = new JSONObject(cur.getString(1));
          if (!id.equals(resolveSystemKey(rowId, raw))) continue;
          if (id.equals(rowId)) {
            toDelete.add(rowId);
          } else {
            raw.remove("displayName");
            raw.remove("userCustomized");
            raw.remove("systemCode");
            raw.put("imageId", id);
            for (Category b : BUILTIN) {
              if (b.id.equals(id)) {
                raw.put("transactionType", b.direction);
                break;
              }
            }
            toCleanIds.add(rowId);
            toCleanRaw.add(raw.toString());
          }
        } catch (JSONException ignored) {
        }
      }
    }
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      for (String rowId : toDelete) {
        db.delete("categories", "id=? AND kind=?", new String[] {rowId, "bills_system_category"});
      }
      for (int i = 0; i < toCleanIds.size(); i++) {
        ContentValues v = new ContentValues();
        v.put("raw", toCleanRaw.get(i));
        db.update(
            "categories",
            v,
            "id=? AND kind=?",
            new String[] {toCleanIds.get(i), "bills_system_category"});
      }
      if (current != null) {
        syncCategoryReferences(
            db,
            ledger.appContext(),
            id,
            current.name,
            CategoryNames.display(id),
            current.iconKey,
            id);
      }
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  /**
   * Synchronizes any bill/rule/budget references that stored a literal old display name or old
   * category icon key so every existing bill and summary reflects the updated category.
   */
  private static void syncCategoryReferences(
      SQLiteDatabase db,
      Context ctx,
      String id,
      String oldName,
      String newName,
      String oldIconKey,
      String newIconKey)
      throws JSONException {
    Set<String> legacyNames = new HashSet<>();
    if (oldName != null && !oldName.trim().isEmpty() && !oldName.trim().equals(id)) {
      legacyNames.add(oldName.trim());
    }
    if (isBuiltin(id)) {
      String builtinDisplay = CategoryNames.display(id);
      if (!builtinDisplay.isEmpty() && !builtinDisplay.equals(id)) {
        legacyNames.add(builtinDisplay);
      }
    }
    Set<String> existingIds = byId(db).keySet();
    for (String legacyName : legacyNames) {
      if (!existingIds.contains(legacyName) && !isBuiltin(legacyName)) {
        CategoryMigration.migrate(ctx, db, legacyName, id, "");
      }
    }

    if (oldName != null && newName != null && !oldName.equals(newName)) {
      syncCachedNamesInBillTable(db, "bills", id, legacyNames, newName);
      if (hasTable(db, "recycled_bills")) {
        syncCachedNamesInBillTable(db, "recycled_bills", id, legacyNames, newName);
      }
    }

    if (oldIconKey != null
        && newIconKey != null
        && !oldIconKey.equals(newIconKey)
        && hasTable(db, "budget_definitions")) {
      ContentValues bv = new ContentValues();
      bv.put("icon_key", newIconKey);
      db.update(
          "budget_definitions",
          bv,
          "category_id=? AND icon_key=?",
          new String[] {id, oldIconKey});
    }
  }

  private static void syncCachedNamesInBillTable(
      SQLiteDatabase db, String table, String id, Set<String> oldNames, String newName) {
    if (!hasTable(db, table)) return;
    ArrayList<String> ids = new ArrayList<>();
    ArrayList<String> nextRaw = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT id, raw FROM " + table, null)) {
      while (c.moveToNext()) {
        try {
          JSONObject bill = new JSONObject(c.getString(1));
          boolean changed = false;
          String cat = bill.optString("category", "");
          if (id.equals(cat) || oldNames.contains(cat)) {
            if (!id.equals(cat)) {
              bill.put("category", id);
              changed = true;
            }
            if (bill.has("categoryName") && !newName.equals(bill.optString("categoryName"))) {
              bill.put("categoryName", newName);
              changed = true;
            }
          }
          String parentCat = bill.optString("parentCategory", "");
          if (oldNames.contains(parentCat)) {
            bill.put("parentCategory", id);
            changed = true;
          }
          if (id.equals(bill.optString("parentCategory"))
              && bill.has("parentCategoryName")
              && !newName.equals(bill.optString("parentCategoryName"))) {
            bill.put("parentCategoryName", newName);
            changed = true;
          }
          if (changed) {
            ids.add(c.getString(0));
            nextRaw.add(bill.toString());
          }
        } catch (JSONException ignored) {
        }
      }
    }
    for (int i = 0; i < ids.size(); i++) {
      ContentValues v = new ContentValues();
      v.put("raw", nextRaw.get(i));
      db.update(table, v, "id=?", new String[] {ids.get(i)});
    }
  }

  private static boolean hasTable(SQLiteDatabase db, String name) {
    try (Cursor c =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
            new String[] {name})) {
      return c.moveToFirst();
    }
  }

  /** Repairs any cyclic, self-referential, dangling, or multi-level (&gt; 1) parent links. */
  static void sanitizeHierarchyLinks(SQLiteDatabase db) {
    if (db == null || db.isReadOnly() || !hasHierarchyTable(db)) return;
    Map<String, String> parentMap = new HashMap<>();
    Set<String> deletedIds = new HashSet<>();
    loadHierarchyState(db, parentMap, deletedIds);
    if (parentMap.isEmpty()) return;
    Set<String> validIds = collectKnownCategoryIds(db);

    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      for (Map.Entry<String, String> entry : parentMap.entrySet()) {
        String cid = entry.getKey();
        String rawParent = entry.getValue();
        String resolved = resolveTopLevelParentId(cid, parentMap, validIds, deletedIds);
        if (!resolved.equals(rawParent)) {
          ContentValues v = new ContentValues();
          v.put("parent_id", resolved);
          db.update("category_hierarchy", v, "category_id=?", new String[] {cid});
        }
      }
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  /** Ensures every row in category_hierarchy has a strictly unique sort_order. */
  public static void normalizeHierarchyOrder(SQLiteDatabase db) {
    if (db == null || db.isReadOnly() || !hasHierarchyTable(db)) return;
    sanitizeHierarchyLinks(db);
    ArrayList<String> ids = new ArrayList<>();
    ArrayList<Integer> orders = new ArrayList<>();
    try (Cursor c =
        db.rawQuery(
            "SELECT category_id, sort_order FROM category_hierarchy "
                + "ORDER BY sort_order ASC, CASE WHEN category_id='other' THEN 1 ELSE 0 END, category_id ASC",
            null)) {
      while (c.moveToNext()) {
        ids.add(c.getString(0));
        orders.add(c.getInt(1));
      }
    }
    if (ids.isEmpty()) return;

    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      int prev = Integer.MIN_VALUE;
      for (int i = 0; i < ids.size(); i++) {
        int order = orders.get(i);
        if (order <= prev) {
          order = prev + 1;
          ContentValues v = new ContentValues();
          v.put("sort_order", order);
          db.update("category_hierarchy", v, "category_id=?", new String[] {ids.get(i)});
        }
        prev = order;
      }
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  /**
   * Places a category at the end of its sibling group, so moving it to another parent (or adding
   * it as a child) never inherits an old sort slot that would drop it into the middle of the group.
   */
  public static void placeAtEndOfGroup(SQLiteDatabase db, String categoryId, String parentId) {
    if (db == null || db.isReadOnly() || categoryId == null || categoryId.isEmpty()) return;
    CategoryManageActivity.ensure(db);
    String target = parentId == null ? "" : parentId.trim();
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      if (!target.isEmpty()) {
        Map<String, String> parentMap = new HashMap<>();
        Set<String> deletedIds = new HashSet<>();
        loadHierarchyState(db, parentMap, deletedIds);
        Set<String> validIds = collectKnownCategoryIds(db);
        if (target.equals(categoryId)
            || !validIds.contains(target)
            || deletedIds.contains(target)
            || hasValidDirectParent(target, parentMap, validIds, deletedIds)) {
          // Block cycles and depth > 1 by promoting invalid child assignments to top-level.
          ContentValues reset = new ContentValues();
          reset.put("parent_id", "");
          db.update("category_hierarchy", reset, "category_id=?", new String[] {categoryId});
          target = "";
        } else {
          ContentValues promote = new ContentValues();
          promote.put("parent_id", "");
          db.update("category_hierarchy", promote, "parent_id=?", new String[] {categoryId});
        }
      }

      int next = 1;
      if (target.isEmpty()) {
        // Keep 「转账 / 其他」 pinned to the tail of the top level.
        try (Cursor c =
            db.rawQuery(
                "SELECT COALESCE(MAX(sort_order), 0) FROM category_hierarchy "
                    + "WHERE parent_id='' AND category_id NOT IN ('transfer', 'other') "
                    + "AND category_id<>? AND sort_order<899",
                new String[] {categoryId})) {
          if (c.moveToFirst()) next = c.getInt(0) + 1;
        }
      } else {
        try (Cursor c =
            db.rawQuery(
                "SELECT COALESCE(MAX(sort_order), 0) FROM category_hierarchy "
                    + "WHERE parent_id=? AND category_id<>?",
                new String[] {target, categoryId})) {
          if (c.moveToFirst()) next = c.getInt(0) + 1;
        }
      }
      ContentValues v = new ContentValues();
      v.put("sort_order", next);
      db.update("category_hierarchy", v, "category_id=?", new String[] {categoryId});
      syncCategoryJsonSortOrder(db, categoryId, next);
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  /** Reorders a sibling list in category_hierarchy by reassigning their sorted order slots. */
  public static void reorderSiblings(SQLiteDatabase db, List<String> orderedIds) {
    if (db == null || db.isReadOnly() || orderedIds == null || orderedIds.size() < 2) return;
    CategoryManageActivity.ensure(db);
    normalizeHierarchyOrder(db);

    Map<String, Integer> currentOrders = new HashMap<>();
    try (Cursor c =
        db.rawQuery("SELECT category_id, sort_order FROM category_hierarchy", null)) {
      while (c.moveToNext()) {
        currentOrders.put(c.getString(0), c.getInt(1));
      }
    }

    ArrayList<Integer> slots = new ArrayList<>(orderedIds.size());
    for (int i = 0; i < orderedIds.size(); i++) {
      Integer existing = currentOrders.get(orderedIds.get(i));
      slots.add(existing != null ? existing : (i + 1));
    }
    Collections.sort(slots);
    for (int i = 1; i < slots.size(); i++) {
      if (slots.get(i) <= slots.get(i - 1)) {
        slots.set(i, slots.get(i - 1) + 1);
      }
    }

    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      for (int i = 0; i < orderedIds.size(); i++) {
        String cid = orderedIds.get(i);
        int newOrder = slots.get(i);
        ContentValues hv = new ContentValues();
        hv.put("sort_order", newOrder);
        db.update("category_hierarchy", hv, "category_id=?", new String[] {cid});
        syncCategoryJsonSortOrder(db, cid, newOrder);
      }
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  private static void syncCategoryJsonSortOrder(SQLiteDatabase db, String id, int sortOrder) {
    try (Cursor c =
        db.rawQuery("SELECT kind, raw FROM categories WHERE id=?", new String[] {id})) {
      if (!c.moveToFirst()) return;
      String kind = c.getString(0);
      if (!"bills_category".equals(kind)) return;
      JSONObject raw = new JSONObject(c.getString(1));
      raw.put("sortOrder", sortOrder);
      ContentValues cv = new ContentValues();
      cv.put("raw", raw.toString());
      db.update("categories", cv, "id=? AND kind=?", new String[] {id, kind});
    } catch (JSONException ignored) {
    }
  }

  private static int allocateSortOrderBeforeOther(SQLiteDatabase db) {
    int max = 0;
    if (hasHierarchyTable(db)) {
      try (Cursor c =
          db.rawQuery(
              "SELECT COALESCE(MAX(sort_order), 0) FROM category_hierarchy "
                  + "WHERE category_id NOT IN ('transfer', 'other') AND sort_order < 900",
              null)) {
        if (c.moveToFirst()) max = c.getInt(0);
      }
    }
    for (Category cat : all(db)) {
      if (!"transfer".equals(cat.id) && !"other".equals(cat.id) && cat.sortOrder < 900) {
        max = Math.max(max, cat.sortOrder);
      }
    }
    int candidate = max + 1;
    if (hasHierarchyTable(db) && candidate >= 900) {
      int maxAll = 0;
      try (Cursor c =
          db.rawQuery(
              "SELECT COALESCE(MAX(sort_order), 0) FROM category_hierarchy WHERE category_id <> 'other'",
              null)) {
        if (c.moveToFirst()) maxAll = c.getInt(0);
      }
      candidate = maxAll + 1;
      try (Cursor c =
          db.rawQuery(
              "SELECT sort_order FROM category_hierarchy WHERE category_id='other'", null)) {
        if (c.moveToFirst() && c.getInt(0) <= candidate) {
          ContentValues v = new ContentValues();
          v.put("sort_order", candidate + 100);
          db.update("category_hierarchy", v, "category_id='other'", null);
        }
      }
    }
    return candidate;
  }

  public static int countBillsUsingCategory(SQLiteDatabase db, String id) {
    return CategoryMigration.inspect(null, db, id).bills;
  }

  public static CategoryMigration.Impact inspectReferences(
      Context context, SQLiteDatabase db, String categoryId) {
    return CategoryMigration.inspect(context, db, categoryId);
  }

  public static CategoryMigration.Result migrateCategory(
      Context context, Ledger ledger, String fromId, String toId) throws JSONException {
    SQLiteDatabase db = ledger.getWritableDatabase();
    Context ctx = context != null ? context : ledger.appContext();
    return CategoryMigration.migrate(ctx, db, fromId, toId, "");
  }

  public static void deleteCustomCategory(Ledger ledger, String id) throws JSONException {
    deleteCustomCategory(ledger.appContext(), ledger, id, "other");
  }

  public static void deleteCustomCategory(
      Context context, Ledger ledger, String id, String targetCategoryId) throws JSONException {
    if (id == null || id.trim().isEmpty()) throw new JSONException("无效分类标识");
    String target =
        (targetCategoryId == null || targetCategoryId.trim().isEmpty())
            ? "other"
            : targetCategoryId.trim();
    if (id.equals(target)) throw new JSONException("迁移目标分类不能与待删除分类相同");

    SQLiteDatabase db = ledger.getWritableDatabase();
    Context ctx = context != null ? context : ledger.appContext();
    db.beginTransaction();
    try {
      int deleted = db.delete("categories", "id=? AND kind=?", new String[] {id, "bills_category"});
      if (deleted != 1) throw new JSONException("只能删除自定义分类");

      CategoryMigration.migrate(null, db, id, target, "");

      if (hasHierarchyTable(db)) {
        ContentValues promote = new ContentValues();
        promote.put("parent_id", "");
        db.update("category_hierarchy", promote, "parent_id=?", new String[] {id});
        db.delete("category_hierarchy", "category_id=?", new String[] {id});
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    if (ctx != null) {
      CategoryMigration.migratePreferences(ctx, id, target, "");
    }
  }

  private static String normalizeDirection(String direction) throws JSONException {
    if ("expenses".equals(direction) || "income".equals(direction) || "all".equals(direction)) {
      return direction;
    }
    if (direction == null || direction.trim().isEmpty()) return "expenses";
    throw new JSONException("未知收支类型");
  }

  private static void ensureUniqueName(
      SQLiteDatabase db, String trimmed, String normDir, String excludingId) throws JSONException {
    for (Category existing : all(db)) {
      if (excludingId != null && excludingId.equals(existing.id)) continue;
      if (existing.name.equalsIgnoreCase(trimmed)
          && ("all".equals(normDir) || existing.matchesDirection(normDir))) {
        throw new JSONException("已存在同名分类：" + trimmed);
      }
    }
  }
}
