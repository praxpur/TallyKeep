package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full-screen management activity for third-party bill import mappings (account & category)
 * and WeChat / Alipay CSV file preview & one-tap import.
 */
public final class ImportManageActivity extends Activity {
  public static final String EXTRA_TAB = "tab";
  public static final int TAB_ACCOUNTS = 0;
  public static final int TAB_CATEGORIES = 1;
  public static final int TAB_IMPORT_CSV = 2;

  private static final int REQ_OPEN_CSV = 201;

  private static final class AccountOption {
    final String id;
    final String name;
    final String group;

    AccountOption(String id, String name, String group) {
      this.id = id;
      this.name = name;
      this.group = group;
    }

    @Override
    public String toString() {
      return group.isEmpty() ? name : (name + " (" + group + ")");
    }
  }

  private SettingsUi ui;
  private Ledger ledger;
  private int tab = TAB_IMPORT_CSV;
  private ScrollView scroll;
  private LinearLayout body;
  private final TextView[] tabViews = new TextView[3];
  private boolean pausedSinceCreate;

  private BillImportMapper.ParseResult lastParse;
  private String lastFileName = "";
  private boolean busy;

  public static void start(Context context) {
    start(context, TAB_IMPORT_CSV);
  }

  public static void start(Context context, int initialTab) {
    context.startActivity(new Intent(context, ImportManageActivity.class).putExtra(EXTRA_TAB, initialTab));
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);
    ledger = new Ledger(this);
    tab = savedInstanceState != null
        ? savedInstanceState.getInt(EXTRA_TAB, TAB_IMPORT_CSV)
        : getIntent().getIntExtra(EXTRA_TAB, TAB_IMPORT_CSV);
    if (tab < TAB_ACCOUNTS || tab > TAB_IMPORT_CSV) tab = TAB_IMPORT_CSV;
    initShell();
    renderContent(0);
  }

  @Override
  protected void onSaveInstanceState(Bundle outState) {
    outState.putInt(EXTRA_TAB, tab);
    super.onSaveInstanceState(outState);
  }

  @Override
  protected void onPause() {
    pausedSinceCreate = true;
    super.onPause();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (pausedSinceCreate) {
      pausedSinceCreate = false;
      renderContent(0);
    }
  }

  @Override
  protected void onDestroy() {
    if (ledger != null) ledger.close();
    super.onDestroy();
  }

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (requestCode == REQ_OPEN_CSV && resultCode == RESULT_OK && data != null && data.getData() != null) {
      parseCsvUri(data.getData());
    }
  }

  private void initShell() {
    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();
    setContentView(root);
    root.addView(ui.toolbar("第三方账单导入", this::finish));

    LinearLayout tabHost = tabBar();
    LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
    tp.setMargins(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(8));
    root.addView(tabHost, tp);

    scroll = new ScrollView(this);
    body = ui.col();
    ui.pad(body, 12, 4, 12, 24);
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
  }

  private LinearLayout tabBar() {
    LinearLayout holder = ui.row();
    GradientDrawable bg = new GradientDrawable();
    bg.setColor(ui.surface);
    bg.setCornerRadius(ui.dp(20));
    holder.setBackground(bg);
    ui.pad(holder, 4, 4, 4, 4);

    String[] titles = {"账户映射", "分类映射", "账单文件导入"};
    for (int i = 0; i < titles.length; i++) {
      final int target = i;
      TextView item = ui.label(titles[i], 13, ui.muted, false);
      item.setGravity(Gravity.CENTER);
      ui.pad(item, 8, 0, 8, 0);
      item.setOnClickListener(v -> {
        if (tab != target) {
          int dir = target > tab ? 1 : -1;
          tab = target;
          renderContent(dir);
        }
      });
      tabViews[i] = item;
      holder.addView(item, new LinearLayout.LayoutParams(0, ui.dp(32), 1));
    }
    updateTabStyles();
    return holder;
  }

  private void updateTabStyles() {
    for (int i = 0; i < tabViews.length; i++) {
      TextView item = tabViews[i];
      if (item == null) continue;
      boolean active = tab == i;
      item.setTextColor(active ? ui.accent : ui.muted);
      item.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
      if (active) {
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(ui.accentSoft);
        pill.setCornerRadius(ui.dp(16));
        item.setBackground(pill);
      } else {
        item.setBackgroundColor(Color.TRANSPARENT);
      }
    }
  }

  private void renderContent(int transitionDirection) {
    if (scroll == null) initShell();
    updateTabStyles();
    body.removeAllViews();
    scroll.scrollTo(0, 0);

    if (tab == TAB_ACCOUNTS) showAccountMappingsTab();
    else if (tab == TAB_CATEGORIES) showCategoryMappingsTab();
    else showImportCsvTab();

    UiTransitions.playSlideTransition(scroll, transitionDirection);
  }

  private void showAccountMappingsTab() {
    body.addView(ui.segmentedAction(
        "添加账户映射",
        "将微信/支付宝支付方式（如 零钱、花呗）关联到本机资产账户",
        3,
        () -> showAccountMappingDialog(null, null)));

    List<AccountOption> accounts = loadAccounts();
    Map<String, AccountOption> accountById = new LinkedHashMap<>();
    for (AccountOption a : accounts) accountById.put(a.id, a);

    Map<String, String> mappings = BillImportMapper.getAccountMappings(this);

    if (lastParse != null && !lastParse.discoveredPaymentMethods.isEmpty()) {
      ArrayList<String> unmapped = new ArrayList<>();
      for (String pm : lastParse.discoveredPaymentMethods) {
        if (BillImportMapper.resolveAccountId(this, pm) == null) {
          unmapped.add(pm);
        }
      }
      if (!unmapped.isEmpty()) {
        body.addView(ui.sectionTitle("当前账单未映射的支付方式"));
        for (int i = 0; i < unmapped.size(); i++) {
          final String pm = unmapped.get(i);
          int mode = segMode(i, unmapped.size());
          body.addView(ui.segmentedAction(pm, "点击选择本机资产账户", mode, () -> showAccountMappingDialog(pm, null)));
          if (i + 1 < unmapped.size()) ui.gap(body, 2);
        }
      }
    }

    body.addView(ui.sectionTitle("已配置的账户映射 (" + mappings.size() + ")"));
    if (mappings.isEmpty()) {
      body.addView(emptyCard("暂无账户映射。未映射的账单仍可导入，但不会自动扣减或增加账户余额。"));
      return;
    }

    ArrayList<Map.Entry<String, String>> entries = new ArrayList<>(mappings.entrySet());
    for (int i = 0; i < entries.size(); i++) {
      Map.Entry<String, String> entry = entries.get(i);
      AccountOption opt = accountById.get(entry.getValue());
      String targetLabel = opt != null ? opt.toString() : ("未知账户 (" + entry.getValue() + ")");
      int mode = segMode(i, entries.size());
      body.addView(ui.segmentedAction(
          entry.getKey(),
          "映射至：" + targetLabel,
          mode,
          () -> showAccountMappingOptions(entry.getKey(), entry.getValue())));
      if (i + 1 < entries.size()) ui.gap(body, 2);
    }
  }

  private void showCategoryMappingsTab() {
    body.addView(ui.segmentedAction(
        "添加分类映射",
        "将第三方账单分类（如 餐饮美食、交通出行）关联到本机分类",
        3,
        () -> showCategoryMappingDialog(null, null)));

    SQLiteDatabase db = ledger.getReadableDatabase();
    Map<String, CategoryStore.Category> catById = CategoryStore.byId(db);
    Map<String, String> mappings = BillImportMapper.getCategoryMappings(this);

    if (lastParse != null && !lastParse.discoveredCategories.isEmpty()) {
      ArrayList<String> unmapped = new ArrayList<>();
      for (String rawCat : lastParse.discoveredCategories) {
        if (!mappings.containsKey(rawCat)) {
          unmapped.add(rawCat);
        }
      }
      if (!unmapped.isEmpty()) {
        body.addView(ui.sectionTitle("当前账单发现的分类"));
        for (int i = 0; i < unmapped.size(); i++) {
          final String rc = unmapped.get(i);
          String autoId = BillImportMapper.resolveCategoryId(this, db, rc, "all");
          String autoName = CategoryStore.displayName(catById, autoId);
          int mode = segMode(i, unmapped.size());
          body.addView(ui.segmentedAction(rc, "默认匹配：" + autoName + "（点击自定义）", mode, () -> showCategoryMappingDialog(rc, autoId)));
          if (i + 1 < unmapped.size()) ui.gap(body, 2);
        }
      }
    }

    body.addView(ui.sectionTitle("已配置的分类映射 (" + mappings.size() + ")"));
    if (mappings.isEmpty()) {
      body.addView(emptyCard("暂无自定义分类映射。系统将自动根据常见微信/支付宝分类名称进行智能匹配。"));
      return;
    }

    ArrayList<Map.Entry<String, String>> entries = new ArrayList<>(mappings.entrySet());
    for (int i = 0; i < entries.size(); i++) {
      Map.Entry<String, String> entry = entries.get(i);
      String targetName = CategoryStore.displayName(catById, entry.getValue());
      int mode = segMode(i, entries.size());
      body.addView(ui.segmentedAction(
          entry.getKey(),
          "映射至：" + targetName,
          mode,
          () -> showCategoryMappingOptions(entry.getKey(), entry.getValue())));
      if (i + 1 < entries.size()) ui.gap(body, 2);
    }
  }

  private void showImportCsvTab() {
    body.addView(ui.segmentedAction(
        busy ? "正在处理..." : "选择微信 / 支付宝 CSV 账单文件",
        "支持 UTF-8 (含 BOM) 与 GBK 编码，自动识别表头并去重",
        3,
        () -> {
          if (!busy) launchCsvPicker();
        }));

    if (lastParse == null) {
      ui.gap(body, 12);
      body.addView(emptyCard("请先从微信支付或支付宝导出 CSV 账单文件，然后点击上方按钮选择文件进行预览和导入。\n\n导入前可在「账户映射」和「分类映射」标签页配置对应关系，以自动关联账户余额与记账分类。"));
      return;
    }

    body.addView(ui.sectionTitle("解析预览"));
    LinearLayout summary = ui.col();
    ui.pad(summary, 16, 14, 16, 14);
    summary.setBackground(ui.segmentedShape(ui.surface, 3));
    summary.addView(ui.label(
        (lastFileName.isEmpty() ? "已选择文件" : lastFileName) + " · " + lastParse.sourceLabel(),
        15, ui.text, true));
    ui.gap(summary, 6);
    summary.addView(ui.label(
        "共解析 " + lastParse.allRows.size() + " 条记录\n"
            + "可导入新账单：" + lastParse.newRows.size() + " 笔\n"
            + "重复跳过：" + lastParse.duplicateRows.size() + " 笔\n"
            + "忽略（不计收支/已关闭）：" + lastParse.ignoredRows.size() + " 笔"
            + (lastParse.errorCount > 0 ? ("\n格式异常行：" + lastParse.errorCount + " 行") : ""),
        13, ui.muted, false));

    if (!lastParse.newRows.isEmpty()) {
      ui.gap(summary, 12);
      TextView importBtn = ui.label(
          busy ? "正在导入..." : ("一键导入 " + lastParse.newRows.size() + " 笔新账单"),
          14,
          BudgetUiKit.onPrimaryColor(ui),
          true);
      importBtn.setGravity(Gravity.CENTER);
      ui.pad(importBtn, 16, 12, 16, 12);
      importBtn.setBackground(ui.shape(ui.accent, 22));
      importBtn.setOnClickListener(v -> {
        if (!busy) runImport();
      });
      summary.addView(importBtn, new LinearLayout.LayoutParams(-1, -2));
    }
    body.addView(summary);

    if (!lastParse.newRows.isEmpty()) {
      body.addView(ui.sectionTitle("待导入明细预览（前 " + Math.min(15, lastParse.newRows.size()) + " 笔）"));
      SQLiteDatabase db = ledger.getReadableDatabase();
      Map<String, CategoryStore.Category> catById = CategoryStore.byId(db);
      Map<String, AccountOption> accById = new LinkedHashMap<>();
      for (AccountOption a : loadAccounts()) accById.put(a.id, a);
      SimpleDateFormat sdf = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);

      int limit = Math.min(15, lastParse.newRows.size());
      for (int i = 0; i < limit; i++) {
        BillImportMapper.ParsedRow row = lastParse.newRows.get(i);
        String catId = BillImportMapper.resolveCategoryId(this, db, row.rawCategory, row.direction);
        String catName = CategoryStore.displayName(catById, catId);
        String accId = BillImportMapper.resolveAccountId(this, row.paymentMethod);
        AccountOption acc = accId != null ? accById.get(accId) : null;
        String accLabel = acc != null ? acc.name : (row.paymentMethod.isEmpty() ? "未关联账户" : row.paymentMethod + "(未映射)");
        String title = row.counterparty.isEmpty() ? (row.commodity.isEmpty() ? "第三方账单" : row.commodity) : row.counterparty;
        boolean isIncome = "income".equals(row.direction);
        String sign = isIncome ? "+" : "-";
        String detail = sdf.format(new Date(row.transactionTime)) + " · " + catName + " · " + accLabel;

        LinearLayout item = ui.row();
        item.setGravity(Gravity.CENTER_VERTICAL);
        ui.pad(item, 14, 12, 14, 12);
        item.setBackground(ui.segmentedShape(ui.surface, segMode(i, limit)));

        LinearLayout left = ui.col();
        TextView titleTv = ui.label(title, 15, ui.text, true);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(titleTv);
        ui.gap(left, 2);
        TextView detailTv = ui.label(detail, 12, ui.muted, false);
        detailTv.setSingleLine(true);
        detailTv.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(detailTv);
        item.addView(left, new LinearLayout.LayoutParams(0, -2, 1));

        int amtColor = isIncome ? BudgetUiKit.okColor(ui) : BudgetUiKit.errorColor(ui);
        TextView amtTv = ui.label(sign + "¥" + row.amount, 14, amtColor, true);
        ui.pad(amtTv, 10, 0, 0, 0);
        item.addView(amtTv);

        body.addView(item);
        if (i + 1 < limit) ui.gap(body, 2);
      }
    }
  }

  private void launchCsvPicker() {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.setType("*/*");
    intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
        "text/csv", "text/comma-separated-values", "application/csv", "text/plain", "*/*"
    });
    startActivityForResult(intent, REQ_OPEN_CSV);
  }

  private void parseCsvUri(Uri uri) {
    busy = true;
    String name = queryDisplayName(uri);
    renderContent(0);
    final Context appContext = getApplicationContext();
    new Thread(() -> {
      try (InputStream in = getContentResolver().openInputStream(uri);
          Ledger workerLedger = new Ledger(appContext)) {
        if (in == null) throw new IllegalStateException("无法读取所选文件");
        BillImportMapper.ParseResult result = BillImportMapper.parseCsv(appContext, workerLedger, in);
        runOnUiThread(() -> {
          if (isFinishing() || isDestroyed()) return;
          busy = false;
          lastFileName = name;
          lastParse = result;
          renderContent(0);
        });
      } catch (Exception e) {
        runOnUiThread(() -> {
          if (isFinishing() || isDestroyed()) return;
          busy = false;
          renderContent(0);
          ui.notice("解析 CSV 失败：" + (e.getMessage() == null ? "文件格式不支持" : e.getMessage()));
        });
      }
    }).start();
  }

  private void runImport() {
    if (lastParse == null || lastParse.newRows.isEmpty()) return;
    final BillImportMapper.ParseResult target = lastParse;
    final Context appContext = getApplicationContext();
    busy = true;
    renderContent(0);
    new Thread(() -> {
      try (Ledger workerLedger = new Ledger(appContext)) {
        BillImportMapper.ImportResult res = BillImportMapper.importParsed(appContext, workerLedger, target);
        runOnUiThread(() -> {
          if (isFinishing() || isDestroyed()) return;
          busy = false;
          lastParse = null;
          renderContent(0);
          ui.notice("导入完成\n"
              + "成功导入：" + res.imported + " 笔\n"
              + "重复跳过：" + res.skippedDuplicates + " 笔\n"
              + "忽略记录：" + res.skippedIgnored + " 笔"
              + (res.failed > 0 ? ("\n失败：" + res.failed + " 笔") : ""));
        });
      } catch (Exception e) {
        runOnUiThread(() -> {
          if (isFinishing() || isDestroyed()) return;
          busy = false;
          renderContent(0);
          ui.notice("导入失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()));
        });
      }
    }).start();
  }

  private void showAccountMappingOptions(String rawMethod, String currentAccountId) {
    new MaterialAlertDialogBuilder(this)
        .setTitle(rawMethod)
        .setItems(new String[]{"修改映射账户", "删除此映射"}, (d, which) -> {
          if (which == 0) showAccountMappingDialog(rawMethod, currentAccountId);
          else {
            BillImportMapper.removeAccountMapping(this, rawMethod);
            renderContent(0);
          }
        })
        .show();
  }

  private void showAccountMappingDialog(String presetMethod, String presetAccountId) {
    List<AccountOption> accounts = loadAccounts();
    if (accounts.isEmpty()) {
      ui.notice("本机暂无资产账户，请先在资产页创建账户后再配置映射。");
      return;
    }

    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 0);
    form.addView(ui.label("第三方支付方式名称（如 零钱、花呗）", 12, ui.muted, false));
    EditText input = new EditText(this);
    input.setHint("例如：零钱");
    BudgetUiKit.styleEditText(input, ui);
    if (presetMethod != null) {
      input.setText(presetMethod);
      input.setSelection(presetMethod.length());
    }
    form.addView(input);

    ui.gap(form, 12);
    form.addView(ui.label("对应本机资产账户", 12, ui.muted, false));
    Spinner spinner = new Spinner(this);
    spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, accounts));
    if (presetAccountId != null) {
      for (int i = 0; i < accounts.size(); i++) {
        if (accounts.get(i).id.equals(presetAccountId)) {
          spinner.setSelection(i);
          break;
        }
      }
    }
    form.addView(spinner);

    new MaterialAlertDialogBuilder(this)
        .setTitle(presetMethod == null ? "添加账户映射" : "编辑账户映射")
        .setView(form)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> {
          String raw = input.getText().toString().trim();
          if (raw.isEmpty()) {
            ui.notice("请输入第三方支付方式名称");
            return;
          }
          AccountOption chosen = (AccountOption) spinner.getSelectedItem();
          if (chosen != null) {
            BillImportMapper.setAccountMapping(this, raw, chosen.id);
            renderContent(0);
          }
        })
        .show();
  }

  private void showCategoryMappingOptions(String rawCat, String currentCatId) {
    new MaterialAlertDialogBuilder(this)
        .setTitle(rawCat)
        .setItems(new String[]{"修改映射分类", "删除此映射"}, (d, which) -> {
          if (which == 0) showCategoryMappingDialog(rawCat, currentCatId);
          else {
            BillImportMapper.removeCategoryMapping(this, rawCat);
            renderContent(0);
          }
        })
        .show();
  }

  private void showCategoryMappingDialog(String presetRawCat, String presetCategoryId) {
    List<CategoryStore.Category> categories = CategoryStore.list(ledger.getReadableDatabase(), "all");
    if (categories.isEmpty()) return;

    ArrayList<String> labels = new ArrayList<>(categories.size());
    for (CategoryStore.Category c : categories) {
      String dirTag = "income".equals(c.direction) ? "收入" : ("expenses".equals(c.direction) ? "支出" : "通用");
      labels.add(c.name + " [" + dirTag + "]");
    }

    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 0);
    form.addView(ui.label("第三方账单分类名称（如 餐饮美食、交通出行）", 12, ui.muted, false));
    EditText input = new EditText(this);
    input.setHint("例如：餐饮美食");
    BudgetUiKit.styleEditText(input, ui);
    if (presetRawCat != null) {
      input.setText(presetRawCat);
      input.setSelection(presetRawCat.length());
    }
    form.addView(input);

    ui.gap(form, 12);
    form.addView(ui.label("对应本机记账分类", 12, ui.muted, false));
    Spinner spinner = new Spinner(this);
    spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
    if (presetCategoryId != null) {
      for (int i = 0; i < categories.size(); i++) {
        if (categories.get(i).id.equals(presetCategoryId)) {
          spinner.setSelection(i);
          break;
        }
      }
    }
    form.addView(spinner);

    new MaterialAlertDialogBuilder(this)
        .setTitle(presetRawCat == null ? "添加分类映射" : "编辑分类映射")
        .setView(form)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> {
          String raw = input.getText().toString().trim();
          if (raw.isEmpty()) {
            ui.notice("请输入第三方分类名称");
            return;
          }
          int pos = spinner.getSelectedItemPosition();
          if (pos >= 0 && pos < categories.size()) {
            BillImportMapper.setCategoryMapping(this, raw, categories.get(pos).id);
            renderContent(0);
          }
        })
        .show();
  }

  private List<AccountOption> loadAccounts() {
    ArrayList<AccountOption> list = new ArrayList<>();
    try (Cursor c = ledger.getReadableDatabase().rawQuery(
        "SELECT id, name, account_group FROM asset_accounts ORDER BY sort_order, name", null)) {
      while (c.moveToNext()) {
        list.add(new AccountOption(c.getString(0), c.getString(1), c.getString(2)));
      }
    }
    return list;
  }

  private String queryDisplayName(Uri uri) {
    if (uri == null) return "";
    try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (c != null && c.moveToFirst()) {
        String name = c.getString(0);
        if (!TextUtils.isEmpty(name)) return name;
      }
    } catch (Exception ignored) {
    }
    String last = uri.getLastPathSegment();
    return last == null ? "" : last;
  }

  private View emptyCard(String message) {
    LinearLayout box = ui.col();
    ui.pad(box, 16, 16, 16, 16);
    box.setBackground(ui.segmentedShape(ui.surface, 3));
    box.addView(ui.label(message, 13, ui.muted, false));
    return box;
  }

  private static int segMode(int index, int size) {
    if (size <= 1) return 3;
    if (index == 0) return 0;
    if (index == size - 1) return 2;
    return 1;
  }
}
