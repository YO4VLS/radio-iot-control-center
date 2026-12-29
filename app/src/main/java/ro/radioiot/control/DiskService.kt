package ro.radioiot.control

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.*

/** Keeps a long disk task of [DiskJob] alive with the page closed and the screen off. The work itself stays in [DiskJob]. */
class DiskService : Service() {
    private var shown = 0L; private var last = ""; private var wake: PowerManager.WakeLock? = null
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    override fun onBind(i: Intent?): IBinder? = null
    @android.annotation.SuppressLint("WakelockTimeout") override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == STOP) { DiskJob.cancel(); if (instance == null) stopSelf(); return START_NOT_STICKY }
        try {
            channel(this); val n = notification()
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(NOTE, n)
            // The task may already have ended before Android started the service.
            if (!DiskJob.running) { finish(); return START_NOT_STICKY }
            instance = this
            if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RadioIoT:disk").apply { setReferenceCounted(false); acquire() }
            DiskJob.changed?.invoke(); DiagMonitor.wake(this)
        } catch (e: Exception) { AppLog.problem("STOCARE", "serviciu de fundal: ${e.message}"); finish() }
        return START_NOT_STICKY
    }
    private fun notification(): Notification {
        last = DiskJob.title + DiskJob.step
        val b = Notification.Builder(this, CHANNEL).setSmallIcon(applicationInfo.icon).setContentTitle(Tr.of(DiskJob.title)).setContentText(Tr.of(DiskJob.step)).setContentIntent(page(this))
            .setProgress(1000, DiskJob.part, false).setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE)
        // A write that must not be interrupted has no button.
        if (DiskJob.operation?.cancellable == true) b.addAction(Notification.Action.Builder(applicationInfo.icon, Tr.of("Oprește"), PendingIntent.getService(this, NOTE + 1, Intent(this, DiskService::class.java).setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build())
        return b.build()
    }
    /** At most once a second; Android drops notifications that come faster. */
    fun update() { val now = SystemClock.elapsedRealtime(); if (!DiskJob.running || now - shown < 1000 || last == DiskJob.title + DiskJob.step) return; shown = now; manager.notify(NOTE, notification()) }
    private fun finish() { if (instance === this) instance = null; wake?.let { runCatching { it.release() } }; wake = null; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    override fun onDestroy() { if (instance === this) instance = null; wake?.let { runCatching { it.release() } }; wake = null; super.onDestroy() }

    companion object {
        private const val STOP = "ro.radioiot.control.DISK_STOP"; private const val CHANNEL = "disk_work"; private const val NOTE = 7965
        /** Used on the main thread only. */
        @Volatile var instance: DiskService? = null; private set
        private fun channel(c: Context) = c.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Operații pe disc", NotificationManager.IMPORTANCE_LOW))
        private fun page(c: Context) = PendingIntent.getActivity(c, NOTE, Intent(c, MainActivity::class.java).putExtra("open_module", "USB Analyzer").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        /** Without the service the task still runs, as before, while the application is on screen. */
        fun begin(c: Context) { runCatching { c.startForegroundService(Intent(c, DiskService::class.java)) }.onFailure { AppLog.problem("STOCARE", "serviciu de fundal: ${it.message}") } }
        /** The result is announced only when nobody is looking at it. */
        fun ended(c: Context, title: String, result: String, away: Boolean) {
            val state = ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }
            val hidden = away || state.importance != ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            // Another task may have started meanwhile and keeps the service.
            if (!DiskJob.running) instance?.finish()
            if (hidden) runCatching { channel(c); c.getSystemService(NotificationManager::class.java).notify(NOTE + 2, Notification.Builder(c, CHANNEL).setSmallIcon(c.applicationInfo.icon).setContentTitle(Tr.of(title)).setContentText(Tr.of(result)).setStyle(Notification.BigTextStyle().bigText(Tr.of(result))).setContentIntent(page(c)).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()) }
        }
    }
}
