package cn.localledger.app;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Built-in and user-defined account types aligned with the account-creation flow. */
final class AccountTypes {

  static final class Spec {
    final String id;
    final String name;
    final String subtitle;
    final String iconKey;
    final boolean credit;
    final boolean cardAccount;
    final boolean borrowAccount;
    final boolean builtIn;

    Spec(String id, String name, String subtitle, String iconKey,
         boolean credit, boolean cardAccount, boolean borrowAccount, boolean builtIn) {
      this.id = id;
      this.name = name;
      this.subtitle = subtitle;
      this.iconKey = iconKey;
      this.credit = credit;
      this.cardAccount = cardAccount;
      this.borrowAccount = borrowAccount;
      this.builtIn = builtIn;
    }
  }

  static final List<Spec> BUILT_IN = Collections.unmodifiableList(Arrays.asList(
      new Spec("builtin:cash", "现金", "", "@account:cash", false, false, false, true),
      new Spec("builtin:debit", "储蓄卡", "银行储蓄卡、借记卡", "@account:card", false, true, false, true),
      new Spec("builtin:credit", "信用账户", "银行信用卡、花呗、美团月付等", "@account:credit", true, true, false, true),
      new Spec("builtin:online", "网络账户", "支付宝、微信钱包、QQ钱包等", "@account:online", false, false, false, true),
      new Spec("builtin:invest", "投资账户", "理财、基金、股票等", "@account:card4", false, false, false, true),
      new Spec("builtin:prepaid", "储值卡", "购物卡、餐卡、加油卡等", "@account:card3", false, true, false, true),
      new Spec("builtin:virtual", "虚拟账户", "积分、游戏币等虚拟资产", "@account:cloud", false, false, false, true),
      new Spec("builtin:borrow", "借贷", "借款还款、债务债权、押金等", "@account:borrow", false, false, true, true)
  ));

  private AccountTypes() {}

  static void ensure(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS custom_account_types("
        + "id TEXT PRIMARY KEY,"
        + "name TEXT NOT NULL UNIQUE,"
        + "remark TEXT NOT NULL DEFAULT '',"
        + "sort_order INTEGER NOT NULL DEFAULT 0)");
  }

  static boolean isBuiltInName(String name) {
    if (name == null) return false;
    String trimmed = name.trim();
    for (Spec spec : BUILT_IN) {
      if (spec.name.equals(trimmed)) return true;
    }
    return false;
  }

  static List<Spec> listAll(SQLiteDatabase db) {
    ensure(db);
    ArrayList<Spec> out = new ArrayList<>(BUILT_IN);
    try (Cursor c = db.rawQuery(
        "SELECT id,name,remark FROM custom_account_types ORDER BY sort_order,rowid", null)) {
      while (c.moveToNext()) {
        out.add(new Spec(c.getString(0), c.getString(1), c.getString(2),
            "@account:custom", false, false, false, false));
      }
    }
    return out;
  }

  static Spec resolveByName(SQLiteDatabase db, String name) {
    String target = name == null ? "" : name.trim();
    for (Spec spec : BUILT_IN) {
      if (spec.name.equals(target)) return spec;
    }
    if (db != null && !target.isEmpty()) {
      ensure(db);
      try (Cursor c = db.rawQuery(
          "SELECT id,name,remark FROM custom_account_types WHERE name=?", new String[]{target})) {
        if (c.moveToFirst()) {
          return new Spec(c.getString(0), c.getString(1), c.getString(2),
              "@account:custom", false, false, false, false);
        }
      }
    }
    boolean legacyCredit = "信用卡".equals(target) || "信用账户".equals(target);
    return new Spec("legacy:" + target, target.isEmpty() ? "现金" : target, "",
        legacyCredit ? "@account:credit" : "@account:cash", legacyCredit, legacyCredit, false, false);
  }

  static Spec findCustomById(SQLiteDatabase db, String id) {
    if (id == null || id.trim().isEmpty()) return null;
    ensure(db);
    try (Cursor c = db.rawQuery(
        "SELECT id,name,remark FROM custom_account_types WHERE id=?", new String[]{id})) {
      if (c.moveToFirst()) {
        return new Spec(c.getString(0), c.getString(1), c.getString(2),
            "@account:custom", false, false, false, false);
      }
    }
    return null;
  }

