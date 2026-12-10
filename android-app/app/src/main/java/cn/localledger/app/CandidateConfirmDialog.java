package cn.localledger.app;

import android.app.Activity;
import android.database.sqlite.SQLiteDatabase;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Shared dialog for confirming or discarding auto-captured bill candidates with category, account, and remark. */
final class CandidateConfirmDialog {
  private CandidateConfirmDialog() {}

  static void show(Activity activity, String id, String amount, String direction, String status,
                   String source, String merchant, String suggested, String reason,
                   String method, String duplicate, String timeSource, long time, Runnable onChanged) {
    SettingsUi ui = SettingsUi.create(activity);
    int textColor = ui.text;
    int mutedColor = ui.muted;
    boolean incoming = "income".equals(direction);
    int amountColor = incoming ? BudgetUiKit.okColor(ui) : BudgetUiKit.errorColor(ui);

    LinearLayout box = new LinearLayout(activity);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8));

    LinearLayout summaryCard = ui.col();
    summaryCard.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(summaryCard, 14, 12, 14, 12);

    String prefix = source + "  " + (incoming ? "收入" : "支出") + "  ";
    String moneyText = "¥" + amount;
    SpannableStringBuilder headlineSpan = new SpannableStringBuilder(prefix + moneyText);
    headlineSpan.setSpan(
        new ForegroundColorSpan(amountColor),
        prefix.length(),
        headlineSpan.length(),
        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    TextView headline = new TextView(activity);
    headline.setText(headlineSpan);
    headline.setTextSize(16);
    headline.setTextColor(textColor);
    headline.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
    summaryCard.addView(headline);

    String dateText = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(time));
    TextView meta = new TextView(activity);
    meta.setText(dateText + " · " + status
        + (merchant.isEmpty() ? "" : "\n商户：" + merchant)
        + (method.isEmpty() ? "" : "\n付款方式：" + method)
        + "\n" + (reason.isEmpty() ? "待确认记录，请选择分类" : reason)
        + (duplicate.isEmpty() ? "" : "\n⚠ " + duplicate)
        + "\n" + ("transaction".equals(timeSource) ? "时间来自账单页面，请核对。" : "时间为识别时间，请核对。"));
    meta.setTextSize(13);
    meta.setTextColor(mutedColor);
    LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
    mp.topMargin = ui.dp(6);
    summaryCard.addView(meta, mp);
    box.addView(summaryCard);

    List<CategoryStore.Category> categories;
    Map<String, CategoryStore.Category> categoryLookup = new HashMap<>();
    List<AccountMatcher.AccountOption> accounts;
    String matchedAccountId;
    try (Ledger db = new Ledger(activity)) {
      SQLiteDatabase rdb = db.getReadableDatabase();
      categories = CategoryStore.list(rdb, incoming ? "income" : "expenses");
      categoryLookup = CategoryStore.byId(rdb);
      accounts = AccountMatcher.loadCnyAccounts(rdb);
      matchedAccountId = AccountMatcher.resolveAccountId(activity, rdb, method, source);
    }
    String initialId = (suggested == null || suggested.isEmpty()) ? "other" : suggested;
    String initialName = CategoryStore.displayName(categoryLookup, initialId);
    for (CategoryStore.Category c : categories) {
      if (c.id.equals(initialId)) {
        initialName = c.name;
        break;
      }
    }
    final String[] selectedCategory = new String[]{initialId};
    final String[] selectedAccountId = new String[]{matchedAccountId};

    TextView catHeader = new TextView(activity);
    catHeader.setText("分类（可修改）：" + initialName);
    catHeader.setTextSize(13);
    catHeader.setTextColor(ui.accent);
    catHeader.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
    LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(-1, -2);
    chp.topMargin = ui.dp(14);
    chp.bottomMargin = ui.dp(6);
    box.addView(catHeader, chp);

    box.addView(CategoryPicker.createCategoryGrid(
        activity, categories, initialId, incoming, 4, cat -> {
          selectedCategory[0] = cat.id;
          catHeader.setText("分类（可修改）：" + cat.name);
        }));

    // Account selector row
    LinearLayout accRow = ui.row();
    accRow.setMinimumHeight(ui.dp(48));
    accRow.setGravity(Gravity.CENTER_VERTICAL);
    accRow.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(accRow, 14, 8, 14, 8);
    accRow.addView(ui.label(incoming ? "收款账户" : "付款账户", 13, mutedColor, false),
        new LinearLayout.LayoutParams(-2, -2));
    TextView accValue = new TextView(activity);
    accValue.setTextSize(14);
    accValue.setTextColor(textColor);
    accValue.setGravity(Gravity.END);
    accValue.setSingleLine(true);
    accValue.setEllipsize(TextUtils.TruncateAt.END);
    accRow.addView(accValue, new LinearLayout.LayoutParams(0, -2, 1f));

    CheckBox rememberAccount = new CheckBox(activity);
    rememberAccount.setText("记住此支付方式的关联账户");
    rememberAccount.setTextColor(textColor);
    rememberAccount.setButtonTintList(BudgetUiKit.checkTintList(ui));

    Runnable refreshAccount = () -> {
      AccountMatcher.AccountOption opt = AccountMatcher.findById(accounts, selectedAccountId[0]);
      accValue.setText(opt != null ? (opt.displayLabel() + "  ›") : "不关联账户  ›");
      rememberAccount.setEnabled(!method.isEmpty() && opt != null);
      if (opt == null) rememberAccount.setChecked(false);
    };
    refreshAccount.run();

    accRow.setOnClickListener(v -> {
      ArrayList<String> accIds = new ArrayList<>();
      ArrayList<String> accLabels = new ArrayList<>();
      accIds.add("");
      accLabels.add("不关联账户");
      for (AccountMatcher.AccountOption opt : accounts) {
        accIds.add(opt.id);
        accLabels.add(opt.displayLabel());
      }
      new MaterialAlertDialogBuilder(activity)
          .setTitle(incoming ? "选择收款账户" : "选择付款账户")
          .setSingleChoiceItems(
              accLabels.toArray(new String[0]),
              Math.max(0, accIds.indexOf(selectedAccountId[0])),
              (dlg, which) -> {
                selectedAccountId[0] = accIds.get(which);
                refreshAccount.run();
                dlg.dismiss();
              })
          .setNegativeButton("取消", null)
          .show();
    });
    LinearLayout.LayoutParams arp = new LinearLayout.LayoutParams(-1, -2);
    arp.topMargin = ui.dp(10);
    box.addView(accRow, arp);

    // Remark input
    LinearLayout remarkBox = ui.col();
    remarkBox.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(remarkBox, 14, 6, 14, 6);
    EditText remarkInput = new EditText(activity);
    remarkInput.setBackground(null);
    remarkInput.setHint("添加账单备注（选填）...");
    remarkInput.setHintTextColor(mutedColor);
    remarkInput.setTextColor(textColor);
    remarkInput.setTextSize(14);
    remarkInput.setInputType(InputType.TYPE_CLASS_TEXT);
    remarkInput.setSingleLine(true);
    remarkBox.addView(remarkInput);
    LinearLayout.LayoutParams rmp = new LinearLayout.LayoutParams(-1, -2);
    rmp.topMargin = ui.dp(8);
    box.addView(remarkBox, rmp);

    CheckBox remember = new CheckBox(activity);
    remember.setText("记住此商户的分类");
    remember.setTextColor(textColor);
    remember.setButtonTintList(BudgetUiKit.checkTintList(ui));
    remember.setEnabled(!merchant.isEmpty() && !status.contains("退款"));
    LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
    rp.topMargin = ui.dp(6);
    box.addView(remember, rp);

    if (!method.isEmpty()) {
      LinearLayout.LayoutParams rap = new LinearLayout.LayoutParams(-1, -2);
      rap.topMargin = ui.dp(2);
      box.addView(rememberAccount, rap);
    }

    ScrollView scroll = new ScrollView(activity);
    scroll.addView(box);

    new MaterialAlertDialogBuilder(activity)
        .setTitle("确认识别结果")
        .setView(scroll)
        .setPositiveButton("确认入账", (d, w) -> {
          try (Ledger l = new Ledger(activity)) {
            l.confirm(
                id,
                selectedCategory[0],
                remember.isChecked(),
                selectedAccountId[0],
                remarkInput.getText().toString(),
                rememberAccount.isChecked());
            LedgerWidgets.refreshAllAsync(activity);
            if (onChanged != null) onChanged.run();
          } catch (Exception e) {
            Toast.makeText(activity, "保存失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
          }
        })
        .setNegativeButton("删除候选", (d, w) -> {
          try (Ledger l = new Ledger(activity)) {
            l.getWritableDatabase().delete("candidates", "id=?", new String[]{id});
            if (onChanged != null) onChanged.run();
          }
        })
        .setNeutralButton("取消", null)
        .show();
  }
}
