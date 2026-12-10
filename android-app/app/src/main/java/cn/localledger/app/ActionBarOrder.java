package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/** Manages order and visibility of manual entry action chips in SharedPreferences. */
public final class ActionBarOrder {
  public static final String PREFS_NAME = "manual_action_order";

  public static final String ACTION_DATE = "date";
  public static final String ACTION_TIME = "time";
  public static final String ACTION_COMMON_REMARK = "common_remark";
  public static final String ACTION_MERCHANT = "merchant";
  public static final String ACTION_TAG = "tag";
  public static final String ACTION_MEMBER = "member";
  public static final String ACTION_LOCATION = "location";
  public static final String ACTION_FEE = "fee";
  public static final String ACTION_PREFERENTIAL = "preferential";

  private static final List<String> DEFAULT_ACTIONS =
      Collections.unmodifiableList(
          Arrays.asList(
              ACTION_DATE,
              ACTION_TIME,
              ACTION_COMMON_REMARK,
              ACTION_MERCHANT,
              ACTION_TAG,
              ACTION_MEMBER,
              ACTION_LOCATION,
              ACTION_FEE,
              ACTION_PREFERENTIAL));

  private static final String KEY_ORDER = "actionOrder";
  private static final String KEY_ENABLED_PREFIX = "enabled_";

  private ActionBarOrder() {}

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public static List<String> getOrderedActions(Context context) {
    return parseOrder(prefs(context).getString(KEY_ORDER, ""));
  }

  public static List<String> getEnabledActions(Context context) {
    List<String> ordered = getOrderedActions(context);
    List<String> enabled = new ArrayList<>();
    for (String key : ordered) {
      if (isEnabled(context, key)) {
        enabled.add(key);
      }
    }
    return enabled;
  }

  public static void setOrderedActions(Context context, List<String> order) {
    prefs(context).edit().putString(KEY_ORDER, joinOrder(normalizeOrder(order))).apply();
  }

  public static boolean isEnabled(Context context, String key) {
    if (!DEFAULT_ACTIONS.contains(key)) return false;
    return prefs(context).getBoolean(KEY_ENABLED_PREFIX + key, true);
  }

  public static void setEnabled(Context context, String key, boolean enabled) {
    if (!DEFAULT_ACTIONS.contains(key)) return;
    prefs(context).edit().putBoolean(KEY_ENABLED_PREFIX + key, enabled).apply();
  }

  public static String getActionLabel(String key) {
    if (ACTION_DATE.equals(key)) return "日期";
    if (ACTION_TIME.equals(key)) return "时间";
    if (ACTION_COMMON_REMARK.equals(key)) return "常用备注";
    if (ACTION_MERCHANT.equals(key)) return "商户";
    if (ACTION_TAG.equals(key)) return "标签";
    if (ACTION_MEMBER.equals(key)) return "成员";
    if (ACTION_LOCATION.equals(key)) return "位置";
    if (ACTION_FEE.equals(key)) return "手续费";
    if (ACTION_PREFERENTIAL.equals(key)) return "优惠";
    return key == null ? "" : key;
  }

