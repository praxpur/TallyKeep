package cn.localledger.app;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Third-party bill CSV parser (WeChat Pay / Alipay), user-defined account & category
 * mapping store, deduplication engine, and transactional importer.
 */
public final class BillImportMapper {
  public static final String PREFS_NAME = "bill_import_mappings";
  private static final String KEY_ACCOUNTS = "account_mappings";
  private static final String KEY_CATEGORIES = "category_mappings";
  private static final int MAX_CSV_BYTES = 20 * 1024 * 1024;

  private static final Map<String, String> DEFAULT_CATEGORY_HINTS;
  static {
    LinkedHashMap<String, String> m = new LinkedHashMap<>();
    m.put("餐饮美食", "meals");
    m.put("餐饮", "meals");
    m.put("美食", "meals");
    m.put("交通出行", "transportation");
    m.put("交通", "transportation");
    m.put("服饰装扮", "clothing");
    m.put("服饰美容", "clothing");
    m.put("日用百货", "dailyNecessities");
    m.put("生活日用", "dailyNecessities");
    m.put("充值缴费", "billsPayment");
    m.put("生活服务", "service");
    m.put("文化休闲", "entertainment");
    m.put("休闲娱乐", "entertainment");
    m.put("运动户外", "sports");
    m.put("医疗健康", "medical");
    m.put("教育培训", "education");
    m.put("数码电器", "digital");
    m.put("家居家装", "homeFurnishing");
    m.put("住房物业", "housing");
    m.put("爱车养车", "transportation");
    m.put("酒店旅游", "travel");
    m.put("母婴亲子", "childrearing");
    m.put("宠物", "pet");
    m.put("美容美发", "beauty");
    m.put("美妆护肤", "makeup");
    m.put("保险", "insurance");
    m.put("投资理财", "financialManagement");
    m.put("金融保险", "insurance");
    m.put("转账红包", "transfer");
    m.put("微信红包", "socialRelations");
    m.put("亲友代付", "socialRelations");
    m.put("扫二维码付款", "shopping");
    m.put("商户消费", "shopping");
    m.put("网购", "shopping");
    m.put("工资", "salary");
    m.put("奖金", "bonus");
    m.put("兼职", "part-timeIncome");
    m.put("退款", "other");
    m.put("公益", "charity");
    DEFAULT_CATEGORY_HINTS = Collections.unmodifiableMap(m);
  }

  public static final class ParsedRow {
    public final String source;
    public final long transactionTime;
    public final String direction;
    public final String amount;
    public final String rawCategory;
    public final String counterparty;
    public final String commodity;
    public final String paymentMethod;
    public final String status;
    public final String orderNumber;
    public final String remark;
    public final boolean ignored;
    public final String ignoreReason;

    ParsedRow(String source, long transactionTime, String direction, String amount,
              String rawCategory, String counterparty, String commodity, String paymentMethod,
              String status, String orderNumber, String remark, boolean ignored, String ignoreReason) {
      this.source = source;
      this.transactionTime = transactionTime;
      this.direction = direction;
      this.amount = amount;
      this.rawCategory = rawCategory;
      this.counterparty = counterparty;
      this.commodity = commodity;
      this.paymentMethod = paymentMethod;
      this.status = status;
      this.orderNumber = orderNumber;
      this.remark = remark;
      this.ignored = ignored;
      this.ignoreReason = ignoreReason;
    }
  }

  public static final class ParseResult {
    public final String source;
    public final List<ParsedRow> allRows;
    public final List<ParsedRow> newRows;
    public final List<ParsedRow> duplicateRows;
    public final List<ParsedRow> ignoredRows;
    public final int errorCount;
    public final Set<String> discoveredPaymentMethods;
    public final Set<String> discoveredCategories;

    ParseResult(String source, List<ParsedRow> allRows, List<ParsedRow> newRows,
                List<ParsedRow> duplicateRows, List<ParsedRow> ignoredRows, int errorCount,
                Set<String> discoveredPaymentMethods, Set<String> discoveredCategories) {
      this.source = source;
      this.allRows = Collections.unmodifiableList(allRows);
      this.newRows = Collections.unmodifiableList(newRows);
      this.duplicateRows = Collections.unmodifiableList(duplicateRows);
      this.ignoredRows = Collections.unmodifiableList(ignoredRows);
      this.errorCount = errorCount;
      this.discoveredPaymentMethods = Collections.unmodifiableSet(discoveredPaymentMethods);
      this.discoveredCategories = Collections.unmodifiableSet(discoveredCategories);
    }

