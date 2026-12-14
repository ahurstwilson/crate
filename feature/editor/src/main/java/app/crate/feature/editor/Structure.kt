package app.crate.feature.editor

import app.crate.feature.records.Analysis
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Finding a track's beat grid and its sections. Plain Kotlin, so it can be tested.
 *
 * Grid: the tempo (from Records' Analysis), then where the beats fall (the phase that lines up with
 * the most hits), then which beat is the "one" (the one with the most bass hits).
 * Sections: each bar gets a fingerprint (which notes, how loud, how busy); where the fingerprints
 * change from one run of bars to the next is a section change, nudged to the nearest 4 bars.
 */
object Structure {
    class Grid(val bpm: Double, val firstBeat: Long, val sure: Double)

    fun grid(mono: FloatArray, rate: Int, beatsPerBar: Int = 4): Grid {
        // Tempo from up to 90 s in the middle, where the beat is usually steadiest.
        val mid = mono.size / 2
        val half = minOf(mono.size / 2, 45 * rate)
        val (bpm, sure) = Analysis.tempo(mono.copyOfRange(mid - half, mid + half), rate)
        if (bpm <= 0) return Grid(120.0, 0, 0.0)
        val (env, fps) = Analysis.onsetEnvelope(mono, rate)
        val bass = bassEnvelope(mono, rate, fps, env.size)
        val period = fps * 60 / bpm // in envelope frames
        // The phase that lines up with the most hits.
        var bestPhase = 0.0
        var bestScore = -1.0
        var phase = 0.0
        while (phase < period) {
            val s = sumAt(env, phase, period)
            if (s > bestScore) { bestScore = s; bestPhase = phase }
            phase += 0.25
        }
        // The "one": the beat in the bar with the most bass hits.
        val bar = period * beatsPerBar
        // (The bass envelope's frames are about 2 later than the onset envelope's for the same hit.)
        val one = (0 until beatsPerBar).maxBy { b -> sumAt(bass, bestPhase + b * period, bar, look = 4) }
        val downPhase = (bestPhase + one * period) % bar
        // Beat 0: the first downbeat once the music has started (a little early is fine).
        val start = firstSound(mono, rate) * fps / rate
        var d = downPhase
        while (d + bar <= start + period * 0.25) d += bar
        while (d - bar >= 0 && d > start + period * 0.25) d -= bar
        while (d < start - period * 0.25) d += bar
        // The envelope's frame f covers sound from f × hop; its hit is about half a window in.
        val hopFrames = rate / fps
        val first = ((d * hopFrames) + 512).toLong().coerceAtLeast(0)
        return Grid(bpm, first, sure)
    }

    /** The envelope summed at each [period] from [phase]; with [look], the biggest value in the next [look] frames. */
    private fun sumAt(env: DoubleArray, phase: Double, period: Double, look: Int = 0): Double {
        var s = 0.0
        var t = phase
        while (t < env.size - 1 - look) {
            val i = t.toInt()
            val f = t - i
            s += if (look > 0) (i..i + look).maxOf { env[it] } else env[i] * (1 - f) + env[i + 1] * f
            t += period
        }
        return s
    }

    /** Rises in the deep bass (kick drums, bass notes), lined up with the onset envelope's frames. */
    private fun bassEnvelope(x: FloatArray, rate: Int, fps: Double, frames: Int): DoubleArray {
        val a = exp(-2 * Math.PI * 150.0 / rate)
        var y = 0.0
        val hop = rate / fps
        val energy = DoubleArray(frames)
        for (f in 0 until frames) {
            val from = (f * hop).toInt()
            val to = minOf(x.size, ((f + 1) * hop).toInt())
            var e = 0.0
            for (i in from until to) { y = (1 - a) * x[i] + a * y; e += y * y }
            energy[f] = sqrt(e / maxOf(1, to - from))
        }
        return DoubleArray(frames) { f -> if (f == 0) 0.0 else maxOf(0.0, energy[f] - energy[f - 1]) }
    }

    /** The first sample louder than 1% of the loudest. */
    fun firstSound(x: FloatArray, rate: Int): Int {
        val peak = x.maxOfOrNull { abs(it) } ?: return 0
        val floor = maxOf(0.003f, peak * 0.01f)
        return x.indexOfFirst { abs(it) > floor }.coerceAtLeast(0)
    }

    // ---------------------------------------------------------------- sections

    /** Bars per side when comparing runs of bars. */
    private const val SPAN = 4

