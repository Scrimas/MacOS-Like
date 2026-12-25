// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.scrimas.macoslike

import android.app.Activity
import android.os.Bundle
import android.text.Html
import android.text.method.LinkMovementMethod
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import java.net.UnknownHostException
import kotlin.concurrent.thread

class UpdateActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.update)
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        findViewById<TextView>(R.id.notes).movementMethod = LinkMovementMethod.getInstance()
        Update.changed = { runOnUiThread { show() } }
        // a download goes on while the page is closed
        if (Update.percent == null) check() else show()
    }

    private fun check() = work("Looking for a new version…", "Couldn't check") {
        Update.check(this)
        Update.show("")
    }

    private fun work(message: String, failure: String, job: () -> Unit) {
        Update.show(message, -1)
        thread {
            try {
                job()
            } catch (e: Exception) {
                Log.e(TAG, failure, e)
                Update.show("$failure: ${if (e is UnknownHostException) "no internet connection" else e.message}")
            }
        }
    }

    private fun show() {
        val version = Update.available(this)
        val release = Update.release
        findViewById<TextView>(R.id.version).text = "You have version ${Update.installed(this)}"
        findViewById<TextView>(R.id.headline).text = when {
            release == null -> ""
            version != null -> "Version $version is available"
            else -> "This is the newest version"
        }
        findViewById<TextView>(R.id.notes).text =
            Html.fromHtml(release?.notes.orEmpty(), Html.FROM_HTML_SEPARATOR_LINE_BREAK_LIST_ITEM).trim()
        findViewById<TextView>(R.id.status).text = Update.status
        val percent = Update.percent
        findViewById<ProgressBar>(R.id.progress).apply {
            visibility = if (percent == null) View.INVISIBLE else View.VISIBLE
            isIndeterminate = percent == -1
            progress = percent ?: 0
        }
        findViewById<Button>(R.id.button).apply {
            val update = release != null && version != null
            text = if (update) "Update" else "Check again"
            isEnabled = percent == null
            alpha = if (isEnabled) 1f else 0.4f
            setOnClickListener {
                if (update) work("Downloading…", "Couldn't update") { Update.install(applicationContext) } else check()
            }
        }
    }

    override fun onDestroy() {
        Update.changed = {}
        super.onDestroy()
    }
}
