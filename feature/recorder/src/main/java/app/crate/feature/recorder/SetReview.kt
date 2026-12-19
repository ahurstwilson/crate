package app.crate.feature.recorder

import app.crate.feature.records.Analysis
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * After the set: each record's real tempo (from the recording), and for each blend, how far apart
 * the two records' beats were as it went on. Plain Kotlin, so it can be tested with made-up audio.
 *
 * How the drift is found: in a blend both records' drums are in the recording. Folding the drum
 * hits over one beat stacks every beat on top of the others: if the records are together there's
 * one sharp pile, if they've slipped apart there are two, and the gap between them is how far
 * apart they are. From one recording of the mix it can tell how far apart, not which record was
 * ahead: for that it compares each record's tempo just before and just after the blend.
 */
object SetReview {
    /** Seconds analysed in each step of a blend, and how far each step moves on. */
    const val WINDOW_S = 6.0
    const val HOP_S = 2.0
    /** Up to this long after a record goes on counts as the blend. */
    const val BLEND_MAX_MS = 120_000L
    /** Closer than this, the beats count as together (closer than this can't be measured from the mix). */
    const val TOGETHER_MS = 20.0
    /** From this far apart it's clearly drifting. */
    const val DRIFT_MS = 25.0
    /** Stretches with no tap shorter than this aren't checked for a record you didn't tap (was 8 min; two 3.5-minute records were missed). */
    const val UNTAPPED_MIN_MS = 3 * 60_000L
    private const val BINS = 96

    /** One step of a blend: when (ms after the record went on) and how far apart the beats were (ms). */
    class Step(val atMs: Long, val apartMs: Double)

    class Blend(
        val atMs: Long,
        val steps: List<Step>,
        /** The incoming record's tempo against the outgoing one (0.003 = 0.3% faster), or null if not known. */
        val relative: Double?,
    ) {
        /** When the beats first came apart (ms after the record went on), or -1. */
        val driftedAt: Long get() = steps.firstOrNull { it.apartMs >= DRIFT_MS }?.atMs ?: -1
        val worstMs: Double get() = steps.maxOfOrNull { it.apartMs } ?: 0.0
    }

    /** A record's tempo from a stretch where it plays alone, and how sure (0–1). */
    fun tempo(mono: FloatArray, rate: Int): Pair<Double, Double> = Analysis.tempo(mono, rate)

    /** [incoming] against [outgoing] as a fraction, allowing for one being heard at half or double time. */
    fun relative(outgoing: Double, incoming: Double): Double? {
        if (outgoing <= 0 || incoming <= 0) return null
        val r = listOf(0.5, 1.0, 2.0).map { incoming * it / outgoing - 1 }.minBy { abs(it) }
        return if (abs(r) > 0.12) null else r
    }

    /** The pitch a record was played at, from its tempo in the recording and its saved tempo at 0%. */
    fun playedAt(measured: Double, saved: Double): Double? = relative(saved, measured)

    /**
     * How far apart the beats are through a blend. [mono] starts where the record went on; [bpm] is
     * the tempo they were mixed at (either record's).
     */
    fun blend(mono: FloatArray, rate: Int, bpm: Double): List<Step> {
        if (bpm <= 0) return emptyList()
        val (env, fps) = Analysis.onsetEnvelope(mono, rate)
        if (env.isEmpty()) return emptyList()
        val period = 60.0 / bpm
        val win = (WINDOW_S * fps).toInt()
        val hop = (HOP_S * fps).toInt()
        val steps = ArrayList<Step>()
        var a = 0
        // Further apart than a fifth of a beat can't be told from off-beat hits: a step that was
        // nearly that far and then reads "together" has most likely slipped past it.
        val limit = period * 1000 / 5
        var carried = false
        while (a + win <= env.size) {
            apart(env, a, a + win, fps, period)?.let { v ->
                val prev = steps.lastOrNull()?.apartMs ?: 0.0
                val far = v < TOGETHER_MS && prev >= 0.6 * limit && !carried
                carried = far
                steps += Step(((a + win / 2) / fps * 1000).toLong(), if (far) limit else v)
            }
            a += hop
        }
        return steps
    }

