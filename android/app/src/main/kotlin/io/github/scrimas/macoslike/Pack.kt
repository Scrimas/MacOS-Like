// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.scrimas.macoslike

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import com.android.apksig.ApkSigner
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.reandroid.apk.ApkModule
import com.reandroid.archive.ByteInputSource
import com.reandroid.archive.FileInputSource
import java.io.File
import java.text.DateFormat
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** The icon pack the home screen reads: build.sh's (assets/pack.apk) plus a tile for every other app. */
object Pack {
    const val NAME = "io.github.scrimas.macoslike.dark"
    private const val KEY = "pack"
    private const val FILTER = "assets/appfilter.xml"
    private const val ICONS = "icons"

    /** Released when an installation is over. */
    val answered = Semaphore(0)

    /**
     * Installs a pack that covers every app, unless the installed one does. [redraw] remakes it all;
     * without [install] the icons are only drawn, for a later call.
     * One call at a time, until the pack is in: the next one would not see it and install it again.
     */
    @Synchronized
    fun refresh(context: Context, redraw: Boolean, install: Boolean) {
        val all = redraw || isOutdated(context)
        if (all) File(context.filesDir, ICONS).deleteRecursively()
        update(context, all, install)
    }

    /**
     * Whether the app was updated after the pack, and may draw other icons now. Android has a
     * signal for that, but it can lose it: it stops the app once more at the end of the update.
     */
    private fun isOutdated(context: Context): Boolean {
        fun updated(name: String) = context.packageManager.getPackageInfo(name, 0).lastUpdateTime
        return isInstalled(context) && updated(NAME) < updated(context.packageName)
    }

    private fun update(context: Context, redraw: Boolean, install: Boolean) {
        val pm = context.packageManager
        val base = File(context.cacheDir, "base.apk")
        context.assets.open("pack.apk").use { from -> base.outputStream().use { from.copyTo(it) } }
        val pack = ApkModule.loadApkFile(base)
        val filter = pack.getInputSource(FILTER).openStream().reader().readText()
        val covered = packagesIn(filter)
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
            .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
            .distinctBy { it.packageName }
            .filter { it.packageName !in covered }
        val installed = try {
            packagesIn(pm.getResourcesForApplication(NAME).assets.open("appfilter.xml").reader().readText())
        } catch (_: PackageManager.NameNotFoundException) {
            emptySet()
        }
        val wanted = if (redraw) apps else apps.filter { it.packageName !in installed }
        if (wanted.isEmpty() && !redraw) return

        val icons = File(context.filesDir, ICONS).apply { mkdirs() }
        val missing = apps.filter { !File(icons, "${it.packageName}.png").exists() }
        val failed = missing.filterIndexed { i, app ->
            val label = pm.getApplicationLabel(pm.getApplicationInfo(app.packageName, 0))
            Status.working("Drawing $label, ${i + 1} of ${missing.size}", 100 * i / missing.size)
            !draw(context, app, icons)
        }
        if (failed.isNotEmpty()) Log.e(TAG, "not drawn: $failed")
        val drawn = (wanted - failed).map { it.packageName }
        if (!install) return Status.done(context, "Your icons are ready to install")
        if (drawn.isEmpty() && !redraw) {
            return Status.done(context, if (failed.size == apps.size) "None of the icons could be drawn" else "Up to date")
        }

        if (installed.isNotEmpty()) {
            // Android asks the user before a second update within 30 s; the
            // apps installed in the meantime join this one
            val wait = pm.getPackageInfo(NAME, 0).lastUpdateTime + 31_000 - System.currentTimeMillis()
            if (wait > 0) {
                for (left in wait / 1000 + 1 downTo 1) {
                    Status.working("Drawn. Applying in $left s (Android's limit)")
                    Thread.sleep(1000)
                }
                return update(context, redraw, install)
            }
        }

        val table = pack.tableBlock.pickOne()
        val names = table.getOrCreate("", "array", "icon_pack").resValueMapArray
        val items = (apps - failed).joinToString("") { app ->
            val name = app.packageName.lowercase().replace('.', '_')
            val path = "res/drawable-nodpi-v4/$name.png"
            pack.add(FileInputSource(File(icons, "${app.packageName}.png"), path))
            table.getOrCreate("-nodpi-v4", "drawable", name).setValueAsString(path)
            names.createNext().apply { setArrayIndex() }.setValueAsString(name)
            "  <item component=\"ComponentInfo{${app.packageName}/${app.className}}\" drawable=\"$name\"/>\n"
        }
        pack.add(ByteInputSource(filter.replace("</resources>", "$items</resources>").encodeToByteArray(), FILTER))
        // OnePlus, OPPO and realme only read a pack again when this changes
        pack.androidManifest.versionCode = (System.currentTimeMillis() / 1000).toInt()
        pack.refreshTable()
        pack.refreshManifest()
        val unsigned = File(context.cacheDir, "unsigned.apk")
        pack.writeApk(unsigned)
        Status.working("Installing your icons…")
        install(context, sign(context, unsigned), drawn)
    }

