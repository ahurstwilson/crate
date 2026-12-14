package app.crate.feature.editor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import android.view.MotionEvent
import android.view.View
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Plays an [EditRender] through the phone's audio (headphones, or the 2i2 if it's the output).
 * [positionFrames] is where it is now.
 */
class EditPlayer(private val rate: Int) {
    @Volatile private var track: AudioTrack? = null
    @Volatile private var running = false
    private var worker: Thread? = null
    @Volatile private var startFrame = 0L
    @Volatile var length = 0L; private set

    val isPlaying: Boolean get() = running

    val positionFrames: Long get() {
        val t = track ?: return startFrame
        return startFrame + (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL)
    }

    fun play(render: EditRender, from: Long) {
        stop()
        startFrame = from.coerceIn(0, render.length)
        length = render.length
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(maxOf(minBuf * 2, rate / 5 * 8))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        running = true
        t.play()
        worker = thread(name = "edit-play") {
            var at = startFrame
            val block = 4096
            try {
                while (running && at < render.length) {
                    val n = minOf(block.toLong(), render.length - at).toInt()
                    val buf = render.render(at, n)
                    var off = 0
                    while (running && off < buf.size) {
                        val w = t.write(buf, off, buf.size - off, AudioTrack.WRITE_BLOCKING)
                        if (w < 0) { running = false; break }
                        off += w
                    }
                    at += n
                }
                // Let the last of it play out.
                if (running) {
                    val end = at - startFrame
                    while (running && (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < end) Thread.sleep(20)
                }
            } catch (e: Throwable) {
                Log.e(EditStore.TAG, "Playback stopped", e)
            } finally {
                running = false
            }
        }
    }

    fun stop() {
        running = false
        worker?.join(500)
        worker = null
        track?.let { t ->
            val pos = startFrame + (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL)
            runCatching { t.pause(); t.flush(); t.stop() }
            t.release()
            startFrame = pos
        }
        track = null
    }
}

/**
 * A row of blocks, widths by length in beats: the original's sections, or your edit. Tap to pick
 * one; with [canDrag], hold one and drag it left or right to move it. Bar numbers along the bottom.
 */
@SuppressLint("ClickableViewAccessibility")
class StripView(context: Context) : View(context) {
    class Item(val start: Double, val beats: Double, val name: String, val crossfade: Double = 0.0)

    interface Listener {
        fun onPick(index: Int)
        fun onMove(from: Int, to: Int) {}
        /** A tap at [beat] along the strip (from its own start), for "play from here". */
        fun onTapAt(beat: Double) {}
    }

