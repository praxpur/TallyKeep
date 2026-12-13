package cn.localledger.app

import java.math.BigDecimal

object InstallmentGroupMath {
    class Change(@JvmField val balance: BigDecimal, @JvmField val reserved: BigDecimal)

    @JvmStatic
    fun calculate(
        before: BigDecimal,
        reservedBefore: BigDecimal,
        signedPosted: BigDecimal,
        originalExpense: BigDecimal,
        ownReserved: BigDecimal,
        restore: Boolean
    ): Change {
        require(!(reservedBefore.signum() < 0 || originalExpense.signum() < 0 || ownReserved.signum() < 0)) { "整组余额或占额参数无效" }
        for (value in arrayOf(before, reservedBefore, signedPosted, originalExpense, ownReserved)) {
            require(value.scale() <= 2) { "金额最多两位小数" }
        }
        var delta = signedPosted.add(originalExpense)
        if (!restore) delta = delta.negate()
        val reserved = reservedBefore.add(if (restore) ownReserved else ownReserved.negate())
        require(reserved.signum() >= 0) { "整组占额超过当前占额" }
        return Change(before.add(delta), reserved)
    }
}
