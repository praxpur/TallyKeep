package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** Dedicated strictly-local backup, restore, bill import/export, and recycle bin activity. */
public final class BackupExportActivity extends Activity {
  public static final String EXTRA_TAB = "tab";
  public static final int TAB_BACKUP = 0;
  public static final int TAB_IMPORT_EXPORT = 1;

  private static final int IMPORT = 11;
  private static final int EXPORT = 12;
  private static final int IMPORT_MEMORY = 13;
  private static final int IMPORT_ATTACH = 14;

  private SettingsUi ui;
  private int tab = TAB_BACKUP;
  private ScrollView scroll;
  private LinearLayout body;
  private final TextView[] tabViews = new TextView[2];
  private boolean pausedSinceCreate;

  static void start(Context context, int initialTab) {
    context.startActivity(new Intent(context, BackupExportActivity.class).putExtra(EXTRA_TAB, initialTab));
  }

  @Override
  protected void onCreate(Bundle b) {
    AppearanceSettings.apply(this);
    super.onCreate(b);
    tab = b != null ? b.getInt(EXTRA_TAB, TAB_BACKUP) : getIntent().getIntExtra(EXTRA_TAB, TAB_BACKUP);
    if (tab != TAB_IMPORT_EXPORT) tab = TAB_BACKUP;
    initShell();
    renderContent(0);
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    if (intent != null && intent.hasExtra(EXTRA_TAB)) {
      int next = intent.getIntExtra(EXTRA_TAB, TAB_BACKUP) == TAB_IMPORT_EXPORT ? TAB_IMPORT_EXPORT : TAB_BACKUP;
      int dir = Integer.compare(next, tab);
      tab = next;
      updateTabStyles();
      renderContent(dir);
    }
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    state.putInt(EXTRA_TAB, tab);
    super.onSaveInstanceState(state);
  }

  @Override
  protected void onPause() {
    pausedSinceCreate = true;
    super.onPause();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (pausedSinceCreate) {
      pausedSinceCreate = false;
      renderContent(0);
    }
  }

  private void initShell() {
    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();
    setContentView(root);
    root.addView(ui.toolbar("备份与导入导出", this::finish));

    LinearLayout tabHost = tabBar();
    LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
    tp.setMargins(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(8));
    root.addView(tabHost, tp);

    scroll = new ScrollView(this);
    scroll.setVerticalScrollBarEnabled(false);
    body = ui.col();
    ui.pad(body, 16, 4, 16, 24);
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
  }

  private void show() {
    renderContent(0);
  }

  private void renderContent(int transitionDirection) {
    if (scroll == null) initShell();
    updateTabStyles();
    body.removeAllViews();
    scroll.scrollTo(0, 0);

    if (tab == TAB_BACKUP) showBackupTab();
    else showImportExportTab();

    ui.gap(body, 12);
    TextView hint = ui.label(
        "全部数据仅保存在本机。导出的 JSON 未加密且不包含附件文件，请另行妥善保存原始附件包。重复导入按 ID 跳过已有记录。",
        12, ui.muted, false);
    ui.pad(hint, 8, 0, 8, 0);
    body.addView(hint);
    UiTransitions.playSlideTransition(scroll, transitionDirection);
  }

  private LinearLayout tabBar() {
    LinearLayout holder = ui.row();
    GradientDrawable bg = new GradientDrawable();
    bg.setColor(ui.surface);
    bg.setCornerRadius(ui.dp(24));
    holder.setBackground(bg);
    ui.pad(holder, 4, 4, 4, 4);

    String[] titles = {"备份与恢复", "导入与导出"};
    for (int i = 0; i < titles.length; i++) {
      final int target = i;
      TextView item = ui.label(titles[i], 14, ui.muted, false);
      item.setGravity(Gravity.CENTER);
      ui.pad(item, 12, 10, 12, 10);
      item.setOnClickListener(v -> {
        if (tab != target) {
          int dir = target > tab ? 1 : -1;
          tab = target;
          renderContent(dir);
        }
      });
      tabViews[i] = item;
      holder.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
    }
    updateTabStyles();
    return holder;
  }

  private int primaryContainer() {
    return ui.dark ? 0xFF184974 : 0xFFD1E4FF;
  }

  private int onPrimaryContainer() {
    return ui.dark ? 0xFFD1E4FF : 0xFF184974;
  }

