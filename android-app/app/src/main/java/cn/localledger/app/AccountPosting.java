package cn.localledger.app;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONException;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/** Applies explicit versioned account postings in the caller's database transaction. */
final class AccountPosting {
  private AccountPosting() {}
  static boolean linked(JSONObject bill){return bill!=null&&bill.has("accountPostingVersion");}
  static java.util.List<String> accountIds(JSONObject bill) throws JSONException {
    java.util.ArrayList<String> ids=new java.util.ArrayList<>();if(!linked(bill))return ids;int version=bill.optInt("accountPostingVersion",-1);
    if(version==1){String id=bill.optString("accountId","").trim();if(id.isEmpty())throw new JSONException("账户记账缺少账户标识");ids.add(id);}
    else if(version==2||version==3){String from=bill.optString("fromAccountId","").trim(),to=bill.optString("toAccountId","").trim();if(from.isEmpty()||to.isEmpty()||from.equals(to))throw new JSONException("账户互转需要两个不同账户");ids.add(from);ids.add(to);}
    else throw new JSONException("不支持的账户记账版本");return ids;
  }
  static String accountId(JSONObject bill) throws JSONException {java.util.List<String> ids=accountIds(bill);if(ids.size()!=1)throw new JSONException("记录不是单账户账单");return ids.get(0);}
  static BigDecimal delta(JSONObject bill) throws JSONException {
    if(!linked(bill))return BigDecimal.ZERO;if(bill.optInt("accountPostingVersion",-1)!=1)throw new JSONException("账户互转包含两个账户变动");
    String direction=bill.optString("transactionType");if(!direction.equals("income")&&!direction.equals("expenses"))throw new JSONException("账户记账方向无效");
    try{BigDecimal amount=MoneyValues.parse(bill.getString("amount"),false);return direction.equals("expenses")?amount.negate():amount;}catch(IllegalArgumentException e){throw new JSONException("账户记账金额无效");}
  }
  private static Map<String,BigDecimal> effects(JSONObject bill) throws JSONException {
    Map<String,BigDecimal> result=new LinkedHashMap<>();if(!linked(bill))return result;java.util.List<String> ids=accountIds(bill);
    if(bill.optInt("accountPostingVersion",-1)==1){result.put(ids.get(0),delta(bill));return result;}
    boolean repayment=bill.optInt("accountPostingVersion",-1)==3;
    if(!"transfer".equals(bill.optString("transactionType"))||!(repayment?"credit_repayment":"account_transfer").equals(bill.optString("transferKind"))||!"CNY".equals(bill.optString("currency"))||bill.has("transferFee")||bill.has("transferSubsidy")||bill.has("amountReceived")||bill.has("fee")||bill.has("subsidy")||bill.has("exchangeRate")||bill.has("destinationAmount"))throw new JSONException("仅支持人民币同额无手续费账户互转");
    try{BigDecimal amount=MoneyValues.parse(bill.getString("amount"),false);if(amount.signum()<=0)throw new NumberFormatException();result.put(ids.get(0),amount.negate());result.put(ids.get(1),amount);return result;}catch(IllegalArgumentException e){throw new JSONException("账户互转金额无效");}
  }
  private static String normalizeCurrency(String raw) {
    String clean = raw == null ? "" : raw.trim().toUpperCase(java.util.Locale.US);
    return clean.isEmpty() ? "CNY" : clean;
  }
  private static boolean tableExists(SQLiteDatabase db, String name) {
    try (Cursor c = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", new String[]{name})) {
      return c.moveToFirst();
    }
  }
  static void validate(JSONObject bill) throws JSONException {effects(bill);}
  static void validateTransferAccounts(SQLiteDatabase db,JSONObject bill) throws JSONException {
    if(!linked(bill))return;
    int version=bill.optInt("accountPostingVersion",-1);
    if(version==1){
      effects(bill);
      String id=accountIds(bill).get(0);
      String billRaw=bill.isNull("currency")?"":bill.optString("currency","");
      String billCurrency=normalizeCurrency(billRaw);
      if(!db.isReadOnly())AccountProfiles.ensure(db);
      boolean hasProfiles=tableExists(db,"account_profiles");
      String sql=hasProfiles
          ?"SELECT a.id,p.currency FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?"
          :"SELECT id,'' FROM asset_accounts WHERE id=?";
      try(Cursor c=db.rawQuery(sql,new String[]{id})){
        if(!c.moveToFirst())throw new JSONException("关联账户不存在");
        String accountCurrency=normalizeCurrency(c.isNull(1)?"":c.getString(1));
        if(!billCurrency.equals(accountCurrency)){
          throw new JSONException("账单币种（"+billCurrency+"）与账户币种（"+accountCurrency+"）不一致，不能直接按 1:1 记入账户");
        }
      }
      return;
    }
    effects(bill);int side=0;for(String id:accountIds(bill)){try(Cursor c=db.rawQuery("SELECT a.id,p.currency,p.account_type FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",new String[]{id})){if(!c.moveToFirst())throw new JSONException("转账账户不存在");String expected=version==3&&side==1?"credit":"normal";if(!"CNY".equals(c.getString(1))||!expected.equals(c.getString(2)))throw new JSONException(version==3?"信用还款需要人民币普通付款账户和信用收款账户":"仅支持已明确设置为人民币的普通账户互转");}side++;}
  }
  static String removalMessage(JSONObject bill){
    if(!linked(bill))return "";try{if(bill.optInt("accountPostingVersion",-1)==2||bill.optInt("accountPostingVersion",-1)==3){effects(bill);return "\n转出账户余额将增加，转入账户余额将减少相同金额。";}BigDecimal reversal=delta(bill).negate();if(reversal.signum()==0)return "";return "\n关联账户余额将"+(reversal.signum()>0?"增加":"减少")+" ¥"+reversal.abs().toPlainString()+"。";}catch(JSONException e){return "\n账户关联数据异常，删除可能无法完成。";}
  }
  static Map<String,BigDecimal> applyChange(SQLiteDatabase db,JSONObject before,JSONObject after) throws JSONException {
    if(!db.inTransaction())throw new IllegalStateException("账户变动必须在数据库事务中执行");
    Map<String,BigDecimal> changes=new LinkedHashMap<>();
    validateTransferAccounts(db,before);validateTransferAccounts(db,after);
    for(Map.Entry<String,BigDecimal> entry:effects(before).entrySet())changes.put(entry.getKey(),entry.getValue().negate());
    for(Map.Entry<String,BigDecimal> entry:effects(after).entrySet()){BigDecimal prior=changes.get(entry.getKey());changes.put(entry.getKey(),(prior==null?BigDecimal.ZERO:prior).add(entry.getValue()));}
    for(Map.Entry<String,BigDecimal> entry:changes.entrySet()){
      if(entry.getValue().signum()==0)continue;
      String old;try(Cursor c=db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?",new String[]{entry.getKey()})){if(!c.moveToFirst())throw new JSONException("关联账户不存在");old=c.getString(0);}
      final BigDecimal next;try{BigDecimal previous=new BigDecimal(old);if(previous.scale()>2)throw new NumberFormatException();next=previous.add(entry.getValue());}catch(NumberFormatException e){throw new JSONException("账户余额无效");}
      ContentValues values=new ContentValues();values.put("balance",next.toPlainString());if(db.update("asset_accounts",values,"id=? AND balance=?",new String[]{entry.getKey(),old})!=1)throw new JSONException("账户余额已变化，请重试");
    }
    return changes;
  }
}
