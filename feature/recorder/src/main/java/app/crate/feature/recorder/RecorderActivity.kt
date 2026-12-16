package app.crate.feature.recorder

import app.crate.core.ui.Ui
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import app.crate.core.audio.AudioEngine
import app.crate.core.bugreport.CrateActivity
import app.crate.feature.records.RecordsRepo
import kotlin.concurrent.thread

/**
 * Recorder: record the mixer through the 2i2, the phone mic, or other apps. While recording, tap
 * "Now playing" as each record goes on, and the recording gets a timestamped tracklist.
 */
class RecorderActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("recorder", MODE_PRIVATE) }
    private val store by lazy { RecordingStore(this) }

    private var source: String = Recording.MIXER
    private val sourceButtons = LinkedHashMap<String, Button>()
    private lateinit var deviceText: TextView
    private lateinit var clockText: TextView
    private lateinit var formatText: TextView
    private lateinit var meter: MeterView
    private lateinit var adviceText: TextView
    private lateinit var guideText: TextView
    private var lastGuideAt = 0L
    private lateinit var problemText: TextView
    private lateinit var recordButton: Button
    private lateinit var liveBox: LinearLayout
    private lateinit var nextButton: Button
    private lateinit var trackHeading: TextView
    private lateinit var trackList: LinearLayout
    private lateinit var savedText: TextView
    private lateinit var openSavedButton: Button

    /** Metering before recording (the engine runs only while this screen is open). */
    private var monitoring = false
    private var monitorStarting = false
    private val recentPeaks = FloatArray(50) // 5 s of 100 ms readings
    private var recentIndex = 0
    private var lastClips = 0
    private var clipShownUntil = 0L
    private var shownEntries = ""
    private var wasRecording = false
    private var shownRecording = false
    /** The moment "Now playing" was tapped, so the entry gets the time the record went on, not when it was picked. */
    private var pendingAtMs = 0L

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { startMonitoring(); afterMic?.invoke() }
        else deviceText.text = "Crate needs the microphone permission to hear the 2i2 or the mic. Tap Record to ask again."
        afterMic = null
    }
    private var afterMic: (() -> Unit)? = null

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val askCapture = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) {
            RecorderService.startApps(this, RecorderService.defaultName(), r.resultCode, data)
            wasRecording = true
        } else {
            problemText.text = "Recording other apps needs Android's screen-capture permission (only the sound is recorded)."
        }
    }

    private val pickNowPlaying = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val entry = NowPlayingActivity.result(r.resultCode, r.data) ?: return@registerForActivityResult
        if (RecorderService.live == null) {
            Toast.makeText(this, "The recording had stopped: add it in Crate instead.", Toast.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        RecorderService.addEntry(entry)
        refreshTracklist()
    }

    private val deviceWatch = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = devicesChanged()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = devicesChanged()
    }

    private val tick = object : Runnable {
        override fun run() {
            update()
            main.postDelayed(this, 100)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        source = RecorderService.live?.source ?: prefs.getString("source", Recording.MIXER) ?: Recording.MIXER
        setContentView(build())
        RecordsRepo.load(this) { refreshTracklist() } // for "Now playing" and "Next"
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (RecorderService.live == null) recoverLeftovers()
    }

    private fun build() = ui.page(
        ui.title("Recorder"),
        ui.text("Records to your folder as it goes, so a crash loses seconds, not the set. Carries on with the screen off.", 14f, 0.7f),
        ui.card(
            ui.choices(*listOf(Recording.MIXER, Recording.MIC, Recording.APPS).map { s ->
                ui.button(Recording.sourceName(s)) { chooseSource(s) }.also { sourceButtons[s] = it }
            }.toTypedArray()),
            ui.text("", 14f, 0.8f).also { deviceText = it },
        ),
        ui.card(
            ui.big("00:00:00").also { clockText = it },
            ui.text("WAV · 24-bit · 48 kHz", 13f, 0.6f).also { formatText = it; it.gravity = android.view.Gravity.CENTER_HORIZONTAL },
            ui.gap(8),
            MeterView(this).also { meter = it },
            ui.text("", 14f).also { adviceText = it },
            ui.text("", 14f).also { guideText = it },
            ui.text("", 14f).also { problemText = it; it.setTextColor(Ui.RED) },
            ui.gap(8),
            ui.bigButton("● Record", Ui.RED) { recordPressed() }.also { recordButton = it },
        ),
        ui.card(
            ui.column(
                ui.row(
                    ui.button("Now playing…") { nowPlaying() },
                    ui.button("Marker") { addMarker() },
                ),
                ui.button("Next") { nextTrack() }.also { nextButton = it },
                ui.heading("Tracklist").also { trackHeading = it; it.setPadding(0, ui.dp(12), 0, ui.dp(6)) },
                ui.column().also { trackList = it },
            ).also { liveBox = it },
        ),
        ui.card(
            ui.text("", 14f).also { savedText = it },
            ui.button("Open it") { RecorderService.lastFinished?.let { RecordingActivity.open(this, it) } }.also { openSavedButton = it },
        ),
        ui.gap(12),
        ui.button("Your recordings (Crate)") { startActivity(Intent(this, LibraryActivity::class.java)) },
    )

    private var visible = false

    override fun onStart() {
        super.onStart()
        visible = true
        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(deviceWatch, main)
        showSource()
        if (RecorderService.live == null) startMonitoring()
        main.post(tick)
    }

    override fun onStop() {
        visible = false
        main.removeCallbacks(tick)
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(deviceWatch)
        stopMonitoring()
        super.onStop()
    }

    // ------------------------------------------------------------------ source and metering

    private fun chooseSource(s: String) {
        if (RecorderService.live != null) {
            Toast.makeText(this, "Stop the recording first to change where it records from.", Toast.LENGTH_SHORT).show()
            return
        }
        source = s
        prefs.edit().putString("source", s).apply()
        showSource()
        stopMonitoring()
        startMonitoring()
    }

    private fun showSource() {
        val current = RecorderService.live?.source ?: source
        sourceButtons.forEach { (s, b) -> Ui.mark(b, s == current) }
        val live = RecorderService.live
        deviceText.text = when {
            live != null -> "Recording from: ${live.device}"
            source == Recording.APPS -> "Records what other apps play (YouTube, Bandcamp…). Spotify blocks it. Android asks for screen-capture permission each time; only the sound is kept. Meters start when recording starts."
            source == Recording.MIC -> "Using the phone's own mic."
            else -> {
                val (input, _) = RecorderService.devicesFor(this, Recording.MIXER)
                if (input != null) "Using: ${input.productName}" else
                    "No 2i2 found. Plug it in through the hub. If it's plugged in and still not found, restart the phone (that fixed it on 11 Dec)."
            }
        }
    }

    private fun devicesChanged() {
        showSource()
        if (RecorderService.live == null && monitoring) { stopMonitoring(); startMonitoring() }
    }

    private fun startMonitoring() {
        if (monitoring || monitorStarting || source == Recording.APPS || RecorderService.live != null) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val (input, output) = RecorderService.devicesFor(this, source)
        if (source == Recording.MIXER && input == null) return
        monitorStarting = true
        thread(name = "recorder-monitor") {
            val error = AudioEngine.startStreams(input?.id ?: 0, output?.id ?: 0, withInput = true)
            runOnUiThread {
                monitorStarting = false
                if (error == null) monitoring = true else problemText.text = "Couldn't listen: $error"
                if (!visible) stopMonitoring()
            }
        }
    }

    private fun stopMonitoring() {
        if (!monitoring) return
        monitoring = false
        if (RecorderService.live == null) thread { AudioEngine.stopStreams() }
    }

    // ------------------------------------------------------------------ recording

    private fun recordPressed() {
        if (RecorderService.live != null) return confirmStop()
        if (!store.hasFolder()) {
            AlertDialog.Builder(this).setMessage("Choose a folder on Crate's first screen first (for example Music/Crate). Recordings are saved there.")
                .setPositiveButton("OK", null).show()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            afterMic = { recordPressed() }
            askMic.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        when (source) {
            Recording.APPS -> {
                stopMonitoring()
                askCapture.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
            }
            Recording.MIXER -> {
                if (RecorderService.devicesFor(this, Recording.MIXER).first == null) {
                    AlertDialog.Builder(this)
                        .setTitle("No 2i2 found")
                        .setMessage("Plug the 2i2 in through the hub. If it's plugged in and Crate still can't see it, restart the phone.\n\nOr record with the phone's mic instead.")
                        .setPositiveButton("Use the phone mic") { _, _ -> chooseSource(Recording.MIC); startRecording() }
                        .setNegativeButton("Cancel", null)
                        .show()
                    return
                }
                startRecording()
            }
            else -> startRecording()
        }
    }

    private fun startRecording() {
        monitoring = false // the recording takes the sound over
        RecorderService.start(this, source, RecorderService.defaultName())
        wasRecording = true
        savedText.text = ""
        problemText.text = ""
        shownEntries = ""
        lastClips = 0
    }

    private fun confirmStop() {
        AlertDialog.Builder(this)
            .setTitle("Stop recording?")
            .setMessage("The recording is saved as it goes, so stopping just closes the file.")
            .setPositiveButton("Stop") { _, _ -> RecorderService.stop(this) }
            .setNegativeButton("Keep recording", null)
            .show()
    }

    /** Fixes any recording the app didn't get to finish (crash, flat battery). */
    private fun recoverLeftovers() {
        if (!store.hasFolder()) return
        thread(name = "recorder-recover") {
            val recovered = ArrayList<String>()
            runCatching { store.list(recovered) }.onFailure { Log.e(RecordingStore.TAG, "Recovery check failed", it) }
            if (recovered.isNotEmpty()) runOnUiThread {
                AlertDialog.Builder(this)
                    .setTitle("Recording rescued")
                    .setMessage("Crate stopped before it could finish ${recovered.joinToString { "“$it”" }}. It's been repaired and is in Crate; at most a couple of seconds at the end are missing.")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }

    // ------------------------------------------------------------------ tracklist

    private fun nowPlaying() {
        val live = RecorderService.live ?: return
        pendingAtMs = live.elapsedMs
        pickNowPlaying.launch(NowPlayingActivity.intent(this, pendingAtMs))
    }

    private fun addMarker() {
        val live = RecorderService.live ?: return
        val n = (live.recording?.entries?.count { it.kind == Entry.MARKER } ?: 0) + 1
        RecorderService.addEntry(Entry(live.elapsedMs, Entry.MARKER, title = "$n"))
        refreshTracklist()
        Toast.makeText(this, "Marker $n at ${Tracklist.time(live.elapsedMs)}", Toast.LENGTH_SHORT).show()
    }

    /** The track after the last one picked, on the same side of the same record. */
    private fun nextEntry(): Entry? {
        val rec = RecorderService.live?.recording ?: return null
        val last = rec.sorted().lastOrNull { it.isMusic } ?: return null
        if (last.kind != Entry.TRACK || last.instanceId == 0L) return null
        val record = RecordsRepo.collection?.record(last.instanceId) ?: return null
        val next = Tracklist.nextOnSameSide(record.tracks.map { it.position }, last.position) ?: return null
        val track = record.tracks.firstOrNull { it.position == next } ?: return null
        return Entry(0, Entry.TRACK, artist = track.artist.ifBlank { record.artist }, title = track.title,
            record = record.title, position = track.position, instanceId = record.instanceId, bpm = track.bpm)
    }

    private fun nextTrack() {
        val live = RecorderService.live ?: return
        val e = nextEntry() ?: return
        e.atMs = live.elapsedMs
        RecorderService.addEntry(e)
        refreshTracklist()
    }

    private fun refreshTracklist() {
        val rec = RecorderService.live?.recording
        val entries = rec?.sorted().orEmpty()
        val key = entries.joinToString("|") { "${it.atMs}:${it.describe()}" }
        val next = nextEntry()
        nextButton.text = if (next != null) "Next: ${next.position} ${next.title}" else "Next"
        nextButton.isEnabled = next != null
        if (key == shownEntries) return
        shownEntries = key
        trackList.removeAllViews()
        trackHeading.text = "Tracklist so far (${rec?.trackCount ?: 0})"
        entries.forEach { e ->
            trackList.addView(ui.text("${Tracklist.time(e.atMs)}   ${e.describe()}", 15f).apply {
                setPadding(0, ui.dp(6), 0, ui.dp(6))
                if (e.kind == Entry.DROPOUT) setTextColor(Ui.RED)
                setOnClickListener { editEntry(e) }
            })
        }
        if (entries.isEmpty()) trackList.addView(ui.text("Tap “Now playing” as each record goes on.", 14f, 0.6f))
    }

    private fun editEntry(e: Entry) {
        val options = arrayOf("5 seconds earlier", "5 seconds later", "Change the text", "Delete")
        AlertDialog.Builder(this)
            .setTitle("${Tracklist.time(e.atMs)}  ${e.describe()}")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> { e.atMs = (e.atMs - 5000).coerceAtLeast(0); RecorderService.entriesChanged() }
                    1 -> { e.atMs += 5000; RecorderService.entriesChanged() }
                    2 -> askText(e.forTracklist().ifBlank { e.title }) { t ->
                        if (e.kind == Entry.TRACK || e.kind == Entry.RECORD) { e.kind = Entry.TYPED; e.instanceId = 0 }
                        e.title = t
                        RecorderService.entriesChanged()
                        refreshTracklist()
                    }
                    3 -> RecorderService.removeEntry(e)
                }
                refreshTracklist()
            }
            .show()
    }

    private fun askText(initial: String, done: (String) -> Unit) {
        val edit = EditText(this).apply { setText(initial); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        AlertDialog.Builder(this).setView(edit)
            .setPositiveButton("OK") { _, _ -> done(edit.text.toString().trim()) }
            .setNegativeButton("Cancel", null).show()
    }

    // ------------------------------------------------------------------ the 100 ms update

    private fun update() {
        if (RecorderService.starting) { recordButton.text = "Starting…"; recordButton.isEnabled = false; return }
        val live = RecorderService.live
        val recording = live != null
        if (recording != shownRecording) { shownRecording = recording; showSource() }
        var l = 0f
        var r = 0f
        if (live != null) {
            wasRecording = true
            l = live.meterL; r = live.meterR
            live.meterL = 0f; live.meterR = 0f
            clockText.text = Tracklist.clock(live.elapsedMs)
            formatText.text = "WAV · 24-bit · 48 kHz · " + (live.folder?.let { "Projects/$it" } ?: "starting…")
            problemText.text = live.problem ?: ""
            if (live.clips > lastClips) { clipShownUntil = System.currentTimeMillis() + 5000; lastClips = live.clips }
            recordButton.text = if (live.saving) "Saving…" else "■ Stop"
            recordButton.isEnabled = !live.saving
            (recordButton.background as? android.graphics.drawable.GradientDrawable)?.setColor(Ui.GREY)
            refreshTracklist()
        } else {
            if (monitoring) {
                val s = AudioEngine.status()
                l = s.peakLeft; r = s.peakRight
                if (s.disconnected) { stopMonitoring(); startMonitoring() }
            }
            recordButton.text = "● Record"
            recordButton.isEnabled = true
            (recordButton.background as? android.graphics.drawable.GradientDrawable)?.setColor(Ui.RED)
            if (wasRecording) {
                // Just finished.
                wasRecording = false
                clockText.text = "00:00:00"
                val folder = RecorderService.lastFinished
                val error = RecorderService.lastError
                savedText.text = buildString {
                    if (error != null) append("$error\n")
                    if (folder != null) append("Saved to Projects/$folder.")
                }
                openSavedButton.visibility = if (folder != null) android.view.View.VISIBLE else android.view.View.GONE
                startMonitoring()
            }
        }
        liveBox.visibility = if (recording) android.view.View.VISIBLE else android.view.View.GONE
        if (!recording && savedText.text.isEmpty()) openSavedButton.visibility = android.view.View.GONE
        meter.set(l, r)
        recentPeaks[recentIndex] = maxOf(l, r)
        recentIndex = (recentIndex + 1) % recentPeaks.size
        val showMeter = recording || monitoring
        adviceText.text = if (showMeter) {
            val peak = if (live != null) maxOf(live.peakLast30(), recentPeaks.max()) else recentPeaks.max()
            levelAdvice(peak, System.currentTimeMillis() < clipShownUntil, live?.source ?: source) +
                if (live != null && live.clips > 0) "  Clipped ${live.clips}× so far." else ""
        } else ""
        val now = System.currentTimeMillis()
        if (live == null) guideText.text = ""
        else if (now - lastGuideAt > 1000) { lastGuideAt = now; guideText.text = levelGuide(live) }
    }

    /**
     * The level guide: how loud it is now, this record against the last, and what Records
     * remembers about this record from earlier sets.
     */
    private fun levelGuide(live: RecorderService.Live): String {
        val lines = ArrayList<String>()
        LevelGuide.now(live.meter.shortTerm()).takeIf { it.isNotEmpty() }?.let { lines += it }
        val music = live.recording?.sorted()?.filter { it.isMusic }.orEmpty()
        val current = music.lastOrNull()
        if (current != null) {
            val at = live.elapsedMs
            val since = at - current.atMs
            val previous = music.getOrNull(music.size - 2)
            val skip = Leveller.SKIP_MS
            if (previous != null && since >= skip + 20_000 && current.atMs - previous.atMs >= 60_000) {
                val b = { ms: Long -> (ms / 100).toInt() }
                val mine = live.meter.integrated(b(current.atMs + skip), b(at))
                val before = live.meter.integrated(b(previous.atMs + skip), b(current.atMs))
                if (mine > Loudness.SILENT && before > Loudness.SILENT) lines += LevelGuide.vsLast(mine - before)
            } else if (since < skip + 20_000 && current.instanceId != 0L) {
                RecordsRepo.collection?.record(current.instanceId)?.tracks
                    ?.firstOrNull { it.position == current.position && it.levelSets > 0 }
                    ?.let { lines += LevelGuide.remembered(it.levelDb, it.levelSets) }
            }
        }
        return lines.joinToString("\n")
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
