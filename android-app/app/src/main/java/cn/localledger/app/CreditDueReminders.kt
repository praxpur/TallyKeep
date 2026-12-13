package cn.localledger.app

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Opt-in reminders for reconciled account-local statements; never claims bank-live amounts. */
object CreditDueReminders {
    private const val JOB = 4553
    private const val REQUEST = 4554
    private const val CHANNEL = "credit_due_reminders"
    private val WORK = Executors.newSingleThreadExecutor()

    @JvmStatic
    fun ensure(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS credit_due_reminders(account_id TEXT PRIMARY KEY,enabled INTEGER NOT NULL DEFAULT 0,lead_days INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS credit_due_notifications(account_id TEXT NOT NULL,bucket_id TEXT NOT NULL,due_date TEXT NOT NULL,stage TEXT NOT NULL,sent_at INTEGER NOT NULL,PRIMARY KEY(account_id,bucket_id,due_date,stage))"
        )
    }

    private fun lead(value: Int): Boolean = value == 0 || value == 3 || value == 7

    @JvmStatic
    fun deleteForAccount(db: SQLiteDatabase, id: String) {
        ensure(db)
        db.delete("credit_due_notifications", "account_id=?", arrayOf(id))
        db.delete("credit_due_reminders", "account_id=?", arrayOf(id))
    }

    @Throws(Exception::class)
    private fun requireCredit(db: SQLiteDatabase, id: String) {
        val profile = AccountProfiles.read(db, id)
        if (profile.optString("account_type") != "credit" || profile.optString("currency") != "CNY") {
            throw IllegalArgumentException("请先明确设置人民币信用账户")
        }
    }

