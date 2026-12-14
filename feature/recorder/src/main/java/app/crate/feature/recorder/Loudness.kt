package app.crate.feature.recorder

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tan

/**
 * How loud music sounds (not just its peaks), the way streaming sites measure it (ITU BS.1770,
 * "LUFS"): the sound is weighted like the ear hears it, then averaged. 0 is very loud; −14 is what
 * streaming aims for; a set recorded with headroom sits around −20. Plain Kotlin, so it can be tested.
 *
 * Feed it interleaved blocks with [add]; it keeps one number per 100 ms (the weighted power, summed
 * over the channels), which is all the measuring and levelling needs. Four hours is 144,000 numbers.
 */
class LoudnessMeter(private val rate: Int, private val channels: Int) {
    private val filters = Array(channels) { KWeighting(rate) }
    private val blockFrames = rate / 10
    private var inBlock = 0
    private var sum = 0.0
    private var peak = 0f

    /** Weighted power of each 100 ms block, summed over channels. */
    var power = FloatArray(4096); private set
    /** The loudest sample in each block, 0..1. */
    var peaks = FloatArray(4096); private set
    @Volatile var blocks = 0; private set

    fun add(buf: FloatArray, n: Int) {
        var i = 0
        while (i + channels <= n) {
            for (c in 0 until channels) {
                val x = buf[i + c]
                val y = filters[c].run(x.toDouble())
                sum += y * y
                val a = if (x < 0) -x else x
                if (a > peak) peak = a
            }
            i += channels
            if (++inBlock == blockFrames) endBlock()
        }
    }

    private fun endBlock() {
        synchronized(this) {
            if (blocks == power.size) {
                power = power.copyOf(power.size * 2)
                peaks = peaks.copyOf(peaks.size * 2)
            }
            power[blocks] = (sum / blockFrames).toFloat()
            peaks[blocks] = peak
            blocks++
        }
        sum = 0.0
        peak = 0f
        inBlock = 0
    }

    /** Loudness of the last 3 seconds (what the meter shows), or [Loudness.SILENT]. */
    fun shortTerm(): Double = synchronized(this) { Loudness.mean(power, maxOf(0, blocks - 30), blocks) }

    /** Gated loudness from block [from] to [to] (exclusive). */
    fun integrated(from: Int, to: Int): Double = synchronized(this) { Loudness.integrated(power, from, minOf(to, blocks)) }

    /** A copy of the block powers so far. */
    fun snapshot(): FloatArray = synchronized(this) { power.copyOf(blocks) }
    fun peakSnapshot(): FloatArray = synchronized(this) { peaks.copyOf(blocks) }
}

object Loudness {
    const val SILENT = -70.0
    /** Blocks per second. */
    const val PER_SECOND = 10

    fun lufs(power: Double): Double = if (power <= 1e-12) SILENT else -0.691 + 10 * log10(power)
    fun power(lufs: Double): Double = 10.0.pow((lufs + 0.691) / 10)

    /** Plain average of blocks [from, to). */
    fun mean(p: FloatArray, from: Int, to: Int): Double {
        if (to <= from) return SILENT
        var s = 0.0
        for (i in from until to) s += p[i]
        return lufs(s / (to - from))
    }

    /**
     * The standard "integrated" loudness: 400 ms windows every 100 ms; quiet windows (under −70,
     * then under 10 below the average) are left out, so gaps and fades don't drag it down.
     * [gain] optionally scales each block's power first (for "how loud would it be after levelling").
     */
    fun integrated(p: FloatArray, from: Int, to: Int, gain: ((Int) -> Double)? = null): Double {
        if (to - from < 4) return SILENT
        val windows = DoubleArray(to - from - 3) { w ->
            var s = 0.0
            for (k in 0 until 4) { val i = from + w + k; s += p[i] * (gain?.invoke(i) ?: 1.0) }
            s / 4
        }
        val abs = windows.filter { lufs(it) > SILENT }
        if (abs.isEmpty()) return SILENT
        val relGate = lufs(abs.average()) - 10
        val kept = abs.filter { lufs(it) > relGate }
        return if (kept.isEmpty()) SILENT else lufs(kept.average())
    }
}

