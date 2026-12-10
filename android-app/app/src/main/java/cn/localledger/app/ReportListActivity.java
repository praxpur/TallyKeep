package cn.localledger.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Full-screen multi-dimension report breakdown and daily balance screen. */
public final class ReportListActivity extends Activity {
  public static final String EXTRA_START_MILLIS = "start_millis";
  public static final String EXTRA_END_MILLIS = "end_millis";
  public static final String EXTRA_MODE = "mode";
  public static final String EXTRA_DIMENSION = "dimension";

  private static final int TAB_RANKING = 0;
  private static final int TAB_DAILY_BALANCE = 1;

  private static final String[] DIM_KEYS = {
      ReportEngine.DIM_CATEGORY,
      ReportEngine.DIM_PARENT_CATEGORY,
      ReportEngine.DIM_TAG,
      ReportEngine.DIM_MEMBER,
      ReportEngine.DIM_MERCHANT,
      ReportEngine.DIM_ACCOUNT
  };
  private static final String[] DIM_LABELS = {"小类", "大类", "标签", "角色", "商家", "账户"};

  private static final String[] PERIOD_KEYS = {
      ReportEngine.PERIOD_WEEK,
      ReportEngine.PERIOD_MONTH,
      ReportEngine.PERIOD_YEAR,
      ReportEngine.PERIOD_CUSTOM
  };
  private static final String[] PERIOD_LABELS = {"周", "月", "年", "自定义"};

  private static final String[] MODE_KEYS = {
      ReportEngine.MODE_EXPENSE,
      ReportEngine.MODE_INCOME,
      ReportEngine.MODE_BALANCE
  };
  private static final String[] MODE_LABELS = {"支出", "收入", "结余"};

  private SettingsUi ui;
  private LinearLayout body;
  private String dimension = ReportEngine.DIM_CATEGORY;
  private String periodType = ReportEngine.PERIOD_MONTH;
  private String mode = ReportEngine.MODE_EXPENSE;
  private int activeTab = TAB_RANKING;
  private long anchorMillis;
  private long customStartMillis;
  private long customEndMillis;
  private java.util.Map<String, CategoryStore.Category> categoryLookup =
      java.util.Collections.emptyMap();

