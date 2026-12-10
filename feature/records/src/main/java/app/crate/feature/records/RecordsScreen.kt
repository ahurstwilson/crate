package app.crate.feature.records

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.crate.core.bugreport.CrateActivity

/**
 * Base for the Records screens: loads the collection, redraws when it changes,
 * and has the small layout helpers the screens share.
 */
abstract class RecordsScreen : CrateActivity() {
    private val onChange: () -> Unit = { if (!isFinishing) refresh() }

    /** Build the screen. Called once the collection is loaded (or failed to load). */
    abstract fun build(): View

    /** Redraw what can change. */
    open fun refresh() {}

    val collection: Collection? get() = RecordsRepo.collection

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Opening your records…"; setPadding(dp(20), dp(60), dp(20), 0) })
        RecordsRepo.load(this) {
            if (isFinishing || isDestroyed) return@load
            setContentView(withInsets(build()))
            RecordsRepo.listen(onChange)
            refresh()
        }
    }

    override fun onPause() {
        RecordsRepo.saveNow()
        super.onPause()
    }

    override fun onDestroy() {
        RecordsRepo.unlisten(onChange)
        super.onDestroy()
    }

    private fun withInsets(v: View): View {
        ViewCompat.setOnApplyWindowInsetsListener(v) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        return v
    }

    // Layout helpers

    fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    fun column(padding: Int = 20, vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(padding)
        setPadding(p, p, p, p)
        views.forEach { addView(it) }
    }

    /** A scrolling page with room at the bottom for the bug button. */
    fun page(vararg views: View): View {
        val col = column(20, *views)
        col.setPadding(dp(20), dp(20), dp(20), dp(96))
        return ScrollView(this).apply { addView(col) }
    }

    fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it) }
    }

    fun title(s: String) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
        typeface = Typeface.DEFAULT_BOLD
    }

    fun heading(s: String) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, 0, 0, dp(6))
    }

    fun text(s: String = "", size: Float = 15f, alpha: Float = 1f) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        this.alpha = alpha
    }

    fun big(s: String = "") = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
        typeface = Typeface.DEFAULT_BOLD
    }

    fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    fun card(vararg content: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(14)
        setPadding(p, p, p, p)
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), 0x55888888)
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(12) }
        content.forEach { addView(it) }
    }

    fun numberField(hint: String, onChange: (Double?) -> Unit) = EditText(this).apply {
        this.hint = hint
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        minEms = 4
        addTextChangedListener(afterChange { onChange(it.replace(',', '.').replace('−', '-').toDoubleOrNull()) })
    }

    fun weighted(v: View, weight: Float = 1f): View = v.apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)
    }

    /** A big area that counts taps the moment a finger lands. */
    fun tapPad(label: String, onTap: (Long) -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        typeface = Typeface.DEFAULT_BOLD
        minHeight = dp(150)
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(0x332E7D32)
            setStroke(dp(2), 0xFF2E7D32.toInt())
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(10); bottomMargin = dp(10) }
        isHapticFeedbackEnabled = true
        setOnTouchListener { v, e ->
            if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN || e.actionMasked == android.view.MotionEvent.ACTION_POINTER_DOWN) {
                onTap(e.eventTime)
                v.alpha = 0.6f
                v.postDelayed({ v.alpha = 1f }, 80)
                v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            }
            true
        }
    }

    /** A pick-a-track dialog with a search box. Tracks with a BPM come first. */
    fun pickTrack(titleText: String, onlyWithBpm: Boolean, onPick: (Record, Track) -> Unit) {
        val all = (collection?.allTracks() ?: emptyList())
            .filter { !onlyWithBpm || it.second.bpm > 0 }
            .sortedWith(compareBy({ it.second.bpm <= 0 }, { it.first.artist.lowercase() }, { it.first.title.lowercase() }, { it.second.position }))
        if (all.isEmpty()) {
            AlertDialog.Builder(this).setTitle(titleText)
                .setMessage(if (onlyWithBpm) "No tracks have a BPM yet. Open a record and tap along to a track first." else "No tracks yet. Import from Discogs first.")
                .setPositiveButton("OK", null).show()
            return
        }
        var shown = all
        val list = ListView(this)
        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(p: Int) = shown[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
                val (r, t) = shown[p]
                val tv = (convert as? TextView) ?: text().apply { setPadding(dp(8), dp(10), dp(8), dp(10)) }
                tv.text = trackLine(r, t)
                return tv
            }
        }
        list.adapter = adapter
        val search = EditText(this).apply {
            hint = "Search artist, title or track"
            addTextChangedListener(afterChange { q ->
                shown = if (q.isBlank()) all else all.filter { (r, t) -> matches(q, r, t) }
                adapter.notifyDataSetChanged()
            })
        }
        val box = column(12, search, list)
        list.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(380))
        val dialog = AlertDialog.Builder(this).setTitle(titleText).setView(box).setNegativeButton("Cancel", null).create()
        list.setOnItemClickListener { _, _, p, _ -> val (r, t) = shown[p]; dialog.dismiss(); onPick(r, t) }
        dialog.show()
    }
}

