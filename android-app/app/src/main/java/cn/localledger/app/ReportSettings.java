package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.LinearLayout;
import com.google.android.material.materialswitch.MaterialSwitch;
import org.json.JSONException;
import org.json.JSONObject;

/** SharedPreferences-backed report configuration and settings dialog. */
public final class ReportSettings {
  public static final String PREFS_NAME = "report_settings";

  private static final String KEY_EXCLUDE_DUPLICATES = "excludeDuplicates";
  private static final String KEY_INCLUDE_REFUNDS = "includeRefunds";
  private static final String KEY_DEFAULT_PERIOD = "defaultPeriod";
  private static final String KEY_SHOW_ZERO_BALANCE_DAYS = "showZeroBalanceDays";
  private static final String KEY_RANKING_LIMIT = "rankingLimit";

  private static final String[] PERIOD_VALUES = {"week", "month", "year"};
  private static final String[] PERIOD_LABELS = {"每周", "每月", "每年"};
  private static final int[] LIMIT_VALUES = {0, 10, 20, 50};
  private static final String[] LIMIT_LABELS = {"全部", "前 10 项", "前 20 项", "前 50 项"};

  private ReportSettings() {}

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public static boolean isExcludeDuplicates(Context context) {
    return prefs(context).getBoolean(KEY_EXCLUDE_DUPLICATES, false);
  }

  public static void setExcludeDuplicates(Context context, boolean value) {
    prefs(context).edit().putBoolean(KEY_EXCLUDE_DUPLICATES, value).apply();
  }

  public static boolean isIncludeRefunds(Context context) {
    return prefs(context).getBoolean(KEY_INCLUDE_REFUNDS, true);
  }

  public static void setIncludeRefunds(Context context, boolean value) {
    prefs(context).edit().putBoolean(KEY_INCLUDE_REFUNDS, value).apply();
  }

  public static String getDefaultPeriod(Context context) {
    String raw = prefs(context).getString(KEY_DEFAULT_PERIOD, "month");
    return normalizePeriod(raw);
  }

  public static void setDefaultPeriod(Context context, String period) {
    prefs(context).edit().putString(KEY_DEFAULT_PERIOD, normalizePeriod(period)).apply();
  }

  public static boolean isShowZeroBalanceDays(Context context) {
    return prefs(context).getBoolean(KEY_SHOW_ZERO_BALANCE_DAYS, false);
  }

  public static void setShowZeroBalanceDays(Context context, boolean value) {
    prefs(context).edit().putBoolean(KEY_SHOW_ZERO_BALANCE_DAYS, value).apply();
  }

  public static int getRankingLimit(Context context) {
    int limit = prefs(context).getInt(KEY_RANKING_LIMIT, 0);
    return Math.max(0, limit);
  }

  public static void setRankingLimit(Context context, int limit) {
    prefs(context).edit().putInt(KEY_RANKING_LIMIT, Math.max(0, limit)).apply();
  }

  public static JSONObject exportJson(Context context) {
    JSONObject out = new JSONObject();
    try {
      out.put(KEY_EXCLUDE_DUPLICATES, isExcludeDuplicates(context));
      out.put(KEY_INCLUDE_REFUNDS, isIncludeRefunds(context));
      out.put(KEY_DEFAULT_PERIOD, getDefaultPeriod(context));
      out.put(KEY_SHOW_ZERO_BALANCE_DAYS, isShowZeroBalanceDays(context));
      out.put(KEY_RANKING_LIMIT, getRankingLimit(context));
    } catch (JSONException ignored) {
    }
    return out;
  }

