package cn.localledger.app;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.util.LinkedHashSet;

/** Balance thresholds apply to explicitly typed ordinary accounts. Call changed only after commit. */
final class AccountBalanceAlert {
  private static final String CHANNEL="account_balance_alerts";
  private AccountBalanceAlert() {}

  static void ensure(SQLiteDatabase db){
    db.execSQL("CREATE TABLE IF NOT EXISTS account_balance_alerts(account_id TEXT PRIMARY KEY,enabled INTEGER NOT NULL DEFAULT 0,direction TEXT NOT NULL DEFAULT 'below',threshold TEXT NOT NULL DEFAULT '0')");
  }
  static ContentValues values(String id,boolean enabled,String direction,String threshold){
    if(id==null||id.trim().isEmpty())throw new IllegalArgumentException("账户标识无效");
    if(!"below".equals(direction)&&!"above".equals(direction))throw new IllegalArgumentException("提醒类型无效");
    BigDecimal amount;
    try{amount=new BigDecimal(threshold.trim());if(amount.scale()>2||amount.abs().compareTo(new BigDecimal("9999999999999999.99"))>0)throw new NumberFormatException();}
    catch(Exception e){throw new IllegalArgumentException("请输入最多两位小数的有效金额");}
    ContentValues result=new ContentValues();result.put("account_id",id);result.put("enabled",enabled?1:0);result.put("direction",direction);result.put("threshold",amount.toPlainString());return result;
  }

