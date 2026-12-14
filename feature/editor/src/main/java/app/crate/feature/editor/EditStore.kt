package app.crate.feature.editor

import android.content.Context
import android.net.Uri
import android.util.Log
import app.crate.core.bugreport.AppInfo
import app.crate.core.storage.GrowingWav
import app.crate.core.storage.Project
import app.crate.core.storage.ProjectStore
import app.crate.core.storage.SafeFiles
import app.crate.core.storage.StorageFolder
import app.crate.core.storage.Wav
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Edits, kept as projects in the user's folder (see [Edit]). All calls touch storage: make them
 * off the main thread.
 */
class EditStore(context: Context) {
    private val app = context.applicationContext
    private val projects = ProjectStore(app, StorageFolder(app), AppInfo.version(app))

    class Item(val handle: ProjectStore.Handle, val project: Project, val edit: Edit) {
        val folderName: String get() = handle.folderName
        val name: String get() = project.name
    }

    fun hasFolder(): Boolean = StorageFolder(app).root() != null

    /**
     * Makes the edit's folder with a copy of [frames] frames of the WAV at [source] from [startFrame]
     * (as it is: same rate, channels and bits), as audio/source.wav.
     */
    fun create(name: String, edit: Edit, source: Uri, startFrame: Long, frames: Long, progress: (Int) -> Unit): Item {
        val (handle, project) = projects.create(name, Edit.TOOL, edit.toJson().toString())
        val audio = projects.audioDir(handle)
        val file = audio.createFile("application/octet-stream", edit.file) ?: throw IOException("Couldn't create the edit's sound file")
        file.name?.let { edit.file = it }
        app.contentResolver.openFileDescriptor(source, "r")!!.use { inPfd ->
            val input = FileInputStream(inPfd.fileDescriptor).channel
            val info = Wav.read(input)
            val start = startFrame.coerceIn(0, info.frames)
            val n = minOf(frames, info.frames - start)
            edit.sampleRate = info.sampleRate
            edit.frames = n
            app.contentResolver.openFileDescriptor(file.uri, "rw")!!.use { outPfd ->
                val out = FileOutputStream(outPfd.fileDescriptor).channel
                out.truncate(0)
                val bytes = n * info.bytesPerFrame
                out.write(Wav.header(info.sampleRate, info.channels, info.bits, bytes), 0)
                // Float WAVs keep their format: fix the header's format field to 3.
                if (info.format == 3) out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(3).also { it.flip() }, 20)
                var done = 0L
                var pos = info.dataStart + start * info.bytesPerFrame
                val buf = ByteBuffer.allocate(1 shl 20)
                var shown = -1
                while (done < bytes) {
                    buf.clear()
                    buf.limit(minOf(buf.capacity().toLong(), bytes - done).toInt())
                    val r = input.read(buf, pos)
                    if (r <= 0) break
                    buf.flip()
                    while (buf.hasRemaining()) out.write(buf, Wav.HEADER_BYTES + done + buf.position())
                    done += r; pos += r
                    val p = (done * 100 / bytes).toInt()
                    if (p != shown) { shown = p; progress(p) }
                }
                out.force(false)
            }
        }
        val saved = projects.save(handle, project.copy(audioFiles = listOf(edit.file), data = edit.toJson().toString()))
        Log.i(TAG, "Edit made: ${handle.folderName}")
        return Item(handle, saved, edit)
    }

    fun save(item: Item, data: String): Item = Item(item.handle, projects.save(item.handle, item.project.copy(data = data)), item.edit)

    fun rename(item: Item, name: String): Item {
        val (handle, project) = projects.rename(item.handle, item.project, name)
        return Item(handle, project, item.edit)
    }

    fun open(folderName: String): Item? {
        val handle = projects.find(folderName) ?: return null
        val project = projects.open(handle)
        if (project.tool != Edit.TOOL) return null
        return Item(handle, project, Edit.fromData(project.data))
    }

    fun list(): List<Item> = projects.list().mapNotNull { handle ->
        runCatching {
            val project = projects.open(handle)
            if (project.tool != Edit.TOOL) null else Item(handle, project, Edit.fromData(project.data))
        }.onFailure { Log.e(TAG, "Couldn't read ${handle.folderName}", it) }.getOrNull()
    }.sortedByDescending { it.project.savedAt }

    fun sourceUri(item: Item): Uri? = item.handle.dir.findFile(ProjectStore.AUDIO)?.findFile(item.edit.file)?.uri

    /** Writes the whole edit as a 24-bit WAV in Exports/. Returns its file. */
    fun export(item: Item, edit: Edit, progress: (Int) -> Unit): androidx.documentfile.provider.DocumentFile {
        val root = StorageFolder(app).root() ?: throw IOException("No folder chosen")
        val exports = SafeFiles.folder(root, "Exports")
        val name = SafeFiles.safeName(item.name) + ".wav"
        exports.findFile(name)?.delete()
        val file = exports.createFile("application/octet-stream", name) ?: throw IOException("Couldn't create Exports/$name")
        val uri = sourceUri(item) ?: throw IOException("The edit's sound file is missing")
        SourceReader.open(app, uri).use { src ->
            val render = EditRender(edit, 2) { s, n -> src.read(s, n) }
            app.contentResolver.openFileDescriptor(file.uri, "rw")!!.use { pfd ->
                GrowingWav(FileOutputStream(pfd.fileDescriptor).channel, edit.sampleRate, 2).use { wav ->
                    var at = 0L
                    val block = edit.sampleRate
                    while (at < render.length) {
                        val n = minOf(block.toLong(), render.length - at).toInt()
                        wav.write(render.render(at, n), n * 2)
                        at += n
                        progress((at * 100 / render.length).toInt())
                    }
                }
            }
        }
        return file
    }

    companion object {
        const val TAG = "CrateEditor"
    }
}

