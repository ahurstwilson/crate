package app.crate.feature.sampler

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import app.crate.core.storage.GrowingWav
import app.crate.core.storage.SafeFiles
import app.crate.core.storage.StorageFolder
import app.crate.core.storage.Wav
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * Sample packs in <your folder>/Samples/ (see [Pack]). Importing copies the zip's sounds and
 * licence files in, as they are. All calls touch storage: make them off the main thread.
 */
class PackStore(context: Context) {
    private val app = context.applicationContext

    class Item(val dir: DocumentFile, val pack: Pack)

    class Imported(val item: Item, val skipped: Int, val skippedAiff: Int)

    private fun samples(): DocumentFile {
        val root = StorageFolder(app).root() ?: throw IOException("No folder chosen yet. Choose one on Crate's first screen.")
        return SafeFiles.folder(root, Pack.FOLDER)
    }

    /** Every pack, by name. A pack folder without its list (copied in by hand, say) gets one made. */
    fun list(): List<Item> {
        val dir = samples()
        return dir.listFiles().filter { it.isDirectory }.mapNotNull { packDir ->
            runCatching { read(packDir) ?: rebuild(packDir) }
                .onFailure { Log.e(KitStore.TAG, "Couldn't read pack ${packDir.name}", it) }.getOrNull()
        }.sortedBy { it.pack.name.lowercase() }
    }

    private fun read(packDir: DocumentFile): Item? {
        val valid = { b: ByteArray -> runCatching { JSONObject(b.decodeToString()) }.isSuccess }
        val bytes = SafeFiles.readSafely(app, packDir, Pack.FILE, valid) ?: return null
        return Item(packDir, Pack.fromJson(JSONObject(bytes.decodeToString())))
    }

    /** Makes the pack's list from the files in its folder (lengths left unknown, to keep it quick). */
    private fun rebuild(packDir: DocumentFile): Item? {
        val pack = Pack(packDir.name ?: return null, source = "rebuilt from the folder")
        fun walk(d: DocumentFile, prefix: String) {
            for (f in d.listFiles()) {
                val name = f.name ?: continue
                val path = prefix + name
                if (f.isDirectory) walk(f, "$path/")
                else when (name.substringAfterLast('.', "").lowercase()) {
                    in Categories.AUDIO -> pack.sounds += Sound(path, Categories.of(path), Categories.isLoop(path, 0.0), 0.0, Categories.bpm(path))
                    in Categories.DOCUMENTS -> pack.documents += path
                }
            }
        }
        walk(packDir, "")
        if (pack.sounds.isEmpty()) return null
        pack.sounds.sortBy { it.path.lowercase() }
        SafeFiles.writeAtomically(app, packDir, Pack.FILE, pack.toJson().toString(2).toByteArray())
        Log.i(KitStore.TAG, "Rebuilt pack list for ${pack.name}: ${pack.sounds.size} sounds")
        return Item(packDir, pack)
    }

    /**
     * Copies a zip's sounds and documents into Samples/<pack>/. A zip with everything in one folder
     * has that folder left out (it would only repeat the pack's name). [progress] gets text to show.
     */
    fun import(zip: Uri, progress: (String) -> Unit): Imported {
        val zipName = Decoder.displayName(app, zip).substringBeforeLast('.')
        // First pass: just the names, to see if there's one folder around everything.
        val names = ArrayList<String>()
        zipEntries(zip) { path, _ -> names += path }
        if (names.isEmpty()) throw IOException("That zip has nothing in it Crate can use")
        val tops = names.map { it.substringBefore('/', "") }.toSet()
        val strip = if (tops.size == 1 && tops.first().isNotEmpty() && names.all { it.contains('/') }) tops.first() + "/" else ""
        val name = SafeFiles.safeName(strip.removeSuffix("/").ifBlank { zipName })

        val samples = samples()
        var folderName = name
        var n = 2
        while (samples.findFile(folderName) != null) folderName = "$name ${n++}"
        val packDir = samples.createDirectory(folderName) ?: throw IOException("Couldn't make the folder Samples/$folderName")
        val pack = Pack(folderName, source = Decoder.displayName(app, zip))
        val folders = HashMap<String, DocumentFile>()
        fun folderFor(path: String): DocumentFile {
            val parent = path.substringBeforeLast('/', "")
            if (parent.isEmpty()) return packDir
            return folders.getOrPut(parent) { SafeFiles.folder(folderFor(parent), parent.substringAfterLast('/')) }
        }

        var skipped = 0
        var skippedAiff = 0
        var done = 0
        val tmp = File(app.cacheDir, "pack-entry.tmp")
        try {
            zipEntries(zip) { full, input ->
                val path = full.removePrefix(strip)
                if (path.isBlank()) return@zipEntries
                val ext = path.substringAfterLast('.', "").lowercase()
                when {
                    ext in Categories.AUDIO -> {
                        tmp.outputStream().use { input.copyTo(it) }
                        val file = copyIn(folderFor(path), path.substringBeforeLast('/', ""), path.substringAfterLast('/'), tmp)
                        val seconds = seconds(tmp)
                        pack.sounds += Sound(file, Categories.of(file), Categories.isLoop(file, seconds), seconds, Categories.bpm(file))
                        done++
                        if (done % 10 == 0) progress("Copied $done sounds…")
                    }
                    ext in Categories.DOCUMENTS -> {
                        tmp.outputStream().use { input.copyTo(it) }
                        pack.documents += copyIn(folderFor(path), path.substringBeforeLast('/', ""), path.substringAfterLast('/'), tmp)
                    }
                    ext == "aif" || ext == "aiff" -> skippedAiff++
                    else -> skipped++
                }
            }
        } finally {
            tmp.delete()
        }
        if (pack.sounds.isEmpty()) {
            packDir.delete()
            throw IOException(if (skippedAiff > 0) "Its sounds are all AIFF files, which Android can't play. Convert them to WAV first." else "No sounds found in that zip")
        }
        pack.sounds.sortBy { it.path.lowercase() }
        SafeFiles.writeAtomically(app, packDir, Pack.FILE, pack.toJson().toString(2).toByteArray())
        Log.i(KitStore.TAG, "Imported pack $folderName: ${pack.sounds.size} sounds, ${pack.documents.size} documents, $skipped other files, $skippedAiff AIFF")
        return Imported(Item(packDir, pack), skipped, skippedAiff)
    }

