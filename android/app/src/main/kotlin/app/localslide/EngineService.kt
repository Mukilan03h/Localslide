package app.localslide

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import app.localslide.core.Jobs

/** Keeps the process (and the server) alive while voices and slides are made, with a notification showing progress. */
class EngineService : Service() {
    private var wake: PowerManager.WakeLock? = null
    @Volatile private var running = true

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "quit") { running = false; stopSelf(); android.os.Process.killProcess(android.os.Process.myPid()); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("work", "Background work", NotificationManager.IMPORTANCE_LOW))
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        startForeground(1, note("Ready", -1), type)
        Thread(::watch, "localslide-notify").apply { isDaemon = true; start() }
        return START_STICKY
    }

    private fun note(text: String, pct: Int): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val quit = PendingIntent.getService(this, 1, Intent(this, EngineService::class.java).setAction("quit"), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "work").setSmallIcon(R.drawable.ic_note).setContentTitle("LocalSlide").setContentText(text)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Quit", quit).build())
            .apply { if (pct >= 0) setProgress(100, pct, false) }.build()
    }

    /** Mirror the running job into the notification, and hold a wake lock only while something runs. */
    private fun watch() {
        val nm = getSystemService(NotificationManager::class.java); var v = -1L; var last = ""
        val pm = getSystemService(PowerManager::class.java)
        while (running) {
            v = Jobs.changes(v, 30000)
            val j = Jobs.all().firstOrNull { it["state"] == "running" }
            val text = j?.let { "${it["title"]}: ${it["message"]}" } ?: "Ready"
            if (j != null && wake == null) wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "localslide:work").apply { acquire(6 * 3600_000L) }
            if (j == null) { wake?.let { if (it.isHeld) it.release() }; wake = null }
            if (text != last) { nm.notify(1, note(text, j?.let { ((it["progress"] as Double) * 100).toInt() } ?: -1)); last = text }
        }
    }

    override fun onDestroy() { running = false; wake?.let { if (it.isHeld) it.release() }; super.onDestroy() }
}
