package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Dialog;
import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import androidx.viewpager.widget.ViewPager;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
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

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class HomeBillDetailSheetTest {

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

  private static View findHomeBillCard(View root, String title) {
    if (root instanceof ViewGroup && root.hasOnClickListeners()) {
      List<String> texts = new ArrayList<>();
      collectTexts(root, texts);
      if (texts.contains(title)) return root;
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        View found = findHomeBillCard(group.getChildAt(i), title);
        if (found != null) return found;
      }
    }
    return null;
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

  private static long currentMonthNoonMillis() {
    Calendar cal = Calendar.getInstance();
    cal.set(Calendar.HOUR_OF_DAY, 12);
    cal.set(Calendar.MINUTE, 0);
    cal.set(Calendar.SECOND, 0);
    cal.set(Calendar.MILLISECOND, 0);
    return cal.getTimeInMillis();
  }

  @Test
  public void clickingHomeBillOpensHalfScreenBottomSheetWithDetailsAndActions() throws Exception {
    JSONObject bill =
        new JSONObject()
            .put("billId", "home-sheet-bill-1")
            .put("transactionType", "expenses")
            .put("amount", "36.80")
            .put("transactionTime", currentMonthNoonMillis())
            .put("category", "meals")
            .put("merchant_name", "星巴克咖啡")
            .put("remarks", "冰美式")
            .put("paymentSource", "支付宝")
            .put("isDuplicate", false)
            .put("bookId", BookStore.DEFAULT_BOOK_ID);

    try (Ledger ledger = new Ledger(appContext)) {
      ledger.insertManualBill(bill);
    }

    ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
    MainActivity activity = controller.get();
    try {
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      View contentRoot = activity.findViewById(android.R.id.content);
      ViewPager viewPager = null;
      if (contentRoot instanceof ViewGroup) {
        viewPager = findFirstViewPager((ViewGroup) contentRoot);
      }
      assertNotNull(viewPager);
      View homeTab = viewPager.getChildAt(0);
      assertNotNull(homeTab);

      View row = findHomeBillCard(homeTab, "星巴克咖啡");
      assertNotNull("Home bill row should be clickable", row);
      row.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      Dialog latest = ShadowDialog.getLatestDialog();
      assertTrue(
          "Clicking a home bill must open BottomSheetDialog instead of AlertDialog",
          latest instanceof BottomSheetDialog);
      assertFalse(latest instanceof AlertDialog);

      BottomSheetDialog sheet = (BottomSheetDialog) latest;
      assertTrue(sheet.isShowing());

      FrameLayout designBottomSheet =
          sheet.findViewById(com.google.android.material.R.id.design_bottom_sheet);
      assertNotNull(designBottomSheet);
      BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(designBottomSheet);
      int screenHeight = activity.getResources().getDisplayMetrics().heightPixels;
      assertTrue(
          "Bottom sheet peek height should be roughly half screen",
          behavior.getPeekHeight() > 0 && behavior.getPeekHeight() < screenHeight);

      View sheetRoot = sheet.findViewById(android.R.id.content);
      assertNotNull(sheetRoot);
      List<String> sheetTexts = new ArrayList<>();
      collectTexts(sheetRoot, sheetTexts);
      assertTrue(sheetTexts.contains("星巴克咖啡"));
      assertTrue(sheetTexts.contains("−¥36.80"));
      assertTrue(sheetTexts.contains("冰美式"));
      assertTrue(sheetTexts.contains("支付宝"));
      assertTrue(sheetTexts.contains("标记待报销"));
      assertTrue(sheetTexts.contains("拆分账单"));
      assertTrue(sheetTexts.contains("编辑"));
      assertTrue(sheetTexts.contains("删除"));

      // Clicking 编辑 should dismiss the bottom sheet and open EditBillDialog
      TextView editBtn = findTextView(sheetRoot, "编辑");
      assertNotNull(editBtn);
      editBtn.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertFalse(sheet.isShowing());
      Dialog afterEdit = ShadowDialog.getLatestDialog();
      assertTrue(afterEdit instanceof AlertDialog);
      afterEdit.dismiss();
    } finally {
      activity.finish();
    }
  }

  @Test
  public void clickingHomeTransferBillOpensHalfScreenBottomSheet() throws Exception {
    String fromId = "acc-bank-1";
    String toId = "acc-wechat-1";
    try (Ledger ledger = new Ledger(appContext)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountProfiles.ensure(db);
      db.beginTransaction();
      try {
        insertAccount(db, fromId, "招商银行", "储蓄卡", "1000.00");
        insertAccount(db, toId, "微信零钱", "现金", "200.00");
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
      JSONObject transfer =
          new JSONObject()
              .put("billId", "home-sheet-transfer-1")
              .put("transactionType", "transfer")
              .put("transferKind", "account_transfer")
              .put("accountPostingVersion", 2)
              .put("currency", "CNY")
              .put("amount", "120.00")
              .put("transactionTime", currentMonthNoonMillis())
              .put("fromAccountId", fromId)
              .put("toAccountId", toId)
              .put("category", "transfer")
              .put("remarks", "零钱充值")
              .put("isDuplicate", false)
              .put("bookId", BookStore.DEFAULT_BOOK_ID);
      ledger.insertManualBill(transfer);
    }

    ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup();
    MainActivity activity = controller.get();
    try {
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      View contentRoot = activity.findViewById(android.R.id.content);
      ViewPager viewPager = findFirstViewPager((ViewGroup) contentRoot);
      assertNotNull(viewPager);
      View homeTab = viewPager.getChildAt(0);
      assertNotNull(homeTab);

      View row = findHomeBillCard(homeTab, "账户互转");
      assertNotNull("Home transfer row should be clickable", row);
      row.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      Dialog latest = ShadowDialog.getLatestDialog();
      assertTrue(
          "Clicking a home transfer bill must also open BottomSheetDialog",
          latest instanceof BottomSheetDialog);

      BottomSheetDialog sheet = (BottomSheetDialog) latest;
      View sheetRoot = sheet.findViewById(android.R.id.content);
      List<String> sheetTexts = new ArrayList<>();
      collectTexts(sheetRoot, sheetTexts);
      assertTrue(sheetTexts.contains("账户互转"));
      assertTrue(sheetTexts.contains("↔¥120.00"));
      assertTrue(sheetTexts.contains("招商银行"));
      assertTrue(sheetTexts.contains("微信零钱"));
      assertTrue(sheetTexts.contains("零钱充值"));

      // Clicking 删除 dismisses sheet and opens delete confirm dialog; cancelling reopens sheet
      TextView deleteBtn = findTextView(sheetRoot, "删除");
      assertNotNull(deleteBtn);
      deleteBtn.performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertFalse(sheet.isShowing());

      Dialog confirm = ShadowDialog.getLatestDialog();
      assertTrue(confirm instanceof AlertDialog);
      ((AlertDialog) confirm).getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
      Shadows.shadowOf(Looper.getMainLooper()).idle();

      Dialog reopened = ShadowDialog.getLatestDialog();
      assertTrue(
          "Cancelling deletion should reopen the half-screen BottomSheetDialog",
          reopened instanceof BottomSheetDialog);
      reopened.dismiss();
    } finally {
      activity.finish();
    }
  }

  private static void insertAccount(
      SQLiteDatabase db, String id, String name, String group, String balance) {
    ContentValues v = new ContentValues();
    v.put("id", id);
    v.put("name", name);
    v.put("account_group", group);
    v.put("bank", "");
    v.put("icon", "");
    v.put("balance", balance);
    db.insertOrThrow("asset_accounts", null, v);
    AccountProfiles.save(db, AccountProfiles.values(id, "normal", "", "CNY"));
  }

  private static ViewPager findFirstViewPager(ViewGroup root) {
    for (int i = 0; i < root.getChildCount(); i++) {
      View child = root.getChildAt(i);
      if (child instanceof ViewPager) return (ViewPager) child;
      if (child instanceof ViewGroup) {
        ViewPager nested = findFirstViewPager((ViewGroup) child);
        if (nested != null) return nested;
      }
    }
    return null;
  }
}
