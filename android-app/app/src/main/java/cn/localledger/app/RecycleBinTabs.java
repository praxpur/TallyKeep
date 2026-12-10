package cn.localledger.app;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Shared 明细 / 账本 / 账户 switcher shown under the recycle bin toolbar.
 * Mirrors the three recycle bins of the reference app; switching replaces the activity
 * instead of stacking pages so the back stack stays one level deep.
 */
final class RecycleBinTabs {
  static final int TAB_BILLS = 0;
  static final int TAB_BOOKS = 1;
  static final int TAB_ACCOUNTS = 2;

  private RecycleBinTabs() {}

  static LinearLayout build(Activity activity, SettingsUi ui, int selectedTab) {
    LinearLayout strip = ui.row();
    strip.setGravity(Gravity.CENTER);
    ui.pad(strip, 12, 2, 12, 6);
    addTab(activity, ui, strip, "账单回收站", "明细", selectedTab == TAB_BILLS, TAB_BILLS);
    addTab(activity, ui, strip, "账本回收站", "账本", selectedTab == TAB_BOOKS, TAB_BOOKS);
    addTab(activity, ui, strip, "账户回收站", "账户", selectedTab == TAB_ACCOUNTS, TAB_ACCOUNTS);
    return strip;
  }

  private static void addTab(
      Activity activity,
      SettingsUi ui,
      LinearLayout strip,
      String description,
      String text,
      boolean selected,
      int tab) {
    if (strip.getChildCount() > 0) {
      View spacer = new View(activity);
      strip.addView(spacer, new LinearLayout.LayoutParams(ui.dp(6), 1));
    }
    TextView label = ui.label(text, 14, selected ? ui.accent : ui.muted, selected);
    label.setGravity(Gravity.CENTER);
    label.setSingleLine(true);
    label.setContentDescription(description);
    label.setBackground(
        ui.shape(selected ? ui.accentSoft : BudgetUiKit.surfaceHighColor(ui), 18f));
    ui.pad(label, 10, 9, 10, 9);
    label.setOnClickListener(v -> {
      if (!selected) open(activity, tab);
    });
    strip.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
  }

  private static void open(Activity activity, int tab) {
    if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
    if (tab == TAB_BOOKS) BookRecycleBinActivity.start(activity);
    else if (tab == TAB_ACCOUNTS) AccountRecycleBinActivity.start(activity);
    else BillRecycleBinActivity.start(activity);
    activity.finish();
  }
}
