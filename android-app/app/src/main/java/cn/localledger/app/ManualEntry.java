package cn.localledger.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.core.widget.TextViewCompat;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

/** Manual entry, using the same bill format as imported and recognized records. */
public final class ManualEntry {
  private static final String PICKER_FRAGMENT_TAG = "manual_entry_image_picker";
  private static final int REQ_PICK_IMAGES = 4107;

  private ManualEntry() {}

  private static int dp(Activity a, int n) {
    return Math.round(n * a.getResources().getDisplayMetrics().density);
  }

  private static float dpf(Activity a, float n) {
    return n * a.getResources().getDisplayMetrics().density;
  }

  private static TextView text(Activity a, String s, int size) {
    TextView t = new TextView(a);
    t.setText(s);
    t.setTextSize(size);
    t.setGravity(Gravity.CENTER);
    return t;
  }

  public static void show(Activity a, Runnable changed) {
    if (a == null || a.isFinishing() || a.isDestroyed()) return;
    new Editor(a, changed).show();
  }

  /** 从应收应付页进入：直接落在应收（income）或应付（expenses）并预先勾选该状态。 */
  public static void showPre(Activity a, Runnable changed, boolean payable) {
    if (a == null || a.isFinishing() || a.isDestroyed()) return;
    Editor editor = new Editor(a, changed);
    editor.show();
    editor.selectedDirection = payable ? 0 : 1;
    editor.prePending = true;
    if (!editor.categoryAvailable(editor.selectedCategory)) {
      editor.selectedCategory = editor.firstAvailableCategory();
    }
    editor.refreshTabs();
    editor.setCategoryTitleText(editor.selectedCategoryName());
    editor.renderCategories();
    editor.refreshCategoryIcon();
  }

  /** Headless fragment attached to host Activity to receive photo picker results without changing Activity subclasses. */
  public static final class ImagePickerFragment extends Fragment {
    interface Callback {
      void onPicked(List<String> uris);
    }

    private Callback callback;

    void launch(Callback callback) {
      this.callback = callback;
      Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
          .addCategory(Intent.CATEGORY_OPENABLE)
          .setType("image/*")
          .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
      startActivityForResult(intent, REQ_PICK_IMAGES);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
      super.onActivityResult(requestCode, resultCode, data);
      if (requestCode != REQ_PICK_IMAGES) return;
      ArrayList<String> picked = new ArrayList<>();
      if (resultCode == Activity.RESULT_OK && data != null) {
        ClipData clip = data.getClipData();
        if (clip != null) {
          for (int i = 0; i < clip.getItemCount(); i++) {
            Uri uri = clip.getItemAt(i).getUri();
            if (uri != null) {
              persistReadPermission(uri);
              picked.add(uri.toString());
            }
          }
        } else if (data.getData() != null) {
          Uri uri = data.getData();
          persistReadPermission(uri);
          picked.add(uri.toString());
        }
      }
      if (callback != null) {
        callback.onPicked(picked);
      }
      if (getFragmentManager() != null) {
        try {
          getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
        } catch (Exception ignored) {
        }
      }
    }

    private void persistReadPermission(Uri uri) {
      Activity host = getActivity();
      if (host == null) return;
      try {
        host.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
      } catch (Exception ignored) {
      }
    }
  }

  /** Vector-accurate outline camera icon matching Xiaoxing's ic_camera drawable. */
  private static final class CameraIconDrawable extends Drawable {
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bodyPath = new Path();
    private final RectF tmpRect = new RectF();
    private int tintColor;

    CameraIconDrawable(int color) {
      this.tintColor = color;
      stroke.setStyle(Paint.Style.STROKE);
      stroke.setStrokeJoin(Paint.Join.ROUND);
      stroke.setStrokeCap(Paint.Cap.ROUND);
      stroke.setColor(color);
    }

    void setTintColor(int color) {
      this.tintColor = color;
      stroke.setColor(color);
      invalidateSelf();
    }

    @Override
    public void draw(Canvas canvas) {
      Rect b = getBounds();
      float size = Math.min(b.width(), b.height());
      if (size <= 0f) return;
      float s = size / 24f;
      float ox = b.left + (b.width() - size) / 2f;
      float oy = b.top + (b.height() - size) / 2f;

      stroke.setStrokeWidth(2.0f * s);
      bodyPath.reset();
      // Top bump + rounded camera body matching Material photo_camera outline
      bodyPath.moveTo(ox + 9.2f * s, oy + 3.2f * s);
      bodyPath.lineTo(ox + 14.8f * s, oy + 3.2f * s);
      bodyPath.lineTo(ox + 16.5f * s, oy + 5.2f * s);
      bodyPath.lineTo(ox + 19.8f * s, oy + 5.2f * s);
      bodyPath.quadTo(ox + 21.0f * s, oy + 5.2f * s, ox + 21.0f * s, oy + 6.4f * s);
      bodyPath.lineTo(ox + 21.0f * s, oy + 18.0f * s);
      bodyPath.quadTo(ox + 21.0f * s, oy + 19.2f * s, ox + 19.8f * s, oy + 19.2f * s);
      bodyPath.lineTo(ox + 4.2f * s, oy + 19.2f * s);
      bodyPath.quadTo(ox + 3.0f * s, oy + 19.2f * s, ox + 3.0f * s, oy + 18.0f * s);
      bodyPath.lineTo(ox + 3.0f * s, oy + 6.4f * s);
      bodyPath.quadTo(ox + 3.0f * s, oy + 5.2f * s, ox + 4.2f * s, oy + 5.2f * s);
      bodyPath.lineTo(ox + 7.5f * s, oy + 5.2f * s);
      bodyPath.close();
      canvas.drawPath(bodyPath, stroke);

      tmpRect.set(ox + 8.2f * s, oy + 8.4f * s, ox + 15.8f * s, oy + 16.0f * s);
      canvas.drawOval(tmpRect, stroke);
    }

    @Override
    public void setAlpha(int alpha) {
      stroke.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
      stroke.setColorFilter(colorFilter);
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
      return PixelFormat.TRANSLUCENT;
    }

    @Override
    public int getIntrinsicWidth() {
      return -1;
    }

    @Override
    public int getIntrinsicHeight() {
      return -1;
    }
  }

  private static final class Editor {
    final Activity a;
    final Runnable changed;
    final Calendar date = Calendar.getInstance();
    final ArrayList<String> ids = new ArrayList<>(),
        names = new ArrayList<>(),
        categoryDirections = new ArrayList<>(),
        iconKeys = new ArrayList<>();
    final ArrayList<CategoryStore.Category> loadedCategories = new ArrayList<>();
    LinearLayout layout, keys, quickCategories, tabs, accountRow, transferRow,
        remarkSuggestionsRow, chips, chips2;
    HorizontalScrollView chipsScroll, chips2Scroll;
    final ArrayList<TextView> tabTexts = new ArrayList<>();
    final ArrayList<View> tabIndicators = new ArrayList<>();
    TextView titleView, amount, currencyLabel, dateButton, timeButton, commonRemarkButton,
        categoryTitle, shopButton, tagButton, memberButton, locationButton,
        preferentialButton, feeButton, currencyButton, reimburseButton, preButton,
        accountLabel, accountButton, transferFrom, transferTo, transferNote, photoBadge;
    ImageView categoryIcon, accountIcon, transferFromIcon, transferToIcon, cameraIcon;
    EditText note, merchant;
    int selectedCategory = 0, selectedDirection = 0;
    String value = "", calculationOperator = "", selectedAccountId = "",
        transferFromId = "", transferToId = "", selectedMemberId = "",
        locationText = "", preferentialAmount = "", handlingFee = "",
        selectedCurrency = "";
    final ArrayList<String> selectedTags = new ArrayList<>();
    final ArrayList<String> selectedAttachments = new ArrayList<>();
    boolean reimbursePending = false;
    boolean prePending = false;
    BigDecimal calculationLeft;
    boolean replaceOnDigit = false;
    LinearLayout operatorColumn, templateList;
    TextView saveKey;
    Dialog dialog;
    androidx.appcompat.app.AlertDialog templatesDialog;

    Editor(Activity a, Runnable changed) {
      this.a = a;
      this.changed = changed;
      this.selectedCurrency = CurrencyStore.getBaseCurrency(a);
    }

    private boolean isDark() {
      return (a.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
          == Configuration.UI_MODE_NIGHT_YES;
    }

    private int ink() {
      return isDark() ? 0xFFE1E2E8 : 0xFF191C20;
    }

    private int muted() {
      return isDark() ? 0xFFC3C7CF : 0xFF42474E;
    }

    private int surfaceLow() {
      return isDark() ? 0xFF191C20 : 0xFFF2F3F9;
    }

    private int surfaceLowest() {
      return isDark() ? 0xFF1D2024 : 0xFFFFFFFF;
    }

    private int surface() {
      return isDark() ? 0xFF101418 : 0xFFF8F9FF;
    }

    private int surfaceHigh() {
      return isDark() ? 0xFF272A2F : 0xFFE6E8EE;
    }

    private int dividerColor() {
      return isDark() ? 0xFF2F3237 : 0xFFE5E5E5;
    }

    private int primaryColor() {
      return isDark() ? 0xFFA0CAFD : 0xFF35618E;
    }

    private int onPrimaryColor() {
      return isDark() ? 0xFF003258 : 0xFFFFFFFF;
    }

    private int primaryContainer() {
      return isDark() ? 0xFF184974 : 0xFFD1E4FF;
    }

    private int onPrimaryContainer() {
      return isDark() ? 0xFFD1E4FF : 0xFF001D35;
    }

    private int secondaryColor() {
      return isDark() ? 0xFFBAC8DB : 0xFF535F70;
    }

    private int onSecondaryColor() {
      return isDark() ? 0xFF253140 : 0xFFFFFFFF;
    }

    private int tertiaryContainer() {
      return isDark() ? 0xFF52405F : 0xFFF2DAFF;
    }

    private int onTertiaryContainer() {
      return isDark() ? 0xFFF2DAFF : 0xFF251432;
    }

    private int expenseRed() {
      return isDark() ? 0xFFFFB4AB : 0xFFBA1A1A;
    }

    private int incomeGreen() {
      return isDark() ? 0xFF5DD4B1 : 0xFF0D7A5F;
    }

    private int rippleTint() {
      return isDark() ? 0x26FFFFFF : 0x1A000000;
    }

    private GradientDrawable rounded(int color, int radius) {
      GradientDrawable d = new GradientDrawable();
      d.setColor(color);
      d.setCornerRadius(dp(a, radius));
      return d;
    }

    private Drawable pillRipple(int bgColor, int radiusDp) {
      return new RippleDrawable(
          ColorStateList.valueOf(rippleTint()),
          rounded(bgColor, radiusDp),
          null);
    }

    private Drawable selectableRipple(int radiusDp) {
      GradientDrawable mask = rounded(Color.WHITE, radiusDp);
      return new RippleDrawable(ColorStateList.valueOf(rippleTint()), null, mask);
    }

    private TextView button(String label, int size, int color, int bg, int radius) {
      TextView t = text(a, label, size);
      t.setTextColor(color);
      t.setBackground(pillRipple(bg, radius));
      return t;
    }

    private TextView chipView(String label, int color, int bg) {
      TextView t = text(a, label, 13);
      t.setTextColor(color);
      t.setSingleLine(true);
      t.setEllipsize(TextUtils.TruncateAt.END);
      t.setMinHeight(dp(a, 32));
      t.setPadding(dp(a, 12), 0, dp(a, 12), 0);
      t.setBackground(pillRipple(bg, 16));
      return t;
    }

    private View dividerLine() {
      View line = new View(a);
      line.setBackgroundColor(dividerColor());
      line.setLayoutParams(new LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT,
          Math.max(1, Math.round(dpf(a, 0.5f)))));
      return line;
    }

    private void icon(TextView view, int resource, int color) {
      Drawable d = ContextCompat.getDrawable(a, resource);
      if (d != null) {
        d = d.mutate();
        d.setTint(color);
        view.setCompoundDrawablesWithIntrinsicBounds(d, null, null, null);
      }
    }