    /** The app that installed the pack, "" for one that is gone, null without a pack. */
    private fun installer(context: Context) = try {
        context.packageManager.getInstallSourceInfo(NAME).installingPackageName.orEmpty()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    fun isInstalled(context: Context) = installer(context) == context.packageName

    /** Reinstalling the app loses the key it signs with, so it can't update the pack it made before. */
    fun isForeign(context: Context) = installer(context) != null && !isInstalled(context)

    private fun packagesIn(filter: String) =
        Regex("""ComponentInfo\{([^/]+)/""").findAll(filter).map { it.groupValues[1] }.toSet()

    private fun draw(context: Context, app: ComponentName, icons: File): Boolean = try {
        val art = File(context.cacheDir, "art").apply { deleteRecursively(); mkdirs() }
        IconDump.dump(context.packageManager, app.flattenToString(), art.path)
        if (!Python.isStarted()) Python.start(AndroidPlatform(context))
        val tiles = Python.getInstance().getModule("tiles")
        tiles.put("OUT", icons.path)
        val mode = when (app.packageName) {
            // its white page would pass for a drawing, and get a dark tile around it
            "com.samsung.android.calendar" -> "dark"
            // the middle of its pin is a hole, not a white dot
            "com.google.android.apps.maps" -> "holes"
            else -> ""
        }
        tiles.callAttr("make", "${app.packageName}\t$art/${app.packageName}\t$mode")
        true
    } catch (e: Exception) {
        Log.e(TAG, "drawing ${app.packageName}", e)
        false
    }

    private fun sign(context: Context, unsigned: File): File {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(KEY)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(
                    KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_SIGN)
                        .setDigests(KeyProperties.DIGEST_SHA256).build()
                )
            }.generateKeyPair()
        }
        val signer = ApkSigner.SignerConfig.Builder(
            KEY, store.getKey(KEY, null) as PrivateKey, listOf(store.getCertificate(KEY) as X509Certificate)
        ).build()
        val signed = File(context.cacheDir, "pack.apk")
        ApkSigner.Builder(listOf(signer)).setV1SigningEnabled(false)
            .setInputApk(unsigned).setOutputApk(signed).build().sign()
        return signed
    }

    private fun install(context: Context, apk: File, drawn: List<String>) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(NAME)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val result = Intent(context, Installed::class.java).putExtra(Installed.DRAWN, drawn.toTypedArray())
        installer.openSession(installer.createSession(params)).use { session ->
            session.openWrite("pack", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            answered.drainPermits()
            session.commit(
                PendingIntent.getBroadcast(
                    context, 0, result, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                ).intentSender
            )
        }
        // not for ever: the user can leave Android's question open
        answered.tryAcquire(5, TimeUnit.MINUTES)
    }
}

/** Told how the pack's installation went. */
class Installed : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) Pack.answered.release()
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Status.working("Android asks you to confirm the icon pack")
                context.startActivity(
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            PackageInstaller.STATUS_SUCCESS -> {
                val drawn = intent.getStringArrayExtra(DRAWN)!!
                Log.i(TAG, "in the pack: ${drawn.joinToString()}")
                if (Phone.current!!.picked(context)) when (Phone.current) {
                    Phone.SAMSUNG -> drawn.forEach { askThemePark(context, it) }
                    else -> askUser(context, drawn.size)
                }
                val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date())
                val count = if (drawn.size == 1) "1 icon updated" else "${drawn.size} icons updated"
                Status.done(context, "✓ $count · $time")
            }
            else -> Status.done(context, "Icons not installed: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }

    /** What Samsung sends Theme Park for a new app; it then looks it up in the pack again. */
    private fun askThemePark(context: Context, app: String) = context.sendBroadcast(
        Intent("$THEME_PARK.pending_intent")
            .setClassName(THEME_PARK, "$THEME_PARK.MyReceiver")
            .setData(Uri.parse("package:$app"))
            .putExtra("action_origin", Intent.ACTION_PACKAGE_ADDED)
    )

    /** The other phones keep the icons they have until the pack is picked again. */
    private fun askUser(context: Context, count: Int) {
        toPick(context, true)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(DRAWN, "New icons", NotificationManager.IMPORTANCE_DEFAULT)
        )
        manager.notify(
            1, Notification.Builder(context, DRAWN)
                .setSmallIcon(R.drawable.done)
                .setContentTitle(if (count == 1) "1 new icon is ready" else "$count new icons are ready")
                .setContentText("Tap to apply")
                .setContentIntent(
                    PendingIntent.getActivity(
                        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                    )
                )
                .setAutoCancel(true)
                .build()
        )
    }

    companion object {
        const val DRAWN = "drawn"
    }
}
