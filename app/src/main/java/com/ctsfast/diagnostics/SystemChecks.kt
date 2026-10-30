// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.diagnostics

import android.Manifest
import android.app.ActivityManager
import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import com.ctsfast.entry.TriggerAccessibilityService
import com.ctsfast.trigger.TAG

const val GOOGLE_PACKAGE = "com.google.android.googlequicksearchbox"

/**
 * The Gemini app. A thin shell: the Gemini UI itself (the panel, Live) runs inside the Google app, which
 * is why both have to be in place and Google has to be the default assistant for the panel to open.
 */
const val GEMINI_PACKAGE = "com.google.android.apps.bard"

/** Default assistant as read from `Settings.Secure`. Raw values are null when unreadable or unset. */
class AssistantStatus(val assistant: String?, val voiceInteractionService: String?, val readable: Boolean) {
    /** true/false when at least one key could be read, null when neither was readable. */
    val isGoogle: Boolean?
        get() = if (!readable) null else
            assistant.orEmpty().startsWith("$GOOGLE_PACKAGE/") ||
                voiceInteractionService.orEmpty().startsWith("$GOOGLE_PACKAGE/")
}

class GoogleAppStatus(
    val installed: Boolean,
    val enabled: Boolean,
    val versionName: String?,
    val versionCode: Long,
    val lastUpdateTime: Long,
    /** FLAG_STOPPED: force-stopped or never launched since install. */
    val stopped: Boolean,
    val ignoringBatteryOptimizations: Boolean?,
    /** null when the system hides other apps' processes (the normal case for third-party apps). */
    val running: Boolean?,
)

/**
 * Whether a long press of the floating button can open the Gemini panel (see [SystemChecks.gemini]).
 * [problem] names the first thing to fix, phrased for a Toast or a status chip; null when all is in place.
 */
class GeminiStatus(
    val androidOk: Boolean,
    val geminiInstalled: Boolean,
    val geminiEnabled: Boolean,
    val geminiVersion: String?,
    val googleInstalled: Boolean,
    val googleEnabled: Boolean,
    /** null when the setting is unreadable: not held against the user. */
    val assistantIsGoogle: Boolean?,
) {
    val problem: String?
        get() = when {
            !androidOk -> "Gemini cần Android 10 trở lên"
            !geminiInstalled -> "Chưa cài app Gemini"
            !geminiEnabled -> "App Gemini đang bị tắt"
            !googleInstalled -> "Chưa cài Google app"
            !googleEnabled -> "Google app đang bị tắt"
            assistantIsGoogle == false -> "Chưa đặt Google (Gemini) làm trợ lý mặc định"
            else -> null
        }

    val ready: Boolean get() = problem == null
}

