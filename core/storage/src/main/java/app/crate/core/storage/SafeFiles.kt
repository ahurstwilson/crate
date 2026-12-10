package app.crate.core.storage

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import java.io.FileOutputStream
import java.io.IOException

/**
 * File helpers for the user's folder.
 *
 * Safe saving: a file is never overwritten in place. The new content goes to "name.tmp" and is
 * read back to check it; the old file is renamed to "name.old"; then "name.tmp" becomes "name".
 * Whatever moment the app dies, at least one complete copy is on disk, and [readSafely] finds it.
 */
object SafeFiles {
    // octet-stream stops Android adding its own extension to our file names.
    private const val MIME = "application/octet-stream"

    fun folder(parent: DocumentFile, name: String): DocumentFile =
        parent.findFile(name)?.takeIf { it.isDirectory }
            ?: parent.createDirectory(name)
            ?: throw IOException("Couldn't create folder \"$name\"")

    fun readBytes(context: Context, file: DocumentFile): ByteArray =
        context.contentResolver.openInputStream(file.uri)?.use { it.readBytes() }
            ?: throw IOException("Couldn't open ${file.name}")

    /** Writes a brand-new file (replacing any file with that name). Not atomic on its own. */
    fun writeNew(context: Context, dir: DocumentFile, name: String, bytes: ByteArray): DocumentFile {
        dir.findFile(name)?.delete()
        val file = dir.createFile(MIME, name) ?: throw IOException("Couldn't create $name")
        context.contentResolver.openOutputStream(file.uri, "wt")?.use { out ->
            out.write(bytes)
            out.flush()
            (out as? FileOutputStream)?.fd?.sync()
        } ?: throw IOException("Couldn't write $name")
        return file
    }

    /** Temp file, check, then rename. See the class note. */
    fun writeAtomically(context: Context, dir: DocumentFile, name: String, bytes: ByteArray) {
        val tmpName = "$name.tmp"
        val oldName = "$name.old"
        val tmp = writeNew(context, dir, tmpName, bytes)
        if (!readBytes(context, tmp).contentEquals(bytes)) throw IOException("Check after writing $name failed")
        dir.findFile(oldName)?.delete()
        dir.findFile(name)?.let { current ->
            if (!current.renameTo(oldName)) throw IOException("Couldn't move old $name aside")
        }
        if (!tmp.renameTo(name)) throw IOException("Couldn't rename $tmpName to $name")
        dir.findFile(oldName)?.delete()
    }

    /**
     * Reads "name", or if a save was cut short, the leftover "name.tmp" or "name.old",
     * whichever is complete ([isValid]). A recovered copy is saved back as "name".
     */
    fun readSafely(context: Context, dir: DocumentFile, name: String, isValid: (ByteArray) -> Boolean): ByteArray? {
        for (candidate in listOf(name, "$name.tmp", "$name.old")) {
            val file = dir.findFile(candidate) ?: continue
            val bytes = runCatching { readBytes(context, file) }.getOrNull() ?: continue
            if (!isValid(bytes)) continue
            if (candidate != name) writeAtomically(context, dir, name, bytes)
            return bytes
        }
        return null
    }

    fun safeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "-").trim().ifEmpty { "Untitled" }
}
