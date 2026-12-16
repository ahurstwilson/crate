package app.crate.feature.studio

import app.crate.feature.sampler.PadSettings
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sqrt

class TuneTest {
    private val silence: (String, Long, Int) -> FloatArray = { _, _, n -> FloatArray(n * 2) }

    private fun sound(kind: Int, release: Float = 5f) = PadSettings().apply { useSynth(kind); attackMs = 1f; releaseMs = release }

    private fun tunePattern(notes: List<TuneNote>, kind: Int = PadSettings.ORGAN, minor: Boolean = false, bars: Int = 1, release: Float = 5f) =
        Pattern(bars = bars, tune = Tune(sound(kind, release), minor, "test", notes))

    private fun songWith(p: Pattern, bpm: Double = 120.0, repeats: Int = 1, at: Double = 0.0) = Song(bpm = bpm).apply {
        tracks += Track("Tune", clips = mutableListOf(Clip("", "T", Song.RATE, 0, 0.0, at = at, repeats = repeats, from = "tune", pattern = p)))
    }

    private fun render(song: Song, from: Long = 0, frames: Int = SongRender(song, read = silence).length.toInt()) =
        SongRender(song, read = silence).render(from, frames)

    private fun rms(x: FloatArray, a: Int, b: Int): Double {
        var s = 0.0
        for (i in a until b) s += x[i * 2].toDouble() * x[i * 2]
        return sqrt(s / (b - a).coerceAtLeast(1))
    }

    /** The pitch near [want] Hz in frames [a, a+n) of the left channel, by the best matching lag. */
    private fun pitch(x: FloatArray, a: Int, n: Int, want: Double): Double {
        val lo = (Song.RATE / (want * 1.08)).toInt()
        val hi = (Song.RATE / (want / 1.08)).toInt() + 1
        var best = lo
        var bv = -1.0
        val c = DoubleArray(hi + 2)
        for (lag in lo - 1..hi + 1) {
            var v = 0.0; var e1 = 0.0; var e2 = 0.0
            for (i in 0 until n) { val p = x[(a + i) * 2].toDouble(); val q = x[(a + i + lag) * 2].toDouble(); v += p * q; e1 += p * p; e2 += q * q }
            c[lag - lo + 1] = v / sqrt(e1 * e2 + 1e-18)
            if (lag in lo..hi && c[lag - lo + 1] > bv) { bv = c[lag - lo + 1]; best = lag }
        }
        val y0 = c[best - lo]; val y1 = c[best - lo + 1]; val y2 = c[best - lo + 2]
        return Song.RATE / (best + 0.5 * (y0 - y2) / (y0 - 2 * y1 + y2))
    }

    private fun hz(note: Double) = 440.0 * 2.0.pow((note - 69) / 12)
    private fun cents(a: Double, b: Double) = 1200 * log2(a / b)

    @Test fun savesAndOpens() {
        val p = tunePattern(listOf(TuneNote(0, 0, 4), TuneNote(4, 2, 2, chord = true), TuneNote(8, -3, 1)), kind = PadSettings.STRINGS, minor = true)
        p.tune!!.sound.tone = 0.4f
        val back = Song.fromData(songWith(p).toJson().toString()).tracks[0].clips[0].pattern!!
        val t = back.tune
        assertNotNull(t)
        assertEquals(p.tune!!.notes, t!!.notes)
        assertTrue(t.minor)
        assertEquals("test", t.from)
        assertEquals(PadSettings.STRINGS, t.sound.synth)
        assertEquals(0.4f, t.sound.tone, 1e-6f)
        assertTrue(back.rows.isEmpty())
    }

    @Test fun oldPatternsHaveNoTune() {
        val o = JSONObject().put("bars", 1).put("rows", org.json.JSONArray())
        assertNull(Pattern.fromJson(o).tune)
    }

