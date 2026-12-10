package cn.localledger.app;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Multi-dimension report aggregation engine backed by Ledger and BillAccounting. */
public final class ReportEngine {
  public static final String DIM_CATEGORY = "category";
  public static final String DIM_PARENT_CATEGORY = "parent_category";
  public static final String DIM_TAG = "tag";
  public static final String DIM_MEMBER = "member";
  public static final String DIM_MERCHANT = "merchant";
  public static final String DIM_ACCOUNT = "account";

  public static final String PERIOD_WEEK = "week";
  public static final String PERIOD_MONTH = "month";
  public static final String PERIOD_YEAR = "year";
  public static final String PERIOD_CUSTOM = "custom";

  public static final String MODE_EXPENSE = "expenses";
  public static final String MODE_INCOME = "income";
  public static final String MODE_BALANCE = "balance";

  private static final Map<String, String> PARENT_GROUPS = new HashMap<>();
  static {
    putGroup("饮食饮品", "meals", "snacks", "tobacco&alcohol");
    putGroup("购物消费", "shopping", "dailyNecessities", "clothing", "digital", "beauty", "makeup");
    putGroup("居住缴费", "housing", "homeFurnishing", "billsPayment", "telecommunication");
    putGroup("出行娱乐", "transportation", "travel", "entertainment", "sports");
    putGroup("生活服务", "medical", "education", "socialRelations", "pet", "childrearing", "insurance", "service", "charity", "investment");
    putGroup("职业收入", "salary", "bonus", "part-timeIncome", "business", "financialManagement", "livingExpenses", "secondHandTrading");
  }

  private static void putGroup(String groupName, String... codes) {
    for (String code : codes) PARENT_GROUPS.put(code, groupName);
  }

  private ReportEngine() {}

  public static final class BreakdownEntry {
    public final String key;
    public final String label;
    public final BigDecimal amount;
    public final int count;
    public final float percentage;

    public BreakdownEntry(String key, String label, BigDecimal amount, int count, float percentage) {
      this.key = key;
      this.label = label;
      this.amount = amount;
      this.count = count;
      this.percentage = percentage;
    }
  }

  public static final class DailyBalance {
    public final long dayStartMillis;
    public final String dateLabel;
    public final BigDecimal income;
    public final BigDecimal expense;
    public final BigDecimal net;
    public final int count;

    public DailyBalance(long dayStartMillis, String dateLabel, BigDecimal income, BigDecimal expense, BigDecimal net, int count) {
      this.dayStartMillis = dayStartMillis;
      this.dateLabel = dateLabel;
      this.income = income;
      this.expense = expense;
      this.net = net;
      this.count = count;
    }
  }

  public static final class ReportResult {
    public final String dimension;
    public final String periodType;
    public final String mode;
    public final long startMillis;
    public final long endMillis;
    public final BigDecimal totalIncome;
    public final BigDecimal totalExpense;
    public final BigDecimal totalNet;
    public final int totalCount;
    private final int activeCount;
    public final List<BreakdownEntry> entries;
    public final List<DailyBalance> dailyBalances;

    public ReportResult(
        String dimension,
        String periodType,
        String mode,
        long startMillis,
        long endMillis,
        BigDecimal totalIncome,
        BigDecimal totalExpense,
        BigDecimal totalNet,
        int totalCount,
        List<BreakdownEntry> entries,
        List<DailyBalance> dailyBalances) {
      this(
          dimension,
          periodType,
          mode,
          startMillis,
          endMillis,
          totalIncome,
          totalExpense,
          totalNet,
          totalCount,
          totalCount,
          entries,
          dailyBalances);
    }

