package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Full-screen Activity for configuring quick-entry shortcuts stored in SharedPreferences. */
public final class QuickEntryActivity extends Activity {
  public static final String PREFS_NAME = "quick_entries";
  private static final String KEY_ITEMS = "items";
  private static final String[] DIRECTIONS = {"expenses", "income", "transfer"};
  private static final String[] DIRECTION_LABELS = {"支出", "收入", "转账"};

  /** Immutable model describing a single quick-entry shortcut. */
  public static final class QuickEntry {
    public final String id;
    public final String label;
    public final String direction;
    public final String categoryId;
    public final String accountId;
    public final String defaultAmount;
    public final boolean enabled;

    public QuickEntry(
        String id,
        String label,
        String direction,
        String categoryId,
        String accountId,
        String defaultAmount,
        boolean enabled) {
      this.id = id == null || id.trim().isEmpty() ? UUID.randomUUID().toString() : id.trim();
      this.label = label == null ? "" : label.trim();
      this.direction = normalizeDirection(direction);
      this.categoryId =
          "transfer".equals(this.direction)
              ? "transfer"
              : (categoryId == null || categoryId.trim().isEmpty() ? "other" : categoryId.trim());
      this.accountId = accountId == null ? "" : accountId.trim();
      this.defaultAmount = defaultAmount == null ? "" : defaultAmount.trim();
      this.enabled = enabled;
    }

    public JSONObject toJson() throws JSONException {
      JSONObject obj = new JSONObject();
      obj.put("id", id);
      obj.put("label", label);
      obj.put("direction", direction);
      obj.put("categoryId", categoryId);
      obj.put("accountId", accountId);
      obj.put("defaultAmount", defaultAmount);
      obj.put("enabled", enabled);
      return obj;
    }

    public static QuickEntry fromJson(JSONObject obj) {
      if (obj == null) return null;
      String label = obj.optString("label", "").trim();
      if (label.isEmpty()) return null;
      return new QuickEntry(
          obj.optString("id", ""),
          label,
          obj.optString("direction", "expenses"),
          obj.optString("categoryId", "other"),
          obj.optString("accountId", ""),
          obj.optString("defaultAmount", ""),
          obj.optBoolean("enabled", true));
    }
  }

  private static final class AccountOption {
    final String id;
    final String label;

    AccountOption(String id, String label) {
      this.id = id;
      this.label = label;
    }
  }

  private SettingsUi ui;
  private LinearLayout listContainer;

  public static void start(Context context) {
    if (context == null) return;
    Intent intent = new Intent(context, QuickEntryActivity.class);
    if (!(context instanceof Activity)) {
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    context.startActivity(intent);
  }

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public static List<QuickEntry> listEntries(Context context) {
    List<QuickEntry> out = new ArrayList<>();
    if (context == null) return out;
    String raw = prefs(context).getString(KEY_ITEMS, "[]");
    try {
      JSONArray arr = new JSONArray(raw);
      for (int i = 0; i < arr.length(); i++) {
        QuickEntry entry = QuickEntry.fromJson(arr.optJSONObject(i));
        if (entry != null) out.add(entry);
      }
    } catch (JSONException ignored) {
    }
    return out;
  }

  private static void saveEntries(Context context, List<QuickEntry> entries) {
    JSONArray arr = new JSONArray();
    for (QuickEntry entry : entries) {
      try {
        arr.put(entry.toJson());
      } catch (JSONException ignored) {
      }
    }
    prefs(context).edit().putString(KEY_ITEMS, arr.toString()).apply();
  }

  public static JSONObject exportJson(Context context) {
    JSONObject out = new JSONObject();
    try {
      JSONArray arr = new JSONArray();
      for (QuickEntry entry : listEntries(context)) {
        arr.put(entry.toJson());
      }
      out.put(KEY_ITEMS, arr);
    } catch (JSONException ignored) {
    }
    return out;
  }

  public static void importJson(Context context, JSONObject json) {
    if (context == null || json == null) return;
    JSONArray arr = json.optJSONArray(KEY_ITEMS);
    if (arr == null) return;
    List<QuickEntry> imported = new ArrayList<>();
    for (int i = 0; i < arr.length(); i++) {
      QuickEntry entry = QuickEntry.fromJson(arr.optJSONObject(i));
      if (entry != null) imported.add(entry);
    }
    saveEntries(context, imported);
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);

    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();
    setContentView(root);

    LinearLayout bar = ui.toolbar("快捷记账配置", this::finish);
    TextView addBtn = ui.label("+ 新增", 15, ui.accent, true);
    addBtn.setGravity(Gravity.CENTER);
    ui.pad(addBtn, 12, 0, 16, 0);
    addBtn.setOnClickListener(v -> showEditDialog(-1));
    bar.addView(addBtn, new LinearLayout.LayoutParams(-2, ui.dp(56)));
    root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    listContainer = ui.col();
    ui.pad(listContainer, 12, 8, 12, 24);
    scroll.addView(listContainer);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

    render();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (ui != null) render();
  }

