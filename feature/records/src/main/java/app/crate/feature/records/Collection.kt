package app.crate.feature.records

import org.json.JSONArray
import org.json.JSONObject

/**
 * The record collection, as saved in Records/records.json in the user's folder.
 * Discogs fills in what the records are; everything the user adds (BPMs, speeds) lives
 * alongside and survives a re-import.
 */
class Collection(
    var discogsUser: String = "",
    var lastImport: Long = 0,
    val records: MutableList<Record> = ArrayList(),
    val trainer: MutableList<TrainerRound> = ArrayList(),
) {
    fun record(instanceId: Long): Record? = records.firstOrNull { it.instanceId == instanceId }

    /** Every track, with its record. */
    fun allTracks(): List<Pair<Record, Track>> = records.flatMap { r -> r.tracks.map { r to it } }

    fun toJson(): JSONObject = JSONObject()
        .put("formatVersion", FORMAT_VERSION)
        .put("discogsUser", discogsUser)
        .put("lastImport", lastImport)
        .put("records", JSONArray().apply { records.forEach { put(it.toJson()) } })
        .put("trainer", JSONArray().apply { trainer.forEach { put(it.toJson()) } })

    companion object {
        const val FORMAT_VERSION = 1

        fun fromJson(o: JSONObject): Collection {
            val version = o.optInt("formatVersion", 1)
            if (version > FORMAT_VERSION) {
                throw IllegalStateException("records.json was saved by a newer version of Crate. Update the app.")
            }
            // Upgrades between formats go here when the format changes (backup is taken first by the store).
            return Collection(
                discogsUser = o.optString("discogsUser"),
                lastImport = o.optLong("lastImport"),
                records = o.optJSONArray("records").objects().map(Record::fromJson).toMutableList(),
                trainer = o.optJSONArray("trainer").objects().map(TrainerRound::fromJson).toMutableList(),
            )
        }
    }
}

/** One copy of a record in the collection (Discogs "instance": you can own two copies of a release). */
class Record(
    val instanceId: Long,
    val releaseId: Long,
    var artist: String,
    var title: String,
    var year: Int = 0,
    var label: String = "",
    var catNo: String = "",
    /** Short format text, e.g. "Vinyl, 12\", 33 ⅓ RPM". */
    var format: String = "",
    /** The speed Discogs gives, or the user set. Null when unknown. */
    var speed: Speed? = null,
    var addedAt: String = "",
    /** False when the record has gone from the Discogs collection; kept so its BPMs aren't lost. */
    var inDiscogs: Boolean = true,
    var tracklistLoaded: Boolean = false,
    val tracks: MutableList<Track> = ArrayList(),
    /** The cover picture's address on Discogs, or "" if not known yet (records imported before 0.1.9x). */
    var coverUrl: String = "",
) {
    val name: String get() = "$artist – $title"
    val tappedCount: Int get() = tracks.count { it.bpm > 0 }

    fun toJson(): JSONObject = JSONObject()
        .put("instanceId", instanceId)
        .put("releaseId", releaseId)
        .put("artist", artist)
        .put("title", title)
        .put("year", year)
        .put("label", label)
        .put("catNo", catNo)
        .put("format", format)
        .put("speed", speed?.label ?: "")
        .put("addedAt", addedAt)
        .put("inDiscogs", inDiscogs)
        .put("tracklistLoaded", tracklistLoaded)
        .put("tracks", JSONArray().apply { tracks.forEach { put(it.toJson()) } })
        .apply { if (coverUrl.isNotEmpty()) put("coverUrl", coverUrl) }

    companion object {
        fun fromJson(o: JSONObject) = Record(
            instanceId = o.getLong("instanceId"),
            releaseId = o.optLong("releaseId"),
            artist = o.optString("artist"),
            title = o.optString("title"),
            year = o.optInt("year"),
            label = o.optString("label"),
            catNo = o.optString("catNo"),
            format = o.optString("format"),
            speed = Speed.parse(o.optString("speed")),
            addedAt = o.optString("addedAt"),
            inDiscogs = o.optBoolean("inDiscogs", true),
            tracklistLoaded = o.optBoolean("tracklistLoaded"),
            tracks = o.optJSONArray("tracks").objects().map(Track::fromJson).toMutableList(),
            coverUrl = o.optString("coverUrl"),
        )
    }
}

