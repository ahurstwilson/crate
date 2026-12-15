package app.crate.feature.sampler

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class SamplerTest {
    private val rate = 48_000

    /** Quiet hiss with drum-like hits (a noise burst plus a low thump) at [atMs]. */
    private fun hits(lengthMs: Int, atMs: List<Int>, loud: List<Float> = atMs.map { 0.8f }): FloatArray {
        val rnd = Random(7)
        val x = FloatArray(lengthMs * rate / 1000) { (rnd.nextFloat() - 0.5f) * 0.002f }
        for ((h, ms) in atMs.withIndex()) {
            val s = ms * rate / 1000
            for (i in 0 until rate / 5) {
                if (s + i >= x.size) break
                val t = i.toDouble() / rate
                x[s + i] += (loud[h] * ((rnd.nextFloat() - 0.5f) * exp(-t * 40) + 0.6 * sin(2 * PI * 80 * t) * exp(-t * 12))).toFloat()
            }
        }
        return x
    }

    @Test fun hitsAreFoundJustBeforeEachHit() {
        val at = listOf(100, 600, 1100, 1350, 1600, 2300, 2900)
        val x = hits(3500, at)
        val cuts = Slicer.hits(x, rate, 0.5f)
        assertEquals("cuts $cuts", at.size, cuts.size)
        for ((c, ms) in cuts.zip(at)) {
            val diffMs = (c - ms * rate / 1000) * 1000.0 / rate
            assertTrue("cut at ${c * 1000.0 / rate} ms for a hit at $ms ms", diffMs in -5.0..0.5)
        }
    }

    @Test fun hitsOverMusicBehindThem() {
        val at = listOf(200, 700, 1200, 1700, 2200)
        val x = hits(2800, at)
        // A steady chord underneath, about as loud as the hits.
        for (i in x.indices) {
            val t = i.toDouble() / rate
            x[i] += (0.15 * (sin(2 * PI * 220 * t) + sin(2 * PI * 277 * t) + sin(2 * PI * 330 * t))).toFloat()
        }
        val cuts = Slicer.hits(x, rate, 0.5f)
        // The chord starts at 0, so that's a cut too.
        assertEquals("cuts $cuts", at.size + 1, cuts.size)
        for ((c, ms) in cuts.drop(1).zip(at)) {
            val diffMs = (c - ms * rate / 1000) * 1000.0 / rate
            assertTrue("cut at ${c * 1000.0 / rate} ms for a hit at $ms ms", diffMs in -5.0..0.5)
        }
    }

    @Test fun sensitivityDecidesHowManyHits() {
        val at = listOf(100, 500, 900, 1300, 1700, 2100)
        val x = hits(2600, at, listOf(0.9f, 0.08f, 0.9f, 0.08f, 0.9f, 0.08f))
        val few = Slicer.hits(x, rate, 0.1f)
        val many = Slicer.hits(x, rate, 0.9f)
        assertEquals("few $few", 3, few.size)
        assertEquals("many $many", 6, many.size)
    }

    @Test fun soundAtTheVeryStartGetsACut() {
        val x = hits(1500, listOf(0, 700))
        val cuts = Slicer.hits(x, rate, 0.5f)
        assertEquals(0L, cuts.first())
        assertEquals(2, cuts.size)
    }

    @Test fun silenceIsOneSlice() {
        assertEquals(listOf(0L), Slicer.hits(FloatArray(rate), rate, 0.5f))
    }

    @Test fun neverMoreThanAskedFor() {
        val x = hits(10_000, (0 until 100).map { 50 + it * 95 })
        assertTrue(Slicer.hits(x, rate, 1f, 64).size <= 64)
        assertTrue(Slicer.hits(x, rate, 1f, 16).size <= 16)
    }

    @Test fun snapFindsAZeroCrossingNearby() {
        val x = FloatArray(rate) { sin(2 * PI * 100 * it / rate).toFloat() } // crosses zero every 240 samples
        val at = 1000L
        val s = Slicer.snap(x, at, rate)
        assertTrue("snapped to $s", abs(s - at) <= rate * 3 / 1000)
        assertTrue(abs(x[s.toInt()]) < 0.02f)
    }

    @Test fun equalPartsAreEqual() {
        val x = FloatArray(rate * 2) { sin(2 * PI * 440 * it / rate).toFloat() }
        val cuts = Slicer.equal(x, rate, 8)
        assertEquals(8, cuts.size)
        for ((i, c) in cuts.withIndex()) assertTrue(abs(c - x.size.toLong() * i / 8) <= rate * 3 / 1000)
    }

    @Test fun beatGridFromTheFirstBeat() {
        val x = FloatArray(rate * 4)
        val cuts = Slicer.beats(x, rate, 120.0, 1200, 1.0)
        assertEquals(1200L, cuts[0])
        assertEquals(1200L + rate / 2, cuts[1]) // silence: the quiet point is exactly on the grid
        assertEquals(8, cuts.size) // 4 s at 120 = 8 beats, the first starting 25 ms in
        assertEquals(16, Slicer.beats(x, rate, 120.0, 0, 0.5).size)
    }

    @Test fun bpmOfAShortLoopFromItsLength() {
        // 2.5 s: 4 beats at 96, or 2 at 48, or 8 at 192
        assertEquals(96.0, Slicer.guessBpm(FloatArray(rate * 5 / 2), rate), 0.01)
    }

    @Test fun bpmOfALongerBreakFromItsBeat() {
        val beat = 60_000 / 93.0
        val x = hits(16_000, (0 until 24).map { (it * beat).toInt() + 50 })
        assertEquals(93.0, Slicer.guessBpm(x, rate), 0.3)
    }

    @Test fun resamplingKeepsTheNoteAndLevel() {
        val from = 44_100
        val x = FloatArray(from) { (0.5 * sin(2 * PI * 1000 * it / from)).toFloat() }
        val y = Resample.channel(x, from, rate)
        assertEquals(rate.toDouble(), y.size.toDouble(), 2.0)
        // Middle part: the same 1 kHz tone at the same level.
        val mid = y.copyOfRange(rate / 4, rate * 3 / 4)
        val peak = mid.maxOf { abs(it) }
        assertEquals(0.5, peak.toDouble(), 0.01)
        var crossings = 0
        for (i in 1 until mid.size) if (mid[i - 1] < 0 && mid[i] >= 0) crossings++
        assertEquals(500.0, crossings.toDouble(), 2.0) // 0.5 s of 1 kHz
    }

    @Test fun monoBecomesStereo() {
        val y = Resample.toStereo(floatArrayOf(0.1f, 0.2f, 0.3f), 1, rate, rate)
        assertTrue(y.contentEquals(floatArrayOf(0.1f, 0.1f, 0.2f, 0.2f, 0.3f, 0.3f)))
    }

    @Test fun kitSavesAndOpensTheSame() {
        val kit = Kit(frames = 96_000, cutBy = Kit.BEAT, bpm = 96.5, firstBeat = 1200, beatsPerSlice = 0.5,
            from = From(From.RECORDING, "Saturday set", "Saturday set", 754_000, 20_000, "Artist – Title"))
        kit.cuts.addAll(listOf(0L, 24_000L, 48_000L))
        kit.pads[1].apply { pitch = 2f; reverse = true; mode = PadSettings.LOOP; choke = 3; filter = -0.4f }
        val back = Kit.fromData(kit.toJson().toString())
        assertEquals(kit.toJson().toString(), back.toJson().toString())
        assertEquals(listOf(0L until 24_000L, 24_000L until 48_000L, 48_000L until 96_000L), back.slices())
        assertEquals(2f, back.pads[1].toParams()[0])
        assertEquals(Kit.PADS, back.pads.size)
    }

    @Test fun synthPadsSaveAndSuitTheirSound() {
        val kit = Kit(frames = 48_000)
        kit.cuts.add(0L)
        kit.pads[20].useSynth(PadSettings.PAD)
        kit.pads[20].apply { tone = -0.5f; character = 0.8f }
        assertEquals(PadSettings.HOLD, kit.pads[20].mode)
        assertTrue(kit.pads[20].attackMs > 100f) // a pad sound swells in
        val back = Kit.fromData(kit.toJson().toString())
        val p = back.pads[20]
        assertTrue(p.isSynth)
        assertEquals(PadSettings.PAD, p.synth)
        assertEquals(-0.5f, p.tone)
        assertEquals(0.8f, p.character)
        // The engine's order: synth, tone, character after the first nine.
        assertEquals(12, p.toParams().size)
        assertEquals(PadSettings.PAD.toFloat(), p.toParams()[9])
        assertFalse(back.pads[0].isSynth)
        // Back to its slice: a plain one-shot again.
        p.useSynth(0)
        assertFalse(p.isSynth)
        assertEquals(PadSettings.ONE_SHOT, p.mode)
    }

    @Test fun trimmedEndsShortenSlicesAndSurviveSaving() {
        val kit = Kit(frames = 96_000)
        kit.cuts.addAll(listOf(0L, 24_000L, 48_000L))
        kit.ends[24_000L] = 30_000L   // middle slice stops early
        kit.ends[48_000L] = 90_000L   // the last one cuts off the tail
        kit.ends[0L] = 50_000L        // past the next cut: ignored
        assertEquals(listOf(0L until 24_000L, 24_000L until 30_000L, 48_000L until 90_000L), kit.slices())
        val back = Kit.fromData(kit.toJson().toString())
        assertEquals(kit.slices(), back.slices())
        assertEquals(48_000L, back.untrimmedEnd(24_000L))
        // Moving a cut drops its trim (the trim belongs to the cut).
        back.cuts[1] = 25_000L
        assertEquals(25_000L until 48_000L, back.slices()[1])
    }

    @Test fun deadSpaceAtBothEndsIsFound() {
        // 1.5 s of near-silence, a second of music, 2 s of near-silence: a YouTube recording.
        val rnd = Random(3)
        val x = FloatArray(rate * 9 / 2) { (rnd.nextFloat() - 0.5f) * 0.0005f }
        for (i in rate * 3 / 2 until rate * 5 / 2) x[i] += (0.6 * sin(2 * PI * 220 * i / rate)).toFloat()
        val s = Slicer.sound(x, rate)
        assertTrue("starts at ${s.first}", s.first in (rate * 3 / 2 - rate / 100)..(rate * 3 / 2L))
        assertTrue("ends at ${s.last}", s.last in (rate * 5 / 2L)..(rate * 5 / 2L + rate / 10))
        val kit = Kit(frames = x.size.toLong(), trimStart = s.first, trimEnd = s.last + 1)
        kit.cuts.addAll(listOf(0L, s.first, rate * 2L, rate * 4L))
        // Cuts in the dead space aren't pads; the last slice stops where the sound does.
        assertEquals(listOf(s.first until rate * 2L, rate * 2L until s.last + 1), kit.slices())
        assertEquals(kit.slices(), Kit.fromData(kit.toJson().toString()).slices())
    }

    @Test fun pushGridMatchesTheBanks() {
        assertEquals(0 to 0, PushLayout.cell(0))        // A1 bottom left
        assertEquals(3 to 3, PushLayout.cell(15))       // A16
        assertEquals(0 to 4, PushLayout.cell(16))       // B1 bottom right block
        assertEquals(4 to 0, PushLayout.cell(32))       // C1 top left block
        assertEquals(7 to 7, PushLayout.cell(63))       // D16 top right
        for (p in 0 until 64) { val (r, c) = PushLayout.cell(p); assertEquals(p, PushLayout.pad(r, c)) }
        assertEquals("B3", Kit.padName(18))
    }
}

