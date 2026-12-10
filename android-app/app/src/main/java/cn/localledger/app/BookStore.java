package cn.localledger.app;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Multi-book (多账本) persistence, active book selection, trash bin, and backup helpers. */
public final class BookStore {
  public static final String DEFAULT_BOOK_ID = "default_book";
  public static final String DEFAULT_BOOK_NAME = "日常账本";

  public static final String TEMPLATE_DAILY = "daily";
  public static final String TEMPLATE_TRAVEL = "travel";
  public static final String TEMPLATE_RENOVATION = "renovation";
  public static final String TEMPLATE_BUSINESS = "business";
  public static final String TEMPLATE_BABY = "baby";
  public static final String TEMPLATE_CUSTOM = "custom";

  public static final int DEFAULT_COVER_COLOR = 0xFF35618E;

  private static final String PREFS_NAME = "book_prefs";
  private static final String KEY_ACTIVE_BOOK_ID = "active_book_id";

  public static final class Book {
    public final String id;
    public final String name;
    public final String templateType;
    public final int coverColor;
    public final String currencyCode;
    public final String note;
    public final boolean isDefault;
    public final boolean isDeleted;
    public final long deletedAt;
    public final int sortOrder;
    public final long createdAt;

    public Book(
        String id,
        String name,
        String templateType,
        int coverColor,
        String currencyCode,
        String note,
        boolean isDefault,
        boolean isDeleted,
        long deletedAt,
        int sortOrder,
        long createdAt) {
      this.id = id;
      this.name = name;
      this.templateType = templateType;
      this.coverColor = coverColor;
      this.currencyCode = currencyCode;
      this.note = note;
      this.isDefault = isDefault;
      this.isDeleted = isDeleted;
      this.deletedAt = deletedAt;
      this.sortOrder = sortOrder;
      this.createdAt = createdAt;
    }

    public JSONObject toJson() throws JSONException {
      JSONObject obj = new JSONObject();
      obj.put("id", id);
      obj.put("name", name);
      obj.put("template_type", templateType);
      obj.put("cover_color", coverColor);
      obj.put("currency_code", currencyCode);
      obj.put("note", note);
      obj.put("is_default", isDefault);
      obj.put("is_deleted", isDeleted);
      obj.put("deleted_at", deletedAt);
      obj.put("sort_order", sortOrder);
      obj.put("created_at", createdAt);
      return obj;
    }
  }

  private BookStore() {}

  public static String templateLabel(String templateType) {
    if (TEMPLATE_DAILY.equals(templateType)) return "日常账本";
    if (TEMPLATE_TRAVEL.equals(templateType)) return "旅行账本";
    if (TEMPLATE_RENOVATION.equals(templateType)) return "装修账本";
    if (TEMPLATE_BUSINESS.equals(templateType)) return "生意账本";
    if (TEMPLATE_BABY.equals(templateType)) return "宝宝账本";
    return "自定义";
  }