class Track(
    /** Discogs position, e.g. "A1", "B2". May be blank. */
    val position: String,
    var title: String,
    var artist: String = "",
    var duration: String = "",
    /** Tapped or typed BPM at 0% and the record's own speed. 0 = not known yet. */
    var bpm: Double = 0.0,
    var bpmTaps: Int = 0,
    var bpmAt: Long = 0,
    /** A different speed for this track's side, if the user set one. */
    var speed: Speed? = null,
    /** Where the BPM came from: "tap", "typed", "listen" or "lookup" (looked up online, not yet confirmed). */
    var bpmSource: String = "",
    /** Key, kept behind the scenes (see [Keys]): -1 = not known. */
    var key: Int = -1,
    /** How sure the key is, 0–1. */
    var keySure: Double = 0.0,
    /** "listen" or "lookup". */
    var keySource: String = "",
    /**
     * How loud this track ran in recorded sets, in dB against the rest of each set (−3 = 3 dB
     * quieter than the set's usual level). An average over [levelSets] sets; 0 sets = not known.
     */
    var levelDb: Double = 0.0,
    var levelSets: Int = 0,
) {
    /** Adds one set's measurement to the running average. */
    fun addLevel(db: Double) {
        levelDb = (levelDb * levelSets + db) / (levelSets + 1)
        levelSets++
    }

    /** Where the BPM came from, for older saves that didn't say. */
    val bpmFrom: String get() = bpmSource.ifBlank { if (bpmTaps > 0) "tap" else "typed" }
    /** The side letter(s) from the position: "A1" → "A", "AA" → "AA", "1" → "". */
    val side: String get() = position.takeWhile { it.isLetter() }.uppercase()

    fun speedOn(record: Record): Speed? = speed ?: record.speed

    fun toJson(): JSONObject = JSONObject()
        .put("position", position)
        .put("title", title)
        .put("artist", artist)
        .put("duration", duration)
        .put("bpm", bpm)
        .put("bpmTaps", bpmTaps)
        .put("bpmAt", bpmAt)
        .put("speed", speed?.label ?: "")
        .put("bpmSource", bpmSource)
        .put("key", key)
        .put("keySure", keySure)
        .put("keySource", keySource)
        .put("levelDb", levelDb)
        .put("levelSets", levelSets)

    companion object {
        fun fromJson(o: JSONObject) = Track(
            position = o.optString("position"),
            title = o.optString("title"),
            artist = o.optString("artist"),
            duration = o.optString("duration"),
            bpm = o.optDouble("bpm", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            bpmTaps = o.optInt("bpmTaps"),
            bpmAt = o.optLong("bpmAt"),
            speed = Speed.parse(o.optString("speed")),
            bpmSource = o.optString("bpmSource"),
            key = o.optInt("key", -1),
            keySure = o.optDouble("keySure", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            keySource = o.optString("keySource"),
            levelDb = o.optDouble("levelDb", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            levelSets = o.optInt("levelSets"),
        )
    }
}

/** One round of the beatmatching trainer. */
class TrainerRound(
    val at: Long,
    val playing: String,
    val cueing: String,
    val rightPercent: Double,
    val yourPercent: Double,
    val bpmOff: Double,
    val points: Int,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("at", at).put("playing", playing).put("cueing", cueing)
        .put("rightPercent", rightPercent).put("yourPercent", yourPercent)
        .put("bpmOff", bpmOff).put("points", points)

    companion object {
        fun fromJson(o: JSONObject) = TrainerRound(
            o.optLong("at"), o.optString("playing"), o.optString("cueing"),
            o.optDouble("rightPercent", 0.0), o.optDouble("yourPercent", 0.0),
            o.optDouble("bpmOff", 0.0), o.optInt("points"),
        )
    }
}

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else List(length()) { getJSONObject(it) }