  private void render() {
    listContainer.removeAllViews();

    List<QuickEntry> entries = listEntries(this);
    Map<String, CategoryStore.Category> categoryMap = loadCategoryMap();
    Map<String, String> categoryNames = new LinkedHashMap<>();
    for (CategoryStore.Category c : categoryMap.values()) {
      categoryNames.put(c.id, c.name);
    }
    Map<String, String> accountNames = loadAccountNameMap();

    TextView desc =
        ui.label("配置常用快捷记账入口，可在首页快捷入口中一键预填收支方向、分类、账户和金额。", 12, ui.muted, false);
    ui.pad(desc, 4, 4, 4, 12);
    listContainer.addView(desc);

    if (entries.isEmpty()) {
      LinearLayout emptyCard = ui.col();
      emptyCard.setBackground(ui.segmentedShape(ui.surface, 3));
      ui.pad(emptyCard, 20, 28, 20, 28);
      emptyCard.setGravity(Gravity.CENTER_HORIZONTAL);

      TextView emptyTitle = ui.label("暂无快捷记账入口", 16, ui.text, true);
      emptyTitle.setGravity(Gravity.CENTER);
      emptyCard.addView(emptyTitle);

      TextView emptySub = ui.label("点击右上角“+ 新增”创建常用快捷记账", 13, ui.muted, false);
      emptySub.setGravity(Gravity.CENTER);
      ui.pad(emptySub, 0, 6, 0, 16);
      emptyCard.addView(emptySub);

      MaterialButton createBtn = new MaterialButton(this);
      createBtn.setText("新增快捷入口");
      createBtn.setTextSize(14);
      createBtn.setAllCaps(false);
      createBtn.setTextColor(BudgetUiKit.onPrimaryColor(ui));
      createBtn.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
      createBtn.setRippleColor(ColorStateList.valueOf(ui.accentSoft));
      createBtn.setCornerRadius(ui.dp(20));
      createBtn.setElevation(0f);
      createBtn.setOnClickListener(v -> showEditDialog(-1));
      emptyCard.addView(createBtn, new LinearLayout.LayoutParams(-2, ui.dp(42)));

      listContainer.addView(emptyCard, new LinearLayout.LayoutParams(-1, -2));
      return;
    }

    int count = entries.size();
    for (int i = 0; i < count; i++) {
      final int index = i;
      QuickEntry entry = entries.get(i);
      int mode = count == 1 ? 3 : (i == 0 ? 0 : (i == count - 1 ? 2 : 1));

      LinearLayout row = ui.row();
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setBackground(ui.segmentedShape(ui.surface, mode));
      ui.pad(row, 14, 12, 8, 12);

      int iconRes = "transfer".equals(entry.direction)
          ? R.drawable.category_ref_ic_type_transfer
          : CategoryStore.iconResource(
              categoryMap, entry.categoryId, "income".equals(entry.direction));
      View iconCircle = BudgetUiKit.makeCircleIcon(
          this, iconRes, BudgetUiKit.resolveIconColor(i), ui);
      if (!entry.enabled) iconCircle.setAlpha(0.45f);
      LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(ui.dp(28), ui.dp(28));
      iconLp.rightMargin = ui.dp(12);
      row.addView(iconCircle, iconLp);

      LinearLayout info = ui.col();
      String titleText = entry.enabled ? entry.label : entry.label + "（已停用）";
      TextView title = ui.label(titleText, 15, entry.enabled ? ui.text : ui.muted, true);
      info.addView(title);

      String subText = buildSubtitle(entry, categoryNames, accountNames);
      TextView sub = ui.label(subText, 12, ui.muted, false);
      ui.pad(sub, 0, 3, 0, 0);
      info.addView(sub);

      row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

      TextView up = ui.label("↑", 16, i > 0 ? ui.accent : ui.muted, true);
      up.setGravity(Gravity.CENTER);
      up.setEnabled(i > 0);
      up.setOnClickListener(
          v -> {
            Collections.swap(entries, index, index - 1);
            saveEntries(this, entries);
            render();
          });
      row.addView(up, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));

      TextView down = ui.label("↓", 16, i < count - 1 ? ui.accent : ui.muted, true);
      down.setGravity(Gravity.CENTER);
      down.setEnabled(i < count - 1);
      down.setOnClickListener(
          v -> {
            Collections.swap(entries, index, index + 1);
            saveEntries(this, entries);
            render();
          });
      row.addView(down, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));

