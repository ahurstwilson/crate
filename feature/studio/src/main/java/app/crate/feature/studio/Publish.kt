package app.crate.feature.studio

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream

/**
 * A show's tracklist for Mixcloud, worked out from the recordings' own tracklists (Now playing),
 * and a check against Mixcloud's rules. Plain Kotlin, so it can be tested.
 */
object ShowTracklist {
    /** One line: [atSec] into the show. [record] is the album (for the rules), [artist] and [song] go to Mixcloud. */
    class Track(val atSec: Int, val artist: String, val song: String, val record: String) {
        val text: String get() = listOf(artist, song).filter { it.isNotBlank() }.joinToString(" – ")
    }

    /** A recording's tracklist line: [atMs] into the recording. */
    class Line(val atMs: Long, val artist: String, val song: String, val record: String)

    /** One music clip: it starts [showSec] into the show and plays the recording from [fromMs] to [toMs]. */
    class Piece(val showSec: Double, val fromMs: Long, val toMs: Long, val lines: List<Line>)

    fun build(pieces: List<Piece>): List<Track> {
        val out = ArrayList<Track>()
        for (p in pieces.sortedBy { it.showSec }) {
            val lines = p.lines.sortedBy { it.atMs }
            // What's playing as the piece starts, then each line that starts inside it.
            val first = lines.lastOrNull { it.atMs <= p.fromMs }
            val inside = lines.filter { it.atMs > p.fromMs && it.atMs < p.toMs - 5_000 }
            if (first != null && (inside.firstOrNull()?.atMs ?: Long.MAX_VALUE) - p.fromMs > 5_000) {
                out += Track(p.showSec.toInt(), first.artist, first.song, first.record)
            }
            for (l in inside) out += Track((p.showSec + (l.atMs - p.fromMs) / 1000.0).toInt(), l.artist, l.song, l.record)
        }
        // The same track twice in a row (a track cut in two) is listed once.
        return out.filterIndexed { i, t -> i == 0 || out[i - 1].text != t.text || out[i - 1].record != t.record }
    }

    /**
     * Mixcloud's rules (its music licences): no more than 3 tracks from one album, no more than 2 of
     * them in a row; no song titles in the show's name or description. Each problem in plain words.
     */
    fun problems(tracks: List<Track>, name: String, description: String): List<String> {
        val list = ArrayList<String>()
        for ((record, n) in tracks.filter { it.record.isNotBlank() }.groupingBy { it.record.trim().lowercase() }.eachCount()) {
            if (n > 3) list += "$n tracks from \"${tracks.first { it.record.trim().lowercase() == record }.record}\": Mixcloud allows 3 from one album."
        }
        var run = 1
        for (i in 1 until tracks.size) {
            val same = tracks[i].record.isNotBlank() && tracks[i].record.trim().equals(tracks[i - 1].record.trim(), true)
            run = if (same) run + 1 else 1
            if (run == 3) list += "3 tracks in a row from \"${tracks[i].record}\" (from ${time(tracks[i - 2].atSec)}): Mixcloud allows 2 in a row."
        }
        val words = (name + "\n" + description).lowercase()
        for (t in tracks.distinctBy { it.song.lowercase() }) {
            val s = t.song.trim().lowercase()
            if (s.length >= 4 && words.contains(s)) list += "The ${if (name.lowercase().contains(s)) "name" else "description"} has a song title in it (\"${t.song}\"): Mixcloud doesn't allow that."
        }
        if (tracks.isEmpty()) list += "No tracklist: none of the recordings in the show has Now playing lines where the show uses them. Mixcloud needs one for music shows."
        return list
    }

    fun time(sec: Int): String = if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60) else "%d:%02d".format(sec / 60, sec % 60)
}

/** What goes on the show's Mixcloud page, kept between visits. */
class PublishDetails(
    var name: String = "",
    var description: String = "",
    var tags: String = "",
    var picture: String = "",
    /** The last upload's Mixcloud address, if any. */
    var uploaded: String = "",
) {
    fun tagList(): List<String> = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(5)

    fun toJson(): JSONObject = JSONObject().put("name", name).put("description", description).put("tags", tags)
        .put("picture", picture).put("uploaded", uploaded)

    companion object {
        fun fromJson(o: JSONObject) = PublishDetails(o.optString("name"), o.optString("description"), o.optString("tags"),
            o.optString("picture"), o.optString("uploaded"))
    }
}

