package cn.localledger.app

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.math.BigDecimal
import kotlin.math.roundToInt

/** Balance thresholds apply to explicitly typed ordinary accounts. Call changed only after commit. */
internal object AccountBalanceAlert {
    private const val CHANNEL = "account_balance_alerts"

    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS account_balance_alerts(account_id TEXT PRIMARY KEY,enabled INTEGER NOT NULL DEFAULT 0,direction TEXT NOT NULL DEFAULT 'below',threshold TEXT NOT NULL DEFAULT '0')"
        )
    }

    @JvmStatic
    fun values(id: String?, enabled: Boolean, direction: String?, threshold: String): ContentValues {
        require(!id.isNullOrBlank()) { "账户标识无效" }
        require(direction == "below" || direction == "above") { "提醒类型无效" }
        val amount = try {
            BigDecimal(threshold.trim()).also {
                if (it.scale() > 2 || it.abs() > BigDecimal("9999999999999999.99")) throw NumberFormatException()
            }
        } catch (_: Exception) {
            throw IllegalArgumentException("请输入最多两位小数的有效金额")
        }
        return ContentValues().apply {
            put("account_id", id)
            put("enabled", if (enabled) 1 else 0)
            put("direction", direction)
            put("threshold", amount.toPlainString())
        }
    }

    @JvmStatic
    fun configure(activity: Activity, id: String, changed: Runnable) {
        var enabled = false
        var direction = "below"
        var threshold = "0"
        var type = ""
        try {
            val ledger = Ledger(activity)
            try {
                val db = ledger.writableDatabase
                ensure(db)
                AccountProfiles.ensure(db)
                db.rawQuery(
                    "SELECT p.account_type FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",
                    arrayOf(id)
                ).use { c ->
                    if (!c.moveToFirst()) throw IllegalStateException("账户不存在")
                    type = if (c.isNull(0)) "" else c.getString(0)
                }
                db.rawQuery(
                    "SELECT enabled,direction,threshold FROM account_balance_alerts WHERE account_id=?",
                    arrayOf(id)
                ).use { c ->
                    if (c.moveToFirst()) {
                        enabled = c.getInt(0) == 1
                        direction = c.getString(1)
                        threshold = c.getString(2)
                    }
                }
            } finally {
                ledger.close()
            }
        } catch (e: Exception) {
            Toast.makeText(activity, "读取提醒失败：${e.message}", Toast.LENGTH_LONG).show()
            return
        }
        if (type == "credit") {
            CreditDueReminders.show(activity, id, changed)
            return
        }
        if (type != "normal") {
            MaterialAlertDialogBuilder(activity)
                .setTitle("余额提醒")
                .setMessage("请先在账户资料中明确设置账户类型。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }

        val pad = (20 * activity.resources.displayMetrics.density).roundToInt()
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, 0)
        }
        val toggle = CheckBox(activity).apply {
            text = "开启余额提醒"
            isChecked = enabled
        }
        form.addView(toggle)
        form.addView(TextView(activity).apply {
            text = "账户余额发生变动后，高于或低于设定值时发送通知。"
            setPadding(0, pad / 2, 0, pad / 2)
        })
        val choice = Spinner(activity).apply {
            val adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_item, arrayOf("低于", "高于"))
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            this.adapter = adapter
            setSelection(if (direction == "above") 1 else 0)
        }
        form.addView(choice)
        val value = EditText(activity).apply {
            setSingleLine(true)
            hint = "设定金额"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(threshold)
        }
        form.addView(value)

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("余额提醒")
            .setView(form)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(-1).setOnClickListener {
                try {
                    val ledger = Ledger(activity)
                    try {
                        val db = ledger.writableDatabase
                        ensure(db)
                        AccountProfiles.ensure(db)
                        val settings = values(
                            id,
                            toggle.isChecked,
                            if (choice.selectedItemPosition == 0) "below" else "above",
                            value.text.toString()
                        )
                        db.beginTransaction()
                        try {
                            db.rawQuery(
                                "SELECT p.account_type FROM asset_accounts a LEFT JOIN account_profiles p ON p.account_id=a.id WHERE a.id=?",
                                arrayOf(id)
                            ).use { c ->
                                if (!c.moveToFirst() || c.getString(0) != "normal") {
                                    throw IllegalStateException("账户不存在或类型已变更")
                                }
                            }
                            if (db.insertWithOnConflict("account_balance_alerts", null, settings, SQLiteDatabase.CONFLICT_REPLACE) == -1L) {
                                throw IllegalStateException("保存失败")
                            }
                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                    } finally {
                        ledger.close()
                    }
                } catch (e: Exception) {
                    Toast.makeText(activity, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                try {
                    changed.run()
                } catch (_: Exception) {
                    Toast.makeText(activity, "已保存，页面刷新失败", Toast.LENGTH_LONG).show()
                }
                if (toggle.isChecked && Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4532)
                } else if (toggle.isChecked && !NotificationManagerCompat.from(activity).areNotificationsEnabled()) {
                    Toast.makeText(activity, "请在系统设置中开启通知，否则无法收到余额提醒", Toast.LENGTH_LONG).show()
                }
            }
        }
        dialog.show()
    }

    @JvmStatic
    fun changedAfterCommit(context: Context, db: SQLiteDatabase, changes: Map<String, BigDecimal>) {
        try {
            if (db.inTransaction()) return
            val ids = changes.entries.filter { it.value.signum() != 0 }.map { it.key }
            if (ids.isNotEmpty()) changed(context, ids)
        } catch (_: Exception) {
            // Never report committed financial changes as failed because notification delivery failed.
        }
    }

    /** Must run after the balance transaction commits; pass only accounts whose balances changed. */
    @JvmStatic
    fun changed(context: Context, accountIds: Iterable<String?>) {
        try {
            val ledger = Ledger(context)
            try {
                val db = ledger.writableDatabase
                ensure(db)
                AccountProfiles.ensure(db)
                val uniqueIds = LinkedHashSet<String>()
                for (accountId in accountIds) {
                    if (!accountId.isNullOrEmpty()) uniqueIds.add(accountId)
                }
                for (id in uniqueIds) {
                    try {
                        db.rawQuery(
                            "SELECT a.name,a.balance,p.account_type,r.direction,r.threshold FROM asset_accounts a JOIN account_profiles p ON p.account_id=a.id JOIN account_balance_alerts r ON r.account_id=a.id WHERE a.id=? AND r.enabled=1",
                            arrayOf(id)
                        ).use { c ->
                            if (!c.moveToFirst() || c.getString(2) != "normal") return@use
                            val balance = BigDecimal(c.getString(1))
                            val limit = BigDecimal(c.getString(4))
                            val direction = c.getString(3)
                            val cmp = balance.compareTo(limit)
                            if ((direction == "below" && cmp < 0) || (direction == "above" && cmp > 0)) {
                                notifyAccount(context, id, c.getString(0), balance, limit, direction)
                            }
                        }
                    } catch (_: Exception) {
                        // A failed reminder must never undo an already committed transaction.
                    }
                }
            } finally {
                ledger.close()
            }
        } catch (_: Exception) {
            // Reminder failures must not report a committed transaction as failed.
        }
    }

    private fun notifyAccount(
        context: Context,
        id: String,
        name: String,
        balance: BigDecimal,
        limit: BigDecimal,
        direction: String
    ) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "账户余额提醒", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val intent = Intent(context, AssetsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val message = "${name}当前余额为 ${balance.toPlainString()}，${if (direction == "below") "低于" else "高于"}设定值 ${limit.toPlainString()}"
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("余额提醒")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify("balance:$id", 0, notification)
    }
}