/** The ear-like weighting: a gentle lift above 1.5 kHz and a cut of the deep lows (BS.1770). */
private class KWeighting(rate: Int) {
    private val s1: Biquad
    private val s2: Biquad

    init {
        // Stage 1: high shelf, +4 dB.
        var k = tan(PI * 1681.974450955533 / rate)
        val q1 = 0.7071752369554196
        val vh = 10.0.pow(3.999843853973347 / 20)
        val vb = vh.pow(0.4996667741545416)
        var a0 = 1 + k / q1 + k * k
        s1 = Biquad((vh + vb * k / q1 + k * k) / a0, 2 * (k * k - vh) / a0, (vh - vb * k / q1 + k * k) / a0,
            2 * (k * k - 1) / a0, (1 - k / q1 + k * k) / a0)
        // Stage 2: high pass at 38 Hz.
        k = tan(PI * 38.13547087602444 / rate)
        val q2 = 0.5003270373238773
        a0 = 1 + k / q2 + k * k
        s2 = Biquad(1.0, -2.0, 1.0, 2 * (k * k - 1) / a0, (1 - k / q2 + k * k) / a0)
    }

    fun run(x: Double) = s2.run(s1.run(x))
}

internal class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
    private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0
    fun run(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x; y2 = y1; y1 = y
        return y
    }
}

/**
 * Evening out a set: each record is measured (leaving out the first part, where it's blending
 * with the one before), then raised or lowered towards the set's usual level, with the change
 * spread over the blend so you can't hear it move. Then the whole set is brought up to streaming
 * level, with the loudest moments gently held down ([Limiter]).
 */
object Leveller {
    /** The change in level happens over this long after each record goes on. */
    const val RAMP_MS = 20_000L
    /** Left out of each record's measurement: the blend. */
    const val SKIP_MS = 30_000L
    /** No record is moved more than this. */
    const val MAX_DB = 8.0
    /** What the whole set is brought to (streaming level). */
    const val TARGET = -14.0
    /** The loudest a peak may be after levelling, in dB of full scale. */
    const val CEILING_DB = -1.0
    /** The limiter may hold peaks down by up to this much (most of the time); beyond it, the set stays quieter. */
    const val LIMIT_ROOM_DB = 4.0

    /** One stretch of the set: a record (or the bit before the first one), its loudness and its change. */
    class Part(val startMs: Long, val endMs: Long, val loudness: Double, var gainDb: Double, val label: String)

    class Plan(val parts: List<Part>, val usual: Double, val makeUpDb: Double, val before: Double, val after: Double) {
        /** dB of change at [ms]: each part's own, ramping from the one before over [RAMP_MS]. */
        fun gainDb(ms: Long): Double {
            if (parts.isEmpty()) return makeUpDb
            var i = parts.indexOfLast { it.startMs <= ms }
            if (i < 0) i = 0
            val p = parts[i]
            val g = if (i > 0 && ms < p.startMs + RAMP_MS) {
                val t = (ms - p.startMs).toDouble() / RAMP_MS
                parts[i - 1].gainDb + (p.gainDb - parts[i - 1].gainDb) * t
            } else p.gainDb
            return g + makeUpDb
        }
    }

