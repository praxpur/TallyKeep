package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.LinearLayout;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/** SharedPreferences-backed configuration for home screen app widget data and quick entry behavior. */
public final class WidgetDataConfig {
  public static final String PREFS_NAME = "widget_data_config";

  public static final String ACTION_MANUAL = "manual";
  public static final String ACTION_VOICE = "voice";
  public static final String ACTION_AUTO = "auto";

  private static final String KEY_HIDE_AMOUNTS = "hideAmounts";
  private static final String KEY_INCLUDE_TRANSFERS = "includeTransfers";
  private static final String KEY_SHOW_BUDGET_PROGRESS = "showBudgetProgress";
  private static final String KEY_QUICK_ENTRY_ACTION = "quickEntryAction";
  private static final String KEY_SELECTED_BOOK_ID = "selectedBookId";

  private static final String[] ACTION_VALUES = {ACTION_MANUAL, ACTION_VOICE, ACTION_AUTO};
  private static final String[] ACTION_LABELS = {"手动记账", "语音记账", "自动记账"};

  private WidgetDataConfig() {}

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public static boolean isHideAmounts(Context context) {
    return context != null && prefs(context).getBoolean(KEY_HIDE_AMOUNTS, false);
  }

  public static void setHideAmounts(Context context, boolean value) {
    if (context == null) return;
    prefs(context).edit().putBoolean(KEY_HIDE_AMOUNTS, value).apply();
  }

  public static boolean isIncludeTransfers(Context context) {
    return context != null && prefs(context).getBoolean(KEY_INCLUDE_TRANSFERS, false);
  }

  public static void setIncludeTransfers(Context context, boolean value) {
    if (context == null) return;
    prefs(context).edit().putBoolean(KEY_INCLUDE_TRANSFERS, value).apply();
  }

  public static boolean isShowBudgetProgress(Context context) {
    return context == null || prefs(context).getBoolean(KEY_SHOW_BUDGET_PROGRESS, true);
  }

  public static void setShowBudgetProgress(Context context, boolean value) {
    if (context == null) return;
    prefs(context).edit().putBoolean(KEY_SHOW_BUDGET_PROGRESS, value).apply();
  }

  public static String getQuickEntryAction(Context context) {
    if (context == null) return ACTION_MANUAL;
    return normalizeAction(prefs(context).getString(KEY_QUICK_ENTRY_ACTION, ACTION_MANUAL));
  }

  public static void setQuickEntryAction(Context context, String action) {
    if (context == null) return;
    prefs(context).edit().putString(KEY_QUICK_ENTRY_ACTION, normalizeAction(action)).apply();
  }

  public static String getSelectedBookId(Context context) {
    if (context == null) return "";
    String id = prefs(context).getString(KEY_SELECTED_BOOK_ID, "");
    return id == null ? "" : id.trim();
  }

  public static void setSelectedBookId(Context context, String bookId) {
    if (context == null) return;
    prefs(context)
        .edit()
        .putString(KEY_SELECTED_BOOK_ID, bookId == null ? "" : bookId.trim())
        .apply();
  }

  public static JSONObject exportJson(Context context) {
    JSONObject out = new JSONObject();
    if (context == null) return out;
    try {
      out.put(KEY_HIDE_AMOUNTS, isHideAmounts(context));
      out.put(KEY_INCLUDE_TRANSFERS, isIncludeTransfers(context));
      out.put(KEY_SHOW_BUDGET_PROGRESS, isShowBudgetProgress(context));
      out.put(KEY_QUICK_ENTRY_ACTION, getQuickEntryAction(context));
      out.put(KEY_SELECTED_BOOK_ID, getSelectedBookId(context));
    } catch (JSONException ignored) {
    }
    return out;
  }

  public static void importJson(Context context, JSONObject json) {
    if (context == null || json == null) return;
    SharedPreferences.Editor editor = prefs(context).edit();
    if (json.has(KEY_HIDE_AMOUNTS)) {
      boolean hide = json.optBoolean(KEY_HIDE_AMOUNTS, false);
      editor.putBoolean(KEY_HIDE_AMOUNTS, hide);
      context
          .getApplicationContext()
          .getSharedPreferences("widget_settings", Context.MODE_PRIVATE)
          .edit()
          .putBoolean("hide_amounts", hide)
          .apply();
    }
    if (json.has(KEY_INCLUDE_TRANSFERS)) {
      editor.putBoolean(KEY_INCLUDE_TRANSFERS, json.optBoolean(KEY_INCLUDE_TRANSFERS, false));
    }
    if (json.has(KEY_SHOW_BUDGET_PROGRESS)) {
      editor.putBoolean(KEY_SHOW_BUDGET_PROGRESS, json.optBoolean(KEY_SHOW_BUDGET_PROGRESS, true));
    }
    if (json.has(KEY_QUICK_ENTRY_ACTION)) {
      editor.putString(
          KEY_QUICK_ENTRY_ACTION,
          normalizeAction(json.optString(KEY_QUICK_ENTRY_ACTION, ACTION_MANUAL)));
    }
    if (json.has(KEY_SELECTED_BOOK_ID)) {
      String bookId = json.optString(KEY_SELECTED_BOOK_ID, "");
      editor.putString(KEY_SELECTED_BOOK_ID, bookId == null ? "" : bookId.trim());
    }
    editor.apply();
    LedgerWidgets.refreshAllAsync(context);
  }

