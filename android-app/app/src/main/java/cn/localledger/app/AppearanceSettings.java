package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.widget.LinearLayout;
import java.util.WeakHashMap;

/** Activity configuration for theme and a user-selected multiplier of system font size. */
final class AppearanceSettings {
  private static final String PREFS = "appearance";
  private static final WeakHashMap<Activity, Integer> applied = new WeakHashMap<>();
  private static final float[] SCALES = {0.85f, 1f, 1.15f, 1.3f};
  static void apply(Activity activity) {
    SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    int theme = prefs.getInt("theme", 0);
    Configuration config = new Configuration(activity.getResources().getConfiguration());
    config.fontScale = Resources.getSystem().getConfiguration().fontScale * resolveFontScale(activity);
    if (theme == 1) {
      config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_NO;
    } else if (theme == 2) {
      config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | Configuration.UI_MODE_NIGHT_YES;
    } else {
      int systemNight = Resources.getSystem().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
      config.uiMode =
          (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
              | (systemNight == Configuration.UI_MODE_NIGHT_UNDEFINED
                  ? Configuration.UI_MODE_NIGHT_NO
                  : systemNight);
    }
    activity.getResources().updateConfiguration(config, activity.getResources().getDisplayMetrics());
    applied.put(activity, prefs.getInt("revision", 0));
  }
  static float resolveFontScale(Context context) {
    SharedPreferences displayPrefs = context.getApplicationContext()
        .getSharedPreferences(DisplayPreferences.PREFS_NAME, Context.MODE_PRIVATE);
    if (displayPrefs.contains("fontScale")) {
      return DisplayPreferences.getFontScale(context);
    }
    SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    int size = Math.max(0, Math.min(SCALES.length - 1, prefs.getInt("font", 1)));
    return SCALES[size];
  }
  private static int indexOfScale(float scale) {
    int best = 1;
    float bestDiff = Math.abs(scale - SCALES[best]);
    for (int i = 0; i < SCALES.length; i++) {
      float diff = Math.abs(scale - SCALES[i]);
      if (diff < bestDiff) {
        bestDiff = diff;
        best = i;
      }
    }
    return best;
  }
  /** Bumps the appearance revision so resumed activities recreate after display preference changes. */
  static void bumpRevision(Context context) {
    if (context == null) return;
    SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    prefs.edit().putInt("revision", prefs.getInt("revision", 0) + 1).apply();
  }
  /** Keeps AppearanceSettings font index & revision in sync when DisplayPreferences changes fontScale. */
  static void syncFontScaleFromDisplay(Context context, float fontScale) {
    if (context == null) return;
    int syncedFont = indexOfScale(fontScale);
    SharedPreferences prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    prefs.edit().putInt("font", syncedFont).putInt("revision", prefs.getInt("revision", 0) + 1).apply();
  }

  /** Call on resume to refresh an activity that remained beneath the settings screen. */
  static boolean refreshIfChanged(Activity activity) {
    Integer old = applied.get(activity);
    int current = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("revision", 0);
    if (old != null && old != current) { activity.recreate(); return true; }
    return false;
  }

  static void show(Activity activity) {
    SettingsDetailActivity.start(activity, SettingsDetailActivity.SCREEN_APPEARANCE);
  }

  static void renderPage(Activity activity, SettingsUi ui, LinearLayout body) {
    SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    int initialTheme = Math.max(0, Math.min(2, prefs.getInt("theme", 0)));
    int currentFontIndex = indexOfScale(resolveFontScale(activity));
    final int[] selectedTheme = new int[]{initialTheme};
    final int[] selectedFont = new int[]{currentFontIndex};

    body.addView(ui.sectionTitle("主题模式"));
    body.addView(ui.radioGroup(
        new String[]{"跟随系统", "浅色模式", "深色模式"},
        new String[]{"随系统深浅色自动切换", "始终使用明亮浅色界面", "始终使用护眼深色界面"},
        initialTheme,
        selectedTheme));

    body.addView(ui.sectionTitle("字体大小（相对于系统设置）"));
    body.addView(ui.radioGroup(
        new String[]{"较小 85%", "跟随系统", "较大 115%", "特大 130%"},
        new String[]{"紧凑排版，显示更多内容", "默认 100% 比例", "清晰易读", "适合大字偏好"},
        currentFontIndex,
        selectedFont));

    body.addView(ui.sectionTitle("更多显示选项"));
    body.addView(ui.segmentedAction(
        R.drawable.setting_ref_ic_palette_outline,
        "底栏与明细样式",
        "底部导航栏顺序、明细列表样式与显示字段",
        3,
        () -> DisplayPreferences.show(activity, null)));

    ui.gap(body, 20);
    body.addView(
        ui.primaryButton(
            "保存",
            () -> {
              int nextTheme = selectedTheme[0], nextFont = selectedFont[0];
              float nextScale = SCALES[Math.max(0, Math.min(SCALES.length - 1, nextFont))];
              if (nextTheme != prefs.getInt("theme", 0)
                  || nextFont != currentFontIndex
                  || Math.abs(DisplayPreferences.getFontScale(activity) - nextScale) > 0.001f) {
                DisplayPreferences.setFontScale(activity, nextScale);
                prefs.edit()
                    .putInt("theme", nextTheme)
                    .putInt("font", nextFont)
                    .putInt("revision", prefs.getInt("revision", 0) + 1)
                    .apply();
              }
              activity.finish();
            }),
        new LinearLayout.LayoutParams(-1, -2));
  }
}