object SystemChecks {
    /**
     * Everything the Gemini panel needs: Android 10+ (Gemini's own floor), the Gemini app installed and
     * enabled, the Google app installed and enabled (it hosts the panel), and Google as the default
     * assistant (the panel is the assistant's session). Whether the assistant inside the Google app is
     * Gemini or the old Google Assistant is not readable from outside; the Settings hint covers that case.
     */
    fun gemini(context: Context): GeminiStatus {
        val pm = context.packageManager
        val gemini = try {
            pm.getPackageInfo(GEMINI_PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        val google = try {
            pm.getApplicationInfo(GOOGLE_PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        return GeminiStatus(
            androidOk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
            geminiInstalled = gemini != null,
            geminiEnabled = gemini?.applicationInfo?.enabled ?: false,
            geminiVersion = gemini?.versionName,
            googleInstalled = google != null,
            googleEnabled = google?.enabled ?: false,
            assistantIsGoogle = assistant(context).isGoogle,
        )
    }

    fun assistant(context: Context): AssistantStatus {
        val cr = context.contentResolver
        var readable = false
        fun read(key: String): String? = try {
            Settings.Secure.getString(cr, key).also { readable = true }
        } catch (e: SecurityException) {
            Log.w(TAG, "Settings.Secure '$key' not readable: ${e.message}")
            null
        }
        val assistant = read("assistant")
        val vis = read("voice_interaction_service")
        return AssistantStatus(assistant, vis, readable)
    }

    fun googleApp(context: Context): GoogleAppStatus {
        val pm = context.packageManager
        val info = try {
            pm.getPackageInfo(GOOGLE_PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return GoogleAppStatus(false, false, null, 0, 0, false, null, null)
        }
        val ai = info.applicationInfo
        return GoogleAppStatus(
            installed = true,
            enabled = ai?.enabled ?: false,
            versionName = info.versionName,
            versionCode = info.longVersionCode,
            lastUpdateTime = info.lastUpdateTime,
            stopped = ((ai?.flags ?: 0) and ApplicationInfo.FLAG_STOPPED) != 0,
            ignoringBatteryOptimizations = ignoringBatteryOptimizations(context, GOOGLE_PACKAGE),
            running = isRunning(context, GOOGLE_PACKAGE),
        )
    }

    fun ignoringBatteryOptimizations(context: Context, pkg: String): Boolean? = runCatching {
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(pkg)
    }.getOrNull()

    /**
     * Since Android 5.1 `getRunningAppProcesses` only returns the caller's own processes, so a
     * definite "not running" is only possible if the list visibly contains other apps.
     */
    private fun isRunning(context: Context, pkg: String): Boolean? {
        val procs = runCatching {
            context.getSystemService(ActivityManager::class.java).runningAppProcesses
        }.getOrNull() ?: return null
        if (procs.any { p -> p.pkgList?.contains(pkg) == true || p.processName.startsWith(pkg) }) return true
        val seesOthers = procs.any { it.uid != Process.myUid() }
        return if (seesOthers) false else null
    }

    fun accessibilityServiceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val me = ComponentName(context, TriggerAccessibilityService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /** Usage access (PACKAGE_USAGE_STATS), granted by the user in Settings; lets the button see CTS close. */
    fun usageAccessGranted(context: Context): Boolean {
        val appOps = context.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return if (mode == AppOpsManager.MODE_DEFAULT) {
            context.checkSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
        } else {
            mode == AppOpsManager.MODE_ALLOWED
        }
    }

    /** Most likely reason for a failed trigger, phrased for a short Toast. */
    fun failureHint(context: Context): String {
        // Only what the hint needs: one package lookup, no process list / power manager queries.
        val google = try {
            context.packageManager.getApplicationInfo(GOOGLE_PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return "Chưa cài Google app"
        }
        if (!google.enabled) return "Google app đang bị tắt"
        if (assistant(context).isGoogle == false) return "Chưa đặt Google làm trợ lý số mặc định"
        return "Kiểm tra trợ lý mặc định là Google và cập nhật Google app"
    }

    // ---- Intents -------------------------------------------------------------------------------

    fun openDefaultAppsSettings(context: Context) {
        context.startFirst(
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
    }

    fun openAppDetails(context: Context, pkg: String) {
        context.startFirst(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)),
            Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS),
        )
    }

    fun openAccessibilitySettings(context: Context) {
        context.startFirst(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    /** The app's page on Play (the Play app, else a browser), to install [pkg]. */
    fun openPlayStore(context: Context, pkg: String) {
        context.startFirst(
            Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg")),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg")),
        )
    }

    fun openOverlayPermissionSettings(context: Context) {
        context.startFirst(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
        )
    }

    fun openUsageAccessSettings(context: Context) {
        context.startFirst(
            // The package URI jumps straight to this app's switch where the ROM supports it.
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${context.packageName}")),
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
        )
    }

    fun openBatteryOptimizationSettings(context: Context) {
        context.startFirst(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
    }

    private fun Context.startFirst(vararg intents: Intent) {
        for (intent in intents) {
            try {
                startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "no activity for ${intent.action}", e)
            } catch (e: SecurityException) {
                Log.w(TAG, "not allowed to open ${intent.action}", e)
            }
        }
    }
}
