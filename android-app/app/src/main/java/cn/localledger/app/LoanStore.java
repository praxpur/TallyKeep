package cn.localledger.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Local storage and transactional accounting for personal loans (borrow_in / lend_out)
 * and their repayments.
 */
public final class LoanStore {
  public static final String TYPE_LEND_OUT = "lend_out";
  public static final String TYPE_BORROW_IN = "borrow_in";
  public static final String STATUS_OPEN = "open";
  public static final String STATUS_SETTLED = "settled";

  private LoanStore() {}

  public static final class LoanRecord {
    public final String id;
    public final String loanType;
    public final String counterparty;
    public final BigDecimal principalAmount;
    public final BigDecimal remainingAmount;
    public final BigDecimal interestAmount;
    public final String accountId;
    public final long occurredAt;
    public final long dueAt;
    public final String status;
    public final String note;
    public final String billId;
    public final long createdAt;

    public LoanRecord(
        String id,
        String loanType,
        String counterparty,
        BigDecimal principalAmount,
        BigDecimal remainingAmount,
        BigDecimal interestAmount,
        String accountId,
        long occurredAt,
        long dueAt,
        String status,
        String note,
        String billId,
        long createdAt) {
      this.id = id;
      this.loanType = loanType;
      this.counterparty = counterparty;
      this.principalAmount = principalAmount;
      this.remainingAmount = remainingAmount;
      this.interestAmount = interestAmount;
      this.accountId = accountId;
      this.occurredAt = occurredAt;
      this.dueAt = dueAt;
      this.status = status;
      this.note = note;
      this.billId = billId;
      this.createdAt = createdAt;
    }

    public boolean isLendOut() {
      return TYPE_LEND_OUT.equals(loanType);
    }

    public boolean isSettled() {
      return STATUS_SETTLED.equals(status);
    }
  }

  public static final class LoanRepayment {
    public final String id;
    public final String loanId;
    public final BigDecimal amount;
    public final BigDecimal interestAmount;
    public final String accountId;
    public final long occurredAt;
    public final String note;
    public final String billId;
    public final long createdAt;

    public LoanRepayment(
        String id,
        String loanId,
        BigDecimal amount,
        BigDecimal interestAmount,
        String accountId,
        long occurredAt,
        String note,
        String billId,
        long createdAt) {
      this.id = id;
      this.loanId = loanId;
      this.amount = amount;
      this.interestAmount = interestAmount;
      this.accountId = accountId;
      this.occurredAt = occurredAt;
      this.note = note;
      this.billId = billId;
      this.createdAt = createdAt;
    }
  }

  public static final class LoanSummary {
    public final BigDecimal receivable;
    public final BigDecimal payable;
    public final BigDecimal netBalance;
    public final int openCount;
    public final int settledCount;

    public LoanSummary(
        BigDecimal receivable,
        BigDecimal payable,
        BigDecimal netBalance,
        int openCount,
        int settledCount) {
      this.receivable = receivable;
      this.payable = payable;
      this.netBalance = netBalance;
      this.openCount = openCount;
      this.settledCount = settledCount;
    }
  }

  public static void ensure(SQLiteDatabase db) {
    if (db == null || db.isReadOnly()) return;
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS loan_records("
            + "id TEXT PRIMARY KEY,"
            + "loan_type TEXT NOT NULL,"
            + "counterparty TEXT NOT NULL,"
            + "principal_amount TEXT NOT NULL,"
            + "remaining_amount TEXT NOT NULL,"
            + "interest_amount TEXT NOT NULL DEFAULT '0.00',"
            + "account_id TEXT NOT NULL DEFAULT '',"
            + "occurred_at INTEGER NOT NULL,"
            + "due_at INTEGER NOT NULL DEFAULT 0,"
            + "status TEXT NOT NULL,"
            + "note TEXT NOT NULL DEFAULT '',"
            + "bill_id TEXT NOT NULL DEFAULT '',"
            + "created_at INTEGER NOT NULL)");
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS loan_repayments("
            + "id TEXT PRIMARY KEY,"
            + "loan_id TEXT NOT NULL,"
            + "amount TEXT NOT NULL,"
            + "interest_amount TEXT NOT NULL DEFAULT '0.00',"
            + "account_id TEXT NOT NULL DEFAULT '',"
            + "occurred_at INTEGER NOT NULL,"
            + "note TEXT NOT NULL DEFAULT '',"
            + "bill_id TEXT NOT NULL DEFAULT '',"
            + "created_at INTEGER NOT NULL)");
    db.execSQL(
        "CREATE INDEX IF NOT EXISTS idx_loan_repayments_loan_id ON loan_repayments(loan_id)");
  }

