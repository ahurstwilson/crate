package app.crate.feature.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.random.Random

class ShowTest {
    private val R = Song.RATE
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

    private fun steady(name: String, level: Float, seconds: Double): FloatArray =
        FloatArray((seconds * R).toInt() * 2) { level }.also { sounds[name] = it }

    private fun part(name: String, seconds: Double, start: Long = 0) = ShowPlan.Part(name, name, start, (seconds * R).toLong())

    /** The whole show, rendered in blocks of [block] frames. */
    private fun renderAll(song: Song, block: Int = 4096): FloatArray {
        val r = SongRender(song) { f, a, n -> read(f, a, n) }
        val out = FloatArray((r.length * 2).toInt())
        var at = 0L
        while (at < r.length) {
            val n = minOf(block.toLong(), r.length - at).toInt()
            r.render(at, n).copyInto(out, (at * 2).toInt())
            at += n
        }
        return out
    }

    private fun db(x: Float) = 20 * log10(maxOf(1e-9f, abs(x)).toDouble())

    @Test fun oldSongsSaveExactlyAsBefore() {
        val song = Song()
        song.tracks += Track("Track 1", clips = mutableListOf(Clip("a.wav", "A", R, 1000, 120.0)))
        val json = song.toJson()
        assertFalse(json.has("show"))
        val clip = json.getJSONArray("tracks").getJSONObject(0).getJSONArray("clips").getJSONObject(0)
        for (k in listOf("startFrame", "fadeIn", "fadeOut", "off")) assertFalse(k, clip.has(k))
    }

    @Test fun showSettingsAndClipFieldsRoundTrip() {
        val song = ShowSettings.newShow()
        song.show!!.crossfadeSec = 4.0; song.show!!.dipDb = 9.0; song.show!!.backUpSec = 2.5
        ShowPlan.musicTrack(song)!!.clips += Clip("rec:x/recording.wav", "A", R, 5000, 0.0, follow = false, from = "recording",
            startFrame = 1234, fadeIn = 1.5, fadeOut = 3.0, off = true)
        val back = Song.fromData(song.toJson().toString())
        assertEquals(4.0, back.show!!.crossfadeSec, 1e-9)
        assertEquals(9.0, back.show!!.dipDb, 1e-9)
        assertEquals(2.5, back.show!!.backUpSec, 1e-9)
        val c = ShowPlan.musicTrack(back)!!.clips[0]
        assertEquals(1234L, c.startFrame); assertEquals(1.5, c.fadeIn, 1e-9); assertEquals(3.0, c.fadeOut, 1e-9); assertTrue(c.off)
        assertEquals(listOf(ShowSettings.MUSIC, ShowSettings.VOICE), back.tracks.map { it.name })
    }

    @Test fun recordingsGoEndToEndWithCrossfades() {
        val song = ShowSettings.newShow()
        ShowPlan.add(song, listOf(part("a", 60.0), part("b", 30.0), part("c", 45.0)))
        val clips = ShowPlan.musicTrack(song)!!.clips
        assertEquals(listOf("a", "b", "c"), clips.map { it.name })
        val x = song.show!!.crossfadeSec
        // Each starts a crossfade before the one before it ends.
        assertEquals(0.0, clips[0].at, 1e-9)
        assertEquals(ShowPlan.seconds(song, clips[0].end(song)) - x, ShowPlan.seconds(song, clips[1].at), 1e-6)
        assertEquals(ShowPlan.seconds(song, clips[1].end(song)) - x, ShowPlan.seconds(song, clips[2].at), 1e-6)
        assertEquals(x, clips[0].fadeOut, 1e-9); assertEquals(x, clips[1].fadeIn, 1e-9)
        assertEquals(x, clips[2].fadeOut, 1e-9) // the end fades out too
        assertEquals(60.0 + 30 + 45 - 2 * x, ShowPlan.seconds(song, song.beats), 1e-6)
    }

    @Test fun aShortRecordingGetsAShorterCrossfade() {
        val song = ShowSettings.newShow()
        ShowPlan.add(song, listOf(part("a", 60.0), part("b", 9.0)))
        assertEquals(3.0, ShowPlan.musicTrack(song)!!.clips[0].fadeOut, 1e-9)
    }

    @Test fun crossfadesKeepTheLoudnessSteady() {
        steady("a", 0.3f, 30.0); steady("b", 0.3f, 30.0)
        val song = ShowSettings.newShow()
        ShowPlan.add(song, listOf(part("a", 30.0), part("b", 30.0)))
        val out = renderAll(song)
        val mid = ((30.0 - song.show!!.crossfadeSec / 2) * R).toInt()
        // Two unrelated records at an equal-power crossfade's middle: each at 0.707.
        assertEquals(0.3 * 2 * sqrt(0.5), out[mid * 2].toDouble(), 0.01)
        // Before and after it, one at full level.
        assertEquals(0.3, out[(10 * R) * 2].toDouble(), 0.001)
        assertEquals(0.3, out[(40 * R) * 2].toDouble(), 0.001)
    }

