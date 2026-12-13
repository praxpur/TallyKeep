package cn.localledger.app

import java.math.BigDecimal
import java.util.regex.Pattern
import kotlin.math.max

/** Parses explicit WeChat payment results and bill/transfer detail screens, ignoring chat messages. */
object WechatPaymentParser {
    private const val NUMBER = "(?:[0-9]{1,3}(?:,[0-9]{3}){1,3}|[0-9]{1,12})(?:\\.[0-9]{1,2})?"
    private val MONEY = Pattern.compile("([+-])?\\s*(?:[¥￥]|人民币)\\s*($NUMBER)|(?<![\\d.])($NUMBER)\\s*元")
    private val SIGNED_DETAIL_MONEY = Pattern.compile("^([+-])\\s*($NUMBER)$")
    private val INCOMPLETE = Pattern.compile(
        "待支付|待付款|支付失败|付款失败|交易关闭|已关闭|已全额退款|待对方收款|待收款|待确认收款|待确认|支付中|确认支付|输入密码|向商家付款|出示付款码|(?<!\\S)(?:付款码|收款码)(?!支付|付款)"
    )
    private val EXPENSE_STATUS = Pattern.compile(
        "支付成功|付款成功|交易成功|已支付|已付款|扣款成功|已扣款|扣款完成|免密支付成功|对方已收钱|对方已收款|对方已领取|朋友已收钱|已被领完|已领完|已转账"
    )
    private val INCOME_STATUS = Pattern.compile(
        "收款成功|(?<!对方)已收款|(?<!对方)已收钱|退款成功|已存入零钱|已转入零钱|已退回零钱|已到账"
    )
    private val RESULT_EXPENSE_STATUS = Pattern.compile("^(?:微信)?(?:支付成功|付款成功|免密支付成功|扣款成功|交易成功|转账成功)$")
    private val RESULT_INCOME_STATUS = Pattern.compile("^(?:微信)?(?:收款成功|退款成功)$")
    private val RESULT_ACTION_LINE = Pattern.compile("^(?:完成|返回商家|返回商户|查看账单|查看零钱|查看订单|知道了|确定|关闭)$")
    private val RED_PACKET_OWNER = Pattern.compile("^(.{1,40})的红包$")

    class Result @JvmOverloads constructor(
        @JvmField val amount: String,
        @JvmField val direction: String,
        @JvmField val status: String,
        merchant: String? = "",
        paymentMethod: String? = "",
        orderNumber: String? = "",
        @JvmField val transactionTime: Long = 0L,
        @JvmField val explicitTime: Boolean = false
    ) {
        @JvmField val merchant: String = merchant ?: ""
        @JvmField val paymentMethod: String = paymentMethod ?: ""
        @JvmField val orderNumber: String = orderNumber ?: ""
    }

    private fun hasDetailAnchor(lines: List<String>): Boolean {
        for (line in lines) {
            if (line == "账单服务" || line.contains("本服务由财付通提供") ||
                line.startsWith("当前状态") || line.startsWith("转账单号") ||
                line.startsWith("交易单号") || line.startsWith("商户单号") ||
                line.startsWith("支付时间") || line.startsWith("转账时间") ||
                line.startsWith("收款时间") || line.startsWith("收钱时间") ||
                line.startsWith("到账时间") || line.startsWith("商家小程序")
            ) {
                return true
            }
        }
        return false
    }

    private fun isWechatNonPaymentScreen(lines: List<String>, detailPage: Boolean): Boolean {
        var hasWechatTab = false
        var hasContactsTab = false
        var hasDiscoverTab = false
        var hasMeTab = false
        var hasPayVoucher = false
        var hasServiceNotice = false
        var hasMyBillMenu = false
        var hasPayServiceMenu = false
        var hasWechatPayTitle = false

        for (raw in lines) {
            val line = AlipayPageParser.stripTrailingArrow(raw)
            when (line) {
                "微信" -> hasWechatTab = true
                "通讯录" -> hasContactsTab = true
                "发现" -> hasDiscoverTab = true
                "我" -> hasMeTab = true
                "微信支付凭证" -> hasPayVoucher = true
                "服务通知" -> hasServiceNotice = true
                "我的账单" -> hasMyBillMenu = true
                "支付服务" -> hasPayServiceMenu = true
                "微信支付" -> hasWechatPayTitle = true
            }

            if (line == "按住 说话" || line == "按住说话" ||
                line.contains("切换到按住说话") || line.contains("切换到键盘") ||
                line.contains("更多功能按钮") || line == "聊天信息" ||
                line == "聊天详情"
            ) {
                return true
            }
            if (line.contains("[微信转账]") || line.contains("[微信红包]") ||
                line.contains("[转账]") || line.contains("[红包]") ||
                line.contains("[动画表情]") || line.contains("[聊天记录]") ||
                line.contains("[语音]") || line.contains("[视频通话]") ||
                line.contains("[语音通话]")
            ) {
                return true
            }
        }

        if ((hasContactsTab && hasDiscoverTab && hasMeTab) ||
            (hasWechatTab && hasContactsTab && (hasDiscoverTab || hasMeTab))
        ) {
            return true
        }
        if (hasPayVoucher && (!detailPage || hasMyBillMenu || hasPayServiceMenu)) {
            return true
        }
        return !detailPage && (hasServiceNotice || (hasMyBillMenu && (hasPayServiceMenu || hasWechatPayTitle)))
    }

