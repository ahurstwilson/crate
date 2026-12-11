package app.crate.feature.records

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.crate.core.storage.SafeFiles
import app.crate.core.storage.StorageFolder
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/**
 * The collection in memory, plus saving it to the user's folder:
 *
 *   <your folder>/Records/
 *       records.json     the collection, BPMs and trainer scores
 *       versions/        the last 20 saves
 *       backups/         a copy taken before any format upgrade
 *
 * Changes are made on the main thread; saves happen in the background, a moment after the last change.
 */
object RecordsRepo {
    private const val TAG = "CrateRecords"
    private const val DIR = "Records"
    private const val FILE = "records.json"
    private const val KEEP_VERSIONS = 20
    private const val SAVE_DELAY_MS = 1500L

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "records-save") }
    private lateinit var app: Context

    /** Null until [load] finishes. */
    var collection: Collection? = null
        private set
    var loadError: String? = null
        private set
    var lastSaveError: String? = null
        private set

    private val listeners = LinkedHashSet<() -> Unit>()
    private var loading = false

    fun listen(l: () -> Unit) { listeners.add(l) }
    fun unlisten(l: () -> Unit) { listeners.remove(l) }
    fun changed() {
        listeners.toList().forEach { it() }
    }

    /** Loads the collection once (main thread). Calls [done] on the main thread. */
    fun load(context: Context, done: () -> Unit) {
        app = context.applicationContext
        if (collection != null) return done()
        listen(object : () -> Unit {
            override fun invoke() { unlisten(this); done() }
        })
        if (loading) return
        loading = true
        io.execute {
            val result = runCatching { read() }
            main.post {
                loading = false
                result.onSuccess { collection = it; loadError = null }
                    .onFailure { loadError = it.message ?: it.toString(); Log.e(TAG, "Couldn't load records", it) }
                changed()
            }
        }
    }

    /** Forget the in-memory copy, e.g. after the folder changes. */
    fun reset() {
        collection = null
        loadError = null
    }

    private fun folder() = StorageFolder(app).root() ?: throw IOException("No folder chosen yet. Choose one on Crate's first screen.")

    private fun read(): Collection {
        val dir = SafeFiles.folder(folder(), DIR)
        val valid = { b: ByteArray -> runCatching { JSONObject(b.decodeToString()) }.isSuccess }
        val bytes = SafeFiles.readSafely(app, dir, FILE, valid) ?: run {
            // Nothing readable. If there was never a file, start fresh. If there was one, never start
            // empty (the next save would overwrite the real collection): use the newest good saved version.
            val existed = listOf(FILE, "$FILE.tmp", "$FILE.old").any { dir.findFile(it) != null }
            if (!existed) return Collection()
            val newest = dir.findFile("versions")?.listFiles().orEmpty()
                .filter { it.name?.endsWith(".json") == true }.sortedByDescending { it.name }
                .firstNotNullOfOrNull { f -> runCatching { SafeFiles.readBytes(app, f) }.getOrNull()?.takeIf(valid) }
                ?: throw IOException("records.json couldn't be read. Nothing was changed; please send a bug report.")
            Log.w(TAG, "records.json unreadable: opened the newest saved version instead")
            newest
        }
        val json = JSONObject(bytes.decodeToString())
        if (json.optInt("formatVersion", 1) < Collection.FORMAT_VERSION) {
            SafeFiles.writeNew(app, SafeFiles.folder(dir, "backups"), "records-format${json.optInt("formatVersion", 1)}-${stamp()}.json", bytes)
        }
        return Collection.fromJson(json)
    }

    private var pendingSave: Runnable? = null

    /** Call after any change (main thread): saves shortly after, and tells the screens. */
    fun save() {
        changed()
        pendingSave?.let { main.removeCallbacks(it) }
        pendingSave = Runnable { saveNow() }.also { main.postDelayed(it, SAVE_DELAY_MS) }
    }

    /** Saves straight away (main thread), e.g. when leaving a screen. */
    fun saveNow() {
        pendingSave?.let { main.removeCallbacks(it) }
        pendingSave = null
        val c = collection ?: return
        val bytes = c.toJson().toString(1).toByteArray()
        io.execute {
            val error = runCatching {
                val dir = SafeFiles.folder(folder(), DIR)
                SafeFiles.writeAtomically(app, dir, FILE, bytes)
                val versions = SafeFiles.folder(dir, "versions")
                SafeFiles.writeNew(app, versions, "records-${stamp()}.json", bytes)
                versions.listFiles().filter { it.name?.endsWith(".json") == true }.sortedBy { it.name }
                    .dropLast(KEEP_VERSIONS).forEach { it.delete() }
            }.exceptionOrNull()
            if (error != null) Log.e(TAG, "Couldn't save records", error) else Log.i(TAG, "Saved records (${bytes.size} bytes)")
            main.post {
                val message = error?.let { it.message ?: it.toString() }
                if (message != lastSaveError) {
                    lastSaveError = message
                    changed()
                }
            }
        }
    }

    /** Runs [block] on the main thread and waits for it (for background work such as the import). */
    fun <T> onMain(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        var result: Result<T>? = null
        val latch = CountDownLatch(1)
        main.post { result = runCatching(block); latch.countDown() }
        latch.await()
        return result!!.getOrThrow()
    }

    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
}