    public String sourceLabel() {
      if ("wechat".equals(source)) return "微信支付账单";
      if ("alipay".equals(source)) return "支付宝账单";
      return "第三方账单";
    }
  }

  public static final class ImportResult {
    public final int imported;
    public final int skippedDuplicates;
    public final int skippedIgnored;
    public final int failed;

    ImportResult(int imported, int skippedDuplicates, int skippedIgnored, int failed) {
      this.imported = imported;
      this.skippedDuplicates = skippedDuplicates;
      this.skippedIgnored = skippedIgnored;
      this.failed = failed;
    }
  }

  private BillImportMapper() {}

  private static SharedPreferences prefs(Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
  }

  public static Map<String, String> getAccountMappings(Context context) {
    return readMap(prefs(context), KEY_ACCOUNTS);
  }

  public static Map<String, String> getCategoryMappings(Context context) {
    return readMap(prefs(context), KEY_CATEGORIES);
  }

  public static void setAccountMapping(Context context, String rawPaymentMethod, String accountId) {
    String key = normalizeKey(rawPaymentMethod);
    if (key.isEmpty()) return;
    Map<String, String> map = getAccountMappings(context);
    String val = accountId == null ? "" : accountId.trim();
    if (val.isEmpty()) map.remove(key);
    else map.put(key, val);
    writeMap(prefs(context), KEY_ACCOUNTS, map);
  }

  public static void removeAccountMapping(Context context, String rawPaymentMethod) {
    setAccountMapping(context, rawPaymentMethod, null);
  }

  public static void setCategoryMapping(Context context, String rawCategory, String categoryId) {
    String key = normalizeKey(rawCategory);
    if (key.isEmpty()) return;
    Map<String, String> map = getCategoryMappings(context);
    String val = categoryId == null ? "" : categoryId.trim();
    if (val.isEmpty()) map.remove(key);
    else map.put(key, val);
    writeMap(prefs(context), KEY_CATEGORIES, map);
  }

  public static void removeCategoryMapping(Context context, String rawCategory) {
    setCategoryMapping(context, rawCategory, null);
  }

  public static String resolveAccountId(Context context, String rawPaymentMethod) {
    String key = normalizeKey(rawPaymentMethod);
    if (key.isEmpty()) return null;
    Map<String, String> map = getAccountMappings(context);
    String exact = map.get(key);
    if (exact != null && !exact.isEmpty()) return exact;
    for (Map.Entry<String, String> entry : map.entrySet()) {
      if (key.equalsIgnoreCase(entry.getKey()) && !entry.getValue().isEmpty()) {
        return entry.getValue();
      }
    }
    return null;
  }

  public static String resolveCategoryId(Context context, SQLiteDatabase db, String rawCategory, String direction) {
    String key = normalizeKey(rawCategory);
    Map<String, CategoryStore.Category> valid = CategoryStore.byId(db);
    if (!key.isEmpty()) {
      Map<String, String> map = getCategoryMappings(context);
      String mapped = map.get(key);
      if (mapped != null && valid.containsKey(mapped)) return mapped;
      for (Map.Entry<String, String> entry : map.entrySet()) {
        if (key.equalsIgnoreCase(entry.getKey()) && valid.containsKey(entry.getValue())) {
          return entry.getValue();
        }
      }
      String hint = DEFAULT_CATEGORY_HINTS.get(key);
      if (hint != null && valid.containsKey(hint)) {
        CategoryStore.Category cat = valid.get(hint);
        if (cat != null && cat.matchesDirection(direction)) return hint;
      }
      for (CategoryStore.Category c : valid.values()) {
        if (c.matchesDirection(direction) && (c.name.equals(key) || key.contains(c.name))) {
          return c.id;
        }
      }
    }
    return "other";
  }

  public static JSONObject exportJson(Context context) throws JSONException {
    JSONObject root = new JSONObject();
    root.put("version", 1);
    root.put("accountMappings", new JSONObject(getAccountMappings(context)));
    root.put("categoryMappings", new JSONObject(getCategoryMappings(context)));
    return root;
  }

