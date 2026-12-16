package app.crate.feature.sampler

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import app.crate.core.bugreport.CrateActivity
import app.crate.core.ui.Ui
import kotlin.concurrent.thread

/**
 * Sample packs: import a zip, browse its sounds by kind, listen, pick some and make a kit of them,
 * or make a drum kit from a whole pack in one go.
 */
class SoundsActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val store by lazy { PackStore(this) }

    private var packs: List<PackStore.Item> = emptyList()
    /** -1 = every pack. */
    private var packShown = -1
    /** null = every kind. */
    private var kindShown: String? = null
    private var search = ""
    private val picked = LinkedHashMap<String, Pair<PackStore.Item, Sound>>()

    private lateinit var status: TextView
    private lateinit var packButton: Button
    private lateinit var kindButton: Button
    private lateinit var packTools: LinearLayout
    private lateinit var makeButton: Button
    private lateinit var listBox: LinearLayout
    private lateinit var starterButton: Button
    private var busy = false

    private val pickZip = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) import(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = ui.text("Reading your folder…", 14f, 0.7f)
        packButton = ui.button("Pack: all") { choosePack() }
        kindButton = ui.button("Kind: all") { chooseKind() }
        val searchBox = EditText(this).apply {
            hint = "Search names"
            inputType = InputType.TYPE_CLASS_TEXT
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: Editable?) { search = e.toString().trim().lowercase(); showList() }
            })
        }
        packTools = ui.column(
            ui.button("Make a drum kit from this pack") { drumKit() },
            ui.button("Licence and read-me files") { documents() },
        ).apply { visibility = View.GONE }
        makeButton = ui.button("") { makeFromPicked() }.apply { visibility = View.GONE }
        listBox = ui.column()
        starterButton = ui.button("Add Crate's own drums (made by the app, free to use)") { addStarter() }.apply { visibility = View.GONE }
        setContentView(ui.page(
            ui.title("Sounds"),
            ui.text("Sample packs you've imported. Tap a sound to hear it. Pick sounds to make a kit of them: each goes on its own pad.", 14f, 0.7f),
            ui.button("Import a sample pack (zip)") { if (!busy) pickZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
            starterButton,
            status,
            ui.row(packButton, kindButton),
            searchBox,
            packTools,
            makeButton,
            listBox,
        ))
        load()
    }

    override fun onStop() {
        stopPreview()
        super.onStop()
    }

    private fun load() {
        thread(name = "pack-list") {
            val result = runCatching { store.list() }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess {
                    packs = it
                    starterButton.visibility = if (it.any { p -> p.pack.name == StarterDrums.PACK_NAME }) View.GONE else View.VISIBLE
                    if (packShown >= packs.size) packShown = -1
                    showList()
                }.onFailure {
                    Log.e(KitStore.TAG, "Couldn't list packs", it)
                    status.text = "Couldn't read your Samples folder: ${it.message}"
                }
            }
        }
    }

    // ---------------------------------------------------------------- import

    private fun import(uri: android.net.Uri) {
        busy = true
        status.text = "Importing… (a big pack takes a minute)"
        thread(name = "pack-import") {
            val result = runCatching { store.import(uri) { text -> runOnUiThread { status.text = text } } }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { r ->
                    val p = r.item.pack
                    val kinds = p.sounds.groupingBy { it.category }.eachCount()
                    val notes = listOfNotNull(
                        if (r.skippedAiff > 0) "${r.skippedAiff} AIFF files were left out: Android can't play them." else null,
                        if (r.skipped > 0) "${r.skipped} other files (not sounds) were left out." else null,
                        if (p.documents.isNotEmpty()) "It came with ${p.documents.size} licence or read-me files: worth a look before you publish anything using these sounds." else null,
                    )
                    AlertDialog.Builder(this).setTitle("Imported ${p.name}")
                        .setMessage("${p.sounds.size} sounds, in Samples/${p.name} in your folder.\n" +
                            Categories.ALL.filter { kinds.containsKey(it) }.joinToString(", ") { "${kinds[it]} $it" } +
                            (if (notes.isEmpty()) "" else "\n\n" + notes.joinToString("\n")))
                        .setPositiveButton("OK", null).show()
                    load()
                    packShown = -1
                }.onFailure {
                    Log.e(KitStore.TAG, "Import failed", it)
                    status.text = "Couldn't import it: ${it.message}"
                }
            }
        }
    }

    /** Writes Crate's own drums into Samples/, then offers the drum kit straight away. */
    private fun addStarter() {
        if (busy) return
        busy = true
        status.text = "Making the drums…"
        thread(name = "starter-drums") {
            val result = runCatching { store.addStarter() }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { item ->
                    AlertDialog.Builder(this).setTitle("${item.pack.sounds.size} drums added")
                        .setMessage("They're in Samples/${StarterDrums.PACK_NAME} in your folder, made by Crate, so they're yours to use anywhere. Make a kit of them now?")
                        .setPositiveButton("Make the kit") { _, _ ->
                            makeKit("${StarterDrums.PACK_NAME} kit", DrumRack.layout(item.pack.sounds).map { s -> s?.let { item to it } }, "Crate's own drums")
                        }
                        .setNegativeButton("Not now", null).show()
                    load()
                }.onFailure {
                    Log.e(KitStore.TAG, "Couldn't add the drums", it)
                    status.text = "Couldn't add the drums: ${it.message}"
                }
            }
        }
    }

    // ---------------------------------------------------------------- browsing

    private fun shownPacks(): List<PackStore.Item> = if (packShown in packs.indices) listOf(packs[packShown]) else packs

    private fun choosePack() {
        if (packs.isEmpty()) return
        val labels = listOf("All packs") + packs.map { "${it.pack.name} (${it.pack.sounds.size})" }
        AlertDialog.Builder(this).setTitle("Which pack?").setItems(labels.toTypedArray()) { _, i ->
            packShown = i - 1
            showList()
        }.show()
    }

    private fun chooseKind() {
        val counts = shownPacks().flatMap { it.pack.sounds }.groupingBy { it.category }.eachCount()
        val kinds = Categories.ALL.filter { counts.containsKey(it) }
        val labels = listOf("All kinds") + kinds.map { "$it (${counts[it]})" }
        AlertDialog.Builder(this).setTitle("Which kind of sound?").setItems(labels.toTypedArray()) { _, i ->
            kindShown = if (i == 0) null else kinds[i - 1]
            showList()
        }.show()
    }

    private fun showList() {
        packButton.text = "Pack: " + (packs.getOrNull(packShown)?.pack?.name ?: "all")
        kindButton.text = "Kind: " + (kindShown ?: "all")
        packTools.visibility = if (packShown in packs.indices) View.VISIBLE else View.GONE
        showPicked()
        listBox.removeAllViews()
        if (packs.isEmpty()) {
            status.text = "No packs yet. Import one (a zip of WAV or MP3 sounds, as sample packs usually come), or add Crate's own drums."
            return
        }
        val sounds = shownPacks().flatMap { item -> item.pack.sounds.map { item to it } }.filter { (_, s) ->
            (kindShown == null || s.category == kindShown) && (search.isEmpty() || s.path.lowercase().contains(search))
        }
        status.text = "${sounds.size} sounds" + if (sounds.size > MAX_ROWS) " (showing the first $MAX_ROWS: pick a kind or search to narrow it down)" else ""
        sounds.take(MAX_ROWS).forEach { (item, s) -> listBox.addView(row(item, s)) }
    }

    private fun row(item: PackStore.Item, s: Sound): View {
        val id = item.pack.name + "/" + s.path
        val details = listOfNotNull(
            s.category,
            if (s.seconds > 0) "%.1f s".format(s.seconds) else null,
            if (s.loop) "loop" else null,
            if (s.bpm > 0) "%.0f BPM".format(s.bpm) else null,
            if (packShown < 0) item.pack.name else null,
        ).joinToString(" · ")
        val texts = ui.column(ui.text(s.name, 15f), ui.text(details, 12f, 0.6f)).apply {
            setOnClickListener { preview(item, s) }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(0, ui.dp(8), ui.dp(8), ui.dp(8))
        }
        val pick = ui.button(if (picked.containsKey(id)) "✓ Picked" else "Pick") {}
        pick.isSelected = picked.containsKey(id)
        pick.setOnClickListener {
            if (picked.remove(id) == null) {
                if (picked.size >= Kit.PADS) return@setOnClickListener toast("A kit has 64 pads: that's the most.")
                picked[id] = item to s
            }
            pick.text = if (picked.containsKey(id)) "✓ Picked" else "Pick"
            pick.isSelected = picked.containsKey(id)
            showPicked()
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(texts)
            addView(pick)
        }
    }

    private fun showPicked() {
        makeButton.visibility = if (picked.isEmpty()) View.GONE else View.VISIBLE
        makeButton.text = "Make a kit from the ${picked.size} picked sound" + if (picked.size == 1) "" else "s"
    }

    private fun documents() {
        val item = packs.getOrNull(packShown) ?: return
        val docs = item.pack.documents
        val reminder = "Packs come with their own rules. Most let you use the sounds in your own music, " +
            "but not share the sounds on their own. Check before you publish a mix that uses them."
        if (docs.isEmpty()) {
            AlertDialog.Builder(this).setTitle("No licence files in this pack").setMessage("$reminder\n\nThis pack didn't include any: check where you got it.")
                .setPositiveButton("OK", null).show()
            return
        }
        AlertDialog.Builder(this).setTitle(reminder).setItems(docs.toTypedArray()) { _, i -> openDocument(item, docs[i]) }
            .setNegativeButton("Close", null).show()
    }

    private fun openDocument(item: PackStore.Item, path: String) {
        thread {
            val file = runCatching { store.file(item, path) }.getOrNull()
            runOnUiThread {
                if (file == null) return@runOnUiThread toast("Couldn't find $path")
                val type = when (path.substringAfterLast('.').lowercase()) {
                    "pdf" -> "application/pdf"
                    "html", "htm" -> "text/html"
                    else -> "text/plain"
                }
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(file.uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }.onFailure { toast("No app on the phone can open that file.") }
            }
        }
    }

    // ---------------------------------------------------------------- listening

    private var track: AudioTrack? = null
    private var previewJob = 0

    private fun preview(item: PackStore.Item, s: Sound) {
        stopPreview()
        val job = ++previewJob
        thread(name = "pack-preview") {
            val result = runCatching { store.load(item, s.path, PREVIEW_SECONDS) }
            runOnUiThread {
                if (job != previewJob || isDestroyed) return@runOnUiThread
                result.onSuccess { play(it) }.onFailure { toast("Couldn't play it: ${it.message}") }
            }
        }
    }

    private fun play(stereo: FloatArray) {
        if (stereo.isEmpty()) return
        runCatching {
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(Kit.RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(stereo.size * 4)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            t.write(stereo, 0, stereo.size, AudioTrack.WRITE_BLOCKING)
            t.play()
            track = t
        }.onFailure { Log.e(KitStore.TAG, "Preview failed", it) }
    }

    private fun stopPreview() {
        track?.let { runCatching { it.stop() }; it.release() }
        track = null
    }

    // ---------------------------------------------------------------- making kits

    private fun makeFromPicked() {
        val list = picked.values.toList()
        val packNames = list.map { it.first.pack.name }.distinct()
        askName(if (packNames.size == 1) "${packNames[0]} picks" else "Picked sounds") { name ->
            makeKit(name, list, "${list.size} sounds from ${packNames.joinToString(", ")}")
        }
    }

    private fun drumKit() {
        val item = packs.getOrNull(packShown) ?: return
        val rack = DrumRack.layout(item.pack.sounds)
        if (rack.isEmpty()) return toast("No single drum hits found in this pack (only loops or other sounds).")
        askName("${item.pack.name} kit") { name ->
            makeKit(name, rack.map { s -> s?.let { item to it } }, "drum kit from ${item.pack.name}")
        }
    }

    private fun askName(suggested: String, then: (String) -> Unit) {
        val edit = EditText(this).apply { setText(suggested); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        AlertDialog.Builder(this).setTitle("Name the kit").setView(edit)
            .setPositiveButton("Make it") { _, _ -> then(edit.text.toString().trim().ifBlank { suggested }) }
            .setNegativeButton("Cancel", null).show()
    }

    /**
     * Loads each sound, leaves off silence before and after single hits (not loops: their length
     * is their timing), and joins them into one kit, one sound per pad. A null leaves a pad empty.
     */
    private fun makeKit(name: String, sounds: List<Pair<PackStore.Item, Sound>?>, what: String) {
        if (busy) return
        busy = true
        stopPreview()
        status.text = "Making the kit…"
        thread(name = "pack-kit") {
            var missing = 0
            val result = runCatching {
                val parts = sounds.mapIndexed { i, ref ->
                    if (i % 4 == 0) runOnUiThread { status.text = "Making the kit… ${i + 1} of ${sounds.size}" }
                    ref?.let { (item, s) ->
                        runCatching { store.load(item, s.path, if (s.loop) LOOP_SECONDS else HIT_SECONDS) }
                            .onFailure { Log.e(KitStore.TAG, "Couldn't load ${s.path}", it); missing++ }
                            .getOrNull()?.let { if (s.loop) it else trimHit(it) }
                    }
                }
                val joined = KitJoin.join(parts)
                val kit = Kit(from = From(kind = From.PACK, name = name, what = what), cutBy = Kit.HAND)
                kit.cuts.addAll(joined.cuts)
                kit.ends.putAll(joined.ends)
                KitStore(this).create(name, kit, joined.stereo) to joined.shortened
            }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { (item, shortened) ->
                    picked.clear()
                    showList()
                    val notes = listOfNotNull(
                        if (missing > 0) "$missing sounds couldn't be read, so their pads are empty." else null,
                        if (shortened > 0) "$shortened long sounds were shortened to fit (a kit holds ${Kit.MAX_SECONDS / 60} minutes in all)." else null,
                    )
                    if (notes.isNotEmpty()) Toast.makeText(this, notes.joinToString(" "), Toast.LENGTH_LONG).show()
                    KitActivity.open(this, item.folderName)
                }.onFailure {
                    Log.e(KitStore.TAG, "Couldn't make the kit", it)
                    status.text = "Couldn't make the kit: ${it.message}"
                }
            }
        }
    }

    private fun trimHit(stereo: FloatArray): FloatArray {
        val r = Slicer.sound(Slicer.mono(stereo), Kit.RATE)
        val a = (r.first * 2).toInt().coerceIn(0, stereo.size)
        val b = ((r.last + 1) * 2).toInt().coerceIn(a, stereo.size)
        return if (b - a < 2) stereo else stereo.copyOfRange(a, b)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    companion object {
        private const val MAX_ROWS = 150
        private const val PREVIEW_SECONDS = 15
        private const val HIT_SECONDS = 10
        private const val LOOP_SECONDS = 30

        fun open(context: Context) = context.startActivity(Intent(context, SoundsActivity::class.java))
    }
}
