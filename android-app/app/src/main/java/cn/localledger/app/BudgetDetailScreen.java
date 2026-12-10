package cn.localledger.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONObject;

/**
 * Budget detail screen aligned with 小星记账's budget_detail_header.xml:
 * centered summary card, 3 action buttons (编辑/转移/报表), 2 metric cards,
 * transfer records, and clickable matching bills.
 */
final class BudgetDetailScreen {
  interface Listener {
    void onEdit(BudgetStore.Budget budget);

    void onTransfer(BudgetStore.Budget budget);

    void onRefreshRequested();

    void onBack();
  }

  private BudgetDetailScreen() {}

  static View build(Activity activity, SettingsUi ui, String budgetId, Listener listener) {
    LinearLayout root = ui.col();
    root.setBackgroundColor(ui.background);

    BudgetStore.Budget b;
    List<JSONObject> bills;
    List<BudgetStore.TransferRecord> transfers;
    Map<String, String> accountNames;
    try (Ledger ledger = new Ledger(activity)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      b = BudgetStore.read(db, budgetId);
      bills = BudgetStore.listMatchingBills(db, b);
      transfers = BudgetStore.listTransfers(db, budgetId);
      accountNames = BudgetStore.accountNames(db);
    } catch (Exception e) {
      root.addView(ui.toolbar("预算详情", listener::onBack));
      ui.pad(root, 20, 20, 20, 20);
      root.addView(ui.label("读取预算详情失败：" + e.getMessage(), 14, BudgetUiKit.errorColor(ui), false));
      return root;
    }

    String detailTitle = BudgetStore.KIND_EXPENSES.equals(b.kind) ? "预算详情" : "目标详情";
    LinearLayout bar = buildDetailToolbar(activity, ui, detailTitle, b, listener);
    root.addView(bar);

    ScrollView scroll = new ScrollView(activity);
    scroll.setFillViewport(true);
    LinearLayout body = ui.col();
    ui.pad(body, 12, 8, 12, 28);
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

    body.addView(buildSummaryCard(activity, ui, b, bills, accountNames, listener));
    ui.gap(body, 10);
    body.addView(buildMetricCardsRow(activity, ui, b));

    if (!transfers.isEmpty()) {
      ui.gap(body, 10);
      body.addView(ui.sectionTitle("额度转移记录"));
      body.addView(buildTransferRecordsCard(activity, ui, b, transfers));
    }

    ui.gap(body, 10);
    body.addView(ui.sectionTitle("本期相关明细（" + bills.size() + " 笔）"));
    body.addView(buildBillsSection(activity, ui, bills, accountNames, listener));

    return root;
  }

  private static LinearLayout buildDetailToolbar(
      Activity activity, SettingsUi ui, String title, BudgetStore.Budget b, Listener listener) {
    LinearLayout bar = ui.row();
    bar.setMinimumHeight(ui.dp(56));
    bar.setGravity(Gravity.CENTER_VERTICAL);
    ui.pad(bar, 4, 4, 8, 4);

    ImageView back = new ImageView(activity);
    back.setImageResource(R.drawable.setting_ref_ic_action_back);
    back.setImageTintList(ColorStateList.valueOf(ui.text));
    back.setContentDescription("返回");
    int bp = ui.dp(12);
    back.setPadding(bp, bp, bp, bp);
    back.setOnClickListener(v -> listener.onBack());
    bar.addView(back, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));

    TextView tvTitle = ui.label(title, 18, ui.text, false);
    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
    tlp.leftMargin = ui.dp(8);
    bar.addView(tvTitle, tlp);

