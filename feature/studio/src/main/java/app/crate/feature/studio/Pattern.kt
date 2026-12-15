package app.crate.feature.studio

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/**
 * A pad pattern: a step grid that plays a kit's pads, like a drum machine. It is a kind of clip
 * ([Clip.pattern]): it sits on a track, moves, copies and repeats like any other clip, and always
 * plays at the song's tempo.
 *
 * Each row is one pad. Its sound is the pad's slice with the pad's settings (pitch, volume, pan,
 * reverse, filter, attack and release) worked in, copied into the song's audio folder when the row
 * is added, so the kit can change or go without changing the song.
 *
 * Each bar has 16 steps (16th notes). A hit plays the pad's whole sound, until the same pad is hit
 * again, or another pad in its "stops each other" group is hit (as in the Sampler).
 */
class Pattern(
    /** 1, 2 or 4 bars. */
    var bars: Int = 1,
    /** 0 straight to 0.5: how far every second 16th note is pushed late, as a share of a step. */
    @Volatile var swing: Float = 0f,
    /** The kit's folder, for adding more rows from it later. */
    var kitFolder: String = "",
    var kitName: String = "",
    rows: List<PatternRow> = emptyList(),
) {
    /** Replaced, never changed in place, so playing can read it while the screen edits it. */
    @Volatile var rows: List<PatternRow> = rows

    fun steps(song: Song): Int = bars * stepsPerBar(song)

    /** Changes the length; new bars repeat the bars before them. */
    fun setBars(n: Int, song: Song) {
        val per = stepsPerBar(song)
        val old = bars * per
        bars = n
        for (r in rows) r.steps = BooleanArray(n * per) { r.steps[it % old.coerceAtLeast(1)] }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("bars", bars).put("swing", swing.toDouble()).put("kitFolder", kitFolder).put("kitName", kitName)
        .put("rows", JSONArray().apply { rows.forEach { put(it.toJson()) } })

    fun copy(): Pattern = fromJson(toJson())

    companion object {
        const val MAX_ROWS = 16
        val LENGTHS = listOf(1, 2, 4)

        /** 16th notes. */
        fun stepsPerBar(song: Song) = song.beatsPerBar * 4

        fun fromJson(o: JSONObject): Pattern {
            val bars = o.optInt("bars", 1).coerceIn(1, 16)
            return Pattern(
                bars = bars,
                swing = o.optDouble("swing", 0.0).toFloat().coerceIn(0f, 0.5f),
                kitFolder = o.optString("kitFolder"),
                kitName = o.optString("kitName"),
                rows = o.optJSONArray("rows").let { a -> if (a == null) emptyList() else List(a.length()) { PatternRow.fromJson(a.getJSONObject(it)) } },
            )
        }
    }
}

/** One row of a pattern: one pad's sound ([file], 48 kHz stereo, [frames] long) and its hits. */
class PatternRow(
    var pad: Int,
    /** "A1", or the sound's name. */
    var name: String,
    var file: String,
    var frames: Long,
    /** The pad's "stops each other" group (0 none). */
    var choke: Int = 0,
    @Volatile var volume: Float = 1f,
    steps: BooleanArray = BooleanArray(16),
) {
    @Volatile var steps: BooleanArray = steps

    fun hit(step: Int): Boolean = steps.getOrElse(step) { false }

    fun toJson(): JSONObject = JSONObject()
        .put("pad", pad).put("name", name).put("file", file).put("frames", frames).put("choke", choke)
        .put("volume", volume.toDouble())
        .put("steps", String(CharArray(steps.size) { if (steps[it]) 'x' else '.' }))

    companion object {
        fun fromJson(o: JSONObject) = PatternRow(
            pad = o.optInt("pad"), name = o.optString("name"), file = o.optString("file"), frames = o.optLong("frames"),
            choke = o.optInt("choke"), volume = o.optDouble("volume", 1.0).toFloat(),
            steps = o.optString("steps", "................").let { s -> BooleanArray(s.length) { s[it] == 'x' } },
        )
    }
}

/**
 * Plays a pattern clip into a mix (used by [SongRender]). Works out, for any stretch of the song,
 * which hits sound there, from where they start to where they're stopped.
 */
internal class PatternPlay(private val song: Song, private val clip: Clip, private val pattern: Pattern) {
    private val fpb = song.framesPerBeat
    private val stepFrames = fpb / 4
    private val start = clip.at * fpb
    private val n = pattern.steps(song)
    private val total = n.toLong() * clip.repeats
    private val clipEnd = start + total * stepFrames
    private val fade = Song.RATE * 0.003

    /** When step [g] (counted from the clip's start, across repeats) plays, in song frames. */
    fun time(g: Long): Double = start + (g + if (g % 2 == 1L) pattern.swing.toDouble() else 0.0) * stepFrames

    private fun hit(row: PatternRow, g: Long) = row.hit((g % n).toInt())

    /** Where a hit of [row] at step [g] stops: its sound's end, the next hit that stops it, or the clip's end. */
    fun end(rows: List<PatternRow>, row: PatternRow, g: Long): Double {
        var stop = minOf(time(g) + row.frames, clipEnd)
        val stoppers = rows.filter { it === row || (row.choke > 0 && it.choke == row.choke) }
        var h = g + 1
        while (h < total && h <= g + n) {
            val t = time(h)
            if (t >= stop) break
            if (stoppers.any { hit(it, h) }) { stop = t; break }
            h++
        }
        return stop
    }

    /** Adds the pattern into [out] (interleaved stereo, [frames] long, from song frame [at]). */
    fun mix(at: Long, frames: Int, out: FloatArray, gl: Float, gr: Float, read: (file: String, start: Long, frames: Int) -> FloatArray) {
        if (n <= 0 || clipEnd <= at || start >= at + frames) return
        val rows = pattern.rows
        val winEnd = (at + frames).toDouble()
        for (row in rows) {
            if (row.frames <= 0 || row.volume <= 0f) continue
            // The step that plays at or just before the window, then back to this row's last hit
            // (only that one can still be sounding: a new hit of the same pad stops the old one).
            var g = ((at - start) / stepFrames).toLong().coerceIn(0, total - 1)
            while (g > 0 && time(g) > at) g--
            var first = g
            var back = 0
            while (first >= 0 && back <= n && !hit(row, first)) { first--; back++ }
            if (first < 0 || back > n) first = g + 1
            var h = first
            while (h < total) {
                val t = time(h)
                if (t >= winEnd) break
                if (hit(row, h)) {
                    val stop = end(rows, row, h)
                    if (stop > at) mixHit(row, t, stop, at, frames, out, gl * row.volume, gr * row.volume, read)
                }
                h++
            }
        }
    }

    private fun mixHit(row: PatternRow, t: Double, stop: Double, at: Long, frames: Int, out: FloatArray, gl: Float, gr: Float,
                       read: (String, Long, Int) -> FloatArray) {
        val hitStart = Math.round(t)
        val a = maxOf(at, hitStart)
        val z = minOf(at + frames, Math.round(stop))
        if (z <= a) return
        val data = read(row.file, a - hitStart, (z - a).toInt())
        val cut = stop < hitStart + row.frames - 1 // stopped early: fade it out so it doesn't click
        for (i in 0 until (z - a).toInt()) {
            val f = a + i
            val g = if (cut) ((stop - f) / fade).coerceIn(0.0, 1.0).toFloat() else 1f
            val o = ((f - at) * 2).toInt()
            out[o] += data[i * 2] * gl * g
            out[o + 1] += data[i * 2 + 1] * gr * g
        }
    }
}

/**
 * A pad's sound as the Sampler plays it as a one-shot: its slice, with the pad's pitch, reverse,
 * filter, attack, release (the fade at the end), volume and pan worked in. 48 kHz stereo in and out.
 * Plain Kotlin, the same sums as the sound engine, so it can be tested.
 */
object PadSound {
    private const val RATE = Song.RATE.toFloat()
    private const val MIN_FADE = Song.RATE * 0.002f

    fun render(stereo: FloatArray, from: Long, until: Long, pitch: Float, volume: Float, pan: Float, reverse: Boolean,
               attackMs: Float, releaseMs: Float, filter: Float): FloatArray {
        val a = from.coerceIn(0, stereo.size / 2L)
        val b = until.coerceIn(a, stereo.size / 2L)
        val len = b - a
        if (len < 2) return FloatArray(0)
        val step = 2.0.pow(pitch.coerceIn(-60f, 60f) / 12.0)
        val outFrames = (len / step).toInt().coerceAtLeast(1)
        val out = FloatArray(outFrames * 2)
        val angle = (pan.coerceIn(-1f, 1f) + 1f) * Math.PI.toFloat() / 4f
        val vol = volume.coerceIn(0f, 2f)
        val gl = vol * cos(angle) * Math.sqrt(2.0).toFloat()
        val gr = vol * sin(angle) * Math.sqrt(2.0).toFloat()
        // Filter: the engine's state-variable filter and one-knob cutoff.
        val f = filter.coerceIn(-1f, 1f)
        val type = if (f < -0.02f) 1 else if (f > 0.02f) 2 else 0
        val k = 1.2f
        var a1 = 0f; var a2 = 0f; var a3 = 0f
        if (type != 0) {
            val fc = if (type == 1) 20000f * (100f / 20000f).pow(-f) else 20f * (5000f / 20f).pow(f)
            val g = tan(Math.PI.toFloat() * minOf(fc, RATE * 0.45f) / RATE)
            a1 = 1f / (1f + g * (g + k)); a2 = g * a1; a3 = g * a2
        }
        val s1 = FloatArray(2); val s2 = FloatArray(2)
        val attack = maxOf(1f, attackMs * RATE / 1000f)
        val release = minOf(maxOf(MIN_FADE, releaseMs * RATE / 1000f), outFrames * 0.5f)
        fun at(i: Long, c: Int): Float = stereo[(i.coerceIn(a, b - 1) * 2 + c).toInt()]
        val s = FloatArray(2)
        for (i in 0 until outFrames) {
            val p = if (reverse) (b - 1) - i * step else a + i * step
            val i0 = Math.floor(p).toLong()
            val t = (p - i0).toFloat()
            for (c in 0 until 2) s[c] = SongRender.hermite(at(i0 - 1, c), at(i0, c), at(i0 + 1, c), at(i0 + 2, c), t)
            if (type != 0) for (c in 0 until 2) {
                val v3 = s[c] - s2[c]
                val v1 = a1 * s1[c] + a2 * v3
                val v2 = s2[c] + a2 * s1[c] + a3 * v3
                s1[c] = 2 * v1 - s1[c]
                s2[c] = 2 * v2 - s2[c]
                s[c] = if (type == 1) v2 else s[c] - k * v1 - v2
            }
            val env = minOf(1f, (i + 1) / attack, (outFrames - i) / release)
            out[i * 2] = s[0] * gl * env
            out[i * 2 + 1] = s[1] * gr * env
        }
        return out
    }
}