class PartBTest {
    @Test fun scaleStepsAreInKey() {
        assertEquals(listOf(0, 2, 4, 5, 7, 9, 11, 12), (0..7).map { Notes.semitones(it, minor = false) })
        assertEquals(listOf(0, 2, 3, 5, 7, 8, 10, 12), (0..7).map { Notes.semitones(it, minor = true) })
        assertEquals(-1, Notes.semitones(-1, minor = false)) // the step below the root
        assertEquals(-12, Notes.semitones(-7, minor = true))
    }

    @Test fun pushRowsGoUpAFourthAndThePhoneRunsInOrder() {
        assertEquals(3, Notes.degree(1, 0, rowStep = 3))
        assertEquals(15, Notes.degree(3, 3, rowStep = 4)) // the phone's top-right pad: 16th step
        assertEquals(7, Notes.degree(0, 0, rowStep = 3, octave = 1))
        assertTrue(Notes.isRoot(7) && Notes.isRoot(-7) && !Notes.isRoot(3))
    }

    @Test fun chordsStayInKey() {
        // Triad on the root of a major key: 0, 4, 7. On step 2 (the third): a minor chord.
        assertEquals(listOf(0, 4, 7), Notes.chord(0).map { Notes.semitones(it, false) })
        assertEquals(listOf(4, 7, 11), Notes.chord(2).map { Notes.semitones(it, false) })
    }

