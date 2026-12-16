package app.crate.feature.studio

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

/**
 * Effects pedals on a Studio track: a row of pedals the track's sound goes through, top to
 * bottom, before its volume and pan. Each pedal has an on/off footswitch and three knobs, 0..1.
 * Plain Kotlin, so it can be tested; [PedalFx] does the sums, [SongRender] runs them.
 */
class Pedal(val kind: String, on: Boolean = true, knobs: FloatArray? = null) {
    @Volatile var on: Boolean = on
    /** Three knobs, 0..1. Set from the screen while it plays; read by the player. */
    val knobs: FloatArray = knobs?.copyOf(3) ?: PedalKind.of(kind).defaults.copyOf()

    fun copy() = Pedal(kind, on, knobs)

    fun toJson(): JSONObject = JSONObject().put("kind", kind).put("on", on)
        .put("knobs", JSONArray().apply { knobs.forEach { put(it.toDouble()) } })

    companion object {
        const val MAX = 6

        fun fromJson(o: JSONObject): Pedal? {
            val kind = o.optString("kind")
            if (PedalKind.ALL.none { it.id == kind }) return null // from a newer Crate: left out
            val a = o.optJSONArray("knobs")
            val k = PedalKind.of(kind).defaults.copyOf()
            if (a != null) for (i in 0 until min(3, a.length())) k[i] = a.optDouble(i, k[i].toDouble()).toFloat().coerceIn(0f, 1f)
            return Pedal(kind, o.optBoolean("on", true), k)
        }

        fun listFromJson(a: JSONArray?): List<Pedal> =
            if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::fromJson) }
    }
}

/** What a kind of pedal is called, what it does, and its knobs. */
class PedalKind(
    val id: String,
    val name: String,
    val about: String,
    val knobNames: List<String>,
    val defaults: FloatArray,
    /** How each knob's setting reads on screen. */
    val show: (knob: Int, v: Float) -> String,
) {
    companion object {
        const val ECHO = "echo"
        const val REVERB = "reverb"
        const val DRIVE = "drive"
        const val FILTER = "filter"
        const val LOFI = "lofi"

        /** The echo's times, in beats of the song (Time knob steps through these). */
        val ECHO_BEATS = doubleArrayOf(0.25, 0.5, 0.75, 1.0, 1.5, 2.0)
        private val ECHO_NAMES = listOf("¼ beat", "½ beat", "¾ beat", "1 beat", "1½ beats", "2 beats")
        fun echoStep(v: Float) = (v * (ECHO_BEATS.size - 1)).roundToInt().coerceIn(0, ECHO_BEATS.size - 1)

        private fun pct(v: Float) = "${(v * 100).roundToInt()}%"
        private fun sided(v: Float, left: String, right: String, middle: String): String {
            val d = ((v - 0.5f) * 200).roundToInt()
            return when { abs(d) < 3 -> middle; d < 0 -> "$left ${-d}%"; else -> "$right $d%" }
        }

        val ALL = listOf(
            PedalKind(ECHO, "Echo", "Repeats what goes in, in time with the song.",
                listOf("Time", "Repeats", "Mix"), floatArrayOf(0.4f, 0.4f, 0.35f)) { k, v ->
                when (k) { 0 -> ECHO_NAMES[echoStep(v)]; 1 -> if (v < 0.02f) "just one" else pct(v); else -> pct(v) }
            },
            PedalKind(REVERB, "Reverb", "Puts the sound in a room, or a big hall.",
                listOf("Size", "Tone", "Mix"), floatArrayOf(0.5f, 0.5f, 0.25f)) { k, v ->
                when (k) {
                    0 -> when { v < 0.25f -> "small room"; v < 0.6f -> "room"; v < 0.85f -> "hall"; else -> "huge" } + " (${pct(v)})"
                    1 -> sided(v, "darker", "brighter", "middle")
                    else -> pct(v)
                }
            },
            PedalKind(DRIVE, "Drive", "Grit and distortion. It keeps the same loudness: Level sets that.",
                listOf("Drive", "Tone", "Level"), floatArrayOf(0.4f, 0.5f, 0.5f)) { k, v ->
                when (k) {
                    1 -> sided(v, "darker", "brighter", "middle")
                    2 -> { val db = levelDb(v); if (abs(db) < 0.5) "same as without" else "%+.0f dB".format(db) }
                    else -> pct(v)
                }
            },
            PedalKind(FILTER, "Filter", "Darker (left) or thinner (right). Wobble sweeps it in time with the beat.",
                listOf("Filter", "Resonance", "Wobble"), floatArrayOf(0.3f, 0.3f, 0f)) { k, v ->
                when (k) { 0 -> sided(v, "darker", "thinner", "off"); 2 -> if (v < 0.02f) "off" else pct(v); else -> pct(v) }
            },
            PedalKind(LOFI, "Lo-fi", "A crunchy, old-sampler sound.",
                listOf("Crunch", "Grain", "Mix"), floatArrayOf(0.7f, 0.5f, 1f)) { k, v ->
                if (k < 2 && v < 0.02f) "none" else pct(v)
            },
        )

        fun of(id: String): PedalKind = ALL.firstOrNull { it.id == id } ?: ALL[0]

        /** Drive's Level knob: −18 dB at 0, the same at the middle, +6 dB at 1. */
        fun levelDb(v: Float): Double = if (v < 0.5f) -18.0 * (0.5 - v) / 0.5 else 6.0 * (v - 0.5) / 0.5

        /** How long a pedal keeps sounding after the music stops, in seconds (so the song's end isn't cut off). */
        fun tailSeconds(p: Pedal, bpm: Double): Double {
            if (!p.on) return 0.0
            return when (p.kind) {
                ECHO -> {
                    val t = ECHO_BEATS[echoStep(p.knobs[0])] * 60.0 / bpm
                    val fb = PedalFx.echoFeedback(p.knobs[1]).toDouble()
                    if (fb < 0.01) t else min(8.0, t * (1 + ln(0.001) / ln(fb)))
                }
                REVERB -> 1.5 + 5.0 * p.knobs[0]
                else -> 0.0
            }
        }
    }
}

