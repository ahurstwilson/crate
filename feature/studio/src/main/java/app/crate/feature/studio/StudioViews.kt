package app.crate.feature.studio

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Plays a [SongRender] through the phone's audio (headphones, or the 2i2 if it's the output).
 * [positionFrames] is where it is now.
 */
class SongPlayer {
    @Volatile private var track: AudioTrack? = null
    @Volatile private var running = false
    private var worker: Thread? = null
    @Volatile private var startFrame = 0L

    val isPlaying: Boolean get() = running

    val positionFrames: Long get() {
        val t = track ?: return startFrame
        return startFrame + (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL)
    }

    fun play(render: SongRender, from: Long, onDone: () -> Unit) {
        stop()
        startFrame = from.coerceIn(0, render.length)
        val rate = Song.RATE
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
        worker = thread(name = "song-play") {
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
                if (running) {
                    val end = at - startFrame
                    while (running && (t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) < end) Thread.sleep(20)
                }
            } catch (e: Throwable) {
                Log.e(SongStore.TAG, "Playback stopped", e)
            } finally {
                val finished = running
                running = false
                if (finished) onDone()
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
 * The song's tracks as lanes, one under another, with their clips as blocks along a bar ruler.
 * Tap a clip to pick it; tap an empty spot to pick that track and put the cursor there (where
 * playing starts and new clips go). Hold a clip, then drag it left or right to move it (it lands
 * on a bar, or a beat when [snapBeats] is 1). Drag elsewhere to scroll; pinch to zoom.
 */
@SuppressLint("ClickableViewAccessibility")
class TimelineView(context: Context) : View(context) {
    interface Listener {
        fun onPickClip(track: Int, clip: Int)
        fun onPickSpot(track: Int, beat: Double)
        fun onMoveClip(track: Int, clip: Int, toBeat: Double)
    }

    var listener: Listener? = null
    var song: Song = Song()
        set(v) { field = v; requestLayout(); invalidate() }
    var pickedTrack = 0
        set(v) { field = v; invalidate() }
    var pickedClip = -1
        set(v) { field = v; invalidate() }
    /** Where playing starts and new clips go, in beats. */
    var cursor = 0.0
        set(v) { field = v; invalidate() }
    /** Where it's playing, in beats, or -1. */
    var playhead = -1.0
        set(v) { if (abs(v - field) > 0.005) { field = v; follow(v); invalidate() } }
    /** Moving clips lands them on whole bars (4) or beats (1). */
    var snapBeats = 4.0

    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * density; typeface = Typeface.DEFAULT_BOLD; color = 0xFFFFFFFF.toInt() }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10 * density; color = 0x99FFFFFF.toInt() }
    private val rulerH = 20 * density
    private val laneH = 56 * density

    /** Beats across the screen, and the beat at its left edge. */
    private var beatsShown = 64.0
    private var viewStart = 0.0

    override fun onMeasure(w: Int, h: Int) {
        val lanes = maxOf(1, song.tracks.size)
        setMeasuredDimension(MeasureSpec.getSize(w), (rulerH + lanes * laneH + 4 * density).roundToInt())
    }

    private val pxPerBeat: Float get() = if (width == 0) 1f else (width / beatsShown).toFloat()
    private fun xOf(beat: Double) = ((beat - viewStart) * pxPerBeat).toFloat()
    private fun beatAt(x: Float) = viewStart + x / pxPerBeat
    private fun laneAt(y: Float) = floor((y - rulerH) / laneH).toInt()

    /** Shows the whole song (at least 16 bars). */
    fun fitAll() {
        beatsShown = maxOf(song.beatsPerBar * 16.0, song.beats * 1.1)
        viewStart = 0.0
        invalidate()
    }

    fun zoomBy(factor: Float, aroundX: Float = width / 2f) {
        val at = beatAt(aroundX)
        beatsShown = (beatsShown / factor).coerceIn(song.beatsPerBar.toDouble(), 2000.0)
        viewStart = (at - aroundX / pxPerBeat).coerceAtLeast(0.0)
        invalidate()
    }

    /** Keeps the playhead on screen while playing. */
    private fun follow(beat: Double) {
        if (beat < 0) return
        if (beat < viewStart || beat > viewStart + beatsShown * 0.9) viewStart = maxOf(0.0, beat - beatsShown * 0.1)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val bpb = song.beatsPerBar
        // Ruler: bar numbers, spaced so they don't crowd.
        val barPx = pxPerBeat * bpb
        val every = listOf(1, 2, 4, 8, 16, 32, 64, 128, 256).firstOrNull { it * barPx >= 36 * density } ?: 512
        var bar = (floor(viewStart / bpb).toInt() / every) * every
        while (true) {
            val x = xOf(bar * bpb.toDouble())
            if (x > w) break
            if (x >= 0) {
                canvas.drawText("${bar + 1}", x + 2 * density, rulerH - 6 * density, small)
                paint.color = 0x22FFFFFF
                paint.strokeWidth = 1f
                canvas.drawLine(x, rulerH, x, height.toFloat(), paint)
            }
            bar += every
        }
        // Lanes and clips.
        for ((ti, t) in song.tracks.withIndex()) {
            val top = rulerH + ti * laneH
            paint.style = Paint.Style.FILL
            paint.color = if (ti == pickedTrack) 0x22FFFFFF else 0x0FFFFFFF
            canvas.drawRect(0f, top + 1, w, top + laneH - 1, paint)
            val muted = t.mute || (song.tracks.any { it.solo } && !t.solo)
            for ((ci, c) in t.clips.withIndex()) {
                val a = xOf(c.at)
                val z = xOf(c.end(song))
                if (z < 0 || a > w) continue
                val r = RectF(a + 1, top + 4 * density, z - 1, top + laneH - 4 * density)
                paint.style = Paint.Style.FILL
                paint.color = colour(ti)
                paint.alpha = if (muted) 70 else 230
                canvas.drawRoundRect(r, 6 * density, 6 * density, paint)
                // Where each repeat starts.
                if (c.repeats > 1) {
                    paint.color = 0x88FFFFFF.toInt()
                    paint.strokeWidth = 1.5f * density
                    val pass = c.beatsPerPass(song)
                    for (k in 1 until c.repeats) {
                        val x = xOf(c.at + k * pass)
                        canvas.drawLine(x, r.top + 6 * density, x, r.bottom - 6 * density, paint)
                    }
                }
                if (ti == pickedTrack && ci == pickedClip) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 3 * density
                    paint.color = 0xFFFFFFFF.toInt()
                    canvas.drawRoundRect(r, 6 * density, 6 * density, paint)
                }
                val text = if (c.repeats > 1) "${c.name} ×${c.repeats}" else c.name
                canvas.save()
                canvas.clipRect(r)
                canvas.drawText(text, maxOf(r.left, 0f) + 4 * density, r.top + 16 * density, label)
                canvas.restore()
            }
            canvas.drawText(t.name, 4 * density, top + laneH - 6 * density, small)
        }
        // Cursor (amber) and playhead (red).
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFB300.toInt()
        val cx = xOf(cursor)
        canvas.drawRect(cx - 1 * density, 0f, cx + 1 * density, height.toFloat(), paint)
        if (playhead >= 0) {
            paint.color = 0xFFFF5252.toInt()
            val x = xOf(playhead)
            canvas.drawRect(x - 1.5f * density, 0f, x + 1.5f * density, height.toFloat(), paint)
        }
        if (dragging) {
            paint.color = 0xFFFFFFFF.toInt()
            val x = xOf(dragTo)
            canvas.drawRect(x - 2 * density, rulerH, x + 2 * density, height.toFloat(), paint)
        }
    }