    /**
     * Folds the hits in [from, to) over one beat and looks for two piles of hits close together.
     * Returns how far apart they are (ms; 0 if one pile), or null if there's no clear beat.
     */
    fun apart(env: DoubleArray, from: Int, to: Int, fps: Double, period: Double): Double? {
        val hist = DoubleArray(BINS)
        for (i in from until to) {
            val t = i / fps
            val phase = (t / period) % 1.0
            hist[(phase * BINS).toInt().coerceIn(0, BINS - 1)] += env[i]
        }
        val smooth = DoubleArray(BINS) { b -> hist[(b + BINS - 1) % BINS] + 2 * hist[b] + hist[(b + 1) % BINS] }
        val mean = smooth.average()
        val main = smooth.indices.maxBy { smooth[it] }
        if (mean <= 0 || smooth[main] < 2.5 * mean) return null // no clear beat in this stretch
        val binMs = period * 1000 / BINS
        val minBins = (TOGETHER_MS / binMs).roundToInt().coerceAtLeast(2)
        val maxBins = (BINS / 5) // further apart than a fifth of a beat isn't a drift (off-beat hats, say)
        var best = -1
        for (d in minBins..maxBins) for (sign in intArrayOf(-1, 1)) {
            val b = Math.floorMod(main + sign * d, BINS)
            val v = smooth[b]
            val isPeak = v >= smooth[(b + 1) % BINS] && v >= smooth[(b + BINS - 1) % BINS]
            // A second pile: a peak of its own, at least 40% of the first, with a dip between them.
            if (isPeak && v >= 0.4 * smooth[main] && (best < 0 || v > smooth[best])) {
                val dip = (1 until d).minOf { k -> smooth[Math.floorMod(main + sign * k, BINS)] }
                if (dip < 0.8 * v) best = b
            }
        }
        if (best < 0) return 0.0
        val d = minOf(Math.floorMod(best - main, BINS), Math.floorMod(main - best, BINS))
        return d * binMs
    }

    /** What to say about a blend, in plain words. */
    fun describe(b: Blend): String {
        if (b.steps.isEmpty()) return "Couldn't hear a clear beat in this blend."
        val worst = b.worstMs.roundToInt()
        val first = if (b.driftedAt < 0) "The beats stayed together (within ${TOGETHER_MS.toInt()} ms)."
        else "The beats came apart after ${Tracklist.time(b.driftedAt)}, up to $worst ms."
        val rel = b.relative ?: return first
        val pct = rel * 100
        return when {
            abs(pct) < 0.1 -> "$first The two records were at the same speed."
            else -> "$first The incoming record ran ${"%.1f".format(abs(pct))}% ${if (pct > 0) "faster" else "slower"} than the outgoing one: " +
                "about ${if (pct > 0) "−" else "+"}${"%.1f".format(abs(pct))}% on the incoming deck would have held it."
        }
    }

    /**
     * Where the tempo moves and stays moved inside a long stretch with no record tapped: probably a
     * record change that wasn't marked. [tempos]: (ms, BPM) every 30 s or so. Returns the times.
     */
    fun unmarkedChanges(tempos: List<Pair<Long, Double>>, minJump: Double = 0.025): List<Long> {
        val out = ArrayList<Long>()
        for (i in 1 until tempos.size - 1) {
            val before = tempos[i - 1].second
            val now = tempos[i].second
            val next = tempos[i + 1].second
            val r1 = relative(before, now) ?: 1.0
            val r2 = relative(before, next) ?: 1.0
            // Moved, and still moved a step later (so not a one-off wobble).
            if (abs(r1) >= minJump && abs(r2) >= minJump && (relative(now, next)?.let { abs(it) < minJump } != false)) {
                if (out.isEmpty() || tempos[i].first - out.last() > 90_000) out += tempos[i].first
            }
        }
        return out
    }

