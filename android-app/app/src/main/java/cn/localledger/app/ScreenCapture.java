package cn.localledger.app;
import android.accessibilityservice.AccessibilityService;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.*;

public class ScreenCapture extends AccessibilityService {
  private static final String WECHAT="com.tencent.mm", ALIPAY="com.eg.android.AlipayGphone";
  private static final String PREF_CUSTOM_PKGS="auto_custom_pkgs", KEY_PKG_RULES="rules_json";
  private static final long RULES_REFRESH_THROTTLE_MS=2000L;
  private final Handler handler=new Handler(Looper.getMainLooper());
  private boolean scheduled;
  private int visited;
  private final java.util.Map<String,Prelude> prelude=new java.util.HashMap<>();
  private final java.util.Map<String,AutoCaptureAdvanced.PackageRule> ruleCache=new java.util.HashMap<>();
  private SharedPreferences customPkgsPrefs;
  private boolean listenerRegistered;
  private boolean rulesDirty=true;
  private String lastRulesJson;
  private long lastRulesRefreshAt;
  int customPackageParseCount;
  private final SharedPreferences.OnSharedPreferenceChangeListener rulesListener=
      (prefs,key)->rulesDirty=true;
  private String lastKey="";private long lastAt;
  private String lastWechatKey="";private long lastWechatAt;
  private String lastAlipayKey="";private long lastAlipayAt;
  private boolean wechatMatchedThisPass;
  private boolean alipayMatchedThisPass;
  private static final class Prelude {final String order,merchant;final long at;Prelude(String o,String m,long t){order=o;merchant=m;at=t;}}

  private void ensurePrefsListener(){
    if(customPkgsPrefs==null){
      customPkgsPrefs=getSharedPreferences(PREF_CUSTOM_PKGS,MODE_PRIVATE);
    }
    if(!listenerRegistered){
      customPkgsPrefs.registerOnSharedPreferenceChangeListener(rulesListener);
      listenerRegistered=true;
    }
  }

  private java.util.Map<String,AutoCaptureAdvanced.PackageRule> getRuleCache(){
    long now=SystemClock.uptimeMillis();
    if(!rulesDirty&&lastRulesJson!=null&&now-lastRulesRefreshAt<RULES_REFRESH_THROTTLE_MS){
      return ruleCache;
    }
    ensurePrefsListener();
    String raw=customPkgsPrefs.getString(KEY_PKG_RULES,"");
    if(!rulesDirty&&raw.equals(lastRulesJson)){
      lastRulesRefreshAt=now;
      return ruleCache;
    }
    ruleCache.clear();
    for(AutoCaptureAdvanced.PackageRule rule:AutoCaptureAdvanced.getCustomPackages(this)){
      ruleCache.put(rule.packageName,rule);
    }
    customPackageParseCount++;
    lastRulesJson=raw;
    lastRulesRefreshAt=now;
    rulesDirty=false;
    return ruleCache;
  }

