package app.crate.feature.recorder

import app.crate.core.storage.Wav
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.log10

/**
 * "Save as tracks": where each track starts and ends (from the Now playing taps, moved by ear),
 * trimming quiet and the needle drop at the ends, and short fades so nothing clicks.
 * Plain Kotlin, so it can be tested.
 */
object TrackSplit {
    /** Fades at each end of a file: short, just enough that nothing clicks. */
    const val FADE_IN_MS = 10
    const val FADE_OUT_MS = 50
    /** A track is never shorter than this, however the cuts are moved. */
    const val MIN_MS = 2_000L
    /** Trimming only looks this far in from each end. */
    const val TRIM_LOOK_MS = 30_000
    private const val WINDOW_MS = 10

    /** One track of the recording: from [startMs] to [endMs] (before trimming). [number] counts from 1. */
    class Piece(val entry: Entry, val number: Int, val startMs: Long, val endMs: Long) {
        val lengthMs: Long get() = endMs - startMs
    }

    /**
     * The tracks the tracklist makes: one per Now playing line (records, tracks and typed lines;
     * markers and dropouts don't cut). The first starts at the very beginning of the recording (the
     * quiet and the needle drop are trimmed off later); each other one at its tap. Each cut can be
     * moved by ear ([Entry.cutMs]). A track runs until the next one starts; the last to the end.
     */
    fun pieces(rec: Recording, lengthMs: Long): List<Piece> {
        val music = rec.sorted().filter { it.isMusic }
        if (music.isEmpty() || lengthMs <= 0) return emptyList()
        val starts = LongArray(music.size)
        music.forEachIndexed { i, e ->
            val tap = if (i == 0) 0L else e.atMs
            var s = (tap + e.cutMs).coerceIn(0, lengthMs)
            if (i > 0) s = maxOf(s, starts[i - 1] + MIN_MS)
            starts[i] = s
        }
        val out = ArrayList<Piece>()
        for (i in music.indices) {
            val end = if (i + 1 < music.size) starts[i + 1] else lengthMs
            if (end - starts[i] >= 1_000) out += Piece(music[i], out.size + 1, starts[i], minOf(end, lengthMs))
        }
        return out
    }

    /** How far a cut can move: not past the track before's start or the next track's cut (keeping [MIN_MS]). */
    fun nudgeLimits(rec: Recording, entry: Entry, lengthMs: Long): LongRange {
        val music = rec.sorted().filter { it.isMusic }
        val i = music.indexOf(entry)
        if (i < 0) return 0L..0L
        val tap = if (i == 0) 0L else entry.atMs
        val prev = if (i > 0) (if (i == 1) 0L else music[i - 1].atMs) + music[i - 1].cutMs else -1L
        val next = if (i + 1 < music.size) music[i + 1].atMs + music[i + 1].cutMs else lengthMs
        val lo = if (i == 0) 0L else prev + MIN_MS
        val hi = next - MIN_MS
        return (lo - tap)..maxOf(lo - tap, hi - tap)
    }

    /** Artist and title for a tracklist line. Typed lines are split at " – " (or " - ") if they have one. */
    fun artistTitle(e: Entry): Pair<String, String> = when (e.kind) {
        Entry.TRACK -> e.artist.trim() to e.title.trim()
        Entry.RECORD -> e.artist.trim() to e.record.ifBlank { e.title }.trim()
        else -> {
            val t = e.title.trim()
            val at = listOf(" – ", " — ", " - ").map { t.indexOf(it) to it.length }.filter { it.first > 0 }.minByOrNull { it.first }
            if (at == null) "" to t else t.substring(0, at.first).trim() to t.substring(at.first + at.second).trim()
        }
    }

