package app.crate.feature.sampler

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import app.crate.core.audio.AudioDevices
import app.crate.core.audio.AudioEngine
import app.crate.core.bugreport.CrateActivity
import app.crate.core.push.Push2
import app.crate.feature.recorder.RecorderService
import app.crate.feature.recorder.Tracklist
import app.crate.feature.recorder.Ui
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
    private val modeButtons = ArrayList<Button>()
    private val chokeButtons = ArrayList<Button>()
    private lateinit var reverseButton: Button
    private lateinit var pushText: TextView
    private lateinit var exportText: TextView
    private lateinit var content: LinearLayout

    // ---------------------------------------------------------------- sound and Push

    private var soundOn = false
    private var soundStarting = false
    private var visible = false
    private var push: Push2? = null
    private var pushConnected = false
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
        content = ui.column().apply { visibility = View.GONE }
        setContentView(ui.page(nameText, infoText, content))
        load()
    }

    override fun onStart() {
        super.onStart()
        visible = true
        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(deviceWatch, main)
        if (stereo.isNotEmpty()) { ensureLoadedInEngine(); startSound() }
        startPush()
        main.post(tick)
    }

    override fun onStop() {
        visible = false
        main.removeCallbacks(tick)
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(deviceWatch)
        flushSave()
        stopSound()
        push?.stop()
        push = null
        pushConnected = false
        super.onStop()
    }

    override fun onDestroy() {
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
        if (soundOn || soundStarting || !visible) return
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
                    if (!visible) stopSound()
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
        if (!visible || stereo.isEmpty()) return
        if (soundOn) { soundOn = false; thread { AudioEngine.stopStreams(); runOnUiThread { startSound() } } } else startSound()
    }

    private val knobTotals = FloatArray(8)

    private fun startPush() {
        if (push != null) return
        push = Push2(this, object : Push2.Listener {
            override fun onPadDown(row: Int, col: Int, velocity: Int, timeNanos: Long) {
                val pad = PushLayout.pad(row, col)
                AudioEngine.Sampler.hit(pad, timeNanos, velocity / 127f, fromPush = true)
                push?.setPad(row, col, Push2.Colour.WHITE)
                main.post { if (pad < kit.slices().size) select(pad, fromPush = true) }
            }

            override fun onPadUp(row: Int, col: Int) {
                val pad = PushLayout.pad(row, col)
                AudioEngine.Sampler.release(pad)
                main.post { lightPad(pad) }
            }

            override fun onKnob(index: Int, delta: Int) {
                main.post { knob(index, delta) }
            }

            override fun onState(text: String, connected: Boolean) {
                main.post {
                    pushConnected = connected
                    if (::pushText.isInitialized) pushText.text = if (connected)
                        "Push 2 connected: its 64 pads are all four banks (A bottom left, B bottom right, C top left, D top right). " +
                            "The first six knobs above the screen: pitch, filter, attack, release, volume, pan of the last pad played."
                    else text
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
        push?.setPad(r, c, if (pad < kit.slices().size) pushColour(pad) else Push2.Colour.OFF)
    }

    private fun lightAll() {
        for (p in 0 until Kit.PADS) lightPad(p)
    }

    /** Push 2's knobs: 1 pitch, 2 filter, 3 attack, 4 release, 5 volume, 6 pan, for the selected pad. */
    private fun knob(index: Int, delta: Int) {
        if (index !in 0..5 || sliders.size < 6) return
        // Knobs send many small steps per turn: gather them so a turn feels right.
        val stepsPerUnit = floatArrayOf(8f, 1f, 1f, 1f, 1f, 1f)
        val order = intArrayOf(0, 3, 4, 5, 1, 2) // pitch, filter, attack, release, volume, pan → slider index
        knobTotals[index] += delta / stepsPerUnit[index]
        val whole = knobTotals[index].toInt()
        if (whole == 0) return
        knobTotals[index] -= whole
        val s = sliders[order[index]]
        s.bar.progress = (s.bar.progress + whole).coerceIn(0, s.bar.max)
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
                    AudioEngine.Sampler.hit(i, System.nanoTime())
                    // Hold and loop pads play until let go: let go when the slice has played once.
                    val slice = kit.slices()[i]
                    val ms = ((slice.last - slice.first) * 1000 / Kit.RATE).coerceIn(100, 4000)
                    main.postDelayed({ AudioEngine.Sampler.release(i) }, ms)
                }
                override fun onLongPress(frame: Long) = addCut(frame)
                override fun onCutMoved(index: Int, frame: Long) = moveCut(index, frame)
                override fun onEndMoved(index: Int, frame: Long) = moveEnd(index, frame)
            }
        }
        undoButton = ui.button("Undo") { undo() }.apply { isEnabled = false }

        cutBox = ui.column()
        val cutRow = ui.row(*listOf(Kit.HITS to "Hits", Kit.EQUAL to "Equal", Kit.BEAT to "Beat", Kit.HAND to "By hand").map { (k, label) ->
            ui.button(label) { chooseCutBy(k) }.also { cutByButtons[k] = it }
        }.toTypedArray())

        val bankRow = ui.row(*(0..3).map { b -> ui.button("${'A' + b}") { showBank(b) }.also { bankButtons += it } }.toTypedArray())
        pads = PadGridView(this).apply {
            listener = object : PadGridView.Listener {
                override fun onPadDown(pad: Int, timeNanos: Long) {
                    AudioEngine.Sampler.hit(pad, timeNanos)
                    if (!soundOn) startSound()
                    if (pad < kit.slices().size) select(pad)
                }
                override fun onPadUp(pad: Int) = AudioEngine.Sampler.release(pad)
            }
        }

        padHeading = ui.heading("")
        sliders.clear()
        sliders += Slider("Pitch", 48, { (it.pitch + 24).roundToInt() }, { s, v -> s.pitch = v - 24f }) {
            val v = it.pitch.roundToInt()
            if (v == 0) "as it is" else "%+d (%s)".format(v, if (v > 0) "higher, faster" else "lower, slower")
        }
        sliders += Slider("Volume", 200, { (it.volume * 100).roundToInt() }, { s, v -> s.volume = v / 100f }) { "${(it.volume * 100).roundToInt()}%" }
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
        }) { if (it.attackMs < 1) "none" else "${it.attackMs.roundToInt()} ms" }
        sliders += Slider("Release (fade out)", 100, { (sqrt(it.releaseMs / 2000f) * 100).roundToInt() }, { s, v ->
            s.releaseMs = 2000f * (v / 100f) * (v / 100f)
        }) { if (it.releaseMs < 1) "none" else "${it.releaseMs.roundToInt()} ms" }

        val modeRow = ui.row(*listOf("One-shot", "Hold", "Loop").mapIndexed { i, label ->
            ui.button(label) { changePad { it.mode = i } }.also { modeButtons += it }
        }.toTypedArray())
        val chokeRow = ui.row(*(0..4).map { g ->
            ui.button(if (g == 0) "Off" else "$g") { changePad { it.choke = g } }.also { chokeButtons += it }
        }.toTypedArray())
        reverseButton = ui.button("Reverse") { changePad { it.reverse = !it.reverse } }

        pushText = ui.text("Looking for Push 2…", 13f, 0.7f)
        exportText = ui.text("", 13f, 0.8f)

        content.addView(soundText)
        content.addView(ui.gap(6))
        content.addView(wave)
        content.addView(ui.row(ui.button("− Zoom") { wave.zoomBy(0.5f) }, ui.button("+ Zoom") { wave.zoomBy(2f) }, undoButton))
        content.addView(ui.text("Tap the wave to play that slice. Long-press to add a cut. Drag a cut's tab (top) to move it, or the end tab (bottom) to trim where that slice stops. Pinch to zoom. Grey isn't on any pad.", 12f, 0.6f))
        content.addView(ui.row(ui.button("Trim silence") { trimSilence() }, ui.button("Untrim") { untrim() }))
        content.addView(ui.text("Trim silence cuts off dead space at the start and end. Fine-tune by dragging the first cut (the start) and the last slice's end tab (the end).", 12f, 0.6f))
        content.addView(ui.heading("Cut by"))
        content.addView(cutRow)
        content.addView(cutBox)
        content.addView(ui.heading("Pads"))
        content.addView(bankRow)
        content.addView(pads)
        content.addView(padHeading)
        content.addView(ui.text("Plays", 14f, 0.7f))
        content.addView(modeRow)
        content.addView(ui.text("One-shot plays to the end. Hold plays while you hold. Loop goes round while you hold.", 12f, 0.6f))
        sliders.forEach { content.addView(it.view) }
        content.addView(reverseButton)
        content.addView(ui.text("Cut-off group: pads in the same group stop each other (open and closed hi-hat, say).", 12f, 0.6f))
        content.addView(chokeRow)
        content.addView(ui.button("Remove this pad's cut (joins it to the slice before)") { removeCut(selectedPad) })
        content.addView(ui.heading("Push 2"))
        content.addView(pushText)
        content.addView(ui.heading("Kit"))
        content.addView(ui.row(ui.button("Rename") { rename() }, ui.button("Export pads as WAVs") { export() }))
        content.addView(exportText)
        content.visibility = View.VISIBLE

        showCutBy()
        showCuts()
        select(0)
    }

    /** One labelled slider for a pad setting. */
    private inner class Slider(
        val label: String,
        max: Int,
        val get: (PadSettings) -> Int,
        val set: (PadSettings, Int) -> Unit,
        val describe: (PadSettings) -> String,
    ) {
        val title: TextView = ui.text("", 14f)
        val bar = SeekBar(this@KitActivity).apply { this.max = max }
        val view = ui.column(title, bar)
        var updating = false

        init {
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, progress: Int, fromUser: Boolean) {
                    if (updating) return
                    changePad { set(it, progress) }
                }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) {}
            })
        }

        fun show(p: PadSettings) {
            updating = true
            bar.progress = get(p)
            title.text = "$label: ${describe(p)}"
            updating = false
        }
    }

    private fun changePad(change: (PadSettings) -> Unit) {
        val p = kit.pads[selectedPad]
        change(p)
        AudioEngine.Sampler.pad(selectedPad, p.toParams())
        showPad()
        scheduleSave()
    }

    private fun select(pad: Int, fromPush: Boolean = false) {
        selectedPad = pad.coerceIn(0, Kit.PADS - 1)
        if (selectedPad / Kit.BANK != bank) showBank(selectedPad / Kit.BANK)
        pads.selected = selectedPad
        wave.selected = selectedPad
        if (!fromPush) kit.slices().getOrNull(selectedPad)?.let { wave.show(it.first) }
        showPad()
    }

    private fun showPad() {
        val p = kit.pads[selectedPad]
        val slice = kit.slices().getOrNull(selectedPad)
        padHeading.text = "Pad ${Kit.padName(selectedPad)}" +
            (slice?.let { " · %.2f s".format((it.last - it.first + 1) / Kit.RATE.toDouble()) } ?: " · empty")
        sliders.forEach { it.show(p) }
        modeButtons.forEachIndexed { i, b -> mark(b, i == p.mode) }
        chokeButtons.forEachIndexed { i, b -> mark(b, i == p.choke) }
        reverseButton.text = if (p.reverse) "✓ Reverse (plays backwards)" else "Reverse"
    }

    private fun mark(b: Button, on: Boolean) {
        val base = b.text.toString().removePrefix("✓ ")
        b.text = if (on) "✓ $base" else base
        b.alpha = if (on) 1f else 0.6f
    }

    private fun showBank(b: Int) {
        bank = b
        pads.bank = b
        val count = kit.slices().size
        bankButtons.forEachIndexed { i, button ->
            val n = (count - i * Kit.BANK).coerceIn(0, Kit.BANK)
            button.text = "${'A' + i}" + if (n > 0) " ($n)" else ""
            button.alpha = if (i == b) 1f else 0.6f
        }
    }

    private fun showCuts() {
        val slices = kit.slices()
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
                val cut = (range.first + kit.frames - range.last - 1) * 1000 / Kit.RATE
                toast(if (cut < 50) "No silence to trim." else "Trimmed %.1f s of silence.".format(cut / 1000.0))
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
                cutBox.addView(ui.row(*listOf(2, 4, 8, 16, 32, 64).map { n ->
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
                cutBox.addView(ui.row(*listOf(0.25 to "¼ beat", 0.5 to "½ beat", 1.0 to "beat", 2.0 to "2 beats", 4.0 to "bar").map { (b, label) ->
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
        /** The kit whose sound is in the engine now. */
        @Volatile private var loadedKit: String? = null

        fun open(context: Context, folder: String) =
            context.startActivity(Intent(context, KitActivity::class.java).putExtra(EXTRA_FOLDER, folder))
    }
}