  public static void start(Context context, long startMillis, long endMillis, String mode) {
    Intent intent = new Intent(context, ReportListActivity.class);
    intent.putExtra(EXTRA_START_MILLIS, startMillis);
    intent.putExtra(EXTRA_END_MILLIS, endMillis);
    if (mode != null && !mode.isEmpty()) {
      intent.putExtra(EXTRA_MODE, mode);
    }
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

    Intent intent = getIntent();
    anchorMillis = System.currentTimeMillis();
    long inStart = intent.getLongExtra(EXTRA_START_MILLIS, 0L);
    long inEnd = intent.getLongExtra(EXTRA_END_MILLIS, 0L);
    String inMode = intent.getStringExtra(EXTRA_MODE);
    String inDim = intent.getStringExtra(EXTRA_DIMENSION);

    if (ReportEngine.MODE_INCOME.equals(inMode) || ReportEngine.MODE_BALANCE.equals(inMode)) {
      mode = inMode;
    } else {
      mode = ReportEngine.MODE_EXPENSE;
    }
    if (inDim != null && !inDim.isEmpty()) {
      dimension = inDim;
    }

    if (inStart > 0 && inEnd > inStart) {
      periodType = ReportEngine.PERIOD_CUSTOM;
      customStartMillis = inStart;
      customEndMillis = inEnd;
    } else {
      periodType = ReportSettings.getDefaultPeriod(this);
      long[] range = ReportEngine.periodRange(periodType, anchorMillis);
      customStartMillis = range[0];
      customEndMillis = range[1];
    }

    if (savedInstanceState != null) {
      String savedDim = savedInstanceState.getString("dimension");
      if (savedDim != null && !savedDim.isEmpty()) dimension = savedDim;
      String savedPeriod = savedInstanceState.getString("periodType");
      if (savedPeriod != null && !savedPeriod.isEmpty()) periodType = savedPeriod;
      String savedMode = savedInstanceState.getString("mode");
      if (ReportEngine.MODE_EXPENSE.equals(savedMode)
          || ReportEngine.MODE_INCOME.equals(savedMode)
          || ReportEngine.MODE_BALANCE.equals(savedMode)) {
        mode = savedMode;
      }
      int savedTab = savedInstanceState.getInt("activeTab", activeTab);
      if (savedTab == TAB_RANKING || savedTab == TAB_DAILY_BALANCE) {
        activeTab = savedTab;
      }
      long savedAnchor = savedInstanceState.getLong("anchorMillis", 0L);
      if (savedAnchor > 0L) anchorMillis = savedAnchor;
      long savedStart = savedInstanceState.getLong("customStartMillis", 0L);
      long savedEnd = savedInstanceState.getLong("customEndMillis", 0L);
      if (savedStart > 0L && savedEnd > savedStart) {
        customStartMillis = savedStart;
        customEndMillis = savedEnd;
      }
    }

    LinearLayout root = ui.applyWindow();
    LinearLayout toolbar = ui.toolbar("多维收支报表", this::finish);
    ImageButton settingsBtn = new ImageButton(this);
    settingsBtn.setImageResource(R.drawable.reference_ic_menu_setting);
    settingsBtn.setImageTintList(ColorStateList.valueOf(ui.text));
    settingsBtn.setBackgroundColor(Color.TRANSPARENT);
    settingsBtn.setScaleType(ImageView.ScaleType.CENTER);
    settingsBtn.setContentDescription("设置");
    settingsBtn.setOnClickListener(v -> ReportSettings.show(this, this::reload));
    toolbar.addView(settingsBtn, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(56)));
    root.addView(toolbar);

    ScrollView scroll = new ScrollView(this);
    body = ui.col();
    ui.pad(body, 10, 6, 10, 24);
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    setContentView(root);

