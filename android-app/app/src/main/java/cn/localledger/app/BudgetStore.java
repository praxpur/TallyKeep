package cn.localledger.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Budget definitions, period range calculations, scope matching, carry-over,
 * and same-period budget transfers, independent of legacy monthly_budgets.
 */
final class BudgetStore {
  static final String KIND_EXPENSES = "expenses";
  static final String KIND_INCOME = "income";
  static final String KIND_BALANCE = "balance";

  static final String PERIOD_MONTH = "month";
  static final String PERIOD_YEAR = "year";
  static final String PERIOD_WEEK = "week";
  static final String PERIOD_CUSTOM = "custom";

  private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999999999.99");
  private static final DateTimeFormatter DOT_DATE = DateTimeFormatter.ofPattern("yyyy.MM.dd", Locale.CHINA);
  private static final DateTimeFormatter SHORT_DOT_DATE = DateTimeFormatter.ofPattern("MM.dd", Locale.CHINA);

  private BudgetStore() {}

  static void ensure(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS budget_definitions("
            + "id TEXT PRIMARY KEY,"
            + "month TEXT NOT NULL,"
            + "name TEXT NOT NULL,"
            + "kind TEXT NOT NULL,"
            + "category_id TEXT NOT NULL DEFAULT '',"
            + "account_id TEXT NOT NULL DEFAULT '',"
            + "base_amount TEXT NOT NULL,"
            + "revision INTEGER NOT NULL DEFAULT 0,"
            + "period_type TEXT NOT NULL DEFAULT 'month',"
            + "start_date TEXT NOT NULL DEFAULT '',"
            + "end_date TEXT NOT NULL DEFAULT '',"
            + "icon_key TEXT NOT NULL DEFAULT '',"
            + "icon_color INTEGER NOT NULL DEFAULT 0,"
            + "carry_over INTEGER NOT NULL DEFAULT 0,"
            + "carried_amount TEXT NOT NULL DEFAULT '0.00',"
            + "show_home INTEGER NOT NULL DEFAULT 1,"
            + "hidden INTEGER NOT NULL DEFAULT 0,"
            + "sort_order INTEGER NOT NULL DEFAULT 0)");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS budget_transfers("
            + "id TEXT PRIMARY KEY,"
            + "month TEXT NOT NULL,"
            + "from_id TEXT NOT NULL,"
            + "to_id TEXT NOT NULL,"
            + "amount TEXT NOT NULL,"
            + "created_at INTEGER NOT NULL)");
    db.execSQL("CREATE INDEX IF NOT EXISTS budget_definitions_month ON budget_definitions(month)");

    Set<String> cols = new HashSet<>();
    try (Cursor c = db.rawQuery("PRAGMA table_info(budget_definitions)", null)) {
      while (c.moveToNext()) cols.add(c.getString(1));
    }
    addColumnIfMissing(db, cols, "period_type", "TEXT NOT NULL DEFAULT 'month'");
    addColumnIfMissing(db, cols, "start_date", "TEXT NOT NULL DEFAULT ''");
    addColumnIfMissing(db, cols, "end_date", "TEXT NOT NULL DEFAULT ''");
    addColumnIfMissing(db, cols, "icon_key", "TEXT NOT NULL DEFAULT ''");
    addColumnIfMissing(db, cols, "icon_color", "INTEGER NOT NULL DEFAULT 0");
    addColumnIfMissing(db, cols, "carry_over", "INTEGER NOT NULL DEFAULT 0");
    addColumnIfMissing(db, cols, "carried_amount", "TEXT NOT NULL DEFAULT '0.00'");
    addColumnIfMissing(db, cols, "show_home", "INTEGER NOT NULL DEFAULT 1");
    addColumnIfMissing(db, cols, "hidden", "INTEGER NOT NULL DEFAULT 0");
    addColumnIfMissing(db, cols, "sort_order", "INTEGER NOT NULL DEFAULT 0");
  }

  private static void addColumnIfMissing(
      SQLiteDatabase db, Set<String> cols, String name, String def) {
    if (!cols.contains(name)) {
      db.execSQL("ALTER TABLE budget_definitions ADD COLUMN " + name + " " + def);
    }
  }

  static String month(String value) {
    try {
      YearMonth parsed = YearMonth.parse(value);
      if (parsed.getYear() < 1900 || parsed.getYear() > 2100 || !parsed.toString().equals(value)) {
        throw new IllegalArgumentException();
      }
      return value;
    } catch (Exception e) {
      throw new IllegalArgumentException("月份格式须为 yyyy-MM，年份为 1900–2100");
    }
  }

  static String periodType(String value) {
    if (value == null || value.trim().isEmpty()) return PERIOD_MONTH;
    String p = value.trim();
    if (PERIOD_MONTH.equals(p) || PERIOD_YEAR.equals(p) || PERIOD_WEEK.equals(p) || PERIOD_CUSTOM.equals(p)) {
      return p;
    }
    throw new IllegalArgumentException("预算周期无效");
  }

  static LocalDate parseIsoDate(String value) {
    try {
      LocalDate parsed = LocalDate.parse(value.trim());
      if (parsed.getYear() < 1900 || parsed.getYear() > 2100) {
        throw new IllegalArgumentException();
      }
      return parsed;
    } catch (Exception e) {
      throw new IllegalArgumentException("日期格式须为 yyyy-MM-dd，年份为 1900–2100");
    }
  }

  static BigDecimal money(String value) {
    try {
      BigDecimal amount = new BigDecimal(value.trim());
      if (amount.scale() > 2
          || amount.precision() > 18
          || amount.signum() < 0
          || amount.compareTo(MAX_AMOUNT) > 0) {
        throw new NumberFormatException();
      }
      return amount.setScale(2, RoundingMode.UNNECESSARY);
    } catch (Exception e) {
      throw new IllegalArgumentException("金额须为非负数，最多两位小数");
    }
  }

