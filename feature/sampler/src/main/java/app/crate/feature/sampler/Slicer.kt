package app.crate.feature.sampler

import app.crate.feature.records.Analysis
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Where to cut a sample: on the hits, into equal parts, or on the beat. Cuts are moved onto a
 * quiet point (where the wave crosses zero) so slices don't click. Plain Kotlin, no Android,
 * so it can be tested with made-up audio. Works on one channel (left and right mixed).
 */
object Slicer {
    /** Hits closer than this are taken as one. */
    const val MIN_GAP_MS = 60
    private const val HOP = 256  // about 5 ms

    fun mono(stereo: FloatArray): FloatArray = FloatArray(stereo.size / 2) { (stereo[it * 2] + stereo[it * 2 + 1]) * 0.5f }

    /**
     * Cuts on the hits (drums, notes starting). [sensitivity] 0 keeps only the biggest hits,
     * 1 finds every little one. At most [max] cuts; the strongest win.
     */
    fun hits(x: FloatArray, rate: Int, sensitivity: Float, max: Int = Kit.PADS): List<Long> {
        val peak = x.maxOfOrNull { abs(it) } ?: 0f
        if (peak < 1e-4f) return listOf(0L)
        val firstSound = x.indexOfFirst { abs(it) > peak * 0.02f }.coerceAtLeast(0)
        val start = snap(x, firstSound.toLong() - rate / 1000, rate).coerceAtMost(firstSound.toLong())
        val env = strength(x)
        val fps = rate.toDouble() / HOP
        if (env.size < 4) return listOf(start)

        val sorted = env.sorted()
        val ref = maxOf(sorted[((sorted.size - 1) * 0.99).toInt()], 1e-9)
        val s = sensitivity.coerceIn(0f, 1f)
        val loud = 1f - s
        val threshold = ref * (0.6 * loud * loud * loud + 0.03)
        val gapFrames = (MIN_GAP_MS * fps / 1000).toInt().coerceAtLeast(1)

        // Peaks of the onset strength above the threshold, strongest first.
        val candidates = (env.indices).filter { i ->
            val v = env[i]
            v >= threshold && (maxOf(0, i - 3)..minOf(env.size - 1, i + 3)).all { j -> env[j] < v || (env[j] == v && j >= i) }
        }.sortedByDescending { env[it] }
        val taken = ArrayList<Int>()
        for (c in candidates) {
            if (taken.size >= max) break
            if (taken.none { abs(it - c) < gapFrames }) taken.add(c)
        }
        val gap = MIN_GAP_MS.toLong() * rate / 1000
        val cuts = taken.map { attack(x, it, rate) }.sorted().toMutableList()
        // The sound's very start is always a cut, unless a hit is right there.
        if (cuts.isEmpty() || cuts.first() - start > gap) cuts.add(0, start) else cuts[0] = minOf(cuts[0], start)
        return dedupe(cuts, gap).take(max)
    }

    /** [parts] equal slices, each cut moved to the nearest quiet point. */
    fun equal(x: FloatArray, rate: Int, parts: Int): List<Long> {
        val n = parts.coerceIn(1, Kit.PADS)
        val frames = x.size.toLong()
        return dedupe((0 until n).map { i -> if (i == 0) 0L else snap(x, frames * i / n, rate) }, 1)
    }

    /**
     * A cut every [beatsPerSlice] beats from [firstBeat] at [bpm]. What's before the first beat
     * isn't on a pad. At most [max] cuts.
     */
    fun beats(x: FloatArray, rate: Int, bpm: Double, firstBeat: Long, beatsPerSlice: Double, max: Int = Kit.PADS): List<Long> {
        if (bpm <= 0 || beatsPerSlice <= 0) return listOf(firstBeat.coerceIn(0, maxOf(0, x.size - 1L)))
        val step = 60.0 / bpm * beatsPerSlice * rate
        val out = ArrayList<Long>()
        var k = 0
        while (out.size < max) {
            val at = (firstBeat + k * step).roundToLong()
            if (at >= x.size - rate / 100) break // nothing left but a sliver
            out.add(if (k == 0) at.coerceAtLeast(0) else snap(x, at, rate))
            k++
        }
        return dedupe(out, 1)
    }