    private fun parseRedPacketDetail(lines: List<String>): Result? {
        var sender = ""
        var depositIdx = -1
        for (i in lines.indices) {
            val line = AlipayPageParser.stripTrailingArrow(lines[i])
            if (sender.isEmpty()) {
                val om = RED_PACKET_OWNER.matcher(line)
                if (om.matches()) {
                    sender = om.group(1)!!.trim()
                }
            }
            if (depositIdx < 0 && (line.contains("已存入零钱") || line.contains("已转入零钱"))) {
                depositIdx = i
            }
        }
        if (sender.isEmpty() || depositIdx <= 0) return null

        val values = LinkedHashSet<String>()
        for (i in depositIdx - 1 downTo max(0, depositIdx - 4)) {
            val line = AlipayPageParser.stripTrailingArrow(lines[i])
            val m = MONEY.matcher(line)
            if (m.find()) {
                val num = m.group(2) ?: m.group(3)!!
                collectAmount(values, null, LinkedHashSet(), null, num)
                break
            }
            if (line.matches(Regex(NUMBER))) {
                collectAmount(values, null, LinkedHashSet(), null, line)
                break
            }
        }
        if (values.size != 1) return null
        return Result(
            values.iterator().next(), "income", "已存入零钱",
            "微信红包-来自$sender", "零钱", "", 0L, false
        )
    }

    private fun collectAmount(
        values: MutableSet<String>,
        signedValues: MutableSet<String>?,
        signs: MutableSet<String>,
        rawSign: String?,
        rawNum: String
    ) {
        try {
            val bd = BigDecimal(rawNum.replace(",", ""))
            if (bd.signum() <= 0) return
            val normalized = bd.stripTrailingZeros().toPlainString()
            values.add(normalized)
            if (rawSign != null && rawSign.isNotEmpty()) {
                signs.add(rawSign)
                signedValues?.add(normalized)
            }
        } catch (_: NumberFormatException) {
        }
    }

