package app.crate.core.bugreport

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A short diary of trial runs (for example how long a stems split took and how warm the phone
 * got), kept in the app's own files so it outlives the log. Every bug report includes it as
 * trials.txt. Keeps the last 300 lines.
 */
object TrialLog {
    private const val NAME = "trials.txt"
    private const val KEEP = 300

    private fun file(context: Context) = File(context.applicationContext.filesDir, NAME)

    @Synchronized
    fun add(context: Context, line: String) {
        runCatching {
            val f = file(context)
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.UK).format(Date())
            val lines = (if (f.exists()) f.readLines() else emptyList()) + "$stamp  $line"
            f.writeText(lines.takeLast(KEEP).joinToString("\n", postfix = "\n"))
        }
    }

    @Synchronized
    fun read(context: Context): String? = runCatching { file(context).takeIf { it.exists() }?.readText() }.getOrNull()
}
