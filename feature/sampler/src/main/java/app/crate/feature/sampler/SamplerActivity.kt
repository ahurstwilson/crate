package app.crate.feature.sampler

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import app.crate.core.bugreport.CrateActivity
import app.crate.feature.recorder.RecorderService
import app.crate.feature.recorder.RecordingStore
import app.crate.feature.recorder.Tracklist
import app.crate.feature.recorder.Ui
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** The Sampler's first screen: make a kit from a recording or a file, or open one you've made. */
class SamplerActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val kits by lazy { KitStore(this) }
    private lateinit var listBox: LinearLayout
    private val status by lazy { ui.text("Reading your folder…", 14f, 0.7f) }

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) SectionActivity.openFile(this, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        listBox = ui.column()
        setContentView(ui.page(
            ui.title("Sampler"),
            ui.text("Chop a sound onto pads and play it, on the screen or on Push 2. The original is never changed: a kit keeps its own copy.", 14f, 0.7f),
            ui.gap(8),
            ui.button("New kit from a recording") { pickRecording() },
            ui.button("New kit from a file (MP3, WAV, FLAC…)") { pickFile.launch(arrayOf("audio/*")) },
            ui.button("Sample packs and sounds") { SoundsActivity.open(this) },
            ui.heading("Your kits"),
            status,
            listBox,
        ))
    }

    override fun onStart() {
        super.onStart()
        load()
    }

    private fun load() {
        if (!kits.hasFolder()) {
            status.text = "No folder chosen yet: choose one on Crate's first screen."
            return
        }
        thread(name = "kit-list") {
            val result = runCatching { kits.list() }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { show(it) }.onFailure {
                    Log.e(KitStore.TAG, "Couldn't list kits", it)
                    status.text = "Couldn't read your folder: ${it.message}"
                }
            }
        }
    }

    private fun show(items: List<KitStore.Item>) {
        listBox.removeAllViews()
        status.text = if (items.isEmpty()) "No kits yet." else "${items.size} kits, newest first"
        val date = SimpleDateFormat("d MMM yyyy", Locale.UK)
        items.forEach { item ->
            val k = item.kit
            val seconds = "%.1f s".format(k.frames / Kit.RATE.toDouble())
            listBox.addView(ui.card(
                ui.text(item.name, 17f),
                ui.text("${k.slices().size} slices · $seconds · ${date.format(Date(item.project.createdAt))}" +
                    (k.from.what.ifBlank { k.from.name }.takeIf { it.isNotBlank() }?.let { " · from $it" } ?: ""), 13f, 0.7f),
            ).apply { setOnClickListener { KitActivity.open(this@SamplerActivity, item.folderName) } })
        }
    }

    private fun pickRecording() {
        thread(name = "recording-list") {
            val result = runCatching { RecordingStore(this).list() }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val all = result.getOrElse {
                    AlertDialog.Builder(this).setMessage("Couldn't read your recordings: ${it.message}").setPositiveButton("OK", null).show()
                    return@runOnUiThread
                }.filter { it.folderName != RecorderService.liveFolder }
                if (all.isEmpty()) {
                    AlertDialog.Builder(this).setMessage("No recordings yet. Record something in Recorder first, or use a file.")
                        .setPositiveButton("OK", null).show()
                    return@runOnUiThread
                }
                val date = SimpleDateFormat("d MMM, HH:mm", Locale.UK)
                val labels = all.map { "${it.name}\n${date.format(Date(it.recording.startedAt))} · ${Tracklist.time(it.recording.lengthMs)}" }
                AlertDialog.Builder(this)
                    .setTitle("Which recording?")
                    .setItems(labels.toTypedArray()) { _, i -> SectionActivity.openRecording(this, all[i].folderName) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    companion object {
        fun intent(context: android.content.Context) = Intent(context, SamplerActivity::class.java)
    }
}
