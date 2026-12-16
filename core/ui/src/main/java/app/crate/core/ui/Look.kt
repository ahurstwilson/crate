package app.crate.core.ui

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import androidx.core.content.ContextCompat

/**
 * Crate's look, in one place. Every screen, button, card, knob, pad, the piano and the timelines
 * take their colours, text sizes and spacing from here (colours are defined in res/values/colors.xml,
 * which the theme also reads). Change something here and the whole app follows.
 *
 * Colours are read once when the first screen opens ([init]); they're plain fields so a later
 * version could let the user pick an accent colour or light/dark without touching the screens.
 */
object Look {
    // ---- Colours (filled in by init from colors.xml; the defaults match it) ----
    var bg = 0xFF121418.toInt(); private set
    var well = 0xFF0F1115.toInt(); private set
    var card = 0xFF1B1F26.toInt(); private set
    var control = 0xFF272C36.toInt(); private set
    var picked = 0xFF2E3644.toInt(); private set
    var line = 0xFF333A46.toInt(); private set
    var text = 0xFFE9ECF1.toInt(); private set
    var help = 0xFFA7AFBB.toInt(); private set
    var dim = 0xFF6B7380.toInt(); private set
    /** Home: the home note, home pads, picked things. */
    var blue = 0xFF4C7DFF.toInt(); private set
    var blueDark = 0xFF2F4F9E.toInt(); private set
    /** What's playing: playheads, held pads and keys, knob arcs. */
    var amber = 0xFFFFB020.toInt(); private set
    var amberSoft = 0xFFFFD27A.toInt(); private set
    var red = 0xFFC9372C.toInt(); private set
    /** The red playhead line in Studio and the Editor (the amber line is the cursor). */
    val playhead get() = 0xFFFF5A4F.toInt()
    var green = 0xFF3DBE6E.toInt(); private set

    // ---- Piano keys ----
    /** White keys outside the note set, and black keys outside it. */
    val keyWhiteOff get() = 0xFF7C8592.toInt()
    val keyWhite get() = 0xFFEEF1F5.toInt()
    val keyBlackOff get() = 0xFF0A0B0D.toInt()
    val keyBlack get() = 0xFF5E6B7D.toInt()
    /** Text on a light key. */
    val onLight get() = bg

    // ---- Text sizes (sp) ----
    const val TITLE = 24f
    const val HEADING = 17f
    const val BODY = 15f
    /** Every help line and label uses this one size. */
    const val HELP = 13f
    const val BIG = 44f

    // ---- Spacing and shapes (dp) ----
    const val PAGE_PAD = 16
    const val CARD_PAD = 14
    const val CARD_GAP = 12
    const val CARD_RADIUS = 14
    const val BUTTON_RADIUS = 12
    const val PAD_RADIUS = 12
    /** A knob's face; with its name under it the whole thing is well over the 44 dp to hit. */
    const val KNOB = 56

    private var ready = false

    /** Read the colours from colors.xml. Called by every screen as it opens; cheap after the first time. */
    fun init(context: Context) {
        if (ready) return
        val c = context.applicationContext
        fun col(id: Int) = ContextCompat.getColor(c, id)
        bg = col(R.color.crate_bg); well = col(R.color.crate_well); card = col(R.color.crate_card)
        control = col(R.color.crate_control); picked = col(R.color.crate_picked); line = col(R.color.crate_line)
        text = col(R.color.crate_text); help = col(R.color.crate_help); dim = col(R.color.crate_dim)
        blue = col(R.color.crate_blue); blueDark = col(R.color.crate_blue_dark)
        amber = col(R.color.crate_amber); amberSoft = col(R.color.crate_amber_soft)
        red = col(R.color.crate_red); green = col(R.color.crate_green)
        ready = true
    }

    /** A colour with a new opacity (0..255). */
    fun alpha(colour: Int, a: Int) = (colour and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

    /** A rounded box in [colour]: cards, wells, the Bug button. */
    fun box(context: Context, colour: Int, radiusDp: Int = CARD_RADIUS, strokeColour: Int? = null) = GradientDrawable().apply {
        val d = context.resources.displayMetrics.density
        cornerRadius = radiusDp * d
        setColor(colour)
        if (strokeColour != null) setStroke((1 * d).toInt().coerceAtLeast(1), strokeColour)
    }

    /** Paint for text drawn on custom views (pads, piano, timelines). */
    fun textPaint(context: Context, sizeSp: Float, bold: Boolean = false, colour: Int = text) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp, context.resources.displayMetrics)
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        color = colour
    }

    /** Pad colours for the Sampler's banks A–D (the Push 2 has its own nearest matches). */
    val banks get() = intArrayOf(blue, green, 0xFFE0605A.toInt(), 0xFF9AA3B2.toInt())

    /**
     * Track and clip colours for timelines and edit strips: muted, so they sit on the dark screen,
     * and told apart by lightness as well as hue.
     */
    val lanes = intArrayOf(
        0xFF4C7DFF.toInt(), 0xFFE08A3C.toInt(), 0xFF3DBE6E.toInt(), 0xFFB36BE0.toInt(),
        0xFFE0C23C.toInt(), 0xFF3CB8C8.toInt(), 0xFFE05A7A.toInt(), 0xFF8C96A8.toInt(),
    )
}
