package app.crate.feature.recorder

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import app.crate.core.storage.SafeFiles
import app.crate.core.storage.StorageFolder
import app.crate.core.storage.Wav
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest

/**
 * The stems model file (Demucs v4 "htdemucs", made into htdemucs.onnx by
 * .github/workflows/stems-model.yml). Downloaded once from Crate's own GitHub page into
 * Models/ in your folder, checked against its fingerprint (model.json), and kept there.
 */
object StemsModel {
    const val BASE = "https://github.com/ahurstwilson/crate/releases/download/stems-model-1/"
    const val FILE = "htdemucs.onnx"
    const val INFO = "model.json"
    const val ABOUT_MB = 174

    private fun dir(context: Context): DocumentFile? = StorageFolder(context).root()?.let { SafeFiles.folder(it, "Models") }

    /** The model file if it's there and complete (its size matches model.json). */
    fun find(context: Context): DocumentFile? = runCatching {
        val d = dir(context) ?: return null
        val info = d.findFile(INFO) ?: return null
        val want = JSONObject(String(SafeFiles.readBytes(context, info))).getLong("bytes")
        d.findFile(FILE)?.takeIf { it.length() == want }
    }.getOrNull()

    /** Downloads model.json, then the model, checking its fingerprint. [progress] gets 0..100. */
    fun download(context: Context, progress: (Int) -> Unit, cancelled: () -> Boolean): DocumentFile {
        val d = dir(context) ?: throw IOException("No folder chosen yet. Choose one on Crate's first screen.")
        val infoBytes = fetch(BASE + INFO).use { it.inputStream.readBytes() }
        val info = JSONObject(String(infoBytes))
        val bytes = info.getLong("bytes")
        val sha = info.getString("sha256")
        d.findFile("$FILE.part")?.delete()
        val part = d.createFile("application/octet-stream", "$FILE.part") ?: throw IOException("Couldn't create Models/$FILE.part")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            fetch(BASE + FILE).use { conn ->
                context.contentResolver.openOutputStream(part.uri, "wt")!!.use { out ->
                    conn.inputStream.use { inp ->
                        val buf = ByteArray(1 shl 16)
                        var last = -1
                        while (true) {
                            if (cancelled()) throw InterruptedException("Stopped")
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n); digest.update(buf, 0, n)
                            done += n
                            val pct = (done * 100 / bytes).toInt()
                            if (pct != last) { last = pct; progress(pct) }
                        }
                    }
                }
            }
            val got = digest.digest().joinToString("") { "%02x".format(it) }
            if (done != bytes || got != sha) throw IOException("The download didn't come through whole (got $done of $bytes bytes). Try again.")
            d.findFile(FILE)?.delete()
            if (!part.renameTo(FILE)) throw IOException("Couldn't rename Models/$FILE.part")
            SafeFiles.writeAtomically(context, d, INFO, infoBytes)
            Log.i(TAG, "Stems model downloaded: $bytes bytes, sha256 ok")
            return d.findFile(FILE) ?: throw IOException("Models/$FILE went missing")
        } catch (e: Throwable) {
            runCatching { part.delete() }
            throw e
        }
    }

    private class Conn(val c: HttpURLConnection) : AutoCloseable {
        val inputStream get() = c.inputStream
        override fun close() = c.disconnect()
    }

    private fun fetch(url: String): Conn {
        var u = URL(url)
        repeat(5) {
            val c = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000; readTimeout = 60_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Crate")
            }
            val code = c.responseCode
            if (code in 300..399) { u = URL(u, c.getHeaderField("Location")); c.disconnect(); return@repeat }
            if (code != 200) { c.disconnect(); throw IOException("The download page answered $code") }
            return Conn(c)
        }
        throw IOException("Too many redirects")
    }

    /**
     * Opens the network. ONNX Runtime wants a file path: the file in your folder is handed over
     * as /proc/self/fd/N; if the phone won't allow that, it's copied into the app's own storage once.
     */
    fun open(context: Context, file: DocumentFile, threads: Int): StemsNet {
        val pfd = context.contentResolver.openFileDescriptor(file.uri, "r") ?: throw IOException("Couldn't open Models/$FILE")
        val direct = pfd.use { runCatching { StemsNet("/proc/self/fd/${it.fd}", threads) } }
        direct.getOrNull()?.let { return it }
        Log.w(TAG, "Couldn't open the model in place; copying it", direct.exceptionOrNull())
        val copy = File(context.noBackupFilesDir, FILE)
        if (copy.length() != file.length()) {
            context.contentResolver.openInputStream(file.uri)!!.use { inp -> copy.outputStream().use { inp.copyTo(it, 1 shl 16) } }
        }
        return StemsNet(copy.path, threads)
    }

    const val TAG = "CrateStems"
}

