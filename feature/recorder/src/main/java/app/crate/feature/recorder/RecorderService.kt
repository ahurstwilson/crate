package app.crate.feature.recorder

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.util.Log
import app.crate.core.audio.AudioDevices
import app.crate.core.audio.AudioEngine
import app.crate.core.storage.GrowingWav
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Records in the background, so it carries on with the screen off or another app open.
 *
 * Crash-safe: the sound goes straight into the WAV in the user's folder as it arrives, and every
 * 2 seconds the file's header is updated and everything is forced out to storage. The tracklist is
 * saved each time it changes, and the length every 30 seconds. If the app or phone dies, the
 * recording is repaired the next time Recorder or Crate opens: at most a couple of seconds are lost.
 *
 * If the 2i2 drops out (cable knocked, hub unplugged), a "sound dropped out" line goes in the
 * tracklist and recording carries on in the same file as soon as the 2i2 is back.
 */
class RecorderService : Service() {

    /** What the screens show while recording. Counters are written by the recording thread. */
    class Live(val source: String, val device: String, val sampleRate: Int, val name: String) {
        @Volatile var folder: String? = null
        @Volatile var frames = 0L
        @Volatile var meterL = 0f
        @Volatile var meterR = 0f
        @Volatile var peak = 0f
        @Volatile var clips = 0
        /** Set while something's wrong but recording goes on, e.g. "2i2 unplugged". */
        @Volatile var problem: String? = null
        @Volatile var saving = false
        /** How loud it is (see [LoudnessMeter]): fed by the recording thread, read by the screen. */
        val meter = LoudnessMeter(sampleRate, 2)
        /** The recording itself: change it on the main thread only, through the companion's functions. */
        var recording: Recording? = null
        private val secondPeaks = FloatArray(30)
        private var secondIndex = -1L

        val elapsedMs: Long get() = frames * 1000 / sampleRate

        /** The loudest moment in the last 30 seconds. */
        fun peakLast30(): Float = secondPeaks.max()

        internal fun addPeak(l: Float, r: Float) {
            meterL = maxOf(meterL, l)
            meterR = maxOf(meterR, r)
            val p = maxOf(l, r)
            peak = maxOf(peak, p)
            val second = frames / sampleRate
            if (second != secondIndex) {
                secondIndex = second
                secondPeaks[(second % secondPeaks.size).toInt()] = 0f
            }
            val i = (second % secondPeaks.size).toInt()
            secondPeaks[i] = maxOf(secondPeaks[i], p)
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "recorder-save") }
    private lateinit var store: RecordingStore
    @Volatile private var item: RecordingStore.Item? = null
    @Volatile private var stopping = false
    private var worker: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var projection: MediaProjection? = null

    private val periodicSave = object : Runnable {
        override fun run() {
            saveSoon()
            main.postDelayed(this, SAVE_EVERY_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        store = RecordingStore(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { requestStop("Stopped"); return START_NOT_STICKY }
            ACTION_START -> Unit
            else -> { stopSelf(); return START_NOT_STICKY }
        }
        if (live != null) return START_NOT_STICKY // already recording
        stopping = false
        val source = intent.getStringExtra(EXTRA_SOURCE) ?: Recording.MIXER
        val name = intent.getStringExtra(EXTRA_NAME) ?: defaultName()
        val device = intent.getStringExtra(EXTRA_DEVICE) ?: Recording.sourceName(source)
        val l = Live(source, device, RATE, name)
        live = l
        startRequestedAt = 0
        lastError = null
        lastFinished = null

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW))
        val type = if (source == Recording.APPS) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        else ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        startForeground(NOTIFICATION_ID, notification(l), type)

        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "crate:recorder")
            .apply { acquire(MAX_HOURS * 3_600_000L) }

