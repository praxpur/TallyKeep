package cn.localledger.app

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.regex.Pattern

/** Opt-in receiver for narrowly matched bank transaction SMS. Never stores SMS text. */
class SmsCapture : BroadcastReceiver() {

    class Parsed(
        @JvmField val amount: String,
        @JvmField val direction: String
    )

    override fun onReceive(context: Context, intent: Intent) {
        if (Telephony.Sms.Intents.SMS_RECEIVED_ACTION != intent.action ||
            !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("enabled", false) ||
            context.checkSelfPermission(Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
            if (parts == null || parts.isEmpty() || parts.size > 20) return
            val rawSender = parts[0]?.originatingAddress ?: return
            val sender = rawSender.trim()
            val sendersPref = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("senders", "")
            if (!isSenderAllowed(sendersPref, sender)) return
            val text = StringBuilder()
            for (part in parts) {
                if (part == null) return
                val partSender = part.originatingAddress
                if (partSender == null || sender != partSender.trim()) return
                val partText = part.messageBody ?: return
                text.append(partText)
                if (text.length > 8192) return
            }
            val parsed = parseBody(text) ?: return
            val digest = MessageDigest.getInstance("SHA-256")
            val hash = digest.digest("$sender\n$text".toByteArray(StandardCharsets.UTF_8))
            val key = StringBuilder()
            for (b in hash) key.append(String.format(Locale.ROOT, "%02x", b.toInt() and 255))
            val ledger = Ledger(context)
            try {
                val db = ledger.writableDatabase
                db.execSQL("CREATE TABLE IF NOT EXISTS seen_sms(hash TEXT PRIMARY KEY, seen_at INTEGER NOT NULL)")
                db.beginTransaction()
                try {
                    val seen = ContentValues()
                    seen.put("hash", key.toString())
                    seen.put("seen_at", System.currentTimeMillis())
                    if (db.insertWithOnConflict("seen_sms", null, seen, android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
                        return
                    }
                    ledger.candidate(
                        parsed.amount,
                        parsed.direction,
                        "银行短信识别",
                        "短信",
                        "",
                        AutoCategory.Suggestion("other", "银行短信待核对分类")
                    )
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } finally {
                ledger.close()
            }
        } catch (_: Exception) {
            // Unreadable or ambiguous messages do not create entries.
        }
    }

    companion object {
        const val REQUEST_SMS = 481
        private const val PREFS = "sms_capture"
        private const val NUM = "((?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,9})(?:\\.[0-9]{1,2})?)(?![0-9]|,[0-9]|\\.[0-9])"
        private val EXPENSE = Pattern.compile(
            "(?:消费|支出|支付|扣款|转出)[\\s:：]*(?:(?:人民币|RMB|¥|￥)\\s*$NUM|$NUM\\s*元)",
            Pattern.CASE_INSENSITIVE
        )
        private val INCOME = Pattern.compile(
            "(?:收入|入账|转入|收款|退款)[\\s:：]*(?:(?:人民币|RMB|¥|￥)\\s*$NUM|$NUM\\s*元)",
            Pattern.CASE_INSENSITIVE
        )
        private val NON_TRANSACTION_SMS = Pattern.compile(
            "验证码|动态码|校验码|短信码|授权码|确认码|失败|未成功|余额不足|撤销|冲正|预授权|" +
                "已取消|交易关闭|已关闭|待支付|待付款|应还|最低还款|还款提醒|账单日|到期提醒|" +
                "提升额度|调整额度|临时额度|固定额度|申请额度|授信|最高可借|最高返|" +
                "满\\s*[0-9]+\\s*(?:元)?\\s*[减返]|立减金|优惠券"
        )

        @JvmStatic
        fun showSettings(activity: Activity) {
            SettingsDetailActivity.start(activity, SettingsDetailActivity.SCREEN_SMS_CAPTURE)
        }

        @JvmStatic
        fun renderPage(activity: Activity, ui: SettingsUi, body: LinearLayout) {
            val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            body.addView(
                ui.infoCard(
                    R.drawable.setting_ref_ic_bell_outline,
                    "短信识别说明",
                    "仅处理允许号码发来的新短信；只识别格式明确的收支金额，结果进入待确认记录，不会直接入账。系统会请求接收短信权限。"
                )
            )

            body.addView(ui.sectionTitle("识别开关"))
            val switchCard = ui.col()
            val enable = ui.switchRow(
                switchCard,
                "启用短信识别",
                "开启后自动解析来自以下号码的银行收支短信",
                prefs.getBoolean("enabled", false),
                3
            )
            body.addView(switchCard)

            body.addView(ui.sectionTitle("允许的银行短信号码"))
            val box = ui.col()
            box.background = ui.segmentedShape(BudgetUiKit.surfaceHighColor(ui), 3)
            ui.pad(box, 16, 12, 16, 12)
            val senders = EditText(activity)
            senders.hint = "每行一个号码，如 95588、95555"
            senders.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            senders.gravity = Gravity.TOP or Gravity.START
            senders.background = null
            senders.textSize = 15f
            senders.setTextColor(ui.text)
            senders.setHintTextColor(ui.muted)
            senders.minLines = 4
            senders.setText(prefs.getString("senders", ""))
            box.addView(senders, LinearLayout.LayoutParams(-1, -2))
            body.addView(box)

            ui.gap(body, 20)
            body.addView(
                ui.primaryButton("保存") {
                    val normalized = StringBuilder()
                    for (line in senders.text.toString().split(Regex("[\\r\\n,，;；]+"))) {
                        val value = line.trim()
                        if (value.isEmpty()) continue
                        if (!value.matches(Regex("\\+?[0-9]{3,20}"))) {
                            senders.error = "请输入完整的数字短信号码，每行一个"
                            senders.requestFocus()
                            return@primaryButton
                        }
                        if (normalized.isNotEmpty()) normalized.append('\n')
                        normalized.append(value)
                    }
                    if (enable.isChecked && normalized.isEmpty()) {
                        senders.error = "请至少填写一个允许号码"
                        senders.requestFocus()
                        return@primaryButton
                    }
                    if (enable.isChecked &&
                        activity.checkSelfPermission(Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        prefs.edit().putBoolean("enabled", false).putString("senders", normalized.toString()).apply()
                        activity.requestPermissions(arrayOf(Manifest.permission.RECEIVE_SMS), REQUEST_SMS)
                        return@primaryButton
                    }
                    prefs.edit().putString("senders", normalized.toString()).putBoolean("enabled", enable.isChecked).apply()
                    activity.finish()
                },
                LinearLayout.LayoutParams(-1, -2)
            )
        }

        @JvmStatic
        fun onPermissionResult(activity: Activity, request: Int, results: IntArray) {
            if (request != REQUEST_SMS) return
            val granted = results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                if ((prefs.getString("senders", "") ?: "").trim().isNotEmpty()) {
                    prefs.edit().putBoolean("enabled", true).apply()
                    Toast.makeText(activity, "已授予短信权限并开启短信自动记账", Toast.LENGTH_SHORT).show()
                    if (activity is SettingsDetailActivity) {
                        activity.finish()
                    }
                    return
                }
            }
            val message = if (granted) {
                "权限已授予。请填写允许号码并开启识别。"
            } else {
                "未授予短信权限，短信识别保持关闭。"
            }
            Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
        }

        @JvmStatic
        fun isSenderAllowed(sendersPref: String?, rawSender: String?): Boolean {
            if (sendersPref == null || rawSender == null) return false
            val sender = rawSender.trim()
            if (sender.isEmpty()) return false
            for (value in sendersPref.split(Regex("\\r?\\n"))) {
                val trimmed = value.trim()
                if (trimmed.isNotEmpty() && trimmed == sender) {
                    return true
                }
            }
            return false
        }

        @JvmStatic
        fun parseBody(text: CharSequence?): Parsed? {
            if (text == null) return null
            if (NON_TRANSACTION_SMS.matcher(text).find()) return null
            val expense = EXPENSE.matcher(text)
            val income = INCOME.matcher(text)
            val hasExpense = expense.find()
            val hasIncome = income.find()
            if (hasExpense == hasIncome) return null
            val match = if (hasExpense) expense else income
            val rawAmount = match.group(1) ?: match.group(2)
            if (rawAmount == null || match.find()) return null
            val amount = rawAmount.replace(",", "")
            try {
                if (BigDecimal(amount).signum() <= 0) return null
            } catch (_: NumberFormatException) {
                return null
            }
            return Parsed(amount, if (hasExpense) "expenses" else "income")
        }
    }
}
