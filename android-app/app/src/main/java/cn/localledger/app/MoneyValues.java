package cn.localledger.app;
import java.math.BigDecimal;
/** Bounded cent-precision values; no floating point or unbounded exponent expansion. */
final class MoneyValues {
 private static final BigDecimal MAX=new BigDecimal("9999999999999999.99");
 private MoneyValues(){}
 static BigDecimal parse(String text,boolean allowNegative){
  if(text==null)throw new IllegalArgumentException("金额格式无效");
  String trimmed=text.trim();
  if(trimmed.isEmpty()||trimmed.length()>80||trimmed.indexOf('e')>=0||trimmed.indexOf('E')>=0)throw new IllegalArgumentException("金额格式无效");
  try{
   BigDecimal value=new BigDecimal(trimmed);
   if(value.scale()>2||value.abs().compareTo(MAX)>0||(!allowNegative&&(value.signum()<0||trimmed.startsWith("-"))))throw new NumberFormatException();
   if(value.signum()==0&&trimmed.startsWith("-"))return value.abs();
   return value;
  }catch(NumberFormatException e){throw new IllegalArgumentException("金额须在支持范围内，最多两位小数");}
 }
}
