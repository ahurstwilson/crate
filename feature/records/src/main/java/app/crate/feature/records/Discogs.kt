package app.crate.feature.records

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Discogs, read only, with the user's personal access token. No server in between.
 * Discogs allows 60 requests a minute with a token; [get] keeps under that.
 */
class DiscogsClient(private val token: String, private val onWaiting: (String) -> Unit = {}) {
    class DiscogsError(message: String, val code: Int = 0) : IOException(message)

    private var lastRequest = 0L

    /** The Discogs user name that owns the token. */
    fun username(): String = get("/oauth/identity").getString("username")

    /** One page of the whole collection (folder 0 = "All"). */
    fun collectionPage(user: String, page: Int): JSONObject =
        get("/users/${URLEncoder.encode(user, "UTF-8")}/collection/folders/0/releases?per_page=100&page=$page&sort=added&sort_order=desc")

    fun release(releaseId: Long): JSONObject = get("/releases/$releaseId")

    private fun get(path: String): JSONObject {
        var attempt = 0
        var offline = 0
        while (true) {
            attempt++
            val wait = MIN_GAP_MS - (System.currentTimeMillis() - lastRequest)
            if (wait > 0) Thread.sleep(wait)
            lastRequest = System.currentTimeMillis()
            val conn = (URL(BASE + path).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Authorization", "Discogs token=$token")
                setRequestProperty("User-Agent", "CrateRecords/0.1")
                setRequestProperty("Accept", "application/json")
            }
            try {
                val code = try {
                    conn.responseCode
                } catch (e: IOException) {
                    // No connection (phone locked, Wi-Fi dropped, a tunnel…): wait and try again for up to 10 minutes.
                    offline++
                    if (offline > MAX_OFFLINE_TRIES) throw e
                    onWaiting("Waiting for the internet to come back…")
                    Thread.sleep(OFFLINE_WAIT_MS)
                    attempt = 0
                    continue
                }
                if (code == 429 && attempt < 6) {
                    Thread.sleep(30_000) // over the limit: wait for the minute to roll over
                    continue
                }
                if (code in 500..599 && attempt < 4) {
                    Thread.sleep(5_000L * attempt)
                    continue
                }
                if (code == 401 || code == 403) throw DiscogsError("Discogs didn't accept the token. Check it in Discogs settings and enter it again.", code)
                if (code == 404) throw DiscogsError("Discogs couldn't find $path", code)
                if (code !in 200..299) throw DiscogsError("Discogs answered with error $code", code)
                val remaining = conn.getHeaderField("X-Discogs-Ratelimit-Remaining")?.toIntOrNull()
                val body = try {
                    conn.inputStream.use { it.readBytes().decodeToString() }
                } catch (e: IOException) {
                    offline++ // cut off half way through: same as above
                    if (offline > MAX_OFFLINE_TRIES) throw e
                    onWaiting("Waiting for the internet to come back…")
                    Thread.sleep(OFFLINE_WAIT_MS)
                    continue
                }
                if (remaining != null && remaining < 3) Thread.sleep(15_000)
                return JSONObject(body)
            } finally {
                conn.disconnect()
            }
        }
    }

    private companion object {
        const val BASE = "https://api.discogs.com"
        const val MIN_GAP_MS = 1100L
        const val OFFLINE_WAIT_MS = 15_000L
        const val MAX_OFFLINE_TRIES = 40
    }
}

/** Turns Discogs JSON into Crate's records and tracks. Kept apart from the network so it can be tested. */
object DiscogsParse {
    /** One item from the collection list. Tracks come later from the release itself. */
    fun collectionItem(o: JSONObject): Record {
        val info = o.getJSONObject("basic_information")
        val formats = info.optJSONArray("formats").objects()
        val descriptions = formats.flatMap { f -> f.optJSONArray("descriptions").strings() }
        val label = info.optJSONArray("labels").objects().firstOrNull()
        return Record(
            instanceId = o.getLong("instance_id"),
            releaseId = o.optLong("id", info.optLong("id")),
            artist = artists(info),
            title = info.optString("title"),
            year = info.optInt("year"),
            label = label?.optString("name")?.let(::cleanName) ?: "",
            catNo = label?.optString("catno") ?: "",
            format = formats.joinToString("; ") { f ->
                (listOf(f.optString("name")) + f.optJSONArray("descriptions").strings()).filter { it.isNotBlank() }.joinToString(", ")
            },
            speed = speedFrom(descriptions),
            addedAt = o.optString("date_added"),
            coverUrl = coverFrom(info.optString("cover_image")),
        )
    }

