package app.crate.feature.studio

import app.crate.feature.recorder.Mp3Writer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class PublishTest {
    private fun line(sec: Long, artist: String, song: String, record: String) = ShowTracklist.Line(sec * 1000, artist, song, record)
    private fun track(sec: Int, artist: String, song: String, record: String) = ShowTracklist.Track(sec, artist, song, record)

    @Test fun mp3IsTheRightSizeAndStartsWithAFrame() {
        val out = ByteArrayOutputStream()
        Mp3Writer(out, 48_000).use { mp3 ->
            val block = FloatArray(4800 * 2)
            var t = 0
            repeat(20) { // 2 seconds
                for (i in 0 until 4800) { val v = (0.5 * Math.sin(2 * Math.PI * 440 * (t + i) / 48_000.0)).toFloat(); block[2 * i] = v; block[2 * i + 1] = v }
                t += 4800
                mp3.write(block, 4800)
            }
        }
        val b = out.toByteArray()
        assertEquals(80_000.0, b.size.toDouble(), 4_000.0) // 320 kbps × 2 s
        assertEquals(0xFF, b[0].toInt() and 0xFF)
        assertEquals(0xE0, b[1].toInt() and 0xE0)
    }

    @Test fun tracklistFollowsTheRecordingsInTheShow() {
        val a = listOf(line(0, "A1", "One", "LP A"), line(120, "A2", "Two", "LP A"), line(300, "A3", "Three", "LP B"))
        val b = listOf(line(0, "B1", "Four", "LP C"), line(200, "B2", "Five", "LP D"))
        val tracks = ShowTracklist.build(listOf(
            ShowTracklist.Piece(0.0, 100_000, 400_000, a),
            ShowTracklist.Piece(292.0, 150_000, 500_000, b),
        ))
        assertEquals(listOf("A1 – One" to 0, "A2 – Two" to 20, "A3 – Three" to 200, "B1 – Four" to 292, "B2 – Five" to 342), tracks.map { it.text to it.atSec })
    }

    @Test fun aTrackStartingRightAtThePieceIsListedOnce() {
        val a = listOf(line(0, "A1", "One", "LP"), line(60, "A2", "Two", "LP"))
        val tracks = ShowTracklist.build(listOf(ShowTracklist.Piece(10.0, 60_000, 200_000, a)))
        assertEquals(listOf("A2 – Two" to 10), tracks.map { it.text to it.atSec })
    }

    @Test fun rulesCheck() {
        val ok = listOf(track(0, "X", "Song one", "LP 1"), track(100, "Y", "Song two", "LP 2"), track(200, "X", "Song three", "LP 1"))
        assertTrue(ShowTracklist.problems(ok, "Saturday show", "Funk and soul").isEmpty())
        val four = (0 until 4).map { track(it * 100 + (if (it % 2 == 0) 0 else 1), "X", "S$it song", "LP 1") }.flatMap { listOf(it, track(it.atSec + 50, "Z", "Other ${it.atSec}", "LP 9")) }
        assertTrue(ShowTracklist.problems(four, "Show", "").any { it.contains("4 tracks from \"LP 1\"") })
        val row = listOf(track(0, "X", "Aaaa", "LP 1"), track(100, "X", "Bbbb", "LP 1"), track(200, "X", "Cccc", "LP 1"))
        assertTrue(ShowTracklist.problems(row, "Show", "").any { it.contains("in a row") })
        assertTrue(ShowTracklist.problems(ok, "Song two special", "").any { it.contains("name has a song title") })
        assertTrue(ShowTracklist.problems(emptyList(), "Show", "").any { it.contains("No tracklist") })
    }

    @Test fun multipartLengthIsExact() {
        val m = Multipart("BOUNDARY")
        m.field("name", "My show ✓")
        val audio = ByteArray(100_000) { it.toByte() }
        m.file("mp3", "show.mp3", "audio/mpeg", audio.size.toLong()) { audio.inputStream() }
        val out = ByteArrayOutputStream()
        var last = 0L
        m.writeTo(out) { last = it }
        assertEquals(m.length, out.size().toLong())
        assertEquals(m.length, last)
        val text = String(out.toByteArray(), Charsets.ISO_8859_1)
        assertTrue(text.startsWith("--BOUNDARY\r\nContent-Disposition: form-data; name=\"name\"\r\n\r\n"))
        assertTrue(text.endsWith("--BOUNDARY--\r\n"))
    }

    @Test fun mixcloudFieldsArePrivateWithTheTracklist() {
        val d = PublishDetails("Saturday show", "Funk", "funk, soul, funk, disco, boogie, house, jazz")
        val f = Multipart.mixcloudFields(d, listOf(track(0, "X", "One", "LP"), track(95, "", "Two", "LP")))
        val map = f.toMap()
        assertEquals("1", map["unlisted"])
        assertEquals("Saturday show", map["name"])
        assertEquals("disco", map["tags-2-tag"])
        assertNull(map["tags-5-tag"]) // 5 at most, repeats left out
        assertEquals("95", map["sections-1-start_time"])
        assertEquals("Unknown", map["sections-1-artist"])
        assertTrue(f.none { it.first == "publish_date" })
    }

    @Test fun mixcloudAnswers() {
        assertEquals("https://www.mixcloud.com/me/saturday-show/", Multipart.mixcloudResult("""{"result":{"success":true,"key":"/me/saturday-show/","message":"Uploaded"}}""").first)
        val (url, why) = Multipart.mixcloudResult("""{"error":{"type":"OAuthException","message":"Invalid token"}}""")
        assertNull(url)
        assertTrue(why.contains("Invalid token"))
    }
}
