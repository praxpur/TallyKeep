package cn.localledger.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full-screen Material 3 Budget Settings / Create / Edit view aligned with 小星记账's
 * budget_create_activity.xml (direction, 基本信息, 关联范围, 其他).
 */
final class BudgetEditScreen {
  interface Listener {
    void onSaved(String budgetId);

    void onDeleted();

    void onBack();
  }

  private final Activity activity;
  private final SettingsUi ui;
  private final BudgetStore.Budget editing; // null when creating
  private final Listener listener;

  private final BudgetStore.Spec draft;
  private final Map<String, String> allCategories;
  private final Map<String, CategoryStore.Category> categoryLookup;
  private final Map<String, String> allAccounts;

  private boolean autoName = false;
  private TextView toolbarTitle;
  private TextInputLayout nameLayout;
  private TextInputEditText nameEdit;
  private ImageView iconPreview;
  private TextView periodValueView;
  private LinearLayout startRow;
  private TextView startValueView;
  private LinearLayout endRow;
  private TextView endValueView;
  private TextInputLayout amountLayout;
  private TextInputEditText amountEdit;
  private TextView lastMonthHintView;
  private MaterialSwitch carrySwitch;
  private LinearLayout carriedRow;
  private TextView carriedValueView;
  private TextView formulaInfoView;
  private TextView categoryValueView;
  private TextView accountValueView;

  private BudgetEditScreen(
      Activity activity,
      SettingsUi ui,
      String month,
      String initialKind,
      BudgetStore.Budget editing,
      Listener listener) {
    this.activity = activity;
    this.ui = ui;
    this.editing = editing;
    this.listener = listener;
    this.allCategories = BudgetUiKit.loadCategories(activity);
    this.categoryLookup = BudgetUiKit.loadCategoryMap(activity);
    this.allAccounts = BudgetUiKit.loadAccounts(activity);

    if (editing != null) {
      this.draft = editing.toSpec();
    } else {
      this.draft = new BudgetStore.Spec();
      this.draft.month = month;
      this.draft.kind = initialKind == null ? BudgetStore.KIND_EXPENSES : initialKind;
      this.draft.periodType = BudgetStore.PERIOD_MONTH;
      this.draft.amount = "";
      this.draft.showHome = true;
      this.draft.hidden = false;
      BudgetStore.PeriodRange weekDefault =
          BudgetStore.resolvePeriod(month, BudgetStore.PERIOD_WEEK, "", "");
      this.draft.startDate = weekDefault.start.toString();
      this.draft.endDate = weekDefault.end.toString();
      this.autoName = true;
    }
  }

  static View build(
      Activity activity,
      SettingsUi ui,
      String month,
      String initialKind,
      BudgetStore.Budget editing,
      Listener listener) {
    return new BudgetEditScreen(activity, ui, month, initialKind, editing, listener).render();
  }

