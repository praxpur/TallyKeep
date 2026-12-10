package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Multi-currency and exchange rate management screen.
 */
public final class CurrenciesActivity extends Activity {
  private SettingsUi ui;
  private Ledger ledger;
  private LinearLayout contentContainer;

  public static void start(Context context) {
    Intent intent = new Intent(context, CurrenciesActivity.class);
    if (!(context instanceof Activity)) {
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    context.startActivity(intent);
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);

    ledger = new Ledger(this);
    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();
    LinearLayout bar = ui.toolbar("多币种与汇率", this::finish);
    TextView addBtn = ui.label("+ 添加", 13, onPrimaryContainer(), true);
    addBtn.setBackground(ui.shape(primaryContainer(), 18f));
    ui.pad(addBtn, 14, 7, 14, 7);
    addBtn.setOnClickListener(v -> showAddCurrencyDialog());
    LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-2, -2);
    addLp.rightMargin = ui.dp(16);
    bar.addView(addBtn, addLp);
    root.addView(bar);

    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    contentContainer = ui.col();
    ui.pad(contentContainer, 12, 8, 12, 16);
    scroll.addView(contentContainer);
    root.addView(scroll, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

    setContentView(root);
    render();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (AppearanceSettings.refreshIfChanged(this)) return;
    if (ui != null) render();
  }

  @Override
  protected void onDestroy() {
    super.onDestroy();
    if (ledger != null) {
      ledger.close();
      ledger = null;
    }
  }

  private void render() {
    if (contentContainer == null || ledger == null) return;
    contentContainer.removeAllViews();

    SQLiteDatabase db = ledger.getWritableDatabase();
    CurrencyStore.ensure(db);
    String baseCode = CurrencyStore.getBaseCurrency(this);
    List<CurrencyStore.Currency> all = CurrencyStore.list(db, false);

    CurrencyStore.Currency baseCurrency = null;
    List<CurrencyStore.Currency> enabledList = new ArrayList<>();
    List<CurrencyStore.Currency> disabledList = new ArrayList<>();
    for (CurrencyStore.Currency c : all) {
      if (baseCode.equals(c.code)) {
        baseCurrency = c;
      }
      if (c.enabled) {
        enabledList.add(c);
      } else {
        disabledList.add(c);
      }
    }

    contentContainer.addView(buildBaseCurrencyCard(baseCode, baseCurrency, all));

    if (!enabledList.isEmpty()) {
      contentContainer.addView(ui.sectionTitle("已启用币种（" + enabledList.size() + "）"));
      appendCurrencySection(enabledList, baseCode);
    }

    if (!disabledList.isEmpty()) {
      contentContainer.addView(ui.sectionTitle("未启用币种（" + disabledList.size() + "）"));
      appendCurrencySection(disabledList, baseCode);
    }
  }

  private View buildBaseCurrencyCard(
      String baseCode,
      CurrencyStore.Currency baseCurrency,
      List<CurrencyStore.Currency> all) {
    LinearLayout card = ui.row();
    ui.pad(card, 16, 16, 16, 16);
    card.setBackground(ui.segmentedShape(primaryContainer(), 3));

    int onPrimary = onPrimaryContainer();
    LinearLayout left = ui.col();
    String baseName = baseCurrency != null ? baseCurrency.name : baseCode;
    left.addView(ui.label("本位币：" + baseName + " " + baseCode, 16, onPrimary, true));
    TextView sub = ui.label("统计与图表默认按当前本位币折算", 12, ui.muted, false);
    ui.pad(sub, 0, 4, 0, 0);
    left.addView(sub);
    card.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

    TextView action = ui.label("切换 ›", 14, onPrimary, true);
    ui.pad(action, 12, 6, 4, 6);
    card.addView(action);

    card.setOnClickListener(v -> showBaseCurrencyPicker(baseCode, all));
    return card;
  }

  private void appendCurrencySection(List<CurrencyStore.Currency> items, String baseCode) {
    for (int i = 0; i < items.size(); i++) {
      int mode;
      if (items.size() == 1) {
        mode = 3;
      } else if (i == 0) {
        mode = 0;
      } else if (i == items.size() - 1) {
        mode = 2;
      } else {
        mode = 1;
      }
      contentContainer.addView(buildCurrencyRow(items.get(i), baseCode, mode));
      if (i < items.size() - 1) {
        ui.gap(contentContainer, 2);
      }
    }
  }

  private View buildCurrencyRow(CurrencyStore.Currency c, String baseCode, int mode) {
    LinearLayout row = ui.row();
    ui.pad(row, 16, 12, 16, 12);
    row.setBackground(ui.segmentedShape(ui.surface, mode));

    TextView badge = ui.label(c.symbol, 14, onPrimaryContainer(), true);
    badge.setGravity(Gravity.CENTER);
    badge.setBackground(ui.shape(primaryContainer(), 12f));
    ui.pad(badge, 8, 6, 8, 6);
    LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
        ui.dp(48), LinearLayout.LayoutParams.WRAP_CONTENT);
    bp.rightMargin = ui.dp(12);
    row.addView(badge, bp);

