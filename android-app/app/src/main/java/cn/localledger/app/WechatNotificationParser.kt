package cn.localledger.app

import java.math.BigDecimal
import java.util.regex.Pattern

/** Conservative WeChat Pay / collection notification parser that ignores ordinary chat messages. */
object WechatNotificationParser {
    private const val AMOUNT =
        "((?:\\d{1,3}(?:,\\d{3})+|\\d{1,12})(?:\\.\\d{1,2})?)(?![\\d]|,\\d|\\.\\d)"
    private val TRUSTED_TITLE = Pattern.compile(
        "^(?:微信支付|微信收款|微信收款助手|微信收款商业版|服务通知)(?:\\s*[(\\[（【][0-9]+条[^)\\]）】]*[)\\]）】])?$"
    )
    private val NEGATIVE_STATUS = Pattern.compile(
        "待支付|待付款|支付中|支付失败|付款失败|扣款失败|交易失败|已取消|交易关闭|已关闭|未支付|退款失败|待收款|待确认"
    )
    private val INCOME_COLLECTION = Pattern.compile(
        "(?:微信支付收款|个人收款码到账|收款到账|成功收款|收到一笔)\\s*[¥￥]?\\s*${AMOUNT}元?"
    )
    private val INCOME_REFUND = Pattern.compile(
        "(?:已收到退款|微信支付退款|收到一笔退款|退款到账)\\s*[¥￥]?\\s*${AMOUNT}元?"
    )
    private val EXPENSE = Pattern.compile(
        "(?:已支付|付款成功|支付成功|扣款成功|微信支付扣款|消费支出)[：:，,\\s]*[¥￥]?\\s*${AMOUNT}元?"
    )
    private val TRUSTED_MONEY = Pattern.compile("[¥￥]\\s*$AMOUNT|$AMOUNT\\s*元")

    class Result internal constructor(
        @JvmField val amount: String,
        @JvmField val direction: String,
        @JvmField val status: String
    )

    private fun isTrustedTitle(title: String): Boolean =
        title.isNotEmpty() && TRUSTED_TITLE.matcher(title).matches()

    private fun normalizeAmount(raw: String?): String? {
        if (raw == null) return null
        val cleaned = raw.replace(",", "").trim()
        if (cleaned.isEmpty()) return null
        return try {
            if (BigDecimal(cleaned).signum() > 0) cleaned else null
        } catch (_: NumberFormatException) {
            null
        }
    }

    @JvmStatic
    fun parse(title: String?, body: String?): Result? {
        val t = title?.trim() ?: ""
        val b = body?.trim() ?: ""
        if (t.isEmpty() && b.isEmpty()) return null
        if (!isTrustedTitle(t)) return null

        val combined = "$t\n$b"
        if (NEGATIVE_STATUS.matcher(combined).find()) return null

        var m = INCOME_COLLECTION.matcher(combined)
        if (m.find()) {
            val amount = normalizeAmount(m.group(1))
            return if (amount != null) Result(amount, "income", "收款") else null
        }
        m = INCOME_REFUND.matcher(combined)
        if (m.find()) {
            val amount = normalizeAmount(m.group(1))
            return if (amount != null) Result(amount, "income", "退款") else null
        }
        m = EXPENSE.matcher(combined)
        if (m.find()) {
            val amount = normalizeAmount(m.group(1))
            return if (amount != null) Result(amount, "expenses", "支付") else null
        }

        if (b.contains("退款")) {
            m = TRUSTED_MONEY.matcher(b)
            if (m.find()) {
                val amount = normalizeAmount(m.group(1) ?: m.group(2))
                return if (amount != null) Result(amount, "income", "退款") else null
            }
        }
        if (b.contains("收款") || b.contains("到账") || b.contains("收钱")) {
            m = TRUSTED_MONEY.matcher(b)
            if (m.find()) {
                val amount = normalizeAmount(m.group(1) ?: m.group(2))
                return if (amount != null) Result(amount, "income", "收款") else null
            }
        }
        if (b.contains("付款") || b.contains("支付") || b.contains("消费") || b.contains("扣款")) {
            m = TRUSTED_MONEY.matcher(b)
            if (m.find()) {
                val amount = normalizeAmount(m.group(1) ?: m.group(2))
                return if (amount != null) Result(amount, "expenses", "支付") else null
            }
        }
        return null
    }
}