    public ReportResult(
        String dimension,
        String periodType,
        String mode,
        long startMillis,
        long endMillis,
        BigDecimal totalIncome,
        BigDecimal totalExpense,
        BigDecimal totalNet,
        int totalCount,
        int activeCount,
        List<BreakdownEntry> entries,
        List<DailyBalance> dailyBalances) {
      this.dimension = dimension;
      this.periodType = periodType;
      this.mode = mode;
      this.startMillis = startMillis;
      this.endMillis = endMillis;
      this.totalIncome = totalIncome;
      this.totalExpense = totalExpense;
      this.totalNet = totalNet;
      this.totalCount = totalCount;
      this.activeCount = activeCount;
      this.entries = Collections.unmodifiableList(entries);
      this.dailyBalances = Collections.unmodifiableList(dailyBalances);
    }

    public List<BreakdownEntry> topEntries(int limit) {
      if (limit <= 0 || limit >= entries.size()) return entries;
      return entries.subList(0, limit);
    }

    public Statistics toStatistics() {
      int days = Math.max(1, dailyBalances.size());
      Statistics stats = new Statistics(days);
      for (int i = 0; i < dailyBalances.size(); i++) {
        DailyBalance day = dailyBalances.get(i);
        BigDecimal dayVal;
        if (MODE_INCOME.equals(mode)) dayVal = day.income;
        else if (MODE_BALANCE.equals(mode)) dayVal = day.net;
        else dayVal = day.expense;
        stats.daily[i] = dayVal;
      }
      BigDecimal sum = BigDecimal.ZERO;
      for (BreakdownEntry entry : entries) {
        BigDecimal existing = stats.categories.get(entry.label);
        stats.categories.put(entry.label, existing == null ? entry.amount : existing.add(entry.amount));
        sum = sum.add(entry.amount);
      }
      int neg = 0;
      for (BigDecimal amount : stats.categories.values()) {
        if (amount.signum() < 0) neg++;
      }
      if (MODE_INCOME.equals(mode)) stats.total = totalIncome;
      else if (MODE_BALANCE.equals(mode)) stats.total = totalNet;
      else stats.total = totalExpense;
      if (entries.isEmpty()) stats.total = sum;
      stats.count = activeCount;
      stats.negativeCount = neg;
      return stats;
    }
  }

  public static long[] periodRange(String periodType, long anchorMillis) {
    Calendar start = Calendar.getInstance();
    start.setTimeInMillis(anchorMillis);
    start.set(Calendar.HOUR_OF_DAY, 0);
    start.set(Calendar.MINUTE, 0);
    start.set(Calendar.SECOND, 0);
    start.set(Calendar.MILLISECOND, 0);

    Calendar end = (Calendar) start.clone();
    if (PERIOD_WEEK.equals(periodType)) {
      start.setFirstDayOfWeek(Calendar.MONDAY);
      int dow = start.get(Calendar.DAY_OF_WEEK);
      int diff = (dow == Calendar.SUNDAY) ? 6 : (dow - Calendar.MONDAY);
      start.add(Calendar.DAY_OF_MONTH, -diff);
      end = (Calendar) start.clone();
      end.add(Calendar.DAY_OF_MONTH, 7);
    } else if (PERIOD_YEAR.equals(periodType)) {
      start.set(Calendar.MONTH, Calendar.JANUARY);
      start.set(Calendar.DAY_OF_MONTH, 1);
      end = (Calendar) start.clone();
      end.add(Calendar.YEAR, 1);
    } else {
      start.set(Calendar.DAY_OF_MONTH, 1);
      end = (Calendar) start.clone();
      end.add(Calendar.MONTH, 1);
    }
    return new long[]{start.getTimeInMillis(), end.getTimeInMillis()};
  }

  public static long shiftAnchor(String periodType, long anchorMillis, int delta) {
    Calendar c = Calendar.getInstance();
    c.setTimeInMillis(anchorMillis);
    if (PERIOD_WEEK.equals(periodType)) {
      c.add(Calendar.WEEK_OF_YEAR, delta);
    } else if (PERIOD_YEAR.equals(periodType)) {
      c.add(Calendar.YEAR, delta);
    } else {
      c.add(Calendar.MONTH, delta);
    }
    return c.getTimeInMillis();
  }

