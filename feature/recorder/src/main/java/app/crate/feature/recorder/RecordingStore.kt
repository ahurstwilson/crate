package app.crate.feature.recorder

import android.content.Context
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import app.crate.core.bugreport.AppInfo
import app.crate.core.storage.Project
import app.crate.core.storage.ProjectStore
import app.crate.core.storage.StorageFolder
import app.crate.core.storage.Wav
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * Recordings, kept as projects in the user's folder (see [Recording]). All calls touch storage:
 * make them off the main thread.
 */
class RecordingStore(context: Context) {
    private val app = context.applicationContext
    private val projects = ProjectStore(app, StorageFolder(app), AppInfo.version(app))

    class Item(val handle: ProjectStore.Handle, val project: Project, val recording: Recording) {
        val folderName: String get() = handle.folderName
        val name: String get() = project.name
    }

    fun hasFolder(): Boolean = StorageFolder(app).root() != null

    /** Makes the project folder and an empty audio file. */
    fun create(name: String, rec: Recording): Pair<Item, DocumentFile> {
        val (handle, project) = projects.create(name, Recording.TOOL, rec.toJson().toString())
        val audio = projects.audioDir(handle)
        val file = audio.createFile("audio/x-wav", rec.file) ?: throw IOException("Couldn't create the recording file")
        // Android may have changed the name (e.g. "recording (1).wav"): remember the real one.
        file.name?.let { rec.file = it }
        val saved = projects.save(handle, project.copy(audioFiles = listOf(rec.file), data = rec.toJson().toString()))
        return Item(handle, saved, rec) to file
    }

    /** Saves the recording's details and tracklist (safe save, last 20 versions kept). */
    fun save(item: Item, rec: Recording = item.recording): Item {
        val saved = projects.save(item.handle, item.project.copy(data = rec.toJson().toString()))
        return Item(item.handle, saved, rec)
    }

    fun rename(item: Item, name: String): Item {
        val (handle, project) = projects.rename(item.handle, item.project, name)
        return Item(handle, project, item.recording)
    }

    fun open(folderName: String): Item? {
        val handle = projects.find(folderName) ?: return null
        val project = projects.open(handle)
        if (project.tool != Recording.TOOL) return null
        return Item(handle, project, Recording.fromData(project.data))
    }

    fun audioFile(item: Item): DocumentFile? =
        item.handle.dir.findFile(ProjectStore.AUDIO)?.findFile(item.recording.file)

    /**
     * Every recording, newest first. Any left marked "recording" that isn't recording now was cut
     * short (crash, flat battery, phone restarted): its WAV header is repaired and it's marked
     * recovered. [recovered] collects their names.
     */
    fun list(recovered: MutableList<String>? = null): List<Item> {
        val live = RecorderService.liveFolder
        return projects.list().mapNotNull { handle ->
            runCatching {
                val project = projects.open(handle)
                if (project.tool != Recording.TOOL) return@runCatching null
                var item = Item(handle, project, Recording.fromData(project.data))
                if (item.recording.state == Recording.RECORDING && handle.folderName != live) {
                    item = recover(item)
                    recovered?.add(item.name)
                }
                item
            }.onFailure { Log.e(TAG, "Couldn't read ${handle.folderName}", it) }.getOrNull()
        }.sortedByDescending { it.recording.startedAt }
    }

    /** Repairs a recording that was cut short, and marks it recovered. */
    fun recover(item: Item): Item {
        val rec = item.recording
        val file = audioFile(item)
        if (file != null) {
            runCatching {
                app.contentResolver.openFileDescriptor(file.uri, "rw")!!.use { pfd ->
                    val input = FileInputStream(pfd.fileDescriptor).channel
                    val output = FileOutputStream(pfd.fileDescriptor).channel
                    val info = Wav.repair(input, output)
                    rec.lengthMs = (info.seconds * 1000).toLong()
                }
            }.onFailure { Log.e(TAG, "Couldn't repair ${file.name}", it) }
        }
        rec.state = Recording.RECOVERED
        Log.i(TAG, "Recovered ${item.folderName}: ${Tracklist.time(rec.lengthMs)}")
        return save(item, rec)
    }

    companion object {
        const val TAG = "CrateRecorder"
    }
}
