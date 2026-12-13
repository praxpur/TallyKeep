package cn.localledger.app

import android.app.job.JobParameters
import android.app.job.JobService

class RecurringJobService : JobService() {
    private var generation: Long = 0

    override fun onStartJob(params: JobParameters): Boolean {
        val current = ++generation
        RecurringRunner.runJob(this) {
            if (generation == current) {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        generation++
        return true
    }
}
