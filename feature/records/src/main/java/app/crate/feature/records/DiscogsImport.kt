package app.crate.feature.records

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlin.concurrent.thread

/**
 * Brings the Discogs collection in. Runs in the background while the app is open, so you can
 * move between screens. If it's stopped (app closed), the next import carries on where it left
 * off: records that already have their tracklist are skipped.
 */
object DiscogsImport {
    private const val TAG = "CrateRecords"
    private val main = Handler(Looper.getMainLooper())

    @Volatile var running = false
        private set
    @Volatile private var stopAsked = false

    /** What's happening, in plain words, for the screen. */
    var status: String = ""
        private set
    var done: Int = 0
        private set
    var total: Int = 0
        private set

    /** True when the last import ended early, so the screen offers "Carry on". */
    val canCarryOn: Boolean get() = !running && status.startsWith("Import ")

    fun stop() { stopAsked = true }

    /** Starts the import (main thread, after the collection is loaded). [refreshAll] re-reads every tracklist. */
    fun start(context: Context, refreshAll: Boolean = false) {
        if (running || BulkLookup.running) return
        val token = TokenVault(context).read()
        if (token == null) {
            update("No Discogs token saved yet.")
            return
        }
        running = true
        stopAsked = false
        done = 0
        total = 0
        update("Connecting to Discogs…")
        // Keeps the import online while the phone is locked or Crate is in the background.
        runCatching { context.startForegroundService(android.content.Intent(context, ImportService::class.java)) }
            .onFailure { Log.w(TAG, "Couldn't start the import service: ${it.message}") }
        thread(name = "discogs-import") {
            val result = runCatching { run(DiscogsClient(token) { update(it) }, refreshAll) }
            result.exceptionOrNull()?.let { Log.e(TAG, "Discogs import stopped", it) }
            main.post {
                running = false
                status = result.fold(
                    onSuccess = { it },
                    onFailure = { e ->
                        val why = when (e) {
                            is DiscogsClient.DiscogsError -> e.message
                            is java.net.UnknownHostException -> "No internet connection."
                            is java.io.IOException -> "Connection problem: ${e.message}"
                            else -> e.message ?: e.toString()
                        }
                        if (e is DiscogsClient.DiscogsError && (e.code == 401 || e.code == 403)) "Token refused: $why"
                        else "Import stopped: $why Tap Carry on to pick up where it left off."
                    },
                )
                RecordsRepo.saveNow()
                RecordsRepo.changed()
            }
        }
    }

    private fun run(client: DiscogsClient, refreshAll: Boolean): String {
        val user = client.username()
        Log.i(TAG, "Discogs import started")

        // 1. The collection list, 100 records a page.
        val fresh = ArrayList<Record>()
        var page = 1
        var pages: Int
        do {
            if (stopAsked) return "Import paused. Tap Carry on to pick up where it left off."
            update("Reading your collection list, page $page…")
            val json = client.collectionPage(user, page)
            pages = json.optJSONObject("pagination")?.optInt("pages", 1) ?: 1
            json.optJSONArray("releases").objects().forEach { item ->
                runCatching { DiscogsParse.collectionItem(item) }
                    .onSuccess { fresh.add(it) }
                    .onFailure { Log.w(TAG, "Skipped a collection item: ${it.message}") }
            }
            page++
        } while (page <= pages)

        val needTracks: List<Pair<Long, Long>> = RecordsRepo.onMain {
            val c = RecordsRepo.collection ?: throw IllegalStateException("Records aren't loaded")
            c.discogsUser = user
            val freshIds = fresh.map { it.instanceId }.toSet()
            for (r in fresh) {
                val existing = c.record(r.instanceId)
                if (existing == null) c.records.add(r) else DiscogsParse.mergeRecord(existing, r)
            }
            // Gone from Discogs: keep, but mark, so BPMs aren't lost.
            c.records.filter { it.instanceId !in freshIds }.forEach { it.inDiscogs = false }
            c.lastImport = System.currentTimeMillis()
            RecordsRepo.save()
            c.records.filter { it.inDiscogs && (refreshAll || !it.tracklistLoaded) }.map { it.instanceId to it.releaseId }
        }
        Log.i(TAG, "Collection list: ${fresh.size} records, ${needTracks.size} need tracklists")

        // 2. Tracklists, one record at a time (about one a second, Discogs' limit).
        total = needTracks.size
        var failed = 0
        for ((instanceId, releaseId) in needTracks) {
            if (stopAsked) return "Import paused with $done of $total tracklists. Tap Carry on to pick up where it left off."
            val minutes = ((total - done) * 1.1 / 60).toInt()
            update("Fetching tracklists: $done of $total" + if (minutes >= 1) " (about $minutes min left)" else "")
            val tracks = runCatching { DiscogsParse.tracks(client.release(releaseId)) }
                .onFailure { e ->
                    if (e is DiscogsClient.DiscogsError && e.code == 401) throw e
                    if (e is java.io.IOException && e !is DiscogsClient.DiscogsError) throw e
                    failed++
                    Log.w(TAG, "No tracklist for release $releaseId: ${e.message}")
                }
                .getOrNull()
            if (tracks != null) RecordsRepo.onMain {
                RecordsRepo.collection?.record(instanceId)?.let { DiscogsParse.mergeTracks(it, tracks) }
                RecordsRepo.save()
            }
            done++
            if (done % 25 == 0) RecordsRepo.onMain { RecordsRepo.saveNow() } // so a stop loses little
        }
        val records = fresh.size
        return "Done: $records records from Discogs" + (if (failed > 0) ", $failed without a tracklist" else "") + "."
    }

    private fun update(text: String) {
        main.post {
            status = text
            RecordsRepo.changed()
        }
    }
}
