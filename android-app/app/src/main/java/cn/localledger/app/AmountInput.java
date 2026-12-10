package cn.localledger.app;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Bounded decimal keypad state. Financial persistence validates the final amount separately. */
final class AmountInput {
  private String value="",operator="";
  private BigDecimal left;
  private boolean replace;
  String display(){return value.isEmpty()?"0.00":value;}
  void clear(){value="";operator="";left=null;replace=false;}
  void set(BigDecimal amount){MoneyValues.parse(amount.toPlainString(),true);value=amount.stripTrailingZeros().toPlainString();operator="";left=null;replace=true;}
  void digit(String key){
    if(!key.matches("[0-9.]"))throw new IllegalArgumentException("无效金额按键");
    String current=replace?"":value;
    if(key.equals(".")){
      if(current.contains("."))return;
      current=current.isEmpty()?"0.":current+".";
    }else{
      if(current.equals("0"))current="";
      current+=key;
    }
    int dot=current.indexOf('.');
    if((dot<0?current.length():dot)>16||(dot>=0&&current.length()-dot-1>2))return;
    if(!current.endsWith("."))MoneyValues.parse(current,true);
    value=current;replace=false;
  }
  void backspace(){
    if(replace){
      if(!operator.isEmpty()){operator="";left=null;replace=false;return;}
      replace=false;
    }
    if(!value.isEmpty())value=value.substring(0,value.length()-1);
    if(value.equals("-"))value="";
  }
  void operation(String next){
    if(!next.equals("+")&&!next.equals("−")&&!next.equals("×")&&!next.equals("÷"))throw new IllegalArgumentException("无效运算符");
    if(!operator.isEmpty()&&!replace)finish();
    left=MoneyValues.parse(display(),true);operator=next;replace=true;
  }
  BigDecimal finish(){
    if(operator.isEmpty())return MoneyValues.parse(display(),true);
    if(replace)throw new IllegalArgumentException("请先输入第二个金额");
    BigDecimal right=MoneyValues.parse(display(),true),result;
    switch(operator){
      case "+":result=left.add(right);break;
      case "−":result=left.subtract(right);break;
      case "×":result=left.multiply(right).setScale(2,RoundingMode.HALF_UP);break;
      default:if(right.signum()==0)throw new IllegalArgumentException("除数不能为零");result=left.divide(right,2,RoundingMode.HALF_UP);
    }
    MoneyValues.parse(result.toPlainString(),true);
    value=result.stripTrailingZeros().toPlainString();operator="";left=null;replace=true;return result;
  }
}
