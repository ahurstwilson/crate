package app.crate.feature.recorder

import app.crate.core.ui.Ui
import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import app.crate.core.bugreport.CrateActivity
import app.crate.core.storage.ProjectStore
import app.crate.core.storage.SafeFiles
import app.crate.core.storage.StorageFolder
import app.crate.feature.records.RecordsRepo
import java.io.BufferedOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

/**
 * One recording: play it, fix the tracklist (add, move, delete; "set to here" while listening),
 * rename it, share the WAV or the tracklist, or export it all as a zip. The audio is never changed.
 */
class RecordingActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val store by lazy { RecordingStore(this) }
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "recording-save") }

    @Volatile private var item: RecordingStore.Item? = null
    private var player: WavPlayer? = null

    private lateinit var nameText: TextView
    private lateinit var infoText: TextView
    private lateinit var playButton: Button
    private lateinit var seek: SeekBar
    private lateinit var timeText: TextView
    private lateinit var trackHeading: TextView
    private lateinit var trackList: LinearLayout
    private lateinit var shareText: TextView
    private lateinit var levelButton: Button
    private lateinit var levelText: TextView
    private lateinit var hearButton: Button
    private lateinit var shareLevelledButton: Button
    /** True while hearing the evened-out copy. */
    private var hearingLevelled = false
    @Volatile private var levelling = false
    @Volatile private var closing = false
    private var dragging = false

    private val pickNowPlaying = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val entry = NowPlayingActivity.result(r.resultCode, r.data) ?: return@registerForActivityResult
        val rec = item?.recording ?: return@registerForActivityResult
        rec.entries.add(entry)
        changed()
    }

    /** Save as tracks keeps moved cuts in the recording: read it again when it closes. */
    private val tracks = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { reload() }

    /** Set review can add records to the tracklist: read the recording again when it closes. */
    private val review = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { reload() }

    private fun reload() {
        val folder = item?.folderName ?: return
        io.execute {
            val fresh = runCatching { store.open(folder) }.getOrNull() ?: return@execute
            main.post { if (!isDestroyed) { item = fresh; show() } }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            showPosition()
            main.postDelayed(this, 200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val folder = intent.getStringExtra(EXTRA_FOLDER) ?: return finish()
        nameText = ui.title("Opening…")
        infoText = ui.text("", 13f, 0.7f)
        playButton = ui.button("▶ Play") { playPause() }
        seek = SeekBar(this).apply {
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) timeText.text = "${Tracklist.time(p.toLong())} / ${Tracklist.time(player?.lengthMs ?: 0)}"
                }
                override fun onStartTrackingTouch(s: SeekBar?) { dragging = true }
                override fun onStopTrackingTouch(s: SeekBar?) { dragging = false; player?.seekTo(seek.progress.toLong()) }
            })
        }
        timeText = ui.text("0:00 / 0:00", 14f)
        trackHeading = ui.heading("Tracklist")
        trackList = ui.column()
        shareText = ui.text("", 14f, 0.8f)
        levelButton = ui.button("Even out levels") { evenOut() }
        levelText = ui.text("", 14f, 0.8f)
        hearButton = ui.button("") { switchHearing() }.apply { visibility = View.GONE }
        shareLevelledButton = ui.button("Share the evened-out recording (WAV)") { shareLevelled() }.apply { visibility = View.GONE }
        setContentView(ui.page(
            nameText,
            infoText,
            ui.button("Rename") { rename() },
            ui.card(
                ui.row(playButton, ui.button("−10 s") { skip(-10_000) }, ui.button("+10 s") { skip(10_000) }),
                seek,
                timeText,
            ),
            trackHeading,
            ui.text("Tap a line to play from there, move it, or change it.", 13f, 0.6f),
            trackList,
            ui.row(ui.button("Add what's playing here…") { addHere() }, ui.button("Marker here") { markerHere() }),
            ui.heading("Set review"),
            ui.text("The set as a row of records with the blends between them: each record's tempo, and how far apart the beats were in each blend.", 13f, 0.6f),
            ui.button("Review the set") { item?.let { review.launch(SetReviewActivity.intent(this, it.folderName)) } },
            ui.heading("Levels"),
            ui.text("Evens out how loud each record is, using the tracklist, with the changes spread over the blends, then brings the whole set up to the level streaming sites use. It makes a new copy: your recording stays as it is.", 13f, 0.6f),
            levelButton,
            levelText,
            hearButton,
            ui.heading("Share and export"),
            ui.button("Save as tracks…") { item?.let { player?.pause(); tracks.launch(Intent(this, TracksActivity::class.java).putExtra("folder", it.folderName)) } },
            ui.text("One file per record (AIFF, FLAC or MP3), cut at your Now playing taps, with the details and cover inside.", 13f, 0.6f),
            ui.button("Split into stems…") { item?.let { player?.pause(); StemsActivity.open(this, it.folderName) } },
            ui.text("A first try: one track split into drums, bass, vocals and other, on the phone.", 13f, 0.6f),
            ui.button("Share the tracklist (for Mixcloud)") { shareTracklist() },
            ui.button("Share the recording (WAV)") { shareWav() },
            shareLevelledButton,
            ui.button("Export as zip (WAV + tracklist)") { exportZip() },
            shareText,
            ui.text("Your original recording is never changed. Files are in your folder under Projects/$folder.", 13f, 0.6f),
        ))
        thread(name = "recording-open") {
            val result = runCatching {
                if (folder == RecorderService.liveFolder) error("This one is still recording: open it from Recorder.")
                val opened = store.open(folder) ?: error("Couldn't find Projects/$folder")
                val file = store.audioFile(opened) ?: error("The audio file is missing from Projects/$folder/audio")
                opened to runCatching { WavPlayer(this, file.uri) }.onFailure { e -> Log.e(RecordingStore.TAG, "Can't play", e) }.getOrNull()
            }
            runOnUiThread {
                if (isDestroyed) { result.getOrNull()?.second?.release(); return@runOnUiThread }
                result.onSuccess { (loaded, p) ->
                    item = loaded
                    player = p
                    if (p == null) timeText.text = "Couldn't open the audio for playing."
                    else seek.max = p.lengthMs.toInt()
                    show()
                }.onFailure {
                    nameText.text = "Couldn't open it"
                    infoText.text = it.message
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        main.post(tick)
    }

    override fun onStop() {
        main.removeCallbacks(tick)
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        closing = true
        player?.release()
        io.shutdown()
        super.onDestroy()
    }

    private fun show() {
        val current = item ?: return
        val r = current.recording
        nameText.text = current.name
        val date = SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.UK).format(Date(r.startedAt))
        val size = store.audioFile(current)?.length()?.let { b -> " · " + Tracklist.size(b) } ?: ""
        infoText.text = buildString {
            append("$date · ${Tracklist.time(player?.lengthMs ?: r.lengthMs)} · ${r.device.ifBlank { r.sourceName }}$size")
            append("\nWAV ${r.bits}-bit ${r.sampleRate / 1000} kHz · loudest ${"%.1f".format(db(r.peak))} dB")
            if (r.clips > 0) append(" · clipped ${r.clips}×")
            if (r.state == Recording.RECOVERED) append("\nRescued after Crate stopped while recording.")
        }
        showTracklist()
        showLevels()
    }

    private fun showTracklist() {
        val r = item?.recording ?: return
        trackHeading.text = "Tracklist (${r.trackCount})"
        trackList.removeAllViews()
        val entries = r.sorted()
        if (entries.isEmpty()) trackList.addView(ui.text("No tracklist yet. Play it, and add what's playing as you go.", 14f, 0.6f))
        entries.forEach { e ->
            trackList.addView(ui.text("${Tracklist.time(e.atMs)}   ${e.describe()}", 15f).apply {
                setPadding(0, ui.dp(6), 0, ui.dp(6))
                if (e.kind == Entry.DROPOUT) setTextColor(Ui.RED)
                setOnClickListener { editEntry(e) }
            })
        }
    }

    // ------------------------------------------------------------------ playing

    private fun playPause() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.play()
        showPosition()
    }

    private fun skip(ms: Long) {
        val p = player ?: return
        p.seekTo(p.positionMs + ms)
        showPosition()
    }

    private fun showPosition() {
        val p = player ?: return
        playButton.text = if (p.isPlaying) "❚❚ Pause" else "▶ Play"
        if (!dragging) {
            seek.progress = p.positionMs.toInt()
            timeText.text = "${Tracklist.time(p.positionMs)} / ${Tracklist.time(p.lengthMs)}"
        }
    }

    // ------------------------------------------------------------------ tracklist

    private fun here(): Long = player?.positionMs ?: 0

    private fun addHere() = pickNowPlaying.launch(NowPlayingActivity.intent(this, here()))

    private fun markerHere() {
        val r = item?.recording ?: return
        val n = r.entries.count { it.kind == Entry.MARKER } + 1
        r.entries.add(Entry(here(), Entry.MARKER, title = "$n"))
        changed()
    }

    private fun editEntry(e: Entry) {
        val options = arrayOf("Play from here", "Move it to where it's playing now (${Tracklist.time(here())})",
            "5 seconds earlier", "5 seconds later", "Change the text", "Delete")
        AlertDialog.Builder(this)
            .setTitle("${Tracklist.time(e.atMs)}  ${e.describe()}")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> { player?.seekTo(e.atMs); player?.play(); return@setItems }
                    1 -> e.atMs = here()
                    2 -> e.atMs = (e.atMs - 5000).coerceAtLeast(0)
                    3 -> e.atMs += 5000
                    4 -> return@setItems askText(e.forTracklist().ifBlank { e.title }) { t ->
                        if (e.kind == Entry.TRACK || e.kind == Entry.RECORD) { e.kind = Entry.TYPED; e.instanceId = 0 }
                        e.title = t
                        changed()
                    }
                    5 -> item?.recording?.entries?.remove(e)
                }
                changed()
            }
            .show()
    }

    private fun askText(initial: String, done: (String) -> Unit) {
        val edit = EditText(this).apply { setText(initial); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        AlertDialog.Builder(this).setView(edit)
            .setPositiveButton("OK") { _, _ -> done(edit.text.toString().trim()) }
            .setNegativeButton("Cancel", null).show()
    }

    /** Redraws, and saves in the background (safe save, last 20 versions kept). */
    private fun changed() {
        showTracklist()
        val current = item ?: return
        val snapshot = Recording.fromJson(current.recording.toJson())
        io.execute {
            runCatching { val saved = store.save(item ?: current, snapshot); main.post { item = RecordingStore.Item(saved.handle, saved.project, current.recording) } }
                .onFailure { Log.e(RecordingStore.TAG, "Couldn't save the tracklist", it); main.post { toast("Couldn't save: ${it.message}") } }
        }
    }

    private fun rename() {
        val current = item ?: return
        val edit = EditText(this).apply { setText(current.name); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        AlertDialog.Builder(this)
            .setTitle("Name")
            .setView(edit)
            .setPositiveButton("Rename") { _, _ ->
                val name = edit.text.toString().trim()
                if (name.isEmpty() || name == current.name) return@setPositiveButton
                io.execute {
                    val result = runCatching { store.rename(current, name) }
                    main.post {
                        result.onSuccess { item = it; show() }.onFailure { toast("Couldn't rename: ${it.message}") }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ------------------------------------------------------------------ levels

    private fun showLevels() {
        val r = item?.recording ?: return
        val made = r.levelledFile.isNotEmpty()
        levelButton.text = if (made) "Even out levels again (after changing the tracklist)" else "Even out levels"
        levelButton.isEnabled = !levelling
        hearButton.visibility = if (made) View.VISIBLE else View.GONE
        hearButton.text = if (hearingLevelled) "Hearing: evened out. Tap to hear the original" else "Hearing: the original. Tap to hear it evened out"
        shareLevelledButton.visibility = if (made) View.VISIBLE else View.GONE
        if (!levelling) levelText.text = if (made) levelSummary(r) else
            if (r.trackCount == 0) "Works best with a tracklist: without one, the whole set is treated as one record." else ""
    }

    private fun levelSummary(r: Recording): String = buildString {
        val moved = r.levels.filter { kotlin.math.abs(it.gainDb) >= 0.5 }
        if (moved.isEmpty()) append("The records were already even.")
        else {
            append("Changed:\n")
            moved.forEach { p ->
                val what = p.label.ifBlank { "Before the first record" }
                append("${Tracklist.time(p.startMs)}  $what: ${if (p.gainDb > 0) "up" else "down"} ${"%.1f".format(kotlin.math.abs(p.gainDb))} dB\n")
            }
        }
        append("\nThe evened-out copy is at streaming loudness ${"%.0f".format(r.levelledLoudness)} (streaming sites aim for −14).")
    }

    private fun evenOut() {
        val current = item ?: return
        if (levelling) return
        levelling = true
        player?.pause()
        levelButton.isEnabled = false
        levelText.text = "Measuring… 0%"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread(name = "levelling") {
            val result = runCatching {
                Levelling(this).run(store, current, { p ->
                    runOnUiThread { levelText.text = (if (p < 40) "Measuring… " else "Writing the evened-out copy… ") + "$p%" }
                }, { closing })
            }
            runOnUiThread {
                levelling = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { res -> levelsDone(res) }.onFailure { e ->
                    Log.e(RecordingStore.TAG, "Levelling failed", e)
                    levelText.text = "Couldn't even out the levels: ${e.message}"
                    levelButton.isEnabled = true
                }
            }
        }
    }

    private fun levelsDone(res: Levelling.Result) {
        val r = item?.recording ?: return
        r.levelledFile = res.file
        r.levelledLoudness = res.plan.after
        r.levels.clear()
        res.plan.parts.forEach { r.levels += LevelPart(it.startMs, it.loudness, it.gainDb, it.label) }
        rememberLevels(r, res.plan)
        changed()
        showLevels()
        if (hearingLevelled) { hearingLevelled = false; switchHearing() }
    }

    /**
     * Tells Records how loud each record ran against the set's usual level, so next time the
     * Recorder can say what gain to start at. Once per recording.
     */
    private fun rememberLevels(r: Recording, plan: Leveller.Plan) {
        if (r.levelsInRecords) return
        val byStart = r.sorted().filter { it.isMusic && it.instanceId != 0L }.associateBy { it.atMs }
        val found = plan.parts.mapNotNull { p ->
            val e = byStart[p.startMs] ?: return@mapNotNull null
            if (p.endMs - p.startMs < 60_000 || p.loudness <= Loudness.SILENT) null else e to p.loudness - plan.usual
        }
        if (found.isEmpty()) return
        r.levelsInRecords = true
        RecordsRepo.load(this) {
            val c = RecordsRepo.collection ?: return@load
            var n = 0
            for ((e, db) in found) {
                val record = c.record(e.instanceId) ?: continue
                val tracks = if (e.kind == Entry.TRACK) record.tracks.filter { it.position == e.position } else record.tracks
                tracks.forEach { it.addLevel(db) }
                if (tracks.isNotEmpty()) n++
            }
            if (n > 0) { RecordsRepo.save(); Log.i(RecordingStore.TAG, "Saved levels for $n records") }
        }
    }

    /** Swaps between the original and the evened-out copy, at the same place. */
    private fun switchHearing() {
        val current = item ?: return
        val r = current.recording
        val wantLevelled = !hearingLevelled
        val dir = current.handle.dir.findFile(ProjectStore.AUDIO)
        val file = if (wantLevelled) dir?.findFile(r.levelledFile) else store.audioFile(current)
        if (file == null) return toast("That file is missing.")
        val at = player?.positionMs ?: 0
        val wasPlaying = player?.isPlaying == true
        player?.release()
        player = runCatching { WavPlayer(this, file.uri) }.onFailure { Log.e(RecordingStore.TAG, "Can't play", it) }.getOrNull()
        player?.let { p -> seek.max = p.lengthMs.toInt(); p.seekTo(at); if (wasPlaying) p.play() }
        hearingLevelled = wantLevelled
        showLevels()
    }

    private fun shareLevelled() {
        val current = item ?: return
        val file = current.handle.dir.findFile(ProjectStore.AUDIO)?.findFile(current.recording.levelledFile) ?: return toast("The evened-out file is missing.")
        shareFile(file.uri, "audio/wav", SafeFiles.safeName(current.name) + " (evened out).wav")
    }

    // ------------------------------------------------------------------ sharing

    private fun shareTracklist() {
        val current = item ?: return
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, current.name)
            putExtra(Intent.EXTRA_TEXT, Tracklist.text(current.name, current.recording, forMixcloud = true))
        }, "Share the tracklist"))
    }

    private fun shareWav() {
        val current = item ?: return
        val file = store.audioFile(current) ?: return toast("The audio file is missing.")
        shareFile(file.uri, "audio/wav", SafeFiles.safeName(current.name) + ".wav")
    }

    /**
     * [fileName] must end in its type (.wav, .zip): Drive names the upload after the subject,
     * and without the ending Windows can't tell what the file is.
     */
    private fun shareFile(uri: Uri, mime: String, fileName: String) {
        val subject = fileName
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            clipData = ClipData.newRawUri(subject, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            .onFailure { Log.e(RecordingStore.TAG, "Share failed", it); toast("Couldn't share: ${it.message}") }
    }

    /** Exports/<name>.zip in your folder: the WAV, both tracklists and the project file. Then offers to share it. */
    private fun exportZip() {
        val current = item ?: return
        val audio = store.audioFile(current) ?: return toast("The audio file is missing.")
        val root = StorageFolder(this).root() ?: return toast("No folder chosen.")
        shareText.text = "Exporting…"
        thread(name = "recording-export") {
            val result = runCatching {
                val exports = SafeFiles.folder(root, "Exports")
                val base = SafeFiles.safeName(current.name)
                val zipName = "$base.zip"
                exports.findFile(zipName)?.delete()
                val zipFile = exports.createFile("application/zip", zipName) ?: error("Couldn't create Exports/$zipName")
                val total = audio.length().coerceAtLeast(1)
                contentResolver.openOutputStream(zipFile.uri, "wt")!!.use { out ->
                    ZipOutputStream(BufferedOutputStream(out, 1 shl 16)).use { zip ->
                        // Audio doesn't shrink much, so it's stored as it is: much quicker on the phone.
                        zip.setLevel(Deflater.NO_COMPRESSION)
                        zip.putNextEntry(ZipEntry("$base/${current.recording.file}"))
                        contentResolver.openInputStream(audio.uri)!!.use { input ->
                            val buf = ByteArray(1 shl 16)
                            var done = 0L
                            var shown = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                zip.write(buf, 0, n)
                                done += n
                                val pct = (done * 100 / total).toInt()
                                if (pct != shown) { shown = pct; runOnUiThread { shareText.text = "Exporting… $pct%" } }
                            }
                        }
                        zip.closeEntry()
                        zip.setLevel(Deflater.DEFAULT_COMPRESSION)
                        zip.putNextEntry(ZipEntry("$base/tracklist.txt"))
                        zip.write(Tracklist.text(current.name, current.recording, forMixcloud = false).toByteArray())
                        zip.closeEntry()
                        zip.putNextEntry(ZipEntry("$base/tracklist-mixcloud.txt"))
                        zip.write(Tracklist.text(current.name, current.recording, forMixcloud = true).toByteArray())
                        zip.closeEntry()
                        current.handle.dir.findFile(ProjectStore.FILE)?.let { pj ->
                            zip.putNextEntry(ZipEntry("$base/${ProjectStore.FILE}"))
                            zip.write(SafeFiles.readBytes(this, pj))
                            zip.closeEntry()
                        }
                    }
                }
                zipFile to zipName
            }
            runOnUiThread {
                result.onSuccess { (file, name) ->
                    shareText.text = "Saved Exports/$name (${Tracklist.size(file.length())})."
                    shareFile(file.uri, "application/zip", file.name ?: name)
                }.onFailure { e ->
                    Log.e(RecordingStore.TAG, "Export failed", e)
                    shareText.text = "Export failed: ${e.message}"
                }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private const val EXTRA_FOLDER = "folder"

        fun open(context: Context, folderName: String) =
            context.startActivity(Intent(context, RecordingActivity::class.java).putExtra(EXTRA_FOLDER, folderName))
    }
}
