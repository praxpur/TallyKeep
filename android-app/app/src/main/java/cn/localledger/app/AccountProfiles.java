package cn.localledger.app;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONException;
import org.json.JSONObject;

/** Account type is independent of its user-defined display group. */
final class AccountProfiles {
  private AccountProfiles() {}
  static synchronized void ensure(SQLiteDatabase db){
    db.execSQL("CREATE TABLE IF NOT EXISTS account_profiles(account_id TEXT PRIMARY KEY,account_type TEXT NOT NULL,remark TEXT NOT NULL DEFAULT '',currency TEXT NOT NULL DEFAULT '',include_in_net INTEGER NOT NULL DEFAULT 1,hidden INTEGER NOT NULL DEFAULT 0,auto_hide_zero INTEGER NOT NULL DEFAULT 0,card_number TEXT NOT NULL DEFAULT '')");
    boolean hasCurrency=false,hasInclude=false,hasHidden=false,hasAutoHide=false,hasCard=false;
    try(Cursor c=db.rawQuery("PRAGMA table_info(account_profiles)",null)){
      while(c.moveToNext()){
        String col=c.getString(1);
        if("currency".equals(col))hasCurrency=true;
        else if("include_in_net".equals(col))hasInclude=true;
        else if("hidden".equals(col))hasHidden=true;
        else if("auto_hide_zero".equals(col))hasAutoHide=true;
        else if("card_number".equals(col))hasCard=true;
      }
    }
    if(!hasCurrency)db.execSQL("ALTER TABLE account_profiles ADD COLUMN currency TEXT NOT NULL DEFAULT ''");
    if(!hasInclude)db.execSQL("ALTER TABLE account_profiles ADD COLUMN include_in_net INTEGER NOT NULL DEFAULT 1");
    if(!hasHidden)db.execSQL("ALTER TABLE account_profiles ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0");
    if(!hasAutoHide)db.execSQL("ALTER TABLE account_profiles ADD COLUMN auto_hide_zero INTEGER NOT NULL DEFAULT 0");
    if(!hasCard)db.execSQL("ALTER TABLE account_profiles ADD COLUMN card_number TEXT NOT NULL DEFAULT ''");
  }
  static JSONObject read(SQLiteDatabase db,String id) throws JSONException {
    ensure(db);JSONObject data=new JSONObject();if(id==null)return data;
    try(Cursor c=db.rawQuery("SELECT account_type,remark,currency,include_in_net,hidden,auto_hide_zero,card_number FROM account_profiles WHERE account_id=?",new String[]{id})){
      if(c.moveToFirst()){
        data.put("account_type",c.getString(0));
        data.put("remark",c.getString(1));
        data.put("currency",c.getString(2));
        data.put("include_in_net",c.getInt(3)!=0);
        data.put("hidden",c.getInt(4)!=0);
        data.put("auto_hide_zero",c.getInt(5)!=0);
        data.put("card_number",c.getString(6));
      }
    }
    return data;
  }
  static ContentValues values(String id,String type,String remark,String currency){
    return values(id,type,remark,currency,true,false,false,"");
  }
  static ContentValues values(String id,String type,String remark,String currency,boolean includeInNet,boolean hidden,boolean autoHideZero,String cardNumber){
    if(id==null||id.trim().isEmpty())throw new IllegalArgumentException("账户标识无效");
    if(!"normal".equals(type)&&!"credit".equals(type))throw new IllegalArgumentException("账户类型无效");
    String note=remark==null?"":remark.trim();
    if(note.length()>300)throw new IllegalArgumentException("账户备注不能超过 300 字");
    String unit=currency==null?"":currency.trim();
    if(!unit.isEmpty()&&!unit.equals("CNY"))throw new IllegalArgumentException("当前仅支持人民币账户");
    String card=cardNumber==null?"":cardNumber.trim();
    if(card.length()>30)throw new IllegalArgumentException("卡号不能超过 30 字");
    ContentValues values=new ContentValues();
    values.put("account_id",id);
    values.put("account_type",type);
    values.put("remark",note);
    values.put("currency",unit);
    values.put("include_in_net",includeInNet?1:0);
    values.put("hidden",hidden?1:0);
    values.put("auto_hide_zero",autoHideZero?1:0);
    values.put("card_number",card);
    return values;
  }
  private static String normalizeCurrency(String raw){String clean=raw==null?"":raw.trim().toUpperCase(java.util.Locale.US);return clean.isEmpty()?"CNY":clean;}
  static void save(SQLiteDatabase db,ContentValues values){
    if(!db.inTransaction())throw new IllegalStateException("账户资料必须在事务中保存");
    String id=values.getAsString("account_id"),next=values.getAsString("currency"),nextType=values.getAsString("account_type"),previous="",previousType="";
    try(Cursor c=db.rawQuery("SELECT currency,account_type FROM account_profiles WHERE account_id=?",new String[]{id})){if(c.moveToFirst()){previous=c.getString(0);previousType=c.getString(1);}}
    CreditInstallmentStore.ensure(db);
    if(!previous.equals(next)||!previousType.equals(nextType))try(Cursor installment=db.rawQuery("SELECT 1 FROM credit_installment_plans WHERE account_id=? LIMIT 1",new String[]{id})){if(installment.moveToFirst())throw new IllegalStateException("已有信用分期记录，不能直接修改账户类型或币种");}
    AnnualFeeStore.ensure(db);
    if(!previous.equals(next)||!previousType.equals(nextType))try(Cursor fee=db.rawQuery("SELECT 1 FROM annual_fee_rules WHERE account_id=?",new String[]{id})){if(fee.moveToFirst())throw new IllegalStateException("已有年费规则，不能直接修改账户类型或币种");}
    CreditOpening.ensure(db);
    if(!previous.equals(next)||!previousType.equals(nextType))try(Cursor opening=db.rawQuery("SELECT 1 FROM credit_opening_anchors WHERE account_id=?",new String[]{id})){if(opening.moveToFirst())throw new IllegalStateException("已有信用期初记录，不能直接修改账户类型或币种");}
    if((!previous.equals(next)||(!previousType.isEmpty()&&!previousType.equals(nextType)))&&hasTransfer(db,id))throw new IllegalStateException("账户已有互转记录，不能直接修改币种或账户类型");
    if(!previousType.isEmpty()&&!previousType.equals(nextType)&&hasAccountBills(db,id))throw new IllegalStateException("账户已有关联账单，不能直接修改账户类型");
    if(!previous.isEmpty()&&!next.isEmpty()&&!normalizeCurrency(previous).equals(normalizeCurrency(next))&&hasAccountBills(db,id))throw new IllegalStateException("账户已有关联账单，不能直接修改币种");
    if(db.insertWithOnConflict("account_profiles",null,values,SQLiteDatabase.CONFLICT_REPLACE)==-1)throw new IllegalStateException("账户资料保存失败");
  }
  private static boolean hasTransfer(SQLiteDatabase db,String id){for(String table:new String[]{"bills","recycled_bills"}){boolean exists;try(Cursor c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",new String[]{table})){exists=c.moveToFirst();}if(!exists)continue;try(Cursor c=db.rawQuery("SELECT raw FROM "+table+" WHERE raw LIKE ?",new String[]{"%fromAccountId%"})){while(c.moveToNext())try{JSONObject bill=new JSONObject(c.getString(0));if("transfer".equals(bill.optString("transactionType"))&&(id.equals(bill.optString("fromAccountId"))||id.equals(bill.optString("toAccountId"))))return true;}catch(JSONException e){throw new IllegalStateException("存在无法解析的转账记录，不能修改币种");}}}return false;}
  private static boolean hasAccountBills(SQLiteDatabase db,String id){for(String table:new String[]{"bills","recycled_bills"}){boolean exists;try(Cursor c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",new String[]{table})){exists=c.moveToFirst();}if(!exists)continue;try(Cursor c=db.rawQuery("SELECT raw FROM "+table+" WHERE raw LIKE ?",new String[]{"%accountId%"})){while(c.moveToNext())try{JSONObject bill=new JSONObject(c.getString(0));if(id.equals(bill.optString("accountId")))return true;}catch(JSONException e){throw new IllegalStateException("存在无法解析的账单记录，不能修改账户类型");}}}return false;}
}