    @Test fun noteStartsOnItsStepAtItsPitch() {
        // 120 BPM: a step (a 16th note) is 6000 frames. A note on step 4 starts at frame 24000.
        val song = songWith(tunePattern(listOf(TuneNote(4, 0, 4))))
        val x = render(song)
        assertEquals(0.0, rms(x, 0, 23990), 1e-9)
        assertTrue(rms(x, 24000, 30000) > 0.02)
        // Organ's home note is middle C (MIDI 60).
        assertEquals(0.0, cents(pitch(x, 30000, 6000, hz(60.0)), hz(60.0)), 3.0)
    }

    @Test fun degreesFollowTheNoteSet() {
        // Step 2 of the bright set is 4 semitones up; of the dark set, 3.
        for ((minor, semis) in listOf(false to 4, true to 3)) {
            val x = render(songWith(tunePattern(listOf(TuneNote(0, 2, 16)), minor = minor)))
            assertEquals(0.0, cents(pitch(x, 20000, 6000, hz(60.0 + semis)), hz(60.0 + semis)), 3.0)
        }
        // Step 7 is the home note an octave up; step −7 an octave down.
        val up = render(songWith(tunePattern(listOf(TuneNote(0, 7, 16)))))
        assertEquals(0.0, cents(pitch(up, 20000, 6000, hz(72.0)), hz(72.0)), 3.0)
        val down = render(songWith(tunePattern(listOf(TuneNote(0, -7, 16)))))
        assertEquals(0.0, cents(pitch(down, 20000, 6000, hz(48.0)), hz(48.0)), 3.0)
    }

    @Test fun lengthHoldsTheNote() {
        // A held sound (Organ): 2 steps then a 5 ms fade, against 8 steps.
        val short = render(songWith(tunePattern(listOf(TuneNote(0, 0, 2)))))
        val long = render(songWith(tunePattern(listOf(TuneNote(0, 0, 8)))))
        assertTrue(rms(short, 2000, 10000) > 0.02)
        assertEquals(0.0, rms(short, 12500, 40000), 1e-6)
        assertTrue(rms(long, 40000, 46000) > 0.02)
        assertEquals(0.0, rms(long, 48500, 60000), 1e-6)
    }

    @Test fun chordIsThreeNotesTogether() {
        val chord = render(songWith(tunePattern(listOf(TuneNote(0, 0, 8, chord = true)))))
        val sum = FloatArray(chord.size)
        for (d in intArrayOf(0, 2, 4)) {
            val one = render(songWith(tunePattern(listOf(TuneNote(0, d, 8)))), 0, chord.size / 2)
            for (i in sum.indices) sum[i] += one[i]
        }
        // Equal before the soft limit (all well below it here).
        assertTrue(chord.maxOf { abs(it) } < 0.9f)
        assertArrayEquals(sum, chord, 1e-5f)
    }

    @Test fun followsTheTempo() {
        // At 100 BPM a step is 7200 frames: a note on step 8 starts at 57600.
        val x = render(songWith(tunePattern(listOf(TuneNote(8, 0, 2))), bpm = 100.0))
        assertEquals(0.0, rms(x, 0, 57590), 1e-9)
        assertTrue(rms(x, 57600, 60000) > 0.02)
    }

    @Test fun repeatsPlayTheSameNotes() {
        val song = songWith(tunePattern(listOf(TuneNote(0, 0, 2), TuneNote(8, 4, 2))), repeats = 3)
        val x = render(song)
        val pass = 96000
        for (k in 1 until 3) for (i in 0 until pass) {
            assertEquals(x[i * 2], x[(k * pass + i) * 2], 1e-6f)
        }
    }

