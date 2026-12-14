package app.crate.feature.editor

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * One edit: the Editor's part of a project file (Project.data, tool "edit").
 *
 *   <your folder>/Projects/<name>/
 *       project.json       name, dates, and this (where the track came from, its beat grid, its sections, your edit)
 *       audio/source.wav   the track as it was: a copy, never changed
 *
 * Everything is measured in beats of the original track, on its beat grid: beat 0 is the first
 * downbeat ([firstBeat] frames in), and each beat is [framesPerBeat] long. Your edit is a list of
 * [Block]s, each a stretch of the original, played one after the other.
 */
class Edit(
    var file: String = FILE,
    var sampleRate: Int = 48_000,
    var frames: Long = 0,
    /** Where it came from: a recording (with the track playing then), or a file. */
    var fromKind: String = "",
    var fromName: String = "",
    var fromFolder: String = "",
    var fromStartMs: Long = 0,
    var what: String = "",
    var bpm: Double = 120.0,
    /** Where the first downbeat is, in frames (can be after some lead-in). */
    var firstBeat: Long = 0,
    var beatsPerBar: Int = 4,
    /** The original's sections, as found (and renamed or adjusted). */
    val sections: MutableList<Section> = ArrayList(),
    /** Your edit. */
    val blocks: MutableList<Block> = ArrayList(),
    /** Fade in at the start and out at the end of the edit, in beats (0 = none). */
    var fadeInBeats: Double = 0.0,
    var fadeOutBeats: Double = 0.0,
) {
    val framesPerBeat: Double get() = sampleRate * 60.0 / bpm
    val framesPerBar: Double get() = framesPerBeat * beatsPerBar

    /** The original's frame at [beat] (may be before 0 or past the end: reading there gives silence). */
    fun frameAt(beat: Double): Long = (firstBeat + beat * framesPerBeat).roundToLong()

    /** The beat at [frame] of the original. */
    fun beatAt(frame: Long): Double = (frame - firstBeat) / framesPerBeat

    /** The original runs from this beat (negative if there's a lead-in before the first downbeat) … */
    val firstSourceBeat: Double get() = beatAt(0)
    /** … to this one. */
    val lastSourceBeat: Double get() = beatAt(frames)

    /** The edit's length in beats. */
    val beats: Double get() = blocks.sumOf { it.beats }

    /** Where each block starts in the edit, in beats. */
    fun starts(): List<Double> {
        var at = 0.0
        return blocks.map { b -> at.also { at += b.beats } }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("formatVersion", 1)
        .put("file", file).put("sampleRate", sampleRate).put("frames", frames)
        .put("fromKind", fromKind).put("fromName", fromName).put("fromFolder", fromFolder).put("fromStartMs", fromStartMs).put("what", what)
        .put("bpm", bpm).put("firstBeat", firstBeat).put("beatsPerBar", beatsPerBar)
        .put("sections", JSONArray().apply { sections.forEach { put(it.toJson()) } })
        .put("blocks", blocksJson())
        .put("fadeInBeats", fadeInBeats).put("fadeOutBeats", fadeOutBeats)

    fun blocksJson(): JSONArray = JSONArray().apply { blocks.forEach { put(it.toJson()) } }

    fun setBlocks(a: JSONArray) {
        blocks.clear()
        for (i in 0 until a.length()) blocks += Block.fromJson(a.getJSONObject(i))
    }

    companion object {
        const val TOOL = "edit"
        const val FILE = "source.wav"
        const val RECORDING = "recording"
        const val FILE_KIND = "file"

        fun fromJson(o: JSONObject) = Edit(
            file = o.optString("file", FILE),
            sampleRate = o.optInt("sampleRate", 48_000),
            frames = o.optLong("frames"),
            fromKind = o.optString("fromKind"), fromName = o.optString("fromName"), fromFolder = o.optString("fromFolder"),
            fromStartMs = o.optLong("fromStartMs"), what = o.optString("what"),
            bpm = o.optDouble("bpm", 120.0), firstBeat = o.optLong("firstBeat"), beatsPerBar = o.optInt("beatsPerBar", 4),
            sections = o.optJSONArray("sections").let { a -> if (a == null) ArrayList() else MutableList(a.length()) { Section.fromJson(a.getJSONObject(it)) } },
            blocks = o.optJSONArray("blocks").let { a -> if (a == null) ArrayList() else MutableList(a.length()) { Block.fromJson(a.getJSONObject(it)) } },
            fadeInBeats = o.optDouble("fadeInBeats", 0.0), fadeOutBeats = o.optDouble("fadeOutBeats", 0.0),
        )

        fun fromData(s: String) = fromJson(JSONObject(s))
    }
}

/** A section of the original: from beat [start], [beats] long, with a name ("Intro", "Break", "A"). */
class Section(var start: Double, var beats: Double, var name: String) {
    val end: Double get() = start + beats
    fun toJson(): JSONObject = JSONObject().put("start", start).put("beats", beats).put("name", name)
    companion object {
        fun fromJson(o: JSONObject) = Section(o.optDouble("start"), o.optDouble("beats"), o.optString("name"))
    }
}

/**
 * A stretch of the original in your edit: from beat [start], [beats] long. [crossfadeBeats] is
 * how long the join into it overlaps the block before (0 = a quick 10 ms one so it doesn't click).
 */
class Block(var start: Double, var beats: Double, var name: String, var crossfadeBeats: Double = 0.0) {
    val end: Double get() = start + beats
    fun copy() = Block(start, beats, name, crossfadeBeats)
    fun toJson(): JSONObject = JSONObject().put("start", start).put("beats", beats).put("name", name).put("crossfadeBeats", crossfadeBeats)
    companion object {
        fun fromJson(o: JSONObject) = Block(o.optDouble("start"), o.optDouble("beats"), o.optString("name"), o.optDouble("crossfadeBeats", 0.0))
    }
}

/**
 * Plays an edit: works out, for any stretch of the edit, which bits of the original to read and
 * how to blend them. Joins overlap evenly either side (half the crossfade before, half after), so
 * the edit keeps its length and stays on the grid. Plain Kotlin, so it can be tested.
 */
class EditRender(private val edit: Edit, private val channels: Int, private val read: (start: Long, frames: Int) -> FloatArray) {
    private val fpb = edit.framesPerBeat
    private val short = edit.sampleRate / 100 // 10 ms, the quick join
    private val starts = edit.starts()
    val length: Long = (edit.beats * fpb).roundToLong()

    /** [frames] frames of the edit from [at], interleaved. */
    fun render(at: Long, frames: Int): FloatArray {
        val out = FloatArray(frames * channels)
        val end = at + frames
        for ((i, b) in edit.blocks.withIndex()) {
            val outStart = (starts[i] * fpb).roundToLong()
            val outEnd = ((starts[i] + b.beats) * fpb).roundToLong()
            val fadeIn = if (i == 0) 0L else xfade(b)
            val fadeOut = if (i + 1 < edit.blocks.size) xfade(edit.blocks[i + 1]) else 0L
            val from = outStart - fadeIn / 2
            val to = outEnd + fadeOut / 2
            if (to <= at || from >= end) continue
            val a = maxOf(from, at)
            val z = minOf(to, end)
            // The original's frame that plays at the block's start.
            val src0 = edit.frameAt(b.start)
            val data = read(src0 + (a - outStart), (z - a).toInt())
            for (f in 0 until (z - a).toInt()) {
                val t = a + f
                var g = 1.0
                if (fadeIn > 0 && t < from + fadeIn) g *= curve((t - from).toDouble() / fadeIn, fadeIn)
                if (fadeOut > 0 && t >= to - fadeOut) g *= curve((to - t).toDouble() / fadeOut, fadeOut)
                val o = ((t - at) * channels).toInt()
                val d = f * channels
                if (d + channels > data.size) break
                for (c in 0 until channels) out[o + c] += (data[d + c] * g).toFloat()
            }
        }
        applyEdgeFades(out, at, frames)
        return out
    }

    private fun xfade(b: Block): Long = maxOf(short.toLong(), (b.crossfadeBeats * fpb).roundToLong())

    /** Short joins are straight lines; long ones equal-power, so the level doesn't dip in the middle. */
    private fun curve(x: Double, len: Long): Double {
        val v = x.coerceIn(0.0, 1.0)
        return if (len <= short) v else sin(v * PI / 2)
    }

    private fun applyEdgeFades(out: FloatArray, at: Long, frames: Int) {
        val fin = (edit.fadeInBeats * fpb).roundToLong()
        val fout = (edit.fadeOutBeats * fpb).roundToLong()
        if (fin <= 0 && fout <= 0) return
        for (f in 0 until frames) {
            val t = at + f
            var g = 1.0
            if (fin > 0 && t < fin) g = sin(t.toDouble() / fin * PI / 2)
            if (fout > 0 && t > length - fout) g *= ((length - t).toDouble() / fout).coerceIn(0.0, 1.0)
            if (g != 1.0) for (c in 0 until channels) out[f * channels + c] = (out[f * channels + c] * g).toFloat()
        }
    }
}