      row.setOnClickListener(v -> showEditDialog(index));
      listContainer.addView(row, new LinearLayout.LayoutParams(-1, -2));
      if (i < count - 1) {
        ui.gap(listContainer, 2);
      }
    }
  }

  private void showEditDialog(int editIndex) {
    List<QuickEntry> entries = listEntries(this);
    QuickEntry existing =
        (editIndex >= 0 && editIndex < entries.size()) ? entries.get(editIndex) : null;

    List<CategoryStore.Category> allCategories = loadAllCategories();
    List<AccountOption> accounts = loadAccountOptions();

    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 8);

    TextView nameLabel = ui.label("入口名称", 13, ui.muted, true);
    form.addView(nameLabel);
    EditText labelInput = new EditText(this);
    labelInput.setSingleLine(true);
    labelInput.setHint("例如：早餐、打车、咖啡");
    BudgetUiKit.styleEditText(labelInput, ui);
    if (existing != null) labelInput.setText(existing.label);
    form.addView(labelInput);

    ui.gap(form, 10);
    TextView dirLabel = ui.label("收支类型", 13, ui.muted, true);
    form.addView(dirLabel);
    Spinner dirSpinner = new Spinner(this);
    dirSpinner.setAdapter(
        new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, DIRECTION_LABELS));
    dirSpinner.setSelection(existing != null ? indexOfDirection(existing.direction) : 0);
    form.addView(dirSpinner);

    ui.gap(form, 10);
    TextView catLabel = ui.label("默认分类", 13, ui.muted, true);
    form.addView(catLabel);
    Spinner catSpinner = new Spinner(this);
    form.addView(catSpinner);

    final List<CategoryStore.Category> visibleCats = new ArrayList<>();
    final String[] selectedCategoryId = {existing != null ? existing.categoryId : "other"};
    Runnable refreshCategories =
        () -> {
          visibleCats.clear();
          String dir = DIRECTIONS[Math.max(0, Math.min(2, dirSpinner.getSelectedItemPosition()))];
          if ("transfer".equals(dir)) {
            visibleCats.add(new CategoryStore.Category("transfer", "账户互转", "all", "transfer", false, 900));
            catSpinner.setEnabled(false);
          } else {
            catSpinner.setEnabled(true);
            for (CategoryStore.Category c : allCategories) {
              if (c.matchesDirection(dir)) {
                visibleCats.add(c);
              }
            }
          }
          List<String> catNames = new ArrayList<>();
          int sel = 0;
          for (int i = 0; i < visibleCats.size(); i++) {
            CategoryStore.Category c = visibleCats.get(i);
            catNames.add(c.name);
            if (c.id.equals(selectedCategoryId[0])) {
              sel = i;
            }
          }
          catSpinner.setAdapter(
              new ArrayAdapter<>(
                  this, android.R.layout.simple_spinner_dropdown_item, catNames));
          catSpinner.setSelection(sel);
        };
    refreshCategories.run();

    dirSpinner.setOnItemSelectedListener(
        new AdapterView.OnItemSelectedListener() {
          @Override
          public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
            if (!visibleCats.isEmpty() && catSpinner.getSelectedItemPosition() >= 0) {
              int idx = Math.min(visibleCats.size() - 1, catSpinner.getSelectedItemPosition());
              selectedCategoryId[0] = visibleCats.get(idx).id;
            }
            refreshCategories.run();
          }

          @Override
          public void onNothingSelected(AdapterView<?> parent) {}
        });

    ui.gap(form, 10);
    TextView accLabel = ui.label("默认账户", 13, ui.muted, true);
    form.addView(accLabel);
    Spinner accSpinner = new Spinner(this);
    List<String> accLabels = new ArrayList<>();
    int selectedAccIdx = 0;
    for (int i = 0; i < accounts.size(); i++) {
      accLabels.add(accounts.get(i).label);
      if (existing != null && accounts.get(i).id.equals(existing.accountId)) {
        selectedAccIdx = i;
      }
    }
    accSpinner.setAdapter(
        new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, accLabels));
    accSpinner.setSelection(selectedAccIdx);
    form.addView(accSpinner);

    ui.gap(form, 10);
    TextView amtLabel = ui.label("默认金额（选填）", 13, ui.muted, true);
    form.addView(amtLabel);
    EditText amountInput = new EditText(this);
    amountInput.setSingleLine(true);
    amountInput.setHint("留空则每次手动输入");
    amountInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    BudgetUiKit.styleEditText(amountInput, ui);
    if (existing != null) amountInput.setText(existing.defaultAmount);
    form.addView(amountInput);

    ui.gap(form, 10);
    CheckBox enabledBox = new CheckBox(this);
    enabledBox.setText("启用此快捷入口");
    enabledBox.setTextColor(ui.text);
    enabledBox.setButtonTintList(BudgetUiKit.checkTintList(ui));
    enabledBox.setChecked(existing == null || existing.enabled);
    form.addView(enabledBox);

    ScrollView scroll = new ScrollView(this);
    scroll.addView(form);

    MaterialAlertDialogBuilder builder =
        new MaterialAlertDialogBuilder(this)
            .setTitle(existing == null ? "新增快捷入口" : "编辑快捷入口")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null);
    if (existing != null) {
      builder.setNeutralButton("删除", null);
    }

    androidx.appcompat.app.AlertDialog dialog = builder.create();
    dialog.setOnShowListener(
        d -> {
          if (existing != null) {
            dialog
                .getButton(-3)
                .setOnClickListener(
                    v ->
                        new MaterialAlertDialogBuilder(this)
                            .setMessage("删除快捷入口“" + existing.label + "”？")
                            .setNegativeButton("取消", null)
                            .setPositiveButton(
                                "删除",
                                (confirm, w) -> {
                                  entries.remove(editIndex);
                                  saveEntries(this, entries);
                                  dialog.dismiss();
                                  render();
                                })
                            .show());
          }
          dialog
              .getButton(-1)
              .setOnClickListener(
                  v -> {
                    String label = labelInput.getText().toString().trim();
                    if (label.isEmpty() || label.length() > 40) {
                      labelInput.setError("请输入 1–40 字的名称");
                      return;
                    }
                    String amtText = amountInput.getText().toString().trim();
                    String normalizedAmt = "";
                    if (!amtText.isEmpty()) {
                      try {
                        BigDecimal parsed = MoneyValues.parse(amtText, false);
                        if (parsed.signum() <= 0) {
                          amountInput.setError("默认金额须大于 0");
                          return;
                        }
                        normalizedAmt = parsed.stripTrailingZeros().toPlainString();
                      } catch (IllegalArgumentException e) {
                        amountInput.setError(e.getMessage());
                        return;
                      }
                    }

                    String dir =
                        DIRECTIONS[Math.max(0, Math.min(2, dirSpinner.getSelectedItemPosition()))];
                    String catId = "other";
                    if (!visibleCats.isEmpty() && catSpinner.getSelectedItemPosition() >= 0) {
                      int cIdx =
                          Math.min(visibleCats.size() - 1, catSpinner.getSelectedItemPosition());
                      catId = visibleCats.get(cIdx).id;
                    }
                    String accId = "";
                    if (!accounts.isEmpty() && accSpinner.getSelectedItemPosition() >= 0) {
                      int aIdx =
                          Math.min(accounts.size() - 1, accSpinner.getSelectedItemPosition());
                      accId = accounts.get(aIdx).id;
                    }

                    QuickEntry updated =
                        new QuickEntry(
                            existing != null ? existing.id : UUID.randomUUID().toString(),
                            label,
                            dir,
                            catId,
                            accId,
                            normalizedAmt,
                            enabledBox.isChecked());
                    if (existing == null) {
                      entries.add(updated);
                    } else {
                      entries.set(editIndex, updated);
                    }
                    saveEntries(this, entries);
                    dialog.dismiss();
                    render();
                    Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
                  });
        });
    dialog.show();
  }

  private List<CategoryStore.Category> loadAllCategories() {
    try (Ledger ledger = new Ledger(this)) {
      return CategoryStore.list(ledger.getReadableDatabase(), "all");
    }
  }

  private Map<String, CategoryStore.Category> loadCategoryMap() {
    try (Ledger ledger = new Ledger(this)) {
      return CategoryStore.byId(ledger.getReadableDatabase());
    }
  }

  private List<AccountOption> loadAccountOptions() {
    List<AccountOption> list = new ArrayList<>();
    list.add(new AccountOption("", "不关联账户"));
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      try (Cursor c =
          db.rawQuery(
              "SELECT id, name, account_group FROM asset_accounts ORDER BY sort_order, rowid",
              null)) {
        while (c.moveToNext()) {
          String id = c.getString(0);
          String name = c.getString(1);
          String group = c.getString(2);
          String label = (group == null || group.isEmpty()) ? name : (name + " · " + group);
          list.add(new AccountOption(id, label));
        }
      }
    } catch (Exception ignored) {
    }
    return list;
  }

  private Map<String, String> loadAccountNameMap() {
    Map<String, String> map = new LinkedHashMap<>();
    for (AccountOption opt : loadAccountOptions()) {
      if (!opt.id.isEmpty()) {
        map.put(opt.id, opt.label);
      }
    }
    return map;
  }

  private static String buildSubtitle(
      QuickEntry entry, Map<String, String> categoryNames, Map<String, String> accountNames) {
    StringBuilder sb = new StringBuilder();
    sb.append(DIRECTION_LABELS[indexOfDirection(entry.direction)]);
    if (!"transfer".equals(entry.direction)) {
      String catName = categoryNames.get(entry.categoryId);
      sb.append(" · ").append(catName != null ? catName : entry.categoryId);
    }
    if (!entry.accountId.isEmpty()) {
      String accName = accountNames.get(entry.accountId);
      sb.append(" · ").append(accName != null ? accName : "账户不存在");
    }
    if (!entry.defaultAmount.isEmpty()) {
      sb.append(" · ¥").append(entry.defaultAmount);
    }
    return sb.toString();
  }

  private static String normalizeDirection(String dir) {
    if ("income".equals(dir)) return "income";
    if ("transfer".equals(dir)) return "transfer";
    return "expenses";
  }

  private static int indexOfDirection(String dir) {
    if ("income".equals(dir)) return 1;
    if ("transfer".equals(dir)) return 2;
    return 0;
  }
}
