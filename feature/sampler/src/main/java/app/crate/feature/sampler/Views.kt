package app.crate.feature.sampler

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import app.crate.core.ui.Look
import kotlin.math.abs

/** Pad colours for banks A–D, on the phone; Push 2 uses the nearest of its own (see [pushColour]). */
internal object BankColours {
    val screen get() = Look.banks
    fun of(pad: Int) = screen[(pad / Kit.BANK).coerceIn(0, 3)]
}

/**
 * The sample's waveform with its slices. Tap: play the slice there. Long-press: add a cut. Drag a
 * cut's tab (at the top): move it. Drag the selected slice's end tab (at the bottom): trim its end.
 * Drag elsewhere: scroll. Pinch: zoom. Sound that isn't on any pad is grey.
 */
@SuppressLint("ClickableViewAccessibility")
internal class WaveView(context: Context) : View(context) {
    interface Listener {
        fun onTap(frame: Long)
        fun onLongPress(frame: Long)
        fun onCutMoved(index: Int, frame: Long)
        fun onEndMoved(index: Int, frame: Long)
    }

    var listener: Listener? = null
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12 * density; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER; color = 0xFFFFFFFF.toInt()
    }

    // Loudest and quietest of each block of 64 frames, so drawing stays quick at any zoom.
    private var mins = FloatArray(0)
    private var maxs = FloatArray(0)
    private var frames = 0L

    /** Slice starts, in order. */
    var cuts: List<Long> = emptyList()
        private set
    /** Slice ends (exclusive), matching [cuts]. */
    var ends: List<Long> = emptyList()
        private set

    fun setSlices(slices: List<LongRange>) {
        cuts = slices.map { it.first }
        ends = slices.map { it.last + 1 }
        invalidate()
    }
    /** The selected slice (by index), highlighted. */
    var selected = -1
        set(v) { field = v; invalidate() }
    /** Where the last pad played is now, or -1. */
    var playhead = -1L
        set(v) { if (v != field) { field = v; invalidate() } }

    /** 1 = whole sample. */
    var zoom = 1f
        private set
    private var viewStart = 0.0 // frame at the left edge

    init {
        minimumHeight = (150 * density).toInt()
    }

    fun setSound(mono: FloatArray) {
        frames = mono.size.toLong()
        val blocks = (mono.size + BLOCK - 1) / BLOCK
        mins = FloatArray(blocks)
        maxs = FloatArray(blocks)
        for (b in 0 until blocks) {
            var lo = 0f; var hi = 0f
            for (i in b * BLOCK until minOf(mono.size, (b + 1) * BLOCK)) { lo = minOf(lo, mono[i]); hi = maxOf(hi, mono[i]) }
            mins[b] = lo; maxs[b] = hi
        }
        zoom = 1f
        viewStart = 0.0
        invalidate()
    }

    private val framesPerPixel: Double get() = if (width == 0) 1.0 else frames / zoom / width.toDouble()

    fun zoomBy(factor: Float, aroundX: Float = width / 2f) {
        if (frames == 0L || width == 0) return
        val at = viewStart + aroundX * framesPerPixel
        zoom = (zoom * factor).coerceIn(1f, maxOf(1f, frames / (width * 4f)))
        viewStart = at - aroundX * framesPerPixel
        clampView()
        invalidate()
    }

    /** Scrolls so [frame] is in view. */
    fun show(frame: Long) {
        val span = width * framesPerPixel
        if (frame < viewStart || frame > viewStart + span) { viewStart = frame - span / 4; clampView(); invalidate() }
    }

    private fun clampView() {
        val span = width * framesPerPixel
        viewStart = viewStart.coerceIn(0.0, maxOf(0.0, frames - span))
    }

    private fun xOf(frame: Long) = ((frame - viewStart) / framesPerPixel).toFloat()
    private fun frameAt(x: Float) = (viewStart + x * framesPerPixel).toLong().coerceIn(0, maxOf(0, frames - 1))

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val top = TAB_H * density // room for the cut tabs
        val mid = top + (h - top) / 2
        val amp = (h - top) / 2 - 2 * density
        paint.color = Look.well
        canvas.drawRect(0f, top, w, h, paint)
        if (frames == 0L) return

        // The selected slice, shaded.
        if (selected in cuts.indices) {
            val a = xOf(cuts[selected])
            val b = xOf(ends[selected])
            paint.color = (BankColours.of(selected) and 0x00FFFFFF) or 0x33000000
            canvas.drawRect(a, top, b, h, paint)
        }
        // Waveform
        val fpp = framesPerPixel
        paint.strokeWidth = maxOf(1f, density * 0.8f)
        for (x in 0 until width) {
            val f0 = viewStart + x * fpp
            val b0 = (f0 / BLOCK).toInt().coerceIn(0, mins.size - 1)
            val b1 = ((f0 + fpp) / BLOCK).toInt().coerceIn(b0, mins.size - 1)
            var lo = 0f; var hi = 0f
            for (b in b0..b1) { lo = minOf(lo, mins[b]); hi = maxOf(hi, maxs[b]) }
            paint.color = if (onPad((f0 + fpp / 2).toLong())) Look.text else Look.dim
            canvas.drawLine(x.toFloat(), mid - hi * amp, x.toFloat(), mid - lo * amp + 1, paint)
        }
        // Cuts, with a numbered tab in the bank's colour.
        for ((i, c) in cuts.withIndex()) {
            val x = xOf(c)
            if (x < -20 * density || x > w + 20 * density) continue
            paint.color = BankColours.of(i)
            paint.strokeWidth = if (i == selected) 2.5f * density else 1.5f * density
            canvas.drawLine(x, top, x, h, paint)
            val r = RectF(x, 0f, x + 28 * density, top)
            canvas.drawRoundRect(r, 4 * density, 4 * density, paint)
            canvas.drawText(Kit.padName(i), r.centerX(), top - 7 * density, text)
        }
        // The selected slice's end, with a tab at the bottom to trim it.
        if (selected in ends.indices) {
            val x = xOf(ends[selected])
            paint.color = BankColours.of(selected)
            paint.strokeWidth = 1.5f * density
            canvas.drawLine(x, top, x, h, paint)
            val r = RectF(x - 44 * density, h - TAB_H * density, x, h)
            canvas.drawRoundRect(r, 4 * density, 4 * density, paint)
            canvas.drawText("◀ end", r.centerX(), h - 7 * density, text)
        }
        if (playhead >= 0) {
            paint.color = Look.amber
            paint.strokeWidth = 2 * density
            val x = xOf(playhead)
            canvas.drawLine(x, top, x, h, paint)
        }
    }

    // ---------------------------------------------------------------- touch

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val main = Handler(Looper.getMainLooper())
    private var downX = 0f
    private var lastX = 0f
    private var dragging = -1   // cut being dragged
    private var draggingEnd = false // the selected slice's end is being dragged
    private var scrolling = false
    private var longPressed = false
    private var scaling = false
    private val longPress = Runnable {
        longPressed = true
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        listener?.onLongPress(frameAt(downX))
    }
    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { scaling = true; main.removeCallbacks(longPress); return true }
        override fun onScale(d: ScaleGestureDetector): Boolean { zoomBy(d.scaleFactor, d.focusX); return true }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scale.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = e.x; lastX = e.x
                scrolling = false; longPressed = false; scaling = false
                draggingEnd = nearEnd(e.x, e.y)
                dragging = if (draggingEnd) -1 else nearestCut(e.x, e.y)
                if (dragging < 0 && !draggingEnd) main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (scaling) return true
                if (draggingEnd) {
                    val list = ends.toMutableList()
                    val lo = cuts[selected] + MIN_GAP
                    val hi = maxOf(lo, if (selected + 1 < cuts.size) cuts[selected + 1] else frames)
                    list[selected] = frameAt(e.x).coerceIn(lo, hi)
                    ends = list
                    invalidate()
                } else if (dragging >= 0) {
                    val list = cuts.toMutableList()
                    val lo = (list.getOrNull(dragging - 1) ?: -MIN_GAP) + MIN_GAP
                    val hi = (list.getOrNull(dragging + 1) ?: (frames + MIN_GAP)) - MIN_GAP
                    list[dragging] = frameAt(e.x).coerceIn(lo, maxOf(lo, hi))
                    cuts = list
                    invalidate()
                } else if (scrolling || abs(e.x - downX) > slop) {
                    if (!scrolling) main.removeCallbacks(longPress)
                    scrolling = true
                    viewStart -= (e.x - lastX) * framesPerPixel
                    clampView()
                    invalidate()
                }
                lastX = e.x
            }
            MotionEvent.ACTION_UP -> {
                main.removeCallbacks(longPress)
                when {
                    draggingEnd -> listener?.onEndMoved(selected, ends[selected])
                    dragging >= 0 -> listener?.onCutMoved(dragging, cuts[dragging])
                    !scrolling && !longPressed && !scaling -> listener?.onTap(frameAt(e.x))
                }
                dragging = -1
                draggingEnd = false
            }
            MotionEvent.ACTION_CANCEL -> { main.removeCallbacks(longPress); dragging = -1; draggingEnd = false }
        }
        return true
    }

    /** Whether the finger is on the selected slice's end tab (bottom of the wave). */
    private fun nearEnd(x: Float, y: Float): Boolean {
        if (selected !in ends.indices || y < height * 0.6f) return false
        return abs(xOf(ends[selected]) - 22 * density - x) < 30 * density
    }

    /** Whether a frame is on a pad (inside a slice). */
    private fun onPad(frame: Long): Boolean {
        val i = cuts.binarySearch(frame).let { if (it >= 0) it else -it - 2 }
        return i >= 0 && frame < ends[i]
    }

    /** A cut whose tab (or line, near the top) is under the finger. */
    private fun nearestCut(x: Float, y: Float): Int {
        if (y > height * 0.6f) return -1
        var best = -1
        var bestD = 26 * density
        for ((i, c) in cuts.withIndex()) {
            val cx = xOf(c) + 12 * density // the tab sits just right of the line
            val d = abs(cx - x)
            if (d < bestD) { bestD = d; best = i }
        }
        return best
    }

    private companion object {
        const val BLOCK = 64
        /** Height of the cut tabs (top) and the end tab (bottom), in dp. */
        const val TAB_H = 24
        const val MIN_GAP = Kit.RATE / 100L // cuts stay 10 ms apart
    }
}

