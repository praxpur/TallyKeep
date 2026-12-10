package cn.localledger.app;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.*;

/** Separate remembered accounts for expense refunds and returned income. */
final class RefundPreferences {
  private static final String KEY="refund_preferences";
  private static final String[] DIRECTIONS={"expenses","income"};
  private RefundPreferences(){}
  static boolean locked(Context context,String direction){return context.getSharedPreferences(KEY,0).getBoolean(direction+"_locked",false);}
  static String account(Context context,String direction,String original){return locked(context,direction)?context.getSharedPreferences(KEY,0).getString(direction+"_account",""):original;}
  static void save(Context context,String direction,boolean locked,String account){context.getSharedPreferences(KEY,0).edit().putBoolean(direction+"_locked",locked).putString(direction+"_account",locked?account:"").apply();}
  static void validateBackup(JSONObject root)throws JSONException{
    if(!root.has(KEY))return;JSONObject data=root.optJSONObject(KEY);if(data==null)throw new JSONException("退款账户偏好须为对象");
    for(String direction:DIRECTIONS){String lock=direction+"_locked",account=direction+"_account";
      if(data.has(lock)&&!(data.opt(lock) instanceof Boolean))throw new JSONException("退款账户锁定须为布尔值");
      if(data.has(account)&&!(data.opt(account) instanceof String))throw new JSONException("退款偏好账户标识无效");
      if(data.optBoolean(lock)&&data.optString(account).trim().isEmpty())throw new JSONException("锁定退款账户缺少账户标识");
    }
  }
  static void writeBackup(Context context,JSONObject root)throws JSONException{
    JSONObject data=new JSONObject();SharedPreferences prefs=context.getSharedPreferences(KEY,0);
    for(String direction:DIRECTIONS){data.put(direction+"_locked",locked(context,direction));data.put(direction+"_account",prefs.getString(direction+"_account",""));}root.put(KEY,data);
  }
  static void readBackup(Context context,JSONObject root){JSONObject data=root.optJSONObject(KEY);if(data==null)return;SharedPreferences prefs=context.getSharedPreferences(KEY,0);SharedPreferences.Editor edit=prefs.edit();
    for(String direction:DIRECTIONS)if(!prefs.contains(direction+"_locked")){edit.putBoolean(direction+"_locked",data.optBoolean(direction+"_locked"));edit.putString(direction+"_account",data.optString(direction+"_account",""));}edit.apply();
  }
}
