package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputLayout;
import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;

/** Shared palette, formatting, icon presets, and Material 3 helpers for budget screens. */
final class BudgetUiKit {
  static final class IconOption {
    final String key;
    final String label;
    final int resId;

    IconOption(String key, String label, int resId) {
      this.key = key;
      this.label = label;
      this.resId = resId;
    }
  }

  static final IconOption[] ICON_OPTIONS =
      new IconOption[] {
        new IconOption("", "默认预算", R.drawable.reference_ic_default_budget),
        new IconOption("meals", "餐饮", R.drawable.category_ref_ic_food_wucan),
        new IconOption("shopping", "购物", R.drawable.category_ref_ic_type_shopping),
        new IconOption("transportation", "交通", R.drawable.category_ref_ic_type_car),
        new IconOption("housing", "居家", R.drawable.category_ref_ic_type_home),
        new IconOption("entertainment", "娱乐", R.drawable.category_ref_ic_type_play),
        new IconOption("medical", "医疗", R.drawable.category_ref_ic_type_medical),
        new IconOption("childrearing", "育儿", R.drawable.category_ref_ic_type_baby),
        new IconOption("salary", "收入", R.drawable.category_ref_ic_income_gzsl),
        new IconOption("class", "分类", R.drawable.budget_ic_class)
      };

  static final int[] COLOR_OPTIONS =
      new int[] {
        0xFFBA1A1A, // Xiaoxing Expense Red
        0xFF35618E, // Xiaoxing Primary Blue
        0xFF0D7A5F, // Xiaoxing Income Green
        0xFF6A5778, // Xiaoxing Tertiary
        0xFFC25E00, // Amber / Orange
        0xFF006782, // Cyan-Teal
        0xFF9C4146, // Rose
        0xFF535F70 // Xiaoxing Secondary Slate
      };

  private BudgetUiKit() {}

  static String money(BigDecimal amount) {
    if (amount == null) return "0.00";
    DecimalFormat fmt = new DecimalFormat("#,##0.00");
    return fmt.format(amount);
  }

  static String signedYuan(BigDecimal amount) {
    if (amount == null) return "¥0.00";
    if (amount.signum() < 0) return "-¥" + money(amount.abs());
    return "¥" + money(amount);
  }

  static String signedDeltaYuan(BigDecimal amount) {
    if (amount == null || amount.signum() == 0) return "¥0.00";
    return amount.signum() > 0 ? "+¥" + money(amount) : "-¥" + money(amount.abs());
  }

  static int resolveIconRes(BudgetStore.Budget b) {
    return resolveIconRes(null, b.iconKey, b.category, b.kind);
  }

  static int resolveIconRes(
      Map<String, CategoryStore.Category> categoryLookup, BudgetStore.Budget b) {
    return resolveIconRes(categoryLookup, b.iconKey, b.category, b.kind);
  }

  static int resolveIconRes(String iconKey, String categoryCsv, String kind) {
    return resolveIconRes(null, iconKey, categoryCsv, kind);
  }

  static int resolveIconRes(
      Map<String, CategoryStore.Category> categoryLookup,
      String iconKey,
      String categoryCsv,
      String kind) {
    if (iconKey != null && !iconKey.isEmpty()) {
      for (IconOption opt : ICON_OPTIONS) {
        if (opt.key.equals(iconKey)) return opt.resId;
      }
      return ReferenceCategoryIcon.resource(iconKey, iconKey, BudgetStore.KIND_INCOME.equals(kind));
    }
    if (categoryCsv != null && !categoryCsv.isEmpty()) {
      List<String> cats = BudgetStore.splitTokens(categoryCsv);
      if (cats.size() == 1) {
        String cat = cats.get(0);
        return CategoryStore.iconResource(
            categoryLookup, cat, BudgetStore.KIND_INCOME.equals(kind));
      }
      return R.drawable.budget_ic_class;
    }
    return BudgetStore.KIND_INCOME.equals(kind)
        ? R.drawable.category_ref_ic_income_gzsl
        : R.drawable.reference_ic_default_budget;
  }

