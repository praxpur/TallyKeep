package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.ImageButton;
import android.widget.ImageView;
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
import java.math.RoundingMode;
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

/**
 * 应收应付（对齐小星记账 detail.PreActivity）。
 *
 * <p>顶部两个页签「应收款 / 应付款」，列表按预计收付月份分组，可折叠、可整组勾选，底部「全选 / 合计 / 收款（付款）」批量结算。
 */
public final class PreActivity extends Activity {
  private static final int TAB_RECEIVABLE = 0;
  private static final int TAB_PAYABLE = 1;
  private static final int FILTER_PENDING = 0;
  private static final int FILTER_DONE = 1;
  private static final int FILTER_ALL = 2;

  private SettingsUi ui;
  private LinearLayout root;
  private LinearLayout contentArea;
  private LinearLayout actionBar;
  private MaterialCheckBox selectAllCheck;
  private TextView actionAmount;
  private TextView actionSummary;
  private MaterialButton confirmButton;
  private boolean updatingSelectAll;

  private int activeTab = TAB_RECEIVABLE;
  private int statusFilter = FILTER_PENDING;
  private final Set<String> selectedIds = new LinkedHashSet<>();
  private final Set<String> collapsedMonths = new LinkedHashSet<>();
  private List<PreStore.Item> currentSelectable = new ArrayList<>();

  public static void start(Context context) {
    Intent intent = new Intent(context, PreActivity.class);
    if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    context.startActivity(intent);
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);
    ui = SettingsUi.create(this);
    root = ui.applyWindow();
    setContentView(root);

