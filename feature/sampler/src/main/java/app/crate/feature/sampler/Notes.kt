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

    /**
     * Chord shapes, as note-set steps above the note played, so every note of every shape stays in
     * the note set and works with the others. Names are plain words (no theory names on screen).
     * 0: the step and the steps two and four above (the first version's only chord).
     * 1: the same with one more note, six steps above.
     * 2: "Open": spread wide: the step, four above, and nine above (over an octave).
     * 3: two notes: the step and four above.
     */
    val SHAPES: List<Pair<String, IntArray>> = listOf(
        "3 notes" to intArrayOf(0, 2, 4),
        "4 notes" to intArrayOf(0, 2, 4, 6),
        "Open" to intArrayOf(0, 4, 9),
        "2 notes" to intArrayOf(0, 4),
    )

    /** The most notes any chord shape plays at once. */
    const val MAX_CHORD = 4

    fun shapeName(shape: Int): String = SHAPES[shape.coerceIn(0, SHAPES.size - 1)].first

    /** A chord on one pad or note: [shape] from [SHAPES] (0, the plain three-note one, if not given). */
    fun chord(degree: Int, shape: Int = 0): IntArray =
        SHAPES[shape.coerceIn(0, SHAPES.size - 1)].second.let { s -> IntArray(s.size) { degree + s[it] } }

    // ------------------------------------------------------------------ the piano

    /** Note names, only ever shown on the piano keyboard (0 = C). */
    val NAMES = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    fun noteName(note: Int): String = NAMES[Math.floorMod(note, 12)]

    /** True for the black keys. */
    fun isBlack(note: Int): Boolean = Math.floorMod(note, 12) in intArrayOf(1, 3, 6, 8, 10)

    /** The 12 notes (0 = C) in the note set on home note [home]: true where a key is in the set. */
    fun noteSet(home: Int, minor: Boolean): BooleanArray {
        val out = BooleanArray(12)
        for (d in 0 until 7) out[Math.floorMod(home + semitones(d, minor), 12)] = true
        return out
    }

    /** A key in Records' numbering (0–11 major, 12–23 minor) with home note [home] (0 = C). */
    fun keyOf(home: Int, minor: Boolean): Int = Math.floorMod(home, 12) + if (minor) 12 else 0

    /**
     * The home note (0 = C) the pads play at pitch 0: the target's, else the slice's own. −1 if the
     * slice's own note isn't known: then nothing can move it, so where its home note is isn't known.
     */
    fun home(sliceKey: Int, target: Int): Int = when {
        sliceKey < 0 -> -1
        target >= 0 -> target % 12
        else -> sliceKey % 12
    }

    /**
     * Where a note [semis] above home note [home] sits on the two-octave piano (0–23, from the lower
     * C): the home note in the lower octave, wrapping round past the top.
     */
    fun pianoKey(home: Int, semis: Int): Int = Math.floorMod(Math.floorMod(home, 12) + semis, 24)

    /** The smallest move (−6 to +5 semitones) from home note [from] to home note [to]. */
    fun move(from: Int, to: Int): Int {
        val d = Math.floorMod(to - from, 12)
        return if (d > 5) d - 12 else d
    }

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
