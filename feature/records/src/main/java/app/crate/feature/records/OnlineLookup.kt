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

    private var lastDeezer = 0L
    private var lastGetSong = 0L

    /** Everything found for one track. Network work: call off the main thread. */
    fun lookup(artist: String, title: String, getSongKey: String?): List<Found> {
        val out = ArrayList<Found>()
        runCatching { deezer(artist, title)?.let { out.add(it) } }
            .onFailure { Log.w(TAG, "Deezer lookup failed: ${safe(it, getSongKey)}") }
        if (!getSongKey.isNullOrBlank()) runCatching { getSong(artist, title, getSongKey)?.let { out.add(it) } }
            .onFailure { Log.w(TAG, "GetSongBPM lookup failed: ${safe(it, getSongKey)}") }
        return out
    }

    /** An error message for the log, with the GetSongBPM key taken out (logs go into bug reports). */
    private fun safe(e: Throwable, key: String?): String {
        val m = "${e.javaClass.simpleName}: ${e.message}"
        return if (key.isNullOrBlank()) m else m.replace(key, "<key>").replace(URLEncoder.encode(key, "UTF-8"), "<key>")
    }

    private fun deezer(artist: String, title: String): Found? {
        for (t in LookupMatch.titleTries(title)) {
            val q = URLEncoder.encode("artist:\"$artist\" track:\"$t\"", "UTF-8")
            val hit = LookupMatch.deezerHit(get("https://api.deezer.com/search?limit=8&q=$q", deezer = true), artist, title) ?: continue
            val track = get("https://api.deezer.com/track/${hit.optLong("id")}", deezer = true)
            val bpm = track.optDouble("bpm", 0.0)
            if (bpm in 30.0..300.0) return Found("Deezer", hit.optJSONObject("artist")?.optString("name") ?: artist, hit.optString("title"), bpm, -1)
        }
        return null
    }

    private fun getSong(artist: String, title: String, apiKey: String): Found? {
        val key = URLEncoder.encode(apiKey, "UTF-8")
        for (t in LookupMatch.titleTries(title)) {
            val lookup = URLEncoder.encode("song:$t artist:$artist", "UTF-8")
            val hit = LookupMatch.getSongHit(get("https://api.getsong.co/search/?api_key=$key&type=both&lookup=$lookup", deezer = false), artist, title)
                ?: continue
            var found = LookupMatch.getSongFound(hit, artist)
            // If the search answer leaves out the tempo or key, ask for the song itself.
            if ((found.bpm <= 0 || found.key < 0) && hit.optString("id").isNotBlank()) {
                runCatching { get("https://api.getsong.co/song/?api_key=$key&id=${URLEncoder.encode(hit.optString("id"), "UTF-8")}", deezer = false) }
                    .getOrNull()?.optJSONObject("song")?.let { song ->
                        val more = LookupMatch.getSongFound(song, artist)
                        found = found.copy(bpm = found.bpm.takeIf { it > 0 } ?: more.bpm, key = found.key.takeIf { it >= 0 } ?: more.key)
                    }
            }
            if (found.bpm > 0 || found.key >= 0) return found
        }
        return null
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
            if (code == 404) return JSONObject() // nothing there: same as no match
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
                status = (if (stopAsked) "Lookup stopped" else "Lookup done") + ": found $found of $done tracks. Looked-up BPMs are marked until you confirm them." +
                    (if (apiKey != null) " Some BPM data from GetSongBPM.com." else "")
                RecordsRepo.saveNow()
                RecordsRepo.changed()
            }
        }
    }
}
