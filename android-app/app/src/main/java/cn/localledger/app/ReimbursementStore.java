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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Persistence and transactional settlement for reimbursable bills and batches. */
public final class ReimbursementStore {
  public static final String STATUS_NONE = "";
  public static final String STATUS_PENDING = "pending";
  public static final String STATUS_DONE = "done";

  private static final String TABLE_BATCHES = "reimbursement_batches";

  private ReimbursementStore() {}

  public static final class ReimburseBill {
    public final String billId;
    public final BigDecimal amount;
    public final String merchant;
    public final String category;
    public final String categoryName;
    public final String remarks;
    public final long transactionTime;
    public final String transactionType;
    public final String accountId;
    public final String reimburseStatus;
    public final long reimbursedAt;
    public final BigDecimal reimburseAmount;
    public final String reimburseAccountId;
    public final String reimburseNote;
    public final String reimburseRecordId;

    ReimburseBill(
        String billId,
        BigDecimal amount,
        String merchant,
        String category,
        String categoryName,
        String remarks,
        long transactionTime,
        String transactionType,
        String accountId,
        String reimburseStatus,
        long reimbursedAt,
        BigDecimal reimburseAmount,
        String reimburseAccountId,
        String reimburseNote,
        String reimburseRecordId) {
      this.billId = billId;
      this.amount = amount;
      this.merchant = merchant;
      this.category = category;
      this.categoryName = categoryName;
      this.remarks = remarks;
      this.transactionTime = transactionTime;
      this.transactionType = transactionType;
      this.accountId = accountId;
      this.reimburseStatus = reimburseStatus;
      this.reimbursedAt = reimbursedAt;
      this.reimburseAmount = reimburseAmount;
      this.reimburseAccountId = reimburseAccountId;
      this.reimburseNote = reimburseNote;
      this.reimburseRecordId = reimburseRecordId;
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
            + TABLE_BATCHES
            + "(id TEXT PRIMARY KEY, bill_ids_json TEXT NOT NULL, total_amount TEXT NOT NULL, "
            + "reimbursed_amount TEXT NOT NULL, account_id TEXT NOT NULL, occurred_at INTEGER NOT NULL, "
            + "note TEXT NOT NULL, created_at INTEGER NOT NULL)");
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

  private static String normalizeCurrency(String raw) {
    String clean = raw == null ? "" : raw.trim().toUpperCase(Locale.US);
    return clean.isEmpty() ? "CNY" : clean;
  }

  private static String billCurrency(JSONObject bill) {
    String raw = bill.isNull("currency") ? "" : bill.optString("currency", "");
    return normalizeCurrency(raw);
  }

  private static boolean hasActiveRefund(SQLiteDatabase db, String billId) throws JSONException {
    try (Cursor c =
        db.rawQuery(
            "SELECT raw FROM bills WHERE raw LIKE ?", new String[] {"%refundOf%"})) {
      while (c.moveToNext()) {
        JSONObject other = new JSONObject(c.getString(0));
        if (billId.equals(other.optString("refundOf", ""))) {
          return true;
        }
      }
    }
    return false;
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

  public static void markPending(SQLiteDatabase db, String billId, boolean pending)
      throws JSONException {
    if (billId == null || billId.trim().isEmpty()) {
      throw new IllegalArgumentException("账单标识无效");
    }
    String rawText;
    try (Cursor c = db.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {billId})) {
      if (!c.moveToFirst()) {
        throw new IllegalArgumentException("账单不存在");
      }
      rawText = c.getString(0);
    }
    JSONObject bill = new JSONObject(rawText);
    if (pending) {
      String txType = bill.optString("transactionType");
      if ("transfer".equals(txType)) {
        throw new IllegalArgumentException("转账记录不支持报销");
      }
      if (!"expenses".equals(txType)) {
        throw new IllegalArgumentException("仅支出账单支持报销");
      }
      if (BillAccounting.refund(bill)) {
        throw new IllegalArgumentException("退款记录不支持报销");
      }
      if (hasActiveRefund(db, billId)) {
        throw new IllegalArgumentException("已有退款记录的账单不能标记为待报销");
      }
      bill.put("reimburseStatus", STATUS_PENDING);
      bill.remove("reimbursedAt");
      bill.remove("reimburseAmount");
      bill.remove("reimburseAccountId");
      bill.remove("reimburseNote");
      bill.remove("reimburseRecordId");
    } else {
      bill.put("reimburseStatus", STATUS_NONE);
      bill.remove("reimbursedAt");
      bill.remove("reimburseAmount");
      bill.remove("reimburseAccountId");
      bill.remove("reimburseNote");
      bill.remove("reimburseRecordId");
    }
    ContentValues v = new ContentValues();
    v.put("raw", bill.toString());
    if (db.update("bills", v, "id=?", new String[] {billId}) != 1) {
      throw new IllegalStateException("更新账单报销状态失败");
    }
  }

