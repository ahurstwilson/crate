package app.crate.feature.sampler

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log

/**
 * Keeps a kit playing from Push 2 while the phone is locked. Android lets an app keep its sound
 * going with the screen off only while it shows a notification (a foreground service).
 *
 * Started by the kit screen while it's open and Push 2 is connected (it has to start while the
 * screen is on); stopped when you leave the kit or unplug Push 2. The work itself (sound and
 * Push 2) stays in the kit screen: this only tells Android to keep Crate awake.
 */
class PushService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val kit = intent?.getStringExtra(EXTRA_KIT) ?: "a kit"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Push 2 playing", NotificationManager.IMPORTANCE_LOW))
        val open = packageManager.getLaunchIntentForPackage(packageName)
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("Crate: Push 2 is playing $kit")
            .setContentText("Keeps working with the phone locked. Go back out of the kit to stop.")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply { if (open != null) setContentIntent(PendingIntent.getActivity(this@PushService, 0, open, PendingIntent.FLAG_IMMUTABLE)) }
            .build()
        runCatching { startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) }
            .onFailure { Log.w(TAG, "Couldn't keep Crate awake for Push 2", it); stopSelf() }
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL = "push_playing"
        private const val ID = 4
        private const val EXTRA_KIT = "kit"
        private const val TAG = "CratePush"

        fun start(context: Context, kit: String?) {
            runCatching { context.startForegroundService(Intent(context, PushService::class.java).putExtra(EXTRA_KIT, kit)) }
                .onFailure { Log.w(TAG, "Couldn't start the Push 2 service", it) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, PushService::class.java)) }
        }
    }
}