  static BigDecimal signedMoney(String value) {
    try {
      BigDecimal amount = new BigDecimal(value.trim());
      if (amount.scale() > 2
          || amount.precision() > 18
          || amount.abs().compareTo(MAX_AMOUNT) > 0) {
        throw new NumberFormatException();
      }
      return amount.setScale(2, RoundingMode.UNNECESSARY);
    } catch (Exception e) {
      throw new IllegalArgumentException("金额格式无效，最多两位小数");
    }
  }

  static BigDecimal targetMoney(String kind, String value) {
    return KIND_BALANCE.equals(kind) ? signedMoney(value) : money(value);
  }

  static boolean isCny(JSONObject bill) {
    String currency = bill.optString("currency", "").trim();
    if (currency.isEmpty()) currency = bill.optString("primaryCurrency", "").trim();
    return currency.isEmpty()
        || currency.equalsIgnoreCase("CNY")
        || currency.equalsIgnoreCase("RMB")
        || currency.equals("人民币")
        || currency.equals("元")
        || currency.equals("¥")
        || currency.equals("￥");
  }

  static String kindName(String kind) {
    return KIND_EXPENSES.equals(kind) ? "支出预算" : KIND_INCOME.equals(kind) ? "收入目标" : "结余目标";
  }

  static String periodLabel(String periodType, String kind) {
    boolean expense = KIND_EXPENSES.equals(kind);
    switch (periodType == null ? PERIOD_MONTH : periodType) {
      case PERIOD_YEAR:
        return expense ? "年预算" : "年目标";
      case PERIOD_WEEK:
        return expense ? "周预算" : "周目标";
      case PERIOD_CUSTOM:
        return "自定义";
      default:
        return expense ? "月预算" : "月目标";
    }
  }

  static String periodFrequencyLabel(String periodType) {
    switch (periodType == null ? PERIOD_MONTH : periodType) {
      case PERIOD_YEAR:
        return "每年";
      case PERIOD_WEEK:
        return "每周";
      case PERIOD_CUSTOM:
        return "自定义";
      default:
        return "每月";
    }
  }

  static PeriodRange resolvePeriod(String month, String periodType, String startDate, String endDate) {
    String pt = periodType(periodType);
    YearMonth ym = YearMonth.parse(month(month));
    LocalDate start;
    LocalDate end;
    if (PERIOD_YEAR.equals(pt)) {
      start = LocalDate.of(ym.getYear(), 1, 1);
      end = LocalDate.of(ym.getYear(), 12, 31);
    } else if (PERIOD_WEEK.equals(pt)) {
      if (startDate != null && !startDate.trim().isEmpty()) {
        start = parseIsoDate(startDate);
      } else {
        LocalDate anchor = LocalDate.now();
        if (!YearMonth.from(anchor).equals(ym)) anchor = ym.atDay(1);
        start = anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
      }
      end = (endDate != null && !endDate.trim().isEmpty()) ? parseIsoDate(endDate) : start.plusDays(6);
      if (end.isBefore(start)) throw new IllegalArgumentException("结束日期不能早于开始日期");
    } else if (PERIOD_CUSTOM.equals(pt)) {
      if (startDate == null || startDate.trim().isEmpty() || endDate == null || endDate.trim().isEmpty()) {
        throw new IllegalArgumentException("自定义周期须填写开始日期与结束日期");
      }
      start = parseIsoDate(startDate);
      end = parseIsoDate(endDate);
      if (end.isBefore(start)) throw new IllegalArgumentException("结束日期不能早于开始日期");
    } else {
      start = ym.atDay(1);
      end = ym.atEndOfMonth();
    }
    return new PeriodRange(start, end);
  }

  static final class PeriodRange {
    final LocalDate start;
    final LocalDate end;

    PeriodRange(LocalDate start, LocalDate end) {
      this.start = start;
      this.end = end;
    }

