package cn.localledger.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Global multi-condition search and filter screen for bills.
 */
public final class SearchActivity extends Activity {
  private static final int PAGE_SIZE = 30;
  private static final int MAX_HISTORY = 10;
  private static final String PREF_HISTORY = "search_history";
  private static final String KEY_HISTORY = "keywords";

  private enum DatePreset {
    ALL("全部"),
    THIS_MONTH("本月"),
    LAST_MONTH("上月"),
    LAST_3_MONTHS("近3个月"),
    THIS_YEAR("今年"),
    CUSTOM("自定义");

    final String label;

    DatePreset(String label) {
      this.label = label;
    }
  }

  private enum DirectionFilter {
    ALL("全部", "all"),
    EXPENSES("支出", "expenses"),
    INCOME("收入", "income"),
    TRANSFER("转账", "transfer");

    final String label;
    final String code;

    DirectionFilter(String label, String code) {
      this.label = label;
      this.code = code;
    }
  }

  private static final class AccountOption {
    final String id;
    final String name;
    final String group;

    AccountOption(String id, String name, String group) {
      this.id = id;
      this.name = name;
      this.group = group;
    }

    String display() {
      return group == null || group.isEmpty() ? name : name + " · " + group;
    }
  }

  private SettingsUi ui;
  private final Handler mainHandler = new Handler(Looper.getMainLooper());
  private final Runnable searchDebounce = this::applySearchAndResetPage;

  private EditText searchInput;
  private TextView clearKeywordButton;
  private TextView filterToggleButton;
  private LinearLayout filterPanel;
  private LinearLayout historySection;
  private LinearLayout historyContainer;
  private LinearLayout summaryCard;
  private LinearLayout resultsContainer;
  private ScrollView resultsScroll;

  private TextView customDateRow;
  private TextView customStartChip;
  private TextView customEndChip;
  private EditText minAmountInput;
  private EditText maxAmountInput;
  private TextView accountSelectValue;
  private TextView categorySelectValue;
  private TextView duplicateFlagChip;
  private TextView refundFlagChip;
  private TextView quickAllChip;
  private TextView quickExpenseChip;
  private TextView quickIncomeChip;
  private TextView quickTransferChip;
  private TextView quickMonthChip;
  private TextView quickRefundChip;
  private TextView quickDupChip;
  private final List<TextView> datePresetViews = new ArrayList<>();
  private final List<TextView> directionViews = new ArrayList<>();

  // Filter state
  private String keyword = "";
  private DatePreset datePreset = DatePreset.ALL;
  private long customStartMillis = 0L;
  private long customEndMillis = 0L;
  private DirectionFilter directionFilter = DirectionFilter.ALL;
  private BigDecimal minAmount = null;
  private BigDecimal maxAmount = null;
  private final Set<String> selectedAccountIds = new LinkedHashSet<>();
  private final Set<String> selectedCategoryIds = new LinkedHashSet<>();
  private boolean duplicateOnly = false;
  private boolean refundOnly = false;
  private boolean filterExpanded = false;

  // Cached lookup & results
  private final Map<String, String> accountNames = new LinkedHashMap<>();
  private final List<AccountOption> allAccounts = new ArrayList<>();
  private Map<String, CategoryStore.Category> categoryLookup = new LinkedHashMap<>();
  private List<CategoryStore.Category> allCategories = new ArrayList<>();
  private final List<JSONObject> matchedBills = new ArrayList<>();
  private BigDecimal totalIncome = BigDecimal.ZERO;
  private BigDecimal totalExpense = BigDecimal.ZERO;
  private int currentOffset = 0;
  private boolean suppressTextWatcher = false;

  public static void start(Context context) {
    Intent intent = new Intent(context, SearchActivity.class);
    if (!(context instanceof Activity)) {
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    context.startActivity(intent);
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);
    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();
    setContentView(root);

    initCustomDateDefaults();
    buildUi(root);
    loadMetadata();
    renderFilterState();
    renderHistory();
    refreshResults();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (ui != null) {
      loadMetadata();
      renderFilterState();
      refreshResults();
    }
  }

  @Override
  protected void onDestroy() {
    mainHandler.removeCallbacks(searchDebounce);
    super.onDestroy();
  }

  private void initCustomDateDefaults() {
    Calendar cal = Calendar.getInstance();
    cal.set(Calendar.HOUR_OF_DAY, 23);
    cal.set(Calendar.MINUTE, 59);
    cal.set(Calendar.SECOND, 59);
    cal.set(Calendar.MILLISECOND, 999);
    customEndMillis = cal.getTimeInMillis();

    cal.set(Calendar.DAY_OF_MONTH, 1);
    cal.set(Calendar.HOUR_OF_DAY, 0);
    cal.set(Calendar.MINUTE, 0);
    cal.set(Calendar.SECOND, 0);
    cal.set(Calendar.MILLISECOND, 0);
    customStartMillis = cal.getTimeInMillis();
  }

  private void buildUi(LinearLayout root) {
    // Top search bar (56dp toolbar + surfaceContainerHigh pill search box)
    LinearLayout topBar = ui.row();
    topBar.setMinimumHeight(ui.dp(56));
    topBar.setGravity(Gravity.CENTER_VERTICAL);
    ui.pad(topBar, 4, 6, 12, 6);

    ImageButton back = new ImageButton(this);
    back.setImageResource(R.drawable.setting_ref_ic_action_back);
    back.setImageTintList(ColorStateList.valueOf(ui.text));
    back.setBackgroundColor(Color.TRANSPARENT);
    back.setScaleType(ImageView.ScaleType.CENTER);
    back.setContentDescription("返回");
    back.setOnClickListener(v -> finish());
    topBar.addView(back, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));

    LinearLayout searchBox = ui.row();
    searchBox.setGravity(Gravity.CENTER_VERTICAL);
    searchBox.setBackground(ui.shape(BudgetUiKit.surfaceHighColor(ui), 24f));
    ui.pad(searchBox, 12, 2, 10, 2);

