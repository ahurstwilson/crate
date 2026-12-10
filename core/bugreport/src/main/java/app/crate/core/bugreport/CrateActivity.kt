package app.crate.core.bugreport

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
 * and offers last time's crash (once per app start).
 */
abstract class CrateActivity : ComponentActivity() {
    protected val bugReporter by lazy { BugReporter(this) }
    private val shake by lazy { ShakeDetector(this) { bugReporter.start() } }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        addBugButton()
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

    private fun addBugButton() {
        val density = resources.displayMetrics.density
        val margin = (16 * density).toInt()
        val button = Button(this).apply {
            text = "🐞 Bug"
            contentDescription = "Report a bug"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = 28 * density
                setColor(Color.parseColor("#C62828"))
            }
            elevation = 6 * density
            setOnClickListener { bugReporter.start() }
        }
        addContentView(button, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END,
        ))
        ViewCompat.setOnApplyWindowInsetsListener(button) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.updateLayoutParams<FrameLayout.LayoutParams> {
                setMargins(margin, margin, margin + bars.right, margin + bars.bottom)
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
