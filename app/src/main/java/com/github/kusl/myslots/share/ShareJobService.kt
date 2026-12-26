package com.github.kusl.myslots.share

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.github.kusl.myslots.MySlotsApp
import com.github.kusl.myslots.core.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class ShareJobService : JobService() {
    private val log = Logger("ShareJob")
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val container = (application as MySlotsApp).container
        work = container.scope.launch {
            val done = try {
                !container.settings.current().shareSpins || container.share.finishSending()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.w(e) { "Sending in the background failed" }
                false
            }
            log.i { if (done) "Nothing left to send" else "Spins still wait; the system tries again later" }
            jobFinished(params, !done)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        log.i { "The system stopped the job" }
        work?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 1
        private const val RETRY_MS = 10 * 60_000L

        fun schedule(context: Context) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, ShareJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(RETRY_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
            try {
                context.getSystemService(JobScheduler::class.java)?.schedule(job)
            } catch (e: RuntimeException) {
                Logger("ShareJob").w(e) { "The system refused the job; the next app start sends the rest" }
            }
        }
    }
}
