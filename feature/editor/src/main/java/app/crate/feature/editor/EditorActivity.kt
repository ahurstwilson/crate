package app.crate.feature.editor

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import app.crate.core.bugreport.CrateActivity
import app.crate.feature.recorder.RecorderService
import app.crate.feature.recorder.RecordingStore
import app.crate.feature.recorder.Tracklist
import app.crate.feature.recorder.Ui
import app.crate.feature.sampler.Decoder
import app.crate.feature.sampler.SourceWav
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.round

/** The Editor's first screen: start an edit from a track in a recording or from a file, or open one. */
class EditorActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val store by lazy { EditStore(this) }
    private lateinit var listBox: LinearLayout
    private val status by lazy { ui.text("Reading your folder…", 14f, 0.7f) }
    private var busy = false

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) fromFile(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        listBox = ui.column()
        setContentView(ui.page(
            ui.title("Editor"),
            ui.text("Your own edits of tracks: the beat and the sections are found for you, then you rearrange them on the beat. The original is never changed: an edit keeps its own copy.", 14f, 0.7f),
            ui.gap(8),
            ui.button("New edit of a track from a recording") { pickRecording() },
            ui.button("New edit of a file (MP3, WAV, FLAC…)") { pickFile.launch(arrayOf("audio/*")) },
            status,
            ui.heading("Your edits"),
            listBox,
        ))
    }

    override fun onStart() {
        super.onStart()
        if (!busy) load()
    }

    private fun load() {
        if (!store.hasFolder()) { status.text = "No folder chosen yet: choose one on Crate's first screen."; return }
        thread(name = "edit-list") {
            val result = runCatching { store.list() }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { show(it) }.onFailure { status.text = "Couldn't read your folder: ${it.message}" }
            }
        }
    }

    private fun show(items: List<EditStore.Item>) {
        listBox.removeAllViews()
        status.text = if (items.isEmpty()) "No edits yet." else ""
        val date = SimpleDateFormat("d MMM yyyy", Locale.UK)
        items.forEach { item ->
            val e = item.edit
            val bars = (e.beats / e.beatsPerBar).toInt()
            listBox.addView(ui.card(
                ui.text(item.name, 17f),
                ui.text("${"%.1f".format(e.bpm)} BPM · $bars bars · ${e.blocks.size} blocks · ${date.format(Date(item.project.savedAt))}" +
                    (e.what.ifBlank { e.fromName }.takeIf { it.isNotBlank() }?.let { " · from $it" } ?: ""), 13f, 0.7f),
            ).apply { setOnClickListener { EditActivity.open(this@EditorActivity, item.folderName) } })
        }
    }

    // ---------------------------------------------------------------- new edits

    private fun pickRecording() {
        if (busy) return
        thread(name = "recording-list") {
            val result = runCatching { RecordingStore(this).list() }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val all = result.getOrElse { status.text = "Couldn't read your recordings: ${it.message}"; return@runOnUiThread }
                    .filter { it.folderName != RecorderService.liveFolder }
                if (all.isEmpty()) { status.text = "No recordings yet. Record something in Recorder first, or use a file."; return@runOnUiThread }
                val date = SimpleDateFormat("d MMM, HH:mm", Locale.UK)
                AlertDialog.Builder(this).setTitle("Which recording?")
                    .setItems(all.map { "${it.name}\n${date.format(Date(it.recording.startedAt))} · ${Tracklist.time(it.recording.lengthMs)}" }.toTypedArray()) { _, i ->
                        pickTrack(all[i])
                    }.setNegativeButton("Cancel", null).show()
            }
        }
    }

    /** A track from the recording's tracklist (from when it went on to when the next one did), or all of it. */
    private fun pickTrack(item: RecordingStore.Item) {
        val rec = item.recording
        val music = rec.sorted().filter { it.isMusic }
        val tracks = music.mapIndexed { i, e -> Triple(e.forTracklist().ifBlank { e.describe() }, e.atMs, music.getOrNull(i + 1)?.atMs ?: rec.lengthMs) }
        val choices = tracks + Triple("The whole recording", 0L, rec.lengthMs)
        AlertDialog.Builder(this).setTitle("Which track?")
            .setItems(choices.map { (name, a, b) -> "$name (${Tracklist.time(a)}, ${Tracklist.time(b - a)} long)" }.toTypedArray()) { _, i ->
                val (name, a, b) = choices[i]
                if (b - a > MAX_MS) status.text = "That's over ${MAX_MS / 60_000} minutes: the edit will use the first ${MAX_MS / 60_000}."
                askName(if (i < tracks.size) "$name edit" else "${item.name} edit") { n ->
                    val file = RecordingStore(this).audioFile(item) ?: return@askName run { status.text = "The recording's audio file is missing." }
                    val edit = Edit(fromKind = Edit.RECORDING, fromName = item.name, fromFolder = item.folderName, fromStartMs = a,
                        what = if (i < tracks.size) name else "")
                    make(n, edit, file.uri, a * rec.sampleRate / 1000, minOf(b - a, MAX_MS) * rec.sampleRate / 1000)
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun fromFile(uri: Uri) {
        if (busy) return
        val display = Decoder.displayName(this, uri)
        askName(display.substringBeforeLast('.') + " edit") { n ->
            busy = true
            status.text = "Reading the file…"
            thread(name = "edit-decode") {
                val result = runCatching {
                    if (SourceWav.isWav(this, uri)) uri else {
                        val tmp = File(cacheDir, "edit-source.wav")
                        Decoder.toWav(this, uri, tmp) { p -> runOnUiThread { status.text = "Reading the file… $p%" } }
                        Uri.fromFile(tmp)
                    }
                }
                runOnUiThread {
                    busy = false
                    result.onSuccess { src ->
                        make(n, Edit(fromKind = Edit.FILE_KIND, fromName = display), src, 0, MAX_MS * 48)
                    }.onFailure { status.text = "Couldn't read that file: ${it.message}" }
                }
            }
        }
    }

    private fun askName(suggested: String, then: (String) -> Unit) {
        val edit = EditText(this).apply { setText(suggested); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        AlertDialog.Builder(this).setTitle("Name the edit").setView(edit)
            .setPositiveButton("Make it") { _, _ -> then(edit.text.toString().trim().ifBlank { suggested }) }
            .setNegativeButton("Cancel", null).show()
    }

    /** Copies the sound in, finds its beat and sections, starts the edit as the original, and opens it. */
    private fun make(name: String, edit: Edit, source: Uri, startFrame: Long, frames: Long) {
        if (!store.hasFolder()) { status.text = "Choose a folder on Crate's first screen first."; return }
        busy = true
        status.text = "Copying the sound…"
        thread(name = "edit-make") {
            val result = runCatching {
                // For a file, [frames] was a guess at 48 kHz: the store keeps to the file's real length.
                val item = store.create(name, edit, source, startFrame, frames) { p -> runOnUiThread { status.text = "Copying the sound… $p%" } }
                runOnUiThread { status.text = "Finding the beat and the sections…" }
                val uri = store.sourceUri(item) ?: error("The copy went missing")
                SourceReader.open(this, uri).use { Finder.run(edit, it, findGrid = true) }
                edit.blocks.clear()
                edit.sections.forEach { s -> edit.blocks += Block(s.start, s.beats, s.name) }
                store.save(item, edit.toJson().toString())
            }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { EditActivity.open(this, it.folderName); status.text = ""; load() }
                    .onFailure { Log.e(EditStore.TAG, "Couldn't make the edit", it); status.text = "Couldn't make the edit: ${it.message}" }
                File(cacheDir, "edit-source.wav").delete()
            }
        }
    }

    companion object {
        /** Longest track an edit takes: plenty for extended mixes, and keeps the phone quick. */
        const val MAX_MS = 20 * 60_000L
    }
}

/** Finds an edit's beat grid (optionally) and sections, from a lighter mono copy of its sound. */
object Finder {
    fun run(edit: Edit, reader: SourceReader, findGrid: Boolean) {
        val rate0 = reader.info.sampleRate
        val step = if (rate0 >= 44_100) 4 else 2
        val rate = rate0 / step
        val mono = reader.mono(step)
        if (findGrid) {
            val g = Structure.grid(mono, rate, edit.beatsPerBar)
            edit.bpm = round(g.bpm * 100) / 100
            edit.firstBeat = g.firstBeat * step
        }
        val light = Edit(sampleRate = rate, frames = mono.size.toLong(), bpm = edit.bpm, firstBeat = edit.firstBeat / step, beatsPerBar = edit.beatsPerBar)
        edit.sections.clear()
        edit.sections.addAll(Structure.sections(mono, rate, light))
    }
}
