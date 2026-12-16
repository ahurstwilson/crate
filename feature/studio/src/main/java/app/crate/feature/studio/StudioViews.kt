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
import app.crate.core.ui.Look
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
        worker = thread(name = "song-play") {
            var at = startFrame
            val block = 4096
            try {
                render.prepare()
                if (!running) return@thread
                t.play()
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
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * density; typeface = Typeface.DEFAULT_BOLD; color = Look.text }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10 * density; color = Look.help }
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
                val mark = if (song.show != null) {
                    val sec = (bar * bpb * 60.0 / song.bpm).toLong()
                    "%d:%02d".format(sec / 60, sec % 60)
                } else "${bar + 1}"
                canvas.drawText(mark, x + 2 * density, rulerH - 6 * density, small)
                paint.color = Look.line
                paint.strokeWidth = 1f
                canvas.drawLine(x, rulerH, x, height.toFloat(), paint)
            }
            bar += every
        }
        // Lanes and clips.
        for ((ti, t) in song.tracks.withIndex()) {
            val top = rulerH + ti * laneH
            paint.style = Paint.Style.FILL
            paint.color = if (ti == pickedTrack) Look.control else Look.well
            canvas.drawRect(0f, top + 1, w, top + laneH - 1, paint)
            val muted = t.mute || (song.tracks.any { it.solo } && !t.solo)
            // Older takes (off) first, so the ones playing are drawn on top.
            for ((ci, c) in t.clips.withIndex().sortedBy { if (it.value.off) 0 else 1 }) {
                val a = xOf(c.at)
                val z = xOf(c.end(song))
                if (z < 0 || a > w) continue
                val r = RectF(a + 1, top + 4 * density, z - 1, top + laneH - 4 * density)
                paint.style = Paint.Style.FILL
                paint.color = if (c.off) Look.dim else colour(ti)
                paint.alpha = if (muted || c.off) 70 else 230
                canvas.drawRoundRect(r, 6 * density, 6 * density, paint)
                // Crossfades: a darker wedge where it fades in and out.
                if (c.fadeIn > 0.5 || c.fadeOut > 0.5) {
                    paint.color = Look.alpha(Look.bg, 0x66)
                    val inPx = (xOf(c.at + c.fadeIn * song.bpm / 60) - a).toFloat()
                    val outPx = (z - xOf(c.end(song) - c.fadeOut * song.bpm / 60)).toFloat()
                    val path = android.graphics.Path()
                    if (inPx > 2) { path.moveTo(r.left, r.top); path.lineTo(r.left + inPx, r.top); path.lineTo(r.left, r.bottom); path.close() }
                    if (outPx > 2) { path.moveTo(r.right, r.top); path.lineTo(r.right - outPx, r.top); path.lineTo(r.right, r.bottom); path.close() }
                    canvas.drawPath(path, paint)
                }
                // Where each repeat starts.
                if (c.repeats > 1) {
                    paint.color = Look.alpha(Look.text, 0x88)
                    paint.strokeWidth = 1.5f * density
                    val pass = c.beatsPerPass(song)
                    for (k in 1 until c.repeats) {
                        val x = xOf(c.at + k * pass)
                        canvas.drawLine(x, r.top + 6 * density, x, r.bottom - 6 * density, paint)
                    }
                }
                // A pattern: a small mark for each step with a hit.
                c.pattern?.let { p ->
                    val n = p.steps(song)
                    val stepPx = pxPerBeat / 4
                    if (n > 0 && stepPx >= 1 * density) {
                        paint.color = Look.alpha(Look.text, 0xAA)
                        val y = r.bottom - 8 * density
                        for (k in 0 until c.repeats) for (s in 0 until n) {
                            if (!p.startsAt(s)) continue
                            val x = xOf(c.at + (k * n + s) / 4.0)
                            if (x < r.left || x > r.right) continue
                            canvas.drawRect(x + stepPx * 0.2f, y - 6 * density, x + stepPx * 0.8f, y, paint)
                        }
                    }
                }
                if (ti == pickedTrack && ci == pickedClip) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 3 * density
                    paint.color = Look.text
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
        paint.color = Look.amber
        val cx = xOf(cursor)
        canvas.drawRect(cx - 1 * density, 0f, cx + 1 * density, height.toFloat(), paint)
        if (playhead >= 0) {
            paint.color = Look.playhead
            val x = xOf(playhead)
            canvas.drawRect(x - 1.5f * density, 0f, x + 1.5f * density, height.toFloat(), paint)
        }
        if (dragging) {
            paint.color = Look.text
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
        val clips = song.tracks[t].clips
        val c = clips.indexOfLast { beat >= it.at && beat < it.end(song) && !it.off }.takeIf { it >= 0 }
            ?: clips.indexOfLast { beat >= it.at && beat < it.end(song) }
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
            val palette = Look.lanes
            return palette[Math.floorMod(track, palette.size)]
        }
    }
}

/**
 * A pad pattern's step grid, one bar at a time ([bar]): one row per pad, 16 squares per bar.
 * Tap a square to switch a hit on or off; drag along to do the same to more squares. Tap a pad's
 * name (left) to hear it and pick that row. The columns that start a beat are a little brighter.
 */
