package app.crate.feature.studio

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * A radio show (Studio → New show): a song with a Music track, where recordings (or tracks out of
 * their tracklists) sit end to end with crossfades, and a Voice track of links recorded with the
 * phone's mic. The music dips under the voice by itself ([Ducker]).
 *
 * Time in a show still runs in the song's beats, at a fixed [BPM] (a beat is half a second), and
 * no clip follows the tempo, so everything plays exactly as recorded.
 */
class ShowSettings(
    /** How long one recording crosses into the next, in seconds. */
    var crossfadeSec: Double = CROSSFADE,
    /** How far the music goes down while you talk, in dB. */
    var dipDb: Double = DIP,
    /** How long the music takes to come back up after you stop talking, in seconds. */
    var backUpSec: Double = BACK_UP,
) {
    fun toJson(): JSONObject = JSONObject().put("crossfade", crossfadeSec).put("dip", dipDb).put("backUp", backUpSec)

    companion object {
        /** Suggested starting values: a DJ-style 8 s blend; −12 dB keeps the music there but well under a voice; 1.5 s back up. */
        const val CROSSFADE = 8.0
        const val DIP = 12.0
        const val BACK_UP = 1.5
        const val BPM = 120.0
        const val MUSIC = "Music"
        const val VOICE = "Voice"

        fun fromJson(o: JSONObject) = ShowSettings(
            crossfadeSec = o.optDouble("crossfade", CROSSFADE).coerceIn(0.0, 30.0),
            dipDb = o.optDouble("dip", DIP).coerceIn(0.0, 30.0),
            backUpSec = o.optDouble("backUp", BACK_UP).coerceIn(0.2, 5.0),
        )

        /** A new, empty show: Music and Voice tracks. */
        fun newShow(): Song = Song(bpm = BPM, show = ShowSettings()).apply {
            tracks += Track(MUSIC)
            tracks += Track(VOICE)
        }
    }
}

/** Laying a show's music out, and its takes. Plain Kotlin, so it can be tested. */
object ShowPlan {
    /** One part to add: [file] (a recording, see [SongStore.recordingFile]) from [startFrame], [frames] long. */
    class Part(val name: String, val file: String, val startFrame: Long, val frames: Long, val sampleRate: Int = Song.RATE)

    fun musicTrack(song: Song): Track? = song.tracks.firstOrNull { it.name == ShowSettings.MUSIC } ?: song.tracks.firstOrNull()
    fun voiceTrack(song: Song): Track? = song.tracks.firstOrNull { it.name == ShowSettings.VOICE }

    /** Adds [parts] after the music already there, then lines everything up. */
    fun add(song: Song, parts: List<Part>) {
        val music = musicTrack(song) ?: return
        val last = music.clips.maxOfOrNull { it.at } ?: -1.0
        parts.forEachIndexed { i, p ->
            music.clips += Clip(p.file, p.name, p.sampleRate, p.frames, 0.0, at = last + 1 + i, follow = false, from = "recording", startFrame = p.startFrame)
        }
        lineUp(song)
    }

    /**
     * Puts the music clips end to end in their current order, each crossing into the next over the
     * show's crossfade (never more than a third of the shorter one). The first fades in quickly and
     * the last fades out over the crossfade. Voice clips stay where they are.
     */
    fun lineUp(song: Song) {
        val sh = song.show ?: return
        val music = musicTrack(song) ?: return
        val clips = music.clips.sortedBy { it.at }
        music.clips.clear(); music.clips += clips
        var at = 0.0
        for ((i, c) in clips.withIndex()) {
            c.follow = false
            val len = c.beats(song)
            val next = clips.getOrNull(i + 1)
            val xOut = if (next == null) sh.crossfadeSec else minOf(sh.crossfadeSec, seconds(song, minOf(len, next.beats(song))) / 3)
            val xIn = if (i == 0) 0.05 else clips[i - 1].fadeOut
            c.at = at
            c.fadeIn = xIn
            c.fadeOut = xOut
            at += len - (if (next != null) xOut / 60.0 * song.bpm else 0.0)
        }
    }

    fun seconds(song: Song, beats: Double) = beats * 60.0 / song.bpm
    fun beats(song: Song, seconds: Double) = seconds * song.bpm / 60.0

    /**
     * A new take of a link: it goes on the voice track, and any take it overlaps is switched off
     * (kept, not played).
     */
    fun addTake(song: Song, take: Clip) {
        val voice = voiceTrack(song) ?: return
        for (c in voice.clips) if (overlaps(song, c, take)) c.off = true
        take.off = false
        voice.clips += take
    }

    /** The takes that overlap [clip] (itself included), oldest first. */
    fun takes(song: Song, clip: Clip): List<Clip> {
        val voice = voiceTrack(song) ?: return listOf(clip)
        if (clip !in voice.clips) return listOf(clip)
        return voice.clips.filter { it === clip || overlaps(song, it, clip) }
    }

    /** Plays the next of [clip]'s takes instead of the one playing now; returns the one now on. */
    fun nextTake(song: Song, clip: Clip): Clip {
        val all = takes(song, clip)
        val on = all.indexOfFirst { !it.off }.let { if (it < 0) all.indexOf(clip) else it }
        val pick = all[(on + 1) % all.size]
        for (c in all) c.off = c !== pick
        // Switch off anything else the picked take overlaps, so only one take plays at a time.
        voiceTrack(song)?.clips?.forEach { if (it !== pick && overlaps(song, it, pick)) it.off = true }
        return pick
    }

