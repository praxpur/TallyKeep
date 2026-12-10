package cn.localledger.app;
import android.database.Cursor;import android.database.sqlite.SQLiteDatabase;import java.math.BigDecimal;
/** Asset presentation includes only explicitly requested future installment reservations. */
final class AccountBalances {
 private AccountBalances(){}
 static void prepare(SQLiteDatabase db){AccountProfiles.ensure(db);CreditInstallmentStore.ensure(db);}
 static BigDecimal reserved(SQLiteDatabase db,String id){prepare(db);try(Cursor c=db.rawQuery("SELECT account_type,currency FROM account_profiles WHERE account_id=?",new String[]{id})){if(!c.moveToFirst()||!"credit".equals(c.getString(0))||!"CNY".equals(c.getString(1)))return BigDecimal.ZERO;}return CreditInstallmentStore.pendingReserved(db,id);}
 static BigDecimal effective(SQLiteDatabase db,String id,String raw){return MoneyValues.parse(raw,true).subtract(reserved(db,id));}
 /** Batch-computes pending installment reservations for all CNY credit accounts in two reads. */
 static java.util.Map<String,BigDecimal> reservedByAccount(SQLiteDatabase db){
  prepare(db);
  java.util.HashSet<String> cnyCredits=new java.util.HashSet<>();
  try(Cursor c=db.rawQuery("SELECT account_id FROM account_profiles WHERE account_type='credit' AND currency='CNY'",null)){
   while(c.moveToNext())cnyCredits.add(c.getString(0));
  }
  if(cnyCredits.isEmpty())return java.util.Collections.emptyMap();
  java.util.Map<String,BigDecimal> out=new java.util.HashMap<>();
  try(Cursor c=db.rawQuery("SELECT p.account_id,p.definition,x.principal,x.fee FROM credit_installment_plans p JOIN credit_installment_periods x ON p.id=x.plan_id WHERE x.status='pending' AND NOT EXISTS(SELECT 1 FROM credit_installment_archives a WHERE a.plan_id=p.id AND a.restored_at=0)",null)){
   while(c.moveToNext()){
    String accountId=c.getString(0);
    if(!cnyCredits.contains(accountId))continue;
    try{
     org.json.JSONObject def=new org.json.JSONObject(c.getString(1));
     BigDecimal add=BigDecimal.ZERO;
     if(def.getBoolean("includePrincipal"))add=add.add(MoneyValues.parse(c.getString(2),false));
     if(def.getBoolean("includeFee"))add=add.add(MoneyValues.parse(c.getString(3),false));
     if(add.signum()!=0){BigDecimal prev=out.get(accountId);out.put(accountId,prev==null?add:prev.add(add));}
    }catch(org.json.JSONException e){throw new IllegalStateException("分期占额数据无效",e);}
   }
  }
  return out;
 }
}
