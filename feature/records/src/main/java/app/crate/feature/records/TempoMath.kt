package app.crate.feature.records

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Tap tempo: tap along to the beat, get a BPM.
 * Uses a straight-line fit through all the taps, so one early or late tap doesn't throw it.
 * A pause longer than [RESTART_GAP_MS] starts a fresh count.
 */
class TapTempo {
    private val taps = ArrayList<Long>()

    val count: Int get() = taps.size

    /** [timeMs] should be the touch's own time stamp (MotionEvent.eventTime), not "now". */
    fun tap(timeMs: Long) {
        if (taps.isNotEmpty() && (timeMs - taps.last() > RESTART_GAP_MS || timeMs <= taps.last())) taps.clear()
        taps.add(timeMs)
        if (taps.size > MAX_TAPS) taps.removeAt(0)
    }

    fun reset() = taps.clear()

    /** BPM from the taps so far, or null until there are at least 4. */
    fun bpm(): Double? = fit()?.first

    /** Roughly how far off the BPM could be (±), shrinking as you keep tapping. */
    fun spread(): Double? = fit()?.second

    private fun fit(): Pair<Double, Double>? {
        val n = taps.size
        if (n < 4) return null
        val t0 = taps.first()
        val xs = DoubleArray(n) { it.toDouble() }
        val ys = DoubleArray(n) { (taps[it] - t0).toDouble() }
        val mx = xs.average()
        val my = ys.average()
        var sxx = 0.0
        var sxy = 0.0
        for (i in 0 until n) {
            sxx += (xs[i] - mx) * (xs[i] - mx)
            sxy += (xs[i] - mx) * (ys[i] - my)
        }
        val msPerBeat = sxy / sxx
        if (msPerBeat <= 0) return null
        var sse = 0.0
        for (i in 0 until n) {
            val e = ys[i] - (my + msPerBeat * (xs[i] - mx))
            sse += e * e
        }
        val se = if (n > 2) sqrt(sse / (n - 2) / sxx) else msPerBeat
        val bpm = 60_000.0 / msPerBeat
        // BPM error from the beat-length error, doubled for a cautious "about ±".
        val spread = 2 * bpm * se / msPerBeat
        return bpm to spread
    }

    companion object {
        const val RESTART_GAP_MS = 2500L
        const val MAX_TAPS = 64
    }
}

/** Record speeds. A 45 played at 33 runs at 33.33/45 of its speed; a 33 at 45, 45/33.33. */
enum class Speed(val rpm: Double, val label: String) {
    S33(100.0 / 3.0, "33"), S45(45.0, "45");

    companion object {
        fun parse(s: String?): Speed? = when (s?.trim()) {
            "33" -> S33
            "45" -> S45
            else -> null
        }
    }
}

/** The AT-LP140XP pitch ranges. */
val PITCH_RANGES = listOf(8, 16, 24)

/** The smallest range that covers [percent], or null if even ±24 doesn't. */
fun rangeFor(percent: Double): Int? = PITCH_RANGES.firstOrNull { abs(percent) <= it + 1e-9 }

/** How a pitch change shifts the key, in semitones (12 per doubling of speed). */
fun semitones(percent: Double): Double = 12 * ln(1 + percent / 100) / ln(2.0)

/** "+3.4%" style text. */
fun pct(p: Double, digits: Int = 1): String {
    val r = Math.round(p * pow10(digits)) / pow10(digits)
    val s = String.format(java.util.Locale.UK, "%.${digits}f", abs(r))
    return when {
        r > 0 -> "+$s%"
        r < 0 -> "−$s%"
        else -> "0%"
    }
}

fun bpmText(bpm: Double): String = String.format(java.util.Locale.UK, "%.1f", bpm)

private fun pow10(d: Int): Double = Math.pow(10.0, d.toDouble())

/**
 * One way to match a cueing record to the one that's playing.
 * [percent] is where the cueing deck's fader goes. [timing] says whether it's matched beat for beat,
 * or at half or double time. [speed] is the platter speed to play it at.
 */
data class Match(
    val percent: Double,
    val range: Int?,
    val timing: Timing,
    val speed: Speed?,
    val speedChanged: Boolean,
) {
    enum class Timing(val words: String) {
        SAME("beat for beat"),
        HALF("at half time: one of its beats to two of the other record's"),
        DOUBLE("at double time: two of its beats to one of the other record's"),
    }

    /** Roughly where to set the fader: fraction of the way from the middle to the end. */
    val faderFraction: Double? get() = range?.let { percent / it }
}

/**
 * Pitch guide maths.
 *
 * The playing deck: [playingBpm] at its own speed and 0%, currently pitched to [playingFader] %.
 * The cueing deck: [cueBpm] at its own speed [cueSpeed] and 0%.
 */
object PitchGuide {
    /** The BPM you actually hear from a record at a fader setting. */
    fun heardBpm(bpm: Double, fader: Double) = bpm * (1 + fader / 100)

    /** The fader % that takes [fromBpm] to [toBpm]. */
    fun percentToMatch(fromBpm: Double, toBpm: Double) = (toBpm / fromBpm - 1) * 100

