package cn.localledger.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.File;
import java.io.FileOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import org.json.JSONObject;

/** Drives real dialogs on the connected phone against the debug-only fixture database. */
final class RefundUiDeviceChecks {
  private final Instrumentation instrumentation;
  private final Context target;
  private UiAutomation ui;
  private Activity activity;
  private int checks;
  private final JSONObject report=new JSONObject();
  RefundUiDeviceChecks(Instrumentation instrumentation){this.instrumentation=instrumentation;target=instrumentation.getTargetContext();}
  private void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
  private AccessibilityNodeInfo find(String text,boolean byClass){
    AccessibilityNodeInfo root=ui.getRootInActiveWindow();if(root==null)return null;ArrayDeque<AccessibilityNodeInfo> queue=new ArrayDeque<>();queue.add(root);int visited=0;
    while(!queue.isEmpty()&&visited++<3000){AccessibilityNodeInfo node=queue.remove();CharSequence label=node.getText(),description=node.getContentDescription();
      if(byClass?text.contentEquals(node.getClassName()==null?"":node.getClassName()):(label!=null&&text.contentEquals(label))||(description!=null&&text.contentEquals(description)))return node;
      for(int i=0;i<node.getChildCount();i++){AccessibilityNodeInfo child=node.getChild(i);if(child!=null)queue.add(child);}
    }return null;
  }
  private AccessibilityNodeInfo await(String text,boolean byClass)throws Exception{
    long deadline=SystemClock.uptimeMillis()+10000;while(SystemClock.uptimeMillis()<deadline){AccessibilityNodeInfo node=find(text,byClass);if(node!=null)return node;SystemClock.sleep(100);}throw new IllegalStateException("UI element not found: "+text);
  }
  private void click(String text)throws Exception{
    AccessibilityNodeInfo node=await(text,false);while(node!=null&&!node.isClickable())node=node.getParent();check(node!=null&&node.performAction(AccessibilityNodeInfo.ACTION_CLICK),"Click "+text);instrumentation.waitForIdleSync();
  }
  private void screenshot(String name)throws Exception{
    Bitmap bitmap=ui.takeScreenshot();check(bitmap!=null,"Screenshot "+name);try(FileOutputStream out=new FileOutputStream(new File(target.getFilesDir(),name))){bitmap.compress(Bitmap.CompressFormat.PNG,100,out);}bitmap.recycle();
  }
  private void launch(String screen)throws Exception{
    Intent intent=new Intent(target,RefundDebugActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("screen",screen);activity=instrumentation.startActivitySync(intent);instrumentation.waitForIdleSync();
  }
  private void finishActivity(){if(activity!=null){for(int i=0;i<3&&find("隔离退款界面验证",false)==null;i++){ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);SystemClock.sleep(150);instrumentation.waitForIdleSync();}Activity old=activity;instrumentation.runOnMainSync(old::finish);activity=null;instrumentation.waitForIdleSync();}}
  String run()throws Exception{
    String before=RefundDeviceChecks.fingerprint(target);RefundIsolatedContext context=new RefundIsolatedContext(target,"qa_refund_ui_");context.clearDatabases();
    ui=instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
    try{
      launch("editor");await("退款金额",false);AccessibilityNodeInfo save=await("保存",false),heading=await("退款",false);Rect saveBounds=new Rect(),titleBounds=new Rect();save.getBoundsInScreen(saveBounds);heading.getBoundsInScreen(titleBounds);
      WindowInsets insets=activity.getWindow().getDecorView().getRootWindowInsets();check(insets!=null,"Actual system bar insets available");android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());Bitmap dimensions=ui.takeScreenshot();check(dimensions!=null,"Actual display dimensions");int height=dimensions.getHeight();dimensions.recycle();
      check(titleBounds.top>=bars.top,"Refund toolbar below status/cutout");check(saveBounds.bottom<=height-bars.bottom,"Refund save key above gesture navigation");report.put("status_inset",bars.top).put("navigation_inset",bars.bottom).put("title_bounds",titleBounds.toShortString()).put("save_bounds",saveBounds.toShortString()).put("screen_height",height);
      screenshot("qa-refund-editor.png");click("1");click(".");click("2");await("1.2",false);screenshot("qa-refund-keypad.png");click("保存");
      JSONObject inserted=null;try(Ledger ledger=new Ledger(context);Cursor c=ledger.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE id<>'qa-first-refund' AND id<>'qa-source'",null)){while(c.moveToNext()){JSONObject bill=new JSONObject(c.getString(0));if(BillAccounting.refund(bill))inserted=bill;}}
      check(inserted!=null&&new BigDecimal(inserted.getString("amount")).compareTo(new BigDecimal("1.2"))==0,"Keypad saves actual entered amount in isolated database");String insertedId=inserted.getString("billId");finishActivity();
      launch("browser");await("退款记录 2 笔",false);screenshot("qa-refund-list.png");click("退款 · 隔离测试订单");click("编辑");await("编辑退款",false);screenshot("qa-refund-edit.png");click("3");click("保存");await("退款记录 2 笔",false);
      try(Ledger ledger=new Ledger(context);Cursor c=ledger.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{insertedId})){check(c.moveToFirst()&&new BigDecimal(new JSONObject(c.getString(0)).getString("amount")).compareTo(new BigDecimal("3"))==0,"Edit replaces existing amount without duplicate refund");}
      click("搜索退款");AccessibilityNodeInfo field=await("android.widget.EditText",true);Bundle text=new Bundle();text.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"不存在的查询");check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,text),"Set refund search text");await("没有符合条件的退款记录",false);screenshot("qa-refund-search.png");
      finishActivity();RefundDeviceChecks.drainReminders();check(before.equals(RefundDeviceChecks.fingerprint(target)),"Production records unchanged after UI flow");report.put("checks",checks).put("production_fingerprint_unchanged",true);Files.write(new File(target.getFilesDir(),"qa-refund-ui-report.json").toPath(),report.toString(2).getBytes(StandardCharsets.UTF_8));
      return "PASS "+checks+" real-device UI checks; screenshots captured; production fingerprint unchanged";
    }catch(Throwable error){
      AccessibilityNodeInfo root=ui.getRootInActiveWindow();report.put("failure",error.toString()).put("window_package",root==null?"none":String.valueOf(root.getPackageName()));
      if(root!=null&&"cn.localledger.app".contentEquals(root.getPackageName()))try{screenshot("qa-refund-failure.png");}catch(Exception ignored){}
      Files.write(new File(target.getFilesDir(),"qa-refund-ui-report.json").toPath(),report.toString(2).getBytes(StandardCharsets.UTF_8));
      if(error instanceof Exception)throw (Exception)error;throw (Error)error;
    }finally{finishActivity();RefundDeviceChecks.drainReminders();context.clearDatabases();}
  }
}
