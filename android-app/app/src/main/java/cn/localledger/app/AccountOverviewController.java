package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.res.Configuration;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.AutoCompleteTextView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.ContextCompat;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.json.JSONObject;

/** Shared Account Overview UI & CRUD controller used by MainActivity ViewPager and AssetsActivity. */
final class AccountOverviewController {
  interface Host {
    void onOpenDrawer();
    void onOpenAccountDetail(String accountId);
    void onOpenAccountManage();
    void onOpenAccountChart();
    void onOpenBudgetManagement();
    void onAccountsMutated();
  }

  private static final class AmountBinding {
    final TextView view;
    final BigDecimal value;
    final String prefix;

    AmountBinding(TextView view, BigDecimal value, String prefix) {
      this.view = view;
      this.value = value;
      this.prefix = prefix;
    }
  }

  private final Activity activity;
  private final Host host;
  private final HashSet<String> collapsedGroups = new HashSet<>();
  private final List<AmountBinding> amountBindings = new ArrayList<>();

  private LinearLayout root;
  private LinearLayout toolbar;
  private LinearLayout content;
  private ScrollView scroll;
  private TextView titleView;
  private ImageView menuBtn, addBtn, chartBtn, budgetBtn, moreBtn;

  private TextView summaryNetView, summaryAssetsView, summaryLiabilitiesView;
  private ImageView summaryEyeView;
  private BigDecimal netTotal = BigDecimal.ZERO, grossAssets = BigDecimal.ZERO, grossLiabilities = BigDecimal.ZERO;
  private String baseCurrencyPrefix = "";

  private int ink, muted, bg, surface, accent, amountGreen, amountRed;
  private boolean hideAmounts;

  AccountOverviewController(Activity activity, Host host) {
    this.activity = activity;
    this.host = host;
  }

