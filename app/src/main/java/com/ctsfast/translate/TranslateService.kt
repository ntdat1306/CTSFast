// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.ctsfast.trigger.TAG

/**
 * "CTS Fast · Dịch màn hình": the accessibility service that reads the screen for the AI
 * translation, kept apart from the trigger service (which promises it reads nothing) so the user
 * grants screen reading only to use this. It subscribes to no events: it only reads the windows
 * and takes a screenshot when a translation is asked for ([run]); [ScreenTranslator] does the rest.
 * Its overlay is an accessibility overlay, above every app and the floating button.
 */
class TranslateService : AccessibilityService(), CaptureSource {
    private val main = Handler(Looper.getMainLooper())
    private val translator = ScreenTranslator(this)

    override val windowContext: Context get() = this
    override val overlayType: Int get() = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "translate service connected")
        // The Latin model comes from Play services: it should be there before the first use (the
        // Chinese one is in the APK).
        ScreenReader.requestModels(this, listOf(TranslateSettings.SCRIPT_LATIN))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        translator.close()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        translator.release()
        ScreenReader.release()
        super.onDestroy()
    }

    /** Translates the screen; a second call while the translation shows closes it. */
    fun run() = translator.run()

    /** From the Quick Settings tile: the shade is pulled up first, so it is not what gets translated. */
    fun runFromShade() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        }
        main.postDelayed({ run() }, SHADE_CLOSE_MS)
    }

    override fun screenshot(onDone: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onDone(null)
            return
        }
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val buffer = result.hardwareBuffer
                // Copied off the hardware buffer: the colours are sampled pixel by pixel later.
                val shot = runCatching {
                    Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                }.getOrNull()
                buffer.close()
                onDone(shot)
            }

            override fun onFailure(errorCode: Int) {
                Log.w(TAG, "translate: screenshot failed ($errorCode)")
                onDone(null)
            }
        })
    }

    override fun readWindows(screen: Rect): List<ScreenBlock> = ScreenReader.readWindows(this, screen)

    companion object {
        /** Time for the notification shade to slide away before the screen is captured. */
        private const val SHADE_CLOSE_MS = 450L

        /** The connected service, while the user has it switched on. */
        @Volatile
        var instance: TranslateService? = null
            private set
    }
}
