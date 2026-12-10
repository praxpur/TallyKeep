package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.materialswitch.MaterialSwitch;
import org.json.JSONException;
import org.json.JSONObject;

/** SharedPreferences-backed bottom navigation order/visibility, detail list style, and font scale. */
public final class DisplayPreferences {
  public static final String PREFS_NAME = "display_preferences";

  public static final String BAR_HOME_ACCOUNT_REPORT = "home_account_report";
  public static final String BAR_HOME_REPORT_ACCOUNT = "home_report_account";
  public static final String BAR_ACCOUNT_HOME_REPORT = "account_home_report";

  public static final String STYLE_STANDARD = "standard";
  public static final String STYLE_COMPACT = "compact";
  public static final String STYLE_CARD = "card";

  private static final String KEY_BOTTOM_BAR_ORDER = "bottomBarOrder";
  private static final String KEY_SHOW_BOTTOM_BAR = "showBottomBar";
  private static final String KEY_DETAIL_STYLE = "detailStyle";
  private static final String KEY_SHOW_ACCOUNT_IN_LIST = "showAccountInList";
  private static final String KEY_SHOW_TIME_IN_LIST = "showTimeInList";
  private static final String KEY_FONT_SCALE = "fontScale";

  private static final String[] BAR_ORDER_VALUES = {
    BAR_HOME_ACCOUNT_REPORT, BAR_HOME_REPORT_ACCOUNT, BAR_ACCOUNT_HOME_REPORT
  };
  private static final String[] BAR_ORDER_LABELS = {
    "首页 · 账户 · 报表", "首页 · 报表 · 账户", "账户 · 首页 · 报表"
  };

  private static final String[] DETAIL_STYLE_VALUES = {STYLE_STANDARD, STYLE_COMPACT, STYLE_CARD};
  private static final String[] DETAIL_STYLE_LABELS = {"标准", "紧凑", "卡片"};

  private static final float[] FONT_SCALE_VALUES = {0.85f, 1.0f, 1.15f, 1.3f};
  private static final String[] FONT_SCALE_LABELS = {
    "较小 85%", "标准 100%", "较大 115%", "特大 130%"
  };

  private DisplayPreferences() {}

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public static String getBottomBarOrder(Context context) {
    return normalizeBarOrder(prefs(context).getString(KEY_BOTTOM_BAR_ORDER, BAR_HOME_ACCOUNT_REPORT));
  }

  public static void setBottomBarOrder(Context context, String order) {
    prefs(context).edit().putString(KEY_BOTTOM_BAR_ORDER, normalizeBarOrder(order)).apply();
  }

  public static boolean isShowBottomBar(Context context) {
    return prefs(context).getBoolean(KEY_SHOW_BOTTOM_BAR, true);
  }

  public static void setShowBottomBar(Context context, boolean value) {
    prefs(context).edit().putBoolean(KEY_SHOW_BOTTOM_BAR, value).apply();
  }

  public static String getDetailStyle(Context context) {
    return normalizeDetailStyle(prefs(context).getString(KEY_DETAIL_STYLE, STYLE_STANDARD));
  }

  public static void setDetailStyle(Context context, String style) {
    prefs(context).edit().putString(KEY_DETAIL_STYLE, normalizeDetailStyle(style)).apply();
  }

  public static boolean isShowAccountInList(Context context) {
    return prefs(context).getBoolean(KEY_SHOW_ACCOUNT_IN_LIST, true);
  }

  public static void setShowAccountInList(Context context, boolean value) {
    prefs(context).edit().putBoolean(KEY_SHOW_ACCOUNT_IN_LIST, value).apply();
  }

  public static boolean isShowTimeInList(Context context) {
    return prefs(context).getBoolean(KEY_SHOW_TIME_IN_LIST, true);
  }

  public static void setShowTimeInList(Context context, boolean value) {
    prefs(context).edit().putBoolean(KEY_SHOW_TIME_IN_LIST, value).apply();
  }

  public static float getFontScale(Context context) {
    return normalizeFontScale(prefs(context).getFloat(KEY_FONT_SCALE, 1.0f));
  }

  public static void setFontScale(Context context, float scale) {
    prefs(context).edit().putFloat(KEY_FONT_SCALE, normalizeFontScale(scale)).apply();
  }

