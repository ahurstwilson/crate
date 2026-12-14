package app.crate.feature.editor

import android.content.Context
import android.content.Intent

/** The Editor tool: your own edits of tracks, rearranged on the beat. */
object EditorTool {
    const val NAME = "Editor"
    const val SUMMARY = "Your own edits of tracks, rearranged on the beat"
    const val READY = true

    fun open(context: Context) = context.startActivity(Intent(context, EditorActivity::class.java))
}
