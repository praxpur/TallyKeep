package cn.localledger.app

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Collections

/** Pure installment preview; it neither posts a bill nor assigns bank statement debt. */
object CreditInstallmentMath {
    private val MAX = BigDecimal("9999999999999.99")
    private val ZERO = BigDecimal("0.00")

    class Period(
        @JvmField val index: Int,
        @JvmField val dueAt: Long,
        principal: BigDecimal,
        fee: BigDecimal,
        @JvmField val skipped: Boolean
    ) {
        @JvmField val principal: BigDecimal
        @JvmField val fee: BigDecimal

        init {
            if (index !in 1..120 || dueAt <= 0) throw invalid("分期期号或日期无效")
            this.principal = money(principal, false)
            this.fee = money(fee, false)
        }

        fun total(): BigDecimal = principal.add(fee)
    }

    class Amounts(principal: BigDecimal, fee: BigDecimal) {
        @JvmField val principal: BigDecimal = money(principal, false)
        @JvmField val fee: BigDecimal = money(fee, false)
    }

    /** Modes: monthly/first fees; first/last/first_round/last_round remainder. */
    @JvmStatic
    fun preview(
        principal: BigDecimal,
        fee: BigDecimal,
        count: Int,
        alreadyExecuted: Int,
        firstTime: Long,
        zone: String?,
        feeMode: String?,
        remainderMode: String?
    ): List<Period> {
        val validPrincipal = money(principal, true)
        val validFee = money(fee, false)
        if (count !in 1..120 || alreadyExecuted < 0 || alreadyExecuted > count) {
            throw invalid("分期数须为 1–120，已执行期数不能超过总期数")
        }
        if (feeMode != "monthly" && feeMode != "first") {
            throw invalid("手续费方式须为按月均摊或首期全额")
        }
        val validRemainder = validateMode(remainderMode)
        if (firstTime <= 0 || zone == null) throw invalid("首期日期或时区无效")
        val first: ZonedDateTime = try {
            Instant.ofEpochMilli(firstTime).atZone(ZoneId.of(zone))
        } catch (_: RuntimeException) {
            throw invalid("首期日期或时区无效")
        }
        val principals = allocate(validPrincipal, count, validRemainder)
        val fees: Array<BigInteger> = if (feeMode == "first") {
            Array(count) { i -> if (i == 0) validFee.unscaledValue() else BigInteger.ZERO }
        } else {
            allocate(validFee, count, validRemainder)
        }
        val periods = ArrayList<Period>(count)
        try {
            for (i in 0 until count) {
                // Always advance from the original anchor, restoring day 31 after short months.
                val due = first.plusMonths(i.toLong())
                if (due.year > 2100) throw invalid("分期日期超过支持范围")
                periods.add(
                    Period(
                        i + 1,
                        due.toInstant().toEpochMilli(),
                        BigDecimal(principals[i], 2),
                        BigDecimal(fees[i], 2),
                        i < alreadyExecuted
                    )
                )
            }
        } catch (_: DateTimeException) {
            throw invalid("分期日期超过支持范围")
        } catch (_: ArithmeticException) {
            throw invalid("分期日期超过支持范围")
        }
        return Collections.unmodifiableList(periods)
    }

    /** Changes amounts only; dates, skipped markers and original principal/fee totals are immutable. */
    @JvmStatic
    fun override(
        source: List<Period>,
        changes: Map<Int, Amounts?>,
        principalTotal: BigDecimal,
        feeTotal: BigDecimal
    ): List<Period> {
        validatePlan(source)
        val validPrincipal = money(principalTotal, true)
        val validFee = money(feeTotal, false)
        requireTotals(source, validPrincipal, validFee)
        for ((key, value) in changes) {
            if (key < 1 || key > source.size || value == null) throw invalid("自定义分期期号或金额无效")
        }
        val result = ArrayList<Period>(source.size)
        for (period in source) {
            val replacement = changes[period.index]
            result.add(
                if (replacement == null) period
                else Period(period.index, period.dueAt, replacement.principal, replacement.fee, period.skipped)
            )
        }
        requireTotals(result, validPrincipal, validFee)
        return Collections.unmodifiableList(result)
    }

    /** Reservation is future principal/fees only, never an account posting or an expense total. */
    @JvmStatic
    fun pendingReserved(
        periods: List<Period>,
        executed: Set<Int>,
        includePrincipal: Boolean,
        includeFee: Boolean
    ): BigDecimal {
        validatePlan(periods)
        for (index in executed) {
            if (index < 1 || index > periods.size) throw invalid("已入账期号无效")
        }
        var pending = ZERO
        for (period in periods) {
            if (period.skipped || executed.contains(period.index)) continue
            if (includePrincipal) pending = pending.add(period.principal)
            if (includeFee) pending = pending.add(period.fee)
        }
        return pending
    }

    private fun allocate(total: BigDecimal, count: Int, mode: String): Array<BigInteger> {
        validateMode(mode)
        val cents = total.unscaledValue()
        val divisor = BigInteger.valueOf(count.toLong())
        val base = if (mode.endsWith("_round")) {
            BigDecimal(cents).divide(BigDecimal(divisor), 0, RoundingMode.HALF_UP).toBigIntegerExact()
        } else {
            cents.divide(divisor)
        }
        val special = cents.subtract(base.multiply(BigInteger.valueOf((count - 1).toLong())))
        if (special.signum() < 0) {
            throw invalid("四舍五入使余数期金额为负，请改用首期或末期取余，或调整期数")
        }
        val values = Array(count) { base }
        values[if (mode.startsWith("first")) 0 else count - 1] = special
        return values
    }

    private fun validateMode(mode: String?): String {
        if (mode != "first" && mode != "last" && mode != "first_round" && mode != "last_round") {
            throw invalid("余数计入方式无效")
        }
        return mode
    }

    private fun money(amount: BigDecimal?, positive: Boolean): BigDecimal {
        if (amount == null || amount.scale() > 2 || amount.signum() < 0 ||
            amount > MAX || (positive && amount.signum() == 0)
        ) {
            throw invalid("分期金额须在支持范围内，最多两位小数")
        }
        return amount.setScale(2)
    }

    private fun validatePlan(periods: List<Period>?) {
        if (periods.isNullOrEmpty() || periods.size > 120) throw invalid("分期预览无效")
        var unskipped = false
        var previous = 0L
        var principalTotal = ZERO
        var feeTotal = ZERO
        for (i in periods.indices) {
            val period = periods[i]
            if (period.index != i + 1 || period.dueAt <= previous) {
                throw invalid("分期期号或日期顺序无效")
            }
            if (period.skipped && unskipped) throw invalid("已执行期数必须为连续的前置期数")
            unskipped = unskipped || !period.skipped
            previous = period.dueAt
            principalTotal = principalTotal.add(period.principal)
            feeTotal = feeTotal.add(period.fee)
        }
        money(principalTotal, true)
        money(feeTotal, false)
    }

    private fun requireTotals(periods: List<Period>, principal: BigDecimal, fee: BigDecimal) {
        var p = ZERO
        var f = ZERO
        for (period in periods) {
            p = p.add(period.principal)
            f = f.add(period.fee)
        }
        if (p.compareTo(principal) != 0 || f.compareTo(fee) != 0) {
            throw invalid("自定义每期本金或手续费合计与原定总额不一致，请重新调整")
        }
    }

    private fun invalid(message: String) = IllegalArgumentException(message)
}
