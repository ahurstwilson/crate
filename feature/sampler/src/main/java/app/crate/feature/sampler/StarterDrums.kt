package app.crate.feature.sampler

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Crate's own drums, made with maths rather than recorded, so there's something to play before any
 * pack is imported, with no licence to worry about. A plain drum-machine sound, a bit like the
 * classic boxes. Each is mono at [Kit.RATE], peaking just under full scale. Plain Kotlin, so it can be tested.
 */
object StarterDrums {
    const val PACK_NAME = "Crate drums"
    private const val RATE = Kit.RATE

    /** File names (they decide each sound's kind on the Sounds screen) and the sounds. */
    fun all(): List<Pair<String, FloatArray>> = listOf(
        "Kick 1 punchy.wav" to kick(start = 160.0, end = 52.0, bend = 0.035, decay = 0.18, length = 0.5, drive = 1.5),
        "Kick 2 deep.wav" to kick(start = 120.0, end = 45.0, bend = 0.06, decay = 0.55, length = 1.4, drive = 1.0),
        "Kick 3 hard.wav" to kick(start = 220.0, end = 58.0, bend = 0.025, decay = 0.14, length = 0.4, drive = 4.0),
        "Snare 1.wav" to snare(tone = 185.0, toneDecay = 0.07, noiseDecay = 0.14, length = 0.45, seed = 1),
        "Snare 2 tight.wav" to snare(tone = 240.0, toneDecay = 0.04, noiseDecay = 0.07, length = 0.3, seed = 2),
        "Clap.wav" to clap(),
        "Closed hat 1.wav" to hat(decay = 0.035, length = 0.15, seed = 3),
        "Closed hat 2.wav" to hat(decay = 0.06, length = 0.2, seed = 4, brightness = 9000.0),
        "Open hat.wav" to hat(decay = 0.32, length = 1.0, seed = 5),
        "Rim.wav" to rim(),
        "Tom low.wav" to tom(95.0),
        "Tom mid.wav" to tom(135.0),
        "Tom high.wav" to tom(185.0),
        "Crash.wav" to cymbal(decay = 0.9, length = 2.5, centre = 6000.0, seed = 6),
        "Ride.wav" to cymbal(decay = 1.3, length = 2.5, centre = 4500.0, seed = 7, ping = true),
        "Cowbell.wav" to cowbell(),
        "Clave.wav" to clave(),
        "Conga low.wav" to conga(210.0),
        "Conga high.wav" to conga(310.0),
        "Shaker.wav" to shaker(),
    )

    // ---------------------------------------------------------------- the sounds

    private fun kick(start: Double, end: Double, bend: Double, decay: Double, length: Double, drive: Double): FloatArray {
        val noise = Random(10)
        var phase = 0.0
        return make(length) { t ->
            val f = end + (start - end) * exp(-t / bend)
            phase += 2 * PI * f / RATE
            val body = sin(phase) * exp(-t / decay)
            val click = if (t < 0.003) (noise.nextDouble() * 2 - 1) * 0.3 * (1 - t / 0.003) else 0.0
            tanh(drive * (body + click)) / tanh(drive)
        }
    }

    private fun snare(tone: Double, toneDecay: Double, noiseDecay: Double, length: Double, seed: Int): FloatArray {
        val noise = Random(seed)
        val hp = Biquad.highPass(1200.0, 0.7)
        var phase = 0.0
        return make(length) { t ->
            phase += 2 * PI * (tone * (1 + 0.15 * exp(-t / 0.01))) / RATE
            val body = sin(phase) * exp(-t / toneDecay) * 0.6
            val hiss = hp.run(noise.nextDouble() * 2 - 1) * exp(-t / noiseDecay)
            body + hiss
        }
    }

    private fun clap(): FloatArray {
        val noise = Random(8)
        val bp = Biquad.bandPass(1200.0, 1.2)
        return make(0.5) { t ->
            // Three quick slaps, then the room.
            var env = 0.0
            for (k in 0 until 3) { val d = t - k * 0.011; if (d >= 0) env += exp(-d / 0.005) }
            val d = t - 0.03
            if (d >= 0) env += 0.8 * exp(-d / 0.14)
            bp.run(noise.nextDouble() * 2 - 1) * env
        }
    }

    /** Six square waves out of tune with each other: the metal in hats and cymbals. */
    private class Metal(scale: Double = 1.0) {
        private val freqs = doubleArrayOf(205.3, 304.4, 369.6, 522.7, 540.0, 800.0).map { it * scale }
        private val phases = DoubleArray(6)
        fun next(): Double {
            var sum = 0.0
            for (i in 0 until 6) {
                phases[i] = (phases[i] + freqs[i] / RATE) % 1.0
                sum += if (phases[i] < 0.5) 1.0 else -1.0
            }
            return sum / 6
        }
    }

