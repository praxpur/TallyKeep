package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.sqlite.SQLiteDatabase;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Automatic monthly budget rollover settings, idempotent rollover execution,
 * and backup JSON import/export.
 */
final class BudgetRollover {
  static final String PREFS_NAME = "budget_rollover_prefs";
  static final String KEY_AUTO_ROLLOVER = "autoRolloverEnabled";
  static final String KEY_CARRY_UNUSED = "carryUnusedBalance";
  static final String KEY_LAST_ROLLED_MONTH = "lastRolledMonth";

  private BudgetRollover() {}

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  static boolean isAutoRolloverEnabled(Context context) {
    return prefs(context).getBoolean(KEY_AUTO_ROLLOVER, false);
  }

  static void setAutoRolloverEnabled(Context context, boolean enabled) {
    prefs(context).edit().putBoolean(KEY_AUTO_ROLLOVER, enabled).apply();
  }

  static boolean isCarryUnusedBalance(Context context) {
    return prefs(context).getBoolean(KEY_CARRY_UNUSED, false);
  }

  static void setCarryUnusedBalance(Context context, boolean carry) {
    prefs(context).edit().putBoolean(KEY_CARRY_UNUSED, carry).apply();
  }

  static String getLastRolledMonth(Context context) {
    return prefs(context).getString(KEY_LAST_ROLLED_MONTH, "");
  }

  static void setLastRolledMonth(Context context, String month) {
    String clean = (month == null || month.trim().isEmpty()) ? "" : BudgetStore.month(month.trim());
    prefs(context).edit().putString(KEY_LAST_ROLLED_MONTH, clean).apply();
  }

  /**
   * Idempotently copies previous month's non-transfer monthly budgets into {@code targetMonth}
   * when auto-rollover is enabled. Returns the number of newly created budgets.
   */
  static int applyIfNeeded(Context context, SQLiteDatabase db, String targetMonth)
      throws Exception {
    return applyIfNeeded(context, db, targetMonth, YearMonth.now().toString());
  }

  static int applyIfNeeded(
      Context context, SQLiteDatabase db, String targetMonth, String currentMonth)
      throws Exception {
    if (context == null || db == null) return 0;
    String cleanTarget = BudgetStore.month(targetMonth);
    String cleanCurrent =
        (currentMonth == null || currentMonth.trim().isEmpty())
            ? YearMonth.now().toString()
            : BudgetStore.month(currentMonth);
    if (!cleanTarget.equals(cleanCurrent)) return 0;
    if (!isAutoRolloverEnabled(context)) return 0;

    String lastRolled = getLastRolledMonth(context);
    if (cleanTarget.equals(lastRolled)) return 0;

    boolean carryUnused = isCarryUnusedBalance(context);
    BudgetStore.ensure(db);

    String sourceMonth = YearMonth.parse(cleanTarget).minusMonths(1).toString();
    List<BudgetStore.Budget> prevBudgets =
        filterActiveMonthly(BudgetStore.list(db, sourceMonth), sourceMonth);
    if (prevBudgets.isEmpty()) {
      String fallbackMonth = findLatestPriorMonthlyBudgetMonth(db, cleanTarget);
      if (fallbackMonth != null) {
        sourceMonth = fallbackMonth;
        prevBudgets = filterActiveMonthly(BudgetStore.list(db, sourceMonth), sourceMonth);
      }
    }

    List<BudgetStore.Budget> existingTarget = BudgetStore.list(db, cleanTarget);

    Set<String> existingKeys = new HashSet<>();
    for (BudgetStore.Budget b : existingTarget) {
      if (BudgetStore.PERIOD_MONTH.equals(b.periodType) && cleanTarget.equals(b.month)) {
        existingKeys.add(dedupKey(b));
      }
    }

    int created = 0;
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      for (BudgetStore.Budget b : prevBudgets) {
        if (existingKeys.contains(dedupKey(b))) continue;

        BudgetStore.Spec spec = b.toSpec();
        spec.month = cleanTarget;
        spec.startDate = "";
        spec.endDate = "";
        if (carryUnused || b.carryOver) {
          BigDecimal unused = b.remaining().max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
          spec.carriedAmount = unused.toPlainString();
        } else {
          spec.carriedAmount = "0.00";
        }

        ContentValues cv =
            BudgetStore.definitionValues(UUID.randomUUID().toString(), spec, 0);
        db.insertOrThrow("budget_definitions", null, cv);
        existingKeys.add(dedupKey(b));
        created++;
      }
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }

