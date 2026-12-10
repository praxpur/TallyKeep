package cn.localledger.app;
import android.service.notification.*;
import android.app.Notification;
import android.os.Bundle;

public final class NotificationCapture extends NotificationListenerService {
 @Override public void onNotificationPosted(StatusBarNotification s){
   String pkg=s.getPackageName();
   boolean isAlipay="com.eg.android.AlipayGphone".equals(pkg);
   boolean isWechat="com.tencent.mm".equals(pkg);
   if(!AutoSettings.enabled(this,"notification")||(!isAlipay&&!isWechat)||!isPackageEnabled(pkg))return;
   Bundle e=s.getNotification().extras; if(e==null)return;
   String title=String.valueOf(e.getCharSequence(Notification.EXTRA_TITLE,""));
   CharSequence bigText=e.getCharSequence(Notification.EXTRA_BIG_TEXT);
   String body=String.valueOf(bigText!=null&&bigText.length()>0?bigText:e.getCharSequence(Notification.EXTRA_TEXT,""));
   if(isWechat){
     WechatNotificationParser.Result wr=WechatNotificationParser.parse(title,body);
     android.util.Log.d("PaymentCapture","wechat notif parsed="+(wr!=null));
     if(wr!=null){
       String combined=title+"\n"+body;
       String merchant=AutoCategory.merchant("微信",combined);
       AutoCategory.Suggestion suggestion=AutoCategory.suggest(wr.direction,wr.status,merchant,combined);
       try(Ledger db=new Ledger(this)){
         String id=db.candidate(wr.amount,wr.direction,wr.status,"微信",merchant,suggestion);
         if(id!=null&&AutoSettings.enabled(this,"popup"))CandidatePopup.show(this,false,id);
       }
     }
     return;
   }
   AlipayNotificationParser.Result r=AlipayNotificationParser.parse(title,body);
   if(r!=null){String combined=title+"\n"+body;String merchant=AutoCategory.merchant("支付宝",combined);AutoCategory.Suggestion suggestion=AutoCategory.suggest(r.direction,r.status,merchant,combined);try(Ledger db=new Ledger(this)){String id=db.candidate(r.amount,r.direction,r.status,"支付宝",merchant,suggestion);if(AutoSettings.enabled(this,"popup"))CandidatePopup.show(this,false,id);}}
 }
 private boolean isPackageEnabled(String pkg){
   if(pkg==null)return false;
   for(AutoCaptureAdvanced.PackageRule rule:AutoCaptureAdvanced.getCustomPackages(this)){
     if(pkg.equals(rule.packageName))return rule.enabled;
   }
   return true;
 }
 private AutoCategory.Suggestion withDefaultCategory(String source,String direction,AutoCategory.Suggestion suggestion){
   if(suggestion==null||suggestion.category==null||suggestion.category.isEmpty()||"other".equals(suggestion.category)){
     String defCat=AutoCaptureAdvanced.getDefaultCategory(this,source,direction);
     if(defCat!=null&&!defCat.isEmpty()){
       String reason=(suggestion!=null&&suggestion.reason!=null&&!suggestion.reason.isEmpty())
           ?suggestion.reason+"（已应用默认分类）"
           :"已应用来源默认分类";
       return new AutoCategory.Suggestion(defCat,reason);
     }
   }
   return suggestion;
 }
 @Override public void onDestroy(){CandidatePopup.dismissOwned(this);super.onDestroy();}
}

