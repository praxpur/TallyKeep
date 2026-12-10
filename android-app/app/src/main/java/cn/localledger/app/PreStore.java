package cn.localledger.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * 应收应付：等待收款 / 付款的记账草稿，独立于 bills 保存。
 *
 * <p>对齐小星记账：应收款与应付款在「收款 / 付款」之前都不计入收支统计、不影响账户余额，也不出现在首页明细里；
 * 确认收付款的那一步才生成正式账单并按所选账户记账。借贷往来（借入借出）属于 LoansActivity，不在这里。
 */
public final class PreStore {
  public static final String KIND_INCOME = "income";
  public static final String KIND_EXPENSE = "expenses";
  public static final String STATUS_PENDING = "pending";
  public static final String STATUS_DONE = "done";

  private static final String TABLE = "pre_bills";
  private static final String LEGACY_TABLE = "expected_income";

  private PreStore() {}

  /** 一条应收款（kind=income）或应付款（kind=expenses）。 */
  public static final class Item {
    public final String id;
    public final String kind;
    public final BigDecimal amount;
    public final long expectedAt;
    public final String category;
    public final String categoryName;
    public final String merchant;
    public final String remarks;
    public final String accountId;
    public final String bookId;
    public final String status;
    public final long createdAt;
    public final long settleAt;
    public final BigDecimal settleAmount;
    public final String settleBillId;

    Item(
        String id,
        String kind,
        BigDecimal amount,
        long expectedAt,
        String category,
        String categoryName,
        String merchant,
        String remarks,
        String accountId,
        String bookId,
        String status,
        long createdAt,
        long settleAt,
        BigDecimal settleAmount,
        String settleBillId) {
      this.id = id;
      this.kind = kind;
      this.amount = amount;
      this.expectedAt = expectedAt;
      this.category = category;
      this.categoryName = categoryName;
      this.merchant = merchant;
      this.remarks = remarks;
      this.accountId = accountId;
      this.bookId = bookId;
      this.status = status;
      this.createdAt = createdAt;
      this.settleAt = settleAt;
      this.settleAmount = settleAmount;
      this.settleBillId = settleBillId;
    }

    public boolean pending() {
      return STATUS_PENDING.equals(status);
    }

    /** 列表标题：有商户显示商户，否则显示分类。 */
    public String title() {
      return merchant == null || merchant.isEmpty() ? categoryName : merchant;
    }
  }

  public static final class Summary {
    public final BigDecimal pendingTotal;
    public final int pendingCount;
    public final BigDecimal doneTotal;
    public final int doneCount;

    Summary(BigDecimal pendingTotal, int pendingCount, BigDecimal doneTotal, int doneCount) {
      this.pendingTotal = pendingTotal;
      this.pendingCount = pendingCount;
      this.doneTotal = doneTotal;
      this.doneCount = doneCount;
    }
  }

