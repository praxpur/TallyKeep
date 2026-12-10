package cn.localledger.app;

import android.app.Activity;
import android.app.Dialog;
import android.database.Cursor;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.*;
import androidx.core.view.WindowInsetsControllerCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.*;

/** Refund form dimensions follow detail_refund_activity.xml and widget_keyboard.xml. */
final class RefundEditor {
  private final Activity activity;
  private final Runnable changed;
  private RefundStore.Quote quote;
  private org.json.JSONObject expectedRefund;
  private final AmountInput input=new AmountInput();
  private final Calendar received=Calendar.getInstance();
  private final boolean dark;
  private final int ink,muted,background,low,surface;
  private String requestId=UUID.randomUUID().toString(),account,remarks="";
  private Dialog dialog;
  private TextView amount,remaining,accountValue,dateValue,timeValue,remarkValue,saveKey;
  private CheckBox lock,installmentAcknowledged;
  private LinearLayout operators;
  private boolean saving;

  RefundEditor(Activity activity,RefundStore.Quote quote,Runnable changed){this(activity,quote,null,changed);}
  RefundEditor(Activity activity,RefundStore.Editing editing,Runnable changed){this(activity,editing.quote,editing.refund,changed);}
  private RefundEditor(Activity activity,RefundStore.Quote quote,org.json.JSONObject refund,Runnable changed){
    this.activity=activity;this.quote=quote;this.changed=changed;
    dark=(activity.getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES;
    ink=dark?0xffe1e2e8:0xff191c20;muted=dark?0xffc3c7cf:0xff42474e;background=dark?0xff101418:0xfff8f9ff;
    low=dark?0xff191c20:0xfff2f3f9;surface=dark?0xff1d2024:0xffeceef4;
    account=RefundPreferences.account(activity,direction(),quote.original.optString("accountId",""));
    expectedRefund=refund;if(refund!=null){requestId=refund.optString("billId");account=refund.optString("accountId","");remarks=refund.optString("remarks");received.setTimeInMillis(refund.optLong("transactionTime"));input.set(new BigDecimal(refund.optString("amount")));}
  }
  private String direction(){return quote.original.optString("transactionType");}
  private boolean returnedIncome(){return direction().equals("income");}
  private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
  private LinearLayout column(){LinearLayout view=new LinearLayout(activity);view.setOrientation(LinearLayout.VERTICAL);return view;}
  private TextView text(String value,int size,int color){TextView view=new IconTextView(activity);view.setText(value);view.setTextSize(size);view.setTextColor(color);return view;}
  private GradientDrawable shape(int color,int radius){GradientDrawable result=new GradientDrawable();result.setColor(color);result.setCornerRadius(dp(radius));return result;}
  private void refresh(){
    amount.setText(input.display());remaining.setText("原单 ¥"+money(quote.original.optString("amount"))+(expectedRefund==null?" · 已退 ¥":" · 其他已退 ¥")+money(quote.refunded.toPlainString())+(expectedRefund==null?" · 剩余 ¥":" · 本笔最多 ¥")+money(quote.remaining.toPlainString()));
    accountValue.setText(accountName());dateValue.setText(new SimpleDateFormat("yyyy-MM-dd",Locale.CHINA).format(received.getTime()));
    timeValue.setText(new SimpleDateFormat("HH:mm",Locale.CHINA).format(received.getTime()));remarkValue.setText(remarks.isEmpty()?"添加备注":remarks);
  }
  private String money(String value){return new BigDecimal(value).setScale(2).toPlainString();}
  void show(){
    LinearLayout root=column();root.setBackgroundColor(background);SystemBars.apply(root);
    LinearLayout toolbar=new LinearLayout(activity);toolbar.setGravity(Gravity.CENTER_VERTICAL);
    TextView back=text("",22,ink);icon(back,R.drawable.manual_entry_back,ink);back.setGravity(Gravity.CENTER);back.setContentDescription("返回");back.setOnClickListener(v->dialog.dismiss());toolbar.addView(back,new LinearLayout.LayoutParams(dp(56),dp(56)));
    TextView title=text(expectedRefund!=null?"编辑退款":returnedIncome()?"退回收入":"退款",20,ink);toolbar.addView(title,new LinearLayout.LayoutParams(0,-2,1));root.addView(toolbar);
    ScrollView scroll=new ScrollView(activity);scroll.setFillViewport(true);scroll.setVerticalScrollBarEnabled(false);GradientDrawable scrollBackground=shape(low,0);float radius=dp(24);scrollBackground.setCornerRadii(new float[]{0,0,0,0,radius,radius,radius,radius});scroll.setBackground(scrollBackground);
    LinearLayout content=column();content.setPadding(0,dp(16),0,dp(16));scroll.addView(content);
    TextView amountTitle=text("退款金额",16,ink);amountTitle.setGravity(Gravity.CENTER);content.addView(amountTitle);
    amount=text("0.00",32,ink);amount.setGravity(Gravity.CENTER);amount.setSingleLine(true);amount.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(activity,R.font.manual_entry_number));amount.setContentDescription("退款金额，由下方键盘输入");
    LinearLayout.LayoutParams amountParams=new LinearLayout.LayoutParams(-1,-2);amountParams.topMargin=dp(4);amountParams.bottomMargin=dp(24);content.addView(amount,amountParams);
    remaining=text("",11,muted);remaining.setGravity(Gravity.CENTER);remaining.setPadding(dp(16),0,dp(16),dp(12));content.addView(remaining);
    LinearLayout accounts=card(content,0);accountValue=option(accounts,returnedIncome()?"转出账户":"转入账户",this::chooseAccount);
    LinearLayout details=card(content,12);dateValue=option(details,"退款日期",this::chooseDate);timeValue=option(details,"退款时间",this::chooseTime);remarkValue=option(details,"备注",this::editRemark);
    SettingsUi ui=SettingsUi.create(activity);
    lock=new CheckBox(activity);lock.setText(returnedIncome()?"锁定退款转出账户":"锁定退款转入账户");lock.setTextColor(ink);lock.setButtonTintList(BudgetUiKit.checkTintList(ui));lock.setChecked(RefundPreferences.locked(activity,direction()));
    LinearLayout lockRow=new LinearLayout(activity);lockRow.setGravity(Gravity.CENTER_VERTICAL);lockRow.setPadding(dp(16),dp(4),dp(8),0);lockRow.addView(lock,new LinearLayout.LayoutParams(0,-2,1));
    TextView help=text("ⓘ",20,muted);help.setGravity(Gravity.CENTER);help.setContentDescription("锁定退款账户说明");help.setOnClickListener(v->new MaterialAlertDialogBuilder(activity).setTitle("锁定退款账户")
        .setMessage(returnedIncome()?"勾选后，后续收入退款固定使用此次选择的账户转出；不勾选则默认使用原账户。":"勾选后，后续支出退款固定转入此次选择的账户；不勾选则默认退回原账户。")
        .setPositiveButton("知道了",null).show());lockRow.addView(help,new LinearLayout.LayoutParams(dp(48),dp(48)));content.addView(lockRow);
    if(!quote.original.optString("creditInstallmentId").isEmpty()){
      installmentAcknowledged=new CheckBox(activity);installmentAcknowledged.setText(InstallmentRefundPolicy.NOTE+"\n我已核对本次仅退回已入账金额");installmentAcknowledged.setTextColor(ink);installmentAcknowledged.setButtonTintList(BudgetUiKit.checkTintList(ui));installmentAcknowledged.setPadding(dp(16),dp(8),dp(16),0);content.addView(installmentAcknowledged);
    }
    root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));root.addView(keyboard(),new LinearLayout.LayoutParams(-1,dp(240)));
    dialog=new Dialog(activity,R.style.AppTheme);dialog.setContentView(root);
    dialog.setOnShowListener(v->{Window window=dialog.getWindow();if(window!=null){window.setBackgroundDrawableResource(android.R.color.transparent);window.setLayout(-1,-1);window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);window.setStatusBarColor(background);window.setNavigationBarColor(background);WindowInsetsControllerCompat controller=new WindowInsetsControllerCompat(window,window.getDecorView());controller.setAppearanceLightStatusBars(!dark);controller.setAppearanceLightNavigationBars(!dark);}});
    refresh();dialog.show();
  }
  private LinearLayout card(LinearLayout parent,int margin){LinearLayout box=column();box.setBackground(shape(surface,16));LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.setMargins(dp(8),dp(margin),dp(8),0);parent.addView(box,params);return box;}
  private TextView option(LinearLayout card,String title,Runnable action){
    LinearLayout row=new LinearLayout(activity);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(16),dp(16),dp(12),dp(16));row.setMinimumHeight(dp(52));
    TextView label=text(title,15,ink);label.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL));row.addView(label);TextView value=text("",14,muted);value.setGravity(Gravity.END);value.setMaxLines(1);value.setEllipsize(android.text.TextUtils.TruncateAt.END);value.setPadding(dp(16),0,dp(2),0);row.addView(value,new LinearLayout.LayoutParams(0,-2,1));
    TextView arrow=text("",20,muted);icon(arrow,R.drawable.refund_ic_arrow_right_small,muted);row.addView(arrow,new LinearLayout.LayoutParams(dp(12),dp(12)));row.setClickable(true);row.setFocusable(true);row.setOnClickListener(v->action.run());card.addView(row);return value;
  }
  private void chooseDate(){new android.app.DatePickerDialog(activity,(picker,y,m,d)->{received.set(Calendar.DAY_OF_MONTH,1);received.set(Calendar.YEAR,y);received.set(Calendar.MONTH,m);received.set(Calendar.DAY_OF_MONTH,d);refresh();},received.get(Calendar.YEAR),received.get(Calendar.MONTH),received.get(Calendar.DAY_OF_MONTH)).show();}
  private void chooseTime(){new android.app.TimePickerDialog(activity,(picker,h,m)->{received.set(Calendar.HOUR_OF_DAY,h);received.set(Calendar.MINUTE,m);received.set(Calendar.SECOND,0);received.set(Calendar.MILLISECOND,0);refresh();},received.get(Calendar.HOUR_OF_DAY),received.get(Calendar.MINUTE),true).show();}
  private String accountName(){if(account.isEmpty())return "不关联账户";try(Ledger ledger=new Ledger(activity);Cursor cursor=ledger.getReadableDatabase().rawQuery("SELECT name FROM asset_accounts WHERE id=?",new String[]{account})){if(cursor.moveToFirst())return cursor.getString(0);}return "账户已移除，请重新选择";}
  private void chooseAccount(){
    ArrayList<String> ids=new ArrayList<>(),names=new ArrayList<>();ids.add("");names.add("不关联账户");
    try(Ledger ledger=new Ledger(activity)){AccountProfiles.ensure(ledger.getWritableDatabase());try(Cursor cursor=ledger.getReadableDatabase().rawQuery("SELECT a.id,a.name FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE p.currency IS NULL OR p.currency='' OR p.currency='CNY' ORDER BY a.sort_order,a.rowid",null)){while(cursor.moveToNext()){ids.add(cursor.getString(0));names.add(cursor.getString(1));}}}
    catch(Exception e){error(e);return;}
    new MaterialAlertDialogBuilder(activity).setTitle(returnedIncome()?"退款转出账户":"退款转入账户").setSingleChoiceItems(names.toArray(new String[0]),ids.indexOf(account),(d,index)->{account=ids.get(index);refresh();d.dismiss();}).setNegativeButton("取消",null).show();
  }
  private void editRemark(){
    SettingsUi ui=SettingsUi.create(activity);
    LinearLayout form=column();form.setPadding(dp(20),dp(8),dp(20),0);EditText field=new EditText(activity);field.setHint("退款备注");field.setText(remarks);field.setMinLines(2);BudgetUiKit.styleEditText(field,ui);form.addView(field);
    MaterialButton common=new MaterialButton(activity);common.setText("常用备注");BudgetUiKit.styleOutlinedButton(common,ui,ui.accent,BudgetUiKit.outlineVariantColor(ui));common.setCornerRadius(dp(20));common.setOnClickListener(v->CommonRemarks.choose(activity,field));
    LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);cp.topMargin=dp(10);form.addView(common,cp);
    new MaterialAlertDialogBuilder(activity).setTitle("备注").setView(form).setNegativeButton("取消",null).setPositiveButton("确定",(d,w)->{remarks=field.getText().toString().trim();refresh();}).show();
  }
  private LinearLayout keyboard(){
    LinearLayout keys=new LinearLayout(activity);keys.setPadding(0,dp(8),0,dp(8));keys.setBaselineAligned(false);
    LinearLayout digits=column();digits.setPadding(dp(8),0,dp(8),0);String[][] rows={{"1","2","3"},{"4","5","6"},{"7","8","9"},{"计算","0","."}};
    for(String[] labels:rows){LinearLayout row=new LinearLayout(activity);for(int i=0;i<labels.length;i++){String key=labels[i];TextView button=key(key,low,ink,30);LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-1,1);if(i==1)params.setMargins(dp(8),0,dp(8),0);row.addView(button,params);if(key.equals("计算")){button.setText("");icon(button,R.drawable.manual_entry_calculate,ink);button.setContentDescription("计算器");button.setOnClickListener(v->toggleCalculator());}else button.setOnClickListener(v->{try{input.digit(key);refresh();}catch(Exception e){error(e);}});}digits.addView(row,new LinearLayout.LayoutParams(-1,0,1));}
    keys.addView(digits,new LinearLayout.LayoutParams(0,-1,1));operators=column();operators.setVisibility(View.GONE);for(String operator:new String[]{"+","−","×","÷"}){TextView button=key(operator,low,ink,30);button.setOnClickListener(v->{try{input.operation(operator);refresh();}catch(Exception e){error(e);}});operators.addView(button,new LinearLayout.LayoutParams(-1,0,1));}LinearLayout.LayoutParams operatorParams=new LinearLayout.LayoutParams(dp(48),-1);operatorParams.rightMargin=dp(8);keys.addView(operators,operatorParams);
    int tertiaryContainer=dark?0xff52405f:0xfff2daff;int onTertiaryContainer=dark?0xfff2daff:0xff251432;
    int primaryContainer=dark?0xff184974:0xffd1e4ff;int onPrimaryContainer=dark?0xffd1e4ff:0xff184974;
    LinearLayout actions=column();TextView delete=key("",tertiaryContainer,onTertiaryContainer,30);icon(delete,R.drawable.manual_entry_backspace,onTertiaryContainer);delete.setContentDescription("删除一位，长按清空");delete.setOnClickListener(v->{input.backspace();refresh();});delete.setOnLongClickListener(v->{input.clear();refresh();return true;});actions.addView(delete,new LinearLayout.LayoutParams(-1,0,1));
    TextView again=key("再记",primaryContainer,onPrimaryContainer,30);again.setTextSize(14);again.setOnClickListener(v->save(true));actions.addView(again,new LinearLayout.LayoutParams(-1,0,1));saveKey=key("保存",primaryContainer,onPrimaryContainer,16);saveKey.setTextSize(14);saveKey.setOnClickListener(v->{if(operators.getVisibility()==View.VISIBLE){try{input.finish();refresh();toggleCalculator();}catch(Exception e){error(e);}}else save(false);});actions.addView(saveKey,new LinearLayout.LayoutParams(-1,0,2));LinearLayout.LayoutParams actionParams=new LinearLayout.LayoutParams(dp(68),-1);actionParams.rightMargin=dp(8);keys.addView(actions,actionParams);return keys;
  }
  private TextView key(String value,int color,int textColor,int radius){TextView button=text(value,20,textColor);button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,20);button.setGravity(Gravity.CENTER);GradientDrawable rounded=shape(color,radius);android.graphics.drawable.InsetDrawable inset=new android.graphics.drawable.InsetDrawable(rounded,0,dp(4),0,dp(4));button.setBackground(inset);button.setClickable(true);button.setFocusable(true);if(value.matches("[0-9.]"))button.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(activity,R.font.manual_entry_number));return button;}
  private void icon(TextView view,int resource,int color){android.graphics.drawable.Drawable icon=androidx.core.content.ContextCompat.getDrawable(activity,resource);if(icon!=null){icon=icon.mutate();icon.setTint(color);((IconTextView)view).icon=icon;view.invalidate();}}
  private final class IconTextView extends androidx.appcompat.widget.AppCompatTextView {
    android.graphics.drawable.Drawable icon;
    IconTextView(android.content.Context context){super(context);}
    @Override protected void onDraw(android.graphics.Canvas canvas){if(icon==null){super.onDraw(canvas);return;}int width=Math.min(icon.getIntrinsicWidth()>0?icon.getIntrinsicWidth():dp(24),getWidth()),height=Math.min(icon.getIntrinsicHeight()>0?icon.getIntrinsicHeight():dp(24),getHeight());int left=(getWidth()-width)/2,top=(getHeight()-height)/2;icon.setBounds(left,top,left+width,top+height);icon.draw(canvas);}
  }
  private void toggleCalculator(){boolean show=operators.getVisibility()!=View.VISIBLE;operators.setVisibility(show?View.VISIBLE:View.GONE);saveKey.setText(show?"＝":"保存");}
  private void save(boolean again){
    if(saving)return;if(expectedRefund!=null)again=false;
    try{
      BigDecimal value=input.finish();refresh();if(lock.isChecked()&&account.isEmpty())throw new IllegalArgumentException("请先选择要锁定的退款账户");saving=true;
      RefundStore.save(activity,quote,requestId,value,received.getTimeInMillis(),account,remarks,installmentAcknowledged==null||installmentAcknowledged.isChecked(),expectedRefund);
    }catch(Exception e){saving=false;error(e);return;}
    try{RefundPreferences.save(activity,direction(),lock.isChecked(),account);}catch(RuntimeException e){Toast.makeText(activity,"退款已保存，账户偏好未保存",Toast.LENGTH_LONG).show();}
    Toast.makeText(activity,"退款单已保存",Toast.LENGTH_SHORT).show();
    if(again){try{quote=RefundStore.quote(activity,quote.original.getString("billId"));requestId=UUID.randomUUID().toString();input.clear();received.setTimeInMillis(System.currentTimeMillis());remarks="";if(installmentAcknowledged!=null)installmentAcknowledged.setChecked(false);refresh();if(quote.remaining.signum()==0)dialog.dismiss();}catch(Exception e){dialog.dismiss();Toast.makeText(activity,"退款已保存，请重新打开核对剩余金额",Toast.LENGTH_LONG).show();}}else dialog.dismiss();
    saving=false;try{changed.run();}catch(Exception e){Toast.makeText(activity,"退款已保存，页面刷新失败",Toast.LENGTH_LONG).show();}
  }
  private void error(Exception error){Toast.makeText(activity,error.getMessage(),Toast.LENGTH_LONG).show();}
}
