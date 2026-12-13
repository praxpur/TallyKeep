package cn.localledger.app

import android.app.Activity
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.text.InputFilter
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Collections
import java.util.function.Consumer
import kotlin.math.roundToInt

/** Helper for reading, writing, validating, and editing extended bill JSON fields. */
object BillExtras {
    const val KEY_TAGS = "tags"
    const val KEY_MEMBER_ID = "memberId"
    const val KEY_LOCATION = "location"
    const val KEY_PREFERENTIAL_AMOUNT = "preferentialAmount"
    const val KEY_HANDLING_FEE = "handlingFee"
    const val KEY_INTEREST = "interest"
    const val KEY_IMAGE_ATTACHMENTS = "imageAttachments"

    @JvmStatic
    fun getTagIds(bill: JSONObject?): List<String> {
        if (bill == null) return Collections.emptyList()
        val arr = bill.optJSONArray(KEY_TAGS)
        if (arr == null || arr.length() == 0) return Collections.emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val id = arr.optString(i, "").trim()
            if (id.isNotEmpty() && !out.contains(id)) {
                out.add(id)
            }
        }
        return out
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun setTagIds(bill: JSONObject?, tagIds: List<String>?) {
        if (bill == null) return
        if (tagIds == null || tagIds.isEmpty()) {
            bill.remove(KEY_TAGS)
            return
        }
        val arr = JSONArray()
        for (id in tagIds) {
            if (id.trim().isNotEmpty()) {
                arr.put(id.trim())
            }
        }
        if (arr.length() == 0) {
            bill.remove(KEY_TAGS)
        } else {
            bill.put(KEY_TAGS, arr)
        }
    }

