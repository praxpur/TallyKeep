package cn.localledger.app;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.*;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.core.view.WindowInsetsControllerCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import java.lang.ref.WeakReference;
import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.*;

/** Refund lists use the reference list margins and two-column refund item structure. */
final class RefundBrowser {
  private static final ExecutorService WORK=Executors.newSingleThreadExecutor();
  private static final Handler MAIN=new Handler(Looper.getMainLooper());
  private final Activity activity;
  private final String parent;
  private final Runnable changed;
  private final int background,surface,surfaceContainer,ink,muted,accentSoft,onAccentSoft,green,red;
  private Dialog dialog;
  private EditText search;
  private TextView title,status;
  private RecyclerView list;
  private ExtendedFloatingActionButton add;
  private final Rows adapter=new Rows();
  private boolean picking;
  private int generation;
  private Runnable debounce;

  RefundBrowser(Activity activity,String parent,Runnable changed){
    this.activity=activity;this.parent=parent;this.changed=changed;
    boolean dark=(activity.getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES;
    background=dark?0xff101418:0xfff8f9ff;surface=dark?0xff191c20:0xfff2f3f9;surfaceContainer=dark?0xff1d2024:0xffeceef4;
    ink=dark?0xffe1e2e8:0xff191c20;muted=dark?0xffc3c7cf:0xff42474e;
    accentSoft=dark?0xff184974:0xffd1e4ff;onAccentSoft=dark?0xffd1e4ff:0xff184974;
    green=dark?0xff5dd4b1:0xff0d7a5f;red=dark?0xffffb4ab:0xffba1a1a;
  }
  private int dp(int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
  private LinearLayout column(){LinearLayout view=new LinearLayout(activity);view.setOrientation(LinearLayout.VERTICAL);return view;}
  private TextView text(String value,int size,int color){TextView view=new TextView(activity);view.setText(value);view.setTextSize(size);view.setTextColor(color);return view;}
  void show(){
    LinearLayout root=column();root.setBackgroundColor(background);SystemBars.apply(root);
    LinearLayout toolbar=new LinearLayout(activity);toolbar.setGravity(Gravity.CENTER_VERTICAL);
    ImageButton back=icon(R.drawable.manual_entry_back,"返回");back.setPadding(dp(16),dp(16),dp(16),dp(16));back.setOnClickListener(v->{if(picking){picking=false;search.setText("");reload();}else dialog.dismiss();});toolbar.addView(back,new LinearLayout.LayoutParams(dp(56),dp(56)));
    title=text("退款记录",20,ink);toolbar.addView(title,new LinearLayout.LayoutParams(0,-2,1));ImageButton find=icon(R.drawable.reference_ic_action_search,"搜索退款");find.setOnClickListener(v->{search.setVisibility(search.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE);if(search.getVisibility()==View.VISIBLE){search.requestFocus();((android.view.inputmethod.InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(search,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);}else{search.setText("");hideKeyboard();}});toolbar.addView(find,new LinearLayout.LayoutParams(dp(48),dp(56)));root.addView(toolbar);
    search=new EditText(activity);search.setSingleLine(true);search.setTextColor(ink);search.setHintTextColor(muted);search.setHint("搜索商户、备注或金额");search.setTextSize(14);
    GradientDrawable searchBg=new GradientDrawable();searchBg.setColor(surfaceContainer);searchBg.setCornerRadius(dp(16));search.setBackground(searchBg);
    search.setPadding(dp(16),0,dp(16),0);search.setVisibility(View.GONE);
    LinearLayout.LayoutParams searchLp=new LinearLayout.LayoutParams(-1,dp(48));searchLp.setMargins(dp(16),dp(4),dp(16),dp(4));root.addView(search,searchLp);
    search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){if(debounce!=null)MAIN.removeCallbacks(debounce);debounce=()->reload();MAIN.postDelayed(debounce,200);}public void afterTextChanged(Editable s){}});
    status=text("正在读取退款…",12,muted);status.setPadding(dp(16),dp(4),dp(16),dp(8));status.setOnClickListener(v->reload());root.addView(status);
    FrameLayout container=new FrameLayout(activity);list=new RecyclerView(activity);list.setLayoutManager(new LinearLayoutManager(activity));list.setAdapter(adapter);list.setClipToPadding(false);list.setPadding(dp(8),dp(8),dp(8),dp(88));container.addView(list,new FrameLayout.LayoutParams(-1,-1));
    add=new ExtendedFloatingActionButton(activity);add.setText("添加退款");add.setIconResource(R.drawable.reference_ic_action_add);
    add.setBackgroundTintList(ColorStateList.valueOf(accentSoft));add.setTextColor(onAccentSoft);add.setIconTint(ColorStateList.valueOf(onAccentSoft));
    add.setOnClickListener(v->{hideKeyboard();if(parent.isEmpty()){picking=true;search.setText("");search.setVisibility(View.VISIBLE);reload();}else createFor(parent);});FrameLayout.LayoutParams fab=new FrameLayout.LayoutParams(-2,-2,Gravity.END|Gravity.BOTTOM);fab.setMargins(dp(16),dp(16),dp(16),dp(16));container.addView(add,fab);root.addView(container,new LinearLayout.LayoutParams(-1,0,1));
    dialog=new Dialog(activity,R.style.AppTheme);dialog.setContentView(root);dialog.setOnShowListener(v->{Window window=dialog.getWindow();if(window!=null){window.setBackgroundDrawableResource(android.R.color.transparent);window.setLayout(-1,-1);window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);WindowInsetsControllerCompat bars=new WindowInsetsControllerCompat(window,window.getDecorView());boolean light=(activity.getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)!=android.content.res.Configuration.UI_MODE_NIGHT_YES;bars.setAppearanceLightStatusBars(light);bars.setAppearanceLightNavigationBars(light);}});
    dialog.setOnDismissListener(d->{generation++;if(debounce!=null)MAIN.removeCallbacks(debounce);hideKeyboard();});dialog.show();reload();
  }
  private ImageButton icon(int drawable,String description){ImageButton button=new ImageButton(activity);button.setImageResource(drawable);button.setImageTintList(android.content.res.ColorStateList.valueOf(ink));button.setBackgroundColor(android.graphics.Color.TRANSPARENT);button.setPadding(dp(12),dp(12),dp(12),dp(12));button.setContentDescription(description);return button;}
  private void hideKeyboard(){if(search!=null)((android.view.inputmethod.InputMethodManager)activity.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(search.getWindowToken(),0);}
  private void reload(){
    if(dialog==null||!dialog.isShowing()||activity.isFinishing()||activity.isDestroyed())return;
    if(debounce!=null){MAIN.removeCallbacks(debounce);debounce=null;}
    int version=++generation;boolean choose=picking;String filter=search.getText().toString().trim(),scope=parent;Context context=activity.getApplicationContext();WeakReference<RefundBrowser> weak=new WeakReference<>(this);
    title.setText(choose?"选择退款原单":scope.isEmpty()?"退款记录":"原单退款记录");add.setVisibility(choose?View.GONE:View.VISIBLE);status.setText(choose?"选择已记录的收入或支出作为退款原单":"正在读取退款…");adapter.set(Collections.emptyList());
    WORK.execute(()->{List<Row> result;String error=null;try{result=load(context,scope,filter,choose);}catch(Exception e){result=Collections.emptyList();error=e.getMessage();}List<Row> ready=result;String failure=error;
      MAIN.post(()->{RefundBrowser browser=weak.get();if(browser==null||version!=browser.generation||!browser.dialog.isShowing()||browser.activity.isDestroyed())return;browser.adapter.set(ready);browser.status.setText(failure!=null?"读取失败，点击重试："+failure:ready.isEmpty()?choose?"没有符合条件的原单":"没有符合条件的退款记录":(choose?"可选原单 ":"退款记录 ")+ready.size()+" 笔");});
    });
  }
  private static final class Row {
    final JSONObject bill;final String title,date,account,amount;
    Row(JSONObject bill,String title,String date,String account,String amount){this.bill=bill;this.title=title;this.date=date;this.account=account;this.amount=amount;}
  }
  private static List<Row> load(Context context,String parent,String query,boolean picking)throws Exception {
    ArrayList<Row> rows=new ArrayList<>();Map<String,String> names=new HashMap<>();Map<String,BigDecimal> refunds=new HashMap<>();Map<String,JSONObject> parents=new HashMap<>();String lower=query.toLowerCase(Locale.ROOT);SimpleDateFormat date=new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA);
    try(Ledger ledger=new Ledger(context)){
      Map<String,CategoryStore.Category> categoryMap=CategoryStore.byId(ledger.getReadableDatabase());
      try(Cursor c=ledger.getReadableDatabase().rawQuery("SELECT id,name FROM asset_accounts",null)){while(c.moveToNext())names.put(c.getString(0),c.getString(1));}
      if(picking)try(Cursor c=ledger.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE raw LIKE ?",new String[]{"%refundOf%"})){while(c.moveToNext()){JSONObject bill=new JSONObject(c.getString(0));if(BillAccounting.refund(bill)){Ledger.validateBill(bill);String id=bill.getString("refundOf");refunds.put(id,refunds.getOrDefault(id,BigDecimal.ZERO).add(MoneyValues.parse(bill.getString("amount"),false)));}}}
      String sql=picking?"SELECT raw FROM bills ORDER BY transaction_time DESC,id":"SELECT raw FROM bills WHERE raw LIKE ? ORDER BY transaction_time DESC,id";
      try(Cursor c=ledger.getReadableDatabase().rawQuery(sql,picking?null:new String[]{"%refundOf%"})){while(c.moveToNext()){
        JSONObject bill=new JSONObject(c.getString(0));boolean refund=BillAccounting.refund(bill);if(picking==refund)continue;
        String id=bill.getString("billId"),source=bill.optString("refundOf");if(!parent.isEmpty()&&!parent.equals(source))continue;
        if(picking){String direction=bill.optString("transactionType");if(!direction.equals("expenses")&&!direction.equals("income"))continue;if(!BudgetStore.isCny(bill)||(!bill.optString("creditInstallmentId").isEmpty()&&!InstallmentRefundPolicy.eligible(bill)))continue;if(MoneyValues.parse(bill.getString("amount"),false).subtract(refunds.getOrDefault(id,BigDecimal.ZERO)).signum()<=0)continue;}
        Ledger.validateBill(bill);JSONObject original=bill;
        if(!picking){original=parents.get(source);if(original==null){try(Cursor pc=ledger.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{source})){if(pc.moveToFirst())original=new JSONObject(pc.getString(0));}if(original!=null)parents.put(source,original);}}
        String merchant=bill.optString("merchant_name");if(merchant.isEmpty()&&original!=null)merchant=original.optString("merchant_name");String title=picking?(merchant.isEmpty()?CategoryStore.displayName(categoryMap,bill.optString("category")):merchant):(merchant.isEmpty()?"退款":"退款 · "+merchant);
        String account=bill.optString("accountId"),accountName=account.isEmpty()?"不关联账户":names.getOrDefault(account,"已移除的账户");String search=title+" "+bill.optString("remarks")+" "+bill.optString("amount")+" "+accountName;if(!search.toLowerCase(Locale.ROOT).contains(lower))continue;
        rows.add(new Row(bill,title,date.format(new Date(bill.getLong("transactionTime"))),accountName,("income".equals(bill.optString("transactionType"))?"+":"−")+unit(bill)+MoneyValues.parse(bill.getString("amount"),false).setScale(2).toPlainString()));
      }}
    }return rows;
  }
  private final class Holder extends RecyclerView.ViewHolder {
    final TextView title,date,amount,account;
    Holder(LinearLayout root,TextView title,TextView date,TextView amount,TextView account){super(root);this.title=title;this.date=date;this.amount=amount;this.account=account;}
  }
  private final class Rows extends RecyclerView.Adapter<Holder> {
    private List<Row> rows=Collections.emptyList();
    void set(List<Row> rows){this.rows=rows;notifyDataSetChanged();}
    @Override public int getItemCount(){return rows.size();}
    @Override public Holder onCreateViewHolder(ViewGroup parent,int type){
      LinearLayout root=new LinearLayout(activity);root.setOrientation(LinearLayout.HORIZONTAL);root.setBaselineAligned(false);root.setPadding(dp(16),dp(12),dp(16),dp(12));GradientDrawable shape=new GradientDrawable();shape.setColor(surface);shape.setCornerRadius(dp(16));root.setBackground(shape);RecyclerView.LayoutParams rp=new RecyclerView.LayoutParams(-1,-2);rp.bottomMargin=dp(10);root.setLayoutParams(rp);root.setMinimumHeight(dp(64));root.setClickable(true);root.setFocusable(true);
      LinearLayout left=column(),right=column();right.setGravity(Gravity.END);TextView title=text("",14,ink),date=text("",11,muted),amount=text("",14,ink),account=text("",11,muted);title.setSingleLine(true);title.setEllipsize(android.text.TextUtils.TruncateAt.END);date.setPadding(0,dp(4),0,0);account.setPadding(0,dp(4),0,0);amount.setTypeface(androidx.core.content.res.ResourcesCompat.getFont(activity,R.font.manual_entry_number));left.addView(title);left.addView(date);right.addView(amount);right.addView(account);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.rightMargin=dp(8);root.addView(left,lp);root.addView(right,new LinearLayout.LayoutParams(-2,-2));return new Holder(root,title,date,amount,account);
    }
    @Override public void onBindViewHolder(Holder holder,int position){Row row=rows.get(position);holder.title.setText(row.title);holder.date.setText(row.date);holder.amount.setText(row.amount);holder.amount.setTextColor(row.amount.startsWith("+")?green:(row.amount.startsWith("−")||row.amount.startsWith("-"))?red:ink);holder.account.setText(row.account);holder.itemView.setOnClickListener(v->{hideKeyboard();if(picking)createFor(row.bill.optString("billId"));else detail(row.bill.optString("billId"));});}
  }
  private JSONObject read(String id)throws Exception{try(Ledger ledger=new Ledger(activity);Cursor cursor=ledger.getReadableDatabase().rawQuery("SELECT raw FROM bills WHERE id=?",new String[]{id})){if(!cursor.moveToFirst())throw new IllegalStateException("账单已移除，请刷新列表");return new JSONObject(cursor.getString(0));}}
  private void createFor(String id){try{Refunds.create(activity,read(id),()->{picking=false;search.setText("");reload();notifyChanged();});}catch(Exception e){error(e);}}
  private void detail(String id){
    try{JSONObject bill=read(id),original;try{original=read(bill.getString("refundOf"));}catch(Exception missing){original=null;}String sourceName="原账单已移除";if(original!=null){String merchant=original.optString("merchant_name");sourceName=(merchant.isEmpty()?displayCategory(original.optString("category")):merchant)+" · "+unit(original)+original.optString("amount");}
      SettingsUi ui=SettingsUi.create(activity);
      LinearLayout content=column();content.setPadding(dp(20),dp(8),dp(20),dp(12));
      LinearLayout card=column();GradientDrawable cardBg=new GradientDrawable();cardBg.setColor(surface);cardBg.setCornerRadius(dp(16));card.setBackground(cardBg);card.setPadding(dp(14),dp(12),dp(14),dp(12));
      boolean incoming=bill.optString("transactionType").equals("income");
      TextView summary=text((incoming?"+":"−")+unit(bill)+bill.optString("amount")+"\n"+new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA).format(new Date(bill.getLong("transactionTime")))+"\n原账单："+sourceName+"\n备注："+bill.optString("remarks"),14,ink);summary.setTextIsSelectable(true);card.addView(summary);content.addView(card);
      if(original!=null){JSONObject source=original;
        MaterialButton originalButton=new MaterialButton(activity);originalButton.setText("进入原账单明细");BudgetUiKit.styleOutlinedButton(originalButton,ui,ui.accent,BudgetUiKit.outlineVariantColor(ui));originalButton.setCornerRadius(dp(20));originalButton.setOnClickListener(v->originalDetail(source.optString("billId")));LinearLayout.LayoutParams bp1=new LinearLayout.LayoutParams(-1,-2);bp1.topMargin=dp(10);content.addView(originalButton,bp1);
        MaterialButton related=new MaterialButton(activity);related.setText("原单退款记录");BudgetUiKit.styleOutlinedButton(related,ui,ui.accent,BudgetUiKit.outlineVariantColor(ui));related.setCornerRadius(dp(20));related.setOnClickListener(v->new RefundBrowser(activity,source.optString("billId"),()->{reload();notifyChanged();}).show());LinearLayout.LayoutParams bp2=new LinearLayout.LayoutParams(-1,-2);bp2.topMargin=dp(6);content.addView(related,bp2);
      }ScrollView scroll=new ScrollView(activity);scroll.addView(content);
      new MaterialAlertDialogBuilder(activity).setTitle("退款单").setView(scroll).setNegativeButton("关闭",null).setPositiveButton("编辑",(d,w)->Refunds.edit(activity,bill,()->{reload();notifyChanged();})).setNeutralButton("移入回收站",(d,w)->new MaterialAlertDialogBuilder(activity).setTitle("移入回收站？").setMessage("可以在账单回收站恢复。"+AccountPosting.removalMessage(bill)).setNegativeButton("取消",null).setPositiveButton("移入",(confirm,which)->{try{if(!BillRecycleBin.moveToTrash(activity,id,bill))throw new IllegalStateException("退款单已变更或存在关联，请刷新后核对");reload();notifyChanged();}catch(Exception e){error(e);}}).show()).show();
    }catch(Exception e){error(e);}
  }
  private String displayCategory(String category){try(Ledger ledger=new Ledger(activity)){return CategoryStore.displayName(CategoryStore.byId(ledger.getReadableDatabase()),category);}catch(Exception ignored){return CategoryNames.display(category);}}
  private void originalDetail(String id){
    try{JSONObject bill=read(id);String merchant=bill.optString("merchant_name");String catName=displayCategory(bill.optString("category"));if(merchant.isEmpty())merchant=catName;
      LinearLayout body=column();body.setPadding(dp(20),0,dp(20),dp(12));TextView summary=text((bill.optString("transactionType").equals("income")?"收入":"支出")+" "+unit(bill)+bill.optString("amount")+"\n"+merchant+"\n"+new SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.CHINA).format(new Date(bill.getLong("transactionTime")))+"\n分类："+catName+"\n备注："+bill.optString("remarks"),15,ink);summary.setTextIsSelectable(true);body.addView(summary);ScrollView scroll=new ScrollView(activity);scroll.addView(body);
      boolean managed=!bill.optString("creditInstallmentId").isEmpty();new MaterialAlertDialogBuilder(activity).setTitle("原账单明细").setView(scroll).setNegativeButton("关闭",null).setPositiveButton("新增退款",(d,w)->createFor(id)).setNeutralButton(managed?"分期明细":"编辑原单",(d,w)->{if(managed)InstallmentBillDetails.show(activity,id,()->{reload();notifyChanged();});else EditBillDialog.show(activity,bill,()->{reload();notifyChanged();});}).show();
    }catch(Exception e){error(e);}
  }
  private static String unit(JSONObject bill){if(BudgetStore.isCny(bill))return "¥";String currency=bill.optString("currency","").trim();if(currency.isEmpty())currency=bill.optString("primaryCurrency","").trim();return currency+" ";}
  private void notifyChanged(){try{changed.run();}catch(Exception e){Toast.makeText(activity,"操作已保存，原页面刷新失败",Toast.LENGTH_LONG).show();}}
  private void error(Exception e){Toast.makeText(activity,e.getMessage(),Toast.LENGTH_LONG).show();}
}
