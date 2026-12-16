package app.crate.feature.sampler

import org.json.JSONArray
import org.json.JSONObject

/**
 * One kit: the Sampler's part of a project file (Project.data, tool "kit").
 *
 *   <your folder>/Projects/<name>/
 *       project.json       name, dates, and this (where the sound came from, the cuts, the pad settings)
 *       audio/sample.wav   the sound that was chopped: a copy, 24-bit 48 kHz stereo. The original is never changed.
 *
 * The cuts split the sample into slices: slice n runs from cut n to the next cut (the last one to
 * the end), or stops earlier if its end has been trimmed. Slice n plays on pad n: bank A has pads 0–15, B 16–31, C 32–47, D 48–63.
 */
class Kit(
    var file: String = FILE,
    var sampleRate: Int = RATE,
    var frames: Long = 0,
    /** Where the sound came from, for the info line and for finding it again. */
    var from: From = From(),
    /** How it was last cut: [HITS], [EQUAL], [BEAT] or [HAND] (moved or added by hand). */
    var cutBy: String = HITS,
    /** For [HITS]: 0 (only the biggest hits) to 1 (every little one). */
    var sensitivity: Float = 0.5f,
    /** For [EQUAL]. */
    var equalParts: Int = 8,
    /** For [BEAT]. */
    var bpm: Double = 0.0,
    /** For [BEAT]: where the first beat is, in frames. */
    var firstBeat: Long = 0,
    /** For [BEAT]: how many beats each slice is (0.25 to 4). */
    var beatsPerSlice: Double = 1.0,
    val cuts: MutableList<Long> = ArrayList(),
    /**
     * Trimmed ends: a slice's start (its cut) to where it stops, if earlier than the next cut.
     * Keyed by the cut, so moving or removing a cut drops its trim.
     */
    val ends: MutableMap<Long, Long> = HashMap(),
    /** Where the useful sound starts, in frames: before it is dead space, left off the pads. */
    var trimStart: Long = 0,
    /** Where the useful sound ends (0 = the very end). */
    var trimEnd: Long = 0,
    val pads: List<PadSettings> = List(PADS) { PadSettings() },
    /** Note mode: the record whose key the notes follow (its key as a number, never shown), or -1 for the slice's own. */
    var matchKey: Int = -1,
    /** That record, for the screen: "Artist – Title". */
    var matchName: String = "",
    /** True if [matchKey] is a home note picked on the piano, not a record's key. */
    var homePicked: Boolean = false,
) {
    /** Slices as start (inclusive) to end (exclusive) frames, in order. */
    fun slices(): List<LongRange> {
        val stop = soundEnd
        val c = cuts.filter { it in trimStart until stop }.distinct().sorted()
        return c.mapIndexed { i, start ->
            val next = c.getOrNull(i + 1) ?: stop
            val end = ends[start]?.takeIf { it > start + MIN_SLICE && it < next } ?: next
            start until end
        }
    }

    /** Where the slice starting at [start] would end without a trim. */
    fun untrimmedEnd(start: Long): Long = cuts.filter { it > start && it < soundEnd }.minOrNull() ?: soundEnd

    /** The end of the useful sound, after trimming. */
    val soundEnd: Long get() = if (trimEnd in (trimStart + 1)..frames) trimEnd else frames

    val trimmed: Boolean get() = trimStart > 0 || soundEnd < frames

    fun toJson(): JSONObject = JSONObject()
        .put("file", file)
        .put("sampleRate", sampleRate)
        .put("frames", frames)
        .put("from", from.toJson())
        .put("cutBy", cutBy)
        .put("sensitivity", sensitivity.toDouble())
        .put("equalParts", equalParts)
        .put("bpm", bpm)
        .put("firstBeat", firstBeat)
        .put("beatsPerSlice", beatsPerSlice)
        .put("cuts", JSONArray(cuts.sorted()))
        .put("trimStart", trimStart)
        .put("trimEnd", trimEnd)
        .put("ends", JSONObject().apply { ends.toSortedMap().forEach { (k, v) -> put(k.toString(), v) } })
        .put("pads", JSONArray().apply { pads.forEach { put(it.toJson()) } })
        .put("matchKey", matchKey)
        .put("matchName", matchName)
        .apply { if (homePicked) put("homePicked", true) }

    companion object {
        const val TOOL = "kit"
        const val FILE = "sample.wav"
        const val RATE = 48_000
        const val PADS = 64
        const val BANK = 16
        /** Longest sound a kit can hold. Plenty for breaks and phrases, and keeps the phone quick. */
        const val MAX_SECONDS = 120
        /** A trimmed slice is at least 10 ms long. */
        const val MIN_SLICE = RATE / 100L

        const val HITS = "hits"
        const val EQUAL = "equal"
        const val BEAT = "beat"
        const val HAND = "hand"

        fun fromJson(o: JSONObject): Kit {
            val padsJson = o.optJSONArray("pads")
            return Kit(
                file = o.optString("file", FILE),
                sampleRate = o.optInt("sampleRate", RATE),
                frames = o.optLong("frames"),
                from = From.fromJson(o.optJSONObject("from") ?: JSONObject()),
                cutBy = o.optString("cutBy", HITS),
                sensitivity = o.optDouble("sensitivity", 0.5).toFloat(),
                equalParts = o.optInt("equalParts", 8),
                bpm = o.optDouble("bpm", 0.0),
                firstBeat = o.optLong("firstBeat"),
                beatsPerSlice = o.optDouble("beatsPerSlice", 1.0),
                cuts = o.optJSONArray("cuts").let { a -> if (a == null) ArrayList() else MutableList(a.length()) { a.getLong(it) } },
                trimStart = o.optLong("trimStart"),
                trimEnd = o.optLong("trimEnd"),
                ends = HashMap<Long, Long>().apply {
                    o.optJSONObject("ends")?.let { e -> e.keys().forEach { k -> k.toLongOrNull()?.let { put(it, e.getLong(k)) } } }
                },
                pads = List(PADS) { i -> padsJson?.optJSONObject(i)?.let(PadSettings::fromJson) ?: PadSettings() },
                matchKey = o.optInt("matchKey", -1),
                matchName = o.optString("matchName", ""),
                homePicked = o.optBoolean("homePicked", false),
            )
        }

        fun fromData(data: String): Kit = fromJson(JSONObject(data))

        /** "A1" … "D16". */
        fun padName(pad: Int): String = "${'A' + pad / BANK}${pad % BANK + 1}"
    }
}

