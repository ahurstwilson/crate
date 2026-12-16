package app.crate.feature.recorder

import app.crate.core.ui.Ui
import android.app.AlertDialog
import android.os.Bundle
import android.util.Log
import android.widget.LinearLayout
import app.crate.core.bugreport.CrateActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Crate: everything you've made, starting with recordings. Read straight from the project folders
 * in your folder, so it always matches the files. (Samples, kits and edits join it with their tools.)
 */
class LibraryActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val store by lazy { RecordingStore(this) }
    private lateinit var listBox: LinearLayout
    private val status by lazy { ui.text("Reading your folder…", 14f, 0.7f) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        listBox = ui.column()
        setContentView(ui.page(
            ui.title("Crate"),
            ui.text("Your recordings, newest first. They're in your folder under Projects, one folder each.", 14f, 0.7f),
            status,
            listBox,
        ))
    }

    override fun onStart() {
        super.onStart()
        load()
    }

    private fun load() {
        if (!store.hasFolder()) {
            status.text = "No folder chosen yet: choose one on Crate's first screen."
            return
        }
        thread(name = "crate-list") {
            val recovered = ArrayList<String>()
            val result = runCatching { store.list(recovered) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { show(it) }.onFailure {
                    Log.e(RecordingStore.TAG, "Couldn't list recordings", it)
                    status.text = "Couldn't read your folder: ${it.message}"
                }
                if (recovered.isNotEmpty()) AlertDialog.Builder(this)
                    .setTitle("Recording rescued")
                    .setMessage("Crate stopped before it could finish ${recovered.joinToString { "“$it”" }}. It's been repaired; at most a couple of seconds at the end are missing.")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    private fun show(items: List<RecordingStore.Item>) {
        listBox.removeAllViews()
        status.text = if (items.isEmpty()) "Nothing here yet. Record something in Recorder." else "${items.size} recordings"
        val date = SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.UK)
        val live = RecorderService.liveFolder
        items.forEach { item ->
            val r = item.recording
            val state = when {
                item.folderName == live -> " · recording now"
                r.state == Recording.RECOVERED -> " · rescued after a crash"
                else -> ""
            }
            val tracks = if (r.trackCount > 0) " · ${r.trackCount} tracks" else ""
            listBox.addView(ui.card(
                ui.text(item.name, 17f),
                ui.text("${date.format(Date(r.startedAt))} · ${Tracklist.time(r.lengthMs)} · ${r.sourceName}$tracks$state", 13f, 0.7f),
            ).apply {
                setOnClickListener {
                    if (item.folderName == live) startActivity(android.content.Intent(this@LibraryActivity, RecorderActivity::class.java))
                    else RecordingActivity.open(this@LibraryActivity, item.folderName)
                }
            })
        }
    }
}