  private View render() {
    LinearLayout root = ui.col();
    root.setBackgroundColor(ui.background);
    View bar = ui.toolbar(titleText(), listener::onBack);
    toolbarTitle = findFirstTextView(bar);
    root.addView(bar);

    ScrollView scroll = new ScrollView(activity);
    scroll.setFillViewport(true);
    LinearLayout body = ui.col();
    ui.pad(body, 12, 8, 12, 28);
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

    if (editing == null) {
      body.addView(buildDirectionSelector());
      ui.gap(body, 8);
    }

    body.addView(ui.sectionTitle("基本信息"));
    body.addView(buildBasicInfoCard());

    ui.gap(body, 8);
    body.addView(ui.sectionTitle("关联范围"));
    body.addView(buildScopeCard());

    ui.gap(body, 8);
    body.addView(ui.sectionTitle("其他"));
    body.addView(buildOtherCard());

    ui.gap(body, 20);
    MaterialButton saveBtn = new MaterialButton(activity);
    saveBtn.setText("保存");
    saveBtn.setCornerRadius(ui.dp(24));
    saveBtn.setMinimumHeight(ui.dp(50));
    saveBtn.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    saveBtn.setTextColor(BudgetUiKit.onPrimaryColor(ui));
    saveBtn.setRippleColor(ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)));
    saveBtn.setOnClickListener(v -> save());
    body.addView(saveBtn, new LinearLayout.LayoutParams(-1, -2));

    if (editing != null) {
      ui.gap(body, 10);
      MaterialButton delBtn =
          new MaterialButton(
              activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
      delBtn.setText(BudgetStore.KIND_EXPENSES.equals(draft.kind) ? "删除预算" : "删除目标");
      delBtn.setCornerRadius(ui.dp(24));
      delBtn.setMinimumHeight(ui.dp(48));
      int err = BudgetUiKit.errorColor(ui);
      BudgetUiKit.styleOutlinedButton(delBtn, ui, err, err);
      delBtn.setRippleColor(ColorStateList.valueOf(BudgetUiKit.softTint(err, ui.dark)));
      delBtn.setOnClickListener(v -> confirmDelete());
      body.addView(delBtn, new LinearLayout.LayoutParams(-1, -2));
    }

    refreshDynamicState();
    return root;
  }

  private View buildDirectionSelector() {
    MaterialButtonToggleGroup group = new MaterialButtonToggleGroup(activity);
    group.setSingleSelection(true);
    group.setSelectionRequired(true);

    String[] kinds = {
      BudgetStore.KIND_EXPENSES, BudgetStore.KIND_INCOME, BudgetStore.KIND_BALANCE
    };
    int[] ids = {View.generateViewId(), View.generateViewId(), View.generateViewId()};
    for (int i = 0; i < kinds.length; i++) {
      String k = kinds[i];
      MaterialButton btn =
          new MaterialButton(
              activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
      btn.setId(ids[i]);
      btn.setText(BudgetStore.kindName(k));
      btn.setTextSize(13f);
      btn.setCheckable(true);
      BudgetUiKit.styleToggleButton(btn, ui);
      btn.setOnClickListener(
          v -> {
            draft.kind = k;
            refreshDynamicState();
          });
      group.addView(btn, new LinearLayout.LayoutParams(0, -2, 1f));
      if (k.equals(draft.kind)) group.check(ids[i]);
    }
    return group;
  }

  private View buildBasicInfoCard() {
    LinearLayout stack = ui.col();
    int cardBg = BudgetUiKit.cardSurface(ui);

    // 1. Name input
    LinearLayout nameBox = ui.col();
    nameBox.setBackground(ui.segmentedShape(cardBg, 0));
    ui.pad(nameBox, 16, 14, 16, 10);
    nameLayout =
        new TextInputLayout(
            activity,
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle);
    nameLayout.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
    nameLayout.setHint("名称");
    BudgetUiKit.styleTextInput(nameLayout, ui);
    nameEdit = new TextInputEditText(nameLayout.getContext());
    nameEdit.setSingleLine(true);
    nameEdit.setTextColor(ui.text);
    nameEdit.setText(draft.name == null ? "" : draft.name);
    nameEdit.addTextChangedListener(
        new TextWatcher() {
          @Override
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          @Override
          public void onTextChanged(CharSequence s, int start, int before, int count) {}

          @Override
          public void afterTextChanged(Editable s) {
            if (nameEdit.hasFocus()) autoName = false;
            draft.name = s.toString();
          }
        });
    nameLayout.addView(nameEdit);
    nameBox.addView(nameLayout);
    stack.addView(nameBox);

    ui.gap(stack, 2);

    // 2. Icon picker row
    LinearLayout iconRow = ui.row();
    iconRow.setMinimumHeight(ui.dp(56));
    iconRow.setGravity(Gravity.CENTER_VERTICAL);
    iconRow.setBackground(ui.segmentedShape(cardBg, 1));
    ui.pad(iconRow, 16, 10, 14, 10);
    iconRow.addView(ui.label("图标", 15, ui.text, false), new LinearLayout.LayoutParams(0, -2, 1f));
    iconPreview = new ImageView(activity);
    iconRow.addView(iconPreview, new LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)));
    ImageView iconArrow = new ImageView(activity);
    iconArrow.setImageResource(R.drawable.refund_ic_arrow_right_small);
    iconArrow.setImageTintList(ColorStateList.valueOf(ui.muted));
    LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
    al.leftMargin = ui.dp(8);
    iconRow.addView(iconArrow, al);
    iconRow.setOnClickListener(v -> showIconPicker());
    stack.addView(iconRow);

    ui.gap(stack, 2);

    // 3. Period row + optional custom date rows
    LinearLayout periodRow = ui.row();
    periodRow.setMinimumHeight(ui.dp(56));
    periodRow.setGravity(Gravity.CENTER_VERTICAL);
    periodRow.setBackground(ui.segmentedShape(cardBg, 1));
    ui.pad(periodRow, 16, 10, 14, 10);
    periodRow.addView(ui.label("周期", 15, ui.text, false), new LinearLayout.LayoutParams(0, -2, 1f));
    periodValueView = ui.label("", 13, ui.muted, false);
    periodRow.addView(periodValueView);
    ImageView pArrow = new ImageView(activity);
    pArrow.setImageResource(R.drawable.refund_ic_arrow_right_small);
    pArrow.setImageTintList(ColorStateList.valueOf(ui.muted));
    LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
    pl.leftMargin = ui.dp(6);
    periodRow.addView(pArrow, pl);
    periodRow.setOnClickListener(v -> showPeriodPicker());
    stack.addView(periodRow);

    LinearLayout.LayoutParams dateGapLp = new LinearLayout.LayoutParams(-1, -2);
    dateGapLp.topMargin = ui.dp(2);

    startRow = makeDateRow("开始日期", cardBg, () -> pickDate(true));
    startValueView = (TextView) startRow.getChildAt(1);
    stack.addView(startRow, dateGapLp);

    endRow = makeDateRow("结束日期", cardBg, () -> pickDate(false));
    endValueView = (TextView) endRow.getChildAt(1);
    LinearLayout.LayoutParams endGapLp = new LinearLayout.LayoutParams(-1, -2);
    endGapLp.topMargin = ui.dp(2);
    stack.addView(endRow, endGapLp);

    ui.gap(stack, 2);

    // 4. Amount input card
    LinearLayout amountBox = ui.col();
    amountBox.setBackground(ui.segmentedShape(cardBg, 1));
    ui.pad(amountBox, 16, 14, 16, 12);
    amountLayout =
        new TextInputLayout(
            activity,
            null,
            com.google.android.material.R.attr.textInputOutlinedStyle);
    amountLayout.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
    amountLayout.setPrefixText("¥ ");
    BudgetUiKit.styleTextInput(amountLayout, ui);
    amountEdit = new TextInputEditText(amountLayout.getContext());
    amountEdit.setSingleLine(true);
    amountEdit.setTextColor(ui.text);
    amountEdit.setText(draft.amount == null ? "" : draft.amount);
    amountEdit.addTextChangedListener(
        new TextWatcher() {
          @Override
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          @Override
          public void onTextChanged(CharSequence s, int start, int before, int count) {}

          @Override
          public void afterTextChanged(Editable s) {
            draft.amount = s.toString();
            updateFormulaInfo();
          }
        });
    amountLayout.addView(amountEdit);
    amountBox.addView(amountLayout);

    lastMonthHintView = ui.label("", 12, ui.muted, false);
    LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
    hlp.topMargin = ui.dp(6);
    amountBox.addView(lastMonthHintView, hlp);
    stack.addView(amountBox);

    ui.gap(stack, 2);

    // 5. Carry-over switch + carried amount row
    LinearLayout carryRow = ui.row();
    carryRow.setMinimumHeight(ui.dp(60));
    carryRow.setGravity(Gravity.CENTER_VERTICAL);
    carryRow.setBackground(ui.segmentedShape(cardBg, 1));
    ui.pad(carryRow, 16, 10, 14, 10);
    LinearLayout carryTextCol = ui.col();
    carryTextCol.addView(ui.label("自动结转", 15, ui.text, false));
    carryTextCol.addView(ui.label("复制到下个周期时自动带入本期结余或超支", 12, ui.muted, false));
    carryRow.addView(carryTextCol, new LinearLayout.LayoutParams(0, -2, 1f));
    carrySwitch = new MaterialSwitch(activity);
    BudgetUiKit.styleSwitch(carrySwitch, ui);
    carrySwitch.setChecked(draft.carryOver);
    carrySwitch.setOnCheckedChangeListener(
        (btn, isChecked) -> {
          draft.carryOver = isChecked;
          refreshCarryVisibility();
        });
    carryRow.addView(carrySwitch);
    carryRow.setOnClickListener(v -> carrySwitch.toggle());
    stack.addView(carryRow);

    carriedRow = ui.row();
    carriedRow.setMinimumHeight(ui.dp(52));
    carriedRow.setGravity(Gravity.CENTER_VERTICAL);
    carriedRow.setBackground(ui.segmentedShape(cardBg, 1));
    ui.pad(carriedRow, 16, 10, 14, 10);
    carriedRow.addView(ui.label("已结转额度", 15, ui.text, false), new LinearLayout.LayoutParams(0, -2, 1f));
    carriedValueView = ui.label("", 14, ui.accent, true);
    carriedRow.addView(carriedValueView);
    ImageView cArrow = new ImageView(activity);
    cArrow.setImageResource(R.drawable.refund_ic_arrow_right_small);
    cArrow.setImageTintList(ColorStateList.valueOf(ui.muted));
    LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
    cl.leftMargin = ui.dp(6);
    carriedRow.addView(cArrow, cl);
    carriedRow.setOnClickListener(v -> editCarriedAmount());
    LinearLayout.LayoutParams carriedLp = new LinearLayout.LayoutParams(-1, -2);
    carriedLp.topMargin = ui.dp(2);
    stack.addView(carriedRow, carriedLp);

    ui.gap(stack, 2);

    // 6. Formula summary footer
    LinearLayout formulaBox = ui.col();
    formulaBox.setBackground(ui.segmentedShape(BudgetUiKit.surfaceVariant(ui), 2));
    ui.pad(formulaBox, 16, 10, 16, 10);
    formulaInfoView = ui.label("", 12, ui.muted, false);
    formulaBox.addView(formulaInfoView);
    stack.addView(formulaBox);

    return stack;
  }

  private LinearLayout makeDateRow(String label, int cardBg, Runnable onClick) {
    LinearLayout row = ui.row();
    row.setMinimumHeight(ui.dp(50));
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setBackground(ui.segmentedShape(cardBg, 1));
    ui.pad(row, 16, 8, 14, 8);
    row.addView(ui.label(label, 14, ui.text, false), new LinearLayout.LayoutParams(0, -2, 1f));
    row.addView(ui.label("", 13, ui.accent, false));
    ImageView arrow = new ImageView(activity);
    arrow.setImageResource(R.drawable.refund_ic_arrow_right_small);
    arrow.setImageTintList(ColorStateList.valueOf(ui.muted));
    LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
    al.leftMargin = ui.dp(6);
    row.addView(arrow, al);
    row.setOnClickListener(v -> onClick.run());
    return row;
  }

  private View buildScopeCard() {
    LinearLayout stack = ui.col();
    int cardBg = BudgetUiKit.cardSurface(ui);

    LinearLayout catRow =
        BudgetUiKit.infoRow(
            activity,
            ui,
            R.drawable.budget_ic_class,
            "类别",
            "",
            0,
            this::showCategoryPicker);
    categoryValueView = (TextView) catRow.getChildAt(2);
    stack.addView(catRow);

    ui.gap(stack, 2);

    LinearLayout accRow =
        BudgetUiKit.infoRow(
            activity,
            ui,
            R.drawable.reference_ic_account_outline,
            "账户",
            "",
            2,
            this::showAccountPicker);
    accountValueView = (TextView) accRow.getChildAt(2);
    stack.addView(accRow);

    return stack;
  }

  private View buildOtherCard() {
    LinearLayout stack = ui.col();
    int cardBg = BudgetUiKit.cardSurface(ui);

    LinearLayout homeRow = ui.row();
    homeRow.setMinimumHeight(ui.dp(56));
    homeRow.setGravity(Gravity.CENTER_VERTICAL);
    homeRow.setBackground(ui.segmentedShape(cardBg, 0));
    ui.pad(homeRow, 16, 10, 14, 10);
    homeRow.addView(
        ui.label("在应用首页显示", 15, ui.text, false), new LinearLayout.LayoutParams(0, -2, 1f));
    MaterialSwitch homeSwitch = new MaterialSwitch(activity);
    BudgetUiKit.styleSwitch(homeSwitch, ui);
    homeSwitch.setChecked(draft.showHome);
    homeSwitch.setOnCheckedChangeListener((b, c) -> draft.showHome = c);
    homeRow.addView(homeSwitch);
    homeRow.setOnClickListener(v -> homeSwitch.toggle());
    stack.addView(homeRow);

    ui.gap(stack, 2);

    LinearLayout hideRow = ui.row();
    hideRow.setMinimumHeight(ui.dp(60));
    hideRow.setGravity(Gravity.CENTER_VERTICAL);
    hideRow.setBackground(ui.segmentedShape(cardBg, 2));
    ui.pad(hideRow, 16, 10, 14, 10);
    LinearLayout hideText = ui.col();
    hideText.addView(ui.label("隐藏", 15, ui.text, false));
    hideText.addView(ui.label("隐藏后可在列表右上角「隐藏项」中查看", 12, ui.muted, false));
    hideRow.addView(hideText, new LinearLayout.LayoutParams(0, -2, 1f));
    MaterialSwitch hideSwitch = new MaterialSwitch(activity);
    BudgetUiKit.styleSwitch(hideSwitch, ui);
    hideSwitch.setChecked(draft.hidden);
    hideSwitch.setOnCheckedChangeListener((b, c) -> draft.hidden = c);
    hideRow.addView(hideSwitch);
    hideRow.setOnClickListener(v -> hideSwitch.toggle());
    stack.addView(hideRow);

    return stack;
  }

  private void refreshDynamicState() {
    if (toolbarTitle != null) toolbarTitle.setText(titleText());

    boolean isExpense = BudgetStore.KIND_EXPENSES.equals(draft.kind);
    boolean isBalance = BudgetStore.KIND_BALANCE.equals(draft.kind);

    nameLayout.setHint(isExpense ? "预算名称" : "目标名称");
    amountLayout.setHint(isExpense ? "预算额度" : "目标金额");
    amountLayout.setHelperText(isBalance ? "结余 = 收入 - 支出，目标金额可设置为负数" : null);
    amountEdit.setInputType(
        InputType.TYPE_CLASS_NUMBER
            | InputType.TYPE_NUMBER_FLAG_DECIMAL
            | (isBalance ? InputType.TYPE_NUMBER_FLAG_SIGNED : 0));

    if (autoName && editing == null) {
      String suggested = suggestName();
      nameEdit.setText(suggested);
      draft.name = suggested;
    }

    int color = BudgetUiKit.resolveIconColor(draft.iconColor, draft.kind, ui);
    int res = BudgetUiKit.resolveIconRes(categoryLookup, draft.iconKey, draft.category, draft.kind);
    iconPreview.setImageResource(res);
    iconPreview.setImageTintList(ColorStateList.valueOf(color));
    iconPreview.setBackground(BudgetUiKit.pillBg(BudgetUiKit.softTint(color, ui.dark), ui.dp(32)));
    int p = ui.dp(6);
    iconPreview.setPadding(p, p, p, p);

    BudgetStore.PeriodRange pr =
        BudgetStore.resolvePeriod(draft.month, draft.periodType, draft.startDate, draft.endDate);
    periodValueView.setText(
        BudgetStore.periodFrequencyLabel(draft.periodType) + " · " + pr.formatRange(false));

    boolean showDates =
        BudgetStore.PERIOD_CUSTOM.equals(draft.periodType)
            || BudgetStore.PERIOD_WEEK.equals(draft.periodType);
    startRow.setVisibility(showDates ? View.VISIBLE : View.GONE);
    endRow.setVisibility(BudgetStore.PERIOD_CUSTOM.equals(draft.periodType) ? View.VISIBLE : View.GONE);
    startValueView.setText(pr.start.toString());
    endValueView.setText(pr.end.toString());

    refreshCarryVisibility();
    updateScopeLabels();
    updateLastMonthHint();
    updateFormulaInfo();
  }

  private void refreshCarryVisibility() {
    boolean show =
        draft.carryOver
            || new BigDecimal(draft.carriedAmount == null ? "0" : draft.carriedAmount).signum() != 0
            || editing != null;
    carriedRow.setVisibility(show ? View.VISIBLE : View.GONE);
    BigDecimal carried = BigDecimal.ZERO;
    try {
      carried = BudgetStore.signedMoney(draft.carriedAmount);
    } catch (Exception ignored) {
    }
    carriedValueView.setText(BudgetUiKit.signedDeltaYuan(carried));
    updateFormulaInfo();
  }

  private void updateScopeLabels() {
    if (draft.category == null || draft.category.isEmpty()) {
      categoryValueView.setText("全部分类");
    } else {
      List<String> names = new ArrayList<>();
      for (String id : BudgetStore.splitTokens(draft.category)) {
        names.add(allCategories.getOrDefault(id, CategoryStore.displayName(categoryLookup, id)));
      }
      categoryValueView.setText(String.join("、", names));
    }

    if (draft.account == null || draft.account.isEmpty()) {
      accountValueView.setText("全部账户");
    } else {
      List<String> names = new ArrayList<>();
      for (String id : BudgetStore.splitTokens(draft.account)) {
        names.add(allAccounts.getOrDefault(id, "指定账户"));
      }
      accountValueView.setText(String.join("、", names));
    }
  }

  private void updateLastMonthHint() {
    try (Ledger ledger = new Ledger(activity)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      BigDecimal prev =
          BudgetStore.previousMonthActual(db, draft.month, draft.kind, draft.category, draft.account);
      String verb =
          BudgetStore.KIND_EXPENSES.equals(draft.kind)
              ? "支出"
              : BudgetStore.KIND_INCOME.equals(draft.kind) ? "收入" : "结余";
      lastMonthHintView.setText("参考：上月同范围" + verb + " " + BudgetUiKit.signedYuan(prev));
    } catch (Exception e) {
      lastMonthHintView.setText("");
    }
  }

  private void updateFormulaInfo() {
    BigDecimal base = BigDecimal.ZERO;
    try {
      base = BudgetStore.targetMoney(draft.kind, draft.amount);
    } catch (Exception ignored) {
    }
    BigDecimal carried = BigDecimal.ZERO;
    try {
      carried = BudgetStore.signedMoney(draft.carriedAmount);
    } catch (Exception ignored) {
    }
    BigDecimal transferAdj = editing != null ? editing.adjustment : BigDecimal.ZERO;
    BigDecimal total = base.add(carried).add(transferAdj);
    String title = BudgetStore.KIND_EXPENSES.equals(draft.kind) ? "总预算额度 " : "总目标金额 ";
    formulaInfoView.setText(
        title
            + BudgetUiKit.signedYuan(total)
            + "（基础 "
            + BudgetUiKit.signedYuan(base)
            + " · 结转 "
            + BudgetUiKit.signedDeltaYuan(carried)
            + (transferAdj.signum() != 0
                ? " · 转移调整 " + BudgetUiKit.signedDeltaYuan(transferAdj)
                : "")
            + "）");
  }

  private String suggestName() {
    if (draft.category != null && !draft.category.isEmpty()) {
      List<String> cats = BudgetStore.splitTokens(draft.category);
      if (cats.size() == 1) {
        String cat = CategoryStore.displayName(categoryLookup, cats.get(0));
        return cat + (BudgetStore.KIND_EXPENSES.equals(draft.kind) ? "预算" : "目标");
      }
    }
    return BudgetStore.periodLabel(draft.periodType, draft.kind);
  }

  private String titleText() {
    if (editing != null) {
      return BudgetStore.KIND_EXPENSES.equals(draft.kind) ? "编辑预算" : "编辑目标";
    }
    return "创建" + BudgetStore.kindName(draft.kind);
  }

  private void showPeriodPicker() {
    String[] codes = {
      BudgetStore.PERIOD_MONTH,
      BudgetStore.PERIOD_YEAR,
      BudgetStore.PERIOD_WEEK,
      BudgetStore.PERIOD_CUSTOM
    };
    String[] labels = {"每月", "每年", "每周（7天）", "自定义起止日期"};
    int checked = 0;
    for (int i = 0; i < codes.length; i++) if (codes[i].equals(draft.periodType)) checked = i;

    new MaterialAlertDialogBuilder(activity)
        .setTitle("选择预算周期")
        .setSingleChoiceItems(
            labels,
            checked,
            (d, which) -> {
              draft.periodType = codes[which];
              if (BudgetStore.PERIOD_WEEK.equals(draft.periodType)
                  || BudgetStore.PERIOD_CUSTOM.equals(draft.periodType)) {
                if (draft.startDate == null || draft.startDate.isEmpty()) {
                  LocalDate anchor = LocalDate.now();
                  draft.startDate = anchor.toString();
                  draft.endDate =
                      BudgetStore.PERIOD_WEEK.equals(draft.periodType)
                          ? anchor.plusDays(6).toString()
                          : anchor.plusDays(29).toString();
                } else if (BudgetStore.PERIOD_WEEK.equals(draft.periodType)) {
                  LocalDate s = BudgetStore.parseIsoDate(draft.startDate);
                  draft.endDate = s.plusDays(6).toString();
                }
              }
              d.dismiss();
              refreshDynamicState();
            })
        .setNegativeButton("取消", null)
        .show();
  }

  private void pickDate(boolean isStart) {
    LocalDate current;
    try {
      String text = isStart ? draft.startDate : draft.endDate;
      current = (text == null || text.isEmpty()) ? LocalDate.now() : BudgetStore.parseIsoDate(text);
    } catch (Exception e) {
      current = LocalDate.now();
    }
    DatePickerDialog dlg =
        new DatePickerDialog(
            activity,
            (view, year, month, dayOfMonth) -> {
              LocalDate picked = LocalDate.of(year, month + 1, dayOfMonth);
              if (isStart) {
                draft.startDate = picked.toString();
                if (BudgetStore.PERIOD_WEEK.equals(draft.periodType)) {
                  draft.endDate = picked.plusDays(6).toString();
                } else {
                  try {
                    if (draft.endDate == null
                        || draft.endDate.isEmpty()
                        || BudgetStore.parseIsoDate(draft.endDate).isBefore(picked)) {
                      draft.endDate = picked.toString();
                    }
                  } catch (Exception ignored) {
                    draft.endDate = picked.toString();
                  }
                }
              } else {
                draft.endDate = picked.toString();
                try {
                  if (draft.startDate == null
                      || draft.startDate.isEmpty()
                      || BudgetStore.parseIsoDate(draft.startDate).isAfter(picked)) {
                    draft.startDate = picked.toString();
                  }
                } catch (Exception ignored) {
                  draft.startDate = picked.toString();
                }
              }
              refreshDynamicState();
            },
            current.getYear(),
            current.getMonthValue() - 1,
            current.getDayOfMonth());
    dlg.show();
  }

  private void showIconPicker() {
    LinearLayout panel = ui.col();
    ui.pad(panel, 20, 12, 20, 4);

    panel.addView(ui.label("选择颜色", 13, ui.muted, true));
    ui.gap(panel, 8);
    LinearLayout colorRow = ui.row();
    final int[] selectedColor = {
      draft.iconColor != 0
          ? draft.iconColor
          : BudgetUiKit.resolveIconColor(0, draft.kind, ui)
    };
    final String[] selectedKey = {draft.iconKey == null ? "" : draft.iconKey};

    List<View> colorDots = new ArrayList<>();
    for (int color : BudgetUiKit.COLOR_OPTIONS) {
      View dot = new View(activity);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28));
      lp.rightMargin = ui.dp(8);
      dot.setBackground(
          color == selectedColor[0]
              ? BudgetUiKit.outlinedBg(color, ui.text, ui.dp(2), ui.dp(28))
              : BudgetUiKit.pillBg(color, ui.dp(28)));
      dot.setOnClickListener(
          v -> {
            selectedColor[0] = color;
            for (int j = 0; j < colorDots.size(); j++) {
              int c = BudgetUiKit.COLOR_OPTIONS[j];
              colorDots
                  .get(j)
                  .setBackground(
                      c == color
                          ? BudgetUiKit.outlinedBg(c, ui.text, ui.dp(2), ui.dp(28))
                          : BudgetUiKit.pillBg(c, ui.dp(28)));
            }
          });
      colorDots.add(dot);
      colorRow.addView(dot, lp);
    }
    panel.addView(colorRow);

    ui.gap(panel, 16);
    panel.addView(ui.label("选择图标", 13, ui.muted, true));
    ui.gap(panel, 8);

    List<ImageView> iconViews = new ArrayList<>();
    for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
      LinearLayout row = ui.row();
      for (int colIdx = 0; colIdx < 5; colIdx++) {
        int idx = rowIdx * 5 + colIdx;
        if (idx >= BudgetUiKit.ICON_OPTIONS.length) break;
        BudgetUiKit.IconOption opt = BudgetUiKit.ICON_OPTIONS[idx];
        LinearLayout cell = ui.col();
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        ui.pad(cell, 4, 6, 4, 6);
        ImageView iv =
            BudgetUiKit.makeCircleIcon(activity, ui, opt.resId, selectedColor[0], 38, 8);
        if (opt.key.equals(selectedKey[0])) {
          iv.setBackground(
              BudgetUiKit.outlinedBg(
                  BudgetUiKit.softTint(selectedColor[0], ui.dark),
                  selectedColor[0],
                  ui.dp(2),
                  ui.dp(38)));
        }
        iconViews.add(iv);
        cell.addView(iv, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)));
        TextView lbl = ui.label(opt.label, 11, ui.muted, false);
        lbl.setGravity(Gravity.CENTER);
        cell.addView(lbl);
        cell.setOnClickListener(
            v -> {
              selectedKey[0] = opt.key;
              for (int k = 0; k < iconViews.size(); k++) {
                boolean active = BudgetUiKit.ICON_OPTIONS[k].key.equals(opt.key);
                iconViews
                    .get(k)
                    .setBackground(
                        active
                            ? BudgetUiKit.outlinedBg(
                                BudgetUiKit.softTint(selectedColor[0], ui.dark),
                                selectedColor[0],
                                ui.dp(2),
                                ui.dp(38))
                            : BudgetUiKit.pillBg(
                                BudgetUiKit.softTint(selectedColor[0], ui.dark), ui.dp(38)));
              }
            });
        row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
      }
      panel.addView(row);
    }

    new MaterialAlertDialogBuilder(activity)
        .setTitle("自定义图标与配色")
        .setView(panel)
        .setNeutralButton(
            "恢复默认",
            (d, w) -> {
              draft.iconKey = "";
              draft.iconColor = 0;
              refreshDynamicState();
            })
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "确定",
            (d, w) -> {
              draft.iconKey = selectedKey[0];
              draft.iconColor = selectedColor[0];
              refreshDynamicState();
            })
        .show();
  }

  private void editCarriedAmount() {
    LinearLayout box = ui.col();
    ui.pad(box, 20, 8, 20, 0);
    TextInputLayout til =
        new TextInputLayout(
            activity, null, com.google.android.material.R.attr.textInputOutlinedStyle);
    til.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
    til.setHint("已结转额度（正数增加可用，负数抵扣超支）");
    BudgetUiKit.styleTextInput(til, ui);
    TextInputEditText et = new TextInputEditText(til.getContext());
    et.setTextColor(ui.text);
    et.setSingleLine(true);
    et.setInputType(
        InputType.TYPE_CLASS_NUMBER
            | InputType.TYPE_NUMBER_FLAG_DECIMAL
            | InputType.TYPE_NUMBER_FLAG_SIGNED);
    et.setText(draft.carriedAmount == null ? "0.00" : draft.carriedAmount);
    til.addView(et);
    box.addView(til);

    new MaterialAlertDialogBuilder(activity)
        .setTitle("调整已结转额度")
        .setView(box)
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "确定",
            (d, w) -> {
              try {
                BigDecimal val = BudgetStore.signedMoney(et.getText().toString());
                draft.carriedAmount = val.toPlainString();
                refreshCarryVisibility();
              } catch (Exception e) {
                Toast.makeText(activity, e.getMessage(), Toast.LENGTH_LONG).show();
              }
            })
        .show();
  }

  private void showCategoryPicker() {
    List<String> keys = new ArrayList<>(allCategories.keySet());
    String[] labels = new String[keys.size()];
    boolean[] checked = new boolean[keys.size()];
    List<String> current = BudgetStore.splitTokens(draft.category);
    for (int i = 0; i < keys.size(); i++) {
      labels[i] = allCategories.get(keys.get(i));
      checked[i] = current.contains(keys.get(i));
    }

    new MaterialAlertDialogBuilder(activity)
        .setTitle("关联分类（不选即为全部分类）")
        .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
        .setNeutralButton(
            "全部分类",
            (d, w) -> {
              draft.category = "";
              refreshDynamicState();
            })
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "确定",
            (d, w) -> {
              List<String> picked = new ArrayList<>();
              for (int i = 0; i < keys.size(); i++) if (checked[i]) picked.add(keys.get(i));
              draft.category = BudgetStore.joinTokens(picked);
              refreshDynamicState();
            })
        .show();
  }

  private void showAccountPicker() {
    List<String> keys = new ArrayList<>(allAccounts.keySet());
    if (keys.isEmpty()) {
      Toast.makeText(activity, "当前没有可选账户，将使用全部账户", Toast.LENGTH_SHORT).show();
      return;
    }
    String[] labels = new String[keys.size()];
    boolean[] checked = new boolean[keys.size()];
    List<String> current = BudgetStore.splitTokens(draft.account);
    for (int i = 0; i < keys.size(); i++) {
      labels[i] = allAccounts.get(keys.get(i));
      checked[i] = current.contains(keys.get(i));
    }

    new MaterialAlertDialogBuilder(activity)
        .setTitle("关联账户（不选即为全部账户）")
        .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
        .setNeutralButton(
            "全部账户",
            (d, w) -> {
              draft.account = "";
              refreshDynamicState();
            })
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "确定",
            (d, w) -> {
              List<String> picked = new ArrayList<>();
              for (int i = 0; i < keys.size(); i++) if (checked[i]) picked.add(keys.get(i));
              draft.account = BudgetStore.joinTokens(picked);
              refreshDynamicState();
            })
        .show();
  }

  private void save() {
    try {
      draft.name = nameEdit.getText() == null ? "" : nameEdit.getText().toString().trim();
      draft.amount = amountEdit.getText() == null ? "" : amountEdit.getText().toString().trim();
      if (draft.amount.isEmpty()) {
        throw new IllegalArgumentException(
            BudgetStore.KIND_EXPENSES.equals(draft.kind) ? "请输入预算额度" : "请输入目标金额");
      }
      if (editing == null) {
        String id = BudgetStore.create(activity, draft);
        Toast.makeText(activity, "已创建", Toast.LENGTH_SHORT).show();
        listener.onSaved(id);
      } else {
        BudgetStore.edit(activity, editing, draft);
        Toast.makeText(activity, "已保存", Toast.LENGTH_SHORT).show();
        listener.onSaved(editing.id);
      }
    } catch (Exception e) {
      Toast.makeText(activity, String.format(Locale.CHINA, "保存失败：%s", e.getMessage()), Toast.LENGTH_LONG).show();
    }
  }

  private void confirmDelete() {
    new MaterialAlertDialogBuilder(activity)
        .setTitle("确认删除？")
        .setMessage("确定删除「" + editing.name + "」？账单本身不会被删除。")
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "删除",
            (d, w) -> {
              try {
                BudgetStore.delete(activity, editing);
                Toast.makeText(activity, "已删除", Toast.LENGTH_SHORT).show();
                listener.onDeleted();
              } catch (Exception e) {
                Toast.makeText(activity, "删除失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
              }
            })
        .show();
  }

  private static TextView findFirstTextView(View v) {
    if (v instanceof TextView) return (TextView) v;
    if (v instanceof android.view.ViewGroup) {
      android.view.ViewGroup g = (android.view.ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        TextView found = findFirstTextView(g.getChildAt(i));
        if (found != null) return found;
      }
    }
    return null;
  }
}
