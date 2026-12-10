package cn.localledger.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;

/** Drawing uses only caller-provided data; accounting policy stays with the caller. */
final class ReportChart extends View {
  interface Selection { void select(int index); }
  private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Statistics statistics;
  private final BigDecimal[] months;
  private final String[] labels;
  private final int color, ink, muted;
  private final String centerLabel;
  private Selection selection;
  ReportChart(Context context,Statistics statistics,int color,int ink,String centerLabel){super(context);this.statistics=statistics;this.months=null;this.labels=null;this.color=color;this.ink=ink;this.muted=ink;this.centerLabel=centerLabel;setContentDescription(centerLabel+"分类图，扇区仅表示正分类净额，中心为全部分类净额；负分类金额见分类列表");setClickable(true);}
  ReportChart(Context context,BigDecimal[] months,String[] labels,int color,int muted){super(context);this.statistics=null;this.months=months;this.labels=labels;this.color=color;this.ink=muted;this.muted=muted;this.centerLabel="";setContentDescription("逐月趋势图");setClickable(true);}
  void setSelection(Selection listener){selection=listener;}
  private float dp(float n){return n*getResources().getDisplayMetrics().density;}
  private float sp(float n){return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,n,getResources().getDisplayMetrics());}
  @Override protected void onDraw(Canvas canvas){super.onDraw(canvas);if(statistics!=null)drawRing(canvas);else drawTrend(canvas);}
  private void drawRing(Canvas canvas){
    float minDim=Math.min(getWidth(),getHeight());
    float stroke=Math.max(dp(12),Math.min(dp(17),minDim*0.12f));
    float size=Math.max(0,minDim-stroke-dp(8));
    float left=(getWidth()-size)/2f,top=(getHeight()-size)/2f;
    RectF bounds=new RectF(left,top,left+size,top+size);
    paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(stroke);paint.setStrokeCap(Paint.Cap.BUTT);paint.setShader(null);
    BigDecimal positive=statistics.positiveCategoryTotal();
    if(positive.signum()==0){
      paint.setColor(color);
      canvas.drawArc(bounds,0,360,false,paint);
    }else{
      int secondaryEnd=(color==0xff0c8f85||color==0xff0d7a5f||color==0xff5dd4b1)?0xffe55a42:0xff0c8f85;
      int[] palette={color,0xffe4b218,0xffe49110,0xff2aa6da,0xff237fd9,0xffb4cd0e,secondaryEnd};
      int i=0;float start=-90;
      for(Map.Entry<String,BigDecimal> e:statistics.sorted()){
        if(e.getValue().signum()<=0)continue;
        float sweep=e.getValue().divide(positive,8,RoundingMode.HALF_UP).floatValue()*360f;
        sweep=Math.max(0f,Math.min(sweep,270-start));
        paint.setColor(palette[i++%palette.length]);
        canvas.drawArc(bounds,start,sweep,false,paint);
        start+=sweep;
      }
    }
    boolean negative=statistics.hasNegativeCategories();
    paint.setStyle(Paint.Style.FILL);paint.setTextAlign(Paint.Align.CENTER);
    paint.setColor((ink&0x00ffffff)|0xd9000000);paint.setTextSize(sp(12));
    canvas.drawText(centerLabel,getWidth()/2f,getHeight()/2f-dp(negative?11:3),paint);
    paint.setColor(ink);paint.setTextSize(sp(14));
    canvas.drawText(statistics.total.setScale(2,RoundingMode.HALF_UP).toPlainString(),getWidth()/2f,getHeight()/2f+dp(negative?5:13),paint);
    if(negative){paint.setColor((muted&0x00ffffff)|0xb3000000);paint.setTextSize(sp(9.5f));canvas.drawText("仅正净额占比",getWidth()/2f,getHeight()/2f+dp(21),paint);}
    paint.setTextAlign(Paint.Align.LEFT);
  }
  private void drawTrend(Canvas canvas){
    if(months==null||months.length==0)return;
    float left=dp(12),right=getWidth()-dp(12),top=dp(16),bottom=getHeight()-dp(30),width=right-left;
    if(width<=0||bottom<=top)return;
    Statistics.SignedRange range=new Statistics.SignedRange(months);
    float height=bottom-top;
    paint.setShader(null);
    if(range.span.signum()==0){
      float flatY=top+height*0.45f;
      Path fill=new Path();
      fill.moveTo(left,bottom);fill.lineTo(left,flatY);fill.lineTo(right,flatY);fill.lineTo(right,bottom);fill.close();
      paint.setStyle(Paint.Style.FILL);
      paint.setShader(new LinearGradient(0,flatY,0,bottom,(color&0x00ffffff)|0x66000000,color&0x00ffffff,Shader.TileMode.CLAMP));
      canvas.drawPath(fill,paint);
      paint.setShader(null);
      paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));paint.setColor(color);
      canvas.drawLine(left,flatY,right,flatY,paint);
    }else{
      float zero=top+height*range.fractionFromTop(BigDecimal.ZERO);
      if(range.min.signum()<0){
        paint.setColor((muted&0x00ffffff)|0x44000000);paint.setStrokeWidth(dp(1));paint.setStyle(Paint.Style.STROKE);
        canvas.drawLine(left,zero,right,zero,paint);
      }else{
        paint.setColor((muted&0x00ffffff)|0x26000000);paint.setStrokeWidth(dp(1));paint.setStyle(Paint.Style.STROKE);
        canvas.drawLine(left,bottom,right,bottom,paint);
      }
      Path fill=new Path(),line=new Path();
      for(int i=0;i<months.length;i++){
        float x=left+(months.length==1?width/2:width*i/(months.length-1));
        float y=top+height*range.fractionFromTop(months[i]);
        if(i==0){line.moveTo(x,y);fill.moveTo(x,zero);fill.lineTo(x,y);}else{line.lineTo(x,y);fill.lineTo(x,y);}
      }
      float last=months.length==1?left+width/2:right;
      fill.lineTo(last,zero);fill.close();
      paint.setStyle(Paint.Style.FILL);
      paint.setShader(new LinearGradient(0,top,0,Math.max(top+1f,zero),(color&0x00ffffff)|0x66000000,color&0x00ffffff,Shader.TileMode.CLAMP));
      canvas.drawPath(fill,paint);
      paint.setShader(null);
      paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));paint.setColor(color);
      canvas.drawPath(line,paint);
      paint.setStyle(Paint.Style.FILL);
      for(int i=0;i<months.length;i++){
        if(months[i].signum()==0)continue;
        float x=left+(months.length==1?width/2:width*i/(months.length-1));
        canvas.drawCircle(x,top+height*range.fractionFromTop(months[i]),dp(2.5f),paint);
      }
      if(range.min.signum()<0){
        paint.setTextSize(sp(9));paint.setColor(muted);
        canvas.drawText("0",left,Math.max(top+dp(9),Math.min(bottom,zero-dp(3))),paint);
      }
    }
    paint.setShader(null);paint.setStyle(Paint.Style.FILL);paint.setColor(muted);
    paint.setTextSize(sp(11));paint.setTextAlign(Paint.Align.CENTER);
    for(int i=0;i<months.length&&labels!=null&&i<labels.length;i++){
      float x=left+(months.length==1?width/2:width*i/(months.length-1));
      canvas.drawText(labels[i],x,getHeight()-dp(8),paint);
    }
    paint.setTextAlign(Paint.Align.LEFT);
  }
  @Override public boolean onTouchEvent(MotionEvent event){if(selection==null)return super.onTouchEvent(event);if(event.getActionMasked()==MotionEvent.ACTION_DOWN)return true;if(event.getActionMasked()!=MotionEvent.ACTION_UP)return true;if(statistics!=null){BigDecimal positive=statistics.positiveCategoryTotal();if(positive.signum()==0)return true;double angle=(Math.toDegrees(Math.atan2(event.getY()-getHeight()/2f,event.getX()-getWidth()/2f))+450)%360,position=0;List<Map.Entry<String,BigDecimal>> rows=statistics.sorted();for(int i=0;i<rows.size();i++){BigDecimal n=rows.get(i).getValue();if(n.signum()<=0)continue;position+=n.divide(positive,10,RoundingMode.HALF_UP).doubleValue()*360;if(angle<position){performClick();selection.select(i);break;}}}else if(months!=null&&months.length>0){float left=dp(8),width=getWidth()-dp(16);int index=width<=0?0:Math.round((event.getX()-left)*(months.length-1)/width);performClick();selection.select(Math.max(0,Math.min(months.length-1,index)));}return true;}
  @Override public boolean performClick(){super.performClick();return true;}
}