    ImageView searchIcon = new ImageView(this);
    searchIcon.setImageResource(R.drawable.reference_ic_action_search);
    searchIcon.setImageTintList(ColorStateList.valueOf(ui.muted));
    LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18));
    iconLp.rightMargin = ui.dp(8);
    searchBox.addView(searchIcon, iconLp);

    searchInput = new EditText(this);
    searchInput.setBackground(null);
    searchInput.setHint("搜索商户、商品、备注、金额、分类、账户...");
    searchInput.setHintTextColor(ui.muted);
    searchInput.setTextColor(ui.text);
    searchInput.setTextSize(14);
    searchInput.setSingleLine(true);
    searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
    searchInput.setOnEditorActionListener((v, actionId, event) -> {
      if (actionId == EditorInfo.IME_ACTION_SEARCH) {
        mainHandler.removeCallbacks(searchDebounce);
        keyword = searchInput.getText().toString().trim();
        saveSearchHistory(keyword);
        hideKeyboard();
        applySearchAndResetPage();
        return true;
      }
      return false;
    });
    searchInput.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
      @Override public void afterTextChanged(Editable s) {
        if (suppressTextWatcher) return;
        keyword = s.toString().trim();
        clearKeywordButton.setVisibility(keyword.isEmpty() ? View.GONE : View.VISIBLE);
        mainHandler.removeCallbacks(searchDebounce);
        mainHandler.postDelayed(searchDebounce, 180);
      }
    });
    searchBox.addView(searchInput, new LinearLayout.LayoutParams(0, ui.dp(40), 1f));

    clearKeywordButton = ui.label("✕", 15, ui.muted, true);
    clearKeywordButton.setGravity(Gravity.CENTER);
    clearKeywordButton.setVisibility(View.GONE);
    ui.pad(clearKeywordButton, 8, 6, 6, 6);
    clearKeywordButton.setOnClickListener(v -> {
      suppressTextWatcher = true;
      searchInput.setText("");
      suppressTextWatcher = false;
      keyword = "";
      clearKeywordButton.setVisibility(View.GONE);
      applySearchAndResetPage();
    });
    searchBox.addView(clearKeywordButton);

    LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(0, -2, 1f);
    boxLp.rightMargin = ui.dp(8);
    topBar.addView(searchBox, boxLp);

    filterToggleButton = ui.label("筛选", 13, ui.text, true);
    filterToggleButton.setGravity(Gravity.CENTER);
    ui.pad(filterToggleButton, 12, 0, 12, 0);
    filterToggleButton.setBackground(ui.shape(BudgetUiKit.surfaceHighColor(ui), 16f));
    filterToggleButton.setOnClickListener(v -> {
      filterExpanded = !filterExpanded;
      filterPanel.setVisibility(filterExpanded ? View.VISIBLE : View.GONE);
      updateFilterToggleText();
    });
    topBar.addView(filterToggleButton, new LinearLayout.LayoutParams(-2, ui.dp(32)));

    root.addView(topBar);
    root.addView(buildQuickFilterBar());

    // Main scroll area
    resultsScroll = new ScrollView(this);
    LinearLayout scrollContent = ui.col();
    ui.pad(scrollContent, 12, 4, 12, 24);
    resultsScroll.addView(scrollContent);
    root.addView(resultsScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

    // Collapsible filter panel
    filterPanel = buildFilterPanel();
    filterPanel.setVisibility(View.GONE);
    scrollContent.addView(filterPanel);

    // Search history section
    historySection = ui.col();
    LinearLayout historyHeader = ui.row();
    ui.pad(historyHeader, 4, 6, 4, 4);
    historyHeader.addView(ui.label("最近搜索", 12, ui.muted, true), new LinearLayout.LayoutParams(0, -2, 1f));
    TextView clearHistory = ui.label("清空", 12, ui.accent, false);
    ui.pad(clearHistory, 8, 4, 4, 4);
    clearHistory.setOnClickListener(v -> {
      getSharedPreferences(PREF_HISTORY, MODE_PRIVATE).edit().remove(KEY_HISTORY).apply();
      renderHistory();
    });
    historyHeader.addView(clearHistory);
    historySection.addView(historyHeader);

    HorizontalScrollView historyScroll = new HorizontalScrollView(this);
    historyScroll.setHorizontalScrollBarEnabled(false);
    historyContainer = ui.row();
    historyScroll.addView(historyContainer);
    historySection.addView(historyScroll);
    ui.gap(historySection, 8);
    scrollContent.addView(historySection);

    // Summary card
    summaryCard = ui.col();
    summaryCard.setBackground(ui.shape(ui.surface, 16f));
    ui.pad(summaryCard, 16, 12, 16, 12);
    scrollContent.addView(summaryCard);
    ui.gap(scrollContent, 10);

    // Results list
    resultsContainer = ui.col();
    scrollContent.addView(resultsContainer);
  }

  private LinearLayout buildFilterPanel() {
    LinearLayout panel = ui.col();
    panel.setBackground(ui.shape(ui.surface, 16f));
    ui.pad(panel, 14, 12, 14, 14);
    LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(-1, -2);
    panelLp.bottomMargin = ui.dp(10);
    panel.setLayoutParams(panelLp);

    // Date range presets
    panel.addView(ui.label("日期范围", 12, ui.muted, true));
    ui.gap(panel, 6);
    HorizontalScrollView dateScroll = new HorizontalScrollView(this);
    dateScroll.setHorizontalScrollBarEnabled(false);
    LinearLayout dateRow = ui.row();
    datePresetViews.clear();
    for (DatePreset preset : DatePreset.values()) {
      TextView chip = makeChip(preset.label, v -> {
        datePreset = preset;
        renderFilterState();
        applySearchAndResetPage();
      });
      datePresetViews.add(chip);
      dateRow.addView(chip);
    }
    dateScroll.addView(dateRow);
    panel.addView(dateScroll);

    // Custom date range pickers
    customDateRow = ui.label("", 12, ui.muted, false);
    LinearLayout customRowLayout = ui.row();
    ui.pad(customRowLayout, 0, 8, 0, 0);
    customStartChip = makeChip("开始日期", v -> pickDate(true));
    TextView dash = ui.label("至", 12, ui.muted, false);
    ui.pad(dash, 4, 0, 8, 0);
    customEndChip = makeChip("结束日期", v -> pickDate(false));
    customRowLayout.addView(customStartChip);
    customRowLayout.addView(dash);
    customRowLayout.addView(customEndChip);
    customRowLayout.setVisibility(View.GONE);
    customDateRow.setTag(customRowLayout);
    panel.addView(customRowLayout);

    ui.gap(panel, 12);

    // Direction filter
    panel.addView(ui.label("收支方向", 12, ui.muted, true));
    ui.gap(panel, 6);
    LinearLayout dirRow = ui.row();
    directionViews.clear();
    for (DirectionFilter dir : DirectionFilter.values()) {
      TextView chip = makeChip(dir.label, v -> {
        directionFilter = dir;
        renderFilterState();
        applySearchAndResetPage();
      });
      directionViews.add(chip);
      dirRow.addView(chip);
    }
    panel.addView(dirRow);

    ui.gap(panel, 12);

    // Amount range
    panel.addView(ui.label("金额范围（元）", 12, ui.muted, true));
    ui.gap(panel, 6);
    LinearLayout amountRow = ui.row();
    minAmountInput = makeAmountField("最低金额");
    TextView amountDash = ui.label("—", 13, ui.muted, false);
    ui.pad(amountDash, 8, 0, 8, 0);
    maxAmountInput = makeAmountField("最高金额");
    amountRow.addView(minAmountInput, new LinearLayout.LayoutParams(0, ui.dp(38), 1f));
    amountRow.addView(amountDash);
    amountRow.addView(maxAmountInput, new LinearLayout.LayoutParams(0, ui.dp(38), 1f));
    panel.addView(amountRow);

    TextWatcher amountWatcher = new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
      @Override public void afterTextChanged(Editable s) {
        if (suppressTextWatcher) return;
        minAmount = parseAmountOrNull(minAmountInput.getText().toString());
        maxAmount = parseAmountOrNull(maxAmountInput.getText().toString());
        updateFilterToggleText();
        mainHandler.removeCallbacks(searchDebounce);
        mainHandler.postDelayed(searchDebounce, 220);
      }
    };
    minAmountInput.addTextChangedListener(amountWatcher);
    maxAmountInput.addTextChangedListener(amountWatcher);

    ui.gap(panel, 12);

    // Account filter row
    LinearLayout accountRow = ui.row();
    ui.pad(accountRow, 0, 6, 0, 6);
    accountRow.addView(ui.label("账户筛选", 13, ui.text, false), new LinearLayout.LayoutParams(0, -2, 1f));
    accountSelectValue = ui.label("全部 ›", 13, ui.accent, true);
    accountRow.addView(accountSelectValue);
    accountRow.setOnClickListener(v -> showAccountPicker());
    panel.addView(accountRow);

    // Category filter row
    LinearLayout categoryRow = ui.row();
    ui.pad(categoryRow, 0, 6, 0, 6);
    categoryRow.addView(ui.label("分类筛选", 13, ui.text, false), new LinearLayout.LayoutParams(0, -2, 1f));
    categorySelectValue = ui.label("全部 ›", 13, ui.accent, true);
    categoryRow.addView(categorySelectValue);
    categoryRow.setOnClickListener(v -> showCategoryPicker());
    panel.addView(categoryRow);

    ui.gap(panel, 8);

    // Flags
    panel.addView(ui.label("特殊标记", 12, ui.muted, true));
    ui.gap(panel, 6);
    LinearLayout flagsRow = ui.row();
    duplicateFlagChip = makeChip("仅疑似重复", v -> {
      duplicateOnly = !duplicateOnly;
      renderFilterState();
      applySearchAndResetPage();
    });
    refundFlagChip = makeChip("仅退款记录", v -> {
      refundOnly = !refundOnly;
      renderFilterState();
      applySearchAndResetPage();
    });
    flagsRow.addView(duplicateFlagChip);
    flagsRow.addView(refundFlagChip);
    panel.addView(flagsRow);

    ui.gap(panel, 12);

    // Bottom filter actions
    LinearLayout actionRow = ui.row();
    actionRow.setGravity(Gravity.END);
    TextView resetBtn = ui.label("重置筛选", 13, ui.muted, true);
    ui.pad(resetBtn, 12, 8, 12, 8);
    resetBtn.setOnClickListener(v -> resetFilters());
    TextView collapseBtn = ui.label("收起", 13, ui.accent, true);
    ui.pad(collapseBtn, 14, 8, 6, 8);
    collapseBtn.setOnClickListener(v -> {
      filterExpanded = false;
      filterPanel.setVisibility(View.GONE);
      updateFilterToggleText();
    });
    actionRow.addView(resetBtn);
    actionRow.addView(collapseBtn);
    panel.addView(actionRow);

    return panel;
  }

  private View buildQuickFilterBar() {
    HorizontalScrollView scroll = new HorizontalScrollView(this);
    scroll.setHorizontalScrollBarEnabled(false);
    LinearLayout row = ui.row();
    ui.pad(row, 12, 2, 12, 8);

    quickAllChip = makeChip("全部", v -> {
      directionFilter = DirectionFilter.ALL;
      datePreset = DatePreset.ALL;
      refundOnly = false;
      duplicateOnly = false;
      renderFilterState();
      applySearchAndResetPage();
    });
    quickExpenseChip = makeChip("支出", v -> {
      directionFilter = directionFilter == DirectionFilter.EXPENSES ? DirectionFilter.ALL : DirectionFilter.EXPENSES;
      renderFilterState();
      applySearchAndResetPage();
    });
    quickIncomeChip = makeChip("收入", v -> {
      directionFilter = directionFilter == DirectionFilter.INCOME ? DirectionFilter.ALL : DirectionFilter.INCOME;
      renderFilterState();
      applySearchAndResetPage();
    });
    quickTransferChip = makeChip("转账", v -> {
      directionFilter = directionFilter == DirectionFilter.TRANSFER ? DirectionFilter.ALL : DirectionFilter.TRANSFER;
      renderFilterState();
      applySearchAndResetPage();
    });
    quickMonthChip = makeChip("本月", v -> {
      datePreset = datePreset == DatePreset.THIS_MONTH ? DatePreset.ALL : DatePreset.THIS_MONTH;
      renderFilterState();
      applySearchAndResetPage();
    });
    quickRefundChip = makeChip("仅退款", v -> {
      refundOnly = !refundOnly;
      renderFilterState();
      applySearchAndResetPage();
    });
    quickDupChip = makeChip("仅重复", v -> {
      duplicateOnly = !duplicateOnly;
      renderFilterState();
      applySearchAndResetPage();
    });

    row.addView(quickAllChip);
    row.addView(quickExpenseChip);
    row.addView(quickIncomeChip);
    row.addView(quickTransferChip);
    row.addView(quickMonthChip);
    row.addView(quickRefundChip);
    row.addView(quickDupChip);
    scroll.addView(row);
    return scroll;
  }

  private EditText makeAmountField(String hint) {
    EditText edt = new EditText(this);
    edt.setHint(hint);
    BudgetUiKit.styleEditText(edt, ui);
    edt.setTextSize(13);
    edt.setSingleLine(true);
    edt.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    edt.setBackground(ui.shape(BudgetUiKit.surfaceHighColor(ui), 10f));
    ui.pad(edt, 10, 6, 10, 6);
    return edt;
  }

  private TextView makeChip(String text, View.OnClickListener listener) {
    TextView chip = ui.label(text, 13, ui.text, false);
    chip.setGravity(Gravity.CENTER);
    ui.pad(chip, 14, 0, 14, 0);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, ui.dp(32));
    lp.rightMargin = ui.dp(8);
    chip.setLayoutParams(lp);
    chip.setOnClickListener(listener);
    return chip;
  }

  private void styleChip(TextView chip, boolean selected) {
    GradientDrawable bg = ui.shape(selected ? ui.accentSoft : ui.surface, 8f);
    if (!selected) {
      bg.setStroke(ui.dp(1), BudgetUiKit.outlineVariantColor(ui));
    }
    chip.setBackground(bg);
    chip.setTextColor(selected ? ui.accent : ui.text);
    chip.setTypeface(null, selected ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
  }

  private void loadMetadata() {
    accountNames.clear();
    allAccounts.clear();
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      categoryLookup = CategoryStore.byId(db);
      allCategories = CategoryStore.list(db, "all");
      try (Cursor c = db.rawQuery(
          "SELECT id, name, account_group FROM asset_accounts ORDER BY sort_order, rowid", null)) {
        while (c.moveToNext()) {
          String id = c.getString(0);
          String name = c.getString(1);
          String group = c.getString(2);
          accountNames.put(id, name);
          allAccounts.add(new AccountOption(id, name, group));
        }
      }
    } catch (Exception ignored) {
    }
  }

  private void renderFilterState() {
    DatePreset[] presets = DatePreset.values();
    for (int i = 0; i < datePresetViews.size(); i++) {
      styleChip(datePresetViews.get(i), presets[i] == datePreset);
    }
    View customRowLayout = (View) customDateRow.getTag();
    if (customRowLayout != null) {
      customRowLayout.setVisibility(datePreset == DatePreset.CUSTOM ? View.VISIBLE : View.GONE);
    }
    SimpleDateFormat dayFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
    customStartChip.setText(dayFmt.format(new Date(customStartMillis)));
    customEndChip.setText(dayFmt.format(new Date(customEndMillis)));
    styleChip(customStartChip, true);
    styleChip(customEndChip, true);

    DirectionFilter[] dirs = DirectionFilter.values();
    for (int i = 0; i < directionViews.size(); i++) {
      styleChip(directionViews.get(i), dirs[i] == directionFilter);
    }

    if (selectedAccountIds.isEmpty()) {
      accountSelectValue.setText("全部 ›");
    } else if (selectedAccountIds.size() == 1) {
      String id = selectedAccountIds.iterator().next();
      String name = accountNames.get(id);
      accountSelectValue.setText((name != null ? name : "1 个账户") + " ›");
    } else {
      accountSelectValue.setText("已选 " + selectedAccountIds.size() + " 个 ›");
    }

    if (selectedCategoryIds.isEmpty()) {
      categorySelectValue.setText("全部 ›");
    } else if (selectedCategoryIds.size() == 1) {
      String id = selectedCategoryIds.iterator().next();
      categorySelectValue.setText(CategoryStore.displayName(categoryLookup, id) + " ›");
    } else {
      categorySelectValue.setText("已选 " + selectedCategoryIds.size() + " 个 ›");
    }

    styleChip(duplicateFlagChip, duplicateOnly);
    styleChip(refundFlagChip, refundOnly);
    if (quickAllChip != null) {
      boolean allDefault = directionFilter == DirectionFilter.ALL
          && datePreset == DatePreset.ALL && !refundOnly && !duplicateOnly;
      styleChip(quickAllChip, allDefault);
      styleChip(quickExpenseChip, directionFilter == DirectionFilter.EXPENSES);
      styleChip(quickIncomeChip, directionFilter == DirectionFilter.INCOME);
      styleChip(quickTransferChip, directionFilter == DirectionFilter.TRANSFER);
      styleChip(quickMonthChip, datePreset == DatePreset.THIS_MONTH);
      styleChip(quickRefundChip, refundOnly);
      styleChip(quickDupChip, duplicateOnly);
    }
    updateFilterToggleText();
  }

  private int activeFilterCount() {
    int count = 0;
    if (datePreset != DatePreset.ALL) count++;
    if (directionFilter != DirectionFilter.ALL) count++;
    if (minAmount != null || maxAmount != null) count++;
    if (!selectedAccountIds.isEmpty()) count++;
    if (!selectedCategoryIds.isEmpty()) count++;
    if (duplicateOnly) count++;
    if (refundOnly) count++;
    return count;
  }

  private void updateFilterToggleText() {
    int count = activeFilterCount();
    filterToggleButton.setText(count > 0 ? "筛选(" + count + ")" : "筛选");
    boolean active = filterExpanded || count > 0;
    filterToggleButton.setBackground(ui.shape(active ? ui.accentSoft : BudgetUiKit.surfaceHighColor(ui), 16f));
    filterToggleButton.setTextColor(active ? ui.accent : ui.text);
  }

  private void pickDate(boolean isStart) {
    Calendar cal = Calendar.getInstance();
    cal.setTimeInMillis(isStart ? customStartMillis : customEndMillis);
    new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
      Calendar chosen = Calendar.getInstance();
      chosen.set(year, month, dayOfMonth,
          isStart ? 0 : 23,
          isStart ? 0 : 59,
          isStart ? 0 : 59);
      chosen.set(Calendar.MILLISECOND, isStart ? 0 : 999);
      if (isStart) {
        customStartMillis = chosen.getTimeInMillis();
        if (customStartMillis > customEndMillis) {
          Calendar end = (Calendar) chosen.clone();
          end.set(Calendar.HOUR_OF_DAY, 23);
          end.set(Calendar.MINUTE, 59);
          end.set(Calendar.SECOND, 59);
          end.set(Calendar.MILLISECOND, 999);
          customEndMillis = end.getTimeInMillis();
        }
      } else {
        customEndMillis = chosen.getTimeInMillis();
        if (customEndMillis < customStartMillis) {
          Calendar start = (Calendar) chosen.clone();
          start.set(Calendar.HOUR_OF_DAY, 0);
          start.set(Calendar.MINUTE, 0);
          start.set(Calendar.SECOND, 0);
          start.set(Calendar.MILLISECOND, 0);
          customStartMillis = start.getTimeInMillis();
        }
      }
      renderFilterState();
      applySearchAndResetPage();
    }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show();
  }

  private void showAccountPicker() {
    if (allAccounts.isEmpty()) {
      ui.notice("暂无可选账户，请先在资产页面添加账户。");
      return;
    }
    String[] labels = new String[allAccounts.size()];
    boolean[] checked = new boolean[allAccounts.size()];
    for (int i = 0; i < allAccounts.size(); i++) {
      AccountOption opt = allAccounts.get(i);
      labels[i] = opt.display();
      checked[i] = selectedAccountIds.contains(opt.id);
    }
    new MaterialAlertDialogBuilder(this)
        .setTitle("选择账户（可多选）")
        .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) -> checked[which] = isChecked)
        .setNeutralButton("清空", (d, w) -> {
          selectedAccountIds.clear();
          renderFilterState();
          applySearchAndResetPage();
        })
        .setNegativeButton("取消", null)
        .setPositiveButton("确定", (d, w) -> {
          selectedAccountIds.clear();
          for (int i = 0; i < allAccounts.size(); i++) {
            if (checked[i]) selectedAccountIds.add(allAccounts.get(i).id);
          }
          renderFilterState();
          applySearchAndResetPage();
        })
        .show();
  }

  private void showCategoryPicker() {
    List<CategoryStore.Category> options = new ArrayList<>();
    for (CategoryStore.Category c : allCategories) {
      if (directionFilter == DirectionFilter.ALL || directionFilter == DirectionFilter.TRANSFER
          || c.matchesDirection(directionFilter.code)) {
        options.add(c);
      }
    }
    if (options.isEmpty()) {
      options.addAll(allCategories);
    }
    String[] labels = new String[options.size()];
    boolean[] checked = new boolean[options.size()];
    for (int i = 0; i < options.size(); i++) {
      CategoryStore.Category c = options.get(i);
      labels[i] = c.name;
      checked[i] = selectedCategoryIds.contains(c.id);
    }
    new MaterialAlertDialogBuilder(this)
        .setTitle("选择分类（可多选）")
        .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) -> checked[which] = isChecked)
        .setNeutralButton("清空", (d, w) -> {
          selectedCategoryIds.clear();
          renderFilterState();
          applySearchAndResetPage();
        })
        .setNegativeButton("取消", null)
        .setPositiveButton("确定", (d, w) -> {
          selectedCategoryIds.clear();
          for (int i = 0; i < options.size(); i++) {
            if (checked[i]) selectedCategoryIds.add(options.get(i).id);
          }
          renderFilterState();
          applySearchAndResetPage();
        })
        .show();
  }

  private void resetFilters() {
    datePreset = DatePreset.ALL;
    directionFilter = DirectionFilter.ALL;
    minAmount = null;
    maxAmount = null;
    suppressTextWatcher = true;
    minAmountInput.setText("");
    maxAmountInput.setText("");
    suppressTextWatcher = false;
    selectedAccountIds.clear();
    selectedCategoryIds.clear();
    duplicateOnly = false;
    refundOnly = false;
    renderFilterState();
    applySearchAndResetPage();
  }

  private void applySearchAndResetPage() {
    currentOffset = 0;
    refreshResults();
  }

  private long[] resolveDateBounds() {
    if (datePreset == DatePreset.ALL) return null;
    if (datePreset == DatePreset.CUSTOM) {
      return new long[]{customStartMillis, customEndMillis + 1L};
    }
    Calendar start = Calendar.getInstance();
    start.set(Calendar.HOUR_OF_DAY, 0);
    start.set(Calendar.MINUTE, 0);
    start.set(Calendar.SECOND, 0);
    start.set(Calendar.MILLISECOND, 0);
    Calendar end = (Calendar) start.clone();

    switch (datePreset) {
      case THIS_MONTH:
        start.set(Calendar.DAY_OF_MONTH, 1);
        end.set(Calendar.DAY_OF_MONTH, 1);
        end.add(Calendar.MONTH, 1);
        break;
      case LAST_MONTH:
        start.set(Calendar.DAY_OF_MONTH, 1);
        start.add(Calendar.MONTH, -1);
        end.set(Calendar.DAY_OF_MONTH, 1);
        break;
      case LAST_3_MONTHS:
        start.set(Calendar.DAY_OF_MONTH, 1);
        start.add(Calendar.MONTH, -2);
        end.set(Calendar.DAY_OF_MONTH, 1);
        end.add(Calendar.MONTH, 1);
        break;
      case THIS_YEAR:
        start.set(Calendar.MONTH, Calendar.JANUARY);
        start.set(Calendar.DAY_OF_MONTH, 1);
        end.set(Calendar.MONTH, Calendar.JANUARY);
        end.set(Calendar.DAY_OF_MONTH, 1);
        end.add(Calendar.YEAR, 1);
        break;
      default:
        return null;
    }
    return new long[]{start.getTimeInMillis(), end.getTimeInMillis()};
  }

  private void refreshResults() {
    matchedBills.clear();
    totalIncome = BigDecimal.ZERO;
    totalExpense = BigDecimal.ZERO;

    long[] bounds = resolveDateBounds();
    String needle = keyword.toLowerCase(Locale.ROOT);

    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      String sql = bounds == null
          ? "SELECT raw FROM bills ORDER BY transaction_time DESC, id"
          : "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time DESC, id";
      String[] args = bounds == null
          ? null
          : new String[]{Long.toString(bounds[0]), Long.toString(bounds[1])};

      try (Cursor c = db.rawQuery(sql, args)) {
        while (c.moveToNext()) {
          try {
            JSONObject bill = new JSONObject(c.getString(0));
            if (!matchesFilters(bill, needle)) continue;
            matchedBills.add(bill);
            totalIncome = totalIncome.add(BillAccounting.income(bill));
            totalExpense = totalExpense.add(BillAccounting.expense(bill));
          } catch (Exception ignored) {
          }
        }
      }
    } catch (Exception ignored) {
    }

    if (currentOffset >= matchedBills.size() && currentOffset > 0) {
      currentOffset = Math.max(0, ((matchedBills.size() - 1) / PAGE_SIZE) * PAGE_SIZE);
    }

    renderSummary();
    renderResultsList();
  }

  private boolean matchesFilters(JSONObject bill, String needle) {
    // Direction
    if (directionFilter != DirectionFilter.ALL) {
      String dir;
      try {
        dir = BillAccounting.direction(bill);
      } catch (Exception e) {
        dir = bill.optString("transactionType");
      }
      if (!directionFilter.code.equals(dir)) return false;
    }

    // Flags
    if (duplicateOnly && !bill.optBoolean("isDuplicate")) return false;
    if (refundOnly && !BillAccounting.refund(bill)) return false;

    // Amount range
    if (minAmount != null || maxAmount != null) {
      BigDecimal rawAmt = parseAmountOrNull(bill.optString("amount"));
      if (rawAmt == null) return false;
      if (minAmount != null && rawAmt.compareTo(minAmount) < 0) return false;
      if (maxAmount != null && rawAmt.compareTo(maxAmount) > 0) return false;
    }

    // Account filter (single or multi-select)
    if (!selectedAccountIds.isEmpty()) {
      String accId = bill.optString("accountId", "").trim();
      String fromId = bill.optString("fromAccountId", "").trim();
      String toId = bill.optString("toAccountId", "").trim();
      if (!selectedAccountIds.contains(accId)
          && !selectedAccountIds.contains(fromId)
          && !selectedAccountIds.contains(toId)) {
        return false;
      }
    }

    // Category filter (multi-select)
    if (!selectedCategoryIds.isEmpty()) {
      String catCode = bill.optString("category", "").trim();
      if (!selectedCategoryIds.contains(catCode)) {
        String catName = CategoryStore.displayName(categoryLookup, catCode);
        boolean matchedByName = false;
        for (String selectedId : selectedCategoryIds) {
          if (catName.equals(CategoryStore.displayName(categoryLookup, selectedId))) {
            matchedByName = true;
            break;
          }
        }
        if (!matchedByName) return false;
      }
    }

    // Keyword match
    if (!needle.isEmpty()) {
      if (containsIgnoreCase(bill.optString("merchant_name"), needle)) return true;
      if (containsIgnoreCase(bill.optString("product_name"), needle)) return true;
      if (containsIgnoreCase(bill.optString("remarks"), needle)) return true;
      if (containsIgnoreCase(bill.optString("location"), needle)) return true;
      if (containsIgnoreCase(bill.optString("orderNumber"), needle)) return true;
      if (containsIgnoreCase(bill.optString("order_number"), needle)) return true;
      if (containsIgnoreCase(bill.optString("amount"), needle)) return true;
      if (containsIgnoreCase(bill.optString("paymentSource"), needle)) return true;
      if (containsIgnoreCase(bill.optString("paymentMethod"), needle)) return true;

      String catCode = bill.optString("category", "");
      if (containsIgnoreCase(catCode, needle)) return true;
      if (containsIgnoreCase(CategoryStore.displayName(categoryLookup, catCode), needle)) return true;

      String accId = bill.optString("accountId", "");
      if (!accId.isEmpty() && containsIgnoreCase(accountNames.get(accId), needle)) return true;
      String fromId = bill.optString("fromAccountId", "");
      if (!fromId.isEmpty() && containsIgnoreCase(accountNames.get(fromId), needle)) return true;
      String toId = bill.optString("toAccountId", "");
      if (!toId.isEmpty() && containsIgnoreCase(accountNames.get(toId), needle)) return true;

      return false;
    }

    return true;
  }

  private static boolean containsIgnoreCase(String value, String needle) {
    return value != null && !value.isEmpty() && value.toLowerCase(Locale.ROOT).contains(needle);
  }

  private static BigDecimal parseAmountOrNull(String text) {
    if (text == null) return null;
    String trimmed = text.trim();
    if (trimmed.isEmpty()) return null;
    try {
      return MoneyValues.parse(trimmed, false);
    } catch (Exception ignored) {
      return null;
    }
  }

  private void renderSummary() {
    summaryCard.removeAllViews();

    int incColor = BudgetUiKit.okColor(ui);
    int expColor = BudgetUiKit.errorColor(ui);

    LinearLayout top = ui.row();
    top.addView(ui.label("共匹配 " + matchedBills.size() + " 笔账单", 14, ui.text, true),
        new LinearLayout.LayoutParams(0, -2, 1f));
    BigDecimal net = totalIncome.subtract(totalExpense);
    String netSign = net.signum() > 0 ? "+" : (net.signum() < 0 ? "−" : "");
    int netColor = net.signum() > 0 ? incColor : (net.signum() < 0 ? expColor : ui.accent);
    top.addView(ui.label("净收支 " + netSign + "¥" + formatMoney(net.abs()), 13, netColor, true));
    summaryCard.addView(top);

    ui.gap(summaryCard, 8);

    LinearLayout totals = ui.row();
    totals.addView(ui.label("收入 +¥" + formatMoney(totalIncome), 13, incColor, false),
        new LinearLayout.LayoutParams(0, -2, 1f));
    totals.addView(ui.label("支出 −¥" + formatMoney(totalExpense), 13, expColor, false));
    summaryCard.addView(totals);
  }

  private void renderResultsList() {
    resultsContainer.removeAllViews();

    if (matchedBills.isEmpty()) {
      LinearLayout emptyBox = ui.col();
      emptyBox.setGravity(Gravity.CENTER_HORIZONTAL);
      ui.pad(emptyBox, 16, 48, 16, 36);
      LottieAnimationView lottie = new LottieAnimationView(this);
      lottie.setAnimation("reference_puzzle.json");
      lottie.setRepeatCount(LottieDrawable.INFINITE);
      lottie.playAnimation();
      emptyBox.addView(lottie, new LinearLayout.LayoutParams(ui.dp(140), ui.dp(140)));
      ui.gap(emptyBox, 12);
      emptyBox.addView(ui.label("没有找到符合条件的账单", 15, ui.text, true));
      ui.gap(emptyBox, 6);
      emptyBox.addView(ui.label("试试调整关键词或放宽筛选条件", 13, BudgetUiKit.outlineColor(ui), false));
      resultsContainer.addView(emptyBox);
      return;
    }

    int total = matchedBills.size();
    int endIndex = Math.min(total, currentOffset + PAGE_SIZE);
    SimpleDateFormat timeFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);

    for (int i = currentOffset; i < endIndex; i++) {
      JSONObject bill = matchedBills.get(i);
      int mode;
      if (endIndex - currentOffset == 1) mode = 3;
      else if (i == currentOffset) mode = 0;
      else if (i == endIndex - 1) mode = 2;
      else mode = 1;

      resultsContainer.addView(buildBillRow(bill, timeFmt, mode));
      if (i < endIndex - 1) {
        ui.gap(resultsContainer, 2);
      }
    }

    if (total > PAGE_SIZE) {
      ui.gap(resultsContainer, 12);
      int totalPages = (total + PAGE_SIZE - 1) / PAGE_SIZE;
      int currentPage = (currentOffset / PAGE_SIZE) + 1;

      LinearLayout paging = ui.row();
      paging.setGravity(Gravity.CENTER);

      TextView prev = makeChip("上一页", v -> {
        currentOffset = Math.max(0, currentOffset - PAGE_SIZE);
        renderResultsList();
        resultsScroll.scrollTo(0, 0);
      });
      prev.setEnabled(currentOffset > 0);
      prev.setAlpha(currentOffset > 0 ? 1f : 0.4f);
      styleChip(prev, currentOffset > 0);

      TextView pageInfo = ui.label("第 " + currentPage + " / " + totalPages + " 页", 12, ui.muted, false);
      ui.pad(pageInfo, 8, 0, 14, 0);

      TextView next = makeChip("下一页", v -> {
        currentOffset += PAGE_SIZE;
        renderResultsList();
        resultsScroll.scrollTo(0, 0);
      });
      boolean hasNext = endIndex < total;
      next.setEnabled(hasNext);
      next.setAlpha(hasNext ? 1f : 0.4f);
      styleChip(next, hasNext);

      paging.addView(prev);
      paging.addView(pageInfo);
      paging.addView(next);
      resultsContainer.addView(paging);
    }
  }

  private View buildBillRow(JSONObject bill, SimpleDateFormat timeFmt, int mode) {
    LinearLayout row = ui.row();
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setBackground(ui.segmentedShape(ui.surface, mode));
    ui.pad(row, 14, 12, 14, 12);

    String txType = bill.optString("transactionType");
    String catCode = bill.optString("category");
    String catName = CategoryStore.displayName(categoryLookup, catCode);
    String title = bill.optString("merchant_name").trim();
    if (title.isEmpty()) title = bill.optString("product_name").trim();
    if (title.isEmpty()) title = catName;
    if (BillAccounting.refund(bill)) title = "退款 · " + title;

    int iconRes = "transfer".equals(txType)
        ? R.drawable.category_ref_ic_type_transfer
        : CategoryStore.iconResource(categoryLookup, catCode, "income".equals(txType));
    int iconSeed = Math.abs((catName + txType).hashCode());
    View iconCircle = BudgetUiKit.makeCircleIcon(this, iconRes, BudgetUiKit.resolveIconColor(iconSeed), ui);
    LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(ui.dp(30), ui.dp(30));
    iconLp.rightMargin = ui.dp(12);
    row.addView(iconCircle, iconLp);

    String timeStr = timeFmt.format(new Date(bill.optLong("transactionTime")));
    String accountLabel = resolveAccountLabel(bill);
    StringBuilder sub = new StringBuilder(timeStr).append(" · ").append(catName);
    if (!accountLabel.isEmpty()) sub.append(" · ").append(accountLabel);
    if (bill.optBoolean("isDuplicate")) sub.append(" · 疑似重复");

    String remarks = bill.optString("remarks").trim();
    if (!remarks.isEmpty()) sub.append("\n").append(remarks);

    LinearLayout left = ui.col();
    TextView titleTv = ui.label(title, 15, ui.text, true);
    titleTv.setSingleLine(true);
    titleTv.setEllipsize(TextUtils.TruncateAt.END);
    left.addView(titleTv);
    TextView subView = ui.label(sub.toString(), 12, ui.muted, false);
    ui.pad(subView, 0, 3, 0, 0);
    left.addView(subView);
    row.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));

    String prefix = "transfer".equals(txType) ? "↔" : ("income".equals(txType) ? "+" : "−");
    int amtColor = "income".equals(txType)
        ? BudgetUiKit.okColor(ui)
        : ("transfer".equals(txType) ? ui.muted : BudgetUiKit.errorColor(ui));
    TextView amtView = ui.label(prefix + "¥" + bill.optString("amount"), 15, amtColor, true);
    ui.pad(amtView, 10, 0, 0, 0);
    row.addView(amtView);

    row.setOnClickListener(v -> onBillClicked(bill));
    return row;
  }

  private String resolveAccountLabel(JSONObject bill) {
    String txType = bill.optString("transactionType");
    if ("transfer".equals(txType)) {
      String from = accountNames.get(bill.optString("fromAccountId"));
      String to = accountNames.get(bill.optString("toAccountId"));
      if (from != null && to != null) return from + " → " + to;
    } else {
      String acc = accountNames.get(bill.optString("accountId"));
      if (acc != null && !acc.isEmpty()) return acc;
    }
    return bill.optString("paymentSource", "").trim();
  }

  private void onBillClicked(JSONObject bill) {
    BillDetailSheet.show(this, bill, () -> confirmBillDeletion(bill), this::refreshResults);
  }

  private void confirmBillDeletion(JSONObject bill) {
    String id = bill.optString("billId");
    String dateStr = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        .format(new Date(bill.optLong("transactionTime")));
    new MaterialAlertDialogBuilder(this)
        .setTitle("删除这笔账单？")
        .setMessage(dateStr + " · ¥" + bill.optString("amount")
            + "\n删除后可在设置中的账单回收站恢复。" + AccountPosting.removalMessage(bill))
        .setNegativeButton("取消", null)
        .setPositiveButton("删除", (dialog, button) -> {
          try {
            boolean deleted = BillRecycleBin.moveToTrash(this, id, bill);
            refreshResults();
            if (deleted) {
              Toast.makeText(this, "账单已删除", Toast.LENGTH_SHORT).show();
            } else {
              ui.notice("账单不存在，或有关联退款及账单；请先处理退款或解除关联。");
            }
          } catch (android.database.SQLException ex) {
            ui.notice("删除失败，请重试。");
          }
        })
        .show();
  }

  private void saveSearchHistory(String query) {
    if (query == null || query.isEmpty()) return;
    SharedPreferences prefs = getSharedPreferences(PREF_HISTORY, MODE_PRIVATE);
    List<String> list = loadHistoryList(prefs);
    list.remove(query);
    list.add(0, query);
    while (list.size() > MAX_HISTORY) {
      list.remove(list.size() - 1);
    }
    JSONArray arr = new JSONArray();
    for (String s : list) arr.put(s);
    prefs.edit().putString(KEY_HISTORY, arr.toString()).apply();
    renderHistory();
  }

  private List<String> loadHistoryList(SharedPreferences prefs) {
    List<String> list = new ArrayList<>();
    String raw = prefs.getString(KEY_HISTORY, "");
    if (raw == null || raw.isEmpty()) return list;
    try {
      JSONArray arr = new JSONArray(raw);
      for (int i = 0; i < arr.length(); i++) {
        String item = arr.optString(i, "").trim();
        if (!item.isEmpty()) list.add(item);
      }
    } catch (Exception ignored) {
    }
    return list;
  }

  private void renderHistory() {
    List<String> list = loadHistoryList(getSharedPreferences(PREF_HISTORY, MODE_PRIVATE));
    historyContainer.removeAllViews();
    if (list.isEmpty()) {
      historySection.setVisibility(View.GONE);
      return;
    }
    historySection.setVisibility(View.VISIBLE);
    for (String item : list) {
      TextView chip = makeChip(item, v -> {
        suppressTextWatcher = true;
        searchInput.setText(item);
        searchInput.setSelection(item.length());
        suppressTextWatcher = false;
        keyword = item;
        clearKeywordButton.setVisibility(View.VISIBLE);
        applySearchAndResetPage();
      });
      styleChip(chip, false);
      historyContainer.addView(chip);
    }
  }

  private void hideKeyboard() {
    InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
    if (imm != null && searchInput != null) {
      imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
    }
  }

  private static String formatMoney(BigDecimal value) {
    return String.format(Locale.CHINA, "%,.2f", value);
  }
}