  public static LoanRecord createLoan(
      SQLiteDatabase db,
      String loanType,
      String counterparty,
      BigDecimal principalAmount,
      BigDecimal interestAmount,
      String accountId,
      long occurredAt,
      long dueAt,
      String note,
      boolean adjustAccount) {
    return createLoan(
        null,
        db,
        loanType,
        counterparty,
        principalAmount,
        interestAmount,
        accountId,
        occurredAt,
        dueAt,
        note,
        adjustAccount);
  }

  public static LoanRecord createLoan(
      Context context,
      SQLiteDatabase db,
      String loanType,
      String counterparty,
      BigDecimal principalAmount,
      BigDecimal interestAmount,
      String accountId,
      long occurredAt,
      long dueAt,
      String note,
      boolean adjustAccount) {
    if (!TYPE_LEND_OUT.equals(loanType) && !TYPE_BORROW_IN.equals(loanType)) {
      throw new IllegalArgumentException("借贷类型无效");
    }
    String cleanParty = counterparty == null ? "" : counterparty.trim();
    if (cleanParty.isEmpty()) {
      throw new IllegalArgumentException("请填写往来对象");
    }
    BigDecimal principal = normalizePositive(principalAmount, "本金必须大于 0");
    BigDecimal interest = normalizeNonNegative(interestAmount, "利息不能为负数");
    String cleanAccount = accountId == null ? "" : accountId.trim();
    String cleanNote = note == null ? "" : note.trim();
    long now = System.currentTimeMillis();
    long safeOccurred = occurredAt > 0 ? occurredAt : now;
    long safeDue = Math.max(0L, dueAt);
    String id = UUID.randomUUID().toString();

    Map<String, BigDecimal> changes = new LinkedHashMap<>();
    LoanRecord result;
    boolean manageTx = !db.inTransaction();
    boolean committed = false;
    if (manageTx) db.beginTransaction();
    try {
      ensure(db);
      if (adjustAccount && !cleanAccount.isEmpty()) {
        BigDecimal delta = TYPE_LEND_OUT.equals(loanType) ? principal.negate() : principal;
        adjustAccountBalance(db, cleanAccount, delta);
        mergeChange(changes, cleanAccount, delta);
      }

      ContentValues values = new ContentValues();
      values.put("id", id);
      values.put("loan_type", loanType);
      values.put("counterparty", cleanParty);
      values.put("principal_amount", format(principal));
      values.put("remaining_amount", format(principal));
      values.put("interest_amount", format(interest));
      values.put("account_id", cleanAccount);
      values.put("occurred_at", safeOccurred);
      values.put("due_at", safeDue);
      values.put("status", STATUS_OPEN);
      values.put("note", cleanNote);
      values.put("bill_id", "");
      values.put("created_at", now);
      db.insertOrThrow("loan_records", null, values);

      result =
          new LoanRecord(
              id,
              loanType,
              cleanParty,
              principal,
              principal,
              interest,
              cleanAccount,
              safeOccurred,
              safeDue,
              STATUS_OPEN,
              cleanNote,
              "",
              now);
      if (manageTx) {
        db.setTransactionSuccessful();
        committed = true;
      }
    } finally {
      if (manageTx) db.endTransaction();
    }
    notifyBalanceAlerts(context, db, manageTx, committed, changes);
    return result;
  }