    long startMillis() {
      return start.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    long endExclusiveMillis() {
      return end.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    boolean overlapsMonth(YearMonth ym) {
      LocalDate ms = ym.atDay(1);
      LocalDate me = ym.atEndOfMonth();
      return !end.isBefore(ms) && !start.isAfter(me);
    }

    long totalDays() {
      return Math.max(1L, ChronoUnit.DAYS.between(start, end) + 1L);
    }

    long remainingDaysFrom(LocalDate today) {
      if (today.isBefore(start)) return totalDays();
      if (today.isAfter(end)) return 0L;
      return Math.max(1L, ChronoUnit.DAYS.between(today, end) + 1L);
    }

    float paceFraction(LocalDate today) {
      if (today.isBefore(start)) return 0f;
      if (today.isAfter(end)) return 1f;
      long elapsed = ChronoUnit.DAYS.between(start, today) + 1L;
      return Math.max(0f, Math.min(1f, (float) elapsed / (float) totalDays()));
    }

    String formatRange(boolean showYear) {
      DateTimeFormatter fmt = showYear ? DOT_DATE : SHORT_DOT_DATE;
      return start.format(fmt) + " - " + end.format(fmt);
    }
  }

  static final class Spec {
    String month;
    String name;
    String kind;
    String category = "";
    String account = "";
    String amount;
    String periodType = PERIOD_MONTH;
    String startDate = "";
    String endDate = "";
    String iconKey = "";
    int iconColor = 0;
    boolean carryOver = false;
    String carriedAmount = "0.00";
    boolean showHome = true;
    boolean hidden = false;
    int sortOrder = 0;
  }

  static final class TransferRecord {
    final String id, month, fromId, toId, fromName, toName;
    final BigDecimal amount;
    final long createdAt;

    TransferRecord(
        String id,
        String month,
        String fromId,
        String toId,
        String fromName,
        String toName,
        BigDecimal amount,
        long createdAt) {
      this.id = id;
      this.month = month;
      this.fromId = fromId;
      this.toId = toId;
      this.fromName = fromName;
      this.toName = toName;
      this.amount = amount;
      this.createdAt = createdAt;
    }
  }

  static final class Budget {
    final String id, month, name, kind, category, account;
    final BigDecimal base, adjustment, income, expense;
    final long revision;
    final String periodType, startDate, endDate, iconKey;
    final int iconColor, sortOrder;
    final boolean carryOver, showHome, hidden;
    final BigDecimal carried;

    Budget(
        String id,
        String month,
        String name,
        String kind,
        String category,
        String account,
        BigDecimal base,
        long revision,
        BigDecimal adjustment,
        BigDecimal income,
        BigDecimal expense) {
      this(
          id,
          month,
          name,
          kind,
          category,
          account,
          base,
          revision,
          adjustment,
          income,
          expense,
          PERIOD_MONTH,
          "",
          "",
          "",
          0,
          false,
          BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY),
          true,
          false,
          0);
    }

    Budget(
        String id,
        String month,
        String name,
        String kind,
        String category,
        String account,
        BigDecimal base,
        long revision,
        BigDecimal adjustment,
        BigDecimal income,
        BigDecimal expense,
        String periodType,
        String startDate,
        String endDate,
        String iconKey,
        int iconColor,
        boolean carryOver,
        BigDecimal carried,
        boolean showHome,
        boolean hidden,
        int sortOrder) {
      this.id = id;
      this.month = month;
      this.name = name;
      this.kind = kind;
      this.category = category == null ? "" : category;
      this.account = account == null ? "" : account;
      this.base = base;
      this.revision = revision;
      this.adjustment = adjustment;
      this.income = income;
      this.expense = expense;
      this.periodType = periodType == null || periodType.isEmpty() ? PERIOD_MONTH : periodType;
      this.startDate = startDate == null ? "" : startDate;
      this.endDate = endDate == null ? "" : endDate;
      this.iconKey = iconKey == null ? "" : iconKey;
      this.iconColor = iconColor;
      this.carryOver = carryOver;
      this.carried = carried == null ? BigDecimal.ZERO : carried;
      this.showHome = showHome;
      this.hidden = hidden;
      this.sortOrder = sortOrder;
    }

    BigDecimal goal() {
      return base.add(carried).add(adjustment);
    }

    BigDecimal actual() {
      return KIND_EXPENSES.equals(kind) ? expense : KIND_INCOME.equals(kind) ? income : income.subtract(expense);
    }

    BigDecimal remaining() {
      return goal().subtract(actual());
    }

    BigDecimal transferable() {
      return (KIND_EXPENSES.equals(kind) ? remaining().min(goal()) : goal()).max(BigDecimal.ZERO);
    }

    boolean overspent() {
      return KIND_EXPENSES.equals(kind) && remaining().signum() < 0;
    }

    boolean reached() {
      return !KIND_EXPENSES.equals(kind) && actual().compareTo(goal()) >= 0;
    }

    PeriodRange periodRange() {
      return resolvePeriod(month, periodType, startDate, endDate);
    }

    BigDecimal dailyBudget() {
      long days = periodRange().totalDays();
      return goal().divide(BigDecimal.valueOf(days), 2, RoundingMode.HALF_UP);
    }

    BigDecimal remainingDailyAvg(LocalDate today) {
      long remDays = periodRange().remainingDaysFrom(today);
      if (remDays <= 0L) return BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
      return remaining().divide(BigDecimal.valueOf(remDays), 2, RoundingMode.HALF_UP);
    }

    int progressPermille() {
      BigDecimal g = goal();
      BigDecimal a = actual();
      if (g.signum() <= 0) {
        if (KIND_EXPENSES.equals(kind)) {
          return a.signum() > 0 ? 1000 : 0;
        }
        return a.compareTo(g) >= 0 ? 1000 : 0;
      }
      if (a.signum() <= 0 && !KIND_BALANCE.equals(kind)) return 0;
      if (KIND_BALANCE.equals(kind) && a.signum() <= 0) return 0;
      if (a.compareTo(g) >= 0) return 1000;
      return a.multiply(new BigDecimal("1000"))
          .divide(g, 0, RoundingMode.HALF_UP)
          .intValue();
    }

    BigDecimal percent() {
      BigDecimal g = goal();
      BigDecimal a = actual();
      if (g.signum() <= 0) {
        return a.compareTo(g) >= 0 && a.signum() != 0 ? new BigDecimal("100.0") : BigDecimal.ZERO.setScale(1);
      }
      return a.multiply(new BigDecimal("100"))
          .divide(g, 1, RoundingMode.HALF_UP);
    }

    String scope() {
      return scopeWithLookups(Collections.emptyMap(), Collections.emptyMap());
    }

    String scopeWithAccounts(Map<String, String> accountNames) {
      return scopeWithLookups(Collections.emptyMap(), accountNames);
    }

    String scopeWithLookups(
        Map<String, CategoryStore.Category> categoryMap, Map<String, String> accountNames) {
      String catLabel;
      if (category.isEmpty()) {
        catLabel = "全部分类";
      } else {
        List<String> parts = splitTokens(category);
        List<String> names = new ArrayList<>();
        for (String p : parts) names.add(CategoryStore.displayName(categoryMap, p));
        catLabel = joinTruncated(names, 3);
      }
      String accLabel;
      if (account.isEmpty()) {
        accLabel = "全部账户";
      } else {
        List<String> parts = splitTokens(account);
        if (accountNames == null || accountNames.isEmpty()) {
          accLabel = parts.size() == 1 ? "指定账户" : parts.size() + " 个账户";
        } else {
          List<String> names = new ArrayList<>();
          for (String p : parts) names.add(accountNames.getOrDefault(p, "指定账户"));
          accLabel = joinTruncated(names, 2);
        }
      }
      return catLabel + " · " + accLabel;
    }

    Spec toSpec() {
      Spec s = new Spec();
      s.month = month;
      s.name = name;
      s.kind = kind;
      s.category = category;
      s.account = account;
      s.amount = base.toPlainString();
      s.periodType = periodType;
      s.startDate = startDate;
      s.endDate = endDate;
      s.iconKey = iconKey;
      s.iconColor = iconColor;
      s.carryOver = carryOver;
      s.carriedAmount = carried.toPlainString();
      s.showHome = showHome;
      s.hidden = hidden;
      s.sortOrder = sortOrder;
      return s;
    }
  }

