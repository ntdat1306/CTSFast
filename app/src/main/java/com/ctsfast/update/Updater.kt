// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.ctsfast.BuildConfig
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Checks GitHub for a newer release ([Releases]), downloads its APK, checks it against the SHA-256
 * in the notes, and hands it to the system's installer (the user confirms there). What it is doing
 * is in [state], for the home page and the update sheet to show.
 */
object Updater {
    private const val TAG = "CTSFast"
    private const val PREFS = "updates"
    private const val KEY_DISMISSED = "dismissed_version"

    private const val TIMEOUT_MS = 15_000

    /** Where the update stands. */
    sealed class State {
        object Idle : State()
        object Checking : State()
        object UpToDate : State()
        data class Available(val release: Releases.Release) : State()
        data class Downloading(val release: Releases.Release, val done: Long, val total: Long) : State()
        /** Downloaded and checked: waiting for the system's installer, or for the permission to use it. */
        data class Ready(val release: Releases.Release, val apk: File) : State()
        data class Failed(val message: String, val release: Releases.Release? = null) : State()
    }

    var state by mutableStateOf<State>(State.Idle)
        private set

    /**
     * Where checks and downloads run: the app's, not a screen's. Run in a screen's scope, leaving
     * the page while it checked cancelled it halfway and left "Đang kiểm tra…" for good.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** [check], carried on whatever page the user goes to. */
    fun startCheck(context: Context, quiet: Boolean = false) {
        val app = context.applicationContext
        scope.launch { check(app, quiet) }
    }

    /** [checkOnOpen], carried on whatever page the user goes to. */
    fun startCheckOnOpen(context: Context) {
        val app = context.applicationContext
        scope.launch { checkOnOpen(app) }
    }

    /** [download], carried on whatever page the user goes to. */
    fun startDownload(context: Context, release: Releases.Release) {
        val app = context.applicationContext
        scope.launch { download(app, release) }
    }

    /** The newer release found by the last check, kept while it is downloaded (or it failed). */
    val available: Releases.Release?
        get() = when (val s = state) {
            is State.Available -> s.release
            is State.Downloading -> s.release
            is State.Ready -> s.release
            is State.Failed -> s.release
            else -> null
        }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The ✕ on the home page's banner: not shown again for [version], only for a newer one. */
    fun dismiss(context: Context, version: String) = prefs(context).edit().putString(KEY_DISMISSED, version).apply()
    fun dismissed(context: Context, version: String): Boolean = prefs(context).getString(KEY_DISMISSED, null) == version

    /**
     * On opening the settings page, and only then (nothing runs in the background): a quiet
     * check ([check]), unless one is under way or an update is being downloaded or installed.
     */
    suspend fun checkOnOpen(context: Context) {
        if (state is State.Downloading || state is State.Ready) return
        check(context, quiet = true)
        // Updated (or nothing newer): an APK downloaded before is of no use any more.
        if (state is State.UpToDate) withContext(Dispatchers.IO) { File(context.cacheDir, "updates").deleteRecursively() }
    }

    /** What a check that found [release] means for the installed version. */
    private fun stateOf(release: Releases.Release): State =
        if (Releases.isNewer(release, BuildConfig.VERSION_NAME)) State.Available(release) else State.UpToDate

    /**
     * Asks GitHub for the latest release. [quiet]: from opening the app, so a failure (no network)
     * says nothing and leaves the state as it was.
     */
    suspend fun check(context: Context, quiet: Boolean = false) {
        if (state is State.Checking || state is State.Downloading) return
        val before = state
        state = State.Checking
        try {
            check(before, quiet)
        } finally {
            // Cut short (cancelled): back to where it was, never stuck on "checking".
            if (state is State.Checking) state = if (before is State.Checking) State.Idle else before
        }
    }

    private suspend fun check(before: State, quiet: Boolean) {
        val result = withContext(Dispatchers.IO) { runCatching { fetchJson(Releases.LATEST_URL) } }
        state = result.fold(
            onSuccess = { json ->
                val release = json?.let { runCatching { Releases.parse(it) }.getOrNull() }
                when {
                    release != null -> stateOf(release)
                    quiet -> if (before is State.Checking) State.Idle else before
                    else -> State.Failed("Chưa có bản phát hành nào kèm file APK.")
                }
            },
            onFailure = { e ->
                Log.w(TAG, "update: check failed: ${e.message}")
                if (quiet) (if (before is State.Checking) State.Idle else before) else State.Failed("Không kiểm tra được bản mới. Kiểm tra kết nối mạng rồi thử lại.")
            },
        )
    }

