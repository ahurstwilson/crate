package app.crate.feature.editor

import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.crate.core.bugreport.CrateActivity
import app.crate.feature.recorder.Tracklist
import app.crate.feature.recorder.Ui
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.floor
import kotlin.math.round

/**
 * One edit: the original's sections on top, your edit below. Tap a block to pick it; hold and drag
 * to move it. Copy, repeat, split, halve, delete; joins and fades; unlimited undo. Saves itself
 * a moment after each change.
 */
class EditActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val store by lazy { EditStore(this) }
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "edit-save") }

    @Volatile private var item: EditStore.Item? = null
    private var edit = Edit()
    private var reader: SourceReader? = null
    private var player: EditPlayer? = null
    /** What's playing: the edit, or the original (from [origin] beats). */
    private var playingEdit = true
    private var playStartBeat = 0.0
    private val undo = ArrayList<String>()
    private val redo = ArrayList<String>()
    private var selected = 0
    private var selectedSection = -1
    private var snapBeats = 4.0 // a bar

    private lateinit var nameText: TextView
    private lateinit var infoText: TextView
    private lateinit var content: LinearLayout
    private lateinit var original: StripView
    private lateinit var strip: StripView
    private lateinit var gridText: TextView
    private lateinit var playButton: Button
    private lateinit var timeText: TextView
    private lateinit var blockText: TextView
    private lateinit var sectionText: TextView
    private lateinit var joinButton: Button
    private lateinit var fadeButton: Button
    private lateinit var snapButton: Button
    private lateinit var undoButton: Button
    private lateinit var redoButton: Button
    private lateinit var exportText: TextView

    private val tick = object : Runnable {
        override fun run() {
            showPosition()
            main.postDelayed(this, 50)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nameText = ui.title("…").apply { setOnClickListener { rename() } }
        infoText = ui.text("Opening…", 13f, 0.7f)
        content = ui.column().apply { visibility = View.GONE }
        setContentView(ui.page(nameText, infoText, content))
        val folder = intent.getStringExtra(EXTRA_FOLDER) ?: return finish()
        thread(name = "edit-open") {
            val result = runCatching {
                val it = store.open(folder) ?: error("Couldn't find that edit")
                val uri = store.sourceUri(it) ?: error("The edit's sound file is missing")
                it to SourceReader.open(this, uri)
            }
            runOnUiThread {
                if (isDestroyed) { result.getOrNull()?.second?.close(); return@runOnUiThread }
                result.onSuccess { (it, r) ->
                    item = it
                    edit = it.edit
                    reader = r
                    player = EditPlayer(r.info.sampleRate)
                    build()
                }.onFailure { infoText.text = "Couldn't open this edit: ${it.message}" }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        main.post(tick)
    }

    override fun onStop() {
        main.removeCallbacks(tick)
        player?.stop()
        flushSave()
        super.onStop()
    }

    override fun onDestroy() {
        player?.stop()
        reader?.close()
        io.shutdown()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- screen

    private fun build() {
        nameText.text = item?.name
        original = StripView(this).apply {
            listener = object : StripView.Listener {
                override fun onPick(index: Int) { selectedSection = index; showSection() }
            }
        }
        strip = StripView(this).apply {
            canDrag = true
            listener = object : StripView.Listener {
                override fun onPick(index: Int) { selected = index; showBlock() }
                override fun onMove(from: Int, to: Int) = change {
                    val b = edit.blocks.removeAt(from)
                    edit.blocks.add(to, b)
                    selected = to
                }
            }
        }
        gridText = ui.text("", 15f)
        playButton = ui.button("▶ Play the edit") { playPause() }
        timeText = ui.text("", 14f, 0.8f)
        blockText = ui.text("", 14f)
        sectionText = ui.text("", 14f)
        joinButton = ui.button("") { cycleJoin() }
        fadeButton = ui.button("") { cycleFade() }
        snapButton = ui.button("") { snapBeats = if (snapBeats == 4.0) 1.0 else 4.0; showBlock() }
        undoButton = ui.button("Undo") { undo() }
        redoButton = ui.button("Redo") { redo() }
        exportText = ui.text("", 13f, 0.8f)

        content.addView(ui.heading("The original"))
        content.addView(ui.text("Its sections, as found. Tap one to hear it, add it to your edit, or rename it.", 12f, 0.6f))
        content.addView(original)
        content.addView(sectionText)
        content.addView(ui.row(
            ui.button("▶ Hear it") { playSection() },
            ui.button("Add to the end") { addSection(atEnd = true) },
            ui.button("Add after the picked block") { addSection(atEnd = false) },
        ))
        content.addView(ui.row(ui.button("Rename") { renameSection() }, ui.button("Join with the next") { joinSection() }, ui.button("Split in half") { splitSection() }))

        content.addView(ui.heading("Your edit"))
        content.addView(ui.text("Tap a block to pick it. Hold one, then drag it left or right to move it.", 12f, 0.6f))
        content.addView(strip)
        content.addView(ui.row(playButton, ui.button("▶ From the picked block") { playFromBlock() }))
        content.addView(timeText)
        content.addView(blockText)
        content.addView(ui.row(ui.button("◀ Move") { moveBy(-1) }, ui.button("Move ▶") { moveBy(1) }, ui.button("Copy") { copyBlock() }, ui.button("Delete") { deleteBlock() }))
        content.addView(ui.row(ui.button("Split") { splitBlock() }, ui.button("First half") { halve(first = true) }, ui.button("Second half") { halve(first = false) }, snapButton))
        content.addView(ui.text("Split cuts the picked block where it's playing (to the nearest bar or beat, as Snap says), or in the middle if it isn't playing.", 12f, 0.6f))
        content.addView(ui.row(ui.button("Shorter") { resize(-1) }, ui.button("Longer") { resize(1) }, ui.button("Earlier") { shift(-1) }, ui.button("Later") { shift(1) }))
        content.addView(ui.text("Shorter and Longer change its end; Earlier and Later move which part of the original it plays. Each by one bar or beat (Snap).", 12f, 0.6f))
        content.addView(joinButton)
        content.addView(fadeButton)
        content.addView(ui.row(undoButton, redoButton))

        content.addView(ui.heading("Beat grid"))
        content.addView(gridText)
        content.addView(ui.row(ui.button("−1") { setBpm(edit.bpm - 1) }, ui.button("−0.1") { setBpm(edit.bpm - 0.1) },
            ui.button("+0.1") { setBpm(edit.bpm + 0.1) }, ui.button("+1") { setBpm(edit.bpm + 1) }))
        content.addView(ui.row(ui.button("Half") { setBpm(edit.bpm / 2) }, ui.button("Double") { setBpm(edit.bpm * 2) },
            ui.button("Grid −10 ms") { nudge(-10) }, ui.button("Grid +10 ms") { nudge(10) }))
        content.addView(ui.row(ui.button("The one is a beat earlier") { shiftOne(-1) }, ui.button("The one is a beat later") { shiftOne(1) }))
        content.addView(ui.text("Play the edit and listen: if the joins land off the beat, the grid is off. Your blocks follow the grid when it changes.", 12f, 0.6f))
        content.addView(ui.button("Find the sections again") { findSections() })

        content.addView(ui.heading("Edit"))
        content.addView(ui.row(ui.button("Rename") { rename() }, ui.button("Export WAV") { export() }))
        content.addView(exportText)
        content.visibility = View.VISIBLE
        showAll()
    }

    private fun showAll() {
        original.beatsPerBar = edit.beatsPerBar
        strip.beatsPerBar = edit.beatsPerBar
        original.items = edit.sections.map { StripView.Item(it.start, it.beats, it.name) }
        strip.items = edit.blocks.map { StripView.Item(it.start, it.beats, it.name, it.crossfadeBeats) }
        selected = selected.coerceIn(0, maxOf(0, edit.blocks.size - 1))
        strip.selected = if (edit.blocks.isEmpty()) -1 else selected
        original.selected = selectedSection
        val lengthMs = (edit.beats * 60_000 / edit.bpm).toLong()
        val from = edit.what.ifBlank { edit.fromName }
        infoText.text = "${"%.1f".format(edit.bpm)} BPM · ${bars(edit.beats)} bars · ${Tracklist.time(lengthMs)}" +
            (if (from.isNotBlank()) " · from $from" else "") + "\nTap the name to rename."
        gridText.text = "${"%.2f".format(edit.bpm)} BPM, ${edit.beatsPerBar} beats a bar. The first \"one\" is at ${"%.2f".format(edit.firstBeat.toDouble() / edit.sampleRate)} s."
        undoButton.isEnabled = undo.isNotEmpty()
        redoButton.isEnabled = redo.isNotEmpty()
        fadeButton.text = "Fade out at the end: " + when (edit.fadeOutBeats) { 0.0 -> "none"; else -> "${bars(edit.fadeOutBeats)} bars" }
        showBlock()
        showSection()
    }

    private fun showBlock() {
        snapButton.text = "Snap: " + if (snapBeats == 4.0) "bar" else "beat"
        val b = edit.blocks.getOrNull(selected)
        if (b == null) {
            blockText.text = "Your edit is empty: add sections from the original above."
            joinButton.text = "Join: –"
            return
        }
        val starts = edit.starts()
        blockText.text = "Block ${selected + 1}: ${b.name}, ${barsText(b.beats)} long, at bar ${(starts[selected] / edit.beatsPerBar).toInt() + 1} of the edit " +
            "(bar ${floor(b.start / edit.beatsPerBar).toInt() + 1}${if (b.start % edit.beatsPerBar != 0.0) " + ${fmt(b.start % edit.beatsPerBar)} beats" else ""} of the original)"
        joinButton.text = "Join into this block: " + when (b.crossfadeBeats) {
            0.0 -> "quick cut"
            1.0 -> "1 beat crossfade"
            else -> "${barsText(b.crossfadeBeats)} crossfade"
        }
        joinButton.isEnabled = selected > 0
    }

    private fun showSection() {
        val s = edit.sections.getOrNull(selectedSection)
        sectionText.text = if (s == null) "No section picked." else
            "${s.name}: bars ${floor(s.start / edit.beatsPerBar).toInt() + 1}–${floor(s.end / edit.beatsPerBar).toInt()}, ${barsText(s.beats)}"
        original.selected = selectedSection
    }

    private fun bars(beats: Double) = fmt(beats / edit.beatsPerBar)
    private fun barsText(beats: Double): String {
        val b = beats / edit.beatsPerBar
        return if (b == 1.0) "1 bar" else if (b == round(b)) "${b.toInt()} bars" else if (beats == 1.0) "1 beat" else "${fmt(beats)} beats"
    }
    private fun fmt(v: Double) = if (v == round(v)) v.toInt().toString() else "%.2f".format(v).trimEnd('0').trimEnd('.')

    // ---------------------------------------------------------------- changes (all undoable)

    private fun change(block: () -> Unit) {
        undo.add(edit.toJson().toString())
        if (undo.size > 500) undo.removeAt(0)
        redo.clear()
        block()
        afterChange()
    }

    private fun afterChange() {
        player?.let { if (it.isPlaying) it.stop() }
        showAll()
        scheduleSave()
    }

    private fun undo() {
        val last = undo.removeLastOrNull() ?: return
        redo.add(edit.toJson().toString())
        restore(last)
    }

    /** Puts back a change that Undo took away. Any new change clears what Redo can do. */
    private fun redo() {
        val next = redo.removeLastOrNull() ?: return
        undo.add(edit.toJson().toString())
        restore(next)
    }

    private fun restore(data: String) {
        val old = Edit.fromData(data)
        edit.bpm = old.bpm; edit.firstBeat = old.firstBeat; edit.beatsPerBar = old.beatsPerBar
        edit.fadeInBeats = old.fadeInBeats; edit.fadeOutBeats = old.fadeOutBeats
        edit.sections.clear(); edit.sections.addAll(old.sections)
        edit.blocks.clear(); edit.blocks.addAll(old.blocks)
        afterChange()
    }

    private fun addSection(atEnd: Boolean) {
        val s = edit.sections.getOrNull(selectedSection) ?: return toast("Tap a section of the original first.")
        change {
            val b = Block(s.start, s.beats, s.name)
            val at = if (atEnd || edit.blocks.isEmpty()) edit.blocks.size else selected + 1
            edit.blocks.add(at, b)
            selected = at
        }
    }

    private fun moveBy(d: Int) {
        val to = selected + d
        if (selected !in edit.blocks.indices || to !in edit.blocks.indices) return
        change { edit.blocks.add(to, edit.blocks.removeAt(selected)); selected = to }
    }

    private fun copyBlock() {
        val b = edit.blocks.getOrNull(selected) ?: return
        change { edit.blocks.add(selected + 1, b.copy().also { it.crossfadeBeats = 0.0 }); selected++ }
    }

    private fun deleteBlock() {
        if (selected !in edit.blocks.indices) return
        change { edit.blocks.removeAt(selected); selected = selected.coerceAtMost(edit.blocks.size - 1).coerceAtLeast(0) }
    }

    /** Where to split the picked block: where it's playing, to the nearest bar or beat; else the middle. */
    private fun splitPoint(b: Block): Double {
        val p = player
        val starts = edit.starts()
        if (p != null && p.isPlaying && playingEdit) {
            val beat = p.positionFrames / edit.framesPerBeat - starts[selected]
            if (beat > 0 && beat < b.beats) {
                val snapped = round(beat / snapBeats) * snapBeats
                if (snapped > 0 && snapped < b.beats) return snapped
            }
        }
        val half = round(b.beats / 2 / snapBeats) * snapBeats
        return if (half > 0 && half < b.beats) half else b.beats / 2
    }

    private fun splitBlock() {
        val b = edit.blocks.getOrNull(selected) ?: return
        val at = splitPoint(b)
        change {
            val second = Block(b.start + at, b.beats - at, b.name)
            b.beats = at
            edit.blocks.add(selected + 1, second)
        }
    }

    private fun halve(first: Boolean) {
        val b = edit.blocks.getOrNull(selected) ?: return
        if (b.beats < 2) return
        change {
            val h = b.beats / 2
            if (!first) b.start += h
            b.beats = h
            if (!b.name.startsWith("½ ")) b.name = "½ " + b.name
        }
    }

    private fun resize(d: Int) {
        val b = edit.blocks.getOrNull(selected) ?: return
        val n = b.beats + d * snapBeats
        if (n < 1) return
        change { b.beats = n }
    }

    private fun shift(d: Int) {
        val b = edit.blocks.getOrNull(selected) ?: return
        change { b.start += d * snapBeats }
    }

    private fun cycleJoin() {
        val b = edit.blocks.getOrNull(selected) ?: return
        if (selected == 0) return
        val options = listOf(0.0, 1.0, 4.0, 16.0)
        val next = options[(options.indexOf(b.crossfadeBeats).coerceAtLeast(0) + 1) % options.size]
        change { b.crossfadeBeats = next.coerceAtMost(minOf(b.beats, edit.blocks[selected - 1].beats)) }
    }

    private fun cycleFade() {
        val options = listOf(0.0, 16.0, 32.0, 64.0)
        val next = options[(options.indexOf(edit.fadeOutBeats).coerceAtLeast(0) + 1) % options.size]
        change { edit.fadeOutBeats = next.coerceAtMost(edit.beats) }
    }

    private fun renameSection() {
        val s = edit.sections.getOrNull(selectedSection) ?: return toast("Tap a section of the original first.")
        askText("Rename section", s.name) { name -> change { s.name = name } }
    }

    private fun joinSection() {
        val i = selectedSection
        val s = edit.sections.getOrNull(i) ?: return toast("Tap a section of the original first.")
        val next = edit.sections.getOrNull(i + 1) ?: return
        change { s.beats = next.end - s.start; edit.sections.removeAt(i + 1) }
    }

    private fun splitSection() {
        val i = selectedSection
        val s = edit.sections.getOrNull(i) ?: return toast("Tap a section of the original first.")
        val half = round(s.beats / 2 / edit.beatsPerBar) * edit.beatsPerBar
        if (half <= 0 || half >= s.beats) return
        change {
            edit.sections.add(i + 1, Section(s.start + half, s.beats - half, s.name))
            s.beats = half
        }
    }

    private fun setBpm(bpm: Double) {
        val v = round(bpm.coerceIn(40.0, 250.0) * 100) / 100
        change {
            // Keep the first "one" where it is: the rest of the grid stretches around it.
            edit.bpm = v
        }
    }

    private fun nudge(ms: Int) = change { edit.firstBeat += ms * edit.sampleRate / 1000L }

    private fun shiftOne(beats: Int) = change {
        edit.firstBeat += (beats * edit.framesPerBeat).toLong()
        // Keep the edit sounding the same: the blocks move with their audio, not the grid.
        edit.blocks.forEach { it.start -= beats }
        edit.sections.forEach { it.start -= beats }
    }

    private fun findSections() {
        val r = reader ?: return
        infoText.text = "Finding the sections…"
        val copy = Edit.fromData(edit.toJson().toString())
        thread(name = "edit-sections") {
            val result = runCatching { Finder.run(copy, r, findGrid = false) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { change { edit.sections.clear(); edit.sections.addAll(copy.sections) } }
                    .onFailure { toast("Couldn't: ${it.message}"); showAll() }
            }
        }
    }

    // ---------------------------------------------------------------- playing

    private fun render(e: Edit) = EditRender(e, 2) { s, n -> reader?.read(s, n) ?: FloatArray(n * 2) }

    private fun playPause() {
        val p = player ?: return
        if (p.isPlaying) { p.stop(); return }
        playingEdit = true
        playStartBeat = 0.0
        p.play(render(edit), 0)
    }

    private fun playFromBlock() {
        val p = player ?: return
        if (edit.blocks.isEmpty()) return
        playingEdit = true
        p.play(render(edit), (edit.starts()[selected] * edit.framesPerBeat).toLong())
    }

    /** The picked section of the original, as it is. */
    private fun playSection() {
        val p = player ?: return
        val s = edit.sections.getOrNull(selectedSection) ?: return toast("Tap a section of the original first.")
        val solo = Edit.fromData(edit.toJson().toString()).apply {
            blocks.clear(); blocks += Block(s.start, s.beats, s.name); fadeOutBeats = 0.0
        }
        playingEdit = false
        playStartBeat = s.start
        p.play(render(solo), 0)
    }

    private fun showPosition() {
        val p = player ?: return
        if (!::playButton.isInitialized) return
        playButton.text = if (p.isPlaying) "■ Stop" else "▶ Play the edit"
        if (p.isPlaying) {
            val beat = p.positionFrames / edit.framesPerBeat
            if (playingEdit) {
                strip.playhead = beat
                original.playhead = -1.0
                val ms = (beat * 60_000 / edit.bpm).toLong()
                timeText.text = "${Tracklist.time(ms)} / ${Tracklist.time((edit.beats * 60_000 / edit.bpm).toLong())} · bar ${(beat / edit.beatsPerBar).toInt() + 1}"
            } else {
                strip.playhead = -1.0
                val first = edit.sections.firstOrNull()?.start ?: 0.0
                original.playhead = playStartBeat + beat - first
                timeText.text = "Playing the original: bar ${floor((playStartBeat + beat) / edit.beatsPerBar).toInt() + 1}"
            }
        } else {
            strip.playhead = -1.0
            original.playhead = -1.0
        }
    }

    // ---------------------------------------------------------------- saving and sharing

    private val saveRun = Runnable { flushSave() }

    private fun scheduleSave() {
        main.removeCallbacks(saveRun)
        main.postDelayed(saveRun, 1500)
    }

    private fun flushSave() {
        main.removeCallbacks(saveRun)
        val current = item ?: return
        val data = edit.toJson().toString()
        if (data == current.project.data) return
        io.execute {
            runCatching { item = store.save(item ?: current, data) }
                .onFailure { e -> Log.e(EditStore.TAG, "Couldn't save", e); main.post { toast("Couldn't save: ${e.message}") } }
        }
    }

    private fun askText(title: String, initial: String, done: (String) -> Unit) {
        val box = EditText(this).apply { setText(initial); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("OK") { _, _ -> box.text.toString().trim().takeIf { it.isNotEmpty() }?.let(done) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun rename() {
        val current = item ?: return
        askText("Rename the edit", current.name) { name ->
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
        if (edit.blocks.isEmpty()) return toast("The edit is empty.")
        exportText.text = "Exporting…"
        val copy = Edit.fromData(edit.toJson().toString())
        thread(name = "edit-export") {
            val result = runCatching { store.export(current, copy) { p -> runOnUiThread { exportText.text = "Exporting… $p%" } } }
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
                    runCatching { startActivity(Intent.createChooser(send, "Share the edit").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                }.onFailure { e -> Log.e(EditStore.TAG, "Export failed", e); exportText.text = "Export failed: ${e.message}" }
            }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    companion object {
        private const val EXTRA_FOLDER = "folder"

        fun open(context: Context, folder: String) =
            context.startActivity(Intent(context, EditActivity::class.java).putExtra(EXTRA_FOLDER, folder))
    }
}
