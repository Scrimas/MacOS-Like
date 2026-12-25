// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.scrimas.macoslike

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView

const val TAG = "MacOS-Like"
private const val TO_PICK = "to-pick"

fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("status", Context.MODE_PRIVATE)

/** Whether the pack has icons that its phone only shows once it is picked again. */
fun toPick(context: Context, value: Boolean) = prefs(context).edit().putBoolean(TO_PICK, value).apply()

private class Step(
    val title: String, val detail: String, val done: Boolean, val optional: Boolean = false, val open: () -> Unit
)

class MainActivity : Activity() {
    /** Once the user has pressed the button, each step opens the next one. */
    private var running = false
    private val asked = mutableSetOf<String>()

    /** Whether the button is the one that redraws the icons. */
    private var redraws = false

    /** That settings page has no button to finish with: come back once it is allowed. */
    private val allowed = AppOpsManager.OnOpChangedListener { _, _ ->
        if (packageManager.canRequestPackageInstalls()) startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.main)
        findViewById<View>(R.id.updates).setOnClickListener {
            startActivity(Intent(this, UpdateActivity::class.java))
        }
        if (Phone.current == null) {
            findViewById<TextView>(R.id.intro).text =
                "This phone's home screen doesn't take icon packs.\nSamsung, OnePlus, OPPO and realme phones do."
            listOf(R.id.progress, R.id.button).forEach { findViewById<View>(it).visibility = View.GONE }
            return
        }
        Status.changed = {
            runOnUiThread { if (Status.doing == null && hasWindowFocus()) update() else showStatus() }
        }
        getSystemService(AppOpsManager::class.java)
            .startWatchingMode("android:request_install_packages", packageName, allowed)
        // The icons are drawn while the user goes through the permissions.
        // Android's question about the first pack would land on top of those.
        NewApps.checkNow(this, install = Pack.isInstalled(this))
        UpdateCheck.schedule(this)
    }

    override fun onResume() {
        super.onResume()
        findViewById<Button>(R.id.updates).text = Update.available(this)?.let { "● Version $it" } ?: "Updates"
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        if (focused && Phone.current != null) update()
    }

    @SuppressLint("BatteryLife")
    private fun steps(phone: Phone): List<Step> {
        val app = Uri.parse("package:$packageName")
        val steps = mutableListOf(
            Step("Allow it to install your icons", "Android asks this for every app that isn't a store",
                packageManager.canRequestPackageInstalls()) {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, app))
            },
            // Android delays the jobs of an app that is rarely opened
            Step("Let it run in the background", "So that it sees the apps you install",
                getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName), true) {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app))
            }
        )
        steps += Step("Let it notify you",
            if (phone == Phone.OPLUS) "About new icons and new versions" else "When there is a new version",
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED, true) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        if (Pack.isForeign(this)) steps += Step("Remove the old icon pack", "Another copy of this app made it",
            false) {
            startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${Pack.NAME}")))
        }
        steps += Step("Install your icons", "Drawn on your phone, from the apps you have", Pack.isInstalled(this)) {
            Pack.answered.release() // or it waits for a question that was left open
            NewApps.checkNow(this)
        }
        steps += Step(phone.pick, phone.how, phone.picked(this) && !prefs(this).getBoolean(TO_PICK, false)) {
            toPick(this, false)
            phone.openPicker(this)
            Toast.makeText(this, phone.how, Toast.LENGTH_LONG).show()
        }
        return steps
    }

    private fun update() {
        val phone = Phone.current!!
        val steps = steps(phone)
        val next = steps.firstOrNull { !it.done && !(it.optional && it.title in asked) }

        val list = findViewById<ViewGroup>(R.id.steps).apply { removeAllViews() }
        steps.forEachIndexed { i, step ->
            val row = layoutInflater.inflate(R.layout.step, list, false)
            row.alpha = if (step.done || step == next) 1f else 0.4f
            row.findViewById<TextView>(R.id.number).text = if (step.done) "" else "${i + 1}"
            row.findViewById<ImageView>(R.id.check).visibility = if (step.done) View.VISIBLE else View.GONE
            row.findViewById<TextView>(R.id.title).text = step.title
            row.findViewById<TextView>(R.id.detail).apply {
                text = step.detail
                visibility = if (step == next) View.VISIBLE else View.GONE
            }
            row.setOnClickListener { step.open() }
            list.addView(row)
        }

        showVideo(phone == Phone.SAMSUNG && next == steps.last())
        findViewById<Button>(R.id.button).apply {
            text = when (next) {
                null -> "Redraw all icons"
                steps.last() -> phone.open
                else -> if (running) "Continue" else "Set up"
            }
            setOnClickListener {
                running = true
                if (next == null) {
                    Status.working("Getting ready…")
                    NewApps.checkNow(context, redraw = true)
                } else open(next)
            }
        }
        redraws = next == null
        showStatus()
        // the last one is left to the user, who has to read it first
        if (running && next != null && next != steps.last() && next.title !in asked) open(next)
    }

    private fun showVideo(show: Boolean) {
        val frame = findViewById<View>(R.id.video_frame)
        if (show == (frame.visibility == View.VISIBLE)) return
        val video = findViewById<VideoView>(R.id.video)
        frame.visibility = if (show) View.VISIBLE else View.GONE
        video.visibility = frame.visibility // or it plays on inside the hidden frame
        if (!show) return
        val scroll = findViewById<ScrollView>(R.id.scroll)
        // a VideoView only learns the video's shape (1080 x 1240) once it is on screen
        frame.layoutParams.height = minOf(findViewById<View>(R.id.steps).width * 1240 / 1080, scroll.height)
        frame.layoutParams.width = frame.layoutParams.height * 1080 / 1240
        video.apply {
            setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE) // it is silent: leave the user's music on
            setOnPreparedListener {
                it.isLooping = true
                it.setScreenOnWhilePlaying(false)
                start() // here, so that it also plays again after a trip to Theme Park
            }
            setVideoURI(Uri.parse("android.resource://$packageName/${R.raw.theme_park}"))
        }
        // it is taller than the space left under the steps
        scroll.post { scroll.smoothScrollTo(0, frame.top) }
    }

    private fun showStatus() {
        val doing = Status.doing
        findViewById<TextView>(R.id.status).text = doing ?: Status.last(this)
        findViewById<ProgressBar>(R.id.progress).apply {
            visibility = if (doing == null) View.INVISIBLE else View.VISIBLE
            isIndeterminate = Status.percent < 0
            setProgress(Status.percent, true)
        }
        // during the setup it stays on, to bring back a question of Android's that was left
        findViewById<Button>(R.id.button).apply {
            isEnabled = !redraws || doing == null
            alpha = if (isEnabled) 1f else 0.4f
        }
    }

    private fun open(step: Step) {
        asked += step.title
        step.open()
    }

    override fun onDestroy() {
        Status.changed = {}
        getSystemService(AppOpsManager::class.java).stopWatchingMode(allowed)
        super.onDestroy()
    }
}
