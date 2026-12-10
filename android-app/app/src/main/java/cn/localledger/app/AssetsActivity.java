package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.view.GravityCompat;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Account balances change only for explicitly linked, versioned postings or manual reconciliation. */
public final class AssetsActivity extends Activity {
  static final String EXTRA_SUBPAGE = "subpage";
  static final String EXTRA_SUBPAGE_ONLY = "subpage_only";
  static final String EXTRA_ACCOUNT_ID = "account_id";
  static final String SUBPAGE_DETAIL = "detail";
  static final String SUBPAGE_MANAGE = "manage";
  static final String SUBPAGE_CHART = "chart";
  static final String SUBPAGE_MANAGEMENT = "management";

  static void openSubpage(Context context, String subpage, String accountId) {
    Intent intent = new Intent(context, AssetsActivity.class);
    intent.putExtra(EXTRA_SUBPAGE, subpage);
    intent.putExtra(EXTRA_SUBPAGE_ONLY, true);
    if (accountId != null) intent.putExtra(EXTRA_ACCOUNT_ID, accountId);
    context.startActivity(intent);
  }

  private LinearLayout content, overviewContainer, subpageContainer;
  private FrameLayout stage;
  private TextView drawerCaption;
  private AccountOverviewController accountController;
  private int ink, muted, bg, surface, surfaceContainer, surfaceHigh, accent, primaryContainer, onPrimaryContainer, amountGreen, amountRed;
  private boolean subpageOnly, managementScreen, accountChartPage, accountManagePage, detailFromManagement, assetsByGroup, liabilitiesByGroup, assetsPercent, liabilitiesPercent, hasShownInitialPage, pausedSinceCreate;
  private String detailAccountId, detailSearch = "";
  private androidx.drawerlayout.widget.DrawerLayout accountDrawer;
  private AppBottomNavigation accountNav;