  public static void ensure(SQLiteDatabase db) {
    if (db == null || db.isReadOnly()) return;
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS books("
            + "id TEXT PRIMARY KEY,"
            + "name TEXT NOT NULL,"
            + "template_type TEXT NOT NULL DEFAULT 'daily',"
            + "cover_color INTEGER NOT NULL DEFAULT -13278834,"
            + "currency_code TEXT NOT NULL DEFAULT 'CNY',"
            + "note TEXT NOT NULL DEFAULT '',"
            + "is_default INTEGER NOT NULL DEFAULT 0,"
            + "is_deleted INTEGER NOT NULL DEFAULT 0,"
            + "deleted_at INTEGER NOT NULL DEFAULT 0,"
            + "sort_order INTEGER NOT NULL DEFAULT 0,"
            + "created_at INTEGER NOT NULL DEFAULT 0)");

    Set<String> cols = new HashSet<>();
    try (Cursor c = db.rawQuery("PRAGMA table_info(books)", null)) {
      while (c.moveToNext()) cols.add(c.getString(1));
    }
    addColumnIfMissing(db, cols, "template_type", "TEXT NOT NULL DEFAULT 'daily'");
    addColumnIfMissing(db, cols, "cover_color", "INTEGER NOT NULL DEFAULT -13278834");
    addColumnIfMissing(db, cols, "currency_code", "TEXT NOT NULL DEFAULT 'CNY'");
    addColumnIfMissing(db, cols, "note", "TEXT NOT NULL DEFAULT ''");
    addColumnIfMissing(db, cols, "is_default", "INTEGER NOT NULL DEFAULT 0");
    addColumnIfMissing(db, cols, "is_deleted", "INTEGER NOT NULL DEFAULT 0");
    addColumnIfMissing(db, cols, "deleted_at", "INTEGER NOT NULL DEFAULT 0");
    addColumnIfMissing(db, cols, "sort_order", "INTEGER NOT NULL DEFAULT 0");
    addColumnIfMissing(db, cols, "created_at", "INTEGER NOT NULL DEFAULT 0");

    try (Cursor c = db.rawQuery("SELECT 1 FROM books WHERE id=?", new String[] {DEFAULT_BOOK_ID})) {
      if (c.moveToFirst()) return;
    }
    ContentValues v = new ContentValues();
    v.put("id", DEFAULT_BOOK_ID);
    v.put("name", DEFAULT_BOOK_NAME);
    v.put("template_type", TEMPLATE_DAILY);
    v.put("cover_color", DEFAULT_COVER_COLOR);
    v.put("currency_code", "CNY");
    v.put("note", "");
    v.put("is_default", 1);
    v.put("is_deleted", 0);
    v.put("deleted_at", 0L);
    v.put("sort_order", 0);
    v.put("created_at", System.currentTimeMillis());
    db.insertWithOnConflict("books", null, v, SQLiteDatabase.CONFLICT_IGNORE);
  }

  public static String getActiveBookId(Context context) {
    if (context == null) return DEFAULT_BOOK_ID;
    SharedPreferences prefs =
        context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    String id = prefs.getString(KEY_ACTIVE_BOOK_ID, DEFAULT_BOOK_ID);
    return (id == null || id.trim().isEmpty()) ? DEFAULT_BOOK_ID : id.trim();
  }