  public static List<ReimburseBill> listBills(SQLiteDatabase db, boolean onlyPending) {
    List<ReimburseBill> out = new ArrayList<>();
    Map<String, CategoryStore.Category> categoryMap = CategoryStore.byId(db);
    String targetStatus = onlyPending ? STATUS_PENDING : STATUS_DONE;
    try (Cursor c =
        db.rawQuery(
            "SELECT id, transaction_time, raw FROM bills WHERE raw LIKE ? ORDER BY transaction_time DESC",
            new String[] {"%reimburseStatus%"})) {
      while (c.moveToNext()) {
        String id = c.getString(0);
        long txTime = c.getLong(1);
        String rawText = c.getString(2);
        try {
          JSONObject raw = new JSONObject(rawText);
          String status = raw.optString("reimburseStatus", STATUS_NONE);
          if (!targetStatus.equals(status)) continue;
          BigDecimal amount = parseMoneyOrZero(raw.optString("amount", "0"));
          String merchant = raw.optString("merchant_name", "");
          if (merchant.isEmpty()) merchant = raw.optString("merchantName", "");
          if (merchant.isEmpty()) merchant = raw.optString("merchant", "");
          String category = raw.optString("category", "other");
          String categoryName = CategoryStore.displayName(categoryMap, category);
          String remarks = raw.optString("remarks", "");
          long time = raw.optLong("transactionTime", txTime);
          String type = raw.optString("transactionType", "expenses");
          String accountId = raw.optString("accountId", "");
          long reimbursedAt = raw.optLong("reimbursedAt", 0L);
          String rAmtText = raw.optString("reimburseAmount", "");
          BigDecimal rAmount = rAmtText.isEmpty() ? null : parseMoneyOrZero(rAmtText);
          String rAccountId = raw.optString("reimburseAccountId", "");
          String rNote = raw.optString("reimburseNote", "");
          String rRecordId = raw.optString("reimburseRecordId", "");
          out.add(
              new ReimburseBill(
                  id,
                  amount,
                  merchant,
                  category,
                  categoryName,
                  remarks,
                  time,
                  type,
                  accountId,
                  status,
                  reimbursedAt,
                  rAmount,
                  rAccountId,
                  rNote,
                  rRecordId));
        } catch (JSONException ignored) {
          // Skip malformed bill JSON rows without breaking the list.
        }
      }
    }
    return out;
  }

  public static Summary summary(SQLiteDatabase db) {
    ensure(db);
    BigDecimal pendingTotal = BigDecimal.ZERO;
    int pendingCount = 0;
    for (ReimburseBill b : listBills(db, true)) {
      pendingTotal = pendingTotal.add(b.amount);
      pendingCount++;
    }
    BigDecimal doneTotal = BigDecimal.ZERO;
    int doneCount = 0;
    if (tableExists(db, TABLE_BATCHES)) {
      try (Cursor c =
          db.rawQuery("SELECT reimbursed_amount FROM " + TABLE_BATCHES, null)) {
        while (c.moveToNext()) {
          doneTotal = doneTotal.add(parseMoneyOrZero(c.getString(0)));
          doneCount++;
        }
      }
    }
    if (doneCount == 0) {
      for (ReimburseBill b : listBills(db, false)) {
        BigDecimal effective =
            b.reimburseAmount != null && b.reimburseAmount.signum() > 0
                ? b.reimburseAmount
                : b.amount;
        doneTotal = doneTotal.add(effective);
        doneCount++;
      }
    }
    return new Summary(pendingTotal, pendingCount, doneTotal, doneCount);
  }

