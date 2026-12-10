package cn.localledger.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.card.MaterialCardView;

/** Reusable Material 3 bookkeeping cards; callers own all calculations and actions. */
public final class LedgerCards {
 private LedgerCards(){}
 private static int dp(Context c,int value){return Math.round(value*c.getResources().getDisplayMetrics().density);}
 private static TextView text(Context c,String value,int sp,int color,boolean bold){
  TextView v=new TextView(c);v.setText(value);v.setTextSize(sp);v.setTextColor(color);if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return v;
 }
 private static LinearLayout column(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.VERTICAL);return l;}
 private static LinearLayout row(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
 private static MaterialCardView card(Context c,int color,int radius){
  MaterialCardView view=new MaterialCardView(c);view.setCardBackgroundColor(color);view.setCardElevation(0);view.setStrokeWidth(0);view.setRadius(dp(c,radius));return view;
 }
 private static void padding(Context c,View view,int left,int top,int right,int bottom){view.setPadding(dp(c,left),dp(c,top),dp(c,right),dp(c,bottom));}
 private static void gap(Context c,LinearLayout l,int height){l.addView(new View(c),new LinearLayout.LayoutParams(1,dp(c,height)));}
 private static GradientDrawable shape(Context c,int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;}
 private static LinearLayout metric(Context c,String title,String amount,int color){
  LinearLayout l=column(c);TextView label=text(c,title,12,color,false);l.addView(label);TextView number=text(c,amount,17,color,true);number.setSingleLine(true);number.setEllipsize(TextUtils.TruncateAt.END);l.addView(number);return l;
 }
 /** Monthly figures must already include any desired duplicate/refund policy. */
 public static View monthSummary(Context c,int background,int foreground,String balance,String income,String expense,String note){
  MaterialCardView result=card(c,background,24);result.setLayoutParams(new LinearLayout.LayoutParams(-1,dp(c,135)));
  android.widget.FrameLayout frame=new android.widget.FrameLayout(c);result.addView(frame,new android.widget.FrameLayout.LayoutParams(-1,-1));
  ImageView image=new ImageView(c);image.setImageResource(R.drawable.reference_home0);image.setScaleType(ImageView.ScaleType.CENTER_CROP);frame.addView(image,new android.widget.FrameLayout.LayoutParams(-1,-1));
  boolean dark=(c.getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES;View mask=new View(c);mask.setBackgroundColor(dark?0x55000000:0x26000000);frame.addView(mask,new android.widget.FrameLayout.LayoutParams(-1,-1));
  int titleColor=dark?0xccffffff:0xe5ffffff, valueColor=dark?0xe5ffffff:Color.WHITE;
  LinearLayout content=column(c);padding(c,content,16,12,16,12);frame.addView(content,new android.widget.FrameLayout.LayoutParams(-1,-1));
  LinearLayout balanceArea=column(c);balanceArea.setGravity(Gravity.BOTTOM);content.addView(balanceArea,new LinearLayout.LayoutParams(-1,0,1));balanceArea.addView(text(c,"本月结余",12,titleColor,false));
  String value=balance.replace("¥","");int point=value.lastIndexOf('.');String whole=point<0?value:value.substring(0,point);String fraction=point<0?"":value.substring(point);LinearLayout amountLine=row(c);amountLine.setGravity(Gravity.BOTTOM);TextView integer=text(c,whole,26,valueColor,true);integer.setSingleLine(true);integer.setEllipsize(TextUtils.TruncateAt.END);amountLine.addView(integer);TextView decimals=text(c,fraction,14,valueColor,false);amountLine.addView(decimals);balanceArea.addView(amountLine);gap(c,content,16);
  LinearLayout metrics=row(c);TextView it=text(c,"本月收入",12,titleColor,false);metrics.addView(it);TextView iv=text(c,income.replace("¥",""),14,valueColor,true);LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(-2,-2);ip.leftMargin=dp(c,8);metrics.addView(iv,ip);TextView et=text(c,"本月支出",12,titleColor,false);LinearLayout.LayoutParams ep=new LinearLayout.LayoutParams(-2,-2);ep.leftMargin=dp(c,20);metrics.addView(et,ep);TextView ev=text(c,expense.replace("¥",""),14,valueColor,true);LinearLayout.LayoutParams vp=new LinearLayout.LayoutParams(-2,-2);vp.leftMargin=dp(c,8);metrics.addView(ev,vp);content.addView(metrics);return result;
 }
 /** A daily header, with values supplied by the caller rather than recomputed from a partial page. */
 public static View daySummary(Context c,int background,int foreground,int muted,int accentSoft,int accent,String date,String income,String expense,boolean hasBills){
  MaterialCardView result=card(c,background,16);LinearLayout content=row(c);content.setMinimumHeight(dp(c,60));padding(c,content,16,8,16,8);result.addView(content);
  boolean dark=(c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES;
  ImageView icon=new ImageView(c);icon.setImageResource(hasBills?R.drawable.reference_ic_today:R.drawable.reference_ic_today_empty);icon.setImageTintList(ColorStateList.valueOf(dark?0xffc3c7cf:0xff42474e));icon.setBackground(shape(c,dark?0xff42474e:0xffdfe2eb,28));padding(c,icon,5,5,5,5);content.addView(icon,new LinearLayout.LayoutParams(dp(c,28),dp(c,28)));
  TextView title=text(c,date,14,dark?0xffc3c7cf:0xff42474e,false);padding(c,title,12,0,4,0);title.setSingleLine(true);title.setEllipsize(TextUtils.TruncateAt.END);content.addView(title,new LinearLayout.LayoutParams(0,-2,1));
  TextView incomeLabel=text(c,"收",12,muted,false);content.addView(incomeLabel);TextView incomeValue=text(c,income.replace("¥",""),14,dark?0xff5dd4b1:0xff0d7a5f,false);LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(-2,-2);ip.leftMargin=dp(c,4);content.addView(incomeValue,ip);
  TextView expenseLabel=text(c,"支",12,muted,false);LinearLayout.LayoutParams ep=new LinearLayout.LayoutParams(-2,-2);ep.leftMargin=dp(c,8);content.addView(expenseLabel,ep);TextView expenseValue=text(c,expense.replace("¥",""),14,dark?0xffffb4ab:0xffba1a1a,false);LinearLayout.LayoutParams vp=new LinearLayout.LayoutParams(-2,-2);vp.leftMargin=dp(c,4);content.addView(expenseValue,vp);return result;
 }
 /** Home shows a compact group of recent bills, matching the original list hierarchy. */
 public static View homeBillRow(Context c,int background,int foreground,int muted,String categoryId,String categoryName,String title,String time,String account,String amount,boolean first,Runnable open){
  MaterialCardView result=card(c,background,4);float top=dp(c,first?16:4),bottom=dp(c,4);result.setShapeAppearanceModel(result.getShapeAppearanceModel().toBuilder().setTopLeftCornerSize(top).setTopRightCornerSize(top).setBottomLeftCornerSize(bottom).setBottomRightCornerSize(bottom).build());result.setClickable(true);result.setFocusable(true);
  LinearLayout content=row(c);content.setMinimumHeight(dp(c,60));padding(c,content,0,12,16,12);result.addView(content);boolean dark=(c.getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES;boolean incoming=amount.startsWith("+"),transfer=amount.startsWith("↔");
  android.widget.FrameLayout iconArea=new android.widget.FrameLayout(c);content.addView(iconArea,new LinearLayout.LayoutParams(dp(c,56),dp(c,36)));ImageView icon=new ImageView(c);icon.setImageResource(ReferenceCategoryIcon.resource(categoryId,categoryName,incoming));icon.setImageTintList(ColorStateList.valueOf(transfer?(dark?0xffc3c7cf:0xff42474e):incoming?(dark?0xff4ddac8:0xff006a60):(dark?0xfff2b8b5:0xffb3261e)));icon.setBackground(shape(c,transfer?(dark?0xff42474e:0xffdfe2eb):incoming?(dark?0xff005049:0xffd6eeeb):(dark?0xff8c1d18:0xfff9dedc),28));padding(c,icon,5,5,5,5);android.widget.FrameLayout.LayoutParams iconParams=new android.widget.FrameLayout.LayoutParams(dp(c,28),dp(c,28),Gravity.CENTER_VERTICAL);iconParams.leftMargin=dp(c,16);iconArea.addView(icon,iconParams);
  LinearLayout info=column(c);content.addView(info,new LinearLayout.LayoutParams(0,-2,1));LinearLayout firstLine=row(c);TextView name=text(c,title,14,foreground,false);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);firstLine.addView(name,new LinearLayout.LayoutParams(0,-2,1));int amountColor=transfer?foreground:incoming?(dark?0xff5dd4b1:0xff0d7a5f):(dark?0xffffb4ab:0xffba1a1a);TextView number=text(c,amount,14,amountColor,true);number.setSingleLine(true);firstLine.addView(number);info.addView(firstLine);
  LinearLayout second=row(c);LinearLayout.LayoutParams secondParams=new LinearLayout.LayoutParams(-1,-2);secondParams.topMargin=dp(c,4);info.addView(second,secondParams);TextView date=text(c,time,12,muted,false);date.setSingleLine(true);date.setEllipsize(TextUtils.TruncateAt.END);second.addView(date,new LinearLayout.LayoutParams(0,-2,1));if(account!=null&&!account.isEmpty()){TextView accountText=text(c,account,10,muted,false);accountText.setSingleLine(true);accountText.setEllipsize(TextUtils.TruncateAt.END);accountText.setMaxWidth(dp(c,110));LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(-2,-2);ap.leftMargin=dp(c,8);second.addView(accountText,ap);}result.setContentDescription(title+"，"+time+"，"+account+"，"+amount);if(open!=null)result.setOnClickListener(v->open.run());return result;
 }
 /** One record; content descriptions and action belong to the actual underlying item. */
 public static View billRow(Context c,int background,int foreground,int muted,int badgeBackground,int accent,String categoryId,String categoryName,String title,String description,String amount,Runnable open){
  MaterialCardView result=card(c,background,16);result.setClickable(true);result.setFocusable(true);LinearLayout content=row(c);content.setMinimumHeight(dp(c,60));padding(c,content,0,12,16,12);result.addView(content);
  boolean dark=(c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES;boolean incoming=amount.startsWith("+"),transfer=amount.startsWith("↔");
  android.widget.FrameLayout iconArea=new android.widget.FrameLayout(c);content.addView(iconArea,new LinearLayout.LayoutParams(dp(c,56),dp(c,36)));ImageView icon=new ImageView(c);icon.setImageResource(ReferenceCategoryIcon.resource(categoryId,categoryName,incoming));icon.setImageTintList(ColorStateList.valueOf(transfer?(dark?0xffc3c7cf:0xff42474e):incoming?(dark?0xff4ddac8:0xff006a60):(dark?0xfff2b8b5:0xffb3261e)));icon.setBackground(shape(c,transfer?(dark?0xff42474e:0xffdfe2eb):incoming?(dark?0xff005049:0xffd6eeeb):(dark?0xff8c1d18:0xfff9dedc),28));padding(c,icon,5,5,5,5);android.widget.FrameLayout.LayoutParams iconParams=new android.widget.FrameLayout.LayoutParams(dp(c,28),dp(c,28),Gravity.CENTER_VERTICAL);iconParams.leftMargin=dp(c,16);iconArea.addView(icon,iconParams);
  LinearLayout info=column(c);content.addView(info,new LinearLayout.LayoutParams(0,-2,1));LinearLayout first=row(c);TextView name=text(c,title,14,foreground,false);name.setSingleLine(true);name.setEllipsize(TextUtils.TruncateAt.END);first.addView(name,new LinearLayout.LayoutParams(0,-2,1));int amountColor=transfer?foreground:incoming?(dark?0xff5dd4b1:0xff0d7a5f):(dark?0xffffb4ab:0xffba1a1a);TextView number=text(c,amount,14,amountColor,false);number.setSingleLine(true);first.addView(number);info.addView(first);
  TextView sub=text(c,description,12,muted,false);sub.setSingleLine(true);sub.setEllipsize(TextUtils.TruncateAt.END);LinearLayout.LayoutParams subParams=new LinearLayout.LayoutParams(-1,-2);subParams.topMargin=dp(c,4);info.addView(sub,subParams);result.setContentDescription(title+"，"+description+"，"+amount);if(open!=null)result.setOnClickListener(v->open.run());return result;
 }

}