    /** Discogs' cover address, leaving out its "no picture" placeholder. */
    fun coverFrom(url: String): String =
        url.trim().takeIf { it.startsWith("https://") && !it.contains("spacer.gif") } ?: ""

    /** The main picture of a release (its "primary" image, or the first), or "". */
    fun releaseCover(release: JSONObject): String {
        val images = release.optJSONArray("images").objects()
        val pick = images.firstOrNull { it.optString("type") == "primary" } ?: images.firstOrNull()
        return coverFrom(pick?.optString("uri") ?: "")
    }

    /** "33 ⅓ RPM" → 33, "45 RPM" → 45. Records listing both, or neither, get null. */
    fun speedFrom(descriptions: List<String>): Speed? {
        val has33 = descriptions.any { it.startsWith("33") }
        val has45 = descriptions.any { it.startsWith("45") }
        return when {
            has33 && !has45 -> Speed.S33
            has45 && !has33 -> Speed.S45
            else -> null
        }
    }

    /** Tracks from a release's tracklist, leaving out headings and expanding medleys' parts. */
    fun tracks(release: JSONObject): List<Track> {
        val out = ArrayList<Track>()
        for (t in release.optJSONArray("tracklist").objects()) {
            when (t.optString("type_", "track")) {
                "heading" -> Unit
                "index" -> {
                    val subs = t.optJSONArray("sub_tracks").objects()
                    if (subs.isEmpty()) out.add(track(t)) else subs.forEach { out.add(track(it)) }
                }
                else -> out.add(track(t))
            }
        }
        return out
    }

    private fun track(t: JSONObject) = Track(
        position = t.optString("position").trim(),
        title = t.optString("title"),
        artist = artists(t),
        duration = t.optString("duration"),
    )

    private fun artists(o: JSONObject): String {
        val list = o.optJSONArray("artists").objects()
        if (list.isEmpty()) return ""
        return buildString {
            list.forEachIndexed { i, a ->
                append(cleanName(a.optString("anv").ifBlank { a.optString("name") }))
                if (i < list.size - 1) {
                    val join = a.optString("join").trim()
                    append(if (join.isEmpty() || join == ",") ", " else " $join ")
                }
            }
        }
    }

    /** Discogs adds " (2)" to tell apart artists with the same name; drop it. */
    fun cleanName(name: String): String = name.replace(Regex("\\s\\(\\d+\\)$"), "").trim()

    /**
     * Puts a fresh tracklist on a record, keeping the user's BPMs and speeds.
     * Tracks are matched by position, then by title. Tracks with a BPM that no longer
     * match anything are kept at the end, so nothing the user tapped is ever lost.
     */
    fun mergeTracks(record: Record, fresh: List<Track>) {
        val old = record.tracks.toMutableList()
        for (t in fresh) {
            val same = old.firstOrNull { t.position.isNotBlank() && it.position.equals(t.position, ignoreCase = true) }
                ?: old.firstOrNull { it.title.equals(t.title, ignoreCase = true) }
            if (same != null) {
                old.remove(same)
                t.bpm = same.bpm
                t.bpmTaps = same.bpmTaps
                t.bpmAt = same.bpmAt
                t.speed = same.speed
                t.bpmSource = same.bpmSource
                t.key = same.key
                t.keySure = same.keySure
                t.keySource = same.keySource
            }
        }
        record.tracks.clear()
        record.tracks.addAll(fresh)
        record.tracks.addAll(old.filter { it.bpm > 0 })
        record.tracklistLoaded = true
    }

    /** Updates a record's Discogs details from a fresh copy, keeping the user's speed if they set one. */
    fun mergeRecord(existing: Record, fresh: Record) {
        existing.artist = fresh.artist
        existing.title = fresh.title
        existing.year = fresh.year
        existing.label = fresh.label
        existing.catNo = fresh.catNo
        existing.format = fresh.format
        existing.addedAt = fresh.addedAt
        if (fresh.coverUrl.isNotEmpty()) existing.coverUrl = fresh.coverUrl
        if (existing.speed == null) existing.speed = fresh.speed
        existing.inDiscogs = true
    }
}

private fun org.json.JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else List(length()) { optString(it) }
