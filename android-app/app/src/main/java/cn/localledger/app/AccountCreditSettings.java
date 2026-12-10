package cn.localledger.app;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONException;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.time.YearMonth;

/** Optional credit-account configuration; does not infer statement balances. */
final class AccountCreditSettings {
  private AccountCreditSettings() {}
  static synchronized void ensure(SQLiteDatabase db){
    db.execSQL("CREATE TABLE IF NOT EXISTS account_credit_settings(account_id TEXT PRIMARY KEY,credit_limit TEXT NOT NULL DEFAULT '',billing_day INTEGER NOT NULL DEFAULT 0,repay_mode TEXT NOT NULL DEFAULT 'fixed',repay_value INTEGER NOT NULL DEFAULT 0,expiry_month TEXT NOT NULL DEFAULT '',same_day_next INTEGER NOT NULL DEFAULT 1,credit_ranking INTEGER NOT NULL DEFAULT 1)");
    boolean hasSameDay=false,hasRanking=false;
    try(Cursor c=db.rawQuery("PRAGMA table_info(account_credit_settings)",null)){
      while(c.moveToNext()){
        String col=c.getString(1);
        if("same_day_next".equals(col))hasSameDay=true;
        else if("credit_ranking".equals(col))hasRanking=true;
      }
    }
    if(!hasSameDay)db.execSQL("ALTER TABLE account_credit_settings ADD COLUMN same_day_next INTEGER NOT NULL DEFAULT 1");
    if(!hasRanking)db.execSQL("ALTER TABLE account_credit_settings ADD COLUMN credit_ranking INTEGER NOT NULL DEFAULT 1");
  }
  static JSONObject read(SQLiteDatabase db,String id) throws JSONException {
    ensure(db);JSONObject out=new JSONObject();if(id==null)return out;
    try(Cursor c=db.rawQuery("SELECT credit_limit,billing_day,repay_mode,repay_value,expiry_month,same_day_next,credit_ranking FROM account_credit_settings WHERE account_id=?",new String[]{id})){
      if(c.moveToFirst()){
        out.put("credit_limit",c.getString(0));
        out.put("billing_day",c.getInt(1));
        out.put("repay_mode",c.getString(2));
        out.put("repay_value",c.getInt(3));
        out.put("expiry_month",c.getString(4));
        out.put("same_day_next",c.getInt(5)!=0);
        out.put("credit_ranking",c.getInt(6)!=0);
      }
    }
    return out;
  }
  static ContentValues values(String id,String limit,int billing,String mode,int repay,String expiry){
    return values(id,limit,billing,mode,repay,expiry,true,true);
  }
  static ContentValues values(String id,String limit,int billing,String mode,int repay,String expiry,boolean sameDayNext,boolean creditRanking){
    if(id==null||id.trim().isEmpty())throw new IllegalArgumentException("账户标识无效");String amount=limit==null?"":limit.trim();if(!amount.isEmpty()){BigDecimal value;try{value=MoneyValues.parse(amount,false);}catch(IllegalArgumentException e){throw new IllegalArgumentException("信用额度无效");}if(value.signum()<0||value.scale()>2)throw new IllegalArgumentException("信用额度须为非负数，最多两位小数");amount=value.toPlainString();}
    if(billing<0||billing>31)throw new IllegalArgumentException("账单日须为 1–31");if(!"fixed".equals(mode)&&!"offset".equals(mode))throw new IllegalArgumentException("还款日类型无效");if(repay<0||repay>(mode.equals("fixed")?31:60))throw new IllegalArgumentException(mode.equals("fixed")?"还款日须为 1–31":"还款间隔须为 1–60 天");String month=expiry==null?"":expiry.trim();if(!month.isEmpty())try{YearMonth.parse(month);}catch(Exception e){throw new IllegalArgumentException("到期月份格式应为 yyyy-MM");}
    ContentValues values=new ContentValues();values.put("account_id",id);values.put("credit_limit",amount);values.put("billing_day",billing);values.put("repay_mode",mode);values.put("repay_value",repay);values.put("expiry_month",month);values.put("same_day_next",sameDayNext?1:0);values.put("credit_ranking",creditRanking?1:0);return values;
  }
  static void save(SQLiteDatabase db,ContentValues values){if(!db.inTransaction())throw new IllegalStateException("账户资料必须在事务中保存");CreditPolicy.ensure(db);String account=values.getAsString("account_id");try(Cursor policy=db.rawQuery("SELECT 1 FROM credit_cycle_policies WHERE account_id=?",new String[]{account})){if(policy.moveToFirst())try(Cursor current=db.rawQuery("SELECT billing_day,repay_mode,repay_value FROM account_credit_settings WHERE account_id=?",new String[]{account})){if(current.moveToFirst())for(String field:new String[]{"billing_day","repay_mode","repay_value"})if(!java.util.Objects.equals(current.getString(current.getColumnIndexOrThrow(field)),values.getAsString(field)))throw new IllegalStateException("已有账期规则，不能通过账户资料修改历史规则");}}if(db.insertWithOnConflict("account_credit_settings",null,values,SQLiteDatabase.CONFLICT_REPLACE)==-1)throw new IllegalStateException("信用账户资料保存失败");}
}
