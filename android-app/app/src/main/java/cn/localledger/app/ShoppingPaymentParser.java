package cn.localledger.app;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;
import java.util.regex.*;

/** Conservative text rules: an order total alone never proves a completed payment. */
final class ShoppingPaymentParser {
  static final Map<String,String> APPS;
  static {Map<String,String> apps=new LinkedHashMap<>();apps.put("com.taobao.taobao","淘宝");apps.put("com.sankuai.meituan","美团");apps.put("com.sankuai.meituan.takeoutnew","美团外卖");apps.put("com.jingdong.app.mall","京东");apps.put("com.xunmeng.pinduoduo","拼多多");apps.put("cn.qimate.bike","7MA出行");APPS=Collections.unmodifiableMap(apps);}
  private static final String NUM="(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,9})(?:\\.[0-9]{1,2})?";
  private static final Pattern INLINE_PAID=Pattern.compile("(?:已支付|已付款|支付成功|付款成功|扣款成功|扣款|实付)\\s*[¥￥]?\\s*("+NUM+")\\s*元?");
  private static final Pattern CURRENCY_LINE=Pattern.compile("(?:[¥￥]\\s*("+NUM+")|(?<![\\d.])("+NUM+")\\s*元)");
  private static final Pattern NON_AMOUNT_CONTEXT=Pattern.compile("骑行卡|月卡|次卡|余额|押金|公里|km|kcal|分钟|秒");
  static final class Result {
    final String amount,source,merchant,order,paymentMethod;final long time;final boolean explicitTime;
    Result(String a,String s,String m,String o,String method,long t,boolean explicit){amount=a;source=s;merchant=m;order=o;paymentMethod=method;time=t;explicitTime=explicit;}
  }
  static List<String> lines(String text){List<String> out=new ArrayList<>();if(text==null||text.length()>12000)return out;for(String line:Normalizer.normalize(text,Normalizer.Form.NFKC).split("[\\r\\n]+")){String value=line.trim();if(!value.isEmpty()&&(out.isEmpty()||!out.get(out.size()-1).equals(value)))out.add(value);}return out;}
  static Set<String> fields(List<String> lines,String... labels){Set<String> out=new LinkedHashSet<>();for(String label:labels)for(int i=0;i<lines.size();i++){String line=lines.get(i);if(line.equals(label)||line.equals(label+":")){if(i+1<lines.size())out.add(lines.get(i+1));}else if(line.startsWith(label+":"))out.add(line.substring(label.length()+1).trim());else if(line.startsWith(label+" "))out.add(line.substring(label.length()+1).trim());else if(line.startsWith(label+"¥"))out.add(line.substring(label.length()).trim());}return out;}
  static String single(Set<String> values){return values.size()==1?values.iterator().next():"";}
  static String order(List<String> lines){String value=single(fields(lines,"订单编号","订单号","订单号码"));return value.matches("[A-Za-z0-9_-]{8,64}")?value:"";}
  static String merchant(List<String> lines){String value=single(fields(lines,"商家名称","商户名称","店铺名称","收款方"));return value.length()<=100?value:"";}
  static Result parse(String pkg,String text,long observedAt){
    return parseWithSource(APPS.get(pkg),text,observedAt);
  }
  static Result parseWithSource(String source,String text,long observedAt){
    if(source==null||source.isEmpty())return null;List<String> lines=lines(text);if(lines.isEmpty())return null;
    boolean success=false;
    for(String line:lines){
      if(line.matches(".*(?:待支付|待付款|支付中|支付失败|付款失败|交易关闭|交易取消|已取消|退款中|退款成功|已退款|已全额退款|退款完成|待退款|输入密码|确认付款|确认支付|立即支付).*$"))return null;
      if(line.matches("(?:支付成功|付款成功|交易成功|已支付|已付款|扣款成功|自动扣款成功|免密支付成功|支付完成|付款完成|订单已完成|订单状态[: ]*(?:支付成功|付款成功|已支付|已付款|交易成功))")||INLINE_PAID.matcher(line).matches())success=true;
    }
    if(!success)return null;
    Set<String> amounts=new LinkedHashSet<>();
    for(String raw:fields(lines,"实付金额","实付款","实付","实际支付","支付金额","付款金额","扣款金额","本次消费","消费金额")){
      String value=raw.replaceAll("^(?:人民币|CNY)\\s*","").replaceAll("^[¥￥]\\s*","").replaceAll("\\s*元$","").trim();
      if(!value.matches(NUM))return null;
      BigDecimal amount=new BigDecimal(value.replace(",",""));if(amount.signum()<=0)return null;amounts.add(amount.setScale(2).toPlainString());
    }
    if(amounts.isEmpty()){
      for(String line:lines){Matcher m=INLINE_PAID.matcher(line);if(m.matches()){BigDecimal amount=new BigDecimal(m.group(1).replace(",",""));if(amount.signum()>0)amounts.add(amount.setScale(2).toPlainString());}}
    }
    if(amounts.isEmpty()){
      for(int i=0;i<lines.size();i++){
        String line=lines.get(i);
        if(AlipayPageParser.isNonPaymentContext(lines,i)||NON_AMOUNT_CONTEXT.matcher(line).find())continue;
        Matcher m=CURRENCY_LINE.matcher(line);
        while(m.find()){String num=m.group(1)!=null?m.group(1):m.group(2);BigDecimal amount=new BigDecimal(num.replace(",",""));if(amount.signum()>0)amounts.add(amount.setScale(2).toPlainString());}
        if(i+1<lines.size()){
          String next=lines.get(i+1);
          if((line.equals("¥")||line.equals("￥"))&&next.matches(NUM)){BigDecimal amount=new BigDecimal(next.replace(",",""));if(amount.signum()>0)amounts.add(amount.setScale(2).toPlainString());}
          else if(line.matches(NUM)&&next.equals("元")){BigDecimal amount=new BigDecimal(line.replace(",",""));if(amount.signum()>0)amounts.add(amount.setScale(2).toPlainString());}
        }
      }
    }
    if(amounts.size()!=1)return null;
    Set<String> dates=fields(lines,"支付时间","付款时间","扣款时间");long time=observedAt;boolean explicit=false;if(!dates.isEmpty()){if(dates.size()!=1)return null;String value=single(dates).replace('/','-');try{time=LocalDateTime.parse(value,DateTimeFormatter.ofPattern(value.length()==19?"uuuu-MM-dd HH:mm:ss":"uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();if(time<=0||time>observedAt+60000)return null;explicit=true;}catch(Exception e){return null;}}
    return new Result(single(amounts),source,merchant(lines),order(lines),single(fields(lines,"支付方式","付款方式")),time,explicit);
  }
}
