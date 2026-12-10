package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/** SharedPreferences-backed home page module ordering, visibility, and recent-item limit. */
public final class HomeCustomization {
  public static final String PREFS_NAME = "home_customization";

  public static final String MODULE_SUMMARY = "summary";
  public static final String MODULE_CALENDAR = "calendar";
  public static final String MODULE_RECENT = "recent";
  public static final String MODULE_BUDGET = "budget";
  public static final String DEFAULT_MODULE_ORDER = "summary,calendar,recent,budget";
  public static final int DEFAULT_RECENT_LIMIT = 4;

  private static final String KEY_MODULE_ORDER = "moduleOrder";
  private static final String KEY_SHOW_CALENDAR_CARD = "showCalendarCard";
  private static final String KEY_SHOW_BUDGET_CARD = "showBudgetCard";
  private static final String KEY_HIDE_BUDGET_MORE = "hideBudgetMore";
  private static final String KEY_SHOW_QUICK_ENTRY = "showQuickEntry";
  private static final String KEY_RECENT_LIMIT = "recentLimit";

  private static final List<String> ALL_MODULES =
      Arrays.asList(MODULE_SUMMARY, MODULE_CALENDAR, MODULE_RECENT, MODULE_BUDGET);
  private static final int[] RECENT_LIMIT_VALUES = {4, 6, 10, 20};
  private static final String[] RECENT_LIMIT_LABELS = {"4 条", "6 条", "10 条", "20 条"};

  private HomeCustomization() {}

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public static String getModuleOrder(Context context) {
    return normalizeOrder(prefs(context).getString(KEY_MODULE_ORDER, DEFAULT_MODULE_ORDER));
  }

  public static List<String> getModuleOrderList(Context context) {
    return parseOrderList(getModuleOrder(context));
  }

  public static void setModuleOrder(Context context, String order) {
    prefs(context).edit().putString(KEY_MODULE_ORDER, normalizeOrder(order)).apply();
  }

  public static void setModuleOrderList(Context context, List<String> modules) {
    if (modules == null || modules.isEmpty()) {
      setModuleOrder(context, DEFAULT_MODULE_ORDER);
      return;
    }
    setModuleOrder(context, joinOrder(modules));
  }

  public static boolean isShowCalendarCard(Context context) {
    return prefs(context).getBoolean(KEY_SHOW_CALENDAR_CARD, true);
  }

  public static void setShowCalendarCard(Context context, boolean value) {
    prefs(context).edit().putBoolean(KEY_SHOW_CALENDAR_CARD, value).apply();
  }

  public static boolean isShowBudgetCard(Context context) {
    return prefs(context).getBoolean(KEY_SHOW_BUDGET_CARD, true);
  }

  public static void setShowBudgetCard(Context context, boolean value) {
    prefs(context).edit().putBoolean(KEY_SHOW_BUDGET_CARD, value).apply();
  }

  public static boolean isHideBudgetMore(Context context) {
    return prefs(context).getBoolean(KEY_HIDE_BUDGET_MORE, false);
  }

  public static void setHideBudgetMore(Context context, boolean value) {
    prefs(context).edit().putBoolean(KEY_HIDE_BUDGET_MORE, value).apply();
  }

  public static boolean isShowQuickEntry(Context context) {
    return prefs(context).getBoolean(KEY_SHOW_QUICK_ENTRY, false);
  }

  public static void setShowQuickEntry(Context context, boolean value) {
    prefs(context).edit().putBoolean(KEY_SHOW_QUICK_ENTRY, value).apply();
  }

  public static int getRecentLimit(Context context) {
    return normalizeRecentLimit(prefs(context).getInt(KEY_RECENT_LIMIT, DEFAULT_RECENT_LIMIT));
  }

  public static void setRecentLimit(Context context, int limit) {
    prefs(context).edit().putInt(KEY_RECENT_LIMIT, normalizeRecentLimit(limit)).apply();
  }

  public static String getModuleLabel(String module) {
    if (MODULE_SUMMARY.equals(module)) return "收支概览";
    if (MODULE_CALENDAR.equals(module)) return "日历视图";
    if (MODULE_RECENT.equals(module)) return "最近明细";
    if (MODULE_BUDGET.equals(module)) return "预算进度";
    return module == null ? "" : module;
  }

