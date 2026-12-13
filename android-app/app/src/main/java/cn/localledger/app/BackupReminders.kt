package cn.localledger.app

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/** User-enabled, inexact reminders. This class never reads bill data or uploads a backup. */
class BackupReminders : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        if (ACTION == action) {
            synchronized(BackupReminders::class.java) {
                try {
                    val prefs = preferences(context)
                    if (!prefs.getBoolean("enabled", false)) {
                        cancel(context)
                        return@synchronized
                    }
                    val now = System.currentTimeMillis()
                    val baseline = baseline(prefs, now)
                    val interval = validDays(prefs.getInt("days", 7)) * DAY
                    val notified = prefs.getLong("last_notified", 0)
                    if (baseline <= now && now - baseline >= interval &&
                        (notified <= 0 || (notified <= now && now - notified >= interval))
                    ) {
                        prefs.edit().putLong("last_attempt", now).apply()
                        if (notifyReminder(context)) {
                            prefs.edit().putLong("last_notified", now).apply()
                        }
                    }
                } catch (_: RuntimeException) {
                    // A best-effort notification must not crash the receiving process.
                }
            }
            schedule(context)
        } else if (Intent.ACTION_BOOT_COMPLETED == action ||
            Intent.ACTION_TIME_CHANGED == action ||
            Intent.ACTION_TIMEZONE_CHANGED == action ||
            Intent.ACTION_MY_PACKAGE_REPLACED == action
        ) {
            schedule(context)
        }
    }

    companion object {
        private const val PREFS = "backup_reminders"
        private const val CHANNEL = "backup_reminders"
        private const val ACTION = "cn.localledger.app.BACKUP_REMINDER"
        private const val TAG = "backup-reminder"
        const val REQUEST = 4541
        private val DAYS = intArrayOf(1, 3, 7, 14, 30)
        private val DAY = TimeUnit.DAYS.toMillis(1)

        private fun preferences(context: Context): SharedPreferences {
            return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }

        private fun validDays(value: Int): Int {
            for (days in DAYS) if (days == value) return days
            return 7
        }

        private fun alarm(context: Context): PendingIntent {
            val intent = Intent(context, BackupReminders::class.java).setAction(ACTION)
            return PendingIntent.getBroadcast(
                context,
                REQUEST,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun cancel(context: Context) {
            val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            manager?.cancel(alarm(context))
            val notifications = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            notifications?.cancel(TAG, REQUEST)
        }

        private fun baseline(prefs: SharedPreferences, now: Long): Long {
            var value = prefs.getLong("baseline", 0)
            if (value <= 0) value = prefs.getLong("last_success", 0)
            if (value <= 0) value = prefs.getLong("enabled_at", 0)
            if (value <= 0 || value > now) value = now
            if (prefs.getLong("baseline", 0) != value) {
                // Reschedule after clock changes without erasing the historical successful-backup timestamp.
                prefs.edit().putLong("baseline", value).apply()
            }
            return value
        }

        /** Call at app startup and after boot, clock changes, or package replacement. */
        @JvmStatic
        @Synchronized
        fun schedule(context: Context) {
            try {
                val prefs = preferences(context)
                if (!prefs.getBoolean("enabled", false)) {
                    cancel(context)
                    return
                }
                val now = System.currentTimeMillis()
                val interval = validDays(prefs.getInt("days", 7)) * DAY
                val baseline = baseline(prefs, now)
                var notified = prefs.getLong("last_notified", 0)
                var attempted = prefs.getLong("last_attempt", 0)
                if (notified > now || attempted > now) {
                    prefs.edit().putLong("last_notified", 0).putLong("last_attempt", 0).apply()
                    notified = 0
                    attempted = 0
                }
                var due = max(baseline + interval, if (notified > 0) notified + interval else 0)
                // A denied notification permission must not create a rapid rescheduling loop.
                if (due <= now && attempted > 0) due = max(due, attempted + DAY)
                due = max(due, now + TimeUnit.MINUTES.toMillis(1))
                val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                manager?.setWindow(AlarmManager.RTC_WAKEUP, due, TimeUnit.HOURS.toMillis(1), alarm(context))
            } catch (_: RuntimeException) {
                // Reminder scheduling failure does not change the outcome of a successful backup.
            }
        }

        /** Invoke only after the local backup's output stream has finished successfully. */
        @JvmStatic
        @Synchronized
        fun markSuccessful(context: Context) {
            try {
                val now = System.currentTimeMillis()
                preferences(context).edit()
                    .putLong("last_success", now)
                    .putLong("baseline", now)
                    .putLong("last_notified", 0)
                    .putLong("last_attempt", 0)
                    .apply()
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                manager?.cancel(TAG, REQUEST)
                schedule(context)
            } catch (_: RuntimeException) {
                // Never report an already completed backup as failed because its reminder could not reset.
            }
        }

        @JvmStatic
        fun lastBackupText(context: Context): String {
            val success = preferences(context).getLong("last_success", 0)
            return if (success > 0) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(success))
            } else {
                "尚无成功备份记录"
            }
        }

        @JvmStatic
        fun intervalSummary(context: Context): String {
            val prefs = preferences(context)
            if (!prefs.getBoolean("enabled", false)) return "未开启提醒（按天本地通知）"
            val days = validDays(prefs.getInt("days", 7))
            return "已开启 · 每 $days 天提醒（上次：${lastBackupText(context)}）"
        }

        @JvmStatic
        fun show(activity: Activity) {
            show(activity, null)
        }

        @JvmStatic
        fun show(activity: Activity, @Suppress("UNUSED_PARAMETER") onChanged: Runnable?) {
            SettingsDetailActivity.start(activity, SettingsDetailActivity.SCREEN_BACKUP_REMINDERS)
        }

        @JvmStatic
        fun renderPage(activity: Activity, ui: SettingsUi, body: LinearLayout) {
            val prefs = preferences(activity)
            var selected = 0
            val days = validDays(prefs.getInt("days", 7))
            if (prefs.getBoolean("enabled", false)) {
                for (i in DAYS.indices) {
                    if (DAYS[i] == days) selected = i + 1
                }
            }
            val choice = intArrayOf(selected)
            val success = prefs.getLong("last_success", 0)
            val previous = if (success > 0) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(success))
            } else {
                "尚无成功备份记录"
            }

            body.addView(
                ui.infoCard(
                    R.drawable.setting_ref_ic_bell_outline,
                    "上次成功备份：$previous",
                    "达到所选间隔后通过系统通知提醒。系统省电或后台限制可能延迟提醒。此设置不会自动导出或发送数据。\n再次开启时从上次成功备份计算；尚无成功记录则从开启时计算。"
                )
            )

            body.addView(ui.sectionTitle("提醒周期"))
            val labels = arrayOf("关闭", "每 1 天", "每 3 天", "每 7 天", "每 14 天", "每 30 天")
            body.addView(ui.radioGroup(labels, null, selected, choice))

            ui.gap(body, 20)
            body.addView(
                ui.primaryButton("保存") {
                    try {
                        val enabled = choice[0] > 0
                        val wasEnabled = prefs.getBoolean("enabled", false)
                        val edit = prefs.edit().putBoolean("enabled", enabled)
                        if (enabled) edit.putInt("days", DAYS[choice[0] - 1])
                        if (enabled && !wasEnabled) {
                            val now = System.currentTimeMillis()
                            val lastSuccess = prefs.getLong("last_success", 0)
                            edit.putLong("enabled_at", now)
                                .putLong("last_attempt", 0)
                                .putLong("last_notified", 0)
                                .putLong("baseline", if (lastSuccess > 0) min(lastSuccess, now) else now)
                        }
                        edit.apply()
                        schedule(activity)
                        if (enabled &&
                            Build.VERSION.SDK_INT >= 33 &&
                            ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST)
                            return@primaryButton
                        }
                        if (enabled && !NotificationManagerCompat.from(activity).areNotificationsEnabled()) {
                            Toast.makeText(activity, "请在系统设置中允许通知，否则无法收到备份提醒", Toast.LENGTH_LONG).show()
                        }
                        activity.finish()
                    } catch (_: RuntimeException) {
                        Toast.makeText(activity, "提醒设置未完成，请重试", Toast.LENGTH_LONG).show()
                    }
                },
                LinearLayout.LayoutParams(-1, -2)
            )
        }

        @JvmStatic
        fun onPermissionResult(activity: Activity, request: Int, results: IntArray) {
            if (request != REQUEST) return
            val granted = results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED
            if (!granted || !NotificationManagerCompat.from(activity).areNotificationsEnabled()) {
                Toast.makeText(activity, "请在系统设置中允许通知，否则无法收到备份提醒", Toast.LENGTH_LONG).show()
            }
        }

        private fun notifyReminder(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return false
            }
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "备份提醒", NotificationManager.IMPORTANCE_DEFAULT))
            val channel = manager.getNotificationChannel(CHANNEL)
            if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) return false
            val open = Intent(context, BackupExportActivity::class.java)
                .putExtra(BackupExportActivity.EXTRA_TAB, BackupExportActivity.TAB_BACKUP)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val action = PendingIntent.getActivity(
                context,
                REQUEST,
                open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            manager.notify(
                TAG,
                REQUEST,
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_save)
                    .setContentTitle("该备份账本了")
                    .setContentText("点击打开备份与导入导出，选择本地导出备份。")
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setContentIntent(action)
                    .setAutoCancel(true)
                    .build()
            )
            return true
        }
    }
}
