package cn.localledger.app;

import android.app.Activity;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONObject;

public final class EditBillDialog {
  static String display(String code) {
    return CategoryNames.display(code);
  }

  static EditText field(android.content.Context c, LinearLayout form, String title, String value, int input) {
    TextView t = new TextView(c);
    t.setText(title);
    t.setTextSize(12);
    form.addView(t);
    EditText e = new EditText(c);
    e.setSingleLine(true);
    e.setInputType(input);
    e.setText(value);
    form.addView(e);
    return e;
  }

  private static View hairlineDivider(SettingsUi ui) {
    View v = new View(ui.activity);
    v.setBackgroundColor(BudgetUiKit.surfaceHighestColor(ui));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.5f)));
    lp.leftMargin = ui.dp(16);
    lp.rightMargin = ui.dp(16);
    v.setLayoutParams(lp);
    return v;
  }

  private static EditText detailRow(
      SettingsUi ui, LinearLayout parent, String label, String value, String hint, int inputType, boolean enabled) {
    LinearLayout row = ui.row();
    row.setMinimumHeight(ui.dp(52));
    ui.pad(row, 16, 6, 16, 6);

    TextView title = ui.label(label, 13, ui.muted, false);
    row.addView(title, new LinearLayout.LayoutParams(ui.dp(56), -2));

    EditText input = new EditText(ui.activity);
    input.setSingleLine(true);
    input.setBackground(null);
    input.setTextSize(14);
    input.setTextColor(enabled ? ui.text : ui.muted);
    input.setHintTextColor(ui.muted);
    input.setHint(hint);
    input.setInputType(inputType);
    input.setText(value);
    input.setEnabled(enabled);
    input.setPadding(0, ui.dp(6), 0, ui.dp(6));
    row.addView(input, new LinearLayout.LayoutParams(0, -2, 1f));
    parent.addView(row);
    return input;
  }

  private static Chip actionPillChip(SettingsUi ui) {
    Chip chip = new Chip(ui.activity);
    chip.setTextSize(13);
    chip.setChipMinHeight(ui.dp(32));
    chip.setEnsureMinTouchTargetSize(false);
    chip.setChipCornerRadius(ui.dp(16));
    chip.setChipStrokeWidth(0f);
    chip.setChipStartPadding(ui.dp(8));
    chip.setChipEndPadding(ui.dp(8));
    chip.setMinHeight(ui.dp(32));
    return chip;
  }

  private static void stylePillChip(Chip chip, SettingsUi ui, boolean active) {
    int bg = active ? (ui.dark ? 0xFF184974 : 0xFFD1E4FF) : BudgetUiKit.surfaceHighColor(ui);
    int fg = active ? (ui.dark ? 0xFFD1E4FF : 0xFF184974) : ui.muted;
    chip.setChipBackgroundColor(ColorStateList.valueOf(bg));
    chip.setTextColor(fg);
  }

  private static void tintDialogButtons(AlertDialog dialog, SettingsUi ui) {
    Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
    if (pos != null) pos.setTextColor(ui.accent);
    Button neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
    if (neg != null) neg.setTextColor(ui.muted);
    Button neu = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
    if (neu != null) neu.setTextColor(ui.accent);
  }

  public static void show(Activity a, JSONObject original, Runnable refreshed) {
    if ("transfer".equals(original.optString("transactionType"))) {
      Toast.makeText(a, "请从转账详情编辑该记录", Toast.LENGTH_SHORT).show();
      return;
    }
    if (BillAccounting.refund(original)) {
      Refunds.edit(a, original, refreshed);
      return;
    }
    SettingsUi ui = SettingsUi.create(a);
    boolean managed = !original.optString("creditInstallmentId", "").isEmpty();
    boolean directionLocked = !original.optString("refundOf", "").isEmpty() || managed;

    LinearLayout form = ui.col();
    ui.pad(form, 16, 8, 16, 8);
    ScrollView scroll = new ScrollView(a);
    scroll.setVerticalScrollBarEnabled(false);
    scroll.addView(form);

    final int[] directionPos = new int[]{
        "income".equals(original.optString("transactionType")) ? 1 : 0
    };

    MaterialButtonToggleGroup dirGroup = new MaterialButtonToggleGroup(a);
    dirGroup.setSingleSelection(true);
    dirGroup.setSelectionRequired(true);
    int expBtnId = View.generateViewId();
    int incBtnId = View.generateViewId();
    MaterialButton expBtn =
        new MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
    expBtn.setId(expBtnId);
    expBtn.setText("支出");
    expBtn.setTextSize(13);
    expBtn.setInsetTop(0);
    expBtn.setInsetBottom(0);
    expBtn.setMinimumHeight(ui.dp(38));
    BudgetUiKit.styleToggleButton(expBtn, ui);
    expBtn.setEnabled(!directionLocked);

    MaterialButton incBtn =
        new MaterialButton(a, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
    incBtn.setId(incBtnId);
    incBtn.setText("收入");
    incBtn.setTextSize(13);
    incBtn.setInsetTop(0);
    incBtn.setInsetBottom(0);
    incBtn.setMinimumHeight(ui.dp(38));
    BudgetUiKit.styleToggleButton(incBtn, ui);
    incBtn.setEnabled(!directionLocked);

    dirGroup.addView(expBtn, new LinearLayout.LayoutParams(0, ui.dp(38), 1f));
    dirGroup.addView(incBtn, new LinearLayout.LayoutParams(0, ui.dp(38), 1f));
    dirGroup.check(directionPos[0] == 1 ? incBtnId : expBtnId);
    dirGroup.setEnabled(!directionLocked);
    form.addView(dirGroup, new LinearLayout.LayoutParams(-1, -2));
    ui.gap(form, 10);

    // Top summary card: category icon + name on left, colored amount on right (matching detail_create_fragment.xml)
    LinearLayout summaryCard = ui.col();
    summaryCard.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(summaryCard, 16, 12, 16, 12);

    LinearLayout topRow = ui.row();
    topRow.setMinimumHeight(ui.dp(48));
    ImageView categoryIcon = new ImageView(a);
    int iconPad = ui.dp(6);
    categoryIcon.setPadding(iconPad, iconPad, iconPad, iconPad);
    LinearLayout.LayoutParams cilp = new LinearLayout.LayoutParams(ui.dp(32), ui.dp(32));
    cilp.rightMargin = ui.dp(10);
    topRow.addView(categoryIcon, cilp);

    TextView categoryLabel = ui.label("", 16, ui.text, true);
    categoryLabel.setSingleLine(true);
    topRow.addView(categoryLabel, new LinearLayout.LayoutParams(-2, -2));

    TextView yuanSign = ui.label("¥", 16, ui.muted, true);
    LinearLayout.LayoutParams ylp = new LinearLayout.LayoutParams(-2, -2);
    ylp.leftMargin = ui.dp(12);
    topRow.addView(yuanSign, ylp);

    EditText amount = new EditText(a);
    amount.setSingleLine(true);
    amount.setBackground(null);
    amount.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
    amount.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    amount.setText(original.optString("amount"));
    amount.setTextSize(24);
    amount.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    amount.setEnabled(!managed);
    amount.setPadding(ui.dp(4), 0, 0, 0);
    topRow.addView(amount, new LinearLayout.LayoutParams(0, -2, 1f));
    summaryCard.addView(topRow);

    if (managed) {
      ui.gap(summaryCard, 6);
      TextView managedHint = ui.label(
          "分期金额和时间由计划维护；可修改下方描述，账户余额保持不变。", 12, ui.muted, false);
      summaryCard.addView(managedHint);
    }
    form.addView(summaryCard);
    ui.gap(form, 10);

    // Category picker card
    LinearLayout categoryCard = ui.col();
    categoryCard.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(categoryCard, 12, 10, 12, 8);
    TextView catHint = ui.label("收支分类", 12, ui.accent, true);
    ui.pad(catHint, 4, 0, 4, 6);
    categoryCard.addView(catHint);
    LinearLayout categoryHost = new LinearLayout(a);
    categoryHost.setOrientation(LinearLayout.VERTICAL);
    categoryCard.addView(categoryHost);
    form.addView(categoryCard);
    ui.gap(form, 10);

    // Details card with 0.5dp hairline dividers
    String originalTimeText = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
        .format(new Date(original.optLong("transactionTime")));
    LinearLayout detailsCard = ui.col();
    detailsCard.setBackground(ui.segmentedShape(ui.surface, 3));
    EditText when = detailRow(ui, detailsCard, "时间", originalTimeText, "yyyy-MM-dd HH:mm",
        InputType.TYPE_CLASS_TEXT, !managed);
    detailsCard.addView(hairlineDivider(ui));
    EditText merchant = detailRow(ui, detailsCard, "商户", original.optString("merchant_name"),
        "填写商户名称", InputType.TYPE_CLASS_TEXT, true);
    detailsCard.addView(hairlineDivider(ui));
    EditText remark = detailRow(ui, detailsCard, "备注", original.optString("remarks"),
        "添加备注...", InputType.TYPE_CLASS_TEXT, true);
    detailsCard.addView(hairlineDivider(ui));
    EditText locationInput = detailRow(ui, detailsCard, "地点", BillExtras.getLocation(original),
        "添加地点", InputType.TYPE_CLASS_TEXT, true);
    form.addView(detailsCard);
    ui.gap(form, 10);

    List<AccountMatcher.AccountOption> allAccounts;
    try (Ledger db = new Ledger(a)) {
      allAccounts = AccountMatcher.loadAllAccounts(db.getReadableDatabase());
    }
    final String[] selectedAccountId = new String[]{original.optString("accountId", "").trim()};
    LinearLayout accountRow = ui.row();
    accountRow.setMinimumHeight(ui.dp(52));
    accountRow.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(accountRow, 16, 6, 16, 6);
    accountRow.addView(ui.label("账户", 13, ui.muted, false), new LinearLayout.LayoutParams(ui.dp(56), -2));
    TextView accountValue = ui.label("", 14, managed ? ui.muted : ui.text, false);
    accountValue.setSingleLine(true);
    accountValue.setEllipsize(android.text.TextUtils.TruncateAt.END);
    accountRow.addView(accountValue, new LinearLayout.LayoutParams(0, -2, 1f));
    Runnable refreshAccountLabel = () -> {
      AccountMatcher.AccountOption found = AccountMatcher.findById(allAccounts, selectedAccountId[0]);
      if (found != null) {
        accountValue.setText(found.displayLabel());
      } else if (!selectedAccountId[0].isEmpty()) {
        accountValue.setText("已删除账户");
      } else {
        accountValue.setText("不关联账户");
      }
    };
    refreshAccountLabel.run();
    if (!managed) {
      accountRow.setOnClickListener(v -> {
        ArrayList<String> ids = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        ids.add("");
        labels.add("不关联账户");
        for (AccountMatcher.AccountOption opt : allAccounts) {
          ids.add(opt.id);
          labels.add(opt.displayLabel());
        }
        new MaterialAlertDialogBuilder(a)
            .setTitle("选择关联账户")
            .setSingleChoiceItems(
                labels.toArray(new String[0]),
                Math.max(0, ids.indexOf(selectedAccountId[0])),
                (dlg, which) -> {
                  selectedAccountId[0] = ids.get(which);
                  refreshAccountLabel.run();
                  dlg.dismiss();
                })
            .setNegativeButton("取消", null)
            .show();
      });
    }
    form.addView(accountRow);
    ui.gap(form, 10);

    // Chip pills row (32dp height, 13sp, #E6E8EE / #272A2F)
    final ArrayList<String> selectedTags = new ArrayList<>(BillExtras.getTagIds(original));
    final String[] selectedMemberId = new String[]{BillExtras.getMemberId(original)};

    HorizontalScrollView chipScroll = new HorizontalScrollView(a);
    chipScroll.setHorizontalScrollBarEnabled(false);
    LinearLayout chipRow = ui.row();
    Chip tagsField = actionPillChip(ui);
    Chip memberField = actionPillChip(ui);
    LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-2, -2);
    mlp.leftMargin = ui.dp(8);
    chipRow.addView(tagsField);
    chipRow.addView(memberField, mlp);
    chipScroll.addView(chipRow);
    form.addView(chipScroll);
    ui.gap(form, 10);

    Runnable refreshExtrasLabels = () -> {
      if (selectedTags.isEmpty()) {
        tagsField.setText("无标签");
        stylePillChip(tagsField, ui, false);
      } else {
        Map<String, String> tagNames = new LinkedHashMap<>();
        try (Ledger db = new Ledger(a)) {
          for (TagStore.Tag t : TagStore.list(db.getReadableDatabase())) {
            tagNames.put(t.id, t.name);
          }
        }
        ArrayList<String> names = new ArrayList<>();
        for (String id : selectedTags) {
          String n = tagNames.get(id);
          names.add(n != null ? n : id);
        }
        tagsField.setText("标签：" + String.join("、", names));
        stylePillChip(tagsField, ui, true);
      }
      if (selectedMemberId[0].isEmpty()) {
        memberField.setText("不指定成员");
        stylePillChip(memberField, ui, false);
      } else {
        MemberStore.Member m = null;
        try (Ledger db = new Ledger(a)) {
          m = MemberStore.findById(db.getReadableDatabase(), selectedMemberId[0]);
        }
        memberField.setText("成员：" + (m != null ? m.displayLabel() : selectedMemberId[0]));
        stylePillChip(memberField, ui, true);
      }
    };
    refreshExtrasLabels.run();
    tagsField.setOnClickListener(v -> TagStore.choose(a, selectedTags, ids -> {
      selectedTags.clear();
      if (ids != null) selectedTags.addAll(ids);
      refreshExtrasLabels.run();
    }));
    memberField.setOnClickListener(v -> MemberStore.choose(a, selectedMemberId[0], id -> {
      selectedMemberId[0] = id == null ? "" : id;
      refreshExtrasLabels.run();
    }));

    List<CategoryStore.Category> allCategories;
    Map<String, CategoryStore.Category> categoryLookup;
    try (Ledger db = new Ledger(a)) {
      SQLiteDatabase rdb = db.getReadableDatabase();
      allCategories = CategoryStore.list(rdb, "all");
      categoryLookup = CategoryStore.byId(rdb);
    }
    String current = original.optString("category", "other");
    final String[] selectedCategory = new String[]{current.isEmpty() ? "other" : current};

    Runnable updateTopAmountAndIcon = () -> {
      boolean incoming = directionPos[0] == 1;
      int amtColor = incoming ? BudgetUiKit.okColor(ui) : BudgetUiKit.errorColor(ui);
      amount.setTextColor(amtColor);
      yuanSign.setTextColor(amtColor);

      CategoryStore.Category found = categoryLookup.get(selectedCategory[0]);
      String iconKey = found != null ? found.iconKey : selectedCategory[0];
      String catName = found != null ? found.name : CategoryStore.displayName(categoryLookup, selectedCategory[0]);
      categoryLabel.setText(catName);
      categoryIcon.setImageResource(ReferenceCategoryIcon.resource(iconKey, catName, incoming));
      int fgTint = incoming
          ? (ui.dark ? 0xFF4DDAC8 : 0xFF006A60)
          : (ui.dark ? 0xFFF2B8B5 : 0xFFB3261E);
      int bgTint = incoming
          ? (ui.dark ? 0xFF005049 : 0xFFD6EEEB)
          : (ui.dark ? 0xFF8C1D18 : 0xFFF9DEDC);
      categoryIcon.setImageTintList(ColorStateList.valueOf(fgTint));
      categoryIcon.setBackground(ui.shape(bgTint, 16));
    };

    Runnable renderCategoryPicker = () -> {
      boolean incoming = directionPos[0] == 1;
      String dirFilter = incoming ? "income" : "expenses";
      ArrayList<CategoryStore.Category> filtered = new ArrayList<>();
      boolean hasSelected = false;
      for (CategoryStore.Category c : allCategories) {
        if (c.matchesDirection(dirFilter)) {
          filtered.add(c);
          if (c.id.equals(selectedCategory[0])) hasSelected = true;
        }
      }
      if (!hasSelected && !filtered.isEmpty()) {
        CategoryStore.Category existingCat = categoryLookup.get(selectedCategory[0]);
        if (existingCat != null) {
          filtered.add(0, existingCat);
        } else {
          filtered.add(0, new CategoryStore.Category(selectedCategory[0], CategoryStore.displayName(categoryLookup, selectedCategory[0]), dirFilter, selectedCategory[0], false, 0));
        }
      }
      updateTopAmountAndIcon.run();
      categoryHost.removeAllViews();
      categoryHost.addView(CategoryPicker.createCategoryPager(
          a, filtered, selectedCategory[0], incoming, 4, 2, cat -> {
            selectedCategory[0] = cat.id;
            updateTopAmountAndIcon.run();
          }));
    };

    String originalReimburseStatus = original.optString("reimburseStatus", "");
    boolean reimburseDone = ReimbursementStore.STATUS_DONE.equals(originalReimburseStatus);

    LinearLayout reimburseRow = ui.row();
    reimburseRow.setMinimumHeight(ui.dp(52));
    ui.pad(reimburseRow, 12, 4, 16, 4);
    MaterialCheckBox reimburseBox = new MaterialCheckBox(a);
    reimburseBox.setButtonTintList(BudgetUiKit.checkTintList(ui));
    reimburseBox.setTextColor(ui.text);
    reimburseBox.setTextSize(14);
    if (reimburseDone) {
      reimburseBox.setText("已报销（已在报销批次中结算）");
      reimburseBox.setChecked(true);
      reimburseBox.setEnabled(false);
    } else {
      reimburseBox.setText("待报销");
      reimburseBox.setChecked(ReimbursementStore.STATUS_PENDING.equals(originalReimburseStatus));
    }
    reimburseRow.addView(reimburseBox, new LinearLayout.LayoutParams(-1, -2));
    reimburseRow.setOnClickListener(v -> {
      if (reimburseBox.isEnabled()) reimburseBox.toggle();
    });
    form.addView(reimburseRow);

    View optionsGap = new View(a);
    form.addView(optionsGap, new LinearLayout.LayoutParams(1, ui.dp(2)));

    LinearLayout duplicateRow = ui.row();
    duplicateRow.setMinimumHeight(ui.dp(52));
    ui.pad(duplicateRow, 12, 4, 16, 4);
    MaterialCheckBox duplicate = new MaterialCheckBox(a);
    duplicate.setButtonTintList(BudgetUiKit.checkTintList(ui));
    duplicate.setText("标记为疑似重复");
    duplicate.setTextColor(ui.text);
    duplicate.setTextSize(14);
    duplicate.setChecked(original.optBoolean("isDuplicate"));
    duplicateRow.addView(duplicate, new LinearLayout.LayoutParams(-1, -2));
    duplicateRow.setOnClickListener(v -> duplicate.toggle());
    form.addView(duplicateRow);

    Runnable syncOptionsCorners = () -> {
      boolean showReimburse = reimburseDone || directionPos[0] == 0;
      reimburseRow.setVisibility(showReimburse ? View.VISIBLE : View.GONE);
      optionsGap.setVisibility(showReimburse ? View.VISIBLE : View.GONE);
      reimburseRow.setBackground(ui.segmentedShape(ui.surface, 0));
      duplicateRow.setBackground(ui.segmentedShape(ui.surface, showReimburse ? 2 : 3));
    };
    syncOptionsCorners.run();

    renderCategoryPicker.run();
    dirGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
      if (!isChecked) return;
      directionPos[0] = (checkedId == incBtnId) ? 1 : 0;
      renderCategoryPicker.run();
      if (!reimburseDone) {
        syncOptionsCorners.run();
      }
    });

    AlertDialog d = new MaterialAlertDialogBuilder(a)
        .setTitle(managed ? "编辑分期描述" : "编辑账单")
        .setView(scroll)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", null)
        .create();
    d.setOnShowListener(v -> {
      tintDialogButtons(d, ui);
      d.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(w -> {
        try {
          JSONObject b = new JSONObject(original.toString());
          BigDecimal n = new BigDecimal(amount.getText().toString().trim());
          if (n.signum() < 0 || n.scale() > 2 || (!original.optString("refundOf", "").isEmpty() && n.signum() == 0)) {
            throw new IllegalArgumentException("金额须为非负数且最多两位小数；退款金额须大于零");
          }
          SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
          fmt.setLenient(false);
          String time = when.getText().toString().trim();
          java.text.ParsePosition pos = new java.text.ParsePosition(0);
          Date parsed = fmt.parse(time, pos);
          if (parsed == null || pos.getIndex() != time.length()) {
            throw new IllegalArgumentException("时间格式不正确");
          }
          if (!managed) {
            b.put("amount", n);
            b.put("transactionTime", time.equals(originalTimeText) ? original.getLong("transactionTime") : parsed.getTime());
            b.put("transactionType", directionPos[0] == 1 ? "income" : "expenses");
            if (selectedAccountId[0].isEmpty()) {
              b.remove("accountId");
              b.remove("accountPostingVersion");
            } else {
              b.put("accountId", selectedAccountId[0]);
              b.put("accountPostingVersion", 1);
            }
          }
          b.put("merchant_name", merchant.getText().toString().trim());
          b.put("remarks", remark.getText().toString().trim());
          b.put("category", selectedCategory[0]);
          b.put("isDuplicate", duplicate.isChecked());
          BillExtras.setTagIds(b, selectedTags);
          BillExtras.setMemberId(b, selectedMemberId[0]);
          BillExtras.setLocation(b, locationInput.getText().toString().trim());
          if (!reimburseDone) {
            if (directionPos[0] == 0 && reimburseBox.isChecked()) {
              b.put("reimburseStatus", ReimbursementStore.STATUS_PENDING);
            } else {
              b.remove("reimburseStatus");
            }
          }
          String prevAcc = original.optString("accountId", "").trim();
          String nextAcc = b.optString("accountId", "").trim();
          boolean accountChanged = !prevAcc.equals(nextAcc);
          if (AccountPosting.linked(original) && !accountChanged) {
            BigDecimal change = AccountPosting.delta(b).subtract(AccountPosting.delta(original));
            if (change.signum() != 0) {
              String description = change.signum() > 0 ? "增加" : "减少";
              AlertDialog confirmDialog = new MaterialAlertDialogBuilder(a)
                  .setTitle("确认修改账户余额？")
                  .setMessage("保存后关联账户余额将" + description + " ¥" + change.abs().toPlainString() + "。请核对后继续。")
                  .setNegativeButton("取消", null)
                  .setPositiveButton("确认保存", (confirm, which) -> persist(a, b, original, d, refreshed))
                  .create();
              confirmDialog.setOnShowListener(cd -> tintDialogButtons(confirmDialog, ui));
              confirmDialog.show();
              return;
            }
          } else if (accountChanged && (AccountPosting.linked(original) || AccountPosting.linked(b))) {
            AlertDialog confirmDialog = new MaterialAlertDialogBuilder(a)
                .setTitle("确认更新关联账户？")
                .setMessage("保存后将同步更新关联账户余额。请核对后继续。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认保存", (confirm, which) -> persist(a, b, original, d, refreshed))
                .create();
            confirmDialog.setOnShowListener(cd -> tintDialogButtons(confirmDialog, ui));
            confirmDialog.show();
            return;
          }
          persist(a, b, original, d, refreshed);
        } catch (Exception e) {
          Toast.makeText(a, "保存失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
      });
    });
    d.show();
  }

  private static void persist(Activity a, JSONObject bill, JSONObject expected,
                              androidx.appcompat.app.AlertDialog dialog, Runnable refreshed) {
    try (Ledger db = new Ledger(a)) {
      db.updateBill(bill, expected);
    } catch (Exception e) {
      Toast.makeText(a, "保存失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
      return;
    }
    dialog.dismiss();
    try {
      refreshed.run();
    } catch (Exception e) {
      Toast.makeText(a, "账单已保存，页面刷新失败", Toast.LENGTH_LONG).show();
    }
  }
}