    private fun overlaps(song: Song, a: Clip, b: Clip) = a !== b && a.at < b.end(song) && b.at < a.end(song)
}

/**
 * Dips the music under the voice. It follows how loud the voice track is a moment ahead (so the
 * music is already going down as the first word starts): while it's above a talking level the
 * music goes down by the show's dip over a quarter of a second; once the voice has been quiet for
 * half a second the music comes back up over the show's "back up" time. It keeps its state between
 * blocks, so the song must be asked for in order (as playing and exporting do).
 */
class Ducker(private val show: ShowSettings, val voiceTrack: Int) {
    /** How far ahead it listens to the voice, in frames (0.15 s). */
    val lookahead = (Song.RATE * 0.15).toInt()
    /** The music's gain now (1 = full). */
    var gain = 1f
        private set
    private var level = 0f
    private var quietFor = Long.MAX_VALUE / 2
    private var out = FloatArray(0)

    private val levelFall = exp(-1.0 / (Song.RATE * 0.05)).toFloat()
    private val down = exp(-1.0 / (Song.RATE * 0.25 / 3)).toFloat()
    private val hold = (Song.RATE * 0.5).toLong()

    /** The music's gain for each of [frames] frames, from the voice [frames] long (stereo, already a lookahead ahead). */
    fun gains(voice: FloatArray, frames: Int): FloatArray {
        if (out.size < frames) out = FloatArray(frames)
        val floor = 10.0.pow(-show.dipDb / 20).toFloat()
        val up = exp(-1.0 / (Song.RATE * show.backUpSec / 3)).toFloat()
        for (n in 0 until frames) {
            val v = maxOf(abs(voice[2 * n]), abs(voice[2 * n + 1]))
            level = if (v > level) v else level * levelFall
            if (level > TALKING) quietFor = 0 else quietFor++
            val target = if (quietFor < hold) floor else 1f
            val k = if (target < gain) down else up
            gain = target + (gain - target) * k
            out[n] = gain
        }
        return out
    }

    companion object {
        /** About −34 dB: a voice close to the phone's mic is well above, a quiet room well below. */
        const val TALKING = 0.02f
    }
}

/**
 * Finds the recording delay from a "say ta along to the clicks" test: the onsets of the "ta"s in
 * the recording are matched to the clicks, and the delay is the middle of the differences.
 * Plain Kotlin, so it can be tested.
 */
object TaDelay {
    class Result(val delayMs: Double, val heard: Int, val of: Int, val spreadMs: Double) {
        val ok: Boolean get() = heard >= 5 && spreadMs < 60
    }

    /**
     * [mic] is the recording (mono, [rate]); [clicks] are where each click was played, as frames of
     * the same recording's timeline (where the click was in the mic's time if there were no delay).
     */
    fun measure(mic: FloatArray, rate: Int, clicks: List<Long>): Result {
        val win = rate / 200 // 5 ms
        val env = FloatArray(mic.size / win) { i ->
            var e = 0f
            for (k in i * win until (i + 1) * win) e = maxOf(e, abs(mic[k]))
            e
        }
        if (env.isEmpty()) return Result(0.0, 0, clicks.size, 0.0)
        val sorted = env.sorted()
        val noise = sorted[sorted.size / 5].coerceAtLeast(1e-4f)
        val loud = sorted[sorted.size - 1 - sorted.size / 50]
        val threshold = maxOf(noise * 4, noise + (loud - noise) * 0.25f)
        // Onsets: the first window above the threshold after at least 150 ms below it.
        val onsets = ArrayList<Long>()
        var below = Int.MAX_VALUE / 2
        for ((i, e) in env.withIndex()) {
            if (e >= threshold) {
                if (below * win >= rate * 0.15) onsets += i.toLong() * win
                below = 0
            } else below++
        }
        val diffs = ArrayList<Double>()
        for (c in clicks) {
            // A "ta" said along with a click lands from 100 ms early to 600 ms late.
            val match = onsets.filter { it - c in (-rate / 10).toLong()..(rate * 6 / 10).toLong() }.minByOrNull { abs(it - c - rate / 10) }
            if (match != null) diffs += (match - c) * 1000.0 / rate
        }
        if (diffs.isEmpty()) return Result(0.0, 0, clicks.size, 0.0)
        val ds = diffs.sorted()
        val mid = ds[ds.size / 2]
        val spread = ds.map { abs(it - mid) }.sorted()[ds.size / 2]
        return Result(mid, diffs.size, clicks.size, spread)
    }

    /** The click track: [count] clicks one [everySec] apart from [firstSec], as stereo. */
    fun clickFrames(rate: Int, count: Int = 8, firstSec: Double = 1.0, everySec: Double = 1.0): List<Long> =
        (0 until count).map { ((firstSec + it * everySec) * rate).roundToLong() }

    fun clickSound(rate: Int, clicks: List<Long>, at: Long, frames: Int): FloatArray {
        val out = FloatArray(frames * 2)
        val len = rate / 50 // 20 ms
        for (c in clicks) {
            val a = maxOf(at, c); val z = minOf(at + frames, c + len)
            for (t in a until z) {
                val k = t - c
                val v = (0.5 * kotlin.math.sin(2 * Math.PI * 1500 * k / rate) * exp(-k / (len / 4.0))).toFloat()
                out[((t - at) * 2).toInt()] = v; out[((t - at) * 2 + 1).toInt()] = v
            }
        }
        return out
    }

    @Suppress("unused")
    private fun db(x: Double) = 20 * ln(x) / ln(10.0)
}