  public static JSONObject exportJson(Context context) {
    JSONObject out = new JSONObject();
    try {
      out.put(KEY_BOTTOM_BAR_ORDER, getBottomBarOrder(context));
      out.put(KEY_SHOW_BOTTOM_BAR, isShowBottomBar(context));
      out.put(KEY_DETAIL_STYLE, getDetailStyle(context));
      out.put(KEY_SHOW_ACCOUNT_IN_LIST, isShowAccountInList(context));
      out.put(KEY_SHOW_TIME_IN_LIST, isShowTimeInList(context));
      out.put(KEY_FONT_SCALE, (double) getFontScale(context));
    } catch (JSONException ignored) {
    }
    return out;
  }

  public static void importJson(Context context, JSONObject json) {
    if (context == null || json == null) return;
    SharedPreferences.Editor editor = prefs(context).edit();
    if (json.has(KEY_BOTTOM_BAR_ORDER)) {
      editor.putString(
          KEY_BOTTOM_BAR_ORDER,
          normalizeBarOrder(json.optString(KEY_BOTTOM_BAR_ORDER, BAR_HOME_ACCOUNT_REPORT)));
    }
    if (json.has(KEY_SHOW_BOTTOM_BAR)) {
      editor.putBoolean(KEY_SHOW_BOTTOM_BAR, json.optBoolean(KEY_SHOW_BOTTOM_BAR, true));
    }
    if (json.has(KEY_DETAIL_STYLE)) {
      editor.putString(
          KEY_DETAIL_STYLE, normalizeDetailStyle(json.optString(KEY_DETAIL_STYLE, STYLE_STANDARD)));
    }
    if (json.has(KEY_SHOW_ACCOUNT_IN_LIST)) {
      editor.putBoolean(
          KEY_SHOW_ACCOUNT_IN_LIST, json.optBoolean(KEY_SHOW_ACCOUNT_IN_LIST, true));
    }
    if (json.has(KEY_SHOW_TIME_IN_LIST)) {
      editor.putBoolean(KEY_SHOW_TIME_IN_LIST, json.optBoolean(KEY_SHOW_TIME_IN_LIST, true));
    }
    if (json.has(KEY_FONT_SCALE)) {
      editor.putFloat(
          KEY_FONT_SCALE, normalizeFontScale((float) json.optDouble(KEY_FONT_SCALE, 1.0)));
    }
    editor.apply();
  }