    @JvmStatic
    fun parse(text: String?): Result? {
        if (text == null || text.length > 12000) return null
        val lines = AlipayPageParser.normalizeLines(text)
        if (lines.isEmpty()) return null

        val joined = lines.joinToString("\n")
        if (INCOMPLETE.matcher(joined).find()) return null

        val detailPage = hasDetailAnchor(lines)
        if (isWechatNonPaymentScreen(lines, detailPage)) return null
        if (!detailPage) {
            val redPacket = parseRedPacketDetail(lines)
            if (redPacket != null) return redPacket
        }
        val stateValue = AlipayPageParser.first(lines, "当前状态", "交易状态")
        var expense = false
        var income = false
        if (detailPage) {
            val statusText = if (stateValue.isEmpty()) joined else stateValue
            expense = EXPENSE_STATUS.matcher(statusText).find()
            income = INCOME_STATUS.matcher(statusText).find()
            if (!expense && !income && stateValue.isNotEmpty()) {
                expense = EXPENSE_STATUS.matcher(joined).find()
                income = INCOME_STATUS.matcher(joined).find()
            }
            if (!expense && !income && "已完成" == stateValue) {
                expense = true
            }
        } else {
            var hasAction = false
            for (raw in lines) {
                val line = AlipayPageParser.stripTrailingArrow(raw)
                if (RESULT_EXPENSE_STATUS.matcher(line).matches()) expense = true
                if (RESULT_INCOME_STATUS.matcher(line).matches()) income = true
                if (RESULT_ACTION_LINE.matcher(line).matches()) hasAction = true
            }
            if (!hasAction || expense == income) return null
        }

        var values = LinkedHashSet<String>()
        val signedValues = LinkedHashSet<String>()
        var signs = LinkedHashSet<String>()
        var mainAmountIndex = -1
        for (i in lines.indices) {
            if (AlipayPageParser.isNonPaymentContext(lines, i)) continue
            val line = AlipayPageParser.stripTrailingArrow(lines[i])
            var foundOnLine = false
            val m = MONEY.matcher(line)
            while (m.find()) {
                val num = m.group(2) ?: m.group(3)!!
                collectAmount(values, signedValues, signs, m.group(1), num)
                foundOnLine = true
            }
            if (!foundOnLine && detailPage) {
                val sm = SIGNED_DETAIL_MONEY.matcher(line)
                if (sm.matches()) {
                    collectAmount(values, signedValues, signs, sm.group(1), sm.group(2)!!)
                    foundOnLine = true
                }
            }
            if (!foundOnLine && (line.matches(Regex("[+-]?\\s*[¥￥]")) || line.matches(Regex("[+-]"))) && i + 1 < lines.size) {
                var next = lines[i + 1]
                if ((next == "¥" || next == "￥") && i + 2 < lines.size) {
                    next += lines[i + 2]
                }
                val combined = AlipayPageParser.stripTrailingArrow(line + next)
                val cm = MONEY.matcher(combined)
                if (cm.matches()) {
                    collectAmount(values, signedValues, signs, cm.group(1), cm.group(2) ?: cm.group(3)!!)
                    foundOnLine = true
                } else if (detailPage) {
                    val sm = SIGNED_DETAIL_MONEY.matcher(combined)
                    if (sm.matches()) {
                        collectAmount(values, signedValues, signs, sm.group(1), sm.group(2)!!)
                        foundOnLine = true
                    }
                }
            }
            if (!foundOnLine && line.matches(Regex(NUMBER)) && i + 1 < lines.size &&
                "元" == AlipayPageParser.stripTrailingArrow(lines[i + 1])
            ) {
                collectAmount(values, signedValues, signs, null, line)
                foundOnLine = true
            }
            if (foundOnLine && mainAmountIndex < 0) mainAmountIndex = i
        }

        if (values.size > 1 && detailPage && signedValues.size == 1 && signs.size == 1) {
            values.clear()
            values.addAll(signedValues)
        }
        if ((values.isEmpty() || values.size > 1) && (expense xor income)) {
            val labels = if (income) {
                arrayOf("收款金额", "到账金额", "退款金额")
            } else {
                arrayOf("实付金额", "实付款", "实付", "支付金额", "付款金额", "转账金额")
            }
            val labeledValues = LinkedHashSet<String>()
            val labeledSigns = LinkedHashSet<String>()
            for (label in labels) {
                for (value in AlipayPageParser.values(lines, label)) {
                    val cleaned = AlipayPageParser.stripTrailingArrow(value)
                    val m = MONEY.matcher(cleaned)
                    if (m.find()) {
                        collectAmount(labeledValues, null, labeledSigns, if (income) "+" else "-", m.group(2) ?: m.group(3)!!)
                    } else if (cleaned.matches(Regex(NUMBER))) {
                        collectAmount(labeledValues, null, labeledSigns, if (income) "+" else "-", cleaned)
                    }
                }
                if (labeledValues.isNotEmpty()) break
            }
            if (labeledValues.size == 1) {
                values = labeledValues
                if (signs.isEmpty()) signs = labeledSigns
            }
        }
        if (values.size != 1 || signs.size > 1) return null

        val explicitSign = if (signs.isEmpty()) "" else signs.iterator().next()
        if (expense == income) {
            if (!detailPage || explicitSign.isEmpty()) return null
            income = "+" == explicitSign
        } else {
            if (income && "-" == explicitSign) return null
            if (expense && "+" == explicitSign) return null
        }

        val time = AlipayPageParser.transactionTime(
            lines,
            "支付时间", "转账时间", "收款时间", "收钱时间", "到账时间", "退款时间", "扣款时间", "交易时间", "下单时间"
        )
        if (time < 0) return null
        val explicitTime = time > 0

        var order = AlipayPageParser.first(lines, "转账单号", "交易单号", "商户单号", "订单号")
        if (!AlipayPageParser.ORDER.matcher(order).matches()) order = ""
        var method = AlipayPageParser.stripTrailingArrow(
            AlipayPageParser.first(lines, "支付方式", "付款方式", "扣款方式", "退款方式", "入账账户")
        )
        if (method.length > 80) method = ""
        var merchant = AlipayPageParser.stripTrailingArrow(
            AlipayPageParser.first(lines, "交易对方", "商户名称", "收款商户", if (income) "付款方" else "收款方")
        )
        if (merchant.isEmpty() && mainAmountIndex > 0) {
            merchant = AlipayPageParser.headerMerchant(lines, mainAmountIndex)
        }
        if (merchant.isEmpty()) {
            merchant = AlipayPageParser.stripTrailingArrow(AlipayPageParser.first(lines, "商家小程序", "商户全称", "收款方备注", "商品"))
        }
        if (merchant.length > 80 || merchant.contains("¥") || merchant.contains("￥")) merchant = ""

        val status = if (stateValue.isNotEmpty()) {
            stateValue
        } else if (income) {
            if (joined.contains("退款")) "退款成功" else "收款成功"
        } else {
            "支付成功"
        }
        return Result(
            values.iterator().next(),
            if (income) "income" else "expenses",
            status,
            merchant,
            method,
            order,
            time,
            explicitTime
        )
    }
}
