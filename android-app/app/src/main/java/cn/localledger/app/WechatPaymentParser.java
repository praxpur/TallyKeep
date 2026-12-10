package cn.localledger.app;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses explicit WeChat payment results and bill/transfer detail screens, ignoring chat messages. */
public final class WechatPaymentParser {
    private static final String NUMBER = "(?:[0-9]{1,3}(?:,[0-9]{3}){1,3}|[0-9]{1,12})(?:\\.[0-9]{1,2})?";
    private static final Pattern MONEY = Pattern.compile(
            "([+-])?\\s*(?:[¥￥]|人民币)\\s*(" + NUMBER + ")|(?<![\\d.])(" + NUMBER + ")\\s*元");
    private static final Pattern SIGNED_DETAIL_MONEY = Pattern.compile("^([+-])\\s*(" + NUMBER + ")$");
    private static final Pattern INCOMPLETE = Pattern.compile(
            "待支付|待付款|支付失败|付款失败|交易关闭|已关闭|已全额退款|待对方收款|待收款|待确认收款|待确认|支付中|确认支付|输入密码|向商家付款|出示付款码|(?<!\\S)(?:付款码|收款码)(?!支付|付款)");
    private static final Pattern EXPENSE_STATUS = Pattern.compile(
            "支付成功|付款成功|交易成功|已支付|已付款|扣款成功|已扣款|扣款完成|免密支付成功|对方已收钱|对方已收款|对方已领取|朋友已收钱|已被领完|已领完|已转账");
    private static final Pattern INCOME_STATUS = Pattern.compile(
            "收款成功|(?<!对方)已收款|(?<!对方)已收钱|退款成功|已存入零钱|已转入零钱|已退回零钱|已到账");
    private static final Pattern RESULT_EXPENSE_STATUS = Pattern.compile(
            "^(?:微信)?(?:支付成功|付款成功|免密支付成功|扣款成功|交易成功|转账成功)$");
    private static final Pattern RESULT_INCOME_STATUS = Pattern.compile(
            "^(?:微信)?(?:收款成功|退款成功)$");
    private static final Pattern RESULT_ACTION_LINE = Pattern.compile(
            "^(?:完成|返回商家|返回商户|查看账单|查看零钱|查看订单|知道了|确定|关闭)$");
    private static final Pattern RED_PACKET_OWNER = Pattern.compile("^(.{1,40})的红包$");

    public static final class Result {
        public final String amount, direction, status, merchant, paymentMethod, orderNumber;
        public final long transactionTime;
        public final boolean explicitTime;

        Result(String amount, String direction, String status) {
            this(amount, direction, status, "", "", "", 0L, false);
        }

        Result(String amount, String direction, String status, String merchant,
               String paymentMethod, String orderNumber, long transactionTime, boolean explicitTime) {
            this.amount = amount;
            this.direction = direction;
            this.status = status;
            this.merchant = merchant == null ? "" : merchant;
            this.paymentMethod = paymentMethod == null ? "" : paymentMethod;
            this.orderNumber = orderNumber == null ? "" : orderNumber;
            this.transactionTime = transactionTime;
            this.explicitTime = explicitTime;
        }
    }

