package cn.localledger.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Same-period budget quota transfer screen aligned with 小星记账's
 * budget_transfer_activity.xml (从 / 转移到 / 转移额度 / 最多可转).
 */
final class BudgetTransferScreen {
  interface Listener {
    void onTransferred();

    void onBack();
  }

  private final Activity activity;
  private final SettingsUi ui;
  private final Listener listener;
  private final Map<String, String> accountNames;
  private final Map<String, CategoryStore.Category> categoryMap;
  private final List<BudgetStore.Budget> allPeriodBudgets;

  private BudgetStore.Budget fromBudget;
  private BudgetStore.Budget toBudget;

  private TextView fromSubView;
  private TextView toSubView;
  private TextView maxTransferView;
  private TextInputEditText amountEdit;

  private BudgetTransferScreen(
      Activity activity,
      SettingsUi ui,
      BudgetStore.Budget initialFrom,
      Listener listener)
      throws Exception {
    this.activity = activity;
    this.ui = ui;
    this.listener = listener;
    try (Ledger ledger = new Ledger(activity)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      this.accountNames = BudgetStore.accountNames(db);
      this.categoryMap = CategoryStore.byId(db);
      this.allPeriodBudgets = BudgetStore.list(db, initialFrom.month);
      this.fromBudget = BudgetStore.read(db, initialFrom.id);
    }
    List<BudgetStore.Budget> targets = compatibleTargetsFor(fromBudget);
    this.toBudget = targets.isEmpty() ? null : targets.get(0);
  }

  static View build(
      Activity activity, SettingsUi ui, BudgetStore.Budget initialFrom, Listener listener) {
    try {
      return new BudgetTransferScreen(activity, ui, initialFrom, listener).render();
    } catch (Exception e) {
      LinearLayout fallback = ui.col();
      fallback.addView(ui.toolbar("额度转移", listener::onBack));
      ui.pad(fallback, 20, 20, 20, 20);
      fallback.addView(ui.label("读取可转移预算失败：" + e.getMessage(), 14, BudgetUiKit.errorColor(ui), false));
      return fallback;
    }
  }

  private List<BudgetStore.Budget> compatibleTargetsFor(BudgetStore.Budget source) {
    List<BudgetStore.Budget> list = new ArrayList<>();
    for (BudgetStore.Budget b : allPeriodBudgets) {
      if (BudgetStore.compatible(source, b)) list.add(b);
    }
    return list;
  }

