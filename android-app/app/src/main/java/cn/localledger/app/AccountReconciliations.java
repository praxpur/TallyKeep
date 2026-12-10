package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

/** Explicit balance reconciliation, stored separately from ordinary income and expenses. */
final class AccountReconciliations {
  private AccountReconciliations() {}
  static void ensure(SQLiteDatabase db){db.execSQL("CREATE TABLE IF NOT EXISTS account_reconciliations(id TEXT PRIMARY KEY,account_id TEXT NOT NULL,created_at INTEGER NOT NULL,before_balance TEXT NOT NULL,after_balance TEXT NOT NULL,difference TEXT NOT NULL)");}
  static BigDecimal reconcile(Context context,String id,String expected,BigDecimal after) throws Exception {
    if(after==null||after.scale()>2)throw new IllegalArgumentException("余额最多两位小数");
    try(Ledger ledger=new Ledger(context)){SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);BigDecimal difference;db.beginTransaction();try{
      String current;try(Cursor c=db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?",new String[]{id})){if(!c.moveToFirst())throw new IllegalStateException("账户不存在");current=c.getString(0);}
      if(!current.equals(expected))throw new IllegalStateException("账户余额已变化，请重新核对");BigDecimal before=new BigDecimal(current);if(before.scale()>2)throw new IllegalStateException("原余额精度无效");difference=after.subtract(before);
      ContentValues values=new ContentValues();values.put("id",UUID.randomUUID().toString());values.put("account_id",id);values.put("created_at",System.currentTimeMillis());values.put("before_balance",before.toPlainString());values.put("after_balance",after.toPlainString());values.put("difference",difference.toPlainString());db.insertOrThrow("account_reconciliations",null,values);
      ContentValues balance=new ContentValues();balance.put("balance",after.toPlainString());if(db.update("asset_accounts",balance,"id=? AND balance=?",new String[]{id,current})!=1)throw new IllegalStateException("账户余额已变化，请重新核对");db.setTransactionSuccessful();
    }finally{db.endTransaction();}if(difference.signum()!=0)AccountBalanceAlert.changedAfterCommit(context,db,java.util.Collections.singletonMap(id,difference));CreditDueReminders.requestCheck(context);return difference;}
  }
  static void show(Activity activity,String id){
    ArrayList<String> entries=new ArrayList<>();try(Ledger ledger=new Ledger(activity)){SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);try(Cursor c=db.rawQuery("SELECT created_at,before_balance,after_balance,difference FROM account_reconciliations WHERE account_id=? ORDER BY created_at DESC,id",new String[]{id})){while(c.moveToNext()){String date=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA).format(new Date(c.getLong(0)));entries.add(date+"  "+c.getString(1)+" → "+c.getString(2)+"  差额 "+c.getString(3));}}}catch(Exception e){new MaterialAlertDialogBuilder(activity).setMessage("读取核对记录失败："+e.getMessage()).setPositiveButton("确定",null).show();return;}
    if(entries.isEmpty()){new MaterialAlertDialogBuilder(activity).setMessage("暂无核对记录。").setPositiveButton("确定",null).show();return;}new MaterialAlertDialogBuilder(activity).setTitle("核对记录").setItems(entries.toArray(new String[0]),(d,which)->{}).setPositiveButton("关闭",null).show();
  }
}
