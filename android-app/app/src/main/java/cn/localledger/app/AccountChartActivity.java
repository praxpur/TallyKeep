package cn.localledger.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Full-screen asset trend & group breakdown chart reconstructed from current account balances
 * and linked bill history.
 */
public final class AccountChartActivity extends Activity {

  public static void start(Context context) {
    context.startActivity(new Intent(context, AccountChartActivity.class));
  }

  private static final int COLOR_ASSETS_LIGHT = 0xFF0D7A5F;
  private static final int COLOR_ASSETS_DARK = 0xFF5DD4B1;
  private static final int COLOR_LIABILITIES_LIGHT = 0xFFBA1A1A;
  private static final int COLOR_LIABILITIES_DARK = 0xFFFFB4AB;

  private SettingsUi ui;
  private LinearLayout body;
  private int rangeMonths = 6;
  private int selectedMonthIndex = -1;

  private BigDecimal netWorth = BigDecimal.ZERO;
  private BigDecimal totalAssets = BigDecimal.ZERO;
  private BigDecimal totalLiabilities = BigDecimal.ZERO;
  private String baseSymbol = "¥";
  private String[] monthLabels = new String[0];
  private BigDecimal[] netSeries = new BigDecimal[0];
  private BigDecimal[] assetSeries = new BigDecimal[0];
  private BigDecimal[] liabilitySeries = new BigDecimal[0];
  private final List<GroupSummary> groupSummaries = new ArrayList<>();

  private static final class GroupSummary {
    final String name;
    final int count;
    final BigDecimal net;
    final BigDecimal assets;
    final BigDecimal liabilities;

    GroupSummary(String name, int count, BigDecimal net, BigDecimal assets, BigDecimal liabilities) {
      this.name = name;
      this.count = count;
      this.net = net;
      this.assets = assets;
      this.liabilities = liabilities;
    }
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    AppearanceSettings.apply(this);
    super.onCreate(savedInstanceState);
    if (savedInstanceState != null) {
      rangeMonths = savedInstanceState.getInt("rangeMonths", 6);
      selectedMonthIndex = savedInstanceState.getInt("selectedMonthIndex", -1);
    }

    ui = SettingsUi.create(this);
    LinearLayout root = ui.applyWindow();
    root.addView(ui.toolbar("资产趋势与构成", this::finish), new LinearLayout.LayoutParams(-1, ui.dp(56)));

    ScrollView scroll = new ScrollView(this);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

    body = ui.col();
    ui.pad(body, 8, 8, 8, 24);
    scroll.addView(body);

    setContentView(root);
    loadAndRender();
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (!AppearanceSettings.refreshIfChanged(this)) {
      loadAndRender();
    }
  }

  @Override
  protected void onSaveInstanceState(Bundle outState) {
    super.onSaveInstanceState(outState);
    outState.putInt("rangeMonths", rangeMonths);
    outState.putInt("selectedMonthIndex", selectedMonthIndex);
  }

  private void loadAndRender() {
    loadData();
    render();
  }