    @Test fun inPiecesSameAsInOneGo() {
        val p = tunePattern(listOf(TuneNote(0, 0, 3), TuneNote(5, 2, 6, chord = true), TuneNote(15, 4, 4)), kind = PadSettings.BRASS, release = 200f)
        val song = songWith(p, repeats = 2)
        val all = render(song)
        val pieces = FloatArray(all.size)
        var at = 0
        val sizes = intArrayOf(97, 480, 1024, 3001)
        var k = 0
        while (at < all.size / 2) {
            val n = minOf(sizes[k++ % sizes.size], all.size / 2 - at)
            System.arraycopy(render(song, at.toLong(), n), 0, pieces, at * 2, n * 2)
            at += n
        }
        assertArrayEquals(all, pieces, 1e-6f)
    }

    @Test fun ringsIntoTheNextRepeatButStopsAtTheEnd() {
        // A long release on the last step: it carries into the second pass, and is cut at the clip's end.
        val p = tunePattern(listOf(TuneNote(15, 0, 1)), release = 1500f)
        val x = render(songWith(p, repeats = 2), 0, 96000 * 2 + 20000)
        assertTrue(rms(x, 96000 + 100, 96000 + 6000) > 0.005)    // the first pass's note, still fading
        assertEquals(0.0, rms(x, 96000 * 2 + 500, 96000 * 2 + 20000), 1e-9)  // nothing after the end
    }

    @Test fun swingMovesTheOffbeats() {
        val p = tunePattern(listOf(TuneNote(1, 0, 1)))
        p.swing = 0.5f
        val x = render(songWith(p))
        // Step 1 starts at 6000; with half a step of swing, at 9000.
        assertEquals(0.0, rms(x, 0, 8990), 1e-9)
        assertTrue(rms(x, 9000, 12000) > 0.02)
    }

    @Test fun longerBarsCopyTheNotesAndShorterDropThem() {
        val song = Song(bpm = 120.0)
        val p = tunePattern(listOf(TuneNote(0, 0, 2), TuneNote(12, 3, 8)))
        p.setBars(4, song)
        assertEquals(8, p.tune!!.notes.size)
        assertEquals(listOf(0, 12, 16, 28, 32, 44, 48, 60), p.tune!!.notes.map { it.step })
        p.setBars(2, song)
        assertEquals(listOf(0, 12, 16, 28), p.tune!!.notes.map { it.step })
        p.setBars(1, song)
        assertEquals(listOf(0, 12), p.tune!!.notes.map { it.step })
    }

    @Test fun copiesAreSeparate() {
        val a = Clip("", "T", Song.RATE, 0, 0.0, pattern = tunePattern(listOf(TuneNote(0, 0))))
        val b = a.copy()
        b.pattern!!.tune!!.notes = listOf(TuneNote(4, 1))
        b.pattern!!.tune!!.sound = PadSettings().apply { useSynth(PadSettings.BELL) }
        assertEquals(listOf(TuneNote(0, 0)), a.pattern!!.tune!!.notes)
        assertEquals(PadSettings.ORGAN, a.pattern!!.tune!!.sound.synth)
    }

    @Test fun aNewSoundIsHeardStraightAway() {
        val p = tunePattern(listOf(TuneNote(0, 0, 4)))
        val song = songWith(p)
        val before = render(song)
        p.tune!!.sound = sound(PadSettings.ORGAN).apply { tone = -1f; character = 1f }
        val after = render(song)
        var d = 0.0
        for (i in before.indices) d = maxOf(d, abs(before[i] - after[i]).toDouble())
        assertTrue(d > 0.01)
    }

    @Test fun lengthAndEmpty() {
        val p = tunePattern(emptyList(), bars = 2)
        assertTrue(p.isEmpty)
        assertEquals(8.0, songWith(p).tracks[0].clips[0].beats(Song(bpm = 120.0)), 1e-9)
        assertTrue(songWith(p).tracks[0].clips[0].files().isEmpty())
        p.tune!!.notes = listOf(TuneNote(0, 0))
        assertFalse(p.isEmpty)
    }

