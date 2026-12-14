package app.crate.feature.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

class LevelsTest {
    private val rate = 48_000

    private fun sine(seconds: Double, amp: Double, freq: Double = 997.0): FloatArray {
        val n = (seconds * rate).toInt()
        return FloatArray(n * 2) { i -> (amp * sin(2 * PI * freq * (i / 2) / rate)).toFloat() }
    }

    private fun measure(x: FloatArray): LoudnessMeter = LoudnessMeter(rate, 2).also { it.add(x, x.size) }

    @Test fun fullScaleToneIsAboutZero() {
        // The standard's own check: a 997 Hz tone at full scale in both channels reads about 0.
        val m = measure(sine(5.0, 1.0))
        assertEquals(0.0, m.integrated(0, m.blocks), 0.15)
        val q = measure(sine(5.0, 0.1))
        assertEquals(-20.0, q.integrated(0, q.blocks), 0.15)
    }

    @Test fun silenceIsLeftOut() {
        // A tone with a long gap: the gap doesn't make it read quieter.
        val x = sine(4.0, 0.1) + FloatArray(rate * 2 * 10) + sine(4.0, 0.1)
        val m = measure(x)
        assertEquals(-20.0, m.integrated(0, m.blocks), 0.3)
    }

    @Test fun evensOutAQuietRecord() {
        // Three "records" of 3 minutes: the middle one 6 dB quieter.
        val m = LoudnessMeter(rate, 2)
        for (amp in listOf(0.1, 0.05, 0.1)) repeat(180) { m.add(sine(1.0, amp, 440.0), rate * 2) }
        val plan = Leveller.plan(m.snapshot(), m.peakSnapshot(), listOf(180_000L to "B", 360_000L to "C"), 540_000)
        assertEquals(3, plan.parts.size)
        assertEquals(0.0, plan.parts[0].gainDb, 0.6)
        assertEquals(6.0, plan.parts[1].gainDb, 0.6)
        assertEquals(0.0, plan.parts[2].gainDb, 0.6)
        // The change happens gradually after B goes on.
        val mid = plan.gainDb(180_000 + Leveller.RAMP_MS / 2) - plan.makeUpDb
        assertEquals(3.0, mid, 0.5)
        // Brought towards streaming level, but peaks (−20 dB + make-up) stay within the limiter's room.
        assertTrue(plan.makeUpDb > 0)
        assertTrue(plan.after <= Leveller.TARGET + 0.5)
    }

    @Test fun limiterHoldsPeaksWithoutClicks() {
        val r = Random(1)
        val n = rate * 2
        val x = FloatArray(n * 2) { i ->
            val f = i / 2
            val burst = if (f in 1_000 until 1_300) 1.8 else 0.3
            ((r.nextDouble() * 2 - 1) * burst).toFloat()
        }
        val lim = Limiter(rate, 2)
        val y = x.copyOf()
        lim.run(y, y.size)
        val ceiling = 10.0.pow(Leveller.CEILING_DB / 20)
        assertTrue(y.all { abs(it) <= ceiling + 1e-6 })
        // Quiet parts well after the burst come through unchanged (delayed).
        val d = lim.delay
        val f = rate
        assertEquals(x[(f - d) * 2].toDouble(), y[f * 2].toDouble() / 1.0, 0.02)
        assertTrue(lim.deepestDb < -4)
    }

    @Test fun guideWords() {
        assertEquals("This record is about as loud as the last ✓", LevelGuide.vsLast(1.0))
        assertTrue(LevelGuide.vsLast(-3.2).contains("3 dB quieter") && LevelGuide.vsLast(-3.2).contains("up a fair bit").not())
        assertTrue(LevelGuide.vsLast(-3.2).contains("up a little"))
        assertTrue(LevelGuide.vsLast(7.0).contains("down a lot"))
        assertTrue(LevelGuide.remembered(-4.0, 2).startsWith("In your last 2 sets"))
        assertTrue(LevelGuide.now(-20.0).endsWith("good."))
    }

    @Test fun recordingKeepsItsLevels() {
        val r = Recording(Recording.MIXER)
        r.levelledFile = Levelling_LEVELLED
        r.levelledLoudness = -14.2
        r.levels += LevelPart(180_000, -26.0, 6.0, "Someone – Something")
        r.levelsInRecords = true
        val back = Recording.fromData(r.toJson().toString())
        assertEquals(Levelling_LEVELLED, back.levelledFile)
        assertEquals(6.0, back.levels[0].gainDb, 0.0)
        assertEquals("Someone – Something", back.levels[0].label)
        assertTrue(back.levelsInRecords)
        // Older recordings read fine.
        assertEquals("", Recording.fromData("{}").levelledFile)
    }

    private val Levelling_LEVELLED = "levelled.wav"
}
