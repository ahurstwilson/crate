package app.crate.feature.recorder

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import app.crate.core.storage.Wav
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.concurrent.thread

/**
 * Plays a WAV from the user's folder (16- or 24-bit, or 32-bit float), from any point.
 * Simple on purpose: reads the file and hands it to Android, which plays it on whatever is
 * connected (the 2i2 if it's plugged in).
 */
class WavPlayer(context: Context, uri: Uri) {
    private val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(uri, "r")
        ?: throw IllegalStateException("Couldn't open the recording")
    private val channel: FileChannel = FileInputStream(pfd.fileDescriptor).channel
    val info: Wav.Info = Wav.read(channel)
    val lengthMs: Long get() = info.frames * 1000 / info.sampleRate

    @Volatile private var playing = false
    @Volatile private var startFrame = 0L
    private var track: AudioTrack? = null
    private var worker: Thread? = null

    val isPlaying: Boolean get() = playing

    /** Where playback is now, in ms. */
    val positionMs: Long
        get() {
            val t = track
            val frame = if (playing && t != null) startFrame + (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) else startFrame
            return (frame.coerceAtMost(info.frames) * 1000 / info.sampleRate)
        }

    fun play() {
        if (playing) return
        if (startFrame >= info.frames) startFrame = 0
        playing = true
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(info.sampleRate)
                .setChannelMask(if (info.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO)
                .build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(info.sampleRate * info.channels * 4 / 5) // 200 ms
            .build()
        track = t
        val from = startFrame
        worker = thread(name = "wav-player") { run(t, from) }
    }

    private fun run(t: AudioTrack, from: Long) {
        runCatching {
            t.play()
            val framesPerBlock = 4096
            val bytes = ByteBuffer.allocate(framesPerBlock * info.bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
            val floats = FloatArray(framesPerBlock * info.channels)
            var frame = from
            while (playing && frame < info.frames) {
                bytes.clear()
                val want = minOf(framesPerBlock.toLong(), info.frames - frame).toInt()
                bytes.limit(want * info.bytesPerFrame)
                var pos = info.dataStart + frame * info.bytesPerFrame
                while (bytes.hasRemaining()) {
                    val n = channel.read(bytes, pos)
                    if (n <= 0) break
                    pos += n
                }
                bytes.flip()
                val count = bytes.remaining() / (info.bits / 8)
                for (i in 0 until count) floats[i] = sample(bytes)
                if (count == 0) break
                // Non-blocking, so Pause and seeking never wait on a full buffer.
                var off = 0
                while (playing && off < count) {
                    val w = t.write(floats, off, count - off, AudioTrack.WRITE_NON_BLOCKING)
                    if (w < 0) error("AudioTrack write error $w")
                    off += w
                    if (w == 0) Thread.sleep(10)
                }
                frame += count / info.channels
            }
            if (playing) {
                // Let the end play out.
                t.stop()
                while (playing && t.playState == AudioTrack.PLAYSTATE_PLAYING &&
                    (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < frame - from) Thread.sleep(20)
            }
        }.onFailure { Log.e(RecordingStore.TAG, "Playback failed", it) }
        if (playing) {
            // Reached the end by itself.
            startFrame = 0
            playing = false
        }
        runCatching { t.stop() }
        t.release()
    }

    private fun sample(b: ByteBuffer): Float = when {
        info.format == 3 && info.bits == 32 -> b.float
        info.bits == 16 -> b.short / 32768f
        info.bits == 24 -> {
            val v = (b.get().toInt() and 0xFF) or ((b.get().toInt() and 0xFF) shl 8) or (b.get().toInt() shl 16)
            v / 8_388_608f
        }
        info.bits == 32 -> b.int / 2_147_483_648f
        else -> { b.get(); 0f }
    }

    fun pause() {
        if (!playing) return
        val at = positionMs
        stopWorker()
        startFrame = at * info.sampleRate / 1000
    }

    fun seekTo(ms: Long) {
        val wasPlaying = playing
        stopWorker()
        startFrame = (ms.coerceIn(0, lengthMs) * info.sampleRate / 1000)
        if (wasPlaying) play()
    }

    private fun stopWorker() {
        playing = false
        track?.let { runCatching { it.pause(); it.flush() } }
        worker?.join(1000)
        worker = null
        track = null
    }

    fun release() {
        stopWorker()
        runCatching { channel.close() }
        runCatching { pfd.close() }
    }
}
