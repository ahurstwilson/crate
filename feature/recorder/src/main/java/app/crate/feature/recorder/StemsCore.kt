package app.crate.feature.recorder

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The stems trial's sums, with no Android in them (so they're tested on the build machine).
 * These copy tools/stems/stems_ref.py step by step, which was checked against Meta's own
 * Demucs: the network (htdemucs.onnx) does the listening, this does everything around it.
 */
object StemsCore {
    const val RATE = 44100
    const val SEG = 343980                       // 7.8 s at 44.1 kHz: the length the network was trained on
    const val NFFT = 4096
    const val HOP = 1024
    const val BINS = NFFT / 2                    // 2048 (the top one is dropped)
    val FRAMES = ceil(SEG / HOP.toDouble()).toInt() // 336
    const val STEMS = 4
    val NAMES = listOf("drums", "bass", "other", "vocals") // the network's order
    val STRIDE = (0.75 * SEG).toInt()            // pieces overlap by a quarter

    const val SPEC_SIZE = 4 * BINS * 336         // spec input: [1, 4, 2048, 336]
    const val SPEC_OUT_SIZE = STEMS * SPEC_SIZE  // [1, 4 stems, 4, 2048, 336]
    const val WAVE_OUT_SIZE = STEMS * 2 * SEG    // [1, 4 stems, 2, SEG]

    /** How many pieces a track of [frames] (at 44.1 kHz) is cut into. */
    fun pieces(frames: Long): Int = if (frames <= 0) 0 else ((frames - 1) / STRIDE + 1).toInt()

    /** The network: mix [2*SEG] (left then right) and spec [SPEC_SIZE] in, specOut and waveOut filled. */
    fun interface Net {
        fun run(mix: FloatArray, spec: FloatArray, specOut: FloatArray, waveOut: FloatArray)
    }

    /** A 4096-point FFT, in place on separate real and imaginary arrays. */
    class Fft(val n: Int = NFFT) {
        private val bits = Integer.numberOfTrailingZeros(n)
        private val cosT = DoubleArray(n / 2) { cos(2 * PI * it / n) }
        private val sinT = DoubleArray(n / 2) { sin(2 * PI * it / n) }
        private val rev = IntArray(n) { Integer.reverse(it) ushr (32 - bits) }

        /** Forward (sign -1) or inverse without the 1/n (sign +1). */
        fun run(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
            for (i in 0 until n) {
                val j = rev[i]
                if (j > i) {
                    var t = re[i]; re[i] = re[j]; re[j] = t
                    t = im[i]; im[i] = im[j]; im[j] = t
                }
            }
            val s = if (inverse) 1.0 else -1.0
            var size = 2
            while (size <= n) {
                val half = size / 2
                val step = n / size
                var start = 0
                while (start < n) {
                    var k = 0
                    for (j in start until start + half) {
                        val wr = cosT[k]; val wi = s * sinT[k]
                        val l = j + half
                        val tr = re[l] * wr - im[l] * wi
                        val ti = re[l] * wi + im[l] * wr
                        re[l] = re[j] - tr; im[l] = im[j] - ti
                        re[j] += tr; im[j] += ti
                        k += step
                    }
                    start += size
                }
                size *= 2
            }
        }
    }

    /** torch.hann_window(4096) (periodic). */
    val window = DoubleArray(NFFT) { 0.5 - 0.5 * cos(2 * PI * it / NFFT) }

    private fun reflect(i: Int, len: Int): Int {
        // numpy/torch "reflect" padding (the edge sample isn't repeated); fine for the pads used here.
        var j = i
        while (j < 0 || j >= len) {
            if (j < 0) j = -j
            if (j >= len) j = 2 * (len - 1) - j
        }
        return j
    }