  public static LoanRepayment recordRepayment(
      SQLiteDatabase db,
      String loanId,
      BigDecimal amount,
      BigDecimal interestAmount,
      String accountId,
      long occurredAt,
      String note,
      boolean adjustAccount) {
    return recordRepayment(
        null,
        db,
        loanId,
        amount,
        interestAmount,
        accountId,
        occurredAt,
        note,
        adjustAccount);
  }

  public static LoanRepayment recordRepayment(
      Context context,
      SQLiteDatabase db,
      String loanId,
      BigDecimal amount,
      BigDecimal interestAmount,
      String accountId,
      long occurredAt,
      String note,
      boolean adjustAccount) {
    if (loanId == null || loanId.trim().isEmpty()) {
      throw new IllegalArgumentException("借贷记录标识无效");
    }
    BigDecimal principal = normalizeNonNegative(amount, "还款本金不能为负数");
    BigDecimal interest = normalizeNonNegative(interestAmount, "利息不能为负数");
    if (principal.signum() <= 0 && interest.signum() <= 0) {
      throw new IllegalArgumentException("本金或利息至少填写一项大于 0 的金额");
    }
    String cleanAccount = accountId == null ? "" : accountId.trim();
    String cleanNote = note == null ? "" : note.trim();
    long now = System.currentTimeMillis();
    long safeOccurred = occurredAt > 0 ? occurredAt : now;
    String repaymentId = UUID.randomUUID().toString();

    Map<String, BigDecimal> changes = new LinkedHashMap<>();
    LoanRepayment result;
    boolean manageTx = !db.inTransaction();
    boolean committed = false;
    if (manageTx) db.beginTransaction();
    try {
      ensure(db);
      LoanRecord loan = getLoan(db, loanId);
      if (loan == null) {
        throw new IllegalArgumentException("借贷记录不存在");
      }
      if (loan.isSettled() && principal.signum() > 0) {
        throw new IllegalArgumentException("该借贷已结清");
      }
      if (principal.compareTo(loan.remainingAmount) > 0) {
        throw new IllegalArgumentException("本金不能超过待还/待收余额");
      }

      BigDecimal nextRemaining = loan.remainingAmount.subtract(principal);
      String nextStatus = nextRemaining.signum() == 0 ? STATUS_SETTLED : STATUS_OPEN;

      if (adjustAccount && !cleanAccount.isEmpty()) {
        BigDecimal cashFlow = principal.add(interest);
        BigDecimal delta = loan.isLendOut() ? cashFlow : cashFlow.negate();
        adjustAccountBalance(db, cleanAccount, delta);
        mergeChange(changes, cleanAccount, delta);
      }

      ContentValues repValues = new ContentValues();
      repValues.put("id", repaymentId);
      repValues.put("loan_id", loanId);
      repValues.put("amount", format(principal));
      repValues.put("interest_amount", format(interest));
      repValues.put("account_id", cleanAccount);
      repValues.put("occurred_at", safeOccurred);
      repValues.put("note", cleanNote);
      repValues.put("bill_id", "");
      repValues.put("created_at", now);
      db.insertOrThrow("loan_repayments", null, repValues);

      ContentValues loanUpdate = new ContentValues();
      loanUpdate.put("remaining_amount", format(nextRemaining));
      loanUpdate.put("status", nextStatus);
      db.update("loan_records", loanUpdate, "id=?", new String[] {loanId});

      result =
          new LoanRepayment(
              repaymentId,
              loanId,
              principal,
              interest,
              cleanAccount,
              safeOccurred,
              cleanNote,
              "",
              now);
      if (manageTx) {
        db.setTransactionSuccessful();
        committed = true;
      }
    } finally {
      if (manageTx) db.endTransaction();
    }
    notifyBalanceAlerts(context, db, manageTx, committed, changes);
    return result;
  }

  public static boolean deleteLoan(SQLiteDatabase db, String loanId) {
    return deleteLoan(null, db, loanId, false);
  }

  public static boolean deleteLoan(
      SQLiteDatabase db, String loanId, boolean reverseAccountBalances) {
    return deleteLoan(null, db, loanId, reverseAccountBalances);
  }

