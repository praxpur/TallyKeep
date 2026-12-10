package cn.localledger.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.view.WindowInsetsControllerCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.radiobutton.MaterialRadioButton;

/** Shared Material 3 segmented list styling for Settings and Backup/Import-Export screens. */
final class SettingsUi {
  final Activity activity;
  final boolean dark;
  final int background;
  final int surface;
  final int text;
  final int muted;
  final int accent;
  final int accentSoft;

  private SettingsUi(Activity activity) {
    this.activity = activity;
    this.dark = (activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
        == Configuration.UI_MODE_NIGHT_YES;
    this.background = Color.parseColor(dark ? "#101418" : "#F8F9FF");
    this.surface = Color.parseColor(dark ? "#191C20" : "#F2F3F9");
    this.text = Color.parseColor(dark ? "#E1E2E8" : "#191C20");
    this.muted = Color.parseColor(dark ? "#C3C7CF" : "#42474E");
    this.accent = Color.parseColor(dark ? "#A0CAFD" : "#35618E");
    this.accentSoft = Color.parseColor(dark ? "#184974" : "#D6E4F7");
  }

  static SettingsUi create(Activity activity) {
    return new SettingsUi(activity);
  }

  int dp(float n) {
    return Math.round(n * activity.getResources().getDisplayMetrics().density);
  }

  LinearLayout applyWindow() {
    Window window = activity.getWindow();
    if (window != null) {
      window.setStatusBarColor(background);
      window.setNavigationBarColor(background);
      WindowInsetsControllerCompat controller =
          new WindowInsetsControllerCompat(window, window.getDecorView());
      controller.setAppearanceLightStatusBars(!dark);
      controller.setAppearanceLightNavigationBars(!dark);
    }
    LinearLayout root = col();
    root.setBackgroundColor(background);
    SystemBars.apply(root);
    return root;
  }

  LinearLayout col() {
    LinearLayout l = new LinearLayout(activity);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  LinearLayout row() {
    LinearLayout l = new LinearLayout(activity);
    l.setOrientation(LinearLayout.HORIZONTAL);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  void pad(View v, int l, int t, int r, int b) {
    v.setPadding(dp(l), dp(t), dp(r), dp(b));
  }

  void gap(LinearLayout l, int height) {
    l.addView(new View(activity), new LinearLayout.LayoutParams(1, dp(height)));
  }

  TextView label(String s, int size, int color, boolean bold) {
    TextView t = new TextView(activity);
    t.setText(s);
    t.setTextSize(size);
    t.setTextColor(color);
    if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    t.setIncludeFontPadding(true);
    return t;
  }

  GradientDrawable shape(int color, float radiusDp) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radiusDp));
    return d;
  }

  /** mode: 0 = top (16/4), 1 = center (4/4), 2 = bottom (4/16), 3 = single (16/16). */
  GradientDrawable segmentedShape(int color, int mode) {
    float big = dp(16);
    float small = dp(4);
    float topR = (mode == 0 || mode == 3) ? big : small;
    float botR = (mode == 2 || mode == 3) ? big : small;
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadii(new float[]{topR, topR, topR, topR, botR, botR, botR, botR});
    return d;
  }

