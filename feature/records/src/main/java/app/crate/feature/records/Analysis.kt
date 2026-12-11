package app.crate.feature.records

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Works out a record's BPM and key from about 30 seconds of it playing at 0%.
 * Plain Kotlin, no Android, so it can be tested with made-up audio.
 */
object Analysis {
    data class Result(
        val bpm: Double,
        /** How clear the beat was, 0–1. Under about 0.3 the BPM is a guess. */
        val bpmSure: Double,
        /** 0–11: major key with that root (0 = C); 12–23: minor. -1 if not found. */
        val key: Int,
        /** How clearly one key stood out, 0–1. */
        val keySure: Double,
    )

    fun analyse(mono: FloatArray, rate: Int): Result {
        val (bpm, bs) = tempo(mono, rate)
        val (key, ks) = key(mono, rate)
        return Result(bpm, bs, key, ks)
    }

    // Tempo

    private const val TEMPO_FFT = 1024
    private const val TEMPO_HOP = 256

    /** The onset strength: how much new sound starts in each short frame. */
    fun onsetEnvelope(x: FloatArray, rate: Int): Pair<DoubleArray, Double> {
        val frames = (x.size - TEMPO_FFT) / TEMPO_HOP
        if (frames < 16) return DoubleArray(0) to (rate.toDouble() / TEMPO_HOP)
        val window = hann(TEMPO_FFT)
        val maxBin = minOf(TEMPO_FFT / 2, (8000.0 * TEMPO_FFT / rate).toInt())
        val re = DoubleArray(TEMPO_FFT)
        val im = DoubleArray(TEMPO_FFT)
        var prev = DoubleArray(maxBin)
        val cur = DoubleArray(maxBin)
        val env = DoubleArray(frames)
        for (f in 0 until frames) {
            val start = f * TEMPO_HOP
            for (i in 0 until TEMPO_FFT) { re[i] = x[start + i] * window[i]; im[i] = 0.0 }
            fft(re, im)
            var flux = 0.0
            for (b in 1 until maxBin) {
                cur[b] = ln(1 + 100 * hypot(re[b], im[b]))
                val d = cur[b] - prev[b]
                if (d > 0) flux += d
            }
            env[f] = if (f == 0) 0.0 else flux
            prev = cur.copyOf()
        }
        // Take away the slowly changing level so only the hits are left.
        val fps = rate.toDouble() / TEMPO_HOP
        val half = (fps * 0.5).toInt()
        val out = DoubleArray(frames)
        var sum = 0.0
        var lo = 0
        var hi = -1
        for (i in 0 until frames) {
            while (hi < minOf(frames - 1, i + half)) { hi++; sum += env[hi] }
            while (lo < i - half) { sum -= env[lo]; lo++ }
            out[i] = maxOf(0.0, env[i] - sum / (hi - lo + 1))
        }
        return out to fps
    }

    /** Strength of a steady beat at [bpm]: the beat and its first harmonics, measured across the whole clip. */
    internal fun beatStrength(env: DoubleArray, fps: Double, bpm: Double, harmonics: Int = 4): Double {
        var total = 0.0
        for (h in 1..harmonics) {
            val w = 2 * PI * (bpm / 60.0) * h / fps
            var c = 0.0
            var s = 0.0
            // Rotate a phasor instead of calling sin/cos for every frame.
            val cw = cos(w)
            val sw = sin(w)
            var pc = 1.0
            var ps = 0.0
            for (v in env) {
                c += v * pc
                s += v * ps
                val n = pc * cw - ps * sw
                ps = pc * sw + ps * cw
                pc = n
            }
            total += hypot(c, s) / h
        }
        return total
    }