  public static int importJson(Context context, JSONObject root) throws JSONException {
    if (root == null) throw new JSONException("映射配置为空");
    int count = 0;
    Map<String, String> accounts = getAccountMappings(context);
    JSONObject accObj = root.optJSONObject("accountMappings");
    if (accObj != null) {
      Iterator<String> keys = accObj.keys();
      while (keys.hasNext()) {
        String rawKey = keys.next();
        String k = normalizeKey(rawKey);
        String v = accObj.optString(rawKey, "").trim();
        if (!k.isEmpty() && !v.isEmpty()) {
          accounts.put(k, v);
          count++;
        }
      }
    }
    Map<String, String> categories = getCategoryMappings(context);
    JSONObject catObj = root.optJSONObject("categoryMappings");
    if (catObj != null) {
      Iterator<String> keys = catObj.keys();
      while (keys.hasNext()) {
        String rawKey = keys.next();
        String k = normalizeKey(rawKey);
        String v = catObj.optString(rawKey, "").trim();
        if (!k.isEmpty() && !v.isEmpty()) {
          categories.put(k, v);
          count++;
        }
      }
    }
    SharedPreferences sp = prefs(context);
    writeMap(sp, KEY_ACCOUNTS, accounts);
    writeMap(sp, KEY_CATEGORIES, categories);
    return count;
  }

  public static ParseResult parseCsv(Context context, Ledger ledger, InputStream in) throws IOException {
    String text = decodeBytes(readAllBytes(in));
    return parseCsvText(context, ledger, text);
  }

  public static ParseResult parseCsvText(Context context, Ledger ledger, String csvText) {
    List<List<String>> rows = parseCsvRows(csvText == null ? "" : csvText);
    String detectedSource = detectSourceFromMetadata(rows);

    int headerIndex = -1;
    Map<String, Integer> cols = null;
    for (int i = 0; i < rows.size(); i++) {
      List<String> r = rows.get(i);
      if (r.size() < 5) continue;
      Map<String, Integer> candidate = indexHeader(r);
      if (candidate.containsKey("time") && candidate.containsKey("amount") && candidate.containsKey("direction")) {
        headerIndex = i;
        cols = candidate;
        break;
      }
    }
    if (headerIndex < 0 || cols == null) {
      throw new IllegalArgumentException("未识别到微信或支付宝账单表头，请确认选择了正确的 CSV 账单文件");
    }

    if ("unknown".equals(detectedSource)) {
      if (cols.containsKey("rawCategory") && cols.containsKey("orderNumber") && hasHeader(rows.get(headerIndex), "交易订单号")) {
        detectedSource = "alipay";
      } else if (hasHeader(rows.get(headerIndex), "交易单号") || hasHeader(rows.get(headerIndex), "当前状态")) {
        detectedSource = "wechat";
      } else if (hasHeader(rows.get(headerIndex), "交易号") || hasHeader(rows.get(headerIndex), "商品名称")) {
        detectedSource = "alipay";
      }
    }

    ExistingBillIndex existing = loadExistingIndex(ledger.getReadableDatabase());
    Set<String> seenInFileOrders = new HashSet<>();
    Set<String> seenInFileKeys = new HashSet<>();

    ArrayList<ParsedRow> all = new ArrayList<>();
    ArrayList<ParsedRow> fresh = new ArrayList<>();
    ArrayList<ParsedRow> dupes = new ArrayList<>();
    ArrayList<ParsedRow> ignored = new ArrayList<>();
    LinkedHashSet<String> methods = new LinkedHashSet<>();
    LinkedHashSet<String> rawCats = new LinkedHashSet<>();
    int errorCount = 0;

    for (int i = headerIndex + 1; i < rows.size(); i++) {
      List<String> r = rows.get(i);
      if (isBlankRow(r)) continue;

      String timeStr = cleanCell(cell(r, cols.get("time")));
      String dirRaw = cleanCell(cell(r, cols.get("direction")));
      String amtRaw = cleanCell(cell(r, cols.get("amount")));
      String counterparty = cleanCell(cell(r, cols.get("counterparty")));
      String commodity = cleanCell(cell(r, cols.get("commodity")));
      String payMethod = cleanCell(cell(r, cols.get("paymentMethod")));
      String status = cleanCell(cell(r, cols.get("status")));
      String rawCat = cleanCell(cell(r, cols.get("rawCategory")));
      String orderNo = cleanCell(cell(r, cols.get("orderNumber")));
      String remark = cleanCell(cell(r, cols.get("remark")));

      if (!payMethod.isEmpty() && !"/".equals(payMethod)) methods.add(payMethod);
      if (!rawCat.isEmpty() && !"/".equals(rawCat)) rawCats.add(rawCat);

      long ts = parseTimestamp(timeStr);
      String direction = parseDirection(dirRaw);
      String normalizedAmt = normalizeAmount(amtRaw);

      if (ts <= 0 || normalizedAmt == null) {
        errorCount++;
        continue;
      }

      boolean rowIgnored = false;
      String ignoreReason = "";
      if ("neutral".equals(direction)) {
        rowIgnored = true;
        ignoreReason = dirRaw.isEmpty() ? "不计收支" : dirRaw;
      } else if (isClosedOrFailedStatus(status)) {
        rowIgnored = true;
        ignoreReason = status;
      }

      ParsedRow parsed = new ParsedRow(
          detectedSource, ts, direction, normalizedAmt,
          "/".equals(rawCat) ? "" : rawCat,
          "/".equals(counterparty) ? "" : counterparty,
          "/".equals(commodity) ? "" : commodity,
          "/".equals(payMethod) ? "" : payMethod,
          status,
          "/".equals(orderNo) ? "" : orderNo,
          "/".equals(remark) ? "" : remark,
          rowIgnored, ignoreReason
      );
      all.add(parsed);

      if (rowIgnored) {
        ignored.add(parsed);
        continue;
      }

      String compositeKey = ts + "|" + normalizedAmt + "|" + direction;
      boolean isDup;
      if (!parsed.orderNumber.isEmpty()) {
        isDup = existing.orderNumbers.contains(parsed.orderNumber)
            || !seenInFileOrders.add(parsed.orderNumber);
      } else {
        isDup = existing.compositeKeys.contains(compositeKey)
            || !seenInFileKeys.add(compositeKey);
      }

      if (isDup) {
        dupes.add(parsed);
      } else {
        fresh.add(parsed);
      }
    }

    return new ParseResult(detectedSource, all, fresh, dupes, ignored, errorCount, methods, rawCats);
  }