  public static void importJson(Context context, JSONObject json) {
    if (context == null || json == null) return;
    SharedPreferences.Editor editor = prefs(context).edit();
    if (json.has(KEY_EXCLUDE_DUPLICATES)) {
      editor.putBoolean(KEY_EXCLUDE_DUPLICATES, json.optBoolean(KEY_EXCLUDE_DUPLICATES, false));
    }
    if (json.has(KEY_INCLUDE_REFUNDS)) {
      editor.putBoolean(KEY_INCLUDE_REFUNDS, json.optBoolean(KEY_INCLUDE_REFUNDS, true));
    }
    if (json.has(KEY_DEFAULT_PERIOD)) {
      editor.putString(KEY_DEFAULT_PERIOD, normalizePeriod(json.optString(KEY_DEFAULT_PERIOD, "month")));
    }
    if (json.has(KEY_SHOW_ZERO_BALANCE_DAYS)) {
      editor.putBoolean(KEY_SHOW_ZERO_BALANCE_DAYS, json.optBoolean(KEY_SHOW_ZERO_BALANCE_DAYS, false));
    }
    if (json.has(KEY_RANKING_LIMIT)) {
      editor.putInt(KEY_RANKING_LIMIT, Math.max(0, json.optInt(KEY_RANKING_LIMIT, 0)));
    }
    editor.apply();
  }

  public static void show(Activity a, Runnable onChanged) {
    SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_REPORT_SETTINGS);
  }

  static void renderPage(Activity a, SettingsUi ui, LinearLayout body) {
    body.addView(ui.sectionTitle("统计选项"));

    LinearLayout switchGroup = ui.col();
    MaterialSwitch excludeDup =
        ui.switchRow(
            switchGroup,
            "排除重复账单",
            "自动过滤标记为疑似重复的账单记录",
            isExcludeDuplicates(a),
            0);
    ui.gap(switchGroup, 2);
    MaterialSwitch includeRefunds =
        ui.switchRow(
            switchGroup,
            "统计包含退款抵扣",
            "按净支出（原支出减去关联退款）汇总分类金额",
            isIncludeRefunds(a),
            1);
    ui.gap(switchGroup, 2);
    MaterialSwitch showZeroDays =
        ui.switchRow(
            switchGroup,
            "日收支差显示零收支日期",
            "每日收支明细中保留无收支发生的日期",
            isShowZeroBalanceDays(a),
            2);
    body.addView(switchGroup);

    body.addView(ui.sectionTitle("默认统计周期"));
    int initialPeriodIdx = indexOfPeriod(getDefaultPeriod(a));
    final int[] selectedPeriodIdx = new int[] {initialPeriodIdx};
    body.addView(
        ui.toggleGroup(PERIOD_LABELS, initialPeriodIdx, selectedPeriodIdx),
        new LinearLayout.LayoutParams(-1, -2));

    body.addView(ui.sectionTitle("分类排行显示数量"));
    int initialLimitIdx = indexOfLimit(getRankingLimit(a));
    final int[] selectedLimitIdx = new int[] {initialLimitIdx};
    body.addView(ui.radioGroup(LIMIT_LABELS, null, initialLimitIdx, selectedLimitIdx));

    ui.gap(body, 20);
    body.addView(
        ui.primaryButton(
            "保存",
            () -> {
              int pIdx = Math.max(0, Math.min(PERIOD_VALUES.length - 1, selectedPeriodIdx[0]));
              int lIdx = Math.max(0, Math.min(LIMIT_VALUES.length - 1, selectedLimitIdx[0]));
              prefs(a)
                  .edit()
                  .putBoolean(KEY_EXCLUDE_DUPLICATES, excludeDup.isChecked())
                  .putBoolean(KEY_INCLUDE_REFUNDS, includeRefunds.isChecked())
                  .putBoolean(KEY_SHOW_ZERO_BALANCE_DAYS, showZeroDays.isChecked())
                  .putString(KEY_DEFAULT_PERIOD, PERIOD_VALUES[pIdx])
                  .putInt(KEY_RANKING_LIMIT, LIMIT_VALUES[lIdx])
                  .apply();
              a.finish();
            }),
        new LinearLayout.LayoutParams(-1, -2));
  }

  private static String normalizePeriod(String raw) {
    if ("week".equals(raw) || "month".equals(raw) || "year".equals(raw)) {
      return raw;
    }
    return "month";
  }

  private static int indexOfPeriod(String period) {
    for (int i = 0; i < PERIOD_VALUES.length; i++) {
      if (PERIOD_VALUES[i].equals(period)) return i;
    }
    return 1;
  }

  private static int indexOfLimit(int limit) {
    for (int i = 0; i < LIMIT_VALUES.length; i++) {
      if (LIMIT_VALUES[i] == limit) return i;
    }
    return 0;
  }
}