  private void loadData() {
    netWorth = BigDecimal.ZERO;
    totalAssets = BigDecimal.ZERO;
    totalLiabilities = BigDecimal.ZERO;
    groupSummaries.clear();

    String baseCurrency = CurrencyStore.getBaseCurrency(this);
    baseSymbol = CurrencyStore.symbol(baseCurrency);

    Map<String, BigDecimal> nativeBalances = new LinkedHashMap<>();
    Map<String, BigDecimal> rawBalances = new LinkedHashMap<>();
    Map<String, BigDecimal> convertedBalances = new LinkedHashMap<>();
    Map<String, String> accountGroups = new LinkedHashMap<>();
    Map<String, String> accountCurrencies = new HashMap<>();
    HashSet<String> excludedNet = new HashSet<>();

    try (Ledger ledger = new Ledger(this)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      AccountOverviewController.initTables(db);
      AccountProfiles.ensure(db);
      CurrencyStore.ensure(db);

      try (Cursor pc = db.rawQuery(
          "SELECT account_id, include_in_net, currency FROM account_profiles", null)) {
        while (pc.moveToNext()) {
          String accountId = pc.getString(0);
          if (pc.getInt(1) == 0) {
            excludedNet.add(accountId);
          }
          String currency = CurrencyStore.normalizeCode(pc.getString(2));
          if (!currency.isEmpty()) {
            accountCurrencies.put(accountId, currency);
          }
        }
      }

      Map<String, BigDecimal> reservedMap = AccountBalances.reservedByAccount(db);
      try (Cursor c = db.rawQuery(
          "SELECT id, account_group, balance FROM asset_accounts ORDER BY sort_order, rowid",
          null)) {
        while (c.moveToNext()) {
          String id = c.getString(0);
          if (excludedNet.contains(id)) continue;
          String group = c.getString(1);
          if (group == null || group.trim().isEmpty()) group = "默认分组";
          try {
            BigDecimal base = MoneyValues.parse(c.getString(2), true);
            BigDecimal reserved = reservedMap.get(id);
            BigDecimal effective = reserved == null ? base : base.subtract(reserved);
            BigDecimal converted = CurrencyStore.convertToBase(
                db, effective, accountCurrencies.get(id));
            rawBalances.put(id, base);
            nativeBalances.put(id, effective);
            convertedBalances.put(id, converted);
            accountGroups.put(id, group);
            if (converted.signum() > 0) {
              totalAssets = totalAssets.add(converted);
            } else if (converted.signum() < 0) {
              totalLiabilities = totalLiabilities.add(converted.abs());
            }
          } catch (IllegalArgumentException ignored) {
          }
        }
      }
      netWorth = totalAssets.subtract(totalLiabilities);

      computeMonthlyTrend(db, nativeBalances, rawBalances, accountCurrencies);
    }

    buildGroupSummaries(convertedBalances, accountGroups);
  }

  private static boolean tableExists(SQLiteDatabase db, String name) {
    try (Cursor c = db.rawQuery(
        "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", new String[]{name})) {
      return c.moveToFirst();
    } catch (RuntimeException ignored) {
      return false;
    }
  }

