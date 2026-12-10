package cn.localledger.app;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Half-screen floating confirmation sheet shown after payment/notification capture. */
public final class CandidatePopup {
  private static final Handler MAIN = new Handler(Looper.getMainLooper());
  private static WindowManager manager;
  private static View active;
  private static Context owner;

  private CandidatePopup() {}

  private static int dp(Context c, int n) {
    return Math.round(n * c.getResources().getDisplayMetrics().density);
  }

  private static GradientDrawable rounded(int color, int radiusPx) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(radiusPx);
    return d;
  }

  private static GradientDrawable sheetBackground(int color, int topRadiusPx) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadii(
        new float[] {topRadiusPx, topRadiusPx, topRadiusPx, topRadiusPx, 0, 0, 0, 0});
    return d;
  }

  private static GradientDrawable outlinedRounded(int fillColor, int strokeColor, int strokePx, int radiusPx) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(fillColor);
    d.setStroke(strokePx, strokeColor);
    d.setCornerRadius(radiusPx);
    return d;
  }

  private static TextView text(Context c, String value, int size, int color, boolean bold) {
    TextView t = new TextView(c);
    t.setText(value);
    t.setTextSize(size);
    t.setTextColor(color);
    if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    t.setSingleLine(true);
    t.setEllipsize(TextUtils.TruncateAt.END);
    return t;
  }

  public static void show(Context c, boolean accessibility, String id) {
    if (c == null || id == null) return;
    if (Looper.myLooper() != Looper.getMainLooper()) {
      MAIN.post(() -> show(c, accessibility, id));
      return;
    }
    KeyguardManager keyguard = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
    if ((keyguard != null && keyguard.isKeyguardLocked()) || AppLock.isLocked()) return;
    if (!accessibility && !Settings.canDrawOverlays(c)) return;

    final String amount;
    final String direction;
    final String status;
    final String source;
    final String merchant;
    final String categoryId;
    final String categoryReason;
    final String paymentMethod;
    final String duplicate;
    final long txTime;
    final List<CategoryStore.Category> categories;
    final Map<String, CategoryStore.Category> categoryMap;
    final List<AccountMatcher.AccountOption> accounts;
    final String matchedAccountId;
    final List<String> remarkSuggestions;

    try (Ledger db = new Ledger(c)) {
      SQLiteDatabase rdb = db.getReadableDatabase();
      try (Cursor cur =
          rdb.rawQuery(
              "SELECT amount,direction,status,source,merchant,category,category_reason,payment_method,possible_duplicate,time FROM candidates WHERE id=?",
              new String[] {id})) {
        if (!cur.moveToFirst()) return;
        amount = cur.getString(0);
        direction = cur.getString(1);
        status = cur.getString(2) == null ? "" : cur.getString(2);
        source = cur.getString(3) == null ? "" : cur.getString(3);
        merchant = cur.getString(4) == null ? "" : cur.getString(4);
        categoryId = cur.getString(5) == null ? "other" : cur.getString(5);
        categoryReason = cur.getString(6) == null ? "" : cur.getString(6);
        paymentMethod = cur.getString(7) == null ? "" : cur.getString(7);
        duplicate = cur.getString(8) == null ? "" : cur.getString(8);
        txTime = cur.getLong(9);
      }
      boolean incoming = "income".equals(direction);
      categories = CategoryStore.list(rdb, incoming ? "income" : "expenses");
      categoryMap = CategoryStore.byId(rdb);
      accounts = AccountMatcher.loadCnyAccounts(rdb);
      matchedAccountId = AccountMatcher.resolveAccountId(c, rdb, paymentMethod, source);
      remarkSuggestions = RemarkHistoryHelper.querySuggestions(rdb, "", 6);
    } catch (Exception e) {
      return;
    }

    dismiss();

    boolean dark =
        (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
    boolean incoming = "income".equals(direction);

    int sheetBg = dark ? 0xFF101418 : 0xFFF8F9FF;
    int cardBg = dark ? 0xFF191C20 : 0xFFF2F3F9;
    int chipBg = dark ? 0xFF272A2F : 0xFFE6E8EE;
    int stroke = dark ? 0xFF42474E : 0xFFC3C7CF;
    int divider = dark ? 0xFF2F3237 : 0xFFE1E2E8;
    int ink = dark ? 0xFFE1E2E8 : 0xFF191C20;
    int muted = dark ? 0xFFC3C7CF : 0xFF42474E;
    int accent = dark ? 0xFFA0CAFD : 0xFF35618E;
    int onAccent = dark ? 0xFF003258 : 0xFFFFFFFF;
    int primaryContainer = dark ? 0xFF184974 : 0xFFD1E4FF;
    int onPrimaryContainer = dark ? 0xFFD1E4FF : 0xFF184974;
    int amountColor = incoming ? (dark ? 0xFF5DD4B1 : 0xFF0D7A5F) : (dark ? 0xFFFFB4AB : 0xFFBA1A1A);
    int badgeBg = incoming ? (dark ? 0xFF005049 : 0xFFD6EEEB) : (dark ? 0xFF8C1D18 : 0xFFF9DEDC);
    int badgeFg = incoming ? (dark ? 0xFF4DDAC8 : 0xFF006A60) : (dark ? 0xFFF2B8B5 : 0xFFB3261E);

    String initialCatId = categoryId.isEmpty() ? "other" : categoryId;
    String initialCatName = CategoryStore.displayName(categoryMap, initialCatId);
    final String[] selectedCategory = new String[] {initialCatId};
    final String[] selectedAccountId = new String[] {matchedAccountId};

    DisplayMetrics dm = c.getResources().getDisplayMetrics();

    FrameLayout overlayRoot =
        new FrameLayout(c) {
          @Override
          public boolean dispatchKeyEvent(KeyEvent event) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                && event.getAction() == KeyEvent.ACTION_UP) {
              dismiss();
              return true;
            }
            return super.dispatchKeyEvent(event);
          }
        };
    overlayRoot.setOnTouchListener(
        (v, event) -> {
          if (event.getAction() == MotionEvent.ACTION_OUTSIDE) {
            dismiss();
            return true;
          }
          return false;
        });

    LinearLayout sheet = new LinearLayout(c);
    sheet.setOrientation(LinearLayout.VERTICAL);
    sheet.setBackground(sheetBackground(sheetBg, dp(c, 28)));
    sheet.setElevation(dp(c, 16));
    sheet.setContentDescription("拾账：半屏记账确认面板");

    // Drag handle
    View handle = new View(c);
    handle.setBackground(rounded(stroke, dp(c, 2)));
    LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(c, 32), dp(c, 4));
    hlp.gravity = Gravity.CENTER_HORIZONTAL;
    hlp.topMargin = dp(c, 10);
    hlp.bottomMargin = dp(c, 6);
    sheet.addView(handle, hlp);

    // Header row: category icon + merchant/meta + amount + close
    LinearLayout header = new LinearLayout(c);
    header.setOrientation(LinearLayout.HORIZONTAL);
    header.setGravity(Gravity.CENTER_VERTICAL);
    header.setPadding(dp(c, 18), dp(c, 4), dp(c, 14), dp(c, 12));

    ImageView icon = new ImageView(c);
    icon.setImageResource(CategoryStore.iconResource(categoryMap, initialCatId, incoming));
    icon.setImageTintList(ColorStateList.valueOf(badgeFg));
    icon.setBackground(rounded(badgeBg, dp(c, 19)));
    icon.setPadding(dp(c, 8), dp(c, 8), dp(c, 8), dp(c, 8));
    header.addView(icon, new LinearLayout.LayoutParams(dp(c, 38), dp(c, 38)));

    LinearLayout titleCol = new LinearLayout(c);
    titleCol.setOrientation(LinearLayout.VERTICAL);
    String titleStr = !merchant.isEmpty() ? merchant : (source + " · " + (incoming ? "收入" : "支出"));
    TextView titleView = text(c, titleStr, 16, ink, true);
    titleCol.addView(titleView);

    String dateStr = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(txTime));
    String subStr =
        source
            + " · "
            + (status.isEmpty() ? (incoming ? "收入" : "支出") : status)
            + " · "
            + dateStr
            + (duplicate.isEmpty() ? "" : " · ⚠ 疑似重复");
    TextView subView = text(c, subStr, 12, duplicate.isEmpty() ? muted : amountColor, false);
    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
    slp.topMargin = dp(c, 2);
    titleCol.addView(subView, slp);

    LinearLayout.LayoutParams tclp = new LinearLayout.LayoutParams(0, -2, 1f);
    tclp.leftMargin = dp(c, 12);
    tclp.rightMargin = dp(c, 8);
    header.addView(titleCol, tclp);

    TextView amountView =
        text(c, (incoming ? "+" : "−") + "¥" + amount, 20, amountColor, true);
    header.addView(amountView);

    TextView closeBtn = text(c, "×", 22, muted, false);
    closeBtn.setGravity(Gravity.CENTER);
    closeBtn.setPadding(dp(c, 10), dp(c, 4), dp(c, 4), dp(c, 4));
    closeBtn.setContentDescription("关闭面板");
    closeBtn.setOnClickListener(v -> dismiss());
    header.addView(closeBtn);
    sheet.addView(header);

    View topDivider = new View(c);
    topDivider.setBackgroundColor(divider);
    sheet.addView(topDivider, new LinearLayout.LayoutParams(-1, Math.max(1, dp(c, 1) / 2)));

    // Scrollable body
    ScrollView scroll = new ScrollView(c);
    scroll.setVerticalScrollBarEnabled(false);
    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);
    body.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 12));

    // Category label + reason
    LinearLayout catTitleRow = new LinearLayout(c);
    catTitleRow.setOrientation(LinearLayout.HORIZONTAL);
    catTitleRow.setGravity(Gravity.CENTER_VERTICAL);
    TextView catHeader = text(c, "分类：" + initialCatName, 13, accent, true);
    catTitleRow.addView(catHeader, new LinearLayout.LayoutParams(-2, -2));
    if (!categoryReason.isEmpty()) {
      TextView reasonView = text(c, "  (" + categoryReason + ")", 11, muted, false);
      catTitleRow.addView(reasonView, new LinearLayout.LayoutParams(0, -2, 1f));
    }
    LinearLayout.LayoutParams cthp = new LinearLayout.LayoutParams(-1, -2);
    cthp.bottomMargin = dp(c, 6);
    body.addView(catTitleRow, cthp);

    // Category 4-column grid (pure LinearLayout, safe in Service WindowManager)
    LinearLayout catCard = new LinearLayout(c);
    catCard.setOrientation(LinearLayout.VERTICAL);
    catCard.setBackground(rounded(cardBg, dp(c, 16)));
    catCard.setPadding(dp(c, 6), dp(c, 6), dp(c, 6), dp(c, 6));
    catCard.addView(
        CategoryPicker.createCategoryGrid(
            c,
            categories,
            initialCatId,
            incoming,
            4,
            cat -> {
              selectedCategory[0] = cat.id;
              catHeader.setText("分类：" + cat.name);
              icon.setImageResource(
                  ReferenceCategoryIcon.resource(cat.iconKey, cat.name, incoming));
            }));
    body.addView(catCard);

    // Account selector row + inline expandable list
    LinearLayout accountCard = new LinearLayout(c);
    accountCard.setOrientation(LinearLayout.VERTICAL);
    accountCard.setBackground(rounded(cardBg, dp(c, 16)));
    LinearLayout.LayoutParams aclp = new LinearLayout.LayoutParams(-1, -2);
    aclp.topMargin = dp(c, 10);

    LinearLayout accountRow = new LinearLayout(c);
    accountRow.setOrientation(LinearLayout.HORIZONTAL);
    accountRow.setGravity(Gravity.CENTER_VERTICAL);
    accountRow.setMinimumHeight(dp(c, 48));
    accountRow.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10));
    accountRow.addView(
        text(c, incoming ? "收款账户" : "付款账户", 13, muted, false),
        new LinearLayout.LayoutParams(-2, -2));
    TextView accountValue = text(c, "", 14, ink, false);
    accountValue.setGravity(Gravity.END);
    accountRow.addView(accountValue, new LinearLayout.LayoutParams(0, -2, 1f));
    accountCard.addView(accountRow);

    LinearLayout accountList = new LinearLayout(c);
    accountList.setOrientation(LinearLayout.VERTICAL);
    accountList.setVisibility(View.GONE);
    accountList.setPadding(dp(c, 10), 0, dp(c, 10), dp(c, 8));
    accountCard.addView(accountList);

    CheckBox rememberAccount = new CheckBox(c);
    rememberAccount.setText("记住此支付方式的关联账户（" + paymentMethod + "）");
    rememberAccount.setTextSize(12);
    rememberAccount.setTextColor(muted);
    rememberAccount.setButtonTintList(ColorStateList.valueOf(accent));

    Runnable refreshAccountUi =
        () -> {
          AccountMatcher.AccountOption opt =
              AccountMatcher.findById(accounts, selectedAccountId[0]);
          accountValue.setText(opt != null ? (opt.displayLabel() + "  ▾") : "不关联账户  ▾");
          rememberAccount.setEnabled(!paymentMethod.isEmpty() && opt != null);
          if (opt == null) rememberAccount.setChecked(false);
        };
    refreshAccountUi.run();

    Runnable[] buildAccountList = new Runnable[1];
    buildAccountList[0] =
        () -> {
          accountList.removeAllViews();
          addInlineAccountChoice(
              c,
              accountList,
              "",
              "不关联账户",
              selectedAccountId[0].isEmpty(),
              ink,
              muted,
              primaryContainer,
              onPrimaryContainer,
              () -> {
                selectedAccountId[0] = "";
                refreshAccountUi.run();
                accountList.setVisibility(View.GONE);
              });
          for (AccountMatcher.AccountOption opt : accounts) {
            addInlineAccountChoice(
                c,
                accountList,
                opt.id,
                opt.displayLabel(),
                opt.id.equals(selectedAccountId[0]),
                ink,
                muted,
                primaryContainer,
                onPrimaryContainer,
                () -> {
                  selectedAccountId[0] = opt.id;
                  refreshAccountUi.run();
                  accountList.setVisibility(View.GONE);
                });
          }
        };

    accountRow.setOnClickListener(
        v -> {
          if (accountList.getVisibility() == View.VISIBLE) {
            accountList.setVisibility(View.GONE);
          } else {
            buildAccountList[0].run();
            accountList.setVisibility(View.VISIBLE);
          }
        });
    body.addView(accountCard, aclp);

    // Remark input
    LinearLayout remarkBox = new LinearLayout(c);
    remarkBox.setOrientation(LinearLayout.VERTICAL);
    remarkBox.setBackground(rounded(cardBg, dp(c, 16)));
    remarkBox.setPadding(dp(c, 14), dp(c, 4), dp(c, 14), dp(c, 4));
    EditText remarkInput = new EditText(c);
    remarkInput.setBackground(null);
    remarkInput.setHint("添加账单备注（选填）...");
    remarkInput.setHintTextColor(muted);
    remarkInput.setTextColor(ink);
    remarkInput.setTextSize(14);
    remarkInput.setInputType(InputType.TYPE_CLASS_TEXT);
    remarkInput.setSingleLine(true);
    remarkBox.addView(remarkInput, new LinearLayout.LayoutParams(-1, dp(c, 42)));
    LinearLayout.LayoutParams rbp = new LinearLayout.LayoutParams(-1, -2);
    rbp.topMargin = dp(c, 10);
    body.addView(remarkBox, rbp);

    if (!remarkSuggestions.isEmpty()) {
      HorizontalScrollView suggestScroll = new HorizontalScrollView(c);
      suggestScroll.setHorizontalScrollBarEnabled(false);
      LinearLayout chipsRow = new LinearLayout(c);
      chipsRow.setOrientation(LinearLayout.HORIZONTAL);
      for (int i = 0; i < remarkSuggestions.size(); i++) {
        String s = remarkSuggestions.get(i);
        TextView chip = text(c, s, 12, muted, false);
        chip.setBackground(rounded(chipBg, dp(c, 14)));
        chip.setPadding(dp(c, 10), dp(c, 5), dp(c, 10), dp(c, 5));
        chip.setOnClickListener(
            v -> {
              remarkInput.setText(s);
              remarkInput.setSelection(s.length());
            });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
        if (i > 0) cp.leftMargin = dp(c, 6);
        chipsRow.addView(chip, cp);
      }
      suggestScroll.addView(chipsRow);
      LinearLayout.LayoutParams ssp = new LinearLayout.LayoutParams(-1, -2);
      ssp.topMargin = dp(c, 8);
      body.addView(suggestScroll, ssp);
    }

    // Remember options
    CheckBox rememberCategory = new CheckBox(c);
    rememberCategory.setText("记住此商户分类" + (merchant.isEmpty() ? "" : "（" + merchant + "）"));
    rememberCategory.setTextSize(12);
    rememberCategory.setTextColor(muted);
    rememberCategory.setButtonTintList(ColorStateList.valueOf(accent));
    rememberCategory.setEnabled(!merchant.isEmpty() && !status.contains("退款"));
    LinearLayout.LayoutParams rcp = new LinearLayout.LayoutParams(-1, -2);
    rcp.topMargin = dp(c, 6);
    body.addView(rememberCategory, rcp);

    if (!paymentMethod.isEmpty()) {
      LinearLayout.LayoutParams rap = new LinearLayout.LayoutParams(-1, -2);
      rap.topMargin = dp(c, 2);
      body.addView(rememberAccount, rap);
    }

    scroll.addView(body);
    int maxBodyHeight = Math.max(dp(c, 220), Math.round(dm.heightPixels * 0.42f));
    sheet.addView(scroll, new LinearLayout.LayoutParams(-1, maxBodyHeight));

    // Bottom action bar
    View botDivider = new View(c);
    botDivider.setBackgroundColor(divider);
    sheet.addView(botDivider, new LinearLayout.LayoutParams(-1, Math.max(1, dp(c, 1) / 2)));

    LinearLayout footer = new LinearLayout(c);
    footer.setOrientation(LinearLayout.HORIZONTAL);
    footer.setGravity(Gravity.CENTER_VERTICAL);
    footer.setPadding(dp(c, 16), dp(c, 10), dp(c, 16), dp(c, 16));

    TextView discardBtn = text(c, "忽略", 14, badgeFg, true);
    discardBtn.setGravity(Gravity.CENTER);
    discardBtn.setBackground(outlinedRounded(sheetBg, stroke, dp(c, 1), dp(c, 22)));
    discardBtn.setPadding(dp(c, 14), dp(c, 11), dp(c, 14), dp(c, 11));
    discardBtn.setOnClickListener(
        v -> {
          try (Ledger db = new Ledger(c)) {
            db.getWritableDatabase().delete("candidates", "id=?", new String[] {id});
          } catch (Exception ignored) {
          }
          dismiss();
        });
    footer.addView(discardBtn, new LinearLayout.LayoutParams(0, -2, 0.8f));

    TextView laterBtn = text(c, "稍后", 14, muted, true);
    laterBtn.setGravity(Gravity.CENTER);
    laterBtn.setBackground(rounded(chipBg, dp(c, 22)));
    laterBtn.setPadding(dp(c, 14), dp(c, 11), dp(c, 14), dp(c, 11));
    laterBtn.setOnClickListener(v -> dismiss());
    LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(0, -2, 0.8f);
    lbp.leftMargin = dp(c, 8);
    footer.addView(laterBtn, lbp);

    TextView confirmBtn = text(c, "确认入账", 14, onAccent, true);
    confirmBtn.setGravity(Gravity.CENTER);
    confirmBtn.setBackground(rounded(accent, dp(c, 22)));
    confirmBtn.setPadding(dp(c, 16), dp(c, 11), dp(c, 16), dp(c, 11));
    confirmBtn.setOnClickListener(
        v -> {
          try (Ledger db = new Ledger(c)) {
            db.confirm(
                id,
                selectedCategory[0],
                rememberCategory.isChecked(),
                selectedAccountId[0],
                remarkInput.getText().toString(),
                rememberAccount.isChecked());
            LedgerWidgets.refreshAllAsync(c);
            Toast.makeText(c, "已入账 ¥" + amount, Toast.LENGTH_SHORT).show();
            dismiss();
          } catch (Exception e) {
            Toast.makeText(c, "入账失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
          }
        });
    LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(0, -2, 1.4f);
    cbp.leftMargin = dp(c, 8);
    footer.addView(confirmBtn, cbp);

    sheet.addView(footer);
    overlayRoot.addView(sheet, new FrameLayout.LayoutParams(-1, -2));

    try {
      WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
      if (wm == null) return;
      int type =
          accessibility
              ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
              : WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
      int flags =
          WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
              | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
              | WindowManager.LayoutParams.FLAG_DIM_BEHIND;
      if (AppLock.isEnabled(c)) flags |= WindowManager.LayoutParams.FLAG_SECURE;

      int width = Math.min(dm.widthPixels, dp(c, 520));
      WindowManager.LayoutParams p =
          new WindowManager.LayoutParams(
              width,
              WindowManager.LayoutParams.WRAP_CONTENT,
              type,
              flags,
              PixelFormat.TRANSLUCENT);
      p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
      p.dimAmount = 0.45f;
      p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
      p.windowAnimations = android.R.style.Animation_InputMethod;
      wm.addView(overlayRoot, p);
      manager = wm;
      active = overlayRoot;
      owner = c;
    } catch (RuntimeException error) {
      android.util.Log.w("PaymentCapture", "popup failed", error);
      dismiss();
    }
  }

  private static void addInlineAccountChoice(
      Context c,
      LinearLayout container,
      String id,
      String label,
      boolean selected,
      int ink,
      int muted,
      int selectedBg,
      int selectedFg,
      Runnable onClick) {
    TextView row = text(c, (selected ? "✓  " : "    ") + label, 13, selected ? selectedFg : ink, selected);
    row.setPadding(dp(c, 12), dp(c, 9), dp(c, 12), dp(c, 9));
    if (selected) {
      row.setBackground(rounded(selectedBg, dp(c, 10)));
    }
    row.setOnClickListener(v -> onClick.run());
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.topMargin = dp(c, 2);
    container.addView(row, lp);
  }

  public static void dismissOwned(Context c) {
    if (owner == c) dismiss();
  }

  private static void dismiss() {
    if (active != null && manager != null) {
      try {
        manager.removeView(active);
      } catch (RuntimeException ignored) {
      }
    }
    active = null;
    manager = null;
    owner = null;
  }
}