  static int resolveIconColor(BudgetStore.Budget b, SettingsUi ui) {
    return resolveIconColor(b.iconColor, b.kind, ui);
  }

  static int resolveIconColor(int customColor, String kind, SettingsUi ui) {
    if (customColor != 0) return customColor;
    if (BudgetStore.KIND_EXPENSES.equals(kind)) return errorColor(ui);
    if (BudgetStore.KIND_INCOME.equals(kind)) return okColor(ui);
    return ui.accent;
  }

  static int resolveIconColor(int index) {
    return COLOR_OPTIONS[Math.abs(index) % COLOR_OPTIONS.length];
  }

  static int softTint(int color, boolean dark) {
    int r = Color.red(color);
    int g = Color.green(color);
    int b = Color.blue(color);
    return Color.argb(dark ? 48 : 34, r, g, b);
  }

  static int cardSurface(SettingsUi ui) {
    return ui.surface;
  }

  static int surfaceVariant(SettingsUi ui) {
    return ui.dark ? 0xFF272A2F : 0xFFE6E8EE;
  }

  static int surfaceHighColor(SettingsUi ui) {
    return ui.dark ? 0xFF272A2F : 0xFFE6E8EE;
  }

  static int surfaceHighestColor(SettingsUi ui) {
    return ui.dark ? 0xFF32353A : 0xFFE1E2E8;
  }

  static int errorColor(SettingsUi ui) {
    return ui.dark ? 0xFFFFB4AB : 0xFFBA1A1A;
  }

  static int okColor(SettingsUi ui) {
    return ui.dark ? 0xFF5DD4B1 : 0xFF0D7A5F;
  }

  static int trackColor(SettingsUi ui) {
    return ui.dark ? 0xFF32353A : 0xFFE1E2E8;
  }

  static int fabContainerColor(SettingsUi ui) {
    return ui.dark ? 0xFF184974 : 0xFFD1E4FF;
  }

  static int fabContentColor(SettingsUi ui) {
    return ui.dark ? 0xFFD1E4FF : 0xFF184974;
  }

  static int onPrimaryColor(SettingsUi ui) {
    return ui.dark ? 0xFF003258 : 0xFFFFFFFF;
  }

  static int outlineColor(SettingsUi ui) {
    return ui.dark ? 0xFF8D9199 : 0xFF73777F;
  }

  static int outlineVariantColor(SettingsUi ui) {
    return ui.dark ? 0xFF42474E : 0xFFC3C7CF;
  }

  static ColorStateList checkTintList(SettingsUi ui) {
    return new ColorStateList(
        new int[][] {
          new int[] {android.R.attr.state_checked},
          new int[] {}
        },
        new int[] {ui.accent, outlineColor(ui)});
  }

  static void styleSwitch(MaterialSwitch sw, SettingsUi ui) {
    int[][] states =
        new int[][] {
          new int[] {android.R.attr.state_checked},
          new int[] {}
        };
    sw.setTrackTintList(
        new ColorStateList(states, new int[] {ui.accent, surfaceHighestColor(ui)}));
    sw.setThumbTintList(
        new ColorStateList(states, new int[] {onPrimaryColor(ui), outlineColor(ui)}));
    sw.setTrackDecorationTintList(
        new ColorStateList(states, new int[] {ui.accent, outlineColor(ui)}));
  }

  static void styleTextInput(TextInputLayout til, SettingsUi ui) {
    int[][] states =
        new int[][] {
          new int[] {android.R.attr.state_focused},
          new int[] {}
        };
    ColorStateList stroke =
        new ColorStateList(states, new int[] {ui.accent, outlineColor(ui)});
    til.setBoxStrokeColorStateList(stroke);
    til.setHintTextColor(new ColorStateList(states, new int[] {ui.accent, ui.muted}));
    til.setDefaultHintTextColor(ColorStateList.valueOf(ui.muted));
    til.setPrefixTextColor(ColorStateList.valueOf(ui.muted));
    til.setHelperTextColor(ColorStateList.valueOf(ui.muted));
  }

