package app.crate.feature.studio

import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Log
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import app.crate.core.bugreport.CrateActivity
import app.crate.core.storage.SafeFiles
import app.crate.core.storage.StorageFolder
import app.crate.core.ui.Look
import app.crate.core.ui.Ui
import kotlin.concurrent.thread

/**
 * Publishing a show: its Mixcloud page (name, description, tags, picture), the tracklist and a
 * check against Mixcloud's rules, the MP3, and the upload (private: you make it public on Mixcloud).
 */
class ShowPublishActivity : CrateActivity() {
    private val ui by lazy { Ui(this) }
    private val publisher by lazy { ShowPublisher(this) }
    private var item: SongStore.Item? = null
    private var song: Song? = null
    private var details = PublishDetails()
    private var tracks: List<ShowTracklist.Track> = emptyList()
    @Volatile private var busy = false
    @Volatile private var stop = false

    private lateinit var info: TextView
    private lateinit var content: android.widget.LinearLayout
    private lateinit var nameEdit: EditText
    private lateinit var descEdit: EditText
    private lateinit var tagsEdit: EditText
    private lateinit var pictureText: TextView
    private lateinit var trackText: TextView
    private lateinit var problemText: TextView
    private lateinit var mp3Text: TextView
    private lateinit var makeButton: Button
    private lateinit var shareButton: Button
    private lateinit var tokenText: TextView
    private lateinit var uploadButton: Button
    private lateinit var uploadText: TextView
    private lateinit var openButton: Button

