package app.crate.feature.records

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.concurrent.thread

/**
 * Looks a track up online for a suggested BPM (and sometimes a key):
 *  - Deezer: free, no account; has BPMs for some tracks, no keys.
 *  - GetSongBPM: free key from getsongbpm.com; BPM and key. They ask for a link back, which is in Records.
 * These describe the track as released, which may not be your pressing or mix, so results are
 * marked "looked up" until you confirm them by tapping or listening.
 */
object OnlineLookup {
    private const val TAG = "CrateRecords"
    const val GETSONGBPM_SITE = "https://getsongbpm.com"

    data class Found(val source: String, val artist: String, val title: String, val bpm: Double, val key: Int)

    private var lastDeezer = 0L
    private var lastGetSong = 0L

    /** Everything found for one track. Network work: call off the main thread. */
    fun lookup(artist: String, title: String, getSongKey: String?): List<Found> {
        val out = ArrayList<Found>()
        runCatching { deezer(artist, title)?.let(out::add) }
            .onFailure { Log.w(TAG, "Deezer lookup failed: ${it.message}") }
        if (!getSongKey.isNullOrBlank()) runCatching { getSong(artist, title, getSongKey)?.let(out::add) }
            .onFailure { Log.w(TAG, "GetSongBPM lookup failed: ${it.message}") }
        return out
    }

    private fun deezer(artist: String, title: String): Found? {
        for (t in titleTries(title)) {
            val q = URLEncoder.encode("artist:\"$artist\" track:\"$t\"", "UTF-8")
            val results = get("https://api.deezer.com/search?limit=8&q=$q", deezer = true).optJSONArray("data").objects()
            val hit = results.firstOrNull { sameArtist(artist, it.optJSONObject("artist")?.optString("name")) && sameTitle(title, it.optString("title")) }
                ?: continue
            val track = get("https://api.deezer.com/track/${hit.optLong("id")}", deezer = true)
            val bpm = track.optDouble("bpm", 0.0)
            if (bpm > 0) return Found("Deezer", hit.optJSONObject("artist")?.optString("name") ?: artist, hit.optString("title"), bpm, -1)
        }
        return null
    }

    private fun getSong(artist: String, title: String, apiKey: String): Found? {
        for (t in titleTries(title)) {
            val lookup = URLEncoder.encode("song:$t artist:$artist", "UTF-8")
            val json = get("https://api.getsong.co/search/?api_key=${URLEncoder.encode(apiKey, "UTF-8")}&type=both&lookup=$lookup", deezer = false)
            val results = json.optJSONArray("search").objects() // "search" is an object holding "error" when nothing matched
            val hit = results.firstOrNull { sameArtist(artist, it.optJSONObject("artist")?.optString("name")) && sameTitle(title, it.optString("title")) }
                ?: continue
            val bpm = hit.optString("tempo").toDoubleOrNull() ?: 0.0
            val key = Keys.parse(hit.optString("key_of"))
            if (bpm > 0 || key >= 0) return Found("GetSongBPM", hit.optJSONObject("artist")?.optString("name") ?: artist, hit.optString("title"), bpm, key)
        }
        return null
    }

    /** The title as it is, then without bracketed bits like "(12" Version)". */
    private fun titleTries(title: String): List<String> {
        val plain = title.replace(Regex("\\s*[(\\[].*?[)\\]]"), "").trim()
        return listOf(title, plain).filter { it.isNotBlank() }.distinct()
    }

    fun normal(s: String?): String =
        (s ?: "").lowercase().replace(Regex("[(\\[].*?[)\\]]"), " ").replace("&", " and ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ").replace(Regex("^the "), "").trim()

    fun sameArtist(a: String, b: String?): Boolean {
        val x = normal(a)
        val y = normal(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x == y || x.contains(y) || y.contains(x))
    }

    fun sameTitle(a: String, b: String?): Boolean {
        val x = normal(a)
        val y = normal(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x == y || x.startsWith(y) || y.startsWith(x))
    }

    private fun get(url: String, deezer: Boolean): JSONObject {
        synchronized(this) {
            val gap = if (deezer) 250L else 1000L
            val last = if (deezer) lastDeezer else lastGetSong
            val wait = gap - (System.currentTimeMillis() - last)
            if (wait > 0) Thread.sleep(wait)
            if (deezer) lastDeezer = System.currentTimeMillis() else lastGetSong = System.currentTimeMillis()
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", "CrateRecords/0.1")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            if (code == 401 || code == 403) throw IOException(if (deezer) "Deezer refused the request" else "GetSongBPM didn't accept the key")
            if (code !in 200..299) throw IOException("error $code")
            val json = JSONObject(conn.inputStream.use { it.readBytes().decodeToString() })
            json.optJSONObject("error")?.let { throw IOException(it.optString("message", "error")) }
            return json
        } finally {
            conn.disconnect()
        }
    }
}

/** Looks up every track without a BPM, in the background (with the import's notification). */
object BulkLookup {
    private const val TAG = "CrateRecords"
    private val main = Handler(Looper.getMainLooper())

    @Volatile var running = false
        private set
    @Volatile private var stopAsked = false
    var status = ""
        private set
    var done = 0
        private set
    var total = 0
        private set

    fun stop() { stopAsked = true }

    fun start(context: Context) {
        if (running || DiscogsImport.running) return
        val c = RecordsRepo.collection ?: return
        val apiKey = TokenVault(context, TokenVault.GETSONGBPM).read()
        val todo = c.records.flatMap { r ->
            r.tracks.withIndex().filter { (_, t) -> t.bpm <= 0 && t.bpmFrom != "lookup" }.map { (i, t) ->
                Triple(r.instanceId, i, (t.artist.ifBlank { r.artist }) to t.title)
            }
        }
        running = true
        stopAsked = false
        done = 0
        total = todo.size
        status = "Looking up $total tracks without a BPM…"
        RecordsRepo.changed()
        runCatching { context.startForegroundService(android.content.Intent(context, ImportService::class.java)) }
        thread(name = "bpm-lookup") {
            var found = 0
            try { for ((instanceId, index, names) in todo) {
                if (stopAsked) break
                val results = OnlineLookup.lookup(names.first, names.second, apiKey)
                val bpm = results.firstOrNull { it.bpm > 0 }?.bpm
                val key = results.firstOrNull { it.key >= 0 }?.key
                if (bpm != null || key != null) {
                    found++
                    RecordsRepo.onMain {
                        val t = RecordsRepo.collection?.record(instanceId)?.tracks?.getOrNull(index)
                        if (t != null && t.bpm <= 0 && bpm != null) {
                            t.bpm = Math.round(bpm * 10) / 10.0
                            t.bpmTaps = 0
                            t.bpmSource = "lookup"
                            t.bpmAt = System.currentTimeMillis()
                        }
                        if (t != null && key != null && t.keySource != "listen") {
                            t.key = key
                            t.keySure = 0.3
                            t.keySource = "lookup"
                        }
                        RecordsRepo.save()
                    }
                }
                done++
                main.post { status = "Looking up BPMs online: $done of $total, $found found"; RecordsRepo.changed() }
                if (done % 25 == 0) RecordsRepo.onMain { RecordsRepo.saveNow() }
            } } catch (e: Exception) {
                Log.e(TAG, "Bulk lookup stopped", e)
            }
            Log.i(TAG, "Bulk lookup: $found found of $done")
            main.post {
                running = false
                status = (if (stopAsked) "Lookup stopped" else "Lookup done") + ": found $found of $done tracks. Looked-up BPMs are marked until you confirm them."
                RecordsRepo.saveNow()
                RecordsRepo.changed()
            }
        }
    }
}
