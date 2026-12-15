package app.crate.feature.studio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PatternTest {
    private val sounds = HashMap<String, FloatArray>()

    private fun read(file: String, start: Long, frames: Int): FloatArray {
        val src = sounds[file] ?: return FloatArray(frames * 2)
        val out = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val f = start + i
            if (f < 0 || f >= src.size / 2) continue
            out[i * 2] = src[(f * 2).toInt()]; out[i * 2 + 1] = src[(f * 2 + 1).toInt()]
        }
        return out
    }

    /** A steady sound at [level], [frames] long. */
    private fun steady(name: String, level: Float, frames: Int): PatternRow {
        sounds[name] = FloatArray(frames * 2) { level }
        return PatternRow(0, name, name, frames.toLong())
    }

    /** A short click: one loud frame, then silence. */
    private fun click(name: String): PatternRow {
        sounds[name] = FloatArray(2000 * 2).also { it[0] = 0.8f; it[1] = 0.8f }
        return PatternRow(0, name, name, 2000)
    }

    private fun steps(vararg on: Int, size: Int = 16) = BooleanArray(size) { it in on }

    private fun songWith(pattern: Pattern, at: Double = 0.0, repeats: Int = 1, bpm: Double = 120.0): Song {
        val song = Song(bpm = bpm)
        song.tracks += Track("Drums", clips = mutableListOf(Clip("", "P", Song.RATE, 0, 0.0, at = at, repeats = repeats, from = "pattern", pattern = pattern)))
        return song
    }

    private fun render(song: Song): FloatArray {
        val r = SongRender(song) { f, a, n -> read(f, a, n) }
        return r.render(0, r.length.toInt())
    }

    private fun clicksAt(mix: FloatArray): List<Int> = (0 until mix.size / 2).filter { abs(mix[it * 2]) > 0.5f }

    @Test fun savesAndOpensTheSame() {
        val p = Pattern(bars = 2, swing = 0.25f, kitFolder = "Kit 1", kitName = "Kit", rows = listOf(
            PatternRow(3, "A4", "clip-2.wav", 1234, choke = 1, volume = 0.5f, steps = steps(0, 5, 31, size = 32)),
        ))
        val song = songWith(p)
        val back = Song.fromData(song.toJson().toString())
        assertEquals(song.toJson().toString(), back.toJson().toString())
        val row = back.tracks[0].clips[0].pattern!!.rows[0]
        assertTrue(row.hit(31) && row.hit(5) && !row.hit(6))
        assertEquals(listOf("clip-2.wav"), back.tracks[0].clips[0].files())
    }

    @Test fun oldSongsStillOpen() {
        val song = Song.fromData("""{"bpm":100,"tracks":[{"name":"T","clips":[{"file":"clip-1.wav","name":"x","frames":100}]}]}""")
        assertEquals(null, song.tracks[0].clips[0].pattern)
    }

    @Test fun hitsLandOnTheSteps() {
        // 120 BPM: a beat is 24 000 frames, a 16th 6 000. Clip starts at beat 2.
        val p = Pattern(rows = listOf(click("k").apply { steps = steps(0, 4, 8, 14) }))
        val song = songWith(p, at = 2.0)
        assertEquals(4.0, song.tracks[0].clips[0].beats(song), 1e-9)
        assertEquals(listOf(48_000, 72_000, 96_000, 132_000), clicksAt(render(song)))
    }

    @Test fun followsTheSongsTempo() {
        val p = Pattern(rows = listOf(click("k").apply { steps = steps(0, 4) }))
        val song = songWith(p, bpm = 100.0)
        assertEquals(listOf(0, 28_800), clicksAt(render(song)))
    }

    @Test fun repeatsKeepGoing() {
        val p = Pattern(rows = listOf(click("k").apply { steps = steps(0, 8) }))
        val song = songWith(p, repeats = 3)
        assertEquals(listOf(0, 48_000, 96_000, 144_000, 192_000, 240_000), clicksAt(render(song)))
    }

    @Test fun swingPushesEverySecond16thLate() {
        val p = Pattern(swing = 0.5f, rows = listOf(click("k").apply { steps = steps(0, 1, 2, 3) }))
        assertEquals(listOf(0, 9_000, 12_000, 21_000), clicksAt(render(songWith(p))))
    }

    @Test fun aNewHitOfThePadStopsTheLastOne() {
        // A one-second sound hit on steps 0 and 2: they never play on top of each other.
        val p = Pattern(rows = listOf(steady("s", 0.5f, 48_000).apply { steps = steps(0, 2) }))
        val mix = render(songWith(p))
        assertEquals(0.5f, mix[6_000 * 2], 1e-4f)        // the first, before the second
        assertEquals(0.5f, mix[12_500 * 2], 1e-4f)       // the second alone, not 1.0
        assertEquals(0.5f, mix[40_000 * 2], 1e-4f)       // still sounding: the second rings on
        assertTrue(mix.all { it <= 0.5001f })
    }

    @Test fun ringsIntoTheNextRepeatUntilHitAgain() {
        // Hit on step 12 only: it rings past the bar line, and is stopped by the next repeat's step 12.
        val p = Pattern(rows = listOf(steady("s", 0.5f, 48_000).apply { steps = steps(12) }))
        val mix = render(songWith(p, repeats = 2))
        assertEquals(0.5f, mix[100_000 * 2], 1e-4f)      // bar 2, step 0+: still the first hit
        assertTrue(mix.all { it <= 0.5001f })
    }

    @Test fun padsThatStopEachOther() {
        // Open hat (group 1) on step 0, closed hat (group 1) on step 4: the open one stops there.
        val open = steady("open", 0.4f, 48_000).apply { choke = 1; steps = steps(0) }
        val closed = steady("closed", 0.2f, 3_000).apply { choke = 1; steps = steps(4) }
        val other = steady("other", 0.1f, 48_000).apply { steps = steps(0) } // no group: keeps going
        val mix = render(songWith(Pattern(rows = listOf(open, closed, other))))
        assertEquals(0.5f, mix[10_000 * 2], 1e-4f)       // open + other
        assertEquals(0.3f, mix[25_000 * 2], 1e-4f)       // closed + other
        assertEquals(0.1f, mix[40_000 * 2], 1e-4f)       // other only
    }

    @Test fun rowVolume() {
        val p = Pattern(rows = listOf(steady("s", 0.5f, 10_000).apply { steps = steps(0); volume = 0.5f }))
        assertEquals(0.25f, render(songWith(p))[100 * 2], 1e-4f)
    }

    @Test fun sameInPiecesAsInOne() {
        val p = Pattern(swing = 0.3f, bars = 2, rows = listOf(
            steady("a", 0.3f, 20_000).apply { steps = steps(0, 3, 9, 17, 30, size = 32) },
            steady("b", 0.2f, 70_000).apply { choke = 2; steps = steps(4, 21, size = 32) },
            steady("c", 0.1f, 5_000).apply { choke = 2; steps = steps(12, 28, size = 32) },
        ))
        val song = songWith(p, at = 1.0, repeats = 3)
        val r = SongRender(song) { f, a, n -> read(f, a, n) }
        val whole = r.render(0, r.length.toInt())
        val parts = FloatArray(whole.size)
        var at = 0L
        while (at < r.length) {
            val n = minOf(997L, r.length - at).toInt()
            r.render(at, n).copyInto(parts, (at * 2).toInt())
            at += n
        }
        assertArrayEquals(whole, parts, 1e-6f)
    }

    @Test fun longerBarsStartAsCopies() {
        val p = Pattern(rows = listOf(click("k").apply { steps = steps(0, 6) }))
        val song = songWith(p)
        p.setBars(4, song)
        assertEquals(64, p.rows[0].steps.size)
        assertTrue(p.rows[0].hit(48) && p.rows[0].hit(54) && !p.rows[0].hit(55))
        assertEquals(16.0, song.tracks[0].clips[0].beats(song), 1e-9)
        p.setBars(1, song)
        assertEquals(16, p.rows[0].steps.size)
    }

    @Test fun copiesAreTheirOwn() {
        val c = Clip("", "P", Song.RATE, 0, 0.0, pattern = Pattern(rows = listOf(click("k").apply { steps = steps(0) })))
        val d = c.copy()
        d.pattern!!.rows[0].steps = steps(1)
        assertTrue(c.pattern!!.rows[0].hit(0))
    }

    @Test fun padSoundAsTheSamplerPlaysIt() {
        // A ramp, so the direction and speed can be seen.
        val n = 4_800
        val stereo = FloatArray(n * 2) { (it / 2) / n.toFloat() }
        val plain = PadSound.render(stereo, 0, n.toLong(), 0f, 1f, 0f, false, 0f, 0f, 0f)
        assertEquals(n, plain.size / 2)
        assertEquals(0.5f, plain[2400 * 2], 0.01f)
        // An octave up: half as long.
        assertEquals(n / 2, PadSound.render(stereo, 0, n.toLong(), 12f, 1f, 0f, false, 0f, 0f, 0f).size / 2)
        // Reversed: starts high.
        val rev = PadSound.render(stereo, 0, n.toLong(), 0f, 1f, 0f, true, 0f, 0f, 0f)
        assertTrue(rev[200 * 2] > 0.9f)
        // Half volume; hard left.
        assertEquals(0.25f, PadSound.render(stereo, 0, n.toLong(), 0f, 0.5f, 0f, false, 0f, 0f, 0f)[2400 * 2], 0.01f)
        val left = PadSound.render(stereo, 0, n.toLong(), 0f, 1f, -1f, false, 0f, 0f, 0f)
        assertTrue(left[2400 * 2] > 0.6f && abs(left[2400 * 2 + 1]) < 1e-4f)
        // Ends faded so it never clicks; a slow attack starts quiet.
        assertTrue(abs(plain[(n - 1) * 2]) < 0.02f)
        assertTrue(PadSound.render(stereo, 0, n.toLong(), 0f, 1f, 0f, false, 50f, 0f, 0f)[1200 * 2] < 0.15f)
        // The filter changes it and stays sane.
        val muffled = PadSound.render(stereo, 0, n.toLong(), 0f, 1f, 0f, false, 0f, 0f, -0.9f)
        assertTrue(muffled.all { it.isFinite() && abs(it) < 2f })
    }
}
