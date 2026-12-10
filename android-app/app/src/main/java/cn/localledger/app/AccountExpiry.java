package cn.localledger.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;

/** User-selected account expiry dates; display reminders do not imply OS notifications. */
final class AccountExpiry {
  private AccountExpiry() {}
  static void ensure(SQLiteDatabase db){db.execSQL("CREATE TABLE IF NOT EXISTS account_expiry(account_id TEXT PRIMARY KEY,enabled INTEGER NOT NULL DEFAULT 0,due_date TEXT NOT NULL DEFAULT '')");}
  static ContentValues values(String id,boolean enabled,String date){
    if(id==null||id.trim().isEmpty())throw new IllegalArgumentException("账户标识无效");String value=date==null?"":date.trim();if(enabled&&value.isEmpty())throw new IllegalArgumentException("请选择到期日");
    if(!value.isEmpty())try{LocalDate parsed=LocalDate.parse(value);if(parsed.getYear()<1900||parsed.getYear()>2100)throw new IllegalArgumentException("到期年份须为 1900–2100");}catch(DateTimeParseException e){throw new IllegalArgumentException("到期日格式无效");}
    ContentValues out=new ContentValues();out.put("account_id",id);out.put("enabled",enabled?1:0);out.put("due_date",value);return out;
  }
  static Map<String,String> descriptions(SQLiteDatabase db){
    ensure(db);Map<String,String> out=new LinkedHashMap<>();LocalDate today=LocalDate.now();try(Cursor c=db.rawQuery("SELECT account_id,due_date FROM account_expiry WHERE enabled=1",null)){while(c.moveToNext())try{LocalDate due=LocalDate.parse(c.getString(1));long days=ChronoUnit.DAYS.between(today,due);String text=days<0?"已过期":days==0?"今天到期":"剩余 "+days+" 天";out.put(c.getString(0),due+" 到期 · "+text);}catch(Exception ignored){}}return out;
  }
  static void configure(Activity a,String id,Runnable changed){
    boolean active=false;String saved="";try(Ledger ledger=new Ledger(a)){SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);try(Cursor c=db.rawQuery("SELECT enabled,due_date FROM account_expiry WHERE account_id=?",new String[]{id})){if(c.moveToFirst()){active=c.getInt(0)!=0;saved=c.getString(1);}}}
    LocalDate initial;try{initial=saved.isEmpty()?LocalDate.now():LocalDate.parse(saved);}catch(Exception ignored){initial=LocalDate.now();}final LocalDate[] selected={initial};int pad=Math.round(20*a.getResources().getDisplayMetrics().density);LinearLayout form=new LinearLayout(a);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(pad,0,pad,0);CheckBox enabled=new CheckBox(a);enabled.setText("显示到期提醒");enabled.setChecked(active);form.addView(enabled);TextView date=new TextView(a);date.setTextSize(16);date.setPadding(0,pad,0,pad);date.setText(selected[0].toString()+"  ›");date.setOnClickListener(v->new DatePickerDialog(a,(picker,y,m,d)->{selected[0]=LocalDate.of(y,m+1,d);date.setText(selected[0].toString()+"  ›");},selected[0].getYear(),selected[0].getMonthValue()-1,selected[0].getDayOfMonth()).show());form.addView(date);
    LinearLayout adjustments=new LinearLayout(a);String[] captions={"减1年","加1年","减1个月","加1个月"};for(int i=0;i<captions.length;i++){final int action=i;TextView button=new TextView(a);button.setText(captions[i]);button.setGravity(android.view.Gravity.CENTER);button.setPadding(0,pad/2,0,pad/2);adjustments.addView(button,new LinearLayout.LayoutParams(0,-2,1));button.setOnClickListener(v->{try{LocalDate next=action==0?selected[0].minusYears(1):action==1?selected[0].plusYears(1):action==2?selected[0].minusMonths(1):selected[0].plusMonths(1);if(next.getYear()<1900||next.getYear()>2100)throw new IllegalArgumentException();selected[0]=next;date.setText(next.toString()+"  ›");}catch(Exception e){Toast.makeText(a,"日期超出范围",Toast.LENGTH_SHORT).show();}});}form.addView(adjustments);TextView hint=new TextView(a);hint.setText("在账户页显示剩余天数；此设置不会发送系统通知。");form.addView(hint);
    new MaterialAlertDialogBuilder(a).setTitle("到期提醒").setView(form).setNegativeButton("取消",null).setPositiveButton("保存",(dialog,which)->{try(Ledger ledger=new Ledger(a)){SQLiteDatabase db=ledger.getWritableDatabase();ensure(db);db.beginTransaction();try{try(Cursor c=db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?",new String[]{id})){if(!c.moveToFirst())throw new IllegalStateException("账户不存在");}ContentValues v=values(id,enabled.isChecked(),selected[0].toString());if(db.insertWithOnConflict("account_expiry",null,v,SQLiteDatabase.CONFLICT_REPLACE)==-1)throw new IllegalStateException("保存失败");db.setTransactionSuccessful();}finally{db.endTransaction();}}catch(Exception e){Toast.makeText(a,"保存失败："+e.getMessage(),Toast.LENGTH_LONG).show();return;}try{changed.run();}catch(Exception e){Toast.makeText(a,"已保存，页面刷新失败",Toast.LENGTH_LONG).show();}}).show();
  }
}
