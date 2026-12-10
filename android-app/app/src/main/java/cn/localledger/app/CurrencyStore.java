package cn.localledger.app;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Multi-currency registry and exchange-rate store backed by SQLite table {@code currencies}
 * and SharedPreferences for the active base currency.
 */
public final class CurrencyStore {
  private static final String PREFS_NAME = "currency_settings";
  private static final String KEY_BASE_CURRENCY = "base_currency";
  public static final String DEFAULT_BASE_CURRENCY = "CNY";

  private static volatile String cachedBaseCurrency = DEFAULT_BASE_CURRENCY;
  private static final Map<String, String> SYMBOL_CACHE = Collections.synchronizedMap(new HashMap<>());

  static {
    SYMBOL_CACHE.put("CNY", "¥");
    SYMBOL_CACHE.put("USD", "$");
    SYMBOL_CACHE.put("HKD", "HK$");
    SYMBOL_CACHE.put("JPY", "¥");
    SYMBOL_CACHE.put("EUR", "€");
    SYMBOL_CACHE.put("GBP", "£");
    SYMBOL_CACHE.put("TWD", "NT$");
    SYMBOL_CACHE.put("SGD", "S$");
    SYMBOL_CACHE.put("KRW", "₩");
    SYMBOL_CACHE.put("AUD", "A$");
    SYMBOL_CACHE.put("CAD", "C$");
    SYMBOL_CACHE.put("CHF", "CHF");
    SYMBOL_CACHE.put("THB", "฿");
    SYMBOL_CACHE.put("MOP", "MOP$");
    SYMBOL_CACHE.put("MYR", "RM");
    SYMBOL_CACHE.put("RUB", "₽");
  }

  private static final Object[][] DEFAULT_CURRENCIES = {
      {"CNY", "人民币", "¥", "1.0000", 0},
      {"USD", "美元", "$", "7.1500", 1},
      {"HKD", "港元", "HK$", "0.9200", 2},
      {"JPY", "日元", "¥", "0.0470", 3},
      {"EUR", "欧元", "€", "7.7500", 4},
      {"GBP", "英镑", "£", "9.1000", 5},
      {"TWD", "新台币", "NT$", "0.2200", 6},
      {"SGD", "新加坡元", "S$", "5.3500", 7},
      {"KRW", "韩元", "₩", "0.0052", 8},
      {"AUD", "澳元", "A$", "4.6500", 9}
  };

  /** Immutable currency entry from the {@code currencies} table. */
  public static final class Currency {
    public final String code;
    public final String name;
    public final String symbol;
    public final BigDecimal rateToBase;
    public final boolean enabled;
    public final int sortOrder;
    public final long updatedAt;

    public Currency(
        String code,
        String name,
        String symbol,
        BigDecimal rateToBase,
        boolean enabled,
        int sortOrder,
        long updatedAt) {
      this.code = code;
      this.name = name;
      this.symbol = symbol;
      this.rateToBase = rateToBase;
      this.enabled = enabled;
      this.sortOrder = sortOrder;
      this.updatedAt = updatedAt;
    }
  }

  private CurrencyStore() {}

  /** Ensures the {@code currencies} table exists and pre-populates common currencies if empty. */
  public static void ensure(SQLiteDatabase db) {
    if (db == null || db.isReadOnly()) return;
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS currencies("
            + "code TEXT PRIMARY KEY,"
            + "name TEXT NOT NULL,"
            + "symbol TEXT NOT NULL,"
            + "rate_to_base TEXT NOT NULL,"
            + "is_enabled INTEGER NOT NULL DEFAULT 1,"
            + "sort_order INTEGER NOT NULL DEFAULT 0,"
            + "updated_at INTEGER NOT NULL DEFAULT 0)");

    boolean empty = true;
    try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM currencies", null)) {
      if (c.moveToFirst() && c.getInt(0) > 0) {
        empty = false;
      }
    }
    if (!empty) return;

