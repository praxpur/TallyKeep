package cn.localledger.app;

import java.math.BigDecimal;
import org.json.JSONObject;

/** Net income/expense on the record date. Cash posting direction remains unchanged. */
final class BillAccounting {
  static final String POLICY_NOTE="关联退款按退款发生日期抵扣对应收支";
  private BillAccounting() {}
  static boolean refund(JSONObject bill){return !bill.optString("refundOf", "").trim().isEmpty();}
  static String direction(JSONObject bill){String cash=bill.optString("transactionType");if(!bill.optString("creditInstallmentId","").trim().isEmpty()&&"statement".equals(bill.optString("creditInstallmentKind"))&&(bill.optString("creditInstallmentRole").equals("principal")||bill.optString("creditInstallmentRole").equals("settlement_principal")||bill.optString("creditInstallmentRole").equals("adjustment")))return "transfer";if(!refund(bill))return cash;if("income".equals(cash))return "expenses";if("expenses".equals(cash))return "income";throw new IllegalArgumentException("退款的收支方向无效");}
  static BigDecimal amount(JSONObject bill){BigDecimal amount=new BigDecimal(bill.optString("amount"));if(amount.signum()<0)throw new IllegalArgumentException("原始金额不能为负数");return refund(bill)?amount.negate():amount;}
  static BigDecimal income(JSONObject bill){return "income".equals(direction(bill))?amount(bill):BigDecimal.ZERO;}
  static BigDecimal expense(JSONObject bill){return "expenses".equals(direction(bill))?amount(bill):BigDecimal.ZERO;}
}