    /**
     * [power] and [peaks]: the [LoudnessMeter]'s 100 ms blocks. [starts]: when each record went on
     * (ms), with a label each. Records shorter than a minute (or a bit before the first) are left as they are.
     */
    fun plan(power: FloatArray, peaks: FloatArray, starts: List<Pair<Long, String>>, lengthMs: Long): Plan {
        val bounds = (listOf(0L to "") + starts.filter { it.first in 1 until lengthMs }.sortedBy { it.first })
            .distinctBy { it.first }
        val parts = bounds.mapIndexed { i, (start, label) ->
            val end = bounds.getOrNull(i + 1)?.first ?: lengthMs
            val skip = if (i == 0) 0L else SKIP_MS
            val a = block(start + skip).coerceAtMost(block(end))
            var l = Loudness.integrated(power, a, block(end).coerceAtMost(power.size))
            if (l <= Loudness.SILENT) l = Loudness.integrated(power, block(start), block(end).coerceAtMost(power.size))
            Part(start, end, l, 0.0, label)
        }
        // The set's usual level: the middle of the records' levels, by length, so one odd record doesn't move it.
        val music = parts.filter { it.endMs - it.startMs >= 60_000 && it.loudness > Loudness.SILENT }
        val usual = if (music.isEmpty()) Loudness.integrated(power, 0, power.size) else weightedMedian(music)
        for (p in parts) {
            val counts = p in music
            p.gainDb = if (counts && usual > Loudness.SILENT) (usual - p.loudness).coerceIn(-MAX_DB, MAX_DB).let { if (kotlin.math.abs(it) < 0.5) 0.0 else it } else 0.0
        }
        // A short bit before the first record (talking, a gap) follows the first record's change.
        if (parts.size > 1 && parts[0] !in music) parts[0].gainDb = parts[1].gainDb
        val plan0 = Plan(parts, usual, 0.0, 0.0, 0.0)
        val before = Loudness.integrated(power, 0, power.size)
        val levelled = Loudness.integrated(power, 0, power.size) { i -> 10.0.pow(plan0.gainDb(i * 100L) / 10) }
        // Bring it to streaming level, but not so far that the limiter has to work hard: 99.5% of
        // blocks' peaks may go at most LIMIT_ROOM_DB over the ceiling.
        val peakDbs = peaks.indices.map { i -> 20 * log10(max(peaks[i].toDouble(), 1e-9)) + plan0.gainDb(i * 100L) }.sorted()
        val loudPeak = if (peakDbs.isEmpty()) -100.0 else peakDbs[((peakDbs.size - 1) * 0.995).toInt()]
        val wanted = if (levelled > Loudness.SILENT) TARGET - levelled else 0.0
        val makeUp = minOf(wanted, CEILING_DB + LIMIT_ROOM_DB - loudPeak)
        return Plan(parts, usual, makeUp, before, if (levelled > Loudness.SILENT) levelled + makeUp else Loudness.SILENT)
    }

    private fun block(ms: Long) = (ms / 100).toInt()

    private fun weightedMedian(parts: List<Part>): Double {
        val sorted = parts.sortedBy { it.loudness }
        val total = sorted.sumOf { it.endMs - it.startMs }
        var acc = 0L
        for ((i, p) in sorted.withIndex()) {
            acc += p.endMs - p.startMs
            if (acc * 2 == total && i + 1 < sorted.size) return (p.loudness + sorted[i + 1].loudness) / 2
            if (acc * 2 > total) return p.loudness
        }
        return sorted.last().loudness
    }
}

/**
 * Holds peaks under a ceiling without clicks: it looks a few milliseconds ahead, turns the level
 * down smoothly before a peak arrives, and lets it back up gently after. Stereo-linked, so the
 * picture doesn't shift. Output is [delay] frames late.
 */
class Limiter(rate: Int, private val channels: Int, ceilingDb: Double = Leveller.CEILING_DB) {
    private val ceiling = 10.0.pow(ceilingDb / 20)
    private val look = rate / 200 // 5 ms
    val delay = look - 1
    private val release = 1 - kotlin.math.exp(-1.0 / (0.15 * rate)) // 150 ms
    private val buffer = Array(channels) { DoubleArray(look) }
    private var write = 0
    // Sliding minimum of the needed gain over the last [look] frames.
    private val minIdx = IntArray(look + 1)
    private val minVal = DoubleArray(look + 1)
    private var head = 0
    private var tail = 0
    private var frame = 0
    private var held = 1.0
    private val avg = DoubleArray(look)
    private var avgSum = look.toDouble()
    private var avgPos = 0
    /** How far it turned things down, at most, in dB (for the screen). */
    var deepestDb = 0.0; private set

