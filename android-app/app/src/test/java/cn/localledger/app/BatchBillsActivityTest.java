package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.radiobutton.MaterialRadioButton;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
import org.robolectric.shadows.ShadowAlertDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class BatchBillsActivityTest {
  private Context appContext;

  @Before
  public void setUp() {
    appContext = RuntimeEnvironment.getApplication();
    resetDb();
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

  private void resetDb() {
    deleteLedgerFiles();
    try (Ledger ledger = new Ledger(appContext)) {
      ledger.getWritableDatabase();
    }
  }

  private void insertBill(
      String id, String txType, String category, String amount, String merchant, long timeMs)
      throws Exception {
    JSONObject b = new JSONObject();
    b.put("billId", id);
    b.put("transactionType", txType);
    b.put("category", category);
    b.put("amount", amount);
    b.put("merchant_name", merchant);
    b.put("transactionTime", timeMs);
    if ("transfer".equals(txType)) {
      b.put("accountPostingVersion", 2);
      b.put("fromAccountId", "a1");
      b.put("toAccountId", "a2");
    }
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ContentValues v = new ContentValues();
      v.put("id", id);
      v.put("transaction_time", timeMs);
      v.put("raw", b.toString());
      db.insertOrThrow("bills", null, v);
    }
  }

  private String readCategory(String id) throws Exception {
    try (Ledger ledger = new Ledger(appContext);
        Cursor c =
            ledger
                .getReadableDatabase()
                .rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {id})) {
      assertTrue(c.moveToFirst());
      return new JSONObject(c.getString(0)).optString("category");
    }
  }

  private static void layoutRecycler(RecyclerView rv) {
    rv.measure(
        View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST));
    rv.layout(0, 0, 1080, Math.max(800, rv.getMeasuredHeight()));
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

  private static View findByDescription(View root, String description) {
    if (description.equals(
        root.getContentDescription() == null ? "" : root.getContentDescription().toString())) {
      return root;
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = findByDescription(group.getChildAt(i), description);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static View findClickableWithText(View root, String text) {
    if (root instanceof TextView && text.equals(((TextView) root).getText().toString()) && root.hasOnClickListeners()) {
      return root;
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = findClickableWithText(group.getChildAt(i), text);
        if (found != null) return found;
      }
    }
    return null;
  }

  private static TextView findText(View root, String text) {
    for (TextView tv : findAll(root, TextView.class)) {
      if (text.equals(tv.getText().toString())) return tv;
    }
    return null;
  }

  @Test
  public void mainDrawerBatchEditLaunchesFullScreenActivityWithoutDialog() {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    try {
      View root = activity.findViewById(android.R.id.content);
      View entry = findByDescription(root, "批量编辑");
      assertNotNull(entry);
      entry.performClick();

      Intent started = Shadows.shadowOf(activity).getNextStartedActivity();
      assertNotNull(started);
      assertEquals(BatchBillsActivity.class.getName(), started.getComponent().getClassName());
      assertNull("Batch edit must not open a small floating dialog", ShadowAlertDialog.getLatestAlertDialog());
    } finally {
      activity.finish();
    }
  }

  @Test
  public void selectionIndicatorUpdatesAndFullScreenCategoryEditPersistsAtomically()
      throws Exception {
    long now = System.currentTimeMillis();
    insertBill("b1", "expenses", "other", "25.00", "瑞幸咖啡", now - 1000);
    insertBill("b2", "expenses", "other", "18.50", "瑞幸早餐", now - 2000);
    insertBill("b3", "income", "salary", "5000.00", "工资", now - 3000);
    insertBill("b4", "transfer", "transfer", "100.00", "转账", now - 4000);

    BatchBillsActivity activity = Robolectric.buildActivity(BatchBillsActivity.class).setup().get();
    try {
      View root = activity.findViewById(android.R.id.content);
      List<RecyclerView> rvs = findAll(root, RecyclerView.class);
      assertEquals(1, rvs.size());
      RecyclerView rv = rvs.get(0);
      layoutRecycler(rv);

      // Transfer bill is excluded -> 3 editable bills
      assertEquals(3, rv.getAdapter().getItemCount());

      // Every visible bill row must have a tinted MaterialCheckBox selection indicator
      View firstRow = rv.getChildAt(0);
      assertNotNull(firstRow);
      List<MaterialCheckBox> rowChecks = findAll(firstRow, MaterialCheckBox.class);
      assertEquals(1, rowChecks.size());
      MaterialCheckBox firstCheck = rowChecks.get(0);
      assertNotNull(firstCheck.getButtonTintList());
      assertFalse(firstCheck.isChecked());
      assertFalse(firstRow.isSelected());

      // Tap first and second rows -> selection indicator turns checked and selected
      firstRow.performClick();
      layoutRecycler(rv);
      firstRow = rv.getChildAt(0);
      firstCheck = findAll(firstRow, MaterialCheckBox.class).get(0);
      assertTrue("Row checkbox must reflect selected state", firstCheck.isChecked());
      assertTrue("Row must expose selected highlight state", firstRow.isSelected());

      View secondRow = rv.getChildAt(1);
      secondRow.performClick();
      layoutRecycler(rv);
      assertTrue(findAll(rv.getChildAt(1), MaterialCheckBox.class).get(0).isChecked());
      assertNotNull(findText(root, "已选 2 笔"));

      // Proceed to full-screen category selection step (no floating dialog)
      View nextBtn = findClickableWithText(root, "选择分类");
      assertNotNull(nextBtn);
      assertTrue(nextBtn.isEnabled());
      nextBtn.performClick();
      assertNull(ShadowAlertDialog.getLatestAlertDialog());
      assertNotNull(findText(root, "选择目标分类"));

      // Back button returns to Step 0 instead of closing activity
      activity.onBackPressed();
      assertFalse(activity.isFinishing());
      assertNotNull(findText(root, "批量编辑"));

      // Enter category step again and select 餐饮 (meals)
      findClickableWithText(root, "选择分类").performClick();
      View mealsRow = findByDescription(root, "餐饮");
      assertNotNull(mealsRow);
      List<MaterialRadioButton> radios = findAll(mealsRow, MaterialRadioButton.class);
      assertEquals(1, radios.size());
      assertFalse(radios.get(0).isChecked());

      mealsRow.performClick();
      View selectedMealsRow = findByDescription(root, "餐饮 已选中");
      assertNotNull("Category row must have explicit selection indicator", selectedMealsRow);
      assertTrue(findAll(selectedMealsRow, MaterialRadioButton.class).get(0).isChecked());

      // Apply update
      MaterialButton applyBtn = null;
      for (MaterialButton btn : findAll(root, MaterialButton.class)) {
        if (btn.getText().toString().startsWith("确认改为")) {
          applyBtn = btn;
          break;
        }
      }
      assertNotNull(applyBtn);
      assertTrue(applyBtn.isEnabled());
      applyBtn.performClick();

      // Verify atomic DB update and Step 0 refresh
      assertEquals("meals", readCategory("b1"));
      assertEquals("meals", readCategory("b2"));
      assertEquals("salary", readCategory("b3"));
      assertEquals("transfer", readCategory("b4"));
      assertNotNull(findText(root, "批量编辑"));
      assertNotNull(findText(root, "已选 0 笔"));
    } finally {
      activity.finish();
    }
  }

  @Test
  public void searchAndFilterChipsWorkWithSelectAllAndAtomicTransferGuard() throws Exception {
    long now = System.currentTimeMillis();
    insertBill("b1", "expenses", "other", "20.00", "地铁", now - 1000);
    insertBill("b2", "income", "salary", "3000.00", "公司发薪", now - 2000);
    insertBill("b3", "transfer", "transfer", "50.00", "卡内互转", now - 3000);

    BatchBillsActivity activity = Robolectric.buildActivity(BatchBillsActivity.class).setup().get();
    try {
      View root = activity.findViewById(android.R.id.content);
      RecyclerView rv = findAll(root, RecyclerView.class).get(0);
      assertEquals(2, rv.getAdapter().getItemCount());

      // Filter by 收入
      findClickableWithText(root, "收入").performClick();
      assertEquals(1, rv.getAdapter().getItemCount());

      // Filter by 全部 and search "地铁"
      findClickableWithText(root, "全部").performClick();
      assertEquals(2, rv.getAdapter().getItemCount());

      EditText searchInput = findAll(root, EditText.class).get(0);
      searchInput.setText("地铁");
      assertEquals(1, rv.getAdapter().getItemCount());

      // Select all in filtered view -> selects 1 bill
      MaterialCheckBox selectAll = null;
      for (MaterialCheckBox cb : findAll(root, MaterialCheckBox.class)) {
        if ("全选".equals(cb.getText().toString())) {
          selectAll = cb;
          break;
        }
      }
      assertNotNull(selectAll);
      selectAll.performClick();
      assertNotNull(findText(root, "已选 1 笔"));

      // Clear selection button clears selection
      View clearBtn = findClickableWithText(root, "清空选择");
      assertNotNull(clearBtn);
      clearBtn.performClick();
      assertNotNull(findText(root, "已选 0 笔"));
    } finally {
      activity.finish();
    }

    // Transfer bill must be rejected atomically
    try {
      BatchBills.applyCategoryUpdate(appContext, Arrays.asList("b1", "b3"), "meals");
      fail("Transfer bill must not be updated");
    } catch (IllegalStateException expected) {
      assertTrue(expected.getMessage().contains("转账"));
    }
    assertEquals("other", readCategory("b1"));
    assertEquals("transfer", readCategory("b3"));

    // Missing bill must roll back atomically
    try {
      BatchBills.applyCategoryUpdate(appContext, Arrays.asList("b1", "missing_id"), "meals");
      fail("Missing bill must fail transaction");
    } catch (IllegalStateException expected) {
      assertTrue(expected.getMessage().contains("不存在"));
    }
    assertEquals("other", readCategory("b1"));
  }
}
