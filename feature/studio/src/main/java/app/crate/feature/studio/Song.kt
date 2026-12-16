package app.crate.feature.studio

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.tanh

/**
 * One Studio song: the Studio's part of a project file (Project.data, tool "song").
 *
 *   <your folder>/Projects/<name>/
 *       project.json         name, dates, and this (tempo, tracks, clips)
 *       audio/clip-1.wav …   each clip's own copy of its sound, never changed
 *
 * Time is in beats of the song, at its tempo ([bpm]). Up to [MAX_TRACKS] tracks, each with clips
 * of sound. A clip that knows its own tempo plays faster or slower to match the song, like a
 * record (so it goes up or down in pitch a little too).
 */
class Song(
    var bpm: Double = 100.0,
    var beatsPerBar: Int = 4,
    val tracks: MutableList<Track> = ArrayList(),
    /** For naming the next clip's sound file. */
    var nextFile: Int = 1,
    /** Set for a radio show (Studio → New show): its crossfade and music-dip settings. Null for a song. */
    var show: ShowSettings? = null,
) {
    val framesPerBeat: Double get() = RATE * 60.0 / bpm
    val framesPerBar: Double get() = framesPerBeat * beatsPerBar

    /** The song's length in beats: where the last clip ends. */
    val beats: Double get() = tracks.flatMap { it.clips }.maxOfOrNull { it.end(this) } ?: 0.0

    val clipCount: Int get() = tracks.sumOf { it.clips.size }

    fun newFileName(): String = "clip-${nextFile++}.wav"

    fun toJson(): JSONObject = JSONObject()
        .put("formatVersion", 1)
        .put("bpm", bpm).put("beatsPerBar", beatsPerBar).put("nextFile", nextFile)
        .put("tracks", JSONArray().apply { tracks.forEach { put(it.toJson()) } })
        .apply { show?.let { put("show", it.toJson()) } }

    fun copy(): Song = fromJson(toJson())

    companion object {
        const val TOOL = "song"
        const val RATE = 48_000
        const val MAX_TRACKS = 8

        fun fromJson(o: JSONObject) = Song(
            bpm = o.optDouble("bpm", 100.0).coerceIn(30.0, 300.0),
            beatsPerBar = o.optInt("beatsPerBar", 4),
            tracks = o.optJSONArray("tracks").let { a -> if (a == null) ArrayList() else MutableList(a.length()) { Track.fromJson(a.getJSONObject(it)) } },
            nextFile = o.optInt("nextFile", 1),
            show = o.optJSONObject("show")?.let(ShowSettings::fromJson),
        )

        fun fromData(s: String) = fromJson(JSONObject(s))
    }
}

/**
 * A track: its clips, its effects pedals, and how loud it is and where it sits left to right.
 * [pedals] is replaced as a whole when one is added, taken away or moved (never changed in place),
 * so the player can read it while it plays.
 */
class Track(
    var name: String,
    var volume: Float = 1f,
    var pan: Float = 0f,
    var mute: Boolean = false,
    var solo: Boolean = false,
    val clips: MutableList<Clip> = ArrayList(),
    @Volatile var pedals: List<Pedal> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("name", name).put("volume", volume.toDouble()).put("pan", pan.toDouble()).put("mute", mute).put("solo", solo)
        .put("clips", JSONArray().apply { clips.forEach { put(it.toJson()) } })
        .apply { if (pedals.isNotEmpty()) put("pedals", JSONArray().apply { pedals.forEach { put(it.toJson()) } }) }

    companion object {
        fun fromJson(o: JSONObject) = Track(
            name = o.optString("name", "Track"),
            volume = o.optDouble("volume", 1.0).toFloat(),
            pan = o.optDouble("pan", 0.0).toFloat(),
            mute = o.optBoolean("mute"),
            solo = o.optBoolean("solo"),
            clips = o.optJSONArray("clips").let { a -> if (a == null) ArrayList() else MutableList(a.length()) { Clip.fromJson(a.getJSONObject(it)) } },
            pedals = Pedal.listFromJson(o.optJSONArray("pedals")),
        )
    }
}

