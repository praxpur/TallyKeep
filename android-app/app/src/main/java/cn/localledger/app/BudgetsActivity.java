package cn.localledger.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Aligned budget & goal management screen mirroring 小星记账's BudgetActivity
 * (3 direction tabs, period filter chips, pace-marked budget cards, detail,
 * full settings/edit form, and same-period quota transfer).
 */
public final class BudgetsActivity extends Activity {
  private enum Screen {
    LIST,
    DETAIL,
    CREATE,
    EDIT,
    TRANSFER
  }

  private FrameLayout container;
  private SettingsUi ui;

  private String selectedMonth = YearMonth.now().toString();
  private String selectedKind = BudgetStore.KIND_EXPENSES;
  private String selectedPeriod = "all";
  private boolean showHidden = false;

  private Screen currentScreen = Screen.LIST;
  private String activeBudgetId;
  private BudgetStore.Budget editingBudget;
  private BudgetStore.Budget transferFromBudget;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);

    String extraMonth = getIntent().getStringExtra("month");
    if (extraMonth != null && !extraMonth.trim().isEmpty()) {
      try {
        selectedMonth = BudgetStore.month(extraMonth.trim());
      } catch (Exception ignored) {
      }
    }
    String extraTab = getIntent().getStringExtra("tab");
    if (BudgetStore.KIND_EXPENSES.equals(extraTab)
        || BudgetStore.KIND_INCOME.equals(extraTab)
        || BudgetStore.KIND_BALANCE.equals(extraTab)) {
      selectedKind = extraTab;
    }
    String extraId = getIntent().getStringExtra("budget_id");
    if (extraId != null && !extraId.trim().isEmpty()) {
      activeBudgetId = extraId.trim();
      currentScreen = Screen.DETAIL;
    } else if (getIntent().getBooleanExtra("create", false)) {
      currentScreen = Screen.CREATE;
    }

    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();
    setContentView(root);
    container = new FrameLayout(this);
    root.addView(container, new LinearLayout.LayoutParams(-1, 0, 1f));
    renderCurrentScreen();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (ui != null) renderCurrentScreen();
  }

  @SuppressWarnings("deprecation")
  @Override
  public void onBackPressed() {
    if (currentScreen == Screen.TRANSFER || currentScreen == Screen.EDIT) {
      if (activeBudgetId != null) {
        currentScreen = Screen.DETAIL;
        renderCurrentScreen();
        return;
      }
    }
    if (currentScreen != Screen.LIST) {
      currentScreen = Screen.LIST;
      activeBudgetId = null;
      editingBudget = null;
      transferFromBudget = null;
      renderCurrentScreen();
      return;
    }
    super.onBackPressed();
  }

  private void refresh() {
    renderCurrentScreen();
  }

  private void renderCurrentScreen() {
    container.removeAllViews();
    View next;
    if (currentScreen == Screen.CREATE) {
      next =
          BudgetEditScreen.build(
              this,
              ui,
              selectedMonth,
              selectedKind,
              null,
              new BudgetEditScreen.Listener() {
                @Override
                public void onSaved(String budgetId) {
                  activeBudgetId = budgetId;
                  try (Ledger ledger = new Ledger(BudgetsActivity.this)) {
                    BudgetStore.Budget created =
                        BudgetStore.read(ledger.getReadableDatabase(), budgetId);
                    selectedKind = created.kind;
                    selectedMonth = created.month;
                  } catch (Exception ignored) {
                  }
                  currentScreen = Screen.DETAIL;
                  renderCurrentScreen();
                }

                @Override
                public void onDeleted() {
                  currentScreen = Screen.LIST;
                  renderCurrentScreen();
                }

                @Override
                public void onBack() {
                  currentScreen = Screen.LIST;
                  renderCurrentScreen();
                }
              });
    } else if (currentScreen == Screen.EDIT && editingBudget != null) {
      next =
          BudgetEditScreen.build(
              this,
              ui,
              editingBudget.month,
              editingBudget.kind,
              editingBudget,
              new BudgetEditScreen.Listener() {
                @Override
                public void onSaved(String budgetId) {
                  activeBudgetId = budgetId;
                  currentScreen = Screen.DETAIL;
                  renderCurrentScreen();
                }

                @Override
                public void onDeleted() {
                  activeBudgetId = null;
                  editingBudget = null;
                  currentScreen = Screen.LIST;
                  renderCurrentScreen();
                }

                @Override
                public void onBack() {
                  currentScreen = activeBudgetId != null ? Screen.DETAIL : Screen.LIST;
                  renderCurrentScreen();
                }
              });
    } else if (currentScreen == Screen.TRANSFER && transferFromBudget != null) {
      next =
          BudgetTransferScreen.build(
              this,
              ui,
              transferFromBudget,
              new BudgetTransferScreen.Listener() {
                @Override
                public void onTransferred() {
                  currentScreen = activeBudgetId != null ? Screen.DETAIL : Screen.LIST;
                  renderCurrentScreen();
                }

                @Override
                public void onBack() {
                  currentScreen = activeBudgetId != null ? Screen.DETAIL : Screen.LIST;
                  renderCurrentScreen();
                }
              });
    } else if (currentScreen == Screen.DETAIL && activeBudgetId != null) {
      next =
          BudgetDetailScreen.build(
              this,
              ui,
              activeBudgetId,
              new BudgetDetailScreen.Listener() {
                @Override
                public void onEdit(BudgetStore.Budget budget) {
                  editingBudget = budget;
                  currentScreen = Screen.EDIT;
                  renderCurrentScreen();
                }

                @Override
                public void onTransfer(BudgetStore.Budget budget) {
                  transferFromBudget = budget;
                  currentScreen = Screen.TRANSFER;
                  renderCurrentScreen();
                }

                @Override
                public void onRefreshRequested() {
                  renderCurrentScreen();
                }

                @Override
                public void onBack() {
                  activeBudgetId = null;
                  currentScreen = Screen.LIST;
                  renderCurrentScreen();
                }
              });
    } else {
      currentScreen = Screen.LIST;
      next = buildListScreen();
    }
    container.addView(next, new FrameLayout.LayoutParams(-1, -1));
  }

  private View buildListScreen() {
    FrameLayout frame = new FrameLayout(this);
    frame.setBackgroundColor(ui.background);

    LinearLayout root = ui.col();
    frame.addView(root, new FrameLayout.LayoutParams(-1, -1));

    // 1. Toolbar with Help + Hidden toggle
    root.addView(buildListToolbar());

    // 2. 3 Direction Tabs (支出预算 | 收入目标 | 结余目标)
    root.addView(buildDirectionTabs());

    // 3. Scrollable period filter chips + month stepper + cards
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    LinearLayout body = ui.col();
    ui.pad(body, 10, 8, 10, 88);
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

    body.addView(buildPeriodFilterRow());
    ui.gap(body, 8);
    body.addView(buildMonthStepper());

    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      if (YearMonth.now().toString().equals(selectedMonth)) {
        try {
          BudgetRollover.applyIfNeeded(this, db, selectedMonth);
        } catch (Exception ignored) {
        }
      }
      BigDecimal legacyAmount = BudgetStore.legacyMonthlyBudget(db, selectedMonth);
      if (legacyAmount != null) {
        ui.gap(body, 8);
        body.addView(buildLegacyBanner(legacyAmount));
      }

      List<BudgetStore.Budget> items =
          BudgetStore.listFiltered(db, selectedMonth, selectedKind, selectedPeriod, showHidden);
      Map<String, String> accountNames = BudgetStore.accountNames(db);

      if (items.isEmpty()) {
        ui.gap(body, 120);
        body.addView(buildEmptyState());
      } else {
        ui.gap(body, 8);
        body.addView(buildOverviewStrip(items));
        ui.gap(body, 8);
        for (int i = 0; i < items.size(); i++) {
          BudgetStore.Budget b = items.get(i);
          int segMode = items.size() == 1 ? 3 : (i == 0 ? 0 : (i == items.size() - 1 ? 2 : 1));
          body.addView(buildBudgetCard(b, accountNames, segMode));
          if (i < items.size() - 1) ui.gap(body, 2);
        }
      }
    } catch (Exception e) {
      ui.gap(body, 16);
      body.addView(
          ui.label("读取预算失败：" + e.getMessage(), 14, BudgetUiKit.errorColor(ui), false));
    }

    // 4. ExtendedFloatingActionButton ("创建预算目标") — Xiaoxing M3 primaryContainer tokens
    ExtendedFloatingActionButton fab = new ExtendedFloatingActionButton(this);
    fab.setText("创建预算目标");
    fab.setIconResource(R.drawable.reference_ic_action_add);
    int fabContainer = BudgetUiKit.fabContainerColor(ui);
    int fabContent = BudgetUiKit.fabContentColor(ui);
    fab.setBackgroundTintList(ColorStateList.valueOf(fabContainer));
    fab.setIconTint(ColorStateList.valueOf(fabContent));
    fab.setTextColor(fabContent);
    fab.setRippleColor(ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)));
    fab.setOnClickListener(
        v -> {
          currentScreen = Screen.CREATE;
          renderCurrentScreen();
        });
    FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(-2, -2);
    flp.gravity = Gravity.BOTTOM | Gravity.END;
    flp.rightMargin = ui.dp(16);
    flp.bottomMargin = ui.dp(16);
    frame.addView(fab, flp);

    return frame;
  }

  private LinearLayout buildListToolbar() {
    LinearLayout bar = ui.row();
    bar.setMinimumHeight(ui.dp(56));
    bar.setGravity(Gravity.CENTER_VERTICAL);
    ui.pad(bar, 4, 4, 8, 4);

    ImageView back = new ImageView(this);
    back.setImageResource(R.drawable.setting_ref_ic_action_back);
    back.setImageTintList(ColorStateList.valueOf(ui.text));
    back.setContentDescription("返回");
    int bp = ui.dp(12);
    back.setPadding(bp, bp, bp, bp);
    back.setOnClickListener(v -> finish());
    bar.addView(back, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));

    TextView title = ui.label(showHidden ? "预算与目标（含隐藏）" : "预算与目标", 18, ui.text, false);
    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
    tlp.leftMargin = ui.dp(8);
    bar.addView(title, tlp);

    ImageView rolloverBtn = new ImageView(this);
    rolloverBtn.setImageResource(R.drawable.reference_ic_menu_cycle);
    rolloverBtn.setImageTintList(
        ColorStateList.valueOf(
            BudgetRollover.isAutoRolloverEnabled(this) ? ui.accent : ui.text));
    rolloverBtn.setContentDescription("自动结转设置");
    rolloverBtn.setPadding(bp, bp, bp, bp);
    rolloverBtn.setOnClickListener(v -> BudgetRollover.showSettings(this, this::refresh));
    bar.addView(rolloverBtn, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(48)));

    ImageView infoBtn = new ImageView(this);
    infoBtn.setImageResource(R.drawable.budget_ic_info);
    infoBtn.setImageTintList(ColorStateList.valueOf(ui.text));
    infoBtn.setContentDescription("预算说明");
    infoBtn.setPadding(bp, bp, bp, bp);
    infoBtn.setOnClickListener(v -> BudgetUiKit.showHelpDialog(this));
    bar.addView(infoBtn, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(48)));

    ImageView hideToggleBtn = new ImageView(this);
    hideToggleBtn.setImageResource(
        showHidden ? R.drawable.budget_ic_eye_on : R.drawable.budget_ic_eye_off);
    hideToggleBtn.setImageTintList(ColorStateList.valueOf(showHidden ? ui.accent : ui.text));
    hideToggleBtn.setContentDescription("隐藏项");
    hideToggleBtn.setPadding(bp, bp, bp, bp);
    hideToggleBtn.setOnClickListener(
        v -> {
          showHidden = !showHidden;
          Toast.makeText(
                  this, showHidden ? "已显示隐藏项" : "已隐藏「隐藏」状态的预算", Toast.LENGTH_SHORT)
              .show();
          renderCurrentScreen();
        });
    bar.addView(hideToggleBtn, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(48)));
    return bar;
  }

  private View buildDirectionTabs() {
    LinearLayout wrapper = ui.col();
    LinearLayout strip = ui.row();
    strip.setGravity(Gravity.CENTER_VERTICAL);

    String[] kinds = {
      BudgetStore.KIND_EXPENSES, BudgetStore.KIND_INCOME, BudgetStore.KIND_BALANCE
    };
    for (int i = 0; i < kinds.length; i++) {
      String k = kinds[i];
      boolean active = k.equals(selectedKind);
      LinearLayout tab = ui.col();
      tab.setGravity(Gravity.CENTER_HORIZONTAL);
      tab.setMinimumHeight(ui.dp(44));

      TextView tv = ui.label(BudgetStore.kindName(k), 14, active ? ui.accent : ui.muted, active);
      tv.setGravity(Gravity.CENTER);
      LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(-2, 0, 1f);
      tab.addView(tv, tvLp);

      View indicator = new View(this);
      indicator.setBackground(
          BudgetUiKit.pillBg(active ? ui.accent : 0x00000000, ui.dp(2)));
      LinearLayout.LayoutParams indLp = new LinearLayout.LayoutParams(ui.dp(28), ui.dp(3));
      tab.addView(indicator, indLp);

      tab.setOnClickListener(
          v -> {
            if (!selectedKind.equals(k)) {
              selectedKind = k;
              renderCurrentScreen();
            }
          });
      strip.addView(tab, new LinearLayout.LayoutParams(0, ui.dp(44), 1f));
    }
    wrapper.addView(strip);

    View divider = new View(this);
    divider.setBackgroundColor(BudgetUiKit.outlineVariantColor(ui));
    wrapper.addView(divider, new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.5f))));
    return wrapper;
  }

  private View buildPeriodFilterRow() {
    HorizontalScrollView hsv = new HorizontalScrollView(this);
    hsv.setHorizontalScrollBarEnabled(false);
    LinearLayout row = ui.row();
    ui.pad(row, 2, 2, 2, 2);
    hsv.addView(row);

    String[] codes = {
      "all",
      BudgetStore.PERIOD_MONTH,
      BudgetStore.PERIOD_YEAR,
      BudgetStore.PERIOD_WEEK,
      BudgetStore.PERIOD_CUSTOM
    };
    String[] labels = {
      "全部",
      BudgetStore.periodLabel(BudgetStore.PERIOD_MONTH, selectedKind),
      BudgetStore.periodLabel(BudgetStore.PERIOD_YEAR, selectedKind),
      BudgetStore.periodLabel(BudgetStore.PERIOD_WEEK, selectedKind),
      "自定义"
    };

    for (int i = 0; i < codes.length; i++) {
      String code = codes[i];
      boolean checked = code.equals(selectedPeriod);
      MaterialButton chip =
          new MaterialButton(
              this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
      chip.setText(labels[i]);
      chip.setTextSize(13f);
      chip.setCornerRadius(ui.dp(8));
      chip.setInsetTop(0);
      chip.setInsetBottom(0);
      chip.setMinimumHeight(ui.dp(32));
      chip.setMinHeight(ui.dp(32));
      chip.setMinWidth(0);
      chip.setPadding(ui.dp(12), 0, ui.dp(12), 0);
      chip.setBackgroundTintList(
          ColorStateList.valueOf(checked ? ui.accentSoft : BudgetUiKit.cardSurface(ui)));
      chip.setStrokeColor(
          ColorStateList.valueOf(checked ? ui.accent : BudgetUiKit.outlineVariantColor(ui)));
      chip.setStrokeWidth(ui.dp(1));
      chip.setRippleColor(ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)));
      chip.setTextColor(checked ? ui.accent : ui.text);
      chip.setOnClickListener(
          v -> {
            selectedPeriod = code;
            renderCurrentScreen();
          });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, ui.dp(32));
      if (i < codes.length - 1) lp.rightMargin = ui.dp(8);
      row.addView(chip, lp);
    }
    return hsv;
  }

  private View buildMonthStepper() {
    LinearLayout bar = ui.row();
    bar.setGravity(Gravity.CENTER_VERTICAL);
    bar.setMinimumHeight(ui.dp(46));
    bar.setBackground(ui.segmentedShape(BudgetUiKit.cardSurface(ui), 3));
    ui.pad(bar, 10, 4, 10, 4);

    ImageView prev = new ImageView(this);
    prev.setImageResource(R.drawable.reference_ic_arrow_left);
    prev.setImageTintList(ColorStateList.valueOf(ui.text));
    prev.setContentDescription("上个月");
    int p = ui.dp(8);
    prev.setPadding(p, p, p, p);
    prev.setOnClickListener(
        v -> {
          selectedMonth = YearMonth.parse(selectedMonth).minusMonths(1).toString();
          renderCurrentScreen();
        });
    bar.addView(prev, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)));

    YearMonth ym = YearMonth.parse(selectedMonth);
    String label = String.format(Locale.CHINA, "%d年%d月", ym.getYear(), ym.getMonthValue());
    TextView center = ui.label(label, 15, ui.text, true);
    center.setGravity(Gravity.CENTER);
    center.setOnClickListener(v -> pickMonthDialog());
    bar.addView(center, new LinearLayout.LayoutParams(0, -2, 1f));

    ImageView next = new ImageView(this);
    next.setImageResource(R.drawable.reference_ic_arrow_right);
    next.setImageTintList(ColorStateList.valueOf(ui.text));
    next.setContentDescription("下个月");
    next.setPadding(p, p, p, p);
    next.setOnClickListener(
        v -> {
          selectedMonth = YearMonth.parse(selectedMonth).plusMonths(1).toString();
          renderCurrentScreen();
        });
    bar.addView(next, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)));
    return bar;
  }

  private View buildLegacyBanner(BigDecimal legacyAmount) {
    LinearLayout card = ui.row();
    card.setGravity(Gravity.CENTER_VERTICAL);
    card.setBackground(ui.segmentedShape(ui.accentSoft, 3));
    ui.pad(card, 14, 10, 12, 10);

    LinearLayout info = ui.col();
    info.addView(
        ui.label(
            "发现旧版月度总预算 " + BudgetUiKit.signedYuan(legacyAmount), 13, ui.text, true));
    info.addView(ui.label("可迁移为新版支出预算，保留统计并支持首页与明细", 11, ui.muted, false));
    card.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

    MaterialButton migrateBtn = new MaterialButton(this);
    migrateBtn.setText("迁移");
    migrateBtn.setTextSize(12f);
    migrateBtn.setCornerRadius(ui.dp(16));
    migrateBtn.setInsetTop(0);
    migrateBtn.setInsetBottom(0);
    migrateBtn.setMinimumHeight(ui.dp(32));
    migrateBtn.setMinHeight(ui.dp(32));
    migrateBtn.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    migrateBtn.setTextColor(BudgetUiKit.onPrimaryColor(ui));
    migrateBtn.setRippleColor(ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)));
    migrateBtn.setOnClickListener(
        v -> {
          try {
            String newId = BudgetStore.migrateLegacyMonthlyBudget(this, selectedMonth);
            Toast.makeText(this, "已迁移为新版支出预算", Toast.LENGTH_SHORT).show();
            selectedKind = BudgetStore.KIND_EXPENSES;
            activeBudgetId = newId;
            currentScreen = Screen.DETAIL;
            renderCurrentScreen();
          } catch (Exception e) {
            Toast.makeText(this, "迁移失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
          }
        });
    card.addView(migrateBtn);
    return card;
  }

  private View buildOverviewStrip(List<BudgetStore.Budget> items) {
    BigDecimal sumGoal = BigDecimal.ZERO;
    BigDecimal sumActual = BigDecimal.ZERO;
    for (BudgetStore.Budget b : items) {
      sumGoal = sumGoal.add(b.goal());
      sumActual = sumActual.add(b.actual());
    }
    BigDecimal sumRem = sumGoal.subtract(sumActual);

    LinearLayout strip = ui.row();
    strip.setBackground(ui.segmentedShape(BudgetUiKit.surfaceVariant(ui), 3));
    ui.pad(strip, 14, 10, 14, 10);
    String kindShort =
        BudgetStore.KIND_EXPENSES.equals(selectedKind)
            ? "预算"
            : BudgetStore.KIND_INCOME.equals(selectedKind) ? "目标" : "结余目标";
    String text =
        items.size()
            + " 项"
            + kindShort
            + " · 总额 "
            + BudgetUiKit.signedYuan(sumGoal)
            + " · "
            + (BudgetStore.KIND_EXPENSES.equals(selectedKind) ? "剩余 " : "差额 ")
            + BudgetUiKit.signedYuan(sumRem);
    strip.addView(ui.label(text, 12, ui.muted, false));
    return strip;
  }

  private View buildBudgetCard(BudgetStore.Budget b, Map<String, String> accountNames) {
    return buildBudgetCard(b, accountNames, 3);
  }

  private View buildBudgetCard(
      BudgetStore.Budget b, Map<String, String> accountNames, int segMode) {
    LinearLayout card = ui.col();
    card.setBackground(ui.segmentedShape(BudgetUiKit.cardSurface(ui), segMode));
    ui.pad(card, 16, 14, 16, 14);

    // Top row: Icon (28dp circle per budget_list_item.xml) | Name + Period/Scope | Status + Remaining
    LinearLayout top = ui.row();
    top.setGravity(Gravity.CENTER_VERTICAL);

    Map<String, CategoryStore.Category> categoryMap = BudgetUiKit.loadCategoryMap(this);
    int iconColor = BudgetUiKit.resolveIconColor(b, ui);
    ImageView iv =
        BudgetUiKit.makeCircleIcon(
            this, ui, BudgetUiKit.resolveIconRes(categoryMap, b), iconColor, 28, 5);
    top.addView(iv, new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)));

    LinearLayout mid = ui.col();
    LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, -2, 1f);
    mlp.leftMargin = ui.dp(12);
    mlp.rightMargin = ui.dp(8);

    LinearLayout nameRow = ui.row();
    nameRow.setGravity(Gravity.CENTER_VERTICAL);
    String nameText = b.name + (b.hidden ? " [已隐藏]" : "");
    nameRow.addView(ui.label(nameText, 15, ui.text, true));
    if (b.showHome) {
      ImageView homeIcon = new ImageView(this);
      homeIcon.setImageResource(R.drawable.reference_ic_home);
      homeIcon.setImageTintList(ColorStateList.valueOf(ui.accent));
      LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ui.dp(13), ui.dp(13));
      hlp.leftMargin = ui.dp(5);
      nameRow.addView(homeIcon, hlp);
    }
    mid.addView(nameRow);

    BudgetStore.PeriodRange range = b.periodRange();
    String meta =
        BudgetStore.periodLabel(b.periodType, b.kind)
            + " · "
            + range.formatRange(false)
            + " · "
            + b.scopeWithLookups(categoryMap, accountNames);
    mid.addView(ui.label(meta, 11, ui.muted, false));
    top.addView(mid, mlp);

    LinearLayout rightCol = ui.col();
    rightCol.setGravity(Gravity.END);
    String statusCaption;
    BigDecimal displayAmt = b.remaining().abs();
    int amtColor;
    if (BudgetStore.KIND_EXPENSES.equals(b.kind)) {
      boolean over = b.overspent();
      statusCaption = over ? "超支" : "剩余";
      amtColor = over ? BudgetUiKit.errorColor(ui) : ui.text;
    } else {
      boolean reached = b.reached();
      statusCaption = reached ? "已达成" : "距离目标";
      amtColor = reached ? BudgetUiKit.okColor(ui) : ui.text;
      if (reached) displayAmt = b.actual().subtract(b.goal());
    }
    TextView tvStatus = ui.label(statusCaption, 11, ui.muted, false);
    tvStatus.setGravity(Gravity.END);
    rightCol.addView(tvStatus);
    TextView tvAmt = ui.label(BudgetUiKit.signedYuan(displayAmt), 16, amtColor, true);
    tvAmt.setGravity(Gravity.END);
    rightCol.addView(tvAmt);
    top.addView(rightCol);
    card.addView(top);

    ui.gap(card, 10);

    // Middle row: Progress bar with time-pace tick
    int fillColor =
        b.overspent()
            ? BudgetUiKit.errorColor(ui)
            : b.reached() ? BudgetUiKit.okColor(ui) : iconColor;
    BudgetProgressView bar =
        new BudgetProgressView(this, BudgetUiKit.trackColor(ui), fillColor, ui.text);
    bar.setValues(b.progressPermille(), range.paceFraction(LocalDate.now()));
    card.addView(bar, new LinearLayout.LayoutParams(-1, ui.dp(12)));

    ui.gap(card, 8);

    // Bottom row: Spent/Goal on left | Remaining Daily Avg on right
    LinearLayout bottom = ui.row();
    bottom.setGravity(Gravity.CENTER_VERTICAL);
    String actualLabel =
        BudgetStore.KIND_EXPENSES.equals(b.kind)
            ? "已用 "
            : BudgetStore.KIND_INCOME.equals(b.kind) ? "已收 " : "结余 ";
    bottom.addView(
        ui.label(
            actualLabel
                + BudgetUiKit.signedYuan(b.actual())
                + " / "
                + BudgetUiKit.signedYuan(b.goal()),
            12,
            ui.muted,
            false),
        new LinearLayout.LayoutParams(0, -2, 1f));

    long remDays = range.remainingDaysFrom(LocalDate.now());
    String dailyText =
        remDays <= 0
            ? "周期已结束"
            : "剩余日均 "
                + BudgetUiKit.signedYuan(b.remainingDailyAvg(LocalDate.now()).max(BigDecimal.ZERO));
    bottom.addView(ui.label(dailyText, 12, ui.muted, false));
    card.addView(bottom);

    card.setOnClickListener(
        v -> {
          activeBudgetId = b.id;
          currentScreen = Screen.DETAIL;
          renderCurrentScreen();
        });
    return card;
  }

  private View buildEmptyState() {
    LinearLayout box = ui.col();
    box.setGravity(Gravity.CENTER_HORIZONTAL);
    ui.pad(box, 20, 12, 20, 12);

    LottieAnimationView lottie = new LottieAnimationView(this);
    lottie.setAnimation("reference_puzzle.json");
    lottie.setRepeatCount(LottieDrawable.INFINITE);
    lottie.playAnimation();
    box.addView(lottie, new LinearLayout.LayoutParams(ui.dp(140), ui.dp(140)));

    ui.gap(box, 8);
    TextView title = ui.label("暂无" + BudgetStore.kindName(selectedKind), 16, ui.text, true);
    title.setGravity(Gravity.CENTER);
    box.addView(title);

    ui.gap(box, 4);
    TextView sub = ui.label("点击右下角「创建预算目标」开始管理收支进度", 13, ui.muted, false);
    sub.setGravity(Gravity.CENTER);
    box.addView(sub);
    return box;
  }

  private void pickMonthDialog() {
    YearMonth current = YearMonth.parse(selectedMonth);
    YearMonth now = YearMonth.now();
    String[] choices = new String[7];
    final String[] months = new String[7];
    for (int i = -3; i <= 3; i++) {
      YearMonth ym = current.plusMonths(i);
      months[i + 3] = ym.toString();
      choices[i + 3] =
          String.format(Locale.CHINA, "%d年%d月 (%s)", ym.getYear(), ym.getMonthValue(), ym.toString())
              + (ym.equals(now) ? " · 本月" : "");
    }
    new MaterialAlertDialogBuilder(this)
        .setTitle("切换查看月份")
        .setItems(
            choices,
            (d, which) -> {
              selectedMonth = months[which];
              renderCurrentScreen();
            })
        .setNeutralButton(
            "回到本月",
            (d, w) -> {
              selectedMonth = now.toString();
              renderCurrentScreen();
            })
        .setNegativeButton("取消", null)
        .show();
  }
}
