package app.crate.feature.sampler

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import app.crate.core.storage.Wav
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.abs

/**
 * A WAV to take a kit's sound from: a recording in your folder, or an imported file (after
 * [Decoder] has turned it into a WAV in the app's cache). Read straight from the file, so an
 * hour-long set is fine. Call off the main thread.
 */
class SourceWav(context: Context, val uri: Uri) : Closeable {
    private val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(uri, "r")
        ?: throw IOException("Couldn't open the sound file")
    private val channel: FileChannel = FileInputStream(pfd.fileDescriptor).channel
    val info: Wav.Info = Wav.read(channel)
    val lengthMs: Long get() = info.frames * 1000 / info.sampleRate

    /** The loudness along the whole file, [columns] values 0..1, for the overview picture. */
    fun overview(columns: Int): FloatArray {
        val out = FloatArray(columns)
        if (info.frames == 0L) return out
        val per = info.frames.toDouble() / columns
        // A long file is sampled, not read whole: a few thousand frames from each column is enough to see it.
        val take = minOf(per.toLong().coerceAtLeast(1), 4096L).toInt()
        for (c in 0 until columns) {
            val start = (c * per).toLong()
            val block = read(start, take)
            var peak = 0f
            for (v in block) peak = maxOf(peak, abs(v))
            out[c] = peak
        }
        return out
    }

    /** [frames] frames from [start], interleaved in the file's own channels, -1..1. */
    fun read(start: Long, frames: Int): FloatArray {
        val from = start.coerceIn(0, info.frames)
        val n = minOf(frames.toLong(), info.frames - from).toInt()
        val bytes = ByteBuffer.allocate(n * info.bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
        var pos = info.dataStart + from * info.bytesPerFrame
        while (bytes.hasRemaining()) {
            val r = channel.read(bytes, pos)
            if (r <= 0) break
            pos += r
        }
        bytes.flip()
        val count = bytes.remaining() / (info.bits / 8)
        return FloatArray(count) { sample(info, bytes) }
    }

    /** The section as interleaved stereo at 48 kHz, ready for a kit. */
    fun section(startMs: Long, lengthMs: Long): FloatArray {
        val start = startMs * info.sampleRate / 1000
        val frames = (lengthMs * info.sampleRate / 1000).toInt()
        val raw = read(start, frames)
        return Resample.toStereo(raw, info.channels, info.sampleRate, Kit.RATE)
    }

    override fun close() {
        runCatching { channel.close() }
        runCatching { pfd.close() }
    }

    companion object {
        /** One sample from a WAV's bytes as -1..1. */
        fun sample(info: Wav.Info, b: ByteBuffer): Float = when {
            info.format == 3 && info.bits == 32 -> b.float
            info.bits == 16 -> b.short / 32768f
            info.bits == 24 -> {
                val v = (b.get().toInt() and 0xFF) or ((b.get().toInt() and 0xFF) shl 8) or (b.get().toInt() shl 16)
                v / 8_388_608f
            }
            info.bits == 32 -> b.int / 2_147_483_648f
            info.bits == 8 -> ((b.get().toInt() and 0xFF) - 128) / 128f
            else -> { b.get(); 0f }
        }

        /** True if Crate can read the file as a WAV as it is. */
        fun isWav(context: Context, uri: Uri): Boolean = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")!!.use { pfd ->
                val info = Wav.read(FileInputStream(pfd.fileDescriptor).channel)
                info.bits in listOf(8, 16, 24, 32) && info.channels in 1..8
            }
        }.getOrDefault(false)
    }
}

/**
 * Turns any audio file Android can play (MP3, AAC/M4A, FLAC, OGG, Opus, WAV…) into a 16-bit WAV in
 * the app's cache, as it is (same rate and channels). The original file isn't touched.
 */
object Decoder {
    /** Longer files are cut off here, so the cache doesn't fill the phone. */
    const val MAX_MINUTES = 20

    /** Returns true if the whole file was read, false if it was cut off at [MAX_MINUTES]. */
    fun toWav(context: Context, uri: Uri, out: File, progress: (Int) -> Unit): Boolean {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val file = RandomAccessFile(out, "rw")
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("There's no sound in this file")
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var floatPcm = false
            val c = MediaCodec.createDecoderByType(mime).also { codec = it }
            c.configure(format, null, null, 0)
            c.start()

            file.setLength(0)
            val ch = file.channel
            ch.write(Wav.header(rate, channels, 16, 0), 0)
            ch.position(Wav.HEADER_BYTES.toLong())
            var dataBytes = 0L
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var complete = true
            var shown = -1
            val maxUs = MAX_MINUTES * 60_000_000L
            var lastUs = 0L
            var pcm = ByteBuffer.allocate(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
            while (true) {
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = c.getInputBuffer(i)!!
                        val n = extractor.readSampleData(buf, 0)
                        if (n < 0 || extractor.sampleTime > maxUs) {
                            if (n >= 0) complete = false
                            c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            c.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = c.outputFormat
                        if (dataBytes == 0L) {
                            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        floatPcm = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    o >= 0 -> {
                        val buf = c.getOutputBuffer(o)!!
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        buf.order(ByteOrder.LITTLE_ENDIAN)
                        val samples = if (floatPcm) info.size / 4 else info.size / 2
                        if (pcm.capacity() < samples * 2) pcm = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
                        pcm.clear()
                        if (floatPcm) repeat(samples) { pcm.putShort((buf.float.coerceIn(-1f, 1f) * 32767f).toInt().toShort()) }
                        else repeat(samples) { pcm.putShort(buf.short) }
                        pcm.flip()
                        while (pcm.hasRemaining()) dataBytes += ch.write(pcm)
                        c.releaseOutputBuffer(o, false)
                        lastUs = info.presentationTimeUs
                        if (durationUs > 0) {
                            val pct = (minOf(lastUs, durationUs, maxUs) * 100 / minOf(durationUs, maxUs)).toInt()
                            if (pct != shown) { shown = pct; progress(pct) }
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
                if (Wav.MAX_DATA_BYTES - dataBytes < (1 shl 20)) { complete = false; break }
            }
            ch.write(Wav.header(rate, channels, 16, dataBytes), 0)
            ch.force(false)
            Log.i(TAG, "Decoded $mime: $rate Hz, $channels ch, ${dataBytes / (2 * channels) / rate} s")
            return complete
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
            file.close()
        }
    }

    /** The file's own name, e.g. "Amen break.mp3". */
    fun displayName(context: Context, uri: Uri): String = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "file"

    const val TAG = "CrateSampler"
}
