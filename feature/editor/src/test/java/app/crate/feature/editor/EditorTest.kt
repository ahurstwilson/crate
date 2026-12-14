package app.crate.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class EditorTest {
    private val rate = 22_050

    /**
     * A made-up track at 120 BPM with 1 s of silence first: 16 bars of part A (kick on the one,
     * hats, a chord), 8 bars of a quiet break (just a different chord), 16 bars of part A again.
     */
    private fun track(): FloatArray {
        val beat = rate / 2.0
        val lead = rate
        val bars = 40
        val x = FloatArray(lead + (bars * 4 * beat).toInt() + rate)
        val r = Random(1)
        for (bar in 0 until bars) {
            val breakBar = bar in 16 until 24
            val chord = if (breakBar) doubleArrayOf(293.7, 349.2, 440.0) else doubleArrayOf(261.6, 329.6, 392.0)
            for (b in 0 until 4) {
                val at = lead + ((bar * 4 + b) * beat).toInt()
                for (i in 0 until beat.toInt()) {
                    val t = i.toDouble() / rate
                    var v = chord.sumOf { sin(2 * PI * it * (at + i).toDouble() / rate) } * (if (breakBar) 0.04 else 0.08)
                    if (!breakBar) {
                        if (b == 0) v += 0.8 * sin(2 * PI * 55 * t) * exp(-t / 0.08)       // kick on the one
                        if (b == 2) v += 0.4 * sin(2 * PI * 60 * t) * exp(-t / 0.05)       // softer kick on three
                        v += (r.nextDouble() * 2 - 1) * 0.3 * exp(-t / 0.01)              // hat on every beat
                    }
                    x[at + i] += v.toFloat()
                }
            }
        }
        return x
    }

    @Test fun findsTheGridAndTheOne() {
        val x = track()
        val g = Structure.grid(x, rate)
        assertEquals(120.0, g.bpm, 0.2)
        // The first downbeat is at 1 s (within 15 ms).
        assertTrue("first beat ${g.firstBeat}", abs(g.firstBeat - rate) < rate * 0.015)
    }

    @Test fun findsTheSections() {
        val x = track()
        val e = Edit(sampleRate = rate, frames = x.size.toLong(), bpm = 120.0, firstBeat = rate.toLong())
        val s = Structure.sections(x, rate, e)
        val starts = s.map { (it.start / 4).toInt() }
        // The first section starts at the lead-in (bar −1, before the first downbeat) or bar 0.
        assertTrue("sections at bars $starts", starts[0] <= 0 && starts.containsAll(listOf(16, 24)) && starts.size <= 4)
        val brk = s.first { (it.start / 4).toInt() == 16 }
        assertEquals("Break", brk.name)
        // The two A parts get the same name.
        assertEquals(s.first().name, s.first { (it.start / 4).toInt() == 24 }.name)
    }

    @Test fun rendersBlocksInOrderOnTheGrid() {
        // A "track" where every sample is its own frame number, so we can see what's read from where.
        val e = Edit(sampleRate = 1000, frames = 100_000, bpm = 60.0, firstBeat = 500) // a beat is 1000 frames
        e.blocks += Block(4.0, 2.0, "x")
        e.blocks += Block(0.0, 1.0, "y")
        val r = EditRender(e, 1) { start, n -> FloatArray(n) { (start + it).toFloat() } }
        assertEquals(3000L, r.length)
        val out = r.render(0, 3000)
        // Block x: beat 4 is frame 4500.
        assertEquals(4500f, out[0], 0.01f)
        assertEquals(5500f, out[1000], 0.01f)
        // Block y after it, from beat 0 (frame 500), well clear of the 10 ms join.
        assertEquals(500f + 500f, out[2500], 0.01f)
        // At the join the two blend (half each side of it).
        val mid = out[2000]
        assertTrue(mid > 400f && mid < 6500f)
    }

    @Test fun crossfadeKeepsTheLevel() {
        val e = Edit(sampleRate = 1000, frames = 100_000, bpm = 60.0, firstBeat = 0)
        e.blocks += Block(0.0, 4.0, "a")
        e.blocks += Block(8.0, 4.0, "b", crossfadeBeats = 1.0)
        val r = EditRender(e, 1) { _, n -> FloatArray(n) { 1f } }
        val out = r.render(3000, 2000)
        // Equal-power: never drops much below full in the middle of the crossfade.
        assertTrue(out.all { it > 0.99f && it < 1.42f })
    }

    @Test fun editFilesKeepEverything() {
        val e = Edit(fromKind = Edit.RECORDING, fromName = "Saturday", bpm = 122.5, firstBeat = 1234, fadeOutBeats = 8.0)
        e.sections += Section(0.0, 64.0, "Intro")
        e.blocks += Block(0.0, 32.0, "Intro", 0.0)
        e.blocks += Block(64.0, 16.0, "Break", 4.0)
        val back = Edit.fromData(e.toJson().toString())
        assertEquals(e.toJson().toString(), back.toJson().toString())
        assertEquals(48.0, back.beats, 0.0)
        assertEquals(listOf(0.0, 32.0), back.starts())
    }
}
