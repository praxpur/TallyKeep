package cn.localledger.app;

import org.json.*;

/** A posted expense refund does not imply cancellation of future bank installments. */
final class InstallmentRefundPolicy {
  static final String NOTE="仅退回这笔已入账金额；不会取消未来分期、减少后续本金或释放待入账占额。银行已取消后续扣款时，仍需另外核对分期计划。";
  private InstallmentRefundPolicy() {}
  static boolean eligible(JSONObject parent) {
    if (parent.optString("creditInstallmentId", "").isEmpty() || BillAccounting.refund(parent)
        || !"expenses".equals(parent.optString("transactionType"))) return false;
    String role=parent.optString("creditInstallmentRole"),kind=parent.optString("creditInstallmentKind");
    return (kind.equals("consume") && (role.equals("principal") || role.equals("settlement_principal")))
        || ((kind.equals("consume") || kind.equals("statement")) && (role.equals("fee") || role.equals("settlement_fee")));
  }
  static void validate(JSONObject parent,JSONObject refund) throws JSONException {
    if (!eligible(parent)) throw new JSONException("该分期明细不能作为普通收支退款；账单分期本金重排需要单独核对");
    if (!parent.optString("billId").equals(refund.optString("refundOf"))
        || !"income".equals(refund.optString("transactionType"))
        || refund.getLong("transactionTime") < parent.getLong("transactionTime"))
      throw new JSONException("分期退款必须关联原明细，且不能早于原明细入账时间");
  }
}
