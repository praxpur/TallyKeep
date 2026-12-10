package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Dialog;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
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
import org.robolectric.shadows.ShadowDialog;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AccountRecycleBinActivityTest {
  private android.content.Context appContext;

  @Before
  public void setUp() {
    appContext = RuntimeEnvironment.getApplication();
    deleteLedgerFiles();
    try (Ledger ledger = new Ledger(appContext)) {
      ledger.getWritableDatabase();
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

  private void insertTrashedAccount(String id, String name, String group, String balance, long deletedAt)
      throws Exception {
    JSONObject a = new JSONObject();
    a.put("id", id);
    a.put("name", name);
    a.put("account_group", group);
    a.put("balance", balance);
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountRecycleBin.ensure(db);
      ContentValues v = new ContentValues();
      v.put("id", id);
      v.put("raw", a.toString());
      v.put("deleted_at", deletedAt);
      db.insertOrThrow("recycled_accounts", null, v);
    }
  }

  private int trashCount() {
    try (Ledger ledger = new Ledger(appContext);
        Cursor c = ledger.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM recycled_accounts", null)) {
      assertTrue(c.moveToFirst());
      return c.getInt(0);
    }
  }

  private boolean liveAccountExists(String id) {
    try (Ledger ledger = new Ledger(appContext);
        Cursor c = ledger.getReadableDatabase().rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", new String[]{id})) {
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

  private static TextView findText(View root, String text) {
    for (TextView tv : findAll(root, TextView.class)) {
      if (text.equals(tv.getText().toString())) return tv;
    }
    return null;
  }

  private static AlertDialog latestDialog(String reason) {
    Dialog latest = ShadowDialog.getLatestDialog();
    assertNotNull(reason, latest);
    assertTrue(reason, latest instanceof AlertDialog);
    return (AlertDialog) latest;
  }

  @Test
  public void restoreMovesAccountBackToLedger() throws Exception {
    insertTrashedAccount("acc1", "招行储蓄", "储蓄卡", "1200.00", System.currentTimeMillis());
    AccountRecycleBinActivity activity =
        Robolectric.buildActivity(AccountRecycleBinActivity.class).setup().get();
    try {
      View root = activity.findViewById(android.R.id.content);
      RecyclerView rv = findAll(root, RecyclerView.class).get(0);
      layoutRecycler(rv);
      assertEquals(1, rv.getAdapter().getItemCount());
      assertNotNull(findText(root, "共 1 个已删除账户"));

      View row = findByDescription(root, "招行储蓄 ¥1200.00 未选中");
      assertNotNull(row);
      row.performClick();
      layoutRecycler(rv);
      assertNotNull(findText(root, "已选 1 个"));
      MaterialCheckBox check = findAll(rv.getChildAt(0), MaterialCheckBox.class).get(0);
      assertTrue(check.isChecked());

      View restoreBtn = findClickableWithText(root, "恢复");
      assertNotNull(restoreBtn);
      assertTrue(restoreBtn.isEnabled());
      restoreBtn.performClick();
      latestDialog("恢复必须二次确认")
          .getButton(DialogInterface.BUTTON_POSITIVE)
          .performClick();
      Shadows.shadowOf(activity.getMainLooper()).idle();

      assertTrue(liveAccountExists("acc1"));
      assertEquals(0, trashCount());
      layoutRecycler(rv);
      assertEquals(0, rv.getAdapter().getItemCount());
      assertNotNull(findText(root, "回收站暂无账户"));
      assertNotNull(findText(root, "共 0 个已删除账户"));
    } finally {
      activity.finish();
    }
  }

  @Test
  public void permanentDeleteClearsAccountLevelRecords() throws Exception {
    insertTrashedAccount("acc2", "旧钱包", "现金", "0.00", System.currentTimeMillis());
    AccountRecycleBinActivity activity =
        Robolectric.buildActivity(AccountRecycleBinActivity.class).setup().get();
    try {
      View root = activity.findViewById(android.R.id.content);
      RecyclerView rv = findAll(root, RecyclerView.class).get(0);
      layoutRecycler(rv);
      View row = findByDescription(root, "旧钱包 ¥0.00 未选中");
      assertNotNull(row);
      row.performClick();
      layoutRecycler(rv);

      View deleteBtn = findClickableWithText(root, "永久删除");
      assertNotNull(deleteBtn);
      assertTrue(deleteBtn.isEnabled());
      deleteBtn.performClick();
      latestDialog("永久删除必须二次确认")
          .getButton(DialogInterface.BUTTON_POSITIVE)
          .performClick();
      Shadows.shadowOf(activity.getMainLooper()).idle();

      assertEquals(0, trashCount());
      assertFalse(liveAccountExists("acc2"));
    } finally {
      activity.finish();
    }
  }

  @Test
  public void tabsSwitchBetweenTheThreeRecycleBins() {
    AccountRecycleBinActivity activity =
        Robolectric.buildActivity(AccountRecycleBinActivity.class).setup().get();
    try {
      View root = activity.findViewById(android.R.id.content);
      assertNotNull(findByDescription(root, "账单回收站"));
      assertNotNull(findByDescription(root, "账本回收站"));
      View booksTab = findByDescription(root, "账本回收站");
      booksTab.performClick();
      android.content.Intent started = Shadows.shadowOf(activity).getNextStartedActivity();
      assertNotNull(started);
      assertEquals(BookRecycleBinActivity.class.getName(), started.getComponent().getClassName());
    } finally {
      activity.finish();
    }
  }
}