/** How warm the phone is, for the trial's notes. */
data class PhoneHeat(val batteryC: Float, val thermal: String, val batteryPct: Int, val charging: Boolean) {
    override fun toString() = "phone %.1f °C, %s, battery %d%%%s".format(batteryC, thermal, batteryPct, if (charging) " (charging)" else "")

    companion object {
        fun read(context: Context): PhoneHeat {
            val b = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val temp = (b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
            val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val plugged = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            val pm = context.getSystemService(PowerManager::class.java)
            val status = when (pm?.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "cool"
                PowerManager.THERMAL_STATUS_LIGHT -> "a little warm"
                PowerManager.THERMAL_STATUS_MODERATE -> "warm (slowing a little)"
                PowerManager.THERMAL_STATUS_SEVERE -> "hot (slowing down)"
                PowerManager.THERMAL_STATUS_CRITICAL, PowerManager.THERMAL_STATUS_EMERGENCY, PowerManager.THERMAL_STATUS_SHUTDOWN -> "very hot"
                else -> "heat not known"
            }
            return PhoneHeat(temp, status, if (scale > 0 && level >= 0) level * 100 / scale else -1, plugged)
        }
    }
}

/**
 * One split: a stretch of a recording becomes drums, bass, vocals and other, as 24-bit WAVs at
 * the recording's own rate in Exports/<recording>/stems/<name>/. The recording is only read.
 * Steps: the stretch is changed to 44.1 kHz (what the network knows) into a scratch file, split
 * piece by piece, then each stem is changed back to the recording's rate and saved.
 */
class StemsJob(context: Context) {
    private val app = context.applicationContext

    class Done(val dir: DocumentFile, val files: List<DocumentFile>, val musicMs: Long, val tookMs: Long, val splitMs: Long, val pieces: Int)

    /** Where a split's files go. */
    fun folder(recordingName: String, name: String, create: Boolean): DocumentFile? {
        val root = StorageFolder(app).root() ?: return null
        if (!create) {
            return root.findFile("Exports")?.findFile(SafeFiles.safeName(recordingName))?.findFile("stems")?.findFile(name)
        }
        return SafeFiles.folder(SafeFiles.folder(SafeFiles.folder(SafeFiles.folder(root, "Exports"), SafeFiles.safeName(recordingName)), "stems"), name)
    }

