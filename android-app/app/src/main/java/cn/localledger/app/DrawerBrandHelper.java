package cn.localledger.app;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;

/** Editorial Songti (宋体) brand header shared by navigation drawers. */
final class DrawerBrandHelper {
  private static final String[] SONGTI_PATHS =
      new String[] {
        "/system/fonts/NotoSerifCJK-Regular.ttc",
        "/system/fonts/SourceHanSerifCN-Regular.otf",
        "/system/fonts/NotoSerifCJKsc-Regular.otf",
        "/system/fonts/DroidSerif-Regular.ttf"
      };

  private static Typeface cachedSongti;

  private DrawerBrandHelper() {}

  static Typeface songtiTypeface() {
    if (cachedSongti != null) return cachedSongti;
    Typeface base = Typeface.SERIF;
    for (String path : SONGTI_PATHS) {
      try {
        File f = new File(path);
        if (f.isFile() && f.canRead()) {
          base = Typeface.createFromFile(f);
          break;
        }
      } catch (Throwable ignored) {
      }
    }
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        cachedSongti = Typeface.create(base, 500, false);
      } else {
        cachedSongti = Typeface.create(base, Typeface.NORMAL);
      }
    } catch (Throwable ignored) {
      cachedSongti = Typeface.SERIF;
    }
    return cachedSongti;
  }

  static View createHeader(
      Context context,
      int accent,
      int text,
      int muted,
      boolean dark,
      TextView subtitleView) {
    float density = context.getResources().getDisplayMetrics().density;
    int dp2 = Math.round(2 * density);
    int dp10 = Math.round(10 * density);
    int dp12 = Math.round(12 * density);
    int dp14 = Math.round(14 * density);
    int dp16 = Math.round(16 * density);
    int dp22 = Math.round(22 * density);
    int dp24 = Math.round(24 * density);
    int dp40 = Math.round(40 * density);

    LinearLayout container = new LinearLayout(context);
    container.setOrientation(LinearLayout.VERTICAL);
    container.setPadding(dp24, dp40, dp24, dp12);

    LinearLayout titleRow = new LinearLayout(context);
    titleRow.setOrientation(LinearLayout.HORIZONTAL);
    titleRow.setGravity(Gravity.CENTER_VERTICAL);

    Typeface songti = songtiTypeface();

    TextView brand = new TextView(context);
    brand.setText("拾账");
    brand.setTextSize(30);
    brand.setTextColor(text);
    brand.setTypeface(songti);
    brand.setLetterSpacing(0.16f);
    brand.setIncludeFontPadding(false);
    titleRow.addView(brand);

    View verticalRule = new View(context);
    verticalRule.setBackgroundColor((muted & 0x00FFFFFF) | 0x44000000);
    LinearLayout.LayoutParams ruleLp = new LinearLayout.LayoutParams(Math.max(1, Math.round(density)), dp14);
    ruleLp.leftMargin = dp12;
    ruleLp.rightMargin = dp10;
    titleRow.addView(verticalRule, ruleLp);

    TextView colophon = new TextView(context);
    colophon.setText("本地手账");
    colophon.setTextSize(11);
    colophon.setTextColor((muted & 0x00FFFFFF) | 0xB8000000);
    colophon.setTypeface(songti);
    colophon.setLetterSpacing(0.14f);
    titleRow.addView(colophon);

    container.addView(titleRow);

    View accentBar = new View(context);
    GradientDrawable barBg = new GradientDrawable();
    barBg.setColor(accent);
    barBg.setCornerRadius(density);
    accentBar.setBackground(barBg);
    LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp22, dp2);
    barLp.topMargin = dp10;
    container.addView(accentBar, barLp);

    if (subtitleView != null) {
      subtitleView.setTextSize(13);
      subtitleView.setTextColor((muted & 0x00FFFFFF) | 0xCC000000);
      subtitleView.setPadding(0, dp10, 0, 0);
      container.addView(subtitleView);
    }

    View divider = new View(context);
    divider.setBackgroundColor(dark ? 0x1AFFFFFF : 0x14000000);
    LinearLayout.LayoutParams divLp =
        new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(density)));
    divLp.topMargin = dp16;
    container.addView(divider, divLp);

    return container;
  }
}
