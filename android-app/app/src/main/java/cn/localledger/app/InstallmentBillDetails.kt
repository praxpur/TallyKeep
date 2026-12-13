package cn.localledger.app

import android.app.Activity
import android.content.DialogInterface
import android.content.Intent
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

internal object InstallmentBillDetails {
    @JvmStatic
    @Throws(Exception::class)
    fun read(activity: Activity, id: String): JSONObject {
        val ledger = Ledger(activity)
        try {
            ledger.readableDatabase.rawQuery("SELECT raw FROM bills WHERE id=?", arrayOf(id)).use { cursor ->
                if (!cursor.moveToFirst()) throw IllegalStateException("明细已归档或不存在，请返回分期管理核对")
                val bill = JSONObject(cursor.getString(0))
                if (bill.optString("creditInstallmentId").isEmpty()) throw IllegalArgumentException("这不是分期明细")
                return bill
            }
        } finally {
            ledger.close()
        }
    }

    @JvmStatic
    fun list(activity: Activity, plan: String, refreshed: Runnable?) {
        list(activity, plan, -1, refreshed)
    }

    @JvmStatic
    fun list(activity: Activity, plan: String, period: Int, refreshed: Runnable?) {
        val ids = ArrayList<String>()
        val labels = ArrayList<String>()
        try {
            val ledger = Ledger(activity)
            try {
                ledger.readableDatabase.rawQuery("SELECT id,raw FROM bills ORDER BY transaction_time,id", null).use { cursor ->
                    while (cursor.moveToNext()) {
                        val bill = JSONObject(cursor.getString(1))
                        if (plan != bill.optString("creditInstallmentId")) continue
                        if (period >= 0 && period != bill.optInt("creditInstallmentPeriod", -1)) continue
                        ids.add(cursor.getString(0))
                        labels.add("${label(bill)} · ¥${bill.optString("amount")}\n${bill.optString("remarks")}")
                    }
                }
            } finally {
                ledger.close()
            }
            if (ids.isEmpty()) {
                Toast.makeText(activity, "尚无已入账明细", Toast.LENGTH_SHORT).show()
                return
            }
            val ui = SettingsUi.create(activity)
            showTinted(
                MaterialAlertDialogBuilder(activity)
                    .setTitle("分期生成明细")
                    .setItems(labels.toTypedArray()) { _, i -> show(activity, ids[i], refreshed) }
                    .setNegativeButton("关闭", null),
                ui
            )
        } catch (e: Exception) {
            error(activity, e)
        }
    }

    @JvmStatic
    fun label(bill: JSONObject): String {
        val role = bill.optString("creditInstallmentRole")
        return when (role) {
            "adjustment" -> "原账期本金抵扣"
            "settlement_principal" -> "提前结清本金"
            "settlement_fee" -> "提前结清费用"
            else -> "第${bill.optInt("creditInstallmentPeriod")}期${if (role == "fee") "手续费" else "本金"}"
        }
    }

    @JvmStatic
    fun show(activity: Activity, id: String, refreshed: Runnable?) {
        try {
            val bill = read(activity, id)
            val ui = SettingsUi.create(activity)
            val pad = (20 * activity.resources.displayMetrics.density).roundToInt()
            val body = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, 0, pad, pad)
            }
            var categoryLabel = CategoryNames.display(bill.optString("category"))
            try {
                val db = Ledger(activity)
                try {
                    categoryLabel = CategoryStore.displayName(
                        CategoryStore.byId(db.readableDatabase),
                        bill.optString("category")
                    )
                } finally {
                    db.close()
                }
            } catch (_: Exception) {
            }
            val text = TextView(activity).apply {
                setTextColor(ui.text)
                this.text = "${label(bill)} · ¥${bill.optString("amount")}\n" +
                    "${DateFormat.getDateTimeInstance().format(Date(bill.getLong("transactionTime")))}\n" +
                    "分类：$categoryLabel\n" +
                    "商户：${bill.optString("merchant_name")}\n" +
                    "备注：${bill.optString("remarks")}\n\n" +
                    "金额、日期、账户及期次由分期管理维护。归档、恢复和删除需整组操作。"
                setTextIsSelectable(true)
            }
            body.addView(text)

            if (InstallmentRefundPolicy.eligible(bill)) {
                val refund = MaterialButton(activity).apply {
                    this.text = "退回本笔已入账金额"
                    BudgetUiKit.styleOutlinedButton(this, ui, ui.accent, BudgetUiKit.outlineVariantColor(ui))
                    cornerRadius = ui.dp(20f)
                    setOnClickListener { Refunds.create(activity, bill, refreshed) }
                }
                body.addView(refund, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(12f) })

                val records = MaterialButton(activity).apply {
                    this.text = "本笔退款记录"
                    BudgetUiKit.styleOutlinedButton(this, ui, ui.accent, BudgetUiKit.outlineVariantColor(ui))
                    cornerRadius = ui.dp(20f)
                    setOnClickListener { Refunds.list(activity, bill, refreshed) }
                }
                body.addView(records, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(8f) })
            }

            val scroll = ScrollView(activity).apply { addView(body) }
            showTinted(
                MaterialAlertDialogBuilder(activity)
                    .setTitle("分期明细")
                    .setView(scroll)
                    .setPositiveButton("编辑描述") { _, _ -> EditBillDialog.show(activity, bill, refreshed) }
                    .setNeutralButton("分期管理") { _, _ ->
                        activity.startActivity(
                            Intent(activity, CreditInstallmentsActivity::class.java)
                                .putExtra("account_id", bill.optString("accountId"))
                                .putExtra("plan_id", bill.optString("creditInstallmentId"))
                        )
                    }
                    .setNegativeButton("关闭", null),
                ui
            )
        } catch (e: Exception) {
            error(activity, e)
        }
    }

    private fun showTinted(builder: MaterialAlertDialogBuilder, ui: SettingsUi) {
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.setTextColor(ui.accent)
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE)?.setTextColor(ui.muted)
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setTextColor(ui.accent)
        }
        dialog.show()
    }

    private fun error(activity: Activity, error: Exception) {
        Toast.makeText(activity, error.message, Toast.LENGTH_LONG).show()
    }
}
