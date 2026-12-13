package cn.localledger.app

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/** Persisted, inexact background jobs. Occurrence IDs remain the database duplicate guard. */
class RecurringRunner : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val action = intent.action
        if (Intent.ACTION_BOOT_COMPLETED == action ||
            Intent.ACTION_MY_PACKAGE_REPLACED == action ||
            Intent.ACTION_TIME_CHANGED == action ||
            Intent.ACTION_TIMEZONE_CHANGED == action
        ) {
            val jobs = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            jobs?.schedule(
                JobInfo.Builder(JOB, ComponentName(context, RecurringJobService::class.java))
                    .setMinimumLatency(1000)
                    .setOverrideDeadline(60 * 60 * 1000L)
                    .setPersisted(true)
                    .build()
            )
        }
    }

    companion object {
        private const val JOB = 4551
        private val WORK: ExecutorService = Executors.newSingleThreadExecutor()
        private val RUNNING = AtomicBoolean()

        @JvmStatic
        fun start(context: Context, changed: Runnable?) {
            submit(context, changed, null)
        }

        @JvmStatic
        fun runJob(context: Context, complete: Runnable?) {
            submit(context, null, complete)
        }

        private fun submit(context: Context, changed: Runnable?, complete: Runnable?) {
            val app = context.applicationContext
            if (!RUNNING.compareAndSet(false, true)) {
                if (complete != null) {
                    Handler(Looper.getMainLooper()).post(complete)
                }
                return
            }
            WORK.execute {
                try {
                    val count = RecurringStore.processDue(app) + CreditInstallmentStore.processDue(app)
                    if (count > 0) {
                        CreditDueReminders.requestCheck(app)
                        try {
                            LedgerWidgets.refreshAll(app)
                        } catch (_: Exception) {
                        }
                        if (changed != null) {
                            Handler(Looper.getMainLooper()).post(changed)
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    RUNNING.set(false)
                    if (complete != null) {
                        Handler(Looper.getMainLooper()).post {
                            try {
                                complete.run()
                            } finally {
                                schedule(app)
                            }
                        }
                    } else {
                        schedule(app)
                    }
                }
            }
        }

        @JvmStatic
        fun schedule(context: Context) {
            try {
                val now = System.currentTimeMillis()
                var next = Long.MAX_VALUE
                val ledger = Ledger(context)
                try {
                    val db = ledger.writableDatabase
                    for (task in RecurringStore.list(db)) {
                        if (task.automatic && !task.paused && !task.ended) {
                            try {
                                var due = RecurringStore.due(task)
                                if (task.lastError.isNotEmpty() && due <= now) {
                                    due = now + 6 * 60 * 60 * 1000L
                                }
                                next = min(next, max(due, now + 60000))
                            } catch (_: Exception) {
                            }
                        }
                    }
                    val installment = CreditInstallmentStore.nextDue(db)
                    if (installment != Long.MAX_VALUE) {
                        next = min(next, max(installment, now + 60000))
                    }
                } finally {
                    ledger.close()
                }
                val jobs = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
                if (next == Long.MAX_VALUE) {
                    jobs.cancel(JOB)
                } else {
                    val delay = next - now
                    jobs.schedule(
                        JobInfo.Builder(JOB, ComponentName(context, RecurringJobService::class.java))
                            .setMinimumLatency(delay)
                            .setOverrideDeadline(delay + 60 * 60 * 1000L)
                            .setPersisted(true)
                            .build()
                    )
                }
            } catch (_: Exception) {
            }
        }
    }
}
