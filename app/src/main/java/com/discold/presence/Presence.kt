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
    @JvmStatic private external fun nativeUpdate(name: String, details: String, state: String, startMs: Long, timer: Boolean, imageUrl: String)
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
            val now = System.currentTimeMillis()
            val icon = store.iconUrl(pkg)
            if (icon == null && store.iconRetryDue(pkg)) fetchIcon(ctx, store, pkg)
            val state = todayText(store, pkg, now)
            val key = "$pkg|${store.curStart}|${store.presenceName}|${store.presenceTimer}|$state|${icon ?: ""}"
            val failed = status().startsWith("ERROR")
            if (key != lastKey || (failed && now - lastSentAt > 60_000L)) {
                val title = if (store.presenceName) store.curName else "a game"
                nativeUpdate(title, state, "", store.curStart, store.presenceTimer, if (store.presenceName) icon ?: "" else "")
                lastKey = key
                lastSentAt = now
            }
            nativeTick()
        } catch (_: Throwable) { }
    }

    /** "1h 02m today" for the game that is open now (finished sessions plus the running one). */
    private fun todayText(store: Store, pkg: String, now: Long): String {
        val c = java.util.Calendar.getInstance()
        c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0)
        c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0)
        val day = c.timeInMillis
        var ms = 0L
        for (x in store.sessions()) if (x.pkg == pkg && x.end > day) ms += x.end - maxOf(x.start, day)
        if (store.curStart > 0) ms += now - maxOf(store.curStart, day)
        val m = (ms / 60_000L).toInt()
        val h = m / 60
        return if (h > 0) "${h}h ${"%02d".format(m % 60)}m today" else "${maxOf(m, 0)}m today"
    }

    private val fetching = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Looks the game's real icon up on Google Play (public page) once, in the background, and caches it. */
    private fun fetchIcon(ctx: Context, store: Store, pkg: String) {
        if (!fetching.add(pkg)) return
        Thread {
            var found: String? = null
            try {
                val u = java.net.URL("https://play.google.com/store/apps/details?id=$pkg&hl=en")
                val con = (u.openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 8000; readTimeout = 8000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
                    setRequestProperty("Accept-Language", "en")
                }
                if (con.responseCode == 200) {
                    val html = con.inputStream.bufferedReader().use { it.readText() }
                    val m = Regex("""property="og:image"\s+content="([^"]+)"""").find(html)
                        ?: Regex("""content="([^"]+)"\s+property="og:image"""").find(html)
                        ?: Regex("""itemprop="image"[^>]*?src="([^"]+)"""").find(html)
                    val raw = m?.groupValues?.get(1)?.replace("&amp;", "&")
                    if (raw != null && raw.startsWith("https://")) {
                        found = raw.replace(Regex("=[swh]\\d+[^=]*$"), "") + "=s512-rw"
                    }
                }
                con.disconnect()
            } catch (_: Throwable) { }
            store.setIconUrl(pkg, found)
            fetching.remove(pkg)
            lastKey = null // send again, now with the icon
        }.start()
    }

    /** What the Discord screen shows for the icon of the current game. */
    fun iconStatus(store: Store): String {
        val pkg = store.curPkg ?: return "Shown while a game is open"
        return if (store.iconUrl(pkg) != null) "Game icon found" else "No icon (not on Google Play)"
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
            nativeUpdate("Discold test", "Presence test", "", System.currentTimeMillis(), true, "")
            lastKey = "test"
            lastSentAt = System.currentTimeMillis()
            nativeTick()
            "Sent, check your Discord profile"
        } catch (t: Throwable) { "Failed: ${t.javaClass.simpleName}" }
    }

    fun tick() { if (available) try { nativeTick() } catch (_: Throwable) { } }
}
