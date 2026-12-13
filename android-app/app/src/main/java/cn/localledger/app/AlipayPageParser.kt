package cn.localledger.app

import java.math.BigDecimal
import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Collections
import java.util.regex.Pattern
import kotlin.math.max

/** Parses structured payment details from text exposed by Alipay's accessibility nodes. */
object AlipayPageParser {
    private const val NUMBER = "(?:[0-9]{1,3}(?:,[0-9]{3}){1,3}|[0-9]{1,12})(?:\\.[0-9]{1,2})?"
    private val AMOUNT = Pattern.compile("^([+-])?\\s*(?:[¥]|人民币)?\\s*($NUMBER)\\s*(?:元)?$")
    @JvmField
    val DATE: Pattern = Pattern.compile("^([0-9]{4})[-/年]([0-9]{1,2})[-/月]([0-9]{1,2})(?:日)?[ T]+([0-9]{1,2}):([0-9]{2})(?::([0-9]{2}))?$")
    @JvmField
    val ORDER: Pattern = Pattern.compile("^[A-Za-z0-9_-]{10,64}$")
    private val NON_PAYMENT_CONTEXT = Pattern.compile(
        "订单金额|商品金额|商品总价|应付金额|总金额|原价|小计|合计|立减|优惠|满减|红包|卡券|代金券|折扣|抵扣|减免|补贴|返现|积分|省钱|省了|少付|已减"
    )
    private val RED_PACKET_TRANSACTION = Pattern.compile(
        "微信红包|支付宝红包|QQ红包|普通红包|拼手气红包|专属红包|口令红包|拜年红包|的红包$"
    )
    private val PAYMENT_LABEL = Pattern.compile("实付|实际支付|实际付款|实收|付款金额|支付金额|收款金额|到账金额|退款金额")
    private val HEADER_IGNORE = Pattern.compile(
        "^(?:支付时间|付款时间|收款时间|到账时间|退款时间|交易时间|创建时间|转账时间|下单时间|付款方式|支付方式|退款方式|交易状态|订单状态|退款状态|当前状态|账单分类|账单管理|商品说明|订单金额|支出|收入|人民币|微信支付|微信转账)$"
    )
    private val DETAILS = setOf("账单详情", "交易详情", "订单详情", "退款详情", "转账详情")
    private val COMPLETED = setOf(
        "交易成功", "支付成功", "付款成功", "已支付", "交易完成", "已完成", "收款成功", "到账成功", "转账成功", "退款成功"
    )
    private val INCOMPLETE = Pattern.compile(
        "待支付|待付款|支付中|支付失败|付款失败|交易关闭|交易取消|已取消|已全额退款|退款中|还款失败|输入密码|确认付款"
    )

    class Result(
        @JvmField val amount: String,
        @JvmField val direction: String,
        @JvmField val status: String,
        @JvmField val merchant: String,
        @JvmField val paymentMethod: String,
        @JvmField val orderNumber: String,
        @JvmField val transactionTime: Long
    )

    @JvmStatic
    fun values(lines: List<String>, label: String): List<String> {
        val result = ArrayList<String>()
        for (i in lines.indices) {
            val line = lines[i]
            if (line == label || line == "$label:") {
                if (i + 1 < lines.size) result.add(lines[i + 1])
            } else if (line.startsWith("$label:") || line.startsWith("$label ")) {
                result.add(line.substring(label.length + 1).trim())
            } else if ((label == "支出" || label == "收入") && line.startsWith(label)) {
                result.add(line.substring(label.length).trim())
            }
        }
        return result
    }

    @JvmStatic
    fun first(lines: List<String>, vararg labels: String): String {
        for (label in labels) {
            for (value in values(lines, label)) {
                if (value.isNotEmpty()) return value
            }
        }
        return ""
    }

    @JvmStatic
    fun transactionTime(lines: List<String>, vararg labels: String): Long {
        for (label in labels) {
            var time = 0L
            for (value in values(lines, label)) {
                val m = DATE.matcher(value)
                if (!m.matches()) continue
                try {
                    val parsed = LocalDateTime.of(
                        m.group(1)!!.toInt(),
                        m.group(2)!!.toInt(),
                        m.group(3)!!.toInt(),
                        m.group(4)!!.toInt(),
                        m.group(5)!!.toInt(),
                        if (m.group(6) == null) 0 else m.group(6)!!.toInt()
                    ).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    if (parsed <= 0 || (time != 0L && time != parsed)) return -1
                    time = parsed
                } catch (_: DateTimeException) {
                    return -1
                }
            }
            if (time != 0L) return time
        }
        return 0
    }

    @JvmStatic
    fun normalizeLines(text: String): List<String> {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .replace('−', '-')
            .replace("\u200b", "")
        val lines = ArrayList<String>()
        for (line in normalized.split(Regex("[\\r\\n]+"))) {
            val value = line.trim()
            if (value.isNotEmpty() && (lines.isEmpty() || value != lines[lines.size - 1])) {
                lines.add(value)
            }
        }
        return lines
    }

    private fun matchesNonPaymentContext(text: String): Boolean {
        if (!NON_PAYMENT_CONTEXT.matcher(text).find() || PAYMENT_LABEL.matcher(text).find()) {
            return false
        }
        return !RED_PACKET_TRANSACTION.matcher(text).find()
    }