    /**
     * Ways to match the cueing record, best first. Always includes the plain beat-for-beat match.
     * Half/double time and the other platter speed are offered only where they need a smaller change.
     */
    fun matches(playingBpm: Double, playingFader: Double, cueBpm: Double, cueSpeed: Speed?): List<Match> {
        val target = heardBpm(playingBpm, playingFader)
        val options = ArrayList<Match>()
        val timings = listOf(1.0 to Match.Timing.SAME, 0.5 to Match.Timing.HALF, 2.0 to Match.Timing.DOUBLE)
        val speeds: List<Pair<Double, Speed?>> = when (cueSpeed) {
            null -> listOf(1.0 to null)
            Speed.S33 -> listOf(1.0 to Speed.S33, Speed.S45.rpm / Speed.S33.rpm to Speed.S45)
            Speed.S45 -> listOf(1.0 to Speed.S45, Speed.S33.rpm / Speed.S45.rpm to Speed.S33)
        }
        for ((tf, timing) in timings) for ((sf, speed) in speeds) {
            val p = percentToMatch(cueBpm * sf, target * tf)
            options.add(Match(p, rangeFor(p), timing, speed, sf != 1.0))
        }
        val plain = options.first()
        val better = options.drop(1).filter { abs(it.percent) < abs(plain.percent) - 0.5 && it.range != null }
        return listOf(plain) + better.sortedBy { abs(it.percent) }
    }

    /**
     * Meet halfway: both decks move, each by about half, so neither goes far.
     * Returns the playing deck's new fader and the cueing deck's fader.
     */
    fun meetHalfway(playingBpm: Double, cueBpm: Double, timingFactor: Double = 1.0, speedFactor: Double = 1.0): Pair<Double, Double> {
        val a = playingBpm * timingFactor
        val b = cueBpm * speedFactor
        val middle = sqrt(a * b)
        return percentToMatch(a, middle) to percentToMatch(b, middle)
    }

    /** With a BPM mismatch of [bpmOff], the beats slip by one whole beat every this many seconds. */
    fun secondsPerBeatSlip(bpmOff: Double): Double? = if (abs(bpmOff) < 1e-6) null else 60.0 / abs(bpmOff)
}

/** Plain words for where the fader goes, e.g. "about a third of the way from the middle towards +". */
fun faderWords(fraction: Double): String {
    val f = abs(fraction)
    val dir = if (fraction >= 0) "+" else "−"
    val amount = when {
        f < 0.04 -> return "right at the middle (the click)"
        f < 0.18 -> "just off the middle"
        f < 0.29 -> "about a quarter of the way"
        f < 0.40 -> "about a third of the way"
        f < 0.60 -> "about half way"
        f < 0.71 -> "about two thirds of the way"
        f < 0.85 -> "about three quarters of the way"
        f < 0.97 -> "nearly all the way"
        else -> "all the way"
    }
    return "$amount from the middle towards $dir"
}

/** A track that goes with another, by tempo (keys come later). */
data class Suggestion<T>(val item: T, val match: Match)

/**
 * "These go well next", by tempo only for now: the tracks that need the smallest fader move
 * to match [bpm] (played at 0%), allowing half/double time and the 33/45 trick.
 */
fun <T> suggestNext(
    bpm: Double,
    candidates: List<T>,
    bpmOf: (T) -> Double?,
    speedOf: (T) -> Speed?,
    count: Int = 5,
): List<Suggestion<T>> = candidates.mapNotNull { c ->
    val b = bpmOf(c)?.takeIf { it > 0 } ?: return@mapNotNull null
    val m = PitchGuide.matches(bpm, 0.0, b, speedOf(c)).minByOrNull { score(it) } ?: return@mapNotNull null
    if (m.range == null) null else Suggestion(c, m)
}.sortedBy { score(it.match) }.take(count)

/** Smaller is better: a % change, with a small penalty for tricks so plain matches win ties. */
private fun score(m: Match): Double =
    abs(m.percent) + (if (m.timing != Match.Timing.SAME) 1.0 else 0.0) + (if (m.speedChanged) 1.0 else 0.0)

/** Trainer scoring: how close the user's fader came, in plain words and points out of 100. */
object TrainerScore {
    fun points(bpmOff: Double): Int = (100 - abs(bpmOff) * 40).roundToInt().coerceIn(0, 100)

    fun words(bpmOff: Double): String {
        val slip = PitchGuide.secondsPerBeatSlip(bpmOff)
        return when {
            slip == null || slip > 120 -> "Spot on: the beats would stay together for minutes."
            slip > 30 -> "Very close: the beats slip by a beat every ${slip.roundToInt()} seconds. A nudge or two would hold it."
            slip > 10 -> "Close: the beats slip by a beat every ${slip.roundToInt()} seconds. You'd hear it within a phrase."
            else -> "Some way off: the beats slip by a beat every ${String.format(java.util.Locale.UK, "%.0f", slip)} seconds."
        }
    }
}
