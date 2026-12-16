package app.crate.feature.sampler

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

/**
 * The synth sounds in plain Kotlin: the same sums as the sound engine's synth.h, and the engine's
 * way of playing a synth pad (fade in, the pad's filter, volume and pan, fade out after letting go).
 * Studio uses it to play tunes, since it mixes songs itself. Change it together with synth.h.
 */
object SynthVoice {
    const val RATE = 48_000f
    private const val TWO_PI = 6.28318530718f
    private const val MIN_FADE = RATE * 0.002f

    /** The note each sound plays at pitch 0 (MIDI numbers; 60 is middle C). As synth.h's baseNote. */
    fun baseNote(kind: Int): Float = when (kind) {
        PadSettings.BASS, PadSettings.PAD -> 48f
        PadSettings.S808 -> 36f
        PadSettings.BELL -> 72f
        else -> 60f
    }

    fun noteHz(note: Double): Double = 440.0 * 2.0.pow((note - 69.0) / 12.0)

    /** Worked out once per note: everything that only changes when a knob moves. */
    class Coefs {
        var kind = 0
        val inc = DoubleArray(4)
        var cutoff = 1000f
        var envOctaves = 0f
        var envMul = 0f
        var ampMul = 0f
        var sustain = 1f
        var k = 1.4f
        var drive = 1f
        var bite = 0f
        var level = 0.3f
        var envUp = false
        var postFilter = false
        var pitchOctaves = 0f
        var vibrato = 0f
        var lfoInc = 0.0
        var vibratoIn = 1f
        var width = 0.5
        val partials = FloatArray(4)
        var fmIndex = 0f
    }

    /** One note's running state. */
    class State(seed: Int) {
        val ph = DoubleArray(4)
        var lfo = 0.0
        val s1 = FloatArray(2)
        val s2 = FloatArray(2)
        var amp = 1f
        var env = 1f
        var g = 0f; var a1 = 0f; var a2 = 0f; var a3 = 0f
        var fmul = 1f
        var frames = 0
        var countdown = 0

        init {
            // Start the oscillators at different points so stacked notes don't all line up.
            var s = seed
            for (i in 0 until 4) {
                s = s * 1664525 + 1013904223
                ph[i] = (s ushr 8).toDouble() / (1 shl 24).toDouble()
            }
        }
    }

    private fun perFrame(seconds: Float): Float = if (seconds <= 0) 0f else exp(-1f / (seconds * RATE))

    private fun cents(ct: Float): Double = 2.0.pow(ct / 1200.0)

