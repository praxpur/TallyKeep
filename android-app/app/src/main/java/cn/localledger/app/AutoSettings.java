package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.LinearLayout;
import com.google.android.material.materialswitch.MaterialSwitch;

/** Controls the existing automatic recognition services without revoking Android permissions. */
final class AutoSettings {
  private static final String PREFS = "automatic_capture";
  static boolean enabled(Context c, String key) {
    return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(key, true);
  }
  static boolean pageEnabled(Context c, String packageName) {
    return enabled(c, "page") && enabled(c, "page:" + packageName);
  }
  static void show(Activity a) {
    SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_AUTO_SETTINGS);
  }
  static void renderPage(Activity a, SettingsUi ui, LinearLayout body) {
    SharedPreferences prefs = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    body.addView(ui.infoCard(
        R.drawable.setting_ref_ic_bell_outline,
        "自动识别说明",
        "关闭识别后保留已有草稿；系统无障碍与通知权限需在系统设置中管理。"));

    String[] pageKeys = {
      "page",
      "page:com.tencent.mm",
      "page:com.eg.android.AlipayGphone",
      "page:com.taobao.taobao",
      "page:com.sankuai.meituan",
      "page:com.sankuai.meituan.takeoutnew",
      "page:com.jingdong.app.mall",
      "page:com.xunmeng.pinduoduo",
      "page:cn.qimate.bike"
    };
    String[] pageTitles = {
      "支付页面识别", "识别微信页面", "识别支付宝页面", "识别淘宝页面",
      "识别美团页面", "识别美团外卖页面", "识别京东页面", "识别拼多多页面",
      "识别7MA出行页面"
    };
    String[] notifyKeys = {"notification", "popup"};
    String[] notifyTitles = {"识别支付宝通知", "识别后显示悬浮提示"};

    body.addView(ui.sectionTitle("支付页面识别"));
    MaterialSwitch[] pageSwitches = new MaterialSwitch[pageKeys.length];
    LinearLayout pageGroup = ui.col();
    for (int i = 0; i < pageKeys.length; i++) {
      int mode = i == 0 ? 0 : (i == pageKeys.length - 1 ? 2 : 1);
      String sub = i == 0 ? "总开关，关闭后暂停所有应用支付页面识别" : null;
      pageSwitches[i] = ui.switchRow(pageGroup, pageTitles[i], sub, prefs.getBoolean(pageKeys[i], true), mode);
      if (i < pageKeys.length - 1) ui.gap(pageGroup, 2);
    }
    body.addView(pageGroup);

    body.addView(ui.sectionTitle("通知与悬浮提示"));
    MaterialSwitch[] notifySwitches = new MaterialSwitch[notifyKeys.length];
    LinearLayout notifyGroup = ui.col();
    for (int i = 0; i < notifyKeys.length; i++) {
      int mode = i == 0 ? 0 : 2;
      notifySwitches[i] = ui.switchRow(notifyGroup, notifyTitles[i], null, prefs.getBoolean(notifyKeys[i], true), mode);
      if (i < notifyKeys.length - 1) ui.gap(notifyGroup, 2);
    }
    body.addView(notifyGroup);

    ui.gap(body, 20);
    body.addView(ui.primaryButton("保存", () -> {
      SharedPreferences.Editor edit = prefs.edit();
      for (int i = 0; i < pageKeys.length; i++) edit.putBoolean(pageKeys[i], pageSwitches[i].isChecked());
      for (int i = 0; i < notifyKeys.length; i++) edit.putBoolean(notifyKeys[i], notifySwitches[i].isChecked());
      edit.apply();
      a.finish();
    }), new LinearLayout.LayoutParams(-1, -2));
  }
}
