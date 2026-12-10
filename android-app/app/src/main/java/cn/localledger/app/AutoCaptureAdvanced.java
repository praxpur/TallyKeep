package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Phase 5D-1: Auto Capture Advanced settings screen.
 * Provides three tabs:
 * 1. 监听应用 (Custom monitored package rules in SharedPreferences "auto_custom_pkgs")
 * 2. 默认分类 (Source -> default expense/income category in SharedPreferences "auto_default_types")
 * 3. 识别草稿箱 (Unconfirmed/raw recognition drafts in SQLite table "auto_drafts")
 */
public final class AutoCaptureAdvanced extends Activity {
  private static final String PREF_CUSTOM_PKGS = "auto_custom_pkgs";
  private static final String KEY_PKG_RULES = "rules_json";
  private static final String PREF_DEFAULT_TYPES = "auto_default_types";
  private static final String TABLE_DRAFTS = "auto_drafts";

  public static final class PackageRule {
    public final String packageName;
    public final String label;
    public final boolean enabled;
    public final boolean builtin;

    public PackageRule(String packageName, String label, boolean enabled, boolean builtin) {
      this.packageName = packageName;
      this.label = label;
      this.enabled = enabled;
      this.builtin = builtin;
    }
  }

  public static final class Draft {
    public final String id;
    public final String rawText;
    public final String packageName;
    public final String amount;
    public final String direction;
    public final String merchant;
    public final String suggestedCategory;
    public final long createdAt;

    public Draft(String id, String rawText, String packageName, String amount,
                 String direction, String merchant, String suggestedCategory, long createdAt) {
      this.id = id;
      this.rawText = rawText;
      this.packageName = packageName;
      this.amount = amount;
      this.direction = direction;
      this.merchant = merchant;
      this.suggestedCategory = suggestedCategory;
      this.createdAt = createdAt;
    }
  }

  private static final PackageRule[] BUILTIN_PACKAGES = new PackageRule[]{
      new PackageRule("com.tencent.mm", "微信", true, true),
      new PackageRule("com.eg.android.AlipayGphone", "支付宝", true, true),
      new PackageRule("com.unionpay", "云闪付", false, true),
      new PackageRule("com.sankuai.meituan", "美团", true, true),
      new PackageRule("com.sankuai.meituan.takeoutnew", "美团外卖", true, true),
      new PackageRule("com.jingdong.app.mall", "京东", true, true),
      new PackageRule("com.xunmeng.pinduoduo", "拼多多", true, true),
      new PackageRule("com.taobao.taobao", "淘宝", true, true),
      new PackageRule("cn.qimate.bike", "7MA出行", true, true)
  };

  private SettingsUi ui;
  private LinearLayout tabBar;
  private LinearLayout pageBody;
  private int activeTab = 0;

