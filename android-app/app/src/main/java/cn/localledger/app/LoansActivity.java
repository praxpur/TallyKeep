package cn.localledger.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full-screen loan management (借贷管理) supporting lend_out / borrow_in tracking,
 * account balance synchronization, and partial/full repayments.
 */
public final class LoansActivity extends Activity {
  private static final int TAB_ALL = 0;
  private static final int TAB_LEND = 1;
  private static final int TAB_BORROW = 2;
  private static final int TAB_SETTLED = 3;

  private static final class AccountOption {
    final String id;
    final String name;
    final String balance;

    AccountOption(String id, String name, String balance) {
      this.id = id;
      this.name = name;
      this.balance = balance;
    }

    @Override
    public String toString() {
      return id.isEmpty() ? name : (name + " (¥" + balance + ")");
    }
  }

  private SettingsUi ui;
  private LinearLayout content;
  private int selectedTab = TAB_ALL;

  public static void start(Context context) {
    context.startActivity(new Intent(context, LoansActivity.class));
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);

    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();
    setContentView(root);

    LinearLayout bar = ui.toolbar("借贷管理", this::finish);
    root.addView(bar);

    FrameLayout stage = new FrameLayout(this);
    root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

    ScrollView scroll = new ScrollView(this);
    content = ui.col();
    ui.pad(content, 12, 8, 12, 88);
    scroll.addView(content);
    stage.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

    int primaryContainer = Color.parseColor(ui.dark ? "#184974" : "#D1E4FF");
    int onPrimaryContainer = Color.parseColor(ui.dark ? "#D1E4FF" : "#184974");
    ExtendedFloatingActionButton fab = new ExtendedFloatingActionButton(this);
    fab.setText("新增借贷");
    fab.setIconResource(R.drawable.reference_ic_action_add);
    fab.setIconTint(ColorStateList.valueOf(onPrimaryContainer));
    fab.setTextColor(onPrimaryContainer);
    fab.setBackgroundTintList(ColorStateList.valueOf(primaryContainer));
    fab.setRippleColor(ColorStateList.valueOf(withAlpha(ui.accent, 30)));
    fab.setOnClickListener(v -> showCreateDialog());
    FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(-2, -2);
    fabLp.gravity = Gravity.BOTTOM | Gravity.END;
    fabLp.setMargins(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
    stage.addView(fab, fabLp);

    refresh();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (ui != null) refresh();
  }

  private void refresh() {
    content.removeAllViews();
    LoanStore.LoanSummary summary;
    List<LoanStore.LoanRecord> loans;
    Map<String, String> accountNames;
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      LoanStore.ensure(db);
      summary = LoanStore.summary(db);
      loans = queryByTab(db, selectedTab);
      accountNames = loadAccountNames(db);
    } catch (Exception ex) {
      Toast.makeText(
              this,
              "读取借贷记录失败：" + (ex.getMessage() == null ? "未知错误" : ex.getMessage()),
              Toast.LENGTH_LONG)
          .show();
      summary = new LoanStore.LoanSummary(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0);
      loans = new ArrayList<>();
      accountNames = new HashMap<>();
    }

    content.addView(buildSummaryCard(summary));
    ui.gap(content, 12);
    content.addView(buildTabs());
    ui.gap(content, 12);

    if (loans.isEmpty()) {
      LinearLayout empty = ui.col();
      ui.pad(empty, 24, 36, 24, 36);
      empty.setGravity(Gravity.CENTER_HORIZONTAL);
      LottieAnimationView lottie = new LottieAnimationView(this);
      lottie.setAnimation("reference_puzzle.json");
      lottie.setRepeatCount(LottieDrawable.INFINITE);
      lottie.playAnimation();
      empty.addView(lottie, new LinearLayout.LayoutParams(ui.dp(180), ui.dp(180)));
      ui.gap(empty, 12);
      TextView emptyTitle = ui.label("暂无借贷记录", 14, ui.muted, false);
      emptyTitle.setGravity(Gravity.CENTER);
      empty.addView(emptyTitle);
      ui.gap(empty, 4);
      TextView emptySub = ui.label("点击右下角「新增借贷」开始记录", 12, ui.muted, false);
      emptySub.setGravity(Gravity.CENTER);
      empty.addView(emptySub);
      content.addView(empty);
      return;
    }