  static String saveCustom(SQLiteDatabase db, String existingId, String rawName, String rawRemark) {
    ensure(db);
    AccountOverviewController.initTables(db);
    AccountRecycleBin.ensure(db);
    String name = rawName == null ? "" : rawName.trim();
    String remark = rawRemark == null ? "" : rawRemark.trim();
    if (name.isEmpty()) throw new IllegalArgumentException("请输入账户类型名称");
    if (name.length() > 30) throw new IllegalArgumentException("类型名称不能超过 30 字");
    if (remark.length() > 100) throw new IllegalArgumentException("类型说明不能超过 100 字");
    if (isBuiltInName(name)) throw new IllegalArgumentException("已存在同名的类型，请修改后再试");

    try (Cursor dup = db.rawQuery(
        "SELECT id FROM custom_account_types WHERE name=?", new String[]{name})) {
      if (dup.moveToFirst() && !dup.getString(0).equals(existingId)) {
        throw new IllegalArgumentException("已存在同名的类型，请修改后再试");
      }
    }

    String id = existingId == null || existingId.trim().isEmpty()
        ? UUID.randomUUID().toString()
        : existingId.trim();

    db.beginTransaction();
    try {
      String previousName = null;
      if (existingId != null && !existingId.trim().isEmpty()) {
        try (Cursor cur = db.rawQuery(
            "SELECT name FROM custom_account_types WHERE id=?", new String[]{id})) {
          if (!cur.moveToFirst()) throw new IllegalStateException("账户类型不存在");
          previousName = cur.getString(0);
        }
        ContentValues update = new ContentValues();
        update.put("name", name);
        update.put("remark", remark);
        if (db.update("custom_account_types", update, "id=?", new String[]{id}) != 1) {
          throw new IllegalStateException("账户类型不存在");
        }
        if (previousName != null && !previousName.equals(name)) {
          ContentValues groupUpdate = new ContentValues();
          groupUpdate.put("account_group", name);
          db.update("asset_accounts", groupUpdate, "account_group=?", new String[]{previousName});
          renameRecycledGroup(db, previousName, name);
        }
      } else {
        int nextOrder = 0;
        try (Cursor order = db.rawQuery(
            "SELECT COALESCE(MAX(sort_order),-1)+1 FROM custom_account_types", null)) {
          if (order.moveToFirst()) nextOrder = order.getInt(0);
        }
        ContentValues insert = new ContentValues();
        insert.put("id", id);
        insert.put("name", name);
        insert.put("remark", remark);
        insert.put("sort_order", nextOrder);
        db.insertOrThrow("custom_account_types", null, insert);
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
    return id;
  }

  private static void renameRecycledGroup(SQLiteDatabase db, String fromName, String toName) {
    try (Cursor c = db.rawQuery("SELECT id,raw FROM recycled_accounts", null)) {
      while (c.moveToNext()) {
        try {
          JSONObject account = new JSONObject(c.getString(1));
          if (fromName.equals(account.optString("account_group"))) {
            account.put("account_group", toName);
            ContentValues cv = new ContentValues();
            cv.put("raw", account.toString());
            db.update("recycled_accounts", cv, "id=?", new String[]{c.getString(0)});
          }
        } catch (JSONException ignored) {
        }
      }
    }
  }

  static void deleteCustom(SQLiteDatabase db, String id) {
    ensure(db);
    AccountOverviewController.initTables(db);
    AccountRecycleBin.ensure(db);
    Spec existing = findCustomById(db, id);
    if (existing == null) throw new IllegalStateException("账户类型不存在");

    ArrayList<String> usedNames = new ArrayList<>();
    try (Cursor c = db.rawQuery(
        "SELECT name FROM asset_accounts WHERE account_group=? ORDER BY sort_order,rowid",
        new String[]{existing.name})) {
      while (c.moveToNext()) usedNames.add(c.getString(0));
    }
    try (Cursor c = db.rawQuery("SELECT raw FROM recycled_accounts", null)) {
      while (c.moveToNext()) {
        try {
          JSONObject obj = new JSONObject(c.getString(0));
          if (existing.name.equals(obj.optString("account_group"))) {
            usedNames.add(obj.optString("name", "已删除账户") + "（回收站）");
          }
        } catch (JSONException ignored) {
        }
      }
    }
    if (!usedNames.isEmpty()) {
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < usedNames.size(); i++) {
        if (i > 0) sb.append("、");
        sb.append(usedNames.get(i));
      }
      throw new IllegalStateException("该类型下已存在账户：" + sb
          + "。请先将上述账户修改为其他类型或彻底删除。");
    }
    if (db.delete("custom_account_types", "id=?", new String[]{id}) != 1) {
      throw new IllegalStateException("账户类型不存在");
    }
  }

  static void writeBackup(SQLiteDatabase db, JSONObject root) throws JSONException {
    ensure(db);
    JSONArray rows = new JSONArray();
    try (Cursor c = db.rawQuery(
        "SELECT id,name,remark,sort_order FROM custom_account_types ORDER BY sort_order,rowid", null)) {
      while (c.moveToNext()) {
        JSONObject item = new JSONObject();
        item.put("id", c.getString(0));
        item.put("name", c.getString(1));
        item.put("remark", c.getString(2));
        item.put("sort_order", c.getInt(3));
        rows.put(item);
      }
    }
    root.put("custom_account_types", rows);
  }

  static void readBackup(SQLiteDatabase db, JSONObject root) throws JSONException {
    ensure(db);
    if (!root.has("custom_account_types")) return;
    if (!(root.opt("custom_account_types") instanceof JSONArray)) {
      throw new JSONException("自定义账户类型备份格式无效");
    }
    JSONArray rows = root.getJSONArray("custom_account_types");
    Set<String> seenIds = new HashSet<>();
    Set<String> seenNames = new HashSet<>();
    for (int i = 0; i < rows.length(); i++) {
      JSONObject item = rows.getJSONObject(i);
      String id = item.getString("id").trim();
      String name = item.getString("name").trim();
      String remark = item.optString("remark", "").trim();
      int sortOrder = item.optInt("sort_order", i);
      if (id.isEmpty() || name.isEmpty() || name.length() > 30 || remark.length() > 100
          || isBuiltInName(name) || !seenIds.add(id) || !seenNames.add(name)) {
        throw new JSONException("自定义账户类型备份无效");
      }
      try (Cursor byId = db.rawQuery("SELECT name FROM custom_account_types WHERE id=?", new String[]{id})) {
        if (byId.moveToFirst()) continue;
      }
      try (Cursor byName = db.rawQuery("SELECT id FROM custom_account_types WHERE name=?", new String[]{name})) {
        if (byName.moveToFirst()) continue;
      }
      ContentValues cv = new ContentValues();
      cv.put("id", id);
      cv.put("name", name);
      cv.put("remark", remark);
      cv.put("sort_order", sortOrder);
      db.insertWithOnConflict("custom_account_types", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
    }
  }
}