  public static JSONObject exportJson(Context context) {
    JSONObject out = new JSONObject();
    try {
      out.put(KEY_MODULE_ORDER, getModuleOrder(context));
      out.put(KEY_SHOW_CALENDAR_CARD, isShowCalendarCard(context));
      out.put(KEY_SHOW_BUDGET_CARD, isShowBudgetCard(context));
      out.put(KEY_HIDE_BUDGET_MORE, isHideBudgetMore(context));
      out.put(KEY_SHOW_QUICK_ENTRY, isShowQuickEntry(context));
      out.put(KEY_RECENT_LIMIT, getRecentLimit(context));
    } catch (JSONException ignored) {
    }
    return out;
  }

  public static void importJson(Context context, JSONObject json) {
    if (context == null || json == null) return;
    SharedPreferences.Editor editor = prefs(context).edit();
    if (json.has(KEY_MODULE_ORDER)) {
      editor.putString(
          KEY_MODULE_ORDER, normalizeOrder(json.optString(KEY_MODULE_ORDER, DEFAULT_MODULE_ORDER)));
    }
    if (json.has(KEY_SHOW_CALENDAR_CARD)) {
      editor.putBoolean(KEY_SHOW_CALENDAR_CARD, json.optBoolean(KEY_SHOW_CALENDAR_CARD, true));
    }
    if (json.has(KEY_SHOW_BUDGET_CARD)) {
      editor.putBoolean(KEY_SHOW_BUDGET_CARD, json.optBoolean(KEY_SHOW_BUDGET_CARD, true));
    }
    if (json.has(KEY_HIDE_BUDGET_MORE)) {
      editor.putBoolean(KEY_HIDE_BUDGET_MORE, json.optBoolean(KEY_HIDE_BUDGET_MORE, false));
    }
    if (json.has(KEY_SHOW_QUICK_ENTRY)) {
      editor.putBoolean(KEY_SHOW_QUICK_ENTRY, json.optBoolean(KEY_SHOW_QUICK_ENTRY, false));
    }
    if (json.has(KEY_RECENT_LIMIT)) {
      editor.putInt(
          KEY_RECENT_LIMIT,
          normalizeRecentLimit(json.optInt(KEY_RECENT_LIMIT, DEFAULT_RECENT_LIMIT)));
    }
    editor.apply();
  }

