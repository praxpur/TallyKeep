package cn.localledger.app;

import android.app.Activity;
import android.database.Cursor;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

/** Explicitly limited to same-amount CNY transfers between normal accounts. */
final class TransferDetails {
  private TransferDetails() {}
  static String account(Activity a,String id){try(Ledger ledger=new Ledger(a);Cursor c=ledger.getReadableDatabase().rawQuery("SELECT name FROM asset_accounts WHERE id=?",new String[]{id})){return c.moveToFirst()?c.getString(0):"账户不存在";}}
  static boolean matchesAccountNames(Activity activity,JSONObject bill,String query){if(!"transfer".equals(bill.optString("transactionType"))||query==null||query.isEmpty())return false;String needle=query.toLowerCase(Locale.ROOT);try(Ledger ledger=new Ledger(activity);Cursor c=ledger.getReadableDatabase().rawQuery("SELECT name FROM asset_accounts WHERE id=? OR id=?",new String[]{bill.optString("fromAccountId"),bill.optString("toAccountId")})){while(c.moveToNext())if(c.getString(0)!=null&&c.getString(0).toLowerCase(Locale.ROOT).contains(needle))return true;}return false;}
  static void edit(Activity a,JSONObject original,Runnable changed){
    ArrayList<String> ids=new ArrayList<>(),names=new ArrayList<>();try(Ledger ledger=new Ledger(a)){android.database.sqlite.SQLiteDatabase db=ledger.getWritableDatabase();AccountProfiles.ensure(db);try(Cursor c=db.rawQuery("SELECT a.id,a.name,a.account_group FROM asset_accounts a JOIN account_profiles p ON p.account_id=a.id WHERE p.account_type=? AND p.currency=? ORDER BY a.sort_order,a.rowid",new String[]{"normal","CNY"})){while(c.moveToNext()){ids.add(c.getString(0));names.add(c.getString(1)+" · "+c.getString(2));}}}
    int fromIndex=ids.indexOf(original.optString("fromAccountId")),toIndex=ids.indexOf(original.optString("toAccountId"));if(fromIndex<0||toIndex<0){Toast.makeText(a,"原账户不存在或币种不支持，无法编辑",Toast.LENGTH_LONG).show();return;}
    LinearLayout form=new LinearLayout(a);form.setOrientation(LinearLayout.VERTICAL);int pad=Math.round(20*a.getResources().getDisplayMetrics().density);form.setPadding(pad,0,pad,0);TextView fromLabel=new TextView(a);fromLabel.setText("转出账户");form.addView(fromLabel);Spinner from=new Spinner(a);from.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,names));from.setSelection(fromIndex);form.addView(from);TextView toLabel=new TextView(a);toLabel.setText("转入账户");form.addView(toLabel);Spinner to=new Spinner(a);to.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,names));to.setSelection(toIndex);form.addView(to);EditText amount=new EditText(a);amount.setSingleLine(true);amount.setHint("金额");amount.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);amount.setText(original.optString("amount"));form.addView(amount);String oldTime=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA).format(new Date(original.optLong("transactionTime")));EditText when=new EditText(a);when.setSingleLine(true);when.setHint("时间 yyyy-MM-dd HH:mm");when.setText(oldTime);form.addView(when);EditText remark=new EditText(a);remark.setSingleLine(true);remark.setHint("备注");remark.setText(original.optString("remarks"));form.addView(remark);
    androidx.appcompat.app.AlertDialog editor=new MaterialAlertDialogBuilder(a).setTitle("编辑账户互转").setView(form).setNegativeButton("取消",null).setPositiveButton("保存",null).create();editor.setOnShowListener(v->editor.getButton(-1).setOnClickListener(w->{try{int fromPos=from.getSelectedItemPosition(),toPos=to.getSelectedItemPosition();if(fromPos<0||toPos<0||fromPos==toPos)throw new IllegalArgumentException("请选择两个不同账户");BigDecimal n=new BigDecimal(amount.getText().toString().trim());if(n.signum()<=0||n.scale()>2)throw new IllegalArgumentException("金额须大于零且最多两位小数");String time=when.getText().toString().trim();SimpleDateFormat fmt=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA);fmt.setLenient(false);ParsePosition pos=new ParsePosition(0);Date parsed=fmt.parse(time,pos);if(parsed==null||pos.getIndex()!=time.length())throw new IllegalArgumentException("时间格式无效");JSONObject edited=new JSONObject(original.toString());edited.put("fromAccountId",ids.get(fromPos));edited.put("toAccountId",ids.get(toPos));edited.put("amount",n);edited.put("transactionTime",time.equals(oldTime)?original.getLong("transactionTime"):parsed.getTime());edited.put("remarks",remark.getText().toString().trim());new MaterialAlertDialogBuilder(a).setTitle("确认调整账户余额？").setMessage("撤销原记录：\n"+account(a,original.optString("fromAccountId"))+" +¥"+original.optString("amount")+"\n"+account(a,original.optString("toAccountId"))+" −¥"+original.optString("amount")+"\n\n应用新记录：\n"+account(a,ids.get(fromPos))+" −¥"+n.toPlainString()+"\n"+account(a,ids.get(toPos))+" +¥"+n.toPlainString()) .setNegativeButton("取消",null).setPositiveButton("确认保存",(confirm,which)->{try(Ledger ledger=new Ledger(a)){ledger.updateBill(edited,original);}catch(Exception ex){Toast.makeText(a,"保存失败："+ex.getMessage(),Toast.LENGTH_LONG).show();return;}editor.dismiss();try{changed.run();}catch(Exception ex){Toast.makeText(a,"转账已保存，请刷新页面",Toast.LENGTH_LONG).show();}}).show();}catch(Exception ex){Toast.makeText(a,"无法保存："+ex.getMessage(),Toast.LENGTH_LONG).show();}}));editor.show();
  }
}
