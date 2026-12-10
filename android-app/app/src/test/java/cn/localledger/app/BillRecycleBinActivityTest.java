package cn.localledger.app;

import static org.junit.Assert.*;

import androidx.appcompat.app.AlertDialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.app.Dialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.checkbox.MaterialCheckBox;
import java.io.File;
import java.util.ArrayList;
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
import org.robolectric.shadows.ShadowDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class BillRecycleBinActivityTest {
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

  private void insertTrash(
      String id, String txType, String category, String amount, String merchant, long deletedAt)
      throws Exception {
    insertTrash(id, txType, category, amount, merchant, deletedAt, "");
  }

  private void insertTrash(
      String id,
      String txType,
      String category,
      String amount,
      String merchant,
      long deletedAt,
      String refundOf)
      throws Exception {
    JSONObject b = new JSONObject();
    b.put("billId", id);
    b.put("transactionType", txType);
    b.put("category", category);
    b.put("amount", amount);
    b.put("merchant_name", merchant);
    b.put("transactionTime", deletedAt - 86400000L);
    if (!refundOf.isEmpty()) b.put("refundOf", refundOf);
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      BillRecycleBin.ensure(db);
      ContentValues v = new ContentValues();
      v.put("id", id);
      v.put("transaction_time", deletedAt - 86400000L);
      v.put("raw", b.toString());
      v.put("deleted_at", deletedAt);
      db.insertOrThrow("recycled_bills", null, v);
    }
  }

  private int trashCount() throws Exception {
    try (Ledger ledger = new Ledger(appContext);
        Cursor c = ledger.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM recycled_bills", null)) {
      assertTrue(c.moveToFirst());
      return c.getInt(0);
    }
  }

  private boolean liveBillExists(String id) throws Exception {
    try (Ledger ledger = new Ledger(appContext);
        Cursor c =
            ledger.getReadableDatabase().rawQuery("SELECT 1 FROM bills WHERE id=?", new String[] {id})) {
      return c.moveToFirst();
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
    if (root instanceof TextView
        && text.equals(((TextView) root).getText().toString())
        && root.hasOnClickListeners()) {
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

  /** MaterialAlertDialogBuilder produces androidx dialogs, which ShadowAlertDialog does not track. */
  private static AlertDialog latestConfirmDialog(String reason) {
    Dialog latest = ShadowDialog.getLatestDialog();
    assertNotNull(reason + " must ask for confirmation", latest);
    assertTrue(reason + " must ask for confirmation", latest instanceof AlertDialog);
    return (AlertDialog) latest;
  }

  private static TextView findText(View root, String text) {
    for (TextView tv : findAll(root, TextView.class)) {
      if (text.equals(tv.getText().toString())) return tv;
    }
    return null;
  }

  @Test
  public void drawerEntryLaunchesFullScreenRecycleBinWithoutDialog() {
    MainActivity activity = Robolectric.buildActivity(MainActivity.class).setup().get();
    try {
      View root = activity.findViewById(android.R.id.content);
      View entry = findByDescription(root, "回收站");
      assertNotNull(entry);
      entry.performClick();

      Intent started = Shadows.shadowOf(activity).getNextStartedActivity();
      assertNotNull(started);
      assertEquals(BillRecycleBinActivity.class.getName(), started.getComponent().getClassName());
      assertNull(
          "Recycle bin must not open a small floating dialog",
          ShadowAlertDialog.getLatestAlertDialog());
    } finally {
      activity.finish();
    }
  }

  @Test
  public void selectionIndicatorsAndBulkRestoreMoveBillsBackToLedger() throws Exception {
    long now = System.currentTimeMillis();
    insertTrash("b1", "expenses", "other", "25.00", "瑞幸咖啡", now - 1000);
    insertTrash("b2", "expenses", "other", "18.50", "瑞幸早餐", now - 2000);
    insertTrash("b3", "income", "salary", "5000.00", "工资", now - 3000);

    BillRecycleBinActivity activity =
        Robolectric.buildActivity(BillRecycleBinActivity.class).setup().get();
    try {
      View root = activity.findViewById(android.R.id.content);
      assertNull(ShadowAlertDialog.getLatestAlertDialog());
      RecyclerView rv = findAll(root, RecyclerView.class).get(0);
      layoutRecycler(rv);
      assertEquals(3, rv.getAdapter().getItemCount());

      View firstRow = rv.getChildAt(0);
      MaterialCheckBox firstCheck = findAll(firstRow, MaterialCheckBox.class).get(0);
      assertNotNull(firstCheck.getButtonTintList());
      assertFalse(firstCheck.isChecked());
      assertFalse(firstRow.isSelected());

      firstRow.performClick();
      layoutRecycler(rv);
      firstRow = rv.getChildAt(0);
      assertTrue(findAll(firstRow, MaterialCheckBox.class).get(0).isChecked());
      assertTrue(firstRow.isSelected());
      rv.getChildAt(1).performClick();
      layoutRecycler(rv);
      assertTrue(findAll(rv.getChildAt(1), MaterialCheckBox.class).get(0).isChecked());
      assertNotNull(findText(root, "已选 2 笔"));

      View restoreBtn = findClickableWithText(root, "恢复");
      assertNotNull(restoreBtn);
      assertTrue(restoreBtn.isEnabled());
      restoreBtn.performClick();
      AlertDialog confirm = latestConfirmDialog("恢复");
      assertTrue(confirm.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled());
      confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      Shadows.shadowOf(activity.getMainLooper()).idle();

      assertTrue(liveBillExists("b1"));
      assertTrue(liveBillExists("b2"));
      assertFalse(liveBillExists("b3"));
      assertEquals(1, trashCount());
      layoutRecycler(rv);
      assertEquals(1, rv.getAdapter().getItemCount());
      assertNotNull(findText(root, "已选 0 笔"));
      assertNotNull(findText(root, "共 1 笔已删除账单"));
    } finally {
      activity.finish();
    }
  }

  @Test
  public void selectAllClearAndPermanentDeleteRespectRefundGuardThenShowEmptyState()
      throws Exception {
    long now = System.currentTimeMillis();
    insertTrash("p1", "expenses", "other", "20.00", "原单", now - 1000);
    insertTrash("r1", "expenses", "other", "5.00", "退款单", now - 500, "p1");

    BillRecycleBinActivity activity =
        Robolectric.buildActivity(BillRecycleBinActivity.class).setup().get();
    try {
      View root = activity.findViewById(android.R.id.content);
      RecyclerView rv = findAll(root, RecyclerView.class).get(0);
      layoutRecycler(rv);
      assertEquals(2, rv.getAdapter().getItemCount());

      MaterialCheckBox selectAll = null;
      for (MaterialCheckBox cb : findAll(root, MaterialCheckBox.class)) {
        if ("全选".equals(cb.getText().toString())) {
          selectAll = cb;
          break;
        }
      }
      assertNotNull(selectAll);
      selectAll.performClick();
      assertNotNull(findText(root, "已选 2 笔"));
      View clearBtn = findClickableWithText(root, "清空选择");
      assertNotNull(clearBtn);
      clearBtn.performClick();
      assertNotNull(findText(root, "已选 0 笔"));
      // notifyDataSetChanged invalidates adapter positions until the next layout pass.
      layoutRecycler(rv);

      // Deleting the refund parent first must fail while its refund child is trashed.
      View parentRow = findByDescription(root, "原单 −¥20.00 未选中");
      assertNotNull(parentRow);
      parentRow.performClick();
      layoutRecycler(rv);
      assertNotNull(findText(root, "已选 1 笔"));
      View deleteBtn = findClickableWithText(root, "永久删除");
      assertNotNull(deleteBtn);
      assertTrue(deleteBtn.isEnabled());
      deleteBtn.performClick();
      AlertDialog confirm = latestConfirmDialog("永久删除");
      confirm.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
      Shadows.shadowOf(activity.getMainLooper()).idle();
      assertEquals(2, trashCount());

      // Refund child deletes cleanly, then the parent becomes deletable.
      layoutRecycler(rv);
      View childRow = findByDescription(root, "退款 · 退款单 −¥5.00 未选中");
      assertNotNull(childRow);
      childRow.performClick();
      layoutRecycler(rv);
      findClickableWithText(root, "永久删除").performClick();
      latestConfirmDialog("永久删除")
          .getButton(DialogInterface.BUTTON_POSITIVE)
          .performClick();
      Shadows.shadowOf(activity.getMainLooper()).idle();
      assertEquals(1, trashCount());

      layoutRecycler(rv);
      View remainingRow = findByDescription(root, "原单 −¥20.00 未选中");
      assertNotNull(remainingRow);
      remainingRow.performClick();
      layoutRecycler(rv);
      findClickableWithText(root, "永久删除").performClick();
      latestConfirmDialog("永久删除")
          .getButton(DialogInterface.BUTTON_POSITIVE)
          .performClick();
      Shadows.shadowOf(activity.getMainLooper()).idle();
      assertEquals(0, trashCount());

      assertNotNull(findText(root, "回收站暂无账单"));
      assertEquals(View.GONE, rv.getVisibility());
      assertNotNull(findText(root, "已选 0 笔"));
    } finally {
      activity.finish();
    }
  }
}