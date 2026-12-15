package app.crate.feature.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class SongTest {
    /** A clip's sound kept in memory, read as the store's readers do (silence outside it). */
    private class Sounds {
        val data = HashMap<String, FloatArray>()
        fun read(clip: Clip, start: Long, frames: Int): FloatArray {
            val src = data[clip.file] ?: return FloatArray(frames * 2)
            val out = FloatArray(frames * 2)
            for (i in 0 until frames) {
                val f = start + i
                if (f < 0 || f >= src.size / 2) continue
                out[i * 2] = src[(f * 2).toInt()]
                out[i * 2 + 1] = src[(f * 2 + 1).toInt()]
            }
            return out
        }
    }

    /** Short hits (a 10 ms burst that dies away, like a drum) every [every] frames, [count] of them. */
    private fun clicks(every: Int, count: Int): FloatArray {
        val x = FloatArray(every * count * 2)
        for (k in 0 until count) for (i in 0 until 480) {
            val v = (0.8 * sin(i * 0.3) * Math.exp(-i / 120.0)).toFloat()
            x[(k * every + i) * 2] = v; x[(k * every + i) * 2 + 1] = v
        }
        return x
    }

    /** Where each hit starts: the first frame over [over], hits at least [gap] apart. */
    private fun peaks(mix: FloatArray, over: Float = 0.2f, gap: Int = 1000): List<Int> {
        val found = ArrayList<Int>()
        var i = 0
        while (i < mix.size / 2) {
            if (abs(mix[i * 2]) > over) { found += i; i += gap } else i++
        }
        return found
    }

    @Test fun songSavesAndOpensTheSame() {
        val song = Song(bpm = 97.5)
        song.tracks += Track("Drums", volume = 0.8f, pan = -0.3f, mute = true, clips = mutableListOf(
            Clip("clip-1.wav", "Break", 48_000, 96_000, 95.0, at = 4.0, repeats = 3, gain = 1.2f, follow = false, from = "an edit"),
        ))
        song.tracks += Track("Keys", solo = true)
        song.newFileName()
        val back = Song.fromData(song.toJson().toString())
        assertEquals(song.toJson().toString(), back.toJson().toString())
        assertEquals("clip-2.wav", back.newFileName())
    }

    @Test fun aClipFollowsTheSongsTempo() {
        val song = Song(bpm = 120.0)
        // Two bars at 90 BPM: 8 beats, 5.33 s.
        val clip = Clip("a", "a", 48_000, (8 * 60.0 / 90 * 48_000).toLong(), 90.0)
        assertEquals(8.0, clip.beatsPerPass(song), 0.001)
        assertEquals(120.0 / 90, clip.tempoRatio(song), 1e-9)
        clip.repeats = 2
        assertEquals(16.0, clip.beats(song), 0.001)
        // Not following: as recorded, so 8 beats of 90 take 10.67 beats of 120.
        clip.follow = false
        assertEquals(16.0 * 120 / 90, clip.beats(song), 0.01)
    }

    @Test fun beatsLandOnTheSongsBeat() {
        // Clicks on each beat at 100 BPM (28 800 frames apart), played in a 120 BPM song: 24 000 apart.
        val s = Sounds()
        s.data["c"] = clicks(28_800, 4)
        val song = Song(bpm = 120.0)
        song.tracks += Track("T", clips = mutableListOf(Clip("c", "c", 48_000, 28_800L * 4, 100.0, at = 2.0)))
        val r = SongRender(song) { c, a, n -> s.read(c, a, n) }
        val mix = r.render(0, r.length.toInt())
        val p = peaks(mix)
        assertEquals(4, p.size)
        // Starts at beat 2 (48 000 frames), then every 24 000.
        p.forEachIndexed { i, f -> assertTrue("hit $i at $f", abs(f - (48_000 + i * 24_000)) <= 120) }
    }

    @Test fun repeatsPlayTheClipAgain() {
        val s = Sounds()
        s.data["c"] = clicks(24_000, 1) // one beat at 120 with a click at its start
        val song = Song(bpm = 120.0)
        song.tracks += Track("T", clips = mutableListOf(Clip("c", "c", 48_000, 24_000, 120.0, repeats = 4)))
        val r = SongRender(song) { c, a, n -> s.read(c, a, n) }
        assertEquals(4.0, song.beats, 1e-9)
        // Rendered in small pieces, as the player does.
        val mix = FloatArray(r.length.toInt() * 2)
        var at = 0L
        while (at < r.length) {
            val n = minOf(4096L, r.length - at).toInt()
            r.render(at, n).copyInto(mix, (at * 2).toInt())
            at += n
        }
        // Each pass starts with a 2 ms fade-in (so it can't click): the hit is still there, on time.
        val p = peaks(mix)
        assertEquals(listOf(0, 24_000, 48_000, 72_000).size, p.size)
        p.forEachIndexed { i, f -> assertTrue("repeat $i at $f", abs(f - i * 24_000) <= 120) }
    }

    @Test fun aSlowerSampleRatePlaysTheSameLength() {
        val s = Sounds()
        s.data["c"] = clicks(44_100, 2) // two clicks a second apart, at 44.1 kHz
        val song = Song()
        song.tracks += Track("T", clips = mutableListOf(Clip("c", "c", 44_100, 88_200, 0.0)))
        val r = SongRender(song) { c, a, n -> s.read(c, a, n) }
        val p = peaks(r.render(0, r.length.toInt()))
        assertEquals(2, p.size)
        assertTrue(abs(p[1] - p[0] - 48_000) <= 120)
    }

    @Test fun muteSoloAndPan() {
        val s = Sounds()
        val tone = FloatArray(48_000 * 2) { (0.3 * sin(it / 2 * 0.05)).toFloat() }
        s.data["t"] = tone
        val song = Song()
        val a = Track("A", pan = -1f, clips = mutableListOf(Clip("t", "t", 48_000, 48_000, 0.0)))
        val b = Track("B", pan = 1f, clips = mutableListOf(Clip("t", "t", 48_000, 48_000, 0.0)))
        song.tracks += a; song.tracks += b
        fun levels(): Pair<Double, Double> {
            val m = SongRender(song) { c, x, n -> s.read(c, x, n) }.render(10_000, 20_000)
            var l = 0.0; var r = 0.0
            for (i in 0 until 20_000) { l += abs(m[i * 2]); r += abs(m[i * 2 + 1]) }
            return l to r
        }
        val (l0, r0) = levels()
        assertTrue(l0 > 1000 && r0 > 1000) // A all left, B all right
        a.mute = true
        val (l1, r1) = levels()
        assertTrue(l1 < 1e-3 && r1 > 1000)
        a.mute = false; a.solo = true
        val (l2, r2) = levels()
        assertTrue(l2 > 1000 && r2 < 1e-3)
        // Panned hard left at full volume: the left is louder than the sound (equal-power), never over full scale.
        assertTrue(SongRender(song) { c, x, n -> s.read(c, x, n) }.render(0, 48_000).all { abs(it) <= 1f })
    }
}