/**
 * One pedal's sound: its memory (echoes, reverb, filters) and the sums. Runs on blocks of
 * interleaved stereo in place. The footswitch fades over 10 ms, and knob moves are smoothed, so
 * nothing clicks. [songFrame] is where the block starts in the song (the wobble follows the beat).
 */
class PedalFx(private val kind: String, private val rate: Int = Song.RATE) {
    private var wet = -1f            // footswitch: 0 bypassed .. 1 on (fades between); -1 = first block
    private val fade = 1f / (0.01f * rate)
    private val smooth = 1f - exp(-1f / (0.02f * rate)) // knobs reach a new setting over about 20 ms

    // Echo
    private var buf = FloatArray(0)
    private var w = 0
    private var delay = -1.0
    private val lp = FloatArray(2)
    // Reverb (Freeverb: eight combs and four all-passes a side)
    private var combs: Array<FloatArray> = emptyArray()
    private var combPos = IntArray(0)
    private var combLp = FloatArray(0)
    private var aps: Array<FloatArray> = emptyArray()
    private var apPos = IntArray(0)
    // Drive, filter
    private val s1 = FloatArray(2)
    private val s2 = FloatArray(2)
    private var envIn = 0f
    private var envOut = 0f
    private var makeup = 1f
    private var cut = -1f
    private var res = -1f
    // Lo-fi
    private var hold = 0f
    private val held = FloatArray(2)
    // Smoothed knobs
    private val k = FloatArray(3) { -1f }

    fun process(x: FloatArray, frames: Int, p: Pedal, songFrame: Long, framesPerBeat: Double) {
        val target = if (p.on) 1f else 0f
        if (wet < 0f) wet = target
        if (wet == 0f && target == 0f) { clear(); return }
        for (i in 0 until 3) if (k[i] < 0f) k[i] = p.knobs[i]
        val dry = FloatArray(2)
        val y = FloatArray(2)
        for (n in 0 until frames) {
            for (i in 0 until 3) k[i] += (p.knobs[i].coerceIn(0f, 1f) - k[i]) * smooth
            wet = if (wet < target) min(target, wet + fade) else max(target, wet - fade)
            dry[0] = x[2 * n]; dry[1] = x[2 * n + 1]
            when (kind) {
                PedalKind.ECHO -> echo(dry, y, framesPerBeat)
                PedalKind.REVERB -> reverb(dry, y)
                PedalKind.DRIVE -> drive(dry, y)
                PedalKind.FILTER -> filter(dry, y, n, songFrame + n, framesPerBeat)
                PedalKind.LOFI -> lofi(dry, y)
                else -> { y[0] = dry[0]; y[1] = dry[1] }
            }
            x[2 * n] = dry[0] + wet * (y[0] - dry[0])
            x[2 * n + 1] = dry[1] + wet * (y[1] - dry[1])
        }
    }

