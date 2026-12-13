package cn.localledger.app

import kotlin.math.abs

/** A transaction identity used to reconcile repeated observations of a payment page. */
class PaymentIdentity(
    @JvmField val activity: String?,
    @JvmField val pageId: String?,
    @JvmField val collectedAt: Long,
    @JvmField val price: String?,
    @JvmField val recipient: String?,
    @JvmField val status: String?,
    @JvmField val paymentMethod: String?,
    @JvmField val orderNumber: String?,
    @JvmField val transactionType: String?
) {
    private fun hasPageId(): Boolean = pageId != null && pageId != "0"

    private fun sameDetails(other: PaymentIdentity): Boolean =
        activity == other.activity &&
            price == other.price &&
            recipient == other.recipient &&
            status == other.status &&
            paymentMethod == other.paymentMethod &&
            abs(collectedAt - other.collectedAt) < 120_000L

    fun matches(other: PaymentIdentity?): Boolean {
        if (other == null) return false
        if (hasPageId() && other.hasPageId()) {
            if (pageId != other.pageId) {
                return !orderNumber.isNullOrEmpty() &&
                    !other.orderNumber.isNullOrEmpty() &&
                    orderNumber == other.orderNumber &&
                    price == other.price &&
                    transactionType == other.transactionType
            }
            return activity != "com.unionpay.activity.react.UPActivityReactNative" || sameDetails(other)
        }
        return sameDetails(other)
    }
}
