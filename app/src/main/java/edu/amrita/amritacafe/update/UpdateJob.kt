package edu.amrita.amritacafe.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Log

/** Lets Android wake the app a few times a day to update itself, even when it is closed. */
class UpdateJob : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        AutoUpdater.runInBackground(applicationContext) { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val JOB_ID = 80123
        private const val INTERVAL = 3 * 60 * 60 * 1000L

        fun schedule(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return // Silent updates need Android 12.
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            if (scheduler.getPendingJob(JOB_ID) != null) return
            try {
                scheduler.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(context, UpdateJob::class.java))
                        .setPeriodic(INTERVAL)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true)
                        .build()
                )
            } catch (e: Exception) {
                Log.w("UpdateJob", "Could not schedule background updates: $e")
            }
        }
    }
}
