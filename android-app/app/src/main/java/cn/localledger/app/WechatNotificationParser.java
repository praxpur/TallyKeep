package cn.localledger.app;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conservative WeChat Pay / collection notification parser that ignores ordinary chat messages. */
public final class WechatNotificationParser {
  private static final String AMOUNT =
      "((?:\\d{1,3}(?:,\\d{3})+|\\d{1,12})(?:\\.\\d{1,2})?)(?![\\d]|,\\d|\\.\\d)";
  private static final Pattern TRUSTED_TITLE = Pattern.compile(
      "^(?:微信支付|微信收款|微信收款助手|微信收款商业版|服务通知)(?:\\s*[(\\[（【][0-9]+条[^)\\]）】]*[)\\]）】])?$");
  private static final Pattern NEGATIVE_STATUS = Pattern.compile(
      "待支付|待付款|支付中|支付失败|付款失败|扣款失败|交易失败|已取消|交易关闭|已关闭|未支付|退款失败|待收款|待确认");
  private static final Pattern INCOME_COLLECTION = Pattern.compile(
      "(?:微信支付收款|个人收款码到账|收款到账|成功收款|收到一笔)\\s*[¥￥]?\\s*" + AMOUNT + "元?");
  private static final Pattern INCOME_REFUND = Pattern.compile(
      "(?:已收到退款|微信支付退款|收到一笔退款|退款到账)\\s*[¥￥]?\\s*" + AMOUNT + "元?");
  private static final Pattern EXPENSE = Pattern.compile(
      "(?:已支付|付款成功|支付成功|扣款成功|微信支付扣款|消费支出)[：:，,\\s]*[¥￥]?\\s*" + AMOUNT + "元?");
  private static final Pattern TRUSTED_MONEY =
      Pattern.compile("[¥￥]\\s*" + AMOUNT + "|" + AMOUNT + "\\s*元");

  public static final class Result {
    public final String amount, direction, status;
    Result(String amount, String direction, String status) {
      this.amount = amount;
      this.direction = direction;
      this.status = status;
    }
  }

  private static boolean isTrustedTitle(String title) {
    return !title.isEmpty() && TRUSTED_TITLE.matcher(title).matches();
  }

  private static String normalizeAmount(String raw) {
    if (raw == null) return null;
    String cleaned = raw.replace(",", "").trim();
    if (cleaned.isEmpty()) return null;
    try {
      return new BigDecimal(cleaned).signum() > 0 ? cleaned : null;
    } catch (NumberFormatException ignored) {
      return null;
    }
  }

  public static Result parse(String title, String body) {
    String t = title == null ? "" : title.trim();
    String b = body == null ? "" : body.trim();
    if (t.isEmpty() && b.isEmpty()) return null;
    if (!isTrustedTitle(t)) return null;

    String combined = t + "\n" + b;
    if (NEGATIVE_STATUS.matcher(combined).find()) return null;

    Matcher m = INCOME_COLLECTION.matcher(combined);
    if (m.find()) {
      String amount = normalizeAmount(m.group(1));
      return amount != null ? new Result(amount, "income", "收款") : null;
    }
    m = INCOME_REFUND.matcher(combined);
    if (m.find()) {
      String amount = normalizeAmount(m.group(1));
      return amount != null ? new Result(amount, "income", "退款") : null;
    }
    m = EXPENSE.matcher(combined);
    if (m.find()) {
      String amount = normalizeAmount(m.group(1));
      return amount != null ? new Result(amount, "expenses", "支付") : null;
    }

    if (b.contains("退款")) {
      m = TRUSTED_MONEY.matcher(b);
      if (m.find()) {
        String amount = normalizeAmount(m.group(1) != null ? m.group(1) : m.group(2));
        return amount != null ? new Result(amount, "income", "退款") : null;
      }
    }
    if (b.contains("收款") || b.contains("到账") || b.contains("收钱")) {
      m = TRUSTED_MONEY.matcher(b);
      if (m.find()) {
        String amount = normalizeAmount(m.group(1) != null ? m.group(1) : m.group(2));
        return amount != null ? new Result(amount, "income", "收款") : null;
      }
    }
    if (b.contains("付款") || b.contains("支付") || b.contains("消费") || b.contains("扣款")) {
      m = TRUSTED_MONEY.matcher(b);
      if (m.find()) {
        String amount = normalizeAmount(m.group(1) != null ? m.group(1) : m.group(2));
        return amount != null ? new Result(amount, "expenses", "支付") : null;
      }
    }
    return null;
  }
}
