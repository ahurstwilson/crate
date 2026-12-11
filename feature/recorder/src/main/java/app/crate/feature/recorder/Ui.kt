package app.crate.feature.recorder

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.log10

/** Small layout helpers shared by the Recorder and Crate screens. */
internal class Ui(private val context: Context) {
    fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    /** A scrolling page with room at the bottom for the bug button, clear of the system bars. */
    fun page(vararg views: View): View {
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(96))
            views.forEach { addView(it) }
        }
        val scroll = ScrollView(context).apply { addView(col) }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        return scroll
    }

    fun column(vararg views: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        views.forEach { addView(it) }
    }

    fun row(vararg views: View) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
    }

    fun title(s: String) = TextView(context).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
        typeface = Typeface.DEFAULT_BOLD
    }

    fun heading(s: String) = TextView(context).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, dp(16), 0, dp(6))
    }

    fun text(s: String = "", size: Float = 15f, alpha: Float = 1f) = TextView(context).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        this.alpha = alpha
    }

    fun big(s: String = "") = TextView(context).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        gravity = Gravity.CENTER_HORIZONTAL
    }

    fun button(label: String, onClick: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    /** The big round-cornered red (or grey) button. */
    fun bigButton(label: String, color: Int, onClick: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(color) }
        minHeight = dp(72)
        setOnClickListener { onClick() }
    }

    fun card(vararg content: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(14)
        setPadding(p, p, p, p)
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), 0x55888888)
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(12) }
        content.forEach { addView(it) }
    }

    fun gap(h: Int = 8) = View(context).apply { minimumHeight = dp(h) }

    companion object {
        const val RED = 0xFFC62828.toInt()
        const val GREY = 0xFF555555.toInt()
    }
}

/** dB of full scale for a 0..1 peak. */
internal fun db(peak: Float): Double = if (peak <= 1e-6f) -120.0 else 20 * log10(peak.toDouble())

/**
 * Two level bars (left and right), -48 dB to 0 dB, with a line at -6 dB (the target for peaks)
 * and a held peak that falls back slowly. Green, then amber above -12 dB, red above -3 dB.
 */
internal class MeterView(context: Context) : View(context) {
    private val levels = FloatArray(2)
    private val holds = FloatArray(2)
    private val holdTimes = LongArray(2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = context.resources.displayMetrics.density

    init {
        minimumHeight = (64 * density).toInt()
    }

    /** Peaks 0..1 since the last call. */
    fun set(left: Float, right: Float) {
        val now = System.currentTimeMillis()
        for ((i, v) in listOf(left, right).withIndex()) {
            val pos = position(v)
            // Fall back smoothly rather than jumping.
            levels[i] = maxOf(pos, levels[i] - 0.04f)
            if (pos >= holds[i] || now - holdTimes[i] > 1500) { holds[i] = pos; holdTimes[i] = now }
        }
        invalidate()
    }

    private fun position(peak: Float): Float = ((db(peak) + 48) / 48).toFloat().coerceIn(0f, 1f)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val barH = (height - 20 * density) / 2 - 4 * density
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * density; color = 0xFF888888.toInt() }
        for (i in 0..1) {
            val top = i * (barH + 6 * density)
            paint.color = 0x33888888
            canvas.drawRoundRect(0f, top, w, top + barH, 6f, 6f, paint)
            val x = levels[i] * w
            paint.color = when {
                levels[i] > position(0.708f) -> 0xFFE53935.toInt() // above -3 dB
                levels[i] > position(0.251f) -> 0xFFFFB300.toInt() // above -12 dB
                else -> 0xFF43A047.toInt()
            }
            canvas.drawRoundRect(0f, top, x, top + barH, 6f, 6f, paint)
            paint.color = if (holds[i] >= 1f) 0xFFE53935.toInt() else 0xFFCCCCCC.toInt()
            val hx = holds[i] * w
            canvas.drawRect(hx - 2 * density, top, hx, top + barH, paint)
            canvas.drawText(if (i == 0) "L" else "R", 4 * density, top + barH - 4 * density, label)
        }
        // Scale: -48, -24, -12, -6 (target), 0
        val y = height.toFloat() - 4 * density
        for (d in listOf(-48, -24, -12, -6, 0)) {
            val x = ((d + 48) / 48f) * w
            label.textAlign = when (d) { -48 -> Paint.Align.LEFT; 0 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            label.color = if (d == -6) 0xFF43A047.toInt() else 0xFF888888.toInt()
            canvas.drawText(if (d == -6) "−6 target" else "$d", x, y, label)
            if (d == -6) {
                paint.color = 0xAA43A047.toInt()
                canvas.drawRect(x - density, 0f, x + density, 2 * barH + 6 * density, paint)
            }
        }
    }
}

/**
 * Plain words about the recording level, from the loudest moment of the last 30 seconds.
 * Music, even a quiet intro, peaks well above −36 dB over 30 seconds at any sensible gain, so
 * anything below that is hiss or hum from an input with nothing playing into it (seen 11 Dec:
 * the 2i2 with no cable in read −40 dB, and "Quiet: turn the gain up" was the wrong advice).
 */
internal fun levelAdvice(peak: Float, clipsRecently: Boolean, source: String = Recording.MIXER): String {
    val d = db(peak)
    // The phone mic and other apps have no gain knob: say what to do instead.
    val mixer = source == Recording.MIXER
    return when {
        d < -60 -> if (mixer) "No sound coming in. Check the cable, the 2i2's input knob, and that the mixer's record out has sound."
            else "No sound coming in."
        d < -36 -> if (mixer) "Hardly any sound coming in (%.0f dB): just hiss. Is the music playing and the cable in? Then check the 2i2's input knob.".format(d)
            else "Hardly any sound coming in (%.0f dB). Is the music playing?".format(d)
        clipsRecently || d > -1 -> if (mixer) "Too loud: turn the 2i2's gain down until peaks sit around −6. Clipping can't be fixed later."
            else "Too loud: turn the music down a little. Clipping can't be fixed later."
        d < -24 -> if (mixer) "Quiet (%.0f dB): turn the gain up. Aim for peaks around −6.".format(d)
            else "Quiet (%.0f dB): turn the music up, or bring the phone closer.".format(d)
        d < -12 -> if (mixer) "A bit quiet (%.0f dB): fine, but peaks around −6 are better.".format(d)
            else "A bit quiet (%.0f dB): fine for a phone recording.".format(d)
        else -> "Good level (peaks %.0f dB).".format(d)
    }
}
