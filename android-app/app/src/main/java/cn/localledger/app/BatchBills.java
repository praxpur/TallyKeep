package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONObject;

/** Bulk category editing coordinator and atomic database operations. */
public final class BatchBills {
  /** Snapshot of an editable (non-transfer) bill shown in batch selection. */
  public static final class EditableBill {
    public final String id;
    public final String transactionType;
    public final long transactionTime;
    public final String amount;
    public final BigDecimal numericAmount;
    public final String categoryId;
    public final String categoryName;
    public final String merchant;
    public final String product;
    public final String remarks;
    public final String accountId;
    public final String accountLabel;
    public final String bookId;
    public final boolean refund;
    public final boolean duplicate;

    EditableBill(
        String id,
        String transactionType,
        long transactionTime,
        String amount,
        BigDecimal numericAmount,
        String categoryId,
        String categoryName,
        String merchant,
        String product,
        String remarks,
        String accountId,
        String accountLabel,
        String bookId,
        boolean refund,
        boolean duplicate) {
      this.id = id;
      this.transactionType = transactionType;
      this.transactionTime = transactionTime;
      this.amount = amount;
      this.numericAmount = numericAmount;
      this.categoryId = categoryId;
      this.categoryName = categoryName;
      this.merchant = merchant;
      this.product = product;
      this.remarks = remarks;
      this.accountId = accountId;
      this.accountLabel = accountLabel;
      this.bookId = bookId;
      this.refund = refund;
      this.duplicate = duplicate;
    }

    public boolean isIncome() {
      return "income".equals(transactionType);
    }

    public String displayTitle() {
      String title = !merchant.isEmpty() ? merchant : (!product.isEmpty() ? product : categoryName);
      return refund ? "退款 · " + title : title;
    }

    public boolean matchesQuery(String needle) {
      if (needle == null || needle.isEmpty()) return true;
      return containsIgnoreCase(merchant, needle)
          || containsIgnoreCase(product, needle)
          || containsIgnoreCase(remarks, needle)
          || containsIgnoreCase(amount, needle)
          || containsIgnoreCase(categoryName, needle)
          || containsIgnoreCase(categoryId, needle)
          || containsIgnoreCase(accountLabel, needle);
    }

    private static boolean containsIgnoreCase(String value, String needle) {
      return value != null && !value.isEmpty() && value.toLowerCase(Locale.ROOT).contains(needle);
    }
  }

  private BatchBills() {}

  /** Launches the full-screen batch bill editor. */
  public static void show(Activity activity, Runnable ignoredChanged) {
    if (activity == null) return;
    BatchBillsActivity.start(activity);
  }

  /** Loads all non-transfer bills ordered newest first for batch editing. */
  public static List<EditableBill> loadEditableBills(
      SQLiteDatabase db,
      Map<String, CategoryStore.Category> categoryLookup,
      Map<String, String> accountNames) {
    ArrayList<EditableBill> result = new ArrayList<>();
    if (db == null) return result;
    try (Cursor c =
        db.rawQuery(
            "SELECT id, raw FROM bills ORDER BY transaction_time DESC, id", null)) {
      while (c.moveToNext()) {
        try {
          String id = c.getString(0);
          JSONObject b = new JSONObject(c.getString(1));
          String txType = b.optString("transactionType", "");
          if (!"expenses".equals(txType) && !"income".equals(txType)) continue;

          String catCode = b.optString("category", "").trim();
          String catName = CategoryStore.displayName(categoryLookup, catCode);
          String merchant = b.optString("merchant_name", "").trim();
          if (merchant.isEmpty()) merchant = b.optString("merchantName", "").trim();
          String product = b.optString("product_name", "").trim();
          String remarks = b.optString("remarks", "").trim();
          String accId = b.optString("accountId", "").trim();
          String accLabel = (!accId.isEmpty() && accountNames != null) ? accountNames.get(accId) : null;
          if (accLabel == null) {
            accLabel = b.optString("paymentMethod", "").trim();
            if (accLabel.isEmpty()) accLabel = b.optString("paymentSource", "").trim();
          }
          String amountStr = b.optString("amount", "0").trim();
          BigDecimal numAmt = BigDecimal.ZERO;
          try {
            numAmt = MoneyValues.parse(amountStr, false);
          } catch (Exception ignored) {
          }
          result.add(
              new EditableBill(
                  id,
                  txType,
                  b.optLong("transactionTime", 0L),
                  amountStr,
                  numAmt,
                  catCode,
                  catName,
                  merchant,
                  product,
                  remarks,
                  accId,
                  accLabel,
                  b.optString("bookId", "").trim(),
                  BillAccounting.refund(b),
                  b.optBoolean("isDuplicate", false)));
        } catch (Exception ignored) {
        }
      }
    }
    return result;
  }

  /** Atomically updates the category of all chosen non-transfer bills. */
  public static int applyCategoryUpdate(
      Context context, Collection<String> chosenIds, String categoryId) {
    if (context == null) throw new IllegalArgumentException("无效上下文");
    if (chosenIds == null || chosenIds.isEmpty()) {
      throw new IllegalStateException("请先选择账单");
    }
    String cleanCategory = categoryId == null ? "" : categoryId.trim();
    if (cleanCategory.isEmpty()) {
      throw new IllegalStateException("请选择目标分类");
    }

    int updated = 0;
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      db.beginTransaction();
      try {
        CategoryStore.CategorySnapshot categorySnapshot =
            CategoryStore.resolveCategorySnapshot(db, cleanCategory);
        for (String id : chosenIds) {
          JSONObject b;
          try (Cursor c = db.rawQuery("SELECT raw FROM bills WHERE id=?", new String[] {id})) {
            if (!c.moveToFirst()) {
              throw new IllegalStateException("账单已不存在，请重新选择");
            }
            b = new JSONObject(c.getString(0));
          }
          if ("transfer".equals(b.optString("transactionType"))) {
            throw new IllegalStateException("转账不能批量修改收支分类");
          }
          CategoryStore.applyBillCategorySnapshot(b, cleanCategory, categorySnapshot);
          ContentValues v = new ContentValues();
          v.put("raw", b.toString());
          if (db.update("bills", v, "id=?", new String[] {id}) != 1) {
            throw new IllegalStateException("更新失败");
          }
          updated++;
        }
        db.setTransactionSuccessful();
      } catch (IllegalStateException e) {
        throw e;
      } catch (Exception e) {
        throw new IllegalStateException(e.getMessage() == null ? "更新失败" : e.getMessage(), e);
      } finally {
        db.endTransaction();
      }
    }
    LedgerWidgets.refreshAllAsync(context);
    return updated;
  }
}
