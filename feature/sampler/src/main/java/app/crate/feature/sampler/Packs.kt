package app.crate.feature.sampler

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

/**
 * Sample packs: a zip of sounds, copied into <your folder>/Samples/<pack name>/ as they are (the
 * pack's own folders kept), with a pack.json listing each sound, what kind it is and how long.
 * Licence and read-me files are kept alongside. The list can be rebuilt from the files.
 */
class Pack(
    var name: String,
    var importedAt: Long = System.currentTimeMillis(),
    /** The zip it came from. */
    var source: String = "",
    val sounds: MutableList<Sound> = ArrayList(),
    /** Licence, read-me and other text files in the pack, by path. */
    val documents: MutableList<String> = ArrayList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("formatVersion", 1)
        .put("name", name)
        .put("importedAt", importedAt)
        .put("source", source)
        .put("sounds", JSONArray().apply { sounds.forEach { put(it.toJson()) } })
        .put("documents", JSONArray(documents))

    companion object {
        const val FILE = "pack.json"
        const val FOLDER = "Samples"

        fun fromJson(o: JSONObject): Pack = Pack(
            name = o.optString("name"),
            importedAt = o.optLong("importedAt"),
            source = o.optString("source"),
            sounds = o.optJSONArray("sounds").let { a -> if (a == null) ArrayList() else MutableList(a.length()) { Sound.fromJson(a.getJSONObject(it)) } },
            documents = o.optJSONArray("documents").let { a -> if (a == null) ArrayList() else MutableList(a.length()) { a.getString(it) } },
        )
    }
}

/** One sound in a pack. */
class Sound(
    /** Path inside the pack's folder, e.g. "Drums/Kicks/Kick 01.wav". */
    val path: String,
    val category: String,
    val loop: Boolean,
    val seconds: Double,
    /** From the file name ("… 92 BPM …"), 0 if not there. */
    val bpm: Double = 0.0,
) {
    val name: String get() = path.substringAfterLast('/').substringBeforeLast('.')

    fun toJson(): JSONObject = JSONObject()
        .put("path", path).put("category", category).put("loop", loop).put("seconds", seconds).put("bpm", bpm)

    companion object {
        fun fromJson(o: JSONObject) = Sound(
            path = o.getString("path"),
            category = o.optString("category", Categories.OTHER),
            loop = o.optBoolean("loop"),
            seconds = o.optDouble("seconds", 0.0),
            bpm = o.optDouble("bpm", 0.0),
        )
    }
}

/** What kind of sound a file is, from its name and folders. */
object Categories {
    const val KICK = "kick"
    const val SNARE = "snare"
    const val CLAP = "clap"
    const val HAT = "closed hat"
    const val OPEN_HAT = "open hat"
    const val RIM = "rim"
    const val TOM = "tom"
    const val CYMBAL = "cymbal"
    const val PERC = "percussion"
    const val SHAKER = "shaker"
    const val BASS = "bass"
    const val VOCAL = "vocal"
    const val FX = "fx"
    const val KEYS = "keys and synths"
    const val OTHER = "other"

    /** In the order the Sounds screen lists them. */
    val ALL = listOf(KICK, SNARE, CLAP, HAT, OPEN_HAT, RIM, TOM, CYMBAL, PERC, SHAKER, BASS, VOCAL, KEYS, FX, OTHER)
    val DRUMS = setOf(KICK, SNARE, CLAP, HAT, OPEN_HAT, RIM, TOM, CYMBAL, PERC, SHAKER)

    val AUDIO = setOf("wav", "wave", "mp3", "flac", "ogg", "m4a", "aac", "opus")
    val DOCUMENTS = setOf("txt", "pdf", "md", "rtf", "html", "htm", "doc", "docx")

