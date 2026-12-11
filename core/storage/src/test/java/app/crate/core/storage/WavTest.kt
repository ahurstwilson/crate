package app.crate.core.storage

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavTest {
    private fun temp() = File.createTempFile("crate", ".wav").apply { deleteOnExit() }

    private fun samples(n: Int) = FloatArray(n) { i -> (if (i % 2 == 0) 0.5f else -0.25f) }

    @Test fun writesAWavThatReadsBack() {
        val f = temp()
        GrowingWav(RandomAccessFile(f, "rw").channel, 48_000).use { w ->
            w.write(samples(48_000 * 2), 48_000 * 2)
            assertEquals(48_000L, w.frames)
        }
        val info = RandomAccessFile(f, "r").channel.use { Wav.read(it) }
        assertEquals(48_000, info.sampleRate)
        assertEquals(2, info.channels)
        assertEquals(24, info.bits)
        assertEquals(48_000L, info.frames)
        assertEquals(1.0, info.seconds, 1e-9)
        assertEquals(44L + 48_000 * 6, f.length())
        // First sample: 0.5 of full scale, little-endian 24-bit.
        val b = f.readBytes()
        val v = (b[44].toInt() and 0xFF) or ((b[45].toInt() and 0xFF) shl 8) or (b[46].toInt() shl 16)
        assertEquals((0.5f * 8_388_607f).toInt(), v)
    }

    @Test fun clipsInsteadOfWrappingAround() {
        val f = temp()
        GrowingWav(RandomAccessFile(f, "rw").channel, 48_000).use { it.write(floatArrayOf(1.7f, -3f), 2) }
        val b = f.readBytes()
        val l = (b[44].toInt() and 0xFF) or ((b[45].toInt() and 0xFF) shl 8) or (b[46].toInt() shl 16)
        val r = (b[47].toInt() and 0xFF) or ((b[48].toInt() and 0xFF) shl 8) or (b[49].toInt() shl 16)
        assertEquals(8_388_607, l)
        assertEquals(-8_388_607, r)
    }

    @Test fun repairsARecordingCutShort() {
        val f = temp()
        // Write 3 s, sync after 1 s, then "crash": the header still says 1 s, and half a frame is on the end.
        val raf = RandomAccessFile(f, "rw")
        val w = GrowingWav(raf.channel, 48_000)
        w.write(samples(96_000), 96_000)
        w.sync()
        w.write(samples(192_000), 192_000)
        raf.channel.write(ByteBuffer.wrap(byteArrayOf(1, 2, 3)))
        raf.channel.force(false)
        raf.close() // no close() on the writer: the header is stale

        val stale = RandomAccessFile(f, "r").channel.use { Wav.read(it) }
        assertEquals(48_000L, stale.frames) // a player trusting the header sees only the first second

        val repaired = RandomAccessFile(f, "rw").channel.use { Wav.repair(it) }
        assertEquals(144_000L, repaired.frames)
        assertEquals(44L + 144_000 * 6, f.length())
        val after = RandomAccessFile(f, "r").channel.use { Wav.read(it) }
        assertEquals(144_000L, after.frames)
        val riff = ByteBuffer.wrap(f.readBytes(), 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(36 + 144_000 * 6, riff)
    }

    @Test fun repairsAFileWithOnlyAHeader() {
        val f = temp()
        val raf = RandomAccessFile(f, "rw")
        GrowingWav(raf.channel, 48_000)
        raf.close()
        val info = RandomAccessFile(f, "rw").channel.use { Wav.repair(it) }
        assertEquals(0L, info.frames)
    }

    @Test fun sizeLimitIsAboutFourHours() {
        val hours = Wav.MAX_DATA_BYTES / (48_000.0 * 6) / 3600
        assertTrue(hours > 4.0 && hours < 4.2)
    }

    @Test fun upgradesAVersion1Project() {
        val v1 = JSONObject("""{"formatVersion":1,"id":"x","name":"Test project","createdAt":1,"savedAt":2,"saveCount":3,"appVersion":"0.1.6","audioFiles":[]}""")
        val up = ProjectFormat.upgrade(v1)
        assertEquals(ProjectFormat.CURRENT_VERSION, up.getInt("formatVersion"))
        val p = Project.fromJson(up)
        assertEquals("test", p.tool)
        assertEquals("{}", p.data)
        assertEquals("Test project", p.name)
        // And it saves and reads back the same.
        assertEquals(p, Project.fromJson(p.toJson()))
    }

    @Test fun keepsToolData() {
        val p = Project("id", "Set", 1, 2, 3, "0.1.30", listOf("recording.wav"), "recording", """{"tracks":[{"atMs":1000}]}""")
        val back = Project.fromJson(JSONObject(p.toJson().toString(2)))
        assertEquals("recording", back.tool)
        assertEquals(1000, JSONObject(back.data).getJSONArray("tracks").getJSONObject(0).getInt("atMs"))
    }
}