    private fun clear() {
        buf.fill(0f); delay = -1.0; lp.fill(0f)
        combs.forEach { it.fill(0f) }; combLp.fill(0f); aps.forEach { it.fill(0f) }
        s1.fill(0f); s2.fill(0f); envIn = 0f; envOut = 0f; makeup = 1f; cut = -1f; res = -1f
        k.fill(-1f)
    }

    // ---------------------------------------------------------------- echo

    private fun echo(d: FloatArray, y: FloatArray, fpb: Double) {
        if (buf.isEmpty()) buf = FloatArray(2 * (rate * 4 + 4)) // up to 4 s (2 beats at 30 BPM)
        val size = buf.size / 2
        val want = (PedalKind.ECHO_BEATS[PedalKind.echoStep(k[0])] * fpb).coerceIn(16.0, size - 4.0)
        // A new time glides there quickly, like a tape echo, rather than jumping (which clicks).
        delay = if (delay < 0) want else delay + (want - delay) * 0.0005
        val fb = echoFeedback(k[1])
        val mix = k[2]
        var r = w - delay
        if (r < 0) r += size
        val i0 = floor(r).toInt()
        val f = (r - i0).toFloat()
        val i1 = if (i0 + 1 >= size) 0 else i0 + 1
        for (c in 0 until 2) {
            val back = buf[2 * i0 + c] * (1 - f) + buf[2 * i1 + c] * f
            // Each repeat a little darker, as on a tape or analogue echo.
            lp[c] += (back - lp[c]) * 0.45f
            buf[2 * w + c] = softLimit(d[c] + lp[c] * fb)
            y[c] = d[c] + back * mix
        }
        w = if (w + 1 >= size) 0 else w + 1
    }

    // ---------------------------------------------------------------- reverb

    private fun reverb(d: FloatArray, y: FloatArray) {
        if (combs.isEmpty()) {
            val scale = rate / 44_100.0
            val combLens = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
            val apLens = intArrayOf(556, 441, 341, 225)
            combs = Array(16) { i -> FloatArray(((combLens[i % 8] + if (i >= 8) 23 else 0) * scale).toInt()) }
            combPos = IntArray(16); combLp = FloatArray(16)
            aps = Array(8) { i -> FloatArray(((apLens[i % 4] + if (i >= 4) 23 else 0) * scale).toInt()) }
            apPos = IntArray(8)
        }
        val room = 0.7f + 0.25f * k[0]
        val damp = 0.65f - 0.55f * k[1]
        val input = (d[0] + d[1]) * 0.015f
        for (c in 0 until 2) {
            var sum = 0f
            for (j in 0 until 8) {
                val i = c * 8 + j
                val b = combs[i]
                val o = b[combPos[i]]
                combLp[i] = o * (1 - damp) + combLp[i] * damp
                b[combPos[i]] = input + combLp[i] * room
                combPos[i] = if (combPos[i] + 1 >= b.size) 0 else combPos[i] + 1
                sum += o
            }
            for (j in 0 until 4) {
                val i = c * 4 + j
                val b = aps[i]
                val o = b[apPos[i]]
                b[apPos[i]] = sum + o * 0.5f
                apPos[i] = if (apPos[i] + 1 >= b.size) 0 else apPos[i] + 1
                sum = o - sum
            }
            y[c] = sum
        }
        val mix = k[2] * 1.5f
        val l = y[0]; val r = y[1]
        y[0] = d[0] + mix * l
        y[1] = d[1] + mix * r
    }

    // ---------------------------------------------------------------- drive

