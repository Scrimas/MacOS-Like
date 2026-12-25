// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.scrimas.macoslike

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/** The phones whose home screen takes icon packs. [setting] holds the one in use, [value] if it is ours. */
enum class Phone(
    val setting: String, private val value: String, val pick: String, val open: String, val how: String
) {
    /** Its home screen only takes them from Theme Park, which adds a date to the setting for each new app. */
    SAMSUNG(
        "current_sec_appicon_theme_package", THEME_PARK, "Pick it in Theme Park", "Open Theme Park",
        "Icon → Create new → Icon → Iconpack → MacOS-Like Dark, then save and apply"
    ),

    /** OnePlus, OPPO and realme share one home screen. No app may open its icon settings. */
    OPLUS(
        "icon_pack_name", Pack.NAME, "Pick it on your home screen", "Go to the home screen",
        "Hold an empty spot → Icons → MacOS-Like Dark"
    );

    fun picked(context: Context) = try {
        Settings.System.getString(context.contentResolver, setting).orEmpty().startsWith(value)
    } catch (_: SecurityException) {
        true // Android hides some settings from apps: trust the user
    }

    fun openPicker(context: Context) = context.startActivity(
        when (this) {
            SAMSUNG -> context.packageManager.getLaunchIntentForPackage(THEME_PARK)
                ?: Intent(Intent.ACTION_VIEW, Uri.parse("samsungapps://ProductDetail/$THEME_PARK"))
            OPLUS -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )

    companion object {
        val current = when (Build.MANUFACTURER.lowercase()) {
            "samsung" -> SAMSUNG
            "oneplus", "oppo", "realme" -> OPLUS
            else -> null
        }
    }
}

const val THEME_PARK = "com.samsung.android.themedesigner"