  static List<String> splitTokens(String csv) {
    List<String> list = new ArrayList<>();
    if (csv == null || csv.trim().isEmpty()) return list;
    for (String part : csv.split(",")) {
      String trimmed = part.trim();
      if (!trimmed.isEmpty() && !list.contains(trimmed)) list.add(trimmed);
    }
    return list;
  }

  static String joinTokens(List<String> items) {
    if (items == null || items.isEmpty()) return "";
    List<String> clean = new ArrayList<>();
    for (String item : items) {
      String t = item == null ? "" : item.trim();
      if (!t.isEmpty() && !clean.contains(t)) clean.add(t);
    }
    return String.join(",", clean);
  }

  private static String joinTruncated(List<String> items, int limit) {
    if (items.size() <= limit) return String.join("、", items);
    List<String> sub = items.subList(0, limit);
    return String.join("、", sub) + " 等" + items.size() + "项";
  }

  static ContentValues definitionValues(
      String id,
      String month,
      String name,
      String kind,
      String category,
      String account,
      String amount,
      long revision) {
    Spec spec = new Spec();
    spec.month = month;
    spec.name = name;
    spec.kind = kind;
    spec.category = category;
    spec.account = account;
    spec.amount = amount;
    return definitionValues(id, spec, revision);
  }

  static ContentValues definitionValues(String id, Spec spec, long revision) {
    if (id == null || id.isEmpty()) throw new IllegalArgumentException("预算标识无效");
    String cleanMonth = month(spec.month);
    String title = spec.name == null ? "" : spec.name.trim();
    if (title.isEmpty() || title.length() > 80) throw new IllegalArgumentException("预算名称须为 1–80 字");
    if (!KIND_EXPENSES.equals(spec.kind) && !KIND_INCOME.equals(spec.kind) && !KIND_BALANCE.equals(spec.kind)) {
      throw new IllegalArgumentException("预算方向无效");
    }
    if (revision < 0 || revision >= Long.MAX_VALUE - 1) throw new IllegalArgumentException("预算版本无效");
    String pt = periodType(spec.periodType);
    String sDate = spec.startDate == null ? "" : spec.startDate.trim();
    String eDate = spec.endDate == null ? "" : spec.endDate.trim();
    if (PERIOD_WEEK.equals(pt) || PERIOD_CUSTOM.equals(pt)) {
      PeriodRange r = resolvePeriod(cleanMonth, pt, sDate, eDate);
      sDate = r.start.toString();
      eDate = r.end.toString();
    } else {
      sDate = "";
      eDate = "";
    }
    BigDecimal baseAmt = targetMoney(spec.kind, spec.amount);
    BigDecimal carriedAmt =
        (spec.carriedAmount == null || spec.carriedAmount.trim().isEmpty())
            ? BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY)
            : signedMoney(spec.carriedAmount);

    ContentValues v = new ContentValues();
    v.put("id", id);
    v.put("month", cleanMonth);
    v.put("name", title);
    v.put("kind", spec.kind);
    v.put("category_id", joinTokens(splitTokens(spec.category)));
    v.put("account_id", joinTokens(splitTokens(spec.account)));
    v.put("base_amount", baseAmt.toPlainString());
    v.put("revision", revision);
    v.put("period_type", pt);
    v.put("start_date", sDate);
    v.put("end_date", eDate);
    v.put("icon_key", spec.iconKey == null ? "" : spec.iconKey.trim());
    v.put("icon_color", spec.iconColor);
    v.put("carry_over", spec.carryOver ? 1 : 0);
    v.put("carried_amount", carriedAmt.toPlainString());
    v.put("show_home", spec.showHome ? 1 : 0);
    v.put("hidden", spec.hidden ? 1 : 0);
    v.put("sort_order", spec.sortOrder);
    return v;
  }

  static List<Budget> list(SQLiteDatabase db, String month) throws Exception {
    ensure(db);
    month(month);
    YearMonth viewYm = YearMonth.parse(month);
    List<String> ids = new ArrayList<>();
    try (Cursor c = db.rawQuery("SELECT id FROM budget_definitions ORDER BY sort_order, rowid", null)) {
      while (c.moveToNext()) ids.add(c.getString(0));
    }
    List<Budget> result = new ArrayList<>();
    for (String id : ids) {
      Budget b = read(db, id);
      if (belongsToViewMonth(b, month, viewYm)) result.add(b);
    }
    return result;
  }

  private static boolean belongsToViewMonth(Budget b, String month, YearMonth viewYm) {
    if (PERIOD_MONTH.equals(b.periodType)) return month.equals(b.month);
    if (PERIOD_YEAR.equals(b.periodType)) {
      return YearMonth.parse(b.month).getYear() == viewYm.getYear();
    }
    return b.periodRange().overlapsMonth(viewYm);
  }

