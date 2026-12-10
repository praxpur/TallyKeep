package cn.localledger.app;

import static org.junit.Assert.*;

import android.content.Intent;
import android.database.Cursor;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.viewpager2.widget.ViewPager2;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class BillRecognitionAndCategoriesTest {

  @Test
  public void alipayDiscountedBillsFromScreenshotsAreRecognized() {
    String screenshot1 = "账单详情\n闪购\n淘宝闪购\n-13.70\n交易成功\n农业银行立减\n金\n-0.30 >\n"
        + "支付时间\n2026-11-11 11:13:35\n付款方式\n农业银行储蓄卡(7575) >\n"
        + "商品说明\n倪大碗饴烙面(济南大学店)外卖订单\n支付奖励\n立即领取2积分";
    AlipayPageParser.Result r1 = AlipayPageParser.parse(screenshot1);
    assertNotNull("Alipay bill with bank discount should parse", r1);
    assertEquals("13.7", r1.amount);
    assertEquals("expenses", r1.direction);
    assertEquals("交易成功", r1.status);
    assertEquals("淘宝闪购", r1.merchant);
    assertEquals("农业银行储蓄卡(7575)", r1.paymentMethod);

    String screenshot2 = "账单详情\n济大橙Oe校园超市\n-4.13\n交易成功\n订单金额\n4.90\n碰友日立减\n-0.77\n"
        + "支付时间\n2026-11-13 12:58:58\n付款方式\n招商银行储蓄卡(0772) >\n"
        + "商品说明\n付款码支付--购买商品\n支付奖励\n立即领取6积分\n"
        + "收单机构\n支付宝支付科技有限公司\n收款方全称\n济南济大橙商贸有限公司";
    AlipayPageParser.Result r2 = AlipayPageParser.parse(screenshot2);
    assertNotNull("Alipay bill with order amount and instant discount should parse", r2);
    assertEquals("4.13", r2.amount);
    assertEquals("expenses", r2.direction);
    assertEquals("济大橙Oe校园超市", r2.merchant);
    assertEquals("招商银行储蓄卡(0772)", r2.paymentMethod);
  }

  @Test
  public void wechatTransferAndDiscountedBillsAreRecognizedAndStored() {
    String screenshot3 = "转账-转给张奕博\n-65.00\n当前状态\n对方已收钱\n转账说明\n微信转账\n"
        + "转账时间\n2026年11月13日 19:04:12\n收款时间\n2026年11月13日 19:04:18\n"
        + "支付方式\n招商银行储蓄卡(0772)\n转账单号\n1000050001202611130032228325135\n"
        + "账单服务\n对订单有疑问\n定位到聊天位置\n申请转账电子凭证\n查看往来交易\n本服务由财付通提供";
    WechatPaymentParser.Result r3 = WechatPaymentParser.parse(screenshot3);
    assertNotNull("WeChat transfer detail should parse", r3);
    assertEquals("65", r3.amount);
    assertEquals("expenses", r3.direction);
    assertEquals("对方已收钱", r3.status);
    assertEquals("转账-转给张奕博", r3.merchant);
    assertEquals("招商银行储蓄卡(0772)", r3.paymentMethod);
    assertEquals("1000050001202611130032228325135", r3.orderNumber);
    assertTrue(r3.explicitTime);
    assertTrue(r3.transactionTime > 0);

    try (Ledger db = new Ledger(RuntimeEnvironment.getApplication(), "wechat-test.db")) {
      AutoCategory.Suggestion suggestion = AutoCategory.suggest(r3.direction, r3.status, r3.merchant);
      String candidateId = db.wechatCandidate(r3, suggestion);
      assertNotNull(candidateId);
      assertNull("Duplicate WeChat order number should be deduplicated", db.wechatCandidate(r3, suggestion));
    } finally {
      RuntimeEnvironment.getApplication().deleteDatabase("wechat-test.db");
    }

    String wechatDiscountDetail = "霸王茶姬\n-16.00\n当前状态\n支付成功\n商品原价\n¥18.00\n"
        + "优惠\n微信支付立减金 ¥2.00\n支付时间\n2026年11月13日 15:20:00\n"
        + "支付方式\n零钱\n交易单号\n4200002345202611139999999999";
    WechatPaymentParser.Result rDiscount = WechatPaymentParser.parse(wechatDiscountDetail);
    assertNotNull(rDiscount);
    assertEquals("16", rDiscount.amount);
    assertEquals("expenses", rDiscount.direction);
    assertEquals("霸王茶姬", rDiscount.merchant);

    String wechatTransferIn = "转账-来自张奕博\n+65.00\n当前状态\n已收钱\n"
        + "转账时间\n2026年11月13日 19:04:12\n转账单号\n1000050001202611130032228325136";
    WechatPaymentParser.Result rIn = WechatPaymentParser.parse(wechatTransferIn);
    assertNotNull(rIn);
    assertEquals("65", rIn.amount);
    assertEquals("income", rIn.direction);
    assertEquals("已收钱", rIn.status);
  }

  @Test
  public void billAttachmentsActivityIsRemoved() {
    try {
      Class.forName("cn.localledger.app.BillAttachmentsActivity");
      fail("BillAttachmentsActivity should be removed");
    } catch (ClassNotFoundException expected) {
      // Expected.
    }
  }

  @Test
  public void everySystemCategoryHasDistinctIconAndPagedPickerWorks() {
    String[] keys = new String[]{
        "meals", "snacks", "transportation", "dailyNecessities", "entertainment", "sports",
        "clothing", "homeFurnishing", "telecommunication", "tobacco&alcohol", "housing",
        "billsPayment", "socialRelations", "education", "medical", "digital", "beauty",
        "makeup", "insurance", "pet", "travel", "transfer", "investment", "shopping",
        "service", "charity", "childrearing", "other", "salary", "bonus",
        "part-timeIncome", "business", "financialManagement", "livingExpenses", "secondHandTrading"
    };
    Set<Integer> seenResources = new HashSet<>();
    for (String key : keys) {
      int res = ReferenceCategoryIcon.resource(key, CategoryNames.display(key), false);
      assertTrue("Icon resource must be valid for " + key, res != 0);
      assertTrue("Each system category should have a distinct icon, collision on " + key,
          seenResources.add(res));
    }

    try (Ledger db = new Ledger(RuntimeEnvironment.getApplication(), "cat-picker-test.db")) {
      List<CategoryStore.Category> expenses = CategoryStore.list(db.getReadableDatabase(), "expenses");
      assertEquals(28, expenses.size());
      View pagerView = CategoryPicker.createCategoryPager(
          RuntimeEnvironment.getApplication(), expenses, "meals", false, 5, 2, null);
      ViewPager2 vp = findViewPager2(pagerView);
      assertNotNull(vp);
      assertEquals(3, vp.getAdapter().getItemCount());

      final String[] picked = new String[]{""};
      View singleGrid = CategoryPicker.createCategoryGrid(
          RuntimeEnvironment.getApplication(), expenses, "other", false, 4,
          cat -> picked[0] = cat.id);
      assertNull("Single-page category grid must not paginate with ViewPager2", findViewPager2(singleGrid));
      List<String> gridTexts = new ArrayList<>();
      collectTexts(singleGrid, gridTexts);
      assertEquals(28, gridTexts.size());
      View mealsCell = findByContentDescription(singleGrid, CategoryNames.display("meals"));
      assertNotNull(mealsCell);
      mealsCell.performClick();
      assertEquals("meals", picked[0]);
    } finally {
      RuntimeEnvironment.getApplication().deleteDatabase("cat-picker-test.db");
    }
  }

  @Test
  public void customCategoriesCrudAndSettingsSubpageWork() throws Exception {
    String dbName = "custom-cat-crud.db";
    try (Ledger db = new Ledger(RuntimeEnvironment.getApplication(), dbName)) {
      String id = CategoryStore.addCustomCategory(db, "奶茶咖啡", "expenses", "custom_12");
      assertTrue(id.startsWith("local:"));

      List<CategoryStore.Category> expenses = CategoryStore.list(db.getReadableDatabase(), "expenses");
      CategoryStore.Category created = null;
      for (CategoryStore.Category c : expenses) {
        if (id.equals(c.id)) created = c;
      }
      assertNotNull(created);
      assertEquals("奶茶咖啡", created.name);
      assertEquals("custom_12", created.iconKey);
      assertTrue(created.custom);
      assertEquals(R.drawable.category_custom_12,
          CategoryStore.iconResource(CategoryStore.byId(db.getReadableDatabase()), id, false));

      JSONObject bill = new JSONObject()
          .put("billId", "b-custom-1")
          .put("transactionTime", 1700000000000L)
          .put("amount", new BigDecimal("15.00"))
          .put("transactionType", "expenses")
          .put("category", id);
      db.insertManualBill(bill);
      assertEquals(1, CategoryStore.countBillsUsingCategory(db.getReadableDatabase(), id));

      CategoryStore.updateCustomCategory(db, id, "精品咖啡", "expenses", "custom_15");
      assertEquals("精品咖啡", CategoryStore.displayName(CategoryStore.byId(db.getReadableDatabase()), id));

      CategoryStore.deleteCustomCategory(db, id);
      assertEquals(0, CategoryStore.countBillsUsingCategory(db.getReadableDatabase(), id));
      try (Cursor c = db.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE id=?", new String[]{"b-custom-1"})) {
        assertTrue(c.moveToFirst());
        assertEquals("other", new JSONObject(c.getString(0)).getString("category"));
      }
    } finally {
      RuntimeEnvironment.getApplication().deleteDatabase(dbName);
    }

    SettingsActivity activity = Robolectric.buildActivity(
        SettingsActivity.class,
        new Intent(RuntimeEnvironment.getApplication(), SettingsActivity.class)
            .putExtra(SettingsActivity.EXTRA_PAGE_MODE, SettingsActivity.PAGE_CATEGORIES))
        .setup().get();
    try {
      List<String> texts = new ArrayList<>();
      collectTexts(activity.findViewById(android.R.id.content), texts);
      assertTrue(texts.contains("账单分类管理"));
      assertTrue(texts.contains("支出分类"));
      assertTrue(texts.contains("收入分类"));
      assertTrue(texts.contains("新建账单分类"));
    } finally {
      activity.finish();
    }
  }

  @Test
  public void wechatNotificationParser_parsesPaymentsAndIgnoresChat() {
    WechatNotificationParser.Result exp = WechatNotificationParser.parse("微信支付", "微信支付：已支付¥28.50");
    assertNotNull(exp);
    assertEquals("28.50", exp.amount);
    assertEquals("expenses", exp.direction);

    WechatNotificationParser.Result inc = WechatNotificationParser.parse("微信支付", "微信支付收款12.00元");
    assertNotNull(inc);
    assertEquals("12.00", inc.amount);
    assertEquals("income", inc.direction);

    WechatNotificationParser.Result refund = WechatNotificationParser.parse("微信支付", "已收到退款36.80元");
    assertNotNull(refund);
    assertEquals("36.80", refund.amount);
    assertEquals("income", refund.direction);

    assertNull(WechatNotificationParser.parse("张三", "你刚才转我50元收到了吗"));
  }

  @Test
  public void wechatPaymentParser_parsesLiveTransferDetailScreen() {
    String page = String.join("\n",
        "转账-转给张奕博",
        "-65.00",
        "当前状态",
        "对方已收钱",
        "转账说明",
        "微信转账",
        "转账时间",
        "2026年11月13日 19:04:12",
        "收款时间",
        "2026年11月13日 19:04:18",
        "支付方式",
        "招商银行储蓄卡(0772)",
        "转账单号",
        "1000050001202611130032228325135",
        "账单服务",
        "对订单有疑惑",
        "本服务由财付通提供");
    WechatPaymentParser.Result r = WechatPaymentParser.parse(page);
    assertNotNull(r);
    assertEquals("65", r.amount);
    assertEquals("expenses", r.direction);
    assertEquals("对方已收钱", r.status);
    assertEquals("转账-转给张奕博", r.merchant);
    assertEquals("招商银行储蓄卡(0772)", r.paymentMethod);
    assertEquals("1000050001202611130032228325135", r.orderNumber);
    assertTrue(r.explicitTime);
  }

  @Test
  public void wechatRedPacketAnd7maRideAreRecognized() {
    String receivedBill = String.join("\n",
        "微信红包-来自田雨",
        "+11.80",
        "当前状态",
        "已存入零钱",
        "收款时间",
        "2026年4月4日 17:43:28",
        "交易单号",
        "1000039901000604046118332630333",
        "商户单号",
        "1000039901202604046118332630333",
        "本服务由财付通提供");
    WechatPaymentParser.Result rIn = WechatPaymentParser.parse(receivedBill);
    assertNotNull("WeChat received red packet bill should parse", rIn);
    assertEquals("11.8", rIn.amount);
    assertEquals("income", rIn.direction);
    assertEquals("微信红包-来自田雨", rIn.merchant);
    assertTrue(rIn.explicitTime);

    String sentBill = String.join("\n",
        "微信红包-发给孙弘毅",
        "-2.50",
        "当前状态",
        "支付成功",
        "支付时间",
        "2026年3月20日 07:47:25",
        "支付方式",
        "招商银行储蓄卡(0772)",
        "交易单号",
        "100003980126032000053112119155009307",
        "账单服务",
        "本服务由财付通提供");
    WechatPaymentParser.Result rOut = WechatPaymentParser.parse(sentBill);
    assertNotNull("WeChat sent red packet bill should parse", rOut);
    assertEquals("2.5", rOut.amount);
    assertEquals("expenses", rOut.direction);
    assertEquals("微信红包-发给孙弘毅", rOut.merchant);
    assertEquals("招商银行储蓄卡(0772)", rOut.paymentMethod);
    assertEquals("socialRelations", AutoCategory.suggest(rOut.direction, rOut.status, rOut.merchant).category);

    String sendResult = String.join("\n",
        "支付成功",
        "微信红包",
        "￥",
        "10.00",
        "完成");
    WechatPaymentParser.Result rSendResult = WechatPaymentParser.parse(sendResult);
    assertNotNull("WeChat red packet pay result should parse", rSendResult);
    assertEquals("10", rSendResult.amount);
    assertEquals("expenses", rSendResult.direction);
    assertEquals("微信红包", rSendResult.merchant);

    String luckyMoneyGroupScreen = String.join("\n",
        "孙弘毅的红包",
        "恭喜发财，大吉大利",
        "8.90",
        "元",
        "已存入零钱，可直接消费",
        "3个红包共20.00元，24秒被抢光",
        "张三",
        "5.10元",
        "李四",
        "6.00元");
    WechatPaymentParser.Result rOpened = WechatPaymentParser.parse(luckyMoneyGroupScreen);
    assertNotNull("WeChat opened red packet screen should parse user amount", rOpened);
    assertEquals("8.9", rOpened.amount);
    assertEquals("income", rOpened.direction);
    assertEquals("微信红包-来自孙弘毅", rOpened.merchant);
    assertEquals("零钱", rOpened.paymentMethod);

    assertNull("Chat red packet bubble without deposit must be ignored",
        WechatPaymentParser.parse("孙弘毅\n[微信红包]恭喜发财，大吉大利"));

    String wechatWithCouponRedPacket = String.join("\n",
        "瑞幸咖啡",
        "-12.00",
        "当前状态",
        "支付成功",
        "红包抵扣",
        "-2.00",
        "支付时间",
        "2026年11月13日 15:20:00",
        "交易单号",
        "4200002345202611139999999998");
    WechatPaymentParser.Result rCoupon = WechatPaymentParser.parse(wechatWithCouponRedPacket);
    assertNotNull(rCoupon);
    assertEquals("12", rCoupon.amount);

    long now = 1794744000000L;
    String qimateInline = String.join("\n",
        "7MA出行",
        "骑行结束",
        "已支付2.00元",
        "骑行时长 12分钟",
        "申请退款");
    ShoppingPaymentParser.Result r7ma1 = ShoppingPaymentParser.parse("cn.qimate.bike", qimateInline, now);
    assertNotNull("7MA app inline paid screen should parse", r7ma1);
    assertEquals("2.00", r7ma1.amount);
    assertEquals("7MA出行", r7ma1.source);
    assertEquals("transportation", AutoCategory.suggest("expenses", "支付成功", r7ma1.source).category);

    String qimateDiscounted = String.join("\n",
        "7MA出行",
        "支付成功",
        "原价",
        "¥3.00",
        "优惠券抵扣",
        "-¥1.00",
        "¥2.00",
        "支付方式",
        "微信免密支付");
    ShoppingPaymentParser.Result r7ma2 = ShoppingPaymentParser.parse("cn.qimate.bike", qimateDiscounted, now);
    assertNotNull("7MA app discounted screen should parse", r7ma2);
    assertEquals("2.00", r7ma2.amount);

    String wechat7maMiniProgram = String.join("\n",
        "支付成功",
        "7MA出行",
        "￥2.00",
        "完成");
    WechatPaymentParser.Result r7maWechat = WechatPaymentParser.parse(wechat7maMiniProgram);
    assertNotNull("7MA WeChat mini-program pay result should parse", r7maWechat);
    assertEquals("2", r7maWechat.amount);
    assertEquals("7MA出行", r7maWechat.merchant);
    assertEquals("transportation", AutoCategory.suggest(r7maWechat.direction, r7maWechat.status, r7maWechat.merchant).category);

    String wechat7maBillDetail = String.join("\n",
        "常州柒玛信息科技有限公司",
        "-2.00",
        "当前状态",
        "支付成功",
        "商品",
        "7MA出行-购买3元骑行卡",
        "商户全称",
        "常州柒玛信息科技有限公司",
        "支付时间",
        "2026年11月15日 20:10:00",
        "支付方式",
        "零钱",
        "交易单号",
        "4200003123202611153224328394",
        "商家小程序",
        "7MA出行",
        "账单服务",
        "本服务由财付通提供");
    WechatPaymentParser.Result r7maBill = WechatPaymentParser.parse(wechat7maBillDetail);
    assertNotNull("7MA WeChat bill detail with extra product amount should parse", r7maBill);
    assertEquals("2", r7maBill.amount);
    assertEquals("expenses", r7maBill.direction);
    assertEquals("常州柒玛信息科技有限公司", r7maBill.merchant);
    assertEquals("transportation", AutoCategory.suggest(r7maBill.direction, r7maBill.status, r7maBill.merchant).category);
  }

  @Test
  public void wechatPaymentParser_ignoresHomeChatListAndFeeds() {
    String chatListWithWechatPayPreview = String.join("\n",
        "微信(3)",
        "微信支付",
        "微信支付凭证",
        "已支付¥30.00",
        "19:30",
        "张三",
        "[微信转账]对方已收钱",
        "18:05",
        "微信",
        "通讯录",
        "发现",
        "我");
    assertNull("WeChat main chat list with 30 yuan preview must be ignored",
        WechatPaymentParser.parse(chatListWithWechatPayPreview));

    String chatListSplitRows = String.join("\n",
        "张三",
        "昨天 20:10",
        "那顿饭一共30元",
        "李四",
        "[微信转账]对方已收钱",
        "通讯录",
        "发现",
        "我");
    assertNull("WeChat chat list combining separate rows must be ignored",
        WechatPaymentParser.parse(chatListSplitRows));

    String chatRoomWithTransferBubble = String.join("\n",
        "张奕博",
        "聊天信息",
        "昨天 19:04",
        "￥30.00",
        "已被领取",
        "微信转账",
        "按住 说话",
        "表情",
        "更多功能按钮，已折叠");
    assertNull("WeChat chat room with transfer bubble must be ignored",
        WechatPaymentParser.parse(chatRoomWithTransferBubble));

    String wechatPayOaFeed = String.join("\n",
        "微信支付",
        "微信支付凭证",
        "付款金额",
        "￥30.00",
        "收款方",
        "校园超市",
        "支付时间",
        "2026年11月16日 12:30:00",
        "我的账单",
        "支付服务");
    assertNull("WeChat Pay official account feed must be ignored",
        WechatPaymentParser.parse(wechatPayOaFeed));

    String chatMessageMentioningPaid = String.join("\n",
        "张奕博",
        "已经支付成功了，一共30元",
        "收到请回复");
    assertNull("WeChat plain chat message without result button must be ignored",
        WechatPaymentParser.parse(chatMessageMentioningPaid));

    String liveTransferReceivedDetail = String.join("\n",
        "已收钱",
        "￥30.00",
        "已存入零钱，可直接消费",
        "查看零钱",
        "转账时间",
        "2026年11月16日 12:00:00",
        "收钱时间",
        "2026年11月16日 12:01:00");
    WechatPaymentParser.Result rReceived = WechatPaymentParser.parse(liveTransferReceivedDetail);
    assertNotNull("WeChat transfer received detail screen should still parse", rReceived);
    assertEquals("30", rReceived.amount);
    assertEquals("income", rReceived.direction);
    assertTrue(rReceived.explicitTime);
  }

  private static ViewPager2 findViewPager2(View root) {
    if (root instanceof ViewPager2) return (ViewPager2) root;
    if (root instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) root;
      for (int i = 0; i < g.getChildCount(); i++) {
        ViewPager2 found = findViewPager2(g.getChildAt(i));
        if (found != null) return found;
      }
    }
    return null;
  }

  private static void collectTexts(View root, List<String> out) {
    if (root instanceof TextView) out.add(((TextView) root).getText().toString());
    if (root instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) root;
      for (int i = 0; i < g.getChildCount(); i++) collectTexts(g.getChildAt(i), out);
    }
  }

  private static View findByContentDescription(View root, String desc) {
    CharSequence actual = root.getContentDescription();
    if (desc != null && actual != null && desc.contentEquals(actual)) return root;
    if (root instanceof ViewGroup) {
      ViewGroup g = (ViewGroup) root;
      for (int i = 0; i < g.getChildCount(); i++) {
        View found = findByContentDescription(g.getChildAt(i), desc);
        if (found != null) return found;
      }
    }
    return null;
  }
}