/** Where a kit's sound came from. */
class From(
    /** "recording", "file" or "pack" (sounds from sample packs). */
    var kind: String = "",
    /** The recording's or file's name. */
    var name: String = "",
    /** The recording's project folder, so it can be found again. */
    var folder: String = "",
    var startMs: Long = 0,
    var lengthMs: Long = 0,
    /** What was playing there, from the recording's tracklist ("Artist – Title (Record, A1)"), if known. */
    var what: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("kind", kind).put("name", name).put("folder", folder)
        .put("startMs", startMs).put("lengthMs", lengthMs).put("what", what)

    companion object {
        const val RECORDING = "recording"
        const val FILE = "file"
        const val PACK = "pack"

        fun fromJson(o: JSONObject) = From(
            kind = o.optString("kind"), name = o.optString("name"), folder = o.optString("folder"),
            startMs = o.optLong("startMs"), lengthMs = o.optLong("lengthMs"), what = o.optString("what"),
        )
    }
}

/** How one pad plays its slice. */
class PadSettings(
    /** Semitones, −24 to +24. Higher is faster and shorter, like a record sped up. */
    var pitch: Float = 0f,
    /** 0 to 2; 1 is as it was. */
    var volume: Float = 1f,
    /** −1 left to 1 right. */
    var pan: Float = 0f,
    var reverse: Boolean = false,
    var attackMs: Float = 0f,
    /** Hold and loop: the fade after you let go. One-shot: the fade at the end of the slice. */
    var releaseMs: Float = 0f,
    /** −1 low-pass (muffled) to 0 off to 1 high-pass (thin). */
    var filter: Float = 0f,
    var mode: Int = ONE_SHOT,
    /** 0 none; pads in the same group cut each other off (1–4). */
    var choke: Int = 0,
    /** 0: the pad plays its slice. Otherwise it plays a synth sound instead (see [SYNTHS]). */
    var synth: Int = 0,
    /** Synth: −1 darker to 0 as designed to 1 brighter. */
    var tone: Float = 0f,
    /** Synth: 0 clean to 1 rich. */
    var character: Float = 0.3f,
) {
    /** In the engine's order (AudioEngine.Sampler). */
    fun toParams(): FloatArray = floatArrayOf(
        pitch, volume, pan, if (reverse) 1f else 0f, attackMs, releaseMs, filter, mode.toFloat(), choke.toFloat(),
        synth.toFloat(), tone, character,
    )

    val isSynth: Boolean get() = synth > 0

    /** Makes this pad a synth sound (or back to its slice), with settings that suit that sound. */
    fun useSynth(kind: Int) {
        synth = kind
        if (kind == 0) { mode = ONE_SHOT; attackMs = 0f; releaseMs = 0f; pitch = 0f; return }
        reverse = false
        tone = 0f
        character = 0.3f
        pitch = 0f
        mode = HOLD
        val (a, r) = when (kind) {
            BASS -> 3f to 80f; KEYS -> 2f to 300f; PAD -> 300f to 900f; PLUCK -> 1f to 150f
            S808 -> 1f to 120f; ORGAN -> 4f to 60f; BRASS -> 15f to 120f; STRINGS -> 250f to 700f; LEAD -> 3f to 100f
            BELL -> 1f to 600f
            else -> 1f to 150f
        }
        attackMs = a
        releaseMs = r
    }

    fun toJson(): JSONObject = JSONObject()
        .put("pitch", pitch.toDouble()).put("volume", volume.toDouble()).put("pan", pan.toDouble())
        .put("reverse", reverse).put("attackMs", attackMs.toDouble()).put("releaseMs", releaseMs.toDouble())
        .put("filter", filter.toDouble()).put("mode", mode).put("choke", choke)
        .put("synth", synth).put("tone", tone.toDouble()).put("character", character.toDouble())

    fun copyFrom(o: PadSettings) {
        pitch = o.pitch; volume = o.volume; pan = o.pan; reverse = o.reverse; attackMs = o.attackMs
        releaseMs = o.releaseMs; filter = o.filter; mode = o.mode; choke = o.choke
        synth = o.synth; tone = o.tone; character = o.character
    }

    companion object {
        const val ONE_SHOT = 0
        const val HOLD = 1
        const val LOOP = 2

        const val BASS = 1
        const val KEYS = 2
        const val PAD = 3
        const val PLUCK = 4
        const val S808 = 5
        const val ORGAN = 6
        const val BRASS = 7
        const val STRINGS = 8
        const val LEAD = 9
        const val BELL = 10
        /** The synth sounds, by number, as the engine knows them (synth.h). */
        val SYNTHS = listOf(
            BASS to "Bass", KEYS to "Keys", PAD to "Pad", PLUCK to "Pluck", S808 to "808",
            ORGAN to "Organ", BRASS to "Brass", STRINGS to "Strings", LEAD to "Lead", BELL to "Bell",
        )
        fun synthName(kind: Int): String = SYNTHS.firstOrNull { it.first == kind }?.second ?: "Slice"

        fun fromJson(o: JSONObject) = PadSettings(
            pitch = o.optDouble("pitch", 0.0).toFloat(),
            volume = o.optDouble("volume", 1.0).toFloat(),
            pan = o.optDouble("pan", 0.0).toFloat(),
            reverse = o.optBoolean("reverse"),
            attackMs = o.optDouble("attackMs", 0.0).toFloat(),
            releaseMs = o.optDouble("releaseMs", 0.0).toFloat(),
            filter = o.optDouble("filter", 0.0).toFloat(),
            mode = o.optInt("mode", ONE_SHOT),
            choke = o.optInt("choke", 0),
            synth = o.optInt("synth", 0).coerceIn(0, BELL),
            tone = o.optDouble("tone", 0.0).toFloat(),
            character = o.optDouble("character", 0.3).toFloat(),
        )
    }
}

/**
 * Where the 64 pads sit on Push 2's 8 × 8 grid: each bank of 16 is a 4 × 4 block, like a drum rack.
 * A bottom left, B bottom right, C top left, D top right. Within a block, pad 1 is bottom left and
 * the numbers go along then up, the same as on the phone screen.
 */
object PushLayout {
    /** Push row (0 = bottom) and column (0 = left) for a pad. */
    fun cell(pad: Int): Pair<Int, Int> {
        val bank = pad / Kit.BANK
        val n = pad % Kit.BANK
        val row = (bank / 2) * 4 + n / 4
        val col = (bank % 2) * 4 + n % 4
        return row to col
    }

    fun pad(row: Int, col: Int): Int {
        val bank = (row / 4) * 2 + col / 4
        return bank * Kit.BANK + (row % 4) * 4 + col % 4
    }
}