    @Test fun followingARecordMovesTheSliceTheShortWay() {
        assertEquals(0, Notes.shift(5, -1))      // no record chosen: as recorded
        assertEquals(2, Notes.shift(0, 2))       // C to D: up 2
        assertEquals(-1, Notes.shift(0, 11))     // C to B: down 1, not up 11
        assertEquals(-3, Notes.shift(12 + 9, 6)) // minor A to major F#: down 3
        assertTrue(Notes.minor(0, 12 + 4))       // the record's minor wins
        assertEquals(2 + 3, Notes.pitch(2, 0, 12 + 2)) // C slice, D minor record, 3rd step: up 2 then a minor third
    }

    @Test fun soundsAreSortedByKind() {
        val cases = mapOf(
            "Drums/Kicks/Kick 01.wav" to Categories.KICK,
            "BD_Hard.wav" to Categories.KICK,
            "Snares/snr_tight.wav" to Categories.SNARE,
            "Hats/OH_02.wav" to Categories.OPEN_HAT,
            "Open Hat 3.wav" to Categories.OPEN_HAT,
            "Hats/hh_closed_1.wav" to Categories.HAT,
            "CH 05.wav" to Categories.HAT,
            "Clap - Big.wav" to Categories.CLAP,
            "Percussion/Conga Hi.wav" to Categories.PERC,
            "808 Long C.wav" to Categories.BASS,
            "Bass Drum 2.wav" to Categories.KICK,
            "Vox/Yeah.wav" to Categories.VOCAL,
            "Keys/Rhodes Chord Am.wav" to Categories.KEYS,
            "FX/Riser 8 bars.wav" to Categories.FX,
            "Crash 1.wav" to Categories.CYMBAL,
            "Tom Low.wav" to Categories.TOM,
            "Stuff/Abdul 1.wav" to Categories.OTHER, // "bd" inside a word isn't a kick
        )
        for ((path, kind) in cases) assertEquals(path, kind, Categories.of(path))
    }

