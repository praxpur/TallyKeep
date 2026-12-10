package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Recurring task enhancements: legacy task migration with summary, soft-delete trash bin
 * (move/restore/purge), and custom task sort ordering.
 */
final class RecurringEnhancements {
  static final String SORT_PREFS_NAME = "recurring_sort_prefs";
  private static final String KEY_TASK_ORDER = "task_order";

  private RecurringEnhancements() {}

  static final class TrashItem {
    final String id;
    final String name;
    final String rawJson;
    final long deletedAt;

    TrashItem(String id, String name, String rawJson, long deletedAt) {
      this.id = id;
      this.name = name;
      this.rawJson = rawJson;
      this.deletedAt = deletedAt;
    }

    String summaryLine() {
      try {
        JSONObject root = new JSONObject(rawJson);
        JSONObject task = root.optJSONObject("task");
        if (task != null) {
          String amount = task.optString("amount", "");
          String dir = "income".equals(task.optString("direction")) ? "收入" : "支出";
          String unit = task.optString("unit", "month");
          int interval = task.optInt("interval_value", 1);
          String unitLabel =
              "day".equals(unit)
                  ? "天"
                  : "week".equals(unit)
                      ? "周"
                      : "month".equals(unit)
                          ? "个月"
                          : "quarter".equals(unit) ? "个季度" : "年";
          return dir + " ¥" + amount + " · 每 " + interval + " " + unitLabel;
        }
      } catch (Exception ignored) {
      }
      return "已删除的周期任务";
    }
  }

  static void ensure(SQLiteDatabase db) {
    RecurringStore.ensure(db);
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS recurring_trash("
            + "id TEXT PRIMARY KEY,"
            + "name TEXT NOT NULL,"
            + "raw_json TEXT NOT NULL,"
            + "deleted_at INTEGER NOT NULL)");
  }

  private static SharedPreferences sortPrefs(Context context) {
    return context
        .getApplicationContext()
        .getSharedPreferences(SORT_PREFS_NAME, Context.MODE_PRIVATE);
  }

  static List<String> getSortOrder(Context context) {
    List<String> order = new ArrayList<>();
    if (context == null) return order;
    String raw = sortPrefs(context).getString(KEY_TASK_ORDER, "[]");
    try {
      JSONArray arr = new JSONArray(raw);
      for (int i = 0; i < arr.length(); i++) {
        String id = arr.optString(i, "").trim();
        if (!id.isEmpty() && !order.contains(id)) order.add(id);
      }
    } catch (JSONException ignored) {
    }
    return order;
  }

  static void saveSortOrder(Context context, List<String> orderedIds) {
    if (context == null) return;
    JSONArray arr = new JSONArray();
    if (orderedIds != null) {
      for (String id : orderedIds) {
        if (id != null && !id.trim().isEmpty()) arr.put(id.trim());
      }
    }
    sortPrefs(context).edit().putString(KEY_TASK_ORDER, arr.toString()).apply();
  }

  static List<RecurringStore.Task> sortTasks(
      Context context, List<RecurringStore.Task> tasks) {
    if (tasks == null || tasks.isEmpty()) return new ArrayList<>();
    List<String> customOrder = getSortOrder(context);
    if (customOrder.isEmpty()) return new ArrayList<>(tasks);

    Map<String, Integer> rank = new HashMap<>();
    for (int i = 0; i < customOrder.size(); i++) {
      rank.put(customOrder.get(i), i);
    }

    List<RecurringStore.Task> sorted = new ArrayList<>(tasks);
    sorted.sort(
        (a, b) -> {
          if (a.ended != b.ended) return a.ended ? 1 : -1;
          Integer ra = rank.get(a.id);
          Integer rb = rank.get(b.id);
          if (ra != null && rb != null) return Integer.compare(ra, rb);
          if (ra != null) return -1;
          if (rb != null) return 1;
          return Long.compare(a.anchor, b.anchor);
        });
    return sorted;
  }