    setLastRolledMonth(context, cleanTarget);
    return created;
  }

  private static List<BudgetStore.Budget> filterActiveMonthly(
      List<BudgetStore.Budget> all, String month) {
    List<BudgetStore.Budget> out = new java.util.ArrayList<>();
    for (BudgetStore.Budget b : all) {
      if (BudgetStore.PERIOD_MONTH.equals(b.periodType)
          && month.equals(b.month)
          && !b.hidden) {
        out.add(b);
      }
    }
    return out;
  }

  private static String findLatestPriorMonthlyBudgetMonth(SQLiteDatabase db, String targetMonth) {
    try (android.database.Cursor c =
        db.rawQuery(
            "SELECT DISTINCT month FROM budget_definitions "
                + "WHERE period_type=? AND hidden=0 AND month<? ORDER BY month DESC LIMIT 1",
            new String[] {BudgetStore.PERIOD_MONTH, targetMonth})) {
      if (c.moveToFirst()) {
        String candidate = c.getString(0);
        if (candidate != null && !candidate.trim().isEmpty()) {
          return BudgetStore.month(candidate);
        }
      }
    } catch (Exception ignored) {
    }
    return null;
  }

  private static String dedupKey(BudgetStore.Budget b) {
    return b.name + "|" + b.kind + "|" + b.category + "|" + b.account;
  }

  static void showSettings(Activity a, Runnable onChanged) {
    if (a == null || a.isFinishing()) return;
    SettingsUi ui = SettingsUi.create(a);
    LinearLayout root = ui.col();
    ui.pad(root, 20, 8, 20, 8);

    boolean autoEnabled = isAutoRolloverEnabled(a);
    boolean carryEnabled = isCarryUnusedBalance(a);
    String lastRolled = getLastRolledMonth(a);

    Switch autoSwitch = new Switch(a);
    autoSwitch.setChecked(autoEnabled);

    Switch carrySwitch = new Switch(a);
    carrySwitch.setChecked(carryEnabled);
    carrySwitch.setEnabled(autoEnabled);

    autoSwitch.setOnCheckedChangeListener((btn, checked) -> carrySwitch.setEnabled(checked));

    root.addView(
        switchRow(ui, "开启每月自动结转", "进入新月份时自动复制上月月度预算", autoSwitch));
    ui.gap(root, 10);
    root.addView(
        switchRow(ui, "结转上月剩余额度", "将上月未使用的正数余额计入本月结转金额", carrySwitch));
    ui.gap(root, 12);

    TextView status =
        ui.label(
            "最近自动结转月份：" + (lastRolled.isEmpty() ? "尚未执行" : lastRolled),
            12,
            ui.muted,
            false);
    ui.pad(status, 4, 2, 4, 2);
    root.addView(status);

    new MaterialAlertDialogBuilder(a)
        .setTitle("预算自动结转")
        .setView(root)
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "保存",
            (dlg, w) -> {
              setAutoRolloverEnabled(a, autoSwitch.isChecked());
              setCarryUnusedBalance(a, carrySwitch.isChecked());
              Toast.makeText(a, "预算结转设置已保存", Toast.LENGTH_SHORT).show();
              if (onChanged != null) onChanged.run();
            })
        .show();
  }

  private static LinearLayout switchRow(
      SettingsUi ui, String title, String subtitle, Switch toggle) {
    LinearLayout card = ui.row();
    ui.pad(card, 14, 12, 14, 12);
    card.setBackground(ui.shape(ui.surface, 14f));

    LinearLayout textCol = ui.col();
    textCol.addView(ui.label(title, 15, ui.text, true));
    TextView sub = ui.label(subtitle, 12, ui.muted, false);
    ui.pad(sub, 0, 2, 0, 0);
    textCol.addView(sub);

    card.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1));
    card.addView(toggle);
    card.setOnClickListener(
        v -> {
          if (toggle.isEnabled()) toggle.toggle();
        });
    return card;
  }

  static JSONObject exportJson(Context context) throws JSONException {
    JSONObject obj = new JSONObject();
    obj.put(KEY_AUTO_ROLLOVER, isAutoRolloverEnabled(context));
    obj.put(KEY_CARRY_UNUSED, isCarryUnusedBalance(context));
    obj.put(KEY_LAST_ROLLED_MONTH, getLastRolledMonth(context));
    return obj;
  }

  static void importJson(Context context, JSONObject root) throws JSONException {
    if (context == null || root == null) return;
    boolean autoEnabled = root.optBoolean(KEY_AUTO_ROLLOVER, false);
    boolean carryUnused = root.optBoolean(KEY_CARRY_UNUSED, false);
    String lastRolled = root.optString(KEY_LAST_ROLLED_MONTH, "").trim();
    if (!lastRolled.isEmpty()) {
      BudgetStore.month(lastRolled);
    }
    prefs(context)
        .edit()
        .putBoolean(KEY_AUTO_ROLLOVER, autoEnabled)
        .putBoolean(KEY_CARRY_UNUSED, carryUnused)
        .putString(KEY_LAST_ROLLED_MONTH, lastRolled)
        .apply();
  }
}
