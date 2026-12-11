package app.crate.feature.records

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** Checks added after reviewing the Records code (11 Dec). */
class LookupMatchTest {
    @Test fun titlesAndArtistsMatchLoosely() {
        assertTrue(LookupMatch.sameArtist("The Whispers", "Whispers"))
        assertTrue(LookupMatch.sameArtist("Chic", "chic"))
        assertTrue(LookupMatch.sameArtist("Kool & The Gang", "Kool and the Gang"))
        assertTrue(LookupMatch.sameArtist("Patrice Rushen", "Patrice Rushen feat. Someone"))
        assertFalse(LookupMatch.sameArtist("ABC", "ABC Dance Band Orchestra")) // too short to match loosely
        assertTrue(LookupMatch.sameTitle("Boogie Wonderland (12\" Version)", "Boogie Wonderland"))
        assertTrue(LookupMatch.sameTitle("Forget Me Nots", "Forget Me Nots - Single Version"))
        assertFalse(LookupMatch.sameTitle("Love", "Lovely Day"))
        assertEquals(listOf("Boogie (Dub)", "Boogie"), LookupMatch.titleTries("Boogie (Dub)"))
    }

    @Test fun deezerAnswer() {
        val answer = JSONObject("""{"data":[
            {"id":1,"title":"Other Song","artist":{"name":"Chic"}},
            {"id":2,"title":"Good Times","artist":{"name":"CHIC"}}]}""")
        assertEquals(2L, LookupMatch.deezerHit(answer, "Chic", "Good Times")!!.optLong("id"))
        assertNull(LookupMatch.deezerHit(JSONObject("""{"data":[]}"""), "Chic", "Good Times"))
        assertNull(LookupMatch.deezerHit(JSONObject("""{"error":{"code":4}}"""), "Chic", "Good Times"))
    }

    @Test fun getSongAnswer() {
        val answer = JSONObject("""{"search":[
            {"id":"abc","title":"Good Times","tempo":"111","key_of":"E♭m","artist":{"name":"Chic"}}]}""")
        val hit = LookupMatch.getSongHit(answer, "Chic", "Good Times")!!
        val f = LookupMatch.getSongFound(hit, "Chic")
        assertEquals(111.0, f.bpm, 0.0)
        assertEquals(12 + 3, f.key)
        // Nothing found comes back as an object, not a list.
        assertNull(LookupMatch.getSongHit(JSONObject("""{"search":{"error":"no result"}}"""), "Chic", "Good Times"))
        // A silly tempo is ignored rather than saved.
        assertEquals(0.0, LookupMatch.getSongFound(JSONObject("""{"tempo":"0","key_of":""}"""), "x").bpm, 0.0)
    }
}

class SavedFileTest {
    @Test fun aFileFromTheFirstVersionStillOpens() {
        // records.json as v0.1.13 wrote it: no bpmSource or key fields.
        val old = JSONObject("""{"formatVersion":1,"discogsUser":"x","lastImport":1,
            "records":[{"instanceId":5,"releaseId":6,"artist":"A","title":"T","speed":"45","tracklistLoaded":true,
              "tracks":[{"position":"A1","title":"One","bpm":122.0,"bpmTaps":12},{"position":"B1","title":"Two","bpm":118.5,"bpmTaps":0}]}],
            "trainer":[]}""")
        val c = Collection.fromJson(old)
        val t = c.records[0].tracks
        assertEquals("tap", t[0].bpmFrom)
        assertEquals("typed", t[1].bpmFrom)
        assertEquals(-1, t[0].key)
        assertEquals(Speed.S45, c.records[0].speed)
        // And it round-trips with the new fields.
        t[0].key = 21; t[0].keySource = "listen"; t[0].bpmSource = "listen"
        val back = Collection.fromJson(JSONObject(c.toJson().toString()))
        assertEquals(21, back.records[0].tracks[0].key)
        assertEquals("listen", back.records[0].tracks[0].bpmFrom)
    }

    @Test fun aFileFromANewerAppIsRefusedNotOverwritten() {
        val newer = JSONObject("""{"formatVersion":99,"records":[]}""")
        val error = runCatching { Collection.fromJson(newer) }.exceptionOrNull()
        assertNotNull(error)
    }
}

class ListenHarderTest {
    private val rate = 48_000

    private fun note(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

    /** A groove as heard by a phone across a room: no deep bass, quiet, with room noise and a smeared echo. */
    private fun roomGroove(bpm: Double, seconds: Double, notes: List<Double>, speed: Double = 1.0, seed: Int = 3): FloatArray {
        val n = (rate * seconds).toInt()
        val x = FloatArray(n)
        val rnd = Random(seed)
        val beat = 60.0 / (bpm * speed)
        var hp = 0.0
        var prevIn = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val inBeat = t % beat
            val kick = sin(2 * PI * 60 * speed * inBeat) * exp(-inBeat * 15) + sin(2 * PI * 180 * speed * inBeat) * exp(-inBeat * 40) * 0.6
            val offT = (t + beat / 2) % beat
            val hat = (rnd.nextDouble() - 0.5) * exp(-offT * 50) * 0.4
            var chord = 0.0
            for (f in notes) chord += sin(2 * PI * f * speed * t) * 0.1 + sin(2 * PI * 2 * f * speed * t) * 0.05
            val dry = kick * 0.6 + hat + chord
            // Small speaker and mic: strong high-pass around 150 Hz.
            val a = 0.98
            hp = a * (hp + dry - prevIn)
            prevIn = dry
            x[i] = (hp * 0.05 + (rnd.nextDouble() - 0.5) * 0.004).toFloat()
        }
        // A short room echo.
        val d = (0.023 * rate).toInt()
        for (i in n - 1 downTo d) x[i] += x[i - d] * 0.4f
        return x
    }