  public static void setActiveBookId(Context context, String bookId) {
    if (context == null) return;
    String normalized =
        (bookId == null || bookId.trim().isEmpty()) ? DEFAULT_BOOK_ID : bookId.trim();
    context
        .getApplicationContext()
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_ACTIVE_BOOK_ID, normalized)
        .apply();
  }

  public static Book getActiveBook(Context context, SQLiteDatabase db) {
    ensure(db);
    String activeId = getActiveBookId(context);
    Book active = getById(db, activeId);
    if (active != null && !active.isDeleted) {
      return active;
    }
    if (!DEFAULT_BOOK_ID.equals(activeId)) {
      setActiveBookId(context, DEFAULT_BOOK_ID);
    }
    Book fallback = getById(db, DEFAULT_BOOK_ID);
    if (fallback != null) {
      return fallback;
    }
    List<Book> all = list(db, false);
    if (!all.isEmpty()) {
      return all.get(0);
    }
    return new Book(
        DEFAULT_BOOK_ID,
        DEFAULT_BOOK_NAME,
        TEMPLATE_DAILY,
        DEFAULT_COVER_COLOR,
        "CNY",
        "",
        true,
        false,
        0L,
        0,
        System.currentTimeMillis());
  }

  public static Book getById(SQLiteDatabase db, String id) {
    if (db == null || id == null || id.trim().isEmpty()) return null;
    ensure(db);
    if (!tableExists(db, "books")) return null;
    try (Cursor c =
        db.rawQuery(
            "SELECT id,name,template_type,cover_color,currency_code,note,is_default,is_deleted,deleted_at,sort_order,created_at "
                + "FROM books WHERE id=?",
            new String[] {id.trim()})) {
      if (!c.moveToFirst()) return null;
      return fromCursor(c);
    }
  }

  public static List<Book> list(SQLiteDatabase db, boolean includeDeleted) {
    List<Book> out = new ArrayList<>();
    if (db == null) return out;
    ensure(db);
    if (!tableExists(db, "books")) return out;
    String sql =
        includeDeleted
            ? "SELECT id,name,template_type,cover_color,currency_code,note,is_default,is_deleted,deleted_at,sort_order,created_at "
                + "FROM books ORDER BY is_deleted ASC, is_default DESC, sort_order ASC, created_at ASC"
            : "SELECT id,name,template_type,cover_color,currency_code,note,is_default,is_deleted,deleted_at,sort_order,created_at "
                + "FROM books WHERE is_deleted=0 ORDER BY is_default DESC, sort_order ASC, created_at ASC";
    try (Cursor c = db.rawQuery(sql, null)) {
      while (c.moveToNext()) {
        out.add(fromCursor(c));
      }
    }
    return out;
  }

  public static Book create(
      SQLiteDatabase db,
      String name,
      String templateType,
      int coverColor,
      String currencyCode,
      String note) {
    ensure(db);
    String cleanName = name == null ? "" : name.trim();
    if (cleanName.isEmpty()) {
      throw new IllegalArgumentException("账本名称不能为空");
    }
    String cleanTemplate =
        (templateType == null || templateType.trim().isEmpty())
            ? TEMPLATE_CUSTOM
            : templateType.trim();
    int cleanColor = coverColor == 0 ? DEFAULT_COVER_COLOR : coverColor;
    String cleanCurrency =
        (currencyCode == null || currencyCode.trim().isEmpty())
            ? "CNY"
            : currencyCode.trim().toUpperCase(java.util.Locale.ROOT);
    String cleanNote = note == null ? "" : note.trim();

    int nextOrder = 1;
    try (Cursor c = db.rawQuery("SELECT COALESCE(MAX(sort_order), 0) + 1 FROM books", null)) {
      if (c.moveToFirst()) nextOrder = c.getInt(0);
    }

    String id = "book_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    long now = System.currentTimeMillis();

    ContentValues v = new ContentValues();
    v.put("id", id);
    v.put("name", cleanName);
    v.put("template_type", cleanTemplate);
    v.put("cover_color", cleanColor);
    v.put("currency_code", cleanCurrency);
    v.put("note", cleanNote);
    v.put("is_default", 0);
    v.put("is_deleted", 0);
    v.put("deleted_at", 0L);
    v.put("sort_order", nextOrder);
    v.put("created_at", now);
    db.insertOrThrow("books", null, v);

    return new Book(
        id,
        cleanName,
        cleanTemplate,
        cleanColor,
        cleanCurrency,
        cleanNote,
        false,
        false,
        0L,
        nextOrder,
        now);
  }

  public static boolean update(
      SQLiteDatabase db,
      String id,
      String name,
      int coverColor,
      String currencyCode,
      String note) {
    ensure(db);
    if (id == null || id.trim().isEmpty()) return false;
    String cleanName = name == null ? "" : name.trim();
    if (cleanName.isEmpty()) {
      throw new IllegalArgumentException("账本名称不能为空");
    }
    int cleanColor = coverColor == 0 ? DEFAULT_COVER_COLOR : coverColor;
    String cleanCurrency =
        (currencyCode == null || currencyCode.trim().isEmpty())
            ? "CNY"
            : currencyCode.trim().toUpperCase(java.util.Locale.ROOT);
    String cleanNote = note == null ? "" : note.trim();

    ContentValues v = new ContentValues();
    v.put("name", cleanName);
    v.put("cover_color", cleanColor);
    v.put("currency_code", cleanCurrency);
    v.put("note", cleanNote);
    return db.update("books", v, "id=?", new String[] {id.trim()}) == 1;
  }

  public static boolean moveToTrash(SQLiteDatabase db, String id) {
    ensure(db);
    if (id == null || id.trim().isEmpty()) return false;
    String targetId = id.trim();
    if (DEFAULT_BOOK_ID.equals(targetId)) return false;

    Book target = getById(db, targetId);
    if (target == null || target.isDefault || target.isDeleted) return false;
    if (countActive(db) <= 1) return false;

    ContentValues v = new ContentValues();
    v.put("is_deleted", 1);
    v.put("deleted_at", System.currentTimeMillis());
    return db.update("books", v, "id=? AND is_default=0 AND is_deleted=0", new String[] {targetId})
        == 1;
  }

  public static boolean restore(SQLiteDatabase db, String id) {
    ensure(db);
    if (id == null || id.trim().isEmpty()) return false;
    ContentValues v = new ContentValues();
    v.put("is_deleted", 0);
    v.put("deleted_at", 0L);
    return db.update("books", v, "id=? AND is_deleted=1", new String[] {id.trim()}) == 1;
  }

  public static boolean deletePermanently(SQLiteDatabase db, String id) {
    if (db == null || db.isReadOnly()) return false;
    ensure(db);
    if (id == null || id.trim().isEmpty()) return false;
    String targetId = id.trim();
    if (DEFAULT_BOOK_ID.equals(targetId)) return false;

    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      Book target = getById(db, targetId);
      if (target == null || target.isDefault) return false;
      if (!target.isDeleted && countActive(db) <= 1) return false;

      if (db.delete("books", "id=? AND is_default=0", new String[] {targetId}) != 1) {
        return false;
      }

      // Reassign records belonging to the deleted book to DEFAULT_BOOK_ID so no bills or
      // receivables become invisible orphans while keeping account balances and installments intact.
      reassignBookInBillTable(db, "bills", targetId, DEFAULT_BOOK_ID);
      reassignBookInBillTable(db, "recycled_bills", targetId, DEFAULT_BOOK_ID);
      reassignBookInPreBills(db, targetId, DEFAULT_BOOK_ID);
      reassignBookInBudgetsIfSupported(db, targetId, DEFAULT_BOOK_ID);

      if (ownTx) db.setTransactionSuccessful();
      return true;
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  private static void reassignBookInBillTable(
      SQLiteDatabase db, String table, String fromBookId, String toBookId) {
    if (!tableExists(db, table)) return;
    ArrayList<String> ids = new ArrayList<>();
    ArrayList<String> nextRaw = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT id, raw FROM " + table, null)) {
      while (c.moveToNext()) {
        String raw = c.getString(1);
        if (raw == null || !raw.contains(fromBookId)) continue;
        try {
          JSONObject obj = new JSONObject(raw);
          if (fromBookId.equals(obj.optString("bookId", "").trim())) {
            obj.put("bookId", toBookId);
            ids.add(c.getString(0));
            nextRaw.add(obj.toString());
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

  private static void reassignBookInPreBills(
      SQLiteDatabase db, String fromBookId, String toBookId) {
    if (!tableExists(db, "pre_bills")) return;
    ContentValues colUpdate = new ContentValues();
    colUpdate.put("book_id", toBookId);
    db.update("pre_bills", colUpdate, "book_id=?", new String[] {fromBookId});

    ArrayList<String> ids = new ArrayList<>();
    ArrayList<String> nextRaw = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT id, raw FROM pre_bills", null)) {
      while (c.moveToNext()) {
        String raw = c.getString(1);
        if (raw == null || !raw.contains(fromBookId)) continue;
        try {
          JSONObject obj = new JSONObject(raw);
          if (fromBookId.equals(obj.optString("bookId", "").trim())) {
            obj.put("bookId", toBookId);
            ids.add(c.getString(0));
            nextRaw.add(obj.toString());
          }
        } catch (JSONException ignored) {
        }
      }
    }
    for (int i = 0; i < ids.size(); i++) {
      ContentValues v = new ContentValues();
      v.put("raw", nextRaw.get(i));
      db.update("pre_bills", v, "id=?", new String[] {ids.get(i)});
    }
  }

  private static void reassignBookInBudgetsIfSupported(
      SQLiteDatabase db, String fromBookId, String toBookId) {
    if (!tableExists(db, "budget_definitions")) return;
    boolean hasBookIdCol = false;
    try (Cursor c = db.rawQuery("PRAGMA table_info(budget_definitions)", null)) {
      while (c.moveToNext()) {
        if ("book_id".equals(c.getString(1))) {
          hasBookIdCol = true;
          break;
        }
      }
    }
    if (hasBookIdCol) {
      ContentValues v = new ContentValues();
      v.put("book_id", toBookId);
      db.update("budget_definitions", v, "book_id=?", new String[] {fromBookId});
    }
  }

  private static void addColumnIfMissing(
      SQLiteDatabase db, Set<String> cols, String name, String def) {
    if (!cols.contains(name)) {
      db.execSQL("ALTER TABLE books ADD COLUMN " + name + " " + def);
    }
  }

  private static boolean tableExists(SQLiteDatabase db, String name) {
    try (Cursor c =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
            new String[] {name})) {
      return c.moveToFirst();
    }
  }

  public static boolean billMatchesBook(JSONObject bill, String activeBookId) {
    String target =
        (activeBookId == null || activeBookId.trim().isEmpty())
            ? DEFAULT_BOOK_ID
            : activeBookId.trim();
    if (bill == null) return DEFAULT_BOOK_ID.equals(target);
    String billBookId = bill.optString("bookId", "").trim();
    if (billBookId.isEmpty()) {
      return DEFAULT_BOOK_ID.equals(target);
    }
    return billBookId.equals(target);
  }

  public static Map<String, Integer> countBillsByBook(SQLiteDatabase db) {
    Map<String, Integer> counts = new LinkedHashMap<>();
    try (Cursor tableCheck =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='bills'", null)) {
      if (!tableCheck.moveToFirst()) return counts;
    }
    try (Cursor c = db.rawQuery("SELECT raw FROM bills", null)) {
      while (c.moveToNext()) {
        String raw = c.getString(0);
        String bookId = DEFAULT_BOOK_ID;
        if (raw != null && raw.contains("bookId")) {
          try {
            JSONObject obj = new JSONObject(raw);
            String parsed = obj.optString("bookId", "").trim();
            if (!parsed.isEmpty()) bookId = parsed;
          } catch (JSONException ignored) {
          }
        }
        counts.put(bookId, counts.getOrDefault(bookId, 0) + 1);
      }
    }
    return counts;
  }

  public static JSONArray exportJson(SQLiteDatabase db) throws JSONException {
    ensure(db);
    JSONArray array = new JSONArray();
    for (Book b : list(db, true)) {
      array.put(b.toJson());
    }
    return array;
  }

  public static int importJson(SQLiteDatabase db, JSONArray books) throws JSONException {
    ensure(db);
    if (books == null) return 0;
    int inserted = 0;
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      for (int i = 0; i < books.length(); i++) {
        JSONObject item = books.getJSONObject(i);
        String id = item.optString("id", "").trim();
        String name = item.optString("name", "").trim();
        if (id.isEmpty() || name.isEmpty()) {
          throw new JSONException("账本备份缺少 id 或 name");
        }
        ContentValues v = new ContentValues();
        v.put("id", id);
        v.put("name", name);
        v.put("template_type", item.optString("template_type", TEMPLATE_CUSTOM));
        v.put("cover_color", item.optInt("cover_color", DEFAULT_COVER_COLOR));
        v.put("currency_code", item.optString("currency_code", "CNY"));
        v.put("note", item.optString("note", ""));
        v.put("is_default", DEFAULT_BOOK_ID.equals(id) ? 1 : 0);
        v.put("is_deleted", DEFAULT_BOOK_ID.equals(id) ? 0 : (item.optBoolean("is_deleted", false) ? 1 : 0));
        v.put("deleted_at", item.optLong("deleted_at", 0L));
        v.put("sort_order", item.optInt("sort_order", i));
        v.put("created_at", item.optLong("created_at", System.currentTimeMillis()));
        if (db.insertWithOnConflict("books", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1) {
          inserted++;
        }
      }
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
    return inserted;
  }

  private static int countActive(SQLiteDatabase db) {
    try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM books WHERE is_deleted=0", null)) {
      return c.moveToFirst() ? c.getInt(0) : 0;
    }
  }

  private static Book fromCursor(Cursor c) {
    return new Book(
        c.getString(0),
        c.getString(1),
        c.getString(2),
        c.getInt(3),
        c.getString(4),
        c.getString(5),
        c.getInt(6) == 1,
        c.getInt(7) == 1,
        c.getLong(8),
        c.getInt(9),
        c.getLong(10));
  }
}