  public static ImportResult importParsed(Context context, Ledger ledger, ParseResult parsed) throws JSONException {
    if (parsed == null) return new ImportResult(0, 0, 0, 0);
    SQLiteDatabase db = ledger.getWritableDatabase();
    Set<String> validAccounts = loadValidAccountIds(db);
    ExistingBillIndex existing = loadExistingIndex(db);
    BookStore.Book activeBook = BookStore.getActiveBook(context, db);
    String targetBookId = (activeBook != null && !activeBook.id.isEmpty()) ? activeBook.id : BookStore.DEFAULT_BOOK_ID;
    Map<String, BigDecimal> accountChanges = new LinkedHashMap<>();
    int imported = 0;
    int skippedDuplicates = parsed.duplicateRows.size();
    int skippedIgnored = parsed.ignoredRows.size();
    int failed = 0;

    db.beginTransaction();
    try {
      for (ParsedRow row : parsed.newRows) {
        String compositeKey = row.transactionTime + "|" + row.amount + "|" + row.direction;
        boolean isDup = !row.orderNumber.isEmpty()
            ? existing.orderNumbers.contains(row.orderNumber)
            : existing.compositeKeys.contains(compositeKey);
        if (isDup) {
          skippedDuplicates++;
          continue;
        }
        db.execSQL("SAVEPOINT bill_import_row");
        boolean released = false;
        try {
          JSONObject bill = buildBillJson(context, db, row, validAccounts, targetBookId);
          Ledger.validateBill(bill);
          ContentValues v = new ContentValues();
          v.put("id", bill.getString("billId"));
          v.put("transaction_time", bill.getLong("transactionTime"));
          v.put("raw", bill.toString());
          db.insertOrThrow("bills", null, v);

          if (AccountPosting.linked(bill)) {
            Map<String, BigDecimal> delta = AccountPosting.applyChange(db, null, bill);
            for (Map.Entry<String, BigDecimal> e : delta.entrySet()) {
              BigDecimal prev = accountChanges.get(e.getKey());
              accountChanges.put(e.getKey(), (prev == null ? BigDecimal.ZERO : prev).add(e.getValue()));
            }
          }
          db.execSQL("RELEASE SAVEPOINT bill_import_row");
          released = true;
          if (!row.orderNumber.isEmpty()) existing.orderNumbers.add(row.orderNumber);
          existing.compositeKeys.add(compositeKey);
          imported++;
        } catch (JSONException | IllegalArgumentException | IllegalStateException e) {
          if (!released) {
            db.execSQL("ROLLBACK TO SAVEPOINT bill_import_row");
            db.execSQL("RELEASE SAVEPOINT bill_import_row");
          }
          failed++;
        }
      }
      db.setTransactionSuccessful();
    } finally {
      db.endTransaction();
    }

    if (!accountChanges.isEmpty()) {
      AccountBalanceAlert.changedAfterCommit(context.getApplicationContext(), db, accountChanges);
      CreditDueReminders.requestCheck(context.getApplicationContext());
    }
    return new ImportResult(imported, skippedDuplicates, skippedIgnored, failed);
  }

