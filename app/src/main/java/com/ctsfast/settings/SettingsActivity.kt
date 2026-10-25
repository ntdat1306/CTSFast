// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.profileinstaller.ProfileInstaller
import com.ctsfast.entry.TriggerRunner
import com.ctsfast.entry.bubble.Bubble
import com.ctsfast.trigger.TriggerConfig
import com.ctsfast.trigger.TriggerSource

/**
 * Settings, diagnostics and onboarding: a home list that opens sub-pages. Reached via the launcher shortcut, the QS
 * tile long-press, the floating button long-press / notification, or the accessibility settings.
 * Never on the trigger path.
 */
class SettingsActivity : ComponentActivity() {
    /** Bumped on resume and after a test trigger so status cards and history re-read. */
    private var refreshTick by mutableIntStateOf(0)
    private var page by mutableStateOf<SettingsPage?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // null = home list; restored after rotation, otherwise taken from the launching intent.
        page = if (savedInstanceState != null) {
            SettingsPage.fromName(savedInstanceState.getString(KEY_PAGE))
        } else {
            SettingsPage.fromName(intent?.getStringExtra(EXTRA_PAGE))
        }
        // androidx.startup is removed from the manifest to keep the trigger cold start lean, so the
        // profile installer that it would have run is invoked here instead (off the main thread).
        Thread({ ProfileInstaller.writeProfile(applicationContext) }, "profile-installer").start()
        setContent {
            CtsFastTheme {
                SettingsScreen(
                    page = page,
                    onNavigate = {
                        page = it
                        // Re-read statuses: a sub-page may have changed them (e.g. bubble switched on).
                        refreshTick++
                    },
                    refreshTick = refreshTick,
                    onTestTrigger = ::testTrigger,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        SettingsPage.fromName(intent.getStringExtra(EXTRA_PAGE))?.let { page = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PAGE, page?.name)
    }

    override fun onResume() {
        super.onResume()
        Bubble.restoreIfKilled(applicationContext)
        refreshTick++
    }

    private fun testTrigger() {
        val t0 = SystemClock.uptimeMillis()
        val config = TriggerConfig.load(this)
        val shot = TriggerRunner.fire(TriggerSource.SETTINGS_TEST, config, 0, t0)
        TriggerRunner.report(applicationContext, shot, config)
        refreshTick++
    }

    companion object {
        private const val EXTRA_PAGE = "com.ctsfast.extra.PAGE"
        private const val KEY_PAGE = "page"

        /** Opens (or brings back) Settings on [page]. */
        fun intent(context: Context, page: SettingsPage): Intent =
            Intent(context, SettingsActivity::class.java)
                .putExtra(EXTRA_PAGE, page.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

@Composable
private fun CtsFastTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
