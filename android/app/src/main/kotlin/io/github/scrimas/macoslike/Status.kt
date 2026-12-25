// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.scrimas.macoslike

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log

/** What the app shows of the work, which also runs while it is closed. */
object Status {
    /** The work in progress. Not saved: it must not outlive the process that does it. */
    @Volatile var doing: String? = null
        private set

    /** How much of it is done, -1 when nobody can tell. */
    @Volatile var percent = -1
        private set

    @Volatile var changed: () -> Unit = {}

    fun working(message: String, percent: Int = -1) {
        Log.i(TAG, message)
        this.percent = percent
        doing = message
        changed()
    }

    fun done(context: Context, message: String) {
        Log.i(TAG, message)
        prefs(context).edit().putString("status", message).apply()
        idle()
    }

    fun idle() {
        doing = null
        changed()
    }

    /** How the last work ended. */
    fun last(context: Context) = prefs(context).getString("status", "")
}

/** Tapping it opens [page]. [channel] is the name the user sees in Android's settings. */
fun notify(context: Context, id: Int, channel: String, title: String, text: String, page: Class<out Activity>) {
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel(channel, channel, NotificationManager.IMPORTANCE_DEFAULT))
    manager.notify(
        id, Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.done)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(
                PendingIntent.getActivity(context, 0, Intent(context, page), PendingIntent.FLAG_IMMUTABLE)
            )
            .setAutoCancel(true)
            .build()
    )
}