    ImageView editBtn = new ImageView(activity);
    editBtn.setImageResource(R.drawable.setting_ref_ic_pencil_outline);
    editBtn.setImageTintList(ColorStateList.valueOf(ui.text));
    editBtn.setContentDescription("编辑");
    editBtn.setPadding(bp, bp, bp, bp);
    editBtn.setOnClickListener(v -> listener.onEdit(b));
    bar.addView(editBtn, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(48)));

    ImageView moreBtn = new ImageView(activity);
    moreBtn.setImageResource(R.drawable.account_ref_more);
    moreBtn.setImageTintList(ColorStateList.valueOf(ui.text));
    moreBtn.setContentDescription("更多");
    moreBtn.setPadding(bp, bp, bp, bp);
    moreBtn.setOnClickListener(
        v -> {
          PopupMenu menu = new PopupMenu(activity, v);
          menu.getMenu().add(0, 1, 0, "复制到下个周期" + (b.carryOver ? "（自动结转）" : ""));
          menu.getMenu().add(0, 2, 1, b.showHome ? "取消首页显示" : "在应用首页显示");
          menu.getMenu().add(0, 3, 2, b.hidden ? "取消隐藏" : "隐藏");
          menu.getMenu().add(0, 4, 3, "删除");
          menu.setOnMenuItemClickListener(
              item -> {
                handleMoreAction(activity, b, item.getItemId(), listener);
                return true;
              });
          menu.show();
        });
    bar.addView(moreBtn, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(48)));
    return bar;
  }

  private static void handleMoreAction(
      Activity activity, BudgetStore.Budget b, int actionId, Listener listener) {
    try {
      if (actionId == 1) {
        BudgetStore.copyToNextPeriod(activity, b);
        Toast.makeText(activity, "已复制到下个周期", Toast.LENGTH_SHORT).show();
        listener.onRefreshRequested();
      } else if (actionId == 2 || actionId == 3) {
        BudgetStore.Spec spec = b.toSpec();
        if (actionId == 2) spec.showHome = !b.showHome;
        if (actionId == 3) spec.hidden = !b.hidden;
        BudgetStore.edit(activity, b, spec);
        Toast.makeText(activity, "已更新设置", Toast.LENGTH_SHORT).show();
        listener.onRefreshRequested();
      } else if (actionId == 4) {
        new MaterialAlertDialogBuilder(activity)
            .setTitle("确认删除？")
            .setMessage("确定删除「" + b.name + "」？")
            .setNegativeButton("取消", null)
            .setPositiveButton(
                "删除",
                (d, w) -> {
                  try {
                    BudgetStore.delete(activity, b);
                    Toast.makeText(activity, "已删除", Toast.LENGTH_SHORT).show();
                    listener.onBack();
                  } catch (Exception e) {
                    Toast.makeText(activity, "删除失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                  }
                })
            .show();
      }
    } catch (Exception e) {
      Toast.makeText(activity, e.getMessage(), Toast.LENGTH_LONG).show();
    }
  }

  private static View buildSummaryCard(
      Activity activity,
      SettingsUi ui,
      BudgetStore.Budget b,
      List<JSONObject> bills,
      Map<String, String> accountNames,
      Listener listener) {
    LinearLayout card = ui.col();
    card.setBackground(ui.segmentedShape(BudgetUiKit.cardSurface(ui), 3));
    ui.pad(card, 16, 16, 16, 16);

    // Header row: icon + name + period/scope
    LinearLayout top = ui.row();
    top.setGravity(Gravity.CENTER_VERTICAL);
    Map<String, CategoryStore.Category> categoryMap = BudgetUiKit.loadCategoryMap(activity);
    int iconColor = BudgetUiKit.resolveIconColor(b, ui);
    ImageView icon =
        BudgetUiKit.makeCircleIcon(
            activity, ui, BudgetUiKit.resolveIconRes(categoryMap, b), iconColor, 36, 7);
    top.addView(icon, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));

    LinearLayout titleCol = ui.col();
    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
    tlp.leftMargin = ui.dp(12);
    LinearLayout titleLine = ui.row();
    titleLine.setGravity(Gravity.CENTER_VERTICAL);
    titleLine.addView(ui.label(b.name, 16, ui.text, true));
    if (b.showHome) {
      ImageView homeBadge = new ImageView(activity);
      homeBadge.setImageResource(R.drawable.reference_ic_home);
      homeBadge.setImageTintList(ColorStateList.valueOf(ui.accent));
      LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ui.dp(14), ui.dp(14));
      hlp.leftMargin = ui.dp(6);
      titleLine.addView(homeBadge, hlp);
    }
    titleCol.addView(titleLine);

    BudgetStore.PeriodRange range = b.periodRange();
    String sub =
        BudgetStore.periodLabel(b.periodType, b.kind)
            + " · "
            + range.formatRange(true)
            + "\n"
            + b.scopeWithLookups(categoryMap, accountNames);
    titleCol.addView(ui.label(sub, 12, ui.muted, false));
    top.addView(titleCol, tlp);
    card.addView(top);

    ui.gap(card, 16);

    // Big centered status & remaining figure (matching budget_detail_header.xml)
    BigDecimal remaining = b.remaining();
    String statusTitle;
    int amountColor;
    BigDecimal displayAmount = remaining.abs();
    if (BudgetStore.KIND_EXPENSES.equals(b.kind)) {
      boolean over = b.overspent();
      statusTitle = over ? "已超支" : "剩余预算";
      amountColor = over ? BudgetUiKit.errorColor(ui) : ui.text;
    } else {
      boolean done = b.reached();
      statusTitle = done ? "已超额达成" : "距离目标还差";
      amountColor = done ? BudgetUiKit.okColor(ui) : ui.text;
      if (done) displayAmount = b.actual().subtract(b.goal());
    }

    TextView tvStatus = ui.label(statusTitle, 13, ui.muted, false);
    tvStatus.setGravity(Gravity.CENTER);
    card.addView(tvStatus, new LinearLayout.LayoutParams(-1, -2));

    TextView tvBig = ui.label(BudgetUiKit.signedYuan(displayAmount), 32, amountColor, true);
    tvBig.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
    blp.topMargin = ui.dp(4);
    card.addView(tvBig, blp);

    if (b.carried.signum() != 0 || b.adjustment.signum() != 0) {
      TextView tvNote =
          ui.label(
              "基础 "
                  + BudgetUiKit.signedYuan(b.base)
                  + " · 结转 "
                  + BudgetUiKit.signedDeltaYuan(b.carried)
                  + " · 转移 "
                  + BudgetUiKit.signedDeltaYuan(b.adjustment),
              11,
              ui.muted,
              false);
      tvNote.setGravity(Gravity.CENTER);
      LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
      nlp.topMargin = ui.dp(4);
      card.addView(tvNote, nlp);
    }

    ui.gap(card, 12);

    // Percentage + Pace progress bar
    LinearLayout pctRow = ui.row();
    pctRow.setGravity(Gravity.CENTER_VERTICAL);
    pctRow.addView(
        ui.label(
            "时间进度 " + Math.round(range.paceFraction(LocalDate.now()) * 100f) + "%",
            11,
            ui.muted,
            false),
        new LinearLayout.LayoutParams(0, -2, 1f));
    pctRow.addView(
        ui.label(
            (BudgetStore.KIND_EXPENSES.equals(b.kind) ? "已用 " : "已达成 ")
                + b.percent().toPlainString()
                + "%",
            12,
            amountColor,
            true));
    card.addView(pctRow);

    ui.gap(card, 4);
    int fillColor =
        b.overspent()
            ? BudgetUiKit.errorColor(ui)
            : b.reached() ? BudgetUiKit.okColor(ui) : ui.accent;
    BudgetProgressView progress =
        new BudgetProgressView(activity, BudgetUiKit.trackColor(ui), fillColor, ui.text);
    progress.setValues(b.progressPermille(), range.paceFraction(LocalDate.now()));
    card.addView(progress, new LinearLayout.LayoutParams(-1, ui.dp(14)));

    ui.gap(card, 16);

    // 3 equal-width outlined action buttons: 编辑 / 转移 / 报表
    LinearLayout btnRow = ui.row();
    btnRow.addView(
        outlinedActionBtn(
            activity,
            ui,
            "编辑",
            R.drawable.setting_ref_ic_pencil_outline,
            () -> listener.onEdit(b)),
        weightedMargin(ui, true));
    btnRow.addView(
        outlinedActionBtn(
            activity,
            ui,
            "转移",
            R.drawable.budget_ic_swap_arrow,
            () -> listener.onTransfer(b)),
        weightedMargin(ui, true));
    btnRow.addView(
        outlinedActionBtn(
            activity,
            ui,
            "报表",
            R.drawable.setting_ref_ic_chart_outline,
            () -> showBreakdownDialog(activity, ui, b, bills, accountNames)),
        weightedMargin(ui, false));
    card.addView(btnRow);

    return card;
  }

  private static LinearLayout.LayoutParams weightedMargin(SettingsUi ui, boolean rightGap) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
    if (rightGap) lp.rightMargin = ui.dp(12);
    return lp;
  }

  private static MaterialButton outlinedActionBtn(
      Activity activity, SettingsUi ui, String text, int iconRes, Runnable onClick) {
    MaterialButton btn =
        new MaterialButton(
            activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
    btn.setText(text);
    btn.setTextSize(13f);
    btn.setIconResource(iconRes);
    btn.setIconSize(ui.dp(18));
    btn.setIconPadding(ui.dp(6));
    btn.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
    BudgetUiKit.styleOutlinedButton(btn, ui, ui.text, BudgetUiKit.outlineVariantColor(ui));
    btn.setCornerRadius(ui.dp(20));
    btn.setInsetTop(0);
    btn.setInsetBottom(0);
    btn.setMinimumHeight(ui.dp(40));
    btn.setOnClickListener(v -> onClick.run());
    return btn;
  }

  private static View buildMetricCardsRow(
      Activity activity, SettingsUi ui, BudgetStore.Budget b) {
    LinearLayout row = ui.row();
    int cardBg = BudgetUiKit.cardSurface(ui);

    // Left card: 总预算/目标金额 + 日均
    LinearLayout left = ui.col();
    left.setMinimumHeight(ui.dp(96));
    left.setGravity(Gravity.CENTER);
    left.setBackground(ui.segmentedShape(cardBg, 3));
    ui.pad(left, 12, 10, 12, 10);
    TextView leftTitle =
        ui.label(BudgetStore.KIND_EXPENSES.equals(b.kind) ? "总预算" : "目标金额", 13, ui.muted, false);
    leftTitle.setGravity(Gravity.CENTER);
    left.addView(leftTitle);
    TextView tvGoal = ui.label(BudgetUiKit.signedYuan(b.goal()), 16, ui.text, true);
    tvGoal.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, -2);
    glp.topMargin = ui.dp(4);
    left.addView(tvGoal, glp);
    TextView leftSub = ui.label("日均 " + BudgetUiKit.signedYuan(b.dailyBudget()), 11, ui.muted, false);
    leftSub.setGravity(Gravity.CENTER);
    left.addView(leftSub);

    // Right card: 已支出/已收入/当前结余 + 剩余日均
    LinearLayout right = ui.col();
    right.setMinimumHeight(ui.dp(96));
    right.setGravity(Gravity.CENTER);
    right.setBackground(ui.segmentedShape(cardBg, 3));
    ui.pad(right, 12, 10, 12, 10);
    String actualTitle =
        BudgetStore.KIND_EXPENSES.equals(b.kind)
            ? "已支出"
            : BudgetStore.KIND_INCOME.equals(b.kind) ? "已收入" : "当前结余";
    TextView rightTitle = ui.label(actualTitle, 13, ui.muted, false);
    rightTitle.setGravity(Gravity.CENTER);
    right.addView(rightTitle);
    TextView tvActual = ui.label(BudgetUiKit.signedYuan(b.actual()), 16, ui.text, true);
    tvActual.setGravity(Gravity.CENTER);
    right.addView(tvActual, glp);
    BigDecimal remDaily = b.remainingDailyAvg(LocalDate.now());
    String subRight =
        BudgetStore.KIND_EXPENSES.equals(b.kind)
            ? "剩余日均 " + BudgetUiKit.signedYuan(remDaily.max(BigDecimal.ZERO))
            : "日均待完成 " + BudgetUiKit.signedYuan(remDaily.max(BigDecimal.ZERO));
    TextView rightSub = ui.label(subRight, 11, ui.muted, false);
    rightSub.setGravity(Gravity.CENTER);
    right.addView(rightSub);

    LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, -2, 1f);
    llp.rightMargin = ui.dp(8);
    row.addView(left, llp);
    row.addView(right, new LinearLayout.LayoutParams(0, -2, 1f));
    return row;
  }

  private static View buildTransferRecordsCard(
      Activity activity,
      SettingsUi ui,
      BudgetStore.Budget b,
      List<BudgetStore.TransferRecord> transfers) {
    LinearLayout stack = ui.col();
    SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
    int cardBg = BudgetUiKit.cardSurface(ui);

    for (int i = 0; i < transfers.size(); i++) {
      BudgetStore.TransferRecord r = transfers.get(i);
      boolean incoming = b.id.equals(r.toId);
      int mode = transfers.size() == 1 ? 3 : i == 0 ? 0 : i == transfers.size() - 1 ? 2 : 1;

      LinearLayout row = ui.row();
      row.setMinimumHeight(ui.dp(54));
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setBackground(ui.segmentedShape(cardBg, mode));
      ui.pad(row, 16, 10, 16, 10);

      LinearLayout info = ui.col();
      String title = incoming ? "从「" + r.fromName + "」转入" : "转出至「" + r.toName + "」";
      info.addView(ui.label(title, 14, ui.text, false));
      info.addView(ui.label(fmt.format(new Date(r.createdAt)), 12, ui.muted, false));
      row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));

      String amtText = (incoming ? "+" : "-") + BudgetUiKit.signedYuan(r.amount);
      int amtColor = incoming ? BudgetUiKit.okColor(ui) : BudgetUiKit.errorColor(ui);
      row.addView(ui.label(amtText, 14, amtColor, true));

      stack.addView(row);
      if (i < transfers.size() - 1) ui.gap(stack, 2);
    }
    return stack;
  }

  private static View buildBillsSection(
      Activity activity,
      SettingsUi ui,
      List<JSONObject> bills,
      Map<String, String> accountNames,
      Listener listener) {
    if (bills.isEmpty()) {
      LinearLayout empty = ui.col();
      empty.setBackground(ui.segmentedShape(BudgetUiKit.cardSurface(ui), 3));
      ui.pad(empty, 16, 20, 16, 20);
      TextView tv = ui.label("本周期暂无关联人民币账单", 13, ui.muted, false);
      tv.setGravity(Gravity.CENTER);
      empty.addView(tv, new LinearLayout.LayoutParams(-1, -2));
      return empty;
    }

    LinearLayout stack = ui.col();
    SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
    int cardBg = BudgetUiKit.cardSurface(ui);
    Map<String, CategoryStore.Category> categoryMap = BudgetUiKit.loadCategoryMap(activity);

    for (int i = 0; i < bills.size(); i++) {
      JSONObject bill = bills.get(i);
      int mode = bills.size() == 1 ? 3 : i == 0 ? 0 : i == bills.size() - 1 ? 2 : 1;

      LinearLayout row = ui.row();
      row.setMinimumHeight(ui.dp(58));
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setBackground(ui.segmentedShape(cardBg, mode));
      ui.pad(row, 14, 10, 14, 10);

      boolean isIncome = "income".equals(bill.optString("transactionType"));
      boolean isRefund = BillAccounting.refund(bill);
      String cat = bill.optString("category", "other");
      String catDisplay = CategoryStore.displayName(categoryMap, cat);
      int iconTint = isIncome ? BudgetUiKit.okColor(ui) : ui.accent;
      ImageView iv =
          BudgetUiKit.makeCircleIcon(
              activity,
              ui,
              CategoryStore.iconResource(categoryMap, cat, isIncome),
              iconTint,
              32,
              6);
      row.addView(iv, new LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)));

      LinearLayout info = ui.col();
      LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, -2, 1f);
      ilp.leftMargin = ui.dp(10);
      String merchant = bill.optString("merchant_name", "").trim();
      String remark = bill.optString("remarks", "").trim();
      String title =
          (isRefund ? "[退款] " : "")
              + (!merchant.isEmpty() ? merchant : !remark.isEmpty() ? remark : catDisplay);
      info.addView(ui.label(title, 14, ui.text, false));

      String accName = accountNames.getOrDefault(bill.optString("accountId", ""), "");
      String timeStr = fmt.format(new Date(bill.optLong("transactionTime", 0L)));
      String sub = catDisplay + (accName.isEmpty() ? "" : " · " + accName) + " · " + timeStr;
      info.addView(ui.label(sub, 11, ui.muted, false));
      row.addView(info, ilp);

      BigDecimal signed =
          isIncome ? BillAccounting.income(bill) : BillAccounting.expense(bill).negate();
      int amtColor = isIncome ? BudgetUiKit.okColor(ui) : ui.text;
      row.addView(ui.label(BudgetUiKit.signedDeltaYuan(signed), 14, amtColor, true));

      row.setOnClickListener(
          v -> EditBillDialog.show(activity, bill, listener::onRefreshRequested));

      stack.addView(row);
      if (i < bills.size() - 1) ui.gap(stack, 2);
    }
    return stack;
  }

  private static void showBreakdownDialog(
      Activity activity,
      SettingsUi ui,
      BudgetStore.Budget b,
      List<JSONObject> bills,
      Map<String, String> accountNames) {
    LinearLayout content = ui.col();
    ui.pad(content, 20, 12, 20, 12);

    if (bills.isEmpty()) {
      content.addView(ui.label("本期暂无关联账单，暂无分类分布数据。", 14, ui.muted, false));
    } else {
      Map<String, CategoryStore.Category> categoryMap = BudgetUiKit.loadCategoryMap(activity);
      Map<String, BigDecimal> byCategory = new LinkedHashMap<>();
      BigDecimal totalAbs = BigDecimal.ZERO;
      for (JSONObject bill : bills) {
        String cat = CategoryStore.displayName(categoryMap, bill.optString("category", "other"));
        BigDecimal v =
            BudgetStore.KIND_INCOME.equals(b.kind)
                ? BillAccounting.income(bill)
                : BudgetStore.KIND_EXPENSES.equals(b.kind)
                    ? BillAccounting.expense(bill)
                    : BillAccounting.income(bill).subtract(BillAccounting.expense(bill));
        byCategory.put(cat, byCategory.getOrDefault(cat, BigDecimal.ZERO).add(v));
        totalAbs = totalAbs.add(v.abs());
      }

      List<Map.Entry<String, BigDecimal>> entries = new ArrayList<>(byCategory.entrySet());
      entries.sort((e1, e2) -> e2.getValue().abs().compareTo(e1.getValue().abs()));

      content.addView(ui.label("按分类统计（共 " + bills.size() + " 笔）", 13, ui.muted, true));
      ui.gap(content, 10);

      for (Map.Entry<String, BigDecimal> e : entries) {
        LinearLayout row = ui.col();
        LinearLayout line = ui.row();
        line.addView(ui.label(e.getKey(), 14, ui.text, false), new LinearLayout.LayoutParams(0, -2, 1f));
        String pct =
            totalAbs.signum() > 0
                ? e.getValue()
                        .abs()
                        .multiply(new BigDecimal("100"))
                        .divide(totalAbs, 1, RoundingMode.HALF_UP)
                        .toPlainString()
                    + "%"
                : "0%";
        line.addView(
            ui.label(BudgetUiKit.signedYuan(e.getValue()) + " (" + pct + ")", 13, ui.text, true));
        row.addView(line);

        BudgetProgressView bar =
            new BudgetProgressView(activity, BudgetUiKit.trackColor(ui), ui.accent, ui.text);
        int permille =
            totalAbs.signum() > 0
                ? e.getValue()
                    .abs()
                    .multiply(new BigDecimal("1000"))
                    .divide(totalAbs, 0, RoundingMode.HALF_UP)
                    .intValue()
                : 0;
        bar.setValues(permille, -1f);
        row.addView(bar, new LinearLayout.LayoutParams(-1, ui.dp(10)));
        ui.gap(row, 8);
        content.addView(row);
      }
    }

    ScrollView sv = new ScrollView(activity);
    sv.addView(content);
    new MaterialAlertDialogBuilder(activity)
        .setTitle(b.name + " · 统计报表")
        .setView(sv)
        .setPositiveButton("关闭", null)
        .show();
  }
}
