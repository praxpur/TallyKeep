package cn.localledger.app

import org.json.JSONException
import org.json.JSONObject

/** Only descriptive fields may change outside the installment workflow. */
internal object InstallmentMetadata {
    private val EDITABLE = setOf(
        "category", "merchant_name", "product_name", "remarks", "isDuplicate",
        "location", "imageAttachments"
    )

    @JvmStatic
    @Throws(JSONException::class)
    fun validate(before: JSONObject, after: JSONObject) {
        if (before.optString("creditInstallmentId", "").isEmpty()) {
            throw JSONException("这不是分期生成明细")
        }
        val fixedBefore = JSONObject(before.toString())
        val fixedAfter = JSONObject(after.toString())
        for (key in EDITABLE) {
            fixedBefore.remove(key)
            fixedAfter.remove(key)
        }
        try {
            if (!CreditInstallmentStore.jsonEqual(fixedBefore, fixedAfter)) {
                throw JSONException("分期金额、时间、账户和期次只能通过分期管理调整")
            }
        } catch (e: JSONException) {
            throw e
        } catch (e: Exception) {
            throw JSONException("分期字段校验失败：${e.message}")
        }
        for (key in arrayOf("category", "merchant_name", "product_name", "remarks", "location")) {
            if (after.has(key) && (after.opt(key) !is String || after.getString(key).length > 10000)) {
                throw JSONException("分期描述字段格式无效：$key")
            }
        }
        if (after.has("isDuplicate") && after.opt("isDuplicate") !is Boolean) {
            throw JSONException("重复标记必须为布尔值")
        }
        if (after.has("imageAttachments")) {
            val images = after.optJSONArray("imageAttachments")
            if (images == null || images.length() > 100) {
                throw JSONException("图片附件列表无效或超过100张")
            }
            for (i in 0 until images.length()) {
                if (images.opt(i) !is String || images.getString(i).trim().isEmpty() || images.getString(i).length > 8192) {
                    throw JSONException("图片附件地址无效")
                }
            }
        }
    }
}
