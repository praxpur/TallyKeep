package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.widget.LinearLayout;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/** Preferences, SQLite suggestion queries, and settings UI for remark history auto-complete. */
public final class RemarkHistoryHelper {
  public static final String PREFS_NAME = "remark_history_prefs";

  private static final String KEY_ENABLE_SUGGEST = "enableHistorySuggest";
  private static final String KEY_AUTO_SHOW_ON_FOCUS = "autoShowOnFocus";
  private static final String KEY_MAX_SUGGESTIONS = "maxSuggestions";

  private static final boolean DEFAULT_ENABLE_SUGGEST = true;
  private static final boolean DEFAULT_AUTO_SHOW_ON_FOCUS = false;
  private static final int DEFAULT_MAX_SUGGESTIONS = 10;

  private static final int[] LIMIT_VALUES = {5, 10, 15, 20};
  private static final String[] LIMIT_LABELS = {"5 条", "10 条", "15 条", "20 条"};

  private static volatile Context appContext;

  private RemarkHistoryHelper() {}

  private static SharedPreferences prefs(Context context) {
    Context app = context.getApplicationContext();
    appContext = app;
    return app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public static boolean isHistorySuggestEnabled(Context context) {
    return prefs(context).getBoolean(KEY_ENABLE_SUGGEST, DEFAULT_ENABLE_SUGGEST);
  }

  public static void setHistorySuggestEnabled(Context context, boolean enabled) {
    prefs(context).edit().putBoolean(KEY_ENABLE_SUGGEST, enabled).apply();
  }

  public static boolean isAutoShowOnFocus(Context context) {
    return prefs(context).getBoolean(KEY_AUTO_SHOW_ON_FOCUS, DEFAULT_AUTO_SHOW_ON_FOCUS);
  }

  public static void setAutoShowOnFocus(Context context, boolean enabled) {
    prefs(context).edit().putBoolean(KEY_AUTO_SHOW_ON_FOCUS, enabled).apply();
  }

  public static int getMaxSuggestions(Context context) {
    return normalizeLimit(prefs(context).getInt(KEY_MAX_SUGGESTIONS, DEFAULT_MAX_SUGGESTIONS));
  }

  public static void setMaxSuggestions(Context context, int max) {
    prefs(context).edit().putInt(KEY_MAX_SUGGESTIONS, normalizeLimit(max)).apply();
  }

  /** Queries distinct recent non-empty remarks from bills scoped to the active book. */
  public static List<String> querySuggestions(SQLiteDatabase db, String prefix, int limit) {
    return querySuggestions(null, db, prefix, limit);
  }

  /**
   * Queries distinct recent non-empty remarks from bills matching {@code prefix} inside the active
   * book selected for {@code context}.
   */
  public static List<String> querySuggestions(
      Context context, SQLiteDatabase db, String prefix, int limit) {
    if (db == null || limit <= 0) {
      return Collections.emptyList();
    }
    Context effectiveContext = context != null ? context.getApplicationContext() : appContext;
    if (context != null) {
      appContext = effectiveContext;
    }
    String activeBookId =
        effectiveContext != null
            ? BookStore.getActiveBookId(effectiveContext)
            : BookStore.DEFAULT_BOOK_ID;
    String normalizedPrefix = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
    LinkedHashSet<String> results = new LinkedHashSet<>();
    try (Cursor c =
        db.rawQuery("SELECT raw FROM bills ORDER BY transaction_time DESC", null)) {
      while (c.moveToNext() && results.size() < limit) {
        String raw = c.getString(0);
        if (raw == null || raw.isEmpty()) continue;
        try {
          JSONObject obj = new JSONObject(raw);
          if (!BookStore.billMatchesBook(obj, activeBookId)) continue;
          String remark = obj.optString("remarks", "").trim();
          if (remark.isEmpty()) continue;
          if (normalizedPrefix.isEmpty()
              || remark.toLowerCase(Locale.ROOT).startsWith(normalizedPrefix)) {
            results.add(remark);
          }
        } catch (JSONException ignored) {
        }
      }
    }
    return new ArrayList<>(results);
  }

  public static void showSettings(Activity a, Runnable onChanged) {
    SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_REMARK_HISTORY);
  }