  static List<Budget> listFiltered(
      SQLiteDatabase db,
      String month,
      String kindFilter,
      String periodFilter,
      boolean includeHidden)
      throws Exception {
    List<Budget> baseList = list(db, month);
    List<Budget> out = new ArrayList<>();
    for (Budget b : baseList) {
      if (!includeHidden && b.hidden) continue;
      if (kindFilter != null && !kindFilter.isEmpty() && !kindFilter.equals(b.kind)) continue;
      if (periodFilter != null
          && !periodFilter.isEmpty()
          && !"all".equals(periodFilter)
          && !periodFilter.equals(b.periodType)) {
        continue;
      }
      out.add(b);
    }
    return out;
  }

  static List<Budget> listHomeBudgets(SQLiteDatabase db, String month) throws Exception {
    List<Budget> baseList = list(db, month);
    List<Budget> out = new ArrayList<>();
    for (Budget b : baseList) {
      if (!b.hidden && b.showHome) out.add(b);
    }
    return out;
  }

  static Map<String, String> accountNames(SQLiteDatabase db) {
    Map<String, String> map = new LinkedHashMap<>();
    try (Cursor c = db.rawQuery("SELECT id, name FROM asset_accounts ORDER BY sort_order, rowid", null)) {
      while (c.moveToNext()) map.put(c.getString(0), c.getString(1));
    } catch (Exception ignored) {
    }
    try (Cursor c = db.rawQuery("SELECT id, raw FROM recycled_accounts", null)) {
      while (c.moveToNext()) {
        if (!map.containsKey(c.getString(0))) {
          try {
            map.put(c.getString(0), new JSONObject(c.getString(1)).optString("name", "已回收账户"));
          } catch (Exception ignored) {
          }
        }
      }
    } catch (Exception ignored) {
    }
    return map;
  }

  private static boolean matchesScope(String filterCsv, String actualValue) {
    if (filterCsv == null || filterCsv.isEmpty()) return true;
    String actual = actualValue == null ? "" : actualValue;
    if (!filterCsv.contains(",")) return filterCsv.equals(actual);
    return splitTokens(filterCsv).contains(actual);
  }

  private static boolean disjointScope(String aCsv, String bCsv) {
    if (aCsv == null || aCsv.isEmpty() || bCsv == null || bCsv.isEmpty()) return false;
    List<String> a = splitTokens(aCsv);
    List<String> b = splitTokens(bCsv);
    for (String item : a) {
      if (b.contains(item)) return false;
    }
    return true;
  }

  static Budget read(SQLiteDatabase db, String id) throws Exception {
    ensure(db);
    String month, name, kind, category, account, periodType, startDate, endDate, iconKey;
    BigDecimal base, carried;
    long revision;
    int iconColor, sortOrder;
    boolean carryOver, showHome, hidden;

    try (Cursor c =
        db.rawQuery(
            "SELECT month,name,kind,category_id,account_id,base_amount,revision,"
                + "period_type,start_date,end_date,icon_key,icon_color,"
                + "carry_over,carried_amount,show_home,hidden,sort_order "
                + "FROM budget_definitions WHERE id=?",
            new String[] {id})) {
      if (!c.moveToFirst()) throw new IllegalStateException("预算不存在");
      month = c.getString(0);
      name = c.getString(1);
      kind = c.getString(2);
      category = c.getString(3);
      account = c.getString(4);
      base = targetMoney(kind, c.getString(5));
      revision = c.getLong(6);
      periodType = periodType(c.getString(7));
      startDate = c.getString(8);
      endDate = c.getString(9);
      iconKey = c.getString(10);
      iconColor = c.getInt(11);
      carryOver = c.getInt(12) != 0;
      carried = signedMoney(c.getString(13));
      showHome = c.getInt(14) != 0;
      hidden = c.getInt(15) != 0;
      sortOrder = c.getInt(16);
    }

    BigDecimal adjustment = BigDecimal.ZERO;
    try (Cursor c =
        db.rawQuery(
            "SELECT from_id,to_id,amount FROM budget_transfers WHERE from_id=? OR to_id=?",
            new String[] {id, id})) {
      while (c.moveToNext()) {
        BigDecimal amount = money(c.getString(2));
        adjustment = adjustment.add(id.equals(c.getString(1)) ? amount : amount.negate());
      }
    }

    PeriodRange range = resolvePeriod(month, periodType, startDate, endDate);
    long start = range.startMillis();
    long end = range.endExclusiveMillis();
    BigDecimal income = BigDecimal.ZERO, expense = BigDecimal.ZERO;
    try (Cursor c =
        db.rawQuery(
            "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<?",
            new String[] {Long.toString(start), Long.toString(end)})) {
      while (c.moveToNext()) {
        JSONObject bill = new JSONObject(c.getString(0));
        JSONObject scope = bill;
        if (BillAccounting.refund(bill)) {
          try (Cursor parent =
              db.rawQuery(
                  "SELECT raw FROM bills WHERE id=?", new String[] {bill.optString("refundOf")})) {
            if (!parent.moveToFirst()) continue;
            scope = new JSONObject(parent.getString(0));
          }
        }
        if (!matchesScope(category, scope.optString("category"))) continue;
        if (!matchesScope(account, scope.optString("accountId"))) continue;
        if (!isCny(bill) || !isCny(scope)) continue;
        income = income.add(BillAccounting.income(bill));
        expense = expense.add(BillAccounting.expense(bill));
      }
    }
    return new Budget(
        id,
        month,
        name,
        kind,
        category,
        account,
        base,
        revision,
        adjustment,
        income,
        expense,
        periodType,
        range.start.toString(),
        range.end.toString(),
        iconKey,
        iconColor,
        carryOver,
        carried,
        showHome,
        hidden,
        sortOrder);
  }