    private fun drive(d: FloatArray, y: FloatArray) {
        val g = 40f.pow(k[0])
        val norm = 1f / tanh(g * 0.25f + 0.5f)
        for (c in 0 until 2) y[c] = tanh(g * d[c]) * norm
        // Tone: a gentle low-pass, 800 Hz to 13 kHz.
        lowPass(y, 800f * 2f.pow(k[1] * 4f), 1.4f)
        // Keep the loudness where it was (Level sets it), measured over about a third of a second.
        val a = 1f / (0.3f * rate)
        envIn += ((d[0] * d[0] + d[1] * d[1]) - envIn) * a
        envOut += ((y[0] * y[0] + y[1] * y[1]) - envOut) * a
        val want = if (envOut > 1e-9f) sqrt(envIn / envOut).coerceIn(0.125f, 4f) else makeup
        makeup += (want - makeup) * a * 4
        val level = 10f.pow((PedalKind.levelDb(k[2]) / 20).toFloat())
        y[0] = softLimit(y[0] * makeup * level)
        y[1] = softLimit(y[1] * makeup * level)
    }

    // ---------------------------------------------------------------- filter

    private fun filter(d: FloatArray, y: FloatArray, n: Int, frame: Long, fpb: Double) {
        val side = (k[0] - 0.5f) * 2f // -1 darker .. 0 off .. 1 thinner
        val wob = k[2]
        y[0] = d[0]; y[1] = d[1]
        if (abs(side) < 0.02f && wob < 0.02f) return
        // Where the filter sits, in octaves; the wobble swings it up to 3 octaves, once a beat.
        val beat = frame / fpb
        val lfo = sin(2 * PI * beat).toFloat()
        val high = side > 0.02f
        val base = if (high) 20f * 2f.pow(side * 7.6f) else if (side < -0.02f) 20_000f * 2f.pow(side * 7f) else 2_000f
        val fc = (base * 2f.pow(wob * 3f * lfo)).coerceIn(20f, rate * 0.45f)
        val q = 1.4f - 1.25f * k[1]
        val g = tan(PI.toFloat() * fc / rate)
        val a1 = 1f / (1f + g * (g + q))
        for (c in 0 until 2) {
            val v3 = d[c] - s2[c]
            val v1 = a1 * s1[c] + g * a1 * v3
            val v2 = s2[c] + g * v1
            s1[c] = 2 * v1 - s1[c]
            s2[c] = 2 * v2 - s2[c]
            y[c] = if (high) d[c] - q * v1 - v2 else v2
            // Resonance can ring loud: round off anything near the top.
            y[c] = softLimit(y[c])
        }
    }

    private fun lowPass(y: FloatArray, fc: Float, q: Float) {
        val g = tan(PI.toFloat() * min(fc, rate * 0.45f) / rate)
        val a1 = 1f / (1f + g * (g + q))
        for (c in 0 until 2) {
            val v3 = y[c] - s2[c]
            val v1 = a1 * s1[c] + g * a1 * v3
            val v2 = s2[c] + g * v1
            s1[c] = 2 * v1 - s1[c]
            s2[c] = 2 * v2 - s2[c]
            y[c] = v2
        }
    }

    // ---------------------------------------------------------------- lo-fi

    private fun lofi(d: FloatArray, y: FloatArray) {
        // Grain: keeps each sample for longer, like an old sampler's low rate (up to 1 in 16).
        val step = 2f.pow(k[1] * 4f)
        hold += 1f
        if (hold >= step) { hold -= step; held[0] = d[0]; held[1] = d[1] }
        // Crunch: fewer steps of loudness, from 16 bits down to 4.
        val bits = 16f - 12f * k[0]
        val q = 2f.pow(bits - 1)
        for (c in 0 until 2) {
            val v = if (k[1] < 0.02f) d[c] else held[c]
            val crushed = if (k[0] < 0.02f) v else floor(v * q + 0.5f) / q
            y[c] = d[c] + k[2] * (crushed - d[c])
        }
    }

    companion object {
        /** Echo's Repeats knob: how much of each repeat comes round again (up to 0.85). */
        fun echoFeedback(v: Float) = 0.85f * v

        fun softLimit(x: Float): Float = if (abs(x) < 0.9f) x else (if (x < 0) -1f else 1f) * (0.9f + 0.1f * tanh((abs(x) - 0.9f) / 0.1f))
    }
}