@SuppressLint("ClickableViewAccessibility")
class PatternView(context: Context) : View(context) {
    interface Listener {
        /** Before the first change of a tap or drag (for Undo). */
        fun onEditStart()
        fun onStep(row: Int, step: Int, on: Boolean)
        fun onRowTap(row: Int)
    }

    var listener: Listener? = null
    var pattern: Pattern? = null
        set(v) { field = v; requestLayout(); invalidate() }
    var stepsPerBar = 16
    /** The bar shown, from 0. */
    var bar = 0
        set(v) { field = v; invalidate() }
    var pickedRow = 0
        set(v) { field = v; invalidate() }
    var colour = Look.lanes[0]
    /** The step playing now (across all bars), or -1. */
    var playStep = -1
        set(v) { if (v != field) { field = v; invalidate() } }

    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * density; typeface = Typeface.DEFAULT_BOLD; color = Look.text }
    private val labelW = 44 * density
    private val rowH = 34 * density

    override fun onMeasure(w: Int, h: Int) {
        val rows = maxOf(1, pattern?.rows?.size ?: 1)
        setMeasuredDimension(MeasureSpec.getSize(w), (rows * rowH + 2 * density).roundToInt())
    }

    private val cellW: Float get() = (width - labelW) / stepsPerBar

    override fun onDraw(canvas: Canvas) {
        val p = pattern ?: return
        val rows = p.rows
        val gap = 2 * density
        for ((ri, row) in rows.withIndex()) {
            val top = ri * rowH
            paint.style = Paint.Style.FILL
            paint.color = if (ri == pickedRow) Look.alpha(Look.text, 0x33) else Look.alpha(Look.text, 0x14)
            canvas.drawRoundRect(RectF(0f, top + gap, labelW - gap, top + rowH - gap), 4 * density, 4 * density, paint)
            canvas.drawText(row.name, 6 * density, top + rowH / 2 + 4 * density, label)
            for (s in 0 until stepsPerBar) {
                val step = bar * stepsPerBar + s
                val x = labelW + s * cellW
                val r = RectF(x + gap / 2, top + gap, x + cellW - gap / 2, top + rowH - gap)
                val on = row.hit(step)
                paint.color = when {
                    on -> colour
                    s % 4 == 0 -> Look.alpha(Look.text, 0x33)
                    else -> Look.alpha(Look.text, 0x1A)
                }
                if (on && row.volume <= 0f) paint.alpha = 90
                canvas.drawRoundRect(r, 3 * density, 3 * density, paint)
                if (step == playStep) {
                    paint.color = Look.alpha(Look.playhead, 0x66)
                    canvas.drawRoundRect(r, 3 * density, 3 * density, paint)
                }
            }
        }
    }

    private var painting = false
    private var paintOn = true
    private var lastCell = -1 to -1

    private fun cellAt(x: Float, y: Float): Pair<Int, Int> {
        val rows = pattern?.rows?.size ?: 0
        val r = floor(y / rowH).toInt()
        if (r !in 0 until rows) return -1 to -1
        if (x < labelW) return r to -1
        return r to floor((x - labelW) / cellW).toInt().coerceIn(0, stepsPerBar - 1)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val p = pattern ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val (r, s) = cellAt(e.x, e.y)
                if (r < 0) return false
                if (s < 0) { listener?.onRowTap(r); return true }
                parent?.requestDisallowInterceptTouchEvent(true)
                painting = true
                val step = bar * stepsPerBar + s
                paintOn = !p.rows[r].hit(step)
                listener?.onEditStart()
                listener?.onStep(r, step, paintOn)
                lastCell = r to s
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> if (painting) {
                val (r, s) = cellAt(e.x, e.y)
                if (r >= 0 && s >= 0 && (r to s) != lastCell) {
                    lastCell = r to s
                    val step = bar * stepsPerBar + s
                    if (p.rows[r].hit(step) != paintOn) { listener?.onStep(r, step, paintOn); invalidate() }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> painting = false
        }
        return true
    }
}

/**
 * A tune's grid, one bar at a time ([bar]): one row per note of the note set, highest at the top,
 * [ROWS] rows from [low] up (two octaves). Home notes are tinted blue, as in the Sampler's Notes
 * mode. Tap a square to put a note there ([newLength] squares long); drag along the row from an
 * empty square to make it as long as the drag. Tap a note to take it away. Chord notes show their
 * other two notes fainter. Tap a row's label to hear that note.
 */
@SuppressLint("ClickableViewAccessibility")
class TuneView(context: Context) : View(context) {
    interface Listener {
        fun onAdd(note: TuneNote)
        fun onRemove(note: TuneNote)
        fun onRowTap(degree: Int)
    }

