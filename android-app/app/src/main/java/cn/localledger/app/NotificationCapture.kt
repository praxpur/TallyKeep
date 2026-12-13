package cn.localledger.app

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

class NotificationCapture : NotificationListenerService() {
    override fun onNotificationPosted(s: StatusBarNotification) {
        val pkg = s.packageName
        val isAlipay = pkg == "com.eg.android.AlipayGphone"
        val isWechat = pkg == "com.tencent.mm"
        if (!AutoSettings.enabled(this, "notification") || (!isAlipay && !isWechat) || !isPackageEnabled(pkg)) {
            return
        }
        val e = s.notification.extras ?: return
        val title = e.getCharSequence(Notification.EXTRA_TITLE, "").toString()
        val bigText = e.getCharSequence(Notification.EXTRA_BIG_TEXT)
        val body = (if (!bigText.isNullOrEmpty()) bigText else e.getCharSequence(Notification.EXTRA_TEXT, "")).toString()
        if (isWechat) {
            val wr = WechatNotificationParser.parse(title, body)
            Log.d("PaymentCapture", "wechat notif parsed=${wr != null}")
            if (wr != null) {
                val combined = "$title\n$body"
                val merchant = AutoCategory.merchant("微信", combined)
                val suggestion = AutoCategory.suggest(wr.direction, wr.status, merchant, combined)
                val db = Ledger(this)
                try {
                    val id = db.candidate(wr.amount, wr.direction, wr.status, "微信", merchant, suggestion)
                    if (id != null && AutoSettings.enabled(this, "popup")) CandidatePopup.show(this, false, id)
                } finally {
                    db.close()
                }
            }
            return
        }
        val r = AlipayNotificationParser.parse(title, body)
        if (r != null) {
            val combined = "$title\n$body"
            val merchant = AutoCategory.merchant("支付宝", combined)
            val suggestion = AutoCategory.suggest(r.direction, r.status, merchant, combined)
            val db = Ledger(this)
            try {
                val id = db.candidate(r.amount, r.direction, r.status, "支付宝", merchant, suggestion)
                if (id != null && AutoSettings.enabled(this, "popup")) CandidatePopup.show(this, false, id)
            } finally {
                db.close()
            }
        }
    }

    private fun isPackageEnabled(pkg: String?): Boolean {
        if (pkg == null) return false
        for (rule in AutoCaptureAdvanced.getCustomPackages(this)) {
            if (pkg == rule.packageName) return rule.enabled
        }
        return true
    }

    @Suppress("unused")
    private fun withDefaultCategory(
        source: String,
        direction: String,
        suggestion: AutoCategory.Suggestion?
    ): AutoCategory.Suggestion? {
        if (suggestion == null || suggestion.category.isNullOrEmpty() || suggestion.category == "other") {
            val defCat = AutoCaptureAdvanced.getDefaultCategory(this, source, direction)
            if (!defCat.isNullOrEmpty()) {
                val reason = if (!suggestion?.reason.isNullOrEmpty()) {
                    "${suggestion!!.reason}（已应用默认分类）"
                } else {
                    "已应用来源默认分类"
                }
                return AutoCategory.Suggestion(defCat, reason)
            }
        }
        return suggestion
    }

    override fun onDestroy() {
        CandidatePopup.dismissOwned(this)
        super.onDestroy()
    }
}
