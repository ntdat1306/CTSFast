// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceControl
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.ctsfast.R
import com.ctsfast.diagnostics.ProcessClock
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.entry.TriggerRunner
import com.ctsfast.settings.SettingsActivity
import com.ctsfast.settings.SettingsPage
import com.ctsfast.trigger.CtsTrigger
import com.ctsfast.trigger.TAG
import com.ctsfast.trigger.TriggerConfig
import com.ctsfast.trigger.TriggerSource
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Accessibility-free resident trigger: a foreground service that owns a small overlay button on
 * the screen edge. A tap fires CTS straight from this (already warm) process, no activity start.
 *
 * Idle cost: no timers, no polling, no wakelocks; it only keeps the process alive. Stopping the
 * service (Settings switch, notification action, QS tile, launcher shortcut) removes everything.
 */
class FloatingButtonService : Service() {

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    /** The window's root, an empty frame round [view]; see [addButton] for why the button isn't the root. */
    private var root: FrameLayout? = null
    private var view: BubbleView? = null
    /** The X at the bottom of the screen that turns the button off when it is dropped onto it. */
    private var target: DismissTarget? = null
    /** The orb's full halo, in its own untouchable window under the button's (round style). */
    private var halo: HaloWindow? = null
    /** Extra fade of the halo, 0 while the button sits on the X. */
    private var haloFade = 1f
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var settings: BubbleSettings
    private var hidden = false

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // Coalesced: one apply() with several keys, or a slider's stream of writes, lays out once.
        if (key == null || key in BubbleSettings.LIVE_KEYS) {
            handler.removeCallbacks(reload)
            handler.post(reload)
        }
    }

    private val reload = Runnable {
        val fresh = BubbleSettings.load(this)
        // The service's own saves after a drag come back here with nothing new.
        if (fresh.sameAs(settings)) return@Runnable
        settings = fresh
        cancelSettle()
        applyLayout()
    }

    private val restore = Runnable {
        view?.contentHidden = false
        setHidden(false)
    }

    /** Touched in the last [IDLE_DELAY_MS]: shown at full opacity instead of the idle one. */
    private var awake = false

    /** Dims the button to its idle opacity, [IDLE_DELAY_MS] after the last touch (one short animation). */
    private val fadeToIdle = Runnable {
        // The menu's close disc stands in for the button while it is open: the button stays out of sight.
        if (menu?.isOpen == true) return@Runnable
        awake = false
        view?.animate()
            ?.alpha(settings.idleOpacityPct / 100f)
            ?.setInterpolator(DecelerateInterpolator())
            ?.setDuration(FADE_MS)
            ?.start()
    }

    private fun scheduleIdle() {
        handler.removeCallbacks(fadeToIdle)
        handler.postDelayed(fadeToIdle, IDLE_DELAY_MS)
    }

    /** "Menu nhanh", while it is open (see [openMenu]). */
    private var menu: QuickMenu? = null

    private val ctsWatcher by lazy { CtsCloseWatcher(this, handler) { restore.run() } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        current = this
        wm = getSystemService(WindowManager::class.java)
        settings = BubbleSettings.load(this)
        ProcessClock.markWarm()
        CtsTrigger.prepareAsync()
        TriggerConfig.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            turnOff()
            return START_NOT_STICKY
        }
        startForegroundWithNotification()
        inForeground = true
        if (!Bubble.isEnabled(this)) {
            // Turned off while still starting (see Bubble.stop): stopping is safe now that
            // startForeground() is done. A later start, if any, keeps it running.
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!Bubble.canDrawOverlays(this)) {
            Log.w(TAG, "overlay permission missing, stopping floating button")
            stopSelf()
            return START_NOT_STICKY
        }
        if (view == null) addButton()
        OverlayNoticeHider.sync(this)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        if (current === this) current = null
        inForeground = false
        handler.removeCallbacksAndMessages(null)
        cancelSettle()
        menu?.close(animated = false)
        menu = null
        TriggerConfig.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        view?.animate()?.cancel()
        root?.let { runCatching { wm.removeView(it) } }
        root = null
        view = null
        halo?.detach()
        halo = null
        target?.detach()
        target = null
        OverlayNoticeHider.sync(this)
        super.onDestroy()
    }

    /** Same as the notification's "Tắt": remembers the user's wish (no restart on boot) and stops. */
    private fun turnOff() {
        TriggerConfig.prefs(this).edit().putBoolean(BubbleSettings.KEY_ENABLED, false).apply()
        stopSelf()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // A glide in progress was aiming for a spot on the old screen size; the menu was laid out for it.
        cancelSettle()
        menu?.close(animated = false)
        applyLayout()
    }

    // ---- Notification ---------------------------------------------------------------------------

    private fun startForegroundWithNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Nút nổi CTS", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Thông báo bắt buộc để nút nổi được giữ chạy nền"
                setShowBadge(false)
            }
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, FloatingButtonService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val settingsIntent = PendingIntent.getActivity(
            this, 2, SettingsActivity.intent(this, SettingsPage.BUBBLE), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("Nút nổi CTS đang bật")
            .setContentText("Chạm để mở cài đặt. Tắt khi không dùng để đỡ tốn pin.")
            .setContentIntent(settingsIntent)
            .addAction(
                Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_tile), "Tắt", stopIntent).build()
            )
            .setOngoing(true)
            .setShowWhen(false)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ---- Overlay window -------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private fun addButton() {
        settings = BubbleSettings.load(this)
        params = WindowManager.LayoutParams(
            0, 0,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            title = "CTSFastButton"
        }
        val v = BubbleView(this)
        // Press, fade and drag animations change the button's look: the halo follows every frame.
        v.animate().setUpdateListener { syncHalo() }
        view = v
        // The button sits inside an empty frame that is the window's root. Moving a window
        // (updateViewLayout) re-lays out its root, and View.requestLayout() marks the view invalidated,
        // so a root button would be redrawn in full (every gradient layer, the core bitmap, the bar's
        // blur filters) on every move of a drag or a glide. The frame re-records in a moment and
        // the button keeps its drawing.
        val r = FrameLayout(this)
        r.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        r.setOnTouchListener(TouchHandler())
        root = r
        // Added first so the button's window stacks above them (the halo above the X).
        target = DismissTarget(this, wm).also { it.attach() }
        halo = HaloWindow(this, wm).also { it.attach() }
        updateGeometry()
        try {
            wm.addView(r, params)
        } catch (e: Exception) {
            Log.e(TAG, "addView failed", e)
            root = null
            view = null
            stopSelf()
            return
        }
        syncHalo()
        Log.i(TAG, "floating button shown")
    }

    /**
     * The screen and the band the button may move in, like Messenger chat heads: [top] is just below
     * the status bar (and any camera cutout up there), [bottom] just above the navigation bar
     * (3-button bar or gesture handle; 0 inset when the bar is on a side, in landscape). Both are
     * measured as if the bars were shown, even while a full-screen app hides them, so the button
     * doesn't jump around.
     */
    private class Frame(val screen: Point, val top: Int, val bottom: Int)

    /** Reads a [Frame]: one window-metrics query (a system call on Android 11-13), not one per field. */
    private fun frame(): Frame {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = wm.currentWindowMetrics
            val bounds = metrics.bounds
            val insets = metrics.windowInsets
            val top = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            val nav = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
            return Frame(Point(bounds.width(), bounds.height()), top, bounds.height() - nav)
        }
        val dm = resources.displayMetrics
        @SuppressLint("InternalInsetResource", "DiscouragedApi")
        fun systemDimen(name: String, fallback: Int): Int {
            val id = resources.getIdentifier(name, "dimen", "android")
            return if (id > 0) resources.getDimensionPixelSize(id) else fallback
        }
        val top = systemDimen("status_bar_height", (24 * dm.density).roundToInt())
        val nav = systemDimen("navigation_bar_height", 0)
        return Frame(Point(dm.widthPixels, dm.heightPixels), top, dm.heightPixels - nav)
    }

    /** Window y for a [fraction] (0..1) of the room between [top] and [bottom] (the window's bottom edge). */
    private fun yFor(fraction: Float, top: Int, bottom: Int, windowHeight: Int): Int =
        (top + fraction * (bottom - windowHeight - top).coerceAtLeast(0)).roundToInt()

    /**
     * Recomputes size/position from [settings] into [params] and the view (does not touch WM). The
     * view's setters only redraw on a real change, so re-applying unchanged settings costs nothing.
     */
    private fun updateGeometry() {
        val v = view ?: return
        val d = resources.displayMetrics.density
        val scale = settings.sizePct / 100f
        val frame = frame()
        if (BubbleSettings.isRound(settings.style)) {
            val spark = settings.style == BubbleSettings.STYLE_SPARK
            val diameter = BubbleSettings.CIRCLE_DIAMETER_DP * d * scale
            val padding = BubbleSettings.CIRCLE_PADDING_DP * d * scale
            val box = (diameter + 2 * padding).roundToInt()
            params.width = box
            params.height = box
            v.diameter = diameter
            v.design = settings.design
            v.cornerPct = BubbleSettings.cornerFor(settings)
            // "Quầng sáng" on: the full halo in its own window (or the fitted one if that window
            // could not be added); off: no halo window, and only the light shadow in this one.
            // The star has its own soft shadow and no halo.
            val haloOn = settings.halo && !spark
            halo?.setDiameter(if (haloOn) diameter else null)
            v.glow = haloOn
            v.fittedHalo = !haloOn || halo?.attached != true
        } else {
            halo?.setDiameter(null)
            params.width = (BubbleSettings.EDGE_WINDOW_WIDTH_DP * d * scale).roundToInt()
            params.height = (BubbleSettings.EDGE_WINDOW_HEIGHT_DP * d * scale).roundToInt()
            v.pillWidth = BubbleSettings.PILL_WIDTH_DP * d * scale
            v.pillHeight = BubbleSettings.PILL_HEIGHT_DP * d * scale
            v.tabDesign = settings.tabDesign
        }
        params.x = dockedX(settings.side, frame.screen.x)
        params.y = yFor(settings.yFraction, frame.top, frame.bottom, params.height)
        params.alpha = if (hidden) 0f else 1f
        v.style = settings.style
        // Re-resolved on every layout, so "system colour" follows theme changes (onConfigurationChanged).
        val fill = BubbleSettings.resolveColor(this, settings.color, settings.randomPalette)
        halo?.setTint(fill)
        v.setColor(
            fill,
            BubbleSettings.gradientFor(settings.color, settings.gradient),
            BubbleSettings.orbCore(settings.color, fill, settings.gradient, settings.randomPalette),
            settings.glass,
            settings.randomPalette,
        )
        v.side = settings.side
        v.alpha = if (awake) 1f else settings.idleOpacityPct / 100f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Keep the system back gesture from stealing drags that start on the button.
            root?.systemGestureExclusionRects = listOf(Rect(0, 0, params.width, params.height))
        }
    }

    /** Window x when docked on [side], for the current [settings] and window width. */
    private fun dockedX(side: Int, screenWidth: Int): Int {
        val left = side == BubbleSettings.SIDE_LEFT
        if (!BubbleSettings.isRound(settings.style)) return if (left) 0 else screenWidth - params.width
        // How far the window lies past the screen edge (FLAG_LAYOUT_NO_LIMITS allows it); mirrored
        // exactly for left and right. See BubbleSettings.circleEdgeShift.
        val scale = settings.sizePct / 100f * resources.displayMetrics.density
        val diameter = BubbleSettings.CIRCLE_DIAMETER_DP * scale
        val padding = BubbleSettings.CIRCLE_PADDING_DP * scale
        val gap = BubbleSettings.CIRCLE_EDGE_GAP_DP * resources.displayMetrics.density
        val shift = BubbleSettings.circleEdgeShift(diameter, padding, gap, settings.edgeHidePct).roundToInt()
        return if (left) -shift else screenWidth - params.width + shift
    }

    private fun applyLayout() {
        val v = view ?: return
        updateGeometry()
        layoutButton()
    }

    /**
     * Glides the window to its resting spot ([toX], [toY]) on two damped springs, starting from the
     * finger's release velocity: a fling carries on and the button lands against the edge with a
     * slight bounce, like Messenger chat heads, instead of jumping there. Runs only while moving.
     */
    private inner class Settle(
        private val toX: Int,
        private val toY: Int,
        vx: Float,
        vy: Float,
        /** The bounce must keep the button between these (below the status bar, above the navigation bar). */
        private val minY: Int,
        private val maxY: Int,
        private val onDone: () -> Unit,
    ) : Choreographer.FrameCallback {
        private var x = params.x.toFloat()
        private var y = params.y.toFloat()
        private var velX = vx
        private var velY = vy
        private var lastFrameNanos = 0L
        private val choreographer = Choreographer.getInstance()

        fun start() = choreographer.postFrameCallback(this)

        fun cancel() = choreographer.removeFrameCallback(this)

        /** Ends the glide at once, at its destination. */
        fun land() {
            cancel()
            if (settle === this) settle = null
            onDone()
        }

        override fun doFrame(frameTimeNanos: Long) {
            val v = view ?: return
            var dt = if (lastFrameNanos == 0L) 1f / 60 else ((frameTimeNanos - lastFrameNanos) / 1e9f).coerceIn(0f, 0.032f)
            lastFrameNanos = frameTimeNanos
            // Small fixed steps keep the integration stable whatever the refresh rate.
            while (dt > 0f) {
                val h = minOf(dt, 0.004f)
                velX += (-SPRING_STIFFNESS * (x - toX) - SPRING_DAMPING * velX) * h
                velY += (-SPRING_STIFFNESS * (y - toY) - SPRING_DAMPING * velY) * h
                x += velX * h
                y += velY * h
                dt -= h
            }
            if (abs(x - toX) < 0.5f && abs(y - toY) < 0.5f && abs(velX) < 20f && abs(velY) < 20f) {
                settle = null
                onDone()
                return
            }
            params.x = x.roundToInt()
            params.y = y.roundToInt().coerceIn(minY, maxY.coerceAtLeast(minY))
            layoutButton()
            choreographer.postFrameCallback(this)
        }
    }

    private var settle: Settle? = null

    private fun cancelSettle() {
        settle?.cancel()
        settle = null
    }

    /**
     * Hidden = window alpha 0 and not touchable, so CTS neither captures it nor has touches on that
     * spot swallowed (alpha must also be low for Android 12+ untrusted-touch rules).
     */
    private fun setHidden(hide: Boolean) {
        val v = view ?: return
        hidden = hide
        params.alpha = if (hide) 0f else 1f
        params.flags = if (hide) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        layoutButton()
        // Hiding the halo is part of the tap (see onTap): only its return is handled here.
        if (!hide) halo?.restoreAfterCapture()
    }

    /** Applies [params] to the button's window, and moves the halo with it. */
    private fun layoutButton() {
        root?.let { runCatching { wm.updateViewLayout(it, params) } }
        syncHalo()
    }

    /** Puts the halo round the button's orb, with the button's current opacity and scale. */
    private fun syncHalo() {
        val v = view ?: return
        halo?.follow(
            params.x + params.width / 2f,
            params.y + params.height / 2f,
            v.alpha * haloFade,
            v.scaleX,
            v.scaleY,
        )
    }

    // ---- Trigger --------------------------------------------------------------------------------

    /** Tap, double tap and long press: each does the action chosen for it in Settings. */
    private fun onTap() = if (settings.menu) openMenu() else perform(settings.tapAction)

    /**
     * "Menu nhanh": the chosen actions fan out round the button. The button stays bright while it is
     * open; a picked action runs once the menu is off the screen.
     */
    private fun openMenu() {
        if (view == null || hidden || menu?.isOpen == true) return
        val frame = frame()
        val d = resources.displayMetrics.density
        val diameter = if (BubbleSettings.isRound(settings.style)) {
            BubbleSettings.CIRCLE_DIAMETER_DP * d * settings.sizePct / 100f
        } else {
            MENU_EDGE_DISC_DP * d
        }
        val m = menu ?: QuickMenu(
            this, wm,
            onPick = { action -> perform(action) },
            onGone = {
                // Back in place of the close disc, bright, then dimmed after the usual while.
                awake = true
                view?.animate()?.alpha(1f)?.setInterpolator(DecelerateInterpolator())?.setDuration(MENU_FADE_MS)?.start()
                scheduleIdle()
            },
        ).also { menu = it }
        handler.removeCallbacks(fadeToIdle)
        // The close disc takes the button's place: the button (and its halo, which follows its
        // alpha) fades out, so no edge of it shows behind the disc.
        view?.animate()?.alpha(0f)?.setInterpolator(DecelerateInterpolator())?.setDuration(MENU_FADE_MS)?.start()
        m.open(
            settings.menuActions,
            params.x + params.width / 2f,
            params.y + params.height / 2f,
            diameter,
            frame.top, frame.bottom, frame.screen.x, frame.screen.y,
            distanceDp = QuickMenu.distanceDp(settings.menuDistancePct.toFloat(), settings.menuTilePct.toFloat()),
            tileDp = QuickMenu.TILE_DP * settings.menuTilePct / 100f,
        )
    }

    private fun onLongPress() = perform(settings.longPress)

    /** A tap waiting to see whether a second one makes it a double tap. */
    private var tapPending = false
    private val pendingTap = Runnable {
        tapPending = false
        onTap()
    }

    /**
     * A tap ended. With no double tap set it acts at once; otherwise the first waits for a second
     * within the double-tap time, which makes it a double tap instead.
     */
    private fun onTapUp() {
        if (settings.doubleTap == BubbleSettings.ACTION_NONE) {
            onTap()
            return
        }
        if (tapPending) {
            handler.removeCallbacks(pendingTap)
            tapPending = false
            perform(settings.doubleTap)
        } else {
            tapPending = true
            handler.postDelayed(pendingTap, ViewConfiguration.getDoubleTapTimeout().toLong())
        }
    }

    private fun perform(action: Int) {
        when (action) {
            BubbleSettings.ACTION_NONE -> Unit
            BubbleSettings.ACTION_CTS -> openCts()
            BubbleSettings.ACTION_GEMINI -> openGemini()
            BubbleSettings.ACTION_TEXT -> com.ctsfast.translate.TextTranslate.start(this)
            else -> openSettings()
        }
    }

    private fun openCts() {
        val t0 = SystemClock.uptimeMillis()
        handler.removeCallbacks(restore)
        ctsWatcher.cancel()
        if (!settings.hideFromCapture) {
            fire(t0)
            return
        }
        hideThen { fire(t0) }
    }

    /**
     * Takes the button (and its halo) off the screen, then runs [then] once it is really gone from
     * what a screenshot sees: CTS captures the screen.
     */
    private fun hideThen(then: () -> Unit) {
        val v = view ?: return then()
        val r = root ?: return then()
        var fired = false
        val go = object : Runnable {
            override fun run() {
                if (fired) return
                fired = true
                handler.removeCallbacks(this)
                then()
            }
        }
        // The halo's window must be out of the screenshot too: it is hidden in parallel, and the
        // commit wait below only fires once both the button and the halo are gone.
        var waiting = 2
        val gone = { if (--waiting == 0) go.run() }
        if (halo?.hideForCapture(mainExecutor) { gone() } != true) waiting--
        // Window alpha 0 + not touchable: lets touches reach CTS beneath (untrusted-touch rules).
        // It is applied by WindowManager on its own schedule, so it alone does NOT guarantee the
        // button is gone from the next screenshot (verified: CTS still captured it).
        setHidden(true)
        // Deterministic part: draw an empty frame and only fire once SurfaceFlinger reports that
        // frame as committed, i.e. the button is no longer part of what the screen capture sees.
        v.contentHidden = true
        val surface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) r.rootSurfaceControl else null
        if (surface != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val t = SurfaceControl.Transaction()
            t.addTransactionCommittedListener(mainExecutor) { gone() }
            surface.applyTransactionOnDraw(t)
            // Safety net if no frame gets drawn for some reason.
            handler.postDelayed(go, HIDE_TIMEOUT_MS)
        } else {
            // Android 12 and older: no commit callback, wait a few vsyncs instead.
            val choreographer = Choreographer.getInstance()
            choreographer.postFrameCallback {
                choreographer.postFrameCallback { choreographer.postFrameCallback { go.run() } }
            }
        }
    }

    private fun fire(t0: Long) {
        val config = TriggerConfig.load(this)
        if (config.bubbleViaApp) {
            fireViaApp()
            return
        }
        val shot = TriggerRunner.fire(TriggerSource.BUBBLE, config, 0, t0)
        if (settings.hideFromCapture) scheduleRestore(shot.outcome.success)
        TriggerRunner.report(this, shot, config)
    }

    /**
     * "Nút nổi gọi CTS như mở app": the launcher's activity makes the call, from the foreground and
     * with its entry point; it also records it. The button waits as after a call that went out; if
     * the call fails, the activity says so ([callFailed]) and the button comes back at once.
     */
    private fun fireViaApp() {
        val started = runCatching {
            startActivity(
                Intent(this, com.ctsfast.entry.TriggerActivity::class.java)
                    .putExtra(TriggerSource.EXTRA, TriggerSource.BUBBLE_VIA_APP.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            )
        }.onFailure { Log.e(TAG, "bubble via app: cannot start the activity", it) }.isSuccess
        if (settings.hideFromCapture) scheduleRestore(started)
        if (!started) Toast.makeText(this, "Không mở được Circle to Search từ nút nổi.", Toast.LENGTH_SHORT).show()
    }

    /** Nothing to wait for any more: the button back on the screen now. */
    private fun showAgain() {
        handler.removeCallbacks(restore)
        ctsWatcher.cancel()
        restore.run()
    }

    private fun scheduleRestore(triggered: Boolean) {
        when {
            // Nothing will open, so there is nothing to keep the button out of.
            !triggered -> restore.run()
            settings.restoreOnCtsClose && SystemChecks.usageAccessGranted(this) -> ctsWatcher.start()
            else -> handler.postDelayed(restore, settings.restoreMs.toLong())
        }
    }

    private fun openSettings() {
        runCatching {
            startActivity(SettingsActivity.intent(this, SettingsPage.BUBBLE))
        }.onFailure { Log.e(TAG, "cannot open settings from button", it) }
    }

    /**
     * The Gemini panel ("Ask Gemini", with its Live button), as a long press of the power key opens it:
     * the same binder call as CTS without the CTS entry point, from this warm process, so it is as
     * fast as a tap. Checked first: without the Gemini app, the Google app or Google as the default
     * assistant, a toast says what is missing and Settings opens on the Bubble page, whose Gemini
     * card has the buttons to fix it. The button is not hidden: the panel captures the screen only
     * when its "Ask about screen" chip is tapped, later.
     */
    private fun openGemini() {
        val t0 = SystemClock.uptimeMillis()
        val problem = SystemChecks.gemini(this).problem
        if (problem != null) {
            Log.w(TAG, "gemini: not ready: $problem")
            Toast.makeText(this, "Không gọi được Gemini: $problem. Xem Cài đặt → Bong bóng → Hành vi.", Toast.LENGTH_LONG).show()
            openSettings()
            return
        }
        val config = TriggerConfig.load(this)
        val o = CtsTrigger.showAssistant(config.flags, config.attributionTag)
        CtsTrigger.flushResolveLog()
        Log.i(TAG, "gemini: ok=${o.success} t1-t0=${o.t1 - t0}ms (resolve=${o.resolveMs}) t2-t1=${o.t2 - o.t1}ms")
        if (!o.success) {
            Toast.makeText(this, "Không gọi được Gemini. Kiểm tra trợ lý mặc định là Google và cập nhật Google app.", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Tap and long press = their chosen actions ([perform]), drag = move (snaps to the
     * nearest edge on release).
     * While dragging, an X appears at the bottom (Messenger-style): the button snaps onto it when
     * pulled close, and letting go there turns the floating button off.
     */
    private inner class TouchHandler : View.OnTouchListener {
        private val slop = ViewConfiguration.get(this@FloatingButtonService).scaledTouchSlop
        private val density = resources.displayMetrics.density
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        /** Where the finger puts the button; the magnet pulls the actual position towards the target. */
        private var fingerX = 0
        private var fingerY = 0
        /** Window size before the drag ([fingerX]/[fingerY] are its top-left); the drag may enlarge the window around its centre. */
        private var baseW = 0
        private var baseH = 0
        /** Screen size, read once per drag: asking the window manager on every move costs time. */
        private var dragScreen = Point()
        /** The [Frame]'s band for this drag: the button stays between the status and navigation bars. */
        private var dragTop = 0
        private var dragBottom = 0
        /** Button scale once held on the target, so it fits inside the circle whatever its size setting. */
        private var magnetScale = 1f
        private var dragging = false
        private var longPressed = false
        /** This drag shows the X ([BubbleSettings.dragToDismiss], read when the drag starts). */
        private var dismissEnabled = false
        private var magnetized = false
        /** 0 = button follows the finger, 1 = button sits on the target. Animated between the two. */
        private var magnetProgress = 0f
        private var magnetAnim: ValueAnimator? = null
        /** Dropped or flung onto the target: the button is going away, ignore further touches. */
        private var dismissing = false
        /** Finger velocity in screen coordinates, for flinging the button onto the target. */
        private var velocity: VelocityTracker? = null
        /** The glide this touch stopped, landed instead if the touch turns out not to be a drag. */
        private var interruptedSettle: Settle? = null
        private val longPress = Runnable {
            longPressed = true
            if (settings.longPress != BubbleSettings.ACTION_NONE) {
                view?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
            onLongPress()
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            if (dismissing) return true
            trackVelocity(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Caught mid-glide: a drag carries on from wherever it is now; a tap lands it (see UP).
                    interruptedSettle = settle
                    cancelSettle()
                    downX = e.rawX
                    downY = e.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    longPressed = false
                    press(v)
                    handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop) && !longPressed) beginDrag()
                    if (dragging) {
                        fingerX = (startX + dx).roundToInt().coerceIn(0, dragScreen.x - baseW)
                        fingerY = (startY + dy).roundToInt()
                            .coerceIn(dragTop, (dragBottom - baseH).coerceAtLeast(dragTop))
                        updateMagnet()
                        placeButton()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPress)
                    if (!dragging) interruptedSettle?.land()
                    interruptedSettle = null
                    when {
                        dragging && magnetized -> {
                            dismiss(v)
                            return true
                        }
                        dragging -> {
                            val (vx, vy) = releaseVelocity()
                            if (isFlungAtTarget(vx, vy)) {
                                flingToTarget(v)
                                return true
                            }
                            endDrag()
                            settleAndSave(vx, vy)
                        }
                        !longPressed -> {
                            onTapUp()
                            v.performClick()
                        }
                    }
                    if (!dragging) release(v)
                    scheduleIdle()
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    // Never turns the button off: only a deliberate release on the X does.
                    if (dragging) {
                        endDrag()
                        settleAndSave(0f, 0f)
                    } else {
                        release(v)
                        interruptedSettle?.land() ?: applyLayout()
                    }
                    interruptedSettle = null
                    scheduleIdle()
                }
            }
            return true
        }

        /**
         * Finger down: back to full opacity at once (120 ms), and the orb squashes like a drop of
         * water (the edge bar stays put: squashing would lift it off the screen edge).
         */
        private fun press(v: View) {
            handler.removeCallbacks(fadeToIdle)
            awake = true
            val squash = BubbleSettings.isRound(settings.style)
            v.animate()
                .alpha(1f)
                .scaleX(if (squash) PRESS_SCALE_X else 1f)
                .scaleY(if (squash) PRESS_SCALE_Y else 1f)
                .setInterpolator(DecelerateInterpolator())
                .setDuration(BRIGHTEN_MS)
                .start()
        }

        /** Finger up without a drag: the squash springs back with a little overshoot. */
        private fun release(v: View) {
            v.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setInterpolator(OvershootInterpolator(BOUNCE_TENSION))
                .setDuration(BOUNCE_MS)
                .start()
        }

        private fun beginDrag() {
            dragging = true
            handler.removeCallbacks(longPress)
            // The press animation gives way: from here placeButton() sets scale and opacity.
            view?.animate()?.cancel()
            baseW = params.width
            baseH = params.height
            val frame = frame()
            dragScreen = frame.screen
            dragTop = frame.top
            dragBottom = frame.bottom
            // Drawn once into a GPU layer for the drag and the glide after it: the dozens of frames
            // that move it only blend that layer. Dropped again once it lands (settleAndSave).
            view?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            val t = target?.takeIf { settings.dragToDismiss && it.attached }
            dismissEnabled = t != null
            // Switched off: a drag only moves the button, exactly as before the X existed.
            if (t == null) {
                magnetScale = 1f
                return
            }
            t.show(dragScreen, label = settings.showHints)
            val content = view?.contentHeight ?: 0f
            magnetScale = if (content > 0f) DismissTarget.HELD_BUTTON_FILL * t.activeDiameter / content else 1f
            // A small button grows on the target: give it room so its own window doesn't clip it. Only
            // when the grown content really overflows the window (which is taller than the content,
            // with room for the shadow): resizing the window means a new buffer and a full redraw,
            // which made the start and end of every drag stutter.
            val grow = (content * magnetScale / baseH).coerceAtLeast(1f)
            if (grow > 1f) {
                params.width = ceil(baseW * grow).toInt()
                params.height = ceil(baseH * grow).toInt()
            }
            // Edge style: keep the pill under the finger (and centred in a possibly bigger window).
            view?.centered = true
        }

        /** Snaps onto / off the target as the button comes within / leaves its radius. */
        private fun updateMagnet() {
            val t = target?.takeIf { dismissEnabled } ?: return
            val dist = hypot(fingerX + baseW / 2f - t.centerX, fingerY + baseH / 2f - t.centerY)
            val radiusDp = if (magnetized) DismissTarget.EXIT_RADIUS_DP else DismissTarget.ENTER_RADIUS_DP
            val wanted = dist < radiusDp * density
            if (wanted == magnetized) return
            magnetized = wanted
            if (wanted) view?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            animateMagnet(if (wanted) 1f else 0f, MAGNET_MS)
        }

        private fun animateMagnet(to: Float, durationMs: Long, onEnd: (() -> Unit)? = null) {
            magnetAnim?.cancel()
            magnetAnim = ValueAnimator.ofFloat(magnetProgress, to).apply {
                duration = durationMs
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    magnetProgress = it.animatedValue as Float
                    target?.magnet = magnetProgress
                    placeButton()
                }
                if (onEnd != null) {
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) = onEnd()
                    })
                }
                start()
            }
        }

        /** Velocity needs a fixed frame of reference, but the view moves with the finger: use raw coordinates. */
        private fun trackVelocity(e: MotionEvent) {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                velocity?.recycle()
                velocity = VelocityTracker.obtain()
            }
            val tracker = velocity ?: return
            val raw = MotionEvent.obtain(e)
            raw.setLocation(e.rawX, e.rawY)
            tracker.addMovement(raw)
            raw.recycle()
            if (e.actionMasked == MotionEvent.ACTION_CANCEL) {
                tracker.recycle()
                velocity = null
            }
        }

        /**
         * Finger velocity at release in px/s, capped so a wild flick can't send the button flying.
         * The cap scales the whole vector, keeping its direction (aiming at the X depends on it).
         */
        private fun releaseVelocity(): Pair<Float, Float> {
            val tracker = velocity ?: return 0f to 0f
            tracker.computeCurrentVelocity(1000)
            var vx = tracker.xVelocity
            var vy = tracker.yVelocity
            tracker.recycle()
            velocity = null
            val speed = hypot(vx, vy)
            val max = MAX_RELEASE_VELOCITY_DP * density
            if (speed > max) {
                vx *= max / speed
                vy *= max / speed
            }
            return vx to vy
        }

        /**
         * Released while moving fast towards the target (Android bubbles' "fling to dismiss"): a fast
         * downward throw from above the target whose straight-line path crosses the target's height
         * right at it. A throw that is fast but aimed elsewhere just settles against an edge.
         */
        private fun isFlungAtTarget(vx: Float, vy: Float): Boolean {
            val t = target?.takeIf { dismissEnabled } ?: return false
            if (vy < DismissTarget.FLING_MIN_VELOCITY_DP * density) return false
            val cx = fingerX + baseW / 2f
            val cy = fingerY + baseH / 2f
            if (cy >= t.centerY) return false
            val xAtTarget = cx + vx * (t.centerY - cy) / vy
            return abs(xAtTarget - t.centerX) < DismissTarget.FLING_HALF_WIDTH_DP * density
        }

        /** Flung at the target: let the button fly into it, then turn off as if dropped there. */
        private fun flingToTarget(v: View) {
            dismissing = true
            magnetized = true
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            animateMagnet(1f, FLING_MS) { dismiss(v) }
        }

        /**
         * Centres the window on the finger position, pulled towards the target by [magnetProgress],
         * and scales / fades the button from its lifted drag look ([DRAG_SCALE]) towards its
         * held-on-target look by the same amount.
         */
        private fun placeButton() {
            val v = view ?: return
            val p = magnetProgress
            var cx = fingerX + baseW / 2f
            var cy = fingerY + baseH / 2f
            val t = target
            if (t != null && p > 0f) {
                cx += (t.centerX - cx) * p
                cy += (t.centerY - cy) * p
            }
            params.x = (cx - params.width / 2f).roundToInt()
            params.y = (cy - params.height / 2f).roundToInt()
            val scale = DRAG_SCALE + (magnetScale - DRAG_SCALE) * p
            v.scaleX = scale
            v.scaleY = scale
            v.alpha = 1f - (1f - DismissTarget.HELD_BUTTON_ALPHA) * p
            // On the X, the red ring takes the halo's place.
            haloFade = 1f - p
            layoutButton()
        }

        /** Drag over without turning off: drop the magnet and the target, leave the button at the finger. */
        private fun endDrag() {
            magnetAnim?.cancel()
            magnetAnim = null
            magnetized = false
            magnetProgress = 0f
            haloFade = 1f
            view?.let {
                it.centered = false
                it.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setInterpolator(DecelerateInterpolator())
                    .setDuration(BRIGHTEN_MS)
                    .start()
            }
            target?.magnet = 0f
            target?.hide()
            params.width = baseW
            params.height = baseH
            params.x = fingerX
            params.y = fingerY
        }

        /**
         * Released on the X: shrink the button into it, then turn the floating button off. The saved
         * side/height are left untouched, so it comes back where it was when turned on again.
         */
        private fun dismiss(v: View) {
            dismissing = true
            magnetAnim?.cancel()
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            target?.hide()
            v.animate()
                .scaleX(0f).scaleY(0f).alpha(0f)
                .setInterpolator(DecelerateInterpolator())
                .setDuration(DISMISS_MS)
                .withEndAction {
                    if (settings.showHints) {
                        Toast.makeText(this@FloatingButtonService, "Đã tắt nút nổi", Toast.LENGTH_SHORT).show()
                    }
                    turnOff()
                }
                .start()
        }

        /**
         * Picks the resting spot and glides there ([Settle]): the edge the button was thrown towards
         * (or the nearer one for a slow release), at the height its vertical momentum carries it to.
         * Saved once it lands.
         */
        private fun settleAndSave(vx: Float, vy: Float) {
            val screen = dragScreen
            val side = when {
                abs(vx) > SIDE_FLING_VELOCITY_DP * density ->
                    if (vx < 0) BubbleSettings.SIDE_LEFT else BubbleSettings.SIDE_RIGHT
                params.x + params.width / 2 < screen.x / 2 -> BubbleSettings.SIDE_LEFT
                else -> BubbleSettings.SIDE_RIGHT
            }
            val top = dragTop
            val maxY = (dragBottom - params.height).coerceAtLeast(top)
            val toY = (params.y + vy * GLIDE_SECONDS).roundToInt().coerceIn(top, maxY)
            val yFraction = if (maxY > top) (toY - top).toFloat() / (maxY - top) else 0f
            settings = settings.copy(side = side, yFraction = yFraction)
            view?.side = side
            cancelSettle()
            settle = Settle(dockedX(side, screen.x), toY, vx, vy, minY = top, maxY = maxY) {
                view?.setLayerType(View.LAYER_TYPE_NONE, null)
                // Lay out from the settings even if side and height are unchanged (then the prefs
                // write below is a no-op and the change listener never fires).
                applyLayout()
                TriggerConfig.prefs(this@FloatingButtonService).edit()
                    .putInt(BubbleSettings.KEY_SIDE, side)
                    .putFloat(BubbleSettings.KEY_Y, yFraction)
                    .apply()
            }.also { it.start() }
        }
    }

    companion object {
        const val ACTION_STOP = "com.ctsfast.action.STOP_BUBBLE"
        private const val CHANNEL_ID = "bubble"
        private const val NOTIFICATION_ID = 1
        private const val HIDE_TIMEOUT_MS = 200L
        /** The quick menu's close disc over the edge bar, which has no orb to cover. */
        private const val MENU_EDGE_DISC_DP = 44f
        /** The button fading out as the quick menu opens, and back as it closes. */
        private const val MENU_FADE_MS = 140L
        private const val MAGNET_MS = 140L
        private const val FLING_MS = 200L
        private const val DISMISS_MS = 160L

        // Touch feedback, all short view-property animations (nothing runs while the button is idle).
        /** Finger down: the orb squashes to this, like a drop of water... */
        private const val PRESS_SCALE_X = 0.9f
        private const val PRESS_SCALE_Y = 0.86f
        /** ...and springs back from it with this overshoot. */
        private const val BOUNCE_TENSION = 2.5f
        private const val BOUNCE_MS = 320L
        /** Back to full opacity this fast on a touch. */
        private const val BRIGHTEN_MS = 120L
        /** Lifted while dragged. */
        private const val DRAG_SCALE = 1.08f
        /** Dimmed to the idle opacity this long after the last touch, over [FADE_MS]. */
        private const val IDLE_DELAY_MS = 2000L
        private const val FADE_MS = 300L

        // Release glide (Settle): a slightly bouncy spring, about 0.35 s to come to rest.
        private const val SPRING_STIFFNESS = 350f
        private const val SPRING_DAMPING_RATIO = 0.68f
        private val SPRING_DAMPING = 2f * SPRING_DAMPING_RATIO * kotlin.math.sqrt(SPRING_STIFFNESS)
        /** How far vertical momentum carries the button: velocity × this many seconds. */
        private const val GLIDE_SECONDS = 0.12f
        /** Sideways speed (dp/s) above which the button goes to the edge it was thrown towards. */
        private const val SIDE_FLING_VELOCITY_DP = 500
        private const val MAX_RELEASE_VELOCITY_DP = 4000f

        @Volatile
        var running = false
            private set

        /** The running service, for [callFailed]; same process as the activity that calls it. */
        @Volatile
        private var current: FloatingButtonService? = null

        /**
         * "Nút nổi gọi CTS như mở app": the launcher's activity made the call and it failed. The
         * button, hidden for CTS, comes back now rather than after waiting for a CTS that never opens.
         */
        fun callFailed() {
            current?.let { s -> s.handler.post { s.showAgain() } }
        }

        /** startForeground() has been called: from here on stopService() cannot crash the app. */
        @Volatile
        var inForeground = false
            private set
    }
}
