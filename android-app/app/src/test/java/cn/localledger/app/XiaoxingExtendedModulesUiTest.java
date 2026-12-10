package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.airbnb.lottie.LottieAnimationView;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import java.io.File;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Robolectric UI pixel-alignment verification for CalendarActivity, RecurringActivity,
 * InstallmentsActivity, CreditInstallmentsActivity, CreditStatementsActivity, AnnualFeeActivity,
 * and AssetsActivity against Xiaoxing Accounting 4.0.8 M3 visual specifications.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class XiaoxingExtendedModulesUiTest {

  private static final Set<Integer> STALE_PURPLE_COLORS =
      new HashSet<>(
          Arrays.asList(
              0xFF6750A4,
              0xFFD0BCFF,
              0xFFEADDFF,
              0xFF4F378B,
              0xFF381E72,
              0xFF21005D,
              0xFF6200EE,
              0xFF3700B3,
              0xFFBB86FC));

  private Context appContext;

  @Before
  public void setUp() {
    appContext = RuntimeEnvironment.getApplication();
    resetState();
  }

  @After
  public void tearDown() {
    deleteLedgerFiles();
    clearPrefs();
  }

  private void deleteLedgerFiles() {
    File dbFile = appContext.getDatabasePath("ledger.db");
    appContext.deleteDatabase("ledger.db");
    if (dbFile != null) {
      new File(dbFile.getPath() + "-wal").delete();
      new File(dbFile.getPath() + "-shm").delete();
      new File(dbFile.getPath() + "-journal").delete();
    }
  }

  private void clearPrefs() {
    appContext.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("book_prefs", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("currency_settings", Context.MODE_PRIVATE).edit().clear().commit();
  }

  private void resetState() {
    deleteLedgerFiles();
    clearPrefs();
    try (Ledger init = new Ledger(appContext)) {
      init.getWritableDatabase();
    }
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

  private static <T extends View> List<T> findAll(View root, Class<T> type) {
    List<T> out = new ArrayList<>();
    collectViews(root, type, out);
    return out;
  }

  private static <T extends View> void collectViews(View v, Class<T> type, List<T> out) {
    if (type.isInstance(v)) out.add(type.cast(v));
    if (v instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) {
        collectViews(group.getChildAt(i), type, out);
      }
    }
  }

  private static TextView findTextView(View root, String exactText) {
    for (TextView tv : findAll(root, TextView.class)) {
      if (exactText.contentEquals(tv.getText())) return tv;
    }
    return null;
  }

  private static TextView findTextViewContaining(View root, String substring) {
    for (TextView tv : findAll(root, TextView.class)) {
      CharSequence text = tv.getText();
      if (text != null && text.toString().contains(substring)) return tv;
    }
    return null;
  }

  private static View findByDescription(View root, String description) {
    CharSequence cd = root.getContentDescription();
    if (cd != null && description.equals(cd.toString())) return root;
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = findByDescription(group.getChildAt(i), description);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static void assertCornersDp(
      View view, float density, float tl, float tr, float br, float bl) {
    assertTrue(
        "Expected GradientDrawable background on " + view.getClass().getSimpleName(),
        view.getBackground() instanceof GradientDrawable);
    GradientDrawable gd = (GradientDrawable) view.getBackground();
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

  private static void assertUniformCornerDp(View view, float density, float radiusDp) {
    assertTrue(
        "Expected GradientDrawable background on " + view.getClass().getSimpleName(),
        view.getBackground() instanceof GradientDrawable);
    GradientDrawable gd = (GradientDrawable) view.getBackground();
    assertEquals(radiusDp * density, gd.getCornerRadius(), 0.5f);
  }

  private static int backgroundColorOf(View view) {
    Drawable bg = view.getBackground();
    if (bg instanceof ColorDrawable) {
      return ((ColorDrawable) bg).getColor();
    }
    if (bg instanceof GradientDrawable) {
      ColorStateList csl = ((GradientDrawable) bg).getColor();
      assertNotNull("GradientDrawable missing solid color", csl);
      return csl.getDefaultColor();
    }
    fail("Unexpected background drawable: " + bg);
    return 0;
  }

  private static void assertToolbar56dp(
      Activity activity, View root, String expectedTitle, String backDesc) {
    TextView heading = findTextView(root, expectedTitle);
    assertNotNull("Missing toolbar title: " + expectedTitle, heading);
    assertEquals(dp(activity, 56), heading.getLayoutParams().height);
    View backBtn = findByDescription(root, backDesc);
    assertNotNull("Missing back button with description: " + backDesc, backBtn);
    assertEquals(dp(activity, 56), backBtn.getLayoutParams().width);
    assertEquals(dp(activity, 56), backBtn.getLayoutParams().height);
  }

  private static void assertNoPurpleColors(View root) {
    assertNotPurple("View background", root.getBackground());
    ColorStateList bgTint = root.getBackgroundTintList();
    if (bgTint != null) {
      assertFalse(
          "Stale purple backgroundTintList found: " + Integer.toHexString(bgTint.getDefaultColor()),
          STALE_PURPLE_COLORS.contains(bgTint.getDefaultColor()));
    }
    if (root instanceof TextView) {
      int textColor = ((TextView) root).getCurrentTextColor();
      assertFalse(
          "Stale purple text color found: " + Integer.toHexString(textColor),
          STALE_PURPLE_COLORS.contains(textColor));
    }
    if (root instanceof ImageView) {
      ColorStateList imgTint = ((ImageView) root).getImageTintList();
      if (imgTint != null) {
        assertFalse(
            "Stale purple imageTintList found: " + Integer.toHexString(imgTint.getDefaultColor()),
            STALE_PURPLE_COLORS.contains(imgTint.getDefaultColor()));
      }
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        assertNoPurpleColors(group.getChildAt(i));
      }
    }
  }

  private static void assertNotPurple(String label, Drawable drawable) {
    if (drawable instanceof ColorDrawable) {
      int c = ((ColorDrawable) drawable).getColor();
      assertFalse(
          label + " has stale purple ColorDrawable: " + Integer.toHexString(c),
          STALE_PURPLE_COLORS.contains(c));
    } else if (drawable instanceof GradientDrawable) {
      ColorStateList csl = ((GradientDrawable) drawable).getColor();
      if (csl != null) {
        int c = csl.getDefaultColor();
        assertFalse(
            label + " has stale purple GradientDrawable: " + Integer.toHexString(c),
            STALE_PURPLE_COLORS.contains(c));
      }
    }
  }

  private static void insertAccount(
      SQLiteDatabase db,
      String id,
      String name,
      String group,
      String type,
      String balance,
      int sortOrder) {
    AccountProfiles.ensure(db);
    db.beginTransaction();
    try {
      ContentValues v = new ContentValues();
      v.put("id", id);
      v.put("name", name);
      v.put("account_group", group);
      v.put("bank", "招商银行");
      v.put("icon", "");
      v.put("balance", balance);
      v.put("sort_order", sortOrder);
      db.insertOrThrow("asset_accounts", null, v);
      AccountProfiles.save(db, AccountProfiles.values(id, type, "", "CNY"));
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }
  }

  private static void seedReadyCreditAccount(Context context, String accountId) {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountOverviewController.initTables(db);
      insertAccount(db, accountId, "招行信用卡", "信用账户", "credit", "0.00", 0);

      long anchorAt = System.currentTimeMillis() - 3600_000L;
      String zone = ZoneId.systemDefault().getId();

      CreditOpening.ensure(db);
      ContentValues opening = new ContentValues();
      opening.put("account_id", accountId);
      opening.put("anchor_at", anchorAt);
      opening.put("billed_unpaid", "0.00");
      opening.put("unbilled", "0.00");
      opening.put("overpayment", "0.00");
      opening.put("balance_snapshot", "0.00");
      opening.put("bills_snapshot", "[]");
      db.insertOrThrow("credit_opening_anchors", null, opening);

      CreditPolicy.ensure(db);
      ContentValues policy = new ContentValues();
      policy.put("account_id", accountId);
      policy.put("created_at", anchorAt);
      policy.put("anchor_at", anchorAt);
      policy.put("billing_day", 10);
      policy.put("same_day", 1);
      policy.put("repay_mode", "fixed");
      policy.put("repay_value", 28);
      policy.put("zone", zone);
      policy.put("allocation", "oldest_billed_then_unbilled");
      policy.put("policy_version", 1);
      db.insertOrThrow("credit_cycle_policies", null, policy);
    }
  }

  @Test
  public void calendarActivityUsesXiaoxingTokensSegmentedContainerAndLottieEmptyState() {
    verifyCalendarForTheme(false);
    resetState();
    verifyCalendarForTheme(true);
  }

  private void verifyCalendarForTheme(boolean night) {
    setThemeMode(night);
    int expectedBg = night ? 0xFF101418 : 0xFFF8F9FF;
    int expectedSurface = night ? 0xFF191C20 : 0xFFF2F3F9;
    int expectedPrimaryContainer = night ? 0xFF184974 : 0xFFD1E4FF;
    int expectedOnPrimaryContainer = night ? 0xFFD1E4FF : 0xFF184974;

    Intent intent =
        new Intent(appContext, CalendarActivity.class).putExtra("monthShift", -1);
    CalendarActivity activity = Robolectric.buildActivity(CalendarActivity.class, intent).setup().get();
    try {
      float density = activity.getResources().getDisplayMetrics().density;
      ViewGroup content = activity.findViewById(android.R.id.content);
      View root = content.getChildAt(0);

      assertEquals(expectedBg, activity.getWindow().getStatusBarColor());
      assertEquals(expectedBg, activity.getWindow().getNavigationBarColor());
      assertEquals(expectedBg, backgroundColorOf(root));

      assertToolbar56dp(activity, root, "收支日历", "返回");

      // "今" chip/pill is shown when viewing non-today month/day
      TextView todayChip = findTextView(root, "今");
      assertNotNull("Expected '今' pill in toolbar when monthShift != 0", todayChip);
      assertEquals("回到今天", todayChip.getContentDescription());
      assertEquals(dp(activity, 32), todayChip.getLayoutParams().height);
      assertEquals(dp(activity, 32), todayChip.getLayoutParams().width);
      assertEquals(expectedPrimaryContainer, backgroundColorOf(todayChip));
      assertEquals(expectedOnPrimaryContainer, todayChip.getCurrentTextColor());
      assertUniformCornerDp(todayChip, density, 16f);

      // Segmented calendar card container & daily summary container
      TextView monthInfo = findTextViewContaining(root, "月收入 ¥");
      assertNotNull(monthInfo);
      View calendarCard = (View) monthInfo.getParent();
      assertEquals(expectedSurface, backgroundColorOf(calendarCard));
      assertCornersDp(calendarCard, density, 16f, 16f, 16f, 16f);

      TextView daySummaryTitle = findTextViewContaining(root, " · 共 0 笔");
      assertNotNull(daySummaryTitle);
      View summaryCard = (View) daySummaryTitle.getParent();
      assertEquals(expectedSurface, backgroundColorOf(summaryCard));
      assertCornersDp(summaryCard, density, 16f, 16f, 16f, 16f);

      // Centered LottieAnimationView empty state when selected day has no bills
      List<LottieAnimationView> lotties = findAll(root, LottieAnimationView.class);
      assertEquals(1, lotties.size());
      LottieAnimationView lottie = lotties.get(0);
      assertEquals(View.VISIBLE, lottie.getVisibility());
      assertEquals(dp(activity, 140), lottie.getLayoutParams().width);
      assertEquals(dp(activity, 140), lottie.getLayoutParams().height);
      LinearLayout emptyContainer = (LinearLayout) lottie.getParent();
      assertEquals(
          Gravity.CENTER_HORIZONTAL,
          emptyContainer.getGravity() & Gravity.HORIZONTAL_GRAVITY_MASK);
      TextView emptyMsg = findTextView(root, "当日暂无符合条件的账单");
      assertNotNull(emptyMsg);
      assertEquals(Gravity.CENTER_HORIZONTAL, emptyMsg.getGravity() & Gravity.HORIZONTAL_GRAVITY_MASK);

      assertNoPurpleColors(root);

      // Clicking "今" returns to today and hides the "今" chip
      todayChip.performClick();
      View refreshedRoot = content.getChildAt(0);
      assertNull("Expected '今' chip to hide once today is selected", findTextView(refreshedRoot, "今"));
      assertFalse(findAll(refreshedRoot, LottieAnimationView.class).isEmpty());
    } finally {
      activity.finish();
    }
  }

  @Test
  public void recurringCreditAndAnnualFeeUsePrimaryFabAndLottie() {
    verifyExtendedFabActivitiesForTheme(false);
    resetState();
    verifyExtendedFabActivitiesForTheme(true);
  }

  private void verifyExtendedFabActivitiesForTheme(boolean night) {
    setThemeMode(night);
    final String creditAccountId = "acc_credit_ui";
    seedReadyCreditAccount(appContext, creditAccountId);

    int expectedBg = night ? 0xFF101418 : 0xFFF8F9FF;
    int expectedSurface = night ? 0xFF191C20 : 0xFFF2F3F9;
    int expectedPrimaryContainer = night ? 0xFF184974 : 0xFFD1E4FF;
    int expectedOnPrimaryContainer = night ? 0xFFD1E4FF : 0xFF184974;

    // 1. RecurringActivity
    verifyFabActivity(
        RecurringActivity.class,
        new Intent(appContext, RecurringActivity.class),
        "周期记账",
        "创建任务",
        "暂无进行中任务",
        expectedBg,
        expectedPrimaryContainer,
        expectedOnPrimaryContainer,
        true);

    // 2. InstallmentsActivity
    verifyFabActivity(
        InstallmentsActivity.class,
        new Intent(appContext, InstallmentsActivity.class),
        "分期管理",
        "新增分期",
        "暂无分期计划",
        expectedBg,
        expectedPrimaryContainer,
        expectedOnPrimaryContainer,
        true);

    // 3. CreditInstallmentsActivity
    verifyFabActivity(
        CreditInstallmentsActivity.class,
        new Intent(appContext, CreditInstallmentsActivity.class).putExtra("account_id", creditAccountId),
        "信用分期",
        "新建分期",
        "暂无信用分期",
        expectedBg,
        expectedPrimaryContainer,
        expectedOnPrimaryContainer,
        true);

    // 4. CreditStatementsActivity (statement engine creates opening_billed + current cycle buckets)
    CreditStatementsActivity statements =
        verifyFabActivity(
            CreditStatementsActivity.class,
            new Intent(appContext, CreditStatementsActivity.class).putExtra("account_id", creditAccountId),
            "信用账期",
            "信用还款",
            null,
            expectedBg,
            expectedPrimaryContainer,
            expectedOnPrimaryContainer,
            false);
    try {
      float density = statements.getResources().getDisplayMetrics().density;
      View root = ((ViewGroup) statements.findViewById(android.R.id.content)).getChildAt(0);
      TextView heroLabel = findTextView(root, "账户当前账内余额");
      assertNotNull(heroLabel);
      View heroCard = (View) heroLabel.getParent();
      assertEquals(expectedPrimaryContainer, backgroundColorOf(heroCard));
      assertCornersDp(heroCard, density, 16f, 16f, 16f, 16f);

      TextView billedLabel = findTextView(root, "账内已出账未还");
      assertNotNull(billedLabel);
      View billedCard = (View) billedLabel.getParent().getParent();
      assertEquals(expectedSurface, backgroundColorOf(billedCard));
      assertCornersDp(billedCard, density, 16f, 16f, 4f, 4f);

      TextView openingBucket = findTextView(root, "开账前已出账合计");
      assertNotNull(openingBucket);
      View bucketCard = (View) openingBucket.getParent().getParent();
      assertEquals(expectedSurface, backgroundColorOf(bucketCard));
      assertCornersDp(bucketCard, density, 4f, 4f, 4f, 4f);
    } finally {
      statements.finish();
    }

    // 5. AnnualFeeActivity
    verifyFabActivity(
        AnnualFeeActivity.class,
        new Intent(appContext, AnnualFeeActivity.class).putExtra("account_id", creditAccountId),
        "年费达标管理",
        "设置年费门槛",
        "尚未设置年费门槛",
        expectedBg,
        expectedPrimaryContainer,
        expectedOnPrimaryContainer,
        true);
  }

  private <T extends Activity> T verifyFabActivity(
      Class<T> clazz,
      Intent intent,
      String expectedTitle,
      String expectedFabText,
      String expectedEmptyTitle,
      int expectedBg,
      int expectedPrimaryContainer,
      int expectedOnPrimaryContainer,
      boolean finishImmediately) {
    T activity = Robolectric.buildActivity(clazz, intent).setup().get();
    boolean finished = false;
    try {
      View root = ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
      assertEquals(expectedBg, activity.getWindow().getStatusBarColor());
      assertEquals(expectedBg, backgroundColorOf(root));

      assertToolbar56dp(activity, root, expectedTitle, "返回");

      List<ExtendedFloatingActionButton> fabs = findAll(root, ExtendedFloatingActionButton.class);
      assertEquals("Expected single ExtendedFloatingActionButton in " + clazz.getSimpleName(), 1, fabs.size());
      ExtendedFloatingActionButton fab = fabs.get(0);
      assertEquals(View.VISIBLE, fab.getVisibility());
      assertEquals(expectedFabText, fab.getText().toString());
      assertNotNull(fab.getBackgroundTintList());
      assertEquals(expectedPrimaryContainer, fab.getBackgroundTintList().getDefaultColor());
      assertEquals(expectedOnPrimaryContainer, fab.getCurrentTextColor());
      assertNotNull(fab.getIconTint());
      assertEquals(expectedOnPrimaryContainer, fab.getIconTint().getDefaultColor());

      if (expectedEmptyTitle != null) {
        List<LottieAnimationView> lotties = findAll(root, LottieAnimationView.class);
        assertFalse("Expected LottieAnimationView empty state in " + clazz.getSimpleName(), lotties.isEmpty());
        LottieAnimationView lottie = lotties.get(0);
        assertEquals(View.VISIBLE, lottie.getVisibility());
        LinearLayout emptyContainer = (LinearLayout) lottie.getParent();
        assertEquals(
            Gravity.CENTER_HORIZONTAL,
            emptyContainer.getGravity() & Gravity.HORIZONTAL_GRAVITY_MASK);
        assertNotNull(findTextView(root, expectedEmptyTitle));
      }

      assertNoPurpleColors(root);
      if (finishImmediately) {
        activity.finish();
        finished = true;
      }
      return activity;
    } catch (Throwable t) {
      if (!finished) activity.finish();
      throw t;
    }
  }

  @Test
  public void assetsActivityAccountManageUsesSegmentedCardsAndXiaoxingColors() {
    verifyAssetsEntryModesForTheme(false);
    resetState();
    verifyAssetsEntryModesForTheme(true);
  }

  private void verifyAssetsEntryModesForTheme(boolean night) {
    setThemeMode(night);
    int expectedBg = night ? 0xFF101418 : 0xFFF8F9FF;
    int expectedSurface = night ? 0xFF191C20 : 0xFFF2F3F9;
    int expectedPrimaryContainer = night ? 0xFF184974 : 0xFFD1E4FF;
    int expectedOnPrimaryContainer = night ? 0xFFD1E4FF : 0xFF184974;

    // Seed 3 accounts so top/middle/bottom segmented card radii are all verified
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountOverviewController.initTables(db);
      insertAccount(db, "acc_1", "招商银行", "储蓄卡", "normal", "1200.00", 0);
      insertAccount(db, "acc_2", "工商银行", "储蓄卡", "normal", "800.00", 1);
      insertAccount(db, "acc_3", "招行信用卡", "信用账户", "credit", "-300.00", 2);
    }

    // 1. Default Overview entry mode
    AssetsActivity overview = Robolectric.buildActivity(AssetsActivity.class).setup().get();
    try {
      View root = ((ViewGroup) overview.findViewById(android.R.id.content)).getChildAt(0);
      assertEquals(expectedBg, overview.getWindow().getStatusBarColor());
      assertEquals(expectedBg, backgroundColorOf(root));

      TextView title = findTextView(root, "账户");
      assertNotNull(title);
      assertEquals(dp(overview, 56), title.getLayoutParams().height);
      View drawerBtn = findByDescription(root, "打开侧栏");
      assertNotNull(drawerBtn);
      assertEquals(dp(overview, 56), drawerBtn.getLayoutParams().width);
      assertEquals(dp(overview, 56), drawerBtn.getLayoutParams().height);

      List<AppBottomNavigation> navs = findAll(root, AppBottomNavigation.class);
      assertEquals(1, navs.size());
      assertEquals(dp(overview, 56), navs.get(0).getLayoutParams().height);

      assertNoPurpleColors(root);
    } finally {
      overview.finish();
    }

    // 2. SUBPAGE_MANAGE entry mode ("账户管理") with 3 segmented rows
    Intent manageIntent =
        new Intent(appContext, AssetsActivity.class)
            .putExtra(AssetsActivity.EXTRA_SUBPAGE, AssetsActivity.SUBPAGE_MANAGE)
            .putExtra(AssetsActivity.EXTRA_SUBPAGE_ONLY, true);
    AssetsActivity manage = Robolectric.buildActivity(AssetsActivity.class, manageIntent).setup().get();
    try {
      float density = manage.getResources().getDisplayMetrics().density;
      View root = ((ViewGroup) manage.findViewById(android.R.id.content)).getChildAt(0);
      assertEquals(expectedBg, manage.getWindow().getStatusBarColor());
      assertToolbar56dp(manage, root, "账户管理", "返回账户");

      View row0 = (View) findTextView(root, "招商银行").getParent().getParent();
      View row1 = (View) findTextView(root, "工商银行").getParent().getParent();
      View row2 = (View) findTextView(root, "招行信用卡").getParent().getParent();

      assertEquals(expectedSurface, backgroundColorOf(row0));
      assertEquals(expectedSurface, backgroundColorOf(row1));
      assertEquals(expectedSurface, backgroundColorOf(row2));
      assertCornersDp(row0, density, 16f, 16f, 4f, 4f);
      assertCornersDp(row1, density, 4f, 4f, 4f, 4f);
      assertCornersDp(row2, density, 4f, 4f, 16f, 16f);

      assertNoPurpleColors(root);
    } finally {
      manage.finish();
    }

    // 3. SUBPAGE_DETAIL entry mode ("账户详情")
    Intent detailIntent =
        new Intent(appContext, AssetsActivity.class)
            .putExtra(AssetsActivity.EXTRA_SUBPAGE, AssetsActivity.SUBPAGE_DETAIL)
            .putExtra(AssetsActivity.EXTRA_SUBPAGE_ONLY, true)
            .putExtra(AssetsActivity.EXTRA_ACCOUNT_ID, "acc_1");
    AssetsActivity detail = Robolectric.buildActivity(AssetsActivity.class, detailIntent).setup().get();
    try {
      float density = detail.getResources().getDisplayMetrics().density;
      View root = ((ViewGroup) detail.findViewById(android.R.id.content)).getChildAt(0);
      assertToolbar56dp(detail, root, "招商银行", "返回");

      TextView balLabel = findTextView(root, "已入账余额");
      assertNotNull(balLabel);
      View heroCard = (View) balLabel.getParent();
      assertEquals(expectedPrimaryContainer, backgroundColorOf(heroCard));
      assertUniformCornerDp(heroCard, density, 24f);

      TextView groupTitle = findTextView(root, "分组  储蓄卡");
      assertNotNull(groupTitle);
      View infoCard = (View) groupTitle.getParent();
      assertEquals(expectedSurface, backgroundColorOf(infoCard));
      assertCornersDp(infoCard, density, 16f, 16f, 4f, 4f);

      assertFalse(findAll(root, LottieAnimationView.class).isEmpty());
      assertNoPurpleColors(root);
    } finally {
      detail.finish();
    }

    // 4. SUBPAGE_CHART entry mode ("资产报表")
    Intent chartIntent =
        new Intent(appContext, AssetsActivity.class)
            .putExtra(AssetsActivity.EXTRA_SUBPAGE, AssetsActivity.SUBPAGE_CHART)
            .putExtra(AssetsActivity.EXTRA_SUBPAGE_ONLY, true);
    AssetsActivity chart = Robolectric.buildActivity(AssetsActivity.class, chartIntent).setup().get();
    try {
      float density = chart.getResources().getDisplayMetrics().density;
      View root = ((ViewGroup) chart.findViewById(android.R.id.content)).getChildAt(0);
      assertToolbar56dp(chart, root, "资产报表", "返回账户");

      View assetCard = (View) findTextView(root, "资产构成").getParent();
      View debtCard = (View) findTextView(root, "负债构成").getParent();
      View historyCard = (View) findTextView(root, "资产趋势与分布").getParent();
      assertEquals(expectedSurface, backgroundColorOf(assetCard));
      assertEquals(expectedSurface, backgroundColorOf(debtCard));
      assertEquals(expectedSurface, backgroundColorOf(historyCard));
      assertCornersDp(assetCard, density, 16f, 16f, 16f, 16f);
      assertCornersDp(debtCard, density, 16f, 16f, 16f, 16f);
      assertCornersDp(historyCard, density, 16f, 16f, 16f, 16f);

      assertNoPurpleColors(root);
    } finally {
      chart.finish();
    }

    // 5. SUBPAGE_MANAGEMENT entry mode ("预算与周期")
    Intent mgmtIntent =
        new Intent(appContext, AssetsActivity.class)
            .putExtra(AssetsActivity.EXTRA_SUBPAGE, AssetsActivity.SUBPAGE_MANAGEMENT)
            .putExtra(AssetsActivity.EXTRA_SUBPAGE_ONLY, true);
    AssetsActivity mgmt = Robolectric.buildActivity(AssetsActivity.class, mgmtIntent).setup().get();
    try {
      float density = mgmt.getResources().getDisplayMetrics().density;
      View root = ((ViewGroup) mgmt.findViewById(android.R.id.content)).getChildAt(0);
      assertToolbar56dp(mgmt, root, "预算与周期", "返回账户");

      View installmentsCard = (View) findTextView(root, "分期管理").getParent();
      View recurringCard = (View) findTextView(root, "周期记账").getParent();
      assertEquals(expectedSurface, backgroundColorOf(installmentsCard));
      assertEquals(expectedSurface, backgroundColorOf(recurringCard));
      assertCornersDp(installmentsCard, density, 16f, 16f, 4f, 4f);
      assertCornersDp(recurringCard, density, 4f, 4f, 16f, 16f);

      TextView createPill = findTextView(root, "创建");
      assertNotNull(createPill);
      assertEquals(dp(mgmt, 32), createPill.getLayoutParams().height);
      assertEquals(expectedPrimaryContainer, backgroundColorOf(createPill));
      assertEquals(expectedOnPrimaryContainer, createPill.getCurrentTextColor());

      assertNotNull(findTextViewContaining(root, "尚未设置本月预算与目标，点击管理或创建"));
      assertNoPurpleColors(root);
    } finally {
      mgmt.finish();
    }

    // 6. SUBPAGE_MANAGE empty state (0 accounts) shows Lottie + primaryContainer CTA pill
    resetState();
    setThemeMode(night);
    AssetsActivity emptyManage =
        Robolectric.buildActivity(AssetsActivity.class, manageIntent).setup().get();
    try {
      View root = ((ViewGroup) emptyManage.findViewById(android.R.id.content)).getChildAt(0);
      assertToolbar56dp(emptyManage, root, "账户管理", "返回账户");
      List<LottieAnimationView> lotties = findAll(root, LottieAnimationView.class);
      assertEquals(1, lotties.size());
      assertEquals(View.VISIBLE, lotties.get(0).getVisibility());

      TextView addPill = findTextView(root, "新增账户");
      assertNotNull(addPill);
      assertEquals(dp(emptyManage, 32), addPill.getLayoutParams().height);
      assertEquals(expectedPrimaryContainer, backgroundColorOf(addPill));
      assertEquals(expectedOnPrimaryContainer, addPill.getCurrentTextColor());
      assertNoPurpleColors(root);
    } finally {
      emptyManage.finish();
    }
  }
}
