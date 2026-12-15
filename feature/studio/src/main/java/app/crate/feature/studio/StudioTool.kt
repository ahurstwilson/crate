package app.crate.feature.studio

import android.content.Context
import android.content.Intent

/** The Studio tool. First part: layering clips on tracks at one tempo, then mixing to a WAV. */
object StudioTool {
    const val NAME = "Studio"
    const val SUMMARY = "Layer your edits, kit pads and files on tracks, then mix them down"
    const val READY = true

    fun open(context: Context) = context.startActivity(Intent(context, StudioActivity::class.java))
}