  static boolean moveTaskOrder(
      Context context, List<RecurringStore.Task> currentList, String taskId, int delta) {
    if (context == null || currentList == null || currentList.isEmpty() || taskId == null) {
      return false;
    }
    List<String> ids = new ArrayList<>();
    for (RecurringStore.Task t : currentList) ids.add(t.id);
    int idx = ids.indexOf(taskId);
    int target = idx + delta;
    if (idx < 0 || target < 0 || target >= ids.size()) return false;
    Collections.swap(ids, idx, target);
    saveSortOrder(context, ids);
    return true;
  }

  static void moveToTrash(Context context, String taskId) throws JSONException {
    try (Ledger ledger = new Ledger(context)) {
      moveToTrash(ledger.getWritableDatabase(), taskId);
    }
    RecurringRunner.schedule(context);
  }

  static void moveToTrash(SQLiteDatabase db, String taskId) throws JSONException {
    ensure(db);
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      JSONObject taskJson = null;
      String name = "";
      try (Cursor c =
          db.rawQuery("SELECT * FROM recurring_tasks WHERE id=?", new String[] {taskId})) {
        if (!c.moveToFirst()) throw new IllegalStateException("周期任务不存在");
        taskJson = cursorRowToJson(c);
        name = c.getString(c.getColumnIndexOrThrow("name"));
      }

      JSONArray occurrences = new JSONArray();
      try (Cursor c =
          db.rawQuery(
              "SELECT * FROM recurring_occurrences WHERE task_id=? ORDER BY period_index",
              new String[] {taskId})) {
        while (c.moveToNext()) occurrences.put(cursorRowToJson(c));
      }

      JSONObject payload = new JSONObject();
      payload.put("task", taskJson);
      payload.put("occurrences", occurrences);

      ContentValues trash = new ContentValues();
      trash.put("id", taskId);
      trash.put("name", name);
      trash.put("raw_json", payload.toString());
      trash.put("deleted_at", System.currentTimeMillis());
      db.insertWithOnConflict("recurring_trash", null, trash, SQLiteDatabase.CONFLICT_REPLACE);

      db.delete("recurring_occurrences", "task_id=?", new String[] {taskId});
      db.delete("recurring_tasks", "id=?", new String[] {taskId});

      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  static void restoreFromTrash(Context context, String taskId) throws JSONException {
    try (Ledger ledger = new Ledger(context)) {
      restoreFromTrash(ledger.getWritableDatabase(), taskId);
    }
    RecurringRunner.schedule(context);
  }

  static void restoreFromTrash(SQLiteDatabase db, String taskId) throws JSONException {
    ensure(db);
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      String rawJson;
      try (Cursor c =
          db.rawQuery("SELECT raw_json FROM recurring_trash WHERE id=?", new String[] {taskId})) {
        if (!c.moveToFirst()) throw new IllegalStateException("回收站中不存在该任务");
        rawJson = c.getString(0);
      }

      if (existsById(db, "recurring_tasks", taskId)) {
        throw new IllegalStateException("周期任务已存在，无法恢复");
      }

      JSONObject payload = new JSONObject(rawJson);
      JSONObject task = payload.getJSONObject("task");
      ContentValues tv = new ContentValues();
      tv.put("id", task.getString("id"));
      tv.put("name", task.getString("name"));
      tv.put("amount", task.getString("amount"));
      tv.put("direction", task.getString("direction"));
      tv.put("category", task.getString("category"));
      tv.put("account_id", task.optString("account_id", ""));
      tv.put("remarks", task.optString("remarks", ""));
      tv.put("unit", task.getString("unit"));
      tv.put("interval_value", task.getInt("interval_value"));
      tv.put("anchor", task.getLong("anchor"));
      tv.put("zone", task.getString("zone"));
      tv.put("max_count", task.optInt("max_count", 0));
      tv.put("end_at", task.optLong("end_at", 0L));
      tv.put("next_index", task.optLong("next_index", 0L));
      tv.put("paused", task.optInt("paused", 0));
      tv.put("automatic", task.optInt("automatic", 0));
      tv.put("ended", task.optInt("ended", 0));
      tv.put("revision", task.optLong("revision", 0L));
      tv.put("last_error", task.optString("last_error", ""));
      tv.put("book_id", task.optString("book_id", ""));
      db.insertOrThrow("recurring_tasks", null, tv);

      JSONArray occurrences = payload.optJSONArray("occurrences");
      if (occurrences != null) {
        for (int i = 0; i < occurrences.length(); i++) {
          JSONObject occ = occurrences.getJSONObject(i);
          ContentValues ov = new ContentValues();
          ov.put("task_id", occ.getString("task_id"));
          ov.put("period_index", occ.getLong("period_index"));
          ov.put("bill_id", occ.getString("bill_id"));
          ov.put("due_at", occ.getLong("due_at"));
          ov.put("executed_at", occ.getLong("executed_at"));
          db.insertWithOnConflict(
              "recurring_occurrences", null, ov, SQLiteDatabase.CONFLICT_IGNORE);
        }
      }

      db.delete("recurring_trash", "id=?", new String[] {taskId});
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  static void deletePermanently(Context context, String taskId) {
    try (Ledger ledger = new Ledger(context)) {
      deletePermanently(ledger.getWritableDatabase(), taskId);
    }
  }

  static void deletePermanently(SQLiteDatabase db, String taskId) {
    ensure(db);
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      db.delete("recurring_trash", "id=?", new String[] {taskId});
      unlinkBillsForTask(db, taskId);
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
  }

  private static void unlinkBillsForTask(SQLiteDatabase db, String taskId) {
    if (taskId == null || taskId.isEmpty()) return;
    for (String table : new String[] {"bills", "recycled_bills"}) {
      if (!tableExists(db, table)) continue;
      try (Cursor c =
          db.rawQuery(
              "SELECT id, raw FROM " + table + " WHERE raw LIKE ?",
              new String[] {"%recurringTaskId%"})) {
        while (c.moveToNext()) {
          String billId = c.getString(0);
          try {
            JSONObject bill = new JSONObject(c.getString(1));
            if (taskId.equals(bill.optString("recurringTaskId", ""))) {
              bill.remove("recurringTaskId");
              bill.remove("recurringPeriod");
              ContentValues cv = new ContentValues();
              cv.put("raw", bill.toString());
              db.update(table, cv, "id=?", new String[] {billId});
            }
          } catch (JSONException ignored) {
          }
        }
      }
    }
  }

  static List<TrashItem> listTrash(SQLiteDatabase db) {
    ensure(db);
    List<TrashItem> items = new ArrayList<>();
    try (Cursor c =
        db.rawQuery(
            "SELECT id,name,raw_json,deleted_at FROM recurring_trash ORDER BY deleted_at DESC",
            null)) {
      while (c.moveToNext()) {
        items.add(new TrashItem(c.getString(0), c.getString(1), c.getString(2), c.getLong(3)));
      }
    }
    return items;
  }

  static void showTrashDialog(Activity a, Runnable onChanged) {
    if (a == null || a.isFinishing()) return;
    List<TrashItem> items;
    try (Ledger ledger = new Ledger(a)) {
      items = listTrash(ledger.getWritableDatabase());
    }

    SettingsUi ui = SettingsUi.create(a);
    if (items.isEmpty()) {
      showTintedDialog(
          new MaterialAlertDialogBuilder(a)
              .setTitle("周期任务回收站")
              .setMessage("回收站为空。")
              .setPositiveButton("关闭", null),
          ui,
          false);
      return;
    }

    LinearLayout listCol = ui.col();
    ui.pad(listCol, 18, 8, 18, 8);
    SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);

    final androidx.appcompat.app.AlertDialog[] holder = new androidx.appcompat.app.AlertDialog[1];
    for (int i = 0; i < items.size(); i++) {
      TrashItem item = items.get(i);
      LinearLayout card = ui.col();
      ui.pad(card, 14, 12, 14, 12);
      card.setBackground(ui.shape(ui.surface, 14f));

      card.addView(ui.label(item.name, 15, ui.text, true));
      TextView detail =
          ui.label(
              item.summaryLine() + "\n删除于 " + fmt.format(new Date(item.deletedAt)),
              12,
              ui.muted,
              false);
      ui.pad(detail, 0, 4, 0, 8);
      card.addView(detail);

      LinearLayout actions = ui.row();
      TextView restoreBtn = ui.label("恢复", 13, ui.accent, true);
      ui.pad(restoreBtn, 4, 6, 16, 6);
      restoreBtn.setOnClickListener(
          v -> {
            try {
              restoreFromTrash(a, item.id);
              Toast.makeText(a, "已恢复：" + item.name, Toast.LENGTH_SHORT).show();
              if (holder[0] != null) holder[0].dismiss();
              if (onChanged != null) onChanged.run();
              showTrashDialog(a, onChanged);
            } catch (Exception ex) {
              Toast.makeText(a, "恢复失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
            }
          });

      TextView purgeBtn = ui.label("彻底删除", 13, BudgetUiKit.errorColor(ui), true);
      ui.pad(purgeBtn, 8, 6, 8, 6);
      purgeBtn.setOnClickListener(
          v ->
              showTintedDialog(
                  new MaterialAlertDialogBuilder(a)
                      .setTitle("彻底删除？")
                      .setMessage("确定彻底删除「" + item.name + "」吗？此操作不可撤销。")
                      .setNegativeButton("取消", null)
                      .setPositiveButton(
                          "删除",
                          (d2, w2) -> {
                            deletePermanently(a, item.id);
                            Toast.makeText(a, "已彻底删除", Toast.LENGTH_SHORT).show();
                            if (holder[0] != null) holder[0].dismiss();
                            if (onChanged != null) onChanged.run();
                            showTrashDialog(a, onChanged);
                          }),
                  ui,
                  true));

      actions.addView(restoreBtn);
      actions.addView(purgeBtn);
      card.addView(actions);

      listCol.addView(card);
      if (i < items.size() - 1) ui.gap(listCol, 10);
    }

    ScrollView scroll = new ScrollView(a);
    scroll.addView(listCol);

    holder[0] =
        showTintedDialog(
            new MaterialAlertDialogBuilder(a)
                .setTitle("周期任务回收站（" + items.size() + "）")
                .setView(scroll)
                .setPositiveButton("关闭", null),
            ui,
            false);
  }

  private static AlertDialog showTintedDialog(
      MaterialAlertDialogBuilder builder, SettingsUi ui, boolean positiveDestructive) {
    AlertDialog dialog = builder.create();
    dialog.setOnShowListener(
        d -> {
          Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
          if (pos != null) {
            pos.setTextColor(positiveDestructive ? BudgetUiKit.errorColor(ui) : ui.accent);
          }
          Button neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
          if (neg != null) neg.setTextColor(ui.muted);
          Button neu = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
          if (neu != null) neu.setTextColor(ui.accent);
        });
    dialog.show();
    return dialog;
  }

  private static boolean tableExists(SQLiteDatabase db, String table) {
    try (Cursor c =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", new String[] {table})) {
      return c.moveToFirst();
    }
  }

  private static boolean existsById(SQLiteDatabase db, String table, String id) {
    if (!tableExists(db, table)) return false;
    try (Cursor c = db.rawQuery("SELECT 1 FROM " + table + " WHERE id=?", new String[] {id})) {
      return c.moveToFirst();
    }
  }

  private static JSONObject cursorRowToJson(Cursor c) throws JSONException {
    JSONObject row = new JSONObject();
    for (int i = 0; i < c.getColumnCount(); i++) {
      String col = c.getColumnName(i);
      if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) {
        row.put(col, c.getLong(i));
      } else {
        row.put(col, c.getString(i));
      }
    }
    return row;
  }
}
