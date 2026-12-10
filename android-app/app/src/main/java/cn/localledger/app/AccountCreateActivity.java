package cn.localledger.app;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.ContextCompat;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.UUID;
import org.json.JSONObject;

/** Full-screen account creation and editing activity aligned with 小星记账's account_create_activity. */
public final class AccountCreateActivity extends Activity {
  static final String EXTRA_TYPE_NAME = "type_name";
  static final String EXTRA_ACCOUNT_ID = "account_id";
  static final String EXTRA_SAVED_ACCOUNT_ID = "saved_account_id";

  private static final int REQ_PICK_TYPE = 2001;
  private static final int REQ_NOTIFY_PERMISSION = 4554;

  private SettingsUi ui;
  private boolean editMode;
  private String accountId;
  private String currentGroupName;
  private AccountTypes.Spec currentSpec;
  private boolean creditAccount;
  private boolean profileLoaded = true;

  private String selectedIconKey = "@account:cash";
  private String selectedCurrency = "CNY";
  private BigDecimal initialBalanceValue = BigDecimal.ZERO;
  private BigDecimal existingBalanceValue = BigDecimal.ZERO;

  private String creditLimitValue = "";
  private int billingDayValue = 0;
  private boolean sameDayNextValue = true;
  private String repayModeValue = "fixed";
  private int repayValue = 0;
  private int reminderChoiceValue = 0; // 0: 无需提醒, 1: 当天提醒, 2: 提前3天+当天提醒, 3: 提前7天+当天提醒
  private String expiryMonthValue = "";
  private boolean creditRankingValue = true;

  private boolean includeInNetValue = true;
  private boolean hiddenValue = false;
  private boolean autoHideZeroValue = false;

  private TextView toolbarTitleView;
  private EditText nameInput;
  private LinearLayout typeRow;
  private TextView typeValueView;
  private ImageView iconPreviewImage;
  private TextView iconPreviewText;
  private TextView currencyValueView;
  private TextView balanceTitleView;
  private TextView balanceSubTitleView;
  private TextView balanceValueView;

  private LinearLayout creditSectionContainer;
  private TextView creditLimitValueView;
  private TextView billingDayValueView;
  private Switch sameDayNextSwitch;
  private TextView repayModeValueView;
  private LinearLayout repayDayRow;
  private TextView repayDayValueView;
  private LinearLayout repayIntervalRow;
  private TextView repayIntervalValueView;
  private TextView reminderValueView;
  private TextView expiryMonthValueView;
  private Switch creditRankingSwitch;

  private Switch includeInNetSwitch;
  private Switch hiddenSwitch;
  private CheckBox autoHideZeroCheck;