    /** BPM between 60 and 200, preferring the 80–160 a DJ would usually call it, and how sure it is. */
    fun tempo(x: FloatArray, rate: Int): Pair<Double, Double> {
        val (env, fps) = onsetEnvelope(x, rate)
        if (env.isEmpty() || env.sum() <= 0.0) return 0.0 to 0.0
        // Coarse: every 0.25 BPM, weighted towards 120 so half/double time is less likely.
        val coarse = ArrayList<Pair<Double, Double>>()
        var b = 60.0
        while (b <= 200.0) {
            val prior = exp(-0.5 * (log2(b / 120.0) / 0.9).let { it * it })
            coarse.add(b to beatStrength(env, fps, b) * prior)
            b += 0.25
        }
        var best = coarse.maxBy { it.second }.first
        // Through a phone mic there's little bass, so the hi-hats between beats can win and give double
        // the tempo. If a fast result also has a clear beat at half that speed, the half is the real one.
        // Most records sit between 75 and 150, so anything faster needs a beat with almost nothing at half speed
        // (a steady four-to-the-floor at 172, say) to stay fast. Halve and Double on the track fix the rare miss.
        if (best > 150 && beatStrength(env, fps, best / 2, 1) >= 0.1 * beatStrength(env, fps, best, 1)) best /= 2
        // Fine: every 0.005 BPM around the best.
        var fineBest = best
        var fineScore = -1.0
        var f = best - 0.5
        while (f <= best + 0.5) {
            val s = beatStrength(env, fps, f)
            if (s > fineScore) { fineScore = s; fineBest = f }
            f += 0.005
        }
        // How sure: how far the strongest beat stands out from all the other tempos tried.
        // Music with a beat stands 8 or more spreads clear; noise about 3.
        val raw = coarse.map { beatStrength(env, fps, it.first) }
        val mean = raw.average()
        val spread = sqrt(raw.map { (it - mean) * (it - mean) }.average())
        val z = if (spread > 0) (raw.max() - mean) / spread else 0.0
        val sure = ((z - 4) / 4).coerceIn(0.0, 1.0)
        return fineBest to sure
    }

    // Key

    private const val KEY_FFT = 8192
    private const val KEY_HOP = 4096

    // Krumhansl–Kessler key profiles.
    private val MAJOR = doubleArrayOf(6.35, 2.23, 3.48, 2.33, 4.38, 4.09, 2.52, 5.19, 2.39, 3.66, 2.29, 2.88)
    private val MINOR = doubleArrayOf(6.33, 2.68, 3.52, 5.38, 2.60, 3.53, 2.54, 4.75, 3.98, 2.69, 3.34, 3.17)

    /** How much of each of the 12 notes is in the clip, any octave. */
    fun chroma(x: FloatArray, rate: Int): DoubleArray {
        val chroma = DoubleArray(12)
        val window = hann(KEY_FFT)
        val re = DoubleArray(KEY_FFT)
        val im = DoubleArray(KEY_FFT)
        val lo = (55.0 * KEY_FFT / rate).toInt().coerceAtLeast(1)
        val hi = minOf(KEY_FFT / 2 - 1, (2000.0 * KEY_FFT / rate).toInt())
        val pcOf = IntArray(hi + 1) { -1 }
        val weight = DoubleArray(hi + 1)
        for (bin in lo..hi) {
            val freq = bin.toDouble() * rate / KEY_FFT
            val midi = 69 + 12 * log2(freq / 440.0)
            val off = abs(midi - midi.roundToInt())
            if (off > 0.4) continue
            pcOf[bin] = ((midi.roundToInt() % 12) + 12) % 12
            weight[bin] = 1 - off // bins near the note's centre count most
        }
        var start = 0
        val frame = DoubleArray(12)
        while (start + KEY_FFT <= x.size) {
            for (i in 0 until KEY_FFT) { re[i] = x[start + i] * window[i]; im[i] = 0.0 }
            fft(re, im)
            frame.fill(0.0)
            for (bin in lo..hi) {
                val pc = pcOf[bin]
                if (pc >= 0) frame[pc] += weight[bin] * sqrt(hypot(re[bin], im[bin]))
            }
            val total = frame.sum()
            if (total > 1e-9) for (i in 0 until 12) chroma[i] += frame[i] / total
            start += KEY_HOP
        }
        return chroma
    }

    /** Best matching key (0–11 major, 12–23 minor) and how clearly it won. */
    fun key(x: FloatArray, rate: Int): Pair<Int, Double> {
        val c = chroma(x, rate)
        if (c.sum() <= 0.0) return -1 to 0.0
        val scores = DoubleArray(24) { k ->
            val profile = if (k < 12) MAJOR else MINOR
            val root = k % 12
            correlation(c, DoubleArray(12) { profile[((it - root) % 12 + 12) % 12] })
        }
        val order = scores.indices.sortedByDescending { scores[it] }
        val best = order[0]
        // The relative major/minor shares the same notes and works with it anyway; compare with the next real rival.
        val rival = order.drop(1).first { !Keys.works(best, it) }
        val sure = ((scores[best] - scores[rival]) * 2.5).coerceIn(0.0, 1.0)
        return best to sure
    }

