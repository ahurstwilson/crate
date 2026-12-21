package app.crate.feature.sampler

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.OrientationEventListener
import android.view.WindowManager
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.crate.core.audio.AudioDevices
import app.crate.core.audio.AudioEngine
import app.crate.core.bugreport.CrateActivity
import app.crate.core.push.Push2
import app.crate.feature.records.Analysis
import app.crate.feature.records.RecordsRepo
import app.crate.feature.recorder.RecorderService
import app.crate.feature.recorder.Tracklist
import app.crate.core.ui.Ui
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * One kit: the waveform with its cuts, ways to cut it (hits, equal parts, beat, by hand), 16 pads
 * per bank (all 64 on Push 2), and the selected pad's settings. Saves itself a moment after each change.
 */
class KitActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val store by lazy { KitStore(this) }
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "kit-save") }
    private val work = Executors.newSingleThreadExecutor { Thread(it, "kit-work") }

    @Volatile private var item: KitStore.Item? = null
    private var kit = Kit()
    private var stereo = FloatArray(0)
    private var mono = FloatArray(0)
    private var bank = 0
    private var selectedPad = 0
    private var undoState: Snapshot? = null

    private lateinit var nameText: TextView
    private lateinit var infoText: TextView
    private lateinit var soundText: TextView
    private lateinit var wave: WaveView
    private lateinit var undoButton: Button
    private val cutByButtons = LinkedHashMap<String, Button>()
    private lateinit var cutBox: LinearLayout
    private val bankButtons = ArrayList<Button>()
    private lateinit var pads: PadGridView
    private lateinit var padHeading: TextView
    private val sliders = ArrayList<Slider>()
    /** Synth pads only: Tone and Character. */
    private val synthSliders = ArrayList<Slider>()
    private val soundButtons = ArrayList<Button>()
    private lateinit var synthBox: LinearLayout
    private val modeButtons = ArrayList<Button>()
    private val chokeButtons = ArrayList<Button>()
    private lateinit var reverseButton: Button
    private lateinit var pushText: TextView
    private lateinit var exportText: TextView
    private lateinit var content: LinearLayout
    private lateinit var root: View

    // ---------------------------------------------------------------- the wave, big or small

    /** The wave and its buttons: the only part shown when the phone is sideways (big wave). */
    private lateinit var waveBox: LinearLayout
    private lateinit var controls: LinearLayout
    private lateinit var trimRow: LinearLayout
    private lateinit var bigButton: Button
    private lateinit var positionText: TextView
    private val helpTexts = ArrayList<View>()
    private var bigWave = false
    /** What big-wave mode hid, to show again after. */
    private val hiddenForBig = ArrayList<View>()
    private var uprightWatch: OrientationEventListener? = null
    private val backFromBig = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = leaveBig(byButton = true)
    }
    private lateinit var chokeBox: LinearLayout
    private lateinit var moreButton: Button

    // ---------------------------------------------------------------- note mode

    /** Pads (each pad its own slice) or Notes (the selected pad's slice played up and down, in key). */
    @Volatile private var noteMode = false
    @Volatile private var octave = 0
    @Volatile private var chords = false
    /** Which chord shape the pads play when Chords is on ([Notes.SHAPES]). */
    @Volatile private var chordShape = 0
    /** The key found in each slice (start to end), or -1: worked out once, in the background. */
    private val sliceKeys = HashMap<LongRange, Int>()
    @Volatile private var wholeKey: Int? = null
    private var keyJob = 0
    private lateinit var bankRow: LinearLayout
    private lateinit var notesBox: LinearLayout
    private lateinit var notesText: TextView
    private lateinit var chordsButton: Button
    private lateinit var octaveText: TextView
    private lateinit var piano: PianoView
    /** Piano keys sounding, by note cell (Push or screen); read on the main thread. */
    private val pianoHeld = java.util.concurrent.ConcurrentHashMap<Int, Set<Int>>()
    private val playModeButtons = ArrayList<Button>()
    /** Push cells being held in note mode, for their lights. */
    private val pushHeld = HashSet<Int>()

    // ---------------------------------------------------------------- sound and Push

    private var soundOn = false
    private var soundStarting = false
    private var visible = false
    private var push: Push2? = null
    private var pushConnected = false
    /** The phone was locked while playing from Push 2, so the sound and Push 2 carry on. */
    private var locked = false
    private var watchingDevices = false
    /** The Push 2 line's text, kept so it survives the screen being built after Push connects. */
    private var pushState = "Looking for Push 2…"
    private var lastStatusCheck = 0L

    private val deviceWatch = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = restartSound()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = restartSound()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (::pads.isInitialized && stereo.isNotEmpty()) {
                val s = AudioEngine.Sampler.status()
                pads.playing = s.playing
                wave.playhead = if (s.lastPad >= 0 && s.isPlaying(s.lastPad)) s.lastFrame else -1
                val now = SystemClock.uptimeMillis()
                if (soundOn && now - lastStatusCheck > 1000) {
                    lastStatusCheck = now
                    if (AudioEngine.status().disconnected) { soundOn = false; startSound() }
                }
            }
            main.postDelayed(this, 40)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nameText = ui.title("…").apply { setOnClickListener { rename() } }
        infoText = ui.text("Opening…", 13f, 0.7f)
        content = ui.sections().apply { visibility = View.GONE }
        root = ui.page(nameText, infoText, content)
        setContentView(root)
        root.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) fitWave()
        }
        onBackPressedDispatcher.addCallback(this, backFromBig)
        load()
    }

    override fun onStart() {
        super.onStart()
        visible = true
        locked = false
        if (!watchingDevices) {
            getSystemService(AudioManager::class.java).registerAudioDeviceCallback(deviceWatch, main)
            watchingDevices = true
        }
        if (stereo.isNotEmpty()) { ensureLoadedInEngine(); startSound() }
        startPush()
        main.post(tick)
    }

    override fun onStop() {
        uprightWatch?.disable()
        uprightWatch = null
        visible = false
        main.removeCallbacks(tick)
        flushSave()
        // Phone locked while playing from Push 2: keep the sound and Push 2 going (PushService
        // keeps Crate awake). Leaving the kit or going to another screen stops them as before.
        val screenOff = !getSystemService(PowerManager::class.java).isInteractive
        if (screenOff && pushConnected && soundOn && !isFinishing && !isChangingConfigurations) {
            locked = true
            Log.i(KitStore.TAG, "Phone locked: kit keeps playing from Push 2")
        } else stopAll()
        super.onStop()
    }

    /** Stops the sound and lets go of Push 2. */
    private fun stopAll() {
        locked = false
        if (watchingDevices) {
            getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(deviceWatch)
            watchingDevices = false
        }
        stopSound()
        push?.stop()
        push = null
        pushConnected = false
        PushService.stop(this)
    }

    override fun onDestroy() {
        stopAll()
        io.shutdown()
        work.shutdown()
        super.onDestroy()
    }

    private fun load() {
        val folder = intent.getStringExtra(EXTRA_FOLDER) ?: return finish()
        thread(name = "kit-open") {
            val result = runCatching {
                val it = store.open(folder) ?: error("Couldn't find that kit")
                val sound = store.loadSound(it)
                val m = Slicer.mono(sound)
                if (it.kit.cuts.isEmpty()) {
                    // A new kit: leave off silence at either end, then cut on the hits.
                    val sound = Slicer.sound(m, Kit.RATE)
                    it.kit.trimStart = sound.first
                    it.kit.trimEnd = sound.last + 1
                    val sub = m.copyOfRange(sound.first.toInt(), (sound.last + 1).toInt())
                    it.kit.cuts.addAll(Slicer.hits(sub, Kit.RATE, it.kit.sensitivity).map { c -> c + sound.first })
                }
                Triple(it, sound, m)
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { (it, sound, m) ->
                    item = it
                    kit = it.kit
                    stereo = sound
                    mono = m
                    build()
                    // Push 2 may have connected while the kit was loading: light it for this kit.
                    if (pushConnected) { lightAll(); PushService.start(this, item?.name) } // the kit's name in the notification
                    ensureLoadedInEngine()
                    if (visible) startSound()
                    scheduleSave()
                }.onFailure {
                    Log.e(KitStore.TAG, "Couldn't open kit", it)
                    infoText.text = "Couldn't open this kit: ${it.message}"
                }
            }
        }
    }

    /** Only one kit's sound is in the engine at a time: load this one's if another was opened since. */
    private fun ensureLoadedInEngine() {
        val id = item?.project?.id ?: return
        if (loadedKit != id) {
            val s = stereo
            loadedKit = id
            work.execute { AudioEngine.Sampler.load(s, s.size / 2) }
        }
        sendSlices()
        for (p in 0 until Kit.PADS) AudioEngine.Sampler.pad(p, kit.pads[p].toParams())
    }

    private fun startSound() {
        if (soundOn || soundStarting || !(visible || locked)) return
        if (RecorderService.live != null) {
            soundText.text = "The Recorder is recording, so the Sampler is silent until it stops (they share the sound)."
            return
        }
        soundStarting = true
        val out = AudioDevices.pick(this).output
        thread(name = "kit-sound") {
            val error = AudioEngine.startStreams(0, out?.id ?: 0, withInput = false)
            runOnUiThread {
                soundStarting = false
                if (error == null) {
                    soundOn = true
                    soundText.text = "Playing through: " + (out?.productName ?: "the phone (speaker or headphones)")
                    if (!visible && !locked) stopSound()
                } else soundText.text = "Couldn't start the sound: $error"
            }
        }
    }

    private fun stopSound() {
        if (!soundOn) return
        soundOn = false
        if (RecorderService.live == null) thread { AudioEngine.stopStreams() }
    }

    private fun restartSound() {
        if (!(visible || locked) || stereo.isEmpty()) return
        if (soundOn) { soundOn = false; thread { AudioEngine.stopStreams(); runOnUiThread { startSound() } } } else startSound()
    }

    private val knobTotals = FloatArray(8)

    private fun startPush() {
        if (push != null) return
        push = Push2(this, object : Push2.Listener {
            override fun onPadDown(row: Int, col: Int, velocity: Int, timeNanos: Long) {
                if (noteMode) {
                    val cell = row * 8 + col
                    noteOn(cell, Notes.degree(row, col, PUSH_ROW_STEP, octave), timeNanos, velocity / 127f, fromPush = true)
                    push?.setPad(row, col, Push2.Colour.GREEN)
                    main.post { pushHeld.add(cell) }
                    return
                }
                val pad = PushLayout.pad(row, col)
                AudioEngine.Sampler.hit(pad, timeNanos, velocity / 127f, fromPush = true)
                push?.setPad(row, col, Push2.Colour.WHITE)
                main.post { select(pad, fromPush = true) }
            }

            override fun onPadUp(row: Int, col: Int) {
                if (noteMode) {
                    val cell = row * 8 + col
                    noteOff(cell)
                    main.post { pushHeld.remove(cell); lightNote(row, col) }
                    return
                }
                val pad = PushLayout.pad(row, col)
                AudioEngine.Sampler.release(pad)
                main.post { lightPad(pad) }
            }

            override fun onKnob(index: Int, delta: Int) {
                main.post { knob(index, delta) }
            }

            override fun onButton(cc: Int, pressed: Boolean) {
                if (!pressed) return
                main.post {
                    when (cc) {
                        Push2.Button.NOTE -> setNoteMode(!noteMode)
                        Push2.Button.SESSION -> setNoteMode(false)
                        Push2.Button.OCTAVE_DOWN -> setOctave(octave - 1)
                        Push2.Button.OCTAVE_UP -> setOctave(octave + 1)
                        Push2.Button.SCALE -> setChords(!chords)
                    }
                }
            }

            override fun onState(text: String, connected: Boolean) {
                main.post {
                    pushConnected = connected
                    pushState = if (connected && text.startsWith("Push 2 connected"))
                        "Push 2 connected: its 64 pads are all four banks (A bottom left, B bottom right, C top left, D top right). " +
                            "The first six knobs above the screen match the knobs on this screen: pitch, volume, pan, filter, attack, release of the last pad played; " +
                            "knobs 7 and 8: a synth pad's tone and character.\n" +
                            "Note button: switch between pads and notes. Octave up/down: higher or lower notes. Scale button: chords on or off."
                    else text
                    if (::pushText.isInitialized) pushText.text = pushState
                    // While Push 2 is in use, keep the screen from locking by itself.
                    if (connected) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    // Lets the kit keep playing if the phone is locked (started now, while the screen is on).
                    if (connected) PushService.start(this@KitActivity, item?.name) else PushService.stop(this@KitActivity)
                    if (!connected && locked) stopAll() // unplugged while locked
                    if (connected) lightAll()
                }
            }
        }).also { it.start() }
    }

    private fun pushColour(pad: Int): Int = when (pad / Kit.BANK) {
        0 -> Push2.Colour.BLUE
        1 -> Push2.Colour.GREEN
        2 -> Push2.Colour.RED
        else -> Push2.Colour.GREY
    }

    private fun lightPad(pad: Int) {
        if (!pushConnected) return
        val (r, c) = PushLayout.cell(pad)
        push?.setPad(r, c, if (pad < kit.slices().size || kit.pads[pad].isSynth) pushColour(pad) else Push2.Colour.OFF)
    }

    private fun lightAll() {
        if (!pushConnected) return
        if (noteMode) for (r in 0 until 8) for (c in 0 until 8) lightNote(r, c)
        else for (p in 0 until Kit.PADS) lightPad(p)
        lightButtons()
    }

    /** Note mode on Push: home notes blue, the rest grey, held ones green. */
    private fun lightNote(row: Int, col: Int) {
        if (!pushConnected || !noteMode) return
        val colour = when {
            (row * 8 + col) in pushHeld -> Push2.Colour.GREEN
            Notes.isRoot(Notes.degree(row, col, PUSH_ROW_STEP, octave)) -> Push2.Colour.BLUE
            else -> Push2.Colour.DARK_GREY
        }
        push?.setPad(row, col, colour)
    }

    private fun lightButtons() {
        val p = push ?: return
        p.setButton(Push2.Button.NOTE, if (noteMode) Push2.Button.LIT else Push2.Button.DIM)
        p.setButton(Push2.Button.SESSION, if (noteMode) Push2.Button.DIM else Push2.Button.LIT)
        p.setButton(Push2.Button.SCALE, if (chords) Push2.Button.LIT else Push2.Button.DIM)
        p.setButton(Push2.Button.OCTAVE_DOWN, if (noteMode && octave > -MAX_OCTAVE) Push2.Button.LIT else 0)
        p.setButton(Push2.Button.OCTAVE_UP, if (noteMode && octave < MAX_OCTAVE) Push2.Button.LIT else 0)
    }

    // ---------------------------------------------------------------- notes

    /**
     * Starts a note (or a chord) on the selected pad's slice. [cell] is a Push cell (0–63) or a
     * screen cell (64–79); each has three note ids, for the three notes of a chord.
     */
    private fun noteOn(cell: Int, degree: Int, timeNanos: Long, velocity: Float, fromPush: Boolean) {
        val pad = selectedPad
        if (pad >= sliceCount && !kit.pads[pad].isSynth) return
        val key = sliceKey
        val target = kit.matchKey
        val steps = if (chords) Notes.chord(degree, chordShape) else intArrayOf(degree)
        steps.forEachIndexed { i, d ->
            val semis = Notes.pitch(d, key, target).coerceIn(-48, 48)
            AudioEngine.Sampler.note(cell * Notes.MAX_CHORD + i, pad, semis.toFloat(), timeNanos, velocity, fromPush)
        }
        // The piano lights the notes as heard (the home note plus each note's place in the note set).
        val home = homeHeard
        if (home >= 0) {
            val minor = Notes.minor(key, target)
            pianoHeld[cell] = steps.map { PianoView.keyFor(home, Notes.semitones(it, minor)) }.toSet()
            main.post { showPlaying() }
        }
        if (!fromPush && !soundOn) main.post { startSound() }
    }

    private fun noteOff(cell: Int) {
        for (i in 0 until Notes.MAX_CHORD) AudioEngine.Sampler.noteOff(cell * Notes.MAX_CHORD + i)
        if (pianoHeld.remove(cell) != null) main.post { showPlaying() }
    }

    private fun showPlaying() {
        if (::piano.isInitialized) piano.playing = pianoHeld.values.flatten().toSet()
    }

    /** The home note as heard (0 = C): the notes' home plus the pad's own Pitch; −1 if not known. Kept up to date by [showNotes]. */
    @Volatile private var homeHeard = -1

    /** The piano's key was tapped: make it the home note (the note set stays bright or dark). */
    private fun pickHome(note: Int) {
        if (sliceKey < 0) {
            return toast("Crate couldn't hear which note this slice plays, so it can't move it to a key you pick. Use the pad's Pitch by ear.")
        }
        val padPitch = kit.pads[selectedPad].pitch.roundToInt()
        val minor = Notes.minor(sliceKey, kit.matchKey)
        kit.matchKey = Notes.keyOf(note - padPitch, minor)
        kit.matchName = ""
        kit.homePicked = true
        showNotes()
        scheduleSave()
        // Play the new home note, so it's heard.
        noteOn(PREVIEW_CELL, octave * 7, 0L, 1f, fromPush = false)
        main.postDelayed({ noteOff(PREVIEW_CELL) }, 450)
    }

    // Read by the Push thread: kept up to date on the main thread.
    @Volatile private var sliceCount = 0
    @Volatile private var sliceKey = -1

    private fun setNoteMode(on: Boolean) {
        if (on == noteMode) return
        AudioEngine.Sampler.stopAll()
        pushHeld.clear()
        noteMode = on
        showNoteMode()
        lightAll()
    }

    private fun setOctave(o: Int) {
        octave = o.coerceIn(-MAX_OCTAVE, MAX_OCTAVE)
        showNotes()
        lightAll()
    }

    private fun setChords(on: Boolean) {
        chords = on
        showNotes()
        lightButtons()
    }

    /** The Chords button: off, then each chord shape in turn, then off again. */
    private fun nextChord() {
        if (!chords) { chordShape = 0; setChords(true) }
        else if (chordShape + 1 < Notes.SHAPES.size) { chordShape++; setChords(true) }
        else setChords(false)
    }

    private fun showNoteMode() {
        playModeButtons.forEachIndexed { i, b -> mark(b, (i == 1) == noteMode) }
        bankRow.visibility = if (noteMode) View.GONE else View.VISIBLE
        notesBox.visibility = if (noteMode) View.VISIBLE else View.GONE
        pads.notes = if (noteMode) BooleanArray(Kit.BANK) { Notes.isRoot(Notes.degree(it / 4, it % 4, SCREEN_ROW_STEP, octave)) } else null
        if (noteMode) findKey() else showBank(bank)
    }

    /** Works out the selected slice's key in the background (or the whole sound's, if the slice is unclear). */
    private fun findKey() {
        // A synth sound's home note is a C, as it plays with pitch at 0: C major in Records' numbering.
        if (kit.pads[selectedPad].isSynth) { sliceKey = 0; return showNotes() }
        val slice = kit.slices().getOrNull(selectedPad) ?: return showNotes()
        sliceKeys[slice]?.let { sliceKey = it; return showNotes() }
        val job = ++keyJob
        notesText.text = "Listening to pad ${Kit.padName(selectedPad)} to find what it works with…"
        val m = mono
        val a = kit.trimStart.toInt()
        val b = kit.soundEnd.toInt()
        work.execute {
            val part = m.copyOfRange(slice.first.toInt(), minOf(m.size, (slice.last + 1).toInt()))
            val (k, sure) = if (part.size >= Kit.RATE / 4) Analysis.key(part, Kit.RATE) else -1 to 0.0
            val found = if (k >= 0 && sure >= KEY_SURE) k else wholeKey ?: run {
                val (wk, ws) = Analysis.key(m.copyOfRange(a, minOf(b, a + 60 * Kit.RATE)), Kit.RATE)
                (if (wk >= 0 && ws >= KEY_SURE) wk else -1).also { wholeKey = it }
            }
            main.post {
                if (isDestroyed) return@post
                sliceKeys[slice] = found
                if (job == keyJob) { sliceKey = found; showNotes() }
            }
        }
    }

    private fun showNotes() {
        if (!::notesText.isInitialized || !::piano.isInitialized) return
        pads.notes = if (noteMode) BooleanArray(Kit.BANK) { Notes.isRoot(Notes.degree(it / 4, it % 4, SCREEN_ROW_STEP, octave)) } else null
        mark(chordsButton, chords)
        chordsButton.text = if (chords) "Chords: ${Notes.shapeName(chordShape)}" else "Chords: off"
        val h = Notes.home(sliceKey, kit.matchKey)
        homeHeard = if (h < 0) -1 else Math.floorMod(h + kit.pads[selectedPad].pitch.roundToInt(), 12)
        piano.home = homeHeard
        piano.minor = Notes.minor(sliceKey, kit.matchKey)
        octaveText.text = when {
            octave == 0 -> "Octave: as recorded"
            octave > 0 -> "Octave: +$octave (higher)"
            else -> "Octave: $octave (lower)"
        }
        val pad = Kit.padName(selectedPad)
        val following = when {
            kit.matchKey >= 0 && kit.homePicked -> "Home note picked on the piano: every pad works with the others."
            kit.matchKey >= 0 -> "Following ${kit.matchName.ifBlank { "a record" }}: every pad works with that record."
            kit.pads[selectedPad].isSynth -> "A synth pad: every pad works with the others, and the blue ones are its home note."
            sliceKey >= 0 -> "Following the slice's own key: every pad works with the others."
            else -> "No clear key in this slice, so the notes follow a major scale from the slice as recorded. They may clash."
        }
        notesText.text = "The pads play pad $pad's sound as notes, low at the bottom left. Blue pads are the home note.\n$following" +
            (if (chords) "\nChords: each pad plays ${chordLine(chordShape)}" else "") +
            if (homeHeard < 0 && noteMode && sliceKey < 0) "\nThe piano can't show this slice's notes: Crate couldn't hear which note it plays." else ""
    }

    private fun chordLine(shape: Int) = when (shape) {
        1 -> "four notes that work together."
        2 -> "three notes that work together, spread wide (open)."
        3 -> "two notes that work together."
        else -> "three notes that work together."
    }

    /** Pick a record from Records (one whose key is known) for the notes to follow. */
    private fun matchRecord() {
        RecordsRepo.load(this) {
            if (isDestroyed) return@load
            val tracks = RecordsRepo.collection?.allTracks()?.filter { it.second.key >= 0 }.orEmpty()
            if (tracks.isEmpty()) {
                return@load toast(RecordsRepo.loadError?.let { "Couldn't open Records: $it" }
                    ?: "No tracks with a known key yet. In Records, open a track and use Listen.")
            }
            val names = tracks.map { (r, t) -> "${t.artist.ifBlank { r.artist }} – ${t.title}" + if (t.position.isNotBlank()) " (${t.position})" else "" }
            val shown = ArrayList(names.indices.toList())
            val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, ArrayList(names))
            val search = EditText(this).apply { hint = "Search artist or title"; inputType = InputType.TYPE_CLASS_TEXT }
            val list = ListView(this).apply {
                this.adapter = adapter
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(360))
            }
            val box = ui.column(search, list)
            val dialog = AlertDialog.Builder(this).setTitle("Notes follow which record?").setView(box)
                .setNeutralButton("Off (the slice's own)") { _, _ -> setMatch(-1, "") }
                .setNegativeButton("Cancel", null).show()
            search.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: android.text.Editable?) {
                    val q = e.toString().trim().lowercase()
                    shown.clear()
                    names.forEachIndexed { i, n -> if (q.isEmpty() || n.lowercase().contains(q)) shown.add(i) }
                    adapter.clear()
                    adapter.addAll(shown.map { names[it] })
                }
            })
            list.setOnItemClickListener { _, _, pos, _ ->
                val i = shown.getOrNull(pos) ?: return@setOnItemClickListener
                setMatch(tracks[i].second.key, names[i])
                dialog.dismiss()
            }
        }
    }

    private fun setMatch(key: Int, name: String) {
        kit.matchKey = key
        kit.matchName = name
        kit.homePicked = false
        showNotes()
        scheduleSave()
    }

    /** Push 2's knobs, in the same order as the screen's: 1 pitch, 2 volume, 3 pan, 4 filter, 5 attack, 6 release, for the selected pad. */
    private fun knob(index: Int, delta: Int) {
        if (index in 6..7) {
            // Knobs 7 and 8: a synth pad's tone and character.
            if (!kit.pads[selectedPad].isSynth || synthSliders.size < 2) return
            knobTotals[index] += delta.toFloat()
            val whole = knobTotals[index].toInt()
            if (whole == 0) return
            knobTotals[index] -= whole
            synthSliders[index - 6].nudge(whole)
            return
        }
        if (index !in 0..5 || sliders.size < 6) return
        // Knobs send many small steps per turn: gather them so a turn feels right.
        val stepsPerUnit = floatArrayOf(8f, 1f, 1f, 1f, 1f, 1f)
        knobTotals[index] += delta / stepsPerUnit[index]
        val whole = knobTotals[index].toInt()
        if (whole == 0) return
        knobTotals[index] -= whole
        sliders[index].nudge(whole)
    }

    // ---------------------------------------------------------------- screen

    private fun build() {
        nameText.text = item?.name
        soundText = ui.text("", 13f, 0.7f)
        wave = WaveView(this).apply {
            setSound(mono)
            listener = object : WaveView.Listener {
                override fun onTap(frame: Long) {
                    val i = sliceAt(frame)
                    if (i < 0) return
                    select(i)
                    preview(i)
                }
                override fun onLongPress(frame: Long) = addCut(frame)
                override fun onCutMoved(index: Int, frame: Long) = moveCut(index, frame)
                override fun onEndMoved(index: Int, frame: Long) = moveEnd(index, frame)
            }
        }
        wave.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(SMALL_WAVE_DP))
        undoButton = ui.button("Undo") { undo() }.apply { isEnabled = false }
        bigButton = ui.button("Big wave") { if (bigWave) leaveBig(byButton = true) else { requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; enterBig() } }
        positionText = ui.text("", 13f, 0.8f)
        trimRow = ui.row(ui.button("Trim silence") { trimSilence() }, ui.button("Untrim") { untrim() })
        controls = ui.column(
            ui.row(ui.button("− Zoom") { wave.zoomBy(0.5f) }, ui.button("+ Zoom") { wave.zoomBy(2f) }, undoButton, bigButton),
            ui.row(ui.button("◀ Start") { nudgeStart(-NUDGE_MS) }, ui.button("Start ▶") { nudgeStart(NUDGE_MS) },
                ui.button("◀ End") { nudgeEnd(-NUDGE_MS) }, ui.button("End ▶") { nudgeEnd(NUDGE_MS) }),
            trimRow,
        )
        helpTexts.clear()
        helpTexts += ui.text("Tap the wave to play that slice. Long-press to add a cut. Drag a cut's tab (top) to move where a pad starts, " +
            "or the picked pad's \"end\" tab (bottom) to move where it stops. Pinch to zoom. Grey isn't on any pad.\n" +
            "◀ ▶ Start and End nudge the picked pad by $NUDGE_MS ms and play it. Turn the phone sideways, or tap Big wave, for a bigger wave.", 12f, 0.6f)
        helpTexts += ui.text("Trim silence cuts the dead air at the start and end of the whole sound. Pad A1's start is where the sound starts, " +
            "and the last pad's end is where it ends: nudge or drag those to fine-tune.", 12f, 0.6f)
        waveBox = ui.column(wave, positionText, controls, helpTexts[0], ui.gap(4), helpTexts[1])

        cutBox = ui.column()
        val cutRow = ui.choices(*listOf(Kit.HITS to "Hits", Kit.EQUAL to "Equal", Kit.BEAT to "Beat", Kit.HAND to "By hand").map { (k, label) ->
            ui.button(label) { chooseCutBy(k) }.also { cutByButtons[k] = it }
        }.toTypedArray())

        bankRow = ui.choices(*(0..3).map { b -> ui.button("${'A' + b}") { showBank(b) }.also { bankButtons += it } }.toTypedArray())
        playModeButtons.clear()
        val playModeRow = ui.choices(
            ui.button("Pads") { setNoteMode(false) }.also { playModeButtons += it },
            ui.button("Notes") { setNoteMode(true) }.also { playModeButtons += it },
        )
        chordsButton = ui.button("Chords: off") { nextChord() }
        octaveText = ui.text("", 14f)
        notesText = ui.text("", 13f, 0.7f)
        piano = PianoView(this).apply { onKey = { pickHome(it) } }
        notesBox = ui.column(
            piano,
            ui.text(PianoView.HELP, 12f, 0.6f),
            ui.row(ui.button("− Octave") { setOctave(octave - 1) }, ui.button("+ Octave") { setOctave(octave + 1) }, chordsButton),
            ui.text("Chords: tap to go through off, 3 notes, 4 notes, Open (spread wide) and 2 notes.", 12f, 0.6f),
            octaveText,
            ui.button("Match a record…") { matchRecord() },
            notesText,
        ).apply { visibility = View.GONE }
        pads = PadGridView(this).apply {
            listener = object : PadGridView.Listener {
                override fun onPadDown(pad: Int, timeNanos: Long) {
                    if (noteMode) {
                        return noteOn(SCREEN_CELLS + pad, Notes.degree(pad / 4, pad % 4, SCREEN_ROW_STEP, octave), timeNanos, 1f, fromPush = false)
                    }
                    AudioEngine.Sampler.hit(pad, timeNanos)
                    if (!soundOn) startSound()
                    select(pad)
                }
                override fun onPadUp(pad: Int) = if (noteMode) noteOff(SCREEN_CELLS + pad) else AudioEngine.Sampler.release(pad)
            }
        }

        padHeading = ui.heading("")
        sliders.clear()
        sliders += Slider("Pitch", 48, { (it.pitch + 24).roundToInt() }, { s, v -> s.pitch = v - 24f }) {
            val v = it.pitch.roundToInt()
            if (v == 0) "as it is" else "%+d (%s)".format(v, if (v > 0) "higher, faster" else "lower, slower")
        }
        sliders += Slider("Volume", 200, { (it.volume * 100).roundToInt() }, { s, v -> s.volume = v / 100f }, home = 100) { "${(it.volume * 100).roundToInt()}%" }
        sliders += Slider("Pan", 200, { (it.pan * 100 + 100).roundToInt() }, { s, v -> s.pan = (v - 100) / 100f }) {
            val v = (it.pan * 100).roundToInt()
            when { abs(v) < 3 -> "middle"; v < 0 -> "left ${-v}%"; else -> "right $v%" }
        }
        sliders += Slider("Filter", 200, { (it.filter * 100 + 100).roundToInt() }, { s, v ->
            s.filter = ((v - 100) / 100f).let { f -> if (abs(f) < 0.03f) 0f else f }
        }) {
            val v = (it.filter * 100).roundToInt()
            when { v == 0 -> "off (middle)"; v < 0 -> "darker ${-v}%"; else -> "thinner $v%" }
        }
        sliders += Slider("Attack (fade in)", 100, { (sqrt(it.attackMs / 1000f) * 100).roundToInt() }, { s, v ->
            s.attackMs = 1000f * (v / 100f) * (v / 100f)
        }, home = 0) { if (it.attackMs < 1) "none" else "${it.attackMs.roundToInt()} ms" }
        sliders += Slider("Release (fade out)", 100, { (sqrt(it.releaseMs / 2000f) * 100).roundToInt() }, { s, v ->
            s.releaseMs = 2000f * (v / 100f) * (v / 100f)
        }, home = 0) { if (it.releaseMs < 1) "none" else "${it.releaseMs.roundToInt()} ms" }

        synthSliders.clear()
        synthSliders += Slider("Tone", 200, { (it.tone * 100 + 100).roundToInt() }, { s, v ->
            s.tone = ((v - 100) / 100f).let { t -> if (abs(t) < 0.03f) 0f else t }
        }) {
            val v = (it.tone * 100).roundToInt()
            when { v == 0 -> "as designed (middle)"; v < 0 -> "darker ${-v}%"; else -> "brighter $v%" }
        }
        synthSliders += Slider("Character", 100, { (it.character * 100).roundToInt() }, { s, v -> s.character = v / 100f }, home = 30) {
            val v = (it.character * 100).roundToInt()
            when { v < 15 -> "clean"; v < 60 -> "a bit rich ($v%)"; else -> "rich ($v%)" }
        }
        soundButtons.clear()
        // Slice and the ten synth sounds, four to a row so they fit on the phone.
        val soundRow = ui.column(*(listOf(0 to "Slice") + PadSettings.SYNTHS).chunked(4).map { chunk ->
            ui.choices(*chunk.map { (kind, label) -> ui.button(label) { chooseSound(kind) }.also { soundButtons += it } }.toTypedArray())
        }.toTypedArray())
        synthBox = ui.column(
            ui.knobs(*synthSliders.map { it.view }.toTypedArray()),
            ui.text("Tone: darker or brighter. Character: Bass, Pluck, 808 and Brass get grittier, Keys more bell-like, Pad and Strings wider, " +
                "Organ fuller, Lead thinner and buzzier, Bell more clangy. " +
                "Pitch, attack, release, filter, volume and pan below work too. On Push 2: knobs 7 and 8.", 12f, 0.6f),
        ).apply { visibility = View.GONE }

        val modeRow = ui.choices(*listOf("One-shot", "Hold", "Loop").mapIndexed { i, label ->
            ui.button(label) { changePad { it.mode = i } }.also { modeButtons += it }
        }.toTypedArray())
        val chokeRow = ui.choices(*(0..4).map { g ->
            ui.button(if (g == 0) "Off" else "$g") { changePad { it.choke = g } }.also { chokeButtons += it }
        }.toTypedArray())
        reverseButton = ui.button("Reverse") {
            changePad { it.reverse = !it.reverse }
            // Play it straight away, so the change can be heard.
            preview(selectedPad)
            if (kit.pads[selectedPad].reverse) toast("Plays backwards now. A drum hit with a quiet tail plays the quiet part first, then the hit.")
        }
        chokeBox = ui.column(
            ui.text("Stops each other: group", 14f),
            chokeRow,
            ui.text("Pads in the same group can't sound at once: hitting one stops the other. Use it for an open and a closed hi-hat, " +
                "or vocal chops that shouldn't talk over each other. Off: the pad plays over anything.", 12f, 0.6f),
        ).apply { visibility = View.GONE }
        moreButton = ui.button("More ▸") {
            val open = chokeBox.visibility != View.VISIBLE
            chokeBox.visibility = if (open) View.VISIBLE else View.GONE
            moreButton.text = if (open) "Less ▾" else "More ▸"
        }

        pushText = ui.text(pushState, 13f, 0.7f)
        exportText = ui.text("", 13f, 0.8f)

        content.addView(soundText)
        content.addView(ui.gap(6))
        content.addView(waveBox)
        content.addView(ui.heading("Cut by"))
        content.addView(cutRow)
        content.addView(cutBox)
        content.addView(ui.heading("Pads"))
        content.addView(playModeRow)
        content.addView(bankRow)
        content.addView(notesBox)
        content.addView(pads)
        content.addView(padHeading)
        content.addView(ui.text("Sound", 14f, 0.7f))
        content.addView(soundRow)
        content.addView(ui.text("Slice plays its part of the wave. The others are synth sounds you can shape; they work with Notes and Chords too, on any pad, even an empty one. " +
            "808 and Bell ring away by themselves; the others play while held. In Studio, \"A tune\" plays them as tunes and chords.", 12f, 0.6f))
        content.addView(synthBox)
        content.addView(ui.text("Plays", 14f, 0.7f))
        content.addView(modeRow)
        content.addView(ui.text("One-shot plays to the end. Hold plays while you hold. Loop goes round while you hold.", 12f, 0.6f))
        content.addView(ui.knobs(*sliders.map { it.view }.toTypedArray()))
        content.addView(reverseButton)
        content.addView(ui.button("Remove this pad's cut (joins it to the slice before)") { removeCut(selectedPad) })
        content.addView(moreButton)
        content.addView(chokeBox)
        content.addView(ui.heading("Push 2"))
        content.addView(pushText)
        content.addView(ui.heading("Kit"))
        content.addView(ui.row(ui.button("Rename") { rename() }, ui.button("Export pads as WAVs") { export() }))
        content.addView(exportText)
        content.visibility = View.VISIBLE

        showCutBy()
        showCuts()
        showSynthPads()
        select(0)
        showNoteMode()
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) enterBig()
    }

    /** One knob for a pad setting (these were sliders before the new look). */
    private inner class Slider(
        val label: String,
        max: Int,
        val get: (PadSettings) -> Int,
        val set: (PadSettings, Int) -> Unit,
        home: Int = max / 2,
        val describe: (PadSettings) -> String,
    ) {
        val view = ui.knob(label, max, home)
        var updating = false

        init {
            view.onChange = { v -> if (!updating) changePad { set(it, v) } }
        }

        /** Push 2's knobs turn it by [steps]. */
        fun nudge(steps: Int) {
            val v = (view.value + steps).coerceIn(0, view.max)
            if (v != view.value) changePad { set(it, v) }
        }

        fun show(p: PadSettings) {
            updating = true
            view.set(get(p), describe(p))
            updating = false
        }
    }

    private fun changePad(change: (PadSettings) -> Unit) {
        val p = kit.pads[selectedPad]
        change(p)
        AudioEngine.Sampler.pad(selectedPad, p.toParams())
        showPad()
        if (noteMode) showNotes() // the pad's Pitch moves the home note on the piano
        scheduleSave()
    }

    private fun select(pad: Int, fromPush: Boolean = false) {
        selectedPad = pad.coerceIn(0, Kit.PADS - 1)
        if (selectedPad / Kit.BANK != bank) showBank(selectedPad / Kit.BANK)
        pads.selected = selectedPad
        wave.selected = selectedPad
        if (!fromPush) kit.slices().getOrNull(selectedPad)?.let { wave.show(it.first) }
        showPad()
        if (noteMode && ::notesBox.isInitialized) { sliceKey = -1; findKey() }
    }

    private fun showPad() {
        val p = kit.pads[selectedPad]
        val slice = kit.slices().getOrNull(selectedPad)
        val synthName = PadSettings.SYNTHS.firstOrNull { it.first == p.synth }?.second
        padHeading.text = "Pad ${Kit.padName(selectedPad)}" +
            (if (synthName != null) " · synth: $synthName" else slice?.let { " · %.2f s".format((it.last - it.first + 1) / Kit.RATE.toDouble()) } ?: " · empty") +
            (if (p.choke > 0) " · stops others in group ${p.choke}" else "")
        positionText.text = slice?.let {
            "Pad ${Kit.padName(selectedPad)} starts at %.3f s and ends at %.3f s.".format(it.first / Kit.RATE.toDouble(), (it.last + 1) / Kit.RATE.toDouble())
        } ?: "Pad ${Kit.padName(selectedPad)} is empty."
        if (moreButton.text.startsWith("More")) moreButton.text = if (p.choke > 0) "More ▸ (group ${p.choke})" else "More ▸"
        sliders.forEach { it.show(p) }
        synthSliders.forEach { it.show(p) }
        soundButtons.forEachIndexed { i, b -> mark(b, i == p.synth) }
        synthBox.visibility = if (p.isSynth) View.VISIBLE else View.GONE
        reverseButton.visibility = if (p.isSynth) View.GONE else View.VISIBLE
        modeButtons.forEachIndexed { i, b -> mark(b, i == p.mode) }
        chokeButtons.forEachIndexed { i, b -> mark(b, i == p.choke) }
        reverseButton.text = if (p.reverse) "✓ Reverse (plays backwards)" else "Reverse"
    }

    private fun mark(b: Button, on: Boolean) = Ui.mark(b, on)

    private fun showBank(b: Int) {
        bank = b
        pads.bank = b
        val count = kit.slices().size
        bankButtons.forEachIndexed { i, button ->
            val n = (count - i * Kit.BANK).coerceIn(0, Kit.BANK)
            button.text = "${'A' + i}" + if (n > 0) " ($n)" else ""
            mark(button, i == b)
        }
    }

    private fun showCuts() {
        val slices = kit.slices()
        sliceCount = slices.size
        wave.setSlices(slices)
        pads.slices = slices.size
        showBank(bank)
        undoButton.isEnabled = undoState != null
        val from = kit.from
        val source = when {
            from.what.isNotBlank() -> from.what
            from.kind == From.RECORDING -> "${from.name}, at ${Tracklist.time(from.startMs)}"
            else -> from.name
        }
        val trim = if (kit.trimmed) " (using %.1f–%.1f s)".format(kit.trimStart / Kit.RATE.toDouble(), kit.soundEnd / Kit.RATE.toDouble()) else ""
        infoText.text = "${slices.size} slices · %.1f s".format(kit.frames / Kit.RATE.toDouble()) + trim +
            (if (source.isNotBlank()) " · from $source" else "") + "\nTap the name to rename."
        if (::padHeading.isInitialized) showPad()
    }

    // ---------------------------------------------------------------- cutting

    private fun sendSlices() {
        val slices = kit.slices()
        AudioEngine.Sampler.slices(
            IntArray(slices.size) { slices[it].first.toInt() },
            IntArray(slices.size) { (slices[it].last + 1).toInt() },
        )
    }

    /** What Undo goes back to: the cuts, the trims and how it was cut. */
    private class Snapshot(val cuts: List<Long>, val ends: Map<Long, Long>, val trimStart: Long, val trimEnd: Long, val cutBy: String)

    private fun snapshot() = Snapshot(kit.cuts.toList(), HashMap(kit.ends), kit.trimStart, kit.trimEnd, kit.cutBy)

    /** Makes a change to the cuts or trims, then tidies, shows, plays and saves it. */
    private fun change(remember: Boolean = true, block: () -> Unit) {
        if (remember) undoState = snapshot()
        block()
        wholeKey = null
        tidyCuts()
        sendSlices()
        showCuts()
        showCutBy()
        lightAll()
        scheduleSave()
    }

    /** Keeps the cuts inside the trimmed sound (at most 64), and drops trims of cuts that are gone. */
    private fun tidyCuts() {
        val inside = kit.cuts.filter { it >= kit.trimStart && it < kit.soundEnd - Kit.MIN_SLICE }.distinct().sorted().take(Kit.PADS)
        kit.cuts.clear()
        kit.cuts.addAll(inside.ifEmpty { listOf(kit.trimStart) })
        kit.ends.keys.retainAll(kit.cuts.toSet())
    }

    private fun setCuts(cuts: List<Long>, by: String, remember: Boolean = true) = change(remember) {
        kit.cuts.clear()
        kit.cuts.addAll(cuts)
        kit.cutBy = by
    }

    private fun undo() {
        val old = undoState ?: return
        change(remember = false) {
            kit.cuts.clear(); kit.cuts.addAll(old.cuts)
            kit.ends.clear(); kit.ends.putAll(old.ends)
            kit.trimStart = old.trimStart; kit.trimEnd = old.trimEnd; kit.cutBy = old.cutBy
        }
        undoState = null
        undoButton.isEnabled = false
        select(selectedPad.coerceAtMost(maxOf(0, kit.slices().size - 1)))
    }

    private fun sliceAt(frame: Long): Int = kit.slices().indexOfFirst { frame in it }

    private fun addCut(frame: Long) {
        if (kit.cuts.size >= Kit.PADS) return toast("All 64 pads are used. Remove a cut first.")
        if (frame < kit.trimStart || frame >= kit.soundEnd) return toast("That's in the trimmed-off part. Drag the first cut or the last end tab to bring it back, or tap Untrim.")
        val at = Slicer.snap(mono, frame, Kit.RATE)
        if (kit.cuts.any { abs(it - at) < Kit.RATE / 100 }) return
        setCuts(kit.cuts + at, Kit.HAND)
        select(kit.cuts.sorted().indexOf(at).coerceAtLeast(0))
    }

    private fun moveCut(index: Int, frame: Long) {
        val sorted = kit.cuts.sorted()
        if (index !in sorted.indices) return
        val at = Slicer.snap(mono, frame, Kit.RATE)
        if (index == 0) {
            // The first cut is where the sound starts: what's before it is trimmed off.
            if (kit.cutBy == Kit.BEAT) {
                // Moving the first beat moves the whole grid.
                undoState = snapshot()
                kit.trimStart = at
                kit.firstBeat = at
                return recut(remember = false)
            }
            return change {
                kit.trimStart = at
                kit.ends.remove(sorted[0])?.let { if (it > at + Kit.MIN_SLICE) kit.ends[at] = it }
                kit.cuts.remove(sorted[0]); kit.cuts.add(at)
                kit.cutBy = Kit.HAND
            }.also { select(0) }
        }
        change {
            kit.ends.remove(sorted[index])?.let { if (it > at + Kit.MIN_SLICE) kit.ends[at] = it }
            kit.cuts.remove(sorted[index]); kit.cuts.add(at)
            kit.cutBy = Kit.HAND
        }
        select(index)
    }

    /** The selected slice's end tab was dragged. On the last slice, that's where the whole sound ends. */
    private fun moveEnd(index: Int, frame: Long) {
        val slices = kit.slices()
        if (index !in slices.indices) return
        val start = slices[index].first
        val at = Slicer.snap(mono, frame, Kit.RATE).coerceAtLeast(start + Kit.MIN_SLICE + 1)
        change {
            if (index == slices.size - 1) {
                kit.ends.remove(start)
                kit.trimEnd = if (at >= kit.frames - Kit.MIN_SLICE) 0 else at
            } else if (at >= kit.untrimmedEnd(start) - Kit.MIN_SLICE) kit.ends.remove(start)
            else kit.ends[start] = at
        }
        select(index)
    }

    /** Moves where the picked pad starts by [ms] (pad A1: where the whole sound starts), then plays it. */
    private fun nudgeStart(ms: Int) {
        val slices = kit.slices()
        val i = selectedPad
        if (i !in slices.indices) return toast("Pick a pad with a slice first.")
        val lo = if (i == 0) 0L else slices[i - 1].first + Kit.MIN_SLICE + 1
        val hi = slices[i].last - Kit.MIN_SLICE
        val at = (slices[i].first + ms * Kit.RATE / 1000L).coerceIn(lo, maxOf(lo, hi))
        if (at == slices[i].first) return toast(if (ms < 0) "It can't start any earlier." else "It can't start any later.")
        moveCut(i, at)
        preview(i)
    }

    /** Moves where the picked pad stops by [ms] (the last pad: where the whole sound ends), then plays it. */
    private fun nudgeEnd(ms: Int) {
        val slices = kit.slices()
        val i = selectedPad
        if (i !in slices.indices) return toast("Pick a pad with a slice first.")
        val end = slices[i].last + 1
        val hi = if (i + 1 < slices.size) slices[i + 1].first else kit.frames
        val at = (end + ms * Kit.RATE / 1000L).coerceIn(slices[i].first + Kit.MIN_SLICE + 1, hi)
        if (at == end) return toast(if (ms < 0) "It can't stop any earlier." else "It can't go past the next pad's start.")
        moveEnd(i, at)
        preview(i)
    }

    /** Plays one pad as if tapped; Hold and Loop pads are let go once the slice has played once. */
    private fun preview(pad: Int) {
        val slice = kit.slices().getOrNull(pad)
        if (slice == null && !kit.pads[pad].isSynth) return
        if (!soundOn) startSound()
        AudioEngine.Sampler.hit(pad, System.nanoTime())
        val ms = if (kit.pads[pad].isSynth || slice == null) 700L else ((slice.last - slice.first) * 1000 / Kit.RATE).coerceIn(100, 4000)
        main.postDelayed({ AudioEngine.Sampler.release(pad) }, ms)
    }

    /** The picked pad plays its slice (0) or a synth sound, then plays it so you hear it. */
    private fun chooseSound(kind: Int) {
        changePad { it.useSynth(kind) }
        showSynthPads()
        lightPad(selectedPad)
        if (noteMode) { sliceKey = -1; findKey() }
        preview(selectedPad)
    }

    private fun showSynthPads() {
        var bits = 0L
        for (i in 0 until Kit.PADS) if (kit.pads[i].isSynth) bits = bits or (1L shl i)
        pads.synthPads = bits
    }

    // ---------------------------------------------------------------- big wave (phone sideways)

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::waveBox.isInitialized) return
        if (newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE) enterBig() else leaveBig(byButton = false)
    }

    /** Only the wave and its buttons, filling the screen. */
    private fun enterBig() {
        if (bigWave) return fitWave()
        bigWave = true
        backFromBig.isEnabled = true
        hiddenForBig.clear()
        val waveCard = waveBox.parent as? View
        val toHide = listOf(nameText, infoText, soundText) + (0 until content.childCount).map { content.getChildAt(it) }.filter { it !== waveBox && it !== waveCard } +
            helpTexts + trimRow
        toHide.filter { it.visibility == View.VISIBLE }.forEach { it.visibility = View.GONE; hiddenForBig += it }
        layOutControls(across = true)
        bigButton.text = "Done"
        (content.parent as? View)?.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(76))
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        root.scrollTo(0, 0)
        fitWave()
    }

    /**
     * Back to the whole screen. From Done or Back the phone goes upright, then follows the phone
     * again once it's held upright (so turning it sideways later brings the big wave back).
     */
    private fun leaveBig(byButton: Boolean) {
        if (!bigWave) return
        bigWave = false
        backFromBig.isEnabled = false
        hiddenForBig.forEach { it.visibility = View.VISIBLE }
        hiddenForBig.clear()
        layOutControls(across = false)
        bigButton.text = "Big wave"
        (content.parent as? View)?.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(96))
        WindowCompat.getInsetsController(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
        fitWave()
        if (byButton) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            uprightWatch?.disable()
            uprightWatch = object : OrientationEventListener(this) {
                override fun onOrientationChanged(degrees: Int) {
                    // Upright, or upside down (the phone may be used that way round on the hub).
                    if (degrees == OrientationEventListener.ORIENTATION_UNKNOWN || (degrees in 30..150) || (degrees in 210..330)) return
                    disable()
                    uprightWatch = null
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER // back to every way up, as all screens
                }
            }.also { it.enable() }
        }
    }

    /** The button rows: one under another, or side by side in one line when the wave is big. */
    private fun layOutControls(across: Boolean) {
        controls.orientation = if (across) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        for (i in 0 until controls.childCount) {
            controls.getChildAt(i).layoutParams = if (across) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
    }

    /** The wave's height: normal, or as tall as the sideways screen allows. */
    private fun fitWave() {
        if (!::wave.isInitialized) return
        root.post {
            val lp = wave.layoutParams ?: return@post
            val want = if (!bigWave) ui.dp(SMALL_WAVE_DP) else {
                val page = content.parent as View
                val free = root.height - root.paddingTop - root.paddingBottom - page.paddingTop - page.paddingBottom -
                    controls.height - positionText.height - ui.dp(4) -
                    ((waveBox.parent as? View)?.let { it.paddingTop + it.paddingBottom } ?: 0)
                maxOf(ui.dp(SMALL_WAVE_DP), free)
            }
            if (lp.height != want) { lp.height = want; wave.layoutParams = lp }
        }
    }

    private fun removeCut(pad: Int) {
        val sorted = kit.cuts.sorted()
        if (pad !in sorted.indices) return
        if (sorted.size == 1) return toast("That's the only cut: there'd be nothing left on the pads.")
        setCuts(sorted.filterIndexed { i, _ -> i != pad }, Kit.HAND)
        select(maxOf(0, pad - 1))
    }

    /** Cuts off the silence at both ends (a recording from YouTube, say), then cuts again. */
    private fun trimSilence() {
        val m = mono
        work.execute {
            val range = Slicer.sound(m, Kit.RATE)
            main.post {
                undoState = snapshot()
                kit.trimStart = range.first
                kit.trimEnd = range.last + 1
                if (kit.cutBy == Kit.HAND) change(remember = false) {} else recut(remember = false)
                val fromStart = range.first / Kit.RATE.toDouble()
                val fromEnd = (kit.frames - range.last - 1) / Kit.RATE.toDouble()
                toast(if (fromStart + fromEnd < 0.05) "No silence to trim."
                    else "Cut %.1f s from the start and %.1f s from the end. Nudge or drag to fine-tune.".format(fromStart, fromEnd))
            }
        }
    }

    private fun untrim() {
        undoState = snapshot()
        kit.trimStart = 0
        kit.trimEnd = 0
        kit.ends.clear()
        if (kit.cutBy == Kit.HAND) change(remember = false) {} else recut(remember = false)
    }

    private fun chooseCutBy(by: String) {
        if (by == Kit.HAND) {
            kit.cutBy = Kit.HAND
            showCutBy()
            return
        }
        kit.cutBy = by
        if (by == Kit.BEAT && kit.bpm <= 0) {
            showCutBy()
            (cutBox.getChildAt(0) as? TextView)?.text = "Finding the beat…"
            val m = mono
            val a = kit.trimStart.toInt()
            val b = kit.soundEnd.toInt()
            work.execute {
                val sub = m.copyOfRange(a, b)
                val bpm = Slicer.guessBpm(sub, Kit.RATE)
                val first = Slicer.firstHit(sub, Kit.RATE) + a
                main.post {
                    kit.bpm = if (bpm > 0) (bpm * 10).roundToInt() / 10.0 else 100.0
                    kit.firstBeat = first
                    recut()
                }
            }
            return
        }
        recut()
    }

    /** Cuts again the way [Kit.cutBy] says, with its current settings, inside the trimmed sound. */
    private fun recut(remember: Boolean = true) {
        val by = kit.cutBy
        val m = mono
        val sensitivity = kit.sensitivity
        val parts = kit.equalParts
        val bpm = kit.bpm
        val first = kit.firstBeat.coerceAtLeast(kit.trimStart)
        val beats = kit.beatsPerSlice
        val a = kit.trimStart.toInt()
        val b = kit.soundEnd.toInt()
        work.execute {
            val sub = m.copyOfRange(a, b)
            val cuts = when (by) {
                Kit.HITS -> Slicer.hits(sub, Kit.RATE, sensitivity).map { it + a }
                Kit.EQUAL -> Slicer.equal(sub, Kit.RATE, parts).map { it + a }
                Kit.BEAT -> Slicer.beats(sub, Kit.RATE, bpm, first - a, beats).map { it + a }
                else -> null
            }
            if (cuts != null) main.post {
                if (isDestroyed) return@post
                setCuts(cuts, by, remember)
                select(if (selectedPad >= kit.slices().size) 0 else selectedPad)
            }
        }
    }

    private val taps = ArrayList<Long>()

    private fun showCutBy() {
        cutByButtons.forEach { (k, b) -> mark(b, k == kit.cutBy) }
        cutBox.removeAllViews()
        when (kit.cutBy) {
            Kit.HITS -> {
                val label = ui.text("", 14f)
                fun say(v: Float) { label.text = "Fewer hits ← → more hits (${(v * 100).roundToInt()}%)" }
                say(kit.sensitivity)
                cutBox.addView(label)
                cutBox.addView(SeekBar(this).apply {
                    max = 100
                    progress = (kit.sensitivity * 100).roundToInt()
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(b: SeekBar, p: Int, fromUser: Boolean) { say(p / 100f) }
                        override fun onStartTrackingTouch(b: SeekBar) {}
                        override fun onStopTrackingTouch(b: SeekBar) { kit.sensitivity = b.progress / 100f; recut() }
                    })
                })
                cutBox.addView(ui.text("Cuts just before each drum hit or note.", 12f, 0.6f))
            }
            Kit.EQUAL -> {
                cutBox.addView(ui.text("How many equal parts:", 14f))
                cutBox.addView(ui.choices(*listOf(2, 4, 8, 16, 32, 64).map { n ->
                    ui.button("$n") { kit.equalParts = n; recut() }.also { mark(it, n == kit.equalParts) }
                }.toTypedArray()))
            }
            Kit.BEAT -> {
                val bpmText = ui.text("%.1f BPM".format(kit.bpm), 18f)
                cutBox.addView(bpmText)
                cutBox.addView(ui.row(
                    ui.button("−1") { setBpm(kit.bpm - 1) }, ui.button("−0.1") { setBpm(kit.bpm - 0.1) },
                    ui.button("+0.1") { setBpm(kit.bpm + 0.1) }, ui.button("+1") { setBpm(kit.bpm + 1) },
                ))
                cutBox.addView(ui.row(
                    ui.button("Tap") { tap() }, ui.button("Half") { setBpm(kit.bpm / 2) },
                    ui.button("Double") { setBpm(kit.bpm * 2) }, ui.button("Find") { kit.bpm = 0.0; chooseCutBy(Kit.BEAT) },
                ))
                cutBox.addView(ui.text("A slice every:", 14f))
                cutBox.addView(ui.choices(*listOf(0.25 to "¼ beat", 0.5 to "½ beat", 1.0 to "beat", 2.0 to "2 beats", 4.0 to "bar").map { (b, label) ->
                    ui.button(label) { kit.beatsPerSlice = b; recut() }.also { mark(it, b == kit.beatsPerSlice) }
                }.toTypedArray()))
                cutBox.addView(ui.text("The grid starts at the first cut: drag it to the first beat and the rest follow.", 12f, 0.6f))
            }
            else -> cutBox.addView(ui.text("Long-press the wave to add a cut, drag a cut's tab to move it, and use \"Remove this pad's cut\" below to take one away.", 13f, 0.7f))
        }
    }

    private fun setBpm(bpm: Double) {
        kit.bpm = ((bpm.coerceIn(30.0, 300.0)) * 10).roundToInt() / 10.0
        recut()
    }

    /** Tap along with the sound playing: BPM from the last few taps. */
    private fun tap() {
        val now = SystemClock.uptimeMillis()
        if (taps.isNotEmpty() && now - taps.last() > 2000) taps.clear()
        taps.add(now)
        if (taps.size > 8) taps.removeAt(0)
        if (taps.size >= 4) setBpm(60_000.0 * (taps.size - 1) / (taps.last() - taps.first()))
        else toast("Keep tapping… (${taps.size})")
    }

    // ---------------------------------------------------------------- saving

    private val saveRun = Runnable { flushSave() }

    private fun scheduleSave() {
        main.removeCallbacks(saveRun)
        main.postDelayed(saveRun, 1500)
    }

    private fun flushSave() {
        main.removeCallbacks(saveRun)
        val current = item ?: return
        val data = kit.toJson().toString()
        if (data == current.project.data && current.project.saveCount > 0) return
        io.execute {
            runCatching { item = store.save(item ?: current, data) }
                .onFailure { e -> Log.e(KitStore.TAG, "Couldn't save the kit", e); main.post { toast("Couldn't save: ${e.message}") } }
        }
    }

    private fun rename() {
        val current = item ?: return
        val edit = EditText(this).apply { setText(current.name); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        AlertDialog.Builder(this).setTitle("Rename kit").setView(edit)
            .setPositiveButton("Rename") { _, _ ->
                val name = edit.text.toString().trim()
                if (name.isBlank()) return@setPositiveButton
                flushSave()
                io.execute {
                    runCatching { item = store.rename(item ?: current, name) }
                        .onSuccess { main.post { nameText.text = name } }
                        .onFailure { e -> main.post { toast("Couldn't rename: ${e.message}") } }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun export() {
        val current = item ?: return
        exportText.text = "Exporting…"
        val k = Kit.fromData(kit.toJson().toString())
        val s = stereo
        io.execute {
            val result = runCatching { store.export(item ?: current, k, s) }
            main.post {
                result.onSuccess { exportText.text = "Saved ${k.slices().size} WAVs to $it in your folder (A01.wav, A02.wav…)." }
                    .onFailure { e -> Log.e(KitStore.TAG, "Export failed", e); exportText.text = "Export failed: ${e.message}" }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    companion object {
        private const val EXTRA_FOLDER = "folder"
        /** Push 2's rows go up 3 scale steps (like its own note layout); the phone's 4 so its 16 run in order. */
        private const val PUSH_ROW_STEP = 3
        private const val SCREEN_ROW_STEP = 4
        /** Screen cells' note ids start after Push's 64 cells. */
        private const val SCREEN_CELLS = 64
        /** The note id cell for hearing a newly picked home note (after the 16 screen cells). */
        private const val PREVIEW_CELL = SCREEN_CELLS + 16
        private const val MAX_OCTAVE = 2
        /** How far ◀ ▶ Start and End move a pad's start or end. */
        private const val NUDGE_MS = 10
        private const val SMALL_WAVE_DP = 170
        /** Below this, a slice's key is too unclear to use. */
        private const val KEY_SURE = 0.1
        /** The kit whose sound is in the engine now. */
        @Volatile private var loadedKit: String? = null

        fun open(context: Context, folder: String) =
            context.startActivity(Intent(context, KitActivity::class.java).putExtra(EXTRA_FOLDER, folder))
    }
}