    /** "Artist – Title", safe as a file name on the phone, a laptop and a USB stick. */
    fun baseName(artist: String, title: String): String {
        val raw = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" – ").ifBlank { "Track" }
        return raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "-").replace(Regex("\\s+"), " ")
            .trim().trimEnd('.').take(120).trim().ifEmpty { "Track" }
    }

    /** The same names made different: the second "A – B" becomes "A – B (2)". */
    fun unique(names: List<String>): List<String> {
        val seen = HashMap<String, Int>()
        return names.map { n ->
            val k = n.lowercase()
            val count = (seen[k] ?: 0) + 1
            seen[k] = count
            if (count == 1) n else "$n ($count)"
        }
    }

    /**
     * Where the music starts and stops in a track, from its loudness every 10 ms ([db]):
     * (first window kept, window after the last kept). Quiet and short noises (a needle drop, a
     * crackle, a click when the needle lifts) before and after the music are left out. It only
     * looks [TRIM_LOOK_MS] in from each end, and leaves a track with music right at its ends alone
     * (a cut in the middle of a mix).
     */
    fun trim(db: FloatArray): Pair<Int, Int> {
        val n = db.size
        if (n < 100) return 0 to n
        val heard = db.filter { it > -90f }.sorted()
        if (heard.isEmpty()) return 0 to n
        val loud = heard[(heard.size * 0.9).toInt().coerceAtMost(heard.size - 1)]
        val threshold = maxOf(loud - 35f, -60f)
        val hold = 50 // half a second
        val need = 40 // of which most is above the line: music, not a click
        val look = TRIM_LOOK_MS / WINDOW_MS
        // Running count of windows above the line.
        val above = IntArray(n + 1)
        for (i in 0 until n) above[i + 1] = above[i] + if (db[i] > threshold) 1 else 0
        fun count(from: Int, to: Int) = above[to.coerceIn(0, n)] - above[from.coerceIn(0, n)]

        var start = 0
        for (w in 0 until minOf(n - hold, look)) {
            if (count(w, w + hold) >= need) {
                var s = w
                while (db[s] <= threshold) s++ // to the music's first loud moment
                var back = 0
                while (s > 0 && db[s - 1] > threshold && back < 50) { s--; back++ }
                start = maxOf(0, s - 2)
                break
            }
        }
        var end = n
        for (w in n downTo maxOf(hold, n - look)) {
            if (count(w - hold, w) >= need) {
                var e = w
                while (db[e - 1] <= threshold) e-- // back to the music's last loud moment
                var on = 0
                while (e < n && db[e] > threshold && on < 300) { e++; on++ }
                end = minOf(n, e + 2)
                break
            }
        }
        return if (end - start >= 100) start to end else 0 to n
    }

    /** Loudness every 10 ms of [from]..[to] frames, in dB (−100 for silence). */
    fun windows(ch: FileChannel, info: Wav.Info, from: Long, to: Long, cancelled: () -> Boolean = { false }): FloatArray {
        val per = info.sampleRate * WINDOW_MS / 1000
        val count = ((to - from) / per).toInt()
        val out = FloatArray(count)
        var w = 0
        var acc = 0.0
        var inWindow = 0
        read(ch, info, from, to, cancelled) { buf, frames ->
            for (f in 0 until frames) {
                val l = buf[2 * f]; val r = buf[2 * f + 1]
                acc += (l * l + r * r) / 2.0
                if (++inWindow == per) {
                    if (w < count) out[w++] = if (acc <= 0) -100f else (10 * log10(acc / per)).toFloat().coerceAtLeast(-100f)
                    acc = 0.0; inWindow = 0
                }
            }
        }
        return out
    }

    /** What [render] did. */
    class Rendered(val fromFrame: Long, val toFrame: Long, val trimmedStartMs: Long, val trimmedEndMs: Long)

    /**
     * Writes one track: frames [from]..[to] of the recording, trimmed if [trimEnds], with the fades.
     * [open] makes the file's writer once its length is known. Only reads the recording.
     */
    fun render(
        ch: FileChannel, info: Wav.Info, from: Long, to: Long, trimEnds: Boolean,
        open: (frames: Long) -> TrackWriter, progress: (Int) -> Unit = {}, cancelled: () -> Boolean = { false },
    ): Rendered {
        val end = to.coerceAtMost(info.frames)
        var a = from.coerceIn(0, end)
        var b = end
        if (trimEnds && b - a > info.sampleRate) {
            val (s, e) = trim(windows(ch, info, a, b, cancelled))
            val per = info.sampleRate * WINDOW_MS / 1000L
            val newA = a + s * per
            val newB = minOf(b, a + e * per)
            if (newB - newA >= info.sampleRate) { a = newA; b = newB }
        }
        val total = b - a
        val fadeIn = info.sampleRate * FADE_IN_MS / 1000
        val fadeOut = info.sampleRate * FADE_OUT_MS / 1000
        open(total).use { w ->
            var done = 0L
            var shown = -1
            read(ch, info, a, b, cancelled) { buf, frames ->
                for (f in 0 until frames) {
                    val i = done + f
                    val g = minOf(1.0, (i + 0.5) / fadeIn, (total - i - 0.5) / fadeOut).coerceAtLeast(0.0).toFloat()
                    if (g < 1f) { buf[2 * f] *= g; buf[2 * f + 1] *= g }
                }
                w.write(buf, frames)
                done += frames
                val p = (done * 100 / total.coerceAtLeast(1)).toInt()
                if (p != shown) { shown = p; progress(p) }
            }
        }
        val rate = info.sampleRate.toLong()
        return Rendered(a, b, (a - from) * 1000 / rate, (end - b) * 1000 / rate)
    }

    /** Reads frames [from]..[to] of a WAV as interleaved stereo floats, in blocks of 4096 frames. */
    fun read(ch: FileChannel, info: Wav.Info, from: Long, to: Long, cancelled: () -> Boolean = { false }, each: (FloatArray, Int) -> Unit) {
        val block = 4096
        val bytes = ByteBuffer.allocate(block * info.bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(block * 2)
        var frame = from
        val end = minOf(to, info.frames)
        while (frame < end) {
            if (cancelled()) throw InterruptedException("Stopped")
            val want = minOf(block.toLong(), end - frame).toInt()
            bytes.clear(); bytes.limit(want * info.bytesPerFrame)
            var pos = info.dataStart + frame * info.bytesPerFrame
            while (bytes.hasRemaining()) { val r = ch.read(bytes, pos); if (r <= 0) break; pos += r }
            bytes.flip()
            val frames = bytes.remaining() / info.bytesPerFrame
            if (frames == 0) break
            for (f in 0 until frames) {
                val l = sample(info, bytes)
                val r = if (info.channels >= 2) sample(info, bytes) else l
                for (c in 2 until info.channels) sample(info, bytes)
                out[2 * f] = l; out[2 * f + 1] = r
            }
            each(out, frames)
            frame += frames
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
}