    reload();
  }

  @Override
  protected void onSaveInstanceState(Bundle outState) {
    outState.putString("dimension", dimension);
    outState.putString("periodType", periodType);
    outState.putString("mode", mode);
    outState.putInt("activeTab", activeTab);
    outState.putLong("anchorMillis", anchorMillis);
    outState.putLong("customStartMillis", customStartMillis);
    outState.putLong("customEndMillis", customEndMillis);
    super.onSaveInstanceState(outState);
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (!AppearanceSettings.refreshIfChanged(this) && body != null) {
      reload();
    }
  }

  private void reload() {
    body.removeAllViews();

    long startMillis;
    long endMillis;
    if (ReportEngine.PERIOD_CUSTOM.equals(periodType)) {
      startMillis = customStartMillis;
      endMillis = customEndMillis;
    } else {
      long[] range = ReportEngine.periodRange(periodType, anchorMillis);
      startMillis = range[0];
      endMillis = range[1];
    }

    ReportResultHolder holder = new ReportResultHolder(
        ReportEngine.generate(this, dimension, periodType, mode, startMillis, endMillis));
    try (Ledger ledger = new Ledger(this)) {
      categoryLookup = CategoryStore.byId(ledger.getReadableDatabase());
    } catch (Exception ignored) {
      categoryLookup = java.util.Collections.emptyMap();
    }

    buildModeSelector();
    ui.gap(body, 10);
    buildPeriodSelector(startMillis, endMillis);
    ui.gap(body, 10);
    buildDimensionSelector();
    ui.gap(body, 12);
    buildSummaryCard(holder.result);
    ui.gap(body, 12);
    buildTabSwitcher();
    ui.gap(body, 10);

    if (activeTab == TAB_DAILY_BALANCE) {
      buildDailyBalanceList(holder.result);
    } else {
      buildRankedList(holder.result);
    }
  }

  private void buildModeSelector() {
    LinearLayout row = ui.row();
    row.setBackground(ui.shape(ui.surface, 14f));
    ui.pad(row, 8, 2, 8, 2);
    for (int i = 0; i < MODE_KEYS.length; i++) {
      String key = MODE_KEYS[i];
      boolean selected = key.equals(mode);
      LinearLayout tabCol = ui.col();
      tabCol.setGravity(Gravity.CENTER_HORIZONTAL);
      TextView tab = ui.label(MODE_LABELS[i], 14, selected ? ui.accent : ui.muted, selected);
      tab.setGravity(Gravity.CENTER);
      tabCol.addView(tab, new LinearLayout.LayoutParams(-1, ui.dp(38)));
      View indicator = new View(this);
      if (selected) {
        indicator.setBackground(ui.shape(ui.accent, 2f));
      }
      tabCol.addView(indicator, new LinearLayout.LayoutParams(ui.dp(24), ui.dp(3)));
      tabCol.setOnClickListener(v -> {
        if (!key.equals(mode)) {
          mode = key;
          reload();
        }
      });
      row.addView(tabCol, new LinearLayout.LayoutParams(0, -2, 1));
    }
    body.addView(row);
  }

  private void buildPeriodSelector(long startMillis, long endMillis) {
    LinearLayout card = ui.col();
    card.setBackground(ui.shape(ui.surface, 16f));
    ui.pad(card, 12, 10, 12, 10);

    LinearLayout chips = ui.row();
    for (int i = 0; i < PERIOD_KEYS.length; i++) {
      String key = PERIOD_KEYS[i];
      boolean selected = key.equals(periodType);
      TextView chip = ui.label(PERIOD_LABELS[i], 13, selected ? ui.accent : ui.muted, selected);
      chip.setGravity(Gravity.CENTER);
      ui.pad(chip, 6, 0, 6, 0);
      chip.setBackground(ui.shape(selected ? ui.accentSoft : Color.TRANSPARENT, 8f));
      chip.setOnClickListener(v -> {
        if (ReportEngine.PERIOD_CUSTOM.equals(key)) {
          pickCustomRange();
        } else {
          periodType = key;
          reload();
        }
      });
      chips.addView(chip, new LinearLayout.LayoutParams(0, ui.dp(32), 1));
    }
    card.addView(chips);
    ui.gap(card, 8);

    LinearLayout nav = ui.row();
    nav.setGravity(Gravity.CENTER_VERTICAL);
    boolean isCustom = ReportEngine.PERIOD_CUSTOM.equals(periodType);
    if (!isCustom) {
      ImageButton prev = new ImageButton(this);
      prev.setImageResource(R.drawable.reference_ic_arrow_left);
      prev.setImageTintList(ColorStateList.valueOf(ui.text));
      prev.setBackgroundColor(Color.TRANSPARENT);
      prev.setScaleType(ImageView.ScaleType.CENTER);
      prev.setContentDescription("上一周期");
      prev.setOnClickListener(v -> {
        anchorMillis = ReportEngine.shiftAnchor(periodType, anchorMillis, -1);
        reload();
      });
      nav.addView(prev, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(36)));
    }

    TextView rangeText = ui.label(formatRange(startMillis, endMillis), 13, ui.text, true);
    rangeText.setGravity(Gravity.CENTER);
    ui.pad(rangeText, 12, 0, 12, 0);
    rangeText.setBackground(ui.shape(BudgetUiKit.surfaceHighestColor(ui), 18f));
    if (isCustom) {
      rangeText.setOnClickListener(v -> pickCustomRange());
    }
    LinearLayout.LayoutParams rangeLp = new LinearLayout.LayoutParams(0, ui.dp(34), 1);
    rangeLp.leftMargin = ui.dp(6);
    rangeLp.rightMargin = ui.dp(6);
    nav.addView(rangeText, rangeLp);

    if (!isCustom) {
      ImageButton next = new ImageButton(this);
      next.setImageResource(R.drawable.reference_ic_arrow_right);
      next.setImageTintList(ColorStateList.valueOf(ui.text));
      next.setBackgroundColor(Color.TRANSPARENT);
      next.setScaleType(ImageView.ScaleType.CENTER);
      next.setContentDescription("下一周期");
      next.setOnClickListener(v -> {
        anchorMillis = ReportEngine.shiftAnchor(periodType, anchorMillis, 1);
        reload();
      });
      nav.addView(next, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(36)));
    }

    card.addView(nav);
    body.addView(card);
  }

  private void buildDimensionSelector() {
    HorizontalScrollView scroll = new HorizontalScrollView(this);
    scroll.setHorizontalScrollBarEnabled(false);
    LinearLayout row = ui.row();
    for (int i = 0; i < DIM_KEYS.length; i++) {
      String key = DIM_KEYS[i];
      boolean selected = key.equals(dimension);
      TextView chip = ui.label(DIM_LABELS[i], 13, selected ? ui.accent : ui.text, selected);
      chip.setGravity(Gravity.CENTER);
      ui.pad(chip, 14, 0, 14, 0);
      GradientDrawable bg = ui.shape(selected ? ui.accentSoft : ui.surface, 8f);
      if (!selected) {
        bg.setStroke(ui.dp(1), BudgetUiKit.outlineVariantColor(ui));
      }
      chip.setBackground(bg);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, ui.dp(32));
      if (i > 0) lp.leftMargin = ui.dp(8);
      chip.setOnClickListener(v -> {
        if (!key.equals(dimension)) {
          dimension = key;
          reload();
        }
      });
      row.addView(chip, lp);
    }
    scroll.addView(row);
    body.addView(scroll);
  }

  private void buildSummaryCard(ReportEngine.ReportResult result) {
    LinearLayout card = ui.col();
    card.setBackground(ui.shape(ui.surface, 16f));
    ui.pad(card, 16, 14, 16, 14);

    int expColor = BudgetUiKit.errorColor(ui);
    int incColor = BudgetUiKit.okColor(ui);

    LinearLayout cols = ui.row();
    cols.addView(metricColumn("总支出", "¥" + money(result.totalExpense), expColor),
        new LinearLayout.LayoutParams(0, -2, 1));
    cols.addView(metricColumn("总收入", "¥" + money(result.totalIncome), incColor),
        new LinearLayout.LayoutParams(0, -2, 1));
    String netPrefix = result.totalNet.signum() > 0 ? "+" : (result.totalNet.signum() < 0 ? "-" : "");
    int netColor = result.totalNet.signum() >= 0 ? incColor : expColor;
    cols.addView(metricColumn("净结余", netPrefix + "¥" + money(result.totalNet.abs()), netColor),
        new LinearLayout.LayoutParams(0, -2, 1));
    card.addView(cols);

    ui.gap(card, 8);
    TextView countView = ui.label("共 " + result.totalCount + " 笔交易  ·  " + BillAccounting.POLICY_NOTE, 11, ui.muted, false);
    card.addView(countView);
    body.addView(card);
  }

  private LinearLayout metricColumn(String title, String value, int valueColor) {
    LinearLayout col = ui.col();
    col.setGravity(Gravity.CENTER_HORIZONTAL);
    col.addView(ui.label(title, 12, ui.muted, false));
    ui.gap(col, 4);
    TextView val = ui.label(value, 15, valueColor, true);
    val.setSingleLine(true);
    val.setEllipsize(TextUtils.TruncateAt.END);
    col.addView(val);
    return col;
  }

  private void buildTabSwitcher() {
    LinearLayout row = ui.row();
    row.setBackground(ui.shape(ui.surface, 12f));
    ui.pad(row, 8, 2, 8, 2);

    String[] labels = {"分类排行", "日收支差"};
    for (int i = 0; i < labels.length; i++) {
      final int tabIndex = i;
      boolean selected = activeTab == tabIndex;
      LinearLayout tabCol = ui.col();
      tabCol.setGravity(Gravity.CENTER_HORIZONTAL);
      TextView tab = ui.label(labels[i], 13, selected ? ui.accent : ui.muted, selected);
      tab.setGravity(Gravity.CENTER);
      tabCol.addView(tab, new LinearLayout.LayoutParams(-1, ui.dp(36)));
      View indicator = new View(this);
      if (selected) {
        indicator.setBackground(ui.shape(ui.accent, 2f));
      }
      tabCol.addView(indicator, new LinearLayout.LayoutParams(ui.dp(24), ui.dp(3)));
      tabCol.setOnClickListener(v -> {
        if (activeTab != tabIndex) {
          activeTab = tabIndex;
          reload();
        }
      });
      row.addView(tabCol, new LinearLayout.LayoutParams(0, -2, 1));
    }
    body.addView(row);
  }

  private void addLottieEmptyState(String tipText) {
    LinearLayout empty = ui.col();
    empty.setGravity(Gravity.CENTER);
    ui.pad(empty, 16, 40, 16, 28);
    LottieAnimationView lottie = new LottieAnimationView(this);
    lottie.setAnimation("reference_dragon.json");
    lottie.setRepeatCount(LottieDrawable.INFINITE);
    lottie.playAnimation();
    empty.addView(lottie, new LinearLayout.LayoutParams(ui.dp(150), ui.dp(150)));
    ui.gap(empty, 12);
    TextView tip = ui.label(tipText, 13, BudgetUiKit.outlineColor(ui), false);
    tip.setGravity(Gravity.CENTER);
    empty.addView(tip);
    body.addView(empty, new LinearLayout.LayoutParams(-1, -2));
  }

  private int resolveDimensionIcon(ReportEngine.BreakdownEntry entry) {
    boolean income = ReportEngine.MODE_INCOME.equals(mode);
    if (ReportEngine.DIM_CATEGORY.equals(dimension)) {
      return CategoryStore.iconResource(categoryLookup, entry.key, income);
    }
    if (ReportEngine.DIM_PARENT_CATEGORY.equals(dimension)) {
      for (CategoryStore.Category c : categoryLookup.values()) {
        if (c.name.equals(entry.label) || c.id.equals(entry.key)) {
          return CategoryStore.iconResource(categoryLookup, c.id, income);
        }
      }
      return ReferenceCategoryIcon.resource(entry.key, entry.label, income);
    }
    if (ReportEngine.DIM_ACCOUNT.equals(dimension)) {
      return R.drawable.reference_ic_account_outline;
    }
    return R.drawable.reference_ic_chart_outline;
  }

  private void buildRankedList(ReportEngine.ReportResult result) {
    int limit = ReportSettings.getRankingLimit(this);
    List<ReportEngine.BreakdownEntry> entries = result.topEntries(limit);
    if (entries.isEmpty()) {
      addLottieEmptyState("当前条件下暂无收支数据");
      return;
    }

    int incColor = BudgetUiKit.okColor(ui);
    int expColor = BudgetUiKit.errorColor(ui);

    if (!ReportEngine.MODE_BALANCE.equals(mode)) {
      LinearLayout chartCard = ui.col();
      chartCard.setBackground(ui.shape(ui.surface, 16f));
      chartCard.setGravity(Gravity.CENTER);
      ui.pad(chartCard, 12, 12, 12, 12);
      int chartColor = ReportEngine.MODE_INCOME.equals(mode) ? incColor : expColor;
      String centerLabel = ReportEngine.MODE_INCOME.equals(mode) ? "总收入" : "总支出";
      ReportChart ring = new ReportChart(this, result.toStatistics(), chartColor, ui.text, centerLabel);
      chartCard.addView(ring, new LinearLayout.LayoutParams(ui.dp(150), ui.dp(150)));
      body.addView(chartCard);
      ui.gap(body, 10);
    }

    int barColor = ui.accent;
    int trackColor = BudgetUiKit.trackColor(ui);

    for (int i = 0; i < entries.size(); i++) {
      ReportEngine.BreakdownEntry entry = entries.get(i);
      int segMode = entries.size() == 1 ? 3 : (i == 0 ? 0 : (i == entries.size() - 1 ? 2 : 1));

      LinearLayout item = ui.col();
      item.setBackground(ui.segmentedShape(ui.surface, segMode));
      ui.pad(item, 12, 12, 12, 8);

      LinearLayout mainRow = ui.row();
      mainRow.setGravity(Gravity.CENTER_VERTICAL);
      View iconCircle = BudgetUiKit.makeCircleIcon(
          this, resolveDimensionIcon(entry), BudgetUiKit.resolveIconColor(i), ui);
      LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28));
      ilp.rightMargin = ui.dp(12);
      mainRow.addView(iconCircle, ilp);

      LinearLayout contentCol = ui.col();
      LinearLayout topRow = ui.row();
      topRow.setGravity(Gravity.CENTER_VERTICAL);

      TextView title = ui.label(entry.label, 14, ui.text, true);
      title.setSingleLine(true);
      title.setEllipsize(TextUtils.TruncateAt.END);
      topRow.addView(title);

      TextView countTv = ui.label(entry.count + " 笔", 11, ui.muted, false);
      ui.pad(countTv, 8, 0, 8, 0);
      topRow.addView(countTv, new LinearLayout.LayoutParams(0, -2, 1));

      String amtText = (entry.amount.signum() < 0 ? "-¥" : "¥") + money(entry.amount.abs());
      int amtColor = ReportEngine.MODE_BALANCE.equals(mode)
          ? (entry.amount.signum() >= 0 ? incColor : expColor)
          : (ReportEngine.MODE_INCOME.equals(mode) ? incColor : ui.text);
      topRow.addView(ui.label(amtText, 14, amtColor, true));
      contentCol.addView(topRow);

      ui.gap(contentCol, 6);
      LinearLayout progressRow = ui.row();
      progressRow.setGravity(Gravity.CENTER_VERTICAL);
      LinearLayout track = ui.row();
      track.setBackground(ui.shape(trackColor, 3f));
      float ratio = Math.max(0f, Math.min(1f, entry.percentage / 100f));
      View fill = new View(this);
      fill.setBackground(ui.shape(barColor, 3f));
      track.addView(fill, new LinearLayout.LayoutParams(0, ui.dp(4), Math.max(0.01f, ratio)));
      if (ratio < 1f) {
        track.addView(new View(this), new LinearLayout.LayoutParams(0, ui.dp(4), Math.max(0f, 1f - ratio)));
      }
      progressRow.addView(track, new LinearLayout.LayoutParams(0, ui.dp(4), 1));

      TextView pctTv = ui.label(
          String.format(Locale.CHINA, "%.1f%%", entry.percentage), 12, ui.muted, false);
      pctTv.setGravity(Gravity.END);
      pctTv.setMinWidth(ui.dp(52));
      progressRow.addView(pctTv);

      contentCol.addView(progressRow);
      mainRow.addView(contentCol, new LinearLayout.LayoutParams(0, -2, 1));
      item.addView(mainRow);

      body.addView(item);
      if (i < entries.size() - 1) ui.gap(body, 2);
    }
  }

  private void buildDailyBalanceList(ReportEngine.ReportResult result) {
    boolean showZero = ReportSettings.isShowZeroBalanceDays(this);
    java.util.ArrayList<ReportEngine.DailyBalance> visible = new java.util.ArrayList<>();
    for (ReportEngine.DailyBalance d : result.dailyBalances) {
      if (showZero || d.count > 0 || d.income.signum() != 0 || d.expense.signum() != 0) {
        visible.add(d);
      }
    }

    if (visible.isEmpty()) {
      addLottieEmptyState("当前周期暂无每日收支记录");
      return;
    }

    int incColor = BudgetUiKit.okColor(ui);
    int expColor = BudgetUiKit.errorColor(ui);

    // Show newest days first for quick inspection
    for (int i = visible.size() - 1; i >= 0; i--) {
      ReportEngine.DailyBalance day = visible.get(i);
      int pos = visible.size() - 1 - i;
      int segMode = visible.size() == 1 ? 3 : (pos == 0 ? 0 : (pos == visible.size() - 1 ? 2 : 1));

      LinearLayout item = ui.col();
      item.setBackground(ui.segmentedShape(ui.surface, segMode));
      ui.pad(item, 14, 12, 14, 12);

      LinearLayout topRow = ui.row();
      topRow.addView(ui.label(day.dateLabel, 14, ui.text, true),
          new LinearLayout.LayoutParams(0, -2, 1));
      String netPrefix = day.net.signum() > 0 ? "+" : (day.net.signum() < 0 ? "-" : "");
      int netColor = day.net.signum() > 0 ? incColor : (day.net.signum() < 0 ? expColor : ui.muted);
      topRow.addView(ui.label("差 " + netPrefix + "¥" + money(day.net.abs()), 14, netColor, true));
      item.addView(topRow);

      ui.gap(item, 4);
      LinearLayout subRow = ui.row();
      subRow.addView(ui.label(day.count + " 笔", 12, ui.muted, false),
          new LinearLayout.LayoutParams(0, -2, 1));
      TextView inc = ui.label("收 ¥" + money(day.income), 12, incColor, false);
      ui.pad(inc, 0, 0, 12, 0);
      subRow.addView(inc);
      subRow.addView(ui.label("支 ¥" + money(day.expense), 12, expColor, false));
      item.addView(subRow);

      body.addView(item);
      if (i > 0) ui.gap(body, 2);
    }
  }

  private void pickCustomRange() {
    Calendar startCal = Calendar.getInstance();
    startCal.setTimeInMillis(customStartMillis > 0 ? customStartMillis : System.currentTimeMillis());
    DatePickerDialog startPicker = new DatePickerDialog(
        this,
        (view, year, month, dayOfMonth) -> {
          Calendar chosenStart = Calendar.getInstance();
          chosenStart.set(year, month, dayOfMonth, 0, 0, 0);
          chosenStart.set(Calendar.MILLISECOND, 0);

          Calendar endCal = Calendar.getInstance();
          endCal.setTimeInMillis(Math.max(chosenStart.getTimeInMillis(), customEndMillis - 1L));
          DatePickerDialog endPicker = new DatePickerDialog(
              this,
              (v2, ey, em, ed) -> {
                Calendar chosenEnd = Calendar.getInstance();
                chosenEnd.set(ey, em, ed, 0, 0, 0);
                chosenEnd.set(Calendar.MILLISECOND, 0);
                chosenEnd.add(Calendar.DAY_OF_MONTH, 1);
                if (chosenEnd.getTimeInMillis() <= chosenStart.getTimeInMillis()) {
                  chosenEnd = (Calendar) chosenStart.clone();
                  chosenEnd.add(Calendar.DAY_OF_MONTH, 1);
                }
                customStartMillis = chosenStart.getTimeInMillis();
                customEndMillis = chosenEnd.getTimeInMillis();
                periodType = ReportEngine.PERIOD_CUSTOM;
                reload();
              },
              endCal.get(Calendar.YEAR),
              endCal.get(Calendar.MONTH),
              endCal.get(Calendar.DAY_OF_MONTH));
          endPicker.setTitle("选择结束日期");
          endPicker.show();
        },
        startCal.get(Calendar.YEAR),
        startCal.get(Calendar.MONTH),
        startCal.get(Calendar.DAY_OF_MONTH));
    startPicker.setTitle("选择开始日期");
    startPicker.show();
  }

  private static String formatRange(long startMillis, long endMillis) {
    SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
    long inclusiveEnd = Math.max(startMillis, endMillis - 1L);
    return fmt.format(new Date(startMillis)) + " ~ " + fmt.format(new Date(inclusiveEnd));
  }

  private static String money(BigDecimal n) {
    return n.setScale(2, RoundingMode.HALF_UP).toPlainString();
  }

  private static final class ReportResultHolder {
    final ReportEngine.ReportResult result;
    ReportResultHolder(ReportEngine.ReportResult result) {
      this.result = result;
    }
  }
}
