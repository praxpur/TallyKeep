package cn.localledger.app

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.min

/**
 * Credit-cycle calendar only; this class never calculates debt or posts money.
 *
 * Equivalence policy where original-product behavior is unproven: a configured
 * day missing from a short month is clamped to that month's last day. A fixed
 * repayment day is the first such clamped day on or after the statement date.
 * These are local calendar dates, not bank clearing or posting timestamps.
 */
object CreditCycleDates {
    const val EQUIVALENCE_NOTE =
        "短月账单日和固定还款日取月末；固定还款日取出账日当天或之后的首次对应日期。此为账期日期的等价规则，非银行实际入账时间。"

    class Cycle internal constructor(
        @JvmField val startInclusive: LocalDate,
        @JvmField val endExclusive: LocalDate,
        @JvmField val statementDate: LocalDate,
        @JvmField val repaymentDate: LocalDate,
        @JvmField val zoneId: ZoneId
    ) {
        fun contains(date: LocalDate): Boolean = !date.isBefore(startInclusive) && date.isBefore(endExclusive)

        fun contains(instant: Instant): Boolean = contains(instant.atZone(zoneId).toLocalDate())

        /** Start/end of calendar days use ZoneRules, including DST transitions. */
        fun startMillis(): Long = startInclusive.atStartOfDay(zoneId).toInstant().toEpochMilli()

        fun endMillis(): Long = endExclusive.atStartOfDay(zoneId).toInstant().toEpochMilli()
    }

    @JvmStatic
    fun forDate(
        instant: Instant,
        billingDay: Int,
        statementDayInCurrentCycle: Boolean,
        repayMode: String,
        repayValue: Int,
        zoneId: ZoneId
    ): Cycle = forDate(
        instant.atZone(zoneId).toLocalDate(),
        billingDay,
        statementDayInCurrentCycle,
        repayMode,
        repayValue,
        zoneId
    )

    /**
     * true: statement-day purchases belong to the cycle closing that day.
     * false: statement-day purchases belong to the following cycle.
     * Returned bounds always describe whole local days: [start, end).
     */
    @JvmStatic
    fun forDate(
        transactionDate: LocalDate,
        billingDay: Int,
        statementDayInCurrentCycle: Boolean,
        repayMode: String,
        repayValue: Int,
        zoneId: ZoneId
    ): Cycle {
        require(billingDay in 1..31) { "账单日须为 1–31" }
        require(repayMode == "fixed" || repayMode == "offset") { "还款日期类型无效" }
        require(repayValue in 1..(if (repayMode == "fixed") 31 else 60)) { "还款日须为 1–31，或账单日后 1–60 天" }
        return try {
            var statementMonth = YearMonth.from(transactionDate)
            var statement = clampedDay(statementMonth, billingDay)
            if (transactionDate.isAfter(statement) || (!statementDayInCurrentCycle && transactionDate == statement)) {
                statementMonth = statementMonth.plusMonths(1)
                statement = clampedDay(statementMonth, billingDay)
            }
            val previousStatement = clampedDay(statementMonth.minusMonths(1), billingDay)
            val start = if (statementDayInCurrentCycle) previousStatement.plusDays(1) else previousStatement
            val end = if (statementDayInCurrentCycle) statement.plusDays(1) else statement
            val repayment = if (repayMode == "offset") {
                statement.plusDays(repayValue.toLong())
            } else {
                val candidate = clampedDay(statementMonth, repayValue)
                if (candidate.isBefore(statement)) clampedDay(statementMonth.plusMonths(1), repayValue) else candidate
            }
            Cycle(start, end, statement, repayment, zoneId)
        } catch (e: DateTimeException) {
            throw IllegalArgumentException("日期超出可计算账期范围", e)
        } catch (e: ArithmeticException) {
            throw IllegalArgumentException("日期超出可计算账期范围", e)
        }
    }

    private fun clampedDay(month: YearMonth, day: Int): LocalDate =
        month.atDay(min(day, month.lengthOfMonth()))
}