  private Drawable segmentedRipple(int fillColor, int mode) {
    GradientDrawable content = ui.segmentedShape(fillColor, mode);
    GradientDrawable mask = ui.segmentedShape(Color.WHITE, mode);
    return new RippleDrawable(
        ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)), content, mask);
  }

  private View settingRow(int iconRes, String title, String detail, int mode, Runnable click) {
    LinearLayout r = ui.row();
    r.setMinimumHeight(ui.dp(56));
    ui.pad(r, 16, 10, 14, 10);
    r.setBackground(segmentedRipple(ui.surface, mode));
    if (iconRes != 0) {
      ImageView icon = new ImageView(this);
      icon.setImageResource(iconRes);
      icon.setImageTintList(ColorStateList.valueOf(ui.muted));
      LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24));
      ip.rightMargin = ui.dp(16);
      r.addView(icon, ip);
    }
    LinearLayout c = ui.col();
    c.addView(ui.label(title, 15, ui.text, false));
    if (detail != null && !detail.isEmpty()) {
      TextView sub = ui.label(detail, 12, ui.muted, false);
      ui.pad(sub, 0, 2, 0, 0);
      c.addView(sub);
    }
    r.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
    ImageView chevron = new ImageView(this);
    chevron.setImageResource(R.drawable.refund_ic_arrow_right_small);
    chevron.setImageTintList(ColorStateList.valueOf(ui.muted));
    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18));
    clp.leftMargin = ui.dp(8);
    r.addView(chevron, clp);
    if (click != null) r.setOnClickListener(v -> click.run());
    return r;
  }

  private void notice(String msg) {
    AlertDialog dialog = new MaterialAlertDialogBuilder(this)
        .setMessage(msg)
        .setPositiveButton("知道了", null)
        .create();
    dialog.setOnShowListener(d -> {
      Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
      if (pos != null) pos.setTextColor(ui.accent);
    });
    dialog.show();
  }

  private void updateTabStyles() {
    for (int i = 0; i < tabViews.length; i++) {
      TextView item = tabViews[i];
      if (item == null) continue;
      boolean active = tab == i;
      item.setTextColor(active ? onPrimaryContainer() : ui.muted);
      item.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
      if (active) {
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(primaryContainer());
        pill.setCornerRadius(ui.dp(20));
        item.setBackground(pill);
      } else {
        item.setBackgroundColor(Color.TRANSPARENT);
      }
    }
  }

  private void showBackupTab() {
    long[] counts = readCounts();
    LinearLayout summary = ui.row();
    summary.setMinimumHeight(ui.dp(56));
    ui.pad(summary, 16, 14, 16, 14);
    summary.setBackground(ui.segmentedShape(ui.surface, 3));
    ImageView badge = new ImageView(this);
    badge.setImageResource(R.drawable.reference_ic_local_export);
    badge.setImageTintList(ColorStateList.valueOf(onPrimaryContainer()));
    badge.setBackground(ui.shape(primaryContainer(), 18));
    int bp = ui.dp(8);
    badge.setPadding(bp, bp, bp, bp);
    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36));
    blp.rightMargin = ui.dp(14);
    summary.addView(badge, blp);

    LinearLayout summaryCol = ui.col();
    summaryCol.addView(ui.label("本机账本备份概览", 15, ui.text, true));
    ui.gap(summaryCol, 3);
    summaryCol.addView(ui.label(
        "账单 " + counts[0] + " 笔 · 账户 " + counts[1] + " 个\n上次备份：" + BackupReminders.lastBackupText(this),
        12, ui.muted, false));
    summary.addView(summaryCol, new LinearLayout.LayoutParams(0, -2, 1));
    body.addView(summary);

    body.addView(ui.sectionTitle("本地备份与恢复"));
    body.addView(settingRow(
        R.drawable.reference_ic_local_export,
        "导出本地备份",
        "导出 拾账备份.json（含账单、账户、分类规则、待确认记录与记忆文字）",
        0,
        () -> LocalBackupFiles.launchCreateBackup(this, EXPORT)));
    ui.gap(body, 2);
    body.addView(settingRow(
        R.drawable.reference_ic_menu_import,
        "从本地备份恢复",
        "选择本应用备份或小布账单 JSON 合并恢复（按 ID 去重）",
        1,
        () -> LocalBackupFiles.launchOpenDocument(this, IMPORT, "*/*")));
    ui.gap(body, 2);
    body.addView(settingRow(
        R.drawable.setting_ref_ic_bell_outline,
        "备份提醒",
        BackupReminders.intervalSummary(this),
        2,
        () -> BackupReminders.show(this, this::show)));

    body.addView(ui.sectionTitle("分期归档"));
    body.addView(settingRow(R.drawable.reference_ic_menu_cycle, "分期组回收站", "整组恢复或删除归档的分期记录", 0, () -> CreditInstallmentGroups.showTrash(this, null, null)));
  }

  private void showImportExportTab() {
    body.addView(ui.sectionTitle("账单导入与导出"));
    body.addView(settingRow(
        R.drawable.reference_ic_menu_import,
        "导入账单 JSON",
        "选择小布账单 JSON 或拾账备份文件合并导入",
        0,
        () -> LocalBackupFiles.launchOpenDocument(this, IMPORT, "*/*")));
    ui.gap(body, 2);
    body.addView(settingRow(
        R.drawable.setting_ref_ic_widgets_outline,
        "微信/支付宝账单导入与映射",
        "导入微信/支付宝账单并配置分类与账户映射",
        1,
        () -> ImportManageActivity.start(this)));
    ui.gap(body, 2);
    body.addView(settingRow(
        R.drawable.reference_ic_local_export,
        "导出账单备份 JSON",
        "导出未加密 拾账备份.json，包含账单、分类规则与记忆文字（不含附件）",
        2,
        () -> LocalBackupFiles.launchCreateBackup(this, EXPORT)));

    body.addView(ui.sectionTitle("记忆与附件"));
    body.addView(settingRow(
        R.drawable.reference_ic_menu_import,
        "导入历史记忆文字",
        "选择历史记忆 JSON 导入文字记录（重复记录自动跳过）",
        0,
        () -> LocalBackupFiles.launchOpenDocument(this, IMPORT_MEMORY, "*/*")));
    ui.gap(body, 2);
    body.addView(settingRow(
        R.drawable.reference_ic_menu_down,
        "导入原始附件压缩包",
        "导入记忆对应的 ZIP 附件包（上限 256 MB）",
        2,
        () -> LocalBackupFiles.launchOpenDocument(this, IMPORT_ATTACH, "*/*")));
  }

  private long[] readCounts() {
    long bills = 0;
    long accounts = 0;
    try (Ledger ledger = new Ledger(this)) {
      try (Cursor c = ledger.getReadableDatabase().rawQuery("SELECT count(*) FROM bills", null)) {
        if (c.moveToFirst()) bills = c.getLong(0);
      }
      try (Cursor c = ledger.getReadableDatabase().rawQuery("SELECT count(*) FROM asset_accounts", null)) {
        if (c.moveToFirst()) accounts = c.getLong(0);
      }
    } catch (RuntimeException ignored) {
      // Keep zero counts on UI if database cannot be queried cleanly.
    }
    return new long[]{bills, accounts};
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK || data == null || data.getData() == null) return;
    Uri uri = data.getData();
    if (request == IMPORT) {
      try {
        int[] counts = LocalBackupFiles.importLedger(this, uri);
        show();
        notice("导入完成：新增 " + counts[0] + " 条，跳过重复或账户冲突记录 " + counts[1]
            + " 条。已有账户的新关联记录不会自动合并，请对照原数据核验。");
      } catch (Exception e) {
        notice("导入失败，所有更改已回滚：" + e.getMessage());
      }
    } else if (request == EXPORT) {
      try {
        LocalBackupFiles.exportLedger(this, uri);
        show();
        notice("导出完成。包含账单和记忆文字，不包含附件文件，请同时保存原附件包。");
      } catch (Exception e) {
        notice("导出失败：" + e.getMessage());
      }
    } else if (request == IMPORT_MEMORY) {
      try {
        int[] counts = LocalBackupFiles.importMemories(this, uri);
        show();
        notice("记忆导入完成：新增 " + counts[0] + " 条，跳过 " + counts[1] + " 条。附件需单独导入。");
      } catch (Exception e) {
        notice("记忆导入失败，已回滚：" + e.getMessage());
      }
    } else if (request == IMPORT_ATTACH) {
      MemoryAttachments.importZip(this, uri, this::show);
    }
  }
}
