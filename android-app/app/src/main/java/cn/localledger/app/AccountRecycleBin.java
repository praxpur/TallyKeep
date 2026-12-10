package cn.localledger.app;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.service.notification.StatusBarNotification;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/** Soft deletion of unlinked accounts; existing account balances remain unchanged. */
final class AccountRecycleBin {
  private AccountRecycleBin() {}

  /** One trashed account plus the deletion timestamp, for the full-screen recycle bin. */
  static final class TrashedAccount {
    final String id;
    final String name;
    final String group;
    final String bank;
    final String balance;
    final long deletedAt;

    TrashedAccount(String id, String name, String group, String bank, String balance, long deletedAt) {
      this.id = id;
      this.name = name;
      this.group = group;
      this.bank = bank;
      this.balance = balance;
      this.deletedAt = deletedAt;
    }
  }

  private static boolean tableExists(SQLiteDatabase db, String name) {
    try (Cursor c = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", new String[]{name})) {
      return c.moveToFirst();
    } catch (RuntimeException ignored) {
      return false;
    }
  }
  static void ensure(SQLiteDatabase db){if(db==null||db.isReadOnly())return;db.execSQL("CREATE TABLE IF NOT EXISTS recycled_accounts(id TEXT PRIMARY KEY,raw TEXT NOT NULL,deleted_at INTEGER NOT NULL)");}
  static ContentValues accountValues(JSONObject a) throws Exception {
    String id=a.getString("id").trim(),name=a.getString("name").trim(),group=a.getString("account_group").trim();
    if(id.isEmpty()||name.isEmpty()||group.isEmpty())throw new IllegalArgumentException("账户资料不完整");
    BigDecimal balance=new BigDecimal(a.getString("balance"));if(balance.scale()>2)throw new IllegalArgumentException("账户余额精度无效");
    ContentValues values=new ContentValues();values.put("id",id);values.put("name",name);values.put("account_group",group);values.put("bank",a.optString("bank",""));values.put("icon",a.optString("icon",""));values.put("balance",balance.toPlainString());values.put("sort_order",a.optInt("sort_order",0));return values;
  }
  private static void requireNoBudget(SQLiteDatabase db,String id){
    if(!tableExists(db,"budget_definitions"))return;
    try(Cursor c=db.rawQuery("SELECT account_id FROM budget_definitions WHERE account_id!=''",null)){
      while(c.moveToNext()){
        String csv=c.getString(0);
        if(csv==null)continue;
        for(String part:csv.split(",")){
          if(id.equals(part.trim()))throw new IllegalStateException("账户仍被预算使用，请先处理对应预算");
        }
      }
    }
  }
  private static boolean references(JSONObject bill,String id){
    for(String key:new String[]{"accountId","fromAccountId","toAccountId","reimburseAccountId"})if(id.equals(bill.optString(key,"")))return true;
    return false;
  }
  private static void cancelAccountNotifications(Context context,String id){
    if(context==null||id==null||id.isEmpty())return;
    try{
      NotificationManager manager=(NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE);
      if(manager==null)return;
      manager.cancel("annual-fee:"+id,0);
      String prefix="credit-due:"+id+":";
      StatusBarNotification[] active=manager.getActiveNotifications();
      if(active!=null){
        for(StatusBarNotification sbn:active){
          String tag=sbn.getTag();
          if(tag!=null&&tag.startsWith(prefix))manager.cancel(tag,sbn.getId());
        }
      }
    }catch(RuntimeException ignored){}
  }
  static void moveToTrash(Context context,String id) throws Exception {
    try(Ledger ledger=new Ledger(context)){SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);BillRecycleBin.ensure(db);RecurringStore.ensure(db);CreditInstallmentStore.ensure(db);BudgetStore.ensure(db);LoanStore.ensure(db);PreStore.ensure(db);ReimbursementStore.ensure(db);db.beginTransaction();try{
      try(Cursor plans=db.rawQuery("SELECT 1 FROM credit_installment_plans p WHERE account_id=? AND ended=0 AND NOT EXISTS(SELECT 1 FROM credit_installment_archives a WHERE a.plan_id=p.id AND a.restored_at=0) LIMIT 1",new String[]{id})){if(plans.moveToFirst())throw new IllegalStateException("账户仍有未完成的分期义务，请先核对处理分期");}
      try(Cursor tasks=db.rawQuery("SELECT 1 FROM recurring_tasks WHERE account_id=? AND ended=0 LIMIT 1",new String[]{id})){if(tasks.moveToFirst())throw new IllegalStateException("该账户仍有周期任务，请先终止任务");}
      requireNoBudget(db,id);
      try(Cursor loans=db.rawQuery("SELECT 1 FROM loan_records WHERE account_id=? LIMIT 1",new String[]{id})){if(loans.moveToFirst())throw new IllegalStateException("该账户仍有关联借贷记录，请先处理借贷");}
      try(Cursor repays=db.rawQuery("SELECT 1 FROM loan_repayments WHERE account_id=? LIMIT 1",new String[]{id})){if(repays.moveToFirst())throw new IllegalStateException("该账户仍有关联借贷收还记录，请先处理借贷");}
      try(Cursor pre=db.rawQuery("SELECT 1 FROM pre_bills WHERE status=? AND (account_id=? OR settle_account_id=?) LIMIT 1",new String[]{PreStore.STATUS_PENDING,id,id})){if(pre.moveToFirst())throw new IllegalStateException("该账户仍有未收付的应收应付记录，请先处理");}
      try(Cursor reimb=db.rawQuery("SELECT 1 FROM reimbursement_batches WHERE account_id=? LIMIT 1",new String[]{id})){if(reimb.moveToFirst())throw new IllegalStateException("该账户仍有报销入账记录，请先核对");}
      for(String table:new String[]{"bills","recycled_bills"})try(Cursor c=db.rawQuery("SELECT raw FROM "+table,null)){while(c.moveToNext())if(references(new JSONObject(c.getString(0)),id))throw new IllegalStateException("该账户仍有关联账单，请先处理关联账单");}
      JSONObject account=new JSONObject();try(Cursor c=db.rawQuery("SELECT id,name,account_group,bank,icon,balance,sort_order FROM asset_accounts WHERE id=?",new String[]{id})){if(!c.moveToFirst())throw new IllegalStateException("账户不存在");for(int i=0;i<c.getColumnCount();i++){if(c.getType(i)==Cursor.FIELD_TYPE_INTEGER)account.put(c.getColumnName(i),c.getLong(i));else account.put(c.getColumnName(i),c.getString(i));}}
      accountValues(account); // Refuse deletion if this account could not be restored losslessly.
      ContentValues trash=new ContentValues();trash.put("id",id);trash.put("raw",account.toString());trash.put("deleted_at",System.currentTimeMillis());db.insertOrThrow("recycled_accounts",null,trash);if(db.delete("asset_accounts","id=?",new String[]{id})!=1)throw new IllegalStateException("账户不存在");db.setTransactionSuccessful();
    }finally{db.endTransaction();}}
    cancelAccountNotifications(context,id);
    CreditDueReminders.requestCheck(context);
  }

  /** Launches the full-screen recycle bin on the accounts tab. */
  static void show(Activity activity) {
    if (activity == null) return;
    AccountRecycleBinActivity.start(activity);
  }

  /** Loads trashed accounts newest-deleted first for the full-screen recycle bin. */
  static List<TrashedAccount> loadTrashed(SQLiteDatabase db) {
    ArrayList<TrashedAccount> result = new ArrayList<>();
    if (db == null) return result;
    ensure(db);
    if (!tableExists(db, "recycled_accounts")) return result;
    try (Cursor c = db.rawQuery("SELECT id, raw, deleted_at FROM recycled_accounts ORDER BY deleted_at DESC, id", null)) {
      while (c.moveToNext()) {
        try {
          JSONObject a = new JSONObject(c.getString(1));
          String id = c.getString(0);
          String name = a.optString("name", "").trim();
          if (name.isEmpty()) name = id;
          String balance = a.optString("balance", "0.00");
          try {
            balance = new BigDecimal(balance).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
          } catch (Exception ignored) {
          }
          result.add(new TrashedAccount(id, name, a.optString("account_group", ""),
              a.optString("bank", ""), balance, c.getLong(2)));
        } catch (Exception ignored) {
        }
      }
    }
    return result;
  }

  /** Restores one account; throws when a same-id account already exists. */
  static void restore(Context context, String id) throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ensure(db);
      db.beginTransaction();
      try {
        JSONObject account;
        try (Cursor c = db.rawQuery("SELECT raw FROM recycled_accounts WHERE id=?", new String[]{id})) {
          if (!c.moveToFirst()) throw new IllegalStateException("账户不存在");
          account = new JSONObject(c.getString(0));
        }
        if (!id.equals(account.getString("id"))) throw new IllegalStateException("账户标识不一致");
        if (db.insertWithOnConflict("asset_accounts", null, accountValues(account), SQLiteDatabase.CONFLICT_IGNORE) == -1)
          throw new IllegalStateException("已有相同标识账户，请先核对");
        if (db.delete("recycled_accounts", "id=?", new String[]{id}) != 1)
          throw new IllegalStateException("回收站账户不存在");
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
      CreditDueReminders.requestCheck(context);
    }
  }

  /** Permanently deletes one account together with its dependent account-level records. */
  static void permanentDelete(Context context, String id) throws Exception {
    try (Ledger ledger = new Ledger(context)) {
      SQLiteDatabase db = ledger.getWritableDatabase();
      ensure(db);
      AccountReconciliations.ensure(db);
      AccountCreditSettings.ensure(db);
      AccountProfiles.ensure(db);
      AccountExpiry.ensure(db);
      AccountBalanceAlert.ensure(db);
      BudgetStore.ensure(db);
      CreditOpening.ensure(db);
      CreditPolicy.ensure(db);
      CreditClosings.ensure(db);
      AnnualFeeStore.ensure(db);
      CreditDueReminders.ensure(db);
      CreditInstallmentStore.ensure(db);
      RecurringStore.ensure(db);
      db.beginTransaction();
      try {
        requireNoBudget(db, id);
        try (Cursor plans = db.rawQuery("SELECT 1 FROM credit_installment_plans WHERE account_id=? LIMIT 1", new String[]{id})) {
          if (plans.moveToFirst()) throw new IllegalStateException("账户仍有分期记录，请先核对，不可单独永久删除");
        }
        try (Cursor activeTasks = db.rawQuery("SELECT 1 FROM recurring_tasks WHERE account_id=? AND ended=0 LIMIT 1", new String[]{id})) {
          if (activeTasks.moveToFirst()) throw new IllegalStateException("该账户仍有周期任务，请先终止任务");
        }
        db.delete("recurring_occurrences", "task_id IN (SELECT id FROM recurring_tasks WHERE account_id=? AND ended=1)", new String[]{id});
        db.delete("recurring_tasks", "account_id=? AND ended=1", new String[]{id});
        if (tableExists(db, "credit_cycle_policy_versions")) {
          db.delete("credit_cycle_policy_versions", "account_id=?", new String[]{id});
        }
        db.delete("annual_fee_selections", "account_id=?", new String[]{id});
        db.delete("annual_fee_rules", "account_id=?", new String[]{id});
        CreditDueReminders.deleteForAccount(db, id);
        db.delete("credit_statement_versions", "account_id=?", new String[]{id});
        db.delete("credit_cycle_policies", "account_id=?", new String[]{id});
        db.delete("credit_opening_anchors", "account_id=?", new String[]{id});
        db.delete("account_balance_alerts", "account_id=?", new String[]{id});
        db.delete("account_expiry", "account_id=?", new String[]{id});
        db.delete("account_profiles", "account_id=?", new String[]{id});
        db.delete("account_credit_settings", "account_id=?", new String[]{id});
        db.delete("account_reconciliations", "account_id=?", new String[]{id});
        if (db.delete("recycled_accounts", "id=?", new String[]{id}) != 1)
          throw new IllegalStateException("账户不存在");
        db.setTransactionSuccessful();
      } finally {
        db.endTransaction();
      }
      cancelAccountNotifications(context, id);
      CreditDueReminders.requestCheck(context);
    }
  }
}
