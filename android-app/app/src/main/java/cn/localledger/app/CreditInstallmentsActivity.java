package cn.localledger.app;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;
import org.json.*;

/** Explicit credit installment preview; creating a plan does not initiate a bank payment. */
public final class CreditInstallmentsActivity extends Activity {
  private static final DateTimeFormatter DATE_TIME=DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT);
  private static final int TAB_ALL=0,TAB_ACTIVE=1,TAB_ENDED=2;
  private SettingsUi ui;
  private String account,detailId,sourceBillId="";
  private Draft preview;
  private LinearLayout body;
  private int ink,muted,surface,surfaceContainer,accent,background;
  private int primaryContainer,onPrimaryContainer,amountGreen,amountRed;
  private int selectedTab=TAB_ALL;
  private boolean creating,reviewing,resumed;
  private Retained work;
  private static final android.os.Handler MAIN=new android.os.Handler(android.os.Looper.getMainLooper());
  private static final class Review {
    final Draft draft;final Map<Integer,CreditInstallmentMath.Amounts> changes;final CreditInstallmentStore.FinancialPreview financial;
    Review(Draft draft,Map<Integer,CreditInstallmentMath.Amounts> changes,CreditInstallmentStore.FinancialPreview financial){this.draft=draft;this.changes=changes;this.financial=financial;}
  }
  private static final class SettlementDraft {
    final CreditInstallmentStore.Plan plan;final BigDecimal chargedFee,extraFee;String reason;
    SettlementDraft(CreditInstallmentStore.Plan plan,BigDecimal chargedFee,BigDecimal extraFee,String reason){this.plan=plan;this.chargedFee=chargedFee;this.extraFee=extraFee;this.reason=reason;}
  }
  private static final class SettlementReview {
    final SettlementDraft draft;final CreditInstallmentStore.SettlementPreview result;
    SettlementReview(SettlementDraft draft,CreditInstallmentStore.SettlementPreview result){this.draft=draft;this.result=result;}
  }
  /** Retains an in-flight review/save across rotation without reopening or repeating a write. */
  private static final class Retained {
    Draft preview;String detail,sourceBillId="";boolean conversionFormOpened;volatile boolean creating,reviewing;
    volatile Review review;volatile SettlementReview settlementReview;volatile String createdId,successMessage;volatile Exception failure;
    java.lang.ref.WeakReference<CreditInstallmentsActivity> owner=new java.lang.ref.WeakReference<>(null);
    void dispatch(){MAIN.post(()->{CreditInstallmentsActivity activity=owner.get();if(activity!=null)activity.deliverResult();});}
  }
  private static final class Draft {
    String name,kind,zone,feeMode,remainder,category,feeCategory,remarks,bucket,reason,fingerprint,sourceBillId="";
    BigDecimal total,fee;
    int count,already;
    long firstTime;
    boolean includePrincipal,includeFee,automatic;
    final Map<Integer,CreditInstallmentMath.Amounts> changes=new HashMap<>();
  }
  private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
  private LinearLayout col(){LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.VERTICAL);return view;}
  private String money(BigDecimal value){return value.setScale(2).toPlainString();}
  private String date(long millis,String zone){return DATE_TIME.format(Instant.ofEpochMilli(millis).atZone(ZoneId.of(zone)));}
  private int withAlpha(int color, int alpha){return (color & 0x00FFFFFF) | (alpha << 24);}
  @Override protected void onCreate(Bundle saved){AppearanceSettings.apply(this);super.onCreate(saved);account=getIntent().getStringExtra("account_id");if(account==null||account.trim().isEmpty()){Toast.makeText(this,"缺少信用账户",Toast.LENGTH_LONG).show();finish();return;}Object retained=getLastNonConfigurationInstance();work=retained instanceof Retained?(Retained)retained:new Retained();work.owner=new java.lang.ref.WeakReference<>(this);if(retained instanceof Retained){preview=work.preview;detailId=work.detail;}else if(saved!=null)detailId=saved.getString("detail");else detailId=getIntent().getStringExtra("plan_id");sourceBillId=retained instanceof Retained?work.sourceBillId:saved!=null?saved.getString("sourceBillId",""):getIntent().getStringExtra("source_bill_id");if(sourceBillId==null)sourceBillId="";work.sourceBillId=sourceBillId;if(saved!=null){selectedTab=saved.getInt("selectedTab",TAB_ALL);if(!(retained instanceof Retained))work.conversionFormOpened=saved.getBoolean("conversionFormOpened",false);}creating=work.creating;reviewing=work.reviewing;render();}
  @Override protected void onResume(){super.onResume();if(AppearanceSettings.refreshIfChanged(this))return;resumed=true;if(work==null)return;creating=work.creating;reviewing=work.reviewing;if(body!=null)render();deliverResult();if(!sourceBillId.isEmpty()&&!work.conversionFormOpened&&preview==null&&detailId==null&&!creating&&!reviewing){work.conversionFormOpened=true;createForm(null);}}
  @Override protected void onPause(){resumed=false;super.onPause();}
  @Override public Object onRetainNonConfigurationInstance(){work.preview=preview;work.detail=detailId;work.sourceBillId=sourceBillId;return work;}
  @Override protected void onDestroy(){if(work!=null&&work.owner.get()==this)work.owner.clear();super.onDestroy();}
  @Override protected void onSaveInstanceState(Bundle saved){saved.putInt("selectedTab",selectedTab);saved.putString("detail",detailId);saved.putString("sourceBillId",sourceBillId);saved.putBoolean("conversionFormOpened",work!=null&&work.conversionFormOpened);super.onSaveInstanceState(saved);}
  @Override public void onBackPressed(){if(creating||reviewing){Toast.makeText(this,creating?"正在保存，请稍候":"正在核对，请稍候",Toast.LENGTH_SHORT).show();return;}if(preview!=null){preview=null;showList();}else if(detailId!=null){detailId=null;showList();}else super.onBackPressed();}
  private void render(){if(preview!=null)showPreview(preview);else if(detailId!=null)showDetail(detailId);else showList();}
  private void screen(String title){screen(title,false);}
  private void screen(String title, boolean showFab){
    ui=SettingsUi.create(this);
    background=ui.background;
    surface=ui.surface;
    surfaceContainer=Color.parseColor(ui.dark?"#1D2024":"#ECEEF4");
    ink=ui.text;
    muted=ui.muted;
    accent=ui.accent;
    primaryContainer=Color.parseColor(ui.dark?"#184974":"#D1E4FF");
    onPrimaryContainer=Color.parseColor(ui.dark?"#D1E4FF":"#184974");
    amountGreen=Color.parseColor(ui.dark?"#5DD4B1":"#0D7A5F");
    amountRed=Color.parseColor(ui.dark?"#FFB4AB":"#BA1A1A");
    LinearLayout root=ui.applyWindow();
    setContentView(root);
    root.addView(ui.toolbar(title, this::onBackPressed));
    FrameLayout stage=new FrameLayout(this);
    root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
    ScrollView scroll=new ScrollView(this);
    scroll.setClipToPadding(false);
    body=col();
    body.setPadding(dp(12),dp(8),dp(12),dp(showFab?88:24));
    scroll.addView(body);
    stage.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
    if(showFab){
      ExtendedFloatingActionButton fab=new ExtendedFloatingActionButton(this);
      fab.setText(sourceBillId.isEmpty()?"新建分期":"转换分期");
      fab.setIconResource(R.drawable.reference_ic_action_add);
      fab.setIconTint(ColorStateList.valueOf(onPrimaryContainer));
      fab.setTextColor(onPrimaryContainer);
      fab.setBackgroundTintList(ColorStateList.valueOf(primaryContainer));
      fab.setRippleColor(ColorStateList.valueOf(withAlpha(accent,30)));
      fab.setOnClickListener(v->createForm(null));
      FrameLayout.LayoutParams fabLp=new FrameLayout.LayoutParams(-2,-2);
      fabLp.gravity=Gravity.BOTTOM|Gravity.END;
      fabLp.setMargins(dp(16),dp(16),dp(16),dp(16));
      stage.addView(fab,fabLp);
    }
  }
  private void periodCard(CreditInstallmentStore.Plan plan,CreditInstallmentStore.Item item,String status,Runnable execute,int mode,int gapDp){
    LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.HORIZONTAL);box.setBaselineAligned(false);box.setPadding(dp(16),dp(12),dp(16),dp(12));
    box.setBackground(ui.segmentedShape(surface,mode));
    boolean posted="posted".equals(item.status)||"settled".equals(item.status);
    LinearLayout left=col(),right=col();right.setGravity(Gravity.END);TextView count=ui.label("第 "+item.index+" 期 · "+status,14,ink,true);left.addView(count);TextView when=ui.label(date(item.dueAt,plan.zone),11,muted,false);when.setPadding(0,dp(4),0,0);left.addView(when);
    TextView amount=ui.label("¥"+money(item.principal.add(item.fee)),14,posted?amountGreen:ink,true);amount.setGravity(Gravity.END);right.addView(amount);TextView breakdown=ui.label("本金 "+money(item.principal)+" · 手续费 "+money(item.fee),11,muted,false);breakdown.setGravity(Gravity.END);breakdown.setPadding(0,dp(4),0,0);right.addView(breakdown);
    box.addView(left,new LinearLayout.LayoutParams(0,-2,1));box.addView(right,new LinearLayout.LayoutParams(0,-2,1));
    Runnable action=execute;if(action==null&&item.status.equals("posted"))action=()->InstallmentBillDetails.list(this,plan.id,item.index,()->showDetail(plan.id));
    if(action!=null){final Runnable selected=action;box.setClickable(true);box.setFocusable(true);box.setOnClickListener(v->selected.run());box.setContentDescription("第"+item.index+"期，"+status+"，本金"+money(item.principal)+"元，手续费"+money(item.fee)+"元，"+(execute!=null?"执行入账":"查看明细"));android.util.TypedValue ripple=new android.util.TypedValue();getTheme().resolveAttribute(android.R.attr.selectableItemBackground,ripple,true);if(ripple.resourceId!=0)box.setForeground(getDrawable(ripple.resourceId));}
    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(gapDp);body.addView(box,lp);
  }
  private TextView text(String value,int size,int color){TextView view=new TextView(this);view.setText(value);view.setTextSize(size);view.setTextColor(color);return view;}
  private void card(String title,String description,Runnable action){segmentedCard(title,description,3,10,action);}
  private void segmentedCard(String title,String description,int mode,int gapDp,Runnable action){
    LinearLayout box=col();box.setPadding(dp(16),dp(14),dp(16),dp(14));
    box.setBackground(ui.segmentedShape(surface,mode));
    LinearLayout row=ui.row();
    LinearLayout content=col();
    content.addView(ui.label(title,15,ink,true));
    if(description!=null&&!description.isEmpty()){TextView sub=ui.label(description,12,muted,false);sub.setPadding(0,dp(4),0,0);content.addView(sub);}
    row.addView(content,new LinearLayout.LayoutParams(0,-2,1));
    if(action!=null){row.addView(ui.label("›",22,muted,false));box.setClickable(true);box.setFocusable(true);box.setOnClickListener(v->action.run());}
    box.addView(row);
    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(gapDp);body.addView(box,lp);
  }
  private void error(Exception error){Toast.makeText(this,error.getMessage()==null?"操作未完成，请重试":error.getMessage(),Toast.LENGTH_LONG).show();}
  private void showList(){
    detailId=null;preview=null;screen("信用分期",true);
    try(Ledger ledger=new Ledger(this)){
      java.math.BigDecimal reserved=CreditInstallmentStore.pendingReserved(ledger.getWritableDatabase(),account);
      LinearLayout hero=col();ui.pad(hero,16,14,16,14);hero.setBackground(ui.segmentedShape(primaryContainer,3));
      hero.addView(ui.label("未入账占额",12,onPrimaryContainer,false));
      TextView amt=ui.label("¥"+money(reserved),22,onPrimaryContainer,true);amt.setPadding(0,dp(2),0,dp(4));hero.addView(amt);
      hero.addView(ui.label("只按你勾选的本金／手续费占额计算，不代替银行实时可用额度。",11,onPrimaryContainer,false));
      LinearLayout.LayoutParams hLp=new LinearLayout.LayoutParams(-1,-2);hLp.bottomMargin=dp(10);body.addView(hero,hLp);

      if(!sourceBillId.isEmpty()){
        LinearLayout convCard=col();ui.pad(convCard,16,14,16,14);convCard.setBackground(ui.segmentedShape(surface,3));
        convCard.addView(ui.label("转换本笔全额消费",15,accent,true));
        TextView cs=ui.label("先核对原记录，再预览分期；不会重复保留全额支出。点击右下角「转换分期」开始。",12,muted,false);cs.setPadding(0,dp(4),0,0);convCard.addView(cs);
        convCard.setOnClickListener(v->createForm(null));
        LinearLayout.LayoutParams cLp=new LinearLayout.LayoutParams(-1,-2);cLp.bottomMargin=dp(10);body.addView(convCard,cLp);
      }

      segmentedCard("信用期初与账期","新建前请先确认信用账户期初及账期规则。",0,2,()->startActivity(new android.content.Intent(this,CreditStatementsActivity.class).putExtra("account_id",account)));
      segmentedCard("分期组回收站","整组恢复或永久删除归档分期；不会单独重放一笔本金。",2,12,()->CreditInstallmentGroups.showTrash(this,account,this::showList));

      // 32dp height filter chips (13sp)
      LinearLayout chips=ui.row();
      String[] tabNames={"全部","进行中","已完成"};
      for(int i=0;i<tabNames.length;i++){
        final int t=i;boolean active=selectedTab==t;
        TextView chip=ui.label(tabNames[i],13,active?onPrimaryContainer:muted,active);
        chip.setGravity(Gravity.CENTER);chip.setBackground(ui.shape(active?primaryContainer:surfaceContainer,16f));ui.pad(chip,16,0,16,0);
        chip.setOnClickListener(v->{if(selectedTab!=t){selectedTab=t;showList();}});
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(0,dp(32),1);if(i+1<tabNames.length)cp.rightMargin=dp(8);chips.addView(chip,cp);
      }
      LinearLayout.LayoutParams chipsLp=new LinearLayout.LayoutParams(-1,-2);chipsLp.bottomMargin=dp(10);body.addView(chips,chipsLp);

      List<CreditInstallmentStore.Plan> allPlans=CreditInstallmentStore.list(ledger.getWritableDatabase(),account);
      List<CreditInstallmentStore.Plan> plans=new ArrayList<>();
      for(CreditInstallmentStore.Plan p:allPlans){
        boolean isDone=p.ended||p.archived;
        if(selectedTab==TAB_ACTIVE&&isDone)continue;
        if(selectedTab==TAB_ENDED&&!isDone)continue;
        plans.add(p);
      }
      if(plans.isEmpty()){
        LinearLayout empty=col();empty.setGravity(Gravity.CENTER_HORIZONTAL);ui.pad(empty,24,28,24,28);
        LottieAnimationView lottie=new LottieAnimationView(this);lottie.setAnimation("reference_puzzle.json");lottie.setRepeatCount(LottieDrawable.INFINITE);lottie.playAnimation();
        empty.addView(lottie,new LinearLayout.LayoutParams(dp(160),dp(160)));
        ui.gap(empty,10);
        TextView emptyTitle=ui.label("暂无信用分期",14,muted,false);emptyTitle.setGravity(Gravity.CENTER);empty.addView(emptyTitle);
        ui.gap(empty,4);
        TextView emptySub=ui.label("既有普通分期计划保留在原分期管理中",12,muted,false);emptySub.setGravity(Gravity.CENTER);empty.addView(emptySub);
        body.addView(empty);
      } else {
        int count=plans.size();
        for(int i=0;i<count;i++){
          CreditInstallmentStore.Plan plan=plans.get(i);
          int mode=count==1?3:(i==0?0:(i==count-1?2:1));
          LinearLayout rowCard=ui.row();ui.pad(rowCard,16,14,16,14);rowCard.setBackground(ui.segmentedShape(surface,mode));
          rowCard.setClickable(true);rowCard.setFocusable(true);rowCard.setOnClickListener(v->showDetail(plan.id));
          LinearLayout left=col();
          LinearLayout titleLine=ui.row();
          TextView pName=ui.label(plan.name,15,ink,true);pName.setSingleLine(true);pName.setEllipsize(TextUtils.TruncateAt.END);
          titleLine.addView(pName,new LinearLayout.LayoutParams(-2,-2));
          String st=state(plan);
          TextView badge=ui.label(st,10,plan.ended?amountGreen:(plan.paused||plan.archived?muted:onPrimaryContainer),true);
          badge.setBackground(ui.shape(plan.ended?withAlpha(amountGreen,28):(plan.paused||plan.archived?surfaceContainer:primaryContainer),8f));
          ui.pad(badge,6,2,6,2);
          LinearLayout.LayoutParams bLp=new LinearLayout.LayoutParams(-2,-2);bLp.leftMargin=dp(6);titleLine.addView(badge,bLp);
          left.addView(titleLine);
          String subText=(plan.kind.equals("statement")?"账单分期":"消费分期")+" · "+plan.count+" 期"+(plan.lastError.isEmpty()?"":"\n上次未完成："+plan.lastError);
          TextView sub=ui.label(subText,12,muted,false);sub.setPadding(0,dp(4),0,0);left.addView(sub);
          rowCard.addView(left,new LinearLayout.LayoutParams(0,-2,1));
          TextView planAmt=ui.label("¥"+plan.total,15,plan.ended?amountGreen:ink,true);planAmt.setSingleLine(true);
          LinearLayout.LayoutParams aLp=new LinearLayout.LayoutParams(-2,-2);aLp.leftMargin=dp(8);rowCard.addView(planAmt,aLp);
          LinearLayout.LayoutParams rLp=new LinearLayout.LayoutParams(-1,-2);if(i+1<count)rLp.bottomMargin=dp(2);body.addView(rowCard,rLp);
        }
      }
    }catch(Exception e){error(e);card("读取分期未完成","请先核对信用账户资料。",null);}
  }
  private String originalCategoryLabel(String value){try(Ledger ledger=new Ledger(this)){return CategoryStore.displayName(CategoryStore.byId(ledger.getReadableDatabase()),value);}catch(Exception ignored){}return CategoryNames.display(value);}
  private void showConversionSource(JSONObject converted,String zone){try{JSONObject original=new JSONObject(converted.getString("original_raw"));LinearLayout form=form();StringBuilder description=new StringBuilder("原全额记录已归档，此处只读查看，不会恢复或新增账单。\n").append("金额 ¥").append(original.optString("amount")).append("\n时间 ").append(date(original.optLong("transactionTime"),zone));String[][] fields={{"商户","merchant_name"},{"商品","product_name"},{"分类","category"},{"支付来源","paymentSource"},{"支付方式","paymentMethod"},{"交易状态","transactionStatus"},{"订单号","orderNumber"},{"备注","remarks"},{"位置","location"}};for(String[] field:fields){String value=original.optString(field[1],"");if(!value.isEmpty())description.append("\n").append(field[0]).append("：").append(field[1].equals("category")?originalCategoryLabel(value):value);}form.addView(text(description.toString(),14,ink));JSONArray images=original.optJSONArray("imageAttachments");if(images!=null)for(int i=0;i<images.length();i++){String value=images.optString(i,"");if(value.isEmpty())continue;final String uri=value;TextView image=text("查看原图片 "+(i+1)+"  ›",14,accent);image.setPadding(0,dp(12),0,dp(12));image.setOnClickListener(v->{try{android.net.Uri target=android.net.Uri.parse(uri);if(!"content".equals(target.getScheme())&&!"file".equals(target.getScheme()))throw new IllegalArgumentException("原附件地址需要重新核对");startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(target,"image/*").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION));}catch(Exception e){Toast.makeText(this,"无法打开原图，文件可能已移动或授权失效，请保留原始附件。",Toast.LENGTH_LONG).show();}});form.addView(image);}new MaterialAlertDialogBuilder(this).setTitle("原全额消费（只读）").setView(scroll(form)).setPositiveButton("关闭",null).show();}catch(Exception e){error(e);}}
  private static String conversionName(JSONObject bill){String name=bill.optString("merchant_name","").trim();if(name.isEmpty())name=bill.optString("product_name","").trim();return name.isEmpty()?"消费分期":name;}
  static void startConversion(Activity activity,JSONObject bill){String account=bill.optString("accountId","").trim(),id=bill.optString("billId","").trim();if(account.isEmpty()||id.isEmpty()){Toast.makeText(activity,"请先明确原消费的信用账户并核对期初，不能猜测未关联账单的账户影响",Toast.LENGTH_LONG).show();return;}try(Ledger ledger=new Ledger(activity)){CreditInstallmentStore.conversionSource(ledger.getWritableDatabase(),account,id);}catch(Exception error){Toast.makeText(activity,error.getMessage()==null?"原消费暂不能转换，请先核对":error.getMessage(),Toast.LENGTH_LONG).show();return;}activity.startActivity(new android.content.Intent(activity,CreditInstallmentsActivity.class).putExtra("account_id",account).putExtra("source_bill_id",id));}
  static void openChooser(Activity activity){java.util.List<String> ids=new java.util.ArrayList<>(),names=new java.util.ArrayList<>();try(Ledger ledger=new Ledger(activity)){SQLiteDatabase db=ledger.getWritableDatabase();AccountProfiles.ensure(db);try(Cursor c=db.rawQuery("SELECT a.id,a.name FROM asset_accounts a JOIN account_profiles p ON a.id=p.account_id WHERE p.account_type='credit' AND p.currency='CNY' ORDER BY a.sort_order,a.rowid",null)){while(c.moveToNext()){ids.add(c.getString(0));names.add(c.getString(1));}}}catch(Exception e){Toast.makeText(activity,"无法读取信用账户",Toast.LENGTH_LONG).show();return;}if(ids.isEmpty()){Toast.makeText(activity,"请先添加人民币信用账户并确认期初和账期",Toast.LENGTH_LONG).show();return;}new MaterialAlertDialogBuilder(activity).setTitle("选择信用账户").setItems(names.toArray(new String[0]),(d,i)->activity.startActivity(new android.content.Intent(activity,CreditInstallmentsActivity.class).putExtra("account_id",ids.get(i)))).setNegativeButton("取消",null).show();}
  private String state(CreditInstallmentStore.Plan plan){return plan.archived?"已归档":plan.ended?"已完成":plan.paused?"已暂停":plan.automatic?"自动执行":"手动执行";}
  private void showDetail(String id){
    detailId=id;preview=null;screen("信用分期详情",false);
    try(Ledger ledger=new Ledger(this)){
      CreditInstallmentStore.Plan plan=CreditInstallmentStore.read(ledger.getWritableDatabase(),id);
      if(!account.equals(plan.account))throw new IllegalArgumentException("分期不属于当前信用账户");
      LinearLayout hero=col();ui.pad(hero,16,14,16,14);hero.setBackground(ui.segmentedShape(primaryContainer,3));
      hero.addView(ui.label(plan.name+"  ¥"+plan.total,18,onPrimaryContainer,true));
      TextView hSub=ui.label((plan.kind.equals("statement")?"账单分期本金不重复计普通收支":"消费分期本金按期计支出")+"\n总手续费 ¥"+plan.fee+" · "+state(plan)+"\n首期 "+date(plan.firstTime,plan.zone)+" · "+plan.zone,12,onPrimaryContainer,false);
      hSub.setPadding(0,dp(4),0,0);hero.addView(hSub);
      LinearLayout.LayoutParams hLp=new LinearLayout.LayoutParams(-1,-2);hLp.bottomMargin=dp(10);body.addView(hero,hLp);

      JSONObject converted=CreditInstallmentStore.conversion(ledger.getWritableDatabase(),id);
      if(converted!=null){JSONObject original=new JSONObject(converted.getString("original_raw"));segmentedCard("由全额消费转换",date(converted.getLong("converted_at"),plan.zone)+"\n原消费 ¥"+original.optString("amount")+"\n原消费转换时的版本。点击只读查看原备注、位置和附件；当前是否恢复原单请以整组操作状态为准。",3,10,()->showConversionSource(converted,plan.zone));}
      if(plan.archived){segmentedCard("分期组已归档","当前不参与余额及占额，不代表银行已取消分期。",3,10,()->CreditInstallmentGroups.showTrash(this,account,this::showList));return;}

      body.addView(ui.sectionTitle("计划管理"));
      segmentedCard("生成明细与描述","查看每期本金、费用和抵扣，编辑备注、分类、图片和位置。",0,2,()->InstallmentBillDetails.list(this,plan.id,()->showDetail(plan.id)));
      segmentedCard("调整分期计划","修改名称、备注、自动执行状态及未入账期次手续费。",1,2,()->{if(!creating&&!reviewing)CreditGapHelper.showEditInstallmentPlanDialog(this,plan.id,()->showDetail(plan.id));});
      segmentedCard("整组归档／撤销转换","先预览余额与占额；原全额消费转换来的分期会恢复原单。",plan.ended?2:1,plan.ended?10:2,()->CreditInstallmentGroups.showArchive(this,plan,this::showList));
      if(!plan.ended){
        segmentedCard(plan.paused?"恢复分期":"暂停分期",plan.paused?"恢复原计划；已到期部分可按规则补记。":"仅暂停后续生成，不表示银行取消分期，也不释放未入账占额。",1,2,()->flags(plan,!plan.paused,plan.automatic));
        segmentedCard(plan.automatic?"关闭自动执行":"开启自动执行",plan.automatic?"保留计划，后续由你手动执行。":"允许按计划补记到期本金、手续费并更新信用账户余额。",1,2,()->flags(plan,plan.paused,!plan.automatic));
        segmentedCard("提前结清入账","把剩余本金和确认收取的费用合并入当前账期；这不是向银行申请结清或执行还款。",2,10,()->settlementForm(plan));
      }

      StringBuilder groupHistory=new StringBuilder();for(String entry:CreditInstallmentGroups.history(ledger.getWritableDatabase(),id)){if(groupHistory.length()>0)groupHistory.append("\n");groupHistory.append(entry);}
      if(groupHistory.length()>0)segmentedCard("整组操作记录",groupHistory.toString(),3,10,null);
      if(!plan.lastError.isEmpty())segmentedCard("上次执行未完成",plan.lastError,3,10,null);

      List<CreditInstallmentStore.Item> items=CreditInstallmentStore.periods(ledger.getWritableDatabase(),id);
      if(!items.isEmpty()){
        body.addView(ui.sectionTitle("分期明细"));
        int next=-1;for(CreditInstallmentStore.Item item:items)if(item.status.equals("pending")){next=item.index;break;}
        int pCount=items.size();
        for(int i=0;i<pCount;i++){
          CreditInstallmentStore.Item item=items.get(i);
          int mode=pCount==1?3:(i==0?0:(i==pCount-1?2:1));
          int gapDp=i+1<pCount?2:10;
          String status=item.status.equals("skipped")?"已执行期：不再生成":item.status.equals("posted")?"已入账":item.status.equals("settled")?"已并入提前结清":item.status.equals("pending")?"待入账":"状态待核对";
          Runnable action=!plan.ended&&!plan.paused&&item.status.equals("pending")&&item.index==next?()->execute(plan,item):null;
          periodCard(plan,item,status,action,mode,gapDp);
        }
      }
      JSONObject settlement=CreditInstallmentStore.settlement(ledger.getWritableDatabase(),id);
      if(settlement!=null)segmentedCard("提前结清记录",date(settlement.getLong("settled_at"),plan.zone)+"\n合并本金 ¥"+settlement.optString("principal")+"\n剩余合同费用 ¥"+settlement.optString("contract_fee")+" · 实收 ¥"+settlement.optString("charged_fee")+" · 减免 ¥"+settlement.optString("waived_fee")+"\n额外费用 ¥"+settlement.optString("extra_fee")+"\n原因："+settlement.optString("reason"),3,10,null);
      segmentedCard("管理说明","暂停不取消银行分期。提前结清会把剩余义务合并入账，保留原计划和明细；实际还款仍需另记信用还款。",3,0,null);
    }catch(Exception e){error(e);card("分期资料读取未完成","请返回列表后重试。",null);}
  }
  private void flags(CreditInstallmentStore.Plan plan,boolean paused,boolean automatic){if(creating||reviewing)return;new MaterialAlertDialogBuilder(this).setTitle(paused!=plan.paused?(paused?"暂停分期？":"恢复分期？"):(automatic?"开启自动执行？":"关闭自动执行？")).setMessage(automatic&&!paused?"确认后允许按原计划补记已到期本金和手续费，可能生成多笔历史明细并更新信用账户余额。":"只改变后续执行状态，不修改已生成账单或释放占额。").setNegativeButton("取消",null).setPositiveButton("确认",(d,w)->{try{CreditInstallmentStore.setFlags(this,plan,paused,automatic);}catch(Exception e){error(e);return;}showDetail(plan.id);}).show();}
  private void execute(CreditInstallmentStore.Plan plan,CreditInstallmentStore.Item item){if(creating||reviewing)return;boolean early=item.dueAt>System.currentTimeMillis();LinearLayout form=form();TextView note=text("第 "+item.index+" 期：本金 ¥"+money(item.principal)+"，手续费 ¥"+money(item.fee)+"\n计划 "+date(item.dueAt,plan.zone)+"\n"+(early?"提前执行按当前时间入账。":"按计划日期入账。")+"信用账户余额会相应变化；这不是向银行发起扣款。",14,ink);form.addView(note);EditText reason=field(form,"历史更正原因（补录已出账周期时必填）","",false);new MaterialAlertDialogBuilder(this).setTitle(early?"提前执行下一期？":"执行下一期？").setView(scroll(form)).setNegativeButton("取消",null).setPositiveButton("确认执行",(d,w)->{try{CreditInstallmentStore.execute(this,plan,item.index,early,reason.getText().toString().trim());}catch(Exception e){error(e);return;}showDetail(plan.id);}).show();}
  private LinearLayout form(){LinearLayout view=col();view.setPadding(dp(20),0,dp(20),0);return view;}
  private EditText field(LinearLayout form,String title,String value,boolean number){TextView label=text(title,13,muted);label.setPadding(0,dp(8),0,0);form.addView(label);EditText input=new EditText(this);input.setSingleLine(true);input.setText(value);if(number)input.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);form.addView(input);return input;}
  private Spinner spinner(LinearLayout form,String title,List<String> labels){form.addView(text(title,13,muted));Spinner view=new Spinner(this);view.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,labels));form.addView(view);return view;}
  private ScrollView scroll(LinearLayout content){ScrollView scroll=new ScrollView(this);scroll.addView(content);return scroll;}
  private CheckBox check(LinearLayout form,String title,boolean selected){CheckBox box=new CheckBox(this);box.setText(title);box.setChecked(selected);form.addView(box);return box;}
  private void createForm(Draft previous){
    if(creating||reviewing)return;
    final CreditLedgerView.State state;final JSONObject original;final ArrayList<CreditStatementEngine.Bucket> buckets=new ArrayList<>();final ArrayList<String> bucketLabels=new ArrayList<>();final ArrayList<String> categoryIds=new ArrayList<>(),categoryLabels=new ArrayList<>();
    Map<String,CategoryStore.Category> categoryLookup=new HashMap<>();
    try(Ledger ledger=new Ledger(this)){SQLiteDatabase db=ledger.getWritableDatabase();original=sourceBillId.isEmpty()?null:CreditInstallmentStore.conversionSource(db,account,sourceBillId);state=CreditLedgerView.load(db,account);if(state.result==null||!state.pending.isEmpty())throw new IllegalStateException("请先在信用账期中完成期初、规则及待核对记录");for(CreditStatementEngine.Bucket bucket:state.result.buckets)if(bucket.closed&&bucket.remaining.signum()>0){buckets.add(bucket);bucketLabels.add((bucket.statementDate==null?"开账前已出账合计":bucket.statementDate+" 出账")+" · 剩余 ¥"+money(bucket.remaining));}categoryLookup=CategoryStore.byId(db);categoryIds.add("other");categoryLabels.add("其他");for(CategoryStore.Category cat:CategoryStore.list(db,"expenses")){if(!categoryIds.contains(cat.id)){categoryIds.add(cat.id);categoryLabels.add(cat.name);}}}catch(Exception e){error(e);return;}
    if(original!=null){String originalCategory=original.optString("category","other");if(originalCategory.trim().isEmpty())originalCategory="other";if(!categoryIds.contains(originalCategory)){categoryIds.add(originalCategory);categoryLabels.add("原分类 · "+CategoryStore.displayName(categoryLookup,originalCategory));}}
    LinearLayout form=form();if(original!=null)form.addView(text("转换原全额消费 ¥"+original.optString("amount")+"：原单归档并撤销其余额影响后，按预览重记分期。已有单期明细时请先核对，勿重复转换。",14,ink));Spinner kind=spinner(form,"分期类型",Arrays.asList("消费分期（尚未记录全额消费）","账单分期（抵减已出账应还）"));kind.setSelection(original!=null?0:previous!=null&&previous.kind.equals("statement")?1:0);kind.setEnabled(original==null);EditText name=field(form,"名称",previous==null?(original==null?"":conversionName(original)):previous.name,false),total=field(form,"本金总额（人民币）",original!=null?original.optString("amount"):(previous==null?"":money(previous.total)),true),fee=field(form,"手续费总额",previous==null?"0.00":money(previous.fee),true),count=field(form,"分期数 1–120",previous==null?"12":Integer.toString(previous.count),true),already=field(form,"已执行期数（跳过，不再次入账）",previous==null?"0":Integer.toString(previous.already),true);count.setInputType(InputType.TYPE_CLASS_NUMBER);already.setInputType(InputType.TYPE_CLASS_NUMBER);if(original!=null){total.setEnabled(false);already.setText("0");already.setEnabled(false);}
    String initialZone=previous==null?state.policy.optString("zone",ZoneId.systemDefault().getId()):previous.zone;long originalTime=previous==null?(original==null?System.currentTimeMillis():original.optLong("transactionTime")):previous.firstTime;String initialTime=date(originalTime,initialZone);EditText first=field(form,"首期时间 yyyy-MM-dd HH:mm",initialTime,false),zone=field(form,"分期时区",initialZone,false);TextView pick=text("选择首期日期和时间  ›",14,accent);pick.setPadding(0,dp(10),0,dp(10));form.addView(pick);pick.setOnClickListener(v->{try{ZoneId selectedZone=ZoneId.of(zone.getText().toString().trim());LocalDateTime current=LocalDateTime.parse(first.getText().toString().trim(),DATE_TIME);new DatePickerDialog(this,(picker,y,m,d)->new TimePickerDialog(this,(clock,h,minute)->first.setText(DATE_TIME.format(LocalDateTime.of(y,m+1,d,h,minute))),current.getHour(),current.getMinute(),true).show(),current.getYear(),current.getMonthValue()-1,current.getDayOfMonth()).show();}catch(Exception e){error(e);}});
    Spinner feeMode=spinner(form,"手续费收取方式",Arrays.asList("按月均摊","首期全额收取")),remainder=spinner(form,"余数计入",Arrays.asList("首期","末期","首期（月均金额四舍五入）","末期（月均金额四舍五入）"));feeMode.setSelection(previous!=null&&previous.feeMode.equals("first")?1:0);String[] remainderValues={"first","last","first_round","last_round"};if(previous!=null)remainder.setSelection(Math.max(0,Arrays.asList(remainderValues).indexOf(previous.remainder)));
    Spinner category=spinner(form,"本金分类",categoryLabels),feeCategory=spinner(form,"手续费分类",categoryLabels);if(previous==null&&original!=null){int position=categoryIds.indexOf(original.optString("category","other"));if(position>=0)category.setSelection(position);}if(previous!=null){category.setSelection(Math.max(0,categoryIds.indexOf(previous.category)));feeCategory.setSelection(Math.max(0,categoryIds.indexOf(previous.feeCategory)));}boolean defaultIncludePrincipal=previous!=null?previous.includePrincipal:(original!=null||kind.getSelectedItemPosition()==1);CheckBox includePrincipal=check(form,"未入账本金计入总欠款／占额",defaultIncludePrincipal),includeFee=check(form,"未入账手续费计入总欠款／占额",previous!=null&&previous.includeFee),automatic=check(form,"自动执行后续到期分期",previous!=null&&previous.automatic);
    Spinner source=spinner(form,"账单分期抵扣的已出账账期",bucketLabels.isEmpty()?Collections.singletonList("暂无可分期的已出账欠款"):bucketLabels);if(previous!=null)for(int i=0;i<buckets.size();i++)if(buckets.get(i).id.equals(previous.bucket))source.setSelection(i);final int[] lastKind={kind.getSelectedItemPosition()};Runnable sync=()->{int selectedKind=kind.getSelectedItemPosition();boolean statement=selectedKind==1;source.setEnabled(statement&&!buckets.isEmpty());already.setEnabled(!statement&&original==null);if(statement||original!=null)already.setText("0");if(selectedKind!=lastKind[0]){lastKind[0]=selectedKind;if(original==null)includePrincipal.setChecked(statement);}};kind.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onItemSelected(AdapterView<?> parent,View view,int position,long id){sync.run();}public void onNothingSelected(AdapterView<?> parent){}});sync.run();EditText remarks=field(form,"备注",previous==null?(original==null?"":original.optString("remarks","")):previous.remarks,false),reason=field(form,"历史更正原因（补录已出账周期时填写）",previous==null?"":previous.reason,false);TextView warning=text(original!=null?"转换不跳过期次，会按预览补记已经到期的分期；原记录仅归档，不能单独恢复。不向银行申请真实分期。":"创建时会生成已到期且未跳过的期次，即使未开启后续自动执行。已有全额记录请从原账单详情选择转换，避免重复。账单分期本金是债务重排，不重复计普通收支；手续费单独计支出。",12,muted);form.addView(warning);
    androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(this).setTitle("新建信用分期").setView(scroll(form)).setNegativeButton("取消",null).setPositiveButton("预览分期账单",null).create();dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{try{Draft next=new Draft();next.sourceBillId=sourceBillId;next.name=name.getText().toString().trim();next.kind=original!=null?"consume":kind.getSelectedItemPosition()==1?"statement":"consume";next.total=MoneyValues.parse(total.getText().toString(),false);next.fee=MoneyValues.parse(fee.getText().toString(),false);next.count=Integer.parseInt(count.getText().toString().trim());next.already=original!=null?0:Integer.parseInt(already.getText().toString().trim());next.zone=ZoneId.of(zone.getText().toString().trim()).getId();String inputTime=first.getText().toString().trim();if(inputTime.equals(initialTime)&&next.zone.equals(initialZone))next.firstTime=originalTime;else{LocalDateTime chosen=LocalDateTime.parse(inputTime,DATE_TIME);List<ZoneOffset> offsets=ZoneId.of(next.zone).getRules().getValidOffsets(chosen);if(offsets.size()!=1)throw new IllegalArgumentException("首期时间处于夏令时跳过或重复时段，请选择明确时间");next.firstTime=chosen.toInstant(offsets.get(0)).toEpochMilli();}next.feeMode=feeMode.getSelectedItemPosition()==1?"first":"monthly";next.remainder=remainderValues[remainder.getSelectedItemPosition()];next.includePrincipal=includePrincipal.isChecked();next.includeFee=includeFee.isChecked();next.automatic=automatic.isChecked();next.category=categoryIds.get(category.getSelectedItemPosition());next.feeCategory=categoryIds.get(feeCategory.getSelectedItemPosition());next.remarks=remarks.getText().toString().trim();next.reason=reason.getText().toString().trim();next.bucket=next.kind.equals("statement")&&!buckets.isEmpty()?buckets.get(source.getSelectedItemPosition()).id:"";if(next.name.isEmpty()||next.name.length()>120)throw new IllegalArgumentException("名称须为1–120字");if(next.kind.equals("statement")&&next.bucket.isEmpty())throw new IllegalArgumentException("当前没有可分期的已出账欠款");CreditInstallmentMath.preview(next.total,next.fee,next.count,next.already,next.firstTime,next.zone,next.feeMode,next.remainder);dialog.dismiss();preview=next;detailId=null;showPreview(next);}catch(Exception e){error(e);}}));dialog.show();
  }
  private List<CreditInstallmentMath.Period> base(Draft draft){return CreditInstallmentMath.preview(draft.total,draft.fee,draft.count,draft.already,draft.firstTime,draft.zone,draft.feeMode,draft.remainder);}
  private void showPreview(Draft draft){
    screen("预览信用分期",false);
    BigDecimal principal=BigDecimal.ZERO,fees=BigDecimal.ZERO;
    List<CreditInstallmentMath.Period> periods;
    try{periods=base(draft);}catch(Exception e){error(e);return;}
    LinearLayout hero=col();ui.pad(hero,16,14,16,14);hero.setBackground(ui.segmentedShape(primaryContainer,3));
    hero.addView(ui.label(draft.name,17,onPrimaryContainer,true));
    TextView hs=ui.label((draft.kind.equals("statement")?"账单分期":"消费分期")+" · 本金 ¥"+money(draft.total)+" · 手续费 ¥"+money(draft.fee)+"\n"+(draft.automatic?"后续自动执行":"后续手动执行")+" · "+draft.zone,12,onPrimaryContainer,false);
    hs.setPadding(0,dp(4),0,0);hero.addView(hs);
    LinearLayout.LayoutParams hLp=new LinearLayout.LayoutParams(-1,-2);hLp.bottomMargin=dp(10);body.addView(hero,hLp);

    body.addView(ui.sectionTitle("预览每期明细"));
    int pCount=periods.size();
    for(int i=0;i<pCount;i++){
      CreditInstallmentMath.Period period=periods.get(i);
      CreditInstallmentMath.Amounts changed=draft.changes.get(period.index);
      BigDecimal p=changed==null?period.principal:changed.principal,f=changed==null?period.fee:changed.fee;
      principal=principal.add(p);fees=fees.add(f);
      int mode=pCount==1?3:(i==0?0:(i==pCount-1?2:1));
      int gapDp=i+1<pCount?2:10;
      segmentedCard("第 "+period.index+" 期 · 本金 ¥"+money(p)+" · 费 ¥"+money(f),date(period.dueAt,draft.zone)+(period.skipped?" · 已执行，不再生成":" · 点击编辑金额"),mode,gapDp,()->editPeriod(draft,period,p,f));
    }
    segmentedCard("预览合计","本金 ¥"+money(principal)+" / ¥"+money(draft.total)+"\n手续费 ¥"+money(fees)+" / ¥"+money(draft.fee)+(principal.compareTo(draft.total)==0&&fees.compareTo(draft.fee)==0?"\n合计一致":"\n合计尚不一致，请继续调整后再创建"),3,10,null);
    segmentedCard("修改参数","返回修改本金、期数、日期或规则；逐期自定义金额会重置。",0,2,()->createForm(draft));
    segmentedCard(creating?"正在创建，请稍候":reviewing?"正在核对，请稍候":"确认创建分期","下一步核对当前账户余额、立即入账期次和占额。",2,0,creating||reviewing?null:()->confirmCreate(draft));
  }
  private void editPeriod(Draft draft,CreditInstallmentMath.Period period,BigDecimal principal,BigDecimal fee){if(creating||reviewing)return;LinearLayout form=form();EditText p=field(form,"本期本金",money(principal),true),f=field(form,"本期手续费",money(fee),true);androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(this).setTitle("编辑第 "+period.index+" 期").setView(scroll(form)).setNegativeButton("取消",null).setPositiveButton("保存预览",null).create();dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{try{draft.changes.put(period.index,new CreditInstallmentMath.Amounts(MoneyValues.parse(p.getText().toString(),false),MoneyValues.parse(f.getText().toString(),false)));}catch(Exception e){error(e);return;}dialog.dismiss();showPreview(draft);}));dialog.show();}
  private void confirmCreate(Draft draft){
    if(creating||reviewing)return;
    try{CreditInstallmentMath.override(base(draft),draft.changes,draft.total,draft.fee);}catch(Exception e){error(e);return;}
    reviewing=true;work.reviewing=true;work.preview=draft;work.detail=detailId;showPreview(draft);
    Map<Integer,CreditInstallmentMath.Amounts> changes=new HashMap<>(draft.changes);Retained task=work;android.content.Context context=getApplicationContext();String selectedAccount=account;
    new Thread(()->{
      try{
        final String fingerprint;
        try(Ledger ledger=new Ledger(context)){SQLiteDatabase db=ledger.getWritableDatabase();db.beginTransaction();try{CreditLedgerView.State state=CreditLedgerView.load(db,selectedAccount);if(state.result==null||!state.pending.isEmpty())throw new IllegalStateException("信用账期已变化，请先核对");if(draft.kind.equals("statement")){boolean found=false;for(CreditStatementEngine.Bucket bucket:state.result.buckets)if(bucket.id.equals(draft.bucket)&&bucket.closed&&draft.total.compareTo(bucket.remaining)<=0)found=true;if(!found)throw new IllegalArgumentException("分期本金超过当前源账期剩余欠款");}fingerprint=CreditInstallmentStore.fingerprint(db,selectedAccount);db.setTransactionSuccessful();}finally{db.endTransaction();}}
        CreditInstallmentStore.FinancialPreview financial=draft.sourceBillId.isEmpty()?CreditInstallmentStore.previewFinancial(context,selectedAccount,draft.name,draft.kind,draft.total,draft.fee,draft.count,draft.already,draft.firstTime,draft.zone,draft.feeMode,draft.remainder,draft.includePrincipal,draft.includeFee,draft.category,draft.feeCategory,draft.remarks,draft.bucket,draft.automatic,changes,fingerprint):CreditInstallmentStore.previewConversion(context,selectedAccount,draft.name,draft.kind,draft.total,draft.fee,draft.count,draft.already,draft.firstTime,draft.zone,draft.feeMode,draft.remainder,draft.includePrincipal,draft.includeFee,draft.category,draft.feeCategory,draft.remarks,draft.bucket,draft.automatic,changes,fingerprint,draft.sourceBillId);
        if(financial==null||financial.reviewToken==null||financial.reviewToken.isEmpty()||financial.generatedPeriods<0||financial.generatedPeriods>draft.count-draft.already)throw new IllegalStateException("财务预览未完整生成，请重新核对");
        task.review=new Review(draft,changes,financial);
      }catch(Exception failure){task.failure=failure;}
      finally{task.reviewing=false;task.dispatch();}
    },"review-credit-installment").start();
  }
  /** Results are consumed only by the currently resumed instance, never a destroyed window. */
  private void deliverResult(){
    if(!resumed||isFinishing()||isDestroyed()||work==null)return;
    creating=work.creating;reviewing=work.reviewing;
    if(creating||reviewing)return;
    if(work.createdId!=null){String id=work.createdId,message=work.successMessage==null?"分期已创建":work.successMessage;work.createdId=null;work.successMessage=null;work.failure=null;work.review=null;work.settlementReview=null;preview=null;work.preview=null;sourceBillId="";work.sourceBillId="";getIntent().removeExtra("source_bill_id");Toast.makeText(this,message,Toast.LENGTH_LONG).show();showDetail(id);return;}
    if(work.failure!=null){Exception failure=work.failure;work.failure=null;error(failure);render();return;}
    if(work.settlementReview!=null){SettlementReview review=work.settlementReview;work.settlementReview=null;if(!java.util.Objects.equals(detailId,review.draft.plan.id)){render();return;}showDetail(review.draft.plan.id);showSettlementConfirmation(review);return;}
    if(work.review!=null){Review review=work.review;work.review=null;if(preview!=review.draft){render();return;}showPreview(review.draft);showConfirmation(review);}
  }
  private void showConfirmation(Review reviewed){
    Draft draft=reviewed.draft;CreditInstallmentStore.FinancialPreview financial=reviewed.financial;LinearLayout form=form();
    StringBuilder message=new StringBuilder("信用账户账内余额 ¥").append(money(financial.beforeBalance)).append(" → ¥").append(money(financial.afterBalance)).append("\n本账户剩余未入账占额 ¥").append(money(financial.reserved)).append("\n本次立即入账 ").append(financial.generatedPeriods).append(" 期；后续").append(draft.automatic?"自动执行。":"手动执行。 ").append("\n此操作只记账，不向银行申请分期或发起还款。预览过期或账目变化后需要重新核对。");
    if(!draft.sourceBillId.isEmpty())message.append("\n原全额消费 ").append(draft.sourceBillId).append(" 将归档并撤销原余额影响；不保留双份支出。原单不能单独恢复，后续按分期管理处理。");
    if(draft.kind.equals("statement"))message.append("\n本次另将抵减所选已出账欠款 ¥").append(money(draft.total)).append("，后续本金按期重新进入账期，不重复计普通收支。");
    if(!financial.corrections.isEmpty()){message.append("\n需要追加以下账内历史更正，原快照会保留：");for(String correction:financial.corrections)message.append('\n').append(correction);}
    form.addView(text(message.toString(),14,ink));EditText reason=field(form,financial.corrections.isEmpty()?"更正原因（如无更正可留空）":"历史更正原因（必填）",draft.reason,false);
    androidx.appcompat.app.AlertDialog confirm=new MaterialAlertDialogBuilder(this).setTitle("创建已核对的分期？").setView(scroll(form)).setNegativeButton("返回预览",null).setPositiveButton("确认创建",null).create();
    confirm.setOnShowListener(v->confirm.getButton(-1).setOnClickListener(w->{if(creating||reviewing||preview!=draft)return;String note=reason.getText().toString().trim();if(note.length()>300||(!financial.corrections.isEmpty()&&note.isEmpty())){reason.setError("存在历史更正时请填写1–300字原因");return;}draft.reason=note;confirm.dismiss();performCreate(draft,reviewed.changes,financial.reviewToken);}));confirm.show();
  }
  private void performCreate(Draft draft,Map<Integer,CreditInstallmentMath.Amounts> changes,String reviewToken){
    if(creating||reviewing||preview!=draft)return;creating=true;work.creating=true;work.preview=draft;work.detail=detailId;showPreview(draft);
    Retained task=work;task.successMessage="分期已创建";android.content.Context context=getApplicationContext();String selectedAccount=account;
    new Thread(()->{try{task.createdId=draft.sourceBillId.isEmpty()?CreditInstallmentStore.create(context,selectedAccount,draft.name,draft.kind,draft.total,draft.fee,draft.count,draft.already,draft.firstTime,draft.zone,draft.feeMode,draft.remainder,draft.includePrincipal,draft.includeFee,draft.category,draft.feeCategory,draft.remarks,draft.bucket,draft.automatic,changes,draft.reason,reviewToken):CreditInstallmentStore.createFromBill(context,selectedAccount,draft.name,draft.kind,draft.total,draft.fee,draft.count,draft.already,draft.firstTime,draft.zone,draft.feeMode,draft.remainder,draft.includePrincipal,draft.includeFee,draft.category,draft.feeCategory,draft.remarks,draft.bucket,draft.automatic,changes,draft.reason,reviewToken,draft.sourceBillId);}catch(Exception failure){task.failure=failure;}finally{task.creating=false;task.dispatch();}},"create-credit-installment").start();
  }
  private void settlementForm(CreditInstallmentStore.Plan expected){
    if(creating||reviewing)return;
    final BigDecimal principal,contractFee;
    try(Ledger ledger=new Ledger(this)){BigDecimal p=BigDecimal.ZERO,f=BigDecimal.ZERO;boolean pending=false;for(CreditInstallmentStore.Item item:CreditInstallmentStore.periods(ledger.getWritableDatabase(),expected.id))if(item.status.equals("pending")){p=p.add(item.principal);f=f.add(item.fee);pending=true;}if(!pending)throw new IllegalStateException("没有可提前结清的剩余期次，请刷新查看");principal=p;contractFee=f;}catch(Exception e){error(e);showDetail(expected.id);return;}
    LinearLayout form=form();form.addView(text("剩余未入账本金 ¥"+money(principal)+"，合同手续费 ¥"+money(contractFee)+"。请按银行实际确认的提前结清条件填写，减免部分只释放未入账费用，不记作收入。额外违约费用另计支出。此操作仅记账，不向银行发起申请或还款。",14,ink));
    EditText charged=field(form,"本次实际收取的剩余合同手续费（0–¥"+money(contractFee)+"）",money(contractFee),true),extra=field(form,"额外违约费等费用", "0.00",true),reason=field(form,"提前结清原因（必填，最多300字）","提前结清分期",false);
    androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(this).setTitle("核对提前结清条件").setView(scroll(form)).setNegativeButton("取消",null).setPositiveButton("预览入账影响",null).create();dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{try{BigDecimal fee=MoneyValues.parse(charged.getText().toString(),false),penalty=MoneyValues.parse(extra.getText().toString(),false);String note=reason.getText().toString().trim();if(fee.compareTo(contractFee)>0)throw new IllegalArgumentException("实收合同手续费不能超过剩余合同费用，超出部分请填额外费用");if(note.isEmpty()||note.length()>300){reason.setError("请填写1–300字原因");return;}dialog.dismiss();prepareSettlement(new SettlementDraft(expected,fee,penalty,note));}catch(Exception e){error(e);}}));dialog.show();
  }
  private void prepareSettlement(SettlementDraft draft){
    if(creating||reviewing)return;reviewing=true;work.reviewing=true;preview=null;detailId=draft.plan.id;work.preview=null;work.detail=detailId;showDetail(detailId);Retained task=work;android.content.Context context=getApplicationContext();
    new Thread(()->{try{CreditInstallmentStore.SettlementPreview result=CreditInstallmentStore.previewSettlement(context,draft.plan,draft.chargedFee,draft.extraFee);if(result==null||result.financial==null||result.financial.reviewToken==null||result.financial.reviewToken.isEmpty())throw new IllegalStateException("提前结清预览未完整生成，请重新核对");task.settlementReview=new SettlementReview(draft,result);}catch(Exception failure){task.failure=failure;}finally{task.reviewing=false;task.dispatch();}},"review-installment-settlement").start();
  }
  private void showSettlementConfirmation(SettlementReview review){
    SettlementDraft draft=review.draft;CreditInstallmentStore.SettlementPreview result=review.result;CreditInstallmentStore.FinancialPreview financial=result.financial;LinearLayout form=form();StringBuilder note=new StringBuilder("本次合并入账本金 ¥").append(money(result.principal)).append("\n剩余合同手续费 ¥").append(money(result.contractFee)).append("：实收 ¥").append(money(result.chargedFee)).append("，减免 ¥").append(money(result.waivedFee)).append("\n额外费用 ¥").append(money(result.extraFee)).append("\n已入账余额 ¥").append(money(financial.beforeBalance)).append(" → ¥").append(money(financial.afterBalance)).append("\n本账户结清后未入账占额 ¥").append(money(financial.reserved)).append("\n原计划与已入账明细保留，剩余期次标记为合并结清，不会再次按期生成。实际向银行还款后，仍需另记信用还款。");if(!financial.corrections.isEmpty()){note.append("\n将保留旧版本并追加以下账内历史更正：");for(String correction:financial.corrections)note.append('\n').append(correction);}form.addView(text(note.toString(),14,ink));EditText reason=field(form,"结清及历史更正原因（必填）",draft.reason,false);
    androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(this).setTitle("确认提前结清入账？").setView(scroll(form)).setNegativeButton("返回核对",(d,w)->settlementForm(draft.plan)).setPositiveButton("确认合并入账",null).create();dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{if(creating||reviewing)return;String value=reason.getText().toString().trim();if(value.isEmpty()||value.length()>300){reason.setError("请填写1–300字原因");return;}draft.reason=value;dialog.dismiss();performSettlement(draft,financial.reviewToken);}));dialog.show();
  }
  private void performSettlement(SettlementDraft draft,String token){
    if(creating||reviewing)return;creating=true;work.creating=true;preview=null;detailId=draft.plan.id;work.preview=null;work.detail=detailId;work.successMessage="提前结清已入账，实际还款请另记信用还款";showDetail(detailId);Retained task=work;android.content.Context context=getApplicationContext();
    new Thread(()->{try{CreditInstallmentStore.settle(context,draft.plan,draft.chargedFee,draft.extraFee,draft.reason,token);task.createdId=draft.plan.id;}catch(Exception failure){task.failure=failure;}finally{task.creating=false;task.dispatch();}},"save-installment-settlement").start();
  }

}