    fun prepare(kind: Int, hzIn: Double, toneIn: Float, characterIn: Float): Coefs {
        val c = Coefs()
        c.kind = kind
        val tone = toneIn.coerceIn(-1f, 1f)
        val character = characterIn.coerceIn(0f, 1f)
        val toneMul = 2f.pow(tone * 2.5f)
        val hz = hzIn.coerceIn(8.0, 12000.0)
        val rate = RATE
        when (kind) {
            PadSettings.BASS -> {
                c.inc[0] = hz / rate; c.inc[1] = hz * 0.5 / rate
                c.cutoff = 180f * toneMul; c.envOctaves = 2.5f; c.envMul = perFrame(0.12f); c.ampMul = perFrame(0.4f)
                c.sustain = 0.75f; c.k = 0.9f; c.drive = 1f + 3f * character; c.level = 0.28f
            }
            PadSettings.KEYS -> {
                c.inc[0] = hz / rate
                c.cutoff = 2500f * toneMul; c.envMul = perFrame(0.25f); c.ampMul = perFrame(1.5f); c.sustain = 0.2f
                c.bite = (0.6f + 1.6f * character) * 2f.pow(tone * 1.5f); c.level = 0.26f
            }
            PadSettings.PAD -> {
                val spread = 6f + 20f * character
                c.inc[0] = hz / rate; c.inc[1] = hz * cents(spread) / rate; c.inc[2] = hz * cents(-spread) / rate
                c.cutoff = 900f * toneMul; c.ampMul = 0f; c.sustain = 1f; c.k = 1.3f; c.level = 0.15f
            }
            PadSettings.PLUCK -> {
                c.inc[0] = hz / rate; c.inc[1] = hz * cents(4f + 12f * character) / rate
                c.cutoff = 350f * toneMul; c.envOctaves = 3.5f + 2f * tone; c.envMul = perFrame(0.09f); c.ampMul = perFrame(0.35f)
                c.sustain = 0f; c.k = 1.1f; c.drive = 1f + 2f * character; c.level = 0.25f
            }
            PadSettings.S808 -> {
                c.inc[0] = hz / rate
                c.pitchOctaves = 1f; c.envMul = perFrame(0.035f); c.ampMul = perFrame(0.9f); c.sustain = 0f
                c.postFilter = true; c.drive = 1.6f + 5f * character; c.cutoff = 260f * 2f.pow(tone * 3.5f); c.k = 1.2f; c.level = 0.3f
            }
            PadSettings.ORGAN -> {
                c.inc[0] = hz / rate
                c.partials[0] = 0.7f
                c.partials[1] = 0.25f + 0.45f * character
                c.partials[2] = (0.15f + 0.4f * character) * (1f + 0.5f * tone)
                c.partials[3] = (0.05f + 0.25f * character) * (1f + tone)
                c.cutoff = 1600f * toneMul; c.ampMul = 0f; c.sustain = 1f; c.k = 1.4f; c.level = 0.15f
            }
            PadSettings.BRASS -> {
                val spread = 3f + 9f * character
                c.inc[0] = hz * cents(spread) / rate; c.inc[1] = hz * cents(-spread) / rate
                c.cutoff = 300f * toneMul; c.envUp = true; c.envOctaves = 2.8f; c.envMul = perFrame(0.06f); c.ampMul = perFrame(0.5f)
                c.sustain = 0.8f; c.k = 1f; c.drive = 1f + 3f * character; c.level = 0.2f
            }
            PadSettings.STRINGS -> {
                val spread = 8f + 14f * character
                c.inc[0] = hz / rate; c.inc[1] = hz * cents(spread) / rate; c.inc[2] = hz * cents(-spread) / rate
                c.cutoff = 1800f * toneMul; c.ampMul = 0f; c.sustain = 1f; c.k = 1.4f
                c.vibrato = 0.002f + 0.003f * character; c.lfoInc = 5.5 / rate; c.vibratoIn = 0.4f * rate; c.level = 0.14f
            }
            PadSettings.LEAD -> {
                c.inc[0] = hz / rate
                // Width follows the square root of Character (heard along the whole knob); level makes up for the thinner wave.
                val w = 0.5f - 0.4f * sqrt(character)
                c.width = w.toDouble(); c.drive = 1f + 1.5f * character
                c.cutoff = 1500f * toneMul * (1f + character); c.envOctaves = 1f; c.envMul = perFrame(0.15f); c.ampMul = 0f; c.sustain = 1f; c.k = 1.1f
                c.vibrato = 0.004f; c.lfoInc = 5.0 / rate; c.vibratoIn = 0.35f * rate; c.level = 0.2f / (2f * sqrt(w * (1f - w)))
            }
            PadSettings.BELL -> {
                c.inc[0] = hz / rate; c.inc[1] = hz * 4.0 / rate
                c.fmIndex = (0.8f + 2.5f * character) * 2f.pow(tone * 1.2f)
                c.cutoff = 6000f * toneMul; c.envMul = perFrame(0.6f); c.ampMul = perFrame(1.4f); c.sustain = 0f; c.k = 1.4f; c.level = 0.26f
            }
        }
        // The filter follows the note, so higher notes aren't muffled away (and low ones not harsh).
        if (kind != 0) c.cutoff *= (hz / noteHz(baseNote(kind).toDouble())).coerceIn(0.125, 8.0).toFloat()
        return c
    }

    private fun blep(t: Double, dt: Double): Float {
        if (dt <= 0) return 0f
        if (t < dt) { val x = t / dt; return (x + x - x * x - 1.0).toFloat() }
        if (t > 1.0 - dt) { val x = (t - 1.0) / dt; return (x * x + x + x + 1.0).toFloat() }
        return 0f
    }

    private fun saw(t: Double, dt: Double): Float = (2.0 * t - 1.0).toFloat() - blep(t, dt)

    private fun square(t: Double, dt: Double): Float {
        var t2 = t + 0.5
        if (t2 >= 1.0) t2 -= 1.0
        return (if (t < 0.5) 1f else -1f) + blep(t, dt) - blep(t2, dt)
    }

    private fun pulse(t: Double, dt: Double, w: Double): Float {
        var t2 = t + 1.0 - w
        if (t2 >= 1.0) t2 -= 1.0
        return (if (t < w) 1f else -1f) + blep(t, dt) - blep(t2, dt) - (2.0 * w - 1.0).toFloat()
    }

    private fun advance(ph: DoubleArray, i: Int, inc: Double) {
        ph[i] += inc
        if (ph[i] >= 1.0) ph[i] -= floor(ph[i])
    }

