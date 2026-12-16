package com.discold.presence

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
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
    private var shown: String? = null

    private val tick = object : Runnable {
        override fun run() {
            try {
                Engine.sync(this@TrackerService)
                val cur = store.curPkg
                if (cur != shown) {
                    shown = cur
                    updateNotification(if (cur != null) "Playing ${store.curName}" else "Watching for your games")
                }
            } catch (_: Exception) { }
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
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_QUIET, "Game tracking (quiet)", NotificationManager.IMPORTANCE_MIN)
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
        super.onDestroy()
    }

    private fun buildNotification(text: String): Notification {
        val open = android.app.PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, if (store.showNotif) CHANNEL else CHANNEL_QUIET)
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

    companion object {
        const val CHANNEL = "tracking"
        const val CHANNEL_QUIET = "tracking_quiet"
        const val NOTIF_ID = 17
        const val POLL_MS = 5000L
    }
}
