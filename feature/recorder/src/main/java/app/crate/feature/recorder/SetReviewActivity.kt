package app.crate.feature.recorder

import app.crate.core.ui.Look
import app.crate.core.ui.Ui
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.crate.core.bugreport.CrateActivity
import app.crate.core.storage.Wav
import app.crate.feature.records.Record
import app.crate.feature.records.RecordsRepo
import app.crate.feature.records.Track
import org.json.JSONObject
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Set review: the set as a row of records with the blends between them. For each record, its
 * tempo in the set (and the pitch it was played at, if Records knows its tempo); for each blend,
 * how far apart the beats were as it went on, and the fader change that would have held it.
 * Where the tempo changed with no record tapped, suggestions from your collection.
 * It's for learning your corrections, not for judging the set.
 */
class SetReviewActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val store by lazy { RecordingStore(this) }
    private val io = Executors.newSingleThreadExecutor { Thread(it, "review-save") }

    @Volatile private var item: RecordingStore.Item? = null
    private var player: WavPlayer? = null
    @Volatile private var closing = false
    private var analysing = false
    /** What the check for untapped records heard, for this run only (not saved): one line per stretch checked. */
    @Volatile private var checks: List<String> = emptyList()

    private lateinit var titleText: TextView
    private lateinit var infoText: TextView
    private lateinit var progressText: TextView
    private lateinit var listBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val folder = intent.getStringExtra(EXTRA_FOLDER) ?: return finish()
        titleText = ui.title("Set review")
        infoText = ui.text("", 13f, 0.7f)
        progressText = ui.text("Opening…", 14f, 0.8f)
        listBox = ui.column()
        setContentView(ui.page(
            titleText,
            infoText,
            ui.text("Each record's tempo in the set, and for each blend, how far apart the beats were as it went on. " +
                "Green: together. Amber, then red: coming apart. It's for learning your corrections, not for judging the set.", 13f, 0.6f),
            progressText,
            listBox,
            ui.button("Review again") { analyse() },
        ))
        thread(name = "review-open") {
            val result = runCatching {
                val opened = store.open(folder) ?: error("Couldn't find Projects/$folder")
                val file = store.audioFile(opened) ?: error("The audio file is missing")
                opened to runCatching { WavPlayer(this, file.uri) }.getOrNull()
            }
            runOnUiThread {
                if (isDestroyed) { result.getOrNull()?.second?.release(); return@runOnUiThread }
                result.onSuccess { (it, p) ->
                    item = it
                    player = p
                    val r = it.recording
                    titleText.text = "Set review"
                    infoText.text = "${it.name} · ${Tracklist.time(r.lengthMs)} · ${r.trackCount} records"
                    RecordsRepo.load(this) {
                        val kept = r.review.takeIf { s -> s.isNotEmpty() }?.let { s -> runCatching { SetReview.Result.fromJson(JSONObject(s)) }.getOrNull() }
                        if (kept != null && kept.tracklist == SetReview.signature(r)) show(kept) else analyse()
                    }
                }.onFailure { progressText.text = "Couldn't open it: ${it.message}" }
            }
        }
    }

    override fun onStop() {
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        closing = true
        player?.release()
        io.shutdown()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- analysing

    private fun analyse() {
        val current = item ?: return
        if (analysing) return
        val rec = current.recording
        if (rec.trackCount == 0) {
            progressText.text = "This recording has no tracklist yet. Add the records (Now playing) on the recording's screen, then review it."
            return
        }
        analysing = true
        checks = emptyList()
        listBox.removeAllViews()
        progressText.text = "Listening to the set…"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val collection = RecordsRepo.collection
        val saved = rec.sorted().filter { it.isMusic }.associate { e -> e.atMs to savedBpm(collection, e) }
        thread(name = "review") {
            val result = runCatching { run(current, saved) { text -> runOnUiThread { progressText.text = text } } }
            runOnUiThread {
                analysing = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { res ->
                    current.recording.review = res.toJson().toString()
                    save(current)
                    show(res)
                }.onFailure { e ->
                    Log.e(RecordingStore.TAG, "Review failed", e)
                    progressText.text = "Couldn't review it: ${e.message}"
                }
            }
        }
    }

    private fun savedBpm(c: app.crate.feature.records.Collection?, e: Entry): Double {
        if (e.bpm > 0) return e.bpm
        val r = c?.record(e.instanceId) ?: return 0.0
        return r.tracks.firstOrNull { it.position == e.position }?.bpm ?: 0.0
    }

    /** The analysis itself (background thread). */
    private fun run(item: RecordingStore.Item, saved: Map<Long, Double>, progress: (String) -> Unit): SetReview.Result {
        val rec = item.recording
        val file = store.audioFile(item) ?: error("The audio file is missing")
        contentResolver.openFileDescriptor(file.uri, "r")!!.use { pfd ->
            val audio = Region(FileInputStream(pfd.fileDescriptor).channel)
            val length = audio.lengthMs
            val music = rec.sorted().filter { it.isMusic && it.atMs < length }
            val starts = music.map { it.atMs }
            val ends = starts.drop(1) + length

            // Each record's tempo, from a stretch where it plays alone: after the blend in, before the blend out.
            val measured = music.mapIndexed { i, e ->
                if (closing) throw InterruptedException()
                progress("Finding each record's tempo… ${i + 1} of ${music.size}")
                val a = starts[i] + if (i == 0) 5_000 else 45_000
                val b = ends[i] - 10_000
                val (from, to) = if (b - a >= 15_000) a to minOf(b, a + 60_000) else starts[i] to ends[i]
                val (bpm, sure) = if (to - from >= 8_000) SetReview.tempo(audio.mono(from, to - from), audio.rate) else 0.0 to 0.0
                SetReview.Measured(e.atMs, e.forTracklist().ifBlank { e.describe() }, bpm, sure, saved[e.atMs] ?: 0.0)
            }

            // Each blend: from when the record went on, for up to two minutes.
            val blends = (1 until music.size).map { i ->
                if (closing) throw InterruptedException()
                progress("Listening to the blends… ${i} of ${music.size - 1}")
                val out = measured[i - 1]
                val inn = measured[i]
                val bpm = when {
                    out.sure >= SURE -> out.bpm
                    inn.sure >= SURE -> inn.bpm
                    else -> maxOf(out.bpm, inn.bpm)
                }
                val len = minOf(SetReview.BLEND_MAX_MS, ends[i] - starts[i])
                val steps = if (bpm > 0 && len > 10_000) SetReview.blend(audio.mono(starts[i], len), audio.rate, bpm) else emptyList()
                val rel = if (out.sure >= SURE && inn.sure >= SURE) SetReview.relative(out.bpm, inn.bpm) else null
                SetReview.Blend(starts[i], steps, rel)
            }

            // Stretches with no record tapped (long enough for two records): look for a tempo change.
            val changes = ArrayList<SetReview.Change>()
            val heard = ArrayList<String>()
            val bounds = listOf(0L) + starts + length
            for (k in 0 until bounds.size - 1) {
                val a = bounds[k]
                val b = bounds[k + 1]
                if (b - a < SetReview.UNTAPPED_MIN_MS) continue
                progress("Looking for records you didn't tap…")
                val tempos = ArrayList<Pair<Long, Double>>()
                val every = ArrayList<String>()
                var t = a + 30_000
                while (t + 20_000 < b) {
                    if (closing) throw InterruptedException()
                    val (bpm, sure) = SetReview.tempo(audio.mono(t, 20_000), audio.rate)
                    if (sure >= SURE) tempos += (t + 10_000) to bpm
                    every += "${Tracklist.time(t + 10_000)} " + if (sure >= SURE) "%.0f".format(bpm) else "?"
                    t += 30_000
                }
                val line = "Looked for a record you didn't tap from ${Tracklist.time(a)} to ${Tracklist.time(b)}. " +
                    "The tempo every 30 s (? = couldn't tell): ${every.joinToString(", ")}."
                Log.i(RecordingStore.TAG, "Review: $line")
                heard += line
                for (at in SetReview.unmarkedChanges(tempos)) {
                    val i = tempos.indexOfFirst { it.first == at }
                    changes += SetReview.Change(at - 15_000, tempos[i - 1].second, tempos[i].second)
                }
            }
            if (heard.isEmpty()) heard += "No stretch without a tap was ${SetReview.UNTAPPED_MIN_MS / 60_000} minutes or longer, so it didn't look for records you didn't tap."
            checks = heard
            return SetReview.Result(SetReview.signature(rec), measured, blends, changes)
        }
    }

    /** Reads stretches of the recording as mono. */
    private class Region(private val ch: FileChannel) {
        private val info = Wav.read(ch, toEnd = true)
        val rate = info.sampleRate
        val lengthMs = info.frames * 1000 / rate

        fun mono(fromMs: Long, lengthMs: Long): FloatArray {
            val start = (fromMs * rate / 1000).coerceIn(0, info.frames)
            val frames = minOf(lengthMs * rate / 1000, info.frames - start).toInt().coerceAtLeast(0)
            val bytes = ByteBuffer.allocate(frames * info.bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
            var pos = info.dataStart + start * info.bytesPerFrame
            while (bytes.hasRemaining()) { val r = ch.read(bytes, pos); if (r <= 0) break; pos += r }
            bytes.flip()
            val n = bytes.remaining() / info.bytesPerFrame
            return FloatArray(n) {
                var s = 0f
                repeat(info.channels) { s += sample(bytes) }
                s / info.channels
            }
        }

        private fun sample(b: ByteBuffer): Float = when {
            info.format == 3 && info.bits == 32 -> b.float
            info.bits == 16 -> b.short / 32768f
            info.bits == 24 -> {
                val v = (b.get().toInt() and 0xFF) or ((b.get().toInt() and 0xFF) shl 8) or (b.get().toInt() shl 16)
                v / 8_388_608f
            }
            info.bits == 32 -> b.int / 2_147_483_648f
            else -> { b.get(); 0f }
        }
    }

    // ---------------------------------------------------------------- showing

    private fun show(res: SetReview.Result) {
        listBox.removeAllViews()
        val drifted = res.blends.count { it.driftedAt >= 0 }
        progressText.text = "${res.records.size} records, ${res.blends.size} blends" +
            (if (res.blends.isNotEmpty()) ": $drifted came apart somewhere" else "") +
            (if (res.changes.isNotEmpty()) ". ${res.changes.size} places where the record may have changed without a tap." else ".")
        val items = ArrayList<Pair<Long, () -> View>>()
        res.records.forEach { m -> items += m.atMs to { recordCard(m) } }
        res.blends.forEachIndexed { i, b -> items += (b.atMs - 1) to { blendCard(i + 1, b, res.records.getOrNull(i), res.records.getOrNull(i + 1)) } }
        res.changes.forEach { c -> items += c.atMs to { changeCard(c) } }
        items.sortedBy { it.first }.forEach { listBox.addView(it.second()) }
        // What the untapped-record check heard (only straight after reviewing, not when reopened).
        checks.forEach { listBox.addView(ui.card(ui.text(it, 13f, 0.7f))) }
    }

    private fun recordCard(m: SetReview.Measured): View {
        val lines = ArrayList<String>()
        if (m.bpm <= 0) lines += "Couldn't find its tempo."
        else {
            lines += "Tempo in the set: ${"%.1f".format(m.bpm)} BPM" + if (m.sure < SURE) " (unsure)" else ""
            if (m.savedBpm > 0) SetReview.playedAt(m.bpm, m.savedBpm)?.let { p ->
                lines += "Played at about ${"%+.1f".format(p * 100)}% (saved tempo ${"%.1f".format(m.savedBpm)} at 0%)"
            }
        }
        val card = ui.card(ui.text("✓ ${Tracklist.time(m.atMs)}  ${m.label}", 16f), ui.text(lines.joinToString("\n"), 13f, 0.75f))
        val buttons = arrayListOf<View>(ui.button("Play from here") { playFrom(m.atMs) })
        val entry = item?.recording?.sorted()?.firstOrNull { it.atMs == m.atMs && it.kind == Entry.TRACK && it.instanceId != 0L }
        if (entry != null && m.bpm > 0 && m.sure >= SURE) {
            buttons += ui.button("Save ${"%.1f".format(m.bpm)} BPM to Records") { saveBpm(entry, m.bpm) }
        }
        card.addView(ui.row(*buttons.toTypedArray()))
        if (buttons.size > 1) card.addView(ui.text("Only save it if you played this record at 0% pitch: then this is its exact tempo.", 12f, 0.6f))
        return card
    }

    private fun blendCard(n: Int, b: SetReview.Blend, out: SetReview.Measured?, inn: SetReview.Measured?): View {
        val graph = DriftView(this).apply { steps = b.steps }
        return ui.card(
            ui.text("Blend $n: ${out?.label ?: "?"} → ${inn?.label ?: "?"}", 14f, 0.85f),
            graph,
            ui.text(SetReview.describe(b), 13f, 0.8f),
            ui.button("Play the blend") { playFrom((b.atMs - 5_000).coerceAtLeast(0)) },
        )
    }

    private fun changeCard(c: SetReview.Change): View {
        val card = ui.card(
            ui.text("? ${Tracklist.time(c.atMs)}  The tempo changed here (${"%.0f".format(c.fromBpm)} → ${"%.0f".format(c.toBpm)} BPM): a record you didn't tap?", 15f),
            ui.button("Listen here") { playFrom(c.atMs) },
        )
        val collection = RecordsRepo.collection
        val candidates = collection?.allTracks()?.filter { it.second.bpm > 0 }?.map { it to it.second.bpm }.orEmpty()
        val picks = SetReview.suggestions(c.toBpm, candidates)
        if (picks.isEmpty()) card.addView(ui.text("No records with a saved tempo that would fit. Add it by hand on the recording's screen.", 12f, 0.6f))
        else {
            card.addView(ui.text("Records with a tempo that fits (tap one to add it to the tracklist here):", 12f, 0.6f))
            picks.forEach { (pair, pitch) ->
                val (r, t) = pair
                card.addView(ui.button("${t.artist.ifBlank { r.artist }} – ${t.title} (${r.title}, ${t.position}) at ${"%+.1f".format(pitch * 100)}%") {
                    addFound(c.atMs, r, t)
                })
            }
        }
        return card
    }

    private fun addFound(atMs: Long, r: Record, t: Track) {
        val current = item ?: return
        current.recording.entries += Entry(atMs, Entry.TRACK, artist = t.artist.ifBlank { r.artist }, title = t.title, record = r.title,
            position = t.position, instanceId = r.instanceId, bpm = t.bpm)
        save(current)
        toast("Added to the tracklist. Reviewing again…")
        analyse()
    }

    private fun saveBpm(e: Entry, bpm: Double) {
        val c = RecordsRepo.collection ?: return toast("Records isn't open.")
        val t = c.record(e.instanceId)?.tracks?.firstOrNull { it.position == e.position } ?: return toast("Couldn't find that track in Records.")
        t.bpm = (bpm * 100).let { kotlin.math.round(it) / 100 }
        t.bpmSource = "listen"
        t.bpmTaps = 0
        t.bpmAt = System.currentTimeMillis()
        RecordsRepo.save()
        toast("Saved ${"%.2f".format(t.bpm)} BPM to ${t.title}.")
    }

    private fun playFrom(ms: Long) {
        val p = player ?: return toast("Couldn't open the audio for playing.")
        p.seekTo(ms)
        p.play()
    }

    private fun save(current: RecordingStore.Item) {
        val snapshot = Recording.fromJson(current.recording.toJson())
        io.execute {
            runCatching { val s = store.save(item ?: current, snapshot); item = RecordingStore.Item(s.handle, s.project, current.recording) }
                .onFailure { Log.e(RecordingStore.TAG, "Couldn't save the review", it) }
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    /** How far apart the beats were through a blend: green together, amber, then red. */
    private class DriftView(context: Context) : View(context) {
        var steps: List<SetReview.Step> = emptyList()
            set(v) { field = v; invalidate() }
        private val density = context.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init { minimumHeight = (90 * density).toInt() }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            paint.style = Paint.Style.FILL
            paint.color = Look.well
            canvas.drawRect(0f, 0f, w, h, paint)
            if (steps.isEmpty()) return
            val maxMs = maxOf(80.0, steps.maxOf { it.apartMs })
            val endMs = maxOf(steps.last().atMs + 1000, 30_000L).toFloat()
            fun x(ms: Long) = ms / endMs * w
            fun y(apart: Double) = (h - 6 * density - (apart / maxMs * (h - 12 * density))).toFloat()
            // The "together" line.
            paint.color = Look.alpha(Look.green, 0x55)
            paint.strokeWidth = 1 * density
            canvas.drawLine(0f, y(SetReview.TOGETHER_MS), w, y(SetReview.TOGETHER_MS), paint)
            paint.strokeWidth = 2 * density
            paint.color = Look.alpha(Look.text, 0x88)
            for (i in 1 until steps.size) canvas.drawLine(x(steps[i - 1].atMs), y(steps[i - 1].apartMs), x(steps[i].atMs), y(steps[i].apartMs), paint)
            for (s in steps) {
                paint.color = when {
                    s.apartMs < SetReview.TOGETHER_MS -> Look.green
                    s.apartMs < 40 -> Look.amber
                    else -> Look.red
                }
                canvas.drawCircle(x(s.atMs), y(s.apartMs), 4 * density, paint)
            }
            paint.color = Look.alpha(Look.text, 0xAA)
            paint.textSize = 11 * density
            canvas.drawText("${maxMs.toInt()} ms apart", 4 * density, 12 * density, paint)
        }
    }

    companion object {
        private const val EXTRA_FOLDER = "folder"
        /** Below this, a tempo is a guess. */
        private const val SURE = 0.2

        fun intent(context: Context, folderName: String) =
            Intent(context, SetReviewActivity::class.java).putExtra(EXTRA_FOLDER, folderName)
    }
}
