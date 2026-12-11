package app.crate.feature.records

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder

/**
 * Keeps the Discogs import going while the phone is locked or Crate is in the background.
 * Android cuts the internet off for background apps to save battery; a foreground service
 * (with its notification) is how an app says "I'm still working, please keep me online".
 */
class ImportService : Service() {
    private val onChange: () -> Unit = { update() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Discogs import", NotificationManager.IMPORTANCE_LOW))
        startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        RecordsRepo.listen(onChange)
        update()
        return START_NOT_STICKY
    }

    /** Android 15 and later allow this kind of service about 6 hours a day; stop cleanly when that runs out. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        DiscogsImport.stop()
        BulkLookup.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        RecordsRepo.unlisten(onChange)
        super.onDestroy()
    }

    private fun notification(): Notification {
        val lookup = BulkLookup.running
        val done = if (lookup) BulkLookup.done else DiscogsImport.done
        val total = if (lookup) BulkLookup.total else DiscogsImport.total
        val progress = if (total > 0) " ($done of $total)" else ""
        val open = packageManager.getLaunchIntentForPackage(packageName)
        return Notification.Builder(this, CHANNEL)
            .setContentTitle((if (lookup) "Crate is looking up BPMs" else "Crate is importing your Discogs records") + progress)
            .setContentText(if (lookup) BulkLookup.status else DiscogsImport.status)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (total > 0) setProgress(total, done, false)
                if (open != null) setContentIntent(android.app.PendingIntent.getActivity(
                    this@ImportService, 0, open, android.app.PendingIntent.FLAG_IMMUTABLE,
                ))
            }
            .build()
    }

    private fun update() {
        if (!DiscogsImport.running && !BulkLookup.running) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        getSystemService(NotificationManager::class.java).notify(ID, notification())
    }

    private companion object {
        const val CHANNEL = "discogs_import"
        const val ID = 2
    }
}