    var listener: Listener? = null
    var canDrag = false
    var beatsPerBar = 4
    var items: List<Item> = emptyList()
        set(v) { field = v; invalidate() }
    var selected = -1
        set(v) { field = v; invalidate() }
    /** Where playing is, in beats from the strip's start, or -1. */
    var playhead = -1.0
        set(v) { if (abs(v - field) > 0.01) { field = v; invalidate() } }
    /** The strip's own start (beats): the original starts before 0 if it has a lead-in. */
    var origin = 0.0

    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * density; typeface = Typeface.DEFAULT_BOLD }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10 * density; color = 0x99FFFFFF.toInt() }
    private var dragFrom = -1
    private var dragX = 0f
    private var downX = 0f
    private var downAt = 0L

    init { minimumHeight = (84 * density).toInt() }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), (84 * density).toInt())
    }

    private val total: Double get() = items.sumOf { it.beats }.coerceAtLeast(1.0)
    private fun xOf(beat: Double) = (beat / total * width).toFloat()

    private fun indexAt(x: Float): Int {
        var at = 0.0
        val beat = x / width * total
        for ((i, it) in items.withIndex()) { if (beat < at + it.beats) return i; at += it.beats }
        return items.size - 1
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val barH = h - 18 * density
        var at = 0.0
        for ((i, it) in items.withIndex()) {
            val r = RectF(xOf(at) + 1, 2f, xOf(at + it.beats) - 1, barH)
            paint.style = Paint.Style.FILL
            paint.color = colour(it.name)
            if (i == dragFrom) paint.alpha = 90
            canvas.drawRoundRect(r, 6 * density, 6 * density, paint)
            if (it.crossfade > 0) {
                // A slope at the start for a long join.
                paint.color = 0x66FFFFFF
                val w = xOf(at + it.crossfade / 2) - xOf(at)
                canvas.drawRect(r.left, r.top, r.left + w, r.bottom, paint)
            }
            if (i == selected) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3 * density
                paint.color = 0xFFFFFFFF.toInt()
                canvas.drawRoundRect(r, 6 * density, 6 * density, paint)
            }
            label.color = 0xFFFFFFFF.toInt()
            val text = it.name
            if (label.measureText(text) < r.width() - 6 * density) canvas.drawText(text, r.left + 4 * density, r.top + 16 * density, label)
            else if (r.width() > 14 * density) canvas.drawText(text.take(1), r.left + 3 * density, r.top + 16 * density, label)
            at += it.beats
        }
        // Bar numbers every 8 (or 16, 32 when long).
        val bars = total / beatsPerBar
        val every = when { bars <= 48 -> 8; bars <= 128 -> 16; else -> 32 }
        var b = 0
        while (b * beatsPerBar <= total) {
            val x = xOf((b * beatsPerBar).toDouble())
            canvas.drawLine(x, barH, x, barH + 4 * density, small)
            canvas.drawText("${b + 1}", x + 2 * density, h - 3 * density, small)
            b += every
        }
        if (playhead >= 0) {
            paint.style = Paint.Style.FILL
            paint.color = 0xFFFF5252.toInt()
            val x = xOf(playhead)
            canvas.drawRect(x - 1.5f * density, 0f, x + 1.5f * density, barH, paint)
        }
        if (dragFrom >= 0) {
            paint.color = 0xFFFFFFFF.toInt()
            canvas.drawRect(dragX - 2 * density, 0f, dragX + 2 * density, barH, paint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (items.isEmpty()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downAt = e.eventTime
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (canDrag && dragFrom < 0 && e.eventTime - downAt > 350 && abs(e.x - downX) < 20 * density) {
                    dragFrom = indexAt(downX)
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                }
                if (dragFrom >= 0) { dragX = e.x; invalidate() }
                else if (abs(e.x - downX) > 30 * density) parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_UP -> {
                if (dragFrom >= 0) {
                    // Drop before the block under the finger (or at the end).
                    var to = indexAt(e.x)
                    var at = 0.0
                    for (i in 0 until to) at += items[i].beats
                    if (e.x > xOf(at + items[to].beats / 2)) to++
                    val from = dragFrom
                    dragFrom = -1
                    invalidate()
                    val dest = if (to > from) to - 1 else to
                    if (dest != from) listener?.onMove(from, dest)
                } else if (abs(e.x - downX) < 20 * density) {
                    listener?.onPick(indexAt(e.x))
                    listener?.onTapAt(e.x / width * total)
                }
            }
            MotionEvent.ACTION_CANCEL -> { dragFrom = -1; invalidate() }
        }
        return true
    }

    companion object {
        /** The same name, the same colour, so repeats of a section are easy to see. */
        fun colour(name: String): Int {
            val palette = intArrayOf(0xFF3F6FD8.toInt(), 0xFF2E9E6A.toInt(), 0xFFC0563A.toInt(), 0xFF8E5BC8.toInt(),
                0xFFB8892E.toInt(), 0xFF2B8FA6.toInt(), 0xFFB0457A.toInt(), 0xFF6A7A2E.toInt())
            val base = name.substringBefore(" ×").removePrefix("½ ").trim()
            return when (base) {
                "Intro", "Outro" -> 0xFF5A5A66.toInt()
                "Break" -> 0xFF3C4A5C.toInt()
                else -> palette[Math.floorMod(base.hashCode(), palette.size)]
            }
        }
    }
}