  static void renderPage(Activity a, SettingsUi ui, LinearLayout body) {
    body.addView(ui.sectionTitle("历史备注联想"));

    LinearLayout switchGroup = ui.col();
    MaterialSwitch enableBox =
        ui.switchRow(
            switchGroup,
            "开启历史备注联想",
            "输入备注时自动匹配并提示历史记录",
            isHistorySuggestEnabled(a),
            0);
    ui.gap(switchGroup, 2);
    MaterialSwitch autoFocusBox =
        ui.switchRow(
            switchGroup,
            "聚焦时自动显示历史备注",
            "未输入文字时也展示最近使用过的备注",
            isAutoShowOnFocus(a),
            2);
    body.addView(switchGroup);

    body.addView(ui.sectionTitle("最大联想条数"));
    int initialLimitIdx = indexOfLimit(getMaxSuggestions(a));
    final int[] selectedLimitIdx = new int[] {initialLimitIdx};
    body.addView(ui.radioGroup(LIMIT_LABELS, null, initialLimitIdx, selectedLimitIdx));

    body.addView(ui.sectionTitle("常用备注"));
    body.addView(
        ui.segmentedAction(
            R.drawable.setting_ref_ic_information_outline,
            "管理常用备注",
            "新增、编辑或调整手动记账常用备注预设",
            3,
            () -> CommonRemarks.manage(a)));

    ui.gap(body, 20);
    body.addView(
        ui.primaryButton(
            "保存",
            () -> {
              int idx = Math.max(0, Math.min(LIMIT_VALUES.length - 1, selectedLimitIdx[0]));
              prefs(a)
                  .edit()
                  .putBoolean(KEY_ENABLE_SUGGEST, enableBox.isChecked())
                  .putBoolean(KEY_AUTO_SHOW_ON_FOCUS, autoFocusBox.isChecked())
                  .putInt(KEY_MAX_SUGGESTIONS, LIMIT_VALUES[idx])
                  .apply();
              a.finish();
            }),
        new LinearLayout.LayoutParams(-1, -2));
  }

  public static JSONObject exportJson(Context context) {
    JSONObject out = new JSONObject();
    try {
      out.put(KEY_ENABLE_SUGGEST, isHistorySuggestEnabled(context));
      out.put(KEY_AUTO_SHOW_ON_FOCUS, isAutoShowOnFocus(context));
      out.put(KEY_MAX_SUGGESTIONS, getMaxSuggestions(context));
    } catch (JSONException ignored) {
    }
    return out;
  }

  public static void importJson(Context context, JSONObject json) {
    if (context == null || json == null) return;
    SharedPreferences.Editor editor = prefs(context).edit();
    if (json.has(KEY_ENABLE_SUGGEST)) {
      editor.putBoolean(
          KEY_ENABLE_SUGGEST, json.optBoolean(KEY_ENABLE_SUGGEST, DEFAULT_ENABLE_SUGGEST));
    }
    if (json.has(KEY_AUTO_SHOW_ON_FOCUS)) {
      editor.putBoolean(
          KEY_AUTO_SHOW_ON_FOCUS,
          json.optBoolean(KEY_AUTO_SHOW_ON_FOCUS, DEFAULT_AUTO_SHOW_ON_FOCUS));
    }
    if (json.has(KEY_MAX_SUGGESTIONS)) {
      editor.putInt(
          KEY_MAX_SUGGESTIONS,
          normalizeLimit(json.optInt(KEY_MAX_SUGGESTIONS, DEFAULT_MAX_SUGGESTIONS)));
    }
    editor.apply();
  }

  private static int normalizeLimit(int limit) {
    for (int value : LIMIT_VALUES) {
      if (value == limit) return value;
    }
    if (limit < LIMIT_VALUES[0]) return LIMIT_VALUES[0];
    if (limit > LIMIT_VALUES[LIMIT_VALUES.length - 1]) return LIMIT_VALUES[LIMIT_VALUES.length - 1];
    return DEFAULT_MAX_SUGGESTIONS;
  }

  private static int indexOfLimit(int limit) {
    for (int i = 0; i < LIMIT_VALUES.length; i++) {
      if (LIMIT_VALUES[i] == limit) return i;
    }
    return 1;
  }
}
