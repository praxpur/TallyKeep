package cn.localledger.app;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import android.widget.Toast;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import org.json.JSONException;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class CalendarActivity extends Activity {
  private int monthShift = 0, drillYear = 0, drillMonth = 0, drillDay = 0;
  private int selectedYear = 0, selectedMonth = -1, selectedDay = 0;
  private boolean drillMode = false, duplicateOnly = false;
  private String billSearch = "", billDirection = "全部";
  private final int[] heatMode = {0};
  private boolean dark;
  private int background, surface, surfaceContainer, surfaceHigh;
  private int text, muted, accent, primaryContainer, onPrimaryContainer, amountGreen, amountRed;
  private LinearLayout body;
  private ScrollView mainScroll;

  private int dp(float n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private void palette() {
    dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
        == Configuration.UI_MODE_NIGHT_YES;
    background = Color.parseColor(dark ? "#101418" : "#F8F9FF");
    surface = Color.parseColor(dark ? "#191C20" : "#F2F3F9");
    surfaceContainer = Color.parseColor(dark ? "#1D2024" : "#ECEEF4");
    surfaceHigh = Color.parseColor(dark ? "#272A2F" : "#E6E8EE");
    text = Color.parseColor(dark ? "#E1E2E8" : "#191C20");
    muted = Color.parseColor(dark ? "#C3C7CF" : "#42474E");
    accent = Color.parseColor(dark ? "#A0CAFD" : "#35618E");
    primaryContainer = Color.parseColor(dark ? "#184974" : "#D1E4FF");
    onPrimaryContainer = Color.parseColor(dark ? "#D1E4FF" : "#184974");
    amountGreen = Color.parseColor(dark ? "#5DD4B1" : "#0D7A5F");
    amountRed = Color.parseColor(dark ? "#FFB4AB" : "#BA1A1A");
  }

  private GradientDrawable shape(int color, float radiusDp) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radiusDp));
    return d;
  }

  /** mode: 0 = top (16/4), 1 = center (4/4), 2 = bottom (4/16), 3 = single (16/16). */
  private GradientDrawable segmentedShape(int color, int mode) {
    float big = dp(16);
    float small = dp(4);
    float topR = (mode == 0 || mode == 3) ? big : small;
    float botR = (mode == 2 || mode == 3) ? big : small;
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadii(new float[]{topR, topR, topR, topR, botR, botR, botR, botR});
    return d;
  }

  private TextView label(String s, int size, int color, boolean bold) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(size);
    t.setTextColor(color);
    if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    t.setIncludeFontPadding(true);
    return t;
  }

  private LinearLayout col() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  private LinearLayout row() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.HORIZONTAL);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  private void pad(View v, int l, int t, int r, int b) {
    v.setPadding(dp(l), dp(t), dp(r), dp(b));
  }

  private void gap(LinearLayout l, int height) {
    View v = new View(this);
    l.addView(v, new LinearLayout.LayoutParams(1, dp(height)));
  }

  private LinearLayout toolbar(String title, View trailingAction) {
    LinearLayout bar = row();
    ImageButton back = new ImageButton(this);
    back.setImageResource(R.drawable.setting_ref_ic_action_back);
    back.setImageTintList(ColorStateList.valueOf(text));
    back.setBackgroundColor(Color.TRANSPARENT);
    back.setContentDescription("返回");
    back.setOnClickListener(v -> finish());
    bar.addView(back, new LinearLayout.LayoutParams(dp(56), dp(56)));
    TextView heading = label(title, 18, text, false);
    heading.setGravity(Gravity.CENTER_VERTICAL);
    heading.setSingleLine(true);
    heading.setEllipsize(TextUtils.TruncateAt.END);
    bar.addView(heading, new LinearLayout.LayoutParams(0, dp(56), 1));
    if (trailingAction != null) {
      bar.addView(trailingAction);
    }
    return bar;
  }

  private void notice(String s) {
    new MaterialAlertDialogBuilder(this).setMessage(s).setPositiveButton("知道了", null).show();
  }

  private String date(long t) {
    return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(t));
  }

  private String timeOnly(long t) {
    return new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(t));
  }

  private String money(BigDecimal n) {
    return n.setScale(2, RoundingMode.HALF_UP).toPlainString();
  }

  private boolean billMatches(JSONObject b, Map<String, String> accountNames) {
    String dir = BillAccounting.direction(b);
    if (billDirection.equals("支出") && !dir.equals("expenses")) return false;
    if (billDirection.equals("收入") && !dir.equals("income")) return false;
    if (billDirection.equals("转账") && !dir.equals("transfer")) return false;
    if (duplicateOnly && !b.optBoolean("isDuplicate")) return false;
    if (billSearch.isEmpty()) return true;
    String needle = billSearch.toLowerCase(Locale.ROOT);
    if (b.toString().toLowerCase(Locale.ROOT).contains(needle)) return true;
    if ("transfer".equals(b.optString("transactionType")) && accountNames != null) {
      String fromName = accountNames.get(b.optString("fromAccountId"));
      String toName = accountNames.get(b.optString("toAccountId"));
      return (fromName != null && fromName.toLowerCase(Locale.ROOT).contains(needle))
          || (toName != null && toName.toLowerCase(Locale.ROOT).contains(needle));
    }
    return false;
  }

  private static boolean hasTable(SQLiteDatabase db, String table) {
    try (Cursor c = db.rawQuery(
        "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",
        new String[]{table})) {
      return c.moveToFirst();
    } catch (Exception ignored) {
      return false;
    }
  }

  private static Map<String, String> loadAccountNames(SQLiteDatabase db) {
    Map<String, String> names = new HashMap<>();
    if (!hasTable(db, "asset_accounts")) return names;
    try (Cursor c = db.rawQuery("SELECT id, name FROM asset_accounts", null)) {
      while (c.moveToNext()) {
        names.put(c.getString(0), c.getString(1));
      }
    } catch (Exception ignored) {
    }
    return names;
  }

  private void syncResult() {
    if (!drillMode) {
      setResult(RESULT_OK, new Intent().putExtra("monthShift", monthShift));
    }
  }

  private void ensureSelectedDate(Calendar displayedMonth) {
    Calendar today = Calendar.getInstance();
    int y = displayedMonth.get(Calendar.YEAR);
    int m = displayedMonth.get(Calendar.MONTH);
    if (selectedYear != y || selectedMonth != m || selectedDay < 1) {
      selectedYear = y;
      selectedMonth = m;
      if (today.get(Calendar.YEAR) == y && today.get(Calendar.MONTH) == m) {
        selectedDay = today.get(Calendar.DAY_OF_MONTH);
      } else {
        selectedDay = 1;
      }
    }
    int maxDay = displayedMonth.getActualMaximum(Calendar.DAY_OF_MONTH);
    if (selectedDay > maxDay) selectedDay = maxDay;
  }

  @Override
  protected void onCreate(Bundle b) {
    AppearanceSettings.apply(this);super.onCreate(b);
    Intent intent = getIntent();
    if (intent != null) {
      monthShift = intent.getIntExtra("monthShift", 0);
      String search = intent.getStringExtra("billSearch");
      if (search != null) billSearch = search;
      String dir = intent.getStringExtra("billDirection");
      if (dir != null) billDirection = dir;
      duplicateOnly = intent.getBooleanExtra("duplicateOnly", false);
      drillMode = intent.getBooleanExtra("drillMode", false);
      drillYear = intent.getIntExtra("drillYear", 0);
      drillMonth = intent.getIntExtra("drillMonth", 0);
      drillDay = intent.getIntExtra("drillDay", 0);
    }
    if (b != null) {
      monthShift = b.getInt("monthShift", monthShift);
      selectedYear = b.getInt("selectedYear", selectedYear);
      selectedMonth = b.getInt("selectedMonth", selectedMonth);
      selectedDay = b.getInt("selectedDay", selectedDay);
      billSearch = b.getString("billSearch", billSearch);
      billDirection = b.getString("billDirection", billDirection);
      duplicateOnly = b.getBoolean("duplicateOnly", duplicateOnly);
      drillMode = b.getBoolean("drillMode", drillMode);
      drillYear = b.getInt("drillYear", drillYear);
      drillMonth = b.getInt("drillMonth", drillMonth);
      drillDay = b.getInt("drillDay", drillDay);
      heatMode[0] = b.getInt("heatMode", 0);
    }
    syncResult();
    show();
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    b.putInt("monthShift", monthShift);
    b.putInt("selectedYear", selectedYear);
    b.putInt("selectedMonth", selectedMonth);
    b.putInt("selectedDay", selectedDay);
    b.putString("billSearch", billSearch);
    b.putString("billDirection", billDirection);
    b.putBoolean("duplicateOnly", duplicateOnly);
    b.putBoolean("drillMode", drillMode);
    b.putInt("drillYear", drillYear);
    b.putInt("drillMonth", drillMonth);
    b.putInt("drillDay", drillDay);
    b.putInt("heatMode", heatMode[0]);
    super.onSaveInstanceState(b);
  }

  @Override
  protected void onResume() {
    super.onResume(); if (AppearanceSettings.refreshIfChanged(this)) return;
    if (body != null) show();
  }

  @Override
  public void finish() {
    syncResult();
    super.finish();
  }

  private void show() {
    palette();
    getWindow().setStatusBarColor(background);
    getWindow().setNavigationBarColor(background);
    getWindow().getDecorView().setSystemUiVisibility(
        dark ? 0 : (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR));
    LinearLayout root = col();
    root.setBackgroundColor(background);
    SystemBars.apply(root);
    setContentView(root);

    if (drillMode) {
      Calendar start = Calendar.getInstance();
      start.clear();
      start.set(drillYear, drillMonth, drillDay > 0 ? drillDay : 1, 0, 0, 0);
      String period = new SimpleDateFormat("yyyy年 M月 d日", Locale.CHINA).format(start.getTime());
      root.addView(toolbar(period + " 账单", null));
    } else {
      Calendar today = Calendar.getInstance();
      Calendar displayed = Calendar.getInstance();
      displayed.set(Calendar.DAY_OF_MONTH, 1);
      displayed.add(Calendar.MONTH, monthShift);
      ensureSelectedDate(displayed);
      boolean isTodaySelected = monthShift == 0
          && selectedYear == today.get(Calendar.YEAR)
          && selectedMonth == today.get(Calendar.MONTH)
          && selectedDay == today.get(Calendar.DAY_OF_MONTH);
      View todayBtn = null;
      if (!isTodaySelected) {
        TextView btn = label("今", 13, onPrimaryContainer, true);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(shape(primaryContainer, 16));
        btn.setContentDescription("回到今天");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(32), dp(32));
        lp.rightMargin = dp(12);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(v -> {
          Calendar now = Calendar.getInstance();
          monthShift = 0;
          selectedYear = now.get(Calendar.YEAR);
          selectedMonth = now.get(Calendar.MONTH);
          selectedDay = now.get(Calendar.DAY_OF_MONTH);
          syncResult();
          show();
        });
        todayBtn = btn;
      }
      root.addView(toolbar("收支日历", todayBtn));
    }

    ScrollView scroll = new ScrollView(this);
    mainScroll = scroll;
    scroll.setFillViewport(false);
    scroll.setClipToPadding(false);
    body = col();
    pad(body, 12, 4, 12, 24);
    scroll.addView(body);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    if (drillMode) {
      showDayBills();
    } else {
      showCalendarPage();
    }
  }

  private void showCalendarPage() {
    Calendar start = Calendar.getInstance();
    start.set(Calendar.DAY_OF_MONTH, 1);
    start.set(Calendar.HOUR_OF_DAY, 0);
    start.set(Calendar.MINUTE, 0);
    start.set(Calendar.SECOND, 0);
    start.set(Calendar.MILLISECOND, 0);
    start.add(Calendar.MONTH, monthShift);
    ensureSelectedDate(start);

    Calendar end = (Calendar) start.clone();
    end.add(Calendar.MONTH, 1);
    int dayCount = start.getActualMaximum(Calendar.DAY_OF_MONTH);
    BigDecimal[] dayIncome = new BigDecimal[dayCount];
    BigDecimal[] dayExpense = new BigDecimal[dayCount];
    java.util.Arrays.fill(dayIncome, BigDecimal.ZERO);
    java.util.Arrays.fill(dayExpense, BigDecimal.ZERO);
    BigDecimal monthIncome = BigDecimal.ZERO;
    BigDecimal monthExpense = BigDecimal.ZERO;

    Map<String, CategoryStore.Category> categories = new HashMap<>();
    ArrayList<JSONObject> selectedDayBills = new ArrayList<>();
    BigDecimal selectedIncome = BigDecimal.ZERO;
    BigDecimal selectedExpense = BigDecimal.ZERO;

    CurrencyStore.getBaseCurrency(this);
    String activeBookId = BookStore.getActiveBookId(this);
    try (Ledger db = new Ledger(this)) {
      SQLiteDatabase readDb = db.getReadableDatabase();
      categories = CategoryStore.byId(readDb);
      Map<String, String> accountNames = billSearch.isEmpty() ? null : loadAccountNames(readDb);
      boolean hasCurrencies = hasTable(readDb, "currencies");
      try (Cursor c = readDb.rawQuery(
          "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time DESC,id",
          new String[]{Long.toString(start.getTimeInMillis()), Long.toString(end.getTimeInMillis())})) {
        while (c.moveToNext()) {
          try {
            JSONObject item = new JSONObject(c.getString(0));
            if (!BookStore.billMatchesBook(item, activeBookId)) continue;
            if (!billMatches(item, accountNames)) continue;
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(item.getLong("transactionTime"));
            int dayOfMonth = cal.get(Calendar.DAY_OF_MONTH);
            int idx = dayOfMonth - 1;
            if (idx < 0 || idx >= dayCount) continue;
            BigDecimal inc = BillAccounting.income(item);
            BigDecimal exp = BillAccounting.expense(item);
            String billCurrency = item.optString("currency", "").trim();
            if (hasCurrencies) {
              if (inc.signum() != 0) inc = CurrencyStore.convertToBase(readDb, inc, billCurrency);
              if (exp.signum() != 0) exp = CurrencyStore.convertToBase(readDb, exp, billCurrency);
            }
            dayIncome[idx] = dayIncome[idx].add(inc);
            dayExpense[idx] = dayExpense[idx].add(exp);
            monthIncome = monthIncome.add(inc);
            monthExpense = monthExpense.add(exp);
            if (dayOfMonth == selectedDay) {
              selectedDayBills.add(item);
              selectedIncome = selectedIncome.add(inc);
              selectedExpense = selectedExpense.add(exp);
            }
          } catch (Exception ignored) {}
        }
      }
    }

    // Clean header switcher card
    LinearLayout calendarCard = col();
    calendarCard.setBackground(segmentedShape(surface, 3));
    pad(calendarCard, 12, 10, 12, 12);

    LinearLayout switcher = row();
    ImageButton prev = new ImageButton(this);
    prev.setImageResource(R.drawable.reference_ic_arrow_left);
    prev.setImageTintList(ColorStateList.valueOf(accent));
    prev.setBackgroundColor(Color.TRANSPARENT);
    prev.setContentDescription("上个月");
    prev.setOnClickListener(v -> {
      monthShift--;
      selectedDay = 0;
      syncResult();
      show();
    });
    switcher.addView(prev, new LinearLayout.LayoutParams(dp(40), dp(40)));

    TextView monthTitle = label(
        new SimpleDateFormat("yyyy年 M月", Locale.CHINA).format(start.getTime()), 16, text, true);
    monthTitle.setGravity(Gravity.CENTER);
    switcher.addView(monthTitle, new LinearLayout.LayoutParams(0, dp(40), 1));

    ImageButton next = new ImageButton(this);
    next.setImageResource(R.drawable.reference_ic_arrow_right);
    next.setImageTintList(ColorStateList.valueOf(accent));
    next.setBackgroundColor(Color.TRANSPARENT);
    next.setContentDescription("下个月");
    next.setOnClickListener(v -> {
      monthShift++;
      selectedDay = 0;
      syncResult();
      show();
    });
    switcher.addView(next, new LinearLayout.LayoutParams(dp(40), dp(40)));
    calendarCard.addView(switcher);

    // Month summary line matching detail_calendar_header tv_info (11.5-12sp)
    TextView monthInfo = label(
        "月收入 ¥" + money(monthIncome)
            + "  ·  月支出 ¥" + money(monthExpense)
            + "  ·  结余 ¥" + money(monthIncome.subtract(monthExpense)),
        12, muted, false);
    monthInfo.setGravity(Gravity.CENTER);
    monthInfo.setSingleLine(true);
    monthInfo.setEllipsize(TextUtils.TruncateAt.END);
    pad(monthInfo, 4, 2, 4, 8);
    calendarCard.addView(monthInfo);

    // Heat-map filter chips (32dp height, 13sp)
    LinearLayout chipRow = row();
    chipRow.setGravity(Gravity.CENTER);
    String[] modeNames = {"普通", "支出", "收入", "结余"};
    for (int m = 0; m < modeNames.length; m++) {
      final int selectedMode = m;
      boolean active = heatMode[0] == m;
      TextView chip = label(modeNames[m], 13, active ? onPrimaryContainer : muted, active);
      chip.setGravity(Gravity.CENTER);
      chip.setBackground(shape(active ? primaryContainer : surfaceContainer, 16));
      chip.setContentDescription(modeNames[m] + "热力显示");
      pad(chip, 12, 0, 12, 0);
      chip.setOnClickListener(v -> {
        heatMode[0] = selectedMode;
        show();
      });
      LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, dp(32), 1);
      if (m + 1 < modeNames.length) cp.rightMargin = dp(6);
      chipRow.addView(chip, cp);
    }
    calendarCard.addView(chipRow);
    gap(calendarCard, 8);

    // Compute peak for heat mode
    BigDecimal peak = BigDecimal.ZERO;
    for (int i = 0; i < dayCount; i++) {
      BigDecimal v = heatMode[0] == 1 ? dayExpense[i]
          : heatMode[0] == 2 ? dayIncome[i] : dayIncome[i].subtract(dayExpense[i]).abs();
      if (v.abs().compareTo(peak) > 0) peak = v.abs();
    }
    final BigDecimal maxHeat = peak;

    TableLayout table = new TableLayout(this);
    table.setStretchAllColumns(true);
    String[] weekdays = {"一", "二", "三", "四", "五", "六", "日"};
    TableRow weekHeader = new TableRow(this);
    for (String weekday : weekdays) {
      TextView wd = label(weekday, 12, muted, false);
      wd.setGravity(Gravity.CENTER);
      weekHeader.addView(wd, new TableRow.LayoutParams(0, dp(28), 1));
    }
    table.addView(weekHeader);

    Calendar today = Calendar.getInstance();
    int prefix = (start.get(Calendar.DAY_OF_WEEK) + 5) % 7;
    int totalCells = prefix + dayCount;
    for (int r = 0; r < (totalCells + 6) / 7; r++) {
      TableRow weekRow = new TableRow(this);
      for (int c = 0; c < 7; c++) {
        int dayNum = r * 7 + c - prefix + 1;
        LinearLayout cell = col();
        cell.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        if (dayNum > 0 && dayNum <= dayCount) {
          boolean isSelected = dayNum == selectedDay;
          boolean isToday = today.get(Calendar.YEAR) == start.get(Calendar.YEAR)
              && today.get(Calendar.MONTH) == start.get(Calendar.MONTH)
              && today.get(Calendar.DAY_OF_MONTH) == dayNum;

          int tileBg = isSelected ? surfaceHigh : surfaceContainer;
          if (!isSelected && heatMode[0] != 0 && maxHeat.signum() > 0) {
            BigDecimal v = heatMode[0] == 1 ? dayExpense[dayNum - 1]
                : heatMode[0] == 2 ? dayIncome[dayNum - 1]
                : dayIncome[dayNum - 1].subtract(dayExpense[dayNum - 1]);
            if (v.signum() != 0) {
              int tint = heatMode[0] == 1 || (heatMode[0] == 3 && v.signum() < 0)
                  ? amountRed : amountGreen;
              float intensity = v.abs().divide(maxHeat, 4, RoundingMode.HALF_UP).floatValue();
              tileBg = androidx.core.graphics.ColorUtils.blendARGB(
                  surfaceContainer, tint, 0.12f + 0.28f * intensity);
            }
          }
          GradientDrawable tile = shape(tileBg, 10);
          if (isSelected) {
            tile.setStroke(dp(1), accent);
          }
          cell.setBackground(tile);
          pad(cell, 2, 4, 2, 3);

          // Day number with selected pill (#35618E light / #184974 dark + #A0CAFD text)
          TextView num = label(
              String.valueOf(dayNum),
              12,
              isSelected ? (dark ? accent : Color.WHITE) : (isToday ? accent : text),
              isSelected || isToday);
          num.setGravity(Gravity.CENTER);
          if (isSelected) {
            num.setBackground(shape(dark ? primaryContainer : accent, 10));
          }
          LinearLayout.LayoutParams numLp = new LinearLayout.LayoutParams(dp(26), dp(20));
          numLp.bottomMargin = dp(2);
          cell.addView(num, numLp);

          addCellAmount(cell, dayIncome[dayNum - 1], amountGreen, "+");
          addCellAmount(cell, dayExpense[dayNum - 1], amountRed, "−");

          cell.setContentDescription(
              dayNum + "日，收入" + money(dayIncome[dayNum - 1])
                  + "元，支出" + money(dayExpense[dayNum - 1]) + "元，点击查看当日账单");
          cell.setOnClickListener(v -> {
            selectedYear = start.get(Calendar.YEAR);
            selectedMonth = start.get(Calendar.MONTH);
            selectedDay = dayNum;
            show();
          });
        }
        TableRow.LayoutParams cellLp = new TableRow.LayoutParams(0, dp(56), 1);
        cellLp.setMargins(dp(2), dp(2), dp(2), dp(2));
        weekRow.addView(cell, cellLp);
      }
      table.addView(weekRow);
    }
    calendarCard.addView(table);
    body.addView(calendarCard);
    gap(body, 10);

    // Segmented daily bill summary + grouped bill cards below
    Calendar selectedCal = (Calendar) start.clone();
    selectedCal.set(Calendar.DAY_OF_MONTH, selectedDay);
    String dayHeading = new SimpleDateFormat("M月d日 E", Locale.CHINA).format(selectedCal.getTime())
        + " · 共 " + selectedDayBills.size() + " 笔";
    renderSegmentedDayBills(dayHeading, selectedIncome, selectedExpense, selectedDayBills, categories);
  }

  private void addCellAmount(LinearLayout cell, BigDecimal amount, int color, String sign) {
    if (amount.signum() == 0) return;
    TextView value = new TextView(this);
    value.setText((amount.signum() < 0 ? ("−".equals(sign) ? "+" : "−") : sign)
        + money(amount.abs()));
    value.setTextColor(color);
    value.setTextSize(10);
    value.setSingleLine(true);
    value.setGravity(Gravity.CENTER);
    value.setAutoSizeTextTypeUniformWithConfiguration(7, 10, 1, TypedValue.COMPLEX_UNIT_SP);
    cell.addView(value, new LinearLayout.LayoutParams(-1, dp(14)));
  }

  private void renderSegmentedDayBills(
      String dayHeading,
      BigDecimal income,
      BigDecimal expense,
      ArrayList<JSONObject> entries,
      Map<String, CategoryStore.Category> categories) {
    // Daily summary header (segmented top if entries exist, single otherwise)
    LinearLayout summaryCard = row();
    summaryCard.setMinimumHeight(dp(56));
    pad(summaryCard, 16, 10, 16, 10);
    summaryCard.setBackground(segmentedShape(surface, entries.isEmpty() ? 3 : 0));

    ImageView todayIcon = new ImageView(this);
    todayIcon.setImageResource(
        entries.isEmpty() ? R.drawable.reference_ic_today_empty : R.drawable.reference_ic_today);
    todayIcon.setImageTintList(ColorStateList.valueOf(muted));
    todayIcon.setBackground(shape(surfaceHigh, 14));
    pad(todayIcon, 5, 5, 5, 5);
    summaryCard.addView(todayIcon, new LinearLayout.LayoutParams(dp(28), dp(28)));

    TextView titleView = label(dayHeading, 13, muted, false);
    titleView.setSingleLine(true);
    titleView.setEllipsize(TextUtils.TruncateAt.END);
    pad(titleView, 10, 0, 6, 0);
    summaryCard.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1));

    if (income.signum() != 0) {
      summaryCard.addView(label("收 ", 11, muted, false));
      TextView incTv = label(money(income), 13, amountGreen, true);
      pad(incTv, 0, 0, 8, 0);
      summaryCard.addView(incTv);
    }
    summaryCard.addView(label("支 ", 11, muted, false));
    summaryCard.addView(label(money(expense), 13, amountRed, true));
    body.addView(summaryCard);

    if (entries.isEmpty()) {
      gap(body, 12);
      LinearLayout empty = col();
      empty.setGravity(Gravity.CENTER_HORIZONTAL);
      pad(empty, 24, 24, 24, 24);
      LottieAnimationView lottie = new LottieAnimationView(this);
      lottie.setAnimation("reference_puzzle.json");
      lottie.setRepeatCount(LottieDrawable.INFINITE);
      lottie.playAnimation();
      empty.addView(lottie, new LinearLayout.LayoutParams(dp(140), dp(140)));
      gap(empty, 8);
      TextView emptyMsg = label("当日暂无符合条件的账单", 13, muted, false);
      emptyMsg.setGravity(Gravity.CENTER);
      empty.addView(emptyMsg);
      body.addView(empty);
      return;
    }

    for (int i = 0; i < entries.size(); i++) {
      gap(body, 2);
      int mode = (i == entries.size() - 1) ? 2 : 1;
      JSONObject item = entries.get(i);
      body.addView(new SwipeDeleteRow(
          this,
          buildBillRow(item, categories, mode),
          () -> confirmBillDeletion(item)));
    }
  }

  private View buildBillRow(JSONObject item, Map<String, CategoryStore.Category> categories, int segMode) {
    long time = item.optLong("transactionTime");
    String code = item.optString("category");
    String name = CategoryStore.displayName(categories, code);
    String who = item.optString("merchant_name");
    if (who.isEmpty()) who = item.optString("product_name");
    if (who.isEmpty()) who = name;
    if (BillAccounting.refund(item)) who = "退款 · " + who;
    String source = item.optString("paymentSource");
    String txType = item.optString("transactionType");
    boolean incoming = "income".equals(txType);
    boolean transfer = "transfer".equals(txType);
    String amountText = (transfer ? "↔" : incoming ? "+" : "−") + "¥" + item.optString("amount");
    int amountColor = transfer ? text : incoming ? amountGreen : amountRed;

    LinearLayout card = row();
    card.setMinimumHeight(dp(60));
    pad(card, 16, 10, 16, 10);
    card.setBackground(segmentedShape(surface, segMode));
    card.setClickable(true);
    card.setFocusable(true);
    card.setOnClickListener(v -> billDetail(item));

    ImageView icon = new ImageView(this);
    icon.setImageResource(CategoryStore.iconResource(categories, code, incoming));
    int iconTint = transfer
        ? muted
        : incoming ? Color.parseColor(dark ? "#4DDAC8" : "#006A60")
                   : Color.parseColor(dark ? "#F2B8B5" : "#B3261E");
    int iconBg = transfer
        ? surfaceHigh
        : incoming ? Color.parseColor(dark ? "#005049" : "#D6EEEB")
                   : Color.parseColor(dark ? "#8C1D18" : "#F9DEDC");
    icon.setImageTintList(ColorStateList.valueOf(iconTint));
    icon.setBackground(shape(iconBg, 14));
    pad(icon, 5, 5, 5, 5);
    LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(28), dp(28));
    iconLp.rightMargin = dp(12);
    card.addView(icon, iconLp);

    LinearLayout info = col();
    LinearLayout firstLine = row();
    TextView titleView = label(who, 14, text, false);
    titleView.setSingleLine(true);
    titleView.setEllipsize(TextUtils.TruncateAt.END);
    firstLine.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1));

    TextView amtView = label(amountText, 14, amountColor, true);
    amtView.setSingleLine(true);
    LinearLayout.LayoutParams amtLp = new LinearLayout.LayoutParams(-2, -2);
    amtLp.leftMargin = dp(8);
    firstLine.addView(amtView, amtLp);
    info.addView(firstLine);

    String subText = timeOnly(time) + " · " + name
        + (item.optBoolean("isDuplicate") ? " · 疑似重复" : "");
    LinearLayout secondLine = row();
    LinearLayout.LayoutParams secondLp = new LinearLayout.LayoutParams(-1, -2);
    secondLp.topMargin = dp(3);
    TextView subView = label(subText, 12, muted, false);
    subView.setSingleLine(true);
    subView.setEllipsize(TextUtils.TruncateAt.END);
    secondLine.addView(subView, new LinearLayout.LayoutParams(0, -2, 1));
    if (!source.isEmpty()) {
      TextView srcView = label(source, 10, muted, false);
      srcView.setSingleLine(true);
      srcView.setEllipsize(TextUtils.TruncateAt.END);
      srcView.setMaxWidth(dp(110));
      LinearLayout.LayoutParams srcLp = new LinearLayout.LayoutParams(-2, -2);
      srcLp.leftMargin = dp(8);
      secondLine.addView(srcView, srcLp);
    }
    info.addView(secondLine, secondLp);

    card.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
    card.setContentDescription(who + "，" + subText + "，" + amountText);
    return card;
  }

  private void showDayBills() {
    Calendar start = Calendar.getInstance();
    start.clear();
    start.set(drillYear, drillMonth, drillDay > 0 ? drillDay : 1, 0, 0, 0);
    Calendar end = (Calendar) start.clone();
    end.add(Calendar.DAY_OF_MONTH, 1);
    String period = new SimpleDateFormat("yyyy年 M月 d日", Locale.CHINA).format(start.getTime());
    ArrayList<JSONObject> entries = new ArrayList<>();
    Map<String, CategoryStore.Category> categories = new HashMap<>();
    BigDecimal drillIncome = BigDecimal.ZERO, drillExpense = BigDecimal.ZERO;
    CurrencyStore.getBaseCurrency(this);
    String activeBookId = BookStore.getActiveBookId(this);
    try (Ledger db = new Ledger(this)) {
      SQLiteDatabase readDb = db.getReadableDatabase();
      categories = CategoryStore.byId(readDb);
      Map<String, String> accountNames = billSearch.isEmpty() ? null : loadAccountNames(readDb);
      boolean hasCurrencies = hasTable(readDb, "currencies");
      try (Cursor c = readDb.rawQuery(
          "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time DESC,id",
          new String[]{Long.toString(start.getTimeInMillis()), Long.toString(end.getTimeInMillis())})) {
        while (c.moveToNext()) {
          try {
            JSONObject item = new JSONObject(c.getString(0));
            if (!BookStore.billMatchesBook(item, activeBookId)) continue;
            if (!billMatches(item, accountNames)) continue;
            entries.add(item);
            BigDecimal inc = BillAccounting.income(item);
            BigDecimal exp = BillAccounting.expense(item);
            String billCurrency = item.optString("currency", "").trim();
            if (hasCurrencies) {
              if (inc.signum() != 0) inc = CurrencyStore.convertToBase(readDb, inc, billCurrency);
              if (exp.signum() != 0) exp = CurrencyStore.convertToBase(readDb, exp, billCurrency);
            }
            drillIncome = drillIncome.add(inc);
            drillExpense = drillExpense.add(exp);
          } catch (Exception ignored) {}
        }
      }
    }
    renderSegmentedDayBills(
        period + " · 共 " + entries.size() + " 笔",
        drillIncome,
        drillExpense,
        entries,
        categories);
  }

  private void billDetail(JSONObject bill) {
    BillDetailSheet.show(this, bill, () -> confirmBillDeletion(bill), this::show);
  }

  private void confirmBillDeletion(JSONObject bill) {
    String id = bill.optString("billId");
    new MaterialAlertDialogBuilder(this)
        .setTitle("删除这笔账单？")
        .setMessage(date(bill.optLong("transactionTime")) + " · ¥" + bill.optString("amount")
            + "\n删除后可在设置中的账单回收站恢复。" + AccountPosting.removalMessage(bill))
        .setNegativeButton("取消", null)
        .setPositiveButton("删除", (dialog, button) -> {
          try {
            int previousScrollY = mainScroll == null ? 0 : mainScroll.getScrollY();
            boolean deleted = BillRecycleBin.moveToTrash(this, id, bill);
            show();
            ScrollView refreshedScroll = mainScroll;
            if (refreshedScroll != null) {
              refreshedScroll.getViewTreeObserver().addOnGlobalLayoutListener(
                  new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                    @Override
                    public void onGlobalLayout() {
                      refreshedScroll.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                      if (mainScroll == refreshedScroll) {
                        refreshedScroll.scrollTo(0, previousScrollY);
                      }
                    }
                  });
            }
            if (deleted) {
              LedgerWidgets.refreshAll(this);
              Toast.makeText(this, "账单已删除", Toast.LENGTH_SHORT).show();
            } else {
              notice("账单不存在，或有关联退款及账单；请先处理退款或解除关联。");
            }
          } catch (android.database.SQLException ex) {
            notice("删除失败，请重试。");
          }
        }).show();
  }
}