    private static boolean hasDetailAnchor(List<String> lines) {
        for (String line : lines) {
            if (line.equals("账单服务") || line.contains("本服务由财付通提供")
                    || line.startsWith("当前状态") || line.startsWith("转账单号")
                    || line.startsWith("交易单号") || line.startsWith("商户单号")
                    || line.startsWith("支付时间") || line.startsWith("转账时间")
                    || line.startsWith("收款时间") || line.startsWith("收钱时间")
                    || line.startsWith("到账时间") || line.startsWith("商家小程序")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWechatNonPaymentScreen(List<String> lines, boolean detailPage) {
        boolean hasWechatTab = false;
        boolean hasContactsTab = false;
        boolean hasDiscoverTab = false;
        boolean hasMeTab = false;
        boolean hasPayVoucher = false;
        boolean hasServiceNotice = false;
        boolean hasMyBillMenu = false;
        boolean hasPayServiceMenu = false;
        boolean hasWechatPayTitle = false;

        for (String raw : lines) {
            String line = AlipayPageParser.stripTrailingArrow(raw);
            if (line.equals("微信")) hasWechatTab = true;
            else if (line.equals("通讯录")) hasContactsTab = true;
            else if (line.equals("发现")) hasDiscoverTab = true;
            else if (line.equals("我")) hasMeTab = true;
            else if (line.equals("微信支付凭证")) hasPayVoucher = true;
            else if (line.equals("服务通知")) hasServiceNotice = true;
            else if (line.equals("我的账单")) hasMyBillMenu = true;
            else if (line.equals("支付服务")) hasPayServiceMenu = true;
            else if (line.equals("微信支付")) hasWechatPayTitle = true;

            if (line.equals("按住 说话") || line.equals("按住说话")
                    || line.contains("切换到按住说话") || line.contains("切换到键盘")
                    || line.contains("更多功能按钮") || line.equals("聊天信息")
                    || line.equals("聊天详情")) {
                return true;
            }
            if (line.contains("[微信转账]") || line.contains("[微信红包]")
                    || line.contains("[转账]") || line.contains("[红包]")
                    || line.contains("[动画表情]") || line.contains("[聊天记录]")
                    || line.contains("[语音]") || line.contains("[视频通话]")
                    || line.contains("[语音通话]")) {
                return true;
            }
        }

        if ((hasContactsTab && hasDiscoverTab && hasMeTab)
                || (hasWechatTab && hasContactsTab && (hasDiscoverTab || hasMeTab))) {
            return true;
        }
        if (hasPayVoucher && (!detailPage || hasMyBillMenu || hasPayServiceMenu)) {
            return true;
        }
        return !detailPage && (hasServiceNotice || (hasMyBillMenu && (hasPayServiceMenu || hasWechatPayTitle)));
    }

    private static Result parseRedPacketDetail(List<String> lines) {
        String sender = "";
        int depositIdx = -1;
        for (int i = 0; i < lines.size(); i++) {
            String line = AlipayPageParser.stripTrailingArrow(lines.get(i));
            if (sender.isEmpty()) {
                Matcher om = RED_PACKET_OWNER.matcher(line);
                if (om.matches()) {
                    sender = om.group(1).trim();
                }
            }
            if (depositIdx < 0 && (line.contains("已存入零钱") || line.contains("已转入零钱"))) {
                depositIdx = i;
            }
        }
        if (sender.isEmpty() || depositIdx <= 0) return null;

        Set<String> values = new LinkedHashSet<>();
        for (int i = depositIdx - 1; i >= Math.max(0, depositIdx - 4); i--) {
            String line = AlipayPageParser.stripTrailingArrow(lines.get(i));
            Matcher m = MONEY.matcher(line);
            if (m.find()) {
                String num = m.group(2) != null ? m.group(2) : m.group(3);
                collectAmount(values, null, new LinkedHashSet<>(), null, num);
                break;
            }
            if (line.matches(NUMBER)) {
                collectAmount(values, null, new LinkedHashSet<>(), null, line);
                break;
            }
        }
        if (values.size() != 1) return null;
        return new Result(values.iterator().next(), "income", "已存入零钱",
                "微信红包-来自" + sender, "零钱", "", 0L, false);
    }

    private static void collectAmount(Set<String> values, Set<String> signedValues, Set<String> signs, String rawSign, String rawNum) {
        try {
            BigDecimal bd = new BigDecimal(rawNum.replace(",", ""));
            if (bd.signum() <= 0) return;
            String normalized = bd.stripTrailingZeros().toPlainString();
            values.add(normalized);
            if (rawSign != null && !rawSign.isEmpty()) {
                signs.add(rawSign);
                if (signedValues != null) signedValues.add(normalized);
            }
        } catch (NumberFormatException ignored) {
        }
    }

    public static Result parse(String text) {
        if (text == null || text.length() > 12000) return null;
        List<String> lines = AlipayPageParser.normalizeLines(text);
        if (lines.isEmpty()) return null;

        String joined = String.join("\n", lines);
        if (INCOMPLETE.matcher(joined).find()) return null;

        boolean detailPage = hasDetailAnchor(lines);
        if (isWechatNonPaymentScreen(lines, detailPage)) return null;
        if (!detailPage) {
            Result redPacket = parseRedPacketDetail(lines);
            if (redPacket != null) return redPacket;
        }
        String stateValue = AlipayPageParser.first(lines, "当前状态", "交易状态");
        boolean expense = false;
        boolean income = false;
        if (detailPage) {
            String statusText = stateValue.isEmpty() ? joined : stateValue;
            expense = EXPENSE_STATUS.matcher(statusText).find();
            income = INCOME_STATUS.matcher(statusText).find();
            if (!expense && !income && !stateValue.isEmpty()) {
                expense = EXPENSE_STATUS.matcher(joined).find();
                income = INCOME_STATUS.matcher(joined).find();
            }
            if (!expense && !income && "已完成".equals(stateValue)) {
                expense = true;
            }
        } else {
            boolean hasAction = false;
            for (String raw : lines) {
                String line = AlipayPageParser.stripTrailingArrow(raw);
                if (RESULT_EXPENSE_STATUS.matcher(line).matches()) expense = true;
                if (RESULT_INCOME_STATUS.matcher(line).matches()) income = true;
                if (RESULT_ACTION_LINE.matcher(line).matches()) hasAction = true;
            }
            if (!hasAction || expense == income) return null;
        }

        Set<String> values = new LinkedHashSet<>();
        Set<String> signedValues = new LinkedHashSet<>();
        Set<String> signs = new LinkedHashSet<>();
        int mainAmountIndex = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (AlipayPageParser.isNonPaymentContext(lines, i)) continue;
            String line = AlipayPageParser.stripTrailingArrow(lines.get(i));
            boolean foundOnLine = false;
            Matcher m = MONEY.matcher(line);
            while (m.find()) {
                String num = m.group(2) != null ? m.group(2) : m.group(3);
                collectAmount(values, signedValues, signs, m.group(1), num);
                foundOnLine = true;
            }
            if (!foundOnLine && detailPage) {
                Matcher sm = SIGNED_DETAIL_MONEY.matcher(line);
                if (sm.matches()) {
                    collectAmount(values, signedValues, signs, sm.group(1), sm.group(2));
                    foundOnLine = true;
                }
            }
            if (!foundOnLine && (line.matches("[+-]?\\s*[¥￥]") || line.matches("[+-]")) && i + 1 < lines.size()) {
                String next = lines.get(i + 1);
                if ((next.equals("¥") || next.equals("￥")) && i + 2 < lines.size()) {
                    next += lines.get(i + 2);
                }
                String combined = AlipayPageParser.stripTrailingArrow(line + next);
                Matcher cm = MONEY.matcher(combined);
                if (cm.matches()) {
                    collectAmount(values, signedValues, signs, cm.group(1), cm.group(2) != null ? cm.group(2) : cm.group(3));
                    foundOnLine = true;
                } else if (detailPage) {
                    Matcher sm = SIGNED_DETAIL_MONEY.matcher(combined);
                    if (sm.matches()) {
                        collectAmount(values, signedValues, signs, sm.group(1), sm.group(2));
                        foundOnLine = true;
                    }
                }
            }
            if (!foundOnLine && line.matches(NUMBER) && i + 1 < lines.size()
                    && "元".equals(AlipayPageParser.stripTrailingArrow(lines.get(i + 1)))) {
                collectAmount(values, signedValues, signs, null, line);
                foundOnLine = true;
            }
            if (foundOnLine && mainAmountIndex < 0) mainAmountIndex = i;
        }

        if (values.size() > 1 && detailPage && signedValues.size() == 1 && signs.size() == 1) {
            values.clear();
            values.addAll(signedValues);
        }
        if ((values.isEmpty() || values.size() > 1) && (expense ^ income)) {
            String[] labels = income ? new String[]{"收款金额", "到账金额", "退款金额"}
                    : new String[]{"实付金额", "实付款", "实付", "支付金额", "付款金额", "转账金额"};
            Set<String> labeledValues = new LinkedHashSet<>();
            Set<String> labeledSigns = new LinkedHashSet<>();
            for (String label : labels) {
                for (String value : AlipayPageParser.values(lines, label)) {
                    String cleaned = AlipayPageParser.stripTrailingArrow(value);
                    Matcher m = MONEY.matcher(cleaned);
                    if (m.find()) {
                        collectAmount(labeledValues, null, labeledSigns, income ? "+" : "-", m.group(2) != null ? m.group(2) : m.group(3));
                    } else if (cleaned.matches(NUMBER)) {
                        collectAmount(labeledValues, null, labeledSigns, income ? "+" : "-", cleaned);
                    }
                }
                if (!labeledValues.isEmpty()) break;
            }
            if (labeledValues.size() == 1) {
                values = labeledValues;
                if (signs.isEmpty()) signs = labeledSigns;
            }
        }
        if (values.size() != 1 || signs.size() > 1) return null;

        String explicitSign = signs.isEmpty() ? "" : signs.iterator().next();
        if (expense == income) {
            if (!detailPage || explicitSign.isEmpty()) return null;
            income = "+".equals(explicitSign);
            expense = !income;
        } else {
            if (income && "-".equals(explicitSign)) return null;
            if (expense && "+".equals(explicitSign)) return null;
        }

        long time = AlipayPageParser.transactionTime(lines,
                "支付时间", "转账时间", "收款时间", "收钱时间", "到账时间", "退款时间", "扣款时间", "交易时间", "下单时间");
        if (time < 0) return null;
        boolean explicitTime = time > 0;

        String order = AlipayPageParser.first(lines, "转账单号", "交易单号", "商户单号", "订单号");
        if (!AlipayPageParser.ORDER.matcher(order).matches()) order = "";
        String method = AlipayPageParser.stripTrailingArrow(
                AlipayPageParser.first(lines, "支付方式", "付款方式", "扣款方式", "退款方式", "入账账户"));
        if (method.length() > 80) method = "";
        String merchant = AlipayPageParser.stripTrailingArrow(
                AlipayPageParser.first(lines, "交易对方", "商户名称", "收款商户", income ? "付款方" : "收款方"));
        if (merchant.isEmpty() && mainAmountIndex > 0) {
            merchant = AlipayPageParser.headerMerchant(lines, mainAmountIndex);
        }
        if (merchant.isEmpty()) {
            merchant = AlipayPageParser.stripTrailingArrow(AlipayPageParser.first(lines, "商家小程序", "商户全称", "收款方备注", "商品"));
        }
        if (merchant.length() > 80 || merchant.contains("¥") || merchant.contains("￥")) merchant = "";

        String status = !stateValue.isEmpty() ? stateValue
                : (income ? (joined.contains("退款") ? "退款成功" : "收款成功") : "支付成功");
        return new Result(values.iterator().next(), income ? "income" : "expenses", status,
                merchant, method, order, time, explicitTime);
    }
}