        val resultCode = intent.getIntExtra(EXTRA_CODE, 0)
        @Suppress("DEPRECATION")
        val data: Intent? = intent.getParcelableExtra(EXTRA_DATA)
        val inputId = intent.getIntExtra(EXTRA_INPUT, 0)
        val outputId = intent.getIntExtra(EXTRA_OUTPUT, 0)
        worker = thread(name = "recorder") { record(l, inputId, outputId, resultCode, data) }
        main.postDelayed(periodicSave, SAVE_EVERY_MS)
        return START_NOT_STICKY
    }

    // ------------------------------------------------------------------ recording thread

    private fun record(l: Live, inputId: Int, outputId: Int, resultCode: Int, data: Intent?) {
        var wav: GrowingWav? = null
        var pfd: ParcelFileDescriptor? = null
        val error = runCatching {
            val rec = Recording(source = l.source, device = l.device, sampleRate = l.sampleRate)
            val (created, file) = store.create(l.name, rec)
            item = created
            l.folder = created.folderName
            main.post { l.recording = rec }
            pfd = contentResolver.openFileDescriptor(file.uri, "rw") ?: error("Couldn't open the recording file")
            wav = GrowingWav(FileOutputStream(pfd!!.fileDescriptor).channel, l.sampleRate)
            Log.i(TAG, "Recording ${l.source} (${l.device}) to Projects/${created.folderName}/audio/${rec.file}")
            if (l.source == Recording.APPS) recordApps(l, wav!!, resultCode, data)
            else recordEngine(l, wav!!, inputId, outputId)
        }.exceptionOrNull()
        if (error != null) Log.e(TAG, "Recording failed", error)
        runCatching { wav?.close() }.onFailure { Log.e(TAG, "Couldn't finish the file", it) }
        runCatching { pfd?.close() }
        if (l.source != Recording.APPS) AudioEngine.stopStreams()
        Log.i(TAG, "Recording ended: ${Tracklist.time(l.elapsedMs)}, peak ${AudioEngine.dbText(l.peak)}, clips ${l.clips}")
        main.post { finish(l, error?.let { it.message ?: it.toString() }) }
    }

    /** The 2i2 or the phone mic, through the audio engine. */
    private fun recordEngine(l: Live, wav: GrowingWav, inputId: Int, outputId: Int) {
        AudioEngine.startStreams(inputId, outputId, withInput = true)?.let { error("Couldn't start the sound: $it") }
        AudioEngine.recordStart()
        val buf = FloatArray(16_384)
        var lastData = System.currentTimeMillis()
        var lastCheck = 0L
        var lastSync = lastData
        while (!stopping) {
            val n = AudioEngine.recordRead(buf)
            val now = System.currentTimeMillis()
            if (n > 0) {
                if (!write(l, wav, buf, n)) break
                lastData = now
            } else {
                Thread.sleep(10)
            }
            if (now - lastCheck > 250) {
                lastCheck = now
                val s = AudioEngine.status()
                val why = when {
                    s.disconnected -> "the sound device was unplugged or switched"
                    !s.running -> "the sound stopped"
                    now - lastData > 3000 -> "no sound arrived for 3 seconds"
                    else -> null
                }
                if (why != null) {
                    reconnect(l, why)
                    lastData = System.currentTimeMillis()
                }
            }
            if (now - lastSync > SYNC_EVERY_MS) { wav.sync(); lastSync = now }
        }
        AudioEngine.recordStop()
    }

    /** Marks the dropout, then waits for the 2i2 (or mic) and carries on into the same file. */
    private fun reconnect(l: Live, why: String) {
        val at = l.elapsedMs
        Log.w(TAG, "Dropout at ${Tracklist.time(at)}: $why")
        main.post { addEntry(Entry(at, Entry.DROPOUT, title = why)) }
        AudioEngine.recordStop()
        AudioEngine.stopStreams()
        var tries = 0
        while (!stopping) {
            l.problem = if (l.source == Recording.MIXER) "Sound stopped ($why). Waiting for the 2i2: recording carries on when it's back."
            else "Sound stopped ($why). Trying again…"
            Thread.sleep(1000)
            tries++
            val (input, output) = devicesFor(this, l.source)
            if (l.source == Recording.MIXER && input == null) continue
            val error = AudioEngine.startStreams(input?.id ?: 0, output?.id ?: 0, withInput = true)
            if (error == null) {
                AudioEngine.recordStart()
                Log.i(TAG, "Carrying on after the dropout (${tries} s)")
                l.problem = null
                return
            }
            Log.w(TAG, "Restart failed: $error")
        }
    }

    /** Other apps' sound (YouTube, Bandcamp…), through Android's screen-capture permission. */
    @SuppressLint("MissingPermission") // the screen asks for the microphone permission first
    private fun recordApps(l: Live, wav: GrowingWav, resultCode: Int, data: Intent?) {
        if (data == null) error("No permission to capture other apps")
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val p = mpm.getMediaProjection(resultCode, data) ?: error("Android refused the capture")
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (!stopping) { Log.w(TAG, "Android stopped the capture"); requestStop("Android stopped the capture") }
            }
        }, main)
        val config = AudioPlaybackCaptureConfiguration.Builder(p)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(l.sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minBuf = AudioRecord.getMinBufferSize(l.sampleRate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val record = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minBuf * 4, l.sampleRate * 4))
            .setAudioPlaybackCaptureConfig(config)
            .build()
        val shorts = ShortArray(4096)
        val floats = FloatArray(4096)
        var lastSync = System.currentTimeMillis()
        record.startRecording()
        try {
            while (!stopping) {
                val n = record.read(shorts, 0, shorts.size)
                if (n < 0) error("Capture stopped (error $n)")
                for (i in 0 until n) floats[i] = shorts[i] / 32768f
                if (n > 0 && !write(l, wav, floats, n)) break
                val now = System.currentTimeMillis()
                if (now - lastSync > SYNC_EVERY_MS) { wav.sync(); lastSync = now }
            }
        } finally {
            runCatching { record.stop() }
            record.release()
            runCatching { p.stop() }
            projection = null
        }
    }

    /** Writes a block and updates the meters. False when the file is full. */
    private fun write(l: Live, wav: GrowingWav, buf: FloatArray, n: Int): Boolean {
        if (wav.full(n)) {
            Log.w(TAG, "WAV size limit reached")
            main.post { lastError = "Stopped at the file size limit (about 4 hours). Start a new recording to carry on." }
            stopping = true
            return false
        }
        wav.write(buf, n)
        l.meter.add(buf, n)
        var pl = 0f
        var pr = 0f
        var clipped = false
        var i = 0
        while (i + 1 < n) {
            val a = abs(buf[i]); val b = abs(buf[i + 1])
            if (a > pl) pl = a
            if (b > pr) pr = b
            i += 2
        }
        if (pl >= CLIP || pr >= CLIP) clipped = true
        l.frames = wav.frames
        l.addPeak(pl, pr)
        if (clipped) l.clips++
        return true
    }

    // ------------------------------------------------------------------ main thread

    private fun requestStop(why: String) {
        if (stopping) return
        Log.i(TAG, "Stop: $why")
        if (why != "Stopped") lastError = why
        stopping = true
        live?.saving = true
        if (worker == null) finish(live, null)
    }

    private fun finish(l: Live?, error: String?) {
        main.removeCallbacks(periodicSave)
        if (error != null) lastError = error
        val current = item
        val rec = l?.recording
        if (l != null && current != null) {
            val snapshot = snapshot(l, rec ?: Recording(l.source, l.device), Recording.DONE)
            io.execute {
                runCatching { store.save(current, snapshot) }.onFailure { e -> Log.e(TAG, "Final save failed", e) }
                main.post { done(l) }
            }
        } else {
            done(l)
        }
    }

    private fun done(l: Live?) {
        lastFinished = l?.folder
        live = null
        wakeLock?.let { if (it.isHeld) it.release() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun saveSoon() {
        val l = live ?: return
        val rec = l.recording ?: return
        val current = item ?: return
        val snapshot = snapshot(l, rec, Recording.RECORDING)
        io.execute {
            runCatching { item = store.save(current, snapshot) }.onFailure { e -> Log.e(TAG, "Save failed", e) }
        }
    }

    private fun snapshot(l: Live, rec: Recording, state: String): Recording {
        rec.lengthMs = l.elapsedMs
        rec.peak = l.peak
        rec.clips = l.clips
        rec.state = state
        return Recording.fromJson(rec.toJson())
    }

    private fun notification(l: Live): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, RecorderActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("Crate is recording")
            .setContentText("${Recording.sourceName(l.source)} · tap to open Recorder")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setUsesChronometer(true)
            .setWhen(System.currentTimeMillis())
            .setContentIntent(open)
            .build()
    }

    override fun onDestroy() {
        stopping = true
        main.removeCallbacksAndMessages(null)
        wakeLock?.let { if (it.isHeld) it.release() }
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = RecordingStore.TAG
        private const val CHANNEL = "recorder"
        private const val NOTIFICATION_ID = 3
        private const val ACTION_START = "start"
        private const val ACTION_STOP = "stop"
        private const val EXTRA_SOURCE = "source"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_DEVICE = "device"
        private const val EXTRA_INPUT = "input"
        private const val EXTRA_OUTPUT = "output"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DATA = "data"
        const val RATE = 48_000
        const val MAX_HOURS = 5
        private const val SYNC_EVERY_MS = 2000L
        private const val SAVE_EVERY_MS = 30_000L
        private const val CLIP = 0.999f

        /** The recording in progress, or null. */
        @Volatile var live: Live? = null
            private set
        val liveFolder: String? get() = live?.folder
        /** The folder of the recording that just finished, for "Saved" on the Recorder screen. */
        @Volatile var lastFinished: String? = null
            private set
        /** Why the last recording stopped, if not by the Stop button. */
        @Volatile var lastError: String? = null

        private var instance: RecorderService? = null

        /** When start was asked for, until the service picks it up (a moment later). */
        @Volatile private var startRequestedAt = 0L
        /** True just after Record is tapped, before the recording shows as live. */
        val starting: Boolean get() = live == null && System.currentTimeMillis() - startRequestedAt < 5000

        /** No dots in the name: other apps took "21.44" for a file type (".44") when it was shared. */
        fun defaultName(): String = "Recording " + SimpleDateFormat("d MMM yyyy, HH:mm", Locale.UK).format(Date())

        /** The devices to use for [source]: the USB interface for the mixer, the phone's own mic for the mic. */
        fun devicesFor(context: Context, source: String): Pair<AudioDeviceInfo?, AudioDeviceInfo?> {
            val usb = AudioDevices.pick(context)
            return when (source) {
                Recording.MIC -> {
                    val mic = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
                        .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
                    mic to usb.output
                }
                else -> usb.input to usb.output
            }
        }

        /** Starts recording the 2i2 or the phone mic. Call with the microphone permission granted. */
        fun start(context: Context, source: String, name: String) {
            val (input, output) = devicesFor(context, source)
            val device = when (source) {
                Recording.MIC -> "Phone mic"
                else -> input?.productName?.toString() ?: "USB input"
            }
            startRequestedAt = System.currentTimeMillis()
            context.startForegroundService(Intent(context, RecorderService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SOURCE, source)
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_DEVICE, device)
                putExtra(EXTRA_INPUT, input?.id ?: 0)
                putExtra(EXTRA_OUTPUT, output?.id ?: 0)
            })
        }

        /** Starts recording other apps, with the screen-capture permission's result. */
        fun startApps(context: Context, name: String, resultCode: Int, data: Intent) {
            startRequestedAt = System.currentTimeMillis()
            context.startForegroundService(Intent(context, RecorderService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SOURCE, Recording.APPS)
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_DEVICE, "Other apps")
                putExtra(EXTRA_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
            })
        }

        fun stop(context: Context) {
            if (live == null) return
            context.startService(Intent(context, RecorderService::class.java).apply { action = ACTION_STOP })
        }

        // Tracklist changes while recording (main thread). Each one is saved straight away.

        fun addEntry(entry: Entry) {
            val rec = live?.recording ?: return
            rec.entries.add(entry)
            instance?.saveSoon()
        }

        fun removeEntry(entry: Entry) {
            val rec = live?.recording ?: return
            rec.entries.remove(entry)
            instance?.saveSoon()
        }

        fun entriesChanged() {
            instance?.saveSoon()
        }
    }

    init {
        instance = this
    }
}