/**
 * A clip: the sound in [file] (its own copy, [frames] long at [sampleRate]), placed at beat [at]
 * of the song and played [repeats] times in a row. [bpm] is its own tempo (0 if not known: then it
 * plays as it is). With [follow] on, it plays faster or slower to match the song.
 */
class Clip(
    var file: String,
    var name: String,
    var sampleRate: Int,
    var frames: Long,
    var bpm: Double,
    var at: Double = 0.0,
    var repeats: Int = 1,
    var gain: Float = 1f,
    var follow: Boolean = true,
    /** Where it came from, to show ("an edit", "Kit name, pad A3", a file's name). */
    var from: String = "",
    /** If set, this clip is a pad pattern: it plays its pads' sounds, not [file]. */
    var pattern: Pattern? = null,
    /** Where in [file] the clip starts, in its frames (a track out of a recording). */
    var startFrame: Long = 0,
    /** Fade in and out, in seconds (crossfades in a show); 0 = just the 2 ms that stops clicks. */
    var fadeIn: Double = 0.0,
    var fadeOut: Double = 0.0,
    /** An older take kept for later: it isn't played. */
    var off: Boolean = false,
) {
    /** How much faster than recorded it plays (1 = as recorded). */
    fun tempoRatio(song: Song): Double = if (pattern == null && follow && bpm > 0) song.bpm / bpm else 1.0

    /** Source frames read per song frame. */
    fun speed(song: Song): Double = tempoRatio(song) * sampleRate / Song.RATE

    /** One pass through the clip, in song frames (48 kHz). */
    fun passFrames(song: Song): Double = pattern?.let { it.bars * song.framesPerBar } ?: (frames / speed(song))

    fun beatsPerPass(song: Song): Double = pattern?.let { (it.bars * song.beatsPerBar).toDouble() } ?: (passFrames(song) / song.framesPerBeat)

    /** The sound files it plays. */
    fun files(): List<String> = pattern?.rows?.map { it.file } ?: listOf(file)
    fun beats(song: Song): Double = beatsPerPass(song) * repeats
    fun end(song: Song): Double = at + beats(song)

    fun copy() = Clip(file, name, sampleRate, frames, bpm, at, repeats, gain, follow, from, pattern?.copy(), startFrame, fadeIn, fadeOut, off)

    fun toJson(): JSONObject = JSONObject()
        .put("file", file).put("name", name).put("sampleRate", sampleRate).put("frames", frames).put("bpm", bpm)
        .put("at", at).put("repeats", repeats).put("gain", gain.toDouble()).put("follow", follow).put("from", from)
        .apply { pattern?.let { put("pattern", it.toJson()) } }
        .apply {
            // Only shows use these: songs save exactly as before.
            if (startFrame != 0L) put("startFrame", startFrame)
            if (fadeIn > 0) put("fadeIn", fadeIn)
            if (fadeOut > 0) put("fadeOut", fadeOut)
            if (off) put("off", true)
        }

    companion object {
        fun fromJson(o: JSONObject) = Clip(
            file = o.optString("file"), name = o.optString("name"), sampleRate = o.optInt("sampleRate", Song.RATE),
            frames = o.optLong("frames"), bpm = o.optDouble("bpm", 0.0), at = o.optDouble("at", 0.0),
            repeats = o.optInt("repeats", 1).coerceAtLeast(1), gain = o.optDouble("gain", 1.0).toFloat(),
            follow = o.optBoolean("follow", true), from = o.optString("from"),
            pattern = o.optJSONObject("pattern")?.let(Pattern::fromJson),
            startFrame = o.optLong("startFrame", 0), fadeIn = o.optDouble("fadeIn", 0.0), fadeOut = o.optDouble("fadeOut", 0.0),
            off = o.optBoolean("off"),
        )
    }
}

/**
 * Mixes a song: for any stretch of it, reads each clip's sound (sped up or slowed down to the
 * song's tempo, like a record), and adds them up with each track's volume and pan. Mute and solo
 * work as on a mixing desk. Each pass of a clip fades in and out over 2 ms so it never clicks.
 * Plain Kotlin, so it can be tested. [read] gives a sound file's sound from a frame, as interleaved
 * stereo; outside the sound it should give silence. Pad patterns play through [PatternPlay]. [mix], if given, supplies each track's volume,
 * pan, mute, solo and pedals as they are now, so they can be changed while it plays.
 *
 * Each track's clips go through its pedals (top to bottom), then its volume and pan. Pedals have a
 * memory (echoes, reverb), so [render] must be asked for the song in order, block after block, as
 * playing and exporting do; the song's length includes the echoes and reverb dying away.
 */
