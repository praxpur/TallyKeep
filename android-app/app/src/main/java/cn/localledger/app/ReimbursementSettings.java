package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Preferences and full-screen settings page for the reimbursement workflow. */
public final class ReimbursementSettings {
  public static final String PREFS = "reimbursement_settings";
  public static final String KEY_DEFAULT_ACCOUNT_ID = "defaultAccountId";
  public static final String KEY_COUNT_IN_STATS_MODE = "countInStatsMode";
  public static final String KEY_AUTO_MARK_CATEGORY_IDS = "autoMarkCategoryIds";

  public static final String MODE_KEEP_EXPENSE = "keep_expense";
  public static final String MODE_OFFSET_EXPENSE = "offset_expense";

  private ReimbursementSettings() {}

  public static String getDefaultAccountId(Context context) {
    return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY_DEFAULT_ACCOUNT_ID, "");
  }

  public static String getCountInStatsMode(Context context) {
    String mode =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_COUNT_IN_STATS_MODE, MODE_KEEP_EXPENSE);
    return MODE_OFFSET_EXPENSE.equals(mode) ? MODE_OFFSET_EXPENSE : MODE_KEEP_EXPENSE;
  }

  public static Set<String> getAutoMarkCategoryIds(Context context) {
    String raw =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_AUTO_MARK_CATEGORY_IDS, "[]");
    Set<String> ids = new LinkedHashSet<>();
    try {
      JSONArray arr = new JSONArray(raw);
      for (int i = 0; i < arr.length(); i++) {
        String id = arr.optString(i, "").trim();
        if (!id.isEmpty()) ids.add(id);
      }
    } catch (JSONException ignored) {
      // Return empty set if malformed.
    }
    return ids;
  }

  public static boolean isAutoMarkCategory(Context context, String categoryId) {
    if (categoryId == null || categoryId.trim().isEmpty()) return false;
    return getAutoMarkCategoryIds(context).contains(categoryId.trim());
  }

  public static void show(Activity a) {
    SettingsDetailActivity.start(a, SettingsDetailActivity.SCREEN_REIMBURSEMENT);
  }

  /** Full-screen settings page; every change is persisted immediately. */
  static void renderPage(Activity a, SettingsUi ui, LinearLayout body) {
    final String[] selectedAccountId = {getDefaultAccountId(a)};
    final String[] selectedMode = {getCountInStatsMode(a)};
    final Set<String> selectedCategoryIds = new LinkedHashSet<>(getAutoMarkCategoryIds(a));

    List<String> accountIds = new ArrayList<>();
    List<String> accountLabels = new ArrayList<>();
    accountIds.add("");
    accountLabels.add("不指定默认账户");

    List<CategoryStore.Category> expenseCategories = new ArrayList<>();
    try (Ledger ledger = new Ledger(a)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      try (Cursor c =
          db.rawQuery(
              "SELECT id, name, account_group FROM asset_accounts ORDER BY sort_order, rowid",
              null)) {
        while (c.moveToNext()) {
          accountIds.add(c.getString(0));
          accountLabels.add(c.getString(1) + " · " + c.getString(2));
        }
      }
      expenseCategories.addAll(CategoryStore.list(db, "expenses"));
    }

    body.addView(
        ui.infoCard(
            R.drawable.setting_ref_ic_information_outline,
            "报销设置",
            "默认收款账户、统计口径与自动标记分类，修改后立即生效，返回报销管理即可看到新口径。"));

    // 1. Default receiving account
    body.addView(ui.sectionTitle("默认收款账户"));
    LinearLayout accountRow = ui.col();
    accountRow.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(accountRow, 16, 12, 16, 12);
    accountRow.addView(ui.label("报销到账默认账户", 15, ui.text, true));
    TextView accountValueView = ui.label("", 13, ui.muted, false);
    ui.pad(accountValueView, 0, 4, 0, 0);
    accountRow.addView(accountValueView);

    Runnable refreshAccountLabel =
        () -> {
          int idx = accountIds.indexOf(selectedAccountId[0]);
          accountValueView.setText(idx >= 0 ? accountLabels.get(idx) + "  ›" : "不指定默认账户  ›");
        };
    refreshAccountLabel.run();

    accountRow.setOnClickListener(
        v -> {
          int checked = Math.max(0, accountIds.indexOf(selectedAccountId[0]));
          new MaterialAlertDialogBuilder(a)
              .setTitle("选择默认收款账户")
              .setSingleChoiceItems(
                  accountLabels.toArray(new String[0]),
                  checked,
                  (d, which) -> {
                    selectedAccountId[0] = accountIds.get(which);
                    persist(a, selectedAccountId[0], selectedMode[0], selectedCategoryIds);
                    refreshAccountLabel.run();
                    d.dismiss();
                  })
              .setNegativeButton("取消", null)
              .show();
        });
    body.addView(accountRow);

    // 2. Statistics mode
    body.addView(ui.sectionTitle("报销统计口径"));
    LinearLayout modeCard = ui.col();
    modeCard.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(modeCard, 12, 8, 12, 8);

    RadioGroup modeGroup = new RadioGroup(a);
    RadioButton keepBtn = new RadioButton(a);
    keepBtn.setId(View.generateViewId());
    keepBtn.setText("保留原支出（报销单独记录）");
    keepBtn.setTextColor(ui.text);
    keepBtn.setTextSize(14);
    keepBtn.setButtonTintList(BudgetUiKit.checkTintList(ui));
    ui.pad(keepBtn, 4, 6, 4, 6);

    RadioButton offsetBtn = new RadioButton(a);
    offsetBtn.setId(View.generateViewId());
    offsetBtn.setText("冲抵原支出（报销后净支出减少）");
    offsetBtn.setTextColor(ui.text);
    offsetBtn.setTextSize(14);
    offsetBtn.setButtonTintList(BudgetUiKit.checkTintList(ui));
    ui.pad(offsetBtn, 4, 6, 4, 6);

    modeGroup.addView(keepBtn);
    modeGroup.addView(offsetBtn);
    if (MODE_OFFSET_EXPENSE.equals(selectedMode[0])) {
      offsetBtn.setChecked(true);
    } else {
      keepBtn.setChecked(true);
    }
    modeGroup.setOnCheckedChangeListener(
        (group, checkedId) -> {
          selectedMode[0] =
              checkedId == offsetBtn.getId() ? MODE_OFFSET_EXPENSE : MODE_KEEP_EXPENSE;
          persist(a, selectedAccountId[0], selectedMode[0], selectedCategoryIds);
        });
    modeCard.addView(modeGroup);
    body.addView(modeCard);

    // 3. Auto-mark categories
    body.addView(ui.sectionTitle("自动标记待报销分类"));
    LinearLayout catCard = ui.col();
    catCard.setBackground(ui.segmentedShape(ui.surface, 3));
    ui.pad(catCard, 16, 12, 16, 12);
    catCard.addView(ui.label("记账时自动标记为待报销的分类", 15, ui.text, true));
    TextView catValueView = ui.label("", 13, ui.muted, false);
    ui.pad(catValueView, 0, 4, 0, 0);
    catCard.addView(catValueView);

    Runnable refreshCategoryLabel =
        () -> {
          if (selectedCategoryIds.isEmpty()) {
            catValueView.setText("未选择（手动标记）  ›");
          } else {
            List<String> names = new ArrayList<>();
            for (CategoryStore.Category c : expenseCategories) {
              if (selectedCategoryIds.contains(c.id)) names.add(c.name);
            }
            catValueView.setText(
                "已选 "
                    + selectedCategoryIds.size()
                    + " 个"
                    + (names.isEmpty() ? "" : "：" + String.join("、", names))
                    + "  ›");
          }
        };
    refreshCategoryLabel.run();

    catCard.setOnClickListener(
        v -> {
          if (expenseCategories.isEmpty()) {
            ui.notice("暂无可用的支出分类");
            return;
          }
          String[] labels = new String[expenseCategories.size()];
          boolean[] checked = new boolean[expenseCategories.size()];
          for (int i = 0; i < expenseCategories.size(); i++) {
            CategoryStore.Category c = expenseCategories.get(i);
            labels[i] = c.name;
            checked[i] = selectedCategoryIds.contains(c.id);
          }
          new MaterialAlertDialogBuilder(a)
              .setTitle("选择自动待报销分类")
              .setMultiChoiceItems(
                  labels,
                  checked,
                  (d, which, isChecked) -> {
                    String id = expenseCategories.get(which).id;
                    if (isChecked) selectedCategoryIds.add(id);
                    else selectedCategoryIds.remove(id);
                  })
              .setNegativeButton("取消", null)
              .setPositiveButton(
                  "确定",
                  (d, w) -> {
                    persist(a, selectedAccountId[0], selectedMode[0], selectedCategoryIds);
                    refreshCategoryLabel.run();
                  })
              .show();
        });
    body.addView(catCard);
  }

  private static void persist(
      Context context, String accountId, String mode, Set<String> categoryIds) {
    JSONArray arr = new JSONArray();
    for (String id : categoryIds) arr.put(id);
    context
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_DEFAULT_ACCOUNT_ID, accountId)
        .putString(KEY_COUNT_IN_STATS_MODE, mode)
        .putString(KEY_AUTO_MARK_CATEGORY_IDS, arr.toString())
        .apply();
  }

  public static JSONObject exportJson(Context context) throws JSONException {
    JSONObject out = new JSONObject();
    out.put(KEY_DEFAULT_ACCOUNT_ID, getDefaultAccountId(context));
    out.put(KEY_COUNT_IN_STATS_MODE, getCountInStatsMode(context));
    JSONArray arr = new JSONArray();
    for (String id : getAutoMarkCategoryIds(context)) {
      arr.put(id);
    }
    out.put(KEY_AUTO_MARK_CATEGORY_IDS, arr);
    return out;
  }

  public static void importJson(Context context, JSONObject root) throws JSONException {
    if (root == null) return;
    JSONObject data = root.has(PREFS) ? root.optJSONObject(PREFS) : root;
    if (data == null) return;

    String defaultAccount = data.optString(KEY_DEFAULT_ACCOUNT_ID, "");
    String mode = data.optString(KEY_COUNT_IN_STATS_MODE, MODE_KEEP_EXPENSE);
    if (!MODE_KEEP_EXPENSE.equals(mode) && !MODE_OFFSET_EXPENSE.equals(mode)) {
      mode = MODE_KEEP_EXPENSE;
    }

    JSONArray arr = data.optJSONArray(KEY_AUTO_MARK_CATEGORY_IDS);
    JSONArray cleanArr = new JSONArray();
    if (arr != null) {
      for (int i = 0; i < arr.length(); i++) {
        String id = arr.optString(i, "").trim();
        if (!id.isEmpty()) cleanArr.put(id);
      }
    }

    context
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_DEFAULT_ACCOUNT_ID, defaultAccount)
        .putString(KEY_COUNT_IN_STATS_MODE, mode)
        .putString(KEY_AUTO_MARK_CATEGORY_IDS, cleanArr.toString())
        .apply();
  }
}
