package app.crate.feature.recorder

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import app.crate.core.storage.Wav
import java.io.FileInputStream
import java.nio.channels.FileChannel
import kotlin.concurrent.thread

/**
 * Plays the four stems and the original stretch in step, any of them at once: [playing] says
 * which (bits, in [StemsCore.NAMES] order, then the original as bit 4). Changing it while playing
 * switches straight away and keeps the place, so you can hear what each one adds or loses.
 */
class StemsPlayer(context: Context, stems: List<DocumentFile>, original: DocumentFile, originalFromMs: Long) {
    private class Source(val pfd: ParcelFileDescriptor, val ch: FileChannel, val info: Wav.Info, val offset: Long)

    private val sources: List<Source>
    val rate: Int
    val frames: Long

    @Volatile var playing = ALL_STEMS
    @Volatile private var running = false
    @Volatile private var frame = 0L
    private var worker: Thread? = null
    private var track: AudioTrack? = null

    init {
        fun open(f: DocumentFile, offsetMs: Long, isStem: Boolean): Source {
            val pfd = context.contentResolver.openFileDescriptor(f.uri, "r") ?: error("Couldn't open ${f.name}")
            val ch = FileInputStream(pfd.fileDescriptor).channel
            val info = Wav.read(ch)
            return Source(pfd, ch, info, if (isStem) 0 else offsetMs * info.sampleRate / 1000)
        }
        sources = stems.map { open(it, 0, true) } + open(original, originalFromMs, false)
        rate = sources[0].info.sampleRate
        frames = sources.take(stems.size).minOf { it.info.frames }
    }

    val isPlaying get() = running
    val positionMs: Long get() = frame * 1000 / rate
    val lengthMs: Long get() = frames * 1000 / rate

    fun play() {
        if (running) return
        if (frame >= frames) frame = 0
        running = true
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(rate * 2 * 4 * 3 / 10) // 300 ms: 100 ms ran dry; switching still feels quick
            .build()
        track = t
        worker = thread(name = "stems-player") { run(t) }
    }

    private fun run(t: AudioTrack) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
        runCatching {
            t.play()
            val block = 2048
            val mixed = FloatArray(block * 2)
            while (running && frame < frames) {
                val n = minOf(block.toLong(), frames - frame).toInt()
                java.util.Arrays.fill(mixed, 0f)
                val mask = playing
                sources.forEachIndexed { i, s ->
                    if (mask and (1 shl i) == 0) return@forEachIndexed
                    var at = 0
                    val from = s.offset + frame
                    TrackSplit.read(s.ch, s.info, from, from + n) { buf, m ->
                        for (k in 0 until 2 * m) mixed[2 * at + k] += buf[k]
                        at += m
                    }
                }
                var off = 0
                while (running && off < 2 * n) {
                    // Non-blocking, so Pause never waits on a full buffer.
                    val w = t.write(mixed, off, 2 * n - off, AudioTrack.WRITE_NON_BLOCKING)
                    if (w < 0) error("AudioTrack write error $w")
                    off += w
                    if (w == 0) Thread.sleep(5)
                }
                if (running) frame += n
            }
        }.onFailure { Log.e(StemsModel.TAG, "Stems playback failed", it) }
        if (running && frame >= frames) { frame = 0; running = false }
        runCatching { t.stop() }
        t.release()
    }

    fun pause() {
        if (!running) return
        running = false
        track?.let { runCatching { it.pause(); it.flush() } }
        worker?.join(1000)
        worker = null; track = null
    }

    fun seekTo(ms: Long) {
        val was = running
        pause()
        frame = (ms * rate / 1000).coerceIn(0, frames)
        if (was) play()
    }

    fun release() {
        pause()
        sources.forEach { runCatching { it.ch.close() }; runCatching { it.pfd.close() } }
    }

    companion object {
        const val ALL_STEMS = 0b1111
        const val ORIGINAL = 1 shl 4
    }
}