  public static void showSettings(Activity a, Runnable onChanged) {
    SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_ACTION_BAR_ORDER);
  }

  static void renderPage(Activity a, SettingsUi ui, LinearLayout body) {
    body.addView(
        ui.infoCard(
            R.drawable.setting_ref_ic_widgets_outline,
            "记账操作栏按钮",
            "勾选是否显示对应操作按钮，使用右侧 ↑ ↓ 调整显示顺序。"));

    body.addView(ui.sectionTitle("操作按钮顺序与显隐"));

    List<String> workingOrder = new ArrayList<>(getOrderedActions(a));
    boolean[] workingEnabled = new boolean[workingOrder.size()];
    for (int i = 0; i < workingOrder.size(); i++) {
      workingEnabled[i] = isEnabled(a, workingOrder.get(i));
    }

    LinearLayout container = ui.col();
    body.addView(container);
    renderRows(a, ui, container, workingOrder, workingEnabled);

    ui.gap(body, 20);
    body.addView(
        ui.primaryButton(
            "保存",
            () -> {
              SharedPreferences.Editor editor = prefs(a).edit();
              editor.putString(KEY_ORDER, joinOrder(workingOrder));
              for (int i = 0; i < workingOrder.size(); i++) {
                editor.putBoolean(KEY_ENABLED_PREFIX + workingOrder.get(i), workingEnabled[i]);
              }
              editor.apply();
              a.finish();
            }),
        new LinearLayout.LayoutParams(-1, -2));

    ui.gap(body, 10);
    body.addView(
        ui.outlinedButton(
            "恢复默认顺序与显示",
            () -> {
              workingOrder.clear();
              workingOrder.addAll(DEFAULT_ACTIONS);
              for (int i = 0; i < workingEnabled.length; i++) {
                workingEnabled[i] = true;
              }
              renderRows(a, ui, container, workingOrder, workingEnabled);
              Toast.makeText(a, "已重置为默认顺序，点击保存生效", Toast.LENGTH_SHORT).show();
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

  private static void renderRows(
      Activity a,
      SettingsUi ui,
      LinearLayout container,
      List<String> order,
      boolean[] enabled) {
    container.removeAllViews();
    int count = order.size();
    for (int i = 0; i < count; i++) {
      final int index = i;
      int mode = count == 1 ? 3 : (i == 0 ? 0 : (i == count - 1 ? 2 : 1));
      LinearLayout row = ui.row();
      row.setMinimumHeight(ui.dp(56));
      ui.pad(row, 10, 8, 12, 8);
      row.setBackground(ui.segmentedShape(ui.surface, mode));

      CheckBox check = new CheckBox(a);
      check.setText((i + 1) + ". " + getActionLabel(order.get(i)));
      check.setTextColor(ui.text);
      check.setTextSize(15);
      check.setButtonTintList(BudgetUiKit.checkTintList(ui));
      check.setChecked(enabled[i]);
      check.setOnCheckedChangeListener((buttonView, isChecked) -> enabled[index] = isChecked);
      row.addView(check, new LinearLayout.LayoutParams(0, -2, 1));

      TextView up = ui.label("↑", 13, ui.accent, true);
      styleMoveChip(up, ui, i > 0);
      up.setOnClickListener(
          v -> {
            swapItems(order, enabled, index, index - 1);
            renderRows(a, ui, container, order, enabled);
          });
      row.addView(up, new LinearLayout.LayoutParams(ui.dp(34), ui.dp(32)));

      TextView down = ui.label("↓", 13, ui.accent, true);
      styleMoveChip(down, ui, i < count - 1);
      LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ui.dp(34), ui.dp(32));
      dlp.leftMargin = ui.dp(6);
      down.setOnClickListener(
          v -> {
            swapItems(order, enabled, index, index + 1);
            renderRows(a, ui, container, order, enabled);
          });
      row.addView(down, dlp);

      container.addView(row);
      if (i < count - 1) {
        ui.gap(container, 2);
      }
    }
  }

  private static void swapItems(List<String> order, boolean[] enabled, int i, int j) {
    Collections.swap(order, i, j);
    boolean tmp = enabled[i];
    enabled[i] = enabled[j];
    enabled[j] = tmp;
  }

  public static JSONObject exportJson(Context context) {
    JSONObject out = new JSONObject();
    try {
      out.put(KEY_ORDER, joinOrder(getOrderedActions(context)));
      JSONObject visibility = new JSONObject();
      for (String key : DEFAULT_ACTIONS) {
        visibility.put(key, isEnabled(context, key));
      }
      out.put("enabled", visibility);
    } catch (JSONException ignored) {
    }
    return out;
  }

  public static void importJson(Context context, JSONObject json) {
    if (context == null || json == null) return;
    SharedPreferences.Editor editor = prefs(context).edit();
    if (json.has(KEY_ORDER)) {
      editor.putString(KEY_ORDER, joinOrder(parseOrder(json.optString(KEY_ORDER, ""))));
    }
    JSONObject visibility = json.optJSONObject("enabled");
    if (visibility != null) {
      for (String key : DEFAULT_ACTIONS) {
        if (visibility.has(key)) {
          editor.putBoolean(KEY_ENABLED_PREFIX + key, visibility.optBoolean(key, true));
        }
      }
    }
    editor.apply();
  }

  private static List<String> parseOrder(String raw) {
    LinkedHashSet<String> seen = new LinkedHashSet<>();
    if (raw != null && !raw.trim().isEmpty()) {
      for (String part : raw.split(",")) {
        String key = part.trim();
        if (DEFAULT_ACTIONS.contains(key)) {
          seen.add(key);
        }
      }
    }
    seen.addAll(DEFAULT_ACTIONS);
    return new ArrayList<>(seen);
  }

  private static List<String> normalizeOrder(List<String> input) {
    LinkedHashSet<String> seen = new LinkedHashSet<>();
    if (input != null) {
      for (String key : input) {
        if (key != null && DEFAULT_ACTIONS.contains(key.trim())) {
          seen.add(key.trim());
        }
      }
    }
    seen.addAll(DEFAULT_ACTIONS);
    return new ArrayList<>(seen);
  }

  private static String joinOrder(List<String> keys) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < keys.size(); i++) {
      if (i > 0) sb.append(',');
      sb.append(keys.get(i));
    }
    return sb.toString();
  }
}