  public static void start(Context context) {
    Intent intent = new Intent(context, AutoCaptureAdvanced.class);
    if (!(context instanceof Activity)) {
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    context.startActivity(intent);
  }

  public static void ensure(SQLiteDatabase db) {
    db.execSQL("CREATE TABLE IF NOT EXISTS " + TABLE_DRAFTS + "("
        + "id TEXT PRIMARY KEY,"
        + "raw_text TEXT NOT NULL DEFAULT '',"
        + "package_name TEXT NOT NULL DEFAULT '',"
        + "amount TEXT NOT NULL DEFAULT '0',"
        + "direction TEXT NOT NULL DEFAULT 'expenses',"
        + "merchant TEXT NOT NULL DEFAULT '',"
        + "suggested_category TEXT NOT NULL DEFAULT 'other',"
        + "created_at INTEGER NOT NULL DEFAULT 0"
        + ")");
    db.execSQL("CREATE INDEX IF NOT EXISTS auto_drafts_created_idx ON " + TABLE_DRAFTS + "(created_at DESC)");
  }

  public static List<PackageRule> getCustomPackages(Context context) {
    SharedPreferences prefs = context.getSharedPreferences(PREF_CUSTOM_PKGS, Context.MODE_PRIVATE);
    String raw = prefs.getString(KEY_PKG_RULES, "");
    ArrayList<PackageRule> list = new ArrayList<>();
    LinkedHashSet<String> seen = new LinkedHashSet<>();
    if (!raw.isEmpty()) {
      try {
        JSONArray arr = new JSONArray(raw);
        for (int i = 0; i < arr.length(); i++) {
          JSONObject o = arr.getJSONObject(i);
          String pkg = o.optString("packageName", "").trim();
          if (pkg.isEmpty() || !seen.add(pkg)) continue;
          String label = o.optString("label", pkg).trim();
          boolean enabled = o.optBoolean("enabled", true);
          boolean builtin = o.optBoolean("builtin", false);
          list.add(new PackageRule(pkg, label.isEmpty() ? pkg : label, enabled, builtin));
        }
      } catch (JSONException ignored) {
      }
    }
    for (PackageRule def : BUILTIN_PACKAGES) {
      if (seen.add(def.packageName)) {
        list.add(def);
      }
    }
    return list;
  }

  private static void saveCustomPackages(Context context, List<PackageRule> rules) {
    JSONArray arr = new JSONArray();
    for (PackageRule r : rules) {
      try {
        JSONObject o = new JSONObject();
        o.put("packageName", r.packageName);
        o.put("label", r.label);
        o.put("enabled", r.enabled);
        o.put("builtin", r.builtin);
        arr.put(o);
      } catch (JSONException ignored) {
      }
    }
    context.getSharedPreferences(PREF_CUSTOM_PKGS, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_PKG_RULES, arr.toString())
        .apply();
  }

  public static String getDefaultCategory(Context context, String source, String direction) {
    if (context == null || source == null || source.trim().isEmpty()) return "";
    String normDir = normalizeDirection(direction);
    SharedPreferences prefs = context.getSharedPreferences(PREF_DEFAULT_TYPES, Context.MODE_PRIVATE);
    return prefs.getString(defaultTypeKey(source.trim(), normDir), "");
  }

  public static void setDefaultCategory(Context context, String source, String direction, String categoryId) {
    if (context == null || source == null || source.trim().isEmpty()) return;
    String key = defaultTypeKey(source.trim(), normalizeDirection(direction));
    SharedPreferences.Editor edit = context.getSharedPreferences(PREF_DEFAULT_TYPES, Context.MODE_PRIVATE).edit();
    if (categoryId == null || categoryId.trim().isEmpty()) {
      edit.remove(key);
    } else {
      edit.putString(key, categoryId.trim());
    }
    edit.apply();
  }

  public static String saveDraft(SQLiteDatabase db, String rawText, String packageName,
                                 String amount, String direction, String merchant,
                                 String suggestedCategory) {
    return saveDraft(db, rawText, packageName, amount, direction, merchant, suggestedCategory, System.currentTimeMillis());
  }

  public static String saveDraft(SQLiteDatabase db, String rawText, String packageName,
                                 String amount, String direction, String merchant,
                                 String suggestedCategory, long createdAt) {
    ensure(db);
    String id = UUID.randomUUID().toString();
    ContentValues v = new ContentValues();
    v.put("id", id);
    v.put("raw_text", rawText == null ? "" : rawText);
    v.put("package_name", packageName == null ? "" : packageName.trim());
    v.put("amount", sanitizeAmount(amount));
    v.put("direction", normalizeDirection(direction));
    v.put("merchant", merchant == null ? "" : merchant.trim());
    v.put("suggested_category", (suggestedCategory == null || suggestedCategory.trim().isEmpty())
        ? "other" : suggestedCategory.trim());
    v.put("created_at", createdAt > 0 ? createdAt : System.currentTimeMillis());
    db.insertOrThrow(TABLE_DRAFTS, null, v);
    return id;
  }

  public static JSONObject exportJson(Context context, SQLiteDatabase db) throws JSONException {
    JSONObject out = new JSONObject();

    JSONArray pkgArray = new JSONArray();
    for (PackageRule r : getCustomPackages(context)) {
      JSONObject o = new JSONObject();
      o.put("packageName", r.packageName);
      o.put("label", r.label);
      o.put("enabled", r.enabled);
      o.put("builtin", r.builtin);
      pkgArray.put(o);
    }
    out.put("auto_custom_pkgs", pkgArray);

    JSONObject defaultTypes = new JSONObject();
    Map<String, ?> allDefaults = context.getSharedPreferences(PREF_DEFAULT_TYPES, Context.MODE_PRIVATE).getAll();
    for (Map.Entry<String, ?> entry : allDefaults.entrySet()) {
      if (entry.getValue() instanceof String) {
        defaultTypes.put(entry.getKey(), entry.getValue());
      }
    }
    out.put("auto_default_types", defaultTypes);

    JSONArray drafts = new JSONArray();
    if (db != null) {
      ensure(db);
      try (Cursor c = db.rawQuery(
          "SELECT id,raw_text,package_name,amount,direction,merchant,suggested_category,created_at FROM "
              + TABLE_DRAFTS + " ORDER BY created_at DESC", null)) {
        while (c.moveToNext()) {
          JSONObject d = new JSONObject();
          d.put("id", c.getString(0));
          d.put("raw_text", c.getString(1));
          d.put("package_name", c.getString(2));
          d.put("amount", c.getString(3));
          d.put("direction", c.getString(4));
          d.put("merchant", c.getString(5));
          d.put("suggested_category", c.getString(6));
          d.put("created_at", c.getLong(7));
          drafts.put(d);
        }
      }
    }
    out.put("auto_drafts", drafts);
    return out;
  }

  public static int importJson(Context context, SQLiteDatabase db, JSONObject data) throws JSONException {
    if (data == null) return 0;
    int count = 0;

    JSONArray pkgArray = data.optJSONArray("auto_custom_pkgs");
    if (pkgArray != null) {
      LinkedHashMap<String, PackageRule> merged = new LinkedHashMap<>();
      for (PackageRule existing : getCustomPackages(context)) {
        merged.put(existing.packageName, existing);
      }
      for (int i = 0; i < pkgArray.length(); i++) {
        JSONObject o = pkgArray.getJSONObject(i);
        String pkg = o.optString("packageName", "").trim();
        if (pkg.isEmpty()) continue;
        String label = o.optString("label", pkg).trim();
        boolean enabled = o.optBoolean("enabled", true);
        boolean builtin = o.optBoolean("builtin", false);
        merged.put(pkg, new PackageRule(pkg, label.isEmpty() ? pkg : label, enabled, builtin));
        count++;
      }
      saveCustomPackages(context, new ArrayList<>(merged.values()));
    }

    JSONObject defaultTypes = data.optJSONObject("auto_default_types");
    if (defaultTypes != null) {
      SharedPreferences.Editor edit = context.getSharedPreferences(PREF_DEFAULT_TYPES, Context.MODE_PRIVATE).edit();
      java.util.Iterator<String> keys = defaultTypes.keys();
      while (keys.hasNext()) {
        String k = keys.next();
        String v = defaultTypes.optString(k, "").trim();
        if (!k.isEmpty() && !v.isEmpty()) {
          edit.putString(k, v);
          count++;
        }
      }
      edit.apply();
    }

    JSONArray drafts = data.optJSONArray("auto_drafts");
    if (drafts != null && db != null) {
      ensure(db);
      for (int i = 0; i < drafts.length(); i++) {
        JSONObject d = drafts.getJSONObject(i);
        String id = d.optString("id", "").trim();
        if (id.isEmpty()) id = UUID.randomUUID().toString();
        ContentValues v = new ContentValues();
        v.put("id", id);
        v.put("raw_text", d.optString("raw_text", ""));
        v.put("package_name", d.optString("package_name", ""));
        v.put("amount", sanitizeAmount(d.optString("amount", "0")));
        v.put("direction", normalizeDirection(d.optString("direction", "expenses")));
        v.put("merchant", d.optString("merchant", ""));
        v.put("suggested_category", d.optString("suggested_category", "other"));
        v.put("created_at", d.optLong("created_at", System.currentTimeMillis()));
        if (db.insertWithOnConflict(TABLE_DRAFTS, null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1) {
          count++;
        }
      }
    }
    return count;
  }

  private static String defaultTypeKey(String source, String direction) {
    return source + ":" + direction;
  }

  private static String normalizeDirection(String direction) {
    return "income".equals(direction) ? "income" : "expenses";
  }

  private static String sanitizeAmount(String amount) {
    if (amount == null || amount.trim().isEmpty()) return "0";
    try {
      return MoneyValues.parse(amount.trim(), false).toPlainString();
    } catch (IllegalArgumentException ignored) {
      return "0";
    }
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);
    ui = SettingsUi.create(this);

    LinearLayout root = ui.applyWindow();
    root.addView(ui.toolbar("自动记账高级设置", this::finish));

    tabBar = ui.row();
    GradientDrawable tabHolderBg = new GradientDrawable();
    tabHolderBg.setColor(ui.surface);
    tabHolderBg.setCornerRadius(ui.dp(24));
    tabBar.setBackground(tabHolderBg);
    ui.pad(tabBar, 4, 4, 4, 4);
    LinearLayout.LayoutParams tbp = new LinearLayout.LayoutParams(-1, -2);
    tbp.setMargins(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(8));
    root.addView(tabBar, tbp);

    ScrollView scroll = new ScrollView(this);
    scroll.setVerticalScrollBarEnabled(false);
    pageBody = ui.col();
    ui.pad(pageBody, 16, 4, 16, 24);
    scroll.addView(pageBody);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    setContentView(root);

    renderTabs();
    renderPage();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (!AppearanceSettings.refreshIfChanged(this)) {
      renderPage();
    }
  }

  private int primaryContainer() {
    return ui.dark ? 0xFF184974 : 0xFFD1E4FF;
  }

  private int onPrimaryContainer() {
    return ui.dark ? 0xFFD1E4FF : 0xFF184974;
  }

  private int surfaceHigh() {
    return ui.dark ? 0xFF272A2F : 0xFFE6E8EE;
  }

  private int errorContainer() {
    return ui.dark ? 0xFF93000A : 0xFFFFDAD6;
  }

  private Drawable segmentedRipple(int fillColor, int mode) {
    GradientDrawable content = ui.segmentedShape(fillColor, mode);
    GradientDrawable mask = ui.segmentedShape(Color.WHITE, mode);
    return new RippleDrawable(
        ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)), content, mask);
  }

  private View settingRow(String title, String detail, int mode, Runnable click) {
    LinearLayout r = ui.row();
    r.setMinimumHeight(ui.dp(56));
    ui.pad(r, 16, 10, 14, 10);
    r.setBackground(segmentedRipple(ui.surface, mode));
    LinearLayout c = ui.col();
    c.addView(ui.label(title, 15, ui.text, false));
    if (detail != null && !detail.isEmpty()) {
      TextView sub = ui.label(detail, 12, ui.muted, false);
      ui.pad(sub, 0, 2, 0, 0);
      c.addView(sub);
    }
    r.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
    ImageView chevron = new ImageView(this);
    chevron.setImageResource(R.drawable.refund_ic_arrow_right_small);
    chevron.setImageTintList(ColorStateList.valueOf(ui.muted));
    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18));
    clp.leftMargin = ui.dp(8);
    r.addView(chevron, clp);
    if (click != null) r.setOnClickListener(v -> click.run());
    return r;
  }

  private EditText addDialogInput(LinearLayout form, String hint, int inputType, boolean multiLine) {
    LinearLayout box = ui.col();
    box.setMinimumHeight(ui.dp(48));
    box.setGravity(Gravity.CENTER_VERTICAL);
    box.setBackground(ui.shape(surfaceHigh(), 12));
    ui.pad(box, 14, 6, 14, 6);
    EditText input = new EditText(this);
    input.setBackground(null);
    input.setHint(hint);
    input.setTextSize(15);
    input.setTextColor(ui.text);
    input.setHintTextColor(ui.muted);
    input.setInputType(inputType);
    if (multiLine) {
      input.setMinLines(2);
    } else {
      input.setSingleLine(true);
    }
    box.addView(input);
    form.addView(box);
    return input;
  }

  private void showDialog(
      MaterialAlertDialogBuilder builder, boolean positiveDestructive, boolean neutralDestructive) {
    AlertDialog dialog = builder.create();
    dialog.setOnShowListener(d -> {
      Button pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
      if (pos != null) {
        pos.setTextColor(positiveDestructive ? BudgetUiKit.errorColor(ui) : ui.accent);
      }
      Button neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE);
      if (neg != null) neg.setTextColor(ui.muted);
      Button neu = dialog.getButton(DialogInterface.BUTTON_NEUTRAL);
      if (neu != null) {
        neu.setTextColor(neutralDestructive ? BudgetUiKit.errorColor(ui) : ui.accent);
      }
    });
    dialog.show();
  }

  private void renderTabs() {
    tabBar.removeAllViews();
    String[] titles = {"监听应用", "默认分类", "识别草稿箱"};
    for (int i = 0; i < titles.length; i++) {
      final int idx = i;
      boolean selected = (idx == activeTab);
      TextView tab = ui.label(titles[i], 14, selected ? onPrimaryContainer() : ui.muted, selected);
      tab.setGravity(Gravity.CENTER);
      ui.pad(tab, 8, 10, 8, 10);
      tab.setBackground(selected ? ui.shape(primaryContainer(), 20) : null);
      tab.setOnClickListener(v -> {
        if (activeTab != idx) {
          activeTab = idx;
          renderTabs();
          renderPage();
        }
      });
      tabBar.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
    }
  }

  private void renderPage() {
    pageBody.removeAllViews();
    if (activeTab == 0) {
      renderCustomPackagesTab();
    } else if (activeTab == 1) {
      renderDefaultCategoriesTab();
    } else {
      renderDraftsTab();
    }
  }

  private void renderCustomPackagesTab() {
    LinearLayout tip = ui.col();
    ui.pad(tip, 16, 12, 16, 12);
    tip.setBackground(ui.shape(primaryContainer(), 16));
    tip.addView(ui.label("自定义监听应用包名", 14, onPrimaryContainer(), true));
    TextView sub = ui.label("开启后将允许自动识别对应应用的支付与订单页面；可添加额外应用包名。", 12, onPrimaryContainer(), false);
    ui.pad(sub, 0, 4, 0, 0);
    tip.addView(sub);
    pageBody.addView(tip);
    ui.gap(pageBody, 12);

    MaterialButton addBtn = new MaterialButton(this);
    addBtn.setText("添加自定义包名");
    addBtn.setTextSize(14);
    addBtn.setTextColor(BudgetUiKit.onPrimaryColor(ui));
    addBtn.setBackgroundTintList(ColorStateList.valueOf(ui.accent));
    addBtn.setCornerRadius(ui.dp(24));
    addBtn.setMinimumHeight(ui.dp(48));
    addBtn.setInsetTop(0);
    addBtn.setInsetBottom(0);
    addBtn.setIconResource(R.drawable.reference_ic_action_add);
    addBtn.setIconTint(ColorStateList.valueOf(BudgetUiKit.onPrimaryColor(ui)));
    addBtn.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
    addBtn.setRippleColor(ColorStateList.valueOf(BudgetUiKit.softTint(ui.accent, ui.dark)));
    addBtn.setOnClickListener(v -> showAddPackageDialog());
    pageBody.addView(addBtn, new LinearLayout.LayoutParams(-1, -2));

    pageBody.addView(ui.sectionTitle("已配置应用"));
    List<PackageRule> rules = getCustomPackages(this);
    for (int i = 0; i < rules.size(); i++) {
      PackageRule rule = rules.get(i);
      int mode = segmentedMode(i, rules.size());
      LinearLayout row = ui.row();
      row.setMinimumHeight(ui.dp(56));
      ui.pad(row, 16, 10, 14, 10);
      row.setBackground(segmentedRipple(ui.surface, mode));

      LinearLayout info = ui.col();
      info.addView(ui.label(rule.label + (rule.builtin ? "" : "（自定义）"), 15, ui.text, false));
      TextView pkgView = ui.label(rule.packageName, 12, ui.muted, false);
      ui.pad(pkgView, 0, 2, 0, 0);
      info.addView(pkgView);
      row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

      MaterialSwitch sw = new MaterialSwitch(this);
      BudgetUiKit.styleSwitch(sw, ui);
      sw.setChecked(rule.enabled);
      sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
        List<PackageRule> updated = new ArrayList<>();
        for (PackageRule r : getCustomPackages(this)) {
          if (r.packageName.equals(rule.packageName)) {
            updated.add(new PackageRule(r.packageName, r.label, isChecked, r.builtin));
          } else {
            updated.add(r);
          }
        }
        saveCustomPackages(this, updated);
      });
      row.addView(sw);

      if (!rule.builtin) {
        row.setOnClickListener(v -> showCustomPackageOptions(rule));
      } else {
        row.setOnClickListener(v -> sw.toggle());
      }
      pageBody.addView(row);
      if (i < rules.size() - 1) ui.gap(pageBody, 2);
    }
  }

  private void showAddPackageDialog() {
    LinearLayout form = ui.col();
    ui.pad(form, 20, 10, 20, 8);

    EditText pkgInput = addDialogInput(form, "应用包名（如 com.example.pay）", InputType.TYPE_CLASS_TEXT, false);
    ui.gap(form, 10);
    EditText labelInput = addDialogInput(form, "显示名称（可选，如 某某支付）", InputType.TYPE_CLASS_TEXT, false);

    showDialog(new MaterialAlertDialogBuilder(this)
        .setTitle("添加监听包名")
        .setView(form)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> {
          String pkg = pkgInput.getText().toString().trim();
          String label = labelInput.getText().toString().trim();
          if (pkg.isEmpty() || pkg.contains(" ") || !pkg.contains(".")) {
            Toast.makeText(this, "请输入有效的 Android 应用包名", Toast.LENGTH_SHORT).show();
            return;
          }
          List<PackageRule> current = getCustomPackages(this);
          for (PackageRule r : current) {
            if (r.packageName.equals(pkg)) {
              Toast.makeText(this, "该包名已存在", Toast.LENGTH_SHORT).show();
              return;
            }
          }
          current.add(new PackageRule(pkg, label.isEmpty() ? pkg : label, true, false));
          saveCustomPackages(this, current);
          renderPage();
        }), false, false);
  }

  private void showCustomPackageOptions(PackageRule rule) {
    showDialog(new MaterialAlertDialogBuilder(this)
        .setTitle(rule.label)
        .setMessage("包名：" + rule.packageName)
        .setNegativeButton("关闭", null)
        .setNeutralButton("移除", (d, w) -> {
          List<PackageRule> next = new ArrayList<>();
          for (PackageRule r : getCustomPackages(this)) {
            if (!r.packageName.equals(rule.packageName)) next.add(r);
          }
          saveCustomPackages(this, next);
          renderPage();
        }), false, true);
  }

  private void renderDefaultCategoriesTab() {
    LinearLayout tip = ui.col();
    ui.pad(tip, 16, 12, 16, 12);
    tip.setBackground(ui.shape(primaryContainer(), 16));
    tip.addView(ui.label("来源默认分类映射", 14, onPrimaryContainer(), true));
    TextView sub = ui.label("当自动识别未匹配到具体商户规则时，将按应用/来源自动套用此处设置的默认支出或收入分类。", 12, onPrimaryContainer(), false);
    ui.pad(sub, 0, 4, 0, 0);
    tip.addView(sub);
    pageBody.addView(tip);

    Map<String, CategoryStore.Category> categoryMap;
    try (Ledger ledger = new Ledger(this)) {
      categoryMap = CategoryStore.byId(ledger.getReadableDatabase());
    }

    ArrayList<String> sources = new ArrayList<>();
    for (PackageRule r : getCustomPackages(this)) {
      if (!sources.contains(r.label)) sources.add(r.label);
    }

    pageBody.addView(ui.sectionTitle("按应用来源设置"));
    for (int i = 0; i < sources.size(); i++) {
      String source = sources.get(i);
      String expId = getDefaultCategory(this, source, "expenses");
      String incId = getDefaultCategory(this, source, "income");
      String expName = expId.isEmpty() ? "未设置" : CategoryStore.displayName(categoryMap, expId);
      String incName = incId.isEmpty() ? "未设置" : CategoryStore.displayName(categoryMap, incId);

      String detail = "支出默认：" + expName + "   ·   收入默认：" + incName;
      View item = settingRow(source, detail, segmentedMode(i, sources.size()),
          () -> showSourceDirectionDialog(source));
      pageBody.addView(item);
      if (i < sources.size() - 1) ui.gap(pageBody, 2);
    }
  }

  private void showSourceDirectionDialog(String source) {
    String[] actions = {"设置支出默认分类", "设置收入默认分类", "清除该来源全部默认分类"};
    showDialog(new MaterialAlertDialogBuilder(this)
        .setTitle(source)
        .setItems(actions, (d, which) -> {
          if (which == 0) {
            showPickCategoryDialog(source, "expenses");
          } else if (which == 1) {
            showPickCategoryDialog(source, "income");
          } else {
            setDefaultCategory(this, source, "expenses", "");
            setDefaultCategory(this, source, "income", "");
            renderPage();
          }
        })
        .setNegativeButton("取消", null), false, false);
  }

  private void showPickCategoryDialog(String source, String direction) {
    List<CategoryStore.Category> categories;
    try (Ledger ledger = new Ledger(this)) {
      categories = CategoryStore.list(ledger.getReadableDatabase(), direction);
    }
    String[] names = new String[categories.size()];
    for (int i = 0; i < categories.size(); i++) {
      names[i] = categories.get(i).name;
    }
    String dirLabel = "income".equals(direction) ? "收入" : "支出";
    showDialog(new MaterialAlertDialogBuilder(this)
        .setTitle(source + " · " + dirLabel + "默认分类")
        .setItems(names, (d, which) -> {
          setDefaultCategory(this, source, direction, categories.get(which).id);
          renderPage();
        })
        .setNeutralButton("恢复未设置", (d, w) -> {
          setDefaultCategory(this, source, direction, "");
          renderPage();
        })
        .setNegativeButton("取消", null), false, false);
  }

  private void renderDraftsTab() {
    List<Draft> drafts = loadDrafts();
    Map<String, CategoryStore.Category> categoryMap;
    try (Ledger ledger = new Ledger(this)) {
      categoryMap = CategoryStore.byId(ledger.getReadableDatabase());
    }

    LinearLayout headerRow = ui.row();
    headerRow.setMinimumHeight(ui.dp(56));
    ui.pad(headerRow, 16, 10, 12, 10);
    headerRow.setBackground(ui.shape(ui.surface, 16));
    TextView countLabel = ui.label("待处理草稿：" + drafts.size() + " 条", 14, ui.text, true);
    headerRow.addView(countLabel, new LinearLayout.LayoutParams(0, -2, 1));

    TextView addDraftBtn = ui.label("+ 新建草稿", 13, onPrimaryContainer(), true);
    addDraftBtn.setGravity(Gravity.CENTER);
    addDraftBtn.setMinimumHeight(ui.dp(32));
    addDraftBtn.setBackground(ui.shape(primaryContainer(), 16));
    ui.pad(addDraftBtn, 12, 6, 12, 6);
    addDraftBtn.setOnClickListener(v -> showCreateDraftDialog());
    headerRow.addView(addDraftBtn);

    if (!drafts.isEmpty()) {
      TextView clearBtn = ui.label("清空", 13, BudgetUiKit.errorColor(ui), true);
      clearBtn.setGravity(Gravity.CENTER);
      clearBtn.setMinimumHeight(ui.dp(32));
      clearBtn.setBackground(ui.shape(errorContainer(), 16));
      ui.pad(clearBtn, 12, 6, 12, 6);
      LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(-2, -2);
      cbp.leftMargin = ui.dp(8);
      clearBtn.setOnClickListener(v -> confirmClearDrafts());
      headerRow.addView(clearBtn, cbp);
    }
    pageBody.addView(headerRow);
    ui.gap(pageBody, 12);

    if (drafts.isEmpty()) {
      LinearLayout empty = ui.col();
      empty.setGravity(Gravity.CENTER);
      ui.pad(empty, 16, 36, 16, 36);
      empty.setBackground(ui.shape(ui.surface, 16));
      TextView t1 = ui.label("暂无识别草稿", 16, ui.text, true);
      t1.setGravity(Gravity.CENTER);
      empty.addView(t1);
      TextView t2 = ui.label("自动识别未能直接入账的原始文本会暂存在这里，方便核对或转为账单。", 12, ui.muted, false);
      t2.setGravity(Gravity.CENTER);
      ui.pad(t2, 8, 6, 8, 0);
      empty.addView(t2);
      pageBody.addView(empty);
      return;
    }

    SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
    for (int i = 0; i < drafts.size(); i++) {
      Draft d = drafts.get(i);
      boolean income = "income".equals(d.direction);
      String title = (income ? "收入" : "支出") + " ¥" + d.amount
          + (d.merchant.isEmpty() ? "" : " · " + d.merchant);
      String catName = CategoryStore.displayName(categoryMap, d.suggestedCategory);
      String pkgLabel = resolvePackageLabel(d.packageName);
      String preview = d.rawText.replace('\n', ' ').trim();
      if (preview.length() > 42) preview = preview.substring(0, 42) + "…";
      String detail = fmt.format(new Date(d.createdAt))
          + (pkgLabel.isEmpty() ? "" : " · " + pkgLabel)
          + " · 建议分类：" + catName
          + (preview.isEmpty() ? "" : "\n" + preview);

      View item = settingRow(title, detail, segmentedMode(i, drafts.size()),
          () -> showDraftDetailDialog(d, catName, pkgLabel));
      pageBody.addView(item);
      if (i < drafts.size() - 1) ui.gap(pageBody, 2);
    }
  }

  private List<Draft> loadDrafts() {
    ArrayList<Draft> list = new ArrayList<>();
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ensure(db);
      try (Cursor c = db.rawQuery(
          "SELECT id,raw_text,package_name,amount,direction,merchant,suggested_category,created_at FROM "
              + TABLE_DRAFTS + " ORDER BY created_at DESC", null)) {
        while (c.moveToNext()) {
          list.add(new Draft(
              c.getString(0), c.getString(1), c.getString(2), c.getString(3),
              c.getString(4), c.getString(5), c.getString(6), c.getLong(7)));
        }
      }
    }
    return list;
  }

  private String resolvePackageLabel(String packageName) {
    if (packageName == null || packageName.trim().isEmpty()) return "";
    for (PackageRule r : getCustomPackages(this)) {
      if (r.packageName.equals(packageName)) return r.label;
    }
    return packageName;
  }

  private void showDraftDetailDialog(Draft draft, String catName, String pkgLabel) {
    SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA);
    StringBuilder msg = new StringBuilder();
    msg.append("金额：¥").append(draft.amount).append("（")
        .append("income".equals(draft.direction) ? "收入" : "支出").append("）\n");
    if (!draft.merchant.isEmpty()) msg.append("商户：").append(draft.merchant).append("\n");
    if (!pkgLabel.isEmpty()) msg.append("来源：").append(pkgLabel).append("\n");
    msg.append("建议分类：").append(catName).append("\n");
    msg.append("时间：").append(fmt.format(new Date(draft.createdAt))).append("\n");
    if (!draft.rawText.isEmpty()) msg.append("\n原始文本：\n").append(draft.rawText);

    showDialog(new MaterialAlertDialogBuilder(this)
        .setTitle("识别草稿详情")
        .setMessage(msg.toString())
        .setPositiveButton("直接入账", (d, w) -> convertDraftToBill(draft))
        .setNeutralButton("转为待确认", (d, w) -> convertDraftToCandidate(draft))
        .setNegativeButton("删除草稿", (d, w) -> {
          deleteDraft(draft.id);
          renderPage();
        }), false, false);
  }

  private void convertDraftToBill(Draft draft) {
    try (Ledger ledger = new Ledger(this)) {
      BigDecimal amt = MoneyValues.parse(draft.amount, false);
      if (amt.signum() <= 0) {
        Toast.makeText(this, "草稿金额须大于 0 才能入账", Toast.LENGTH_SHORT).show();
        return;
      }
      String source = resolvePackageLabel(draft.packageName);
      if (source.isEmpty()) source = "自动草稿";
      String category = draft.suggestedCategory.isEmpty() ? "other" : draft.suggestedCategory;
      if ("other".equals(category)) {
        String defCat = getDefaultCategory(this, source, draft.direction);
        if (!defCat.isEmpty()) category = defCat;
      }

      JSONObject bill = new JSONObject();
      bill.put("billId", UUID.randomUUID().toString());
      bill.put("transactionTime", draft.createdAt > 0 ? draft.createdAt : System.currentTimeMillis());
      bill.put("amount", amt.toPlainString());
      bill.put("transactionType", draft.direction);
      bill.put("category", category);
      bill.put("merchant_name", draft.merchant);
      bill.put("paymentSource", source);
      bill.put("remarks", draft.rawText);
      bill.put("type", "auto_bill");
      bill.put("isDuplicate", false);

      ledger.insertManualBill(bill);
      deleteDraft(draft.id);
      Toast.makeText(this, "已转为正式账单", Toast.LENGTH_SHORT).show();
      renderPage();
    } catch (Exception e) {
      Toast.makeText(this, "入账失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
    }
  }

  private void convertDraftToCandidate(Draft draft) {
    try (Ledger ledger = new Ledger(this)) {
      String source = resolvePackageLabel(draft.packageName);
      if (source.isEmpty()) source = "自动草稿";
      String category = draft.suggestedCategory.isEmpty() ? "other" : draft.suggestedCategory;
      if ("other".equals(category)) {
        String defCat = getDefaultCategory(this, source, draft.direction);
        if (!defCat.isEmpty()) category = defCat;
      }
      AutoCategory.Suggestion suggestion = new AutoCategory.Suggestion(category, "来自识别草稿箱");
      ledger.candidate(
          sanitizeAmount(draft.amount),
          draft.direction,
          "草稿转换",
          source,
          draft.merchant,
          suggestion
      );
      deleteDraft(draft.id);
      Toast.makeText(this, "已移入待确认账单", Toast.LENGTH_SHORT).show();
      renderPage();
    } catch (Exception e) {
      Toast.makeText(this, "转换失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
    }
  }

  private void deleteDraft(String id) {
    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ensure(db);
      db.delete(TABLE_DRAFTS, "id=?", new String[]{id});
    }
  }

  private void confirmClearDrafts() {
    showDialog(new MaterialAlertDialogBuilder(this)
        .setTitle("清空识别草稿箱")
        .setMessage("确定删除全部暂存草稿？此操作不可恢复。")
        .setNegativeButton("取消", null)
        .setPositiveButton("清空", (d, w) -> {
          try (Ledger ledger = new Ledger(this)) {
            SQLiteDatabase db = ledger.getWritableDatabase();
            ensure(db);
            db.delete(TABLE_DRAFTS, null, null);
          }
          renderPage();
        }), true, false);
  }

  private void showCreateDraftDialog() {
    LinearLayout form = ui.col();
    ui.pad(form, 20, 10, 20, 8);

    EditText amountInput = addDialogInput(form, "金额（如 28.50）",
        InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, false);
    ui.gap(form, 10);
    EditText merchantInput = addDialogInput(form, "商户名称（可选）", InputType.TYPE_CLASS_TEXT, false);
    ui.gap(form, 10);
    EditText rawInput = addDialogInput(form, "原始识别文本", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, true);

    showDialog(new MaterialAlertDialogBuilder(this)
        .setTitle("新建识别草稿")
        .setView(form)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> {
          String amtText = amountInput.getText().toString().trim();
          if (TextUtils.isEmpty(amtText)) amtText = "0";
          try {
            MoneyValues.parse(amtText, false);
          } catch (IllegalArgumentException e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
            return;
          }
          String merchant = merchantInput.getText().toString().trim();
          String raw = rawInput.getText().toString().trim();
          AutoCategory.Suggestion s = AutoCategory.suggest("expenses", "支付成功", merchant);
          try (Ledger ledger = new Ledger(this)) {
            saveDraft(ledger.getWritableDatabase(), raw, "com.tencent.mm", amtText, "expenses", merchant, s.category);
          }
          renderPage();
        }), false, false);
  }

  private static int segmentedMode(int index, int total) {
    if (total <= 1) return 3;
    if (index == 0) return 0;
    if (index == total - 1) return 2;
    return 1;
  }
}