  private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
  private TextView text(String s, int size, int color) { TextView v = new TextView(this); v.setText(s); v.setTextSize(size); v.setTextColor(color); return v; }
  private LinearLayout col() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v; }
  private boolean isNight() { return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES; }

  private void applyPalette(boolean managementPalette) {
    boolean dark = isNight();
    bg = dark ? 0xff101418 : 0xfff8f9ff;
    surface = dark ? 0xff191c20 : 0xfff2f3f9;
    surfaceContainer = dark ? 0xff1d2024 : 0xffeceef4;
    surfaceHigh = dark ? 0xff272a2f : 0xffe6e8ee;
    ink = dark ? 0xffe1e2e8 : 0xff191c20;
    muted = dark ? 0xffc3c7cf : 0xff42474e;
    accent = dark ? 0xffa0cafd : 0xff35618e;
    primaryContainer = dark ? 0xff184974 : 0xffd1e4ff;
    onPrimaryContainer = dark ? 0xffd1e4ff : 0xff184974;
    amountGreen = dark ? 0xff5dd4b1 : 0xff0d7a5f;
    amountRed = dark ? 0xffffb4ab : 0xffba1a1a;
    getWindow().setStatusBarColor(bg);
    getWindow().setNavigationBarColor(bg);
    getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
  }

  @Override protected void onCreate(Bundle state) {
    AppearanceSettings.apply(this);
    super.onCreate(state);
    boolean restoredHideAmounts = state != null && state.getBoolean("hideAmounts", false);
    ArrayList<String> restoredCollapsed = state != null ? state.getStringArrayList("collapsedGroups") : null;
    if (state != null) {
      subpageOnly = state.getBoolean("subpageOnly", false);
      assetsByGroup = state.getBoolean("assetsByGroup", false);
      liabilitiesByGroup = state.getBoolean("liabilitiesByGroup", false);
      assetsPercent = state.getBoolean("assetsPercent", false);
      liabilitiesPercent = state.getBoolean("liabilitiesPercent", false);
    } else if (getIntent() != null) {
      subpageOnly = getIntent().getBooleanExtra(EXTRA_SUBPAGE_ONLY, false);
    }
    initShell(restoredHideAmounts, restoredCollapsed);
    routeIntent(getIntent(), state);
  }

  @Override protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    if (intent != null && intent.hasExtra(EXTRA_SUBPAGE_ONLY)) {
      subpageOnly = intent.getBooleanExtra(EXTRA_SUBPAGE_ONLY, false);
    }
    routeIntent(intent, null);
  }

  private void routeIntent(Intent intent, Bundle state) {
    if (state != null) {
      detailFromManagement = state.getBoolean("detailFromManagement", false);
      detailSearch = state.getString("detailSearch", "");
      String detail = state.getString("detailAccountId");
      if (detail != null) showAccountDetail(detail);
      else if (state.getBoolean("accountChartPage", false)) showAccountChart();
      else if (state.getBoolean("managementScreen", false)) showManagement();
      else if (state.getBoolean("accountManagePage", false)) accountManage();
      else show();
      return;
    }
    String subpage = intent != null ? intent.getStringExtra(EXTRA_SUBPAGE) : null;
    if (SUBPAGE_DETAIL.equals(subpage)) showAccountDetail(intent.getStringExtra(EXTRA_ACCOUNT_ID));
    else if (SUBPAGE_MANAGE.equals(subpage)) accountManage();
    else if (SUBPAGE_CHART.equals(subpage)) showAccountChart();
    else if (SUBPAGE_MANAGEMENT.equals(subpage) || (intent != null && intent.getBooleanExtra("open_management", false))) showManagement();
    else show();
  }

  @Override protected void onSaveInstanceState(Bundle state) {
    state.putBoolean("subpageOnly", subpageOnly);
    state.putBoolean("hideAmounts", accountController != null && accountController.isHideAmounts());
    state.putBoolean("assetsByGroup", assetsByGroup);
    state.putBoolean("liabilitiesByGroup", liabilitiesByGroup);
    state.putBoolean("assetsPercent", assetsPercent);
    state.putBoolean("liabilitiesPercent", liabilitiesPercent);
    state.putBoolean("accountChartPage", accountChartPage);
    state.putBoolean("accountManagePage", accountManagePage);
    state.putBoolean("detailFromManagement", detailFromManagement);
    state.putBoolean("managementScreen", managementScreen);
    state.putString("detailAccountId", detailAccountId);
    state.putString("detailSearch", detailSearch);
    state.putStringArrayList("collapsedGroups", accountController == null ? new ArrayList<>() : accountController.collapsedGroupsList());
    super.onSaveInstanceState(state);
  }

  private void initShell(boolean hideAmounts, ArrayList<String> collapsedGroups) {
    applyPalette(false);
    boolean dark = isNight();

    accountDrawer = new androidx.drawerlayout.widget.DrawerLayout(this);
    accountDrawer.setBackgroundColor(bg);
    accountDrawer.addDrawerListener(new androidx.drawerlayout.widget.DrawerLayout.SimpleDrawerListener() {
      @Override public void onDrawerOpened(View drawerView) { refreshDrawerBillCount(); }
    });

    stage = new FrameLayout(this);
    accountDrawer.addView(stage, new androidx.drawerlayout.widget.DrawerLayout.LayoutParams(-1, -1));

    overviewContainer = col();
    overviewContainer.setBackgroundColor(bg);
    View navigationInset = new View(this);
    navigationInset.setBackgroundColor(dark ? 0xff1d2024 : 0xffeceef4);
    SystemBars.applyWithBottomNavigation(overviewContainer, navigationInset);

    accountController = new AccountOverviewController(this, new AccountOverviewController.Host() {
      @Override public void onOpenDrawer() { if (accountDrawer != null) accountDrawer.openDrawer(GravityCompat.START); }
      @Override public void onOpenAccountDetail(String accountId) { detailFromManagement = false; showAccountDetail(accountId); }
      @Override public void onOpenAccountManage() { accountManage(); }
      @Override public void onOpenAccountChart() { showAccountChart(); }
      @Override public void onOpenBudgetManagement() { showManagement(); }
      @Override public void onAccountsMutated() { LedgerWidgets.refreshAllAsync(AssetsActivity.this); }
    });
    accountController.setHideAmounts(hideAmounts);
    accountController.restoreCollapsedGroups(collapsedGroups);
    overviewContainer.addView(accountController.view(), new LinearLayout.LayoutParams(-1, 0, 1));
    overviewContainer.addView(accountNavigation(dark), new LinearLayout.LayoutParams(-1, dp(56)));
    overviewContainer.addView(navigationInset, new LinearLayout.LayoutParams(-1, 0));
    stage.addView(overviewContainer, new FrameLayout.LayoutParams(-1, -1));

    subpageContainer = col();
    subpageContainer.setBackgroundColor(bg);
    subpageContainer.setVisibility(View.GONE);
    SystemBars.apply(subpageContainer);
    stage.addView(subpageContainer, new FrameLayout.LayoutParams(-1, -1));

    View side = accountDrawerContent();
    SystemBars.apply(side);
    accountDrawer.addView(side, new androidx.drawerlayout.widget.DrawerLayout.LayoutParams(dp(308), -1, Gravity.START));
    setContentView(accountDrawer);
  }

  private void refreshDrawerBillCount() {
    if (drawerCaption == null) return;
    long count = 0;
    try (Ledger db = new Ledger(this);
         Cursor c = db.getReadableDatabase().rawQuery("SELECT count(*) FROM bills", null)) {
      if (c.moveToFirst()) count = c.getLong(0);
    }
    drawerCaption.setText("已记录 " + count + " 笔账单");
  }

  private void prepareSubpage(boolean managementPalette) {
    applyPalette(managementPalette);
    overviewContainer.setVisibility(View.GONE);
    subpageContainer.setVisibility(View.VISIBLE);
    subpageContainer.setBackgroundColor(bg);
    subpageContainer.removeAllViews();
    if (accountDrawer != null) {
      accountDrawer.closeDrawers();
      accountDrawer.setDrawerLockMode(androidx.drawerlayout.widget.DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
    }
  }

  private void returnFromRootSubpage() {
    if (subpageOnly) {
      finish();
      return;
    }
    showOverview(true);
  }

  /** Account list is derived from existing manually reconciled balances. */
  private void show() { showOverview(false); }

  private void showOverview(boolean animate) {
    boolean wasSubpage = managementScreen || accountChartPage || accountManagePage || detailAccountId != null;
    managementScreen = false;
    accountChartPage = false;
    accountManagePage = false;
    detailAccountId = null;
    detailSearch = "";
    applyPalette(false);
    overviewContainer.setBackgroundColor(bg);
    overviewContainer.setVisibility(View.VISIBLE);
    subpageContainer.setVisibility(View.GONE);
    subpageContainer.removeAllViews();
    content = null;
    if (accountDrawer != null) {
      accountDrawer.setDrawerLockMode(androidx.drawerlayout.widget.DrawerLayout.LOCK_MODE_UNLOCKED);
    }
    accountController.refresh();
    if (accountNav != null) accountNav.selectSilently(AppBottomNavigation.ACCOUNT);
    int dir = (hasShownInitialPage && animate && wasSubpage) ? -1 : 0;
    hasShownInitialPage = true;
    UiTransitions.playSlideTransition(overviewContainer, dir);
  }

  private View accountDrawerItem(int icon, String title, Runnable action) {
    LinearLayout entry = new LinearLayout(this);
    entry.setGravity(Gravity.CENTER_VERTICAL);
    entry.setPadding(dp(16), 0, dp(16), 0);
    entry.setMinimumHeight(dp(56));
    android.widget.ImageView image = new android.widget.ImageView(this);
    image.setImageResource(icon);
    image.setColorFilter(ink);
    entry.addView(image, new LinearLayout.LayoutParams(dp(24), dp(24)));
    TextView label = text(title, 14, ink);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
    lp.leftMargin = dp(12);
    entry.addView(label, lp);
    entry.setOnClickListener(v -> { accountDrawer.closeDrawer(GravityCompat.START); action.run(); });
    return entry;
  }

  private View accountDrawerContent() {
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.setBackgroundColor(surface);
    LinearLayout panel = col();
    panel.setPadding(0, 0, 0, dp(24));
    boolean dark =
        (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
    drawerCaption = text("本地账本", 13, muted);
    panel.addView(DrawerBrandHelper.createHeader(this, accent, ink, muted, dark, drawerCaption));
    panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_auto, "自动记账", () -> SettingsActivity.start(this, SettingsActivity.PAGE_AUTO)));
    panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_cycle, "周期记账", () -> startActivity(new Intent(this, RecurringActivity.class))));
    panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_ysyf, "应收应付", () -> PreActivity.start(this)));
    panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_setting, "设置", () -> SettingsActivity.start(this, SettingsActivity.PAGE_HOME)));
    TextView data = text("数据", 12, muted);
    data.setPadding(dp(24), dp(16), dp(16), dp(4));
    panel.addView(data);
    panel.addView(accountDrawerItem(R.drawable.reference_ic_local_export, "备份与导入导出", () -> BackupExportActivity.start(this, BackupExportActivity.TAB_BACKUP)));
    panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_delete, "回收站", () -> BillRecycleBin.show(this)));
    TextView tools = text("账单工具", 12, muted);
    tools.setPadding(dp(24), dp(16), dp(16), dp(4));
    panel.addView(tools);
    panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_bx, "退款记录", () -> Refunds.list(this, this::show)));
    panel.addView(accountDrawerItem(R.drawable.setting_ref_ic_pencil_outline, "批量编辑", () -> BatchBills.show(this, this::show)));
    TextView assetTools = text("资产与账户", 12, muted);
    assetTools.setPadding(dp(24), dp(16), dp(16), dp(4));
    panel.addView(assetTools);
    panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_ysyf, "资产趋势与分布", () -> AccountChartActivity.start(this)));
    panel.addView(accountDrawerItem(R.drawable.account_ref_sort, "账户与分组排序", () -> AccountSortActivity.start(this)));
    panel.addView(accountDrawerItem(R.drawable.reference_ic_menu_bx, "借贷往来管理", () -> LoansActivity.start(this)));
    panel.addView(accountDrawerItem(R.drawable.account_ref_cash, "多币种与汇率", () -> CurrenciesActivity.start(this)));
    scroll.addView(panel);
    return scroll;
  }

  private View accountNavigation(boolean dark) {
    AppBottomNavigation bar = new AppBottomNavigation(this, dark, AppBottomNavigation.ACCOUNT);
    accountNav = bar;
    bar.setDestinationListener(destination -> {
      if (destination == AppBottomNavigation.ACCOUNT) return;
      bar.afterSelection(() -> {
        if (isFinishing() || isDestroyed()) return;
        Intent intent = new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("navigation_target", destination);
        startActivity(intent);
        finish();
        UiTransitions.applyFadeTransition(this);
      });
    });
    return bar;
  }

  private GradientDrawable accountShape(int color, int radius) {
    GradientDrawable shape = new GradientDrawable();
    shape.setColor(color);
    shape.setCornerRadius(dp(radius));
    return shape;
  }

  private GradientDrawable segmentedShape(int color, int mode) {
    float top = dp(mode == 0 || mode == 3 ? 16 : 4);
    float bottom = dp(mode == 2 || mode == 3 ? 16 : 4);
    GradientDrawable shape = new GradientDrawable();
    shape.setColor(color);
    shape.setCornerRadii(new float[]{top, top, top, top, bottom, bottom, bottom, bottom});
    return shape;
  }

  private View emptyLottieView(String titleText, String subText, int animDp, String actionText, Runnable action) {
    LinearLayout box = col();
    box.setGravity(Gravity.CENTER_HORIZONTAL);
    box.setPadding(dp(24), dp(36), dp(24), dp(36));
    LottieAnimationView anim = new LottieAnimationView(this);
    anim.setAnimation("reference_puzzle.json");
    anim.setRepeatCount(LottieDrawable.INFINITE);
    anim.playAnimation();
    box.addView(anim, new LinearLayout.LayoutParams(dp(animDp), dp(animDp)));
    TextView title = text(titleText, 16, ink);
    title.setTypeface(null, Typeface.BOLD);
    title.setGravity(Gravity.CENTER);
    title.setPadding(0, dp(8), 0, 0);
    box.addView(title);
    if (subText != null && !subText.isEmpty()) {
      TextView sub = text(subText, 13, muted);
      sub.setGravity(Gravity.CENTER);
      sub.setPadding(0, dp(4), 0, 0);
      box.addView(sub);
    }
    if (actionText != null && action != null) {
      TextView pill = text(actionText, 13, onPrimaryContainer);
      pill.setTypeface(null, Typeface.BOLD);
      pill.setGravity(Gravity.CENTER);
      pill.setBackground(accountShape(primaryContainer, 16));
      pill.setPadding(dp(16), 0, dp(16), 0);
      pill.setOnClickListener(v -> action.run());
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(32));
      lp.topMargin = dp(16);
      box.addView(pill, lp);
    }
    return box;
  }

  private String displayMoney(BigDecimal n) {
    return (accountController != null && accountController.isHideAmounts()) ? "••••" : money(n);
  }

  private View iconButton(int resource, String description, Runnable click) {
    android.widget.ImageView view = new android.widget.ImageView(this);
    view.setImageResource(resource);
    view.setColorFilter(muted);
    view.setPadding(dp(14), dp(14), dp(14), dp(14));
    view.setContentDescription(description);
    view.setOnClickListener(v -> click.run());
    return view;
  }

  private void openAccountDialog(String[] item) {
    AccountOverviewController.showAccountDialog(this, item, () -> {
      LedgerWidgets.refreshAllAsync(this);
      if (detailAccountId != null) showAccountDetail(detailAccountId);
      else if (accountManagePage) accountManage();
      else show();
    });
  }

  private void accountManage() {
    int dir = !hasShownInitialPage ? 0 : (detailAccountId != null ? -1 : (accountManagePage ? 0 : 1));
    accountManagePage = true;
    managementScreen = false;
    accountChartPage = false;
    detailAccountId = null;
    detailSearch = "";
    prepareSubpage(false);
    LinearLayout toolbar = new LinearLayout(this);
    toolbar.setGravity(Gravity.CENTER_VERTICAL);
    toolbar.addView(iconButton(R.drawable.account_ref_back, "返回账户", this::returnFromRootSubpage), new LinearLayout.LayoutParams(dp(56), dp(56)));
    TextView title = text("账户管理", 18, ink);
    title.setGravity(Gravity.CENTER_VERTICAL);
    toolbar.addView(title, new LinearLayout.LayoutParams(0, dp(56), 1));
    toolbar.addView(iconButton(R.drawable.account_ref_sort, "账户与分组排序", () -> AccountSortActivity.start(this)), new LinearLayout.LayoutParams(dp(48), dp(56)));
    toolbar.addView(iconButton(R.drawable.account_ref_add, "新增账户", () -> openAccountDialog(null)), new LinearLayout.LayoutParams(dp(48), dp(56)));
    subpageContainer.addView(toolbar);
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    subpageContainer.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    content = col();
    content.setPadding(dp(16), dp(8), dp(16), dp(24));
    scroll.addView(content);
    java.util.ArrayList<String[]> items = new java.util.ArrayList<>();
    try (Ledger ledger = new Ledger(this);
         Cursor c = ledger.getReadableDatabase().rawQuery(
             "SELECT id,name,account_group,bank,icon,balance FROM asset_accounts ORDER BY sort_order,rowid", null)) {
      while (c.moveToNext()) {
        String[] item = new String[6];
        for (int j = 0; j < item.length; j++) item[j] = c.getString(j);
        items.add(item);
      }
    }
    if (items.isEmpty()) {
      content.addView(emptyLottieView("暂无账户", "点击右上角新增账户", 180, "新增账户", () -> openAccountDialog(null)));
    } else {
      for (int idx = 0; idx < items.size(); idx++) {
        final String[] item = items.get(idx);
        int mode = items.size() == 1 ? 3 : (idx == 0 ? 0 : (idx == items.size() - 1 ? 2 : 1));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(60));
        row.setPadding(dp(16), dp(8), dp(16), dp(8));
        row.setBackground(segmentedShape(surface, mode));
        int resource = AccountOverviewController.accountIconResource(item[4]);
        if (item[4].isEmpty() || resource != 0) {
          ImageView image = new ImageView(this);
          image.setImageResource(resource == 0 ? R.drawable.account_ref_cash : resource);
          row.addView(image, new LinearLayout.LayoutParams(dp(24), dp(24)));
        } else {
          TextView icon = text(item[4], 14, accent);
          icon.setGravity(Gravity.CENTER);
          row.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
        }
        LinearLayout labels = col();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.leftMargin = dp(12);
        row.addView(labels, lp);
        TextView nameView = text(item[1], 14, ink);
        nameView.setTypeface(null, Typeface.BOLD);
        labels.addView(nameView);
        TextView sub = text(item[2] + (item[3].isEmpty() ? "" : " · " + item[3]), 12, muted);
        sub.setPadding(0, dp(4), 0, 0);
        labels.addView(sub);
        ImageView more = new ImageView(this);
        more.setImageResource(R.drawable.account_ref_sort);
        more.setColorFilter(muted);
        more.setPadding(dp(8), dp(8), dp(8), dp(8));
        more.setContentDescription("管理或长按排序 " + item[1]);
        more.setOnClickListener(v -> accountActions(item));
        row.addView(more, new LinearLayout.LayoutParams(dp(40), dp(40)));
        View.OnLongClickListener startDrag = v -> row.startDragAndDrop(
            android.content.ClipData.newPlainText("account", item[0]), new View.DragShadowBuilder(row), item[0], 0);
        row.setOnLongClickListener(startDrag);
        more.setOnLongClickListener(startDrag);
        row.setOnDragListener((view, event) -> {
          if (!(event.getLocalState() instanceof String)) return false;
          switch (event.getAction()) {
            case android.view.DragEvent.ACTION_DRAG_STARTED:
              return true;
            case android.view.DragEvent.ACTION_DROP:
              moveAccountTo((String) event.getLocalState(), item[0], event.getY() > view.getHeight() / 2f);
              return true;
            default:
              return true;
          }
        });
        row.setOnClickListener(v -> { detailFromManagement = true; showAccountDetail(item[0]); });
        content.addView(row);
        if (idx < items.size() - 1) gap(2);
      }
    }
    hasShownInitialPage = true;
    UiTransitions.playSlideTransition(subpageContainer, dir);
  }

  private void leaveAccountDetail() {
    if (detailFromManagement) {
      detailFromManagement = false;
      accountManage();
    } else {
      returnFromRootSubpage();
    }
  }

  private void showManagement() {
    int dir = !hasShownInitialPage ? 0 : (managementScreen ? 0 : 1);
    managementScreen = true;
    accountChartPage = false;
    accountManagePage = false;
    detailAccountId = null;
    detailSearch = "";
    prepareSubpage(true);
    LinearLayout toolbar = new LinearLayout(this);
    toolbar.setGravity(Gravity.CENTER_VERTICAL);
    toolbar.addView(iconButton(R.drawable.account_ref_back, "返回账户", this::returnFromRootSubpage), new LinearLayout.LayoutParams(dp(56), dp(56)));
    TextView title = text("预算与周期", 18, ink);
    title.setTypeface(null, Typeface.BOLD);
    title.setGravity(Gravity.CENTER_VERTICAL);
    toolbar.addView(title, new LinearLayout.LayoutParams(0, dp(56), 1));
    subpageContainer.addView(toolbar);
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    subpageContainer.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    content = col();
    content.setPadding(dp(16), dp(8), dp(16), dp(32));
    scroll.addView(content);
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountOverviewController.initTables(db);
      line("预算与目标", "创建", () -> startActivity(new android.content.Intent(this, BudgetsActivity.class).putExtra("create", true)));
      String month = new SimpleDateFormat("yyyy-MM", Locale.CHINA).format(Calendar.getInstance().getTime());
      BigDecimal budget = null;
      try (Cursor c = db.rawQuery("SELECT amount FROM monthly_budgets WHERE month=?", new String[]{month})) {
        if (c.moveToFirst()) budget = new BigDecimal(c.getString(0));
      }
      int scopedCount = 0;
      String primarySummary = "尚未设置本月预算与目标，点击管理或创建";
      try {
        java.util.List<BudgetStore.Budget> defs = BudgetStore.list(db, month);
        scopedCount = defs.size();
        if (!defs.isEmpty()) {
          BudgetStore.Budget first = defs.get(0);
          primarySummary = scopedCount + " 项预算与目标 · 「" + first.name + "」" + (first.overspent() ? "超支 ¥" : "剩余 ¥") + money(first.remaining().abs());
        }
      } catch (Exception ignored) {}
      java.util.ArrayList<String[]> budgetCards = new java.util.ArrayList<>();
      java.util.ArrayList<Runnable> budgetClicks = new java.util.ArrayList<>();
      budgetCards.add(new String[]{"预算与目标（" + month + "）", primarySummary});
      budgetClicks.add(() -> startActivity(new android.content.Intent(this, BudgetsActivity.class).putExtra("month", month)));
      if (budget != null) {
        budgetCards.add(new String[]{month + "  旧版月度预算 ¥" + money(budget), "可在「预算与目标」顶部一键迁移为新版预算，或点击调整"});
        budgetClicks.add(this::budgetDialog);
      }
      try (Cursor c = db.rawQuery("SELECT month,amount FROM monthly_budgets WHERE month<>? ORDER BY month", new String[]{month})) {
        while (c.moveToNext()) {
          final String m = c.getString(0);
          budgetCards.add(new String[]{m + "  旧版预算 ¥" + money(new BigDecimal(c.getString(1))), "其他月份的旧版月度预算 · 点击管理"});
          budgetClicks.add(() -> startActivity(new android.content.Intent(this, BudgetsActivity.class).putExtra("month", m)));
        }
      }
      for (int i = 0; i < budgetCards.size(); i++) {
        int mode = budgetCards.size() == 1 ? 3 : (i == 0 ? 0 : (i == budgetCards.size() - 1 ? 2 : 1));
        boxSegmented(budgetCards.get(i)[0], budgetCards.get(i)[1], mode, budgetClicks.get(i));
        if (i < budgetCards.size() - 1) gap(2);
      }
      gap(16);
      boxSegmented("分期管理", "逐期确认生成账单", 0, () -> startActivity(new android.content.Intent(this, InstallmentsActivity.class)));
      gap(2);
      boxSegmented("周期记账", "日、周、月、季、年任务与自动执行", 2, () -> startActivity(new android.content.Intent(this, RecurringActivity.class)));
    }
    hasShownInitialPage = true;
    UiTransitions.playSlideTransition(subpageContainer, dir);
  }

  private void refreshVisiblePage() {
    if (detailAccountId != null) showAccountDetail(detailAccountId);
    else if (accountChartPage) showAccountChart();
    else if (managementScreen) showManagement();
    else if (accountManagePage) accountManage();
    else if (!subpageOnly) show();
  }

  @Override protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (pausedSinceCreate) {
      pausedSinceCreate = false;
      refreshVisiblePage();
    }
    if (!subpageOnly && !managementScreen && !accountChartPage && !accountManagePage && detailAccountId == null && accountNav != null) {
      accountNav.selectSilently(AppBottomNavigation.ACCOUNT);
    }
  }

  @Override protected void onPause() {
    pausedSinceCreate = true;
    if (accountNav != null) accountNav.cancelPending();
    super.onPause();
  }

  @Override public void onBackPressed() {
    if (accountChartPage) { returnFromRootSubpage(); return; }
    if (detailAccountId != null) { leaveAccountDetail(); return; }
    if (accountManagePage) { returnFromRootSubpage(); return; }
    if (!managementScreen && accountDrawer != null && accountDrawer.isDrawerOpen(GravityCompat.START)) {
      accountDrawer.closeDrawer(GravityCompat.START);
      return;
    }
    if (managementScreen) { returnFromRootSubpage(); return; }
    super.onBackPressed();
  }
  private String money(BigDecimal n){return n.setScale(2,RoundingMode.HALF_UP).toPlainString();}
  private void gap(int h){content.addView(new View(this),new LinearLayout.LayoutParams(1,dp(h)));}
  private void line(String title, String action, Runnable click) {
    LinearLayout row = new LinearLayout(this);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(dp(4), dp(8), dp(4), dp(8));
    TextView t = text(title, 15, accent);
    t.setTypeface(null, Typeface.BOLD);
    row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
    TextView a = text(action, 13, onPrimaryContainer);
    a.setTypeface(null, Typeface.BOLD);
    a.setGravity(Gravity.CENTER);
    a.setBackground(accountShape(primaryContainer, 16));
    a.setPadding(dp(14), 0, dp(14), 0);
    a.setOnClickListener(v -> click.run());
    row.addView(a, new LinearLayout.LayoutParams(-2, dp(32)));
    content.addView(row);
  }

  private void box(String title, String detail, Runnable click) {
    boxSegmented(title, detail, 3, click);
  }

  private void boxSegmented(String title, String detail, int mode, Runnable click) {
    LinearLayout card = col();
    card.setPadding(dp(16), dp(14), dp(16), dp(14));
    card.setBackground(segmentedShape(surface, mode));
    TextView t = text(title, 15, ink);
    t.setTypeface(null, Typeface.BOLD);
    card.addView(t);
    TextView sub = text(detail, 12, muted);
    sub.setPadding(0, dp(6), 0, 0);
    card.addView(sub);
    if (click != null) card.setOnClickListener(v -> click.run());
    content.addView(card, new LinearLayout.LayoutParams(-1, -2));
  }
  private EditText field(LinearLayout form,String hint,String value,boolean number){EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setText(value);if(number)e.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL|InputType.TYPE_NUMBER_FLAG_SIGNED);form.addView(e);return e;}
  private String[] loadAccount(String id){
    try(Ledger ledger=new Ledger(this);Cursor c=ledger.getReadableDatabase().rawQuery("SELECT id,name,account_group,bank,icon,balance FROM asset_accounts WHERE id=?",new String[]{id})){
      if(!c.moveToFirst())return null;String[] item=new String[6];for(int i=0;i<item.length;i++)item[i]=c.getString(i);return item;
    }
  }
  private void showAccountDetail(String id){
    String[] item=loadAccount(id);if(item==null){Toast.makeText(this,"账户不存在",Toast.LENGTH_SHORT).show();returnFromRootSubpage();return;}
    int dir = !hasShownInitialPage ? 0 : (id.equals(detailAccountId) ? 0 : 1);
    if(detailAccountId!=null&&!detailAccountId.equals(id))detailSearch="";
    detailAccountId=id;managementScreen=false;accountChartPage=false;accountManagePage=false;
    prepareSubpage(false);
    LinearLayout toolbar = new LinearLayout(this);
    toolbar.setGravity(Gravity.CENTER_VERTICAL);
    toolbar.addView(iconButton(R.drawable.account_ref_back, "返回", this::leaveAccountDetail), new LinearLayout.LayoutParams(dp(56), dp(56)));
    TextView title = text(item[1], 18, ink);
    title.setTypeface(null, Typeface.BOLD);
    title.setSingleLine(true);
    title.setEllipsize(TextUtils.TruncateAt.END);
    title.setGravity(Gravity.CENTER_VERTICAL);
    toolbar.addView(title, new LinearLayout.LayoutParams(0, dp(56), 1));
    toolbar.addView(iconButton(R.drawable.reference_ic_action_search, "搜索账户明细", () -> searchAccountDetails(id)), new LinearLayout.LayoutParams(dp(48), dp(56)));
    toolbar.addView(iconButton(R.drawable.account_ref_more, "账户选项", () -> accountDetailMenu(id)), new LinearLayout.LayoutParams(dp(48), dp(56)));
    subpageContainer.addView(toolbar);
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    subpageContainer.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    content = col();
    content.setPadding(dp(16), dp(8), dp(16), dp(24));
    scroll.addView(content);

    LinearLayout total = col();
    total.setPadding(dp(18), dp(16), dp(18), dp(16));
    total.setMinimumHeight(dp(128));
    total.setBackground(accountShape(primaryContainer, 24));
    TextView balanceLabel = text("已入账余额", 12, onPrimaryContainer);
    balanceLabel.setAlpha(0.85f);
    total.addView(balanceLabel);
    TextView amount = text(displayMoney(new BigDecimal(item[5])), 26, onPrimaryContainer);
    amount.setTypeface(null, Typeface.BOLD);
    LinearLayout.LayoutParams amountParams = new LinearLayout.LayoutParams(-1, 0, 1);
    amountParams.topMargin = dp(8);
    total.addView(amount, amountParams);
    TextView balanceHelp = text("已关联账单会更新余额", 12, onPrimaryContainer);
    balanceHelp.setAlpha(0.85f);
    total.addView(balanceHelp);
    TextView accountMonth = text("", 12, onPrimaryContainer);
    accountMonth.setAlpha(0.9f);
    accountMonth.setPadding(0, dp(4), 0, 0);
    total.addView(accountMonth);
    total.setOnClickListener(v -> reconcileAccount(id));
    content.addView(total);
    gap(12);

    try (Ledger ledger = new Ledger(this)) {
      BigDecimal reserved = AccountBalances.reserved(ledger.getWritableDatabase(), id);
      if (reserved.signum() > 0) {
        content.addView(accountDetailRow("未入账分期占额 ¥" + money(reserved), "账户总览已计入此占额；核对余额时仍核对已入账余额。", 3, null));
        gap(12);
      }
    }

    boolean creditAccount = "信用账户".equals(item[2]) || "信用卡".equals(item[2]);
    java.util.ArrayList<String> attrLines = new java.util.ArrayList<>();
    try (Ledger ledger = new Ledger(this)) {
      JSONObject profile = AccountProfiles.read(ledger.getWritableDatabase(), id);
      if (profile.has("account_type")) creditAccount = "credit".equals(profile.optString("account_type"));
      else if (AccountCreditSettings.read(ledger.getWritableDatabase(), id).length() > 0) creditAccount = true;
      String expiry = AccountExpiry.descriptions(ledger.getWritableDatabase()).get(id);
      if (expiry != null) attrLines.add(expiry);
      String currency = profile.optString("currency", "");
      attrLines.add(currency.equals("CNY") ? "币种  人民币（CNY）" : "币种  未设置");
      String cardNum = profile.optString("card_number", "");
      if (!cardNum.isEmpty()) attrLines.add("卡号  " + cardNum);
      if (!profile.optBoolean("include_in_net", true)) attrLines.add("状态  不计入净资产");
      if (profile.optBoolean("hidden", false)) attrLines.add("状态  已隐藏账户");
      String remark = profile.optString("remark", "");
      if (!remark.isEmpty()) attrLines.add("备注  " + remark);
    } catch (Exception e) {
      Toast.makeText(this, "账户资料读取失败", Toast.LENGTH_SHORT).show();
    }

    LinearLayout info = col();
    info.setPadding(dp(16), dp(12), dp(16), dp(12));
    info.setBackground(segmentedShape(surface, attrLines.isEmpty() ? 3 : 0));
    TextView group = text("分组  " + item[2], 14, ink);
    group.setTypeface(null, Typeface.BOLD);
    info.addView(group);
    if (!item[3].isEmpty()) {
      TextView bank = text("银行或机构  " + item[3], 12, muted);
      bank.setPadding(0, dp(4), 0, 0);
      info.addView(bank);
    }
    content.addView(info);
    if (!attrLines.isEmpty()) {
      gap(2);
      LinearLayout attrCard = col();
      attrCard.setPadding(dp(16), dp(12), dp(16), dp(12));
      attrCard.setBackground(segmentedShape(surface, 2));
      for (int i = 0; i < attrLines.size(); i++) {
        TextView tv = text(attrLines.get(i), 12, muted);
        if (i > 0) tv.setPadding(0, dp(4), 0, 0);
        attrCard.addView(tv);
      }
      content.addView(attrCard);
    }
    gap(12);

    if (creditAccount) {
      try (Ledger ledger = new Ledger(this)) {
        JSONObject data = AccountCreditSettings.read(ledger.getWritableDatabase(), id);
        StringBuilder detail = new StringBuilder();
        if (!data.optString("credit_limit", "").isEmpty()) detail.append("额度 ¥").append(data.optString("credit_limit"));
        if (data.optInt("billing_day", 0) > 0) detail.append(detail.length() > 0 ? " · " : "").append("账单日 ").append(data.optInt("billing_day")).append(" 日");
        if (data.optInt("repay_value", 0) > 0) detail.append(detail.length() > 0 ? " · " : "").append("offset".equals(data.optString("repay_mode")) ? "账单日后 " + data.optInt("repay_value") + " 天还款" : "还款日 " + data.optInt("repay_value") + " 日");
        if (!data.optString("expiry_month", "").isEmpty()) detail.append(detail.length() > 0 ? " · " : "").append("到期 ").append(data.optString("expiry_month"));
        if (detail.length() > 0) {
          TextView creditInfo = text(detail.toString(), 12, muted);
          creditInfo.setPadding(dp(4), 0, dp(4), dp(4));
          content.addView(creditInfo);
        }
      } catch (Exception e) {
        Toast.makeText(this, "信用账户资料读取失败", Toast.LENGTH_SHORT).show();
      }
      TextView creditNote = text("账内应还需先核对信用期初和账期规则；未核对的金额不代替银行账单。", 12, muted);
      creditNote.setPadding(dp(4), 0, dp(4), dp(8));
      content.addView(creditNote);
      String openingSummary;
      try (Ledger ledger = new Ledger(this)) {
        openingSummary = CreditOpening.summary(ledger.getWritableDatabase(), id);
      } catch (Exception e) {
        openingSummary = "期初记录读取失败";
      }
      content.addView(accountDetailRow("信用期初构成", openingSummary, 0, () -> CreditOpening.configure(this, id, () -> showAccountDetail(id))));
      gap(2);
      String policySummary;
      try (Ledger ledger = new Ledger(this)) {
        policySummary = CreditPolicy.summary(ledger.getWritableDatabase(), id);
      } catch (Exception e) {
        policySummary = "规则读取失败";
      }
      content.addView(accountDetailRow("信用账期规则", policySummary, 1, () -> CreditPolicy.configure(this, id, () -> showAccountDetail(id))));
      gap(2);
      content.addView(accountDetailRow("信用账期与还款", "查看账内出账、应还分配与溢缴款", 2, () -> startActivity(new android.content.Intent(this, CreditStatementsActivity.class).putExtra("account_id", id))));
      gap(12);
    }

    TextView detailTitle = text("账户明细", 15, accent);
    detailTitle.setTypeface(null, Typeface.BOLD);
    detailTitle.setPadding(dp(4), dp(8), dp(4), dp(8));
    content.addView(detailTitle);

    BigDecimal monthIncome = BigDecimal.ZERO, monthExpense = BigDecimal.ZERO;
    boolean hasRefund = false;
    Calendar monthStart = Calendar.getInstance();
    monthStart.set(Calendar.DAY_OF_MONTH, 1);
    monthStart.set(Calendar.HOUR_OF_DAY, 0);
    monthStart.set(Calendar.MINUTE, 0);
    monthStart.set(Calendar.SECOND, 0);
    monthStart.set(Calendar.MILLISECOND, 0);
    Calendar monthEnd = (Calendar) monthStart.clone();
    monthEnd.add(Calendar.MONTH, 1);

    java.util.ArrayList<JSONObject> matchingBills = new java.util.ArrayList<>();
    java.util.ArrayList<String[]> billTexts = new java.util.ArrayList<>();
    java.util.ArrayList<Boolean> billPositives = new java.util.ArrayList<>();
    try (Ledger ledger = new Ledger(this); Cursor c = ledger.getReadableDatabase().rawQuery("SELECT raw FROM bills ORDER BY transaction_time DESC,id", null)) {
      Map<String, CategoryStore.Category> categoryMap = CategoryStore.byId(ledger.getReadableDatabase());
      while (c.moveToNext()) try {
        JSONObject bill = new JSONObject(c.getString(0));
        boolean transfer = "transfer".equals(bill.optString("transactionType"));
        boolean from = transfer && id.equals(bill.optString("fromAccountId", "")), to = transfer && id.equals(bill.optString("toAccountId", ""));
        if (transfer ? !from && !to : !id.equals(bill.optString("accountId", ""))) continue;
        if (!bill.optString("refundOf", "").isEmpty()) hasRefund = true;
        long billTime = bill.optLong("transactionTime");
        if (billTime >= monthStart.getTimeInMillis() && billTime < monthEnd.getTimeInMillis()) {
          monthIncome = monthIncome.add(BillAccounting.income(bill));
          monthExpense = monthExpense.add(BillAccounting.expense(bill));
        }
        if (!detailSearch.isEmpty() && !bill.toString().toLowerCase(Locale.ROOT).contains(detailSearch.toLowerCase(Locale.ROOT)) && !TransferDetails.matchesAccountNames(this, bill, detailSearch)) continue;
        String who = transfer ? ("credit_repayment".equals(bill.optString("transferKind")) ? (from ? "信用还款 · 转出" : "信用还款 · 转入") : (from ? "账户互转 · 转出" : "账户互转 · 转入")) : bill.optString("merchant_name", "");
        if (who.isEmpty()) who = CategoryStore.displayName(categoryMap, bill.optString("category", "other"));
        String direction = bill.optString("transactionType");
        String time = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new java.util.Date(bill.optLong("transactionTime")));
        boolean positive = transfer ? !from : "income".equals(direction);
        String labelTitle = (BillAccounting.refund(bill) ? "退款 · " : "") + who;
        String amountStr = (positive ? "+" : "−") + "¥" + bill.optString("amount");
        matchingBills.add(bill);
        billTexts.add(new String[]{labelTitle, time, amountStr});
        billPositives.add(positive);
      } catch (Exception ignored) {}
    }
    accountMonth.setText("本月收入 ¥" + money(monthIncome) + "  支出 ¥" + money(monthExpense) + "（仅已关联账单）" + (hasRefund ? "\n" + BillAccounting.POLICY_NOTE : ""));
    if (matchingBills.isEmpty()) {
      content.addView(emptyLottieView(
          detailSearch.isEmpty() ? "暂无明确关联的账单" : "没有符合条件的账单",
          detailSearch.isEmpty() ? "历史账单不会自动分配到账户" : "可以清除搜索后查看全部明细",
          160, null, null));
    } else {
      for (int idx = 0; idx < matchingBills.size(); idx++) {
        final JSONObject bill = matchingBills.get(idx);
        final String[] bt = billTexts.get(idx);
        final int amtColor = billPositives.get(idx) ? amountGreen : amountRed;
        int mode = matchingBills.size() == 1 ? 3 : (idx == 0 ? 0 : (idx == matchingBills.size() - 1 ? 2 : 1));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(60));
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setBackground(segmentedShape(surface, mode));
        LinearLayout left = col();
        TextView t = text(bt[0], 14, ink);
        t.setTypeface(null, Typeface.BOLD);
        left.addView(t);
        TextView sub = text(bt[1], 12, muted);
        sub.setPadding(0, dp(4), 0, 0);
        left.addView(sub);
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        TextView amt = text(bt[2], 14, amtColor);
        amt.setTypeface(null, Typeface.BOLD);
        row.addView(amt);
        row.setOnClickListener(v ->
            BillDetailSheet.show(this, bill, () -> confirmAccountTransferDeletion(bill, id), () -> showAccountDetail(id)));
        content.addView(row);
        if (idx < matchingBills.size() - 1) gap(2);
      }
    }
    hasShownInitialPage = true;
    UiTransitions.playSlideTransition(subpageContainer, dir);
  }
  private void searchAccountDetails(String id){EditText query=new EditText(this);query.setSingleLine(true);query.setHint("商户、账户或备注");query.setText(detailSearch);new MaterialAlertDialogBuilder(this).setTitle("搜索账户明细").setView(query).setNegativeButton("取消",null).setNeutralButton("清除",(d,w)->{detailSearch="";showAccountDetail(id);}).setPositiveButton("搜索",(d,w)->{detailSearch=query.getText().toString().trim();showAccountDetail(id);}).show();}
  private void confirmAccountTransferDeletion(JSONObject bill,String accountId){new MaterialAlertDialogBuilder(this).setTitle("移入账单回收站？").setMessage("移入后可在账单回收站恢复。"+AccountPosting.removalMessage(bill)).setNegativeButton("取消",null).setPositiveButton("移入",(d,w)->{try{if(!BillRecycleBin.moveToTrash(this,bill.optString("billId"),bill)){Toast.makeText(this,"转账不存在或有关联记录，请先核对",Toast.LENGTH_LONG).show();return;}showAccountDetail(accountId);}catch(Exception e){Toast.makeText(this,"操作失败："+e.getMessage(),Toast.LENGTH_LONG).show();}}).show();}
  private View accountDetailRow(String title, String sub, Runnable click) {
    return accountDetailRow(title, sub, 3, click);
  }
  private View accountDetailRow(String title, String sub, int mode, Runnable click) {
    LinearLayout card = col();
    card.setPadding(dp(16), dp(12), dp(16), dp(12));
    card.setBackground(segmentedShape(surface, mode));
    TextView t = text(title, 14, ink);
    t.setTypeface(null, Typeface.BOLD);
    card.addView(t);
    TextView detail = text(sub, 12, muted);
    detail.setPadding(0, dp(4), 0, 0);
    card.addView(detail);
    if (click != null) card.setOnClickListener(v -> click.run());
    return card;
  }
  private void accountDetailMenu(String id){String[] item=loadAccount(id);if(item==null){returnFromRootSubpage();return;}new MaterialAlertDialogBuilder(this).setTitle(item[1]).setItems(new String[]{"编辑账户","核对余额","核对记录","余额提醒","到期提醒","账户排序","移入回收站"},(d,index)->{if(index==0)openAccountDialog(item);else if(index==1)reconcileAccount(id);else if(index==2)AccountReconciliations.show(this,id);else if(index==3)AccountBalanceAlert.configure(this,id,()->showAccountDetail(id));else if(index==4)AccountExpiry.configure(this,id,()->showAccountDetail(id));else if(index==5)accountActions(item);else new MaterialAlertDialogBuilder(this).setTitle("移入账户回收站？").setMessage("账户仍有关联账单时不能移入回收站。").setNegativeButton("取消",null).setPositiveButton("移入",(confirm,w)->{try{AccountRecycleBin.moveToTrash(this,id);leaveAccountDetail();}catch(Exception e){Toast.makeText(this,"操作失败："+e.getMessage(),Toast.LENGTH_LONG).show();}}).show();}).setNegativeButton("取消",null).show();}
  private void reconcileAccount(String id){
    String[] item=loadAccount(id);if(item==null){returnFromRootSubpage();return;}EditText target=new EditText(this);target.setSingleLine(true);target.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL|InputType.TYPE_NUMBER_FLAG_SIGNED);target.setText(item[5]);target.selectAll();LinearLayout form=col();form.setPadding(dp(20),0,dp(20),0);form.addView(text("当前记录余额：¥"+money(new BigDecimal(item[5])),14,muted));form.addView(target);form.addView(text("仅已关联的账单会更新余额；历史未关联账单不会自动计入。",12,muted));androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(this).setTitle("核对余额").setView(form).setNegativeButton("取消",null).setPositiveButton("下一步",null).create();
    dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{try{BigDecimal before=new BigDecimal(item[5]),after=new BigDecimal(target.getText().toString().trim());if(after.scale()>2)throw new IllegalArgumentException("余额最多两位小数");BigDecimal difference=after.subtract(before);new MaterialAlertDialogBuilder(this).setTitle("确认更新余额？").setMessage("当前 ¥"+money(before)+"\n核对后 ¥"+money(after)+"\n差额 ¥"+money(difference)).setNegativeButton("取消",null).setPositiveButton("确认",(confirm,which)->{try{AccountReconciliations.reconcile(this,id,item[5],after);dialog.dismiss();showAccountDetail(id);}catch(Exception e){Toast.makeText(this,"更新失败："+e.getMessage(),Toast.LENGTH_LONG).show();}}).show();}catch(Exception e){Toast.makeText(this,"请输入有效余额",Toast.LENGTH_SHORT).show();}}));dialog.show();
  }
  private void accountActions(String[] item){
    new MaterialAlertDialogBuilder(this).setTitle(item[1]).setItems(new String[]{"编辑账户", "上移", "下移"},(d,which)->{if(which==0)openAccountDialog(item);else moveAccount(item[0],which==1?-1:1);}).show();
  }
  private void moveAccount(String id,int delta){
    try(Ledger ledger=new Ledger(this)){
      SQLiteDatabase db=ledger.getWritableDatabase();db.beginTransaction();try{
        java.util.ArrayList<String> ids=new java.util.ArrayList<>();try(Cursor c=db.rawQuery("SELECT id FROM asset_accounts ORDER BY sort_order,rowid",null)){while(c.moveToNext())ids.add(c.getString(0));}
        int from=ids.indexOf(id),to=from+delta;if(from>=0&&to>=0&&to<ids.size())java.util.Collections.swap(ids,from,to);
        for(int i=0;i<ids.size();i++){ContentValues values=new ContentValues();values.put("sort_order",i);db.update("asset_accounts",values,"id=?",new String[]{ids.get(i)});}db.setTransactionSuccessful();
      }finally{db.endTransaction();}
    }if(detailAccountId!=null)showAccountDetail(detailAccountId);else if(accountManagePage)accountManage();else show();
  }
  private void moveAccountTo(String source,String target,boolean after){
    if(source.equals(target))return;try(Ledger ledger=new Ledger(this)){SQLiteDatabase db=ledger.getWritableDatabase();db.beginTransaction();try{java.util.ArrayList<String> ids=new java.util.ArrayList<>();try(Cursor c=db.rawQuery("SELECT id FROM asset_accounts ORDER BY sort_order,rowid",null)){while(c.moveToNext())ids.add(c.getString(0));}if(!ids.remove(source))throw new IllegalStateException("源账户不存在");int position=ids.indexOf(target);if(position<0)throw new IllegalStateException("目标账户不存在");ids.add(position+(after?1:0),source);for(int i=0;i<ids.size();i++){ContentValues value=new ContentValues();value.put("sort_order",i);if(db.update("asset_accounts",value,"id=?",new String[]{ids.get(i)})!=1)throw new IllegalStateException("账户列表已变化");}db.setTransactionSuccessful();}finally{db.endTransaction();}accountManage();}catch(Exception e){Toast.makeText(this,"排序失败："+e.getMessage(),Toast.LENGTH_LONG).show();}
  }
  private void showAccountChart() {
    int dir = !hasShownInitialPage ? 0 : (accountChartPage ? 0 : 1);
    accountChartPage = true;
    detailAccountId = null;
    managementScreen = false;
    accountManagePage = false;
    prepareSubpage(false);
    LinearLayout toolbar = new LinearLayout(this);
    toolbar.setGravity(Gravity.CENTER_VERTICAL);
    toolbar.addView(iconButton(R.drawable.account_ref_back, "返回账户", this::returnFromRootSubpage), new LinearLayout.LayoutParams(dp(56), dp(56)));
    TextView title = text("资产报表", 18, ink);
    title.setTypeface(null, Typeface.BOLD);
    title.setGravity(Gravity.CENTER_VERTICAL);
    toolbar.addView(title, new LinearLayout.LayoutParams(0, dp(56), 1));
    subpageContainer.addView(toolbar);
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    subpageContainer.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    content = col();
    content.setPadding(dp(16), dp(8), dp(16), dp(24));
    scroll.addView(content);
    content.addView(accountComposition(false));
    gap(12);
    content.addView(accountComposition(true));
    gap(12);
    LinearLayout history = col();
    history.setPadding(dp(16), dp(16), dp(16), dp(16));
    history.setBackground(segmentedShape(surface, 3));
    TextView historyTitle = text("资产趋势与分布", 15, ink);
    historyTitle.setTypeface(null, Typeface.BOLD);
    history.addView(historyTitle);
    TextView note = text("点击查看完整资产趋势图与分组分布分析 ›", 13, accent);
    note.setPadding(0, dp(8), 0, 0);
    history.addView(note);
    history.setOnClickListener(v -> AccountChartActivity.start(this));
    content.addView(history);
    hasShownInitialPage = true;
    UiTransitions.playSlideTransition(subpageContainer, dir);
  }

  private View accountComposition(boolean liabilities) {
    boolean byGroup = liabilities ? liabilitiesByGroup : assetsByGroup;
    boolean percentage = liabilities ? liabilitiesPercent : assetsPercent;
    Statistics stats = new Statistics(1);
    java.util.LinkedHashMap<String, String> labels = new java.util.LinkedHashMap<>();
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountOverviewController.initTables(db);
      AccountProfiles.ensure(db);
      java.util.HashSet<String> excludedNet = new java.util.HashSet<>();
      try (Cursor pc = db.rawQuery("SELECT account_id FROM account_profiles WHERE include_in_net=0", null)) {
        while (pc.moveToNext()) excludedNet.add(pc.getString(0));
      }
      Map<String, BigDecimal> reservedMap = AccountBalances.reservedByAccount(db);
      try (Cursor c = db.rawQuery("SELECT id,name,account_group,balance FROM asset_accounts ORDER BY sort_order,rowid", null)) {
        while (c.moveToNext()) try {
          if (excludedNet.contains(c.getString(0))) continue;
          BigDecimal base = MoneyValues.parse(c.getString(3), true);
          BigDecimal reserved = reservedMap.get(c.getString(0));
          BigDecimal amount = reserved == null ? base : base.subtract(reserved);
          if (liabilities ? amount.signum() >= 0 : amount.signum() <= 0) continue;
          String key = byGroup ? c.getString(2) : c.getString(0);
          String label = byGroup ? c.getString(2) : c.getString(1);
          stats.add(1, key, amount.abs());
          labels.put(key, label);
        } catch (NumberFormatException ignored) {}
      }
    }
    int chartColor = liabilities ? amountRed : amountGreen;
    LinearLayout card = col();
    card.setPadding(dp(16), dp(16), dp(16), dp(16));
    card.setBackground(segmentedShape(surface, 3));
    TextView heading = text(liabilities ? "负债构成" : "资产构成", 16, ink);
    heading.setTypeface(null, Typeface.BOLD);
    card.addView(heading);
    FrameLayout plot = new FrameLayout(this);
    ReportChart ring = new ReportChart(this, stats, chartColor, ink, liabilities ? "总负债" : "总资产");
    plot.addView(ring, new FrameLayout.LayoutParams(-1, -1));
    TextView toggle = text(percentage ? "百分比 ⇄" : "金额 ⇄", 12, ink);
    toggle.setGravity(Gravity.CENTER);
    toggle.setBackground(accountShape(surfaceHigh, 16));
    toggle.setPadding(dp(12), 0, dp(12), 0);
    toggle.setOnClickListener(v -> {
      if (liabilities) liabilitiesPercent = !liabilitiesPercent;
      else assetsPercent = !assetsPercent;
      showAccountChart();
    });
    plot.addView(toggle, new FrameLayout.LayoutParams(-2, dp(32), Gravity.CENTER));
    card.addView(plot, new LinearLayout.LayoutParams(-1, dp(230)));
    TextView total = text((liabilities ? "总负债  ¥" : "总资产  ¥") + money(stats.total), 13, ink);
    total.setTypeface(null, Typeface.BOLD);
    total.setGravity(Gravity.CENTER);
    total.setPadding(0, dp(8), 0, dp(8));
    card.addView(total);
    LinearLayout options = new LinearLayout(this);
    options.setGravity(Gravity.CENTER);
    String[] names = {"账户", "类型"};
    for (int i = 0; i < names.length; i++) {
      final boolean selectGroup = i == 1;
      boolean active = selectGroup == byGroup;
      TextView option = text(names[i], 13, active ? onPrimaryContainer : muted);
      if (active) option.setTypeface(null, Typeface.BOLD);
      option.setGravity(Gravity.CENTER);
      option.setBackground(accountShape(active ? primaryContainer : surfaceContainer, 16));
      option.setPadding(dp(18), 0, dp(18), 0);
      option.setOnClickListener(v -> {
        if (liabilities) liabilitiesByGroup = selectGroup;
        else assetsByGroup = selectGroup;
        showAccountChart();
      });
      LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(-2, dp(32));
      if (i > 0) chipLp.leftMargin = dp(8);
      options.addView(option, chipLp);
    }
    LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(-1, -2);
    op.setMargins(0, dp(4), 0, dp(12));
    card.addView(options, op);
    java.util.List<java.util.Map.Entry<String, BigDecimal>> entries = stats.sorted();
    if (entries.isEmpty()) {
      card.addView(emptyLottieView(liabilities ? "暂无负债账户" : "暂无资产账户", null, 120, null, null));
    } else {
      for (int i = 0; i < entries.size(); i++) {
        java.util.Map.Entry<String, BigDecimal> entry = entries.get(i);
        final String key = entry.getKey();
        String name = labels.get(key);
        String value = percentage && stats.total.signum() > 0
            ? entry.getValue().multiply(new BigDecimal("100")).divide(stats.total, 1, RoundingMode.HALF_UP).toPlainString() + "%"
            : "¥" + money(entry.getValue());
        int mode = entries.size() == 1 ? 3 : (i == 0 ? 0 : (i == entries.size() - 1 ? 2 : 1));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(10), dp(14), dp(10));
        row.setBackground(segmentedShape(surfaceContainer, mode));
        TextView left = text(name, 13, ink);
        row.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        TextView right = text(value, 13, chartColor);
        right.setTypeface(null, Typeface.BOLD);
        row.addView(right);
        if (!byGroup) row.setOnClickListener(v -> showAccountDetail(key));
        card.addView(row);
        if (i < entries.size() - 1) {
          View sep = new View(this);
          card.addView(sep, new LinearLayout.LayoutParams(1, dp(2)));
        }
      }
    }
    return card;
  }
  private void budgetDialog(){LinearLayout form=col();form.setPadding(dp(22),0,dp(22),0);EditText value=field(form,"本月预算金额", "",true);androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(this).setTitle("设置本月预算").setView(form).setNegativeButton("取消",null).setPositiveButton("保存",null).create();dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{try{BigDecimal amount=new BigDecimal(value.getText().toString().trim());if(amount.signum()<0||amount.scale()>2)throw new IllegalArgumentException("请输入非负金额，最多两位小数");String month=new SimpleDateFormat("yyyy-MM",Locale.CHINA).format(Calendar.getInstance().getTime());try(Ledger ledger=new Ledger(this)){SQLiteDatabase db=ledger.getWritableDatabase();AccountOverviewController.initTables(db);ContentValues cv=new ContentValues();cv.put("month",month);cv.put("amount",amount.toPlainString());db.insertWithOnConflict("monthly_budgets",null,cv,SQLiteDatabase.CONFLICT_REPLACE);}dialog.dismiss();showManagement();}catch(Exception ex){Toast.makeText(this,"保存失败："+ex.getMessage(),Toast.LENGTH_LONG).show();}}));dialog.show();}
  private void budgetTransferDialog(){
    Calendar current=Calendar.getInstance(),target=(Calendar)current.clone();target.add(Calendar.MONTH,1);
    LinearLayout form=col();form.setPadding(dp(22),0,dp(22),0);
    form.addView(text("从本月预算转出",14,muted));
    android.widget.NumberPicker year=new android.widget.NumberPicker(this),month=new android.widget.NumberPicker(this);year.setMinValue(1900);year.setMaxValue(2100);year.setWrapSelectorWheel(false);year.setValue(target.get(Calendar.YEAR));month.setMinValue(1);month.setMaxValue(12);month.setWrapSelectorWheel(false);month.setValue(target.get(Calendar.MONTH)+1);
    LinearLayout pickers=new LinearLayout(this);pickers.setGravity(Gravity.CENTER);pickers.addView(year,new LinearLayout.LayoutParams(dp(100),dp(120)));pickers.addView(text("年",14,ink));pickers.addView(month,new LinearLayout.LayoutParams(dp(80),dp(120)));pickers.addView(text("月",14,ink));form.addView(pickers);
    EditText amount=field(form,"转移金额", "",true);
    androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(this).setTitle("转移到其他月份").setView(form).setNegativeButton("取消",null).setPositiveButton("转移",null).create();
    dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{
      try{
        year.clearFocus();month.clearFocus();BigDecimal transfer=new BigDecimal(amount.getText().toString().trim());if(transfer.signum()<=0||transfer.scale()>2)throw new IllegalArgumentException("金额须大于零，最多两位小数");
        String from=new SimpleDateFormat("yyyy-MM",Locale.CHINA).format(current.getTime());String to=String.format(Locale.ROOT,"%04d-%02d",year.getValue(),month.getValue());if(from.equals(to))throw new IllegalArgumentException("请选择其他月份");
        try(Ledger ledger=new Ledger(this)){
          SQLiteDatabase db=ledger.getWritableDatabase();db.beginTransaction();try{
            BigDecimal source=null,destination=BigDecimal.ZERO;try(Cursor c=db.rawQuery("SELECT amount FROM monthly_budgets WHERE month=?",new String[]{from})){if(c.moveToFirst())source=new BigDecimal(c.getString(0));}if(source==null)throw new IllegalArgumentException("请先设置本月预算");if(source.compareTo(transfer)<0)throw new IllegalArgumentException("转移金额超过本月预算");
            try(Cursor c=db.rawQuery("SELECT amount FROM monthly_budgets WHERE month=?",new String[]{to})){if(c.moveToFirst())destination=new BigDecimal(c.getString(0));}
            ContentValues src=new ContentValues();src.put("amount",source.subtract(transfer).toPlainString());if(db.update("monthly_budgets",src,"month=?",new String[]{from})!=1)throw new IllegalStateException("本月预算不存在");
            ContentValues dest=new ContentValues();dest.put("month",to);dest.put("amount",destination.add(transfer).toPlainString());db.insertWithOnConflict("monthly_budgets",null,dest,SQLiteDatabase.CONFLICT_REPLACE);db.setTransactionSuccessful();
          }finally{db.endTransaction();}
        }
        dialog.dismiss();Toast.makeText(this,"预算已转移",Toast.LENGTH_SHORT).show();showManagement();
      }catch(Exception ex){Toast.makeText(this,"转移失败："+ex.getMessage(),Toast.LENGTH_LONG).show();}
    }));dialog.show();
  }

}


