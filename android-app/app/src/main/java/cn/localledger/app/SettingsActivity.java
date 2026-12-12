package cn.localledger.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.core.app.NotificationManagerCompat;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

public final class SettingsActivity extends Activity {
  public static final String EXTRA_PAGE_MODE = "page_mode";
  public static final int PAGE_HOME = 0;
  public static final int PAGE_AUTO = 1;
  public static final int PAGE_BOOK = 2;
  public static final int PAGE_NOTIFY = 3;
  public static final int PAGE_CATEGORIES = 4;

  private SettingsUi ui;
  private LinearLayout root;
  private LinearLayout toolbarBar;
  private ScrollView scroll;
  private LinearLayout body;
  private int pageMode = PAGE_HOME;
  private boolean rootIsSubpage;
  private boolean categoriesFromBook;
  private String categoryTabDirection = "expenses";
  private boolean pausedSinceCreate;

  static void start(Context context, int mode) {
    context.startActivity(new Intent(context, SettingsActivity.class).putExtra(EXTRA_PAGE_MODE, mode));
  }

  private String date(long t) {
    return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(t));
  }

  private String categoryDisplay(Ledger db, String code) {
    return CategoryStore.displayName(CategoryStore.byId(db.getReadableDatabase()), code);
  }

  @Override
  protected void onCreate(Bundle b) {
    AppearanceSettings.apply(this);
    super.onCreate(b);
    if (b != null) {
      pageMode = validMode(b.getInt(EXTRA_PAGE_MODE, PAGE_HOME));
      rootIsSubpage = b.getBoolean("rootIsSubpage", false);
      categoriesFromBook = b.getBoolean("categoriesFromBook", false);
      String savedDir = b.getString("categoryTabDirection", "expenses");
      categoryTabDirection = "income".equals(savedDir) ? "income" : "expenses";
    } else {
      resolveIntent(getIntent());
    }
    initShell();
    renderPage(0);
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    int prevMode = pageMode;
    resolveIntent(intent);
    renderPage(pageMode == prevMode ? 0 : 1);
  }

  private void resolveIntent(Intent intent) {
    if (intent == null) {
      pageMode = PAGE_HOME;
      rootIsSubpage = false;
      return;
    }
    if (intent.hasExtra(EXTRA_PAGE_MODE)) {
      pageMode = validMode(intent.getIntExtra(EXTRA_PAGE_MODE, PAGE_HOME));
    } else if (intent.getBooleanExtra("open_details", false)) {
      pageMode = PAGE_AUTO;
    } else {
      pageMode = PAGE_HOME;
    }
    rootIsSubpage = pageMode != PAGE_HOME;
  }

  private static int validMode(int value) {
    return (value >= PAGE_HOME && value <= PAGE_CATEGORIES) ? value : PAGE_HOME;
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    state.putInt(EXTRA_PAGE_MODE, pageMode);
    state.putBoolean("rootIsSubpage", rootIsSubpage);
    state.putBoolean("categoriesFromBook", categoriesFromBook);
    state.putString("categoryTabDirection", categoryTabDirection);
    super.onSaveInstanceState(state);
  }

  @Override
  public void onBackPressed() {
    if (pageMode == PAGE_CATEGORIES && categoriesFromBook) {
      categoriesFromBook = false;
      pageMode = PAGE_BOOK;
      renderPage(-1);
      return;
    }
    if (pageMode != PAGE_HOME && !rootIsSubpage) {
      pageMode = PAGE_HOME;
      renderPage(-1);
      return;
    }
    super.onBackPressed();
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
      renderPage(0);
    }
  }

  @Override
  public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(request, permissions, results);
    SmsCapture.onPermissionResult(this, request, results);
  }

  private void initShell() {
    ui = SettingsUi.create(this);
    root = ui.applyWindow();
    toolbarBar = ui.toolbar("设置", this::handleToolbarBack);
    root.addView(toolbarBar);
    scroll = new ScrollView(this);
    scroll.setVerticalScrollBarEnabled(false);
    scroll.setFillViewport(false);
    scroll.setClipToPadding(false);
    body = ui.col();
    ui.pad(body, 16, 8, 16, 24);
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    setContentView(root);
  }

  private void handleToolbarBack() {
    if (pageMode == PAGE_CATEGORIES && categoriesFromBook) {
      categoriesFromBook = false;
      pageMode = PAGE_BOOK;
      renderPage(-1);
    } else if (pageMode != PAGE_HOME && !rootIsSubpage) {
      pageMode = PAGE_HOME;
      renderPage(-1);
    } else {
      finish();
    }
  }

  private void openSubpage(int mode) {
    int prev = pageMode;
    categoriesFromBook = (prev == PAGE_BOOK && mode == PAGE_CATEGORIES);
    pageMode = mode;
    renderPage(prev == mode ? 0 : 1);
  }

  private void show() {
    renderPage(0);
  }

  private void renderPage(int transitionDirection) {
    if (root == null) initShell();
    body.removeAllViews();
    scroll.scrollTo(0, 0);
    if (pageMode == PAGE_AUTO) {
      showAutoCapturePage();
    } else if (pageMode == PAGE_BOOK) {
      showBookPage();
    } else if (pageMode == PAGE_NOTIFY) {
      showNotifyPage();
    } else if (pageMode == PAGE_CATEGORIES) {
      showCategoriesPage();
    } else {
      showSettingsHome();
    }
    UiTransitions.playSlideTransition(scroll, transitionDirection);
  }

  private void buildPage(String title, Runnable onBack) {
    ui.setToolbarTitle(toolbarBar, title);
  }

  private void returnFromSubpage() {
    if (rootIsSubpage) finish();
    else {
      pageMode = PAGE_HOME;
      renderPage(-1);
    }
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

  private View settingRow(String title, String detail, int mode, Runnable click) {
    return settingRow(0, ui.muted, title, detail, mode, click);
  }

  private View settingRow(int iconRes, String title, String detail, int mode, Runnable click) {
    return settingRow(iconRes, ui.muted, title, detail, mode, click);
  }

  private View settingRow(
      int iconRes, int iconTint, String title, String detail, int mode, Runnable click) {
    LinearLayout r = ui.row();
    r.setMinimumHeight(ui.dp(56));
    ui.pad(r, 16, 10, 14, 10);
    r.setBackground(segmentedRipple(ui.surface, mode));
    if (iconRes != 0) {
      ImageView icon = new ImageView(this);
      icon.setImageResource(iconRes);
      icon.setImageTintList(ColorStateList.valueOf(iconTint));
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

  private void showDialog(MaterialAlertDialogBuilder builder, boolean positiveDestructive) {
    AlertDialog dialog = builder.create();
    dialog.setOnShowListener(
        d -> {
          Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
          if (pos != null) {
            pos.setTextColor(positiveDestructive ? BudgetUiKit.errorColor(ui) : ui.accent);
          }
          Button neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
          if (neg != null) neg.setTextColor(ui.muted);
          Button neu = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
          if (neu != null) neu.setTextColor(ui.accent);
        });
    dialog.show();
  }

  private void showNotice(String message) {
    showDialog(
        new MaterialAlertDialogBuilder(this).setMessage(message).setPositiveButton("知道了", null),
        false);
  }

  private void showSettingsHome() {
    buildPage("设置", this::finish);
    body.addView(settingRow(R.drawable.setting_ref_ic_bookmark_multiple_outline, "账本", "多账本、币种、标签、成员与分类", 0, () -> openSubpage(PAGE_BOOK)));
    ui.gap(body, 2);
    body.addView(settingRow(R.drawable.setting_ref_ic_palette_outline, "主题与显示", "主题、字体大小", 1, () -> AppearanceSettings.show(this)));
    ui.gap(body, 2);
    body.addView(settingRow(R.drawable.setting_ref_ic_widgets_outline, "首页定制", "卡片布局、可见模块与排序", 1, () -> HomeCustomization.show(this, this::show)));
    ui.gap(body, 2);
    body.addView(settingRow(R.drawable.setting_ref_ic_palette_outline, "底栏与明细样式", "底部导航与流水展示偏好", 1, () -> DisplayPreferences.show(this, this::show)));
    ui.gap(body, 2);
    body.addView(settingRow(R.drawable.setting_ref_ic_pencil_outline, "记账选项", "再记重置、备注联想、操作栏与快捷记账", 1,
        () -> SettingsDetailActivity.start(this, SettingsDetailActivity.SCREEN_ENTRY_OPTIONS)));
    ui.gap(body, 2);
    body.addView(settingRow(R.drawable.setting_ref_ic_chart_outline, "报表", "统计维度、周期与报表偏好", 1, () -> ReportSettings.show(this, this::show)));
    ui.gap(body, 2);
    body.addView(settingRow(R.drawable.setting_ref_ic_bell_outline, "通知", "提醒设置与通知权限", 1, () -> openSubpage(PAGE_NOTIFY)));
    ui.gap(body, 2);
    body.addView(settingRow(R.drawable.setting_ref_ic_shield_lock_outline, "应用锁", "指纹或系统锁屏验证", 1, () -> AppLock.showSettings(this)));
    ui.gap(body, 2);
    body.addView(settingRow(R.drawable.setting_ref_ic_widgets_outline, "扩展功能", "桌面小组件", 1, () -> LedgerWidgets.showSettings(this)));
    ui.gap(body, 2);
    body.addView(settingRow(R.drawable.setting_ref_ic_widgets_outline, "桌面小组件数据配置", "小组件展示账本、周期与脱敏设置", 1, () -> WidgetDataConfig.show(this, this::show)));
    ui.gap(body, 2);
    body.addView(settingRow(R.drawable.setting_ref_ic_information_outline, "关于", getString(R.string.brand_about_title), 2,
        () -> SettingsDetailActivity.start(this, SettingsDetailActivity.SCREEN_ABOUT)));
  }

  private void showBookPage() {
    buildPage("账本", this::returnFromSubpage);
    String activeBookName = BookStore.DEFAULT_BOOK_NAME;
    try (Ledger db = new Ledger(this)) {
      activeBookName = BookStore.getActiveBook(this, db.getReadableDatabase()).name;
    } catch (Exception ignored) {}
    LinearLayout current = ui.row();
    current.setMinimumHeight(ui.dp(56));
    ui.pad(current, 16, 12, 14, 12);
    current.setBackground(segmentedRipple(ui.surface, 3));
    ImageView bookBadge = new ImageView(this);
    bookBadge.setImageResource(R.drawable.setting_ref_ic_bookmark_multiple_outline);
    bookBadge.setImageTintList(ColorStateList.valueOf(onPrimaryContainer()));
    bookBadge.setBackground(ui.shape(primaryContainer(), 18));
    int badgePad = ui.dp(8);
    bookBadge.setPadding(badgePad, badgePad, badgePad, badgePad);
    LinearLayout.LayoutParams bbp = new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36));
    bbp.rightMargin = ui.dp(14);
    current.addView(bookBadge, bbp);
    LinearLayout currentInfo = ui.col();
    currentInfo.addView(ui.label("当前账本：" + activeBookName, 15, ui.text, true));
    ui.gap(currentInfo, 2);
    currentInfo.addView(ui.label("支持多账本创建、切换、封面配色与回收站管理，点击切换。", 12, ui.muted, false));
    current.addView(currentInfo, new LinearLayout.LayoutParams(0, -2, 1));
    ImageView currentArrow = new ImageView(this);
    currentArrow.setImageResource(R.drawable.refund_ic_arrow_right_small);
    currentArrow.setImageTintList(ColorStateList.valueOf(ui.muted));
    LinearLayout.LayoutParams calp = new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18));
    calp.leftMargin = ui.dp(8);
    current.addView(currentArrow, calp);
    current.setOnClickListener(v -> BooksActivity.start(this));
    body.addView(current);

    body.addView(ui.sectionTitle("账本与基础数据"));
    body.addView(settingRow("多账本管理与切换", "新建、编辑或切换当前使用账本", 0, () -> BooksActivity.start(this)));
    ui.gap(body, 2);
    body.addView(settingRow("多币种与汇率", "管理记账币种与汇率换算", 1, () -> CurrenciesActivity.start(this)));
    ui.gap(body, 2);
    body.addView(settingRow("标签管理", "创建与维护账单标签", 1, () -> TagsActivity.start(this)));
    ui.gap(body, 2);
    body.addView(settingRow("成员/角色管理", "管理共同记账成员与角色", 2, () -> MembersActivity.start(this)));

    body.addView(ui.sectionTitle("分类与规则"));
    body.addView(settingRow("新建账单分类", "自定义分类名称、收支类型与专属图标", 0,
        () -> SettingsDetailActivity.startCustomCategory(this, null, categoryTabDirection)));
    ui.gap(body, 2);
    body.addView(settingRow("账单分类管理", "编辑系统与自定义分类、调整排序与数据迁移", 1, () -> openSubpage(PAGE_CATEGORIES)));
    ui.gap(body, 2);
    body.addView(settingRow("分类层级与回收站", "管理二级分类层级与已删除分类恢复", 1, () -> CategoryManageActivity.start(this)));
    ui.gap(body, 2);
    body.addView(settingRow("商户分类规则", "查看或删除你保存的规则", 2,
        () -> SettingsDetailActivity.start(this, SettingsDetailActivity.SCREEN_CATEGORY_RULES)));

    body.addView(ui.sectionTitle("数据管理"));
    body.addView(settingRow("备份与导入导出", "本机 JSON 备份恢复、导入导出与回收站", 3,
        () -> BackupExportActivity.start(this, BackupExportActivity.TAB_BACKUP)));
  }

  private void showNotifyPage() {
    buildPage("通知", this::returnFromSubpage);
    boolean notificationsAllowed = NotificationManagerCompat.from(this).areNotificationsEnabled();

    body.addView(ui.sectionTitle("本地提醒"));
    body.addView(settingRow("备份提醒", BackupReminders.intervalSummary(this), 0, () -> BackupReminders.show(this, this::show)));
    ui.gap(body, 2);
    body.addView(settingRow("账户余额与信用还款提醒", "前往账户页面，点击对应账户右上角菜单按账户开启", 2,
        () -> startActivity(new Intent(this, AssetsActivity.class))));

    body.addView(ui.sectionTitle("系统通知与识别权限"));
    body.addView(settingRow(
        R.drawable.setting_ref_ic_bell_outline,
        notificationsAllowed ? ui.accent : BudgetUiKit.errorColor(ui),
        "应用通知开关",
        notificationsAllowed ? "系统已允许拾账发送提醒通知" : "系统通知未开启，提醒将无法显示",
        0,
        this::openAppNotificationSettings));
    ui.gap(body, 2);
    body.addView(settingRow(
        "支付宝通知识别",
        "通过系统通知访问读取支付提醒",
        1,
        () -> openSystemSettings(
            Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
            "无法打开通知访问设置，请在系统设置中开启拾账通知读取权限。")));
    ui.gap(body, 2);
    body.addView(settingRow(
        "自动记账设置",
        "管理短信、无障碍识别与待确认记录",
        2,
        () -> openSubpage(PAGE_AUTO)));
  }

  private void showAutoCapturePage() {
    buildPage("自动记账", this::returnFromSubpage);
    body.addView(ui.sectionTitle("自动识别配置"));
    body.addView(settingRow("自动记账设置", "配置识别与提示", 0, () -> AutoSettings.show(this)));
    ui.gap(body, 2);
    body.addView(settingRow("短信自动记账", "设置号码过滤和短信识别", 1, () -> SmsCapture.showSettings(this)));
    ui.gap(body, 2);
    body.addView(settingRow("监听应用、默认分类与草稿箱", "管理应用白名单、默认分类及自动记账草稿", 2, () -> AutoCaptureAdvanced.start(this)));

    body.addView(ui.sectionTitle("系统权限与监听"));
    body.addView(settingRow(
        "支付页面识别",
        "识别微信、支付宝及购物应用的支付成功页面",
        0,
        () -> openSystemSettings(
            Settings.ACTION_ACCESSIBILITY_SETTINGS,
            "无法打开无障碍设置，请在系统设置中开启拾账无障碍服务。")));
    ui.gap(body, 2);
    body.addView(settingRow(
        "支付宝通知识别",
        "通过通知访问读取支付提醒",
        1,
        () -> openSystemSettings(
            Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
            "无法打开通知访问设置，请在系统设置中开启拾账通知读取权限。")));
    ui.gap(body, 2);
    boolean overlayAllowed = Settings.canDrawOverlays(this);
    body.addView(settingRow(
        R.drawable.setting_ref_ic_shield_lock_outline,
        overlayAllowed ? ui.accent : ui.muted,
        "通知识别悬浮提示",
        overlayAllowed ? "已允许在其他应用上显示" : "为支付宝通知启用悬浮显示权限",
        2,
        this::openOverlaySettings));

    body.addView(ui.sectionTitle("待确认识别记录"));
    renderPendingCandidates();
  }

  private void renderPendingCandidates() {
    int count = 0;
    try (Ledger db = new Ledger(this);
         Cursor c = db.getReadableDatabase().rawQuery(
             "SELECT id,time,amount,direction,status,source,merchant,category,category_reason,payment_method,possible_duplicate,time_source FROM candidates ORDER BY observed_at DESC LIMIT 100",
             null)) {
      ArrayList<Runnable> actions = new ArrayList<>();
      ArrayList<String> titles = new ArrayList<>();
      ArrayList<String> descs = new ArrayList<>();
      while (c.moveToNext()) {
        count++;
        String id = c.getString(0), amount = c.getString(2), dir = c.getString(3), status = c.getString(4),
            source = c.getString(5), merchant = c.getString(6), suggested = c.getString(7),
            reason = c.getString(8), method = c.getString(9), duplicate = c.getString(10),
            timeSource = c.getString(11);
        long time = c.getLong(1);
        String desc = date(time) + " · 建议分类：" + categoryDisplay(db, suggested)
            + (merchant.isEmpty() ? "" : " · " + merchant)
            + (duplicate.isEmpty() ? "" : " · 疑似重复");
        titles.add(source + "  " + ("income".equals(dir) ? "收入" : "支出") + " ¥" + amount);
        descs.add(desc);
        actions.add(() -> confirmCandidate(id, amount, dir, status, source, merchant, suggested, reason, method, duplicate, timeSource, time));
      }
      for (int i = 0; i < titles.size(); i++) {
        int mode = titles.size() == 1 ? 3 : (i == 0 ? 0 : (i == titles.size() - 1 ? 2 : 1));
        if (i > 0) ui.gap(body, 2);
        body.addView(settingRow(titles.get(i), descs.get(i), mode, actions.get(i)));
      }
    }
    if (count == 0) {
      LinearLayout empty = ui.col();
      empty.setMinimumHeight(ui.dp(56));
      ui.pad(empty, 16, 14, 16, 14);
      empty.setBackground(ui.segmentedShape(ui.surface, 3));
      empty.addView(ui.label("暂无待确认记录", 15, ui.text, true));
      ui.gap(empty, 3);
      empty.addView(ui.label("开启自动识别后，识别到的交易会先显示在这里等待确认。", 12, ui.muted, false));
      body.addView(empty);
    }
  }

  private void openOverlaySettings() {
    try {
      startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
    } catch (Exception e) {
      showNotice("无法打开悬浮窗设置，请在系统设置中为拾账允许显示在其他应用上层。");
    }
  }

  private void openAppNotificationSettings() {
    try {
      Intent intent = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
          ? new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
          : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
      startActivity(intent);
    } catch (Exception e) {
      showNotice("无法打开系统通知设置，请在系统设置中管理拾账通知权限。");
    }
  }

  private void openSystemSettings(String action, String fallbackMessage) {
    try {
      startActivity(new Intent(action));
    } catch (ActivityNotFoundException e) {
      Toast.makeText(this, fallbackMessage, Toast.LENGTH_LONG).show();
    }
  }

  private void showCategoriesPage() {
    buildPage("账单分类管理", this::handleToolbarBack);

    LinearLayout tabs = ui.row();
    GradientDrawable tabHolderBg = new GradientDrawable();
    tabHolderBg.setColor(ui.surface);
    tabHolderBg.setCornerRadius(ui.dp(24));
    tabs.setBackground(tabHolderBg);
    ui.pad(tabs, 4, 4, 4, 4);
    boolean isIncomeTab = "income".equals(categoryTabDirection);
    String[][] dirOptions = new String[][]{{"expenses", "支出分类"}, {"income", "收入分类"}};
    for (String[] opt : dirOptions) {
      final String dirKey = opt[0];
      boolean active = dirKey.equals(categoryTabDirection);
      TextView tab = ui.label(opt[1], 14, active ? onPrimaryContainer() : ui.muted, active);
      tab.setGravity(Gravity.CENTER);
      ui.pad(tab, 12, 10, 12, 10);
      if (active) {
        tab.setBackground(ui.shape(primaryContainer(), 20));
      }
      tab.setOnClickListener(v -> {
        categoryTabDirection = dirKey;
        show();
      });
      tabs.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
    }
    body.addView(tabs);
    ui.gap(body, 12);

    body.addView(settingRow(
        R.drawable.reference_ic_action_add,
        ui.accent,
        "新建账单分类",
        "为" + (isIncomeTab ? "收入" : "支出") + "添加自定义名称与专属图标",
        0,
        () -> SettingsDetailActivity.startCategoryEditor(this, null, categoryTabDirection, true, "")));
    ui.gap(body, 2);
    body.addView(settingRow(
        "分类层级、隐藏与回收站",
        "管理二级大类归属、取消隐藏与恢复已删分类",
        2,
        () -> CategoryManageActivity.start(this)));

    List<CategoryStore.Category> allInDir;
    Map<String, String> parentIds = new HashMap<>();
    Map<String, Integer> billCounts = new HashMap<>();
    Map<String, Boolean> customizedMap = new HashMap<>();
    try (Ledger db = new Ledger(this)) {
      SQLiteDatabase wdb = db.getWritableDatabase();
      CategoryManageActivity.ensure(wdb);
      allInDir = CategoryStore.list(wdb, categoryTabDirection);
      try (Cursor cur = wdb.rawQuery("SELECT category_id, parent_id FROM category_hierarchy", null)) {
        while (cur.moveToNext()) {
          parentIds.put(cur.getString(0), cur.getString(1) == null ? "" : cur.getString(1));
        }
      }
      try (Cursor cur = wdb.rawQuery("SELECT raw FROM bills", null)) {
        while (cur.moveToNext()) {
          try {
            String cid = new JSONObject(cur.getString(0)).optString("category", "");
            if (!cid.isEmpty()) billCounts.put(cid, billCounts.getOrDefault(cid, 0) + 1);
          } catch (JSONException ignored) {
          }
        }
      }
      for (CategoryStore.Category cat : allInDir) {
        if (!cat.custom && CategoryStore.isSystemCustomized(wdb, cat.id)) {
          customizedMap.put(cat.id, Boolean.TRUE);
        }
      }
    }

    body.addView(ui.sectionTitle("分类列表与排序（共 " + allInDir.size() + " 项）"));
    if (allInDir.isEmpty()) {
      LinearLayout empty = ui.col();
      empty.setMinimumHeight(ui.dp(56));
      ui.pad(empty, 16, 14, 16, 14);
      empty.setBackground(ui.segmentedShape(ui.surface, 3));
      empty.addView(ui.label("暂无可用分类", 14, ui.text, true));
      ui.gap(empty, 4);
      empty.addView(ui.label("可点击上方“新建账单分类”或前往回收站恢复分类。", 12, ui.muted, false));
      body.addView(empty);
      return;
    }

    for (int i = 0; i < allInDir.size(); i++) {
      final CategoryStore.Category cat = allInDir.get(i);
      int pos = allInDir.size() == 1 ? 3 : (i == 0 ? 0 : (i == allInDir.size() - 1 ? 2 : 1));
      String parentId = parentIds.getOrDefault(cat.id, "");
      List<String> siblings = siblingsInGroup(allInDir, parentIds, parentId);
      int sibIdx = siblings.indexOf(cat.id);
      boolean customized = Boolean.TRUE.equals(customizedMap.get(cat.id));
      int used = billCounts.getOrDefault(cat.id, 0);
      body.addView(
          categoryManageRow(
              cat,
              isIncomeTab,
              !parentId.isEmpty(),
              customized,
              used,
              pos,
              siblings,
              sibIdx));
      if (i < allInDir.size() - 1) ui.gap(body, 2);
    }
  }

  private View categoryManageRow(
      CategoryStore.Category cat,
      boolean isIncomeTab,
      boolean isChild,
      boolean customized,
      int billCount,
      int segMode,
      List<String> siblings,
      int sibIdx) {
    LinearLayout row = ui.row();
    row.setMinimumHeight(ui.dp(56));
    ui.pad(row, isChild ? 28 : 16, 10, 12, 10);
    row.setBackground(segmentedRipple(ui.surface, segMode));

    ImageView icon = new ImageView(this);
    icon.setImageResource(ReferenceCategoryIcon.resource(cat.iconKey, cat.name, isIncomeTab));
    icon.setImageTintList(ColorStateList.valueOf(cat.custom || customized ? ui.accent : ui.muted));
    LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24));
    ip.rightMargin = ui.dp(14);
    row.addView(icon, ip);

    LinearLayout info = ui.col();
    info.addView(ui.label(isChild ? "↳ " + cat.name : cat.name, 15, ui.text, false));
    String kindTag = cat.custom ? "自定义" : (customized ? "系统(已修改)" : "系统默认");
    String dirTag = "all".equals(cat.direction) ? "通用" : ("income".equals(cat.direction) ? "收入" : "支出");
    String subText = kindTag + " · " + dirTag + (billCount > 0 ? " · " + billCount + " 笔账单" : "");
    TextView sub = ui.label(subText, 12, ui.muted, false);
    ui.pad(sub, 0, 2, 0, 0);
    info.addView(sub);
    row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

    if (sibIdx > 0) {
      row.addView(orderChip("↑", () -> applySiblingOrder(siblings, sibIdx, sibIdx - 1)));
    }
    if (sibIdx >= 0 && sibIdx < siblings.size() - 1) {
      row.addView(orderChip("↓", () -> applySiblingOrder(siblings, sibIdx, sibIdx + 1)));
    }

    row.setOnClickListener(v -> showCategoryActionsDialog(cat, customized, siblings, sibIdx));
    return row;
  }

  private View orderChip(String textLabel, Runnable onClick) {
    TextView btn = ui.label(textLabel, 13, ui.accent, true);
    btn.setGravity(Gravity.CENTER);
    btn.setBackground(ui.shape(primaryContainer(), 8));
    btn.setTextColor(onPrimaryContainer());
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28));
    lp.leftMargin = ui.dp(6);
    btn.setLayoutParams(lp);
    btn.setOnClickListener(v -> onClick.run());
    return btn;
  }

  private static List<String> siblingsInGroup(
      List<CategoryStore.Category> allInDir, Map<String, String> parentIds, String parentId) {
    ArrayList<String> list = new ArrayList<>();
    String targetParent = parentId == null ? "" : parentId;
    for (CategoryStore.Category c : allInDir) {
      String p = parentIds.getOrDefault(c.id, "");
      if (targetParent.equals(p)) list.add(c.id);
    }
    return list;
  }

  private void applySiblingOrder(List<String> siblings, int fromIdx, int toIdx) {
    if (fromIdx < 0 || toIdx < 0 || fromIdx >= siblings.size() || toIdx >= siblings.size()) return;
    ArrayList<String> ordered = new ArrayList<>(siblings);
    String moved = ordered.remove(fromIdx);
    ordered.add(toIdx, moved);
    try (Ledger db = new Ledger(this)) {
      CategoryStore.reorderSiblings(db.getWritableDatabase(), ordered);
    }
    show();
  }

  private void showCategoryActionsDialog(
      CategoryStore.Category cat, boolean customized, List<String> siblings, int sibIdx) {
    ArrayList<String> labels = new ArrayList<>();
    ArrayList<Runnable> actions = new ArrayList<>();

    labels.add("编辑名称、方向与图标");
    actions.add(
        () -> SettingsDetailActivity.startCategoryEditor(this, cat.id, categoryTabDirection, true, null));

    if (!cat.custom && customized) {
      labels.add("恢复系统默认");
      actions.add(() -> CategoryEditorUi.confirmResetSystemCategory(this, ui, cat, this::show));
    }
    if (sibIdx > 0) {
      labels.add("置顶");
      actions.add(() -> applySiblingOrder(siblings, sibIdx, 0));
      labels.add("上移");
      actions.add(() -> applySiblingOrder(siblings, sibIdx, sibIdx - 1));
    }
    if (sibIdx >= 0 && sibIdx < siblings.size() - 1) {
      labels.add("下移");
      actions.add(() -> applySiblingOrder(siblings, sibIdx, sibIdx + 1));
    }
    labels.add("迁移原分类数据到其他分类...");
    actions.add(() -> CategoryEditorUi.showMigrateDialog(this, ui, cat, this::show));

    if (!"other".equals(cat.id)) {
      labels.add("隐藏分类");
      actions.add(() -> {
        try (Ledger db = new Ledger(this)) {
          CategoryEditorUi.setCategoryHidden(db.getWritableDatabase(), cat.id, true);
        }
        show();
      });
    }
    if (cat.custom) {
      labels.add("移入回收站");
      actions.add(() -> CategoryEditorUi.confirmDeleteOrTrash(this, ui, cat, true, this::show));
      labels.add("永久删除并迁移...");
      actions.add(() -> CategoryEditorUi.confirmDeleteOrTrash(this, ui, cat, false, this::show));
    }

    new MaterialAlertDialogBuilder(this)
        .setTitle(cat.name)
        .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
        .setNegativeButton("取消", null)
        .show();
  }

  private void confirmCandidate(String id, String amount, String direction, String status, String source,
                                String merchant, String suggested, String reason, String method,
                                String duplicate, String timeSource, long time) {
    CandidateConfirmDialog.show(this, id, amount, direction, status, source, merchant, suggested,
        reason, method, duplicate, timeSource, time, this::show);
  }
}
