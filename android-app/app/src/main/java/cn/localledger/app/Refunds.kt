package cn.localledger.app

import android.app.Activity
import android.widget.Toast
import org.json.JSONObject

/** Refunds reverse cash direction while retaining an explicit original bill reference. */
object Refunds {
    @JvmStatic
    fun create(a: Activity, original: JSONObject, changed: Runnable?) {
        try {
            val quote = RefundStore.quote(a, original.getString("billId"))
            if (quote.remaining.signum() <= 0) {
                Toast.makeText(a, "原账单已全额退款", Toast.LENGTH_LONG).show()
                return
            }
            RefundEditor(a, quote, changed ?: Runnable {}).show()
        } catch (e: Exception) {
            Toast.makeText(a, "无法创建退款：" + e.message, Toast.LENGTH_LONG).show()
        }
    }

    @JvmStatic
    fun edit(a: Activity, refund: JSONObject, changed: Runnable?) {
        try {
            RefundEditor(a, RefundStore.forEdit(a, refund.getString("billId")), changed ?: Runnable {}).show()
        } catch (e: Exception) {
            Toast.makeText(a, "无法编辑退款：" + e.message, Toast.LENGTH_LONG).show()
        }
    }

    @JvmStatic
    fun list(a: Activity, changed: Runnable?) {
        RefundBrowser(a, "", changed ?: Runnable {}).show()
    }

    @JvmStatic
    fun list(a: Activity, original: JSONObject, changed: Runnable?) {
        RefundBrowser(a, original.optString("billId"), changed ?: Runnable {}).show()
    }
}
