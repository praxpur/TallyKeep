package cn.localledger.app;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.TextView;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class AccountCreationFlowTest {

  @Before
  public void setUp() {
    RuntimeEnvironment.getApplication().deleteDatabase("ledger.db");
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

  private static List<String> allTexts(Activity activity) {
    List<String> out = new ArrayList<>();
    collectTexts(activity.findViewById(android.R.id.content), out);
    return out;
  }

  private static View findByDescription(View root, String description) {
    CharSequence cd = root.getContentDescription();
    if (cd != null && description.contentEquals(cd)) return root;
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
    if (root instanceof TextView && text.equals(((TextView) root).getText().toString())) {
      View cursor = root;
      while (cursor != null) {
        if (cursor.isClickable()) return cursor;
        if (cursor.getParent() instanceof View) cursor = (View) cursor.getParent();
        else break;
      }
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

  private static EditText findEditTextByHint(View root, String hint) {
    if (root instanceof EditText) {
      CharSequence h = ((EditText) root).getHint();
      if (h != null && hint.contentEquals(h)) return (EditText) root;
    }
    if (root instanceof ViewGroup) {
      ViewGroup group = (ViewGroup) root;
      for (int i = 0; i < group.getChildCount(); i++) {
        EditText found = findEditTextByHint(group.getChildAt(i), hint);
        if (found != null) return found;
      }
    }
    return null;
  }

  @Test
  public void clickingAddAccountOpensTypeSelectWithEightBuiltInTypesAndSubtitles() {
    AssetsActivity assets = Robolectric.buildActivity(AssetsActivity.class).setup().get();
    try {
      View addBtn = findByDescription(assets.findViewById(android.R.id.content), "新增账户");
      assertNotNull(addBtn);
      addBtn.performClick();

      Intent started = Shadows.shadowOf(assets).getNextStartedActivity();
      assertNotNull(started);
      assertEquals(AccountTypeSelectActivity.class.getName(), started.getComponent().getClassName());
    } finally {
      assets.finish();
    }

    AccountTypeSelectActivity select = Robolectric.buildActivity(AccountTypeSelectActivity.class).setup().get();
    try {
      List<String> texts = allTexts(select);
      assertTrue(texts.contains("添加账户"));
      List<String> expectedNames = Arrays.asList(
          "现金", "储蓄卡", "信用账户", "网络账户", "投资账户", "储值卡", "虚拟账户", "借贷");
      for (String name : expectedNames) {
        assertTrue("Missing built-in type: " + name, texts.contains(name));
      }
      List<String> expectedSubtitles = Arrays.asList(
          "银行储蓄卡、借记卡",
          "银行信用卡、花呗、美团月付等",
          "支付宝、微信钱包、QQ钱包等",
          "理财、基金、股票等",
          "购物卡、餐卡、加油卡等",
          "积分、游戏币等虚拟资产",
          "借款还款、债务债权、押金等");
      for (String sub : expectedSubtitles) {
        assertTrue("Missing subtitle: " + sub, texts.contains(sub));
      }

      View addCustomBtn = findByDescription(select.findViewById(android.R.id.content), "新增类型");
      assertNotNull(addCustomBtn);
      addCustomBtn.performClick();
      Intent customIntent = Shadows.shadowOf(select).getNextStartedActivity();
      assertNotNull(customIntent);
      assertEquals(AccountTypeCreateActivity.class.getName(), customIntent.getComponent().getClassName());
    } finally {
      select.finish();
    }
  }

  @Test
  public void customAccountTypeCreationAppearsInTypeListAndSurvivesBackup() throws Exception {
    AccountTypeCreateActivity createType = Robolectric.buildActivity(AccountTypeCreateActivity.class).setup().get();
    try {
      EditText nameInput = findEditTextByHint(createType.findViewById(android.R.id.content), "类型名称");
      EditText remarkInput = findEditTextByHint(createType.findViewById(android.R.id.content), "类型说明（选填）");
      assertNotNull(nameInput);
      assertNotNull(remarkInput);
      nameInput.setText("医保账户");
      remarkInput.setText("个人医保卡余额");
      findClickableWithText(createType.findViewById(android.R.id.content), "保存").performClick();
      assertTrue(createType.isFinishing());
    } finally {
      if (!createType.isFinishing()) createType.finish();
    }

    AccountTypeSelectActivity select = Robolectric.buildActivity(AccountTypeSelectActivity.class).setup().get();
    try {
      List<String> texts = allTexts(select);
      assertTrue(texts.contains("医保账户"));
      assertTrue(texts.contains("个人医保卡余额"));
    } finally {
      select.finish();
    }

    JSONObject backup;
    try (Ledger ledger = new Ledger(RuntimeEnvironment.getApplication())) {
      backup = ledger.exportData();
    }
    RuntimeEnvironment.getApplication().deleteDatabase("restored-types.db");
    try (Ledger restored = new Ledger(RuntimeEnvironment.getApplication(), "restored-types.db")) {
      restored.importData(backup);
      List<AccountTypes.Spec> specs = AccountTypes.listAll(restored.getReadableDatabase());
      assertEquals(9, specs.size());
      assertEquals("医保账户", specs.get(8).name);
      assertEquals("个人医保卡余额", specs.get(8).subtitle);
    } finally {
      RuntimeEnvironment.getApplication().deleteDatabase("restored-types.db");
    }
  }

  @Test
  public void creditAccountCreationNegatesPositiveDebtAndSavesAllExtendedSettings() throws Exception {
    Intent intent = new Intent(RuntimeEnvironment.getApplication(), AccountCreateActivity.class)
        .putExtra(AccountCreateActivity.EXTRA_TYPE_NAME, "信用账户");
    AccountCreateActivity create = Robolectric.buildActivity(AccountCreateActivity.class, intent).setup().get();
    String savedAccountId;
    try {
      List<String> texts = allTexts(create);
      assertTrue(texts.contains("添加信用账户"));
      assertTrue(texts.contains("当前欠款"));
      assertTrue(texts.contains("正数表示欠款，负数表示还款溢出"));
      assertTrue(texts.contains("信用卡信息"));
      assertTrue(texts.contains("账单日当天的消费计入下一期"));
      assertTrue(texts.contains("参与「今日支付推荐」"));
      assertTrue(texts.contains("计入净资产"));
      assertTrue(texts.contains("隐藏账户"));

      EditText nameInput = findEditTextByHint(create.findViewById(android.R.id.content), "账户名称");
      EditText remarkInput = findEditTextByHint(create.findViewById(android.R.id.content), "备注");
      EditText cardInput = findEditTextByHint(create.findViewById(android.R.id.content), "卡号");
      EditText bankInput = findEditTextByHint(create.findViewById(android.R.id.content), "其他信息");
      assertNotNull(nameInput);
      assertNotNull(remarkInput);
      assertNotNull(cardInput);
      assertNotNull(bankInput);

      nameInput.setText("招商信用卡");
      remarkInput.setText("日常主力卡");
      cardInput.setText("62258888");
      bankInput.setText("招商银行");

      // Set initial debt to 350.50 via reflection or dialog simulation
      java.lang.reflect.Field balField = AccountCreateActivity.class.getDeclaredField("initialBalanceValue");
      balField.setAccessible(true);
      balField.set(create, new BigDecimal("350.50"));

      java.lang.reflect.Field limitField = AccountCreateActivity.class.getDeclaredField("creditLimitValue");
      limitField.setAccessible(true);
      limitField.set(create, "50000");

      java.lang.reflect.Field billDayField = AccountCreateActivity.class.getDeclaredField("billingDayValue");
      billDayField.setAccessible(true);
      billDayField.setInt(create, 15);

      java.lang.reflect.Field repayValField = AccountCreateActivity.class.getDeclaredField("repayValue");
      repayValField.setAccessible(true);
      repayValField.setInt(create, 5);

      View saveBtn = findByDescription(create.findViewById(android.R.id.content), "保存");
      assertNotNull(saveBtn);
      saveBtn.performClick();
      assertTrue(create.isFinishing());
      Intent resultData = Shadows.shadowOf(create).getResultIntent();
      assertNotNull(resultData);
      savedAccountId = resultData.getStringExtra(AccountCreateActivity.EXTRA_SAVED_ACCOUNT_ID);
      assertNotNull(savedAccountId);
    } finally {
      if (!create.isFinishing()) create.finish();
    }

    try (Ledger ledger = new Ledger(RuntimeEnvironment.getApplication())) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      try (Cursor c = db.rawQuery("SELECT name,account_group,bank,balance FROM asset_accounts WHERE id=?", new String[]{savedAccountId})) {
        assertTrue(c.moveToFirst());
        assertEquals("招商信用卡", c.getString(0));
        assertEquals("信用账户", c.getString(1));
        assertEquals("招商银行", c.getString(2));
        // Positive input debt 350.50 must be stored as -350.50 in asset_accounts
        assertEquals("-350.50", new BigDecimal(c.getString(3)).setScale(2).toPlainString());
      }
      JSONObject profile = AccountProfiles.read(db, savedAccountId);
      assertEquals("credit", profile.getString("account_type"));
      assertEquals("CNY", profile.getString("currency"));
      assertEquals("日常主力卡", profile.getString("remark"));
      assertEquals("62258888", profile.getString("card_number"));
      assertTrue(profile.getBoolean("include_in_net"));
      assertFalse(profile.getBoolean("hidden"));

      JSONObject credit = AccountCreditSettings.read(db, savedAccountId);
      assertEquals("50000", credit.getString("credit_limit"));
      assertEquals(15, credit.getInt("billing_day"));
      assertEquals("fixed", credit.getString("repay_mode"));
      assertEquals(5, credit.getInt("repay_value"));
      assertTrue(credit.getBoolean("same_day_next"));
      assertTrue(credit.getBoolean("credit_ranking"));
    }
  }
}
