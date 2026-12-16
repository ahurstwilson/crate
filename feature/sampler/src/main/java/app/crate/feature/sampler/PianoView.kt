package app.crate.feature.sampler

import android.annotation.SuppressLint
import android.content.Context
import app.crate.core.ui.Look
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A small piano keyboard, two octaves from C. The home note is marked (blue, "home"), the keys in
 * the note set are lit, and the notes playing or just picked are amber. Note names are shown here
 * and nowhere else in the app. Tapping a key calls [onKey] with its note (0 = C … 11 = B).
 */
@SuppressLint("ClickableViewAccessibility")
class PianoView(context: Context) : View(context) {
    /** Tapped a key: its note, 0 = C … 11 = B. */
    var onKey: ((Int) -> Unit)? = null

    /** The home note (0 = C), or −1 if it isn't known (then nothing is lit). */
    var home = -1
        set(v) { if (v != field) { field = v; invalidate() } }
    var minor = false
        set(v) { if (v != field) { field = v; invalidate() } }
    /** Keys (0–23, counted from the lower C) sounding now or just picked. See [keyFor]. */
    var playing: Set<Int> = emptySet()
        set(v) { if (v != field) { field = v; invalidate() } }

    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (HEIGHT_DP * density).roundToInt())

    private val whiteW: Float get() = width / WHITES.toFloat()
    private val blackH: Float get() = height * 0.6f

    /** The key's shape on screen. */
    private fun rect(key: Int): RectF {
        val octave = key / 12
        val n = key % 12
        return if (Notes.isBlack(n)) {
            // Between the white key below it and the next.
            val x = (octave * 7 + WHITE_INDEX[n - 1] + 1) * whiteW
            val w = whiteW * 0.6f
            RectF(x - w / 2, 0f, x + w / 2, blackH)
        } else {
            val x = (octave * 7 + WHITE_INDEX[n]) * whiteW
            RectF(x, 0f, x + whiteW, height.toFloat())
        }
    }

    override fun onDraw(canvas: Canvas) {
        val set = if (home >= 0) Notes.noteSet(home, minor) else BooleanArray(12)
        val r = 3 * density
        // White keys first, then black ones on top.
        for (black in listOf(false, true)) for (key in 0 until KEYS) {
            val n = key % 12
            if (Notes.isBlack(n) != black) continue
            val box = rect(key)
            val inset = if (black) 0f else density
            val shape = RectF(box.left + inset, box.top, box.right - inset, box.bottom - inset)
            val isHome = home >= 0 && n == home
            paint.style = Paint.Style.FILL
            paint.color = when {
                key in playing -> Look.amber
                isHome -> Look.blue
                set[n] -> if (black) Look.keyBlack else Look.keyWhite
                else -> if (black) Look.keyBlackOff else Look.keyWhiteOff
            }
            // A soft glow on the home key and keys that are playing.
            if (key in playing || isHome) paint.setShadowLayer(6 * density, 0f, 0f, Look.alpha(paint.color, 0xAA))
            canvas.drawRoundRect(shape, r, r, paint)
            paint.clearShadowLayer()
            // Names: at the foot of each key.
            val dark = key in playing || (!black && !isHome && set[n])
            name.color = if (dark) Look.onLight else Look.text
            name.textSize = (if (black) 8.5f else 11f) * density
            val cx = shape.centerX()
            canvas.drawText(Notes.noteName(n), cx, shape.bottom - (if (black) 5f else 6f) * density, name)
            if (isHome) {
                name.textSize = (if (black) 7f else 8.5f) * density
                canvas.drawText("home", cx, shape.bottom - (if (black) 16f else 20f) * density, name)
            }
        }
    }

    private var downX = 0f
    private var downY = 0f

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
            MotionEvent.ACTION_UP -> {
                if (abs(e.x - downX) > slop || abs(e.y - downY) > slop) return true
                keyAt(e.x, e.y)?.let { onKey?.invoke(it % 12) }
            }
        }
        return true
    }

    private fun keyAt(x: Float, y: Float): Int? {
        if (y < blackH) (0 until KEYS).firstOrNull { Notes.isBlack(it) && rect(it).contains(x, y) }?.let { return it }
        return (0 until KEYS).firstOrNull { !Notes.isBlack(it) && x >= rect(it).left && x < rect(it).right }
    }

    companion object {
        /** Two octaves. */
        const val KEYS = 24
        private const val WHITES = 14
        private const val HEIGHT_DP = 84f
        /** Each white note's place among the seven white keys of an octave (black notes: unused). */
        private val WHITE_INDEX = intArrayOf(0, 0, 1, 1, 2, 3, 3, 4, 4, 5, 5, 6)


        /**
         * Where a note [semis] above home note [home] sits on the piano (0–23): the home note in the
         * lower octave, wrapping round past the top.
         */
        fun keyFor(home: Int, semis: Int): Int = Notes.pianoKey(home, semis)

        /** The text that goes under the piano. */
        const val HELP = "Piano: the blue key is the home note, the light keys are the notes that work with it, and amber is what's playing. " +
            "Tap a key to make it the home note."
    }
}
