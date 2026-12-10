package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.RadioButton;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.io.File;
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

/** Verifies settings secondary screens are full windows, bill details are half-screen sheets, and
 * category direction changes migrate existing records. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class FullWindowSettingsAndSheetTest {

  private Context appContext;

  @Before
  public void setUp() {
    appContext = RuntimeEnvironment.getApplication();
    deleteLedgerFiles();
    try (Ledger init = new Ledger(appContext)) {
      init.getWritableDatabase();
    }
  }

  @After
  public void tearDown() {
    deleteLedgerFiles();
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

  private static long currentMonthNoonMillis() {
    Calendar cal = Calendar.getInstance();
    cal.set(Calendar.HOUR_OF_DAY, 12);
    cal.set(Calendar.MINUTE, 0);
    cal.set(Calendar.SECOND, 0);
    cal.set(Calendar.MILLISECOND, 0);
    return cal.getTimeInMillis();
  }

  private static void collectTexts(View root, List<String> out) {
    if (root instanceof TextView) {
      out.add(((TextView) root).getText().toString());
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        collectTexts(group.getChildAt(i), out);
      }
    }
  }

  private static TextView findTextView(View root, String exact) {
    if (root instanceof TextView && exact.equals(((TextView) root).getText().toString())) {
      return (TextView) root;
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        TextView found = findTextView(group.getChildAt(i), exact);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static RadioButton findRadioButton(View root, String exact) {
    if (root instanceof RadioButton && exact.equals(((RadioButton) root).getText().toString())) {
      return (RadioButton) root;
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        RadioButton found = findRadioButton(group.getChildAt(i), exact);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static EditText findFirstEditText(View root) {
    if (root instanceof EditText) return (EditText) root;
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        EditText found = findFirstEditText(group.getChildAt(i));
        if (found != null) return found;
      }
    }
    return null;
  }

  private static ImageButton findImageButton(View root, String contentDescription) {
    if (root instanceof ImageButton
        && contentDescription.equals(String.valueOf(root.getContentDescription()))) {
      return (ImageButton) root;
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        ImageButton found = findImageButton(group.getChildAt(i), contentDescription);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static View findClickableContaining(View root, String needle) {
    if (root instanceof ViewGroup && root.hasOnClickListeners()) {
      List<String> texts = new ArrayList<>();
      collectTexts(root, texts);
      for (String t : texts) {
        if (t.contains(needle)) return root;
      }
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = findClickableContaining(group.getChildAt(i), needle);
        if (found != null) return found;
      }
    }
    return null;
  }

  @Test
  public void reimbursementSettingsOpenFullScreenAndApplyImmediately() {
    Activity host = Robolectric.buildActivity(Activity.class).setup().get();
    try {
      ReimbursementSettings.show(host);
      Intent next = Shadows.shadowOf(host).getNextStartedActivity();
      assertNotNull("Reimbursement settings must launch a full-screen window", next);
      assertEquals(
          SettingsDetailActivity.class.getName(), next.getComponent().getClassName());
      assertEquals(
          SettingsDetailActivity.SCREEN_REIMBURSEMENT,
          next.getStringExtra(SettingsDetailActivity.EXTRA_SCREEN));

      ActivityController<SettingsDetailActivity> controller =
          Robolectric.buildActivity(SettingsDetailActivity.class, next).setup();
      SettingsDetailActivity detail = controller.get();
      try {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        View content = detail.findViewById(android.R.id.content);
        List<String> texts = new ArrayList<>();
        collectTexts(content, texts);
        assertTrue(texts.contains("默认收款账户"));
        assertTrue(texts.contains("报销统计口径"));
        assertTrue(texts.contains("自动标记待报销分类"));

        RadioButton offset = findRadioButton(content, "冲抵原支出（报销后净支出减少）");
        assertNotNull(offset);
        offset.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(
            "Mode change must persist immediately without a save dialog",
            ReimbursementSettings.MODE_OFFSET_EXPENSE,
            ReimbursementSettings.getCountInStatsMode(detail));
      } finally {
        detail.finish();
      }
    } finally {
      host.finish();
    }
  }

  @Test
  public void categoryManageAddOpensFullScreenEditorWithParentPickerAndSaves() {
    ActivityController<CategoryManageActivity> controller =
        Robolectric.buildActivity(CategoryManageActivity.class).setup();
    CategoryManageActivity manage = controller.get();
    try {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      ImageButton add = findImageButton(manage.findViewById(android.R.id.content), "添加分类");
      assertNotNull("Category manage toolbar must expose an add button", add);
      add.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      Intent next = Shadows.shadowOf(manage).getNextStartedActivity();
      assertNotNull("Adding a category must open a full-screen editor", next);
      assertEquals(
          SettingsDetailActivity.class.getName(), next.getComponent().getClassName());
      assertEquals(
          SettingsDetailActivity.SCREEN_CUSTOM_CATEGORY,
          next.getStringExtra(SettingsDetailActivity.EXTRA_SCREEN));
      assertTrue(
          "Editor launched from category manage must offer the parent picker",
          next.getBooleanExtra(SettingsDetailActivity.EXTRA_PARENT_PICKER, false));

      ActivityController<SettingsDetailActivity> editorController =
          Robolectric.buildActivity(SettingsDetailActivity.class, next).setup();
      SettingsDetailActivity editor = editorController.get();
      try {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        View content = editor.findViewById(android.R.id.content);
        List<String> texts = new ArrayList<>();
        collectTexts(content, texts);
        assertTrue(texts.contains("分类名称"));
        assertTrue(texts.contains("所属大类"));
        assertTrue(texts.contains("分类图标"));
        assertTrue(texts.contains("保存"));

        EditText name = findFirstEditText(content);
        assertNotNull(name);
        name.setText("测试奶茶分类");
        TextView save = findTextView(content, "保存");
        assertNotNull(save);
        save.performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();

        boolean found = false;
        try (Ledger db = new Ledger(appContext)) {
          for (CategoryStore.Category cat : CategoryStore.list(db.getReadableDatabase(), "expenses")) {
            if ("测试奶茶分类".equals(cat.name)) found = true;
          }
        }
        assertTrue("New category must persist from the full-screen editor", found);
      } finally {
        editor.finish();
      }
    } finally {
      manage.finish();
    }
  }

  @Test
  public void narrowingCategoryDirectionMigratesExistingBills() throws Exception {
    String catId;
    try (Ledger db = new Ledger(appContext)) {
      catId = CategoryStore.addCustomCategory(db, "旧支出分类", "expenses", "custom_1");
      JSONObject bill =
          new JSONObject()
              .put("billId", "mig-bill-1")
              .put("transactionType", "expenses")
              .put("amount", "20.00")
              .put("transactionTime", currentMonthNoonMillis())
              .put("category", catId)
              .put("bookId", BookStore.DEFAULT_BOOK_ID);
      db.insertManualBill(bill);
    }

    Activity host = Robolectric.buildActivity(Activity.class).setup().get();
    try {
      SettingsUi ui = SettingsUi.create(host);
      CategoryStore.Category existing;
      try (Ledger db = new Ledger(appContext)) {
        existing = CategoryStore.byId(db.getReadableDatabase()).get(catId);
      }
      assertNotNull(existing);
      final boolean[] saved = {false};
      CategoryEditorUi.saveCategoryWithDirectionCheck(
          host, ui, existing, "旧支出分类", "income", "custom_1", null, () -> saved[0] = true);
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      Dialog latest = ShadowDialog.getLatestDialog();
      assertTrue(
          "Narrowing direction with impacted bills must prompt a migration dialog",
          latest instanceof AlertDialog);
      assertFalse("Must not save before the migration decision", saved[0]);
      List<String> texts = new ArrayList<>();
      collectTexts(latest.findViewById(android.R.id.content), texts);
      assertTrue(texts.contains("迁移旧方向关联数据"));

      ((AlertDialog) latest).getButton(AlertDialog.BUTTON_POSITIVE).performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertTrue("Migration-and-save must complete", saved[0]);

      try (Ledger db = new Ledger(appContext)) {
        try (Cursor c =
            db.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {"mig-bill-1"})) {
          assertTrue(c.moveToFirst());
          assertEquals(
              "Existing expense bill must migrate to the default target",
              "other",
              new JSONObject(c.getString(0)).getString("category"));
        }
        assertEquals(
            "income", CategoryStore.byId(db.getReadableDatabase()).get(catId).direction);
      }
    } finally {
      host.finish();
    }
  }

  @Test
  public void clickingSearchBillOpensHalfScreenBottomSheet() throws Exception {
    JSONObject bill =
        new JSONObject()
            .put("billId", "search-sheet-bill-1")
            .put("transactionType", "expenses")
            .put("amount", "12.34")
            .put("transactionTime", currentMonthNoonMillis())
            .put("category", "meals")
            .put("merchant_name", "搜索测试商户")
            .put("remarks", "搜索备注")
            .put("isDuplicate", false)
            .put("bookId", BookStore.DEFAULT_BOOK_ID);
    try (Ledger ledger = new Ledger(appContext)) {
      ledger.insertManualBill(bill);
    }

    ActivityController<SearchActivity> controller =
        Robolectric.buildActivity(SearchActivity.class).setup();
    SearchActivity search = controller.get();
    try {
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      View row =
          findClickableContaining(search.findViewById(android.R.id.content), "搜索测试商户");
      assertNotNull("Search result row should be clickable", row);
      row.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      Dialog latest = ShadowDialog.getLatestDialog();
      assertTrue(
          "Clicking a search bill must open a BottomSheetDialog, not a floating AlertDialog",
          latest instanceof BottomSheetDialog);
      assertFalse(latest instanceof AlertDialog);
      View sheetRoot = latest.findViewById(android.R.id.content);
      List<String> texts = new ArrayList<>();
      collectTexts(sheetRoot, texts);
      assertTrue(texts.contains("搜索测试商户"));
      assertTrue(texts.contains("−¥12.34"));
      assertTrue(texts.contains("搜索备注"));
      latest.dismiss();
    } finally {
      search.finish();
    }
  }
}