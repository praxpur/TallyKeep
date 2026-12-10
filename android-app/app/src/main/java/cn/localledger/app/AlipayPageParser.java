package cn.localledger.app;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.*;

/** Parses structured payment details from text exposed by Alipay's accessibility nodes. */
public final class AlipayPageParser {
    private static final String NUMBER = "(?:[0-9]{1,3}(?:,[0-9]{3}){1,3}|[0-9]{1,12})(?:\\.[0-9]{1,2})?";
    private static final Pattern AMOUNT = Pattern.compile(
            "^([+-])?\\s*(?:[¥]|人民币)?\\s*(" + NUMBER + ")\\s*(?:元)?$");
    static final Pattern DATE = Pattern.compile(
            "^([0-9]{4})[-/年]([0-9]{1,2})[-/月]([0-9]{1,2})(?:日)?[ T]+([0-9]{1,2}):([0-9]{2})(?::([0-9]{2}))?$");
    static final Pattern ORDER = Pattern.compile("^[A-Za-z0-9_-]{10,64}$");
    private static final Pattern NON_PAYMENT_CONTEXT = Pattern.compile(
            "订单金额|商品金额|商品总价|应付金额|总金额|原价|小计|合计|立减|优惠|满减|红包|卡券|代金券|折扣|抵扣|减免|补贴|返现|积分|省钱|省了|少付|已减");
    private static final Pattern RED_PACKET_TRANSACTION = Pattern.compile(
            "微信红包|支付宝红包|QQ红包|普通红包|拼手气红包|专属红包|口令红包|拜年红包|的红包$");
    private static final Pattern PAYMENT_LABEL = Pattern.compile(
            "实付|实际支付|实际付款|实收|付款金额|支付金额|收款金额|到账金额|退款金额");
    private static final Pattern HEADER_IGNORE = Pattern.compile(
            "^(?:支付时间|付款时间|收款时间|到账时间|退款时间|交易时间|创建时间|转账时间|下单时间|付款方式|支付方式|退款方式|交易状态|订单状态|退款状态|当前状态|账单分类|账单管理|商品说明|订单金额|支出|收入|人民币|微信支付|微信转账)$");
    private static final Set<String> DETAILS = new HashSet<>(Arrays.asList(
            "账单详情", "交易详情", "订单详情", "退款详情", "转账详情"));
    private static final Set<String> COMPLETED = new HashSet<>(Arrays.asList(
            "交易成功", "支付成功", "付款成功", "已支付", "交易完成", "已完成", "收款成功", "到账成功", "转账成功", "退款成功"));
    private static final Pattern INCOMPLETE = Pattern.compile(
            "待支付|待付款|支付中|支付失败|付款失败|交易关闭|交易取消|已取消|已全额退款|退款中|还款失败|输入密码|确认付款");

    public static final class Result {
        public final String amount, direction, status, merchant, paymentMethod, orderNumber;
        public final long transactionTime;

        Result(String amount, String direction, String status, String merchant,
               String paymentMethod, String orderNumber, long transactionTime) {
            this.amount = amount;
            this.direction = direction;
            this.status = status;
            this.merchant = merchant;
            this.paymentMethod = paymentMethod;
            this.orderNumber = orderNumber;
            this.transactionTime = transactionTime;
        }
    }

