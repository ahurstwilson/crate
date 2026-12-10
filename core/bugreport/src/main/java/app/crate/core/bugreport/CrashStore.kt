package app.crate.core.bugreport

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps details of a crash so they can be offered as a bug report on the next launch.
 * Kotlin crashes are caught directly; crashes in the C++ engine and freezes ("not responding")
 * come from Android's own record of how the app last closed. Nothing is sent anywhere.
 */
object CrashStore {
    class Crash(val summary: String, val details: String, val attachment: ByteArray?)

    private fun dir(context: Context) = File(context.filesDir, "crash").apply { mkdirs() }
    private fun javaCrashFile(context: Context) = File(dir(context), "last-crash.txt")
    private fun prefs(context: Context) = context.getSharedPreferences("crash", Context.MODE_PRIVATE)

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val text = buildString {
                    appendLine("Time: ${now()}")
                    appendLine("App: ${AppInfo.version(app)}")
                    appendLine("Device: ${AppInfo.device()}")
                    appendLine("Thread: ${thread.name}")
                    appendLine()
                    append(Log.getStackTraceString(error))
                }
                javaCrashFile(app).writeText(text)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** The crash from last time, if there is one not yet offered. */
    fun pending(context: Context): Crash? {
        javaCrashFile(context).takeIf { it.exists() }?.let { file ->
            val text = file.readText()
            return Crash(text.lineSequence().firstOrNull { it.contains("Exception") || it.contains("Error") } ?: "Crash", text, null)
        }
        val lastSeen = prefs(context).getLong("last_exit_seen", 0)
        val am = context.getSystemService(ActivityManager::class.java)
        val exit = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull() }.getOrNull()
            ?: return null
        if (exit.timestamp <= lastSeen) return null
        val kind = when (exit.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Crash in the audio engine (native)"
            ApplicationExitInfo.REASON_ANR -> "App froze (not responding)"
            ApplicationExitInfo.REASON_CRASH -> "Crash"
            else -> return null
        }
        val trace = runCatching { exit.traceInputStream?.use { it.readBytes() } }.getOrNull()
        val details = buildString {
            appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.UK).format(Date(exit.timestamp))}")
            appendLine("What: $kind")
            appendLine("Android says: ${exit.description ?: "-"}")
            appendLine("Importance: ${exit.importance}, memory: ${exit.pss} kB")
            if (exit.reason == ApplicationExitInfo.REASON_ANR && trace != null) {
                appendLine(); append(trace.decodeToString())
            }
        }
        // Native crash traces are a binary "tombstone"; attach them as they are.
        val attachment = if (exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) trace else null
        return Crash(kind, details, attachment)
    }

    /** Call once the crash has been offered, whether or not the user made a report. */
    fun markOffered(context: Context) {
        javaCrashFile(context).delete()
        val am = context.getSystemService(ActivityManager::class.java)
        val latest = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, 1).firstOrNull()?.timestamp }
            .getOrNull() ?: System.currentTimeMillis()
        prefs(context).edit().putLong("last_exit_seen", latest).apply()
    }

    private fun now() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.UK).format(Date())
}