    private fun correlation(a: DoubleArray, b: DoubleArray): Double {
        val ma = a.average()
        val mb = b.average()
        var num = 0.0
        var da = 0.0
        var db = 0.0
        for (i in a.indices) {
            num += (a[i] - ma) * (b[i] - mb)
            da += (a[i] - ma) * (a[i] - ma)
            db += (b[i] - mb) * (b[i] - mb)
        }
        return if (da <= 0 || db <= 0) 0.0 else num / sqrt(da * db)
    }

    // Helpers

    private fun hann(n: Int) = DoubleArray(n) { 0.5 - 0.5 * cos(2 * PI * it / n) }

    /** In-place radix-2 FFT; size must be a power of two. */
    fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                var t = re[i]; re[i] = re[j]; re[j] = t
                t = im[i]; im[i] = im[j]; im[j] = t
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang)
            val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until len / 2) {
                    val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k + len / 2] = re[i + k] - ar
                    im[i + k + len / 2] = im[i + k] - ai
                    re[i + k] += ar
                    im[i + k] += ai
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/**
 * Keys, kept behind the scenes: the user sees "works with" or "clashes", never key names.
 * 0–11 = major with that root (0 = C), 12–23 = minor.
 */
object Keys {
    /** Position on the DJ "key wheel" (1–12) and whether it's the minor ring. */
    private fun wheel(key: Int): Pair<Int, Boolean> {
        val minor = key >= 12
        val root = key % 12
        val majorRoot = if (minor) (root + 3) % 12 else root // a minor key sits with its relative major
        return ((majorRoot * 7) % 12 + 7) % 12 + 1 to minor
    }

    /** Moves a key by a pitch change of [semitones] (rounded to the nearest step). */
    fun shift(key: Int, semitones: Double): Int {
        if (key < 0) return key
        val s = semitones.roundToInt()
        val base = if (key >= 12) 12 else 0
        return base + ((key % 12 + s) % 12 + 12) % 12
    }

    /** True if the two keys sit together: the same, next door on the wheel, or relative major/minor. */
    fun works(a: Int, b: Int): Boolean {
        if (a < 0 || b < 0) return false
        val (na, ma) = wheel(a)
        val (nb, mb) = wheel(b)
        if (na == nb) return true
        val d = abs(na - nb)
        return ma == mb && (d == 1 || d == 11)
    }

    enum class Fit(val words: String) {
        WORKS("works with ✓"), CLASHES("clashes ✗"), BETWEEN("between keys: may sound off"), UNKNOWN("key not known yet")
    }

    /**
     * Does [cue] (moved by [percent] on its fader, and by any speed change [speedFactor]) sit with [playing]
     * (moved by [playingPercent])?
     */
    fun fit(playing: Int, playingPercent: Double, cue: Int, percent: Double, speedFactor: Double = 1.0): Fit {
        if (playing < 0 || cue < 0) return Fit.UNKNOWN
        val sp = semitones(playingPercent)
        val sc = 12 * log2(speedFactor * (1 + percent / 100))
        val rel = sc - sp
        // Off a whole step by more than about a third of a step: neither key quite fits.
        if (abs(rel - rel.roundToInt()) > 0.35) return Fit.BETWEEN
        return if (works(playing, shift(cue, rel))) Fit.WORKS else Fit.CLASHES
    }

    /** Reads keys like "Am", "F#", "F♯m", "B♭", "Bb minor", "C major". Returns -1 if it can't. */
    fun parse(text: String?): Int {
        val t = text?.trim()?.replace("♯", "#")?.replace("♭", "b") ?: return -1
        if (t.isEmpty()) return -1
        val letters = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)
        var root = letters[t[0].uppercaseChar()] ?: return -1
        var i = 1
        if (i < t.length && t[i] == '#') { root++; i++ } else if (i < t.length && t[i] == 'b') { root--; i++ }
        val rest = t.substring(i).trim().lowercase()
        val minor = rest.startsWith("m") && !rest.startsWith("maj")
        return (if (minor) 12 else 0) + (root + 12) % 12
    }
}