    static List<String> values(List<String> lines, String label) {
        List<String> result = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.equals(label) || line.equals(label + ":")) {
                if (i + 1 < lines.size()) result.add(lines.get(i + 1));
            } else if (line.startsWith(label + ":") || line.startsWith(label + " ")) {
                result.add(line.substring(label.length() + 1).trim());
            } else if ((label.equals("支出") || label.equals("收入")) && line.startsWith(label)) {
                result.add(line.substring(label.length()).trim());
            }
        }
        return result;
    }

    static String first(List<String> lines, String... labels) {
        for (String label : labels) {
            for (String value : values(lines, label)) {
                if (!value.isEmpty()) return value;
            }
        }
        return "";
    }

    static long transactionTime(List<String> lines, String... labels) {
        for (String label : labels) {
            long time = 0;
            for (String value : values(lines, label)) {
                Matcher m = DATE.matcher(value);
                if (!m.matches()) continue;
                try {
                    long parsed = LocalDateTime.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                            Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)),
                            m.group(6) == null ? 0 : Integer.parseInt(m.group(6)))
                            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
                    if (parsed <= 0 || (time != 0 && time != parsed)) return -1;
                    time = parsed;
                } catch (DateTimeException ex) {
                    return -1;
                }
            }
            if (time != 0) return time;
        }
        return 0;
    }

    static List<String> normalizeLines(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
                .replace('−', '-').replace("\u200b", "");
        List<String> lines = new ArrayList<>();
        for (String line : normalized.split("[\\r\\n]+")) {
            String value = line.trim();
            if (!value.isEmpty() && (lines.isEmpty() || !value.equals(lines.get(lines.size() - 1)))) {
                lines.add(value);
            }
        }
        return lines;
    }

    private static boolean matchesNonPaymentContext(String text) {
        if (!NON_PAYMENT_CONTEXT.matcher(text).find() || PAYMENT_LABEL.matcher(text).find()) {
            return false;
        }
        return !RED_PACKET_TRANSACTION.matcher(text).find();
    }

    static boolean isNonPaymentContext(List<String> lines, int index) {
        if (index < 0 || index >= lines.size()) return false;
        String current = lines.get(index);
        if (matchesNonPaymentContext(current)) return true;
        int prevIdx = index - 1;
        while (prevIdx > 0 && (lines.get(prevIdx).matches("[+¥￥\\s-]+") || lines.get(prevIdx).equals("人民币"))) {
            prevIdx--;
        }
        if (prevIdx < 0) return false;
        String prev = lines.get(prevIdx);
        if (matchesNonPaymentContext(prev)) return true;
        if (prevIdx > 0 && !prev.matches(".*[0-9].*")) {
            String merged = lines.get(prevIdx - 1) + prev;
            return matchesNonPaymentContext(merged);
        }
        return false;
    }

    static boolean isDiscountLine(String line) {
        return matchesNonPaymentContext(line);
    }

    static String stripTrailingArrow(String value) {
        return value == null ? "" : value.replaceFirst("\\s*[>›]+$", "").trim();
    }

    static String headerMerchant(List<String> lines, int amountIndex) {
        for (int i = amountIndex - 1; i >= Math.max(0, amountIndex - 4); i--) {
            String candidate = stripTrailingArrow(lines.get(i));
            if (candidate.isEmpty() || candidate.length() > 60) continue;
            if (candidate.matches("[+¥￥\\s-]+") || candidate.equals("人民币")) continue;
            if (DETAILS.contains(candidate) || COMPLETED.contains(candidate)) continue;
            if (INCOMPLETE.matcher(candidate).find() || HEADER_IGNORE.matcher(candidate).matches()) continue;
            if (AMOUNT.matcher(candidate).matches() || DATE.matcher(candidate).matches() || ORDER.matcher(candidate).matches()) continue;
            if (isDiscountLine(candidate)) continue;
            return candidate;
        }
        return "";
    }

    private static boolean addAmount(Set<String> amounts, String value, String expectedSign) {
        Matcher m = AMOUNT.matcher(stripTrailingArrow(value));
        if (!m.matches()) return false;
        String sign = m.group(1);
        if (sign == null) sign = expectedSign;
        if (sign == null) return false;
        BigDecimal amount = new BigDecimal(m.group(2).replace(",", ""));
        if (amount.signum() > 0) {
            amounts.add(sign + amount.stripTrailingZeros().toPlainString());
            return true;
        }
        return false;
    }

    public static Result parse(String text) {
        if (text == null || text.length() > 12000) return null;
        List<String> lines = normalizeLines(text);

        if (Collections.disjoint(lines, DETAILS)) return null;
        Set<String> statuses = new LinkedHashSet<>(lines);
        statuses.addAll(values(lines, "交易状态"));
        statuses.addAll(values(lines, "订单状态"));
        statuses.addAll(values(lines, "退款状态"));
        for (String line : statuses) {
            if (INCOMPLETE.matcher(line).find()) return null;
        }
        boolean refund = statuses.contains("退款成功");
        boolean completed = !Collections.disjoint(statuses, COMPLETED);
        Set<String> amounts = new LinkedHashSet<>();
        int mainAmountIndex = -1;
        for (String value : values(lines, "支出")) addAmount(amounts, value, "-");
        for (String value : values(lines, "收入")) addAmount(amounts, value, "+");
        boolean labeledDirection = !amounts.isEmpty();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (isNonPaymentContext(lines, i)) continue;
            if (addAmount(amounts, line, null) && mainAmountIndex < 0) mainAmountIndex = i;
            if (line.matches("[+-]\\s*¥?") && i + 1 < lines.size()) {
                String next = lines.get(i + 1);
                if (next.equals("¥") && i + 2 < lines.size()) next += lines.get(i + 2);
                if (addAmount(amounts, line + next, null) && mainAmountIndex < 0) mainAmountIndex = i;
            }
        }

        if (amounts.isEmpty() && completed) {
            String[] labels = refund ? new String[]{"退款金额", "到账金额"}
                    : new String[]{"实付金额", "实付款", "实付", "支付金额", "付款金额", "收款金额", "到账金额"};
            for (String label : labels) {
                String sign = refund || label.equals("收款金额") || label.equals("到账金额") ? "+" : "-";
                for (String value : values(lines, label)) addAmount(amounts, value, sign);
                if (!amounts.isEmpty()) break;
            }
        }
        if (amounts.size() != 1 || (!completed && !labeledDirection)) return null;
        String value = amounts.iterator().next();
        boolean income = value.startsWith("+");
        if ((refund || statuses.contains("收款成功") || statuses.contains("到账成功")) && !income) return null;
        long time = refund ? transactionTime(lines, "退款时间", "到账时间", "交易时间")
                : transactionTime(lines, "支付时间", "付款时间", "收款时间", "到账时间", "交易时间");
        if (time == 0 && completed && !refund) time = transactionTime(lines, "创建时间");
        if (time <= 0) return null;

        String order = first(lines, "交易单号", "支付宝交易号", "支付宝订单号", "订单号", "商户订单号");
        if (!ORDER.matcher(order).matches()) order = "";
        String merchant = stripTrailingArrow(first(lines, "交易对方", "商户名称", "商户全称", "收款商户", income ? "付款方" : "收款方"));
        if (merchant.isEmpty() && mainAmountIndex > 0) merchant = headerMerchant(lines, mainAmountIndex);
        if (merchant.isEmpty()) merchant = stripTrailingArrow(first(lines, income ? "付款方全称" : "收款方全称"));
        if (merchant.length() > 80 || merchant.contains("¥")) merchant = "";
        String method = stripTrailingArrow(first(lines, "付款方式", "支付方式", "退款方式"));
        if (method.length() > 80) method = "";
        String status = refund ? "退款成功" : completed ? "交易成功" : "账单详情（待核对）";
        return new Result(value.substring(1), income ? "income" : "expenses", status, merchant, method, order, time);
    }
}
