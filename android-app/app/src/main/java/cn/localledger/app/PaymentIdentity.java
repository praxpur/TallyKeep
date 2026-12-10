package cn.localledger.app;

import java.util.Objects;

/** A transaction identity used to reconcile repeated observations of a payment page. */
public final class PaymentIdentity {
    public final String activity, pageId, price, recipient, status, paymentMethod, orderNumber, transactionType;
    public final long collectedAt;
    public PaymentIdentity(String activity, String pageId, long collectedAt, String price, String recipient,
                           String status, String paymentMethod, String orderNumber, String transactionType) {
        this.activity = activity; this.pageId = pageId; this.collectedAt = collectedAt;
        this.price = price; this.recipient = recipient; this.status = status; this.paymentMethod = paymentMethod;
        this.orderNumber = orderNumber; this.transactionType = transactionType;
    }
    private boolean hasPageId() { return pageId != null && !pageId.equals("0"); }
    private boolean sameDetails(PaymentIdentity other) {
        return Objects.equals(activity, other.activity) && Objects.equals(price, other.price)
            && Objects.equals(recipient, other.recipient) && Objects.equals(status, other.status)
            && Objects.equals(paymentMethod, other.paymentMethod)
            && Math.abs(collectedAt - other.collectedAt) < 120_000L;
    }
    public boolean matches(PaymentIdentity other) {
        if (other == null) return false;
        if (hasPageId() && other.hasPageId()) {
            if (!Objects.equals(pageId, other.pageId)) {
                return orderNumber != null && !orderNumber.isEmpty() && other.orderNumber != null
                    && !other.orderNumber.isEmpty() && Objects.equals(orderNumber, other.orderNumber)
                    && Objects.equals(price, other.price) && Objects.equals(transactionType, other.transactionType);
            }
            return !"com.unionpay.activity.react.UPActivityReactNative".equals(activity) || sameDetails(other);
        }
        return sameDetails(other);
    }
}