  public static void show(Activity a, Runnable onChanged) {
    SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_HOME_CUSTOMIZATION);
  }

  static void renderPage(Activity a, SettingsUi ui, LinearLayout body) {
    body.addView(ui.sectionTitle("首页模块顺序"));

    List<String> workingOrder = new ArrayList<>(getModuleOrderList(a));
    LinearLayout orderContainer = ui.col();
    body.addView(orderContainer);
    renderOrderRows(a, ui, orderContainer, workingOrder);

    body.addView(ui.sectionTitle("显示选项"));
    LinearLayout switchGroup = ui.col();
    MaterialSwitch showCalendar = ui.switchRow(
        switchGroup, "显示日历卡片", "首页展示每日收支日历摘要", isShowCalendarCard(a), 0);
    ui.gap(switchGroup, 2);
    MaterialSwitch showBudget = ui.switchRow(
        switchGroup, "显示预算卡片", "首页展示预算与目标进度", isShowBudgetCard(a), 1);
    ui.gap(switchGroup, 2);
    MaterialSwitch hideBudgetMore = ui.switchRow(
        switchGroup, "隐藏「更多预算」按钮", "隐藏后可通过长按预算进入更多预算界面", isHideBudgetMore(a), 1);
    ui.gap(switchGroup, 2);
    MaterialSwitch showQuickEntry = ui.switchRow(
        switchGroup, "显示快捷记账入口", "首页顶部提供快速记账胶囊按钮", isShowQuickEntry(a), 2);
    body.addView(switchGroup);

    body.addView(ui.sectionTitle("最近明细显示数量"));
    int initialLimitIdx = indexOfRecentLimit(getRecentLimit(a));
    final int[] selectedLimitIdx = new int[]{initialLimitIdx};
    body.addView(
        ui.toggleGroup(RECENT_LIMIT_LABELS, initialLimitIdx, selectedLimitIdx),
        new LinearLayout.LayoutParams(-1, -2));

    ui.gap(body, 20);
    body.addView(
        ui.primaryButton(
            "保存",
            () -> {
              int limitIdx =
                  Math.max(0, Math.min(RECENT_LIMIT_VALUES.length - 1, selectedLimitIdx[0]));
              prefs(a)
                  .edit()
                  .putString(KEY_MODULE_ORDER, joinOrder(workingOrder))
                  .putBoolean(KEY_SHOW_CALENDAR_CARD, showCalendar.isChecked())
                  .putBoolean(KEY_SHOW_BUDGET_CARD, showBudget.isChecked())
                  .putBoolean(KEY_HIDE_BUDGET_MORE, hideBudgetMore.isChecked())
                  .putBoolean(KEY_SHOW_QUICK_ENTRY, showQuickEntry.isChecked())
                  .putInt(KEY_RECENT_LIMIT, RECENT_LIMIT_VALUES[limitIdx])
                  .apply();
              a.finish();
            }),
        new LinearLayout.LayoutParams(-1, -2));
  }

  private static void styleMoveChip(TextView chip, SettingsUi ui, boolean enabled) {
    int bg = enabled ? (ui.dark ? 0xFF184974 : 0xFFD1E4FF) : BudgetUiKit.surfaceHighColor(ui);
    int fg = enabled ? (ui.dark ? 0xFFD1E4FF : 0xFF184974) : BudgetUiKit.outlineColor(ui);
    chip.setTextColor(fg);
    chip.setBackground(ui.shape(bg, 16));
    chip.setGravity(Gravity.CENTER);
    chip.setMinimumWidth(ui.dp(34));
    chip.setMinimumHeight(ui.dp(32));
    chip.setEnabled(enabled);
  }

  private static void renderOrderRows(
      Activity a, SettingsUi ui, LinearLayout container, List<String> order) {
    container.removeAllViews();
    int count = order.size();
    for (int i = 0; i < count; i++) {
      final int index = i;
      int mode = count == 1 ? 3 : (i == 0 ? 0 : (i == count - 1 ? 2 : 1));
      LinearLayout row = ui.row();
      row.setMinimumHeight(ui.dp(56));
      ui.pad(row, 16, 10, 12, 10);
      row.setBackground(ui.segmentedShape(ui.surface, mode));

      TextView name = ui.label((i + 1) + ". " + getModuleLabel(order.get(i)), 14, ui.text, false);
      row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));

      TextView up = ui.label("↑", 13, ui.accent, true);
      styleMoveChip(up, ui, i > 0);
      up.setOnClickListener(
          v -> {
            String moved = order.remove(index);
            order.add(index - 1, moved);
            renderOrderRows(a, ui, container, order);
          });
      row.addView(up, new LinearLayout.LayoutParams(ui.dp(34), ui.dp(32)));

      TextView down = ui.label("↓", 13, ui.accent, true);
      styleMoveChip(down, ui, i < count - 1);
      LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ui.dp(34), ui.dp(32));
      dlp.leftMargin = ui.dp(6);
      down.setOnClickListener(
          v -> {
            String moved = order.remove(index);
            order.add(index + 1, moved);
            renderOrderRows(a, ui, container, order);
          });
      row.addView(down, dlp);

      container.addView(row);
      if (i < count - 1) {
        ui.gap(container, 2);
      }
    }
  }

  private static String normalizeOrder(String raw) {
    return joinOrder(parseOrderList(raw));
  }

  private static List<String> parseOrderList(String raw) {
    LinkedHashSet<String> seen = new LinkedHashSet<>();
    if (raw != null && !raw.trim().isEmpty()) {
      String[] parts = raw.split(",");
      for (String part : parts) {
        String key = part.trim();
        if (ALL_MODULES.contains(key)) {
          seen.add(key);
        }
      }
    }
    for (String module : ALL_MODULES) {
      seen.add(module);
    }
    return new ArrayList<>(seen);
  }

  private static String joinOrder(List<String> modules) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < modules.size(); i++) {
      if (i > 0) sb.append(',');
      sb.append(modules.get(i));
    }
    return sb.toString();
  }

  private static int normalizeRecentLimit(int limit) {
    for (int value : RECENT_LIMIT_VALUES) {
      if (value == limit) return value;
    }
    return DEFAULT_RECENT_LIMIT;
  }

  private static int indexOfRecentLimit(int limit) {
    for (int i = 0; i < RECENT_LIMIT_VALUES.length; i++) {
      if (RECENT_LIMIT_VALUES[i] == limit) return i;
    }
    return 0;
  }
}
