package cn.localledger.app;
import java.time.Instant;import java.time.ZoneId;import java.time.ZonedDateTime;
final class RecurringDates {
 private RecurringDates(){}
 static long due(long anchor,String zone,String unit,int interval,long index){
  if(anchor<=0||interval<1||interval>120||index<0||index>1000000)throw new IllegalArgumentException("周期参数无效");
  ZonedDateTime first=Instant.ofEpochMilli(anchor).atZone(ZoneId.of(zone));long step=Math.multiplyExact((long)interval,index);ZonedDateTime date;
  switch(unit){case "day":date=first.plusDays(step);break;case "week":date=first.plusWeeks(step);break;case "month":date=first.plusMonths(step);break;case "quarter":date=first.plusMonths(Math.multiplyExact(step,3));break;case "year":date=first.plusYears(step);break;default:throw new IllegalArgumentException("周期类型无效");}
  long result=date.toInstant().toEpochMilli();if(result<=0||date.getYear()>2100)throw new IllegalArgumentException("周期日期超过支持范围");return result;
 }
}
