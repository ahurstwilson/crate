package app.crate.feature.studio

import app.crate.feature.sampler.Notes
import app.crate.feature.sampler.PadSettings
import app.crate.feature.sampler.SynthVoice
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
 *
 * A pattern with a [tune] plays notes on a synth sound instead of pads: it has no rows.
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
    /** If set, this pattern plays a tune on a synth sound, not pads. */
    val tune: Tune? = null,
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
        tune?.let { t ->
            // Longer: the notes repeat into the new bars. Shorter: the notes in the bars that go, go.
            val notes = t.notes.filter { it.step < minOf(old, n * per) }
            t.notes = if (n * per <= old) notes else (0 until (n * per + old - 1) / old).flatMap { k ->
                notes.map { it.copy(step = it.step + k * old) }.filter { it.step < n * per }
            }
        }
    }

    /** True if something starts at step [s]: a hit, or a note. For the marks on the timeline. */
    fun startsAt(s: Int): Boolean = tune?.notes?.any { it.step == s } ?: rows.any { it.hit(s) }

    /** True if nothing plays yet: no hits, no notes. */
    val isEmpty: Boolean get() = tune?.notes?.isEmpty() ?: rows.none { r -> r.steps.any { it } }

    fun toJson(): JSONObject = JSONObject()
        .put("bars", bars).put("swing", swing.toDouble()).put("kitFolder", kitFolder).put("kitName", kitName)
        .put("rows", JSONArray().apply { rows.forEach { put(it.toJson()) } })
        .apply { tune?.let { put("tune", it.toJson()) } }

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
                tune = o.optJSONObject("tune")?.let(Tune::fromJson),
            )
        }
    }
}

/**
 * A tune: notes played on one synth sound (a copy of a synth pad's settings: its sound, Tone,
 * Character, pitch, fades, filter, volume and pan). Notes are kept as steps of a note set (as in the
 * Sampler's Notes mode), so every note works with the others: 0 is the home note, 7 the home note
 * an octave up. [minor] picks the darker note set. A chord note plays three notes that work together.
 */
class Tune(
    sound: PadSettings,
    @Volatile var minor: Boolean = false,
    /** Where the sound came from, to show ("My kit, pad B2", or "Bass"). */
    var from: String = "",
    notes: List<TuneNote> = emptyList(),
) {
    /** Replaced, never changed in place, so playing can read it while the screen edits it. */
    @Volatile var notes: List<TuneNote> = notes

    /** Replaced, never changed in place. Changing it forgets the notes made with the old one. */
    @Volatile var sound: PadSettings = sound
        set(v) { field = v; synchronized(cache) { cache.clear() } }

    /** The sound's notes as made so far, by pitch and length, so each is only worked out once. */
    private val cache = LinkedHashMap<Long, FloatArray>(64, 0.75f, true)

    /** Semitones above the home note for note-set step [degree]. */
    fun semis(degree: Int): Int = Notes.semitones(degree, minor)

    /** The degrees a note plays: one, or a chord's (in its shape). */
    fun degrees(n: TuneNote): IntArray = if (n.chord) Notes.chord(n.degree, n.shape) else intArrayOf(n.degree)

    /** The home note as heard (0 = C): a synth sound's home note is a C at pitch 0, so it's the pitch. */
    val home: Int get() = Math.floorMod(Math.round(sound.pitch), 12)

    /** One note's sound, held for [holdFrames] then let go (48 kHz stereo). */
    fun noteSound(semis: Int, holdFrames: Int): FloatArray {
        val sound = sound
        val key = (semis + 1000).toLong() shl 32 or holdFrames.toLong()
        synchronized(cache) { cache[key]?.let { return it } }
        // The same start for the same pitch, so a note always sounds the same.
        val made = SynthVoice.render(sound, semis.toFloat(), holdFrames, seed = 1000 + semis)
        synchronized(cache) {
            if (this.sound === sound) {
                cache[key] = made
                if (cache.size > MAX_CACHED) cache.remove(cache.keys.first())
            }
        }
        return made
    }

    fun toJson(): JSONObject = JSONObject()
        .put("sound", sound.toJson()).put("minor", minor).put("from", from)
        .put("notes", JSONArray().apply { notes.forEach { put(it.toJson()) } })

    companion object {
        /** The longest note, in steps (4 bars of 16th notes). */
        const val MAX_LENGTH = 64
        private const val MAX_CACHED = 128

        fun fromJson(o: JSONObject) = Tune(
            sound = o.optJSONObject("sound")?.let(PadSettings::fromJson) ?: PadSettings().apply { useSynth(PadSettings.KEYS) },
            minor = o.optBoolean("minor"),
            from = o.optString("from"),
            notes = o.optJSONArray("notes").let { a -> if (a == null) emptyList() else List(a.length()) { TuneNote.fromJson(a.getJSONObject(it)) } },
        )
    }
}

