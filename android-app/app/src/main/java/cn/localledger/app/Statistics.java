package cn.localledger.app;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
/** Exact signed aggregates. count includes each accepted entry, including refund offsets. */
public final class Statistics {
 public final BigDecimal[] daily;
 public final Map<String,BigDecimal> categories=new LinkedHashMap<>();
 public BigDecimal total=BigDecimal.ZERO;
 public int count,negativeCount;
 public Statistics(int days){if(days<0)throw new IllegalArgumentException("days must not be negative");daily=new BigDecimal[days];Arrays.fill(daily,BigDecimal.ZERO);}
 public void add(int day,String category,BigDecimal amount){if(day<1||day>daily.length||amount==null)return;daily[day-1]=daily[day-1].add(amount);String key=category==null||category.isEmpty()?"其他":category;categories.put(key,categories.getOrDefault(key,BigDecimal.ZERO).add(amount));total=total.add(amount);count++;if(amount.signum()<0)negativeCount++;}
 public List<Map.Entry<String,BigDecimal>> sorted(){ArrayList<Map.Entry<String,BigDecimal>> list=new ArrayList<>(categories.entrySet());list.sort((a,b)->b.getValue().compareTo(a.getValue()));return list;}
 /** Pie slices describe only positive category net amounts, never the signed net total. */
 public BigDecimal positiveCategoryTotal(){BigDecimal sum=BigDecimal.ZERO;for(BigDecimal value:categories.values())if(value.signum()>0)sum=sum.add(value);return sum;}
 public boolean hasNegativeCategories(){for(BigDecimal value:categories.values())if(value.signum()<0)return true;return false;}
 public boolean hasDailyValues(){for(BigDecimal value:daily)if(value.signum()!=0)return true;return false;}
 /** Includes zero so the baseline remains visible for positive, negative and mixed series. */
 static final class SignedRange {
  final BigDecimal min,max,span;
  SignedRange(BigDecimal[] values){BigDecimal low=BigDecimal.ZERO,high=BigDecimal.ZERO;for(BigDecimal value:values)if(value!=null){if(value.compareTo(low)<0)low=value;if(value.compareTo(high)>0)high=value;}min=low;max=high;span=high.subtract(low);}
  float fractionFromTop(BigDecimal value){if(span.signum()==0)return 1f;return max.subtract(value==null?BigDecimal.ZERO:value).divide(span,12,RoundingMode.HALF_UP).floatValue();}
 }
}
