package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.text.InputType;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.text.DateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** An explicitly reviewed opening snapshot. It never changes an account balance or calculates bank dues. */
final class CreditOpening {
  private static final BigDecimal MAX=new BigDecimal("9999999999999.99");
  private CreditOpening() {}

  static void ensure(SQLiteDatabase db){
    db.execSQL("CREATE TABLE IF NOT EXISTS credit_opening_anchors(account_id TEXT PRIMARY KEY,anchor_at INTEGER NOT NULL,billed_unpaid TEXT NOT NULL,unbilled TEXT NOT NULL,overpayment TEXT NOT NULL,balance_snapshot TEXT NOT NULL,bills_snapshot TEXT NOT NULL)");
  }

  private static BigDecimal money(String text,boolean signed){
    if(text==null||text.trim().isEmpty()||text.length()>40)throw new IllegalArgumentException("请填写金额");
    try{BigDecimal value=new BigDecimal(text.trim());if(value.scale()>2||value.abs().compareTo(MAX)>0||(!signed&&value.signum()<0))throw new NumberFormatException();return value.setScale(2);}
    catch(NumberFormatException e){throw new IllegalArgumentException(signed?"余额须为有效金额，最多两位小数":"分桶金额须为非负数，最多两位小数");}
  }

  private static boolean linked(JSONObject bill,String id){
    return id.equals(bill.optString("accountId",""))||id.equals(bill.optString("fromAccountId",""))||id.equals(bill.optString("toAccountId",""));
  }

  private static String requireAccount(SQLiteDatabase db,String id,boolean archived) throws Exception {
    if(id==null||id.trim().isEmpty())throw new IllegalArgumentException("账户标识无效");
    AccountProfiles.ensure(db);String balance=null;
    try(Cursor c=db.rawQuery("SELECT balance FROM asset_accounts WHERE id=?",new String[]{id})){if(c.moveToFirst())balance=c.getString(0);}
    if(balance==null&&archived){
      try(Cursor c=db.rawQuery("SELECT raw FROM recycled_accounts WHERE id=?",new String[]{id})){if(c.moveToFirst()){JSONObject account=new JSONObject(c.getString(0));if(!id.equals(account.optString("id")))throw new IllegalArgumentException("回收站账户标识无效");balance=account.getString("balance");}}
    }
    if(balance==null)throw new IllegalStateException("账户不存在");
    JSONObject profile=AccountProfiles.read(db,id);
    if(!"credit".equals(profile.optString("account_type"))||!"CNY".equals(profile.optString("currency")))throw new IllegalArgumentException("仅支持已明确设置为人民币的信用账户");
    money(balance,true);return balance;
  }

