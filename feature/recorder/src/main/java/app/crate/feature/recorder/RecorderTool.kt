package app.crate.feature.recorder

import android.content.Context
import android.content.Intent

/** The Recorder tool: record sets, vinyl, other apps and the mic, with "now playing" tracklists. Plus Crate, the list of what you've made. */
object RecorderTool {
    const val NAME = "Recorder"
    const val SUMMARY = "Record sets and vinyl from the mixer, with tracklists"
    const val READY = true

    fun open(context: Context) = context.startActivity(Intent(context, RecorderActivity::class.java))

    /** Crate: your recordings (and later samples, kits and edits). */
    fun openCrate(context: Context) = context.startActivity(Intent(context, LibraryActivity::class.java))
}