    /**
     * A first guess at the BPM. Longer sounds: from the beat (as Records' Listen does). Short
     * loops: the length taken as 1, 2, 4… bars, picking the tempo nearest 100.
     */
    fun guessBpm(x: FloatArray, rate: Int): Double {
        val seconds = x.size.toDouble() / rate
        if (seconds >= 6) {
            val (bpm, sure) = Analysis.tempo(x, rate)
            if (bpm > 0 && sure >= 0.2) return bpm
        }
        if (seconds < 0.3) return 0.0
        val options = listOf(1, 2, 4, 8, 16, 32, 64, 128).map { beats -> 60.0 * beats / seconds }.filter { it in 70.0..160.0 }
        return options.minByOrNull { abs(it - 100) } ?: 0.0
    }

    /**
     * Where the sound really starts and ends, leaving off dead space (a YouTube recording's silent
     * start and end, say). Anything quieter than about −50 dB, or 1% of the loudest moment, counts
     * as silence. The start is a touch early and the end lets the last sound ring out a little.
     */
    fun sound(x: FloatArray, rate: Int): LongRange {
        val peak = x.maxOfOrNull { abs(it) } ?: 0f
        if (peak < 1e-4f) return 0L until x.size.toLong()
        val floor = maxOf(0.003f, peak * 0.01f)
        val first = x.indexOfFirst { abs(it) > floor }
        val last = x.indexOfLast { abs(it) > floor }
        val start = snap(x, first - rate * 5L / 1000, rate).coerceIn(0, first.toLong())
        val end = (last + rate / 20L).coerceAtMost(x.size.toLong())
        return start until end
    }

    /** The first hit, for where the beat grid starts. */
    fun firstHit(x: FloatArray, rate: Int): Long = hits(x, rate, 0.4f, 4).firstOrNull() ?: 0L

    /**
     * The nearest point to [at] where the wave crosses zero, looking back up to 3 ms and ahead
     * up to 1 ms (a cut slightly early keeps the hit's start). If there's none, the quietest sample there.
     */
    fun snap(x: FloatArray, at: Long, rate: Int): Long {
        if (x.isEmpty()) return 0
        val a = at.coerceIn(0, x.size - 1L).toInt()
        val back = rate * 3 / 1000
        val fwd = rate / 1000
        var best = -1
        var bestDist = Int.MAX_VALUE
        for (i in maxOf(1, a - back)..minOf(x.size - 1, a + fwd)) {
            val crosses = (x[i - 1] <= 0f && x[i] > 0f) || (x[i - 1] >= 0f && x[i] < 0f) || x[i] == 0f
            // Ahead counts double, so a crossing just before wins over one just after.
            val d = if (i >= a) (i - a) * 2 else a - i
            if (crosses && d < bestDist) { best = i; bestDist = d }
        }
        if (best >= 0) return best.toLong()
        var quiet = a
        for (i in maxOf(0, a - back)..minOf(x.size - 1, a + fwd)) if (abs(x[i]) < abs(x[quiet])) quiet = i
        return quiet.toLong()
    }

    /**
     * How much louder each 256-sample step gets than the steps just before: big for a hit,
     * nothing for a fading sound. Level counts the wave and its steepness, so hi-hats count too.
     */
    internal fun strength(x: FloatArray): DoubleArray {
        val win = HOP * 2
        val frames = (x.size - win) / HOP + 1
        if (frames < 3) return DoubleArray(0)
        val level = DoubleArray(frames) { f ->
            var a = 0.0
            var d = 0.0
            val from = f * HOP
            for (i in from until from + win) {
                a += x[i].toDouble() * x[i]
                if (i > 0) { val df = (x[i] - x[i - 1]).toDouble(); d += df * df }
            }
            kotlin.math.sqrt(a / win) + 2 * kotlin.math.sqrt(d / win)
        }
        // Compared with the loudest of the steps just before (not the one right before, as a hit
        // can take two steps to arrive), so the wobble of a steady chord doesn't count as a hit.
        return DoubleArray(frames) { f ->
            var before = 0.0
            for (j in maxOf(0, f - 6)..f - 2) before = maxOf(before, level[j])
            if (f < 2) level[f] else maxOf(0.0, level[f] - before)
        }
    }