/** Reads any stretch of a WAV as interleaved stereo; outside the file is silence. */
class SourceReader private constructor(private val pfd: android.os.ParcelFileDescriptor) : java.io.Closeable {
    private val ch: FileChannel = FileInputStream(pfd.fileDescriptor).channel
    val info: Wav.Info = Wav.read(ch)

    @Synchronized
    fun read(start: Long, frames: Int): FloatArray {
        val out = FloatArray(frames * 2)
        val a = maxOf(0L, start)
        val z = minOf(info.frames, start + frames)
        if (z <= a) return out
        val n = (z - a).toInt()
        val bytes = ByteBuffer.allocate(n * info.bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
        var pos = info.dataStart + a * info.bytesPerFrame
        while (bytes.hasRemaining()) { val r = ch.read(bytes, pos); if (r <= 0) break; pos += r }
        bytes.flip()
        val off = ((a - start) * 2).toInt()
        for (f in 0 until minOf(n, bytes.remaining() / info.bytesPerFrame)) {
            val l = sample(bytes)
            val r = if (info.channels >= 2) sample(bytes) else l
            for (c in 2 until info.channels) sample(bytes)
            out[off + f * 2] = l
            out[off + f * 2 + 1] = r
        }
        return out
    }

    /** The whole sound as mono, every [step]th frame averaged (a lighter copy for finding the beat). */
    fun mono(step: Int): FloatArray {
        val out = FloatArray((info.frames / step).toInt())
        val chunk = step * 4096
        var f = 0L
        var o = 0
        while (f < info.frames && o < out.size) {
            val x = read(f, chunk)
            var i = 0
            while (i + step * 2 <= x.size && o < out.size) {
                var s = 0f
                for (k in 0 until step) s += x[i + k * 2] + x[i + k * 2 + 1]
                out[o++] = s / (2 * step)
                i += step * 2
            }
            f += chunk
        }
        return out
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

    override fun close() {
        runCatching { ch.close() }
        runCatching { pfd.close() }
    }

    companion object {
        fun open(context: Context, uri: Uri) = SourceReader(context.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException("Couldn't open the sound"))
    }
}
