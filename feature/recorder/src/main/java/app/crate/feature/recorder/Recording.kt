package app.crate.feature.recorder

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One recording: the Recorder's part of a project file (Project.data, tool "recording").
 *
 *   <your folder>/Projects/<name>/
 *       project.json         name, dates, and this (source, length, tracklist)
 *       audio/recording.wav  the sound, 24-bit, never changed after recording
 *       audio/levelled.wav   after "Even out levels": a new copy, levelled (the original stays as it was)
 */
class Recording(
    /** [MIXER], [MIC] or [APPS]. */
    var source: String,
    /** What it came through, e.g. "Scarlett 2i2 4th Gen" or "Phone mic". */
    var device: String = "",
    var file: String = FILE,
    var sampleRate: Int = 48_000,
    var channels: Int = 2,
    var bits: Int = 24,
    var startedAt: Long = System.currentTimeMillis(),
    var lengthMs: Long = 0,
    /** [RECORDING] while it runs, [DONE] after Stop, [RECOVERED] if the app stopped first. */
    var state: String = RECORDING,
    /** Loudest moment, 0..1 of full scale. */
    var peak: Float = 0f,
    /** Moments at full scale (clipping). */
    var clips: Int = 0,
    val entries: MutableList<Entry> = ArrayList(),
    /** The evened-out copy in audio/, or "" if not made. */
    var levelledFile: String = "",
    /** How loud the evened-out copy is (streaming loudness). */
    var levelledLoudness: Double = 0.0,
    /** What "Even out levels" did to each part of the set. */
    val levels: MutableList<LevelPart> = ArrayList(),
    /** True once this set's record levels have gone into Records (so they're counted once). */
    var levelsInRecords: Boolean = false,
    /** The last set review (see SetReview.Result), as JSON text, or "". */
    var review: String = "",
) {
    /** Entries in time order. */
    fun sorted(): List<Entry> = entries.sortedBy { it.atMs }

    /** Records and tracks only (no markers or dropouts). */
    val trackCount: Int get() = entries.count { it.isMusic }

    val sourceName: String get() = sourceName(source)

    fun toJson(): JSONObject = JSONObject()
        .put("source", source)
        .put("device", device)
        .put("file", file)
        .put("sampleRate", sampleRate)
        .put("channels", channels)
        .put("bits", bits)
        .put("startedAt", startedAt)
        .put("lengthMs", lengthMs)
        .put("state", state)
        .put("peak", peak.toDouble())
        .put("clips", clips)
        .put("tracklist", JSONArray().apply { sorted().forEach { put(it.toJson()) } })
        .put("levelledFile", levelledFile)
        .put("levelledLoudness", levelledLoudness)
        .put("levels", JSONArray().apply { levels.forEach { put(it.toJson()) } })
        .put("levelsInRecords", levelsInRecords)
        .put("review", review)

    companion object {
        const val MIXER = "mixer"
        const val MIC = "mic"
        const val APPS = "apps"

        const val RECORDING = "recording"
        const val DONE = "done"
        const val RECOVERED = "recovered"

        const val FILE = "recording.wav"
        const val TOOL = "recording"

        fun sourceName(source: String) = when (source) {
            MIXER -> "Mixer (2i2)"
            MIC -> "Phone mic"
            APPS -> "Other apps"
            else -> source
        }

        fun fromJson(o: JSONObject) = Recording(
            source = o.optString("source", MIXER),
            device = o.optString("device"),
            file = o.optString("file", FILE),
            sampleRate = o.optInt("sampleRate", 48_000),
            channels = o.optInt("channels", 2),
            bits = o.optInt("bits", 24),
            startedAt = o.optLong("startedAt"),
            lengthMs = o.optLong("lengthMs"),
            state = o.optString("state", DONE),
            peak = o.optDouble("peak", 0.0).toFloat(),
            clips = o.optInt("clips"),
            entries = o.optJSONArray("tracklist").let { a ->
                if (a == null) ArrayList() else MutableList(a.length()) { Entry.fromJson(a.getJSONObject(it)) }
            },
            levelledFile = o.optString("levelledFile"),
            levelledLoudness = o.optDouble("levelledLoudness", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            levels = o.optJSONArray("levels").let { a ->
                if (a == null) ArrayList() else MutableList(a.length()) { LevelPart.fromJson(a.getJSONObject(it)) }
            },
            levelsInRecords = o.optBoolean("levelsInRecords"),
            review = o.optString("review"),
        )

        fun fromData(data: String): Recording = fromJson(JSONObject(data))
    }
}

/** One part of a set after "Even out levels": from [startMs], how loud it was, and how much it was moved. */
class LevelPart(val startMs: Long, val loudness: Double, val gainDb: Double, val label: String) {
    fun toJson(): JSONObject = JSONObject().put("startMs", startMs).put("loudness", loudness).put("gainDb", gainDb).put("label", label)

    companion object {
        fun fromJson(o: JSONObject) = LevelPart(
            o.optLong("startMs"), o.optDouble("loudness", 0.0), o.optDouble("gainDb", 0.0), o.optString("label"),
        )
    }
}

/** One line of the tracklist: a record going on, a marker, or a moment the sound dropped out. */
class Entry(
    var atMs: Long,
    /** [TRACK] (a track on a record), [RECORD] (a record, no track picked), [TYPED], [MARKER] or [DROPOUT]. */
    var kind: String,
    var artist: String = "",
    /** The track's title, the record's title for [RECORD], or the text for [TYPED] and [MARKER]. */
    var title: String = "",
    /** The record (album) it's on. */
    var record: String = "",
    /** Position on the record, e.g. "A1". */
    var position: String = "",
    /** The record in Records (Discogs instance id), 0 if none. */
    var instanceId: Long = 0,
    /** The track's BPM when it was picked, 0 if not known. */
    var bpm: Double = 0.0,
    /**
     * "Save as tracks": how far the cut at the start of this track was moved by ear, in ms
     * (− earlier, + later). 0 = at the Now playing tap. Saved only when moved.
     */
    var cutMs: Long = 0,
) {
    val isMusic: Boolean get() = kind == TRACK || kind == RECORD || kind == TYPED

    /** "Artist – Title (Record, A1)", or the marker text. */
    fun describe(): String = when (kind) {
        TRACK -> buildString {
            append(listOf(artist, title).filter { it.isNotBlank() }.joinToString(" – "))
            val where = listOf(record, position).filter { it.isNotBlank() }.joinToString(", ")
            if (where.isNotEmpty()) append(" ($where)")
        }
        RECORD -> listOf(artist, record.ifBlank { title }).filter { it.isNotBlank() }.joinToString(" – ")
        TYPED -> title
        MARKER -> "Marker" + if (title.isNotBlank()) ": $title" else ""
        DROPOUT -> "Sound dropped out" + if (title.isNotBlank()) " ($title)" else ""
        else -> title
    }

    /** "Artist – Title", as a tracklist for Mixcloud wants it (no record name or side). */
    fun forTracklist(): String = when (kind) {
        TRACK -> listOf(artist, title).filter { it.isNotBlank() }.joinToString(" – ")
        RECORD -> listOf(artist, record.ifBlank { title }).filter { it.isNotBlank() }.joinToString(" – ")
        else -> title
    }

    fun toJson(): JSONObject = JSONObject()
        .put("atMs", atMs)
        .put("kind", kind)
        .put("artist", artist)
        .put("title", title)
        .put("record", record)
        .put("position", position)
        .put("instanceId", instanceId)
        .put("bpm", bpm)
        .apply { if (cutMs != 0L) put("cutMs", cutMs) }

    fun copy() = fromJson(toJson())

    companion object {
        const val TRACK = "track"
        const val RECORD = "record"
        const val TYPED = "typed"
        const val MARKER = "marker"
        const val DROPOUT = "dropout"

        fun fromJson(o: JSONObject) = Entry(
            atMs = o.optLong("atMs"),
            kind = o.optString("kind", TYPED),
            artist = o.optString("artist"),
            title = o.optString("title"),
            record = o.optString("record"),
            position = o.optString("position"),
            instanceId = o.optLong("instanceId"),
            bpm = o.optDouble("bpm", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            cutMs = o.optLong("cutMs"),
        )
    }
}

/** Times and text for the tracklist. */
object Tracklist {
    /** 0:05, 4:07, 1:02:14 */
    fun time(ms: Long): String {
        val s = (ms.coerceAtLeast(0) / 1000)
        val h = s / 3600
        val m = (s / 60) % 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /** 00:42:18, for the running clock. */
    fun clock(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return "%02d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
    }

    /**
     * The tracklist as text. [forMixcloud]: music only, "start time  Artist – Title", ready to paste.
     * Otherwise everything, with record names, sides, markers and dropouts.
     */
    fun text(name: String, rec: Recording, forMixcloud: Boolean): String = buildString {
        val date = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.UK).format(Date(rec.startedAt))
        appendLine(name)
        appendLine("$date · ${time(rec.lengthMs)} · ${rec.sourceName}")
        appendLine()
        val list = rec.sorted().filter { !forMixcloud || it.isMusic }
        if (list.isEmpty()) appendLine("(no tracklist)")
        list.forEach { e ->
            appendLine("${time(e.atMs)}  " + if (forMixcloud) e.forTracklist() else e.describe())
        }
    }

    /**
     * The next track on the same record, for the "Next" button: after A1 comes A2; after the last
     * track on a side, nothing (the record gets turned over or changed; pick that by hand).
     * [positions] is the record's tracklist in order.
     */
    fun nextOnSameSide(positions: List<String>, current: String): String? {
        val i = positions.indexOf(current)
        if (i < 0 || i + 1 >= positions.size) return null
        val next = positions[i + 1]
        val side = { p: String -> p.takeWhile { it.isLetter() }.uppercase() }
        return next.takeIf { side(it) == side(current) }
    }

    /** "1.2 GB", "340 MB" */
    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
        bytes >= 1_000_000 -> "%.0f MB".format(bytes / 1e6)
        else -> "%.0f KB".format(bytes / 1e3)
    }
}
