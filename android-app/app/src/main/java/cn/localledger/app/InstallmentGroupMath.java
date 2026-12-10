package cn.localledger.app;
import java.math.BigDecimal;
final class InstallmentGroupMath {
 private InstallmentGroupMath(){}
 static final class Change {final BigDecimal balance,reserved;Change(BigDecimal balance,BigDecimal reserved){this.balance=balance;this.reserved=reserved;}}
 static Change calculate(BigDecimal before,BigDecimal reservedBefore,BigDecimal signedPosted,BigDecimal originalExpense,BigDecimal ownReserved,boolean restore){if(before==null||reservedBefore==null||signedPosted==null||originalExpense==null||ownReserved==null||reservedBefore.signum()<0||originalExpense.signum()<0||ownReserved.signum()<0)throw new IllegalArgumentException("整组余额或占额参数无效");for(BigDecimal value:new BigDecimal[]{before,reservedBefore,signedPosted,originalExpense,ownReserved})if(value.scale()>2)throw new IllegalArgumentException("金额最多两位小数");BigDecimal delta=signedPosted.add(originalExpense);if(!restore)delta=delta.negate();BigDecimal reserved=reservedBefore.add(restore?ownReserved:ownReserved.negate());if(reserved.signum()<0)throw new IllegalArgumentException("整组占额超过当前占额");return new Change(before.add(delta),reserved);}
}
