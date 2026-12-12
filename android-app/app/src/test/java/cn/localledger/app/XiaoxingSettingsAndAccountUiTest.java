package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

/**
 * Robolectric UI pixel-alignment tests verifying SettingsActivity, BackupExportActivity,
 * AutoCaptureAdvanced, EditBillDialog, AccountCreateActivity, AccountSortActivity, and
 * AccountChartActivity match 小星记账 4.0.8 visual specifications in light and dark modes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class XiaoxingSettingsAndAccountUiTest {

  private static final int BASELINE_M3_PURPLE = 0xFF6750A4;

  private static final int DAY_BACKGROUND = 0xFFF8F9FF;
  private static final int NIGHT_BACKGROUND = 0xFF101418;
  private static final int DAY_SURFACE_LOW = 0xFFF2F3F9;
  private static final int NIGHT_SURFACE_LOW = 0xFF191C20;
  private static final int DAY_SURFACE_HIGH = 0xFFE6E8EE;
  private static final int NIGHT_SURFACE_HIGH = 0xFF272A2F;
  private static final int DAY_SURFACE_HIGHEST = 0xFFE1E2E8;
  private static final int NIGHT_SURFACE_HIGHEST = 0xFF32353A;
  private static final int DAY_PRIMARY = 0xFF35618E;
  private static final int NIGHT_PRIMARY = 0xFFA0CAFD;
  private static final int DAY_PRIMARY_CONTAINER = 0xFFD1E4FF;
  private static final int NIGHT_PRIMARY_CONTAINER = 0xFF184974;
  private static final int DAY_ON_PRIMARY_CONTAINER = 0xFF184974;
  private static final int NIGHT_ON_PRIMARY_CONTAINER = 0xFFD1E4FF;
  private static final int DAY_INK = 0xFF191C20;
  private static final int NIGHT_INK = 0xFFE1E2E8;
  private static final int DAY_MUTED = 0xFF42474E;
  private static final int NIGHT_MUTED = 0xFFC3C7CF;
  private static final int DAY_GREEN = 0xFF0D7A5F;
  private static final int NIGHT_GREEN = 0xFF5DD4B1;
  private static final int DAY_RED = 0xFFBA1A1A;
  private static final int NIGHT_RED = 0xFFFFB4AB;

  private Context appContext;

  @Before
  public void setUp() {
    appContext = RuntimeEnvironment.getApplication();
    resetState();
  }

  @After
  public void tearDown() {
    resetState();
  }

  private void resetState() {
    appContext.deleteDatabase("ledger.db");
    appContext.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("book_prefs", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("currency_settings", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("auto_custom_pkgs", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("auto_default_types", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("account_group_order", Context.MODE_PRIVATE).edit().clear().commit();
  }

  private void setThemeMode(boolean night) {
    appContext
        .getSharedPreferences("appearance", Context.MODE_PRIVATE)
        .edit()
        .putInt("theme", night ? 2 : 1)
        .commit();
  }

  private static int dp(Activity activity, float value) {
    return Math.round(value * activity.getResources().getDisplayMetrics().density);
  }

  private static float textSizeSp(TextView tv) {
    return tv.getTextSize() / tv.getResources().getDisplayMetrics().scaledDensity;
  }

  private static <T extends View> List<T> findAll(View root, Class<T> type) {
    List<T> out = new ArrayList<>();
    collectViews(root, type, out);
    return out;
  }

  private static <T extends View> void collectViews(View v, Class<T> type, List<T> out) {
    if (type.isInstance(v)) out.add(type.cast(v));
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        collectViews(g.getChildAt(i), type, out);
      }
    }
  }

  private static TextView findTextView(View root, String exactText) {
    for (TextView tv : findAll(root, TextView.class)) {
      if (exactText.contentEquals(tv.getText())) return tv;
    }
    return null;
  }

  private static GradientDrawable unwrapGradientDrawable(View view) {
    Drawable bg = view.getBackground();
    if (bg instanceof GradientDrawable) {
      return (GradientDrawable) bg;
    }
    if (bg instanceof RippleDrawable) {
      Drawable content = ((RippleDrawable) bg).getDrawable(0);
      if (content instanceof GradientDrawable) {
        return (GradientDrawable) content;
      }
    }
    fail("Expected GradientDrawable or RippleDrawable wrapping GradientDrawable, got: " + bg);
    return null;
  }

  private static void assertFillColor(View view, int expectedColor) {
    GradientDrawable gd = unwrapGradientDrawable(view);
    assertNotNull("Expected solid fill ColorStateList on GradientDrawable", gd.getColor());
    assertEquals(expectedColor, gd.getColor().getDefaultColor());
  }

  private static void assertCornersDp(
      View view, float density, float tl, float tr, float br, float bl) {
    GradientDrawable gd = unwrapGradientDrawable(view);
    float[] radii = gd.getCornerRadii();
    assertNotNull("Expected per-corner radii on segmented shape", radii);
    assertEquals(8, radii.length);
    assertEquals(tl * density, radii[0], 0.5f);
    assertEquals(tl * density, radii[1], 0.5f);
    assertEquals(tr * density, radii[2], 0.5f);
    assertEquals(tr * density, radii[3], 0.5f);
    assertEquals(br * density, radii[4], 0.5f);
    assertEquals(br * density, radii[5], 0.5f);
    assertEquals(bl * density, radii[6], 0.5f);
    assertEquals(bl * density, radii[7], 0.5f);
  }

  private static void assertUniformCornerDp(View view, float density, float expectedDp) {
    GradientDrawable gd = unwrapGradientDrawable(view);
    assertEquals(expectedDp * density, gd.getCornerRadius(), 0.5f);
  }

  private static void assertSegmentedGroup(List<View> rows, float density, int expectedSurface) {
    assertFalse("Segmented group must not be empty", rows.isEmpty());
    int n = rows.size();
    for (int i = 0; i < n; i++) {
      View row = rows.get(i);
      assertFillColor(row, expectedSurface);
      if (n == 1) {
        assertCornersDp(row, density, 16f, 16f, 16f, 16f);
      } else if (i == 0) {
        assertCornersDp(row, density, 16f, 16f, 4f, 4f);
      } else if (i == n - 1) {
        assertCornersDp(row, density, 4f, 4f, 16f, 16f);
      } else {
        assertCornersDp(row, density, 4f, 4f, 4f, 4f);
      }
    }
  }

  private static void assertWindowBackground(Activity activity, int expectedBackground) {
    assertEquals(expectedBackground, activity.getWindow().getStatusBarColor());
    assertEquals(expectedBackground, activity.getWindow().getNavigationBarColor());
    ViewGroup content = activity.findViewById(android.R.id.content);
    View root = content.getChildAt(0);
    assertTrue(root.getBackground() instanceof ColorDrawable);
    assertEquals(expectedBackground, ((ColorDrawable) root.getBackground()).getColor());
  }

  private static void assertNoPurpleFallback(View root) {
    for (Button btn : findAll(root, Button.class)) {
      ColorStateList tint = btn.getBackgroundTintList();
      if (tint != null) {
        assertNotEquals(BASELINE_M3_PURPLE, tint.getDefaultColor());
      }
    }
    for (EditText et : findAll(root, EditText.class)) {
      ColorStateList tint = et.getBackgroundTintList();
      if (tint != null) {
        assertNotEquals(BASELINE_M3_PURPLE, tint.getDefaultColor());
      }
    }
  }

  private static LinearLayout findRowContainerByTitle(View root, String title) {
    TextView tv = findTextView(root, title);
    assertNotNull("Missing row title: " + title, tv);
    View cursor = tv;
    while (cursor != null && cursor.getParent() instanceof View) {
      View parent = (View) cursor.getParent();
      if (parent instanceof LinearLayout
          && ((LinearLayout) parent).getOrientation() == LinearLayout.HORIZONTAL
          && (parent.getBackground() instanceof GradientDrawable
              || parent.getBackground() instanceof RippleDrawable)) {
        return (LinearLayout) parent;
      }
      cursor = parent;
    }
    fail("Could not find segmented row container for: " + title);
    return null;
  }

  private static void insertAccount(
      SQLiteDatabase db, String id, String name, String group, String balance, int sortOrder) {
    db.beginTransaction();
    try {
      ContentValues v = new ContentValues();
      v.put("id", id);
      v.put("name", name);
      v.put("account_group", group);
      v.put("bank", "");
      v.put("icon", "@account:card");
      v.put("balance", balance);
      v.put("sort_order", sortOrder);
      db.insertOrThrow("asset_accounts", null, v);
      AccountProfiles.save(db, AccountProfiles.values(id, "normal", "", "CNY"));
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  @Test
  public void settingsHomeUses56dpSegmentedActionRowsAnd16dpPadding() {
    verifySettingsHome(false);
    resetState();
    verifySettingsHome(true);
  }

  private void verifySettingsHome(boolean night) {
    setThemeMode(night);
    SettingsActivity activity = Robolectric.buildActivity(SettingsActivity.class).setup().get();
    try {
      float density = activity.getResources().getDisplayMetrics().density;
      int expectedBg = night ? NIGHT_BACKGROUND : DAY_BACKGROUND;
      int expectedSurface = night ? NIGHT_SURFACE_LOW : DAY_SURFACE_LOW;
      int expectedInk = night ? NIGHT_INK : DAY_INK;
      int expectedMuted = night ? NIGHT_MUTED : DAY_MUTED;

      assertWindowBackground(activity, expectedBg);

      View root = activity.findViewById(android.R.id.content);
      assertNoPurpleFallback(root);

      LinearLayout firstRow = findRowContainerByTitle(root, "账本");
      LinearLayout body = (LinearLayout) firstRow.getParent();
      assertEquals(dp(activity, 16), body.getPaddingLeft());
      assertEquals(dp(activity, 8), body.getPaddingTop());
      assertEquals(dp(activity, 16), body.getPaddingRight());
      assertEquals(dp(activity, 24), body.getPaddingBottom());

      List<String> expectedTitles =
          Arrays.asList(
              "账本",
              "主题与显示",
              "首页定制",
              "底栏与明细样式",
              "记账选项",
              "报表",
              "通知",
              "应用锁",
              "扩展功能",
              "桌面小组件数据配置",
              "关于");

      List<View> rows = new ArrayList<>();
      for (String title : expectedTitles) {
        LinearLayout row = findRowContainerByTitle(root, title);
        assertSame(body, row.getParent());
        assertEquals(
            "Row minimum height must be 56dp for " + title,
            dp(activity, 56),
            row.getMinimumHeight());
        TextView titleView = findTextView(row, title);
        assertNotNull(titleView);
        assertEquals(expectedInk, titleView.getCurrentTextColor());
        assertEquals(15f, textSizeSp(titleView), 0.01f);
        rows.add(row);
      }

      TextView detailView = findTextView(firstRow, "多账本、币种、标签、成员与分类");
      assertNotNull(detailView);
      assertEquals(expectedMuted, detailView.getCurrentTextColor());
      assertEquals(12f, textSizeSp(detailView), 0.01f);

      assertSegmentedGroup(rows, density, expectedSurface);
    } finally {
      activity.finish();
    }
  }

  @Test
  public void backupExportAndAutoCaptureUse20dpPrimaryContainerPillTabs() {
    verifyBackupExportAndAutoCapture(false);
    resetState();
    verifyBackupExportAndAutoCapture(true);
  }

  private void verifyBackupExportAndAutoCapture(boolean night) {
    setThemeMode(night);
    int expectedBg = night ? NIGHT_BACKGROUND : DAY_BACKGROUND;
    int expectedSurface = night ? NIGHT_SURFACE_LOW : DAY_SURFACE_LOW;
    int expectedPrimary = night ? NIGHT_PRIMARY : DAY_PRIMARY;
    int expectedPrimaryContainer = night ? NIGHT_PRIMARY_CONTAINER : DAY_PRIMARY_CONTAINER;
    int expectedOnPrimaryContainer = night ? NIGHT_ON_PRIMARY_CONTAINER : DAY_ON_PRIMARY_CONTAINER;
    int expectedMuted = night ? NIGHT_MUTED : DAY_MUTED;

    // 1. BackupExportActivity
    BackupExportActivity backup =
        Robolectric.buildActivity(
                BackupExportActivity.class,
                new Intent(appContext, BackupExportActivity.class)
                    .putExtra(BackupExportActivity.EXTRA_TAB, BackupExportActivity.TAB_BACKUP))
            .setup()
            .get();
    try {
      float density = backup.getResources().getDisplayMetrics().density;
      assertWindowBackground(backup, expectedBg);
      View root = backup.findViewById(android.R.id.content);
      assertNoPurpleFallback(root);

      LinearLayout exportRow = findRowContainerByTitle(root, "导出本地备份");
      LinearLayout body = (LinearLayout) exportRow.getParent();
      assertEquals(dp(backup, 16), body.getPaddingLeft());
      assertEquals(dp(backup, 16), body.getPaddingRight());
      assertEquals(dp(backup, 24), body.getPaddingBottom());
      assertEquals(dp(backup, 56), exportRow.getMinimumHeight());
      assertFillColor(exportRow, expectedSurface);

      TextView tabBackup = findTextView(root, "备份与恢复");
      TextView tabImportExport = findTextView(root, "导入与导出");
      assertNotNull(tabBackup);
      assertNotNull(tabImportExport);

      LinearLayout tabHolder = (LinearLayout) tabBackup.getParent();
      assertFillColor(tabHolder, expectedSurface);
      assertUniformCornerDp(tabHolder, density, 24f);

      assertFillColor(tabBackup, expectedPrimaryContainer);
      assertUniformCornerDp(tabBackup, density, 20f);
      assertEquals(expectedOnPrimaryContainer, tabBackup.getCurrentTextColor());
      assertTrue(tabImportExport.getBackground() instanceof ColorDrawable);
      assertEquals(Color.TRANSPARENT, ((ColorDrawable) tabImportExport.getBackground()).getColor());
      assertEquals(expectedMuted, tabImportExport.getCurrentTextColor());

      tabImportExport.performClick();
      assertFillColor(tabImportExport, expectedPrimaryContainer);
      assertUniformCornerDp(tabImportExport, density, 20f);
      assertEquals(expectedOnPrimaryContainer, tabImportExport.getCurrentTextColor());
      assertTrue(tabBackup.getBackground() instanceof ColorDrawable);
      assertEquals(Color.TRANSPARENT, ((ColorDrawable) tabBackup.getBackground()).getColor());
      assertEquals(expectedMuted, tabBackup.getCurrentTextColor());
    } finally {
      backup.finish();
    }

    // 2. AutoCaptureAdvanced
    AutoCaptureAdvanced auto = Robolectric.buildActivity(AutoCaptureAdvanced.class).setup().get();
    try {
      float density = auto.getResources().getDisplayMetrics().density;
      assertWindowBackground(auto, expectedBg);
      View root = auto.findViewById(android.R.id.content);
      assertNoPurpleFallback(root);

      MaterialButton addBtn = findAll(root, MaterialButton.class).get(0);
      assertEquals("添加自定义包名", addBtn.getText().toString());
      assertEquals(expectedPrimary, addBtn.getBackgroundTintList().getDefaultColor());
      LinearLayout pageBody = (LinearLayout) addBtn.getParent();
      assertEquals(dp(auto, 16), pageBody.getPaddingLeft());
      assertEquals(dp(auto, 16), pageBody.getPaddingRight());
      assertEquals(dp(auto, 24), pageBody.getPaddingBottom());

      TextView tabApps = findTextView(root, "监听应用");
      TextView tabDefaults = findTextView(root, "默认分类");
      TextView tabDrafts = findTextView(root, "识别草稿箱");
      assertNotNull(tabApps);
      assertNotNull(tabDefaults);
      assertNotNull(tabDrafts);

      LinearLayout tabBar = (LinearLayout) tabApps.getParent();
      assertFillColor(tabBar, expectedSurface);
      assertUniformCornerDp(tabBar, density, 24f);

      assertFillColor(tabApps, expectedPrimaryContainer);
      assertUniformCornerDp(tabApps, density, 20f);
      assertEquals(expectedOnPrimaryContainer, tabApps.getCurrentTextColor());
      assertNull(tabDefaults.getBackground());
      assertNull(tabDrafts.getBackground());

      tabDefaults.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      tabApps = findTextView(root, "监听应用");
      tabDefaults = findTextView(root, "默认分类");
      assertFillColor(tabDefaults, expectedPrimaryContainer);
      assertUniformCornerDp(tabDefaults, density, 20f);
      assertEquals(expectedOnPrimaryContainer, tabDefaults.getCurrentTextColor());
      assertNull(tabApps.getBackground());
      assertEquals(expectedMuted, tabApps.getCurrentTextColor());

      tabDrafts = findTextView(root, "识别草稿箱");
      tabDrafts.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      tabDefaults = findTextView(root, "默认分类");
      tabDrafts = findTextView(root, "识别草稿箱");
      assertFillColor(tabDrafts, expectedPrimaryContainer);
      assertUniformCornerDp(tabDrafts, density, 20f);
      assertEquals(expectedOnPrimaryContainer, tabDrafts.getCurrentTextColor());
      assertNull(tabDefaults.getBackground());
    } finally {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      auto.finish();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
  }

  @Test
  public void accountCreateAndSortUse56dpAnd60dpSegmentedRowsWithoutPurpleFallback() {
    verifyAccountCreateAndSort(false);
    resetState();
    verifyAccountCreateAndSort(true);
  }

  private void verifyAccountCreateAndSort(boolean night) {
    setThemeMode(night);
    int expectedBg = night ? NIGHT_BACKGROUND : DAY_BACKGROUND;
    int expectedSurface = night ? NIGHT_SURFACE_LOW : DAY_SURFACE_LOW;
    int expectedPrimary = night ? NIGHT_PRIMARY : DAY_PRIMARY;
    int expectedPrimaryContainer = night ? NIGHT_PRIMARY_CONTAINER : DAY_PRIMARY_CONTAINER;

    // 1. AccountCreateActivity in normal ("现金") mode
    Intent cashIntent =
        new Intent(appContext, AccountCreateActivity.class)
            .putExtra(AccountCreateActivity.EXTRA_TYPE_NAME, "现金");
    AccountCreateActivity cashCreate =
        Robolectric.buildActivity(AccountCreateActivity.class, cashIntent).setup().get();
    try {
      float density = cashCreate.getResources().getDisplayMetrics().density;
      assertWindowBackground(cashCreate, expectedBg);
      View root = cashCreate.findViewById(android.R.id.content);
      assertNoPurpleFallback(root);

      TextView basicSection = findTextView(root, "基本信息");
      assertNotNull(basicSection);
      assertEquals(expectedPrimary, basicSection.getCurrentTextColor());
      LinearLayout page = (LinearLayout) basicSection.getParent();
      assertEquals(dp(cashCreate, 8), page.getPaddingLeft());
      assertEquals(dp(cashCreate, 8), page.getPaddingRight());
      assertEquals(dp(cashCreate, 24), page.getPaddingBottom());

      // Check 基本信息 segmented group (nameBox + 3 56dp setting rows)
      EditText nameInput = findAll(root, EditText.class).get(0);
      View nameBox = (View) nameInput.getParent();
      LinearLayout iconRow = findRowContainerByTitle(root, "账户图标");
      LinearLayout currencyRow = findRowContainerByTitle(root, "账户币种");
      LinearLayout balanceRow = findRowContainerByTitle(root, "账户余额");
      assertEquals(dp(cashCreate, 56), iconRow.getMinimumHeight());
      assertEquals(dp(cashCreate, 56), currencyRow.getMinimumHeight());
      assertEquals(dp(cashCreate, 56), balanceRow.getMinimumHeight());
      assertSegmentedGroup(
          Arrays.asList(nameBox, iconRow, currencyRow, balanceRow), density, expectedSurface);

      // Check 扩展信息（选填） when cardNumberContainer is GONE (no orphaned middle radii!)
      TextView remarkLabel = findTextView(root, "备注");
      TextView bankLabel = findTextView(root, "其他信息（银行或机构）");
      assertNotNull(remarkLabel);
      assertNotNull(bankLabel);
      View remarkBox = (View) remarkLabel.getParent();
      View bankBox = (View) bankLabel.getParent();
      assertSegmentedGroup(Arrays.asList(remarkBox, bankBox), density, expectedSurface);
    } finally {
      cashCreate.finish();
    }

    // 2. AccountCreateActivity in credit ("信用账户") mode
    Intent creditIntent =
        new Intent(appContext, AccountCreateActivity.class)
            .putExtra(AccountCreateActivity.EXTRA_TYPE_NAME, "信用账户");
    AccountCreateActivity creditCreate =
        Robolectric.buildActivity(AccountCreateActivity.class, creditIntent).setup().get();
    try {
      float density = creditCreate.getResources().getDisplayMetrics().density;
      assertWindowBackground(creditCreate, expectedBg);
      View root = creditCreate.findViewById(android.R.id.content);
      assertNoPurpleFallback(root);

      // Basic info uses 当前欠款 in credit mode
      EditText nameInput = findAll(root, EditText.class).get(0);
      View nameBox = (View) nameInput.getParent();
      LinearLayout iconRow = findRowContainerByTitle(root, "账户图标");
      LinearLayout currencyRow = findRowContainerByTitle(root, "账户币种");
      LinearLayout debtRow = findRowContainerByTitle(root, "当前欠款");
      assertEquals(dp(creditCreate, 56), iconRow.getMinimumHeight());
      assertEquals(dp(creditCreate, 56), currencyRow.getMinimumHeight());
      assertEquals(dp(creditCreate, 56), debtRow.getMinimumHeight());
      assertSegmentedGroup(
          Arrays.asList(nameBox, iconRow, currencyRow, debtRow), density, expectedSurface);

      // Credit section segmented rows (all 8 visible rows have 56dp minimum height)
      List<String> creditTitles =
          Arrays.asList(
              "信用额度",
              "账单日",
              "账单日当天的消费计入下一期",
              "还款日类型",
              "还款日",
              "还款提醒",
              "到期月份",
              "参与「今日支付推荐」");
      List<View> creditRows = new ArrayList<>();
      for (String title : creditTitles) {
        LinearLayout row = findRowContainerByTitle(root, title);
        assertEquals(View.VISIBLE, row.getVisibility());
        assertEquals(
            "Credit row minHeight must be 56dp: " + title,
            dp(creditCreate, 56),
            row.getMinimumHeight());
        creditRows.add(row);
      }
      assertSegmentedGroup(creditRows, density, expectedSurface);

      // Account settings segmented group
      LinearLayout includeRow = findRowContainerByTitle(root, "计入净资产");
      LinearLayout hiddenRow = findRowContainerByTitle(root, "隐藏账户");
      CheckBox autoHideCheck = findAll(root, CheckBox.class).get(0);
      LinearLayout autoHideRow = (LinearLayout) autoHideCheck.getParent();
      assertEquals(dp(creditCreate, 56), includeRow.getMinimumHeight());
      assertEquals(dp(creditCreate, 56), hiddenRow.getMinimumHeight());
      assertEquals(expectedPrimary, autoHideCheck.getButtonTintList().getDefaultColor());
      assertSegmentedGroup(
          Arrays.asList(includeRow, hiddenRow, autoHideRow), density, expectedSurface);

      // Extended info in credit mode shows cardNumberCard between remarkBox and bankBox
      View remarkBox = (View) findTextView(root, "备注").getParent();
      View cardNumberBox = (View) findTextView(root, "卡号").getParent();
      View bankBox = (View) findTextView(root, "其他信息（银行或机构）").getParent();
      assertEquals(View.VISIBLE, ((View) cardNumberBox.getParent()).getVisibility());
      assertSegmentedGroup(
          Arrays.asList(remarkBox, cardNumberBox, bankBox), density, expectedSurface);
    } finally {
      creditCreate.finish();
    }

    // 3. AccountSortActivity with 3 accounts across 2 groups
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountOverviewController.initTables(db);
      AccountProfiles.ensure(db);
      insertAccount(db, "acc_1", "招商银行", "储蓄卡", "1200.00", 0);
      insertAccount(db, "acc_2", "工商银行", "储蓄卡", "800.00", 1);
      insertAccount(db, "acc_3", "支付宝", "网络账户", "350.00", 2);
    }

    AccountSortActivity sort = Robolectric.buildActivity(AccountSortActivity.class).setup().get();
    try {
      float density = sort.getResources().getDisplayMetrics().density;
      assertWindowBackground(sort, expectedBg);
      View root = sort.findViewById(android.R.id.content);
      assertNoPurpleFallback(root);

      TextView accTab = findTextView(root, "账户排序");
      TextView grpTab = findTextView(root, "分组排序");
      assertNotNull(accTab);
      assertNotNull(grpTab);
      LinearLayout tabBar = (LinearLayout) accTab.getParent();
      assertEquals(dp(sort, 8), tabBar.getPaddingLeft());
      assertEquals(dp(sort, 8), tabBar.getPaddingRight());
      assertFillColor(accTab, expectedPrimary);
      assertUniformCornerDp(accTab, density, 20f);
      assertFillColor(grpTab, expectedSurface);
      assertUniformCornerDp(grpTab, density, 20f);

      LinearLayout row1 = findRowContainerByTitle(root, "1. 招商银行");
      LinearLayout row2 = findRowContainerByTitle(root, "2. 工商银行");
      LinearLayout row3 = findRowContainerByTitle(root, "3. 支付宝");
      LinearLayout listContainer = (LinearLayout) row1.getParent();
      assertEquals(dp(sort, 8), listContainer.getPaddingLeft());
      assertEquals(dp(sort, 8), listContainer.getPaddingRight());

      for (LinearLayout row : Arrays.asList(row1, row2, row3)) {
        assertEquals(dp(sort, 60), row.getMinimumHeight());
      }
      assertSegmentedGroup(Arrays.asList(row1, row2, row3), density, expectedSurface);

      // Control chips & save button use Xiaoxing primary / primaryContainer
      TextView downChip = findTextView(row1, "↓");
      assertNotNull(downChip);
      assertEquals(expectedPrimary, downChip.getCurrentTextColor());
      assertFillColor(downChip, night ? NIGHT_PRIMARY_CONTAINER : 0xFFD6E4F7);

      TextView saveBtn = findTextView(root, "保存排序");
      assertNotNull(saveBtn);
      assertFillColor(saveBtn, expectedPrimary);
      assertUniformCornerDp(saveBtn, density, 24f);

      // Switch to 分组排序 tab and verify 60dp segmented rows
      grpTab.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      grpTab = findTextView(root, "分组排序");
      assertFillColor(grpTab, expectedPrimary);
      LinearLayout gRow1 = findRowContainerByTitle(root, "1. 储蓄卡");
      LinearLayout gRow2 = findRowContainerByTitle(root, "2. 网络账户");
      assertEquals(dp(sort, 60), gRow1.getMinimumHeight());
      assertEquals(dp(sort, 60), gRow2.getMinimumHeight());
      assertSegmentedGroup(Arrays.asList(gRow1, gRow2), density, expectedSurface);
      assertNotEquals(BASELINE_M3_PURPLE, expectedPrimaryContainer);
    } finally {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      sort.finish();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
  }

  @Test
  public void accountChartActivityUses16dpCardsAndXiaoxingAssetsLiabilitiesColors() {
    verifyAccountChart(false);
    resetState();
    verifyAccountChart(true);
  }

  private void verifyAccountChart(boolean night) {
    setThemeMode(night);
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountOverviewController.initTables(db);
      AccountProfiles.ensure(db);
      insertAccount(db, "acc_asset", "工资卡", "储蓄卡", "5000.00", 0);
      insertAccount(db, "acc_debt", "信用卡", "信用账户", "-1200.00", 1);
    }

    AccountChartActivity chart = Robolectric.buildActivity(AccountChartActivity.class).setup().get();
    try {
      float density = chart.getResources().getDisplayMetrics().density;
      int expectedBg = night ? NIGHT_BACKGROUND : DAY_BACKGROUND;
      int expectedSurface = night ? NIGHT_SURFACE_LOW : DAY_SURFACE_LOW;
      int expectedPrimary = night ? NIGHT_PRIMARY : DAY_PRIMARY;
      int expectedGreen = night ? NIGHT_GREEN : DAY_GREEN;
      int expectedRed = night ? NIGHT_RED : DAY_RED;

      assertWindowBackground(chart, expectedBg);
      View root = chart.findViewById(android.R.id.content);
      assertNoPurpleFallback(root);

      TextView netLabel = findTextView(root, "净资产");
      assertNotNull(netLabel);
      LinearLayout summaryCard = (LinearLayout) netLabel.getParent();
      LinearLayout body = (LinearLayout) summaryCard.getParent();
      assertEquals(dp(chart, 8), body.getPaddingLeft());
      assertEquals(dp(chart, 8), body.getPaddingRight());
      assertFillColor(summaryCard, expectedSurface);
      assertUniformCornerDp(summaryCard, density, 16f);

      TextView assetValue = findTextView(summaryCard, "¥5,000.00");
      TextView liabValue = findTextView(summaryCard, "¥1,200.00");
      assertNotNull(assetValue);
      assertNotNull(liabValue);
      assertEquals(expectedGreen, assetValue.getCurrentTextColor());
      assertEquals(expectedRed, liabValue.getCurrentTextColor());

      TextView trendTitle = findTextView(root, "资产趋势");
      assertNotNull(trendTitle);
      LinearLayout trendCard = (LinearLayout) ((View) trendTitle.getParent()).getParent();
      assertFillColor(trendCard, expectedSurface);
      assertUniformCornerDp(trendCard, density, 16f);

      TextView sixMonthsPill = findTextView(trendCard, "近6个月");
      TextView twelveMonthsPill = findTextView(trendCard, "近12个月");
      assertNotNull(sixMonthsPill);
      assertNotNull(twelveMonthsPill);
      assertFillColor(sixMonthsPill, expectedPrimary);
      assertUniformCornerDp(sixMonthsPill, density, 16f);
      assertFillColor(twelveMonthsPill, expectedBg);
      assertUniformCornerDp(twelveMonthsPill, density, 16f);

      TextView groupLabel1 = findTextView(root, "储蓄卡 (1)");
      TextView groupLabel2 = findTextView(root, "信用账户 (1)");
      assertNotNull(groupLabel1);
      assertNotNull(groupLabel2);
      View groupCard1 = (View) ((View) groupLabel1.getParent()).getParent();
      View groupCard2 = (View) ((View) groupLabel2.getParent()).getParent();
      assertSegmentedGroup(
          Arrays.asList(groupCard1, groupCard2),
          density,
          expectedSurface);
    } finally {
      chart.finish();
    }
  }

  @Test
  public void editBillDialogUsesSummaryCardHairlineDividersAndPillChips() throws Exception {
    verifyEditBillDialog(false);
    resetState();
    verifyEditBillDialog(true);
  }

  private void verifyEditBillDialog(boolean night) throws Exception {
    setThemeMode(night);
    SettingsActivity host = Robolectric.buildActivity(SettingsActivity.class).setup().get();
    try {
      float density = host.getResources().getDisplayMetrics().density;
      int expectedSurface = night ? NIGHT_SURFACE_LOW : DAY_SURFACE_LOW;
      int expectedSurfaceHigh = night ? NIGHT_SURFACE_HIGH : DAY_SURFACE_HIGH;
      int expectedDivider = night ? NIGHT_SURFACE_HIGHEST : DAY_SURFACE_HIGHEST;
      int expectedPrimary = night ? NIGHT_PRIMARY : DAY_PRIMARY;
      int expectedMuted = night ? NIGHT_MUTED : DAY_MUTED;
      int expectedGreen = night ? NIGHT_GREEN : DAY_GREEN;
      int expectedRed = night ? NIGHT_RED : DAY_RED;

      JSONObject bill =
          new JSONObject()
              .put("billId", "edit-ui-test-1")
              .put("transactionType", "expenses")
              .put("amount", "42.50")
              .put("transactionTime", 1700000000000L)
              .put("category", "meals")
              .put("merchant_name", "星巴克")
              .put("remarks", "拿铁")
              .put("isDuplicate", false);

      EditBillDialog.show(host, bill, () -> {});
      Shadows.shadowOf(host.getMainLooper()).idle();

      AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
      assertNotNull(dialog);
      try {
        View dialogRoot = dialog.getWindow().getDecorView();
        assertNoPurpleFallback(dialogRoot);

        // Positive/negative button tints
        assertEquals(expectedPrimary, dialog.getButton(DialogInterface.BUTTON_POSITIVE).getCurrentTextColor());
        assertEquals(expectedMuted, dialog.getButton(DialogInterface.BUTTON_NEGATIVE).getCurrentTextColor());

        // Top summary card: 16dp rounded surface, expense red amount & icon tint
        TextView yuanSign = findTextView(dialogRoot, "¥");
        assertNotNull(yuanSign);
        assertEquals(expectedRed, yuanSign.getCurrentTextColor());
        LinearLayout topRow = (LinearLayout) yuanSign.getParent();
        LinearLayout summaryCard = (LinearLayout) topRow.getParent();
        assertFillColor(summaryCard, expectedSurface);
        assertCornersDp(summaryCard, density, 16f, 16f, 16f, 16f);

        ImageView catIcon = findAll(topRow, ImageView.class).get(0);
        assertEquals(
            night ? 0xFFF2B8B5 : 0xFFB3261E, catIcon.getImageTintList().getDefaultColor());
        assertFillColor(catIcon, night ? 0xFF8C1D18 : 0xFFF9DEDC);

        // Details card: 16dp rounded surface with hairline dividers
        TextView timeLabel = findTextView(dialogRoot, "时间");
        assertNotNull(timeLabel);
        LinearLayout detailsCard = (LinearLayout) ((View) timeLabel.getParent()).getParent();
        assertFillColor(detailsCard, expectedSurface);
        assertCornersDp(detailsCard, density, 16f, 16f, 16f, 16f);
        int dividerCount = 0;
        for (int i = 0; i < detailsCard.getChildCount(); i++) {
          View child = detailsCard.getChildAt(i);
          if (!(child instanceof ViewGroup)
              && child.getBackground() instanceof ColorDrawable
              && ((ColorDrawable) child.getBackground()).getColor() == expectedDivider) {
            dividerCount++;
          }
        }
        assertEquals(3, dividerCount);

        // Tag & member pill chips
        Chip tagsChip = (Chip) findTextView(dialogRoot, "无标签");
        Chip memberChip = (Chip) findTextView(dialogRoot, "不指定成员");
        assertNotNull(tagsChip);
        assertNotNull(memberChip);
        for (Chip chip : Arrays.asList(tagsChip, memberChip)) {
          assertEquals(dp(host, 32), chip.getMinHeight());
          assertEquals(dp(host, 16), chip.getChipCornerRadius(), 0.5f);
          assertEquals(13f, textSizeSp(chip), 0.01f);
          assertEquals(expectedSurfaceHigh, chip.getChipBackgroundColor().getDefaultColor());
          assertEquals(expectedMuted, chip.getCurrentTextColor());
        }

        // Reimburse + duplicate segmented group in expense mode
        View reimburseRow = (View) findTextView(dialogRoot, "待报销").getParent();
        View duplicateRow = (View) findTextView(dialogRoot, "标记为疑似重复").getParent();
        assertEquals(View.VISIBLE, reimburseRow.getVisibility());
        assertSegmentedGroup(Arrays.asList(reimburseRow, duplicateRow), density, expectedSurface);

        // Switching to 收入 updates amount color to green and upgrades duplicateRow corners to single card
        MaterialButton incomeBtn = (MaterialButton) findTextView(dialogRoot, "收入");
        assertNotNull(incomeBtn);
        incomeBtn.performClick();
        Shadows.shadowOf(host.getMainLooper()).idle();

        assertEquals(expectedGreen, yuanSign.getCurrentTextColor());
        assertEquals(View.GONE, reimburseRow.getVisibility());
        assertCornersDp(duplicateRow, density, 16f, 16f, 16f, 16f);
      } finally {
        dialog.dismiss();
      }
    } finally {
      host.finish();
    }
  }

  @Test
  public void secondarySettingsLaunchFullScreenWindowsInsteadOfDialogs() {
    org.robolectric.shadows.ShadowDialog.reset();
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_HOME, "主题与显示", SettingsDetailActivity.SCREEN_APPEARANCE);
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_HOME, "首页定制", SettingsDetailActivity.SCREEN_HOME_CUSTOMIZATION);
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_HOME, "底栏与明细样式", SettingsDetailActivity.SCREEN_DISPLAY_PREFERENCES);
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_HOME, "记账选项", SettingsDetailActivity.SCREEN_ENTRY_OPTIONS);
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_HOME, "报表", SettingsDetailActivity.SCREEN_REPORT_SETTINGS);
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_HOME, "应用锁", SettingsDetailActivity.SCREEN_APP_LOCK);
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_HOME, "扩展功能", SettingsDetailActivity.SCREEN_WIDGET_DATA);
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_HOME, "桌面小组件数据配置", SettingsDetailActivity.SCREEN_WIDGET_DATA);
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_HOME, "关于", SettingsDetailActivity.SCREEN_ABOUT);

    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_NOTIFY, "备份提醒", SettingsDetailActivity.SCREEN_BACKUP_REMINDERS);
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_BOOK, "新建账单分类", SettingsDetailActivity.SCREEN_CUSTOM_CATEGORY);
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_BOOK, "商户分类规则", SettingsDetailActivity.SCREEN_CATEGORY_RULES);
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_AUTO, "自动记账设置", SettingsDetailActivity.SCREEN_AUTO_SETTINGS);
    verifySettingsEntryLaunchesDetail(
        SettingsActivity.PAGE_AUTO, "短信自动记账", SettingsDetailActivity.SCREEN_SMS_CAPTURE);

    BackupExportActivity backup =
        Robolectric.buildActivity(BackupExportActivity.class).setup().get();
    try {
      org.robolectric.shadows.ShadowDialog.reset();
      clickSettingTitle(backup.findViewById(android.R.id.content), "备份提醒");
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertNull(org.robolectric.shadows.ShadowDialog.getLatestDialog());
      Intent next = Shadows.shadowOf(backup).getNextStartedActivity();
      assertNotNull(next);
      assertEquals(SettingsDetailActivity.class.getName(), next.getComponent().getClassName());
      assertEquals(
          SettingsDetailActivity.SCREEN_BACKUP_REMINDERS,
          next.getStringExtra(SettingsDetailActivity.EXTRA_SCREEN));
    } finally {
      backup.finish();
    }

    ReportListActivity report =
        Robolectric.buildActivity(ReportListActivity.class).setup().get();
    try {
      org.robolectric.shadows.ShadowDialog.reset();
      View gear = findViewByContentDescription(report.findViewById(android.R.id.content), "设置");
      assertNotNull(gear);
      gear.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertNull(org.robolectric.shadows.ShadowDialog.getLatestDialog());
      Intent next = Shadows.shadowOf(report).getNextStartedActivity();
      assertNotNull(next);
      assertEquals(SettingsDetailActivity.class.getName(), next.getComponent().getClassName());
      assertEquals(
          SettingsDetailActivity.SCREEN_REPORT_SETTINGS,
          next.getStringExtra(SettingsDetailActivity.EXTRA_SCREEN));
    } finally {
      report.finish();
    }
  }

  @Test
  public void settingsDetailActivityRendersAllScreensInDayAndNightWithoutDialogs() {
    verifyAllDetailScreens(false);
    resetState();
    verifyAllDetailScreens(true);
  }

  private void verifyAllDetailScreens(boolean night) {
    setThemeMode(night);
    int expectedBg = night ? NIGHT_BACKGROUND : DAY_BACKGROUND;
    String[] screens =
        new String[] {
          SettingsDetailActivity.SCREEN_APPEARANCE,
          SettingsDetailActivity.SCREEN_HOME_CUSTOMIZATION,
          SettingsDetailActivity.SCREEN_DISPLAY_PREFERENCES,
          SettingsDetailActivity.SCREEN_ENTRY_OPTIONS,
          SettingsDetailActivity.SCREEN_MANUAL_ENTRY,
          SettingsDetailActivity.SCREEN_REMARK_HISTORY,
          SettingsDetailActivity.SCREEN_ACTION_BAR_ORDER,
          SettingsDetailActivity.SCREEN_REPORT_SETTINGS,
          SettingsDetailActivity.SCREEN_BACKUP_REMINDERS,
          SettingsDetailActivity.SCREEN_AUTO_SETTINGS,
          SettingsDetailActivity.SCREEN_SMS_CAPTURE,
          SettingsDetailActivity.SCREEN_APP_LOCK,
          SettingsDetailActivity.SCREEN_WIDGET_DATA,
          SettingsDetailActivity.SCREEN_ABOUT,
          SettingsDetailActivity.SCREEN_CUSTOM_CATEGORY,
          SettingsDetailActivity.SCREEN_CATEGORY_RULES
        };
    for (String screen : screens) {
      org.robolectric.shadows.ShadowDialog.reset();
      Intent intent =
          new Intent(appContext, SettingsDetailActivity.class)
              .putExtra(SettingsDetailActivity.EXTRA_SCREEN, screen);
      SettingsDetailActivity detail =
          Robolectric.buildActivity(SettingsDetailActivity.class, intent).setup().get();
      try {
        assertWindowBackground(detail, expectedBg);
        View root = detail.findViewById(android.R.id.content);
        assertNoPurpleFallback(root);
        assertNull("Screen " + screen + " opened a dialog unexpectedly",
            org.robolectric.shadows.ShadowDialog.getLatestDialog());
      } finally {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        detail.finish();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
      }
    }
  }

  private void verifySettingsEntryLaunchesDetail(
      int pageMode, String rowTitle, String expectedScreen) {
    org.robolectric.shadows.ShadowDialog.reset();
    Intent intent =
        new Intent(appContext, SettingsActivity.class)
            .putExtra(SettingsActivity.EXTRA_PAGE_MODE, pageMode);
    SettingsActivity settings =
        Robolectric.buildActivity(SettingsActivity.class, intent).setup().get();
    try {
      View root = settings.findViewById(android.R.id.content);
      clickSettingTitle(root, rowTitle);
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertNull(
          "Row " + rowTitle + " opened a dialog instead of SettingsDetailActivity",
          org.robolectric.shadows.ShadowDialog.getLatestDialog());
      Intent next = Shadows.shadowOf(settings).getNextStartedActivity();
      assertNotNull("Row " + rowTitle + " did not start an Activity", next);
      assertEquals(SettingsDetailActivity.class.getName(), next.getComponent().getClassName());
      assertEquals(expectedScreen, next.getStringExtra(SettingsDetailActivity.EXTRA_SCREEN));
    } finally {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      settings.finish();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
  }

  private void clickSettingTitle(View root, String title) {
    TextView tv = findTextView(root, title);
    assertNotNull("Missing setting title: " + title, tv);
    View cur = tv;
    while (cur != null && !cur.isClickable() && cur.getParent() instanceof View) {
      cur = (View) cur.getParent();
    }
    assertNotNull(cur);
    assertTrue("Row not clickable for title: " + title, cur.isClickable());
    cur.performClick();
  }

  private View findViewByContentDescription(View view, String desc) {
    if (view == null) return null;
    if (view.getContentDescription() != null
        && desc.equals(view.getContentDescription().toString())) {
      return view;
    }
    if (view instanceof android.view.ViewGroup) {
      android.view.ViewGroup group = (android.view.ViewGroup) view;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = findViewByContentDescription(group.getChildAt(i), desc);
        if (found != null) return found;
      }
    }
    return null;
  }

  @Test
  public void drawersShowBilingualBrandWithSongtiChineseName() {
    MainActivity main = Robolectric.buildActivity(MainActivity.class).setup().get();
    try {
      View root = main.findViewById(android.R.id.content);
      TextView brand = findTextView(root, "拾账");
      assertNotNull(brand);
      assertEquals(DrawerBrandHelper.songtiTypeface(), brand.getTypeface());
      assertNotNull(findTextView(root, "TallyKeep"));
      assertNull(findTextView(root, "账户与预算"));
    } finally {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      main.finish();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    AssetsActivity assets = Robolectric.buildActivity(AssetsActivity.class).setup().get();
    try {
      View root = assets.findViewById(android.R.id.content);
      TextView brand = findTextView(root, "拾账");
      assertNotNull(brand);
      assertEquals(DrawerBrandHelper.songtiTypeface(), brand.getTypeface());
      assertNotNull(findTextView(root, "TallyKeep"));
    } finally {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assets.finish();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
  }

  @Test
  public void editingBuiltinCategoryNameAndIconSynchronizesAllExistingBills() throws Exception {
    long now = System.currentTimeMillis();
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      org.json.JSONObject billByCode = new org.json.JSONObject();
      billByCode.put("billId", "bill_sys_code");
      billByCode.put("transactionTime", now);
      billByCode.put("amount", "28.50");
      billByCode.put("transactionType", "expenses");
      billByCode.put("category", "meals");
      billByCode.put("merchant_name", "");
      billByCode.put("type", "manual");

      org.json.JSONObject billByLegacyName = new org.json.JSONObject();
      billByLegacyName.put("billId", "bill_sys_legacy_name");
      billByLegacyName.put("transactionTime", now - 1000L);
      billByLegacyName.put("amount", "15.00");
      billByLegacyName.put("transactionType", "expenses");
      billByLegacyName.put("category", "餐饮");
      billByLegacyName.put("merchant_name", "");
      billByLegacyName.put("type", "manual");

      for (org.json.JSONObject bill :
          new org.json.JSONObject[] {billByCode, billByLegacyName}) {
        android.content.ContentValues cv = new android.content.ContentValues();
        cv.put("id", bill.getString("billId"));
        cv.put("transaction_time", bill.getLong("transactionTime"));
        cv.put("raw", bill.toString());
        db.insertOrThrow("bills", null, cv);
      }

      CategoryStore.updateCategory(ledger, "meals", "日常三餐", "expenses", "custom_5");

      java.util.Map<String, CategoryStore.Category> lookup = CategoryStore.byId(db);
      CategoryStore.Category updated = lookup.get("meals");
      assertNotNull(updated);
      assertEquals("日常三餐", updated.name);
      assertEquals("custom_5", updated.iconKey);
      assertEquals(
          R.drawable.category_custom_5,
          CategoryStore.iconResource(lookup, "meals", false));

      try (android.database.Cursor c =
          db.rawQuery(
              "SELECT raw FROM bills WHERE id=?", new String[] {"bill_sys_legacy_name"})) {
        assertTrue(c.moveToFirst());
        org.json.JSONObject migrated = new org.json.JSONObject(c.getString(0));
        assertEquals("meals", migrated.getString("category"));
      }
    }

    MainActivity main = Robolectric.buildActivity(MainActivity.class).setup().get();
    try {
      View root = main.findViewById(android.R.id.content);
      assertNotNull(findTextView(root, "日常三餐"));
      assertNull(findTextView(root, "餐饮"));
    } finally {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      main.finish();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    SearchActivity search = Robolectric.buildActivity(SearchActivity.class).setup().get();
    try {
      View root = search.findViewById(android.R.id.content);
      assertNotNull(findTextView(root, "日常三餐"));
      assertNull(findTextView(root, "餐饮"));
    } finally {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      search.finish();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
    }
  }
}
