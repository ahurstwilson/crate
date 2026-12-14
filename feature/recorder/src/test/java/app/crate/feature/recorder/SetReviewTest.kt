package app.crate.feature.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp
import kotlin.random.Random

class SetReviewTest {
    private val rate = 24_000

    /** A drum-ish click track at [bpm], starting at [startS], [seconds] long, in a buffer of [totalS]. */
    private fun clicks(x: FloatArray, bpm: Double, startS: Double, endS: Double, seed: Int, gain: Double = 0.5) {
        val r = Random(seed)
        var t = startS
        while (t < endS) {
            val at = (t * rate).toInt()
            for (k in 0 until rate / 50) {
                if (at + k >= x.size) break
                x[at + k] += ((r.nextDouble() * 2 - 1) * gain * exp(-k / (rate * 0.004))).toFloat()
            }
            t += 60.0 / bpm
        }
    }

    @Test fun findsTheBeatsComingApart() {
        // The incoming record runs 0.2% fast: it slips 1 ms a beat against the outgoing one.
        val x = FloatArray(rate * 45)
        clicks(x, 120.0, 0.0, 45.0, 1)
        clicks(x, 120.24, 0.0, 45.0, 2)
        val steps = SetReview.blend(x, rate, 120.0)
        assertTrue(steps.size > 10)
        // Together at the start, well apart by the end.
        assertTrue("start ${steps.first().apartMs}", steps.first().apartMs < SetReview.TOGETHER_MS)
        assertTrue("end ${steps.last().apartMs}", steps.last().apartMs > 40)
        val b = SetReview.Blend(0, steps, SetReview.relative(120.0, 120.24))
        assertTrue("drifted at ${b.driftedAt}", b.driftedAt in 8_000L..25_000L)
        assertTrue(SetReview.describe(b).contains("0.2% faster"))
        assertTrue(SetReview.describe(b).contains("−0.2% on the incoming deck"))
    }

    @Test fun matchedRecordsStayTogether() {
        val x = FloatArray(rate * 40)
        clicks(x, 122.0, 0.0, 40.0, 3)
        clicks(x, 122.0, 0.004, 40.0, 4)
        val steps = SetReview.blend(x, rate, 122.0)
        assertTrue(steps.isNotEmpty())
        assertTrue(steps.all { it.apartMs < SetReview.TOGETHER_MS })
        assertTrue(SetReview.describe(SetReview.Blend(0, steps, 0.0)).contains("stayed together"))
    }

    @Test fun tempoAndPitch() {
        val x = FloatArray(rate * 30)
        clicks(x, 123.0, 0.0, 30.0, 5)
        val (bpm, sure) = SetReview.tempo(x, rate)
        assertEquals(123.0, bpm, 0.1)
        assertTrue(sure > 0.3)
        assertEquals(0.02, SetReview.playedAt(122.4, 120.0)!!, 0.0005)
        // Heard at double time.
        assertEquals(0.0, SetReview.relative(90.0, 180.0)!!, 1e-9)
    }

    @Test fun spotsAnUnmarkedRecordChange() {
        val tempos = listOf(0L to 122.0, 30_000L to 122.1, 60_000L to 122.0, 90_000L to 117.5, 120_000L to 117.6, 150_000L to 117.5)
        assertEquals(listOf(90_000L), SetReview.unmarkedChanges(tempos))
        val picks = SetReview.suggestions(117.5, listOf("a" to 116.0, "b" to 130.0, "c" to 117.4, "d" to 58.5))
        assertEquals("c", picks[0].first)
        assertNotNull(picks.firstOrNull { it.first == "d" }) // half time counts
        assertTrue(picks.none { it.first == "b" })
    }

    @Test fun reviewIsKept() {
        val r = SetReview.Result("0:1:A1", listOf(SetReview.Measured(0, "A – B", 122.4, 0.8, 121.0)),
            listOf(SetReview.Blend(300_000, listOf(SetReview.Step(3000, 0.0), SetReview.Step(5000, 26.0)), 0.003),
                SetReview.Blend(600_000, emptyList(), null)),
            listOf(SetReview.Change(900_000, 122.0, 118.0)))
        val back = SetReview.Result.fromJson(org.json.JSONObject(r.toJson().toString()))
        assertEquals(r.toJson().toString(), back.toJson().toString())
        assertEquals(5000L, back.blends[0].driftedAt)
        assertEquals(null, back.blends[1].relative)
    }
}