  /** A complete history snapshot, not a claim that any individual bill belongs to a bank statement. */
  private static JSONArray capture(SQLiteDatabase db,String id) throws Exception {
    JSONArray records=new JSONArray();Set<String> ids=new HashSet<>();
    for(String table:new String[]{"bills","recycled_bills"}){
      boolean exists;try(Cursor c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",new String[]{table})){exists=c.moveToFirst();}
      if(!exists)continue;
      try(Cursor c=db.rawQuery("SELECT id,raw FROM "+table+" ORDER BY id",null)){
        while(c.moveToNext()){
          JSONObject bill=new JSONObject(c.getString(1));if(!linked(bill,id))continue;
          String billId=c.getString(0);if(!billId.equals(bill.optString("billId"))||!ids.add(billId))throw new IllegalStateException("账单标识冲突，无法保存期初快照");
          records.put(new JSONObject().put("bill_id",billId).put("state",table.equals("bills")?"live":"recycled").put("raw",c.getString(1)));
        }
      }
    }
    return records;
  }

  private static ContentValues values(String id,long at,String billed,String unbilled,String overpayment,String balance,String raw) throws Exception {
    if(id==null||id.trim().isEmpty()||id.length()>200)throw new IllegalArgumentException("账户标识无效");
    if(at<=0||at>System.currentTimeMillis()+60000)throw new IllegalArgumentException("期初锚点时间无效");
    BigDecimal b=money(billed,false),u=money(unbilled,false),o=money(overpayment,false),total=money(balance,true);
    if(o.subtract(b).subtract(u).compareTo(total)!=0)throw new IllegalArgumentException("分桶合计与账户余额不一致；须满足余额＝溢缴款－已出账未还－本期未出账");
    JSONArray records=new JSONArray(raw);Set<String> seen=new HashSet<>();
    for(int i=0;i<records.length();i++){
      JSONObject item=records.getJSONObject(i);String billId=item.getString("bill_id"),state=item.getString("state");JSONObject bill=new JSONObject(item.getString("raw"));
      if(billId.isEmpty()||!seen.add(billId)||!billId.equals(bill.optString("billId"))||(!state.equals("live")&&!state.equals("recycled"))||!linked(bill,id))throw new IllegalArgumentException("期初账单快照的标识、状态或账户关联无效");
    }
    ContentValues out=new ContentValues();out.put("account_id",id);out.put("anchor_at",at);out.put("billed_unpaid",b.toPlainString());out.put("unbilled",u.toPlainString());out.put("overpayment",o.toPlainString());out.put("balance_snapshot",total.toPlainString());out.put("bills_snapshot",records.toString());return out;
  }

  private static JSONObject read(SQLiteDatabase db,String id) throws JSONException {
    ensure(db);try(Cursor c=db.rawQuery("SELECT account_id,anchor_at,billed_unpaid,unbilled,overpayment,balance_snapshot,bills_snapshot FROM credit_opening_anchors WHERE account_id=?",new String[]{id})){
      if(!c.moveToFirst())return null;JSONObject out=new JSONObject();for(int i=0;i<c.getColumnCount();i++)if(c.getColumnName(i).equals("anchor_at"))out.put(c.getColumnName(i),c.getLong(i));else out.put(c.getColumnName(i),c.getString(i));return out;
    }
  }

  static String summary(SQLiteDatabase db,String id) throws Exception {
    JSONObject anchor=read(db,id);if(anchor==null)return "尚未确认信用账户期初构成";
    return "期初确认于 "+DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(new Date(anchor.getLong("anchor_at")))
        +"\n已出账未还 ¥"+anchor.getString("billed_unpaid")+" · 本期未出账 ¥"+anchor.getString("unbilled")+" · 溢缴款 ¥"+anchor.getString("overpayment")
        +"\n这是确认时的期初记录，不是当前银行应还金额。";
  }

  private static TextView label(Activity activity,String value){TextView text=new TextView(activity);text.setText(value);text.setTextSize(14);text.setPadding(0,8,0,8);return text;}
  private static EditText field(Activity activity,LinearLayout form,String title){form.addView(label(activity,title));EditText value=new EditText(activity);value.setSingleLine(true);value.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);value.setText("0.00");form.addView(value);return value;}

