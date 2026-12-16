package com.discold.presence

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import org.json.JSONObject

/**
 * Rebuilds play sessions from Android's usage-event history. Because it replays events since the
 * last run and keeps its state on disk, it still records correctly when the background service was
 * killed by the phone, and other apps or overlays on top of a game do not end the session.
 */
object Engine {
    private const val FIRST_LOOKBACK_MS = 48L * 3600_000L

    private const val T_RESUMED = 1          // ACTIVITY_RESUMED / MOVE_TO_FOREGROUND
    private const val T_PAUSED = 2           // ACTIVITY_PAUSED / MOVE_TO_BACKGROUND (used below API 29)
    private const val T_SCREEN_OFF = 16      // SCREEN_NON_INTERACTIVE
    private const val T_STOPPED = 23         // ACTIVITY_STOPPED (API 29+)
    private const val T_SHUTDOWN = 26        // DEVICE_SHUTDOWN

    private fun parse(json: String): HashMap<String, Long> {
        val m = HashMap<String, Long>()
        try {
            val o = JSONObject(json)
            for (k in o.keys()) m[k] = o.getLong(k)
        } catch (_: Exception) { }
        return m
    }

    private fun dump(m: Map<String, Long>): String {
        val o = JSONObject()
        for ((k, v) in m) o.put(k, v)
        return o.toString()
    }

    private fun label(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    @Synchronized
    fun sync(ctx: Context) {
        val store = Store(ctx)
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val tracked = store.tracked
        val graceMs = store.graceMs
        val minMs = store.minSessionMs
        val resumed = parse(store.resumedJson)
        val open = parse(store.openJson)
        val from = if (store.processedUntil == 0L) now - FIRST_LOOKBACK_MS else store.processedUntil - 2000L
        val stopType = if (Build.VERSION.SDK_INT >= 29) T_STOPPED else T_PAUSED

        fun close(pkg: String, end: Long) {
            val start = open.remove(pkg) ?: return
            if (end - start >= minMs) store.addSession(Session(pkg, label(ctx, pkg), start, end))
        }

        val events = usm.queryEvents(from, now)
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val type = e.eventType
            val ts = e.timeStamp
            if (type == T_RESUMED) {
                val pkg = e.packageName ?: continue
                val key = pkg + "/" + (e.className ?: "")
                if (!resumed.containsKey(key)) resumed[key] = ts
                if (pkg in tracked && !open.containsKey(pkg)) {
                    open[pkg] = store.popRecent(pkg, ts, graceMs) ?: ts
                }
            } else if (type == stopType) {
                val pkg = e.packageName ?: continue
                resumed.remove(pkg + "/" + (e.className ?: ""))
                if (resumed.keys.none { it.startsWith("$pkg/") }) close(pkg, ts)
            } else if (type == T_SCREEN_OFF || type == T_SHUTDOWN) {
                for (p in open.keys.toList()) close(p, ts)
                resumed.clear()
            }
        }

        for (p in open.keys.toList()) if (p !in tracked) close(p, now)

        val live = open.entries.maxByOrNull { it.value }
        if (live != null) {
            store.curPkg = live.key
            store.curName = label(ctx, live.key)
            store.curStart = live.value
            store.curLastSeen = now
        } else {
            store.clearCurrent()
        }
        store.resumedJson = dump(resumed)
        store.openJson = dump(open)
        store.processedUntil = now
        store.lastSync = now
        Presence.push(ctx, store)
    }

    /** Called when the user pauses tracking: end any open session now and forget the replay state. */
    @Synchronized
    fun pause(ctx: Context) {
        val store = Store(ctx)
        val open = parse(store.openJson)
        val now = System.currentTimeMillis()
        for ((pkg, start) in open) {
            if (now - start >= store.minSessionMs) store.addSession(Session(pkg, label(ctx, pkg), start, now))
        }
        store.openJson = "{}"
        store.resumedJson = "{}"
        store.clearCurrent()
        Presence.push(ctx, store)
    }

    /** Called when tracking is switched back on: do not record the time while it was paused. */
    @Synchronized
    fun resume(ctx: Context) {
        val store = Store(ctx)
        store.openJson = "{}"
        store.resumedJson = "{}"
        store.processedUntil = System.currentTimeMillis()
    }
}
