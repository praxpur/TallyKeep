package cn.localledger.app;

import android.app.Activity;
import android.widget.Toast;
import org.json.JSONObject;

/** Refunds reverse cash direction while retaining an explicit original bill reference. */
public final class Refunds {
  private Refunds() {}
  public static void create(Activity a,JSONObject original,Runnable changed){
    try{RefundStore.Quote quote=RefundStore.quote(a,original.getString("billId"));if(quote.remaining.signum()<=0){Toast.makeText(a,"原账单已全额退款",Toast.LENGTH_LONG).show();return;}new RefundEditor(a,quote,changed).show();}
    catch(Exception e){Toast.makeText(a,"无法创建退款："+e.getMessage(),Toast.LENGTH_LONG).show();}
  }
  public static void edit(Activity a,JSONObject refund,Runnable changed){try{new RefundEditor(a,RefundStore.forEdit(a,refund.getString("billId")),changed).show();}catch(Exception e){Toast.makeText(a,"无法编辑退款："+e.getMessage(),Toast.LENGTH_LONG).show();}}
  public static void list(Activity a,Runnable changed){new RefundBrowser(a,"",changed).show();}
  public static void list(Activity a,JSONObject original,Runnable changed){new RefundBrowser(a,original.optString("billId"),changed).show();}
}
