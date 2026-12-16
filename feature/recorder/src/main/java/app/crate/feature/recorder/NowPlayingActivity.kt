package app.crate.feature.recorder

import app.crate.core.ui.Ui
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.crate.core.bugreport.CrateActivity
import app.crate.feature.records.Record
import app.crate.feature.records.RecordsRepo
import org.json.JSONObject

/**
 * Pick what's playing: search your Records list (recently played first), then the track, or
 * "just the record". Or type it in for something that isn't in Records.
 * The time comes from the screen that opened this (the moment "Now playing" was tapped).
 */
class NowPlayingActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private var atMs = 0L
    private lateinit var search: EditText
    private lateinit var header: TextView
    private lateinit var list: ListView
    private var openRecord: Record? = null
    private var rows: List<Row> = emptyList()

    private class Row(val title: String, val detail: String, val onTap: () -> Unit)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        atMs = intent.getLongExtra(EXTRA_AT, 0)
        search = EditText(this).apply {
            hint = "Search artist, title or label"
            inputType = InputType.TYPE_CLASS_TEXT
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { openRecord = null; show() }
            })
        }
        header = ui.text("", 14f, 0.7f)
        list = ListView(this).apply {
            adapter = Adapter()
            setOnItemClickListener { _, _, pos, _ -> rows.getOrNull(pos)?.onTap?.invoke() }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(16), ui.dp(16), ui.dp(16), 0)
            addView(ui.title("Now playing"))
            addView(ui.text("At ${Tracklist.time(atMs)} in the recording", 14f, 0.7f))
            addView(ui.row(search, ui.button("Type it in") { typeIt() }).apply {
                (getChildAt(0).layoutParams as LinearLayout.LayoutParams).weight = 2f
            })
            addView(header)
        }
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(top)
            addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        ViewCompat.setOnApplyWindowInsetsListener(screen) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(screen)
        header.text = "Opening your records…"
        onBackPressedDispatcher.addCallback(this, backToList)
        RecordsRepo.load(this) { show() }
    }

    /** Back goes from a record's tracks to the list first. */
    private val backToList = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { openRecord = null; show() }
    }

    private fun show() {
        val c = RecordsRepo.collection
        val record = openRecord
        rows = when {
            c == null -> {
                header.text = RecordsRepo.loadError ?: "Couldn't open your records."
                emptyList()
            }
            record != null -> {
                header.text = "${record.name} · pick the track (Back for the list)"
                listOf(Row("Just the record", "No track picked") { pick(recordEntry(record)) }) +
                    record.tracks.map { t ->
                        val bpm = if (t.bpm > 0) " · %.1f BPM".format(t.bpm) else ""
                        Row("${t.position}  ${t.title}", (t.artist.ifBlank { record.artist }) + bpm) {
                            pick(Entry(atMs, Entry.TRACK, artist = t.artist.ifBlank { record.artist }, title = t.title,
                                record = record.title, position = t.position, instanceId = record.instanceId, bpm = t.bpm))
                        }
                    }
            }
            c.records.isEmpty() -> {
                header.text = "Your Records list is empty. Import it from Discogs in Records, or tap “Type it in”."
                emptyList()
            }
            else -> {
                val q = search.text.toString().trim().lowercase()
                val recent = recent(this).mapNotNull { c.record(it) }
                val found = if (q.isEmpty()) recent + c.records.filter { it !in recent }.sortedBy { it.artist.lowercase() }
                else c.records.filter { r ->
                    listOf(r.artist, r.title, r.label, r.catNo).any { it.lowercase().contains(q) } ||
                        r.tracks.any { it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) }
                }
                header.text = when {
                    q.isNotEmpty() -> "${found.size} found"
                    recent.isNotEmpty() -> "Recently played first, then A to Z"
                    else -> "A to Z by artist"
                }
                found.map { r ->
                    Row(r.name, listOfNotNull(r.label.takeIf { it.isNotBlank() }, r.format.takeIf { it.isNotBlank() },
                        "${r.tracks.size} tracks").joinToString(" · ")) {
                        openRecord = r
                        show()
                    }
                }
            }
        }
        backToList.isEnabled = openRecord != null
        (list.adapter as BaseAdapter).notifyDataSetChanged()
        list.setSelection(0)
    }

    private fun recordEntry(r: Record) = Entry(atMs, Entry.RECORD, artist = r.artist, title = r.title, record = r.title, instanceId = r.instanceId)

    private fun typeIt() {
        val edit = EditText(this).apply {
            hint = "Artist – Title"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(search.text)
        }
        AlertDialog.Builder(this)
            .setTitle("What's playing?")
            .setView(edit)
            .setPositiveButton("Add") { _, _ ->
                val t = edit.text.toString().trim()
                if (t.isNotEmpty()) pick(Entry(atMs, Entry.TYPED, title = t))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pick(e: Entry) {
        if (e.instanceId != 0L) remember(this, e.instanceId)
        setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_ENTRY, e.toJson().toString()))
        finish()
    }

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = rows[position]
            val v = (convertView as? LinearLayout) ?: LinearLayout(this@NowPlayingActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10))
                addView(ui.text("", 16f))
                addView(ui.text("", 13f, 0.6f))
            }
            (v.getChildAt(0) as TextView).text = row.title
            (v.getChildAt(1) as TextView).text = row.detail
            return v
        }
    }

    companion object {
        private const val EXTRA_AT = "at"
        private const val EXTRA_ENTRY = "entry"
        private const val RECENT = 20

        fun intent(context: Context, atMs: Long): Intent =
            Intent(context, NowPlayingActivity::class.java).putExtra(EXTRA_AT, atMs)

        /** The picked entry, or null if cancelled. */
        fun result(resultCode: Int, data: Intent?): Entry? {
            if (resultCode != Activity.RESULT_OK) return null
            val json = data?.getStringExtra(EXTRA_ENTRY) ?: return null
            return runCatching { Entry.fromJson(JSONObject(json)) }.getOrNull()
        }

        private fun recent(context: Context): List<Long> =
            context.getSharedPreferences("recorder", Context.MODE_PRIVATE).getString("recent", "").orEmpty()
                .split(',').mapNotNull { it.toLongOrNull() }

        private fun remember(context: Context, instanceId: Long) {
            val list = (listOf(instanceId) + recent(context).filter { it != instanceId }).take(RECENT)
            context.getSharedPreferences("recorder", Context.MODE_PRIVATE).edit().putString("recent", list.joinToString(",")).apply()
        }
    }
}
