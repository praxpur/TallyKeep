package cn.localledger.app;
import java.math.BigDecimal;import org.json.JSONObject;
public final class BudgetMathCheck {
 static int checks;
 static BudgetStore.Budget budget(String id,String month,String kind,String category,String account,String base,String adjustment,String income,String expense){return new BudgetStore.Budget(id,month,id,kind,category,account,new BigDecimal(base),0,new BigDecimal(adjustment),new BigDecimal(income),new BigDecimal(expense));}
 static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);checks++;}
 static void eq(String expected,BigDecimal actual){check(new BigDecimal(expected).compareTo(actual)==0,expected+" != "+actual);}
 public static void main(String[] args)throws Exception{
 checks=0;
 BudgetStore.Budget a=budget("a","2026-11","expenses","food","","100","0","0","30"),b=budget("b","2026-11","expenses","travel","","200","0","0","10");
 eq("70",a.transferable());check(BudgetStore.compatible(a,b),"distinct category budgets");
 BudgetStore.Budget refunded=budget("r","2026-11","expenses","food","","100","0","0","-40");eq("100",refunded.transferable());
 eq("0",budget("o","2026-11","expenses","food","","100","0","0","120").transferable());
 check(!BudgetStore.compatible(a,budget("c","2026-12","expenses","travel","","100","0","0","0")),"no cross-month transfer");
 check(!BudgetStore.compatible(a,budget("c","2026-11","income","travel","","100","0","0","0")),"no cross-direction transfer");
 check(!BudgetStore.compatible(a,budget("c","2026-11","expenses","","","100","0","0","0")),"parent and child scopes overlap");
 eq("70",budget("n","2026-11","balance","","","100","0","50","20").remaining());
 for(String invalid:new String[]{"-1","0.001","1e100","NaN"}){try{BudgetStore.money(invalid);throw new AssertionError("accepted "+invalid);}catch(IllegalArgumentException expected){checks++;}}
 check(BudgetStore.isCny(new JSONObject().put("currency","CNY")),"CNY");check(!BudgetStore.isCny(new JSONObject().put("currency","USD")),"no FX mixing");check(!BudgetStore.isCny(new JSONObject().put("primaryCurrency","USD")),"unknown original foreign currency");
 System.out.println("PASS "+checks+" budget math checks (no database execution)");
 }
}
