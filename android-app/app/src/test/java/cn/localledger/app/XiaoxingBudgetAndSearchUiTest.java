package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.airbnb.lottie.LottieAnimationView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Robolectric UI pixel-alignment tests verifying BudgetsActivity, ReportListActivity,
 * SearchActivity, CategoryManageActivity, QuickEntryActivity, and ImportManageActivity
 * against Xiaoxing Accounting 4.0.8 M3 tokens and visual specs.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class XiaoxingBudgetAndSearchUiTest {

  private static final int LEGACY_EXPENSE_RED = 0xFFE95942;
  private static final int LEGACY_INCOME_TEAL = 0xFF078D80;
  private static final int XIAOXING_DAY_BACKGROUND = 0xFFF8F9FF;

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
    appContext.getSharedPreferences("quick_entries", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("search_history", Context.MODE_PRIVATE).edit().clear().commit();
  }

  private void setThemeMode(int theme) {
    appContext
        .getSharedPreferences("appearance", Context.MODE_PRIVATE)
        .edit()
        .putInt("theme", theme)
        .commit();
  }

  private static <T extends View> List<T> findAll(View root, Class<T> type) {
    List<T> out = new ArrayList<>();
    collectViews(root, type, out);
    return out;
  }

  private static <T extends View> void collectViews(View v, Class<T> type, List<T> out) {
    if (v == null) return;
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

  private static void assertWindowBackground(Activity activity, int expectedBg) {
    assertEquals(expectedBg, activity.getWindow().getStatusBarColor());
    assertEquals(expectedBg, activity.getWindow().getNavigationBarColor());

    ViewGroup content = activity.findViewById(android.R.id.content);
    assertNotNull("Content view missing for " + activity.getClass().getSimpleName(), content);
    assertTrue(
        "Activity content root has no child views: " + activity.getClass().getSimpleName(),
        content.getChildCount() > 0);

    View rootChild = content.getChildAt(0);
    Drawable bg = rootChild.getBackground();
    if (!(bg instanceof ColorDrawable) && rootChild instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) rootChild;
      if (group.getChildCount() > 0 && group.getChildAt(0).getBackground() instanceof ColorDrawable) {
        bg = group.getChildAt(0).getBackground();
      }
    }
    assertTrue(
        "Expected ColorDrawable window background on " + activity.getClass().getSimpleName(),
        bg instanceof ColorDrawable);
    assertEquals(expectedBg, ((ColorDrawable) bg).getColor());
  }

  private static void assertToolbar56dp(View root, String title, int dp56) {
    TextView titleView = findTextView(root, title);
    assertNotNull("Missing toolbar title: " + title, titleView);
    ViewGroup bar = (ViewGroup) titleView.getParent();
    assertNotNull("Toolbar parent missing for: " + title, bar);
    boolean has56dpHeight =
        bar.getMinimumHeight() == dp56
            || (titleView.getLayoutParams() != null && titleView.getLayoutParams().height == dp56);
    assertTrue("Toolbar height should be 56dp for: " + title, has56dpHeight);
  }

  private static void assertHasVisibleLottie(View root, String screenName) {
    List<LottieAnimationView> lotties = findAll(root, LottieAnimationView.class);
    assertFalse(screenName + " should show LottieAnimationView empty state", lotties.isEmpty());
    boolean anyVisible = false;
    for (LottieAnimationView lottie : lotties) {
      if (lottie.getVisibility() == View.VISIBLE && lottie.isShown()) {
        anyVisible = true;
        break;
      }
    }
    assertTrue(screenName + " LottieAnimationView should be visible", anyVisible);
  }

  private static void assertColorNotLegacy(int color, String context) {
    assertNotEquals("Legacy #E95942 color found in " + context, LEGACY_EXPENSE_RED, color);
    assertNotEquals("Legacy #078D80 color found in " + context, LEGACY_INCOME_TEAL, color);
  }

  private static void assertNoLegacyColors(View root, String screenName) {
    for (View v : findAll(root, View.class)) {
      if (v instanceof TextView) {
        assertColorNotLegacy(((TextView) v).getCurrentTextColor(), screenName + " TextView");
      }
      Drawable bg = v.getBackground();
      if (bg instanceof ColorDrawable) {
        assertColorNotLegacy(((ColorDrawable) bg).getColor(), screenName + " ColorDrawable");
      } else if (bg instanceof GradientDrawable) {
        ColorStateList fill = ((GradientDrawable) bg).getColor();
        if (fill != null) {
          assertColorNotLegacy(fill.getDefaultColor(), screenName + " GradientDrawable");
        }
      }
      ColorStateList bgTint = v.getBackgroundTintList();
      if (bgTint != null) {
        assertColorNotLegacy(bgTint.getDefaultColor(), screenName + " backgroundTint");
      }
      if (v instanceof ImageView) {
        ColorStateList imgTint = ((ImageView) v).getImageTintList();
        if (imgTint != null) {
          assertColorNotLegacy(imgTint.getDefaultColor(), screenName + " imageTint");
        }
      }
    }
  }

  @Test
  public void budgetUiKitTokensMatchXiaoxingDayAndNight() {
    setThemeMode(1);
    Activity dayActivity = Robolectric.buildActivity(BudgetsActivity.class).create().get();
    SettingsUi dayUi;
    try {
      dayUi = SettingsUi.create(dayActivity);
    } finally {
      dayActivity.finish();
    }
    assertFalse(dayUi.dark);
    assertEquals(0xFFF8F9FF, dayUi.background);
    assertEquals(0xFFF2F3F9, dayUi.surface);
    assertEquals(0xFF35618E, dayUi.accent);
    assertEquals(0xFF0D7A5F, BudgetUiKit.okColor(dayUi));
    assertEquals(0xFFBA1A1A, BudgetUiKit.errorColor(dayUi));
    assertEquals(0xFFD1E4FF, BudgetUiKit.fabContainerColor(dayUi));
    assertEquals(0xFF184974, BudgetUiKit.fabContentColor(dayUi));
    assertEquals(0xFFE6E8EE, BudgetUiKit.surfaceHighColor(dayUi));
    assertEquals(0xFFE1E2E8, BudgetUiKit.surfaceHighestColor(dayUi));
    assertEquals(0xFFFFFFFF, BudgetUiKit.onPrimaryColor(dayUi));

    setThemeMode(2);
    Activity nightActivity = Robolectric.buildActivity(BudgetsActivity.class).create().get();
    SettingsUi nightUi;
    try {
      nightUi = SettingsUi.create(nightActivity);
    } finally {
      nightActivity.finish();
    }
    assertTrue(nightUi.dark);
    assertEquals(0xFF101418, nightUi.background);
    assertEquals(0xFF191C20, nightUi.surface);
    assertEquals(0xFFA0CAFD, nightUi.accent);
    assertEquals(0xFF5DD4B1, BudgetUiKit.okColor(nightUi));
    assertEquals(0xFFFFB4AB, BudgetUiKit.errorColor(nightUi));
    assertEquals(0xFF184974, BudgetUiKit.fabContainerColor(nightUi));
    assertEquals(0xFFD1E4FF, BudgetUiKit.fabContentColor(nightUi));
    assertEquals(0xFF272A2F, BudgetUiKit.surfaceHighColor(nightUi));
    assertEquals(0xFF32353A, BudgetUiKit.surfaceHighestColor(nightUi));
    assertEquals(0xFF003258, BudgetUiKit.onPrimaryColor(nightUi));
  }

  @Test
  public void budgetsActivityUsesPrimaryContainerFab32dpChipsAndLottieEmptyView() {
    setThemeMode(1);
    BudgetsActivity activity = Robolectric.buildActivity(BudgetsActivity.class).setup().get();
    try {
      SettingsUi ui = SettingsUi.create(activity);
      View content = activity.findViewById(android.R.id.content);

      assertWindowBackground(activity, XIAOXING_DAY_BACKGROUND);
      assertToolbar56dp(content, "预算与目标", ui.dp(56));

      List<ExtendedFloatingActionButton> fabs =
          findAll(content, ExtendedFloatingActionButton.class);
      assertEquals(1, fabs.size());
      ExtendedFloatingActionButton fab = fabs.get(0);
      assertEquals("创建预算目标", fab.getText().toString());
      assertNotNull(fab.getBackgroundTintList());
      assertEquals(0xFFD1E4FF, fab.getBackgroundTintList().getDefaultColor());
      assertEquals(
          BudgetUiKit.fabContainerColor(ui), fab.getBackgroundTintList().getDefaultColor());
      assertEquals(0xFF184974, fab.getCurrentTextColor());
      assertNotNull(fab.getIconTint());
      assertEquals(0xFF184974, fab.getIconTint().getDefaultColor());

      int dp32 = ui.dp(32);
      for (String label : Arrays.asList("全部", "月预算", "年预算", "周预算", "自定义")) {
        TextView chipView = findTextView(content, label);
        assertNotNull("Missing period chip: " + label, chipView);
        assertTrue("Period chip should be MaterialButton: " + label, chipView instanceof MaterialButton);
        MaterialButton chip = (MaterialButton) chipView;
        assertEquals(dp32, chip.getLayoutParams().height);
        assertEquals(dp32, chip.getMinHeight());
        assertEquals(dp32, chip.getMinimumHeight());
      }

      assertHasVisibleLottie(content, "BudgetsActivity");
      assertNotNull(findTextView(content, "暂无支出预算"));
      assertNoLegacyColors(content, "BudgetsActivity");
    } finally {
      activity.finish();
    }
  }

  @Test
  public void reportListSearchCategoryQuickEntryImportLaunchWithXiaoxingTokens() {
    setThemeMode(1);

    // 1. ReportListActivity: non-empty content, 56dp toolbar, Lottie empty state, #F8F9FF background
    ReportListActivity reportList = Robolectric.buildActivity(ReportListActivity.class).setup().get();
    try {
      SettingsUi ui = SettingsUi.create(reportList);
      ViewGroup content = reportList.findViewById(android.R.id.content);
      assertTrue("ReportListActivity content must be non-empty", content.getChildCount() > 0);
      assertWindowBackground(reportList, XIAOXING_DAY_BACKGROUND);
      assertToolbar56dp(content, "多维收支报表", ui.dp(56));
      assertHasVisibleLottie(content, "ReportListActivity");
      assertNoLegacyColors(content, "ReportListActivity");
    } finally {
      reportList.finish();
    }

    // 2. SearchActivity: non-empty content, 56dp top bar, surfaceHigh (#E6E8EE) pill search box, Lottie empty state
    SearchActivity search = Robolectric.buildActivity(SearchActivity.class).setup().get();
    try {
      SettingsUi ui = SettingsUi.create(search);
      ViewGroup content = search.findViewById(android.R.id.content);
      assertTrue("SearchActivity content must be non-empty", content.getChildCount() > 0);
      assertWindowBackground(search, XIAOXING_DAY_BACKGROUND);

      List<EditText> edits = findAll(content, EditText.class);
      assertFalse("SearchActivity missing search input", edits.isEmpty());
      EditText searchInput = edits.get(0);
      View searchBox = (View) searchInput.getParent();
      assertTrue(searchBox instanceof LinearLayout);
      assertTrue(searchBox.getBackground() instanceof GradientDrawable);
      GradientDrawable searchPillBg = (GradientDrawable) searchBox.getBackground();
      assertNotNull(searchPillBg.getColor());
      assertEquals(0xFFE6E8EE, searchPillBg.getColor().getDefaultColor());
      assertEquals(BudgetUiKit.surfaceHighColor(ui), searchPillBg.getColor().getDefaultColor());
      assertEquals(ui.dp(24), searchPillBg.getCornerRadius(), 0.5f);

      View topBar = (View) searchBox.getParent();
      assertEquals(ui.dp(56), topBar.getMinimumHeight());

      assertHasVisibleLottie(content, "SearchActivity");
      assertNoLegacyColors(content, "SearchActivity");
    } finally {
      search.finish();
    }

    // 3. CategoryManageActivity: non-empty content, 56dp toolbar, 32dp tab chips, #F8F9FF background
    CategoryManageActivity categoryManage =
        Robolectric.buildActivity(CategoryManageActivity.class).setup().get();
    try {
      SettingsUi ui = SettingsUi.create(categoryManage);
      ViewGroup content = categoryManage.findViewById(android.R.id.content);
      assertTrue("CategoryManageActivity content must be non-empty", content.getChildCount() > 0);
      assertWindowBackground(categoryManage, XIAOXING_DAY_BACKGROUND);
      assertToolbar56dp(content, "分类管理", ui.dp(56));

      int dp32 = ui.dp(32);
      for (String tabTitle : Arrays.asList("支出分类", "收入分类", "分类回收站")) {
        TextView tab = findTextView(content, tabTitle);
        assertNotNull("Missing CategoryManageActivity tab chip: " + tabTitle, tab);
        assertEquals(dp32, tab.getLayoutParams().height);
        assertTrue(tab.getBackground() instanceof GradientDrawable);
        GradientDrawable tabBg = (GradientDrawable) tab.getBackground();
        assertNotNull(tabBg.getColor());
        int expectedBg = "支出分类".equals(tabTitle) ? ui.accentSoft : ui.surface;
        assertEquals(expectedBg, tabBg.getColor().getDefaultColor());
      }

      assertNoLegacyColors(content, "CategoryManageActivity");
    } finally {
      categoryManage.finish();
    }

    // 4. QuickEntryActivity: non-empty content, 56dp toolbar, #F8F9FF background, Xiaoxing primary CTA
    QuickEntryActivity quickEntry = Robolectric.buildActivity(QuickEntryActivity.class).setup().get();
    try {
      SettingsUi ui = SettingsUi.create(quickEntry);
      ViewGroup content = quickEntry.findViewById(android.R.id.content);
      assertTrue("QuickEntryActivity content must be non-empty", content.getChildCount() > 0);
      assertWindowBackground(quickEntry, XIAOXING_DAY_BACKGROUND);
      assertToolbar56dp(content, "快捷记账配置", ui.dp(56));

      TextView createView = findTextView(content, "新增快捷入口");
      assertTrue(createView instanceof MaterialButton);
      MaterialButton createBtn = (MaterialButton) createView;
      assertNotNull(createBtn.getBackgroundTintList());
      assertEquals(0xFF35618E, createBtn.getBackgroundTintList().getDefaultColor());
      assertEquals(0xFFFFFFFF, createBtn.getCurrentTextColor());
      assertNoLegacyColors(content, "QuickEntryActivity");
    } finally {
      quickEntry.finish();
    }

    // 5. ImportManageActivity: non-empty content, 56dp toolbar, 32dp tab pills, #F8F9FF background
    ImportManageActivity importManage =
        Robolectric.buildActivity(ImportManageActivity.class).setup().get();
    try {
      SettingsUi ui = SettingsUi.create(importManage);
      ViewGroup content = importManage.findViewById(android.R.id.content);
      assertTrue("ImportManageActivity content must be non-empty", content.getChildCount() > 0);
      assertWindowBackground(importManage, XIAOXING_DAY_BACKGROUND);
      assertToolbar56dp(content, "第三方账单导入", ui.dp(56));

      int dp32 = ui.dp(32);
      for (String tabTitle : Arrays.asList("账户映射", "分类映射", "账单文件导入")) {
        TextView tab = findTextView(content, tabTitle);
        assertNotNull("Missing ImportManageActivity tab: " + tabTitle, tab);
        assertEquals(dp32, tab.getLayoutParams().height);
      }

      assertNoLegacyColors(content, "ImportManageActivity");
    } finally {
      importManage.finish();
    }
  }
}