  private View render() {
    LinearLayout root = ui.col();
    root.setBackgroundColor(ui.background);
    String title = BudgetStore.KIND_EXPENSES.equals(fromBudget.kind) ? "预算转移" : "目标转移";
    root.addView(ui.toolbar(title, listener::onBack));

    ScrollView scroll = new ScrollView(activity);
    scroll.setFillViewport(true);
    LinearLayout body = ui.col();
    ui.pad(body, 12, 12, 12, 28);
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

    int cardBg = BudgetUiKit.cardSurface(ui);

    // Source selector card ("从")
    LinearLayout fromRow = makePickRow("从", cardBg, this::pickFromBudget);
    fromSubView = (TextView) fromRow.getTag();
    fromRow.setBackground(ui.segmentedShape(cardBg, 0));
    body.addView(fromRow);

    ui.gap(body, 2);

    // Target selector card ("转移到")
    LinearLayout toRow = makePickRow("转移到", cardBg, this::pickToBudget);
    toSubView = (TextView) toRow.getTag();
    toRow.setBackground(ui.segmentedShape(cardBg, 2));
    body.addView(toRow);

    ui.gap(body, 10);
    body.addView(
        ui.label(
            BudgetStore.KIND_EXPENSES.equals(fromBudget.kind)
                ? "预算转移只在当前周期内生效，不会影响下个周期的默认设置。"
                : "目标额度转移只在当前周期内生效，不会影响下个周期的默认设置。",
            12,
            ui.muted,
            false));

    ui.gap(body, 16);

    // Amount card
    LinearLayout amountCard = ui.col();
    amountCard.setBackground(ui.segmentedShape(cardBg, 3));
    ui.pad(amountCard, 16, 16, 16, 14);
    TextInputLayout til =
        new TextInputLayout(
            activity, null, com.google.android.material.R.attr.textInputOutlinedStyle);
    til.setBoxBackgroundMode(TextInputLayout.BOX_BACKGROUND_OUTLINE);
    til.setHint("转移额度");
    til.setPrefixText("¥ ");
    BudgetUiKit.styleTextInput(til, ui);
    amountEdit = new TextInputEditText(til.getContext());
    amountEdit.setSingleLine(true);
    amountEdit.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    amountEdit.setTextColor(ui.text);
    til.addView(amountEdit);
    amountCard.addView(til);

    LinearLayout maxRow = ui.row();
    maxRow.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
    mlp.topMargin = ui.dp(8);
    maxTransferView = ui.label("", 12, ui.muted, false);
    maxRow.addView(maxTransferView, new LinearLayout.LayoutParams(0, -2, 1f));
    TextView fillAll = ui.label("全部转出", 12, ui.accent, true);
    fillAll.setOnClickListener(
        v -> amountEdit.setText(fromBudget.transferable().toPlainString()));
    maxRow.addView(fillAll);
    amountCard.addView(maxRow, mlp);
    body.addView(amountCard);

    ui.gap(body, 20);
    MaterialButton confirmBtn = new MaterialButton(activity);
    confirmBtn.setText("确定转移");
    confirmBtn.setCornerRadius(ui.dp(24));
    confirmBtn.setMinimumHeight(ui.dp(50));
    confirmBtn.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    confirmBtn.setTextColor(BudgetUiKit.onPrimaryColor(ui));
    confirmBtn.setRippleColor(ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)));
    confirmBtn.setOnClickListener(v -> submit());
    body.addView(confirmBtn, new LinearLayout.LayoutParams(-1, -2));

    refreshView();
    return root;
  }

  private LinearLayout makePickRow(String role, int cardBg, Runnable onClick) {
    LinearLayout row = ui.row();
    row.setMinimumHeight(ui.dp(66));
    row.setGravity(Gravity.CENTER_VERTICAL);
    ui.pad(row, 16, 12, 14, 12);

    TextView tag = ui.label(role, 13, ui.muted, true);
    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ui.dp(54), -2);
    row.addView(tag, tlp);

    LinearLayout info = ui.col();
    TextView sub = ui.label("", 15, ui.text, true);
    info.addView(sub);
    row.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));
    row.setTag(sub);

    ImageView arrow = new ImageView(activity);
    arrow.setImageResource(R.drawable.refund_ic_arrow_right_small);
    arrow.setImageTintList(ColorStateList.valueOf(ui.muted));
    row.addView(arrow, new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16)));
    row.setOnClickListener(v -> onClick.run());
    return row;
  }

  private void refreshView() {
    fromSubView.setText(
        fromBudget.name
            + "\n"
            + fromBudget.scopeWithLookups(categoryMap, accountNames)
            + " · 可转 "
            + BudgetUiKit.signedYuan(fromBudget.transferable()));
    if (toBudget == null) {
      toSubView.setText("暂无可接收转移的兼容预算\n请先同周期同方向创建不重叠分类或账户的预算");
    } else {
      toSubView.setText(
          toBudget.name
              + "\n"
              + toBudget.scopeWithLookups(categoryMap, accountNames)
              + " · 当前总额 "
              + BudgetUiKit.signedYuan(toBudget.goal()));
    }
    maxTransferView.setText("最多可转 " + BudgetUiKit.signedYuan(fromBudget.transferable()));
  }

  private void pickFromBudget() {
    List<BudgetStore.Budget> candidates = new ArrayList<>();
    for (BudgetStore.Budget b : allPeriodBudgets) {
      if (!compatibleTargetsFor(b).isEmpty()) candidates.add(b);
    }
    if (candidates.isEmpty()) {
      Toast.makeText(activity, "当前无可转移的源预算", Toast.LENGTH_SHORT).show();
      return;
    }
    String[] labels = new String[candidates.size()];
    for (int i = 0; i < candidates.size(); i++) {
      BudgetStore.Budget b = candidates.get(i);
      labels[i] = b.name + "（可转 " + BudgetUiKit.signedYuan(b.transferable()) + "）";
    }
    new MaterialAlertDialogBuilder(activity)
        .setTitle("选择转出预算")
        .setItems(
            labels,
            (d, which) -> {
              fromBudget = candidates.get(which);
              List<BudgetStore.Budget> targets = compatibleTargetsFor(fromBudget);
              if (toBudget == null || !BudgetStore.compatible(fromBudget, toBudget)) {
                toBudget = targets.isEmpty() ? null : targets.get(0);
              }
              refreshView();
            })
        .setNegativeButton("取消", null)
        .show();
  }

  private void pickToBudget() {
    List<BudgetStore.Budget> targets = compatibleTargetsFor(fromBudget);
    if (targets.isEmpty()) {
      Toast.makeText(activity, "暂无同周期同方向且范围不重叠的目标预算", Toast.LENGTH_LONG).show();
      return;
    }
    String[] labels = new String[targets.size()];
    for (int i = 0; i < targets.size(); i++) {
      BudgetStore.Budget b = targets.get(i);
      labels[i] =
          b.name
              + "（"
              + b.scopeWithLookups(categoryMap, accountNames)
              + " · 当前 "
              + BudgetUiKit.signedYuan(b.goal())
              + "）";
    }
    new MaterialAlertDialogBuilder(activity)
        .setTitle("选择转入预算")
        .setItems(
            labels,
            (d, which) -> {
              toBudget = targets.get(which);
              refreshView();
            })
        .setNegativeButton("取消", null)
        .show();
  }

  private void submit() {
    if (toBudget == null) {
      Toast.makeText(activity, "请先创建兼容的目标预算后再转移", Toast.LENGTH_LONG).show();
      return;
    }
    try {
      String raw = amountEdit.getText() == null ? "" : amountEdit.getText().toString().trim();
      BigDecimal amount = BudgetStore.money(raw);
      if (amount.signum() <= 0) throw new IllegalArgumentException("转移额度须大于零");
      if (amount.compareTo(fromBudget.transferable()) > 0) {
        throw new IllegalArgumentException(
            "可转移额度不足，当前最多可转 " + BudgetUiKit.signedYuan(fromBudget.transferable()));
      }
      new MaterialAlertDialogBuilder(activity)
          .setTitle("确认转移额度？")
          .setMessage(
              "将「"
                  + fromBudget.name
                  + "」的 "
                  + BudgetUiKit.signedYuan(amount)
                  + " 额度转移至「"
                  + toBudget.name
                  + "」？转移仅对当前周期有效。")
          .setNegativeButton("取消", null)
          .setPositiveButton(
              "确定",
              (d, w) -> {
                try {
                  BudgetStore.transfer(activity, fromBudget, toBudget, amount.toPlainString());
                  Toast.makeText(activity, "转移成功", Toast.LENGTH_SHORT).show();
                  listener.onTransferred();
                } catch (Exception e) {
                  Toast.makeText(activity, "转移失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                }
              })
          .show();
    } catch (Exception e) {
      Toast.makeText(activity, e.getMessage(), Toast.LENGTH_LONG).show();
    }
  }
}