    /** True once the sound has died away by itself (sounds with no sustain). */
    fun finished(s: State, c: Coefs): Boolean = c.sustain <= 0 && s.amp < 1e-4f

    /** One frame of sound into [out] (left, right). */
    fun tick(s: State, c: Coefs, out: FloatArray) {
        if (--s.countdown <= 0) {
            s.countdown = 16
            val open = if (c.envUp) 1f - s.env else s.env
            val fc = minOf(c.cutoff * 2f.pow(c.envOctaves * open), RATE * 0.45f)
            s.g = tan(3.14159265359f * maxOf(fc, 20f) / RATE)
            s.a1 = 1f / (1f + s.g * (s.g + c.k))
            s.a2 = s.g * s.a1
            s.a3 = s.g * s.a2
            var m = 1f
            if (c.pitchOctaves != 0f) m *= 2f.pow(c.pitchOctaves * s.env)
            if (c.vibrato > 0) m *= 1f + c.vibrato * minOf(1f, s.frames / c.vibratoIn) * sin(TWO_PI * s.lfo.toFloat())
            s.fmul = m
        }
        val fm = s.fmul.toDouble()
        val ph = s.ph
        var l: Float
        var r: Float
        when (c.kind) {
            PadSettings.BASS -> {
                l = 0.7f * saw(ph[0], c.inc[0]) + 0.6f * square(ph[1], c.inc[1]); r = l
                advance(ph, 0, c.inc[0]); advance(ph, 1, c.inc[1])
            }
            PadSettings.KEYS -> {
                val p = ph[0].toFloat()
                l = (sin(TWO_PI * p + c.bite * (0.25f + s.env) * sin(TWO_PI * p)) + 0.25f * sin(2f * TWO_PI * p)) * 0.8f; r = l
                advance(ph, 0, c.inc[0])
            }
            PadSettings.PAD -> {
                val a = saw(ph[0], c.inc[0]); val b = saw(ph[1], c.inc[1]); val d = saw(ph[2], c.inc[2])
                for (i in 0 until 3) advance(ph, i, c.inc[i])
                l = a + 0.8f * b + 0.45f * d; r = a + 0.45f * b + 0.8f * d
            }
            PadSettings.PLUCK -> {
                l = 0.6f * saw(ph[0], c.inc[0]) + 0.5f * square(ph[1], c.inc[1]); r = l
                advance(ph, 0, c.inc[0]); advance(ph, 1, c.inc[1])
            }
            PadSettings.S808 -> {
                val inc = c.inc[0] * fm
                l = sin(TWO_PI * ph[0].toFloat()); r = l
                advance(ph, 0, inc)
            }
            PadSettings.ORGAN -> {
                val p = TWO_PI * ph[0].toFloat()
                val s1 = sin(p); val c2 = 2f * cos(p)
                val s2 = c2 * s1; val s3 = c2 * s2 - s1; val s4 = c2 * s3 - s2
                val s8 = 2f * s4 * (1f - 2f * s2 * s2)
                l = c.partials[0] * s1 + c.partials[1] * s2 + c.partials[2] * s3 + c.partials[3] * (0.6f * s4 + 0.4f * s8); r = l
                advance(ph, 0, c.inc[0])
            }
            PadSettings.BRASS -> {
                val a = saw(ph[0], c.inc[0]); val b = saw(ph[1], c.inc[1])
                advance(ph, 0, c.inc[0]); advance(ph, 1, c.inc[1])
                l = a + 0.7f * b; r = 0.7f * a + b
            }
            PadSettings.STRINGS -> {
                val i0 = c.inc[0] * fm; val i1 = c.inc[1] * fm; val i2 = c.inc[2] * fm
                val a = saw(ph[0], i0); val b = saw(ph[1], i1); val d = saw(ph[2], i2)
                advance(ph, 0, i0); advance(ph, 1, i1); advance(ph, 2, i2)
                l = a + 0.85f * b + 0.4f * d; r = a + 0.4f * b + 0.85f * d
            }
            PadSettings.LEAD -> {
                val inc = c.inc[0] * fm
                l = 0.8f * pulse(ph[0], inc, c.width); r = l
                advance(ph, 0, inc)
            }
            PadSettings.BELL -> {
                val m = sin(TWO_PI * ph[1].toFloat())
                l = sin(TWO_PI * ph[0].toFloat() + c.fmIndex * (0.15f + s.env) * m); r = l
                advance(ph, 0, c.inc[0]); advance(ph, 1, c.inc[1])
            }
            else -> { out[0] = 0f; out[1] = 0f; return }
        }
        out[0] = l; out[1] = r
        if (c.postFilter) drive(c, out)
        for (ch in 0 until 2) {
            val v3 = out[ch] - s.s2[ch]
            val v1 = s.a1 * s.s1[ch] + s.a2 * v3
            val v2 = s.s2[ch] + s.a2 * s.s1[ch] + s.a3 * v3
            s.s1[ch] = 2 * v1 - s.s1[ch]
            s.s2[ch] = 2 * v2 - s.s2[ch]
            out[ch] = v2
        }
        if (!c.postFilter) drive(c, out)
        val gain = c.level * s.amp
        out[0] *= gain; out[1] *= gain
        s.env *= c.envMul
        s.amp = c.sustain + (s.amp - c.sustain) * c.ampMul
        if (c.lfoInc > 0) { s.lfo += c.lfoInc; if (s.lfo >= 1.0) s.lfo -= floor(s.lfo) }
        s.frames++
    }