  public static void show(Activity a, Runnable onChanged) {
    if (a == null || a.isFinishing()) return;
    SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_WIDGET_DATA);
  }

  static void renderPage(Activity a, SettingsUi ui, LinearLayout body) {
    body.addView(ui.sectionTitle("数据与隐私"));

    LinearLayout switchGroup = ui.col();
    MaterialSwitch hideAmountsBox = ui.switchRow(
        switchGroup, "隐藏小组件金额", "金额数值以脱敏符号展示", isHideAmounts(a), 0);
    ui.gap(switchGroup, 2);
    MaterialSwitch includeTransfersBox = ui.switchRow(
        switchGroup, "收支统计包含转账", "小组件收支汇总计入账户互转", isIncludeTransfers(a), 1);
    ui.gap(switchGroup, 2);
    MaterialSwitch showBudgetBox = ui.switchRow(
        switchGroup, "显示本月预算进度", "在桌面小组件展示当月预算完成度", isShowBudgetProgress(a), 2);
    body.addView(switchGroup);

    body.addView(ui.sectionTitle("关联账本"));
    List<String> bookIds = new ArrayList<>();
    List<String> bookLabels = new ArrayList<>();
    bookIds.add("");
    bookLabels.add("跟随当前账本");
    try (Ledger ledger = new Ledger(a)) {
      List<BookStore.Book> books = BookStore.list(ledger.getReadableDatabase(), false);
      for (BookStore.Book book : books) {
        bookIds.add(book.id);
        bookLabels.add(book.name);
      }
    } catch (Exception ignored) {
    }

    String savedBookId = getSelectedBookId(a);
    int bookSelection = Math.max(0, bookIds.indexOf(savedBookId));
    final int[] selectedBookIdx = new int[]{bookSelection};
    body.addView(ui.radioGroup(
        bookLabels.toArray(new String[0]), null, bookSelection, selectedBookIdx));

    body.addView(ui.sectionTitle("快速记账动作"));
    int initialActionIdx = indexOfAction(getQuickEntryAction(a));
    final int[] selectedActionIdx = new int[]{initialActionIdx};
    body.addView(
        ui.toggleGroup(ACTION_LABELS, initialActionIdx, selectedActionIdx),
        new LinearLayout.LayoutParams(-1, -2));

    ui.gap(body, 20);
    body.addView(
        ui.primaryButton(
            "保存",
            () -> {
              int bookIdx = Math.max(0, Math.min(bookIds.size() - 1, selectedBookIdx[0]));
              int actionIdx =
                  Math.max(0, Math.min(ACTION_VALUES.length - 1, selectedActionIdx[0]));
              boolean hide = hideAmountsBox.isChecked();
              prefs(a)
                  .edit()
                  .putBoolean(KEY_HIDE_AMOUNTS, hide)
                  .putBoolean(KEY_INCLUDE_TRANSFERS, includeTransfersBox.isChecked())
                  .putBoolean(KEY_SHOW_BUDGET_PROGRESS, showBudgetBox.isChecked())
                  .putString(KEY_SELECTED_BOOK_ID, bookIds.get(bookIdx))
                  .putString(KEY_QUICK_ENTRY_ACTION, ACTION_VALUES[actionIdx])
                  .apply();
              a.getSharedPreferences("widget_settings", Context.MODE_PRIVATE)
                  .edit()
                  .putBoolean("hide_amounts", hide)
                  .apply();
              LedgerWidgets.refreshAllAsync(a);
              a.finish();
            }),
        new LinearLayout.LayoutParams(-1, -2));
  }

  private static String normalizeAction(String raw) {
    for (String value : ACTION_VALUES) {
      if (value.equals(raw)) return value;
    }
    return ACTION_MANUAL;
  }

  private static int indexOfAction(String action) {
    for (int i = 0; i < ACTION_VALUES.length; i++) {
      if (ACTION_VALUES[i].equals(action)) return i;
    }
    return 0;
  }
}