  static void styleEditText(EditText et, SettingsUi ui) {
    et.setTextColor(ui.text);
    et.setHintTextColor(ui.muted);
    int[][] states =
        new int[][] {
          new int[] {android.R.attr.state_focused},
          new int[] {}
        };
    et.setBackgroundTintList(
        new ColorStateList(states, new int[] {ui.accent, outlineColor(ui)}));
  }

  static void styleOutlinedButton(
      MaterialButton btn, SettingsUi ui, int textColor, int strokeColor) {
    btn.setTextColor(textColor);
    btn.setIconTint(ColorStateList.valueOf(textColor));
    btn.setStrokeColor(ColorStateList.valueOf(strokeColor));
    btn.setStrokeWidth(ui.dp(1));
    btn.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
    btn.setRippleColor(ColorStateList.valueOf(softTint(ui.accent, ui.dark)));
  }

  static void styleToggleButton(MaterialButton btn, SettingsUi ui) {
    int[][] states =
        new int[][] {
          new int[] {android.R.attr.state_checked},
          new int[] {}
        };
    btn.setBackgroundTintList(
        new ColorStateList(states, new int[] {ui.accentSoft, cardSurface(ui)}));
    btn.setTextColor(new ColorStateList(states, new int[] {ui.accent, ui.text}));
    btn.setIconTint(new ColorStateList(states, new int[] {ui.accent, ui.muted}));
    btn.setStrokeColor(
        new ColorStateList(states, new int[] {ui.accent, outlineVariantColor(ui)}));
    btn.setStrokeWidth(ui.dp(1));
    btn.setRippleColor(ColorStateList.valueOf(softTint(ui.accent, ui.dark)));
  }