  public static boolean deleteLoan(
      Context context, SQLiteDatabase db, String loanId, boolean reverseAccountBalances) {
    if (loanId == null || loanId.trim().isEmpty()) return false;
    Map<String, BigDecimal> changes = new LinkedHashMap<>();
    int rows;
    boolean manageTx = !db.inTransaction();
    boolean committed = false;
    if (manageTx) db.beginTransaction();
    try {
      ensure(db);
      LoanRecord loan = getLoan(db, loanId);
      if (loan == null) return false;

      if (reverseAccountBalances) {
        List<LoanRepayment> repayments = listRepayments(db, loanId);
        for (LoanRepayment r : repayments) {
          if (!r.accountId.isEmpty() && accountExists(db, r.accountId)) {
            BigDecimal cashFlow = r.amount.add(r.interestAmount);
            BigDecimal reversal = loan.isLendOut() ? cashFlow.negate() : cashFlow;
            adjustAccountBalance(db, r.accountId, reversal);
            mergeChange(changes, r.accountId, reversal);
          }
        }
        if (!loan.accountId.isEmpty() && accountExists(db, loan.accountId)) {
          BigDecimal reversal =
              loan.isLendOut() ? loan.principalAmount : loan.principalAmount.negate();
          adjustAccountBalance(db, loan.accountId, reversal);
          mergeChange(changes, loan.accountId, reversal);
        }
      }

      db.delete("loan_repayments", "loan_id=?", new String[] {loanId});
      rows = db.delete("loan_records", "id=?", new String[] {loanId});
      if (manageTx && rows > 0) {
        db.setTransactionSuccessful();
        committed = true;
      }
    } finally {
      if (manageTx) db.endTransaction();
    }
    if (rows > 0) {
      notifyBalanceAlerts(context, db, manageTx, committed, changes);
    }
    return rows > 0;
  }

  public static LoanRecord getLoan(SQLiteDatabase db, String loanId) {
    if (loanId == null || loanId.trim().isEmpty()) return null;
    ensure(db);
    try (Cursor c =
        db.rawQuery(
            "SELECT id,loan_type,counterparty,principal_amount,remaining_amount,interest_amount,"
                + "account_id,occurred_at,due_at,status,note,bill_id,created_at "
                + "FROM loan_records WHERE id=?",
            new String[] {loanId})) {
      if (!c.moveToFirst()) return null;
      return readLoan(c);
    }
  }

  public static List<LoanRecord> listLoans(
      SQLiteDatabase db, String typeFilter, String statusFilter) {
    ensure(db);
    StringBuilder where = new StringBuilder();
    List<String> args = new ArrayList<>();
    if (typeFilter != null && !typeFilter.trim().isEmpty() && !"all".equals(typeFilter)) {
      where.append("loan_type=?");
      args.add(typeFilter.trim());
    }
    if (statusFilter != null && !statusFilter.trim().isEmpty() && !"all".equals(statusFilter)) {
      if (where.length() > 0) where.append(" AND ");
      where.append("status=?");
      args.add(statusFilter.trim());
    }
    String sql =
        "SELECT id,loan_type,counterparty,principal_amount,remaining_amount,interest_amount,"
            + "account_id,occurred_at,due_at,status,note,bill_id,created_at FROM loan_records"
            + (where.length() > 0 ? " WHERE " + where : "")
            + " ORDER BY CASE WHEN status='open' THEN 0 ELSE 1 END, occurred_at DESC, created_at DESC";
    List<LoanRecord> out = new ArrayList<>();
    try (Cursor c = db.rawQuery(sql, args.toArray(new String[0]))) {
      while (c.moveToNext()) {
        out.add(readLoan(c));
      }
    }
    return out;
  }

