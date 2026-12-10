package cn.localledger.app;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Pure installment preview; it neither posts a bill nor assigns bank statement debt. */
public final class CreditInstallmentMath {
  private static final BigDecimal MAX = new BigDecimal("9999999999999.99");
  private static final BigDecimal ZERO = new BigDecimal("0.00");
  private CreditInstallmentMath() {}

  public static final class Period {
    public final int index;
    public final long dueAt;
    public final BigDecimal principal, fee;
    public final boolean skipped;
    public Period(int index, long dueAt, BigDecimal principal, BigDecimal fee, boolean skipped) {
      if (index < 1 || index > 120 || dueAt <= 0) throw invalid("分期期号或日期无效");
      this.index = index;
      this.dueAt = dueAt;
      this.principal = money(principal, false);
      this.fee = money(fee, false);
      this.skipped = skipped;
    }
    public BigDecimal total() { return principal.add(fee); }
  }

  public static final class Amounts {
    public final BigDecimal principal, fee;
    public Amounts(BigDecimal principal, BigDecimal fee) {
      this.principal = money(principal, false);
      this.fee = money(fee, false);
    }
  }

  /** Modes: monthly/first fees; first/last/first_round/last_round remainder. */
  public static List<Period> preview(BigDecimal principal, BigDecimal fee, int count,
                                      int alreadyExecuted, long firstTime, String zone,
                                      String feeMode, String remainderMode) {
    principal = money(principal, true);
    fee = money(fee, false);
    if (count < 1 || count > 120 || alreadyExecuted < 0 || alreadyExecuted > count)
      throw invalid("分期数须为 1–120，已执行期数不能超过总期数");
    if (!"monthly".equals(feeMode) && !"first".equals(feeMode))
      throw invalid("手续费方式须为按月均摊或首期全额");
    validateMode(remainderMode);
    if (firstTime <= 0 || zone == null) throw invalid("首期日期或时区无效");
    final ZonedDateTime first;
    try { first = Instant.ofEpochMilli(firstTime).atZone(ZoneId.of(zone)); }
    catch (RuntimeException error) { throw invalid("首期日期或时区无效"); }
    BigInteger[] principals = allocate(principal, count, remainderMode);
    BigInteger[] fees;
    if ("first".equals(feeMode)) {
      fees = new BigInteger[count];
      java.util.Arrays.fill(fees, BigInteger.ZERO);
      fees[0] = fee.unscaledValue();
    } else fees = allocate(fee, count, remainderMode);
    List<Period> periods = new ArrayList<>();
    try {
      for (int i = 0; i < count; i++) {
        // Always advance from the original anchor, restoring day 31 after short months.
        ZonedDateTime due = first.plusMonths(i);
        if (due.getYear() > 2100) throw invalid("分期日期超过支持范围");
        periods.add(new Period(i + 1, due.toInstant().toEpochMilli(),
            new BigDecimal(principals[i], 2), new BigDecimal(fees[i], 2), i < alreadyExecuted));
      }
    } catch (java.time.DateTimeException | ArithmeticException error) {
      throw invalid("分期日期超过支持范围");
    }
    return Collections.unmodifiableList(periods);
  }

  /** Changes amounts only; dates, skipped markers and original principal/fee totals are immutable. */
  public static List<Period> override(List<Period> source, Map<Integer, Amounts> changes,
                                       BigDecimal principalTotal, BigDecimal feeTotal) {
    validatePlan(source);
    Objects.requireNonNull(changes, "changes");
    principalTotal = money(principalTotal, true);
    feeTotal = money(feeTotal, false);
    requireTotals(source, principalTotal, feeTotal);
    for (Map.Entry<Integer, Amounts> entry : changes.entrySet())
      if (entry.getKey() == null || entry.getKey() < 1 || entry.getKey() > source.size()
          || entry.getValue() == null) throw invalid("自定义分期期号或金额无效");
    List<Period> result = new ArrayList<>();
    for (Period period : source) {
      Amounts replacement = changes.get(period.index);
      result.add(replacement == null ? period : new Period(period.index, period.dueAt,
          replacement.principal, replacement.fee, period.skipped));
    }
    requireTotals(result, principalTotal, feeTotal);
    return Collections.unmodifiableList(result);
  }

  /** Reservation is future principal/fees only, never an account posting or an expense total. */
  public static BigDecimal pendingReserved(List<Period> periods, Set<Integer> executed,
                                            boolean includePrincipal, boolean includeFee) {
    validatePlan(periods);
    Objects.requireNonNull(executed, "executed");
    for (Integer index : executed)
      if (index == null || index < 1 || index > periods.size()) throw invalid("已入账期号无效");
    BigDecimal pending = ZERO;
    for (Period period : periods) {
      if (period.skipped || executed.contains(period.index)) continue;
      if (includePrincipal) pending = pending.add(period.principal);
      if (includeFee) pending = pending.add(period.fee);
    }
    return pending;
  }

  private static BigInteger[] allocate(BigDecimal total, int count, String mode) {
    validateMode(mode);
    BigInteger cents = total.unscaledValue();
    BigInteger divisor = BigInteger.valueOf(count);
    BigInteger base = mode.endsWith("_round")
        ? new BigDecimal(cents).divide(new BigDecimal(divisor), 0, RoundingMode.HALF_UP).toBigIntegerExact()
        : cents.divide(divisor);
    BigInteger special = cents.subtract(base.multiply(BigInteger.valueOf(count - 1L)));
    if (special.signum() < 0)
      throw invalid("四舍五入使余数期金额为负，请改用首期或末期取余，或调整期数");
    BigInteger[] values = new BigInteger[count];
    java.util.Arrays.fill(values, base);
    values[mode.startsWith("first") ? 0 : count - 1] = special;
    return values;
  }

  private static void validateMode(String mode) {
    if (!"first".equals(mode) && !"last".equals(mode)
        && !"first_round".equals(mode) && !"last_round".equals(mode)) throw invalid("余数计入方式无效");
  }
  private static BigDecimal money(BigDecimal amount, boolean positive) {
    if (amount == null || amount.scale() > 2 || amount.signum() < 0
        || amount.compareTo(MAX) > 0 || (positive && amount.signum() == 0))
      throw invalid("分期金额须在支持范围内，最多两位小数");
    return amount.setScale(2);
  }
  private static void validatePlan(List<Period> periods) {
    if (periods == null || periods.isEmpty() || periods.size() > 120) throw invalid("分期预览无效");
    boolean unskipped = false;
    long previous = 0;
    BigDecimal principalTotal = ZERO, feeTotal = ZERO;
    for (int i = 0; i < periods.size(); i++) {
      Period period = periods.get(i);
      if (period == null || period.index != i + 1 || period.dueAt <= previous)
        throw invalid("分期期号或日期顺序无效");
      if (period.skipped && unskipped) throw invalid("已执行期数必须为连续的前置期数");
      unskipped |= !period.skipped;
      previous = period.dueAt;
      principalTotal = principalTotal.add(period.principal);
      feeTotal = feeTotal.add(period.fee);
    }
    money(principalTotal, true);
    money(feeTotal, false);
  }
  private static void requireTotals(List<Period> periods, BigDecimal principal, BigDecimal fee) {
    BigDecimal p = ZERO, f = ZERO;
    for (Period period : periods) { p = p.add(period.principal); f = f.add(period.fee); }
    if (p.compareTo(principal) != 0 || f.compareTo(fee) != 0)
      throw invalid("自定义每期本金或手续费合计与原定总额不一致，请重新调整");
  }
  private static IllegalArgumentException invalid(String message) { return new IllegalArgumentException(message); }
}