    private fun drive(c: Coefs, x: FloatArray) {
        if (c.drive <= 1.01f) return
        val norm = 1f / tanh(c.drive)
        for (i in 0 until 2) x[i] = tanh(x[i] * c.drive) * norm
    }

    /** Longest note it will make, held and fading, so a stuck setting can't fill the memory. */
    const val MAX_FRAMES = 48_000 * 20

    /**
     * One note as a synth pad plays it, 48 kHz stereo: held for [holdFrames], then let go (its
     * release). [semis] is on top of the pad's own pitch. Ends when the fade-out ends or the sound
     * has died away by itself.
     */
    fun render(p: PadSettings, semis: Float, holdFrames: Int, seed: Int = 1): FloatArray {
        if (p.synth <= 0) return FloatArray(0)
        val note = baseNote(p.synth) + (p.pitch + semis).coerceIn(-60f, 60f)
        val c = prepare(p.synth, noteHz(note.toDouble()), p.tone, p.character)
        val s = State(seed)
        val vol = p.volume.coerceIn(0f, 2f)
        val angle = (p.pan.coerceIn(-1f, 1f) + 1f) * Math.PI.toFloat() / 4f
        val gl = vol * cos(angle) * sqrt(2f)
        val gr = vol * sin(angle) * sqrt(2f)
        // The pad's filter (the engine's one-knob filter).
        val f = p.filter.coerceIn(-1f, 1f)
        val ftype = if (f < -0.02f) 1 else if (f > 0.02f) 2 else 0
        val k = 1.2f
        var a1 = 0f; var a2 = 0f; var a3 = 0f
        if (ftype != 0) {
            val fc = if (ftype == 1) 20000f * (100f / 20000f).pow(-f) else 20f * (5000f / 20f).pow(f)
            val g = tan(Math.PI.toFloat() * minOf(fc, RATE * 0.45f) / RATE)
            a1 = 1f / (1f + g * (g + k)); a2 = g * a1; a3 = g * a2
        }
        val fs1 = FloatArray(2); val fs2 = FloatArray(2)
        val attackInc = 1f / maxOf(MIN_FADE, p.attackMs * RATE / 1000f)
        val releaseFrames = maxOf(MIN_FADE, p.releaseMs * RATE / 1000f)
        val hold = holdFrames.coerceIn(1, MAX_FRAMES)
        val max = minOf(MAX_FRAMES, hold + releaseFrames.toInt() + 2)
        val out = FloatArray(max * 2)
        val x = FloatArray(2)
        var env = 0f
        var releasing = false
        var releaseDec = 0f
        var n = 0
        while (n < max) {
            if (n == hold && !releasing) { releasing = true; releaseDec = env / maxOf(1f, releaseFrames) }
            if (releasing) {
                env -= releaseDec
                if (env <= 0) break
            } else if (env < 1) env = minOf(1f, env + attackInc)
            tick(s, c, x)
            if (ftype != 0) for (ch in 0 until 2) {
                val v3 = x[ch] - fs2[ch]
                val v1 = a1 * fs1[ch] + a2 * v3
                val v2 = fs2[ch] + a2 * fs1[ch] + a3 * v3
                fs1[ch] = 2 * v1 - fs1[ch]
                fs2[ch] = 2 * v2 - fs2[ch]
                x[ch] = if (ftype == 1) v2 else x[ch] - k * v1 - v2
            }
            out[n * 2] = x[0] * gl * env
            out[n * 2 + 1] = x[1] * gr * env
            n++
            if (finished(s, c)) break
        }
        return if (n * 2 == out.size) out else out.copyOf(n * 2)
    }

    /** The loudest sample, for checks. */
    fun peak(x: FloatArray): Float = x.maxOfOrNull { abs(it) } ?: 0f
}
