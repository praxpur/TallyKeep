package cn.localledger.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conservative Alipay notification parser based on the observed payment notification format. */
public final class AlipayNotificationParser {
    private static final String AMOUNT = "(\\d+(?:\\.\\d{1,2})?)";
    private static final Pattern EXPENSE = Pattern.compile("你有一笔" + AMOUNT + "元的支出");
    private static final Pattern REFUND = Pattern.compile("你收到一笔" + AMOUNT + "元退款");
    private static final Pattern INCOME = Pattern.compile("你已成功收款" + AMOUNT + "元");
    public static final class Result {
        public final String amount, direction, status;
        Result(String amount, String direction, String status) { this.amount = amount; this.direction = direction; this.status = status; }
    }
    public static Result parse(String title, String body) {
        if (title == null) title = ""; if (body == null) body = "";
        Matcher m;
        if (title.equals("交易提醒") && (m = EXPENSE.matcher(body)).find()) return new Result(m.group(1), "expenses", "支付");
        if (title.equals("退款提醒") && (m = REFUND.matcher(body)).find()) return new Result(m.group(1), "income", "退款");
        m = INCOME.matcher(title); if (m.find()) return new Result(m.group(1), "income", "收款");
        return null;
    }
}
