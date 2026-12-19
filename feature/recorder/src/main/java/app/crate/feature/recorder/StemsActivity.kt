package app.crate.feature.recorder

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.documentfile.provider.DocumentFile
import app.crate.core.bugreport.CrateActivity
import app.crate.core.bugreport.TrialLog
import app.crate.core.ui.Ui
import kotlin.concurrent.thread

/**
 * "Split into stems…" (a first trial, 17 Dec): one track of a recording (or a stretch, if it has
 * no tracklist) is split on the phone into drums, bass, vocals and other, saved as 4 WAVs in
 * Exports/<recording>/stems/<Artist – Title>/. It's timed, and the phone's warmth noted, in the
 * trials log that goes into bug reports. Each stem, all four and the original can be played in step.
 */
class StemsActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val store by lazy { RecordingStore(this) }
    private val prefs by lazy { getSharedPreferences("stems", MODE_PRIVATE) }
    private val main = Handler(Looper.getMainLooper())

    private var item: RecordingStore.Item? = null
    private var lengthMs = 0L
    private var pieces: List<TrackSplit.Piece> = emptyList()
    private var names: List<String> = emptyList()
    private var chosen = 0
    private var stretchStartMs = 0L
    private var stretchLengthMs = 60_000L
    private var threads = 4
    private var model: DocumentFile? = null
    @Volatile private var busy = false
    @Volatile private var stop = false
    private var player: StemsPlayer? = null
    private var playerFolder: String? = null

    private lateinit var nameText: TextView
    private lateinit var modelText: TextView
    private lateinit var downloadButton: Button
    private lateinit var pickHeading: TextView
    private lateinit var list: LinearLayout
    private lateinit var coreButtons: List<Button>
    private lateinit var splitButton: Button
    private lateinit var progressText: TextView
    private lateinit var resultText: TextView
    private lateinit var listenBox: LinearLayout
    private lateinit var listenButtons: List<Button>
    private lateinit var playButton: Button
    private lateinit var seek: SeekBar
    private lateinit var timeText: TextView
    private lateinit var filesText: TextView

    private val tick = object : Runnable {
        override fun run() {
            val p = player
            if (p != null) {
                if (!seekDragging) seek.progress = (p.positionMs / 100).toInt()
                timeText.text = "${Tracklist.time(p.positionMs)} of ${Tracklist.time(p.lengthMs)}"
                playButton.text = if (p.isPlaying) "❚❚ Pause" else "▶ Play"
            }
            main.postDelayed(this, 200)
        }
    }
    private var seekDragging = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val folder = intent.getStringExtra(EXTRA_FOLDER) ?: return finish()
        threads = prefs.getInt("threads", 4)
        nameText = ui.text("", 15f)
        modelText = ui.text("Looking for the stems model…", 15f)
        downloadButton = ui.button("Download the stems model (${StemsModel.ABOUT_MB} MB)") { download() }.apply { visibility = View.GONE }
        pickHeading = ui.heading("Pick a track")
        list = ui.column()
        coreButtons = listOf(2, 4, 6).map { n -> ui.button("$n cores") { threads = n; prefs.edit().putInt("threads", n).apply(); showOptions() } }
        splitButton = ui.bigButton("Split into stems", Ui.BLUE) { splitOrStop() }
        progressText = ui.text("", 15f)
        resultText = ui.text("", 15f)
        listenButtons = listOf(
            "Drums" to 1, "Bass" to 2, "Vocals" to 8, "Other" to 4, "All four" to StemsPlayer.ALL_STEMS, "Original" to StemsPlayer.ORIGINAL,
        ).map { (label, mask) -> ui.button(label) { listenTo(mask) } }
        playButton = ui.button("▶ Play") { player?.let { if (it.isPlaying) it.pause() else it.play() } }
        seek = SeekBar(this).apply {
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {}
                override fun onStartTrackingTouch(s: SeekBar?) { seekDragging = true }
                override fun onStopTrackingTouch(s: SeekBar?) { seekDragging = false; player?.seekTo(progress * 100L) }
            })
        }
        timeText = ui.text("", 15f)
        filesText = ui.help("")
        listenBox = ui.column(
            ui.choices(*listenButtons.take(4).toTypedArray()),
            ui.choices(*listenButtons.drop(4).toTypedArray()),
            ui.row(playButton, ui.button("◀ 10 s") { jump(-10_000) }, ui.button("10 s ▶") { jump(10_000) }),
            seek,
            timeText,
            filesText,
        ).apply { visibility = View.GONE }
        setContentView(ui.page(
            ui.title("Split into stems"),
            nameText,
            ui.help("A first try: the phone splits one track into drums, bass, vocals and other (everything else). No internet needed once the model is downloaded. Your recording isn't changed."),
            ui.heading("The stems model"),
            modelText,
            downloadButton,
            pickHeading,
            list,
            ui.heading("Split"),
            ui.help("Uses the phone's own processor. It's timed, to find out how long a track takes; expect a few minutes, and the phone to get warm (plugged in is best). The screen stays on: stay on this screen until it's done."),
            ui.choices(*coreButtons.toTypedArray()),
            ui.help("More cores: quicker, but warmer."),
            splitButton,
            progressText,
            resultText,
            ui.heading("Listen"),
            ui.help("Pick one to hear it on its own; switch while it plays and it keeps its place. All four together should sound like the original: anything missing is what the split lost."),
            listenBox,
        ))
        thread(name = "stems-open") {
            val result = runCatching {
                if (folder == RecorderService.liveFolder) error("This one is still recording: stop it first.")
                store.open(folder) ?: error("Couldn't find Projects/$folder")
            }
            val found = StemsModel.find(this)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                model = found
                result.onSuccess { opened ->
                    item = opened
                    lengthMs = opened.recording.lengthMs
                    store.audioFile(opened)?.let { f -> runCatching { WavPlayer(this, f.uri).also { lengthMs = it.lengthMs; it.release() } } }
                    pieces = TrackSplit.pieces(opened.recording, lengthMs)
                    names = TrackSplit.unique(pieces.map { p -> TrackSplit.artistTitle(p.entry).let { (a, t) -> TrackSplit.baseName(a, t) } })
                    nameText.text = "${opened.name} · ${Tracklist.time(lengthMs)}"
                    showList()
                }.onFailure { nameText.text = "Couldn't open it: ${it.message}" }
                showOptions()
            }
        }
        main.post(tick)
    }

    override fun onStop() {
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        stop = true
        main.removeCallbacks(tick)
        player?.release()
        super.onDestroy()
    }

    /** What's picked: name for the folder, and the stretch of the recording. */
    private fun picked(): Triple<String, Long, Long>? {
        if (item == null) return null
        if (pieces.isNotEmpty()) {
            val p = pieces.getOrNull(chosen) ?: return null
            return Triple(names[chosen], p.startMs, p.endMs)
        }
        val start = stretchStartMs.coerceIn(0, maxOf(0, lengthMs - 1000))
        val end = minOf(lengthMs, start + stretchLengthMs)
        fun t(ms: Long) = Tracklist.time(ms).replace(":", "-")
        return Triple("Stretch ${t(start)} to ${t(end)}", start, end)
    }

    private fun showList() {
        list.removeAllViews()
        if (pieces.isNotEmpty()) {
            pickHeading.text = "Pick a track"
            pieces.forEachIndexed { i, p ->
                val mark = if (i == chosen) "● " else "○ "
                val b = ui.button("$mark${p.number}. ${names[i]} · ${Tracklist.time(p.lengthMs)}") { if (!busy) { chosen = i; showList(); showOptions() } }
                b.alpha = if (i == chosen) 1f else 0.75f
                list.addView(b)
            }
        } else {
            pickHeading.text = "Pick a stretch"
            list.addView(ui.help("This recording has no tracklist, so pick a stretch of it: where it starts and how long."))
            val (_, s, e) = picked() ?: return
            list.addView(ui.text("From ${Tracklist.time(s)} to ${Tracklist.time(e)}", 15f))
            list.addView(ui.row(
                ui.button("◀ 1 min") { moveStretch(-60_000) }, ui.button("◀ 10 s") { moveStretch(-10_000) },
                ui.button("10 s ▶") { moveStretch(10_000) }, ui.button("1 min ▶") { moveStretch(60_000) },
            ))
            val lengths = listOf(30_000L to "30 s", 60_000L to "1 min", 180_000L to "3 min", 300_000L to "5 min")
            val bs = lengths.map { (ms, label) -> ui.button(label) { if (!busy) { stretchLengthMs = ms; showList(); showOptions() } } }
            bs.forEachIndexed { i, b -> Ui.mark(b, lengths[i].first == stretchLengthMs) }
            list.addView(ui.choices(*bs.toTypedArray()))
        }
    }

    private fun moveStretch(by: Long) {
        if (busy) return
        stretchStartMs = (stretchStartMs + by).coerceIn(0, maxOf(0, lengthMs - 1000))
        showList(); showOptions()
    }

    private fun showOptions() {
        coreButtons.forEachIndexed { i, b -> Ui.mark(b, listOf(2, 4, 6)[i] == threads); b.isEnabled = !busy }
        val m = model
        modelText.text = when {
            m != null -> "Ready ✓ (Models/${StemsModel.FILE} in your Crate folder, ${Tracklist.size(m.length())})"
            busy -> modelText.text
            else -> "Not downloaded yet: about ${StemsModel.ABOUT_MB} MB, once (Wi-Fi is best). It's kept in Models/ in your Crate folder, and comes from Crate's own GitHub page."
        }
        downloadButton.visibility = if (m == null) View.VISIBLE else View.GONE
        downloadButton.isEnabled = !busy
        splitButton.text = if (busy) "■ Stop" else "Split into stems"
        splitButton.isEnabled = busy || (m != null && picked() != null)
        // Already split earlier? Then it can be heard straight away.
        if (!busy) picked()?.let { (name, s, _) -> if (playerFolder != name) openPlayer(name, s) }
    }

    private fun download() {
        if (busy) return
        busy = true; stop = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        modelText.text = "Downloading… 0%"
        showOptions()
        splitButton.isEnabled = true
        splitButton.text = "■ Stop"
        thread(name = "stems-download") {
            val result = runCatching { StemsModel.download(this, { pct -> runOnUiThread { modelText.text = "Downloading… $pct% of ${StemsModel.ABOUT_MB} MB" } }, { stop || isDestroyed }) }
            runOnUiThread {
                busy = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { model = it }.onFailure {
                    Log.e(StemsModel.TAG, "Model download failed", it)
                    modelText.text = if (it is InterruptedException) "Download stopped." else "Couldn't download it: ${it.message}"
                }
                showOptions()
            }
        }
    }

    private fun splitOrStop() {
        if (busy) { stop = true; splitButton.text = "Stopping…"; return }
        val current = item ?: return
        val m = model ?: return toast("Download the stems model first.")
        val (name, fromMs, toMs) = picked() ?: return
        val source = store.audioFile(current) ?: return toast("The audio file is missing.")
        player?.release(); player = null; playerFolder = null
        listenBox.visibility = View.GONE
        busy = true; stop = false
        val n = threads
        showOptions()
        resultText.text = ""
        progressText.text = "Opening the model…"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val before = PhoneHeat.read(this)
        val musicMs = toMs - fromMs
        Log.i(StemsModel.TAG, "Split starts: $name, ${musicMs} ms of music, $n cores, $before")
        thread(name = "stems-split") {
            val started = System.nanoTime()
            var hottest = before.batteryC
            val result = runCatching {
                StemsModel.open(this, m, n).use { net ->
                    StemsJob(this).run(source, current.name, name, fromMs, toMs, net, { phase, _, leftMs ->
                        val heat = PhoneHeat.read(this)
                        hottest = maxOf(hottest, heat.batteryC)
                        val left = if (leftMs >= 0) " About ${duration(leftMs)} left." else ""
                        val spent = (System.nanoTime() - started) / 1_000_000
                        runOnUiThread { progressText.text = "$phase$left\n${duration(spent)} so far · $heat" }
                    }, { stop || isDestroyed })
                }
            }
            val after = PhoneHeat.read(this)
            val tookMs = (System.nanoTime() - started) / 1_000_000
            val trial = "Stems: \"$name\" from ${current.name}, ${Tracklist.time(musicMs)} of music, $n cores: " + result.fold(
                { "done in ${duration(it.tookMs)} (split ${duration(it.splitMs)}, ${it.pieces} pieces, %.2f× the music's length)".format(it.tookMs.toDouble() / musicMs) },
                { if (it is InterruptedException) "stopped after ${duration(tookMs)}" else "failed after ${duration(tookMs)}: ${it.message}" },
            ) + ". Before: $before. After: $after. Warmest: ${"%.1f".format(hottest)} °C." // the number alone: \"$before\" can hold a %
            TrialLog.add(this, trial)
            Log.i(StemsModel.TAG, trial)
            runOnUiThread {
                busy = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { done ->
                    progressText.text = ""
                    resultText.text = "Done in ${duration(done.tookMs)} for ${Tracklist.time(done.musicMs)} of music " +
                        "(%.1f× the track's length).\nPhone: %.1f °C before, %.1f °C after (warmest %.1f °C), %s.".format(
                            done.tookMs.toDouble() / done.musicMs, before.batteryC, after.batteryC, hottest, after.thermal) +
                        "\nNoted in the trials log (it goes into bug reports)."
                    playerFolder = null
                }.onFailure { e ->
                    Log.e(StemsModel.TAG, "Split failed", e)
                    progressText.text = if (e is InterruptedException) "Stopped after ${duration(tookMs)}. Nothing was saved for this track."
                        else "Couldn't split it: ${e.message}"
                }
                showOptions()
            }
        }
    }

    /** Opens the stems of [name] for listening, if they've been made. */
    private fun openPlayer(name: String, fromMs: Long) {
        val current = item ?: return
        player?.release(); player = null
        playerFolder = name
        listenBox.visibility = View.GONE
        val job = StemsJob(this)
        val dir = job.folder(current.name, name, create = false)
        val files = StemsCore.NAMES.map { dir?.findFile("$it.wav") }
        val original = store.audioFile(current)
        if (files.any { it == null } || original == null) return
        player = runCatching { StemsPlayer(this, files.filterNotNull(), original, fromMs) }
            .onFailure { Log.e(StemsModel.TAG, "Can't play the stems", it) }.getOrNull() ?: return
        seek.max = (player!!.lengthMs / 100).toInt()
        seek.progress = 0
        filesText.text = "In your folder: Exports/${app.crate.core.storage.SafeFiles.safeName(current.name)}/stems/$name/\n" +
            files.filterNotNull().joinToString(" · ") { "${it.name} ${Tracklist.size(it.length())}" } + "\n24-bit WAV at the recording's rate."
        listenBox.visibility = View.VISIBLE
        listenTo(StemsPlayer.ALL_STEMS, start = false)
    }

    private fun listenTo(mask: Int, start: Boolean = true) {
        val p = player ?: return
        p.playing = mask
        val masks = listOf(1, 2, 8, 4, StemsPlayer.ALL_STEMS, StemsPlayer.ORIGINAL)
        listenButtons.forEachIndexed { i, b -> Ui.mark(b, masks[i] == mask) }
        if (start && !p.isPlaying) p.play()
    }

    private fun jump(byMs: Long) {
        val p = player ?: return
        p.seekTo((p.positionMs + byMs).coerceIn(0, p.lengthMs))
    }

    private fun duration(ms: Long): String {
        val s = (ms + 500) / 1000
        return if (s < 60) "$s s" else "${s / 60} min ${s % 60} s"
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private const val EXTRA_FOLDER = "folder"

        fun open(context: Context, folderName: String) =
            context.startActivity(Intent(context, StemsActivity::class.java).putExtra(EXTRA_FOLDER, folderName))
    }
}
