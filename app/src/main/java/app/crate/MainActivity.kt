package app.crate

import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.usb.UsbManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.crate.core.ui.Look
import app.crate.core.ui.Ui
import app.crate.core.audio.GearStatusReader
import app.crate.core.bugreport.AppInfo
import app.crate.core.bugreport.CrateActivity
import app.crate.core.storage.ProjectStore
import app.crate.core.storage.StorageFolder
import app.crate.feature.editor.EditorTool
import app.crate.feature.live.LiveTool
import app.crate.feature.recorder.RecorderTool
import app.crate.feature.records.RecordsTool
import app.crate.feature.sampler.SamplerTool
import app.crate.feature.studio.StudioTool
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : CrateActivity() {
    private val storage by lazy { StorageFolder(this) }
    private lateinit var gearText: TextView
    private lateinit var folderText: TextView
    private lateinit var projectText: TextView
    private lateinit var testProjectButton: Button

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { storage.remember(uri) }
                .onFailure { Log.e(TAG, "Couldn't keep folder access", it) }
            RecordsTool.folderChanged()
        }
        showFolder()
    }

    // Refresh the gear panel when USB devices come and go.
    private val usbChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshGear()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildScreen())
        showFolder()
        refreshGear()
        if (storage.treeUri == null) askForFolder()
    }

    override fun onRestart() {
        super.onRestart()
        refreshGear() // picks up a newly measured round trip
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(usbChanged, IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }, RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        unregisterReceiver(usbChanged)
        super.onStop()
    }

    private val ui by lazy { Ui(this) }

    private fun buildScreen(): View {
        val info = packageManager.getPackageInfo(packageName, 0)
        val format = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.UK)
        gearText = monoText("Checking…")
        folderText = ui.text()
        projectText = ui.text("", 14f, 0.8f)
        testProjectButton = button("Create test project") { createTestProject() }
        val tools = listOf(
            RecordsTool.NAME to RecordsTool.SUMMARY, RecorderTool.NAME to RecorderTool.SUMMARY,
            SamplerTool.NAME to SamplerTool.SUMMARY, EditorTool.NAME to EditorTool.SUMMARY,
            StudioTool.NAME to StudioTool.SUMMARY, LiveTool.NAME to LiveTool.SUMMARY,
        )
        return ui.page(
            ui.title("Crate"),
            ui.text("Version ${AppInfo.version(this@MainActivity)}", 14f, 0.7f),
            ui.text("First installed ${format.format(Date(info.firstInstallTime))} · last updated ${format.format(Date(info.lastUpdateTime))}", 12f, 0.6f),

            ui.heading("Gear"),
            gearText,
            button("Check again") { refreshGear() },
            button("Gear tests (2i2, delay, pads, other apps)") { startActivity(Intent(this, GearTestActivity::class.java)) },

            ui.heading("Your folder"),
            folderText,
            button("Choose folder") { askForFolder() },
            testProjectButton,
            projectText,

            ui.heading("Tools (coming one at a time)"),
            button("Open Records") { RecordsTool.open(this) },
            button("Open Recorder") { RecorderTool.open(this) },
            button("Open Crate (your recordings)") { RecorderTool.openCrate(this) },
            button("Open Sampler") { SamplerTool.open(this) },
            button("Open Editor") { EditorTool.open(this) },
            button("Open Studio") { StudioTool.open(this) },
            ui.text(tools.joinToString("\n") { (n, s) -> "• $n: $s" }, 13f),

            ui.gap(8),
            ui.text("To report a bug: tap the red Bug button (top right), or shake the phone.", 13f),
        )
    }

    private fun refreshGear() {
        gearText.text = "Checking…"
        thread(name = "gear") {
            val text = runCatching { GearStatusReader(applicationContext).read().describe() }
                .getOrElse { "Couldn't read the gear: ${it.message}" }
            Log.i(TAG, "Gear:\n$text")
            runOnUiThread { gearText.text = text }
        }
    }

    private fun showFolder() {
        val name = storage.displayName()
        folderText.text = if (name != null) "Saving to: $name" else "No folder chosen yet. Crate saves your work in a folder you choose, such as Music/Crate."
        testProjectButton.isEnabled = name != null
    }

    private fun askForFolder() {
        AlertDialog.Builder(this)
            .setTitle("Choose where Crate saves")
            .setMessage("Pick a folder for your recordings and projects. A good choice: open Music, make a new folder called Crate, then tap \"Use this folder\" and \"Allow\".\n\nYour files stay there even if you uninstall the app.")
            .setPositiveButton("Choose folder") { _, _ -> pickFolder.launch(null) }
            .setNegativeButton("Later", null)
            .show()
    }

    /** Proves saving works: creates a project, saves it twice more, then opens it again. */
    private fun createTestProject() {
        projectText.text = "Working…"
        testProjectButton.isEnabled = false
        val version = AppInfo.version(this)
        thread(name = "test-project") {
            val message = runCatching {
                val store = ProjectStore(applicationContext, storage, version)
                val name = "Test project " + SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.UK).format(Date())
                var (handle, project) = store.create(name)
                repeat(2) { project = store.save(handle, project) }
                val reopened = store.open(handle)
                check(reopened.id == project.id && reopened.saveCount == 3) { "Reopened project didn't match" }
                "✓ Saved “Projects/${handle.folderName}”: project.json plus ${store.versionCount(handle)} saved versions, " +
                    "and opened it again fine."
            }.getOrElse {
                Log.e(TAG, "Test project failed", it)
                "✗ Saving failed: ${it.message}. Please send a bug report."
            }
            Log.i(TAG, message)
            runOnUiThread {
                projectText.text = message
                testProjectButton.isEnabled = true
            }
        }
    }

    // Small layout helpers

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun monoText(initial: String) = TextView(this).apply {
        text = initial
        setTextColor(Look.text)
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextIsSelectable(true)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val TAG = "Crate"
    }
}