  private void computeMonthlyTrend(
      SQLiteDatabase db,
      Map<String, BigDecimal> effectiveBalances,
      Map<String, BigDecimal> rawBalances,
      Map<String, String> accountCurrencies) {
    int count = rangeMonths;
    monthLabels = new String[count];
    netSeries = new BigDecimal[count];
    assetSeries = new BigDecimal[count];
    liabilitySeries = new BigDecimal[count];

    long[] monthEnds = new long[count];
    SimpleDateFormat labelFmt = new SimpleDateFormat("M月", Locale.CHINA);
    Calendar cal = Calendar.getInstance();
    cal.set(Calendar.DAY_OF_MONTH, 1);
    cal.set(Calendar.HOUR_OF_DAY, 0);
    cal.set(Calendar.MINUTE, 0);
    cal.set(Calendar.SECOND, 0);
    cal.set(Calendar.MILLISECOND, 0);

    for (int i = count - 1; i >= 0; i--) {
      Calendar end = (Calendar) cal.clone();
      end.add(Calendar.MONTH, 1);
      end.add(Calendar.MILLISECOND, -1);
      monthEnds[i] = end.getTimeInMillis();
      monthLabels[i] = labelFmt.format(cal.getTime());
      cal.add(Calendar.MONTH, -1);
    }

    // Reconstruct backwards from unreserved current balances across all balance-affecting histories.
    long earliestCutoff = count > 1 ? monthEnds[0] : Long.MAX_VALUE;
    String[] cutoffArg = new String[]{Long.toString(earliestCutoff)};
    List<BillDelta> deltas = new ArrayList<>();
    if (count > 1) {
      try (Cursor bc = db.rawQuery(
          "SELECT transaction_time, raw FROM bills WHERE transaction_time > ? ORDER BY transaction_time DESC",
          cutoffArg)) {
        while (bc.moveToNext()) {
          long time = bc.getLong(0);
          try {
            JSONObject bill = new JSONObject(bc.getString(1));
            if (!AccountPosting.linked(bill)) continue;
            int version = bill.optInt("accountPostingVersion", -1);
            if (version == 1) {
              String accId = bill.optString("accountId", "");
              if (rawBalances.containsKey(accId)) {
                deltas.add(new BillDelta(time, accId, AccountPosting.delta(bill)));
              }
            } else if (version == 2 || version == 3) {
              String fromId = bill.optString("fromAccountId", "");
              String toId = bill.optString("toAccountId", "");
              BigDecimal amt = MoneyValues.parse(bill.getString("amount"), false);
              if (rawBalances.containsKey(fromId)) {
                deltas.add(new BillDelta(time, fromId, amt.negate()));
              }
              if (rawBalances.containsKey(toId)) {
                deltas.add(new BillDelta(time, toId, amt));
              }
            }
          } catch (Exception ignored) {
          }
        }
      }

      if (tableExists(db, "account_reconciliations")) {
        try (Cursor rc = db.rawQuery(
            "SELECT created_at, account_id, difference FROM account_reconciliations WHERE created_at > ?",
            cutoffArg)) {
          while (rc.moveToNext()) {
            long time = rc.getLong(0);
            String accId = rc.getString(1);
            if (!rawBalances.containsKey(accId)) continue;
            try {
              BigDecimal diff = MoneyValues.parse(rc.getString(2), true);
              if (diff.signum() != 0) {
                deltas.add(new BillDelta(time, accId, diff));
              }
            } catch (IllegalArgumentException ignored) {
            }
          }
        }
      }

      if (tableExists(db, "reimbursement_batches")) {
        try (Cursor rbc = db.rawQuery(
            "SELECT occurred_at, account_id, reimbursed_amount FROM reimbursement_batches "
                + "WHERE occurred_at > ? AND account_id != ''",
            cutoffArg)) {
          while (rbc.moveToNext()) {
            long time = rbc.getLong(0);
            String accId = rbc.getString(1);
            if (!rawBalances.containsKey(accId)) continue;
            try {
              BigDecimal amt = MoneyValues.parse(rbc.getString(2), false);
              if (amt.signum() != 0) {
                deltas.add(new BillDelta(time, accId, amt));
              }
            } catch (IllegalArgumentException ignored) {
            }
          }
        }
      }

      if (tableExists(db, "loan_records")) {
        try (Cursor lc = db.rawQuery(
            "SELECT occurred_at, loan_type, principal_amount, account_id, bill_id FROM loan_records "
                + "WHERE occurred_at > ? AND account_id != ''",
            cutoffArg)) {
          while (lc.moveToNext()) {
            String billId = lc.getString(4);
            if (billId != null && !billId.trim().isEmpty()) continue;
            long time = lc.getLong(0);
            String loanType = lc.getString(1);
            String accId = lc.getString(3);
            if (!rawBalances.containsKey(accId)) continue;
            try {
              BigDecimal amt = MoneyValues.parse(lc.getString(2), false);
              if (amt.signum() == 0) continue;
              BigDecimal delta =
                  LoanStore.TYPE_LEND_OUT.equals(loanType)
                      ? amt.negate()
                      : (LoanStore.TYPE_BORROW_IN.equals(loanType) ? amt : BigDecimal.ZERO);
              if (delta.signum() != 0) {
                deltas.add(new BillDelta(time, accId, delta));
              }
            } catch (IllegalArgumentException ignored) {
            }
          }
        }
      }

      if (tableExists(db, "loan_repayments") && tableExists(db, "loan_records")) {
        try (Cursor lrc = db.rawQuery(
            "SELECT r.occurred_at, l.loan_type, r.amount, r.interest_amount, r.account_id, r.bill_id "
                + "FROM loan_repayments r JOIN loan_records l ON l.id = r.loan_id "
                + "WHERE r.occurred_at > ? AND r.account_id != ''",
            cutoffArg)) {
          while (lrc.moveToNext()) {
            String billId = lrc.getString(5);
            if (billId != null && !billId.trim().isEmpty()) continue;
            long time = lrc.getLong(0);
            String loanType = lrc.getString(1);
            String accId = lrc.getString(4);
            if (!rawBalances.containsKey(accId)) continue;
            try {
              BigDecimal principal = MoneyValues.parse(lrc.getString(2), false);
              BigDecimal interest = MoneyValues.parse(lrc.getString(3), false);
              BigDecimal cashFlow = principal.add(interest);
              if (cashFlow.signum() == 0) continue;
              BigDecimal delta =
                  LoanStore.TYPE_LEND_OUT.equals(loanType)
                      ? cashFlow
                      : (LoanStore.TYPE_BORROW_IN.equals(loanType) ? cashFlow.negate() : BigDecimal.ZERO);
              if (delta.signum() != 0) {
                deltas.add(new BillDelta(time, accId, delta));
              }
            } catch (IllegalArgumentException ignored) {
            }
          }
        }
      }

      Collections.sort(deltas, (a, b) -> Long.compare(b.time, a.time));
    }

    // Rightmost point (current month) reflects current effective balances (including active installment reserved).
    recordMonthPoint(count - 1, db, effectiveBalances, accountCurrencies);

    Map<String, BigDecimal> running = new HashMap<>(rawBalances);
    int deltaIdx = 0;

    for (int i = count - 2; i >= 0; i--) {
      long cutoff = monthEnds[i];
      while (deltaIdx < deltas.size() && deltas.get(deltaIdx).time > cutoff) {
        BillDelta d = deltas.get(deltaIdx++);
        BigDecimal prev = running.get(d.accountId);
        if (prev != null) {
          running.put(d.accountId, prev.subtract(d.delta));
        }
      }
      recordMonthPoint(i, db, running, accountCurrencies);
    }

    if (selectedMonthIndex < 0 || selectedMonthIndex >= count) {
      selectedMonthIndex = count - 1;
    }
  }