    @JvmStatic
    fun isNonPaymentContext(lines: List<String>, index: Int): Boolean {
        if (index < 0 || index >= lines.size) return false
        val current = lines[index]
        if (matchesNonPaymentContext(current)) return true
        var prevIdx = index - 1
        while (prevIdx > 0 && (lines[prevIdx].matches(Regex("[+¥￥\\s-]+")) || lines[prevIdx] == "人民币")) {
            prevIdx--
        }
        if (prevIdx < 0) return false
        val prev = lines[prevIdx]
        if (matchesNonPaymentContext(prev)) return true
        if (prevIdx > 0 && !prev.matches(Regex(".*[0-9].*"))) {
            val merged = lines[prevIdx - 1] + prev
            return matchesNonPaymentContext(merged)
        }
        return false
    }

    @JvmStatic
    fun isDiscountLine(line: String): Boolean {
        return matchesNonPaymentContext(line)
    }

    @JvmStatic
    fun stripTrailingArrow(value: String?): String {
        return value?.replaceFirst(Regex("\\s*[>›]+$"), "")?.trim() ?: ""
    }

    @JvmStatic
    fun headerMerchant(lines: List<String>, amountIndex: Int): String {
        for (i in amountIndex - 1 downTo max(0, amountIndex - 4)) {
            val candidate = stripTrailingArrow(lines[i])
            if (candidate.isEmpty() || candidate.length > 60) continue
            if (candidate.matches(Regex("[+¥￥\\s-]+")) || candidate == "人民币") continue
            if (DETAILS.contains(candidate) || COMPLETED.contains(candidate)) continue
            if (INCOMPLETE.matcher(candidate).find() || HEADER_IGNORE.matcher(candidate).matches()) continue
            if (AMOUNT.matcher(candidate).matches() || DATE.matcher(candidate).matches() || ORDER.matcher(candidate).matches()) continue
            if (isDiscountLine(candidate)) continue
            return candidate
        }
        return ""
    }

    private fun addAmount(amounts: MutableSet<String>, value: String, expectedSign: String?): Boolean {
        val m = AMOUNT.matcher(stripTrailingArrow(value))
        if (!m.matches()) return false
        val sign = m.group(1) ?: expectedSign ?: return false
        val amount = BigDecimal(m.group(2)!!.replace(",", ""))
        if (amount.signum() > 0) {
            amounts.add(sign + amount.stripTrailingZeros().toPlainString())
            return true
        }
        return false
    }

    @JvmStatic
    fun parse(text: String?): Result? {
        if (text == null || text.length > 12000) return null
        val lines = normalizeLines(text)

        if (Collections.disjoint(lines, DETAILS)) return null
        val statuses = LinkedHashSet<String>(lines)
        statuses.addAll(values(lines, "交易状态"))
        statuses.addAll(values(lines, "订单状态"))
        statuses.addAll(values(lines, "退款状态"))
        for (line in statuses) {
            if (INCOMPLETE.matcher(line).find()) return null
        }
        val refund = statuses.contains("退款成功")
        val completed = !Collections.disjoint(statuses, COMPLETED)
        val amounts = LinkedHashSet<String>()
        var mainAmountIndex = -1
        for (value in values(lines, "支出")) addAmount(amounts, value, "-")
        for (value in values(lines, "收入")) addAmount(amounts, value, "+")
        val labeledDirection = amounts.isNotEmpty()
        for (i in lines.indices) {
            val line = lines[i]
            if (isNonPaymentContext(lines, i)) continue
            if (addAmount(amounts, line, null) && mainAmountIndex < 0) mainAmountIndex = i
            if (line.matches(Regex("[+-]\\s*¥?")) && i + 1 < lines.size) {
                var next = lines[i + 1]
                if (next == "¥" && i + 2 < lines.size) next += lines[i + 2]
                if (addAmount(amounts, line + next, null) && mainAmountIndex < 0) mainAmountIndex = i
            }
        }

        if (amounts.isEmpty() && completed) {
            val labels = if (refund) {
                arrayOf("退款金额", "到账金额")
            } else {
                arrayOf("实付金额", "实付款", "实付", "支付金额", "付款金额", "收款金额", "到账金额")
            }
            for (label in labels) {
                val sign = if (refund || label == "收款金额" || label == "到账金额") "+" else "-"
                for (value in values(lines, label)) addAmount(amounts, value, sign)
                if (amounts.isNotEmpty()) break
            }
        }
        if (amounts.size != 1 || (!completed && !labeledDirection)) return null
        val value = amounts.iterator().next()
        val income = value.startsWith("+")
        if ((refund || statuses.contains("收款成功") || statuses.contains("到账成功")) && !income) return null
        var time = if (refund) {
            transactionTime(lines, "退款时间", "到账时间", "交易时间")
        } else {
            transactionTime(lines, "支付时间", "付款时间", "收款时间", "到账时间", "交易时间")
        }
        if (time == 0L && completed && !refund) time = transactionTime(lines, "创建时间")
        if (time <= 0) return null

        var order = first(lines, "交易单号", "支付宝交易号", "支付宝订单号", "订单号", "商户订单号")
        if (!ORDER.matcher(order).matches()) order = ""
        var merchant = stripTrailingArrow(first(lines, "交易对方", "商户名称", "商户全称", "收款商户", if (income) "付款方" else "收款方"))
        if (merchant.isEmpty() && mainAmountIndex > 0) merchant = headerMerchant(lines, mainAmountIndex)
        if (merchant.isEmpty()) merchant = stripTrailingArrow(first(lines, if (income) "付款方全称" else "收款方全称"))
        if (merchant.length > 80 || merchant.contains("¥")) merchant = ""
        var method = stripTrailingArrow(first(lines, "付款方式", "支付方式", "退款方式"))
        if (method.length > 80) method = ""
        val status = if (refund) "退款成功" else if (completed) "交易成功" else "账单详情（待核对）"
        return Result(value.substring(1), if (income) "income" else "expenses", status, merchant, method, order, time)
    }
}
