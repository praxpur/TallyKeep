package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager.widget.ViewPager;
import androidx.viewpager2.widget.ViewPager2;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

/**
 * Robolectric UI pixel-alignment test verifying ManualEntry, CategoryPicker, and MainActivity
 * Home/Report UI parity against Xiaoxing Accounting 4.0.8.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class XiaoxingManualEntryUiTest {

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
    appContext.getSharedPreferences(ActionBarOrder.PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .clear()
        .commit();
    appContext.getSharedPreferences("home_customization", Context.MODE_PRIVATE)
        .edit()
        .clear()
        .commit();
  }

  private void resetState() {
    deleteLedgerFiles();
    clearPrefs();
    try (Ledger init = new Ledger(appContext)) {
      init.getWritableDatabase();
    }
  }

  private Context configuredContext(boolean night) {
    Configuration config = new Configuration(appContext.getResources().getConfiguration());
    config.uiMode =
        (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
            | (night ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
    Context localized = appContext.createConfigurationContext(config);
    return new ContextThemeWrapper(localized, R.style.AppTheme);
  }

  private static int dp(Context context, int value) {
    return Math.round(value * context.getResources().getDisplayMetrics().density);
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

  private static <T extends View> T findFirst(View root, Class<T> type) {
    List<T> list = findAll(root, type);
    return list.isEmpty() ? null : list.get(0);
  }

  private static TextView findTextView(View root, String exactText) {
    for (TextView tv : findAll(root, TextView.class)) {
      if (exactText.contentEquals(tv.getText())) return tv;
    }
    return null;
  }

  private static List<TextView> findAllTextViews(View root, String exactText) {
    List<TextView> out = new ArrayList<>();
    for (TextView tv : findAll(root, TextView.class)) {
      if (exactText.contentEquals(tv.getText())) out.add(tv);
    }
    return out;
  }

  private static View findByDescription(View root, String description) {
    if (root.getContentDescription() != null
        && description.contentEquals(root.getContentDescription())) {
      return root;
    }
    if (root instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) root;
      for (int i = 0; i < g.getChildCount(); i++) {
        View found = findByDescription(g.getChildAt(i), description);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static int extractRippleGradientFillColor(Drawable background) {
    assertTrue("Expected RippleDrawable background", background instanceof RippleDrawable);
    RippleDrawable ripple = (RippleDrawable) background;
    Drawable content = ripple.getDrawable(0);
    if (content instanceof InsetDrawable) {
      content = ((InsetDrawable) content).getDrawable();
    }
    assertTrue("Expected GradientDrawable fill layer", content instanceof GradientDrawable);
    GradientDrawable gd = (GradientDrawable) content;
    assertNotNull("Expected ColorStateList on GradientDrawable", gd.getColor());
    return gd.getColor().getDefaultColor();
  }

  private static void measureAndLayout(View root, int widthPx, int heightPx) {
    root.measure(
        View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY));
    root.layout(0, 0, widthPx, heightPx);
  }

  @Test
  public void manualEntryUses4x3PillPagerChipsAndPrimaryKeys() {
    verifyManualEntryForTheme(false);
    resetState();
    verifyManualEntryForTheme(true);
    resetState();
    verifyCategoryPillPagerStandalone();
  }

  private void verifyManualEntryForTheme(boolean night) {
    appContext
        .getSharedPreferences("appearance", Context.MODE_PRIVATE)
        .edit()
        .putInt("theme", night ? 2 : 1)
        .commit();

    ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).setup();
    MainActivity activity = controller.get();
    Dialog dialog = null;
    try {
      ManualEntry.show(activity, null);
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      dialog = ShadowDialog.getLatestDialog();
      assertNotNull("ManualEntry dialog should be shown", dialog);
      assertTrue("ManualEntry dialog should be showing", dialog.isShowing());

      View decor = dialog.getWindow().getDecorView();
      measureAndLayout(decor, 1080, 1920);
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      int expectedPrimaryContainer = night ? 0xFF184974 : 0xFFD1E4FF;
      int expectedOnPrimaryContainer = night ? 0xFFD1E4FF : 0xFF001D35;
      int expectedDividerColor = night ? 0xFF2F3237 : 0xFFE5E5E5;
      int expectedActivePillColor = night ? 0xFFA0CAFD : 0xFF35618E;

      // 1. "再记" and "保存" keys in numeric keyboard use primaryContainer
      TextView againKey = findTextView(decor, "再记");
      TextView saveKey = findTextView(decor, "保存");
      assertNotNull("Numeric keyboard should contain 再记 key", againKey);
      assertNotNull("Numeric keyboard should contain 保存 key", saveKey);
      assertSame("再记 and 保存 should share the right keyboard column", againKey.getParent(), saveKey.getParent());
      assertEquals(expectedPrimaryContainer, extractRippleGradientFillColor(againKey.getBackground()));
      assertEquals(expectedPrimaryContainer, extractRippleGradientFillColor(saveKey.getBackground()));
      assertEquals(expectedOnPrimaryContainer, againKey.getCurrentTextColor());
      assertEquals(expectedOnPrimaryContainer, saveKey.getCurrentTextColor());
      assertEquals(1f, ((LinearLayout.LayoutParams) againKey.getLayoutParams()).weight, 0.01f);
      assertEquals(2f, ((LinearLayout.LayoutParams) saveKey.getLayoutParams()).weight, 0.01f);

      // 2. Category title renders at 20sp
      ImageView categoryIcon = null;
      for (ImageView iv : findAll(decor, ImageView.class)) {
        if ("餐饮".contentEquals(iv.getContentDescription())) {
          categoryIcon = iv;
          break;
        }
      }
      assertNotNull("Category icon with contentDescription 餐饮 should exist", categoryIcon);
      LinearLayout typeBox = (LinearLayout) categoryIcon.getParent();
      TextView categoryTitle = findTextView(typeBox, "餐饮");
      assertNotNull("Category title should display 餐饮", categoryTitle);
      assertEquals(20f, textSizeSp(categoryTitle), 0.05f);
      assertNotNull(
          "Category title should have trailing dropdown/chevron indicator drawable",
          categoryTitle.getCompoundDrawablesRelative()[2]);

      // 3. Account button displays no trailing ›
      TextView accountLabel = findTextView(decor, "付款账户");
      assertNotNull(accountLabel);
      LinearLayout accountRow = (LinearLayout) accountLabel.getParent();
      TextView accountButton = findTextView(accountRow, "不关联账户");
      assertNotNull("Account button should display 不关联账户", accountButton);
      assertFalse(accountButton.getText().toString().contains("›"));
      assertNull(accountButton.getCompoundDrawablesRelative()[2]);
      assertNull(accountButton.getCompoundDrawables()[2]);
      for (TextView tv : findAll(accountRow, TextView.class)) {
        assertFalse("Account row must not show trailing ›", tv.getText().toString().contains("›"));
      }

      // 4. 4x3 Category pill pager inside ManualEntry
      ViewPager2 pillPager = findFirst(decor, ViewPager2.class);
      assertNotNull("ManualEntry should contain ViewPager2 pill category pager", pillPager);
      RecyclerView pillRv = findFirst(pillPager, RecyclerView.class);
      assertNotNull(pillRv);
      measureAndLayout(pillPager, 1080, dp(activity, 140));
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertTrue("Pill pager should bind at least one page", pillRv.getChildCount() > 0);
      LinearLayout page = (LinearLayout) pillRv.getChildAt(0);
      assertEquals(3, page.getChildCount());
      LinearLayout firstPillRow = (LinearLayout) page.getChildAt(0);
      assertEquals("Pill grid row should have 4 columns", 4, firstPillRow.getChildCount());
      TextView activePill = findTextView(firstPillRow, "餐饮");
      assertNotNull("First pill should be selected category 餐饮", activePill);
      assertEquals(expectedActivePillColor, extractRippleGradientFillColor(activePill.getBackground()));

      // 5. Dual chip rows (chips & chips2) at 32dp height / 13sp
      TextView chipRow1Sample = findTextView(decor, "常用备注");
      TextView chipRow2Sample = findTextView(decor, "成员");
      assertNotNull(chipRow1Sample);
      assertNotNull(chipRow2Sample);
      LinearLayout chips = (LinearLayout) chipRow1Sample.getParent();
      LinearLayout chips2 = (LinearLayout) chipRow2Sample.getParent();
      assertNotSame("chips and chips2 should be distinct rows", chips, chips2);
      assertTrue(chips.getParent() instanceof HorizontalScrollView);
      assertTrue(chips2.getParent() instanceof HorizontalScrollView);
      assertEquals(View.VISIBLE, ((View) chips.getParent()).getVisibility());
      assertEquals(View.VISIBLE, ((View) chips2.getParent()).getVisibility());
      assertEquals(5, chips.getChildCount());
      assertTrue("chips2 should contain remaining action chips", chips2.getChildCount() >= 4);

      int expectedChipHeight = dp(activity, 32);
      for (LinearLayout row : new LinearLayout[] {chips, chips2}) {
        for (int i = 0; i < row.getChildCount(); i++) {
          View child = row.getChildAt(i);
          assertTrue(child instanceof TextView);
          TextView chipTv = (TextView) child;
          assertEquals(expectedChipHeight, chipTv.getLayoutParams().height);
          assertEquals(expectedChipHeight, chipTv.getMinHeight());
          assertEquals(13f, textSizeSp(chipTv), 0.05f);
        }
      }

      // 6. Camera attachment button + top/bottom divider structure
      View cameraIcon = findByDescription(decor, "添加照片");
      assertNotNull("Camera attachment icon should exist", cameraIcon);
      assertTrue(cameraIcon.getParent() instanceof FrameLayout);
      FrameLayout cameraBox = (FrameLayout) cameraIcon.getParent();
      assertEquals(dp(activity, 56), cameraBox.getLayoutParams().width);
      assertEquals(dp(activity, 54), cameraBox.getLayoutParams().height);
      assertTrue(cameraBox.getParent() instanceof LinearLayout);
      LinearLayout remarkRow = (LinearLayout) cameraBox.getParent();
      assertNotNull("Remark EditText should be sibling of cameraBox", findFirst(remarkRow, EditText.class));

      LinearLayout content = (LinearLayout) remarkRow.getParent();
      int remarkIdx = content.indexOfChild(remarkRow);
      assertTrue("Divider above remark row should exist", remarkIdx > 0);
      assertTrue("Divider below remark row should exist", remarkIdx + 1 < content.getChildCount());
      View topDivider = content.getChildAt(remarkIdx - 1);
      View bottomDivider = content.getChildAt(remarkIdx + 1);
      assertFalse(topDivider instanceof ViewGroup);
      assertFalse(bottomDivider instanceof ViewGroup);
      assertTrue(topDivider.getBackground() instanceof ColorDrawable);
      assertTrue(bottomDivider.getBackground() instanceof ColorDrawable);
      assertEquals(expectedDividerColor, ((ColorDrawable) topDivider.getBackground()).getColor());
      assertEquals(expectedDividerColor, ((ColorDrawable) bottomDivider.getBackground()).getColor());
    } finally {
      if (dialog != null && dialog.isShowing()) {
        dialog.dismiss();
      }
      controller.pause().stop().destroy();
    }
  }

  private void verifyCategoryPillPagerStandalone() {
    Context day = configuredContext(false);
    List<CategoryStore.Category> expenses = new ArrayList<>();
    try (Ledger ledger = new Ledger(appContext)) {
      for (CategoryStore.Category cat : CategoryStore.all(ledger.getReadableDatabase())) {
        if (cat.matchesDirection("expenses")) {
          expenses.add(cat);
        }
      }
    }
    assertTrue("Need at least 12 expense categories for 4x3 grid", expenses.size() >= 12);

    View pillPagerRoot =
        CategoryPicker.createPillCategoryPager(day, expenses, "meals", 4, 3, null);
    measureAndLayout(pillPagerRoot, 1080, dp(day, 160));
    Shadows.shadowOf(Looper.getMainLooper()).idle();

    ViewPager2 pager = findFirst(pillPagerRoot, ViewPager2.class);
    assertNotNull(pager);
    RecyclerView rv = findFirst(pager, RecyclerView.class);
    assertNotNull(rv);
    assertTrue(rv.getChildCount() > 0);

    LinearLayout page = (LinearLayout) rv.getChildAt(0);
    assertEquals(3, page.getChildCount());
    for (int r = 0; r < 3; r++) {
      LinearLayout row = (LinearLayout) page.getChildAt(r);
      assertEquals("Each pill row should have 4 columns", 4, row.getChildCount());
    }

    TextView activePill = findTextView(page, "餐饮");
    assertNotNull(activePill);
    assertEquals(0xFF35618E, extractRippleGradientFillColor(activePill.getBackground()));
    assertEquals(0xFFFFFFFF, activePill.getCurrentTextColor());
    assertEquals(13f, textSizeSp(activePill), 0.05f);

    TextView inactivePill = findTextView(page, "零食");
    assertNotNull(inactivePill);
    assertEquals(0xFFECEEF4, extractRippleGradientFillColor(inactivePill.getBackground()));
    assertEquals(0xFF191C20, inactivePill.getCurrentTextColor());
  }

  @Test
  public void homeHidesEmptyTodayCardAndCompactsReportMonthPill()
      throws Exception {
    Calendar today = Calendar.getInstance();
    Calendar historical = (Calendar) today.clone();
    if (today.get(Calendar.DAY_OF_MONTH) > 1) {
      historical.add(Calendar.DAY_OF_MONTH, -1);
      historical.set(Calendar.HOUR_OF_DAY, 12);
      historical.set(Calendar.MINUTE, 30);
    } else {
      // On the 1st day of a month, move back 1ms before today 00:00? Wait: MainActivity queries
      // current month [first, next). Keep historical bill in current month only when day > 1;
      // otherwise yesterday falls in previous month. In practice day > 1 on normal calendar days.
      historical.add(Calendar.DAY_OF_MONTH, -1);
      historical.set(Calendar.HOUR_OF_DAY, 12);
      historical.set(Calendar.MINUTE, 30);
    }
    historical.set(Calendar.SECOND, 0);
    historical.set(Calendar.MILLISECOND, 0);

    JSONObject bill = new JSONObject();
    bill.put("billId", "hist-yesterday-1");
    bill.put("transactionType", "expenses");
    bill.put("amount", "48.50");
    bill.put("transactionTime", historical.getTimeInMillis());
    bill.put("category", "meals");
    bill.put("merchant_name", "昨日午餐");
    bill.put("isDuplicate", false);
    bill.put("bookId", BookStore.DEFAULT_BOOK_ID);

    try (Ledger ledger = new Ledger(appContext)) {
      ledger.insertManualBill(bill);
    }

    ActivityController<MainActivity> controller =
        Robolectric.buildActivity(MainActivity.class).setup();
    MainActivity activity = controller.get();
    try {
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      View contentRoot = activity.findViewById(android.R.id.content);
      ViewPager viewPager = findFirst(contentRoot, ViewPager.class);
      assertNotNull(viewPager);
      assertEquals(0, viewPager.getCurrentItem());

      View homeTab = viewPager.getChildAt(0);
      assertNotNull(homeTab);

      if (historical.get(Calendar.MONTH) == today.get(Calendar.MONTH)) {
        // Historical bill is visible on Home
        assertNotNull("Historical yesterday bill should render on Home", findTextView(homeTab, "昨日午餐"));

        // Detached empty today calendar summary card ("收 0.00" / "支 0.00") must be hidden
        assertNull("Empty today card '收' label must not render when only historical bills exist",
            findTextView(homeTab, "收"));
        assertNull("Empty today card '支' label must not render when only historical bills exist",
            findTextView(homeTab, "支"));
        for (View v : findAll(homeTab, View.class)) {
          CharSequence desc = v.getContentDescription();
          if (desc != null) {
            assertFalse(
                "Detached today calendar card must not be present",
                desc.toString().endsWith("，点击查看日历"));
          }
        }

        // "更多明细" uses 14sp
        TextView moreDetails = findTextView(homeTab, "更多明细  ›");
        assertNotNull("Home should display 更多明细 button", moreDetails);
        assertEquals(14f, textSizeSp(moreDetails), 0.05f);
      }

      // Switch to Report tab and verify compact reportMonthView + single dot-prefixed footer status
      AppBottomNavigation nav = findFirst(contentRoot, AppBottomNavigation.class);
      assertNotNull(nav);
      nav.setSelectedItemId(AppBottomNavigation.REPORT);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(350, TimeUnit.MILLISECONDS);
      assertEquals(2, viewPager.getCurrentItem());

      View reportMonth = findByDescription(contentRoot, "选择月份");
      assertNotNull("Report tab should render reportMonthView", reportMonth);
      assertTrue(reportMonth instanceof TextView);
      TextView reportMonthView = (TextView) reportMonth;
      String expectedMonth = new SimpleDateFormat("yyyy-MM", Locale.CHINA).format(today.getTime());
      assertEquals(expectedMonth, reportMonthView.getText().toString());

      assertTrue(reportMonthView.getLayoutParams() instanceof LinearLayout.LayoutParams);
      LinearLayout.LayoutParams monthLp =
          (LinearLayout.LayoutParams) reportMonthView.getLayoutParams();
      assertEquals(
          "reportMonthView width must be wrap_content",
          ViewGroup.LayoutParams.WRAP_CONTENT,
          monthLp.width);
      assertEquals("reportMonthView must not use layout_weight=1", 0f, monthLp.weight, 0.001f);
      assertEquals(dp(activity, 116), reportMonthView.getMinWidth());

      // Single dot-prefixed footer status in Report cards
      List<TextView> detailLinks = findAllTextViews(contentRoot, "排行与日收支差详情 ›");
      assertEquals("Report tab should render footer rows for expense and income cards", 2, detailLinks.size());
      for (TextView link : detailLinks) {
        assertTrue(link.getParent() instanceof LinearLayout);
        LinearLayout footerRow = (LinearLayout) link.getParent();
        assertEquals(2, footerRow.getChildCount());
        assertTrue(footerRow.getChildAt(0) instanceof LinearLayout);
        LinearLayout summaryClick = (LinearLayout) footerRow.getChildAt(0);
        assertEquals(
            "Footer status row should contain single dot + single status TextView",
            2,
            summaryClick.getChildCount());
        View dot = summaryClick.getChildAt(0);
        assertFalse(dot instanceof TextView);
        assertEquals(dp(activity, 8), dot.getLayoutParams().width);
        assertEquals(dp(activity, 8), dot.getLayoutParams().height);
        assertTrue(summaryClick.getChildAt(1) instanceof TextView);
        TextView statusText = (TextView) summaryClick.getChildAt(1);
        assertEquals(13f, textSizeSp(statusText), 0.05f);
        String text = statusText.getText().toString();
        assertTrue(
            "Unexpected footer status text: " + text,
            text.startsWith("支出 ")
                || text.startsWith("收入 ")
                || "暂无支出数据".equals(text)
                || "暂无收入数据".equals(text));
      }
    } finally {
      controller.pause().stop().destroy();
    }
  }
}