  public static String confirmReimburse(
      Context context,
      SQLiteDatabase db,
      List<String> billIds,
      BigDecimal receivedAmount,
      String accountId,
      long occurredAt,
      String note)
      throws JSONException {
    if (billIds == null || billIds.isEmpty()) {
      throw new IllegalArgumentException("请至少选择一笔待报销账单");
    }
    if (receivedAmount == null
        || receivedAmount.signum() <= 0
        || receivedAmount.scale() > 2) {
      throw new IllegalArgumentException("实收报销金额须大于零且最多两位小数");
    }
    long now = System.currentTimeMillis();
    if (occurredAt > now) {
      throw new IllegalArgumentException("报销时间不能晚于当前时间");
    }
    ensure(db);

    String cleanAccountId = accountId == null ? "" : accountId.trim();
    String cleanNote = note == null ? "" : note.trim();
    long effectiveTime = occurredAt > 0 ? occurredAt : now;
    String batchId = UUID.randomUUID().toString();

    boolean ownTx = !db.inTransaction();
    if (ownTx) db.beginTransaction();
    Map<String, BigDecimal> accountChanges = new LinkedHashMap<>();
    try {
      BigDecimal totalBillAmount = BigDecimal.ZERO;
      Map<String, JSONObject> loaded = new LinkedHashMap<>();
      List<BigDecimal> billAmounts = new ArrayList<>();
      String batchCurrency = null;
      for (String rawBillId : billIds) {
        String billId = rawBillId == null ? "" : rawBillId.trim();
        if (billId.isEmpty() || loaded.containsKey(billId)) {
          continue;
        }
        String rawText;
        try (Cursor c = db.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {billId})) {
          if (!c.moveToFirst()) {
            throw new IllegalArgumentException("账单不存在：" + billId);
          }
          rawText = c.getString(0);
        }
        JSONObject bill = new JSONObject(rawText);
        if (!STATUS_PENDING.equals(bill.optString("reimburseStatus", ""))) {
          throw new IllegalStateException("所选账单状态已变更，请刷新后重试");
        }
        if (!"expenses".equals(bill.optString("transactionType")) || BillAccounting.refund(bill)) {
          throw new IllegalArgumentException("仅原始支出账单可参与报销");
        }
        if (hasActiveRefund(db, billId)) {
          throw new IllegalStateException("所选账单已有退款记录，不能报销：" + billId);
        }
        String curr = billCurrency(bill);
        if (batchCurrency == null) {
          batchCurrency = curr;
        } else if (!batchCurrency.equals(curr)) {
          throw new IllegalArgumentException("同一批次报销账单币种须一致");
        }
        BigDecimal billAmt = MoneyValues.parse(bill.getString("amount"), false);
        totalBillAmount = totalBillAmount.add(billAmt);
        loaded.put(billId, bill);
        billAmounts.add(billAmt);
      }
      if (loaded.isEmpty()) {
        throw new IllegalArgumentException("未找到有效的待报销账单");
      }

      if (!cleanAccountId.isEmpty()) {
        AccountBalances.prepare(db);
        String oldBalance;
        String accountType;
        String accountCurrencyRaw;
        try (Cursor ac =
            db.rawQuery(
                "SELECT a.balance, p.account_type, p.currency FROM asset_accounts a "
                    + "LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",
                new String[] {cleanAccountId})) {
          if (!ac.moveToFirst()) {
            throw new IllegalArgumentException("收款账户不存在");
          }
          oldBalance = ac.getString(0);
          accountType = ac.isNull(1) ? "" : ac.getString(1).trim();
          accountCurrencyRaw = ac.isNull(2) ? "" : ac.getString(2).trim();
        }
        if ("credit".equals(accountType)) {
          throw new IllegalArgumentException("报销收款账户不能选择信用账户");
        }
        String accountCurrency = normalizeCurrency(accountCurrencyRaw);
        if (!batchCurrency.equals(accountCurrency)) {
          throw new IllegalArgumentException("报销收款账户币种与账单币种不一致");
        }
        BigDecimal previous = MoneyValues.parse(oldBalance, true);
        BigDecimal next = previous.add(receivedAmount);
        ContentValues av = new ContentValues();
        av.put("balance", next.toPlainString());
        if (db.update(
                "asset_accounts",
                av,
                "id=? AND balance=?",
                new String[] {cleanAccountId, oldBalance})
            != 1) {
          throw new IllegalStateException("账户余额已变化，请重试");
        }
        accountChanges.put(cleanAccountId, receivedAmount);
      }

      BigDecimal distributable = receivedAmount.min(totalBillAmount);
      List<BigDecimal> perBillReimbursed = distributeAmount(distributable, billAmounts);
      String receivedPlain = receivedAmount.toPlainString();
      JSONArray billIdArray = new JSONArray();
      int idx = 0;
      for (Map.Entry<String, JSONObject> entry : loaded.entrySet()) {
        String id = entry.getKey();
        JSONObject bill = entry.getValue();
        BigDecimal billShare = perBillReimbursed.get(idx++);
        bill.put("reimburseStatus", STATUS_DONE);
        bill.put("reimbursedAt", effectiveTime);
        bill.put("reimburseAmount", billShare.toPlainString());
        bill.put("reimburseAccountId", cleanAccountId);
        bill.put("reimburseNote", cleanNote);
        bill.put("reimburseRecordId", batchId);

        ContentValues bv = new ContentValues();
        bv.put("raw", bill.toString());
        if (db.update("bills", bv, "id=?", new String[] {id}) != 1) {
          throw new IllegalStateException("更新账单失败：" + id);
        }
        billIdArray.put(id);
      }

      ContentValues batch = new ContentValues();
      batch.put("id", batchId);
      batch.put("bill_ids_json", billIdArray.toString());
      batch.put("total_amount", totalBillAmount.toPlainString());
      batch.put("reimbursed_amount", receivedPlain);
      batch.put("account_id", cleanAccountId);
      batch.put("occurred_at", effectiveTime);
      batch.put("note", cleanNote);
      batch.put("created_at", now);
      db.insertOrThrow(TABLE_BATCHES, null, batch);

      if (ownTx) db.setTransactionSuccessful();
    } finally {
      if (ownTx) db.endTransaction();
    }