    // Checked in order: the first that matches wins. Short ones must be a whole word ("bd", not inside "abdul").
    private val RULES: List<Pair<String, List<String>>> = listOf(
        OPEN_HAT to listOf("open hat", "openhat", "open hh", "open hihat", "open hi hat", "w:ohh", "w:oh", "w:ohat"),
        KICK to listOf("kick", "kik", "bassdrum", "bass drum", "w:bd"),
        SNARE to listOf("snare", "w:snr", "w:sd"),
        CLAP to listOf("clap", "w:clp"),
        RIM to listOf("rim", "sidestick", "side stick", "w:rs"),
        HAT to listOf("hihat", "hi hat", "hi-hat", "closed hat", "w:chh", "w:hh", "w:ch", "hat"),
        TOM to listOf("w:tom", "w:toms", "floor tom", "w:tm"),
        CYMBAL to listOf("crash", "ride", "cymbal", "w:cym", "splash", "china"),
        SHAKER to listOf("shaker", "w:shk", "w:shkr", "maraca"),
        PERC to listOf("perc", "conga", "bongo", "cowbell", "clave", "tamb", "woodblock", "block", "timbale", "guiro", "cabasa", "triangle", "agogo", "snap"),
        VOCAL to listOf("vocal", "w:vox", "voice", "chant", "acapella", "a cappella", "adlib", "shout"),
        BASS to listOf("bass", "w:808", "w:sub", "reese"),
        FX to listOf("w:fx", "w:sfx", "riser", "impact", "sweep", "uplifter", "downlifter", "whoosh", "noise", "vinyl", "foley"),
        KEYS to listOf("keys", "piano", "rhodes", "organ", "synth", "chord", "stab", "w:pad", "w:pads", "lead", "pluck", "guitar", "string", "brass", "horn", "bell", "arp", "melod", "w:epiano"),
    )

    /** The kind of sound, looking at the file name first, then its folders from the nearest up. */
    fun of(path: String): String {
        val parts = path.lowercase().split('/').reversed()
        parts.forEachIndexed { i, raw ->
            val part = if (i == 0) raw.substringBeforeLast('.') else raw
            match(part)?.let { return it }
        }
        return OTHER
    }

    private fun match(text: String): String? {
        val spaced = text.replace(Regex("[_\\-.()\\[\\]]+"), " ").replace(Regex("(?<=[a-z])(?=[0-9])|(?<=[0-9])(?=[a-z])"), " ").trim()
        val words = spaced.split(' ').filter { it.isNotBlank() }.toSet()
        for ((category, keys) in RULES) for (k in keys) {
            if (k.startsWith("w:")) { if (k.removePrefix("w:") in words) return category }
            else if (spaced.contains(k)) return category
        }
        return null
    }

    /** The BPM in a file name such as "Funk Loop 92 BPM" or "drums_120bpm", or 0. */
    fun bpm(path: String): Double {
        val m = Regex("(\\d{2,3}(?:\\.\\d+)?)\\s*-?\\s*bpm", RegexOption.IGNORE_CASE).find(path.substringAfterLast('/'))
            ?: Regex("bpm\\s*-?\\s*(\\d{2,3})", RegexOption.IGNORE_CASE).find(path.substringAfterLast('/'))
        val v = m?.groupValues?.get(1)?.toDoubleOrNull() ?: return 0.0
        return if (v in 50.0..220.0) v else 0.0
    }

    /** A loop, not a single hit: says so in its name or folder, or is long with a BPM in its name. */
    fun isLoop(path: String, seconds: Double): Boolean {
        val p = path.lowercase()
        return Regex("loop").containsMatchIn(p) || (seconds > 2.5 && bpm(path) > 0)
    }
}

/**
 * Lays a pack's drum hits out like a drum rack. Bank A is one kit:
 *   row 1 (pads 1–4)   kick, snare, closed hat, open hat
 *   row 2 (pads 5–8)   clap, rim, percussion, shaker
 *   row 3 (pads 9–12)  tom, tom, percussion, percussion
 *   row 4 (pads 13–16) cymbal, cymbal, another kick, another snare
 * Empty places are filled with other hits. Banks B–D get the rest of the pack's hits, kicks first.
 */
