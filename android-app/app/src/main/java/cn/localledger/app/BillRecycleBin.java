package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONObject;
import org.json.JSONArray;

/** Recycle deleted bills in a transaction; restores never overwrite an existing ID. */
final class BillRecycleBin {
  /** Snapshot of a trashed bill shown in the full-screen recycle bin. */
  static final class TrashedBill {
    final String id;
    final String transactionType;
    final long transactionTime;
    final long deletedAt;
    final String amount;
    final BigDecimal numericAmount;
    final String categoryId;
    final String categoryName;
    final String merchant;
    final String product;
    final String remarks;
    final String accountLabel;
    final boolean refund;

    TrashedBill(
        String id,
        String transactionType,
        long transactionTime,
        long deletedAt,
        String amount,
        BigDecimal numericAmount,
        String categoryId,
        String categoryName,
        String merchant,
        String product,
        String remarks,
        String accountLabel,
        boolean refund) {
      this.id = id;
      this.transactionType = transactionType;
      this.transactionTime = transactionTime;
      this.deletedAt = deletedAt;
      this.amount = amount;
      this.numericAmount = numericAmount;
      this.categoryId = categoryId;
      this.categoryName = categoryName;
      this.merchant = merchant;
      this.product = product;
      this.remarks = remarks;
      this.accountLabel = accountLabel;
      this.refund = refund;
    }

    boolean isIncome() {
      return "income".equals(transactionType);
    }

    boolean isTransfer() {
      return "transfer".equals(transactionType);
    }

    String displayTitle() {
      String title = !merchant.isEmpty() ? merchant : (!product.isEmpty() ? product : categoryName);
      return refund ? "退款 · " + title : title;
    }
  }

  static void ensure(SQLiteDatabase db) {
    if (db == null || db.isReadOnly()) return;
    db.execSQL("CREATE TABLE IF NOT EXISTS recycled_bills(id TEXT PRIMARY KEY, transaction_time INTEGER NOT NULL, raw TEXT NOT NULL, deleted_at INTEGER NOT NULL)");
  }

  private static boolean hasTable(SQLiteDatabase db) {
    if (db == null) return false;
    try (Cursor c = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='recycled_bills'", null)) {
      return c.moveToFirst();
    }
  }

