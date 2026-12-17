package app.crate.feature.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/**
 * The stems trial's sums (17 Dec). Expected numbers come from tools/stems/stems_ref.py, which
 * was checked against Meta's own Demucs in the cloud (one piece agreed to 78 dB).
 */
class StemsTest {
    private val seg = StemsCore.SEG

    /** The same test piece as the Python numbers were made from. */
    private fun piece(): FloatArray {
        val m = FloatArray(2 * seg)
        for (i in 0 until seg) {
            m[i] = (0.3 * sin(2 * PI * 440 * i / 44100) + 0.1 * sin(2 * PI * 3000 * i / 44100 + 0.3) * (i.toDouble() / seg)).toFloat()
            m[seg + i] = (0.2 * cos(2 * PI * 97 * i / 44100) + 0.05 * sin(i * 0.0001)).toFloat()
        }
        return m
    }

    private fun snr(got: FloatArray, want: FloatArray, from: Int = 0, to: Int = want.size): Double {
        var s = 0.0; var e = 0.0
        for (i in from until to) { s += want[i].toDouble() * want[i]; val d = got[i] - want[i]; e += d.toDouble() * d }
        return 10 * log10(s / maxOf(e, 1e-30))
    }

    @Test fun fftMatchesASlowFourierSum() {
        val n = 4096
        val fft = StemsCore.Fft(n)
        val re = DoubleArray(n) { sin(it * 0.37) + 0.5 * cos(it * 1.9) }
        val im = DoubleArray(n) { 0.3 * sin(it * 0.011) }
        val r0 = re.copyOf(); val i0 = im.copyOf()
        fft.run(re, im, inverse = false)
        for (k in listOf(0, 1, 17, 240, 2048, 4095)) {
            var sr = 0.0; var si = 0.0
            for (t in 0 until n) { val a = -2 * PI * k * t / n; sr += r0[t] * cos(a) - i0[t] * sin(a); si += r0[t] * sin(a) + i0[t] * cos(a) }
            assertEquals(sr, re[k], 1e-6); assertEquals(si, im[k], 1e-6)
        }
        fft.run(re, im, inverse = true)
        for (t in 0 until n) { assertEquals(r0[t], re[t] / n, 1e-9); assertEquals(i0[t], im[t] / n, 1e-9) }
    }

    @Test fun theSpectrumIsWhatDemucsSees() {
        val spec = FloatArray(StemsCore.SPEC_SIZE)
        StemsCore.Spectrum().forward(piece(), spec)
        val f = StemsCore.FRAMES
        val b = StemsCore.BINS
        val want = listOf(
            Triple(0, 41, 0) to -1.086009e+00f,
            Triple(1, 41, 100) to 1.075758e+00f,
            Triple(2, 9, 335) to 2.216672e+00f,
            Triple(3, 9, 7) to 2.000297e+00f,
            Triple(0, 279, 200) to 7.092316e-01f,
            Triple(1, 279, 1) to -7.026629e-03f,
            Triple(2, 0, 50) to -1.430604e+00f,
            Triple(3, 1000, 300) to -2.898275e-11f,
        )
        for ((at, v) in want) {
            val (c, k, t) = at
            assertEquals("channel $c bin $k frame $t", v, spec[c * b * f + k * f + t], 2e-4f + abs(v) * 1e-4f)
        }
    }

    @Test fun backToSoundIsWhatDemucsMakes() {
        val spec = FloatArray(StemsCore.SPEC_SIZE)
        val sp = StemsCore.Spectrum()
        sp.forward(piece(), spec)
        val out = FloatArray(StemsCore.SPEC_OUT_SIZE)
        val f = StemsCore.FRAMES
        val b = StemsCore.BINS
        for (i in spec.indices) out[2 * StemsCore.SPEC_SIZE + i] = spec[i] * 0.5f
        for (t in 0 until f) out[2 * StemsCore.SPEC_SIZE + b * f + t] = 0.7f // junk imaginary part at the lowest bin: ignored
        val y = FloatArray(2 * seg)
        sp.inverseAdd(out, 2, y)
        val want = listOf(
            (0 to 0) to 5.751306e-07f,
            (0 to 10) to 4.463354e-02f,
            (0 to 1000) to -2.087151e-02f,
            (1 to 170000) to 6.445968e-02f,
            (0 to 343979) to -8.843236e-03f,
            (1 to 343000) to -8.668331e-02f,
            (1 to 5) to 5.024767e-02f,
        )
        for ((at, v) in want) {
            val (c, n) = at
            assertEquals("channel $c sample $n", v, y[c * seg + n], 1e-5f)
        }
    }

