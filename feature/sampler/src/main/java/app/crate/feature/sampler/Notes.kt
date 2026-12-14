package app.crate.feature.sampler

/**
 * Note mode: the pads play one slice as notes, all in key ("scale lock"), so every pad works with
 * the others and with the sound's own key, or with a record's key. Keys are numbers as in Records'
 * Analysis: 0–11 major with that root (0 = C), 12–23 minor. They're never shown by name.
 * Plain Kotlin, so it can be tested.
 */
object Notes {
    private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val MINOR = intArrayOf(0, 2, 3, 5, 7, 8, 10)

    /** Semitones above the key's root for scale step [degree] (0 = root; 7 = root an octave up; negative goes down). */
    fun semitones(degree: Int, minor: Boolean): Int {
        val steps = if (minor) MINOR else MAJOR
        val octave = Math.floorDiv(degree, 7)
        return octave * 12 + steps[Math.floorMod(degree, 7)]
    }

    /**
     * The scale step under a pad. Along a row: the next step up. Each row up: [rowStep] steps higher
     * (Push 2's own layout uses 3, a fourth; the phone's 4 × 4 uses 4, so its 16 pads run in order).
     */
    fun degree(row: Int, col: Int, rowStep: Int, octave: Int = 0): Int = row * rowStep + col + octave * 7

    /** True if the step is a root (any octave): those pads are lit differently. */
    fun isRoot(degree: Int) = Math.floorMod(degree, 7) == 0

    /** A chord on one pad: the step, and the steps two and four above it (a triad that stays in key). */
    fun chord(degree: Int): IntArray = intArrayOf(degree, degree + 2, degree + 4)

    /**
     * How far to move the slice so its root lands on [target]'s root: the smallest move, −6 to +5.
     * With no target (or no key found), 0: the slice plays as recorded on the root pads.
     */
    fun shift(sliceKey: Int, target: Int): Int {
        if (sliceKey < 0 || target < 0) return 0
        val d = Math.floorMod(target % 12 - sliceKey % 12, 12)
        return if (d > 5) d - 12 else d
    }

    /** Whether to use the minor scale: the target's, or else the slice's own (major if not known). */
    fun minor(sliceKey: Int, target: Int): Boolean = if (target >= 0) target >= 12 else sliceKey >= 12

    /** The pitch, in semitones from the slice as recorded, for a pad's step. */
    fun pitch(degree: Int, sliceKey: Int, target: Int): Int =
        shift(sliceKey, target) + semitones(degree, minor(sliceKey, target))
}