  public static ReportResult generate(
      Context context,
      String dimension,
      String periodType,
      String mode,
      long startMillis,
      long endMillis) {
    String bookId = context == null ? null : BookStore.getActiveBookId(context);
    return generate(context, dimension, periodType, mode, startMillis, endMillis, bookId);
  }

  public static ReportResult generate(
      Context context,
      String dimension,
      String periodType,
      String mode,
      long startMillis,
      long endMillis,
      String bookId) {
    String normDim = normalizeDimension(dimension);
    String normPeriod = normalizePeriod(periodType);
    String normMode = normalizeMode(mode);

    boolean excludeDuplicates = context != null && ReportSettings.isExcludeDuplicates(context);
    boolean includeRefunds = context == null || ReportSettings.isIncludeRefunds(context);
    String countInStatsMode =
        context == null
            ? ReimbursementSettings.MODE_KEEP_EXPENSE
            : ReimbursementSettings.getCountInStatsMode(context);

    if (endMillis <= startMillis || context == null) {
      return new ReportResult(normDim, normPeriod, normMode, startMillis, endMillis,
          BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0,
          Collections.emptyList(), Collections.emptyList());
    }

    CurrencyStore.getBaseCurrency(context);
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getReadableDatabase();
      return generateFromDb(
          db,
          normDim,
          normPeriod,
          normMode,
          startMillis,
          endMillis,
          excludeDuplicates,
          includeRefunds,
          countInStatsMode,
          bookId);
    }
  }

  public static ReportResult generateFromDb(
      SQLiteDatabase db,
      String dimension,
      String periodType,
      String mode,
      long startMillis,
      long endMillis,
      boolean excludeDuplicates,
      boolean includeRefunds) {
    return generateFromDb(
        db,
        dimension,
        periodType,
        mode,
        startMillis,
        endMillis,
        excludeDuplicates,
        includeRefunds,
        ReimbursementSettings.MODE_KEEP_EXPENSE,
        null);
  }

  public static ReportResult generateFromDb(
      SQLiteDatabase db,
      String dimension,
      String periodType,
      String mode,
      long startMillis,
      long endMillis,
      boolean excludeDuplicates,
      boolean includeRefunds,
      String countInStatsMode,
      String bookId) {
    String normDim = normalizeDimension(dimension);
    String normPeriod = normalizePeriod(periodType);
    String normMode = normalizeMode(mode);
    String normStatsMode =
        ReimbursementSettings.MODE_OFFSET_EXPENSE.equals(countInStatsMode)
            ? ReimbursementSettings.MODE_OFFSET_EXPENSE
            : ReimbursementSettings.MODE_KEEP_EXPENSE;
    String cleanBookId = (bookId == null || bookId.trim().isEmpty()) ? null : bookId.trim();

    if (db == null || endMillis <= startMillis) {
      return new ReportResult(normDim, normPeriod, normMode, startMillis, endMillis,
          BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0,
          Collections.emptyList(), Collections.emptyList());
    }

    Map<String, CategoryStore.Category> categoryLookup = CategoryStore.byId(db);
    Map<String, String> accountNames = loadAccountNames(db);
    Map<String, String> parentNames = loadParentNames(db, categoryLookup);
    Map<String, String> tagNames = loadTagNames(db);
    Map<String, String> memberNames = loadMemberNames(db);
    String baseCurrency = CurrencyStore.getBaseCurrency(null);
    boolean hasCurrenciesTable = tableExists(db, "currencies");
    if (!hasCurrenciesTable && !db.isReadOnly()) {
      CurrencyStore.ensure(db);
      hasCurrenciesTable = true;
    }

    BigDecimal totalIncome = BigDecimal.ZERO;
    BigDecimal totalExpense = BigDecimal.ZERO;
    int totalCount = 0;
    int activeCount = 0;

    Map<String, GroupAccumulator> groups = new LinkedHashMap<>();
    Map<Long, DayAccumulator> daysMap = initDayBuckets(startMillis, endMillis);

    try (Cursor c = db.rawQuery(
        "SELECT transaction_time, raw FROM bills WHERE transaction_time>=? AND transaction_time<? ORDER BY transaction_time ASC",
        new String[]{Long.toString(startMillis), Long.toString(endMillis)})) {
      while (c.moveToNext()) {
        long txTime = c.getLong(0);
        String raw = c.getString(1);
        try {
          JSONObject bill = new JSONObject(raw);
          if (cleanBookId != null && !BookStore.billMatchesBook(bill, cleanBookId)) continue;
          if (excludeDuplicates && bill.optBoolean("isDuplicate", false)) continue;
          if (!includeRefunds && BillAccounting.refund(bill)) continue;

          String dir = BillAccounting.direction(bill);
          if (!"income".equals(dir) && !"expenses".equals(dir)) continue;

          BigDecimal signedAmt = BillAccounting.amount(bill);
          if (ReimbursementSettings.MODE_OFFSET_EXPENSE.equals(normStatsMode)
              && "expenses".equals(dir)
              && !BillAccounting.refund(bill)
              && "done".equals(bill.optString("reimburseStatus", ""))) {
            String reimbRaw = bill.optString("reimburseAmount", "").trim();
            if (!reimbRaw.isEmpty()) {
              try {
                BigDecimal reimbAmt = new BigDecimal(reimbRaw);
                if (reimbAmt.signum() > 0) {
                  signedAmt = signedAmt.subtract(reimbAmt).max(BigDecimal.ZERO);
                }
              } catch (NumberFormatException ignored) {
              }
            }
          }
          String billCurrency = bill.optString("currency", "").trim();
          if (hasCurrenciesTable) {
            signedAmt = CurrencyStore.convertToBase(db, signedAmt, billCurrency);
          }
          BigDecimal inc = "income".equals(dir) ? signedAmt : BigDecimal.ZERO;
          BigDecimal exp = "expenses".equals(dir) ? signedAmt : BigDecimal.ZERO;

          totalIncome = totalIncome.add(inc);
          totalExpense = totalExpense.add(exp);
          totalCount++;

          long dayStart = dayStartMillis(bill.optLong("transactionTime", txTime));
          DayAccumulator dayAcc = daysMap.get(dayStart);
          if (dayAcc == null) {
            dayAcc = new DayAccumulator(dayStart);
            daysMap.put(dayStart, dayAcc);
          }
          dayAcc.income = dayAcc.income.add(inc);
          dayAcc.expense = dayAcc.expense.add(exp);
          dayAcc.count++;

          BigDecimal entryDelta;
          if (MODE_INCOME.equals(normMode)) {
            if (!"income".equals(dir)) continue;
            entryDelta = inc;
          } else if (MODE_EXPENSE.equals(normMode)) {
            if (!"expenses".equals(dir)) continue;
            entryDelta = exp;
          } else {
            entryDelta = inc.subtract(exp);
          }
          activeCount++;

          List<KeyLabel> keys = extractDimensionKeys(
              bill, normDim, categoryLookup, accountNames, parentNames, tagNames, memberNames);
          for (KeyLabel kl : keys) {
            GroupAccumulator acc = groups.get(kl.key);
            if (acc == null) {
              acc = new GroupAccumulator(kl.key, kl.label);
              groups.put(kl.key, acc);
            }
            acc.amount = acc.amount.add(entryDelta);
            acc.count++;
          }
        } catch (JSONException | IllegalArgumentException ignored) {
        }
      }
    }

    BigDecimal totalNet = totalIncome.subtract(totalExpense);

    ArrayList<GroupAccumulator> sortedGroups = new ArrayList<>(groups.values());
    sortedGroups.sort((a, b) -> {
      if (MODE_BALANCE.equals(normMode)) {
        return b.amount.abs().compareTo(a.amount.abs());
      }
      return b.amount.compareTo(a.amount);
    });

    BigDecimal pctDenominator = BigDecimal.ZERO;
    for (GroupAccumulator g : sortedGroups) {
      if (MODE_BALANCE.equals(normMode)) {
        pctDenominator = pctDenominator.add(g.amount.abs());
      } else if (g.amount.signum() > 0) {
        pctDenominator = pctDenominator.add(g.amount);
      }
    }

    ArrayList<BreakdownEntry> entries = new ArrayList<>(sortedGroups.size());
    for (GroupAccumulator g : sortedGroups) {
      float pct = 0f;
      if (pctDenominator.signum() > 0) {
        BigDecimal num = MODE_BALANCE.equals(normMode) ? g.amount.abs() : g.amount.max(BigDecimal.ZERO);
        pct = num.multiply(new BigDecimal("100"))
            .divide(pctDenominator, 2, RoundingMode.HALF_UP)
            .floatValue();
      }
      entries.add(new BreakdownEntry(g.key, g.label, g.amount, g.count, pct));
    }

    SimpleDateFormat dayFmt = new SimpleDateFormat("MM月dd日 E", Locale.CHINA);
    ArrayList<DailyBalance> dailyBalances = new ArrayList<>(daysMap.size());
    ArrayList<Long> sortedDays = new ArrayList<>(daysMap.keySet());
    Collections.sort(sortedDays);
    for (Long dStart : sortedDays) {
      DayAccumulator da = daysMap.get(dStart);
      if (da == null) continue;
      dailyBalances.add(new DailyBalance(
          da.dayStartMillis,
          dayFmt.format(new Date(da.dayStartMillis)),
          da.income,
          da.expense,
          da.income.subtract(da.expense),
          da.count));
    }

    return new ReportResult(normDim, normPeriod, normMode, startMillis, endMillis,
        totalIncome, totalExpense, totalNet, totalCount, activeCount, entries, dailyBalances);
  }

  private static Map<Long, DayAccumulator> initDayBuckets(long startMillis, long endMillis) {
    Map<Long, DayAccumulator> map = new LinkedHashMap<>();
    Calendar c = Calendar.getInstance();
    c.setTimeInMillis(startMillis);
    c.set(Calendar.HOUR_OF_DAY, 0);
    c.set(Calendar.MINUTE, 0);
    c.set(Calendar.SECOND, 0);
    c.set(Calendar.MILLISECOND, 0);
    int guard = 0;
    while (c.getTimeInMillis() < endMillis && guard < 4000) {
      long d = c.getTimeInMillis();
      map.put(d, new DayAccumulator(d));
      c.add(Calendar.DAY_OF_MONTH, 1);
      guard++;
    }
    return map;
  }

  private static long dayStartMillis(long timeMillis) {
    Calendar c = Calendar.getInstance();
    c.setTimeInMillis(timeMillis);
    c.set(Calendar.HOUR_OF_DAY, 0);
    c.set(Calendar.MINUTE, 0);
    c.set(Calendar.SECOND, 0);
    c.set(Calendar.MILLISECOND, 0);
    return c.getTimeInMillis();
  }

  private static boolean tableExists(SQLiteDatabase db, String tableName) {
    try (Cursor c = db.rawQuery(
        "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
        new String[]{tableName})) {
      return c.moveToFirst();
    } catch (Exception ignored) {
      return false;
    }
  }

  private static Map<String, String> loadAccountNames(SQLiteDatabase db) {
    Map<String, String> names = new HashMap<>();
    if (!tableExists(db, "asset_accounts")) return names;
    try (Cursor c = db.rawQuery("SELECT id, name FROM asset_accounts", null)) {
      while (c.moveToNext()) {
        names.put(c.getString(0), c.getString(1));
      }
    } catch (Exception ignored) {
    }
    return names;
  }

  private static Map<String, String> loadParentNames(
      SQLiteDatabase db, Map<String, CategoryStore.Category> categoryLookup) {
    Map<String, String> parents = new HashMap<>();
    if (!tableExists(db, "category_hierarchy")) return parents;
    try (Cursor c = db.rawQuery(
        "SELECT category_id, parent_id FROM category_hierarchy WHERE is_deleted=0 AND parent_id <> ''",
        null)) {
      while (c.moveToNext()) {
        String catId = c.getString(0);
        String parentId = c.getString(1);
        if (catId != null && !catId.isEmpty() && parentId != null && !parentId.isEmpty()) {
          String display = CategoryStore.displayName(categoryLookup, parentId);
          if (display != null && !display.isEmpty()) {
            parents.put(catId, display);
          }
        }
      }
    } catch (Exception ignored) {
    }
    return parents;
  }

  private static Map<String, String> loadTagNames(SQLiteDatabase db) {
    Map<String, String> names = new HashMap<>();
    if (!tableExists(db, TagStore.TABLE)) return names;
    try (Cursor c = db.rawQuery("SELECT id, name FROM " + TagStore.TABLE, null)) {
      while (c.moveToNext()) {
        String id = c.getString(0);
        String name = c.getString(1);
        if (id != null && !id.isEmpty() && name != null && !name.isEmpty()) {
          names.put(id, name);
        }
      }
    } catch (Exception ignored) {
    }
    return names;
  }

  private static Map<String, String> loadMemberNames(SQLiteDatabase db) {
    Map<String, String> names = new HashMap<>();
    if (!tableExists(db, MemberStore.TABLE)) return names;
    try (Cursor c = db.rawQuery("SELECT id, name FROM " + MemberStore.TABLE, null)) {
      while (c.moveToNext()) {
        String id = c.getString(0);
        String name = c.getString(1);
        if (id != null && !id.isEmpty() && name != null && !name.isEmpty()) {
          names.put(id, name);
        }
      }
    } catch (Exception ignored) {
    }
    return names;
  }

  private static List<KeyLabel> extractDimensionKeys(
      JSONObject bill,
      String dimension,
      Map<String, CategoryStore.Category> categoryLookup,
      Map<String, String> accountNames,
      Map<String, String> parentNames,
      Map<String, String> tagNames,
      Map<String, String> memberNames) {
    switch (dimension) {
      case DIM_PARENT_CATEGORY: {
        String explicit = bill.optString("parentCategory", "").trim();
        if (!explicit.isEmpty()) {
          String label = CategoryStore.displayName(categoryLookup, explicit);
          return Collections.singletonList(new KeyLabel(explicit, label));
        }
        String cat = bill.optString("category", "").trim();
        String group = parentNames.get(cat);
        if (group == null || group.isEmpty()) group = PARENT_GROUPS.get(cat);
        if (group == null || group.isEmpty()) group = "其他分类";
        return Collections.singletonList(new KeyLabel(group, group));
      }
      case DIM_TAG: {
        ArrayList<KeyLabel> list = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        JSONArray arr = bill.optJSONArray(BillExtras.KEY_TAGS);
        if (arr != null) {
          for (int i = 0; i < arr.length(); i++) {
            Object item = arr.opt(i);
            String key = "";
            String label = "";
            if (item instanceof JSONObject) {
              JSONObject obj = (JSONObject) item;
              String id = obj.optString("id", "").trim();
              String name = obj.optString("name", obj.optString("content", "")).trim();
              key = !id.isEmpty() ? id : name;
              String resolved = !id.isEmpty() ? tagNames.get(id) : null;
              label = (resolved != null && !resolved.isEmpty()) ? resolved : (!name.isEmpty() ? name : key);
            } else if (item != null) {
              key = item.toString().trim();
              String resolved = tagNames.get(key);
              label = (resolved != null && !resolved.isEmpty()) ? resolved : key;
            }
            if (!key.isEmpty() && seenKeys.add(key)) {
              list.add(new KeyLabel(key, label));
            }
          }
        }
        if (list.isEmpty()) {
          String single = firstNonEmpty(bill, "tag", BillExtras.KEY_TAGS);
          if (!single.isEmpty()) {
            for (String part : single.split("[,，]")) {
              String trimmed = part.trim();
              if (!trimmed.isEmpty() && seenKeys.add(trimmed)) {
                String resolved = tagNames.get(trimmed);
                String label = (resolved != null && !resolved.isEmpty()) ? resolved : trimmed;
                list.add(new KeyLabel(trimmed, label));
              }
            }
          }
        }
        if (list.isEmpty()) {
          list.add(new KeyLabel("__none__", "未设置标签"));
        }
        return list;
      }
      case DIM_MEMBER: {
        String memberId = firstNonEmpty(bill, BillExtras.KEY_MEMBER_ID);
        if (!memberId.isEmpty()) {
          String memberName = memberNames.get(memberId);
          if (memberName == null || memberName.isEmpty()) {
            memberName = firstNonEmpty(bill, "memberName", "member", "role");
          }
          if (memberName.isEmpty()) memberName = memberId;
          return Collections.singletonList(new KeyLabel(memberId, memberName));
        }
        String member = firstNonEmpty(bill, "member", "role", "memberName");
        if (member.isEmpty()) member = "默认成员";
        return Collections.singletonList(new KeyLabel(member, member));
      }
      case DIM_MERCHANT: {
        String merchant = firstNonEmpty(bill, "merchant_name", "merchantName", "merchant", "shop", "shopName");
        if (merchant.isEmpty()) merchant = "未填写商家";
        return Collections.singletonList(new KeyLabel(merchant, merchant));
      }
      case DIM_ACCOUNT: {
        String accId = bill.optString("accountId", "").trim();
        String accName = accId.isEmpty() ? "" : accountNames.get(accId);
        if (accName == null || accName.isEmpty()) {
          accName = firstNonEmpty(bill, "accountName");
        }
        if (accName.isEmpty()) accName = accId.isEmpty() ? "未关联账户" : accId;
        String key = accId.isEmpty() ? "__none__" : accId;
        return Collections.singletonList(new KeyLabel(key, accName));
      }
      case DIM_CATEGORY:
      default: {
        String code = bill.optString("category", "").trim();
        if (code.isEmpty()) code = "other";
        String label = CategoryStore.displayName(categoryLookup, code);
        return Collections.singletonList(new KeyLabel(code, label));
      }
    }
  }

  private static String firstNonEmpty(JSONObject obj, String... keys) {
    for (String key : keys) {
      String val = obj.optString(key, "").trim();
      if (!val.isEmpty()) return val;
    }
    return "";
  }

  private static String normalizeDimension(String d) {
    if (DIM_PARENT_CATEGORY.equals(d) || DIM_TAG.equals(d) || DIM_MEMBER.equals(d)
        || DIM_MERCHANT.equals(d) || DIM_ACCOUNT.equals(d)) {
      return d;
    }
    return DIM_CATEGORY;
  }

  private static String normalizePeriod(String p) {
    if (PERIOD_WEEK.equals(p) || PERIOD_YEAR.equals(p) || PERIOD_CUSTOM.equals(p)) {
      return p;
    }
    return PERIOD_MONTH;
  }

  private static String normalizeMode(String m) {
    if (MODE_INCOME.equals(m) || MODE_BALANCE.equals(m)) {
      return m;
    }
    return MODE_EXPENSE;
  }

  private static final class KeyLabel {
    final String key;
    final String label;
    KeyLabel(String key, String label) {
      this.key = key;
      this.label = label;
    }
  }

  private static final class GroupAccumulator {
    final String key;
    final String label;
    BigDecimal amount = BigDecimal.ZERO;
    int count = 0;
    GroupAccumulator(String key, String label) {
      this.key = key;
      this.label = label;
    }
  }

  private static final class DayAccumulator {
    final long dayStartMillis;
    BigDecimal income = BigDecimal.ZERO;
    BigDecimal expense = BigDecimal.ZERO;
    int count = 0;
    DayAccumulator(long dayStartMillis) {
      this.dayStartMillis = dayStartMillis;
    }
  }
}