  public static void show(Activity a, Runnable onChanged) {
    SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_DISPLAY_PREFERENCES);
  }

  static void renderPage(Activity a, SettingsUi ui, LinearLayout body) {
    body.addView(ui.sectionTitle("底部导航栏"));
    TextView barOrderLabel = ui.label("导航栏顺序", 12, ui.muted, false);
    ui.pad(barOrderLabel, 8, 0, 8, 6);
    body.addView(barOrderLabel);

    String prevBarOrder = getBottomBarOrder(a);
    int initialBarIdx = indexOfBarOrder(prevBarOrder);
    final int[] selectedBarIdx = new int[]{initialBarIdx};
    body.addView(ui.radioGroup(BAR_ORDER_LABELS, null, initialBarIdx, selectedBarIdx));

    ui.gap(body, 10);
    boolean prevShowBottomBar = isShowBottomBar(a);
    MaterialSwitch showBottomBar = ui.switchRow(
        body, "显示底部导航栏", "关闭后可通过侧滑菜单切换页面", prevShowBottomBar, 3);

    body.addView(ui.sectionTitle("明细展示"));
    TextView styleLabel = ui.label("明细列表样式", 12, ui.muted, false);
    ui.pad(styleLabel, 8, 0, 8, 6);
    body.addView(styleLabel);

    int initialStyleIdx = indexOfDetailStyle(getDetailStyle(a));
    final int[] selectedStyleIdx = new int[]{initialStyleIdx};
    body.addView(
        ui.toggleGroup(DETAIL_STYLE_LABELS, initialStyleIdx, selectedStyleIdx),
        new LinearLayout.LayoutParams(-1, -2));

    ui.gap(body, 10);
    LinearLayout detailSwitchGroup = ui.col();
    MaterialSwitch showAccount = ui.switchRow(
        detailSwitchGroup, "明细列表显示账户", "在账单副标题中展示支付账户", isShowAccountInList(a), 0);
    ui.gap(detailSwitchGroup, 2);
    MaterialSwitch showTime = ui.switchRow(
        detailSwitchGroup, "明细列表显示时间", "在账单条目中展示记账时分", isShowTimeInList(a), 2);
    body.addView(detailSwitchGroup);

    body.addView(ui.sectionTitle("字体缩放"));
    float prevScale = getFontScale(a);
    int initialFontIdx = indexOfFontScale(prevScale);
    final int[] selectedFontIdx = new int[]{initialFontIdx};
    body.addView(ui.radioGroup(
        FONT_SCALE_LABELS,
        new String[]{"紧凑排版，显示更多内容", "默认 100% 比例", "清晰易读", "适合大字偏好"},
        initialFontIdx,
        selectedFontIdx));

    ui.gap(body, 20);
    body.addView(
        ui.primaryButton(
            "保存",
            () -> {
              int barIdx = Math.max(0, Math.min(BAR_ORDER_VALUES.length - 1, selectedBarIdx[0]));
              int styleIdx =
                  Math.max(0, Math.min(DETAIL_STYLE_VALUES.length - 1, selectedStyleIdx[0]));
              int fontIdx =
                  Math.max(0, Math.min(FONT_SCALE_VALUES.length - 1, selectedFontIdx[0]));
              String nextBarOrder = BAR_ORDER_VALUES[barIdx];
              boolean nextShowBottomBar = showBottomBar.isChecked();
              float nextScale = FONT_SCALE_VALUES[fontIdx];
              prefs(a)
                  .edit()
                  .putString(KEY_BOTTOM_BAR_ORDER, nextBarOrder)
                  .putBoolean(KEY_SHOW_BOTTOM_BAR, nextShowBottomBar)
                  .putString(KEY_DETAIL_STYLE, DETAIL_STYLE_VALUES[styleIdx])
                  .putBoolean(KEY_SHOW_ACCOUNT_IN_LIST, showAccount.isChecked())
                  .putBoolean(KEY_SHOW_TIME_IN_LIST, showTime.isChecked())
                  .putFloat(KEY_FONT_SCALE, nextScale)
                  .apply();
              if (Math.abs(prevScale - nextScale) > 0.001f) {
                AppearanceSettings.syncFontScaleFromDisplay(a, nextScale);
              } else if (!prevBarOrder.equals(nextBarOrder) || prevShowBottomBar != nextShowBottomBar) {
                AppearanceSettings.bumpRevision(a);
              }
              a.finish();
            }),
        new LinearLayout.LayoutParams(-1, -2));
  }

  private static String normalizeBarOrder(String raw) {
    for (String value : BAR_ORDER_VALUES) {
      if (value.equals(raw)) return value;
    }
    return BAR_HOME_ACCOUNT_REPORT;
  }

  private static int indexOfBarOrder(String order) {
    for (int i = 0; i < BAR_ORDER_VALUES.length; i++) {
      if (BAR_ORDER_VALUES[i].equals(order)) return i;
    }
    return 0;
  }

  private static String normalizeDetailStyle(String raw) {
    for (String value : DETAIL_STYLE_VALUES) {
      if (value.equals(raw)) return value;
    }
    return STYLE_STANDARD;
  }

  private static int indexOfDetailStyle(String style) {
    for (int i = 0; i < DETAIL_STYLE_VALUES.length; i++) {
      if (DETAIL_STYLE_VALUES[i].equals(style)) return i;
    }
    return 0;
  }

  private static float normalizeFontScale(float scale) {
    if (Float.isNaN(scale) || Float.isInfinite(scale)) return 1.0f;
    float best = FONT_SCALE_VALUES[1];
    float bestDiff = Math.abs(scale - best);
    for (float candidate : FONT_SCALE_VALUES) {
      float diff = Math.abs(scale - candidate);
      if (diff < bestDiff) {
        bestDiff = diff;
        best = candidate;
      }
    }
    return best;
  }

  private static int indexOfFontScale(float scale) {
    float normalized = normalizeFontScale(scale);
    for (int i = 0; i < FONT_SCALE_VALUES.length; i++) {
      if (Math.abs(FONT_SCALE_VALUES[i] - normalized) < 0.001f) return i;
    }
    return 1;
  }
}