  static boolean moveToTrash(Context context, String id) { return moveToTrash(context,id,null); }
  static boolean moveToTrash(Context context, String id, JSONObject expected) {
    if (context == null || id == null || id.trim().isEmpty()) return false;
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ensure(db); java.util.Map<String,java.math.BigDecimal> accountChanges; db.beginTransaction();
      try {
        if (ledger.hasRefund(db, id) || ledger.hasArchivedRefund(db, id)) return false;
        // Keep both sides live until the user removes their association.
        for (String table : new String[]{"bills", "recycled_bills"}) {
          if ("recycled_bills".equals(table) && !hasTable(db)) continue;
          try (Cursor linked = db.rawQuery("SELECT id,raw FROM " + table, null)) {
            while (linked.moveToNext()) {
              JSONObject other = new JSONObject(linked.getString(1));
              JSONArray links = other.optJSONArray("linkedBills");
              if (links == null) continue;
              if (linked.getString(0).equals(id) && links.length() > 0) return false;
              for (int i = 0; i < links.length(); i++) if (id.equals(links.optString(i))) return false;
            }
          }
        }
        try (Cursor c = db.rawQuery("SELECT transaction_time,raw FROM bills WHERE id=?", new String[]{id})) {
          if (!c.moveToFirst()) return false;
          JSONObject bill = new JSONObject(c.getString(1));
          if (!bill.optString("creditInstallmentId", "").isEmpty()
              || !bill.optString("installmentPlanId", "").isEmpty()) return false;
          if (expected != null && !bill.toString().equals(expected.toString())) return false;
          accountChanges = AccountPosting.applyChange(db, bill, null);
          ContentValues values = new ContentValues();
          values.put("id", id); values.put("transaction_time", c.getLong(0)); values.put("raw", bill.toString()); values.put("deleted_at", System.currentTimeMillis());
          db.insertOrThrow("recycled_bills", null, values);
        }
        if (db.delete("bills", "id=?", new String[]{id}) != 1) return false;
        db.setTransactionSuccessful();
      } catch (org.json.JSONException e) { return false; } finally { db.endTransaction(); }
      AccountBalanceAlert.changedAfterCommit(context,db,accountChanges);CreditDueReminders.requestCheck(context);return true;
    }
  }

  /** Launches the full-screen recycle bin. */
  static void show(Activity activity) {
    if (activity == null) return;
    BillRecycleBinActivity.start(activity);
  }

  /** Loads trashed bills newest-deleted first for the full-screen recycle bin. */
  static List<TrashedBill> loadTrashed(
      SQLiteDatabase db,
      Map<String, CategoryStore.Category> categoryLookup,
      Map<String, String> accountNames) {
    ArrayList<TrashedBill> result = new ArrayList<>();
    if (db == null) return result;
    ensure(db);
    if (!hasTable(db)) return result;
    try (Cursor c =
        db.rawQuery(
            "SELECT id, raw, deleted_at FROM recycled_bills ORDER BY deleted_at DESC, id", null)) {
      while (c.moveToNext()) {
        try {
          String id = c.getString(0);
          JSONObject b = new JSONObject(c.getString(1));
          long deletedAt = c.getLong(2);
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
              new TrashedBill(
                  id,
                  b.optString("transactionType", ""),
                  b.optLong("transactionTime", 0L),
                  deletedAt,
                  amountStr,
                  numAmt,
                  catCode,
                  catName,
                  merchant,
                  product,
                  remarks,
                  accLabel,
                  BillAccounting.refund(b)));
        } catch (Exception ignored) {
        }
      }
    }
    return result;
  }

  static void permanentDelete(Context context,String id) throws Exception {
    try(Ledger ledger=new Ledger(context)){SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);CreditInstallmentStore.ensure(db);db.beginTransaction();try{CreditInstallmentStore.protectConvertedOriginal(db,id);try(Cursor item=db.rawQuery("SELECT raw FROM recycled_bills WHERE id=?",new String[]{id})){if(item.moveToFirst()&&!new JSONObject(item.getString(0)).optString("creditInstallmentId","").isEmpty())throw new IllegalStateException("分期明细只能在分期组回收站整组处理");}
      for(String table:new String[]{"bills","recycled_bills"})try(Cursor c=db.rawQuery("SELECT id,raw FROM "+table+" WHERE id<>?",new String[]{id})){while(c.moveToNext()){JSONObject bill=new JSONObject(c.getString(1));if(id.equals(bill.optString("refundOf","")))throw new IllegalStateException("该账单仍有退款记录，请先处理退款单");JSONArray links=bill.optJSONArray("linkedBills");if(links!=null)for(int i=0;i<links.length();i++)if(id.equals(links.optString(i)))throw new IllegalStateException("该账单仍有关联记录，请先解除关联");}}
      if(db.delete("recycled_bills","id=?",new String[]{id})!=1)throw new IllegalStateException("回收站账单不存在");db.setTransactionSuccessful();
    }finally{db.endTransaction();}}
  }

  /** Restores one trashed bill plus its refund/linked closure; returns restored count. */
  static int restore(Context context, String id) throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase(); ensure(db); db.beginTransaction();
      int restored;java.util.Map<String,java.math.BigDecimal> accountChanges=new java.util.LinkedHashMap<>();
      try {
        java.util.LinkedHashMap<String, JSONObject> pending = new java.util.LinkedHashMap<>();
        java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>(); queue.add(id);
        while (!queue.isEmpty()) {
          String next = queue.removeFirst(); if (pending.containsKey(next)) continue;
          try (Cursor live=db.rawQuery("SELECT 1 FROM bills WHERE id=?",new String[]{next})) {
            if(live.moveToFirst()) { if(next.equals(id))throw new IllegalStateException("已有相同 ID 的账单，请先核对"); continue; }
          }
          JSONObject bill;
          try (Cursor trash=db.rawQuery("SELECT raw FROM recycled_bills WHERE id=?",new String[]{next})) {
            if(!trash.moveToFirst())throw new IllegalStateException("关联账单或退款原单不存在："+next);
            bill=new JSONObject(trash.getString(0)); Ledger.validateBill(bill);
          }
          if(!next.equals(bill.getString("billId")))throw new IllegalStateException("回收站账单 ID 不一致");CreditInstallmentStore.protectConvertedOriginal(db,next);
          pending.put(next,bill);
          String parent=bill.optString("refundOf","");if(!parent.isEmpty())queue.add(parent);
          if(bill.has("linkedBills")&&!(bill.opt("linkedBills") instanceof JSONArray))throw new IllegalStateException("关联信息格式无效");
          JSONArray links=bill.optJSONArray("linkedBills");java.util.HashSet<String> seen=new java.util.HashSet<>();
          if(links!=null)for(int i=0;i<links.length();i++){String target=links.getString(i);if(target.isEmpty()||target.equals(next)||!seen.add(target))throw new IllegalStateException("关联信息无效，请核对备份");queue.add(target);}
        }
        // Restore the complete closure before checking refund totals or repairing backlinks.
        for(java.util.Map.Entry<String,JSONObject> entry:pending.entrySet()){
          JSONObject bill=entry.getValue();if(!bill.optString("creditInstallmentId","").isEmpty())throw new IllegalStateException("分期生成明细不能单独恢复，请在分期管理中核对");ContentValues values=new ContentValues();values.put("id",entry.getKey());values.put("transaction_time",bill.getLong("transactionTime"));values.put("raw",bill.toString());
          if(db.insertWithOnConflict("bills",null,values,SQLiteDatabase.CONFLICT_IGNORE)==-1)throw new IllegalStateException("已有相同 ID 的账单，请先核对");
        }
        for(java.util.Map.Entry<String,JSONObject> entry:pending.entrySet()){
          String currentId=entry.getKey();JSONObject bill=entry.getValue();String original=bill.optString("refundOf","");
          if(!original.isEmpty())ledger.validateRefund(db,bill);
          JSONArray links=bill.optJSONArray("linkedBills");if(links!=null)for(int i=0;i<links.length();i++){
            String target=links.getString(i);JSONObject peer;try(Cursor c=db.rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{target})){if(!c.moveToFirst())throw new IllegalStateException("关联账单不存在");peer=new JSONObject(c.getString(0));}
            if(peer.has("linkedBills")&&!(peer.opt("linkedBills") instanceof JSONArray))throw new IllegalStateException("关联账单信息格式无效");
            JSONArray back=peer.optJSONArray("linkedBills");if(back==null)back=new JSONArray();boolean found=false;for(int j=0;j<back.length();j++)if(currentId.equals(back.optString(j)))found=true;
            if(!found){back.put(currentId);peer.put("linkedBills",back);ContentValues update=new ContentValues();update.put("raw",peer.toString());if(db.update("bills",update,"id=?",new String[]{target})!=1)throw new IllegalStateException("关联账单不存在");}
          }
        }
        for(JSONObject bill:pending.values())for(java.util.Map.Entry<String,java.math.BigDecimal> change:AccountPosting.applyChange(db,null,bill).entrySet()){
          java.math.BigDecimal prior=accountChanges.get(change.getKey());accountChanges.put(change.getKey(),prior==null?change.getValue():prior.add(change.getValue()));
        }
        for(String restoredId:pending.keySet())if(db.delete("recycled_bills","id=?",new String[]{restoredId})!=1)throw new IllegalStateException("回收站记录不存在");
        restored=pending.size();db.setTransactionSuccessful();
      } finally { db.endTransaction(); }
      AccountBalanceAlert.changedAfterCommit(context,db,accountChanges);CreditDueReminders.requestCheck(context);
      return restored;
    }
  }
}