    @Test fun loopsAndBpmFromNames() {
        assertEquals(92.0, Categories.bpm("Loops/Funk Drums 92 BPM.wav"), 0.0)
        assertEquals(120.0, Categories.bpm("drums_120bpm_full.wav"), 0.0)
        assertEquals(0.0, Categories.bpm("Kick 808.wav"), 0.0)
        assertTrue(Categories.isLoop("Drum Loops/Break 1.wav", 4.0))
        assertTrue(Categories.isLoop("Funk 95bpm.wav", 5.0))
        assertTrue(!Categories.isLoop("Kick 95bpm.wav", 0.4))
    }

    @Test fun drumRackLayout() {
        fun s(p: String) = Sound(p, Categories.of(p), loop = false, seconds = 0.5)
        val sounds = listOf(s("Kick 1.wav"), s("Kick 2.wav"), s("Snare 1.wav"), s("Closed Hat.wav"), s("Clap.wav"),
            s("Crash.wav"), Sound("Loops/Beat 90bpm.wav", Categories.KICK, loop = true, seconds = 4.0), s("Rhodes Chord.wav"))
        val pads = DrumRack.layout(sounds)
        assertEquals("Kick 1", pads[0]?.name)
        assertEquals("Snare 1", pads[1]?.name)
        assertEquals("Closed Hat", pads[2]?.name)
        assertEquals(null, pads[3])           // no open hat: its pad stays empty, so the rack is the same in every kit
        assertEquals("Clap", pads[4]?.name)
        assertEquals("Crash", pads[12]?.name)
        assertEquals("Kick 2", pads[14]?.name)
        assertTrue(pads.none { it?.loop == true }) // loops aren't drum hits
        assertTrue(pads.none { it?.category == Categories.KEYS })
        assertEquals(15, pads.size)
    }

