package app.crate.feature.sampler

import android.content.Context

/** The Sampler tool: chop a recording or a file onto pads and play it, on the screen or Push 2. */
object SamplerTool {
    const val NAME = "Sampler"
    const val SUMMARY = "Chop and play samples, Push 2 pads"
    const val READY = true

    fun open(context: Context) = context.startActivity(SamplerActivity.intent(context))
}
