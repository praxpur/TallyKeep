package cn.localledger.app;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Objects;

/**
 * Credit-cycle calendar only; this class never calculates debt or posts money.
 *
 * Equivalence policy where original-product behavior is unproven: a configured
 * day missing from a short month is clamped to that month's last day. A fixed
 * repayment day is the first such clamped day on or after the statement date.
 * These are local calendar dates, not bank clearing or posting timestamps.
 */
public final class CreditCycleDates {
  private CreditCycleDates() {}

  public static final String EQUIVALENCE_NOTE =
      "短月账单日和固定还款日取月末；固定还款日取出账日当天或之后的首次对应日期。此为账期日期的等价规则，非银行实际入账时间。";

  public static final class Cycle {
    public final LocalDate startInclusive;
    public final LocalDate endExclusive;
    public final LocalDate statementDate;
    public final LocalDate repaymentDate;
    public final ZoneId zoneId;

    private Cycle(LocalDate start, LocalDate end, LocalDate statement,
                  LocalDate repayment, ZoneId zone) {
      startInclusive = start;
      endExclusive = end;
      statementDate = statement;
      repaymentDate = repayment;
      zoneId = zone;
    }

    public boolean contains(LocalDate date) {
      Objects.requireNonNull(date, "date");
      return !date.isBefore(startInclusive) && date.isBefore(endExclusive);
    }

    public boolean contains(Instant instant) {
      return contains(Objects.requireNonNull(instant, "instant").atZone(zoneId).toLocalDate());
    }

    /** Start/end of calendar days use ZoneRules, including DST transitions. */
    public long startMillis() { return startInclusive.atStartOfDay(zoneId).toInstant().toEpochMilli(); }
    public long endMillis() { return endExclusive.atStartOfDay(zoneId).toInstant().toEpochMilli(); }
  }

  public static Cycle forDate(Instant instant, int billingDay,
                             boolean statementDayInCurrentCycle,
                             String repayMode, int repayValue, ZoneId zoneId) {
    Objects.requireNonNull(instant, "instant");
    Objects.requireNonNull(zoneId, "zoneId");
    return forDate(instant.atZone(zoneId).toLocalDate(), billingDay,
        statementDayInCurrentCycle, repayMode, repayValue, zoneId);
  }

  /**
   * true: statement-day purchases belong to the cycle closing that day.
   * false: statement-day purchases belong to the following cycle.
   * Returned bounds always describe whole local days: [start, end).
   */
  public static Cycle forDate(LocalDate transactionDate, int billingDay,
                             boolean statementDayInCurrentCycle,
                             String repayMode, int repayValue, ZoneId zoneId) {
    Objects.requireNonNull(transactionDate, "transactionDate");
    Objects.requireNonNull(zoneId, "zoneId");
    if (billingDay < 1 || billingDay > 31)
      throw new IllegalArgumentException("账单日须为 1–31");
    if (!"fixed".equals(repayMode) && !"offset".equals(repayMode))
      throw new IllegalArgumentException("还款日期类型无效");
    if (repayValue < 1 || repayValue > ("fixed".equals(repayMode) ? 31 : 60))
      throw new IllegalArgumentException("还款日须为 1–31，或账单日后 1–60 天");
    try {
      YearMonth statementMonth = YearMonth.from(transactionDate);
      LocalDate statement = clampedDay(statementMonth, billingDay);
      if (transactionDate.isAfter(statement)
          || (!statementDayInCurrentCycle && transactionDate.equals(statement))) {
        statementMonth = statementMonth.plusMonths(1);
        statement = clampedDay(statementMonth, billingDay);
      }
      LocalDate previousStatement = clampedDay(statementMonth.minusMonths(1), billingDay);
      LocalDate start = statementDayInCurrentCycle ? previousStatement.plusDays(1) : previousStatement;
      LocalDate end = statementDayInCurrentCycle ? statement.plusDays(1) : statement;
      LocalDate repayment;
      if ("offset".equals(repayMode)) {
        repayment = statement.plusDays(repayValue);
      } else {
        repayment = clampedDay(statementMonth, repayValue);
        if (repayment.isBefore(statement))
          repayment = clampedDay(statementMonth.plusMonths(1), repayValue);
      }
      return new Cycle(start, end, statement, repayment, zoneId);
    } catch (DateTimeException | ArithmeticException e) {
      throw new IllegalArgumentException("日期超出可计算账期范围", e);
    }
  }

  private static LocalDate clampedDay(YearMonth month, int day) {
    return month.atDay(Math.min(day, month.lengthOfMonth()));
  }
}