    long now = System.currentTimeMillis();
    for (Object[] row : DEFAULT_CURRENCIES) {
      ContentValues cv = new ContentValues();
      cv.put("code", (String) row[0]);
      cv.put("name", (String) row[1]);
      cv.put("symbol", (String) row[2]);
      cv.put("rate_to_base", (String) row[3]);
      cv.put("is_enabled", 1);
      cv.put("sort_order", (Integer) row[4]);
      cv.put("updated_at", now);
      db.insertWithOnConflict("currencies", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
      SYMBOL_CACHE.put((String) row[0], (String) row[2]);
    }
  }

  /** Returns the configured base currency code (defaults to {@code "CNY"}). */
  public static String getBaseCurrency(Context context) {
    if (context == null) return cachedBaseCurrency;
    SharedPreferences prefs =
        context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    String code = normalizeCode(prefs.getString(KEY_BASE_CURRENCY, DEFAULT_BASE_CURRENCY));
    if (code.isEmpty()) code = DEFAULT_BASE_CURRENCY;
    cachedBaseCurrency = code;
    return code;
  }

  /** Persists the active base currency code. */
  public static void setBaseCurrency(Context context, String code) {
    String normalized = normalizeCode(code);
    if (normalized.isEmpty()) {
      throw new IllegalArgumentException("本位币代码不能为空");
    }
    cachedBaseCurrency = normalized;
    if (context != null) {
      context
          .getApplicationContext()
          .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
          .edit()
          .putString(KEY_BASE_CURRENCY, normalized)
          .apply();
    }
  }

