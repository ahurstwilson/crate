package app.crate.feature.recorder

import android.content.Context
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import app.crate.core.storage.SafeFiles
import app.crate.core.storage.StorageFolder
import app.crate.core.storage.Wav
import app.crate.feature.records.Collection
import app.crate.feature.records.DiscogsParse
import app.crate.feature.records.Record
import app.crate.feature.records.RecordsRepo
import app.crate.feature.records.TokenVault
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * "Save as tracks", the saving part: one file per track in Exports/<recording name>/ in your
 * folder, with the track's details and cover inside. The recording is only read. Call off the
 * main thread (after Records has loaded, for the details).
 */
class TrackExport(context: Context) {
    private val app = context.applicationContext

    /** One file to make. */
    class Plan(val piece: TrackSplit.Piece, val tags: TrackTags, val name: String, val hasCover: Boolean)

    /** One file made. */
    class Saved(val plan: Plan, val file: DocumentFile, val trimmedStartMs: Long, val trimmedEndMs: Long)

    /** The details for each track: from the tracklist line, and from Records (year, cover, the BPM you tapped). */
    fun plans(pieces: List<TrackSplit.Piece>, collection: Collection?, withCovers: Boolean, progress: (String) -> Unit = {}): List<Plan> {
        val covers = Covers(app)
        val made = pieces.mapIndexed { i, p ->
            val e = p.entry
            val (artist, title) = TrackSplit.artistTitle(e)
            val record = collection?.record(e.instanceId)
            val track = record?.tracks?.firstOrNull { e.kind == Entry.TRACK && it.position.equals(e.position, ignoreCase = true) && it.position.isNotBlank() }
                ?: record?.tracks?.firstOrNull { e.kind == Entry.TRACK && it.title.equals(e.title, ignoreCase = true) }
            val bpm = when {
                track != null && track.bpm > 0 && track.bpmSource != "lookup" -> track.bpm
                track == null && e.kind == Entry.TRACK -> e.bpm
                else -> 0.0
            }
            if (withCovers && record != null) progress("Finding covers… ${i + 1} of ${pieces.size}")
            val cover = if (withCovers && record != null) covers.get(record) else null
            val tags = TrackTags(
                artist = artist,
                title = title,
                album = e.record.ifBlank { record?.title ?: "" },
                albumArtist = record?.artist ?: "",
                year = record?.year ?: 0,
                bpm = bpm,
                comment = listOf("From my vinyl", e.position.takeIf { it.isNotBlank() }?.let { "side $it" })
                    .filterNotNull().joinToString(", "),
                cover = cover,
            )
            tags to cover
        }
        val names = TrackSplit.unique(made.map { (t, _) -> TrackSplit.baseName(t.artist, t.title) })
        return pieces.indices.map { Plan(pieces[it], made[it].first, names[it], made[it].second != null) }
    }

