package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Dialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.SpinnerAdapter;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.ImageViewCompat;
import androidx.viewpager.widget.ViewPager;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.io.File;
import java.lang.reflect.Field;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Calendar;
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
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

/** Phase 3 UI lifecycle, edge-to-edge IME insets, appearance, and state-restoration tests. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class Phase3UiLifecycleTest {

  private Context appContext;

  @Before
  public void setUp() {
    appContext = RuntimeEnvironment.getApplication();
    ShadowDialog.reset();
    deleteLedgerFiles();
    clearPrefs();
  }

  @After
  public void tearDown() {
    ShadowDialog.reset();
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
    String[] names = {
      "appearance",
      DisplayPreferences.PREFS_NAME,
      HomeCustomization.PREFS_NAME,
      BudgetRollover.PREFS_NAME,
      "book_store"
    };
    for (String name : names) {
      appContext.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit();
    }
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
      ViewGroup group = (ViewGroup) v;
      for (int i = 0; i < group.getChildCount(); i++) {
        collectViews(group.getChildAt(i), type, out);
      }
    }
  }

  private static TextView findTextView(View root, String exact) {
    for (TextView tv : findAll(root, TextView.class)) {
      if (tv.getText() != null && exact.equals(tv.getText().toString())) return tv;
    }
    return null;
  }

  private static View findByDescription(View root, String description) {
    if (root == null) return null;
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

  private static int backgroundColorOf(View view) {
    Drawable bg = view.getBackground();
    if (bg instanceof ColorDrawable) return ((ColorDrawable) bg).getColor();
    if (bg instanceof GradientDrawable) {
      ColorStateList csl = ((GradientDrawable) bg).getColor();
      assertNotNull(csl);
      return csl.getDefaultColor();
    }
    fail("Unexpected background drawable: " + bg);
    return 0;
  }

  private static boolean spinnerContains(Spinner spinner, String expected) {
    SpinnerAdapter adapter = spinner.getAdapter();
    if (adapter == null) return false;
    for (int i = 0; i < adapter.getCount(); i++) {
      Object item = adapter.getItem(i);
      if (item != null && expected.equals(item.toString())) return true;
    }
    return false;
  }

  @Test
  @Config(sdk = 35)
  public void systemBarsIncludesImeInBottomInsets() {
    ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup();
    Activity host = controller.get();
    try {
      LinearLayout box = new LinearLayout(host);
      box.setPadding(4, 8, 6, 24);
      SystemBars.apply(box);
      host.setContentView(box);

      WindowInsetsCompat closed =
          new WindowInsetsCompat.Builder()
              .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 10, 0, 12))
              .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 0))
              .build();
      ViewCompat.dispatchApplyWindowInsets(box, closed);
      assertEquals(36, box.getPaddingBottom());

      WindowInsetsCompat imeOpen =
          new WindowInsetsCompat.Builder()
              .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 10, 0, 12))
              .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 280))
              .build();
      ViewCompat.dispatchApplyWindowInsets(box, imeOpen);
      assertEquals(304, box.getPaddingBottom());

      LinearLayout navRoot = new LinearLayout(host);
      navRoot.setOrientation(LinearLayout.VERTICAL);
      View navInset = new View(host);
      navRoot.addView(navInset, new LinearLayout.LayoutParams(-1, 0));
      SystemBars.applyWithBottomNavigation(navRoot, navInset);
      host.setContentView(navRoot);

      ViewCompat.dispatchApplyWindowInsets(navRoot, closed);
      assertEquals(12, navInset.getLayoutParams().height);

      ViewCompat.dispatchApplyWindowInsets(navRoot, imeOpen);
      assertEquals(280, navInset.getLayoutParams().height);
    } finally {
      host.finish();
    }
  }

  @Test
  @Config(sdk = 35)
  public void manualEntryHandlesImeEmptyCatAndFinish() {
    ActivityController<Activity> finCtrl = Robolectric.buildActivity(Activity.class).setup();
    Activity finished = finCtrl.get();
    finished.setTheme(R.style.AppTheme);
    finished.finish();
    ShadowDialog.reset();
    ManualEntry.show(finished, null);
    assertNull("Finished activity must not show ManualEntry dialog", ShadowDialog.getLatestDialog());

    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      CategoryManageActivity.ensure(db);
      ContentValues hidden = new ContentValues();
      hidden.put("is_hidden", 1);
      db.update("category_hierarchy", hidden, null, null);
    }

    ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup();
    Activity host = controller.get();
    host.setTheme(R.style.AppTheme);
    try {
      ManualEntry.show(host, null);
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      Dialog entryDialog = ShadowDialog.getLatestDialog();
      assertNotNull(entryDialog);
      assertTrue(entryDialog.isShowing());

      View decor = entryDialog.getWindow().getDecorView();
      TextView fallbackTitle = findTextView(decor, "其他");
      assertNotNull("Empty category list must fall back to 其他", fallbackTitle);

      ((View) fallbackTitle.getParent()).performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      Dialog picker = ShadowDialog.getLatestDialog();
      assertTrue(picker instanceof AlertDialog && picker != entryDialog);
      picker.dismiss();

      ViewGroup contentRoot = entryDialog.findViewById(android.R.id.content);
      assertNotNull(contentRoot);
      ViewGroup layout = (ViewGroup) contentRoot.getChildAt(0);
      View appBar = layout.getChildAt(0);
      View navSpacer = layout.getChildAt(layout.getChildCount() - 1);

      WindowInsetsCompat closedInsets =
          new WindowInsetsCompat.Builder()
              .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 20, 0, 16))
              .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 0))
              .build();
      ViewCompat.dispatchApplyWindowInsets(layout, closedInsets);
      assertEquals(20, appBar.getPaddingTop());
      assertEquals(16, navSpacer.getLayoutParams().height);

      WindowInsetsCompat imeInsets =
          new WindowInsetsCompat.Builder()
              .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, 20, 0, 16))
              .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 260))
              .build();
      ViewCompat.dispatchApplyWindowInsets(layout, imeInsets);
      assertEquals(20, appBar.getPaddingTop());
      assertEquals(260, navSpacer.getLayoutParams().height);

      entryDialog.dismiss();
    } finally {
      host.finish();
    }
  }

  @Test
  public void appearanceSystemClearsForcedNightMode() throws Exception {
    SharedPreferences appearance = appContext.getSharedPreferences("appearance", Context.MODE_PRIVATE);
    appearance.edit().putInt("theme", 2).commit();

    ActivityController<Activity> hostCtrl = Robolectric.buildActivity(Activity.class).setup();
    Activity host = hostCtrl.get();
    try {
      host.setTheme(R.style.AppTheme);
      AppearanceSettings.apply(host);
      assertEquals(
          Configuration.UI_MODE_NIGHT_YES,
          host.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK);

      int sysNight = Resources.getSystem().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
      int expectedSystemNight =
          sysNight == Configuration.UI_MODE_NIGHT_UNDEFINED
              ? Configuration.UI_MODE_NIGHT_NO
              : sysNight;

      appearance.edit().putInt("theme", 0).commit();
      AppearanceSettings.apply(host);
      assertEquals(
          expectedSystemNight,
          host.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK);
    } finally {
      host.finish();
    }

    appearance.edit().putInt("theme", 1).putInt("revision", 0).commit();
    ActivityController<AssetsActivity> assetsCtrl =
        Robolectric.buildActivity(AssetsActivity.class).setup();
    AssetsActivity assets = assetsCtrl.get();
    try {
      int revBefore = appearance.getInt("revision", 0);
      ActivityController<SettingsDetailActivity> dispCtrl =
          Robolectric.buildActivity(
                  SettingsDetailActivity.class,
                  new Intent(appContext, SettingsDetailActivity.class)
                      .putExtra(
                          SettingsDetailActivity.EXTRA_SCREEN,
                          SettingsDetailActivity.SCREEN_DISPLAY_PREFERENCES))
              .setup();
      SettingsDetailActivity disp = dispCtrl.get();
      try {
        View dispRoot = disp.findViewById(android.R.id.content);
        List<MaterialSwitch> switches = findAll(dispRoot, MaterialSwitch.class);
        assertFalse(switches.isEmpty());
        switches.get(0).performClick();
        TextView save = findTextView(dispRoot, "保存");
        assertNotNull(save);
        save.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
      } finally {
        disp.finish();
      }

      assertFalse(DisplayPreferences.isShowBottomBar(appContext));
      assertTrue(appearance.getInt("revision", 0) > revBefore);

      assetsCtrl.pause().resume();
      Field pausedField = AssetsActivity.class.getDeclaredField("pausedSinceCreate");
      pausedField.setAccessible(true);
      assertTrue(
          "AssetsActivity.onResume must detect revision change via refreshIfChanged",
          assets.isDestroyed() || pausedField.getBoolean(assets));
    } finally {
      if (!assets.isDestroyed()) assets.finish();
    }
  }

  @Test
  public void categoryManageTrashTintAndTabRestore() throws Exception {
    appContext
        .getSharedPreferences("appearance", Context.MODE_PRIVATE)
        .edit()
        .putInt("theme", 2)
        .commit();

    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      String id = CategoryStore.addCustomCategory(ledger, "旧奶茶", "expenses", "custom_1");
      CategoryManageActivity.ensure(db);
      ContentValues trash = new ContentValues();
      trash.put("is_deleted", 1);
      trash.put("deleted_at", 1700000000000L);
      db.update("category_hierarchy", trash, "category_id=?", new String[] {id});
    }

    ActivityController<CategoryManageActivity> controller =
        Robolectric.buildActivity(CategoryManageActivity.class).setup();
    CategoryManageActivity act = controller.get();
    Bundle saved = new Bundle();
    try {
      View root = act.findViewById(android.R.id.content);
      TextView trashTab = findTextView(root, "分类回收站");
      assertNotNull(trashTab);
      trashTab.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      TextView itemName = findTextView(root, "旧奶茶");
      assertNotNull(itemName);
      ViewGroup info = (ViewGroup) itemName.getParent();
      ViewGroup row = (ViewGroup) info.getParent();
      ImageView icon = (ImageView) row.getChildAt(0);
      ColorStateList tint = ImageViewCompat.getImageTintList(icon);
      assertNotNull("Trash vector icon must be tinted for dark background", tint);
      assertEquals(0xFFE1E2E8, tint.getDefaultColor());

      View addBtn = findByDescription(root, "添加分类");
      assertNotNull(addBtn);
      assertEquals(View.GONE, addBtn.getVisibility());

      controller.saveInstanceState(saved);
    } finally {
      controller.pause().stop().destroy();
    }

    ActivityController<CategoryManageActivity> restoredCtrl =
        Robolectric.buildActivity(CategoryManageActivity.class)
            .create(saved)
            .start()
            .resume()
            .visible();
    CategoryManageActivity restored = restoredCtrl.get();
    try {
      View restoredRoot = restored.findViewById(android.R.id.content);
      assertNotNull(findTextView(restoredRoot, "旧奶茶"));
      View addBtn = findByDescription(restoredRoot, "添加分类");
      assertNotNull(addBtn);
      assertEquals(View.GONE, addBtn.getVisibility());
    } finally {
      restored.finish();
    }
  }

  @Test
  public void mainActivityBudgetDeleteSwipeAndRules() throws Exception {
    String prevMonth = YearMonth.now().minusMonths(1).toString();
    String curMonth = YearMonth.now().toString();
    BudgetRollover.setAutoRolloverEnabled(appContext, true);
    BudgetRollover.setLastRolledMonth(appContext, "");

    BudgetStore.Spec prevSpec = new BudgetStore.Spec();
    prevSpec.month = prevMonth;
    prevSpec.name = "滚动总预算";
    prevSpec.kind = BudgetStore.KIND_EXPENSES;
    prevSpec.category = "";
    prevSpec.amount = "800.00";
    prevSpec.showHome = true;
    BudgetStore.create(appContext, prevSpec);

    Calendar todayNoon = Calendar.getInstance();
    todayNoon.set(Calendar.HOUR_OF_DAY, 12);
    todayNoon.set(Calendar.MINUTE, 0);
    todayNoon.set(Calendar.SECOND, 0);
    todayNoon.set(Calendar.MILLISECOND, 0);

    try (Ledger ledger = new Ledger(appContext)) {
      JSONObject bill =
          new JSONObject()
              .put("billId", "swipe-cancel-bill")
              .put("transactionType", "expenses")
              .put("amount", "25.00")
              .put("transactionTime", todayNoon.getTimeInMillis())
              .put("category", "meals")
              .put("merchant_name", "星巴克")
              .put("isDuplicate", false)
              .put("bookId", BookStore.DEFAULT_BOOK_ID);
      ledger.insertManualBill(bill);

      SQLiteDatabase db = ledger.getWritableDatabase();
      ContentValues r1 = new ContentValues();
      r1.put("source", "alipay");
      r1.put("merchant", "瑞幸");
      r1.put("direction", "expenses");
      r1.put("category", "meals");
      db.insert("category_rules", null, r1);
      ContentValues r2 = new ContentValues();
      r2.put("source", "wechat");
      r2.put("merchant", "公司");
      r2.put("direction", "income");
      r2.put("category", "salary");
      db.insert("category_rules", null, r2);
    }

    ActivityController<MainActivity> ctrl = Robolectric.buildActivity(MainActivity.class).setup();
    MainActivity main = ctrl.get();
    Bundle saved = new Bundle();
    try {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      View root = main.findViewById(android.R.id.content);
      assertNotNull("Home must apply BudgetRollover and render rolled budget", findTextView(root, "滚动总预算"));

      try (Ledger ledger = new Ledger(appContext)) {
        assertEquals(1, BudgetStore.list(ledger.getReadableDatabase(), curMonth).size());
      }

      ViewPager pager = findAll(root, ViewPager.class).get(0);
      View homeTab = pager.getChildAt(0);
      View swipeDeleteBtn = findByDescription(homeTab, "删除这笔账单");
      assertNotNull(swipeDeleteBtn);
      swipeDeleteBtn.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      AlertDialog confirm = (AlertDialog) ShadowDialog.getLatestDialog();
      assertNotNull(confirm);
      confirm.getButton(DialogInterface.BUTTON_NEGATIVE).performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      Dialog afterCancel = ShadowDialog.getLatestDialog();
      assertFalse(
          "Canceling swipe delete must not open BillDetailSheet",
          afterCancel instanceof BottomSheetDialog && afterCancel.isShowing());

      View rulesRow = findByDescription(root, "商户分类规则");
      assertNotNull(rulesRow);
      rulesRow.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      AlertDialog rulesDialog = (AlertDialog) ShadowDialog.getLatestDialog();
      assertNotNull(rulesDialog);
      ListView list = rulesDialog.getListView();
      assertEquals(2, list.getAdapter().getCount());
      assertTrue(list.getAdapter().getItem(0).toString().contains("餐饮"));
      assertTrue(list.getAdapter().getItem(1).toString().contains("工资"));
      rulesDialog.dismiss();

      setField(main, "billSearch", "咖啡");
      setField(main, "billDirection", "支出");
      setField(main, "duplicateOnly", true);
      setField(main, "statsExcludeDuplicates", true);
      setField(main, "statsDirection", "income");
      ctrl.saveInstanceState(saved);
    } finally {
      ctrl.pause().stop().destroy();
    }

    ActivityController<MainActivity> restoredCtrl =
        Robolectric.buildActivity(MainActivity.class).create(saved).start().resume().visible();
    MainActivity restored = restoredCtrl.get();
    try {
      assertEquals("咖啡", getField(restored, "billSearch"));
      assertEquals("支出", getField(restored, "billDirection"));
      assertEquals(Boolean.TRUE, getField(restored, "duplicateOnly"));
      assertEquals(Boolean.TRUE, getField(restored, "statsExcludeDuplicates"));
      assertEquals("income", getField(restored, "statsDirection"));
    } finally {
      restored.finish();
    }
  }

  @Test
  public void settingsRestoresBookCatStateAndSafeLaunch() {
    ActivityController<SettingsActivity> ctrl =
        Robolectric.buildActivity(
                SettingsActivity.class,
                new Intent(appContext, SettingsActivity.class)
                    .putExtra(SettingsActivity.EXTRA_PAGE_MODE, SettingsActivity.PAGE_BOOK))
            .setup();
    SettingsActivity act = ctrl.get();
    Bundle saved = new Bundle();
    try {
      View root = act.findViewById(android.R.id.content);
      TextView catManageRow = findTextView(root, "账单分类管理");
      assertNotNull(catManageRow);
      ((View) catManageRow.getParent().getParent()).performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      TextView incomeTab = findTextView(root, "收入分类");
      assertNotNull(incomeTab);
      incomeTab.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertNotNull(findTextView(root, "为收入添加自定义名称与专属图标"));

      ctrl.saveInstanceState(saved);
    } finally {
      ctrl.pause().stop().destroy();
    }

    ActivityController<SettingsActivity> restoredCtrl =
        Robolectric.buildActivity(SettingsActivity.class)
            .create(saved)
            .start()
            .resume()
            .visible();
    SettingsActivity restored = restoredCtrl.get();
    try {
      View root = restored.findViewById(android.R.id.content);
      assertNotNull(
          "categoryTabDirection=income must be restored",
          findTextView(root, "为收入添加自定义名称与专属图标"));

      restored.onBackPressed();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertNotNull(
          "categoriesFromBook=true must return to book settings page",
          findTextView(root, "账本与基础数据"));
      assertNotNull(findTextView(root, "多账本管理与切换"));
    } finally {
      restored.finish();
    }

    SettingsActivity autoAct =
        Robolectric.buildActivity(
                SettingsActivity.class,
                new Intent(appContext, SettingsActivity.class)
                    .putExtra(SettingsActivity.EXTRA_PAGE_MODE, SettingsActivity.PAGE_AUTO))
            .setup()
            .get();
    try {
      View autoRoot = autoAct.findViewById(android.R.id.content);
      TextView accessRow = findTextView(autoRoot, "支付页面识别");
      assertNotNull(accessRow);
      ((View) accessRow.getParent().getParent()).performClick();
      Intent startedA11y = Shadows.shadowOf(autoAct).getNextStartedActivity();
      assertNotNull(startedA11y);
      assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, startedA11y.getAction());

      TextView notifyRow = findTextView(autoRoot, "支付宝通知识别");
      assertNotNull(notifyRow);
      ((View) notifyRow.getParent().getParent()).performClick();
      Intent startedNotify = Shadows.shadowOf(autoAct).getNextStartedActivity();
      assertNotNull(startedNotify);
      assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, startedNotify.getAction());
    } finally {
      autoAct.finish();
    }
  }

  @Test
  public void categoryEditorDirUpdatesParentAndIcon() throws Exception {
    try (Ledger ledger = new Ledger(appContext)) {
      CategoryStore.addCustomCategory(ledger, "大类支", "expenses", "custom_1");
      CategoryStore.addCustomCategory(ledger, "大类收", "income", "custom_2");
    }

    Intent intent =
        new Intent(appContext, SettingsDetailActivity.class)
            .putExtra(
                SettingsDetailActivity.EXTRA_SCREEN,
                SettingsDetailActivity.SCREEN_CUSTOM_CATEGORY)
            .putExtra(SettingsDetailActivity.EXTRA_PARENT_PICKER, true)
            .putExtra(SettingsDetailActivity.EXTRA_DIRECTION, "expenses");
    ActivityController<SettingsDetailActivity> ctrl =
        Robolectric.buildActivity(SettingsDetailActivity.class, intent).setup();
    SettingsDetailActivity act = ctrl.get();
    try {
      View root = act.findViewById(android.R.id.content);
      List<Spinner> spinners = findAll(root, Spinner.class);
      assertEquals(1, spinners.size());
      Spinner parentSpinner = spinners.get(0);
      assertTrue(spinnerContains(parentSpinner, "大类支"));
      assertFalse(spinnerContains(parentSpinner, "大类收"));

      TextView previewTitle = findTextView(root, "选择分类图标");
      assertNotNull(previewTitle);
      ViewGroup previewInfo = (ViewGroup) previewTitle.getParent();
      ViewGroup previewRow = (ViewGroup) previewInfo.getParent();
      ImageView previewIcon = (ImageView) previewRow.getChildAt(0);
      assertEquals(0xFF35618E, backgroundColorOf(previewIcon));

      List<MaterialButtonToggleGroup> groups = findAll(root, MaterialButtonToggleGroup.class);
      assertEquals(1, groups.size());
      TextView incomeBtn = findTextView(groups.get(0), "收入");
      assertNotNull(incomeBtn);
      incomeBtn.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      assertTrue(
          "Switching to 收入 must populate income parent categories",
          spinnerContains(parentSpinner, "大类收"));
      assertFalse(
          "Switching to 收入 must remove expense-only parent categories",
          spinnerContains(parentSpinner, "大类支"));
      assertEquals(
          "Switching to 收入 must update previewIcon accent to income teal",
          0xFF0D7A5F,
          backgroundColorOf(previewIcon));
    } finally {
      act.finish();
    }
  }

  private static void setField(Object target, String name, Object value) throws Exception {
    Field f = target.getClass().getDeclaredField(name);
    f.setAccessible(true);
    f.set(target, value);
  }

  private static Object getField(Object target, String name) throws Exception {
    Field f = target.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f.get(target);
  }
}