    LinearLayout bar = ui.toolbar("应收应付", this::finish);
    ImageButton addBtn = iconButton(R.drawable.reference_ic_action_add, "新增应收应付");
    addBtn.setOnClickListener(v -> openEditor());
    bar.addView(addBtn, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(56)));
    ImageButton filterBtn = iconButton(R.drawable.reference_ic_action_filter, "筛选收付状态");
    filterBtn.setImageTintList(
        ColorStateList.valueOf(
            statusFilter == FILTER_ALL ? ui.accent : ui.text));
    filterBtn.setOnClickListener(v -> showStatusFilter(filterBtn));
    bar.addView(filterBtn, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(56)));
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

  private ImageButton iconButton(int res, String description) {
    ImageButton button = new ImageButton(this);
    button.setImageResource(res);
    button.setImageTintList(ColorStateList.valueOf(ui.text));
    button.setBackgroundColor(Color.TRANSPARENT);
    button.setContentDescription(description);
    return button;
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
            for (PreStore.Item item : currentSelectable) selectedIds.add(item.id);
          }
          render();
        });
    bar.addView(selectAllCheck, new LinearLayout.LayoutParams(0, -2, 1));

    LinearLayout amountCol = ui.col();
    amountCol.setGravity(Gravity.END);
    actionAmount = ui.label("0.00", 17, ui.text, true);
    actionAmount.setGravity(Gravity.END);
    amountCol.addView(actionAmount);
    actionSummary = ui.label("已选 0 笔", 11, ui.muted, false);
    actionSummary.setGravity(Gravity.END);
    actionSummary.setVisibility(View.GONE);
    ui.pad(actionSummary, 0, 1, 0, 0);
    amountCol.addView(actionSummary);
    bar.addView(amountCol, new LinearLayout.LayoutParams(-2, -2));

    confirmButton = new MaterialButton(this);
    confirmButton.setText("收款");
    confirmButton.setTextSize(14f);
    confirmButton.setAllCaps(false);
    confirmButton.setCornerRadius(ui.dp(20));
    confirmButton.setRippleColor(ColorStateList.valueOf(withAlpha(ui.accent, 30)));
    confirmButton.setOnClickListener(v -> openSettle());
    LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(-2, -2);
    btnLp.leftMargin = ui.dp(16);
    btnLp.topMargin = ui.dp(8);
    btnLp.bottomMargin = ui.dp(8);
    bar.addView(confirmButton, btnLp);

    wrapper.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    return wrapper;
  }

  private boolean receivable() {
    return activeTab == TAB_RECEIVABLE;
  }

  private String kind() {
    return receivable() ? PreStore.KIND_INCOME : PreStore.KIND_EXPENSE;
  }

  private void render() {
    contentArea.removeAllViews();
    String bookId = BookStore.getActiveBookId(this);
    List<PreStore.Item> pending;
    List<PreStore.Item> all;
    Map<String, String> accountNames = new LinkedHashMap<>();
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      PreStore.ensure(db);
      pending = PreStore.list(db, kind(), bookId, true);
      all = statusFilter == FILTER_PENDING ? pending : PreStore.list(db, kind(), bookId, false);
      try (Cursor c = db.rawQuery("SELECT id, name FROM asset_accounts", null)) {
        while (c.moveToNext()) accountNames.put(c.getString(0), c.getString(1));
      }
    }

    currentSelectable = new ArrayList<>();
    for (PreStore.Item item : pending) currentSelectable.add(item);
    Set<String> valid = new LinkedHashSet<>();
    for (PreStore.Item item : pending) valid.add(item.id);
    selectedIds.retainAll(valid);

    List<PreStore.Item> shown = new ArrayList<>();
    for (PreStore.Item item : all) {
      if (statusFilter == FILTER_PENDING && !item.pending()) continue;
      if (statusFilter == FILTER_DONE && item.pending()) continue;
      shown.add(item);
    }

    contentArea.addView(buildTabs(), new LinearLayout.LayoutParams(-1, -2));
    View tabDivider = new View(this);
    tabDivider.setBackgroundColor(Color.parseColor(ui.dark ? "#272A2F" : "#E1E2E8"));
    contentArea.addView(tabDivider, new LinearLayout.LayoutParams(-1, ui.dp(1)));

    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    LinearLayout listCol = ui.col();
    ui.pad(listCol, 12, 10, 12, 16);
    scroll.addView(listCol);
    contentArea.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

    if (shown.isEmpty()) {
      listCol.addView(
          emptyView(
              receivable()
                  ? "适用于记录未来应得的收入"
                  : "适用于记录未来应付的支出",
              "点右上角 + 记账时可以勾选「" + (receivable() ? "应收款" : "应付款") + "」"));
    } else {
      renderGroups(listCol, shown, accountNames);
    }

    boolean showBar = statusFilter != FILTER_DONE && !pending.isEmpty();
    actionBar.setVisibility(showBar ? View.VISIBLE : View.GONE);
    confirmButton.setText(receivable() ? "收款" : "付款");
    if (showBar) updateActionBar();
  }

  private LinearLayout buildTabs() {
    LinearLayout tabs = ui.row();
    String[] titles = {"应收款", "应付款"};
    for (int i = 0; i < titles.length; i++) {
      final int index = i;
      LinearLayout column = ui.col();
      column.setGravity(Gravity.CENTER_HORIZONTAL);
      TextView label = ui.label(titles[i], 14, activeTab == index ? ui.accent : ui.muted, activeTab == index);
      label.setGravity(Gravity.CENTER);
      column.addView(label, new LinearLayout.LayoutParams(-1, ui.dp(44)));
      View indicator = new View(this);
      indicator.setBackground(ui.shape(ui.accent, 2f));
      indicator.setVisibility(activeTab == index ? View.VISIBLE : View.INVISIBLE);
      column.addView(indicator, new LinearLayout.LayoutParams(ui.dp(32), ui.dp(3)));
      column.setOnClickListener(
          v -> {
            if (activeTab != index) {
              activeTab = index;
              selectedIds.clear();
              render();
            }
          });
      tabs.addView(column, new LinearLayout.LayoutParams(0, -2, 1));
    }
    return tabs;
  }

  private void renderGroups(
      LinearLayout listCol, List<PreStore.Item> items, Map<String, String> accountNames) {
    Map<String, List<PreStore.Item>> groups = new LinkedHashMap<>();
    for (PreStore.Item item : items) {
      String key = monthKey(item.expectedAt);
      List<PreStore.Item> bucket = groups.get(key);
      if (bucket == null) {
        bucket = new ArrayList<>();
        groups.put(key, bucket);
      }
      bucket.add(item);
    }

    for (Map.Entry<String, List<PreStore.Item>> entry : groups.entrySet()) {
      String month = entry.getKey();
      List<PreStore.Item> bucket = entry.getValue();
      boolean collapseDefault = statusFilter == FILTER_PENDING;
      boolean expanded = collapseDefault ? !collapsedMonths.contains(month) : true;

      BigDecimal groupTotal = BigDecimal.ZERO;
      for (PreStore.Item item : bucket) groupTotal = groupTotal.add(item.amount);

      LinearLayout header = ui.row();
      header.setBackground(ui.shape(ui.surface, 16f));
      ui.pad(header, 8, 10, 14, 10);

      MaterialCheckBox groupCheck = new MaterialCheckBox(this);
      groupCheck.setButtonTintList(checkboxTint());
      int selectedInGroup = 0;
      int selectableInGroup = 0;
      for (PreStore.Item item : bucket) {
        if (!item.pending()) continue;
        selectableInGroup++;
        if (selectedIds.contains(item.id)) selectedInGroup++;
      }
      groupCheck.setChecked(selectableInGroup > 0 && selectedInGroup == selectableInGroup);
      groupCheck.setEnabled(selectableInGroup > 0);
      groupCheck.setOnCheckedChangeListener(
          (CompoundButton buttonView, boolean isChecked) -> {
            for (PreStore.Item item : bucket) {
              if (!item.pending()) continue;
              if (isChecked) selectedIds.add(item.id);
              else selectedIds.remove(item.id);
            }
            render();
          });
      header.addView(groupCheck);

      TextView monthLabel = ui.label(month, 14, ui.text, true);
      LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, -2, 1);
      mlp.leftMargin = ui.dp(4);
      header.addView(monthLabel, mlp);

      TextView total = ui.label(
          formatMoney(groupTotal), 14, receivable() ? amountGreen() : amountRed(), true);
      header.addView(total);

      ImageView chevron = new ImageView(this);
      chevron.setImageResource(R.drawable.reference_ic_menu_down);
      chevron.setImageTintList(ColorStateList.valueOf(ui.muted));
      chevron.setRotation(expanded ? 180f : 0f);
      LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
      clp.leftMargin = ui.dp(6);
      header.addView(chevron, clp);

      header.setOnClickListener(
          v -> {
            if (expanded) collapsedMonths.add(month);
            else collapsedMonths.remove(month);
            render();
          });

      LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(-1, -2);
      headerLp.topMargin = ui.dp(listCol.getChildCount() == 0 ? 0 : 10);
      listCol.addView(header, headerLp);

      if (!expanded) continue;

      for (int i = 0; i < bucket.size(); i++) {
        PreStore.Item item = bucket.get(i);
        LinearLayout row = ui.row();
        row.setBackground(ui.shape(rowSurface(), 12f));
        ui.pad(row, 8, 10, 16, 10);

        if (item.pending()) {
          MaterialCheckBox cb = new MaterialCheckBox(this);
          cb.setChecked(selectedIds.contains(item.id));
          cb.setButtonTintList(checkboxTint());
          cb.setOnCheckedChangeListener(
              (buttonView, isChecked) -> {
                if (isChecked) selectedIds.add(item.id);
                else selectedIds.remove(item.id);
                updateActionBar();
              });
          row.addView(cb);
        } else {
          View spacer = new View(this);
          row.addView(spacer, new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
        }

        LinearLayout info = ui.col();
        LinearLayout titleRow = ui.row();
        TextView title = ui.label(item.title(), 15, ui.text, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        if (!item.pending()) {
          int green = amountGreen();
          TextView badge = ui.label(receivable() ? "已收款" : "已付款", 11, green, true);
          badge.setBackground(ui.shape(withAlpha(green, 28), 8f));
          ui.pad(badge, 6, 2, 6, 2);
          titleRow.addView(badge);
        }
        info.addView(titleRow);

        TextView sub = ui.label(relativeTime(item.expectedAt), 12, ui.muted, false);
        sub.setSingleLine(true);
        ui.pad(sub, 0, 3, 0, 0);
        info.addView(sub);

        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0, -2, 1);
        infoLp.leftMargin = ui.dp(4);
        infoLp.rightMargin = ui.dp(8);
        row.addView(info, infoLp);

        LinearLayout right = ui.col();
        right.setGravity(Gravity.END);
        TextView amount = ui.label(
            formatMoney(item.amount), 15, receivable() ? amountGreen() : amountRed(), true);
        amount.setGravity(Gravity.END);
        right.addView(amount);
        String accountName =
            item.accountId.isEmpty() ? "" : accountNames.getOrDefault(item.accountId, "");
        TextView acc = ui.label(
            accountName.isEmpty() ? item.categoryName : accountName, 11, ui.muted, false);
        acc.setGravity(Gravity.END);
        ui.pad(acc, 0, 3, 0, 0);
        right.addView(acc);
        row.addView(right);

        if (item.pending()) {
          row.setOnClickListener(v -> {
            if (selectedIds.contains(item.id)) selectedIds.remove(item.id);
            else selectedIds.add(item.id);
            render();
          });
          row.setOnLongClickListener(
              v -> {
                showItemMenu(item);
                return true;
              });
        }

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
        rowLp.topMargin = ui.dp(2);
        listCol.addView(row, rowLp);
      }
    }
  }

  private void showItemMenu(PreStore.Item item) {
    new MaterialAlertDialogBuilder(this)
        .setTitle(item.title() + "  " + formatMoney(item.amount))
        .setItems(
            new String[] {"删除", "取消"},
            (d, which) -> {
              if (which != 0) return;
              new MaterialAlertDialogBuilder(this)
                  .setMessage("删除这笔" + (receivable() ? "应收款" : "应付款") + "？")
                  .setNegativeButton("取消", null)
                  .setPositiveButton(
                      "删除",
                      (d2, w) -> {
                        try (Ledger ledger = new Ledger(this)) {
                          PreStore.delete(ledger.getWritableDatabase(), item.id);
                          selectedIds.remove(item.id);
                        }
                        Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show();
                        render();
                      })
                  .show();
            })
        .show();
  }

  private void openEditor() {
    ManualEntry.showPre(this, this::render, !receivable());
  }

  private void showStatusFilter(ImageButton filterBtn) {
    String[] labels = {"待收付", "已收付", "全部"};
    new MaterialAlertDialogBuilder(this)
        .setTitle("收付状态")
        .setSingleChoiceItems(
            labels,
            statusFilter,
            (d, which) -> {
              statusFilter = which;
              d.dismiss();
              filterBtn.setImageTintList(
                  ColorStateList.valueOf(statusFilter == FILTER_ALL ? ui.accent : ui.text));
              render();
            })
        .setNegativeButton("取消", null)
        .show();
  }

  private void updateActionBar() {
    BigDecimal total = BigDecimal.ZERO;
    int count = 0;
    for (PreStore.Item item : currentSelectable) {
      if (selectedIds.contains(item.id)) {
        total = total.add(item.amount);
        count++;
      }
    }
    updatingSelectAll = true;
    selectAllCheck.setChecked(!currentSelectable.isEmpty() && count == currentSelectable.size());
    updatingSelectAll = false;

    actionAmount.setText(formatMoney(total));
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

  private void openSettle() {
    List<String> ids = new ArrayList<>();
    BigDecimal total = BigDecimal.ZERO;
    for (PreStore.Item item : currentSelectable) {
      if (selectedIds.contains(item.id)) {
        ids.add(item.id);
        total = total.add(item.amount);
      }
    }
    if (ids.isEmpty()) {
      Toast.makeText(this, "请先勾选要收付款的记录", Toast.LENGTH_SHORT).show();
      return;
    }
    PreSettleActivity.start(this, kind(), ids, ids.size() == 1 ? total : null);
  }

  private View emptyView(String message, String hint) {
    LinearLayout box = ui.col();
    box.setGravity(Gravity.CENTER_HORIZONTAL);
    ui.pad(box, 24, 32, 24, 32);
    LottieAnimationView lottie = new LottieAnimationView(this);
    lottie.setAnimation("reference_puzzle.json");
    lottie.setRepeatCount(LottieDrawable.INFINITE);
    lottie.playAnimation();
    box.addView(lottie, new LinearLayout.LayoutParams(ui.dp(160), ui.dp(160)));
    ui.gap(box, 8);
    TextView tv = ui.label(message, 14, ui.muted, false);
    tv.setGravity(Gravity.CENTER);
    box.addView(tv);
    ui.gap(box, 4);
    TextView tip = ui.label(hint, 12, ui.muted, false);
    tip.setGravity(Gravity.CENTER);
    box.addView(tip);
    return box;
  }

  private ColorStateList checkboxTint() {
    return new ColorStateList(
        new int[][] {
          new int[] {android.R.attr.state_checked},
          new int[] {}
        },
        new int[] {ui.accent, ui.muted});
  }

  private int amountGreen() {
    return Color.parseColor(ui.dark ? "#5DD4B1" : "#0D7A5F");
  }

  private int rowSurface() {
    return Color.parseColor(ui.dark ? "#1D2024" : "#FFFFFF");
  }  private int amountRed() {
    return Color.parseColor(ui.dark ? "#FFB4AB" : "#BA1A1A");
  }

  private static int withAlpha(int color, int alpha) {
    return (color & 0x00FFFFFF) | (alpha << 24);
  }

  static String formatMoney(BigDecimal value) {
    if (value == null) return "0.00";
    return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
  }

  private static String monthKey(long time) {
    Calendar c = Calendar.getInstance();
    c.setTimeInMillis(time);
    return String.format(Locale.CHINA, "%04d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1);
  }

  static String relativeTime(long time) {
    Calendar now = Calendar.getInstance();
    Calendar then = Calendar.getInstance();
    then.setTimeInMillis(time);
    boolean sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR);
    boolean sameDay = sameYear && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR);
    if (sameDay) {
      return "今天 " + new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(time));
    }
    if (sameYear) {
      return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(time));
    }
    return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(time));
  }
}
