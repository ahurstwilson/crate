package app.crate.feature.sampler

import android.content.Context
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

/**
 * Kits, kept as projects in the user's folder (see [Kit]). All calls touch storage: make them
 * off the main thread.
 */
class KitStore(context: Context) {
    private val app = context.applicationContext
    private val projects = ProjectStore(app, StorageFolder(app), AppInfo.version(app))

    class Item(val handle: ProjectStore.Handle, val project: Project, val kit: Kit) {
        val folderName: String get() = handle.folderName
        val name: String get() = project.name
    }

    fun hasFolder(): Boolean = StorageFolder(app).root() != null

    /** Makes the kit's folder and writes its sound (interleaved stereo, 48 kHz) as audio/sample.wav. */
    fun create(name: String, kit: Kit, stereo: FloatArray): Item {
        kit.frames = stereo.size / 2L
        val (handle, project) = projects.create(name, Kit.TOOL, kit.toJson().toString())
        val audio = projects.audioDir(handle)
        val file = audio.createFile("audio/x-wav", kit.file) ?: throw IOException("Couldn't create the kit's sound file")
        file.name?.let { kit.file = it }
        app.contentResolver.openFileDescriptor(file.uri, "rw")!!.use { pfd ->
            GrowingWav(FileOutputStream(pfd.fileDescriptor).channel, Kit.RATE, 2).use { wav -> wav.write(stereo, stereo.size) }
        }
        val saved = projects.save(handle, project.copy(audioFiles = listOf(kit.file), data = kit.toJson().toString()))
        Log.i(TAG, "Kit made: ${handle.folderName}, ${kit.frames / Kit.RATE.toDouble()} s")
        return Item(handle, saved, kit)
    }

    /** Safe save, last 20 versions kept. [data] is the kit as JSON text. */
    fun save(item: Item, data: String): Item {
        val saved = projects.save(item.handle, item.project.copy(data = data))
        return Item(item.handle, saved, item.kit)
    }

    fun rename(item: Item, name: String): Item {
        val (handle, project) = projects.rename(item.handle, item.project, name)
        return Item(handle, project, item.kit)
    }

    fun open(folderName: String): Item? {
        val handle = projects.find(folderName) ?: return null
        val project = projects.open(handle)
        if (project.tool != Kit.TOOL) return null
        return Item(handle, project, Kit.fromData(project.data))
    }

    /** Every kit, newest first. */
    fun list(): List<Item> = projects.list().mapNotNull { handle ->
        runCatching {
            val project = projects.open(handle)
            if (project.tool != Kit.TOOL) null else Item(handle, project, Kit.fromData(project.data))
        }.onFailure { Log.e(TAG, "Couldn't read ${handle.folderName}", it) }.getOrNull()
    }.sortedByDescending { it.project.createdAt }

    /** The kit's sound as interleaved stereo, 48 kHz. */
    fun loadSound(item: Item): FloatArray {
        val file = item.handle.dir.findFile(ProjectStore.AUDIO)?.findFile(item.kit.file)
            ?: throw IOException("The kit's sound file (audio/${item.kit.file}) is missing")
        app.contentResolver.openFileDescriptor(file.uri, "r")!!.use { pfd ->
            val ch = FileInputStream(pfd.fileDescriptor).channel
            val info = Wav.read(ch)
            val bytes = ByteBuffer.allocate(info.dataBytes.toInt()).order(ByteOrder.LITTLE_ENDIAN)
            var pos = info.dataStart
            while (bytes.hasRemaining()) {
                val n = ch.read(bytes, pos)
                if (n <= 0) break
                pos += n
            }
            bytes.flip()
            val raw = FloatArray(bytes.remaining() / (info.bits / 8)) { SourceWav.sample(info, bytes) }
            return Resample.toStereo(raw, info.channels, info.sampleRate, Kit.RATE)
        }
    }

    /**
     * Each slice as its own WAV in Exports/<kit name>/ (A01.wav, A02.wav…), as it is (pad settings
     * not applied), with a 2 ms fade at each end so they don't click. Returns the folder's path.
     */
    fun export(item: Item, kit: Kit, stereo: FloatArray): String {
        val root = StorageFolder(app).root() ?: throw IOException("No folder chosen")
        val exports = SafeFiles.folder(root, "Exports")
        val base = SafeFiles.safeName(item.name)
        val dir = SafeFiles.folder(exports, base)
        val fade = Kit.RATE / 500
        kit.slices().forEachIndexed { i, range ->
            val name = "%s%02d.wav".format("${'A' + i / Kit.BANK}", i % Kit.BANK + 1)
            val frames = (range.last - range.first + 1).toInt()
            val out = FloatArray(frames * 2)
            for (f in 0 until frames) {
                val g = minOf(1f, f / fade.toFloat(), (frames - 1 - f) / fade.toFloat())
                out[f * 2] = stereo[((range.first + f) * 2).toInt()] * g
                out[f * 2 + 1] = stereo[((range.first + f) * 2 + 1).toInt()] * g
            }
            dir.findFile(name)?.delete()
            val file = dir.createFile("audio/x-wav", name) ?: throw IOException("Couldn't create $name")
            app.contentResolver.openFileDescriptor(file.uri, "rw")!!.use { pfd ->
                GrowingWav(FileOutputStream(pfd.fileDescriptor).channel, Kit.RATE, 2).use { it.write(out, out.size) }
            }
        }
        return "Exports/$base"
    }

    companion object {
        const val TAG = "CrateSampler"
    }
}
