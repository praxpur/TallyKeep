package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.airbnb.lottie.LottieAnimationView;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.navigation.NavigationBarView;
import java.util.ArrayList;
import java.util.List;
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

/** Robolectric UI pixel-parity verification against Xiaoxing Accounting 4.0.8 M3 tokens and layouts. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class XiaoxingUiAlignmentTest {

  private static final int BASELINE_M3_PURPLE = 0xFF6750A4;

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
    appContext.getSharedPreferences("common_remarks", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("currency_settings", Context.MODE_PRIVATE).edit().clear().commit();
  }

  private Context configuredContext(boolean night) {
    Configuration config = new Configuration(appContext.getResources().getConfiguration());
    config.uiMode =
        (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
            | (night ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
    Context localized = appContext.createConfigurationContext(config);
    return new ContextThemeWrapper(localized, R.style.AppTheme);
  }

  private static int resolveAttrColor(Context context, int attr) {
    TypedValue tv = new TypedValue();
    assertTrue("Failed to resolve attr " + attr, context.getTheme().resolveAttribute(attr, tv, true));
    if (tv.resourceId != 0) {
      return context.getColor(tv.resourceId);
    }
    return tv.data;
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

  private static List<TextView> findAllTextViews(View root, String exactText) {
    List<TextView> out = new ArrayList<>();
    for (TextView tv : findAll(root, TextView.class)) {
      if (exactText.contentEquals(tv.getText())) out.add(tv);
    }
    return out;
  }

  private static void assertCornersDp(View view, float density, float tl, float tr, float br, float bl) {
    assertTrue("Expected GradientDrawable background", view.getBackground() instanceof GradientDrawable);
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

  @Test
  public void xiaoxingDayAndNightColorResourcesAndAppThemeAttrsMatch() {
    Context day = configuredContext(false);
    assertEquals(0xFF35618E, day.getColor(R.color.md_theme_primary));
    assertEquals(0xFFF8F9FF, day.getColor(R.color.md_theme_background));
    assertEquals(0xFFF2F3F9, day.getColor(R.color.md_theme_surfaceContainerLow));
    assertEquals(0xFFECEEF4, day.getColor(R.color.md_theme_surfaceContainer));
    assertEquals(0xFFD1E4FF, day.getColor(R.color.md_theme_primaryContainer));
    assertEquals(0xFF0D7A5F, day.getColor(R.color.amount_green));
    assertEquals(0xFFBA1A1A, day.getColor(R.color.amount_red));
    assertEquals(0xFFF9DEDC, day.getColor(R.color.icon_bg_red));
    assertEquals(0xFFB3261E, day.getColor(R.color.icon_type_red));
    assertEquals(0xFFD6EEEB, day.getColor(R.color.icon_bg_green));
    assertEquals(0xFF006A60, day.getColor(R.color.icon_type_green));

    int dayPrimary = resolveAttrColor(day, androidx.appcompat.R.attr.colorPrimary);
    int dayPrimaryContainer =
        MaterialColors.getColor(day, com.google.android.material.R.attr.colorPrimaryContainer, -1);
    int daySurfaceContainerLow =
        MaterialColors.getColor(day, com.google.android.material.R.attr.colorSurfaceContainerLow, -1);
    assertEquals(0xFF35618E, dayPrimary);
    assertEquals(0xFFD1E4FF, dayPrimaryContainer);
    assertEquals(0xFFF2F3F9, daySurfaceContainerLow);
    assertNotEquals(BASELINE_M3_PURPLE, dayPrimary);

    Context night = configuredContext(true);
    assertEquals(0xFFA0CAFD, night.getColor(R.color.md_theme_primary));
    assertEquals(0xFF101418, night.getColor(R.color.md_theme_background));
    assertEquals(0xFF191C20, night.getColor(R.color.md_theme_surfaceContainerLow));
    assertEquals(0xFF1D2024, night.getColor(R.color.md_theme_surfaceContainer));
    assertEquals(0xFF184974, night.getColor(R.color.md_theme_primaryContainer));
    assertEquals(0xFF5DD4B1, night.getColor(R.color.amount_green));
    assertEquals(0xFFFFB4AB, night.getColor(R.color.amount_red));
    assertEquals(0xFF8C1D18, night.getColor(R.color.icon_bg_red));
    assertEquals(0xFFF2B8B5, night.getColor(R.color.icon_type_red));
    assertEquals(0xFF005049, night.getColor(R.color.icon_bg_green));
    assertEquals(0xFF4DDAC8, night.getColor(R.color.icon_type_green));

    int nightPrimary = resolveAttrColor(night, androidx.appcompat.R.attr.colorPrimary);
    int nightPrimaryContainer =
        MaterialColors.getColor(night, com.google.android.material.R.attr.colorPrimaryContainer, -1);
    int nightSurfaceContainerLow =
        MaterialColors.getColor(night, com.google.android.material.R.attr.colorSurfaceContainerLow, -1);
    assertEquals(0xFFA0CAFD, nightPrimary);
    assertEquals(0xFF184974, nightPrimaryContainer);
    assertEquals(0xFF191C20, nightSurfaceContainerLow);
    assertNotEquals(BASELINE_M3_PURPLE, nightPrimary);
  }

  @Test
  public void ledgerCardsHeaderAndHomeBillRowMatchTypographyAndColors() {
    Context day = configuredContext(false);
    View header =
        LedgerCards.monthSummary(
            day, 0xFFF2F3F9, 0xFF191C20, "¥1234.56", "¥2000.00", "¥765.44", "");
    assertTrue(header instanceof MaterialCardView);

    TextView balanceLabel = findTextView(header, "本月结余");
    TextView incomeLabel = findTextView(header, "本月收入");
    TextView expenseLabel = findTextView(header, "本月支出");
    assertNotNull(balanceLabel);
    assertNotNull(incomeLabel);
    assertNotNull(expenseLabel);
    assertEquals(12f, textSizeSp(balanceLabel), 0.01f);
    assertEquals(12f, textSizeSp(incomeLabel), 0.01f);
    assertEquals(12f, textSizeSp(expenseLabel), 0.01f);

    TextView intPart = findTextView(header, "1234");
    TextView decPart = findTextView(header, ".56");
    assertNotNull(intPart);
    assertNotNull(decPart);
    assertEquals(26f, textSizeSp(intPart), 0.01f);
    assertEquals(14f, textSizeSp(decPart), 0.01f);

    View incomeRowDay =
        LedgerCards.homeBillRow(
            day,
            0xFFF2F3F9,
            0xFF191C20,
            0xFF42474E,
            "salary",
            "工资",
            "公司发薪",
            "11-15 09:00",
            "招商银行",
            "+5000.00",
            true,
            null);
    TextView tvDate = findTextView(incomeRowDay, "11-15 09:00");
    TextView tvAccount = findTextView(incomeRowDay, "招商银行");
    TextView tvIncomeAmt = findTextView(incomeRowDay, "+5000.00");
    assertNotNull(tvDate);
    assertNotNull(tvAccount);
    assertNotNull(tvIncomeAmt);
    assertEquals(12f, textSizeSp(tvDate), 0.01f);
    assertEquals(10f, textSizeSp(tvAccount), 0.01f);
    assertEquals(0xFF0D7A5F, tvIncomeAmt.getCurrentTextColor());

    List<ImageView> incomeIcons = findAll(incomeRowDay, ImageView.class);
    assertFalse(incomeIcons.isEmpty());
    assertEquals(0xFF006A60, incomeIcons.get(0).getImageTintList().getDefaultColor());
    assertEquals(0xFFD6EEEB, ((GradientDrawable) incomeIcons.get(0).getBackground()).getColor().getDefaultColor());

    View expenseRowDay =
        LedgerCards.homeBillRow(
            day,
            0xFFF2F3F9,
            0xFF191C20,
            0xFF42474E,
            "meals",
            "餐饮",
            "午餐",
            "11-15 12:15",
            "支付宝",
            "-35.00",
            false,
            null);
    TextView tvExpenseAmtDay = findTextView(expenseRowDay, "-35.00");
    assertNotNull(tvExpenseAmtDay);
    assertEquals(0xFFBA1A1A, tvExpenseAmtDay.getCurrentTextColor());
    List<ImageView> expenseIcons = findAll(expenseRowDay, ImageView.class);
    assertEquals(0xFFB3261E, expenseIcons.get(0).getImageTintList().getDefaultColor());
    assertEquals(0xFFF9DEDC, ((GradientDrawable) expenseIcons.get(0).getBackground()).getColor().getDefaultColor());

    Context night = configuredContext(true);
    View incomeRowNight =
        LedgerCards.homeBillRow(
            night,
            0xFF191C20,
            0xFFE1E2E8,
            0xFFC3C7CF,
            "salary",
            "工资",
            "公司发薪",
            "11-15 09:00",
            "招商银行",
            "+5000.00",
            true,
            null);
    View expenseRowNight =
        LedgerCards.homeBillRow(
            night,
            0xFF191C20,
            0xFFE1E2E8,
            0xFFC3C7CF,
            "meals",
            "餐饮",
            "午餐",
            "11-15 12:15",
            "支付宝",
            "-35.00",
            false,
            null);
    assertEquals(0xFF5DD4B1, findTextView(incomeRowNight, "+5000.00").getCurrentTextColor());
    assertEquals(0xFFFFB4AB, findTextView(expenseRowNight, "-35.00").getCurrentTextColor());
  }

  @Test
  public void accountOverviewControllerMatchesPaletteSegmentedCornersSplitNetAndDropdown() {
    verifyAccountOverviewForTheme(false);
    resetState();
    verifyAccountOverviewForTheme(true);
  }

  private void verifyAccountOverviewForTheme(boolean night) {
    appContext
        .getSharedPreferences("appearance", Context.MODE_PRIVATE)
        .edit()
        .putInt("theme", night ? 2 : 1)
        .commit();

    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountOverviewController.initTables(db);
      AccountProfiles.ensure(db);
      insertAccount(db, "acc_cmb", "招商银行", "储蓄卡", "1234.56", 0);
      insertAccount(db, "acc_icbc", "工商银行", "储蓄卡", "500.00", 1);
    }

    Activity hostActivity = Robolectric.buildActivity(Activity.class).create().get();
    try {
      hostActivity.setTheme(R.style.AppTheme);
      AppearanceSettings.apply(hostActivity);

      AccountOverviewController controller =
          new AccountOverviewController(
              hostActivity,
              new AccountOverviewController.Host() {
                @Override public void onOpenDrawer() {}
                @Override public void onOpenAccountDetail(String accountId) {}
                @Override public void onOpenAccountManage() {}
                @Override public void onOpenAccountChart() {}
                @Override public void onOpenBudgetManagement() {}
                @Override public void onAccountsMutated() {}
              });
      View root = controller.view();
      controller.refresh();

      float density = hostActivity.getResources().getDisplayMetrics().density;
      int expectedBg = night ? 0xFF101418 : 0xFFF8F9FF;
      int expectedSurface = night ? 0xFF191C20 : 0xFFF2F3F9;
      int expectedInk = night ? 0xFFE1E2E8 : 0xFF191C20;

      assertEquals(expectedBg, ((ColorDrawable) root.getBackground()).getColor());

      TextView titleAccount = findTextView(root, "账户");
      assertNotNull(titleAccount);
      assertEquals(expectedInk, titleAccount.getCurrentTextColor());
      assertNotNull(
          "账户 title should display dropdown indicator drawable",
          titleAccount.getCompoundDrawablesRelative()[2]);

      TextView netLabel = findTextView(root, "净资产");
      assertNotNull(netLabel);
      assertEquals(12f, textSizeSp(netLabel), 0.01f);
      LinearLayout overlay = (LinearLayout) netLabel.getParent();
      TextView netValue = (TextView) overlay.getChildAt(1);
      assertTrue(netValue.getText() instanceof Spanned);
      Spanned spanned = (Spanned) netValue.getText();
      AbsoluteSizeSpan[] spans = spanned.getSpans(0, spanned.length(), AbsoluteSizeSpan.class);
      assertEquals(2, spans.length);
      assertEquals(26, spans[0].getSize());
      assertTrue(spans[0].getDip());
      assertEquals(14, spans[1].getSize());
      assertTrue(spans[1].getDip());

      TextView groupLabel = findTextView(root, "储蓄卡");
      assertNotNull(groupLabel);
      LinearLayout heading = (LinearLayout) groupLabel.getParent();
      LinearLayout content = (LinearLayout) heading.getParent();
      int headingIdx = content.indexOfChild(heading);
      LinearLayout rowsContainer = (LinearLayout) content.getChildAt(headingIdx + 1);

      assertEquals(View.VISIBLE, rowsContainer.getVisibility());
      assertEquals(expectedSurface, ((GradientDrawable) heading.getBackground()).getColor().getDefaultColor());
      assertCornersDp(heading, density, 16f, 16f, 4f, 4f);

      // First child row (index 1 after 2dp gap) and last child row (index 3 after 2dp gap)
      View firstChild = rowsContainer.getChildAt(1);
      View lastChild = rowsContainer.getChildAt(3);
      assertCornersDp(firstChild, density, 4f, 4f, 4f, 4f);
      assertCornersDp(lastChild, density, 4f, 4f, 16f, 16f);

      // Collapsing heading switches it to [16,16,16,16] and hides rowsContainer
      heading.performClick();
      assertEquals(View.GONE, rowsContainer.getVisibility());
      assertCornersDp(heading, density, 16f, 16f, 16f, 16f);
    } finally {
      hostActivity.finish();
    }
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
      v.put("icon", "");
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
  public void subActivitiesLaunchWithSingleAddCtaNoLegacyPurpleButtonAndLottieEmptyViews() {
    // 1. BooksActivity: cover card + single ExtendedFloatingActionButton("新建账本") + Lottie in empty trash
    BooksActivity books = Robolectric.buildActivity(BooksActivity.class).setup().get();
    try {
      View root = books.findViewById(android.R.id.content);
      assertNotNull(findTextView(root, "日常账本"));
      assertNotNull(findTextView(root, "当前使用"));
      assertFalse(findAll(root, MaterialCardView.class).isEmpty());
      List<ExtendedFloatingActionButton> bookFabs = findAll(root, ExtendedFloatingActionButton.class);
      assertEquals(1, bookFabs.size());
      assertEquals("新建账本", bookFabs.get(0).getText().toString());
      assertTrue(findAllTextViews(root, "+ 新增").isEmpty());

      TextView trashBtn = findTextView(root, "回收站");
      assertNotNull(trashBtn);
      trashBtn.performClick();
      Shadows.shadowOf(books.getMainLooper()).idle();
      AlertDialog trashDialog = (AlertDialog) ShadowDialog.getLatestDialog();
      assertNotNull(trashDialog);
      assertFalse(findAll(trashDialog.getWindow().getDecorView(), LottieAnimationView.class).isEmpty());
      trashDialog.dismiss();
    } finally {
      books.finish();
    }

    // 2. LoansActivity: single FAB("新增借贷"), no duplicate "+ 新增", Lottie empty state
    LoansActivity loans = Robolectric.buildActivity(LoansActivity.class).setup().get();
    try {
      View root = loans.findViewById(android.R.id.content);
      List<ExtendedFloatingActionButton> loanFabs = findAll(root, ExtendedFloatingActionButton.class);
      assertEquals(1, loanFabs.size());
      assertEquals("新增借贷", loanFabs.get(0).getText().toString());
      assertTrue("LoansActivity must not duplicate + 新增 button", findAllTextViews(root, "+ 新增").isEmpty());
      List<LottieAnimationView> lotties = findAll(root, LottieAnimationView.class);
      assertFalse("LoansActivity should show LottieAnimationView when empty", lotties.isEmpty());
      assertEquals(View.VISIBLE, lotties.get(0).getVisibility());
    } finally {
      loans.finish();
    }

    // 3. CurrenciesActivity: single "+ 添加", no bottom full-width purple button
    CurrenciesActivity currencies = Robolectric.buildActivity(CurrenciesActivity.class).setup().get();
    try {
      View root = currencies.findViewById(android.R.id.content);
      assertEquals(1, findAllTextViews(root, "+ 添加").size());
      assertTrue(findAll(root, ExtendedFloatingActionButton.class).isEmpty());
      for (Button btn : findAll(root, Button.class)) {
        ColorStateList tint = btn.getBackgroundTintList();
        if (tint != null) {
          assertNotEquals(BASELINE_M3_PURPLE, tint.getDefaultColor());
        }
      }
      assertNotNull(findTextView(root, "本位币：人民币 CNY"));
    } finally {
      currencies.finish();
    }

    // 4. ReimbursementActivity: single "+ 标记", Lottie empty view, hidden bottom action bar
    ReimbursementActivity reimburse = Robolectric.buildActivity(ReimbursementActivity.class).setup().get();
    try {
      View root = reimburse.findViewById(android.R.id.content);
      assertEquals(1, findAllTextViews(root, "+ 标记").size());
      assertFalse(findAll(root, LottieAnimationView.class).isEmpty());
      Button settleBtn = findTextView(root, "报销") instanceof Button
          ? (Button) findTextView(root, "报销")
          : null;
      if (settleBtn != null) {
        assertFalse(settleBtn.isShown());
      }
    } finally {
      reimburse.finish();
    }

    // 5. TagsActivity: single toolbar "+ 新增" and Lottie empty view
    TagsActivity tags = Robolectric.buildActivity(TagsActivity.class).setup().get();
    try {
      View root = tags.findViewById(android.R.id.content);
      assertEquals(1, findAllTextViews(root, "+ 新增").size());
      assertFalse(findAll(root, LottieAnimationView.class).isEmpty());
    } finally {
      tags.finish();
    }

    // 6. MembersActivity: single toolbar "+ 新增" and Lottie empty view
    MembersActivity members = Robolectric.buildActivity(MembersActivity.class).setup().get();
    try {
      View root = members.findViewById(android.R.id.content);
      assertEquals(1, findAllTextViews(root, "+ 新增").size());
      assertFalse(findAll(root, LottieAnimationView.class).isEmpty());
    } finally {
      members.finish();
    }
  }

  @Test
  public void ledgerWidgetLayoutInflatesWithXiaoxingTokensAndQuickPill() {
    Context day = configuredContext(false);
    View dayWidget = LayoutInflater.from(day).inflate(R.layout.ledger_widget, null);
    assertEquals(android.R.id.background, dayWidget.getId());
    assertEquals(0xFFF2F3F9, dayWidget.getBackgroundTintList().getDefaultColor());

    TextView incomeVal = dayWidget.findViewById(R.id.widget_income_value);
    TextView incomeLabel = dayWidget.findViewById(R.id.widget_income_label);
    TextView expenseVal = dayWidget.findViewById(R.id.widget_expense_value);
    TextView expenseLabel = dayWidget.findViewById(R.id.widget_expense_label);
    LinearLayout quickPill = dayWidget.findViewById(R.id.widget_quick_pill);
    TextView quickText = dayWidget.findViewById(R.id.widget_quick_text);

    assertNotNull(incomeVal);
    assertNotNull(incomeLabel);
    assertNotNull(expenseVal);
    assertNotNull(expenseLabel);
    assertNotNull(quickPill);
    assertNotNull(quickText);

    assertEquals("收入", incomeLabel.getText().toString());
    assertEquals("支出", expenseLabel.getText().toString());
    assertEquals(0xFF0D7A5F, incomeVal.getCurrentTextColor());
    assertEquals(0xFFBA1A1A, expenseVal.getCurrentTextColor());
    assertEquals(0xFFD1E4FF, quickPill.getBackgroundTintList().getDefaultColor());
    assertEquals(0xFF184974, quickText.getCurrentTextColor());

    Context night = configuredContext(true);
    View nightWidget = LayoutInflater.from(night).inflate(R.layout.ledger_widget, null);
    assertEquals(0xFF191C20, nightWidget.getBackgroundTintList().getDefaultColor());
    assertEquals(
        0xFF5DD4B1, ((TextView) nightWidget.findViewById(R.id.widget_income_value)).getCurrentTextColor());
    assertEquals(
        0xFFFFB4AB, ((TextView) nightWidget.findViewById(R.id.widget_expense_value)).getCurrentTextColor());
    assertEquals(
        0xFF184974, nightWidget.findViewById(R.id.widget_quick_pill).getBackgroundTintList().getDefaultColor());
  }

  @Test
  public void appBottomNavigationAndHelperDialogsUseXiaoxingM3Styling() {
    Context day = configuredContext(false);
    AppBottomNavigation navDay = new AppBottomNavigation(day, false, AppBottomNavigation.HOME);
    assertEquals(3, navDay.getMenu().size());
    assertEquals(NavigationBarView.LABEL_VISIBILITY_UNLABELED, navDay.getLabelVisibilityMode());
    assertEquals(0xFFECEEF4, ((ColorDrawable) navDay.getBackground()).getColor());
    assertEquals(0xFFD6E4F7, navDay.getItemActiveIndicatorColor().getDefaultColor());

    Context night = configuredContext(true);
    AppBottomNavigation navNight = new AppBottomNavigation(night, true, AppBottomNavigation.HOME);
    assertEquals(0xFF1D2024, ((ColorDrawable) navNight.getBackground()).getColor());
    assertEquals(0xFF3B4858, navNight.getItemActiveIndicatorColor().getDefaultColor());

    Activity host = Robolectric.buildActivity(SettingsActivity.class).setup().get();
    try {
      // CommonRemarks empty dialog & edit dialog styling
      CommonRemarks.manage(host);
      Shadows.shadowOf(host.getMainLooper()).idle();
      AlertDialog manageDialog = (AlertDialog) ShadowDialog.getLatestDialog();
      assertNotNull(manageDialog);
      Button addBtn = manageDialog.getButton(DialogInterface.BUTTON_POSITIVE);
      Button closeBtn = manageDialog.getButton(DialogInterface.BUTTON_NEGATIVE);
      assertEquals(0xFF35618E, addBtn.getCurrentTextColor());
      assertEquals(0xFF42474E, closeBtn.getCurrentTextColor());

      addBtn.performClick();
      Shadows.shadowOf(host.getMainLooper()).idle();
      AlertDialog editDialog = (AlertDialog) ShadowDialog.getLatestDialog();
      assertNotNull(editDialog);
      List<EditText> edits = findAll(editDialog.getWindow().getDecorView(), EditText.class);
      assertEquals(1, edits.size());
      EditText remarkInput = edits.get(0);
      assertEquals(0xFF191C20, remarkInput.getCurrentTextColor());
      assertEquals(0xFF42474E, remarkInput.getCurrentHintTextColor());
      assertNotNull(remarkInput.getBackgroundTintList());
      assertEquals(0xFF35618E, editDialog.getButton(DialogInterface.BUTTON_POSITIVE).getCurrentTextColor());
      editDialog.dismiss();

      // AccountRecycleBin & BillRecycleBin notice dialogs tint positive button
      AccountRecycleBin.show(host);
      Shadows.shadowOf(host.getMainLooper()).idle();
      AlertDialog accTrashDialog = (AlertDialog) ShadowDialog.getLatestDialog();
      assertNotNull(accTrashDialog);
      assertEquals(0xFF35618E, accTrashDialog.getButton(DialogInterface.BUTTON_POSITIVE).getCurrentTextColor());
      accTrashDialog.dismiss();

      BillRecycleBin.show(host);
      Intent billTrashIntent = Shadows.shadowOf(host).getNextStartedActivity();
      assertNotNull(billTrashIntent);
      assertEquals(
          BillRecycleBinActivity.class.getName(), billTrashIntent.getComponent().getClassName());
    } finally {
      host.finish();
    }
  }
}
