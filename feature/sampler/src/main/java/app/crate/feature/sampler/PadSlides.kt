package app.crate.feature.sampler

/**
 * Which pad each finger is on, for sliding between pads in Notes mode.
 *
 * Each finger is tracked on its own (by its pointer id). When a finger moves onto another
 * pad, the old note is let go and the new one played; off the grid, the note is let go.
 * A pad another finger is still holding isn't let go, and isn't played a second time.
 */
internal class PadSlides {
    interface Out {
        fun down(pad: Int)
        fun up(pad: Int)
    }

    private val held = HashMap<Int, Int>() // finger (pointer id) -> pad

    fun isHeld(pad: Int) = held.containsValue(pad)

    /** The pad [finger] is on, or -1. */
    fun padOf(finger: Int) = held[finger] ?: -1

    /** A finger landed on [pad] (-1 = off the grid). */
    fun land(finger: Int, pad: Int, out: Out) {
        if (pad < 0) return
        held[finger] = pad
        out.down(pad)
    }

    /** A finger lifted (or the touch was cancelled). */
    fun lift(finger: Int, out: Out) {
        val pad = held.remove(finger) ?: return
        if (!held.containsValue(pad)) out.up(pad)
    }

    /** A finger moved and is now over [pad] (-1 = off the grid). True if anything changed. */
    fun move(finger: Int, pad: Int, out: Out): Boolean {
        val old = held[finger] ?: -1
        if (old == pad) return false
        if (old >= 0) {
            held.remove(finger)
            if (!held.containsValue(old)) out.up(old)
        }
        if (pad >= 0) {
            val other = held.containsValue(pad)
            held[finger] = pad
            if (!other) out.down(pad)
        }
        return true
    }

    fun liftAll(out: Out) {
        held.keys.toList().forEach { lift(it, out) }
    }
}
