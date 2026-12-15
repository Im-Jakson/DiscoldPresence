package com.discold.presence

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/**
 * Polls Android's usage events every few seconds and records play sessions for the
 * games the user switched on. Runs as a foreground service so the phone keeps it alive.
 */
class TrackerService : Service() {
    private lateinit var store: Store
    private val handler = Handler(Looper.getMainLooper())
    private var lastQuery = 0L
    private var fg: String? = null
    private var fgSince = 0L

    private val tick = object : Runnable {
        override fun run() {
            try { poll() } catch (_: Exception) { }
            handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Game tracking", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val n = buildNotification("Watching for your games")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        if (store.curPkg != null) endSession(store.curLastSeen)
        super.onDestroy()
    }

    private fun buildNotification(text: String): Notification {
        val open = android.app.PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL)
                else Notification.Builder(this)
        return b.setContentTitle("Discold")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    @Suppress("DEPRECATION")
    private fun poll() {
        val now = System.currentTimeMillis()
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val from = if (lastQuery == 0L) now - 12L * 3600_000 else lastQuery - 1000
        val events = usm.queryEvents(from, now)
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                    if (fg != e.packageName) { fg = e.packageName; fgSince = e.timeStamp }
                }
                UsageEvents.Event.MOVE_TO_BACKGROUND -> if (fg == e.packageName) fg = null
            }
        }
        lastQuery = now

        val current = fg
        val active = current != null && current != packageName && current in store.tracked
        if (active && current != null) {
            if (store.curPkg != current) {
                if (store.curPkg != null) endSession(now)
                store.curPkg = current
                store.curName = labelOf(current)
                store.curStart = if (fgSince in 1..now) fgSince else now
                updateNotification("Playing ${store.curName}")
            }
            store.curLastSeen = now
        } else if (store.curPkg != null && now - store.curLastSeen > GRACE_MS) {
            endSession(store.curLastSeen)
            updateNotification("Watching for your games")
        }
    }

    private fun endSession(end: Long) {
        val pkg = store.curPkg ?: return
        val start = store.curStart
        if (end - start >= MIN_SESSION_MS) store.addSession(Session(pkg, store.curName, start, end))
        store.clearCurrent()
    }

    private fun labelOf(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Exception) { pkg }

    companion object {
        const val CHANNEL = "tracking"
        const val NOTIF_ID = 17
        const val POLL_MS = 5000L
        const val GRACE_MS = 30_000L
        const val MIN_SESSION_MS = 10_000L
    }
}