    /** From an onset-strength frame, the moment the hit starts, a millisecond early and on a quiet point. */
    private fun attack(x: FloatArray, frame: Int, rate: Int): Long {
        val block = 32
        val lo = maxOf(0, frame * HOP - HOP * 2)
        val hi = minOf(x.size, frame * HOP + HOP * 3)
        val blocks = (hi - lo) / block
        if (blocks < 2) return snap(x, lo.toLong(), rate)
        // Level of each block, counting steepness most (the click of a hit stands out from music behind it).
        val e = DoubleArray(blocks) { b ->
            var a = 0.0
            var d = 0.0
            for (i in lo + b * block until lo + (b + 1) * block) {
                a += x[i].toDouble() * x[i]
                if (i > 0) { val df = (x[i] - x[i - 1]).toDouble(); d += df * df }
            }
            0.5 * kotlin.math.sqrt(a / block) + 4 * kotlin.math.sqrt(d / block)
        }
        // The block that's most above the blocks just before it.
        var best = 0
        var bestRise = Double.NEGATIVE_INFINITY
        for (b in 1 until blocks) {
            var before = 0.0
            for (j in maxOf(0, b - 4) until b) before = maxOf(before, e[j])
            val rise = e[b] - before
            if (rise > bestRise) { bestRise = rise; best = b }
        }
        val start = lo + best * block
        return snap(x, start.toLong() - rate / 1000, rate)
    }

    private fun dedupe(cuts: List<Long>, gap: Long): List<Long> {
        val out = ArrayList<Long>()
        for (c in cuts.sorted()) if (out.isEmpty() || c - out.last() >= gap) out.add(c)
        return out
    }
}

/**
 * Changes a sound's sample rate (44.1 kHz files to Crate's 48 kHz, say) with a windowed-sinc
 * filter, so it sounds the same and adds no harshness. Plain Kotlin.
 */
object Resample {
    private const val HALF_WIDTH = 16  // taps each side, at full bandwidth
    private const val STEPS = 512      // table points per sample

    /** Any channels at any rate to interleaved stereo at [to]. Mono is copied to both sides; more than 2 channels keep the first 2. */
    fun toStereo(interleaved: FloatArray, channels: Int, from: Int, to: Int): FloatArray {
        if (channels == 2 && from == to) return interleaved // already right: no copies (2 minutes is 46 MB)
        val frames = interleaved.size / channels
        val left = FloatArray(frames) { interleaved[it * channels] }
        val right = if (channels == 1) left else FloatArray(frames) { interleaved[it * channels + 1] }
        val l = channel(left, from, to)
        val r = if (channels == 1) l else channel(right, from, to)
        val out = FloatArray(l.size * 2)
        for (i in l.indices) { out[i * 2] = l[i]; out[i * 2 + 1] = r[i] }
        return out
    }

    fun channel(x: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to || x.isEmpty()) return x
        val ratio = to.toDouble() / from
        val cutoff = minOf(1.0, ratio) * 0.97
        val half = HALF_WIDTH / cutoff // in input samples
        val table = kernel(cutoff, half)
        val outLen = (x.size * ratio).toLong().toInt()
        val out = FloatArray(outLen)
        val hw = half.toInt() + 1
        for (n in 0 until outLen) {
            val t = n / ratio
            val centre = t.toInt()
            var sum = 0.0
            for (k in centre - hw + 1..centre + hw) {
                if (k < 0 || k >= x.size) continue
                val d = abs(t - k)
                if (d >= half) continue
                val pos = d * STEPS
                val i = pos.toInt()
                val frac = pos - i
                val w = table[i] + (table[i + 1] - table[i]) * frac
                sum += x[k] * w
            }
            out[n] = sum.toFloat()
        }
        return out
    }

    /** The filter's shape from 0 to [half] samples away: sinc times a Blackman window. */
    private fun kernel(cutoff: Double, half: Double): DoubleArray {
        val n = (half * STEPS).toInt() + 2
        return DoubleArray(n) { i ->
            val d = i.toDouble() / STEPS
            if (d >= half) 0.0 else {
                val sinc = if (d == 0.0) 1.0 else kotlin.math.sin(Math.PI * cutoff * d) / (Math.PI * cutoff * d)
                val w = d / half // 0 at the centre, 1 at the edge
                val blackman = 0.42 + 0.5 * kotlin.math.cos(Math.PI * w) + 0.08 * kotlin.math.cos(2 * Math.PI * w)
                cutoff * sinc * blackman
            }
        }
    }
}