  static List<JSONObject> listMatchingBills(SQLiteDatabase db, Budget b) throws Exception {
    ensure(db);
    PeriodRange range = b.periodRange();
    List<JSONObject> list = new ArrayList<>();
    try (Cursor c =
        db.rawQuery(
            "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time DESC",
            new String[] {Long.toString(range.startMillis()), Long.toString(range.endExclusiveMillis())})) {
      while (c.moveToNext()) {
        JSONObject bill = new JSONObject(c.getString(0));
        JSONObject scope = bill;
        if (BillAccounting.refund(bill)) {
          try (Cursor parent =
              db.rawQuery(
                  "SELECT raw FROM bills WHERE id=?", new String[] {bill.optString("refundOf")})) {
            if (!parent.moveToFirst()) continue;
            scope = new JSONObject(parent.getString(0));
          }
        }
        if (!matchesScope(b.category, scope.optString("category"))) continue;
        if (!matchesScope(b.account, scope.optString("accountId"))) continue;
        if (!isCny(bill) || !isCny(scope)) continue;
        if (KIND_EXPENSES.equals(b.kind) && BillAccounting.expense(bill).signum() == 0) continue;
        if (KIND_INCOME.equals(b.kind) && BillAccounting.income(bill).signum() == 0) continue;
        if (KIND_BALANCE.equals(b.kind)
            && BillAccounting.income(bill).signum() == 0
            && BillAccounting.expense(bill).signum() == 0) continue;
        list.add(bill);
      }
    }
    return list;
  }

  static BigDecimal previousMonthActual(
      SQLiteDatabase db, String month, String kind, String category, String account) {
    try {
      ensure(db);
      YearMonth prev = YearMonth.parse(month(month)).minusMonths(1);
      PeriodRange range = resolvePeriod(prev.toString(), PERIOD_MONTH, "", "");
      BigDecimal income = BigDecimal.ZERO, expense = BigDecimal.ZERO;
      try (Cursor c =
          db.rawQuery(
              "SELECT raw FROM bills WHERE transaction_time>=? AND transaction_time<?",
              new String[] {
                Long.toString(range.startMillis()), Long.toString(range.endExclusiveMillis())
              })) {
        while (c.moveToNext()) {
          JSONObject bill = new JSONObject(c.getString(0));
          JSONObject scope = bill;
          if (BillAccounting.refund(bill)) {
            try (Cursor parent =
                db.rawQuery(
                    "SELECT raw FROM bills WHERE id=?", new String[] {bill.optString("refundOf")})) {
              if (!parent.moveToFirst()) continue;
              scope = new JSONObject(parent.getString(0));
            }
          }
          if (!matchesScope(category, scope.optString("category"))) continue;
          if (!matchesScope(account, scope.optString("accountId"))) continue;
          if (!isCny(bill) || !isCny(scope)) continue;
          income = income.add(BillAccounting.income(bill));
          expense = expense.add(BillAccounting.expense(bill));
        }
      }
      if (KIND_INCOME.equals(kind)) return income;
      if (KIND_BALANCE.equals(kind)) return income.subtract(expense);
      return expense;
    } catch (Exception e) {
      return BigDecimal.ZERO;
    }
  }

  static List<TransferRecord> listTransfers(SQLiteDatabase db, String budgetId) throws Exception {
    ensure(db);
    Map<String, String> names = new HashMap<>();
    try (Cursor c = db.rawQuery("SELECT id, name FROM budget_definitions", null)) {
      while (c.moveToNext()) names.put(c.getString(0), c.getString(1));
    }
    List<TransferRecord> records = new ArrayList<>();
    try (Cursor c =
        db.rawQuery(
            "SELECT id,month,from_id,to_id,amount,created_at FROM budget_transfers WHERE from_id=? OR to_id=? ORDER BY created_at DESC",
            new String[] {budgetId, budgetId})) {
      while (c.moveToNext()) {
        String fromId = c.getString(2);
        String toId = c.getString(3);
        records.add(
            new TransferRecord(
                c.getString(0),
                c.getString(1),
                fromId,
                toId,
                names.getOrDefault(fromId, "已删除预算"),
                names.getOrDefault(toId, "已删除预算"),
                money(c.getString(4)),
                c.getLong(5)));
      }
    }
    return records;
  }

  static String create(
      Context context,
      String month,
      String name,
      String kind,
      String category,
      String account,
      String amount)
      throws Exception {
    Spec spec = new Spec();
    spec.month = month;
    spec.name = name;
    spec.kind = kind;
    spec.category = category == null ? "" : category;
    spec.account = account == null ? "" : account;
    spec.amount = amount;
    return create(context, spec);
  }

  static String create(Context context, Spec spec) throws Exception {
    String id = UUID.randomUUID().toString();
    ContentValues values = definitionValues(id, spec, 0);
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ensure(db);
      db.beginTransaction();
      try {
        validateAccountsExist(db, values.getAsString("account_id"));
        db.insertOrThrow("budget_definitions", null, values);
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
    }
    return id;
  }

  private static void validateAccountsExist(SQLiteDatabase db, String accountCsv) {
    for (String accId : splitTokens(accountCsv)) {
      try (Cursor c = db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", new String[] {accId})) {
        if (!c.moveToFirst()) throw new IllegalArgumentException("所选账户不存在");
      }
    }
  }

  static void edit(Context context, Budget expected, String name, String amount) throws Exception {
    Spec spec = expected.toSpec();
    spec.name = name;
    spec.amount = amount;
    edit(context, expected, spec);
  }

  static void edit(Context context, Budget expected, Spec spec) throws Exception {
    ContentValues values = definitionValues(expected.id, spec, expected.revision + 1);
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ensure(db);
      db.beginTransaction();
      try {
        Budget current = read(db, expected.id);
        if (current.revision != expected.revision) throw new IllegalStateException("预算已变化，请重新打开");
        validateAccountsExist(db, values.getAsString("account_id"));
        BigDecimal newBase = targetMoney(spec.kind, spec.amount);
        BigDecimal newCarried = signedMoney(values.getAsString("carried_amount"));
        BigDecimal effective = newBase.add(newCarried).add(current.adjustment);
        if (!KIND_BALANCE.equals(spec.kind) && effective.signum() < 0) {
          throw new IllegalArgumentException("基础额度不能低于已经转出的净额度");
        }
        if (db.update(
                "budget_definitions",
                values,
                "id=? AND revision=?",
                new String[] {expected.id, Long.toString(expected.revision)})
            != 1) {
          throw new IllegalStateException("预算已变化");
        }
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
    }
  }

