package cn.localledger.app;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.io.File;
import java.util.Collections;
import java.util.List;
import org.json.JSONArray;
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

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class Phase2CaptureParsersTest {

  private Context appContext;

  public static class TestScreenCapture extends ScreenCapture {
    AccessibilityNodeInfo mockActiveRoot;
    List<AccessibilityWindowInfo> mockWindows = Collections.emptyList();
    int extractTextCount;

    @Override
    public AccessibilityNodeInfo getRootInActiveWindow() {
      return mockActiveRoot;
    }

    @Override
    public List<AccessibilityWindowInfo> getWindows() {
      return mockWindows;
    }

    @Override
    public String extractText(AccessibilityNodeInfo root, boolean visibleOnly) {
      extractTextCount++;
      return super.extractText(root, visibleOnly);
    }
  }

  @Before
  public void setUp() {
    appContext = RuntimeEnvironment.getApplication();
    clearState();
  }

  @After
  public void tearDown() {
    clearState();
  }

  private void clearState() {
    File dbFile = appContext.getDatabasePath("ledger.db");
    appContext.deleteDatabase("ledger.db");
    if (dbFile != null) {
      new File(dbFile.getPath() + "-wal").delete();
      new File(dbFile.getPath() + "-shm").delete();
      new File(dbFile.getPath() + "-journal").delete();
    }
    appContext.getSharedPreferences("auto_custom_pkgs", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("automatic_capture", Context.MODE_PRIVATE).edit().clear().commit();
    appContext.getSharedPreferences("sms_capture", Context.MODE_PRIVATE).edit().clear().commit();
  }

  private int countCandidates() {
    try (Ledger ledger = new Ledger(appContext);
        Cursor c = ledger.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM candidates", null)) {
      return c.moveToFirst() ? c.getInt(0) : 0;
    }
  }

  @Test
  public void wechatNotificationParser_supportsCommasAndBlocksChatsAndNegativeStatuses() {
    WechatNotificationParser.Result exp =
        WechatNotificationParser.parse("微信支付", "微信支付：已支付¥1,200.00");
    assertNotNull(exp);
    assertEquals("1200.00", exp.amount);
    assertEquals("expenses", exp.direction);

    WechatNotificationParser.Result col =
        WechatNotificationParser.parse("微信收款助手", "个人收款码到账¥2,500.50");
    assertNotNull(col);
    assertEquals("2500.50", col.amount);
    assertEquals("income", col.direction);

    WechatNotificationParser.Result refund =
        WechatNotificationParser.parse("服务通知", "已收到退款1,050.00元");
    assertNotNull(refund);
    assertEquals("1050.00", refund.amount);
    assertEquals("income", refund.direction);

    WechatNotificationParser.Result fallback =
        WechatNotificationParser.parse("微信支付", "付款金额 ¥3,000.00");
    assertNotNull(fallback);
    assertEquals("3000.00", fallback.amount);
    assertEquals("expenses", fallback.direction);

    WechatNotificationParser.Result countSuffix =
        WechatNotificationParser.parse("微信支付 (2条)", "微信支付：已支付¥18.80");
    assertNotNull(countSuffix);
    assertEquals("18.80", countSuffix.amount);

    // Ordinary chats and group names mimicking WeChat Pay must be ignored
    assertNull(WechatNotificationParser.parse("张三", "已支付¥50.00"));
    assertNull(WechatNotificationParser.parse("张三", "微信支付收款100.00元"));
    assertNull(WechatNotificationParser.parse("张三", "已收到退款20.00元"));
    assertNull(WechatNotificationParser.parse("微信支付交流群", "已支付¥1,200.00"));
    assertNull(WechatNotificationParser.parse("微信支付(5)", "微信支付：已支付¥50.00"));
    assertNull(WechatNotificationParser.parse("老王-微信收款", "收款到账¥88.00"));

    // Negative / non-completed statuses must be ignored even from trusted titles
    assertNull(WechatNotificationParser.parse("微信支付", "支付失败：订单金额¥99.00"));
    assertNull(WechatNotificationParser.parse("服务通知", "付款失败，需支付¥199.00"));
    assertNull(WechatNotificationParser.parse("微信支付", "订单已取消，原支付¥50.00"));
    assertNull(WechatNotificationParser.parse("服务通知", "交易关闭 ¥88.00"));
    assertNull(WechatNotificationParser.parse("微信支付", "待支付 ¥120.00"));
    assertNull(WechatNotificationParser.parse("微信支付", "微信支付：已支付¥0.00"));
  }

  @Test
  public void smsCapture_supportsCommasFiltersOtpNegativeMarketingAndEmptySenders() {
    SmsCapture.Parsed commaCny =
        SmsCapture.parseBody("【招商银行】您尾号1234卡消费人民币1,234.56元，可用额度50000.00元");
    assertNotNull(commaCny);
    assertEquals("1234.56", commaCny.amount);
    assertEquals("expenses", commaCny.direction);

    SmsCapture.Parsed commaIncome =
        SmsCapture.parseBody("【工商银行】您尾号8888账户转入¥25,000.00");
    assertNotNull(commaIncome);
    assertEquals("25000.00", commaIncome.amount);
    assertEquals("income", commaIncome.direction);

    SmsCapture.Parsed commaInteger =
        SmsCapture.parseBody("【建设银行】您尾号0001卡支出10,500元");
    assertNotNull(commaInteger);
    assertEquals("10500", commaInteger.amount);
    assertEquals("expenses", commaInteger.direction);

    SmsCapture.Parsed validRefund =
        SmsCapture.parseBody("【中国银行】您尾号2222卡退款入账1,000.50元（商户退回）");
    assertNotNull(validRefund);
    assertEquals("1000.50", validRefund.amount);
    assertEquals("income", validRefund.direction);

    // Malformed comma/decimal numbers must not truncate to a wrong integer
    assertNull(SmsCapture.parseBody("【招商银行】消费¥1,2345"));
    assertNull(SmsCapture.parseBody("【招商银行】消费12.345元"));

    // OTP / negative-status / billing / marketing SMS must be filtered
    assertNull(SmsCapture.parseBody("【招商银行】您消费100.00元的验证码为654321"));
    assertNull(SmsCapture.parseBody("【工商银行】动态码882190，用于支付¥500.00"));
    assertNull(SmsCapture.parseBody("【建设银行】您尾号1234卡消费¥200.00交易失败（余额不足）"));
    assertNull(SmsCapture.parseBody("【招商银行】本期账单应还1,500.00元，最低还款150.00元"));
    assertNull(SmsCapture.parseBody("【中信银行】消费100元最高返50元立减金"));

    // Blank senders preference must never match empty/unknown originating addresses
    assertFalse(SmsCapture.isSenderAllowed("", ""));
    assertFalse(SmsCapture.isSenderAllowed("\n  \n", ""));
    assertFalse(SmsCapture.isSenderAllowed("95555\n95588", ""));
    assertFalse(SmsCapture.isSenderAllowed("95555\n95588", "10086"));
    assertTrue(SmsCapture.isSenderAllowed("95555\n95588", "95588"));
    assertTrue(SmsCapture.isSenderAllowed(" 95555 \n 95588 ", "95555"));
  }

  @Test
  public void autoCategory_preservesDigitAndYouMerchantsWhileRejectingPureAmounts() {
    assertEquals("7-11便利店", AutoCategory.merchant("支付宝", "你在7-11便利店有一笔12.50元的支出"));
    assertEquals("7-11", AutoCategory.merchant("微信", "收款方：7-11"));
    assertEquals("铁路12306", AutoCategory.merchant("支付宝", "你在铁路12306有一笔120.00元的支出"));
    assertEquals("85度C", AutoCategory.merchant("微信", "商户名称：85度C"));
    assertEquals("7MA出行", AutoCategory.merchant("支付宝", "你在7MA出行有一笔2.00元的支出"));
    assertEquals("有家便利店", AutoCategory.merchant("支付宝", "你在有家便利店有一笔15.00元的支出"));
    assertEquals(
        "有意思书店(有家店)",
        AutoCategory.merchant("支付宝", "在有意思书店(有家店)有一笔35.00元的支出"));

    assertEquals("", AutoCategory.merchant("微信", "收款方：100"));
    assertEquals("", AutoCategory.merchant("微信", "收款方：100.00"));
    assertEquals("", AutoCategory.merchant("微信", "收款方：-28.50"));
    assertEquals("", AutoCategory.merchant("微信", "收款方：1,200.00"));
    assertEquals("", AutoCategory.merchant("微信", "收款方：¥28.50"));
    assertEquals("", AutoCategory.merchant("微信", "收款方：28.50元"));
    assertEquals("", AutoCategory.merchant("微信", "收款方：人民币 50.00元"));
  }

  @Test
  public void screenCapture_cachesCustomPackagesAndAvoidsDoubleTraversal() throws Exception {
    ServiceController<TestScreenCapture> controller =
        Robolectric.buildService(TestScreenCapture.class).create();
    TestScreenCapture service = controller.get();
    try {
      for (int i = 0; i < 20; i++) {
        AccessibilityEvent ev = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        ev.setPackageName("com.example.browser");
        service.onAccessibilityEvent(ev);
        ev.recycle();
      }
      assertEquals("Custom package rules should be parsed only once across repeated events",
          1, service.customPackageParseCount);

      // Update custom package rules in SharedPreferences; listener must invalidate cache immediately.
      JSONArray arr = new JSONArray().put(new JSONObject()
          .put("packageName", "com.example.wallet")
          .put("label", "示例钱包")
          .put("enabled", true)
          .put("builtin", false));
      SharedPreferences prefs = appContext.getSharedPreferences("auto_custom_pkgs", Context.MODE_PRIVATE);
      prefs.edit().putString("rules_json", arr.toString()).commit();

      assertTrue(service.supported("com.example.wallet"));
      assertEquals(2, service.customPackageParseCount);

      // Avoid double-traversing active window when getRootInActiveWindow() and getWindows() share windowId
      String longVisibleChat =
          "这是一段超过一百个字符的微信普通聊天页面测试文本用于验证同一窗口不会被重复遍历两次，"
              + "这里继续补充更多中文和英文测试内容1234567890以确保可见文本长度严格大于八十个字符阈值从而避免回退到全量遍历。";
      assertTrue(longVisibleChat.length() >= 80);

      AccessibilityWindowInfo win7 = AccessibilityWindowInfo.obtain();
      Shadows.shadowOf(win7).setId(7);
      AccessibilityNodeInfo activeRoot = AccessibilityNodeInfo.obtain();
      activeRoot.setPackageName("com.tencent.mm");
      activeRoot.setVisibleToUser(true);
      activeRoot.setText(longVisibleChat);
      Shadows.shadowOf(activeRoot).setAccessibilityWindowInfo(win7);

      AccessibilityWindowInfo win8 = AccessibilityWindowInfo.obtain();
      Shadows.shadowOf(win8).setId(8);
      AccessibilityNodeInfo dupRoot = AccessibilityNodeInfo.obtain();
      dupRoot.setPackageName("com.tencent.mm");
      dupRoot.setVisibleToUser(true);
      dupRoot.setText(longVisibleChat);
      Shadows.shadowOf(dupRoot).setAccessibilityWindowInfo(win7);
      Shadows.shadowOf(win8).setRoot(dupRoot);

      service.mockActiveRoot = activeRoot;
      service.mockWindows = Collections.singletonList(win8);
      service.inspectActiveWindow();

      assertEquals("Duplicate windowId root must not be extracted twice", 1, service.extractTextCount);

      // Also verify direct matching w.getId() == activeWindowId skips w.getRoot() extraction cleanly
      AccessibilityNodeInfo activeRoot2 = AccessibilityNodeInfo.obtain();
      activeRoot2.setPackageName("com.tencent.mm");
      activeRoot2.setVisibleToUser(true);
      activeRoot2.setText(longVisibleChat);
      Shadows.shadowOf(activeRoot2).setAccessibilityWindowInfo(win7);
      AccessibilityNodeInfo dupRoot2 = AccessibilityNodeInfo.obtain();
      dupRoot2.setPackageName("com.tencent.mm");
      dupRoot2.setVisibleToUser(true);
      dupRoot2.setText(longVisibleChat);
      Shadows.shadowOf(dupRoot2).setAccessibilityWindowInfo(win7);
      Shadows.shadowOf(win7).setRoot(dupRoot2);

      service.extractTextCount = 0;
      service.mockActiveRoot = activeRoot2;
      service.mockWindows = Collections.singletonList(win7);
      service.inspectActiveWindow();

      assertEquals("Matching AccessibilityWindowInfo id must not extract twice", 1, service.extractTextCount);
    } finally {
      service.onDestroy();
    }
  }

  @Test
  public void screenCapture_dedupsAlipayWithoutOrderAndResetsWechatOnLauncherSwitch() {
    ServiceController<TestScreenCapture> controller =
        Robolectric.buildService(TestScreenCapture.class).create();
    TestScreenCapture service = controller.get();
    try {
      String alipayNoOrder = String.join("\n",
          "账单详情",
          "瑞幸咖啡",
          "-18.00",
          "交易成功",
          "支付时间",
          "2026-11-22 10:00:00");
      assertTrue(service.handleCapturedText("com.eg.android.AlipayGphone", 10, alipayNoOrder));
      assertEquals(1, countCandidates());

      // Backdate observed_at past Ledger's 5s DB window; ScreenCapture's in-memory dedup must still suppress
      try (Ledger ledger = new Ledger(appContext)) {
        SQLiteDatabase db = ledger.getWritableDatabase();
        db.execSQL("UPDATE candidates SET observed_at = observed_at - 10000");
      }
      assertFalse(service.handleCapturedText("com.eg.android.AlipayGphone", 10, alipayNoOrder));
      assertEquals(1, countCandidates());

      // WeChat result without orderNumber/explicitTime: first payment creates candidate
      String wechatSendResult = String.join("\n",
          "支付成功",
          "微信红包",
          "￥",
          "10.00",
          "完成");
      assertTrue(service.handleCapturedText("com.tencent.mm", 11, wechatSendResult));
      assertEquals(2, countCandidates());

      try (Ledger ledger = new Ledger(appContext)) {
        ledger.getWritableDatabase().execSQL("UPDATE candidates SET observed_at = observed_at - 10000");
      }
      // Transient SystemUI / own popup window state changes must NOT reset WeChat dedup while staying in WeChat
      AccessibilityEvent sysUiEvent = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
      sysUiEvent.setPackageName("com.android.systemui");
      service.onAccessibilityEvent(sysUiEvent);
      sysUiEvent.recycle();

      AccessibilityEvent ownPopupEvent = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
      ownPopupEvent.setPackageName(appContext.getPackageName());
      service.onAccessibilityEvent(ownPopupEvent);
      ownPopupEvent.recycle();

      assertFalse(service.handleCapturedText("com.tencent.mm", 11, wechatSendResult));
      assertEquals(2, countCandidates());

      // Switching away to Launcher must reset WeChat dedup so a repeat payment is not dropped
      AccessibilityEvent launcherEvent = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
      launcherEvent.setPackageName("com.android.launcher3");
      service.onAccessibilityEvent(launcherEvent);
      launcherEvent.recycle();

      assertTrue(service.handleCapturedText("com.tencent.mm", 11, wechatSendResult));
      assertEquals(3, countCandidates());
    } finally {
      service.onDestroy();
    }
  }
}