  public static List<LoanRepayment> listRepayments(SQLiteDatabase db, String loanId) {
    ensure(db);
    List<LoanRepayment> out = new ArrayList<>();
    if (loanId == null || loanId.trim().isEmpty()) return out;
    try (Cursor c =
        db.rawQuery(
            "SELECT id,loan_id,amount,interest_amount,account_id,occurred_at,note,bill_id,created_at "
                + "FROM loan_repayments WHERE loan_id=? ORDER BY occurred_at DESC, created_at DESC",
            new String[] {loanId})) {
      while (c.moveToNext()) {
        out.add(
            new LoanRepayment(
                c.getString(0),
                c.getString(1),
                MoneyValues.parse(c.getString(2), false),
                MoneyValues.parse(c.getString(3), false),
                c.getString(4),
                c.getLong(5),
                c.getString(6),
                c.getString(7),
                c.getLong(8)));
      }
    }
    return out;
  }

  public static LoanSummary summary(SQLiteDatabase db) {
    ensure(db);
    BigDecimal receivable = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
    BigDecimal payable = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
    int openCount = 0;
    int settledCount = 0;
    try (Cursor c =
        db.rawQuery("SELECT loan_type,remaining_amount,status FROM loan_records", null)) {
      while (c.moveToNext()) {
        String type = c.getString(0);
        BigDecimal rem = MoneyValues.parse(c.getString(1), false);
        String status = c.getString(2);
        if (STATUS_OPEN.equals(status)) {
          openCount++;
          if (TYPE_LEND_OUT.equals(type)) receivable = receivable.add(rem);
          else if (TYPE_BORROW_IN.equals(type)) payable = payable.add(rem);
        } else {
          settledCount++;
        }
      }
    }
    return new LoanSummary(receivable, payable, receivable.subtract(payable), openCount, settledCount);
  }

  public static JSONObject exportJson(SQLiteDatabase db) throws JSONException {
    ensure(db);
    JSONArray records = new JSONArray();
    try (Cursor c =
        db.rawQuery(
            "SELECT id,loan_type,counterparty,principal_amount,remaining_amount,interest_amount,"
                + "account_id,occurred_at,due_at,status,note,bill_id,created_at "
                + "FROM loan_records ORDER BY created_at ASC",
            null)) {
      while (c.moveToNext()) {
        JSONObject item = new JSONObject();
        item.put("id", c.getString(0));
        item.put("loan_type", c.getString(1));
        item.put("counterparty", c.getString(2));
        item.put("principal_amount", c.getString(3));
        item.put("remaining_amount", c.getString(4));
        item.put("interest_amount", c.getString(5));
        item.put("account_id", c.getString(6));
        item.put("occurred_at", c.getLong(7));
        item.put("due_at", c.getLong(8));
        item.put("status", c.getString(9));
        item.put("note", c.getString(10));
        item.put("bill_id", c.getString(11));
        item.put("created_at", c.getLong(12));
        records.put(item);
      }
    }
    JSONArray repayments = new JSONArray();
    try (Cursor c =
        db.rawQuery(
            "SELECT id,loan_id,amount,interest_amount,account_id,occurred_at,note,bill_id,created_at "
                + "FROM loan_repayments ORDER BY created_at ASC",
            null)) {
      while (c.moveToNext()) {
        JSONObject item = new JSONObject();
        item.put("id", c.getString(0));
        item.put("loan_id", c.getString(1));
        item.put("amount", c.getString(2));
        item.put("interest_amount", c.getString(3));
        item.put("account_id", c.getString(4));
        item.put("occurred_at", c.getLong(5));
        item.put("note", c.getString(6));
        item.put("bill_id", c.getString(7));
        item.put("created_at", c.getLong(8));
        repayments.put(item);
      }
    }
    JSONObject root = new JSONObject();
    root.put("loan_records", records);
    root.put("loan_repayments", repayments);
    return root;
  }

