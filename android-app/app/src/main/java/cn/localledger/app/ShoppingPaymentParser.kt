package cn.localledger.app

import java.math.BigDecimal
import java.text.Normalizer
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Collections
import java.util.regex.Pattern

/** Conservative text rules: an order total alone never proves a completed payment. */
object ShoppingPaymentParser {
    @JvmField
    val APPS: Map<String, String> = Collections.unmodifiableMap(linkedMapOf(
        "com.taobao.taobao" to "淘宝",
        "com.sankuai.meituan" to "美团",
        "com.sankuai.meituan.takeoutnew" to "美团外卖",
        "com.jingdong.app.mall" to "京东",
        "com.xunmeng.pinduoduo" to "拼多多",
        "cn.qimate.bike" to "7MA出行"
    ))

    private const val NUM = "(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,9})(?:\\.[0-9]{1,2})?"
    private val INLINE_PAID = Pattern.compile("(?:已支付|已付款|支付成功|付款成功|扣款成功|扣款|实付)\\s*[¥￥]?\\s*($NUM)\\s*元?")
    private val CURRENCY_LINE = Pattern.compile("(?:[¥￥]\\s*($NUM)|(?<![\\d.])($NUM)\\s*元)")
    private val NON_AMOUNT_CONTEXT = Pattern.compile("骑行卡|月卡|次卡|余额|押金|公里|km|kcal|分钟|秒")

    class Result(
        @JvmField val amount: String,
        @JvmField val source: String,
        @JvmField val merchant: String,
        @JvmField val order: String,
        @JvmField val paymentMethod: String,
        @JvmField val time: Long,
        @JvmField val explicitTime: Boolean
    )

    @JvmStatic
    fun lines(text: String?): List<String> {
        val out = ArrayList<String>()
        if (text == null || text.length > 12000) return out
        for (line in Normalizer.normalize(text, Normalizer.Form.NFKC).split(Regex("[\\r\\n]+"))) {
            val value = line.trim()
            if (value.isNotEmpty() && (out.isEmpty() || out.last() != value)) {
                out.add(value)
            }
        }
        return out
    }

    @JvmStatic
    fun fields(lines: List<String>, vararg labels: String): Set<String> {
        val out = LinkedHashSet<String>()
        for (label in labels) {
            for (i in lines.indices) {
                val line = lines[i]
                when {
                    line == label || line == "$label:" -> if (i + 1 < lines.size) out.add(lines[i + 1])
                    line.startsWith("$label:") -> out.add(line.substring(label.length + 1).trim())
                    line.startsWith("$label ") -> out.add(line.substring(label.length + 1).trim())
                    line.startsWith("${label}¥") -> out.add(line.substring(label.length).trim())
                }
            }
        }
        return out
    }

    @JvmStatic
    fun single(values: Set<String>): String = if (values.size == 1) values.iterator().next() else ""

    @JvmStatic
    fun order(lines: List<String>): String {
        val value = single(fields(lines, "订单编号", "订单号", "订单号码"))
        return if (value.matches(Regex("[A-Za-z0-9_-]{8,64}"))) value else ""
    }

    @JvmStatic
    fun merchant(lines: List<String>): String {
        val value = single(fields(lines, "商家名称", "商户名称", "店铺名称", "收款方"))
        return if (value.length <= 100) value else ""
    }

    @JvmStatic
    fun parse(pkg: String?, text: String?, observedAt: Long): Result? =
        parseWithSource(APPS[pkg], text, observedAt)

    @JvmStatic
    fun parseWithSource(source: String?, text: String?, observedAt: Long): Result? {
        if (source.isNullOrEmpty()) return null
        val lines = lines(text)
        if (lines.isEmpty()) return null
        var success = false
        for (line in lines) {
            if (line.matches(Regex(".*(?:待支付|待付款|支付中|支付失败|付款失败|交易关闭|交易取消|已取消|退款中|退款成功|已退款|已全额退款|退款完成|待退款|输入密码|确认付款|确认支付|立即支付).*$"))) {
                return null
            }
            if (line.matches(Regex("(?:支付成功|付款成功|交易成功|已支付|已付款|扣款成功|自动扣款成功|免密支付成功|支付完成|付款完成|订单已完成|订单状态[: ]*(?:支付成功|付款成功|已支付|已付款|交易成功))")) ||
                INLINE_PAID.matcher(line).matches()
            ) {
                success = true
            }
        }
        if (!success) return null

        val amounts = LinkedHashSet<String>()
        for (raw in fields(lines, "实付金额", "实付款", "实付", "实际支付", "支付金额", "付款金额", "扣款金额", "本次消费", "消费金额")) {
            val value = raw.replace(Regex("^(?:人民币|CNY)\\s*"), "")
                .replace(Regex("^[¥￥]\\s*"), "")
                .replace(Regex("\\s*元$"), "")
                .trim()
            if (!value.matches(Regex(NUM))) return null
            val amount = BigDecimal(value.replace(",", ""))
            if (amount.signum() <= 0) return null
            amounts.add(amount.setScale(2).toPlainString())
        }
        if (amounts.isEmpty()) {
            for (line in lines) {
                val m = INLINE_PAID.matcher(line)
                if (m.matches()) {
                    val amount = BigDecimal(m.group(1)!!.replace(",", ""))
                    if (amount.signum() > 0) amounts.add(amount.setScale(2).toPlainString())
                }
            }
        }
        if (amounts.isEmpty()) {
            for (i in lines.indices) {
                val line = lines[i]
                if (AlipayPageParser.isNonPaymentContext(lines, i) || NON_AMOUNT_CONTEXT.matcher(line).find()) continue
                val m = CURRENCY_LINE.matcher(line)
                while (m.find()) {
                    val num = m.group(1) ?: m.group(2)!!
                    val amount = BigDecimal(num.replace(",", ""))
                    if (amount.signum() > 0) amounts.add(amount.setScale(2).toPlainString())
                }
                if (i + 1 < lines.size) {
                    val next = lines[i + 1]
                    if ((line == "¥" || line == "￥") && next.matches(Regex(NUM))) {
                        val amount = BigDecimal(next.replace(",", ""))
                        if (amount.signum() > 0) amounts.add(amount.setScale(2).toPlainString())
                    } else if (line.matches(Regex(NUM)) && next == "元") {
                        val amount = BigDecimal(line.replace(",", ""))
                        if (amount.signum() > 0) amounts.add(amount.setScale(2).toPlainString())
                    }
                }
            }
        }
        if (amounts.size != 1) return null

        val dates = fields(lines, "支付时间", "付款时间", "扣款时间")
        var time = observedAt
        var explicit = false
        if (dates.isNotEmpty()) {
            if (dates.size != 1) return null
            val value = single(dates).replace('/', '-')
            try {
                val pattern = if (value.length == 19) "uuuu-MM-dd HH:mm:ss" else "uuuu-MM-dd HH:mm"
                time = LocalDateTime.parse(
                    value,
                    DateTimeFormatter.ofPattern(pattern).withResolverStyle(ResolverStyle.STRICT)
                ).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                if (time <= 0 || time > observedAt + 60_000L) return null
                explicit = true
            } catch (_: Exception) {
                return null
            }
        }
        return Result(
            single(amounts),
            source,
            merchant(lines),
            order(lines),
            single(fields(lines, "支付方式", "付款方式")),
            time,
            explicit
        )
    }
}
