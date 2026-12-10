package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** SQLite store and single-select picker for bill members and roles. */
public final class MemberStore {
  public static final String TABLE = "bill_members";

  public static final class Member {
    public final String id;
    public final String name;
    public final String roleNote;
    public final int sortOrder;
    public final long createdAt;

    public Member(String id, String name, String roleNote, int sortOrder, long createdAt) {
      this.id = id;
      this.name = name;
      this.roleNote = roleNote;
      this.sortOrder = sortOrder;
      this.createdAt = createdAt;
    }

    public String displayLabel() {
      return roleNote == null || roleNote.isEmpty() ? name : (name + "（" + roleNote + "）");
    }
  }

  private MemberStore() {}

  public static void ensure(SQLiteDatabase db) {
    if (db == null || db.isReadOnly()) return;
    db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE + "("
        + "id TEXT PRIMARY KEY, "
        + "name TEXT NOT NULL, "
        + "role_note TEXT NOT NULL, "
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

  public static List<Member> list(SQLiteDatabase db) {
    ensure(db);
    ArrayList<Member> out = new ArrayList<>();
    if (!hasTable(db)) return out;
    try (Cursor c = db.rawQuery(
        "SELECT id, name, role_note, sort_order, created_at FROM " + TABLE
            + " ORDER BY sort_order ASC, created_at ASC",
        null)) {
      while (c.moveToNext()) {
        out.add(new Member(
            c.getString(0),
            c.getString(1),
            c.getString(2),
            c.getInt(3),
            c.getLong(4)));
      }
    }
    return out;
  }

  public static Member findById(SQLiteDatabase db, String id) {
    if (id == null || id.trim().isEmpty()) return null;
    ensure(db);
    if (!hasTable(db)) return null;
    try (Cursor c = db.rawQuery(
        "SELECT id, name, role_note, sort_order, created_at FROM " + TABLE + " WHERE id=?",
        new String[]{id.trim()})) {
      if (c.moveToFirst()) {
        return new Member(
            c.getString(0),
            c.getString(1),
            c.getString(2),
            c.getInt(3),
            c.getLong(4));
      }
    }
    return null;
  }

  public static String save(SQLiteDatabase db, String id, String name, String roleNote) {
    ensure(db);
    Member existing = (id == null || id.trim().isEmpty()) ? null : findById(db, id);
    int sortOrder = existing != null ? existing.sortOrder : nextSortOrder(db);
    return save(db, id, name, roleNote, sortOrder);
  }

  public static String save(SQLiteDatabase db, String id, String name, String roleNote, int sortOrder) {
    ensure(db);
    String cleanName = name == null ? "" : name.trim();
    if (cleanName.isEmpty()) {
      throw new IllegalArgumentException("成员名称不能为空");
    }
    String cleanRole = roleNote == null ? "" : roleNote.trim();
    String targetId = (id == null || id.trim().isEmpty()) ? UUID.randomUUID().toString() : id.trim();
    Member existing = findById(db, targetId);
    long createdAt = existing != null ? existing.createdAt : System.currentTimeMillis();

    ContentValues v = new ContentValues();
    v.put("id", targetId);
    v.put("name", cleanName);
    v.put("role_note", cleanRole);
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

  public static JSONArray exportJson(SQLiteDatabase db) throws JSONException {
    ensure(db);
    JSONArray array = new JSONArray();
    for (Member member : list(db)) {
      JSONObject o = new JSONObject();
      o.put("id", member.id);
      o.put("name", member.name);
      o.put("roleNote", member.roleNote);
      o.put("sortOrder", member.sortOrder);
      o.put("createdAt", member.createdAt);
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
        String roleNote = o.optString("roleNote", "").trim();
        int sortOrder = o.optInt("sortOrder", i);
        long createdAt = o.optLong("createdAt", System.currentTimeMillis());

        ContentValues v = new ContentValues();
        v.put("id", id);
        v.put("name", name);
        v.put("role_note", roleNote);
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

  public static void choose(Activity activity, String selectedId, Consumer<String> onConfirm) {
    List<Member> members;
    try (Ledger ledger = new Ledger(activity)) {
      members = list(ledger.getReadableDatabase());
    }

    String[] labels = new String[members.size() + 1];
    labels[0] = "不指定成员";
    int checkedIndex = 0;
    String normalizedSelected = selectedId == null ? "" : selectedId.trim();
    for (int i = 0; i < members.size(); i++) {
      Member m = members.get(i);
      labels[i + 1] = m.displayLabel();
      if (m.id.equals(normalizedSelected)) {
        checkedIndex = i + 1;
      }
    }

    final int[] selection = {checkedIndex};
    new MaterialAlertDialogBuilder(activity)
        .setTitle("选择成员")
        .setSingleChoiceItems(labels, checkedIndex, (dialog, which) -> selection[0] = which)
        .setNeutralButton("管理成员", (d, w) -> openManageActivity(activity))
        .setNegativeButton("取消", null)
        .setPositiveButton("确定", (d, w) -> {
          String chosenId = selection[0] <= 0 ? "" : members.get(selection[0] - 1).id;
          if (onConfirm != null) {
            onConfirm.accept(chosenId);
          }
        })
        .show();
  }

  private static void openManageActivity(Activity activity) {
    try {
      activity.startActivity(new Intent(activity, MembersActivity.class));
    } catch (Exception e) {
      Toast.makeText(activity, "成员管理页面尚未注册", Toast.LENGTH_SHORT).show();
    }
  }

  private static int nextSortOrder(SQLiteDatabase db) {
    try (Cursor c = db.rawQuery(
        "SELECT COALESCE(MAX(sort_order), -1) + 1 FROM " + TABLE, null)) {
      if (c.moveToFirst()) return c.getInt(0);
    }
    return 0;
  }
}