class SongRender(
    private val song: Song,
    private val mix: ((track: Int) -> Track?)? = null,
    private val read: (file: String, start: Long, frames: Int) -> FloatArray,
) {
    private val fpb = song.framesPerBeat
    private val fade = Song.RATE * 0.002
    private val fx = java.util.IdentityHashMap<Pedal, PedalFx>()
    private var trackBuf = FloatArray(0)
    private var musicBuf = FloatArray(0)
    private var voiceBuf = FloatArray(0)
    /** In a show, the music dips under the voice track. */
    private val ducker: Ducker? = song.show?.let { sh -> song.tracks.indexOfFirst { it.name == ShowSettings.VOICE }.takeIf { it >= 0 }?.let { Ducker(sh, it) } }
    val length: Long = ceil(song.beats * fpb).toLong() + tail()

    /** How long the last echoes and reverb ring on after the last clip ends, in frames. */
    private fun tail(): Long {
        if (song.beats <= 0) return 0
        val s = song.tracks.indices.maxOfOrNull { i ->
            val t = mix?.invoke(i) ?: song.tracks[i]
            t.pedals.maxOfOrNull { PedalKind.tailSeconds(it, song.bpm) } ?: 0.0
        } ?: 0.0
        return (s * Song.RATE).toLong()
    }

    /** Works out the tunes' notes ahead of playing (slow the first time; they're kept). */
    fun prepare() {
        for (t in song.tracks) for (c in t.clips) c.pattern?.let { if (it.tune != null) PatternPlay(song, c, it).warm() }
    }

    /** [frames] frames of the mix from song frame [at], interleaved stereo. */
    fun render(at: Long, frames: Int): FloatArray {
        val mixOut = FloatArray(frames * 2)
        val desk = song.tracks.indices.map { mix?.invoke(it) ?: song.tracks[it] }
        val anySolo = desk.any { it.solo }
        // A show: everything but the voice goes into its own buffer, to be dipped under the voice.
        val duck = ducker?.let { d ->
            val voice = song.tracks[d.voiceTrack]
            val ahead = d.lookahead
            if (voiceBuf.size < (frames + ahead) * 2) voiceBuf = FloatArray((frames + ahead) * 2)
            java.util.Arrays.fill(voiceBuf, 0, (frames + ahead) * 2, 0f)
            val vm = desk[d.voiceTrack]
            if (!(vm.mute || (anySolo && !vm.solo))) for (clip in voice.clips) mixClip(clip, at + ahead, frames, voiceBuf, clip.gain, clip.gain)
            d.gains(voiceBuf, frames)
        }
        if (duck != null) {
            if (musicBuf.size < frames * 2) musicBuf = FloatArray(frames * 2)
            java.util.Arrays.fill(musicBuf, 0, frames * 2, 0f)
        }
        for ((i, track) in song.tracks.withIndex()) {
            val out = if (duck != null && i != ducker!!.voiceTrack) musicBuf else mixOut
            val m = desk[i]
            val pedals = m.pedals
            if (m.mute || (anySolo && !m.solo)) { pedals.forEach { fx.remove(it) }; continue }
            // Equal-power pan: the middle is as loud as before.
            val angle = (m.pan.coerceIn(-1f, 1f) + 1f) * Math.PI / 4
            val gl = (m.volume * cos(angle) * Math.sqrt(2.0)).toFloat()
            val gr = (m.volume * sin(angle) * Math.sqrt(2.0)).toFloat()
            if (pedals.isEmpty()) {
                for (clip in track.clips) mixClip(clip, at, frames, out, gl * clip.gain, gr * clip.gain)
                continue
            }
            // Through the pedals first, then the track's volume and pan.
            if (trackBuf.size < frames * 2) trackBuf = FloatArray(frames * 2)
            val tb = trackBuf
            java.util.Arrays.fill(tb, 0, frames * 2, 0f)
            for (clip in track.clips) mixClip(clip, at, frames, tb, clip.gain, clip.gain)
            for (p in pedals) fx.getOrPut(p) { PedalFx(p.kind) }.process(tb, frames, p, at, fpb)
            for (n in 0 until frames) {
                out[2 * n] += tb[2 * n] * gl
                out[2 * n + 1] += tb[2 * n + 1] * gr
            }
        }
        if (fx.size > 64) fx.keys.retainAll(desk.flatMap { it.pedals }.toSet()) // forget pedals taken away
        if (duck != null) for (n in 0 until frames) {
            mixOut[2 * n] += musicBuf[2 * n] * duck[n]
            mixOut[2 * n + 1] += musicBuf[2 * n + 1] * duck[n]
        }
        for (i in mixOut.indices) mixOut[i] = softClip(mixOut[i])
        return mixOut
    }

    /** How far the music is dipped at the end of the last block (1 = not at all), for the screen. */
    val dipNow: Float get() = ducker?.gain ?: 1f

    private fun mixClip(clip: Clip, at: Long, frames: Int, out: FloatArray, gl: Float, gr: Float) {
        clip.pattern?.let { PatternPlay(song, clip, it).mix(at, frames, out, gl, gr, read); return }
        if (clip.frames < 4 || clip.off) return
        val fadeInF = clip.fadeIn * Song.RATE
        val fadeOutF = clip.fadeOut * Song.RATE
        val start = (clip.at * fpb).roundToLong()
        val pass = clip.passFrames(song)
        val end = start + (pass * clip.repeats).roundToLong()
        val a = maxOf(at, start)
        val z = minOf(at + frames, end)
        if (z <= a) return
        val speed = clip.speed(song)
        var t = a
        while (t < z) {
            val k = floor((t - start) / pass)
            val passStart = start + k * pass
            val segEnd = minOf(z, ceil(passStart + pass).toLong()).coerceAtLeast(t + 1)
            val count = (segEnd - t).toInt()
            val p0 = (t - passStart) * speed
            val srcA = floor(p0).toLong() - 1
            val srcLen = ceil(count * speed).toInt() + 4
            val data = read(clip.file, clip.startFrame + srcA, srcLen)
            for (i in 0 until count) {
                val p = p0 + i * speed - srcA
                val idx = p.toInt()
                val fr = (p - idx).toFloat()
                val inPass = t + i - passStart
                var g = minOf(1.0, inPass / fade, (pass - inPass) / fade).coerceAtLeast(0.0).toFloat()
                // Crossfades: equal-power curves, so two records crossing keep the same loudness.
                if (fadeInF > 0 && inPass < fadeInF) g *= sin(inPass / fadeInF * Math.PI / 2).toFloat()
                if (fadeOutF > 0 && pass - inPass < fadeOutF) g *= sin((pass - inPass) / fadeOutF * Math.PI / 2).coerceAtLeast(0.0).toFloat()
                if (g <= 0f) continue
                val o = ((t + i - at) * 2).toInt()
                for (c in 0 until 2) {
                    val s = hermite(sample(data, idx - 1, c), sample(data, idx, c), sample(data, idx + 1, c), sample(data, idx + 2, c), fr)
                    out[o + c] += s * g * (if (c == 0) gl else gr)
                }
            }
            t = segEnd
        }
    }

    private fun sample(data: FloatArray, i: Int, c: Int): Float {
        val n = data.size / 2
        if (n == 0) return 0f
        return data[i.coerceIn(0, n - 1) * 2 + c]
    }

    companion object {
        fun hermite(xm1: Float, x0: Float, x1: Float, x2: Float, t: Float): Float {
            val c = (x1 - xm1) * 0.5f
            val v = x0 - x1
            val w = c + v
            val a = w + v + (x2 - x0) * 0.5f
            val b = w + a
            return (((a * t) - b) * t + c) * t + x0
        }

        /** Leaves everything below 0.9 alone and rounds off the rest, as the sound engine does. */
        fun softClip(x: Float): Float {
            val a = kotlin.math.abs(x)
            if (a <= 0.9f) return x
            val y = 0.9f + 0.1f * tanh((a - 0.9f) / 0.1f).toFloat()
            return if (x < 0) -y else y
        }
    }
}
