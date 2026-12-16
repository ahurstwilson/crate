package app.crate.core.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * The parts every screen is built from: pages, cards, headings, text, buttons, joined choices
 * and knobs. They all take their look from [Look] (and the theme), so screens never set colours
 * or sizes of their own.
 */
class Ui(private val context: Context) {
    init { Look.init(context) }

    fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    /**
     * A scrolling page with room at the bottom, clear of the system bars. Everything after a
     * [heading] is grouped into a card with it; the title and anything before the first heading
     * sit on the page itself.
     */
    fun page(vararg views: View): View {
        val col = Sections(context, cardBeforeHeading = false).apply {
            setPadding(dp(Look.PAGE_PAD), dp(Look.PAGE_PAD), dp(Look.PAGE_PAD), dp(48))
            views.forEach { addView(it) }
        }
        return scroll(col)
    }

    /** A scrolling view around [col], with the system bars kept clear. */
    fun scroll(col: View): View {
        val scroll = ScrollView(context).apply { addView(col); setBackgroundColor(Look.bg) }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        return scroll
    }

    /**
     * A column that groups what's added to it into cards: each [heading] starts a new card, and
     * what's added before the first heading goes into a card of its own. A card with nothing
     * showing in it hides itself.
     */
    fun sections(): LinearLayout = Sections(context, cardBeforeHeading = true)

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
        setTextSize(TypedValue.COMPLEX_UNIT_SP, Look.TITLE)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Look.text)
        // Clear of the Bug button in the top corner.
        setPadding(0, dp(4), dp(TOP_CLEAR), dp(4))
        tag = TITLE_TAG
    }

    /** A section heading: starts a new card in a [page] or [sections]. */
    fun heading(s: String) = TextView(context).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, Look.HEADING)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Look.text)
        setPadding(0, 0, 0, dp(6))
        tag = HEADING_TAG
    }

    /**
     * A line of text. Small or faded text (help lines, labels) all comes out in one size and
     * colour, [Look.HELP]; anything else is body text at its size.
     */
    fun text(s: String = "", size: Float = Look.BODY, alpha: Float = 1f) = TextView(context).apply {
        text = s
        if (size <= 13f || alpha < 1f) {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Look.HELP)
            setTextColor(Look.help)
            setLineSpacing(0f, 1.15f)
            setPadding(0, dp(2), 0, dp(4))
        } else {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setTextColor(Look.text)
        }
    }

    /** A help line: the one size and colour for every help line in the app. */
    fun help(s: String = "") = text(s, Look.HELP)

    fun big(s: String = "") = TextView(context).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, Look.BIG)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        gravity = Gravity.CENTER_HORIZONTAL
        setTextColor(Look.text)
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
        setTextColor(0xFFFFFFFF.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        typeface = Typeface.DEFAULT_BOLD
        background = Look.box(context, color, 18)
        minHeight = dp(76)
        setOnClickListener { onClick() }
    }

    /** A card: a rounded panel on the dark screen. */
    fun card(vararg content: View): LinearLayout = Card(context).apply { content.forEach { addView(it) } }

    /** A panel inside a card (a pedal, a list item that needs its own box): a darker rounded box. */
    fun panel(vararg content: View) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(12)
        setPadding(p, p, p, p)
        background = Look.box(context, Look.well, 12)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(8) }
        content.forEach { addView(it) }
    }

    /**
     * Choices shown as one row of joined buttons, the picked one filled (Pads / Notes, Snap,
     * Sound…). Pick with [mark]. Each button keeps its own click.
     */
    fun choices(vararg buttons: Button) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Look.box(context, Look.well, 12)
        val p = dp(4)
        setPadding(p, p, p, p)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(4); bottomMargin = dp(4) }
        buttons.forEach { b ->
            asChoice(b)
            addView(b, LinearLayout.LayoutParams(0, dp(44), 1f))
        }
    }

    /** Makes a button look like one of a row of joined [choices]. */
    fun asChoice(b: Button) {
        b.background = ContextCompat.getDrawable(context, R.drawable.crate_segment)
        b.setTextColor(ContextCompat.getColorStateList(context, R.color.crate_segment_text) ?: ColorStateList.valueOf(Look.help))
        b.minHeight = dp(44); b.minimumHeight = dp(44)
        b.minWidth = 0; b.minimumWidth = 0
        b.setPadding(dp(4), 0, dp(4), 0)
    }

    /** A knob for a sound setting: see [KnobView]. */
    fun knob(name: String, max: Int, home: Int = max / 2) = KnobView(context).apply {
        this.name = name; this.max = max; this.home = home
    }

    /** Knobs side by side, up to 4 in a row (3 when there are 5 or more), wrapping onto more rows. */
    fun knobs(vararg knobs: View): LinearLayout {
        // Always 3 or 4 to a row, so knobs are the same size everywhere; a lone knob sits on the left.
        val perRow = if (knobs.size == 4) 4 else 3
        val col = column()
        knobs.toList().chunked(perRow).forEach { chunk ->
            val r = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { (it.parent as? ViewGroup)?.removeView(it); r.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
            repeat(perRow - chunk.size) { r.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f)) }
            col.addView(r)
        }
        return col
    }

    fun gap(h: Int = 8) = View(context).apply { minimumHeight = dp(h) }

    companion object {
        /** Room kept clear on the right of a title for the Bug button (dp). */
        const val TOP_CLEAR = 88
        const val HEADING_TAG = "crate:heading"
        const val TITLE_TAG = "crate:title"
        val RED get() = Look.red
        val GREY get() = Look.control
        val AMBER get() = Look.amber
        val BLUE get() = Look.blue
        val GREEN get() = Look.green

        /** Shows a button as picked (filled) or not. Any old "✓ " in its text is dropped: the fill says it. */
        fun mark(b: Button, on: Boolean) {
            val base = b.text.toString().removePrefix("✓ ")
            if (b.text.toString() != base) b.text = base
            b.isSelected = on
            b.alpha = 1f
        }
    }
}