    /** The notes of the installed version's release, once read ("Thông tin phiên bản"). */
    private var installedNotes: String? = null

    /**
     * The notes (Markdown) of the installed version's own release on GitHub, read once; null when
     * it has no release there (a build of its own). Throws when GitHub cannot be reached.
     */
    suspend fun installedNotes(): String? {
        installedNotes?.let { return it }
        val json = withContext(Dispatchers.IO) { fetchJson(Releases.tagUrl(BuildConfig.VERSION_NAME)) } ?: return null
        return JSONObject(json).optString("body").also { installedNotes = it }
    }

    /** What the API answers at [url] (JSON), or null for a 404 (no such release, or none yet). */
    private fun fetchJson(url: String): String? {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "CTSFast-updater")
            val code = connection.responseCode
            if (code == 404) return null
            if (code !in 200..299) throw IOException("HTTP $code")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    /** Downloads [release]'s APK (again only if not already here and whole), checks it, then installs it. */
    suspend fun download(context: Context, release: Releases.Release) {
        if (state is State.Downloading) return
        state = State.Downloading(release, 0, release.apkSize)
        try {
            downloadNow(context, release)
        } finally {
            // Cut short (cancelled): say so, never stuck on "downloading".
            if (state is State.Downloading) state = State.Failed("Tải bản cập nhật bị gián đoạn. Thử lại.", release)
        }
    }

    private suspend fun downloadNow(context: Context, release: Releases.Release) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                // An older download is of no use any more.
                dir.listFiles()?.filter { it.name != release.apkName }?.forEach { it.delete() }
                val apk = File(dir, release.apkName)
                if (!(apk.length() == release.apkSize && matches(apk, release.sha256))) {
                    fetch(release.apkUrl, apk) { done, total ->
                        state = State.Downloading(release, done, if (total > 0) total else release.apkSize)
                    }
                }
                if (!matches(apk, release.sha256)) {
                    apk.delete()
                    throw SecurityException("checksum")
                }
                apk
            }
        }
        result.fold(
            onSuccess = { apk ->
                state = State.Ready(release, apk)
                install(context, release, apk)
            },
            onFailure = { e ->
                Log.w(TAG, "update: download failed: ${e.message}")
                state = State.Failed(
                    if (e is SecurityException) {
                        "File tải về không khớp mã kiểm tra SHA-256 của bản phát hành, nên không cài. Thử tải lại."
                    } else {
                        "Tải bản cập nhật không thành công. Kiểm tra kết nối mạng rồi thử lại."
                    },
                    release,
                )
            },
        )
    }

    private fun fetch(url: String, into: File, progress: (Long, Long) -> Unit) {
        val part = File(into.path + ".part")
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "CTSFast-updater")
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val total = connection.contentLengthLong
            var done = 0L
            var shown = 0L
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        // A step of the bar now and then, not on every read.
                        if (done - shown > 64 * 1024 || done == total) {
                            shown = done
                            progress(done, total)
                        }
                    }
                }
            }
            if (!part.renameTo(into)) throw IOException("rename")
        } finally {
            connection.disconnect()
            part.delete()
        }
    }

    /** [file] has the SHA-256 [expected]; true when the notes give none to check against. */
    private fun matches(file: File, expected: String?): Boolean {
        if (!file.isFile) return false
        expected ?: return true
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == expected
    }

    /** The app may hand an APK to the installer ("Cài ứng dụng không rõ nguồn gốc" allowed for it). */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** The system page where the user allows the app to install updates. */
    fun openInstallPermission(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /**
     * Hands [apk] to the system's installer, which asks the user to confirm. Without the permission
     * to install apps, nothing is started: the sheet asks for it, and installs once it is given.
     */
    fun install(context: Context, release: Releases.Release, apk: File) {
        if (!canInstall(context)) return
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            Log.w(TAG, "update: no installer: ${it.message}")
            state = State.Failed("Không mở được trình cài đặt của máy.", release)
        }
    }

    /** Opens the releases' page in a browser. */
    fun openPage(context: Context, url: String = Releases.PAGE_URL) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