    init { avg.fill(1.0) }

    /** Processes interleaved [buf] in place ([n] samples). The first [delay] frames out are silence. */
    fun run(buf: FloatArray, n: Int) {
        var i = 0
        while (i + channels <= n) {
            var p = 0.0
            for (c in 0 until channels) { val a = kotlin.math.abs(buf[i + c].toDouble()); if (a > p) p = a }
            val need = if (p > ceiling) ceiling / p else 1.0
            // Push into the sliding minimum (a queue of rising values).
            while (tail != head && minVal[(tail - 1 + minVal.size) % minVal.size] >= need) tail = (tail - 1 + minVal.size) % minVal.size
            minVal[tail] = need; minIdx[tail] = frame; tail = (tail + 1) % minVal.size
            while (minIdx[head] <= frame - look) head = (head + 1) % minVal.size
            val h = minVal[head]
            held = if (h < held) h else held + (h - held) * release
            avgSum += held - avg[avgPos]
            avg[avgPos] = held
            avgPos = (avgPos + 1) % look
            val g = minOf(1.0, avgSum / look)
            if (g < 1) deepestDb = minOf(deepestDb, 20 * log10(g))
            val read = (write + 1) % look // the oldest frame: [delay] frames ago
            for (c in 0 until channels) {
                val out = buffer[c][read] * g
                buffer[c][write] = buf[i + c].toDouble()
                buf[i + c] = out.toFloat()
            }
            write = read
            frame++
            i += channels
        }
    }
}

/** The level guide's words, while recording. Plain Kotlin, so it can be tested. */
object LevelGuide {
    /** How the recording is doing over the last few seconds. */
    fun now(lufs: Double): String = when {
        lufs <= -45 -> ""
        lufs < -28 -> "Loudness ${"%.0f".format(lufs)}: quiet. Fine if it's a quiet bit; if not, turn up."
        lufs <= -14 -> "Loudness ${"%.0f".format(lufs)}: good."
        else -> "Loudness ${"%.0f".format(lufs)}: loud. Keep an eye on the peaks."
    }

    /** This record against the last one ([diffDb] > 0: this one is louder). */
    fun vsLast(diffDb: Double): String = when {
        kotlin.math.abs(diffDb) < 1.5 -> "This record is about as loud as the last ✓"
        diffDb < 0 -> "This record is ${"%.0f".format(-diffDb)} dB quieter than the last: bring its channel gain up ${amount(diffDb)}."
        else -> "This record is ${"%.0f".format(diffDb)} dB louder than the last: bring its channel gain down ${amount(diffDb)}."
    }

    /** What Records remembers about this record ([levelDb] against the usual level of your sets). */
    fun remembered(levelDb: Double, sets: Int): String {
        val times = if (sets == 1) "Last time" else "In your last $sets sets"
        return when {
            kotlin.math.abs(levelDb) < 1.5 -> "$times this record ran at your usual level."
            levelDb < 0 -> "$times this record ran ${"%.0f".format(-levelDb)} dB quieter than usual: start with its gain up ${amount(levelDb)}."
            else -> "$times this record ran ${"%.0f".format(levelDb)} dB louder than usual: start with its gain down ${amount(levelDb)}."
        }
    }

    // By the rounded number shown, so "3 dB" always reads "a little".
    private fun amount(db: Double) = when {
        kotlin.math.abs(db) < 3.5 -> "a little"
        kotlin.math.abs(db) < 6.5 -> "a fair bit"
        else -> "a lot"
    }
}