    @Test fun tempoThroughAPhoneMicInARoom() {
        for (bpm in listOf(98.6, 118.0, 124.5)) {
            val (found, sure) = Analysis.tempo(roomGroove(bpm, 30.0, emptyList()), rate)
            assertTrue("$bpm → $found", abs(found - bpm) < 0.1)
            assertTrue("sure $sure for $bpm", sure > 0.3)
        }
    }

    @Test fun keyThroughAPhoneMicInARoom() {
        val aMinor = listOf(57, 60, 64, 69, 67, 62).map(::note)
        val (key, _) = Analysis.key(roomGroove(120.0, 30.0, aMinor), rate)
        assertTrue("got $key", Keys.works(12 + 9, key)) // A minor, or one that works with it
    }

    @Test fun aRecordPlayedFastMovesItsKey() {
        // A minor played about one step fast (+5.9%) sounds like B♭ minor.
        val aMinor = listOf(57, 60, 64, 69, 67, 62).map(::note)
        val (key, _) = Analysis.key(roomGroove(120.0, 30.0, aMinor, speed = 1.059), rate)
        assertEquals(12 + 10, key)
        val (bpm, _) = Analysis.tempo(roomGroove(120.0, 30.0, aMinor, speed = 1.059), rate)
        assertEquals(127.08, bpm, 0.1) // which is why Listen asks for the fader at 0%
    }

    @Test fun noiseWithNoBeatIsMarkedUnsure() {
        val rnd = Random(9)
        val noise = FloatArray(rate * 20) { ((rnd.nextDouble() - 0.5) * 0.1).toFloat() }
        val (_, sure) = Analysis.tempo(noise, rate)
        assertTrue("sure $sure", sure < 0.3)
    }

    @Test fun speedTrickKeyCheck() {
        // A 45 played at 33 drops about 5.2 steps: C major lands near G major (5 steps down), which works with C.
        val factor = Speed.S33.rpm / Speed.S45.rpm
        assertEquals(Keys.Fit.WORKS, Keys.fit(0, 0.0, 0, 0.0, factor * 1.012)) // +1.2% brings it onto the step
        assertEquals(Keys.Fit.CLASHES, Keys.fit(0, 0.0, 2, 0.0, factor * 1.012)) // D major lands on A major: clashes with C
    }
}

/** After the first real Listen (11 Dec): Electric Relaxation came back 196.50 against 98.2 tapped. */
class HipHopTest {
    private val rate = 48_000

    /** A laid-back hip-hop beat: kick on 1 and the "and" of 2, snare on 2 and 4, swung 16th hi-hats, phone mic in a room. */
    fun boomBap(bpm: Double, seconds: Double, seed: Int = 5): FloatArray {
        val n = (rate * seconds).toInt()
        val dry = DoubleArray(n)
        val rnd = Random(seed)
        val beat = 60.0 / bpm
        fun hit(at: Double, f: (Double) -> Double, len: Double) {
            val s = (at * rate).toInt()
            for (i in 0 until (len * rate).toInt()) if (s + i < n) dry[s + i] += f(i.toDouble() / rate)
        }
        var bar = 0.0
        while (bar < seconds) {
            val kick = { t: Double -> (sin(2 * PI * 55 * t) + 0.5 * sin(2 * PI * 150 * t)) * exp(-t * 14) }
            val snare = { t: Double -> ((rnd.nextDouble() - 0.5) * 1.2 + 0.4 * sin(2 * PI * 200 * t)) * exp(-t * 22) }
            val hat = { t: Double -> (rnd.nextDouble() - 0.5) * 0.7 * exp(-t * 70) }
            hit(bar, kick, 0.3); hit(bar + 1.5 * beat, kick, 0.3); hit(bar + 2.75 * beat, kick, 0.3)
            hit(bar + beat, snare, 0.2); hit(bar + 3 * beat, snare, 0.2)
            for (k in 0 until 16) {
                val swing = if (k % 2 == 1) 0.08 * beat else 0.0 // swung 16ths
                hit(bar + k * beat / 4 + swing, hat, 0.05)
            }
            bar += 4 * beat
        }
        val x = FloatArray(n)
        var hp = 0.0
        var prev = 0.0
        for (i in 0 until n) {
            hp = 0.98 * (hp + dry[i] - prev); prev = dry[i]
            x[i] = (hp * 0.05 + (rnd.nextDouble() - 0.5) * 0.004).toFloat()
        }
        return x
    }

    @Test fun hipHopIsntDoubled() {
        for (bpm in listOf(88.0, 93.5, 98.2)) {
            val (found, _) = Analysis.tempo(boomBap(bpm, 30.0), rate)
            assertTrue("$bpm → $found", abs(found - bpm) < 0.15)
        }
    }
}
