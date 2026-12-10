package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Full-screen bill recycle bin with explicit selection indicators and bulk restore / delete.
 */
public final class BillRecycleBinActivity extends Activity {
  private SettingsUi ui;
  private LinearLayout root;
  private LinearLayout toolbar;
  private TextView clearSelectionBtn;
  private TextView summaryCountLabel;
  private TextView summarySelectedLabel;
  private RecyclerView billRecycler;
  private LinearLayout emptyView;
  private TrashAdapter trashAdapter;
  private MaterialCheckBox selectAllCheck;
  private TextView bottomSelectedCount;
  private TextView bottomSelectedTotal;
  private MaterialButton restoreBtn;
  private MaterialButton deleteBtn;

  private boolean updatingSelectAll = false;
  private boolean pausedSinceCreate = false;

  private final Set<String> selectedIds = new LinkedHashSet<>();
  private final List<BillRecycleBin.TrashedBill> trashedBills = new ArrayList<>();
  private final Map<String, String> accountNames = new LinkedHashMap<>();
  private Map<String, CategoryStore.Category> categoryLookup = new LinkedHashMap<>();

  public static void start(Context context) {
    Intent intent = new Intent(context, BillRecycleBinActivity.class);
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
      ArrayList<String> restoredIds = savedInstanceState.getStringArrayList("selectedIds");
      if (restoredIds != null) selectedIds.addAll(restoredIds);
    }
    ui = SettingsUi.create(this);
    root = ui.applyWindow();
    setContentView(root);
    buildShell();
    loadData();
    updateSelectionSummary();
  }

  @Override
  protected void onSaveInstanceState(Bundle outState) {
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
      updateSelectionSummary();
    }
  }

  @Override
  protected void onPause() {
    pausedSinceCreate = true;
    super.onPause();
  }

  private void buildShell() {
    toolbar = ui.toolbar("回收站", this::finish);
    clearSelectionBtn = ui.label("清空选择", 13, BudgetUiKit.fabContentColor(ui), true);
    clearSelectionBtn.setBackground(ui.shape(BudgetUiKit.fabContainerColor(ui), 16f));
    ui.pad(clearSelectionBtn, 12, 6, 12, 6);
    clearSelectionBtn.setVisibility(View.GONE);
    clearSelectionBtn.setOnClickListener(v -> {
      selectedIds.clear();
      trashAdapter.notifyDataSetChanged();
      updateSelectionSummary();
    });
    LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(-2, -2);
    clearLp.rightMargin = ui.dp(12);
    toolbar.addView(clearSelectionBtn, clearLp);
    root.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));

    root.addView(RecycleBinTabs.build(this, ui, RecycleBinTabs.TAB_BILLS),
        new LinearLayout.LayoutParams(-1, -2));

    LinearLayout summaryRow = ui.row();
    ui.pad(summaryRow, 16, 4, 16, 6);
    summaryCountLabel = ui.label("共 0 笔已删除账单", 12, ui.muted, false);
    summaryRow.addView(summaryCountLabel, new LinearLayout.LayoutParams(0, -2, 1f));
    summarySelectedLabel = ui.label("已选 0 笔", 12, ui.muted, false);
    summarySelectedLabel.setGravity(Gravity.END);
    summaryRow.addView(summarySelectedLabel);
    root.addView(summaryRow, new LinearLayout.LayoutParams(-1, -2));

    FrameLayout listHost = new FrameLayout(this);
    billRecycler = new RecyclerView(this);
    billRecycler.setLayoutManager(new LinearLayoutManager(this));
    billRecycler.setClipToPadding(false);
    billRecycler.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(12));
    trashAdapter = new TrashAdapter();
    billRecycler.setAdapter(trashAdapter);
    listHost.addView(billRecycler, new FrameLayout.LayoutParams(-1, -1));

    emptyView = buildEmptyState();
    emptyView.setVisibility(View.GONE);
    listHost.addView(emptyView, new FrameLayout.LayoutParams(-1, -1));
    root.addView(listHost, new LinearLayout.LayoutParams(-1, 0, 1f));

    root.addView(buildBottomBar(), new LinearLayout.LayoutParams(-1, -2));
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
    TextView title = ui.label("回收站暂无账单", 15, ui.text, true);
    title.setGravity(Gravity.CENTER);
    box.addView(title);
    ui.gap(box, 4);
    TextView sub = ui.label("删除的账单会保留在这里，可恢复或永久删除", 13, ui.muted, false);
    sub.setGravity(Gravity.CENTER);
    box.addView(sub);
    return box;
  }

  private LinearLayout buildBottomBar() {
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
        for (BillRecycleBin.TrashedBill bill : trashedBills) selectedIds.add(bill.id);
      } else {
        for (BillRecycleBin.TrashedBill bill : trashedBills) selectedIds.remove(bill.id);
      }
      trashAdapter.notifyDataSetChanged();
      updateSelectionSummary();
    });
    bar.addView(selectAllCheck, new LinearLayout.LayoutParams(-2, -2));

    LinearLayout summaryCol = ui.col();
    summaryCol.setGravity(Gravity.END);
    bottomSelectedCount = ui.label("已选 0 笔", 14, ui.text, true);
    bottomSelectedCount.setGravity(Gravity.END);
    summaryCol.addView(bottomSelectedCount);
    bottomSelectedTotal = ui.label("点击账单行勾选", 12, ui.muted, false);
    bottomSelectedTotal.setGravity(Gravity.END);
    bottomSelectedTotal.setSingleLine(true);
    bottomSelectedTotal.setEllipsize(TextUtils.TruncateAt.END);
    summaryCol.addView(bottomSelectedTotal);
    LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(0, -2, 1f);
    sumLp.leftMargin = ui.dp(8);
    bar.addView(summaryCol, sumLp);

    restoreBtn = ui.primaryButton("恢复", this::confirmRestore);
    restoreBtn.setTextSize(14f);
    restoreBtn.setCornerRadius(ui.dp(20));
    restoreBtn.setMinimumHeight(ui.dp(44));
    LinearLayout.LayoutParams restoreLp = new LinearLayout.LayoutParams(-2, -2);
    restoreLp.leftMargin = ui.dp(10);
    bar.addView(restoreBtn, restoreLp);

    deleteBtn = ui.outlinedButton("永久删除", this::confirmDelete);
    deleteBtn.setTextSize(14f);
    deleteBtn.setCornerRadius(ui.dp(20));
    deleteBtn.setMinimumHeight(ui.dp(44));
    LinearLayout.LayoutParams deleteLp = new LinearLayout.LayoutParams(-2, -2);
    deleteLp.leftMargin = ui.dp(8);
    bar.addView(deleteBtn, deleteLp);

    wrapper.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    return wrapper;
  }

  private void loadData() {
    accountNames.clear();
    trashedBills.clear();
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      categoryLookup = CategoryStore.byId(db);
      try (Cursor c = db.rawQuery(
          "SELECT id, name FROM asset_accounts ORDER BY sort_order, rowid", null)) {
        while (c.moveToNext()) accountNames.put(c.getString(0), c.getString(1));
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
      trashedBills.addAll(BillRecycleBin.loadTrashed(db, categoryLookup, accountNames));
    } catch (Exception e) {
      Toast.makeText(this, "读取回收站失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
    }
    Set<String> validIds = new LinkedHashSet<>();
    for (BillRecycleBin.TrashedBill bill : trashedBills) validIds.add(bill.id);
    selectedIds.retainAll(validIds);
    trashAdapter.notifyDataSetChanged();
    boolean empty = trashedBills.isEmpty();
    billRecycler.setVisibility(empty ? View.GONE : View.VISIBLE);
    emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
  }

  private void updateSelectionSummary() {
    summaryCountLabel.setText("共 " + trashedBills.size() + " 笔已删除账单");
    int selectedCount = selectedIds.size();
    summarySelectedLabel.setText("已选 " + selectedCount + " 笔");
    summarySelectedLabel.setTextColor(selectedCount > 0 ? ui.accent : ui.muted);
    summarySelectedLabel.setTypeface(null, selectedCount > 0 ? Typeface.BOLD : Typeface.NORMAL);
    clearSelectionBtn.setVisibility(selectedCount > 0 ? View.VISIBLE : View.GONE);

    updatingSelectAll = true;
    selectAllCheck.setEnabled(!trashedBills.isEmpty());
    selectAllCheck.setChecked(!trashedBills.isEmpty() && selectedCount == trashedBills.size());
    updatingSelectAll = false;

    BigDecimal expenseSum = BigDecimal.ZERO;
    BigDecimal incomeSum = BigDecimal.ZERO;
    for (BillRecycleBin.TrashedBill bill : trashedBills) {
      if (!selectedIds.contains(bill.id)) continue;
      if (bill.isIncome()) incomeSum = incomeSum.add(bill.numericAmount);
      else expenseSum = expenseSum.add(bill.numericAmount);
    }
    bottomSelectedCount.setText("已选 " + selectedCount + " 笔");
    if (selectedCount == 0) {
      bottomSelectedTotal.setText("点击账单行勾选");
    } else if (expenseSum.signum() > 0 && incomeSum.signum() > 0) {
      bottomSelectedTotal.setText(
          "支 ¥" + formatMoney(expenseSum) + " · 收 ¥" + formatMoney(incomeSum));
    } else if (incomeSum.signum() > 0) {
      bottomSelectedTotal.setText("收入 ¥" + formatMoney(incomeSum));
    } else {
      bottomSelectedTotal.setText("支出 ¥" + formatMoney(expenseSum));
    }

    boolean canAct = selectedCount > 0;
    restoreBtn.setEnabled(canAct);
    restoreBtn.setBackgroundTintList(
        ColorStateList.valueOf(canAct ? ui.accent : BudgetUiKit.surfaceHighColor(ui)));
    restoreBtn.setTextColor(canAct ? BudgetUiKit.onPrimaryColor(ui) : ui.muted);
    deleteBtn.setEnabled(canAct);
    deleteBtn.setTextColor(canAct ? BudgetUiKit.errorColor(ui) : ui.muted);
    deleteBtn.setStrokeColor(
        ColorStateList.valueOf(
            canAct ? BudgetUiKit.errorColor(ui) : BudgetUiKit.outlineVariantColor(ui)));
    deleteBtn.setRippleColor(
        ColorStateList.valueOf(
            BudgetUiKit.softTint(
                canAct ? BudgetUiKit.errorColor(ui) : ui.muted, ui.dark)));
  }

  private void confirmRestore() {
    if (selectedIds.isEmpty()) return;
    AlertDialog dialog = new MaterialAlertDialogBuilder(this)
        .setTitle("恢复 " + selectedIds.size() + " 笔账单？")
        .setMessage("恢复时会一并恢复仍在回收站中的关联账单和退款原单，并同步调整有关联账户的余额。确定继续？")
        .setNegativeButton("取消", null)
        .setPositiveButton("恢复", (d, w) -> runRestore())
        .create();
    styleConfirm(dialog, false);
    dialog.show();
  }

  private void runRestore() {
    List<String> targets = new ArrayList<>();
    for (BillRecycleBin.TrashedBill bill : trashedBills) {
      if (selectedIds.contains(bill.id)) targets.add(bill.id);
    }
    int restored = 0;
    String firstError = null;
    int failed = 0;
    for (String id : targets) {
      try {
        restored += BillRecycleBin.restore(this, id);
      } catch (Exception e) {
        failed++;
        if (firstError == null) firstError = e.getMessage();
      }
    }
    selectedIds.clear();
    loadData();
    updateSelectionSummary();
    String message = failed == 0
        ? "已恢复 " + restored + " 笔账单。"
        : "已恢复 " + restored + " 笔；" + failed + " 笔失败：" + firstError;
    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
  }

  private void confirmDelete() {
    if (selectedIds.isEmpty()) return;
    AlertDialog dialog = new MaterialAlertDialogBuilder(this)
        .setTitle("永久删除 " + selectedIds.size() + " 笔账单？")
        .setMessage("永久删除后无法从回收站恢复，确定删除？")
        .setNegativeButton("取消", null)
        .setPositiveButton("删除", (d, w) -> runDelete())
        .create();
    styleConfirm(dialog, true);
    dialog.show();
  }

  private void runDelete() {
    List<String> targets = new ArrayList<>();
    for (BillRecycleBin.TrashedBill bill : trashedBills) {
      if (selectedIds.contains(bill.id)) targets.add(bill.id);
    }
    int deleted = 0;
    String firstError = null;
    int failed = 0;
    for (String id : targets) {
      try {
        BillRecycleBin.permanentDelete(this, id);
        deleted++;
      } catch (Exception e) {
        failed++;
        if (firstError == null) firstError = e.getMessage();
      }
    }
    selectedIds.clear();
    loadData();
    updateSelectionSummary();
    String message = failed == 0
        ? "已永久删除 " + deleted + " 笔账单。"
        : "已删除 " + deleted + " 笔；" + failed + " 笔失败：" + firstError;
    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
  }

  private void styleConfirm(AlertDialog dialog, boolean destructive) {
    dialog.setOnShowListener(d -> {
      Button pos = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE);
      if (pos != null) {
        pos.setTextColor(destructive ? BudgetUiKit.errorColor(ui) : ui.accent);
      }
      Button neg = dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE);
      if (neg != null) neg.setTextColor(ui.muted);
    });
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

  private final class TrashHolder extends RecyclerView.ViewHolder {
    final LinearLayout row;
    final MaterialCheckBox checkBox;
    final ImageView iconCircle;
    final TextView titleView;
    final TextView subtitleView;
    final TextView amountView;
    final TextView categoryBadge;
    final LinearLayout rightCol;

    TrashHolder(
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

  private final class TrashAdapter extends RecyclerView.Adapter<TrashHolder> {
    private final SimpleDateFormat timeFmt =
        new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);

    @Override
    public TrashHolder onCreateViewHolder(ViewGroup parent, int viewType) {
      LinearLayout row = ui.row();
      row.setMinimumHeight(ui.dp(66));
      ui.pad(row, 8, 10, 14, 10);
      RecyclerView.LayoutParams rowLp = new RecyclerView.LayoutParams(-1, -2);
      rowLp.bottomMargin = ui.dp(6);
      row.setLayoutParams(rowLp);

      MaterialCheckBox cb = new MaterialCheckBox(BillRecycleBinActivity.this);
      cb.setButtonTintList(BudgetUiKit.checkTintList(ui));
      cb.setClickable(false);
      cb.setFocusable(false);
      row.addView(cb, new LinearLayout.LayoutParams(-2, -2));

      ImageView iconCircle = new ImageView(BillRecycleBinActivity.this);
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

      return new TrashHolder(row, cb, iconCircle, titleTv, subTv, amtTv, catBadge, rightCol);
    }

    @Override
    public void onBindViewHolder(TrashHolder holder, int position) {
      BillRecycleBin.TrashedBill bill = trashedBills.get(position);
      boolean selected = selectedIds.contains(bill.id);

      holder.row.setBackground(rowBackground(selected));
      holder.row.setSelected(selected);
      holder.checkBox.setChecked(selected);

      boolean income = bill.isIncome();
      int iconRes = CategoryStore.iconResource(categoryLookup, bill.categoryId, income);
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
      sub.append("\n删除于 ").append(timeFmt.format(new Date(bill.deletedAt)));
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
        BillRecycleBin.TrashedBill current = trashedBills.get(adapterPos);
        if (selectedIds.contains(current.id)) {
          selectedIds.remove(current.id);
        } else {
          selectedIds.add(current.id);
        }
        notifyItemChanged(adapterPos);
        updateSelectionSummary();
      });
    }

    @Override
    public int getItemCount() {
      return trashedBills.size();
    }
  }
}