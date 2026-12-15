package app.crate.feature.studio

import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import app.crate.core.bugreport.CrateActivity
import app.crate.feature.editor.EditStore
import app.crate.feature.editor.SourceReader
import app.crate.feature.recorder.Tracklist
import app.crate.feature.recorder.Ui
import app.crate.feature.sampler.Kit
import app.crate.feature.sampler.KitStore
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * One song: its tracks and clips on a timeline, the tempo, the picked clip's and track's
 * settings, adding clips, and Export WAV. Saves itself a moment after each change.
 */
class SongActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val store by lazy { SongStore(this) }
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "song-save") }

    @Volatile private var item: SongStore.Item? = null
    private var song = Song()
    private val readers = java.util.concurrent.ConcurrentHashMap<String, SourceReader>()
    private val player = SongPlayer()
    private val undo = ArrayList<String>()
    private val redo = ArrayList<String>()
    private var pickedTrack = 0
    private var pickedClip = -1
    private var cursor = 0.0
    private var busy = false

    private lateinit var nameText: TextView
    private lateinit var infoText: TextView
    private lateinit var content: LinearLayout
    private lateinit var timeline: TimelineView
    private lateinit var playButton: Button
    private lateinit var snapButton: Button
    private lateinit var undoButton: Button
    private lateinit var redoButton: Button
    private lateinit var timeText: TextView
    private lateinit var tempoText: TextView
    private lateinit var clipBox: LinearLayout
    private lateinit var clipText: TextView
    private lateinit var followButton: Button
    private lateinit var clipVolume: Slider
    private lateinit var trackText: TextView
    private lateinit var trackVolume: Slider
    private lateinit var trackPan: Slider
    private lateinit var muteButton: Button
    private lateinit var soloButton: Button
    private lateinit var statusText: TextView
    private lateinit var exportText: TextView

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) addFromFile(uri) }

    private val tick = object : Runnable {
        override fun run() {
            if (::timeline.isInitialized) {
                if (player.isPlaying) {
                    val beat = player.positionFrames / song.framesPerBeat
                    timeline.playhead = beat
                    timeText.text = "Playing: bar ${(beat / song.beatsPerBar).toInt() + 1} · ${Tracklist.time((player.positionFrames * 1000 / Song.RATE))}"
                } else timeline.playhead = -1.0
            }
            main.postDelayed(this, 50)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nameText = ui.title("…").apply { setOnClickListener { rename() } }
        infoText = ui.text("Opening…", 13f, 0.7f)
        content = ui.column().apply { visibility = View.GONE }
        setContentView(ui.page(nameText, infoText, content))
        load()
    }

    override fun onStart() {
        super.onStart()
        main.post(tick)
    }

    override fun onStop() {
        main.removeCallbacks(tick)
        stopPlaying()
        flushSave()
        super.onStop()
    }

    override fun onDestroy() {
        player.stop()
        readers.values.forEach { runCatching { it.close() } }
        io.shutdown()
        super.onDestroy()
    }

    private fun load() {
        val folder = intent.getStringExtra(EXTRA_FOLDER) ?: return finish()
        thread(name = "song-open") {
            val result = runCatching {
                val it = store.open(folder) ?: error("Couldn't find that song")
                val r = HashMap<String, SourceReader>()
                store.readers(it, it.song, r)
                it to r
            }
            runOnUiThread {
                if (isDestroyed) { result.getOrNull()?.second?.values?.forEach { r -> runCatching { r.close() } }; return@runOnUiThread }
                result.onSuccess { (it, r) ->
                    item = it
                    song = it.song
                    readers.putAll(r)
                    build()
                }.onFailure {
                    Log.e(SongStore.TAG, "Couldn't open song", it)
                    infoText.text = "Couldn't open this song: ${it.message}"
                }
            }
        }
    }

    // ---------------------------------------------------------------- screen

    private fun build() {
        nameText.text = item?.name
        timeline = TimelineView(this).apply {
            song = this@SongActivity.song
            listener = object : TimelineView.Listener {
                override fun onPickClip(track: Int, clip: Int) { pick(track, clip) }
                override fun onPickSpot(track: Int, beat: Double) { pick(track, -1); setCursor(beat) }
                override fun onMoveClip(track: Int, clip: Int, toBeat: Double) {
                    val c = song.tracks.getOrNull(track)?.clips?.getOrNull(clip) ?: return
                    if (c.at != toBeat) change { c.at = toBeat }
                    pick(track, clip)
                }
            }
        }
        playButton = ui.button("▶ Play") { if (player.isPlaying) stopPlaying() else play() }
        snapButton = ui.button("") { timeline.snapBeats = if (timeline.snapBeats == 4.0) 1.0 else 4.0; showSnap() }
        undoButton = ui.button("Undo") { undo() }
        redoButton = ui.button("Redo") { redo() }
        timeText = ui.text("", 14f, 0.8f)
        tempoText = ui.text("", 18f)
        clipText = ui.text("", 14f)
        followButton = ui.button("") { val c = clip() ?: return@button; change { c.follow = !c.follow } }
        clipVolume = Slider("Clip volume", 200, { clip()?.gain?.times(100)?.roundToInt() ?: 100 }) { v ->
            clip()?.gain = v / 100f
        }
        trackText = ui.text("", 14f)
        trackVolume = Slider("Track volume", 200, { track()?.volume?.times(100)?.roundToInt() ?: 100 }) { v -> track()?.volume = v / 100f }
        trackPan = Slider("Pan", 200, { ((track()?.pan ?: 0f) * 100 + 100).roundToInt() }) { v ->
            track()?.pan = ((v - 100) / 100f).let { p -> if (abs(p) < 0.03f) 0f else p }
        }
        muteButton = ui.button("Mute") { val t = track() ?: return@button; mixChange { t.mute = !t.mute } }
        soloButton = ui.button("Solo") { val t = track() ?: return@button; mixChange { t.solo = !t.solo } }
        statusText = ui.text("", 13f, 0.8f)
        exportText = ui.text("", 13f, 0.8f)

        clipBox = ui.column(
            clipText,
            ui.row(ui.button("◀ Move") { moveClip(-1) }, ui.button("Move ▶") { moveClip(1) }, ui.button("Copy") { copyClip() }, ui.button("Delete") { deleteClip() }),
            ui.row(ui.button("Repeats −") { repeats(-1) }, ui.button("Repeats +") { repeats(1) }, ui.button("Track ▲") { clipToTrack(-1) }, ui.button("Track ▼") { clipToTrack(1) }),
            followButton,
            clipVolume.view,
        )

        content.addView(ui.text("Tap a clip to pick it. Tap an empty spot to put the cursor (amber line) there: playing starts there, and new clips go there. " +
            "Hold a clip, then drag it along. Drag to scroll, pinch to zoom.", 12f, 0.6f))
        content.addView(timeline)
        content.addView(ui.row(playButton, ui.button("⏮ Start") { setCursor(0.0) }, ui.button("− Zoom") { timeline.zoomBy(0.5f) }, ui.button("+ Zoom") { timeline.zoomBy(2f) }))
        content.addView(ui.row(undoButton, redoButton, snapButton))
        content.addView(timeText)

        content.addView(ui.heading("Picked clip"))
        content.addView(clipBox)

        content.addView(ui.heading("Picked track"))
        content.addView(trackText)
        content.addView(ui.text("Add a clip at the cursor, on this track:", 14f, 0.8f))
        content.addView(ui.row(ui.button("An edit") { addFromEdit() }, ui.button("A kit pad") { addFromKit() }, ui.button("A sound file") { if (!busy) pickFile.launch(arrayOf("audio/*")) }))
        content.addView(statusText)
        content.addView(trackVolume.view)
        content.addView(trackPan.view)
        content.addView(ui.row(muteButton, soloButton, ui.button("Rename") { renameTrack() }))
        content.addView(ui.text("Mute silences this track. Solo plays only the solo tracks. Volume, pan, mute and solo work while it plays.", 12f, 0.6f))
        content.addView(ui.row(ui.button("+ Add a track") { addTrack() }, ui.button("Delete this track") { deleteTrack() }))

        content.addView(ui.heading("Tempo"))
        content.addView(tempoText)
        content.addView(ui.row(ui.button("−1") { setBpm(song.bpm - 1) }, ui.button("−0.1") { setBpm(song.bpm - 0.1) },
            ui.button("+0.1") { setBpm(song.bpm + 0.1) }, ui.button("+1") { setBpm(song.bpm + 1) }))
        content.addView(ui.text("Clips that know their tempo play faster or slower to match the song, like a record: faster also means a little higher.", 12f, 0.6f))

        content.addView(ui.heading("Song"))
        content.addView(ui.row(ui.button("Rename") { rename() }, ui.button("Export WAV") { export() }))
        content.addView(exportText)
        content.visibility = View.VISIBLE
        timeline.fitAll()
        showAll()
    }

    /** A labelled slider for a setting; [set] gets 0..max. Changes are mixed in while playing. */
    private inner class Slider(val label: String, max: Int, val get: () -> Int, val set: (Int) -> Unit) {
        val title: TextView = ui.text("", 14f)
        val bar = SeekBar(this@SongActivity).apply { this.max = max }
        val view = ui.column(title, bar)
        private var updating = false

        init {
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, p: Int, fromUser: Boolean) {
                    if (updating || !fromUser) return
                    set(p)
                    showMix()
                    scheduleSave()
                }
                override fun onStartTrackingTouch(b: SeekBar) { remember() }
                override fun onStopTrackingTouch(b: SeekBar) {}
            })
        }

        fun show(text: String, enabled: Boolean = true) {
            updating = true
            bar.progress = get()
            bar.isEnabled = enabled
            title.text = "$label: $text"
            updating = false
        }
    }

    private fun track(): Track? = song.tracks.getOrNull(pickedTrack)
    private fun clip(): Clip? = track()?.clips?.getOrNull(pickedClip)

    private fun pick(track: Int, clip: Int) {
        pickedTrack = track.coerceIn(0, maxOf(0, song.tracks.size - 1))
        pickedClip = clip
        timeline.pickedTrack = pickedTrack
        timeline.pickedClip = pickedClip
        showPicked()
    }

    private fun setCursor(beat: Double) {
        cursor = beat.coerceAtLeast(0.0)
        timeline.cursor = cursor
        if (player.isPlaying) play() // jump there
        showTime()
    }

    private fun showAll() {
        timeline.song = song
        pickedTrack = pickedTrack.coerceIn(0, maxOf(0, song.tracks.size - 1))
        if (clip() == null) pickedClip = -1
        timeline.pickedTrack = pickedTrack
        timeline.pickedClip = pickedClip
        timeline.cursor = cursor
        val ms = (song.beats * 60_000 / song.bpm).toLong()
        infoText.text = "${"%.1f".format(song.bpm)} BPM · ${song.tracks.size} tracks · ${bars(song.beats)} bars · ${Tracklist.time(ms)}\nTap the name to rename."
        tempoText.text = "%.1f BPM".format(song.bpm)
        undoButton.isEnabled = undo.isNotEmpty()
        redoButton.isEnabled = redo.isNotEmpty()
        showSnap()
        showPicked()
        showTime()
    }

    private fun showSnap() { snapButton.text = "Snap: " + if (timeline.snapBeats == 4.0) "bar" else "beat" }

    private fun showTime() {
        if (player.isPlaying) return
        timeText.text = "Cursor: bar ${(cursor / song.beatsPerBar).toInt() + 1}" +
            (if (cursor % song.beatsPerBar != 0.0) ", beat ${(cursor % song.beatsPerBar).toInt() + 1}" else "") +
            " · ${Tracklist.time((cursor * 60_000 / song.bpm).toLong())}"
    }

    private fun showPicked() {
        val c = clip()
        clipBox.alpha = if (c == null) 0.5f else 1f
        for (i in 0 until clipBox.childCount) setEnabledDeep(clipBox.getChildAt(i), c != null)
        clipText.text = if (c == null) "No clip picked: tap one on the timeline." else describe(c)
        followButton.text = if (c == null) "Follow the song's tempo" else
            if (c.follow) "✓ Follows the song's tempo (tap for as recorded)" else "Plays as recorded (tap to follow the song's tempo)"
        showMix()
        val t = track()
        trackText.text = if (t == null) "No tracks." else "Track ${pickedTrack + 1} of ${song.tracks.size}: ${t.name} · ${t.clips.size} clips"
    }

    private fun showMix() {
        val c = clip()
        clipVolume.show(if (c == null) "–" else "${(c.gain * 100).roundToInt()}%", c != null)
        val t = track()
        trackVolume.show(if (t == null) "–" else "${(t.volume * 100).roundToInt()}%")
        val p = ((t?.pan ?: 0f) * 100).roundToInt()
        trackPan.show(when { abs(p) < 3 -> "middle"; p < 0 -> "left ${-p}%"; else -> "right $p%" })
        mark(muteButton, t?.mute == true)
        mark(soloButton, t?.solo == true)
        timeline.invalidate()
    }

    private fun describe(c: Clip): String {
        val from = when (c.from) { "edit" -> "an edit"; "kit" -> "a kit pad"; "file" -> "a sound file"; else -> c.from }
        val lengthText = if (c.repeats > 1) "${bars(c.beats(song))} bars (${bars(c.beatsPerPass(song))} × ${c.repeats})" else "${bars(c.beats(song))} bars"
        val speed = when {
            c.bpm <= 0 -> "Its tempo isn't known, so it plays as recorded."
            !c.follow -> "Its tempo is %.1f BPM; it plays as recorded.".format(c.bpm)
            else -> {
                val pct = (c.tempoRatio(song) - 1) * 100
                when {
                    abs(pct) < 0.05 -> "Its tempo is %.1f BPM: the same as the song.".format(c.bpm)
                    else -> "Its tempo is %.1f BPM: it plays %.1f%% %s to match.".format(c.bpm, abs(pct), if (pct > 0) "faster (a little higher)" else "slower (a little lower)") +
                        if (abs(pct) > 8) " That's a big change: it will sound noticeably different." else ""
                }
            }
        }
        return "${c.name} (from $from)\nAt bar ${(c.at / song.beatsPerBar).toInt() + 1}" +
            (if (c.at % song.beatsPerBar != 0.0) ", beat ${(c.at % song.beatsPerBar).roundToInt() + 1}" else "") +
            ", $lengthText long.\n$speed"
    }

    private fun bars(beats: Double): String {
        val b = beats / song.beatsPerBar
        return if (abs(b - b.roundToLong()) < 0.01) b.roundToLong().toString() else "%.1f".format(b)
    }

    private fun mark(b: Button, on: Boolean) {
        val base = b.text.toString().removePrefix("✓ ")
        b.text = if (on) "✓ $base" else base
        b.alpha = if (on) 1f else 0.7f
    }

    private fun setEnabledDeep(v: View, on: Boolean) {
        if (v is LinearLayout) for (i in 0 until v.childCount) setEnabledDeep(v.getChildAt(i), on) else if (v is Button) v.isEnabled = on
    }

    // ---------------------------------------------------------------- changes

    private fun remember() {
        undo.add(song.toJson().toString())
        if (undo.size > 500) undo.removeAt(0)
        redo.clear()
        undoButton.isEnabled = true
        redoButton.isEnabled = false
    }

    /** A change to clips, tracks or tempo: undoable; playing stops. */
    private fun change(block: () -> Unit) {
        remember()
        stopPlaying()
        block()
        showAll()
        scheduleSave()
    }

    /** A change to the mix (mute, solo): undoable, and heard straight away while playing. */
    private fun mixChange(block: () -> Unit) {
        remember()
        block()
        showMix()
        scheduleSave()
    }

    private fun undo() {
        val last = undo.removeLastOrNull() ?: return
        redo.add(song.toJson().toString())
        restore(last)
    }

    private fun redo() {
        val next = redo.removeLastOrNull() ?: return
        undo.add(song.toJson().toString())
        restore(next)
    }

    private fun restore(data: String) {
        stopPlaying()
        song = Song.fromData(data)
        showAll()
        scheduleSave()
    }

    private fun setBpm(bpm: Double) = change { song.bpm = (bpm.coerceIn(30.0, 300.0) * 10).roundToInt() / 10.0 }

    private fun moveClip(dir: Int) {
        val c = clip() ?: return
        change { c.at = (c.at + dir * timeline.snapBeats).coerceAtLeast(0.0) }
    }

    private fun repeats(d: Int) {
        val c = clip() ?: return
        if (c.repeats + d < 1) return toast("It plays once at least: use Delete to take it away.")
        change { c.repeats = (c.repeats + d).coerceAtMost(256) }
    }

    private fun copyClip() {
        val c = clip() ?: return
        val t = track() ?: return
        change {
            val copy = c.copy().apply { at = c.end(song) }
            t.clips.add(copy)
            pickedClip = t.clips.size - 1
        }
    }

    private fun deleteClip() {
        val t = track() ?: return
        if (clip() == null) return
        change { t.clips.removeAt(pickedClip); pickedClip = -1 }
    }

    private fun clipToTrack(dir: Int) {
        val c = clip() ?: return
        val to = pickedTrack + dir
        if (to !in song.tracks.indices) return toast(if (dir < 0) "It's on the top track." else "It's on the bottom track: add a track first.")
        change {
            song.tracks[pickedTrack].clips.removeAt(pickedClip)
            song.tracks[to].clips.add(c)
            pickedTrack = to
            pickedClip = song.tracks[to].clips.size - 1
        }
    }

    private fun addTrack() {
        if (song.tracks.size >= Song.MAX_TRACKS) return toast("${Song.MAX_TRACKS} tracks is the most for now.")
        change {
            song.tracks += Track("Track ${song.tracks.size + 1}")
            pickedTrack = song.tracks.size - 1
            pickedClip = -1
        }
    }

    private fun deleteTrack() {
        val t = track() ?: return
        if (song.tracks.size == 1) return toast("A song keeps at least one track.")
        val go = { change { song.tracks.removeAt(pickedTrack); pickedTrack = maxOf(0, pickedTrack - 1); pickedClip = -1 } }
        if (t.clips.isEmpty()) go() else AlertDialog.Builder(this).setTitle("Delete ${t.name}?")
            .setMessage("Its ${t.clips.size} clips go too. Undo brings them back.")
            .setPositiveButton("Delete") { _, _ -> go() }.setNegativeButton("Cancel", null).show()
    }

    private fun renameTrack() {
        val t = track() ?: return
        askText("Rename track", t.name) { name -> change { t.name = name } }
    }

    // ---------------------------------------------------------------- adding clips

    /** Puts a new clip at the cursor on the picked track; an empty song takes the clip's tempo. */
    private fun place(clip: Clip) {
        val current = item ?: return
        val t = track() ?: return
        thread(name = "song-reader") {
            runCatching { store.readers(current, Song().apply { tracks += Track("x", clips = mutableListOf(clip)) }, readers) }
            runOnUiThread {
                change {
                    if (song.clipCount == 0 && clip.bpm > 0) song.bpm = (clip.bpm * 10).roundToInt() / 10.0
                    clip.at = cursor
                    t.clips.add(clip)
                    pickedClip = t.clips.size - 1
                }
                statusText.text = "Added ${clip.name}." + if (clip.bpm <= 0) " Its tempo isn't known, so it plays as recorded." else ""
                setCursor(clip.end(song))
                timeline.fitAll()
            }
        }
    }

    private fun startImport(text: String): Boolean {
        if (busy) { toast("Still adding the last one…"); return false }
        busy = true
        statusText.text = text
        return true
    }

    private fun addFromEdit() {
        val current = item ?: return
        if (busy) return
        thread(name = "edit-list") {
            val result = runCatching { EditStore(this).list() }
            runOnUiThread {
                val edits = result.getOrElse { statusText.text = "Couldn't read your edits: ${it.message}"; return@runOnUiThread }
                if (edits.isEmpty()) { statusText.text = "No edits yet: make one in the Editor first."; return@runOnUiThread }
                AlertDialog.Builder(this).setTitle("Which edit?")
                    .setItems(edits.map { "${it.name} (${"%.1f".format(it.edit.bpm)} BPM)" }.toTypedArray()) { _, i ->
                        if (!startImport("Copying the edit…")) return@setItems
                        val copy = song.copy()
                        thread(name = "clip-edit") {
                            val r = runCatching { store.clipFromEdit(current, copy, edits[i]) { p -> runOnUiThread { statusText.text = "Copying the edit… $p%" } } to copy.nextFile }
                            runOnUiThread { finishImport(r) }
                        }
                    }.setNegativeButton("Cancel", null).show()
            }
        }
    }

    private fun addFromKit() {
        val current = item ?: return
        if (busy) return
        thread(name = "kit-list") {
            val result = runCatching { KitStore(this).list() }
            runOnUiThread {
                val kits = result.getOrElse { statusText.text = "Couldn't read your kits: ${it.message}"; return@runOnUiThread }
                if (kits.isEmpty()) { statusText.text = "No kits yet: make one in the Sampler first."; return@runOnUiThread }
                AlertDialog.Builder(this).setTitle("Which kit?")
                    .setItems(kits.map { it.name }.toTypedArray()) { _, k ->
                        val kit = kits[k]
                        val slices = kit.kit.slices()
                        if (slices.isEmpty()) { statusText.text = "That kit has no slices."; return@setItems }
                        AlertDialog.Builder(this).setTitle("Which pad?")
                            .setItems(slices.mapIndexed { i, s -> "${Kit.padName(i)} · %.2f s".format((s.last - s.first + 1) / Kit.RATE.toDouble()) }.toTypedArray()) { _, p ->
                                if (!startImport("Copying pad ${Kit.padName(p)}…")) return@setItems
                                val copy = song.copy()
                                thread(name = "clip-pad") {
                                    val r = runCatching { store.clipFromPad(current, copy, kit, p) to copy.nextFile }
                                    runOnUiThread { finishImport(r) }
                                }
                            }.setNegativeButton("Cancel", null).show()
                    }.setNegativeButton("Cancel", null).show()
            }
        }
    }

    private fun addFromFile(uri: Uri) {
        val current = item ?: return
        if (!startImport("Reading the file…")) return
        val copy = song.copy()
        thread(name = "clip-file") {
            val r = runCatching { store.clipFromFile(current, copy, uri) { s -> runOnUiThread { statusText.text = s } } to copy.nextFile }
            runOnUiThread { finishImport(r) }
        }
    }

    /** The clip's sound is in the song's folder: place it (and keep the file numbering moving on). */
    private fun finishImport(result: Result<Pair<Clip, Int>>) {
        busy = false
        if (isDestroyed) return
        result.onSuccess { (clip, next) ->
            song.nextFile = maxOf(song.nextFile, next)
            place(clip)
        }.onFailure {
            Log.e(SongStore.TAG, "Couldn't add the clip", it)
            statusText.text = "Couldn't add it: ${it.message}"
        }
    }

    // ---------------------------------------------------------------- playing

    private fun play() {
        if (song.clipCount == 0) return toast("Add a clip first.")
        player.stop()
        val live = song
        val render = SongRender(song.copy(), { i -> live.tracks.getOrNull(i) }) { c, a, n -> readers[c.file]?.read(a, n) ?: FloatArray(n * 2) }
        if (cursor * song.framesPerBeat >= render.length) { cursor = 0.0; timeline.cursor = 0.0 }
        player.play(render, (cursor * song.framesPerBeat).roundToLong()) { main.post { showPlaying() } }
        showPlaying()
    }

    private fun stopPlaying() {
        if (!player.isPlaying) return
        player.stop()
        showPlaying()
    }

    private fun showPlaying() {
        if (!::playButton.isInitialized) return
        playButton.text = if (player.isPlaying) "■ Stop" else "▶ Play"
        if (!player.isPlaying) { timeline.playhead = -1.0; showTime() }
    }

    // ---------------------------------------------------------------- saving and the song

    private val saveRun = Runnable { flushSave() }

    private fun scheduleSave() {
        main.removeCallbacks(saveRun)
        main.postDelayed(saveRun, 1500)
    }

    private fun flushSave() {
        main.removeCallbacks(saveRun)
        val current = item ?: return
        val copy = song.copy()
        if (copy.toJson().toString() == current.project.data) return
        io.execute {
            runCatching { item = store.save(item ?: current, copy) }
                .onFailure { e -> Log.e(SongStore.TAG, "Couldn't save the song", e); main.post { toast("Couldn't save: ${e.message}") } }
        }
    }

    private fun askText(title: String, now: String, then: (String) -> Unit) {
        val edit = EditText(this).apply { setText(now); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        AlertDialog.Builder(this).setTitle(title).setView(edit)
            .setPositiveButton("OK") { _, _ -> edit.text.toString().trim().takeIf { it.isNotBlank() }?.let(then) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun rename() {
        val current = item ?: return
        askText("Rename song", current.name) { name ->
            flushSave()
            io.execute {
                runCatching { item = store.rename(item ?: current, name) }
                    .onSuccess { main.post { nameText.text = name } }
                    .onFailure { e -> main.post { toast("Couldn't rename: ${e.message}") } }
            }
        }
    }

    private fun export() {
        val current = item ?: return
        if (song.clipCount == 0) return toast("The song is empty: add a clip first.")
        exportText.text = "Exporting…"
        flushSave()
        val copy = song.copy()
        thread(name = "song-export") {
            val result = runCatching { store.export(item ?: current, copy) { p -> runOnUiThread { exportText.text = "Exporting… $p%" } } }
            runOnUiThread {
                result.onSuccess { file ->
                    exportText.text = "Saved Exports/${file.name} in your folder (24-bit WAV)."
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "audio/wav"
                        putExtra(Intent.EXTRA_STREAM, file.uri)
                        putExtra(Intent.EXTRA_SUBJECT, file.name)
                        clipData = ClipData.newRawUri(file.name, file.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { startActivity(Intent.createChooser(send, "Share the song").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                }.onFailure { e -> Log.e(SongStore.TAG, "Export failed", e); exportText.text = "Export failed: ${e.message}" }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    companion object {
        private const val EXTRA_FOLDER = "folder"

        fun open(context: Context, folder: String) =
            context.startActivity(Intent(context, SongActivity::class.java).putExtra(EXTRA_FOLDER, folder))
    }
}
