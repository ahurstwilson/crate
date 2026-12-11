package app.crate.feature.recorder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingTest {
    private fun sample() = Recording(source = Recording.MIXER, device = "Scarlett 2i2 4th Gen", startedAt = 1_765_480_000_000, lengthMs = 3_734_000).apply {
        entries += Entry(612_000, Entry.TRACK, artist = "Soul Band", title = "Get Down", record = "Get Down 12\"", position = "B1", instanceId = 7, bpm = 118.2)
        entries += Entry(0, Entry.TRACK, artist = "Boogie Crew", title = "Night Moves", record = "Night Moves", position = "A1", instanceId = 5)
        entries += Entry(300_000, Entry.MARKER, title = "2")
        entries += Entry(400_000, Entry.DROPOUT, title = "the sound device was unplugged or switched")
        entries += Entry(3_600_000, Entry.TYPED, title = "Someone – Something")
        entries += Entry(1_200_000, Entry.RECORD, artist = "Disco Ladies", title = "Disco LP", record = "Disco LP", instanceId = 9)
    }

    @Test fun times() {
        assertEquals("0:00", Tracklist.time(0))
        assertEquals("0:05", Tracklist.time(5_999))
        assertEquals("4:07", Tracklist.time(247_000))
        assertEquals("1:02:14", Tracklist.time(3_734_000))
        assertEquals("00:42:18", Tracklist.clock(2_538_000))
        assertEquals("0:00", Tracklist.time(-50))
    }

    @Test fun savesAndReadsBack() {
        val r = sample()
        val back = Recording.fromJson(JSONObject(r.toJson().toString()))
        assertEquals(r.source, back.source)
        assertEquals(r.device, back.device)
        assertEquals(r.lengthMs, back.lengthMs)
        assertEquals(6, back.entries.size)
        assertEquals(4, back.trackCount)
        // Saved in time order.
        assertEquals(listOf(0L, 300_000L, 400_000L, 612_000L, 1_200_000L, 3_600_000L), back.entries.map { it.atMs })
        assertEquals(118.2, back.entries[3].bpm, 1e-9)
        assertEquals("B1", back.entries[3].position)
    }

    @Test fun readsAnEmptyOrOldRecording() {
        val r = Recording.fromData("{}")
        assertEquals(Recording.MIXER, r.source)
        assertEquals(Recording.DONE, r.state)
        assertTrue(r.entries.isEmpty())
    }

    @Test fun describesEachKind() {
        val e = sample().sorted()
        assertEquals("Boogie Crew – Night Moves (Night Moves, A1)", e[0].describe())
        assertEquals("Marker: 2", e[1].describe())
        assertTrue(e[2].describe().startsWith("Sound dropped out"))
        assertEquals("Disco Ladies – Disco LP", e[4].describe())
        assertEquals("Someone – Something", e[5].describe())
    }

    @Test fun mixcloudTracklistHasMusicOnly() {
        val text = Tracklist.text("Saturday set", sample(), forMixcloud = true)
        val lines = text.lines().filter { it.isNotBlank() }
        assertEquals("Saturday set", lines[0])
        assertTrue(lines[1].contains("1:02:14"))
        assertEquals("0:00  Boogie Crew – Night Moves", lines[2])
        assertEquals("10:12  Soul Band – Get Down", lines[3])
        assertEquals("20:00  Disco Ladies – Disco LP", lines[4])
        assertEquals("1:00:00  Someone – Something", lines[5])
        assertEquals(6, lines.size)
        assertFalse(text.contains("Marker"))
        assertFalse(text.contains("dropped"))
    }

    @Test fun fullTracklistHasEverything() {
        val text = Tracklist.text("Saturday set", sample(), forMixcloud = false)
        assertTrue(text.contains("5:00  Marker: 2"))
        assertTrue(text.contains("6:40  Sound dropped out"))
        assertTrue(text.contains("(Get Down 12\", B1)"))
    }

    @Test fun nextTrackStaysOnTheSide() {
        val positions = listOf("A1", "A2", "B1", "B2")
        assertEquals("A2", Tracklist.nextOnSameSide(positions, "A1"))
        assertNull(Tracklist.nextOnSameSide(positions, "A2")) // turn it over: pick by hand
        assertEquals("B2", Tracklist.nextOnSameSide(positions, "B1"))
        assertNull(Tracklist.nextOnSameSide(positions, "B2"))
        assertNull(Tracklist.nextOnSameSide(positions, "C1"))
        assertEquals("2", Tracklist.nextOnSameSide(listOf("1", "2"), "1"))
    }

    @Test fun sizes() {
        assertEquals("1.2 GB", Tracklist.size(1_234_000_000))
        assertEquals("340 MB", Tracklist.size(340_000_000))
    }
}

class LevelAdviceTest {
    private fun at(db: Double) = Math.pow(10.0, db / 20).toFloat()

    @Test fun words() {
        assertTrue(levelAdvice(0f, false).startsWith("No sound"))
        assertTrue(levelAdvice(at(-40.0), false).startsWith("Hardly any sound")) // the 2i2 with no cable in, 11 Dec
        assertTrue(levelAdvice(at(-30.0), false).startsWith("Quiet"))
        assertTrue(levelAdvice(at(-18.0), false).startsWith("A bit quiet"))
        assertTrue(levelAdvice(at(-6.0), false).startsWith("Good level"))
        assertTrue(levelAdvice(at(-0.5), false).startsWith("Too loud"))
        assertTrue(levelAdvice(at(-6.0), true).startsWith("Too loud"))
        assertFalse(levelAdvice(at(-40.0), false, Recording.MIC).contains("2i2"))
        assertFalse(levelAdvice(at(-30.0), false, Recording.MIC).contains("gain"))
    }
}