    @JvmStatic
    fun show(a: Activity, id: String, changed: Runnable) {
        var selected = 0
        try {
            val ledger = Ledger(a)
            try {
                val db = ledger.writableDatabase
                ensure(db)
                requireCredit(db, id)
                db.rawQuery("SELECT enabled,lead_days FROM credit_due_reminders WHERE account_id=?", arrayOf(id)).use { c ->
                    if (c.moveToFirst() && c.getInt(0) == 1) {
                        selected = when (c.getInt(1)) {
                            3 -> 2
                            7 -> 3
                            else -> 1
                        }
                    }
                }
            } finally {
                ledger.close()
            }
        } catch (e: Exception) {
            Toast.makeText(a, e.message, Toast.LENGTH_LONG).show()
            return
        }

        val form = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * a.resources.displayMetrics.density).roundToInt()
            setPadding(pad, 0, pad, 0)
        }
        form.addView(TextView(a).apply {
            text = "只提醒账内已出账、仍有未还金额且还款日明确的账期。有待核对记录或开账前欠款日期不详时不通知。不是银行实时应还金额；系统省电可能延迟，错过的提前提醒不补发。关闭后清除本账户提醒。"
        })
        val options = RadioGroup(a)
        val ids = IntArray(4)
        val labels = arrayOf("关闭", "还款日当天", "提前3天及当天", "提前7天及当天")
        for (i in 0 until 4) {
            val button = RadioButton(a).apply {
                ids[i] = View.generateViewId()
                this.id = ids[i]
                text = labels[i]
            }
            options.addView(button)
        }
        options.check(ids[selected])
        form.addView(options)
        val scroll = ScrollView(a).apply { addView(form) }

        MaterialAlertDialogBuilder(a)
            .setTitle("信用还款提醒")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                var choice = 0
                val checkedId = options.checkedRadioButtonId
                for (i in 0 until 4) {
                    if (ids[i] == checkedId) choice = i
                }
                try {
                    val ledger = Ledger(a)
                    try {
                        val db = ledger.writableDatabase
                        ensure(db)
                        db.beginTransaction()
                        try {
                            requireCredit(db, id)
                            db.rawQuery("SELECT 1 FROM asset_accounts WHERE id=?", arrayOf(id)).use { c ->
                                if (!c.moveToFirst()) throw IllegalArgumentException("账户不存在或已回收")
                            }
                            val v = ContentValues().apply {
                                put("account_id", id)
                                put("enabled", if (choice == 0) 0 else 1)
                                put("lead_days", if (choice == 2) 3 else if (choice == 3) 7 else 0)
                            }
                            db.insertWithOnConflict("credit_due_reminders", null, v, SQLiteDatabase.CONFLICT_REPLACE)
                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                    } finally {
                        ledger.close()
                    }
                } catch (e: Exception) {
                    Toast.makeText(a, "保存失败：${e.message}", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                requestCheck(a)
                try {
                    changed.run()
                } catch (_: Exception) {
                    Toast.makeText(a, "已保存，页面刷新失败", Toast.LENGTH_LONG).show()
                }
                if (choice > 0 && Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(a, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST)
                }
            }
            .show()
    }

    @JvmStatic
    fun requestCheck(context: Context) {
        val app = context.applicationContext
        WORK.execute {
            check(app)
            scheduleLater(app)
        }
    }

    @JvmStatic
    fun schedule(context: Context) {
        arrange(context, 60_000L)
    }

    private fun scheduleLater(context: Context) {
        arrange(context, 6 * 60 * 60 * 1000L)
    }

    private fun arrange(context: Context, delay: Long) {
        try {
            var enabled: Boolean
            val ledger = Ledger(context)
            try {
                val db = ledger.writableDatabase
                ensure(db)
                enabled = db.rawQuery("SELECT 1 FROM credit_due_reminders WHERE enabled=1 LIMIT 1", null).use { c ->
                    c.moveToFirst()
                }
                if (!enabled) {
                    AnnualFeeStore.ensure(db)
                    enabled = AnnualFeeStore.remindersEnabled(db)
                }
            } finally {
                ledger.close()
            }
            val jobs = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            if (!enabled) {
                jobs.cancel(JOB)
            } else {
                jobs.schedule(
                    JobInfo.Builder(JOB, ComponentName(context, Service::class.java))
                        .setMinimumLatency(delay)
                        .setOverrideDeadline(delay + 60 * 60 * 1000L)
                        .setPersisted(true)
                        .build()
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun tag(account: String, bucket: String): String = "credit-due:$account:$bucket"

    private fun cancelKnown(
        db: SQLiteDatabase,
        manager: NotificationManager?,
        account: String,
        keep: Set<String>
    ) {
        if (manager == null) return
        db.rawQuery("SELECT DISTINCT bucket_id FROM credit_due_notifications WHERE account_id=?", arrayOf(account)).use { c ->
            while (c.moveToNext()) {
                if (!keep.contains(c.getString(0))) {
                    manager.cancel(tag(account, c.getString(0)), REQUEST)
                }
            }
        }
    }

    @JvmStatic
    @Synchronized
    fun check(context: Context) {
        try {
            val ledger = Ledger(context)
            try {
                val db = ledger.writableDatabase
                ensure(db)
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val globallyKept = HashSet<String>()
                val accounts = ArrayList<String>()
                db.rawQuery("SELECT account_id FROM credit_due_reminders", null).use { c ->
                    while (c.moveToNext()) {
                        accounts.add(c.getString(0))
                    }
                }
                for (account in accounts) {
                    val keep = HashSet<String>()
                    try {
                        db.beginTransaction()
                        var reminderEnabled = 0
                        var leadDays = 0
                        val found = db.rawQuery(
                            "SELECT enabled,lead_days FROM credit_due_reminders WHERE account_id=?",
                            arrayOf(account)
                        ).use { current ->
                            if (current.moveToFirst()) {
                                reminderEnabled = current.getInt(0)
                                leadDays = current.getInt(1)
                                true
                            } else {
                                false
                            }
                        }
                        if (!found || reminderEnabled != 1) continue
                        requireCredit(db, account)
                        val state = CreditLedgerView.load(db, account)
                        val result = state.result
                        val policy = state.policy
                        if (result == null || policy == null || state.pending.isNotEmpty()) continue
                        val zone = ZoneId.of(policy.getString("zone"))
                        val today = LocalDate.now(zone)
                        for (bucket in result.buckets) {
                            val repaymentDate = bucket.repaymentDate
                            if (!bucket.closed || bucket.remaining.signum() <= 0 || repaymentDate == null) continue
                            keep.add(bucket.id)
                            globallyKept.add(tag(account, bucket.id))
                            if (manager != null) {
                                for (active in manager.activeNotifications) {
                                    if (tag(account, bucket.id) == active.tag) {
                                        deliver(context, manager, account, bucket, repaymentDate.toString(), "refresh")
                                        break
                                    }
                                }
                            }
                            val stage = CreditReminderDates.stage(repaymentDate, today, leadDays) ?: continue
                            val due = repaymentDate.toString()
                            val sent = db.rawQuery(
                                "SELECT 1 FROM credit_due_notifications WHERE account_id=? AND bucket_id=? AND due_date=? AND stage=?",
                                arrayOf(account, bucket.id, due, stage)
                            ).use { c -> c.moveToFirst() }
                            if (sent) continue
                            if (deliver(context, manager, account, bucket, due, stage)) {
                                val row = ContentValues().apply {
                                    put("account_id", account)
                                    put("bucket_id", bucket.id)
                                    put("due_date", due)
                                    put("stage", stage)
                                    put("sent_at", System.currentTimeMillis())
                                }
                                db.insertWithOnConflict("credit_due_notifications", null, row, SQLiteDatabase.CONFLICT_IGNORE)
                            }
                        }
                        db.setTransactionSuccessful()
                    } catch (_: Exception) {
                    } finally {
                        if (db.inTransaction()) db.endTransaction()
                        cancelKnown(db, manager, account, keep)
                    }
                }
                if (manager != null) {
                    for (active in manager.activeNotifications) {
                        val activeTag = active.tag
                        if (activeTag != null && activeTag.startsWith("credit-due:") && !globallyKept.contains(activeTag)) {
                            manager.cancel(activeTag, REQUEST)
                        }
                    }
                }
            } finally {
                ledger.close()
            }
        } catch (_: Exception) {
        }
        try {
            AnnualFeeStore.checkReminders(context)
        } catch (_: Exception) {
        }
    }

    private fun deliver(
        context: Context,
        manager: NotificationManager?,
        account: String,
        bucket: CreditStatementEngine.Bucket,
        due: String,
        stage: String
    ): Boolean {
        if (manager == null) return false
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        if (!manager.areNotificationsEnabled()) return false
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "信用账内还款提醒", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val channel = manager.getNotificationChannel(CHANNEL)
        if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) return false

        val open = Intent(context, CreditStatementsActivity::class.java)
            .putExtra("account_id", account)
            .setData(Uri.parse("localledger://credit/${Uri.encode(account)}"))
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val click = PendingIntent.getActivity(
            context,
            REQUEST,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val content = "账内本期尚未还 ¥${bucket.remaining.setScale(2).toPlainString()}，约定还款日 $due。请以银行账单核对。"
        val title = when (stage) {
            "refresh" -> "账内还款提醒"
            "due" -> "今天是账内约定还款日"
            else -> "账内约定还款日将至"
        }
        manager.notify(
            tag(account, bucket.id),
            REQUEST,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setOnlyAlertOnce(stage == "refresh")
                .setContentText(content)
                .setStyle(NotificationCompat.BigTextStyle().bigText(content))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(click)
                .setAutoCancel(true)
                .build()
        )
        return true
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun writeBackup(db: SQLiteDatabase, root: JSONObject) {
        ensure(db)
        val rows = JSONArray()
        db.rawQuery("SELECT account_id,enabled,lead_days FROM credit_due_reminders ORDER BY account_id", null).use { c ->
            while (c.moveToNext()) {
                rows.put(
                    JSONObject()
                        .put("account_id", c.getString(0))
                        .put("enabled", c.getInt(1))
                        .put("lead_days", c.getInt(2))
                )
            }
        }
        root.put("credit_due_reminders", rows)
    }

    @JvmStatic
    @Throws(JSONException::class)
    fun readBackup(db: SQLiteDatabase, root: JSONObject, newAccounts: Set<String>?) {
        if (!db.inTransaction()) throw IllegalStateException("还款提醒导入必须在事务中执行")
        if (!root.has("credit_due_reminders")) return
        if (root.opt("credit_due_reminders") !is JSONArray) throw JSONException("还款提醒备份格式无效")
        try {
            val seen = HashSet<String>()
            val rows = root.getJSONArray("credit_due_reminders")
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val id = row.getString("account_id")
                val flag = row.getInt("enabled")
                val days = row.getInt("lead_days")
                if (!seen.add(id) || (flag != 0 && flag != 1) || !lead(days)) {
                    throw IllegalArgumentException("还款提醒配置无效")
                }
                requireCredit(db, id)
                val matched = db.rawQuery("SELECT lead_days FROM credit_due_reminders WHERE account_id=?", arrayOf(id)).use { c ->
                    if (c.moveToFirst()) {
                        if (c.getInt(0) != days) throw IllegalArgumentException("已有不同还款提醒配置")
                        true
                    } else {
                        false
                    }
                }
                if (matched) continue
                if (newAccounts == null || !newAccounts.contains(id)) {
                    throw IllegalArgumentException("不能自动为已有账户合并还款提醒")
                }
                val v = ContentValues().apply {
                    put("account_id", id)
                    put("enabled", 0)
                    put("lead_days", days)
                }
                db.insertOrThrow("credit_due_reminders", null, v)
            }
        } catch (e: JSONException) {
            throw e
        } catch (e: Exception) {
            throw JSONException("还款提醒导入失败：${e.message}")
        }
    }

    class Service : JobService() {
        private var generation: Long = 0

        override fun onStartJob(params: JobParameters): Boolean {
            val current = ++generation
            val app = applicationContext
            WORK.execute {
                check(app)
                Handler(Looper.getMainLooper()).post {
                    if (generation == current) jobFinished(params, false)
                    scheduleLater(app)
                }
            }
            return true
        }

        override fun onStopJob(params: JobParameters): Boolean {
            generation++
            return true
        }
    }
}
