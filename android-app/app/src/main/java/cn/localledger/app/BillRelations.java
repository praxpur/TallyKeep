package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.text.InputType;
import android.widget.*;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import org.json.*;
import java.math.BigDecimal;
import java.util.*;

/** Splits one bill into two and manages explicit links between existing bills. */
public final class BillRelations {
  private BillRelations() {}
  private static JSONObject load(SQLiteDatabase db,String id) throws Exception {try(Cursor c=db.rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{id})){if(!c.moveToFirst())throw new IllegalStateException("账单不存在");return new JSONObject(c.getString(0));}}
  private static void write(SQLiteDatabase db,JSONObject bill) throws Exception {ContentValues v=new ContentValues();v.put("raw",bill.toString());if(db.update("bills",v,"id=?",new String[]{bill.getString("billId")})!=1)throw new IllegalStateException("账单不存在");}
  private static boolean has(JSONArray a,String id){if(a!=null)for(int i=0;i<a.length();i++)if(id.equals(a.optString(i)))return true;return false;}
  private static boolean hasTable(SQLiteDatabase db,String name){try(Cursor c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",new String[]{name})){return c.moveToFirst();}}
  private static void ensureNoReferences(SQLiteDatabase db,String id,JSONObject bill) throws Exception {
    if(!bill.optString("creditInstallmentId","").isEmpty())throw new IllegalArgumentException("信用分期明细不能单独拆分");
    if(bill.has("refundOf")||"transfer".equals(bill.optString("transactionType"))||"transfer".equals(bill.optString("type")))throw new IllegalArgumentException("退款单和转账单不能拆分");
    JSONArray links=bill.optJSONArray("linkedBills");if(links!=null&&links.length()>0)throw new IllegalArgumentException("请先解除关联后再拆分");
    BillRecycleBin.ensure(db);
    for(String table:new String[]{"bills","recycled_bills"}){
      if("recycled_bills".equals(table)&&!hasTable(db,table))continue;
      try(Cursor c=db.rawQuery("SELECT raw FROM "+table+" WHERE id<>?",new String[]{id})){while(c.moveToNext()){JSONObject other=new JSONObject(c.getString(0));if(id.equals(other.optString("refundOf")))throw new IllegalArgumentException("已有退款的账单不能拆分");if(has(other.optJSONArray("linkedBills"),id))throw new IllegalArgumentException("请先解除关联后再拆分");}}
    }
  }
  static String splitBill(SQLiteDatabase db,String billId,BigDecimal part) throws Exception {
    if(part==null||part.signum()<=0||part.scale()>2)throw new IllegalArgumentException("请输入大于零且最多两位小数的金额");
    MoneyValues.parse(part.toPlainString(),false);
    JSONObject current=load(db,billId);ensureNoReferences(db,current.getString("billId"),current);
    BigDecimal total=MoneyValues.parse(current.getString("amount"),false);BigDecimal rest=total.subtract(part);
    if(rest.signum()<=0)throw new IllegalArgumentException("第一笔金额须小于原金额");
    JSONObject second=new JSONObject(current.toString());
    String id=UUID.randomUUID().toString();
    second.put("billId",id);second.put("amount",rest.toPlainString());
    second.remove("recurringTaskId");second.remove("recurringPeriod");
    second.remove("installmentPlanId");second.remove("installmentPeriod");
    second.remove(BillExtras.KEY_PREFERENTIAL_AMOUNT);
    second.remove(BillExtras.KEY_HANDLING_FEE);
    second.remove(BillExtras.KEY_INTEREST);
    second.put("splitFromBillId",current.getString("billId"));second.put("type","split_bill");
    current.put("amount",part.toPlainString());write(db,current);
    ContentValues row=new ContentValues();row.put("id",id);row.put("transaction_time",second.getLong("transactionTime"));row.put("raw",second.toString());
    db.insertOrThrow("bills",null,row);
    return id;
  }
  public static void split(Activity a,JSONObject bill,Runnable changed){
    EditText first=new EditText(a);first.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);first.setHint("第一笔金额（原金额 ¥"+bill.optString("amount")+"）");
    androidx.appcompat.app.AlertDialog d=new MaterialAlertDialogBuilder(a).setTitle("拆分为两笔").setMessage("第二笔金额由原金额减去第一笔；两笔沿用原账单分类、时间和备注。已有退款或关联的账单须先解除关联。 ").setView(first).setNegativeButton("取消",null).setPositiveButton("拆分",null).create();
    d.setOnShowListener(v->d.getButton(-1).setOnClickListener(w->{try{BigDecimal part=MoneyValues.parse(first.getText().toString().trim(),false);if(part.signum()<=0)throw new IllegalArgumentException("请输入大于零且最多两位小数的金额");
      try(Ledger ledger=new Ledger(a)){SQLiteDatabase db=ledger.getWritableDatabase();db.beginTransaction();try{splitBill(db,bill.getString("billId"),part);db.setTransactionSuccessful();}finally{db.endTransaction();}}
      d.dismiss();changed.run();Toast.makeText(a,"拆分成功",Toast.LENGTH_SHORT).show();
    }catch(Exception e){Toast.makeText(a,"拆分失败："+e.getMessage(),Toast.LENGTH_LONG).show();}}));d.show();
  }
  public static void links(Activity a,JSONObject bill,Runnable changed){
    String id=bill.optString("billId");ArrayList<String> ids=new ArrayList<>(),names=new ArrayList<>();ArrayList<Boolean> selectedList=new ArrayList<>();
    try(Ledger ledger=new Ledger(a)){SQLiteDatabase db=ledger.getReadableDatabase();JSONObject current=load(db,id);String currentBookId=current.optString("bookId","").trim();JSONArray currentLinks=current.optJSONArray("linkedBills");try(Cursor c=db.rawQuery("SELECT id,raw FROM bills WHERE id<>? ORDER BY transaction_time DESC LIMIT 500",new String[]{id})){while(c.moveToNext()){JSONObject b=new JSONObject(c.getString(1));if(!BookStore.billMatchesBook(b,currentBookId))continue;ids.add(c.getString(0));selectedList.add(has(currentLinks,c.getString(0)));names.add((has(currentLinks,c.getString(0))?"✓ ":"")+new java.text.SimpleDateFormat("yyyy-MM-dd",Locale.CHINA).format(new Date(b.optLong("transactionTime")))+"  "+("income".equals(b.optString("transactionType"))?"收入 ":"支出 ")+"¥"+b.optString("amount")+"  "+b.optString("merchant_name"));}}}catch(Exception e){Toast.makeText(a,"读取失败："+e.getMessage(),Toast.LENGTH_LONG).show();return;}
    if(ids.isEmpty()){Toast.makeText(a,"没有其他账单可关联",Toast.LENGTH_SHORT).show();return;}boolean[] selected=new boolean[ids.size()];for(int i=0;i<ids.size();i++)selected[i]=selectedList.get(i);
    new MaterialAlertDialogBuilder(a).setTitle("关联账单（最近 500 条）").setMultiChoiceItems(names.toArray(new String[0]),selected,(d,i,checked)->selected[i]=checked).setNegativeButton("取消",null).setPositiveButton("保存",(d,w)->{try(Ledger ledger=new Ledger(a)){SQLiteDatabase db=ledger.getWritableDatabase();db.beginTransaction();try{JSONObject current=load(db,id);JSONArray existing=current.optJSONArray("linkedBills"),updated=new JSONArray();if(existing!=null)for(int k=0;k<existing.length();k++)if(!ids.contains(existing.optString(k)))updated.put(existing.getString(k));
      for(int i=0;i<ids.size();i++){String otherId=ids.get(i);JSONObject other=load(db,otherId);JSONArray old=other.optJSONArray("linkedBills"),next=new JSONArray();if(old!=null)for(int k=0;k<old.length();k++)if(!id.equals(old.optString(k)))next.put(old.getString(k));if(selected[i]){updated.put(otherId);next.put(id);}other.put("linkedBills",next);write(db,other);}current.put("linkedBills",updated);write(db,current);db.setTransactionSuccessful();}finally{db.endTransaction();}changed.run();Toast.makeText(a,"关联已保存",Toast.LENGTH_SHORT).show();}catch(Exception e){Toast.makeText(a,"关联失败："+e.getMessage(),Toast.LENGTH_LONG).show();}}).show();
  }
}
