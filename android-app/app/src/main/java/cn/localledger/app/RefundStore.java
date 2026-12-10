package cn.localledger.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;
import java.util.Map;
import org.json.*;

/** Refund validation and balance posting share a single transaction. */
final class RefundStore {
  private RefundStore() {}
  static final class Quote {
    final JSONObject original;
    final BigDecimal refunded,remaining;
    Quote(JSONObject original,BigDecimal refunded,BigDecimal remaining){this.original=original;this.refunded=refunded;this.remaining=remaining;}
  }
  static final class Editing {
    final Quote quote;final JSONObject refund;
    Editing(Quote quote,JSONObject refund){this.quote=quote;this.refund=refund;}
  }
  static Editing forEdit(Context context,String id)throws Exception {
    try(Ledger ledger=new Ledger(context)){
      SQLiteDatabase db=ledger.getWritableDatabase();db.beginTransaction();
      try{
        JSONObject refund=read(db,id);if(!BillAccounting.refund(refund))throw new IllegalArgumentException("这不是关联退款记录");if(!BudgetStore.isCny(refund))throw new IllegalArgumentException("外币退款折算编辑尚未接入");
        ledger.validateRefund(db,refund);JSONObject original=read(db,refund.getString("refundOf"));requireOriginal(original);
        BigDecimal amount=MoneyValues.parse(original.getString("amount"),false),other=ledger.refundTotal(db,original.getString("billId"),id);
        if(other.compareTo(amount)>0)throw new IllegalStateException("已有退款超出原单金额，请先核对");
        return new Editing(new Quote(original,other,amount.subtract(other)),refund);
      }finally{db.endTransaction();}
    }
  }
  static Quote quote(Context context,String id)throws Exception {
    try(Ledger ledger=new Ledger(context)){
      SQLiteDatabase db=ledger.getWritableDatabase();db.beginTransaction();
      try{JSONObject original=read(db,id);requireOriginal(original);BigDecimal amount=MoneyValues.parse(original.getString("amount"),false),refunded=ledger.refundTotal(db,id,"");
        if(refunded.compareTo(amount)>0)throw new IllegalStateException("已有退款超出原单金额，请先核对");
        return new Quote(original,refunded,amount.subtract(refunded));
      }finally{db.endTransaction();}
    }
  }
  private static JSONObject read(SQLiteDatabase db,String id)throws Exception {
    try(Cursor cursor=db.rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{id})){
      if(!cursor.moveToFirst())throw new IllegalStateException("原账单已回收或不存在");return new JSONObject(cursor.getString(0));
    }
  }
  private static void requireOriginal(JSONObject original)throws JSONException {
    Ledger.validateBill(original);String direction=original.optString("transactionType");
    if(BillAccounting.refund(original)||(!direction.equals("expenses")&&!direction.equals("income")))throw new JSONException("只能为原始收入或支出创建退款");
    String reimburseStatus=original.optString("reimburseStatus","");
    if(ReimbursementStore.STATUS_PENDING.equals(reimburseStatus)||ReimbursementStore.STATUS_DONE.equals(reimburseStatus))throw new JSONException("已纳入报销流程的账单不能退款，请先取消报销状态");
    if(!BudgetStore.isCny(original))throw new JSONException("当前退款仅支持人民币原单；外币折算尚未接入");
    if(MoneyValues.parse(original.getString("amount"),false).signum()<=0)throw new JSONException("原账单金额须大于零");
    if(!original.optString("creditInstallmentId").isEmpty()&&!InstallmentRefundPolicy.eligible(original))throw new JSONException("账单分期本金属于债务重排，不能按普通支出退款");
  }
  static void save(Context context,Quote expected,String requestId,BigDecimal amount,long time,String account,String remarks,boolean installmentAcknowledged)throws Exception {
    save(context,expected,requestId,amount,time,account,remarks,installmentAcknowledged,null);
  }
  static void save(Context context,Quote expected,String requestId,BigDecimal amount,long time,String account,String remarks,boolean installmentAcknowledged,JSONObject expectedRefund)throws Exception {
    amount=MoneyValues.parse(amount.toPlainString(),false);if(amount.signum()<=0)throw new IllegalArgumentException("退款金额须大于零");
    if(time<=0||time>System.currentTimeMillis())throw new IllegalArgumentException("退款时间须为有效的过去或当前时间");
    Map<String,BigDecimal> changes;
    try(Ledger ledger=new Ledger(context)){
      SQLiteDatabase db=ledger.getWritableDatabase();AccountProfiles.ensure(db);db.beginTransaction();
      try{
        JSONObject original=read(db,expected.original.getString("billId"));requireOriginal(original);
        if(!CreditInstallmentStore.jsonEqual(original,expected.original))throw new IllegalStateException("原账单已变化，请重新打开退款页");
        if(time<original.optLong("transactionTime",0L))throw new IllegalArgumentException("退款时间不能早于原账单交易时间");
        JSONObject previous=null;
        if(expectedRefund!=null){
          previous=read(db,requestId);
          if(!requestId.equals(expectedRefund.getString("billId"))||!original.getString("billId").equals(previous.optString("refundOf"))||!CreditInstallmentStore.jsonEqual(previous,expectedRefund))throw new IllegalStateException("退款记录已变化，请重新打开");
        }
        if(!original.optString("creditInstallmentId").isEmpty()&&!installmentAcknowledged)throw new IllegalArgumentException("请先确认退款不会取消后续分期的说明");
        if(!account.isEmpty())try(Cursor cursor=db.rawQuery("SELECT a.id,p.currency FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",new String[]{account})){
          if(!cursor.moveToFirst())throw new IllegalStateException("退款账户已移除，请重新选择");String currency=cursor.getString(1);if(currency!=null&&!currency.isEmpty()&&!currency.equals("CNY"))throw new IllegalArgumentException("退款账户须为人民币账户");
        }
        BigDecimal remaining=MoneyValues.parse(original.getString("amount"),false).subtract(ledger.refundTotal(db,original.getString("billId"),previous==null?"":requestId));
        if(amount.compareTo(remaining)>0)throw new IllegalArgumentException("退款合计不能超过原单，当前剩余可退 ¥"+remaining.toPlainString());
        JSONObject bill=(previous==null?new JSONObject():new JSONObject(previous.toString())).put("billId",requestId).put("transactionTime",time).put("transactionType",Ledger.refundDirection(original.getString("transactionType")))
            .put("transactionStatus","退款").put("amount",amount).put("currency","CNY").put("category",previous==null?original.optString("category","other"):previous.optString("category","other"))
            .put("merchant_name",previous==null?original.optString("merchant_name"):previous.optString("merchant_name")).put("remarks",remarks).put("type","refund").put("refundOf",original.getString("billId"));
        if(previous==null)bill.put("isDuplicate",false);
        bill.remove("accountId");bill.remove("accountPostingVersion");
        if(!account.isEmpty())bill.put("accountId",account).put("accountPostingVersion",1);
        ledger.validateRefund(db,bill);ContentValues row=new ContentValues();row.put("id",requestId);row.put("transaction_time",time);row.put("raw",bill.toString());
        if(previous==null)db.insertOrThrow("bills",null,row);else if(db.update("bills",row,"id=?",new String[]{requestId})!=1)throw new IllegalStateException("退款记录不存在");
        changes=AccountPosting.applyChange(db,previous,bill);db.setTransactionSuccessful();
      }finally{db.endTransaction();}
      AccountBalanceAlert.changedAfterCommit(context,db,changes);
    }
    try{CreditDueReminders.requestCheck(context);}catch(RuntimeException ignored){}
    try{LedgerWidgets.refreshAll(context);}catch(RuntimeException ignored){}
  }
}