  public static int[] importJson(SQLiteDatabase db, JSONObject data) throws JSONException {
    if (data == null) return new int[] {0, 0};
    JSONArray records = data.optJSONArray("loan_records");
    JSONArray repayments = data.optJSONArray("loan_repayments");
    int insertedRecords = 0;
    int insertedRepayments = 0;

    boolean manageTx = !db.inTransaction();
    if (manageTx) db.beginTransaction();
    try {
      ensure(db);
      if (records != null) {
        for (int i = 0; i < records.length(); i++) {
          JSONObject item = records.getJSONObject(i);
          String id = required(item, "id");
          String loanType = required(item, "loan_type");
          if (!TYPE_LEND_OUT.equals(loanType) && !TYPE_BORROW_IN.equals(loanType)) {
            throw new JSONException("借贷类型无效: " + loanType);
          }
          String status = required(item, "status");
          if (!STATUS_OPEN.equals(status) && !STATUS_SETTLED.equals(status)) {
            throw new JSONException("借贷状态无效: " + status);
          }
          BigDecimal principal = parseMoney(required(item, "principal_amount"), false);
          if (principal.signum() <= 0) {
            throw new JSONException("借贷本金必须大于 0");
          }
          BigDecimal remaining = parseMoney(required(item, "remaining_amount"), false);
          if (remaining.signum() < 0 || remaining.compareTo(principal) > 0) {
            throw new JSONException("待还/待收余额不能大于本金或为负数");
          }
          if (STATUS_OPEN.equals(status) && remaining.signum() <= 0) {
            throw new JSONException("未结清借贷的待还/待收余额必须大于 0");
          }
          if (STATUS_SETTLED.equals(status) && remaining.signum() != 0) {
            throw new JSONException("已结清借贷的待还/待收余额必须为 0");
          }
          BigDecimal interest = parseMoney(item.optString("interest_amount", "0.00"), false);
          long occurredAt = item.getLong("occurred_at");
          long dueAt = item.optLong("due_at", 0L);
          long createdAt = item.optLong("created_at", System.currentTimeMillis());
          if (occurredAt < 0 || dueAt < 0 || createdAt < 0) {
            throw new JSONException("借贷时间不能为负数");
          }

          ContentValues v = new ContentValues();
          v.put("id", id);
          v.put("loan_type", loanType);
          v.put("counterparty", required(item, "counterparty"));
          v.put("principal_amount", format(principal));
          v.put("remaining_amount", format(remaining));
          v.put("interest_amount", format(interest));
          v.put("account_id", item.optString("account_id", ""));
          v.put("occurred_at", occurredAt);
          v.put("due_at", dueAt);
          v.put("status", status);
          v.put("note", item.optString("note", ""));
          v.put("bill_id", item.optString("bill_id", ""));
          v.put("created_at", createdAt);
          if (db.insertWithOnConflict("loan_records", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1) {
            insertedRecords++;
          }
        }
      }
      if (repayments != null) {
        for (int i = 0; i < repayments.length(); i++) {
          JSONObject item = repayments.getJSONObject(i);
          BigDecimal amount = parseMoney(required(item, "amount"), false);
          BigDecimal interest = parseMoney(item.optString("interest_amount", "0.00"), false);
          if (amount.signum() <= 0 && interest.signum() <= 0) {
            throw new JSONException("收还款本金和利息不能同时为 0");
          }
          long occurredAt = item.getLong("occurred_at");
          long createdAt = item.optLong("created_at", System.currentTimeMillis());
          if (occurredAt < 0 || createdAt < 0) {
            throw new JSONException("收还款时间不能为负数");
          }

          ContentValues v = new ContentValues();
          v.put("id", required(item, "id"));
          v.put("loan_id", required(item, "loan_id"));
          v.put("amount", format(amount));
          v.put("interest_amount", format(interest));
          v.put("account_id", item.optString("account_id", ""));
          v.put("occurred_at", occurredAt);
          v.put("note", item.optString("note", ""));
          v.put("bill_id", item.optString("bill_id", ""));
          v.put("created_at", createdAt);
          if (db.insertWithOnConflict("loan_repayments", null, v, SQLiteDatabase.CONFLICT_IGNORE)
              != -1) {
            insertedRepayments++;
          }
        }
      }
      if (manageTx) db.setTransactionSuccessful();
      return new int[] {insertedRecords, insertedRepayments};
    } finally {
      if (manageTx) db.endTransaction();
    }
  }

  private static LoanRecord readLoan(Cursor c) {
    return new LoanRecord(
        c.getString(0),
        c.getString(1),
        c.getString(2),
        MoneyValues.parse(c.getString(3), false),
        MoneyValues.parse(c.getString(4), false),
        MoneyValues.parse(c.getString(5), false),
        c.getString(6),
        c.getLong(7),
        c.getLong(8),
        c.getString(9),
        c.getString(10),
        c.getString(11),
        c.getLong(12));
  }

  private static boolean accountExists(SQLiteDatabase db, String accountId) {
    try (Cursor c =
        db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", new String[] {accountId})) {
      return c.moveToFirst();
    }
  }

  private static void adjustAccountBalance(
      SQLiteDatabase db, String accountId, BigDecimal delta) {
    AccountBalances.prepare(db);
    String oldBalance;
    String accountType;
    String currencyRaw;
    try (Cursor c =
        db.rawQuery(
            "SELECT a.balance, p.account_type, p.currency FROM asset_accounts a "
                + "LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",
            new String[] {accountId})) {
      if (!c.moveToFirst()) {
        throw new IllegalArgumentException("关联账户不存在");
      }
      oldBalance = c.getString(0);
      accountType = c.isNull(1) ? "" : c.getString(1).trim();
      currencyRaw = c.isNull(2) ? "" : c.getString(2).trim();
    }
    if ("credit".equals(accountType)) {
      throw new IllegalArgumentException("借贷关联账户不支持信用账户");
    }
    String accountCurrency =
        currencyRaw.isEmpty() ? "CNY" : currencyRaw.toUpperCase(Locale.US);
    if (!"CNY".equals(accountCurrency)) {
      throw new IllegalArgumentException("借贷关联账户目前仅支持人民币账户");
    }
    if (delta.signum() == 0) return;
    BigDecimal previous = MoneyValues.parse(oldBalance, true);
    BigDecimal next = previous.add(delta).setScale(2, RoundingMode.UNNECESSARY);
    ContentValues values = new ContentValues();
    values.put("balance", next.toPlainString());
    if (db.update(
            "asset_accounts", values, "id=? AND balance=?", new String[] {accountId, oldBalance})
        != 1) {
      throw new IllegalStateException("账户余额已变化，请重试");
    }
  }

  private static void mergeChange(
      Map<String, BigDecimal> changes, String accountId, BigDecimal delta) {
    if (delta == null || delta.signum() == 0 || accountId == null || accountId.isEmpty()) return;
    BigDecimal prior = changes.get(accountId);
    changes.put(accountId, prior == null ? delta : prior.add(delta));
  }

  private static void notifyBalanceAlerts(
      Context context,
      SQLiteDatabase db,
      boolean managedTx,
      boolean committed,
      Map<String, BigDecimal> changes) {
    if (!managedTx || !committed || context == null || changes == null || changes.isEmpty()) {
      return;
    }
    AccountBalanceAlert.changedAfterCommit(context, db, changes);
  }

  private static BigDecimal normalizePositive(BigDecimal value, String message) {
    if (value == null || value.signum() <= 0) {
      throw new IllegalArgumentException(message);
    }
    return MoneyValues.parse(value.toPlainString(), false).setScale(2, RoundingMode.UNNECESSARY);
  }

  private static BigDecimal normalizeNonNegative(BigDecimal value, String message) {
    if (value == null) return BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
    if (value.signum() < 0) {
      throw new IllegalArgumentException(message);
    }
    return MoneyValues.parse(value.toPlainString(), false).setScale(2, RoundingMode.UNNECESSARY);
  }

  private static BigDecimal parseMoney(String raw, boolean allowNegative) throws JSONException {
    try {
      return MoneyValues.parse(raw, allowNegative).setScale(2, RoundingMode.UNNECESSARY);
    } catch (IllegalArgumentException e) {
      throw new JSONException(e.getMessage());
    }
  }

  private static String format(BigDecimal value) {
    return value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
  }

  private static String required(JSONObject obj, String key) throws JSONException {
    String s = obj.optString(key, "").trim();
    if (s.isEmpty()) throw new JSONException("缺少字段: " + key);
    return s;
  }
}