  GradientDrawable shape(int color, int radiusDp) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radiusDp));
    return d;
  }

  private int rippleColor(int baseColor) {
    return Color.argb(
        dark ? 48 : 34, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor));
  }

  Drawable segmentedRipple(int fillColor, int mode) {
    GradientDrawable content = segmentedShape(fillColor, mode);
    GradientDrawable mask = segmentedShape(Color.WHITE, mode);
    return new RippleDrawable(ColorStateList.valueOf(rippleColor(accent)), content, mask);
  }

  LinearLayout toolbar(String title, Runnable onBack) {
    LinearLayout bar = row();
    bar.setMinimumHeight(dp(56));
    ImageButton back = new ImageButton(activity);
    back.setImageResource(R.drawable.setting_ref_ic_action_back);
    back.setImageTintList(ColorStateList.valueOf(text));
    back.setScaleType(ImageView.ScaleType.CENTER);
    back.setBackground(
        new RippleDrawable(ColorStateList.valueOf(rippleColor(text)), null, null));
    back.setContentDescription("返回");
    back.setOnClickListener(v -> {
      if (onBack != null) onBack.run();
    });
    bar.addView(back, new LinearLayout.LayoutParams(dp(56), dp(56)));
    TextView heading = label(title, 18, text, false);
    heading.setGravity(Gravity.CENTER_VERTICAL);
    heading.setSingleLine(true);
    heading.setEllipsize(TextUtils.TruncateAt.END);
    heading.setPadding(dp(4), 0, dp(16), 0);
    bar.addView(heading, new LinearLayout.LayoutParams(0, dp(56), 1));
    return bar;
  }

  void setToolbarTitle(LinearLayout bar, String title) {
    if (bar != null && bar.getChildCount() > 1 && bar.getChildAt(1) instanceof TextView) {
      ((TextView) bar.getChildAt(1)).setText(title);
    }
  }

  TextView sectionTitle(String title) {
    TextView t = label(title, 14, accent, true);
    t.setSingleLine(true);
    t.setEllipsize(TextUtils.TruncateAt.END);
    pad(t, 8, 20, 8, 8);
    return t;
  }

  View segmentedAction(String title, String detail, int mode, Runnable click) {
    return segmentedAction(0, title, detail, mode, click);
  }

  View segmentedAction(int iconRes, String title, String detail, int mode, Runnable click) {
    LinearLayout r = row();
    r.setMinimumHeight(dp(56));
    pad(r, 16, 12, 14, 12);
    r.setBackground(click != null ? segmentedRipple(surface, mode) : segmentedShape(surface, mode));
    if (iconRes != 0) {
      ImageView icon = new ImageView(activity);
      icon.setImageResource(iconRes);
      icon.setImageTintList(ColorStateList.valueOf(text));
      LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(24), dp(24));
      ip.rightMargin = dp(16);
      r.addView(icon, ip);
    }
    LinearLayout c = col();
    c.addView(label(title, 16, text, iconRes == 0));
    if (detail != null && !detail.isEmpty()) {
      TextView sub = label(detail, 12, muted, false);
      pad(sub, 0, 2, 0, 0);
      c.addView(sub);
    }
    r.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
    ImageView chevron = new ImageView(activity);
    chevron.setImageResource(R.drawable.refund_ic_arrow_right_small);
    chevron.setImageTintList(ColorStateList.valueOf(muted));
    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(16), dp(16));
    clp.leftMargin = dp(8);
    r.addView(chevron, clp);
    if (click != null) r.setOnClickListener(v -> click.run());
    return r;
  }

  MaterialSwitch switchRow(
      LinearLayout parent, String title, String subtitle, boolean checked, int mode) {
    LinearLayout row = row();
    row.setMinimumHeight(dp(56));
    pad(row, 16, 12, 14, 12);
    row.setBackground(segmentedRipple(surface, mode));

    LinearLayout c = col();
    c.addView(label(title, 15, text, false));
    if (subtitle != null && !subtitle.isEmpty()) {
      TextView sub = label(subtitle, 12, muted, false);
      pad(sub, 0, 2, 0, 0);
      c.addView(sub);
    }
    row.addView(c, new LinearLayout.LayoutParams(0, -2, 1f));

    MaterialSwitch sw = new MaterialSwitch(activity);
    BudgetUiKit.styleSwitch(sw, this);
    sw.setChecked(checked);
    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
    slp.leftMargin = dp(12);
    row.addView(sw, slp);
    row.setOnClickListener(v -> sw.toggle());
    parent.addView(row);
    return sw;
  }

  LinearLayout radioGroup(
      String[] labels, String[] subLabels, int initialIndex, int[] selectedHolder) {
    LinearLayout group = col();
    MaterialRadioButton[] radios = new MaterialRadioButton[labels.length];
    ColorStateList tint = BudgetUiKit.checkTintList(this);
    int clampedInit = Math.max(0, Math.min(labels.length - 1, initialIndex));
    selectedHolder[0] = clampedInit;
    for (int i = 0; i < labels.length; i++) {
      final int idx = i;
      int mode = labels.length == 1 ? 3 : (i == 0 ? 0 : (i == labels.length - 1 ? 2 : 1));
      LinearLayout r = row();
      r.setMinimumHeight(dp(54));
      pad(r, 14, 10, 16, 10);
      r.setBackground(segmentedRipple(surface, mode));

      MaterialRadioButton rb = new MaterialRadioButton(activity);
      rb.setButtonTintList(tint);
      rb.setChecked(i == clampedInit);
      rb.setClickable(false);
      rb.setFocusable(false);
      radios[i] = rb;
      r.addView(rb, new LinearLayout.LayoutParams(-2, -2));

      LinearLayout c = col();
      pad(c, 8, 0, 0, 0);
      c.addView(label(labels[i], 15, text, false));
      if (subLabels != null && i < subLabels.length && subLabels[i] != null && !subLabels[i].isEmpty()) {
        TextView sub = label(subLabels[i], 12, muted, false);
        pad(sub, 0, 2, 0, 0);
        c.addView(sub);
      }
      r.addView(c, new LinearLayout.LayoutParams(0, -2, 1f));

      r.setOnClickListener(v -> {
        selectedHolder[0] = idx;
        for (int j = 0; j < radios.length; j++) {
          radios[j].setChecked(j == idx);
        }
      });
      group.addView(r);
      if (i < labels.length - 1) gap(group, 2);
    }
    return group;
  }

  MaterialButtonToggleGroup toggleGroup(String[] labels, int initialIndex, int[] selectedHolder) {
    MaterialButtonToggleGroup group = new MaterialButtonToggleGroup(activity);
    group.setSingleSelection(true);
    group.setSelectionRequired(true);
    int[] btnIds = new int[labels.length];
    int clampedInit = Math.max(0, Math.min(labels.length - 1, initialIndex));
    selectedHolder[0] = clampedInit;
    for (int i = 0; i < labels.length; i++) {
      btnIds[i] = View.generateViewId();
      MaterialButton btn =
          new MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
      btn.setId(btnIds[i]);
      btn.setText(labels[i]);
      btn.setTextSize(13);
      btn.setInsetTop(0);
      btn.setInsetBottom(0);
      btn.setMinimumWidth(0);
      btn.setPadding(dp(8), 0, dp(8), 0);
      btn.setMinimumHeight(dp(42));
      BudgetUiKit.styleToggleButton(btn, this);
      group.addView(btn, new LinearLayout.LayoutParams(0, dp(42), 1f));
    }
    group.check(btnIds[clampedInit]);
    group.addOnButtonCheckedListener((g, checkedId, isChecked) -> {
      if (!isChecked) return;
      for (int i = 0; i < btnIds.length; i++) {
        if (btnIds[i] == checkedId) {
          selectedHolder[0] = i;
          break;
        }
      }
    });
    return group;
  }

  MaterialButton primaryButton(String title, Runnable onClick) {
    MaterialButton btn = new MaterialButton(activity);
    btn.setText(title);
    btn.setTextSize(15);
    btn.setAllCaps(false);
    btn.setCornerRadius(dp(24));
    btn.setMinimumHeight(dp(50));
    btn.setBackgroundTintList(ColorStateList.valueOf(accent));
    btn.setTextColor(BudgetUiKit.onPrimaryColor(this));
    btn.setRippleColor(ColorStateList.valueOf(BudgetUiKit.softTint(accent, dark)));
    btn.setElevation(0f);
    if (onClick != null) btn.setOnClickListener(v -> onClick.run());
    return btn;
  }

  MaterialButton outlinedButton(String title, Runnable onClick) {
    MaterialButton btn =
        new MaterialButton(activity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
    btn.setText(title);
    btn.setTextSize(14);
    btn.setAllCaps(false);
    btn.setCornerRadius(dp(24));
    btn.setMinimumHeight(dp(46));
    BudgetUiKit.styleOutlinedButton(btn, this, accent, BudgetUiKit.outlineVariantColor(this));
    if (onClick != null) btn.setOnClickListener(v -> onClick.run());
    return btn;
  }

  LinearLayout infoCard(int iconRes, String title, String message) {
    LinearLayout card = row();
    card.setMinimumHeight(dp(56));
    pad(card, 16, 14, 16, 14);
    card.setBackground(segmentedShape(surface, 3));
    if (iconRes != 0) {
      int primaryContainer = dark ? 0xFF184974 : 0xFFD1E4FF;
      int onPrimaryContainer = dark ? 0xFFD1E4FF : 0xFF184974;
      ImageView badge = new ImageView(activity);
      badge.setImageResource(iconRes);
      badge.setImageTintList(ColorStateList.valueOf(onPrimaryContainer));
      badge.setBackground(shape(primaryContainer, 18));
      int bp = dp(8);
      badge.setPadding(bp, bp, bp, bp);
      LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(36), dp(36));
      blp.rightMargin = dp(14);
      card.addView(badge, blp);
    }
    LinearLayout c = col();
    if (title != null && !title.isEmpty()) {
      c.addView(label(title, 15, text, true));
      if (message != null && !message.isEmpty()) gap(c, 4);
    }
    if (message != null && !message.isEmpty()) {
      c.addView(label(message, 13, muted, false));
    }
    card.addView(c, new LinearLayout.LayoutParams(0, -2, 1f));
    return card;
  }

  void notice(String s) {
    new MaterialAlertDialogBuilder(activity).setMessage(s).setPositiveButton("知道了", null).show();
  }
}