  /**
   * Switches the active base currency and recalculates existing {@code rate_to_base} values
   * so relative exchange rates remain consistent.
   */
  public static void switchBaseCurrency(Context context, SQLiteDatabase db, String newBaseCode) {
    String target = normalizeCode(newBaseCode);
    if (target.isEmpty()) {
      throw new IllegalArgumentException("本位币代码不能为空");
    }
    if (db == null || db.isReadOnly()) {
      throw new IllegalArgumentException("数据库不可用");
    }
    ensure(db);
    String currentBase = getBaseCurrency(context);
    if (target.equals(currentBase)) {
      return;
    }

    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      Currency targetCurrency = find(db, target);
      if (targetCurrency == null || targetCurrency.rateToBase.signum() <= 0) {
        throw new IllegalArgumentException("找不到目标本位币或汇率无效");
      }

      BigDecimal pivot = targetCurrency.rateToBase;
      long now = System.currentTimeMillis();
      List<Currency> all = list(db, false);
      ArrayList<String> codes = new ArrayList<>(all.size());
      ArrayList<BigDecimal> nextRates = new ArrayList<>(all.size());
      for (Currency c : all) {
        BigDecimal nextRate = target.equals(c.code)
            ? BigDecimal.ONE
            : c.rateToBase.divide(pivot, 6, RoundingMode.HALF_UP);
        if (nextRate.setScale(6, RoundingMode.HALF_UP).signum() <= 0) {
          throw new IllegalArgumentException("目标本位币与其他币种汇率比值超出精度范围");
        }
        codes.add(c.code);
        nextRates.add(nextRate);
      }
      for (int i = 0; i < codes.size(); i++) {
        String code = codes.get(i);
        ContentValues cv = new ContentValues();
        cv.put("rate_to_base", formatRate(nextRates.get(i)));
        if (target.equals(code)) {
          cv.put("is_enabled", 1);
        }
        cv.put("updated_at", now);
        db.update("currencies", cv, "code=?", new String[] {code});
      }
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }
    setBaseCurrency(context, target);
  }

  /** Lists currencies ordered by {@code sort_order ASC, code ASC}. */
  public static List<Currency> list(SQLiteDatabase db, boolean enabledOnly) {
    if (db == null) return Collections.emptyList();
    if (!db.isReadOnly()) ensure(db);
    else if (!hasTable(db)) return Collections.emptyList();
    List<Currency> result = new ArrayList<>();
    String sql =
        enabledOnly
            ? "SELECT code,name,symbol,rate_to_base,is_enabled,sort_order,updated_at FROM currencies WHERE is_enabled=1 ORDER BY sort_order ASC, code ASC"
            : "SELECT code,name,symbol,rate_to_base,is_enabled,sort_order,updated_at FROM currencies ORDER BY sort_order ASC, code ASC";
    try (Cursor c = db.rawQuery(sql, null)) {
      while (c.moveToNext()) {
        Currency item = readRow(c);
        result.add(item);
        SYMBOL_CACHE.put(item.code, item.symbol);
      }
    }
    return result;
  }

  /** Finds a single currency by code, or returns {@code null} if not present. */
  public static Currency find(SQLiteDatabase db, String code) {
    String normalized = normalizeCode(code);
    if (db == null || normalized.isEmpty()) return null;
    if (!db.isReadOnly()) ensure(db);
    else if (!hasTable(db)) return null;
    try (Cursor c =
        db.rawQuery(
            "SELECT code,name,symbol,rate_to_base,is_enabled,sort_order,updated_at FROM currencies WHERE code=?",
            new String[] {normalized})) {
      if (c.moveToFirst()) {
        Currency item = readRow(c);
        SYMBOL_CACHE.put(item.code, item.symbol);
        return item;
      }
    }
    return null;
  }

  /** Inserts or updates a currency record. */
  public static void saveCurrency(
      SQLiteDatabase db,
      String code,
      String name,
      String symbol,
      BigDecimal rateToBase,
      boolean enabled) {
    if (db == null) throw new IllegalArgumentException("数据库不可用");
    ensure(db);
    String normalizedCode = normalizeCode(code);
    if (normalizedCode.isEmpty() || normalizedCode.length() > 10) {
      throw new IllegalArgumentException("币种代码格式无效");
    }
    String cleanName = name == null ? "" : name.trim();
    if (cleanName.isEmpty()) {
      throw new IllegalArgumentException("币种名称不能为空");
    }
    String cleanSymbol = symbol == null ? "" : symbol.trim();
    if (cleanSymbol.isEmpty()) {
      cleanSymbol = normalizedCode;
    }
    if (rateToBase == null
        || rateToBase.signum() <= 0
        || rateToBase.setScale(6, RoundingMode.HALF_UP).signum() <= 0) {
      throw new IllegalArgumentException("汇率必须大于 0（保留 6 位小数后不能为 0）");
    }

    int sortOrder = nextSortOrder(db, normalizedCode);
    ContentValues cv = new ContentValues();
    cv.put("code", normalizedCode);
    cv.put("name", cleanName);
    cv.put("symbol", cleanSymbol);
    cv.put("rate_to_base", formatRate(rateToBase));
    cv.put("is_enabled", enabled ? 1 : 0);
    cv.put("sort_order", sortOrder);
    cv.put("updated_at", System.currentTimeMillis());
    db.insertWithOnConflict("currencies", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    SYMBOL_CACHE.put(normalizedCode, cleanSymbol);
  }

  /** Deletes a non-base currency by code. Returns true if a row was deleted. */
  public static boolean deleteCurrency(Context context, SQLiteDatabase db, String code) {
    String normalized = normalizeCode(code);
    if (db == null || normalized.isEmpty()) return false;
    if (normalized.equals(getBaseCurrency(context))) {
      throw new IllegalArgumentException("不能删除当前本位币");
    }
    ensure(db);
    return db.delete("currencies", "code=?", new String[] {normalized}) > 0;
  }

  /**
   * Converts {@code amount} from {@code fromCurrencyCode} into the base currency using
   * {@link RoundingMode#HALF_UP} with 2 decimal places. An empty or {@code null}
   * {@code fromCurrencyCode} is treated as legacy {@code "CNY"}.
   */
  public static BigDecimal convertToBase(
      SQLiteDatabase db, BigDecimal amount, String fromCurrencyCode) {
    return convertToBaseInternal(cachedBaseCurrency, db, amount, fromCurrencyCode);
  }

  /** Context-aware overload of {@link #convertToBase(SQLiteDatabase, BigDecimal, String)}. */
  public static BigDecimal convertToBase(
      Context context, SQLiteDatabase db, BigDecimal amount, String fromCurrencyCode) {
    String base = getBaseCurrency(context);
    return convertToBaseInternal(base, db, amount, fromCurrencyCode);
  }

  private static BigDecimal convertToBaseInternal(
      String baseCode, SQLiteDatabase db, BigDecimal amount, String fromCurrencyCode) {
    if (amount == null) return null;
    String code = normalizeCode(fromCurrencyCode);
    if (code.isEmpty()) {
      code = DEFAULT_BASE_CURRENCY;
    }
    if (code.equals(baseCode)) {
      return amount;
    }
    if (db == null) return amount;
    Currency currency = find(db, code);
    if (currency == null || currency.rateToBase == null || currency.rateToBase.signum() <= 0) {
      return amount;
    }
    return amount.multiply(currency.rateToBase).setScale(2, RoundingMode.HALF_UP);
  }

  /** Returns the display symbol for the given currency code (e.g. {@code ¥}, {@code $}, {@code €}). */
  public static String symbol(String code) {
    String normalized = normalizeCode(code);
    if (normalized.isEmpty()) return "¥";
    String cached = SYMBOL_CACHE.get(normalized);
    return cached != null && !cached.isEmpty() ? cached : normalized;
  }

  /** Exports base currency and all currency definitions as JSON for backup. */
  public static JSONObject exportJson(Context context, SQLiteDatabase db) throws JSONException {
    JSONObject root = new JSONObject();
    root.put("baseCurrency", getBaseCurrency(context));
    JSONArray arr = new JSONArray();
    for (Currency c : list(db, false)) {
      JSONObject item = new JSONObject();
      item.put("code", c.code);
      item.put("name", c.name);
      item.put("symbol", c.symbol);
      item.put("rate_to_base", c.rateToBase.toPlainString());
      item.put("is_enabled", c.enabled ? 1 : 0);
      item.put("sort_order", c.sortOrder);
      item.put("updated_at", c.updatedAt);
      arr.put(item);
    }
    root.put("currencies", arr);
    return root;
  }

  /** Imports base currency and currency definitions from a backup JSON object. */
  public static int importJson(Context context, SQLiteDatabase db, JSONObject data)
      throws JSONException {
    if (data == null || db == null || db.isReadOnly()) return 0;
    String base = normalizeCode(data.optString("baseCurrency", ""));
    if (data.has("currencies") && !(data.opt("currencies") instanceof JSONArray)) {
      throw new JSONException("币种列表格式无效");
    }
    JSONArray arr = data.optJSONArray("currencies");
    if (arr == null) {
      if (!base.isEmpty()) {
        setBaseCurrency(context, base);
      }
      return 0;
    }

    // Validate all rows before touching SQLite or SharedPreferences.
    ArrayList<ContentValues> validatedRows = new ArrayList<>(arr.length());
    Map<String, String> importedSymbols = new HashMap<>();
    Map<String, BigDecimal> importedRates = new HashMap<>();
    for (int i = 0; i < arr.length(); i++) {
      JSONObject item = arr.getJSONObject(i);
      String code = normalizeCode(item.optString("code", ""));
      String name = item.optString("name", "").trim();
      String symbol = item.optString("symbol", "").trim();
      String rateRaw = item.optString("rate_to_base", "").trim();
      if (code.isEmpty() || code.length() > 10 || name.isEmpty() || rateRaw.isEmpty()) {
        throw new JSONException("币种备份记录缺少必要字段");
      }
      BigDecimal rate;
      try {
        rate = new BigDecimal(rateRaw);
      } catch (NumberFormatException e) {
        throw new JSONException("币种汇率格式无效：" + rateRaw);
      }
      if (rate.signum() <= 0 || rate.setScale(6, RoundingMode.HALF_UP).signum() <= 0) {
        throw new JSONException("币种汇率必须大于 0（保留 6 位小数后不能为 0）");
      }
      if (symbol.isEmpty()) symbol = code;
      boolean enabled = item.optInt("is_enabled", 1) != 0;
      int sortOrder = item.optInt("sort_order", i);
      long updatedAt = item.optLong("updated_at", System.currentTimeMillis());

      ContentValues cv = new ContentValues();
      cv.put("code", code);
      cv.put("name", name);
      cv.put("symbol", symbol);
      cv.put("rate_to_base", formatRate(rate));
      cv.put("is_enabled", enabled ? 1 : 0);
      cv.put("sort_order", sortOrder);
      cv.put("updated_at", updatedAt);
      validatedRows.add(cv);
      importedSymbols.put(code, symbol);
      importedRates.put(code, rate);
    }

    ensure(db);
    String currentBase = context != null ? getBaseCurrency(context) : cachedBaseCurrency;
    int count = 0;
    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    try {
      if (!base.isEmpty() && !base.equals(currentBase)) {
        BigDecimal oldBaseInNewBase = importedRates.get(currentBase);
        if (oldBaseInNewBase == null) {
          Currency existingNewBase = find(db, base);
          if (existingNewBase != null && existingNewBase.rateToBase.signum() > 0) {
            oldBaseInNewBase = BigDecimal.ONE.divide(existingNewBase.rateToBase, 6, RoundingMode.HALF_UP);
          }
        }
        if (oldBaseInNewBase != null && oldBaseInNewBase.signum() > 0) {
          long now = System.currentTimeMillis();
          for (Currency existing : list(db, false)) {
            if (importedRates.containsKey(existing.code) || existing.rateToBase.signum() <= 0) {
              continue;
            }
            BigDecimal converted = existing.rateToBase.multiply(oldBaseInNewBase).setScale(6, RoundingMode.HALF_UP);
            if (converted.signum() > 0) {
              ContentValues rescaled = new ContentValues();
              rescaled.put("rate_to_base", formatRate(converted));
              rescaled.put("updated_at", now);
              db.update("currencies", rescaled, "code=?", new String[] {existing.code});
            }
          }
        }
      }
      for (ContentValues cv : validatedRows) {
        db.insertWithOnConflict("currencies", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        count++;
      }
      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }

    SYMBOL_CACHE.putAll(importedSymbols);
    if (!base.isEmpty()) {
      setBaseCurrency(context, base);
    }
    return count;
  }

  private static boolean hasTable(SQLiteDatabase db) {
    try (Cursor c =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='currencies'", null)) {
      return c.moveToFirst();
    }
  }

  private static Currency readRow(Cursor c) {
    String code = c.getString(0);
    String name = c.getString(1);
    String symbol = c.getString(2);
    BigDecimal rate;
    try {
      rate = new BigDecimal(c.getString(3));
    } catch (Exception e) {
      rate = BigDecimal.ONE;
    }
    boolean enabled = c.getInt(4) != 0;
    int sortOrder = c.getInt(5);
    long updatedAt = c.getLong(6);
    return new Currency(code, name, symbol, rate, enabled, sortOrder, updatedAt);
  }

  private static int nextSortOrder(SQLiteDatabase db, String code) {
    try (Cursor c = db.rawQuery("SELECT sort_order FROM currencies WHERE code=?", new String[] {code})) {
      if (c.moveToFirst()) return c.getInt(0);
    }
    try (Cursor c = db.rawQuery("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM currencies", null)) {
      if (c.moveToFirst()) return c.getInt(0);
    }
    return 0;
  }

  private static String formatRate(BigDecimal rate) {
    BigDecimal scaled = rate.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros();
    if (scaled.scale() < 2) {
      scaled = scaled.setScale(2, RoundingMode.HALF_UP);
    }
    return scaled.toPlainString();
  }

  static String normalizeCode(String code) {
    return code == null ? "" : code.trim().toUpperCase(Locale.US);
  }
}