  private void recordMonthPoint(
      int index,
      SQLiteDatabase db,
      Map<String, BigDecimal> balances,
      Map<String, String> accountCurrencies) {
    BigDecimal assets = BigDecimal.ZERO;
    BigDecimal liabilities = BigDecimal.ZERO;
    for (Map.Entry<String, BigDecimal> entry : balances.entrySet()) {
      BigDecimal val = CurrencyStore.convertToBase(
          db, entry.getValue(), accountCurrencies.get(entry.getKey()));
      if (val.signum() > 0) assets = assets.add(val);
      else if (val.signum() < 0) liabilities = liabilities.add(val.abs());
    }
    assetSeries[index] = assets;
    liabilitySeries[index] = liabilities;
    netSeries[index] = assets.subtract(liabilities);
  }

  private static final class BillDelta {
    final long time;
    final String accountId;
    final BigDecimal delta;

    BillDelta(long time, String accountId, BigDecimal delta) {
      this.time = time;
      this.accountId = accountId;
      this.delta = delta;
    }
  }

  private void buildGroupSummaries(
      Map<String, BigDecimal> balances, Map<String, String> accountGroups) {
    Map<String, BigDecimal> groupAssets = new LinkedHashMap<>();
    Map<String, BigDecimal> groupLiabilities = new LinkedHashMap<>();
    Map<String, Integer> groupCounts = new LinkedHashMap<>();

    for (Map.Entry<String, BigDecimal> entry : balances.entrySet()) {
      String group = accountGroups.get(entry.getKey());
      BigDecimal val = entry.getValue();
      groupCounts.put(group, groupCounts.getOrDefault(group, 0) + 1);
      if (val.signum() >= 0) {
        groupAssets.put(group, groupAssets.getOrDefault(group, BigDecimal.ZERO).add(val));
        groupLiabilities.putIfAbsent(group, BigDecimal.ZERO);
      } else {
        groupLiabilities.put(group, groupLiabilities.getOrDefault(group, BigDecimal.ZERO).add(val.abs()));
        groupAssets.putIfAbsent(group, BigDecimal.ZERO);
      }
    }

    for (String group : groupCounts.keySet()) {
      BigDecimal a = groupAssets.getOrDefault(group, BigDecimal.ZERO);
      BigDecimal l = groupLiabilities.getOrDefault(group, BigDecimal.ZERO);
      groupSummaries.add(new GroupSummary(group, groupCounts.get(group), a.subtract(l), a, l));
    }
    Collections.sort(groupSummaries, (x, y) -> y.assets.add(y.liabilities).compareTo(x.assets.add(x.liabilities)));
  }

  private int colorAssets() {
    return ui.dark ? COLOR_ASSETS_DARK : COLOR_ASSETS_LIGHT;
  }

  private int colorLiabilities() {
    return ui.dark ? COLOR_LIABILITIES_DARK : COLOR_LIABILITIES_LIGHT;
  }