    LinearLayout info = ui.col();
    boolean isBase = baseCode.equals(c.code);
    String title = c.code + " · " + c.name + (isBase ? "（本位币）" : "");
    info.addView(ui.label(title, 16, c.enabled ? ui.text : ui.muted, true));

    String rateText = isBase
        ? "基准汇率 1.0000"
        : String.format(Locale.US, "1 %s = %s %s", c.code, formatDisplayRate(c.rateToBase), baseCode);
    TextView sub = ui.label(rateText, 12, ui.muted, false);
    ui.pad(sub, 0, 4, 0, 0);
    info.addView(sub);

    row.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

    MaterialSwitch sw = new MaterialSwitch(this);
    styleSwitch(sw);
    sw.setChecked(c.enabled || isBase);
    sw.setEnabled(!isBase);
    if (!isBase) {
      sw.setOnCheckedChangeListener(
          (buttonView, isChecked) -> {
            if (ledger == null) return;
            CurrencyStore.saveCurrency(
                ledger.getWritableDatabase(),
                c.code,
                c.name,
                c.symbol,
                c.rateToBase,
                isChecked);
            render();
          });
    }
    LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    swLp.leftMargin = ui.dp(12);
    row.addView(sw, swLp);

    row.setOnClickListener(v -> showEditCurrencyDialog(c, baseCode));
    return row;
  }

  private void showBaseCurrencyPicker(String currentBase, List<CurrencyStore.Currency> all) {
    if (all.isEmpty()) return;
    String[] labels = new String[all.size()];
    int checked = 0;
    for (int i = 0; i < all.size(); i++) {
      CurrencyStore.Currency c = all.get(i);
      labels[i] = c.symbol + "  " + c.name + " (" + c.code + ")";
      if (currentBase.equals(c.code)) {
        checked = i;
      }
    }

    final int[] selected = {checked};
    new MaterialAlertDialogBuilder(this)
        .setTitle("选择本位币")
        .setSingleChoiceItems(labels, checked, (d, which) -> selected[0] = which)
        .setNegativeButton("取消", null)
        .setPositiveButton("确定", (d, w) -> {
          CurrencyStore.Currency target = all.get(selected[0]);
          if (currentBase.equals(target.code)) return;
          try {
            CurrencyStore.switchBaseCurrency(this, ledger.getWritableDatabase(), target.code);
            Toast.makeText(this, "已切换本位币为 " + target.name + " " + target.code, Toast.LENGTH_SHORT).show();
            render();
          } catch (IllegalArgumentException e) {
            ui.notice(e.getMessage());
          }
        })
        .show();
  }

  private void showEditCurrencyDialog(CurrencyStore.Currency currency, String baseCode) {
    boolean isBase = baseCode.equals(currency.code);

    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 0);

    form.addView(ui.label("币种名称", 12, ui.muted, false));
    EditText nameInput = new EditText(this);
    nameInput.setText(currency.name);
    nameInput.setFilters(new InputFilter[] {new InputFilter.LengthFilter(16)});
    form.addView(nameInput);

    ui.gap(form, 8);
    form.addView(ui.label("货币符号", 12, ui.muted, false));
    EditText symbolInput = new EditText(this);
    symbolInput.setText(currency.symbol);
    symbolInput.setFilters(new InputFilter[] {new InputFilter.LengthFilter(8)});
    form.addView(symbolInput);

    ui.gap(form, 8);
    form.addView(ui.label("汇率（1 " + currency.code + " = ? " + baseCode + "）", 12, ui.muted, false));
    EditText rateInput = new EditText(this);
    rateInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    rateInput.setText(isBase ? "1.0000" : formatDisplayRate(currency.rateToBase));
    rateInput.setEnabled(!isBase);
    form.addView(rateInput);

    ui.gap(form, 12);
    LinearLayout switchRow = ui.row();
    switchRow.addView(
        ui.label("启用该币种", 15, ui.text, false),
        new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    MaterialSwitch enableSwitch = new MaterialSwitch(this);
    styleSwitch(enableSwitch);
    enableSwitch.setChecked(currency.enabled || isBase);
    enableSwitch.setEnabled(!isBase);
    switchRow.addView(enableSwitch);
    form.addView(switchRow);

    MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
        .setTitle("编辑币种 · " + currency.code)
        .setView(form)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> {
          String name = nameInput.getText().toString().trim();
          String symbol = symbolInput.getText().toString().trim();
          String rateStr = rateInput.getText().toString().trim();
          try {
            BigDecimal rate = isBase ? BigDecimal.ONE : parsePositiveRate(rateStr);
            boolean enabled = isBase || enableSwitch.isChecked();
            CurrencyStore.saveCurrency(
                ledger.getWritableDatabase(), currency.code, name, symbol, rate, enabled);
            render();
          } catch (IllegalArgumentException e) {
            ui.notice(e.getMessage());
          }
        });

    if (!isBase) {
      builder.setNeutralButton("删除", (d, w) -> {
        CurrencyStore.deleteCurrency(this, ledger.getWritableDatabase(), currency.code);
        render();
      });
    }
    builder.show();
  }

  private void showAddCurrencyDialog() {
    String baseCode = CurrencyStore.getBaseCurrency(this);

    LinearLayout form = ui.col();
    ui.pad(form, 20, 8, 20, 0);

    form.addView(ui.label("币种代码（如 CAD、CHF）", 12, ui.muted, false));
    EditText codeInput = new EditText(this);
    codeInput.setHint("3 位字母代码");
    codeInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
    codeInput.setFilters(new InputFilter[] {new InputFilter.LengthFilter(6)});
    form.addView(codeInput);

    ui.gap(form, 8);
    form.addView(ui.label("币种名称", 12, ui.muted, false));
    EditText nameInput = new EditText(this);
    nameInput.setHint("如 加元");
    nameInput.setFilters(new InputFilter[] {new InputFilter.LengthFilter(16)});
    form.addView(nameInput);

    ui.gap(form, 8);
    form.addView(ui.label("货币符号", 12, ui.muted, false));
    EditText symbolInput = new EditText(this);
    symbolInput.setHint("如 C$（留空则使用代码）");
    symbolInput.setFilters(new InputFilter[] {new InputFilter.LengthFilter(8)});
    form.addView(symbolInput);

    ui.gap(form, 8);
    form.addView(ui.label("汇率（1 外币 = ? " + baseCode + "）", 12, ui.muted, false));
    EditText rateInput = new EditText(this);
    rateInput.setHint("如 5.20");
    rateInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
    form.addView(rateInput);

    ui.gap(form, 12);
    LinearLayout switchRow = ui.row();
    switchRow.addView(
        ui.label("立即启用", 15, ui.text, false),
        new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    MaterialSwitch enableSwitch = new MaterialSwitch(this);
    styleSwitch(enableSwitch);
    enableSwitch.setChecked(true);
    switchRow.addView(enableSwitch);
    form.addView(switchRow);

    new MaterialAlertDialogBuilder(this)
        .setTitle("添加币种")
        .setView(form)
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> {
          String code = CurrencyStore.normalizeCode(codeInput.getText().toString());
          String name = nameInput.getText().toString().trim();
          String symbol = symbolInput.getText().toString().trim();
          String rateStr = rateInput.getText().toString().trim();
          if (!code.matches("[A-Z]{2,6}")) {
            ui.notice("币种代码须为 2~6 位英文字母");
            return;
          }
          try {
            BigDecimal rate = parsePositiveRate(rateStr);
            CurrencyStore.saveCurrency(
                ledger.getWritableDatabase(), code, name, symbol, rate, enableSwitch.isChecked());
            render();
          } catch (IllegalArgumentException e) {
            ui.notice(e.getMessage());
          }
        })
        .show();
  }

  private int primaryContainer() {
    return Color.parseColor(ui.dark ? "#184974" : "#D1E4FF");
  }

  private int onPrimaryContainer() {
    return Color.parseColor(ui.dark ? "#D1E4FF" : "#184974");
  }

  private void styleSwitch(MaterialSwitch sw) {
    int[][] states = new int[][] {
        new int[] {android.R.attr.state_checked},
        new int[] {}
    };
    int trackOn = ui.accent;
    int trackOff = Color.parseColor(ui.dark ? "#32353A" : "#E6E8EE");
    int thumbOn = Color.parseColor(ui.dark ? "#003258" : "#FFFFFF");
    int thumbOff = Color.parseColor(ui.dark ? "#8D9199" : "#73777F");
    sw.setTrackTintList(new ColorStateList(states, new int[] {trackOn, trackOff}));
    sw.setThumbTintList(new ColorStateList(states, new int[] {thumbOn, thumbOff}));
    sw.setTrackDecorationTintList(new ColorStateList(states, new int[] {trackOn, thumbOff}));
  }

  private static BigDecimal parsePositiveRate(String text) {
    if (text == null || text.trim().isEmpty()) {
      throw new IllegalArgumentException("请输入有效汇率");
    }
    try {
      BigDecimal value = new BigDecimal(text.trim());
      if (value.signum() <= 0 || value.compareTo(new BigDecimal("999999999")) > 0) {
        throw new IllegalArgumentException("汇率须大于 0");
      }
      return value;
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("汇率格式无效");
    }
  }

  private static String formatDisplayRate(BigDecimal rate) {
    if (rate == null) return "1.0000";
    BigDecimal scaled = rate.setScale(4, RoundingMode.HALF_UP);
    return scaled.toPlainString();
  }
}
