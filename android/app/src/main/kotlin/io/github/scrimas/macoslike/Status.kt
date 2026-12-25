// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.scrimas.macoslike

import android.content.Context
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
