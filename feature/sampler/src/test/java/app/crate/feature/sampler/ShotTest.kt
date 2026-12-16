package app.crate.feature.sampler

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.crate.core.ui.Look
import app.crate.core.ui.Ui
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ShotTest {
    @Test
    fun kitScreen() {
        val ctx = ContextThemeWrapper(org.robolectric.RuntimeEnvironment.getApplication(), app.crate.core.ui.R.style.Theme_Crate)
        val ui = Ui(ctx)
        val content = ui.sections()
        content.addView(ui.text("Soul break kit · 16 slices", 13f, 0.7f))
        content.addView(ui.row(ui.button("− Zoom") {}, ui.button("+ Zoom") {}, ui.button("Undo") {}, ui.button("Big wave") {}))
        content.addView(ui.heading("Cut by"))
        val cut = listOf("Hits", "Equal", "Beat", "By hand").map { ui.button(it) {} }
        content.addView(ui.choices(*cut.toTypedArray()))
        Ui.mark(cut[2], true)
        content.addView(ui.heading("Pads"))
        val modes = listOf(ui.button("Pads") {}, ui.button("Notes") {})
        content.addView(ui.choices(*modes.toTypedArray())); Ui.mark(modes[1], true)
        val piano = PianoView(ctx).apply { home = 2 }
        content.addView(piano)
        val chords = ui.button("Chords: Open") {}
        content.addView(ui.row(ui.button("− Octave") {}, ui.button("+ Octave") {}, chords)); Ui.mark(chords, true)
        val pads = PadGridView(ctx).apply { notes = BooleanArray(16) { it % 7 == 0 } }
        content.addView(pads)
        content.addView(ui.heading("Pad A1"))
        content.addView(ui.text("Sound", 14f, 0.7f))
        val sounds = (listOf("Slice", "Bass", "Keys", "Pad")).map { ui.button(it) {} }
        content.addView(ui.choices(*sounds.toTypedArray())); Ui.mark(sounds[2], true)
        val knobs = listOf("Pitch" to 30, "Volume" to 100, "Pan" to 100, "Filter" to 70, "Attack (fade in)" to 0, "Release (fade out)" to 40).map { (n, v) ->
            ui.knob(n, if (n.startsWith("Pitch")) 48 else if (n.startsWith("A") || n.startsWith("R")) 100 else 200,
                if (n.startsWith("Pitch")) 24 else if (n.startsWith("A") || n.startsWith("R")) 0 else 100).apply { set(v, if (n == "Pitch") "+6 (higher, faster)" else "$v%") }
        }
        content.addView(ui.knobs(*knobs.toTypedArray()))
        content.addView(ui.text("One-shot plays to the end. Hold plays while you hold. Loop goes round while you hold.", 12f, 0.6f))
        val page = ui.page(ui.title("Soul break kit"), ui.text("Opening…", 13f, 0.7f), content)
        shoot(page, "kit")
    }

    @Test
    fun firstScreen() {
        val ctx = ContextThemeWrapper(org.robolectric.RuntimeEnvironment.getApplication(), app.crate.core.ui.R.style.Theme_Crate)
        val ui = Ui(ctx)
        val page = ui.page(
            ui.title("Crate"), ui.text("Version 0.1.80", 14f, 0.7f),
            ui.heading("Gear"), ui.text("USB: Focusrite Scarlett 2i2\n48000 Hz · buffer 192"), ui.button("Check again") {},
            ui.heading("Tools (coming one at a time)"), ui.button("Open Records") {}, ui.button("Open Recorder") {}, ui.button("Open Sampler") {},
            ui.bigButton("● Record", Ui.RED) {},
        )
        shoot(page, "first")
    }

    private fun shoot(v: View, name: String) {
        val dm = v.resources.displayMetrics
        val w = dm.widthPixels
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val h = maxOf(1, (v as? android.view.ViewGroup)?.getChildAt(0)?.measuredHeight ?: v.measuredHeight)
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bmp).apply { drawColor(Look.bg); v.draw(this) }
        val dir = File("build/shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
