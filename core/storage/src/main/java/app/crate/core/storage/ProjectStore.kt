package app.crate.core.storage

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Projects in the user's folder:
 *
 *   <your folder>/Projects/<project name>/
 *       project.json      the current version
 *       audio/            the project's audio (originals, never changed)
 *       versions/         the last 20 saves, newest last
 *       backups/          a copy taken before any format upgrade
 *
 * All file access is slow-ish: call these off the main thread.
 */
class ProjectStore(private val context: Context, private val folder: StorageFolder, private val appVersion: String) {

    class Handle internal constructor(val dir: DocumentFile) {
        val folderName: String get() = dir.name ?: "?"
    }

    private fun projectsDir(): DocumentFile {
        val root = folder.root() ?: throw IOException("No storage folder chosen yet")
        return SafeFiles.folder(root, PROJECTS)
    }

    /** Every project folder, newest name last. Reads only the folder list, not the files. */
    fun list(): List<Handle> =
        projectsDir().listFiles().filter { it.isDirectory }.sortedBy { it.name }.map(::Handle)

    /** The project folder called [folderName], if it's there. */
    fun find(folderName: String): Handle? =
        projectsDir().findFile(folderName)?.takeIf { it.isDirectory }?.let(::Handle)

    /** The project's audio folder (made if missing). */
    fun audioDir(handle: Handle): DocumentFile = SafeFiles.folder(handle.dir, AUDIO)

    /**
     * Renames the project, and its folder too when that name is free. Returns the (possibly new) handle.
     * The folder keeps its old name if Android won't rename it; the project name changes either way.
     */
    fun rename(handle: Handle, project: Project, newName: String): Pair<Handle, Project> {
        val saved = save(handle, project.copy(name = newName))
        val wanted = SafeFiles.safeName(newName)
        if (wanted == handle.folderName || projectsDir().findFile(wanted) != null) return handle to saved
        val renamed = runCatching { handle.dir.renameTo(wanted) }.getOrDefault(false)
        val dir = if (renamed) projectsDir().findFile(wanted) ?: handle.dir else handle.dir
        return Handle(dir) to saved
    }

    fun create(name: String, tool: String = "test", data: String = "{}"): Pair<Handle, Project> {
        val parent = projectsDir()
        var dirName = SafeFiles.safeName(name)
        var n = 2
        while (parent.findFile(dirName) != null) dirName = "${SafeFiles.safeName(name)} ($n)".also { n++ }
        val dir = parent.createDirectory(dirName) ?: throw IOException("Couldn't create project folder")
        SafeFiles.folder(dir, AUDIO)
        val now = System.currentTimeMillis()
        val project = Project(UUID.randomUUID().toString(), name, now, now, 0, appVersion, tool = tool, data = data)
        val handle = Handle(dir)
        return handle to save(handle, project)
    }

    /** Saves safely and keeps the last [KEEP_VERSIONS] versions. Returns the project as saved. */
    fun save(handle: Handle, project: Project): Project {
        val saved = project.copy(savedAt = System.currentTimeMillis(), saveCount = project.saveCount + 1, appVersion = appVersion)
        val bytes = saved.toJson().toString(2).toByteArray()
        SafeFiles.writeAtomically(context, handle.dir, FILE, bytes)
        val versions = SafeFiles.folder(handle.dir, VERSIONS)
        SafeFiles.writeNew(context, versions, stamp(saved.savedAt) + "-" + saved.saveCount + ".json", bytes)
        pruneVersions(versions)
        return saved
    }

    /** Opens a project, recovering from a cut-short save and upgrading old formats (backup first). */
    fun open(handle: Handle): Project {
        val bytes = SafeFiles.readSafely(context, handle.dir, FILE) { b ->
            runCatching { JSONObject(b.decodeToString()) }.isSuccess
        } ?: throw IOException("project.json is missing or damaged in ${handle.folderName}")
        val json = JSONObject(bytes.decodeToString())
        val version = ProjectFormat.versionOf(json)
        if (version < ProjectFormat.CURRENT_VERSION) {
            val backups = SafeFiles.folder(handle.dir, BACKUPS)
            SafeFiles.writeNew(context, backups, "project-format$version-${stamp(System.currentTimeMillis())}.json", bytes)
            val upgraded = Project.fromJson(ProjectFormat.upgrade(json))
            return save(handle, upgraded.copy(saveCount = upgraded.saveCount - 1))
        }
        return Project.fromJson(ProjectFormat.upgrade(json))
    }

    fun versionCount(handle: Handle): Int =
        handle.dir.findFile(VERSIONS)?.listFiles()?.count { it.name?.endsWith(".json") == true } ?: 0

    private fun pruneVersions(versions: DocumentFile) {
        val files = versions.listFiles().filter { it.name?.endsWith(".json") == true }.sortedBy { it.name }
        files.dropLast(KEEP_VERSIONS).forEach { it.delete() }
    }

    private fun stamp(time: Long) = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date(time))

    companion object {
        const val KEEP_VERSIONS = 20
        const val PROJECTS = "Projects"
        const val FILE = "project.json"
        const val AUDIO = "audio"
        const val VERSIONS = "versions"
        const val BACKUPS = "backups"
    }
}
