package cn.localledger.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 收款 / 付款确认页（对齐小星记账 detail.PreIncomeConfirmActivity）。
 *
 * <p>金额居中大字可改（多笔时不可改）、收款账户、收款日期与时间；多笔时可勾选合并为一笔明细。
 */
public final class PreSettleActivity extends Activity {
  private static final String EXTRA_KIND = "kind";
  private static final String EXTRA_IDS = "ids";
  private static final String EXTRA_AMOUNT = "amount";

  private SettingsUi ui;
  private String kind = PreStore.KIND_INCOME;
  private ArrayList<String> ids = new ArrayList<>();
  private BigDecimal presetAmount;
  private final Calendar occurred = Calendar.getInstance();
  private String accountId = "";
  private EditText amountInput;
  private TextView accountValue;
  private TextView dateValue;
  private TextView timeValue;

  public static void start(Activity activity, String kind, List<String> ids, BigDecimal amount) {
    Intent intent = new Intent(activity, PreSettleActivity.class);
    intent.putExtra(EXTRA_KIND, kind);
    intent.putStringArrayListExtra(EXTRA_IDS, new ArrayList<>(ids));
    if (amount != null) intent.putExtra(EXTRA_AMOUNT, amount.toPlainString());
    activity.startActivity(intent);
  }

  private boolean receivable() {
    return PreStore.KIND_INCOME.equals(kind);
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);
    kind = getIntent().getStringExtra(EXTRA_KIND);
    if (!PreStore.KIND_EXPENSE.equals(kind)) kind = PreStore.KIND_INCOME;
    ArrayList<String> incoming = getIntent().getStringArrayListExtra(EXTRA_IDS);
    if (incoming != null) {
      Set<String> unique = new LinkedHashSet<>();
      for (String id : incoming) {
        if (id != null && !id.trim().isEmpty()) unique.add(id.trim());
      }
      ids = new ArrayList<>(unique);
    }
    String preset = getIntent().getStringExtra(EXTRA_AMOUNT);
    if (preset != null && !preset.isEmpty()) {
      try {
        presetAmount = MoneyValues.parse(preset, false);
      } catch (RuntimeException ignored) {
        presetAmount = null;
      }
    }

    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();
    setContentView(root);

    LinearLayout bar = ui.toolbar(receivable() ? "收款" : "付款", this::finish);
    root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

    LinearLayout body = ui.col();
    body.setGravity(Gravity.CENTER_HORIZONTAL);
    ui.pad(body, 16, 8, 16, 16);

    TextView title = ui.label(receivable() ? "收款金额" : "付款金额", 13, ui.muted, false);
    title.setGravity(Gravity.CENTER);
    body.addView(title);

    amountInput = new EditText(this);
    amountInput.setInputType(
        InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    amountInput.setTextSize(34);
    amountInput.setTextColor(ui.text);
    amountInput.setGravity(Gravity.CENTER);
    amountInput.setBackground(null);
    amountInput.setSingleLine(true);
    LinearLayout.LayoutParams amountLp = new LinearLayout.LayoutParams(-1, -2);
    amountLp.topMargin = ui.dp(4);
    amountLp.bottomMargin = ui.dp(20);
    body.addView(amountInput, amountLp);

    List<String> accountIds = new ArrayList<>();
    List<String> accountLabels = new ArrayList<>();
    accountIds.add("");
    accountLabels.add("不关联账户");
    String defaultAccount = "";
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      PreStore.ensure(db);
      try (Cursor c =
          db.rawQuery(
              "SELECT id, name, account_group FROM asset_accounts ORDER BY sort_order, rowid",
              null)) {
        while (c.moveToNext()) {
          accountIds.add(c.getString(0));
          accountLabels.add(c.getString(1) + " · " + c.getString(2));
        }
      }
      BigDecimal selectedTotal = BigDecimal.ZERO;
      int pendingMatched = 0;
      for (String id : ids) {
        PreStore.Item item = PreStore.find(db, id);
        if (item == null) continue;
        if (defaultAccount.isEmpty() && !item.accountId.isEmpty()) {
          defaultAccount = item.accountId;
        }
        if (item.pending()) {
          selectedTotal = selectedTotal.add(item.amount);
          pendingMatched++;
        }
      }
      if (presetAmount == null && pendingMatched > 0) {
        presetAmount = selectedTotal;
      }
    }
    amountInput.setText(presetAmount != null ? PreActivity.formatMoney(presetAmount) : "0.00");
    amountInput.setSelection(amountInput.getText().length());
    accountId = accountIds.contains(defaultAccount) ? defaultAccount : "";

    body.addView(
        buildCard(true, accountLabels, accountIds),
        new LinearLayout.LayoutParams(-1, -2));

    ui.gap(body, 10);
    body.addView(buildDateTimeCard(), new LinearLayout.LayoutParams(-1, -2));

