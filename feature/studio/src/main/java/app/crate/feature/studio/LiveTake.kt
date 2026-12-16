package app.crate.feature.studio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import kotlin.concurrent.thread

/**
 * Plays something (the show, or the delay test's clicks) and records the phone's own mic at the
 * same time, working out where in what's playing each bit of the recording belongs.
 *
 * [play] gives [frames] of stereo sound from frame [at]; it plays from [from] to [length]. Each
 * block of the mic (mono, 48 kHz) goes to [onMic] as it comes in, on the recording thread.
 * [offset] says where the recording goes: mic frame m was said along with play frame m + offset.
 * The phone's own timestamps for the speaker and the mic are used for that; the delay test then
 * measures what's left over.
 */
class LiveTake(
    private val context: Context,
    private val play: (at: Long, frames: Int) -> FloatArray,
    private val from: Long,
    private val length: Long,
    private val onMic: (FloatArray, Int) -> Unit,
) {
    @Volatile var running = false
        private set
    @Volatile private var track: AudioTrack? = null
    @Volatile private var playFrom = 0L
    private var player: Thread? = null
    private var recorder: Thread? = null
    private val offsets = ArrayList<Long>()
    @Volatile var micFrames = 0L
        private set
    /** How loud the mic is now (0..1), for the screen. */
    @Volatile var micLevel = 0f
        private set
    @Volatile var error: String? = null
        private set

    /** Where playing is now, in play frames. */
    val position: Long get() = playFrom + ((track?.playbackHeadPosition?.toLong() ?: 0L) and 0xFFFFFFFFL)

    /** Mic frame m belongs at play frame m + offset (the middle of the measurements); null if none could be made. */
    val offset: Long? get() = synchronized(offsets) { offsets.sorted().getOrNull(offsets.size / 2) }

    @SuppressLint("MissingPermission") // asked for before this is made
    fun start(onDone: () -> Unit) {
        val rate = Song.RATE
        val minIn = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val rec = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(maxOf(minIn * 2, rate / 2 * 4))
            .build()
        // The phone's own mic, even with the 2i2 plugged in (the 2i2 comes later).
        val am = context.getSystemService(AudioManager::class.java)
        am.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }?.let { rec.setPreferredDevice(it) }
        val minOut = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(maxOf(minOut * 2, rate / 5 * 8))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); t.release(); throw IllegalStateException("The mic couldn't be opened") }
        track = t
        playFrom = from
        running = true
        rec.startRecording()
        recorder = thread(name = "show-mic") {
            val block = FloatArray(rate / 100) // 10 ms
            val ts = AudioTimestamp()
            val pts = AudioTimestamp()
            try {
                while (running) {
                    val n = rec.read(block, 0, block.size, AudioRecord.READ_BLOCKING)
                    if (n < 0) { error = "The mic stopped ($n)"; break }
                    if (n == 0) continue
                    var peak = 0f
                    for (i in 0 until n) peak = maxOf(peak, kotlin.math.abs(block[i]))
                    micLevel = peak
                    onMic(block, n)
                    micFrames += n
                    // A few measurements of where the mic sits against what's playing, once both are running.
                    if (offsets.size < 40 && micFrames % (rate / 10) < n) measure(rec, t, ts, pts, rate)
                }
            } catch (e: Throwable) {
                Log.e(SongStore.TAG, "Mic stopped", e); error = e.message ?: "The mic stopped"
            } finally {
                runCatching { rec.stop() }
                rec.release()
            }
        }
        player = thread(name = "show-play") {
            var at = from
            try {
                t.play()
                while (running && at < length) {
                    val n = minOf(2048L, length - at).toInt()
                    val buf = play(at, n)
                    var off = 0
                    while (running && off < buf.size) {
                        val w = t.write(buf, off, buf.size - off, AudioTrack.WRITE_BLOCKING)
                        if (w < 0) { running = false; break }
                        off += w
                    }
                    at += n
                }
                if (running) while (running && (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < at - from) Thread.sleep(20)
            } catch (e: Throwable) {
                Log.e(SongStore.TAG, "Show playback stopped", e); error = e.message ?: "Playing stopped"
            } finally {
                val finished = running
                running = false
                if (finished) onDone()
            }
        }
    }

    private fun measure(rec: AudioRecord, t: AudioTrack, ts: AudioTimestamp, pts: AudioTimestamp, rate: Int) {
        val now = System.nanoTime()
        // The mic: which mic frame was captured when.
        val micOk = rec.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
        val micFrame = if (micOk) ts.framePosition else micFrames
        val micTime = if (micOk) ts.nanoTime else now
        // The speaker: which play frame was heard when.
        val playOk = t.getTimestamp(pts)
        if (playOk && pts.framePosition <= 0) return // not playing yet
        val head = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        if (!playOk && head <= 0) return
        val playFrame = if (playOk) pts.framePosition else head
        val playTime = if (playOk) pts.nanoTime else now
        // The play frame heard at the moment that mic frame was captured.
        val heard = playFrom + playFrame + (micTime - playTime) * rate / 1_000_000_000L
        synchronized(offsets) { offsets += heard - micFrame }
    }

    fun stop() {
        running = false
        player?.join(1000)
        recorder?.join(1000)
        player = null; recorder = null
        track?.let { runCatching { it.pause(); it.flush(); it.stop() }; it.release() }
        track = null
    }
}
