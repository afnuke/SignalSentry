package com.defense.signalsentry

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * SignalSentry V0.3 foreground service — the background half of the watch.
 *
 * Why it exists (Bryan, Dec 12, 2026, field-testing V0.2.2 at the mall):
 * the scan data should be stored "before you need it." V0.2's auto scan ran
 * only while the app was open, so the watch stopped the moment the screen
 * closed. This service keeps the SAME engine (SentryCore's singleton — the
 * same notebook, history and verdict rules the screen uses) scanning at
 * the user-selected interval while the UI is closed.
 *
 * One persistent, quiet notification (GroundTruth house style): it says
 * the watch is on and what the last scan found. No sound, no vibration,
 * low importance. Tapping it opens the app. The UI's AUTO SCAN toggle is
 * the switch: on starts this service, off stops it. START_STICKY plus the
 * persisted auto-scan preference means a system restart of the service
 * resumes the watch instead of silently dropping it.
 */
class SentryService : Service() {

    private val engine: SentryEngine by lazy { SentryCore.engine(this) }

    private val stateListener: () -> Unit = { refreshNotification() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        engine.onStateChanged = stateListener
        startForegroundQuietly(buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Resume the watch if it was left on (the engine also restores the
        // persisted preference on first creation; this covers a service
        // restarted by the system into an already-running process).
        if (!engine.autoScanOn && engine.hasLocationPermission()) {
            val prefs = getSharedPreferences("signalsentry", MODE_PRIVATE)
            if (prefs.getBoolean("auto_scan_on", false)) {
                engine.setAutoScan(true)
            }
        }
        if (engine.autoScanOn && engine.scanCount == 0 && engine.hasLocationPermission()) {
            engine.scanCellNetwork()
        }
        refreshNotification()
        return START_STICKY
    }

    override fun onDestroy() {
        if (engine.onStateChanged === stateListener) {
            engine.onStateChanged = null
        }
        super.onDestroy()
    }

    private fun startForegroundQuietly(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            // If the platform refuses the foreground start (e.g. location
            // permission was revoked after the toggle), don't crash — the
            // engine's timer still runs while the process lives, and the
            // next UI visit surfaces the permission state honestly.
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Background watch",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows while SignalSentry is watching in the background."
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = when {
            engine.status == SentryStatus.NO_PERMISSION ->
                "Can't watch right now — location permission is off. Open the app to fix it."
            engine.scanCount == 0 ->
                "First scan is running…"
            else ->
                "Last scan ${engine.lastScanTimeText} — ${engine.headline()}"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_sentry)
            .setContentTitle("SignalSentry is watching")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun refreshNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildNotification())
    }

    companion object {
        private const val CHANNEL_ID = "sentry_watch"
        private const val NOTIFICATION_ID = 7301
    }
}
