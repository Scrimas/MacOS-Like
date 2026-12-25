// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.scrimas.macoslike

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.provider.Settings
import android.util.Log
import kotlin.concurrent.thread

/**
 * Adds the new apps to the pack. Android doesn't wake apps for an installation
 * any more, but on a Samsung Theme Park then gives the new app a plain icon,
 * which rewrites a system setting, and a job can wait for a setting to change.
 * The other phones have no such sign, so there it looks every 15 minutes.
 */
class NewApps : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            try {
                Pack.refresh(this, params.extras.getBoolean(REDRAW), !params.extras.getBoolean(DRAW_ONLY))
            } catch (e: Exception) {
                Log.e(TAG, "refresh", e)
                Status.done(this, "Failed: $e")
            }
            Status.idle()
            // in place of jobFinished(), so that no change is missed in between
            if (params.jobId == WAIT || getSystemService(JobScheduler::class.java).getPendingJob(WAIT) == null) wait(this)
            if (params.jobId == CHECK) jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        // two jobs: Theme Park also reacts to an update of this app, and with one
        // the change it waits for would cancel the redraw asked at the same time
        private const val WAIT = 1
        private const val CHECK = 2
        private const val REDRAW = "redraw"
        private const val DRAW_ONLY = "draw-only"

        private fun job(context: Context, id: Int) = JobInfo.Builder(id, ComponentName(context, NewApps::class.java))

        private fun schedule(context: Context, job: JobInfo) =
            context.getSystemService(JobScheduler::class.java).schedule(job)

        private fun wait(context: Context) = schedule(
            context,
            job(context, WAIT).apply {
                if (Phone.current == Phone.SAMSUNG) {
                    addTriggerContentUri(
                        JobInfo.TriggerContentUri(Settings.System.getUriFor(Phone.SAMSUNG.setting), 0)
                    )
                    setTriggerContentUpdateDelay(0)
                    setTriggerContentMaxDelay(0)
                } else {
                    setMinimumLatency(15 * 60_000)
                }
            }.build()
        )

        fun checkNow(context: Context, redraw: Boolean = false, install: Boolean = true) = schedule(
            context,
            job(context, CHECK).setOverrideDeadline(0).setExtras(PersistableBundle().apply {
                putBoolean(REDRAW, redraw)
                putBoolean(DRAW_ONLY, !install)
            }).build()
        )
    }
}

/** Those jobs don't survive a reboot; an update may bring other icons. */
class Restart : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Phone.current == null) return
        NewApps.checkNow(context, install = Pack.isInstalled(context))
        UpdateCheck.schedule(context)
    }
}
