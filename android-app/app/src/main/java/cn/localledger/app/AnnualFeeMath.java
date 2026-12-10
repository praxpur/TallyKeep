package cn.localledger.app;
import java.time.*;
final class AnnualFeeMath {
 private AnnualFeeMath(){}
 static final class Period {final LocalDate start,end;final boolean started;Period(LocalDate s,LocalDate e,boolean active){start=s;end=e;started=active;}}
 static Period period(LocalDate anchor,LocalDate today){if(today.isBefore(anchor))return new Period(anchor,anchor.plusYears(1),false);int years=today.getYear()-anchor.getYear();LocalDate start=anchor.plusYears(years);if(start.isAfter(today)){years--;start=anchor.plusYears(years);}return new Period(start,anchor.plusYears(years+1),true);}
 static final class Entry {final LocalDate date;final java.math.BigDecimal amount,refunded;Entry(LocalDate date,java.math.BigDecimal amount,java.math.BigDecimal refunded){this.date=java.util.Objects.requireNonNull(date);if(amount==null||refunded==null||amount.signum()<0||refunded.signum()<0||amount.scale()>2||refunded.scale()>2)throw new IllegalArgumentException("交易金额或退款无效");this.amount=amount;this.refunded=refunded;}}
 static final class Totals {final java.math.BigDecimal amount;final int count,months;Totals(java.math.BigDecimal amount,int count,int months){this.amount=amount;this.count=count;this.months=months;}}
 static Totals totals(java.util.List<Entry> entries,Period period,boolean net){java.math.BigDecimal amount=java.math.BigDecimal.ZERO;int count=0;java.util.Set<YearMonth> months=new java.util.HashSet<>();if(period.started)for(Entry entry:entries){if(entry.date.isBefore(period.start)||!entry.date.isBefore(period.end))continue;java.math.BigDecimal value=net?entry.amount.subtract(entry.refunded).max(java.math.BigDecimal.ZERO):entry.amount;if(value.signum()==0)continue;amount=amount.add(value);count++;months.add(YearMonth.from(entry.date));}return new Totals(amount,count,months.size());}

 static String target(String metric,String text){if(!java.util.Arrays.asList("amount","count","months").contains(metric))throw new IllegalArgumentException("年费门槛类型无效");java.math.BigDecimal value=MoneyValues.parse(text,false);if(value.signum()<=0)throw new IllegalArgumentException("目标必须大于零");if(!metric.equals("amount")&&(value.stripTrailingZeros().scale()>0||value.compareTo(new java.math.BigDecimal(metric.equals("months")?12:1000000))>0))throw new IllegalArgumentException("次数须为整数，月数须为1–12");return value.toPlainString();}

}