    @JvmStatic
    fun getMemberId(bill: JSONObject?): String {
        return bill?.optString(KEY_MEMBER_ID, "")?.trim() ?: ""
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun setMemberId(bill: JSONObject?, memberId: String?) {
        if (bill == null) return
        val clean = memberId?.trim() ?: ""
        if (clean.isEmpty()) {
            bill.remove(KEY_MEMBER_ID)
        } else {
            bill.put(KEY_MEMBER_ID, clean)
        }
    }

    @JvmStatic
    fun getLocation(bill: JSONObject?): String {
        return bill?.optString(KEY_LOCATION, "")?.trim() ?: ""
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun setLocation(bill: JSONObject?, location: String?) {
        if (bill == null) return
        val clean = location?.trim() ?: ""
        if (clean.isEmpty()) {
            bill.remove(KEY_LOCATION)
        } else {
            bill.put(KEY_LOCATION, clean)
        }
    }

    @JvmStatic
    fun getPreferentialAmount(bill: JSONObject?): String {
        return bill?.optString(KEY_PREFERENTIAL_AMOUNT, "")?.trim() ?: ""
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun setPreferentialAmount(bill: JSONObject?, amount: String?) {
        setOptionalAmount(bill, KEY_PREFERENTIAL_AMOUNT, amount)
    }

    @JvmStatic
    fun getHandlingFee(bill: JSONObject?): String {
        return bill?.optString(KEY_HANDLING_FEE, "")?.trim() ?: ""
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun setHandlingFee(bill: JSONObject?, amount: String?) {
        setOptionalAmount(bill, KEY_HANDLING_FEE, amount)
    }

    @JvmStatic
    fun getInterest(bill: JSONObject?): String {
        return bill?.optString(KEY_INTEREST, "")?.trim() ?: ""
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun setInterest(bill: JSONObject?, amount: String?) {
        setOptionalAmount(bill, KEY_INTEREST, amount)
    }

    @JvmStatic
    fun getImageAttachments(bill: JSONObject?): List<String> {
        if (bill == null) return Collections.emptyList()
        val arr = bill.optJSONArray(KEY_IMAGE_ATTACHMENTS)
        if (arr == null || arr.length() == 0) return Collections.emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val path = arr.optString(i, "").trim()
            if (path.isNotEmpty() && !out.contains(path)) {
                out.add(path)
            }
        }
        return out
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun setImageAttachments(bill: JSONObject?, paths: List<String>?) {
        if (bill == null) return
        if (paths == null || paths.isEmpty()) {
            bill.remove(KEY_IMAGE_ATTACHMENTS)
            return
        }
        val arr = JSONArray()
        for (path in paths) {
            if (path.trim().isNotEmpty()) {
                arr.put(path.trim())
            }
        }
        if (arr.length() == 0) {
            bill.remove(KEY_IMAGE_ATTACHMENTS)
        } else {
            bill.put(KEY_IMAGE_ATTACHMENTS, arr)
        }
    }

    @JvmStatic
    fun normalizeAmountOrEmpty(raw: String?): String {
        if (raw == null || raw.trim().isEmpty()) return ""
        val value = MoneyValues.parse(raw, false)
        if (value.signum() == 0) return ""
        return value.toPlainString()
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun validate(bill: JSONObject?) {
        if (bill == null) return
        validateStringArrayField(bill, KEY_TAGS, 50, 100)
        validateStringField(bill, KEY_MEMBER_ID, 100)
        validateStringField(bill, KEY_LOCATION, 500)
        validateAmountField(bill, KEY_PREFERENTIAL_AMOUNT)
        validateAmountField(bill, KEY_HANDLING_FEE)
        validateAmountField(bill, KEY_INTEREST)
        validateStringArrayField(bill, KEY_IMAGE_ATTACHMENTS, 20, 1000)
    }

    @JvmStatic
    fun formatSummary(context: Context?, bill: JSONObject?): String {
        if (bill == null || context == null) return ""
        val ledger = Ledger(context)
        return try {
            formatSummary(ledger.readableDatabase, bill)
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    fun formatSummary(db: SQLiteDatabase?, bill: JSONObject?): String {
        if (bill == null) return ""
        val parts = ArrayList<String>()

        val tagIds = getTagIds(bill)
        if (tagIds.isNotEmpty()) {
            val tagNames = LinkedHashMap<String, String>()
            if (db != null) {
                for (t in TagStore.list(db)) {
                    tagNames[t.id] = t.name
                }
            }
            val resolved = ArrayList<String>()
            for (id in tagIds) {
                resolved.add(tagNames[id] ?: id)
            }
            parts.add("标签: ${resolved.joinToString("、")}")
        }

        val memberId = getMemberId(bill)
        if (memberId.isNotEmpty()) {
            val member = if (db == null) null else MemberStore.findById(db, memberId)
            parts.add("成员: ${member?.name ?: memberId}")
        }

        val location = getLocation(bill)
        if (location.isNotEmpty()) {
            parts.add("地点: $location")
        }

        val preferential = getPreferentialAmount(bill)
        if (preferential.isNotEmpty()) {
            parts.add("优惠: ¥$preferential")
        }

        val fee = getHandlingFee(bill)
        if (fee.isNotEmpty()) {
            parts.add("手续费: ¥$fee")
        }

        val interest = getInterest(bill)
        if (interest.isNotEmpty()) {
            parts.add("利息: ¥$interest")
        }

        val attachments = getImageAttachments(bill)
        if (attachments.isNotEmpty()) {
            parts.add("附件: ${attachments.size}张")
        }

        return parts.joinToString(" · ")
    }

    @JvmStatic
    fun showLocationDialog(activity: Activity, currentLocation: String?, onConfirm: Consumer<String>?) {
        val pad = (20 * activity.resources.displayMetrics.density).roundToInt()
        val form = LinearLayout(activity)
        form.orientation = LinearLayout.VERTICAL
        form.setPadding(pad, (8 * activity.resources.displayMetrics.density).roundToInt(), pad, 0)

        val input = EditText(activity)
        input.hint = "输入消费地点或商家地址"
        input.filters = arrayOf(InputFilter.LengthFilter(300))
        if (currentLocation != null && currentLocation.trim().isNotEmpty()) {
            input.setText(currentLocation.trim())
            input.setSelection(input.length())
        }
        form.addView(input)

        MaterialAlertDialogBuilder(activity)
            .setTitle("消费地点")
            .setView(form)
            .setNeutralButton("清除") { _, _ -> onConfirm?.accept("") }
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ -> onConfirm?.accept(input.text.toString().trim()) }
            .show()
    }

    @JvmStatic
    fun showPreferentialDialog(activity: Activity, currentAmount: String?, onConfirm: Consumer<String>?) {
        showFeeDialog(
            activity,
            "优惠金额",
            "优惠金额仅作记录与统计参考，不直接改动账户余额",
            currentAmount,
            onConfirm
        )
    }

    @JvmStatic
    fun showHandlingFeeDialog(activity: Activity, currentAmount: String?, onConfirm: Consumer<String>?) {
        showFeeDialog(activity, "手续费", "请输入手续费金额", currentAmount, onConfirm)
    }

    @JvmStatic
    fun showInterestDialog(activity: Activity, currentAmount: String?, onConfirm: Consumer<String>?) {
        showFeeDialog(activity, "利息", "请输入利息金额", currentAmount, onConfirm)
    }

    @JvmStatic
    fun showFeeDialog(
        activity: Activity,
        title: String,
        helperText: String?,
        currentAmount: String?,
        onConfirm: Consumer<String>?
    ) {
        val density = activity.resources.displayMetrics.density
        val pad = (20 * density).roundToInt()
        val form = LinearLayout(activity)
        form.orientation = LinearLayout.VERTICAL
        form.setPadding(pad, (8 * density).roundToInt(), pad, 0)

        if (helperText != null && helperText.trim().isNotEmpty()) {
            val tip = TextView(activity)
            tip.text = helperText.trim()
            tip.textSize = 12f
            tip.setPadding(0, 0, 0, (8 * density).roundToInt())
            form.addView(tip)
        }

        val input = EditText(activity)
        input.hint = "0.00"
        input.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        input.filters = arrayOf(InputFilter.LengthFilter(13))
        if (currentAmount != null && currentAmount.trim().isNotEmpty()) {
            input.setText(currentAmount.trim())
            input.setSelection(input.length())
        }
        form.addView(input)

        MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setView(form)
            .setNeutralButton("清除") { _, _ -> onConfirm?.accept("") }
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                try {
                    val normalized = normalizeAmountOrEmpty(input.text.toString())
                    onConfirm?.accept(normalized)
                } catch (e: IllegalArgumentException) {
                    Toast.makeText(activity, e.message, Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    @Throws(JSONException::class)
    private fun setOptionalAmount(bill: JSONObject?, key: String, amount: String?) {
        if (bill == null) return
        val normalized = normalizeAmountOrEmpty(amount)
        if (normalized.isEmpty()) {
            bill.remove(key)
        } else {
            bill.put(key, normalized)
        }
    }

    @Throws(JSONException::class)
    private fun validateAmountField(bill: JSONObject, key: String) {
        if (!bill.has(key)) return
        val raw = bill.opt(key)
        if (raw !is String) {
            throw JSONException("$key 须为金额字符串")
        }
        try {
            MoneyValues.parse(raw, false)
        } catch (e: IllegalArgumentException) {
            throw JSONException("$key 无效：${e.message}")
        }
    }

    @Throws(JSONException::class)
    private fun validateStringField(bill: JSONObject, key: String, maxLen: Int) {
        if (!bill.has(key)) return
        val raw = bill.opt(key)
        if (raw !is String) {
            throw JSONException("$key 须为字符串")
        }
        if (raw.length > maxLen) {
            throw JSONException("$key 长度超出限制")
        }
    }

    @Throws(JSONException::class)
    private fun validateStringArrayField(bill: JSONObject, key: String, maxItems: Int, maxItemLen: Int) {
        if (!bill.has(key)) return
        val arr = bill.optJSONArray(key) ?: throw JSONException("$key 须为数组")
        if (arr.length() > maxItems) {
            throw JSONException("$key 数量超出限制")
        }
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            if (item !is String || item.length > maxItemLen) {
                throw JSONException("$key 包含无效条目")
            }
        }
    }
}