/**
 * 16 pads, one bank. Pad 1 is bottom left, numbers go along then up, as on Push 2. Several fingers
 * at once work. Touch-down plays straight away, using the moment the screen saw the finger.
 */
@SuppressLint("ClickableViewAccessibility")
internal class PadGridView(context: Context) : View(context) {
    interface Listener {
        fun onPadDown(pad: Int, timeNanos: Long)
        fun onPadUp(pad: Int)
    }

    var listener: Listener? = null
    var bank = 0
        set(v) { field = v; invalidate() }
    var slices = 0
        set(v) { field = v; invalidate() }
    /** Pads that play a synth sound (bits), lit even with no slice. */
    var synthPads = 0L
        set(v) { field = v; invalidate() }
    var selected = -1
        set(v) { field = v; invalidate() }
    var playing = 0L
        set(v) { if (v != field) { field = v; invalidate() } }
    /**
     * Note mode: null for pads. Otherwise the 16 cells are notes (0 bottom left, along then up),
     * and true marks the "home" notes (the key's root), drawn blue.
     */
    var notes: BooleanArray? = null
        set(v) { field = v; invalidate() }

    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 15 * density; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
    }
    private val held = HashMap<Int, Int>() // pointer id -> pad (Pads mode)
    private val slides = PadSlides()        // Notes mode: fingers can slide between pads
    private val slideOut = object : PadSlides.Out {
        var timeNanos = 0L
        override fun down(pad: Int) { listener?.onPadDown(pad, timeNanos) }
        override fun up(pad: Int) { listener?.onPadUp(pad) }
    }
    private val gap = 6 * density

    init {
        requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_POINTER)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, minOf(w, (400 * density).toInt()))
    }

    private fun padAt(x: Float, y: Float): Int {
        if (x < 0 || y < 0 || x >= width || y >= height) return -1
        val col = (x / (width / 4f)).toInt().coerceIn(0, 3)
        val rowFromTop = (y / (height / 4f)).toInt().coerceIn(0, 3)
        return (if (notes != null) 0 else bank * Kit.BANK) + (3 - rowFromTop) * 4 + col
    }

    override fun onDraw(canvas: Canvas) {
        val cw = width / 4f
        val ch = height / 4f
        val radius = Look.PAD_RADIUS * density
        for (n in 0 until Kit.BANK) {
            val pad = bank * Kit.BANK + n
            val col = n % 4
            val rowFromTop = 3 - n / 4
            val r = RectF(col * cw + gap / 2, rowFromTop * ch + gap / 2, (col + 1) * cw - gap / 2, (rowFromTop + 1) * ch - gap / 2)
            notes?.let { home ->
                val down = slides.isHeld(n)
                val isHome = home.getOrElse(n) { false }
                when {
                    down -> drawPad(canvas, r, Look.amber, Look.amberSoft, glow = Look.amber)
                    isHome -> drawPad(canvas, r, Look.blueDark, Look.blue, glow = Look.blue)
                    else -> drawPad(canvas, r, Look.control, null, glow = null)
                }
                if (isHome && !down) {
                    label.color = Look.text
                    label.textSize = 12 * density
                    canvas.drawText("home", r.centerX(), r.centerY() + label.textSize / 3, label)
                    label.textSize = 15 * density
                }
                return@let
            }
            if (notes != null) continue
            val synth = (synthPads and (1L shl pad)) != 0L
            val has = pad < slices || synth
            val on = (playing and (1L shl pad)) != 0L || held.containsValue(pad)
            when {
                on -> drawPad(canvas, r, Look.amber, Look.amberSoft, glow = Look.amber)
                !has -> drawPad(canvas, r, Look.card, Look.line, glow = null)
                else -> drawPad(canvas, r, Look.alpha(BankColours.of(pad), 0x99), null, glow = null)
            }
            if (pad == selected) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3 * density
                paint.color = Look.text
                canvas.drawRoundRect(r, radius, radius, paint)
            }
            label.color = if (on) Look.bg else if (has) Look.text else Look.dim
            canvas.drawText(if (synth) "${n + 1} ♪" else "${n + 1}", r.centerX(), r.centerY() + label.textSize / 3, label)
        }
    }

    /** One pad: filled, with an optional edge and a soft glow (home and playing pads). */
    private fun drawPad(canvas: Canvas, r: RectF, fill: Int, edge: Int?, glow: Int?) {
        val radius = Look.PAD_RADIUS * density
        paint.style = Paint.Style.FILL
        paint.color = fill
        if (glow != null) paint.setShadowLayer(10 * density, 0f, 0f, Look.alpha(glow, 0xAA))
        canvas.drawRoundRect(r, radius, radius, paint)
        paint.clearShadowLayer()
        if (edge != null) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * density
            paint.color = edge
            canvas.drawRoundRect(r, radius, radius, paint)
            paint.style = Paint.Style.FILL
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (notes != null) return noteTouch(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val i = e.actionIndex
                val pad = padAt(e.getX(i), e.getY(i))
                if (pad >= 0) {
                    held[e.getPointerId(i)] = pad
                    // eventTime is when the screen saw the finger (ms, same clock as System.nanoTime).
                    listener?.onPadDown(pad, e.eventTime * 1_000_000L)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                held.remove(e.getPointerId(e.actionIndex))?.let { listener?.onPadUp(it) }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                held.values.forEach { listener?.onPadUp(it) }
                held.clear()
                invalidate()
            }
        }
        return true
    }

    /** The pad under a sliding finger; it stays on [current] until it's [stick] past that pad's edge, so a finger on a border doesn't flicker. */
    private fun slidePad(x: Float, y: Float, current: Int): Int {
        if (current >= 0) {
            val cw = width / 4f
            val ch = height / 4f
            val col = current % 4
            val rowFromTop = 3 - current / 4
            val stick = 8 * density
            if (x >= col * cw - stick && x < (col + 1) * cw + stick && y >= rowFromTop * ch - stick && y < (rowFromTop + 1) * ch + stick) return current
        }
        return padAt(x, y)
    }

    /** Notes mode: as Pads mode, and a finger sliding onto another pad lets go of the old note and plays the new one. */
    private fun noteTouch(e: MotionEvent): Boolean {
        slideOut.timeNanos = e.eventTime * 1_000_000L
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val i = e.actionIndex
                slides.land(e.getPointerId(i), padAt(e.getX(i), e.getY(i)), slideOut)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                var changed = false
                for (i in 0 until e.pointerCount) {
                    val finger = e.getPointerId(i)
                    changed = slides.move(finger, slidePad(e.getX(i), e.getY(i), slides.padOf(finger)), slideOut) or changed
                }
                if (changed) invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                slides.lift(e.getPointerId(e.actionIndex), slideOut)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                slides.liftAll(slideOut)
                invalidate()
            }
        }
        return true
    }
}

