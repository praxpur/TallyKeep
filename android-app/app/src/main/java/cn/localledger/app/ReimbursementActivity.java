package cn.localledger.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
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
import org.json.JSONObject;

/** Full-screen reimbursement manager supporting batch settlement and settings. */
public final class ReimbursementActivity extends Activity {
  private SettingsUi ui;
  private LinearLayout root;
  private LinearLayout contentArea;
  private LinearLayout actionBar;
  private MaterialCheckBox selectAllCheck;
  private TextView actionAmount;
  private TextView actionSummary;
  private MaterialButton confirmButton;
  private boolean updatingSelectAll;

  private int activeTab = 0; // 0 = 待报销, 1 = 已报销
  private final Set<String> selectedIds = new LinkedHashSet<>();
  private List<ReimbursementStore.ReimburseBill> currentPending = new ArrayList<>();

  public static void start(Context context) {
    Intent intent = new Intent(context, ReimbursementActivity.class);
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
    root = ui.applyWindow();
    setContentView(root);

    LinearLayout bar = ui.toolbar("报销管理", this::finish);
    TextView markBtn = ui.label("+ 标记", 13, onPrimaryContainer(), true);
    markBtn.setBackground(ui.shape(primaryContainer(), 18f));
    ui.pad(markBtn, 12, 6, 12, 6);
    markBtn.setOnClickListener(v -> showPickExpenseDialog());
    LinearLayout.LayoutParams markLp = new LinearLayout.LayoutParams(-2, -2);
    markLp.rightMargin = ui.dp(4);
    bar.addView(markBtn, markLp);

    ImageButton settingsBtn = new ImageButton(this);
    settingsBtn.setImageResource(R.drawable.reference_ic_menu_setting);
    settingsBtn.setImageTintList(ColorStateList.valueOf(ui.text));
    settingsBtn.setBackgroundColor(Color.TRANSPARENT);
    settingsBtn.setContentDescription("报销设置");
    settingsBtn.setOnClickListener(v -> ReimbursementSettings.show(this));
    bar.addView(settingsBtn, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(56)));
    root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

    contentArea = ui.col();
    root.addView(contentArea, new LinearLayout.LayoutParams(-1, 0, 1));

    actionBar = buildActionBar();
    root.addView(actionBar, new LinearLayout.LayoutParams(-1, -2));