    /**
     * The network's spectrum input for one piece: mix [2*SEG] (left then right) to spec
     * [4, 2048, 336] (left re, left im, right re, right im). As HTDemucs._spec + _magnitude.
     * Both channels go through one FFT (left as the real part, right as the imaginary).
     */
    class Spectrum {
        private val fft = Fft()
        private val re = DoubleArray(NFFT)
        private val im = DoubleArray(NFFT)
        private val scale = 1.0 / sqrt(NFFT.toDouble())

        fun forward(mix: FloatArray, spec: FloatArray) {
            val pad = HOP / 2 * 3                     // 1536
            val padRight = pad + FRAMES * HOP - SEG
            val paddedLen = SEG + pad + padRight
            // Frame t of the STFT (torch center=True) starts at t*HOP - NFFT/2 in the padded signal;
            // frames 2..2+FRAMES are kept.
            for (t in 0 until FRAMES) {
                val frameStart = (t + 2) * HOP - NFFT / 2
                for (i in 0 until NFFT) {
                    val p = reflect(frameStart + i, paddedLen)   // into the padded signal (center pad)
                    val q = reflect(p - pad, SEG)                // into the piece (demucs's own pad)
                    val w = window[i]
                    re[i] = mix[q] * w
                    im[i] = mix[SEG + q] * w
                }
                fft.run(re, im, inverse = false)
                for (k in 0 until BINS) {
                    val nk = (NFFT - k) and (NFFT - 1)
                    val lr = (re[k] + re[nk]) * 0.5 * scale
                    val li = (im[k] - im[nk]) * 0.5 * scale
                    val rr = (im[k] + im[nk]) * 0.5 * scale
                    val ri = (re[nk] - re[k]) * 0.5 * scale
                    val at = k * FRAMES + t
                    spec[at] = lr.toFloat()
                    spec[BINS * FRAMES + at] = li.toFloat()
                    spec[2 * BINS * FRAMES + at] = rr.toFloat()
                    spec[3 * BINS * FRAMES + at] = ri.toFloat()
                }
            }
        }

        private val sum = DoubleArray(SEG + 2 * (HOP / 2 * 3) + NFFT * 2)
        private val sumR = DoubleArray(sum.size)
        private val wsum: DoubleArray by lazy {
            val pad = HOP / 2 * 3
            val le = HOP * FRAMES + 2 * pad
            val w = DoubleArray(le)
            for (f in 0 until FRAMES + 4) {
                val s0 = f * HOP - NFFT / 2
                for (i in 0 until NFFT) { val p = s0 + i; if (p in 0 until le) w[p] += window[i] * window[i] }
            }
            w
        }

        /**
         * One stem's spectrum back to sound, added into out[2*SEG] (left then right).
         * As HTDemucs._mask + _ispec: the top bin and two frames each side are zero.
         */
        fun inverseAdd(specOut: FloatArray, stem: Int, out: FloatArray) {
            val pad = HOP / 2 * 3
            val le = HOP * FRAMES + 2 * pad
            java.util.Arrays.fill(sum, 0.0)
            java.util.Arrays.fill(sumR, 0.0)
            val base = stem * SPEC_SIZE
            val norm = sqrt(NFFT.toDouble()) / NFFT
            // Frames 0,1 and the last 2 are zero (padding), so only 2..2+FRAMES are made.
            for (t in 0 until FRAMES) {
                java.util.Arrays.fill(re, 0.0); java.util.Arrays.fill(im, 0.0)
                for (k in 0 until BINS) {
                    val at = k * FRAMES + t
                    val lr = specOut[base + at].toDouble()
                    // The lowest bin's imaginary part is ignored, as numpy's and torch's inverse do.
                    val li = if (k == 0) 0.0 else specOut[base + BINS * FRAMES + at].toDouble()
                    val rr = specOut[base + 2 * BINS * FRAMES + at].toDouble()
                    val ri = if (k == 0) 0.0 else specOut[base + 3 * BINS * FRAMES + at].toDouble()
                    // Y = L + iR, with L and R each made whole (Hermitian) for a real result.
                    re[k] += lr - ri; im[k] += li + rr
                    if (k > 0) { val nk = NFFT - k; re[nk] += lr + ri; im[nk] += -li + rr }
                }
                fft.run(re, im, inverse = true)
                val s0 = (t + 2) * HOP - NFFT / 2
                for (i in 0 until NFFT) {
                    val p = s0 + i
                    if (p < 0 || p >= le + NFFT / 2) continue
                    val w = window[i] * norm
                    sum[p + NFFT / 2] += re[i] * w
                    sumR[p + NFFT / 2] += im[i] * w
                }
            }
            val ws = wsum
            for (i in 0 until SEG) {
                val p = pad + i
                val d = ws[p]
                val div = if (d > 1e-11) d else 1.0
                out[i] += (sum[p + NFFT / 2] / div).toFloat()
                out[SEG + i] += (sumR[p + NFFT / 2] / div).toFloat()
            }
        }
    }