    /** True once Crate's own drums are in Samples/. */
    fun hasStarter(): Boolean = samples().findFile(StarterDrums.PACK_NAME) != null

    /** Writes Crate's own drums (see [StarterDrums]) into Samples/Crate drums/ as 24-bit WAVs, like an imported pack. */
    fun addStarter(): Item {
        val samples = samples()
        samples.findFile(StarterDrums.PACK_NAME)?.let { existing -> read(existing)?.let { return it } }
        val dir = SafeFiles.folder(samples, StarterDrums.PACK_NAME)
        val pack = Pack(StarterDrums.PACK_NAME, source = "made by Crate")
        for ((name, mono) in StarterDrums.all()) {
            val stereo = FloatArray(mono.size * 2) { mono[it / 2] }
            dir.findFile(name)?.delete()
            val file = dir.createFile("application/octet-stream", name) ?: throw IOException("Couldn't create $name")
            app.contentResolver.openFileDescriptor(file.uri, "rw")!!.use { pfd ->
                GrowingWav(FileOutputStream(pfd.fileDescriptor).channel, Kit.RATE, 2).use { it.write(stereo, stereo.size) }
            }
            val path = file.name ?: name
            pack.sounds += Sound(path, Categories.of(path), false, mono.size / Kit.RATE.toDouble())
        }
        SafeFiles.writeAtomically(app, dir, Pack.FILE, pack.toJson().toString(2).toByteArray())
        return Item(dir, pack)
    }

    /** Copies [from] into [dir] as [name]; returns its path inside the pack. */
    private fun copyIn(dir: DocumentFile, folderPath: String, name: String, from: File): String {
        dir.findFile(name)?.delete()
        // octet-stream so Android keeps the name exactly as it is.
        val file = dir.createFile("application/octet-stream", name) ?: throw IOException("Couldn't create $name")
        app.contentResolver.openOutputStream(file.uri, "wt")?.use { out -> from.inputStream().use { it.copyTo(out) } }
            ?: throw IOException("Couldn't write $name")
        val saved = file.name ?: name
        return if (folderPath.isEmpty()) saved else "$folderPath/$saved"
    }

    /** Reads every useful entry of the zip in order, with a cleaned-up path (no "..", no Mac clutter). */
    private fun zipEntries(zip: Uri, each: (String, ZipInputStream) -> Unit) {
        val stream = app.contentResolver.openInputStream(zip) ?: throw IOException("Couldn't open the zip")
        ZipInputStream(stream.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val parts = e.name.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." && it != ".." }
                if (parts.isEmpty() || parts.any { it == "__MACOSX" || it.startsWith("._") || it == ".DS_Store" }) continue
                each(parts.joinToString("/") { SafeFiles.safeName(it) }, z)
            }
        }
    }

    /** How long a sound file is, without decoding it all. 0 if it can't tell. */
    private fun seconds(file: File): Double = runCatching {
        FileInputStream(file).use { Wav.read(it.channel).seconds }
    }.recoverCatching {
        val x = MediaExtractor()
        try {
            x.setDataSource(file.path)
            val f = (0 until x.trackCount).map { x.getTrackFormat(it) }.first { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            f.getLong(MediaFormat.KEY_DURATION) / 1e6
        } finally { x.release() }
    }.getOrDefault(0.0)

    /** A sound's file, or null if it's gone. */
    fun file(item: Item, path: String): DocumentFile? {
        var d: DocumentFile = item.dir
        for (part in path.split('/')) d = d.findFile(part) ?: return null
        return d.takeIf { it.isFile }
    }

    /** A sound as interleaved stereo at 48 kHz, at most [maxSeconds] long. */
    fun load(item: Item, path: String, maxSeconds: Int = 30): FloatArray {
        val file = file(item, path) ?: throw IOException("$path is missing from the pack's folder")
        if (SourceWav.isWav(app, file.uri)) return SourceWav(app, file.uri).use { read(it, maxSeconds) }
        val tmp = File(app.cacheDir, "pack-sound.wav")
        try {
            Decoder.toWav(app, file.uri, tmp) {}
            return SourceWav(app, Uri.fromFile(tmp)).use { read(it, maxSeconds) }
        } finally {
            tmp.delete()
        }
    }

    private fun read(w: SourceWav, maxSeconds: Int): FloatArray {
        val frames = minOf(w.info.frames, maxSeconds.toLong() * w.info.sampleRate).toInt()
        return Resample.toStereo(w.read(0, frames), w.info.channels, w.info.sampleRate, Kit.RATE)
    }
}
