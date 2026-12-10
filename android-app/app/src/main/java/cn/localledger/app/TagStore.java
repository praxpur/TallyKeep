package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** SQLite store and multi-select picker for user-defined bill tags and tag groups. */
public final class TagStore {
  public static final String TABLE = "bill_tags";
  public static final String DEFAULT_GROUP = "默认分组";
  public static final String DEFAULT_COLOR = "#35618E";

  public static final class Tag {
    public final String id;
    public final String groupName;
    public final String name;
    public final String color;
    public final int sortOrder;
    public final long createdAt;

    public Tag(String id, String groupName, String name, String color, int sortOrder, long createdAt) {
      this.id = id;
      this.groupName = groupName;
      this.name = name;
      this.color = color;
      this.sortOrder = sortOrder;
      this.createdAt = createdAt;
    }
  }

  private TagStore() {}

  public static void ensure(SQLiteDatabase db) {
    if (db == null || db.isReadOnly()) return;
    db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE + "("
        + "id TEXT PRIMARY KEY, "
        + "group_name TEXT NOT NULL, "
        + "name TEXT NOT NULL, "
        + "color TEXT NOT NULL, "
        + "sort_order INTEGER NOT NULL DEFAULT 0, "
        + "created_at INTEGER NOT NULL)");
  }

  private static boolean hasTable(SQLiteDatabase db) {
    if (db == null) return false;
    try (Cursor c = db.rawQuery(
        "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
        new String[]{TABLE})) {
      return c.moveToFirst();
    }
  }

  public static List<Tag> list(SQLiteDatabase db) {
    ensure(db);
    ArrayList<Tag> out = new ArrayList<>();
    if (!hasTable(db)) return out;
    try (Cursor c = db.rawQuery(
        "SELECT id, group_name, name, color, sort_order, created_at FROM " + TABLE
            + " ORDER BY group_name ASC, sort_order ASC, created_at ASC",
        null)) {
      while (c.moveToNext()) {
        out.add(new Tag(
            c.getString(0),
            c.getString(1),
            c.getString(2),
            c.getString(3),
            c.getInt(4),
            c.getLong(5)));
      }
    }
    return out;
  }

  public static List<String> listGroups(SQLiteDatabase db) {
    ensure(db);
    LinkedHashSet<String> groups = new LinkedHashSet<>();
    if (hasTable(db)) {
      try (Cursor c = db.rawQuery(
          "SELECT DISTINCT group_name FROM " + TABLE + " ORDER BY group_name ASC", null)) {
        while (c.moveToNext()) {
          String g = c.getString(0);
          if (g != null && !g.trim().isEmpty()) {
            groups.add(g.trim());
          }
        }
      }
    }
    if (groups.isEmpty()) {
      groups.add(DEFAULT_GROUP);
    }
    return new ArrayList<>(groups);
  }

  public static Tag findById(SQLiteDatabase db, String id) {
    if (id == null || id.trim().isEmpty()) return null;
    ensure(db);
    if (!hasTable(db)) return null;
    try (Cursor c = db.rawQuery(
        "SELECT id, group_name, name, color, sort_order, created_at FROM " + TABLE + " WHERE id=?",
        new String[]{id.trim()})) {
      if (c.moveToFirst()) {
        return new Tag(
            c.getString(0),
            c.getString(1),
            c.getString(2),
            c.getString(3),
            c.getInt(4),
            c.getLong(5));
      }
    }
    return null;
  }

  public static String save(SQLiteDatabase db, String id, String groupName, String name, String color) {
    ensure(db);
    Tag existing = (id == null || id.trim().isEmpty()) ? null : findById(db, id);
    int sortOrder = existing != null ? existing.sortOrder : nextSortOrder(db, normalizeGroup(groupName));
    return save(db, id, groupName, name, color, sortOrder);
  }

  public static String save(SQLiteDatabase db, String id, String groupName, String name, String color, int sortOrder) {
    ensure(db);
    String cleanName = name == null ? "" : name.trim();
    if (cleanName.isEmpty()) {
      throw new IllegalArgumentException("标签名称不能为空");
    }
    String cleanGroup = normalizeGroup(groupName);
    String cleanColor = normalizeColor(color);
    String targetId = (id == null || id.trim().isEmpty()) ? UUID.randomUUID().toString() : id.trim();
    Tag existing = findById(db, targetId);
    long createdAt = existing != null ? existing.createdAt : System.currentTimeMillis();

    ContentValues v = new ContentValues();
    v.put("id", targetId);
    v.put("group_name", cleanGroup);
    v.put("name", cleanName);
    v.put("color", cleanColor);
    v.put("sort_order", sortOrder);
    v.put("created_at", createdAt);

    db.beginTransaction();
    try {
      if (existing != null) {
        db.update(TABLE, v, "id=?", new String[]{targetId});
      } else {
        db.insertOrThrow(TABLE, null, v);
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    return targetId;
  }

  public static boolean delete(SQLiteDatabase db, String id) {
    if (id == null || id.trim().isEmpty()) return false;
    ensure(db);
    return db.delete(TABLE, "id=?", new String[]{id.trim()}) > 0;
  }

  public static void reorder(SQLiteDatabase db, List<String> orderedIds) {
    if (orderedIds == null || orderedIds.isEmpty()) return;
    ensure(db);
    db.beginTransaction();
    try {
      for (int i = 0; i < orderedIds.size(); i++) {
        String id = orderedIds.get(i);
        if (id == null || id.trim().isEmpty()) continue;
        ContentValues v = new ContentValues();
        v.put("sort_order", i);
        db.update(TABLE, v, "id=?", new String[]{id.trim()});
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  public static void renameGroup(SQLiteDatabase db, String oldGroup, String newGroup) {
    String from = normalizeGroup(oldGroup);
    String to = normalizeGroup(newGroup);
    if (from.equals(to)) return;
    ensure(db);
    ContentValues v = new ContentValues();
    v.put("group_name", to);
    db.update(TABLE, v, "group_name=?", new String[]{from});
  }

  public static JSONArray exportJson(SQLiteDatabase db) throws JSONException {
    ensure(db);
    JSONArray array = new JSONArray();
    for (Tag tag : list(db)) {
      JSONObject o = new JSONObject();
      o.put("id", tag.id);
      o.put("groupName", tag.groupName);
      o.put("name", tag.name);
      o.put("color", tag.color);
      o.put("sortOrder", tag.sortOrder);
      o.put("createdAt", tag.createdAt);
      array.put(o);
    }
    return array;
  }

  public static int importJson(SQLiteDatabase db, JSONArray array) throws JSONException {
    if (array == null) return 0;
    ensure(db);
    int imported = 0;
    db.beginTransaction();
    try {
      for (int i = 0; i < array.length(); i++) {
        JSONObject o = array.getJSONObject(i);
        String id = o.optString("id", "").trim();
        String name = o.optString("name", "").trim();
        if (id.isEmpty() || name.isEmpty()) continue;
        String groupName = normalizeGroup(o.optString("groupName", DEFAULT_GROUP));
        String color = normalizeColor(o.optString("color", DEFAULT_COLOR));
        int sortOrder = o.optInt("sortOrder", i);
        long createdAt = o.optLong("createdAt", System.currentTimeMillis());

        ContentValues v = new ContentValues();
        v.put("id", id);
        v.put("group_name", groupName);
        v.put("name", name);
        v.put("color", color);
        v.put("sort_order", sortOrder);
        v.put("created_at", createdAt);
        if (db.insertWithOnConflict(TABLE, null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1) {
          imported++;
        }
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    return imported;
  }

  public static void choose(Activity activity, List<String> selectedIds, Consumer<List<String>> onConfirm) {
    List<Tag> tags;
    try (Ledger ledger = new Ledger(activity)) {
      tags = list(ledger.getReadableDatabase());
    }
    if (tags.isEmpty()) {
      new MaterialAlertDialogBuilder(activity)
          .setTitle("选择标签")
          .setMessage("暂未创建标签，请先前往标签管理添加。")
          .setPositiveButton("去管理", (d, w) -> openManageActivity(activity))
          .setNegativeButton("取消", null)
          .show();
      return;
    }

    Set<String> selectedSet = new LinkedHashSet<>(selectedIds == null ? Collections.emptyList() : selectedIds);
    String[] labels = new String[tags.size()];
    boolean[] checked = new boolean[tags.size()];
    for (int i = 0; i < tags.size(); i++) {
      Tag tag = tags.get(i);
      labels[i] = DEFAULT_GROUP.equals(tag.groupName) ? tag.name : ("[" + tag.groupName + "] " + tag.name);
      checked[i] = selectedSet.contains(tag.id);
    }

    new MaterialAlertDialogBuilder(activity)
        .setTitle("选择标签")
        .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) -> checked[which] = isChecked)
        .setNeutralButton("管理标签", (d, w) -> openManageActivity(activity))
        .setNegativeButton("取消", null)
        .setPositiveButton("确定", (d, w) -> {
          ArrayList<String> result = new ArrayList<>();
          for (int i = 0; i < tags.size(); i++) {
            if (checked[i]) {
              result.add(tags.get(i).id);
            }
          }
          if (onConfirm != null) {
            onConfirm.accept(result);
          }
        })
        .show();
  }

  private static void openManageActivity(Activity activity) {
    try {
      activity.startActivity(new Intent(activity, TagsActivity.class));
    } catch (Exception e) {
      Toast.makeText(activity, "标签管理页面尚未注册", Toast.LENGTH_SHORT).show();
    }
  }

  private static int nextSortOrder(SQLiteDatabase db, String groupName) {
    try (Cursor c = db.rawQuery(
        "SELECT COALESCE(MAX(sort_order), -1) + 1 FROM " + TABLE + " WHERE group_name=?",
        new String[]{groupName})) {
      if (c.moveToFirst()) return c.getInt(0);
    }
    return 0;
  }

  static String normalizeGroup(String groupName) {
    String g = groupName == null ? "" : groupName.trim();
    return g.isEmpty() ? DEFAULT_GROUP : g;
  }

  static String normalizeColor(String color) {
    String c = color == null ? "" : color.trim();
    if (c.matches("^#[0-9a-fA-F]{6}$") || c.matches("^#[0-9a-fA-F]{8}$")) {
      return c;
    }
    return DEFAULT_COLOR;
  }
}
