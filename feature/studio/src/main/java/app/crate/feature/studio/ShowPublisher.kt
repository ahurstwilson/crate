package app.crate.feature.studio

import app.crate.feature.recorder.Mp3Writer
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import app.crate.core.storage.SafeFiles
import app.crate.core.storage.StorageFolder
import app.crate.feature.editor.SourceReader
import app.crate.feature.records.TokenVault
import app.crate.feature.recorder.Entry
import app.crate.feature.recorder.Leveller
import app.crate.feature.recorder.Limiter
import app.crate.feature.recorder.LoudnessMeter
import app.crate.feature.recorder.RecordingStore
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.pow

/**
 * Getting a show onto Mixcloud: its tracklist (from the recordings' Now playing lines), an MP3
 * brought to streaming loudness, and the upload with your own Mixcloud token. All calls touch
 * storage or the network: make them off the main thread.
 */
class ShowPublisher(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("show-publish", Context.MODE_PRIVATE)
    val token = TokenVault(app, TOKEN)

    fun details(folder: String, showName: String): PublishDetails =
        prefs.getString(folder, null)?.let { runCatching { PublishDetails.fromJson(JSONObject(it)) }.getOrNull() }
            ?: PublishDetails(name = showName)

    fun saveDetails(folder: String, d: PublishDetails) = prefs.edit().putString(folder, d.toJson().toString()).apply()

    /** The show's tracklist: each music clip's part of its recording's Now playing lines. */
    fun tracklist(song: Song): List<ShowTracklist.Track> {
        val recs = RecordingStore(app)
        val cache = HashMap<String, RecordingStore.Item?>()
        val pieces = ShowPlan.musicTrack(song)?.clips.orEmpty().filter { !it.off && SongStore.isRecording(it.file) }.mapNotNull { c ->
            val folder = c.file.removePrefix(SongStore.REC).substringBefore('/')
            val rec = cache.getOrPut(folder) { runCatching { recs.open(folder) }.getOrNull() } ?: return@mapNotNull null
            val rate = c.sampleRate.coerceAtLeast(1)
            val lines = rec.recording.sorted().filter { it.isMusic }.map { e ->
                val (artist, songName) = when (e.kind) {
                    Entry.TRACK -> e.artist to e.title
                    Entry.RECORD -> e.artist to e.record.ifBlank { e.title }
                    else -> e.title.split(" – ", " - ", limit = 2).let { if (it.size == 2) it[0].trim() to it[1].trim() else "" to e.title }
                }
                ShowTracklist.Line(e.atMs, artist, songName, e.record)
            }
            ShowTracklist.Piece(ShowPlan.seconds(song, c.at), c.startFrame * 1000 / rate, (c.startFrame + c.frames) * 1000 / rate, lines)
        }
        return ShowTracklist.build(pieces)
    }

    /**
     * Writes the show as an MP3 (320 kbps) in Exports/, brought to streaming loudness (−14, as
     * the Recorder's Even out levels does), its loudest moments held down gently. Two passes: one
     * to measure, one to write. Returns the file and how much it was turned up or down.
     */
    fun makeMp3(item: SongStore.Item, song: Song, progress: (Int) -> Unit, cancelled: () -> Boolean): Pair<DocumentFile, Double> {
        val root = StorageFolder(app).root() ?: throw IOException("No folder chosen")
        val exports = SafeFiles.folder(root, "Exports")
        val name = SafeFiles.safeName(item.name) + ".mp3"
        val readers = HashMap<String, SourceReader>()
        val store = SongStore(app)
        try {
            store.readers(item, song, readers)
            val read = { f: String, a: Long, n: Int -> readers[f]?.read(a, n) ?: FloatArray(n * 2) }
            // 1. Measure.
            val meter = LoudnessMeter(Song.RATE, 2)
            val first = SongRender(song, read = read)
            if (first.length <= 0) throw IOException("The show is empty: add some recordings first")
            var at = 0L
            while (at < first.length) {
                if (cancelled()) throw IOException("Stopped")
                val n = minOf(Song.RATE.toLong(), first.length - at).toInt()
                meter.add(first.render(at, n), n * 2)
                at += n
                progress((at * 30 / first.length).toInt())
            }
            val plan = Leveller.plan(meter.snapshot(), meter.peakSnapshot(), emptyList(), first.length * 1000 / Song.RATE)
            val gain = 10.0.pow(plan.makeUpDb / 20).toFloat()
            // 2. Write, under a temporary name until it's complete.
            val tmpName = "$name.part"
            exports.findFile(tmpName)?.delete()
            val tmp = exports.createFile("application/octet-stream", tmpName) ?: throw IOException("Couldn't create Exports/$tmpName")
            val limiter = Limiter(Song.RATE, 2)
            val render = SongRender(song, read = read)
            try {
                app.contentResolver.openOutputStream(tmp.uri, "w")!!.use { os ->
                    Mp3Writer(BufferedOutputStream(os, 1 shl 16), Song.RATE).use { mp3 ->
                        at = 0
                        val total = render.length + limiter.delay
                        while (at < total) {
                            if (cancelled()) throw IOException("Stopped")
                            val n = minOf(Song.RATE.toLong(), total - at).toInt()
                            val buf = if (at < render.length) render.render(at, minOf(n.toLong(), render.length - at).toInt()).let { b ->
                                if (b.size < n * 2) b.copyOf(n * 2) else b } else FloatArray(n * 2)
                            for (i in 0 until n * 2) buf[i] *= gain
                            limiter.run(buf, n * 2)
                            // The limiter runs a few frames late: drop its first, silent ones.
                            val skip = if (at == 0L) limiter.delay else 0
                            if (skip > 0) mp3.write(buf.copyOfRange(skip * 2, n * 2), n - skip) else mp3.write(buf, n)
                            at += n
                            progress(30 + (at * 70 / total).toInt())
                        }
                    }
                }
            } catch (e: Throwable) {
                tmp.delete(); throw e
            }
            exports.findFile(name)?.delete()
            if (!tmp.renameTo(name)) throw IOException("Couldn't rename Exports/$tmpName")
            val file = exports.findFile(name) ?: tmp
            Log.i(SongStore.TAG, "Show MP3 made: ${file.name}, ${"%.1f".format(plan.makeUpDb)} dB to ${"%.1f".format(plan.after)} LUFS")
            return file to plan.makeUpDb
        } finally {
            readers.values.forEach { runCatching { it.close() } }
        }
    }

    /** Checks the token with Mixcloud (a quick read of /me/). Returns your Mixcloud username. */
    fun checkToken(): String {
        val tok = token.read() ?: throw IOException("No Mixcloud token yet: add one first")
        val conn = URL("https://api.mixcloud.com/me/").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 20_000; conn.readTimeout = 20_000
            conn.setRequestProperty("Authorization", "Bearer $tok")
            val code = conn.responseCode
            if (code == 401 || code == 403) throw IOException("Mixcloud didn't accept the token (it may be wrong, expired or removed, or Read only): add a new one with Read and write")
            if (code !in 200..299) throw IOException("Mixcloud answered $code: try again in a moment")
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            return runCatching { JSONObject(text).optString("username") }.getOrDefault("")
        } catch (e: java.net.UnknownHostException) {
            throw IOException("Can't reach Mixcloud: check the phone is online")
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Uploads [mp3] to Mixcloud as a private (unlisted) show, with its name, description, tags,
     * picture and tracklist. Returns the show's address. [progress] gets 0..100 while it sends.
     */
    fun upload(mp3: DocumentFile, picture: Uri?, details: PublishDetails, tracks: List<ShowTracklist.Track>, progress: (Int) -> Unit): String {
        val tok = token.read() ?: throw IOException("No Mixcloud token yet: add one first")
        val body = Multipart()
        for ((k, v) in Multipart.mixcloudFields(details, tracks)) body.field(k, v)
        val audioLength = mp3.length()
        if (audioLength <= 0) throw IOException("The MP3 is empty")
        if (audioLength > MAX_AUDIO) throw IOException("The MP3 is over Mixcloud's 4 GB limit")
        body.file("mp3", mp3.name ?: "show.mp3", "audio/mpeg", audioLength) { app.contentResolver.openInputStream(mp3.uri) ?: throw IOException("Couldn't read the MP3") }
        if (picture != null) {
            val doc = DocumentFile.fromSingleUri(app, picture)
            val len = doc?.length() ?: 0L
            if (len <= 0) throw IOException("Couldn't read the picture: pick it again")
            if (len > MAX_PICTURE) throw IOException("The picture is over Mixcloud's 10 MB limit: pick a smaller one")
            body.file("picture", doc?.name ?: "picture.jpg", app.contentResolver.getType(picture) ?: "image/jpeg", len) {
                app.contentResolver.openInputStream(picture) ?: throw IOException("Couldn't read the picture")
            }
        }
        val total = body.length
        val conn = URL(UPLOAD_URL).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 30_000
            conn.readTimeout = 10 * 60_000 // Mixcloud checks the file after it arrives
            conn.setFixedLengthStreamingMode(total)
            conn.setRequestProperty("Authorization", "Bearer $tok")
            conn.setRequestProperty("Content-Type", body.contentType)
            conn.setRequestProperty("Accept", "application/json")
            BufferedOutputStream(conn.outputStream, 1 shl 16).use { out -> body.writeTo(out) { sent -> progress((sent * 100 / total).toInt()) } }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code == 401 || conn.getHeaderField("WWW-Authenticate")?.contains("invalid_token") == true)
                throw IOException("Mixcloud didn't accept the token (it may have expired or been removed): add a new one")
            if (code == 403 && text.contains("RateLimit")) {
                val wait = runCatching { JSONObject(text).getJSONObject("error").optInt("retry_after") }.getOrDefault(0)
                throw IOException("Mixcloud says wait ${if (wait > 0) "${(wait + 59) / 60} minutes" else "a while"} before uploading again")
            }
            val (url, message) = Multipart.mixcloudResult(text)
            if (url == null) { Log.w(SongStore.TAG, "Mixcloud upload refused ($code)"); throw IOException("Mixcloud said: $message") }
            Log.i(SongStore.TAG, "Uploaded to Mixcloud")
            return url
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val UPLOAD_URL = "https://upload-api.mixcloud.com/"
        const val TOKEN = "mixcloud"
        const val MAX_AUDIO = 4_000_000_000L
        const val MAX_PICTURE = 10_000_000L
    }
}
