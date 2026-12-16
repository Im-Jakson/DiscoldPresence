package com.discold.presence

import android.app.Activity
import android.content.Context

/**
 * Discord presence layer. Talks to the Discord Social SDK only through a native bridge and
 * reflection, so the app still builds and runs without the SDK (then [available] is false).
 * Presence is sent through the Discord app installed on this phone. No login, no token.
 */
object Presence {
    val available: Boolean by lazy {
        try { System.loadLibrary("discold_presence"); true } catch (_: Throwable) { false }
    }

    @JvmStatic private external fun nativeStart(appId: Long): Boolean
    @JvmStatic private external fun nativeUpdate(details: String, state: String, startMs: Long, timer: Boolean)
    @JvmStatic private external fun nativeClear()
    @JvmStatic private external fun nativeTick()
    @JvmStatic private external fun nativeLastResult(): String

    private var initDone = false
    private var initWithActivity = false
    private var startedId = 0L
    private var lastKey: String? = null
    private var lastSentAt = 0L

    /** Result of the last call into the SDK, for the Discord screen. */
    fun status(): String = when {
        !available -> "SDK not in this build"
        else -> try { nativeLastResult() } catch (_: Throwable) { "no result" }
    }

    @Synchronized
    private fun initSdk(ctx: Context): Boolean {
        if (!available) return false
        if (ctx is Activity && !initWithActivity) {
            try {
                Class.forName("com.discord.socialsdk.DiscordSocialSdkInit")
                    .getMethod("setEngineActivity", Activity::class.java).invoke(null, ctx)
                initWithActivity = true; initDone = true
            } catch (_: Throwable) { }
        }
        if (!initDone) {
            // No Activity (the background service restarted on its own): hand the SDK the app context.
            try {
                val app = ctx.applicationContext
                try {
                    Class.forName("com.discord.org.webrtc.ContextUtils")
                        .getMethod("initialize", Context::class.java).invoke(null, app)
                } catch (_: Throwable) { }
                val m = Class.forName("com.discord.socialsdk.DiscordSocialSdkInit")
                    .getDeclaredMethod("nativeSetContext", Context::class.java)
                m.isAccessible = true
                m.invoke(null, app)
                initDone = true
            } catch (_: Throwable) { return false }
        }
        return initDone
    }

    @Synchronized
    private fun ensureStarted(ctx: Context, store: Store): Boolean {
        if (!initSdk(ctx)) return false
        val id = store.appId.trim().toLongOrNull() ?: return false
        if (startedId != id) {
            if (!nativeStart(id)) return false
            startedId = id
            lastKey = null
        }
        return true
    }

    /** Called from the activity so the SDK gets a real Activity as soon as there is one. */
    fun attach(activity: Activity) {
        try { initSdk(activity) } catch (_: Throwable) { }
    }

    /** Called after every tracker sync: shows the current game on Discord, clears it when none is open. */
    @Synchronized
    fun push(ctx: Context, store: Store) {
        if (!available) return
        try {
            if (!store.presenceOn || !store.trackingOn) { clearNow(ctx, store); return }
            if (!ensureStarted(ctx, store)) return
            val pkg = store.curPkg
            if (pkg == null) { clearNow(ctx, store); nativeTick(); return }
            val key = "$pkg|${store.curStart}|${store.presenceName}|${store.presenceTimer}"
            val now = System.currentTimeMillis()
            val failed = status().startsWith("ERROR")
            if (key != lastKey || (failed && now - lastSentAt > 60_000L)) {
                val details = if (store.presenceName) store.curName else "a game"
                nativeUpdate(details, "via Discold", store.curStart, store.presenceTimer)
                lastKey = key
                lastSentAt = now
            }
            nativeTick()
        } catch (_: Throwable) { }
    }

    private fun clearNow(ctx: Context, store: Store) {
        if (lastKey == null) return
        if (!ensureStarted(ctx, store)) return
        nativeClear()
        lastKey = null
    }

    /** Test button on the Discord screen: shows a fixed test status for 30 seconds of ticks. */
    @Synchronized
    fun test(ctx: Context, store: Store): String {
        if (!available) return "SDK not in this build"
        return try {
            if (!ensureStarted(ctx, store)) return "Could not start (check the application ID)"
            nativeUpdate("Discold test", "via Discold", System.currentTimeMillis(), true)
            lastKey = "test"
            lastSentAt = System.currentTimeMillis()
            nativeTick()
            "Sent, check your Discord profile"
        } catch (t: Throwable) { "Failed: ${t.javaClass.simpleName}" }
    }

    fun tick() { if (available) try { nativeTick() } catch (_: Throwable) { } }
}