    /** A pretend network that gives each stem a quarter of the sound: the four must add up to the track. */
    @Test fun piecesJoinBackIntoTheWholeTrack() {
        val frames = (seg * 2.6).toLong() // four overlapping pieces, the last one short
        val left = FloatArray(frames.toInt()) { (0.4 * sin(2 * PI * 220 * it / 44100) + 0.2 * sin(2 * PI * 1234.5 * it / 44100)).toFloat() }
        val right = FloatArray(frames.toInt()) { (0.3 * cos(2 * PI * 330 * it / 44100)).toFloat() }
        val quarter = StemsCore.Net { _, spec, specOut, waveOut ->
            for (s in 0 until StemsCore.STEMS) for (i in spec.indices) specOut[s * spec.size + i] = spec[i] * 0.25f
            waveOut.fill(0f)
        }
        var mean = 0.0; var sq = 0.0
        for (i in 0 until frames.toInt()) { val v = (left[i] + right[i]) / 2.0; mean += v; sq += v * v }
        mean /= frames; val std = kotlin.math.sqrt(sq / frames - mean * mean)
        val sumL = FloatArray(frames.toInt()); val sumR = FloatArray(frames.toInt())
        val written = LongArray(4)
        var lastProgress = 0 to 0
        StemsCore.Splitter(quarter).split(frames, mean.toFloat(), std.toFloat(),
            read = { from, l, r -> for (i in l.indices) { val at = from + i; if (at in 0 until frames) { l[i] = left[at.toInt()]; r[i] = right[at.toInt()] } } },
            write = { s, l, r, n -> for (i in 0 until n) { val at = (written[s] + i).toInt(); sumL[at] += l[i]; sumR[at] += r[i] }; written[s] += n.toLong() },
            progress = { d, t -> lastProgress = d to t })
        for (s in 0 until 4) assertEquals(frames, written[s])
        assertEquals(4 to 4, lastProgress)
        assertEquals(4, StemsCore.pieces(frames))
        // The very ends lose a little (as in Demucs); the rest is the track again.
        val edge = 4096
        assertTrue("left ${snr(sumL, left, edge, frames.toInt() - edge)}", snr(sumL, left, edge, frames.toInt() - edge) > 40)
        assertTrue("right ${snr(sumR, right, edge, frames.toInt() - edge)}", snr(sumR, right, edge, frames.toInt() - edge) > 40)
    }

    @Test fun stoppingStops() {
        val net = StemsCore.Net { _, _, _, _ -> }
        var threw = false
        try {
            StemsCore.Splitter(net).split(seg * 3L, 0f, 1f, { _, _, _ -> }, { _, _, _, _ -> }, cancelled = { true })
        } catch (e: InterruptedException) { threw = true }
        assertTrue(threw)
    }

    private fun resample(x: FloatArray, from: Int, to: Int, block: Int): FloatArray {
        val r = StemsCore.Resampler(from, to)
        val out = ArrayList<FloatArray>()
        var i = 0
        while (i < x.size) {
            val n = minOf(block, x.size - i)
            val last = i + n >= x.size
            out += r.push(x.copyOfRange(i, i + n), n, last, x.size.toLong())
            i += n
        }
        val all = FloatArray(out.sumOf { it.size }); var at = 0
        out.forEach { System.arraycopy(it, 0, all, at, it.size); at += it.size }
        return all
    }

    @Test fun changingTheRateKeepsTheSoundAndTiming() {
        val n = 48000 * 2
        val x = FloatArray(n) { (0.5 * sin(2 * PI * 1000.0 * it / 48000) + 0.3 * sin(2 * PI * 9000.0 * it / 48000)).toFloat() }
        val y = resample(x, 48000, 44100, 5000)
        assertEquals(StemsCore.Resampler.outFrames(n.toLong(), 48000, 44100).toInt(), y.size)
        val ideal = FloatArray(y.size) { (0.5 * sin(2 * PI * 1000.0 * it / 44100) + 0.3 * sin(2 * PI * 9000.0 * it / 44100)).toFloat() }
        assertTrue("down ${snr(y, ideal, 100, y.size - 100)}", snr(y, ideal, 100, y.size - 100) > 60)
        val z = resample(y, 44100, 48000, 777)
        assertEquals(n, z.size)
        assertTrue("round trip ${snr(z, x, 200, n - 200)}", snr(z, x, 200, n - 200) > 55)
    }

    @Test fun rateChangeIsTheSameInAnyBlockSize() {
        val x = FloatArray(30000) { (sin(it * 0.05) * 0.7).toFloat() }
        val a = resample(x, 48000, 44100, 30000)
        val b = resample(x, 48000, 44100, 333)
        assertEquals(a.size, b.size)
        for (i in a.indices) assertEquals(a[i], b[i], 1e-6f)
    }
}
