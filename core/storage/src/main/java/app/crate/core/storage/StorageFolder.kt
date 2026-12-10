package app.crate.core.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import androidx.documentfile.provider.DocumentFile

/**
 * The folder the user picked (for example Music/Crate), through Android's folder picker.
 * All user files live here, never only inside the app, so reinstalling never loses work.
 */
class StorageFolder(private val context: Context) {
    private val prefs = context.getSharedPreferences("storage", Context.MODE_PRIVATE)

    /** The chosen folder, or null if none is chosen or Android has dropped our access to it. */
    val treeUri: Uri?
        get() = prefs.getString(KEY_TREE, null)?.let(Uri::parse)?.takeIf(::hasAccess)

    fun remember(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        prefs.edit { putString(KEY_TREE, uri.toString()) }
    }

    fun root(): DocumentFile? = treeUri?.let { DocumentFile.fromTreeUri(context, it) }

    /** A readable name for the folder, such as "Crate". */
    fun displayName(): String? = root()?.name

    private fun hasAccess(uri: Uri) = context.contentResolver.persistedUriPermissions.any {
        it.uri == uri && it.isReadPermission && it.isWritePermission
    }

    private companion object {
        const val KEY_TREE = "tree_uri"
    }
}
