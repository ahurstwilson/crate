package app.crate.core.storage

import org.json.JSONArray
import org.json.JSONObject

/** One project, as stored in its project.json. Small and readable on purpose. */
data class Project(
    val id: String,
    val name: String,
    val createdAt: Long,
    val savedAt: Long,
    val saveCount: Int,
    val appVersion: String,
    /** Audio files in the project's "audio" folder. Originals are never changed. */
    val audioFiles: List<String> = emptyList(),
    /** Which tool made it: "test", "recording", and later "kit", "edit"… */
    val tool: String = "",
    /** The tool's own data, as JSON text (the Recorder keeps its tracklist here). */
    val data: String = "{}",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("formatVersion", ProjectFormat.CURRENT_VERSION)
        .put("id", id)
        .put("name", name)
        .put("createdAt", createdAt)
        .put("savedAt", savedAt)
        .put("saveCount", saveCount)
        .put("appVersion", appVersion)
        .put("audioFiles", JSONArray(audioFiles))
        .put("tool", tool)
        .put("data", JSONObject(data))

    companion object {
        fun fromJson(o: JSONObject): Project = Project(
            id = o.getString("id"),
            name = o.getString("name"),
            createdAt = o.getLong("createdAt"),
            savedAt = o.getLong("savedAt"),
            saveCount = o.optInt("saveCount", 0),
            appVersion = o.optString("appVersion", ""),
            audioFiles = o.optJSONArray("audioFiles")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList(),
            tool = o.optString("tool"),
            data = (o.optJSONObject("data") ?: JSONObject()).toString(),
        )
    }
}

/**
 * The project file's version number and the upgrades between versions.
 * When the format changes: bump CURRENT_VERSION and add a step to [migrations].
 * ProjectStore keeps a backup copy of the file before upgrading it.
 */
object ProjectFormat {
    const val CURRENT_VERSION = 2

    /** Key n upgrades a project from version n to n + 1. */
    private val migrations: Map<Int, (JSONObject) -> JSONObject> = mapOf(
        // 2 (Recorder, Dec 2026): projects say which tool made them. Version 1 only had test projects.
        1 to { json -> json.put("tool", "test").put("data", JSONObject()) },
    )

    fun versionOf(json: JSONObject): Int = json.optInt("formatVersion", 1)

    fun upgrade(json: JSONObject): JSONObject {
        var version = versionOf(json)
        if (version > CURRENT_VERSION) {
            throw IllegalStateException("This project was saved by a newer version of Crate (format $version). Update the app.")
        }
        var result = json
        while (version < CURRENT_VERSION) {
            val step = migrations[version] ?: throw IllegalStateException("No upgrade from project format $version")
            result = step(result)
            version++
            result.put("formatVersion", version)
        }
        return result
    }
}
