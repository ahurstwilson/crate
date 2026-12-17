package app.crate.core.bugreport

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.text.InputType
import android.util.Log
import android.view.PixelCopy
import android.widget.EditText
import android.widget.Toast
import androidx.core.content.FileProvider
import app.crate.core.audio.AudioClip
import app.crate.core.audio.AudioEngine
import app.crate.core.audio.GearStatusReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

/**
 * Makes a bug report zip and hands it to the Android share sheet (Drive, Gmail, etc).
 * In the zip: note.txt, info.txt (version, device, gear state), log.txt, screenshot.png,
 * last-30-seconds.wav, trials.txt (timings of trial runs, see [TrialLog]) and crash details if there was a crash. Nothing is sent automatically.
 */
class BugReporter(private val activity: Activity) {
    private var busy = false

    fun start(crash: CrashStore.Crash? = null) {
        if (busy) return
        busy = true
        Log.i(TAG, "Bug report started" + if (crash != null) " (after a crash)" else "")
        // Screenshot first, before the note box covers the screen.
        takeScreenshot { screenshot -> askForNote(screenshot, crash) }
    }

    private fun takeScreenshot(done: (Bitmap?) -> Unit) {
        val view = activity.window.decorView
        if (view.width == 0 || view.height == 0) return done(null)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        runCatching {
            PixelCopy.request(activity.window, bitmap, { result ->
                done(if (result == PixelCopy.SUCCESS) bitmap else null)
            }, Handler(Looper.getMainLooper()))
        }.onFailure { done(null) }
    }

    private fun askForNote(screenshot: Bitmap?, crash: CrashStore.Crash?) {
        val note = EditText(activity).apply {
            hint = "What happened? (optional)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 3
        }
        AlertDialog.Builder(activity)
            .setTitle(if (crash != null) "Report the crash" else "Report a bug")
            .setMessage("Makes a zip with the last 30 seconds of audio, a screenshot, the log and your gear. You choose where to send it.")
            .setView(note)
            .setPositiveButton("Make report") { _, _ -> build(note.text.toString(), screenshot, crash) }
            .setNegativeButton("Cancel") { _, _ -> busy = false }
            .setOnCancelListener { busy = false }
            .show()
    }

    private fun build(note: String, screenshot: Bitmap?, crash: CrashStore.Crash?) {
        Toast.makeText(activity, "Making bug report…", Toast.LENGTH_SHORT).show()
        val app = activity.applicationContext
        thread(name = "bug-report") {
            val result = runCatching {
                val dir = File(app.cacheDir, "bugreports").apply { mkdirs() }
                dir.listFiles()?.sortedBy { it.name }?.dropLast(4)?.forEach { it.delete() } // keep a few
                val time = Date()
                val file = File(dir, "crate-bug-${SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.UK).format(time)}.zip")
                val gear = runCatching { GearStatusReader(app).read().describe() }.getOrElse { "Couldn't read gear: $it" }
                ZipOutputStream(file.outputStream().buffered()).use { zip ->
                    fun entry(name: String, write: (OutputStream) -> Unit) {
                        zip.putNextEntry(ZipEntry(name)); write(zip); zip.closeEntry()
                    }
                    entry("note.txt") { it.write(note.ifBlank { "(no note)" }.toByteArray()) }
                    entry("info.txt") {
                        it.write(buildString {
                            appendLine("Crate bug report")
                            appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.UK).format(time)}")
                            appendLine("App: ${AppInfo.version(app)}")
                            appendLine("Device: ${AppInfo.device()}")
                            appendLine("Screen: ${activity.javaClass.simpleName}")
                            appendLine()
                            appendLine("Gear")
                            appendLine(gear)
                        }.toByteArray())
                    }
                    entry("log.txt") { it.write(readLog()) }
                    TrialLog.read(app)?.let { text -> entry("trials.txt") { it.write(text.toByteArray()) } }
                    screenshot?.let { bmp -> entry("screenshot.png") { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                    entry("last-30-seconds.wav") { writeWav(it, AudioEngine.lastAudio()) }
                    crash?.let { c ->
                        entry("crash.txt") { it.write(c.details.toByteArray()) }
                        c.attachment?.let { bytes -> entry("crash-tombstone.pb") { it.write(bytes) } }
                    }
                }
                file
            }
            activity.runOnUiThread {
                busy = false
                result.onSuccess(::share).onFailure {
                    Log.e(TAG, "Bug report failed", it)
                    Toast.makeText(activity, "Couldn't make the bug report: ${it.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun share(file: File) {
        val uri = FileProvider.getUriForFile(activity, activity.packageName + ".bugreports", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Crate bug report ${file.nameWithoutExtension.removePrefix("crate-bug-")}")
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(Intent.createChooser(send, "Send bug report"))
    }

    private fun readLog(): ByteArray = runCatching {
        val process = ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t", "3000", "--pid=${Process.myPid()}")
            .redirectErrorStream(true).start()
        val out = ByteArrayOutputStream()
        process.inputStream.use { it.copyTo(out) }
        process.waitFor()
        out.toByteArray()
    }.getOrElse { "Couldn't read the log: $it".toByteArray() }

    private fun writeWav(out: OutputStream, clip: AudioClip) {
        val dataBytes = clip.samples.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + dataBytes); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(clip.channels.toShort())
            putInt(clip.sampleRate); putInt(clip.sampleRate * clip.channels * 2)
            putShort((clip.channels * 2).toShort()); putShort(16)
            put("data".toByteArray()); putInt(dataBytes)
        }
        out.write(header.array())
        val chunk = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
        for (s in clip.samples) {
            if (!chunk.hasRemaining()) { out.write(chunk.array(), 0, chunk.position()); chunk.clear() }
            chunk.putShort(s)
        }
        out.write(chunk.array(), 0, chunk.position())
    }

    private companion object {
        const val TAG = "CrateBugReport"
    }
}