    if (ownTx && context != null && !accountChanges.isEmpty()) {
      AccountBalanceAlert.changedAfterCommit(context, db, accountChanges);
    }
    return batchId;
  }

  public static JSONArray exportJson(SQLiteDatabase db) throws JSONException {
    ensure(db);
    JSONArray arr = new JSONArray();
    try (Cursor c =
        db.rawQuery(
            "SELECT id, bill_ids_json, total_amount, reimbursed_amount, account_id, occurred_at, note, created_at "
                + "FROM "
                + TABLE_BATCHES
                + " ORDER BY created_at ASC",
            null)) {
      while (c.moveToNext()) {
        JSONObject o = new JSONObject();
        o.put("id", c.getString(0));
        o.put("bill_ids_json", c.getString(1));
        o.put("total_amount", c.getString(2));
        o.put("reimbursed_amount", c.getString(3));
        o.put("account_id", c.getString(4));
        o.put("occurred_at", c.getLong(5));
        o.put("note", c.getString(6));
        o.put("created_at", c.getLong(7));
        arr.put(o);
      }
    }
    return arr;
  }

  public static int importJson(SQLiteDatabase db, JSONArray batches) throws JSONException {
    ensure(db);
    if (batches == null || batches.length() == 0) return 0;
    int inserted = 0;
    for (int i = 0; i < batches.length(); i++) {
      JSONObject o = batches.getJSONObject(i);
      String id = o.optString("id", "").trim();
      if (id.isEmpty()) throw new JSONException("报销批次缺少 id");
      ContentValues v = new ContentValues();
      v.put("id", id);
      v.put("bill_ids_json", o.optString("bill_ids_json", "[]"));
      v.put("total_amount", MoneyValues.parse(o.optString("total_amount", "0"), false).toPlainString());
      v.put(
          "reimbursed_amount",
          MoneyValues.parse(o.optString("reimbursed_amount", "0"), false).toPlainString());
      v.put("account_id", o.optString("account_id", ""));
      v.put("occurred_at", o.optLong("occurred_at", 0L));
      v.put("note", o.optString("note", ""));
      v.put("created_at", o.optLong("created_at", 0L));
      if (db.insertWithOnConflict(TABLE_BATCHES, null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1) {
        inserted++;
      }
    }
    return inserted;
  }

  private static BigDecimal parseMoneyOrZero(String text) {
    try {
      return MoneyValues.parse(text, false);
    } catch (Exception ignored) {
      return BigDecimal.ZERO;
    }
  }
}
