package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.radiobutton.MaterialRadioButton;
import java.math.BigDecimal;
import java.math.RoundingMode;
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

/**
 * Full-screen batch bill editor with explicit selection indicators on every bill and category row.
 */
public final class BatchBillsActivity extends Activity {
  private static final int STEP_SELECT_BILLS = 0;
  private static final int STEP_PICK_CATEGORY = 1;

  private static final String DIR_ALL = "all";
  private static final String DIR_EXPENSES = "expenses";
  private static final String DIR_INCOME = "income";

  private SettingsUi ui;
  private LinearLayout root;
  private LinearLayout toolbar;
  private TextView clearSelectionBtn;

  // Step 0: Bill selection views
  private LinearLayout billsStepView;
  private EditText billSearchInput;
  private TextView billClearSearchBtn;
  private TextView chipDirAll;
  private TextView chipDirExpenses;
  private TextView chipDirIncome;
  private TextView chipThisMonth;
  private TextView chipOtherCat;
  private TextView chipCurrentBook;
  private TextView summaryCountLabel;
  private TextView summarySelectedLabel;
  private RecyclerView billRecycler;
  private LinearLayout billEmptyView;
  private TextView billEmptyTitle;
  private TextView billEmptySub;
  private BillAdapter billAdapter;
  private LinearLayout billBottomBar;
  private MaterialCheckBox selectAllCheck;
  private TextView bottomSelectedCount;
  private TextView bottomSelectedTotal;
  private MaterialButton deleteSelectedBtn;
  private MaterialButton nextStepBtn;

  // Step 1: Category picker views
  private LinearLayout categoryStepView;
  private TextView categoryStepSummaryTitle;
  private TextView categoryStepSummarySub;
  private LinearLayout categoryDirTabRow;
  private TextView catTabExpenses;
  private TextView catTabIncome;
  private TextView catTabAll;
  private EditText categorySearchInput;
  private TextView categoryClearSearchBtn;
  private LinearLayout categoryListContainer;
  private MaterialButton prevStepBtn;
  private MaterialButton applyCategoryBtn;

  // State
  private int currentStep = STEP_SELECT_BILLS;
  private String directionFilter = DIR_ALL;
  private boolean monthOnly = false;
  private boolean otherCategoryOnly = false;
  private boolean currentBookOnly = false;
  private String billQuery = "";
  private String categoryDirectionFilter = DIR_ALL;
  private String categoryQuery = "";
  private String chosenCategoryId = null;
  private boolean updatingSelectAll = false;
  private boolean suppressSearchWatchers = false;
  private boolean hasMultipleBooks = false;
  private String activeBookId = BookStore.DEFAULT_BOOK_ID;
  private boolean pausedSinceCreate = false;

  private final Set<String> selectedIds = new LinkedHashSet<>();
  private final List<BatchBills.EditableBill> allBills = new ArrayList<>();
  private final List<BatchBills.EditableBill> filteredBills = new ArrayList<>();
  private final Map<String, String> accountNames = new LinkedHashMap<>();
  private Map<String, CategoryStore.Category> categoryLookup = new LinkedHashMap<>();
  private List<CategoryStore.Category> allCategories = new ArrayList<>();
  private final Map<String, String> categoryParents = new LinkedHashMap<>();

  private OnBackInvokedCallback backCallback;

  public static void start(Context context) {
    Intent intent = new Intent(context, BatchBillsActivity.class);
    if (!(context instanceof Activity)) {
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    context.startActivity(intent);
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);

    if (savedInstanceState != null) {
      currentStep = savedInstanceState.getInt("currentStep", STEP_SELECT_BILLS);
      directionFilter = savedInstanceState.getString("directionFilter", DIR_ALL);
      monthOnly = savedInstanceState.getBoolean("monthOnly", false);
      otherCategoryOnly = savedInstanceState.getBoolean("otherCategoryOnly", false);
      currentBookOnly = savedInstanceState.getBoolean("currentBookOnly", false);
      billQuery = savedInstanceState.getString("billQuery", "");
      categoryDirectionFilter = savedInstanceState.getString("categoryDirectionFilter", DIR_ALL);
      categoryQuery = savedInstanceState.getString("categoryQuery", "");
      chosenCategoryId = savedInstanceState.getString("chosenCategoryId");
      ArrayList<String> restoredIds = savedInstanceState.getStringArrayList("selectedIds");
      if (restoredIds != null) selectedIds.addAll(restoredIds);
    }

    ui = SettingsUi.create(this);
    root = ui.applyWindow();
    setContentView(root);

    buildShell();
    loadData();
    syncInputsFromState();
    applyBillFilters();
    renderStepVisibility();
  }

  @Override
  protected void onSaveInstanceState(Bundle outState) {
    outState.putInt("currentStep", currentStep);
    outState.putString("directionFilter", directionFilter);
    outState.putBoolean("monthOnly", monthOnly);
    outState.putBoolean("otherCategoryOnly", otherCategoryOnly);
    outState.putBoolean("currentBookOnly", currentBookOnly);
    outState.putString("billQuery", billQuery);
    outState.putString("categoryDirectionFilter", categoryDirectionFilter);
    outState.putString("categoryQuery", categoryQuery);
    outState.putString("chosenCategoryId", chosenCategoryId);
    outState.putStringArrayList("selectedIds", new ArrayList<>(selectedIds));
    super.onSaveInstanceState(outState);
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (pausedSinceCreate && ui != null) {
      pausedSinceCreate = false;
      loadData();
      applyBillFilters();
      if (currentStep == STEP_PICK_CATEGORY) {
        if (selectedIds.isEmpty()) {
          currentStep = STEP_SELECT_BILLS;
          renderStepVisibility();
        } else {
          renderCategoryStep();
        }
      }
    }
  }

  @Override
  protected void onPause() {
    pausedSinceCreate = true;
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    unregisterBackCallback();
    super.onDestroy();
  }

  @Override
  public void onBackPressed() {
    if (handleStepBack()) return;
    super.onBackPressed();
  }

  private boolean handleStepBack() {
    if (currentStep == STEP_PICK_CATEGORY) {
      currentStep = STEP_SELECT_BILLS;
      renderStepVisibility();
      return true;
    }
    return false;
  }