    /**
     * Records that could have been playing at [measured] BPM: their saved tempo within the deck's
     * ±8% range, closest to 0% first. [candidates]: anything with its saved BPM.
     */
    fun <T> suggestions(measured: Double, candidates: List<Pair<T, Double>>, count: Int = 5): List<Pair<T, Double>> =
        candidates.mapNotNull { (c, bpm) -> playedAt(measured, bpm)?.takeIf { abs(it) <= 0.08 }?.let { c to it } }
            .sortedBy { abs(it.second) }.take(count)

    // ---------------------------------------------------------------- a review, kept with the recording

    /** One record in the set, as measured. */
    class Measured(
        val atMs: Long,
        val label: String,
        /** Its tempo in the recording (at the speed it was played), 0 if not found. */
        val bpm: Double,
        val sure: Double,
        /** Its saved tempo at 0% in Records, 0 if not known. */
        val savedBpm: Double,
    ) {
        fun toJson(): JSONObject = JSONObject().put("atMs", atMs).put("label", label).put("bpm", bpm).put("sure", sure).put("savedBpm", savedBpm)
        companion object {
            fun fromJson(o: JSONObject) = Measured(o.optLong("atMs"), o.optString("label"), o.optDouble("bpm", 0.0), o.optDouble("sure", 0.0), o.optDouble("savedBpm", 0.0))
        }
    }

    /** A place the tempo changed with no record tapped: probably an unmarked record change. */
    class Change(val atMs: Long, val fromBpm: Double, val toBpm: Double) {
        fun toJson(): JSONObject = JSONObject().put("atMs", atMs).put("fromBpm", fromBpm).put("toBpm", toBpm)
        companion object {
            fun fromJson(o: JSONObject) = Change(o.optLong("atMs"), o.optDouble("fromBpm", 0.0), o.optDouble("toBpm", 0.0))
        }
    }

    /** The whole review. [tracklist] is the tracklist it was made from, so a changed tracklist means a new review. */
    class Result(val tracklist: String, val records: List<Measured>, val blends: List<Blend>, val changes: List<Change>) {
        fun toJson(): JSONObject = JSONObject()
            .put("tracklist", tracklist)
            .put("records", JSONArray().apply { records.forEach { put(it.toJson()) } })
            .put("blends", JSONArray().apply {
                blends.forEach { b ->
                    put(JSONObject().put("atMs", b.atMs).put("relative", b.relative ?: JSONObject.NULL)
                        .put("steps", JSONArray().apply { b.steps.forEach { put(JSONArray().put(it.atMs).put(it.apartMs)) } }))
                }
            })
            .put("changes", JSONArray().apply { changes.forEach { put(it.toJson()) } })

        companion object {
            fun fromJson(o: JSONObject): Result {
                fun <T> list(name: String, f: (JSONObject) -> T): List<T> =
                    o.optJSONArray(name)?.let { a -> List(a.length()) { f(a.getJSONObject(it)) } } ?: emptyList()
                return Result(
                    o.optString("tracklist"),
                    list("records", Measured::fromJson),
                    list("blends") { b ->
                        val steps = b.optJSONArray("steps")?.let { a -> List(a.length()) { val p = a.getJSONArray(it); Step(p.getLong(0), p.getDouble(1)) } } ?: emptyList()
                        Blend(b.optLong("atMs"), steps, if (b.isNull("relative")) null else b.optDouble("relative"))
                    },
                    list("changes", Change::fromJson),
                )
            }
        }
    }

    /** A short fingerprint of the tracklist's records and times. */
    fun signature(rec: Recording): String = rec.sorted().filter { it.isMusic }.joinToString(";") { "${it.atMs}:${it.instanceId}:${it.position}" }
}
