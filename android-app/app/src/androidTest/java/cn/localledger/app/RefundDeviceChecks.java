package cn.localledger.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.json.*;

/** Actual SQLite checks in a debug-only namespace; never uses normal ledger.db. */
final class RefundDeviceChecks {
  private int count;
  private interface Work{void run()throws Exception;}
  private void check(boolean value,String message){count++;if(!value)throw new AssertionError(message);}
  private void rejected(Work work,String reason)throws Exception{boolean failed=false;try{work.run();}catch(Exception e){if(e.getMessage()==null||!e.getMessage().contains(reason))throw new AssertionError("Unexpected rejection: "+e,e);failed=true;}check(failed,"Expected rejection: "+reason);}
  private static JSONObject bill(Context context,String id)throws Exception{try(Ledger ledger=new Ledger(context);Cursor c=ledger.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{id})){if(!c.moveToFirst())throw new IllegalStateException("Missing fixture "+id);return new JSONObject(c.getString(0));}}
  private void balance(Context context,String id,String expected)throws Exception{try(Ledger ledger=new Ledger(context);Cursor c=ledger.getReadableDatabase().rawQuery("SELECT balance FROM asset_accounts WHERE id=?",new String[]{id})){check(c.moveToFirst()&&new BigDecimal(c.getString(0)).compareTo(new BigDecimal(expected))==0,"Balance "+id+" expected "+expected);}}
  private void size(Context context,String table,int expected)throws Exception{try(Ledger ledger=new Ledger(context);Cursor c=ledger.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM "+table,null)){c.moveToFirst();check(c.getInt(0)==expected,"Row count "+table);}}
  static String fingerprint(Context context)throws Exception{MessageDigest hash=MessageDigest.getInstance("SHA-256");try(Ledger ledger=new Ledger(context)){for(String table:new String[]{"bills","asset_accounts"})try(Cursor c=ledger.getReadableDatabase().rawQuery(table.equals("bills")?"SELECT id,raw FROM bills ORDER BY id":"SELECT id,balance FROM asset_accounts ORDER BY id",null)){while(c.moveToNext()){hash.update(c.getString(0).getBytes(StandardCharsets.UTF_8));hash.update((byte)0);hash.update(c.getString(1).getBytes(StandardCharsets.UTF_8));hash.update((byte)0);}}}StringBuilder value=new StringBuilder();for(byte b:hash.digest())value.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return value.toString();}
  static void drainReminders()throws Exception{java.lang.reflect.Field field=CreditDueReminders.class.getDeclaredField("WORK");field.setAccessible(true);((ExecutorService)field.get(null)).submit(()->{}).get(10,TimeUnit.SECONDS);}
  String run(Context target)throws Exception{
    String before=fingerprint(target);RefundIsolatedContext context=new RefundIsolatedContext(target,"qa_refund_check_"),copy=new RefundIsolatedContext(target,"qa_refund_copy_");context.clearDatabases();copy.clearDatabases();
    try{
      try(Ledger ledger=new Ledger(context)){
        SQLiteDatabase db=ledger.getWritableDatabase();check(new java.io.File(db.getPath()).getName().equals("qa_refund_check_ledger.db"),"Isolated database path");AccountProfiles.ensure(db);
        for(String id:new String[]{"qa-a","qa-b"}){ContentValues a=new ContentValues();a.put("id",id);a.put("name",id);a.put("account_group","测试");a.put("bank","");a.put("icon","");a.put("balance",id.equals("qa-a")?"100.00":"50.00");a.put("sort_order",0);db.insertOrThrow("asset_accounts",null,a);db.insertOrThrow("account_profiles",null,AccountProfiles.values(id,"normal","isolated device fixture","CNY"));}
        ledger.insertManualBill(new JSONObject().put("billId","qa-purchase").put("transactionTime",System.currentTimeMillis()-3600000).put("transactionType","expenses").put("amount","100.00").put("currency","CNY").put("category","meals").put("merchant_name","fixture").put("accountId","qa-a").put("accountPostingVersion",1));
      }
      balance(context,"qa-a","0.00");balance(context,"qa-b","50.00");RefundStore.Quote quote=RefundStore.quote(context,"qa-purchase");check(quote.remaining.compareTo(new BigDecimal("100"))==0,"Initial refund limit");
      RefundStore.save(context,quote,"qa-refund-one",new BigDecimal("20"),System.currentTimeMillis(),"qa-a","first",true);balance(context,"qa-a","20");size(context,"bills",2);
      rejected(()->RefundStore.save(context,quote,"qa-refund-one",new BigDecimal("20"),System.currentTimeMillis(),"qa-a","duplicate",true),"UNIQUE");balance(context,"qa-a","20");size(context,"bills",2);
      try(Ledger ledger=new Ledger(context)){JSONObject refund=bill(context,"qa-refund-one");refund.put("location","fixture-place").put("imageAttachments",new JSONArray().put("content://fixture/image/1")).put("fixtureUnknown",new JSONObject().put("preserved",true));ledger.updateBill(refund);}
      RefundStore.Editing edit=RefundStore.forEdit(context,"qa-refund-one");RefundStore.save(context,edit.quote,"qa-refund-one",new BigDecimal("30"),System.currentTimeMillis(),"qa-b","edited",true,edit.refund);balance(context,"qa-a","0");balance(context,"qa-b","80");
      JSONObject saved=bill(context,"qa-refund-one");check(saved.getString("location").equals("fixture-place")&&saved.getJSONArray("imageAttachments").length()==1&&saved.getJSONObject("fixtureUnknown").getBoolean("preserved"),"Edit preserves metadata");
      RefundStore.save(context,RefundStore.quote(context,"qa-purchase"),"qa-refund-two",new BigDecimal("70"),System.currentTimeMillis(),"qa-a","second",true);balance(context,"qa-a","70");check(RefundStore.quote(context,"qa-purchase").remaining.signum()==0,"Fully refunded");
      rejected(()->RefundStore.save(context,RefundStore.quote(context,"qa-purchase"),"qa-over",new BigDecimal("0.01"),System.currentTimeMillis(),"qa-a","over",true),"超过原单");size(context,"bills",3);
      RefundStore.Editing first=RefundStore.forEdit(context,"qa-refund-one");check(first.quote.remaining.compareTo(new BigDecimal("30"))==0,"Edit excludes self from total");
      rejected(()->RefundStore.save(context,first.quote,"qa-refund-one",new BigDecimal("31"),System.currentTimeMillis(),"qa-b","over edit",true,first.refund),"超过原单");
      RefundStore.save(context,first.quote,"qa-refund-one",new BigDecimal("20"),System.currentTimeMillis(),"qa-b","reduced",true,first.refund);balance(context,"qa-b","70");
      RefundStore.Editing stale=RefundStore.forEdit(context,"qa-refund-two");try(Ledger ledger=new Ledger(context)){JSONObject current=bill(context,"qa-refund-two");current.put("remarks","concurrent metadata edit");ledger.updateBill(current);}
      rejected(()->RefundStore.save(context,stale.quote,"qa-refund-two",new BigDecimal("60"),System.currentTimeMillis(),"qa-a","stale",true,stale.refund),"退款记录已变化");balance(context,"qa-a","70");
      rejected(()->RefundStore.save(context,RefundStore.quote(context,"qa-purchase"),"qa-future",new BigDecimal("1"),System.currentTimeMillis()+100000,"qa-a","future",true),"退款时间");
      rejected(()->RefundStore.save(context,RefundStore.quote(context,"qa-purchase"),"qa-missing-account",new BigDecimal("1"),System.currentTimeMillis(),"missing","missing",true),"退款账户已移除");
      try(Ledger ledger=new Ledger(context)){ledger.getWritableDatabase().execSQL("CREATE TRIGGER qa_refund_abort BEFORE UPDATE OF balance ON asset_accounts WHEN NEW.id='qa-a' BEGIN SELECT RAISE(ABORT,'fixture rollback'); END");}
      rejected(()->RefundStore.save(context,RefundStore.quote(context,"qa-purchase"),"qa-rollback",new BigDecimal("10"),System.currentTimeMillis(),"qa-a","rollback",true),"fixture rollback");size(context,"bills",3);balance(context,"qa-a","70");
      try(Ledger ledger=new Ledger(context)){ledger.getWritableDatabase().execSQL("DROP TRIGGER qa_refund_abort");}
      RefundStore.save(context,RefundStore.quote(context,"qa-purchase"),"qa-final",new BigDecimal("10"),System.currentTimeMillis(),"qa-a","final",true);balance(context,"qa-a","80");
      try(Ledger ledger=new Ledger(context)){ledger.insertManualBill(new JSONObject().put("billId","qa-income").put("transactionTime",System.currentTimeMillis()-1000).put("transactionType","income").put("amount","50.00").put("currency","CNY").put("category","salary").put("accountId","qa-a").put("accountPostingVersion",1));}
      RefundStore.save(context,RefundStore.quote(context,"qa-income"),"qa-income-refund",new BigDecimal("10"),System.currentTimeMillis(),"qa-b","returned income",true);balance(context,"qa-a","130");balance(context,"qa-b","60");check(BillAccounting.income(bill(context,"qa-income-refund")).compareTo(new BigDecimal("-10"))==0,"Returned income statistics");
      check(BillRecycleBin.moveToTrash(context,"qa-income-refund",bill(context,"qa-income-refund")),"Recycle refund");balance(context,"qa-b","70");size(context,"bills",5);size(context,"recycled_bills",1);
      JSONObject backup;try(Ledger ledger=new Ledger(context)){backup=ledger.exportData();}
      try(Ledger ledger=new Ledger(copy)){check(new java.io.File(ledger.getWritableDatabase().getPath()).getName().equals("qa_refund_copy_ledger.db"),"Isolated backup path");ledger.importData(backup);}
      balance(copy,"qa-a","130");balance(copy,"qa-b","70");size(copy,"bills",5);size(copy,"recycled_bills",1);check(CreditInstallmentStore.jsonEqual(bill(context,"qa-refund-one"),bill(copy,"qa-refund-one")),"Backup retains full refund record");
      try(Ledger ledger=new Ledger(copy)){int[] repeated=ledger.importData(backup);check(repeated[0]==0&&repeated[1]==5,"Repeated backup skips existing linked records");}balance(copy,"qa-a","130");balance(copy,"qa-b","70");size(copy,"bills",5);
      drainReminders();check(before.equals(fingerprint(target)),"Production bills and balances unchanged");return "PASS "+count+" actual SQLite checks; production fingerprint unchanged: "+before;
    }finally{drainReminders();context.clearDatabases();copy.clearDatabases();}
  }
}
