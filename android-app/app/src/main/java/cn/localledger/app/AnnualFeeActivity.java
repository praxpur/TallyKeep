package cn.localledger.app;

import android.Manifest;
import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import com.airbnb.lottie.LottieAnimationView;
import com.airbnb.lottie.LottieDrawable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** User-reviewed fee eligibility; never declares a bank fee actually waived. */
public final class AnnualFeeActivity extends Activity {
  private static final int NOTIFICATIONS=4573;
  private SettingsUi ui;
  private String account;
  private LinearLayout body;
  private int background,surface,ink,muted,accent,primaryContainer,onPrimaryContainer,amountGreen,amountRed;
  private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
  private LinearLayout column(){LinearLayout view=new LinearLayout(this);view.setOrientation(LinearLayout.VERTICAL);return view;}
  private TextView text(String value,int size,int color){TextView view=new TextView(this);view.setText(value);view.setTextSize(size);view.setTextColor(color);return view;}
  private int withAlpha(int color, int alpha){return (color & 0x00FFFFFF) | (alpha << 24);}
  private String money(BigDecimal value){return value.setScale(2,java.math.RoundingMode.HALF_UP).toPlainString();}
  private String kind(String metric){return metric.equals("amount")?"交易金额":metric.equals("count")?"交易次数":"交易月数";}
  @Override protected void onCreate(Bundle saved){AppearanceSettings.apply(this);super.onCreate(saved);account=getIntent().getStringExtra("account_id");if(account==null||account.trim().isEmpty()){Toast.makeText(this,"缺少信用账户",Toast.LENGTH_LONG).show();finish();return;}show();}
  @Override protected void onResume(){super.onResume();if(AppearanceSettings.refreshIfChanged(this))return;if(body!=null&&!isFinishing())show();}
  private void screen(boolean showFab){
    ui=SettingsUi.create(this);
    background=ui.background;
    surface=ui.surface;
    ink=ui.text;
    muted=ui.muted;
    accent=ui.accent;
    primaryContainer=Color.parseColor(ui.dark?"#184974":"#D1E4FF");
    onPrimaryContainer=Color.parseColor(ui.dark?"#D1E4FF":"#184974");
    amountGreen=Color.parseColor(ui.dark?"#5DD4B1":"#0D7A5F");
    amountRed=Color.parseColor(ui.dark?"#FFB4AB":"#BA1A1A");
    LinearLayout root=ui.applyWindow();
    setContentView(root);
    root.addView(ui.toolbar("年费达标管理", this::finish));
    FrameLayout stage=new FrameLayout(this);
    root.addView(stage,new LinearLayout.LayoutParams(-1,0,1));
    ScrollView scroll=new ScrollView(this);
    scroll.setClipToPadding(false);
    body=column();
    body.setPadding(dp(12),dp(8),dp(12),dp(showFab?88:24));
    scroll.addView(body);
    stage.addView(scroll,new LinearLayout.LayoutParams(-1,-1));
    if(showFab){
      ExtendedFloatingActionButton fab=new ExtendedFloatingActionButton(this);
      fab.setText("设置年费门槛");
      fab.setIconResource(R.drawable.reference_ic_action_add);
      fab.setIconTint(ColorStateList.valueOf(onPrimaryContainer));
      fab.setTextColor(onPrimaryContainer);
      fab.setBackgroundTintList(ColorStateList.valueOf(primaryContainer));
      fab.setRippleColor(ColorStateList.valueOf(withAlpha(accent,30)));
      fab.setOnClickListener(v->configure(null));
      FrameLayout.LayoutParams fabLp=new FrameLayout.LayoutParams(-2,-2);
      fabLp.gravity=Gravity.BOTTOM|Gravity.END;
      fabLp.setMargins(dp(16),dp(16),dp(16),dp(16));
      stage.addView(fab,fabLp);
    }
  }
  private void segmentedCard(String title,String detail,int mode,int gapDp,Runnable action){
    LinearLayout box=column();box.setPadding(dp(16),dp(14),dp(16),dp(14));
    box.setBackground(ui.segmentedShape(surface,mode));
    LinearLayout row=ui.row();
    LinearLayout col=column();
    col.addView(ui.label(title,15,ink,true));
    if(detail!=null&&!detail.isEmpty()){TextView note=ui.label(detail,12,muted,false);note.setPadding(0,dp(4),0,0);col.addView(note);}
    row.addView(col,new LinearLayout.LayoutParams(0,-2,1));
    if(action!=null){row.addView(ui.label("›",22,muted,false));box.setClickable(true);box.setFocusable(true);box.setOnClickListener(v->action.run());}
    box.addView(row);
    LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(gapDp);body.addView(box,lp);
  }
  private void error(Exception error){Toast.makeText(this,error.getMessage()==null?"操作未完成，请重试":error.getMessage(),Toast.LENGTH_LONG).show();}
  private ScrollView scroll(LinearLayout form){ScrollView view=new ScrollView(this);view.addView(form);return view;}
  private LinearLayout form(){LinearLayout form=column();form.setPadding(dp(20),0,dp(20),0);return form;}
  private EditText field(LinearLayout form,String label,String initial,int type){TextView title=text(label,14,muted);title.setPadding(0,dp(10),0,0);form.addView(title);EditText input=new EditText(this);input.setSingleLine(true);input.setInputType(type);input.setText(initial);form.addView(input);return input;}
  private void show(){
    AnnualFeeStore.Rule rule=null;
    Exception loadError=null;
    try(Ledger ledger=new Ledger(this)){
      SQLiteDatabase db=ledger.getWritableDatabase();
      rule=AnnualFeeStore.read(db,account);
    }catch(Exception e){loadError=e;}
    screen(rule==null && loadError==null);
    if(loadError!=null){
      error(loadError);
      segmentedCard("年费资料读取未完成",loadError.getMessage(),3,0,null);
      return;
    }
    try(Ledger ledger=new Ledger(this)){
      SQLiteDatabase db=ledger.getWritableDatabase();
      if(rule==null){
        LinearLayout empty=column();empty.setGravity(Gravity.CENTER_HORIZONTAL);ui.pad(empty,24,36,24,36);
        LottieAnimationView lottie=new LottieAnimationView(this);lottie.setAnimation("reference_puzzle.json");lottie.setRepeatCount(LottieDrawable.INFINITE);lottie.playAnimation();
        empty.addView(lottie,new LinearLayout.LayoutParams(dp(180),dp(180)));
        ui.gap(empty,12);
        TextView emptyTitle=ui.label("尚未设置年费门槛",14,muted,false);emptyTitle.setGravity(Gravity.CENTER);empty.addView(emptyTitle);
        ui.gap(empty,4);
        TextView emptySub=ui.label("按银行条件选择交易金额、次数或月数；交易须由你明确选入，不自动认定符合条件。",12,muted,false);emptySub.setGravity(Gravity.CENTER);empty.addView(emptySub);
        body.addView(empty);
      }else{
        AnnualFeeStore.Progress progress=AnnualFeeStore.progress(db,rule);
        String unit=rule.metric.equals("amount")?"元":rule.metric.equals("count")?"次":"个月";
        segmentedCard("本周期门槛",progress.start+" 至 "+progress.end+"（不含结束日）\n"+kind(rule.metric)+"满 "+rule.target+unit+"\n时区 "+rule.zone,0,2,null);
        String status=!progress.started?"周期尚未开始":progress.missingCount>0?"存在失效交易，需核对":progress.met?"账内门槛已达标":"账内门槛尚未达标";
        int statusColor=!progress.started?muted:progress.missingCount>0?amountRed:progress.met?amountGreen:accent;
        BigDecimal actual=rule.metric.equals("amount")?progress.amount:new BigDecimal(rule.metric.equals("count")?progress.count:progress.months);
        BigDecimal remaining=new BigDecimal(rule.target).subtract(actual).max(BigDecimal.ZERO);

        LinearLayout statusCard=column();ui.pad(statusCard,16,14,16,14);statusCard.setBackground(ui.segmentedShape(surface,2));
        LinearLayout statusHeader=ui.row();
        statusHeader.addView(ui.label("达标进度",15,ink,true),new LinearLayout.LayoutParams(0,-2,1));
        TextView statusBadge=ui.label(status,11,statusColor,true);
        statusBadge.setBackground(ui.shape(withAlpha(statusColor,28),8f));
        ui.pad(statusBadge,8,3,8,3);
        statusHeader.addView(statusBadge);
        statusCard.addView(statusHeader);
        TextView statusDetail=ui.label("已选交易金额 ¥"+money(progress.amount)+"\n有效交易 "+progress.count+" 次 · "+progress.months+" 个自然月\n距所设门槛还需 "+(rule.metric.equals("amount")?money(remaining):remaining.stripTrailingZeros().toPlainString())+unit+"\n此结果须以银行确认的免年费条件为准。",12,muted,false);
        statusDetail.setPadding(0,dp(6),0,0);
        statusCard.addView(statusDetail);
        LinearLayout.LayoutParams scLp=new LinearLayout.LayoutParams(-1,-2);scLp.bottomMargin=dp(10);body.addView(statusCard,scLp);

        body.addView(ui.sectionTitle("达标管理"));
        final AnnualFeeStore.Rule currentRule=rule;
        segmentedCard("选择合格交易","手动核实银行条件后选入本周期交易；没有自动全选。",0,2,()->choose(currentRule));
        segmentedCard("编辑门槛与提醒",(rule.netRefunds?"按关联退款后的净额统计":"按原交易金额统计，不扣关联退款")+"\n达标通知"+(rule.reminder?"已开启":"已关闭"),progress.missingCount>0?1:2,progress.missingCount>0?2:10,()->configure(currentRule));
        if(progress.missingCount>0){
          segmentedCard("清理失效交易关联",progress.missingCount+" 条本周期选择记录已失效，不参与达标判断。只移除选择关系，不删除账单。",2,10,()->new MaterialAlertDialogBuilder(this).setTitle("清理失效关联？").setMessage("仅移除已删除或不再符合账户与交易类型的选择关系，账单保持不变。").setNegativeButton("取消",null).setPositiveButton("清理",(dialog,which)->{try{AnnualFeeStore.removeMissing(this,currentRule);}catch(Exception e){error(e);return;}show();}).show());
        }
      }
      segmentedCard("统计说明","这只是账内门槛估算，不代表银行已经免除年费。合格交易由你核实并选择。净额规则会扣减截至目前的关联退款，不区分退款到账账户；净额为零的交易不计次数和月份。交易月数按交易日期所在的自然月去重；任意日起算的一年可能跨13个自然月，此规则不自动等同银行计月方式。",3,0,null);
    }catch(Exception e){error(e);segmentedCard("年费资料读取未完成",e.getMessage(),3,0,null);}
  }
  private void configure(AnnualFeeStore.Rule expected){LinearLayout form=form();EditText start=field(form,"首个年费周期起始日（yyyy-MM-dd）",expected==null?LocalDate.now().toString():expected.startDate,InputType.TYPE_CLASS_DATETIME|InputType.TYPE_DATETIME_VARIATION_DATE);TextView date=text("选择起始日期  ›",14,accent);date.setPadding(0,dp(8),0,dp(8));date.setOnClickListener(v->{LocalDate initial;try{initial=LocalDate.parse(start.getText().toString().trim());}catch(Exception e){initial=LocalDate.now();}new DatePickerDialog(this,(picker,y,m,d)->start.setText(LocalDate.of(y,m+1,d).toString()),initial.getYear(),initial.getMonthValue()-1,initial.getDayOfMonth()).show();});form.addView(date);EditText zone=field(form,"周期时区",expected==null?ZoneId.systemDefault().getId():expected.zone,InputType.TYPE_CLASS_TEXT);form.addView(text("免年费门槛类型",14,muted));Spinner metric=new Spinner(this);metric.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"交易金额","交易次数","交易月数"}));metric.setSelection(expected==null||expected.metric.equals("amount")?0:expected.metric.equals("count")?1:2);form.addView(metric);EditText target=field(form,"门槛：金额／整数次数／1–12个月",expected==null?"":expected.target,InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);CheckBox net=new CheckBox(this);net.setText("扣减截至当前的关联退款净额（不区分到账账户）");net.setChecked(expected==null||expected.netRefunds);form.addView(net);CheckBox reminder=new CheckBox(this);reminder.setText("账内门槛达标后通知提醒");reminder.setChecked(expected!=null&&expected.reminder);form.addView(reminder);TextView note=text("更改门槛或退款规则后会重算进度，已选交易关系仍保留；不会修改交易或向银行提交免年费申请。提醒需要系统通知权限。",12,muted);note.setPadding(0,dp(10),0,0);form.addView(note);androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(this).setTitle("设置年费门槛").setView(scroll(form)).setNegativeButton("取消",null).setPositiveButton("核对",null).create();dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{try{final String dateValue=LocalDate.parse(start.getText().toString().trim()).toString(),zoneValue=ZoneId.of(zone.getText().toString().trim()).getId(),metricValue=new String[]{"amount","count","months"}[metric.getSelectedItemPosition()],targetValue=target.getText().toString().trim();final boolean netValue=net.isChecked(),notifyValue=reminder.isChecked();BigDecimal goal=MoneyValues.parse(targetValue,false);if(goal.signum()<=0)throw new IllegalArgumentException("门槛须大于零");if(!metricValue.equals("amount")&&(goal.stripTrailingZeros().scale()>0||goal.compareTo(new BigDecimal(metricValue.equals("months")?12:1000000))>0))throw new IllegalArgumentException("次数须为整数，月份须为1–12");new MaterialAlertDialogBuilder(this).setTitle("保存这项门槛？").setMessage("周期起点 "+dateValue+"\n"+kind(metricValue)+"满 "+goal.toPlainString()+"\n"+(netValue?"按关联退款后净额":"按原交易金额")+"\n达标提醒"+(notifyValue?"开启":"关闭")+"。合格交易仍须由你选择。").setNegativeButton("返回核对",null).setPositiveButton("确认保存",(confirm,which)->{try{AnnualFeeStore.save(this,account,dateValue,zoneValue,metricValue,targetValue,netValue,notifyValue,expected==null?-1:expected.revision);}catch(Exception e){error(e);return;}dialog.dismiss();show();if(notifyValue)notificationPermission();}).show();}catch(Exception e){error(e);}}));dialog.show();}
  private void notificationPermission(){if(Build.VERSION.SDK_INT>=33&&ContextCompat.checkSelfPermission(this,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFICATIONS);}else if(!NotificationManagerCompat.from(this).areNotificationsEnabled())Toast.makeText(this,"系统通知已关闭，无法收到年费达标提醒",Toast.LENGTH_LONG).show();}
  private void choose(AnnualFeeStore.Rule rule){final List<AnnualFeeStore.Choice> choices;try(Ledger ledger=new Ledger(this)){choices=AnnualFeeStore.choices(ledger.getWritableDatabase(),rule);}catch(Exception e){error(e);return;}if(choices.isEmpty()){new MaterialAlertDialogBuilder(this).setTitle("本周期没有可选交易").setMessage("只列出该信用账户明确关联的人民币支出；未关联、退款单、转账及已删除记录不列入。起始周期尚未来临时也可能没有交易。").setPositiveButton("关闭",null).show();return;}Set<String> selected=new HashSet<>();LinearLayout form=form();TextView note=text("仅选你已核实符合银行免年费条件的交易。选入不会修改原账单。原消费转换分期后仍可作为原银行交易核对；请勿重复选择原额与对应分期本金，除非已核实银行按相应交易计算。",13,muted);form.addView(note);for(AnnualFeeStore.Choice choice:choices){CheckBox box=new CheckBox(this);box.setText(choice.label);box.setChecked(choice.selected);if(choice.selected)selected.add(choice.id);box.setOnCheckedChangeListener((button,checked)->{if(checked)selected.add(choice.id);else selected.remove(choice.id);});form.addView(box);}androidx.appcompat.app.AlertDialog dialog=new MaterialAlertDialogBuilder(this).setTitle("选择本周期合格交易").setView(scroll(form)).setNegativeButton("取消",null).setPositiveButton("保存选择",null).create();dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(w->{try{AnnualFeeStore.select(this,rule,new HashSet<>(selected));}catch(Exception e){error(e);return;}dialog.dismiss();show();}));dialog.show();}
 @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){super.onRequestPermissionsResult(request,permissions,grants);for(String permission:permissions)if(Manifest.permission.POST_NOTIFICATIONS.equals(permission))CreditDueReminders.requestCheck(this);}

}
