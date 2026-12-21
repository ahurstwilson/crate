package app.crate.core.bugreport

import android.app.AlertDialog
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import app.crate.core.ui.Look
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams

/**
 * Base for every Crate screen: adds the bug report button, shake-to-report,
 * offers last time's crash (once per app start), and keeps the screen on.
 */
abstract class CrateActivity : ComponentActivity() {
    protected val bugReporter by lazy { BugReporter(this) }
    private val shake by lazy { ShakeDetector(this) { bugReporter.start() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        Look.init(this)
        super.onCreate(savedInstanceState)
        // Every way up, upside down too (the user asked, 21 Dec: easier with the hub's cable at the
        // top), following the phone's own Auto-rotate switch.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        addBugButton()
        // While Crate is on screen the phone never locks by itself: only the side button locks it
        // (the user asked, 19 Dec: recording, playing). Set on the screen's top view, so screens
        // that switch the window's own keep-on flag off after a job don't undo it.
        window.decorView.keepScreenOn = true
        if (!crashChecked) {
            crashChecked = true
            CrashStore.pending(this)?.let(::offerCrash)
        }
    }

    override fun onResume() {
        super.onResume()
        shake.start()
    }

    override fun onPause() {
        shake.stop()
        super.onPause()
    }

    /** The red Bug button, in the top right corner of every screen. */
    private fun addBugButton() {
        val density = resources.displayMetrics.density
        val margin = (8 * density).toInt()
        val button = Button(this).apply {
            text = "🐞 Bug"
            contentDescription = "Report a bug"
            isAllCaps = false
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            background = Look.box(this@CrateActivity, Look.red, 22)
            minHeight = (44 * density).toInt(); minimumHeight = minHeight
            minWidth = (76 * density).toInt(); minimumWidth = minWidth
            setPadding((14 * density).toInt(), 0, (14 * density).toInt(), 0)
            stateListAnimator = null
            elevation = 6 * density
            setOnClickListener { bugReporter.start() }
        }
        addContentView(button, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, (44 * density).toInt(), Gravity.TOP or Gravity.END,
        ))
        ViewCompat.setOnApplyWindowInsetsListener(button) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updateLayoutParams<FrameLayout.LayoutParams> {
                setMargins(margin, margin + bars.top, margin + bars.right, margin)
            }
            insets
        }
    }

    private fun offerCrash(crash: CrashStore.Crash) {
        AlertDialog.Builder(this)
            .setTitle("Crate closed unexpectedly")
            .setMessage("${crash.summary}\n\nMake a bug report about it? Nothing is sent unless you send it.")
            .setPositiveButton("Make report") { _, _ -> CrashStore.markOffered(this); bugReporter.start(crash) }
            .setNegativeButton("Not now") { _, _ -> CrashStore.markOffered(this) }
            .setCancelable(false)
            .show()
    }

    private companion object {
        var crashChecked = false
    }
}