    var listener: Listener? = null
    var tune: Tune? = null
        set(v) { field = v; invalidate() }
    var stepsPerBar = 16
    /** How many steps the pattern has in all (notes are kept inside it). */
    var totalSteps = 16
    var bar = 0
        set(v) { field = v; invalidate() }
    /** The lowest note-set step shown (0 = the home note). */
    var low = 0
        set(v) { field = v; invalidate() }
    var newLength = 2
    /** New notes' chord shape ([Notes.SHAPES]), or −1 for single notes. */
    var chordShape = -1
    var colour = Look.lanes[0]
    var playStep = -1
        set(v) { if (v != field) { field = v; invalidate() } }

    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * density; typeface = Typeface.DEFAULT_BOLD; color = Look.text }
    private val labelW = 44 * density
    private val rowH = 26 * density

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (ROWS * rowH + 2 * density).roundToInt())

    private val cellW: Float get() = (width - labelW) / stepsPerBar

    private fun degreeOf(row: Int) = low + (ROWS - 1 - row)
    private fun rowOf(degree: Int) = ROWS - 1 - (degree - low)

    override fun onDraw(canvas: Canvas) {
        val t = tune ?: return
        val gap = 2 * density
        for (row in 0 until ROWS) {
            val d = degreeOf(row)
            val top = row * rowH
            val home = Math.floorMod(d, 7) == 0
            paint.style = Paint.Style.FILL
            paint.color = if (home) Look.alpha(Look.blue, 0x55) else Look.alpha(Look.text, 0x14)
            canvas.drawRoundRect(RectF(0f, top + gap / 2, labelW - gap, top + rowH - gap / 2), 4 * density, 4 * density, paint)
            if (home) canvas.drawText("home", 6 * density, top + rowH / 2 + 4 * density, label)
            for (s in 0 until stepsPerBar) {
                val x = labelW + s * cellW
                paint.color = when {
                    bar * stepsPerBar + s == playStep -> Look.alpha(Look.playhead, 0x55)
                    home -> if (s % 4 == 0) Look.alpha(Look.blue, 0x40) else Look.alpha(Look.blue, 0x28)
                    s % 4 == 0 -> Look.alpha(Look.text, 0x2E)
                    else -> Look.alpha(Look.text, 0x14)
                }
                canvas.drawRect(x + gap / 2, top + gap / 2, x + cellW - gap / 2, top + rowH - gap / 2, paint)
            }
        }
        // Notes: the main note solid, a chord's others fainter.
        val from = bar * stepsPerBar
        val until = from + stepsPerBar
        for (n in t.notes + listOfNotNull(pending)) {
            if (n.step >= until || n.step + n.length <= from) continue
            val a = maxOf(n.step, from) - from
            val b = minOf(n.step + n.length, until) - from
            for ((i, d) in t.degrees(n).withIndex()) {
                val row = rowOf(d)
                if (row !in 0 until ROWS) continue
                val top = row * rowH
                paint.color = colour
                paint.alpha = if (n === pending) 150 else if (i == 0) 255 else 110
                val r = RectF(labelW + a * cellW + gap / 2, top + gap, labelW + b * cellW - gap / 2, top + rowH - gap)
                canvas.drawRoundRect(r, 4 * density, 4 * density, paint)
                if (i == 0 && n.step >= from) {
                    // A brighter mark where the note starts.
                    paint.color = Look.alpha(Look.text, 0xCC)
                    canvas.drawRect(r.left, r.top, r.left + 3 * density, r.bottom, paint)
                }
            }
        }
    }

    private var downRow = -1
    private var downStep = -1
    private var hitNote: TuneNote? = null
    private var pending: TuneNote? = null
    private var moved = false

    private fun cellAt(x: Float, y: Float): Pair<Int, Int> {
        val r = floor(y / rowH).toInt()
        if (r !in 0 until ROWS) return -1 to -1
        if (x < labelW) return r to -1
        return r to floor((x - labelW) / cellW).toInt().coerceIn(0, stepsPerBar - 1)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val t = tune ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val (r, s) = cellAt(e.x, e.y)
                if (r < 0) return false
                if (s < 0) { listener?.onRowTap(degreeOf(r)); return true }
                parent?.requestDisallowInterceptTouchEvent(true)
                downRow = r
                downStep = bar * stepsPerBar + s
                moved = false
                val d = degreeOf(r)
                hitNote = t.notes.lastOrNull { it.degree == d && it.covers(downStep) }
                pending = if (hitNote == null) TuneNote(downStep, d, 1, chordShape >= 0, maxOf(0, chordShape)) else null
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val p = pending ?: return true
                val (_, s) = cellAt(e.x, minOf(maxOf(e.y, 0f), ROWS * rowH - 1))
                if (s < 0) return true
                val end = bar * stepsPerBar + s
                if (end != downStep) moved = true
                val len = (end - downStep + 1).coerceIn(1, Tune.MAX_LENGTH)
                if (len != p.length) { pending = p.copy(length = len); invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                val p = pending
                val h = hitNote
                pending = null
                hitNote = null
                if (p != null) {
                    val len = (if (moved) p.length else newLength).coerceIn(1, maxOf(1, totalSteps - p.step))
                    listener?.onAdd(p.copy(length = len))
                } else if (h != null) listener?.onRemove(h)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { pending = null; hitNote = null; invalidate() }
        }
        return true
    }

    companion object {
        /** Two octaves of the note set. */
        const val ROWS = 15
        const val LOWEST = -14
        const val HIGHEST = 14
    }
}
