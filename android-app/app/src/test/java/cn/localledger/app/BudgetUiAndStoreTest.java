package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Application;
import android.content.ContentValues;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class BudgetUiAndStoreTest {

  private static List<String> collectTexts(View root) {
    List<String> out = new ArrayList<>();
    collectTextsInto(root, out);
    return out;
  }

  private static void collectTextsInto(View v, List<String> out) {
    if (v instanceof TextView) {
      CharSequence t = ((TextView) v).getText();
      if (t != null && t.length() > 0) out.add(t.toString());
    }
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) collectTextsInto(g.getChildAt(i), out);
    }
  }

  private static View findTextView(View v, String exact) {
    if (v instanceof TextView && exact.equals(((TextView) v).getText().toString())) return v;
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        View found = findTextView(g.getChildAt(i), exact);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static View findByDescription(View v, String desc) {
    if (desc.equals(v.getContentDescription() == null ? "" : v.getContentDescription().toString())) {
      return v;
    }
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        View found = findByDescription(g.getChildAt(i), desc);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static List<EditText> findEditTexts(View v) {
    List<EditText> out = new ArrayList<>();
    if (v instanceof EditText) out.add((EditText) v);
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) out.addAll(findEditTexts(g.getChildAt(i)));
    }
    return out;
  }

  private static List<MaterialSwitch> findSwitches(View v) {
    List<MaterialSwitch> out = new ArrayList<>();
    if (v instanceof MaterialSwitch) out.add((MaterialSwitch) v);
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) out.addAll(findSwitches(g.getChildAt(i)));
    }
    return out;
  }

  @Test
  public void alignedBudgetListCreateSettingsAndHiddenFilter() throws Exception {
    Application app = RuntimeEnvironment.getApplication();
    String month = YearMonth.now().toString();

    BudgetsActivity activity =
        Robolectric.buildActivity(
                BudgetsActivity.class, new Intent(app, BudgetsActivity.class).putExtra("month", month))
            .setup()
            .get();
    View root = activity.findViewById(android.R.id.content);
    List<String> listTexts = collectTexts(root);
    assertTrue(listTexts.contains("预算与目标"));
    assertTrue(listTexts.contains("支出预算"));
    assertTrue(listTexts.contains("收入目标"));
    assertTrue(listTexts.contains("结余目标"));
    assertTrue(listTexts.contains("创建预算目标"));
    assertTrue(listTexts.contains("全部"));
    assertTrue(listTexts.contains("月预算"));
    assertTrue(listTexts.contains("年预算"));
    assertTrue(listTexts.contains("周预算"));
    assertTrue(listTexts.contains("自定义"));

    // Open Create form via ExtendedFloatingActionButton
    View fab = findTextView(root, "创建预算目标");
    assertNotNull(fab);
    fab.performClick();

    List<String> createTexts = collectTexts(root);
    assertTrue(createTexts.contains("基本信息"));
    assertTrue(createTexts.contains("关联范围"));
    assertTrue(createTexts.contains("其他"));
    assertTrue(createTexts.contains("自动结转"));
    assertTrue(createTexts.contains("在应用首页显示"));
    assertTrue(createTexts.contains("隐藏"));

    // Switch to 结余目标 (negative allowed) and fill form
    View balanceTab = findTextView(root, "结余目标");
    assertNotNull(balanceTab);
    balanceTab.performClick();

    List<EditText> edits = findEditTexts(root);
    assertTrue(edits.size() >= 2);
    edits.get(0).setText("年底净储蓄计划");
    edits.get(1).setText("-500.00");

    // Toggle auto-carry and hidden switches
    List<MaterialSwitch> switches = findSwitches(root);
    assertEquals(3, switches.size());
    switches.get(0).setChecked(true); // 自动结转
    switches.get(1).setChecked(true); // 首页显示
    switches.get(2).setChecked(true); // 隐藏

    View saveBtn = findTextView(root, "保存");
    assertNotNull(saveBtn);
    saveBtn.performClick();

    // Detail screen opens automatically after creation
    List<String> detailTexts = collectTexts(root);
    assertTrue(detailTexts.contains("目标详情"));
    assertTrue(detailTexts.contains("年底净储蓄计划"));
    assertTrue(detailTexts.contains("编辑"));
    assertTrue(detailTexts.contains("转移"));
    assertTrue(detailTexts.contains("报表"));

    // Navigate back to list; switch to 结余目标 tab -> hidden so empty until toggled
    activity.onBackPressed();
    View listBalanceTab = findTextView(root, "结余目标");
    assertNotNull(listBalanceTab);
    listBalanceTab.performClick();
    assertFalse(collectTexts(root).contains("年底净储蓄计划 [已隐藏]"));

    View eyeToggle = findByDescription(root, "隐藏项");
    assertNotNull(eyeToggle);
    eyeToggle.performClick();
    assertTrue(collectTexts(root).contains("年底净储蓄计划 [已隐藏]"));
  }

  @Test
  public void periodsCarryOverCopyAndBackwardCompatibleBackup() throws Exception {
    Application app = RuntimeEnvironment.getApplication();
    String month = "2026-11";

    BudgetStore.Spec yearSpec = new BudgetStore.Spec();
    yearSpec.month = month;
    yearSpec.name = "年度旅行预算";
    yearSpec.kind = BudgetStore.KIND_EXPENSES;
    yearSpec.periodType = BudgetStore.PERIOD_YEAR;
    yearSpec.amount = "12000.00";
    yearSpec.carryOver = true;
    yearSpec.showHome = true;
    String yearId = BudgetStore.create(app, yearSpec);

    BudgetStore.Spec customSpec = new BudgetStore.Spec();
    customSpec.month = month;
    customSpec.name = "双十一专项";
    customSpec.kind = BudgetStore.KIND_EXPENSES;
    customSpec.periodType = BudgetStore.PERIOD_CUSTOM;
    customSpec.startDate = "2026-11-01";
    customSpec.endDate = "2026-11-15";
    customSpec.amount = "3000.00";
    String customId = BudgetStore.create(app, customSpec);

    try (Ledger ledger = new Ledger(app)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      assertEquals(1, BudgetStore.listFiltered(db, month, null, BudgetStore.PERIOD_YEAR, true).size());
      assertEquals(1, BudgetStore.listFiltered(db, month, null, BudgetStore.PERIOD_CUSTOM, true).size());

      BudgetStore.Budget yearBudget = BudgetStore.read(db, yearId);
      assertEquals(new BigDecimal("12000.00"), yearBudget.goal());
      assertEquals("2026-01-01", yearBudget.startDate);
      assertEquals("2026-12-31", yearBudget.endDate);

      // Copy year budget to next year -> carries remaining 12000.00
      String nextYearId = BudgetStore.copyToNextPeriod(app, yearBudget);
      BudgetStore.Budget nextYearBudget = BudgetStore.read(db, nextYearId);
      assertEquals("2027-11", nextYearBudget.month);
      assertEquals(new BigDecimal("12000.00"), nextYearBudget.carried);
      assertEquals(new BigDecimal("24000.00"), nextYearBudget.goal());

      // Backup export & re-import with a legacy schema JSON item missing new columns
      JSONObject exportRoot = new JSONObject();
      BudgetStore.writeBackup(db, exportRoot);
      assertTrue(exportRoot.getJSONArray("budget_definitions").length() >= 3);

      db.beginTransaction();
      try {
        db.delete("budget_definitions", null, null);
        BudgetStore.readBackup(db, exportRoot);
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
      assertNotNull(BudgetStore.read(db, customId));

      // Also verify legacy backup row without period_type/carry_over/show_home/hidden imports cleanly
      JSONObject legacyRoot = new JSONObject();
      JSONArray defs = new JSONArray();
      JSONObject oldItem = new JSONObject();
      oldItem.put("id", "legacy-row-1");
      oldItem.put("month", "2026-10");
      oldItem.put("name", "旧备份餐饮预算");
      oldItem.put("kind", "expenses");
      oldItem.put("category_id", "meals");
      oldItem.put("account_id", "");
      oldItem.put("base_amount", "800.00");
      oldItem.put("revision", 0);
      defs.put(oldItem);
      legacyRoot.put("budget_definitions", defs);
      db.beginTransaction();
      try {
        BudgetStore.readBackup(db, legacyRoot);
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
      BudgetStore.Budget importedOld = BudgetStore.read(db, "legacy-row-1");
      assertEquals(BudgetStore.PERIOD_MONTH, importedOld.periodType);
      assertTrue(importedOld.showHome);
      assertFalse(importedOld.hidden);
      assertEquals(new BigDecimal("800.00"), importedOld.goal());
    }
  }

  @Test
  public void legacyMigrationAndMainHomeBudgetCard() throws Exception {
    Application app = RuntimeEnvironment.getApplication();
    String month = YearMonth.now().toString();

    try (Ledger ledger = new Ledger(app)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ContentValues cv = new ContentValues();
      cv.put("month", month);
      cv.put("amount", "2500.00");
      db.insertWithOnConflict("monthly_budgets", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    BudgetsActivity budgets =
        Robolectric.buildActivity(
                BudgetsActivity.class, new Intent(app, BudgetsActivity.class).putExtra("month", month))
            .setup()
            .get();
    View bRoot = budgets.findViewById(android.R.id.content);
    assertTrue(collectTexts(bRoot).stream().anyMatch(s -> s.contains("旧版月度总预算")));

    View migrateBtn = findTextView(bRoot, "迁移");
    assertNotNull(migrateBtn);
    migrateBtn.performClick();

    // Verify migrated into budget_definitions and rendered in MainActivity home card
    try (Ledger ledger = new Ledger(app)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      assertNull(BudgetStore.legacyMonthlyBudget(db, month));
      List<BudgetStore.Budget> home = BudgetStore.listHomeBudgets(db, month);
      assertEquals(1, home.size());
      assertEquals("月度总预算", home.get(0).name);
    }

    MainActivity main = Robolectric.buildActivity(MainActivity.class).setup().get();
    List<String> mainTexts = collectTexts(main.findViewById(android.R.id.content));
    assertTrue(mainTexts.contains("月度总预算"));
    assertTrue(mainTexts.contains("剩余 ¥2,500.00"));
  }

  @Test
  public void samePeriodTransferUpdatesDetailScreen() throws Exception {
    Application app = RuntimeEnvironment.getApplication();
    String month = "2026-11";

    String mealsId =
        BudgetStore.create(app, month, "餐饮预算", "expenses", "meals", "", "500.00");
    String snacksId =
        BudgetStore.create(app, month, "零食预算", "expenses", "snacks", "", "200.00");

    try (Ledger ledger = new Ledger(app)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      BudgetStore.Budget meals = BudgetStore.read(db, mealsId);
      BudgetStore.Budget snacks = BudgetStore.read(db, snacksId);
      BudgetStore.transfer(app, meals, snacks, "100.00");
    }

    BudgetsActivity activity =
        Robolectric.buildActivity(
                BudgetsActivity.class,
                new Intent(app, BudgetsActivity.class)
                    .putExtra("month", month)
                    .putExtra("budget_id", snacksId))
            .setup()
            .get();
    List<String> detailTexts = collectTexts(activity.findViewById(android.R.id.content));
    assertTrue(detailTexts.contains("预算详情"));
    assertTrue(detailTexts.contains("额度转移记录"));
    assertTrue(detailTexts.contains("从「餐饮预算」转入"));
    assertTrue(detailTexts.contains("¥300.00"));
  }

  @Test
  public void budgetMathCheckInvariantsPass() throws Exception {
    BudgetMathCheck.main(new String[0]);
    assertTrue(BudgetMathCheck.checks >= 14);
  }

  @Test
  public void homeShowsEmptyBudgetPanelWhenNoBudgetsConfigured() {
    Application app = RuntimeEnvironment.getApplication();
    HomeCustomization.setShowBudgetCard(app, true);

    MainActivity main = Robolectric.buildActivity(MainActivity.class).setup().get();
    View root = main.findViewById(android.R.id.content);
    List<String> texts = collectTexts(root);
    assertTrue(texts.contains("暂无显示在首页的预算或目标"));
    assertFalse(texts.contains("更多预算  ›"));

    View emptyView = findTextView(root, "暂无显示在首页的预算或目标");
    assertNotNull(emptyView);
    ((View) emptyView.getParent()).performClick();
    Intent started = Shadows.shadowOf(main).getNextStartedActivity();
    assertNotNull(started);
    assertEquals(BudgetsActivity.class.getName(), started.getComponent().getClassName());
  }

  @Test
  public void homeShowsMultipleHomeBudgetsAndMoreFooterToggle() throws Exception {
    Application app = RuntimeEnvironment.getApplication();
    String month = YearMonth.now().toString();
    HomeCustomization.setShowBudgetCard(app, true);
    HomeCustomization.setHideBudgetMore(app, false);

    BudgetStore.Spec first = new BudgetStore.Spec();
    first.month = month;
    first.name = "日常餐饮";
    first.kind = BudgetStore.KIND_EXPENSES;
    first.category = "meals";
    first.amount = "1200.00";
    first.showHome = true;
    String firstId = BudgetStore.create(app, first);

    BudgetStore.Spec second = new BudgetStore.Spec();
    second.month = month;
    second.name = "交通出行";
    second.kind = BudgetStore.KIND_EXPENSES;
    second.category = "transportation";
    second.amount = "300.00";
    second.showHome = true;
    BudgetStore.create(app, second);

    BudgetStore.Spec hiddenHome = new BudgetStore.Spec();
    hiddenHome.month = month;
    hiddenHome.name = "非首页预算";
    hiddenHome.kind = BudgetStore.KIND_EXPENSES;
    hiddenHome.category = "shopping";
    hiddenHome.amount = "500.00";
    hiddenHome.showHome = false;
    BudgetStore.create(app, hiddenHome);

    MainActivity main = Robolectric.buildActivity(MainActivity.class).setup().get();
    View root = main.findViewById(android.R.id.content);
    List<String> texts = collectTexts(root);
    assertTrue(texts.contains("日常餐饮"));
    assertTrue(texts.contains("交通出行"));
    assertFalse(texts.contains("非首页预算"));
    assertTrue(texts.contains("更多预算  ›"));

    View moreBtn = findTextView(root, "更多预算  ›");
    assertNotNull(moreBtn);
    moreBtn.performClick();
    Intent moreIntent = Shadows.shadowOf(main).getNextStartedActivity();
    assertNotNull(moreIntent);
    assertEquals(BudgetsActivity.class.getName(), moreIntent.getComponent().getClassName());

    View itemText = findTextView(root, "日常餐饮");
    assertNotNull(itemText);
    View itemCard = (View) itemText.getParent().getParent().getParent();
    itemCard.performClick();
    Intent detailIntent = Shadows.shadowOf(main).getNextStartedActivity();
    assertNotNull(detailIntent);
    assertEquals(firstId, detailIntent.getStringExtra("budget_id"));

    HomeCustomization.setHideBudgetMore(app, true);
    MainActivity mainHiddenMore = Robolectric.buildActivity(MainActivity.class).setup().get();
    List<String> hiddenMoreTexts =
        collectTexts(mainHiddenMore.findViewById(android.R.id.content));
    assertTrue(hiddenMoreTexts.contains("日常餐饮"));
    assertFalse(hiddenMoreTexts.contains("更多预算  ›"));
  }
}
