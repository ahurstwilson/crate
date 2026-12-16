package app.crate.feature.studio

import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import app.crate.core.bugreport.CrateActivity
import app.crate.feature.recorder.Tracklist
import app.crate.core.ui.Ui
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Studio's first screen: start a song, or open one. */
class StudioActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val store by lazy { SongStore(this) }
    private lateinit var listBox: LinearLayout
    private val status by lazy { ui.text("Reading your folder…", 14f, 0.7f) }
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        listBox = ui.column()
        setContentView(ui.page(
            ui.title("Studio"),
            ui.text("Layer your edits, kit pads and sound files on up to 8 tracks, all at one tempo, then mix them down to a WAV. " +
                "Each clip keeps its own copy of the sound, so nothing it came from is changed.", 14f, 0.7f),
            ui.gap(8),
            ui.row(ui.button("New song") { newSong() }, ui.button("New show") { newSong(show = true) }),
            ui.text("A show is for a radio show: recordings from the Recorder end to end, with your voice on top.", 12f, 0.6f),
            status,
            ui.heading("Your songs"),
            listBox,
        ))
    }

    override fun onStart() {
        super.onStart()
        if (!busy) load()
    }

    private fun load() {
        if (!store.hasFolder()) { status.text = "No folder chosen yet: choose one on Crate's first screen."; return }
        thread(name = "song-list") {
            val result = runCatching { store.list() }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { show(it) }.onFailure { status.text = "Couldn't read your folder: ${it.message}" }
            }
        }
    }

    private fun show(items: List<SongStore.Item>) {
        listBox.removeAllViews()
        status.text = if (items.isEmpty()) "No songs yet: tap New song." else ""
        val date = SimpleDateFormat("d MMM yyyy", Locale.UK)
        items.forEach { item ->
            val s = item.song
            val ms = (s.beats * 60_000 / s.bpm).toLong()
            val kind = if (s.show != null) "Show" else "${"%.1f".format(s.bpm)} BPM"
            listBox.addView(ui.card(
                ui.text(item.name, 17f),
                ui.text("$kind · ${s.tracks.size} tracks · ${s.clipCount} clips · ${Tracklist.time(ms)} · ${date.format(Date(item.project.savedAt))}", 13f, 0.7f),
            ).apply { setOnClickListener { SongActivity.open(this@StudioActivity, item.folderName) } })
        }
    }

    private fun newSong(show: Boolean = false) {
        if (busy) return
        if (!store.hasFolder()) { status.text = "Choose a folder on Crate's first screen first."; return }
        val suggested = (if (show) "Show " else "Song ") + SimpleDateFormat("d MMM", Locale.UK).format(Date())
        val edit = EditText(this).apply { setText(suggested); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        AlertDialog.Builder(this).setTitle(if (show) "Name the show" else "Name the song").setView(edit)
            .setPositiveButton("Make it") { _, _ ->
                val name = edit.text.toString().trim().ifBlank { suggested }
                busy = true
                thread(name = "song-make") {
                    val result = runCatching { if (show) store.createShow(name) else store.create(name) }
                    runOnUiThread {
                        busy = false
                        if (isDestroyed) return@runOnUiThread
                        result.onSuccess { SongActivity.open(this, it.folderName) }
                            .onFailure { Log.e(SongStore.TAG, "Couldn't make the song", it); status.text = "Couldn't make the song: ${it.message}" }
                    }
                }
            }.setNegativeButton("Cancel", null).show()
    }
}
