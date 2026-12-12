package cn.localledger.app;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;

/** Bilingual brand header shared by the home and accounts drawers. */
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
      int text,
      int muted,
      boolean dark,
      TextView subtitleView) {
    float density = context.getResources().getDisplayMetrics().density;
    int dp10 = Math.round(10 * density);
    int dp12 = Math.round(12 * density);
    int dp16 = Math.round(16 * density);
    int dp24 = Math.round(24 * density);
    int dp40 = Math.round(40 * density);
    int dp48 = Math.round(48 * density);

    LinearLayout container = new LinearLayout(context);
    container.setOrientation(LinearLayout.VERTICAL);
    container.setPadding(dp24, dp40, dp24, dp12);

    LinearLayout titleRow = new LinearLayout(context);
    titleRow.setOrientation(LinearLayout.HORIZONTAL);
    titleRow.setGravity(Gravity.CENTER_VERTICAL);

    ImageView mark = new ImageView(context);
    mark.setImageResource(R.mipmap.ic_launcher);
    mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(dp48, dp48);
    markParams.setMarginEnd(dp12);
    titleRow.addView(mark, markParams);

    LinearLayout wordmark = new LinearLayout(context);
    wordmark.setOrientation(LinearLayout.VERTICAL);
    titleRow.addView(wordmark, new LinearLayout.LayoutParams(0, -2, 1));

    TextView brand = new TextView(context);
    brand.setText(R.string.brand_chinese);
    brand.setTextSize(26);
    brand.setTextColor(text);
    brand.setTypeface(songtiTypeface());
    brand.setLetterSpacing(0.08f);
    brand.setIncludeFontPadding(false);
    wordmark.addView(brand);

    TextView english = new TextView(context);
    english.setText(R.string.brand_english);
    english.setTextSize(13);
    english.setTextColor(muted);
    english.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    english.setSingleLine(true);
    english.setEllipsize(TextUtils.TruncateAt.END);
    wordmark.addView(english);

    container.addView(titleRow);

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