  private void syncBackCallback() {
    if (Build.VERSION.SDK_INT >= 33) {
      if (currentStep == STEP_PICK_CATEGORY) {
        if (backCallback == null) {
          backCallback = this::handleStepBack;
          getOnBackInvokedDispatcher()
              .registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        }
      } else {
        unregisterBackCallback();
      }
    }
  }

  private void unregisterBackCallback() {
    if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
      getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
      backCallback = null;
    }
  }

  private void buildShell() {
    toolbar = ui.toolbar("批量编辑", () -> {
      if (!handleStepBack()) finish();
    });
    clearSelectionBtn = ui.label("清空选择", 13, BudgetUiKit.fabContentColor(ui), true);
    clearSelectionBtn.setBackground(ui.shape(BudgetUiKit.fabContainerColor(ui), 16f));
    ui.pad(clearSelectionBtn, 12, 6, 12, 6);
    clearSelectionBtn.setVisibility(View.GONE);
    clearSelectionBtn.setOnClickListener(v -> {
      selectedIds.clear();
      billAdapter.notifyDataSetChanged();
      updateBillSelectionSummary();
    });
    LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(-2, -2);
    clearLp.rightMargin = ui.dp(12);
    toolbar.addView(clearSelectionBtn, clearLp);
    root.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));

    FrameLayout stepHost = new FrameLayout(this);
    root.addView(stepHost, new LinearLayout.LayoutParams(-1, 0, 1f));

    billsStepView = buildBillsStepView();
    categoryStepView = buildCategoryStepView();
    stepHost.addView(billsStepView, new FrameLayout.LayoutParams(-1, -1));
    stepHost.addView(categoryStepView, new FrameLayout.LayoutParams(-1, -1));
  }

  private LinearLayout buildBillsStepView() {
    LinearLayout container = ui.col();

    // Search bar
    LinearLayout searchWrap = ui.col();
    ui.pad(searchWrap, 12, 4, 12, 6);
    LinearLayout searchBox = ui.row();
    searchBox.setBackground(ui.shape(BudgetUiKit.surfaceHighColor(ui), 22f));
    ui.pad(searchBox, 12, 2, 10, 2);

    ImageView searchIcon = new ImageView(this);
    searchIcon.setImageResource(R.drawable.reference_ic_action_search);
    searchIcon.setImageTintList(ColorStateList.valueOf(ui.muted));
    LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18));
    iconLp.rightMargin = ui.dp(8);
    searchBox.addView(searchIcon, iconLp);

    billSearchInput = new EditText(this);
    billSearchInput.setBackground(null);
    billSearchInput.setHint("搜索商户、备注、分类、金额...");
    billSearchInput.setHintTextColor(ui.muted);
    billSearchInput.setTextColor(ui.text);
    billSearchInput.setTextSize(14f);
    billSearchInput.setSingleLine(true);
    billSearchInput.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
      @Override public void afterTextChanged(Editable s) {
        if (suppressSearchWatchers) return;
        billQuery = s.toString().trim();
        billClearSearchBtn.setVisibility(billQuery.isEmpty() ? View.GONE : View.VISIBLE);
        applyBillFilters();
      }
    });
    searchBox.addView(billSearchInput, new LinearLayout.LayoutParams(0, ui.dp(40), 1f));

    billClearSearchBtn = ui.label("✕", 14, ui.muted, true);
    billClearSearchBtn.setGravity(Gravity.CENTER);
    billClearSearchBtn.setContentDescription("清空搜索");
    billClearSearchBtn.setVisibility(View.GONE);
    ui.pad(billClearSearchBtn, 8, 6, 6, 6);
    billClearSearchBtn.setOnClickListener(v -> {
      suppressSearchWatchers = true;
      billSearchInput.setText("");
      suppressSearchWatchers = false;
      billQuery = "";
      billClearSearchBtn.setVisibility(View.GONE);
      applyBillFilters();
    });
    searchBox.addView(billClearSearchBtn);
    searchWrap.addView(searchBox, new LinearLayout.LayoutParams(-1, -2));

    // Quick filter chips
    HorizontalScrollView chipScroll = new HorizontalScrollView(this);
    chipScroll.setHorizontalScrollBarEnabled(false);
    LinearLayout chipRow = ui.row();
    ui.pad(chipRow, 0, 8, 0, 2);

    chipDirAll = makeChip("全部", v -> {
      directionFilter = DIR_ALL;
      applyBillFilters();
    });
    chipDirExpenses = makeChip("支出", v -> {
      directionFilter = directionFilter.equals(DIR_EXPENSES) ? DIR_ALL : DIR_EXPENSES;
      applyBillFilters();
    });
    chipDirIncome = makeChip("收入", v -> {
      directionFilter = directionFilter.equals(DIR_INCOME) ? DIR_ALL : DIR_INCOME;
      applyBillFilters();
    });
    chipThisMonth = makeChip("本月", v -> {
      monthOnly = !monthOnly;
      applyBillFilters();
    });
    chipOtherCat = makeChip("其他分类", v -> {
      otherCategoryOnly = !otherCategoryOnly;
      applyBillFilters();
    });
    chipCurrentBook = makeChip("当前账本", v -> {
      currentBookOnly = !currentBookOnly;
      applyBillFilters();
    });

    chipRow.addView(chipDirAll);
    chipRow.addView(chipDirExpenses);
    chipRow.addView(chipDirIncome);
    chipRow.addView(chipThisMonth);
    chipRow.addView(chipOtherCat);
    chipRow.addView(chipCurrentBook);
    chipScroll.addView(chipRow);
    searchWrap.addView(chipScroll, new LinearLayout.LayoutParams(-1, -2));

    // Summary strip
    LinearLayout summaryRow = ui.row();
    ui.pad(summaryRow, 4, 8, 4, 2);
    summaryCountLabel = ui.label("共 0 笔账单", 12, ui.muted, false);
    summaryRow.addView(summaryCountLabel, new LinearLayout.LayoutParams(0, -2, 1f));
    summarySelectedLabel = ui.label("已选 0 笔", 12, ui.muted, false);
    summarySelectedLabel.setGravity(Gravity.END);
    summaryRow.addView(summarySelectedLabel);
    searchWrap.addView(summaryRow, new LinearLayout.LayoutParams(-1, -2));

    container.addView(searchWrap, new LinearLayout.LayoutParams(-1, -2));

    // Main list area
    FrameLayout listHost = new FrameLayout(this);
    billRecycler = new RecyclerView(this);
    billRecycler.setLayoutManager(new LinearLayoutManager(this));
    billRecycler.setClipToPadding(false);
    billRecycler.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(12));
    billAdapter = new BillAdapter();
    billRecycler.setAdapter(billAdapter);
    listHost.addView(billRecycler, new FrameLayout.LayoutParams(-1, -1));

    billEmptyView = buildEmptyState();
    billEmptyView.setVisibility(View.GONE);
    listHost.addView(billEmptyView, new FrameLayout.LayoutParams(-1, -1));

    container.addView(listHost, new LinearLayout.LayoutParams(-1, 0, 1f));

    // Bottom action bar
    billBottomBar = buildBillsBottomBar();
    container.addView(billBottomBar, new LinearLayout.LayoutParams(-1, -2));
    return container;
  }

  private LinearLayout buildEmptyState() {
    LinearLayout box = ui.col();
    box.setGravity(Gravity.CENTER);
    ui.pad(box, 24, 32, 24, 32);
    LottieAnimationView lottie = new LottieAnimationView(this);
    lottie.setAnimation("reference_puzzle.json");
    lottie.setRepeatCount(LottieDrawable.INFINITE);
    lottie.playAnimation();
    box.addView(lottie, new LinearLayout.LayoutParams(ui.dp(160), ui.dp(160)));
    ui.gap(box, 12);
    billEmptyTitle = ui.label("没有可批量编辑的账单", 15, ui.text, true);
    billEmptyTitle.setGravity(Gravity.CENTER);
    box.addView(billEmptyTitle);
    ui.gap(box, 4);
    billEmptySub = ui.label("仅支出与收入账单支持批量修改分类", 13, ui.muted, false);
    billEmptySub.setGravity(Gravity.CENTER);
    box.addView(billEmptySub);
    return box;
  }

  private LinearLayout buildBillsBottomBar() {
    LinearLayout wrapper = ui.col();
    View divider = new View(this);
    divider.setBackgroundColor(Color.parseColor(ui.dark ? "#272A2F" : "#E1E2E8"));
    wrapper.addView(divider, new LinearLayout.LayoutParams(-1, ui.dp(1)));

    LinearLayout bar = ui.row();
    bar.setBackgroundColor(Color.parseColor(ui.dark ? "#1D2024" : "#ECEEF4"));
    ui.pad(bar, 12, 8, 16, 8);

    selectAllCheck = new MaterialCheckBox(this);
    selectAllCheck.setText("全选");
    selectAllCheck.setTextSize(14f);
    selectAllCheck.setTextColor(ui.text);
    selectAllCheck.setButtonTintList(BudgetUiKit.checkTintList(ui));
    selectAllCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
      if (updatingSelectAll) return;
      if (isChecked) {
        for (BatchBills.EditableBill bill : filteredBills) {
          selectedIds.add(bill.id);
        }
      } else {
        for (BatchBills.EditableBill bill : filteredBills) {
          selectedIds.remove(bill.id);
        }
      }
      billAdapter.notifyDataSetChanged();
      updateBillSelectionSummary();
    });
    bar.addView(selectAllCheck, new LinearLayout.LayoutParams(-2, -2));

    LinearLayout summaryCol = ui.col();
    summaryCol.setGravity(Gravity.END);
    bottomSelectedCount = ui.label("已选 0 笔", 14, ui.text, true);
    bottomSelectedCount.setGravity(Gravity.END);
    summaryCol.addView(bottomSelectedCount);

    bottomSelectedTotal = ui.label("请选择账单", 12, ui.muted, false);
    bottomSelectedTotal.setGravity(Gravity.END);
    summaryCol.addView(bottomSelectedTotal);
    LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(0, -2, 1f);
    sumLp.leftMargin = ui.dp(8);
    bar.addView(summaryCol, sumLp);

    deleteSelectedBtn = ui.outlinedButton("删除", this::confirmBatchDelete);
    deleteSelectedBtn.setTextSize(14f);
    deleteSelectedBtn.setCornerRadius(ui.dp(20));
    LinearLayout.LayoutParams deleteLp = new LinearLayout.LayoutParams(-2, -2);
    deleteLp.leftMargin = ui.dp(10);
    bar.addView(deleteSelectedBtn, deleteLp);

    nextStepBtn = new MaterialButton(this);
    nextStepBtn.setText("选择分类");
    nextStepBtn.setTextSize(14f);
    nextStepBtn.setAllCaps(false);
    nextStepBtn.setCornerRadius(ui.dp(20));
    nextStepBtn.setRippleColor(ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)));
    nextStepBtn.setOnClickListener(v -> openCategoryStep());
    LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-2, -2);
    btnLp.leftMargin = ui.dp(14);
    bar.addView(nextStepBtn, btnLp);

    wrapper.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    return wrapper;
  }

  private LinearLayout buildCategoryStepView() {
    LinearLayout container = ui.col();

    LinearLayout headerArea = ui.col();
    ui.pad(headerArea, 12, 4, 12, 6);

    // Selected bills summary card
    LinearLayout summaryCard = ui.col();
    summaryCard.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(summaryCard, 16, 12, 16, 12);
    categoryStepSummaryTitle = ui.label("", 15, ui.text, true);
    summaryCard.addView(categoryStepSummaryTitle);
    ui.gap(summaryCard, 3);
    categoryStepSummarySub = ui.label("", 12, ui.muted, false);
    summaryCard.addView(categoryStepSummarySub);
    headerArea.addView(summaryCard, new LinearLayout.LayoutParams(-1, -2));
    ui.gap(headerArea, 10);

    // Search box for categories
    LinearLayout catSearchBox = ui.row();
    catSearchBox.setBackground(ui.shape(BudgetUiKit.surfaceHighColor(ui), 22f));
    ui.pad(catSearchBox, 12, 2, 10, 2);

    ImageView searchIcon = new ImageView(this);
    searchIcon.setImageResource(R.drawable.reference_ic_action_search);
    searchIcon.setImageTintList(ColorStateList.valueOf(ui.muted));
    LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18));
    iconLp.rightMargin = ui.dp(8);
    catSearchBox.addView(searchIcon, iconLp);

    categorySearchInput = new EditText(this);
    categorySearchInput.setBackground(null);
    categorySearchInput.setHint("搜索分类名称...");
    categorySearchInput.setHintTextColor(ui.muted);
    categorySearchInput.setTextColor(ui.text);
    categorySearchInput.setTextSize(14f);
    categorySearchInput.setSingleLine(true);
    categorySearchInput.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
      @Override public void afterTextChanged(Editable s) {
        if (suppressSearchWatchers) return;
        categoryQuery = s.toString().trim();
        categoryClearSearchBtn.setVisibility(categoryQuery.isEmpty() ? View.GONE : View.VISIBLE);
        renderCategoryList();
      }
    });
    catSearchBox.addView(categorySearchInput, new LinearLayout.LayoutParams(0, ui.dp(40), 1f));

    categoryClearSearchBtn = ui.label("✕", 14, ui.muted, true);
    categoryClearSearchBtn.setGravity(Gravity.CENTER);
    categoryClearSearchBtn.setVisibility(View.GONE);
    ui.pad(categoryClearSearchBtn, 8, 6, 6, 6);
    categoryClearSearchBtn.setOnClickListener(v -> {
      suppressSearchWatchers = true;
      categorySearchInput.setText("");
      suppressSearchWatchers = false;
      categoryQuery = "";
      categoryClearSearchBtn.setVisibility(View.GONE);
      renderCategoryList();
    });
    catSearchBox.addView(categoryClearSearchBtn);
    headerArea.addView(catSearchBox, new LinearLayout.LayoutParams(-1, -2));

    // Direction tabs (shown when selected bills include both income and expenses)
    categoryDirTabRow = ui.row();
    ui.pad(categoryDirTabRow, 0, 8, 0, 0);
    catTabAll = makeChip("全部", v -> {
      categoryDirectionFilter = DIR_ALL;
      renderCategoryStep();
    });
    catTabExpenses = makeChip("支出分类", v -> {
      categoryDirectionFilter = DIR_EXPENSES;
      renderCategoryStep();
    });
    catTabIncome = makeChip("收入分类", v -> {
      categoryDirectionFilter = DIR_INCOME;
      renderCategoryStep();
    });
    categoryDirTabRow.addView(catTabAll);
    categoryDirTabRow.addView(catTabExpenses);
    categoryDirTabRow.addView(catTabIncome);
    headerArea.addView(categoryDirTabRow, new LinearLayout.LayoutParams(-1, -2));

    container.addView(headerArea, new LinearLayout.LayoutParams(-1, -2));

    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    categoryListContainer = ui.col();
    ui.pad(categoryListContainer, 12, 4, 12, 16);
    scroll.addView(categoryListContainer);
    container.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

    // Bottom action bar for category confirmation
    LinearLayout bottomWrapper = ui.col();
    View divider = new View(this);
    divider.setBackgroundColor(Color.parseColor(ui.dark ? "#272A2F" : "#E1E2E8"));
    bottomWrapper.addView(divider, new LinearLayout.LayoutParams(-1, ui.dp(1)));

    LinearLayout bar = ui.row();
    bar.setBackgroundColor(Color.parseColor(ui.dark ? "#1D2024" : "#ECEEF4"));
    ui.pad(bar, 14, 10, 14, 10);

    prevStepBtn = ui.outlinedButton("上一步", () -> handleStepBack());
    LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(0, -2, 1f);
    prevLp.rightMargin = ui.dp(10);
    bar.addView(prevStepBtn, prevLp);

    applyCategoryBtn = ui.primaryButton("确认修改", () -> confirmBatchUpdate());
    bar.addView(applyCategoryBtn, new LinearLayout.LayoutParams(0, -2, 1.6f));

    bottomWrapper.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    container.addView(bottomWrapper, new LinearLayout.LayoutParams(-1, -2));
    return container;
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
    GradientDrawable bg = ui.shape(selected ? ui.accentSoft : ui.surface, 10f);
    if (!selected) {
      bg.setStroke(ui.dp(1), BudgetUiKit.outlineVariantColor(ui));
    }
    chip.setBackground(bg);
    chip.setTextColor(selected ? ui.accent : ui.text);
    chip.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
  }

  private void loadData() {
    accountNames.clear();
    allBills.clear();
    categoryParents.clear();

    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      activeBookId = BookStore.getActiveBookId(this);
      hasMultipleBooks = BookStore.list(db, false).size() > 1;
      categoryLookup = CategoryStore.byId(db);
      allCategories = CategoryStore.list(db, DIR_ALL);
      for (CategoryStore.Category cat : allCategories) {
        String parent = CategoryStore.parentName(db, cat.id);
        if (!parent.isEmpty()) categoryParents.put(cat.id, parent);
      }

      try (Cursor c = db.rawQuery(
          "SELECT id, name FROM asset_accounts ORDER BY sort_order, rowid", null)) {
        while (c.moveToNext()) {
          accountNames.put(c.getString(0), c.getString(1));
        }
      } catch (Exception ignored) {
      }
      try (Cursor c = db.rawQuery("SELECT id, raw FROM recycled_accounts", null)) {
        while (c.moveToNext()) {
          try {
            org.json.JSONObject acc = new org.json.JSONObject(c.getString(1));
            String name = acc.optString("name", "");
            if (!name.isEmpty()) accountNames.putIfAbsent(c.getString(0), name);
          } catch (Exception ignored) {
          }
        }
      } catch (Exception ignored) {
      }

      allBills.addAll(BatchBills.loadEditableBills(db, categoryLookup, accountNames));
    } catch (Exception e) {
      Toast.makeText(this, "读取账单失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
    }

    // Drop any IDs that no longer exist
    Set<String> validIds = new LinkedHashSet<>();
    for (BatchBills.EditableBill bill : allBills) {
      validIds.add(bill.id);
    }
    selectedIds.retainAll(validIds);
  }

  private void syncInputsFromState() {
    suppressSearchWatchers = true;
    billSearchInput.setText(billQuery);
    billClearSearchBtn.setVisibility(billQuery.isEmpty() ? View.GONE : View.VISIBLE);
    categorySearchInput.setText(categoryQuery);
    categoryClearSearchBtn.setVisibility(categoryQuery.isEmpty() ? View.GONE : View.VISIBLE);
    suppressSearchWatchers = false;
  }

  private void applyBillFilters() {
    filteredBills.clear();

    long monthStart = 0L;
    long monthEnd = 0L;
    if (monthOnly) {
      Calendar cal = Calendar.getInstance();
      cal.set(Calendar.DAY_OF_MONTH, 1);
      cal.set(Calendar.HOUR_OF_DAY, 0);
      cal.set(Calendar.MINUTE, 0);
      cal.set(Calendar.SECOND, 0);
      cal.set(Calendar.MILLISECOND, 0);
      monthStart = cal.getTimeInMillis();
      cal.add(Calendar.MONTH, 1);
      monthEnd = cal.getTimeInMillis();
    }

    String needle = billQuery.toLowerCase(Locale.ROOT);
    for (BatchBills.EditableBill bill : allBills) {
      if (!DIR_ALL.equals(directionFilter) && !directionFilter.equals(bill.transactionType)) {
        continue;
      }
      if (monthOnly && (bill.transactionTime < monthStart || bill.transactionTime >= monthEnd)) {
        continue;
      }
      if (otherCategoryOnly && !bill.categoryId.isEmpty() && !"other".equals(bill.categoryId)) {
        continue;
      }
      if (currentBookOnly) {
        String billBook = bill.bookId.isEmpty() ? BookStore.DEFAULT_BOOK_ID : bill.bookId;
        if (!activeBookId.equals(billBook)) continue;
      }
      if (!bill.matchesQuery(needle)) {
        continue;
      }
      filteredBills.add(bill);
    }

    renderFilterChips();
    billAdapter.notifyDataSetChanged();
    updateBillEmptyState();
    updateBillSelectionSummary();
  }

  private void renderFilterChips() {
    styleChip(chipDirAll, DIR_ALL.equals(directionFilter));
    styleChip(chipDirExpenses, DIR_EXPENSES.equals(directionFilter));
    styleChip(chipDirIncome, DIR_INCOME.equals(directionFilter));
    styleChip(chipThisMonth, monthOnly);
    styleChip(chipOtherCat, otherCategoryOnly);
    chipCurrentBook.setVisibility(hasMultipleBooks ? View.VISIBLE : View.GONE);
    if (hasMultipleBooks) {
      styleChip(chipCurrentBook, currentBookOnly);
    }
  }

  private void updateBillEmptyState() {
    boolean empty = filteredBills.isEmpty();
    billRecycler.setVisibility(empty ? View.GONE : View.VISIBLE);
    billEmptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
    if (empty) {
      if (allBills.isEmpty()) {
        billEmptyTitle.setText("没有可批量编辑的账单");
        billEmptySub.setText("仅支出与收入账单支持批量修改分类");
      } else {
        billEmptyTitle.setText("没有符合筛选条件的账单");
        billEmptySub.setText("试试调整关键词或取消部分筛选条件");
      }
    }
  }

  private void updateBillSelectionSummary() {
    int totalFiltered = filteredBills.size();
    boolean hasFilter =
        !DIR_ALL.equals(directionFilter)
            || monthOnly
            || otherCategoryOnly
            || currentBookOnly
            || !billQuery.isEmpty();
    summaryCountLabel.setText(
        hasFilter ? "筛选出 " + totalFiltered + " 笔账单" : "共 " + totalFiltered + " 笔可编辑账单");

    int selectedTotalCount = selectedIds.size();
    int selectedInFilterCount = 0;
    BigDecimal selectedExpenseSum = BigDecimal.ZERO;
    BigDecimal selectedIncomeSum = BigDecimal.ZERO;
    for (BatchBills.EditableBill bill : allBills) {
      if (selectedIds.contains(bill.id)) {
        if (bill.isIncome()) selectedIncomeSum = selectedIncomeSum.add(bill.numericAmount);
        else selectedExpenseSum = selectedExpenseSum.add(bill.numericAmount);
      }
    }
    for (BatchBills.EditableBill bill : filteredBills) {
      if (selectedIds.contains(bill.id)) selectedInFilterCount++;
    }

    summarySelectedLabel.setText("已选 " + selectedTotalCount + " 笔");
    summarySelectedLabel.setTextColor(selectedTotalCount > 0 ? ui.accent : ui.muted);
    summarySelectedLabel.setTypeface(null, selectedTotalCount > 0 ? Typeface.BOLD : Typeface.NORMAL);

    clearSelectionBtn.setVisibility(
        currentStep == STEP_SELECT_BILLS && selectedTotalCount > 0 ? View.VISIBLE : View.GONE);

    updatingSelectAll = true;
    selectAllCheck.setEnabled(!filteredBills.isEmpty());
    selectAllCheck.setChecked(!filteredBills.isEmpty() && selectedInFilterCount == filteredBills.size());
    updatingSelectAll = false;

    bottomSelectedCount.setText("已选 " + selectedTotalCount + " 笔");
    if (selectedTotalCount == 0) {
      bottomSelectedTotal.setText("点击账单行勾选");
    } else if (selectedExpenseSum.signum() > 0 && selectedIncomeSum.signum() > 0) {
      bottomSelectedTotal.setText(
          "支 ¥" + formatMoney(selectedExpenseSum) + " · 收 ¥" + formatMoney(selectedIncomeSum));
    } else if (selectedIncomeSum.signum() > 0) {
      bottomSelectedTotal.setText("收入 ¥" + formatMoney(selectedIncomeSum));
    } else {
      bottomSelectedTotal.setText("支出 ¥" + formatMoney(selectedExpenseSum));
    }

    boolean canProceed = selectedTotalCount > 0;
    nextStepBtn.setEnabled(canProceed);
    int bg = canProceed ? ui.accent : BudgetUiKit.surfaceHighColor(ui);
    int fg = canProceed ? BudgetUiKit.onPrimaryColor(ui) : ui.muted;
    nextStepBtn.setBackgroundTintList(ColorStateList.valueOf(bg));
    nextStepBtn.setTextColor(fg);

    deleteSelectedBtn.setEnabled(canProceed);
    deleteSelectedBtn.setTextColor(canProceed ? BudgetUiKit.errorColor(ui) : ui.muted);
    deleteSelectedBtn.setStrokeColor(
        ColorStateList.valueOf(
            canProceed ? BudgetUiKit.errorColor(ui) : BudgetUiKit.outlineVariantColor(ui)));
    deleteSelectedBtn.setRippleColor(
        ColorStateList.valueOf(
            BudgetUiKit.softTint(canProceed ? BudgetUiKit.errorColor(ui) : ui.muted, ui.dark)));
  }

  private void openCategoryStep() {
    if (selectedIds.isEmpty()) {
      Toast.makeText(this, "请先选择账单", Toast.LENGTH_SHORT).show();
      return;
    }

    int expenseCount = 0;
    int incomeCount = 0;
    for (BatchBills.EditableBill bill : allBills) {
      if (!selectedIds.contains(bill.id)) continue;
      if (bill.isIncome()) incomeCount++;
      else expenseCount++;
    }
    if (expenseCount > 0 && incomeCount == 0) {
      categoryDirectionFilter = DIR_EXPENSES;
    } else if (incomeCount > 0 && expenseCount == 0) {
      categoryDirectionFilter = DIR_INCOME;
    } else {
      categoryDirectionFilter = DIR_ALL;
    }

    currentStep = STEP_PICK_CATEGORY;
    renderStepVisibility();
  }

  private void renderStepVisibility() {
    boolean isBills = currentStep == STEP_SELECT_BILLS;
    billsStepView.setVisibility(isBills ? View.VISIBLE : View.GONE);
    categoryStepView.setVisibility(isBills ? View.GONE : View.VISIBLE);
    ui.setToolbarTitle(toolbar, isBills ? "批量编辑" : "选择目标分类");
    clearSelectionBtn.setVisibility(
        isBills && !selectedIds.isEmpty() ? View.VISIBLE : View.GONE);
    syncBackCallback();
    if (!isBills) {
      renderCategoryStep();
    }
  }

  private void renderCategoryStep() {
    int expenseCount = 0;
    int incomeCount = 0;
    for (BatchBills.EditableBill bill : allBills) {
      if (!selectedIds.contains(bill.id)) continue;
      if (bill.isIncome()) incomeCount++;
      else expenseCount++;
    }
    int total = expenseCount + incomeCount;
    boolean mixed = expenseCount > 0 && incomeCount > 0;

    categoryStepSummaryTitle.setText("为已选 " + total + " 笔账单设置新分类");
    String chosenName =
        chosenCategoryId == null ? "" : CategoryStore.displayName(categoryLookup, chosenCategoryId);
    if (mixed) {
      categoryStepSummarySub.setText(
          "包含 " + expenseCount + " 笔支出、" + incomeCount + " 笔收入"
              + (chosenName.isEmpty() ? "" : " · 目标：" + chosenName));
    } else if (expenseCount > 0) {
      categoryStepSummarySub.setText(
          "共 " + expenseCount + " 笔支出账单"
              + (chosenName.isEmpty() ? "" : " · 目标：" + chosenName));
    } else {
      categoryStepSummarySub.setText(
          "共 " + incomeCount + " 笔收入账单"
              + (chosenName.isEmpty() ? "" : " · 目标：" + chosenName));
    }

    categoryDirTabRow.setVisibility(mixed ? View.VISIBLE : View.GONE);
    if (mixed) {
      styleChip(catTabAll, DIR_ALL.equals(categoryDirectionFilter));
      styleChip(catTabExpenses, DIR_EXPENSES.equals(categoryDirectionFilter));
      styleChip(catTabIncome, DIR_INCOME.equals(categoryDirectionFilter));
    }

    renderCategoryList();
    updateApplyCategoryButton();
  }

  private void renderCategoryList() {
    categoryListContainer.removeAllViews();

    String needle = categoryQuery.toLowerCase(Locale.ROOT);
    List<CategoryStore.Category> visibleCategories = new ArrayList<>();
    for (CategoryStore.Category cat : allCategories) {
      if ("transfer".equals(cat.id)) continue;
      if (!cat.matchesDirection(categoryDirectionFilter)) continue;
      if (!needle.isEmpty()
          && !cat.name.toLowerCase(Locale.ROOT).contains(needle)
          && !cat.id.toLowerCase(Locale.ROOT).contains(needle)) {
        continue;
      }
      visibleCategories.add(cat);
    }

    if (visibleCategories.isEmpty()) {
      TextView empty = ui.label("没有匹配的分类", 14, ui.muted, false);
      empty.setGravity(Gravity.CENTER);
      ui.pad(empty, 16, 40, 16, 40);
      categoryListContainer.addView(empty, new LinearLayout.LayoutParams(-1, -2));
      return;
    }

    ColorStateList radioTint = BudgetUiKit.checkTintList(ui);
    for (int i = 0; i < visibleCategories.size(); i++) {
      CategoryStore.Category cat = visibleCategories.get(i);
      boolean selected = cat.id.equals(chosenCategoryId);

      LinearLayout row = ui.row();
      row.setMinimumHeight(ui.dp(56));
      ui.pad(row, 10, 10, 14, 10);
      row.setBackground(rowBackground(selected));

      MaterialRadioButton rb = new MaterialRadioButton(this);
      rb.setButtonTintList(radioTint);
      rb.setChecked(selected);
      rb.setClickable(false);
      rb.setFocusable(false);
      row.addView(rb, new LinearLayout.LayoutParams(-2, -2));

      boolean incomeIcon =
          DIR_INCOME.equals(cat.direction)
              || (!DIR_EXPENSES.equals(cat.direction) && DIR_INCOME.equals(categoryDirectionFilter));
      int iconRes = ReferenceCategoryIcon.resource(cat.iconKey, cat.name, incomeIcon);
      int iconColor =
          selected
              ? ui.accent
              : (DIR_INCOME.equals(cat.direction)
                  ? BudgetUiKit.okColor(ui)
                  : (DIR_EXPENSES.equals(cat.direction) ? BudgetUiKit.errorColor(ui) : ui.accent));
      View iconCircle = BudgetUiKit.makeCircleIcon(this, ui, iconRes, iconColor, 32, 6);
      LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(ui.dp(32), ui.dp(32));
      iconLp.leftMargin = ui.dp(4);
      iconLp.rightMargin = ui.dp(12);
      row.addView(iconCircle, iconLp);

      LinearLayout info = ui.col();
      TextView nameTv = ui.label(cat.name, 15, selected ? ui.accent : ui.text, selected);
      nameTv.setSingleLine(true);
      nameTv.setEllipsize(TextUtils.TruncateAt.END);
      info.addView(nameTv);

      String parent = categoryParents.get(cat.id);
      String dirBadge =
          DIR_EXPENSES.equals(cat.direction)
              ? "支出"
              : (DIR_INCOME.equals(cat.direction) ? "收入" : "通用");
      String sub = (parent == null || parent.isEmpty()) ? dirBadge : parent + " · " + dirBadge;
      TextView subTv = ui.label(sub, 12, ui.muted, false);
      info.addView(subTv);

      row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

      if (selected) {
        TextView selectedTag = ui.label("已选", 11, ui.accent, true);
        selectedTag.setBackground(ui.shape(ui.surface, 8f));
        ui.pad(selectedTag, 8, 3, 8, 3);
        row.addView(selectedTag);
      }

      row.setContentDescription(cat.name + (selected ? " 已选中" : ""));
      row.setOnClickListener(v -> {
        chosenCategoryId = cat.id;
        renderCategoryStep();
      });

      LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
      rowLp.bottomMargin = ui.dp(6);
      categoryListContainer.addView(row, rowLp);
    }
  }

  private void updateApplyCategoryButton() {
    boolean enabled = chosenCategoryId != null && !chosenCategoryId.isEmpty() && !selectedIds.isEmpty();
    applyCategoryBtn.setEnabled(enabled);
    int bg = enabled ? ui.accent : BudgetUiKit.surfaceHighColor(ui);
    int fg = enabled ? BudgetUiKit.onPrimaryColor(ui) : ui.muted;
    applyCategoryBtn.setBackgroundTintList(ColorStateList.valueOf(bg));
    applyCategoryBtn.setTextColor(fg);
    if (enabled) {
      String name = CategoryStore.displayName(categoryLookup, chosenCategoryId);
      applyCategoryBtn.setText("确认改为「" + name + "」");
    } else {
      applyCategoryBtn.setText("请选择目标分类");
    }
  }

  private void confirmBatchUpdate() {
    if (selectedIds.isEmpty()) {
      Toast.makeText(this, "请先选择账单", Toast.LENGTH_SHORT).show();
      return;
    }
    if (chosenCategoryId == null || chosenCategoryId.isEmpty()) {
      Toast.makeText(this, "请先选择目标分类", Toast.LENGTH_SHORT).show();
      return;
    }
    try {
      int updated = BatchBills.applyCategoryUpdate(this, selectedIds, chosenCategoryId);
      Toast.makeText(this, "已更新 " + updated + " 笔账单", Toast.LENGTH_SHORT).show();
      selectedIds.clear();
      chosenCategoryId = null;
      currentStep = STEP_SELECT_BILLS;
      loadData();
      applyBillFilters();
      renderStepVisibility();
    } catch (Exception e) {
      Toast.makeText(this, "批量编辑失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
    }
  }

  private void confirmBatchDelete() {
    if (selectedIds.isEmpty()) {
      Toast.makeText(this, "请先选择账单", Toast.LENGTH_SHORT).show();
      return;
    }
    AlertDialog dialog = new MaterialAlertDialogBuilder(this)
        .setTitle("删除已选 " + selectedIds.size() + " 笔账单？")
        .setMessage("删除后可在设置中的账单回收站恢复。有关联退款、关联账单或分期的账单会被跳过。")
        .setNegativeButton("取消", null)
        .setPositiveButton("删除", (d, w) -> applyBatchDelete())
        .show();
    dialog.setOnShowListener(d -> {
      Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
      if (pos != null) pos.setTextColor(BudgetUiKit.errorColor(ui));
      Button neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
      if (neg != null) neg.setTextColor(ui.muted);
    });
  }

  private void applyBatchDelete() {
    int deleted = 0;
    int skipped = 0;
    for (String id : new ArrayList<>(selectedIds)) {
      if (BillRecycleBin.moveToTrash(this, id)) deleted++;
      else skipped++;
    }
    selectedIds.clear();
    loadData();
    applyBillFilters();
    renderStepVisibility();
    String message = skipped == 0
        ? "已删除 " + deleted + " 笔账单，可在账单回收站恢复"
        : "已删除 " + deleted + " 笔；" + skipped + " 笔因关联退款、关联账单或分期被跳过";
    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
  }

  private RippleDrawable rowBackground(boolean selected) {
    GradientDrawable base =
        selected
            ? BudgetUiKit.outlinedBg(ui.accentSoft, ui.accent, ui.dp(1.5f), ui.dp(14))
            : ui.shape(ui.surface, 14f);
    GradientDrawable mask = ui.shape(Color.WHITE, 14f);
    return new RippleDrawable(
        ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)), base, mask);
  }

  private static String formatMoney(BigDecimal value) {
    if (value == null) return "0.00";
    return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
  }

  private final class BillHolder extends RecyclerView.ViewHolder {
    final LinearLayout row;
    final MaterialCheckBox checkBox;
    final ImageView iconCircle;
    final TextView titleView;
    final TextView subtitleView;
    final TextView amountView;
    final TextView categoryBadge;
    final LinearLayout rightCol;

    BillHolder(
        LinearLayout row,
        MaterialCheckBox checkBox,
        ImageView iconCircle,
        TextView titleView,
        TextView subtitleView,
        TextView amountView,
        TextView categoryBadge,
        LinearLayout rightCol) {
      super(row);
      this.row = row;
      this.checkBox = checkBox;
      this.iconCircle = iconCircle;
      this.titleView = titleView;
      this.subtitleView = subtitleView;
      this.amountView = amountView;
      this.categoryBadge = categoryBadge;
      this.rightCol = rightCol;
    }
  }

  private final class BillAdapter extends RecyclerView.Adapter<BillHolder> {
    private final SimpleDateFormat timeFmt =
        new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);

    @Override
    public BillHolder onCreateViewHolder(ViewGroup parent, int viewType) {
      LinearLayout row = ui.row();
      row.setMinimumHeight(ui.dp(66));
      ui.pad(row, 8, 10, 14, 10);
      RecyclerView.LayoutParams rowLp = new RecyclerView.LayoutParams(-1, -2);
      rowLp.bottomMargin = ui.dp(6);
      row.setLayoutParams(rowLp);

      MaterialCheckBox cb = new MaterialCheckBox(BatchBillsActivity.this);
      cb.setButtonTintList(BudgetUiKit.checkTintList(ui));
      cb.setClickable(false);
      cb.setFocusable(false);
      row.addView(cb, new LinearLayout.LayoutParams(-2, -2));

      ImageView iconCircle = new ImageView(BatchBillsActivity.this);
      int p = ui.dp(6);
      iconCircle.setPadding(p, p, p, p);
      LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(ui.dp(32), ui.dp(32));
      iconLp.leftMargin = ui.dp(2);
      iconLp.rightMargin = ui.dp(10);
      row.addView(iconCircle, iconLp);

      LinearLayout info = ui.col();
      TextView titleTv = ui.label("", 15, ui.text, true);
      titleTv.setSingleLine(true);
      titleTv.setEllipsize(TextUtils.TruncateAt.END);
      info.addView(titleTv);

      TextView subTv = ui.label("", 12, ui.muted, false);
      subTv.setMaxLines(2);
      subTv.setEllipsize(TextUtils.TruncateAt.END);
      ui.pad(subTv, 0, 3, 0, 0);
      info.addView(subTv);
      row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

      LinearLayout rightCol = ui.col();
      rightCol.setGravity(Gravity.END);
      TextView amtTv = ui.label("", 15, ui.text, true);
      amtTv.setGravity(Gravity.END);
      amtTv.setSingleLine(true);
      rightCol.addView(amtTv);

      TextView catBadge = ui.label("", 11, ui.muted, false);
      catBadge.setGravity(Gravity.CENTER);
      ui.pad(catBadge, 7, 2, 7, 2);
      LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
      badgeLp.topMargin = ui.dp(4);
      rightCol.addView(catBadge, badgeLp);

      LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(-2, -2);
      rightLp.leftMargin = ui.dp(8);
      row.addView(rightCol, rightLp);

      return new BillHolder(row, cb, iconCircle, titleTv, subTv, amtTv, catBadge, rightCol);
    }

    @Override
    public void onBindViewHolder(BillHolder holder, int position) {
      BatchBills.EditableBill bill = filteredBills.get(position);
      boolean selected = selectedIds.contains(bill.id);

      holder.row.setBackground(rowBackground(selected));
      holder.row.setSelected(selected);
      holder.checkBox.setChecked(selected);

      boolean income = bill.isIncome();
      int iconRes =
          CategoryStore.iconResource(categoryLookup, bill.categoryId, income);
      int iconSeed = Math.abs((bill.categoryName + bill.transactionType).hashCode());
      int iconTint = selected ? ui.accent : BudgetUiKit.resolveIconColor(iconSeed);
      holder.iconCircle.setImageResource(iconRes);
      holder.iconCircle.setImageTintList(ColorStateList.valueOf(iconTint));
      holder.iconCircle.setBackground(
          BudgetUiKit.pillBg(
              selected ? ui.surface : BudgetUiKit.softTint(iconTint, ui.dark), ui.dp(32)));

      holder.titleView.setText(bill.displayTitle());
      holder.titleView.setTextColor(selected ? ui.accent : ui.text);

      StringBuilder sub = new StringBuilder(timeFmt.format(new Date(bill.transactionTime)));
      if (!bill.accountLabel.isEmpty()) sub.append(" · ").append(bill.accountLabel);
      if (bill.duplicate) sub.append(" · 疑似重复");
      if (!bill.remarks.isEmpty()) sub.append("\n").append(bill.remarks);
      holder.subtitleView.setText(sub.toString());

      String prefix = income ? "+" : "−";
      int amtColor = income ? BudgetUiKit.okColor(ui) : BudgetUiKit.errorColor(ui);
      String amountText = prefix + "¥" + bill.amount;
      holder.amountView.setText(amountText);
      holder.amountView.setTextColor(amtColor);

      holder.categoryBadge.setText(bill.categoryName);
      holder.categoryBadge.setTextColor(selected ? ui.accent : ui.muted);
      holder.categoryBadge.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
      holder.categoryBadge.setBackground(
          ui.shape(selected ? ui.surface : BudgetUiKit.surfaceHighColor(ui), 8f));

      // Binds run inside RecyclerView layout, where wrap-content re-measure is dropped;
      // pin the column width so long amounts are never clipped.
      int amountWidth = (int) Math.ceil(holder.amountView.getPaint().measureText(amountText));
      int badgeWidth =
          (int) Math.ceil(holder.categoryBadge.getPaint().measureText(bill.categoryName))
              + holder.categoryBadge.getPaddingLeft()
              + holder.categoryBadge.getPaddingRight();
      holder.rightCol.getLayoutParams().width = Math.max(amountWidth, badgeWidth);

      holder.row.setContentDescription(
          bill.displayTitle() + " " + prefix + "¥" + bill.amount + (selected ? " 已选中" : " 未选中"));
      holder.row.setOnClickListener(v -> {
        int adapterPos = holder.getAdapterPosition();
        if (adapterPos == RecyclerView.NO_POSITION) return;
        BatchBills.EditableBill current = filteredBills.get(adapterPos);
        if (selectedIds.contains(current.id)) {
          selectedIds.remove(current.id);
        } else {
          selectedIds.add(current.id);
        }
        notifyItemChanged(adapterPos);
        updateBillSelectionSummary();
      });
    }

    @Override
    public int getItemCount() {
      return filteredBills.size();
    }
  }
}