  View view() {
    if (root != null) return root;
    resolvePalette();
    root = col();
    root.setBackgroundColor(bg);

    toolbar = new LinearLayout(activity);
    toolbar.setGravity(Gravity.CENTER_VERTICAL);
    menuBtn = iconButton(R.drawable.reference_ic_action_menu, "打开侧栏", host::onOpenDrawer);
    toolbar.addView(menuBtn, new LinearLayout.LayoutParams(dp(56), dp(56)));
    titleView = text("账户", 18, ink);
    titleView.setGravity(Gravity.CENTER_VERTICAL);
    titleView.setSingleLine(true);
    titleView.setEllipsize(TextUtils.TruncateAt.END);
    titleView.setPadding(dp(4), dp(8), dp(4), dp(8));
    titleView.setCompoundDrawablePadding(dp(4));
    applyTitleDropdownIcon();
    titleView.setContentDescription("切换账本");
    titleView.setOnClickListener(v -> BooksActivity.start(activity));
    toolbar.addView(titleView, new LinearLayout.LayoutParams(-2, dp(56)));
    toolbar.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1));
    addBtn = iconButton(R.drawable.account_ref_add, "新增账户", () -> showAccountDialog(activity, null, this::afterMutation));
    toolbar.addView(addBtn, new LinearLayout.LayoutParams(dp(48), dp(56)));
    chartBtn = iconButton(R.drawable.account_ref_chart, "资产报表", host::onOpenAccountChart);
    toolbar.addView(chartBtn, new LinearLayout.LayoutParams(dp(48), dp(56)));
    budgetBtn = iconButton(R.drawable.account_ref_budget, "预算与周期", host::onOpenBudgetManagement);
    toolbar.addView(budgetBtn, new LinearLayout.LayoutParams(dp(48), dp(56)));
    moreBtn = iconButton(R.drawable.account_ref_more, "更多选项", this::accountMore);
    toolbar.addView(moreBtn, new LinearLayout.LayoutParams(dp(48), dp(56)));
    root.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(56)));

    scroll = new ScrollView(activity);
    scroll.setFillViewport(true);
    scroll.setClipToPadding(false);
    content = col();
    content.setPadding(dp(8), dp(8), dp(8), dp(16));
    scroll.addView(content);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    return root;
  }

  void setHideAmounts(boolean hide) {
    hideAmounts = hide;
    updateAmountTexts();
  }

  boolean isHideAmounts() {
    return hideAmounts;
  }

  ArrayList<String> collapsedGroupsList() {
    return new ArrayList<>(collapsedGroups);
  }

  void restoreCollapsedGroups(List<String> groups) {
    collapsedGroups.clear();
    if (groups != null) collapsedGroups.addAll(groups);
  }

  void refresh() {
    if (root == null) view();
    resolvePalette();
    root.setBackgroundColor(bg);
    titleView.setTextColor(ink);
    applyTitleDropdownIcon();
    for (ImageView btn : new ImageView[]{menuBtn, addBtn, chartBtn, budgetBtn, moreBtn}) {
      btn.setColorFilter(muted);
    }

    amountBindings.clear();
    content.removeAllViews();

    String baseCurrency = CurrencyStore.getBaseCurrency(activity);
    baseCurrencyPrefix = CurrencyStore.DEFAULT_BASE_CURRENCY.equals(baseCurrency)
        ? ""
        : CurrencyStore.symbol(baseCurrency);

    LinkedHashMap<String, ArrayList<String[]>> rawGroups = new LinkedHashMap<>();
    BigDecimal total = BigDecimal.ZERO, assets = BigDecimal.ZERO, liabilities = BigDecimal.ZERO;
    Map<String, String> expiryDescriptions = new LinkedHashMap<>();
    try (Ledger ledger = new Ledger(activity)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      initTables(db);
      AccountProfiles.ensure(db);
      CurrencyStore.ensure(db);
      Map<String, BigDecimal> reservedMap = AccountBalances.reservedByAccount(db);
      expiryDescriptions.putAll(AccountExpiry.descriptions(db));
      java.util.HashMap<String, boolean[]> profileFlags = new java.util.HashMap<>();
      java.util.HashMap<String, String> profileCurrencies = new java.util.HashMap<>();
      try (Cursor pc = db.rawQuery("SELECT account_id,include_in_net,hidden,auto_hide_zero,currency FROM account_profiles", null)) {
        while (pc.moveToNext()) {
          String accountId = pc.getString(0);
          profileFlags.put(accountId, new boolean[]{
              pc.getInt(1) != 0,
              pc.getInt(2) != 0,
              pc.getInt(3) != 0
          });
          String currency = CurrencyStore.normalizeCode(pc.getString(4));
          if (!currency.isEmpty()) {
            profileCurrencies.put(accountId, currency);
          }
        }
      }
      try (Cursor c = db.rawQuery(
          "SELECT id,name,account_group,bank,icon,balance FROM asset_accounts ORDER BY sort_order,rowid", null)) {
        while (c.moveToNext()) {
          String[] item = new String[8];
          for (int i = 0; i < 6; i++) item[i] = c.getString(i);
          BigDecimal value;
          BigDecimal baseValue;
          String accountCurrency = profileCurrencies.getOrDefault(item[0], "");
          try {
            BigDecimal base = MoneyValues.parse(item[5], true);
            BigDecimal reserved = reservedMap.get(item[0]);
            value = reserved == null ? base : base.subtract(reserved);
            baseValue = CurrencyStore.convertToBase(db, value, accountCurrency);
            item[5] = value.toPlainString();
            item[6] = baseValue.toPlainString();
            item[7] = accountCurrency;
          } catch (IllegalArgumentException ex) {
            continue;
          }
          boolean[] flags = profileFlags.get(item[0]);
          boolean includeInNet = flags == null || flags[0];
          boolean hidden = flags != null && flags[1];
          boolean autoHideZero = flags != null && flags[2];
          if (includeInNet) {
            total = total.add(baseValue);
            if (baseValue.signum() >= 0) assets = assets.add(baseValue);
            else liabilities = liabilities.add(baseValue.abs());
          }
          if (hidden || (autoHideZero && value.signum() == 0)) {
            continue;
          }
          String groupName =
              (item[2] == null || item[2].trim().isEmpty()) ? "默认分组" : item[2];
          item[2] = groupName;
          ArrayList<String[]> list = rawGroups.get(groupName);
          if (list == null) {
            list = new ArrayList<>();
            rawGroups.put(groupName, list);
          }
          list.add(item);
        }
      }
    }

    LinkedHashMap<String, ArrayList<String[]>> groups = new LinkedHashMap<>();
    for (String savedGroup : AccountSortActivity.readSavedGroupOrder(activity)) {
      ArrayList<String[]> list = rawGroups.remove(savedGroup);
      if (list != null) {
        groups.put(savedGroup, list);
      }
    }
    groups.putAll(rawGroups);

    netTotal = total;
    grossAssets = assets;
    grossLiabilities = liabilities;
    content.addView(accountSummaryCard());

    gap(content, 8);
    content.addView(budgetAndRecurringEntries());

    if (groups.isEmpty()) {
      gap(content, 12);
      content.addView(emptyAccountBox());
    }

    for (Map.Entry<String, ArrayList<String[]>> entry : groups.entrySet()) {
      String group = entry.getKey();
      ArrayList<String[]> list = entry.getValue();
      BigDecimal sum = BigDecimal.ZERO;
      for (String[] item : list) sum = sum.add(new BigDecimal(item[6]));

      gap(content, 12);
      boolean collapsed = collapsedGroups.contains(group);
      boolean hasItems = !list.isEmpty();

      LinearLayout heading = new LinearLayout(activity);
      heading.setGravity(Gravity.CENTER_VERTICAL);
      heading.setPadding(dp(16), dp(4), dp(12), dp(4));
      heading.setBackground(segmentedShape(surface, (!collapsed && hasItems) ? 0 : 3));

      TextView groupName = text(group, 14, ink);
      groupName.setTypeface(null, Typeface.BOLD);
      groupName.setSingleLine(true);
      groupName.setEllipsize(TextUtils.TruncateAt.END);
      heading.addView(groupName, new LinearLayout.LayoutParams(0, dp(46), 1));

      TextView groupAmount = text(displayMoney(sum, baseCurrencyPrefix), 13, sum.signum() < 0 ? amountRed : ink);
      amountBindings.add(new AmountBinding(groupAmount, sum, baseCurrencyPrefix));
      heading.addView(groupAmount);

      ImageView arrow = new ImageView(activity);
      arrow.setImageResource(R.drawable.account_ref_arrow_right);
      arrow.setColorFilter(muted);
      arrow.setRotation(collapsed ? 0f : 90f);
      LinearLayout.LayoutParams arrowLp = new LinearLayout.LayoutParams(dp(20), dp(20));
      arrowLp.leftMargin = dp(4);
      heading.addView(arrow, arrowLp);
      content.addView(heading);

      LinearLayout rowsContainer = col();
      rowsContainer.setVisibility(collapsed ? View.GONE : View.VISIBLE);
      for (int idx = 0; idx < list.size(); idx++) {
        String[] item = list.get(idx);
        gap(rowsContainer, 2);
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(60));
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        int rowMode = (idx == list.size() - 1) ? 2 : 1;
        row.setBackground(segmentedShape(surface, rowMode));
        if (item[4].isEmpty() || accountIconResource(item[4]) != 0) {
          ImageView icon = new ImageView(activity);
          int resource = accountIconResource(item[4]);
          icon.setImageResource(resource == 0 ? R.drawable.account_ref_cash : resource);
          row.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
        } else {
          TextView icon = text(item[4], 15, accent);
          icon.setGravity(Gravity.CENTER);
          icon.setSingleLine(true);
          row.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
        }
        LinearLayout labels = col();
        labels.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(0, -2, 1);
        nameLp.leftMargin = dp(12);
        TextView nameLabel = text(item[1], 14, ink);
        nameLabel.setSingleLine(true);
        nameLabel.setEllipsize(TextUtils.TruncateAt.END);
        labels.addView(nameLabel);
        String expiry = expiryDescriptions.get(item[0]);
        if (expiry != null) {
          TextView expiryLabel = text(expiry, 11, muted);
          expiryLabel.setPadding(0, dp(4), 0, 0);
          labels.addView(expiryLabel);
        }
        row.addView(labels, nameLp);

        BigDecimal rowVal = new BigDecimal(item[5]);
        String rowCurrency = item[7];
        String rowPrefix = (!rowCurrency.isEmpty() && !rowCurrency.equals(baseCurrency))
            ? CurrencyStore.symbol(rowCurrency)
            : baseCurrencyPrefix;
        TextView amountView = text(displayMoney(rowVal, rowPrefix), 15, rowVal.signum() < 0 ? amountRed : ink);
        amountBindings.add(new AmountBinding(amountView, rowVal, rowPrefix));
        LinearLayout.LayoutParams amtLp = new LinearLayout.LayoutParams(-2, -2);
        amtLp.leftMargin = dp(16);
        row.addView(amountView, amtLp);
        row.setOnClickListener(v -> host.onOpenAccountDetail(item[0]));
        rowsContainer.addView(row);
      }
      content.addView(rowsContainer);

      heading.setOnClickListener(v -> {
        boolean nowCollapsed = collapsedGroups.add(group);
        if (!nowCollapsed) collapsedGroups.remove(group);
        UiTransitions.beginLayoutTransition(content);
        rowsContainer.setVisibility(nowCollapsed ? View.GONE : View.VISIBLE);
        heading.setBackground(segmentedShape(surface, (!nowCollapsed && hasItems) ? 0 : 3));
        arrow.setRotation(nowCollapsed ? 0f : 90f);
      });
    }
  }

  private void afterMutation() {
    refresh();
    host.onAccountsMutated();
  }

  private void resolvePalette() {
    boolean dark = (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
        == Configuration.UI_MODE_NIGHT_YES;
    bg = dark ? 0xff101418 : 0xfff8f9ff;
    surface = dark ? 0xff191c20 : 0xfff2f3f9;
    ink = dark ? 0xffe1e2e8 : 0xff191c20;
    muted = dark ? 0xffc3c7cf : 0xff42474e;
    accent = dark ? 0xffa0cafd : 0xff35618e;
    amountGreen = dark ? 0xff5dd4b1 : 0xff0d7a5f;
    amountRed = dark ? 0xffffb4ab : 0xffba1a1a;
  }

  /** Budget & recurring entries promoted out of the overflow menu into the page body. */
  private View budgetAndRecurringEntries() {
    boolean dark = (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
        == Configuration.UI_MODE_NIGHT_YES;
    int chipBg = dark ? 0xff184974 : 0xffd1e4ff;
    int chipFg = dark ? 0xffd1e4ff : 0xff184974;

    LinearLayout row = new LinearLayout(activity);
    row.setOrientation(LinearLayout.HORIZONTAL);

    View budget = entryChip(
        R.drawable.account_ref_budget, "预算与目标", chipBg, chipFg,
        host::onOpenBudgetManagement);
    LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, dp(44), 1f);
    left.rightMargin = dp(4);
    row.addView(budget, left);

    View recurring = entryChip(
        R.drawable.reference_ic_menu_cycle, "周期记账", chipBg, chipFg,
        () -> activity.startActivity(new android.content.Intent(activity, RecurringActivity.class)));
    LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, dp(44), 1f);
    right.leftMargin = dp(4);
    row.addView(recurring, right);
    return row;
  }

  private View entryChip(int iconRes, String label, int bg, int fg, Runnable click) {
    LinearLayout chip = new LinearLayout(activity);
    chip.setOrientation(LinearLayout.HORIZONTAL);
    chip.setGravity(Gravity.CENTER);
    chip.setBackground(segmentedShape(bg, 16));
    ImageView icon = new ImageView(activity);
    icon.setImageResource(iconRes);
    icon.setColorFilter(fg);
    chip.addView(icon, new LinearLayout.LayoutParams(dp(18), dp(18)));
    TextView textView = text(label, 13, fg);
    textView.setTypeface(null, Typeface.BOLD);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
    lp.leftMargin = dp(6);
    chip.addView(textView, lp);
    chip.setContentDescription(label);
    chip.setOnClickListener(v -> click.run());
    return chip;
  }

  private View accountSummaryCard() {
    FrameLayout card = new FrameLayout(activity);
    card.setBackground(shape(0xff54778a, 24));
    card.setClipToOutline(true);
    card.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(136)));

    ImageView image = new ImageView(activity);
    image.setImageResource(R.drawable.account_ref_cover);
    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
    card.addView(image, new FrameLayout.LayoutParams(-1, -1));

    View mask = new View(activity);
    mask.setBackgroundColor(bg == 0xff101418 ? 0x55000000 : 0x26000000);
    card.addView(mask, new FrameLayout.LayoutParams(-1, -1));

    LinearLayout overlay = col();
    overlay.setPadding(dp(16), dp(24), dp(16), dp(12));
    card.addView(overlay, new FrameLayout.LayoutParams(-1, -1));

    overlay.addView(text("净资产", 12, 0xE5FFFFFF));
    summaryNetView = new TextView(activity);
    summaryNetView.setTextColor(0xE5FFFFFF);
    summaryNetView.setSingleLine(true);
    summaryNetView.setText(formatSplitAmount(netTotal, baseCurrencyPrefix, 26, 14));
    LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, 0, 1);
    np.topMargin = dp(2);
    overlay.addView(summaryNetView, np);

    LinearLayout sums = new LinearLayout(activity);
    sums.setGravity(Gravity.CENTER_VERTICAL);
    summaryAssetsView = new TextView(activity);
    summaryAssetsView.setTextColor(0xE5FFFFFF);
    summaryAssetsView.setSingleLine(true);
    summaryAssetsView.setText(formatLabeledSplitAmount("总资产  ", grossAssets, baseCurrencyPrefix, 12, 16, 12));
    sums.addView(summaryAssetsView, new LinearLayout.LayoutParams(0, -2, 1));

    summaryLiabilitiesView = new TextView(activity);
    summaryLiabilitiesView.setTextColor(0xE5FFFFFF);
    summaryLiabilitiesView.setSingleLine(true);
    summaryLiabilitiesView.setText(formatLabeledSplitAmount("总负债  ", grossLiabilities, baseCurrencyPrefix, 12, 16, 12));
    sums.addView(summaryLiabilitiesView);
    overlay.addView(sums);

    summaryEyeView = new ImageView(activity);
    summaryEyeView.setPadding(dp(15), dp(15), dp(15), dp(15));
    updateEyeIcon();
    summaryEyeView.setOnClickListener(v -> {
      hideAmounts = !hideAmounts;
      updateAmountTexts();
    });
    FrameLayout.LayoutParams ep = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.RIGHT | Gravity.CENTER_VERTICAL);
    card.addView(summaryEyeView, ep);
    return card;
  }

  private void updateAmountTexts() {
    if (summaryNetView != null) {
      summaryNetView.setText(formatSplitAmount(netTotal, baseCurrencyPrefix, 26, 14));
    }
    if (summaryAssetsView != null) {
      summaryAssetsView.setText(formatLabeledSplitAmount("总资产  ", grossAssets, baseCurrencyPrefix, 12, 16, 12));
    }
    if (summaryLiabilitiesView != null) {
      summaryLiabilitiesView.setText(formatLabeledSplitAmount("总负债  ", grossLiabilities, baseCurrencyPrefix, 12, 16, 12));
    }
    if (summaryEyeView != null) updateEyeIcon();
    for (AmountBinding binding : amountBindings) {
      binding.view.setText(displayMoney(binding.value, binding.prefix));
    }
  }

  private View emptyAccountBox() {
    LinearLayout card = col();
    card.setPadding(dp(16), dp(14), dp(16), dp(14));
    card.setBackground(shape(surface, 18));
    TextView t = text("还没有账户", 16, ink);
    t.setTypeface(null, Typeface.BOLD);
    card.addView(t);
    TextView sub = text("点击右上角新增账户；记账时可选择关联账户。", 12, muted);
    sub.setPadding(0, dp(6), 0, 0);
    card.addView(sub);
    card.setOnClickListener(v -> showAccountDialog(activity, null, this::afterMutation));
    card.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    return card;
  }

  private void accountMore() {
    new MaterialAlertDialogBuilder(activity).setTitle("账户")
        .setItems(new String[]{"账户排序与管理", "分组排序", "隐藏账户"}, (d, i) -> {
          if (i == 0) host.onOpenAccountManage();
          else if (i == 1) groupSort();
          else showHiddenAccountsDialog();
        })
        .setNegativeButton("取消", null).show();
  }

  private void showHiddenAccountsDialog() {
    ArrayList<String[]> hiddenList = new ArrayList<>();
    try (Ledger ledger = new Ledger(activity)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      initTables(db);
      AccountProfiles.ensure(db);
      Map<String, BigDecimal> reservedMap = AccountBalances.reservedByAccount(db);
      java.util.HashMap<String, boolean[]> profileFlags = new java.util.HashMap<>();
      try (Cursor pc = db.rawQuery("SELECT account_id,hidden,auto_hide_zero FROM account_profiles", null)) {
        while (pc.moveToNext()) {
          profileFlags.put(pc.getString(0), new boolean[]{pc.getInt(1) != 0, pc.getInt(2) != 0});
        }
      }
      try (Cursor c = db.rawQuery("SELECT id,name,account_group,balance FROM asset_accounts ORDER BY sort_order,rowid", null)) {
        while (c.moveToNext()) {
          String id = c.getString(0);
          boolean[] flags = profileFlags.get(id);
          if (flags == null) continue;
          BigDecimal val = BigDecimal.ZERO;
          try {
            BigDecimal base = MoneyValues.parse(c.getString(3), true);
            BigDecimal reserved = reservedMap.get(id);
            val = reserved == null ? base : base.subtract(reserved);
          } catch (Exception ignored) {
          }
          if (flags[0] || (flags[1] && val.signum() == 0)) {
            hiddenList.add(new String[]{id, c.getString(1) + "（" + c.getString(2) + "）"});
          }
        }
      }
    }
    if (hiddenList.isEmpty()) {
      Toast.makeText(activity, "暂无已隐藏的账户", Toast.LENGTH_SHORT).show();
      return;
    }
    String[] labels = new String[hiddenList.size()];
    for (int i = 0; i < hiddenList.size(); i++) labels[i] = hiddenList.get(i)[1];
    new MaterialAlertDialogBuilder(activity).setTitle("已隐藏账户")
        .setItems(labels, (d, idx) -> host.onOpenAccountDetail(hiddenList.get(idx)[0]))
        .setNegativeButton("关闭", null).show();
  }

  private void groupSort() {
    ArrayList<String> rawGroups = new ArrayList<>();
    try (Ledger ledger = new Ledger(activity);
         Cursor c = ledger.getReadableDatabase().rawQuery("SELECT account_group FROM asset_accounts ORDER BY sort_order,rowid", null)) {
      while (c.moveToNext()) {
        String raw = c.getString(0);
        String group = (raw == null || raw.trim().isEmpty()) ? "默认分组" : raw;
        if (!rawGroups.contains(group)) rawGroups.add(group);
      }
    }
    ArrayList<String> groups = new ArrayList<>();
    for (String saved : AccountSortActivity.readSavedGroupOrder(activity)) {
      if (rawGroups.remove(saved)) {
        groups.add(saved);
      }
    }
    groups.addAll(rawGroups);
    if (groups.isEmpty()) {
      Toast.makeText(activity, "暂无账户分组", Toast.LENGTH_SHORT).show();
      return;
    }
    new MaterialAlertDialogBuilder(activity).setTitle("分组排序")
        .setItems(groups.toArray(new String[0]), (dialog, index) -> new MaterialAlertDialogBuilder(activity)
            .setTitle(groups.get(index))
            .setItems(new String[]{"上移", "下移"}, (d, which) -> moveGroup(groups.get(index), which == 0 ? -1 : 1))
            .setNegativeButton("取消", null).show())
        .setNegativeButton("关闭", null).show();
  }

  private void moveGroup(String target, int delta) {
    try (Ledger ledger = new Ledger(activity)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ArrayList<String> groups = new ArrayList<>();
      db.beginTransaction();
      try {
        LinkedHashMap<String, ArrayList<String>> grouped = new LinkedHashMap<>();
        try (Cursor c = db.rawQuery("SELECT id,account_group FROM asset_accounts ORDER BY sort_order,rowid", null)) {
          while (c.moveToNext()) {
            String raw = c.getString(1);
            String group = (raw == null || raw.trim().isEmpty()) ? "默认分组" : raw;
            ArrayList<String> ids = grouped.get(group);
            if (ids == null) {
              ids = new ArrayList<>();
              grouped.put(group, ids);
            }
            ids.add(c.getString(0));
          }
        }
        ArrayList<String> dbGroups = new ArrayList<>(grouped.keySet());
        for (String saved : AccountSortActivity.readSavedGroupOrder(activity)) {
          if (dbGroups.remove(saved)) {
            groups.add(saved);
          }
        }
        groups.addAll(dbGroups);
        int from = groups.indexOf(target), to = from + delta;
        if (from >= 0 && to >= 0 && to < groups.size()) Collections.swap(groups, from, to);
        int order = 0;
        for (String group : groups) {
          for (String id : grouped.get(group)) {
            ContentValues values = new ContentValues();
            values.put("sort_order", order++);
            if (db.update("asset_accounts", values, "id=?", new String[]{id}) != 1) {
              throw new IllegalStateException("账户列表已变化");
            }
          }
        }
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
      AccountSortActivity.saveGroupOrder(activity, groups);
      afterMutation();
    } catch (Exception e) {
      Toast.makeText(activity, "排序失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
    }
  }

  static void initTables(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS asset_accounts(id TEXT PRIMARY KEY,name TEXT NOT NULL,account_group TEXT NOT NULL,bank TEXT NOT NULL,icon TEXT NOT NULL,balance TEXT NOT NULL,sort_order INTEGER NOT NULL DEFAULT 0)");
    db.execSQL("CREATE TABLE IF NOT EXISTS monthly_budgets(month TEXT PRIMARY KEY, amount TEXT NOT NULL)");
  }

  static int accountIconResource(String value) {
    if (value == null) return 0;
    switch (value) {
      case "@account:cash": return R.drawable.account_choice_ic_account_cash;
      case "@account:card": return R.drawable.account_choice_ic_account_card;
      case "@account:credit": return R.drawable.account_choice_ic_account_card2;
      case "@account:borrow": return R.drawable.account_choice_ic_account_borrow;
      case "@account:online": return R.drawable.account_choice_ic_account_net;
      case "@account:car": return R.drawable.account_choice_ic_account_car;
      case "@account:card3": return R.drawable.account_choice_ic_account_card3;
      case "@account:card4": return R.drawable.account_choice_ic_account_card4;
      case "@account:prepaid": return R.drawable.account_choice_ic_account_chongdian;
      case "@account:cloud": return R.drawable.account_choice_ic_account_cloud;
      case "@account:fuel": return R.drawable.account_choice_ic_account_jiayou;
      case "@account:custom": return R.drawable.account_choice_ic_account_custom;
      default: return 0;
    }
  }

  private static String accountIconLabel(String value) {
    switch (value) {
      case "@account:cash": return "现金";
      case "@account:card": return "银行卡";
      case "@account:credit": return "信用卡";
      case "@account:borrow": return "借贷";
      case "@account:online": return "网络账户";
      case "@account:car": return "车辆";
      case "@account:card3": return "卡片样式二";
      case "@account:card4": return "卡片样式三";
      case "@account:prepaid": return "充值账户";
      case "@account:cloud": return "云账户";
      case "@account:fuel": return "加油账户";
      default: return value.isEmpty() ? "默认" : value;
    }
  }

  private static void showAccountIconPicker(Activity activity, String[] selected, TextView target, int accent, int muted) {
    float density = activity.getResources().getDisplayMetrics().density;
    int p8 = Math.round(8 * density);
    int p24 = Math.round(24 * density);
    int p72 = Math.round(72 * density);
    String[] labels = {"现金", "银行卡", "信用卡", "借贷", "网络账户", "车辆", "卡片样式二", "卡片样式三", "充值账户", "云账户", "加油账户", "自定义文字"};
    String[] values = {"@account:cash", "@account:card", "@account:credit", "@account:borrow", "@account:online", "@account:car", "@account:card3", "@account:card4", "@account:prepaid", "@account:cloud", "@account:fuel", ""};
    int[] icons = {R.drawable.account_choice_ic_account_cash, R.drawable.account_choice_ic_account_card, R.drawable.account_choice_ic_account_card2, R.drawable.account_choice_ic_account_borrow, R.drawable.account_choice_ic_account_net, R.drawable.account_choice_ic_account_car, R.drawable.account_choice_ic_account_card3, R.drawable.account_choice_ic_account_card4, R.drawable.account_choice_ic_account_chongdian, R.drawable.account_choice_ic_account_cloud, R.drawable.account_choice_ic_account_jiayou, R.drawable.account_choice_ic_account_custom};
    LinearLayout grid = new LinearLayout(activity);
    grid.setOrientation(LinearLayout.VERTICAL);
    grid.setPadding(p8, 0, p8, p8);
    ScrollView scroll = new ScrollView(activity);
    scroll.addView(grid);
    androidx.appcompat.app.AlertDialog picker = new MaterialAlertDialogBuilder(activity)
        .setTitle("账户图标").setView(scroll).setNegativeButton("取消", null).create();
    for (int row = 0; row < (labels.length + 3) / 4; row++) {
      LinearLayout line = new LinearLayout(activity);
      for (int column = 0; column < 4; column++) {
        int index = row * 4 + column;
        if (index >= labels.length) {
          line.addView(new View(activity), new LinearLayout.LayoutParams(0, p72, 1));
          continue;
        }
        LinearLayout cell = new LinearLayout(activity);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(0, p8, 0, p8);
        ImageView image = new ImageView(activity);
        image.setImageResource(icons[index]);
        LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(p24, p24);
        imageParams.setMargins(p8, p8, p8, p8);
        cell.addView(image, imageParams);
        TextView label = new TextView(activity);
        label.setText(labels[index]);
        label.setTextSize(12);
        label.setTextColor(muted);
        label.setGravity(Gravity.CENTER);
        cell.addView(label);
        cell.setContentDescription(labels[index]);
        cell.setOnClickListener(v -> {
          picker.dismiss();
          if (index == labels.length - 1) {
            EditText custom = new EditText(activity);
            custom.setSingleLine(true);
            custom.setHint("图标文字");
            if (!selected[0].startsWith("@account:")) custom.setText(selected[0]);
            new MaterialAlertDialogBuilder(activity).setTitle("自定义图标文字").setView(custom)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定", (d, w) -> {
                  selected[0] = custom.getText().toString().trim();
                  target.setText("账户图标  " + accountIconLabel(selected[0]) + "  ›");
                }).show();
          } else {
            selected[0] = values[index];
            target.setText("账户图标  " + labels[index] + "  ›");
          }
        });
        line.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
      }
      grid.addView(line);
    }
    picker.show();
  }

  private static EditText dialogField(Activity activity, LinearLayout form, String hint, String value, boolean number) {
    EditText e = new EditText(activity);
    e.setSingleLine(true);
    e.setHint(hint);
    e.setText(value);
    if (number) {
      e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
    }
    form.addView(e);
    return e;
  }

  private static AutoCompleteTextView dialogChoice(Activity activity, LinearLayout form, String hint, String value, List<String> options) {
    AutoCompleteTextView field = new AutoCompleteTextView(activity);
    field.setSingleLine(true);
    field.setHint(hint);
    field.setAdapter(new android.widget.ArrayAdapter<>(activity, android.R.layout.simple_dropdown_item_1line, options));
    field.setThreshold(0);
    field.setText(value, false);
    form.addView(field);
    return field;
  }

  private static int optionalDay(String value, String label, int max) {
    String raw = value.trim();
    if (raw.isEmpty()) return 0;
    try {
      int number = Integer.parseInt(raw);
      if (number < 1 || number > max) throw new NumberFormatException();
      return number;
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(label + "须为 1–" + max);
    }
  }

  static void showAccountDialog(Activity activity, String[] item, Runnable onSaved) {
    if (item == null) {
      AccountTypeSelectActivity.startForCreate(activity);
    } else {
      android.content.Intent intent = new android.content.Intent(activity, AccountCreateActivity.class)
          .putExtra(AccountCreateActivity.EXTRA_ACCOUNT_ID, item[0]);
      activity.startActivity(intent);
    }
  }

  private int dp(int n) {
    return Math.round(n * activity.getResources().getDisplayMetrics().density);
  }

  private TextView text(String s, int size, int color) {
    TextView v = new TextView(activity);
    v.setText(s);
    v.setTextSize(size);
    v.setTextColor(color);
    return v;
  }

  private LinearLayout col() {
    LinearLayout v = new LinearLayout(activity);
    v.setOrientation(LinearLayout.VERTICAL);
    return v;
  }

  private void gap(LinearLayout target, int h) {
    target.addView(new View(activity), new LinearLayout.LayoutParams(1, dp(h)));
  }

  private GradientDrawable shape(int color, int radius) {
    GradientDrawable shape = new GradientDrawable();
    shape.setColor(color);
    shape.setCornerRadius(dp(radius));
    return shape;
  }

  /** mode: 0 = top (16/4), 1 = center (4/4), 2 = bottom (4/16), 3 = single (16/16). */
  private GradientDrawable segmentedShape(int color, int mode) {
    float big = dp(16);
    float small = dp(4);
    float topR = (mode == 0 || mode == 3) ? big : small;
    float botR = (mode == 2 || mode == 3) ? big : small;
    GradientDrawable shape = new GradientDrawable();
    shape.setColor(color);
    shape.setCornerRadii(new float[]{topR, topR, topR, topR, botR, botR, botR, botR});
    return shape;
  }

  private void applyTitleDropdownIcon() {
    if (titleView == null) return;
    Drawable down = ContextCompat.getDrawable(activity, R.drawable.reference_ic_menu_down);
    if (down != null) {
      down = down.mutate();
      down.setTint(ink);
      titleView.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, down, null);
    }
  }

  private void updateEyeIcon() {
    if (summaryEyeView == null) return;
    summaryEyeView.setImageResource(hideAmounts ? R.drawable.budget_ic_eye_off : R.drawable.account_ref_eye);
    if (hideAmounts) {
      summaryEyeView.setColorFilter(0x80FFFFFF);
    } else {
      summaryEyeView.clearColorFilter();
    }
    summaryEyeView.setContentDescription(hideAmounts ? "显示金额" : "隐藏金额");
  }

  private CharSequence formatSplitAmount(BigDecimal value, String prefix, int integerSp, int decimalSp) {
    String raw = displayMoney(value, prefix);
    SpannableString span = new SpannableString(raw);
    int dot = raw.lastIndexOf('.');
    if (dot > 0 && !hideAmounts) {
      span.setSpan(new AbsoluteSizeSpan(integerSp, true), 0, dot, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      span.setSpan(new AbsoluteSizeSpan(decimalSp, true), dot, raw.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    } else {
      span.setSpan(new AbsoluteSizeSpan(integerSp, true), 0, raw.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    return span;
  }

  private CharSequence formatLabeledSplitAmount(
      String label, BigDecimal value, String prefix, int labelSp, int integerSp, int decimalSp) {
    SpannableStringBuilder sb = new SpannableStringBuilder(label);
    sb.setSpan(new AbsoluteSizeSpan(labelSp, true), 0, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    sb.setSpan(new ForegroundColorSpan(0xCCFFFFFF), 0, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    int start = sb.length();
    sb.append(formatSplitAmount(value, prefix, integerSp, decimalSp));
    sb.setSpan(new ForegroundColorSpan(0xE5FFFFFF), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    return sb;
  }

  private String displayMoney(BigDecimal n, String prefix) {
    if (hideAmounts) return "••••";
    String formatted = n.setScale(2, RoundingMode.HALF_UP).toPlainString();
    return (prefix == null || prefix.isEmpty()) ? formatted : prefix + formatted;
  }

  private ImageView iconButton(int resource, String description, Runnable click) {
    ImageView view = new ImageView(activity);
    view.setImageResource(resource);
    view.setColorFilter(muted);
    view.setPadding(dp(14), dp(14), dp(14), dp(14));
    view.setContentDescription(description);
    view.setOnClickListener(v -> click.run());
    return view;
  }
}