  static GradientDrawable pillBg(int color, int radiusPx) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(radiusPx);
    return d;
  }

  static GradientDrawable outlinedBg(int fill, int strokeColor, int strokePx, int radiusPx) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(fill);
    d.setStroke(strokePx, strokeColor);
    d.setCornerRadius(radiusPx);
    return d;
  }

  static ImageView makeCircleIcon(Context ctx, int resId, int tintColor, SettingsUi ui) {
    return makeCircleIcon(ctx, ui, resId, tintColor, 28, 5);
  }

  static ImageView makeCircleIcon(
      Context ctx, SettingsUi ui, int resId, int tintColor, int sizeDp, int padDp) {
    ImageView iv = new ImageView(ctx);
    iv.setImageResource(resId);
    iv.setImageTintList(ColorStateList.valueOf(tintColor));
    iv.setBackground(pillBg(softTint(tintColor, ui.dark), ui.dp(sizeDp)));
    int p = ui.dp(padDp);
    iv.setPadding(p, p, p, p);
    return iv;
  }

  static LinearLayout.LayoutParams weightedRowParam(int widthDp, float weight) {
    return new LinearLayout.LayoutParams(widthDp, -2, weight);
  }

  static View divider(Context ctx, SettingsUi ui) {
    View v = new View(ctx);
    v.setBackgroundColor(outlineVariantColor(ui));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, ui.dp(0.8f)));
    lp.leftMargin = ui.dp(16);
    lp.rightMargin = ui.dp(16);
    v.setLayoutParams(lp);
    return v;
  }

  static LinearLayout infoRow(
      Context ctx,
      SettingsUi ui,
      int iconRes,
      String title,
      String valueText,
      int bgMode,
      Runnable onClick) {
    LinearLayout row = ui.row();
    row.setMinimumHeight(ui.dp(56));
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setBackground(ui.segmentedShape(cardSurface(ui), bgMode));
    ui.pad(row, 16, 12, 14, 12);

    if (iconRes != 0) {
      ImageView icon = new ImageView(ctx);
      icon.setImageResource(iconRes);
      icon.setImageTintList(ColorStateList.valueOf(ui.muted));
      LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
      ilp.rightMargin = ui.dp(12);
      row.addView(icon, ilp);
    }

    TextView tvTitle = ui.label(title, 15, ui.text, false);
    row.addView(tvTitle, new LinearLayout.LayoutParams(0, -2, 1f));

    TextView tvValue = ui.label(valueText == null ? "" : valueText, 13, ui.muted, false);
    tvValue.setGravity(Gravity.END);
    LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(-2, -2);
    vlp.leftMargin = ui.dp(8);
    row.addView(tvValue, vlp);

    if (onClick != null) {
      ImageView chevron = new ImageView(ctx);
      chevron.setImageResource(R.drawable.refund_ic_arrow_right_small);
      chevron.setImageTintList(ColorStateList.valueOf(ui.muted));
      LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
      clp.leftMargin = ui.dp(6);
      row.addView(chevron, clp);
      row.setOnClickListener(v -> onClick.run());
    }
    return row;
  }

  static Map<String, CategoryStore.Category> loadCategoryMap(Context ctx) {
    try (Ledger ledger = new Ledger(ctx)) {
      return CategoryStore.byId(ledger.getReadableDatabase());
    } catch (Exception ignored) {
      return java.util.Collections.emptyMap();
    }
  }

  static Map<String, String> loadCategories(Context ctx) {
    LinkedHashMap<String, String> map = new LinkedHashMap<>();
    try (Ledger ledger = new Ledger(ctx)) {
      for (CategoryStore.Category cat :
          CategoryStore.list(ledger.getReadableDatabase(), "all")) {
        map.put(cat.id, cat.name);
      }
    } catch (Exception ignored) {
    }
    if (map.isEmpty()) {
      for (CategoryStore.Category cat : CategoryStore.list(null, "all")) {
        map.put(cat.id, cat.name);
      }
    }
    return map;
  }

  static Map<String, String> loadAccounts(Context ctx) {
    LinkedHashMap<String, String> map = new LinkedHashMap<>();
    try (Ledger ledger = new Ledger(ctx)) {
      map.putAll(BudgetStore.accountNames(ledger.getReadableDatabase()));
      // Exclude recycled accounts from new/edit active pickers: re-query active only.
      map.clear();
      try (Cursor c =
          ledger
              .getReadableDatabase()
              .rawQuery(
                  "SELECT id,name,account_group FROM asset_accounts ORDER BY sort_order, rowid",
                  null)) {
        while (c.moveToNext()) {
          String name = c.getString(1);
          String group = c.getString(2);
          map.put(c.getString(0), group == null || group.isEmpty() ? name : name + " · " + group);
        }
      }
    } catch (Exception ignored) {
    }
    return map;
  }

  static void showHelpDialog(Activity activity) {
    new MaterialAlertDialogBuilder(activity)
        .setTitle("预算与目标说明")
        .setMessage(
            "1. 方向与计算\n"
                + "• 支出预算：统计选定周期与范围内的支出（关联退款会按原账单范围冲减支出）。\n"
                + "• 收入目标：统计选定周期与范围内的收入。\n"
                + "• 结余目标：结余 = 收入 - 支出，目标金额允许设为负数。\n"
                + "• 汇率口径：预算统计与可用额度仅计入人民币账单。\n\n"
                + "2. 周期与进位\n"
                + "• 支持每月、每年、每周及自定义起止日期；进度条上的竖线标记表示当前时间进度。\n"
                + "• 开启「自动结转」后，复制到下个周期时会自动带入本期剩余/超支结转额度。\n\n"
                + "3. 额度转移与首页展示\n"
                + "• 仅可在同一周期、同方向且分类或账户范围不重叠的预算间转移，且仅对本期生效。\n"
                + "• 可在设置中开关「在应用首页显示」或「隐藏」，隐藏项可通过列表右上角开关查看。")
        .setPositiveButton("知道了", null)
        .show();
  }
}
