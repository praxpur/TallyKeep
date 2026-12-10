package cn.localledger.app;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.widget.TextView;
import org.json.JSONObject;

/** Non-exported, debug-only fixture activity launched by the device verification runner. */
public final class RefundDebugActivity extends Activity {
  @Override protected void attachBaseContext(Context base){super.attachBaseContext(new RefundIsolatedContext(base,"qa_refund_ui_"));}
  @Override protected void onCreate(Bundle state){AppearanceSettings.apply(this);super.onCreate(state);getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);TextView label=new TextView(this);label.setText("隔离退款界面验证");setContentView(label);
    try{
      try(Ledger ledger=new Ledger(this)){
        SQLiteDatabase db=ledger.getWritableDatabase();if(!new java.io.File(db.getPath()).getName().equals("qa_refund_ui_ledger.db"))throw new IllegalStateException("Debug fixture database isolation failed");boolean exists;try(Cursor c=db.rawQuery("SELECT 1 FROM bills WHERE id='qa-source'",null)){exists=c.moveToFirst();}
        if(!exists){AccountProfiles.ensure(db);for(String id:new String[]{"qa-a","qa-b"}){ContentValues account=new ContentValues();account.put("id",id);account.put("name",id.equals("qa-a")?"测试现金":"测试储蓄卡");account.put("account_group","现金");account.put("bank","");account.put("icon","");account.put("balance","1000.00");account.put("sort_order",0);db.insertOrThrow("asset_accounts",null,account);db.insertOrThrow("account_profiles",null,AccountProfiles.values(id,"normal","隔离界面样例","CNY"));}
          JSONObject bill=new JSONObject().put("billId","qa-source").put("transactionTime",System.currentTimeMillis()-3600000).put("transactionType","expenses").put("amount","128.00").put("currency","CNY").put("category","meals").put("merchant_name","隔离测试订单").put("remarks","此记录不在正式账本中").put("accountId","qa-a").put("accountPostingVersion",1);ledger.insertManualBill(bill);
          RefundStore.save(this,RefundStore.quote(this,"qa-source"),"qa-first-refund",new java.math.BigDecimal("20.00"),System.currentTimeMillis()-1800000,"qa-a","测试退款",true);
        }
      }
      String screen=getIntent().getStringExtra("screen");if("browser".equals(screen))new RefundBrowser(this,"qa-source",()->{}).show();else if("edit".equals(screen))new RefundEditor(this,RefundStore.forEdit(this,"qa-first-refund"),()->{}).show();else new RefundEditor(this,RefundStore.quote(this,"qa-source"),()->{}).show();
    }catch(Exception e){label.setText(android.util.Log.getStackTraceString(e));}
  }
}