  static void configure(Activity activity,String id,Runnable changed){
    final String expectedBalance;
    try(Ledger ledger=new Ledger(activity)){
      SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);JSONObject existing=read(db,id);
      if(existing!=null){showExisting(activity,existing);return;}
      expectedBalance=requireAccount(db,id,false);
    }catch(Exception e){Toast.makeText(activity,"读取信用期初失败："+e.getMessage(),Toast.LENGTH_LONG).show();return;}
    LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);int pad=Math.round(20*activity.getResources().getDisplayMetrics().density);form.setPadding(pad,0,pad,0);
    form.addView(label(activity,"当前账户余额 ¥"+moneyDisplay(expectedBalance)+"。负数表示欠款。请按银行账单填写以下期初构成；此操作不修改账户余额。"));
    EditText billed=field(activity,form,"已出账未还（元）"),unbilled=field(activity,form,"本期未出账（元）"),overpayment=field(activity,form,"溢缴款（元）");
    form.addView(label(activity,"分桶合计须与当前余额相等。只保存一次期初记录及已有明确关联账单的版本快照；没有账户归属的旧账单不会被自动分配。快照本身不证明某笔账单属于银行哪一期。"));
    ScrollView scroll=new ScrollView(activity);scroll.addView(form);
    androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(activity).setTitle("确认信用账户期初").setView(scroll).setNegativeButton("取消",null).setPositiveButton("核对",null).create();
    dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{
      final String b,u,o,snapshot;final long at=System.currentTimeMillis();
      try{
        b=money(billed.getText().toString(),false).toPlainString();u=money(unbilled.getText().toString(),false).toPlainString();o=money(overpayment.getText().toString(),false).toPlainString();
        try(Ledger ledger=new Ledger(activity)){SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);db.beginTransaction();try{if(read(db,id)!=null)throw new IllegalStateException("账户已有期初记录，请重新打开");String balance=requireAccount(db,id,false);if(!balance.equals(expectedBalance))throw new IllegalStateException("账户余额已变化，请重新打开核对");snapshot=capture(db,id).toString();values(id,at,b,u,o,balance,snapshot);db.setTransactionSuccessful();}finally{db.endTransaction();}}
      }catch(Exception e){Toast.makeText(activity,"核对未通过："+e.getMessage(),Toast.LENGTH_LONG).show();return;}
      try{
        new MaterialAlertDialogBuilder(activity).setTitle("保存这份期初记录？").setMessage("记录时刻："+DateFormat.getDateTimeInstance().format(new Date(at))+"\n账户余额 ¥"+moneyDisplay(expectedBalance)+"\n已出账未还 ¥"+b+"\n本期未出账 ¥"+u+"\n溢缴款 ¥"+o+"\n已有明确关联账单快照 "+new JSONArray(snapshot).length()+" 条\n保存后不可直接覆盖；它不是当前银行应还金额，也不会修改账户余额。")
          .setNegativeButton("返回核对",null).setPositiveButton("确认保存",(confirm,which)->{
            try(Ledger ledger=new Ledger(activity)){SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);db.beginTransaction();try{
              if(read(db,id)!=null)throw new IllegalStateException("已有期初记录，不能覆盖");String current=requireAccount(db,id,false);if(!current.equals(expectedBalance)||!capture(db,id).toString().equals(snapshot))throw new IllegalStateException("账户余额或关联账单已变化，请重新核对");
              db.insertOrThrow("credit_opening_anchors",null,values(id,at,b,u,o,current,snapshot));db.setTransactionSuccessful();
            }finally{db.endTransaction();}}
            catch(Exception e){Toast.makeText(activity,"保存失败："+e.getMessage(),Toast.LENGTH_LONG).show();return;}
            dialog.dismiss();try{changed.run();}catch(Exception e){Toast.makeText(activity,"已保存，页面刷新失败",Toast.LENGTH_LONG).show();}
          }).show();
      }catch(Exception e){Toast.makeText(activity,"无法显示核对结果："+e.getMessage(),Toast.LENGTH_LONG).show();}
    }));dialog.show();
  }

  private static String moneyDisplay(String value){try{return money(value,true).toPlainString();}catch(Exception e){return value;}}
  private static void showExisting(Activity activity,JSONObject anchor) throws Exception {
    String id=anchor.getString("account_id"),description;try(Ledger ledger=new Ledger(activity)){description=summary(ledger.getWritableDatabase(),id);}
    new MaterialAlertDialogBuilder(activity).setTitle("信用账户期初记录").setMessage(description+"\n当时账户余额 ¥"+anchor.getString("balance_snapshot")+"\n账单版本快照 "+new JSONArray(anchor.getString("bills_snapshot")).length()+" 条\n期初记录保留，后续账单变化不自动重写它。")
      .setPositiveButton("关闭",null).show();
  }

  static void writeBackup(SQLiteDatabase db,JSONObject root) throws JSONException {
    ensure(db);JSONArray anchors=new JSONArray();try(Cursor c=db.rawQuery("SELECT account_id FROM credit_opening_anchors ORDER BY account_id",null)){while(c.moveToNext())anchors.put(read(db,c.getString(0)));}root.put("credit_opening_anchors",anchors);
  }

  /** Caller must ensure before beginning its import transaction. Historical raw snapshots need not equal current bills. */
  static void readBackup(SQLiteDatabase db,JSONObject root) throws JSONException {
    readBackup(db,root,java.util.Collections.emptySet());
  }

  /** Only a newly imported account may receive a previously absent anchor during a merge restore. */
  static void readBackup(SQLiteDatabase db,JSONObject root,Set<String> newAccounts) throws JSONException {
    if(!db.inTransaction())throw new IllegalStateException("信用期初导入必须在事务中执行");
    if(!root.has("credit_opening_anchors"))return;
    if(!(root.opt("credit_opening_anchors") instanceof JSONArray))throw new JSONException("信用期初备份格式无效");
    JSONArray anchors=root.getJSONArray("credit_opening_anchors");Set<String> seen=new HashSet<>();
    try{for(int i=0;i<anchors.length();i++){
      JSONObject item=anchors.getJSONObject(i);String id=item.getString("account_id");if(!seen.add(id))throw new IllegalArgumentException("信用期初账户重复");
      requireAccount(db,id,true);ContentValues incoming=values(id,item.getLong("anchor_at"),item.getString("billed_unpaid"),item.getString("unbilled"),item.getString("overpayment"),item.getString("balance_snapshot"),item.getString("bills_snapshot"));
      JSONObject existing=read(db,id);if(existing!=null){for(String key:incoming.keySet())if(!incoming.getAsString(key).equals(existing.optString(key)))throw new IllegalArgumentException("账户已有不同的信用期初记录，不能覆盖");continue;}
      if(newAccounts==null||!newAccounts.contains(id))throw new IllegalArgumentException("新增信用期初涉及已有账户，不能自动合并历史锚点");
      db.insertOrThrow("credit_opening_anchors",null,incoming);
    }}catch(JSONException e){throw e;}catch(Exception e){throw new JSONException("信用期初导入失败："+e.getMessage());}
  }
}