  private static JSONObject buildBillJson(
      Context context, SQLiteDatabase db, ParsedRow row, Set<String> validAccounts, String bookId)
      throws JSONException {
    JSONObject bill = new JSONObject();
    bill.put("billId", UUID.randomUUID().toString());
    bill.put("transactionType", row.direction);
    bill.put("transactionTime", row.transactionTime);
    bill.put("amount", row.amount);
    bill.put("category", resolveCategoryId(context, db, row.rawCategory, row.direction));
    bill.put("currency", "CNY");
    bill.put("bookId", (bookId == null || bookId.trim().isEmpty()) ? BookStore.DEFAULT_BOOK_ID : bookId.trim());
    bill.put("isDuplicate", false);
    bill.put("source", "alipay".equals(row.source) ? "alipay_csv" : "wechat_csv");

    if (!row.counterparty.isEmpty()) {
      bill.put("merchant_name", row.counterparty);
    }
    String combinedRemark = combineRemarks(row.commodity, row.remark);
    if (!combinedRemark.isEmpty()) {
      bill.put("remarks", combinedRemark);
    }
    if (!row.orderNumber.isEmpty()) {
      bill.put("orderNumber", row.orderNumber);
    }
    if (!row.paymentMethod.isEmpty()) {
      bill.put("paymentMethod", row.paymentMethod);
    }

    String mappedAccountId = resolveAccountId(context, row.paymentMethod);
    if (mappedAccountId == null || !validAccounts.contains(mappedAccountId)) {
      String matched = AccountMatcher.resolveAccountId(
          context, db, row.paymentMethod, "alipay".equals(row.source) ? "支付宝" : "微信");
      if (!matched.isEmpty()) mappedAccountId = matched;
    }
    if (mappedAccountId != null && validAccounts.contains(mappedAccountId)) {
      bill.put("accountId", mappedAccountId);
      bill.put("accountPostingVersion", 1);
    }
    return bill;
  }

  private static String combineRemarks(String commodity, String remark) {
    if (commodity.isEmpty()) return remark;
    if (remark.isEmpty() || commodity.equals(remark)) return commodity;
    return commodity + " · " + remark;
  }

  private static final class ExistingBillIndex {
    final Set<String> orderNumbers = new HashSet<>();
    final Set<String> compositeKeys = new HashSet<>();
  }

  private static ExistingBillIndex loadExistingIndex(SQLiteDatabase db) {
    ExistingBillIndex idx = new ExistingBillIndex();
    collectIndexFromTable(db, "bills", idx);
    if (tableExists(db, "recycled_bills")) {
      collectIndexFromTable(db, "recycled_bills", idx);
    }
    return idx;
  }

