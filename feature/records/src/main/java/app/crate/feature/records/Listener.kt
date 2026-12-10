package app.crate.feature.records

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Listens to a record for [SECONDS] seconds and works out its BPM and key.
 * Uses the 2i2 (or any USB interface) when it's plugged in, otherwise the phone's microphone.
 * Nothing is saved: the sound is analysed in memory and then thrown away.
 */
class Listener(private val context: Context) {
    interface Callback {
        fun progress(seconds: Double, level: Float)
        fun done(result: Analysis.Result)
        fun failed(message: String)
    }

    @Volatile private var stopAsked = false
    private val main = Handler(Looper.getMainLooper())

    /** Which input will be used, in plain words. */
    fun inputName(): String = usbInput()?.let { it.productName?.toString()?.ifBlank { null } ?: "USB audio" } ?: "the phone's microphone"

    fun stop() { stopAsked = true }

    private fun usbInput(): AudioDeviceInfo? =
        context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }

    @SuppressLint("MissingPermission") // the screen asks for the microphone first
    fun start(cb: Callback) {
        stopAsked = false
        thread(name = "records-listen") {
            var record: AudioRecord? = null
            try {
                val usb = usbInput()
                val am = context.getSystemService(AudioManager::class.java)
                val unprocessed = am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
                val source = if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.MIC
                val channels = if (usb != null) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
                val channelCount = if (usb != null) 2 else 1
                val minBuf = AudioRecord.getMinBufferSize(RATE, channels, AudioFormat.ENCODING_PCM_FLOAT)
                record = AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(RATE).setChannelMask(channels).build())
                    .setBufferSizeInBytes(maxOf(minBuf * 4, RATE * 4 * channelCount / 2))
                    .build()
                if (record.state != AudioRecord.STATE_INITIALIZED) throw IllegalStateException("Couldn't open the input")
                if (usb != null) record.setPreferredDevice(usb)
                record.startRecording()
                Log.i(TAG, "Listening: ${inputName()}, source ${if (unprocessed) "unprocessed" else "mic"}")

                val total = RATE * SECONDS
                val mono = FloatArray(total)
                val buf = FloatArray(4096 * channelCount)
                var have = 0
                var lastReport = 0L
                var peak = 0f
                var loudest = 0f
                while (have < total && !stopAsked) {
                    val n = record.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                    if (n < 0) throw IllegalStateException("Input stopped (error $n)")
                    var i = 0
                    while (i + channelCount <= n && have < total) {
                        var v = 0f
                        for (c in 0 until channelCount) v += buf[i + c]
                        v /= channelCount
                        mono[have++] = v
                        peak = maxOf(peak, abs(v))
                        i += channelCount
                    }
                    loudest = maxOf(loudest, peak)
                    val now = System.currentTimeMillis()
                    if (now - lastReport > 100) {
                        lastReport = now
                        val p = peak
                        val secs = have.toDouble() / RATE
                        main.post { cb.progress(secs, p) }
                        peak = 0f
                    }
                }
                record.stop()
                if (stopAsked) return@thread
                if (loudest < 0.003f) {
                    main.post { cb.failed("Heard almost nothing from ${inputName()}. Is the record playing and the level up?") }
                    return@thread
                }
                val result = Analysis.analyse(mono, RATE)
                Log.i(TAG, "Listen result: ${"%.2f".format(result.bpm)} BPM (sure ${"%.2f".format(result.bpmSure)}), key sure ${"%.2f".format(result.keySure)}, loudest ${"%.3f".format(loudest)}")
                main.post { cb.done(result) }
            } catch (e: Exception) {
                Log.e(TAG, "Listen failed", e)
                main.post { cb.failed("Couldn't listen: ${e.message}") }
            } finally {
                runCatching { record?.release() }
            }
        }
    }

    companion object {
        const val SECONDS = 30
        const val RATE = 48_000
        private const val TAG = "CrateRecords"
    }
}