    fun run(
        source: DocumentFile, recordingName: String, name: String, fromMs: Long, toMs: Long, net: StemsCore.Net,
        status: (phase: String, fraction: Float, leftMs: Long) -> Unit, cancelled: () -> Boolean,
    ): Done {
        val t0 = System.nanoTime()
        val scratch = File(app.cacheDir, "stems").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val inFile = File(scratch, "in.raw")
        val stemFiles = (0 until StemsCore.STEMS).map { File(scratch, "stem$it.raw") }
        try {
            app.contentResolver.openFileDescriptor(source.uri, "r")!!.use { pfd ->
                val ch = FileInputStream(pfd.fileDescriptor).channel
                val info = Wav.read(ch)
                val rate = info.sampleRate
                val from = fromMs * rate / 1000
                val to = minOf(toMs * rate / 1000, info.frames)
                if (to - from < rate) throw IOException("That's less than a second of sound.")

                // 1. The stretch at 44.1 kHz, into a scratch file; its average level and spread.
                status("Getting the sound ready…", 0f, -1)
                val inFrames = Resample.frames(to - from, rate, StemsCore.RATE)
                var sum = 0.0; var sq = 0.0
                RandomAccessFile(inFile, "rw").use { raf ->
                    val out = raf.channel
                    val conv = Resample.Stereo(rate, StemsCore.RATE, to - from)
                    TrackSplit.read(ch, info, from, to, cancelled) { buf, n ->
                        conv.push(buf, n, last = false) { l, r, m ->
                            for (i in 0 until m) { val v = (l[i] + r[i]) * 0.5; sum += v; sq += v * v }
                            writeStereo(out, l, r, m)
                        }
                    }
                    conv.push(FloatArray(0), 0, last = true) { l, r, m ->
                        for (i in 0 until m) { val v = (l[i] + r[i]) * 0.5; sum += v; sq += v * v }
                        writeStereo(out, l, r, m)
                    }
                }
                val frames = inFile.length() / 8
                check(frames == inFrames) { "Rate change made $frames frames, expected $inFrames" }
                val mean = sum / frames
                val std = Math.sqrt(maxOf(1e-12, (sq / frames - mean * mean) * frames / maxOf(1, frames - 1)))

                // 2. Split, piece by piece.
                val splitStart = System.nanoTime()
                val pieces = StemsCore.pieces(frames)
                val outs = stemFiles.map { RandomAccessFile(it, "rw") }
                try {
                    RandomAccessFile(inFile, "r").use { input ->
                        val inCh = input.channel
                        val bytes = ByteBuffer.allocate(StemsCore.SEG * 8).order(ByteOrder.LITTLE_ENDIAN)
                        status("Splitting: piece 1 of $pieces…", 0.02f, -1)
                        StemsCore.Splitter(net).split(frames, mean.toFloat(), std.toFloat(),
                            read = { start, l, r -> readStereo(inCh, bytes, start, frames, l, r) },
                            write = { s, l, r, n -> writeStereo(outs[s].channel, l, r, n) },
                            progress = { done, total ->
                                val spent = (System.nanoTime() - splitStart) / 1_000_000
                                val per = spent / done
                                // Saving afterwards takes about a piece's worth of time.
                                val left = per * (total - done) + per
                                status("Splitting: piece ${minOf(done + 1, total)} of $total…", 0.02f + 0.93f * done / total, left)
                                Log.i(StemsModel.TAG, "Piece $done of $total after ${spent} ms")
                            },
                            cancelled = cancelled)
                    }
                } finally {
                    outs.forEach { runCatching { it.close() } }
                }
                val splitMs = (System.nanoTime() - splitStart) / 1_000_000

                // 3. Each stem back at the recording's rate, as a 24-bit WAV.
                val dir = folder(recordingName, name, create = true) ?: throw IOException("No folder chosen yet.")
                val saved = ArrayList<DocumentFile>()
                for (s in 0 until StemsCore.STEMS) {
                    if (cancelled()) throw InterruptedException("Stopped")
                    status("Saving ${StemsCore.NAMES[s]}…", 0.95f + 0.05f * s / 4, -1)
                    saved += saveWav(dir, "${StemsCore.NAMES[s]}.wav", stemFiles[s], frames, rate, cancelled)
                }
                val took = (System.nanoTime() - t0) / 1_000_000
                return Done(dir, saved, (to - from) * 1000 / rate, took, splitMs, pieces)
            }
        } finally {
            inFile.delete(); stemFiles.forEach { it.delete() }
        }
    }