  private static void collectIndexFromTable(
      SQLiteDatabase db, String table, ExistingBillIndex idx) {
    try (Cursor c = db.rawQuery("SELECT transaction_time, raw FROM " + table, null)) {
      while (c.moveToNext()) {
        long time = c.getLong(0);
        try {
          JSONObject raw = new JSONObject(c.getString(1));
          String order = raw.optString("orderNumber", "").trim();
          if (!order.isEmpty()) idx.orderNumbers.add(order);
          String dir = raw.optString("transactionType", "");
          String amtStr = raw.optString("amount", "");
          if (!dir.isEmpty() && !amtStr.isEmpty()) {
            try {
              String normAmt = new BigDecimal(amtStr).stripTrailingZeros().toPlainString();
              idx.compositeKeys.add(time + "|" + normAmt + "|" + dir);
            } catch (NumberFormatException ignored) {
            }
          }
        } catch (JSONException ignored) {
        }
      }
    }
  }

  private static boolean tableExists(SQLiteDatabase db, String name) {
    try (Cursor c = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", new String[]{name})) {
      return c.moveToFirst();
    }
  }

  private static Set<String> loadValidAccountIds(SQLiteDatabase db) {
    HashSet<String> ids = new HashSet<>();
    try (Cursor c = db.rawQuery("SELECT id FROM asset_accounts", null)) {
      while (c.moveToNext()) ids.add(c.getString(0));
    }
    return ids;
  }

  private static String detectSourceFromMetadata(List<List<String>> rows) {
    int limit = Math.min(rows.size(), 25);
    for (int i = 0; i < limit; i++) {
      for (String cell : rows.get(i)) {
        if (cell.contains("微信支付")) return "wechat";
        if (cell.contains("支付宝")) return "alipay";
      }
    }
    return "unknown";
  }

  private static boolean hasHeader(List<String> row, String target) {
    for (String c : row) {
      if (target.equals(cleanCell(c))) return true;
    }
    return false;
  }

  private static Map<String, Integer> indexHeader(List<String> row) {
    HashMap<String, Integer> map = new HashMap<>();
    for (int i = 0; i < row.size(); i++) {
      String h = cleanCell(row.get(i));
      if ("交易时间".equals(h) || "付款时间".equals(h) && !map.containsKey("time") || "交易创建时间".equals(h) && !map.containsKey("time")) {
        if ("交易时间".equals(h) || !map.containsKey("time")) map.put("time", i);
      } else if ("收/支".equals(h)) {
        map.put("direction", i);
      } else if ("金额".equals(h) || "金额(元)".equals(h) || "金额（元）".equals(h)) {
        map.put("amount", i);
      } else if ("交易对方".equals(h)) {
        map.put("counterparty", i);
      } else if ("商品".equals(h) || "商品说明".equals(h) || "商品名称".equals(h)) {
        map.put("commodity", i);
      } else if ("支付方式".equals(h) || "收/付款方式".equals(h)) {
        map.put("paymentMethod", i);
      } else if ("当前状态".equals(h) || "交易状态".equals(h)) {
        map.put("status", i);
      } else if ("交易分类".equals(h) || "交易类型".equals(h) && !map.containsKey("rawCategory")) {
        if ("交易分类".equals(h) || !map.containsKey("rawCategory")) map.put("rawCategory", i);
      } else if ("交易单号".equals(h) || "交易订单号".equals(h) || "交易号".equals(h)) {
        map.put("orderNumber", i);
      } else if ("备注".equals(h)) {
        map.put("remark", i);
      }
    }
    return map;
  }

  private static String cell(List<String> row, Integer idx) {
    if (idx == null || idx < 0 || idx >= row.size()) return "";
    return row.get(idx);
  }

  private static String cleanCell(String s) {
    if (s == null) return "";
    return s.replace("\t", "").replace("\uFEFF", "").trim();
  }

  private static boolean isBlankRow(List<String> r) {
    for (String s : r) {
      if (!cleanCell(s).isEmpty()) return false;
    }
    return true;
  }

  private static String parseDirection(String raw) {
    if ("支出".equals(raw)) return "expenses";
    if ("收入".equals(raw)) return "income";
    return "neutral";
  }

  private static boolean isClosedOrFailedStatus(String status) {
    if (status == null || status.isEmpty()) return false;
    return status.contains("关闭") || status.contains("失败") || status.contains("撤销") || status.contains("已全额退款");
  }