    @Test fun aTrackOutOfARecordingStartsAtItsPlace() {
        val src = FloatArray(10 * R * 2)
        for (f in 0 until 10 * R) { src[f * 2] = f / (10f * R); src[f * 2 + 1] = src[f * 2] }
        sounds["rec"] = src
        val song = ShowSettings.newShow()
        song.show!!.crossfadeSec = 0.0
        ShowPlan.add(song, listOf(ShowPlan.Part("t", "rec", 5L * R, 2L * R)))
        val out = renderAll(song)
        assertEquals(0.5 + 1.0 / 10, out[(R) * 2].toDouble(), 0.001) // 1 s in = 6 s into the recording
    }

    @Test fun musicDipsUnderTheVoiceAndComesBack() {
        steady("music", 0.5f, 40.0)
        steady("voice", 0.2f, 5.0)
        val song = ShowSettings.newShow()
        song.show!!.crossfadeSec = 0.0
        ShowPlan.add(song, listOf(part("music", 40.0)))
        ShowPlan.voiceTrack(song)!!.clips += Clip("voice", "Link", R, 5L * R, 0.0, at = ShowPlan.beats(song, 10.0), follow = false)
        val out = renderAll(song)
        val music = { s: Double -> out[(s * R).toInt() * 2] - (if (s >= 10 && s < 15) 0.2f else 0f) }
        assertEquals(0.0, db(music(5.0) / 0.5f), 0.1) // before: full
        assertEquals(-12.0, db(music(12.0) / 0.5f), 0.5) // while talking: down by the dip
        assertTrue("already going down as the voice starts", music(10.0) < 0.5f * 0.8f)
        assertEquals(0.0, db(music(25.0) / 0.5f), 0.2) // back up afterwards
    }

    @Test fun duckingIsTheSameInPiecesAsWhole() {
        steady("music", 0.5f, 20.0)
        val v = FloatArray(5 * R * 2)
        val rnd = Random(1)
        for (i in v.indices) v[i] = (rnd.nextFloat() - 0.5f) * 0.4f
        sounds["voice"] = v
        val song = ShowSettings.newShow()
        ShowPlan.add(song, listOf(part("music", 20.0)))
        ShowPlan.voiceTrack(song)!!.clips += Clip("voice", "Link", R, 5L * R, 0.0, at = ShowPlan.beats(song, 6.0), follow = false)
        val a = renderAll(song, 4096)
        val b = renderAll(song, 777)
        for (i in a.indices step 97) assertEquals(a[i], b[i], 1e-5f)
    }

    @Test fun offTakesAreSilent() {
        steady("v1", 0.2f, 3.0)
        val song = ShowSettings.newShow()
        ShowPlan.voiceTrack(song)!!.clips += Clip("v1", "Link", R, 3L * R, 0.0, follow = false, off = true)
        ShowPlan.musicTrack(song)!!.clips += Clip("none", "M", R, 3L * R, 0.0, follow = false)
        val out = renderAll(song)
        assertEquals(0f, out.maxOf { abs(it) }, 0f)
    }

    @Test fun aNewTakeTurnsTheOldOneOffAndTakesCanBeSwapped() {
        val song = ShowSettings.newShow()
        val first = Clip("v1", "Link 1", R, 4L * R, 0.0, at = 10.0, follow = false)
        val second = Clip("v2", "Link 2", R, 4L * R, 0.0, at = 11.0, follow = false)
        val elsewhere = Clip("v3", "Link 3", R, 4L * R, 0.0, at = 100.0, follow = false)
        ShowPlan.addTake(song, first); ShowPlan.addTake(song, elsewhere); ShowPlan.addTake(song, second)
        assertTrue(first.off); assertFalse(second.off); assertFalse(elsewhere.off)
        assertEquals(listOf(first, second), ShowPlan.takes(song, second))
        assertEquals(first, ShowPlan.nextTake(song, second))
        assertFalse(first.off); assertTrue(second.off)
        assertEquals(second, ShowPlan.nextTake(song, first))
        assertFalse(elsewhere.off)
    }

    @Test fun theDelayTestFindsTheDelay() {
        val rate = R
        val clicks = TaDelay.clickFrames(rate)
        val mic = FloatArray((clicks.last() + 2 * rate).toInt())
        val rnd = Random(7)
        for (i in mic.indices) mic[i] = (rnd.nextFloat() - 0.5f) * 0.004f // a quiet room
        val delay = 0.150
        for ((k, c) in clicks.withIndex()) {
            if (k == 3) continue // one missed
            val jitter = (rnd.nextInt(-10, 10)) * rate / 1000
            val at = (c + delay * rate).toInt() + jitter
            for (t in 0 until rate / 8) mic[at + t] += (0.3 * kotlin.math.sin(t * 0.3) * kotlin.math.exp(-t / (rate * 0.03))).toFloat()
        }
        val res = TaDelay.measure(mic, rate, clicks)
        assertTrue(res.ok)
        assertEquals(7, res.heard)
        assertEquals(150.0, res.delayMs, 12.0)
    }

    @Test fun theDelayTestSaysWhenItHeardNothing() {
        val clicks = TaDelay.clickFrames(R)
        val res = TaDelay.measure(FloatArray((clicks.last() + R).toInt()), R, clicks)
        assertFalse(res.ok)
    }
}