    @Test fun everySoundPlaysAChordWithoutBadNumbers() {
        for ((kind, _) in PadSettings.SYNTHS) {
            val x = render(songWith(tunePattern(listOf(TuneNote(0, 0, 8, chord = true), TuneNote(8, 4, 8, chord = true)), kind = kind, release = 300f)))
            assertTrue(x.all { it.isFinite() })
            assertTrue("sound $kind is silent", rms(x, 1000, 40000) > 0.01)
            assertTrue("sound $kind is too loud", x.maxOf { abs(it) } < 1f)
        }
    }

    // ---------------------------------------------------------------- keys and chord shapes (16 Dec)

    @Test fun chordShapeSavesAndOldNotesArePlainChords() {
        val n = TuneNote(4, 2, 2, chord = true, shape = 2)
        assertEquals(n, TuneNote.fromJson(JSONObject(n.toJson().toString())))
        // Notes saved before shapes existed open as the plain three-note chord, and save as before.
        val old = TuneNote.fromJson(JSONObject("""{"step":0,"degree":1,"length":2,"chord":true}"""))
        assertEquals(0, old.shape)
        assertFalse(old.toJson().has("shape"))
        assertEquals(3, TuneNote.fromJson(JSONObject("""{"step":0,"degree":1,"chord":true,"shape":42}""")).shape)
    }

    @Test fun eachShapeIsItsNotesTogether() {
        for (shape in app.crate.feature.sampler.Notes.SHAPES.indices) {
            val chord = render(songWith(tunePattern(listOf(TuneNote(0, 0, 8, chord = true, shape = shape)))))
            val sum = FloatArray(chord.size)
            for (d in app.crate.feature.sampler.Notes.chord(0, shape)) {
                val one = render(songWith(tunePattern(listOf(TuneNote(0, d, 8)))), 0, chord.size / 2)
                for (i in sum.indices) sum[i] += one[i]
            }
            assertTrue(chord.maxOf { abs(it) } < 0.9f)
            assertArrayEquals("shape $shape", sum, chord, 1e-5f)
        }
    }

    @Test fun everySoundPlaysEveryShapeSafely() {
        for ((kind, _) in PadSettings.SYNTHS) for (shape in app.crate.feature.sampler.Notes.SHAPES.indices) {
            val x = render(songWith(tunePattern(listOf(TuneNote(0, 0, 8, true, shape), TuneNote(8, 4, 8, true, shape)), kind = kind, release = 300f)))
            assertTrue(x.all { it.isFinite() })
            assertTrue("sound $kind shape $shape is too loud", x.maxOf { abs(it) } < 1f)
        }
    }

    @Test fun homeNoteFollowsThePitch() {
        val t = tunePattern(emptyList()).tune!!
        assertEquals(0, t.home)
        t.sound = PadSettings().apply { useSynth(PadSettings.KEYS); pitch = 7f }
        assertEquals(7, t.home)
        t.sound = PadSettings().apply { useSynth(PadSettings.KEYS); pitch = -3f }
        assertEquals(9, t.home)
    }

    @Test fun pickingAHomeNoteMovesEveryNoteTogether() {
        // Moving the home note from C to D: every note is two semitones up, and keeps its place.
        val notes = listOf(TuneNote(0, 0, 4), TuneNote(4, 2, 4), TuneNote(8, 4, 4))
        val c = tunePattern(notes)
        val d = tunePattern(notes).also { p -> val old = p.tune!!.sound; p.tune.sound = PadSettings().also { it.copyFrom(old); it.pitch = 2f } }
        assertEquals(c.tune!!.notes, d.tune!!.notes)
        val x = render(songWith(c)); val y = render(songWith(d))
        for ((k, n) in notes.withIndex()) {
            val a = 24000 * k + 2000
            val organ = 60.0 + c.tune.semis(n.degree)
            assertEquals(200.0, cents(pitch(y, a, 2000, hz(organ + 2)), pitch(x, a, 2000, hz(organ))), 6.0)
        }
    }
}