  private static String normalizeAmount(String raw) {
    if (raw == null || raw.isEmpty()) return null;
    String cleaned = raw.replace("¥", "").replace("￥", "").replace(",", "").replace(" ", "").trim();
    if (cleaned.isEmpty()) return null;
    try {
      BigDecimal bd = MoneyValues.parse(cleaned, false);
      if (bd.signum() <= 0) return null;
      return bd.stripTrailingZeros().toPlainString();
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private static long parseTimestamp(String raw) {
    if (raw == null || raw.isEmpty()) return -1;
    String[] patterns = {"yyyy-MM-dd HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm"};
    for (String p : patterns) {
      SimpleDateFormat sdf = new SimpleDateFormat(p, Locale.US);
      sdf.setLenient(false);
      ParsePosition pos = new ParsePosition(0);
      Date d = sdf.parse(raw, pos);
      if (d != null && pos.getIndex() == raw.length()) {
        return d.getTime();
      }
    }
    return -1;
  }

  private static byte[] readAllBytes(InputStream in) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buf = new byte[8192];
    int total = 0;
    int read;
    while ((read = in.read(buf)) != -1) {
      total += read;
      if (total > MAX_CSV_BYTES) throw new IOException("CSV 文件过大（超过 20MB）");
      out.write(buf, 0, read);
    }
    return out.toByteArray();
  }

  private static String decodeBytes(byte[] bytes) {
    int offset = 0;
    if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
      offset = 3;
      return new String(bytes, offset, bytes.length - offset, StandardCharsets.UTF_8);
    }
    try {
      return StandardCharsets.UTF_8.newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(bytes))
          .toString();
    } catch (CharacterCodingException e) {
      return new String(bytes, Charset.forName("GBK"));
    }
  }

  private static List<List<String>> parseCsvRows(String text) {
    ArrayList<List<String>> rows = new ArrayList<>();
    ArrayList<String> currentRow = new ArrayList<>();
    StringBuilder cell = new StringBuilder();
    boolean inQuotes = false;
    int len = text.length();
    for (int i = 0; i < len; i++) {
      char ch = text.charAt(i);
      if (inQuotes) {
        if (ch == '"') {
          if (i + 1 < len && text.charAt(i + 1) == '"') {
            cell.append('"');
            i++;
          } else {
            inQuotes = false;
          }
        } else {
          cell.append(ch);
        }
      } else {
        if (ch == '"') {
          inQuotes = true;
        } else if (ch == ',') {
          currentRow.add(cell.toString());
          cell.setLength(0);
        } else if (ch == '\r' || ch == '\n') {
          if (ch == '\r' && i + 1 < len && text.charAt(i + 1) == '\n') i++;
          currentRow.add(cell.toString());
          cell.setLength(0);
          rows.add(currentRow);
          currentRow = new ArrayList<>();
        } else {
          cell.append(ch);
        }
      }
    }
    if (cell.length() > 0 || !currentRow.isEmpty()) {
      currentRow.add(cell.toString());
      rows.add(currentRow);
    }
    return rows;
  }

  private static String normalizeKey(String key) {
    return key == null ? "" : key.trim();
  }

  private static Map<String, String> readMap(SharedPreferences sp, String key) {
    LinkedHashMap<String, String> map = new LinkedHashMap<>();
    String raw = sp.getString(key, "");
    if (raw == null || raw.isEmpty()) return map;
    try {
      JSONObject obj = new JSONObject(raw);
      Iterator<String> it = obj.keys();
      while (it.hasNext()) {
        String k = it.next();
        String v = obj.optString(k, "").trim();
        if (!k.trim().isEmpty() && !v.isEmpty()) {
          map.put(k.trim(), v);
        }
      }
    } catch (JSONException ignored) {
    }
    return map;
  }

  private static void writeMap(SharedPreferences sp, String key, Map<String, String> map) {
    JSONObject obj = new JSONObject();
    try {
      for (Map.Entry<String, String> e : map.entrySet()) {
        if (!e.getKey().isEmpty() && !e.getValue().isEmpty()) {
          obj.put(e.getKey(), e.getValue());
        }
      }
    } catch (JSONException ignored) {
    }
    sp.edit().putString(key, obj.toString()).apply();
  }
}