    final MaterialCheckBox mergeCheck = new MaterialCheckBox(this);
    mergeCheck.setText(receivable() ? "合并为一笔收入明细" : "合并为一笔支出明细");
    mergeCheck.setTextSize(14f);
    mergeCheck.setTextColor(ui.text);
    mergeCheck.setButtonTintList(
        new ColorStateList(
            new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
            new int[] {ui.accent, ui.muted}));
    mergeCheck.setChecked(ids.size() > 1);
    if (ids.size() > 1) {
      LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-2, -2);
      mlp.topMargin = ui.dp(12);
      mlp.leftMargin = ui.dp(4);
      body.addView(mergeCheck, mlp);
      amountInput.setEnabled(false);
      amountInput.setTextColor(ui.muted);
    }

    MaterialButton save = ui.primaryButton(receivable() ? "确认收款" : "确认付款", null);
    save.setOnClickListener(
        v -> settle(ids.size() > 1 && mergeCheck.isChecked()));
    LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(-1, -2);
    saveLp.topMargin = ui.dp(24);
    body.addView(save, saveLp);

    if (ids.size() > 1) {
      TextView hint = ui.label("多笔收付款不支持修改金额", 12, ui.muted, false);
      hint.setGravity(Gravity.CENTER);
      ui.pad(hint, 0, 10, 0, 0);
      body.addView(hint);
    }

    root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
  }

  private LinearLayout buildCard(boolean accountCard, List<String> labels, List<String> values) {
    LinearLayout card = ui.col();
    card.setBackground(ui.shape(ui.surface, 16f));

    LinearLayout row = ui.row();
    ui.pad(row, 16, 14, 16, 14);
    TextView label = ui.label(receivable() ? "收款账户" : "付款账户", 15, ui.text, false);
    row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
    accountValue = ui.label("", 15, ui.muted, false);
    accountValue.setGravity(Gravity.END);
    row.addView(accountValue);
    row.setOnClickListener(
        v -> {
          int checked = Math.max(0, values.indexOf(accountId));
          new MaterialAlertDialogBuilder(this)
              .setTitle(receivable() ? "选择收款账户" : "选择付款账户")
              .setSingleChoiceItems(
                  labels.toArray(new String[0]),
                  checked,
                  (d, which) -> {
                    accountId = values.get(which);
                    refreshAccountText();
                    d.dismiss();
                  })
              .setNegativeButton("取消", null)
              .show();
        });
    card.addView(row);
    refreshAccountText();
    return card;
  }

  private LinearLayout buildDateTimeCard() {
    LinearLayout card = ui.col();
    card.setBackground(ui.shape(ui.surface, 16f));

    LinearLayout dateRow = ui.row();
    ui.pad(dateRow, 16, 14, 16, 14);
    dateRow.addView(
        ui.label(receivable() ? "收款日期" : "付款日期", 15, ui.text, false),
        new LinearLayout.LayoutParams(0, -2, 1));
    dateValue = ui.label("", 15, ui.muted, false);
    dateRow.addView(dateValue);
    dateRow.setOnClickListener(
        v ->
            new DatePickerDialog(
                    this,
                    (picker, y, m, d) -> {
                      occurred.set(Calendar.YEAR, y);
                      occurred.set(Calendar.MONTH, m);
                      occurred.set(Calendar.DAY_OF_MONTH, d);
                      refreshDateTimeText();
                    },
                    occurred.get(Calendar.YEAR),
                    occurred.get(Calendar.MONTH),
                    occurred.get(Calendar.DAY_OF_MONTH))
                .show());
    card.addView(dateRow);

    LinearLayout timeRow = ui.row();
    ui.pad(timeRow, 16, 14, 16, 14);
    timeRow.addView(
        ui.label(receivable() ? "收款时间" : "付款时间", 15, ui.text, false),
        new LinearLayout.LayoutParams(0, -2, 1));
    timeValue = ui.label("", 15, ui.muted, false);
    timeRow.addView(timeValue);
    timeRow.setOnClickListener(
        v ->
            new TimePickerDialog(
                    this,
                    (picker, h, m) -> {
                      occurred.set(Calendar.HOUR_OF_DAY, h);
                      occurred.set(Calendar.MINUTE, m);
                      occurred.set(Calendar.SECOND, 0);
                      occurred.set(Calendar.MILLISECOND, 0);
                      refreshDateTimeText();
                    },
                    occurred.get(Calendar.HOUR_OF_DAY),
                    occurred.get(Calendar.MINUTE),
                    true)
                .show());
    card.addView(timeRow);
    refreshDateTimeText();
    return card;
  }

  private void refreshAccountText() {
    if (accountValue == null) return;
    String name = "不关联账户";
    if (!accountId.isEmpty()) {
      try (Ledger ledger = new Ledger(this);
          Cursor c =
              ledger
                  .getReadableDatabase()
                  .rawQuery("SELECT name FROM asset_accounts WHERE id=?", new String[] {accountId})) {
        if (c.moveToFirst()) name = c.getString(0);
      }
    }
    accountValue.setText(name + "  ›");
  }

  private void refreshDateTimeText() {
    if (dateValue != null) {
      dateValue.setText(
          new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(occurred.getTime()) + "  ›");
    }
    if (timeValue != null) {
      timeValue.setText(
          new SimpleDateFormat("HH:mm", Locale.CHINA).format(occurred.getTime()) + "  ›");
    }
  }

  private void settle(boolean merge) {
    BigDecimal amount = null;
    if (ids.size() == 1) {
      try {
        amount = MoneyValues.parse(amountInput.getText().toString().trim(), false);
        if (amount.signum() <= 0) throw new IllegalArgumentException("金额须大于零");
      } catch (RuntimeException e) {
        Toast.makeText(this, "请输入正确的金额", Toast.LENGTH_SHORT).show();
        return;
      }
    }
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      PreStore.settle(this, db, ids, amount, accountId, occurred.getTimeInMillis(), merge);
    } catch (Exception e) {
      Toast.makeText(
              this,
              (receivable() ? "收款失败：" : "付款失败：")
                  + (e.getMessage() == null ? "未知错误" : e.getMessage()),
              Toast.LENGTH_LONG)
          .show();
      return;
    }
    try {
      LedgerWidgets.refreshAll(this);
    } catch (RuntimeException ignored) {
      // 桌面组件刷新失败不影响入账结果。
    }
    Toast.makeText(this, receivable() ? "收款成功" : "付款成功", Toast.LENGTH_SHORT).show();
    setResult(RESULT_OK);
    finish();
  }
}
