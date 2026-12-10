package cn.localledger.app;

import static org.junit.Assert.*;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;
import java.io.File;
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
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowWindowManager;
import org.robolectric.shadows.ShadowWindowManagerImpl;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AutoCaptureHalfSheetAndLinkingTest {

  private Context context;

  @Before
  public void setUp() {
    context = RuntimeEnvironment.getApplication();
    clearState();
  }

  @After
  public void tearDown() {
    CandidatePopup.dismissOwned(context);
    clearState();
  }

  private void clearState() {
    File dbFile = context.getDatabasePath("ledger.db");
    context.deleteDatabase("ledger.db");
    if (dbFile != null) {
      new File(dbFile.getPath() + "-wal").delete();
      new File(dbFile.getPath() + "-shm").delete();
      new File(dbFile.getPath() + "-journal").delete();
    }
    context.getSharedPreferences(BillImportMapper.PREFS_NAME, Context.MODE_PRIVATE)
        .edit().clear().commit();
  }

  private void insertAccount(
      SQLiteDatabase db, String id, String name, String group, String bank, String cardNo, String type, String balance) {
    AccountOverviewController.initTables(db);
    AccountProfiles.ensure(db);
    ContentValues av = new ContentValues();
    av.put("id", id);
    av.put("name", name);
    av.put("account_group", group);
    av.put("bank", bank);
    av.put("icon", "@account:card");
    av.put("balance", balance);
    av.put("sort_order", 0);
    db.insertOrThrow("asset_accounts", null, av);
    AccountProfiles.save(
        db, AccountProfiles.values(id, type, "", "CNY", true, false, false, cardNo));
  }

  @Test
  public void autoCategory_classifiesMerchantsContextIncomeAndHistory() throws Exception {
    assertEquals("meals", AutoCategory.suggest("expenses", "交易成功", "淘宝闪购", "商品说明\n外卖订单").category);
    assertEquals("snacks", AutoCategory.suggest("expenses", "支付成功", "蜜雪冰城", "").category);
    assertEquals("telecommunication", AutoCategory.suggest("expenses", "交易成功", "中国联通", "交费").category);
    assertEquals("billsPayment", AutoCategory.suggest("expenses", "支付成功", "国网电力", "空调电费").category);
    assertEquals("medical", AutoCategory.suggest("expenses", "支付成功", "济南市市中区人民医院", "").category);
    assertEquals("education", AutoCategory.suggest("expenses", "支付成功", "济大云打印中心", "打印费").category);
    assertEquals("clothing", AutoCategory.suggest("expenses", "支付成功", "商户_王慧", "单脱水-110455").category);
    assertEquals("shopping", AutoCategory.suggest("expenses", "支付成功", "校园超市", "").category);

    assertEquals("salary", AutoCategory.suggest("income", "到账成功", "某某公司", "代发工资").category);
    assertEquals("secondHandTrading", AutoCategory.suggest("income", "收款成功", "闲鱼买家", "闲鱼交易").category);
    assertEquals("financialManagement", AutoCategory.suggest("income", "交易成功", "余额宝", "收益发放").category);
    assertEquals("socialRelations", AutoCategory.suggest("income", "已存入零钱", "微信红包-来自张三", "").category);
    assertEquals("meals", AutoCategory.suggest("income", "退款成功", "美团外卖", "").category);

    // Historical bill learning: prior bill for an unknown merchant guides future capture.
    try (Ledger ledger = new Ledger(context)) {
      ledger.insertManualBill(new JSONObject()
          .put("billId", "hist-1")
          .put("transactionTime", 1700000000000L)
          .put("amount", "4.50")
          .put("transactionType", "expenses")
          .put("category", "shopping")
          .put("merchant_name", "济大3637"));
      String cid = ledger.candidate(
          "5.00", "expenses", "支付成功", "支付宝", "济大3637",
          AutoCategory.suggest("expenses", "支付成功", "济大3637"));
      assertNotNull(cid);
      try (Cursor c = ledger.getReadableDatabase().rawQuery(
          "SELECT category, category_reason FROM candidates WHERE id=?", new String[] {cid})) {
        assertTrue(c.moveToFirst());
        assertEquals("shopping", c.getString(0));
        assertTrue(c.getString(1).contains("历史"));
      }
    }
  }

  @Test
  public void accountMatcherAndConfirm_linkBillToAccountAndUpdateBalance() throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      db.beginTransaction();
      try {
        insertAccount(db, "acc_cmb", "招商银行(0772)", "储蓄卡", "招商银行", "0772", "normal", "1000.00");
        insertAccount(db, "acc_wx", "微信零钱", "网络账户", "", "", "normal", "200.00");
        insertAccount(db, "acc_hb", "花呗", "信用账户", "", "", "credit", "0.00");
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }

      assertEquals("acc_cmb", AccountMatcher.resolveAccountId(context, db, "招商银行储蓄卡(0772)", "支付宝"));
      assertEquals("acc_wx", AccountMatcher.resolveAccountId(context, db, "零钱", "微信"));
      assertEquals("acc_hb", AccountMatcher.resolveAccountId(context, db, "花呗", "支付宝"));

      AlipayPageParser.Result parsed = new AlipayPageParser.Result(
          "25.50", "expenses", "交易成功", "瑞幸咖啡", "招商银行储蓄卡(0772)", "202611230001", 1795300000000L);
      String cid = ledger.pageCandidate(parsed, AutoCategory.suggest("expenses", "交易成功", "瑞幸咖啡"));
      assertNotNull(cid);

      ledger.confirm(cid, "meals", true, "acc_cmb", "早上买咖啡", true);

      try (Cursor c = db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", new String[] {"acc_cmb"})) {
        assertTrue(c.moveToFirst());
        assertEquals("974.50", c.getString(0));
      }
      try (Cursor c = db.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {cid})) {
        assertTrue(c.moveToFirst());
        JSONObject bill = new JSONObject(c.getString(0));
        assertEquals("acc_cmb", bill.getString("accountId"));
        assertEquals(1, bill.getInt("accountPostingVersion"));
        assertEquals("早上买咖啡", bill.getString("remarks"));
        assertEquals("meals", bill.getString("category"));
      }
      assertEquals("acc_cmb", BillImportMapper.resolveAccountId(context, "招商银行储蓄卡(0772)"));
    }
  }

  @Test
  public void candidatePopup_rendersHalfScreenSheetAndConfirmsWithRemarkAndAccount() throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      db.beginTransaction();
      try {
        insertAccount(db, "acc_cmb", "招商银行(0772)", "储蓄卡", "招商银行", "0772", "normal", "500.00");
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }

      AlipayPageParser.Result parsed = new AlipayPageParser.Result(
          "18.00", "expenses", "交易成功", "麦当劳", "招商银行储蓄卡(0772)", "202611230002", 1795300010000L);
      String cid = ledger.pageCandidate(parsed, AutoCategory.suggest("expenses", "交易成功", "麦当劳"));
      assertNotNull(cid);

      ServiceController<ScreenCapture> sc = Robolectric.buildService(ScreenCapture.class).create();
      ScreenCapture service = sc.get();
      try {
        CandidatePopup.show(service, true, cid);

        ShadowWindowManager swm = Shadows.shadowOf(
            (WindowManager) service.getSystemService(Context.WINDOW_SERVICE));
        List<View> views = ((ShadowWindowManagerImpl) swm).getViews();
        assertFalse("Half-screen overlay view must be attached", views.isEmpty());
        View root = views.get(views.size() - 1);
        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) root.getLayoutParams();
        assertEquals(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, lp.gravity);
        assertEquals(0, lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);

        EditText remarkInput = findFirstEditText(root);
        assertNotNull("Overlay must include remark input", remarkInput);
        remarkInput.setText("午餐汉堡");

        View confirmBtn = findByText(root, "确认入账");
        assertNotNull("Overlay must include confirm button", confirmBtn);
        confirmBtn.performClick();

        try (Cursor c = db.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {cid})) {
          assertTrue("Bill must be inserted after confirming overlay", c.moveToFirst());
          JSONObject bill = new JSONObject(c.getString(0));
          assertEquals("meals", bill.getString("category"));
          assertEquals("acc_cmb", bill.getString("accountId"));
          assertEquals("午餐汉堡", bill.getString("remarks"));
        }
        try (Cursor c = db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?", new String[] {"acc_cmb"})) {
          assertTrue(c.moveToFirst());
          assertEquals("482.00", c.getString(0));
        }
      } finally {
        CandidatePopup.dismissOwned(service);
        service.onDestroy();
      }
    }
  }

  private static EditText findFirstEditText(View v) {
    if (v instanceof EditText) return (EditText) v;
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        EditText found = findFirstEditText(g.getChildAt(i));
        if (found != null) return found;
      }
    }
    return null;
  }

  private static View findByText(View v, String text) {
    if (v instanceof TextView && text.equals(((TextView) v).getText().toString())) return v;
    if (v instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        View found = findByText(g.getChildAt(i), text);
        if (found != null) return found;
      }
    }
    return null;
  }
}