    render();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (ui != null) render();
  }

  private LinearLayout buildActionBar() {
    LinearLayout wrapper = ui.col();
    View divider = new View(this);
    divider.setBackgroundColor(Color.parseColor(ui.dark ? "#272A2F" : "#E1E2E8"));
    wrapper.addView(divider, new LinearLayout.LayoutParams(-1, ui.dp(1)));

    LinearLayout bar = ui.row();
    bar.setBackgroundColor(Color.parseColor(ui.dark ? "#1D2024" : "#ECEEF4"));
    ui.pad(bar, 16, 4, 16, 4);

    selectAllCheck = new MaterialCheckBox(this);
    selectAllCheck.setText("全选");
    selectAllCheck.setTextSize(14f);
    selectAllCheck.setTextColor(ui.text);
    selectAllCheck.setButtonTintList(checkboxTint());
    selectAllCheck.setOnCheckedChangeListener(
        (buttonView, isChecked) -> {
          if (updatingSelectAll) return;
          selectedIds.clear();
          if (isChecked) {
            for (ReimbursementStore.ReimburseBill b : currentPending) {
              selectedIds.add(b.billId);
            }
          }
          render();
        });
    bar.addView(selectAllCheck, new LinearLayout.LayoutParams(0, -2, 1));

    LinearLayout amountCol = ui.col();
    amountCol.setGravity(Gravity.END);
    actionAmount = ui.label("¥0.00", 17, ui.text, true);
    actionAmount.setGravity(Gravity.END);
    amountCol.addView(actionAmount);

    actionSummary = ui.label("已选 0 笔", 11, ui.muted, false);
    actionSummary.setGravity(Gravity.END);
    actionSummary.setVisibility(View.GONE);
    ui.pad(actionSummary, 0, 1, 0, 0);
    amountCol.addView(actionSummary);
    bar.addView(amountCol, new LinearLayout.LayoutParams(-2, -2));

    confirmButton = new MaterialButton(this);
    confirmButton.setText("报销");
    confirmButton.setTextSize(14f);
    confirmButton.setCornerRadius(ui.dp(20));
    confirmButton.setRippleColor(ColorStateList.valueOf(withAlpha(ui.accent, 30)));
    confirmButton.setOnClickListener(v -> openConfirmDialog());
    LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-2, -2);
    btnLp.leftMargin = ui.dp(16);
    btnLp.topMargin = ui.dp(8);
    btnLp.bottomMargin = ui.dp(8);
    bar.addView(confirmButton, btnLp);

    wrapper.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    return wrapper;
  }

  private void render() {
    contentArea.removeAllViews();

    ReimbursementStore.Summary summary;
    List<ReimbursementStore.ReimburseBill> pendingList;
    List<ReimbursementStore.ReimburseBill> doneList;
    Map<String, String> accountNames = new LinkedHashMap<>();
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ReimbursementStore.ensure(db);
      summary = ReimbursementStore.summary(db);
      pendingList = ReimbursementStore.listBills(db, true);
      doneList = ReimbursementStore.listBills(db, false);
      try (Cursor c = db.rawQuery("SELECT id, name FROM asset_accounts", null)) {
        while (c.moveToNext()) {
          accountNames.put(c.getString(0), c.getString(1));
        }
      }
    }

    currentPending = pendingList;
    Set<String> validPendingIds = new LinkedHashSet<>();
    for (ReimbursementStore.ReimburseBill b : pendingList) validPendingIds.add(b.billId);
    selectedIds.retainAll(validPendingIds);

    // Tabs directly under toolbar (matching bx_activity.xml)
    LinearLayout tabs = ui.row();
    String[] tabTitles = {"待报销 (" + pendingList.size() + ")", "已报销 (" + doneList.size() + ")"};
    for (int i = 0; i < tabTitles.length; i++) {
      final int tabIndex = i;
      LinearLayout tabCol = ui.col();
      tabCol.setGravity(Gravity.CENTER_HORIZONTAL);
      TextView tabLabel =
          ui.label(
              tabTitles[i],
              14,
              activeTab == tabIndex ? ui.accent : ui.muted,
              activeTab == tabIndex);
      tabLabel.setGravity(Gravity.CENTER);
      tabCol.addView(tabLabel, new LinearLayout.LayoutParams(-1, ui.dp(44)));
      View indicator = new View(this);
      indicator.setBackground(ui.shape(ui.accent, 2f));
      indicator.setVisibility(activeTab == tabIndex ? View.VISIBLE : View.INVISIBLE);
      tabCol.addView(indicator, new LinearLayout.LayoutParams(ui.dp(32), ui.dp(3)));
      tabCol.setOnClickListener(
          v -> {
            if (activeTab != tabIndex) {
              activeTab = tabIndex;
              render();
            }
          });
      tabs.addView(tabCol, new LinearLayout.LayoutParams(0, -2, 1));
    }
    contentArea.addView(tabs, new LinearLayout.LayoutParams(-1, -2));

    View tabDivider = new View(this);
    tabDivider.setBackgroundColor(Color.parseColor(ui.dark ? "#272A2F" : "#E1E2E8"));
    contentArea.addView(tabDivider, new LinearLayout.LayoutParams(-1, ui.dp(1)));

    // List area
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    LinearLayout listCol = ui.col();
    ui.pad(listCol, 12, 10, 12, 16);
    scroll.addView(listCol);
    contentArea.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

    // Summary card inside scrollable content
    LinearLayout summaryCard = ui.row();
    summaryCard.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(summaryCard, 16, 14, 16, 14);
    LinearLayout.LayoutParams summaryLp = new LinearLayout.LayoutParams(-1, -2);
    summaryLp.bottomMargin = ui.dp(10);

    LinearLayout leftCol = ui.col();
    leftCol.addView(
        ui.label("待报销总额（" + summary.pendingCount + " 笔）", 12, ui.muted, false));
    TextView pendingAmt =
        ui.label("¥" + formatMoney(summary.pendingTotal), 20, waitAmountColor(), true);
    ui.pad(pendingAmt, 0, 4, 0, 0);
    leftCol.addView(pendingAmt);
    summaryCard.addView(leftCol, new LinearLayout.LayoutParams(0, -2, 1));

    LinearLayout rightCol = ui.col();
    rightCol.setGravity(Gravity.END);
    TextView doneLabel = ui.label("已报销总额", 12, ui.muted, false);
    doneLabel.setGravity(Gravity.END);
    rightCol.addView(doneLabel);
    TextView doneAmt = ui.label("¥" + formatMoney(summary.doneTotal), 20, amountGreen(), true);
    doneAmt.setGravity(Gravity.END);
    ui.pad(doneAmt, 0, 4, 0, 0);
    rightCol.addView(doneAmt);
    summaryCard.addView(rightCol, new LinearLayout.LayoutParams(0, -2, 1));
    listCol.addView(summaryCard, summaryLp);

    if (activeTab == 0) {
      renderPendingList(listCol, pendingList);
      actionBar.setVisibility(pendingList.isEmpty() ? View.GONE : View.VISIBLE);
      updateActionBar();
    } else {
      renderDoneList(listCol, doneList, accountNames);
      actionBar.setVisibility(View.GONE);
    }
  }

  private void renderPendingList(
      LinearLayout listCol, List<ReimbursementStore.ReimburseBill> items) {
    if (items.isEmpty()) {
      listCol.addView(
          emptyView("当前账本没有待报销的数据\n点击右上角「+ 标记」将支出账单加入待报销"));
      return;
    }

    SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
    for (int i = 0; i < items.size(); i++) {
      ReimbursementStore.ReimburseBill bill = items.get(i);
      int mode = items.size() == 1 ? 3 : (i == 0 ? 0 : (i == items.size() - 1 ? 2 : 1));

      LinearLayout row = ui.row();
      row.setBackground(ui.segmentedShape(ui.surface, mode));
      ui.pad(row, 8, 12, 16, 12);

      MaterialCheckBox cb = new MaterialCheckBox(this);
      cb.setChecked(selectedIds.contains(bill.billId));
      cb.setButtonTintList(checkboxTint());
      cb.setOnCheckedChangeListener(
          (CompoundButton buttonView, boolean isChecked) -> {
            if (isChecked) selectedIds.add(bill.billId);
            else selectedIds.remove(bill.billId);
            updateActionBar();
          });
      row.addView(cb);

      LinearLayout info = ui.col();
      String title = !bill.merchant.isEmpty() ? bill.merchant : bill.categoryName;
      TextView titleView = ui.label(title, 15, ui.text, true);
      titleView.setSingleLine(true);
      titleView.setEllipsize(TextUtils.TruncateAt.END);
      info.addView(titleView);

      String subText =
          bill.categoryName
              + " · "
              + df.format(new Date(bill.transactionTime))
              + (bill.remarks.isEmpty() ? "" : " · " + bill.remarks);
      TextView subView = ui.label(subText, 12, ui.muted, false);
      subView.setSingleLine(true);
      subView.setEllipsize(TextUtils.TruncateAt.END);
      ui.pad(subView, 0, 3, 0, 0);
      info.addView(subView);

      LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, -2, 1);
      infoLp.leftMargin = ui.dp(4);
      infoLp.rightMargin = ui.dp(8);
      row.addView(info, infoLp);

      TextView amtView = ui.label("¥" + formatMoney(bill.amount), 15, amountRed(), true);
      row.addView(amtView);

      row.setOnClickListener(v -> cb.setChecked(!cb.isChecked()));
      row.setOnLongClickListener(
          v -> {
            confirmUnmarkPending(bill);
            return true;
          });

      LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
      rowLp.bottomMargin = ui.dp(2);
      listCol.addView(row, rowLp);
    }
  }

  private void renderDoneList(
      LinearLayout listCol,
      List<ReimbursementStore.ReimburseBill> items,
      Map<String, String> accountNames) {
    if (items.isEmpty()) {
      listCol.addView(emptyView("当前账本没有已报销的数据"));
      return;
    }

    SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
    for (int i = 0; i < items.size(); i++) {
      ReimbursementStore.ReimburseBill bill = items.get(i);
      int mode = items.size() == 1 ? 3 : (i == 0 ? 0 : (i == items.size() - 1 ? 2 : 1));

      LinearLayout row = ui.row();
      row.setBackground(ui.segmentedShape(ui.surface, mode));
      ui.pad(row, 16, 12, 16, 12);

      LinearLayout info = ui.col();
      String title = !bill.merchant.isEmpty() ? bill.merchant : bill.categoryName;
      TextView titleView = ui.label(title, 15, ui.text, true);
      titleView.setSingleLine(true);
      titleView.setEllipsize(TextUtils.TruncateAt.END);
      info.addView(titleView);

      String accName =
          bill.reimburseAccountId.isEmpty()
              ? ""
              : accountNames.getOrDefault(bill.reimburseAccountId, "");
      String reimbursedDate =
          bill.reimbursedAt > 0 ? df.format(new Date(bill.reimbursedAt)) : "";
      String subText =
          bill.categoryName
              + " · 消费 "
              + df.format(new Date(bill.transactionTime))
              + (reimbursedDate.isEmpty() ? "" : " · 到账 " + reimbursedDate)
              + (accName.isEmpty() ? "" : " · " + accName)
              + (bill.reimburseNote.isEmpty() ? "" : " · " + bill.reimburseNote);
      TextView subView = ui.label(subText, 12, ui.muted, false);
      ui.pad(subView, 0, 3, 0, 0);
      info.addView(subView);

      row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

      int green = amountGreen();
      LinearLayout right = ui.col();
      right.setGravity(Gravity.END);
      TextView amtView = ui.label("¥" + formatMoney(bill.amount), 15, green, true);
      amtView.setGravity(Gravity.END);
      right.addView(amtView);

      TextView badge = ui.label("已报销", 11, green, true);
      badge.setBackground(ui.shape(withAlpha(green, 28), 8f));
      ui.pad(badge, 6, 2, 6, 2);
      LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-2, -2);
      bLp.topMargin = ui.dp(4);
      right.addView(badge, bLp);

      LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(-2, -2);
      rightLp.leftMargin = ui.dp(8);
      row.addView(right, rightLp);

      LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
      rowLp.bottomMargin = ui.dp(2);
      listCol.addView(row, rowLp);
    }
  }

  private View emptyView(String message) {
    LinearLayout box = ui.col();
    box.setGravity(Gravity.CENTER_HORIZONTAL);
    ui.pad(box, 24, 48, 24, 48);
    LottieAnimationView lottie = new LottieAnimationView(this);
    lottie.setAnimation("reference_puzzle.json");
    lottie.setRepeatCount(LottieDrawable.INFINITE);
    lottie.playAnimation();
    box.addView(lottie, new LinearLayout.LayoutParams(ui.dp(180), ui.dp(180)));
    ui.gap(box, 12);
    TextView tv = ui.label(message, 13, ui.muted, false);
    tv.setGravity(Gravity.CENTER);
    box.addView(tv);
    return box;
  }

  private void updateActionBar() {
    BigDecimal selectedTotal = BigDecimal.ZERO;
    int count = 0;
    for (ReimbursementStore.ReimburseBill b : currentPending) {
      if (selectedIds.contains(b.billId)) {
        selectedTotal = selectedTotal.add(b.amount);
        count++;
      }
    }
    updatingSelectAll = true;
    selectAllCheck.setChecked(!currentPending.isEmpty() && count == currentPending.size());
    updatingSelectAll = false;

    actionAmount.setText("¥" + formatMoney(selectedTotal));
    if (count > 0) {
      actionSummary.setText("已选 " + count + " 笔");
      actionSummary.setVisibility(View.VISIBLE);
    } else {
      actionSummary.setVisibility(View.GONE);
    }

    boolean enabled = count > 0;
    confirmButton.setEnabled(enabled);
    int bg = enabled ? ui.accent : Color.parseColor(ui.dark ? "#272A2F" : "#E6E8EE");
    int fg = enabled ? (ui.dark ? Color.parseColor("#003258") : Color.WHITE) : ui.muted;
    confirmButton.setBackgroundTintList(ColorStateList.valueOf(bg));
    confirmButton.setTextColor(fg);
  }

  private int primaryContainer() {
    return Color.parseColor(ui.dark ? "#184974" : "#D1E4FF");
  }

  private int onPrimaryContainer() {
    return Color.parseColor(ui.dark ? "#D1E4FF" : "#184974");
  }

  private int amountGreen() {
    return Color.parseColor(ui.dark ? "#5DD4B1" : "#0D7A5F");
  }

  private int amountRed() {
    return Color.parseColor(ui.dark ? "#FFB4AB" : "#BA1A1A");
  }

  private int waitAmountColor() {
    return Color.parseColor(ui.dark ? "#FFB74D" : "#A45C00");
  }

  private ColorStateList checkboxTint() {
    return new ColorStateList(
        new int[][] {
            new int[] {android.R.attr.state_checked},
            new int[] {}
        },
        new int[] {ui.accent, ui.muted});
  }

  private static int withAlpha(int color, int alpha) {
    return (color & 0x00FFFFFF) | (alpha << 24);
  }

  private void openConfirmDialog() {
    if (selectedIds.isEmpty()) {
      Toast.makeText(this, "请先勾选待报销账单", Toast.LENGTH_SHORT).show();
      return;
    }

    BigDecimal selectedTotal = BigDecimal.ZERO;
    List<String> targetIds = new ArrayList<>();
    for (ReimbursementStore.ReimburseBill b : currentPending) {
      if (selectedIds.contains(b.billId)) {
        selectedTotal = selectedTotal.add(b.amount);
        targetIds.add(b.billId);
      }
    }

    List<String> accountIds = new ArrayList<>();
    List<String> accountLabels = new ArrayList<>();
    accountIds.add("");
    accountLabels.add("不关联账户");
    try (Ledger ledger = new Ledger(this);
        Cursor c =
            ledger
                .getReadableDatabase()
                .rawQuery(
                    "SELECT id, name, account_group FROM asset_accounts ORDER BY sort_order, rowid",
                    null)) {
      while (c.moveToNext()) {
        accountIds.add(c.getString(0));
        accountLabels.add(c.getString(1) + " · " + c.getString(2));
      }
    }

    String defaultAcc = ReimbursementSettings.getDefaultAccountId(this);
    final String[] chosenAccountId = {accountIds.contains(defaultAcc) ? defaultAcc : ""};
    final Calendar occurredCal = Calendar.getInstance();
    SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);

    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 4);

    form.addView(ui.label("已选 " + targetIds.size() + " 笔，原消费合计 ¥" + formatMoney(selectedTotal), 13, ui.muted, false));
    ui.gap(form, 10);

    form.addView(ui.label("实收报销金额", 13, ui.accent, true));
    EditText amountInput = new EditText(this);
    amountInput.setSingleLine(true);
    amountInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    amountInput.setText(selectedTotal.stripTrailingZeros().toPlainString());
    amountInput.setSelection(amountInput.getText().length());
    form.addView(amountInput);
    ui.gap(form, 10);

    form.addView(ui.label("收款账户", 13, ui.accent, true));
    TextView accountPicker = ui.label("", 15, ui.text, false);
    accountPicker.setBackground(ui.shape(ui.surface, 12f));
    ui.pad(accountPicker, 14, 12, 14, 12);
    Runnable refreshAccText =
        () -> {
          int idx = accountIds.indexOf(chosenAccountId[0]);
          accountPicker.setText(idx >= 0 ? accountLabels.get(idx) + "  ›" : "不关联账户  ›");
        };
    refreshAccText.run();
    accountPicker.setOnClickListener(
        v -> {
          int checked = Math.max(0, accountIds.indexOf(chosenAccountId[0]));
          new MaterialAlertDialogBuilder(this)
              .setTitle("选择收款账户")
              .setSingleChoiceItems(
                  accountLabels.toArray(new String[0]),
                  checked,
                  (d, which) -> {
                    chosenAccountId[0] = accountIds.get(which);
                    refreshAccText.run();
                    d.dismiss();
                  })
              .setNegativeButton("取消", null)
              .show();
        });
    form.addView(accountPicker, new LinearLayout.LayoutParams(-1, -2));
    ui.gap(form, 10);

    form.addView(ui.label("到账日期", 13, ui.accent, true));
    TextView datePicker = ui.label(df.format(occurredCal.getTime()) + "  ›", 15, ui.text, false);
    datePicker.setBackground(ui.shape(ui.surface, 12f));
    ui.pad(datePicker, 14, 12, 14, 12);
    datePicker.setOnClickListener(
        v ->
            new DatePickerDialog(
                    this,
                    (picker, y, m, d) -> {
                      occurredCal.set(Calendar.YEAR, y);
                      occurredCal.set(Calendar.MONTH, m);
                      occurredCal.set(Calendar.DAY_OF_MONTH, d);
                      datePicker.setText(df.format(occurredCal.getTime()) + "  ›");
                    },
                    occurredCal.get(Calendar.YEAR),
                    occurredCal.get(Calendar.MONTH),
                    occurredCal.get(Calendar.DAY_OF_MONTH))
                .show());
    form.addView(datePicker, new LinearLayout.LayoutParams(-1, -2));
    ui.gap(form, 10);

    form.addView(ui.label("备注", 13, ui.accent, true));
    EditText noteInput = new EditText(this);
    noteInput.setSingleLine(true);
    noteInput.setHint("选填，如 11月差旅报销");
    form.addView(noteInput);

    ScrollView scroll = new ScrollView(this);
    scroll.addView(form);

    androidx.appcompat.app.AlertDialog dialog =
        new MaterialAlertDialogBuilder(this)
            .setTitle("确认报销入账")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("确认报销", null)
            .create();
    dialog.setOnShowListener(
        d ->
            dialog
                .getButton(-1)
                .setOnClickListener(
                    v -> {
                      try {
                        BigDecimal received =
                            MoneyValues.parse(amountInput.getText().toString(), false);
                        if (received.signum() <= 0) {
                          throw new IllegalArgumentException("实收报销金额必须大于零");
                        }
                        try (Ledger ledger = new Ledger(this)) {
                          ReimbursementStore.confirmReimburse(
                              this,
                              ledger.getWritableDatabase(),
                              targetIds,
                              received,
                              chosenAccountId[0],
                              occurredCal.getTimeInMillis(),
                              noteInput.getText().toString().trim());
                        }
                        selectedIds.clear();
                        dialog.dismiss();
                        Toast.makeText(this, "报销入账成功", Toast.LENGTH_SHORT).show();
                        render();
                      } catch (Exception e) {
                        Toast.makeText(
                                this,
                                "报销失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()),
                                Toast.LENGTH_LONG)
                            .show();
                      }
                    }));
    dialog.show();
  }

  private void confirmUnmarkPending(ReimbursementStore.ReimburseBill bill) {
    new MaterialAlertDialogBuilder(this)
        .setTitle("取消待报销")
        .setMessage("确定将这笔 ¥" + formatMoney(bill.amount) + " 的账单移出待报销吗？")
        .setNegativeButton("保留", null)
        .setPositiveButton(
            "移出",
            (d, w) -> {
              try (Ledger ledger = new Ledger(this)) {
                ReimbursementStore.markPending(
                    ledger.getWritableDatabase(), bill.billId, false);
                selectedIds.remove(bill.billId);
                render();
              } catch (Exception e) {
                Toast.makeText(this, "操作失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
              }
            })
        .show();
  }

  private void showPickExpenseDialog() {
    List<String> candidateIds = new ArrayList<>();
    List<String> candidateLabels = new ArrayList<>();
    SimpleDateFormat df = new SimpleDateFormat("MM-dd", Locale.CHINA);

    try (Ledger ledger = new Ledger(this);
        Cursor c =
            ledger
                .getReadableDatabase()
                .rawQuery(
                    "SELECT id, transaction_time, raw FROM bills ORDER BY transaction_time DESC LIMIT 80",
                    null)) {
      java.util.Map<String, CategoryStore.Category> categoryMap =
          CategoryStore.byId(ledger.getReadableDatabase());
      while (c.moveToNext()) {
        String id = c.getString(0);
        long time = c.getLong(1);
        try {
          JSONObject raw = new JSONObject(c.getString(2));
          if (!"expenses".equals(raw.optString("transactionType"))) continue;
          String status = raw.optString("reimburseStatus", "");
          if (ReimbursementStore.STATUS_PENDING.equals(status)
              || ReimbursementStore.STATUS_DONE.equals(status)) {
            continue;
          }
          String merchant = raw.optString("merchant_name", raw.optString("merchantName", ""));
          String catName = CategoryStore.displayName(categoryMap, raw.optString("category", "other"));
          String title = merchant.isEmpty() ? catName : merchant;
          String amt = raw.optString("amount", "0");
          candidateIds.add(id);
          candidateLabels.add(df.format(new Date(time)) + " · " + title + " · ¥" + amt);
        } catch (Exception ignored) {
          // Skip malformed row.
        }
      }
    }

    if (candidateIds.isEmpty()) {
      ui.notice("暂无可标记的近期支出账单");
      return;
    }

    boolean[] checked = new boolean[candidateIds.size()];
    new MaterialAlertDialogBuilder(this)
        .setTitle("选择支出账单标记为待报销")
        .setMultiChoiceItems(
            candidateLabels.toArray(new String[0]),
            checked,
            (d, which, isChecked) -> checked[which] = isChecked)
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "标记待报销",
            (d, w) -> {
              int count = 0;
              try (Ledger ledger = new Ledger(this)) {
                SQLiteDatabase db = ledger.getWritableDatabase();
                db.beginTransaction();
                try {
                  for (int i = 0; i < checked.length; i++) {
                    if (checked[i]) {
                      ReimbursementStore.markPending(db, candidateIds.get(i), true);
                      count++;
                    }
                  }
                  db.setTransactionSuccessful();
                } finally {
                  db.endTransaction();
                }
              } catch (Exception e) {
                Toast.makeText(this, "标记失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                return;
              }
              if (count > 0) {
                Toast.makeText(this, "已标记 " + count + " 笔为待报销", Toast.LENGTH_SHORT).show();
                activeTab = 0;
                render();
              }
            })
        .show();
  }

  private static String formatMoney(BigDecimal value) {
    if (value == null) return "0.00";
    return value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
  }
}
