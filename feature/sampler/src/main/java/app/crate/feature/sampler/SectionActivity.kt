package app.crate.feature.sampler

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import app.crate.core.bugreport.CrateActivity
import app.crate.feature.recorder.Entry
import app.crate.feature.recorder.RecordingStore
import app.crate.feature.recorder.Tracklist
import app.crate.feature.recorder.Ui
import app.crate.feature.recorder.WavPlayer
import java.io.File
import kotlin.concurrent.thread

/**
 * Picks the part of a recording or file to chop (up to 2 minutes), listens to it, and makes the kit.
 */
class SectionActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val main = Handler(Looper.getMainLooper())

    private var source: SourceWav? = null
    private var player: WavPlayer? = null
    private var from = From()
    private var entries: List<Entry> = emptyList()
    private var lengthMs = 0L
    private var startMs = 0L
    private var sectionMs = 20_000L
    private var busy = false

    private lateinit var status: TextView
    private lateinit var overview: OverviewView
    private lateinit var where: TextView
    private lateinit var listenButton: Button
    private lateinit var nameEdit: EditText
    private lateinit var makeButton: Button
    private lateinit var trackBox: LinearLayout
    private lateinit var controls: LinearLayout

    private val tick = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && p.isPlaying) {
                val pos = p.positionMs
                overview.playMs = pos
                if (pos >= startMs + sectionMs) stopListening()
            }
            main.postDelayed(this, 50)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = ui.text("Opening…", 14f, 0.8f)
        overview = OverviewView(this).apply { onTap = { ms -> setStart(ms) } }
        where = ui.text("", 16f)
        listenButton = ui.button("▶ Listen") { listen() }
        nameEdit = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; hint = "Kit name" }
        makeButton = ui.bigButton("Chop it", 0xFF1E88E5.toInt()) { make() }
        trackBox = ui.column()
        val lengths = listOf(2_000L to "2 s", 5_000L to "5 s", 10_000L to "10 s", 20_000L to "20 s", 30_000L to "30 s", 60_000L to "1 min", 120_000L to "2 min")
        controls = ui.column(
            ui.text("Tap the picture to start there. The blue part goes onto the pads.", 14f, 0.7f),
            overview,
            where,
            ui.row(*lengths.take(4).map { (ms, label) -> ui.button(label) { setLength(ms) } }.toTypedArray()),
            ui.row(*lengths.drop(4).map { (ms, label) -> ui.button(label) { setLength(ms) } }.toTypedArray()),
            ui.text("Move the start:", 14f, 0.7f),
            ui.row(
                ui.button("−5 s") { setStart(startMs - 5000) }, ui.button("−1 s") { setStart(startMs - 1000) },
                ui.button("−0.1") { setStart(startMs - 100) }, ui.button("+0.1") { setStart(startMs + 100) },
                ui.button("+1 s") { setStart(startMs + 1000) }, ui.button("+5 s") { setStart(startMs + 5000) },
            ),
            listenButton,
            trackBox,
            ui.heading("Name"),
            nameEdit,
            ui.gap(8),
            makeButton,
            ui.text("Up to 2 minutes. You can cut it up any way you like on the next screen.", 13f, 0.6f),
        ).apply { visibility = android.view.View.GONE }
        setContentView(ui.page(ui.title("Pick the part"), status, controls))
        prepare()
    }

    override fun onStart() {
        super.onStart()
        main.post(tick)
    }

    override fun onStop() {
        main.removeCallbacks(tick)
        stopListening()
        super.onStop()
    }

    override fun onDestroy() {
        player?.release()
        source?.close()
        super.onDestroy()
    }

    private fun prepare() {
        val folder = intent.getStringExtra(EXTRA_RECORDING)
        val file = intent.data
        thread(name = "section-open") {
            val result = runCatching {
                val uri: Uri
                if (folder != null) {
                    val store = RecordingStore(this)
                    val item = store.open(folder) ?: error("Couldn't find that recording")
                    val audio = store.audioFile(item) ?: error("The recording's sound file is missing")
                    uri = audio.uri
                    from = From(From.RECORDING, item.name, item.folderName)
                    entries = item.recording.sorted().filter { it.isMusic }
                } else {
                    val f = file ?: error("No file given")
                    val name = Decoder.displayName(this, f)
                    from = From(From.FILE, name)
                    uri = if (SourceWav.isWav(this, f)) f else {
                        val out = File(cacheDir, "import.wav")
                        val whole = Decoder.toWav(this, f, out) { pct -> runOnUiThread { status.text = "Reading $name… $pct%" } }
                        if (!whole) runOnUiThread { toastLong("Long file: only the first ${Decoder.MAX_MINUTES} minutes were read.") }
                        Uri.fromFile(out)
                    }
                }
                val s = SourceWav(this, uri)
                source = s
                player = WavPlayer(this, uri)
                s.overview(600) to s.lengthMs
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { (peaks, len) -> ready(peaks, len) }.onFailure {
                    Log.e(KitStore.TAG, "Couldn't open the source", it)
                    status.text = "Couldn't open it: ${it.message}. Android can read most MP3, WAV, FLAC, M4A and OGG files."
                }
            }
        }
    }

    private fun ready(peaks: FloatArray, len: Long) {
        lengthMs = len
        overview.lengthMs = maxOf(1, len)
        overview.peaks = peaks
        overview.marks = entries.map { it.atMs }
        status.text = "${from.name} · ${Tracklist.time(len)}"
        sectionMs = minOf(len, if (len <= Kit.MAX_SECONDS * 1000L) len else 20_000L)
        setStart(0)
        nameEdit.setText(defaultName())
        controls.visibility = android.view.View.VISIBLE
        if (entries.isNotEmpty()) {
            trackBox.addView(ui.heading("Start at a track"))
            entries.forEach { e ->
                trackBox.addView(ui.button("${Tracklist.time(e.atMs)}  ${e.describe()}") { setStart(e.atMs) }.apply {
                    gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                })
            }
        }
    }

    private fun defaultName(): String {
        val what = whatAt(startMs)?.let { listOf(it.artist, it.title).filter(String::isNotBlank).joinToString(" – ") }
        return "Kit – " + (what?.ifBlank { null } ?: from.name.substringBeforeLast('.'))
    }

    private fun whatAt(ms: Long): Entry? = entries.lastOrNull { it.atMs <= ms }

    private fun setLength(ms: Long) {
        sectionMs = minOf(ms, lengthMs)
        setStart(startMs)
    }

    private fun setStart(ms: Long) {
        val name = nameEdit.text.toString()
        val wasDefault = name.isBlank() || name == defaultName()
        startMs = ms.coerceIn(0, maxOf(0, lengthMs - sectionMs))
        overview.startMs = startMs
        overview.sectionMs = sectionMs
        where.text = "From ${time(startMs)} to ${time(startMs + sectionMs)} (${"%.1f".format(sectionMs / 1000.0)} s)" +
            (whatAt(startMs)?.let { "\nPlaying then: ${it.describe()}" } ?: "")
        if (wasDefault && controls.visibility == android.view.View.VISIBLE) nameEdit.setText(defaultName())
        if (player?.isPlaying == true) { stopListening(); listen() }
    }

    private fun time(ms: Long) = Tracklist.time(ms) + ".%d".format((ms % 1000) / 100)

    private fun listen() {
        val p = player ?: return
        if (p.isPlaying) return stopListening()
        p.seekTo(startMs)
        p.play()
        listenButton.text = "■ Stop"
    }

    private fun stopListening() {
        player?.let { if (it.isPlaying) it.pause() }
        overview.playMs = -1
        if (::listenButton.isInitialized) listenButton.text = "▶ Listen"
    }

    private fun make() {
        val s = source ?: return
        if (busy) return
        if (!KitStore(this).hasFolder()) return toastLong("Choose a folder on Crate's first screen first.")
        busy = true
        stopListening()
        makeButton.isEnabled = false
        makeButton.text = "Making the kit…"
        val name = nameEdit.text.toString().trim().ifBlank { defaultName() }
        val start = startMs
        val len = sectionMs
        val f = From(from.kind, from.name, from.folder, start, len, whatAt(start)?.describe() ?: "")
        thread(name = "kit-make") {
            val result = runCatching {
                val stereo = s.section(start, len)
                if (stereo.size < Kit.RATE / 5) error("That part is too short")
                KitStore(this).create(name, Kit(from = f), stereo)
            }
            runOnUiThread {
                busy = false
                makeButton.isEnabled = true
                makeButton.text = "Chop it"
                result.onSuccess { item ->
                    KitActivity.open(this, item.folderName)
                    finish()
                }.onFailure {
                    Log.e(KitStore.TAG, "Couldn't make the kit", it)
                    toastLong("Couldn't make the kit: ${it.message}")
                }
            }
        }
    }

    private fun toastLong(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show()

    companion object {
        private const val EXTRA_RECORDING = "recording"

        fun openRecording(context: Context, folder: String) =
            context.startActivity(Intent(context, SectionActivity::class.java).putExtra(EXTRA_RECORDING, folder))

        fun openFile(context: Context, uri: Uri) =
            context.startActivity(Intent(context, SectionActivity::class.java).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}