/** A card: rounded panel; hides itself (takes no room) when nothing in it is showing. */
internal class Card(context: Context) : LinearLayout(context) {
    private val d = context.resources.displayMetrics.density
    private val gapPx = (Look.CARD_GAP * d).toInt()

    init {
        orientation = VERTICAL
        Look.init(context)
        val p = (Look.CARD_PAD * d).toInt()
        // The gap above the card is part of its background, so a hidden card leaves no gap.
        background = InsetDrawable(Look.box(context, Look.card), 0, gapPx, 0, 0)
        setPadding(p, p + gapPx, p, p)
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        var any = false
        for (i in 0 until childCount) if (showing(getChildAt(i))) { any = true; break }
        if (!any) { setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), 0); return }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** Showing something: not hidden, and not a line of text with nothing in it. */
    private fun showing(v: View): Boolean =
        v.visibility != GONE && !(v is TextView && v !is Button && v.text.isNullOrEmpty())

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (measuredHeight == 0) return
        super.onLayout(changed, l, t, r, b)
    }
}

/** See [Ui.sections] and [Ui.page]. */
internal class Sections(context: Context, private val cardBeforeHeading: Boolean) : LinearLayout(context) {
    private var current: Card? = null

    init { orientation = VERTICAL }

    override fun addView(child: View, index: Int, params: ViewGroup.LayoutParams) {
        val tag = child.tag
        when {
            tag == Ui.HEADING_TAG -> {
                val card = Card(context)
                super.addView(card, -1, card.layoutParams)
                current = card
                card.addView(child, params)
            }
            // Titles, nested pages, cards made by hand and views before the first heading of a page stay loose.
            tag == Ui.TITLE_TAG || child is Sections || child is Card || (current == null && !cardBeforeHeading) ->
                super.addView(child, index, params)
            else -> {
                val card = current ?: Card(context).also { super.addView(it, -1, it.layoutParams); current = it }
                card.addView(child, params)
            }
        }
    }

    override fun removeAllViews() {
        super.removeAllViews()
        current = null
    }
}
