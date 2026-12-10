package app.crate.feature.records

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

class AnalysisTest {
    private val rate = 48_000

    /** A made-up groove: kick on every beat, hi-hat on the off-beats, a held chord, some noise. */
    private fun groove(bpm: Double, seconds: Double, notes: List<Double>, seed: Int = 1): FloatArray {
        val n = (rate * seconds).toInt()
        val x = FloatArray(n)
        val rnd = Random(seed)
        val beat = 60.0 / bpm
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val inBeat = t % beat
            val kick = sin(2 * PI * 55 * inBeat) * exp(-inBeat * 18)
            val offT = (t + beat / 2) % beat
            val hat = (rnd.nextDouble() - 0.5) * exp(-offT * 60) * 0.5
            var chord = 0.0
            for (f in notes) chord += sin(2 * PI * f * t) * 0.12 + sin(2 * PI * 2 * f * t) * 0.04
            val noise = (rnd.nextDouble() - 0.5) * 0.05
            x[i] = (kick * 0.8 + hat + chord + noise).toFloat()
        }
        return x
    }

    private fun note(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

    @Test fun findsTheTempoClosely() {
        for (bpm in listOf(97.3, 123.4, 128.0)) {
            val (found, sure) = Analysis.tempo(groove(bpm, 30.0, emptyList()), rate)
            assertTrue("$bpm → $found", abs(found - bpm) < 0.05)
            assertTrue("sure $sure", sure > 0.3)
        }
    }

    @Test fun aFastTrackIsntHalved() {
        val (found, _) = Analysis.tempo(groove(172.0, 30.0, emptyList()), rate)
        assertTrue("got $found", abs(found - 172.0) < 0.1)
    }

    @Test fun findsAMinorKey() {
        // A minor: A, C, E, with G and D passing through.
        val notes = listOf(57, 60, 64, 69, 67, 62).map(::note)
        val (key, sure) = Analysis.key(groove(120.0, 20.0, notes), rate)
        assertEquals(12 + 9, key)
        assertTrue("sure $sure", sure > 0.1)
    }

    @Test fun findsAMajorKey() {
        // G major: G, B, D, with C and F# passing through.
        val notes = listOf(55, 59, 62, 67, 72, 66).map(::note)
        val (key, _) = Analysis.key(groove(120.0, 20.0, notes), rate)
        assertEquals(7, key)
    }

    @Test fun keysThatWorkTogether() {
        val c = 0; val am = 21; val g = 7; val f = 5; val em = 16; val fs = 6
        assertTrue(Keys.works(c, c))
        assertTrue(Keys.works(c, am)) // relative minor
        assertTrue(Keys.works(c, g)) // next door
        assertTrue(Keys.works(c, f))
        assertTrue(Keys.works(am, em))
        assertFalse(Keys.works(c, fs))
        assertFalse(Keys.works(c, em)) // next door but across rings
        assertFalse(Keys.works(-1, c))
    }

    @Test fun pitchChangesMoveTheKey() {
        // C against B, nudged up a semitone (+5.9%), lands on C: works.
        assertEquals(Keys.Fit.CLASHES, Keys.fit(0, 0.0, 11, 0.0))
        assertEquals(Keys.Fit.WORKS, Keys.fit(0, 0.0, 11, 5.95))
        assertEquals(Keys.Fit.BETWEEN, Keys.fit(0, 0.0, 0, 3.0)) // half a step out
        assertEquals(Keys.Fit.WORKS, Keys.fit(0, 0.0, 0, 1.0))
        assertEquals(Keys.Fit.UNKNOWN, Keys.fit(-1, 0.0, 0, 0.0))
    }

    @Test fun readsKeyNames() {
        assertEquals(21, Keys.parse("Am"))
        assertEquals(6, Keys.parse("F♯"))
        assertEquals(18, Keys.parse("F#m"))
        assertEquals(10, Keys.parse("B♭"))
        assertEquals(22, Keys.parse("Bb minor"))
        assertEquals(0, Keys.parse("C major"))
        assertEquals(-1, Keys.parse("?"))
    }
}