fun matches(q: String, r: Record, t: Track?): Boolean {
    val words = q.lowercase().split(' ').filter { it.isNotBlank() }
    val hay = (r.artist + " " + r.title + " " + r.label + " " + (t?.let { it.title + " " + it.artist + " " + it.position } ?: "")).lowercase()
    return words.all { it in hay }
}

/** "Artist – Record, A1 Title · 122.0 BPM" */
fun trackLine(r: Record, t: Track): String {
    val bpm = if (t.bpm > 0) " · ${bpmText(t.bpm)} BPM" else ""
    val pos = if (t.position.isNotBlank()) "${t.position} " else ""
    return "${r.artist} – ${r.title}\n$pos${t.title}$bpm"
}

/** Short name for a deck line: "Record, A1". */
fun shortName(r: Record, t: Track): String =
    "${r.artist} – ${r.title}, " + (t.position.ifBlank { t.title })

fun afterChange(f: (String) -> Unit) = object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
    override fun afterTextChanged(s: Editable?) = f(s?.toString() ?: "")
}

/** A picture of the pitch fader: middle, ends, and a mark where to set it. */
class FaderView(context: Context) : View(context) {
    var range: Int = 8
        set(v) { field = v; invalidate() }
    /** Where to set it, in %; null hides the mark. */
    var percent: Double? = null
        set(v) { field = v; invalidate() }

    private val density = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3 * density; color = 0xFF888888.toInt() }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2E7D32.toInt() }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * density; color = 0xFF888888.toInt(); textAlign = Paint.Align.CENTER }

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension(MeasureSpec.getSize(w), (64 * density).toInt())

    override fun onDraw(c: Canvas) {
        val pad = 24 * density
        val y = 22 * density
        val left = pad
        val right = width - pad
        val mid = (left + right) / 2
        c.drawLine(left, y, right, y, line)
        for (x in listOf(left, mid, right)) c.drawLine(x, y - 9 * density, x, y + 9 * density, line)
        for (q in listOf(-0.5f, 0.5f)) {
            val x = mid + q * (right - left) / 2
            c.drawLine(x, y - 5 * density, x, y + 5 * density, line)
        }
        val ty = y + 30 * density
        c.drawText("−$range", left, ty, label)
        c.drawText("0", mid, ty, label)
        c.drawText("+$range", right, ty, label)
        percent?.let { p ->
            val f = (p / range).coerceIn(-1.0, 1.0).toFloat()
            val x = mid + f * (right - left) / 2
            c.drawRoundRect(x - 7 * density, y - 15 * density, x + 7 * density, y + 15 * density, 4 * density, 4 * density, mark)
        }
    }
}