    private val pickPicture = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        details.picture = uri.toString()
        saveDetails(); showPicture()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        info = ui.text("Opening…", 13f, 0.7f)
        content = ui.sections()
        setContentView(ui.page(ui.title("Publish the show"), info, content))
        val folder = intent.getStringExtra(EXTRA_FOLDER) ?: return finish()
        thread(name = "publish-open") {
            SongActivity.waitForSave(folder)
            val result = runCatching {
                val it = SongStore(this).open(folder) ?: error("Couldn't find that show")
                Triple(it, publisher.details(folder, it.name), publisher.tracklist(it.song))
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                result.onSuccess { (it, d, t) -> item = it; song = it.song; details = d; tracks = t; build() }
                    .onFailure { Log.e(SongStore.TAG, "Couldn't open the show", it); info.text = "Couldn't open this show: ${it.message}" }
            }
        }
    }

    override fun onDestroy() {
        stop = true
        super.onDestroy()
    }

    private fun edit(text: String, lines: Int, hint: String, set: (String) -> Unit) = EditText(this).apply {
        setText(text)
        this.hint = hint
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or (if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        minLines = lines
        setTextColor(Look.text); setHintTextColor(Look.dim)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { set(s.toString()); saveDetails(); showProblems() }
        })
    }

    private fun build() {
        val it = item ?: return
        info.text = it.name
        nameEdit = edit(details.name, 1, "The show's name") { v -> details.name = v }
        descEdit = edit(details.description, 3, "A few words about the show (up to 1000 letters)") { v -> details.description = v }
        tagsEdit = edit(details.tags, 1, "For example: funk, soul, disco") { v -> details.tags = v }
        pictureText = ui.text("", 14f)
        trackText = ui.text("", 14f)
        problemText = ui.text("", 14f).apply { setTextColor(Look.amber) }
        mp3Text = ui.text("", 14f)
        makeButton = ui.button("Make the MP3") { if (busy) stop = true else makeMp3(then = null) }
        shareButton = ui.button("Share the MP3") { shareMp3() }
        tokenText = ui.text("", 13f, 0.8f)
        uploadButton = ui.bigButton("Upload to Mixcloud (private)", Ui.BLUE) { upload() }
        uploadText = ui.text("", 14f)
        openButton = ui.button("Open it on Mixcloud") { openOnMixcloud() }
        content.addView(ui.heading("Mixcloud page"))
        content.addView(ui.text("Name", 13f, 0.8f)); content.addView(nameEdit)
        content.addView(ui.text("Description", 13f, 0.8f)); content.addView(descEdit)
        content.addView(ui.text("Tags (up to 5, with commas between)", 13f, 0.8f)); content.addView(tagsEdit)
        content.addView(pictureText)
        content.addView(ui.row(ui.button("Pick a picture…") { pickPicture.launch(arrayOf("image/*")) }, ui.button("No picture") { details.picture = ""; saveDetails(); showPicture() }))
        content.addView(ui.text("A square picture looks best (Mixcloud crops to a square). Kept on this phone with the show.", 12f, 0.6f))
        content.addView(ui.heading("Tracklist"))
        content.addView(trackText)
        content.addView(problemText)
        content.addView(ui.text("Made from your recordings' Now playing lines, for the parts the show uses. To change a name, change it in the Recorder, then come back here.", 12f, 0.6f))
        content.addView(ui.heading("MP3"))
        content.addView(mp3Text)
        content.addView(ui.row(makeButton, shareButton))
        content.addView(ui.text("The whole show, brought to streaming loudness (like Even out levels), as an MP3 (320k) in Exports in your folder. An hour can take several minutes: keep this screen open.", 12f, 0.6f))
        content.addView(ui.heading("Upload"))
        content.addView(tokenText)
        content.addView(ui.row(ui.button("Mixcloud token…") { askToken() }))
        content.addView(uploadButton)
        content.addView(uploadText)
        content.addView(openButton)
        content.addView(ui.text("It goes up private: only people with the link can hear it. Listen to it on Mixcloud, then make it public there. " +
            "Uploading makes a fresh MP3 first, so it has your latest changes.", 12f, 0.6f))
        showPicture(); showTracks(); showProblems(); showMp3(); showToken(); showUploaded()
    }

    private fun saveDetails() { item?.let { publisher.saveDetails(it.folderName, details) } }

    private fun showPicture() {
        pictureText.text = if (details.picture.isEmpty()) "Picture: none" else
            "Picture: " + (runCatching { DocumentFile.fromSingleUri(this, Uri.parse(details.picture))?.name }.getOrNull() ?: "picked")
    }

    private fun showTracks() {
        trackText.text = if (tracks.isEmpty()) "No tracklist yet." else tracks.joinToString("\n") { "${ShowTracklist.time(it.atSec)}  ${it.text}" }
    }

    private fun showProblems() {
        val p = ShowTracklist.problems(tracks, details.name, details.description)
        problemText.text = if (p.isEmpty()) "✓ Fits Mixcloud's rules (3 tracks at most from one album, 2 in a row; no song titles in the name or description)." else
            p.joinToString("\n") { "• $it" } + "\nYou can still upload; Mixcloud may block the show or mute it in some countries."
        problemText.setTextColor(if (p.isEmpty()) Look.green else Look.amber)
    }

    private fun mp3File(): DocumentFile? {
        val name = SafeFiles.safeName(item?.name ?: return null) + ".mp3"
        return StorageFolder(this).root()?.findFile("Exports")?.findFile(name)
    }

    private fun showMp3() {
        if (busy) return
        thread(name = "publish-mp3") {
            val f = runCatching { mp3File() }.getOrNull()
            val size = f?.length() ?: 0
            runOnUiThread {
                if (isDestroyed || busy) return@runOnUiThread
                mp3Text.text = if (f == null) "Not made yet." else "Exports/${f.name} · ${"%.0f".format(size / 1_000_000.0)} MB (made ${java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.UK).format(java.util.Date(f.lastModified()))})"
                shareButton.isEnabled = f != null
            }
        }
    }

    private fun showToken() {
        tokenText.text = if (publisher.token.hasToken) "Mixcloud token: saved (kept scrambled on this phone)." else
            "No Mixcloud token yet. Get one once: on mixcloud.com/developers (logged in), Personal access tokens → Create a token → Read and write, then copy it into Mixcloud token…"
    }

    private fun showUploaded() {
        openButton.isEnabled = details.uploaded.isNotEmpty()
        if (details.uploaded.isNotEmpty() && uploadText.text.isNullOrEmpty()) uploadText.text = "Last upload: ${details.uploaded}"
    }

    private fun working(on: Boolean) {
        busy = on
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        makeButton.text = if (on) "■ Stop" else "Make the MP3"
        uploadButton.isEnabled = !on
    }

    private fun makeMp3(then: ((DocumentFile) -> Unit)?) {
        val it = item ?: return
        val s = song ?: return
        if (busy) return
        stop = false
        working(true)
        mp3Text.text = "Making the MP3… 0%"
        thread(name = "publish-make") {
            val result = runCatching { publisher.makeMp3(it, s, { p -> runOnUiThread { if (busy) mp3Text.text = "Making the MP3… $p%" } }, { stop }) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                working(false)
                result.onSuccess { (file, db) ->
                    mp3Text.text = "Made Exports/${file.name}: turned ${if (db >= 0) "up" else "down"} ${"%.1f".format(kotlin.math.abs(db))} dB to streaming loudness."
                    shareButton.isEnabled = true
                    then?.invoke(file)
                }.onFailure { e ->
                    Log.e(SongStore.TAG, "Show MP3 failed", e)
                    mp3Text.text = if (stop) "Stopped." else "Couldn't make the MP3: ${e.message}"
                    if (then != null) uploadText.text = ""
                }
            }
        }
    }

    private fun shareMp3() {
        thread(name = "publish-share") {
            val f = mp3File() ?: return@thread
            runOnUiThread {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "audio/mpeg"
                    putExtra(Intent.EXTRA_STREAM, f.uri)
                    clipData = ClipData.newRawUri(f.name, f.uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching { startActivity(Intent.createChooser(send, "Share the MP3").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
            }
        }
    }

    private fun askToken() {
        val edit = EditText(this).apply {
            hint = "Paste the token here"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val b = AlertDialog.Builder(this).setTitle("Mixcloud token")
            .setMessage("On mixcloud.com/developers (logged in): Personal access tokens → Create a token → Read and write. " +
                "Copy it and paste it here. It's kept scrambled on this phone and never goes in bug reports.")
            .setView(edit)
            .setPositiveButton("Save") { _, _ ->
                val t = edit.text.toString().trim()
                if (t.isNotEmpty()) { publisher.token.save(t); showToken() }
            }.setNegativeButton("Cancel", null)
        if (publisher.token.hasToken) b.setNeutralButton("Remove") { _, _ -> publisher.token.clear(); showToken() }
        b.show()
    }

    private fun upload() {
        if (busy) return
        if (!publisher.token.hasToken) return askToken()
        if (details.name.isBlank()) { nameEdit.requestFocus(); uploadText.text = "Give the show a name first."; return }
        val problems = ShowTracklist.problems(tracks, details.name, details.description)
        val go = {
            uploadText.text = "Checking the token with Mixcloud…"
            working(true)
            thread(name = "publish-token") {
                val who = runCatching { publisher.checkToken() }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    working(false)
                    who.onSuccess { name ->
                        uploadText.text = "Token works" + (if (name.isNotEmpty()) " ($name)" else "") + ". Making a fresh MP3 first…"
                        makeMp3 { file -> send(file) }
                    }.onFailure { e -> uploadText.text = "Upload stopped: ${e.message}" }
                }
            }
            Unit
        }
        if (problems.isEmpty()) go() else AlertDialog.Builder(this).setTitle("Upload anyway?")
            .setMessage(problems.joinToString("\n\n") + "\n\nIt goes up private, so you can fix it on Mixcloud before anyone hears it.")
            .setPositiveButton("Upload") { _, _ -> go() }.setNegativeButton("Cancel", null).show()
    }

    private fun send(file: DocumentFile) {
        working(true)
        uploadText.text = "Uploading… 0%"
        val picture = details.picture.takeIf { it.isNotEmpty() }?.let(Uri::parse)
        val d = PublishDetails(details.name, details.description, details.tags, details.picture)
        thread(name = "publish-upload") {
            val result = runCatching { publisher.upload(file, picture, d, tracks) { p -> runOnUiThread { if (busy) uploadText.text = if (p < 100) "Uploading… $p%" else "Sent: Mixcloud is checking it…" } } }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                working(false)
                result.onSuccess { url ->
                    details.uploaded = url; saveDetails()
                    uploadText.text = "Uploaded, private: $url\nListen to it there, then make it public on Mixcloud."
                    showUploaded()
                }.onFailure { e -> Log.e(SongStore.TAG, "Mixcloud upload failed", e); uploadText.text = "Upload failed: ${e.message}" }
            }
        }
    }

    private fun openOnMixcloud() {
        if (details.uploaded.isEmpty()) return
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(details.uploaded))) }
    }

    companion object {
        private const val EXTRA_FOLDER = "folder"

        fun open(context: Context, folder: String) =
            context.startActivity(Intent(context, ShowPublishActivity::class.java).putExtra(EXTRA_FOLDER, folder))
    }
}
