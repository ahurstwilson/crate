package app.crate.feature.recorder

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.documentfile.provider.DocumentFile
import app.crate.core.bugreport.CrateActivity
import app.crate.core.storage.ProjectStore
import app.crate.core.ui.Look
import app.crate.core.ui.Ui
import app.crate.feature.records.RecordsRepo
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * "Save as tracks…": a recording with a tracklist becomes one file per record, cut at the Now
 * playing taps. Each cut can be heard (a few seconds either side) and moved by ear; the moves are
 * kept with the recording. Files go to Exports/<recording name>/, with the details and cover inside.
 * The recording itself is only read.
 */
class TracksActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val store by lazy { RecordingStore(this) }
    private val prefs by lazy { getSharedPreferences("tracks", MODE_PRIVATE) }
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "tracks-save") }

    private var item: RecordingStore.Item? = null
    private var player: WavPlayer? = null
    private var playerLevelled = false
    private var lengthMs = 0L
    /** Tracks left unticked, by their place in the tracklist (time of the tap). */
    private val unticked = HashSet<Long>()
    private var format = TrackFormat.AIFF
    @Volatile private var saving = false
    @Volatile private var stop = false
    private var saved: List<TrackExport.Saved> = emptyList()

    private lateinit var nameText: TextView
    private lateinit var listHeading: TextView
    private lateinit var list: LinearLayout
    private lateinit var formatButtons: List<Button>
    private lateinit var levelledBox: CheckBox
    private lateinit var levelledHelp: TextView
    private lateinit var trimBox: CheckBox
    private lateinit var saveButton: Button
    private lateinit var progressText: TextView
    private lateinit var savedText: TextView
    private lateinit var shareButton: Button

    /** Stops a preview at the right place. */
    private var stopAtMs = -1L
    private val watch = object : Runnable {
        override fun run() {
            val p = player
            if (p != null && stopAtMs >= 0 && (!p.isPlaying || p.positionMs >= stopAtMs)) { p.pause(); stopAtMs = -1 }
            if (stopAtMs >= 0) main.postDelayed(this, 40)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val folder = intent.getStringExtra(EXTRA_FOLDER) ?: return finish()
        format = TrackFormat.parse(prefs.getString("format", null))
        nameText = ui.text("", 15f)
        listHeading = ui.heading("Tracks")
        list = ui.column()
        formatButtons = TrackFormat.entries.map { f -> ui.button(f.label) { format = f; prefs.edit().putString("format", f.name).apply(); showOptions() } }
        levelledBox = checkBox("Use the evened-out levels", prefs.getBoolean("levelled", true)) { prefs.edit().putBoolean("levelled", it).apply(); showOptions() }
        levelledHelp = ui.help("")
        trimBox = checkBox("Trim quiet and the needle drop at the start and end", prefs.getBoolean("trim", true)) { prefs.edit().putBoolean("trim", it).apply() }
        saveButton = ui.bigButton("Save", Ui.BLUE) { saveOrStop() }
        progressText = ui.text("", 15f)
        savedText = ui.text("", 15f)
        shareButton = ui.button("Share all (to Drive…)") { shareAll() }.apply { visibility = View.GONE }
        setContentView(ui.page(
            ui.title("Save as tracks"),
            nameText,
            ui.help("One file per record, cut where you tapped Now playing, ready for a USB stick or a laptop. Your recording isn't changed."),
            listHeading,
            ui.help("Each cut is at your tap. ▶ Before plays the 4 seconds up to the cut, ▶ After the 4 seconds from it. Move a cut with the arrows until it sits right; your moves are kept."),
            ui.row(ui.button("Tick all") { unticked.clear(); showList() }, ui.button("Untick all") { item?.let { i -> unticked.addAll(i.recording.entries.filter { it.isMusic }.map { it.atMs }) }; showList() }),
            list,
            ui.heading("Save"),
            ui.help("AIFF is what CDJs and Rekordbox like best. FLAC is the same sound in smaller files (newer CDJs). MP3 320k is smallest."),
            ui.choices(*formatButtons.toTypedArray()),
            levelledBox,
            levelledHelp,
            trimBox,
            saveButton,
            progressText,
            ui.heading("Saved"),
            savedText,
            shareButton,
        ))
        thread(name = "tracks-open") {
            val result = runCatching {
                if (folder == RecorderService.liveFolder) error("This one is still recording: stop it first.")
                store.open(folder) ?: error("Couldn't find Projects/$folder")
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { opened ->
                    item = opened
                    lengthMs = opened.recording.lengthMs
                    openPlayer()
                    RecordsRepo.load(this) { if (!isDestroyed) showList() }
                    show()
                }.onFailure { nameText.text = "Couldn't open it: ${it.message}" }
            }
        }
    }

    override fun onStop() {
        player?.pause()
        stopAtMs = -1
        super.onStop()
    }

    override fun onDestroy() {
        stop = true
        player?.release()
        io.shutdown()
        super.onDestroy()
    }

    private fun checkBox(label: String, on: Boolean, changed: (Boolean) -> Unit) = CheckBox(this).apply {
        text = label
        isChecked = on
        setTextColor(Look.text)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, Look.BODY)
        setOnCheckedChangeListener { _, c -> changed(c) }
    }

    private val useLevelled: Boolean get() = levelledBox.isChecked && item?.recording?.levelledFile?.isNotEmpty() == true

    private fun source(): DocumentFile? {
        val current = item ?: return null
        return if (useLevelled) current.handle.dir.findFile(ProjectStore.AUDIO)?.findFile(current.recording.levelledFile) else store.audioFile(current)
    }

    /** The player follows the levels choice, so you hear what you'll get. */
    private fun openPlayer() {
        val file = source() ?: return
        if (player != null && playerLevelled == useLevelled) return
        player?.release()
        player = runCatching { WavPlayer(this, file.uri) }.onFailure { Log.e(RecordingStore.TAG, "Can't play", it) }.getOrNull()
        playerLevelled = useLevelled
        player?.let { lengthMs = it.lengthMs }
    }

    private fun show() {
        val current = item ?: return
        nameText.text = "${current.name} · ${Tracklist.time(lengthMs)}"
        showList()
        showOptions()
    }

    private fun pieces(): List<TrackSplit.Piece> = item?.let { TrackSplit.pieces(it.recording, lengthMs) } ?: emptyList()

    private fun ticked(): List<TrackSplit.Piece> = pieces().filter { it.entry.atMs !in unticked }

    private fun showList() {
        if (item == null) return
        val all = pieces()
        listHeading.text = "Tracks (${all.size})"
        list.removeAllViews()
        if (all.isEmpty()) {
            list.addView(ui.text("This recording has no tracklist. Open it, play it, and tap Add what's playing here… at each record; then come back.", 15f))
        }
        val collection = RecordsRepo.collection
        for (p in all) {
            val e = p.entry
            val (artist, title) = TrackSplit.artistTitle(e)
            val box = checkBox("${p.number}. " + listOf(artist, title).filter { it.isNotBlank() }.joinToString(" – ").ifBlank { e.describe() }, e.atMs !in unticked) {
                if (it) unticked.remove(e.atMs) else unticked.add(e.atMs)
                showOptions()
            }
            val record = collection?.record(e.instanceId)
            val about = buildString {
                append("${Tracklist.time(p.startMs)} → ${Tracklist.time(p.endMs)} · ${Tracklist.time(p.lengthMs)} long")
                if (record != null) {
                    append("\n${record.title}")
                    if (record.year > 0) append(" (${record.year})")
                }
            }
            val cutAt = p.startMs
            val moved = e.cutMs
            val cutText = if (p.number == 1) "Starts at ${precise(cutAt)}" + (if (moved != 0L) " (moved ${secs(moved)} later)" else " (the beginning)")
                else "Cut at ${precise(cutAt)}" + when {
                    moved < 0 -> " · ${secs(-moved)} before your tap"
                    moved > 0 -> " · ${secs(moved)} after your tap"
                    else -> " · at your tap"
                }
            list.addView(ui.panel(
                box,
                ui.help(about),
                ui.text(cutText, 15f),
                ui.row(
                    ui.button("◀ 1 s") { nudge(e, -1000) }, ui.button("◀ 0.1") { nudge(e, -100) },
                    ui.button("0.1 ▶") { nudge(e, 100) }, ui.button("1 s ▶") { nudge(e, 1000) },
                ),
                ui.row(ui.button("▶ Before") { hear(cutAt - PREVIEW_MS, cutAt) }, ui.button("▶ After") { hear(cutAt, cutAt + PREVIEW_MS) }),
            ))
        }
        showOptions()
    }

    private fun precise(ms: Long) = Tracklist.time(ms) + ".%d".format((ms % 1000) / 100)
    private fun secs(ms: Long) = if (abs(ms) % 1000 == 0L) "${abs(ms) / 1000} s" else "%.1f s".format(abs(ms) / 1000.0)

    /** Moves a cut by ear, keeps it, and plays the new start. */
    private fun nudge(e: Entry, byMs: Long) {
        val current = item ?: return
        if (saving) return
        val limits = TrackSplit.nudgeLimits(current.recording, e, lengthMs)
        val to = (e.cutMs + byMs).coerceIn(limits.first, limits.last)
        if (to == e.cutMs) return toast("It can't move further that way.")
        e.cutMs = to
        save()
        showList()
        val start = pieces().firstOrNull { it.entry === e }?.startMs ?: return
        hear(start, start + PREVIEW_MS)
    }

    private fun hear(fromMs: Long, toMs: Long) {
        openPlayer()
        val p = player ?: return toast("Couldn't open the audio for playing.")
        p.pause()
        p.seekTo(fromMs.coerceAtLeast(0))
        p.play()
        stopAtMs = toMs
        main.removeCallbacks(watch)
        main.postDelayed(watch, 40)
    }

    /** Keeps the moved cuts with the recording (safe save, last 20 versions). */
    private fun save() {
        val current = item ?: return
        val snapshot = Recording.fromJson(current.recording.toJson())
        io.execute {
            runCatching { val s = store.save(current, snapshot); main.post { item = RecordingStore.Item(s.handle, s.project, current.recording) } }
                .onFailure { Log.e(RecordingStore.TAG, "Couldn't save the cuts", it); main.post { toast("Couldn't save: ${it.message}") } }
        }
    }

    private fun showOptions() {
        formatButtons.forEachIndexed { i, b -> Ui.mark(b, TrackFormat.entries[i] == format) }
        val hasLevelled = item?.recording?.levelledFile?.isNotEmpty() == true
        levelledBox.isEnabled = hasLevelled && !saving
        levelledHelp.text = if (hasLevelled) "Evened out: every record about as loud, at streaming level. Off: as it was recorded."
            else "Not evened out yet: you can run Even out levels on the recording's screen first."
        trimBox.isEnabled = !saving
        val n = ticked().size
        saveButton.text = if (saving) "■ Stop" else "Save $n track${if (n == 1) "" else "s"} as ${format.label}"
        saveButton.isEnabled = saving || n > 0
        formatButtons.forEach { it.isEnabled = !saving }
        if (!saving && player != null && playerLevelled != useLevelled) {
            val at = player?.positionMs ?: 0
            openPlayer(); player?.seekTo(at)
        }
    }

    private fun saveOrStop() {
        if (saving) { stop = true; saveButton.text = "Stopping…"; return }
        val current = item ?: return
        val chosen = ticked()
        if (chosen.isEmpty()) return
        val src = source() ?: return toast("The audio file is missing.")
        val fmt = format
        val trim = trimBox.isChecked
        player?.pause()
        saving = true
        stop = false
        showOptions()
        progressText.text = "Getting ready…"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val collection = RecordsRepo.collection
        thread(name = "tracks-save") {
            val export = TrackExport(this)
            val result = runCatching {
                val plans = export.plans(chosen, collection, withCovers = true) { s -> runOnUiThread { progressText.text = s } }
                export.save(src, current.name, plans, fmt, trim, { i, pct ->
                    runOnUiThread { progressText.text = "Saving ${i + 1} of ${plans.size}: ${plans[i].name}… $pct%" }
                }, { stop || isDestroyed })
            }
            runOnUiThread {
                saving = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { files ->
                    saved = files
                    progressText.text = "Saved ${files.size} file${if (files.size == 1) "" else "s"} to ${TrackExport.folderText(current.name)}"
                    showSaved()
                }.onFailure { e ->
                    Log.e(RecordingStore.TAG, "Save as tracks failed", e)
                    progressText.text = if (e is InterruptedException) "Stopped. Files already finished are kept; the one being made was left out."
                        else "Couldn't save: ${e.message}"
                }
                showOptions()
            }
        }
    }

    private fun showSaved() {
        savedText.text = buildString {
            for (s in saved) {
                append("${s.file.name ?: s.plan.name}\n")
                val bits = ArrayList<String>()
                if (s.plan.tags.bpm > 0) bits += "${s.plan.tags.bpmText} BPM"
                if (s.plan.tags.year > 0) bits += "${s.plan.tags.year}"
                bits += if (s.plan.hasCover) "cover ✓" else "no cover"
                if (s.trimmedStartMs >= 500) bits += "trimmed ${secs(s.trimmedStartMs / 100 * 100)} at the start"
                if (s.trimmedEndMs >= 500) bits += "${secs(s.trimmedEndMs / 100 * 100)} at the end"
                append("   ${bits.joinToString(" · ")} · ${Tracklist.size(s.file.length())}\n")
            }
        }
        shareButton.visibility = if (saved.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Every file just saved, to Drive (or anywhere the share sheet offers). */
    private fun shareAll() {
        if (saved.isEmpty()) return
        val uris = ArrayList<Uri>(saved.map { it.file.uri })
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = format.mime
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            val clip = ClipData.newRawUri(saved[0].file.name ?: "track", uris[0])
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(send, "Share ${uris.size} tracks").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            .onFailure { Log.e(RecordingStore.TAG, "Share failed", it); toast("Couldn't share: ${it.message}") }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private const val EXTRA_FOLDER = "folder"
        private const val PREVIEW_MS = 4_000L

        fun open(context: Context, folderName: String) =
            context.startActivity(Intent(context, TracksActivity::class.java).putExtra(EXTRA_FOLDER, folderName))
    }
}
