package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Full-screen Activity for reordering asset accounts (DB sort_order) and account groups
 * (SharedPreferences "account_group_order").
 */
public final class AccountSortActivity extends Activity {

  public static void start(Context context) {
    context.startActivity(new Intent(context, AccountSortActivity.class));
  }

  private static final String PREFS_GROUP_ORDER = "account_group_order";
  private static final String KEY_ORDER = "order";

  private static final int TAB_ACCOUNTS = 0;
  private static final int TAB_GROUPS = 1;

  private SettingsUi ui;
  private LinearLayout tabBar;
  private LinearLayout listContainer;
  private TextView saveButton;
  private int activeTab = TAB_ACCOUNTS;
  private boolean accountsDirty;
  private boolean groupsDirty;

  private final List<AccountRow> accounts = new ArrayList<>();
  private final List<GroupRow> groups = new ArrayList<>();

  private static final class AccountRow {
    final String id;
    final String name;
    final String group;
    final String balance;
    final String icon;

    AccountRow(String id, String name, String group, String balance, String icon) {
      this.id = id;
      this.name = name;
      this.group = group;
      this.balance = balance;
      this.icon = icon;
    }
  }

  private static final class GroupRow {
    final String name;
    final int count;

    GroupRow(String name, int count) {
      this.name = name;
      this.count = count;
    }
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);
    if (savedInstanceState != null) {
      activeTab = savedInstanceState.getInt("activeTab", TAB_ACCOUNTS);
    }

    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();
    root.addView(ui.toolbar("账户与分组排序", this::finish), new LinearLayout.LayoutParams(-1, ui.dp(56)));

    tabBar = ui.row();
    ui.pad(tabBar, 8, 8, 8, 8);
    root.addView(tabBar);

    ScrollView scroll = new ScrollView(this);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

    listContainer = ui.col();
    ui.pad(listContainer, 8, 4, 8, 16);
    scroll.addView(listContainer);

    LinearLayout footer = ui.col();
    ui.pad(footer, 16, 8, 16, 16);
    saveButton = ui.label("保存排序", 15, ui.dark ? 0xFF003258 : Color.WHITE, true);
    saveButton.setGravity(Gravity.CENTER);
    ui.pad(saveButton, 0, 14, 0, 14);
    saveButton.setBackground(ui.shape(ui.accent, 24));
    saveButton.setOnClickListener(v -> saveCurrentAndDirty());
    footer.addView(saveButton, new LinearLayout.LayoutParams(-1, -2));
    root.addView(footer);