/**
 * One note of a tune: it starts at [step] and is held for [length] steps. A [chord] note plays the
 * chord [shape] ([Notes.SHAPES]; 0 the plain three-note one, as before shapes existed).
 */
data class TuneNote(val step: Int, val degree: Int, val length: Int = 1, val chord: Boolean = false, val shape: Int = 0) {
    /** True if the note is held through [s]. */
    fun covers(s: Int) = s >= step && s < step + length

    fun toJson(): JSONObject = JSONObject().put("step", step).put("degree", degree).put("length", length).put("chord", chord)
        .apply { if (shape != 0) put("shape", shape) }

    companion object {
        fun fromJson(o: JSONObject) = TuneNote(
            step = o.optInt("step").coerceAtLeast(0), degree = o.optInt("degree").coerceIn(-28, 35),
            length = o.optInt("length", 1).coerceIn(1, Tune.MAX_LENGTH), chord = o.optBoolean("chord"),
            shape = o.optInt("shape", 0).coerceIn(0, Notes.SHAPES.size - 1),
        )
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
        pattern.tune?.let { mixTune(it, at, frames, out, gl, gr); return }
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

    /**
     * A tune: each note is held from its step for its length (swing moves where it starts and ends),
     * then fades out with the sound's release. Notes ring on into the next repeat, but stop at the
     * clip's end.
     */
    private fun mixTune(tune: Tune, at: Long, frames: Int, out: FloatArray, gl: Float, gr: Float) {
        val notes = tune.notes
        if (n <= 0 || notes.isEmpty() || clipEnd <= at) return
        val winEnd = at + frames
        // How long a note can still sound after it starts: its length, then its release.
        val ring = (notes.maxOf { it.length } + 1) * stepFrames + tune.sound.releaseMs * Song.RATE / 1000.0 + 2
        val passFrames = n * stepFrames
        // The repeats that can sound in this stretch (one more each side, to be safe).
        val firstPass = (kotlin.math.floor((at - ring - start) / passFrames).toLong() - 1).coerceAtLeast(0)
        val lastPass = minOf(clip.repeats - 1L, kotlin.math.floor((winEnd - start) / passFrames).toLong() + 1)
        for (k in firstPass..lastPass) for (note in notes) {
            if (note.step >= n) continue
            val g = k * n + note.step
            val t = time(g)
            if (t >= winEnd || t + ring <= at) continue
            val hold = Math.round(time(g + note.length) - t).toInt().coerceAtLeast(1)
            for (d in tune.degrees(note)) {
                val sound = tune.noteSound(tune.semis(d), hold)
                val stop = minOf(t + sound.size / 2, clipEnd)
                if (stop > at) mixSound(sound, t, stop, at, frames, out, gl, gr)
            }
        }
    }

    /** Works out every note's sound ahead of playing (they're kept), so playing never waits for one. */
    fun warm() {
        val tune = pattern.tune ?: return
        // Every repeat holds its notes for the same time (a repeat is a whole number of bars), so one pass is enough.
        for (note in tune.notes) {
            if (note.step >= n) continue
            val hold = Math.round(time(note.step.toLong() + note.length) - time(note.step.toLong())).toInt().coerceAtLeast(1)
            for (d in tune.degrees(note)) tune.noteSound(tune.semis(d), hold)
        }
    }

    private fun mixSound(data: FloatArray, t: Double, stop: Double, at: Long, frames: Int, out: FloatArray, gl: Float, gr: Float) {
        val hitStart = Math.round(t)
        val a = maxOf(at, hitStart)
        val z = minOf(at + frames, Math.round(stop))
        if (z <= a) return
        val cut = stop < hitStart + data.size / 2 - 1
        for (f in a until z) {
            val i = (f - hitStart).toInt()
            if (i * 2 + 1 >= data.size) break
            val g = if (cut) ((stop - f) / fade).coerceIn(0.0, 1.0).toFloat() else 1f
            val o = ((f - at) * 2).toInt()
            out[o] += data[i * 2] * gl * g
            out[o + 1] += data[i * 2 + 1] * gr * g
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