    /** The triangle each piece is weighted by when pieces are joined (demucs apply_model). */
    val triangle: FloatArray = run {
        val half = SEG / 2
        val top = maxOf(half, SEG - half).toFloat()
        FloatArray(SEG) { i -> (if (i < half) i + 1 else SEG - i).toFloat() / top }
    }

    /**
     * Splits a whole track (44.1 kHz stereo, [frames] long) piece by piece. [read] fills left and
     * right from a frame, which can be before 0 (anything outside the track is ignored); [write] gets each stem's finished sound in order.
     * [mean] and [std] are the whole track's (the levelling demucs does first).
     */
    class Splitter(private val net: Net) {
        private val mix = FloatArray(2 * SEG)
        private val spec = FloatArray(SPEC_SIZE)
        private val specOut = FloatArray(SPEC_OUT_SIZE)
        private val waveOut = FloatArray(WAVE_OUT_SIZE)
        private val stem = FloatArray(2 * SEG)
        private val spectrum = Spectrum()
        private val acc = Array(STEMS) { FloatArray(2 * SEG) }
        private val weights = FloatArray(SEG)
        private val left = FloatArray(SEG)
        private val right = FloatArray(SEG)

        fun split(
            frames: Long, mean: Float, std: Float,
            read: (from: Long, left: FloatArray, right: FloatArray) -> Unit,
            write: (stem: Int, left: FloatArray, right: FloatArray, count: Int) -> Unit,
            progress: (done: Int, total: Int) -> Unit = { _, _ -> },
            cancelled: () -> Boolean = { false },
        ) {
            val total = pieces(frames)
            val inv = 1f / (std + 1e-8f)
            acc.forEach { it.fill(0f) }
            weights.fill(0f)
            val outL = FloatArray(STRIDE.coerceAtLeast(SEG))
            val outR = FloatArray(outL.size)
            for (p in 0 until total) {
                if (cancelled()) throw InterruptedException("Stopped")
                val off = p.toLong() * STRIDE
                val n = minOf(SEG.toLong(), frames - off).toInt()
                // A short last piece is centred, with the sound just before it in front (as demucs does).
                val lead = (SEG - n) / 2
                val start = off - lead
                left.fill(0f); right.fill(0f)
                read(start, left, right)
                for (i in 0 until SEG) {
                    val at = start + i
                    if (at in 0 until frames) { mix[i] = (left[i] - mean) * inv; mix[SEG + i] = (right[i] - mean) * inv }
                    else { mix[i] = 0f; mix[SEG + i] = 0f }
                }
                spectrum.forward(mix, spec)
                net.run(mix, spec, specOut, waveOut)
                for (s in 0 until STEMS) {
                    System.arraycopy(waveOut, s * 2 * SEG, stem, 0, 2 * SEG)
                    spectrum.inverseAdd(specOut, s, stem)
                    val a = acc[s]
                    for (i in 0 until n) {
                        val w = triangle[i]
                        a[i] += w * stem[lead + i]
                        a[SEG + i] += w * stem[SEG + lead + i]
                    }
                }
                for (i in 0 until n) weights[i] += triangle[i]
                // What's before the next piece's start is finished.
                val last = p == total - 1
                val done = if (last) n else minOf(STRIDE, n)
                for (s in 0 until STEMS) {
                    val a = acc[s]
                    for (i in 0 until done) {
                        val w = weights[i]
                        outL[i] = a[i] / w * std + mean
                        outR[i] = a[SEG + i] / w * std + mean
                    }
                    write(s, outL, outR, done)
                    // Slide the rest along.
                    System.arraycopy(a, done, a, 0, SEG - done); java.util.Arrays.fill(a, SEG - done, SEG, 0f)
                    System.arraycopy(a, SEG + done, a, SEG, SEG - done); java.util.Arrays.fill(a, 2 * SEG - done, 2 * SEG, 0f)
                }
                System.arraycopy(weights, done, weights, 0, SEG - done); java.util.Arrays.fill(weights, SEG - done, SEG, 0f)
                progress(p + 1, total)
            }
        }
    }

