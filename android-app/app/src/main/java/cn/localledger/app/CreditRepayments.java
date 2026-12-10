package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.text.InputType;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.json.JSONObject;

/** Explicit same-currency repayment records, distinct from ordinary account transfers. */
final class CreditRepayments {
  private CreditRepayments() {}
  private static final class Account {
    final String id,name,balance;
    Account(String id,String name,String balance){this.id=id;this.name=name;this.balance=balance;}
  }
  private static final class Preview {
    final Account from,to;final String fingerprint;final long anchor;
    Preview(Account from,Account to,String fingerprint,long anchor){this.from=from;this.to=to;this.fingerprint=fingerprint;this.anchor=anchor;}
  }
  private static String money(BigDecimal value){return value.setScale(2).toPlainString();}
  private static void notice(Activity activity,String message){Toast.makeText(activity,message==null?"操作未完成，请重试":message,Toast.LENGTH_LONG).show();}
  private static Account account(SQLiteDatabase db,String id,String expectedType){
    AccountProfiles.ensure(db);
    try(Cursor c=db.rawQuery("SELECT a.name,a.balance,p.account_type,p.currency FROM asset_accounts a JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",new String[]{id})){
      if(!c.moveToFirst()||!expectedType.equals(c.getString(2))||!"CNY".equals(c.getString(3)))throw new IllegalArgumentException("账户不存在，或账户类型／币种已变化");
      BigDecimal balance=new BigDecimal(c.getString(1));if(balance.scale()>2)throw new IllegalArgumentException("账户余额精度无效");
      return new Account(id,c.getString(0),c.getString(1));
    }
  }
  private static CreditLedgerView.State credit(SQLiteDatabase db,String id)throws Exception{
    if(CreditPolicy.read(db,id)==null)throw new IllegalStateException("请先确认信用账户的期初和账期规则");
    CreditLedgerView.State state=CreditLedgerView.load(db,id);
    if(state.result==null||!state.pending.isEmpty())throw new IllegalStateException("信用账期仍有待核对记录，请先在信用账期页面处理");
    return state;
  }
  private static void hashPart(MessageDigest digest,String value){byte[] bytes=value.getBytes(StandardCharsets.UTF_8);digest.update((bytes.length+":").getBytes(StandardCharsets.UTF_8));digest.update(bytes);}
  /** Full stored versions protect the confirmed allocation from concurrent edits even at net-zero balance. */
  private static String fingerprint(SQLiteDatabase db,String id)throws Exception{
    MessageDigest digest=MessageDigest.getInstance("SHA-256");
    hashPart(digest,CreditPolicy.read(db,id).toString());
    try(Cursor c=db.rawQuery("SELECT anchor_at,billed_unpaid,unbilled,overpayment,balance_snapshot,bills_snapshot FROM credit_opening_anchors WHERE account_id=?",new String[]{id})){
      if(!c.moveToFirst())throw new IllegalStateException("信用期初记录缺失");for(int i=0;i<c.getColumnCount();i++)hashPart(digest,c.getString(i));
    }
    try(Cursor c=db.rawQuery("SELECT id,raw FROM bills ORDER BY id",null)){
      while(c.moveToNext()){
        JSONObject bill=new JSONObject(c.getString(1));
        if(id.equals(bill.optString("accountId"))||id.equals(bill.optString("fromAccountId"))||id.equals(bill.optString("toAccountId"))){hashPart(digest,c.getString(0));hashPart(digest,c.getString(1));}
      }
    }
    StringBuilder hex=new StringBuilder();for(byte value:digest.digest())hex.append(String.format(Locale.ROOT,"%02x",value&255));return hex.toString();
  }
  private static Preview preview(Activity activity,String fromId,String creditId)throws Exception{
    try(Ledger ledger=new Ledger(activity)){
      SQLiteDatabase db=ledger.getWritableDatabase();db.beginTransaction();try{
        Account from=account(db,fromId,"normal"),to=account(db,creditId,"credit");CreditLedgerView.State state=credit(db,creditId);
        Preview result=new Preview(from,to,fingerprint(db,creditId),state.policy.getLong("anchor_at"));db.setTransactionSuccessful();return result;
      }finally{db.endTransaction();}
    }
  }
  private static EditText field(Activity activity,LinearLayout form,String title,String value,int inputType){
    TextView label=new TextView(activity);label.setText(title);form.addView(label);EditText input=new EditText(activity);input.setSingleLine(true);input.setInputType(inputType);input.setText(value);form.addView(input);return input;
  }
  static void create(Activity activity,String creditId,Runnable changed){
    final List<String> ids=new ArrayList<>(),names=new ArrayList<>();
    try(Ledger ledger=new Ledger(activity)){
      SQLiteDatabase db=ledger.getWritableDatabase();account(db,creditId,"credit");credit(db,creditId);
      try(Cursor c=db.rawQuery("SELECT a.id,a.name FROM asset_accounts a JOIN account_profiles p ON p.account_id=a.id WHERE p.account_type='normal' AND p.currency='CNY' ORDER BY a.sort_order,a.rowid",null)){
        while(c.moveToNext())if(!creditId.equals(c.getString(0))){ids.add(c.getString(0));names.add(c.getString(1));}
      }
    }catch(Exception error){notice(activity,error.getMessage());return;}
    if(ids.isEmpty()){new MaterialAlertDialogBuilder(activity).setTitle("记录信用还款").setMessage("请先新增或明确设置一个人民币普通付款账户。").setPositiveButton("关闭",null).show();return;}
    int pad=Math.round(20*activity.getResources().getDisplayMetrics().density);LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(pad,0,pad,0);
    TextView fromTitle=new TextView(activity);fromTitle.setText("付款账户");form.addView(fromTitle);Spinner from=new Spinner(activity);from.setAdapter(new ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,names));form.addView(from);
    EditText amount=field(activity,form,"还款金额（元）","",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
    final long defaultTime=System.currentTimeMillis();String originalTime=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA).format(new Date(defaultTime));
    EditText when=field(activity,form,"还款记录时间（本机时区，yyyy-MM-dd HH:mm）",originalTime,InputType.TYPE_CLASS_TEXT);
    EditText remark=field(activity,form,"备注（可选）","",InputType.TYPE_CLASS_TEXT);
    TextView hint=new TextView(activity);hint.setText("仅记录你已经完成的同额人民币还款，不向银行发起扣款。还款本金不计收入或支出；信用入款按已确认规则优先抵最早已出账欠款，再抵本期待出账，剩余计溢缴款。");form.addView(hint);
    ScrollView scroll=new ScrollView(activity);scroll.addView(form);
    androidx.appcompat.app.AlertDialog editor=new MaterialAlertDialogBuilder(activity).setTitle("记录信用还款").setView(scroll).setNegativeButton("取消",null).setPositiveButton("核对",null).create();
    editor.setOnShowListener(v->editor.getButton(-1).setOnClickListener(w->{try{
      int selected=from.getSelectedItemPosition();if(selected<0||selected>=ids.size())throw new IllegalArgumentException("请选择付款账户");
      BigDecimal value=BudgetStore.money(amount.getText().toString());if(value.signum()<=0||value.compareTo(new BigDecimal("9999999999999.99"))>0)throw new IllegalArgumentException("请输入有效的正金额，最多两位小数");
      String inputTime=when.getText().toString().trim();SimpleDateFormat format=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA);format.setLenient(false);ParsePosition position=new ParsePosition(0);Date parsed=format.parse(inputTime,position);if(parsed==null||position.getIndex()!=inputTime.length())throw new IllegalArgumentException("时间格式无效");
      final long at=inputTime.equals(originalTime)?defaultTime:parsed.getTime();if(at<=0||at>System.currentTimeMillis())throw new IllegalArgumentException("还款时间须为已发生的有效时间");
      final String note=remark.getText().toString().trim();if(note.length()>500)throw new IllegalArgumentException("备注最多 500 字");
      Preview reviewed=preview(activity,ids.get(selected),creditId);if(at<=reviewed.anchor)throw new IllegalArgumentException("还款时间须晚于已确认的期初记录，历史还款请先核对期初");BigDecimal fromBefore=new BigDecimal(reviewed.from.balance),toBefore=new BigDecimal(reviewed.to.balance),fromAfter=fromBefore.subtract(value),toAfter=toBefore.add(value);
      String warning=fromAfter.signum()<0?"\n付款账户记录后为负余额，请确认这符合你的实际账目。":"";
      new MaterialAlertDialogBuilder(activity).setTitle("确认记录这笔还款？").setMessage(reviewed.from.name+"：¥"+money(fromBefore)+" → ¥"+money(fromAfter)+"\n"+reviewed.to.name+"：¥"+money(toBefore)+" → ¥"+money(toAfter)+"\n信用账户负数表示欠款、正数表示溢缴。"+warning+"\n本金不计收支；将按已确认的最早欠款、本期、溢缴顺序分配。")
        .setNegativeButton("返回核对",null).setPositiveButton("确认保存",(confirm,which)->save(activity,editor,reviewed,value,at,note,changed)).show();
    }catch(Exception error){notice(activity,error.getMessage());}}));editor.show();
  }
  private static void save(Activity activity,androidx.appcompat.app.AlertDialog editor,Preview reviewed,BigDecimal value,long at,String note,Runnable changed){
    try(Ledger ledger=new Ledger(activity)){
      SQLiteDatabase db=ledger.getWritableDatabase();Map<String,BigDecimal> changes;db.beginTransaction();try{
        Account currentFrom=account(db,reviewed.from.id,"normal"),currentTo=account(db,reviewed.to.id,"credit");credit(db,currentTo.id);
        if(!currentFrom.balance.equals(reviewed.from.balance)||!currentTo.balance.equals(reviewed.to.balance)||!fingerprint(db,currentTo.id).equals(reviewed.fingerprint))throw new IllegalStateException("账户余额或信用账期已变化，请重新核对");
        if(at<=reviewed.anchor||at>System.currentTimeMillis())throw new IllegalArgumentException("还款时间须晚于期初且不晚于当前时间");
        JSONObject bill=new JSONObject();String id=UUID.randomUUID().toString();bill.put("billId",id);bill.put("transactionTime",at);bill.put("transactionType","transfer");bill.put("transferKind","credit_repayment");bill.put("accountPostingVersion",3);bill.put("currency","CNY");bill.put("fromAccountId",currentFrom.id);bill.put("toAccountId",currentTo.id);bill.put("amount",value.toPlainString());bill.put("category","transfer");bill.put("type","credit_repayment");bill.put("merchant_name",currentTo.name+"信用还款");bill.put("remarks",note);bill.put("isDuplicate",false);Ledger.validateBill(bill);
        ContentValues row=new ContentValues();row.put("id",id);row.put("transaction_time",at);row.put("raw",bill.toString());db.insertOrThrow("bills",null,row);changes=AccountPosting.applyChange(db,null,bill);
        CreditLedgerView.State after=credit(db,currentTo.id);if(after.actualBalance.compareTo(new BigDecimal(currentTo.balance).add(value))!=0)throw new IllegalStateException("还款后的信用余额校验未通过");
        db.setTransactionSuccessful();
      }finally{db.endTransaction();}
      AccountBalanceAlert.changedAfterCommit(activity,db,changes);CreditDueReminders.requestCheck(activity);
    }catch(Exception error){notice(activity,"保存失败："+error.getMessage());return;}
    editor.dismiss();try{changed.run();}catch(Exception error){notice(activity,"还款记录已保存，页面刷新失败");}
  }
  static String accountName(Activity activity,String id){try(Ledger ledger=new Ledger(activity);Cursor c=ledger.getReadableDatabase().rawQuery("SELECT name FROM asset_accounts WHERE id=?",new String[]{id})){return c.moveToFirst()?c.getString(0):"原账户不存在或已回收";}catch(Exception error){return "账户资料暂不可读取";}}
}
