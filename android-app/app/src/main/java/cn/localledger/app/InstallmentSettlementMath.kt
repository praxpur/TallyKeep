package cn.localledger.app

import java.math.BigDecimal

object InstallmentSettlementMath {
    class Quote(
        p: BigDecimal,
        f: BigDecimal,
        charged: BigDecimal,
        extra: BigDecimal
    ) {
        @JvmField val principal: BigDecimal = p
        @JvmField val contractFee: BigDecimal = f
        @JvmField val chargedFee: BigDecimal = charged
        @JvmField val waivedFee: BigDecimal = f.subtract(charged)
        @JvmField val extraFee: BigDecimal = extra
        @JvmField val total: BigDecimal = p.add(charged).add(extra)
    }

    @JvmStatic
    fun quote(
        periods: List<CreditInstallmentMath.Period>,
        executed: Set<Int>,
        chargedFee: BigDecimal,
        extraFee: BigDecimal
    ): Quote {
        var principal = BigDecimal.ZERO.setScale(2)
        var fee = BigDecimal.ZERO.setScale(2)
        var pending = 0
        val known = mutableSetOf<Int>()
        for (period in periods) {
            require(known.add(period.index)) { "分期期次重复" }
            if (!period.skipped && !executed.contains(period.index)) {
                pending++
                principal = principal.add(period.principal)
                fee = fee.add(period.fee)
            }
        }
        require(known.containsAll(executed) && pending != 0) { "没有待结清期次或已执行标识无效" }
        val charged = MoneyValues.parse(chargedFee.toPlainString(), false).setScale(2)
        val extra = MoneyValues.parse(extraFee.toPlainString(), false).setScale(2)
        require(charged <= fee) { "实际剩余手续费不能超过合同剩余额，额外费用请单列" }
        val result = Quote(principal, fee, charged, extra)
        require(result.total <= BigDecimal("9999999999999.99")) { "结清金额超过账期计算范围" }
        return result
    }
}
