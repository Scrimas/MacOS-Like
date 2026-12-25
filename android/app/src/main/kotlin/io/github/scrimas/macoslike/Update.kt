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
import android.content.pm.PackageInstaller
import android.util.Log
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val RELEASES = "https://api.github.com/repos/Scrimas/MacOS-Like/releases"
private const val TAG_PREFIX = "android-v" // the desktop theme may get releases there too
private const val NEWEST = "newest"

class Release(val version: String, val notes: String, val apk: String)

/** New versions of this app. What its page shows is kept here, to outlive the page. */
object Update {
    /** The newest one, once check() has asked for it. */
    @Volatile var release: Release? = null
        private set

    @Volatile var status = ""
        private set

    /** How much of it is downloaded, -1 while nobody can tell, null when there is nothing to wait for. */
    @Volatile var percent: Int? = null
        private set

    @Volatile var changed: () -> Unit = {}

    fun show(message: String, percent: Int? = null) {
        status = message
        this.percent = percent
        changed()
    }

    fun installed(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName!!

    /** The version to update to, as far as the last check knows. */
    fun available(context: Context) =
        prefs(context).getString(NEWEST, null)?.takeIf { isNewer(it, installed(context)) }

    private fun isNewer(version: String, than: String): Boolean {
        val (a, b) = listOf(version, than).map { it.split('.').map(String::toInt) }
        return a.zip(b) { x, y -> x - y }.firstOrNull { it != 0 }?.let { it > 0 } ?: (a.size > b.size)
    }

    private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 15_000
        setRequestProperty("User-Agent", "MacOS-Like") // the default one names the phone
        setRequestProperty("Accept", "application/vnd.github.html+json") // the notes as HTML
    }

    /** Asks GitHub. Whether there is a new version that no earlier check has seen. */
    fun check(context: Context): Boolean {
        val releases = JSONArray(connect(RELEASES).inputStream.reader().use { it.readText() })
        val newest = (0 until releases.length()).map(releases::getJSONObject)
            .first { it.getString("tag_name").startsWith(TAG_PREFIX) }
        val version = newest.getString("tag_name").removePrefix(TAG_PREFIX)
        val apk = newest.getJSONArray("assets").getJSONObject(0).getString("browser_download_url")
        release = Release(version, newest.getString("body_html"), apk)
        val seen = prefs(context).getString(NEWEST, null) == version
        prefs(context).edit().putString(NEWEST, version).apply()
        return !seen && available(context) != null
    }

    /** Android only accepts the file if it is signed with the key of this app. */
    fun install(context: Context) {
        val apk = File(context.cacheDir, "update.apk")
        val connection = connect(release!!.apk)
        connection.inputStream.use { from ->
            val size = connection.contentLengthLong
            apk.outputStream().use { to ->
                val buffer = ByteArray(1 shl 16)
                var done = 0L
                while (true) {
                    val read = from.read(buffer)
                    if (read < 0) break
                    to.write(buffer, 0, read)
                    done += read
                    val now = (100 * done / size).toInt()
                    if (now != percent) show("Downloading, $now %", now)
                }
            }
        }
        show("Installing. MacOS-Like closes when it is done.", -1)
        installApk(context, context.packageName, apk, Intent(context, UpdateInstalled::class.java))
        apk.delete()
    }
}

/** Asks for new versions once a day. */
class UpdateCheck : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            val failed = try {
                if (Update.check(this)) notify(
                    this, 2, "New versions", "MacOS-Like ${Update.release!!.version} is available",
                    "Tap to see what's new", UpdateActivity::class.java
                )
                false
            } catch (e: Exception) {
                Log.e(TAG, "update check", e)
                true
            }
            jobFinished(params, failed)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        private const val ID = 3 // after those of NewApps

        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            // scheduling it again would start the day over
            if (jobs.getPendingJob(ID) == null) jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, UpdateCheck::class.java))
                    .setPeriodic(TimeUnit.DAYS.toMillis(1))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build()
            )
        }
    }
}

/** Told how the update went. A successful one has already replaced the app that asked. */
class UpdateInstalled : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Update.show("")
                askToInstall(context, intent)
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> Update.show("Not installed: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }
}