    // ---------------------------------------------------------------- touch

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val main = Handler(Looper.getMainLooper())
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var scrolling = false
    private var scaling = false
    private var dragging = false
    private var dragTrack = -1
    private var dragClip = -1
    private var dragOffset = 0.0
    private var dragTo = 0.0

    private val hold = Runnable {
        val (t, c) = clipAt(downX, downY)
        if (c < 0) return@Runnable
        dragging = true
        dragTrack = t; dragClip = c
        dragOffset = beatAt(downX) - song.tracks[t].clips[c].at
        dragTo = song.tracks[t].clips[c].at
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { scaling = true; main.removeCallbacks(hold); return true }
        override fun onScale(d: ScaleGestureDetector): Boolean { zoomBy(d.scaleFactor, d.focusX); return true }
    })

    private fun clipAt(x: Float, y: Float): Pair<Int, Int> {
        val t = laneAt(y)
        if (t !in song.tracks.indices) return -1 to -1
        val beat = beatAt(x)
        val c = song.tracks[t].clips.indexOfLast { beat >= it.at && beat < it.end(song) }
        return t to c
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scale.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = e.x; downY = e.y; lastX = e.x
                scrolling = false; scaling = false; dragging = false
                main.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (scaling) return true
                if (dragging) {
                    val raw = beatAt(e.x) - dragOffset
                    dragTo = (Math.round(raw / snapBeats) * snapBeats).coerceAtLeast(0.0)
                    invalidate()
                } else if (scrolling || abs(e.x - downX) > slop || abs(e.y - downY) > slop) {
                    main.removeCallbacks(hold)
                    if (!scrolling && abs(e.y - downY) > abs(e.x - downX)) {
                        // Mostly up and down: let the page scroll instead.
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return false
                    }
                    scrolling = true
                    viewStart = (viewStart - (e.x - lastX) / pxPerBeat).coerceAtLeast(0.0)
                    invalidate()
                }
                lastX = e.x
            }
            MotionEvent.ACTION_UP -> {
                main.removeCallbacks(hold)
                when {
                    dragging -> {
                        dragging = false
                        invalidate()
                        listener?.onMoveClip(dragTrack, dragClip, dragTo)
                    }
                    !scrolling && !scaling -> {
                        val (t, c) = clipAt(e.x, e.y)
                        if (t >= 0 && c >= 0) listener?.onPickClip(t, c)
                        else if (t >= 0) {
                            val beat = (Math.round(beatAt(e.x) / snapBeats) * snapBeats).coerceAtLeast(0.0)
                            listener?.onPickSpot(t, beat)
                        }
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> { main.removeCallbacks(hold); dragging = false; invalidate() }
        }
        return true
    }

    companion object {
        /** One colour per track. */
        fun colour(track: Int): Int {
            val palette = intArrayOf(0xFF3F6FD8.toInt(), 0xFF2E9E6A.toInt(), 0xFFC0563A.toInt(), 0xFF8E5BC8.toInt(),
                0xFFB8892E.toInt(), 0xFF2B8FA6.toInt(), 0xFFB0457A.toInt(), 0xFF6A7A2E.toInt())
            return palette[Math.floorMod(track, palette.size)]
        }
    }
}
