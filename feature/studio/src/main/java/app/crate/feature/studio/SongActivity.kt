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
import app.crate.core.ui.Ui
import app.crate.feature.sampler.Kit
import app.crate.feature.sampler.KitStore
import app.crate.feature.sampler.Notes
import app.crate.feature.sampler.PadSettings
import app.crate.feature.sampler.PianoView
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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
    /** Plays a pad's sound when its name is tapped in a pattern. */
    private val preview = SongPlayer()
    /** Playing only the picked pattern, round and round. */
    private var looping = false
    private var loopClip: Clip? = null
    private var patternBar = 0
    private var pickedRow = 0
    /** Tunes: the lowest note shown, how long new notes are, and whether they're chords. */
    private var tuneLow = 0
    private var newLength = 2
    /** New notes' chord shape ([Notes.SHAPES]), or −1 for single notes. */
    private var chordShape = -1
    /** Piano keys just picked (a note drawn or a row tapped), lit until [pianoFlashUntil]. */
    private var pianoFlash: Set<Int> = emptySet()
    private var pianoFlashUntil = 0L
    /** Works out new tune notes in the background, so playing doesn't wait for them. */
    private val warmer = Executors.newSingleThreadExecutor { Thread(it, "tune-warm").apply { priority = Thread.MIN_PRIORITY } }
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
    private lateinit var patternBox: LinearLayout
    private lateinit var patternHeading: TextView
    private lateinit var patternText: TextView
    private lateinit var patternView: PatternView
    private lateinit var barRow: LinearLayout
    private lateinit var loopButton: Button
    private lateinit var lengthButton: Button
    private lateinit var swingSlider: Slider
    private lateinit var rowText: TextView
    private lateinit var rowVolume: Slider
    private lateinit var exportText: TextView
    private lateinit var pedalsText: TextView
    private lateinit var pedalsBox: LinearLayout
    private val pedalSliders = ArrayList<Pair<Slider, () -> String>>()
    private val drumViews = ArrayList<View>()
    private val tuneViews = ArrayList<View>()
    private lateinit var tuneView: TuneView
    private lateinit var tunePiano: PianoView
    private lateinit var tuneSoundText: TextView
    private lateinit var lengthNotesButton: Button
    private lateinit var chordsButton: Button
    private lateinit var noteSetButton: Button
    private lateinit var toneSlider: Slider
    private lateinit var characterSlider: Slider

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) addFromFile(uri) }

    private val tick = object : Runnable {
        override fun run() {
            if (::timeline.isInitialized) {
                if (player.isPlaying && looping) {
                    timeline.playhead = -1.0
                    timeText.text = "Looping the pattern"
                } else if (player.isPlaying) {
                    val beat = player.positionFrames / song.framesPerBeat
                    timeline.playhead = beat
                    timeText.text = "Playing: bar ${(beat / song.beatsPerBar).toInt() + 1} · ${Tracklist.time((player.positionFrames * 1000 / Song.RATE))}"
                } else timeline.playhead = -1.0
                if (::patternView.isInitialized) {
                    val step = playingStep()
                    patternView.playStep = step
                    tuneView.playStep = step
                    if (::tunePiano.isInitialized && tunePiano.visibility == View.VISIBLE) showPianoPlaying(step)
                }
            }
            main.postDelayed(this, 50)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nameText = ui.title("…").apply { setOnClickListener { rename() } }
        infoText = ui.text("Opening…", 13f, 0.7f)
        content = ui.sections().apply { visibility = View.GONE }
        setContentView(ui.page(nameText, infoText, content))
        load()
    }

    override fun onStart() {
        super.onStart()
        main.post(tick)
    }

    override fun onStop() {
        main.removeCallbacks(tick)
        if (live != null) { if (liveDelayTest != null) { live?.stop(); live = null; liveDelayTest = null } else stopLink() }
        stopPlaying()
        preview.stop()
        flushSave()
        super.onStop()
    }

    override fun onDestroy() {
        player.stop()
        preview.stop()
        readers.values.forEach { runCatching { it.close() } }
        io.shutdown()
        warmer.shutdownNow()
        super.onDestroy()
    }

    private fun load() {
        val folder = intent.getStringExtra(EXTRA_FOLDER) ?: return finish()
        thread(name = "song-open") {
            // A save from the last time this song was open (leaving and coming straight back) must land
            // before it's read, or the older copy would open and then be saved over the newer one.
            runCatching { pendingSaves[folder]?.get(10, TimeUnit.SECONDS) }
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
        playButton = ui.button("▶ Play") { if (player.isPlaying && !looping) stopPlaying() else play() }
        snapButton = ui.button("") { timeline.snapBeats = if (timeline.snapBeats == 4.0) 1.0 else 4.0; showSnap() }
        undoButton = ui.button("Undo") { undo() }
        redoButton = ui.button("Redo") { redo() }
        timeText = ui.text("", 14f, 0.8f)
        tempoText = ui.text("", 18f)
        clipText = ui.text("", 14f)
        followButton = ui.button("") { val c = clip() ?: return@button; change { c.follow = !c.follow } }
        clipVolume = Slider("Clip volume", 200, { clip()?.gain?.times(100)?.roundToInt() ?: 100 }, home = 100) { v ->
            clip()?.gain = v / 100f
        }
        trackText = ui.text("", 14f)
        trackVolume = Slider("Track volume", 200, { track()?.volume?.times(100)?.roundToInt() ?: 100 }, home = 100) { v -> track()?.volume = v / 100f }
        trackPan = Slider("Pan", 200, { ((track()?.pan ?: 0f) * 100 + 100).roundToInt() }) { v ->
            track()?.pan = ((v - 100) / 100f).let { p -> if (abs(p) < 0.03f) 0f else p }
        }
        muteButton = ui.button("Mute") { val t = track() ?: return@button; mixChange { t.mute = !t.mute } }
        soloButton = ui.button("Solo") { val t = track() ?: return@button; mixChange { t.solo = !t.solo } }
        statusText = ui.text("", 13f, 0.8f)
        exportText = ui.text("", 13f, 0.8f)

        patternHeading = ui.heading("Pattern")
        patternText = ui.text("", 14f)
        patternView = PatternView(this).apply {
            listener = object : PatternView.Listener {
                override fun onEditStart() { remember() }
                override fun onStep(row: Int, step: Int, on: Boolean) {
                    val r = pattern()?.rows?.getOrNull(row) ?: return
                    val steps = r.steps.copyOf()
                    if (step in steps.indices) steps[step] = on
                    r.steps = steps
                    if (on && !player.isPlaying) hear(r)
                    pickRow(row)
                    timeline.invalidate()
                    scheduleSave()
                }
                override fun onRowTap(row: Int) {
                    pickRow(row)
                    pattern()?.rows?.getOrNull(row)?.let { hear(it) }
                }
            }
        }
        barRow = ui.choices()
        loopButton = ui.button("▶ Loop pattern") { if (looping) stopPlaying() else loopPattern() }
        lengthButton = ui.button("") { cycleLength() }
        swingSlider = Slider("Swing", 50, { ((pattern()?.swing ?: 0f) * 100).roundToInt() }, home = 0) { v -> pattern()?.swing = v / 100f }
        rowText = ui.text("", 14f)
        rowVolume = Slider("Row volume", 200, { pattern()?.rows?.getOrNull(pickedRow)?.volume?.times(100)?.roundToInt() ?: 100 }, home = 100) { v ->
            pattern()?.rows?.getOrNull(pickedRow)?.volume = v / 100f
        }
        tuneView = TuneView(this).apply {
            listener = object : TuneView.Listener {
                override fun onAdd(note: TuneNote) {
                    val t = tune() ?: return
                    remember()
                    t.notes = (t.notes + note).sortedBy { it.step }
                    if (!player.isPlaying) hearNote(note.degree, if (note.chord) note.shape else -1, note.length)
                    flashPiano(note.degree, if (note.chord) note.shape else -1)
                    tuneEdited()
                }
                override fun onRemove(note: TuneNote) {
                    val t = tune() ?: return
                    remember()
                    t.notes = t.notes.filter { it !== note }
                    tuneEdited()
                }
                override fun onRowTap(degree: Int) { hearNote(degree, chordShape, 4); flashPiano(degree, chordShape) }
            }
        }
        tuneSoundText = ui.text("", 14f)
        lengthNotesButton = ui.button("") { newLength = NOTE_LENGTHS.getOrElse(NOTE_LENGTHS.indexOf(newLength) + 1) { NOTE_LENGTHS[0] }; showTune() }
        chordsButton = ui.button("Chords: off") {
            chordShape = if (chordShape + 1 < Notes.SHAPES.size) chordShape + 1 else -1
            showTune()
        }
        tunePiano = PianoView(this).apply { onKey = { pickTuneHome(it) } }
        noteSetButton = ui.button("") { val t = tune() ?: return@button; tuneChange { t.minor = !t.minor } }
        toneSlider = Slider("Tone", 200, { ((tune()?.sound?.tone ?: 0f) * 100 + 100).roundToInt() }) { v ->
            tune()?.let { t -> t.sound = t.sound.changed { it.tone = ((v - 100) / 100f).let { x -> if (abs(x) < 0.03f) 0f else x } }; warmTune() }
        }
        characterSlider = Slider("Character", 100, { ((tune()?.sound?.character ?: 0.3f) * 100).roundToInt() }, home = 30) { v ->
            tune()?.let { t -> t.sound = t.sound.changed { it.character = v / 100f }; warmTune() }
        }
        drumViews += listOf(
            ui.text("Tap a square to put a hit there (tap again to take it away); drag along to do several. Each square is a 16th note; " +
                "the brighter ones start each beat. Tap a pad's name to hear it.", 12f, 0.6f),
            patternView,
        )
        tuneViews += listOf(
            tunePiano,
            ui.text(PianoView.HELP + " Notes already drawn keep their places and all move together.", 12f, 0.6f),
            ui.text("Tap a square to put a note there; drag along the row from an empty square for a longer note. Tap a note to take it away. " +
                "Higher rows are higher notes, and every row works with the others; blue rows are the home note. Tap \"home\" (or any row's left end) to hear it.", 12f, 0.6f),
            tuneView,
            ui.row(ui.button("▲ Higher") { tuneLow = (tuneLow + 7).coerceAtMost(TuneView.HIGHEST); showTune() },
                ui.button("▼ Lower") { tuneLow = (tuneLow - 7).coerceAtLeast(TuneView.LOWEST); showTune() }, chordsButton),
            ui.text("Chords: tap to go through off, 3 notes, 4 notes, Open (spread wide) and 2 notes. New notes get the chord shown; notes already drawn keep theirs.", 12f, 0.6f),
            lengthNotesButton,
        )
        val drumEnd = listOf(
            rowText,
            ui.knobs(rowVolume.view),
            ui.row(ui.button("+ Pad rows") { addRows() }, ui.button("Remove row") { removeRow() }),
        )
        drumViews += drumEnd
        val tuneEnd = listOf(
            tuneSoundText,
            ui.row(ui.button("Sound…") { chooseTuneSound() }, ui.button("Pitch −") { tunePitch(-1) }, ui.button("Pitch +") { tunePitch(1) }),
            noteSetButton,
            ui.text("Pitch moves every note up or down, to fit a record by ear (or tap a piano key at the top of Tune to pick the home note). The dark note set sounds sadder; the notes stay where they are on the grid.", 12f, 0.6f),
            ui.knobs(toneSlider.view, characterSlider.view),
        )
        tuneViews += tuneEnd
        patternBox = ui.card(
            patternHeading,
            patternText,
            *drumViews.take(2).toTypedArray(),
            *tuneViews.take(7).toTypedArray(),
            barRow,
            ui.row(loopButton, lengthButton, ui.button("Clear bar") { clearBar() }),
            ui.knobs(swingSlider.view),
            ui.text("Swing pushes hits and notes that start on the 2nd and 4th square of each beat a little late, for a shuffle. Ones on the 1st and 3rd squares stay put, so a tune of 2-square notes won't change: start some notes on the in-between squares to hear it.", 12f, 0.6f),
            *drumEnd.toTypedArray(),
            *tuneEnd.toTypedArray(),
        )

        clipBox = ui.column(
            clipText,
            ui.row(ui.button("◀ Move") { moveClip(-1) }, ui.button("Move ▶") { moveClip(1) }, ui.button("Copy") { copyClip() }, ui.button("Delete") { deleteClip() }),
            ui.row(ui.button("Repeats −") { repeats(-1) }, ui.button("Repeats +") { repeats(1) }, ui.button("Track ▲") { clipToTrack(-1) }, ui.button("Track ▼") { clipToTrack(1) }),
            followButton,
            ui.knobs(clipVolume.view),
        )

        content.addView(ui.text("Tap a clip to pick it. Tap an empty spot to put the cursor (amber line) there: playing starts there, and new clips go there. " +
            "Hold a clip, then drag it along. Drag to scroll, pinch to zoom.", 12f, 0.6f))
        content.addView(timeline)
        content.addView(ui.row(playButton, ui.button("⏮ Start") { setCursor(0.0) }, ui.button("− Zoom") { timeline.zoomBy(0.5f) }, ui.button("+ Zoom") { timeline.zoomBy(2f) }))
        content.addView(ui.row(undoButton, redoButton, snapButton))
        content.addView(timeText)
        buildShow()

        content.addView(ui.heading("Picked clip"))
        content.addView(clipBox)
        content.addView(patternBox)

        content.addView(ui.heading("Picked track"))
        content.addView(trackText)
        content.addView(ui.text("Add a clip at the cursor, on this track:", 14f, 0.8f))
        content.addView(ui.row(ui.button("An edit") { addFromEdit() }, ui.button("A kit pad") { addFromKit() }, ui.button("A sound file") { if (!busy) pickFile.launch(arrayOf("audio/*")) }))
        content.addView(ui.row(ui.button("A pattern") { addPattern() }, ui.button("A tune") { addTune() }))
        content.addView(statusText)
        content.addView(ui.knobs(trackVolume.view, trackPan.view))
        content.addView(ui.row(muteButton, soloButton, ui.button("Rename") { renameTrack() }))
        content.addView(ui.text("Mute silences this track. Solo plays only the solo tracks. Volume, pan, mute and solo work while it plays.", 12f, 0.6f))
        content.addView(ui.row(ui.button("+ Add a track") { addTrack() }, ui.button("Delete this track") { deleteTrack() }))

        content.addView(ui.heading("Pedals"))
        pedalsText = ui.text("", 14f)
        pedalsBox = ui.column()
        content.addView(pedalsText)
        content.addView(pedalsBox)
        content.addView(ui.row(ui.button("+ Add a pedal") { addPedal() }))
        content.addView(ui.text("Effects for the picked track. Its sound goes through the pedals from the top down, then the track's volume and pan. " +
            "Tap On / Off like a footswitch. Knobs and switches are heard while it plays or loops.", 12f, 0.6f))

        // A show plays everything as recorded, so it has no tempo to set.
        if (song.show == null) {
            content.addView(ui.heading("Tempo"))
            content.addView(tempoText)
            content.addView(ui.row(ui.button("−1") { setBpm(song.bpm - 1) }, ui.button("−0.1") { setBpm(song.bpm - 0.1) },
                ui.button("+0.1") { setBpm(song.bpm + 0.1) }, ui.button("+1") { setBpm(song.bpm + 1) }))
            content.addView(ui.text("Clips that know their tempo play faster or slower to match the song, like a record: faster also means a little higher.", 12f, 0.6f))
        }

        content.addView(ui.heading("Song"))
        content.addView(ui.row(ui.button("Rename") { rename() }, ui.button("Export WAV") { export() }))
        content.addView(exportText)
        content.visibility = View.VISIBLE
        timeline.fitAll()
        showAll()
    }

    /** A knob for a setting (a slider before the new look); [set] gets 0..max. Changes are mixed in while playing. */
    private inner class Slider(val label: String, max: Int, val get: () -> Int, home: Int = max / 2, val set: (Int) -> Unit) {
        val view = ui.knob(label, max, home)
        private var updating = false

        init {
            view.onStart = { remember() }
            view.onChange = { v ->
                if (!updating) {
                    set(v)
                    showMix()
                    scheduleSave()
                }
            }
        }

        fun show(text: String, enabled: Boolean = true) {
            updating = true
            view.set(get(), text)
            view.isEnabled = enabled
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
        followButton.visibility = if (c?.pattern != null) View.GONE else View.VISIBLE
        showPattern()
        followButton.text = if (c == null) "Follow the song's tempo" else
            if (c.follow) "✓ Follows the song's tempo (tap for as recorded)" else "Plays as recorded (tap to follow the song's tempo)"
        showMix()
        val t = track()
        trackText.text = if (t == null) "No tracks." else "Track ${pickedTrack + 1} of ${song.tracks.size}: ${t.name} · ${t.clips.size} clips"
        showPedals()
    }

    // ---------------------------------------------------------------- pedals

    /** The picked track's pedals, one card each, top to bottom as the sound goes through them. */
    private fun showPedals() {
        if (!::pedalsBox.isInitialized) return
        pedalsBox.removeAllViews()
        pedalSliders.clear()
        val t = track()
        val list = t?.pedals.orEmpty()
        pedalsText.text = when {
            t == null -> "No track picked."
            list.isEmpty() -> "No pedals on ${t.name} yet: tap + Add a pedal."
            else -> "On ${t.name}: " + list.joinToString(" → ") { PedalKind.of(it.kind).name + if (it.on) "" else " (off)" }
        }
        if (t == null) return
        for ((i, p) in list.withIndex()) {
            val kind = PedalKind.of(p.kind)
            val name = ui.text("${i + 1} · ${kind.name}", 17f).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }
            val sw = ui.button(if (p.on) "✓ On" else "Off") { mixChange { p.on = !p.on }; showPedals() }
            sw.isSelected = p.on
            val up = ui.button("▲") { movePedal(p, -1) }.apply { isEnabled = i > 0 }
            val down = ui.button("▼") { movePedal(p, 1) }.apply { isEnabled = i < list.size - 1 }
            val remove = ui.button("✕") { val tr = track() ?: return@button; mixChange { tr.pedals = tr.pedals.filter { it !== p } }; showPedals() }
            val card = ui.panel(name, ui.text(kind.about, 13f, 0.7f), ui.row(sw, up, down, remove))
            card.alpha = if (p.on) 1f else 0.6f
            val knobs = ArrayList<View>()
            for (k in 0 until 3) {
                val sl = Slider(kind.knobNames[k], 100, { (p.knobs[k] * 100).roundToInt() }) { v -> p.knobs[k] = v / 100f }
                val text = { kind.show(k, p.knobs[k]) }
                sl.show(text())
                pedalSliders += sl to text
                knobs += sl.view
            }
            card.addView(ui.knobs(*knobs.toTypedArray()))
            pedalsBox.addView(card)
        }
    }

    private fun addPedal() {
        val t = track() ?: return toast("Add a track first.")
        if (t.pedals.size >= Pedal.MAX) return toast("A track can have up to ${Pedal.MAX} pedals.")
        AlertDialog.Builder(this).setTitle("Add a pedal to ${t.name}")
            .setItems(PedalKind.ALL.map { "${it.name}: ${it.about}" }.toTypedArray()) { _, i ->
                val kind = PedalKind.ALL[i]
                mixChange { t.pedals = t.pedals + Pedal(kind.id) }
                showPedals()
                toast(if (player.isPlaying) "${kind.name} added." else "${kind.name} added: play or loop to hear it.")
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun movePedal(p: Pedal, by: Int) {
        val t = track() ?: return
        val list = t.pedals.toMutableList()
        val i = list.indexOfFirst { it === p }
        val j = i + by
        if (i < 0 || j !in list.indices) return
        list[i] = list[j]; list[j] = p
        mixChange { t.pedals = list.toList() }
        showPedals()
    }

    private fun pattern(): Pattern? = clip()?.pattern

    /** The pattern section: shown only while a pattern clip is picked. */
    private fun showPattern() {
        val p = pattern()
        patternBox.visibility = if (p == null) View.GONE else View.VISIBLE
        if (p == null) { if (looping) stopPlaying(); return }
        if (looping && loopClip?.pattern !== p) stopPlaying()
        patternBar = patternBar.coerceIn(0, p.bars - 1)
        val isTune = p.tune != null
        drumViews.forEach { it.visibility = if (isTune) View.GONE else View.VISIBLE }
        tuneViews.forEach { it.visibility = if (isTune) View.VISIBLE else View.GONE }
        patternHeading.text = if (isTune) "Tune" else "Pattern"
        if (isTune) showTune() else {
            pickedRow = pickedRow.coerceIn(0, maxOf(0, p.rows.size - 1))
            patternView.stepsPerBar = Pattern.stepsPerBar(song)
            patternView.colour = TimelineView.colour(pickedTrack)
            patternView.pattern = p
            patternView.bar = patternBar
            patternView.pickedRow = pickedRow
            patternText.text = "From the kit ${p.kitName}: ${p.rows.size} pads. It always plays at the song's tempo."
        }
        barRow.removeAllViews()
        if (p.bars > 1) for (b in 0 until p.bars) barRow.addView(ui.button("Bar ${b + 1}") { patternBar = b; showPattern() }.also { ui.asChoice(it); mark(it, b == patternBar) },
            LinearLayout.LayoutParams(0, ui.dp(44), 1f))
        barRow.visibility = if (p.bars > 1) View.VISIBLE else View.GONE
        lengthButton.text = "Length: ${p.bars} bar" + if (p.bars > 1) "s" else ""
        loopButton.text = if (looping) "■ Stop loop" else "▶ Loop pattern"
        swingSlider.show(if (p.swing < 0.01f) "none" else "${(p.swing * 100).roundToInt()}%")
        if (isTune) return
        val r = p.rows.getOrNull(pickedRow)
        rowText.text = if (r == null) "No pad rows: tap + Pad rows." else "Picked row: ${r.name}" + if (r.choke > 0) " (stops each other: group ${r.choke})" else ""
        rowVolume.show(if (r == null) "–" else "${(r.volume * 100).roundToInt()}%", r != null)
    }

    private fun tune(): Tune? = pattern()?.tune

    /** The tune parts of the pattern section. */
    private fun showTune() {
        val p = pattern() ?: return
        val t = p.tune ?: return
        tuneView.stepsPerBar = Pattern.stepsPerBar(song)
        tuneView.totalSteps = p.steps(song)
        tuneView.colour = TimelineView.colour(pickedTrack)
        tuneView.bar = patternBar
        tuneView.low = tuneLow
        tuneView.newLength = newLength
        tuneView.chordShape = chordShape
        tunePiano.home = t.home
        tunePiano.minor = t.minor
        tuneView.tune = t
        val name = PadSettings.synthName(t.sound.synth)
        patternText.text = "${t.notes.size} notes on $name" + (if (t.from != name) " (from ${t.from})" else "") + ". It always plays at the song's tempo."
        val semis = t.sound.pitch.roundToInt()
        tuneSoundText.text = "Sound: $name · pitch " + when { semis == 0 -> "as it is"; semis > 0 -> "+$semis"; else -> "$semis" }
        lengthNotesButton.text = "New notes: $newLength square" + (if (newLength > 1) "s" else "") + " long (tap to change)"
        chordsButton.text = if (chordShape < 0) "Chords: off" else "Chords: ${Notes.shapeName(chordShape)}"
        mark(chordsButton, chordShape >= 0)
        noteSetButton.text = if (t.minor) "Note set: dark (tap for bright)" else "Note set: bright (tap for dark)"
        showTuneSliders()
    }

    private fun showTuneSliders() {
        val t = tune() ?: return
        val tone = (t.sound.tone * 100).roundToInt()
        toneSlider.show(when { tone == 0 -> "as designed (middle)"; tone < 0 -> "darker ${-tone}%"; else -> "brighter $tone%" })
        val ch = (t.sound.character * 100).roundToInt()
        characterSlider.show(when { ch < 15 -> "clean"; ch < 60 -> "a bit rich ($ch%)"; else -> "rich ($ch%)" })
    }

    /** A change to the tune's notes or sound: undoable, heard straight away while playing. */
    private fun tuneChange(block: () -> Unit) {
        remember()
        block()
        showTune()
        tuneEdited()
    }

    /** After the tune changed: redraw, save, and work out its new notes in the background. */
    private fun tuneEdited() {
        tuneView.invalidate()
        timeline.invalidate()
        showTune()
        scheduleSave()
        warmTune()
    }

    private fun warmTune() {
        val c = clip() ?: return
        val p = c.pattern ?: return
        val one = Song(bpm = song.bpm, beatsPerBar = song.beatsPerBar)
        runCatching { warmer.execute { runCatching { PatternPlay(one, c, p).warm() } } }
    }

    private fun tunePitch(by: Int) {
        val t = tune() ?: return
        val now = t.sound.pitch.roundToInt()
        val next = (now + by).coerceIn(-24, 24)
        if (next == now) return
        tuneChange { t.sound = t.sound.changed { it.pitch = next.toFloat() } }
        hearNote(0, -1, 4)
        flashPiano(0, -1)
    }

    /** A piano key was tapped: it becomes the home note. The notes keep their places; the whole tune moves (by 6 semitones at most). */
    private fun pickTuneHome(note: Int) {
        val t = tune() ?: return
        val now = t.sound.pitch.roundToInt()
        var next = now + Notes.move(t.home, note)
        if (next > 24) next -= 12
        if (next < -24) next += 12
        if (next != now) tuneChange { t.sound = t.sound.changed { it.pitch = next.toFloat() } }
        hearNote(0, -1, 4)
        flashPiano(0, -1)
    }

    /** Lights the piano keys of a note (or chord, [shape] ≥ 0) for a moment. */
    private fun flashPiano(degree: Int, shape: Int) {
        val t = tune() ?: return
        val degrees = if (shape >= 0) Notes.chord(degree, shape) else intArrayOf(degree)
        pianoFlash = degrees.map { PianoView.keyFor(t.home, t.semis(it)) }.toSet()
        pianoFlashUntil = android.os.SystemClock.uptimeMillis() + 600
        tunePiano.playing = pianoFlash
    }

    /** The piano's amber keys: the notes sounding at the play line, or those just picked. */
    private fun showPianoPlaying(step: Int) {
        val t = tune()
        if (t == null) { tunePiano.playing = emptySet(); return }
        tunePiano.playing = when {
            step >= 0 -> t.notes.filter { it.covers(step) }.flatMap { n -> t.degrees(n).map { PianoView.keyFor(t.home, t.semis(it)) } }.toSet()
            android.os.SystemClock.uptimeMillis() < pianoFlashUntil -> pianoFlash
            else -> emptySet()
        }
    }

    /** Another synth sound for the tune; its pitch, volume, pan and filter stay. */
    private fun chooseTuneSound() {
        val t = tune() ?: return
        AlertDialog.Builder(this).setTitle("Which sound?")
            .setItems(PadSettings.SYNTHS.map { it.second }.toTypedArray()) { _, i ->
                val kind = PadSettings.SYNTHS[i].first
                val old = t.sound
                tuneChange {
                    t.sound = PadSettings().apply {
                        useSynth(kind)
                        pitch = old.pitch.roundToInt().toFloat(); volume = old.volume; pan = old.pan; filter = old.filter
                    }
                }
                hearNote(0, chordShape, 4)
            }.setNegativeButton("Cancel", null).show()
    }

    /** Plays one note (or chord) of the picked tune's sound, [steps] 16th notes long. */
    private fun hearNote(degree: Int, shape: Int, steps: Int) {
        if (player.isPlaying) return
        val t = tune() ?: return
        val one = Tune(t.sound, t.minor, notes = listOf(TuneNote(0, degree, steps.coerceIn(1, 8), shape >= 0, maxOf(0, shape))))
        val bars = (steps.coerceIn(1, 8) + 15) / 16 + 1
        val s = Song(bpm = song.bpm, beatsPerBar = song.beatsPerBar).apply {
            tracks += Track("x", clips = mutableListOf(Clip("", "note", Song.RATE, 0, 0.0, gain = clip()?.gain ?: 1f, pattern = Pattern(bars = bars, tune = one))))
        }
        preview.play(SongRender(s) { _, _, n -> FloatArray(n * 2) }, 0) {}
    }

    private fun pickRow(row: Int) {
        pickedRow = row
        patternView.pickedRow = row
        val p = pattern() ?: return
        val r = p.rows.getOrNull(row) ?: return
        rowText.text = "Picked row: ${r.name}" + if (r.choke > 0) " (stops each other: group ${r.choke})" else ""
        rowVolume.show("${(r.volume * 100).roundToInt()}%")
    }

    private fun showMix() {
        val c = clip()
        clipVolume.show(if (c == null) "–" else "${(c.gain * 100).roundToInt()}%", c != null)
        val t = track()
        trackVolume.show(if (t == null) "–" else "${(t.volume * 100).roundToInt()}%")
        val p = ((t?.pan ?: 0f) * 100).roundToInt()
        trackPan.show(when { abs(p) < 3 -> "middle"; p < 0 -> "left ${-p}%"; else -> "right $p%" })
        if (::toneSlider.isInitialized && tune() != null) showTuneSliders()
        if (::swingSlider.isInitialized && pattern() != null) {
            val p = pattern()!!
            swingSlider.show(if (p.swing < 0.01f) "none" else "${(p.swing * 100).roundToInt()}%")
            p.rows.getOrNull(pickedRow)?.let { r -> rowVolume.show("${(r.volume * 100).roundToInt()}%") }
        }
        pedalSliders.forEach { (sl, text) -> sl.show(text()) }
        showShow()
        mark(muteButton, t?.mute == true)
        mark(soloButton, t?.solo == true)
        timeline.invalidate()
    }

    private fun describe(c: Clip): String {
        c.pattern?.let { p ->
            val bars = if (c.repeats > 1) "${p.bars * c.repeats} bars (${p.bars} × ${c.repeats})" else "${p.bars} bar" + if (p.bars > 1) "s" else ""
            val tune = p.tune != null
            return "${c.name} (${if (tune) "a tune" else "a pad pattern"})\nAt bar ${(c.at / song.beatsPerBar).toInt() + 1}" +
                (if (c.at % song.beatsPerBar != 0.0) ", beat ${(c.at % song.beatsPerBar).roundToInt() + 1}" else "") +
                ", $bars long. " + if (tune) "Its notes are below, under \"Tune\"." else "Its steps are below, under \"Pattern\"."
        }
        if (song.show != null) {
            val at = (c.at * 60_000 / song.bpm).toLong()
            val len = (c.beats(song) * 60_000 / song.bpm).toLong()
            val what = when (c.from) { "recording" -> "from the Recorder, played from the recording itself"; "voice" -> "your voice"; else -> "from ${c.from}" }
            return "${c.name} ($what)\nStarts at ${Tracklist.time(at)}, ${Tracklist.time(len)} long." +
                (if (c.off) " An older take: it isn't played." else "") +
                (if (c.fadeIn > 0.5 || c.fadeOut > 0.5) " Fades in over %.0f s and out over %.0f s.".format(c.fadeIn, c.fadeOut) else "")
        }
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

    private fun mark(b: Button, on: Boolean) = Ui.mark(b, on)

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
                statusText.text = "Added ${clip.name}." + when {
                    clip.pattern?.tune != null -> " Scroll up to \"Tune\" to put in its notes."
                    clip.pattern != null -> " Scroll up to \"Pattern\" to put in its hits."
                    clip.bpm <= 0 -> " Its tempo isn't known, so it plays as recorded."
                    else -> ""
                }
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

    // ---------------------------------------------------------------- pad patterns

    /** Asks which of a kit's pads to use (up to [Pattern.MAX_ROWS]); the first few are ticked. */
    private fun choosePads(kit: KitStore.Item, leaveOut: Set<Int>, room: Int, then: (List<Int>) -> Unit) {
        val pads = store.patternPads(kit.kit).filter { it !in leaveOut }
        if (pads.isEmpty()) { statusText.text = "That kit has no more pads a pattern can play (synth pads can't be in a pattern yet)."; return }
        val slices = kit.kit.slices()
        val names = pads.map { p -> "${Kit.padName(p)} · %.2f s".format((slices[p].last - slices[p].first + 1) / Kit.RATE.toDouble()) }
        val ticked = BooleanArray(pads.size) { leaveOut.isEmpty() && it < minOf(8, room) }
        AlertDialog.Builder(this).setTitle("Which pads? (up to $room)")
            .setMultiChoiceItems(names.toTypedArray(), ticked) { _, i, on -> ticked[i] = on }
            .setPositiveButton("OK") { _, _ ->
                val chosen = pads.filterIndexed { i, _ -> ticked[i] }
                when {
                    chosen.isEmpty() -> toast("Tick at least one pad.")
                    chosen.size > room -> toast("That's ${chosen.size}: $room at most.")
                    else -> then(chosen)
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun addPattern() {
        val current = item ?: return
        if (busy) return
        thread(name = "kit-list") {
            val result = runCatching { KitStore(this).list() }
            runOnUiThread {
                val kits = result.getOrElse { statusText.text = "Couldn't read your kits: ${it.message}"; return@runOnUiThread }
                if (kits.isEmpty()) { statusText.text = "No kits yet: make one in the Sampler first."; return@runOnUiThread }
                AlertDialog.Builder(this).setTitle("A pattern from which kit?")
                    .setItems(kits.map { it.name }.toTypedArray()) { _, k ->
                        val kit = kits[k]
                        choosePads(kit, emptySet(), Pattern.MAX_ROWS) { pads ->
                            if (!startImport("Copying ${pads.size} pads…")) return@choosePads
                            val copy = song.copy()
                            thread(name = "clip-pattern") {
                                val r = runCatching { store.patternFromKit(current, copy, kit, pads) to copy.nextFile }
                                runOnUiThread { finishImport(r) }
                            }
                        }
                    }.setNegativeButton("Cancel", null).show()
            }
        }
    }

    /** A new tune at the cursor: pick a synth pad from your kits, or one of the synth sounds. */
    private fun addTune() {
        if (item == null || busy) return
        thread(name = "tune-sources") {
            val sources = store.tuneSources()
            runOnUiThread {
                AlertDialog.Builder(this).setTitle("A tune on which sound?")
                    .setItems(sources.map { it.label }.toTypedArray()) { _, i ->
                        tuneLow = 0
                        place(store.tuneClip(sources[i]))
                    }.setNegativeButton("Cancel", null).show()
            }
        }
    }

    /** More rows from the pattern's kit. */
    private fun addRows() {
        val current = item ?: return
        val p = pattern() ?: return
        if (busy) return
        val room = Pattern.MAX_ROWS - p.rows.size
        if (room <= 0) return toast("${Pattern.MAX_ROWS} rows is the most.")
        thread(name = "kit-open") {
            val kit = store.kitFor(p)
            runOnUiThread {
                if (kit == null) { statusText.text = "Couldn't find the kit ${p.kitName}: it may have been renamed or deleted."; return@runOnUiThread }
                choosePads(kit, p.rows.map { it.pad }.toSet(), room) { pads ->
                    if (!startImport("Copying ${pads.size} pads…")) return@choosePads
                    val copy = song.copy()
                    val steps = p.steps(song)
                    thread(name = "pattern-rows") {
                        val r = runCatching { store.rowsFromKit(current, copy, kit, pads, steps) to copy.nextFile }
                        runOnUiThread {
                            busy = false
                            r.onSuccess { (rows, next) ->
                                song.nextFile = maxOf(song.nextFile, next)
                                runCatching { store.readers(current, Song().apply { tracks += Track("x", clips = rows.map { Clip(it.file, it.name, Song.RATE, it.frames, 0.0) }.toMutableList()) }, readers) }
                                val target = pattern()
                                if (target == null) { statusText.text = "Pick the pattern again, then add the rows."; return@onSuccess }
                                change { target.rows = target.rows + rows }
                                statusText.text = "Added ${rows.joinToString { it.name }}."
                            }.onFailure {
                                Log.e(SongStore.TAG, "Couldn't add the rows", it)
                                statusText.text = "Couldn't add them: ${it.message}"
                            }
                        }
                    }
                }
            }
        }
    }

    private fun removeRow() {
        val p = pattern() ?: return
        val r = p.rows.getOrNull(pickedRow) ?: return
        if (p.rows.size == 1) return toast("A pattern keeps at least one row: use Delete to take the pattern away.")
        change { p.rows = p.rows.filterIndexed { i, _ -> i != pickedRow }; pickedRow = maxOf(0, pickedRow - 1) }
        statusText.text = "Removed ${r.name}. Undo brings it back."
    }

    /** 1 → 2 → 4 → 1 bars. Longer: the new bars start as copies. Shorter: the later bars go (Undo brings them back). */
    private fun cycleLength() {
        val p = pattern() ?: return
        val next = Pattern.LENGTHS.getOrElse(Pattern.LENGTHS.indexOf(p.bars) + 1) { Pattern.LENGTHS[0] }
        change { p.setBars(next, song) }
        if (next == 1) patternBar = 0
    }

    private fun clearBar() {
        val p = pattern() ?: return
        val per = Pattern.stepsPerBar(song)
        p.tune?.let { t ->
            val bar = patternBar * per until (patternBar + 1) * per
            if (t.notes.none { it.step in bar }) return
            return tuneChange { t.notes = t.notes.filter { it.step !in bar } }
        }
        if (p.rows.none { r -> (patternBar * per until (patternBar + 1) * per).any { r.hit(it) } }) return
        mixChange {
            for (r in p.rows) r.steps = r.steps.copyOf().also { for (i in patternBar * per until minOf(it.size, (patternBar + 1) * per)) it[i] = false }
        }
        patternView.invalidate()
        timeline.invalidate()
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
        looping = false
        val live = song
        val copy = song.copy()
        // Patterns are played from the song itself, so changing their steps is heard straight away.
        for ((ti, t) in copy.tracks.withIndex()) for ((ci, c) in t.clips.withIndex()) {
            if (c.pattern != null) c.pattern = live.tracks[ti].clips[ci].pattern
        }
        copy.show = live.show // the dip knobs are heard while it plays
        val render = SongRender(copy, { i -> live.tracks.getOrNull(i) }) { f, a, n -> readers[f]?.read(a, n) ?: FloatArray(n * 2) }
        if (cursor * song.framesPerBeat >= render.length) { cursor = 0.0; timeline.cursor = 0.0 }
        player.play(render, (cursor * song.framesPerBeat).roundToLong()) { main.post { showPlaying() } }
        showPlaying()
    }

    private fun stopPlaying() {
        val was = looping
        looping = false
        loopClip = null
        if (!player.isPlaying) { if (was) showPlaying(); return }
        player.stop()
        showPlaying()
    }

    /** Plays the picked pattern round and round (with its track's volume, pan and mute), to work on it. */
    private fun loopPattern() {
        val c = clip() ?: return
        val p = c.pattern ?: return
        if (p.isEmpty) return toast(if (p.tune != null) "Put some notes in first." else "Put some hits in first.")
        player.stop()
        val ti = pickedTrack
        val live = song
        val loop = Clip("", c.name, Song.RATE, 0, 0.0, repeats = 10_000, gain = c.gain, pattern = p)
        val one = Song(bpm = song.bpm, beatsPerBar = song.beatsPerBar).apply { tracks += Track("loop", clips = mutableListOf(loop)) }
        val render = SongRender(one, { live.tracks.getOrNull(ti)?.let { t -> Track(t.name, t.volume, t.pan, pedals = t.pedals) } }) { f, a, n -> readers[f]?.read(a, n) ?: FloatArray(n * 2) }
        looping = true
        loopClip = loop
        player.play(render, 0) { main.post { looping = false; showPlaying() } }
        showPlaying()
    }

    /** The pattern step playing now, for the picked pattern, or -1. */
    private fun playingStep(): Int {
        if (!player.isPlaying) return -1
        val c = clip() ?: return -1
        val p = c.pattern ?: return -1
        val n = p.steps(song)
        val stepFrames = song.framesPerBeat / 4
        if (looping) return if (loopClip?.pattern === p) ((player.positionFrames / stepFrames).toLong() % n).toInt() else -1
        val g = ((player.positionFrames - c.at * song.framesPerBeat) / stepFrames)
        if (g < 0 || g >= n.toLong() * c.repeats) return -1
        return (g.toLong() % n).toInt()
    }

    /** Plays one pattern row's sound once. */
    private fun hear(r: PatternRow) {
        if (player.isPlaying) return
        val one = Song().apply { tracks += Track("x", volume = r.volume, clips = mutableListOf(Clip(r.file, r.name, Song.RATE, r.frames, 0.0))) }
        preview.play(SongRender(one) { f, a, n -> readers[f]?.read(a, n) ?: FloatArray(n * 2) }, 0) {}
    }

    private fun showPlaying() {
        if (!::playButton.isInitialized) return
        playButton.text = if (player.isPlaying && !looping) "■ Stop" else "▶ Play"
        if (::loopButton.isInitialized) loopButton.text = if (looping && player.isPlaying) "■ Stop loop" else "▶ Loop pattern"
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
        val folder = intent.getStringExtra(EXTRA_FOLDER)
        val job = io.submit {
            runCatching { item = store.save(item ?: current, copy) }
                .onFailure { e -> Log.e(SongStore.TAG, "Couldn't save the song", e); main.post { toast("Couldn't save: ${e.message}") } }
        }
        if (folder != null) pendingSaves[folder] = job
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

    // ---------------------------------------------------------------- show mode

    private lateinit var showText: TextView
    private lateinit var crossfadeKnob: Slider
    private lateinit var dipKnob: Slider
    private lateinit var backUpKnob: Slider
    private lateinit var recordLinkButton: Button
    private lateinit var linkText: TextView
    private lateinit var delayText: TextView
    private lateinit var takesText: TextView
    private lateinit var nextTakeButton: Button
    private var live: LiveTake? = null
    private var liveFile: androidx.documentfile.provider.DocumentFile? = null
    private var liveWav: app.crate.core.storage.GrowingWav? = null
    private var livePfd: android.os.ParcelFileDescriptor? = null
    private var liveDelayTest: FloatArray? = null
    private var liveDelayFill = 0
    private var micThen: (() -> Unit)? = null
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val then = micThen; micThen = null
        if (ok) then?.invoke() else toast("Crate needs the mic to record your voice.")
    }

    private fun withMic(then: () -> Unit) {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) then()
        else { micThen = then; askMic.launch(android.Manifest.permission.RECORD_AUDIO) }
    }

    private fun buildShow() {
        val sh = song.show ?: return
        showText = ui.text("", 14f)
        crossfadeKnob = Slider("Crossfade", 20, { (song.show?.crossfadeSec ?: 0.0).roundToInt() }, home = ShowSettings.CROSSFADE.toInt()) { v ->
            song.show?.crossfadeSec = v.toDouble(); ShowPlan.lineUp(song); timeline.invalidate()
        }
        dipKnob = Slider("Music dips", 24, { (song.show?.dipDb ?: 0.0).roundToInt() }, home = ShowSettings.DIP.toInt()) { v -> song.show?.dipDb = v.toDouble() }
        backUpKnob = Slider("Back up", 48, { (((song.show?.backUpSec ?: 1.5) - 0.2) * 10).roundToInt() }, home = ((ShowSettings.BACK_UP - 0.2) * 10).roundToInt()) { v ->
            song.show?.backUpSec = 0.2 + v / 10.0
        }
        recordLinkButton = ui.bigButton("● Record a link", Ui.RED) { if (live != null && liveDelayTest == null) stopLink() else withMic { recordLink() } }
        linkText = ui.text("", 14f)
        delayText = ui.text("", 13f, 0.8f)
        takesText = ui.text("", 14f)
        nextTakeButton = ui.button("Use the next take") { nextTake() }
        content.addView(ui.heading("Show"))
        content.addView(showText)
        content.addView(ui.row(ui.button("+ Add recordings") { addRecordings() }, ui.button("Line them up again") { change { ShowPlan.lineUp(song) } }))
        content.addView(ui.knobs(crossfadeKnob.view, dipKnob.view, backUpKnob.view))
        content.addView(ui.text("Crossfade: how long one recording blends into the next. Music dips: how far the music goes down while you talk. " +
            "Back up: how long the music takes to come back after you stop. Double tap a knob for the suggested value. " +
            "Dips and back up are heard while it plays; a new crossfade lines the recordings up again.", 12f, 0.6f))
        content.addView(recordLinkButton)
        content.addView(linkText)
        content.addView(ui.text("Put the cursor where you want to start talking, wear headphones (so the mic doesn't hear the music), then tap Record a link. " +
            "The show plays from the cursor while you talk; tap Stop when you're done. It goes on the Voice track.", 12f, 0.6f))
        content.addView(ui.row(ui.button("Measure the delay") { withMic { measureDelay() } }))
        content.addView(delayText)
        content.addView(takesText)
        content.addView(nextTakeButton)
        content.addView(ui.text("Record a link again over the same spot to make a new take: the old one is kept (greyed out on the timeline). " +
            "Tap a link on the Voice track, then Use the next take to go through its takes.", 12f, 0.6f))
        content.addView(ui.button("Publish to Mixcloud…") {
            stopPlaying()
            flushSave()
            intent.getStringExtra(EXTRA_FOLDER)?.let { ShowPublishActivity.open(this, it) }
        })
        content.addView(ui.text("The tracklist, a check against Mixcloud's rules, an MP3 at streaming loudness, and the upload.", 12f, 0.6f))
        if (sh.crossfadeSec < 0) sh.crossfadeSec = ShowSettings.CROSSFADE
    }

    private fun showShow() {
        val sh = song.show ?: return
        if (!::showText.isInitialized) return
        val music = ShowPlan.musicTrack(song)?.clips.orEmpty()
        val voice = ShowPlan.voiceTrack(song)?.clips.orEmpty()
        val ms = (song.beats * 60_000 / song.bpm).toLong()
        showText.text = if (music.isEmpty()) "No music yet: tap + Add recordings to pick some from the Recorder." else
            "${music.size} recording" + (if (music.size == 1) "" else "s") + " end to end · ${Tracklist.time(ms)} · " +
                "${voice.count { !it.off }} link" + (if (voice.count { !it.off } == 1) "" else "s")
        crossfadeKnob.show("${sh.crossfadeSec.roundToInt()} s")
        dipKnob.show(if (sh.dipDb < 0.5) "no dip" else "${sh.dipDb.roundToInt()} dB down")
        backUpKnob.show("%.1f s".format(sh.backUpSec))
        val d = delayMs()
        delayText.text = if (d == null) "Recording delay: not measured yet. Measure it once (with headphones on) so your voice lines up with the music." else
            "Recording delay: ${d.roundToInt()} ms (measured). Links are moved by that much to line up."
        val c = clip()
        val takes = if (c != null && track() === ShowPlan.voiceTrack(song)) ShowPlan.takes(song, c) else emptyList()
        takesText.text = when {
            takes.size > 1 -> "This link has ${takes.size} takes: playing take ${takes.indexOfFirst { !it.off } + 1}."
            takes.size == 1 -> "This link has one take."
            else -> "Tap a link on the Voice track to see its takes."
        }
        nextTakeButton.isEnabled = takes.size > 1
        if (live == null) {
            recordLinkButton.text = "● Record a link"
            Ui.RED.let { (recordLinkButton.background as? android.graphics.drawable.GradientDrawable)?.setColor(it) }
        }
    }

    private fun delayMs(): Double? = getSharedPreferences(PREFS, MODE_PRIVATE).getFloat(KEY_DELAY, Float.NaN).toDouble().takeIf { !it.isNaN() }

    private fun addRecordings() {
        if (busy) return
        busy = true
        statusText.text = "Reading your recordings…"
        thread(name = "show-sources") {
            val list = runCatching { store.showSources() }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                statusText.text = ""
                list.onFailure { toast("Couldn't read the recordings: ${it.message}") }.onSuccess { sources ->
                    if (sources.isEmpty()) return@onSuccess toast("No recordings yet: make some in the Recorder.")
                    val labels = sources.map { (if (it.whole) "" else "    ") + it.label + "\n" + (if (it.whole) "" else "    ") + it.detail }.toTypedArray()
                    val picked = BooleanArray(sources.size)
                    AlertDialog.Builder(this).setTitle("Tick what goes in the show")
                        .setMultiChoiceItems(labels, picked) { _, i, on -> picked[i] = on }
                        .setPositiveButton("Add") { _, _ ->
                            val parts = sources.filterIndexed { i, _ -> picked[i] }.map { it.part }
                            if (parts.isNotEmpty()) addParts(parts)
                        }.setNegativeButton("Cancel", null).show()
                }
            }
        }
    }

    private fun addParts(parts: List<ShowPlan.Part>) {
        val current = item ?: return
        thread(name = "show-readers") {
            val probe = Song().apply { tracks += Track("x", clips = parts.map { Clip(it.file, it.name, it.sampleRate, it.frames, 0.0) }.toMutableList()) }
            runCatching { store.readers(current, probe, readers) }
            runOnUiThread {
                change { ShowPlan.add(song, parts) }
                statusText.text = "Added ${parts.size}: they play one after another, in the order you ticked them."
                timeline.fitAll()
            }
        }
    }

    private fun nextTake() {
        val c = clip() ?: return
        change {
            val on = ShowPlan.nextTake(song, c)
            ShowPlan.voiceTrack(song)?.let { v -> pickedClip = v.clips.indexOf(on) }
        }
    }

    /** Plays the show from the cursor (without the voice track) and records the mic onto a new take. */
    private fun recordLink() {
        val current = item ?: return
        if (live != null) return
        if (ShowPlan.voiceTrack(song) == null) return toast("This show has no Voice track.")
        stopPlaying()
        flushSave()
        val copy = song.copy()
        ShowPlan.voiceTrack(copy)?.mute = true
        val render = SongRender(copy) { f, a, n -> readers[f]?.read(a, n) ?: FloatArray(n * 2) }
        val from = (cursor * song.framesPerBeat).roundToLong().coerceAtLeast(0)
        // Talking over the end of the show is fine: it keeps going for up to 10 minutes of silence.
        val length = maxOf(render.length, from) + Song.RATE * 600L
        try {
            val file = store.newVoiceFile(current, song)
            val pfd = store.openForWriting(file)
            val wav = app.crate.core.storage.GrowingWav(java.io.FileOutputStream(pfd.fileDescriptor).channel, Song.RATE, 1)
            liveFile = file; livePfd = pfd; liveWav = wav
            val take = LiveTake(this, { a, n -> if (a >= render.length) FloatArray(n * 2) else render.render(a, n) }, from, length) { buf, n ->
                runCatching { wav.write(buf, n) }
            }
            live = take
            take.start { main.post { if (live === take) stopLink() } }
        } catch (e: Throwable) {
            Log.e(SongStore.TAG, "Couldn't start recording", e)
            closeLive()
            return toast("Couldn't start recording: ${e.message}")
        }
        recordLinkButton.text = "■ Stop"
        (recordLinkButton.background as? android.graphics.drawable.GradientDrawable)?.setColor(Ui.GREY)
        main.post(liveTick)
    }

    private val liveTick = object : Runnable {
        override fun run() {
            val t = live ?: return
            val pos = t.position
            timeline.playhead = pos / song.framesPerBeat
            val level = (t.micLevel * 10).toInt().coerceIn(0, 10)
            if (liveDelayTest == null) linkText.text = "Recording: ${Tracklist.time(t.micFrames * 1000 / Song.RATE)} · show at ${Tracklist.time(pos * 1000 / Song.RATE)}\nMic " + "▮".repeat(level) + "▯".repeat(10 - level)
            main.postDelayed(this, 50)
        }
    }

    private fun closeLive() {
        runCatching { liveWav?.close() }
        runCatching { livePfd?.close() }
        liveWav = null; livePfd = null
    }

    private fun stopLink() {
        val t = live ?: return
        val current = item ?: return
        t.stop()
        live = null
        main.removeCallbacks(liveTick)
        timeline.playhead = -1.0
        closeLive()
        val file = liveFile
        liveFile = null
        val frames = t.micFrames
        val offset = t.offset
        if (file == null || frames < Song.RATE / 2) {
            file?.delete()
            linkText.text = "Too short to keep (under half a second)."
            showShow(); return
        }
        if (offset == null) Log.w(SongStore.TAG, "No timing measured: placing the take at the cursor")
        // Where it goes: the timing the phone measured, less the delay measured with the clicks.
        val d = ((delayMs() ?: 0.0) * Song.RATE / 1000).roundToLong()
        val placeAt = (offset ?: (cursor * song.framesPerBeat).roundToLong()) - d
        val start = maxOf(0L, -placeAt)
        val name = "Link ${(ShowPlan.voiceTrack(song)?.clips?.size ?: 0) + 1}"
        val clip = Clip(file.name ?: "", name, Song.RATE, frames - start, 0.0, at = maxOf(0L, placeAt) / song.framesPerBeat,
            follow = false, from = "voice", startFrame = start)
        thread(name = "show-take") {
            runCatching { store.readers(current, Song().apply { tracks += Track("x", clips = mutableListOf(clip)) }, readers) }
            runOnUiThread {
                change {
                    ShowPlan.addTake(song, clip)
                    val v = ShowPlan.voiceTrack(song)
                    pickedTrack = song.tracks.indexOf(v)
                    pickedClip = v?.clips?.indexOf(clip) ?: -1
                }
                linkText.text = "Kept: ${Tracklist.time(clip.frames * 1000 / Song.RATE)} on the Voice track." +
                    (if (t.error != null) " (It stopped early: ${t.error}.)" else "") +
                    (if (delayMs() == null) " Measure the delay once so links line up exactly." else "")
                flushSave()
            }
        }
    }

    /** Plays 8 clicks a second apart while recording; you say "ta" along with each. */
    private fun measureDelay() {
        if (live != null) return
        stopPlaying()
        val rate = Song.RATE
        val clicks = TaDelay.clickFrames(rate)
        val length = clicks.last() + rate
        val mic = FloatArray(length.toInt() + rate * 2)
        liveDelayTest = mic; liveDelayFill = 0
        val take = try {
            LiveTake(this, { a, n -> TaDelay.clickSound(rate, clicks, a, n) }, 0, length) { buf, n ->
                val room = minOf(n, mic.size - liveDelayFill)
                if (room > 0) { System.arraycopy(buf, 0, mic, liveDelayFill, room); liveDelayFill += room }
            }
        } catch (e: Throwable) { liveDelayTest = null; return toast("Couldn't start: ${e.message}") }
        live = take
        delayText.text = "Say \"ta\" along with each click (8 clicks, a second apart)…"
        runCatching { take.start { main.post { finishDelay(take, clicks) } } }.onFailure { e ->
            live = null; liveDelayTest = null; toast("Couldn't start: ${e.message}")
        }
    }

    private fun finishDelay(take: LiveTake, clicks: List<Long>) {
        if (live !== take) return
        take.stop()
        live = null
        val mic = liveDelayTest ?: return
        liveDelayTest = null
        val offset = take.offset
        if (offset == null) { delayText.text = "Couldn't time the mic against the clicks: try again."; return }
        val res = TaDelay.measure(mic.copyOf(liveDelayFill), Song.RATE, clicks.map { it - offset })
        if (!res.ok || res.delayMs !in -100.0..600.0) {
            delayText.text = "Heard ${res.heard} of ${res.of} \"ta\"s" + (if (res.heard >= 5) ", but they were spread out" else "") +
                ": try again, saying \"ta\" clearly on each click, close to the phone."
            return
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putFloat(KEY_DELAY, res.delayMs.toFloat()).apply()
        showShow()
        delayText.text = delayText.text.toString() + " Heard ${res.heard} of ${res.of}."
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    /** A copy of these settings with [block] applied (a tune's sound is replaced, never changed in place). */
    private fun PadSettings.changed(block: (PadSettings) -> Unit): PadSettings = PadSettings().also { it.copyFrom(this); block(it) }

    companion object {
        private const val EXTRA_FOLDER = "folder"
        private const val PREFS = "studio"
        /** The recording delay measured with the clicks, in ms (the same phone and headphones each time). */
        private const val KEY_DELAY = "showDelayMs"
        /** The last save started for each song folder, so opening it again waits for it. */
        private val pendingSaves = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.Future<*>>()

        /** Waits (up to 10 s) for a save of this song that's still going, so a screen opening it reads the latest. */
        internal fun waitForSave(folder: String) { runCatching { pendingSaves[folder]?.get(10, TimeUnit.SECONDS) } }
        /** How long new notes are, in squares (16th notes): a quarter beat up to a whole bar. */
        private val NOTE_LENGTHS = listOf(1, 2, 4, 8, 16)

        fun open(context: Context, folder: String) =
            context.startActivity(Intent(context, SongActivity::class.java).putExtra(EXTRA_FOLDER, folder))
    }
}
