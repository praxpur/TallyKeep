package cn.localledger.app

import java.math.BigDecimal
import java.math.RoundingMode

/** Bounded decimal keypad state. Financial persistence validates the final amount separately. */
internal class AmountInput {
    private var value = ""
    private var operator = ""
    private var left: BigDecimal? = null
    private var replace = false

    fun display(): String = if (value.isEmpty()) "0.00" else value

    fun clear() {
        value = ""
        operator = ""
        left = null
        replace = false
    }

    fun set(amount: BigDecimal) {
        MoneyValues.parse(amount.toPlainString(), true)
        value = amount.stripTrailingZeros().toPlainString()
        operator = ""
        left = null
        replace = true
    }

    fun digit(key: String) {
        require(key.matches(Regex("[0-9.]"))) { "无效金额按键" }
        var current = if (replace) "" else value
        if (key == ".") {
            if (current.contains(".")) return
            current = if (current.isEmpty()) "0." else "$current."
        } else {
            if (current == "0") current = ""
            current += key
        }
        val dot = current.indexOf('.')
        if ((if (dot < 0) current.length else dot) > 16 || (dot >= 0 && current.length - dot - 1 > 2)) return
        if (!current.endsWith(".")) MoneyValues.parse(current, true)
        value = current
        replace = false
    }

    fun backspace() {
        if (replace) {
            if (operator.isNotEmpty()) {
                operator = ""
                left = null
                replace = false
                return
            }
            replace = false
        }
        if (value.isNotEmpty()) value = value.substring(0, value.length - 1)
        if (value == "-") value = ""
    }

    fun operation(next: String) {
        require(next == "+" || next == "−" || next == "×" || next == "÷") { "无效运算符" }
        if (operator.isNotEmpty() && !replace) finish()
        left = MoneyValues.parse(display(), true)
        operator = next
        replace = true
    }

    fun finish(): BigDecimal {
        if (operator.isEmpty()) return MoneyValues.parse(display(), true)
        if (replace) throw IllegalArgumentException("请先输入第二个金额")
        val right = MoneyValues.parse(display(), true)
        val currentLeft = left!!
        val result: BigDecimal = when (operator) {
            "+" -> currentLeft.add(right)
            "−" -> currentLeft.subtract(right)
            "×" -> currentLeft.multiply(right).setScale(2, RoundingMode.HALF_UP)
            else -> {
                if (right.signum() == 0) throw IllegalArgumentException("除数不能为零")
                currentLeft.divide(right, 2, RoundingMode.HALF_UP)
            }
        }
        MoneyValues.parse(result.toPlainString(), true)
        value = result.stripTrailingZeros().toPlainString()
        operator = ""
        left = null
        replace = true
        return result
    }
}
