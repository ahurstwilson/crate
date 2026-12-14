package app.crate.feature.recorder

import android.content.Context
import android.util.Log
import app.crate.core.storage.GrowingWav
import app.crate.core.storage.ProjectStore
import app.crate.core.storage.Wav
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.pow

/**
 * "Even out levels": measures the recording, works out a [Leveller.Plan] from its tracklist, then
 * writes audio/levelled.wav with the plan and the [Limiter] applied. The original is only read.
 * Takes about a minute for an hour's set. Call off the main thread.
 */
class Levelling(context: Context) {
    private val app = context.applicationContext

    class Result(val plan: Leveller.Plan, val file: String, val limitedDb: Double)

    /** [progress] gets 0–100. Stops (throwing) if [cancelled] turns true. */
    fun run(store: RecordingStore, item: RecordingStore.Item, progress: (Int) -> Unit, cancelled: () -> Boolean): Result {
        val rec = item.recording
        val source = store.audioFile(item) ?: throw IOException("The recording's audio file is missing")
        val audioDir = item.handle.dir.findFile(ProjectStore.AUDIO) ?: throw IOException("The audio folder is missing")
        app.contentResolver.openFileDescriptor(source.uri, "r")!!.use { inPfd ->
            val input = FileInputStream(inPfd.fileDescriptor).channel
            val info = Wav.read(input)
            if (info.frames == 0L) throw IOException("The recording is empty")
            val lengthMs = info.frames * 1000 / info.sampleRate

            // 1. Measure.
            val meter = LoudnessMeter(info.sampleRate, 2)
            read(input, info, { p -> progress(p * 40 / 100) }, cancelled) { buf, n -> meter.add(buf, n) }
            val starts = rec.sorted().filter { it.isMusic }.map { it.atMs to it.forTracklist().ifBlank { it.describe() } }
            val plan = Leveller.plan(meter.snapshot(), meter.peakSnapshot(), starts, lengthMs)
            Log.i(RecordingStore.TAG, "Levelling plan: usual ${"%.1f".format(plan.usual)}, make-up ${"%.1f".format(plan.makeUpDb)} dB, " +
                plan.parts.joinToString { "${Tracklist.time(it.startMs)} ${"%+.1f".format(it.gainDb)}" })

            // 2. Write the levelled copy, under a temporary name until it's complete.
            val tmpName = "levelled-new.wav"
            audioDir.findFile(tmpName)?.delete()
            val out = audioDir.createFile("application/octet-stream", tmpName) ?: throw IOException("Couldn't create the levelled file")
            val limiter = Limiter(info.sampleRate, 2)
            try {
                app.contentResolver.openFileDescriptor(out.uri, "rw")!!.use { outPfd ->
                    GrowingWav(FileOutputStream(outPfd.fileDescriptor).channel, info.sampleRate, 2).use { wav ->
                        var frame = 0L
                        var skip = limiter.delay
                        read(input, info, { p -> progress(40 + p * 60 / 100) }, cancelled) { buf, n ->
                            val frames = n / 2
                            val g0 = 10.0.pow(plan.gainDb(frame * 1000 / info.sampleRate) / 20)
                            val g1 = 10.0.pow(plan.gainDb((frame + frames) * 1000 / info.sampleRate) / 20)
                            for (f in 0 until frames) {
                                val g = (g0 + (g1 - g0) * f / frames).toFloat()
                                buf[f * 2] *= g
                                buf[f * 2 + 1] *= g
                            }
                            limiter.run(buf, n)
                            // The limiter's output starts [delay] frames late: drop that much silence from the start.
                            val drop = minOf(skip, frames)
                            skip -= drop
                            if (drop < frames) wav.write(buf.copyOfRange(drop * 2, n), n - drop * 2)
                            frame += frames
                        }
                        // Let the last few milliseconds out of the limiter.
                        val tail = FloatArray(limiter.delay * 2)
                        limiter.run(tail, tail.size)
                        wav.write(tail, tail.size)
                    }
                }
                audioDir.findFile(LEVELLED)?.delete()
                if (!out.renameTo(LEVELLED)) throw IOException("Couldn't rename the levelled file")
            } catch (e: Throwable) {
                out.delete()
                throw e
            }
            progress(100)
            return Result(plan, LEVELLED, limiter.deepestDb)
        }
    }

    /** Reads the whole WAV in blocks of about 100 ms as interleaved stereo floats. */
    private fun read(ch: FileChannel, info: Wav.Info, progress: (Int) -> Unit, cancelled: () -> Boolean, each: (FloatArray, Int) -> Unit) {
        val framesPer = info.sampleRate / 10
        val bytes = ByteBuffer.allocate(framesPer * info.bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(framesPer * 2)
        var pos = info.dataStart
        val end = info.dataStart + info.frames * info.bytesPerFrame
        var shown = -1
        while (pos < end) {
            if (cancelled()) throw InterruptedException("Stopped")
            bytes.clear()
            bytes.limit(minOf(bytes.capacity().toLong(), end - pos).toInt())
            while (bytes.hasRemaining()) { val r = ch.read(bytes, pos + bytes.position()); if (r <= 0) break }
            bytes.flip()
            val frames = bytes.remaining() / info.bytesPerFrame
            if (frames == 0) break
            for (f in 0 until frames) {
                val l = sample(info, bytes)
                val r = if (info.channels >= 2) sample(info, bytes) else l
                for (c in 2 until info.channels) sample(info, bytes)
                out[f * 2] = l
                out[f * 2 + 1] = r
            }
            each(out, frames * 2)
            pos += frames.toLong() * info.bytesPerFrame
            val p = ((pos - info.dataStart) * 100 / (end - info.dataStart)).toInt()
            if (p != shown) { shown = p; progress(p) }
        }
    }

    private fun sample(info: Wav.Info, b: ByteBuffer): Float = when {
        info.format == 3 && info.bits == 32 -> b.float
        info.bits == 16 -> b.short / 32768f
        info.bits == 24 -> {
            val v = (b.get().toInt() and 0xFF) or ((b.get().toInt() and 0xFF) shl 8) or (b.get().toInt() shl 16)
            v / 8_388_608f
        }
        info.bits == 32 -> b.int / 2_147_483_648f
        else -> { b.get(); 0f }
    }

    companion object {
        const val LEVELLED = "levelled.wav"
    }
}