/**
 * A multipart/form-data body, sent as a stream (a show's MP3 is too big to hold in memory), with
 * its length known beforehand so it can go up in one fixed-length request. Plain Kotlin, so it can be tested.
 */
class Multipart(private val boundary: String = "CrateBoundary" + java.util.UUID.randomUUID().toString().replace("-", "")) {
    private class Part(val head: ByteArray, val length: Long, val body: () -> InputStream)
    private val parts = ArrayList<Part>()

    val contentType: String get() = "multipart/form-data; boundary=$boundary"

    fun field(name: String, value: String) {
        val bytes = value.toByteArray()
        parts += Part("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n".toByteArray(), bytes.size.toLong()) { bytes.inputStream() }
    }

    fun file(name: String, fileName: String, type: String, length: Long, open: () -> InputStream) {
        val safe = fileName.replace("\"", "'").replace("\r", " ").replace("\n", " ")
        parts += Part("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"; filename=\"$safe\"\r\nContent-Type: $type\r\n\r\n".toByteArray(), length, open)
    }

    private val end get() = "--$boundary--\r\n".toByteArray()

    val length: Long get() = parts.sumOf { it.head.size + it.length + 2 } + end.size

    /** Writes the body; [progress] gets the bytes sent so far. */
    fun writeTo(out: OutputStream, progress: (Long) -> Unit = {}) {
        var sent = 0L
        val buf = ByteArray(64 * 1024)
        for (p in parts) {
            out.write(p.head); sent += p.head.size
            var left = p.length
            p.body().use { input ->
                while (left > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n < 0) throw java.io.IOException("A file ended early")
                    out.write(buf, 0, n); left -= n; sent += n
                    progress(sent)
                }
            }
            out.write("\r\n".toByteArray()); sent += 2
        }
        out.write(end); sent += end.size
        progress(sent)
    }

    companion object {
        /** The fields Mixcloud's upload takes, for a show. Private (unlisted): you make it public on Mixcloud. */
        fun mixcloudFields(details: PublishDetails, tracks: List<ShowTracklist.Track>): List<Pair<String, String>> {
            val f = ArrayList<Pair<String, String>>()
            f += "name" to details.name.trim()
            if (details.description.isNotBlank()) f += "description" to details.description.trim().take(1000)
            details.tagList().forEachIndexed { i, t -> f += "tags-$i-tag" to t }
            tracks.forEachIndexed { i, t ->
                f += "sections-$i-artist" to t.artist.ifBlank { "Unknown" }
                f += "sections-$i-song" to t.song.ifBlank { t.record.ifBlank { "Unknown" } }
                f += "sections-$i-start_time" to t.atSec.toString()
            }
            f += "unlisted" to "1"
            return f
        }

        /** The show's address from Mixcloud's answer, or null with the reason. */
        fun mixcloudResult(body: String): Pair<String?, String> = runCatching {
            val o = JSONObject(body)
            o.optJSONObject("result")?.let { r ->
                if (r.optBoolean("success")) {
                    val key = r.optString("key")
                    return@runCatching (if (key.isNotEmpty()) "https://www.mixcloud.com$key" else "https://www.mixcloud.com/upload/") to "Uploaded."
                }
                return@runCatching null to r.optString("message", "Mixcloud said no.")
            }
            val e = o.optJSONObject("error")
            val details = o.optJSONObject("details")?.let { d -> d.keys().asSequence().joinToString("; ") { k -> "$k: " + (d.opt(k) as? JSONArray)?.let { a -> (0 until a.length()).joinToString(" ") { a.optString(it) } } } }
            null to listOfNotNull(e?.optString("message"), details).joinToString(" ").ifBlank { body.take(300) }
        }.getOrElse { null to body.take(300) }
    }
}
