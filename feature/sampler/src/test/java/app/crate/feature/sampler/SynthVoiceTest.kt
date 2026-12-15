package app.crate.feature.sampler

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sqrt

/** The synth sounds as Studio plays them (SynthVoice, the same sums as the engine's synth.h). */
class SynthVoiceTest {
    private fun pad(kind: Int) = PadSettings().apply { useSynth(kind) }

    private fun hz(note: Double) = 440.0 * 2.0.pow((note - 69) / 12)

    private fun pitch(x: FloatArray, a: Int, n: Int, want: Double): Double {
        val lo = (48000 / (want * 1.08)).toInt()
        val hi = (48000 / (want / 1.08)).toInt() + 1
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
        return 48000 / (best + 0.5 * (y0 - y2) / (y0 - 2 * y1 + y2))
    }

    @Test fun tenSoundsWithNames() {
        assertEquals(10, PadSettings.SYNTHS.size)
        assertEquals((1..10).toList(), PadSettings.SYNTHS.map { it.first })
        assertEquals("808", PadSettings.synthName(PadSettings.S808))
        assertEquals("Slice", PadSettings.synthName(0))
    }

    @Test fun newSoundsSaveAndOpen() {
        for ((kind, _) in PadSettings.SYNTHS) {
            val p = pad(kind).apply { tone = -0.3f; character = 0.8f }
            val back = PadSettings.fromJson(JSONObject(p.toJson().toString()))
            assertEquals(kind, back.synth)
            assertEquals(-0.3f, back.tone, 1e-6f)
        }
        // A number from a newer version opens as the last known sound, not something odd.
        assertEquals(PadSettings.BELL, PadSettings.fromJson(JSONObject().put("synth", 99)).synth)
    }

    @Test fun everySoundInTune() {
        for ((kind, name) in PadSettings.SYNTHS) for (semis in listOf(-12, 0, 7, 12)) {
            val x = SynthVoice.render(pad(kind), semis.toFloat(), 48000)
            // Bass sounds an octave under its home note (its sub); the rest at it.
            val want = hz(SynthVoice.baseNote(kind) + semis - if (kind == PadSettings.BASS) 12.0 else 0.0)
            val got = pitch(x, 12000, 6000, want)
            assertEquals("$name at $semis", 0.0, 1200 * log2(got / want), 6.0)
        }
    }

    @Test fun safeLevelsAtEverySetting() {
        for ((kind, name) in PadSettings.SYNTHS) for (tone in listOf(-1f, 0f, 1f)) for (ch in listOf(0f, 1f)) for (semis in listOf(-12f, 0f, 24f)) {
            val p = pad(kind).apply { this.tone = tone; character = ch }
            val x = SynthVoice.render(p, semis, 24000)
            assertTrue("$name: bad numbers", x.all { it.isFinite() })
            val peak = SynthVoice.peak(x)
            assertTrue("$name too loud: $peak", peak < 0.5f)
            assertTrue("$name silent at tone $tone character $ch", peak > 0.02f)
        }
    }

    @Test fun toneChangesEverySound() {
        for ((kind, name) in PadSettings.SYNTHS) {
            val dark = SynthVoice.render(pad(kind).apply { tone = -1f }, 0f, 24000)
            val bright = SynthVoice.render(pad(kind).apply { tone = 1f }, 0f, 24000)
            var d = 0.0
            for (i in 0 until minOf(dark.size, bright.size)) d = maxOf(d, abs(dark[i] - bright[i]).toDouble())
            assertTrue("Tone does nothing on $name", d > 0.02)
        }
    }

    @Test fun letGoFadesOut() {
        // Organ held 0.5 s with a 100 ms release: 0.6 s in all.
        val p = pad(PadSettings.ORGAN).apply { releaseMs = 100f }
        val x = SynthVoice.render(p, 0f, 24000)
        assertEquals(24000.0 + 4800, x.size / 2.0, 2.0)
        assertTrue(abs(x[x.size - 2]) < 0.001f)
    }

    @Test fun bellAnd808DieAwayByThemselves() {
        for (kind in listOf(PadSettings.S808, PadSettings.BELL)) {
            val x = SynthVoice.render(pad(kind).apply { releaseMs = 20_000f }, 0f, 48000 * 30)
            assertTrue(x.size / 2 < 48000 * 20)
        }
    }

    @Test fun leadStaysCentred() {
        // A thin square must not lean to one side (that would be a thump at the start).
        val x = SynthVoice.render(pad(PadSettings.LEAD).apply { character = 1f }, 0f, 48000)
        var sum = 0.0
        for (i in 12000 until 48000) sum += x[i * 2]
        assertTrue(abs(sum / 36000) < 0.01)
    }
}
