package cn.localledger.app;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.*;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/** Monthly chart with selectable days and category slices. */
public final class StatsChart extends View {
 public interface SelectionListener { void onDay(int day); void onCategory(String category); void onCategoryList(); }
 private final Statistics stats;private final int accent,muted;private final boolean pie;private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);private SelectionListener listener;
 public StatsChart(Context c,Statistics stats,int ink,int accent,int muted,boolean pie){super(c);this.stats=stats;this.accent=accent;this.muted=muted;this.pie=pie;setClickable(true);setContentDescription(pie?"正分类净额占比图，负分类净额见分类列表，点击扇区查看对应账单":"每日金额柱状图，点击某一天查看对应账单，也可通过明细按钮选择日期");}
 public void setSelectionListener(SelectionListener l){listener=l;}
 private float dp(float x){return x*getResources().getDisplayMetrics().density;}
 private float sp(float x){return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,x,getResources().getDisplayMetrics());}
 private float pieStroke(){return Math.max(dp(11),Math.min(dp(18),Math.min(getWidth(),getHeight())*0.13f));}
 private RectF pieBounds(){float stroke=pieStroke();float size=Math.max(0,Math.min(getWidth(),getHeight())-stroke-dp(8));return new RectF((getWidth()-size)/2,(getHeight()-size)/2,(getWidth()+size)/2,(getHeight()+size)/2);}
 @Override protected void onDraw(Canvas c){super.onDraw(c);float w=getWidth(),h=getHeight();
  boolean dark=(getContext().getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
  if(pie){
   BigDecimal positive=stats.positiveCategoryTotal();
   if(positive.signum()==0){p.setColor(muted);p.setTextSize(sp(13));c.drawText(stats.hasNegativeCategories()?"分类净额均不为正，请查看明细":"暂无分类净额",dp(12),h/2,p);return;}
   RectF r=pieBounds();
   int[] colors={accent,0xffe55a42,0xffe4b218,0xffe49110,0xff2aa6da,0xff237fd9,0xffb4cd0e,0xff0c8f85};
   float start=-90;int i=0;p.setStyle(Paint.Style.STROKE);p.setStrokeCap(Paint.Cap.BUTT);p.setStrokeWidth(pieStroke());
   for(Map.Entry<String,BigDecimal> e:stats.sorted()){if(e.getValue().signum()<=0)continue;float sweep=e.getValue().divide(positive,8,RoundingMode.HALF_UP).floatValue()*360;sweep=Math.max(0f,Math.min(sweep,270-start));p.setColor(colors[i++%colors.length]);c.drawArc(r,start,sweep,false,p);start+=sweep;}
   p.setStyle(Paint.Style.FILL);if(stats.hasNegativeCategories()){p.setColor(muted);p.setTextSize(sp(11));p.setTextAlign(Paint.Align.CENTER);c.drawText("仅正净额占比",w/2,h/2,p);p.setTextAlign(Paint.Align.LEFT);}return;
  }
  if(stats.daily.length==0)return;
  float left=dp(6),right=dp(6),top=dp(15),bottom=h-dp(28),usable=w-left-right;if(usable<=0||bottom<=top)return;
  Statistics.SignedRange range=new Statistics.SignedRange(stats.daily);float plotHeight=bottom-top,zero=top+plotHeight*range.fractionFromTop(BigDecimal.ZERO);
  p.setStyle(Paint.Style.STROKE);p.setColor((muted&0x00ffffff)|0x48000000);p.setStrokeWidth(dp(1));c.drawLine(left,zero,w-right,zero,p);
  p.setStyle(Paint.Style.FILL);int negColor=dark?0xffffb4ab:0xffba1a1a;
  float cell=usable/stats.daily.length;
  for(int i=0;i<stats.daily.length;i++){BigDecimal value=stats.daily[i];if(value.signum()==0)continue;float y=top+plotHeight*range.fractionFromTop(value),x=left+cell*i+cell*.18f;p.setColor(value.signum()>0?accent:negColor);c.drawRoundRect(x,Math.min(zero,y),x+Math.max(dp(2),cell*.64f),Math.max(zero,y),dp(3),dp(3),p);}
  p.setColor(muted);p.setTextSize(sp(9));c.drawText("0",left,Math.max(top+dp(9),Math.min(bottom,zero-dp(3))),p);p.setTextSize(sp(11));c.drawText("1日",left,h-dp(6),p);String end=stats.daily.length+"日";c.drawText(end,w-right-p.measureText(end),h-dp(6),p);
 }
 @Override public boolean onTouchEvent(MotionEvent event){
  if(listener==null)return super.onTouchEvent(event);
  if(event.getActionMasked()==MotionEvent.ACTION_DOWN)return true;
  if(event.getActionMasked()!=MotionEvent.ACTION_UP)return true;
  float x=event.getX(),y=event.getY();if(x<0||y<0||x>getWidth()||y>getHeight())return true;
  if(pie){
   BigDecimal positive=stats.positiveCategoryTotal();if(positive.signum()==0){performClick();listener.onCategoryList();return true;}RectF r=pieBounds();float dx=x-r.centerX(),dy=y-r.centerY();double radius=Math.hypot(dx,dy);if(radius>r.width()/2+dp(20))return true;
   if(radius<dp(16)){performClick();listener.onCategoryList();return true;}
   double angle=(Math.toDegrees(Math.atan2(dy,dx))+450)%360;double progress=0;String last=null;
   for(Map.Entry<String,BigDecimal> entry:stats.sorted()){if(entry.getValue().signum()<=0)continue;last=entry.getKey();progress+=entry.getValue().divide(positive,12,RoundingMode.HALF_UP).doubleValue()*360;if(angle<progress){performClick();listener.onCategory(last);return true;}}
   if(last!=null){performClick();listener.onCategory(last);}return true;
  }
  float left=dp(6),usable=getWidth()-dp(12);if(usable<=0)return true;int day=Math.max(1,Math.min(stats.daily.length,(int)((x-left)/(usable/stats.daily.length))+1));performClick();listener.onDay(day);return true;
 }
 @Override public boolean performClick(){super.performClick();return true;}
}