object DrumRack {
    private val BANK_A = listOf(
        Categories.KICK, Categories.SNARE, Categories.HAT, Categories.OPEN_HAT,
        Categories.CLAP, Categories.RIM, Categories.PERC, Categories.SHAKER,
        Categories.TOM, Categories.TOM, Categories.PERC, Categories.PERC,
        Categories.CYMBAL, Categories.CYMBAL, Categories.KICK, Categories.SNARE,
    )

    /** Up to 64 sounds, by pad (null = empty pad). Only single hits (not loops) of drum kinds. */
    fun layout(sounds: List<Sound>, pads: Int = Kit.PADS): List<Sound?> {
        val hits = sounds.filter { !it.loop && it.category in Categories.DRUMS }
        val byKind = Categories.ALL.associateWith { c -> ArrayDeque(hits.filter { it.category == c }.sortedBy { it.path.lowercase() }) }
        val out = MutableList<Sound?>(minOf(pads, Kit.PADS)) { null }
        for ((i, c) in BANK_A.withIndex()) if (i < out.size) out[i] = byKind.getValue(c).removeFirstOrNull()
        val rest = Categories.ALL.flatMap { byKind.getValue(it) }.toMutableList()
        // Fill bank A's gaps first, then the other banks.
        for (i in out.indices) if (out[i] == null && rest.isNotEmpty()) out[i] = rest.removeAt(0)
        // Keep pads in order with no gaps after the last sound (gaps would be silent pads).
        return out.dropLastWhile { it == null }
    }
}

/** Joins sounds end to end into one kit sound, a slice each. */
object KitJoin {
    /** A short silence between sounds, so a slice's end never catches the next one. */
    const val GAP_FRAMES = Kit.RATE / 20

    class Result(val stereo: FloatArray, val cuts: List<Long>, val ends: Map<Long, Long>, val shortened: Int)

    /**
     * [parts] are interleaved stereo at 48 kHz (null = an empty pad, kept as a tiny silent slice so
     * pad numbers stay right). Each is cut to fit [maxSeconds] in all, with a short fade if cut.
     */
    fun join(parts: List<FloatArray?>, maxSeconds: Int = Kit.MAX_SECONDS): Result {
        val budget = maxSeconds.toLong() * Kit.RATE - parts.size.toLong() * GAP_FRAMES
        val lengths = parts.map { (it?.size ?: 0) / 2L }
        // The same cap for every sound, as long as possible within the budget.
        var cap = lengths.maxOrNull() ?: 0L
        while (cap > Kit.RATE / 10 && lengths.sumOf { minOf(it, cap) } > budget) cap = (cap * 0.9).roundToLong()
        val used = lengths.map { maxOf(minOf(it, cap), Kit.RATE / 50L) } // an empty pad still gets 20 ms
        val total = used.sum() + used.size * GAP_FRAMES.toLong()
        val out = FloatArray((total * 2).toInt())
        val cuts = ArrayList<Long>()
        val ends = HashMap<Long, Long>()
        var at = 0L
        var shortened = 0
        val fade = Kit.RATE / 100
        for ((i, p) in parts.withIndex()) {
            val n = used[i]
            cuts.add(at)
            ends[at] = at + n
            if (p != null) {
                val cut = lengths[i] > n
                if (cut) shortened++
                for (f in 0 until minOf(n, lengths[i]).toInt()) {
                    val g = if (cut && n - f < fade) (n - f).toFloat() / fade else 1f
                    out[((at + f) * 2).toInt()] = p[f * 2] * g
                    out[((at + f) * 2 + 1).toInt()] = p[f * 2 + 1] * g
                }
            }
            at += n + GAP_FRAMES
        }
        return Result(out, cuts, ends, shortened)
    }
}