    /**
     * Changes the sample rate (48 kHz to 44.1 kHz and back), one channel, a block at a time.
     * Windowed-sinc, 32 taps each side, no delay: output n sits at input n × from/to.
     */
    class Resampler(from: Int, to: Int) {
        private val g = gcd(from, to)
        private val up = to / g          // phases
        private val down = from / g
        private val half = 32
        private val table: Array<FloatArray>
        private var buf = FloatArray(1 shl 16)
        private var bufStart = 0L         // input index of buf[0]
        private var bufLen = 0
        private var next = 0L             // next output index

        init {
            val cutoff = minOf(1.0, to.toDouble() / from) * 0.95
            table = Array(up) { ph ->
                val frac = ph.toDouble() / up
                FloatArray(2 * half) { k ->
                    val x = (k - half + 1) - frac            // input offset from the output's position
                    val sinc = if (x == 0.0) 1.0 else sin(PI * cutoff * x) / (PI * cutoff * x)
                    val wx = x / half                        // Blackman window over ±half
                    val win = if (wx <= -1 || wx >= 1) 0.0 else 0.42 + 0.5 * cos(PI * wx) + 0.08 * cos(2 * PI * wx)
                    (cutoff * sinc * win).toFloat()
                }
            }
        }

        /** Adds input; returns the output that's ready. With [last], the input is finished: [totalIn] frames in all. */
        fun push(input: FloatArray, count: Int, last: Boolean = false, totalIn: Long = -1): FloatArray {
            val need = bufLen + count + 2 * half
            if (need > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, need))
            System.arraycopy(input, 0, buf, bufLen, count)
            bufLen += count
            val endIn = bufStart + bufLen
            val outEnd = if (last) (if (totalIn >= 0) totalIn else endIn) * up / down
                // An output can be made once the input reaches past it by half the taps.
                else ((endIn - half) * up + down - 1) / down
            val n = (outEnd - next).coerceAtLeast(0).toInt()
            val out = FloatArray(n)
            for (o in 0 until n) {
                val pos = next * down
                val center = pos / up
                val t = table[(pos % up).toInt()]
                val first = (center - half + 1 - bufStart).toInt()
                var acc = 0f
                for (k in 0 until 2 * half) {
                    val idx = first + k
                    if (idx in 0 until bufLen) acc += t[k] * buf[idx]
                }
                out[o] = acc
                next++
            }
            // Keep what the next outputs still need.
            val keepFrom = next * down / up - half
            val drop = (keepFrom - bufStart).coerceIn(0, bufLen.toLong()).toInt()
            if (drop > 0) {
                System.arraycopy(buf, drop, buf, 0, bufLen - drop)
                bufLen -= drop; bufStart += drop
            }
            return out
        }

        companion object {
            fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
            /** Output length for [frames] input frames. */
            fun outFrames(frames: Long, from: Int, to: Int) = frames * to / from
        }
    }
}