/** The whole source at a glance, with the chosen section shaded. Tap to start the section there. */
@SuppressLint("ClickableViewAccessibility")
internal class OverviewView(context: Context) : View(context) {
    var peaks = FloatArray(0)
        set(v) { field = v; invalidate() }
    var lengthMs = 1L
    var startMs = 0L
        set(v) { field = v; invalidate() }
    var sectionMs = 0L
        set(v) { field = v; invalidate() }
    /** Tracklist lines, as times. */
    var marks: List<Long> = emptyList()
        set(v) { field = v; invalidate() }
    var playMs = -1L
        set(v) { if (v != field) { field = v; invalidate() } }
    var onTap: ((Long) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init { minimumHeight = (90 * density).toInt() }

    private fun xOf(ms: Long) = ms.toFloat() / lengthMs * width

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        paint.color = Look.well
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.color = Look.alpha(Look.blue, 0x66)
        canvas.drawRect(xOf(startMs), 0f, maxOf(xOf(startMs) + 2 * density, xOf(startMs + sectionMs)), h, paint)
        paint.color = Look.text
        paint.strokeWidth = 1f
        if (peaks.isNotEmpty()) for (x in 0 until width) {
            val p = peaks[(x.toLong() * peaks.size / width).toInt().coerceIn(0, peaks.size - 1)]
            canvas.drawLine(x.toFloat(), h / 2 - p * h / 2, x.toFloat(), h / 2 + p * h / 2 + 1, paint)
        }
        paint.color = Look.amber
        paint.strokeWidth = density
        for (m in marks) canvas.drawLine(xOf(m), 0f, xOf(m), h * 0.25f, paint)
        if (playMs >= 0) {
            paint.color = Look.amber
            paint.strokeWidth = 2 * density
            canvas.drawLine(xOf(playMs), 0f, xOf(playMs), h, paint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
        if (e.actionMasked == MotionEvent.ACTION_UP && width > 0) onTap?.invoke((e.x / width * lengthMs).toLong().coerceIn(0, lengthMs))
        return true
    }
}
