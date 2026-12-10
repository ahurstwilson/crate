package app.crate.feature.records

import android.content.Context
import android.content.Intent

/** The Records tool: your vinyl from Discogs, tap BPM, pitch guide, 33/45 tricks, trainer, what goes well next. */
object RecordsTool {
    const val NAME = "Records"
    const val SUMMARY = "Your vinyl: BPM, pitch guide, Discogs list"
    const val READY = true

    fun open(context: Context) = context.startActivity(Intent(context, RecordsActivity::class.java))

    /** Forget the loaded collection, e.g. after the user picks a different folder. */
    fun folderChanged() = RecordsRepo.reset()
}