    private fun saveWav(dir: DocumentFile, fileName: String, raw: File, frames: Long, rate: Int, cancelled: () -> Boolean): DocumentFile {
        val partName = "$fileName.part"
        dir.findFile(partName)?.delete()
        val part = dir.createFile("application/octet-stream", partName) ?: throw IOException("Couldn't create $partName")
        try {
            val outFrames = app.contentResolver.openFileDescriptor(part.uri, "rw")!!.use { pfd ->
                val fos = FileOutputStream(pfd.fileDescriptor)
                val out = fos.channel
                out.truncate(0)
                out.write(Wav.header(rate, 2, 24, 0), 0)
                var pos = Wav.HEADER_BYTES.toLong()
                var written = 0L
                val conv = Resample.Stereo(StemsCore.RATE, rate, frames)
                val bytes = ByteBuffer.allocate(4096 * 6 * 2).order(ByteOrder.LITTLE_ENDIAN)
                fun put(l: FloatArray, r: FloatArray, n: Int) {
                    var i = 0
                    while (i < n) {
                        bytes.clear()
                        val m = minOf(4096, n - i)
                        for (k in i until i + m) { put24(bytes, l[k]); put24(bytes, r[k]) }
                        bytes.flip()
                        while (bytes.hasRemaining()) pos += out.write(bytes, pos)
                        i += m
                    }
                    written += n
                }
                RandomAccessFile(raw, "r").use { input ->
                    val ch = input.channel
                    val block = 1 shl 15
                    val buf = ByteBuffer.allocate(block * 8).order(ByteOrder.LITTLE_ENDIAN)
                    val l = FloatArray(block); val r = FloatArray(block)
                    var f = 0L
                    while (f < frames) {
                        if (cancelled()) throw InterruptedException("Stopped")
                        val n = readStereo(ch, buf, f, frames, l, r, minOf(block.toLong(), frames - f).toInt())
                        conv.push(interleave(l, r, n), n, last = false) { a, b, m -> put(a, b, m) }
                        f += n
                    }
                    conv.push(FloatArray(0), 0, last = true) { a, b, m -> put(a, b, m) }
                }
                out.write(Wav.header(rate, 2, 24, written * 6), 0)
                fos.fd.sync()
                written
            }
            dir.findFile(fileName)?.delete()
            if (!part.renameTo(fileName)) throw IOException("Couldn't rename $partName")
            Log.i(StemsModel.TAG, "Saved $fileName: $outFrames frames at $rate Hz")
            return dir.findFile(fileName) ?: part
        } catch (e: Throwable) {
            runCatching { part.delete() }
            throw e
        }
    }

    private fun interleave(l: FloatArray, r: FloatArray, n: Int) = FloatArray(2 * n).also { for (i in 0 until n) { it[2 * i] = l[i]; it[2 * i + 1] = r[i] } }

    private fun put24(b: ByteBuffer, v: Float) {
        val s = (v.coerceIn(-1f, 1f) * 8_388_607f).let { Math.round(it) }
        b.put(s.toByte()); b.put((s shr 8).toByte()); b.put((s shr 16).toByte())
    }

    private fun writeStereo(ch: FileChannel, l: FloatArray, r: FloatArray, n: Int) {
        val b = ByteBuffer.allocate(n * 8).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) { b.putFloat(l[i]); b.putFloat(r[i]) }
        b.flip()
        while (b.hasRemaining()) ch.write(b)
    }

    /** Reads frames from [start] (may be before 0) of a scratch file into l and r; outside the file is left as it is. */
    private fun readStereo(ch: FileChannel, buf: ByteBuffer, start: Long, frames: Long, l: FloatArray, r: FloatArray, count: Int = l.size): Int {
        val a = maxOf(0L, start)
        val b = minOf(frames, start + count)
        if (b <= a) return 0
        val n = (b - a).toInt()
        buf.clear(); buf.limit(n * 8)
        var pos = a * 8
        while (buf.hasRemaining()) { val got = ch.read(buf, pos); if (got <= 0) break; pos += got }
        buf.flip()
        val off = (a - start).toInt()
        for (i in 0 until n) { l[off + i] = buf.float; r[off + i] = buf.float }
        return n
    }
}

/** Changing the sample rate of interleaved stereo, using [StemsCore.Resampler] for each side. */
object Resample {
    fun frames(inFrames: Long, from: Int, to: Int) = if (from == to) inFrames else StemsCore.Resampler.outFrames(inFrames, from, to)

    class Stereo(private val from: Int, private val to: Int, private val totalIn: Long) {
        private val left = StemsCore.Resampler(from, to)
        private val right = StemsCore.Resampler(from, to)

        /** Interleaved stereo in; [out] gets left, right and the frame count when there's output. */
        fun push(interleaved: FloatArray, n: Int, last: Boolean, out: (FloatArray, FloatArray, Int) -> Unit) {
            val l = FloatArray(n); val r = FloatArray(n)
            for (i in 0 until n) { l[i] = interleaved[2 * i]; r[i] = interleaved[2 * i + 1] }
            if (from == to) { if (n > 0) out(l, r, n); return }
            val a = left.push(l, n, last, totalIn)
            val b = right.push(r, n, last, totalIn)
            check(a.size == b.size)
            if (a.isNotEmpty()) out(a, b, a.size)
        }
    }
}