  boolean supported(String pkg){
    if(pkg==null)return false;
    AutoCaptureAdvanced.PackageRule rule=getRuleCache().get(pkg);
    if(rule!=null)return rule.enabled;
    return WECHAT.equals(pkg)||ALIPAY.equals(pkg)||ShoppingPaymentParser.APPS.containsKey(pkg);
  }
  private String resolveSource(String pkg){
    String builtin=ShoppingPaymentParser.APPS.get(pkg);
    if(builtin!=null)return builtin;
    AutoCaptureAdvanced.PackageRule rule=getRuleCache().get(pkg);
    return (rule!=null&&rule.enabled)?rule.label:null;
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

  private void clearActivePageDedup(){
    lastWechatKey="";lastWechatAt=0L;
    lastAlipayKey="";lastAlipayAt=0L;
    lastKey="";lastAt=0L;
  }

  @Override protected void onServiceConnected(){
    super.onServiceConnected();
    ensurePrefsListener();
    rulesDirty=true;
    android.accessibilityservice.AccessibilityServiceInfo info=getServiceInfo();
    if(info!=null){
      info.flags|=android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
          |android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
          |android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
      setServiceInfo(info);
      android.util.Log.d("PaymentCapture","serviceConnected flags="+info.flags+" caps="+info.getCapabilities()+" tool="+(android.os.Build.VERSION.SDK_INT>=31&&info.isAccessibilityTool()));
    }
    if(!scheduled){scheduled=true;handler.postDelayed(inspect,400);}
  }
  private final Runnable inspect=()->{scheduled=false;inspectActiveWindow();};
  @Override public void onAccessibilityEvent(AccessibilityEvent e){
    if(e==null)return;
    CharSequence p=e.getPackageName();
    if(p==null)return;
    String pkg=p.toString();
    if(!supported(pkg)){
      if(e.getEventType()==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
          &&!getPackageName().equals(pkg)
          &&!"com.android.systemui".equals(pkg)){
        clearActivePageDedup();
      }
      return;
    }
    if(!scheduled){scheduled=true;handler.postDelayed(inspect,450);}
  }
  void inspectActiveWindow(){
    java.util.List<AccessibilityNodeInfo> candidates=new java.util.ArrayList<>();
    java.util.Set<AccessibilityNodeInfo> candidateSet=
        java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
    AccessibilityNodeInfo active=getRootInActiveWindow();
    int activeWindowId=-1;
    if(active!=null){
      active.refresh();
      activeWindowId=active.getWindowId();
      candidates.add(active);
      candidateSet.add(active);
    }
    try {
      java.util.List<AccessibilityWindowInfo> windows=getWindows();
      if(windows!=null){
        for(AccessibilityWindowInfo w:windows){
          if(w==null)continue;
          if(active!=null&&activeWindowId>=0&&w.getId()==activeWindowId)continue;
          AccessibilityNodeInfo wr=w.getRoot();
          if(wr!=null){
            if(!candidateSet.add(wr))continue;
            if(active!=null&&activeWindowId>=0&&wr.getWindowId()==activeWindowId){
              try{wr.recycle();}catch(RuntimeException ignored){}
              continue;
            }
            CharSequence wPkg=wr.getPackageName();
            if(wPkg==null||!supported(wPkg.toString())){
              try{wr.recycle();}catch(RuntimeException ignored){}
              continue;
            }
            wr.refresh();
            candidates.add(wr);
          }
        }
      }
    } catch(RuntimeException ignored){}
    if(candidates.isEmpty())return;
    try {
      wechatMatchedThisPass=false;
      alipayMatchedThisPass=false;
      java.util.Set<String> seenWindows=new java.util.HashSet<>();
      java.util.LinkedHashSet<String> seenPkgs=new java.util.LinkedHashSet<>();
      for(AccessibilityNodeInfo root:candidates){
        CharSequence pkg=root.getPackageName();
        if(pkg==null)continue;
        String packageName=pkg.toString();
        if(!supported(packageName)||!AutoSettings.pageEnabled(this,packageName))continue;
        int windowId=root.getWindowId();
        if(windowId>=0&&!seenWindows.add(packageName+"|"+windowId))continue;
        String text=extractText(root,true);
        String visibleTrimmed=text.trim();
        if(!visibleTrimmed.isEmpty()){
          String dedupTag=packageName+"|"+windowId+"|v|"+text.length();
          if(seenPkgs.add(dedupTag)&&handleCapturedText(packageName,windowId,text))break;
          if(WECHAT.equals(packageName)&&wechatMatchedThisPass)break;
          if(ALIPAY.equals(packageName)&&alipayMatchedThisPass)break;
        }
        if(visibleTrimmed.length()<80){
          String fullText=extractText(root,false);
          if(fullText.length()>text.length()&&!fullText.trim().isEmpty()){
            String dedupTag=packageName+"|"+windowId+"|f|"+fullText.length();
            if(seenPkgs.add(dedupTag)&&handleCapturedText(packageName,windowId,fullText))break;
            if(WECHAT.equals(packageName)&&wechatMatchedThisPass)break;
            if(ALIPAY.equals(packageName)&&alipayMatchedThisPass)break;
          }
        }
      }
      if(!wechatMatchedThisPass){
        lastWechatKey="";
        lastWechatAt=0L;
      }
      if(!alipayMatchedThisPass){
        lastAlipayKey="";
        lastAlipayAt=0L;
      }
    } catch(RuntimeException error){
      android.util.Log.w("PaymentCapture","页面识别未完成",error);
    } finally {
      for(AccessibilityNodeInfo node:candidates){
        try {node.recycle();} catch(RuntimeException ignored){}
      }
    }
  }
  String extractText(AccessibilityNodeInfo root,boolean visibleOnly){
    StringBuilder text=new StringBuilder();
    visited=0;
    collect(root,text,0,visibleOnly);
    return text.toString();
  }
  boolean handleCapturedText(String packageName,int windowId,String pageText){
    if(WECHAT.equals(packageName)){
      WechatPaymentParser.Result r=WechatPaymentParser.parse(pageText);
      android.util.Log.d("PaymentCapture","wechat window="+windowId+" len="+pageText.length()+" parsed="+(r!=null));
      if(r!=null){
        wechatMatchedThisPass=true;
        String merchant=r.merchant.isEmpty()?AutoCategory.merchant("微信",pageText):r.merchant;
        long now=System.currentTimeMillis();
        String wechatKey=r.amount+"|"+r.direction+"|"+r.status+"|"+merchant+"|"+r.orderNumber+"|"+(r.explicitTime?r.transactionTime:0L);
        if(wechatKey.equals(lastWechatKey)&&now-lastWechatAt<120000L)return false;
        AutoCategory.Suggestion suggestion=AutoCategory.suggest(r.direction,r.status,merchant,pageText);
        WechatPaymentParser.Result enriched=new WechatPaymentParser.Result(r.amount,r.direction,r.status,merchant,r.paymentMethod,r.orderNumber,r.transactionTime,r.explicitTime);
        try(Ledger db=new Ledger(this)){
          String id=db.wechatCandidate(enriched,suggestion);
          lastWechatKey=wechatKey;
          lastWechatAt=now;
          android.util.Log.d("PaymentCapture","wechat candidate id="+id);
          if(id!=null&&AutoSettings.enabled(this,"popup"))CandidatePopup.show(this,true,id);
          return id!=null;
        }
      } else if(pageText.contains("¥")||pageText.contains("￥")||pageText.contains("账单")||pageText.contains("支付")||pageText.contains("转账")||pageText.contains("收款")){
        android.util.Log.d("PaymentCapture","wechat miss window="+windowId+" len="+pageText.length());
      }
      return false;
    }
    if(ALIPAY.equals(packageName)){
      AlipayPageParser.Result r=AlipayPageParser.parse(pageText);
      if(r!=null){
        alipayMatchedThisPass=true;
        long now=System.currentTimeMillis();
        String alipayKey=r.amount+"|"+r.direction+"|"+r.status+"|"+r.merchant+"|"+r.orderNumber+"|"+r.transactionTime;
        if(alipayKey.equals(lastAlipayKey)&&now-lastAlipayAt<120000L)return false;
        AutoCategory.Suggestion suggestion=AutoCategory.suggest(r.direction,r.status,r.merchant,pageText);
        try(Ledger db=new Ledger(this)){
          String id=db.pageCandidate(r,suggestion);
          lastAlipayKey=alipayKey;
          lastAlipayAt=now;
          if(id!=null&&AutoSettings.enabled(this,"popup"))CandidatePopup.show(this,true,id);
          return id!=null;
        }
      }
      return false;
    }
    long now=System.currentTimeMillis();
    java.util.List<String> lines=ShoppingPaymentParser.lines(pageText);String order=ShoppingPaymentParser.order(lines),merchant=ShoppingPaymentParser.merchant(lines);
    prelude.entrySet().removeIf(entry->now-entry.getValue().at>180000||!supported(entry.getKey())||!AutoSettings.pageEnabled(this,entry.getKey()));
    ShoppingPaymentParser.Result result=ShoppingPaymentParser.parseWithSource(resolveSource(packageName),pageText,now);
    if(result==null){if(!order.isEmpty()&&!merchant.isEmpty())prelude.put(packageName,new Prelude(order,merchant,now));return false;}
    Prelude prior=prelude.get(packageName);if(result.merchant.isEmpty()&&prior!=null&&!result.order.isEmpty()&&result.order.equals(prior.order))result=new ShoppingPaymentParser.Result(result.amount,result.source,prior.merchant,result.order,result.paymentMethod,result.time,result.explicitTime);
    String key=packageName+"|"+windowId+"|"+result.amount+"|"+result.order+"|"+result.merchant+"|"+(result.explicitTime?result.time:0);
    if(key.equals(lastKey)&&now-lastAt<120000)return false;
    String suggestMerchant=result.merchant.isEmpty()?result.source:result.merchant;
    AutoCategory.Suggestion suggestion=AutoCategory.suggest("expenses","支付成功",suggestMerchant,pageText);
    try(Ledger db=new Ledger(this)){
      String id=db.shoppingCandidate(result,suggestion);lastKey=key;lastAt=now;
      if(id!=null&&AutoSettings.enabled(this,"popup"))CandidatePopup.show(this,true,id);
      return id!=null;
    }
  }
  private void collect(AccessibilityNodeInfo n,StringBuilder out,int depth,boolean visibleOnly){
    if(++visited>3000||depth>60||out.length()>12000||n.isPassword()||n.isEditable())return;
    if(visibleOnly&&!n.isVisibleToUser())return;
    CharSequence t=n.getText();if(t!=null&&t.length()>0)out.append(t).append('\n');
    CharSequence d=n.getContentDescription();if(d!=null&&d.length()>0)out.append(d).append('\n');
    for(int i=0;i<n.getChildCount()&&i<200;i++){AccessibilityNodeInfo child=n.getChild(i);if(child!=null){try{collect(child,out,depth+1,visibleOnly);}finally{child.recycle();}}}
  }
  @Override public void onInterrupt(){handler.removeCallbacks(inspect);scheduled=false;}
  @Override public void onDestroy(){
    handler.removeCallbacks(inspect);
    scheduled=false;
    clearActivePageDedup();
    prelude.clear();
    if(customPkgsPrefs!=null&&listenerRegistered){
      customPkgsPrefs.unregisterOnSharedPreferenceChangeListener(rulesListener);
      listenerRegistered=false;
    }
    ruleCache.clear();
    lastRulesJson=null;
    rulesDirty=true;
    CandidatePopup.dismissOwned(this);
    super.onDestroy();
  }
}
