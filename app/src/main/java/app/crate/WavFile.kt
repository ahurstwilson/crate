package app.crate

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import app.crate.core.storage.SafeFiles
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes a 24-bit stereo WAV as audio arrives, into the app's cache. [finish] fixes the header,
 * then [copyTo] puts it in the user's folder. Good enough for gear tests; the Recorder gets the
 * full crash-safe version later.
 */
class WavFile(val file: File, private val sampleRate: Int, private val channels: Int = 2) {
    private val raf = RandomAccessFile(file, "rw").apply { setLength(0); write(ByteArray(44)) }
    private var dataBytes = 0L
    private val chunk = ByteBuffer.allocate(3 * 8192).order(ByteOrder.LITTLE_ENDIAN)

    /** Interleaved floats, -1..1. */
    fun write(samples: FloatArray, count: Int) {
        var i = 0
        while (i < count) {
            chunk.clear()
            while (i < count && chunk.remaining() >= 3) {
                val v = (samples[i].coerceIn(-1f, 1f) * 8_388_607f).toInt()
                chunk.put((v and 0xFF).toByte()); chunk.put((v shr 8 and 0xFF).toByte()); chunk.put((v shr 16 and 0xFF).toByte())
                i++
            }
            raf.write(chunk.array(), 0, chunk.position())
            dataBytes += chunk.position()
        }
    }

    /** 16-bit input (from AudioRecord). */
    fun write16(samples: ShortArray, count: Int) {
        val f = FloatArray(count) { samples[it] / 32768f }
        write(f, count)
    }

    fun finish() {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt((36 + dataBytes).toInt()); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort())
            putInt(sampleRate); putInt(sampleRate * channels * 3)
            putShort((channels * 3).toShort()); putShort(24)
            put("data".toByteArray()); putInt(dataBytes.toInt())
        }
        raf.seek(0); raf.write(h.array()); raf.close()
    }

    companion object {
        /** Copies a finished file into <folder>/Tests/ and deletes the cache copy. Returns the name. */
        fun copyTo(context: Context, root: DocumentFile, file: File): String {
            val tests = SafeFiles.folder(root, "Tests")
            tests.findFile(file.name)?.delete()
            val target = tests.createFile("audio/x-wav", file.name) ?: throw IOException("Couldn't create ${file.name}")
            context.contentResolver.openOutputStream(target.uri, "wt")?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw IOException("Couldn't write ${file.name}")
            file.delete()
            return "Tests/${target.name ?: file.name}"
        }
    }
}