    @Test fun joinedSoundsGetASliceEach() {
        val a = FloatArray(4800 * 2) { 0.5f } // 0.1 s
        val b = FloatArray(9600 * 2) { -0.5f } // 0.2 s
        val r = KitJoin.join(listOf(a, null, b))
        assertEquals(3, r.cuts.size)
        val kit = Kit(frames = r.stereo.size / 2L)
        kit.cuts.addAll(r.cuts); kit.ends.putAll(r.ends)
        val slices = kit.slices()
        assertEquals(4800L, slices[0].last - slices[0].first + 1)
        assertEquals(9600L, slices[2].last - slices[2].first + 1)
        assertEquals(-0.5f, r.stereo[(slices[2].first * 2).toInt()], 0f)
        assertEquals(0f, r.stereo[((slices[0].last + 1) * 2).toInt()], 0f) // the gap is silent
    }

    @Test fun joiningTooMuchShortensEverySoundEqually() {
        val long = FloatArray(Kit.RATE * 10 * 2) { 0.1f } // 10 s each
        val r = KitJoin.join(List(20) { long }, maxSeconds = 120)
        assertTrue(r.stereo.size / 2 <= Kit.RATE * 120)
        assertEquals(20, r.shortened)
    }

    @Test fun packSavesAndOpens() {
        val p = Pack("Free Funk Kit", source = "funk.zip")
        p.sounds.add(Sound("Kicks/K1.wav", Categories.KICK, false, 0.4))
        p.documents.add("License.txt")
        val back = Pack.fromJson(p.toJson())
        assertEquals(p.toJson().toString(), back.toJson().toString())
    }

    @Test fun kitRemembersTheRecordItFollows() {
        val k = Kit(matchKey = 21, matchName = "Someone – Something")
        val back = Kit.fromData(k.toJson().toString())
        assertEquals(21, back.matchKey)
        assertEquals("Someone – Something", back.matchName)
        // Older kits, saved before note mode, follow nothing.
        assertEquals(-1, Kit.fromData("{}").matchKey)
    }

    @Test fun starterDrumsMakeAFullKit() {
        val all = StarterDrums.all()
        for ((name, x) in all) {
            val peak = x.maxOf { kotlin.math.abs(it) }
            assertTrue("$name peak $peak", peak in 0.8f..0.9f)
            assertTrue("$name ends quietly", kotlin.math.abs(x.last()) < 0.01f)
            assertTrue("$name not empty", x.size > Kit.RATE / 20)
        }
        val sounds = all.map { (name, x) -> Sound(name, Categories.of(name), false, x.size / Kit.RATE.toDouble()) }
        assertEquals(Categories.KICK, Categories.of("Kick 2 deep.wav"))
        assertEquals(Categories.HAT, Categories.of("Closed hat 1.wav"))
        assertEquals(Categories.OPEN_HAT, Categories.of("Open hat.wav"))
        assertEquals(Categories.SHAKER, Categories.of("Shaker.wav"))
        assertEquals(Categories.CYMBAL, Categories.of("Ride.wav"))
        assertEquals(Categories.PERC, Categories.of("Cowbell.wav"))
        // Every place in bank A's drum layout is filled.
        val rack = DrumRack.layout(sounds)
        assertTrue(rack.size >= 16)
        assertTrue(rack.take(16).all { it != null })
        assertEquals("Kick 1 punchy", rack[0]!!.name)
        assertEquals("Open hat", rack[3]!!.name)
    }
}
