package app.crate

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Gear test: records 10 seconds of what other apps are playing (Spotify, YouTube…), using
 * Android's screen-capture permission. Android requires this to run as a foreground service.
 */
class CaptureService : Service() {
    /** Result handed back to the test screen on the main thread. */
    data class Result(val file: File?, val peak: Float, val error: String?)

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("MissingPermission") // the test screen asks for the microphone permission first
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        val seconds = intent?.getIntExtra(EXTRA_SECONDS, 10) ?: 10

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Recording other apps", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("Crate is recording other apps' sound")
            .setContentText("Gear test, $seconds seconds")
            .setSmallIcon(android.R.drawable.presence_audio_online)
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        if (data == null) {
            finish(Result(null, 0f, "No permission data"))
            return START_NOT_STICKY
        }
        thread(name = "capture") {
            var projection: MediaProjection? = null
            val result = runCatching {
                val mpm = getSystemService(MediaProjectionManager::class.java)
                projection = mpm.getMediaProjection(code, data) ?: error("Android refused the capture")
                projection!!.registerCallback(object : MediaProjection.Callback() {}, Handler(Looper.getMainLooper()))
                val config = AudioPlaybackCaptureConfiguration.Builder(projection!!)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                val rate = 48_000
                val format = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()
                val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                val record = AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(maxOf(minBuf * 4, rate))
                    .setAudioPlaybackCaptureConfig(config)
                    .build()
                val name = "other-apps-" + java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.UK).format(java.util.Date()) + ".wav"
                val wav = WavFile(File(cacheDir, name), rate)
                val buf = ShortArray(4096)
                var total = 0L
                var peak = 0
                record.startRecording()
                try {
                    while (total < rate.toLong() * 2 * seconds) {
                        val n = record.read(buf, 0, buf.size)
                        if (n < 0) error("Recording stopped (error $n)")
                        for (i in 0 until n) peak = maxOf(peak, abs(buf[i].toInt()))
                        wav.write16(buf, n)
                        total += n
                    }
                } finally {
                    record.stop(); record.release()
                    wav.finish()
                }
                Result(wav.file, peak / 32768f, null)
            }.getOrElse {
                Log.e(TAG, "Capture failed", it)
                Result(null, 0f, it.message ?: it.toString())
            }
            runCatching { projection?.stop() }
            finish(result)
        }
        return START_NOT_STICKY
    }

    private fun finish(result: Result) {
        Handler(Looper.getMainLooper()).post {
            listener?.invoke(result)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    companion object {
        private const val TAG = "CrateCapture"
        private const val CHANNEL = "capture"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        private const val EXTRA_SECONDS = "seconds"

        /** Set by the test screen; called on the main thread. */
        var listener: ((Result) -> Unit)? = null

        fun start(context: Context, resultCode: Int, data: Intent, seconds: Int = 10) {
            context.startForegroundService(Intent(context, CaptureService::class.java).apply {
                putExtra(EXTRA_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
                putExtra(EXTRA_SECONDS, seconds)
            })
        }
    }
}