  private CharSequence splitMoney(BigDecimal value, int integerSp, int decimalSp) {
    String raw = baseSymbol + formatMoney(value);
    SpannableString span = new SpannableString(raw);
    int dot = raw.lastIndexOf('.');
    if (dot > 0) {
      span.setSpan(new AbsoluteSizeSpan(integerSp, true), 0, dot, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      span.setSpan(new AbsoluteSizeSpan(decimalSp, true), dot, raw.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    return span;
  }

  private void render() {
    body.removeAllViews();
    int cAssets = colorAssets();
    int cLiabilities = colorLiabilities();

    // 1. Summary card: Net worth, Total Assets, Total Liabilities
    LinearLayout summaryCard = ui.col();
    summaryCard.setBackground(ui.shape(ui.surface, 16));
    ui.pad(summaryCard, 16, 16, 16, 16);

    summaryCard.addView(ui.label("净资产", 12, ui.muted, false));
    TextView netView = ui.label("", 26, ui.text, true);
    netView.setText(splitMoney(netWorth, 26, 14));
    ui.pad(netView, 0, 2, 0, 14);
    summaryCard.addView(netView);

    LinearLayout metricsRow = ui.row();
    LinearLayout assetCol = ui.col();
    assetCol.addView(ui.label("总资产", 12, ui.muted, false));
    TextView assetVal = ui.label(baseSymbol + formatMoney(totalAssets), 15, cAssets, true);
    ui.pad(assetVal, 0, 2, 0, 0);
    assetCol.addView(assetVal);
    metricsRow.addView(assetCol, new LinearLayout.LayoutParams(0, -2, 1));

    LinearLayout liabCol = ui.col();
    liabCol.addView(ui.label("总负债", 12, ui.muted, false));
    TextView liabVal = ui.label(baseSymbol + formatMoney(totalLiabilities), 15, cLiabilities, true);
    ui.pad(liabVal, 0, 2, 0, 0);
    liabCol.addView(liabVal);
    metricsRow.addView(liabCol, new LinearLayout.LayoutParams(0, -2, 1));

    summaryCard.addView(metricsRow);
    body.addView(summaryCard);
    ui.gap(body, 12);

    // 2. Trend chart card
    LinearLayout trendCard = ui.col();
    trendCard.setBackground(ui.shape(ui.surface, 16));
    ui.pad(trendCard, 16, 16, 16, 16);

    LinearLayout trendHeader = ui.row();
    trendHeader.addView(ui.label("资产趋势", 15, ui.text, true), new LinearLayout.LayoutParams(0, -2, 1));
    trendHeader.addView(rangePill("近6个月", 6));
    View pillSpacer = new View(this);
    trendHeader.addView(pillSpacer, new LinearLayout.LayoutParams(ui.dp(8), 1));
    trendHeader.addView(rangePill("近12个月", 12));
    trendCard.addView(trendHeader);
    ui.gap(trendCard, 10);

    TextView selectedInfo = ui.label(selectedMonthText(), 12, ui.muted, false);
    trendCard.addView(selectedInfo);
    ui.gap(trendCard, 8);

    TrendChartView chartView = new TrendChartView(
        this,
        monthLabels,
        netSeries,
        assetSeries,
        liabilitySeries,
        selectedMonthIndex,
        ui.accent,
        cAssets,
        cLiabilities,
        ui.muted,
        index -> {
          selectedMonthIndex = index;
          selectedInfo.setText(selectedMonthText());
        });
    trendCard.addView(chartView, new LinearLayout.LayoutParams(-1, ui.dp(200)));
    ui.gap(trendCard, 10);

    LinearLayout legend = ui.row();
    legend.setGravity(Gravity.CENTER);
    legend.addView(legendItem("净资产", ui.accent));
    legend.addView(legendItem("总资产", cAssets));
    legend.addView(legendItem("总负债", cLiabilities));
    trendCard.addView(legend);

    body.addView(trendCard);

    // 3. Asset group breakdown segmented cards
    body.addView(ui.sectionTitle("分组资产分布"));

    if (groupSummaries.isEmpty()) {
      LinearLayout emptyCard = ui.col();
      emptyCard.setBackground(ui.segmentedShape(ui.surface, 3));
      ui.pad(emptyCard, 16, 16, 16, 16);
      emptyCard.addView(ui.label("暂无计入净资产的账户数据", 13, ui.muted, false));
      body.addView(emptyCard);
    } else {
      BigDecimal grossTotal = BigDecimal.ZERO;
      for (GroupSummary g : groupSummaries) {
        grossTotal = grossTotal.add(g.assets).add(g.liabilities);
      }
      int n = groupSummaries.size();
      for (int i = 0; i < n; i++) {
        GroupSummary g = groupSummaries.get(i);
        int mode = n == 1 ? 3 : (i == 0 ? 0 : (i == n - 1 ? 2 : 1));
        LinearLayout rowCard = ui.col();
        rowCard.setBackground(ui.segmentedShape(ui.surface, mode));
        ui.pad(rowCard, 16, 12, 16, 12);

        BigDecimal volume = g.assets.add(g.liabilities);
        float ratio = grossTotal.signum() > 0
            ? volume.divide(grossTotal, 4, RoundingMode.HALF_UP).floatValue()
            : 0f;
        String pct = String.format(Locale.CHINA, "%.1f%%", ratio * 100f);

        LinearLayout rowTop = ui.row();
        rowTop.addView(
            ui.label(g.name + " (" + g.count + ")", 14, ui.text, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        int valColor = g.net.signum() < 0 ? cLiabilities : ui.text;
        rowTop.addView(ui.label(baseSymbol + formatMoney(g.net) + " · " + pct, 13, valColor, false));
        rowCard.addView(rowTop);
        ui.gap(rowCard, 8);

        LinearLayout barContainer = ui.row();
        barContainer.setBackground(ui.shape(ui.background, 4));
        int fillWidthPct = Math.max(2, Math.min(100, Math.round(ratio * 100f)));
        View fill = new View(this);
        fill.setBackground(ui.shape(g.net.signum() < 0 ? cLiabilities : ui.accent, 4));
        barContainer.addView(fill, new LinearLayout.LayoutParams(0, ui.dp(8), fillWidthPct));
        if (fillWidthPct < 100) {
          barContainer.addView(new View(this), new LinearLayout.LayoutParams(0, ui.dp(8), 100 - fillWidthPct));
        }
        rowCard.addView(barContainer, new LinearLayout.LayoutParams(-1, ui.dp(8)));

        body.addView(rowCard);
        if (i < n - 1) {
          ui.gap(body, 2);
        }
      }
    }
  }

  private View rangePill(String title, int months) {
    boolean active = rangeMonths == months;
    int activeTextColor = ui.dark ? 0xFF003258 : Color.WHITE;
    TextView pill = ui.label(title, 12, active ? activeTextColor : ui.accent, active);
    pill.setGravity(Gravity.CENTER);
    ui.pad(pill, 12, 6, 12, 6);
    GradientDrawable bg = ui.shape(active ? ui.accent : ui.background, 16);
    pill.setBackground(bg);
    pill.setOnClickListener(v -> {
      if (rangeMonths != months) {
        rangeMonths = months;
        selectedMonthIndex = -1;
        loadAndRender();
      }
    });
    return pill;
  }

  private View legendItem(String label, int color) {
    LinearLayout item = ui.row();
    ui.pad(item, 10, 0, 10, 0);
    View dot = new View(this);
    dot.setBackground(ui.shape(color, 4));
    LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(ui.dp(10), ui.dp(10));
    dp.rightMargin = ui.dp(5);
    item.addView(dot, dp);
    item.addView(ui.label(label, 12, ui.muted, false));
    return item;
  }

  private String selectedMonthText() {
    if (monthLabels.length == 0 || selectedMonthIndex < 0 || selectedMonthIndex >= monthLabels.length) {
      return "";
    }
    return monthLabels[selectedMonthIndex]
        + "  净资产 " + baseSymbol + formatMoney(netSeries[selectedMonthIndex])
        + "  资产 " + baseSymbol + formatMoney(assetSeries[selectedMonthIndex])
        + "  负债 " + baseSymbol + formatMoney(liabilitySeries[selectedMonthIndex]);
  }

  private static String formatMoney(BigDecimal value) {
    if (value == null) return "0.00";
    DecimalFormat df = new DecimalFormat("#,##0.00");
    return df.format(value.setScale(2, RoundingMode.HALF_UP));
  }

  /** Multi-series line chart for monthly net worth, assets, and liabilities. */
  private static final class TrendChartView extends View {
    interface OnSelect {
      void onSelect(int index);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String[] labels;
    private final BigDecimal[] net;
    private final BigDecimal[] assets;
    private final BigDecimal[] liabilities;
    private final int netColor;
    private final int assetColor;
    private final int liabColor;
    private final int mutedColor;
    private final OnSelect onSelect;
    private int selectedIndex;

    TrendChartView(
        Context context,
        String[] labels,
        BigDecimal[] net,
        BigDecimal[] assets,
        BigDecimal[] liabilities,
        int selectedIndex,
        int netColor,
        int assetColor,
        int liabColor,
        int mutedColor,
        OnSelect onSelect) {
      super(context);
      this.labels = labels;
      this.net = net;
      this.assets = assets;
      this.liabilities = liabilities;
      this.selectedIndex = selectedIndex;
      this.netColor = netColor;
      this.assetColor = assetColor;
      this.liabColor = liabColor;
      this.mutedColor = mutedColor;
      this.onSelect = onSelect;
      setClickable(true);
    }

    private float dp(float n) {
      return n * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
      super.onDraw(canvas);
      if (net == null || net.length == 0) return;

      float left = dp(10);
      float right = getWidth() - dp(10);
      float top = dp(14);
      float bottom = getHeight() - dp(28);
      float width = right - left;
      float height = bottom - top;
      if (width <= 0 || height <= 0) return;

      BigDecimal[] combined = new BigDecimal[net.length * 3];
      System.arraycopy(net, 0, combined, 0, net.length);
      System.arraycopy(assets, 0, combined, net.length, assets.length);
      System.arraycopy(liabilities, 0, combined, net.length * 2, liabilities.length);
      Statistics.SignedRange range = new Statistics.SignedRange(combined);

      float zeroY = top + height * range.fractionFromTop(BigDecimal.ZERO);
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(dp(1));
      paint.setColor(mutedColor);
      paint.setAlpha(90);
      canvas.drawLine(left, zeroY, right, zeroY, paint);
      paint.setAlpha(255);

      if (selectedIndex >= 0 && selectedIndex < net.length) {
        float sx = xFor(selectedIndex, left, width, net.length);
        paint.setColor(netColor);
        paint.setAlpha(70);
        canvas.drawLine(sx, top, sx, bottom, paint);
        paint.setAlpha(255);
      }

      drawSeries(canvas, assets, assetColor, range, left, width, top, height, false);
      drawSeries(canvas, liabilities, liabColor, range, left, width, top, height, false);
      drawSeries(canvas, net, netColor, range, left, width, top, height, true);

      paint.setStyle(Paint.Style.FILL);
      paint.setColor(mutedColor);
      paint.setTextSize(dp(10));
      paint.setTextAlign(Paint.Align.CENTER);
      int step = labels.length > 7 ? 2 : 1;
      for (int i = 0; i < labels.length; i++) {
        if (i % step == 0 || i == labels.length - 1) {
          float x = xFor(i, left, width, labels.length);
          canvas.drawText(labels[i], x, getHeight() - dp(6), paint);
        }
      }
      paint.setTextAlign(Paint.Align.LEFT);
    }

    private void drawSeries(
        Canvas canvas,
        BigDecimal[] series,
        int color,
        Statistics.SignedRange range,
        float left,
        float width,
        float top,
        float height,
        boolean primary) {
      if (series == null || series.length == 0) return;
      Path path = new Path();
      for (int i = 0; i < series.length; i++) {
        float x = xFor(i, left, width, series.length);
        float y = top + height * range.fractionFromTop(series[i]);
        if (i == 0) path.moveTo(x, y);
        else path.lineTo(x, y);
      }
      paint.setStyle(Paint.Style.STROKE);
      paint.setStrokeWidth(dp(primary ? 2.4f : 1.6f));
      paint.setColor(color);
      canvas.drawPath(path, paint);

      paint.setStyle(Paint.Style.FILL);
      for (int i = 0; i < series.length; i++) {
        float x = xFor(i, left, width, series.length);
        float y = top + height * range.fractionFromTop(series[i]);
        float r = dp(i == selectedIndex ? 4f : (primary ? 2.5f : 2f));
        canvas.drawCircle(x, y, r, paint);
      }
    }

    private static float xFor(int index, float left, float width, int count) {
      return count <= 1 ? left + width / 2f : left + width * index / (count - 1f);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
      if (net == null || net.length == 0) return super.onTouchEvent(event);
      int action = event.getActionMasked();
      if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
        float left = dp(10);
        float width = getWidth() - dp(20);
        int idx = width <= 0 ? 0 : Math.round((event.getX() - left) * (net.length - 1) / width);
        idx = Math.max(0, Math.min(net.length - 1, idx));
        if (idx != selectedIndex) {
          selectedIndex = idx;
          invalidate();
          if (onSelect != null) onSelect.onSelect(idx);
        }
        if (action == MotionEvent.ACTION_UP) performClick();
        return true;
      }
      return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
      super.performClick();
      return true;
    }
  }
}