    /**
     * Makes the files. [source] is the recording or its evened-out copy (same timing). An existing
     * file with the same name is replaced only once the new one is complete.
     */
    fun save(
        source: DocumentFile, folderName: String, plans: List<Plan>, format: TrackFormat, trimEnds: Boolean,
        progress: (index: Int, percent: Int) -> Unit, cancelled: () -> Boolean,
    ): List<Saved> {
        val root = StorageFolder(app).root() ?: throw IOException("No folder chosen yet. Choose one on Crate's first screen.")
        val dir = SafeFiles.folder(SafeFiles.folder(root, "Exports"), SafeFiles.safeName(folderName))
        val out = ArrayList<Saved>()
        app.contentResolver.openFileDescriptor(source.uri, "r")!!.use { inPfd ->
            val ch = FileInputStream(inPfd.fileDescriptor).channel
            val info = Wav.read(ch)
            val rate = info.sampleRate.toLong()
            plans.forEachIndexed { i, plan ->
                if (cancelled()) throw InterruptedException("Stopped")
                val finalName = "${plan.name}.${format.ending}"
                val partName = "$finalName.part"
                dir.findFile(partName)?.delete()
                val part = dir.createFile("application/octet-stream", partName) ?: throw IOException("Couldn't create Exports/$folderName/$partName")
                try {
                    val from = plan.piece.startMs * rate / 1000
                    val to = plan.piece.endMs * rate / 1000
                    val done = app.contentResolver.openFileDescriptor(part.uri, "rw")!!.use { outPfd ->
                        val fos = FileOutputStream(outPfd.fileDescriptor)
                        fos.channel.truncate(0)
                        TrackSplit.render(ch, info, from, to, trimEnds, { frames ->
                            when (format) {
                                TrackFormat.AIFF -> AiffWriter(BufferedOutputStream(fos, 1 shl 16), info.sampleRate, frames, plan.tags)
                                TrackFormat.FLAC -> FlacWriter(fos.channel, info.sampleRate, plan.tags)
                                TrackFormat.MP3 -> Mp3TrackWriter(BufferedOutputStream(fos, 1 shl 16), info.sampleRate, plan.tags)
                            }
                        }, { p -> progress(i, p) }, cancelled).also { fos.fd.sync() }
                    }
                    dir.findFile(finalName)?.delete()
                    if (!part.renameTo(finalName)) throw IOException("Couldn't rename $partName")
                    val file = dir.findFile(finalName) ?: part
                    out += Saved(plan, file, done.trimmedStartMs, done.trimmedEndMs)
                    Log.i(RecordingStore.TAG, "Saved track ${plan.piece.number}: ${format.name}, trimmed ${done.trimmedStartMs} / ${done.trimmedEndMs} ms")
                } catch (e: Throwable) {
                    part.delete()
                    throw e
                }
            }
        }
        return out
    }

    companion object {
        /** Where the files go, for the screen. */
        fun folderText(folderName: String) = "Exports/${SafeFiles.safeName(folderName)}/"
    }
}

/**
 * Record covers from Discogs, kept in Records/covers/<release>.jpg in your folder so each is
 * fetched once. Records imported before this version don't know their cover's address yet: it's
 * asked from Discogs (with your token) and remembered.
 */
class Covers(context: Context) {
    private val app = context.applicationContext
    /** Already looked for in this save (null = none found), so each record is tried once. */
    private val seen = HashMap<Long, ByteArray?>()

    /** The cover, or null (no picture, no internet, no token). */
    fun get(record: Record): ByteArray? = seen.getOrPut(record.releaseId) { find(record) }

    private fun find(record: Record): ByteArray? = runCatching {
        if (record.releaseId == 0L) return null
        val root = StorageFolder(app).root() ?: return null
        val dir = SafeFiles.folder(SafeFiles.folder(root, "Records"), "covers")
        val name = "${record.releaseId}.jpg"
        dir.findFile(name)?.let { f -> SafeFiles.readBytes(app, f).takeIf { Picture.isJpeg(it) || Picture.isPng(it) }?.let { return it } }
        var url = record.coverUrl
        if (url.isEmpty()) {
            val token = TokenVault(app).read() ?: return null
            url = DiscogsParse.releaseCover(JSONObject(fetch("https://api.discogs.com/releases/${record.releaseId}", token).decodeToString()))
            if (url.isEmpty()) return null
            RecordsRepo.onMain { record.coverUrl = url; RecordsRepo.save() }
        }
        val bytes = fetch(url, null)
        if (!Picture.isJpeg(bytes) && !Picture.isPng(bytes)) return null
        SafeFiles.writeNew(app, dir, name, bytes)
        bytes
    }.onFailure { Log.w(RecordingStore.TAG, "No cover for release ${record.releaseId}: ${it.message}") }.getOrNull()

    /** One try, short waits: a missing cover never holds up the saving for long. */
    private fun fetch(url: String, token: String?): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", "CrateRecords/0.1")
            token?.let { setRequestProperty("Authorization", "Discogs token=$it") }
        }
        try {
            if (conn.responseCode !in 200..299) throw IOException("Discogs answered ${conn.responseCode}")
            val bytes = conn.inputStream.use { it.readNBytes(MAX_BYTES + 1) }
            if (bytes.size > MAX_BYTES) throw IOException("Picture too big")
            return bytes
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val MAX_BYTES = 4_000_000
    }
}
