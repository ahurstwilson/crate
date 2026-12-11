package app.crate.core.storage

import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * A 24-bit WAV written as the sound comes in, so a crash or a flat battery loses seconds, not the set.
 *
 * Audio is appended to the file as it arrives. Every [sync] (the Recorder calls it every 2 seconds)
 * the header's sizes are brought up to date and everything is forced out to storage. If the app
 * dies in between, the file is still a working WAV, just with slightly stale sizes in its header,
 * and [Wav.repair] sets them from the file's real length on the next open.
 */
class GrowingWav(private val channel: FileChannel, val sampleRate: Int, val channels: Int = 2) : Closeable {
    val bytesPerFrame = channels * 3
    var dataBytes = 0L
        private set
    val frames: Long get() = dataBytes / bytesPerFrame

    /** True when the next block wouldn't fit under the WAV size limit (about 4 hours of 48 kHz stereo). */
    fun full(nextSamples: Int): Boolean = dataBytes + nextSamples * 3L > Wav.MAX_DATA_BYTES

    private var buf = ByteBuffer.allocate(3 * 16384).order(ByteOrder.LITTLE_ENDIAN)

    init {
        channel.truncate(0)
        channel.write(Wav.header(sampleRate, channels, 24, 0), 0)
        channel.position(Wav.HEADER_BYTES.toLong())
    }

    /** Interleaved floats, -1..1. Values past full scale are held at full scale. */
    fun write(samples: FloatArray, count: Int) {
        if (buf.capacity() < count * 3) buf = ByteBuffer.allocate(count * 3).order(ByteOrder.LITTLE_ENDIAN)
        buf.clear()
        for (i in 0 until count) {
            val v = (samples[i].coerceIn(-1f, 1f) * 8_388_607f).toInt()
            buf.put(v.toByte()); buf.put((v shr 8).toByte()); buf.put((v shr 16).toByte())
        }
        buf.flip()
        while (buf.hasRemaining()) dataBytes += channel.write(buf)
    }

    /** Updates the header and forces everything out to storage. */
    fun sync() {
        channel.write(Wav.header(sampleRate, channels, 24, dataBytes), 0)
        channel.force(false)
    }

    override fun close() {
        try { sync() } finally { channel.close() }
    }
}

/** WAV helpers: header, reading the format, and repairing a file whose writing was cut short. */
object Wav {
    const val HEADER_BYTES = 44
    /** The RIFF size field is 32 bits. */
    const val MAX_DATA_BYTES = 0xFFFFFFFFL - 36 - 6

    fun header(sampleRate: Int, channels: Int, bits: Int, dataBytes: Long): ByteBuffer {
        val bytesPerFrame = channels * bits / 8
        return ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + dataBytes).toInt()); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort())
            putInt(sampleRate); putInt(sampleRate * bytesPerFrame)
            putShort(bytesPerFrame.toShort()); putShort(bits.toShort())
            put("data".toByteArray()); putInt(dataBytes.toInt())
            flip()
        }
    }

    /** What's in a WAV file. [format] is 1 for whole-number samples, 3 for floating point. */
    data class Info(
        val sampleRate: Int,
        val channels: Int,
        val bits: Int,
        val format: Int,
        val dataStart: Long,
        val dataBytes: Long,
    ) {
        val bytesPerFrame: Int get() = channels * bits / 8
        val frames: Long get() = if (bytesPerFrame > 0) dataBytes / bytesPerFrame else 0
        val seconds: Double get() = frames.toDouble() / sampleRate
    }

    /**
     * Reads the format and finds the audio. With [toEnd], the audio runs to the end of the file
     * whatever the header says (our own recordings, where a cut-short write leaves stale sizes);
     * otherwise the header's size is used unless the file is shorter.
     */
    fun read(channel: FileChannel, toEnd: Boolean = false): Info {
        val size = channel.size()
        val head = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        channel.read(head, 0); head.flip()
        if (head.remaining() < 12 || tag(head, 0) != "RIFF" || tag(head, 8) != "WAVE") throw IOException("Not a WAV file")
        var pos = 12L
        var rate = 0; var ch = 0; var bits = 0; var fmt = 0
        val chunk = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        while (pos + 8 <= size) {
            chunk.clear(); channel.read(chunk, pos); chunk.flip()
            val id = tag(chunk, 0)
            val len = chunk.getInt(4).toLong() and 0xFFFFFFFFL
            if (id == "fmt ") {
                val f = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                channel.read(f, pos + 8); f.flip()
                fmt = f.getShort(0).toInt() and 0xFFFF
                ch = f.getShort(2).toInt()
                rate = f.getInt(4)
                bits = f.getShort(14).toInt()
                if (fmt == 0xFFFE) fmt = if (bits == 32) 3 else 1 // "extensible": good enough for our own files
            } else if (id == "data") {
                if (ch <= 0 || rate <= 0 || bits <= 0) throw IOException("WAV has no format before its audio")
                val start = pos + 8
                val bpf = ch * bits / 8
                val real = size - start
                val bytes = if (toEnd || len == 0L || len > real) real else len
                return Info(rate, ch, bits, fmt, start, bytes - bytes % bpf)
            }
            pos += 8 + len + (len and 1)
        }
        throw IOException("WAV has no audio in it")
    }

    /**
     * Fixes the sizes in a WAV header after a recording was cut short (crash, flat battery), and
     * trims a half-written last frame. Our own recordings only. Returns the repaired file's info.
     * Android hands out separate read and write channels for a file in the user's folder, so both
     * can be given; a RandomAccessFile's channel does both.
     */
    fun repair(input: FileChannel, output: FileChannel = input): Info {
        val info = read(input, toEnd = true)
        val end = info.dataStart + info.dataBytes
        if (output.size() > end) output.truncate(end)
        if (info.dataStart == HEADER_BYTES.toLong()) {
            val h = header(info.sampleRate, info.channels, info.bits, info.dataBytes)
            if (info.format == 3) h.putShort(20, 3)
            output.write(h, 0)
        }
        output.force(false)
        return info
    }

    private fun tag(b: ByteBuffer, at: Int) = String(ByteArray(4) { b.get(at + it) }, Charsets.US_ASCII)
}