  static void delete(Context context, Budget expected) throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ensure(db);
      db.beginTransaction();
      try {
        Budget current = read(db, expected.id);
        if (current.revision != expected.revision) throw new IllegalStateException("预算已变化，请重新打开");
        try (Cursor c =
            db.rawQuery(
                "SELECT 1 FROM budget_transfers WHERE from_id=? OR to_id=? LIMIT 1",
                new String[] {expected.id, expected.id})) {
          if (c.moveToFirst()) {
            throw new IllegalStateException("该预算存在额度转移记录，不可直接删除；请改为隐藏或保留对账记录");
          }
        }
        if (db.delete(
                "budget_definitions",
                "id=? AND revision=?",
                new String[] {expected.id, Long.toString(expected.revision)})
            != 1) {
          throw new IllegalStateException("预算已变化");
        }
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
    }
  }

  static String copyToNextPeriod(Context context, Budget source) throws Exception {
    Spec next = source.toSpec();
    YearMonth ym = YearMonth.parse(source.month);
    if (PERIOD_YEAR.equals(source.periodType)) {
      next.month = ym.plusYears(1).toString();
    } else if (PERIOD_WEEK.equals(source.periodType)) {
      PeriodRange r = source.periodRange();
      LocalDate nextStart = r.end.plusDays(1);
      LocalDate nextEnd = nextStart.plusDays(6);
      next.month = YearMonth.from(nextStart).toString();
      next.startDate = nextStart.toString();
      next.endDate = nextEnd.toString();
    } else if (PERIOD_CUSTOM.equals(source.periodType)) {
      PeriodRange r = source.periodRange();
      long span = ChronoUnit.DAYS.between(r.start, r.end);
      LocalDate nextStart = r.end.plusDays(1);
      LocalDate nextEnd = nextStart.plusDays(span);
      next.month = YearMonth.from(nextStart).toString();
      next.startDate = nextStart.toString();
      next.endDate = nextEnd.toString();
    } else {
      next.month = ym.plusMonths(1).toString();
    }
    next.carriedAmount = source.carryOver ? source.remaining().toPlainString() : "0.00";
    return create(context, next);
  }

  static BigDecimal legacyMonthlyBudget(SQLiteDatabase db, String month) {
    try (Cursor c =
        db.rawQuery("SELECT amount FROM monthly_budgets WHERE month=?", new String[] {month})) {
      if (c.moveToFirst()) return new BigDecimal(c.getString(0));
    } catch (Exception ignored) {
    }
    return null;
  }

  static String migrateLegacyMonthlyBudget(Context context, String month) throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ensure(db);
      BigDecimal legacy = legacyMonthlyBudget(db, month);
      if (legacy == null) throw new IllegalStateException("该月没有旧版月度总预算");
      Spec spec = new Spec();
      spec.month = month;
      spec.name = "月度总预算";
      spec.kind = KIND_EXPENSES;
      spec.periodType = PERIOD_MONTH;
      spec.amount = money(legacy.toPlainString()).toPlainString();
      spec.showHome = true;
      db.beginTransaction();
      try {
        String id = UUID.randomUUID().toString();
        ContentValues values = definitionValues(id, spec, 0);
        db.insertOrThrow("budget_definitions", null, values);
        db.delete("monthly_budgets", "month=?", new String[] {month});
        db.setTransactionSuccessful();
        return id;
      } finally {
        db.endTransaction();
      }
    }
  }

  static void writeBackup(SQLiteDatabase db, JSONObject root) throws JSONException {
    ensure(db);
    for (String table : new String[] {"budget_definitions", "budget_transfers"}) {
      JSONArray rows = new JSONArray();
      try (Cursor c = db.rawQuery("SELECT * FROM " + table + " ORDER BY id", null)) {
        while (c.moveToNext()) {
          JSONObject row = new JSONObject();
          for (int i = 0; i < c.getColumnCount(); i++) {
            if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) row.put(c.getColumnName(i), c.getLong(i));
            else row.put(c.getColumnName(i), c.getString(i));
          }
          rows.put(row);
        }
      }
      root.put(table, rows);
    }
  }

  private static boolean sameRow(Cursor cursor, ContentValues expected) {
    for (String key : expected.keySet()) {
      int col = cursor.getColumnIndex(key);
      if (col < 0) continue;
      String left = cursor.getString(col);
      String right = expected.getAsString(key);
      if (!Objects.equals(left, right)) return false;
    }
    return true;
  }

  static void readBackup(SQLiteDatabase db, JSONObject root) throws JSONException {
    if (!db.inTransaction()) throw new IllegalStateException("预算导入必须在事务中执行");
    ensure(db);
    try {
      Set<String> fresh = new HashSet<>(), seen = new HashSet<>();
      JSONArray definitions = root.optJSONArray("budget_definitions");
      if (definitions != null) {
        for (int i = 0; i < definitions.length(); i++) {
          JSONObject item = definitions.getJSONObject(i);
          String id = item.getString("id");
          if (!seen.add(id)) throw new IllegalArgumentException("备份含重复预算标识");
          Spec spec = new Spec();
          spec.month = item.getString("month");
          spec.name = item.getString("name");
          spec.kind = item.getString("kind");
          spec.category = item.optString("category_id", "");
          spec.account = item.optString("account_id", "");
          spec.amount = item.getString("base_amount");
          spec.periodType = item.optString("period_type", PERIOD_MONTH);
          spec.startDate = item.optString("start_date", "");
          spec.endDate = item.optString("end_date", "");
          spec.iconKey = item.optString("icon_key", "");
          spec.iconColor = item.optInt("icon_color", 0);
          spec.carryOver = item.optInt("carry_over", 0) != 0;
          spec.carriedAmount = item.optString("carried_amount", "0.00");
          spec.showHome = item.optInt("show_home", 1) != 0;
          spec.hidden = item.optInt("hidden", 0) != 0;
          spec.sortOrder = item.optInt("sort_order", 0);
          ContentValues values = definitionValues(id, spec, item.optLong("revision", 0));

          try (Cursor c = db.rawQuery("SELECT * FROM budget_definitions WHERE id=?", new String[] {id})) {
            if (c.moveToFirst()) {
              if (!sameRow(c, values)) throw new IllegalArgumentException("同标识预算存在不同内容，请先核对");
              continue;
            }
          }
          String accountCsv = values.getAsString("account_id");
          for (String account : splitTokens(accountCsv)) {
            boolean exists;
            try (Cursor c = db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", new String[] {account})) {
              exists = c.moveToFirst();
            }
            if (!exists) {
              try (Cursor c =
                  db.rawQuery("SELECT 1 FROM recycled_accounts WHERE id=?", new String[] {account})) {
                exists = c.moveToFirst();
              }
            }
            if (!exists) throw new IllegalArgumentException("预算引用的账户不存在");
          }
          db.insertOrThrow("budget_definitions", null, values);
          fresh.add(id);
        }
      }

      seen.clear();
      JSONArray transfers = root.optJSONArray("budget_transfers");
      if (transfers != null) {
        for (int i = 0; i < transfers.length(); i++) {
          JSONObject item = transfers.getJSONObject(i);
          String id = item.getString("id"),
              fromId = item.getString("from_id"),
              toId = item.getString("to_id"),
              period = month(item.getString("month"));
          if (id.isEmpty() || !seen.add(id)) throw new IllegalArgumentException("预算转移标识无效或重复");
          BigDecimal amount = money(item.getString("amount"));
          long created = item.getLong("created_at");
          if (amount.signum() <= 0 || created <= 0) throw new IllegalArgumentException("预算转移金额或时间无效");
          ContentValues value = new ContentValues();
          value.put("id", id);
          value.put("month", period);
          value.put("from_id", fromId);
          value.put("to_id", toId);
          value.put("amount", amount.toPlainString());
          value.put("created_at", created);
          try (Cursor c = db.rawQuery("SELECT * FROM budget_transfers WHERE id=?", new String[] {id})) {
            if (c.moveToFirst()) {
              if (!sameRow(c, value)) throw new IllegalArgumentException("同标识预算转移存在不同内容");
              continue;
            }
          }
          if (!fresh.contains(fromId) || !fresh.contains(toId)) {
            throw new IllegalArgumentException("新增预算转移涉及已有预算，不能自动合并额度");
          }
          Budget from = read(db, fromId), to = read(db, toId);
          if (!compatible(from, to) || !period.equals(from.month)) {
            throw new IllegalArgumentException("预算转移范围或月份无效");
          }
          db.insertOrThrow("budget_transfers", null, value);
        }
      }
      for (String id : fresh) {
        Budget b = read(db, id);
        if (!KIND_BALANCE.equals(b.kind) && b.goal().signum() < 0) {
          throw new IllegalArgumentException("备份预算的转出额度大于可用基础额度");
        }
      }
    } catch (JSONException e) {
      throw e;
    } catch (Exception e) {
      throw new JSONException("预算导入失败：" + e.getMessage());
    }
  }

  static boolean compatible(Budget from, Budget to) {
    if (from.id.equals(to.id)) return false;
    if (!from.kind.equals(to.kind)) return false;
    if (!from.periodType.equals(to.periodType)) return false;
    boolean samePeriod =
        PERIOD_WEEK.equals(from.periodType) || PERIOD_CUSTOM.equals(from.periodType)
            ? from.startDate.equals(to.startDate) && from.endDate.equals(to.endDate)
            : from.month.equals(to.month);
    if (!samePeriod) return false;
    return disjointScope(from.category, to.category) || disjointScope(from.account, to.account);
  }

  static void transfer(Context context, Budget expectedFrom, Budget expectedTo, String value)
      throws Exception {
    BigDecimal amount = money(value);
    if (amount.signum() <= 0) throw new IllegalArgumentException("转移金额须大于零");
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ensure(db);
      db.beginTransaction();
      try {
        Budget from = read(db, expectedFrom.id), to = read(db, expectedTo.id);
        if (from.revision != expectedFrom.revision || to.revision != expectedTo.revision) {
          throw new IllegalStateException("预算已变化，请重新核对");
        }
        if (!compatible(from, to)) {
          throw new IllegalArgumentException("仅可在同周期同方向且范围不重叠的预算间转移");
        }
        if (amount.compareTo(from.transferable()) > 0) {
          throw new IllegalArgumentException("可转移额度不足，当前可转 " + from.transferable().toPlainString());
        }
        ContentValues audit = new ContentValues();
        audit.put("id", UUID.randomUUID().toString());
        audit.put("month", from.month);
        audit.put("from_id", from.id);
        audit.put("to_id", to.id);
        audit.put("amount", amount.toPlainString());
        audit.put("created_at", System.currentTimeMillis());
        db.insertOrThrow("budget_transfers", null, audit);
        for (Budget budget : new Budget[] {from, to}) {
          ContentValues changed = new ContentValues();
          changed.put("revision", budget.revision + 1);
          if (db.update(
                  "budget_definitions",
                  changed,
                  "id=? AND revision=?",
                  new String[] {budget.id, Long.toString(budget.revision)})
              != 1) {
            throw new IllegalStateException("预算已变化");
          }
        }
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
    }
  }
}