  static void configure(Activity activity,String id,Runnable changed){
    boolean enabled=false;String direction="below",threshold="0",type="";
    try(Ledger ledger=new Ledger(activity)){
      SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);AccountProfiles.ensure(db);
      try(Cursor c=db.rawQuery("SELECT p.account_type FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",new String[]{id})){
        if(!c.moveToFirst())throw new IllegalStateException("账户不存在");type=c.isNull(0)?"":c.getString(0);
      }
      try(Cursor c=db.rawQuery("SELECT enabled,direction,threshold FROM account_balance_alerts WHERE account_id=?",new String[]{id})){
        if(c.moveToFirst()){enabled=c.getInt(0)==1;direction=c.getString(1);threshold=c.getString(2);}
      }
    }catch(Exception e){Toast.makeText(activity,"读取提醒失败："+e.getMessage(),Toast.LENGTH_LONG).show();return;}
    if("credit".equals(type)){CreditDueReminders.show(activity,id,changed);return;}if(!"normal".equals(type)){new MaterialAlertDialogBuilder(activity).setTitle("余额提醒").setMessage("请先在账户资料中明确设置账户类型。").setPositiveButton("知道了",null).show();return;}
    int pad=Math.round(20*activity.getResources().getDisplayMetrics().density);
    LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(pad,0,pad,0);
    CheckBox toggle=new CheckBox(activity);toggle.setText("开启余额提醒");toggle.setChecked(enabled);form.addView(toggle);
    TextView hint=new TextView(activity);hint.setText("账户余额发生变动后，高于或低于设定值时发送通知。");hint.setPadding(0,pad/2,0,pad/2);form.addView(hint);
    Spinner choice=new Spinner(activity);ArrayAdapter<String> adapter=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_item,new String[]{"低于","高于"});adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);choice.setAdapter(adapter);choice.setSelection("above".equals(direction)?1:0);form.addView(choice);
    EditText value=new EditText(activity);value.setSingleLine(true);value.setHint("设定金额");value.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL|android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);value.setText(threshold);form.addView(value);
    androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(activity).setTitle("余额提醒").setView(form).setNegativeButton("取消",null).setPositiveButton("保存",null).create();
    dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{
      try(Ledger ledger=new Ledger(activity)){
        SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);AccountProfiles.ensure(db);ContentValues settings=values(id,toggle.isChecked(),choice.getSelectedItemPosition()==0?"below":"above",value.getText().toString());db.beginTransaction();
        try{try(Cursor c=db.rawQuery("SELECT p.account_type FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",new String[]{id})){if(!c.moveToFirst()||!"normal".equals(c.getString(0)))throw new IllegalStateException("账户不存在或类型已变更");}
          if(db.insertWithOnConflict("account_balance_alerts",null,settings,SQLiteDatabase.CONFLICT_REPLACE)==-1)throw new IllegalStateException("保存失败");db.setTransactionSuccessful();
        }finally{db.endTransaction();}
      }catch(Exception e){Toast.makeText(activity,"保存失败："+e.getMessage(),Toast.LENGTH_LONG).show();return;}
      dialog.dismiss();try{changed.run();}catch(Exception e){Toast.makeText(activity,"已保存，页面刷新失败",Toast.LENGTH_LONG).show();}
      if(toggle.isChecked()&&Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(activity,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},4532);
      else if(toggle.isChecked()&&!NotificationManagerCompat.from(activity).areNotificationsEnabled())Toast.makeText(activity,"请在系统设置中开启通知，否则无法收到余额提醒",Toast.LENGTH_LONG).show();
    }));dialog.show();
  }

  static void changedAfterCommit(Context context,SQLiteDatabase db,java.util.Map<String,BigDecimal> changes){
    try{
      if(db.inTransaction())return;
      java.util.ArrayList<String> ids=new java.util.ArrayList<>();for(java.util.Map.Entry<String,BigDecimal> entry:changes.entrySet())if(entry.getValue().signum()!=0)ids.add(entry.getKey());
      if(!ids.isEmpty())changed(context,ids);
    }catch(Exception ignored){/* Never report committed financial changes as failed because notification delivery failed. */}
  }

  /** Must run after the balance transaction commits; pass only accounts whose balances changed. */
  static void changed(Context context,Iterable<String> accountIds){
    try(Ledger ledger=new Ledger(context)){
      SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);AccountProfiles.ensure(db);
      LinkedHashSet<String> uniqueIds=new LinkedHashSet<>();for(String accountId:accountIds)if(accountId!=null&&!accountId.isEmpty())uniqueIds.add(accountId);
      for(String id:uniqueIds){
        try(Cursor c=db.rawQuery("SELECT a.name,a.balance,p.account_type,r.direction,r.threshold FROM asset_accounts a JOIN account_profiles p ON p.account_id=a.id JOIN account_balance_alerts r ON r.account_id=a.id WHERE a.id=? AND r.enabled=1",new String[]{id})){
          if(!c.moveToFirst()||!"normal".equals(c.getString(2)))continue;
          BigDecimal balance=new BigDecimal(c.getString(1)),limit=new BigDecimal(c.getString(4));String direction=c.getString(3);int cmp=balance.compareTo(limit);
          if(("below".equals(direction)&&cmp<0)||("above".equals(direction)&&cmp>0))notifyAccount(context,id,c.getString(0),balance,limit,direction);
        }catch(Exception ignored){/* A failed reminder must never undo an already committed transaction. */}
      }
    }catch(Exception ignored){/* Reminder failures must not report a committed transaction as failed. */}
  }
  private static void notifyAccount(Context context,String id,String name,BigDecimal balance,BigDecimal limit,String direction){
    if(Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)return;
    NotificationManager manager=(NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE);if(manager==null)return;
    manager.createNotificationChannel(new NotificationChannel(CHANNEL,"账户余额提醒",NotificationManager.IMPORTANCE_DEFAULT));
    Intent intent=new Intent(context,AssetsActivity.class);intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
    PendingIntent open=PendingIntent.getActivity(context,0,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    String message=name+"当前余额为 "+balance.toPlainString()+"，"+("below".equals(direction)?"低于":"高于")+"设定值 "+limit.toPlainString();
    android.app.Notification notification=new NotificationCompat.Builder(context,CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("余额提醒").setContentText(message).setStyle(new NotificationCompat.BigTextStyle().bigText(message)).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build();
    manager.notify("balance:"+id,0,notification);
  }
}