  public static void ensure(SQLiteDatabase db) {
    if (db == null || db.isReadOnly()) return;
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS "
            + TABLE
            + "(id TEXT PRIMARY KEY, kind TEXT NOT NULL, amount TEXT NOT NULL, "
            + "expected_at INTEGER NOT NULL, account_id TEXT NOT NULL DEFAULT '', "
            + "book_id TEXT NOT NULL DEFAULT '', status TEXT NOT NULL, raw TEXT NOT NULL DEFAULT '{}', "
            + "created_at INTEGER NOT NULL, settle_at INTEGER NOT NULL DEFAULT 0, "
            + "settle_amount TEXT NOT NULL DEFAULT '', settle_account_id TEXT NOT NULL DEFAULT '', "
            + "settle_bill_id TEXT NOT NULL DEFAULT '')");
    migrateLegacy(db);
  }

  /** 旧的「预收入」只有收入一项且存在独立表里，升级时并入应收款，保留原金额与时间。 */
  private static void migrateLegacy(SQLiteDatabase db) {
    if (!tableExists(db, LEGACY_TABLE)) return;
    List<ContentValues> rows = new ArrayList<>();
    try (Cursor c =
        db.rawQuery(
            "SELECT id,amount,merchant,remarks,created_at FROM " + LEGACY_TABLE, null)) {
      while (c.moveToNext()) {
        String id = c.getString(0);
        String amount = c.getString(1);
        String merchant = c.getString(2);
        String remarks = c.getString(3);
        long createdAt = c.getLong(4);
        if (id == null || id.trim().isEmpty()) continue;
        try {
          BigDecimal parsed = MoneyValues.parse(amount, false);
          if (parsed.signum() <= 0) continue;
        } catch (RuntimeException ignored) {
          continue;
        }
        JSONObject draft = new JSONObject();
        try {
          draft.put("billId", id);
          draft.put("transactionType", KIND_INCOME);
          draft.put("amount", amount);
          draft.put("category", "other");
          draft.put("merchant_name", merchant == null ? "" : merchant);
          draft.put("remarks", remarks == null ? "" : remarks);
          draft.put("currency", "CNY");
          draft.put("type", "pre_bill");
          draft.put("transactionTime", createdAt > 0 ? createdAt : System.currentTimeMillis());
        } catch (JSONException ignored) {
          continue;
        }
        ContentValues v = new ContentValues();
        v.put("id", id);
        v.put("kind", KIND_INCOME);
        v.put("amount", amount);
        v.put("expected_at", createdAt > 0 ? createdAt : System.currentTimeMillis());
        v.put("account_id", "");
        v.put("book_id", "");
        v.put("status", STATUS_PENDING);
        v.put("raw", draft.toString());
        v.put("created_at", createdAt);
        rows.add(v);
      }
    } catch (RuntimeException ignored) {
      return;
    }
    if (!rows.isEmpty()) {
      for (ContentValues v : rows) {
        db.insertWithOnConflict(TABLE, null, v, SQLiteDatabase.CONFLICT_IGNORE);
      }
    }
    db.execSQL("DELETE FROM " + LEGACY_TABLE);
  }

  private static boolean tableExists(SQLiteDatabase db, String name) {
    try (Cursor c =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", new String[] {name})) {
      return c.moveToFirst();
    } catch (RuntimeException ignored) {
      return false;
    }
  }

  /**
   * 记账页勾选「应付款 / 应收款」后保存到这里。draft 为完整的账单草稿 JSON，收付款时再补齐账户与时间。
   */
  public static String insert(SQLiteDatabase db, JSONObject draft) throws JSONException {
    ensure(db);
    String id = draft.optString("billId", "").trim();
    if (id.isEmpty()) {
      id = UUID.randomUUID().toString();
      draft.put("billId", id);
    }
    String kind = KIND_EXPENSE.equals(draft.optString("transactionType")) ? KIND_EXPENSE : KIND_INCOME;
    BigDecimal amount = MoneyValues.parse(draft.getString("amount"), false);
    if (amount.signum() <= 0) throw new JSONException("金额须大于零");
    long expectedAt = draft.optLong("transactionTime", 0L);
    if (expectedAt <= 0) throw new JSONException("缺少预计收付时间");
    String accountId = draft.optString("accountId", "");
    if (!accountId.isEmpty() && !accountExists(db, accountId)) accountId = "";
    String bookId = draft.optString("bookId", "");
    ContentValues v = new ContentValues();
    v.put("id", id);
    v.put("kind", kind);
    v.put("amount", amount.toPlainString());
    v.put("expected_at", expectedAt);
    v.put("account_id", accountId);
    v.put("book_id", bookId);
    v.put("status", STATUS_PENDING);
    v.put("raw", draft.toString());
    v.put("created_at", System.currentTimeMillis());
    v.put("settle_at", 0L);
    v.put("settle_amount", "");
    v.put("settle_account_id", "");
    v.put("settle_bill_id", "");
    db.insertOrThrow(TABLE, null, v);
    return id;
  }

  public static void delete(SQLiteDatabase db, String id) {
    ensure(db);
    db.delete(TABLE, "id=? AND status=?", new String[] {id, STATUS_PENDING});
  }

  private static boolean accountExists(SQLiteDatabase db, String accountId) {
    try (Cursor c =
        db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", new String[] {accountId})) {
      return c.moveToFirst();
    }
  }

  public static List<Item> list(SQLiteDatabase db, String kind, String bookId, boolean pendingOnly) {
    ensure(db);
    if (!tableExists(db, TABLE)) return new ArrayList<>();
    Map<String, CategoryStore.Category> categoryMap = CategoryStore.byId(db);
    List<Item> out = new ArrayList<>();
    StringBuilder sql = new StringBuilder("SELECT * FROM " + TABLE + " WHERE kind=?");
    List<String> args = new ArrayList<>();
    args.add(kind);
    if (pendingOnly) {
      sql.append(" AND status=?");
      args.add(STATUS_PENDING);
    }
    if (bookId != null && !bookId.isEmpty()) {
      sql.append(" AND (book_id=? OR book_id='')");
      args.add(bookId);
    }
    sql.append(" ORDER BY expected_at DESC, created_at DESC");
    try (Cursor c = db.rawQuery(sql.toString(), args.toArray(new String[0]))) {
      while (c.moveToNext()) out.add(readRow(c, categoryMap));
    }
    return out;
  }

  public static Item find(SQLiteDatabase db, String id) {
    ensure(db);
    if (!tableExists(db, TABLE)) return null;
    Map<String, CategoryStore.Category> categoryMap = CategoryStore.byId(db);
    try (Cursor c = db.rawQuery("SELECT * FROM " + TABLE + " WHERE id=?", new String[] {id})) {
      return c.moveToNext() ? readRow(c, categoryMap) : null;
    }
  }

  private static Item readRow(Cursor c, Map<String, CategoryStore.Category> categoryMap) {
    String rawText = c.getString(c.getColumnIndexOrThrow("raw"));
    String category = "other";
    String merchant = "";
    String remarks = "";
    try {
      JSONObject raw = new JSONObject(rawText == null ? "{}" : rawText);
      category = raw.optString("category", "other");
      merchant = raw.optString("merchant_name", raw.optString("merchantName", ""));
      remarks = raw.optString("remarks", "");
    } catch (JSONException ignored) {
      // 保留默认值，列表不因单行异常崩溃。
    }
    BigDecimal settle = BigDecimal.ZERO;
    String settleText = c.getString(c.getColumnIndexOrThrow("settle_amount"));
    if (settleText != null && !settleText.isEmpty()) {
      try {
        settle = MoneyValues.parse(settleText, false);
      } catch (RuntimeException ignored) {
        settle = BigDecimal.ZERO;
      }
    }
    return new Item(
        c.getString(c.getColumnIndexOrThrow("id")),
        c.getString(c.getColumnIndexOrThrow("kind")),
        parseMoneyOrZero(c.getString(c.getColumnIndexOrThrow("amount"))),
        c.getLong(c.getColumnIndexOrThrow("expected_at")),
        category,
        CategoryStore.displayName(categoryMap, category),
        merchant,
        remarks,
        c.getString(c.getColumnIndexOrThrow("account_id")),
        c.getString(c.getColumnIndexOrThrow("book_id")),
        c.getString(c.getColumnIndexOrThrow("status")),
        c.getLong(c.getColumnIndexOrThrow("created_at")),
        c.getLong(c.getColumnIndexOrThrow("settle_at")),
        settle,
        c.getString(c.getColumnIndexOrThrow("settle_bill_id")));
  }

  public static Summary summary(SQLiteDatabase db, String kind, String bookId) {
    BigDecimal pendingTotal = BigDecimal.ZERO;
    int pendingCount = 0;
    for (Item item : list(db, kind, bookId, true)) {
      pendingTotal = pendingTotal.add(item.amount);
      pendingCount++;
    }
    BigDecimal doneTotal = BigDecimal.ZERO;
    int doneCount = 0;
    for (Item item : list(db, kind, bookId, false)) {
      if (item.pending()) continue;
      doneTotal = doneTotal.add(item.settleAmount.signum() > 0 ? item.settleAmount : item.amount);
      doneCount++;
    }
    return new Summary(pendingTotal, pendingCount, doneTotal, doneCount);
  }

  /** 首页入口用的应收 / 应付待处理笔数。 */
  public static int pendingCount(Context context, String kind) {
    try (Ledger ledger = new Ledger(context)) {
      return list(ledger.getWritableDatabase(), kind, BookStore.getActiveBookId(context), true).size();
    } catch (RuntimeException e) {
      return 0;
    }
  }

  /**
   * 确认收款 / 付款：在同一个事务里生成正式账单、按所选账户记账，并把应收应付标记为已收付。
   *
   * @param amount 单笔时可修改实际收付金额；多笔时为 null（批量不支持改金额，与小星一致）
   * @param merge 多笔时是否合并为一笔明细
   * @return 受影响的账户余额变动，供余额提醒使用
   */
  private static boolean billIdExists(SQLiteDatabase db, String billId) {
    try (Cursor c = db.rawQuery("SELECT 1 FROM bills WHERE id=? LIMIT 1", new String[] {billId})) {
      if (c.moveToFirst()) return true;
    }
    if (tableExists(db, "recycled_bills")) {
      try (Cursor c =
          db.rawQuery("SELECT 1 FROM recycled_bills WHERE id=? LIMIT 1", new String[] {billId})) {
        if (c.moveToFirst()) return true;
      }
    }
    return false;
  }

  private static String nextUniqueBillId(SQLiteDatabase db, String preferred) {
    String candidate = preferred == null ? "" : preferred.trim();
    if (candidate.isEmpty() || billIdExists(db, candidate)) {
      do {
        candidate = UUID.randomUUID().toString();
      } while (billIdExists(db, candidate));
    }
    return candidate;
  }

  private static List<BigDecimal> distributeAmount(
      BigDecimal targetTotal, List<BigDecimal> weights) {
    int count = weights.size();
    List<BigDecimal> shares = new ArrayList<>(Collections.nCopies(count, BigDecimal.ZERO.setScale(2)));
    if (count == 0 || targetTotal.signum() <= 0) return shares;

    BigInteger targetCents = targetTotal.movePointRight(2).toBigIntegerExact();
    BigInteger sumWeightCents = BigInteger.ZERO;
    BigInteger[] weightCents = new BigInteger[count];
    for (int i = 0; i < count; i++) {
      weightCents[i] = weights.get(i).movePointRight(2).toBigIntegerExact();
      sumWeightCents = sumWeightCents.add(weightCents[i]);
    }
    if (sumWeightCents.signum() <= 0) {
      BigInteger[] qr = targetCents.divideAndRemainder(BigInteger.valueOf(count));
      int rem = qr[1].intValue();
      for (int i = 0; i < count; i++) {
        shares.set(i, new BigDecimal(qr[0].add(i < rem ? BigInteger.ONE : BigInteger.ZERO), 2));
      }
      return shares;
    }

    BigInteger[] floors = new BigInteger[count];
    BigInteger[] remainders = new BigInteger[count];
    BigInteger allocated = BigInteger.ZERO;
    for (int i = 0; i < count; i++) {
      BigInteger prod = targetCents.multiply(weightCents[i]);
      floors[i] = prod.divide(sumWeightCents);
      remainders[i] = prod.remainder(sumWeightCents);
      allocated = allocated.add(floors[i]);
    }
    BigInteger diff = targetCents.subtract(allocated);
    if (diff.signum() < 0 || diff.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) {
      throw new ArithmeticException("Cent allocation overflow");
    }
    int missingCents = diff.intValue();
    if (missingCents > 0) {
      List<Integer> order = new ArrayList<>(count);
      for (int i = 0; i < count; i++) {
        if (remainders[i].signum() > 0) order.add(i);
      }
      order.sort(
          (a, b) -> {
            int cmp = remainders[b].compareTo(remainders[a]);
            if (cmp != 0) return cmp;
            cmp = weightCents[b].compareTo(weightCents[a]);
            if (cmp != 0) return cmp;
            return Integer.compare(a, b);
          });
      for (int i = 0; i < missingCents && i < order.size(); i++) {
        int idx = order.get(i);
        floors[idx] = floors[idx].add(BigInteger.ONE);
      }
    }
    for (int i = 0; i < count; i++) {
      shares.set(i, new BigDecimal(floors[i], 2));
    }
    return shares;
  }

  public static Map<String, BigDecimal> settle(
      Context context,
      SQLiteDatabase db,
      List<String> ids,
      BigDecimal amount,
      String accountId,
      long occurredAt,
      boolean merge)
      throws JSONException {
    ensure(db);
    if (ids == null || ids.isEmpty()) throw new JSONException("请先勾选要收付款的记录");
    Set<String> uniqueIds = new LinkedHashSet<>();
    for (String id : ids) {
      if (id == null) continue;
      String clean = id.trim();
      if (!clean.isEmpty()) uniqueIds.add(clean);
    }
    if (uniqueIds.isEmpty()) throw new JSONException("请先勾选要收付款的记录");

    String cleanAccount = accountId == null ? "" : accountId.trim();
    long now = System.currentTimeMillis();
    long at = occurredAt > 0 ? occurredAt : now;
    if (at > now) throw new JSONException("收付款时间不能晚于当前时间");
    if (amount != null && (amount.signum() <= 0 || amount.scale() > 2)) {
      throw new JSONException("实际金额须大于零且最多两位小数");
    }

    Map<String, BigDecimal> changes = new LinkedHashMap<>();
    boolean ownTx = !db.inTransaction();
    boolean committed = false;
    if (ownTx) db.beginTransaction();
    try {
      BillRecycleBin.ensure(db);
      AccountProfiles.ensure(db);
      List<Item> items = new ArrayList<>();
      List<JSONObject> drafts = new ArrayList<>();
      List<BigDecimal> itemAmounts = new ArrayList<>();
      for (String id : uniqueIds) {
        Item item = find(db, id);
        if (item == null) throw new JSONException("应收应付记录不存在");
        if (!item.pending()) throw new JSONException("所选记录已收付，请刷新后重试");
        items.add(item);
        itemAmounts.add(item.amount);
        try (Cursor c = db.rawQuery("SELECT raw FROM " + TABLE + " WHERE id=?", new String[] {id})) {
          JSONObject draft = c.moveToFirst() ? new JSONObject(c.getString(0)) : new JSONObject();
          drafts.add(draft);
        }
      }
      if (items.size() > 1 && amount != null) throw new JSONException("多笔收付款不支持修改金额");
      if (!cleanAccount.isEmpty() && !accountExists(db, cleanAccount)) {
        throw new JSONException("收款账户不存在或已被删除");
      }
      String kind = items.get(0).kind;
      BigDecimal total = BigDecimal.ZERO;
      for (Item item : items) {
        if (!kind.equals(item.kind)) throw new JSONException("应收款与应付款不能一起收付");
        total = total.add(item.amount);
      }

      boolean merged = merge && items.size() > 1;
      if (merged) {
        BigDecimal mergedAmount = total;
        String mergedBillId = nextUniqueBillId(db, UUID.randomUUID().toString());
        JSONObject bill = buildBill(drafts.get(0), kind, mergedAmount, at, cleanAccount);
        bill.put("billId", mergedBillId);
        bill.put(
            "remarks",
            joinRemarks(
                items, KIND_INCOME.equals(kind) ? "应收款" : "应付款"));
        Ledger.validateBill(bill);
        insertBill(db, bill);
        mergeChanges(changes, AccountPosting.applyChange(db, null, bill));
        List<BigDecimal> perItemSettled = distributeAmount(mergedAmount, itemAmounts);
        for (int i = 0; i < items.size(); i++) {
          Item item = items.get(i);
          markDone(
              db,
              item.id,
              item.settleAmount.add(perItemSettled.get(i)),
              cleanAccount,
              at,
              mergedBillId);
        }
      } else {
        for (int i = 0; i < items.size(); i++) {
          Item item = items.get(i);
          BigDecimal settled = amount != null ? amount : item.amount;
          String targetBillId = nextUniqueBillId(db, item.id);
          JSONObject bill = buildBill(drafts.get(i), kind, settled, at, cleanAccount);
          bill.put("billId", targetBillId);
          Ledger.validateBill(bill);
          insertBill(db, bill);
          mergeChanges(changes, AccountPosting.applyChange(db, null, bill));
          markDone(db, item.id, item.settleAmount.add(settled), cleanAccount, at, targetBillId);
        }
      }
      if (ownTx) {
        db.setTransactionSuccessful();
        committed = true;
      }
    } finally {
      if (ownTx) db.endTransaction();
    }
    if (ownTx && committed && context != null && !changes.isEmpty()) {
      AccountBalanceAlert.changedAfterCommit(context, db, changes);
    }
    return changes;
  }

  /**
   * 部分收款 / 付款：实收金额小于待收付金额时保留剩余待收付余额，不丢失未收部分。
   */
  public static Map<String, BigDecimal> settlePartial(
      Context context,
      SQLiteDatabase db,
      String id,
      BigDecimal partialAmount,
      String accountId,
      long occurredAt)
      throws JSONException {
    if (id == null || id.trim().isEmpty()) throw new JSONException("应收应付记录不存在");
    if (partialAmount == null || partialAmount.signum() <= 0 || partialAmount.scale() > 2) {
      throw new JSONException("部分收付金额须大于零且最多两位小数");
    }
    ensure(db);
    String cleanId = id.trim();
    String cleanAccount = accountId == null ? "" : accountId.trim();
    long now = System.currentTimeMillis();
    long at = occurredAt > 0 ? occurredAt : now;
    if (at > now) throw new JSONException("收付款时间不能晚于当前时间");

    Map<String, BigDecimal> changes = new LinkedHashMap<>();
    boolean ownTx = !db.inTransaction();
    boolean committed = false;
    if (ownTx) db.beginTransaction();
    try {
      BillRecycleBin.ensure(db);
      AccountProfiles.ensure(db);
      Item item = find(db, cleanId);
      if (item == null) throw new JSONException("应收应付记录不存在");
      if (!item.pending()) throw new JSONException("所选记录已收付，请刷新后重试");
      if (partialAmount.compareTo(item.amount) >= 0) {
        changes =
            settle(
                context,
                db,
                Collections.singletonList(cleanId),
                partialAmount,
                cleanAccount,
                at,
                false);
      } else {
        if (!cleanAccount.isEmpty() && !accountExists(db, cleanAccount)) {
          throw new JSONException("收款账户不存在或已被删除");
        }
        JSONObject draft;
        try (Cursor c = db.rawQuery("SELECT raw FROM " + TABLE + " WHERE id=?", new String[] {cleanId})) {
          draft = c.moveToFirst() ? new JSONObject(c.getString(0)) : new JSONObject();
        }
        String billId = nextUniqueBillId(db, UUID.randomUUID().toString());
        JSONObject bill = buildBill(draft, item.kind, partialAmount, at, cleanAccount);
        bill.put("billId", billId);
        Ledger.validateBill(bill);
        insertBill(db, bill);
        mergeChanges(changes, AccountPosting.applyChange(db, null, bill));

        BigDecimal remaining = item.amount.subtract(partialAmount);
        draft.put("amount", remaining.toPlainString());
        BigDecimal cumSettled = item.settleAmount.add(partialAmount);
        ContentValues v = new ContentValues();
        v.put("amount", remaining.toPlainString());
        v.put("raw", draft.toString());
        v.put("settle_at", at);
        v.put("settle_amount", cumSettled.toPlainString());
        v.put("settle_account_id", cleanAccount);
        v.put("settle_bill_id", billId);
        if (db.update(TABLE, v, "id=? AND status=?", new String[] {cleanId, STATUS_PENDING}) != 1) {
          throw new IllegalStateException("应收应付状态已变化，请重试");
        }
      }
      if (ownTx) {
        db.setTransactionSuccessful();
        committed = true;
      }
    } finally {
      if (ownTx) db.endTransaction();
    }
    if (ownTx && committed && context != null && !changes.isEmpty()) {
      AccountBalanceAlert.changedAfterCommit(context, db, changes);
    }
    return changes;
  }

  private static String joinRemarks(List<Item> items, String label) {
    StringBuilder sb = new StringBuilder("合并 ").append(items.size()).append(" 笔").append(label);
    for (Item item : items) {
      if (!item.remarks.isEmpty()) {
        sb.append(" · ").append(item.remarks);
        break;
      }
    }
    return sb.toString();
  }

  private static JSONObject buildBill(
      JSONObject draft, String kind, BigDecimal amount, long at, String accountId)
      throws JSONException {
    JSONObject bill = new JSONObject(draft.toString());
    bill.put("transactionType", kind);
    bill.put("amount", amount.toPlainString());
    bill.put("transactionTime", at);
    bill.put("type", "pre_settled");
    bill.put("isDuplicate", false);
    bill.put("preKind", kind);
    if (accountId == null || accountId.isEmpty()) {
      bill.remove("accountId");
      bill.remove("accountPostingVersion");
    } else {
      bill.put("accountId", accountId);
      bill.put("accountPostingVersion", 1);
    }
    return bill;
  }

  private static void insertBill(SQLiteDatabase db, JSONObject bill) throws JSONException {
    ContentValues values = new ContentValues();
    values.put("id", bill.getString("billId"));
    values.put("transaction_time", bill.getLong("transactionTime"));
    values.put("raw", bill.toString());
    db.insertOrThrow("bills", null, values);
  }

  private static void markDone(
      SQLiteDatabase db, String id, BigDecimal amount, String accountId, long at, String billId) {
    ContentValues v = new ContentValues();
    v.put("status", STATUS_DONE);
    v.put("settle_at", at);
    v.put("settle_amount", amount.toPlainString());
    v.put("settle_account_id", accountId == null ? "" : accountId);
    v.put("settle_bill_id", billId == null ? "" : billId);
    if (db.update(TABLE, v, "id=? AND status=?", new String[] {id, STATUS_PENDING}) != 1) {
      throw new IllegalStateException("应收应付状态已变化，请重试");
    }
  }

  private static void mergeChanges(Map<String, BigDecimal> target, Map<String, BigDecimal> add) {
    for (Map.Entry<String, BigDecimal> entry : add.entrySet()) {
      BigDecimal prior = target.get(entry.getKey());
      target.put(
          entry.getKey(),
          prior == null ? entry.getValue() : prior.add(entry.getValue()));
    }
  }

  public static JSONArray exportJson(SQLiteDatabase db) throws JSONException {
    ensure(db);
    JSONArray arr = new JSONArray();
    try (Cursor c = db.rawQuery("SELECT * FROM " + TABLE + " ORDER BY created_at ASC", null)) {
      while (c.moveToNext()) {
        JSONObject o = new JSONObject();
        o.put("id", c.getString(c.getColumnIndexOrThrow("id")));
        o.put("kind", c.getString(c.getColumnIndexOrThrow("kind")));
        o.put("amount", c.getString(c.getColumnIndexOrThrow("amount")));
        o.put("expected_at", c.getLong(c.getColumnIndexOrThrow("expected_at")));
        o.put("account_id", c.getString(c.getColumnIndexOrThrow("account_id")));
        o.put("book_id", c.getString(c.getColumnIndexOrThrow("book_id")));
        o.put("status", c.getString(c.getColumnIndexOrThrow("status")));
        o.put("raw", c.getString(c.getColumnIndexOrThrow("raw")));
        o.put("created_at", c.getLong(c.getColumnIndexOrThrow("created_at")));
        o.put("settle_at", c.getLong(c.getColumnIndexOrThrow("settle_at")));
        o.put("settle_amount", c.getString(c.getColumnIndexOrThrow("settle_amount")));
        o.put("settle_account_id", c.getString(c.getColumnIndexOrThrow("settle_account_id")));
        o.put("settle_bill_id", c.getString(c.getColumnIndexOrThrow("settle_bill_id")));
        arr.put(o);
      }
    }
    return arr;
  }

  public static int importJson(SQLiteDatabase db, JSONArray rows) throws JSONException {
    ensure(db);
    if (rows == null) return 0;
    int inserted = 0;
    for (int i = 0; i < rows.length(); i++) {
      JSONObject o = rows.getJSONObject(i);
      String id = o.optString("id", "").trim();
      if (id.isEmpty()) throw new JSONException("应收应付记录缺少 id");
      String kind = KIND_EXPENSE.equals(o.optString("kind")) ? KIND_EXPENSE : KIND_INCOME;
      String status = STATUS_DONE.equals(o.optString("status")) ? STATUS_DONE : STATUS_PENDING;
      BigDecimal amount;
      try {
        amount = MoneyValues.parse(o.optString("amount", "0"), false);
      } catch (IllegalArgumentException e) {
        throw new JSONException("应收应付金额无效");
      }
      if (amount.signum() <= 0) throw new JSONException("应收应付金额无效");
      long expectedAt = o.optLong("expected_at", 0L);
      if (expectedAt <= 0) throw new JSONException("应收应付缺少预计时间");
      ContentValues v = new ContentValues();
      v.put("id", id);
      v.put("kind", kind);
      v.put("amount", amount.toPlainString());
      v.put("expected_at", expectedAt);
      v.put("account_id", o.optString("account_id", ""));
      v.put("book_id", o.optString("book_id", ""));
      v.put("status", status);
      v.put("raw", o.optString("raw", "{}"));
      v.put("created_at", o.optLong("created_at", 0L));
      v.put("settle_at", o.optLong("settle_at", 0L));
      v.put("settle_amount", o.optString("settle_amount", ""));
      v.put("settle_account_id", o.optString("settle_account_id", ""));
      v.put("settle_bill_id", o.optString("settle_bill_id", ""));
      if (db.insertWithOnConflict(TABLE, null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1) {
        inserted++;
      }
    }
    return inserted;
  }

  private static BigDecimal parseMoneyOrZero(String text) {
    try {
      return MoneyValues.parse(text, false);
    } catch (RuntimeException ignored) {
      return BigDecimal.ZERO;
    }
  }
}