    setContentView(root);
    loadData();
    renderAll();
  }

  @Override
  protected void onResume() {
    super.onResume();
    AppearanceSettings.refreshIfChanged(this);
  }

  @Override
  protected void onSaveInstanceState(Bundle outState) {
    super.onSaveInstanceState(outState);
    outState.putInt("activeTab", activeTab);
  }

  private void loadData() {
    accounts.clear();
    groups.clear();
    Map<String, Integer> groupCounts = new LinkedHashMap<>();

    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountOverviewController.initTables(db);
      try (Cursor c = db.rawQuery(
          "SELECT id, name, account_group, balance, icon FROM asset_accounts ORDER BY sort_order, rowid",
          null)) {
        while (c.moveToNext()) {
          String id = c.getString(0);
          String name = c.getString(1);
          String group = c.getString(2);
          if (group == null || group.trim().isEmpty()) group = "默认分组";
          String bal = formatBalance(c.getString(3));
          String icon = c.getString(4);
          accounts.add(new AccountRow(id, name, group, bal, icon == null ? "" : icon));
          groupCounts.put(group, groupCounts.getOrDefault(group, 0) + 1);
        }
      }
    }

    List<String> savedOrder = readSavedGroupOrder();
    for (String g : savedOrder) {
      Integer count = groupCounts.remove(g);
      if (count != null) {
        groups.add(new GroupRow(g, count));
      }
    }
    for (Map.Entry<String, Integer> entry : groupCounts.entrySet()) {
      groups.add(new GroupRow(entry.getKey(), entry.getValue()));
    }
    accountsDirty = false;
    groupsDirty = false;
  }

  static List<String> readSavedGroupOrder(Context context) {
    List<String> out = new ArrayList<>();
    if (context == null) return out;
    SharedPreferences prefs =
        context.getApplicationContext().getSharedPreferences(PREFS_GROUP_ORDER, MODE_PRIVATE);
    String raw = prefs.getString(KEY_ORDER, "");
    if (raw == null || raw.isEmpty()) return out;
    try {
      JSONArray arr = new JSONArray(raw);
      for (int i = 0; i < arr.length(); i++) {
        String item = arr.optString(i, "").trim();
        if (!item.isEmpty() && !out.contains(item)) {
          out.add(item);
        }
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  static void saveGroupOrder(Context context, List<String> order) {
    if (context == null || order == null) return;
    JSONArray arr = new JSONArray();
    for (String g : order) {
      if (g == null) continue;
      String clean = g.trim();
      if (!clean.isEmpty()) {
        arr.put(clean);
      }
    }
    context.getApplicationContext()
        .getSharedPreferences(PREFS_GROUP_ORDER, MODE_PRIVATE)
        .edit()
        .putString(KEY_ORDER, arr.toString())
        .apply();
  }

  private List<String> readSavedGroupOrder() {
    return readSavedGroupOrder(this);
  }

  private void renderAll() {
    renderTabs();
    renderList();
  }

  private void renderTabs() {
    tabBar.removeAllViews();
    tabBar.addView(tabButton("账户排序", TAB_ACCOUNTS), new LinearLayout.LayoutParams(0, -2, 1));
    View spacer = new View(this);
    tabBar.addView(spacer, new LinearLayout.LayoutParams(ui.dp(10), 1));
    tabBar.addView(tabButton("分组排序", TAB_GROUPS), new LinearLayout.LayoutParams(0, -2, 1));
  }

  private View tabButton(String title, int tabIndex) {
    boolean selected = activeTab == tabIndex;
    int selectedText = ui.dark ? 0xFF003258 : Color.WHITE;
    TextView tv = ui.label(title, 14, selected ? selectedText : ui.text, selected);
    tv.setGravity(Gravity.CENTER);
    ui.pad(tv, 0, 10, 0, 10);
    tv.setBackground(ui.shape(selected ? ui.accent : ui.surface, 20));
    tv.setOnClickListener(v -> {
      if (activeTab != tabIndex) {
        activeTab = tabIndex;
        renderAll();
      }
    });
    return tv;
  }

  private void renderList() {
    listContainer.removeAllViews();
    if (activeTab == TAB_ACCOUNTS) {
      if (accounts.isEmpty()) {
        TextView empty = ui.label("暂无账户可排序", 14, ui.muted, false);
        empty.setGravity(Gravity.CENTER);
        ui.pad(empty, 0, 48, 0, 0);
        listContainer.addView(empty);
        return;
      }
      int n = accounts.size();
      for (int i = 0; i < n; i++) {
        final int idx = i;
        AccountRow row = accounts.get(idx);
        int mode = n == 1 ? 3 : (idx == 0 ? 0 : (idx == n - 1 ? 2 : 1));
        listContainer.addView(buildSortRow(
            idx,
            n,
            row.icon,
            (idx + 1) + ". " + row.name,
            row.group + " · ¥" + row.balance,
            mode,
            () -> moveAccount(idx, 0),
            () -> moveAccount(idx, idx - 1),
            () -> moveAccount(idx, idx + 1)));
        if (idx < n - 1) ui.gap(listContainer, 2);
      }
    } else {
      if (groups.isEmpty()) {
        TextView empty = ui.label("暂无分组可排序", 14, ui.muted, false);
        empty.setGravity(Gravity.CENTER);
        ui.pad(empty, 0, 48, 0, 0);
        listContainer.addView(empty);
        return;
      }
      int n = groups.size();
      for (int i = 0; i < n; i++) {
        final int idx = i;
        GroupRow row = groups.get(idx);
        int mode = n == 1 ? 3 : (idx == 0 ? 0 : (idx == n - 1 ? 2 : 1));
        listContainer.addView(buildSortRow(
            idx,
            n,
            "@account:custom",
            (idx + 1) + ". " + row.name,
            row.count + " 个账户",
            mode,
            () -> moveGroup(idx, 0),
            () -> moveGroup(idx, idx - 1),
            () -> moveGroup(idx, idx + 1)));
        if (idx < n - 1) ui.gap(listContainer, 2);
      }
    }
  }

  private View buildSortRow(
      int index,
      int total,
      String iconKey,
      String title,
      String subtitle,
      int segmentMode,
      Runnable onTop,
      Runnable onUp,
      Runnable onDown) {
    LinearLayout row = ui.row();
    row.setMinimumHeight(ui.dp(60));
    row.setBackground(ui.segmentedShape(ui.surface, segmentMode));
    ui.pad(row, 16, 12, 12, 12);

    int iconRes = AccountOverviewController.accountIconResource(iconKey);
    if (iconKey == null || iconKey.isEmpty() || iconRes != 0) {
      ImageView iconView = new ImageView(this);
      iconView.setImageResource(iconRes == 0 ? R.drawable.account_ref_cash : iconRes);
      LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24));
      ip.rightMargin = ui.dp(12);
      row.addView(iconView, ip);
    } else {
      TextView iconBadge = ui.label(iconKey, 14, ui.accent, true);
      iconBadge.setGravity(Gravity.CENTER);
      iconBadge.setSingleLine(true);
      LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24));
      ip.rightMargin = ui.dp(12);
      row.addView(iconBadge, ip);
    }

    LinearLayout info = ui.col();
    TextView titleView = ui.label(title, 14, ui.text, false);
    titleView.setSingleLine(true);
    titleView.setEllipsize(TextUtils.TruncateAt.END);
    info.addView(titleView);
    TextView sub = ui.label(subtitle, 11, ui.muted, false);
    sub.setSingleLine(true);
    sub.setEllipsize(TextUtils.TruncateAt.END);
    ui.pad(sub, 0, 2, 0, 0);
    info.addView(sub);
    row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

    boolean canUp = index > 0;
    boolean canDown = index < total - 1;
    row.addView(controlChip("置顶", canUp, onTop));
    row.addView(spacer(4));
    row.addView(controlChip("↑", canUp, onUp));
    row.addView(spacer(4));
    row.addView(controlChip("↓", canDown, onDown));

    ImageView dragHandle = new ImageView(this);
    dragHandle.setImageResource(R.drawable.account_ref_sort);
    dragHandle.setColorFilter(ui.muted);
    LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
    hp.leftMargin = ui.dp(8);
    row.addView(dragHandle, hp);
    return row;
  }

  private View controlChip(String label, boolean enabled, Runnable action) {
    TextView tv = ui.label(label, 11, enabled ? ui.accent : ui.muted, enabled);
    tv.setGravity(Gravity.CENTER);
    ui.pad(tv, 8, 5, 8, 5);
    tv.setBackground(ui.shape(enabled ? ui.accentSoft : ui.background, 12));
    tv.setAlpha(enabled ? 1f : 0.45f);
    if (enabled) {
      tv.setOnClickListener(v -> action.run());
    }
    return tv;
  }

  private View spacer(int dpWidth) {
    View v = new View(this);
    v.setLayoutParams(new LinearLayout.LayoutParams(ui.dp(dpWidth), 1));
    return v;
  }

  private void moveAccount(int from, int to) {
    if (from == to || to < 0 || to >= accounts.size()) return;
    if (to == 0) {
      AccountRow item = accounts.remove(from);
      accounts.add(0, item);
    } else {
      Collections.swap(accounts, from, to);
    }
    accountsDirty = true;
    renderList();
  }

  private void moveGroup(int from, int to) {
    if (from == to || to < 0 || to >= groups.size()) return;
    if (to == 0) {
      GroupRow item = groups.remove(from);
      groups.add(0, item);
    } else {
      Collections.swap(groups, from, to);
    }
    groupsDirty = true;
    renderList();
  }

  private void saveCurrentAndDirty() {
    boolean saveAccounts = accountsDirty || activeTab == TAB_ACCOUNTS;
    boolean saveGroups = groupsDirty || activeTab == TAB_GROUPS;

    if (saveAccounts && !accounts.isEmpty()) {
      try (Ledger ledger = new Ledger(this)) {
        SQLiteDatabase db = ledger.getWritableDatabase();
        db.beginTransaction();
        try {
          for (int i = 0; i < accounts.size(); i++) {
            ContentValues cv = new ContentValues();
            cv.put("sort_order", i);
            db.update("asset_accounts", cv, "id=?", new String[]{accounts.get(i).id});
          }
          db.setTransactionSuccessful();
        } finally {
          db.endTransaction();
        }
        accountsDirty = false;
      } catch (Exception e) {
        Toast.makeText(this, "保存账户排序失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        return;
      }
    }

    if (saveGroups && !groups.isEmpty()) {
      List<String> order = new ArrayList<>(groups.size());
      for (GroupRow g : groups) {
        order.add(g.name);
      }
      saveGroupOrder(this, order);
      groupsDirty = false;
    }

    Toast.makeText(this, "排序已保存", Toast.LENGTH_SHORT).show();
    finish();
  }

  private static String formatBalance(String raw) {
    try {
      BigDecimal val = MoneyValues.parse(raw, true).setScale(2, RoundingMode.HALF_UP);
      return new DecimalFormat("#,##0.00").format(val);
    } catch (Exception e) {
      return raw == null ? "0.00" : raw;
    }
  }
}
