// SPDX-License-Identifier: GPL-3.0-or-later
// Trigger mechanism adapted from MiCTS (https://github.com/parallelcc/MiCTS, GPL-3.0).
package com.ctsfast.trigger

import android.annotation.SuppressLint
import android.os.Build
import android.os.Bundle
import android.os.DeadObjectException
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

const val TAG = "CTSFast"

/** Result of one binder call. [t1]/[t2] are `SystemClock.uptimeMillis()` right before/after the call. */
class TriggerOutcome(
    val success: Boolean,
    val error: Throwable?,
    /** Time this trigger spent waiting for the binder/proxy/Method resolve; 0 when the cache was hot. */
    val resolveMs: Long,
    val t1: Long,
    val t2: Long,
)

/**
 * Calls `IVoiceInteractionManagerService.showSessionFromSession` through a cached binder proxy.
 *
 * The binder, the Stub proxy and the resolved [Method] are looked up once per process and reused.
 * The overload is chosen at runtime from whatever the ROM's interface declares, so Android 15/16 and
 * vendor ROMs that add or reorder parameters keep working.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
object CtsTrigger {
    private const val METHOD_NAME = "showSessionFromSession"
    private const val IFACE = "com.android.internal.app.IVoiceInteractionManagerService"

    private class Resolved(
        val proxy: Any,
        val method: Method,
        val paramTypes: Array<Class<*>>,
        val candidates: List<Method>,
        val lookupVia: String,
        val getServiceMs: Long,
        val asInterfaceMs: Long,
        val methodLookupMs: Long,
    ) {
        // Built lazily: string formatting is measurable on a cold process and is not needed to fire.
        val signature: String by lazy { describe(method) }
    }

    @Volatile
    private var resolved: Resolved? = null

    /** Set by [resolve], logged later by [flushResolveLog] so logging stays off the hot path. */
    @Volatile
    private var pendingResolveLog: Resolved? = null

    /** Human readable signature of the overload in use, or null if not resolved yet. */
    val signature: String? get() = resolved?.signature

    private val preparing = AtomicBoolean(false)

    /**
     * Resolves the cache on a short-lived background thread, unless it is already resolved or a
     * resolve is in flight. The single entry point for prewarming (app start, tile, floating button,
     * floating button), so no caller ever blocks its main thread on reflection.
     */
    fun prepareAsync() {
        if (resolved != null || !preparing.compareAndSet(false, true)) return
        Thread({
            try {
                resolve()
                flushResolveLog()
            } catch (t: Throwable) {
                // Not fatal: trigger() resolves lazily and retries (e.g. VIMS not up yet at boot).
                Log.e(TAG, "prepare failed", t)
            } finally {
                preparing.set(false)
            }
        }, "cts-prewarm").start()
    }

    /** Logs the signature found and the resolve breakdown, once per resolve. */
    fun flushResolveLog() {
        val r = pendingResolveLog ?: return
        pendingResolveLog = null
        Log.i(
            TAG,
            "resolved ${r.signature} via ${r.lookupVia} (getService=${r.getServiceMs}ms " +
                "asInterface=${r.asInterfaceMs}ms methodLookup=${r.methodLookupMs}ms, SDK ${Build.VERSION.SDK_INT}); " +
                "candidates: ${r.candidates.joinToString { describe(it) }}"
        )
    }

    /** Fires Circle to Search. Never throws: any failure is reported through [TriggerOutcome]. */
    fun trigger(entryPoint: Int, flags: Int, attributionTag: String?): TriggerOutcome =
        showSession(entryPoint, flags, attributionTag)

    /**
     * Opens the default assistant's own panel instead of CTS: with Gemini as the assistant, the
     * "Ask Gemini" sheet (with its "Ask about screen" chip and the Live button) that a long press of the
     * power key shows. The very same binder call, only without `omni.entry_point`: that key is what
     * makes the Google app open Circle to Search; without it the session is the plain assistant one
     * (MiCTS's "VISTrigger" flavour works this way). Never throws.
     */
    fun showAssistant(flags: Int, attributionTag: String?): TriggerOutcome =
        showSession(null, flags, attributionTag)

    /** [entryPoint] null = the assistant's own session (no `omni.entry_point`). */
    private fun showSession(entryPoint: Int?, flags: Int, attributionTag: String?): TriggerOutcome {
        var resolveMs = 0L
        var t1 = SystemClock.uptimeMillis()
        try {
            var r = resolved
            if (r == null) {
                r = resolve()
                val now = SystemClock.uptimeMillis()
                resolveMs = now - t1
                t1 = now
            }
            val ok = try {
                call(r, entryPoint, flags, attributionTag)
            } catch (e: InvocationTargetException) {
                if (e.cause !is DeadObjectException) throw e
                // system_server side went away (e.g. VIMS restarted): drop the stale proxy and retry once.
                Log.w(TAG, "binder dead, re-resolving", e.cause)
                resolved = null
                val start = SystemClock.uptimeMillis()
                val fresh = resolve()
                resolveMs += SystemClock.uptimeMillis() - start
                t1 = SystemClock.uptimeMillis()
                call(fresh, entryPoint, flags, attributionTag)
            }
            val t2 = SystemClock.uptimeMillis()
            if (!ok) Log.w(TAG, "$METHOD_NAME returned false")
            return TriggerOutcome(ok, null, resolveMs, t1, t2)
        } catch (t: Throwable) {
            val t2 = SystemClock.uptimeMillis()
            val cause = (t as? InvocationTargetException)?.targetException ?: t
            Log.e(TAG, "trigger failed", cause)
            return TriggerOutcome(false, cause, resolveMs, t1, t2)
        }
    }

    private fun call(r: Resolved, entryPoint: Int?, flags: Int, attributionTag: String?): Boolean {
        val bundle = Bundle(2).apply {
            putLong("invocation_time_ms", SystemClock.elapsedRealtime())
            if (entryPoint != null) putInt("omni.entry_point", entryPoint)
        }
        val args = buildArgs(r.paramTypes, bundle, flags, attributionTag)
        return r.method.invoke(r.proxy, *args) as? Boolean ?: false
    }

    /**
     * Fills arguments by type: first param is the session token (null), the Bundle gets [bundle], the
     * first int gets [flags], the first String gets [attributionTag]. Anything a vendor ROM adds
     * beyond that receives a neutral default.
     */
    private fun buildArgs(types: Array<Class<*>>, bundle: Bundle, flags: Int, tag: String?): Array<Any?> {
        var intUsed = false
        var stringUsed = false
        return Array(types.size) { i ->
            val type = types[i]
            when {
                i == 0 && type == IBinder::class.java -> null
                type == Bundle::class.java -> bundle
                type == Integer.TYPE -> if (!intUsed) flags.also { intUsed = true } else 0
                type == String::class.java -> if (!stringUsed) tag.also { stringUsed = true } else null
                type == java.lang.Boolean.TYPE -> false
                type == java.lang.Long.TYPE -> 0L
                else -> null
            }
        }
    }

    @Synchronized
    private fun resolve(): Resolved {
        resolved?.let { return it }
        val start = SystemClock.uptimeMillis()

        val binder = staticMethod(Class.forName("android.os.ServiceManager"), "getService", String::class.java)
            .invoke(null, "voiceinteraction") as? IBinder
            ?: throw IllegalStateException("ServiceManager.getService(\"voiceinteraction\") returned null")
        val tBinder = SystemClock.uptimeMillis()
        val proxy = staticMethod(Class.forName("$IFACE\$Stub"), "asInterface", IBinder::class.java)
            .invoke(null, binder)
            ?: throw IllegalStateException("IVoiceInteractionManagerService.Stub.asInterface returned null")
        val tProxy = SystemClock.uptimeMillis()

        // Exempt just this interface from the hidden-API policy, then use ordinary reflection: one
        // native getDeclaredMethods call. Measured faster than HiddenApiBypass.getDeclaredMethods,
        // which walks every ArtMethod through MethodHandles; that scan remains as the fallback.
        val iface = Class.forName(IFACE)
        val arity = wantedArity()
        var via = "exemption"
        var candidates = if (HiddenApiBypass.addHiddenApiExemptions("L" + IFACE.replace('.', '/'))) {
            iface.declaredMethods.filter { it.name == METHOD_NAME }
        } else {
            emptyList()
        }
        if (candidates.none { it.parameterTypes.size == arity }) {
            via = "HiddenApiBypass scan"
            candidates = HiddenApiBypass.getDeclaredMethods(iface)
                .filterIsInstance<Method>()
                .filter { it.name == METHOD_NAME }
        }
        if (candidates.isEmpty()) throw NoSuchMethodException("$IFACE.$METHOD_NAME not found on this ROM")

        val method = if (candidates.size == 1) candidates[0] else pickOverload(candidates, arity)
        method.isAccessible = true
        val end = SystemClock.uptimeMillis()
        val r = Resolved(
            proxy, method, method.parameterTypes, candidates, via,
            getServiceMs = tBinder - start, asInterfaceMs = tProxy - tBinder, methodLookupMs = end - tProxy,
        )
        resolved = r
        pendingResolveLog = r
        return r
    }

    private fun wantedArity() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) 4 else 3

    /** Prefers the overload whose arity matches this Android version, then the closest type match. */
    private fun pickOverload(candidates: List<Method>, arity: Int): Method {
        val expected = arrayOf(IBinder::class.java, Bundle::class.java, Integer.TYPE, String::class.java)
        return candidates.maxBy { m ->
            val types = m.parameterTypes
            var score = 0
            if (types.size == arity) score += 100
            if (Bundle::class.java !in types) score -= 1000
            types.forEachIndexed { i, t -> if (i < expected.size && expected[i] == t) score += 10 }
            score
        }
    }

    private fun describe(m: Method): String =
        m.parameterTypes.joinToString(prefix = "${m.name}(", postfix = ")") { it.simpleName }

    private fun staticMethod(cls: Class<*>, name: String, vararg types: Class<*>): Method = try {
        cls.getMethod(name, *types)
    } catch (_: NoSuchMethodException) {
        // Some ROMs/SDK levels block the plain reflective lookup; the bypass can still see it.
        HiddenApiBypass.getDeclaredMethod(cls, name, *types).apply { isAccessible = true }
    }
}