    int count = loans.size();
    for (int i = 0; i < count; i++) {
      LoanStore.LoanRecord loan = loans.get(i);
      int mode = count == 1 ? 3 : (i == 0 ? 0 : (i == count - 1 ? 2 : 1));
      content.addView(buildLoanCard(loan, accountNames, mode));
      if (i + 1 < count) ui.gap(content, 2);
    }
  }

  private List<LoanStore.LoanRecord> queryByTab(SQLiteDatabase db, int tab) {
    switch (tab) {
      case TAB_LEND:
        return LoanStore.listLoans(db, LoanStore.TYPE_LEND_OUT, LoanStore.STATUS_OPEN);
      case TAB_BORROW:
        return LoanStore.listLoans(db, LoanStore.TYPE_BORROW_IN, LoanStore.STATUS_OPEN);
      case TAB_SETTLED:
        return LoanStore.listLoans(db, "all", LoanStore.STATUS_SETTLED);
      case TAB_ALL:
      default:
        return LoanStore.listLoans(db, "all", "all");
    }
  }

  private View buildSummaryCard(LoanStore.LoanSummary s) {
    LinearLayout card = ui.col();
    card.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(card, 16, 16, 16, 16);

    TextView netTitle = ui.label("净借贷（应收 - 应付）", 12, ui.muted, false);
    card.addView(netTitle);
    ui.gap(card, 4);

    int netColor =
        s.netBalance.signum() > 0
            ? positiveColor()
            : (s.netBalance.signum() < 0 ? negativeColor() : ui.text);
    String netPrefix = s.netBalance.signum() > 0 ? "+" : "";
    card.addView(
        ui.label(netPrefix + "¥" + s.netBalance.toPlainString(), 24, netColor, true));

    ui.gap(card, 14);
    LinearLayout cols = ui.row();

    LinearLayout left = ui.col();
    left.addView(ui.label("借出待收 (应收)", 12, ui.muted, false));
    ui.gap(left, 2);
    left.addView(ui.label("¥" + s.receivable.toPlainString(), 16, positiveColor(), true));
    cols.addView(left, new LinearLayout.LayoutParams(0, -2, 1));

    LinearLayout right = ui.col();
    right.addView(ui.label("借入待还 (应付)", 12, ui.muted, false));
    ui.gap(right, 2);
    right.addView(ui.label("¥" + s.payable.toPlainString(), 16, negativeColor(), true));
    cols.addView(right, new LinearLayout.LayoutParams(0, -2, 1));

    card.addView(cols);
    return card;
  }

  private View buildTabs() {
    LinearLayout row = ui.row();
    int primaryContainer = Color.parseColor(ui.dark ? "#184974" : "#D1E4FF");
    int onPrimaryContainer = Color.parseColor(ui.dark ? "#D1E4FF" : "#184974");
    String[] labels = {"全部", "借出", "借入", "已结清"};
    for (int i = 0; i < labels.length; i++) {
      final int tab = i;
      boolean active = selectedTab == tab;
      TextView chip = ui.label(labels[i], 13, active ? onPrimaryContainer : ui.muted, active);
      chip.setGravity(Gravity.CENTER);
      chip.setBackground(ui.shape(active ? primaryContainer : ui.surface, 18f));
      ui.pad(chip, 10, 8, 10, 8);
      chip.setOnClickListener(
          v -> {
            if (selectedTab != tab) {
              selectedTab = tab;
              refresh();
            }
          });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
      if (i + 1 < labels.length) lp.rightMargin = ui.dp(8);
      row.addView(chip, lp);
    }
    return row;
  }

  private View buildLoanCard(
      LoanStore.LoanRecord loan, Map<String, String> accountNames, int mode) {
    LinearLayout card = ui.col();
    card.setBackground(ui.segmentedShape(ui.surface, mode));
    ui.pad(card, 16, 14, 16, 14);
    card.setOnClickListener(v -> showDetailDialog(loan.id));

    LinearLayout top = ui.row();
    boolean lend = loan.isLendOut();
    int badgeColor = lend ? positiveColor() : negativeColor();
    TextView typeBadge = ui.label(lend ? "借出" : "借入", 11, badgeColor, true);
    typeBadge.setBackground(ui.shape(withAlpha(badgeColor, 34), 8f));
    ui.pad(typeBadge, 8, 3, 8, 3);
    LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(-2, -2);
    badgeLp.rightMargin = ui.dp(8);
    top.addView(typeBadge, badgeLp);

    TextView party = ui.label(loan.counterparty, 16, ui.text, true);
    top.addView(party, new LinearLayout.LayoutParams(0, -2, 1));

    String statusText = loan.isSettled() ? "已结清" : (lend ? "待收" : "待还");
    int statusColor = loan.isSettled() ? ui.muted : badgeColor;
    TextView amountView =
        ui.label(
            loan.isSettled()
                ? "已结清"
                : (statusText + " ¥" + loan.remainingAmount.toPlainString()),
            15,
            statusColor,
            true);
    top.addView(amountView);
    card.addView(top);

    ui.gap(card, 8);
    StringBuilder sub = new StringBuilder();
    sub.append("本金 ¥").append(loan.principalAmount.toPlainString());
    if (loan.interestAmount.signum() > 0) {
      sub.append(" · 约定利息 ¥").append(loan.interestAmount.toPlainString());
    }
    sub.append(" · ").append(formatDate(loan.occurredAt));
    if (loan.dueAt > 0) {
      sub.append(" · 到期 ").append(formatDate(loan.dueAt));
    }
    card.addView(ui.label(sub.toString(), 12, ui.muted, false));

    String accName = loan.accountId.isEmpty() ? "" : accountNames.get(loan.accountId);
    if ((accName != null && !accName.isEmpty()) || !loan.note.isEmpty()) {
      ui.gap(card, 4);
      StringBuilder extra = new StringBuilder();
      if (accName != null && !accName.isEmpty()) {
        extra.append("账户: ").append(accName);
      }
      if (!loan.note.isEmpty()) {
        if (extra.length() > 0) extra.append(" · ");
        extra.append(loan.note);
      }
      card.addView(ui.label(extra.toString(), 12, ui.muted, false));
    }
    return card;
  }

  private void showCreateDialog() {
    ScrollView scroll = new ScrollView(this);
    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 8);
    scroll.addView(form);

    final String[] selectedType = {LoanStore.TYPE_LEND_OUT};
    LinearLayout typeRow = ui.row();
    TextView lendBtn = ui.label("借出 (别人欠我)", 13, ui.accent, true);
    TextView borrowBtn = ui.label("借入 (我欠别人)", 13, ui.muted, false);
    lendBtn.setGravity(Gravity.CENTER);
    borrowBtn.setGravity(Gravity.CENTER);
    Runnable syncTypeUi =
        () -> {
          boolean lend = LoanStore.TYPE_LEND_OUT.equals(selectedType[0]);
          lendBtn.setTextColor(lend ? ui.accent : ui.muted);
          lendBtn.setTypeface(Typeface.DEFAULT, lend ? Typeface.BOLD : Typeface.NORMAL);
          lendBtn.setBackground(ui.shape(lend ? ui.accentSoft : ui.surface, 12f));
          borrowBtn.setTextColor(!lend ? ui.accent : ui.muted);
          borrowBtn.setTypeface(Typeface.DEFAULT, !lend ? Typeface.BOLD : Typeface.NORMAL);
          borrowBtn.setBackground(ui.shape(!lend ? ui.accentSoft : ui.surface, 12f));
        };
    ui.pad(lendBtn, 10, 10, 10, 10);
    ui.pad(borrowBtn, 10, 10, 10, 10);
    lendBtn.setOnClickListener(
        v -> {
          selectedType[0] = LoanStore.TYPE_LEND_OUT;
          syncTypeUi.run();
        });
    borrowBtn.setOnClickListener(
        v -> {
          selectedType[0] = LoanStore.TYPE_BORROW_IN;
          syncTypeUi.run();
        });
    LinearLayout.LayoutParams lpLeft = new LinearLayout.LayoutParams(0, -2, 1);
    lpLeft.rightMargin = ui.dp(8);
    typeRow.addView(lendBtn, lpLeft);
    typeRow.addView(borrowBtn, new LinearLayout.LayoutParams(0, -2, 1));
    syncTypeUi.run();
    form.addView(typeRow);

    ui.gap(form, 10);
    EditText partyInput = inputField(form, "往来对象（如：张三）", "", false);
    EditText principalInput = inputField(form, "本金金额", "", true);
    EditText interestInput = inputField(form, "约定利息（可选，默认 0）", "", true);

    List<AccountOption> accounts = loadAccountOptions();
    form.addView(ui.label("关联账户（可选，同步调整余额）", 12, ui.muted, false));
    Spinner accountSpinner = new Spinner(this);
    accountSpinner.setAdapter(
        new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, accounts));
    form.addView(accountSpinner);

    Calendar occurredCal = Calendar.getInstance();
    final long[] dueAt = {0L};
    ui.gap(form, 8);
    TextView occurredBtn =
        dateButton(form, "发生日期: " + formatDate(occurredCal.getTimeInMillis()), null);
    occurredBtn.setOnClickListener(
        v ->
            pickDate(
                occurredCal,
                picked -> {
                  occurredCal.setTimeInMillis(picked);
                  occurredBtn.setText("发生日期: " + formatDate(picked));
                },
                null));

    ui.gap(form, 6);
    Calendar dueCal = Calendar.getInstance();
    TextView dueBtn = dateButton(form, "到期日期: 未设置（点击选择）", null);
    dueBtn.setOnClickListener(
        v ->
            pickDate(
                dueCal,
                picked -> {
                  dueAt[0] = picked;
                  dueCal.setTimeInMillis(picked);
                  dueBtn.setText("到期日期: " + formatDate(picked) + "（长按清除）");
                },
                () -> {
                  dueAt[0] = 0L;
                  dueBtn.setText("到期日期: 未设置（点击选择）");
                }));
    dueBtn.setOnLongClickListener(
        v -> {
          dueAt[0] = 0L;
          dueBtn.setText("到期日期: 未设置（点击选择）");
          return true;
        });

    ui.gap(form, 8);
    EditText noteInput = inputField(form, "备注（可选）", "", false);

    AlertDialog dialog =
        new MaterialAlertDialogBuilder(this)
            .setTitle("新增借贷")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create();
    dialog.setOnShowListener(
        d ->
            dialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      try {
                        String party = partyInput.getText().toString().trim();
                        BigDecimal principal =
                            MoneyValues.parse(principalInput.getText().toString().trim(), false);
                        String interestRaw = interestInput.getText().toString().trim();
                        BigDecimal interest =
                            interestRaw.isEmpty()
                                ? BigDecimal.ZERO
                                : MoneyValues.parse(interestRaw, false);
                        AccountOption acc =
                            (AccountOption) accountSpinner.getSelectedItem();
                        String accountId = acc == null ? "" : acc.id;
                        String note = noteInput.getText().toString().trim();

                        try (Ledger ledger = new Ledger(this)) {
                          SQLiteDatabase db = ledger.getWritableDatabase();
                          LoanStore.createLoan(
                              this,
                              db,
                              selectedType[0],
                              party,
                              principal,
                              interest,
                              accountId,
                              occurredCal.getTimeInMillis(),
                              dueAt[0],
                              note,
                              !accountId.isEmpty());
                        }
                        dialog.dismiss();
                        refresh();
                        Toast.makeText(this, "已保存借贷记录", Toast.LENGTH_SHORT).show();
                      } catch (Exception ex) {
                        Toast.makeText(
                                this, "保存失败：" + ex.getMessage(), Toast.LENGTH_LONG)
                            .show();
                      }
                    }));
    dialog.show();
  }

  private void showDetailDialog(String loanId) {
    LoanStore.LoanRecord loan;
    List<LoanStore.LoanRepayment> repayments;
    Map<String, String> accountNames;
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      LoanStore.ensure(db);
      loan = LoanStore.getLoan(db, loanId);
      if (loan == null) {
        refresh();
        return;
      }
      repayments = LoanStore.listRepayments(db, loanId);
      accountNames = loadAccountNames(db);
    }

    ScrollView scroll = new ScrollView(this);
    LinearLayout body = ui.col();
    ui.pad(body, 20, 8, 20, 8);
    scroll.addView(body);

    String typeLabel = loan.isLendOut() ? "借出 (应收)" : "借入 (应付)";
    String statusLabel = loan.isSettled() ? "已结清" : "进行中";
    addDetailLine(body, "类型 / 状态", typeLabel + " · " + statusLabel);
    addDetailLine(body, "往来对象", loan.counterparty);
    addDetailLine(body, "本金", "¥" + loan.principalAmount.toPlainString());
    addDetailLine(
        body,
        loan.isLendOut() ? "待收余额" : "待还余额",
        "¥" + loan.remainingAmount.toPlainString());
    if (loan.interestAmount.signum() > 0) {
      addDetailLine(body, "约定利息", "¥" + loan.interestAmount.toPlainString());
    }
    addDetailLine(body, "发生日期", formatDate(loan.occurredAt));
    if (loan.dueAt > 0) {
      addDetailLine(body, "到期日期", formatDate(loan.dueAt));
    }
    if (!loan.accountId.isEmpty()) {
      String name = accountNames.get(loan.accountId);
      addDetailLine(body, "关联账户", name != null ? name : loan.accountId);
    }
    if (!loan.note.isEmpty()) {
      addDetailLine(body, "备注", loan.note);
    }

    ui.gap(body, 10);
    body.addView(
        ui.label(
            (loan.isLendOut() ? "收款记录" : "还款记录") + " (" + repayments.size() + ")",
            13,
            ui.accent,
            true));
    ui.gap(body, 6);

    if (repayments.isEmpty()) {
      body.addView(ui.label("暂无记录", 12, ui.muted, false));
    } else {
      for (LoanStore.LoanRepayment r : repayments) {
        LinearLayout item = ui.col();
        item.setBackground(ui.shape(ui.surface, 10f));
        ui.pad(item, 12, 8, 12, 8);
        String title =
            formatDate(r.occurredAt)
                + " · 本金 ¥"
                + r.amount.toPlainString()
                + (r.interestAmount.signum() > 0
                    ? " · 利息 ¥" + r.interestAmount.toPlainString()
                    : "");
        item.addView(ui.label(title, 13, ui.text, true));
        String acc = r.accountId.isEmpty() ? "" : accountNames.get(r.accountId);
        if ((acc != null && !acc.isEmpty()) || !r.note.isEmpty()) {
          StringBuilder sub = new StringBuilder();
          if (acc != null && !acc.isEmpty()) sub.append("账户: ").append(acc);
          if (!r.note.isEmpty()) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append(r.note);
          }
          item.addView(ui.label(sub.toString(), 11, ui.muted, false));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = ui.dp(6);
        body.addView(item, lp);
      }
    }

    MaterialAlertDialogBuilder builder =
        new MaterialAlertDialogBuilder(this)
            .setTitle(loan.counterparty)
            .setView(scroll)
            .setNeutralButton("删除", (d, w) -> confirmDelete(loan, repayments))
            .setNegativeButton("关闭", null);

    if (!loan.isSettled()) {
      String actionTitle = loan.isLendOut() ? "记一笔收款" : "记一笔还款";
      builder.setPositiveButton(actionTitle, (d, w) -> showRepaymentDialog(loan));
    }
    builder.show();
  }

  private void showRepaymentDialog(LoanStore.LoanRecord loan) {
    ScrollView scroll = new ScrollView(this);
    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 8);
    scroll.addView(form);

    String actionLabel = loan.isLendOut() ? "收款" : "还款";
    form.addView(
        ui.label(
            "当前" + (loan.isLendOut() ? "待收" : "待还") + "本金: ¥" + loan.remainingAmount.toPlainString(),
            13,
            ui.muted,
            false));
    ui.gap(form, 8);

    EditText amountInput =
        inputField(form, actionLabel + "本金", loan.remainingAmount.toPlainString(), true);
    EditText interestInput = inputField(form, "利息（可选，默认 0）", "", true);

    List<AccountOption> accounts = loadAccountOptions();
    form.addView(ui.label("关联账户（可选，同步调整余额）", 12, ui.muted, false));
    Spinner accountSpinner = new Spinner(this);
    accountSpinner.setAdapter(
        new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, accounts));
    if (!loan.accountId.isEmpty()) {
      for (int i = 0; i < accounts.size(); i++) {
        if (loan.accountId.equals(accounts.get(i).id)) {
          accountSpinner.setSelection(i);
          break;
        }
      }
    }
    form.addView(accountSpinner);

    ui.gap(form, 8);
    Calendar cal = Calendar.getInstance();
    TextView dateBtn = dateButton(form, actionLabel + "日期: " + formatDate(cal.getTimeInMillis()), null);
    dateBtn.setOnClickListener(
        v ->
            pickDate(
                cal,
                picked -> {
                  cal.setTimeInMillis(picked);
                  dateBtn.setText(actionLabel + "日期: " + formatDate(picked));
                },
                null));

    ui.gap(form, 8);
    EditText noteInput = inputField(form, "备注（可选）", "", false);

    AlertDialog dialog =
        new MaterialAlertDialogBuilder(this)
            .setTitle("记一笔" + actionLabel)
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("确认", null)
            .create();
    dialog.setOnShowListener(
        d ->
            dialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      try {
                        String amtRaw = amountInput.getText().toString().trim();
                        BigDecimal amount =
                            amtRaw.isEmpty()
                                ? BigDecimal.ZERO
                                : MoneyValues.parse(amtRaw, false);
                        String intRaw = interestInput.getText().toString().trim();
                        BigDecimal interest =
                            intRaw.isEmpty()
                                ? BigDecimal.ZERO
                                : MoneyValues.parse(intRaw, false);
                        AccountOption acc =
                            (AccountOption) accountSpinner.getSelectedItem();
                        String accountId = acc == null ? "" : acc.id;
                        String note = noteInput.getText().toString().trim();

                        try (Ledger ledger = new Ledger(this)) {
                          SQLiteDatabase db = ledger.getWritableDatabase();
                          LoanStore.recordRepayment(
                              this,
                              db,
                              loan.id,
                              amount,
                              interest,
                              accountId,
                              cal.getTimeInMillis(),
                              note,
                              !accountId.isEmpty());
                        }
                        dialog.dismiss();
                        refresh();
                        Toast.makeText(this, "已记录" + actionLabel, Toast.LENGTH_SHORT).show();
                      } catch (Exception ex) {
                        Toast.makeText(
                                this, "记录失败：" + ex.getMessage(), Toast.LENGTH_LONG)
                            .show();
                      }
                    }));
    dialog.show();
  }

  private void confirmDelete(
      LoanStore.LoanRecord loan, List<LoanStore.LoanRepayment> repayments) {
    boolean hasLinkedAccount = !loan.accountId.isEmpty();
    if (!hasLinkedAccount) {
      for (LoanStore.LoanRepayment r : repayments) {
        if (!r.accountId.isEmpty()) {
          hasLinkedAccount = true;
          break;
        }
      }
    }

    LinearLayout box = ui.col();
    ui.pad(box, 20, 8, 20, 4);
    box.addView(
        ui.label("确定删除「" + loan.counterparty + "」的借贷记录及其所有收还款记录吗？", 14, ui.text, false));

    CheckBox reverseCheck = null;
    if (hasLinkedAccount) {
      ui.gap(box, 8);
      reverseCheck = new CheckBox(this);
      reverseCheck.setText("同时撤回关联账户余额变动");
      reverseCheck.setChecked(true);
      reverseCheck.setTextColor(ui.text);
      reverseCheck.setButtonTintList(ColorStateList.valueOf(ui.accent));
      box.addView(reverseCheck);
    }

    final CheckBox finalReverseCheck = reverseCheck;
    new MaterialAlertDialogBuilder(this)
        .setTitle("删除借贷")
        .setView(box)
        .setNegativeButton("取消", null)
        .setPositiveButton(
            "删除",
            (d, w) -> {
              boolean reverse = finalReverseCheck != null && finalReverseCheck.isChecked();
              try {
                boolean deleted;
                try (Ledger ledger = new Ledger(this)) {
                  deleted =
                      LoanStore.deleteLoan(
                          this, ledger.getWritableDatabase(), loan.id, reverse);
                }
                refresh();
                Toast.makeText(
                        this,
                        deleted ? "已删除" : "借贷记录已不存在",
                        Toast.LENGTH_SHORT)
                    .show();
              } catch (Exception ex) {
                Toast.makeText(
                        this,
                        "删除失败：" + (ex.getMessage() == null ? "未知错误" : ex.getMessage()),
                        Toast.LENGTH_LONG)
                    .show();
              }
            })
        .show();
  }

  private void addDetailLine(LinearLayout parent, String label, String value) {
    LinearLayout row = ui.row();
    ui.pad(row, 0, 4, 0, 4);
    TextView left = ui.label(label, 13, ui.muted, false);
    row.addView(left, new LinearLayout.LayoutParams(ui.dp(92), -2));
    TextView right = ui.label(value, 14, ui.text, false);
    row.addView(right, new LinearLayout.LayoutParams(0, -2, 1));
    parent.addView(row);
  }

  private EditText inputField(LinearLayout parent, String hint, String value, boolean decimal) {
    EditText e = new EditText(this);
    e.setSingleLine(true);
    e.setHint(hint);
    e.setText(value);
    e.setTextColor(ui.text);
    e.setHintTextColor(ui.muted);
    if (decimal) {
      e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    }
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = ui.dp(8);
    parent.addView(e, lp);
    return e;
  }

  private TextView dateButton(LinearLayout parent, String text, Runnable onClick) {
    TextView btn = ui.label(text, 13, ui.accent, true);
    btn.setBackground(ui.shape(ui.surface, 10f));
    ui.pad(btn, 12, 10, 12, 10);
    if (onClick != null) btn.setOnClickListener(v -> onClick.run());
    parent.addView(btn, new LinearLayout.LayoutParams(-1, -2));
    return btn;
  }

  private void pickDate(Calendar current, LongConsumer onPicked, Runnable onClear) {
    DatePickerDialog picker =
        new DatePickerDialog(
            this,
            (view, year, month, dayOfMonth) -> {
              Calendar next = Calendar.getInstance();
              next.set(year, month, dayOfMonth, 12, 0, 0);
              next.set(Calendar.MILLISECOND, 0);
              onPicked.accept(next.getTimeInMillis());
            },
            current.get(Calendar.YEAR),
            current.get(Calendar.MONTH),
            current.get(Calendar.DAY_OF_MONTH));
    if (onClear != null) {
      picker.setButton(
          DatePickerDialog.BUTTON_NEUTRAL, "清除", (d, w) -> onClear.run());
    }
    picker.show();
  }

  private List<AccountOption> loadAccountOptions() {
    List<AccountOption> options = new ArrayList<>();
    options.add(new AccountOption("", "不关联账户", "0.00"));
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      try (Cursor c =
          db.rawQuery(
              "SELECT id,name,balance FROM asset_accounts ORDER BY sort_order ASC, rowid ASC",
              null)) {
        while (c.moveToNext()) {
          options.add(new AccountOption(c.getString(0), c.getString(1), c.getString(2)));
        }
      }
    } catch (Exception ignored) {
    }
    return options;
  }

  private Map<String, String> loadAccountNames(SQLiteDatabase db) {
    Map<String, String> names = new HashMap<>();
    try (Cursor c = db.rawQuery("SELECT id,name FROM asset_accounts", null)) {
      while (c.moveToNext()) {
        names.put(c.getString(0), c.getString(1));
      }
    } catch (Exception ignored) {
    }
    return names;
  }

  private String formatDate(long millis) {
    return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(millis));
  }

  private int positiveColor() {
    return Color.parseColor(ui.dark ? "#5DD4B1" : "#0D7A5F");
  }

  private int negativeColor() {
    return Color.parseColor(ui.dark ? "#FFB4AB" : "#BA1A1A");
  }

  private static int withAlpha(int color, int alpha) {
    return (color & 0x00FFFFFF) | (alpha << 24);
  }

  private interface LongConsumer {
    void accept(long value);
  }
}