  private EditText remarkInput;
  private LinearLayout cardNumberContainer;
  private EditText cardNumberInput;
  private AutoCompleteTextView bankInput;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);
    ui = SettingsUi.create(this);

    Intent intent = getIntent();
    String incomingId = intent != null ? intent.getStringExtra(EXTRA_ACCOUNT_ID) : null;
    editMode = incomingId != null && !incomingId.trim().isEmpty();

    String existingName = "";
    String existingBank = "";
    String existingRemark = "";
    String existingCardNumber = "";

    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountOverviewController.initTables(db);
      AccountTypes.ensure(db);
      AccountProfiles.ensure(db);
      AccountCreditSettings.ensure(db);
      CreditDueReminders.ensure(db);

      if (editMode) {
        accountId = incomingId.trim();
        try (Cursor c = db.rawQuery(
            "SELECT name,account_group,bank,icon,balance FROM asset_accounts WHERE id=?",
            new String[]{accountId})) {
          if (!c.moveToFirst()) {
            Toast.makeText(this, "账户不存在", Toast.LENGTH_SHORT).show();
            finish();
            return;
          }
          existingName = c.getString(0);
          currentGroupName = c.getString(1);
          existingBank = c.getString(2);
          selectedIconKey = c.getString(3);
          try {
            existingBalanceValue = MoneyValues.parse(c.getString(4), true);
          } catch (Exception ignored) {
            existingBalanceValue = BigDecimal.ZERO;
          }
        }
        currentSpec = AccountTypes.resolveByName(db, currentGroupName);
        if (selectedIconKey == null || selectedIconKey.isEmpty()) {
          selectedIconKey = currentSpec.iconKey;
        }
        try {
          JSONObject profile = AccountProfiles.read(db, accountId);
          JSONObject credit = AccountCreditSettings.read(db, accountId);
          boolean legacyCredit = currentSpec.credit || credit.length() > 0;
          creditAccount = "credit".equals(profile.optString("account_type", legacyCredit ? "credit" : "normal"));
          selectedCurrency = profile.optString("currency", "");
          includeInNetValue = profile.optBoolean("include_in_net", true);
          hiddenValue = profile.optBoolean("hidden", false);
          autoHideZeroValue = profile.optBoolean("auto_hide_zero", false);
          existingRemark = profile.optString("remark", "");
          existingCardNumber = profile.optString("card_number", "");

          creditLimitValue = credit.optString("credit_limit", "");
          billingDayValue = credit.optInt("billing_day", 0);
          repayModeValue = "offset".equals(credit.optString("repay_mode")) ? "offset" : "fixed";
          repayValue = credit.optInt("repay_value", 0);
          expiryMonthValue = credit.optString("expiry_month", "");
          sameDayNextValue = credit.optBoolean("same_day_next", true);
          creditRankingValue = credit.optBoolean("credit_ranking", true);

          try (Cursor rem = db.rawQuery(
              "SELECT enabled,lead_days FROM credit_due_reminders WHERE account_id=?",
              new String[]{accountId})) {
            if (rem.moveToFirst() && rem.getInt(0) == 1) {
              int lead = rem.getInt(1);
              reminderChoiceValue = lead == 3 ? 2 : (lead == 7 ? 3 : 1);
            }
          }
        } catch (Exception e) {
          profileLoaded = false;
          Toast.makeText(this, "账户资料读取失败，暂不能保存", Toast.LENGTH_LONG).show();
        }
      } else {
        String requestedType = intent != null ? intent.getStringExtra(EXTRA_TYPE_NAME) : null;
        if (requestedType == null || requestedType.trim().isEmpty()) {
          requestedType = "现金";
        }
        currentSpec = AccountTypes.resolveByName(db, requestedType);
        currentGroupName = currentSpec.name;
        creditAccount = currentSpec.credit;
        selectedIconKey = currentSpec.iconKey;
        selectedCurrency = "CNY";
      }
    }

    LinearLayout root = ui.applyWindow();

    LinearLayout bar = ui.row();
    ImageButton back = new ImageButton(this);
    back.setImageResource(R.drawable.account_ref_back);
    back.setImageTintList(ColorStateList.valueOf(ui.text));
    back.setBackgroundColor(Color.TRANSPARENT);
    back.setContentDescription("返回");
    back.setOnClickListener(v -> finish());
    bar.addView(back, new LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)));

    toolbarTitleView = ui.label(editMode ? "编辑账户" : ("添加" + currentGroupName), 18, ui.text, false);
    toolbarTitleView.setGravity(Gravity.CENTER_VERTICAL);
    bar.addView(toolbarTitleView, new LinearLayout.LayoutParams(0, ui.dp(56), 1));

    ImageButton saveBtn = new ImageButton(this);
    saveBtn.setImageResource(R.drawable.account_ref_save);
    saveBtn.setImageTintList(ColorStateList.valueOf(ui.text));
    saveBtn.setBackgroundColor(Color.TRANSPARENT);
    saveBtn.setContentDescription("保存");
    saveBtn.setOnClickListener(v -> saveAccount());
    bar.addView(saveBtn, new LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)));
    root.addView(bar, new LinearLayout.LayoutParams(-1, ui.dp(56)));

    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.setClipToPadding(false);
    LinearLayout page = ui.col();
    ui.pad(page, 8, 4, 8, 24);

    // 1. 基本信息 segmented group
    page.addView(ui.sectionTitle("基本信息"));

    LinearLayout nameBox = ui.col();
    ui.pad(nameBox, 16, 10, 16, 10);
    nameBox.setBackground(ui.segmentedShape(ui.surface, 0));
    nameInput = new EditText(this);
    nameInput.setSingleLine(true);
    nameInput.setTextSize(14);
    nameInput.setHint(currentSpec.borrowAccount ? "名称" : "账户名称");
    nameInput.setText(existingName);
    nameInput.setTextColor(ui.text);
    nameInput.setHintTextColor(ui.muted);
    nameInput.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    nameInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(30)});
    nameBox.addView(nameInput, new LinearLayout.LayoutParams(-1, -2));
    page.addView(nameBox);

    // 账户类型 row (visible in edit mode so user can change account group/type)
    typeValueView = ui.label(currentGroupName, 14, ui.muted, false);
    typeRow = buildSettingRow("账户类型", null, typeValueView, true, this::openTypePicker);
    typeRow.setBackground(ui.segmentedShape(ui.surface, 1));
    typeRow.setVisibility(editMode ? View.VISIBLE : View.GONE);
    if (editMode) {
      ui.gap(page, 2);
      page.addView(typeRow);
    }

    // 账户图标 row
    ui.gap(page, 2);
    LinearLayout iconRow = ui.row();
    iconRow.setMinimumHeight(ui.dp(56));
    ui.pad(iconRow, 16, 12, 16, 12);
    iconRow.setBackground(ui.segmentedShape(ui.surface, 1));
    iconRow.addView(ui.label("账户图标", 15, ui.text, false), new LinearLayout.LayoutParams(0, -2, 1));
    iconPreviewImage = new ImageView(this);
    iconRow.addView(iconPreviewImage, new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
    iconPreviewText = ui.label("", 14, ui.accent, true);
    iconPreviewText.setGravity(Gravity.CENTER);
    iconRow.addView(iconPreviewText, new LinearLayout.LayoutParams(-2, ui.dp(24)));
    ImageView iconChevron = chevronView();
    LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
    icLp.leftMargin = ui.dp(6);
    iconRow.addView(iconChevron, icLp);
    iconRow.setOnClickListener(v -> showIconPickerDialog());
    page.addView(iconRow);

    // 账户币种 row
    ui.gap(page, 2);
    currencyValueView = ui.label("", 14, ui.muted, false);
    LinearLayout currencyRow = buildSettingRow("账户币种", null, currencyValueView, true, this::showCurrencyDialog);
    currencyRow.setBackground(ui.segmentedShape(ui.surface, 1));
    page.addView(currencyRow);

    // 账户余额 / 当前欠款 row
    ui.gap(page, 2);
    LinearLayout balanceRow = ui.row();
    balanceRow.setMinimumHeight(ui.dp(56));
    ui.pad(balanceRow, 16, 12, 16, 12);
    balanceRow.setBackground(ui.segmentedShape(ui.surface, 2));
    LinearLayout balanceLabels = ui.col();
    balanceTitleView = ui.label("账户余额", 15, ui.text, false);
    balanceLabels.addView(balanceTitleView);
    balanceSubTitleView = ui.label("", 12, ui.muted, false);
    ui.pad(balanceSubTitleView, 0, 2, 0, 0);
    balanceLabels.addView(balanceSubTitleView);
    balanceRow.addView(balanceLabels, new LinearLayout.LayoutParams(0, -2, 1));
    balanceValueView = ui.label("0.00", 14, ui.muted, false);
    balanceRow.addView(balanceValueView);
    ImageView balChevron = chevronView();
    LinearLayout.LayoutParams bcLp = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
    bcLp.leftMargin = ui.dp(6);
    balanceRow.addView(balChevron, bcLp);
    balanceRow.setOnClickListener(v -> onBalanceRowClicked());
    page.addView(balanceRow);

    // 2. 信用卡信息 segmented group (visible when creditAccount is true)
    creditSectionContainer = ui.col();
    creditSectionContainer.addView(ui.sectionTitle("信用卡信息"));

    creditLimitValueView = ui.label("", 14, ui.muted, false);
    LinearLayout creditLimitRow = buildSettingRow("信用额度", null, creditLimitValueView, true, this::showCreditLimitDialog);
    creditLimitRow.setBackground(ui.segmentedShape(ui.surface, 0));
    creditSectionContainer.addView(creditLimitRow);

    ui.gap(creditSectionContainer, 2);
    billingDayValueView = ui.label("", 14, ui.muted, false);
    LinearLayout billingDayRow = buildSettingRow("账单日", null, billingDayValueView, true, this::showBillingDayDialog);
    billingDayRow.setBackground(ui.segmentedShape(ui.surface, 1));
    creditSectionContainer.addView(billingDayRow);

    ui.gap(creditSectionContainer, 2);
    sameDayNextSwitch = new Switch(this);
    sameDayNextSwitch.setChecked(sameDayNextValue);
    sameDayNextSwitch.setOnCheckedChangeListener((btn, checked) -> sameDayNextValue = checked);
    LinearLayout sameDayNextRow = buildSwitchRow("账单日当天的消费计入下一期", sameDayNextSwitch);
    sameDayNextRow.setBackground(ui.segmentedShape(ui.surface, 1));
    creditSectionContainer.addView(sameDayNextRow);

    ui.gap(creditSectionContainer, 2);
    repayModeValueView = ui.label("", 14, ui.muted, false);
    LinearLayout repayModeRow = buildSettingRow("还款日类型", null, repayModeValueView, true, this::showRepayModeDialog);
    repayModeRow.setBackground(ui.segmentedShape(ui.surface, 1));
    creditSectionContainer.addView(repayModeRow);

    ui.gap(creditSectionContainer, 2);
    repayDayValueView = ui.label("", 14, ui.muted, false);
    repayDayRow = buildSettingRow("还款日", null, repayDayValueView, true, this::showRepayDayDialog);
    repayDayRow.setBackground(ui.segmentedShape(ui.surface, 1));
    creditSectionContainer.addView(repayDayRow);

    repayIntervalValueView = ui.label("", 14, ui.muted, false);
    repayIntervalRow = buildSettingRow("还款间隔", null, repayIntervalValueView, true, this::showRepayIntervalDialog);
    repayIntervalRow.setBackground(ui.segmentedShape(ui.surface, 1));
    creditSectionContainer.addView(repayIntervalRow);

    ui.gap(creditSectionContainer, 2);
    reminderValueView = ui.label("", 14, ui.muted, false);
    LinearLayout reminderRow = buildSettingRow("还款提醒", null, reminderValueView, true, this::showReminderDialog);
    reminderRow.setBackground(ui.segmentedShape(ui.surface, 1));
    creditSectionContainer.addView(reminderRow);

    ui.gap(creditSectionContainer, 2);
    expiryMonthValueView = ui.label("", 14, ui.muted, false);
    LinearLayout expiryMonthRow = buildSettingRow("到期月份", null, expiryMonthValueView, true, this::showExpiryMonthDialog);
    expiryMonthRow.setBackground(ui.segmentedShape(ui.surface, 1));
    creditSectionContainer.addView(expiryMonthRow);

    ui.gap(creditSectionContainer, 2);
    LinearLayout rankingRow = ui.row();
    rankingRow.setMinimumHeight(ui.dp(56));
    ui.pad(rankingRow, 16, 10, 16, 10);
    rankingRow.setBackground(ui.segmentedShape(ui.surface, 2));
    TextView rankingLabel = ui.label("参与「今日支付推荐」", 15, ui.text, false);
    rankingRow.addView(rankingLabel);
    TextView rankingHelp = ui.label("  ⓘ", 14, ui.muted, false);
    rankingHelp.setOnClickListener(v -> ui.notice("开启后，该信用账户将根据账单日和还款日参与免息期测算与今日支付推荐排序。"));
    rankingRow.addView(rankingHelp, new LinearLayout.LayoutParams(0, -2, 1));
    creditRankingSwitch = new Switch(this);
    creditRankingSwitch.setChecked(creditRankingValue);
    creditRankingSwitch.setOnCheckedChangeListener((btn, checked) -> creditRankingValue = checked);
    rankingRow.addView(creditRankingSwitch);
    rankingRow.setOnClickListener(v -> creditRankingSwitch.toggle());
    creditSectionContainer.addView(rankingRow);

    page.addView(creditSectionContainer);

    // 3. 账户设置 segmented group
    page.addView(ui.sectionTitle("账户设置"));

    includeInNetSwitch = new Switch(this);
    includeInNetSwitch.setChecked(includeInNetValue);
    includeInNetSwitch.setOnCheckedChangeListener((btn, checked) -> includeInNetValue = checked);
    LinearLayout includeRow = buildSwitchRow("计入净资产", includeInNetSwitch);
    includeRow.setBackground(ui.segmentedShape(ui.surface, 0));
    page.addView(includeRow);

    ui.gap(page, 2);
    hiddenSwitch = new Switch(this);
    hiddenSwitch.setChecked(hiddenValue);
    hiddenSwitch.setOnCheckedChangeListener((btn, checked) -> hiddenValue = checked);
    LinearLayout hiddenRow = buildSwitchRow("隐藏账户", hiddenSwitch);
    hiddenRow.setBackground(ui.segmentedShape(ui.surface, 1));
    page.addView(hiddenRow);

    ui.gap(page, 2);
    LinearLayout autoHideRow = ui.row();
    autoHideRow.setMinimumHeight(ui.dp(52));
    ui.pad(autoHideRow, 12, 6, 16, 6);
    autoHideRow.setBackground(ui.segmentedShape(ui.surface, 2));
    autoHideZeroCheck = new CheckBox(this);
    autoHideZeroCheck.setText("余额为0时自动隐藏，非0时自动显示");
    autoHideZeroCheck.setTextSize(13);
    autoHideZeroCheck.setTextColor(ui.muted);
    autoHideZeroCheck.setButtonTintList(ColorStateList.valueOf(ui.accent));
    autoHideZeroCheck.setChecked(autoHideZeroValue);
    autoHideZeroCheck.setOnCheckedChangeListener((btn, checked) -> autoHideZeroValue = checked);
    autoHideRow.addView(autoHideZeroCheck, new LinearLayout.LayoutParams(-1, -2));
    page.addView(autoHideRow);

    // 4. 扩展信息（选填） segmented group
    page.addView(ui.sectionTitle("扩展信息（选填）"));

    LinearLayout remarkBox = ui.col();
    ui.pad(remarkBox, 16, 10, 16, 12);
    remarkBox.setBackground(ui.segmentedShape(ui.surface, 0));
    remarkBox.addView(ui.label("备注", 12, ui.muted, false));
    remarkInput = new EditText(this);
    remarkInput.setTextSize(14);
    remarkInput.setHint("备注");
    remarkInput.setText(existingRemark);
    remarkInput.setTextColor(ui.text);
    remarkInput.setHintTextColor(ui.muted);
    remarkInput.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    remarkInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(300)});
    remarkBox.addView(remarkInput, new LinearLayout.LayoutParams(-1, -2));
    page.addView(remarkBox);

    cardNumberContainer = ui.col();
    ui.gap(cardNumberContainer, 2);
    LinearLayout cardNumberCard = ui.col();
    ui.pad(cardNumberCard, 16, 10, 16, 12);
    cardNumberCard.setBackground(ui.segmentedShape(ui.surface, 1));
    cardNumberCard.addView(ui.label("卡号", 12, ui.muted, false));
    cardNumberInput = new EditText(this);
    cardNumberInput.setSingleLine(true);
    cardNumberInput.setTextSize(14);
    cardNumberInput.setInputType(InputType.TYPE_CLASS_NUMBER);
    cardNumberInput.setHint("卡号");
    cardNumberInput.setText(existingCardNumber);
    cardNumberInput.setTextColor(ui.text);
    cardNumberInput.setHintTextColor(ui.muted);
    cardNumberInput.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    cardNumberInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(30)});
    cardNumberCard.addView(cardNumberInput, new LinearLayout.LayoutParams(-1, -2));
    cardNumberContainer.addView(cardNumberCard);
    page.addView(cardNumberContainer);

    ui.gap(page, 2);
    LinearLayout bankBox = ui.col();
    ui.pad(bankBox, 16, 10, 16, 12);
    bankBox.setBackground(ui.segmentedShape(ui.surface, 2));
    bankBox.addView(ui.label("其他信息（银行或机构）", 12, ui.muted, false));
    LinkedHashSet<String> banks = new LinkedHashSet<>();
    Collections.addAll(banks, "中国工商银行", "中国农业银行", "中国银行", "中国建设银行", "交通银行", "招商银行", "邮储银行");
    try (Ledger ledger = new Ledger(this);
         Cursor c = ledger.getReadableDatabase().rawQuery(
             "SELECT DISTINCT bank FROM asset_accounts WHERE bank<>'' ORDER BY bank", null)) {
      while (c.moveToNext()) {
        if (c.getString(0) != null) banks.add(c.getString(0));
      }
    }
    bankInput = new AutoCompleteTextView(this);
    bankInput.setTextSize(14);
    bankInput.setHint("其他信息");
    bankInput.setText(existingBank, false);
    bankInput.setTextColor(ui.text);
    bankInput.setHintTextColor(ui.muted);
    bankInput.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    bankInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(300)});
    bankInput.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_dropdown_item_1line, new ArrayList<>(banks)));
    bankInput.setThreshold(0);
    bankBox.addView(bankInput, new LinearLayout.LayoutParams(-1, -2));
    page.addView(bankBox);

    scroll.addView(page, new LinearLayout.LayoutParams(-1, -2));
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

    setContentView(root);
    refreshDynamicUi();
  }

  @Override
  protected void onResume() {
    super.onResume();
    AppearanceSettings.refreshIfChanged(this);
  }

  private ImageView chevronView() {
    ImageView iv = new ImageView(this);
    iv.setImageResource(R.drawable.account_ref_arrow_right);
    iv.setImageTintList(ColorStateList.valueOf(ui.muted));
    return iv;
  }

  private LinearLayout buildSettingRow(String title, String subtitle, TextView rightValueView, boolean showChevron, Runnable onClick) {
    LinearLayout row = ui.row();
    row.setMinimumHeight(ui.dp(56));
    ui.pad(row, 16, 12, 16, 12);

    LinearLayout left = ui.col();
    left.addView(ui.label(title, 15, ui.text, false));
    if (subtitle != null && !subtitle.isEmpty()) {
      TextView sub = ui.label(subtitle, 12, ui.muted, false);
      ui.pad(sub, 0, 2, 0, 0);
      left.addView(sub);
    }
    row.addView(left, new LinearLayout.LayoutParams(0, -2, 1));

    if (rightValueView != null) {
      row.addView(rightValueView);
    }
    if (showChevron) {
      ImageView chevron = chevronView();
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
      lp.leftMargin = ui.dp(6);
      row.addView(chevron, lp);
    }
    if (onClick != null) {
      row.setOnClickListener(v -> onClick.run());
    }
    return row;
  }

  private LinearLayout buildSwitchRow(String title, Switch sw) {
    LinearLayout row = ui.row();
    row.setMinimumHeight(ui.dp(56));
    ui.pad(row, 16, 10, 16, 10);
    row.addView(ui.label(title, 15, ui.text, false), new LinearLayout.LayoutParams(0, -2, 1));
    row.addView(sw);
    row.setOnClickListener(v -> sw.toggle());
    return row;
  }

  private void refreshDynamicUi() {
    if (!editMode && toolbarTitleView != null) {
      toolbarTitleView.setText("添加" + currentGroupName);
    }
    if (nameInput != null) {
      nameInput.setHint(currentSpec != null && currentSpec.borrowAccount ? "名称" : "账户名称");
    }
    if (typeValueView != null) {
      typeValueView.setText(currentGroupName);
    }

    int iconRes = AccountOverviewController.accountIconResource(selectedIconKey);
    if (selectedIconKey == null || selectedIconKey.isEmpty() || iconRes != 0) {
      iconPreviewImage.setVisibility(View.VISIBLE);
      iconPreviewImage.setImageResource(iconRes == 0 ? R.drawable.account_choice_ic_account_cash : iconRes);
      iconPreviewText.setVisibility(View.GONE);
    } else {
      iconPreviewImage.setVisibility(View.GONE);
      iconPreviewText.setVisibility(View.VISIBLE);
      iconPreviewText.setText(selectedIconKey);
    }

    currencyValueView.setText("CNY".equals(selectedCurrency) ? "人民币（CNY）" : "未设置");

    if (editMode) {
      if (creditAccount) {
        balanceTitleView.setText("当前欠款");
        balanceSubTitleView.setVisibility(View.VISIBLE);
        balanceSubTitleView.setText("已有账户余额请在账户详情中核对");
        BigDecimal displayDebt = existingBalanceValue.negate().setScale(2, RoundingMode.HALF_UP);
        if (displayDebt.signum() == 0) displayDebt = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        balanceValueView.setText(displayDebt.toPlainString());
      } else {
        balanceTitleView.setText("账户余额");
        balanceSubTitleView.setVisibility(View.VISIBLE);
        balanceSubTitleView.setText("已有账户余额请在账户详情中核对");
        balanceValueView.setText(existingBalanceValue.setScale(2, RoundingMode.HALF_UP).toPlainString());
      }
    } else {
      if (creditAccount) {
        balanceTitleView.setText("当前欠款");
        balanceSubTitleView.setVisibility(View.VISIBLE);
        balanceSubTitleView.setText("正数表示欠款，负数表示还款溢出");
      } else if (currentSpec != null && currentSpec.borrowAccount) {
        balanceTitleView.setText("账户余额");
        balanceSubTitleView.setVisibility(View.VISIBLE);
        balanceSubTitleView.setText("正数表示借出，负数表示借入");
      } else {
        balanceTitleView.setText("账户余额");
        balanceSubTitleView.setVisibility(View.GONE);
      }
      balanceValueView.setText(initialBalanceValue.setScale(2, RoundingMode.HALF_UP).toPlainString());
    }

    creditSectionContainer.setVisibility(creditAccount ? View.VISIBLE : View.GONE);
    if (creditAccount) {
      creditLimitValueView.setText(creditLimitValue.isEmpty() ? "未设置" : creditLimitValue);
      billingDayValueView.setText(billingDayValue > 0 ? ("每月" + billingDayValue + "号") : "未设置");
      boolean offset = "offset".equals(repayModeValue);
      repayModeValueView.setText(offset ? "账单日后间隔若干天" : "固定日期");
      repayDayRow.setVisibility(offset ? View.GONE : View.VISIBLE);
      repayIntervalRow.setVisibility(offset ? View.VISIBLE : View.GONE);
      repayDayValueView.setText(!offset && repayValue > 0 ? ("每月" + repayValue + "号") : "未设置");
      repayIntervalValueView.setText(offset && repayValue > 0 ? (repayValue + "天") : "未设置");
      String[] reminderLabels = {"无需提醒", "当天提醒", "提前3天+当天提醒", "提前7天+当天提醒"};
      reminderValueView.setText(reminderLabels[Math.max(0, Math.min(3, reminderChoiceValue))]);
      expiryMonthValueView.setText(expiryMonthValue.isEmpty() ? "未设置" : expiryMonthValue);
    }

    boolean showCardField = (currentSpec != null && currentSpec.cardAccount)
        || creditAccount
        || (cardNumberInput != null && !cardNumberInput.getText().toString().trim().isEmpty());
    if (cardNumberContainer != null) {
      cardNumberContainer.setVisibility(showCardField ? View.VISIBLE : View.GONE);
    }
  }

  private void openTypePicker() {
    Intent intent = new Intent(this, AccountTypeSelectActivity.class)
        .putExtra(AccountTypeSelectActivity.EXTRA_PICK_ONLY, true);
    startActivityForResult(intent, REQ_PICK_TYPE);
  }

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (requestCode == REQ_PICK_TYPE && resultCode == RESULT_OK && data != null) {
      String picked = data.getStringExtra(AccountTypeSelectActivity.EXTRA_TYPE_NAME);
      if (picked != null && !picked.trim().isEmpty()) {
        try (Ledger ledger = new Ledger(this)) {
          currentSpec = AccountTypes.resolveByName(ledger.getReadableDatabase(), picked.trim());
        }
        currentGroupName = currentSpec.name;
        creditAccount = currentSpec.credit;
        if (selectedIconKey == null || selectedIconKey.startsWith("@account:")) {
          selectedIconKey = currentSpec.iconKey;
        }
        refreshDynamicUi();
      }
    }
  }

  private void showIconPickerDialog() {
    String[] labels = {"现金", "银行卡", "信用卡", "借贷", "网络账户", "车辆", "卡片样式二", "卡片样式三", "充值账户", "云账户", "加油账户", "自定义文字"};
    String[] values = {"@account:cash", "@account:card", "@account:credit", "@account:borrow", "@account:online", "@account:car", "@account:card3", "@account:card4", "@account:prepaid", "@account:cloud", "@account:fuel", ""};
    int[] icons = {
        R.drawable.account_choice_ic_account_cash,
        R.drawable.account_choice_ic_account_card,
        R.drawable.account_choice_ic_account_card2,
        R.drawable.account_choice_ic_account_borrow,
        R.drawable.account_choice_ic_account_net,
        R.drawable.account_choice_ic_account_car,
        R.drawable.account_choice_ic_account_card3,
        R.drawable.account_choice_ic_account_card4,
        R.drawable.account_choice_ic_account_chongdian,
        R.drawable.account_choice_ic_account_cloud,
        R.drawable.account_choice_ic_account_jiayou,
        R.drawable.account_choice_ic_account_custom
    };
    int p8 = ui.dp(8), p24 = ui.dp(24), p72 = ui.dp(72);
    LinearLayout grid = ui.col();
    grid.setPadding(p8, 0, p8, p8);
    ScrollView scroll = new ScrollView(this);
    scroll.addView(grid);
    androidx.appcompat.app.AlertDialog picker = new MaterialAlertDialogBuilder(this)
        .setTitle("选择图标").setView(scroll).setNegativeButton("取消", null).create();

    for (int row = 0; row < (labels.length + 3) / 4; row++) {
      LinearLayout line = new LinearLayout(this);
      for (int column = 0; column < 4; column++) {
        int index = row * 4 + column;
        if (index >= labels.length) {
          line.addView(new View(this), new LinearLayout.LayoutParams(0, p72, 1));
          continue;
        }
        LinearLayout cell = ui.col();
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(0, p8, 0, p8);
        ImageView image = new ImageView(this);
        image.setImageResource(icons[index]);
        LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(p24, p24);
        imageParams.setMargins(p8, p8, p8, p8);
        cell.addView(image, imageParams);
        TextView label = ui.label(labels[index], 12, ui.muted, false);
        label.setGravity(Gravity.CENTER);
        cell.addView(label);
        cell.setContentDescription(labels[index]);
        cell.setOnClickListener(v -> {
          picker.dismiss();
          if (index == labels.length - 1) {
            EditText custom = new EditText(this);
            custom.setSingleLine(true);
            custom.setHint("图标文字");
            if (selectedIconKey != null && !selectedIconKey.startsWith("@account:")) {
              custom.setText(selectedIconKey);
            }
            new MaterialAlertDialogBuilder(this)
                .setTitle("自定义图标文字")
                .setView(custom)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                  String txt = custom.getText().toString().trim();
                  selectedIconKey = txt.isEmpty() ? currentSpec.iconKey : txt;
                  refreshDynamicUi();
                })
                .show();
          } else {
            selectedIconKey = values[index];
            refreshDynamicUi();
          }
        });
        line.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
      }
      grid.addView(line);
    }
    picker.show();
  }

  private void showCurrencyDialog() {
    String[] items = {"人民币（CNY）", "未设置"};
    int checked = "CNY".equals(selectedCurrency) ? 0 : 1;
    new MaterialAlertDialogBuilder(this)
        .setTitle("账户币种")
        .setSingleChoiceItems(items, checked, (dialog, which) -> {
          selectedCurrency = which == 0 ? "CNY" : "";
          refreshDynamicUi();
          dialog.dismiss();
        })
        .setNegativeButton("取消", null)
        .show();
  }

  private void onBalanceRowClicked() {
    if (editMode) {
      Toast.makeText(this, "已有账户余额请在账户详情中点击「核对余额」修改", Toast.LENGTH_SHORT).show();
      return;
    }
    LinearLayout wrap = ui.col();
    ui.pad(wrap, 20, 8, 20, 0);
    if (creditAccount) {
      wrap.addView(ui.label("正数表示欠款，负数表示还款溢出", 12, ui.muted, false));
    } else if (currentSpec != null && currentSpec.borrowAccount) {
      wrap.addView(ui.label("正数表示借出，负数表示借入", 12, ui.muted, false));
    }
    EditText input = new EditText(this);
    input.setSingleLine(true);
    input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
    String currentText = initialBalanceValue.signum() == 0 ? "" : initialBalanceValue.toPlainString();
    input.setHint("0.00");
    input.setText(currentText);
    input.selectAll();
    wrap.addView(input);

    new MaterialAlertDialogBuilder(this)
        .setTitle(creditAccount ? "当前欠款" : "账户余额")
        .setView(wrap)
        .setNegativeButton("取消", null)
        .setPositiveButton("确定", (d, w) -> {
          String raw = input.getText().toString().trim();
          if (raw.isEmpty()) {
            initialBalanceValue = BigDecimal.ZERO;
            refreshDynamicUi();
            return;
          }
          try {
            BigDecimal val = MoneyValues.parse(raw, false);
            if (val.scale() > 2) throw new IllegalArgumentException("金额最多两位小数");
            initialBalanceValue = val;
            refreshDynamicUi();
          } catch (Exception e) {
            Toast.makeText(this, "请输入有效金额（最多两位小数）", Toast.LENGTH_SHORT).show();
          }
        })
        .show();
  }

  private void showCreditLimitDialog() {
    LinearLayout wrap = ui.col();
    ui.pad(wrap, 20, 8, 20, 0);
    EditText input = new EditText(this);
    input.setSingleLine(true);
    input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    input.setHint("信用额度（可留空）");
    input.setText(creditLimitValue);
    input.selectAll();
    wrap.addView(input);

    new MaterialAlertDialogBuilder(this)
        .setTitle("信用额度")
        .setView(wrap)
        .setNegativeButton("取消", null)
        .setNeutralButton("清除", (d, w) -> {
          creditLimitValue = "";
          refreshDynamicUi();
        })
        .setPositiveButton("确定", (d, w) -> {
          String raw = input.getText().toString().trim();
          if (raw.isEmpty()) {
            creditLimitValue = "";
            refreshDynamicUi();
            return;
          }
          try {
            BigDecimal val = MoneyValues.parse(raw, false);
            if (val.signum() < 0 || val.scale() > 2) throw new IllegalArgumentException();
            creditLimitValue = val.toPlainString();
            refreshDynamicUi();
          } catch (Exception e) {
            Toast.makeText(this, "信用额度须为非负数，最多两位小数", Toast.LENGTH_SHORT).show();
          }
        })
        .show();
  }

  private void showBillingDayDialog() {
    String[] options = new String[32];
    options[0] = "未设置";
    for (int i = 1; i <= 31; i++) options[i] = "每月" + i + "号";
    int checked = (billingDayValue >= 1 && billingDayValue <= 31) ? billingDayValue : 0;
    new MaterialAlertDialogBuilder(this)
        .setTitle("账单日")
        .setSingleChoiceItems(options, checked, (dialog, which) -> {
          billingDayValue = which;
          refreshDynamicUi();
          dialog.dismiss();
        })
        .setNegativeButton("取消", null)
        .show();
  }

  private void showRepayModeDialog() {
    String[] options = {"固定日期", "账单日后间隔若干天"};
    int checked = "offset".equals(repayModeValue) ? 1 : 0;
    new MaterialAlertDialogBuilder(this)
        .setTitle("还款日类型")
        .setSingleChoiceItems(options, checked, (dialog, which) -> {
          String nextMode = which == 1 ? "offset" : "fixed";
          if (!nextMode.equals(repayModeValue)) {
            repayModeValue = nextMode;
            if ("fixed".equals(repayModeValue) && repayValue > 31) {
              repayValue = 0;
            }
          }
          refreshDynamicUi();
          dialog.dismiss();
        })
        .setNegativeButton("取消", null)
        .show();
  }

  private void showRepayDayDialog() {
    String[] options = new String[32];
    options[0] = "未设置";
    for (int i = 1; i <= 31; i++) options[i] = "每月" + i + "号";
    int checked = (repayValue >= 1 && repayValue <= 31) ? repayValue : 0;
    new MaterialAlertDialogBuilder(this)
        .setTitle("还款日")
        .setSingleChoiceItems(options, checked, (dialog, which) -> {
          repayValue = which;
          refreshDynamicUi();
          dialog.dismiss();
        })
        .setNegativeButton("取消", null)
        .show();
  }

  private void showRepayIntervalDialog() {
    LinearLayout wrap = ui.col();
    ui.pad(wrap, 20, 8, 20, 0);
    EditText input = new EditText(this);
    input.setSingleLine(true);
    input.setInputType(InputType.TYPE_CLASS_NUMBER);
    input.setHint("间隔天数 1–60（可留空）");
    input.setText(repayValue > 0 ? Integer.toString(repayValue) : "");
    input.selectAll();
    wrap.addView(input);

    new MaterialAlertDialogBuilder(this)
        .setTitle("还款间隔（天）")
        .setView(wrap)
        .setNegativeButton("取消", null)
        .setNeutralButton("清除", (d, w) -> {
          repayValue = 0;
          refreshDynamicUi();
        })
        .setPositiveButton("确定", (d, w) -> {
          String raw = input.getText().toString().trim();
          if (raw.isEmpty()) {
            repayValue = 0;
            refreshDynamicUi();
            return;
          }
          try {
            int val = Integer.parseInt(raw);
            if (val < 1 || val > 60) throw new NumberFormatException();
            repayValue = val;
            refreshDynamicUi();
          } catch (NumberFormatException e) {
            Toast.makeText(this, "还款间隔须为 1–60 天", Toast.LENGTH_SHORT).show();
          }
        })
        .show();
  }

  private void showReminderDialog() {
    String[] options = {"无需提醒", "当天提醒", "提前3天+当天提醒", "提前7天+当天提醒"};
    new MaterialAlertDialogBuilder(this)
        .setTitle("还款提醒")
        .setSingleChoiceItems(options, reminderChoiceValue, (dialog, which) -> {
          reminderChoiceValue = which;
          refreshDynamicUi();
          dialog.dismiss();
        })
        .setNegativeButton("取消", null)
        .show();
  }

  private void showExpiryMonthDialog() {
    LinearLayout wrap = ui.col();
    ui.pad(wrap, 20, 8, 20, 0);
    EditText input = new EditText(this);
    input.setSingleLine(true);
    input.setHint("格式 yyyy-MM（如 2028-12，可留空）");
    input.setText(expiryMonthValue);
    input.selectAll();
    wrap.addView(input);

    new MaterialAlertDialogBuilder(this)
        .setTitle("到期月份")
        .setView(wrap)
        .setNegativeButton("取消", null)
        .setNeutralButton("清除", (d, w) -> {
          expiryMonthValue = "";
          refreshDynamicUi();
        })
        .setPositiveButton("确定", (d, w) -> {
          String raw = input.getText().toString().trim();
          if (!raw.isEmpty()) {
            try {
              java.time.YearMonth.parse(raw);
            } catch (Exception e) {
              Toast.makeText(this, "到期月份格式应为 yyyy-MM", Toast.LENGTH_SHORT).show();
              return;
            }
          }
          expiryMonthValue = raw;
          refreshDynamicUi();
        })
        .show();
  }

  private void saveAccount() {
    String trimmedName = nameInput.getText().toString().trim();
    if (trimmedName.isEmpty()) {
      Toast.makeText(this, "请输入账户名称", Toast.LENGTH_SHORT).show();
      return;
    }
    if (currentGroupName == null || currentGroupName.trim().isEmpty()) {
      Toast.makeText(this, "请选择账户类型", Toast.LENGTH_SHORT).show();
      return;
    }
    if (!profileLoaded) {
      Toast.makeText(this, "账户资料读取失败，请重试", Toast.LENGTH_LONG).show();
      return;
    }

    String targetId = editMode ? accountId : UUID.randomUUID().toString();
    String remark = remarkInput.getText().toString().trim();
    String cardNumber = cardNumberInput.getText().toString().trim();
    String bank = bankInput.getText().toString().trim();

    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountOverviewController.initTables(db);
      AccountTypes.ensure(db);
      AccountProfiles.ensure(db);
      AccountCreditSettings.ensure(db);
      CreditDueReminders.ensure(db);

      ContentValues accountCv = new ContentValues();
      accountCv.put("name", trimmedName);
      accountCv.put("account_group", currentGroupName.trim());
      accountCv.put("bank", bank);
      accountCv.put("icon", selectedIconKey == null ? "" : selectedIconKey);

      ContentValues profileCv = AccountProfiles.values(
          targetId,
          creditAccount ? "credit" : "normal",
          remark,
          selectedCurrency,
          includeInNetValue,
          hiddenValue,
          autoHideZeroValue,
          cardNumber);

      ContentValues creditCv = null;
      if (creditAccount) {
        creditCv = AccountCreditSettings.values(
            targetId,
            creditLimitValue,
            billingDayValue,
            repayModeValue,
            repayValue,
            expiryMonthValue,
            sameDayNextValue,
            creditRankingValue);
      }

      db.beginTransaction();
      try {
        if (!editMode) {
          BigDecimal storedBalance = creditAccount && initialBalanceValue.signum() != 0
              ? initialBalanceValue.negate()
              : initialBalanceValue;
          if (storedBalance.scale() > 2) throw new IllegalArgumentException("余额最多两位小数");
          accountCv.put("id", targetId);
          accountCv.put("balance", storedBalance.toPlainString());
          try (Cursor order = db.rawQuery("SELECT COALESCE(MAX(sort_order),-1)+1 FROM asset_accounts", null)) {
            if (order.moveToFirst()) accountCv.put("sort_order", order.getInt(0));
          }
          db.insertOrThrow("asset_accounts", null, accountCv);
        } else {
          if (db.update("asset_accounts", accountCv, "id=?", new String[]{targetId}) != 1) {
            throw new IllegalStateException("账户不存在");
          }
        }

        AccountProfiles.save(db, profileCv);
        if (creditCv != null) {
          AccountCreditSettings.save(db, creditCv);
          if ("CNY".equals(selectedCurrency)) {
            ContentValues remCv = new ContentValues();
            remCv.put("account_id", targetId);
            remCv.put("enabled", reminderChoiceValue == 0 ? 0 : 1);
            remCv.put("lead_days", reminderChoiceValue == 2 ? 3 : (reminderChoiceValue == 3 ? 7 : 0));
            db.insertWithOnConflict("credit_due_reminders", null, remCv, SQLiteDatabase.CONFLICT_REPLACE);
          } else if (reminderChoiceValue > 0) {
            throw new IllegalArgumentException("还款提醒仅支持人民币（CNY）信用账户");
          }
        } else {
          CreditDueReminders.deleteForAccount(db, targetId);
        }
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
    } catch (Exception e) {
      Toast.makeText(this, "保存失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
      return;
    }

    if (creditAccount && reminderChoiceValue > 0) {
      CreditDueReminders.requestCheck(this);
      if (Build.VERSION.SDK_INT >= 33
          && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
              != PackageManager.PERMISSION_GRANTED) {
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY_PERMISSION);
      }
    }
    LedgerWidgets.refreshAllAsync(this);

    Intent result = new Intent().putExtra(EXTRA_SAVED_ACCOUNT_ID, targetId);
    setResult(RESULT_OK, result);
    finish();
  }
}