    private String selectedCategoryId() {
      return (selectedCategory >= 0 && selectedCategory < ids.size()) ? ids.get(selectedCategory) : "other";
    }

    private String selectedCategoryName() {
      return (selectedCategory >= 0 && selectedCategory < names.size()) ? names.get(selectedCategory) : "其他";
    }

    private void setCategoryTitleText(String name) {
      if (categoryTitle == null) return;
      categoryTitle.setText(name);
      Drawable arrow = ContextCompat.getDrawable(a, R.drawable.refund_ic_arrow_right_small);
      if (arrow != null) {
        arrow = arrow.mutate();
        arrow.setTint(muted());
      }
      categoryTitle.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, arrow, null);
      categoryTitle.setCompoundDrawablePadding(dp(a, 2));
    }

    void show() {
      int fg = ink(), low = surfaceLow(), blue = primaryColor();
      loadCategories();

      layout = new LinearLayout(a);
      layout.setOrientation(LinearLayout.VERTICAL);
      layout.setBackgroundColor(surface());

      // App bar + tab bar on surfaceContainerLow (#F2F3F9 light / #191C20 dark)
      LinearLayout appBar = new LinearLayout(a);
      appBar.setOrientation(LinearLayout.VERTICAL);
      appBar.setBackgroundColor(low);

      LinearLayout toolbar = new LinearLayout(a);
      toolbar.setGravity(Gravity.CENTER_VERTICAL);
      ImageView back = new ImageView(a);
      back.setImageResource(R.drawable.manual_entry_back);
      back.setImageTintList(ColorStateList.valueOf(fg));
      back.setPadding(dp(a, 16), dp(a, 16), dp(a, 16), dp(a, 16));
      back.setBackground(selectableRipple(28));
      back.setContentDescription("返回");
      back.setOnClickListener(v -> dialog.dismiss());
      toolbar.addView(back, new LinearLayout.LayoutParams(dp(a, 56), dp(a, 56)));

      titleView = text(a, "", 19);
      titleView.setTextColor(fg);
      titleView.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
      titleView.setSingleLine(true);
      titleView.setEllipsize(TextUtils.TruncateAt.END);
      titleView.setCompoundDrawablePadding(dp(a, 4));
      Drawable down = ContextCompat.getDrawable(a, R.drawable.reference_ic_menu_down);
      if (down != null) {
        down = down.mutate();
        down.setTint(fg);
        titleView.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, down, null);
      }
      titleView.setBackground(selectableRipple(12));
      titleView.setPadding(dp(a, 4), 0, dp(a, 8), 0);
      titleView.setContentDescription("当前账本");
      refreshBookTitle();
      titleView.setOnClickListener(v -> BooksActivity.start(a));
      toolbar.addView(titleView, new LinearLayout.LayoutParams(-2, dp(a, 48)));
      toolbar.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));
      layout.getViewTreeObserver().addOnWindowFocusChangeListener(hasFocus -> {
        if (hasFocus) refreshBookTitle();
      });

      ImageView template = new ImageView(a);
      template.setImageResource(R.drawable.manual_entry_template);
      template.setImageTintList(ColorStateList.valueOf(fg));
      template.setPadding(dp(a, 12), dp(a, 16), dp(a, 12), dp(a, 16));
      template.setBackground(selectableRipple(24));
      template.setContentDescription("模板");
      template.setOnClickListener(v -> showTemplates());
      toolbar.addView(template, new LinearLayout.LayoutParams(dp(a, 48), dp(a, 56)));

      ImageView settings = new ImageView(a);
      settings.setImageResource(R.drawable.reference_ic_menu_setting);
      settings.setImageTintList(ColorStateList.valueOf(fg));
      settings.setPadding(dp(a, 12), dp(a, 16), dp(a, 12), dp(a, 16));
      settings.setBackground(selectableRipple(24));
      settings.setContentDescription("记账设置");
      settings.setOnClickListener(v -> ManualEntrySettings.show(a));
      toolbar.addView(settings, new LinearLayout.LayoutParams(dp(a, 48), dp(a, 56)));
      appBar.addView(toolbar);

      tabs = new LinearLayout(a);
      LinearLayout.LayoutParams tabBarParams = new LinearLayout.LayoutParams(-1, dp(a, 44));
      tabBarParams.topMargin = dp(a, -4);
      String[] tabLabels = {"支出", "收入", "转账", "借贷"};
      for (int i = 0; i < tabLabels.length; i++) {
        final int mode = i;
        LinearLayout column = new LinearLayout(a);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setBackground(selectableRipple(0));
        TextView tab = text(a, tabLabels[i], 14);
        tab.setTextColor(i == 0 ? blue : muted());
        tab.setTypeface(Typeface.DEFAULT, i == 0 ? Typeface.BOLD : Typeface.NORMAL);
        tabTexts.add(tab);
        column.addView(tab, new LinearLayout.LayoutParams(-1, dp(a, 41)));

        GradientDrawable indicatorBg = new GradientDrawable();
        indicatorBg.setColor(blue);
        float indRadius = dpf(a, 2f);
        indicatorBg.setCornerRadii(new float[]{indRadius, indRadius, indRadius, indRadius, 0, 0, 0, 0});
        View marker = new View(a);
        marker.setBackground(indicatorBg);
        marker.setVisibility(i == 0 ? View.VISIBLE : View.INVISIBLE);
        tabIndicators.add(marker);
        column.addView(marker, new LinearLayout.LayoutParams(dp(a, 24), dp(a, 3)));
        tabs.addView(column, new LinearLayout.LayoutParams(0, dp(a, 44), 1));
        column.setOnClickListener(v -> {
          if (mode == 3) {
            if (dialog != null) dialog.dismiss();
            LoansActivity.start(a);
            return;
          }
          selectedDirection = mode;
          if (mode != 2 && !categoryAvailable(selectedCategory)) {
            selectedCategory = firstAvailableCategory();
          }
          setCategoryTitleText(mode == 2 ? "账户互转" : selectedCategoryName());
          renderCategories();
          refreshTabs();
          refreshCategoryIcon();
        });
      }
      appBar.addView(tabs, tabBarParams);
      layout.addView(appBar);

      // Middle filled MaterialCardView on surfaceContainerLowest (#FFFFFF light / #1D2024 dark)
      MaterialCardView card = new MaterialCardView(a);
      card.setCardBackgroundColor(surfaceLowest());
      card.setRadius(dp(a, 16));
      card.setCardElevation(0);
      card.setStrokeWidth(0);
      card.setPreventCornerOverlap(false);

      ScrollView scroll = new ScrollView(a);
      scroll.setVerticalScrollBarEnabled(false);
      scroll.setFillViewport(false);
      LinearLayout content = new LinearLayout(a);
      content.setOrientation(LinearLayout.VERTICAL);
      content.setPadding(0, 0, 0, dp(a, 8));
      scroll.addView(content);
      card.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
      layout.addView(card, new LinearLayout.LayoutParams(-1, 0, 1));

      // Top category + amount row (68dp height, detail_create_fragment.xml:11-79)
      LinearLayout top = new LinearLayout(a);
      top.setGravity(Gravity.CENTER_VERTICAL);
      top.setBaselineAligned(false);
      LinearLayout typeBox = new LinearLayout(a);
      typeBox.setOrientation(LinearLayout.HORIZONTAL);
      typeBox.setGravity(Gravity.CENTER_VERTICAL);
      typeBox.setPadding(dp(a, 16), 0, dp(a, 12), 0);
      typeBox.setBackground(selectableRipple(12));
      typeBox.setOnClickListener(v -> {
        if (selectedDirection != 2) chooseCategory();
      });

      categoryIcon = new ImageView(a);
      categoryIcon.setPadding(dp(a, 5), dp(a, 5), dp(a, 5), dp(a, 5));
      typeBox.addView(categoryIcon, new LinearLayout.LayoutParams(dp(a, 28), dp(a, 28)));
      refreshCategoryIcon();

      categoryTitle = text(a, "", 20);
      categoryTitle.setTextColor(fg);
      categoryTitle.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
      categoryTitle.setMaxWidth(dp(a, 160));
      categoryTitle.setMaxLines(1);
      categoryTitle.setEllipsize(TextUtils.TruncateAt.END);
      LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-2, -2);
      titleParams.leftMargin = dp(a, 8);
      typeBox.addView(categoryTitle, titleParams);

      LinearLayout.LayoutParams typeBoxParams = new LinearLayout.LayoutParams(-2, dp(a, 60));
      typeBoxParams.topMargin = dp(a, 4);
      typeBoxParams.bottomMargin = dp(a, 4);
      top.addView(typeBox, typeBoxParams);

      LinearLayout amountBox = new LinearLayout(a);
      amountBox.setOrientation(LinearLayout.VERTICAL);
      amountBox.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
      amountBox.setPadding(dp(a, 8), 0, dp(a, 16), 0);

      amount = text(a, "0.00", 24);
      amount.setTypeface(ResourcesCompat.getFont(a, R.font.manual_entry_number_light));
      amount.setTextColor(expenseRed());
      amount.setMaxLines(1);
      amount.setEllipsize(TextUtils.TruncateAt.END);
      amount.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
      TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
          amount, 8, 24, 1, TypedValue.COMPLEX_UNIT_SP);
      amountBox.addView(amount, new LinearLayout.LayoutParams(-1, -2));

      currencyLabel = text(a, "", 10);
      currencyLabel.setTextColor(muted());
      currencyLabel.setGravity(Gravity.END);
      currencyLabel.setSingleLine(true);
      currencyLabel.setVisibility(View.GONE);
      amountBox.addView(currencyLabel, new LinearLayout.LayoutParams(-2, -2));

      LinearLayout.LayoutParams amountBoxParams = new LinearLayout.LayoutParams(0, dp(a, 60), 1);
      amountBoxParams.topMargin = dp(a, 4);
      amountBoxParams.bottomMargin = dp(a, 4);
      top.addView(amountBox, amountBoxParams);
      content.addView(top, new LinearLayout.LayoutParams(-1, dp(a, 68)));

      // 4x3 Text-Only Category Pill Grid
      quickCategories = new LinearLayout(a);
      quickCategories.setOrientation(LinearLayout.VERTICAL);
      LinearLayout.LayoutParams quickParams = new LinearLayout.LayoutParams(-1, -2);
      quickParams.topMargin = dp(a, 8);
      content.addView(quickCategories, quickParams);
      renderCategories();

      // Single-direction account row
      accountRow = new LinearLayout(a);
      accountRow.setGravity(Gravity.CENTER_VERTICAL);
      accountRow.setMinimumHeight(dp(a, 54));
      accountRow.setPadding(0, 0, dp(a, 16), 0);
      accountRow.setBackground(selectableRipple(0));
      accountLabel = text(a, "付款账户", 14);
      accountLabel.setTextColor(fg);
      accountLabel.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
      accountLabel.setPadding(dp(a, 16), dp(a, 16), dp(a, 16), dp(a, 16));
      accountLabel.setSingleLine(true);
      accountRow.addView(accountLabel, new LinearLayout.LayoutParams(-2, -2));

      LinearLayout accountRight = new LinearLayout(a);
      accountRight.setOrientation(LinearLayout.HORIZONTAL);
      accountRight.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
      accountIcon = new ImageView(a);
      LinearLayout.LayoutParams accIconParams = new LinearLayout.LayoutParams(dp(a, 24), dp(a, 24));
      accIconParams.rightMargin = dp(a, 6);
      accountIcon.setVisibility(View.GONE);
      accountRight.addView(accountIcon, accIconParams);

      accountButton = text(a, "不关联账户", 14);
      accountButton.setTextColor(fg);
      accountButton.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
      accountButton.setSingleLine(true);
      accountButton.setEllipsize(TextUtils.TruncateAt.END);
      accountRight.addView(accountButton, new LinearLayout.LayoutParams(-2, -2));

      LinearLayout.LayoutParams accRightParams = new LinearLayout.LayoutParams(0, -2, 1);
      accRightParams.leftMargin = dp(a, 16);
      accountRow.addView(accountRight, accRightParams);
      accountRow.setOnClickListener(v -> chooseAccount());
      LinearLayout.LayoutParams accRowParams = new LinearLayout.LayoutParams(-1, -2);
      accRowParams.topMargin = dp(a, 12);
      content.addView(accountRow, accRowParams);

      // Transfer account row (layout_account2)
      transferRow = new LinearLayout(a);
      transferRow.setOrientation(LinearLayout.VERTICAL);
      LinearLayout pair = new LinearLayout(a);
      pair.setGravity(Gravity.CENTER_VERTICAL);
      pair.setMinimumHeight(dp(a, 54));

      LinearLayout fromBox = new LinearLayout(a);
      fromBox.setOrientation(LinearLayout.HORIZONTAL);
      fromBox.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
      fromBox.setPadding(dp(a, 16), dp(a, 14), dp(a, 8), dp(a, 14));
      fromBox.setBackground(selectableRipple(0));
      transferFromIcon = new ImageView(a);
      LinearLayout.LayoutParams fromIconParams = new LinearLayout.LayoutParams(dp(a, 24), dp(a, 24));
      fromIconParams.rightMargin = dp(a, 6);
      transferFromIcon.setVisibility(View.GONE);
      fromBox.addView(transferFromIcon, fromIconParams);
      transferFrom = text(a, "选择转出账户", 14);
      transferFrom.setTextColor(fg);
      transferFrom.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
      transferFrom.setSingleLine(true);
      transferFrom.setEllipsize(TextUtils.TruncateAt.END);
      fromBox.addView(transferFrom, new LinearLayout.LayoutParams(-2, -2));
      fromBox.setOnClickListener(v -> chooseTransferAccount(true));
      pair.addView(fromBox, new LinearLayout.LayoutParams(0, -2, 1));

      ImageView swap = new ImageView(a);
      swap.setImageResource(R.drawable.budget_ic_swap_arrow);
      swap.setImageTintList(ColorStateList.valueOf(muted()));
      swap.setPadding(dp(a, 8), dp(a, 8), dp(a, 8), dp(a, 8));
      swap.setBackground(selectableRipple(20));
      swap.setContentDescription("交换账户");
      swap.setOnClickListener(v -> {
        String old = transferFromId;
        transferFromId = transferToId;
        transferToId = old;
        refreshTransferAccounts();
      });
      pair.addView(swap, new LinearLayout.LayoutParams(dp(a, 40), dp(a, 40)));

      LinearLayout toBox = new LinearLayout(a);
      toBox.setOrientation(LinearLayout.HORIZONTAL);
      toBox.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
      toBox.setPadding(dp(a, 8), dp(a, 14), dp(a, 16), dp(a, 14));
      toBox.setBackground(selectableRipple(0));
      transferToIcon = new ImageView(a);
      LinearLayout.LayoutParams toIconParams = new LinearLayout.LayoutParams(dp(a, 24), dp(a, 24));
      toIconParams.rightMargin = dp(a, 6);
      transferToIcon.setVisibility(View.GONE);
      toBox.addView(transferToIcon, toIconParams);
      transferTo = text(a, "选择转入账户", 14);
      transferTo.setTextColor(fg);
      transferTo.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
      transferTo.setSingleLine(true);
      transferTo.setEllipsize(TextUtils.TruncateAt.END);
      toBox.addView(transferTo, new LinearLayout.LayoutParams(-2, -2));
      toBox.setOnClickListener(v -> chooseTransferAccount(false));
      pair.addView(toBox, new LinearLayout.LayoutParams(0, -2, 1));
      transferRow.addView(pair);

      transferNote = text(a, "仅支持人民币普通账户同额互转，不含手续费", 11);
      transferNote.setTextColor(muted());
      transferNote.setGravity(Gravity.START);
      transferNote.setPadding(dp(a, 16), 0, dp(a, 16), dp(a, 8));
      transferRow.addView(transferNote);
      transferRow.setVisibility(View.GONE);
      LinearLayout.LayoutParams transferRowParams = new LinearLayout.LayoutParams(-1, -2);
      transferRowParams.topMargin = dp(a, 16);
      content.addView(transferRow, transferRowParams);

      // Divider above remark row (0.5dp, #E5E5E5 light / #2F3237 dark)
      content.addView(dividerLine());

      // Remark row + 54dp high camera button with photo count badge
      LinearLayout remarkRow = new LinearLayout(a);
      remarkRow.setOrientation(LinearLayout.HORIZONTAL);
      remarkRow.setGravity(Gravity.CENTER_VERTICAL);

      note = new EditText(a);
      note.setSingleLine(true);
      note.setTextSize(14);
      note.setTextColor(fg);
      note.setHint("备注...");
      note.setHintTextColor(muted());
      note.setBackgroundColor(Color.TRANSPARENT);
      note.setMinHeight(dp(a, 54));
      note.setPadding(dp(a, 16), dp(a, 14), 0, dp(a, 14));
      remarkRow.addView(note, new LinearLayout.LayoutParams(0, -2, 1));

      FrameLayout cameraBox = new FrameLayout(a);
      cameraBox.setBackground(selectableRipple(0));
      cameraIcon = new ImageView(a);
      cameraIcon.setImageDrawable(new CameraIconDrawable(muted()));
      cameraIcon.setPadding(dp(a, 16), dp(a, 15), dp(a, 16), dp(a, 15));
      cameraIcon.setContentDescription("添加照片");
      cameraBox.addView(cameraIcon, new FrameLayout.LayoutParams(dp(a, 56), dp(a, 54)));

      photoBadge = new TextView(a);
      photoBadge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9);
      photoBadge.setTextColor(onSecondaryColor());
      photoBadge.setGravity(Gravity.CENTER);
      photoBadge.setBackground(rounded(secondaryColor(), 8));
      photoBadge.setVisibility(View.GONE);
      FrameLayout.LayoutParams badgeParams = new FrameLayout.LayoutParams(dp(a, 16), dp(a, 16));
      badgeParams.gravity = Gravity.TOP | Gravity.END;
      badgeParams.topMargin = dp(a, 10);
      badgeParams.rightMargin = dp(a, 10);
      cameraBox.addView(photoBadge, badgeParams);
      cameraBox.setOnClickListener(v -> onCameraClicked());
      remarkRow.addView(cameraBox, new LinearLayout.LayoutParams(dp(a, 56), dp(a, 54)));
      content.addView(remarkRow);

      // Divider below remark row (0.5dp)
      content.addView(dividerLine());

      HorizontalScrollView suggestScroll = new HorizontalScrollView(a);
      suggestScroll.setHorizontalScrollBarEnabled(false);
      remarkSuggestionsRow = new LinearLayout(a);
      remarkSuggestionsRow.setPadding(dp(a, 16), dp(a, 8), dp(a, 16), 0);
      suggestScroll.addView(remarkSuggestionsRow);
      suggestScroll.setVisibility(View.GONE);
      content.addView(suggestScroll);
      wireRemarkSuggestions(suggestScroll);

      merchant = new EditText(a);
      merchant.setSingleLine(true);

      // Action chip rows (chips + chips2, 32dp height, 13sp, 8dp gap)
      chipsScroll = new HorizontalScrollView(a);
      chipsScroll.setHorizontalScrollBarEnabled(false);
      chipsScroll.setClipToPadding(false);
      chipsScroll.setPadding(dp(a, 16), 0, dp(a, 16), 0);
      chips = new LinearLayout(a);
      chips.setOrientation(LinearLayout.HORIZONTAL);
      chipsScroll.addView(chips);
      LinearLayout.LayoutParams chipsScrollParams = new LinearLayout.LayoutParams(-1, -2);
      chipsScrollParams.topMargin = dp(a, 12);
      content.addView(chipsScroll, chipsScrollParams);

      chips2Scroll = new HorizontalScrollView(a);
      chips2Scroll.setHorizontalScrollBarEnabled(false);
      chips2Scroll.setClipToPadding(false);
      chips2Scroll.setPadding(dp(a, 16), 0, dp(a, 16), 0);
      chips2 = new LinearLayout(a);
      chips2.setOrientation(LinearLayout.HORIZONTAL);
      chips2Scroll.addView(chips2);
      LinearLayout.LayoutParams chips2ScrollParams = new LinearLayout.LayoutParams(-1, -2);
      chips2ScrollParams.topMargin = dp(a, 8);
      content.addView(chips2Scroll, chips2ScrollParams);

      int chipBg = surfaceHigh();
      int chipFg = muted();
      dateButton = chipView("", chipFg, chipBg);
      updateDate();
      dateButton.setOnClickListener(v -> new DatePickerDialog(a, (p, y, m, d) -> {
        date.set(Calendar.DAY_OF_MONTH, 1);
        date.set(Calendar.YEAR, y);
        date.set(Calendar.MONTH, m);
        date.set(Calendar.DAY_OF_MONTH, d);
        updateDate();
      }, date.get(Calendar.YEAR), date.get(Calendar.MONTH), date.get(Calendar.DAY_OF_MONTH)).show());

      timeButton = chipView(new SimpleDateFormat("HH:mm", Locale.CHINA).format(date.getTime()), chipFg, chipBg);
      timeButton.setOnClickListener(v -> new android.app.TimePickerDialog(a, (picker, h, m) -> {
        date.set(Calendar.HOUR_OF_DAY, h);
        date.set(Calendar.MINUTE, m);
        timeButton.setText(String.format(Locale.CHINA, "%02d:%02d", h, m));
      }, date.get(Calendar.HOUR_OF_DAY), date.get(Calendar.MINUTE), true).show());

      commonRemarkButton = chipView("常用备注", chipFg, chipBg);
      commonRemarkButton.setOnClickListener(v -> CommonRemarks.choose(a, note));

      shopButton = chipView("无商家", chipFg, chipBg);
      shopButton.setOnClickListener(v -> {
        EditText input = new EditText(a);
        input.setSingleLine(true);
        input.setText(merchant.getText());
        input.setSelection(input.length());
        new MaterialAlertDialogBuilder(a)
            .setTitle("商户")
            .setView(input)
            .setPositiveButton("确定", (d, w) -> {
              merchant.setText(input.getText().toString());
              refreshShop();
              refreshExtraChips();
            })
            .setNegativeButton("取消", null)
            .show();
      });

      tagButton = chipView("无标签", chipFg, chipBg);
      tagButton.setOnClickListener(v -> TagStore.choose(a, selectedTags, tags -> {
        selectedTags.clear();
        if (tags != null) selectedTags.addAll(tags);
        refreshExtraChips();
      }));

      memberButton = chipView("成员", chipFg, chipBg);
      memberButton.setOnClickListener(v -> MemberStore.choose(a, selectedMemberId, id -> {
        selectedMemberId = id == null ? "" : id;
        refreshExtraChips();
      }));

      locationButton = chipView("地点", chipFg, chipBg);
      locationButton.setOnClickListener(v -> BillExtras.showLocationDialog(a, locationText, loc -> {
        locationText = loc == null ? "" : loc;
        refreshExtraChips();
      }));

      preferentialButton = chipView("优惠", chipFg, chipBg);
      preferentialButton.setOnClickListener(v -> BillExtras.showPreferentialDialog(a, preferentialAmount, val -> {
        preferentialAmount = val == null ? "" : val;
        refreshExtraChips();
      }));

      feeButton = chipView("手续费", chipFg, chipBg);
      feeButton.setOnClickListener(v -> BillExtras.showHandlingFeeDialog(a, handlingFee, val -> {
        handlingFee = val == null ? "" : val;
        refreshExtraChips();
      }));

      currencyButton = chipView("币种", chipFg, chipBg);
      currencyButton.setOnClickListener(v -> chooseCurrency());

      reimburseButton = chipView("待报销", chipFg, chipBg);
      reimburseButton.setOnClickListener(v -> {
        reimbursePending = !reimbursePending;
        refreshExtraChips();
      });

      preButton = chipView("应付款", chipFg, chipBg);
      preButton.setOnClickListener(v -> {
        prePending = !prePending;
        refreshExtraChips();
      });

      rebuildChipRows();
      refreshExtraChips();
      refreshShop();

      // Numeric Keyboard (widget_keyboard.xml)
      keys = new LinearLayout(a);
      keys.setOrientation(LinearLayout.HORIZONTAL);
      keys.setPadding(0, dp(a, 8), 0, dp(a, 8));
      keys.setBackgroundColor(surface());
      keys.setBaselineAligned(false);

      LinearLayout digits = new LinearLayout(a);
      digits.setOrientation(LinearLayout.VERTICAL);
      digits.setPadding(dp(a, 8), 0, dp(a, 8), 0);
      Typeface numberFont = ResourcesCompat.getFont(a, R.font.manual_entry_number);
      String[][] rows = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"计算", "0", "."}};
      for (String[] row : rows) {
        LinearLayout line = new LinearLayout(a);
        line.setOrientation(LinearLayout.HORIZONTAL);
        for (int c = 0; c < row.length; c++) {
          String key = row[c];
          boolean calc = "计算".equals(key);
          TextView b = text(a, calc ? "" : key, 20);
          b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
          b.setTextColor(fg);
          b.setBackground(keyBackground(low, 30));
          if (!calc && numberFont != null) {
            b.setTypeface(numberFont);
          }
          if (calc) {
            setCenteredKeyIcon(b, R.drawable.manual_entry_calculate, fg);
            b.setContentDescription("计算器");
          }
          LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, -1, 1);
          if (c == 1) {
            bp.leftMargin = dp(a, 8);
            bp.rightMargin = dp(a, 8);
          }
          line.addView(b, bp);
          b.setOnClickListener(v -> {
            if (calc) toggleCalculator();
            else press(key);
          });
        }
        digits.addView(line, new LinearLayout.LayoutParams(-1, 0, 1));
      }
      keys.addView(digits, new LinearLayout.LayoutParams(0, -1, 1));

      operatorColumn = new LinearLayout(a);
      operatorColumn.setOrientation(LinearLayout.VERTICAL);
      operatorColumn.setVisibility(View.GONE);
      String[] operators = {"+", "−", "×", "÷"};
      for (String op : operators) {
        TextView b = text(a, op, 20);
        b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        b.setTextColor(fg);
        b.setBackground(keyBackground(low, 30));
        operatorColumn.addView(b, new LinearLayout.LayoutParams(-1, 0, 1));
        b.setOnClickListener(v -> operator(op));
      }
      LinearLayout.LayoutParams opColParams = new LinearLayout.LayoutParams(dp(a, 48), -1);
      opColParams.rightMargin = dp(a, 8);
      keys.addView(operatorColumn, opColParams);

      LinearLayout right = new LinearLayout(a);
      right.setOrientation(LinearLayout.VERTICAL);

      // Backspace key (tertiaryContainer)
      TextView clearKey = text(a, "", 16);
      clearKey.setBackground(keyBackground(tertiaryContainer(), 30));
      setCenteredKeyIcon(clearKey, R.drawable.manual_entry_backspace, onTertiaryContainer());
      clearKey.setContentDescription("删除");
      clearKey.setOnClickListener(v -> press("⌫"));
      clearKey.setOnLongClickListener(v -> {
        resetCalculation();
        press("清空");
        return true;
      });
      right.addView(clearKey, new LinearLayout.LayoutParams(-1, 0, 1));

      // "再记" key (primaryContainer + onPrimaryContainer, 30dp pill)
      TextView againKey = text(a, "再记", 14);
      againKey.setTextColor(onPrimaryContainer());
      againKey.setBackground(keyBackground(primaryContainer(), 30));
      againKey.setOnClickListener(v -> press("保存并继续"));
      right.addView(againKey, new LinearLayout.LayoutParams(-1, 0, 1));

      // "保存" key (primaryContainer + onPrimaryContainer, 16dp rounded rect, weight=2)
      saveKey = text(a, "保存", 16);
      saveKey.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
      saveKey.setTextColor(onPrimaryContainer());
      saveKey.setBackground(keyBackground(primaryContainer(), 16));
      saveKey.setOnClickListener(v -> {
        if (operatorColumn.getVisibility() == View.VISIBLE) {
          if (finishCalculation()) toggleCalculator();
        } else {
          press("保存");
        }
      });
      right.addView(saveKey, new LinearLayout.LayoutParams(-1, 0, 2));

      LinearLayout.LayoutParams rightColParams = new LinearLayout.LayoutParams(dp(a, 68), -1);
      rightColParams.rightMargin = dp(a, 8);
      keys.addView(right, rightColParams);

      View navSpacer = new View(a);
      navSpacer.setBackgroundColor(surface());

      layout.addView(keys, new LinearLayout.LayoutParams(-1, dp(a, 240)));
      layout.addView(navSpacer, new LinearLayout.LayoutParams(-1, 0));

      ViewCompat.setOnApplyWindowInsetsListener(layout, (view, insets) -> {
        Insets bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
        Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
        int bottom = Math.max(bars.bottom, ime.bottom);
        appBar.setPadding(bars.left, bars.top, bars.right, 0);
        ViewGroup.LayoutParams cardParams = card.getLayoutParams();
        if (cardParams instanceof LinearLayout.LayoutParams) {
          ((LinearLayout.LayoutParams) cardParams).leftMargin = bars.left;
          ((LinearLayout.LayoutParams) cardParams).rightMargin = bars.right;
        }
        keys.setPadding(bars.left, dp(a, 8), bars.right, dp(a, 8));
        ViewGroup.LayoutParams navParams = navSpacer.getLayoutParams();
        if (navParams != null && navParams.height != bottom) {
          navParams.height = bottom;
          navSpacer.setLayoutParams(navParams);
        }
        return insets;
      });
      ViewCompat.requestApplyInsets(layout);

      dialog = new Dialog(a, R.style.AppTheme);
      dialog.setContentView(layout);
      dialog.setOnShowListener(v -> {
        Window w = dialog.getWindow();
        if (w != null) {
          w.setBackgroundDrawableResource(android.R.color.transparent);
          w.setLayout(-1, -1);
          w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
          w.setStatusBarColor(surfaceLow());
          w.setNavigationBarColor(surface());
          WindowInsetsControllerCompat controller =
              new WindowInsetsControllerCompat(w, w.getDecorView());
          controller.setAppearanceLightStatusBars(!isDark());
          controller.setAppearanceLightNavigationBars(!isDark());
        }
      });
      if (a.isFinishing() || a.isDestroyed()) return;
      dialog.show();
      setCategoryTitleText(selectedCategoryName());
    }

    private Drawable keyBackground(int color, int radiusDp) {
      InsetDrawable inset = new InsetDrawable(rounded(color, radiusDp), 0, dp(a, 4), 0, dp(a, 4));
      InsetDrawable mask = new InsetDrawable(rounded(Color.WHITE, radiusDp), 0, dp(a, 4), 0, dp(a, 4));
      return new RippleDrawable(ColorStateList.valueOf(rippleTint()), inset, mask);
    }

    private void setCenteredKeyIcon(TextView view, int resId, int tint) {
      Drawable d = ContextCompat.getDrawable(a, resId);
      if (d == null) return;
      d = d.mutate();
      d.setTint(tint);
      int size = dp(a, 24);
      d.setBounds(0, 0, size, size);
      view.setCompoundDrawables(null, d, null, null);
      view.setCompoundDrawablePadding(0);
      view.setPadding(0, dp(a, 14), 0, 0);
    }

    private void rebuildChipRows() {
      if (chips == null || chips2 == null) return;
      chips.removeAllViews();
      chips2.removeAllViews();
      ArrayList<TextView> visible = new ArrayList<>();
      for (String action : ActionBarOrder.getOrderedActions(a)) {
        if (!ActionBarOrder.isEnabled(a, action)) continue;
        if (ActionBarOrder.ACTION_DATE.equals(action)) visible.add(dateButton);
        else if (ActionBarOrder.ACTION_TIME.equals(action)) visible.add(timeButton);
        else if (ActionBarOrder.ACTION_COMMON_REMARK.equals(action)) visible.add(commonRemarkButton);
        else if (ActionBarOrder.ACTION_MERCHANT.equals(action) && selectedDirection != 2) visible.add(shopButton);
        else if (ActionBarOrder.ACTION_TAG.equals(action)) visible.add(tagButton);
        else if (ActionBarOrder.ACTION_MEMBER.equals(action)) visible.add(memberButton);
        else if (ActionBarOrder.ACTION_LOCATION.equals(action)) visible.add(locationButton);
        else if (ActionBarOrder.ACTION_FEE.equals(action)) visible.add(feeButton);
        else if (ActionBarOrder.ACTION_PREFERENTIAL.equals(action) && selectedDirection != 2) visible.add(preferentialButton);
      }
      if (selectedDirection != 2) visible.add(currencyButton);
      if (selectedDirection != 2) visible.add(preButton);
      if (selectedDirection == 0) visible.add(reimburseButton);

      int firstRowLimit = 5;
      for (int i = 0; i < visible.size(); i++) {
        TextView item = visible.get(i);
        if (item.getParent() instanceof ViewGroup) {
          ((ViewGroup) item.getParent()).removeView(item);
        }
        item.setVisibility(View.VISIBLE);
        boolean rowTwo = i >= firstRowLimit;
        LinearLayout target = rowTwo ? chips2 : chips;
        chip(target, item, target.getChildCount() > 0);
      }
      if (chips2Scroll != null) {
        chips2Scroll.setVisibility(chips2.getChildCount() > 0 ? View.VISIBLE : View.GONE);
      }
    }

    void refreshPhotoBadge() {
      if (photoBadge == null) return;
      if (selectedAttachments.isEmpty()) {
        photoBadge.setVisibility(View.GONE);
      } else {
        photoBadge.setText(String.valueOf(selectedAttachments.size()));
        photoBadge.setVisibility(View.VISIBLE);
      }
    }

    void onCameraClicked() {
      if (selectedAttachments.isEmpty()) {
        launchImagePicker();
        return;
      }
      showAttachmentsDialog();
    }

    private void launchImagePicker() {
      if (a.isFinishing() || a.isDestroyed()) return;
      try {
        FragmentManager fm = a.getFragmentManager();
        Fragment existing = fm.findFragmentByTag(PICKER_FRAGMENT_TAG);
        if (existing != null) {
          fm.beginTransaction().remove(existing).commitAllowingStateLoss();
        }
        ImagePickerFragment picker = new ImagePickerFragment();
        fm.beginTransaction().add(picker, PICKER_FRAGMENT_TAG).commitAllowingStateLoss();
        fm.executePendingTransactions();
        picker.launch(uris -> {
          if (uris != null && !uris.isEmpty()) {
            for (String u : uris) {
              if (selectedAttachments.size() >= 20) break;
              if (!selectedAttachments.contains(u)) {
                selectedAttachments.add(u);
              }
            }
            refreshPhotoBadge();
          }
        });
      } catch (Exception e) {
        Toast.makeText(a, "无法打开图片选择器", Toast.LENGTH_SHORT).show();
      }
    }

    private void showAttachmentsDialog() {
      LinearLayout body = new LinearLayout(a);
      body.setOrientation(LinearLayout.VERTICAL);
      body.setPadding(dp(a, 20), dp(a, 8), dp(a, 20), 0);
      final androidx.appcompat.app.AlertDialog[] holder = new androidx.appcompat.app.AlertDialog[1];

      Runnable[] render = new Runnable[1];
      render[0] = () -> {
        body.removeAllViews();
        if (selectedAttachments.isEmpty()) {
          TextView empty = text(a, "暂无图片附件", 14);
          empty.setTextColor(muted());
          empty.setPadding(0, dp(a, 12), 0, dp(a, 12));
          body.addView(empty);
          return;
        }
        for (int i = 0; i < selectedAttachments.size(); i++) {
          final int index = i;
          final String uriStr = selectedAttachments.get(i);
          LinearLayout row = new LinearLayout(a);
          row.setOrientation(LinearLayout.HORIZONTAL);
          row.setGravity(Gravity.CENTER_VERTICAL);
          row.setMinimumHeight(dp(a, 44));

          TextView label = text(a, "图片附件 " + (i + 1), 14);
          label.setTextColor(ink());
          label.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
          label.setSingleLine(true);
          label.setEllipsize(TextUtils.TruncateAt.END);
          label.setOnClickListener(v -> {
            try {
              Uri target = Uri.parse(uriStr);
              a.startActivity(new Intent(Intent.ACTION_VIEW)
                  .setDataAndType(target, "image/*")
                  .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            } catch (Exception ex) {
              Toast.makeText(a, "无法预览该图片", Toast.LENGTH_SHORT).show();
            }
          });
          row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));

          TextView remove = chipView("移除", expenseRed(), surfaceHigh());
          remove.setOnClickListener(v -> {
            selectedAttachments.remove(index);
            refreshPhotoBadge();
            if (selectedAttachments.isEmpty() && holder[0] != null) {
              holder[0].dismiss();
            } else {
              render[0].run();
            }
          });
          row.addView(remove, new LinearLayout.LayoutParams(-2, dp(a, 32)));
          body.addView(row);
        }
      };
      render[0].run();

      ScrollView scroll = new ScrollView(a);
      scroll.addView(body);
      holder[0] = new MaterialAlertDialogBuilder(a)
          .setTitle("照片附件 (" + selectedAttachments.size() + ")")
          .setView(scroll)
          .setNeutralButton("添加图片", (d, w) -> launchImagePicker())
          .setNegativeButton("清空", (d, w) -> {
            selectedAttachments.clear();
            refreshPhotoBadge();
          })
          .setPositiveButton("确定", null)
          .create();
      holder[0].show();
    }

    void refreshCategoryIcon() {
      if (categoryIcon == null) return;
      boolean transfer = selectedDirection == 2, incoming = selectedDirection == 1, dark = isDark();
      String iconKey = (selectedCategory >= 0 && selectedCategory < iconKeys.size())
          ? iconKeys.get(selectedCategory) : "other";
      String name = (selectedCategory >= 0 && selectedCategory < names.size())
          ? names.get(selectedCategory) : "其他";
      categoryIcon.setImageResource(transfer
          ? R.drawable.category_ref_ic_type_transfer
          : ReferenceCategoryIcon.resource(iconKey, name, incoming));
      int tint = transfer
          ? muted()
          : (incoming ? (dark ? 0xFF4DDAC8 : 0xFF006A60) : (dark ? 0xFFF2B8B5 : 0xFFB3261E));
      int bg = transfer
          ? (dark ? 0xFF32353A : 0xFFDFE2EB)
          : (incoming ? (dark ? 0xFF005049 : 0xFFD6EEEB) : (dark ? 0xFF8C1D18 : 0xFFF9DEDC));
      categoryIcon.setImageTintList(ColorStateList.valueOf(tint));
      categoryIcon.setBackground(rounded(bg, 14));
      categoryIcon.setContentDescription(transfer ? "账户互转" : name);
    }

    private int resolveAccountIconRes(SQLiteDatabase db, String icon, String accountGroup) {
      int res = AccountOverviewController.accountIconResource(icon);
      if (res != 0) return res;
      AccountTypes.Spec spec = AccountTypes.resolveByName(db, accountGroup);
      res = AccountOverviewController.accountIconResource(spec.iconKey);
      return res != 0 ? res : R.drawable.account_choice_ic_account_cash;
    }

    void chooseAccount() {
      ArrayList<String> accountIds = new ArrayList<>(), labels = new ArrayList<>();
      accountIds.add("");
      labels.add("不关联账户");
      try (Ledger db = new Ledger(a);
          Cursor c = db.getReadableDatabase().rawQuery(
              "SELECT id,name,account_group FROM asset_accounts ORDER BY sort_order,rowid", null)) {
        while (c.moveToNext()) {
          accountIds.add(c.getString(0));
          labels.add(c.getString(1) + " · " + c.getString(2));
        }
      }
      new MaterialAlertDialogBuilder(a)
          .setTitle(selectedDirection == 0 ? "选择付款账户" : "选择收款账户")
          .setSingleChoiceItems(
              labels.toArray(new String[0]),
              Math.max(0, accountIds.indexOf(selectedAccountId)),
              (d, index) -> {
                selectedAccountId = accountIds.get(index);
                refreshAccount();
                d.dismiss();
              })
          .setNegativeButton("取消", null)
          .show();
    }

    void refreshAccount() {
      if (accountButton == null) return;
      if (selectedAccountId.isEmpty()) {
        if (accountIcon != null) accountIcon.setVisibility(View.GONE);
        accountButton.setText("不关联账户");
        return;
      }
      try (Ledger db = new Ledger(a);
          Cursor c = db.getReadableDatabase().rawQuery(
              "SELECT name,icon,account_group FROM asset_accounts WHERE id=?",
              new String[]{selectedAccountId})) {
        if (c.moveToFirst()) {
          if (accountIcon != null) {
            accountIcon.setImageResource(
                resolveAccountIconRes(db.getReadableDatabase(), c.getString(1), c.getString(2)));
            accountIcon.setVisibility(View.VISIBLE);
          }
          accountButton.setText(c.getString(0));
          return;
        }
      }
      selectedAccountId = "";
      if (accountIcon != null) accountIcon.setVisibility(View.GONE);
      accountButton.setText("不关联账户");
      Toast.makeText(a, "模板中的账户不存在，请重新选择", Toast.LENGTH_LONG).show();
    }

    void chooseTransferAccount(boolean from) {
      ArrayList<String> accountIds = new ArrayList<>(), labels = new ArrayList<>();
      try (Ledger ledger = new Ledger(a)) {
        SQLiteDatabase db = ledger.getWritableDatabase();
        AccountProfiles.ensure(db);
        try (Cursor c = db.rawQuery(
            "SELECT a.id,a.name,a.account_group FROM asset_accounts a "
                + "JOIN account_profiles p ON p.account_id=a.id "
                + "WHERE p.account_type=? AND p.currency=? ORDER BY a.sort_order,a.rowid",
            new String[]{"normal", "CNY"})) {
          while (c.moveToNext()) {
            accountIds.add(c.getString(0));
            labels.add(c.getString(1) + " · " + c.getString(2));
          }
        }
      }
      if (accountIds.isEmpty()) {
        Toast.makeText(a, "请先在账户编辑中将普通账户币种设置为人民币", Toast.LENGTH_LONG).show();
        return;
      }
      new MaterialAlertDialogBuilder(a)
          .setTitle(from ? "选择转出账户" : "选择转入账户")
          .setItems(labels.toArray(new String[0]), (d, index) -> {
            if (from) transferFromId = accountIds.get(index);
            else transferToId = accountIds.get(index);
            refreshTransferAccounts();
          })
          .setNegativeButton("取消", null)
          .show();
    }

    void refreshTransferAccounts() {
      if (transferFrom == null || transferTo == null) return;
      applyTransferAccountSide(transferFromId, "选择转出账户", transferFrom, transferFromIcon);
      applyTransferAccountSide(transferToId, "选择转入账户", transferTo, transferToIcon);
    }

    private void applyTransferAccountSide(String id, String fallback, TextView labelView, ImageView iconView) {
      if (id.isEmpty()) {
        if (iconView != null) iconView.setVisibility(View.GONE);
        labelView.setText(fallback);
        return;
      }
      try (Ledger ledger = new Ledger(a);
          Cursor c = ledger.getReadableDatabase().rawQuery(
              "SELECT name,icon,account_group FROM asset_accounts WHERE id=?", new String[]{id})) {
        if (c.moveToFirst()) {
          if (iconView != null) {
            iconView.setImageResource(
                resolveAccountIconRes(ledger.getReadableDatabase(), c.getString(1), c.getString(2)));
            iconView.setVisibility(View.VISIBLE);
          }
          labelView.setText(c.getString(0));
          return;
        }
      }
      if (iconView != null) iconView.setVisibility(View.GONE);
      labelView.setText("账户不存在，请重新选择");
    }

    String transferAccountName(String id, String fallback) {
      if (id.isEmpty()) return fallback;
      try (Ledger ledger = new Ledger(a);
          Cursor c = ledger.getReadableDatabase().rawQuery(
              "SELECT name FROM asset_accounts WHERE id=?", new String[]{id})) {
        if (c.moveToFirst()) return c.getString(0);
      }
      return "账户不存在，请重新选择";
    }

    void refreshBookTitle() {
      if (titleView == null) return;
      try (Ledger db = new Ledger(a)) {
        titleView.setText(BookStore.getActiveBook(a, db.getReadableDatabase()).name);
      } catch (Exception e) {
        titleView.setText(BookStore.DEFAULT_BOOK_NAME);
      }
    }

    void refreshExtraChips() {
      int fg = muted(), chipBg = surfaceHigh(), activeBg = primaryContainer(), activeFg = onPrimaryContainer();
      if (tagButton != null) {
        tagButton.setText(selectedTags.isEmpty() ? "无标签" : "标签(" + selectedTags.size() + ")");
        tagButton.setBackground(pillRipple(selectedTags.isEmpty() ? chipBg : activeBg, 16));
        tagButton.setTextColor(selectedTags.isEmpty() ? fg : activeFg);
      }
      if (memberButton != null) {
        String label = "成员";
        if (!selectedMemberId.isEmpty()) {
          try (Ledger db = new Ledger(a)) {
            MemberStore.Member m = MemberStore.findById(db.getReadableDatabase(), selectedMemberId);
            label = m != null ? m.name : "成员";
          }
        }
        memberButton.setText(label);
        memberButton.setBackground(pillRipple(selectedMemberId.isEmpty() ? chipBg : activeBg, 16));
        memberButton.setTextColor(selectedMemberId.isEmpty() ? fg : activeFg);
      }
      if (locationButton != null) {
        locationButton.setText(locationText.isEmpty()
            ? "地点"
            : (locationText.length() > 8 ? locationText.substring(0, 8) + "…" : locationText));
        locationButton.setBackground(pillRipple(locationText.isEmpty() ? chipBg : activeBg, 16));
        locationButton.setTextColor(locationText.isEmpty() ? fg : activeFg);
      }
      if (preferentialButton != null) {
        preferentialButton.setText(preferentialAmount.isEmpty() ? "优惠" : "优惠 ¥" + preferentialAmount);
        preferentialButton.setBackground(pillRipple(preferentialAmount.isEmpty() ? chipBg : activeBg, 16));
        preferentialButton.setTextColor(preferentialAmount.isEmpty() ? fg : activeFg);
      }
      if (feeButton != null) {
        feeButton.setText(handlingFee.isEmpty() ? "手续费" : "手续费 ¥" + handlingFee);
        feeButton.setBackground(pillRipple(handlingFee.isEmpty() ? chipBg : activeBg, 16));
        feeButton.setTextColor(handlingFee.isEmpty() ? fg : activeFg);
      }
      if (currencyButton != null) {
        String base = CurrencyStore.getBaseCurrency(a);
        if (selectedCurrency == null || selectedCurrency.isEmpty()) selectedCurrency = base;
        boolean nonBase = !selectedCurrency.equals(base);
        currencyButton.setText("币种 " + selectedCurrency);
        currencyButton.setBackground(pillRipple(nonBase ? activeBg : chipBg, 16));
        currencyButton.setTextColor(nonBase ? activeFg : fg);
        if (currencyLabel != null) {
          currencyLabel.setText(selectedCurrency);
          currencyLabel.setVisibility(nonBase && selectedDirection != 2 ? View.VISIBLE : View.GONE);
        }
      }
      if (reimburseButton != null) {
        reimburseButton.setText(reimbursePending ? "✓ 待报销" : "待报销");
        reimburseButton.setBackground(pillRipple(reimbursePending ? activeBg : chipBg, 16));
        reimburseButton.setTextColor(reimbursePending ? activeFg : fg);
      }
      if (preButton != null) {
        boolean income = selectedDirection == 1;
        String pendingText = income ? "应收款" : "应付款";
        String settledText = income ? "已收款" : "已付款";
        preButton.setText(prePending ? pendingText : settledText);
        preButton.setBackground(pillRipple(prePending ? activeBg : chipBg, 16));
        preButton.setTextColor(prePending ? activeFg : fg);
      }
    }

    void chooseCurrency() {
      List<CurrencyStore.Currency> list;
      try (Ledger db = new Ledger(a)) {
        list = CurrencyStore.list(db.getWritableDatabase(), true);
      }
      if (list.isEmpty()) {
        Toast.makeText(a, "暂无可用币种", Toast.LENGTH_SHORT).show();
        return;
      }
      String[] labels = new String[list.size()];
      int checked = -1;
      for (int i = 0; i < list.size(); i++) {
        CurrencyStore.Currency c = list.get(i);
        labels[i] = c.code + " · " + c.name + " (" + c.symbol + ")";
        if (c.code.equals(selectedCurrency)) checked = i;
      }
      new MaterialAlertDialogBuilder(a)
          .setTitle("选择币种")
          .setSingleChoiceItems(labels, checked, (d, index) -> {
            selectedCurrency = list.get(index).code;
            refreshExtraChips();
            d.dismiss();
          })
          .setNeutralButton("管理币种", (d, w) -> {
            if (dialog != null) dialog.dismiss();
            CurrenciesActivity.start(a);
          })
          .setNegativeButton("取消", null)
          .show();
    }

    void wireRemarkSuggestions(HorizontalScrollView suggestScroll) {
      Runnable update = () -> {
        if (remarkSuggestionsRow == null || note == null) return;
        if (!RemarkHistoryHelper.isHistorySuggestEnabled(a)) {
          suggestScroll.setVisibility(View.GONE);
          return;
        }
        String prefix = note.getText() == null ? "" : note.getText().toString().trim();
        if (prefix.isEmpty() && !RemarkHistoryHelper.isAutoShowOnFocus(a)) {
          suggestScroll.setVisibility(View.GONE);
          return;
        }
        List<String> items;
        try (Ledger db = new Ledger(a)) {
          items = RemarkHistoryHelper.querySuggestions(
              db.getReadableDatabase(), prefix, RemarkHistoryHelper.getMaxSuggestions(a));
        } catch (Exception e) {
          suggestScroll.setVisibility(View.GONE);
          return;
        }
        remarkSuggestionsRow.removeAllViews();
        if (items.isEmpty()) {
          suggestScroll.setVisibility(View.GONE);
          return;
        }
        int fg = muted(), bg = surfaceHigh();
        for (int i = 0; i < items.size(); i++) {
          String s = items.get(i);
          TextView item = chipView(s, fg, bg);
          item.setOnClickListener(v -> {
            note.setText(s);
            note.setSelection(s.length());
            suggestScroll.setVisibility(View.GONE);
          });
          chip(remarkSuggestionsRow, item, i > 0);
        }
        suggestScroll.setVisibility(View.VISIBLE);
      };
      note.setOnFocusChangeListener((v, hasFocus) -> {
        if (hasFocus) update.run();
        else suggestScroll.setVisibility(View.GONE);
      });
      note.addTextChangedListener(new android.text.TextWatcher() {
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
        @Override public void afterTextChanged(android.text.Editable s) {
          if (note.hasFocus()) update.run();
        }
      });
    }

    void refreshShop() {
      if (shopButton == null) return;
      String name = merchant.getText().toString().trim();
      boolean hasShop = !name.isEmpty();
      shopButton.setText(hasShop ? name : "无商家");
      shopButton.setBackground(pillRipple(hasShop ? primaryContainer() : surfaceHigh(), 16));
      shopButton.setTextColor(hasShop ? onPrimaryContainer() : muted());
    }

    void resetCalculation() {
      calculationLeft = null;
      calculationOperator = "";
      replaceOnDigit = false;
      if (operatorColumn != null) operatorColumn.setVisibility(View.GONE);
      if (saveKey != null) saveKey.setText("保存");
    }

    void chip(LinearLayout parent, TextView view, boolean addLeftGap) {
      LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(a, 32));
      if (addLeftGap) p.leftMargin = dp(a, 8);
      view.setMinHeight(dp(a, 32));
      view.setPadding(dp(a, 12), 0, dp(a, 12), 0);
      parent.addView(view, p);
    }

    void refreshTabs() {
      if (accountLabel != null) accountLabel.setText(selectedDirection == 0 ? "付款账户" : "收款账户");
      if (accountRow != null) accountRow.setVisibility(selectedDirection == 2 ? View.GONE : View.VISIBLE);
      if (transferRow != null) transferRow.setVisibility(selectedDirection == 2 ? View.VISIBLE : View.GONE);
      rebuildChipRows();
      refreshExtraChips();
      int blue = primaryColor(), idle = muted();
      for (int i = 0; i < tabTexts.size(); i++) {
        boolean active = i == selectedDirection;
        tabTexts.get(i).setTextColor(active ? blue : idle);
        tabTexts.get(i).setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        tabIndicators.get(i).setVisibility(active ? View.VISIBLE : View.INVISIBLE);
      }
      amount.setTextColor(selectedDirection == 2
          ? ink()
          : (selectedDirection == 0 ? expenseRed() : incomeGreen()));
    }

    boolean categoryAvailable(int index) {
      if (index < 0 || index >= categoryDirections.size()) return false;
      String kind = categoryDirections.get(index);
      return kind.isEmpty() || "all".equals(kind)
          || kind.equals(selectedDirection == 0 ? "expenses" : "income");
    }

    ArrayList<Integer> visibleCategories() {
      ArrayList<Integer> visible = new ArrayList<>();
      for (int i = 0; i < ids.size(); i++) if (categoryAvailable(i)) visible.add(i);
      return visible;
    }

    int firstAvailableCategory() {
      for (int i = 0; i < ids.size(); i++) if (categoryAvailable(i)) return i;
      return 0;
    }

    List<CategoryStore.Category> visibleCategoryObjects() {
      ArrayList<CategoryStore.Category> visible = new ArrayList<>();
      String dir = selectedDirection == 1 ? "income" : "expenses";
      for (CategoryStore.Category cat : loadedCategories) {
        if (cat.matchesDirection(dir)) visible.add(cat);
      }
      return visible;
    }

    void chooseCategory() {
      List<CategoryStore.Category> available = visibleCategoryObjects();
      final androidx.appcompat.app.AlertDialog[] holder = new androidx.appcompat.app.AlertDialog[1];
      View pager = CategoryPicker.createCategoryPager(
          a, available, selectedCategoryId(), selectedDirection == 1, 4, 3, cat -> {
            int idx = ids.indexOf(cat.id);
            if (idx >= 0) {
              selectedCategory = idx;
              setCategoryTitleText(selectedCategoryName());
              renderCategories();
              refreshCategoryIcon();
            }
            if (holder[0] != null) holder[0].dismiss();
          });
      LinearLayout box = new LinearLayout(a);
      box.setOrientation(LinearLayout.VERTICAL);
      box.setPadding(dp(a, 12), dp(a, 8), dp(a, 12), 0);
      box.addView(pager);
      holder[0] = new MaterialAlertDialogBuilder(a)
          .setTitle("选择分类")
          .setView(box)
          .setNeutralButton("自定义分类", (d, w) -> {
            dialog.dismiss();
            SettingsActivity.start(a, SettingsActivity.PAGE_CATEGORIES);
          })
          .setNegativeButton("取消", null)
          .create();
      if (!a.isFinishing() && !a.isDestroyed()) holder[0].show();
    }

    void renderCategories() {
      if (quickCategories == null) return;
      quickCategories.removeAllViews();
      if (selectedDirection == 2) {
        LinearLayout transferRowGrid = new LinearLayout(a);
        transferRowGrid.setOrientation(LinearLayout.HORIZONTAL);
        transferRowGrid.setPadding(dp(a, 16), 0, dp(a, 16), 0);
        TextView pill = text(a, "账户互转", 13);
        pill.setTextColor(onPrimaryColor());
        pill.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pill.setSingleLine(true);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        pill.setBackground(pillRipple(primaryColor(), 18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(a, 34), 1);
        transferRowGrid.addView(pill, lp);
        for (int s = 1; s < 4; s++) {
          LinearLayout.LayoutParams spacer = new LinearLayout.LayoutParams(0, dp(a, 34), 1);
          spacer.leftMargin = dp(a, 8);
          transferRowGrid.addView(new View(a), spacer);
        }
        quickCategories.addView(transferRowGrid, new LinearLayout.LayoutParams(-1, -2));
        return;
      }
      List<CategoryStore.Category> available = visibleCategoryObjects();
      View pager = CategoryPicker.createPillCategoryPager(
          a, available, selectedCategoryId(), 4, 3, cat -> {
            int idx = ids.indexOf(cat.id);
            if (idx >= 0) {
              selectedCategory = idx;
              setCategoryTitleText(selectedCategoryName());
              refreshCategoryIcon();
            }
          });
      quickCategories.addView(pager, new LinearLayout.LayoutParams(-1, -2));
    }

    void toggleCalculator() {
      if (operatorColumn.getVisibility() == View.VISIBLE) {
        if (!finishCalculation()) return;
        operatorColumn.setVisibility(View.GONE);
        saveKey.setText("保存");
      } else {
        operatorColumn.setVisibility(View.VISIBLE);
        saveKey.setText("=");
      }
    }

    void operator(String op) {
      try {
        if (value.isEmpty()) throw new IllegalArgumentException("请先输入金额");
        if (!calculationOperator.isEmpty() && !replaceOnDigit) {
          if (!finishCalculation()) return;
        }
        calculationLeft = new BigDecimal(value);
        calculationOperator = op;
        replaceOnDigit = true;
      } catch (Exception e) {
        Toast.makeText(a, "请先输入金额", Toast.LENGTH_SHORT).show();
      }
    }

    boolean finishCalculation() {
      if (calculationOperator.isEmpty()) return true;
      if (replaceOnDigit) {
        Toast.makeText(a, "请输入运算金额", Toast.LENGTH_SHORT).show();
        return false;
      }
      try {
        BigDecimal right = new BigDecimal(value), result;
        switch (calculationOperator) {
          case "+": result = calculationLeft.add(right); break;
          case "−": result = calculationLeft.subtract(right); break;
          case "×": result = calculationLeft.multiply(right); break;
          case "÷":
            if (right.signum() == 0) throw new IllegalArgumentException("除数不能为零");
            result = calculationLeft.divide(right, 2, RoundingMode.HALF_UP);
            break;
          default: throw new IllegalArgumentException("未知运算");
        }
        if (result.signum() < 0) throw new IllegalArgumentException("金额不能为负数");
        if (result.scale() > 2) result = result.setScale(2, RoundingMode.HALF_UP);
        String rendered = result.stripTrailingZeros().toPlainString();
        if (rendered.length() > 12) throw new IllegalArgumentException("金额过大");
        value = rendered;
        calculationLeft = null;
        calculationOperator = "";
        replaceOnDigit = false;
        amount.setText(value);
        return true;
      } catch (Exception e) {
        Toast.makeText(a, e.getMessage() == null ? "计算失败" : e.getMessage(), Toast.LENGTH_SHORT).show();
        return false;
      }
    }

    void updateDate() {
      String weekday = new SimpleDateFormat("E", Locale.CHINA).format(date.getTime());
      dateButton.setText(android.text.format.DateUtils.isToday(date.getTimeInMillis())
          ? "今天 " + weekday
          : new SimpleDateFormat("M月d日 E", Locale.CHINA).format(date.getTime()));
    }

    void loadCategories() {
      ids.clear();
      names.clear();
      categoryDirections.clear();
      iconKeys.clear();
      loadedCategories.clear();
      try (Ledger db = new Ledger(a)) {
        for (CategoryStore.Category cat : CategoryStore.list(db.getReadableDatabase(), "all")) {
          loadedCategories.add(cat);
          ids.add(cat.id);
          names.add(cat.name);
          categoryDirections.add(cat.direction);
          iconKeys.add(cat.iconKey);
        }
      }
      selectedCategory = firstAvailableCategory();
    }

    void press(String key) {
      if (key.equals("保存") || key.equals("保存并继续")) {
        if (!finishCalculation()) return;
        save(key.equals("保存并继续"));
        return;
      }
      if (replaceOnDigit && key.equals("⌫")) {
        calculationOperator = "";
        calculationLeft = null;
        replaceOnDigit = false;
        return;
      }
      if (replaceOnDigit && !key.equals("⌫")) {
        value = "";
        replaceOnDigit = false;
      }
      if (key.equals("清空")) {
        value = "";
      } else if (key.equals("⌫")) {
        if (!value.isEmpty()) value = value.substring(0, value.length() - 1);
      } else if (key.equals(".")) {
        if (!value.contains(".")) value = value.isEmpty() ? "0." : value + ".";
      } else {
        String next = value + key;
        int dot = next.indexOf('.');
        if (next.length() <= 12 && (dot < 0 || next.length() - dot - 1 <= 2)) value = next;
      }
      amount.setText(value.isEmpty() ? "0.00" : value);
    }

    void save(boolean again) {
      try {
        if (selectedDirection != 2 && !categoryAvailable(selectedCategory)) {
          throw new IllegalArgumentException("请为当前收支类型选择分类");
        }
        BigDecimal n = new BigDecimal(value);
        if (n.signum() <= 0 || n.scale() > 2) {
          throw new IllegalArgumentException("请输入大于零的金额");
        }
        JSONObject b = new JSONObject();
        b.put("billId", UUID.randomUUID().toString());
        b.put("transactionTime", date.getTimeInMillis());
        b.put("amount", n);
        b.put("remarks", note.getText().toString().trim());
        b.put("isDuplicate", false);
        b.put("bookId", BookStore.getActiveBookId(a));
        BillExtras.setTagIds(b, selectedTags);
        BillExtras.setMemberId(b, selectedMemberId);
        BillExtras.setLocation(b, locationText);
        BillExtras.setHandlingFee(b, handlingFee);
        BillExtras.setImageAttachments(b, selectedAttachments);
        if (selectedDirection == 2) {
          if (transferFromId.isEmpty() || transferToId.isEmpty() || transferFromId.equals(transferToId)) {
            throw new IllegalArgumentException("请选择两个不同的人民币普通账户");
          }
          b.put("transactionType", "transfer");
          b.put("category", "transfer");
          b.put("type", "manual_transfer");
          b.put("transferKind", "account_transfer");
          b.put("currency", "CNY");
          b.put("fromAccountId", transferFromId);
          b.put("toAccountId", transferToId);
          b.put("accountPostingVersion", 2);
        } else {
          String currencyCode = (selectedCurrency == null || selectedCurrency.isEmpty())
              ? CurrencyStore.getBaseCurrency(a) : selectedCurrency;
          b.put("transactionType", selectedDirection == 0 ? "expenses" : "income");
          b.put("category", selectedCategoryId());
          b.put("merchant_name", merchant.getText().toString().trim());
          b.put("type", "manual_bill");
          b.put("currency", currencyCode);
          BillExtras.setPreferentialAmount(b, preferentialAmount);
          if (selectedDirection == 0 && reimbursePending) {
            b.put("reimburseStatus", ReimbursementStore.STATUS_PENDING);
          }
          if (!selectedAccountId.isEmpty()) {
            b.put("accountId", selectedAccountId);
            b.put("accountPostingVersion", 1);
          }
        }
        final boolean toPre = prePending && selectedDirection != 2;
        try (Ledger db = new Ledger(a)) {
          if (toPre) {
            PreStore.insert(db.getWritableDatabase(), b);
          } else {
            db.insertManualBill(b);
          }
        }
        if (toPre && !again) {
          Toast.makeText(
                  a,
                  selectedDirection == 1 ? "已保存至【应收款】" : "已保存至【应付款】",
                  Toast.LENGTH_SHORT)
              .show();
        }
      } catch (Exception e) {
        Toast.makeText(a, "保存失败：" + (value.isEmpty() ? "请输入金额" : e.getMessage()), Toast.LENGTH_LONG).show();
        return;
      }
      if (again) {
        resetCalculation();
        selectedTags.clear();
        selectedMemberId = "";
        locationText = "";
        preferentialAmount = "";
        handlingFee = "";
        reimbursePending = false;
        prePending = false;
        selectedAttachments.clear();
        refreshPhotoBadge();
        selectedCurrency = CurrencyStore.getBaseCurrency(a);
        refreshExtraChips();
        if (ManualEntrySettings.reset(a, "amount")) {
          value = "";
          amount.setText("0.00");
        }
        if (ManualEntrySettings.reset(a, "remarks")) note.setText("");
        if (ManualEntrySettings.reset(a, "merchant")) {
          merchant.setText("");
          refreshShop();
        }
        if (ManualEntrySettings.reset(a, "category")) {
          selectedCategory = firstAvailableCategory();
          setCategoryTitleText(selectedDirection == 2 ? "账户互转" : selectedCategoryName());
          renderCategories();
          refreshCategoryIcon();
        }
        if (ManualEntrySettings.reset(a, "accounts")) {
          selectedAccountId = "";
          transferFromId = "";
          transferToId = "";
          refreshAccount();
          refreshTransferAccounts();
        }
        if (ManualEntrySettings.reset(a, "datetime")) {
          date.setTimeInMillis(System.currentTimeMillis());
          updateDate();
          timeButton.setText(new SimpleDateFormat("HH:mm", Locale.CHINA).format(date.getTime()));
        }
        Toast.makeText(a, "已保存", Toast.LENGTH_SHORT).show();
      } else {
        dialog.dismiss();
      }
      try {
        changed.run();
      } catch (Exception e) {
        Toast.makeText(a, "账单已保存，页面刷新失败", Toast.LENGTH_LONG).show();
      }
    }

    JSONObject currentTemplate() throws JSONException {
      if (value.length() > 12) throw new JSONException("模板金额超过记账键盘范围，请先调整金额");
      if (selectedDirection == 2 && !transferFromId.isEmpty() && transferFromId.equals(transferToId)) {
        throw new JSONException("转入和转出账户不能相同");
      }
      JSONObject t = new JSONObject();
      t.put("direction", selectedDirection);
      t.put("category", selectedCategoryId());
      t.put("amount", value);
      t.put("merchant", merchant.getText().toString());
      t.put("note", note.getText().toString());
      t.put("accountId", selectedAccountId);
      t.put("currency", selectedCurrency);
      if (selectedDirection == 2) {
        t.put("templateVersion", 2);
        t.put("category", "transfer");
        t.put("accountId", "");
        t.put("fromAccountId", transferFromId);
        t.put("toAccountId", transferToId);
      }
      return t;
    }

    void saveTemplate() {
      if (!finishCalculation()) return;
      EditText name = new EditText(a);
      name.setSingleLine(true);
      name.setHint("模板名称");
      androidx.appcompat.app.AlertDialog prompt = new MaterialAlertDialogBuilder(a)
          .setTitle("保存账单模板")
          .setView(name)
          .setNegativeButton("取消", null)
          .setPositiveButton("保存", null)
          .create();
      prompt.setOnShowListener(v -> prompt.getButton(-1).setOnClickListener(w -> {
        String key = name.getText().toString().trim();
        if (key.isEmpty()) {
          name.setError("请输入模板名称");
          return;
        }
        try {
          JSONObject t = currentTemplate();
          android.content.SharedPreferences prefs = a.getSharedPreferences("manual_templates", 0);
          if (prefs.contains(key)) {
            name.setError("名称已存在，请更换名称或编辑已有模板");
            return;
          }
          if (!prefs.edit().putString(key, t.toString()).commit()) {
            throw new IllegalStateException("保存失败");
          }
          prompt.dismiss();
          renderTemplates();
        } catch (Exception e) {
          Toast.makeText(a, "模板保存失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
      }));
      prompt.show();
    }

    void showTemplates() {
      LinearLayout root = new LinearLayout(a);
      root.setOrientation(LinearLayout.VERTICAL);
      root.setBackgroundColor(surface());
      SystemBars.apply(root);

      LinearLayout header = new LinearLayout(a);
      header.setGravity(Gravity.CENTER_VERTICAL);
      TextView back = text(a, "", 20);
      icon(back, R.drawable.manual_entry_back, ink());
      back.setContentDescription("返回记账");
      back.setOnClickListener(v -> templatesDialog.dismiss());
      header.addView(back, new LinearLayout.LayoutParams(dp(a, 56), dp(a, 56)));
      TextView title = text(a, "模板", 18);
      title.setTextColor(ink());
      title.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
      header.addView(title, new LinearLayout.LayoutParams(0, dp(a, 56), 1));
      TextView add = text(a, "＋", 28);
      add.setTextColor(ink());
      add.setContentDescription("新增模板");
      add.setOnClickListener(v -> saveTemplate());
      header.addView(add, new LinearLayout.LayoutParams(dp(a, 48), dp(a, 56)));
      root.addView(header);

      ScrollView scroll = new ScrollView(a);
      scroll.setFillViewport(true);
      templateList = new LinearLayout(a);
      templateList.setOrientation(LinearLayout.VERTICAL);
      templateList.setPadding(dp(a, 8), dp(a, 8), dp(a, 8), dp(a, 16));
      scroll.addView(templateList);
      root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

      templatesDialog = new MaterialAlertDialogBuilder(a).create();
      templatesDialog.setView(root, 0, 0, 0, 0);
      templatesDialog.setOnShowListener(v -> {
        Window w = templatesDialog.getWindow();
        if (w != null) {
          w.setBackgroundDrawableResource(android.R.color.transparent);
          w.setLayout(-1, -1);
        }
      });
      renderTemplates();
      if (!a.isFinishing() && !a.isDestroyed()) templatesDialog.show();
    }

    void renderTemplates() {
      if (templateList == null) return;
      templateList.removeAllViews();
      Map<String, ?> all = a.getSharedPreferences("manual_templates", 0).getAll();
      ArrayList<String> keys = new ArrayList<>();
      for (Map.Entry<String, ?> e : all.entrySet()) {
        if (e.getValue() instanceof String) keys.add(e.getKey());
      }
      Collections.sort(keys);
      if (keys.isEmpty()) {
        LinearLayout empty = new LinearLayout(a);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(a, 16), dp(a, 48), dp(a, 16), dp(a, 48));
        com.airbnb.lottie.LottieAnimationView image = new com.airbnb.lottie.LottieAnimationView(a);
        image.setAnimation("reference_puzzle.json");
        image.setRepeatCount(com.airbnb.lottie.LottieDrawable.INFINITE);
        empty.addView(image, new LinearLayout.LayoutParams(dp(a, 180), dp(a, 180)));
        image.playAnimation();
        TextView message = text(a, "日常交易可以通过模板来快捷记账哦", 13);
        message.setTextColor(muted());
        empty.addView(message);
        templateList.addView(empty);
        return;
      }
      for (String key : keys) {
        JSONObject t;
        try {
          t = new JSONObject((String) all.get(key));
        } catch (Exception ignored) {
          continue;
        }
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(a, 16), dp(a, 8), dp(a, 16), dp(a, 8));
        row.setMinimumHeight(dp(a, 56));
        row.setBackground(pillRipple(surfaceLow(), 16));
        LinearLayout info = new LinearLayout(a);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(a, key, 14);
        name.setTextColor(ink());
        name.setGravity(Gravity.START);
        info.addView(name);
        int categoryIndex = ids.indexOf(t.optString("category"));
        String subtitle = t.optInt("direction") == 2
            ? "转账 · " + transferAccountName(t.optString("fromAccountId"), "待选择")
                + " → " + transferAccountName(t.optString("toAccountId"), "待选择")
            : (t.optInt("direction") == 1 ? "收入" : "支出") + " · "
                + (categoryIndex >= 0 ? this.names.get(categoryIndex) : "其他");
        subtitle += (t.optString("amount").isEmpty() ? "" : " · " + t.optString("amount"));
        TextView sub = text(a, subtitle, 12);
        sub.setGravity(Gravity.START);
        sub.setTextColor(muted());
        info.addView(sub);
        row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));

        TextView edit = button("编辑", 13, primaryColor(), surfaceHigh(), 20);
        edit.setPadding(dp(a, 12), 0, dp(a, 12), 0);
        edit.setOnClickListener(v -> editTemplate(key));
        row.addView(edit, new LinearLayout.LayoutParams(-2, dp(a, 36)));

        row.setOnClickListener(v -> {
          try {
            loadTemplate(new JSONObject(
                (String) a.getSharedPreferences("manual_templates", 0).getAll().get(key)));
            templatesDialog.dismiss();
          } catch (Exception e) {
            Toast.makeText(a, "模板读取失败", Toast.LENGTH_SHORT).show();
          }
        });
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.bottomMargin = dp(a, 4);
        templateList.addView(row, rp);
      }
    }

    void loadTemplate(JSONObject t) {
      int mode = new BigDecimal(t.optString("direction", "-1")).intValueExact();
      if (mode < 0 || mode > 2) throw new IllegalArgumentException("模板类型不受支持");
      if (mode == 2 && t.optInt("templateVersion", -1) != 2) {
        throw new IllegalArgumentException("转账模板版本不受支持");
      }
      String templateAmount = t.optString("amount");
      if (!templateAmount.isEmpty()
          && (templateAmount.length() > 12 || !templateAmount.matches("[0-9]{1,10}(\\.[0-9]{0,2})?"))) {
        throw new IllegalArgumentException("模板金额格式无效");
      }
      resetCalculation();
      selectedDirection = mode;
      refreshTabs();
      int idx = ids.indexOf(t.optString("category"));
      selectedCategory = Math.max(0, idx);
      if (mode != 2 && (idx < 0 || !categoryAvailable(selectedCategory))) {
        selectedCategory = firstAvailableCategory();
        Toast.makeText(a, "模板原分类不存在或不适用于当前类型，已选择其他", Toast.LENGTH_LONG).show();
      }
      setCategoryTitleText(mode == 2 ? "账户互转" : selectedCategoryName());
      renderCategories();
      refreshCategoryIcon();
      selectedAccountId = t.optString("accountId", "");
      refreshAccount();
      transferFromId = t.optString("fromAccountId", "");
      transferToId = t.optString("toAccountId", "");
      refreshTransferAccounts();
      String templateCurrency = t.optString("currency", "");
      selectedCurrency = templateCurrency.isEmpty() ? CurrencyStore.getBaseCurrency(a) : templateCurrency;
      selectedAttachments.clear();
      refreshPhotoBadge();
      refreshExtraChips();
      value = templateAmount;
      amount.setText(value.isEmpty() ? "0.00" : value);
      merchant.setText(t.optString("merchant"));
      refreshShop();
      note.setText(t.optString("note"));
    }

    void editTemplate(String original) {
      android.content.SharedPreferences prefs = a.getSharedPreferences("manual_templates", 0);
      JSONObject data;
      try {
        data = new JSONObject(prefs.getString(original, ""));
      } catch (Exception e) {
        Toast.makeText(a, "模板读取失败", Toast.LENGTH_SHORT).show();
        return;
      }
      if (data.optInt("direction", -1) == 2) {
        editTransferTemplate(original, data);
        return;
      }
      LinearLayout form = new LinearLayout(a);
      form.setOrientation(LinearLayout.VERTICAL);
      form.setPadding(dp(a, 20), 0, dp(a, 20), 0);
      EditText name = new EditText(a),
          amountInput = new EditText(a),
          merchantInput = new EditText(a),
          remarkInput = new EditText(a);
      name.setSingleLine(true);
      name.setHint("模板名称");
      name.setText(original);
      amountInput.setSingleLine(true);
      amountInput.setHint("金额（可留空）");
      amountInput.setInputType(
          android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
      amountInput.setText(data.optString("amount"));
      merchantInput.setSingleLine(true);
      merchantInput.setHint("商户");
      merchantInput.setText(data.optString("merchant"));
      remarkInput.setSingleLine(true);
      remarkInput.setHint("备注");
      remarkInput.setText(data.optString("note"));
      form.addView(name);

      Spinner directionField = new Spinner(a);
      directionField.setAdapter(
          new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, new String[]{"支出", "收入"}));
      directionField.setSelection(data.optInt("direction") == 1 ? 1 : 0);
      form.addView(directionField);

      ArrayList<String> categoryLabels = new ArrayList<>(names), categoryIds = new ArrayList<>(ids);
      String originalCategory = data.optString("category", "other");
      int initialCategory = categoryIds.indexOf(originalCategory);
      if (initialCategory < 0) {
        categoryIds.add(originalCategory);
        categoryLabels.add("原分类：" + originalCategory);
        initialCategory = categoryIds.size() - 1;
      }
      Spinner categoryField = new Spinner(a);
      categoryField.setAdapter(
          new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, categoryLabels));
      categoryField.setSelection(initialCategory);
      form.addView(categoryField);
      form.addView(amountInput);
      form.addView(merchantInput);
      form.addView(remarkInput);
      ScrollView formScroll = new ScrollView(a);
      formScroll.addView(form);

      androidx.appcompat.app.AlertDialog edit = new MaterialAlertDialogBuilder(a)
          .setTitle("编辑模板")
          .setView(formScroll)
          .setNegativeButton("取消", null)
          .setNeutralButton("删除", null)
          .setPositiveButton("保存", null)
          .create();
      edit.setOnShowListener(v -> {
        edit.getButton(-3).setOnClickListener(w -> new MaterialAlertDialogBuilder(a)
            .setMessage("删除这个模板？")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (d, which) -> {
              if (prefs.edit().remove(original).commit()) {
                edit.dismiss();
                renderTemplates();
              } else {
                Toast.makeText(a, "删除失败", Toast.LENGTH_LONG).show();
              }
            })
            .show());
        edit.getButton(-1).setOnClickListener(w -> {
          try {
            String key = name.getText().toString().trim(),
                amountText = amountInput.getText().toString().trim();
            if (key.isEmpty()) {
              name.setError("请输入模板名称");
              return;
            }
            if (!key.equals(original) && prefs.contains(key)) {
              name.setError("名称已存在");
              return;
            }
            if (!amountText.isEmpty()) {
              BigDecimal amountValue = new BigDecimal(amountText);
              if (amountValue.signum() < 0 || amountValue.scale() > 2 || amountText.length() > 12) {
                throw new IllegalArgumentException("金额需为非负数，最多两位小数");
              }
            }
            int categoryIndex = categoryField.getSelectedItemPosition(),
                directionIndex = directionField.getSelectedItemPosition();
            if (categoryIndex < 0 || categoryIndex >= categoryIds.size()) {
              throw new IllegalArgumentException("请选择分类");
            }
            if (categoryIndex < categoryDirections.size()) {
              String kind = categoryDirections.get(categoryIndex),
                  direction = directionIndex == 1 ? "income" : "expenses";
              if (!kind.isEmpty() && !kind.equals("all") && !kind.equals(direction)) {
                throw new IllegalArgumentException("分类不适用于所选收支类型");
              }
            }
            data.put("direction", directionIndex == 1 ? 1 : 0);
            data.put("category", categoryIds.get(categoryIndex));
            data.put("amount", amountText);
            data.put("merchant", merchantInput.getText().toString());
            data.put("note", remarkInput.getText().toString());
            android.content.SharedPreferences.Editor writer = prefs.edit().putString(key, data.toString());
            if (!key.equals(original)) writer.remove(original);
            if (!writer.commit()) throw new IllegalStateException("保存失败");
            edit.dismiss();
            renderTemplates();
          } catch (Exception e) {
            Toast.makeText(a, "模板保存失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
          }
        });
      });
      edit.show();
    }

    void editTransferTemplate(String original, JSONObject data) {
      android.content.SharedPreferences prefs = a.getSharedPreferences("manual_templates", 0);
      LinearLayout form = new LinearLayout(a);
      form.setOrientation(LinearLayout.VERTICAL);
      form.setPadding(dp(a, 20), 0, dp(a, 20), 0);

      EditText name = new EditText(a), amountInput = new EditText(a), remark = new EditText(a);
      name.setSingleLine(true);
      name.setHint("模板名称");
      name.setText(original);
      amountInput.setSingleLine(true);
      amountInput.setHint("转账金额（可留空）");
      amountInput.setInputType(
          android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
      amountInput.setText(data.optString("amount"));
      remark.setSingleLine(true);
      remark.setHint("备注");
      remark.setText(data.optString("note"));
      form.addView(name);
      form.addView(amountInput);

      String[] selected = {data.optString("fromAccountId"), data.optString("toAccountId")};
      TextView from = text(a, "", 14), to = text(a, "", 14);
      from.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
      to.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
      Runnable refresh = () -> {
        from.setText("转出账户  " + transferAccountName(selected[0], "每次选择") + "  ›");
        to.setText("转入账户  " + transferAccountName(selected[1], "每次选择") + "  ›");
      };
      refresh.run();
      form.addView(from, new LinearLayout.LayoutParams(-1, dp(a, 52)));
      form.addView(to, new LinearLayout.LayoutParams(-1, dp(a, 52)));

      for (int side = 0; side < 2; side++) {
        final int index = side;
        (side == 0 ? from : to).setOnClickListener(v -> {
          ArrayList<String> accountIds = new ArrayList<>(), labels = new ArrayList<>();
          accountIds.add("");
          labels.add("每次选择");
          try (Ledger ledger = new Ledger(a)) {
            SQLiteDatabase db = ledger.getWritableDatabase();
            AccountProfiles.ensure(db);
            try (Cursor c = db.rawQuery(
                "SELECT a.id,a.name FROM asset_accounts a "
                    + "JOIN account_profiles p ON p.account_id=a.id "
                    + "WHERE p.account_type='normal' AND p.currency='CNY' ORDER BY a.sort_order,a.rowid",
                null)) {
              while (c.moveToNext()) {
                accountIds.add(c.getString(0));
                labels.add(c.getString(1));
              }
            }
          } catch (Exception error) {
            Toast.makeText(a, "账户读取失败", Toast.LENGTH_LONG).show();
            return;
          }
          new MaterialAlertDialogBuilder(a)
              .setTitle(index == 0 ? "模板转出账户" : "模板转入账户")
              .setSingleChoiceItems(
                  labels.toArray(new String[0]),
                  Math.max(0, accountIds.indexOf(selected[index])),
                  (d, i) -> {
                    selected[index] = accountIds.get(i);
                    refresh.run();
                    d.dismiss();
                  })
              .setNegativeButton("取消", null)
              .show();
        });
      }
      form.addView(remark);
      TextView tip = text(a, "模板不会立即转账；使用时仍需核对两个不同的人民币普通账户和金额。", 12);
      form.addView(tip);
      ScrollView scroll = new ScrollView(a);
      scroll.addView(form);

      androidx.appcompat.app.AlertDialog edit = new MaterialAlertDialogBuilder(a)
          .setTitle("编辑转账模板")
          .setView(scroll)
          .setNegativeButton("取消", null)
          .setNeutralButton("删除", null)
          .setPositiveButton("保存", null)
          .create();
      edit.setOnShowListener(v -> {
        edit.getButton(-3).setOnClickListener(w -> new MaterialAlertDialogBuilder(a)
            .setMessage("删除这个模板？")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (d, i) -> {
              if (prefs.edit().remove(original).commit()) {
                edit.dismiss();
                renderTemplates();
              } else {
                Toast.makeText(a, "删除失败", Toast.LENGTH_LONG).show();
              }
            })
            .show());
        edit.getButton(-1).setOnClickListener(w -> {
          try {
            String key = name.getText().toString().trim(),
                val = amountInput.getText().toString().trim();
            if (key.isEmpty() || key.length() > 100) {
              throw new IllegalArgumentException("模板名称须为1–100字");
            }
            if (!key.equals(original) && prefs.contains(key)) {
              throw new IllegalArgumentException("模板名称已存在");
            }
            if (!val.isEmpty()
                && (!val.matches("[0-9]{1,10}(\\.[0-9]{0,2})?") || val.length() > 12)) {
              throw new IllegalArgumentException("金额最多两位小数，不能超过记账键盘范围");
            }
            if (!selected[0].isEmpty() && selected[0].equals(selected[1])) {
              throw new IllegalArgumentException("转入和转出账户不能相同");
            }
            data.put("templateVersion", 2)
                .put("direction", 2)
                .put("category", "transfer")
                .put("amount", val)
                .put("fromAccountId", selected[0])
                .put("toAccountId", selected[1])
                .put("note", remark.getText().toString());
            android.content.SharedPreferences.Editor writer = prefs.edit().putString(key, data.toString());
            if (!key.equals(original)) writer.remove(original);
            if (!writer.commit()) throw new IllegalStateException("模板保存失败");
            edit.dismiss();
            renderTemplates();
          } catch (Exception error) {
            Toast.makeText(a, error.getMessage(), Toast.LENGTH_LONG).show();
          }
        });
      });
      edit.show();
    }
  }
}
