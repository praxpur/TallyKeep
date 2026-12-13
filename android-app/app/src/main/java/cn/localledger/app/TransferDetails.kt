package cn.localledger.app

import android.app.Activity
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.math.BigDecimal
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Explicitly limited to same-amount CNY transfers between normal accounts. */
internal object TransferDetails {
    @JvmStatic
    fun account(a: Activity, id: String): String {
        val ledger = Ledger(a)
        try {
            ledger.readableDatabase.rawQuery("SELECT name FROM asset_accounts WHERE id=?", arrayOf(id)).use { c ->
                return if (c.moveToFirst()) c.getString(0) else "账户不存在"
            }
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    fun matchesAccountNames(activity: Activity, bill: JSONObject, query: String?): Boolean {
        if (bill.optString("transactionType") != "transfer" || query.isNullOrEmpty()) return false
        val needle = query.lowercase(Locale.ROOT)
        val ledger = Ledger(activity)
        try {
            ledger.readableDatabase.rawQuery(
                "SELECT name FROM asset_accounts WHERE id=? OR id=?",
                arrayOf(bill.optString("fromAccountId"), bill.optString("toAccountId"))
            ).use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0)
                    if (name != null && name.lowercase(Locale.ROOT).contains(needle)) return true
                }
            }
        } finally {
            ledger.close()
        }
        return false
    }

    @JvmStatic
    fun edit(a: Activity, original: JSONObject, changed: Runnable) {
        val ids = ArrayList<String>()
        val names = ArrayList<String>()
        val ledger = Ledger(a)
        try {
            val db = ledger.writableDatabase
            AccountProfiles.ensure(db)
            db.rawQuery(
                "SELECT a.id,a.name,a.account_group FROM asset_accounts a JOIN account_profiles p ON p.account_id=a.id WHERE p.account_type=? AND p.currency=? ORDER BY a.sort_order,a.rowid",
                arrayOf("normal", "CNY")
            ).use { c ->
                while (c.moveToNext()) {
                    ids.add(c.getString(0))
                    names.add("${c.getString(1)} · ${c.getString(2)}")
                }
            }
        } finally {
            ledger.close()
        }
        val fromIndex = ids.indexOf(original.optString("fromAccountId"))
        val toIndex = ids.indexOf(original.optString("toAccountId"))
        if (fromIndex < 0 || toIndex < 0) {
            Toast.makeText(a, "原账户不存在或币种不支持，无法编辑", Toast.LENGTH_LONG).show()
            return
        }

        val form = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * a.resources.displayMetrics.density).roundToInt()
            setPadding(pad, 0, pad, 0)
        }
        form.addView(TextView(a).apply { text = "转出账户" })
        val from = Spinner(a).apply {
            adapter = ArrayAdapter(a, android.R.layout.simple_spinner_dropdown_item, names)
            setSelection(fromIndex)
        }
        form.addView(from)

        form.addView(TextView(a).apply { text = "转入账户" })
        val to = Spinner(a).apply {
            adapter = ArrayAdapter(a, android.R.layout.simple_spinner_dropdown_item, names)
            setSelection(toIndex)
        }
        form.addView(to)

        val amount = EditText(a).apply {
            setSingleLine(true)
            hint = "金额"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(original.optString("amount"))
        }
        form.addView(amount)

        val oldTime = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(original.optLong("transactionTime")))
        val whenInput = EditText(a).apply {
            setSingleLine(true)
            hint = "时间 yyyy-MM-dd HH:mm"
            setText(oldTime)
        }
        form.addView(whenInput)

        val remark = EditText(a).apply {
            setSingleLine(true)
            hint = "备注"
            setText(original.optString("remarks"))
        }
        form.addView(remark)

        val editor = MaterialAlertDialogBuilder(a)
            .setTitle("编辑账户互转")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()

        editor.setOnShowListener {
            editor.getButton(-1).setOnClickListener {
                try {
                    val fromPos = from.selectedItemPosition
                    val toPos = to.selectedItemPosition
                    if (fromPos < 0 || toPos < 0 || fromPos == toPos) {
                        throw IllegalArgumentException("请选择两个不同账户")
                    }
                    val n = MoneyValues.parse(amount.text.toString().trim(), false)
                    if (n.signum() <= 0) {
                        throw IllegalArgumentException("金额须大于零")
                    }
                    val time = whenInput.text.toString().trim()
                    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).apply { isLenient = false }
                    val pos = ParsePosition(0)
                    val parsed = fmt.parse(time, pos)
                    if (parsed == null || pos.index != time.length) {
                        throw IllegalArgumentException("时间格式无效")
                    }
                    val edited = JSONObject(original.toString()).apply {
                        put("fromAccountId", ids[fromPos])
                        put("toAccountId", ids[toPos])
                        put("amount", n)
                        put("transactionTime", if (time == oldTime) original.getLong("transactionTime") else parsed.time)
                        put("remarks", remark.text.toString().trim())
                    }
                    MaterialAlertDialogBuilder(a)
                        .setTitle("确认调整账户余额？")
                        .setMessage(
                            "撤销原记录：\n${account(a, original.optString("fromAccountId"))} +¥${original.optString("amount")}\n" +
                                "${account(a, original.optString("toAccountId"))} −¥${original.optString("amount")}\n\n" +
                                "应用新记录：\n${account(a, ids[fromPos])} −¥${n.toPlainString()}\n" +
                                "${account(a, ids[toPos])} +¥${n.toPlainString()}"
                        )
                        .setNegativeButton("取消", null)
                        .setPositiveButton("确认保存") { _, _ ->
                            try {
                                val writeLedger = Ledger(a)
                                try {
                                    writeLedger.updateBill(edited, original)
                                } finally {
                                    writeLedger.close()
                                }
                            } catch (ex: Exception) {
                                Toast.makeText(a, "保存失败：${ex.message ?: "请检查输入内容"}", Toast.LENGTH_LONG).show()
                                return@setPositiveButton
                            }
                            LedgerWidgets.refreshAllAsync(a)
                            editor.dismiss()
                            try {
                                changed.run()
                            } catch (_: Exception) {
                                Toast.makeText(a, "转账已保存，请刷新页面", Toast.LENGTH_LONG).show()
                            }
                        }
                        .show()
                } catch (ex: Exception) {
                    Toast.makeText(a, "无法保存：${ex.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
        editor.show()
    }
}
