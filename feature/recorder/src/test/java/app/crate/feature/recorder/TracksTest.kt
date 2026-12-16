package app.crate.feature.recorder

import app.crate.core.storage.GrowingWav
import app.crate.core.storage.Wav
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class TracksTest {
    private fun set() = Recording(source = Recording.MIXER, lengthMs = 900_000).apply {
        entries += Entry(5_000, Entry.TRACK, artist = "Boogie Crew", title = "Night Moves", record = "Night Moves", position = "A1", instanceId = 5)
        entries += Entry(200_000, Entry.MARKER, title = "1")
        entries += Entry(300_000, Entry.RECORD, artist = "Disco Ladies", title = "Disco LP", record = "Disco LP", instanceId = 9)
        entries += Entry(610_000, Entry.TYPED, title = "Someone – Something: Part 2")
    }

    @Test fun cutsComeFromTheTaps() {
        val p = TrackSplit.pieces(set(), 900_000)
        assertEquals(3, p.size) // the marker doesn't cut
        assertEquals(0L, p[0].startMs) // the first track takes everything before it (trimmed later)
        assertEquals(300_000L, p[0].endMs)
        assertEquals(300_000L, p[1].startMs)
        assertEquals(610_000L, p[2].startMs)
        assertEquals(900_000L, p[2].endMs)
        assertEquals(listOf(1, 2, 3), p.map { it.number })
    }

    @Test fun movedCutsAreKeptAndUsed() {
        val r = set()
        val disco = r.entries.first { it.kind == Entry.RECORD }
        disco.cutMs = -1_500
        val back = Recording.fromJson(JSONObject(r.toJson().toString()))
        val p = TrackSplit.pieces(back, 900_000)
        assertEquals(298_500L, p[1].startMs)
        assertEquals(298_500L, p[0].endMs) // the track before ends where the next starts
        // Lines never moved save exactly as before (no "cutMs").
        assertFalse(set().entries[0].toJson().has("cutMs"))
        assertEquals(-1_500L, back.entries.first { it.kind == Entry.RECORD }.cutMs)
    }

    @Test fun cutsCantPassEachOther() {
        val r = set()
        val disco = r.entries.first { it.kind == Entry.RECORD }
        val limits = TrackSplit.nudgeLimits(r, disco, 900_000)
        assertEquals(-298_000L, limits.first) // keeps 2 s of the first track
        assertEquals(308_000L, limits.last) // keeps 2 s before the next cut
        disco.cutMs = 400_000 // too far: the pieces still keep their order
        val p = TrackSplit.pieces(r, 900_000)
        assertTrue(p.zipWithNext().all { (a, b) -> a.startMs < b.startMs })
    }

    @Test fun namesForEachKindOfLine() {
        val e = set().sorted().filter { it.isMusic }
        assertEquals("Boogie Crew" to "Night Moves", TrackSplit.artistTitle(e[0]))
        assertEquals("Disco Ladies" to "Disco LP", TrackSplit.artistTitle(e[1]))
        assertEquals("Someone" to "Something: Part 2", TrackSplit.artistTitle(e[2]))
        assertEquals("" to "Just a title", TrackSplit.artistTitle(Entry(0, Entry.TYPED, title = "Just a title")))
        assertEquals("Someone – Something- Part 2", TrackSplit.baseName("Someone", "Something: Part 2"))
        assertEquals("AC-DC – Back In Black", TrackSplit.baseName("AC/DC", "Back In Black"))
        assertEquals(listOf("A – B", "C – D", "A – B (2)"), TrackSplit.unique(listOf("A – B", "C – D", "A – B")))
    }

    /** Loudness every 10 ms: [quietMs] of surface noise with a needle thump, then music, then quiet again. */
    private fun needleDrop(quietMs: Int, musicMs: Int, endQuietMs: Int): FloatArray {
        val out = ArrayList<Float>()
        repeat(quietMs / 10) { i -> out += if (i in 20..27) -20f else -62f } // a thump, then crackle-free noise
        repeat(musicMs / 10) { i -> out += if (i % 50 == 0) -45f else -16f } // music, with a quiet moment now and then
        repeat(endQuietMs / 10) { i -> out += if (i == 30) -25f else -63f } // the needle lifting
        return out.toFloatArray()
    }

    @Test fun trimsTheNeedleDropAndTheLift() {
        val (s, e) = TrackSplit.trim(needleDrop(3_000, 60_000, 4_000))
        assertTrue("start at the music, not the thump: $s", s in 295..300)
        assertTrue("end at the music's end: $e", e in 6_300..6_303)
    }

    @Test fun leavesACutInTheMiddleOfAMixAlone() {
        val db = FloatArray(30_000) { -14f + (it % 7) }
        assertEquals(0 to db.size, TrackSplit.trim(db))
    }

    @Test fun keepsAQuietIntro() {
        // A soft intro 25 dB under the rest is music, not quiet.
        val db = FloatArray(1_000) { -40f } + FloatArray(20_000) { -15f }
        assertEquals(0, TrackSplit.trim(db).first)
    }

    private fun tone(frames: Int, rate: Int, seed: Int) = FloatArray(frames * 2) { i ->
        val t = (i / 2).toDouble() / rate
        (0.4 * sin(2 * PI * (110 + seed * 7) * t + (i % 2)) + 0.05 * sin(2 * PI * 3000 * t)).toFloat()
    }

    /** A 24-bit WAV like the Recorder's: 1 s of silence, 6 s of music, 1 s of silence. */
    private fun recording(rate: Int = 48_000): File {
        val f = File.createTempFile("rec", ".wav")
        RandomAccessFile(f, "rw").use { raf ->
            GrowingWav(raf.channel, rate, 2).use { w ->
                w.write(FloatArray(rate * 2), rate * 2)
                val music = tone(rate * 6, rate, 1)
                w.write(music, music.size)
                w.write(FloatArray(rate * 2), rate * 2)
            }
        }
        return f
    }

    @Test fun aiffHasTheSoundUnchangedWithFadesAndTrims() {
        val rate = 48_000
        val src = recording(rate)
        val out = ByteArrayOutputStream()
        val tags = TrackTags("Boogie Crew", "Night Moves", "Night Moves", year = 1981, bpm = 118.2)
        val done = RandomAccessFile(src, "r").use { raf ->
            val info = Wav.read(raf.channel)
            TrackSplit.render(raf.channel, info, 0, info.frames, trimEnds = true, open = { n -> AiffWriter(out, rate, n, tags) })
        }
        // The silence either side is gone (to within a few ms).
        assertTrue("start ${done.trimmedStartMs}", abs(done.trimmedStartMs - 1_000) <= 30)
        assertTrue("end ${done.trimmedEndMs}", abs(done.trimmedEndMs - 1_000) <= 30)
        val b = ByteBuffer.wrap(out.toByteArray()).order(ByteOrder.BIG_ENDIAN)
        assertEquals("FORM", tag(b, 0)); assertEquals("AIFF", tag(b, 8))
        assertEquals(b.capacity() - 8, b.getInt(4))
        assertEquals("COMM", tag(b, 12))
        val frames = b.getInt(22)
        assertEquals(done.toFrame - done.fromFrame, frames.toLong())
        assertEquals(24, b.getShort(26).toInt())
        assertArrayEquals(AiffWriter.extended(48_000), ByteArray(10) { b.get(28 + it) })
        assertEquals("SSND", tag(b, 38))
        val data = 54
        fun sample(frame: Int, ch: Int): Int {
            val o = data + frame * 6 + ch * 3
            return (b.get(o).toInt() shl 16) or ((b.get(o + 1).toInt() and 0xFF) shl 8) or (b.get(o + 2).toInt() and 0xFF)
        }
        // Starts and ends at (almost) nothing: no click.
        assertTrue(abs(sample(0, 0)) < 8_388_607 * 0.01)
        assertTrue(abs(sample(frames - 1, 1)) < 8_388_607 * 0.01)
        // In the middle, exactly the recording's samples (nothing changed but the ends).
        val music = tone(rate * 6, rate, 1)
        val at = rate * 3 // 3 s into the music
        val inFile = (rate + at) - done.fromFrame.toInt()
        for (k in 0 until 100) assertEquals((music[2 * (at + k)] * 8_388_607f).toInt(), sample(inFile + k, 0)) // as the Recorder wrote it
        // The ID3 chunk at the end, with the details.
        val id3At = data + frames * 6
        assertEquals("ID3 ", tag(b, id3At))
        val id3 = String(out.toByteArray(), id3At + 8, out.size() - id3At - 8, Charsets.ISO_8859_1)
        assertTrue(id3.startsWith("ID3\u0003"))
        assertTrue(id3.contains("TPE1") && id3.contains("Boogie Crew") && id3.contains("TYER") && id3.contains("1981"))
        assertTrue(id3.contains("TBPM") && id3.contains("118"))
        src.delete()
    }

    @Test fun id3TagHoldsEverything() {
        val cover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(5000) { it.toByte() }
        val t = Id3.tag(TrackTags("Björk", "Jóga ✓", "Homogenic", "Björk", 1997, 79.6, "From my vinyl, side A1", cover))
        assertEquals("ID3", String(t, 0, 3, Charsets.US_ASCII))
        assertEquals(3, t[3].toInt())
        val size = (t[6].toInt() shl 21) or (t[7].toInt() shl 14) or (t[8].toInt() shl 7) or t[9].toInt()
        assertEquals(t.size - 10, size)
        // Walk the frames.
        val frames = HashMap<String, ByteArray>()
        var i = 10
        while (i + 10 <= t.size) {
            val id = String(t, i, 4, Charsets.US_ASCII)
            val len = ByteBuffer.wrap(t, i + 4, 4).int
            frames[id] = t.copyOfRange(i + 10, i + 10 + len)
            i += 10 + len
        }
        assertEquals(setOf("TPE1", "TIT2", "TALB", "TPE2", "TYER", "TBPM", "COMM", "APIC"), frames.keys)
        assertEquals("Björk", String(frames["TPE1"]!!, 1, frames["TPE1"]!!.size - 1, Charsets.ISO_8859_1))
        val title = frames["TIT2"]!!
        assertEquals(1, title[0].toInt()) // UTF-16 for the ✓
        assertEquals("Jóga ✓", String(title, 3, title.size - 3, Charsets.UTF_16LE))
        assertEquals("80", String(frames["TBPM"]!!, 1, 2, Charsets.ISO_8859_1))
        val apic = frames["APIC"]!!
        assertEquals("image/jpeg", String(apic, 1, 10, Charsets.US_ASCII))
        assertEquals(3, apic[12].toInt()) // front cover
        assertArrayEquals(cover, apic.copyOfRange(14, apic.size))
    }

    @Test fun flacHoldsTheSamplesAndDetails() {
        val rate = 48_000
        val frames = rate * 3 + 1234 // a short last block too
        val music = tone(frames, rate, 3)
        val f = File.createTempFile("track", ".flac")
        val tags = TrackTags("Boogie Crew", "Night Moves", "Night Moves", year = 1981, bpm = 118.2)
        RandomAccessFile(f, "rw").use { raf ->
            FlacWriter(raf.channel, rate, tags).use { w ->
                var at = 0
                while (at < frames) { val n = minOf(1000, frames - at); w.write(music.copyOfRange(at * 2, (at + n) * 2), n); at += n }
            }
        }
        val bytes = f.readBytes()
        assertEquals("fLaC", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals(0, bytes[4].toInt() and 0x7F) // STREAMINFO first
        val info = ByteBuffer.wrap(bytes, 8, 34).order(ByteOrder.BIG_ENDIAN)
        assertEquals(4096, info.getShort(8).toInt())
        val packed = ByteBuffer.wrap(bytes, 18, 8).order(ByteOrder.BIG_ENDIAN).long
        assertEquals(48_000L, packed ushr 44)
        assertEquals(1L, (packed ushr 41) and 7) // 2 channels
        assertEquals(23L, (packed ushr 36) and 31) // 24 bits
        assertEquals(frames.toLong(), packed and 0xFFFFFFFFFL)
        // The checksum is of exactly the samples we gave it.
        val md5 = MessageDigest.getInstance("MD5")
        for (v in music) { val s = Pcm.to24(v); md5.update(byteArrayOf(s.toByte(), (s shr 8).toByte(), (s shr 16).toByte())) }
        assertArrayEquals(md5.digest(), bytes.copyOfRange(26, 42))
        val text = String(bytes, 0, 2000, Charsets.UTF_8)
        assertTrue(text.contains("ARTIST=Boogie Crew") && text.contains("DATE=1981") && text.contains("BPM=118"))
        // Smaller than the same sound as AIFF.
        assertTrue("size ${bytes.size}", bytes.size < frames * 6 * 0.8)
        f.delete()
    }

    @Test fun mp3StartsWithItsTag() {
        val out = ByteArrayOutputStream()
        Mp3TrackWriter(out, 48_000, TrackTags("A", "B")).use { it.write(tone(48_000, 48_000, 2), 48_000) }
        val b = out.toByteArray()
        assertEquals("ID3", String(b, 0, 3, Charsets.US_ASCII))
        val size = (b[6].toInt() shl 21) or (b[7].toInt() shl 14) or (b[8].toInt() shl 7) or b[9].toInt()
        val first = 10 + size
        assertEquals(0xFF, b[first].toInt() and 0xFF) // an MP3 frame straight after the tag
        assertEquals(0xE0, b[first + 1].toInt() and 0xE0)
    }

    private fun tag(b: ByteBuffer, at: Int) = String(ByteArray(4) { b.get(at + it) }, Charsets.US_ASCII)
}