    private fun hat(decay: Double, length: Double, seed: Int, brightness: Double = 7500.0): FloatArray {
        val noise = Random(seed)
        val metal = Metal()
        val bp = Biquad.bandPass(brightness, 0.9)
        val hp = Biquad.highPass(6000.0, 0.7)
        return make(length) { t ->
            hp.run(bp.run(metal.next() * 0.7 + (noise.nextDouble() * 2 - 1) * 0.5)) * exp(-t / decay)
        }
    }

    private fun cymbal(decay: Double, length: Double, centre: Double, seed: Int, ping: Boolean = false): FloatArray {
        val noise = Random(seed)
        val metal = Metal(1.37)
        val bp = Biquad.bandPass(centre, 0.6)
        val hp = Biquad.highPass(3500.0, 0.7)
        return make(length) { t ->
            val wash = hp.run(bp.run(metal.next() * 0.6 + (noise.nextDouble() * 2 - 1) * 0.6)) * exp(-t / decay)
            val bell = if (ping) sin(2 * PI * 3100 * t) * 0.25 * exp(-t / 0.4) else 0.0
            wash + bell
        }
    }

    private fun rim(): FloatArray = make(0.12) { t ->
        sin(2 * PI * 1750 * t) * exp(-t / 0.007) + 0.6 * sin(2 * PI * 420 * t) * exp(-t / 0.018)
    }

    private fun tom(pitch: Double): FloatArray {
        val noise = Random(pitch.toInt())
        var phase = 0.0
        return make(0.7) { t ->
            phase += 2 * PI * pitch * (1 + 0.5 * exp(-t / 0.05)) / RATE
            sin(phase) * exp(-t / 0.28) + (noise.nextDouble() * 2 - 1) * 0.15 * exp(-t / 0.01)
        }
    }

    private fun cowbell(): FloatArray {
        val bp = Biquad.bandPass(2600.0, 1.5)
        val lp = Biquad.lowPass(4000.0, 0.7)
        var a = 0.0
        var b = 0.0
        return make(0.5) { t ->
            a = (a + 545.0 / RATE) % 1.0
            b = (b + 815.0 / RATE) % 1.0
            val tone = (if (a < 0.5) 1.0 else -1.0) + (if (b < 0.5) 1.0 else -1.0)
            lp.run(bp.run(tone)) * (0.6 * exp(-t / 0.012) + 0.4 * exp(-t / 0.13))
        }
    }

    private fun clave(): FloatArray = make(0.15) { t -> sin(2 * PI * 2500 * t) * exp(-t / 0.022) }

    private fun conga(pitch: Double): FloatArray {
        var phase = 0.0
        return make(0.45) { t ->
            phase += 2 * PI * pitch * (1 + 0.08 * exp(-t / 0.02)) / RATE
            sin(phase) * exp(-t / 0.16)
        }
    }

    private fun shaker(): FloatArray {
        val noise = Random(9)
        val hp = Biquad.highPass(5500.0, 0.7)
        return make(0.25) { t ->
            val env = if (t < 0.03) t / 0.03 else exp(-(t - 0.03) / 0.05)
            hp.run(noise.nextDouble() * 2 - 1) * env
        }
    }

    // ---------------------------------------------------------------- helpers

    /** [seconds] of sound from [f] (time in seconds), brought to just under full scale, with a short fade at the end. */
    private fun make(seconds: Double, f: (Double) -> Double): FloatArray {
        val n = (seconds * RATE).toInt()
        val out = DoubleArray(n) { f(it.toDouble() / RATE) }
        val peak = out.maxOf { abs(it) }.coerceAtLeast(1e-9)
        val fade = RATE / 200
        return FloatArray(n) { i ->
            val g = if (i >= n - fade) (n - 1 - i).toDouble() / fade else 1.0
            (out[i] / peak * 0.89 * g).toFloat()
        }
    }

    /** A standard two-pole filter (Robert Bristow-Johnson's recipes). */
    private class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
        private var x1 = 0.0; private var x2 = 0.0; private var y1 = 0.0; private var y2 = 0.0

        fun run(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }

        companion object {
            private fun make(freq: Double, q: Double, kind: Int): Biquad {
                val w = 2 * PI * freq / RATE
                val alpha = sin(w) / (2 * q)
                val c = cos(w)
                val a0 = 1 + alpha
                return when (kind) {
                    0 -> Biquad((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
                    1 -> Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
                    else -> Biquad(alpha / a0, 0.0, -alpha / a0, -2 * c / a0, (1 - alpha) / a0)
                }
            }
            fun lowPass(freq: Double, q: Double) = make(freq, q, 0)
            fun highPass(freq: Double, q: Double) = make(freq, q, 1)
            fun bandPass(freq: Double, q: Double) = make(freq, q, 2)
        }
    }
}
