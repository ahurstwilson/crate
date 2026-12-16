package app.crate.core.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A round knob for a sound setting: an amber arc shows how far it's turned, a pointer shows where,
 * the name sits under it and the value under that (amber and larger while it's being turned).
 *
 * Turn it by dragging up (more) or down (less); dragging right and left works too. A full turn is
 * a drag of about 200 dp. It stops for a moment at its home (the middle, for most knobs) so it's
 * easy to land there, and a double tap sets it straight back home.
 *
 * Values are whole numbers from 0 to [max], like the sliders it replaces.
 */
@SuppressLint("ClickableViewAccessibility")
class KnobView(context: Context) : View(context) {
    var name = ""
        set(v) { field = v; updateDescription(); invalidate() }
    var max = 100
        set(v) { field = v.coerceAtLeast(1); invalidate() }
    /** Where a double tap sets it, and where it stops for a moment while turning. */
    var home = 50
    var value = 0
        private set
    /** What the value means in words ("+3 semitones", "80%"). */
    var valueText = ""
        set(v) { field = v; updateDescription(); invalidate() }

    /** The user started turning it (for undo). */
    var onStart: (() -> Unit)? = null
    /** The user turned it to a new value. */
    var onChange: ((Int) -> Unit)? = null

    private val d = context.resources.displayMetrics.density
    private val face = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 4 * d }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 4 * d }
    private val pointer = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = 3.5f * d }
    private val nameText = Look.textPaint(context, Look.HELP, bold = true).apply { textAlign = Paint.Align.CENTER }
    private val valueSmall = Look.textPaint(context, 12f).apply { textAlign = Paint.Align.CENTER }
    private val valueBig = Look.textPaint(context, 14f, bold = true).apply { textAlign = Paint.Align.CENTER }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()

    private var turning = false
    private var startY = 0f
    private var startX = 0f
    private var startValue = 0f
    private var lastTapUp = 0L
    private var moved = false

    init {
        Look.init(context)
        isFocusable = true
        minimumHeight = (Look.KNOB * d + 44 * d).toInt()
        minimumWidth = (Look.KNOB * d + 16 * d).toInt()
    }

    /** Shows a value without telling the listener. */
    fun set(v: Int, text: String = valueText) {
        value = v.coerceIn(0, max)
        valueText = text
        invalidate()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize(minimumWidth, widthMeasureSpec)
        // A long name ("Attack (fade in)") goes onto two lines: the bracket part under the rest.
        // A long value ("+3 (higher, faster)") does the same; room is kept for it either way.
        val extra = (lines(name, nameText, w.toFloat()).size - 1) * 16 + 15
        setMeasuredDimension(w, minimumHeight + (extra * d).toInt())
    }

    private fun lines(text: String, p: Paint, w: Float): List<String> {
        if (p.measureText(text) <= w - 4 * d) return listOf(text)
        val cut = text.indexOf(" (")
        return if (cut > 0) listOf(text.substring(0, cut), text.substring(cut + 1)) else listOf(text)
    }

    override fun onDraw(canvas: Canvas) {
        val size = Look.KNOB * d
        val cx = width / 2f
        val cy = 4 * d + size / 2
        val r = size / 2 - 4 * d
        val on = isEnabled
        // Face
        face.color = Look.control
        canvas.drawCircle(cx, cy, r - 5 * d, face)
        // Track and arc: from bottom left (135°) round to bottom right (405°).
        oval.set(cx - r, cy - r, cx + r, cy + r)
        track.color = Look.line
        canvas.drawArc(oval, 135f, 270f, false, track)
        val frac = value / max.toFloat()
        arc.color = if (on) Look.amber else Look.dim
        // A knob whose home is in the middle shows its arc from the middle out (Pan, Pitch, Filter).
        val homeFrac = home / max.toFloat()
        if (homeFrac in 0.4f..0.6f) {
            val a0 = 135f + 270f * homeFrac
            val sweep = 270f * (frac - homeFrac)
            if (abs(sweep) > 0.5f) canvas.drawArc(oval, a0, sweep, false, arc)
            else {
                val h = Math.toRadians(a0.toDouble())
                dot.color = arc.color
                canvas.drawCircle(cx + r * cos(h).toFloat(), cy + r * sin(h).toFloat(), 3 * d, dot)
            }
        } else if (frac > 0f) {
            canvas.drawArc(oval, 135f, 270f * frac, false, arc)
        }
        // Pointer
        val a = Math.toRadians((135f + 270f * frac).toDouble())
        pointer.color = if (on) Look.text else Look.dim
        val inner = r * 0.25f
        val outer = r - 9 * d
        canvas.drawLine(cx + inner * cos(a).toFloat(), cy + inner * sin(a).toFloat(), cx + outer * cos(a).toFloat(), cy + outer * sin(a).toFloat(), pointer)
        // Name, then value
        nameText.color = if (on) Look.text else Look.dim
        var y = cy + size / 2 + 14 * d
        for (line in lines(name, nameText, width.toFloat())) {
            canvas.drawText(fit(line, nameText), cx, y, nameText)
            y += 16 * d
        }
        y += 1 * d
        val vp = if (turning) valueBig.apply { color = Look.amber } else valueSmall.apply { color = if (on) Look.help else Look.dim }
        for (line in lines(valueText, vp, width.toFloat()).take(2)) {
            canvas.drawText(fit(line, vp), cx, y, vp)
            y += 15 * d
        }
    }

    private fun fit(s: String, p: Paint): String {
        if (p.measureText(s) <= width - 4 * d) return s
        var t = s
        while (t.length > 1 && p.measureText("$t…") > width - 4 * d) t = t.dropLast(1)
        return "$t…"
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                startY = e.y; startX = e.x; startValue = value.toFloat()
                moved = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = startY - e.y
                val dx = e.x - startX
                if (!moved && abs(dy) + abs(dx) < 6 * d) return true
                if (!moved) { moved = true; turning = true; onStart?.invoke() }
                val range = 200 * d
                val next = (startValue + (dy + dx) / range * max).coerceIn(0f, max.toFloat())
                // Stop at home for a moment: within 3% of the range either side lands on it.
                val stick = max * 0.03f
                val landed = if (abs(next - home) <= stick) home else next.roundToInt()
                if (landed != value) {
                    if (landed == home) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    value = landed
                    onChange?.invoke(value)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                turning = false
                if (!moved) {
                    val now = e.eventTime
                    if (now - lastTapUp < 350) {
                        // Double tap: straight back home.
                        lastTapUp = 0
                        onStart?.invoke()
                        value = home
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onChange?.invoke(value)
                    } else {
                        lastTapUp = now
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> { turning = false; invalidate(); return true }
        }
        return false
    }

    private fun updateDescription() {
        contentDescription = "$name knob: $valueText. Drag up or down to turn; double tap for the middle."
    }

    // Lets TalkBack users turn it a step at a time.
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
        val step = (max / 20).coerceAtLeast(1)
        val next = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> value + step
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> value - step
            else -> return super.performAccessibilityAction(action, arguments)
        }.coerceIn(0, max)
        onStart?.invoke()
        value = next
        onChange?.invoke(value)
        invalidate()
        return true
    }
}
