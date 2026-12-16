package app.crate.feature.studio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class PedalsTest {
    private val rate = Song.RATE

    /** A song with one track playing [sound] once from bar 1, through [pedals]. */
    private fun song(sound: FloatArray, bpm: Double = 120.0, vararg pedals: Pedal): Pair<Song, (String, Long, Int) -> FloatArray> {
        val s = Song(bpm = bpm)
        s.tracks += Track("T", clips = mutableListOf(Clip("a.wav", "a", rate, (sound.size / 2).toLong(), 0.0)), pedals = pedals.toList())
        val read = { _: String, start: Long, n: Int ->
            FloatArray(n * 2).also { o -> for (i in 0 until n) { val f = start + i; if (f >= 0 && f < sound.size / 2) { o[2 * i] = sound[(2 * f).toInt()]; o[2 * i + 1] = sound[(2 * f + 1).toInt()] } } }
        }
        return s to read
    }

    private fun renderAll(s: Song, read: (String, Long, Int) -> FloatArray, block: Int = 4096): FloatArray {
        val r = SongRender(s, read = read)
        val out = FloatArray((r.length * 2).toInt())
        var at = 0L
        while (at < r.length) {
            val n = minOf(block.toLong(), r.length - at).toInt()
            r.render(at, n).copyInto(out, (at * 2).toInt())
            at += n
        }
        return out
    }

    private fun sine(hz: Double, seconds: Double, amp: Float) = FloatArray((seconds * rate).toInt() * 2).also {
        for (i in 0 until it.size / 2) { val v = (amp * sin(2 * PI * hz * i / rate)).toFloat(); it[2 * i] = v; it[2 * i + 1] = v }
    }

    private fun click(seconds: Double) = FloatArray((seconds * rate).toInt() * 2).also {
        for (i in 0 until 240) { val v = (0.8 * sin(i * 0.3) * Math.exp(-i / 60.0)).toFloat(); it[2 * i] = v; it[2 * i + 1] = v }
    }

    private fun noise(seconds: Double, amp: Float, seed: Int = 1): FloatArray {
        var x = seed
        return FloatArray((seconds * rate).toInt() * 2) { x = x * 1103515245 + 12345; amp * ((x ushr 8) and 0xFFFF) / 32768f - amp }
    }

    private fun rms(x: FloatArray, from: Int = 0, to: Int = x.size / 2): Double {
        var s = 0.0
        for (i in from until to) s += x[2 * i] * x[2 * i].toDouble()
        return sqrt(s / (to - from))
    }

    private fun db(a: Double, b: Double) = 20 * log10(a / b)

    @Test fun pedalsSaveAndOpen() {
        val s = Song()
        s.tracks += Track("T", pedals = listOf(Pedal(PedalKind.ECHO, true, floatArrayOf(0.6f, 0.3f, 0.5f)), Pedal(PedalKind.REVERB, false)))
        val back = Song.fromData(s.toJson().toString())
        assertEquals(s.toJson().toString(), back.toJson().toString())
        assertEquals(listOf("echo", "reverb"), back.tracks[0].pedals.map { it.kind })
        assertFalse(back.tracks[0].pedals[1].on)
        assertEquals(0.6f, back.tracks[0].pedals[0].knobs[0], 1e-6f)
    }

    @Test fun olderSongsOpenWithNoPedals() {
        val old = """{"formatVersion":1,"bpm":100,"tracks":[{"name":"T","volume":1,"pan":0,"clips":[]}]}"""
        val s = Song.fromData(old)
        assertTrue(s.tracks[0].pedals.isEmpty())
        assertFalse(s.toJson().toString().contains("pedals")) // a song with no pedals is saved as before
    }

    @Test fun anUnknownPedalIsLeftOut() {
        val t = Track.fromJson(JSONObject("""{"name":"T","pedals":[{"kind":"flanger9000"},{"kind":"drive","knobs":[2,-1]}]}"""))
        assertEquals(listOf("drive"), t.pedals.map { it.kind })
        assertEquals(1f, t.pedals[0].knobs[0], 0f) // knobs kept to 0..1
        assertEquals(0f, t.pedals[0].knobs[1], 0f)
    }

    @Test fun aPedalSwitchedOffChangesNothing() {
        val x = noise(1.0, 0.3f)
        val (plain, read) = song(x)
        val (off, _) = song(x, 120.0, *PedalKind.ALL.map { Pedal(it.id, on = false) }.toTypedArray())
        val a = renderAll(plain, read)
        val b = renderAll(off, read)
        for (i in a.indices) assertEquals(a[i], b[i], 1e-6f)
    }

    @Test fun echoRepeatsOnTheBeat() {
        // 120 BPM: a beat is 24000 frames. Time 1 beat, Repeats half, Mix full.
        val (s, read) = song(click(0.1), 120.0, Pedal(PedalKind.ECHO, true, floatArrayOf(0.6f, 0.6f, 1f)))
        val out = renderAll(s, read)
        assertTrue("the song rings on for the echoes", out.size / 2 > 3 * 24000)
        fun peakNear(f: Int) = (maxOf(0, f - 200) until f + 600).maxOf { abs(out[2 * it]) }
        val first = peakNear(0); val one = peakNear(24000); val two = peakNear(48000)
        assertTrue("a repeat a beat later ($one)", one > 0.15f)
        assertTrue("the first repeat no louder than the sound ($first, $one)", one <= first * 1.05f)
        assertTrue("each repeat quieter ($one > $two)", one > two && two > 0.03f)
        // Nothing in between the repeats.
        assertTrue((5000 until 20000).all { abs(out[2 * it]) < 0.01f })
    }

    @Test fun echoTimeFollowsTheTempo() {
        val (s, read) = song(click(0.1), 90.0, Pedal(PedalKind.ECHO, true, floatArrayOf(0.2f, 0f, 1f))) // ½ beat at 90 BPM = 16000
        val out = renderAll(s, read)
        val loudest = (8000 until minOf(30000, out.size / 2)).maxByOrNull { abs(out[2 * it]) }!!
        assertTrue("repeat at $loudest", loudest in 15950..16300)
    }

    @Test fun reverbRingsOnAndDiesAway() {
        val (s, read) = song(click(0.1), 120.0, Pedal(PedalKind.REVERB, true, floatArrayOf(0.5f, 0.5f, 0.5f)))
        val out = renderAll(s, read)
        val early = rms(out, rate / 10, rate / 2)
        val late = rms(out, out.size / 2 - rate / 2, out.size / 2)
        assertTrue("it rings on ($early)", early > 0.002)
        assertTrue("and dies away ($late)", late < early / 30)
    }

    @Test fun driveKeepsTheLoudness() {
        val x = sine(220.0, 2.0, 0.3f)
        val dry = rms(x, rate, 2 * rate)
        for (d in listOf(0.2f, 0.6f, 1f)) {
            val (s, read) = song(x, 120.0, Pedal(PedalKind.DRIVE, true, floatArrayOf(d, 0.5f, 0.5f)))
            val out = renderAll(s, read)
            val change = db(rms(out, rate, 2 * rate), dry)
            assertTrue("drive $d changes the loudness by $change dB", abs(change) < 1.5)
        }
        // Level: −18 dB at the left end.
        val (s, read) = song(x, 120.0, Pedal(PedalKind.DRIVE, true, floatArrayOf(0.5f, 0.5f, 0f)))
        assertEquals(-18.0, db(rms(renderAll(s, read), rate, 2 * rate), dry), 1.5)
    }

    @Test fun driveAddsGrit() {
        // Grit is new, higher harmonics: a 220 Hz sine gains sound around 660 Hz.
        val x = sine(220.0, 1.0, 0.3f)
        val (s, read) = song(x, 120.0, Pedal(PedalKind.DRIVE, true, floatArrayOf(1f, 1f, 0.5f)))
        val out = renderAll(s, read)
        fun at(hz: Double, y: FloatArray): Double {
            var re = 0.0; var im = 0.0
            for (i in rate / 2 until rate) { re += y[2 * i] * Math.cos(2 * PI * hz * i / rate); im += y[2 * i] * sin(2 * PI * hz * i / rate) }
            return sqrt(re * re + im * im)
        }
        assertTrue(at(660.0, out) > 0.1 * at(220.0, out))
        assertTrue(at(660.0, x) < 0.001 * at(220.0, x))
    }

    @Test fun filterDarkerAndThinner() {
        val hi = sine(8000.0, 1.0, 0.3f)
        val lo = sine(100.0, 1.0, 0.3f)
        // Change in loudness, in dB, from the middle of the sound (away from its fades).
        fun through(x: FloatArray, f: Float): Double {
            val (s, read) = song(x, 120.0, Pedal(PedalKind.FILTER, true, floatArrayOf(f, 0f, 0f)))
            return db(rms(renderAll(s, read), rate / 2, rate * 9 / 10), rms(x, rate / 2, rate * 9 / 10))
        }
        assertTrue("darker takes away the top", through(hi, 0.1f) < -20)
        assertTrue("darker keeps the bottom", through(lo, 0.1f) > -2)
        assertTrue("thinner takes away the bottom", through(lo, 0.85f) < -20)
        assertTrue("thinner keeps the top", through(hi, 0.85f) > -2)
        assertEquals("the middle is off", 0.0, through(hi, 0.5f), 0.001)
    }

    @Test fun filterWobblesInTimeWithTheBeat() {
        // Darker with a full wobble: loudest and quietest once a beat (120 BPM: every 24000 frames).
        val x = noise(3.0, 0.3f)
        val (s, read) = song(x, 120.0, Pedal(PedalKind.FILTER, true, floatArrayOf(0.25f, 0.2f, 1f)))
        val out = renderAll(s, read)
        val win = 1200
        val levels = (0 until 3 * rate / win).map { rms(out, it * win, (it + 1) * win) }
        val beat = 24000 / win
        var same = 0.0; var half = 0.0
        for (i in 0 until levels.size - beat) { same += abs(levels[i] - levels[i + beat]); half += abs(levels[i] - levels[minOf(levels.size - 1, i + beat / 2)]) }
        assertTrue("a beat apart sounds alike ($same vs $half)", same < half / 3)
    }

    @Test fun loFiCrunches() {
        val x = sine(440.0, 0.5, 0.5f)
        val (s, read) = song(x, 120.0, Pedal(PedalKind.LOFI, true, floatArrayOf(1f, 0f, 1f)))
        val out = renderAll(s, read)
        // Four bits: every sample on a step of 1/8 (the track's volume is 1, in the middle).
        for (i in rate / 10 until rate / 4) assertEquals(0.0, (out[2 * i] * 8 - Math.round(out[2 * i] * 8.0)).toDouble(), 1e-4)
    }

    @Test fun everyPedalIsSafeAtEverySetting() {
        val x = noise(1.5, 0.9f)
        val values = floatArrayOf(0f, 0.5f, 1f)
        for (kind in PedalKind.ALL) for (a in values) for (b in values) for (c in values) {
            val fx = PedalFx(kind.id)
            val p = Pedal(kind.id, true, floatArrayOf(a, b, c))
            val buf = x.copyOf()
            var at = 0
            while (at < buf.size / 2) {
                val n = minOf(4096, buf.size / 2 - at)
                val block = buf.copyOfRange(at * 2, (at + n) * 2)
                fx.process(block, n, p, at.toLong(), 24000.0)
                block.copyInto(buf, at * 2)
                at += n
            }
            val peak = buf.maxOf { abs(it) }
            assertTrue("${kind.name} $a $b $c: peak $peak", peak.isFinite() && peak < 4f)
        }
    }

    @Test fun theSameInPiecesAsInOneGo() {
        val x = noise(1.0, 0.4f)
        val pedals = { arrayOf(Pedal(PedalKind.DRIVE), Pedal(PedalKind.FILTER, true, floatArrayOf(0.3f, 0.5f, 0.5f)), Pedal(PedalKind.ECHO), Pedal(PedalKind.REVERB), Pedal(PedalKind.LOFI)) }
        val (a, read) = song(x, 120.0, *pedals())
        val (b, _) = song(x, 120.0, *pedals())
        val one = renderAll(a, read, 4096)
        val bits = renderAll(b, read, 777)
        assertEquals(one.size, bits.size)
        for (i in one.indices) assertEquals("frame ${i / 2}", one[i], bits[i], 1e-5f)
    }

    @Test fun switchingOnFadesIn() {
        // Crunch on a sine (no grain): switched on part way, it fades from the plain sound to the
        // crunched one over 10 ms (480 frames), rather than jumping (a click).
        val x = sine(200.0, 1.0, 0.5f)
        val p = Pedal(PedalKind.LOFI, false, floatArrayOf(1f, 0f, 1f))
        val (s, read) = song(x, 120.0, p)
        val (allOn, _) = song(x, 120.0, Pedal(PedalKind.LOFI, true, floatArrayOf(1f, 0f, 1f)))
        val ref = renderAll(allOn, read)
        val r = SongRender(s, read = read)
        r.render(0, 10_000)
        p.on = true
        val b = r.render(10_000, 10_000)
        fun dry(i: Int) = x[2 * (10_000 + i)]
        fun on(i: Int) = ref[2 * (10_000 + i)]
        assertEquals(dry(0), b[0], 0.01f)
        for (i in 0 until 480) assertTrue("frame $i", abs(b[2 * i] - dry(i)) <= abs(on(i) - dry(i)) * (i + 1) / 480f + 1e-5f)
        for (i in 480 until 2000) assertEquals(on(i), b[2 * i], 1e-5f)
    }

    @Test fun theSongEndsAfterTheEchoesDie() {
        val (plain, _) = song(click(0.1))
        val (drive, _) = song(click(0.1), 120.0, Pedal(PedalKind.DRIVE))
        val (rev, _) = song(click(0.1), 120.0, Pedal(PedalKind.REVERB, true, floatArrayOf(1f, 0.5f, 0.5f)))
        val (revOff, _) = song(click(0.1), 120.0, Pedal(PedalKind.REVERB, false))
        val none: (String, Long, Int) -> FloatArray = { _, _, n -> FloatArray(n * 2) }
        val base = SongRender(plain, read = none).length
        assertEquals(base, SongRender(drive, read = none).length)
        assertEquals(base, SongRender(revOff, read = none).length)
        assertEquals(base + (6.5 * rate).toLong(), SongRender(rev, read = none).length)
    }
}