    /**
     * The sections of the original, on [edit]'s grid, from its first whole bar to its last.
     * Names: "Intro" and "Outro" for quiet ends, "Break" for quiet stretches in the middle, and
     * letters for the rest, the same letter for sections that sound alike.
     */
    fun sections(mono: FloatArray, rate: Int, edit: Edit): List<Section> {
        val bpb = edit.beatsPerBar
        val firstBar = floor(edit.firstSourceBeat / bpb).toInt().coerceAtLeast(-1)
        val lastBar = floor(edit.lastSourceBeat / bpb).toInt() // exclusive
        val n = lastBar - firstBar
        if (n <= 0) return emptyList()
        val fpBar = edit.framesPerBar
        val features = ArrayList<DoubleArray>()
        val loud = DoubleArray(n)
        val busy = DoubleArray(n)
        for (k in 0 until n) {
            val a = edit.frameAt(((firstBar + k) * bpb).toDouble()).coerceIn(0, mono.size.toLong()).toInt()
            val b = minOf(mono.size, (a + fpBar).toInt())
            val x = mono.copyOfRange(a, maxOf(a, b))
            val chroma = if (x.size > 8192) Analysis.chroma(x, rate) else DoubleArray(12)
            val norm = sqrt(chroma.sumOf { it * it }).takeIf { it > 0 } ?: 1.0
            var e = 0.0
            for (v in x) e += v * v
            loud[k] = 10 * log10(e / maxOf(1, x.size) + 1e-10)
            var flips = 0
            for (i in 1 until x.size) if ((x[i] >= 0) != (x[i - 1] >= 0)) flips++
            busy[k] = flips.toDouble() / maxOf(1, x.size)
            features += DoubleArray(12) { chroma[it] / norm }
        }
        // Add loudness and busyness, scaled to count about as much as the notes.
        val lm = loud.average(); val ls = sd(loud, lm)
        val bm = busy.average(); val bs = sd(busy, bm)
        val f = features.mapIndexed { k, c -> c + doubleArrayOf((loud[k] - lm) / ls * 0.35, (busy[k] - bm) / bs * 0.25) }
        val sim = Array(n) { i -> DoubleArray(n) { j -> cosine(f[i], f[j]) } }
        // Novelty: how different the run of bars before each bar is from the run after.
        val novelty = DoubleArray(n) { i ->
            if (i < 2 || i > n - 2) 0.0 else {
                var s = 0.0
                for (a in -SPAN until SPAN) for (b in -SPAN until SPAN) {
                    val p = i + a; val q = i + b
                    if (p < 0 || q < 0 || p >= n || q >= n) continue
                    s += if ((a < 0) == (b < 0)) sim[p][q] else -sim[p][q]
                }
                s
            }
        }
        val nm = novelty.average(); val ns = sd(novelty, nm)
        val peaks = (2 until n - 1).filter { i ->
            novelty[i] > nm + 0.5 * ns && novelty[i] >= novelty[i - 1] && novelty[i] >= novelty[i + 1]
        }.sortedByDescending { novelty[it] }
        // Strongest first; each nudged to a multiple of 4 bars from the start if one is near; at least 4 bars apart.
        val cuts = ArrayList<Int>()
        for (p in peaks) {
            val near = Math.round((p - (0 - firstBar)) / 4.0).toInt() * 4 + (0 - firstBar)
            val at = if (abs(near - p) <= 1 && near in 1 until n) near else p
            if (cuts.all { abs(it - at) >= 4 } && at >= 4 && at <= n - 4) cuts += at
        }
        cuts.sort()
        val bounds = listOf(0) + cuts + n
        val parts = (0 until bounds.size - 1).map { bounds[it] until bounds[it + 1] }
        return name(parts, f, loud, busy, firstBar, bpb)
    }

    private fun name(parts: List<IntRange>, f: List<DoubleArray>, loud: DoubleArray, busy: DoubleArray, firstBar: Int, bpb: Int): List<Section> {
        val mean = parts.map { r -> DoubleArray(f[0].size) { d -> r.sumOf { f[it][d] } / r.count() } }
        val level = parts.map { r -> r.sumOf { loud[it] } / r.count() }
        val typical = level.sorted()[level.size / 2]
        val letters = ArrayList<Int>()
        var next = 0
        val out = ArrayList<Section>()
        for ((i, r) in parts.withIndex()) {
            val quiet = level[i] < typical - 4
            val name = when {
                i == 0 && parts.size > 1 && level[i] < typical - 2 -> "Intro"
                i == parts.size - 1 && parts.size > 1 && level[i] < typical - 2 -> "Outro"
                quiet -> "Break"
                else -> {
                    val same = (0 until i).firstOrNull { j -> letters.getOrElse(j) { -1 } >= 0 && cosine(mean[i], mean[j]) > 0.93 }
                    val l = if (same != null) letters[same] else next++
                    letters.add(l); "${'A' + l}"
                }
            }
            if (letters.size <= i) letters.add(-1)
            out += Section(((firstBar + r.first) * bpb).toDouble(), (r.count() * bpb).toDouble(), name)
        }
        return out
    }

    private fun sd(x: DoubleArray, m: Double): Double = sqrt(x.sumOf { (it - m) * (it - m) } / maxOf(1, x.size)).takeIf { it > 1e-9 } ?: 1.0

    private fun cosine(a: DoubleArray, b: DoubleArray): Double {
        var d = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) { d += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        return if (na <= 0 || nb <= 0) 0.0 else d / sqrt(na * nb)
    }
}
